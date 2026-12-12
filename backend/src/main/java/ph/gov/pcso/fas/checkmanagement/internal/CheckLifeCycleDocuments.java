package ph.gov.pcso.fas.checkmanagement.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Increment 110, TOR 15.7 and 15.12: the printed forms of the check life cycle, through PCSO's approved document templates
 * (versioned, each print logged as the original or a reprint): the list of stale checks as of a date, and each report of
 * checks disbursed. Both carry PCSO's heading, a form number, a certification and the signature blocks. Increment 131: the
 * layouts are FAS's own complete placeholder layouts, labelled "Placeholder layout" on the page, in force until PCSO
 * approves its own version of each template (see docs/evidence/tor-15/pcso-decisions.md, row 10).
 */
@Component
class CheckLifeCycleDocuments extends ReportDocuments {

    static final String STALE = "STALE_CHECKS_LIST";
    static final String DISBURSED = "CHECKS_DISBURSED_REPORT";
    static final String LAYOUT_STATUS = "Placeholder layout";
    static final String LAYOUT_NOTE = "FAS placeholder layout, in force until PCSO approves its own version of this template "
            + "(Administration > Document templates: propose a new version; another person approves it).";
    static final String STALE_FORM_NO = "FAS-CHK-S01";
    static final String DISBURSED_FORM_NO = "FAS-CHK-D01";

    private final CheckLifeCycleReports reports;
    private final CheckTagging tagging;
    private final BankAccountDirectory banks;
    private final BusinessClock clock;

    CheckLifeCycleDocuments(CheckLifeCycleReports reports, CheckTagging tagging, BankAccountDirectory banks, BusinessClock clock) {
        this.reports = reports;
        this.tagging = tagging;
        this.banks = banks;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report(STALE, "List of stale checks as of a date", "the as-of date; bank= a bank account code, fund= a fund (optional)",
                        List.of("layoutStatus", "layoutNote", "formNo", "asOf", "stalePeriod", "scope", "rows[bankAccount, checkNo, checkDate, releasedOn, dvNo, payee, amount, staleSince, "
                                + "daysOutstanding, tagging, journalNo]", "banks[bankAccount, count, amount]", "count", "total", "notYetTagged", "copyLabel",
                                "printedBy", "printedAt", "preparedBy", "preparedOn"),
                        this::stale),
                new Report(DISBURSED, "Report of checks disbursed", "the report's ID",
                        List.of("layoutStatus", "layoutNote", "formNo", "reportNo", "bankAccount", "bankName", "fundCluster", "periodFrom", "periodTo", "status",
                                "rows[checkNo, checkDate, dvNo, payee, amount, releasedOn, releasedTo]", "count", "total", "preparedBy", "preparedOn",
                                "receivedBy", "receivedOn", "remarks", "copyLabel", "printedBy", "printedAt"),
                        this::disbursed));
    }

    private Map<String, Object> stale(Request r) {
        var asOf = r.asOf();
        var code = r.param("bank");
        var bank = code == null ? null : banks.findByCode(code).orElseThrow(() -> new Errors.NotFound("Bank account " + code));
        var list = reports.stale(asOf, bank == null ? null : bank.publicId(), r.param("fund"));
        var rows = new ArrayList<Map<String, Object>>();
        for (var x : list.checks()) {
            rows.add(row("bankAccount", x.bankAccountCode(), "checkNo", x.checkNo(), "checkDate", date(x.checkDate()), "releasedOn",
                    x.releasedOn() == null ? "" : date(x.releasedOn()), "dvNo", text(x.dvNo()), "payee", text(x.payee()), "amount", amount(x.amount()),
                    "staleSince", x.staleSince() == null ? "" : date(x.staleSince()), "daysOutstanding", String.valueOf(x.daysOutstanding()),
                    "tagging", text(x.tagging()), "journalNo", text(x.journalNo())));
        }
        var totals = new ArrayList<Map<String, Object>>();
        for (var t : list.byBankAccount()) {
            totals.add(row("bankAccount", t.bankAccountCode(), "count", String.valueOf(t.checks()), "amount", amount(t.amount())));
        }
        var m = new HashMap<String, Object>();
        m.put("layoutStatus", LAYOUT_STATUS);
        m.put("layoutNote", LAYOUT_NOTE);
        m.put("formNo", STALE_FORM_NO);
        m.put("asOf", date(asOf));
        m.put("stalePeriod", list.stalePeriod() == null ? "not set" : list.stalePeriod());
        m.put("scope", (bank == null ? "All bank accounts" : "Bank account " + bank.code() + " · " + bank.bankName())
                + (r.param("fund") == null ? "" : " · fund " + r.param("fund")));
        m.put("rows", rows);
        m.put("banks", totals);
        m.put("count", String.valueOf(rows.size()));
        m.put("total", amount(list.total()));
        m.put("notYetTagged", amount(list.notYetTagged()));
        return m;
    }

    private Map<String, Object> disbursed(Request r) {
        var report = tagging.report(r.id("Report of checks disbursed"));
        var bank = banks.findByCode(report.bankAccountCode()).orElseThrow();
        var rows = new ArrayList<Map<String, Object>>();
        for (var c : report.checks()) {
            rows.add(row("checkNo", c.checkNo(), "checkDate", date(c.checkDate()), "dvNo", text(c.dvNo()), "payee", text(c.payee()),
                    "amount", amount(c.amount()), "releasedOn", c.releasedAt() == null ? "" : date(c.releasedAt().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate()),
                    "releasedTo", text(c.releasedTo())));
        }
        var m = new HashMap<String, Object>();
        m.put("layoutStatus", LAYOUT_STATUS);
        m.put("layoutNote", LAYOUT_NOTE);
        m.put("formNo", DISBURSED_FORM_NO);
        m.put("reportNo", report.reportNo());
        m.put("bankAccount", report.bankAccountCode());
        m.put("bankName", text(report.bankName()));
        m.put("fundCluster", bank.fundCode());
        m.put("periodFrom", date(report.periodFrom()));
        m.put("periodTo", date(report.periodTo()));
        m.put("status", words(report.status()));
        m.put("rows", rows);
        m.put("count", String.valueOf(report.checkCount()));
        m.put("total", amount(report.total()));
        m.put("preparedBy", text(report.preparedBy()));
        m.put("preparedOn", report.preparedAt() == null ? "" : date(report.preparedAt().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate()));
        var received = "RECEIVED".equals(report.status());
        m.put("receivedBy", received ? text(report.decidedBy()) : "");
        m.put("receivedOn", received && report.decidedAt() != null ? date(report.decidedAt().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate()) : "");
        m.put("remarks", text(report.remarks()));
        return m;
    }
}
