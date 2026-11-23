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

    PettyCashService(PettyCashFundRepository funds, PettyCashVoucherRepository vouchers, DisbursementApi disbursements,
            SupplierDirectory suppliers, UserDirectory users, ChartApi chart, OrgDirectory org, NumberingApi numbering,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, PettyCashRules limits) {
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

    record FundView(UUID id, String code, String name, String fundCode, String orgUnitCode, String custodian, boolean mine,
            String glAccountCode, BigDecimal imprestAmount, BigDecimal unreplenished, BigDecimal balance, String status) {
    }

    record VoucherView(UUID id, String pcvNo, LocalDate pcvDate, String payee, String purpose, String accountCode, BigDecimal amount,
            String status, UUID replenishmentDv, String cancelReason) {
    }

    record Balance(String fundCode, LocalDate asOf, BigDecimal imprest, BigDecimal unreplenished, BigDecimal balance) {
    }

    // --- funds ---

    @Transactional
    public FundView createFund(FundInput in) {
        access.require(MANAGE);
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
        return view(f);
    }

    record Custodian(UUID userId, String displayName) {
    }

    /** People who may be custodians: active users holding the petty cash voucher permission. */
    @Transactional(readOnly = true)
    public List<Custodian> custodians() {
        access.require(MANAGE);
        return users.holders(ISSUE, AccessGuard.Scope.ANY).stream().map(u -> new Custodian(u.publicId(), u.displayName())).toList();
    }

    @Transactional(readOnly = true)
    public List<FundView> funds() {
        access.require(CollectionService.REPORT);
        return funds.findAllByOrderByCodeAsc().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public Balance balance(UUID fundId, LocalDate asOf) {
        access.require(CollectionService.REPORT);
        var f = funds.findByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        var date = asOf == null ? clock.today() : asOf;
        var open = vouchers.total(f.getId(), date, List.of(PettyCashVoucher.Status.ISSUED, PettyCashVoucher.Status.REPLENISHMENT_PENDING));
        return new Balance(f.getCode(), date, f.getImprestAmount(), open, f.getImprestAmount().subtract(open));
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
        access.require(MANAGE);
        var d = asOf == null ? clock.today() : asOf;
        var rows = new java.util.ArrayList<Unreplenished>();
        for (var f : funds.findAll()) {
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
    private void checkLimits(long fundId, LocalDate date, String payee, String account, BigDecimal amount) {
        var r = limits.on(date).orElse(null);
        if (r == null) {
            return;
        }
        if (r.excludedAccounts() != null && r.excludedAccounts().contains(account)) {
            throw new Errors.RuleViolation("PETTY_CASH_EXCLUDED", "Petty cash may not be charged to " + account + "; pay it through a disbursement voucher");
        }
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
        access.require(ISSUE);
        var f = custodianFund(fundId);
        var d = date == null ? clock.today() : date;
        if (payee == null || payee.isBlank() || purpose == null || purpose.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Payee and purpose are required");
        }
        var account = Optional.ofNullable(accountCode).flatMap(c -> chart.account(c, d))
                .filter(a -> a.postable() && a.active() && !a.controlAccount())
                .orElseThrow(() -> new Errors.RuleViolation("INVALID_ACCOUNT", "Charge to an active detail account"));
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "A positive amount in centavos is required");
        }
        checkLimits(f.getId(), d, payee.trim(), account.code(), amount);
        var available = balance(fundId, d).balance();
        if (available.compareTo(amount) < 0) {
            throw new Errors.RuleViolation("PETTY_CASH_SHORT", "The fund has " + available.toPlainString() + " left; replenish it first");
        }
        var unit = org.unit(f.getOrgUnitId()).orElseThrow();
        var id = UUID.randomUUID();
        var number = numbering.allocate(SERIES, Map.of("FUND", f.getFundCode(), "ORG_UNIT", unit.code()), d, "PETTY_CASH_VOUCHER", id.toString());
        var v = vouchers.save(new PettyCashVoucher(number.number(), number.id(), f.getId(), d, payee.trim(), purpose.trim(), account.code(),
                amount, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("cashmanagement", "pettycash", "PCV_ISSUED").object("PettyCashVoucher", v.getPcvNo())
                .after(Map.of("amount", amount.toPlainString(), "fund", f.getCode())).build());
        return view(v);
    }

    @Transactional
    public VoucherView cancel(UUID pcvId, String reason) {
        access.require(ISSUE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var v = vouchers.findByPublicId(pcvId).orElseThrow(() -> new Errors.NotFound("Petty cash voucher"));
        custodianFund(funds.findById(v.getFundId()).orElseThrow().getPublicId());
        v.cancel(reason.trim());
        numbering.voidNumber(v.getNumberAllocationId(), reason);
        audit.record(AuditEntry.of("cashmanagement", "pettycash", "PCV_CANCELLED").object("PettyCashVoucher", v.getPcvNo()).reason(reason).build());
        return view(v);
    }

    @Transactional(readOnly = true)
    public List<VoucherView> vouchers(UUID fundId) {
        access.require(CollectionService.REPORT);
        var f = funds.findByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        return vouchers.findByFundIdOrderByPcvDateAscIdAsc(f.getId()).stream().map(PettyCashService::view).toList();
    }

    /** Submits one voucher replenishing every issued petty cash voucher of the fund. Returns the disbursement voucher ID. */
    @Transactional
    public UUID replenish(UUID fundId, String budgetAcknowledgement) {
        access.require(ISSUE);
        var f = custodianFund(fundId);
        var open = vouchers.findByFundIdAndStatusOrderByPcvDateAscIdAsc(f.getId(), PettyCashVoucher.Status.ISSUED);
        if (open.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_REPLENISH", "No petty cash vouchers are waiting for replenishment");
        }
        var byAccount = new LinkedHashMap<String, BigDecimal>();
        var billings = new ArrayList<DisbursementApi.NewBilling>();
        for (var v : open) {
            byAccount.merge(v.getAccountCode(), v.getAmount(), BigDecimal::add);
            billings.add(new DisbursementApi.NewBilling(v.getPcvNo(), v.getPcvDate(), v.getAmount(), v.getPurpose()));
        }
        var charges = byAccount.entrySet().stream().map(e -> new DisbursementApi.NewCharge(e.getKey(), "Petty cash " + f.getCode(),
                e.getValue())).toList();
        var unit = org.unit(f.getOrgUnitId()).orElseThrow();
        var payee = suppliers.findById(f.getPayeeSupplierId()).orElseThrow();
        var dv = disbursements.submitNew(f.getFundCode(), unit.publicId(), payee.publicId(), clock.today(),
                "Replenishment of petty cash fund " + f.getCode() + " (" + open.size() + " vouchers)", billings, charges, budgetAcknowledgement);
        open.forEach(v -> v.replenishing(dv));
        audit.record(AuditEntry.of("cashmanagement", "pettycash", "PCF_REPLENISHMENT_REQUESTED").object("PettyCashFund", f.getCode())
                .transactionRef(dv.toString()).build());
        return dv;
    }

    @EventListener
    @Transactional
    void on(DisbursementApi.VoucherPaid e) {
        vouchers.findByReplenishmentDv(e.dvId()).forEach(PettyCashVoucher::replenished);
    }

    @EventListener
    @Transactional
    void on(DisbursementApi.VoucherWithdrawn e) {
        vouchers.findByReplenishmentDv(e.dvId()).forEach(PettyCashVoucher::replenishmentWithdrawn);
    }

    private PettyCashFund custodianFund(UUID fundId) {
        var f = funds.lockByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        if (!f.active()) {
            throw new Errors.RuleViolation("FUND_CLOSED", "Petty cash fund " + f.getCode() + " is closed");
        }
        if (f.getCustodianId() != currentUser.requireId()) {
            throw new Errors.Forbidden("custodian of petty cash fund " + f.getCode());
        }
        return f;
    }

    private FundView view(PettyCashFund f) {
        var open = vouchers.total(f.getId(), LocalDate.of(2200, 12, 31), List.of(PettyCashVoucher.Status.ISSUED,
                PettyCashVoucher.Status.REPLENISHMENT_PENDING));
        var actor = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        return new FundView(f.getPublicId(), f.getCode(), f.getName(), f.getFundCode(), org.unit(f.getOrgUnitId()).map(OrgDirectory.UnitRef::code)
                .orElse(null), users.find(f.getCustodianId()).map(UserDirectory.UserRef::displayName).orElse(null),
                actor != null && actor == f.getCustodianId(), f.getGlAccountCode(), f.getImprestAmount(), open,
                f.getImprestAmount().subtract(open), f.getStatus());
    }

    private static VoucherView view(PettyCashVoucher v) {
        return new VoucherView(v.getPublicId(), v.getPcvNo(), v.getPcvDate(), v.getPayee(), v.getPurpose(), v.getAccountCode(), v.getAmount(),
                v.getStatus().name(), v.getReplenishmentDv(), v.getCancelReason());
    }
}
