package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.documents.internal.SupportingDocumentsTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 160: the editable write-off policy (ar.writeoff-policy) and write-off requests under it — refused with what is
 * missing, routed by amount band, posted against the allowance, waiting for the COA decision above band 1, recovered —
 * plus the policy form's checks and preview. A synthetic test policy (no age or dormancy minimum) so receivables made
 * today can be written off; the placeholder's ten-year rule is checked through the preview.
 */
@Tag("db")
class WriteOffPolicyIT extends ArItBase {

    static final String POLICY = """
            {"basis":"WriteOffPolicyIT synthetic policy (test)","method":"ALLOWANCE",
             "documentKinds":[{"code":"SL","name":"Subsidiary ledger and schedule of the account"},{"code":"LOCATE","name":"Certification that the debtor cannot be located"},
               {"code":"LEGAL","name":"Legal opinion that the claim has prescribed"}],
             "grounds":[{"code":"CANNOT_LOCATE","name":"Debtor cannot be located","documents":["SL","LOCATE"]},
               {"code":"PRESCRIBED","name":"Claim has prescribed","documents":["SL","LEGAL"]}],
             "types":[{"type":"AGENT","enabled":true,"minAgeYears":0,"minAgeDays":0,"dormantYears":0,"grounds":["CANNOT_LOCATE","PRESCRIBED"],"accounts":[]},
               {"type":"OTHER","enabled":true,"minAgeYears":0,"minAgeDays":0,"dormantYears":0,"grounds":["PRESCRIBED"],"accounts":["1O-WOIT"]}],
             "bands":[{"upTo":100000,"authority":"Test authority inside PCSO","external":false,"steps":["AR Supervisor review","Chief Accountant certification"]},
               {"authority":"COA Cluster Director (test)","external":true,"steps":["AR Supervisor review","Chief Accountant certification","Legal review","General Manager approval"]}]}""";

    @Autowired
    WriteOffRequestService service;
    @Autowired
    WriteOffDocuments printed;
    @Autowired
    ArSettings settings;

    long legal, gm;
    SupportingDocumentsTestSupport docs;

