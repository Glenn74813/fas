package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * The billing statement features of TOR 16:
 * <ul>
 * <li><b>Internal customers and grouped accounts</b> (16.1, 16.3): a PCSO office billed as a customer; accounts under a
 * parent customer, consolidated in its statement.</li>
 * <li><b>Recurring bills</b> (16.1): a schedule raises a bill each period from its lines (drafts to review, or finalized
 * at once), by a daily job and on demand.</li>
 * <li><b>Penalties on late payment</b> (16.1): the approved {@code bill.late-payment-penalty} computes, per overdue
 * bill, the unpaid principal x rate x months late less penalties already billed; the officer adjusts the amount (with a
 * reason) and raises a penalty bill.</li>
 * <li><b>Corrections</b> (16.4): a bill is corrected by a new draft that replaces it; the original's cancellation is
 * requested at the same time and the correction is finalized once it is approved. Each bill shows its history.</li>
 * <li><b>Statements of account</b> (16.2, 16.3): for one customer (consolidated with its accounts), a range of customer
 * numbers, the customers billed by one office, or delinquent accounts only.</li>
 * </ul>
 */
@Service
class BillingStatements {

    static final String PENALTY_KEY = "bill.late-payment-penalty";
    private static final Set<String> OPEN = Set.of("FINALIZED", "SENT", "PARTIALLY_PAID");

    private final JdbcClient jdbc;
    private final BillService bills;
    private final CustomerRepository customers;
    private final OrgDirectory org;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate each;
    private final BillContentTemplates templates;
    private final BillingChargeAdjustments adjustments;

