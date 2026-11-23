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

    BillingStatements(JdbcClient jdbc, BillService bills, CustomerRepository customers, OrgDirectory org, ConfigLookup config, ObjectMapper json,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, PlatformTransactionManager txManager) {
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
        access.require(Bill.CUSTOMER_MANAGE);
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
        access.require(Bill.CUSTOMER_MANAGE);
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

    record RecurringInput(UUID customerId, String fundCode, UUID orgUnitId, String particulars, String narrative, List<BillService.LineInput> lines,
            String frequency, LocalDate firstBillDate, LocalDate endDate, int dueDays, boolean autoFinalize) {
    }

    record RecurringView(UUID id, String customerNo, String customerName, String fundCode, String orgUnitCode, String particulars, String frequency,
            LocalDate nextBillDate, LocalDate endDate, int dueDays, boolean autoFinalize, String status, int billsRaised, BigDecimal amountPerBill) {
    }

    record Generated(int raised, int finalized, List<String> billNos, List<String> problems) {
    }

    @Transactional
    public RecurringView createRecurring(RecurringInput in) {
        access.require(Bill.CREATE);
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
        if (in.narrative() != null && in.narrative().length() > 4000) {
            throw new Errors.RuleViolation("TOO_LONG", "The narrative is up to 4,000 characters");
        }
        // the lines and header must make a valid bill
        var sample = bills.check(new BillService.BillInput(in.customerId(), in.fundCode(), in.orgUnitId(), in.firstBillDate(),
                in.firstBillDate().plusDays(in.dueDays()), in.particulars(), in.lines()));
        var customer = customers.findByPublicId(in.customerId()).orElseThrow();
        var unit = org.unitOn(in.orgUnitId(), in.firstBillDate()).orElseThrow();
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO bill.recurring_bill (public_id, customer_id, fund_code, org_unit_id, particulars, narrative, lines_json, frequency, next_bill_date,
                    end_date, due_days, auto_finalize, status, bills_raised, owner_id, created_at, row_version)
                VALUES (:id, :c, :f, :u, :p, :n, :lines, :freq, :next, :end, :due, :auto, 'ACTIVE', 0, :owner, :at, 0)""").param("id", id)
                .param("c", customer.getId()).param("f", in.fundCode().trim().toUpperCase(Locale.ROOT)).param("u", unit.id()).param("p", in.particulars().trim())
                .param("n", blank(in.narrative())).param("lines", write(in.lines())).param("freq", freq).param("next", in.firstBillDate())
                .param("end", in.endDate()).param("due", in.dueDays()).param("auto", in.autoFinalize()).param("owner", currentUser.requireId())
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).update();
        audit.record(AuditEntry.of(Bill.MODULE, "recurring", "RECURRING_BILL_CREATED").object("RecurringBill", id)
                .after(Map.of("customer", customer.getCustomerNo(), "frequency", freq, "amount", sample.toPlainString())).build());
        return recurring(id);
    }

    @Transactional
    public RecurringView setRecurringStatus(UUID id, String status) {
        access.require(Bill.CREATE);
        var s = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ACTIVE", "PAUSED", "ENDED").contains(s)) {
            throw new Errors.RuleViolation("INVALID_STATUS", "ACTIVE, PAUSED or ENDED");
        }
        var n = jdbc.sql("UPDATE bill.recurring_bill SET status = :s, row_version = row_version + 1 WHERE public_id = :id AND status <> 'ENDED'")
                .param("s", s).param("id", id).update();
        if (n != 1) {
            throw new Errors.Conflict("RECURRING_ENDED", "The schedule has ended");
        }
        audit.record(AuditEntry.of(Bill.MODULE, "recurring", "RECURRING_BILL_" + s).object("RecurringBill", id).build());
        return recurring(id);
    }

    @Transactional(readOnly = true)
    public List<RecurringView> recurringList() {
        access.require(Bill.READ);
        return jdbc.sql("SELECT public_id FROM bill.recurring_bill ORDER BY status, next_bill_date").query(UUID.class).list().stream().map(this::recurring)
                .toList();
    }

    /** Raises the bills of the caller's active schedules that are due on or before {@code asOf} (catching up at most 24 periods each). */
    public Generated generateDue(LocalDate asOf) {
        access.require(Bill.CREATE);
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
                            r.end_date, r.due_days, r.auto_finalize, r.status
                        FROM bill.recurring_bill r JOIN bill.customer c ON c.id = r.customer_id WHERE r.id = :id""").param("id", d[0])
                        .query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getLong(4), rs.getString(5),
                                rs.getString(6), rs.getString(7), rs.getString(8), rs.getObject(9, LocalDate.class), rs.getObject(10, LocalDate.class),
                                rs.getInt(11), rs.getBoolean(12), rs.getString(13)}).single();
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
                                cut(r[4] + " (" + period + ")", 1000), read((String) r[6])), (String) r[5], null, null, (Long) d[0]);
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

    private RecurringView recurring(UUID id) {
        return jdbc.sql("""
                SELECT c.customer_no, c.name, r.fund_code, r.org_unit_id, r.particulars, r.frequency, r.next_bill_date, r.end_date, r.due_days, r.auto_finalize,
                    r.status, r.bills_raised, r.lines_json
                FROM bill.recurring_bill r JOIN bill.customer c ON c.id = r.customer_id WHERE r.public_id = :id""").param("id", id)
                .query((rs, n) -> new RecurringView(id, rs.getString(1), rs.getString(2), rs.getString(3), org.unit(rs.getLong(4)).map(OrgDirectory.UnitRef::code)
                        .orElse(null), rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class), rs.getObject(8, LocalDate.class), rs.getInt(9),
                        rs.getBoolean(10), rs.getString(11), rs.getInt(12), gross(read(rs.getString(13))))).single();
    }

    private static BigDecimal gross(List<BillService.LineInput> lines) {
        return lines.stream().map(l -> l.quantity().multiply(l.unitPrice()).subtract(l.discount() == null ? BigDecimal.ZERO : l.discount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    // --- penalties on late payment ---

    record PenaltyRule(BigDecimal ratePerMonth, Integer graceDays, String revenueCode) {
    }

    record PenaltyProposal(UUID billId, String billNo, String customerNo, String customerName, LocalDate dueDate, long daysLate, long monthsLate,
            BigDecimal unpaidPrincipal, BigDecimal alreadyBilled, BigDecimal computed) {
    }

    @Transactional(readOnly = true)
    public List<PenaltyProposal> assessPenalties(LocalDate asOf) {
        access.require(Bill.READ);
        var date = asOf == null ? clock.today() : asOf;
        var rule = rule(date);
        var grace = rule.graceDays() == null ? 0 : rule.graceDays();
        return jdbc.sql("""
                SELECT b.public_id, b.bill_no, c.customer_no, c.name, b.due_date,
                    (SELECT COALESCE(SUM(l.total - l.paid), 0) FROM bill.billing_line l WHERE l.bill_id = b.id AND l.component = 'PRINCIPAL'),
                    (SELECT COALESCE(SUM(p.total), 0) FROM bill.billing_statement p WHERE p.penalty_of_bill_id = b.id AND p.status <> 'CANCELLED')
                FROM bill.billing_statement b JOIN bill.customer c ON c.id = b.customer_id
                WHERE b.status IN ('FINALIZED', 'SENT', 'PARTIALLY_PAID') AND b.penalty_of_bill_id IS NULL AND DATEADD(DAY, :grace, b.due_date) < :d
                ORDER BY b.due_date, b.bill_no""").param("grace", grace).param("d", date).query((rs, n) -> {
                    var due = rs.getObject(5, LocalDate.class);
                    var days = ChronoUnit.DAYS.between(due, date);
                    var months = (days + 29) / 30;
                    var unpaid = rs.getBigDecimal(6).setScale(2, RoundingMode.HALF_UP);
                    var billed = rs.getBigDecimal(7).setScale(2, RoundingMode.HALF_UP);
                    var computed = unpaid.multiply(rule.ratePerMonth()).multiply(BigDecimal.valueOf(months)).setScale(2, RoundingMode.HALF_UP).subtract(billed)
                            .max(BigDecimal.ZERO.setScale(2));
                    return new PenaltyProposal(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4), due, days, months, unpaid,
                            billed, computed);
                }).list().stream().filter(p -> p.unpaidPrincipal().signum() > 0).toList();
    }

    /** Raises a penalty bill on an overdue bill, for the computed amount or one the officer sets with a reason (TOR 16.1). */
    @Transactional
    public BillService.BillView penaltyBill(UUID billId, BigDecimal amount, String reason, LocalDate dueDate) {
        access.require(Bill.CREATE);
        var date = clock.today();
        var proposal = assessPenalties(date).stream().filter(p -> p.billId().equals(billId)).findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("NOT_OVERDUE", "The bill is not overdue beyond the grace period, or has no unpaid principal"));
        var rule = rule(date);
        var value = amount == null ? proposal.computed() : amount;
        if (value.signum() <= 0 || value.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "The penalty is a positive amount in centavos");
        }
        if (value.compareTo(proposal.computed()) != 0 && blank(reason) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the penalty differs from the computed " + proposal.computed().toPlainString());
        }
        var original = bills.entity(billId).orElseThrow();
        var customer = customers.findById(original.getCustomerId()).orElseThrow();
        var unit = org.unit(original.getOrgUnitId()).orElseThrow().publicId();
        var text = "Penalty on bill " + proposal.billNo() + ", " + proposal.monthsLate() + " month(s) late";
        var narrative = text + " (unpaid principal " + proposal.unpaidPrincipal().toPlainString() + " at " + rule.ratePerMonth().toPlainString()
                + " a month, computed " + proposal.computed().toPlainString() + ")" + (blank(reason) == null ? "" : ". " + reason.trim());
        var due = dueDate == null ? date.plusDays(15) : dueDate;
        var view = bills.draftLinked(new BillService.BillInput(customer.getPublicId(), original.getFundCode(), unit, date, due, text,
                List.of(new BillService.LineInput("ITEM", "PENALTY", rule.revenueCode(), text, BigDecimal.ONE, value, BigDecimal.ZERO, null))),
                cut(narrative, 4000), null, original.getId(), null);
        audit.record(AuditEntry.of(Bill.MODULE, "penalties", "PENALTY_BILLED").object("BillingStatement", proposal.billNo()).reason(reason)
                .after(Map.of("computed", proposal.computed().toPlainString(), "billed", value.toPlainString())).build());
        return view;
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
            throw new IllegalArgumentException("Give a JSON object {\"ratePerMonth\", \"graceDays\", \"revenueCode\"}");
        }
        if (r.ratePerMonth() == null || r.ratePerMonth().signum() <= 0 || r.ratePerMonth().compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("ratePerMonth is a fraction above 0 and below 1 (e.g. 0.02 for two percent a month)");
        }
        if (r.graceDays() != null && (r.graceDays() < 0 || r.graceDays() > 365)) {
            throw new IllegalArgumentException("graceDays is from 0 to 365");
        }
        if (r.revenueCode() == null || r.revenueCode().isBlank()) {
            throw new IllegalArgumentException("revenueCode is the BILLING/REVENUE subtype penalties are credited to");
        }
        return new PenaltyRule(r.ratePerMonth(), r.graceDays(), r.revenueCode().trim().toUpperCase(Locale.ROOT));
    }

    // --- corrections ---

    record HistoryEntry(UUID id, String billNo, String status, LocalDate billDate, BigDecimal total, String relation, String cancelReason) {
    }

    /** Corrects a finalized, unpaid bill: requests its cancellation and drafts the replacement with the same lines (TOR 16.4). */
    @Transactional
    public BillService.BillView correct(UUID billId, String reason) {
        access.require(Bill.CREATE);
        if (blank(reason) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say what is being corrected");
        }
        var original = bills.entity(billId).orElseThrow(() -> new Errors.NotFound("Bill"));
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
        access.require(Bill.READ);
        var start = bills.entity(billId).orElseThrow(() -> new Errors.NotFound("Bill"));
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
        return chain.stream().map(x -> new HistoryEntry(x.getPublicId(), x.getBillNo(), x.getStatus().name(), x.getBillDate(), x.getTotal(),
                x.getPublicId().equals(billId) ? "THIS" : x.getId() < start.getId() ? "REPLACED" : "REPLACEMENT", x.getCancelReason())).toList();
    }

    // --- statements of account ---

    record StatementQuery(UUID customerId, String customerFrom, String customerTo, UUID orgUnitId, boolean delinquentOnly, Integer minDaysOverdue,
            LocalDate asOf, boolean consolidated) {
    }

    record OpenBill(String billNo, String account, LocalDate billDate, LocalDate dueDate, String particulars, BigDecimal total, BigDecimal paid,
            BigDecimal balance, long daysOverdue) {
    }

    record PaymentLine(LocalDate date, String method, String reference, BigDecimal amount, String account) {
    }

    record AccountTotal(String customerNo, String name, BigDecimal balance) {
    }

    record Statement(String customerNo, String customerName, String customerType, String address, String tin, LocalDate asOf, List<OpenBill> openBills,
            List<PaymentLine> recentPayments, List<AccountTotal> accounts, BigDecimal balance, BigDecimal overdue, BigDecimal current, long maxDaysOverdue) {
    }

    @Transactional(readOnly = true)
    public List<Statement> statements(StatementQuery q) {
        access.require(Bill.READ);
        var date = q.asOf() == null ? clock.today() : q.asOf();
        var min = q.minDaysOverdue() == null ? 1 : Math.max(1, q.minDaysOverdue());
        // the customers to state: one (with its accounts when consolidated), a range of numbers, or those billed by an office
        var where = new ArrayList<String>();
        var params = new LinkedHashMap<String, Object>();
        if (q.customerId() != null) {
            var c = customers.findByPublicId(q.customerId()).orElseThrow(() -> new Errors.NotFound("Customer"));
            where.add("c.id = :c");
            params.put("c", c.getId());
        }
        if (q.customerFrom() != null && !q.customerFrom().isBlank()) {
            where.add("c.customer_no >= :from");
            params.put("from", q.customerFrom().trim().toUpperCase(Locale.ROOT));
        }
        if (q.customerTo() != null && !q.customerTo().isBlank()) {
            where.add("c.customer_no <= :to");
            params.put("to", q.customerTo().trim().toUpperCase(Locale.ROOT));
        }
        if (q.orgUnitId() != null) {
            var unit = org.unitOn(q.orgUnitId(), date).orElseThrow(() -> new Errors.NotFound("Office"));
            where.add("EXISTS (SELECT 1 FROM bill.billing_statement b WHERE b.customer_id = c.id AND b.org_unit_id = :unit)");
            params.put("unit", unit.id());
        }
        if (q.consolidated()) {
            where.add("c.parent_id IS NULL");
        }
        var targets = jdbc.sql("SELECT c.id FROM bill.customer c" + (where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where)) + " ORDER BY c.customer_no")
                .params(params).query(Long.class).list();
        var out = new ArrayList<Statement>();
        for (var id : targets) {
            var c = customers.findById(id).orElseThrow();
            var members = new ArrayList<Customer>();
            members.add(c);
            if (q.consolidated()) {
                jdbc.sql("SELECT id FROM bill.customer WHERE parent_id = :p ORDER BY customer_no").param("p", id).query(Long.class).list()
                        .forEach(m -> members.add(customers.findById(m).orElseThrow()));
            }
            var ids = members.stream().map(Customer::getId).toList();
            var names = new LinkedHashMap<Long, String>();
            members.forEach(m -> names.put(m.getId(), m.getCustomerNo()));
            var open = jdbc.sql("""
                    SELECT b.bill_no, b.customer_id, b.bill_date, b.due_date, b.particulars, b.total, b.paid
                    FROM bill.billing_statement b WHERE b.customer_id IN (:ids) AND b.status IN ('FINALIZED', 'SENT', 'PARTIALLY_PAID') AND b.bill_date <= :d
                      AND (:unit IS NULL OR b.org_unit_id = :unit)
                    ORDER BY b.due_date, b.bill_no""").param("ids", ids).param("d", date).param("unit", params.get("unit"))
                    .query((rs, n) -> {
                        var due = rs.getObject(4, LocalDate.class);
                        var total = rs.getBigDecimal(6).setScale(2);
                        var paid = rs.getBigDecimal(7).setScale(2);
                        return new OpenBill(rs.getString(1), names.get(rs.getLong(2)), rs.getObject(3, LocalDate.class), due, rs.getString(5), total, paid,
                                total.subtract(paid), Math.max(0, ChronoUnit.DAYS.between(due, date)));
                    }).list();
            var overdue = open.stream().filter(b -> b.daysOverdue() >= min).map(OpenBill::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (q.delinquentOnly() && overdue.signum() == 0) {
                continue;
            }
            var payments = jdbc.sql("""
                    SELECT p.payment_date, p.method, p.reference_no, p.amount, p.customer_id FROM bill.payment p
                    WHERE p.customer_id IN (:ids) AND p.status = 'RECORDED' AND p.payment_date BETWEEN :from AND :d ORDER BY p.payment_date, p.id""")
                    .param("ids", ids).param("from", date.minusDays(90)).param("d", date)
                    .query((rs, n) -> new PaymentLine(rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3), rs.getBigDecimal(4).setScale(2),
                            names.get(rs.getLong(5)))).list();
            var balance = open.stream().map(OpenBill::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
            var accounts = members.size() == 1 ? List.<AccountTotal>of() : members.stream().map(m -> new AccountTotal(m.getCustomerNo(), m.getName(),
                    open.stream().filter(b -> b.account().equals(m.getCustomerNo())).map(OpenBill::balance).reduce(BigDecimal.ZERO, BigDecimal::add))).toList();
            out.add(new Statement(c.getCustomerNo(), c.getName(), c.getCustomerType(), c.getAddress(), c.getTin(), date, open, payments, accounts, balance,
                    overdue, balance.subtract(overdue), open.stream().mapToLong(OpenBill::daysOverdue).max().orElse(0)));
        }
        out.sort(Comparator.comparing(Statement::customerNo));
        return out;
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
