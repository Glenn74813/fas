package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.TreeMap;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accountsreceivable.ReceivablesApi;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** The receivables kept here, for the reconciliation with the ledger: agents' open sales and employees' cash advances. */
@Configuration(proxyBeanMethods = false)
class ReceivableSubledgers {

    @Bean
    SubsidiaryLedger agentReceivables(JdbcClient jdbc, AccountDetermination rules, BusinessClock clock) {
        return new SubsidiaryLedger() {
            public String code() {
                return "AGENT_RECEIVABLES";
            }

            public String name() {
                return "Agents' receivables: open sales";
            }

            public String permission() {
                return AgentService.READ;
            }

            public String basis() {
                return "Sales dated on or before the date, less remittances dated on or before it";
            }

            public List<Balance> balances(java.time.LocalDate asOf) {
                var out = new TreeMap<String, BigDecimal>();
                // open today, plus what remittances dated after the date applied to it
                jdbc.sql("""
                        SELECT r.fund_code, r.category, SUM(r.open_amount + COALESCE(later.applied, 0))
                        FROM ar.receivable r
                        OUTER APPLY (SELECT SUM(a.amount) AS applied FROM ar.remittance_application a JOIN ar.remittance m ON m.id = a.remittance_id
                                     WHERE a.receivable_id = r.id AND m.remittance_date > :d) later
                        WHERE r.business_date <= :d
                        GROUP BY r.fund_code, r.category
                        HAVING SUM(r.open_amount + COALESCE(later.applied, 0)) <> 0""").param("d", asOf)
                        .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBigDecimal(3)}).list().forEach(r -> {
                            var account = rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, (String) r[0], (String) r[1], asOf);
                            out.merge(r[0] + "|" + account, (BigDecimal) r[2], BigDecimal::add);
                        });
                return out.entrySet().stream().map(e -> new Balance(e.getKey().split("\\|")[0], e.getKey().split("\\|")[1], e.getValue())).toList();
            }
        };
    }

    @Bean
    SubsidiaryLedger cashAdvances(JdbcClient jdbc) {
        return new SubsidiaryLedger() {
            public String code() {
                return "CASH_ADVANCES";
            }

            public String name() {
                return "Cash advances: unliquidated";
            }

            public String permission() {
                return AgentService.READ;
            }

            public List<Balance> balances(java.time.LocalDate asOf) {
                // granted on or before the date; less what was liquidated or refunded by then (liquidations approved after it add back)
                return jdbc.sql("""
                        SELECT c.fund_code, c.advance_account, SUM(c.amount - c.liquidated_amount - c.refunded_amount + COALESCE(later.amount, 0))
                        FROM ar.cash_advance c
                        OUTER APPLY (SELECT SUM(COALESCE(q.refund_amount, 0) + COALESCE(spent.amount, 0)) AS amount
                                     FROM ar.liquidation q
                                     OUTER APPLY (SELECT SUM(ll.amount) AS amount FROM ar.liquidation_line ll WHERE ll.liquidation_id = q.id) spent
                                     WHERE q.cash_advance_id = c.id AND q.status = 'POSTED' AND q.liquidation_date > :d) later
                        WHERE c.status IN ('OUTSTANDING', 'LIQUIDATED') AND c.granted_on <= :d AND c.advance_account IS NOT NULL
                        GROUP BY c.fund_code, c.advance_account
                        HAVING SUM(c.amount - c.liquidated_amount - c.refunded_amount + COALESCE(later.amount, 0)) <> 0""").param("d", asOf)
                        .query((rs, n) -> new Balance(rs.getString(1), rs.getString(2), rs.getBigDecimal(3))).list();
            }

            public String basis() {
                return "Advances granted on or before the date, less liquidations and refunds dated on or before it";
            }
        };
    }
}
