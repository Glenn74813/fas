package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * The disbursement voucher printed together with its check (TOR 13.17): the voucher's details with every supplier billing
 * it pays (invoice number, date and amount, with the date PCSO received it), its charges and taxes withheld, the source
 * of funds (BURS number), and then the check itself on the bank's form with its signatories, in one print run.
 */
@Component
class CheckVoucherDocuments extends ReportDocuments {

    static final String TYPE = "DV_WITH_CHECK";

    private final JdbcClient jdbc;
    private final CheckRepository checks;
    private final BankAccountDirectory banks;
    private final SupplierDirectory suppliers;
    private final ChartApi chart;
    private final UserDirectory users;
    private final AccessGuard access;
    private final BusinessClock clock;

    CheckVoucherDocuments(JdbcClient jdbc, CheckRepository checks, BankAccountDirectory banks, SupplierDirectory suppliers, ChartApi chart,
            UserDirectory users, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.checks = checks;
        this.banks = banks;
        this.suppliers = suppliers;
        this.chart = chart;
        this.users = users;
        this.access = access;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report(TYPE, "Disbursement voucher with its check (DV details, supplier billings and the check)",
                "the check's ID, or dv:<the voucher's ID> for its current check",
                List.of("dvNo", "dvDate", "fundCluster", "payee", "tin", "address", "particulars", "responsibilityCenter", "orsBursNo", "grossAmount",
                        "taxAmount", "penaltyAmount", "netAmount", "netInWords", "billings[no, invoiceNo, invoiceDate, receivedDate, description, amount]",
                        "billingCount", "billingTotal", "charges[accountCode, accountTitle, amount]", "taxes[taxCode, description, amount]", "checkNo",
                        "checkDate", "checkPayee", "checkAmount", "checkAmountInWords", "bankName", "bankAccount", "checkStatus", "isVoid", "countersignedBy",
                        "signedBy", "thirdSignedBy", "hasThird", "copyLabel", "printedBy", "printedAt", "barcodeImage", "checkBarcodeImage"),
                this::fill));
    }

    private record Dv(long id, UUID publicId, String dvNo, LocalDate dvDate, String fundCode, long supplierId, String payee, String particulars, String officeCode,
            BigDecimal gross, BigDecimal tax, BigDecimal penalty, BigDecimal net) {
    }

    private Map<String, Object> fill(Request r) {
        if (access.scopeOf(CheckService.READ).isEmpty() && access.scopeOf("ap:dv:read").isEmpty()) {
            throw new Errors.Forbidden("You may not print vouchers and checks");
        }
        Check c;
        if (r.ref().startsWith("dv:")) {
            UUID dvId;
            try {
                dvId = UUID.fromString(r.ref().substring(3));
            } catch (IllegalArgumentException e) {
                throw new Errors.NotFound("Voucher");
            }
            var id = jdbc.sql("""
                    SELECT TOP 1 c.public_id FROM chk.[check] c JOIN ap.disbursement_voucher d ON d.id = c.dv_id
                    WHERE d.public_id = :dv AND c.status <> 'CANCELLED' ORDER BY c.id DESC""").param("dv", dvId).query(UUID.class).optional()
                    .orElseThrow(() -> new Errors.RuleViolation("NO_CHECK", "This voucher has no check yet: prepare its check first"));
            c = checks.findByPublicId(id).orElseThrow();
        } else {
            c = checks.findByPublicId(r.id("Check")).orElseThrow(() -> new Errors.NotFound("Check"));
        }
        // Inc 164: the check's account office (check readers) or the voucher's office (voucher readers)
        var bankRef = banks.findById(c.getBankAccountId()).orElseThrow();
        var dvOffice = jdbc.sql("SELECT org_unit_id FROM ap.disbursement_voucher WHERE id = :id").param("id", c.getDvId()).query(Long.class).single();
        var dvFund = jdbc.sql("SELECT fund_code FROM ap.disbursement_voucher WHERE id = :id").param("id", c.getDvId()).query(String.class).single();
        if (!access.can(CheckService.READ, AccessGuard.Scope.of(bankRef.orgUnitId(), bankRef.fundCode()))
                && !access.can("ap:dv:read", AccessGuard.Scope.of(dvOffice, dvFund))) {
            throw access.outOfScope(access.scopeOf(CheckService.READ).isEmpty() ? "ap:dv:read" : CheckService.READ, r.ref().startsWith("dv:") ? "Voucher" : "Check");
        }
        var dv = jdbc.sql("""
                SELECT d.id, d.public_id, d.dv_no, d.dv_date, d.fund_code, d.supplier_id, d.payee_name, d.particulars, u.code, d.gross_amount, d.tax_amount,
                       d.penalty_amount, d.net_amount
                FROM ap.disbursement_voucher d JOIN org.org_unit u ON u.id = d.org_unit_id WHERE d.id = :id""").param("id", c.getDvId())
                .query((rs, n) -> new Dv(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                        rs.getLong(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getBigDecimal(12),
                        rs.getBigDecimal(13)))
                .single();
        var s = suppliers.findAsOf(dv.supplierId(), dv.dvDate()).orElse(null);
        var m = new HashMap<String, Object>();
        m.put("dvNo", text(dv.dvNo()));
        m.put("barcodeImage", ph.gov.pcso.fas.shared.reference.Barcodes.code128(dv.dvNo())); // Code 128 of the voucher and the check numbers (Increment 150)
        m.put("dvDate", date(dv.dvDate()));
        m.put("fundCluster", dv.fundCode());
        m.put("payee", dv.payee());
        m.put("tin", s == null || s.tin() == null ? "" : s.tin());
        m.put("address", s == null || s.address() == null ? "" : s.address());
        m.put("particulars", text(dv.particulars()));
        m.put("responsibilityCenter", dv.officeCode());
        m.put("orsBursNo", jdbc.sql("SELECT obligation_no FROM ap.dv_funding WHERE dv_id = :dv").param("dv", dv.id()).query(String.class).optional()
                .map(ReportDocuments::text).orElse(""));
        m.put("grossAmount", amount(dv.gross()));
        m.put("taxAmount", amount(dv.tax()));
        m.put("penaltyAmount", dv.penalty() == null || dv.penalty().signum() == 0 ? "" : amount(dv.penalty()));
        m.put("netAmount", amount(dv.net()));
        m.put("netInWords", DocumentFormat.pesosInWords(dv.net()));
        var billings = new ArrayList<Map<String, Object>>();
        var total = BigDecimal.ZERO;
        for (var b : jdbc.sql("SELECT invoice_no, invoice_date, received_date, description, amount FROM ap.dv_billing WHERE dv_id = :dv ORDER BY id")
                .param("dv", dv.id()).query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class),
                        rs.getString(4), rs.getBigDecimal(5)}).list()) {
            billings.add(row("no", billings.size() + 1, "invoiceNo", b[0], "invoiceDate", date((LocalDate) b[1]), "receivedDate",
                    b[2] == null ? "" : date((LocalDate) b[2]), "description", text(b[3]), "amount", amount((BigDecimal) b[4])));
            total = total.add((BigDecimal) b[4]);
        }
        m.put("billings", billings);
        m.put("billingCount", billings.size());
        m.put("billingTotal", amount(total));
        m.put("charges", jdbc.sql("SELECT account_code, description, amount FROM ap.dv_line WHERE dv_id = :dv ORDER BY line_no").param("dv", dv.id())
                .query((rs, n) -> row("accountCode", rs.getString(1), "accountTitle", chart.account(rs.getString(1), dv.dvDate())
                        .map(ChartApi.AccountRef::name).orElse(text(rs.getString(2))), "amount", amount(rs.getBigDecimal(3)))).list());
        m.put("taxes", jdbc.sql("SELECT tax_code, description, amount FROM ap.dv_tax WHERE dv_id = :dv ORDER BY id").param("dv", dv.id())
                .query((rs, n) -> row("taxCode", rs.getString(1), "description", rs.getString(2), "amount", amount(rs.getBigDecimal(3)))).list());
        var bank = banks.findById(c.getBankAccountId()).orElseThrow();
        var shown = c.getFcAmount() != null && bank.foreign() ? c.getFcAmount() : c.getAmount();
        m.put("checkNo", c.getCheckNo());
        m.put("checkBarcodeImage", ph.gov.pcso.fas.shared.reference.Barcodes.code128(c.getCheckNo()));
        m.put("checkDate", date(c.getCheckDate()));
        m.put("checkPayee", c.getPayeeName());
        m.put("checkAmount", (bank.foreign() ? bank.currency() + " " : "") + amount(shown));
        m.put("checkAmountInWords", bank.foreign() ? "" : DocumentFormat.pesosInWords(shown));
        m.put("bankName", bank.bankName());
        m.put("bankAccount", bank.code());
        m.put("checkStatus", words(c.getStatus().name()));
        m.put("isVoid", c.getStatus() == Check.Status.CANCELLED || c.getStatus() == Check.Status.CANCEL_PENDING);
        m.put("countersignedBy", name(c.getSigned1By()));
        m.put("signedBy", name(c.getSigned2By()));
        m.put("thirdSignedBy", name(c.getSigned3By()));
        m.put("hasThird", c.getSigned3By() != null);
        m.put(DOCUMENT_DATE, dv.dvDate());
        return trail(m, List.of("AP_DV"), dv.publicId(), dv.dvNo());
    }

    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of("AP_DV", "ap:dv:read");
    }

    private String name(Long id) {
        return id == null ? "" : users.find(id).map(UserDirectory.UserRef::displayName).orElse("");
    }
}