    @BeforeEach
    void setUpPolicy() {
        var fx = new IdentityFixtures(ctx);
        legal = user(fx, "Legal Officer", "LEGAL_COLLECTION_OFFICER");
        gm = user(fx, "General Manager", "GENERAL_MANAGER");
        docs = new SupportingDocumentsTestSupport(ctx);
        synchronized (WriteOffPolicyIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '1W-WOIT'").query(Long.class).single() == 0) {
                var acct = new AccountingFixtures(ctx);
                rule(acct, "AR_WRITE_OFF", "ALLOWANCE", acct.account(controller, "1W-WOIT", "ASSET", null, true, false, null));
                rule(acct, "AR_WRITE_OFF", "RECOVERY_INCOME", acct.account(controller, "4W-WOIT", "INCOME", null, true, false, null));
                rule(acct, "AR_WRITE_OFF", "COLLECTION", acct.account(controller, "1C-WOIT", "ASSET", null, true, false, null));
                acct.account(controller, "1O-WOIT", "ASSET", null, true, false, null);
                new ConfigTestSupport(ctx).approved(cfgMaker, cfgApprover, ArSettings.WRITE_OFF_POLICY, POLICY, AccountingFixtures.EPOCH);
            }
        }
    }

    @Test
    void agentRequestIsRefusedUntilItsDocumentsAreFiledThenApprovedPostedAndRecovered() {
        var code = "WA" + sfx;
        var agentId = agent(code);
        var d = today.minusDays(1);
        sales(d + "," + d + "," + GAME + "," + code + ",1000.00,,\n");

        var draft = Actors.as(arAcct, () -> service.create(new WriteOffRequestService.RequestInput("AGENT", agentId, null, null, null, "CANNOT_LOCATE",
                "Agency closed; demand letters returned unclaimed", null)));
        assertThat(draft.status()).isEqualTo("DRAFT");
        assertThat(draft.lines()).hasSize(4);
        assertThat(draft.amount()).isEqualByComparingTo("1000.00");
        assertThat(draft.check().missingDocuments()).containsExactly("Subsidiary ledger and schedule of the account",
                "Certification that the debtor cannot be located");

        // refused for missing documents; what is missing stays on the request
        assertThatThrownBy(() -> Actors.as(arAcct, () -> service.submit(draft.id()))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "WRITE_OFF_NOT_ELIGIBLE")
                .hasMessageContaining("Missing document: Certification that the debtor cannot be located");
        var refused = Actors.as(arAcct, () -> service.get(draft.id()));
        assertThat(refused.status()).isEqualTo("DRAFT");
        assertThat(refused.lastCheck()).contains("Missing document: Subsidiary ledger and schedule of the account");
        assertThat(refused.refusedAt()).isNotNull();
        // a second request for the same agent's receivables is refused while this one is open
        assertThatThrownBy(() -> Actors.as(arAcct, () -> service.create(new WriteOffRequestService.RequestInput("AGENT", agentId, null, null, null,
                "PRESCRIBED", "again", null)))).isInstanceOf(Errors.Conflict.class);

        docs.attach(arAcct, WriteOffRequestDocuments.OWNER, draft.id().toString(), "Subsidiary ledger and schedule of the account");
        docs.attach(arAcct, WriteOffRequestDocuments.OWNER, draft.id().toString(), "Certification that the debtor cannot be located");
        var submitted = Actors.as(arAcct, () -> service.submit(draft.id()));
        assertThat(submitted.status()).isEqualTo("PENDING");
        assertThat(submitted.bandNo()).isEqualTo(1);
        assertThat(submitted.bandAuthority()).isEqualTo("Test authority inside PCSO");
        assertThat(submitted.method()).isEqualTo("ALLOWANCE");

        var wf = new WorkflowFixtures(ctx);
        wf.approve(WriteOffRequestService.WORKFLOW, draft.id(), arSup);
        assertThat(Actors.as(arAcct, () -> service.get(draft.id())).status()).isEqualTo("PENDING");
        wf.approve(WriteOffRequestService.WORKFLOW, draft.id(), chief);
        var posted = Actors.as(arAcct, () -> service.get(draft.id()));
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(posted.journalId()).isNotNull();
        assertThat(allFunds("1W-WOIT")).isEqualByComparingTo("1000.00");
        assertThat(allFunds("1R-ARIT")).isEqualByComparingTo("0");
        assertThat(Actors.as(arAcct, () -> receivables.ledger(agentId, d, today)).closing()).isEqualByComparingTo("0");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ar.receivable r JOIN ar.agent a ON a.id = r.agent_id WHERE a.agency_code = :c AND r.status = 'WRITTEN_OFF'")
                .param("c", code).query(Long.class).single()).isEqualTo(4);

        // the printed request and schedule
        var data = Actors.as(arAcct, () -> printed.data(WriteOffDocuments.REQUEST, draft.id().toString(), Map.of()));
        assertThat(data).containsEntry("requestNo", posted.requestNo()).containsEntry("total", "1,000.00");
        assertThat((List<?>) data.get("lines")).hasSize(4);
        assertThat((List<?>) data.get("documents")).hasSize(2);

        // recovery: reinstated against the allowance and collected
        assertThatThrownBy(() -> Actors.as(arAcct, () -> service.requestRecovery(draft.id(), new BigDecimal("1000.01"), today, "OR-" + sfx, null)))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "ABOVE_WRITTEN_OFF");
        var recovery = Actors.as(arAcct, () -> service.requestRecovery(draft.id(), new BigDecimal("300.00"), today, "OR-" + sfx, "Paid by the agent's heirs"));
        wf.approve(WriteOffRequestService.RECOVERY_WORKFLOW, recovery.id(), arSup);
        assertThat(allFunds("1W-WOIT")).isEqualByComparingTo("700.00");
        assertThat(allFunds("1C-WOIT")).isEqualByComparingTo("300.00");
        assertThat(allFunds("1R-ARIT")).isEqualByComparingTo("0");
        var after = Actors.as(arAcct, () -> service.get(draft.id()));
        assertThat(after.recoveredAmount()).isEqualByComparingTo("300.00");
        assertThat(after.recoveries()).singleElement().satisfies(r -> assertThat(r.status()).isEqualTo("POSTED"));
        var ledger = Actors.as(arAcct, () -> receivables.ledger(agentId, d, today));
        assertThat(ledger.entries()).extracting(ReceivableService.LedgerEntry::kind).containsExactlyInAnyOrder("SALES", "WRITE_OFF", "RECOVERY", "RECOVERY");
        assertThat(ledger.closing()).isEqualByComparingTo("0");

        var report = Actors.as(arAcct, () -> service.report(today, today));
        assertThat(report.writtenOff()).filteredOn(r -> r.requestNo().equals(posted.requestNo())).singleElement()
                .satisfies(r -> assertThat(r.outstanding()).isEqualByComparingTo("700.00"));
        assertThat(report.recovered()).anyMatch(r -> r.receiptRef().equals("OR-" + sfx));
        assertBalancesMatchLines();
    }

    @Test
    void anOtherDebtorAboveBandOneGoesThroughEveryLevelAndWaitsForTheCoaDecision() {
        var draft = Actors.as(arAcct, () -> service.create(new WriteOffRequestService.RequestInput("OTHER", null, "TIN-" + sfx, "Synthetic Debtor " + sfx,
                branch, "PRESCRIBED", "No payment or acknowledgment for over ten years",
                List.of(new WriteOffRequestService.LineInput("INV-" + sfx, "Rental of space (test)", "OPERATING", "1O-WOIT", today.minusDays(30), null,
                        new BigDecimal("150000.00"))))));
        docs.attach(arAcct, WriteOffRequestDocuments.OWNER, draft.id().toString(), "Subsidiary ledger and schedule of the account");
        docs.attach(arAcct, WriteOffRequestDocuments.OWNER, draft.id().toString(), "LEGAL"); // a document may be named by its code
        var submitted = Actors.as(arAcct, () -> service.submit(draft.id()));
        assertThat(submitted.bandNo()).isEqualTo(2);
        assertThat(submitted.bandExternal()).isTrue();

        var wf = new WorkflowFixtures(ctx);
        for (var approver : List.of(arSup, chief, legal, gm)) {
            wf.approve(WriteOffRequestService.WORKFLOW, draft.id(), approver);
        }
        var waiting = Actors.as(arAcct, () -> service.get(draft.id()));
        assertThat(waiting.status()).isEqualTo("AWAITING_COA");
        assertThat(waiting.journalId()).isNull();
        assertThatThrownBy(() -> Actors.as(arAcct, () -> service.externalDecision(draft.id(), true, "COA-" + sfx, today, null)))
                .isInstanceOf(Errors.Forbidden.class); // only the Chief Accountant records it

        var posted = Actors.as(chief, () -> service.externalDecision(draft.id(), true, "COA-" + sfx, today, "Approved by the Cluster Director"));
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(posted.externalRef()).isEqualTo("COA-" + sfx);
        assertThat(gl("1W-WOIT", "OPERATING")).isEqualByComparingTo("150000.00");
        assertThat(gl("1O-WOIT", "OPERATING")).isEqualByComparingTo("-150000.00");
        assertBalancesMatchLines();
    }

    @Test
    void thePolicyFormIsCheckedInPlainWordsAndPreviewsASample() {
        var problems = Actors.as(arAcct, () -> service.validate(POLICY.replace("1O-WOIT", "9X-NOPE").replace("\"upTo\":100000,", "\"upTo\":-5,")));
        assertThat(problems).anyMatch(p -> p.startsWith("Receivable account 9X-NOPE"));
        assertThat(problems).contains("The band up to -5.00 must have a limit above zero");
        assertThat(Actors.as(arAcct, () -> service.validate(POLICY))).isEmpty();

        var sample = new WriteOffRequestService.Sample("OTHER", "PRESCRIBED", new BigDecimal("100.00"), today.minusDays(1), null, "1O-WOIT", today, List.of());
        var missing = Actors.as(arAcct, () -> service.preview(POLICY, sample));
        assertThat(missing.qualifies()).isFalse();
        assertThat(missing.missingDocuments()).hasSize(2);
        var complete = Actors.as(arAcct, () -> service.preview(POLICY, new WriteOffRequestService.Sample("OTHER", "PRESCRIBED", new BigDecimal("100.00"),
                today.minusDays(1), null, "1O-WOIT", today, List.of("SL", "LEGAL"))));
        assertThat(complete.qualifies()).isTrue();
        assertThat(complete.bandNo()).isEqualTo(1);
        assertThat(complete.steps()).hasSize(2);
        // the placeholder (COA Circular No. 2016-005) needs ten years without movement
        var young = Actors.as(arAcct, () -> service.preview(WriteOffPolicy.PLACEHOLDER, new WriteOffRequestService.Sample("AGENT", "PRESCRIBED",
                new BigDecimal("100.00"), today.minusYears(3), null, null, today, List.of())));
        assertThat(young.problems()).anyMatch(p -> p.contains("10 years without movement"));

        var view = Actors.as(arAcct, () -> service.policy());
        assertThat(view.current()).contains("WriteOffPolicyIT");
        assertThat(view.placeholderNote()).contains("2016-005");
        // the policy sets no residual limit, so the older write-off threshold still applies to residual balances
        assertThat(settings.writeOffThreshold(today)).hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("1.00"));

        var draft = Actors.as(arAcct, () -> service.create(new WriteOffRequestService.RequestInput("OTHER", null, "TIN2-" + sfx, "Another Debtor", branch,
                "PRESCRIBED", "test", List.of(new WriteOffRequestService.LineInput("X-" + sfx, null, "OPERATING", "1O-WOIT", today, null, BigDecimal.TEN)))));
        assertThat(Actors.as(arAcct, () -> service.withdraw(draft.id(), "Entered by mistake")).status()).isEqualTo("WITHDRAWN");
    }

    private BigDecimal allFunds(String account) {
        return gl(account, "PRIZE").add(gl(account, "CHARITY")).add(gl(account, "OPERATING"));
    }
}
