package ph.gov.pcso.fas.fixedassets.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.notifications.AlertSource;

/** Property conditions users can be alerted about on a schedule (TOR 22.2.4): warranties, insurance and leases ending. */
@Configuration(proxyBeanMethods = false)
class PropertyAlerts {

    /** Property still held by PCSO: not disposed, rejected, lost, stolen or destroyed. */
    static final String HELD = "a.status NOT IN ('DISPOSED', 'REJECTED', 'LOST', 'STOLEN', 'DESTROYED', 'PENDING', 'LIFE_ENDED')";

    @Bean
    AlertSource propertyWarrantyAlert(JdbcClient jdbc) {
        return ending(jdbc, "FA_WARRANTY", "Property warranties ending", "property whose warranty ends within the chosen number of days",
                "a.warranty_until", "warranty ends");
    }

    @Bean
    AlertSource propertyInsuranceAlert(JdbcClient jdbc) {
        return ending(jdbc, "FA_INSURANCE", "Property insurance ending", "insured property whose policy ends within the chosen number of days",
                "a.insurance_to", "insurance ends");
    }

    private static AlertSource ending(JdbcClient jdbc, String code, String name, String description, String column, String what) {
        return new AlertSource() {
            public String code() {
                return code;
            }

            public String name() {
                return name;
            }

            public String description() {
                return description;
            }

            public String permission() {
                return Fa.READ;
            }

            public Integer defaultDays() {
                return 30;
            }

            public List<Item> items(LocalDate today, Integer withinDays) {
                // the column and status list are fixed above, never from a request
                return jdbc.sql("SELECT a.property_no, a.description, " + column + " FROM fa.asset a WHERE " + HELD + " AND " + column
                        + " BETWEEN :from AND :until ORDER BY " + column + ", a.property_no").param("from", today)
                        .param("until", today.plusDays(withinDays == null ? 30 : withinDays))
                        .query((rs, n) -> new Item(rs.getString(1) + " " + abbreviate(rs.getString(2)) + ": " + what + " " + rs.getObject(3, LocalDate.class),
                                "/property")).list();
            }
        };
    }

    @Bean
    AlertSource propertyLeaseAlert(JdbcClient jdbc) {
        return new AlertSource() {
            public String code() {
                return "FA_LEASE";
            }

            public String name() {
                return "Leases expiring";
            }

            public String description() {
                return "leases in force that end within the chosen number of days";
            }

            public String permission() {
                return Fa.READ;
            }

            public Integer defaultDays() {
                return 60;
            }

            public List<Item> items(LocalDate today, Integer withinDays) {
                return jdbc.sql("""
                        SELECT l.property, l.party, l.contract_no, l.end_date FROM fa.lease l
                        WHERE l.start_date <= :today AND l.end_date BETWEEN :today AND :until AND (l.terminated_on IS NULL OR l.terminated_on > :today)
                        ORDER BY l.end_date""").param("today", today).param("until", today.plusDays(withinDays == null ? 60 : withinDays))
                        .query((rs, n) -> new Item(abbreviate(rs.getString(1)) + " (" + rs.getString(2) + (rs.getString(3) == null ? "" : ", contract " + rs.getString(3))
                                + "): ends " + rs.getObject(4, LocalDate.class), "/property")).list();
            }
        };
    }

    static String abbreviate(String s) {
        return s == null ? "" : s.length() <= 60 ? s : s.substring(0, 57) + "...";
    }

    /**
     * The report on the physical count of semi-expendable property is submitted by 31 July and 31 January (COA Circular
     * 2022-004): within the chosen days before a due date, unless an approved semi-expendable count was made since the
     * last due date.
     */
    @Bean
    AlertSource semiExpendableCountDueAlert(JdbcClient jdbc) {
        return AlertSource.of("FA_RPCSP_DUE", "Semi-expendable count report due (31 July, 31 January)",
                "the RPCSP due date, within the chosen number of days before it, when no approved count was made since the last due date", Fa.READ, 30,
                (LocalDate today, Integer days) -> {
                    var july = LocalDate.of(today.getYear(), 7, 31);
                    var january = LocalDate.of(today.getYear() + (today.isAfter(july) ? 1 : 0), 1, 31);
                    var due = !today.isAfter(LocalDate.of(today.getYear(), 1, 31)) ? LocalDate.of(today.getYear(), 1, 31) : today.isAfter(july) ? january : july;
                    if (today.plusDays(days == null ? 30 : days).isBefore(due)) {
                        return List.of();
                    }
                    var since = due.getMonthValue() == 7 ? LocalDate.of(due.getYear(), 1, 31) : LocalDate.of(due.getYear() - 1, 7, 31);
                    var counted = jdbc.sql("SELECT COUNT(*) FROM fa.physical_count WHERE kind = 'SEMI_EXPENDABLE' AND status = 'APPROVED' AND count_date > :since")
                            .param("since", since).query(Integer.class).single() > 0;
                    return counted ? List.of() : List.of(new AlertSource.Item("Report on the Physical Count of Semi-expendable Property due on "
                            + DocumentFormat.date(due) + "; no approved count since " + DocumentFormat.date(since), "/property"));
                });
    }

    /** An accountable officer asks for relief within 30 days of reporting a loss (PD 1445 s.73): reports still without a request. */
    @Bean
    AlertSource lossReliefDueAlert(JdbcClient jdbc) {
        return AlertSource.of("FA_LOSS_RELIEF_DUE", "Relief from accountability due (30 days)",
                "lost, stolen, damaged or destroyed property whose 30 days to request relief end within the chosen number of days", Fa.READ, 10,
                (LocalDate today, Integer days) -> jdbc.sql("""
                        SELECT a.property_no, l.kind, l.accountable_name, l.relief_due FROM fa.loss_report l JOIN fa.asset a ON a.id = l.asset_id
                        WHERE l.status = 'REPORTED' AND l.relief_due <= :until ORDER BY l.relief_due""").param("until", today.plusDays(days == null ? 10 : days))
                        .query((rs, n) -> new AlertSource.Item(rs.getString(1) + " (" + rs.getString(2).toLowerCase(java.util.Locale.ROOT) + "), "
                                + rs.getString(3) + ": relief to be requested by " + DocumentFormat.date(rs.getDate(4).toLocalDate()), "/property-losses")).list());
    }
}
