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
                        "printedAt", "foreignCurrency", "barcodeImage")),
                new DocumentType(CONFIRMATION, "Supplier confirmation letter", "the letter's ID (or a supplier's ID for a preview; params: asOf YYYY-MM-DD)",
                        List.of("letterNo", "letterDate", "asOf", "supplierName", "supplierCode", "tin", "address", "balance", "balancePerBooks",
                                "openItemsTotal", "difference", "hasDifference", "items[kind, dvNo, docNo, date, dueDate, particulars, amount]", "hasItems",
                                "replyInstructions", "onlineLink", "hasOnlineLink", "qrImage", "secondRequest", "preparedBy"))
                        .withPlaceholder("documents/placeholders/SUPPLIER_CONFIRMATION.html"),
                new DocumentType(TRANSMITTAL, "Transmittal slip", "the transmittal slip's ID (or voucher IDs separated by commas; params: to, purpose)",
                        List.of("transmittalNo", "slipDate", "from", "to", "purpose", "remarks", "count", "attachments", "total", "totalInWords",
                                "items[no, dvNo, date, fund, payee, particulars, amount, attachments, remarks]", "preparedBy", "preparedOn", "receivedBy",
                                "receivedOn", "isReceived")));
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
        // TOR 12.8: the payee's TIN and address as they stood on the voucher's date
        var s = v.supplierId() == null ? null : suppliers.findAsOf(v.supplierId(), v.dvDate()).orElse(null);
        var m = new HashMap<String, Object>();
        m.put("dvNo", v.dvNo() == null ? "(not yet numbered — " + v.status().toLowerCase().replace('_', ' ') + ")" : v.dvNo());
        m.put("date", DocumentFormat.date(v.dvDate()));
        m.put("fundCluster", v.fundCode());
        // the number as a Code 128 barcode, scanned at the payables screens to open the voucher (TOR 11.10)
        m.put("barcodeImage", v.dvNo() == null ? "" : ApScanService.barcode(v.dvNo()));
        m.put("payee", v.payeeName());
        m.put("tin", s == null || s.tin() == null ? "" : s.tin());
        m.put("address", s == null || s.address() == null ? "" : s.address());
        // a foreign-currency voucher states its currency, foreign amounts and the rate in the particulars (TOR 1.14)
        var f = v.foreign();
        var foreign = f == null ? "" : "In " + f.currency() + ": gross " + f.currency() + " " + DocumentFormat.amount(f.gross()) + ", net payable "
                + f.currency() + " " + DocumentFormat.amount(f.net()) + ", booked at ₱" + VoucherService.plain(f.rate()).toPlainString() + " per "
                + f.currency() + (f.rateReason() == null ? " (approved rate of " + DocumentFormat.date(f.rateDate()) + ")" : " (" + f.rateReason() + ")");
        m.put("foreignCurrency", foreign);
        m.put("particulars", foreign.isEmpty() ? v.particulars() : v.particulars() + "\n" + foreign);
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
        // the BURS number the AP clerk recorded with the voucher's source of funds (TOR 13.6, increment 89)
        m.put("orsBursNo", processing == null ? "" : processing.obligationNoOf(id));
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

    private SupplierConfirmations confirmations;

    @org.springframework.beans.factory.annotation.Autowired
    void setIncrement90(SupplierConfirmations confirmations) {
        this.confirmations = confirmations;
    }

    /** TOR 14.3 (increment 90): a numbered letter with the balance per books, or a preview for a supplier. */
    private Map<String, Object> confirmation(UUID ref, String asOfParam) {
        return confirmations.printData(ref, asOfParam, name());
    }

    /** The letter before increment 90 (approved unpaid vouchers only); kept for reference, not used. */
    @SuppressWarnings("unused")
    private Map<String, Object> confirmationOfVouchers(UUID supplierId, String asOfParam) {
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

    private PaymentProcessing processing;
    private TransmittalService transmittals;

    @org.springframework.beans.factory.annotation.Autowired
    void setIncrement89(PaymentProcessing processing, TransmittalService transmittals) {
        this.processing = processing;
        this.transmittals = transmittals;
    }

    /** A recorded transmittal slip (TOR 13.15, increment 89): number, offices, vouchers with attachments, receipt. */
    private Map<String, Object> recordedSlip(UUID slipId) {
        var t = transmittals.get(slipId);
        var m = new HashMap<String, Object>();
        m.put("transmittalNo", t.transmittalNo());
        m.put("slipDate", DocumentFormat.date(t.slipDate()));
        m.put("from", t.fromOffice());
        m.put("to", t.toOffice());
        m.put("purpose", t.purpose());
        m.put("remarks", t.remarks() == null ? "" : t.remarks());
        m.put("count", t.count());
        m.put("attachments", t.attachments());
        m.put("total", DocumentFormat.amount(t.total()));
        m.put("totalInWords", DocumentFormat.pesosInWords(t.total()));
        m.put("items", t.items().stream().map(i -> Map.<String, Object>of("no", i.no(), "dvNo", i.dvNo(), "date", DocumentFormat.date(i.dvDate()), "fund",
                i.fundCode(), "payee", i.payee(), "particulars", i.particulars(), "amount", DocumentFormat.amount(i.amount()), "attachments",
                i.attachments(), "remarks", i.remarks() == null ? "" : i.remarks())).toList());
        m.put("preparedBy", t.preparedBy() == null ? "" : t.preparedBy());
        m.put("preparedOn", DocumentFormat.date(t.preparedAt().atZone(java.time.ZoneId.of("Asia/Manila")).toLocalDate()));
        m.put("receivedBy", t.receivedBy() == null ? "" : t.receivedBy());
        m.put("receivedOn", t.receivedAt() == null ? "" : DocumentFormat.date(t.receivedAt().atZone(java.time.ZoneId.of("Asia/Manila")).toLocalDate()));
        m.put("isReceived", t.receivedAt() != null);
        m.put(DOCUMENT_DATE, t.slipDate());
        return m;
    }

    private Map<String, Object> transmittal(String ref, Map<String, String> params) {
        if (transmittals != null && !ref.contains(",")) {
            var slip = transmittals.find(ref.trim());
            if (slip.isPresent()) {
                return recordedSlip(slip.get());
            }
        }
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
                m.put("letterNo", "CL-2026-00001");
                m.put("balance", "9,880.00");
                m.put("balancePerBooks", "9,880.00");
                m.put("openItemsTotal", "8,880.00");
                m.put("difference", "1,000.00");
                m.put("hasDifference", true);
                m.put("items", List.of(Map.of("kind", "Disbursement voucher", "dvNo", "DV-OPERATING-2026-00041", "docNo", "DV-OPERATING-2026-00041", "date",
                        "09/15/2026", "dueDate", "10/15/2026", "particulars", "Bond paper (sample)", "amount", "3,330.00"),
                        Map.of("kind", "Invoice", "dvNo", "SI-0042", "docNo", "SI-0042", "date", "09/28/2026", "dueDate", "10/28/2026", "particulars",
                                "Toner (sample)", "amount", "5,550.00")));
                m.put("hasItems", true);
                m.put("replyInstructions", SupplierConfirmations.REPLY_INSTRUCTIONS);
                m.put("onlineLink", "https://fas.example/supplier-confirmation/sample");
                m.put("hasOnlineLink", true);
                m.put("qrImage", "");
                m.put("secondRequest", "");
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
