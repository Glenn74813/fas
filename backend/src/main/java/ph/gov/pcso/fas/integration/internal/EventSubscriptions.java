package ph.gov.pcso.fas.integration.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.integration.OutboxApi;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Which FAS events go to which outbound channel: PCSO's approved {@code intg.event-subscriptions} setting (nothing is
 * seeded, so nothing leaves the FAS until PCSO decides). The first event offered is the end of an approval
 * ({@code WORKFLOW_COMPLETED}), for any document type the subscription names.
 */
record Subscription(String event, String channel, List<String> documentTypes, List<String> outcomes) {

    static final String KEY = "intg.event-subscriptions";
    static final Set<String> EVENTS = Set.of("WORKFLOW_COMPLETED");

    static List<Subscription> parse(String value, ObjectMapper json) {
        List<Subscription> list;
        try {
            list = json.readValue(value, new TypeReference<List<Subscription>>() { });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of {\"event\", \"channel\", \"documentTypes\", \"outcomes\"}");
        }
        var seen = new java.util.HashSet<String>();
        for (var s : list) {
            if (s == null || s.event() == null || !EVENTS.contains(s.event())) {
                throw new IllegalArgumentException("Unknown event " + (s == null ? null : s.event()) + "; offered: " + EVENTS);
            }
            if (s.channel() == null || !s.channel().matches("[A-Za-z0-9]{1,30}")) {
                throw new IllegalArgumentException("A channel is 1 to 30 letters or digits");
            }
            if (s.outcomes() != null) {
                for (var o : s.outcomes()) {
                    try {
                        WorkflowEvents.Outcome.valueOf(o);
                    } catch (IllegalArgumentException | NullPointerException e) {
                        throw new IllegalArgumentException("Unknown outcome " + o);
                    }
                }
            }
            if (!seen.add(s.event() + "/" + Channels.normalise(s.channel()))) {
                throw new IllegalArgumentException("The event " + s.event() + " is subscribed to channel " + s.channel() + " twice");
            }
        }
        return list;
    }

    boolean wants(String documentType, WorkflowEvents.Outcome outcome) {
        return (documentTypes == null || documentTypes.isEmpty() || documentTypes.contains(documentType))
                && (outcomes == null || outcomes.isEmpty() || outcomes.contains(outcome.name()));
    }
}

@Component
class SubscriptionValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    SubscriptionValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return Subscription.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        try {
            Subscription.parse(value, json);
        } catch (IllegalArgumentException e) {
            problems.add(e.getMessage());
        }
        return problems;
    }
}

/** Puts subscribed events in the outbox, in the transaction that produced them. */
@Component
class EventForwarder {

    private static final Logger log = LoggerFactory.getLogger(EventForwarder.class);

    private final ConfigLookup config;
    private final OutboxApi outbox;
    private final ObjectMapper json;
    private final BusinessClock clock;

    EventForwarder(ConfigLookup config, OutboxApi outbox, ObjectMapper json, BusinessClock clock) {
        this.config = config;
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
    }

    List<Subscription> subscriptions() {
        return config.effective(Subscription.KEY, clock.today()).map(v -> {
            try {
                return Subscription.parse(v.value(), json);
            } catch (IllegalArgumentException e) {
                log.error("{} is not usable: {}", Subscription.KEY, e.getMessage()); // validated at approval; never expected
                return List.<Subscription>of();
            }
        }).orElse(List.of());
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        for (var s : subscriptions()) {
            if (!s.event().equals("WORKFLOW_COMPLETED") || !s.wants(e.documentType(), e.outcome())) {
                continue;
            }
            // Only what a receiver needs to look the document up; no names or comments (RA 10173).
            var data = new LinkedHashMap<String, Object>();
            data.put("instanceId", e.instanceId().toString());
            data.put("documentType", e.documentType());
            data.put("documentRef", e.documentRef());
            data.put("outcome", e.outcome().name());
            outbox.enqueue(new OutboxApi.Message(s.channel(), "WORKFLOW_COMPLETED", "workflow", e.documentType() + ":" + e.documentRef(),
                    "WORKFLOW_COMPLETED:" + e.instanceId() + ":" + Channels.normalise(s.channel()), data));
        }
    }
}
