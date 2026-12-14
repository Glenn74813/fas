package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Sends a document to BIR's Electronic Invoicing System. {@link BirEisTransport} speaks the BIR's EIS e-invoice API;
 * {@link SimulatedEisTransport} stands in for it in tests and the local portal.
 */
interface EisTransport {

    /** PENDING: the BIR received it and is still verifying it; ask again with the same submit ID. */
    enum Outcome { ACCEPTED, REJECTED, RETRY, PENDING }

    /**
     * @param payload   the system's own data of the document
     * @param documents the document in the BIR's format, one JSON per transaction classification
     * @param submitId  the submit ID of an earlier transmission whose result is still awaited, else null
     */
    record Request(String docType, String payload, List<String> documents, String submitId) {
    }

    /** @param submitId the submit ID under which the BIR holds the transmission, to be kept with the submission */
    record Result(Outcome outcome, String ackRef, String message, String submitId) {
        Result(Outcome outcome, String ackRef, String message) {
            this(outcome, ackRef, message, null);
        }
    }

    Result send(Request request);

    /** True when only invoices go to the BIR: receipts for bills already invoiced are supplementary and stay here. */
    default boolean invoicesOnly() {
        return false;
    }
}

/**
 * A stand-in for BIR EIS for tests and the local portal only ("SIMULATOR - NOT VALIDATED"), enabled by
 * {@code fas.integrations.allow-simulators}. It accepts everything unless outcomes are queued with {@link #next}.
 */
@Component
@ConditionalOnProperty(name = "fas.integrations.allow-simulators", havingValue = "true")
class SimulatedEisTransport implements EisTransport {

    private final Deque<Result> queued = new ArrayDeque<>();
    private final List<String> received = new ArrayList<>();

    synchronized void next(Outcome outcome, String message) {
        queued.add(new Result(outcome, null, message));
    }

    synchronized List<String> received() {
        return List.copyOf(received);
    }

    @Override
    public synchronized Result send(Request request) {
        received.add(request.payload());
        var r = queued.poll();
        if (r != null) {
            return r;
        }
        return new Result(Outcome.ACCEPTED, "SIMULATOR-NOT-VALIDATED-" + UUID.randomUUID().toString().substring(0, 8), null);
    }
}

/**
 * What goes to BIR for a document, and the checks before it goes (TOR 26.4.2.2): the seller's registration, the
 * number, date, customer, lines and totals that add up. This is the system's own record of the document; {@link BirEis}
 * turns it into the BIR's JSON format.
 */
final class EisPayload {

    private EisPayload() {
    }

    @SuppressWarnings("unchecked")
    static List<String> validate(Map<String, Object> p) {
        var problems = new ArrayList<String>();
        var seller = (Map<String, Object>) p.get("seller");
        if (seller == null || blank(seller.get("tin")) || blank(seller.get("name"))) {
            problems.add("The seller's TIN and registered name are not set (" + Bill.SELLER_KEY + ")");
        }
        for (var f : List.of("documentType", "documentNumber", "documentDate")) {
            if (blank(p.get(f))) {
                problems.add(f + " is missing");
            }
        }
        var buyer = (Map<String, Object>) p.get("buyer");
        if (buyer == null || blank(buyer.get("name"))) {
            problems.add("The buyer's name is missing");
        }
        var lines = (List<Map<String, Object>>) p.get("lines");
        if (lines == null || lines.isEmpty()) {
            problems.add("A document needs at least one line");
        } else {
            var sum = lines.stream().map(l -> new BigDecimal(String.valueOf(l.get("total")))).reduce(BigDecimal.ZERO, BigDecimal::add);
            var total = new BigDecimal(String.valueOf(p.get("total")));
            if (sum.compareTo(total) != 0) {
                problems.add("The lines come to " + sum.toPlainString() + " but the total is " + total.toPlainString());
            }
            if (lines.stream().anyMatch(l -> new BigDecimal(String.valueOf(l.get("total"))).signum() < 0)) {
                problems.add("A line has a negative amount");
            }
        }
        return problems;
    }

