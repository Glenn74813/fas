package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.revenueallocation.internal.RevTestSupport;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Recalculation of posted revenue allocation (MP 8.1-10) on SQL Server, only through an approved request: corrected
 * ratios approved after the sales were allocated are applied to them, the agents' unpaid receivables are split anew and
 * the differences are posted. The test's own game RLIT_GAME gets its ratios in two setting versions that keep
 * ARIT_GAME's unchanged; all figures are synthetic.
 */
@Tag("MP-8.1-10")
class RevenueReallocationIT extends ArItBase {

    static final String GAME_RL = "RLIT_GAME";

    static String rules(String prize, String charity) {
        return RULES.substring(0, RULES.lastIndexOf(']')) + """
                ,{"game":"RLIT_GAME","rounding":"HALF_UP","deductionsBorneBy":"OPERATING/OPERATING","shares":[
                  {"fund":"PRIZE","category":"PRIZE","rate":%s},{"fund":"CHARITY","category":"CHARITY","rate":%s},
                  {"fund":"OPERATING","category":"OPERATING","rate":0.15}]}]""".formatted(prize, charity);
    }

    @Test
    void approvedCorrectedRatiosAreAppliedToPostedSalesAndTheirReceivables() {
        var cfg = new ConfigTestSupport(ctx);
        synchronized (RevenueReallocationIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM rev.game WHERE code = :g").param("g", GAME_RL).query(Long.class).single() == 0) {
                rev.game(revAcct, GAME_RL);
                cfg.approved(cfgMaker, cfgApprover, "rev.allocation-rules", rules("0.55", "0.30"), today.minusDays(20));
            }
        }
        var a = "RA" + sfx;
        var b = "RB" + sfx;
        agent(a);
        agent(b);
        var d = today.minusDays(3);
        sales(d + "," + d + "," + GAME_RL + "," + a + ",10000.00,1000.00,9000.00\n" + d + "," + d + "," + GAME_RL + "," + b + ",4000.00,,4000.00");
        assertThat(gl("1R-ARIT", "PRIZE")).isEqualByComparingTo("7700.00");   // 55% of 14,000
        // nothing to recalculate while the sales use the ratios in force
        assertThatThrownBy(() -> rev.previewReallocation(revAcct, GAME_RL, d)).isInstanceOf(Errors.RuleViolation.class);

        // PCSO approves corrected ratios effective ten days ago: 50% Prize, 35% Charity
        cfg.approved(cfgMaker, cfgApprover, "rev.allocation-rules", rules("0.50", "0.35"), today.minusDays(10));
        var preview = rev.previewReallocation(revAcct, GAME_RL, d);
        assertThat(preview.changedLines()).isEqualTo(2);
        assertThat(preview.blockedAgencies()).isEmpty();

        // a collection already applied on agent B's sales blocks it (simulated on the receivable)
        jdbc.sql("UPDATE r SET open_amount = open_amount - 1 FROM ar.receivable r JOIN ar.agent g ON g.id = r.agent_id WHERE g.agency_code = :c AND r.fund_code = 'PRIZE'")
                .param("c", b).update();
        assertThat(rev.previewReallocation(revAcct, GAME_RL, d).blockedAgencies()).containsExactly(b);
        assertThatThrownBy(() -> rev.requestReallocation(revAcct, GAME_RL, d, today, "Corrected ratios")).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining(b);
        jdbc.sql("UPDATE r SET open_amount = amount FROM ar.receivable r JOIN ar.agent g ON g.id = r.agent_id WHERE g.agency_code = :c").param("c", b).update();

        // the request needs a reason, waits alone, and is approved by someone else
        assertThatThrownBy(() -> rev.requestReallocation(revAcct, GAME_RL, d, today, " ")).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> rev.requestReallocation(arAcct, GAME_RL, d, today, "x")).isInstanceOf(Errors.Forbidden.class);
        var id = rev.requestReallocation(revAcct, GAME_RL, d, today, "Ratios corrected by Board Resolution (synthetic) effective " + today.minusDays(10));
        assertThat(rev.reallocation(revAcct, id).status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> rev.requestReallocation(revAcct, GAME_RL, d, today, "again")).isInstanceOf(Errors.Conflict.class);
        var wf = new WorkflowFixtures(ctx);
        assertThatThrownBy(() -> wf.approve(RevTestSupport.reallocationWorkflow(), id, revAcct)).isInstanceOf(DomainException.class);
        wf.approve(RevTestSupport.reallocationWorkflow(), id, arSup);

        var state = rev.reallocation(revAcct, id);
        assertThat(state.status()).isEqualTo("POSTED");
        assertThat(state.journalId()).isNotNull();
        assertThat(state.prizeOldGross()).isEqualByComparingTo("7700.00");
        assertThat(state.prizeNewGross()).isEqualByComparingTo("7000.00");
        assertThat(gl("1R-ARIT", "PRIZE")).isEqualByComparingTo("7000.00");
        assertThat(gl("1R-ARIT", "CHARITY")).isEqualByComparingTo("4900.00");
        assertThat(gl("1R-ARIT", "OPERATING")).isEqualByComparingTo("1100.00");  // 2,100 less the 1,000 deductions, unchanged
        assertThat(gl("4R-ARIT", "PRIZE")).isEqualByComparingTo("-7000.00");
        var open = Actors.as(arAcct, () -> receivables.balance(today)).rows().stream().filter(r -> r.agencyCode().equals(a))
                .collect(java.util.stream.Collectors.toMap(r -> r.fundCode() + "/" + r.category(), ReceivableService.BalanceRow::open, BigDecimal::add));
        assertThat(open.get("PRIZE/PRIZE")).isEqualByComparingTo("5000.00");
        assertThat(open.get("CHARITY/CHARITY")).isEqualByComparingTo("3500.00");
        assertThat(open.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("9000.00");
        // the sales now use the corrected ratios: nothing more to recalculate
        assertThatThrownBy(() -> rev.previewReallocation(revAcct, GAME_RL, d)).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("already allocated");
        assertBalancesMatchLines();
    }
}
