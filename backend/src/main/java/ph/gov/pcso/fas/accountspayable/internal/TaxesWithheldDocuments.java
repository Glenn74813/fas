package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The schedule of taxes withheld due to the BIR: what was withheld from the vouchers paid in each month, per tax, with
 * the date it is due (the day of the following month PCSO sets in {@code ap.withholding-remittance-day}, blank until
 * set), for the remittance returns and for the COA auditor's check of remittances.
 */
@Component
class TaxesWithheldDocuments extends ReportDocuments {

    static final String DUE_DAY_KEY = "ap.withholding-remittance-day";

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final ConfigLookup config;
    private final BusinessClock clock;

    TaxesWithheldDocuments(JdbcClient jdbc, AccessGuard access, ConfigLookup config, BusinessClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.config = config;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report("TAXES_WITHHELD_SCHEDULE", "Schedule of taxes withheld due to the BIR", "a period, from:to (e.g. 2026-01-01:2026-11-30)",
                List.of("periodLabel", "rows[month, taxCode, description, vouchers, base, amount, dueDate, isTotal]", "total", "copyLabel", "printedBy", "printedAt"),
                this::schedule));
    }

    private Map<String, Object> schedule(Request r) {
        var f = OfficeFilter.of(access.requireAny("ap:dv:read"), "d.org_unit_id", "d.fund_code", "sc"); // the user's offices' vouchers (Inc 165)
        var p = r.period();
        var rows = jdbc.sql("""
                SELECT YEAR(d.paid_at), MONTH(d.paid_at), t.tax_code, MAX(t.description), COUNT(DISTINCT d.id), SUM(t.base_amount), SUM(t.amount)
                FROM ap.dv_tax t JOIN ap.disbursement_voucher d ON d.id = t.dv_id
                WHERE d.status = 'PAID' AND CAST(d.paid_at AS DATE) BETWEEN :from AND :to AND t.amount > 0 AND {office}
                GROUP BY YEAR(d.paid_at), MONTH(d.paid_at), t.tax_code ORDER BY 1, 2, 3""".replace("{office}", f.sql())).params(f.params()).param("from", p[0]).param("to", p[1])
                .query((rs, n) -> new Object[] {YearMonth.of(rs.getInt(1), rs.getInt(2)), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getBigDecimal(6),
                    rs.getBigDecimal(7)}).list();
        var out = new ArrayList<Map<String, Object>>();
        var total = BigDecimal.ZERO;
        YearMonth month = null;
        var monthTotal = BigDecimal.ZERO;
        for (var x : rows) {
            var ym = (YearMonth) x[0];
            if (month != null && !month.equals(ym)) {
                out.add(totalRow(month, monthTotal));
                monthTotal = BigDecimal.ZERO;
            }
            month = ym;
            var amount = (BigDecimal) x[5];
            monthTotal = monthTotal.add(amount);
            total = total.add(amount);
            out.add(row("month", label(ym), "taxCode", x[1], "description", x[2], "vouchers", String.valueOf(x[3]), "base", amount((BigDecimal) x[4]),
                    "amount", amount(amount), "dueDate", due(ym), "isTotal", false));
        }
        if (month != null) {
            out.add(totalRow(month, monthTotal));
        }
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("rows", out);
        m.put("total", amount(total));
        return m;
    }

    private Map<String, Object> totalRow(YearMonth month, BigDecimal amount) {
        return row("month", label(month), "taxCode", "", "description", "Total due for the month", "vouchers", "", "base", "", "amount", amount(amount),
                "dueDate", due(month), "isTotal", true);
    }

    private static String label(YearMonth m) {
        return m.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH));
    }

    private String due(YearMonth m) {
        var next = m.plusMonths(1);
        return config.effective(DUE_DAY_KEY, next.atDay(1)).map(v -> {
            var day = Math.min(Integer.parseInt(v.value().trim()), next.lengthOfMonth());
            return date(next.atDay(day));
        }).orElse("");
    }
}