    private static boolean blank(Object o) {
        return o == null || String.valueOf(o).isBlank();
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

/**
 * The BIR EIS queue (TOR 26.4). Every finalized e-bill and issued (or voided) e-invoice / e-receipt gets one
 * submission, and so does every cashier receipt. Each is kept in the BIR's own JSON format beside the system's data. It
 * is sent right after its document commits when real-time reporting is on, and held otherwise, when its data fails the
 * checks, or when no transport to BIR exists. A transmitted submission waits (SENT) until the BIR has verified it.
 * Failures are retried with growing waits up to a limit; rejections and final failures alert the EIS administrators.
 * Held or failed submissions can be released again.
 */
@Service
class EisService {

    private static final Logger log = LoggerFactory.getLogger(EisService.class);

    private final EisSubmissionRepository submissions;
    private final BillSettings settings;
    private final EisSender sender;
    private final Optional<EisTransport> transport;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final boolean scheduling;
    private final BirEisSettings bir;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    EisService(EisSubmissionRepository submissions, BillSettings settings, EisSender sender, Optional<EisTransport> transport, AccessGuard access,
            BusinessClock clock, AuditTrail audit, ObjectMapper json, @Value("${fas.scheduling.enabled:true}") boolean scheduling, BirEisSettings bir,
            org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.bir = bir;
        this.submissions = submissions;
        this.settings = settings;
        this.sender = sender;
        this.transport = transport;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
        this.scheduling = scheduling;
    }

    record SubmissionView(UUID id, String docType, String docNo, String event, String status, int attempts, Instant nextAttemptAt, String lastError,
            String ackRef, Instant createdAt, Instant updatedAt, String payload, String birJson, String eisUniqueIds, String submitId) {
    }

    static final String NO_CONNECTION = "No connection to BIR EIS is configured yet: it needs the accreditation ID, application keys and EIS key pair "
            + "the BIR issues on certification (" + BirEisSettings.PREFIX + "*)";

    /** Queues a document in the caller's transaction; sending happens after it commits. */
    void enqueue(String docType, UUID docId, String docNo, String event, Map<String, Object> payload) {
        if (submissions.existsByDocTypeAndDocPublicIdAndEvent(docType, docId, event)) {
            return;
        }
        var text = write(payload);
        var problems = EisPayload.validate(payload);
        EisSubmission.Status status;
        String why = null;
        if (!problems.isEmpty()) {
            status = EisSubmission.Status.HELD;
            why = "Not sent, the data does not pass the checks: " + String.join("; ", problems);
        } else if (transport.isEmpty()) {
            status = EisSubmission.Status.HELD;
            why = NO_CONNECTION;
        } else if (transport.get().invoicesOnly() && BirEis.supplementary(payload)) {
            status = EisSubmission.Status.HELD;
            why = "Not for the BIR: a receipt for a bill is a supplementary document; the bill itself was reported as the invoice (RR 7-2024)";
        } else if (!settings.realtime(clock.today())) {
            status = EisSubmission.Status.HELD;
            why = "Real-time reporting is off (" + Bill.REALTIME_KEY + ")";
        } else {
            status = EisSubmission.Status.QUEUED;
        }
        var s = submissions.saveAndFlush(new EisSubmission(docType, docId, docNo, event, text, EisPayload.sha256(text), status, why, clock.now()));
        format(s, payload);
        if (status == EisSubmission.Status.QUEUED && TransactionSynchronizationManager.isSynchronizationActive()) {
            var id = s.getId();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        sender.attempt(id);
                    } catch (RuntimeException e) {
                        log.warn("EIS submission {} not sent yet: {}", id, e.getMessage());
                    }
                }
            });
        }
    }

    /** Writes the submission in the BIR's format, as the application registered for its kind of document sends it. */
    void format(EisSubmission s, Map<String, Object> payload) {
        try {
            var previous = new java.util.HashMap<String, String>();
            if ("CANCEL".equals(s.getEvent())) {
                submissions.findByDocTypeAndDocPublicIdAndEvent(s.getDocType(), s.getDocPublicId(), "ISSUE").map(EisSubmission::getEisUniqueIds)
                        .ifPresent(ids -> {
                            for (var id : ids.split(",")) {
                                var part = id.substring(id.length() - 1);
                                previous.put("0".equals(part) ? "0" : "0" + part, id);
                            }
                        });
            }
            var docs = BirEis.documents(payload, bir.profile(s.getDocType()), s.getId(), s.getCreatedAt(), previous, json);
            s.formatted("[" + String.join(",", docs.stream().map(BirEis.Document::json).toList()) + "]",
                    String.join(",", docs.stream().map(BirEis.Document::eisUniqueId).toList()));
        } catch (RuntimeException e) {
            log.warn("EIS submission {} could not be written in the BIR format: {}", s.getDocNo(), e.getMessage());
        }
    }

    private String write(Map<String, Object> payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Scheduled(fixedDelayString = "${fas.billing.eis-interval:PT1M}")
    void scheduled() {
        if (!scheduling) {
            return;
        }
        RequestContext.set(RequestContext.system("eis-retry"));
        try {
            processDue();
        } finally {
            RequestContext.clear();
        }
    }

    /** Sends what is due; returns how many were attempted. */
    int processDue() {
        var due = submissions.due(clock.now(), PageRequest.of(0, 100));
        for (var id : due) {
            try {
                sender.attempt(id);
            } catch (RuntimeException e) {
                log.warn("EIS submission {} failed: {}", id, e.getMessage());
            }
        }
        return due.size();
    }

    @Transactional
    public SubmissionView release(UUID id) {
        access.require(Bill.EIS_ADMIN);
        var s = submissions.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("EIS submission"));
        if (transport.isEmpty()) {
            throw new Errors.RuleViolation("EIS_NOT_CONFIGURED", NO_CONNECTION);
        }
        var payload = read(s.getPayload());
        var problems = EisPayload.validate(payload);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("EIS_INVALID", String.join("; ", problems));
        }
        if (transport.get().invoicesOnly() && BirEis.supplementary(payload)) {
            throw new Errors.RuleViolation("EIS_SUPPLEMENTARY", "A receipt for a bill is a supplementary document; the bill itself was reported as the invoice");
        }
        if (s.getSubmitId() == null) {
            format(s, payload); // the registration may have changed since it was queued
        }
        s.released(clock.now());
        audit.record(AuditEntry.of(Bill.MODULE, "eis", "EIS_RELEASED").object("EisSubmission", s.getDocNo()).build());
        var internal = s.getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    sender.attempt(internal);
                } catch (RuntimeException e) {
                    log.warn("EIS submission {} not sent yet: {}", internal, e.getMessage());
                }
            }
        });
        return view(s);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> read(String payload) {
        try {
            return json.readValue(payload, Map.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional(readOnly = true)
    public List<SubmissionView> list(String status) {
        var visible = access.requireAny(Bill.READ);
        var s = status == null || status.isBlank() ? null : EisSubmission.Status.valueOf(status.trim().toUpperCase(java.util.Locale.ROOT));
        if (visible.everything()) {
            return submissions.search(s, PageRequest.of(0, 500)).stream().map(EisService::view).toList();
        }
        // a submission is placed by the document it reports (Inc 165)
        var f = BillScope.documents(visible, "s.doc_type", "s.doc_public_id", "sc");
        var ids = jdbc.sql("SELECT TOP 500 s.id FROM bill.eis_submission s WHERE " + f.sql() + (s == null ? "" : " AND s.status = :st")
                + " ORDER BY s.updated_at DESC").params(f.params()).params(s == null ? java.util.Map.of() : java.util.Map.of("st", s.name()))
                .query(Long.class).list();
        return submissions.findAllById(ids).stream().sorted(java.util.Comparator.comparing(EisSubmission::getUpdatedAt).reversed()).map(EisService::view)
                .toList();
    }

    static SubmissionView view(EisSubmission s) {
        return new SubmissionView(s.getPublicId(), s.getDocType(), s.getDocNo(), s.getEvent(), s.getStatus().name(), s.getAttempts(), s.getNextAttemptAt(),
                s.getLastError(), s.getAckRef(), s.getCreatedAt(), s.getUpdatedAt(), s.getPayload(), s.getBirJson(), s.getEisUniqueIds(), s.getSubmitId());
    }
}

/** One attempt to send one submission, in its own transaction. */
@Component
class EisSender {

    private final EisSubmissionRepository submissions;
    private final Optional<EisTransport> transport;
    private final NotificationApi notifications;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final int maxAttempts;
    private final ObjectMapper json;

    EisSender(EisSubmissionRepository submissions, Optional<EisTransport> transport, NotificationApi notifications, UserDirectory users, BusinessClock clock,
            AuditTrail audit, @Value("${fas.billing.eis-max-attempts:8}") int maxAttempts, ObjectMapper json) {
        this.json = json;
        this.submissions = submissions;
        this.transport = transport;
        this.notifications = notifications;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.maxAttempts = maxAttempts;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void attempt(long id) {
        var s = submissions.lockById(id).orElseThrow();
        if ((s.getStatus() != EisSubmission.Status.QUEUED && s.getStatus() != EisSubmission.Status.SENT) || transport.isEmpty()) {
            return;
        }
        var now = clock.now();
        EisTransport.Result r;
        try {
            r = transport.get().send(new EisTransport.Request(s.getDocType(), s.getPayload(), documents(s), s.getSubmitId()));
        } catch (RuntimeException e) {
            r = new EisTransport.Result(EisTransport.Outcome.RETRY, null, "Connection failed: " + e.getMessage(), s.getSubmitId());
        }
        s.submitted(r.submitId());
        switch (r.outcome()) {
            case PENDING -> {
                var tries = s.getAttempts() + 1;
                var next = tries >= maxAttempts * 2 ? null : now.plus(Duration.ofMinutes(Math.min(tries, 30)));
                s.awaiting(r.ackRef(), r.message(), next, now);
                if (next == null) {
                    alert(s, "BIR EIS has not confirmed " + s.getDocNo(), "No result after " + tries + " checks of submit ID " + s.getSubmitId());
                }
            }
            case ACCEPTED -> s.accepted(r.ackRef(), now);
            case REJECTED -> {
                s.rejected(r.message(), now);
                alert(s, "BIR EIS rejected " + s.getDocNo(), r.message());
            }
            case RETRY -> {
                var tries = s.getAttempts() + 1;
                var next = tries >= maxAttempts ? null : now.plus(Duration.ofMinutes((long) Math.pow(2, Math.min(tries, 10))));
                s.failed(r.message(), next, now);
                if (next == null) {
                    alert(s, "BIR EIS submission failed: " + s.getDocNo(), "Gave up after " + tries + " attempts: " + r.message());
                }
            }
        }
        audit.record(AuditEntry.of(Bill.MODULE, "eis", "EIS_" + s.getStatus().name()).object("EisSubmission", s.getDocNo())
                .after(Map.of("attempts", s.getAttempts(), "ack", String.valueOf(s.getAckRef()))).build());
    }

    private List<String> documents(EisSubmission s) {
        var out = new ArrayList<String>();
        if (s.getBirJson() != null) {
            try {
                for (var d : json.readTree(s.getBirJson())) {
                    out.add(json.writeValueAsString(d));
                }
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return out;
    }

    private void alert(EisSubmission s, String subject, String body) {
        for (var u : users.holders(Bill.EIS_ADMIN, AccessGuard.Scope.ANY)) {
            notifications.notify(new NotificationApi.Notice(u.id(), "BILLING", subject, body == null ? "" : body, "/billing?tab=eis"));
        }
    }
}
