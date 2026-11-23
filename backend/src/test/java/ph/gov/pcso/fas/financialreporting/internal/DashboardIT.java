package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** Role dashboards (MP-21-01): each role sees the figures of the records it may read, and every module's figures compute. */
@Tag("MP-21-01")
class DashboardIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    DashboardService dashboard;

    @Test
    void eachRoleSeesItsOwnFigures() {
        var fx = new IdentityFixtures(ctx);
        var clerk = fx.user("AP Clerk");
        fx.activeGrant(clerk, "AP_CLERK");
        var property = fx.user("Property Officer");
        fx.activeGrant(property, "PROPERTY_OFFICER");
        var everything = fx.user("Many Roles");
        for (var r : java.util.List.of("CHIEF_ACCOUNTANT", "AP_CLERK", "AR_ACCOUNTANT", "BILLING_OFFICER", "SUPPLY_OFFICER", "PROPERTY_OFFICER")) {
            fx.activeGrant(everything, r);
        }
        var nobody = fx.user("No Roles");

        assertThat(Actors.as(clerk, () -> dashboard.mine())).extracting(DashboardService.FigureView::code).contains("AP_PENDING", "AP_UNPAID")
                .doesNotContain("ACCT_PENDING", "FA_BOOK_VALUE");
        assertThat(Actors.as(property, () -> dashboard.mine())).extracting(DashboardService.FigureView::code).contains("FA_BOOK_VALUE", "FA_ATTENTION")
                .doesNotContain("AP_UNPAID");
        // every figure computes on SQL Server (a failing one would be left out)
        assertThat(Actors.as(everything, () -> dashboard.mine())).extracting(DashboardService.FigureView::code).contains("ACCT_PENDING", "ACCT_DRAFTS",
                "ACCT_POSTED_MONTH", "AP_PENDING", "AP_UNPAID", "AR_OPEN", "BILL_UNPAID", "BILL_OVERDUE", "INV_REORDER", "INV_VALUE", "FA_BOOK_VALUE",
                "FA_ATTENTION");
        assertThat(Actors.as(nobody, () -> dashboard.mine())).isEmpty();
    }

    @Test
    void chartsShowTwelveMonthsOfTheSeriesTheUserMayRead() {
        var fx = new IdentityFixtures(ctx);
        var clerk = fx.user("AP Clerk Charts");
        fx.activeGrant(clerk, "AP_CLERK");
        var everything = fx.user("Many Roles Charts");
        for (var r : java.util.List.of("CHIEF_ACCOUNTANT", "AP_CLERK", "BANK_RECONCILER")) {
            fx.activeGrant(everything, r);
        }

        assertThat(Actors.as(clerk, () -> dashboard.trends())).extracting(DashboardService.TrendView::code).contains("AP_PAID_TREND")
                .doesNotContain("ACCT_POSTED_TREND", "CASH_COLLECTED_TREND");
        // every series computes on SQL Server (a failing one would be left out), month by month up to this one
        var all = Actors.as(everything, () -> dashboard.trends());
        assertThat(all).extracting(DashboardService.TrendView::code).contains("ACCT_POSTED_TREND", "AP_PAID_TREND", "CASH_COLLECTED_TREND");
        var thisMonth = java.time.YearMonth.from(ctx.getBean(ph.gov.pcso.fas.shared.time.BusinessClock.class).today()).toString();
        assertThat(all).allSatisfy(t -> {
            assertThat(t.points()).hasSize(DashboardService.TREND_MONTHS);
            assertThat(t.points().getLast().month()).isEqualTo(thisMonth);
            assertThat(t.points()).allSatisfy(p -> assertThat(p.value()).isNotNegative());
        });
        assertThat(Actors.as(fx.user("No Roles Charts"), () -> dashboard.trends())).isEmpty();
    }
}
