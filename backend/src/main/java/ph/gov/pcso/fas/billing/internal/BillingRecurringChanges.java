package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Changes to a recurring bill schedule (TOR 16.1): its lines, wording, collection instructions, end date, days until due
 * and whether bills are finalized at once, each with its reason and the schedule before and after
 * ({@code bill.recurring_change}); the next bill dates previewed; and the bills the schedule has raised. Bills already
 * raised are not touched: a change applies from the next bill.
 */
@Service
class BillingRecurringChanges {

    private final JdbcClient jdbc;
    private final BillingStatements statements;
    private final BillService bills;
    private final CustomerRepository customers;
    private final OrgDirectory org;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    BillingRecurringChanges(JdbcClient jdbc, BillingStatements statements, BillService bills, CustomerRepository customers, OrgDirectory org,
            ObjectMapper json, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.statements = statements;
        this.bills = bills;
        this.customers = customers;
        this.org = org;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** The schedule as it should read from now on: every field is replaced (an empty narrative, instructions or end date clears it). */
    record RecurringEdit(String particulars, String narrative, String collectionInstructions, List<BillService.LineInput> lines, LocalDate endDate,
            int dueDays, boolean autoFinalize, String reason) {
    }

    record RecurringChangeView(Instant changedAt, String changedBy, String reason, Map<String, Object> before, Map<String, Object> after) {
    }

    record RecurringBillDate(LocalDate billDate, LocalDate dueDate) {
    }

    record RecurringBillRaised(UUID id, String billNo, String status, LocalDate billDate, LocalDate dueDate, BigDecimal total, BigDecimal balance) {
    }

    @Transactional(readOnly = true)
    public BillingStatements.RecurringView get(UUID id) {
        access.requireAny(Bill.READ);
        internalId(id, Bill.READ);
        return statements.recurring(id);
    }

    @Transactional
    public BillingStatements.RecurringView edit(UUID id, RecurringEdit in) {
        access.requireAny(Bill.CREATE);
        var reason = in.reason() == null ? "" : in.reason().strip();
        if (reason.isEmpty() || reason.length() > 1000) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the schedule is changed (up to 1,000 characters)");
        }
        var r = jdbc.sql("""
                SELECT id, customer_id, fund_code, org_unit_id, particulars, narrative, collection_instructions, lines_json, end_date, due_days, auto_finalize,
                    status, next_bill_date
                FROM bill.recurring_bill WITH (UPDLOCK, ROWLOCK) WHERE public_id = :id""").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getString(6),
                        rs.getString(7), rs.getString(8), rs.getObject(9, LocalDate.class), rs.getInt(10), rs.getBoolean(11), rs.getString(12),
                        rs.getObject(13, LocalDate.class)})
                .optional().orElseThrow(() -> new Errors.NotFound("Recurring bill"));
        access.requireRecord(Bill.CREATE, (Long) r[3], (String) r[2], "Recurring bill");
        if ("ENDED".equals(r[11])) {
            throw new Errors.Conflict("RECURRING_ENDED", "The schedule has ended; set up a new one");
        }
        var next = (LocalDate) r[12];
        if (in.endDate() != null && in.endDate().isBefore(next)) {
            throw new Errors.RuleViolation("INVALID_DATES", "The last bill date cannot be before the next bill on " + next + "; to stop billing, end the schedule");
        }
        if (in.dueDays() < 0 || in.dueDays() > 365) {
            throw new Errors.RuleViolation("INVALID_DUE_DAYS", "Bills fall due 0 to 365 days after their date");
        }
        var narrative = BillService.checkedText(in.narrative(), BillService.NARRATIVE_MAX, "narrative");
        var instructions = BillService.checkedText(in.collectionInstructions(), BillService.INSTRUCTIONS_MAX, "collection instructions");
        // the schedule's next bill must still be a valid bill
        var customer = customers.findById((Long) r[1]).orElseThrow().getPublicId();
        var unit = org.unit((Long) r[3]).orElseThrow().publicId();
        bills.check(new BillService.BillInput(customer, (String) r[2], unit, next, next.plusDays(in.dueDays()), in.particulars(), in.lines()));
        var before = content((String) r[4], (String) r[5], (String) r[6], read((String) r[7]), (LocalDate) r[8], (int) r[9], (boolean) r[10]);
        var lines = normalized(in.lines());
        var after = content(in.particulars().strip(), narrative, instructions, lines, in.endDate(), in.dueDays(), in.autoFinalize());
        var changedBefore = new LinkedHashMap<String, Object>();
        var changedAfter = new LinkedHashMap<String, Object>();
        before.forEach((k, v) -> {
            if (!Objects.equals(v, after.get(k))) {
                changedBefore.put(k, v);
                changedAfter.put(k, after.get(k));
            }
        });
        if (changedAfter.isEmpty()) {
            throw new Errors.RuleViolation("NO_CHANGE", "Nothing in the schedule was changed");
        }
        var at = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        var by = currentUser.requireId();
        jdbc.sql("""
                UPDATE bill.recurring_bill SET particulars = :p, narrative = :n, collection_instructions = :ci, lines_json = :lines, end_date = :end,
                    due_days = :due, auto_finalize = :auto, updated_by = :by, updated_at = :at, row_version = row_version + 1
                WHERE id = :id""").param("p", in.particulars().strip()).param("n", narrative).param("ci", instructions).param("lines", write(lines))
                .param("end", in.endDate()).param("due", in.dueDays()).param("auto", in.autoFinalize()).param("by", by).param("at", at).param("id", r[0])
                .update();
        jdbc.sql("""
                INSERT INTO bill.recurring_change (recurring_id, changed_by, changed_at, reason, before_json, after_json)
                VALUES (:r, :by, :at, :why, :b, :a)""").param("r", r[0]).param("by", by).param("at", at).param("why", reason)
                .param("b", write(changedBefore)).param("a", write(changedAfter)).update();
        audit.record(AuditEntry.of(Bill.MODULE, "recurring", "RECURRING_BILL_CHANGED").object("RecurringBill", id).reason(reason).before(changedBefore)
                .after(changedAfter).build());
        return statements.recurring(id);
    }

    /** Each change, newest first, with only the fields it changed. */
    @Transactional(readOnly = true)
    public List<RecurringChangeView> changes(UUID id) {
        access.requireAny(Bill.READ);
        var internal = internalId(id, Bill.READ);
        return jdbc.sql("""
                SELECT x.changed_at, u.display_name, x.reason, x.before_json, x.after_json
                FROM bill.recurring_change x JOIN iam.fas_user u ON u.id = x.changed_by WHERE x.recurring_id = :r ORDER BY x.id DESC""")
                .param("r", internal).query((rs, n) -> new RecurringChangeView(rs.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getString(2),
                        rs.getString(3), map(rs.getString(4)), map(rs.getString(5)))).list();
    }

    /** The next bill dates of an active or paused schedule (up to {@code count}, at most 36), within its end date. */
    @Transactional(readOnly = true)
    public List<RecurringBillDate> preview(UUID id, Integer count) {
        access.requireAny(Bill.READ);
        internalId(id, Bill.READ);
        var n = count == null ? 12 : Math.max(1, Math.min(36, count));
        var r = jdbc.sql("SELECT next_bill_date, end_date, frequency, due_days, status FROM bill.recurring_bill WHERE public_id = :id").param("id", id)
                .query((rs, k) -> new Object[] {rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getInt(4),
                        rs.getString(5)})
                .optional().orElseThrow(() -> new Errors.NotFound("Recurring bill"));
        var out = new ArrayList<RecurringBillDate>();
        if ("ENDED".equals(r[4])) {
            return out;
        }
        var date = (LocalDate) r[0];
        var end = (LocalDate) r[1];
        while (out.size() < n && (end == null || !date.isAfter(end))) {
            out.add(new RecurringBillDate(date, date.plusDays((int) r[3])));
            date = BillingStatements.next(date, (String) r[2]);
        }
        return out;
    }

    /** The bills the schedule raised, newest first. */
    @Transactional(readOnly = true)
    public List<RecurringBillRaised> raised(UUID id) {
        access.requireAny(Bill.READ);
        var internal = internalId(id, Bill.READ);
        return jdbc.sql("""
                SELECT public_id, bill_no, status, bill_date, due_date, total, total - paid FROM bill.billing_statement
                WHERE recurring_id = :r ORDER BY bill_date DESC, id DESC""").param("r", internal)
                .query((rs, n) -> new RecurringBillRaised(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class),
                        rs.getObject(5, LocalDate.class), rs.getBigDecimal(6).setScale(2, java.math.RoundingMode.HALF_UP),
                        rs.getBigDecimal(7).setScale(2, java.math.RoundingMode.HALF_UP)))
                .list();
    }

    /** The schedule's internal id, after checking it is in the user's offices and funds (Inc 165). */
    private long internalId(UUID id, String permission) {
        var r = jdbc.sql("SELECT id, org_unit_id, fund_code FROM bill.recurring_bill WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Recurring bill"));
        access.requireRecord(permission, (Long) r[1], (String) r[2], "Recurring bill");
        return (Long) r[0];
    }

    private Map<String, Object> content(String particulars, String narrative, String instructions, List<BillService.LineInput> lines, LocalDate end,
            int dueDays, boolean autoFinalize) {
        var m = new LinkedHashMap<String, Object>();
        m.put("particulars", particulars);
        m.put("narrative", narrative);
        m.put("collectionInstructions", instructions);
        m.put("lines", json.convertValue(normalized(lines), new TypeReference<List<Map<String, Object>>>() {
        }));
        m.put("endDate", end == null ? null : end.toString());
        m.put("dueDays", dueDays);
        m.put("autoFinalize", autoFinalize);
        return m;
    }

    private static List<BillService.LineInput> normalized(List<BillService.LineInput> lines) {
        return lines.stream().map(l -> new BillService.LineInput(up(l.kind(), "ITEM"), up(l.component(), "PRINCIPAL"), up(l.revenueCode(), null),
                l.description() == null ? null : l.description().strip(), plain(l.quantity()), plain(l.unitPrice()),
                l.discount() == null || l.discount().signum() == 0 ? null : plain(l.discount()), up(l.taxCode(), null))).toList();
    }

    private static BigDecimal plain(BigDecimal v) {
        if (v == null) {
            return null;
        }
        var s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    private static String up(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s.trim().toUpperCase(Locale.ROOT);
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<BillService.LineInput> read(String value) {
        try {
            return json.readValue(value, new TypeReference<List<BillService.LineInput>>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> map(String value) {
        try {
            return json.readValue(value, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