    BillingStatements(JdbcClient jdbc, BillService bills, CustomerRepository customers, OrgDirectory org, ConfigLookup config, ObjectMapper json,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, PlatformTransactionManager txManager,
            BillContentTemplates templates, BillingChargeAdjustments adjustments) {
        this.templates = templates;
        this.adjustments = adjustments;
        this.jdbc = jdbc;
        this.bills = bills;
        this.customers = customers;
        this.org = org;
        this.config = config;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.each = new TransactionTemplate(txManager);
        this.each.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // --- internal customers and grouped accounts ---

    record InternalInput(String customerNo, String name, UUID orgUnitId) {
    }

    @Transactional
    public MasterService.CustomerView internalCustomer(InternalInput in) {
        access.requireAny(Bill.CUSTOMER_MANAGE); // customers are shared master data (Inc 165)
        var unit = in.orgUnitId() == null ? java.util.Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), clock.today());
        if (unit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the PCSO office billed");
        }
        var no = in.customerNo() == null ? "" : in.customerNo().trim().toUpperCase(Locale.ROOT);
        if (!no.matches("^[A-Z0-9][A-Z0-9-]{0,29}$")) {
            throw new Errors.RuleViolation("INVALID_CUSTOMER_NO", "A customer number of up to 30 letters, digits or '-'");
        }
        if (customers.findByCustomerNo(no).isPresent()) {
            throw new Errors.Conflict("DUPLICATE_CUSTOMER", "Customer " + no + " exists");
        }
        var name = in.name() == null || in.name().isBlank() ? unit.get().code() + " (internal)" : in.name().trim();
        var c = new Customer(no, clock.now());
        c.edit(name, null, null, null, null, "INTERNAL", true, clock.now());
        c.internal(unit.get().id());
        customers.save(c);
        audit.record(AuditEntry.of(Bill.MODULE, "customers", "INTERNAL_CUSTOMER_CREATED").object("Customer", no).after(Map.of("office", unit.get().code())).build());
        return new MasterService.CustomerView(c.getPublicId(), c.getCustomerNo(), c.getName(), null, null, null, null, "INTERNAL", "ACTIVE");
    }

    /** Puts an account under a parent customer for consolidated statements (TOR 16.3); a null parent detaches it. */
    @Transactional
    public void groupAccount(UUID customerId, UUID parentId) {
        access.requireAny(Bill.CUSTOMER_MANAGE);
        var c = customers.findByPublicId(customerId).orElseThrow(() -> new Errors.NotFound("Customer"));
        Long parent = null;
        if (parentId != null) {
            var p = customers.findByPublicId(parentId).orElseThrow(() -> new Errors.NotFound("Parent customer"));
            if (p.getId().equals(c.getId()) || p.getParentId() != null) {
                throw new Errors.RuleViolation("INVALID_PARENT", "An account is grouped under a customer that is not itself an account of another");
            }
            if (jdbc.sql("SELECT COUNT(*) FROM bill.customer WHERE parent_id = :c").param("c", c.getId()).query(Long.class).single() > 0) {
                throw new Errors.RuleViolation("HAS_ACCOUNTS", c.getCustomerNo() + " has accounts of its own; groups are one level deep");
            }
            parent = p.getId();
        }
        c.groupUnder(parent);
        customers.save(c);
        audit.record(AuditEntry.of(Bill.MODULE, "customers", "ACCOUNT_GROUPED").object("Customer", c.getCustomerNo())
                .after(Map.of("parent", parentId == null ? "none" : parentId.toString())).build());
    }

    // --- recurring bills ---

    /**
     * @param collectionInstructions where and how to pay, printed on each bill (TOR 16.5); none takes the customer's or PCSO's default
     * @param contentTemplateId      the saved bill template the schedule is made from (TOR 16.1); what the input leaves out is taken from it
     */
    record RecurringInput(UUID customerId, String fundCode, UUID orgUnitId, String particulars, String narrative, List<BillService.LineInput> lines,
            String frequency, LocalDate firstBillDate, LocalDate endDate, int dueDays, boolean autoFinalize, String collectionInstructions,
            UUID contentTemplateId) {

        RecurringInput(UUID customerId, String fundCode, UUID orgUnitId, String particulars, String narrative, List<BillService.LineInput> lines,
                String frequency, LocalDate firstBillDate, LocalDate endDate, int dueDays, boolean autoFinalize) {
            this(customerId, fundCode, orgUnitId, particulars, narrative, lines, frequency, firstBillDate, endDate, dueDays, autoFinalize, null, null);
        }
    }

    record RecurringView(UUID id, String customerNo, String customerName, String fundCode, String orgUnitCode, String particulars, String frequency,
            LocalDate nextBillDate, LocalDate endDate, int dueDays, boolean autoFinalize, String status, int billsRaised, BigDecimal amountPerBill,
            String narrative, String collectionInstructions, List<BillService.LineInput> lines, String contentTemplateName, int changes) {
    }

    record Generated(int raised, int finalized, List<String> billNos, List<String> problems) {
    }

    @Transactional
    public RecurringView createRecurring(RecurringInput given) {
        access.requireAny(Bill.CREATE);
        var template = given.contentTemplateId() == null ? null : templates.active(given.contentTemplateId());
        if (template != null) {
            templates.requireUsable(Bill.CREATE, template.orgUnitId(), template.fundCode());
        }
        var in = template == null ? given : fromTemplate(given, template);
        var freq = in.frequency() == null ? "" : in.frequency().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("MONTHLY", "QUARTERLY", "SEMI_ANNUAL", "ANNUAL").contains(freq)) {
            throw new Errors.RuleViolation("INVALID_FREQUENCY", "Bill MONTHLY, QUARTERLY, SEMI_ANNUAL or ANNUAL");
        }
        if (in.firstBillDate() == null || (in.endDate() != null && in.endDate().isBefore(in.firstBillDate()))) {
            throw new Errors.RuleViolation("INVALID_DATES", "Give the first bill date, on or before the end date");
        }
        if (in.dueDays() < 0 || in.dueDays() > 365) {
            throw new Errors.RuleViolation("INVALID_DUE_DAYS", "Bills fall due 0 to 365 days after their date");
        }
        var narrative = BillService.checkedText(in.narrative(), BillService.NARRATIVE_MAX, "narrative");
        var instructions = BillService.checkedText(in.collectionInstructions(), BillService.INSTRUCTIONS_MAX, "collection instructions");
        // the lines and header must make a valid bill
        var sample = bills.check(new BillService.BillInput(in.customerId(), in.fundCode(), in.orgUnitId(), in.firstBillDate(),
                in.firstBillDate().plusDays(in.dueDays()), in.particulars(), in.lines()));
        var customer = customers.findByPublicId(in.customerId()).orElseThrow();
        var unit = org.unitOn(in.orgUnitId(), in.firstBillDate()).orElseThrow();
        access.require(Bill.CREATE, ph.gov.pcso.fas.shared.security.AccessGuard.Scope.of(unit.id(), in.fundCode().trim().toUpperCase(Locale.ROOT)));
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO bill.recurring_bill (public_id, customer_id, fund_code, org_unit_id, particulars, narrative, lines_json, frequency, next_bill_date,
                    end_date, due_days, auto_finalize, status, bills_raised, owner_id, created_at, row_version, collection_instructions, content_template_id)
                VALUES (:id, :c, :f, :u, :p, :n, :lines, :freq, :next, :end, :due, :auto, 'ACTIVE', 0, :owner, :at, 0, :ci, :tpl)""").param("id", id)
                .param("c", customer.getId()).param("f", in.fundCode().trim().toUpperCase(Locale.ROOT)).param("u", unit.id()).param("p", in.particulars().trim())
                .param("n", narrative).param("lines", write(in.lines())).param("freq", freq).param("next", in.firstBillDate())
                .param("end", in.endDate()).param("due", in.dueDays()).param("auto", in.autoFinalize()).param("owner", currentUser.requireId())
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("ci", instructions)
                .param("tpl", template == null ? null : template.id()).update();
        audit.record(AuditEntry.of(Bill.MODULE, "recurring", "RECURRING_BILL_CREATED").object("RecurringBill", id)
                .after(Map.of("customer", customer.getCustomerNo(), "frequency", freq, "amount", sample.toPlainString())).build());
        return recurring(id);
    }

    /** The schedule's content from its saved template where the input leaves it out (TOR 16.1). */
    private RecurringInput fromTemplate(RecurringInput in, BillContentTemplates.Stored t) {
        var customer = in.customerId() != null ? in.customerId()
                : t.customerId() == null ? null : customers.findById(t.customerId()).map(Customer::getPublicId).orElse(null);
        var unit = in.orgUnitId() != null ? in.orgUnitId() : t.orgUnitId() == null ? null : org.unit(t.orgUnitId()).map(OrgDirectory.UnitRef::publicId).orElse(null);
        return new RecurringInput(customer, blank(in.fundCode()) != null ? in.fundCode() : t.fundCode(), unit,
                blank(in.particulars()) != null ? in.particulars() : t.particulars(), in.narrative() != null ? in.narrative() : t.narrative(),
                in.lines() != null && !in.lines().isEmpty() ? in.lines() : t.lines(), in.frequency(), in.firstBillDate(), in.endDate(), in.dueDays(),
                in.autoFinalize(), in.collectionInstructions() != null ? in.collectionInstructions() : t.instructions(), in.contentTemplateId());
    }

    @Transactional
    public RecurringView setRecurringStatus(UUID id, String status) {
        return setRecurringStatus(id, status, null);
    }

    /** Pauses, resumes or ends a schedule; the change is kept with its reason in the schedule's history (TOR 16.1). */
    @Transactional
    public RecurringView setRecurringStatus(UUID id, String status, String reason) {
        access.requireAny(Bill.CREATE);
        var s = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ACTIVE", "PAUSED", "ENDED").contains(s)) {
            throw new Errors.RuleViolation("INVALID_STATUS", "ACTIVE, PAUSED or ENDED");
        }
        var before = jdbc.sql("SELECT id, status, org_unit_id, fund_code FROM bill.recurring_bill WITH (UPDLOCK, ROWLOCK) WHERE public_id = :id").param("id", id)
                .query((rs, k) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Recurring bill"));
        access.requireRecord(Bill.CREATE, (Long) before[2], (String) before[3], "Recurring bill");
        var n = jdbc.sql("""
                UPDATE bill.recurring_bill SET status = :s, updated_by = :by, updated_at = :at, row_version = row_version + 1
                WHERE public_id = :id AND status <> 'ENDED'""").param("s", s).param("by", currentUser.requireId())
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("id", id).update();
        if (n != 1) {
            throw new Errors.Conflict("RECURRING_ENDED", "The schedule has ended");
        }
        if (!s.equals(before[1])) {
            var why = blank(reason) != null ? cut(reason.trim(), 1000) : switch (s) {
                case "PAUSED" -> "Paused";
                case "ACTIVE" -> "Resumed";
                default -> "Ended";
            };
            jdbc.sql("""
                    INSERT INTO bill.recurring_change (recurring_id, changed_by, changed_at, reason, before_json, after_json)
                    VALUES (:r, :by, :at, :why, :b, :a)""").param("r", before[0]).param("by", currentUser.requireId())
                    .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("why", why)
                    .param("b", "{\"status\":\"" + before[1] + "\"}").param("a", "{\"status\":\"" + s + "\"}").update();
        }
        audit.record(AuditEntry.of(Bill.MODULE, "recurring", "RECURRING_BILL_" + s).object("RecurringBill", id).reason(blank(reason)).build());
        return recurring(id);
    }

    @Transactional(readOnly = true)
    public List<RecurringView> recurringList() {
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(Bill.READ), "org_unit_id", "fund_code", "sc");
        return jdbc.sql("SELECT public_id FROM bill.recurring_bill WHERE " + f.sql() + " ORDER BY status, next_bill_date").params(f.params())
                .query(UUID.class).list().stream().map(this::recurring).toList();
    }

    /** Raises the bills of the caller's active schedules that are due on or before {@code asOf} (catching up at most 24 periods each). */
    public Generated generateDue(LocalDate asOf) {
        access.requireAny(Bill.CREATE); // each bill is checked against the schedule's office and fund when drafted
        return generateFor(currentUser.requireId(), asOf == null ? clock.today() : asOf);
    }

    Generated generateFor(long ownerId, LocalDate asOf) {
        var due = jdbc.sql("""
                SELECT id, public_id FROM bill.recurring_bill WHERE status = 'ACTIVE' AND owner_id = :o AND next_bill_date <= :d ORDER BY id""")
                .param("o", ownerId).param("d", asOf).query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2))}).list();
        int raised = 0;
        int finalized = 0;
        var numbers = new ArrayList<String>();
        var problems = new ArrayList<String>();
        for (var d : due) {
            for (int k = 0; k < 24; k++) {
                var r = jdbc.sql("""
                        SELECT r.customer_id, c.public_id, r.fund_code, r.org_unit_id, r.particulars, r.narrative, r.lines_json, r.frequency, r.next_bill_date,
                            r.end_date, r.due_days, r.auto_finalize, r.status, r.collection_instructions, t.public_id
                        FROM bill.recurring_bill r JOIN bill.customer c ON c.id = r.customer_id
                            LEFT JOIN bill.content_template t ON t.id = r.content_template_id AND t.status = 'ACTIVE'
                        WHERE r.id = :id""").param("id", d[0])
                        .query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getLong(4), rs.getString(5),
                                rs.getString(6), rs.getString(7), rs.getString(8), rs.getObject(9, LocalDate.class), rs.getObject(10, LocalDate.class),
                                rs.getInt(11), rs.getBoolean(12), rs.getString(13), rs.getString(14),
                                rs.getString(15) == null ? null : UUID.fromString(rs.getString(15))}).single();
                var date = (LocalDate) r[8];
                var end = (LocalDate) r[9];
                if (!"ACTIVE".equals(r[12]) || date.isAfter(asOf)) {
                    break;
                }
                if (end != null && date.isAfter(end)) {
                    jdbc.sql("UPDATE bill.recurring_bill SET status = 'ENDED', row_version = row_version + 1 WHERE id = :id").param("id", d[0]).update();
                    break;
                }
                var next = next(date, (String) r[7]);
                try {
                    var no = each.execute(s -> {
                        var unit = org.unit((Long) r[3]).orElseThrow().publicId();
                        var period = date.getYear() + "-" + String.format("%02d", date.getMonthValue());
                        var draft = bills.draftLinked(new BillService.BillInput((UUID) r[1], (String) r[2], unit, date, date.plusDays((int) r[10]),
                                cut(r[4] + " (" + period + ")", 1000), read((String) r[6]), null, null, null, null, (String) r[13], (UUID) r[14]),
                                (String) r[5], null, null, (Long) d[0]);
                        String number = null;
                        if ((boolean) r[11]) {
                            number = bills.finalizeBill(draft.id()).billNo();
                        }
                        jdbc.sql("""
                                UPDATE bill.recurring_bill SET next_bill_date = :next, bills_raised = bills_raised + 1,
                                    status = CASE WHEN end_date IS NOT NULL AND :next > end_date THEN 'ENDED' ELSE status END, row_version = row_version + 1
                                WHERE id = :id""").param("next", next).param("id", d[0]).update();
                        return number == null ? "draft " + draft.id() : number;
                    });
                    raised++;
                    if (!no.startsWith("draft ")) {
                        finalized++;
                    }
                    numbers.add(no);
                } catch (DomainException e) {
                    problems.add("Schedule " + d[1] + " (" + date + "): " + e.getMessage());
                    break;
                }
            }
        }
        return new Generated(raised, finalized, numbers, problems);
    }

    static LocalDate next(LocalDate date, String frequency) {
        return switch (frequency) {
            case "MONTHLY" -> date.plusMonths(1);
            case "QUARTERLY" -> date.plusMonths(3);
            case "SEMI_ANNUAL" -> date.plusMonths(6);
            default -> date.plusYears(1);
        };
    }

    RecurringView recurring(UUID id) {
        return jdbc.sql("""
                SELECT c.customer_no, c.name, r.fund_code, r.org_unit_id, r.particulars, r.frequency, r.next_bill_date, r.end_date, r.due_days, r.auto_finalize,
                    r.status, r.bills_raised, r.lines_json, r.narrative, r.collection_instructions, t.name,
                    (SELECT COUNT(*) FROM bill.recurring_change x WHERE x.recurring_id = r.id)
                FROM bill.recurring_bill r JOIN bill.customer c ON c.id = r.customer_id LEFT JOIN bill.content_template t ON t.id = r.content_template_id
                WHERE r.public_id = :id""").param("id", id)
                .query((rs, n) -> {
                    var lines = read(rs.getString(13));
                    return new RecurringView(id, rs.getString(1), rs.getString(2), rs.getString(3), org.unit(rs.getLong(4)).map(OrgDirectory.UnitRef::code)
                            .orElse(null), rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class), rs.getObject(8, LocalDate.class), rs.getInt(9),
                            rs.getBoolean(10), rs.getString(11), rs.getInt(12), gross(lines), rs.getString(14), rs.getString(15), lines, rs.getString(16),
                            rs.getInt(17));
                }).optional().orElseThrow(() -> new Errors.NotFound("Recurring bill"));
    }

    private static BigDecimal gross(List<BillService.LineInput> lines) {
        return lines.stream().map(l -> l.quantity().multiply(l.unitPrice()).subtract(l.discount() == null ? BigDecimal.ZERO : l.discount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    // --- penalties on late payment ---

    /**
     * A fee billed with a late-payment penalty (TOR 16.1), e.g. a collection or returned-check charge: a fixed amount, or a
     * rate of the unpaid principal.
     */
    record PenaltyFee(String code, String name, String revenueCode, BigDecimal amount, BigDecimal rate) {
    }

    /**
     * The approved {@code bill.late-payment-penalty}; {@code fees} is optional (rules approved before fees existed read as
     * none). Penalties already billed are the penalty lines (not the fees) of the bill's earlier penalty bills.
     */
    record PenaltyRule(BigDecimal ratePerMonth, Integer graceDays, String revenueCode, List<PenaltyFee> fees) {
    }

    /** A fee of the rule and its computed amount on one overdue bill. */
    record FeeProposal(String code, String name, BigDecimal computed, String basis) {
    }

    record PenaltyProposal(UUID billId, String billNo, String customerNo, String customerName, LocalDate dueDate, long daysLate, long monthsLate,
            BigDecimal unpaidPrincipal, BigDecimal alreadyBilled, BigDecimal computed, String customerType, List<FeeProposal> fees) {
    }

    /** A fee the officer chose to bill; no amount bills the computed one. */
    record PenaltyChargeInput(String code, BigDecimal amount) {
    }

    /**
     * @param amount the penalty; none bills the computed amount, 0 waives it (with a reason, approved)
     * @param fees   the fees of the rule to bill with it, each at its computed amount or another one (with a reason, approved)
     */
    record PenaltyBillInput(BigDecimal amount, String reason, LocalDate dueDate, List<PenaltyChargeInput> fees) {
    }

    @Transactional(readOnly = true)
    public List<PenaltyProposal> assessPenalties(LocalDate asOf) {
        return assess(asOf, -1L);
    }

    /** The penalty to resubmit a penalty bill with (CL-114): as assessed today, without the draft it replaces. */
    @Transactional(readOnly = true)
    public PenaltyProposal resubmitProposal(UUID draftBillId) {
        access.requireAny(Bill.READ);
        var adj = adjustments.forBill(draftBillId);
        var draft = bills.entity(draftBillId).orElseThrow();
        bills.requireBill(Bill.READ, draft);
        return assess(null, draft.getId()).stream().filter(p -> p.billId().equals(adj.ofBillId())).findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("NOT_OVERDUE", "The bill is no longer overdue beyond the grace period, or has no unpaid principal"));
    }

    private List<PenaltyProposal> assess(LocalDate asOf, long excludedBillId) {
        var office = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(Bill.READ), "b.org_unit_id", "b.fund_code", "sc");
        var date = asOf == null ? clock.today() : asOf;
        var rule = rule(date);
        var grace = rule.graceDays() == null ? 0 : rule.graceDays();
        return jdbc.sql("""
                SELECT b.public_id, b.bill_no, c.customer_no, c.name, b.due_date,
                    (SELECT COALESCE(SUM(l.total - l.paid), 0) FROM bill.billing_line l WHERE l.bill_id = b.id AND l.component = 'PRINCIPAL'),
                    (SELECT COALESCE(SUM(l.total), 0) FROM bill.billing_statement p JOIN bill.billing_line l ON l.bill_id = p.id
                     WHERE p.penalty_of_bill_id = b.id AND p.status <> 'CANCELLED' AND p.id <> :excluded AND l.charge_code = 'PENALTY'),
                    c.customer_type
                FROM bill.billing_statement b JOIN bill.customer c ON c.id = b.customer_id
                WHERE b.status IN ('FINALIZED', 'SENT', 'PARTIALLY_PAID') AND b.penalty_of_bill_id IS NULL AND DATEADD(DAY, :grace, b.due_date) < :d
                  AND %s
                ORDER BY b.due_date, b.bill_no""".formatted(office.sql())).params(office.params()).param("grace", grace).param("d", date).param("excluded", excludedBillId).query((rs, n) -> {
                    var due = rs.getObject(5, LocalDate.class);
                    var days = ChronoUnit.DAYS.between(due, date);
                    var months = (days + 29) / 30;
                    var unpaid = rs.getBigDecimal(6).setScale(2, RoundingMode.HALF_UP);
                    var billed = rs.getBigDecimal(7).setScale(2, RoundingMode.HALF_UP);
                    var computed = unpaid.multiply(rule.ratePerMonth()).multiply(BigDecimal.valueOf(months)).setScale(2, RoundingMode.HALF_UP).subtract(billed)
                            .max(BigDecimal.ZERO.setScale(2));
                    return new PenaltyProposal(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4), due, days, months, unpaid,
                            billed, computed, rs.getString(8), rule.fees().stream().map(f -> fee(f, unpaid)).toList());
                }).list().stream().filter(p -> p.unpaidPrincipal().signum() > 0).toList();
    }

    private static FeeProposal fee(PenaltyFee f, BigDecimal unpaid) {
        return f.amount() != null ? new FeeProposal(f.code(), f.name(), f.amount().setScale(2, RoundingMode.HALF_UP), "fixed")
                : new FeeProposal(f.code(), f.name(), unpaid.multiply(f.rate()).setScale(2, RoundingMode.HALF_UP),
                        f.rate().multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "% of the unpaid principal");
    }

    /** Raises a penalty bill on an overdue bill, for the computed amount or one the officer sets with a reason (TOR 16.1). */
    @Transactional
    public BillService.BillView penaltyBill(UUID billId, BigDecimal amount, String reason, LocalDate dueDate) {
        return penaltyBill(billId, new PenaltyBillInput(amount, reason, dueDate, List.of()));
    }

    /**
     * Raises a penalty bill on an overdue bill with the fees chosen (TOR 16.1). Each charge is billed at its computed
     * amount or at one the officer sets; if any differs, the reason is required and the bill waits for the adjustment's
     * approval by another person (workflow BILL_CHARGE_ADJUST) before it can be finalized.
     */
    @Transactional
    public BillService.BillView penaltyBill(UUID billId, PenaltyBillInput in) {
        access.requireAny(Bill.CREATE);
        var date = clock.today();
        bills.requireBill(Bill.CREATE, bills.entity(billId).orElseThrow(() -> new Errors.NotFound("Bill")));
        var proposal = assessPenalties(date).stream().filter(p -> p.billId().equals(billId)).findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("NOT_OVERDUE", "The bill is not overdue beyond the grace period, or has no unpaid principal"));
        var rule = rule(date);
        var reason = blank(in.reason());
        var charges = new ArrayList<Map<String, Object>>();
        var lines = new ArrayList<BillService.LineInput>();
        var penalty = in.amount() == null ? proposal.computed() : in.amount();
        var text = "Penalty on bill " + proposal.billNo() + ", " + proposal.monthsLate() + " month(s) late";
        charge(charges, lines, "PENALTY", "Late-payment penalty", rule.revenueCode(), proposal.computed(), penalty, text);
        var seen = new java.util.HashSet<String>();
        for (var c : in.fees() == null ? List.<PenaltyChargeInput>of() : in.fees()) {
            var code = c.code() == null ? "" : c.code().trim().toUpperCase(Locale.ROOT);
            var f = rule.fees().stream().filter(x -> x.code().equals(code)).findFirst()
                    .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_FEE", "Choose a fee of the approved " + PENALTY_KEY));
            if (!seen.add(code)) {
                throw new Errors.RuleViolation("DUPLICATE_FEE", f.name() + " is billed once");
            }
            var computed = fee(f, proposal.unpaidPrincipal()).computed();
            charge(charges, lines, f.code(), f.name(), f.revenueCode(), computed, c.amount() == null ? computed : c.amount(),
                    f.name() + " on bill " + proposal.billNo());
        }
        var computedTotal = charges.stream().map(m -> (BigDecimal) m.get("computed")).reduce(BigDecimal.ZERO, BigDecimal::add);
        var proposedTotal = charges.stream().map(m -> (BigDecimal) m.get("proposed")).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (proposedTotal.signum() <= 0) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "The penalty and fees come to nothing; there is no bill to raise");
        }
        var adjusted = charges.stream().anyMatch(m -> ((BigDecimal) m.get("computed")).compareTo((BigDecimal) m.get("proposed")) != 0);
        if (adjusted && reason == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the charges differ from the computed " + computedTotal.toPlainString()
                    + "; another person approves the adjustment before the bill is finalized");
        }
        var original = bills.entity(billId).orElseThrow();
        var customer = customers.findById(original.getCustomerId()).orElseThrow();
        var unit = org.unit(original.getOrgUnitId()).orElseThrow().publicId();
        var narrative = new StringBuilder(text + " (unpaid principal " + proposal.unpaidPrincipal().toPlainString() + " at "
                + rule.ratePerMonth().toPlainString() + " a month, computed " + proposal.computed().toPlainString() + ")");
        for (var m : charges.subList(1, charges.size())) {
            narrative.append("; ").append(m.get("name")).append(" ").append(((BigDecimal) m.get("proposed")).toPlainString());
        }
        if (reason != null) {
            narrative.append(". ").append(reason);
        }
        var due = in.dueDate() == null ? date.plusDays(15) : in.dueDate();
        var particulars = charges.size() > 1 ? "Penalty and fees on bill " + proposal.billNo() : text;
        var view = bills.draftLinked(new BillService.BillInput(customer.getPublicId(), original.getFundCode(), unit, date, due, particulars, lines),
                cut(narrative.toString(), BillService.NARRATIVE_MAX), null, original.getId(), null);
        // each line keeps the charge it bills, so later penalties count only the penalty lines (not the fees)
        var billed = charges.stream().filter(m -> ((BigDecimal) m.get("proposed")).signum() > 0).map(m -> (String) m.get("code")).toList();
        for (int i = 0; i < billed.size(); i++) {
            jdbc.sql("UPDATE bill.billing_line SET charge_code = :c WHERE line_no = :n AND bill_id = (SELECT id FROM bill.billing_statement WHERE public_id = :b)")
                    .param("c", billed.get(i)).param("n", i + 1).param("b", view.id()).update();
        }
        if (adjusted) {
            adjustments.request(view.id(), original, computedTotal, proposedTotal, charges, reason);
        }
        audit.record(AuditEntry.of(Bill.MODULE, "penalties", "PENALTY_BILLED").object("BillingStatement", proposal.billNo()).reason(reason)
                .after(Map.of("computed", computedTotal.toPlainString(), "billed", proposedTotal.toPlainString(), "charges", charges.size(),
                        "adjustment", adjusted ? "PENDING" : "none")).build());
        return adjusted ? bills.get(view.id()) : view;
    }

    /**
     * Resubmits a penalty bill whose adjustment was rejected or withdrawn (CL-114): its draft is cancelled and a new
     * penalty bill is raised on the same overdue bill with the charges given now, linked to the old adjustment. Amounts
     * that again differ from the computed ones go to approval again.
     */
    @Transactional
    public BillService.BillView resubmitPenalty(UUID draftBillId, PenaltyBillInput in) {
        access.requireAny(Bill.CREATE);
        bills.requireBill(Bill.CREATE, bills.entity(draftBillId).orElseThrow(() -> new Errors.NotFound("Bill")));
        var adj = adjustments.forResubmit(draftBillId);
        bills.cancelDraft(draftBillId, "Replaced by a resubmitted penalty bill");
        var view = penaltyBill(adj.ofBillId(), in);
        adjustments.resubmitted(adj.id(), view.id(), blank(in.reason()));
        return bills.get(view.id());
    }

    private static void charge(List<Map<String, Object>> charges, List<BillService.LineInput> lines, String code, String name, String revenueCode,
            BigDecimal computed, BigDecimal proposed, String description) {
        if (proposed.signum() < 0 || proposed.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", name + ": an amount of zero or more, in centavos");
        }
        var m = new LinkedHashMap<String, Object>();
        m.put("code", code);
        m.put("name", name);
        m.put("revenueCode", revenueCode);
        m.put("computed", computed.setScale(2, RoundingMode.HALF_UP));
        m.put("proposed", proposed.setScale(2, RoundingMode.HALF_UP));
        charges.add(m);
        if (proposed.signum() > 0) {
            lines.add(new BillService.LineInput("ITEM", "PENALTY", revenueCode, description, BigDecimal.ONE, proposed.setScale(2, RoundingMode.HALF_UP),
                    BigDecimal.ZERO, null));
        }
    }

    private PenaltyRule rule(LocalDate date) {
        return config.effective(PENALTY_KEY, date).map(v -> parseRule(v.value(), json))
                .orElseThrow(() -> new Errors.RuleViolation("PENALTY_RULE_NOT_SET", "Approve " + PENALTY_KEY + " first"));
    }

    static PenaltyRule parseRule(String value, ObjectMapper json) {
        PenaltyRule r;
        try {
            r = json.readValue(value, PenaltyRule.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object {\"ratePerMonth\", \"graceDays\", \"revenueCode\", \"fees\" (optional)}");
        }
        if (r == null || r.ratePerMonth() == null || r.ratePerMonth().signum() <= 0 || r.ratePerMonth().compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("ratePerMonth is a fraction above 0 and below 1 (e.g. 0.02 for two percent a month)");
        }
        if (r.graceDays() != null && (r.graceDays() < 0 || r.graceDays() > 365)) {
            throw new IllegalArgumentException("graceDays is from 0 to 365");
        }
        if (r.revenueCode() == null || r.revenueCode().isBlank()) {
            throw new IllegalArgumentException("revenueCode is the BILLING/REVENUE subtype penalties are credited to");
        }
        var fees = new ArrayList<PenaltyFee>();
        var codes = new java.util.HashSet<String>();
        for (var f : r.fees() == null ? List.<PenaltyFee>of() : r.fees()) {
            var code = f == null || f.code() == null ? "" : f.code().trim().toUpperCase(Locale.ROOT);
            if (!code.matches("^[A-Z0-9][A-Z0-9_-]{0,29}$") || code.equals("PENALTY")) {
                throw new IllegalArgumentException("Each fee has a code of up to 30 letters, digits, '_' or '-' (not PENALTY)");
            }
            if (!codes.add(code)) {
                throw new IllegalArgumentException("Fee " + code + " is listed twice");
            }
            if (f.name() == null || f.name().isBlank() || f.name().length() > 200) {
                throw new IllegalArgumentException("Fee " + code + ": a name of up to 200 characters");
            }
            if (f.revenueCode() == null || f.revenueCode().isBlank()) {
                throw new IllegalArgumentException("Fee " + code + ": revenueCode is the BILLING/REVENUE subtype it is credited to");
            }
            if ((f.amount() == null) == (f.rate() == null)) {
                throw new IllegalArgumentException("Fee " + code + ": give either a fixed amount or a rate of the unpaid principal");
            }
            if (f.amount() != null && (f.amount().signum() <= 0 || f.amount().stripTrailingZeros().scale() > 2)) {
                throw new IllegalArgumentException("Fee " + code + ": the amount is positive, in centavos");
            }
            if (f.rate() != null && (f.rate().signum() <= 0 || f.rate().compareTo(BigDecimal.ONE) >= 0)) {
                throw new IllegalArgumentException("Fee " + code + ": the rate is a fraction above 0 and below 1");
            }
            fees.add(new PenaltyFee(code, f.name().trim(), f.revenueCode().trim().toUpperCase(Locale.ROOT), f.amount(), f.rate()));
        }
        return new PenaltyRule(r.ratePerMonth(), r.graceDays(), r.revenueCode().trim().toUpperCase(Locale.ROOT), List.copyOf(fees));
    }

    // --- corrections ---

    record HistoryEntry(UUID id, String billNo, String status, LocalDate billDate, BigDecimal total, String relation, String cancelReason) {
    }

    /** Corrects a finalized, unpaid bill: requests its cancellation and drafts the replacement with the same lines (TOR 16.4). */
    @Transactional
    public BillService.BillView correct(UUID billId, String reason) {
        access.requireAny(Bill.CREATE);
        if (blank(reason) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say what is being corrected");
        }
        var original = bills.entity(billId).orElseThrow(() -> new Errors.NotFound("Bill"));
        bills.requireBill(Bill.CREATE, original);
        if (!OPEN.contains(original.getStatus().name()) || original.getPaid().signum() > 0) {
            throw new Errors.Conflict("NOT_CORRECTABLE", "Only a finalized bill with no payment is corrected this way; this one is " + original.getStatus()
                    + (original.getPaid().signum() > 0 ? " with payments" : ""));
        }
        var customer = customers.findById(original.getCustomerId()).orElseThrow();
        var unit = org.unit(original.getOrgUnitId()).orElseThrow().publicId();
        var lines = original.getLines().stream().map(l -> new BillService.LineInput(l.getKind(), l.getComponent(), l.getRevenueCode(), l.getDescription(),
                l.getQuantity(), l.getUnitPrice(), l.getDiscount(), l.getTaxCode())).toList();
        bills.requestCancel(billId, "Corrected: " + reason.trim());
        var draft = bills.draftLinked(new BillService.BillInput(customer.getPublicId(), original.getFundCode(), unit, clock.today(),
                original.getDueDate().isBefore(clock.today()) ? clock.today() : original.getDueDate(), original.getParticulars(), lines),
                original.getNarrative(), original.getId(), original.getPenaltyOfBillId(), null);
        audit.record(AuditEntry.of(Bill.MODULE, "bills", "BILL_CORRECTION_DRAFTED").object("BillingStatement", original.getBillNo()).reason(reason).build());
        return draft;
    }

    /** The bills this one replaced and those that replaced it, oldest first. */
    @Transactional(readOnly = true)
    public List<HistoryEntry> history(UUID billId) {
        var visible = access.requireAny(Bill.READ);
        var start = bills.entity(billId).orElseThrow(() -> new Errors.NotFound("Bill"));
        bills.requireBill(Bill.READ, start);
        var chain = new ArrayList<BillingStatement>();
        var b = start;
        while (b.getReplacesBillId() != null) {
            b = bills.entityById(b.getReplacesBillId()).orElseThrow();
            chain.addFirst(b);
        }
        chain.add(start);
        var current = start;
        while (true) {
            var id = current.getId();
            var next = jdbc.sql("SELECT TOP 1 public_id FROM bill.billing_statement WHERE replaces_bill_id = :id ORDER BY id DESC").param("id", id)
                    .query(UUID.class).optional();
            if (next.isEmpty()) {
                break;
            }
            current = bills.entity(next.get()).orElseThrow();
            chain.add(current);
        }
        return chain.stream().filter(x -> visible.allows(x.getOrgUnitId(), x.getFundCode())).map(x -> new HistoryEntry(x.getPublicId(), x.getBillNo(), x.getStatus().name(), x.getBillDate(), x.getTotal(),
                x.getPublicId().equals(billId) ? "THIS" : x.getId() < start.getId() ? "REPLACED" : "REPLACEMENT", x.getCancelReason())).toList();
    }

    // --- statements of account (TOR 16.2, 16.3): worked out by AccountStatements ---

    record StatementQuery(UUID customerId, String customerFrom, String customerTo, UUID orgUnitId, boolean delinquentOnly, Integer minDaysOverdue,
            LocalDate asOf, boolean consolidated) {
    }

    private AccountStatements accountStatements;

    @org.springframework.beans.factory.annotation.Autowired
    void setAccountStatements(AccountStatements accountStatements) {
        this.accountStatements = accountStatements;
    }

    /** The statements of account for a query of the earlier form (the as-of month as the period; {@code orgUnitId}: the billing office). */
    public List<AccountStatements.Statement> statements(StatementQuery q) {
        return accountStatements.statements(AccountStatements.Query.of(q));
    }

    /** The statements of account with a period, a department and the other filters. */
    public List<AccountStatements.Statement> statements(AccountStatements.Query q) {
        return accountStatements.statements(q);
    }

    // --- helpers ---

    private String write(List<BillService.LineInput> lines) {
        try {
            return json.writeValueAsString(lines);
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

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}

/** Raises the due recurring bills every day, under each schedule's owner (whose permissions apply). */
@Component
class RecurringBillJob {

    private static final Logger log = LoggerFactory.getLogger(RecurringBillJob.class);

    private final BillingStatements statements;
    private final JdbcClient jdbc;
    private final ErrorRecorder errors;
    private final BusinessClock clock;
    private final boolean enabled;

    RecurringBillJob(BillingStatements statements, JdbcClient jdbc, ErrorRecorder errors, BusinessClock clock,
            @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.statements = statements;
        this.jdbc = jdbc;
        this.errors = errors;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${fas.billing.recurring-interval:PT6H}")
    void scheduled() {
        if (!enabled) {
            return;
        }
        var today = clock.today();
        var owners = jdbc.sql("""
                SELECT DISTINCT r.owner_id, u.entra_oid, u.display_name FROM bill.recurring_bill r JOIN iam.fas_user u ON u.id = r.owner_id
                WHERE r.status = 'ACTIVE' AND r.next_bill_date <= :d""").param("d", today)
                .query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3)}).list();
        for (var o : owners) {
            RequestContext.set(RequestContext.system("billing-recurring").withActor((long) o[0], (UUID) o[1], o[2] + " (recurring billing)"));
            try {
                var r = statements.generateFor((long) o[0], today);
                if (!r.problems().isEmpty()) {
                    log.warn("Recurring bills not raised: {}", r.problems());
                    errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.WARNING, "RECURRING_BILL_FAILED", r.problems().getFirst(), "billing-recurring",
                            "bill.recurring_bill", "Left due; retried on the next run", null));
                }
            } catch (RuntimeException e) {
                errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "RECURRING_BILL_FAILED", e.getMessage(), "billing-recurring",
                        "bill.recurring_bill", "Left due; retried on the next run", e));
            } finally {
                RequestContext.clear();
            }
        }
    }
}

/** Checks the late-payment penalty rule when proposed and at approval. */
@Component
class LatePaymentPenaltyValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    LatePaymentPenaltyValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return BillingStatements.PENALTY_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            BillingStatements.parseRule(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
