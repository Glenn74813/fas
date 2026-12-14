package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;

/**
 * Petty cash on the imprest system (TOR 17). A fund holds a fixed imprest amount in its own GL account (funded by an
 * ordinary voucher). The custodian pays small expenses with numbered petty cash vouchers (TOR 17.1); the balance on
 * any date is the imprest less the vouchers not yet replenished (TOR 17.2). Replenishment submits one disbursement
 * voucher to the custodian charging the expense accounts of the vouchers it covers, so expenses, budget and taxes are
 * recognized there; when its check is released the vouchers are replenished and the fund is whole again.
 */
@Service
class PettyCashService {

    static final String MANAGE = "cash:pcf:manage";
    static final String ISSUE = "cash:pcv:issue";
    static final String SERIES = "PETTY_CASH_VOUCHER";
    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_\\-]{1,29}");

    private final PettyCashRules limits;
    private final ph.gov.pcso.fas.accounting.PostingApi posting;
    private final PettyCashFundRepository funds;
    private final PettyCashVoucherRepository vouchers;
    private final DisbursementApi disbursements;
    private final SupplierDirectory suppliers;
    private final UserDirectory users;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final NumberingApi numbering;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ph.gov.pcso.fas.workflow.WorkflowApi workflow;
    /** The setting up of a fund is approved through the workflow engine (TOR 1.17; increment 72). */
    static final String FUND_WORKFLOW = "CASH_PETTY_FUND";

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;
    private PettyCashBalances balances;
    private PettyCashExpenseRepository expenses;
    private PettyCashReplenishmentRepository replenishments;

    @org.springframework.beans.factory.annotation.Autowired
    void tor17(PettyCashBalances balances, PettyCashExpenseRepository expenses, PettyCashReplenishmentRepository replenishments) {
        this.balances = balances;
        this.expenses = expenses;
        this.replenishments = replenishments;
    }

    PettyCashService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, PettyCashFundRepository funds, PettyCashVoucherRepository vouchers, DisbursementApi disbursements,
            SupplierDirectory suppliers, UserDirectory users, ChartApi chart, OrgDirectory org, NumberingApi numbering,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, PettyCashRules limits,
            ph.gov.pcso.fas.accounting.PostingApi posting, ph.gov.pcso.fas.workflow.WorkflowApi workflow) {
        this.validation = validation;
        this.workflow = workflow;
        this.posting = posting;
        this.limits = limits;
        this.funds = funds;
        this.vouchers = vouchers;
        this.disbursements = disbursements;
        this.suppliers = suppliers;
        this.users = users;
        this.chart = chart;
        this.org = org;
        this.numbering = numbering;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record FundInput(String code, String name, String fundCode, UUID orgUnitId, UUID custodianUserId, UUID payeeSupplierId,
            String glAccountCode, BigDecimal imprestAmount) {
    }

    /** {@code advancesOut}: advances not yet liquidated; {@code replenishmentDue}: at or below the replenishment point (TOR 17.2). */
    record FundView(UUID id, String code, String name, String fundCode, String orgUnitCode, String custodian, boolean mine,
            String glAccountCode, BigDecimal imprestAmount, BigDecimal unreplenished, BigDecimal balance, String status, BigDecimal advancesOut,
            int overdueAdvances, boolean replenishmentDue) {
    }

    /**
     * {@code kind} EXPENSE or ADVANCE; {@code expenseTotal}: the receipts matched to it (null for an advance not yet
     * liquidated); {@code refundAmount} returned to the fund, {@code additionalAmount} paid out on liquidation (TOR 17.1).
     */
    record VoucherView(UUID id, String pcvNo, LocalDate pcvDate, String payee, String purpose, String accountCode, BigDecimal amount,
            String status, UUID replenishmentDv, String cancelReason, java.time.Instant issuedAt, String replenishmentDvNo, String journalNo,
            java.time.Instant postedAt, String kind, LocalDate liquidatedOn, BigDecimal expenseTotal, BigDecimal refundAmount,
            BigDecimal additionalAmount, LocalDate replenishedOn, LocalDate cancelledOn) {
    }

    /**
     * The fund's cash on hand per books on {@code asOf} (TOR 17.2): the imprest less what is out of it: advances not yet
     * liquidated and liquidated vouchers waiting for replenishment (some in a replenishment voucher not yet released).
     * {@code replenishAt}: the replenishment point (null when not set); {@code lastReplenishment}: the latest
     * requested on or before the date, with the balance upon it.
     */
    record Balance(String fundCode, LocalDate asOf, BigDecimal imprest, BigDecimal unreplenished, BigDecimal balance, BigDecimal advancesOut,
            BigDecimal awaitingReplenishment, BigDecimal inReplenishment, int vouchersOut, int overdueAdvances, BigDecimal replenishAt,
            boolean replenishmentDue, PettyCashBalances.ReplenishmentView lastReplenishment, LocalDate established) {
    }

    /** A receipt matched to a voucher: entered with an EXPENSE voucher, or on the liquidation of an ADVANCE (TOR 17.1). */
    record ExpenseInput(LocalDate expenseDate, String receiptType, String receiptNo, String supplierName, String supplierTin, String particulars,
            String accountCode, BigDecimal amount) {
    }

    record ExpenseView(int lineNo, LocalDate expenseDate, String receiptType, String receiptNo, String supplierName, String supplierTin,
            String particulars, String accountCode, BigDecimal amount) {
    }

    /**
     * A new petty cash voucher. {@code kind} EXPENSE (default): paid against receipts, {@code expenses} (or, if none, one
     * receipt made of the voucher's own payee, account, amount, {@code receiptType} and {@code receiptNo}) total the
     * amount; ADVANCE: cash given for {@code accountCode}, its receipts recorded on liquidation.
     */
    record IssueInput(LocalDate pcvDate, String kind, String payee, String purpose, String accountCode, BigDecimal amount, String receiptType,
            String receiptNo, String supplierTin, List<ExpenseInput> expenses) {
    }

    // --- funds ---

    @Transactional
    public FundView createFund(FundInput in) {
        access.requireAny(MANAGE);
        var code = in.code() == null ? "" : in.code().trim().toUpperCase();
        if (!CODE.matcher(code).matches() || funds.findByCode(code).isPresent()) {
            throw new Errors.RuleViolation("INVALID_CODE", "A new code of 2-30 characters (A-Z, 0-9, '_', '-') is required");
        }
        var fund = in.fundCode() == null ? null : in.fundCode().trim().toUpperCase();
        if (fund == null || !org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        var unit = Optional.ofNullable(in.orgUnitId()).flatMap(id -> org.unitOn(id, clock.today()))
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the office"));
        access.require(MANAGE, AccessGuard.Scope.of(unit.id(), fund));
        var custodian = Optional.ofNullable(in.custodianUserId()).flatMap(users::findByPublicId).filter(UserDirectory.UserRef::active)
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_CUSTODIAN", "Choose an active user as custodian"));
        var payee = Optional.ofNullable(in.payeeSupplierId()).flatMap(suppliers::find).filter(SupplierDirectory.SupplierRef::active)
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_PAYEE", "Choose the custodian's payee record in the supplier master"));
        var gl = Optional.ofNullable(in.glAccountCode()).flatMap(c -> chart.account(c, clock.today()))
                .filter(a -> a.type().equals("ASSET") && a.postable() && a.active() && !a.controlAccount())
                .orElseThrow(() -> new Errors.RuleViolation("INVALID_GL_ACCOUNT", "The petty cash GL account must be an active detail ASSET account"));
        if (in.imprestAmount() == null || in.imprestAmount().signum() <= 0 || in.imprestAmount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "A positive imprest amount in centavos is required");
        }
        var f = funds.save(new PettyCashFund(code, in.name() == null || in.name().isBlank() ? code : in.name().trim(), fund, unit.id(),
                custodian.id(), payee.id(), gl.code(), in.imprestAmount(), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("cashmanagement", "pettycash", "PETTY_CASH_FUND_CREATED").object("PettyCashFund", code)
                .after(Map.of("imprest", in.imprestAmount().toPlainString(), "custodian", custodian.displayName())).build());
        // the fund is used only once its setting up is approved by another person
        workflow.start(new ph.gov.pcso.fas.workflow.WorkflowApi.StartRequest(FUND_WORKFLOW, f.getPublicId().toString(), "Petty cash fund " + code
                + " · imprest " + in.imprestAmount().toPlainString() + " · custodian " + custodian.displayName(), in.imprestAmount(), "PHP", fund,
                unit.id(), java.util.Set.of(custodian.id())));
        return view(f);
    }

    /** The approval of a fund's setting up: approved, it becomes active; refused or returned, it is rejected. */
    @EventListener
    void onFundDecided(ph.gov.pcso.fas.workflow.WorkflowEvents.InstanceCompleted e) {
        if (!FUND_WORKFLOW.equals(e.documentType())) {
            return;
        }
        var f = funds.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                f.approved(e.actorUserId(), clock.now());
                audit.record(AuditEntry.of("cashmanagement", "pettycash", "PETTY_CASH_FUND_APPROVED").object("PettyCashFund", f.getCode())
                        .severity(AuditEntry.Severity.MEDIUM).build());
            }
            case REJECTED, RETURNED, CANCELLED -> {
                f.rejected();
                audit.record(AuditEntry.of("cashmanagement", "pettycash", "PETTY_CASH_FUND_REJECTED").object("PettyCashFund", f.getCode())
                        .reason(e.reason()).build());
            }
        }
    }

    record Custodian(UUID userId, String displayName) {
    }

    /** People who may be custodians: active users holding the petty cash voucher permission. */
    @Transactional(readOnly = true)
    public List<Custodian> custodians() {
        var visible = access.requireAny(MANAGE);
        if (visible.everything()) {
            return users.holders(ISSUE, AccessGuard.Scope.ANY).stream().map(u -> new Custodian(u.publicId(), u.displayName())).toList();
        }
        // a branch fund manager picks among the voucher issuers of their offices (Inc 164)
        var holders = new java.util.LinkedHashMap<Long, UserDirectory.UserRef>();
        for (var reach : visible.reaches()) {
            var units = reach.orgUnitIds() == null ? java.util.Collections.<Long>singleton(null) : reach.orgUnitIds();
            for (var unit : units) {
                users.holders(ISSUE, AccessGuard.Scope.of(unit, reach.fundCode())).forEach(u -> holders.put(u.id(), u));
            }
        }
        return holders.values().stream().map(u -> new Custodian(u.publicId(), u.displayName())).toList();
    }

    @Transactional(readOnly = true)
    public List<FundView> funds() {
        var visible = access.requireAny(CollectionService.REPORT);
        return funds.findAllByOrderByCodeAsc().stream().filter(f -> visible.allows(f.getOrgUnitId(), f.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public Balance balance(UUID fundId, LocalDate asOf) {
        access.requireAny(CollectionService.REPORT);
        var f = funds.findByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        access.requireRecord(CollectionService.REPORT, f.getOrgUnitId(), f.getFundCode(), "Petty cash fund");
        return balanceOf(f, asOf == null ? clock.today() : asOf);
    }

    private Balance balanceOf(PettyCashFund f, LocalDate date) {
        var p = balances.on(f, date);
        var at = balances.replenishAt(f, date);
        var last = replenishments.findByFundIdOrderByRequestedOnDescIdDesc(f.getId()).stream().filter(r -> !r.getRequestedOn().isAfter(date))
                .findFirst().map(balances::view).orElse(null);
        return new Balance(f.getCode(), date, p.imprest(), p.unreplenished(), p.balance(), p.advancesOut(), p.awaitingReplenishment(),
                p.inReplenishment(), p.vouchersOut(), p.overdueAdvances(), at, at != null && p.imprest().signum() > 0 && p.balance().compareTo(at) <= 0,
                last, p.established());
    }

    /** The replenishments of a fund, latest first, each with its computation (TOR 17.2). */
    @Transactional(readOnly = true)
    public List<PettyCashBalances.ReplenishmentView> replenishments(UUID fundId) {
        access.requireAny(CollectionService.REPORT);
        var f = funds.findByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        access.requireRecord(CollectionService.REPORT, f.getOrgUnitId(), f.getFundCode(), "Petty cash fund");
        return balances.replenishments(f);
    }

    record PreviewVoucher(String pcvNo, LocalDate pcvDate, String kind, String payee, BigDecimal amount) {
    }

    /**
     * What a replenishment requested today would be (TOR 17.2): the cash on hand per books, the matched vouchers it would
     * replenish and their receipts by account, the advances not yet liquidated (left out), and the balance upon
     * replenishment, which is the imprest less those advances.
     */
    record ReplenishmentPreview(String fundCode, LocalDate asOf, BigDecimal imprest, BigDecimal balanceBefore, List<PreviewVoucher> vouchers,
            Map<String, BigDecimal> byAccount, BigDecimal amount, List<PreviewVoucher> advancesNotLiquidated, BigDecimal advancesOut,
            BigDecimal balanceAfter, BigDecimal countTolerance, boolean replenishmentDue) {
    }

    @Transactional(readOnly = true)
    public ReplenishmentPreview replenishmentPreview(UUID fundId) {
        access.requireAny(CollectionService.REPORT);
        var f = funds.findByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        access.requireRecord(CollectionService.REPORT, f.getOrgUnitId(), f.getFundCode(), "Petty cash fund");
        var today = clock.today();
        var b = balanceOf(f, today);
        var ready = new ArrayList<PreviewVoucher>();
        var advances = new ArrayList<PreviewVoucher>();
        var byAccount = new java.util.TreeMap<String, BigDecimal>();
        var amount = BigDecimal.ZERO;
        for (var v : vouchers.findByFundIdAndStatusOrderByPcvDateAscIdAsc(f.getId(), PettyCashVoucher.Status.ISSUED)) {
            if (v.liquidated()) {
                ready.add(new PreviewVoucher(v.getPcvNo(), v.getPcvDate(), v.getKind().name(), v.getPayee(), PettyCashBalances.money(v.getExpenseTotal())));
                amount = amount.add(v.getExpenseTotal());
                for (var e : expenses.findByVoucherIdOrderByLineNoAsc(v.getId())) {
                    byAccount.merge(e.getAccountCode(), PettyCashBalances.money(e.getAmount()), BigDecimal::add);
                }
            } else {
                advances.add(new PreviewVoucher(v.getPcvNo(), v.getPcvDate(), v.getKind().name(), v.getPayee(), PettyCashBalances.money(v.getAmount())));
            }
        }
        amount = PettyCashBalances.money(amount);
        return new ReplenishmentPreview(f.getCode(), today, b.imprest(), b.balance(), ready, byAccount, amount, advances, b.advancesOut(),
                b.balance().add(amount), PettyCashBalances.money(limits.liquidation(today).tolerance()), b.replenishmentDue());
    }

    record Unreplenished(String fundCode, String pcvNo, LocalDate pcvDate, String payee, String accountCode, BigDecimal amount, String status) {
    }

    record UnreplenishedListing(LocalDate asOf, List<Unreplenished> vouchers, Map<String, BigDecimal> byAccount, BigDecimal total) {
    }

    /**
     * Vouchers paid out of petty cash on or before {@code asOf} and not yet replenished: at year-end they are recognized
     * as expenses (Dr the accounts / Cr Petty Cash), GAM Vol. I ch. 19. The accountant books it from this list.
     */
    @Transactional(readOnly = true)
    public UnreplenishedListing unreplenished(LocalDate asOf) {
        var visible = access.requireAny(MANAGE);
        var d = asOf == null ? clock.today() : asOf;
        var rows = new java.util.ArrayList<Unreplenished>();
        for (var f : funds.findAll().stream().filter(x -> visible.allows(x.getOrgUnitId(), x.getFundCode())).toList()) {
            for (var v : vouchers.findByFundIdOrderByPcvDateAscIdAsc(f.getId())) {
                if (!v.getPcvDate().isAfter(d) && (v.getStatus() == PettyCashVoucher.Status.ISSUED || v.getStatus() == PettyCashVoucher.Status.REPLENISHMENT_PENDING)) {
                    rows.add(new Unreplenished(f.getCode(), v.getPcvNo(), v.getPcvDate(), v.getPayee(), v.getAccountCode(), v.getAmount(), v.getStatus().name()));
                }
            }
        }
        var byAccount = new java.util.TreeMap<String, BigDecimal>();
        rows.forEach(r -> byAccount.merge(r.accountCode(), r.amount(), BigDecimal::add));
        return new UnreplenishedListing(d, rows, byAccount, rows.stream().map(Unreplenished::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** PCSO's limits (setting cash.petty-cash-rules): the ceiling per voucher, no splitting, and accounts petty cash may not pay. */
    private void checkExcluded(LocalDate date, String account) {
        var r = limits.on(date).orElse(null);
        if (r != null && r.excludedAccounts() != null && r.excludedAccounts().contains(account)) {
            throw new Errors.RuleViolation("PETTY_CASH_EXCLUDED", "Petty cash may not be charged to " + account + "; pay it through a disbursement voucher");
        }
    }

    private void checkLimits(long fundId, LocalDate date, String payee, String account, BigDecimal amount) {
        var r = limits.on(date).orElse(null);
        if (r == null) {
            return;
        }
        checkExcluded(date, account);
        if (r.maxPerVoucher() == null) {
            return;
        }
        if (amount.compareTo(r.maxPerVoucher()) > 0) {
            throw new Errors.RuleViolation("PETTY_CASH_LIMIT", "A petty cash voucher may pay up to " + r.maxPerVoucher().toPlainString()
                    + "; pay this through a disbursement voucher");
        }
        var window = r.splitWindowDays() == null ? 0 : r.splitWindowDays();
        var same = vouchers.findByFundIdOrderByPcvDateAscIdAsc(fundId).stream()
                .filter(v -> v.getStatus() != PettyCashVoucher.Status.CANCELLED && v.getPayee().equalsIgnoreCase(payee) && v.getAccountCode().equals(account)
                        && !v.getPcvDate().isBefore(date.minusDays(window)) && !v.getPcvDate().isAfter(date.plusDays(window)))
                .map(PettyCashVoucher::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (same.signum() > 0 && same.add(amount).compareTo(r.maxPerVoucher()) > 0) {
            throw new Errors.RuleViolation("PETTY_CASH_SPLIT", "With the other vouchers to " + payee + " for " + account + " around " + date + " this comes to "
                    + same.add(amount).toPlainString() + ", above the " + r.maxPerVoucher().toPlainString()
                    + " limit; one purchase is not split into several vouchers. Pay it through a disbursement voucher");
        }
    }

    // --- vouchers (custodian) ---

    @Transactional
    public VoucherView issue(UUID fundId, LocalDate date, String payee, String purpose, String accountCode, BigDecimal amount) {
        return issue(fundId, new IssueInput(date, null, payee, purpose, accountCode, amount, null, null, null, null));
    }

    /** Pays a petty cash voucher (TOR 17.1): an EXPENSE voucher with its receipts, or an ADVANCE to be liquidated. */
    @Transactional
    public VoucherView issue(UUID fundId, IssueInput in) {
        access.requireAny(ISSUE);
        var f = custodianFund(fundId);
        var d = in.pcvDate() == null ? clock.today() : in.pcvDate();
        var payee = in.payee();
        var purpose = in.purpose();
        var accountCode = in.accountCode();
        var amount = in.amount();
        PettyCashVoucher.Kind kind;
        try {
            kind = in.kind() == null || in.kind().isBlank() ? PettyCashVoucher.Kind.EXPENSE : PettyCashVoucher.Kind.valueOf(in.kind().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_KIND", "A petty cash voucher pays an expense or a cash advance");
        }
        if (kind == PettyCashVoucher.Kind.ADVANCE && !limits.liquidation(d).allowsAdvances()) {
            throw new Errors.RuleViolation("PETTY_CASH_NO_ADVANCES", "PCSO's petty cash rules do not allow cash advances; pay against receipts");
        }
        if (payee == null || payee.isBlank() || purpose == null || purpose.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Payee and purpose are required");
        }
        if (d.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "A petty cash voucher cannot be dated after today");
        }
        if ((accountCode == null || accountCode.isBlank()) && in.expenses() != null && !in.expenses().isEmpty()) {
            accountCode = in.expenses().get(0).accountCode();
        }
        var account = Optional.ofNullable(accountCode).flatMap(c -> chart.account(c, d))
                .filter(a -> a.postable() && a.active() && !a.controlAccount())
                .orElseThrow(() -> new Errors.RuleViolation("INVALID_ACCOUNT", "Charge to an active detail account"));
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "A positive amount in centavos is required");
        }
        checkLimits(f.getId(), d, payee.trim(), account.code(), amount);
        var receipts = List.<ExpenseInput>of();
        if (kind == PettyCashVoucher.Kind.EXPENSE) {
            receipts = in.expenses() == null || in.expenses().isEmpty()
                    ? List.of(new ExpenseInput(d, in.receiptType(), in.receiptNo(), payee.trim(), in.supplierTin(), purpose.trim(), account.code(), amount))
                    : in.expenses();
            var total = checkReceipts(receipts, d, null);
            if (total.compareTo(amount) != 0) {
                throw new Errors.RuleViolation("PCV_RECEIPTS_DIFFER", "The receipts total " + total.toPlainString() + ", not the voucher's "
                        + amount.toPlainString() + "; for cash given before the receipts, pay a cash advance");
            }
        }
        // the cash on hand on the voucher's date and today, so a back-dated voucher cannot overdraw the fund either
        var available = balances.on(f, d, true).balance().min(balances.on(f, clock.today(), true).balance());
        if (available.compareTo(amount) < 0) {
            throw new Errors.RuleViolation("PETTY_CASH_SHORT", "The fund has " + available.toPlainString() + " left; replenish it first");
        }
        var unit = org.unit(f.getOrgUnitId()).orElseThrow();
        // TOR 1.11, 1.12: the user-defined rules for petty cash vouchers
        validation.enforce(CashValidationTargets.PETTY_CASH, d, ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject.of(
                ph.gov.pcso.fas.systemconfiguration.DataValidation.values("pettyCashFund", f.getCode(), "fund", f.getFundCode(), "officeCode", unit.code(),
                        "pcvDate", d, "payee", payee.trim(), "purpose", purpose.trim(), "accountCode", account.code(), "amount", amount)), "petty cash voucher");
        var id = UUID.randomUUID();
        var number = numbering.allocate(SERIES, Map.of("FUND", f.getFundCode(), "ORG_UNIT", unit.code()), d, "PETTY_CASH_VOUCHER", id.toString());
        var v = vouchers.save(new PettyCashVoucher(number.number(), number.id(), f.getId(), d, payee.trim(), purpose.trim(), account.code(),
                amount, currentUser.requireId(), clock.now()).kind(kind));
        if (kind == PettyCashVoucher.Kind.EXPENSE) {
            saveReceipts(v, receipts, d);
            v.liquidated(amount, d, currentUser.requireId());
        }
        audit.record(AuditEntry.of("cashmanagement", "pettycash", "PCV_ISSUED").object("PettyCashVoucher", v.getPcvNo())
                .after(Map.of("amount", amount.toPlainString(), "fund", f.getCode(), "kind", kind.name())).build());
        return view(v);
    }

    /**
     * Liquidates a cash advance (TOR 17.1): its receipts are recorded against its PCV number and matched to the cash
     * given; unspent cash is returned to the fund, an overspend is paid out of it (within the fund's cash and the limit
     * per voucher). Only the custodian, once, while the voucher is issued.
     */
    @Transactional
    public VoucherView liquidate(UUID pcvId, LocalDate on, List<ExpenseInput> receipts) {
        access.requireAny(ISSUE);
        var v = vouchers.findByPublicId(pcvId).orElseThrow(() -> new Errors.NotFound("Petty cash voucher"));
        var f = custodianFund(funds.findById(v.getFundId()).orElseThrow().getPublicId());
        if (v.getKind() != PettyCashVoucher.Kind.ADVANCE) {
            throw new Errors.Conflict("PCV_NOT_ADVANCE", "Petty cash voucher " + v.getPcvNo() + " was paid against receipts; it needs no liquidation");
        }
        if (v.getStatus() != PettyCashVoucher.Status.ISSUED || v.liquidated()) {
            throw new Errors.Conflict("PCV_STATUS", "Petty cash voucher " + v.getPcvNo() + " is " + (v.liquidated() ? "already liquidated" : v.getStatus()));
        }
        var d = on == null ? clock.today() : on;
        if (d.isBefore(v.getPcvDate()) || d.isAfter(clock.today())) {
            throw new Errors.RuleViolation("LIQUIDATION_DATE", "The liquidation is dated from the voucher's date (" + v.getPcvDate() + ") to today");
        }
        if (receipts == null || receipts.isEmpty()) {
            throw new Errors.RuleViolation("RECEIPTS_REQUIRED", "Record the receipts of what the advance paid");
        }
        var total = checkReceipts(receipts, d, v.getPcvDate());
        if (receipts.stream().anyMatch(r -> "NONE".equalsIgnoreCase(r.receiptType()))) {
            throw new Errors.RuleViolation("RECEIPT_REQUIRED", "Each expense needs its receipt, or a certification in lieu of one");
        }
        var additional = total.subtract(v.getAmount());
        if (additional.signum() > 0) {
            var r = limits.on(d).orElse(null);
            if (r != null && r.maxPerVoucher() != null && total.compareTo(r.maxPerVoucher()) > 0) {
                throw new Errors.RuleViolation("PETTY_CASH_LIMIT", "The receipts total " + total.toPlainString() + ", above the "
                        + r.maxPerVoucher().toPlainString() + " a petty cash voucher may pay; pay the rest through a disbursement voucher");
            }
            var available = balances.on(f, d, true).balance().min(balances.on(f, clock.today(), true).balance());
            if (available.compareTo(additional) < 0) {
                throw new Errors.RuleViolation("PETTY_CASH_SHORT", "The overspend of " + additional.toPlainString() + " is more than the "
                        + available.toPlainString() + " left in the fund");
            }
        }
        saveReceipts(v, receipts, d);
        v.liquidated(total, d, currentUser.requireId());
        audit.record(AuditEntry.of("cashmanagement", "pettycash", "PCV_LIQUIDATED").object("PettyCashVoucher", v.getPcvNo())
                .after(Map.of("receipts", total.toPlainString(), "refund", v.getRefundAmount().toPlainString(), "additional",
                        v.getAdditionalAmount().toPlainString()))
                .build());
        return view(v);
    }

    /** The receipts of one voucher: accounts, amounts, dates and no receipt matched to another voucher. Returns their total. */
    private BigDecimal checkReceipts(List<ExpenseInput> receipts, LocalDate on, LocalDate notBefore) {
        if (receipts.size() > 50) {
            throw new Errors.RuleViolation("TOO_MANY_RECEIPTS", "At most 50 receipts a voucher");
        }
        var total = BigDecimal.ZERO;
        var seen = new java.util.HashSet<String>();
        for (var r : receipts) {
            if (r == null || r.amount() == null || r.amount().signum() <= 0 || r.amount().stripTrailingZeros().scale() > 2) {
                throw new Errors.RuleViolation("INVALID_AMOUNT", "Each receipt needs a positive amount in centavos");
            }
            if (r.supplierName() == null || r.supplierName().isBlank() || r.particulars() == null || r.particulars().isBlank()) {
                throw new Errors.RuleViolation("REQUIRED", "Each receipt needs the supplier and what was bought");
            }
            var type = receiptType(r.receiptType());
            var no = r.receiptNo() == null || r.receiptNo().isBlank() ? null : r.receiptNo().trim();
            if (no == null && type != PettyCashExpense.ReceiptType.CERTIFICATION && type != PettyCashExpense.ReceiptType.NONE) {
                throw new Errors.RuleViolation("RECEIPT_NO_REQUIRED", "Enter the number of the receipt or invoice");
            }
            var date = r.expenseDate() == null ? on : r.expenseDate();
            var certMax = limits.liquidation(date).certificationLimit();
            if (type == PettyCashExpense.ReceiptType.CERTIFICATION && r.amount().compareTo(certMax) > 0) {
                throw new Errors.RuleViolation("CERTIFICATION_LIMIT", "A certification in lieu of a receipt covers an expense of up to "
                        + certMax.toPlainString() + " (COA Circular 2017-001); get the receipt for " + r.amount().toPlainString());
            }
            if (date.isAfter(clock.today())) {
                throw new Errors.RuleViolation("FUTURE_DATE", "A receipt cannot be dated after today");
            }
            var account = Optional.ofNullable(r.accountCode()).flatMap(c -> chart.account(c, date)).filter(a -> a.postable() && a.active() && !a.controlAccount())
                    .orElseThrow(() -> new Errors.RuleViolation("INVALID_ACCOUNT", "Charge each receipt to an active detail account"));
            checkExcluded(date, account.code());
            if (no != null) {
                var key = type + "|" + no.toUpperCase() + "|" + r.supplierName().trim().toUpperCase();
                if (!seen.add(key)) {
                    throw new Errors.RuleViolation("DUPLICATE_RECEIPT", "Receipt " + no + " is entered twice");
                }
                duplicateReceipt(type, no, r.supplierName().trim(), r.supplierTin()).ifPresent(other -> {
                    throw new Errors.RuleViolation("DUPLICATE_RECEIPT", "Receipt " + no + " of " + r.supplierName().trim()
                            + " is already matched to petty cash voucher " + other);
                });
            }
            total = total.add(r.amount());
        }
        return total;
    }

    /** The PCV number another live voucher matched this receipt to (same type and number, same supplier by name or TIN). */
    private Optional<String> duplicateReceipt(PettyCashExpense.ReceiptType type, String no, String supplier, String tin) {
        for (var e : expenses.findByReceiptNo(no)) {
            if (e.getReceiptType() != type) {
                continue;
            }
            var same = e.getSupplierName().equalsIgnoreCase(supplier) || (tin != null && !tin.isBlank() && tin.trim().equals(e.getSupplierTin()));
            var other = vouchers.findById(e.getVoucherId()).orElseThrow();
            if (same && other.getStatus() != PettyCashVoucher.Status.CANCELLED) {
                return Optional.of(other.getPcvNo());
            }
        }
        return Optional.empty();
    }

    private static PettyCashExpense.ReceiptType receiptType(String t) {
        if (t == null || t.isBlank()) {
            return PettyCashExpense.ReceiptType.NONE;
        }
        try {
            return PettyCashExpense.ReceiptType.valueOf(t.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_RECEIPT_TYPE", "The receipt is an official receipt, a sales or cash invoice, or a certification in lieu of one");
        }
    }

    private void saveReceipts(PettyCashVoucher v, List<ExpenseInput> receipts, LocalDate on) {
        int n = 0;
        for (var r : receipts) {
            var tin = r.supplierTin() == null || r.supplierTin().isBlank() ? null : r.supplierTin().trim();
            var no = r.receiptNo() == null || r.receiptNo().isBlank() ? null : r.receiptNo().trim();
            expenses.save(new PettyCashExpense(v.getId(), ++n, r.expenseDate() == null ? on : r.expenseDate(), receiptType(r.receiptType()), no,
                    r.supplierName().trim(), tin, r.particulars().trim(), r.accountCode().trim(), r.amount(), currentUser.requireId(), clock.now()));
        }
    }

    /** The receipts matched to a voucher. */
    List<ExpenseView> receipts(PettyCashVoucher v) {
        return expenses.findByVoucherIdOrderByLineNoAsc(v.getId()).stream().map(e -> new ExpenseView(e.getLineNo(), e.getExpenseDate(),
                e.getReceiptType().name(), e.getReceiptNo(), e.getSupplierName(), e.getSupplierTin(), e.getParticulars(), e.getAccountCode(),
                PettyCashBalances.money(e.getAmount()))).toList();
    }

    @Transactional
    public VoucherView cancel(UUID pcvId, String reason) {
        access.requireAny(ISSUE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var v = vouchers.findByPublicId(pcvId).orElseThrow(() -> new Errors.NotFound("Petty cash voucher"));
        custodianFund(funds.findById(v.getFundId()).orElseThrow().getPublicId());
        v.cancel(reason.trim(), clock.today());
        numbering.voidNumber(v.getNumberAllocationId(), reason);
        audit.record(AuditEntry.of("cashmanagement", "pettycash", "PCV_CANCELLED").object("PettyCashVoucher", v.getPcvNo()).reason(reason).build());
        return view(v);
    }

    @Transactional(readOnly = true)
    public List<VoucherView> vouchers(UUID fundId) {
        access.requireAny(CollectionService.REPORT);
        var f = funds.findByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        access.requireRecord(CollectionService.REPORT, f.getOrgUnitId(), f.getFundCode(), "Petty cash fund");
        return vouchers.findByFundIdOrderByPcvDateAscIdAsc(f.getId()).stream().map(this::view).toList();
    }

    /** Submits one voucher replenishing every issued petty cash voucher of the fund. Returns the disbursement voucher ID. */
    @Transactional
    public UUID replenish(UUID fundId, String budgetAcknowledgement) {
        return replenish(fundId, budgetAcknowledgement, null, null);
    }

    /**
     * Submits one voucher replenishing every matched (liquidated) voucher of the fund; advances not yet liquidated stay
     * out. Keeps the computation (TOR 17.2): the cash on hand per books, the amount, the balance upon replenishment and,
     * when the custodian counts the cash, the count and its difference (explained when above the tolerance).
     */
    @Transactional
    public UUID replenish(UUID fundId, String budgetAcknowledgement, BigDecimal cashCounted, String countNote) {
        access.requireAny(ISSUE);
        var f = custodianFund(fundId);
        var open = vouchers.findByFundIdAndStatusOrderByPcvDateAscIdAsc(f.getId(), PettyCashVoucher.Status.ISSUED).stream()
                .filter(PettyCashVoucher::liquidated).toList();
        if (open.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_REPLENISH", "No petty cash vouchers are waiting for replenishment (advances are replenished once liquidated)");
        }
        var today = clock.today();
        var before = balanceOf(f, today);
        if (cashCounted != null) {
            if (cashCounted.signum() < 0 || cashCounted.stripTrailingZeros().scale() > 2) {
                throw new Errors.RuleViolation("INVALID_AMOUNT", "The cash counted is an amount in centavos");
            }
            var variance = cashCounted.subtract(before.balance());
            if (variance.abs().compareTo(limits.liquidation(today).tolerance()) > 0 && (countNote == null || countNote.isBlank())) {
                throw new Errors.RuleViolation("COUNT_VARIANCE", "The cash counted differs from the " + before.balance().toPlainString()
                        + " per books by " + variance.toPlainString() + "; explain the " + (variance.signum() < 0 ? "shortage" : "overage"));
            }
        }
        var byAccount = new LinkedHashMap<String, BigDecimal>();
        var billings = new ArrayList<DisbursementApi.NewBilling>();
        for (var v : open) {
            for (var e : expenses.findByVoucherIdOrderByLineNoAsc(v.getId())) {
                byAccount.merge(e.getAccountCode(), e.getAmount(), BigDecimal::add);
            }
            billings.add(new DisbursementApi.NewBilling(v.getPcvNo(), v.getPcvDate(), v.getExpenseTotal(), v.getPurpose()));
        }
        var charges = byAccount.entrySet().stream().map(e -> new DisbursementApi.NewCharge(e.getKey(), "Petty cash " + f.getCode(),
                e.getValue())).toList();
        var unit = org.unit(f.getOrgUnitId()).orElseThrow();
        // TOR 1.11, 1.12: the user-defined rules for replenishments
        var replenished = new ArrayList<java.util.Map<String, Object>>();
        open.forEach(v -> replenished.add(ph.gov.pcso.fas.systemconfiguration.DataValidation.values("pcvNo", v.getPcvNo(), "payee", v.getPayee(),
                "purpose", v.getPurpose(), "accountCode", v.getAccountCode(), "amount", v.getExpenseTotal())));
        validation.enforce(CashValidationTargets.REPLENISHMENT, clock.today(), new ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject(
                ph.gov.pcso.fas.systemconfiguration.DataValidation.values("pettyCashFund", f.getCode(), "fund", f.getFundCode(), "officeCode", unit.code(),
                        "requestDate", clock.today(), "voucherCount", open.size(), "totalAmount", byAccount.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add)),
                replenished), "petty cash replenishment");
        var payee = suppliers.findById(f.getPayeeSupplierId()).orElseThrow();
        var dv = disbursements.submitNew(f.getFundCode(), unit.publicId(), payee.publicId(), clock.today(),
                "Replenishment of petty cash fund " + f.getCode() + " (" + open.size() + " vouchers)", billings, charges, budgetAcknowledgement);
        open.forEach(v -> v.replenishing(dv));
        var amount = open.stream().map(PettyCashVoucher::getExpenseTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        replenishments.save(new PettyCashReplenishment(f.getId(), dv, today, f.getImprestAmount(), before.balance(), amount, before.advancesOut(),
                open.size(), cashCounted, countNote == null || countNote.isBlank() ? null : countNote.trim(), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("cashmanagement", "pettycash", "PCF_REPLENISHMENT_REQUESTED").object("PettyCashFund", f.getCode())
                .transactionRef(dv.toString()).after(Map.of("balanceBefore", before.balance().toPlainString(), "amount", amount.toPlainString(),
                        "balanceAfter", before.balance().add(amount).toPlainString()))
                .build());
        return dv;
    }

    /** The check replenishing the fund is released: its vouchers are replenished today, and the balance upon it is kept (TOR 17.2). */
    @EventListener
    @Transactional
    void on(DisbursementApi.VoucherPaid e) {
        var list = vouchers.findByReplenishmentDv(e.dvId());
        if (list.isEmpty()) {
            return;
        }
        var today = clock.today();
        list.forEach(v -> v.replenished(today));
        vouchers.flush();
        replenishments.findByDvId(e.dvId()).ifPresent(r -> {
            var f = funds.findById(r.getFundId()).orElseThrow();
            r.released(today, balances.on(f, today).balance());
        });
    }

    @EventListener
    @Transactional
    void on(DisbursementApi.VoucherWithdrawn e) {
        vouchers.findByReplenishmentDv(e.dvId()).forEach(PettyCashVoucher::replenishmentWithdrawn);
        replenishments.findByDvId(e.dvId()).ifPresent(PettyCashReplenishment::withdrawn);
    }

    private PettyCashFund custodianFund(UUID fundId) {
        var f = funds.lockByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        access.requireRecord(ISSUE, f.getOrgUnitId(), f.getFundCode(), "Petty cash fund");
        if (!f.active()) {
            throw new Errors.RuleViolation("FUND_CLOSED", "Petty cash fund " + f.getCode() + " is closed");
        }
        if (f.getCustodianId() != currentUser.requireId()) {
            throw new Errors.Forbidden("custodian of petty cash fund " + f.getCode());
        }
        return f;
    }

    private FundView view(PettyCashFund f) {
        // what is out of the fund now, whatever the vouchers' dates
        var b = balances.on(f, LocalDate.of(2200, 12, 31));
        var today = balanceOf(f, clock.today());
        var actor = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        return new FundView(f.getPublicId(), f.getCode(), f.getName(), f.getFundCode(), org.unit(f.getOrgUnitId()).map(OrgDirectory.UnitRef::code)
                .orElse(null), users.find(f.getCustodianId()).map(UserDirectory.UserRef::displayName).orElse(null),
                actor != null && actor == f.getCustodianId(), f.getGlAccountCode(), f.getImprestAmount(), b.unreplenished(),
                f.getImprestAmount().subtract(b.unreplenished()), f.getStatus(), b.advancesOut(), today.overdueAdvances(), today.replenishmentDue());
    }

    /** The voucher with when it was issued and, once replenished, the replenishment voucher's posted journal (TOR 1.8). */
    VoucherView view(PettyCashVoucher v) {
        var dv = v.getReplenishmentDv() == null ? Optional.<DisbursementApi.Payable>empty() : disbursements.find(v.getReplenishmentDv());
        var journal = dv.map(DisbursementApi.Payable::journalId).orElse(null);
        var posted = journal == null ? null : posting.posted(List.of(journal)).get(journal);
        return new VoucherView(v.getPublicId(), v.getPcvNo(), v.getPcvDate(), v.getPayee(), v.getPurpose(), v.getAccountCode(), v.getAmount(),
                v.getStatus().name(), v.getReplenishmentDv(), v.getCancelReason(), v.getIssuedAt(), dv.map(DisbursementApi.Payable::dvNo).orElse(null),
                posted == null ? null : posted.journalNo(), posted == null ? null : posted.postedAt(), v.getKind().name(), v.getLiquidatedOn(),
                PettyCashBalances.money(v.getExpenseTotal()), PettyCashBalances.money(v.getRefundAmount()),
                PettyCashBalances.money(v.getAdditionalAmount()), v.getReplenishedOn(), v.getCancelledOn());
    }
}
