package ph.gov.pcso.fas.checkmanagement.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The check documents of TOR 10.1.6 and 10.1.14(14): the Checks and Advices to Debit Account Disbursements Record of a
 * bank account (GAM Vol. II App. 34) for any period, on COA's form, and the check itself as printed on the bank's check
 * form, with the names of the two (or three) signatories in the order they signed.
 */
@Component
class CheckRecordDocuments extends ReportDocuments {

    private final CheckStatusReports reports;
    private final CheckRepository checks;
    private final BankAccountDirectory banks;
    private final UserDirectory users;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final JdbcClient jdbc;

    /** Increment 93: the print guard and alignment sample (TOR 15.19). */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private CheckPrinting printing;

    CheckRecordDocuments(CheckStatusReports reports, CheckRepository checks, BankAccountDirectory banks, UserDirectory users, AccessGuard access,
            BusinessClock clock, JdbcClient jdbc) {
        this.reports = reports;
        this.checks = checks;
        this.banks = banks;
        this.users = users;
        this.access = access;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    /** Increment 132: the CHECK prints in the placeholder layout CS-BLK-01 (blank stock, MICR line) until PCSO approves its own template. */
    static final String CHECK_PLACEHOLDER = "documents/placeholders/CHECK.html";

    @Override
    public List<DocumentType> documentTypes() {
        return super.documentTypes().stream().map(t -> "CHECK".equals(t.code())
                ? new DocumentType(t.code(), t.name(), t.refHint(), withMicr(t.fields()), CHECK_PLACEHOLDER) : t).toList();
    }

    private static List<String> withMicr(List<String> fields) {
        var out = new ArrayList<>(fields);
        out.addAll(List.of("micrLine", "micrBrstn", "micrPlaceholder"));
        return out;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("CHECK_DISBURSEMENTS_RECORD", "Checks and ADA Disbursements Record (CkADADRec)", "a period (from:to); bank= the bank account code",
                        List.of("period", "fundCluster", "bankAccount", "bankName", "accountableOfficer", "designation", "station",
                                "rows[dvNo, dvDate, checkNo, adaNo, checkDate, releasedOn, payee, uacs, nature, deposit, check, ada, balance]",
                                "opening", "deposits", "checks", "adas", "closing", "periodFrom", "periodTo", "copyLabel", "printedBy", "printedAt"),
                        this::checkAdaRecord),
                new Report("CHECK", "Check (printed on the bank's check form)", "the check's ID",
                        List.of("checkNo", "checkDate", "payee", "amount", "amountInWords", "bankName", "bankAccount", "fundCluster", "dvNo", "particulars",
                                "status", "isVoid", "countersignedBy", "countersignedOn", "signedBy", "signedOn", "thirdSignedBy", "thirdSignedOn", "hasThird",
                                "preparedBy", "preparedOn", "copyLabel", "printedBy", "printedAt", "barcodeImage"),
                        this::check));
    }

    private Map<String, Object> checkAdaRecord(Request r) {
        var p = r.period();
        var code = r.param("bank");
        if (code == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the bank account code (bank=)");
        }
        var bank = banks.findByCode(code).orElseThrow(() -> new Errors.NotFound("Bank account " + code));
        var rec = reports.checkAdaRecord(bank.publicId(), p[0], p[1]);
        var rows = new ArrayList<Map<String, Object>>();
        rows.add(row("dvNo", "", "dvDate", date(p[0]), "checkNo", "", "adaNo", "", "checkDate", "", "releasedOn", "", "payee", "Balance brought forward",
                "uacs", "", "nature", "", "deposit", "", "check", "", "ada", "", "balance", amount(rec.opening())));
        for (var x : rec.rows()) {
            var ada = x.ada() != null;
            rows.add(row("dvNo", text(x.dvNo()), "dvDate", x.dvDate() == null ? date(x.date()) : date(x.dvDate()), "checkNo", text(x.checkNo()),
                    "adaNo", ada && x.checkNo() == null ? text(x.dvNo()) : "", "checkDate", x.checkDate() == null ? "" : date(x.checkDate()),
                    "releasedOn", x.releasedOn() == null ? "" : date(x.releasedOn()), "payee", text(x.payee()), "uacs", "",
                    "nature", text(x.nature()) + ("CANCELLED".equals(x.status()) ? " (cancelled)" : ""),
                    "deposit", x.deposit() == null ? "" : amount(x.deposit()), "check", x.check() == null ? "" : "CANCELLED".equals(x.status()) ? "Cancelled"
                            : amount(x.check()),
                    "ada", x.ada() == null ? "" : amount(x.ada()), "balance", amount(x.balance())));
        }
        var m = new HashMap<String, Object>();
        m.put("period", periodLabel(p));
        m.put("fundCluster", rec.fundCode());
        m.put("bankAccount", rec.bankAccountCode());
        m.put("bankName", rec.bankName());
        m.put("accountableOfficer", "");
        m.put("designation", "Disbursing Officer");
        m.put("station", "");
        m.put("rows", rows);
        m.put("opening", amount(rec.opening()));
        m.put("deposits", amount(rec.deposits()));
        m.put("checks", amount(rec.checks()));
        m.put("adas", amount(rec.adas()));
        m.put("closing", amount(rec.closing()));
        m.put("periodFrom", date(p[0]));
        m.put("periodTo", date(p[1]));
        return m;
    }

