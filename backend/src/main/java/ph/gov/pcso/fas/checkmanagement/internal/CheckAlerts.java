package ph.gov.pcso.fas.checkmanagement.internal;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.notifications.AlertSource;

/** Due dates of disbursing officers (PD 1445 s.100; GAM Vol. I ch. 6), as alerts users subscribe to. */
@Configuration
class CheckAlerts {

    /** The Report of Checks Issued of a month is submitted by the 5th of the next: from the 1st to the 5th, per bank account. */
    @Bean
    AlertSource checksIssuedReportAlert(JdbcClient jdbc) {
        return AlertSource.of("CHK_RCI_DUE", "Report of Checks Issued due by the 5th",
                "bank accounts with checks issued last month, from the 1st to the 5th, when their Report of Checks Issued is due (PD 1445 s.100)", "chk:check:read",
                null, (LocalDate today, Integer days) -> {
                    if (today.getDayOfMonth() > 5) {
                        return List.of();
                    }
                    var month = today.minusMonths(1);
                    var label = month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH));
                    return jdbc.sql("""
                            SELECT b.code, COUNT(*) FROM chk.[check] c JOIN cash.bank_account b ON b.id = c.bank_account_id
                            WHERE c.check_date BETWEEN :from AND :to AND c.status <> 'CANCELLED' GROUP BY b.code ORDER BY b.code""")
                            .param("from", month.withDayOfMonth(1)).param("to", month.withDayOfMonth(month.lengthOfMonth()))
                            .query((rs, n) -> new AlertSource.Item("Report of Checks Issued for " + label + ", bank account " + rs.getString(1) + " (" + rs.getInt(2)
                                    + " check(s)), due on " + today.withDayOfMonth(5).format(DateTimeFormatter.ofPattern("MMMM d", Locale.ENGLISH)), "/checks")).list();
                });
    }
}
