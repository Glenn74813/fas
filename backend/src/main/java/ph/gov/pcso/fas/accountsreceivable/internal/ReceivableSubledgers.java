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

            public List<Balance> balances() {
                var out = new TreeMap<String, BigDecimal>();
                jdbc.sql("SELECT fund_code, category, SUM(open_amount) FROM ar.receivable WHERE open_amount <> 0 GROUP BY fund_code, category")
                        .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBigDecimal(3)}).list().forEach(r -> {
                            var account = rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, (String) r[0], (String) r[1], clock.today());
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

            public List<Balance> balances() {
                return jdbc.sql("""
                        SELECT fund_code, advance_account, SUM(amount - liquidated_amount - refunded_amount) FROM ar.cash_advance
                        WHERE status = 'OUTSTANDING' GROUP BY fund_code, advance_account""")
                        .query((rs, n) -> new Balance(rs.getString(1), rs.getString(2), rs.getBigDecimal(3))).list();
            }
        };
    }
}
