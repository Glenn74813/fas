package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Penalties and fees (TOR 25.1.11), dunning and demand letters (TOR 25.1.17-19, 25.4.2), collection cases and
 * garnishment (TOR 25.3.1), employee cash advances (TOR 25.4) and forfeitures (TOR 19.11) on SQL Server. Rules,
 * templates, periods and amounts are synthetic test data, not PCSO's.
 */
@Tag("TOR-25.1.11")
@Tag("TOR-25.1.17")
@Tag("TOR-25.1.18")
@Tag("TOR-25.1.19")
@Tag("TOR-25.3.1")
@Tag("TOR-25.4.1")
@Tag("TOR-25.4.3")
@Tag("TOR-19.11")
class CollectionsAndEmployeesIT extends ArItBase {

    static final String PENALTIES = """
            [{"code":"LATE","name":"Late remittance penalty","kind":"OVERDUE","graceDays":30,"method":"PERCENT_OF_OPEN","rate":0.02,
              "rounding":"HALF_UP","fund":"OPERATING","category":"PENALTY"},
             {"code":"BOUNCE","name":"Returned check fee","kind":"MANUAL","method":"FIXED","amount":500,"fund":"OPERATING","category":"FEES"}]""";
    static final String TEMPLATES = """
            [{"code":"D30","name":"First notice","kind":"DUNNING","debtorType":"AGENT","minDays":30,"subject":"Notice {letterNo} to {debtorName}",
              "body":"Letter {letterNo}. As of {asOf} you owe {amountDue}, unpaid since {oldestDate} ({daysOverdue} days)."},
             {"code":"DEM","name":"Demand","kind":"DEMAND","debtorType":"AGENT","subject":"Demand to {debtorCode}","body":"Pay {amountDue} now."},
             {"code":"E1","name":"Unliquidated advance","kind":"DUNNING","debtorType":"EMPLOYEE","minDays":1,"subject":"Liquidate","body":"{amountDue}"}]""";

    @Autowired
    PenaltyService penalties;
    @Autowired
    LetterService letters;
    @Autowired
    CollectionCaseService cases;
    @Autowired
    EmployeeAdvanceService advances;
    @Autowired
    BudgetApi budget;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;

    long legal, preparer, sig1, sig2, disburser, budgetOfficer, budgetApprover, supplierAdmin, supplierApprover;

