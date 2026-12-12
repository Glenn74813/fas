package localportal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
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
import ph.gov.pcso.fas.cashmanagement.internal.InvestmentTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.FaTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.PfrsMeasureTestSupport;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;

/**
 * Increment 67 on the demo data: investment property (PAS 40), held for sale (PFRS 5), revaluation (PAS 16), borrowing
 * costs (PAS 23), investments under PFRS 9 with fair values (PFRS 13) and expected credit losses, the PFRS 7 notes, other
 * comprehensive income and the PFRS 18 statement.
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class PfrsMeasurementIT {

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

    private UUID ho() {
        return jdbc.sql("SELECT public_id FROM org.org_unit WHERE code = 'HO'").query(UUID.class).single();
    }

    private BigDecimal posted(String sourceType, String account, boolean debit) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(CASE WHEN :dr = 1 THEN l.debit ELSE l.credit END), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE j.status = 'POSTED' AND a.code = :a AND EXISTS (SELECT 1 FROM acct.posting_link p WHERE p.journal_id = j.id AND p.source_type = :t)""")
                .param("dr", debit ? 1 : 0).param("a", account).param("t", sourceType).query(BigDecimal.class).single();
    }

    private UUID asset(String serial) {
        return jdbc.sql("SELECT public_id FROM fa.asset WHERE serial_no = :s").param("s", serial).query(UUID.class).single();
    }

    private UUID investment(String reference) {
        return jdbc.sql("SELECT public_id FROM cash.investment WHERE reference = :r").param("r", reference).query(UUID.class).single();
    }

    private List<List<String>> schedule(String code) {
        var s = ctx.getBeansOfType(NoteSchedule.class).values().stream().filter(x -> x.code().equals(code)).findFirst().orElseThrow();
        return Actors.as(user(DemoContext.ALL_ROLES_USER), () -> s.rows(today()));
    }

    private java.util.LinkedHashMap<String, BigDecimal> statement(String code) {
        var coa = new ph.gov.pcso.fas.financialreporting.internal.CoaStatementsSupport(ctx);
        return Actors.as(user(DemoContext.ALL_ROLES_USER), () -> coa.run(code, today().getYear(), today().getMonthValue()));
    }

    @Test
    void heldForSaleIsWrittenDownNotDepreciatedRemeasuredAndSold() {
        var vehicle = asset("MV-DEMO-0001");
        assertThat(jdbc.sql("SELECT held_for_sale FROM fa.asset WHERE public_id = :a").param("a", vehicle).query(Boolean.class).single()).isTrue();
        assertThat(posted("PFRS_HFS_CLASSIFY", "11101010", true)).isGreaterThanOrEqualTo(new BigDecimal("1450000.00"));
        assertThat(posted("PFRS_HFS_CLASSIFY", "50503160", true)).isGreaterThanOrEqualTo(new BigDecimal("375000.00"));
        assertThat(statement("COA_SFP").get("Non-current assets held for sale")).isGreaterThanOrEqualTo(new BigDecimal("1075000.00"));
        assertThat(schedule("PFRS5_HELD_FOR_SALE")).anySatisfy(r -> assertThat(r.get(0)).contains("Service van"));

        // a second unit, through the whole life: classified, written up (not above its carrying amount at classification), sold
        long pat = user("Pat Property Officer");
        long carla = user("Carla Chief Accountant");
        long dante = user("Dante Controller");
        var fa = new FaTestSupport(ctx);
        var pfrs = new PfrsMeasureTestSupport(ctx);
        var first = today().withDayOfMonth(1);
        var van = fa.approvedOpening(pat, user("Ray Property Approver"), "MOTOR_VEHICLES", "Pick-up truck (test)", "MV-TEST-0067", "900000.00", first, "OPERATING",
                ho(), "Motor pool");
        // the same person may not approve
        long all = user(DemoContext.ALL_ROLES_USER);
        assertThatThrownBy(() -> pfrs.heldForSale(all, all, van, today(), "700000.00", "20000.00", 2, "Auction approved (test)"))
                .hasMessageContaining("someone other");
        jdbc.sql("DELETE FROM fa.asset_measure WHERE asset_id = (SELECT id FROM fa.asset WHERE public_id = :a) AND status = 'PENDING'").param("a", van).update();
        pfrs.heldForSale(carla, dante, van, today(), "700000.00", "20000.00", 2, "Auction approved (test)");
        assertThat(pfrs.bookValue(carla, van)).isEqualByComparingTo("680000.00");
        pfrs.remeasureHeldForSale(carla, dante, van, today(), "2000000.00", "20000.00", 2, "Higher dealer quotes (test)");
        assertThat(pfrs.bookValue(carla, van)).as("not above the carrying amount at classification (PFRS 5 ¶21)").isEqualByComparingTo("900000.00");
        pfrs.sold(carla, dante, van, today(), "910000.00", "Sold at public auction, OR 0001 (test)");
        assertThat(jdbc.sql("SELECT status FROM fa.asset WHERE public_id = :a").param("a", van).query(String.class).single()).isEqualTo("DISPOSED");
        assertThat(posted("PFRS_HFS_SALE", "40501040", false)).isGreaterThanOrEqualTo(new BigDecimal("10000.00"));
    }

    @Test
    void onCeasingToBeHeldForSaleTheDepreciationNotChargedIsCaughtUpAndTheLowerAmountTaken() {
        long pat = user("Pat Property Officer");
        long ray = user("Ray Property Approver");
        long carla = user("Carla Chief Accountant");
        long dante = user("Dante Controller");
        var fa = new FaTestSupport(ctx);
        var pfrs = new PfrsMeasureTestSupport(ctx);
        // acquired 1 July (1,140,000 over 84 months = 13,571.43 a month), held for sale from 20 July
        var july = LocalDate.of(today().getYear(), 7, 1);
        var up = fa.approvedOpening(pat, ray, "MOTOR_VEHICLES", "Coaster bus (test)", "MV-TEST-0271", "1200000.00", july, "OPERATING", ho(), "Motor pool");
        var down = fa.approvedOpening(pat, ray, "MOTOR_VEHICLES", "Coaster bus (test)", "MV-TEST-0272", "1200000.00", july, "OPERATING", ho(), "Motor pool");
        // the months from the start of depreciation (by the approved policy) up to last month, all spent held for sale
        var start = fa.depreciationStart(pat, up);
        var monthsHeld = java.time.temporal.ChronoUnit.MONTHS.between(java.time.YearMonth.from(start), java.time.YearMonth.from(today()));
        var catchUp = new BigDecimal("13571.43").multiply(BigDecimal.valueOf(monthsHeld));
        var wouldBe = new BigDecimal("1200000.00").subtract(catchUp);
        for (var bus : List.of(up, down)) {
            pfrs.heldForSale(carla, dante, bus, july.plusDays(19), "1000000.00", "20000.00", 2, "Auction approved (test)");
            assertThat(pfrs.bookValue(carla, bus)).isEqualByComparingTo("980000.00");
        }
        var reversalBefore = posted("PFRS_HFS_DECLASSIFY", "40602010", false);
        var lossBefore = posted("PFRS_HFS_DECLASSIFY", "50503090", true);
        var depreciationBefore = posted("PFRS_HFS_DECLASSIFY", "50501050", true);
        // ¶27: the lower of the carrying amount before classification less the depreciation not charged, and the recoverable amount
        pfrs.declassify(carla, dante, up, today(), "1150000.00", "Auction cancelled; the bus is needed for the medical missions (test)");
        assertThat(pfrs.bookValue(carla, up)).isEqualByComparingTo(wouldBe);
        var row = jdbc.sql("SELECT held_for_sale, accumulated_depreciation, depreciated_through FROM fa.asset WHERE public_id = :a").param("a", up)
                .query((rs, n) -> new Object[] {rs.getBoolean(1), rs.getBigDecimal(2), rs.getObject(3, LocalDate.class)}).single();
        assertThat(row[0]).isEqualTo(false);
        assertThat((BigDecimal) row[1]).isEqualByComparingTo(catchUp);
        assertThat(row[2]).as("depreciation resumes this month").isEqualTo(today().withDayOfMonth(1).minusDays(1));
        assertThat(posted("PFRS_HFS_DECLASSIFY", "50501050", true).subtract(depreciationBefore)).isEqualByComparingTo(catchUp);
        // ¶28: the write-down of 220,000 is reversed: the catch-up is depreciation, the rest a gain
        assertThat(posted("PFRS_HFS_DECLASSIFY", "40602010", false).subtract(reversalBefore)).isEqualByComparingTo("220000.00");
        // recoverable amount below: taken to it, the shortfall after the reversal a loss
        pfrs.declassify(carla, dante, down, today(), "900000.00", "Auction cancelled; appraisal of the bus (test)");
        assertThat(pfrs.bookValue(carla, down)).isEqualByComparingTo("900000.00");
        assertThat(posted("PFRS_HFS_DECLASSIFY", "50503090", true).subtract(lossBefore))
                .isEqualByComparingTo(new BigDecimal("980000.00").subtract(catchUp).subtract(new BigDecimal("900000.00")));
        assertThat(jdbc.sql("SELECT profit_effect FROM fa.asset_measure m JOIN fa.asset a ON a.id = m.asset_id WHERE a.public_id = :a AND m.kind = 'HFS_DECLASSIFY'")
                .param("a", down).query(BigDecimal.class).single()).isEqualByComparingTo("-80000.00");
    }

    @Test
    void revaluationGoesToOtherComprehensiveIncomeAndBorrowingCostsAreCapitalised() {
        assertThat(posted("PFRS_REVALUATION", "30201010", false)).isGreaterThanOrEqualTo(new BigDecimal("1200000.00"));
        assertThat(jdbc.sql("SELECT revaluation_surplus FROM fa.asset WHERE serial_no = 'TCT-DEMO-0002'").query(BigDecimal.class).single())
                .isEqualByComparingTo("1200000.00");
        var sci = statement("COA_SCI");
        assertThat(sci.get("Items that will not be reclassified to profit or loss: revaluation surplus")).isGreaterThanOrEqualTo(new BigDecimal("1200000.00"));
        assertThat(sci.get("TOTAL COMPREHENSIVE INCOME/(LOSS) FOR THE PERIOD"))
                .isEqualByComparingTo(sci.get("NET INCOME/(LOSS)").add(sci.get("Total other comprehensive income/(loss)")));
        var sce = statement("COA_SCE");
        assertThat(sce.get("Other comprehensive income for the period")).isEqualByComparingTo(sci.get("Total other comprehensive income/(loss)"));
        // PAS 23: 6% on 10,000,000 from 1 January to the end of last month, under the 600,000 incurred
        var days = java.time.temporal.ChronoUnit.DAYS.between(today().withDayOfYear(1), today().withDayOfMonth(1)) ;
        var expected = new BigDecimal("10000000.00").multiply(new BigDecimal("6.0")).multiply(BigDecimal.valueOf(days))
                .divide(BigDecimal.valueOf(36500), 2, java.math.RoundingMode.HALF_UP).min(new BigDecimal("600000.00"));
        assertThat(posted("PFRS_BORROWING_COST", "10698030", true)).isEqualByComparingTo(expected);
        assertThat(posted("PFRS_BORROWING_COST", "50301020", false)).isEqualByComparingTo(expected);
        // only a class under the revaluation model is revalued
        assertThatThrownBy(() -> new PfrsMeasureTestSupport(ctx).revalued(user("Carla Chief Accountant"), null, asset("MV-DEMO-0001"), today(), "1.00", 2, "x"))
                .hasMessageContaining("carried at cost");
    }

    @Test
    void investmentPropertyIsRegisteredLeasedOutDisclosedAndTransferredOnAChangeInUse() {
        assertThat(jdbc.sql("SELECT c.kind FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id WHERE a.serial_no = 'IP-DEMO-0001'").query(String.class)
                .single()).isEqualTo("INVESTMENT_PROP");
        assertThat(schedule("PAS40_INVESTMENT_PROPERTY")).anySatisfy(r -> {
            assertThat(r.get(0)).contains("Former Dagupan");
            assertThat(r.get(4)).isEqualTo("21,500,000.00");
            assertThat(r.get(6)).isEqualTo("150,000.00");
        });
        // a building leased out: transferred from PPE to investment property only on evidence of a change in use (PAS 40 ¶57)
        long pat = user("Pat Property Officer");
        long ray = user("Ray Property Approver");
        var fa = new FaTestSupport(ctx);
        var pfrs = new PfrsMeasureTestSupport(ctx);
        var b = fa.approvedOpening(pat, ray, "BUILDINGS", "Warehouse to be leased out (test)", "BLD-TEST-0067", "3000000.00", today().withDayOfMonth(1),
                "OPERATING", ho(), "Pasig");
        assertThatThrownBy(() -> pfrs.reclassified(pat, user("Carla Chief Accountant"), b, today(), "IP_BUILDINGS", "Reclassified (test)"))
                .hasMessageContaining("change in use");
        pfrs.reclassified(pat, user("Carla Chief Accountant"), b, today(), "IP_BUILDINGS", "Change in use: owner-occupation ended, lease signed (test)");
        assertThat(jdbc.sql("SELECT c.code FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id WHERE a.public_id = :a").param("a", b).query(String.class)
                .single()).isEqualTo("IP_BUILDINGS");
        assertThat(statement("COA_SFP").get("Investment property, net")).isGreaterThanOrEqualTo(new BigDecimal("3000000.00"));
    }

    @Test
    void investmentsFollowTheirClassificationTheEffectiveRateFairValueAndExpectedLosses() {
        long carla = user("Carla Chief Accountant");
        long dante = user("Dante Controller");
        var inv = new InvestmentTestSupport(ctx);
        // the treasury bill bought at a discount: the effective rate brings the cost to the face value at maturity
        var bill = investment("TB-DEMO-0364");
        var closings = inv.scheduleClosings(carla, bill);
        assertThat(closings.get(closings.size() - 1)).isCloseTo(new BigDecimal("1000000.00"), org.assertj.core.data.Offset.offset(new BigDecimal("0.50")));
        var amortised = jdbc.sql("SELECT amortisation FROM cash.investment WHERE public_id = :i").param("i", bill).query(BigDecimal.class).single();
        assertThat(amortised).isPositive();
        assertThat(posted("INVESTMENT", "10202010", true)).isGreaterThanOrEqualTo(new BigDecimal("975000.00").add(amortised));
        // the bond at FVOCI: carried at fair value, the change in equity; the money market units at FVTPL: the change in profit or loss
        var bond = jdbc.sql("SELECT cost + amortisation + fair_value_adjustment, fair_value_level FROM cash.investment WHERE reference = 'RTB-DEMO-0305'")
                .query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getInt(2)}).single();
        assertThat((BigDecimal) bond[0]).isEqualByComparingTo("2061250.00");
        assertThat(posted("INVESTMENT_VALUATION", "40501110", false)).isGreaterThanOrEqualTo(new BigDecimal("5400.00"));
        assertThat(posted("INVESTMENT_VALUATION", "30501020", false).add(posted("INVESTMENT_VALUATION", "30501020", true))).isPositive();
        assertThat(schedule("PFRS13_FAIR_VALUE_HIERARCHY")).anySatisfy(r -> {
            assertThat(r.get(0)).contains("MMF-DEMO-0001");
            assertThat(r.get(3)).isEqualTo("305,400.00");
        });
        // stage 2 on the bill: lifetime losses at the stage-2 rate of treasury bills (0.5%) on the amortised cost
        inv.ecl(carla, dante, bill, today(), 2, "Issuer downgraded two notches (test)");
        var ecl = jdbc.sql("SELECT ecl_allowance, ecl_stage, cost + amortisation FROM cash.investment WHERE public_id = :i").param("i", bill)
                .query((rs, n) -> new BigDecimal[] {rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3)}).single();
        assertThat(ecl[1]).isEqualByComparingTo("2");
        assertThat(ecl[0]).isEqualByComparingTo(ecl[2].multiply(new BigDecimal("0.005")).setScale(2, java.math.RoundingMode.HALF_UP));
        assertThat(posted("INVESTMENT_VALUATION", "10202012", false)).isGreaterThanOrEqualTo(ecl[0].setScale(2, java.math.RoundingMode.HALF_UP));
        assertThat(schedule("PFRS7_INVESTMENT_CREDIT_RISK")).anySatisfy(r -> assertThat(r.get(0)).startsWith("Stage 2"));
        // an investment at fair value through profit or loss has no loss allowance
        assertThatThrownBy(() -> inv.ecl(carla, null, investment("MMF-DEMO-0001"), today(), 1, "x")).hasMessageContaining("no loss allowance");
    }

    @Test
    void theNotesShowLiquidityAndCreditRiskAndThePfrs18StatementAgreesWithProfit() {
        var ladder = schedule("PFRS7_MATURITY_ANALYSIS");
        assertThat(ladder).anySatisfy(r -> assertThat(r.get(0)).startsWith("Asset: Investments"));
        assertThat(ladder.get(ladder.size() - 1).get(0)).isEqualTo("Net liquidity gap");
        var spl = statement("PFRS18_SPL");
        var sci = statement("COA_SCI");
        assertThat(spl.get("PROFIT/(LOSS) FOR THE PERIOD")).isEqualByComparingTo(sci.get("NET INCOME/(LOSS)"));
        assertThat(spl.get("OPERATING PROFIT/(LOSS)")).isNotNull();
        assertThat(spl.get("Income and expenses from investments")).as("interest and fair value gains are investing").isPositive();
        assertThat(spl.get("#unmapped")).isZero();
        // the income tax of the loss year carries its excess minimum corporate income tax to the next three years
        assertThat(jdbc.sql("SELECT COUNT(*) FROM rpt.tax_carryover WHERE kind = 'MCIT' AND expires_year = year_no + 3").query(Integer.class).single()).isPositive();
    }
}
