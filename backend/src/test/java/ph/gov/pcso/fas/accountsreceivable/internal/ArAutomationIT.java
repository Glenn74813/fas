package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * The AR steps that now run as scheduled jobs (process inventory §3, §6 item 7): overdue penalties, dunning letters,
 * advance-sales recognition and agents' credits applied to later dues (CL-068c). Each job is run as the scheduler runs
 * it (no user): it runs once per day (a second firing finds the day claimed; a failed day is claimed again and does
 * not charge twice), posts the expected entries, and the agent's subsidiary ledger agrees with the GL. Synthetic data.
 */
@Tag("TOR-25.1.11")
@Tag("TOR-25.1.17")
@Tag("TOR-25.1.18")
@Tag("TOR-19.5")
@Tag("TOR-20.3")
@Tag("TOR-25.1.6")
class ArAutomationIT extends ArItBase {

    @Autowired
    ArJobs jobs;
    @Autowired
    LetterService letters;
    @Autowired
    PenaltyService penalties;

    @BeforeEach
    void setUpJobs() {
        var acct = new AccountingFixtures(ctx);
        var cfg = new ConfigTestSupport(ctx);
        synchronized (ArItBase.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '4P-ARIT'").query(Long.class).single() == 0) {
                rule(acct, "AR_PENALTY", "INCOME", acct.account(controller, "4P-ARIT", "INCOME", null, true, false, null));
                rule(acct, "AR_FEE", "INCOME", acct.account(controller, "4F-ARIT", "INCOME", null, true, false, null));
                cfg.approved(cfgMaker, cfgApprover, "ar.penalty-rules", CollectionsAndEmployeesIT.PENALTIES, AccountingFixtures.EPOCH);
                cfg.approved(cfgMaker, cfgApprover, "ar.letter-templates", CollectionsAndEmployeesIT.TEMPLATES, AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'AR_LETTER'").query(Long.class).single() == 0) {
                cfg.series(cfgMaker, cfgApprover, "AR_LETTER", "AR_LETTER", "AR_LETTER", List.of(), "LTR-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.config_version WHERE config_key = 'ar.remittance-allocation' AND status = 'APPROVED'")
                    .query(Long.class).single() == 0) {
                cfg.approved(cfgMaker, cfgApprover, "ar.remittance-allocation", """
                        {"short":"PRO_RATA","fundPriority":[],"excess":"AGENT_CREDIT","excessFund":"OPERATING"}""", AccountingFixtures.EPOCH);
            }
        }
    }

    /** Forgets the job's run of today, as if the day had not been run yet (the tests share one database). */
    private void unclaim(String job) {
        jdbc.sql("DELETE FROM ar.scheduled_run WHERE job = :j AND run_date = :d").param("j", job).param("d", today).update();
    }

    private void failed(String job) {
        jdbc.sql("UPDATE ar.scheduled_run SET outcome = 'FAILED' WHERE job = :j AND run_date = :d").param("j", job).param("d", today).update();
    }

    private BigDecimal receivableGl() {
        return gl("1R-ARIT", "PRIZE").add(gl("1R-ARIT", "CHARITY")).add(gl("1R-ARIT", "OPERATING"));
    }

