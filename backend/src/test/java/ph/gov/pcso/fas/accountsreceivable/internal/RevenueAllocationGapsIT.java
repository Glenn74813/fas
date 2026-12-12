package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.revenueallocation.internal.RevAllocationReportsSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/** Increment 140: revenue allocation, TOR 19.1–19.13 (synthetic data). */
@Tag("TOR-19.2")
@Tag("TOR-19.3")
@Tag("TOR-19.5")
@Tag("TOR-19.6")
@Tag("TOR-19.7")
@Tag("TOR-19.9")
@Tag("TOR-19.10")
@Tag("TOR-19.11")
@Tag("TOR-19.13")
class RevenueAllocationGapsIT extends ArItBase {

    private RevAllocationReportsSupport reports() {
        return new RevAllocationReportsSupport(ctx);
    }

    private void setUpOnce() {
        var cfg = new ConfigTestSupport(ctx);
        synchronized (ArItBase.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '2P-RA19'").query(Long.class).single() == 0) {
                var acct = new AccountingFixtures(ctx);
                rule(acct, "PRIZE_FORFEITURE", "PRIZE", acct.account(controller, "2P-RA19", "LIABILITY", null, true, false, null));
                rule(acct, "PRIZE_FORFEITURE", "DUE_TO", acct.account(controller, "2D-RA19", "LIABILITY", null, true, false, null));
                rule(acct, "PRIZE_FORFEITURE", "DUE_FROM", acct.account(controller, "1D-RA19", "ASSET", null, true, false, null));
                rule(acct, "PRIZE_FORFEITURE", "FORFEITED", acct.account(controller, "4F-RA19", "INCOME", null, true, false, null));
                // the placeholders, approved as they are: they must pass their own validators
                cfg.approved(cfgMaker, cfgApprover, "rev.fund-distribution", RevAllocationReportsSupport.placeholder("rev.fund-distribution"),
                        AccountingFixtures.EPOCH);
                cfg.approved(cfgMaker, cfgApprover, "rev.forfeiture-treatment", RevAllocationReportsSupport.placeholder("rev.forfeiture-treatment"),
                        AccountingFixtures.EPOCH);
            }
            if (ctx.getBean(ConfigLookup.class).effective("rev.prize-claim-days", today).isEmpty()) {
                cfg.approved(cfgMaker, cfgApprover, "rev.prize-claim-days", "30", AccountingFixtures.EPOCH);
            }
        }
    }

    @Test
    void allocationIsDailyAndMonthlyByBranchAndEachFundIsDistributedFurther() {
        setUpOnce();
        var a1 = "G1" + sfx;
        var a2 = "G2" + sfx;
        agent(a1);
        agent(a2);
        var d1 = today.minusDays(2);
        var d2 = today.minusDays(1);
        sales(d1 + "," + d1 + "," + GAME + "," + a1 + ",10000.00,,\n" + d2 + "," + d2 + "," + GAME + "," + a2 + ",4000.00,,\n");

        // TOR 19.3, 19.5, 19.7: per day, per fund, at this branch
        var byDay = reports().allocation(revAcct, d1, d2, "DAY").stream().filter(l -> branchCode.equals(l.branchCode())).toList();
        assertThat(byDay).extracting(RevAllocationReportsSupport.Line::period).containsOnly(d1.toString(), d2.toString());
        assertThat(byDay).filteredOn(l -> l.period().equals(d1.toString()) && l.fundCode().equals("PRIZE")).singleElement()
                .satisfies(l -> assertThat(l.amount()).isEqualByComparingTo("5500.00"));
        var byMonth = reports().allocation(revAcct, d1, d2, "MONTH").stream().filter(l -> branchCode.equals(l.branchCode())).toList();
        assertThat(byMonth).extracting(RevAllocationReportsSupport.Line::period).allMatch(p -> p.length() == 7);
        assertThat(byMonth.stream().filter(l -> l.fundCode().equals("CHARITY")).map(RevAllocationReportsSupport.Line::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("4200.00");
        assertThatThrownBy(() -> reports().allocation(revAcct, d1, d2, "WEEK")).isInstanceOf(Errors.RuleViolation.class);

        // TOR 19.9: the charity fund (30% of 10,000 on d1 = 3,000) split by the approved distribution (30/50/20)
        var dist = reports().distribution(revAcct, d1, d2, "DAY");
        assertThat(dist.balanced()).isTrue();
        var charity = dist.rows().stream().filter(l -> branchCode.equals(l.branchCode()) && l.period().equals(d1.toString())
                && l.fundCode().equals("CHARITY")).toList();
        assertThat(charity).extracting(RevAllocationReportsSupport.Line::part).containsExactly("MANDATED", "MEDICAL", "OTHER_PROGRAMS");
        assertThat(charity).extracting(RevAllocationReportsSupport.Line::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("900.00"), new BigDecimal("1500.00"), new BigDecimal("600.00"));
        assertThat(dist.rows()).filteredOn(l -> branchCode.equals(l.branchCode()) && l.fundCode().equals("PRIZE"))
                .extracting(RevAllocationReportsSupport.Line::part).containsOnly("PRIZE_PAYOUT");
        var csv = reports().distributionCsv(revAcct, d1, d2);
        assertThat(csv).startsWith("Period,Area,Region,Branch,Fund,Part,Part name,Rate,Amount,Basis\n").contains(branchCode + ",CHARITY,MEDICAL");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'FUND_DISTRIBUTION_DOWNLOADED'").query(Long.class).single()).isPositive();

        // TOR 19.6: the agents' master file by branch, and as a file
        var summary = Actors.as(arAcct, () -> ctx.getBean(AgentMasterfileReport.class).summary("BRANCH", null, null, branchCode));
        assertThat(summary.groups()).singleElement().satisfies(g -> {
            assertThat(g.agents()).isEqualTo(2);
            assertThat(g.bondAmount()).isEqualByComparingTo("100000.00");
            assertThat(g.areaCode()).isEqualTo(areaCode);
        });
        var byArea = Actors.as(arAcct, () -> ctx.getBean(AgentMasterfileReport.class).summary("AREA", areaCode, null, null));
        assertThat(byArea.groups()).singleElement().satisfies(g -> assertThat(g.branchCode()).isNull());
        var file = new String(Actors.as(arAcct, () -> ctx.getBean(AgentMasterfileReport.class).csv(null, null, branchCode, null)),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(file.lines()).hasSize(3).first().asString().startsWith("Agency code,Agency name,Area,Region,Branch");
        assertThat(file).contains(a1 + ",Synthetic Agency " + a1);
    }

    @Test
    void ratioHistoryShowsEachChangeWithWhoApprovedIt() {
        setUpOnce();
        var spans = reports().ratioHistory(revAcct, GAME);
        assertThat(spans).isNotEmpty();
        assertThat(spans).allSatisfy(s -> {
            assertThat(s.totalRate()).isEqualByComparingTo("1");
            assertThat(s.proposedBy()).isNotBlank();
            assertThat(s.approvedBy()).isNotBlank();
        });
        // newest first, and the spans do not overlap
        for (int i = 1; i < spans.size(); i++) {
            assertThat(spans.get(i).effectiveFrom()).isBefore(spans.get(i - 1).effectiveFrom());
        }
    }

    @Test
    void forfeitedPrizesAreBookedOnceToTheCharityFund() {
        setUpOnce();
        var header = "prize_ref,draw_date,game_code,tier,amount,branch_code";
        uploadAndApprove(revAcct, "PRIZES", "IMPORT_PRIZES", header,
                "F1" + sfx + "," + today.minusDays(45) + "," + GAME + ",second,1200.00," + branchCode + "\n"
                + "F2" + sfx + "," + today.minusDays(5) + "," + GAME + ",third,300.00," + branchCode + "\n");
        var before = reports().forfeitureBookings(revAcct, today);
        assertThat(before).containsKey("F1" + sfx).doesNotContainKey("F2" + sfx);
        assertThat(before.get("F1" + sfx)).isNull();

        assertThatThrownBy(() -> reports().bookForfeitures(revAcct, today.plusDays(1))).isInstanceOf(Errors.RuleViolation.class);
        var booking = reports().bookForfeitures(revAcct, today);
        assertThat(booking.prizes()).isPositive();
        assertThat(booking.journalId()).isNotNull();
        assertThat(reports().forfeitureBookings(revAcct, today).get("F1" + sfx)).isEqualTo(today);
        // Dr the prize owed / Cr due to charity in the prize fund; Dr due from prize / Cr forfeited prizes in the charity fund
        assertThat(gl("2P-RA19", "PRIZE")).isEqualByComparingTo("1200.00");
        assertThat(gl("2D-RA19", "PRIZE")).isEqualByComparingTo("-1200.00");
        assertThat(gl("1D-RA19", "CHARITY")).isEqualByComparingTo("1200.00");
        assertThat(gl("4F-RA19", "CHARITY")).isEqualByComparingTo("-1200.00");
        // once only
        assertThatThrownBy(() -> reports().bookForfeitures(revAcct, today)).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "NOTHING_TO_BOOK");
        assertThatThrownBy(() -> reports().bookForfeitures(arSup, today)).isInstanceOf(Errors.Forbidden.class);
        assertBalancesMatchLines();
    }

    @Test
    void thePlaceholdersPassTheirValidators() {
        assertThat(reports().placeholderProblems()).containsKeys("rev.allocation-rules", "rev.prize-claim-days", "rev.forfeiture-treatment",
                "rev.fund-distribution").allSatisfy((k, problems) -> assertThat(problems).as(k).isEmpty());
    }
}
