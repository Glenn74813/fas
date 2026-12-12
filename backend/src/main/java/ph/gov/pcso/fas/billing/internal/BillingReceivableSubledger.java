package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;

/**
 * Customers' receivables from bills (TOR 1.5): what each finalised bill dated on or before the date still had open then,
 * against the billing RECEIVABLE account of its fund. Payments and credit notes dated after the date are added back.
 */
@Component
class BillingReceivableSubledger implements SubsidiaryLedger {

    private final JdbcClient jdbc;
    private final AccountDetermination rules;

    BillingReceivableSubledger(JdbcClient jdbc, AccountDetermination rules) {
        this.jdbc = jdbc;
        this.rules = rules;
    }

    @Override
    public String code() {
        return "BILLING_RECEIVABLES";
    }

    @Override
    public String name() {
        return "Customers' receivables: open bills";
    }

    @Override
    public String permission() {
        return Bill.READ;
    }

    @Override
    public String basis() {
        return "Bills dated on or before the date, less payments and credit notes dated on or before it";
    }

    @Override
    public List<Balance> balances(LocalDate asOf) {
        var out = new ArrayList<Balance>();
        jdbc.sql("""
                SELECT b.fund_code, SUM(b.total - b.paid + COALESCE(pay.later, 0) + COALESCE(note.later, 0))
                FROM bill.billing_statement b
                OUTER APPLY (SELECT SUM(a.amount) AS later FROM bill.payment_application a JOIN bill.payment p ON p.id = a.payment_id
                             WHERE a.bill_id = b.id AND p.status <> 'VOIDED' AND p.payment_date > :d) pay
                OUTER APPLY (SELECT SUM(n.total) AS later FROM bill.adjustment_note n
                             WHERE n.bill_id = b.id AND n.kind = 'CREDIT' AND n.status = 'APPROVED' AND n.note_date > :d) note
                WHERE b.bill_no IS NOT NULL AND b.status <> 'CANCELLED' AND b.bill_date <= :d
                GROUP BY b.fund_code
                HAVING SUM(b.total - b.paid + COALESCE(pay.later, 0) + COALESCE(note.later, 0)) <> 0""").param("d", asOf)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getBigDecimal(2)}).list()
                .forEach(r -> out.add(new Balance((String) r[0], rules.account(Bill.EVENT, "RECEIVABLE", (String) r[0], null, asOf), (BigDecimal) r[1])));
        return out;
    }
}
