package localportal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckDemoSupport;
import ph.gov.pcso.fas.documents.internal.DocumentPrinting;
import ph.gov.pcso.fas.notifications.AlertSource;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;

/**
 * Increments 57 and 58 on the demo data: the notes and the PPE roll-forward, intangible assets, PFRS 16 leases,
 * investments, prior-period corrections restating the statements, replacing a lost check, the officer clearance, the
 * access review and the due-date alerts.
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class RemainingGapsIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext ctx;

    private long user(String name) {
        return jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", name).query(Long.class).single();
    }

    private LocalDate today() {
        return ctx.getBean(BusinessClock.class).today();
    }

    private String print(String type, String ref, Map<String, String> params) {
        return Actors.as(user(DemoContext.ALL_ROLES_USER), () -> DocumentPrinting.print(ctx, type, ref, params));
    }

    private BigDecimal posted(String sourceType, String account, boolean debit) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(CASE WHEN :dr = 1 THEN l.debit ELSE l.credit END), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE j.status = 'POSTED' AND a.code = :a AND EXISTS (SELECT 1 FROM acct.posting_link p WHERE p.journal_id = j.id AND p.source_type = :t)""")
                .param("dr", debit ? 1 : 0).param("a", account).param("t", sourceType).query(BigDecimal.class).single();
    }

    @Test
    void intangiblesAreCarriedAndTheRollForwardAgreesWithTheLedger() {
        assertThat(jdbc.sql("SELECT c.kind FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id WHERE a.serial_no = 'LIC-DEMO-0001'").query(String.class)
                .single()).isEqualTo("INTANGIBLE");
        var html = print("PPE_ROLL_FORWARD", today().toString(), Map.of());
        assertThat(html).contains("10801020 Computer Software").contains("10605030").contains("Total");
        // the register carries the licence; an opening registration posts nothing, so the roll-forward (read from the ledger) shows what is booked
        assertThat(jdbc.sql("SELECT acquisition_cost FROM fa.asset WHERE serial_no = 'LIC-DEMO-0001'").query(BigDecimal.class).single())
                .isEqualByComparingTo("1200000.00");
        var ledger = ctx.getBean(LedgerApi.class);
        var ict = ledger.bookBalanceAsOf("10605030", "OPERATING", today());
        assertThat(html).contains(ph.gov.pcso.fas.documents.DocumentFormat.amount(ict));
    }

    @Test
    void theLeaseIsMeasuredAsARightOfUseAssetAndALiability() {
        var m = jdbc.sql("SELECT liability, rou_asset, status, term_months, monthly_payment, annual_rate FROM fa.lease_measurement").query((rs, n) -> new Object[] {
            rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getString(3), rs.getInt(4), rs.getBigDecimal(5), rs.getBigDecimal(6)}).single();
        assertThat(m[2]).isEqualTo("APPROVED");
        var expected = ph.gov.pcso.fas.fixedassets.internal.FaTestSupport.presentValue((BigDecimal) m[4], (Integer) m[3], (BigDecimal) m[5]);
        assertThat((BigDecimal) m[0]).isEqualByComparingTo(expected);
        assertThat(posted("LEASE_RECOGNITION", "10608020", true)).isEqualByComparingTo((BigDecimal) m[1]);
        assertThat(posted("LEASE_RECOGNITION", "20101070", false)).isEqualByComparingTo((BigDecimal) m[0]);
        // a month-end is posted once: running the job again adds nothing
        var fa = new ph.gov.pcso.fas.fixedassets.internal.FaTestSupport(ctx);
        // next month's end, or this month's in December (the demo data opens only the current fiscal year)
        var next = today().plusMonths(1);
        var later = next.getYear() == today().getYear() ? next.withDayOfMonth(next.lengthOfMonth()) : today().withDayOfMonth(today().lengthOfMonth());
        var first = fa.leaseMonthEnds(later);
        assertThat(first).isPositive();
        assertThat(fa.leaseMonthEnds(later)).isZero();
        assertThat(posted("LEASE_MONTH", "50301020", true)).isPositive();
    }

    @Test
    void anInvestmentAccruesInterestAndIsClosedAtMaturity() {
        var cash = new CashDemoSupport(ctx);
        var id = jdbc.sql("SELECT public_id FROM cash.investment WHERE reference = 'TD-DEMO-0001'").query(UUID.class).single();
        assertThat(posted("INVESTMENT", "10211010", true)).isEqualByComparingTo("500000.00");
        var accrued = jdbc.sql("SELECT accrued_interest FROM cash.investment WHERE public_id = :id").param("id", id).query(BigDecimal.class).single();
        assertThat(accrued).isPositive();
        // other demo investments (increment 67) earn interest to the same account
        assertThat(posted("INVESTMENT", "40202210", false)).isGreaterThanOrEqualTo(accrued);
        // a second placement, matured with its proceeds: the investment and interest receivable are cleared
        var td = cash.investment(user("Mia Treasury Officer"), user("Noel Treasurer"), "TREASURY_BILL", "Bureau of the Treasury (test)", "TB-TEST-0001",
                "HO-OPR-01", "100000.00", "4.0", today().minusDays(40), today().plusDays(50));
        cash.accrueInvestments(today());
        cash.matured(user("Mia Treasury Officer"), td, today(), "100986.30");
        assertThat(jdbc.sql("SELECT status FROM cash.investment WHERE public_id = :id").param("id", td).query(String.class).single()).isEqualTo("MATURED");
        // the account then holds only the treasury bills still active (increment 67 adds one bought at a discount, at its amortised cost)
        var active = jdbc.sql("SELECT COALESCE(SUM(cost + amortisation), 0) FROM cash.investment WHERE kind = 'TREASURY_BILL' AND status = 'ACTIVE'")
                .query(BigDecimal.class).single();
        assertThat(posted("INVESTMENT", "10202010", true).subtract(posted("INVESTMENT", "10202010", false))).isEqualByComparingTo(active);
    }

    @Test
    void aPriorPeriodCorrectionRestatesTheComparativeYear() {
        var acct = new AccountingFixtures(ctx);
        long ben = user("Ben Accountant");
        long carla = user("Carla Chief Accountant");
        var j = acct.approvedJournal(ben, carla, today(), jdbc.sql("SELECT public_id FROM org.org_unit WHERE code = 'HO'").query(UUID.class).single(),
                "10102020", "30101010", "777.00");
        acct.tag(carla, j, today().getYear() - 1, "Unrecorded interest of last year found in the bank confirmation (test)");
        var ledger = ctx.getBean(LedgerApi.class);
        assertThat(ledger.restatements(today().getYear(), null, null)).anySatisfy(r -> assertThat(r.code()).isEqualTo("10102020"));
        assertThat(ledger.restatements(null, today().getYear() - 1, null)).anySatisfy(r -> {
            assertThat(r.code()).isEqualTo("10102020");
            assertThat(r.amount()).isGreaterThanOrEqualTo(new BigDecimal("777.00"));
        });
        assertThat(jdbc.sql("SELECT COUNT(*) FROM acct.journal_tag WHERE kind = 'COA_AUDIT_ADJUSTMENT'").query(Integer.class).single()).isPositive();
    }

    @Test
    void aLostCheckIsReplacedForTheSameVoucher() {
        var check = jdbc.sql("SELECT TOP 1 public_id FROM chk.[check] WHERE status = 'RELEASED' ORDER BY id DESC").query(UUID.class).single();
        var checks = new CheckDemoSupport(ctx);
        checks.lost(user("Pia Check Preparer"), user("Noel Treasurer"), check, "Payee reports the check lost; stop-payment order confirmed by the bank (test)");
        assertThat(jdbc.sql("SELECT status FROM chk.[check] WHERE public_id = :id").param("id", check).query(String.class).single()).isEqualTo("STALE");
        var replacement = checks.replace(user("Pia Check Preparer"), check, "Replacement for the lost check (test)");
        var rows = jdbc.sql("SELECT dv_id, amount, status FROM chk.[check] WHERE public_id IN (:a, :b) ORDER BY id").param("a", check).param("b", replacement)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2), rs.getString(3)}).list();
        assertThat(rows.get(1)[0]).isEqualTo(rows.get(0)[0]);
        assertThat((BigDecimal) rows.get(1)[1]).isEqualByComparingTo((BigDecimal) rows.get(0)[1]);
        assertThat(rows.get(1)[2]).isEqualTo("PREPARED");
    }

    @Test
    void theNewDocumentsPrintFromTheDemoData() {
        var year = String.valueOf(today().getYear());
        assertThat(print("NOTES_TO_FS", year + "-12-31", Map.of())).contains("General information").contains("Property, plant and equipment and intangible assets")
                .contains("INCLUDES NOTES NOT YET APPROVED").contains("10102020");
        var officer = jdbc.sql("""
                SELECT TOP 1 e.public_id FROM ar.employee e WHERE EXISTS (SELECT 1 FROM ar.cash_advance c WHERE c.employee_id = e.id AND c.status = 'OUTSTANDING')""")
                .query(UUID.class).single();
        assertThat(print("OFFICER_CLEARANCE", officer.toString(), Map.of())).contains("not yet cleared").contains("Cash advances");
        assertThat(print("ACCESS_REVIEW", today().toString(), Map.of())).contains("USER ACCESS REVIEW").contains("Chief Accountant");
        var customer = jdbc.sql("SELECT TOP 1 public_id FROM bill.customer ORDER BY id").query(UUID.class).single();
        assertThat(print("CUSTOMER_CONFIRMATION", customer.toString(), Map.of("asOf", today().toString()))).contains("Commission on Audit");
        assertThat(print("TAXES_WITHHELD_SCHEDULE", year + "-01-01:" + today(), Map.of())).contains("SCHEDULE OF TAXES WITHHELD");
        assertThat(print("INVENTORY_TRANSFER_REPORT", jdbc.sql("SELECT TOP 1 public_id FROM fa.property_transfer WHERE status = 'APPROVED'").query(UUID.class)
                .single().toString(), Map.of())).contains("INVENTORY TRANSFER REPORT").contains("Annex A.5").doesNotContain("data:image/png;base64,");
    }

    @Test
    void dueDateAlertsListWhatIsDue() {
        var alerts = ctx.getBeansOfType(AlertSource.class).values().stream().collect(java.util.stream.Collectors.toMap(AlertSource::code, a -> a));
        assertThat(alerts).containsKeys("CASH_UNDEPOSITED", "CHK_RCI_DUE", "FA_RPCSP_DUE", "FA_LOSS_RELIEF_DUE", "CASH_INVESTMENT_MATURING");
        assertThat(alerts.get("CHK_RCI_DUE").items(today().plusMonths(1).withDayOfMonth(3), null)).isNotEmpty();
        assertThat(alerts.get("CHK_RCI_DUE").items(today().withDayOfMonth(Math.min(20, today().lengthOfMonth())), null)).isEmpty();
        assertThat(alerts.get("CASH_INVESTMENT_MATURING").items(today(), 400)).anySatisfy(i -> assertThat(i.text()).contains("TD-DEMO-0001"));
        assertThat(alerts.get("FA_RPCSP_DUE").items(LocalDate.of(today().getYear(), 7, 20), 30)).hasSizeLessThanOrEqualTo(1);
        List<AlertSource.Item> loss = alerts.get("FA_LOSS_RELIEF_DUE").items(today(), 60);
        assertThat(loss).allSatisfy(i -> assertThat(i.link()).isEqualTo("/property-losses"));
    }
}