    /** The check with its signatories (TOR 10.1.6): countersignature and principal signature, and the third above the band. */
    private Map<String, Object> check(Request r) {
        access.requireAny(CheckService.READ);
        if (r.ref() != null && r.ref().startsWith(CheckPrinting.ALIGNMENT)) { // increment 93: alignment test on the check stock (TOR 15.19)
            return printing.alignmentSample(r.ref());
        }
        var c = checks.findByPublicId(r.id("Check")).orElseThrow(() -> new Errors.NotFound("Check"));
        var bank = banks.findById(c.getBankAccountId()).orElseThrow();
        access.requireRecord(CheckService.READ, bank.orgUnitId(), bank.fundCode(), "Check"); // Inc 164
        printing.beforePrint(c); // increment 93: manual checks are not printed; a reprint needs approval (TOR 15.19)
        var dv = jdbc.sql("SELECT dv_no, particulars FROM ap.disbursement_voucher WHERE id = :id").param("id", c.getDvId())
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).single();
        var m = new HashMap<String, Object>();
        m.put("checkNo", c.getCheckNo());
        // the check number as a Code 128 barcode on the check's stub; the scan field opens the check (Increment 150)
        m.put("barcodeImage", ph.gov.pcso.fas.shared.reference.Barcodes.code128(c.getCheckNo()));
        m.put("checkDate", date(c.getCheckDate()));
        m.put("payee", c.getPayeeName());
        var shown = c.getFcAmount() != null && bank.foreign() ? c.getFcAmount() : c.getAmount();
        m.put("amount", (bank.foreign() ? bank.currency() + " " : "") + amount(shown));
        m.put("amountInWords", bank.foreign() ? "" : ph.gov.pcso.fas.documents.DocumentFormat.pesosInWords(shown));
        m.put("bankName", bank.bankName());
        m.put("bankAccount", bank.code());
        m.put("fundCluster", bank.fundCode());
        m.put("dvNo", dv[0]);
        m.put("particulars", text(dv[1]));
        m.put("status", words(c.getStatus().name()));
        m.put("isVoid", c.getStatus() == Check.Status.CANCELLED || c.getStatus() == Check.Status.CANCEL_PENDING);
        m.put("countersignedBy", name(c.getSigned1By()));
        m.put("countersignedOn", c.getSigned1At() == null ? "" : date(c.getSigned1At().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate()));
        m.put("signedBy", name(c.getSigned2By()));
        m.put("signedOn", c.getSigned2At() == null ? "" : date(c.getSigned2At().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate()));
        m.put("thirdSignedBy", name(c.getSigned3By()));
        m.put("thirdSignedOn", c.getSigned3At() == null ? "" : date(c.getSigned3At().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate()));
        m.put("hasThird", c.getSigned3By() != null);
        m.put("preparedBy", name(c.getPreparedBy()));
        m.put("preparedOn", date(c.getPreparedAt().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate()));
        printing.putMicr(m, c.getCheckNo(), bank.code(), bank.accountNumber()); // increment 132: blank stock MICR line
        m.put(ph.gov.pcso.fas.documents.DocumentDataSource.PRINT_OFFSET, printing.printOffset(c.getBankAccountId())); // increment 111: TOR 15.19
        return m;
    }

    private String name(Long id) {
        return id == null ? "" : users.find(id).map(UserDirectory.UserRef::displayName).orElse("");
    }
}
