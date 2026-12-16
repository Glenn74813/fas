package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Revenue allocation (TOR 19, 20) and accounts receivable from agents (TOR 25) on SQL Server. Games, ratios, agents,
 * banks and amounts are synthetic test data, not PCSO's.
 */
@Tag("TOR-19.3")
@Tag("TOR-19.7")
@Tag("TOR-19.12")
@Tag("TOR-20.3")
@Tag("TOR-25.1.4")
@Tag("TOR-25.1.5")
@Tag("TOR-25.1.7")
@Tag("TOR-25.1.20")
class RevenueAndReceivablesIT extends ArItBase {

    @Test
    void salesAreAllocatedToFundsAndOpenAgentReceivables() {
        var code = "AG" + sfx;
        var agentId = agent(code);
        var d = today.minusDays(2);
        // drawn sale of 10,000 with 1,000 deductions; advance sale of 2,000 for the next day's draw
        sales(d + "," + d + "," + GAME + "," + code + ",10000.00,1000.00,9000.00\n" + d + "," + d.plusDays(1) + "," + GAME + "," + code + ",2000.00,,");

        var s = rev.allocation(revAcct, d, d, "AREA");
        assertThat(s.balanced()).isTrue();
        assertThat(s.areaCodes()).contains(areaCode);
        // the report covers every branch's sales that day; this test's own amounts are checked in the GL below
        assertThat(gl("1R-ARIT", "PRIZE")).isEqualByComparingTo("6600.00");     // 55% of 12,000
        assertThat(gl("1R-ARIT", "CHARITY")).isEqualByComparingTo("3600.00");   // 30%
        assertThat(gl("1R-ARIT", "OPERATING")).isEqualByComparingTo("800.00");  // 15% = 1,800, less the 1,000 deductions it bears
        assertThat(gl("5D-ARIT", "OPERATING")).isEqualByComparingTo("1000.00");
        assertThat(gl("4R-ARIT", "PRIZE")).isEqualByComparingTo("-5500.00");    // drawn sales are revenue
        assertThat(gl("2A-ARIT", "PRIZE")).isEqualByComparingTo("-1100.00");    // advance sales wait for their draw
        var balance = Actors.as(arAcct, () -> receivables.balance(today));
        assertThat(balance.rows().stream().filter(r -> r.agencyCode().equals(code)).map(ReceivableService.BalanceRow::open)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("11000.00");
        assertThat(balance.rows()).filteredOn(r -> r.agencyCode().equals(code)).extracting(ReceivableService.BalanceRow::category)
                .contains("PRINTING");

        // the same sales row uploaded again is a duplicate
        var dup = upload(revAcct, "SALES", SALES, d + "," + d + "," + GAME + "," + code + ",10000.00,1000.00,\n");
        assertThat(dup.duplicateRows()).isEqualTo(1);
        // sales for an agency not in the master file are refused
        var unknown = upload(revAcct, "SALES", SALES, d + "," + d + "," + GAME + ",NOPE" + sfx + ",10.00,,\n");
        assertThat(unknown.status()).isEqualTo("HAS_ERRORS");

        assertThat(rev.recognize(revAcct, today)).isGreaterThanOrEqualTo(1);
        assertThat(gl("2A-ARIT", "PRIZE")).isEqualByComparingTo("0");
        assertThat(gl("4R-ARIT", "PRIZE")).isEqualByComparingTo("-6600.00");
        assertThat(rev.advanceStatuses(revAcct, d, d)).contains("RECOGNIZED").doesNotContain("PENDING_DRAW");

        var ledger = Actors.as(arAcct, () -> receivables.ledger(agentId, d, today));
        assertThat(ledger.closing()).isEqualByComparingTo("11000.00");
        var aging = Actors.as(arAcct, () -> receivables.aging(today, List.of(1, 30)));
        assertThat(aging.rows()).filteredOn(r -> r.agencyCode().equals(code)).singleElement()
                .satisfies(r -> assertThat(r.buckets().get(1)).isEqualByComparingTo("11000.00"));
        assertThat(Actors.as(arAcct, () -> agents.list(areaCode, null, null, null))).extracting(AgentService.AgentView::agencyCode)
                .containsExactly(code);
        assertBalancesMatchLines();
    }

    /**
     * Increment 184: one upload spanning two sales dates posts one journal per date, each linked to the upload job, so
     * every date reaches the GL and the GL agrees with the agent's receivables (before, the second date's journal was
     * taken for the first's and never posted).
     */
    @Test
    void anUploadSpanningTwoSalesDatesPostsEachDate() {
        var code = "MD" + sfx;
        var agentId = agent(code);
        var d1 = today.minusDays(2);
        var d2 = today.minusDays(1);
        sales(d1 + "," + d1 + "," + GAME + "," + code + ",1000.00,,\n" + d2 + "," + d2 + "," + GAME + "," + code + ",3000.00,200.00,\n");

        // both dates are in the GL: 55% of 4,000 to the Prize Fund, the 200 deductions borne by the Operating Fund
        assertThat(gl("1R-ARIT", "PRIZE")).isEqualByComparingTo("2200.00");
        assertThat(gl("4R-ARIT", "PRIZE")).isEqualByComparingTo("-2200.00");
        assertThat(gl("1R-ARIT", "CHARITY")).isEqualByComparingTo("1200.00");
        assertThat(gl("1R-ARIT", "OPERATING")).isEqualByComparingTo("400.00");
        assertThat(gl("5D-ARIT", "OPERATING")).isEqualByComparingTo("200.00");
        // the subledger and the GL agree
        var receivable = gl("1R-ARIT", "PRIZE").add(gl("1R-ARIT", "CHARITY")).add(gl("1R-ARIT", "OPERATING"));
        assertThat(Actors.as(arAcct, () -> receivables.ledger(agentId, d1, today)).closing()).isEqualByComparingTo(receivable)
                .isEqualByComparingTo("3800.00");

        // one posted journal per date, dated that day, each linked to the upload job (the drilldown lists both under it)
        var job = jdbc.sql("""
                SELECT DISTINCT s.import_job FROM rev.sales_line s JOIN ar.agent a ON a.id = s.agent_id WHERE a.agency_code = :c""")
                .param("c", code).query(String.class).single();
        var journals = jdbc.sql("""
                SELECT j.posting_date, l.event, j.status FROM acct.posting_link l JOIN acct.journal j ON j.id = l.journal_id
                WHERE l.source_type = 'SALES_UPLOAD' AND l.source_ref = :r ORDER BY j.posting_date""").param("r", job)
                .query((rs, n) -> rs.getDate(1).toLocalDate() + " " + rs.getString(2) + " " + rs.getString(3)).list();
        assertThat(journals).containsExactly(d1 + " ALLOCATED_" + d1 + " POSTED", d2 + " ALLOCATED_" + d2 + " POSTED");
        // each sales line holds its own date's journal
        assertThat(jdbc.sql("SELECT COUNT(DISTINCT journal_id) FROM rev.sales_line WHERE import_job = :r").param("r", job).query(Long.class).single())
                .isEqualTo(2);
        assertBalancesMatchLines();
    }

    @Test
    void remittancesAreDistributedTransferredWithinAllocationAndResidualsWrittenOff() {
        var exact = "AX" + sfx;
        var shorter = "AY" + sfx;
        agent(exact);
        var shortId = agent(shorter);
        var d = today.minusDays(1);
        sales(d + "," + d + "," + GAME + "," + exact + ",1000.00,,\n" + d + "," + d + "," + GAME + "," + shorter + ",1000.00,,\n");
        assertThatThrownBy(() -> Actors.as(arAcct, () -> writeOffs.request(shortId, "too much")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "ABOVE_WRITE_OFF_THRESHOLD");

        var co = "CO" + sfx;
        var approved = jdbc.sql("SELECT COUNT(*) FROM cfg.config_version WHERE config_key = 'ar.remittance-allocation' AND status = 'APPROVED'")
                .query(Long.class).single() > 0;
        remit(co + "," + today + ",RX" + sfx + "," + exact + ",,," + "ONCOLL,1000.00," + d + "\n"
                + co + "," + today + ",RY" + sfx + "," + shorter + ",,," + "EPAY,999.50," + d + "\n"
                + co + "," + today + ",RZ" + sfx + ",ZZ" + sfx + ",Unknown agency,," + "ONCOLL,50.00,\n");
        assertThat(remittance("RX" + sfx).outcome()).isEqualTo("EXACT");
        assertThat(remittance("RZ" + sfx).status()).isEqualTo("UNMATCHED");
        if (!approved) {
            // short remittances wait until PCSO's rule is approved (TOR 25.1.6)
            assertThat(remittance("RY" + sfx).status()).isEqualTo("PENDING_RULE");
            new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(ctx).approved(cfgMaker, cfgApprover, "ar.remittance-allocation",
                    """
                    {"short":"PRO_RATA","fundPriority":[],"excess":"AGENT_CREDIT","excessFund":"OPERATING"}""", AccountingFixtures.EPOCH);
            Actors.as(arAcct, () -> remittances.retry(remittance("RY" + sfx).id()));
        }
        var y = remittance("RY" + sfx);
        assertThat(y.outcome()).isEqualTo("SHORT");
        assertThat(y.shortage()).isEqualByComparingTo("0.50");
        assertThat(y.applications().stream().map(RemittanceService.ApplicationView::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("999.50");

        // the unmatched remittance belongs to the agent who already paid: it is kept as the agent's credit
        Actors.as(arAcct, () -> remittances.assign(remittance("RZ" + sfx).id(), exact, "Bank mistyped the agency code"));
        assertThat(remittance("RZ" + sfx).outcome()).isEqualTo("EXCESS");
        assertThat(gl("2C-ARIT", "OPERATING")).isEqualByComparingTo("-50.00");
        assertThat(Actors.as(arAcct, () -> remittances.monitoring(today))).filteredOn(m -> m.agencyCode().equals(shorter)).singleElement()
                .satisfies(m -> assertThat(m.shortageOverage()).isEqualByComparingTo("0.50"));

        // transfers to the Charity Fund's account cannot exceed what was allocated to it (300 + 299.85)
        var charity = Actors.as(arAcct, () -> transfers.positions(collecting)).stream().filter(p -> p.fundCode().equals("CHARITY")).findFirst()
                .orElseThrow();
        assertThat(charity.available()).isEqualByComparingTo("599.85");
        assertThatThrownBy(() -> Actors.as(arAcct, () -> transfers.request(collecting, charityAccount, new BigDecimal("599.86"), today, null)))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "BEYOND_ALLOCATION");
        var t = Actors.as(arAcct, () -> transfers.request(collecting, charityAccount, new BigDecimal("599.85"), today, "T" + sfx));
        assertThatThrownBy(() -> Actors.as(arAcct, () -> transfers.request(collecting, charityAccount, new BigDecimal("0.01"), today, null)))
                .isInstanceOf(Errors.RuleViolation.class); // the pending transfer already uses the allocation
        new WorkflowFixtures(ctx).approve(AllocatedTransferService.WORKFLOW, t.id(), treasurer);
        assertThat(gl("1B-ARIT", "CHARITY")).isEqualByComparingTo("599.85");
        assertThat(gl("1T-ARIT", "CHARITY")).isEqualByComparingTo("0");

        // the 0.50 rounding residual is written off after approval
        var w = Actors.as(arAcct, () -> writeOffs.request(shortId, "Rounding difference on remittance RY" + sfx));
        assertThat(w.amount()).isEqualByComparingTo("0.50");
        new WorkflowFixtures(ctx).approve(WriteOffService.WORKFLOW, w.id(), arSup);
        assertThat(gl("5W-ARIT", "PRIZE").add(gl("5W-ARIT", "CHARITY")).add(gl("5W-ARIT", "OPERATING"))).isEqualByComparingTo("0.50");
        var ledger = Actors.as(arAcct, () -> receivables.ledger(shortId, d, today));
        assertThat(ledger.closing()).isEqualByComparingTo("0");
        assertThat(ledger.entries()).extracting(ReceivableService.LedgerEntry::kind).containsExactly("SALES", "REMITTANCE", "WRITE_OFF");
        assertThat(gl("1R-ARIT", "PRIZE").add(gl("1R-ARIT", "CHARITY")).add(gl("1R-ARIT", "OPERATING"))).isEqualByComparingTo("0");
        assertBalancesMatchLines();
    }
}
