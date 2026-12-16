package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 182 (TOR 25.1.6, register MP-8.2-04): short and excess remittances are distributed by the approved demo
 * version of {@code ar.remittance-allocation} (oldest draw first, the partly paid day pro rata over its funds; an excess
 * to the agent's later dues, then kept as credit, or refundable when the agent is no longer active), the rule used is
 * shown with the remittance, and without an approved version the remittance still waits as an exception. Agents,
 * banks and amounts are synthetic test data, not PCSO's.
 */
@Tag("TOR-25.1.5")
@Tag("TOR-25.1.6")
@Tag("MP-8.2-04")
class RemittanceAllocationIT extends ArItBase {

    private static volatile boolean ruleReady;

    /** The demo rule, approved from today unless it is already the version in force (setting keys are global). */
    @BeforeEach
    void demoRule() {
        synchronized (RemittanceAllocationIT.class) {
            if (ruleReady) {
                return;
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '2F-ARIT'").query(Long.class).single() == 0) {
                var acct = new AccountingFixtures(ctx);
                rule(acct, "REMITTANCE", "AGENT_REFUND", acct.account(controller, "2F-ARIT", "LIABILITY", null, true, false, null));
            }
            var inForce = jdbc.sql("""
                    SELECT value_text FROM cfg.config_version WHERE config_key = 'ar.remittance-allocation' AND scope_ref = '' AND status = 'APPROVED'
                    AND effective_from <= :d AND (effective_to IS NULL OR effective_to >= :d)""").param("d", today).query(String.class).optional();
            if (inForce.isEmpty() || !inForce.get().equals(ArConfigSchemas.DEFAULT_REMITTANCE_RULE)) {
                new ConfigTestSupport(ctx).approved(cfgMaker, cfgApprover, "ar.remittance-allocation", ArConfigSchemas.DEFAULT_REMITTANCE_RULE, today);
            }
            ruleReady = true;
        }
    }

    @Test
    void aShortRemittancePaysTheOldestDrawFirstAndSharesThePartlyPaidDay() {
        var code = "SA" + sfx;
        var agentId = agent(code);
        var d1 = today.minusDays(2);
        var d2 = today.minusDays(1);
        // one upload per sales date: an upload spanning several dates posts only its first date's journal (SalesService, a known defect)
        sales(d1 + "," + d1 + "," + GAME + "," + code + ",1000.00,,\n");
        sales(d2 + "," + d2 + "," + GAME + "," + code + ",1000.00,,\n");

        remit("CO" + sfx + "," + today + ",RS" + sfx + "," + code + ",,,ONCOLL,1500.00," + d2 + "\n");
        var r = remittance("RS" + sfx);
        assertThat(r.status()).isEqualTo("APPLIED");
        assertThat(r.outcome()).isEqualTo("SHORT");
        assertThat(r.amountDue()).isEqualByComparingTo("2000.00");
        assertThat(r.shortage()).isEqualByComparingTo("500.00");
        // the first day is paid in full; the second day's 500 is shared 55/30/12/3 over its funds
        assertThat(r.applications().stream().filter(a -> a.businessDate().equals(d1)).map(RemittanceService.ApplicationView::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1000.00");
        assertThat(r.applications()).filteredOn(a -> a.businessDate().equals(d2) && a.fundCode().equals("PRIZE")).singleElement()
                .satisfies(a -> assertThat(a.amount()).isEqualByComparingTo("275.00"));
        assertThat(r.applications()).filteredOn(a -> a.businessDate().equals(d2) && a.fundCode().equals("CHARITY")).singleElement()
                .satisfies(a -> assertThat(a.amount()).isEqualByComparingTo("150.00"));
        // the rule used is shown with the remittance
        assertThat(r.rule()).isNotNull();
        assertThat(r.rule().name()).contains("(demo)");
        assertThat(r.rule().shortMethod()).isEqualTo("OLDEST_DRAW_PRO_RATA");
        assertThat(r.rule().basis()).contains("agency agreement");
        // the unpaid 500 stays the agent's receivable (and falls under the late remittance penalty)
        assertThat(Actors.as(arAcct, () -> receivables.ledger(agentId, d1, today)).closing()).isEqualByComparingTo("500.00");
        assertThat(gl("1R-ARIT", "PRIZE")).isEqualByComparingTo("275.00");
        assertThat(gl("1T-ARIT", "PRIZE")).isEqualByComparingTo("825.00");
        assertBalancesMatchLines();
    }

    @Test
    void anExcessPaysTheAgentsLaterDuesThenIsKeptAsCredit() {
        var code = "SB" + sfx;
        agent(code);
        var d1 = today.minusDays(2);
        // 1,000 due for the week to d1; 200 of later sales (today's draw) not yet due
        sales(d1 + "," + d1 + "," + GAME + "," + code + ",1000.00,,\n");
        sales(today + "," + today + "," + GAME + "," + code + ",200.00,,\n");

        remit("CO" + sfx + "," + today + ",RE" + sfx + "," + code + ",,,EPAY,1300.00," + d1 + "\n");
        var r = remittance("RE" + sfx);
        assertThat(r.outcome()).isEqualTo("EXCESS");
        assertThat(r.amountDue()).isEqualByComparingTo("1000.00");
        assertThat(r.appliedAmount()).isEqualByComparingTo("1200.00");
        assertThat(r.applications()).anyMatch(a -> a.businessDate().equals(today));
        assertThat(r.excessAmount()).isEqualByComparingTo("100.00");
        assertThat(r.excessKind()).isEqualTo("CREDIT");
        assertThat(r.rule().excess()).isEqualTo("LATER_DUES_THEN_CREDIT");
        assertThat(gl("2C-ARIT", "OPERATING")).isEqualByComparingTo("-100.00");
        assertThat(gl("1R-ARIT", "PRIZE")).isEqualByComparingTo("0");
        assertThat(Actors.as(arAcct, () -> remittances.monitoring(today))).filteredOn(m -> m.agencyCode().equals(code)).singleElement()
                .satisfies(m -> assertThat(m.shortageOverage()).isEqualByComparingTo("-300.00"));
        assertBalancesMatchLines();
    }

    @Test
    void theExcessOfAnAgentNoLongerActiveIsRefundable() {
        var code = "SC" + sfx;
        var id = agent(code);
        Actors.as(arAcct, () -> agents.update(id, new AgentService.AgentInput(code, "Synthetic Agency " + code, branchCode, "individual",
                "SURETY", new BigDecimal("50000.00"), today.plusYears(1), null, today.plusYears(2), "Test address", "agent@example.test",
                "0917", false)));

        remit("CO" + sfx + "," + today + ",RF" + sfx + "," + code + ",,,ONCOLL,200.00,\n");
        var r = remittance("RF" + sfx);
        assertThat(r.outcome()).isEqualTo("EXCESS");
        assertThat(r.excessAmount()).isEqualByComparingTo("200.00");
        assertThat(r.excessKind()).isEqualTo("REFUND");
        assertThat(gl("2F-ARIT", "OPERATING")).isEqualByComparingTo("-200.00");
        assertThat(gl("2C-ARIT", "OPERATING")).isEqualByComparingTo("0");
        assertBalancesMatchLines();
    }

    @Test
    void withoutAnApprovedRuleAShortOrExcessRemittanceWaitsAsAnException() {
        // a date before every approved version of the setting: no rule is in force
        var first = jdbc.sql("""
                SELECT MIN(effective_from) FROM cfg.config_version WHERE config_key = 'ar.remittance-allocation' AND scope_ref = '' AND status = 'APPROVED'""")
                .query(LocalDate.class).single();
        var before = first.minusDays(1);
        assertThat(Actors.as(arAcct, () -> remittances.ruleInForce(before))).isEmpty();
        assertThat(Actors.as(arAcct, () -> remittances.ruleInForce(today))).hasValueSatisfying(v -> assertThat(v.name()).contains("(demo)"));

        var code = "SD" + sfx;
        agent(code);
        remit("CO" + sfx + "," + before + ",RN" + sfx + "," + code + ",,,ONCOLL,100.00,\n");
        var r = Actors.as(arAcct, () -> remittances.list(before, before)).stream().filter(x -> x.bankRef().equals("RN" + sfx)).findFirst().orElseThrow();
        assertThat(r.status()).isEqualTo("PENDING_RULE");
        assertThat(r.exceptionNote()).contains("no approved rule");
        assertThat(r.rule()).isNull();
        assertThat(r.journalId()).isNull();
        assertThat(Actors.as(arAcct, () -> remittances.exceptions())).extracting(RemittanceService.RemittanceView::bankRef).contains("RN" + sfx);
    }
}
