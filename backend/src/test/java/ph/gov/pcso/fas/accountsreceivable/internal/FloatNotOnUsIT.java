package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;

/**
 * Increment 183: the float and Not-on-Us report (TOR 25.1.10) under the demo definitions (the placeholder in force):
 * channels, drawee banks, the bank's clearing advices, totals, ageing, filters, the status as of an earlier date, and
 * branch-scoped access. Agents, banks and amounts are synthetic.
 */
@Tag("TOR-25.1.10")
class FloatNotOnUsIT extends ArItBase {

    @Autowired
    FloatNotOnUsReport report;
    @Autowired
    OrgScopeResolver scopes;

    private LocalDate ago(int days) {
        return today.minusDays(days);
    }

    /** Five remittances of one agent to this test's collecting account (Synthetic Bank), each paying one day's sales exactly. */
    private void flows(String code) {
        agent(code);
        int[][] days = {{12, 10}, {6, 5}, {4, 3}, {2, 2}, {1, 0}};
        String[] modes = {"CHECK", "INSTAPAY", "CHECK", "ONCOLL", "PESONET"};
        String[] amounts = {"900.00", "1800.00", "2700.00", "3600.00", "4500.00"};
        var sales = new StringBuilder();
        var remit = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            var sold = ago(days[i][0]);
            sales.append(sold).append(',').append(sold).append(',').append(GAME).append(',').append(code).append(',').append(amounts[i]).append(",,\n");
            remit.append("CO").append(sfx).append(',').append(ago(days[i][1])).append(",FL").append(sfx).append('-').append(i + 1).append(',').append(code)
                    .append(",Synthetic,").append(branchCode).append(',').append(modes[i]).append(',').append(amounts[i]).append(',').append(sold).append('\n');
        }
        sales(sales.toString());
        remit(remit.toString());
    }

    private FloatNotOnUsReport.Report run(long user, LocalDate from, LocalDate asOf, String groupBy, String onUs, String clearing) {
        return Actors.as(user, () -> report.report(from, today, asOf, groupBy, new FloatNotOnUsReport.Filters("CO" + sfx, null, null, null, onUs, clearing)));
    }

    private void clearing(String ref, String instrument, String drawee, String status, LocalDate date, String reason) {
        new FloatDemoSupport(ctx).clearing(arAcct, "FL" + sfx + "-" + ref, instrument, drawee, "12345", status, date, reason, "Bank advice (test)");
    }

    @Test
    void classifiesFloatAndNotOnUsAndSummarises() {
        flows("FA" + sfx);
        // 1: check on another bank, cleared 9 days ago; 3: check on another bank, returned; 4: a check over the counter on the depository bank
        clearing("1", null, "Other Synthetic Bank", "CLEARED", ago(9), null);
        clearing("3", null, "Other Synthetic Bank", "RETURNED", ago(2), "Drawn against insufficient funds");
        clearing("4", "CHECK", "SYNTHETIC BANK, Inc.", "PENDING", null, null);

        var r = run(arAcct, ago(10), today, "CHANNEL", null, null);
        assertThat(r.definitions().placeholder()).isTrue();
        assertThat(r.definitions().ageingLabels()).containsExactly("0–1 day", "2 days", "3–5 days", "Over 5 days");
        Map<String, FloatNotOnUsReport.Transaction> tx = r.transactions().stream()
                .collect(Collectors.toMap(t -> t.bankRef().substring(t.bankRef().indexOf('-') + 1), Function.identity()));
        assertThat(tx).hasSize(5);

        assertThat(tx.get("1").notOnUs()).isTrue();
        assertThat(tx.get("1").clearing()).isEqualTo("CLEARED");
        assertThat(tx.get("1").clearedOn()).isEqualTo(ago(9));
        assertThat(tx.get("1").daysInFloat()).isEqualTo(1);
        assertThat(tx.get("2").notOnUs()).isTrue(); // InstaPay: from another bank, credited at once
        assertThat(tx.get("2").clearing()).isEqualTo("CLEARED");
        assertThat(tx.get("3").clearing()).isEqualTo("RETURNED");
        assertThat(tx.get("3").returnReason()).isEqualTo("Drawn against insufficient funds");
        assertThat(tx.get("4").notOnUs()).isFalse(); // drawn on the depository bank, whatever the spelling
        assertThat(tx.get("4").instrument()).isEqualTo("CHECK");
        assertThat(tx.get("4").clearing()).isIn("IN_FLOAT", "OVERDUE");
        assertThat(tx.get("4").daysInFloat()).isEqualTo(2);
        assertThat(tx.get("4").ageing()).isEqualTo("2 days");
        assertThat(tx.get("5").notOnUs()).isTrue(); // PESONet today: clears on the next banking day
        assertThat(tx.get("5").clearing()).isEqualTo("IN_FLOAT");
        assertThat(tx.get("5").ageing()).isEqualTo("0–1 day");

        var total = r.total();
        assertThat(total.count()).isEqualTo(5);
        assertThat(total.amount()).isEqualByComparingTo("13500.00");
        assertThat(total.onUs()).isEqualByComparingTo("3600.00");
        assertThat(total.notOnUs()).isEqualByComparingTo("9900.00");
        assertThat(total.floatCount()).isEqualTo(2);
        assertThat(total.inFloat().add(total.overdue())).isEqualByComparingTo("8100.00");
        assertThat(total.notOnUsInFloat()).isEqualByComparingTo("4500.00");
        assertThat(total.returned()).isEqualByComparingTo("2700.00");
        assertThat(total.cleared()).isEqualByComparingTo("2700.00");
        assertThat(total.ageing()).usingElementComparator(java.math.BigDecimal::compareTo).containsExactly(new java.math.BigDecimal("4500"),
                new java.math.BigDecimal("3600"), java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
        assertThat(r.groups()).extracting(FloatNotOnUsReport.Group::key).containsExactly("CHECK", "INSTAPAY", "ONCOLL", "PESONET");
        assertThat(r.groups().get(0).count()).isEqualTo(2); // the two checks deposited as checks
        assertThat(r.groups()).allSatisfy(g -> assertThat(r.transactions().stream().filter(t -> t.groupKey().equals(g.key())).count()).isEqualTo(g.count()));

        // the summaries and filters
        assertThat(run(arAcct, ago(10), today, "ON_US", null, null).groups()).extracting(FloatNotOnUsReport.Group::label).containsExactly("On-us", "Not-on-Us");
        assertThat(run(arAcct, ago(10), today, "BRANCH", null, null).groups()).singleElement().extracting(FloatNotOnUsReport.Group::key).isEqualTo(branchCode);
        assertThat(run(arAcct, ago(10), today, "AREA", null, null).groups()).singleElement().extracting(FloatNotOnUsReport.Group::key).isEqualTo(areaCode);
        assertThat(run(arAcct, ago(10), today, "DATE", null, null).groups()).hasSize(5);
        assertThat(run(arAcct, ago(10), today, "CHANNEL", "NOT_ON_US", "FLOAT").transactions()).extracting(FloatNotOnUsReport.Transaction::bankRef)
                .containsExactly("FL" + sfx + "-5");
        assertThat(run(arAcct, ago(10), today, "CHANNEL", null, "RETURNED").total().count()).isEqualTo(1);

        // as of ten days ago, the first check had not cleared yet
        var earlier = Actors.as(arAcct, () -> report.report(ago(10), ago(10), ago(10), "CHANNEL",
                new FloatNotOnUsReport.Filters("CO" + sfx, null, null, null, null, null)));
        assertThat(earlier.transactions()).singleElement().satisfies(t -> {
            assertThat(t.clearing()).isEqualTo("IN_FLOAT");
            assertThat(t.daysInFloat()).isZero();
        });
    }

    @Test
    void refusesBadClearingFacts() {
        flows("FB" + sfx);
        assertThatThrownBy(() -> clearing("3", null, "Other Synthetic Bank", "RETURNED", ago(2), null)).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("reason");
        assertThatThrownBy(() -> clearing("3", null, "Other Synthetic Bank", "CLEARED", ago(5), null)).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("between the remittance date and today");
        assertThatThrownBy(() -> clearing("3", null, null, "CLEARED", null, null)).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> clearing("3", "COINS", null, "PENDING", null, null)).isInstanceOf(Errors.RuleViolation.class);
        // a correction replaces the earlier facts
        clearing("3", null, "Other Synthetic Bank", "PENDING", null, null);
        clearing("3", null, "Other Synthetic Bank", "CLEARED", ago(2), null);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ar.remittance_clearing c JOIN ar.remittance r ON r.id = c.remittance_id WHERE r.bank_ref = :r")
                .param("r", "FL" + sfx + "-3").query(Integer.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> Actors.as(arAcct, () -> report.report(today, ago(1), null, null, null))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(arAcct, () -> report.report(null, null, null, "GAME", null))).isInstanceOf(Errors.RuleViolation.class);
    }

    /** A branch's AR staff see their own branch's remittances only, and cannot record clearing facts of another branch's. */
    @Test
    void aBranchSeesItsOwnRemittancesOnly() {
        flows("FC" + sfx);
        var org = new OrgFixtures(ctx);
        var area = org.typed(chief, "FQ" + sfx, "AREA", null, AccountingFixtures.EPOCH);
        var region = org.typed(chief, "FS" + sfx, "REGION", area, AccountingFixtures.EPOCH);
        var other = org.typed(chief, "FO" + sfx, "BRANCH", region, AccountingFixtures.EPOCH);
        var fx = new IdentityFixtures(ctx);
        var mine = fx.user("Branch AR Float " + sfx);
        fx.activeGrant(mine, "AR_ACCOUNTANT", scopes.idOf(branch).orElseThrow(), true);
        var theirs = fx.user("Other AR Float " + sfx);
        fx.activeGrant(theirs, "AR_ACCOUNTANT", scopes.idOf(other).orElseThrow(), true);

        assertThat(run(mine, ago(10), today, "CHANNEL", null, null).total().count()).isEqualTo(5);
        assertThat(run(theirs, ago(10), today, "CHANNEL", null, null).total().count()).isZero();
        assertThat(Actors.as(theirs, () -> report.report(ago(10), today, null, "BANK", null)).transactions())
                .noneMatch(t -> t.bankAccountCode().equals("CO" + sfx));
        assertThatThrownBy(() -> new FloatDemoSupport(ctx).clearing(theirs, "FL" + sfx + "-1", null, "Other Synthetic Bank", null, "CLEARED", ago(9),
                null, null)).isInstanceOf(Errors.NotFound.class);
        new FloatDemoSupport(ctx).clearing(mine, "FL" + sfx + "-1", null, "Other Synthetic Bank", null, "CLEARED", ago(9), null, null);
    }
}
