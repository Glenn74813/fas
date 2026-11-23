package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * Printed payables documents, for their approved templates: the Disbursement Voucher (COA form; GAM), the supplier
 * confirmation letter of the balance PCSO owes (TOR 14.3) and the transmittal slip of vouchers sent on (TOR 13.15).
 */
@Component
class PayablesDocuments implements DocumentDataSource {

    static final String DV = "DISBURSEMENT_VOUCHER";
    static final String CONFIRMATION = "SUPPLIER_CONFIRMATION";
    static final String TRANSMITTAL = "TRANSMITTAL_SLIP";

    private final ph.gov.pcso.fas.accounting.PostingApi posting;
    private final VoucherService vouchers;
    private final SupplierDirectory suppliers;
    private final ChartApi chart;
    private final AccountDetermination rules;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;

    PayablesDocuments(VoucherService vouchers, SupplierDirectory suppliers, ChartApi chart, AccountDetermination rules, CurrentUser currentUser,
            UserDirectory users, BusinessClock clock, ph.gov.pcso.fas.accounting.PostingApi posting) {
        this.posting = posting;
        this.vouchers = vouchers;
        this.suppliers = suppliers;
        this.chart = chart;
        this.rules = rules;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
    }

    @Override
    public List<DocumentType> documentTypes() {
        return List.of(
                new DocumentType(DV, "Disbursement Voucher", "the voucher's ID", List.of("dvNo", "date", "fundCluster", "payee", "tin", "address",
                        "particulars", "responsibilityCenter", "grossAmount", "taxAmount", "penaltyAmount", "netAmount", "netInWords", "status",
                        "modeCheck", "modeOther", "modeOtherText", "checkNo", "bankAccount", "paymentDate", "jevNo", "orsBursNo", "mfoPap",
                        "entries[accountTitle, accountCode, debit, credit]", "billings[invoiceNo, invoiceDate, amount]", "copyLabel", "printedBy",
                        "printedAt")),
                new DocumentType(CONFIRMATION, "Supplier confirmation letter", "the supplier's ID; params: asOf (YYYY-MM-DD)", List.of("letterDate",
                        "asOf", "supplierName", "supplierCode", "tin", "address", "balance", "items[dvNo, date, particulars, amount]", "hasItems",
                        "preparedBy")),
                new DocumentType(TRANSMITTAL, "Transmittal slip", "voucher IDs separated by commas; params: to (receiving office), purpose",
                        List.of("slipDate", "to", "purpose", "count", "total", "items[no, dvNo, date, payee, particulars, amount]", "preparedBy")));
    }

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        return switch (documentType) {
            case DV -> voucher(id(ref));
            case CONFIRMATION -> confirmation(id(ref), params.get("asOf"));
            default -> transmittal(ref, params);
        };
    }

    private Map<String, Object> voucher(UUID id) {
        var v = vouchers.get(id);
        var s = v.supplierId() == null ? null : suppliers.find(v.supplierId()).orElse(null);
        var m = new HashMap<String, Object>();
        m.put("dvNo", v.dvNo() == null ? "(not yet numbered — " + v.status().toLowerCase().replace('_', ' ') + ")" : v.dvNo());
        m.put("date", DocumentFormat.date(v.dvDate()));
        m.put("fundCluster", v.fundCode());
        m.put("payee", v.payeeName());
        m.put("tin", s == null || s.tin() == null ? "" : s.tin());
        m.put("address", s == null || s.address() == null ? "" : s.address());
        m.put("particulars", v.particulars());
        m.put("responsibilityCenter", v.orgUnitCode());
        m.put("grossAmount", DocumentFormat.amount(v.grossAmount()));
        m.put("taxAmount", DocumentFormat.amount(v.taxAmount()));
        m.put("penaltyAmount", v.penaltyAmount() == null || v.penaltyAmount().signum() == 0 ? "" : DocumentFormat.amount(v.penaltyAmount()));
        m.put("netAmount", DocumentFormat.amount(v.netAmount()));
        m.put("netInWords", DocumentFormat.pesosInWords(v.netAmount()));
        m.put("status", v.status());
        // Mode of Payment and Box E: how it was paid, the check or cash payment, and the JEV of the voucher
        var pay = vouchers.paymentOf(id);
        m.put("modeCheck", "CHECK".equals(pay.method()) ? "X" : "");
        m.put("modeOther", "CASH".equals(pay.method()) ? "X" : "");
        m.put("modeOtherText", "CASH".equals(pay.method()) ? "Cash" : "");
        var ref = pay.ref() == null ? "" : pay.ref();
        m.put("checkNo", "CHECK".equals(pay.method()) && ref.contains(":") ? ref.substring(ref.indexOf(':') + 1) : ref);
        m.put("bankAccount", "CHECK".equals(pay.method()) && ref.contains(":") ? "Bank account " + ref.substring(0, ref.indexOf(':')) : "");
        m.put("paymentDate", v.paidAt() == null ? "" : DocumentFormat.date(v.paidAt().atZone(java.time.ZoneId.of("Asia/Manila")).toLocalDate()));
        m.put("jevNo", posting.journalNo(v.journalId()).orElse(""));
        m.put("orsBursNo", "");   // PCSO's obligation request document is not decided (references review, item 14; CL on BURS)
        m.put("mfoPap", "");      // MFO/PAP coding awaits PCSO (references review)
        var entries = new ArrayList<Map<String, Object>>();
        for (var l : v.lines()) {
            entries.add(entry(l.accountCode(), l.amount(), true));
        }
        for (var t : v.taxes()) {
            String code;
            try {
                code = rules.account("AP_VOUCHER", "WITHHOLDING", v.fundCode(), t.taxCode(), v.dvDate());
            } catch (RuntimeException e) {
                code = "";
            }
            var e = entry(code, t.amount(), false);
            if (code.isEmpty()) {
                e.put("accountTitle", "Withholding tax " + t.taxCode());
            }
            entries.add(e);
        }
        if (v.penaltyAmount() != null && v.penaltyAmount().signum() > 0) {
            var e = new HashMap<String, Object>(Map.of("accountTitle", "Penalty for late delivery", "accountCode", "", "debit", "",
                    "credit", DocumentFormat.amount(v.penaltyAmount())));
            entries.add(e);
        }
        if (s != null && s.reconciliationAccount() != null) {
            entries.add(entry(s.reconciliationAccount(), v.netAmount(), false));
        }
        m.put("entries", entries);
        m.put("billings", v.billings().stream().map(b -> Map.<String, Object>of("invoiceNo", b.invoiceNo() == null ? "" : b.invoiceNo(), "invoiceDate",
                DocumentFormat.date(b.invoiceDate()), "amount", DocumentFormat.amount(b.amount()))).toList());
        ReportDocuments.trail(m, List.of(VoucherService.WORKFLOW, VoucherService.CANCEL_WORKFLOW), id, v.dvNo());
        return m;
    }

    private HashMap<String, Object> entry(String code, BigDecimal amount, boolean debit) {
        var e = new HashMap<String, Object>();
        e.put("accountCode", code);
        e.put("accountTitle", code.isEmpty() ? "" : chart.account(code, clock.today()).map(ChartApi.AccountRef::name).orElse(""));
        e.put("debit", debit ? DocumentFormat.amount(amount) : "");
        e.put("credit", debit ? "" : DocumentFormat.amount(amount));
        return e;
    }

    private Map<String, Object> confirmation(UUID supplierId, String asOfParam) {
        var asOf = asOfParam == null || asOfParam.isBlank() ? clock.today() : java.time.LocalDate.parse(asOfParam);
        var s = suppliers.find(supplierId).orElseThrow(() -> new Errors.NotFound("Supplier"));
        var open = vouchers.supplierLedger(supplierId).stream()
                .filter(r -> r.status().equals("APPROVED") && r.paidAt() == null && r.dvDate() != null && !r.dvDate().isAfter(asOf)).toList();
        var m = new HashMap<String, Object>();
        m.put("letterDate", DocumentFormat.longDate(clock.today()));
        m.put("asOf", DocumentFormat.longDate(asOf));
        m.put("supplierName", s.name());
        m.put("supplierCode", s.code());
        m.put("tin", s.tin() == null ? "" : s.tin());
        m.put("address", s.address() == null ? "" : s.address());
        m.put("balance", DocumentFormat.amount(open.stream().map(VoucherService.LedgerRow::netAmount).reduce(BigDecimal.ZERO, BigDecimal::add)));
        m.put("items", open.stream().map(r -> Map.<String, Object>of("dvNo", r.dvNo() == null ? "" : r.dvNo(), "date", DocumentFormat.date(r.dvDate()),
                "particulars", r.particulars() == null ? "" : r.particulars(), "amount", DocumentFormat.amount(r.netAmount()))).toList());
        m.put("hasItems", !open.isEmpty());
        m.put("preparedBy", name());
        return m;
    }

    private Map<String, Object> transmittal(String ref, Map<String, String> params) {
        var ids = java.util.Arrays.stream(ref.split(",")).map(String::trim).filter(x -> !x.isEmpty()).map(PayablesDocuments::id).toList();
        if (ids.isEmpty() || ids.size() > 200) {
            throw new Errors.RuleViolation("INVALID_SELECTION", "Choose 1 to 200 vouchers to transmit");
        }
        var items = new ArrayList<Map<String, Object>>();
        var total = BigDecimal.ZERO;
        for (int i = 0; i < ids.size(); i++) {
            var v = vouchers.get(ids.get(i));
            total = total.add(v.netAmount());
            items.add(Map.of("no", i + 1, "dvNo", v.dvNo() == null ? "(draft)" : v.dvNo(), "date", DocumentFormat.date(v.dvDate()), "payee", v.payeeName(),
                    "particulars", v.particulars(), "amount", DocumentFormat.amount(v.netAmount())));
        }
        var m = new HashMap<String, Object>();
        m.put("slipDate", DocumentFormat.date(clock.today()));
        m.put("to", params.getOrDefault("to", ""));
        m.put("purpose", params.getOrDefault("purpose", ""));
        m.put("count", ids.size());
        m.put("total", DocumentFormat.amount(total));
        m.put("items", items);
        m.put("preparedBy", name());
        return m;
    }

    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of(VoucherService.WORKFLOW, VoucherService.READ, VoucherService.CANCEL_WORKFLOW, VoucherService.READ);
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        var m = new HashMap<String, Object>();
        switch (documentType) {
            case DV -> {
                m.put("dvNo", "DV-OPERATING-2026-00042");
                m.put("date", "10/26/2026");
                m.put("fundCluster", "OPERATING");
                m.put("payee", "Sample Supplies Trading");
                m.put("tin", "000-123-456-00000");
                m.put("address", "123 Sample St., Mandaluyong City");
                m.put("particulars", "Payment for bond paper and toner per SI-0001 (sample)");
                m.put("responsibilityCenter", "HO");
                m.put("grossAmount", "5,600.00");
                m.put("taxAmount", "50.00");
                m.put("penaltyAmount", "");
                m.put("netAmount", "5,550.00");
                m.put("netInWords", "Five thousand five hundred fifty pesos only");
                m.put("status", "APPROVED");
                m.put("entries", List.of(
                        Map.of("accountTitle", "Office Supplies Expenses", "accountCode", "50203010", "debit", "5,600.00", "credit", ""),
                        Map.of("accountTitle", "Due to BIR", "accountCode", "20201010", "debit", "", "credit", "50.00"),
                        Map.of("accountTitle", "Accounts Payable", "accountCode", "20101010", "debit", "", "credit", "5,550.00")));
                m.put("billings", List.of(Map.of("invoiceNo", "SI-0001", "invoiceDate", "10/20/2026", "amount", "5,600.00")));
            }
            case CONFIRMATION -> {
                m.put("letterDate", "October 26, 2026");
                m.put("asOf", "September 30, 2026");
                m.put("supplierName", "Sample Supplies Trading");
                m.put("supplierCode", "SUP-0001");
                m.put("tin", "000-123-456-00000");
                m.put("address", "123 Sample St., Mandaluyong City");
                m.put("balance", "8,880.00");
                m.put("items", List.of(Map.of("dvNo", "DV-OPERATING-2026-00041", "date", "09/15/2026", "particulars", "Bond paper (sample)", "amount", "3,330.00"),
                        Map.of("dvNo", "DV-OPERATING-2026-00042", "date", "09/28/2026", "particulars", "Toner (sample)", "amount", "5,550.00")));
                m.put("hasItems", true);
                m.put("preparedBy", "Sample AP Clerk");
            }
            default -> {
                m.put("slipDate", "10/26/2026");
                m.put("to", "Cash and Treasury Department");
                m.put("purpose", "For payment");
                m.put("count", 2);
                m.put("total", "8,880.00");
                m.put("items", List.of(Map.of("no", 1, "dvNo", "DV-OPERATING-2026-00041", "date", "10/20/2026", "payee", "Sample Supplies Trading",
                        "particulars", "Bond paper (sample)", "amount", "3,330.00"), Map.of("no", 2, "dvNo", "DV-OPERATING-2026-00042", "date", "10/26/2026",
                        "payee", "Sample Supplies Trading", "particulars", "Toner (sample)", "amount", "5,550.00")));
                m.put("preparedBy", "Sample AP Clerk");
            }
        }
        return m;
    }

    private String name() {
        return users.find(currentUser.requireId()).map(UserDirectory.UserRef::displayName).orElse("");
    }

    private static UUID id(String ref) {
        try {
            return UUID.fromString(ref.trim());
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Document " + ref);
        }
    }
}
