package ph.gov.pcso.fas.cashmanagement.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The COA cash records and report of TOR 10.1.14 printed on COA's own forms (GAM Vol. II), each for any period:
 * the Cash Receipts Record (App. 29, the Cash Receipts and Deposits Record), the Cash Disbursements Record (App. 40),
 * the Report of Cash Disbursements (App. 41) and the Petty Cash Fund Record (App. 50).
 */
@Component
class CashRecordDocuments extends ReportDocuments {

    private static final String BY = "; dimensionUnitId= (and dimensionAsOf=REPORT_DATE or CURRENT) for the offices under a sector, region, branch …";

    private final CashRecords records;
    private final CashReports reports;
    private final BusinessClock clock;

    CashRecordDocuments(CashRecords records, CashReports reports, BusinessClock clock) {
        this.records = records;
        this.reports = reports;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("CASH_RECEIPTS_RECORD", "Cash Receipts Record (CRRec)",
                        "a period (from:to); fund= to limit to a fund; cashier= the collecting officer's user ID" + BY,
                        List.of("period", "coverage", "fundCluster", "year", "accountableOfficer", "designation", "station",
                                "rows[date, reference, payor, uacs, nature, collection, deposit, undeposited]", "opening", "collected", "deposited", "closing",
                                "periodFrom", "periodTo", "copyLabel", "printedBy", "printedAt"),
                        this::receiptsRecord),
                new Report("CASH_DISBURSEMENTS_RECORD", "Cash Disbursements Record (CDRec)",
                        "a period (from:to); book= the petty cash fund code, or the cash account vouchers are paid from with fund=",
                        List.of("period", "fundCluster", "accountableOfficer", "designation", "station",
                                "rows[date, reference, payee, uacs, nature, received, paid, balance]", "opening", "received", "paid", "closing",
                                "periodFrom", "periodTo", "copyLabel", "printedBy", "printedAt"),
                        this::disbursementsRecord),
                new Report("REPORT_OF_CASH_DISBURSEMENTS", "Report of Cash Disbursements (RCDisb)", "a period (from:to); fund= to limit to a fund" + BY,
                        List.of("period", "coverage", "fundCluster", "reportNo", "rows[date, reference, orsNo, responsibilityCenter, payee, uacs, nature, amount]",
                                "total", "count", "copyLabel", "printedBy", "printedAt"),
                        this::reportOfDisbursements),
                new Report("PETTY_CASH_FUND_RECORD", "Petty Cash Fund Record (PCFRec)", "a period (from:to); fund= the petty cash fund code",
                        List.of("period", "fundName", "fundCluster", "custodian", "designation", "station",
                                "rows[date, reference, payee, nature, received, paid, balance]", "opening", "received", "paid", "closing", "imprest",
                                "byAccount[accountCode, vouchers, amount]", "periodFrom", "periodTo", "copyLabel", "printedBy", "printedAt"),
                        this::pettyCashRecord));
    }

    private static ReportingDimensions.By by(Request r) {
        return ReportingDimensions.By.of(r.param("dimensionUnitId"), r.param("dimensionAsOf"));
    }

    private Map<String, Object> receiptsRecord(Request r) {
        var p = r.period();
        UUID cashier = null;
        if (r.param("cashier") != null) {
            try {
                cashier = UUID.fromString(r.param("cashier"));
            } catch (IllegalArgumentException e) {
                throw new Errors.RuleViolation("INVALID_ID", "cashier= is the collecting officer's user ID");
            }
        }
        var rec = records.receiptsRecord(p[0], p[1], r.param("fund"), cashier, by(r));
        var rows = new ArrayList<Map<String, Object>>();
        var several = rec.officers().size() > 1;
        for (var o : rec.officers()) {
            if (several) {
                rows.add(row("date", "", "reference", "", "payor", o.accountableOfficer() + ": undeposited collections brought forward", "uacs", "", "nature", "",
                        "collection", "", "deposit", "", "undeposited", amount(o.opening())));
            } else {
                rows.add(row("date", date(p[0]), "reference", "", "payor", "Undeposited collections brought forward", "uacs", "", "nature", "",
                        "collection", "", "deposit", "", "undeposited", amount(o.opening())));
            }
            for (var x : o.rows()) {
                var cancelled = "CANCELLED".equals(x.status());
                rows.add(row("date", date(x.date()), "reference", x.reference(), "payor", text(x.payor()), "uacs", text(x.accountCodes()), "nature", text(x.nature()),
                        "collection", x.collection() == null ? "" : cancelled ? "Cancelled" : amount(x.collection()),
                        "deposit", x.deposit() == null ? "" : amount(x.deposit()), "undeposited", amount(x.undeposited())));
            }
        }
        var m = new HashMap<String, Object>();
        m.put("period", rec.coverage().isEmpty() ? periodLabel(p) : periodLabel(p) + " · " + rec.coverage());
        m.put("coverage", rec.coverage());
        m.put("fundCluster", rec.fundCode() == null ? "All funds" : rec.fundCode());
        m.put("year", String.valueOf(p[1].getYear()));
        m.put("accountableOfficer", rec.officers().size() == 1 ? rec.officers().get(0).accountableOfficer() : rec.officers().isEmpty() ? "" : "All collecting officers");
        m.put("designation", "Collecting Officer / Cashier");
        m.put("station", rec.coverage().isEmpty() ? "" : rec.coverage());
        m.put("rows", rows);
        m.put("opening", amount(rec.opening()));
        m.put("collected", amount(rec.collected()));
        m.put("deposited", amount(rec.deposited()));
        m.put("closing", amount(rec.closing()));
        m.put("periodFrom", date(p[0]));
        m.put("periodTo", date(p[1]));
        return m;
    }

    private Map<String, Object> disbursementsRecord(Request r) {
        var p = r.period();
        var book = r.param("book");
        if (book == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the book (book=): a petty cash fund code, or a cash account with fund=");
        }
        var m = new HashMap<String, Object>();
        var rows = new ArrayList<Map<String, Object>>();
        if (r.param("fund") == null) {
            var pc = records.pettyCashRecord(book, p[0], p[1]);
            rows.add(row("date", date(p[0]), "reference", "", "payee", "Balance brought forward", "uacs", "", "nature", "", "received", "", "paid", "",
                    "balance", amount(pc.opening())));
            for (var x : pc.rows()) {
                rows.add(row("date", date(x.date()), "reference", x.reference(), "payee", text(x.payee()), "uacs", text(x.accountCode()), "nature", text(x.nature()),
                        "received", x.received() == null ? "" : amount(x.received()), "paid", x.paid() == null ? "" : "CANCELLED".equals(x.status())
                                ? "Cancelled" : amount(x.paid()), "balance", amount(x.balance())));
            }
            m.put("fundCluster", pc.fundCluster());
            m.put("accountableOfficer", pc.custodian());
            m.put("designation", "Petty Cash Fund Custodian");
            m.put("station", pc.fundName());
            m.put("opening", amount(pc.opening()));
            m.put("received", amount(pc.received()));
            m.put("paid", amount(pc.paid()));
            m.put("closing", amount(pc.closing()));
        } else {
            var cb = records.cashBook(book, r.param("fund"), p[0], p[1]);
            rows.add(row("date", date(p[0]), "reference", "", "payee", "Balance brought forward (per books)", "uacs", "", "nature", "", "received", "", "paid", "",
                    "balance", amount(cb.opening())));
            for (var x : cb.rows()) {
                rows.add(row("date", date(x.date()), "reference", x.reference(), "payee", text(x.payee()), "uacs", text(x.accountCode()), "nature", text(x.nature()),
                        "received", x.received() == null ? "" : amount(x.received()), "paid", x.paid() == null ? "" : amount(x.paid()), "balance", amount(x.balance())));
            }
            m.put("fundCluster", cb.fundCode());
            m.put("accountableOfficer", "");
            m.put("designation", "Disbursing Officer");
            m.put("station", "Cash on hand " + cb.book());
            m.put("opening", amount(cb.opening()));
            m.put("received", amount(cb.received()));
            m.put("paid", amount(cb.paid()));
            m.put("closing", amount(cb.closing()));
        }
        m.put("period", periodLabel(p));
        m.put("rows", rows);
        m.put("periodFrom", date(p[0]));
        m.put("periodTo", date(p[1]));
        return m;
    }

    private Map<String, Object> reportOfDisbursements(Request r) {
        var p = r.period();
        var rec = reports.disbursementRecord(p[0], p[1], r.param("fund"), by(r));
        var counted = rec.rows().stream().filter(x -> !"CANCELLED".equals(x.status())).toList();
        var rows = counted.stream().map(x -> row("date", date(x.date()), "reference", x.reference(), "orsNo", "", "responsibilityCenter", text(x.officeCode()),
                "payee", text(x.payee()), "uacs", text(x.accountCode()), "nature", text(x.purpose()), "amount", amount(x.amount()))).toList();
        var m = new HashMap<String, Object>();
        m.put("period", rec.coverage().isEmpty() ? periodLabel(p) : periodLabel(p) + " · " + rec.coverage());
        m.put("coverage", rec.coverage());
        m.put("fundCluster", rec.fundCode() == null ? "All funds" : rec.fundCode());
        m.put("reportNo", "RCDisb-" + p[0].getYear() + "-" + String.format("%02d", p[0].getMonthValue()));
        m.put("rows", rows);
        m.put("total", amount(rec.total()));
        m.put("count", String.valueOf(rows.size()));
        return m;
    }

    private Map<String, Object> pettyCashRecord(Request r) {
        var p = r.period();
        var code = r.param("fund");
        if (code == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the petty cash fund code (fund=)");
        }
        var pc = records.pettyCashRecord(code, p[0], p[1]);
        var rows = new ArrayList<Map<String, Object>>();
        rows.add(row("date", date(p[0]), "reference", "", "payee", "Balance brought forward", "nature", "", "received", "", "paid", "", "balance", amount(pc.opening())));
        for (var x : pc.rows()) {
            rows.add(row("date", date(x.date()), "reference", x.reference(), "payee", text(x.payee()), "nature", text(x.nature()),
                    "received", x.received() == null ? "" : amount(x.received()),
                    "paid", x.paid() == null ? "" : "CANCELLED".equals(x.status()) ? "Cancelled" : amount(x.paid()), "balance", amount(x.balance())));
        }
        var m = new HashMap<String, Object>();
        m.put("period", periodLabel(p));
        m.put("fundName", pc.fundName());
        m.put("fundCluster", pc.fundCluster());
        m.put("custodian", pc.custodian());
        m.put("designation", "Petty Cash Fund Custodian");
        m.put("station", pc.fundName());
        m.put("rows", rows);
        m.put("opening", amount(pc.opening()));
        m.put("received", amount(pc.received()));
        m.put("paid", amount(pc.paid()));
        m.put("closing", amount(pc.closing()));
        m.put("imprest", amount(pc.imprest()));
        m.put("byAccount", pc.byAccount().stream().map(a -> row("accountCode", a.accountCode(), "vouchers", String.valueOf(a.vouchers()), "amount",
                amount(a.amount()))).toList());
        m.put("periodFrom", date(p[0]));
        m.put("periodTo", date(p[1]));
        return m;
    }
}