    @BeforeEach
    void setUpCollections() {
        var fx = new IdentityFixtures(ctx);
        legal = user(fx, "Legal Officer", "LEGAL_COLLECTION_OFFICER");
        preparer = user(fx, "Check Preparer", "CHECK_PREPARER");
        sig1 = user(fx, "Signatory One", "CHECK_SIGNATORY_1");
        sig2 = user(fx, "Signatory Two", "CHECK_SIGNATORY_2");
        disburser = user(fx, "Disbursing Officer", "DISBURSING_OFFICER");
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        var cfg = new ConfigTestSupport(ctx);
        synchronized (ArItBase.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '4P-ARIT'").query(Long.class).single() == 0) {
                rule(acct, "AR_PENALTY", "INCOME", acct.account(controller, "4P-ARIT", "INCOME", null, true, false, null));
                rule(acct, "AR_FEE", "INCOME", acct.account(controller, "4F-ARIT", "INCOME", null, true, false, null));
                rule(acct, "CASH_ADVANCE", "RECEIVABLE", acct.account(controller, "1V-ARIT", "ASSET", null, true, false, null));
                rule(acct, "CASH_ADVANCE", "REFUND", acct.account(controller, "1W-ARIT", "ASSET", null, true, false, null));
                acct.account(controller, "5E-ARIT", "EXPENSE", null, true, false, null);
                acct.account(controller, "2V-ARIT", "LIABILITY", null, true, true, "SUPPLIER");
                acct.account(controller, "3E-ARIT", "EQUITY", null, true, false, null);
                acct.account(controller, "1K-ARIT", "ASSET", null, true, false, null);
                cfg.approved(cfgMaker, cfgApprover, "ar.penalty-rules", PENALTIES, AccountingFixtures.EPOCH);
                cfg.approved(cfgMaker, cfgApprover, "ar.letter-templates", TEMPLATES, AccountingFixtures.EPOCH);
                cfg.approved(cfgMaker, cfgApprover, "ap.budget-exempt-accounts", "[\"1V-ARIT\"]", AccountingFixtures.EPOCH);
                cfg.approved(cfgMaker, cfgApprover, "rev.prize-claim-days", "30", AccountingFixtures.EPOCH);
            }
            series(fx, "CASH_ADVANCE", List.of(), "CA-{YYYY}-{SEQ:5}");
            series(fx, "AR_LETTER", List.of(), "LTR-{YYYY}-{SEQ:6}");
            series(fx, "DISBURSEMENT_VOUCHER", List.of("FUND"), "DV-{FUND}-{YYYY}-{SEQ:5}");
        }
    }

    private void series(IdentityFixtures fx, String code, List<String> dims, String format) {
        if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", code).query(Long.class).single() == 0) {
            new ConfigTestSupport(ctx).series(cfgMaker, cfgApprover, code, code, code, dims, format, AccountingFixtures.EPOCH);
        }
    }

    @Test
    void penaltiesFeesLettersAndCollectionCase() {
        var code = "AP" + sfx;
        var agentId = agent(code);
        var d = today.minusDays(40);
        sales(d + "," + d + "," + GAME + "," + code + ",1000.00,,\n");

        // 2% on each open item 30 days overdue: 11.00 + 6.00 + 2.40 + 0.60
        var preview = Actors.as(arAcct, () -> penalties.preview(today));
        assertThat(mine(preview.rows(), code)).hasSize(4);
        assertThat(sum(mine(preview.rows(), code))).isEqualByComparingTo("20.00");
        Actors.as(arAcct, () -> penalties.assess(today));
        assertThat(gl("1R-ARIT", "OPERATING")).isEqualByComparingTo("170.00"); // 150 of sales + 20 of penalties
        assertThat(gl("4P-ARIT", "OPERATING")).isEqualByComparingTo("-20.00");
        assertThat(mine(Actors.as(arAcct, () -> penalties.preview(today)).rows(), code)).isEmpty(); // charged once only

        var fee = Actors.as(arAcct, () -> penalties.requestFee(agentId, "BOUNCE", null, "Check returned by the bank"));
        assertThat(fee.amount()).isEqualByComparingTo("500.00");
        assertThatThrownBy(() -> Actors.as(arAcct, () -> penalties.requestFee(agentId, "LATE", null, "not manual")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "UNKNOWN_FEE");
        new WorkflowFixtures(ctx).approve(PenaltyService.WORKFLOW, fee.id(), arSup);
        assertThat(gl("4F-ARIT", "OPERATING")).isEqualByComparingTo("-500.00");
        assertThat(Actors.as(arAcct, () -> receivables.ledger(agentId, d, today)).entries()).extracting(ReceivableService.LedgerEntry::kind)
                .contains("SALES", "PENALTY", "FEE");

        // dunning: the debt is 40 days old, so the 30-day notice applies, once
        var batch = Actors.as(arAcct, () -> letters.generateDunning("AGENT", today));
        var mineLetter = batch.items().stream().filter(l -> l.debtorCode().equals(code)).findFirst().orElseThrow();
        assertThat(mineLetter.templateCode()).isEqualTo("D30");
        assertThat(mineLetter.amountDue()).isEqualByComparingTo("1520.00");
        assertThat(mineLetter.body()).contains("PHP 1,520.00").contains("{letterNo}").contains("40 days");
        try {
            var again = Actors.as(arAcct, () -> letters.generateDunning("AGENT", today));
            assertThat(again.items()).noneMatch(l -> l.debtorCode().equals(code));
        } catch (Errors.RuleViolation e) {
            assertThat(e.code()).isEqualTo("NO_LETTERS");
        }
        Actors.as(arAcct, () -> letters.submit(batch.id()));
        new WorkflowFixtures(ctx).approve(LetterService.WORKFLOW, batch.id(), arSup);
        var released = Actors.as(arAcct, () -> letters.batch(batch.id())).items().stream().filter(l -> l.debtorCode().equals(code)).findFirst()
                .orElseThrow();
        assertThat(released.status()).isEqualTo("RELEASED");
        assertThat(released.letterNo()).startsWith("LTR-");
        assertThat(released.body()).startsWith("Letter " + released.letterNo()).doesNotContain("{letterNo}");

        // demand letters by criteria: at least 1,500 owed, under this test's branch
        var demand = Actors.as(arAcct, () -> letters.generateDemand(new LetterService.DemandCriteria("AGENT", "DEM", new BigDecimal("1500"), null,
                null, branchCode)));
        assertThat(demand.items()).extracting(LetterService.LetterView::debtorCode).containsExactly(code);

        // collection case: garnishment and legal endorsement only by authorized personnel
        var c = Actors.as(arAcct, () -> cases.open("AGENT", code));
        Actors.as(arAcct, () -> cases.record(c.id(), new CollectionCaseService.ActionInput("CALL", today, "Called the agent; promised to pay", null,
                null)));
        assertThatThrownBy(() -> Actors.as(arAcct, () -> cases.record(c.id(), new CollectionCaseService.ActionInput("BANK_GARNISHMENT", today,
                "Garnish", new BigDecimal("1520.00"), "Writ 1")))).isInstanceOf(Errors.Forbidden.class);
        var withGarnish = Actors.as(legal, () -> cases.record(c.id(), new CollectionCaseService.ActionInput("BANK_GARNISHMENT", today,
                "Notice of garnishment served on the agent's bank", new BigDecimal("1520.00"), "Writ " + sfx)));
        var actionId = withGarnish.actions().get(1).id();
        var doc = Actors.as(legal, () -> {
            try {
                return cases.attach(actionId, "writ.txt", new ByteArrayInputStream("Synthetic writ of garnishment".getBytes(StandardCharsets.UTF_8)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(doc.attachmentName()).isEqualTo("writ.txt");
        var legalCase = Actors.as(legal, () -> cases.record(c.id(), new CollectionCaseService.ActionInput("LEGAL_ENDORSEMENT", today,
                "Endorsed to Legal", null, null)));
        assertThat(legalCase.status()).isEqualTo("LEGAL");
        assertThat(legalCase.letters()).extracting(LetterService.LetterView::letterNo).contains(released.letterNo());
        assertThatThrownBy(() -> Actors.as(arAcct, () -> cases.close(c.id(), "paid"))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(arAcct, () -> cases.open("AGENT", code))).isInstanceOf(Errors.Conflict.class);
        assertThat(Actors.as(legal, () -> cases.close(c.id(), "Settled through the court")).status()).isEqualTo("CLOSED");
        assertBalancesMatchLines();
    }

    @Test
    void cashAdvanceIsPaidThroughAVoucherThenLiquidated() {
        var payee = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "EP" + sfx, "Employee payee " + sfx,
                "8" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, "2V-ARIT");
        var emp = Actors.as(arAcct, () -> advances.saveEmployee(null, new EmployeeAdvanceService.EmployeeInput("E" + sfx, "Synthetic Employee " + sfx,
                branch, "Field officer", null, payee, null, null, null)));
        budgetFor("5E-ARIT", "10000.00");
        var bankGl = "1K-ARIT";
        new ph.gov.pcso.fas.cashmanagement.internal.CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "DB" + sfx, "Synthetic Bank", "73" + sfx,
                "OPERATING", branch, bankGl);
        var disbursing = bank("DB" + sfx);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "F" + sfx, "IN", null, today, today, false,
                "Funding", List.of(new PostingApi.Line(bankGl, "OPERATING", branch, new BigDecimal("50000.00"), null, null, null, null),
                        new PostingApi.Line("3E-ARIT", "OPERATING", branch, null, new BigDecimal("50000.00"), null, null, null))))));

        var ca = Actors.as(arAcct, () -> advances.requestAdvance(new EmployeeAdvanceService.AdvanceInput(emp.id(), "OPERATING", branch,
                "Field collection trip", new BigDecimal("5000.00"), today.plusDays(15))));
        assertThat(ca.status()).isEqualTo("UNPAID");
        assertThat(ca.caNo()).startsWith("CA-");
        assertThatThrownBy(() -> Actors.as(arAcct, () -> advances.submitLiquidation(ca.id(), liquidation("1000.00", "0"))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "ADVANCE_NOT_OUTSTANDING");

        // the voucher charges the budget-exempt advance account; paying its check makes the advance outstanding
        new WorkflowFixtures(ctx).approve("AP_DV", ca.dvId(), chief);
        var checks = new CheckTestSupport(ctx);
        checks.booklet(preparer, disbursing, 1, 20, 6);
        var check = checks.prepare(preparer, ca.dvId(), disbursing, today);
        checks.sign(sig1, check, 1);
        checks.sign(sig2, check, 2);
        checks.release(disburser, check, "Synthetic Employee");
        assertThat(gl("1V-ARIT", "OPERATING")).isEqualByComparingTo("5000.00");
        var outstanding = advance(ca.id());
        assertThat(outstanding.status()).isEqualTo("OUTSTANDING");

        var before = budget.availability("OPERATING", branch, "5E-ARIT", today).available();
        assertThatThrownBy(() -> Actors.as(arAcct, () -> advances.submitLiquidation(ca.id(), liquidation("4600.00", "500.00"))))
                .isInstanceOf(Errors.RuleViolation.class);
        var liq = Actors.as(arAcct, () -> advances.submitLiquidation(ca.id(), liquidation("3000.00", "500.00")));
        assertThatThrownBy(() -> Actors.as(arAcct, () -> advances.submitLiquidation(ca.id(), liquidation("10.00", "0"))))
                .isInstanceOf(Errors.Conflict.class); // one pending liquidation at a time
        new WorkflowFixtures(ctx).approve(EmployeeAdvanceService.WORKFLOW, liq.id(), chief);
        assertThat(gl("1V-ARIT", "OPERATING")).isEqualByComparingTo("1500.00");
        assertThat(gl("5E-ARIT", "OPERATING")).isEqualByComparingTo("3000.00");
        assertThat(gl("1W-ARIT", "OPERATING")).isEqualByComparingTo("500.00");
        assertThat(budget.availability("OPERATING", branch, "5E-ARIT", today).available()).isEqualByComparingTo(before.subtract(new BigDecimal("3000")));
        assertThat(advance(ca.id()).unliquidated()).isEqualByComparingTo("1500.00");
        // no further advance while this one is unliquidated (PD 1445 s.89)
        assertThatThrownBy(() -> Actors.as(arAcct, () -> advances.requestAdvance(new EmployeeAdvanceService.AdvanceInput(emp.id(), "OPERATING", branch,
                "Second trip", new BigDecimal("1000.00"), today.plusDays(15))))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "PREVIOUS_ADVANCE_UNSETTLED");
        // a fidelity bond is recorded against the employee and listed
        var bond = Actors.as(arAcct, () -> ctx.getBean(FidelityBondService.class).add(emp.id(), new FidelityBondService.BondInput("FB-" + today.getYear()
                + "-001", "Bureau of the Treasury", new BigDecimal("50000.00"), today.minusDays(10), today.plusYears(1))));
        assertThat(Actors.as(arAcct, () -> ctx.getBean(FidelityBondService.class).list(emp.id()))).extracting(FidelityBondService.BondView::id)
                .containsExactly(bond.id());

        var ledger = Actors.as(arAcct, () -> advances.ledger(emp.id()));
        assertThat(ledger.entries()).extracting(EmployeeAdvanceService.LedgerEntry::kind).containsExactly("ADVANCE", "LIQUIDATION", "REFUND");
        assertThat(ledger.balance()).isEqualByComparingTo("1500.00");
        var schedule = Actors.as(arAcct, () -> advances.schedule(today));
        assertThat(schedule.rows()).filteredOn(r -> r.caNo().equals(ca.caNo())).singleElement()
                .satisfies(r -> assertThat(r.daysOverdue()).isZero());

        // once past its liquidation date, the employee gets the unliquidated-advance notice (TOR 25.4.2)
        jdbc.sql("UPDATE ar.cash_advance SET ca_date = :c, liquidation_due = :d WHERE ca_no = :n").param("c", today.minusDays(20))
                .param("d", today.minusDays(5)).param("n", ca.caNo()).update();
        var batch = Actors.as(arAcct, () -> letters.generateDunning("EMPLOYEE", today));
        assertThat(batch.items()).filteredOn(l -> l.debtorCode().equals("E" + sfx)).singleElement()
                .satisfies(l -> assertThat(l.amountDue()).isEqualByComparingTo("1500.00"));
        // TOR 16.2(a): the employee's statement of overdue unliquidated advances
        var statements = Actors.as(arAcct, () -> advances.overdueStatements(today, null));
        assertThat(statements).filteredOn(st -> st.employeeNo().equals("E" + sfx)).singleElement().satisfies(st -> {
            assertThat(st.totalUnliquidated()).isEqualByComparingTo("1500.00");
            assertThat(st.maxDaysOverdue()).isEqualTo(5);
            assertThat(st.advances()).extracting(EmployeeAdvanceService.ScheduleRow::caNo).containsExactly(ca.caNo());
        });
        assertBalancesMatchLines();
    }

    @Test
    void prizesUnclaimedAfterTheClaimPeriodAreForfeited() {
        var header = "prize_ref,draw_date,game_code,tier,amount,branch_code";
        uploadAndApprove(revAcct, "PRIZES", "IMPORT_PRIZES", header,
                "P1" + sfx + "," + today.minusDays(40) + "," + GAME + ",second,1000.00," + branchCode + "\n"
                + "P2" + sfx + "," + today.minusDays(10) + "," + GAME + ",third,200.00,\n"
                + "P3" + sfx + "," + today.minusDays(40) + "," + GAME + ",third,500.00,\n");
        uploadAndApprove(revAcct, "PRIZE_CLAIMS", "IMPORT_PRIZE_CLAIMS", "prize_ref,claimed_on", "P3" + sfx + "," + today.minusDays(20) + "\n");
        var late = upload(revAcct, "PRIZE_CLAIMS", "prize_ref,claimed_on", "P1" + sfx + "," + today + "\n");
        assertThat(late.status()).isEqualTo("HAS_ERRORS"); // the claim period ended 10 days ago

        var report = rev.forfeitures(revAcct, today);
        assertThat(report).containsKey("P1" + sfx).doesNotContainKeys("P2" + sfx, "P3" + sfx);
        assertThat(report.get("P1" + sfx)).isEqualByComparingTo("1000.00");
    }

    private EmployeeAdvanceService.LiquidationInput liquidation(String expense, String refund) {
        return new EmployeeAdvanceService.LiquidationInput(today, List.of(new EmployeeAdvanceService.LiquidationLineInput("5E-ARIT", "Travel",
                "OR-" + sfx, new BigDecimal(expense))), new BigDecimal(refund), new BigDecimal(refund).signum() > 0 ? "AR-REF-" + sfx : null, null);
    }

    private EmployeeAdvanceService.AdvanceView advance(UUID id) {
        return Actors.as(arAcct, () -> advances.advances()).stream().filter(a -> a.id().equals(id)).findFirst().orElseThrow();
    }

    private void budgetFor(String account, String amount) {
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING," + branchCode + "," + account + "," + amount + "\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "b" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
    }

    private static List<PenaltyService.PenaltyRow> mine(List<PenaltyService.PenaltyRow> rows, String code) {
        return rows.stream().filter(r -> r.agencyCode().equals(code)).toList();
    }

    private static BigDecimal sum(List<PenaltyService.PenaltyRow> rows) {
        return rows.stream().map(PenaltyService.PenaltyRow::charge).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
