package ph.gov.pcso.fas.accountspayable.internal;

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

    VoucherService(DisbursementVoucherRepository vouchers, SupplierInvoiceRepository invoices, SupplierDirectory suppliers, ChartApi chart, OrgDirectory org,
            BudgetApi budget, PostingApi posting, AccountDetermination rules, NumberingApi numbering, ConfigLookup config,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, org.springframework.context.ApplicationEventPublisher events, DataValidation validation, ClaimTypes claimTypes,
            ph.gov.pcso.fas.documents.SupportingDocumentsApi supporting) {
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

    record VoucherInput(String fundCode, UUID orgUnitId, UUID supplierId, LocalDate dvDate, String particulars,
            List<BillingInput> billings, List<LineInput> lines) {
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
            Instant approvedAt, String claimType) {
    }

    /** The supporting documents the voucher's kind of claim needs, and which are still missing (PD 1445 s.4(6)). */
    record DocumentCheck(boolean checklistInForce, String claimType, String claimName, List<String> required, List<String> missing) {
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
            BigDecimal taxAmount, BigDecimal netAmount, Instant paidAt, List<BillingInput> billings) {
    }

    // --- drafts ---

    @Transactional
    public VoucherView create(VoucherInput in) {
        access.require(CREATE);
        var dv = new DisbursementVoucher(currentUser.requireId(), clock.now());
        apply(dv, in);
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
        access.require(CREATE);
        var dv = vouchers.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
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
        access.require(READ);
        return documentCheck(vouchers.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher")));
    }

    private DocumentCheck documentCheck(DisbursementVoucher dv) {
        var list = claimTypes.on(dv.getDvDate());
        if (list.isEmpty()) {
            return new DocumentCheck(false, dv.getClaimType(), null, List.of(), List.of());
        }
        var type = dv.getClaimType() == null ? null : list.stream().filter(c -> c.code().equals(dv.getClaimType())).findFirst().orElse(null);
        if (type == null) {
            return new DocumentCheck(true, dv.getClaimType(), null, List.of(), List.of());
        }
        var attached = supporting.kinds(VoucherSupportingDocuments.OWNER, dv.getPublicId().toString());
        return new DocumentCheck(true, type.code(), type.name(), type.documents(), type.documents().stream().filter(d -> !attached.contains(d.trim())).toList());
    }

    /** Once PCSO lists the kinds of claim, a voucher names its kind and carries each document it needs before it goes on. */
    private void requireDocuments(DisbursementVoucher dv) {
        var check = documentCheck(dv);
        if (!check.checklistInForce()) {
            return;
        }
        if (check.claimName() == null) {
            throw new Errors.RuleViolation("CLAIM_TYPE_REQUIRED", "Choose the kind of claim of voucher " + (dv.getDvNo() == null ? "" : dv.getDvNo() + " ")
                    + "so its supporting documents can be checked");
        }
        if (!check.missing().isEmpty()) {
            throw new Errors.RuleViolation("SUPPORTING_DOCUMENTS_MISSING", "Attach the supporting documents of the " + check.claimName().toLowerCase()
                    + (dv.getDvNo() == null ? "" : " (" + dv.getDvNo() + ")") + ": " + String.join(", ", check.missing()));
        }
    }

    private DisbursementVoucher ownDraft(UUID id) {
        access.require(CREATE);
        var dv = vouchers.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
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
        } else if (!supplier.get().active()) {
            p.add(v("supplierId", "SUPPLIER_NOT_ACTIVE", "Supplier " + supplier.get().code() + " is " + supplier.get().status()));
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
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_VOUCHER", "The voucher has errors", p);
        }
        dv.edit(fund, unit.get().id(), supplier.get().id(), supplier.get().name(), date, in.particulars().trim(), billings, lines);
    }

    // --- submission ---

    @Transactional(readOnly = true)
    public Preview preview(UUID id) {
        access.require(READ);
        var dv = vouchers.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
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
                var a = budget.availability(dv.getFundCode(), unit.publicId(), l.getAccountCode(), dv.getDvDate());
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
        var table = config.effective(TAX_KEY, dv.getDvDate()).map(ConfigLookup.Value::value).orElseThrow(() ->
                new Errors.RuleViolation("TAX_TABLE_NOT_CONFIGURED", "Supplier " + supplier.code() + " has tax category "
                        + supplier.taxCategory() + " but no approved " + TAX_KEY + " is in force on " + dv.getDvDate()));
        var entries = WithholdingTaxes.parse(table, json);
        // A category the table does not know is a typing mistake, not an exemption (an exempt supplier has no category):
        // withholding nothing without a word would underpay BIR.
        if (entries.stream().noneMatch(e -> e.categories().contains(supplier.taxCategory()))) {
            throw new Errors.RuleViolation("TAX_CATEGORY_UNKNOWN", "Supplier " + supplier.code() + " has tax category "
                    + supplier.taxCategory() + ", which is not in the approved " + TAX_KEY + "; correct the supplier's tax category"
                    + " (or clear it if the supplier is exempt) before submitting");
        }
        return WithholdingTaxes.compute(entries, supplier.taxCategory(), dv.getGrossAmount()).stream()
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
            var a = numbering.allocate(SERIES, Map.of("FUND", dv.getFundCode(), "ORG_UNIT", unit.code()), dv.getDvDate(),
                    "DISBURSEMENT_VOUCHER", dv.getPublicId().toString());
            number = a.number();
            allocation = a.id();
        }
        var gross = dv.getGrossAmount();
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, dv.getPublicId().toString(), "DV " + number + " · "
                + dv.getPayeeName(), gross, "PHP", dv.getFundCode(), dv.getOrgUnitId(), Set.of()));
        dv.submitted(number, allocation, taxes, blank(budgetAcknowledgement), instance);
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
        if (!supplier.active()) {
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
        lines.add(new PostingApi.Line(payable, dv.getFundCode(), unit.publicId(), null, dv.getNetAmount(), text, "SUPPLIER", supplier.code()));
        var posted = posting.post(new PostingApi.PostingRequest(MODULE, "DISBURSEMENT_VOUCHER", dv.getDvNo(), "APPROVED",
                "dv:" + dv.getPublicId(), dv.getDvDate(), clock.today(), false, text + " · " + dv.getParticulars(), lines));
        dv.approved(approver, clock.now(), posted.journalId(), payable);
    }

    // --- cancellation of an approved, unpaid voucher ---

    @Transactional
    public VoucherView requestCancel(UUID id, String reason) {
        access.require(CREATE);
        var dv = vouchers.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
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
                dv.getPaymentRef()));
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
        dv.claimPayment(method, ref);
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
        var unit = org.unit(dv.getOrgUnitId()).orElseThrow();
        for (var l : dv.getLines()) {
            if (l.getBudgetLineId() == null) {
                continue; // exempt line, never charged to a budget
            }
            budget.move(new BudgetApi.Movement(MODULE, "DISBURSEMENT_VOUCHER", dv.getDvNo(), "PAID",
                    "dv:" + dv.getPublicId() + ":paid:" + l.getLineNo(), date, dv.getFundCode(), unit.publicId(), l.getAccountCode(),
                    BudgetApi.Stage.ACTUAL, BudgetApi.Stage.DISBURSED, l.getAmount(), null, l.getBudgetLineId()));
        }
        dv.paid(clock.now());
        events.publishEvent(new VoucherPaid(dv.getPublicId(), dv.getDvNo()));
        audit.record(AuditEntry.of(MODULE, "voucher", "DV_PAID").object("DisbursementVoucher", dv.getDvNo()).transactionRef(checkRef).build());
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
        access.require(CREATE);
        var supplier = suppliers.findById(supplierId).orElseThrow();
        if (!supplier.active()) {
            throw new Errors.RuleViolation("SUPPLIER_NOT_ACTIVE", "Supplier " + supplier.code() + " is " + supplier.status());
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
        access.require(READ);
        return view(vouchers.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Voucher")));
    }

    @Transactional(readOnly = true)
    public List<VoucherView> search(String status, String fund, UUID supplierId, LocalDate from, LocalDate to) {
        access.require(READ);
        DisbursementVoucher.Status s = blank(status) == null ? null : DisbursementVoucher.Status.valueOf(status);
        Long supplier = supplierId == null ? null : suppliers.find(supplierId).map(SupplierDirectory.SupplierRef::id).orElse(-1L);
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
        access.require(READ);
        DisbursementVoucher.Status s = blank(status) == null ? null : DisbursementVoucher.Status.valueOf(status);
        Long supplier = supplierId == null ? null : suppliers.find(supplierId).map(SupplierDirectory.SupplierRef::id).orElse(-1L);
        var direction = page.descending() ? Sort.Direction.DESC : Sort.Direction.ASC;
        var result = vouchers.searchPage(s, blank(fund), supplier, from == null ? LocalDate.of(2000, 1, 1) : from, to == null ? LocalDate.of(2200, 12, 31) : to,
                PageRequest.of(page.page(), page.size(), Sort.by(direction, page.column()).and(
                        Sort.by(direction, "id"))));
        return page.of(result.getContent().stream().map(this::view).toList(), result.getTotalElements());
    }

    /** Schedule of ageing of accounts payable (TOR 13.8(1)): approved, unpaid vouchers by days since the voucher date. */
    @Transactional(readOnly = true)
    public List<AgingRow> aging(LocalDate asOf, List<Integer> bucketDays) {
        access.require(READ);
        var date = asOf == null ? clock.today() : asOf;
        var limits = bucketDays == null || bucketDays.isEmpty() ? List.of(30, 60, 90) : bucketDays.stream().sorted().toList();
        return vouchers.findByStatusOrderByDvDateAsc(DisbursementVoucher.Status.APPROVED).stream().map(dv -> {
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
        access.require(READ);
        var s = suppliers.find(supplierId).orElseThrow(() -> new Errors.NotFound("Supplier"));
        return vouchers.findBySupplierIdAndStatusInOrderByDvDateAsc(s.id(), List.of(DisbursementVoucher.Status.APPROVED,
                DisbursementVoucher.Status.PAID, DisbursementVoucher.Status.CANCEL_PENDING, DisbursementVoucher.Status.CANCELLED))
                .stream().map(dv -> new LedgerRow(dv.getDvNo(), dv.getDvDate(), dv.getParticulars(), dv.getStatus().name(),
                        dv.getGrossAmount(), dv.getTaxAmount(), dv.getNetAmount(), dv.getPaidAt(), billings(dv))).toList();
    }

    /** Taxes withheld per tax code for a period, for BIR returns and certificates (TOR 11.6, 11.7). */
    @Transactional(readOnly = true)
    public Map<String, BigDecimal> withheld(LocalDate from, LocalDate to) {
        access.require(READ);
        var out = new TreeMap<String, BigDecimal>();
        vouchers.search(null, null, null, from, to, PageRequest.of(0, 100_000)).stream()
                .filter(dv -> dv.getStatus() == DisbursementVoucher.Status.APPROVED || dv.getStatus() == DisbursementVoucher.Status.PAID)
                .flatMap(dv -> dv.getTaxes().stream())
                .forEach(t -> out.merge(t.getTaxCode(), t.getAmount(), BigDecimal::add));
        return out;
    }

    // --- views and helpers ---

    VoucherView view(DisbursementVoucher dv) {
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
                dv.getPenaltyAmount(), dv.getApprovedAt(), dv.getClaimType());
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
