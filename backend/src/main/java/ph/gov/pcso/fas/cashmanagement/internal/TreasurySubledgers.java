package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;

/** The treasury's registers against the ledger (TOR 1.5): investments held and collections not yet deposited. */
@Configuration(proxyBeanMethods = false)
class TreasurySubledgers {

    @Bean
    SubsidiaryLedger investmentsHeld(JdbcClient jdbc, AccountDetermination rules) {
        return new SubsidiaryLedger() {
            public String code() {
                return "INVESTMENTS";
            }

            public String name() {
                return "Investments held: placements not yet matured, at cost";
            }

            public String permission() {
                return CollectionService.REPORT;
            }

            public String basis() {
                return "Placements approved, placed on or before the date and maturing after it";
            }

            public List<Balance> balances(LocalDate asOf) {
                var out = new TreeMap<String, BigDecimal>();
                jdbc.sql("""
                        SELECT fund_code, kind, SUM(cost) FROM cash.investment
                        WHERE status IN ('ACTIVE', 'MATURED') AND placed_on <= :d AND (matured_on IS NULL OR matured_on > :d)
                        GROUP BY fund_code, kind""").param("d", asOf).query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBigDecimal(3)})
                        .list().forEach(r -> out.merge(r[0] + "|" + rules.account(Investments.EVENT, (String) r[1], (String) r[0], null, asOf),
                                (BigDecimal) r[2], BigDecimal::add));
                return out.entrySet().stream().map(e -> new Balance(e.getKey().split("\\|")[0], e.getKey().split("\\|")[1], e.getValue())).toList();
            }
        };
    }

    @Bean
    SubsidiaryLedger undepositedCollections(JdbcClient jdbc, AccountDetermination rules) {
        return new SubsidiaryLedger() {
            public String code() {
                return "UNDEPOSITED_COLLECTIONS";
            }

            public String name() {
                return "Undeposited collections: receipts issued and not yet deposited";
            }

            public String permission() {
                return CollectionService.REPORT;
            }

            public String basis() {
                return "Receipts dated on or before the date that were not deposited by then (cancelled receipts left out)";
            }

            public List<Balance> balances(LocalDate asOf) {
                var out = new TreeMap<String, BigDecimal>();
                jdbc.sql("""
                        SELECT r.fund_code, SUM(r.total_amount) FROM cash.receipt r LEFT JOIN cash.deposit d ON d.id = r.deposit_id
                        WHERE r.receipt_date <= :d AND r.status <> 'CANCELLED' AND (d.id IS NULL OR d.deposit_date > :d)
                        GROUP BY r.fund_code""").param("d", asOf).query((rs, n) -> new Object[] {rs.getString(1), rs.getBigDecimal(2)}).list()
                        .forEach(r -> out.merge(r[0] + "|" + rules.account(CollectionService.EVENT, CollectionService.UNDEPOSITED, (String) r[0], null, asOf),
                                (BigDecimal) r[1], BigDecimal::add));
                return out.entrySet().stream().map(e -> new Balance(e.getKey().split("\\|")[0], e.getKey().split("\\|")[1], e.getValue())).toList();
            }
        };
    }
}
