package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Receivables from officers and employees (TOR 25.4). A cash advance is numbered ({@value #SERIES}) and paid through a
 * disbursement voucher to the employee, charged to the {@code CASH_ADVANCE/RECEIVABLE} account (which PCSO lists in
 * {@code ap.budget-exempt-accounts}, since the budget is used when the advance is liquidated). The advance is
 * outstanding once the voucher is paid. A liquidation, approved by another person ({@value #WORKFLOW}), charges the
 * supported expenses to their accounts and budgets and records any cash refunded ({@code CASH_ADVANCE/REFUND}):
 * Dr expenses and refund / Cr the advance. What is left is the unliquidated amount.
 */
@Service
class EmployeeAdvanceService {

    static final String MANAGE = "ar:employee:manage";
    static final String WORKFLOW = "AR_LIQUIDATION";
    static final String SERIES = "CASH_ADVANCE";
    static final String EVENT = "CASH_ADVANCE";
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.-]{0,29}$");

    private final EmployeeRepository employees;
    private final UserDirectory users;
    private final CashAdvanceRepository advances;
    private final LiquidationRepository liquidations;
    private final DisbursementApi disbursements;
    private final SupplierDirectory suppliers;
    private final BudgetApi budget;
    private final ChartApi chart;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final FidelityBondService bonds;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    EmployeeAdvanceService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, EmployeeRepository employees, CashAdvanceRepository advances, LiquidationRepository liquidations,
            DisbursementApi disbursements, SupplierDirectory suppliers, BudgetApi budget, ChartApi chart, PostingApi posting, AccountDetermination rules,
            NumberingApi numbering, OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit, UserDirectory users, FidelityBondService bonds) {
        this.validation = validation;
        this.users = users;
        this.bonds = bonds;
        this.employees = employees;
        this.advances = advances;
        this.liquidations = liquidations;
        this.disbursements = disbursements;
        this.suppliers = suppliers;
        this.budget = budget;
        this.chart = chart;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    // --- employees ---

    /**
     * {@code userId}: the employee's FAS sign-in (public ID), so they can see their own records (TOR 22.3.3); null for none.
     * {@code employmentType}: PLANTILLA (the default), CONTRACT_OF_SERVICE or JOB_ORDER.
     */
    record EmployeeInput(String employeeNo, String name, UUID orgUnitId, String position, String email, UUID payeeSupplierId, Boolean active,
            UUID userId, String employmentType) {
    }

    record EmployeeView(UUID id, String employeeNo, String name, String orgUnitCode, String position, String email, String payeeCode,
            String status, BigDecimal unliquidated, UUID userId, String userName, String employmentType) {
    }

    static final java.util.Set<String> EMPLOYMENT_TYPES = java.util.Set.of("PLANTILLA", "CONTRACT_OF_SERVICE", "JOB_ORDER");

    record SignIn(UUID userId, String displayName) {
    }

    /** The FAS sign-in with exactly this name, for linking an employee to it; no browsing of the user list. */
    @Transactional(readOnly = true)
    public SignIn signIn(String upn) {
        access.requireAny(MANAGE);
        return users.findByUpn(upn).filter(UserDirectory.UserRef::active).map(u -> new SignIn(u.publicId(), u.displayName()))
                .orElseThrow(() -> new Errors.NotFound("Active FAS sign-in " + (upn == null ? "" : upn.trim())));
    }

    @Transactional(readOnly = true)
    public List<EmployeeView> employees() {
        var visible = access.requireAny(AgentService.READ);
        return employees.findAllByOrderByEmployeeNoAsc().stream().filter(e -> visible.allowsUnit(e.getOrgUnitId())).map(this::view).toList();
    }

    @Transactional
    public EmployeeView saveEmployee(UUID id, EmployeeInput in) {
        access.requireAny(MANAGE);
        Employee e;
        Map<String, Object> before = null;
        if (id == null) {
            var no = in.employeeNo() == null ? "" : in.employeeNo().trim().toUpperCase(Locale.ROOT);
            if (!CODE.matcher(no).matches()) {
                throw new Errors.RuleViolation("INVALID_EMPLOYEE_NO", "Employee number: letters, digits, '.', '-' or '_', up to 30 characters");
            }
            if (employees.findByEmployeeNo(no).isPresent()) {
                throw new Errors.Conflict("EMPLOYEE_EXISTS", "Employee " + no + " is already recorded");
            }
            e = new Employee(no, clock.now());
        } else {
            e = employees.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Employee"));
            ArScopes.requireUnit(access, MANAGE, e.getOrgUnitId(), "Employee");
            before = snapshot(e);
        }
        if (in.name() == null || in.name().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "The employee's name is required");
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), clock.today());
        if (unit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the employee's office");
        }
        if (e.getId() == null || e.getOrgUnitId() != unit.get().id()) {
            ArScopes.requireAtUnit(access, MANAGE, unit.get().id());
        }
        Long payee = null;
        if (in.payeeSupplierId() != null) {
            payee = suppliers.find(in.payeeSupplierId()).map(SupplierDirectory.SupplierRef::id)
                    .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_PAYEE", "Choose the employee's payee record in the supplier master"));
        }
        Long user = null;
        if (in.userId() != null) {
            var u = users.findByPublicId(in.userId()).orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_USER", "Choose the employee's FAS sign-in"));
            var other = employees.findByFasUserId(u.id());
            if (other.isPresent() && (e.getId() == null || !other.get().getId().equals(e.getId()))) {
                throw new Errors.Conflict("USER_LINKED", u.displayName() + " is already linked to employee " + other.get().getEmployeeNo());
            }
            user = u.id();
        }
        var type = in.employmentType() == null || in.employmentType().isBlank() ? "PLANTILLA" : in.employmentType().trim().toUpperCase(Locale.ROOT);
        if (!EMPLOYMENT_TYPES.contains(type)) {
            throw new Errors.RuleViolation("INVALID_EMPLOYMENT_TYPE", "The employment type is plantilla, contract of service or job order");
        }
        e.update(in.name().trim(), unit.get().id(), blank(in.position()), blank(in.email()), payee, in.active() == null || in.active(), type, clock.now());
        e.linkUser(user);
        e = employees.save(e);
        audit.record(AuditEntry.of(AgentService.MODULE, "employees", before == null ? "EMPLOYEE_CREATED" : "EMPLOYEE_UPDATED")
                .object("Employee", e.getEmployeeNo()).before(before).after(snapshot(e)).build());
        return view(e);
    }

    // --- cash advances ---

    record AdvanceInput(UUID employeeId, String fundCode, UUID orgUnitId, String purpose, BigDecimal amount, LocalDate liquidationDue) {
    }

    record AdvanceView(UUID id, String caNo, String employeeNo, String employeeName, String fundCode, String orgUnitCode, String purpose,
            BigDecimal amount, LocalDate caDate, LocalDate liquidationDue, String status, BigDecimal liquidated, BigDecimal refunded,
            BigDecimal unliquidated, long daysOverdue, UUID dvId, boolean liquidationPending, String dvNo, java.time.Instant approvedAt, String journalNo,
            java.time.Instant postedAt) {
    }

    /** Numbers the advance and submits its voucher to the employee; the advance is outstanding once the voucher is paid. */
    @Transactional
    public AdvanceView requestAdvance(AdvanceInput in) {
        access.requireAny(MANAGE);
        var emp = employees.findByPublicId(in.employeeId()).orElseThrow(() -> new Errors.NotFound("Employee"));
        ArScopes.requireUnit(access, MANAGE, emp.getOrgUnitId(), "Employee");
        if (!emp.active()) {
            throw new Errors.RuleViolation("EMPLOYEE_INACTIVE", "Employee " + emp.getEmployeeNo() + " is inactive");
        }
        if (emp.getPayeeSupplierId() == null) {
            throw new Errors.RuleViolation("NO_PAYEE", "Link the employee to a payee record in the supplier master first");
        }
        // PD 1445 s.89, GAM Vol. I ch. 6: no further cash advance until the previous one is settled
        var unsettled = advances.findByEmployeeIdOrderByCaDateAsc(emp.getId()).stream()
                .filter(c -> "UNPAID".equals(c.getStatus()) || "OUTSTANDING".equals(c.getStatus())).findFirst();
        if (unsettled.isPresent()) {
            throw new Errors.RuleViolation("PREVIOUS_ADVANCE_UNSETTLED", emp.getName() + " still has cash advance " + unsettled.get().getCaNo()
                    + " to liquidate; a new advance can be granted once it is settled");
        }
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "A positive amount in centavos is required");
        }
        if (in.purpose() == null || in.purpose().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "State the purpose of the cash advance");
        }
        var today = clock.today();
        if (in.liquidationDue() == null || in.liquidationDue().isBefore(today)) {
            throw new Errors.RuleViolation("INVALID_DUE_DATE", "Give the date by which the advance must be liquidated (today or later)");
        }
        bonds.requireCover(emp, today, in.amount());
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        var unit = (in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), today)).or(() -> org.unit(emp.getOrgUnitId()))
                .orElseThrow();
        access.require(MANAGE, AccessGuard.Scope.of(unit.id(), fund));
        // TOR 1.11, 1.12: the user-defined rules for cash advances
        validation.enforce(ArValidationTargets.ADVANCE, today, ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject.of(ph.gov.pcso.fas.systemconfiguration.DataValidation.values("employeeNo", emp.getEmployeeNo(), "employeeName",
                emp.getName(), "fund", fund, "officeCode", unit.code(), "purpose", in.purpose().trim(), "amount", in.amount(), "caDate", today,
                "liquidationDue", in.liquidationDue())), "cash advance");
        var account = rules.account(EVENT, "RECEIVABLE", fund, null, today);
        var id = UUID.randomUUID();
        var number = numbering.allocate(SERIES, Map.of("FUND", fund, "ORG_UNIT", unit.code()), today, "CASH_ADVANCE", id.toString());
        var payee = suppliers.findById(emp.getPayeeSupplierId()).orElseThrow();
        var particulars = "Cash advance " + number.number() + " to " + emp.getName() + ": " + in.purpose().trim();
        var dv = disbursements.submitNew(fund, unit.publicId(), payee.publicId(), today, particulars,
                List.of(new DisbursementApi.NewBilling(number.number(), today, in.amount(), "Cash advance")),
                List.of(new DisbursementApi.NewCharge(account, particulars, in.amount())), null);
        var ca = advances.save(new CashAdvance(number.number(), number.id(), emp.getId(), fund, unit.id(), in.purpose().trim(), in.amount(), today,
                in.liquidationDue(), account, dv, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(AgentService.MODULE, "advances", "CASH_ADVANCE_REQUESTED").object("CashAdvance", ca.getCaNo())
                .transactionRef(emp.getEmployeeNo()).after(Map.of("amount", in.amount().toPlainString(), "due", in.liquidationDue().toString())).build());
        return view(ca, today);
    }

    @EventListener
    @Transactional
    void on(DisbursementApi.VoucherPaid e) {
        advances.findByDvId(e.dvId()).forEach(ca -> ca.granted(clock.today()));
    }

    @EventListener
    @Transactional
    void on(DisbursementApi.VoucherWithdrawn e) {
        advances.findByDvId(e.dvId()).forEach(ca -> {
            ca.voucherWithdrawn();
            numbering.voidNumber(ca.getNumberAllocationId(), "Voucher " + e.dvNo() + " withdrawn");
        });
    }

    @Transactional(readOnly = true)
    public List<AdvanceView> advances() {
        var visible = access.requireAny(AgentService.READ);
        var today = clock.today();
        return advances.findAllByOrderByCreatedAtDesc().stream().filter(ca -> visible.allows(ca.getOrgUnitId(), ca.getFundCode()))
                .map(ca -> view(ca, today)).toList();
    }

    // --- liquidation ---

    record LiquidationLineInput(String accountCode, String description, String documentRef, BigDecimal amount) {
    }

    record LiquidationInput(LocalDate liquidationDate, List<LiquidationLineInput> lines, BigDecimal refundAmount, String refundReference,
            String budgetAcknowledgement) {
    }

    record LiquidationView(UUID id, String caNo, LocalDate liquidationDate, BigDecimal expenses, BigDecimal refundAmount, String refundReference,
            String status, UUID journalId, List<LiquidationLineInput> lines) {
    }

    @Transactional
    public LiquidationView submitLiquidation(UUID advanceId, LiquidationInput in) {
        access.requireAny(MANAGE);
        var found = advances.findByPublicId(advanceId).orElseThrow(() -> new Errors.NotFound("Cash advance"));
        access.requireRecord(MANAGE, found.getOrgUnitId(), found.getFundCode(), "Cash advance");
        var ca = advances.lockById(found.getId()).orElseThrow();
        if (!"OUTSTANDING".equals(ca.getStatus())) {
            throw new Errors.RuleViolation("ADVANCE_NOT_OUTSTANDING", "Cash advance " + ca.getCaNo() + " is " + ca.getStatus().toLowerCase()
                    + "; only a paid, unliquidated advance can be liquidated");
        }
        if (liquidations.existsByCashAdvanceIdAndStatus(ca.getId(), "PENDING")) {
            throw new Errors.Conflict("LIQUIDATION_PENDING", "A liquidation of " + ca.getCaNo() + " is already awaiting approval");
        }
        var d = in.liquidationDate() == null ? clock.today() : in.liquidationDate();
        var problems = new ArrayList<DomainException.Violation>();
        var lines = new ArrayList<LiquidationLine>();
        var input = in.lines() == null ? List.<LiquidationLineInput>of() : in.lines();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var acct = l.accountCode() == null ? Optional.<ChartApi.AccountRef>empty() : chart.account(l.accountCode().trim(), d);
            if (acct.isEmpty() || !acct.get().postable() || !acct.get().active() || acct.get().controlAccount()) {
                problems.add(v("lines[" + i + "].accountCode", "INVALID_ACCOUNT", "Line " + (i + 1) + ": a postable, active, non-control expense account"));
            }
            if (l.amount() == null || l.amount().signum() <= 0 || l.amount().stripTrailingZeros().scale() > 2) {
                problems.add(v("lines[" + i + "].amount", "INVALID_AMOUNT", "Line " + (i + 1) + ": a positive amount in centavos"));
            }
            if (blank(l.documentRef()) == null) {
                problems.add(v("lines[" + i + "].documentRef", "REQUIRED", "Line " + (i + 1) + ": the supporting receipt or invoice number"));
            }
            lines.add(new LiquidationLine(i + 1, l.accountCode() == null ? "" : l.accountCode().trim(), blank(l.description()), blank(l.documentRef()),
                    l.amount() == null ? BigDecimal.ZERO : l.amount()));
        }
        var refund = in.refundAmount() == null ? BigDecimal.ZERO : in.refundAmount();
        if (refund.signum() < 0 || refund.stripTrailingZeros().scale() > 2) {
            problems.add(v("refundAmount", "INVALID_AMOUNT", "The refund is zero or a positive amount in centavos"));
        }
        if (refund.signum() > 0 && blank(in.refundReference()) == null) {
            problems.add(v("refundReference", "REQUIRED", "Give the receipt number of the cash refunded"));
        }
        var expenses = lines.stream().map(LiquidationLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (expenses.add(refund).signum() <= 0) {
            problems.add(v("lines", "REQUIRED", "Enter the expenses, a refund, or both"));
        } else if (expenses.add(refund).compareTo(ca.unliquidated()) > 0) {
            problems.add(v("lines", "LIQUIDATION_EXCEEDS_ADVANCE", "Expenses and refund (" + money(expenses.add(refund)) + ") exceed the unliquidated "
                    + money(ca.unliquidated()) + "; claim any excess through a separate voucher"));
        }
        // TOR 1.11, 1.12: the user-defined rules for liquidations
        problems.addAll(validation.check(ArValidationTargets.LIQUIDATION, d, new ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject(ph.gov.pcso.fas.systemconfiguration.DataValidation.values("caNo", ca.getCaNo(), "employeeNo",
                employees.findById(ca.getEmployeeId()).map(Employee::getEmployeeNo).orElse(null), "liquidationDate", d, "expenses", expenses,
                "refundAmount", refund, "refundReference", blank(in.refundReference())), input.stream().map(l -> ph.gov.pcso.fas.systemconfiguration.DataValidation.values("accountCode",
                        l.accountCode() == null ? null : l.accountCode().trim(), "description", blank(l.description()), "documentRef", blank(l.documentRef()),
                        "amount", l.amount())).toList())));
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_LIQUIDATION", "The liquidation has errors", problems);
        }
        var liq = liquidations.save(new Liquidation(ca.getId(), d, refund, blank(in.refundReference()), blank(in.budgetAcknowledgement()), lines,
                currentUser.requireId(), clock.now()));
        var emp = employees.findById(ca.getEmployeeId()).orElseThrow();
        audit.record(AuditEntry.of(AgentService.MODULE, "advances", "LIQUIDATION_SUBMITTED").object("Liquidation", liq.getPublicId())
                .transactionRef(ca.getCaNo()).after(Map.of("expenses", expenses.toPlainString(), "refund", refund.toPlainString())).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, liq.getPublicId().toString(), "Liquidation of " + ca.getCaNo() + " (" + emp.getName()
                + "): " + money(expenses) + " expenses, " + money(refund) + " refund", expenses.add(refund), "PHP", ca.getFundCode(), ca.getOrgUnitId(),
                Set.of()));
        return view(liq, ca);
    }

    @Transactional
    void completeLiquidation(WorkflowEvents.InstanceCompleted e) {
        var liq = liquidations.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var ca = advances.lockById(liq.getCashAdvanceId()).orElseThrow();
                var d = liq.getLiquidationDate();
                ca.settled(liq.expenses(), liq.getRefundAmount());
                var unit = org.unit(ca.getOrgUnitId()).orElseThrow().publicId();
                var text = "Liquidation of " + ca.getCaNo();
                var lines = new ArrayList<PostingApi.Line>();
                for (var l : liq.getLines()) {
                    var key = "liq:" + liq.getPublicId() + ":" + l.getLineNo();
                    var r = budget.move(new BudgetApi.Movement(AgentService.MODULE, "LIQUIDATION", ca.getCaNo(), "APPROVED", key + ":actual", d,
                            ca.getFundCode(), unit, l.getAccountCode(), null, BudgetApi.Stage.ACTUAL, l.getAmount(), liq.getBudgetAcknowledgement(), null));
                    budget.move(new BudgetApi.Movement(AgentService.MODULE, "LIQUIDATION", ca.getCaNo(), "DISBURSED", key + ":disbursed", d,
                            ca.getFundCode(), unit, l.getAccountCode(), BudgetApi.Stage.ACTUAL, BudgetApi.Stage.DISBURSED, l.getAmount(), null,
                            r.after().budgetLineId()));
                    l.charged(r.after().budgetLineId());
                    lines.add(new PostingApi.Line(l.getAccountCode(), ca.getFundCode(), unit, l.getAmount(), null,
                            (l.getDescription() == null ? text : l.getDescription()) + " (" + l.getDocumentRef() + ")", null, null));
                }
                if (liq.getRefundAmount().signum() > 0) {
                    lines.add(new PostingApi.Line(rules.account(EVENT, "REFUND", ca.getFundCode(), null, d), ca.getFundCode(), unit, liq.getRefundAmount(),
                            null, text + ", refund " + liq.getRefundReference(), null, null));
                }
                lines.add(new PostingApi.Line(ca.getAdvanceAccount(), ca.getFundCode(), unit, null, liq.expenses().add(liq.getRefundAmount()), text, null,
                        null));
                var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, "LIQUIDATION", liq.getPublicId().toString(), "APPROVED",
                        "liquidation:" + liq.getPublicId(), d, d, false, text, lines)
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now()));
                liq.decide("POSTED", e.actorUserId(), clock.now(), posted.journalId());
            }
            case REJECTED, RETURNED -> liq.decide("REJECTED", e.actorUserId(), clock.now(), null);
            case CANCELLED -> liq.decide("WITHDRAWN", null, clock.now(), null);
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "advances", "LIQUIDATION_" + liq.getStatus()).object("Liquidation", liq.getPublicId())
                .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    @Transactional(readOnly = true)
    public List<LiquidationView> liquidations(UUID advanceId) {
        access.requireAny(AgentService.READ);
        var ca = advances.findByPublicId(advanceId).orElseThrow(() -> new Errors.NotFound("Cash advance"));
        access.requireRecord(AgentService.READ, ca.getOrgUnitId(), ca.getFundCode(), "Cash advance");
        return liquidations.findByCashAdvanceIdOrderBySubmittedAtAsc(ca.getId()).stream().map(l -> view(l, ca)).toList();
    }

    // --- schedule and ledger (TOR 25.4.3) ---

    record ScheduleRow(String employeeNo, String employeeName, String orgUnitCode, String caNo, LocalDate caDate, LocalDate liquidationDue,
            BigDecimal amount, BigDecimal liquidated, BigDecimal refunded, BigDecimal unliquidated, long daysOverdue) {
    }

    record Schedule(LocalDate asOf, List<ScheduleRow> rows, BigDecimal totalUnliquidated, BigDecimal totalOverdue) {
    }

    /** Outstanding (unliquidated) cash advances per employee, with days past the liquidation date. */
    @Transactional(readOnly = true)
    public Schedule schedule(LocalDate asOf) {
        var visible = access.requireAny(AgentService.READ);
        var d = asOf == null ? clock.today() : asOf;
        var rows = new ArrayList<ScheduleRow>();
        for (var ca : advances.outstanding()) {
            if (!visible.allows(ca.getOrgUnitId(), ca.getFundCode())) {
                continue;
            }
            var emp = employees.findById(ca.getEmployeeId()).orElseThrow();
            rows.add(new ScheduleRow(emp.getEmployeeNo(), emp.getName(), org.unit(emp.getOrgUnitId()).orElseThrow().code(), ca.getCaNo(), ca.getCaDate(),
                    ca.getLiquidationDue(), ca.getAmount(), ca.getLiquidatedAmount(), ca.getRefundedAmount(), ca.unliquidated(), overdueDays(ca, d)));
        }
        rows.sort(Comparator.comparing(ScheduleRow::employeeNo).thenComparing(ScheduleRow::caDate));
        var total = rows.stream().map(ScheduleRow::unliquidated).reduce(BigDecimal.ZERO, BigDecimal::add);
        var overdue = rows.stream().filter(r -> r.daysOverdue() > 0).map(ScheduleRow::unliquidated).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Schedule(d, rows, total, overdue);
    }

    record OverdueStatement(String employeeNo, String employeeName, String orgUnitCode, String position, List<ScheduleRow> advances,
            BigDecimal totalUnliquidated, long maxDaysOverdue) {
    }

    /**
     * Account statements of employees with overdue unliquidated cash advances (TOR 16.2(a)), one per employee, optionally
     * for one office: each overdue advance, what is still unliquidated and how many days it is past its liquidation date.
     */
    @Transactional(readOnly = true)
    public List<OverdueStatement> overdueStatements(LocalDate asOf, String orgUnitCode) {
        var rows = schedule(asOf).rows().stream().filter(r -> r.daysOverdue() > 0 && r.unliquidated().signum() > 0)
                .filter(r -> orgUnitCode == null || orgUnitCode.isBlank() || r.orgUnitCode().equalsIgnoreCase(orgUnitCode.trim())).toList();
        var byEmployee = new java.util.LinkedHashMap<String, List<ScheduleRow>>();
        rows.forEach(r -> byEmployee.computeIfAbsent(r.employeeNo(), k -> new ArrayList<>()).add(r));
        return byEmployee.values().stream().map(list -> {
            var first = list.getFirst();
            var position = employees.findByEmployeeNo(first.employeeNo()).map(Employee::getPosition).orElse(null);
            return new OverdueStatement(first.employeeNo(), first.employeeName(), first.orgUnitCode(), position, list,
                    list.stream().map(ScheduleRow::unliquidated).reduce(BigDecimal.ZERO, BigDecimal::add),
                    list.stream().mapToLong(ScheduleRow::daysOverdue).max().orElse(0));
        }).toList();
    }

    record LedgerEntry(LocalDate date, String kind, String reference, String description, BigDecimal debit, BigDecimal credit, BigDecimal balance) {
    }

    record EmployeeLedger(String employeeNo, String name, List<LedgerEntry> entries, BigDecimal balance) {
    }

    /** The employee's receivable ledger: advances granted, expenses liquidated and cash refunded. */
    @Transactional(readOnly = true)
    public EmployeeLedger ledger(UUID employeeId) {
        var visible = access.requireAny(AgentService.READ);
        var emp = employees.findByPublicId(employeeId).orElseThrow(() -> new Errors.NotFound("Employee"));
        ArScopes.requireUnit(access, AgentService.READ, emp.getOrgUnitId(), "Employee");
        var raw = new ArrayList<LedgerEntry>();
        for (var ca : advances.findByEmployeeIdOrderByCaDateAsc(emp.getId())) {
            if (ca.getGrantedOn() == null || !visible.allows(ca.getOrgUnitId(), ca.getFundCode())) {
                continue;
            }
            raw.add(new LedgerEntry(ca.getGrantedOn(), "ADVANCE", ca.getCaNo(), ca.getPurpose(), ca.getAmount(), BigDecimal.ZERO, null));
            for (var l : liquidations.findByCashAdvanceIdOrderBySubmittedAtAsc(ca.getId())) {
                if ("POSTED".equals(l.getStatus())) {
                    if (l.expenses().signum() > 0) {
                        raw.add(new LedgerEntry(l.getLiquidationDate(), "LIQUIDATION", ca.getCaNo(), "Expenses liquidated", BigDecimal.ZERO, l.expenses(), null));
                    }
                    if (l.getRefundAmount().signum() > 0) {
                        raw.add(new LedgerEntry(l.getLiquidationDate(), "REFUND", l.getRefundReference(), "Cash refunded", BigDecimal.ZERO,
                                l.getRefundAmount(), null));
                    }
                }
            }
        }
        raw.sort(Comparator.comparing(LedgerEntry::date).thenComparing(x -> x.debit().signum() > 0 ? 0 : 1));
        var out = new ArrayList<LedgerEntry>();
        var bal = BigDecimal.ZERO;
        for (var x : raw) {
            bal = bal.add(x.debit()).subtract(x.credit());
            out.add(new LedgerEntry(x.date(), x.kind(), x.reference(), x.description(), x.debit(), x.credit(), bal));
        }
        return new EmployeeLedger(emp.getEmployeeNo(), emp.getName(), out, bal);
    }

    /** Employees with an advance past its liquidation date on {@code asOf}, within {@code scope}, for dunning and demand letters (TOR 25.4.2). */
    List<LetterService.Debt> overdueDebts(LocalDate asOf, ph.gov.pcso.fas.shared.security.DataScope scope) {
        var byEmployee = new java.util.TreeMap<Long, List<CashAdvance>>();
        for (var ca : advances.outstanding()) {
            if (overdueDays(ca, asOf) > 0 && scope.allows(ca.getOrgUnitId(), ca.getFundCode())) {
                byEmployee.computeIfAbsent(ca.getEmployeeId(), k -> new ArrayList<>()).add(ca);
            }
        }
        var out = new ArrayList<LetterService.Debt>();
        byEmployee.forEach((id, list) -> {
            var emp = employees.findById(id).orElseThrow();
            var oldest = list.stream().map(CashAdvance::getLiquidationDue).min(Comparator.naturalOrder()).orElseThrow();
            out.add(new LetterService.Debt("EMPLOYEE", id, emp.getEmployeeNo(), emp.getName(), emp.getOrgUnitId(),
                    list.stream().map(CashAdvance::unliquidated).reduce(BigDecimal.ZERO, BigDecimal::add), oldest, ChronoUnit.DAYS.between(oldest, asOf)));
        });
        return out;
    }

    long orgUnitOf(long employeeId) {
        return employees.findById(employeeId).orElseThrow().getOrgUnitId();
    }

    private static long overdueDays(CashAdvance ca, LocalDate asOf) {
        return Math.max(0, ChronoUnit.DAYS.between(ca.getLiquidationDue(), asOf));
    }

    private EmployeeView view(Employee e) {
        var open = advances.findByEmployeeIdOrderByCaDateAsc(e.getId()).stream().filter(c -> "OUTSTANDING".equals(c.getStatus()))
                .map(CashAdvance::unliquidated).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new EmployeeView(e.getPublicId(), e.getEmployeeNo(), e.getName(), org.unit(e.getOrgUnitId()).orElseThrow().code(), e.getPosition(),
                e.getEmail(), e.getPayeeSupplierId() == null ? null : suppliers.findById(e.getPayeeSupplierId()).map(SupplierDirectory.SupplierRef::code)
                        .orElse(null), e.active() ? "ACTIVE" : "INACTIVE", open,
                e.getFasUserId() == null ? null : users.find(e.getFasUserId()).map(UserDirectory.UserRef::publicId).orElse(null),
                e.getFasUserId() == null ? null : users.find(e.getFasUserId()).map(UserDirectory.UserRef::displayName).orElse(null),
                e.getEmploymentType());
    }

    private AdvanceView view(CashAdvance ca, LocalDate today) {
        // the advance is granted by its disbursement voucher: approved on and posted on are the voucher's (TOR 1.8)
        var dv = ca.getDvId() == null ? java.util.Optional.<DisbursementApi.Payable>empty() : disbursements.find(ca.getDvId());
        var journal = dv.map(DisbursementApi.Payable::journalId).orElse(null);
        var posted = journal == null ? null : posting.posted(List.of(journal)).get(journal);
        var emp = employees.findById(ca.getEmployeeId()).orElseThrow();
        return new AdvanceView(ca.getPublicId(), ca.getCaNo(), emp.getEmployeeNo(), emp.getName(), ca.getFundCode(),
                org.unit(ca.getOrgUnitId()).orElseThrow().code(), ca.getPurpose(), ca.getAmount(), ca.getCaDate(), ca.getLiquidationDue(), ca.getStatus(),
                ca.getLiquidatedAmount(), ca.getRefundedAmount(), "CANCELLED".equals(ca.getStatus()) ? BigDecimal.ZERO : ca.unliquidated(),
                "OUTSTANDING".equals(ca.getStatus()) ? overdueDays(ca, today) : 0, ca.getDvId(),
                liquidations.existsByCashAdvanceIdAndStatus(ca.getId(), "PENDING"), dv.map(DisbursementApi.Payable::dvNo).orElse(null),
                dv.map(DisbursementApi.Payable::approvedAt).orElse(null), posted == null ? null : posted.journalNo(), posted == null ? null : posted.postedAt());
    }

    private LiquidationView view(Liquidation l, CashAdvance ca) {
        return new LiquidationView(l.getPublicId(), ca.getCaNo(), l.getLiquidationDate(), l.expenses(), l.getRefundAmount(), l.getRefundReference(),
                l.getStatus(), l.getJournalId(), l.getLines().stream().map(x -> new LiquidationLineInput(x.getAccountCode(), x.getDescription(),
                        x.getDocumentRef(), x.getAmount())).toList());
    }

    private static Map<String, Object> snapshot(Employee e) {
        var m = new java.util.LinkedHashMap<String, Object>();
        m.put("name", String.valueOf(e.getName()));
        m.put("orgUnitId", e.getOrgUnitId());
        m.put("position", String.valueOf(e.getPosition()));
        m.put("email", String.valueOf(e.getEmail()));
        m.put("payeeSupplierId", String.valueOf(e.getPayeeSupplierId()));
        m.put("fasUserId", String.valueOf(e.getFasUserId()));
        m.put("active", e.active());
        m.put("employmentType", e.getEmploymentType());
        return m;
    }

    private static String money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
