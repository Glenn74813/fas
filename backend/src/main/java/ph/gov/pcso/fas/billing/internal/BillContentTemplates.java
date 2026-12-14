package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
 * Saved bill templates (TOR 16.1, "system saves templates for generating billing statements"): the content of a bill
 * that billing staff issue again and again (customer, fund, billing office, particulars, narrative, collection
 * instructions, lines and the days until due), from which one-time bills and recurring schedules are generated. Not
 * the print layout ({@code bill.template}, approved through BILL_TEMPLATE). A template is retired, never deleted, so the
 * bills made from it keep their link; each use is counted.
 */
@Service
class BillContentTemplates {

    private static final Set<String> OPTIONAL = Set.of("customerId", "fundCode", "orgUnitId");

    private final JdbcClient jdbc;
    private final BillService bills;
    private final CustomerRepository customers;
    private final OrgDirectory org;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    BillContentTemplates(JdbcClient jdbc, BillService bills, CustomerRepository customers, OrgDirectory org, ObjectMapper json, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.bills = bills;
        this.customers = customers;
        this.org = org;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /**
     * @param customerId optional: a template for one customer (e.g. a lessee's rent) or for any customer
     * @param fundCode   optional: filled in when the bill is made if left out
     * @param orgUnitId  optional: the billing office
     */
    record ContentTemplateInput(String name, String description, UUID customerId, String fundCode, UUID orgUnitId, String particulars, String narrative,
            String collectionInstructions, List<BillService.LineInput> lines, Integer dueDays) {
    }

    record ContentTemplateView(UUID id, String name, String description, UUID customerId, String customerNo, String customerName, String fundCode,
            UUID orgUnitId, String orgUnitCode, String particulars, String narrative, String collectionInstructions, List<BillService.LineInput> lines,
            int dueDays, BigDecimal amount, String status, int timesUsed, String createdBy, Instant createdAt, String updatedBy, Instant updatedAt,
            int recurringSchedules) {
    }

    @Transactional(readOnly = true)
    public List<ContentTemplateView> list(boolean includeRetired) {
        var visible = access.requireAny(Bill.READ);
        var rows = jdbc.sql(SELECT + (includeRetired ? "" : " WHERE t.status = 'ACTIVE'") + " ORDER BY t.status, t.name").query(this::row).list();
        if (visible.everything()) {
            return rows;
        }
        var allowed = new java.util.HashSet<UUID>();
        jdbc.sql("SELECT public_id, org_unit_id, fund_code FROM bill.content_template").query(rs -> {
            if (usable(visible, rs.getObject(2, Long.class), rs.getString(3))) {
                allowed.add(UUID.fromString(rs.getString(1)));
            }
        });
        return rows.stream().filter(r -> allowed.contains(r.id())).toList();
    }

    /**
     * Inc 165: a template without an office is shared by every office; one of an office is that office's (any fund
     * of the grant there when it names no fund). Shared templates are kept by head office.
     */
    private static boolean usable(ph.gov.pcso.fas.shared.security.DataScope scope, Long unit, String fund) {
        return scope.everything() || unit == null || (fund == null ? scope.allowsUnit(unit) : scope.allows(unit, fund));
    }

    /** 404 unless the template is usable by the user under {@code permission}. */
    void requireUsable(String permission, Long unit, String fund) {
        if (!usable(access.requireAny(permission), unit, fund)) {
            throw access.outOfScope(permission, "Bill template");
        }
    }

    /** Keeping a template: an office's needs the permission there; a shared one (no office) needs it without an office limit. */
    private void requireKeeper(Long unit, String fund) {
        access.require(Bill.CREATE, AccessGuard.Scope.of(unit, unit == null ? null : fund));
    }

    private Object[] placement(UUID id) {
        return jdbc.sql("SELECT org_unit_id, fund_code FROM bill.content_template WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getObject(1, Long.class), rs.getString(2)}).optional().orElseThrow(() -> new Errors.NotFound("Bill template"));
    }

    @Transactional(readOnly = true)
    public ContentTemplateView get(UUID id) {
        access.requireAny(Bill.READ);
        var p = placement(id);
        requireUsable(Bill.READ, (Long) p[0], (String) p[1]);
        return find(id);
    }

    @Transactional
    public ContentTemplateView create(ContentTemplateInput in) {
        access.requireAny(Bill.CREATE);
        var v = validate(in, null);
        requireKeeper(v.unit(), v.fund());
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO bill.content_template (public_id, name, description, customer_id, fund_code, org_unit_id, particulars, narrative,
                    collection_instructions, lines_json, due_days, status, times_used, created_by, created_at, row_version)
                VALUES (:id, :name, :d, :c, :f, :u, :p, :n, :ci, :lines, :due, 'ACTIVE', 0, :by, :at, 0)""").param("id", id).param("name", v.name)
                .param("d", v.description).param("c", v.customer).param("f", v.fund).param("u", v.unit).param("p", v.particulars).param("n", v.narrative)
                .param("ci", v.instructions).param("lines", write(v.lines)).param("due", v.dueDays).param("by", currentUser.requireId()).param("at", now())
                .update();
        audit.record(AuditEntry.of(Bill.MODULE, "content-templates", "BILL_CONTENT_TEMPLATE_CREATED").object("BillContentTemplate", id).after(snapshot(v))
                .build());
        return find(id);
    }

    @Transactional
    public ContentTemplateView update(UUID id, ContentTemplateInput in) {
        access.requireAny(Bill.CREATE);
        var current = lock(id);
        requireUsable(Bill.CREATE, (Long) current.content().get("orgUnitId"), (String) current.content().get("fundCode"));
        requireKeeper((Long) current.content().get("orgUnitId"), (String) current.content().get("fundCode"));
        if (!"ACTIVE".equals(current.status())) {
            throw new Errors.Conflict("TEMPLATE_RETIRED", "A retired template is kept as it was; save a new one instead");
        }
        var v = validate(in, current.id());
        requireKeeper(v.unit(), v.fund());
        jdbc.sql("""
                UPDATE bill.content_template SET name = :name, description = :d, customer_id = :c, fund_code = :f, org_unit_id = :u, particulars = :p,
                    narrative = :n, collection_instructions = :ci, lines_json = :lines, due_days = :due, updated_by = :by, updated_at = :at,
                    row_version = row_version + 1
                WHERE public_id = :id""").param("name", v.name).param("d", v.description).param("c", v.customer).param("f", v.fund).param("u", v.unit)
                .param("p", v.particulars).param("n", v.narrative).param("ci", v.instructions).param("lines", write(v.lines)).param("due", v.dueDays)
                .param("by", currentUser.requireId()).param("at", now()).param("id", id).update();
        audit.record(AuditEntry.of(Bill.MODULE, "content-templates", "BILL_CONTENT_TEMPLATE_UPDATED").object("BillContentTemplate", id)
                .before(snapshot(current)).after(snapshot(v)).build());
        return find(id);
    }

    /** Retires a template: no new bills or schedules start from it; those made from it keep the link. */
    @Transactional
    public ContentTemplateView retire(UUID id, String reason) {
        access.requireAny(Bill.CREATE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the template is retired");
        }
        var current = lock(id);
        requireUsable(Bill.CREATE, (Long) current.content().get("orgUnitId"), (String) current.content().get("fundCode"));
        requireKeeper((Long) current.content().get("orgUnitId"), (String) current.content().get("fundCode"));
        if (!"ACTIVE".equals(current.status())) {
            throw new Errors.Conflict("TEMPLATE_RETIRED", "The template is already retired");
        }
        jdbc.sql("UPDATE bill.content_template SET status = 'RETIRED', updated_by = :by, updated_at = :at, row_version = row_version + 1 WHERE public_id = :id")
                .param("by", currentUser.requireId()).param("at", now()).param("id", id).update();
        audit.record(AuditEntry.of(Bill.MODULE, "content-templates", "BILL_CONTENT_TEMPLATE_RETIRED").object("BillContentTemplate", id)
                .reason(reason.trim()).build());
        return find(id);
    }

    /** What a one-time bill made straight from a template needs besides it: the date, and what the template leaves open. */
    record ContentTemplateBill(java.time.LocalDate billDate, UUID customerId, String fundCode, UUID orgUnitId) {
    }

    /** Drafts a one-time bill from the template (TOR 16.1); the draft is the caller's to review and finalize. */
    @Transactional
    public BillService.BillView draftBill(UUID id, ContentTemplateBill in) {
        access.requireAny(Bill.CREATE);
        var t = active(id);
        requireUsable(Bill.CREATE, t.orgUnitId(), t.fundCode());
        var date = in == null || in.billDate() == null ? clock.today() : in.billDate();
        var customer = in != null && in.customerId() != null ? in.customerId()
                : t.customerId() == null ? null : customers.findById(t.customerId()).map(Customer::getPublicId).orElse(null);
        var fund = in != null && in.fundCode() != null && !in.fundCode().isBlank() ? in.fundCode() : t.fundCode();
        var unit = in != null && in.orgUnitId() != null ? in.orgUnitId() : t.orgUnitId() == null ? null : org.unit(t.orgUnitId()).map(OrgDirectory.UnitRef::publicId)
                .orElse(null);
        return bills.create(new BillService.BillInput(customer, fund, unit, date, date.plusDays(t.dueDays()), t.particulars(), t.lines(), null, null, null,
                t.narrative(), t.instructions(), id));
    }

    /** The active template's content for a recurring schedule: its internal id and what it holds. */
    Stored active(UUID id) {
        var t = jdbc.sql("""
                SELECT id, status, customer_id, fund_code, org_unit_id, particulars, narrative, collection_instructions, lines_json, due_days, name
                FROM bill.content_template WHERE public_id = :id""").param("id", id)
                .query((rs, n) -> new Stored(rs.getLong(1), rs.getString(2), (Long) rs.getObject(3, Long.class), rs.getString(4),
                        (Long) rs.getObject(5, Long.class), rs.getString(6), rs.getString(7), rs.getString(8), read(rs.getString(9)), rs.getInt(10),
                        rs.getString(11)))
                .optional().orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_TEMPLATE", "Choose an active saved bill template"));
        if (!"ACTIVE".equals(t.status())) {
            throw new Errors.RuleViolation("UNKNOWN_TEMPLATE", "Choose an active saved bill template");
        }
        return t;
    }

    record Stored(long id, String status, Long customerId, String fundCode, Long orgUnitId, String particulars, String narrative, String instructions,
            List<BillService.LineInput> lines, int dueDays, String name) {
    }

    // --- validation ---

    private record Valid(String name, String description, Long customer, String fund, Long unit, String particulars, String narrative, String instructions,
            List<BillService.LineInput> lines, int dueDays) {
    }

    private Valid validate(ContentTemplateInput in, Long selfId) {
        var name = in.name() == null ? "" : in.name().strip();
        if (name.isEmpty() || name.length() > 200) {
            throw new Errors.RuleViolation("INVALID_NAME", "Name the template (up to 200 characters)");
        }
        var clash = jdbc.sql("SELECT id FROM bill.content_template WHERE name = :n AND status = 'ACTIVE'").param("n", name).query(Long.class).optional();
        if (clash.isPresent() && !clash.get().equals(selfId)) {
            throw new Errors.Conflict("DUPLICATE_TEMPLATE", "An active template is already named " + name);
        }
        var description = BillService.checkedText(in.description(), 1000, "description");
        var dueDays = in.dueDays() == null ? 30 : in.dueDays();
        if (dueDays < 0 || dueDays > 365) {
            throw new Errors.RuleViolation("INVALID_DUE_DAYS", "Bills fall due 0 to 365 days after their date");
        }
        var narrative = BillService.checkedText(in.narrative(), BillService.NARRATIVE_MAX, "narrative");
        var instructions = BillService.checkedText(in.collectionInstructions(), BillService.INSTRUCTIONS_MAX, "collection instructions");
        // the content must make a valid bill; customer, fund and office may be left for the bill
        var today = clock.today();
        try {
            bills.check(new BillService.BillInput(in.customerId(), in.fundCode(), in.orgUnitId(), today, today.plusDays(dueDays), in.particulars(), in.lines()));
        } catch (Errors.RuleViolation e) {
            var left = e.violations() == null ? List.<ph.gov.pcso.fas.shared.error.DomainException.Violation>of()
                    : e.violations().stream().filter(x -> !(OPTIONAL.contains(x.field()) && given(in, x.field()) == null)).toList();
            if (e.violations() == null || e.violations().isEmpty() || !left.isEmpty()) {
                throw left.isEmpty() ? e : new Errors.RuleViolation("INVALID_TEMPLATE", "The template has errors", left);
            }
            if (gross(in.lines()).signum() <= 0) {
                throw new Errors.RuleViolation("INVALID_BILL", "A bill must come to more than zero");
            }
        }
        Long customer = null;
        if (in.customerId() != null) {
            customer = customers.findByPublicId(in.customerId()).orElseThrow(() -> new Errors.NotFound("Customer")).getId();
        }
        Long unit = in.orgUnitId() == null ? null : org.unitOn(in.orgUnitId(), today).orElseThrow(() -> new Errors.NotFound("Office")).id();
        var fund = in.fundCode() == null || in.fundCode().isBlank() ? null : in.fundCode().trim().toUpperCase(Locale.ROOT);
        var lines = in.lines().stream().map(l -> new BillService.LineInput(up(l.kind(), "ITEM"), up(l.component(), "PRINCIPAL"), up(l.revenueCode(), null),
                l.description().strip(), l.quantity(), l.unitPrice(), l.discount(), l.taxCode() == null || l.taxCode().isBlank() ? null : up(l.taxCode(), null)))
                .toList();
        return new Valid(name, description, customer, fund, unit, in.particulars().strip(), narrative, instructions, lines, dueDays);
    }

    private static Object given(ContentTemplateInput in, String field) {
        return switch (field) {
            case "customerId" -> in.customerId();
            case "fundCode" -> in.fundCode() == null || in.fundCode().isBlank() ? null : in.fundCode();
            default -> in.orgUnitId();
        };
    }

    private static String up(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s.trim().toUpperCase(Locale.ROOT);
    }

    // --- reading ---

    private static final String SELECT = """
            SELECT t.public_id, t.name, t.description, c.public_id AS customer_id, c.customer_no, c.name AS customer_name, t.fund_code, t.org_unit_id,
                t.particulars, t.narrative, t.collection_instructions, t.lines_json, t.due_days, t.status, t.times_used, cu.display_name AS created_by,
                t.created_at, uu.display_name AS updated_by, t.updated_at,
                (SELECT COUNT(*) FROM bill.recurring_bill r WHERE r.content_template_id = t.id) AS schedules
            FROM bill.content_template t LEFT JOIN bill.customer c ON c.id = t.customer_id JOIN iam.fas_user cu ON cu.id = t.created_by
                LEFT JOIN iam.fas_user uu ON uu.id = t.updated_by""";

    private ContentTemplateView find(UUID id) {
        return jdbc.sql(SELECT + " WHERE t.public_id = :id").param("id", id).query(this::row).optional()
                .orElseThrow(() -> new Errors.NotFound("Bill template"));
    }

    private ContentTemplateView row(ResultSet rs, int n) throws SQLException {
        var unitId = (Long) rs.getObject("org_unit_id", Long.class);
        var unit = unitId == null ? null : org.unit(unitId).orElse(null);
        var customer = rs.getString("customer_id");
        var lines = read(rs.getString("lines_json"));
        return new ContentTemplateView(UUID.fromString(rs.getString("public_id")), rs.getString("name"), rs.getString("description"),
                customer == null ? null : UUID.fromString(customer), rs.getString("customer_no"), rs.getString("customer_name"), rs.getString("fund_code"),
                unit == null ? null : unit.publicId(), unit == null ? null : unit.code(), rs.getString("particulars"), rs.getString("narrative"),
                rs.getString("collection_instructions"), lines, rs.getInt("due_days"), gross(lines), rs.getString("status"), rs.getInt("times_used"),
                rs.getString("created_by"), instant(rs.getObject("created_at", LocalDateTime.class)), rs.getString("updated_by"),
                instant(rs.getObject("updated_at", LocalDateTime.class)), rs.getInt("schedules"));
    }

    private record Current(long id, String status, Map<String, Object> content) {
    }

    private Current lock(UUID id) {
        return jdbc.sql("""
                SELECT id, status, name, description, customer_id, fund_code, org_unit_id, particulars, narrative, collection_instructions, lines_json, due_days
                FROM bill.content_template WITH (UPDLOCK, ROWLOCK) WHERE public_id = :id""").param("id", id).query((rs, n) -> {
                    var m = new LinkedHashMap<String, Object>();
                    m.put("name", rs.getString(3));
                    m.put("description", rs.getString(4));
                    m.put("customerId", rs.getObject(5, Long.class));
                    m.put("fundCode", rs.getString(6));
                    m.put("orgUnitId", rs.getObject(7, Long.class));
                    m.put("particulars", rs.getString(8));
                    m.put("narrative", rs.getString(9));
                    m.put("collectionInstructions", rs.getString(10));
                    m.put("lines", rs.getString(11));
                    m.put("dueDays", rs.getInt(12));
                    return new Current(rs.getLong(1), rs.getString(2), m);
                }).optional().orElseThrow(() -> new Errors.NotFound("Bill template"));
    }

    private static Map<String, Object> snapshot(Current c) {
        return c.content();
    }

    private Map<String, Object> snapshot(Valid v) {
        var m = new LinkedHashMap<String, Object>();
        m.put("name", v.name());
        m.put("description", v.description());
        m.put("customerId", v.customer());
        m.put("fundCode", v.fund());
        m.put("orgUnitId", v.unit());
        m.put("particulars", v.particulars());
        m.put("narrative", v.narrative());
        m.put("collectionInstructions", v.instructions());
        m.put("lines", write(v.lines()));
        m.put("dueDays", v.dueDays());
        return m;
    }

    static BigDecimal gross(List<BillService.LineInput> lines) {
        return lines.stream().map(l -> l.quantity().multiply(l.unitPrice()).subtract(l.discount() == null ? BigDecimal.ZERO : l.discount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
    }

    String write(List<BillService.LineInput> lines) {
        try {
            return json.writeValueAsString(lines);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    List<BillService.LineInput> read(String value) {
        try {
            return new ArrayList<>(json.readValue(value, new TypeReference<List<BillService.LineInput>>() {
            }));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
