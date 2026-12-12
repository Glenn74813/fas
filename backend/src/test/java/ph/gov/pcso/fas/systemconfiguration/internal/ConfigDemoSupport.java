package ph.gov.pcso.fas.systemconfiguration.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Validation rules for the demo portal, proposed through the service as the configuration maker would (synthetic). */
public final class ConfigDemoSupport {

    public static final String WORKFLOW = ConfigService.WORKFLOW;

    /** One rule: a field, a check (e.g. MIN_LENGTH, REQUIRED, MAX), an optional number, and the message shown. */
    public record Rule(String name, String field, String check, String number, String message) {
    }

    private final ApplicationContext ctx;

    public ConfigDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Proposes a setting's value, left waiting for approval (Increment 161 demo: one change per module group); the pending version's ID. */
    public UUID proposeSetting(long maker, String key, String value, LocalDate from, String reason) {
        return Actors.as(maker, () -> ctx.getBean(ConfigService.class).propose(key, "", value, from, reason)).id();
    }

    /** Whether a change of the setting is already waiting (so a demo reload does not add a second one). */
    public boolean pending(long reader, String key) {
        return Actors.as(reader, () -> ctx.getBean(ConfigService.class).pending()).stream().anyMatch(v -> v.key().equals(key));
    }

    /** Proposes the rule set of a kind of record, in force from {@code from} once approved; the pending version's ID. */
    public UUID proposeRules(long maker, String target, List<Rule> rules, LocalDate from, String reason) {
        var service = ctx.getBean(ValidationRuleService.class);
        var proposed = rules.stream().map(r -> new ValidationRules.Rule(null, r.name(), r.field(), r.check(), r.number() == null ? null : new BigDecimal(r.number()),
                null, null, null, r.message())).toList();
        return Actors.as(maker, () -> service.propose(target, proposed, from, reason)).versions().stream()
                .filter(v -> v.status().equals("PENDING_APPROVAL")).findFirst().orElseThrow().id();
    }
}
