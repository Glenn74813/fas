package ph.gov.pcso.fas.accountspayable.internal;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Disbursement vouchers (TOR 11, 13, 14). A voucher names the payee (an active supplier), the billings it pays
 * (several per voucher, TOR 13.10) and the accounts it is charged to. On submission it gets its number from the
 * per-fund series (TOR 11.2, 13.7), the withholding taxes are computed from the approved table and the supplier's
 * tax category (TOR 11.3), and the budget is checked (TOR 13.9). On approval the budget moves to actual and the
 * voucher posts: Dr each charge / Cr each tax withheld / Cr the AP control account for the supplier (TOR 14.1).
 * An approved, unpaid voucher is cancelled only with approval, which reverses its entries (TOR 13.11).
 */
@Service
class VoucherService implements DisbursementApi {

    static final String READ = "ap:dv:read";
    static final String CREATE = "ap:dv:create";
    static final String WORKFLOW = "AP_DV";
    static final String CANCEL_WORKFLOW = "AP_DV_CANCEL";
    static final String MODULE = "accountspayable";
    static final String SERIES = "DISBURSEMENT_VOUCHER";
    static final String TAX_KEY = "ap.withholding-taxes";
    static final String BUDGET_EXEMPT_KEY = "ap.budget-exempt-accounts";
    /** Control mode shown for a line whose account is not budget-controlled. */
    static final String EXEMPT = "EXEMPT";
    /** Control mode shown for a line of a matched invoice, charged to the budget when the goods were accepted. */
    static final String CHARGED_AT_RECEIPT = "CHARGED_AT_RECEIPT";
    /** Posting-rule keys (G §4): AP_VOUCHER/PAYABLE (when the supplier has no reconciliation account) and AP_VOUCHER/WITHHOLDING per tax code. */
    static final String EVENT = "AP_VOUCHER";

    private final DisbursementVoucherRepository vouchers;
    private final SupplierInvoiceRepository invoices;
    private final SupplierDirectory suppliers;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final BudgetApi budget;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final ConfigLookup config;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final DataValidation validation;
    private final ClaimTypes claimTypes;
    private final ph.gov.pcso.fas.documents.SupportingDocumentsApi supporting;

    private final ph.gov.pcso.fas.organization.ReportingDimensions dimensions;
    private final ph.gov.pcso.fas.accounting.ForeignExchangeApi fx;
    private final TaxExemptionService exemptions;

    VoucherService(ph.gov.pcso.fas.accounting.ForeignExchangeApi fx, DisbursementVoucherRepository vouchers, SupplierInvoiceRepository invoices, SupplierDirectory suppliers, ChartApi chart, OrgDirectory org,
            BudgetApi budget, PostingApi posting, AccountDetermination rules, NumberingApi numbering, ConfigLookup config,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, org.springframework.context.ApplicationEventPublisher events, DataValidation validation, ClaimTypes claimTypes,
            ph.gov.pcso.fas.documents.SupportingDocumentsApi supporting, ph.gov.pcso.fas.organization.ReportingDimensions dimensions,
            TaxExemptionService exemptions) {
        this.exemptions = exemptions;
        this.fx = fx;
        this.dimensions = dimensions;
        this.claimTypes = claimTypes;
        this.supporting = supporting;
        this.events = events;
        this.validation = validation;
        this.vouchers = vouchers;
        this.invoices = invoices;
        this.suppliers = suppliers;
        this.chart = chart;
        this.org = org;
        this.budget = budget;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.config = config;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
    }

    record BillingInput(String invoiceNo, LocalDate invoiceDate, BigDecimal amount, String description) {
    }

    record LineInput(String accountCode, String description, BigDecimal amount) {
    }

    /**
     * @param currency     a foreign currency (TOR 1.14), or null/PHP for pesos; the billing and line amounts are then in
     *                     that currency and translated at the approved rate of the voucher date
     * @param fxRate       a rate other than the approved one (e.g. the bank's actual rate), with {@code fxRateReason}
     */
    record VoucherInput(String fundCode, UUID orgUnitId, UUID supplierId, LocalDate dvDate, String particulars,
            List<BillingInput> billings, List<LineInput> lines, String currency, BigDecimal fxRate, String fxRateReason) {

        VoucherInput(String fundCode, UUID orgUnitId, UUID supplierId, LocalDate dvDate, String particulars, List<BillingInput> billings,
                List<LineInput> lines) {
            this(fundCode, orgUnitId, supplierId, dvDate, particulars, billings, lines, null, null, null);
        }
    }

    /** A foreign-currency voucher's amounts in its currency and the rate used (TOR 1.14); null for a peso voucher. */
    record ForeignView(String currency, BigDecimal rate, LocalDate rateDate, String rateReason, BigDecimal gross, BigDecimal net,
            List<BigDecimal> billingAmounts, List<BigDecimal> lineAmounts) {
    }

    record TaxView(String taxCode, String description, BigDecimal baseAmount, BigDecimal rate, BigDecimal amount) {
    }

    record LineView(int lineNo, String accountCode, String description, BigDecimal amount, UUID budgetLineId, boolean preCharged) {
    }

    record VoucherView(UUID id, String dvNo, String fundCode, String orgUnitCode, UUID orgUnitId, UUID supplierId,
            String supplierCode, String payeeName, LocalDate dvDate, String particulars, BigDecimal grossAmount,
            BigDecimal taxAmount, BigDecimal netAmount, String status, boolean preparedByMe, Instant preparedAt,
            Instant paidAt, UUID journalId, String decisionReason, String budgetAcknowledgement,
            List<BillingInput> billings, List<LineView> lines, List<TaxView> taxes, UUID invoiceId, BigDecimal penaltyAmount,
            Instant approvedAt, String claimType, String journalNo, Instant postedAt, ForeignView foreign) {
    }

    /** The supporting documents the voucher's kind of claim needs, and which are still missing (PD 1445 s.4(6)). */
    /** @param builtIn the checklist is the built-in COA Circular 2012-001 list (PCSO has not approved its own): the kind is then optional */
    record DocumentCheck(boolean checklistInForce, String claimType, String claimName, List<String> required, List<String> missing, boolean builtIn) {
    }

    /** What submission would compute, shown to the preparer first (taxes, net, budget per line). */
    record Preview(List<TaxView> taxes, BigDecimal taxAmount, BigDecimal netAmount, List<BudgetCheck> budget) {
    }

    record BudgetCheck(int lineNo, String accountCode, BigDecimal amount, BigDecimal available, String controlMode,
            boolean exceeds, String problem) {
    }

    record AgingRow(String supplierCode, String payeeName, String dvNo, LocalDate dvDate, long days, String bucket,
            BigDecimal netAmount, String fundCode) {
    }

    record LedgerRow(String dvNo, LocalDate dvDate, String particulars, String status, BigDecimal grossAmount,
            BigDecimal taxAmount, BigDecimal netAmount, Instant paidAt, List<BillingInput> billings, String fundCode) {
    }

    // --- drafts ---

