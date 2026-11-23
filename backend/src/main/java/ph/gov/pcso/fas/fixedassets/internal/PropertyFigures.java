package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure.Value;

/** Property figures for the role dashboards (MP-21-01). */
@Configuration(proxyBeanMethods = false)
class PropertyFigures {

    @Bean
    DashboardFigure propertyBookValue(JdbcClient jdbc) {
        return DashboardFigure.of("FA_BOOK_VALUE", "Supply and property", "Book value of property held", Fa.READ, "/property", 30, d -> {
            var r = jdbc.sql("SELECT COUNT(*), COALESCE(SUM(acquisition_cost - accumulated_depreciation - accumulated_impairment), 0) FROM fa.asset a WHERE "
                    + PropertyAlerts.HELD).query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2)}).single();
            return Value.amount(((BigDecimal) r[1]).setScale(2, java.math.RoundingMode.HALF_UP), Value.countOf((Long) r[0], "item", "items"));
        });
    }

    @Bean
    DashboardFigure propertyNeedingAttention(JdbcClient jdbc) {
        return DashboardFigure.of("FA_ATTENTION", "Supply and property", "Property for repair or unserviceable", Fa.READ, "/property", 40,
                d -> Value.count(jdbc.sql("SELECT COUNT(*) FROM fa.asset WHERE status IN ('FOR_REPAIR', 'UNSERVICEABLE')").query(Long.class).single(), true));
    }
}
