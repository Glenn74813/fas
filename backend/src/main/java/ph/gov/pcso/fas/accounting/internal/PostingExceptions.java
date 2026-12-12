package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The posting exceptions log (TOR 1.5: all errors captured). When the ledger refuses a posting (a closed period, an
 * account not in the chart or inactive, a missing posting rule, lines that do not balance), the refused transaction is
 * rolled back, but the exception is written in a transaction of its own so it survives: what was being posted (source
 * module, document type and reference, event, posting date, amount), the rule broken with its message and details, who
 * and when. Accounting reviews each and resolves it with a note (e.g. "period reopened and the voucher re-approved").
 */
@Service
class PostingExceptions {

    static final String RESOLVE = "acct:journal:approve";
    private static final Logger LOG = LoggerFactory.getLogger(PostingExceptions.class);

    record ExceptionView(UUID id, Instant occurredAt, String sourceModule, String sourceType, String sourceRef, String event, LocalDate postingDate,
            BigDecimal amount, String ruleCode, String message, String details, String transactionRef, String user, boolean resolved,
            String resolvedBy, Instant resolvedAt, String resolutionNote) {
    }

    record Summary(long open, long resolved, List<ExceptionView> items) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    PostingExceptions(JdbcClient jdbc, ObjectMapper json, AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock,
            AuditTrail audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    /** A refused subledger posting. Never throws: a failure to log goes to the application log only. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refused(PostingApi.PostingRequest r, DomainException e) {
        var details = new LinkedHashMap<String, Object>();
        details.put("violations", e.violations());
        if (r.lines() != null) {
            details.put("lines", r.lines().stream().map(l -> {
                var m = new LinkedHashMap<String, Object>();
                m.put("account", l.accountCode());
                m.put("fund", l.fundCode());
                m.put("debit", l.debit());
                m.put("credit", l.credit());
                m.put("description", l.description());
                return m;
            }).toList());
        }
        var amount = r.lines() == null ? null
                : r.lines().stream().map(l -> l.debit() == null ? BigDecimal.ZERO : l.debit()).reduce(BigDecimal.ZERO, BigDecimal::add);
        write(r.sourceModule(), r.sourceType(), r.sourceRef(), r.event(), r.postingDate(), amount, e, details);
    }

    /** A journal (manual, imported or a reversal) refused when its approval posted it. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refused(Journal j, DomainException e) {
        var details = new LinkedHashMap<String, Object>();
        details.put("violations", e.violations());
        details.put("journalId", j.getPublicId());
        write(j.getSourceModule(), "JOURNAL_" + j.getType().name(), j.getJournalNo() != null ? j.getJournalNo() : j.getPublicId().toString(), "POST",
                j.getPostingDate(), j.getTotalDebit(), e, details);
    }

    /** No approved posting rule for an account a document needs (an unmapped account). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void unmapped(String eventType, String accountRole, String fundCode, String subtype, LocalDate date, DomainException e) {
        var details = new LinkedHashMap<String, Object>();
        details.put("eventType", eventType);
        details.put("accountRole", accountRole);
        details.put("fund", fundCode);
        details.put("subtype", subtype);
        details.put("date", date);
        write(null, eventType, null, accountRole, date, null, e, details);
    }

    private void write(String module, String type, String ref, String event, LocalDate postingDate, BigDecimal amount, DomainException e,
            Map<String, Object> details) {
        try {
            var ctx = RequestContext.current();
            var rule = e.violations().isEmpty() ? e.code() : e.violations().get(0).code();
            jdbc.sql("""
                    INSERT INTO acct.posting_exception (public_id, occurred_at, source_module, source_type, source_ref, event, posting_date, amount,
                        rule_code, message, details_json, transaction_ref, user_id)
                    VALUES (:id, :at, :m, :t, :r, :e, :d, :amt, :rule, :msg, :details, :tx, :u)""")
                    .param("id", UUID.randomUUID()).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("m", cut(module, 40))
                    .param("t", cut(type, 60)).param("r", cut(ref, 100)).param("e", cut(event, 60)).param("d", postingDate)
                    .param("amt", amount == null ? null : new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DECIMAL, 4,
                            amount.setScale(4, java.math.RoundingMode.HALF_UP)))
                    .param("rule", cut(rule, 60)).param("msg", cut(e.getMessage() == null ? e.code() : e.getMessage(), 2000))
                    .param("details", json.writeValueAsString(details)).param("tx", cut(ctx.correlationId(), 100)).param("u", ctx.actorUserId()).update();
        } catch (Exception failure) {
            LOG.error("Could not record the posting exception {} for {} {}", e.code(), type, ref, failure);
        }
    }

    @Transactional(readOnly = true)
    public Summary list(String status, LocalDate from, LocalDate to) {
        access.require(LedgerReports.READ);
        var where = new StringBuilder("WHERE 1 = 1");
        if ("OPEN".equals(status)) {
            where.append(" AND resolved = 0");
        } else if ("RESOLVED".equals(status)) {
            where.append(" AND resolved = 1");
        }
        if (from != null) {
            where.append(" AND occurred_at >= :from");
        }
        if (to != null) {
            where.append(" AND occurred_at < :to");
        }
        var q = jdbc.sql("""
                SELECT TOP 1000 public_id, occurred_at, source_module, source_type, source_ref, event, posting_date, amount, rule_code, message, details_json,
                    transaction_ref, user_id, resolved, resolved_by, resolved_at, resolution_note
                FROM acct.posting_exception %s ORDER BY occurred_at DESC, id DESC""".formatted(where));
        if (from != null) {
            q = q.param("from", from.atStartOfDay());
        }
        if (to != null) {
            q = q.param("to", to.plusDays(1).atStartOfDay());
        }
        var items = q.query((rs, n) -> new ExceptionView(rs.getObject(1, UUID.class), utc(rs.getObject(2, LocalDateTime.class)), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class), rs.getBigDecimal(8), rs.getString(9),
                rs.getString(10), rs.getString(11), rs.getString(12), name(rs.getObject(13, Long.class)), rs.getBoolean(14),
                name(rs.getObject(15, Long.class)), utc(rs.getObject(16, LocalDateTime.class)), rs.getString(17))).list();
        var counts = jdbc.sql("SELECT SUM(CASE WHEN resolved = 0 THEN 1 ELSE 0 END), SUM(CASE WHEN resolved = 1 THEN 1 ELSE 0 END) FROM acct.posting_exception")
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();
        return new Summary(counts[0], counts[1], items);
    }

    /** Resolves an exception with a note saying what was done; the person and time are kept. */
    @Transactional
    public ExceptionView resolve(UUID id, String note) {
        access.require(RESOLVE);
        if (note == null || note.isBlank() || note.length() > 1000) {
            throw new Errors.RuleViolation("NOTE_REQUIRED", "Say what was done about the exception (up to 1,000 characters)");
        }
        var updated = jdbc.sql("""
                UPDATE acct.posting_exception SET resolved = 1, resolved_by = :u, resolved_at = :at, resolution_note = :note
                WHERE public_id = :id AND resolved = 0""").param("u", currentUser.requireId())
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("note", note.trim()).param("id", id).update();
        if (updated == 0) {
            var exists = jdbc.sql("SELECT COUNT(*) FROM acct.posting_exception WHERE public_id = :id").param("id", id).query(Long.class).single() > 0;
            throw exists ? new Errors.Conflict("ALREADY_RESOLVED", "The exception is already resolved") : new Errors.NotFound("Posting exception");
        }
        audit.record(AuditEntry.of("accounting", "posting", "POSTING_EXCEPTION_RESOLVED").object("PostingException", id).reason(note.trim()).build());
        return list("ALL", null, null).items().stream().filter(v -> v.id().equals(id)).findFirst()
                .orElseThrow(() -> new Errors.NotFound("Posting exception"));
    }

    /** The log as CSV (UTF-8), for the auditors. */
    @Transactional(readOnly = true)
    public String csv(String status, LocalDate from, LocalDate to) {
        var out = new StringBuilder(
                "Occurred (UTC),Source module,Document type,Reference,Event,Posting date,Amount,Rule broken,Message,Details,Transaction,User,Resolved,Resolved by,Resolved at,Resolution note\n");
        for (var v : list(status, from, to).items()) {
            out.append(String.join(",", cell(v.occurredAt()), cell(v.sourceModule()), cell(v.sourceType()), cell(v.sourceRef()), cell(v.event()),
                    cell(v.postingDate()), cell(v.amount() == null ? null : v.amount().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()),
                    cell(v.ruleCode()), cell(v.message()), cell(v.details()), cell(v.transactionRef()), cell(v.user()), v.resolved() ? "Yes" : "No",
                    cell(v.resolvedBy()), cell(v.resolvedAt()), cell(v.resolutionNote()))).append('\n');
        }
        return out.toString();
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }

    private static Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static String cell(Object v) {
        if (v == null) {
            return "";
        }
        var s = v.toString();
        // a leading =, +, - or @ would run as a formula in a spreadsheet
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !(v instanceof Number)) {
            s = "'" + s;
        }
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}

@RestController
@RequestMapping("/api/v1/accounting/posting-exceptions")
class PostingExceptionController {

    private final PostingExceptions exceptions;

    PostingExceptionController(PostingExceptions exceptions) {
        this.exceptions = exceptions;
    }

    record ResolveInput(String note) {
    }

    /** The posting exceptions log; {@code status} OPEN, RESOLVED or ALL (default). */
    @GetMapping
    public PostingExceptions.Summary list(@RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return exceptions.list(status, from, to);
    }

    @GetMapping(value = "/export", produces = "text/csv")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"posting-exceptions.csv\"")
                .body(exceptions.csv(status, from, to).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping("/{id}/resolve")
    public PostingExceptions.ExceptionView resolve(@PathVariable UUID id, @RequestBody ResolveInput in) {
        return exceptions.resolve(id, in == null ? null : in.note());
    }
}