    @Test
    void penaltiesAreAssessedOnceADayAndAgreeWithTheLedger() {
        var code = "JP" + sfx;
        var agentId = agent(code);
        var d = today.minusDays(40);
        sales(d + "," + d + "," + GAME + "," + code + ",1000.00,,\n");
        unclaim(ArJobs.PENALTIES);

        var first = jobs.penalties();
        assertThat(first.ran()).isTrue();
        assertThat(first.outcome()).isEqualTo("DONE");
        assertThat(first.reference()).isNotNull();
        // 2% on each open item 30 days overdue: 11.00 + 6.00 + 2.40 + 0.60, posted Dr receivable / Cr penalty income
        assertThat(gl("1R-ARIT", "OPERATING")).isEqualByComparingTo("170.00");
        assertThat(gl("4P-ARIT", "OPERATING")).isEqualByComparingTo("-20.00");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM acct.posting_link l JOIN acct.journal j ON j.id = l.journal_id
                WHERE l.source_type = 'PENALTY_ASSESSMENT' AND j.public_id = :j AND j.status = 'POSTED'""")
                .param("j", UUID.fromString(first.reference())).query(Long.class).single()).isEqualTo(1);

        // a second firing the same day does nothing
        var second = jobs.penalties();
        assertThat(second.ran()).isFalse();
        // a day claimed again after a failure charges nothing twice
        failed(ArJobs.PENALTIES);
        var again = jobs.penalties();
        assertThat(again.ran()).isTrue();
        assertThat(gl("4P-ARIT", "OPERATING")).isEqualByComparingTo("-20.00");
        assertThat(Actors.as(arAcct, () -> penalties.preview(today)).rows()).noneMatch(r -> r.agencyCode().equals(code));
        assertThat(jdbc.sql("SELECT outcome FROM ar.scheduled_run WHERE job = 'PENALTIES' AND run_date = :d").param("d", today)
                .query(String.class).single()).isIn("DONE", "NOTHING");

        var ledger = Actors.as(arAcct, () -> receivables.ledger(agentId, d, today));
        assertThat(ledger.closing()).isEqualByComparingTo("1020.00").isEqualByComparingTo(receivableGl());
        assertThat(ledger.entries()).extracting(ReceivableService.LedgerEntry::kind).contains("SALES", "PENALTY");
        assertBalancesMatchLines();
    }

    @Test
    void dunningLettersAreDraftedOnceAndReleasedOnlyAfterApproval() {
        var code = "JD" + sfx;
        agent(code);
        var d = today.minusDays(40);
        sales(d + "," + d + "," + GAME + "," + code + ",1000.00,,\n");
        unclaim(ArJobs.DUNNING_AGENT);

        var first = jobs.dunning("AGENT");
        assertThat(first.ran()).isTrue();
        assertThat(first.outcome()).isEqualTo("DONE");
        var batchId = UUID.fromString(first.reference());
        var batch = Actors.as(arAcct, () -> letters.batch(batchId));
        assertThat(batch.status()).isEqualTo("DRAFT");
        assertThat(batch.criteria()).isEqualTo("Drafted by the weekly dunning job");
        var mine = batch.items().stream().filter(l -> l.debtorCode().equals(code)).findFirst().orElseThrow();
        assertThat(mine.templateCode()).isEqualTo("D30");
        assertThat(mine.amountDue()).isEqualByComparingTo("1000.00");
        assertThat(mine.letterNo()).isNull();
        assertThat(jdbc.sql("SELECT generated_by FROM ar.letter_batch WHERE public_id = :b AND created_by IS NULL").param("b", batchId)
                .query(String.class).single()).isEqualTo("SCHEDULE");

        // once per day; a day claimed again does not draft the same letter twice
        assertThat(jobs.dunning("AGENT").ran()).isFalse();
        failed(ArJobs.DUNNING_AGENT);
        assertThat(jobs.dunning("AGENT").ran()).isTrue();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM ar.letter l JOIN ar.agent a ON a.id = l.debtor_id WHERE l.debtor_type = 'AGENT' AND a.agency_code = :c""")
                .param("c", code).query(Long.class).single()).isEqualTo(1);
        // the employees' run is its own job of the day
        unclaim(ArJobs.DUNNING_EMPLOYEE);
        assertThat(jobs.dunning("EMPLOYEE").outcome()).isIn("DONE", "NOTHING");

        // release still goes through AR_LETTER_RELEASE: submitted by a person, approved by another, then numbered
        Actors.as(arAcct, () -> letters.submit(batchId));
        assertThat(Actors.as(arAcct, () -> letters.batch(batchId)).status()).isEqualTo("PENDING_RELEASE");
        new WorkflowFixtures(ctx).approve(LetterService.WORKFLOW, batchId, arSup);
        var released = Actors.as(arAcct, () -> letters.batch(batchId)).items().stream().filter(l -> l.debtorCode().equals(code)).findFirst()
                .orElseThrow();
        assertThat(released.status()).isEqualTo("RELEASED");
        assertThat(released.letterNo()).startsWith("LTR-");
    }

    @Test
    void advanceSalesAreRecognizedByTheEveningJobOnce() {
        var code = "JA" + sfx;
        var agentId = agent(code);
        var d = today.minusDays(2);
        // an advance sale of 1,000 for the next day's draw (held yesterday)
        sales(d + "," + d.plusDays(1) + "," + GAME + "," + code + ",1000.00,,\n");
        assertThat(gl("2A-ARIT", "PRIZE")).isEqualByComparingTo("-550.00");
        assertThat(rev.advanceStatuses(revAcct, d, d)).contains("PENDING_DRAW");

        assertThat(rev.recognizeByJob()).isGreaterThanOrEqualTo(1);
        assertThat(gl("2A-ARIT", "PRIZE")).isEqualByComparingTo("0");
        assertThat(gl("4R-ARIT", "PRIZE")).isEqualByComparingTo("-550.00");
        assertThat(gl("4R-ARIT", "CHARITY")).isEqualByComparingTo("-300.00");
        assertThat(rev.advanceStatuses(revAcct, d, d)).contains("RECOGNIZED").doesNotContain("PENDING_DRAW");
        // a second run (another node, or the next evening) finds nothing to recognize and posts nothing
        assertThat(rev.recognizeByJob()).isZero();
        assertThat(gl("4R-ARIT", "PRIZE")).isEqualByComparingTo("-550.00");
        // the receivable is untouched by recognition: the ledger still agrees with the GL
        assertThat(Actors.as(arAcct, () -> receivables.ledger(agentId, d, today)).closing()).isEqualByComparingTo("1000.00")
                .isEqualByComparingTo(receivableGl());
        assertBalancesMatchLines();
    }

    @Test
    void agentCreditsPayLaterDuesOnceAndMoveTheCollectionToTheDuesFunds() {
        var code = "JC" + sfx;
        var agentId = agent(code);
        var d1 = today.minusDays(3);
        var d2 = today.minusDays(1);
        sales(d1 + "," + d1 + "," + GAME + "," + code + ",1000.00,,\n");
        // 1,500 remitted for 1,000 due: the 500 excess is kept as the agent's credit in the Operating Fund
        remit("CO" + sfx + "," + d1 + ",JC" + sfx + "," + code + ",,,ONCOLL,1500.00," + d1 + "\n");
        var remitted = Actors.as(arAcct, () -> remittances.list(d1, d1)).stream().filter(r -> r.bankRef().equals("JC" + sfx)).findFirst().orElseThrow();
        assertThat(remitted.outcome()).isEqualTo("EXCESS");
        assertThat(remitted.excessKind()).isEqualTo("CREDIT");
        assertThat(gl("2C-ARIT", "OPERATING")).isEqualByComparingTo("-500.00");
        // later dues of 1,000
        sales(d2 + "," + d2 + "," + GAME + "," + code + ",1000.00,,\n");
        assertThat(receivableGl()).isEqualByComparingTo("1000.00");
        assertThat(Actors.as(arAcct, () -> receivables.ledger(agentId, d1, today)).agentCredit()).isEqualByComparingTo("500.00");
        unclaim(ArJobs.AGENT_CREDITS);

        var first = jobs.agentCredits();
        assertThat(first.ran()).isTrue();
        assertThat(first.outcome()).isEqualTo("DONE");
        // Dr agent credit / Cr receivable: the credit is used up and 500 of the dues are paid
        assertThat(gl("2C-ARIT", "OPERATING")).isEqualByComparingTo("0");
        assertThat(receivableGl()).isEqualByComparingTo("500.00");
        var journal = jdbc.sql("""
                SELECT DISTINCT x.journal_id FROM ar.agent_credit_application x JOIN ar.agent a ON a.id = x.agent_id WHERE a.agency_code = :c""")
                .param("c", code).query(UUID.class).single();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM acct.posting_link l JOIN acct.journal j ON j.id = l.journal_id
                WHERE l.source_type = 'AGENT_CREDIT' AND j.public_id = :j AND j.status = 'POSTED'""").param("j", journal).query(Long.class).single())
                .isEqualTo(1);
        // every fund of the journal balances: a due of another fund than the credit's took the collection with it
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM (SELECT l.fund_code FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id WHERE j.public_id = :j
                GROUP BY l.fund_code HAVING SUM(l.debit) <> SUM(l.credit)) x""").param("j", journal).query(Long.class).single()).isZero();
        // the collection of 1,500 stays whole across the funds, and each fund's allocated position agrees with its GL
        var funds = List.of("PRIZE", "CHARITY", "OPERATING");
        assertThat(funds.stream().map(f -> gl("1T-ARIT", f)).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1500.00");
        var positions = Actors.as(arAcct, () -> transfers.positions(collecting));
        for (var f : funds) {
            var allocated = positions.stream().filter(p -> p.fundCode().equals(f)).map(AllocatedTransferService.FundPosition::allocated).findFirst()
                    .orElse(BigDecimal.ZERO);
            assertThat(allocated).as(f).isEqualByComparingTo(gl("1T-ARIT", f));
        }

        // the agent's ledger shows the credit applied, holds no more credit, and agrees with the GL
        var ledger = Actors.as(arAcct, () -> receivables.ledger(agentId, d1, today));
        assertThat(ledger.entries()).extracting(ReceivableService.LedgerEntry::kind).containsSubsequence("SALES", "REMITTANCE", "SALES", "AGENT_CREDIT");
        assertThat(ledger.entries().stream().filter(e -> e.kind().equals("AGENT_CREDIT")).map(ReceivableService.LedgerEntry::credit)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("500.00");
        assertThat(ledger.agentCredit()).isEqualByComparingTo("0");
        assertThat(ledger.closing()).isEqualByComparingTo("500.00").isEqualByComparingTo(receivableGl());

        // once a day; a day claimed again applies nothing twice
        assertThat(jobs.agentCredits().ran()).isFalse();
        failed(ArJobs.AGENT_CREDITS);
        assertThat(jobs.agentCredits().ran()).isTrue();
        assertThat(jdbc.sql("""
                SELECT SUM(x.amount) FROM ar.agent_credit_application x JOIN ar.agent a ON a.id = x.agent_id WHERE a.agency_code = :c""")
                .param("c", code).query(BigDecimal.class).single()).isEqualByComparingTo("500.00");
        assertThat(receivableGl()).isEqualByComparingTo("500.00");
        assertBalancesMatchLines();
    }
}
