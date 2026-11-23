package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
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
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The COA check reports printed through PCSO's approved templates (GAM Vol. II): the Report of Checks Issued (App.
 * 35) of a bank account for a period, and the Report of Accountability for Accountable Forms (App. 67) for the check
 * booklets: per booklet, what was on hand at the start, issued in the period and left at the end.
 */
@Component
class CheckDocuments extends ReportDocuments {

    private final TreasuryReports treasury;
    private final BankAccountDirectory banks;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;

    CheckDocuments(TreasuryReports treasury, BankAccountDirectory banks, JdbcClient jdbc, AccessGuard access, BusinessClock clock) {
        this.treasury = treasury;
        this.banks = banks;
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("REPORT_OF_CHECKS_ISSUED", "Report of Checks Issued (RCI)", "a period (from:to); bank= the bank account code",
                        List.of("period", "reportNo", "bankAccount", "bankName", "fundCluster", "rows[date, checkNo, dvNo, payee, particulars, amount, status]",
                                "total", "count", "cancelled", "copyLabel", "printedBy", "printedAt"),
                        this::checksIssued),
                new Report("ACCOUNTABLE_FORMS", "Report of Accountability for Accountable Forms (RAAF)", "a period (from:to): the check booklets",
                        List.of("period", "rows[bankAccount, form, beginningFrom, beginningTo, beginningQty, receivedFrom, receivedTo, receivedQty, issuedFrom, issuedTo, issuedQty, endingFrom, endingTo, endingQty]",
                                "copyLabel", "printedBy", "printedAt"),
                        this::accountableForms));
    }

    private Map<String, Object> checksIssued(Request r) {
        var p = r.period();
        var code = r.param("bank");
        if (code == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the bank account code (bank=)");
        }
        var bank = banks.findByCode(code).orElseThrow(() -> new Errors.NotFound("Bank account " + code));
        var rec = treasury.checkDisbursementRecord(bank.publicId(), p[0], p[1]);
        var rows = rec.rows().stream().map(x -> row("date", date(x.checkDate()), "checkNo", x.checkNo(), "dvNo", x.dvNo(), "payee", x.payee(),
                "particulars", x.particulars(), "amount", "CANCELLED".equals(x.status()) ? "Cancelled" : amount(x.amount()), "status", words(x.status()))).toList();
        var m = new HashMap<String, Object>();
        m.put("period", periodLabel(p));
        m.put("reportNo", bank.code() + "-" + p[0].getYear() + "-" + String.format("%02d", p[0].getMonthValue()));
        m.put("bankAccount", bank.code());
        m.put("bankName", bank.bankName());
        m.put("fundCluster", bank.fundCode());
        m.put("rows", rows);
        m.put("total", amount(rec.total()));
        m.put("count", String.valueOf(rows.size() - rec.cancelled()));
        m.put("cancelled", String.valueOf(rec.cancelled()));
        return m;
    }

    /** Per booklet: numbers still unused at the start, received (registered) in the period, issued in the period, and unused at the end. */
    private Map<String, Object> accountableForms(Request r) {
        access.require(CheckService.READ);
        var p = r.period();
        var booklets = jdbc.sql("""
                SELECT k.id, b.code, k.first_no, k.last_no, CAST(k.created_at AS DATE) FROM chk.check_booklet k JOIN cash.bank_account b ON b.id = k.bank_account_id
                WHERE CAST(k.created_at AS DATE) <= :to ORDER BY b.code, k.first_no""").param("to", p[1])
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getObject(5, LocalDate.class)}).list();
        var rows = new ArrayList<Map<String, Object>>();
        for (var b : booklets) {
            long first = (long) b[2];
            long last = (long) b[3];
            var registered = (LocalDate) b[4];
            var used = jdbc.sql("""
                    SELECT CAST(c.check_no AS BIGINT) n, c.check_date FROM chk.[check] c JOIN chk.check_booklet k ON k.bank_account_id = c.bank_account_id
                    WHERE k.id = :k AND TRY_CAST(c.check_no AS BIGINT) BETWEEN k.first_no AND k.last_no AND c.check_date <= :to ORDER BY n""")
                    .param("k", b[0]).param("to", p[1]).query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, LocalDate.class)}).list();
            var before = used.stream().filter(u -> ((LocalDate) u[1]).isBefore(p[0])).map(u -> (long) u[0]).toList();
            var during = used.stream().filter(u -> !((LocalDate) u[1]).isBefore(p[0])).map(u -> (long) u[0]).toList();
            var receivedNow = !registered.isBefore(p[0]);
            long startNext = before.isEmpty() ? first : before.get(before.size() - 1) + 1;
            long endNext = used.isEmpty() ? first : (long) used.get(used.size() - 1)[0] + 1;
            long beginningQty = receivedNow ? 0 : Math.max(0, last - startNext + 1);
            long endingQty = Math.max(0, last - endNext + 1);
            rows.add(row("bankAccount", b[1], "form", "Checks",
                    "beginningFrom", receivedNow || beginningQty == 0 ? "" : String.valueOf(startNext), "beginningTo", receivedNow || beginningQty == 0 ? "" : String.valueOf(last),
                    "beginningQty", String.valueOf(beginningQty),
                    "receivedFrom", receivedNow ? String.valueOf(first) : "", "receivedTo", receivedNow ? String.valueOf(last) : "",
                    "receivedQty", receivedNow ? String.valueOf(last - first + 1) : "0",
                    "issuedFrom", during.isEmpty() ? "" : String.valueOf(during.get(0)), "issuedTo", during.isEmpty() ? "" : String.valueOf(during.get(during.size() - 1)),
                    "issuedQty", String.valueOf(during.size()),
                    "endingFrom", endingQty == 0 ? "" : String.valueOf(endNext), "endingTo", endingQty == 0 ? "" : String.valueOf(last), "endingQty", String.valueOf(endingQty)));
        }
        var m = new HashMap<String, Object>();
        m.put("period", periodLabel(p));
        m.put("rows", rows);
        return m;
    }

}