    @Transactional
    public VoucherView create(VoucherInput in) {
        access.requireAny(CREATE);
        var dv = new DisbursementVoucher(currentUser.requireId(), clock.now());
        apply(dv, in);
        access.require(CREATE, AccessGuard.Scope.of(dv.getOrgUnitId(), dv.getFundCode()));
        vouchers.save(dv);
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_DRAFTED").object("DisbursementVoucher", dv.getPublicId())
                .after(Map.of("gross", dv.getGrossAmount().toPlainString(), "payee", dv.getPayeeName())).build());
        return view(dv);
    }

    @Transactional
    public VoucherView update(UUID id, VoucherInput in) {
        var dv = ownDraft(id);
        if (dv.getInvoiceId() != null) {
            throw new Errors.Conflict("DV_FROM_INVOICE", "This voucher pays a matched supplier invoice; cancel it and prepare it again from the invoice");
        }
        dv.clearChildren();
        vouchers.saveAndFlush(dv);
        apply(dv, in);
        access.require(CREATE, AccessGuard.Scope.of(dv.getOrgUnitId(), dv.getFundCode())); // the office it is moved to too
        return view(vouchers.save(dv));
    }

    @Transactional
    public VoucherView cancelDraft(UUID id, String reason) {
        var dv = ownDraft(id);
        dv.cancelDraft(requireReason(reason));
        if (dv.getNumberAllocationId() != null) {
            numbering.voidNumber(dv.getNumberAllocationId(), reason); // a returned voucher keeps its number until here
        }
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_CANCELLED").object("DisbursementVoucher", dv.getPublicId()).reason(reason).build());
        // the invoice or Request for Payment it came from can be vouchered again
        events.publishEvent(new VoucherWithdrawn(dv.getPublicId(), dv.getDvNo()));
        return view(dv);
    }

    // --- supporting documents (PD 1445 s.4(6); setting ap.claim-types) ---

    /** Sets the kind of claim, before approval, by anyone who prepares vouchers. */
    @Transactional
    public VoucherView setClaimType(UUID id, String code) {
        access.requireAny(CREATE);
        var dv = vouchers.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(CREATE, dv.getOrgUnitId(), dv.getFundCode(), "Voucher");
        var c = blank(code) == null ? null : claimTypes.find(code.trim(), dv.getDvDate()).orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_CLAIM_TYPE",
                "Choose one of the approved kinds of claim"));
        dv.claimType(c == null ? null : c.code());
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_CLAIM_TYPE").object("DisbursementVoucher", dv.getDvNo() == null ? dv.getPublicId().toString() : dv.getDvNo())
                .after(Map.of("claimType", c == null ? "" : c.code())).build());
        return view(dv);
    }

    record PaymentInfo(String method, String ref) {
    }

    /** How the voucher is paid (CHECK or CASH) and the payment's reference (bank account code and check number), for printing. */
    @Transactional(readOnly = true)
    public PaymentInfo paymentOf(UUID id) {
        var dv = vouchers.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
        return new PaymentInfo(dv.getPaymentMethod(), dv.getPaymentRef());
    }

    @Transactional(readOnly = true)
    public DocumentCheck documentCheck(UUID id) {
        return documentCheck(readable(id));
    }

    private RequestDocuments requestDocuments;

    @org.springframework.beans.factory.annotation.Autowired
    void setRequestDocuments(RequestDocuments requestDocuments) {
        this.requestDocuments = requestDocuments;
    }

    private TransactionTemplate apart;

    @org.springframework.beans.factory.annotation.Autowired
    void setTransactionManager(PlatformTransactionManager tm) {
        var t = new TransactionTemplate(tm);
        t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        t.setReadOnly(true);
        this.apart = t;
    }

    /**
     * The budget's availability read in a transaction of its own (TOR 13.9): a line with no budget line or allotment makes
     * the budget service throw, and thrown inside this voucher's transaction that would mark it rollback-only, so the
     * read-only preview failed instead of reporting the problem on the line.
     */
    private BudgetApi.Availability availabilityApart(String fund, UUID unit, String account, LocalDate date) {
        return apart.execute(s -> budget.availability(fund, unit, account, date));
    }

    private DocumentCheck documentCheck(DisbursementVoucher dv) {
        // TOR 13.1 (increment 89): PCSO's approved list, else the built-in COA Circular 2012-001 list
        var builtIn = !claimTypes.approvedOn(dv.getDvDate());
        var list = claimTypes.effective(dv.getDvDate());
        var type = dv.getClaimType() == null ? null : list.stream().filter(c -> c.code().equals(dv.getClaimType())).findFirst().orElse(null);
        if (type == null) {
            return new DocumentCheck(true, dv.getClaimType(), null, List.of(), List.of(), builtIn);
        }
        // the voucher's own documents and those filed with the Request for Payment it was prepared from
        var attached = new java.util.TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        attached.addAll(supporting.kinds(VoucherSupportingDocuments.OWNER, dv.getPublicId().toString()));
        if (requestDocuments != null) {
            attached.addAll(requestDocuments.kindsForVoucher(dv.getId()));
        }
        return new DocumentCheck(true, type.code(), type.name(), type.documents(), type.documents().stream().filter(d -> !attached.contains(d.trim())).toList(),
                builtIn);
    }

    /** Once PCSO lists the kinds of claim, a voucher names its kind and carries each document it needs before it goes on. */
    private void requireDocuments(DisbursementVoucher dv) {
        var check = documentCheck(dv);
        if (!check.checklistInForce()) {
            return;
        }
        if (check.claimName() == null) {
            if (check.builtIn()) {
                return; // under the built-in list the kind of claim is optional
            }
            throw new Errors.RuleViolation("CLAIM_TYPE_REQUIRED", "Choose the kind of claim of voucher " + (dv.getDvNo() == null ? "" : dv.getDvNo() + " ")
                    + "so its supporting documents can be checked");
        }
        if (!check.missing().isEmpty()) {
            throw new Errors.RuleViolation("SUPPORTING_DOCUMENTS_MISSING", "Attach the supporting documents of the " + check.claimName().toLowerCase()
                    + (dv.getDvNo() == null ? "" : " (" + dv.getDvNo() + ")") + ": " + String.join(", ", check.missing()));
        }
    }

    private DisbursementVoucher ownDraft(UUID id) {
        access.requireAny(CREATE);
        var dv = vouchers.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(CREATE, dv.getOrgUnitId(), dv.getFundCode(), "Voucher");
        if (dv.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this voucher");
        }
        if (dv.getStatus() != DisbursementVoucher.Status.DRAFT) {
            throw new Errors.Conflict("DV_STATUS", "Only a draft can be changed; this voucher is " + dv.getStatus());
        }
        return dv;
    }

    private void apply(DisbursementVoucher dv, VoucherInput in) {
        var p = new ArrayList<DomainException.Violation>();
        var date = in.dvDate() == null ? clock.today() : in.dvDate();
        var fund = in.fundCode() == null ? null : in.fundCode().trim().toUpperCase();
        if (fund == null || !org.fundIsActive(fund)) {
            p.add(v("fundCode", "UNKNOWN_FUND", "Choose an active fund"));
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), date);
        if (unit.isEmpty()) {
            p.add(v("orgUnitId", "UNKNOWN_ORG_UNIT", "Choose the office charged"));
        }
        var supplier = in.supplierId() == null ? Optional.<SupplierDirectory.SupplierRef>empty() : suppliers.find(in.supplierId());
        if (supplier.isEmpty()) {
            p.add(v("supplierId", "UNKNOWN_SUPPLIER", "Choose the payee from the supplier master"));
        } else if (!supplier.get().canTransact()) { // TOR 12.5: on hold may still be vouchered; its payment is held
            p.add(v("supplierId", "SUPPLIER_NOT_ACTIVE", "Supplier " + supplier.get().code() + " is " + supplier.get().status()));
        } else if (supplier.get().maxVouchers() != null && suppliers.liveVouchers(supplier.get().id(), dv.getId()) >= supplier.get().maxVouchers()) {
            p.add(v("supplierId", "ONE_TIME_PAYEE_USED", "Payee " + supplier.get().code() + " is a one-time payee and already has "
                    + supplier.get().maxVouchers() + " voucher(s); add it as a regular supplier (TOR 12.4)"));
        }
        if (in.particulars() == null || in.particulars().isBlank() || in.particulars().length() > 2000) {
            p.add(v("particulars", "REQUIRED", "Particulars of up to 2,000 characters are required"));
        }
        var billings = new ArrayList<DvBilling>();
        var billed = BigDecimal.ZERO;
        var bs = in.billings() == null ? List.<BillingInput>of() : in.billings();
        if (bs.isEmpty()) {
            p.add(v("billings", "REQUIRED", "Add the supplier's billing(s): invoice number, date and amount"));
        }
        for (int i = 0; i < bs.size(); i++) {
            var b = bs.get(i);
            if (b.invoiceNo() == null || b.invoiceNo().isBlank() || b.invoiceDate() == null || !centavos(b.amount())) {
                p.add(v("billings[" + i + "]", "INVALID_BILLING", "Billing " + (i + 1) + ": invoice number, date and a positive amount"));
                continue;
            }
            billed = billed.add(b.amount());
            billings.add(new DvBilling(b.invoiceNo().trim(), b.invoiceDate(), b.amount(), blank(b.description())));
        }
        var lines = new ArrayList<DvLine>();
        var charged = BigDecimal.ZERO;
        var ls = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (ls.isEmpty()) {
            p.add(v("lines", "REQUIRED", "Add what the payment is charged to"));
        }
        for (int i = 0; i < ls.size(); i++) {
            var l = ls.get(i);
            var account = l.accountCode() == null ? Optional.<ChartApi.AccountRef>empty() : chart.account(l.accountCode(), date);
            if (account.isEmpty() || !account.get().postable() || !account.get().active() || account.get().controlAccount()) {
                p.add(v("lines[" + i + "].accountCode", "INVALID_ACCOUNT", "Line " + (i + 1) + ": an active detail account that is not a "
                        + "control account"));
                continue;
            }
            if (!centavos(l.amount())) {
                p.add(v("lines[" + i + "].amount", "INVALID_AMOUNT", "Line " + (i + 1) + ": a positive amount in centavos"));
                continue;
            }
            charged = charged.add(l.amount());
            lines.add(new DvLine(i + 1, account.get().code(), blank(l.description()), l.amount()));
        }
        if (p.isEmpty() && billed.compareTo(charged) != 0) {
            p.add(v("lines", "BILLINGS_MISMATCH", "Billings total " + billed.toPlainString() + " but charges total " + charged.toPlainString()));
        }
        String currency = null;
        ph.gov.pcso.fas.accounting.ForeignExchangeApi.Translation t = null;
        try {
            currency = fx.foreignCurrency(in.currency());
            if (currency != null && p.isEmpty()) {
                var minor = fx.minorUnits(currency);
                if (billings.stream().anyMatch(b -> b.getAmount().stripTrailingZeros().scale() > minor)
                        || lines.stream().anyMatch(l -> l.getAmount().stripTrailingZeros().scale() > minor)) {
                    p.add(v("lines", "INVALID_FOREIGN_AMOUNT", currency + " amounts have at most " + minor + " decimal places"));
                } else {
                    t = fx.translate(currency, charged, date, in.fxRate(), in.fxRateReason());
                }
            }
        } catch (Errors.RuleViolation e) {
            p.add(v(e.code().equals("RATE_OVERRIDE_REASON") || e.code().equals("INVALID_RATE") ? "fxRate" : "currency", e.code(), e.getMessage()));
        }
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_VOUCHER", "The voucher has errors", p);
        }
        if (t != null) {
            // amounts were entered in the currency: keep them and book each in pesos, the last absorbing the rounding so the
            // peso billings and charges both total the translated gross
            billings = translated(billings, t, DvBilling::getAmount, (b, php) -> new DvBilling(b.getInvoiceNo(), b.getInvoiceDate(), php,
                    b.getDescription()).foreign(b.getAmount()));
            lines = translated(lines, t, DvLine::getAmount, (l, php) -> new DvLine(l.getLineNo(), l.getAccountCode(), l.getDescription(), php)
                    .foreign(l.getAmount()));
        }
        dv.edit(fund, unit.get().id(), supplier.get().id(), supplier.get().name(), date, in.particulars().trim(), billings, lines);
        dv.foreign(currency, t == null ? null : t.rate(), t == null ? null : t.rateDate(), t == null ? null : t.overrideReason(),
                t == null ? null : t.foreignAmount());
    }

    private static <T> ArrayList<T> translated(List<T> items, ph.gov.pcso.fas.accounting.ForeignExchangeApi.Translation t,
            java.util.function.Function<T, BigDecimal> amount, java.util.function.BiFunction<T, BigDecimal, T> make) {
        var out = new ArrayList<T>();
        var left = t.php();
        for (int i = 0; i < items.size(); i++) {
            var it = items.get(i);
            var php = i == items.size() - 1 ? left : amount.apply(it).multiply(t.rate()).setScale(2, java.math.RoundingMode.HALF_UP);
            left = left.subtract(php);
            out.add(make.apply(it, php));
        }
        return out;
    }

    // --- submission ---

    @Transactional(readOnly = true)
    public Preview preview(UUID id) {
        var dv = readable(id);
        var taxes = taxes(dv);
        var taxAmount = taxes.stream().map(DvTax::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Preview(taxes.stream().map(VoucherService::view).toList(), taxAmount, dv.getGrossAmount().subtract(taxAmount),
                budgetChecks(dv));
    }

    private List<BudgetCheck> budgetChecks(DisbursementVoucher dv) {
        var unit = org.unit(dv.getOrgUnitId()).orElseThrow();
        var out = new ArrayList<BudgetCheck>();
        var exempt = budgetExempt(dv.getDvDate());
        for (var l : dv.getLines()) {
            if (l.isPreCharged()) {
                out.add(new BudgetCheck(l.getLineNo(), l.getAccountCode(), l.getAmount(), null, CHARGED_AT_RECEIPT, false, null));
                continue;
            }
            if (exempt.contains(l.getAccountCode())) {
                out.add(new BudgetCheck(l.getLineNo(), l.getAccountCode(), l.getAmount(), null, EXEMPT, false, null));
                continue;
            }
            try {
                var a = availabilityApart(dv.getFundCode(), unit.publicId(), l.getAccountCode(), dv.getDvDate());
                out.add(new BudgetCheck(l.getLineNo(), l.getAccountCode(), l.getAmount(), a.available(), a.controlMode(),
                        a.available().compareTo(l.getAmount()) < 0, null));
            } catch (DomainException e) {
                out.add(new BudgetCheck(l.getLineNo(), l.getAccountCode(), l.getAmount(), null, null, true, e.getMessage()));
            }
        }
        return out;
    }

    /** Accounts PCSO has approved as not budget-controlled on vouchers on {@code date} (e.g. advances to employees). */
    private java.util.Set<String> budgetExempt(LocalDate date) {
        return config.effective(BUDGET_EXEMPT_KEY, date).map(v -> {
            try {
                return java.util.Set.copyOf(json.readValue(v.value(), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                }));
            } catch (Exception e) {
                throw new Errors.RuleViolation("BUDGET_EXEMPT_INVALID", "The approved " + BUDGET_EXEMPT_KEY + " setting is not a list of account codes");
            }
        }).orElse(java.util.Set.of());
    }

    private List<DvTax> taxes(DisbursementVoucher dv) {
        var supplier = suppliers.find(supplierPublicId(dv)).orElseThrow();
        if (supplier.taxCategory() == null) {
            return List.of();
        }
        // the approved table, or until PCSO approves one the built-in table from the BIR regulations (TaxDefaults, TOR 11.3)
        var entries = TaxDefaults.withholding(config, json, dv.getDvDate()).value();
        // A category the table does not know is a typing mistake, not an exemption (an exempt supplier has no category):
        // withholding nothing without a word would underpay BIR.
        if (entries.stream().noneMatch(e -> e.categories().contains(supplier.taxCategory()))) {
            throw new Errors.RuleViolation("TAX_CATEGORY_UNKNOWN", "Supplier " + supplier.code() + " has tax category "
                    + supplier.taxCategory() + ", which is not in the approved " + TAX_KEY + "; correct the supplier's tax category"
                    + " (or clear it if the supplier is exempt) before submitting");
        }
        // an approved exemption certificate in force on the voucher date removes the taxes it covers
        var exemption = exemptions.inForce(supplier.id(), dv.getDvDate());
        dv.setTaxExemptionId(exemption.map(TaxExemptionService.InForce::id).orElse(null));
        return WithholdingTaxes.compute(entries, supplier.taxCategory(), supplier.vatStatus(), dv.getGrossAmount()).stream()
                .filter(t -> exemption.isEmpty() || !exemption.get().covers(t.code()))
                .map(t -> new DvTax(t.code(), t.name(), t.base(), t.rate(), t.amount())).toList();
    }

    /** @param budgetAcknowledgement the preparer's reason for exceeding a SOFT-controlled budget, if a line does */
    @Transactional
    public VoucherView submit(UUID id, String budgetAcknowledgement) {
        var dv = ownDraft(id);
        requireDocuments(dv);
        submitDraft(dv, budgetAcknowledgement);
        return view(dv);
    }

    /** The voucher as user-defined validation rules see it (TOR 1.12). */
    private DataValidation.Subject subject(DisbursementVoucher dv) {
        var values = new java.util.HashMap<String, Object>();
        values.put("fund", dv.getFundCode());
        values.put("officeCode", org.unit(dv.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null));
        values.put("supplierCode", suppliers.findById(dv.getSupplierId()).map(SupplierDirectory.SupplierRef::code).orElse(null));
        values.put("payee", dv.getPayeeName());
        values.put("dvDate", dv.getDvDate());
        values.put("particulars", dv.getParticulars());
        values.put("grossAmount", dv.getGrossAmount());
        var lines = new ArrayList<java.util.Map<String, Object>>();
        for (var l : dv.getLines()) {
            var line = new java.util.HashMap<String, Object>();
            line.put("accountCode", l.getAccountCode());
            line.put("description", l.getDescription());
            line.put("amount", l.getAmount());
            lines.add(line);
        }
        return new DataValidation.Subject(values, lines);
    }

    private void submitDraft(DisbursementVoucher dv, String budgetAcknowledgement) {
        var userRules = validation.check(VoucherValidationTarget.CODE, dv.getDvDate(), subject(dv));
        if (!userRules.isEmpty()) {
            throw new Errors.RuleViolation("VALIDATION_RULES", "The voucher does not meet the validation rules", userRules);
        }
        var checks = budgetChecks(dv);
        var problems = new ArrayList<DomainException.Violation>();
        for (var c : checks) {
            if (c.problem() != null) {
                problems.add(v("lines[" + (c.lineNo() - 1) + "]", "BUDGET", "Line " + c.lineNo() + ": " + c.problem()));
            } else if (c.exceeds() && "SOFT".equals(c.controlMode()) && blank(budgetAcknowledgement) == null) {
                problems.add(v("lines[" + (c.lineNo() - 1) + "]", "BUDGET_WARNING", "Line " + c.lineNo() + " exceeds the available budget ("
                        + c.available().toPlainString() + "); confirm with a reason to proceed"));
            }
            // HARD excess is checked again at approval, where an approved override for this voucher lets it through.
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("BUDGET_CHECK", "The budget check did not pass", problems);
        }
        var taxes = taxes(dv);
        var unit = org.unit(dv.getOrgUnitId()).orElseThrow();
        String number = dv.getDvNo();
        UUID allocation = dv.getNumberAllocationId();
        if (number == null) {
            // FUNDPREFIX: the fund's prefix (ap.dv-fund-prefixes) for a series PCSO keeps per fund as e.g. {FUNDPREFIX}-{YYYY}-{MM}-{SEQ:4} (TOR 11.2)
            var prefix = TaxDefaults.fundPrefixes(config, json, dv.getDvDate()).getOrDefault(dv.getFundCode(), dv.getFundCode());
            var a = numbering.allocate(SERIES, Map.of("FUND", dv.getFundCode(), "ORG_UNIT", unit.code(), "FUNDPREFIX", prefix), dv.getDvDate(),
                    "DISBURSEMENT_VOUCHER", dv.getPublicId().toString());
            number = a.number();
            allocation = a.id();
        }
        var gross = dv.getGrossAmount();
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, dv.getPublicId().toString(), "DV " + number + " · "
                + dv.getPayeeName(), gross, "PHP", dv.getFundCode(), dv.getOrgUnitId(), Set.of()));
        dv.submitted(number, allocation, taxes, blank(budgetAcknowledgement), instance);
        if (dv.getCurrencyCode() != null) {
            // what is withheld is in pesos (BIR); the supplier is owed the rest, in its currency at the voucher's rate
            var withheldFc = dv.getGrossAmount().subtract(dv.getNetAmount()).divide(dv.getFxRate(), fx.minorUnits(dv.getCurrencyCode()),
                    java.math.RoundingMode.HALF_UP);
            dv.foreignNet(dv.getFcGross().subtract(withheldFc));
        }
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_SUBMITTED").object("DisbursementVoucher", number)
                .after(Map.of("gross", gross.toPlainString(), "tax", dv.getTaxAmount().toPlainString(), "net", dv.getNetAmount().toPlainString()))
                .build());
    }

    // --- workflow outcomes (approver's transaction) ---

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var dv = vouchers.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> approve(dv, e.actorUserId());
            case RETURNED -> dv.returned(e.reason());
            case REJECTED -> {
                dv.rejected(e.reason());
                numbering.voidNumber(dv.getNumberAllocationId(), "Voucher rejected: " + e.reason());
                events.publishEvent(new VoucherWithdrawn(dv.getPublicId(), dv.getDvNo()));
            }
            case CANCELLED -> dv.returned("withdrawn by the preparer");
        }
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_" + e.outcome().name()).object("DisbursementVoucher", dv.getDvNo())
                .reason(e.reason()).build());
    }

    private void approve(DisbursementVoucher dv, Long approver) {
        requireDocuments(dv);
        var unit = org.unit(dv.getOrgUnitId()).orElseThrow();
        var supplier = suppliers.find(supplierPublicId(dv)).orElseThrow();
        if (!supplier.canTransact()) { // TOR 12.5: a voucher of a supplier on hold is approved; its payment is held
            throw new Errors.RuleViolation("SUPPLIER_NOT_ACTIVE", "Supplier " + supplier.code() + " is now " + supplier.status());
        }
        var exempt = budgetExempt(dv.getDvDate());
        for (var l : dv.getLines()) {
            if (l.isPreCharged()) {
                continue; // a matched invoice's line: its budget moved to actual when the goods were accepted
            }
            if (exempt.contains(l.getAccountCode())) {
                continue; // not budget-controlled (approved ap.budget-exempt-accounts); no budget line is charged
            }
            var r = budget.move(new BudgetApi.Movement(MODULE, "DISBURSEMENT_VOUCHER", dv.getDvNo(), "APPROVED",
                    "dv:" + dv.getPublicId() + ":line:" + l.getLineNo(), dv.getDvDate(), dv.getFundCode(), unit.publicId(),
                    l.getAccountCode(), null, BudgetApi.Stage.ACTUAL, l.getAmount(), dv.getBudgetAcknowledgement(), null));
            l.charged(r.after().budgetLineId());
        }
        var payable = supplier.reconciliationAccount() != null ? supplier.reconciliationAccount()
                : rules.account(EVENT, "PAYABLE", dv.getFundCode(), null, dv.getDvDate());
        var text = "DV " + dv.getDvNo() + " · " + dv.getPayeeName();
        var lines = new ArrayList<PostingApi.Line>();
        for (var l : dv.getLines()) {
            // a matched invoice's line clears AP clearing, kept by supplier like its credit (InvoiceMatchService)
            lines.add(new PostingApi.Line(l.getAccountCode(), dv.getFundCode(), unit.publicId(), l.getAmount(), null,
                    l.getDescription() == null ? text : l.getDescription(), l.isPreCharged() ? "SUPPLIER" : null, l.isPreCharged() ? supplier.code() : null));
        }
        for (var t : dv.getTaxes()) {
            if (t.getAmount().signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(EVENT, "WITHHOLDING", dv.getFundCode(), t.getTaxCode(), dv.getDvDate()),
                        dv.getFundCode(), unit.publicId(), null, t.getAmount(), t.getDescription(), null, null));
            }
        }
        if (dv.getPenaltyAmount().signum() > 0) {
            lines.add(new PostingApi.Line(dv.getPenaltyAccount(), dv.getFundCode(), unit.publicId(), null, dv.getPenaltyAmount(),
                    "Late-delivery penalty · " + text, null, null));
        }
        // a foreign-currency payable keeps its foreign amount and rate, so revaluation and settlement find it (PAS 21.23, 21.28)
        lines.add(new PostingApi.Line(payable, dv.getFundCode(), unit.publicId(), null, dv.getNetAmount(), text, "SUPPLIER", supplier.code(),
                dv.getCurrencyCode() == null ? null : new PostingApi.Foreign(dv.getCurrencyCode(), BigDecimal.ZERO, dv.getFcNet(), dv.getFxRate())));
        var now = clock.now();
        var posted = posting.post(new PostingApi.PostingRequest(MODULE, "DISBURSEMENT_VOUCHER", dv.getDvNo(), "APPROVED",
                "dv:" + dv.getPublicId(), dv.getDvDate(), clock.today(), false, text + " · " + dv.getParticulars(), lines)
                .approvedBy(dv.getPreparedBy(), dv.getPreparedAt(), approver, now));
        dv.approved(approver, now, posted.journalId(), payable);
    }

    // --- cancellation of an approved, unpaid voucher ---

    @Transactional
    public VoucherView requestCancel(UUID id, String reason) {
        access.requireAny(CREATE);
        var dv = vouchers.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(CREATE, dv.getOrgUnitId(), dv.getFundCode(), "Voucher");
        if (dv.getPaymentMethod() != null) {
            throw new Errors.RuleViolation("DV_PAYMENT_IN_PROGRESS", "Voucher " + dv.getDvNo() + " is being paid by " + dv.getPaymentMethod().toLowerCase()
                    + " (" + dv.getPaymentRef() + "); cancel that payment first");
        }
        var instance = workflow.start(new WorkflowApi.StartRequest(CANCEL_WORKFLOW, dv.getPublicId().toString(), "Cancel DV "
                + dv.getDvNo() + " · " + dv.getPayeeName(), dv.getGrossAmount(), "PHP", dv.getFundCode(), dv.getOrgUnitId(), Set.of()));
        dv.cancelRequested(requireReason(reason), instance);
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_CANCEL_REQUESTED").object("DisbursementVoucher", dv.getDvNo())
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).build());
        return view(dv);
    }

    @Transactional
    void completeCancel(WorkflowEvents.InstanceCompleted e) {
        var dv = vouchers.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            dv.cancelRefused();
            return;
        }
        var unit = org.unit(dv.getOrgUnitId()).orElseThrow();
        var reversal = posting.reverse(dv.getJournalId(), clock.today(), "DV " + dv.getDvNo() + " cancelled: " + dv.getDecisionReason(), MODULE);
        for (var l : dv.getLines()) {
            if (l.getBudgetLineId() == null || l.isPreCharged()) {
                continue; // exempt line, never charged; or received goods, which stay at actual until paid
            }
            budget.move(new BudgetApi.Movement(MODULE, "DISBURSEMENT_VOUCHER", dv.getDvNo(), "CANCELLED",
                    "dv:" + dv.getPublicId() + ":cancel:" + l.getLineNo(), clock.today(), dv.getFundCode(), unit.publicId(),
                    l.getAccountCode(), BudgetApi.Stage.ACTUAL, null, l.getAmount(), null, l.getBudgetLineId()));
        }
        numbering.voidNumber(dv.getNumberAllocationId(), "Voucher cancelled: " + dv.getDecisionReason());
        dv.cancelled(reversal.journalId());
        events.publishEvent(new VoucherWithdrawn(dv.getPublicId(), dv.getDvNo()));
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_CANCELLED").object("DisbursementVoucher", dv.getDvNo())
                .severity(AuditEntry.Severity.HIGH).reason(dv.getDecisionReason()).build());
    }

    // --- DisbursementApi (checks) ---

    @Override
    @Transactional(readOnly = true)
    public Optional<Payable> find(UUID dvId) {
        return vouchers.findByPublicId(dvId).map(this::payable);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Payable> findById(long id) {
        return vouchers.findById(id).map(this::payable);
    }

    private Payable payable(DisbursementVoucher dv) {
        return (new Payable(dv.getId(), dv.getPublicId(), dv.getDvNo(), dv.getFundCode(),
                dv.getOrgUnitId(), dv.getPayeeName(), supplierCode(dv), dv.getNetAmount(), dv.getStatus().name(), dv.getPayableAccount(),
                dv.getDvDate(), dv.getParticulars(), dv.getGrossAmount(), dv.getTaxAmount(), dv.getApprovedAt(), dv.getPaymentMethod(),
                dv.getPaymentRef(), dv.getApprovedBy(), dv.getJournalId(), dv.getCurrencyCode(), dv.getFcNet(), dv.getFxRate()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Payable> approvedUnpaid(String fundCode) {
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(java.util.Locale.ROOT);
        return vouchers.findByStatusOrderByDvDateAsc(DisbursementVoucher.Status.APPROVED).stream()
                .filter(dv -> fund == null || fund.equals(dv.getFundCode())).map(this::payable).toList();
    }

    @Override
    @Transactional
    public void claimPayment(UUID dvId, String method, String ref) {
        var dv = vouchers.lockByPublicId(dvId).orElseThrow(() -> new Errors.NotFound("Voucher"));
        requirePayable(dv);
        dv.claimPayment(method, ref);
    }

    /** TOR 12.5: payments (checks, cash) go only to an active payee; on hold, blocked or inactive holds them. */
    private void requirePayable(DisbursementVoucher dv) {
        var supplier = suppliers.findById(dv.getSupplierId()).orElseThrow();
        if (!supplier.payable()) {
            throw new Errors.RuleViolation("SUPPLIER_PAYMENT_HELD", "Payment to " + supplier.code() + " " + supplier.name() + " is held: the payee is "
                    + supplier.status().toLowerCase(java.util.Locale.ROOT).replace('_', ' '));
        }
    }

    @Override
    @Transactional
    public void releasePayment(UUID dvId, String ref) {
        vouchers.lockByPublicId(dvId).orElseThrow(() -> new Errors.NotFound("Voucher")).releasePayment(ref);
    }

    @Override
    @Transactional
    public void released(UUID dvId, LocalDate date, String checkRef) {
        var dv = vouchers.lockByPublicId(dvId).orElseThrow();
        requirePayable(dv);
        var unit = org.unit(dv.getOrgUnitId()).orElseThrow();
        for (var l : dv.getLines()) {
            if (l.getBudgetLineId() == null) {
                continue; // exempt line, never charged to a budget
            }
            budget.move(new BudgetApi.Movement(MODULE, "DISBURSEMENT_VOUCHER", dv.getDvNo(), "PAID",
                    "dv:" + dv.getPublicId() + ":paid" + (dv.getPaymentReopened() == 0 ? "" : String.valueOf(dv.getPaymentReopened() + 1)) + ":"
                            + l.getLineNo(), date, dv.getFundCode(), unit.publicId(), l.getAccountCode(),
                    BudgetApi.Stage.ACTUAL, BudgetApi.Stage.DISBURSED, l.getAmount(), null, l.getBudgetLineId()));
        }
        dv.paid(clock.now());
        events.publishEvent(new VoucherPaid(dv.getPublicId(), dv.getDvNo()));
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_PAID").object("DisbursementVoucher", dv.getDvNo()).transactionRef(checkRef).build());
    }

    @Override
    @Transactional
    public void paymentVoided(UUID dvId, LocalDate date, String ref, String reason) {
        var dv = vouchers.lockByPublicId(dvId).orElseThrow(() -> new Errors.NotFound("Voucher"));
        var unit = org.unit(dv.getOrgUnitId()).orElseThrow();
        var n = dv.getPaymentReopened() + 1;
        dv.paymentVoided(ref);
        for (var l : dv.getLines()) {
            if (l.getBudgetLineId() == null) {
                continue;
            }
            budget.move(new BudgetApi.Movement(MODULE, "DISBURSEMENT_VOUCHER", dv.getDvNo(), "PAYMENT_VOIDED",
                    "dv:" + dv.getPublicId() + ":unpaid" + n + ":" + l.getLineNo(), date, dv.getFundCode(), unit.publicId(), l.getAccountCode(),
                    BudgetApi.Stage.DISBURSED, BudgetApi.Stage.ACTUAL, l.getAmount(), null, l.getBudgetLineId()));
        }
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_PAYMENT_VOIDED").object("DisbursementVoucher", dv.getDvNo()).transactionRef(ref)
                .severity(AuditEntry.Severity.HIGH).reason(reason).build());
    }

    @Override
    @Transactional
    public UUID submitNew(String fundCode, UUID orgUnitId, UUID supplierId, LocalDate date, String particulars, List<NewBilling> billings,
            List<NewCharge> charges, String budgetAcknowledgement) {
        var dv = new DisbursementVoucher(currentUser.requireId(), clock.now());
        apply(dv, new VoucherInput(fundCode, orgUnitId, supplierId, date, particulars,
                billings.stream().map(b -> new BillingInput(b.invoiceNo(), b.invoiceDate(), b.amount(), b.description())).toList(),
                charges.stream().map(c -> new LineInput(c.accountCode(), c.description(), c.amount())).toList()));
        vouchers.saveAndFlush(dv);
        submitDraft(dv, budgetAcknowledgement);
        return dv.getPublicId();
    }

    /** A charge of a matched invoice's voucher: the AP clearing account, on the PO line's budget line. */
    record MatchedCharge(String accountCode, String description, BigDecimal amount, UUID budgetLineId) {
    }

    /**
     * Prepares and submits the voucher that pays a matched, approved supplier invoice (TOR 13.4): one billing (the
     * invoice), and one line per invoice line debiting the AP clearing account. Its lines are not charged to the
     * budget again; paying it moves their budget from actual to disbursed. Returns the voucher's internal ID.
     */
    long submitMatched(long invoiceId, String fundCode, long orgUnitId, long supplierId, LocalDate dvDate, String particulars, String invoiceNo,
            LocalDate invoiceDate, String billingNote, List<MatchedCharge> charges, BigDecimal penalty) {
        access.require(CREATE, AccessGuard.Scope.of(orgUnitId, fundCode)); // the invoice's office and fund
        var supplier = suppliers.findById(supplierId).orElseThrow();
        if (!supplier.canTransact()) { // TOR 12.5: on hold may still be vouchered; its payment is held
            throw new Errors.RuleViolation("SUPPLIER_NOT_ACTIVE", "Supplier " + supplier.code() + " is " + supplier.status());
        }
        if (supplier.maxVouchers() != null && suppliers.liveVouchers(supplier.id(), null) >= supplier.maxVouchers()) {
            throw new Errors.RuleViolation("ONE_TIME_PAYEE_USED", "Payee " + supplier.code() + " is a one-time payee and already has "
                    + supplier.maxVouchers() + " voucher(s); add it as a regular supplier (TOR 12.4)");
        }
        if (particulars == null || particulars.isBlank() || particulars.length() > 2000) {
            throw new Errors.RuleViolation("INVALID_VOUCHER", "Particulars of up to 2,000 characters are required");
        }
        var date = dvDate == null ? clock.today() : dvDate;
        var lines = new ArrayList<DvLine>();
        for (var c : charges) {
            lines.add(DvLine.preCharged(lines.size() + 1, c.accountCode(), c.description(), c.amount(), c.budgetLineId()));
        }
        var total = charges.stream().map(MatchedCharge::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var dv = new DisbursementVoucher(currentUser.requireId(), clock.now(), invoiceId);
        dv.edit(fundCode, orgUnitId, supplier.id(), supplier.name(), date, particulars.trim(),
                List.of(new DvBilling(invoiceNo, invoiceDate, total, billingNote)), lines);
        if (penalty != null && penalty.signum() > 0) {
            // the penalty income account comes from the approved posting rules (AP_VOUCHER / PENALTY)
            dv.withholdPenalty(penalty, rules.account(EVENT, "PENALTY", fundCode, null, date));
        }
        vouchers.saveAndFlush(dv);
        submitDraft(dv, null);
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_FROM_INVOICE").object("DisbursementVoucher", dv.getDvNo()).transactionRef(invoiceNo)
                .after(Map.of("gross", total.toPlainString())).build());
        return dv.getId();
    }

    // --- queries and reports ---

    @Transactional(readOnly = true)
    public VoucherView get(UUID id) {
        return view(readable(id));
    }

    /** A voucher the user may read: 404 when it is another office's (Inc 165). */
    DisbursementVoucher readable(UUID id) {
        access.requireAny(READ);
        var dv = vouchers.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(READ, dv.getOrgUnitId(), dv.getFundCode(), "Voucher");
        return dv;
    }

    @Transactional(readOnly = true)
    public List<VoucherView> search(String status, String fund, UUID supplierId, LocalDate from, LocalDate to) {
        var visible = access.requireAny(READ);
        DisbursementVoucher.Status s = blank(status) == null ? null : DisbursementVoucher.Status.valueOf(status);
        Long supplier = supplierId == null ? null : suppliers.find(supplierId).map(SupplierDirectory.SupplierRef::id).orElse(-1L);
        if (!visible.everything()) {
            return scopedSearch(visible, s, blank(fund), supplier, from, to, "dv_date", true, 0, 500).stream().map(this::view).toList();
        }
        return vouchers.search(s, blank(fund), supplier, from == null ? LocalDate.of(2000, 1, 1) : from,
                to == null ? LocalDate.of(2200, 12, 31) : to, PageRequest.of(0, 500)).stream().map(this::view).toList();
    }

    /** Sort keys of {@link #searchPage} and their properties. */
    static final Map<String, String> SORTABLE = Map.of("dvDate", "dvDate", "dvNo", "dvNo", "payee", "payeeName", "netAmount", "netAmount",
            "grossAmount", "grossAmount", "status", "status", "fund", "fundCode");

    /** One page of the search, sorted in the database (MP 17-03). */
    @Transactional(readOnly = true)
    public ph.gov.pcso.fas.shared.web.PageView<VoucherView> searchPage(String status, String fund, UUID supplierId, LocalDate from, LocalDate to,
            ph.gov.pcso.fas.shared.web.PageView.Request page) {
        var visible = access.requireAny(READ);
        DisbursementVoucher.Status s = blank(status) == null ? null : DisbursementVoucher.Status.valueOf(status);
        Long supplier = supplierId == null ? null : suppliers.find(supplierId).map(SupplierDirectory.SupplierRef::id).orElse(-1L);
        if (!visible.everything()) {
            var column = SORT_COLUMNS.get(page.column());
            var rows = scopedSearch(visible, s, blank(fund), supplier, from, to, column, page.descending(), page.offset(), page.size());
            return page.of(rows.stream().map(this::view).toList(), scopedCount(visible, s, blank(fund), supplier, from, to));
        }
        var direction = page.descending() ? Sort.Direction.DESC : Sort.Direction.ASC;
        var result = vouchers.searchPage(s, blank(fund), supplier, from == null ? LocalDate.of(2000, 1, 1) : from, to == null ? LocalDate.of(2200, 12, 31) : to,
                PageRequest.of(page.page(), page.size(), Sort.by(direction, page.column()).and(
                        Sort.by(direction, "id"))));
        return page.of(result.getContent().stream().map(this::view).toList(), result.getTotalElements());
    }

    /** The search's columns of the {@link #SORTABLE} properties, for a branch user's search in SQL. */
    private static final Map<String, String> SORT_COLUMNS = Map.of("dvDate", "dv_date", "dvNo", "dv_no", "payeeName", "payee_name",
            "netAmount", "net_amount", "grossAmount", "gross_amount", "status", "status", "fundCode", "fund_code");

    private String scopedWhere(DataScope visible, DisbursementVoucher.Status s, String fund, Long supplier, LocalDate from, LocalDate to,
            Map<String, Object> params) {
        var f = OfficeFilter.of(visible, "d.org_unit_id", "d.fund_code", "sc");
        params.putAll(f.params());
        params.put("status", s == null ? null : s.name());
        params.put("fund", fund);
        params.put("supplier", supplier);
        params.put("from", from == null ? LocalDate.of(2000, 1, 1) : from);
        params.put("to", to == null ? LocalDate.of(2200, 12, 31) : to);
        return " FROM ap.disbursement_voucher d WHERE (:status IS NULL OR d.status = :status) AND (:fund IS NULL OR d.fund_code = :fund)"
                + " AND (:supplier IS NULL OR d.supplier_id = :supplier) AND d.dv_date BETWEEN :from AND :to AND " + f.sql();
    }

    /** A branch user's vouchers, filtered by office in SQL so paging and counts see only theirs (Inc 165). */
    private List<DisbursementVoucher> scopedSearch(DataScope visible, DisbursementVoucher.Status s, String fund, Long supplier, LocalDate from,
            LocalDate to, String column, boolean descending, long offset, int size) {
        var params = new java.util.HashMap<String, Object>();
        var dir = descending ? " DESC" : " ASC";
        var ids = jdbc.sql("SELECT d.id" + scopedWhere(visible, s, fund, supplier, from, to, params) + " ORDER BY d." + column + dir + ", d.id" + dir
                + " OFFSET :off ROWS FETCH NEXT :size ROWS ONLY").params(params).param("off", offset).param("size", size).query(Long.class).list();
        var byId = new java.util.HashMap<Long, DisbursementVoucher>();
        vouchers.findAllById(ids).forEach(dv -> byId.put(dv.getId(), dv));
        return ids.stream().map(byId::get).filter(java.util.Objects::nonNull).toList();
    }

    private long scopedCount(DataScope visible, DisbursementVoucher.Status s, String fund, Long supplier, LocalDate from, LocalDate to) {
        var params = new java.util.HashMap<String, Object>();
        return jdbc.sql("SELECT COUNT(*)" + scopedWhere(visible, s, fund, supplier, from, to, params)).params(params).query(Long.class).single();
    }

    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @org.springframework.beans.factory.annotation.Autowired
    void setJdbc(org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Schedule of ageing of accounts payable (TOR 13.8(1)): approved, unpaid vouchers by days since the voucher date. */
    @Transactional(readOnly = true)
    public List<AgingRow> aging(LocalDate asOf, List<Integer> bucketDays) {
        return aging(asOf, bucketDays, null);
    }

    /** As above, for the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public List<AgingRow> aging(LocalDate asOf, List<Integer> bucketDays, UUID dimensionUnitId) {
        return aging(asOf, bucketDays, dimensionUnitId, null);
    }

    /** With the basis of the grouping (TOR 1.4): the structure as it stood on {@code asOf}, or as it stands now. */
    @Transactional(readOnly = true)
    public List<AgingRow> aging(LocalDate asOf, List<Integer> bucketDays, UUID dimensionUnitId, String dimensionAsOf) {
        var visible = access.requireAny(READ);
        var date = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimensionUnitId, dimensionAsOf, date);
        var limits = bucketDays == null || bucketDays.isEmpty() ? List.of(30, 60, 90) : bucketDays.stream().sorted().toList();
        return vouchers.findByStatusOrderByDvDateAsc(DisbursementVoucher.Status.APPROVED).stream()
                .filter(dv -> by.includes(dv.getOrgUnitId()) && visible.allows(dv.getOrgUnitId(), dv.getFundCode())).map(dv -> {
            var days = ChronoUnit.DAYS.between(dv.getDvDate(), date);
            var bucket = "over " + limits.get(limits.size() - 1);
            var lower = 0;
            for (var limit : limits) {
                if (days <= limit) {
                    bucket = lower + "-" + limit;
                    break;
                }
                lower = limit + 1;
            }
            return new AgingRow(supplierCode(dv), dv.getPayeeName(), dv.getDvNo(), dv.getDvDate(), days, bucket, dv.getNetAmount(),
                    dv.getFundCode());
        }).toList();
    }

    /** Subsidiary ledger per payee (TOR 13.8(2)): the supplier's approved, paid and cancelled vouchers. */
    @Transactional(readOnly = true)
    public List<LedgerRow> supplierLedger(UUID supplierId) {
        var visible = access.requireAny(READ);
        var s = suppliers.find(supplierId).orElseThrow(() -> new Errors.NotFound("Supplier"));
        return vouchers.findBySupplierIdAndStatusInOrderByDvDateAsc(s.id(), List.of(DisbursementVoucher.Status.APPROVED,
                DisbursementVoucher.Status.PAID, DisbursementVoucher.Status.CANCEL_PENDING, DisbursementVoucher.Status.CANCELLED))
                .stream().filter(dv -> visible.allows(dv.getOrgUnitId(), dv.getFundCode())).map(dv -> new LedgerRow(dv.getDvNo(), dv.getDvDate(), dv.getParticulars(), dv.getStatus().name(),
                        dv.getGrossAmount(), dv.getTaxAmount(), dv.getNetAmount(), dv.getPaidAt(), billings(dv), dv.getFundCode())).toList();
    }

    /** Taxes withheld per tax code for a period, for BIR returns and certificates (TOR 11.6, 11.7). */
    @Transactional(readOnly = true)
    public Map<String, BigDecimal> withheld(LocalDate from, LocalDate to) {
        var visible = access.requireAny(READ);
        var out = new TreeMap<String, BigDecimal>();
        vouchers.search(null, null, null, from, to, PageRequest.of(0, 100_000)).stream()
                .filter(dv -> dv.getStatus() == DisbursementVoucher.Status.APPROVED || dv.getStatus() == DisbursementVoucher.Status.PAID)
                .filter(dv -> visible.allows(dv.getOrgUnitId(), dv.getFundCode()))
                .flatMap(dv -> dv.getTaxes().stream())
                .forEach(t -> out.merge(t.getTaxCode(), t.getAmount(), BigDecimal::add));
        return out;
    }

    // --- views and helpers ---

    /** A posted journal's number and time, for the lists of documents that end in a voucher. */
    PostingApi.PostedRef posted(UUID journalId) {
        return journalId == null ? null : posting.posted(List.of(journalId)).get(journalId);
    }

    VoucherView view(DisbursementVoucher dv) {
        var posted = dv.getJournalId() == null ? null : posting.posted(List.of(dv.getJournalId())).get(dv.getJournalId());
        var actor = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        var unit = org.unit(dv.getOrgUnitId());
        return new VoucherView(dv.getPublicId(), dv.getDvNo(), dv.getFundCode(), unit.map(OrgDirectory.UnitRef::code).orElse(null),
                unit.map(OrgDirectory.UnitRef::publicId).orElse(null), supplierPublicId(dv), supplierCode(dv), dv.getPayeeName(),
                dv.getDvDate(), dv.getParticulars(), dv.getGrossAmount(), dv.getTaxAmount(), dv.getNetAmount(), dv.getStatus().name(),
                actor != null && actor == dv.getPreparedBy(), dv.getPreparedAt(), dv.getPaidAt(), dv.getJournalId(),
                dv.getDecisionReason(), dv.getBudgetAcknowledgement(), billings(dv),
                dv.getLines().stream().map(l -> new LineView(l.getLineNo(), l.getAccountCode(), l.getDescription(), l.getAmount(),
                        l.getBudgetLineId(), l.isPreCharged())).toList(),
                dv.getTaxes().stream().map(VoucherService::view).toList(),
                dv.getInvoiceId() == null ? null : invoices.findById(dv.getInvoiceId()).map(SupplierInvoice::getPublicId).orElse(null),
                dv.getPenaltyAmount(), dv.getApprovedAt(), dv.getClaimType(), posted == null ? null : posted.journalNo(), posted == null ? null : posted.postedAt(),
                foreignView(dv));
    }

    static ForeignView foreignView(DisbursementVoucher dv) {
        return dv.getCurrencyCode() == null ? null : new ForeignView(dv.getCurrencyCode(), plain(dv.getFxRate()),
                dv.getFxRateDate(), dv.getFxRateReason(), dv.getFcGross(), dv.getFcNet(), dv.getBillings().stream().map(DvBilling::getFcAmount).toList(),
                dv.getLines().stream().map(DvLine::getFcAmount).toList());
    }

    private static List<BillingInput> billings(DisbursementVoucher dv) {
        return dv.getBillings().stream().map(b -> new BillingInput(b.getInvoiceNo(), b.getInvoiceDate(), b.getAmount(), b.getDescription()))
                .toList();
    }

    private static TaxView view(DvTax t) {
        return new TaxView(t.getTaxCode(), t.getDescription(), t.getBaseAmount(), t.getRate(), t.getAmount());
    }

    private UUID supplierPublicId(DisbursementVoucher dv) {
        return supplierRef(dv).publicId();
    }

    private String supplierCode(DisbursementVoucher dv) {
        return supplierRef(dv).code();
    }

    private SupplierDirectory.SupplierRef supplierRef(DisbursementVoucher dv) {
        return suppliers.findById(dv.getSupplierId()).orElseThrow();
    }

    static BigDecimal plain(BigDecimal v) {
        if (v == null) {
            return null;
        }
        var s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    private static boolean centavos(BigDecimal a) {
        return a != null && a.signum() > 0 && a.stripTrailingZeros().scale() <= 2;
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        return reason.trim();
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
