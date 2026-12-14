package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Checks dated on or before a date and not yet released to the payee. A check is credited to cash when prepared, so
 * at year-end those still in the cashier's hands are restored to cash (Dr Cash in Bank / Cr Accounts Payable) and the
 * entry reversed in the new year (GAM Vol. I ch. 19). The accountant books it from this list.
 */
@Service
class UnreleasedCheckService {

    record Row(String bankAccountCode, String glAccountCode, String fundCode, String checkNo, LocalDate checkDate, String payee, BigDecimal amount,
            String status, String dvNo) {
    }

    record Total(String bankAccountCode, String glAccountCode, String fundCode, int checks, BigDecimal amount) {
    }

    record Listing(LocalDate asOf, List<Row> checks, List<Total> byBankAccount, BigDecimal total) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;

    UnreleasedCheckService(JdbcClient jdbc, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Listing list(LocalDate asOf) {
        var inScope = ph.gov.pcso.fas.cashmanagement.BankAccountDirectory.inScope(access.requireAny(CheckService.READ), "c.bank_account_id", "uc");
        var d = asOf == null ? clock.today() : asOf;
        // the status as it stood at the date: released later still counts as unreleased then
        var rows = jdbc.sql("""
                SELECT b.code, b.gl_account_code, b.fund_code, c.check_no, c.check_date, c.payee_name, c.amount, c.status, v.dv_no
                FROM chk.[check] c JOIN cash.bank_account b ON b.id = c.bank_account_id JOIN ap.disbursement_voucher v ON v.id = c.dv_id
                WHERE c.check_date <= :d AND c.status NOT IN ('CANCELLED', 'STALE')
                  AND (c.released_at IS NULL OR CAST(c.released_at AS DATE) > :d) AND\s""" + inScope.sql() + " ORDER BY b.code, c.check_date, c.check_no")
                .params(inScope.params()).param("d", d)
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, LocalDate.class), rs.getString(6),
                        rs.getBigDecimal(7), rs.getString(8), rs.getString(9))).list();
        var totals = new java.util.LinkedHashMap<String, Total>();
        for (var r : rows) {
            totals.merge(r.bankAccountCode(), new Total(r.bankAccountCode(), r.glAccountCode(), r.fundCode(), 1, r.amount()),
                    (a, b) -> new Total(a.bankAccountCode(), a.glAccountCode(), a.fundCode(), a.checks() + 1, a.amount().add(b.amount())));
        }
        return new Listing(d, rows, List.copyOf(totals.values()), rows.stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}

@RestController
@RequestMapping("/api/v1/checks/unreleased")
class UnreleasedCheckController {

    private final UnreleasedCheckService checks;

    UnreleasedCheckController(UnreleasedCheckService checks) {
        this.checks = checks;
    }

    @GetMapping
    public UnreleasedCheckService.Listing list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return checks.list(asOf);
    }
}
