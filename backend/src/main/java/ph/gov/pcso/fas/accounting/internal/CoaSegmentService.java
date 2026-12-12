package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Administrator-defined account segments (TOR 3.1) and their lists of values (TOR 3.6). The accounting string of a
 * journal line is fund, office and account (built in) followed by the segments defined here, in their order, e.g. a
 * program/activity/project or a product line. Each segment has its code lengths, an optional "required on every entered
 * line" flag and a validity period; each value is valid for a period; account-segment rules require, forbid or restrict a
 * segment for an account and every account below it (the nearest rule wins). Every new or changed segment, value or rule
 * is a request approved through {@value #WORKFLOW} by someone other than the requester; before and after are kept.
 * Segment values are checked at entry, at upload and when any module posts (TOR 3.6), and the ledger can be reported by
 * segment value.
 */
@Service
class CoaSegmentService {

    static final String READ = "acct:coa:read";
    static final String MANAGE = "acct:segment:manage";
    static final String REPORT = "acct:report:read";
    static final String WORKFLOW = "ACCT_COA_SEGMENT";
    /** Names the built-in parts of the accounting string use; segments cannot take them. */
    static final Set<String> RESERVED = Set.of("ACCOUNT", "FUND", "OFFICE", "ORG_UNIT", "UNIT", "SUBLEDGER", "CURRENCY");
    private static final Pattern SEGMENT_CODE = Pattern.compile("[A-Z][A-Z0-9_]{1,29}");
    private static final Pattern VALUE_CODE = Pattern.compile("[A-Z0-9][A-Z0-9.\\-_]{0,29}");

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final WorkflowApi workflow;
    private final ObjectMapper json;
    private final ChartService chart;

    CoaSegmentService(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock,
            AuditTrail audit, WorkflowApi workflow, ObjectMapper json, ChartService chart) {
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.workflow = workflow;
        this.json = json;
        this.chart = chart;
    }

    // --- views ---

    record SegmentView(UUID id, String code, String name, String description, int seq, int minLength, int maxLength, boolean required,
            LocalDate validFrom, LocalDate validTo, String requestedBy, Instant requestedAt, String approvedBy, Instant approvedAt,
            int valueCount) {
    }

    record ValueView(UUID id, String segmentCode, String code, String name, String description, String parentCode,
            LocalDate validFrom, LocalDate validTo, String requestedBy, String approvedBy, Instant approvedAt) {
    }

    record RuleView(UUID id, String accountCode, String accountName, String segmentCode, String segmentName, String ruleType,
            String appliesTo, List<String> values, LocalDate validFrom, LocalDate validTo, String reason, String requestedBy,
            String approvedBy, Instant approvedAt) {
    }

    record ChangeView(UUID id, String target, String action, String subject, String status, String reason, String requestedBy,
            Instant requestedAt, String decidedBy, Instant decidedAt, String decisionReason, Map<String, Object> proposed,
            Map<String, Object> before) {
    }

    // --- inputs ---

    /** A new segment (code not yet used) or a change of one; null fields of a change keep the current value. */
    record SegmentInput(String code, String name, String description, Integer seq, Integer minLength, Integer maxLength, Boolean required,
            LocalDate validFrom, LocalDate validTo, String reason) {
    }

    /** A new value (code not yet used in the segment) or a change of one: title, description, parent or end date. */
    record ValueInput(String segmentCode, String code, String name, String description, String parentCode, LocalDate validFrom,
            LocalDate validTo, String reason) {
    }

    /** REQUIRED or FORBIDDEN (no values), or RESTRICTED to the values listed; ENTERED (manual and uploaded journals) or ALL. */
    record RuleInput(String accountCode, String segmentCode, String ruleType, String appliesTo, List<String> values, LocalDate validFrom,
            String reason) {
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public List<SegmentView> segments() {
        access.require(READ);
        return jdbc.sql("""
                SELECT s.public_id, s.code, s.name, s.description, s.seq, s.min_length, s.max_length, s.required, s.valid_from, s.valid_to,
                       s.created_by, s.created_at, s.approved_by, s.approved_at,
                       (SELECT COUNT(*) FROM acct.coa_segment_value v WHERE v.segment_code = s.code)
                FROM acct.coa_segment s ORDER BY s.seq, s.code""")
                .query((rs, n) -> new SegmentView(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getBoolean(8), date(rs, 9), date(rs, 10), userName(rs.getLong(11)),
                        instant(rs, 12), userName(rs.getLong(13)), instant(rs, 14), rs.getInt(15)))
                .list();
    }

    /** The values of a segment; with {@code asOf}, only those valid on that date (the list offered at entry). */
    @Transactional(readOnly = true)
    public List<ValueView> values(String segmentCode, LocalDate asOf) {
        access.require(READ);
        return jdbc.sql("""
                SELECT public_id, segment_code, code, name, description, parent_code, valid_from, valid_to, created_by, approved_by, approved_at
                FROM acct.coa_segment_value WHERE segment_code = :s
                  AND (:d IS NULL OR (valid_from <= :d AND (valid_to IS NULL OR valid_to >= :d)))
                ORDER BY code""").param("s", norm(segmentCode)).param("d", asOf)
                .query((rs, n) -> new ValueView(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), date(rs, 7), date(rs, 8), userName(rs.getLong(9)), userName(rs.getLong(10)),
                        instant(rs, 11)))
                .list();
    }

    @Transactional(readOnly = true)
    public List<RuleView> rules() {
        access.require(READ);
        var today = clock.today();
        var values = new HashMap<Long, List<String>>();
        jdbc.sql("SELECT rule_id, value_code FROM acct.coa_segment_rule_value ORDER BY value_code")
                .query((rs, n) -> Map.entry(rs.getLong(1), rs.getString(2))).list()
                .forEach(e -> values.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return jdbc.sql("""
                SELECT r.id, r.public_id, a.code, v.name, r.segment_code, s.name, r.rule_type, r.applies_to, r.valid_from, r.valid_to, r.reason,
                       r.created_by, r.approved_by, r.approved_at
                FROM acct.coa_segment_rule r JOIN acct.account a ON a.id = r.account_id
                JOIN acct.coa_segment s ON s.code = r.segment_code
                OUTER APPLY (SELECT TOP 1 x.name FROM acct.account_version x WHERE x.account_id = a.id AND x.valid_from <= :d
                             ORDER BY x.valid_from DESC) v
                ORDER BY a.code, s.seq""").param("d", today)
                .query((rs, n) -> new RuleView(UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), values.getOrDefault(rs.getLong(1), List.of()), date(rs, 9),
                        date(rs, 10), rs.getString(11), userName(rs.getLong(12)), userName(rs.getLong(13)), instant(rs, 14)))
                .list();
    }

    /** Pending requests, or every request with {@code all} (the segments' audit log). */
    @Transactional(readOnly = true)
    public List<ChangeView> changes(boolean all) {
        access.require(READ);
        return jdbc.sql("""
                SELECT public_id, target, action, subject, status, reason, requested_by, requested_at, decided_by, decided_at, decision_reason,
                       payload_json, before_json
                FROM acct.coa_segment_change WHERE (:all = 1 OR status = 'PENDING_APPROVAL') ORDER BY requested_at DESC, id DESC""")
                .param("all", all ? 1 : 0)
                .query((rs, n) -> new ChangeView(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), userName(rs.getLong(7)), instant(rs, 8),
                        rs.getObject(9) == null ? null : userName(rs.getLong(9)), instant(rs, 10), rs.getString(11), map(rs.getString(12)),
                        map(rs.getString(13))))
                .list();
    }

    // --- requests ---

    @Transactional
    public ChangeView proposeSegment(SegmentInput in) {
        access.require(MANAGE);
        var code = norm(in.code());
        var current = segment(code);
        var p = new ArrayList<DomainException.Violation>();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("code", code);
        if (current.isEmpty()) {
            if (code == null || !SEGMENT_CODE.matcher(code).matches()) {
                p.add(v("code", "INVALID_CODE", "A segment code is 2-30 characters: A-Z, 0-9 and '_', starting with a letter"));
            } else if (RESERVED.contains(code)) {
                p.add(v("code", "RESERVED", code + " is a built-in part of the accounting string"));
            }
            text(p, "name", in.name(), 200, true);
            text(p, "description", in.description(), 1000, false);
            var min = in.minLength() == null ? 1 : in.minLength();
            var max = in.maxLength() == null ? 30 : in.maxLength();
            if (min < 1 || max > 30 || min > max) {
                p.add(v("maxLength", "INVALID_LENGTH", "Value lengths are 1 to 30 characters, the shortest not above the longest"));
            }
            var seq = in.seq() == null ? nextSeq() : in.seq();
            if (seq < 1 || seq > 99) {
                p.add(v("seq", "INVALID_ORDER", "The position is 1 to 99"));
            }
            var from = in.validFrom() == null ? clock.today() : in.validFrom();
            if (in.validTo() != null && in.validTo().isBefore(from)) {
                p.add(v("validTo", "INVALID_DATES", "The end date is before the start"));
            }
            payload.put("name", trim(in.name()));
            payload.put("description", trim(in.description()));
            payload.put("seq", seq);
            payload.put("minLength", min);
            payload.put("maxLength", max);
            payload.put("required", Boolean.TRUE.equals(in.required()));
            payload.put("validFrom", from.toString());
            payload.put("validTo", in.validTo() == null ? null : in.validTo().toString());
            fail(p, "INVALID_SEGMENT", "The segment is not valid");
            return submit("SEGMENT", "CREATE", code, payload, null, in.reason());
        }
        var s = current.get();
        if (in.name() != null) {
            text(p, "name", in.name(), 200, true);
        }
        text(p, "description", in.description(), 1000, false);
        var min = in.minLength() == null ? s.minLength() : in.minLength();
        var max = in.maxLength() == null ? s.maxLength() : in.maxLength();
        if (min < 1 || max > 30 || min > max) {
            p.add(v("maxLength", "INVALID_LENGTH", "Value lengths are 1 to 30 characters, the shortest not above the longest"));
        } else if ((min != s.minLength() || max != s.maxLength()) && jdbc.sql("""
                SELECT COUNT(*) FROM acct.coa_segment_value WHERE segment_code = :s AND (LEN(code) < :min OR LEN(code) > :max)""")
                .param("s", code).param("min", min).param("max", max).query(Long.class).single() > 0) {
            p.add(v("maxLength", "VALUES_DO_NOT_FIT", "Some values of " + code + " do not fit " + min + "-" + max + " characters"));
        }
        if (in.seq() != null && (in.seq() < 1 || in.seq() > 99)) {
            p.add(v("seq", "INVALID_ORDER", "The position is 1 to 99"));
        }
        if (in.validTo() != null && in.validTo().isBefore(s.validFrom())) {
            p.add(v("validTo", "INVALID_DATES", "The end date is before the segment's start"));
        }
        if (in.validTo() != null && usedAfter("l.segment_code = :s", Map.of("s", code), in.validTo())) {
            p.add(v("validTo", "USED_AFTER_END", "Journal lines dated after " + in.validTo() + " carry " + code));
        }
        payload.put("name", in.name() == null ? null : trim(in.name()));
        payload.put("description", in.description() == null ? null : trim(in.description()));
        payload.put("seq", in.seq());
        payload.put("minLength", in.minLength());
        payload.put("maxLength", in.maxLength());
        payload.put("required", in.required());
        payload.put("validTo", in.validTo() == null ? null : in.validTo().toString());
        fail(p, "INVALID_SEGMENT", "The change is not valid");
        return submit("SEGMENT", in.validTo() != null ? "END" : "CHANGE", code, payload, segmentMap(s), in.reason());
    }

    @Transactional
    public ChangeView proposeValue(ValueInput in) {
        access.require(MANAGE);
        var segCode = norm(in.segmentCode());
        var seg = segment(segCode).orElseThrow(() -> new Errors.NotFound("Segment " + segCode));
        var code = norm(in.code());
        var current = value(segCode, code);
        var p = new ArrayList<DomainException.Violation>();
        var parent = norm(blank(in.parentCode()));
        if (parent != null && (parent.equals(code) || value(segCode, parent).isEmpty())) {
            p.add(v("parentCode", "INVALID_PARENT", "The parent must be another value of " + segCode));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("segmentCode", segCode);
        payload.put("code", code);
        if (current.isEmpty()) {
            if (code == null || !VALUE_CODE.matcher(code).matches()) {
                p.add(v("code", "INVALID_CODE", "Value codes are letters, digits, '.', '-' and '_'"));
            } else if (code.length() < seg.minLength() || code.length() > seg.maxLength()) {
                p.add(v("code", "INVALID_LENGTH", segCode + " values have " + (seg.minLength() == seg.maxLength() ? seg.minLength()
                        : seg.minLength() + "-" + seg.maxLength()) + " characters"));
            }
            text(p, "name", in.name(), 200, true);
            text(p, "description", in.description(), 1000, false);
            var from = in.validFrom() == null ? clock.today() : in.validFrom();
            if (from.isBefore(seg.validFrom()) || (seg.validTo() != null && from.isAfter(seg.validTo()))) {
                p.add(v("validFrom", "OUTSIDE_SEGMENT", "The value must start while " + segCode + " is in force"));
            }
            if (in.validTo() != null && in.validTo().isBefore(from)) {
                p.add(v("validTo", "INVALID_DATES", "The end date is before the start"));
            }
            payload.put("name", trim(in.name()));
            payload.put("description", trim(in.description()));
            payload.put("parentCode", parent);
            payload.put("validFrom", from.toString());
            payload.put("validTo", in.validTo() == null ? null : in.validTo().toString());
            fail(p, "INVALID_VALUE", "The value is not valid");
            return submit("VALUE", "CREATE", segCode + "/" + code, payload, null, in.reason());
        }
        var cur = current.get();
        if (in.name() != null) {
            text(p, "name", in.name(), 200, true);
        }
        text(p, "description", in.description(), 1000, false);
        if (in.validTo() != null && in.validTo().isBefore(cur.validFrom())) {
            p.add(v("validTo", "INVALID_DATES", "The end date is before the value's start"));
        }
        if (in.validTo() != null && usedAfter("l.segment_code = :s AND l.value_code = :v", Map.of("s", segCode, "v", code), in.validTo())) {
            p.add(v("validTo", "USED_AFTER_END", "Journal lines dated after " + in.validTo() + " carry " + segCode + " " + code));
        }
        payload.put("name", in.name() == null ? null : trim(in.name()));
        payload.put("description", in.description() == null ? null : trim(in.description()));
        payload.put("parentCode", parent);
        payload.put("validTo", in.validTo() == null ? null : in.validTo().toString());
        fail(p, "INVALID_VALUE", "The change is not valid");
        return submit("VALUE", in.validTo() != null ? "END" : "CHANGE", segCode + "/" + code, payload, valueMap(cur), in.reason());
    }

    @Transactional
    public ChangeView proposeRule(RuleInput in) {
        access.require(MANAGE);
        var p = new ArrayList<DomainException.Violation>();
        var accountCode = ChartService.normalizeCode(in.accountCode());
        var from = in.validFrom() == null ? clock.today() : in.validFrom();
        if (accountCode == null || chart.resolve(accountCode, from).isEmpty()) {
            p.add(v("accountCode", "UNKNOWN_ACCOUNT", "Account " + in.accountCode() + " does not exist on " + from));
        }
        var segCode = norm(in.segmentCode());
        if (segment(segCode).isEmpty()) {
            p.add(v("segmentCode", "UNKNOWN_SEGMENT", "Segment " + in.segmentCode() + " does not exist"));
        }
        var type = in.ruleType() == null ? null : in.ruleType().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("REQUIRED", "FORBIDDEN", "RESTRICTED").contains(String.valueOf(type))) {
            p.add(v("ruleType", "INVALID_RULE", "A rule requires, forbids or restricts the segment"));
        }
        var applies = in.appliesTo() == null || in.appliesTo().isBlank() ? "ENTERED" : in.appliesTo().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ENTERED", "ALL").contains(applies)) {
            p.add(v("appliesTo", "INVALID_SCOPE", "A rule applies to entered journals or to all journals"));
        }
        var values = (in.values() == null ? List.<String>of() : in.values()).stream().map(CoaSegmentService::norm)
                .filter(java.util.Objects::nonNull).distinct().sorted().toList();
        if ("RESTRICTED".equals(type) && values.isEmpty()) {
            p.add(v("values", "VALUES_REQUIRED", "List the values the account may take"));
        }
        if (!"RESTRICTED".equals(type) && !values.isEmpty()) {
            p.add(v("values", "NO_VALUES", "Only a restriction lists values"));
        }
        for (var val : values) {
            if (segCode != null && value(segCode, val).isEmpty()) {
                p.add(v("values", "UNKNOWN_VALUE", val + " is not a value of " + segCode));
            }
        }
        if (accountCode != null && segCode != null && jdbc.sql("""
                SELECT COUNT(*) FROM acct.coa_segment_rule r JOIN acct.account a ON a.id = r.account_id
                WHERE a.code = :a AND r.segment_code = :s AND (r.valid_to IS NULL OR r.valid_to >= :d)""")
                .param("a", accountCode).param("s", segCode).param("d", from).query(Long.class).single() > 0) {
            p.add(v("accountCode", "RULE_EXISTS", "Account " + accountCode + " already has a rule for " + segCode + "; end it first"));
        }
        fail(p, "INVALID_RULE", "The rule is not valid");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("accountCode", accountCode);
        payload.put("segmentCode", segCode);
        payload.put("ruleType", type);
        payload.put("appliesTo", applies);
        payload.put("values", values);
        payload.put("validFrom", from.toString());
        payload.put("reason", in.reason() == null ? null : in.reason().trim());
        return submit("RULE", "CREATE", accountCode + "/" + segCode, payload, null, in.reason());
    }

    /** Ends a rule after {@code lastDay}; rules are never edited, a new one replaces it. */
    @Transactional
    public ChangeView endRule(UUID ruleId, LocalDate lastDay, String reason) {
        access.require(MANAGE);
        var rule = rules().stream().filter(r -> r.id().equals(ruleId)).findFirst().orElseThrow(() -> new Errors.NotFound("Rule " + ruleId));
        if (rule.validTo() != null) {
            throw new Errors.Conflict("RULE_ENDED", "The rule already ended on " + rule.validTo());
        }
        var last = lastDay == null ? clock.today() : lastDay;
        if (last.isBefore(rule.validFrom())) {
            throw new Errors.RuleViolation("INVALID_DATES", "The rule starts on " + rule.validFrom());
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ruleId", ruleId.toString());
        payload.put("validTo", last.toString());
        Map<String, Object> before = json.convertValue(rule, new TypeReference<Map<String, Object>>() {
        });
        return submit("RULE", "END", rule.accountCode() + "/" + rule.segmentCode(), payload, before, reason);
    }

    private ChangeView submit(String target, String action, String subject, Map<String, Object> payload, Map<String, Object> before, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the reason and authority for the change");
        }
        if (reason.length() > 500) {
            throw new Errors.RuleViolation("REASON_TOO_LONG", "The reason is at most 500 characters");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM acct.coa_segment_change WHERE target = :t AND subject = :s AND status = 'PENDING_APPROVAL'")
                .param("t", target).param("s", subject).query(Long.class).single() > 0) {
            throw new Errors.Conflict("CHANGE_PENDING", subject + " already has a request awaiting approval");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO acct.coa_segment_change (public_id, target, action, subject, payload_json, before_json, status, requested_by, requested_at, reason)
                VALUES (:id, :t, :a, :s, :p, :b, 'PENDING_APPROVAL', :by, :at, :r)""")
                .param("id", id).param("t", target).param("a", action).param("s", subject).param("p", toJson(payload))
                .param("b", before == null ? null : toJson(before)).param("by", currentUser.requireId()).param("at", utc(clock.now()))
                .param("r", reason.trim()).update();
        audit.record(AuditEntry.of("accounting", "coa", "COA_SEGMENT_CHANGE_REQUESTED").object("CoaSegmentChange", id)
                .reason(reason).before(before).after(payload).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), summary(target, action, subject), null, null, null, null, Set.of()));
        return changes(true).stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    private static String summary(String target, String action, String subject) {
        var what = switch (target) {
            case "SEGMENT" -> "segment";
            case "VALUE" -> "segment value";
            default -> "account-segment rule";
        };
        var verb = switch (action) {
            case "CREATE" -> "New ";
            case "END" -> "End ";
            default -> "Change ";
        };
        return verb + what + " " + subject;
    }

    // --- approval ---

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        if (WORKFLOW.equals(e.documentType())) {
            complete(e);
        } else if (ChartService.DELETE_WORKFLOW.equals(e.documentType())) {
            chart.complete(e);
        }
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var row = jdbc.sql("SELECT id, target, action, payload_json, requested_by, status FROM acct.coa_segment_change WHERE public_id = :id")
                .param("id", UUID.fromString(e.documentRef()))
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getString(6)})
                .optional().orElseThrow();
        if (!"PENDING_APPROVAL".equals(row[5])) {
            return;
        }
        String status = switch (e.outcome()) {
            case APPROVED -> "APPLIED";
            case REJECTED, RETURNED -> "REJECTED";
            case CANCELLED -> "WITHDRAWN";
        };
        if (e.outcome() == WorkflowEvents.Outcome.APPROVED) {
            apply((String) row[1], (String) row[2], map((String) row[3]), (Long) row[4], e.actorUserId());
        }
        jdbc.sql("""
                UPDATE acct.coa_segment_change SET status = :st, decided_by = :by, decided_at = :at, decision_reason = :r WHERE id = :id""")
                .param("st", status).param("by", e.outcome() == WorkflowEvents.Outcome.CANCELLED ? null : e.actorUserId())
                .param("at", utc(clock.now())).param("r", e.reason()).param("id", row[0]).update();
        audit.record(AuditEntry.of("accounting", "coa", "COA_SEGMENT_CHANGE_" + status).object("CoaSegmentChange", e.documentRef())
                .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    private void apply(String target, String action, Map<String, Object> p, long requestedBy, Long approver) {
        var now = utc(clock.now());
        switch (target + ":" + action) {
            case "SEGMENT:CREATE" -> jdbc.sql("""
                    INSERT INTO acct.coa_segment (public_id, code, name, description, seq, min_length, max_length, required, valid_from, valid_to,
                                                  created_by, created_at, approved_by, approved_at)
                    VALUES (NEWID(), :code, :name, :d, :seq, :min, :max, :req, :from, :to, :by, :at, :ap, :now)""")
                    .param("code", p.get("code")).param("name", p.get("name")).param("d", p.get("description")).param("seq", p.get("seq"))
                    .param("min", p.get("minLength")).param("max", p.get("maxLength")).param("req", Boolean.TRUE.equals(p.get("required")))
                    .param("from", localDate(p.get("validFrom"))).param("to", localDate(p.get("validTo"))).param("by", requestedBy)
                    .param("at", now).param("ap", approver).param("now", now).update();
            case "SEGMENT:CHANGE", "SEGMENT:END" -> jdbc.sql("""
                    UPDATE acct.coa_segment SET name = COALESCE(:name, name), description = COALESCE(:d, description), seq = COALESCE(:seq, seq),
                           min_length = COALESCE(:min, min_length), max_length = COALESCE(:max, max_length), required = COALESCE(:req, required),
                           valid_to = COALESCE(:to, valid_to), approved_by = CASE WHEN created_by = :ap THEN approved_by ELSE :ap END,
                           approved_at = :now
                    WHERE code = :code""")
                    .param("code", p.get("code")).param("name", p.get("name")).param("d", p.get("description")).param("seq", p.get("seq"))
                    .param("min", p.get("minLength")).param("max", p.get("maxLength")).param("req", p.get("required"))
                    .param("to", localDate(p.get("validTo"))).param("ap", approver).param("now", now).update();
            case "VALUE:CREATE" -> jdbc.sql("""
                    INSERT INTO acct.coa_segment_value (public_id, segment_code, code, name, description, parent_code, valid_from, valid_to,
                                                        created_by, created_at, approved_by, approved_at)
                    VALUES (NEWID(), :s, :code, :name, :d, :parent, :from, :to, :by, :at, :ap, :now)""")
                    .param("s", p.get("segmentCode")).param("code", p.get("code")).param("name", p.get("name")).param("d", p.get("description"))
                    .param("parent", p.get("parentCode")).param("from", localDate(p.get("validFrom"))).param("to", localDate(p.get("validTo")))
                    .param("by", requestedBy).param("at", now).param("ap", approver).param("now", now).update();
            case "VALUE:CHANGE", "VALUE:END" -> jdbc.sql("""
                    UPDATE acct.coa_segment_value SET name = COALESCE(:name, name), description = COALESCE(:d, description),
                           parent_code = COALESCE(:parent, parent_code), valid_to = COALESCE(:to, valid_to),
                           approved_by = CASE WHEN created_by = :ap THEN approved_by ELSE :ap END, approved_at = :now
                    WHERE segment_code = :s AND code = :code""")
                    .param("s", p.get("segmentCode")).param("code", p.get("code")).param("name", p.get("name")).param("d", p.get("description"))
                    .param("parent", p.get("parentCode")).param("to", localDate(p.get("validTo"))).param("ap", approver).param("now", now).update();
            case "RULE:CREATE" -> {
                var accountId = jdbc.sql("SELECT id FROM acct.account WHERE code = :c").param("c", p.get("accountCode")).query(Long.class).single();
                var id = UUID.randomUUID();
                jdbc.sql("""
                        INSERT INTO acct.coa_segment_rule (public_id, account_id, segment_code, rule_type, applies_to, valid_from, reason,
                                                           created_by, created_at, approved_by, approved_at)
                        VALUES (:id, :a, :s, :t, :ap2, :from, :r, :by, :at, :ap, :now)""")
                        .param("id", id).param("a", accountId).param("s", p.get("segmentCode")).param("t", p.get("ruleType"))
                        .param("ap2", p.get("appliesTo")).param("from", localDate(p.get("validFrom")))
                        .param("r", p.get("reason") == null ? "Approved rule" : p.get("reason"))
                        .param("by", requestedBy).param("at", now).param("ap", approver).param("now", now).update();
                var ruleId = jdbc.sql("SELECT id FROM acct.coa_segment_rule WHERE public_id = :id").param("id", id).query(Long.class).single();
                @SuppressWarnings("unchecked")
                var values = (List<String>) p.getOrDefault("values", List.of());
                for (var val : values) {
                    jdbc.sql("INSERT INTO acct.coa_segment_rule_value (rule_id, segment_code, value_code) VALUES (:r, :s, :v)")
                            .param("r", ruleId).param("s", p.get("segmentCode")).param("v", val).update();
                }
            }
            case "RULE:END" -> jdbc.sql("UPDATE acct.coa_segment_rule SET valid_to = :to WHERE public_id = :id AND valid_to IS NULL")
                    .param("to", localDate(p.get("validTo"))).param("id", UUID.fromString((String) p.get("ruleId"))).update();
            default -> throw new IllegalStateException(target + ":" + action);
        }
    }

    // --- checks at entry, upload and posting (TOR 3.6) ---

    /** A line to check: its number, account, segment values and whether it was entered (manual or uploaded journal). */
    record LineToCheck(int lineNo, long accountId, String accountCode, Map<String, String> segments) {
    }

    /** Whether any segment is defined at all (nothing to check otherwise). */
    boolean anySegments() {
        return jdbc.sql("SELECT COUNT(*) FROM acct.coa_segment").query(Long.class).single() > 0;
    }

    /** What is wrong with the lines' segment values on {@code date}; {@code entered} for manual and uploaded journals. */
    List<DomainException.Violation> check(LocalDate date, boolean entered, List<LineToCheck> lines) {
        var problems = new ArrayList<DomainException.Violation>();
        var given = lines.stream().anyMatch(l -> l.segments() != null && !l.segments().isEmpty());
        if (!given && !anySegments()) {
            return problems;
        }
        record Seg(String code, String name, int min, int max, boolean required, LocalDate from, LocalDate to) {
        }
        var segs = new HashMap<String, Seg>();
        jdbc.sql("SELECT code, name, min_length, max_length, required, valid_from, valid_to FROM acct.coa_segment")
                .query((rs, n) -> new Seg(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getBoolean(5), date(rs, 6), date(rs, 7)))
                .list().forEach(s -> segs.put(s.code(), s));
        // rules in force on the date, by account
        record Rule(long id, String segment, String type, boolean all) {
        }
        var rulesByAccount = new HashMap<Long, List<Rule>>();
        jdbc.sql("""
                SELECT id, account_id, segment_code, rule_type, applies_to FROM acct.coa_segment_rule
                WHERE valid_from <= :d AND (valid_to IS NULL OR valid_to >= :d)""").param("d", date)
                .query((rs, n) -> Map.entry(rs.getLong(2), new Rule(rs.getLong(1), rs.getString(3), rs.getString(4), "ALL".equals(rs.getString(5)))))
                .list().forEach(e -> rulesByAccount.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        var allowed = new HashMap<Long, Set<String>>();
        if (!rulesByAccount.isEmpty()) {
            jdbc.sql("SELECT rule_id, value_code FROM acct.coa_segment_rule_value").query((rs, n) -> Map.entry(rs.getLong(1), rs.getString(2)))
                    .list().forEach(e -> allowed.computeIfAbsent(e.getKey(), k -> new java.util.HashSet<>()).add(e.getValue()));
        }
        var chains = new HashMap<Long, List<Long>>();
        for (var l : lines) {
            var at = "Line " + l.lineNo() + ": ";
            var values = l.segments() == null ? Map.<String, String>of() : l.segments();
            for (var e : values.entrySet()) {
                var s = segs.get(e.getKey());
                if (s == null || s.from().isAfter(date) || (s.to() != null && s.to().isBefore(date))) {
                    problems.add(v("lines", "UNKNOWN_SEGMENT", at + "segment " + e.getKey() + " is not in force on " + date));
                    continue;
                }
                var ok = jdbc.sql("""
                        SELECT COUNT(*) FROM acct.coa_segment_value WHERE segment_code = :s AND code = :c
                          AND valid_from <= :d AND (valid_to IS NULL OR valid_to >= :d)""")
                        .param("s", e.getKey()).param("c", e.getValue()).param("d", date).query(Long.class).single() > 0;
                if (!ok) {
                    problems.add(v("lines", "SEGMENT_VALUE_NOT_LISTED", at + e.getValue() + " is not on the list of " + s.name()
                            + " values in force on " + date));
                }
            }
            if (entered) {
                segs.values().stream().filter(s -> s.required() && !s.from().isAfter(date) && (s.to() == null || !s.to().isBefore(date))
                        && !values.containsKey(s.code()))
                        .forEach(s -> problems.add(v("lines", "SEGMENT_REQUIRED", at + s.name() + " is required")));
            }
            if (rulesByAccount.isEmpty()) {
                continue;
            }
            var decided = new java.util.HashSet<String>();
            for (var accountId : chains.computeIfAbsent(l.accountId(), id -> chain(id, date))) {
                for (var r : rulesByAccount.getOrDefault(accountId, List.of())) {
                    if (!decided.add(r.segment()) || (!r.all() && !entered)) {
                        continue;
                    }
                    var name = segs.containsKey(r.segment()) ? segs.get(r.segment()).name() : r.segment();
                    var value = values.get(r.segment());
                    switch (r.type()) {
                        case "REQUIRED" -> {
                            if (value == null) {
                                problems.add(v("lines", "SEGMENT_REQUIRED", at + "account " + l.accountCode() + " requires " + name));
                            }
                        }
                        case "FORBIDDEN" -> {
                            if (value != null) {
                                problems.add(v("lines", "SEGMENT_FORBIDDEN", at + "account " + l.accountCode() + " takes no " + name));
                            }
                        }
                        default -> {
                            if (value != null && !allowed.getOrDefault(r.id(), Set.of()).contains(value)) {
                                problems.add(v("lines", "SEGMENT_VALUE_NOT_ALLOWED", at + "account " + l.accountCode() + " takes only "
                                        + String.join(", ", new java.util.TreeSet<>(allowed.getOrDefault(r.id(), Set.of()))) + " for " + name));
                            }
                        }
                    }
                }
            }
        }
        return problems;
    }

    /** The account and its ancestors on {@code date}, nearest first. */
    private List<Long> chain(long accountId, LocalDate date) {
        return jdbc.sql("""
                WITH up AS (
                    SELECT v.account_id, v.parent_account_id, 0 AS depth FROM acct.account_version v
                    WHERE v.account_id = :id AND v.valid_from <= :d AND (v.valid_to IS NULL OR v.valid_to >= :d)
                    UNION ALL
                    SELECT p.account_id, p.parent_account_id, up.depth + 1 FROM up
                    JOIN acct.account_version p ON p.account_id = up.parent_account_id AND p.valid_from <= :d AND (p.valid_to IS NULL OR p.valid_to >= :d)
                    WHERE up.depth < 30)
                SELECT account_id FROM up ORDER BY depth""").param("id", accountId).param("d", date).query(Long.class).list();
    }

    /** Parses "PAP=310100100001000; GAME=LOTTO" (an upload cell) into segment values; problems go to {@code errors}. */
    static Map<String, String> parse(String cell, List<String> errors) {
        var out = new TreeMap<String, String>();
        if (cell == null || cell.isBlank()) {
            return out;
        }
        for (var part : cell.split("[;|]")) {
            if (part.isBlank()) {
                continue;
            }
            var eq = part.indexOf('=');
            if (eq <= 0 || eq == part.length() - 1) {
                errors.add("Write segments as SEGMENT=VALUE separated by ';' (\"" + part.trim() + "\")");
                continue;
            }
            var key = part.substring(0, eq).trim().toUpperCase(Locale.ROOT);
            if (out.put(key, part.substring(eq + 1).trim().toUpperCase(Locale.ROOT)) != null) {
                errors.add("Segment " + key + " is given twice");
            }
        }
        return out;
    }

    /**
     * Segment/value pairs that are on no list at all (whatever their dates): such a line cannot even be kept as a draft,
     * so it is refused when saved; values on a list but not in force are refused at submission and posting.
     */
    @Transactional(readOnly = true)
    public List<String> unlisted(Map<String, String> segmentValues) {
        var out = new ArrayList<String>();
        normalize(segmentValues).forEach((seg, val) -> {
            var known = jdbc.sql("SELECT COUNT(*) FROM acct.coa_segment_value WHERE segment_code = :s AND code = :v")
                    .param("s", seg).param("v", val).query(Integer.class).single() > 0;
            if (!known) {
                var segKnown = jdbc.sql("SELECT COUNT(*) FROM acct.coa_segment WHERE code = :s").param("s", seg).query(Integer.class).single() > 0;
                out.add(segKnown ? val + " is not on the list of values of segment " + seg : seg + " is not a segment of the chart");
            }
        });
        return out;
    }

    /** Segment values as entered: codes upper-cased, blanks dropped. */
    static Map<String, String> normalize(Map<String, String> in) {
        var out = new TreeMap<String, String>();
        if (in != null) {
            in.forEach((k, val) -> {
                if (k != null && !k.isBlank() && val != null && !val.isBlank()) {
                    out.put(k.trim().toUpperCase(Locale.ROOT), val.trim().toUpperCase(Locale.ROOT));
                }
            });
        }
        return out;
    }

    // --- report ---

    /** Posted amounts by segment value and account between two dates (TOR 3.1: the ledger reported by segment). */
    record SegmentBalance(String valueCode, String valueName, String accountCode, String accountName, BigDecimal debit, BigDecimal credit,
            BigDecimal net) {
    }

    record SegmentReport(String segmentCode, String segmentName, LocalDate from, LocalDate to, String fundCode, String namesAsOf,
            List<SegmentBalance> rows, BigDecimal totalDebit, BigDecimal totalCredit) {
    }

    /**
     * @param namesAsOf {@code REPORT_DATE} (default): account titles as they stood at {@code to}; {@code CURRENT}: as they
     *                  stand today (TOR 3.7: reports keep the structure of their date unless asked otherwise)
     */
    @Transactional(readOnly = true)
    public SegmentReport report(String segmentCode, LocalDate from, LocalDate to, String fundCode, String namesAsOf) {
        access.require(REPORT);
        var seg = segment(norm(segmentCode)).orElseThrow(() -> new Errors.NotFound("Segment " + segmentCode));
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_DATES", "Give a date range");
        }
        var current = "CURRENT".equalsIgnoreCase(namesAsOf);
        var nameDate = current ? clock.today() : to;
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var rows = jdbc.sql("""
                SELECT s.value_code, sv.name, a.code, n.name, SUM(l.debit), SUM(l.credit)
                FROM acct.journal_line_segment s
                JOIN acct.journal_line l ON l.id = s.journal_line_id
                JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                JOIN acct.coa_segment_value sv ON sv.segment_code = s.segment_code AND sv.code = s.value_code
                OUTER APPLY (SELECT TOP 1 x.name FROM acct.account_version x WHERE x.account_id = a.id AND x.valid_from <= :nd
                             ORDER BY x.valid_from DESC) n
                WHERE s.segment_code = :s AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :f AND :t
                  AND (:fund IS NULL OR l.fund_code = :fund)
                GROUP BY s.value_code, sv.name, a.code, n.name
                ORDER BY s.value_code, a.code""")
                .param("s", seg.code()).param("f", from).param("t", to).param("fund", fund).param("nd", nameDate)
                .query((rs, n) -> new SegmentBalance(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5),
                        rs.getBigDecimal(6), rs.getBigDecimal(5).subtract(rs.getBigDecimal(6))))
                .list();
        var dr = rows.stream().map(SegmentBalance::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        var cr = rows.stream().map(SegmentBalance::credit).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new SegmentReport(seg.code(), seg.name(), from, to, fund, current ? "CURRENT" : "REPORT_DATE", rows, dr, cr);
    }

    // --- helpers ---

    private Optional<SegmentView> segment(String code) {
        if (code == null) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT public_id, code, name, description, seq, min_length, max_length, required, valid_from, valid_to, created_by, created_at,
                       approved_by, approved_at FROM acct.coa_segment WHERE code = :c""").param("c", code)
                .query((rs, n) -> new SegmentView(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getBoolean(8), date(rs, 9), date(rs, 10), null, instant(rs, 12), null,
                        instant(rs, 14), 0))
                .optional();
    }

    private Optional<ValueView> value(String segmentCode, String code) {
        if (segmentCode == null || code == null) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT public_id, segment_code, code, name, description, parent_code, valid_from, valid_to, approved_at
                FROM acct.coa_segment_value WHERE segment_code = :s AND code = :c""").param("s", segmentCode).param("c", code)
                .query((rs, n) -> new ValueView(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), date(rs, 7), date(rs, 8), null, null, instant(rs, 9)))
                .optional();
    }

    private boolean usedAfter(String where, Map<String, Object> params, LocalDate lastDay) {
        var sql = jdbc.sql("SELECT COUNT(*) FROM acct.journal_line_segment l JOIN acct.journal_line jl ON jl.id = l.journal_line_id "
                + "JOIN acct.journal j ON j.id = jl.journal_id WHERE " + where + " AND j.posting_date > :last AND j.status NOT IN ('DRAFT', 'CANCELLED', 'REJECTED')") // drafts are checked again when submitted
                .param("last", lastDay);
        for (var e : params.entrySet()) {
            sql = sql.param(e.getKey(), e.getValue());
        }
        return sql.query(Long.class).single() > 0;
    }

    private int nextSeq() {
        return jdbc.sql("SELECT COALESCE(MAX(seq), 0) + 1 FROM acct.coa_segment").query(Integer.class).single();
    }

    private Map<String, Object> segmentMap(SegmentView s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", s.code());
        m.put("name", s.name());
        m.put("description", s.description());
        m.put("seq", s.seq());
        m.put("minLength", s.minLength());
        m.put("maxLength", s.maxLength());
        m.put("required", s.required());
        m.put("validFrom", s.validFrom().toString());
        m.put("validTo", s.validTo() == null ? null : s.validTo().toString());
        return m;
    }

    private Map<String, Object> valueMap(ValueView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("segmentCode", v.segmentCode());
        m.put("code", v.code());
        m.put("name", v.name());
        m.put("description", v.description());
        m.put("parentCode", v.parentCode());
        m.put("validFrom", v.validFrom().toString());
        m.put("validTo", v.validTo() == null ? null : v.validTo().toString());
        return m;
    }

    private static void text(List<DomainException.Violation> p, String field, String value, int max, boolean required) {
        if (required && (value == null || value.isBlank())) {
            p.add(v(field, "REQUIRED", "The " + field + " is required"));
        } else if (value != null && value.trim().length() > max) {
            p.add(v(field, "TOO_LONG", "The " + field + " is at most " + max + " characters"));
        }
    }

    private static void fail(List<DomainException.Violation> p, String code, String message) {
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation(code, message, p);
        }
    }

    private String userName(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("#" + id);
    }

    private String toJson(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> map(String s) {
        if (s == null) {
            return null;
        }
        try {
            return json.readValue(s, new TypeReference<Map<String, Object>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static LocalDate localDate(Object o) {
        return o == null ? null : LocalDate.parse(o.toString());
    }

    private static LocalDate date(ResultSet rs, int i) throws SQLException {
        var d = rs.getDate(i);
        return d == null ? null : d.toLocalDate();
    }

    /** Timestamps are kept in UTC (as JPA writes them, hibernate.jdbc.time_zone). */
    private static Instant instant(ResultSet rs, int i) throws SQLException {
        var t = rs.getObject(i, java.time.LocalDateTime.class);
        return t == null ? null : t.toInstant(java.time.ZoneOffset.UTC);
    }

    private static java.time.LocalDateTime utc(Instant i) {
        return java.time.LocalDateTime.ofInstant(i, java.time.ZoneOffset.UTC);
    }

    private static String norm(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }
}
