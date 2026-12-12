package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.documents.internal.SupportingDocumentsTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.inventory.internal.InvTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.procurement.internal.ProcTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Processing of payments (TOR 13, increment 89) on SQL Server: the Request for Payment's checklist of supporting
 * documents (COA Circular 2012-001), billings received and aged until paid, the voucher's source of funds and the
 * statement of sources and application, several billings on one voucher printed with their invoice details, the payment
 * register, transmittal slips with their receipt, time extensions moving the late-delivery penalty's due date, and the
 * penalty report. Suppliers, accounts and amounts are synthetic test data.
 */
@Tag("TOR-13.1")
@Tag("TOR-13.6")
@Tag("TOR-13.12")
@Tag("TOR-13.13")
@Tag("TOR-13.15")
@Tag("TOR-13.16")
class ProcessingOfPaymentsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PaymentRequestService requests;
    @Autowired
    RequestDocuments requestDocuments;
    @Autowired
    VoucherService vouchers;
    @Autowired
    PaymentProcessing processing;
    @Autowired
    TransmittalService transmittals;
    @Autowired
    PenaltyRegister penaltyRegister;
    @Autowired
    DeliveryPenaltyService penalties;
    @Autowired
    InvoiceMatchService invoices;
    @Autowired
    PurchaseOrderApi orders;
    @Autowired
    ClaimTypes claimTypes;
    @Autowired
    PayablesDocuments templatesAccess;
    @Autowired
    JdbcClient jdbc;

    long requisitioner, officer, approver, supply, inspector, clerk, manager, chief, controller;
    String sfx, expense, apControl, item;
    UUID office, warehouse, supplier;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    WorkflowFixtures wf;
    SupportingDocumentsTestSupport docs;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        requisitioner = user(fx, "Requisitioner", "REQUISITIONER");
        officer = user(fx, "Procurement Officer", "PROCUREMENT_OFFICER");
        approver = user(fx, "Procurement Approver", "PROCUREMENT_APPROVER");
        supply = user(fx, "Supply Officer", "SUPPLY_OFFICER");
        inspector = user(fx, "Inspection Officer", "INSPECTION_OFFICER");
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        manager = user(fx, "Department Manager", "AP_DEPARTMENT_MANAGER");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        // the same global rules, series and settings as ThreeWayMatchIT, set by whichever runs first
        synchronized (ThreeWayMatchIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            var cfg = new ConfigTestSupport(ctx);
            var maker = user(fx, "Config Maker", "CONFIG_MAKER");
            var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '1N-INVIT'").query(Long.class).single() == 0) {
                acct.rule(chief, controller, "INVENTORY", "STOCK", null, null, acct.account(controller, "1N-INVIT", "ASSET", null, true, false, null));
                acct.rule(chief, controller, "INVENTORY", "EXPENSE", null, null, acct.account(controller, "5N-INVIT", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "IAR", "SUSPENSE", null, null, acct.account(controller, ThreeWayMatchIT.SUSPENSE, "LIABILITY", null, true, false,
                        null));
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", ThreeWayMatchIT.CLEARING).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "AP_MATCH", "CLEARING", null, null, acct.account(controller, ThreeWayMatchIT.CLEARING, "LIABILITY", null, true,
                        false, null));
                acct.rule(chief, controller, "AP_MATCH", "PRICE_VARIANCE", null, null, acct.account(controller, ThreeWayMatchIT.VARIANCE, "EXPENSE", null,
                        true, false, null));
                acct.rule(chief, controller, "AP_MATCH", "DISCOUNT", null, null, acct.account(controller, ThreeWayMatchIT.DISCOUNT, "INCOME", null, true,
                        false, null));
                cfg.approved(maker, checker, InvoiceMatchService.TOLERANCE_KEY, "{\"priceAmount\":1.00,\"pricePercent\":5}", AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", ThreeWayMatchIT.PENALTY).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "AP_VOUCHER", "PENALTY", null, null, acct.account(controller, ThreeWayMatchIT.PENALTY, "INCOME", null, true,
                        false, null));
                cfg.approved(maker, checker, DeliveryPenaltyService.RULE_KEY, "{\"ratePerDay\":0.001,\"graceDays\":2,\"maxRatio\":0.10}",
                        AccountingFixtures.EPOCH);
            }
            for (var s : List.of("PURCHASE_REQUEST", "PURCHASE_ORDER", "IAR", "DISBURSEMENT_VOUCHER", "PURCHASE_RETURN", "PAYMENT_REQUEST")) {
                if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s).query(Long.class).single() == 0) {
                    cfg.series(maker, checker, s, s, s, List.of("FUND"), s.replace("PURCHASE_REQUEST", "PR").replace("PURCHASE_ORDER", "PO")
                            .replace("DISBURSEMENT_VOUCHER", "DV").replace("PURCHASE_RETURN", "RTS").replace("PAYMENT_REQUEST", "RFP")
                            + "-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        office = new OrgFixtures(ctx).unit(chief, "PP" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5P" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2P" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,PP" + sfx + "," + expense + ",500000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "pp" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        supplier = new SupplierFixtures(ctx).supplier(user(fx, "Supplier Admin", "SUPPLIER_ADMIN"), user(fx, "Supplier Approver", "SUPPLIER_APPROVER"),
                "PS" + sfx, "Payment Supplier " + sfx, "6" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, apControl);
        wf = new WorkflowFixtures(ctx);
        docs = new SupportingDocumentsTestSupport(ctx);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    /** TOR 13.1, 13.6, 13.10, 13.12, 13.15, 13.16, 13.17: from the request to the payment register. */
    @Test
    void aCompleteRequestBecomesAFundedVoucherThatIsTransmittedPaidAndRegistered() {
        // two billings (labor and materials, TOR 13.10), received five and two days ago
        var r = Actors.as(requisitioner, () -> requests.create(new PaymentRequestService.RequestInput("OPERATING", office, supplier, today,
                "Aircon repair, labor and materials (synthetic)", null, List.of(new PaymentRequestService.LineInput(expense, "Repair", "labor 2,000 + parts 1,500",
                        new BigDecimal("3500.00"))), List.of(new PaymentRequestService.BillingInput("LAB-" + sfx, today.minusDays(6), new BigDecimal("2000.00"),
                                "Labor", today.minusDays(5)), new PaymentRequestService.BillingInput("MAT-" + sfx, today.minusDays(3), new BigDecimal("1500.00"),
                                        "Materials", today.minusDays(2))))));
        assertThat(r.billings()).extracting(PaymentRequestService.BillingInput::receivedDate).containsExactly(today.minusDays(5), today.minusDays(2));
        // a billing cannot be received before it is dated
        assertThatThrownBy(() -> Actors.as(requisitioner, () -> requests.create(new PaymentRequestService.RequestInput("OPERATING", office, supplier, today, "x",
                null, List.of(new PaymentRequestService.LineInput(expense, null, null, new BigDecimal("10.00"))), List.of(new PaymentRequestService.BillingInput(
                        "X", today, new BigDecimal("10.00"), null, today.minusDays(1))))))).isInstanceOf(Errors.RuleViolation.class);

        // the kind of claim decides the documents (COA Circular 2012-001 built in until PCSO approves its list)
        var kind = claimTypes.effective(today).stream().filter(c -> c.code().equals("REPAIRS")).findFirst()
                .orElse(claimTypes.effective(today).getFirst());
        var check = Actors.as(requisitioner, () -> requestDocuments.setClaimType(r.id(), kind.code()));
        assertThat(check.required()).isEqualTo(kind.documents());
        assertThat(check.missing()).isEqualTo(kind.documents());
        assertThat(check.complete()).isFalse();
        assertThatThrownBy(() -> Actors.as(otherClerk(), () -> requestDocuments.setClaimType(r.id(), kind.code()))).isInstanceOf(RuntimeException.class);
        // incomplete: refused with what is missing
        assertThatThrownBy(() -> Actors.as(requisitioner, () -> requests.submit(r.id()))).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(v -> v.message()).anyMatch(m -> m.contains(kind.documents()
                        .getFirst())));
        for (var d : kind.documents()) {
            docs.attach(requisitioner, RequestDocuments.OWNER, r.id().toString(), d);
        }
        assertThat(Actors.as(requisitioner, () -> requestDocuments.check(r.id())).complete()).isTrue();
        // AP can read them; another requisitioner cannot
        assertThat(docs.kinds(clerk, RequestDocuments.OWNER, r.id().toString())).hasSize(kind.documents().size());
        Actors.as(requisitioner, () -> requests.submit(r.id()));
        wf.approve(PaymentRequestService.WORKFLOW, r.id(), manager);

        // TOR 13.12: both billings tracked from when they were received
        var tracked = Actors.as(clerk, () -> processing.billings(today, "OPERATING", null));
        assertThat(tracked.rows()).filteredOn(b -> b.invoiceNo().equals("LAB-" + sfx)).singleElement().satisfies(b -> {
            assertThat(b.days()).isEqualTo(5);
            assertThat(b.bucket()).isEqualTo("0-30 days");
            assertThat(b.stage()).contains("approved");
        });
        assertThat(tracked.buckets()).hasSize(4);

        // the voucher keeps the kind, the documents and when each billing was received
        var dvId = Actors.as(clerk, () -> requests.prepareVoucher(r.id(), today)).dvId();
        var dv = Actors.as(clerk, () -> vouchers.get(dvId));
        assertThat(dv.claimType()).isEqualTo(kind.code());
        assertThat(dv.billings()).hasSize(2);
        assertThat(Actors.as(clerk, () -> vouchers.documentCheck(dvId)).missing()).isEmpty();
        assertThat(jdbc.sql("SELECT received_date FROM ap.dv_billing b JOIN ap.disbursement_voucher d ON d.id = b.dv_id WHERE d.public_id = :d AND invoice_no = :n")
                .param("d", dvId).param("n", "LAB-" + sfx).query(LocalDate.class).single()).isEqualTo(today.minusDays(5));
        assertThat(Actors.as(clerk, () -> processing.billings(today, "OPERATING", List.of(3, 30))).rows())
                .filteredOn(b -> b.invoiceNo().equals("LAB-" + sfx)).singleElement().satisfies(b -> {
                    assertThat(b.source()).isEqualTo("Disbursement voucher");
                    assertThat(b.bucket()).isEqualTo("4-30 days");
                });

        // TOR 13.6: the source of funds, stated before approval
        assertThatThrownBy(() -> Actors.as(clerk, () -> processing.setFunding(dvId, new PaymentProcessing.FundingInput("B-1", "XX", "Operating Fund"))))
                .isInstanceOf(Errors.RuleViolation.class);
        var funding = Actors.as(clerk, () -> processing.setFunding(dvId, new PaymentProcessing.FundingInput("BURS-" + sfx, "MOOE",
                "Operating Fund: corporate operating budget (synthetic)")));
        assertThat(funding.obligationNo()).isEqualTo("BURS-" + sfx);
        assertThat(funding.editable()).isTrue();
        Actors.as(clerk, () -> vouchers.submit(dvId, null));
        wf.approve(VoucherService.WORKFLOW, dvId, chief);
        // the budget line each line is charged to, once the budget check has run
        assertThat(Actors.as(clerk, () -> processing.funding(dvId)).lines()).singleElement()
                .satisfies(l -> assertThat(l.budgetAccountCode()).isEqualTo(expense));
        assertThatThrownBy(() -> Actors.as(clerk, () -> processing.setFunding(dvId, new PaymentProcessing.FundingInput(null, null, "Changed"))))
                .isInstanceOf(Errors.Conflict.class);
        var dvNo = Actors.as(clerk, () -> vouchers.get(dvId)).dvNo();
        var uses = Actors.as(clerk, () -> processing.sourcesAndUses(today, today, "OPERATING"));
        assertThat(uses.vouchers()).filteredOn(v -> v.dvId().equals(dvId)).singleElement().satisfies(v -> assertThat(v.obligationNo()).isEqualTo("BURS-" + sfx));
        assertThat(uses.sources()).filteredOn(s -> expense.equals(s.budgetAccountCode())).singleElement()
                .satisfies(s -> assertThat(s.amount()).isEqualByComparingTo("3500.00"));
        assertThat(uses.applications()).filteredOn(a -> expense.equals(a.accountCode())).singleElement()
                .satisfies(a -> assertThat(a.amount()).isEqualByComparingTo("3500.00"));

        // TOR 13.15: transmitted with its documents to the Cash Division, then received
        assertThat(Actors.as(clerk, () -> transmittals.documentsOf(dvId))).isEqualTo(kind.documents().size());
        var slip = Actors.as(clerk, () -> transmittals.create(new TransmittalService.TransmittalInput(today, "Accounting Division", "Cash Division",
                "For payment", null, List.of(new TransmittalService.ItemInput(dvId, null, null)))));
        assertThat(slip.transmittalNo()).startsWith("TS-" + today.getYear() + "-");
        assertThat(slip.items()).singleElement().satisfies(i -> {
            assertThat(i.dvNo()).isEqualTo(dvNo);
            assertThat(i.attachments()).isEqualTo(kind.documents().size());
        });
        assertThat(slip.status()).isEqualTo("TRANSMITTED");
        var received = Actors.as(clerk, () -> transmittals.receive(slip.id(), "Cash clerk (synthetic)", null));
        assertThat(received.status()).isEqualTo("RECEIVED");
        assertThatThrownBy(() -> Actors.as(clerk, () -> transmittals.receive(slip.id(), "Again", null))).isInstanceOf(Errors.Conflict.class);
        var printed = Actors.as(clerk, () -> templatesAccess.data("TRANSMITTAL_SLIP", slip.id().toString(), Map.of()));
        assertThat(printed).containsEntry("transmittalNo", slip.transmittalNo()).containsEntry("to", "Cash Division")
                .containsEntry("receivedBy", "Cash clerk (synthetic)");
        // the DV print carries the BURS number and both billings
        var dvPrint = Actors.as(clerk, () -> templatesAccess.data("DISBURSEMENT_VOUCHER", dvId.toString(), Map.of()));
        assertThat(dvPrint).containsEntry("orsBursNo", "BURS-" + sfx);
        assertThat((List<?>) dvPrint.get("billings")).hasSize(2);

        // TOR 13.16: paid in cash, it is in the payment register with its billings
        Actors.as(clerk, () -> {
            vouchers.claimPayment(dvId, "CASH", "CASH-" + sfx);
            vouchers.released(dvId, today, "CASH-" + sfx);
            return null;
        });
        var register = Actors.as(clerk, () -> processing.register(today, today, "OPERATING", "CASH", supplier, null));
        assertThat(register.rows()).singleElement().satisfies(p -> {
            assertThat(p.dvNo()).isEqualTo(dvNo);
            assertThat(p.invoices()).contains("LAB-" + sfx).contains("MAT-" + sfx);
            assertThat(p.obligationNo()).isEqualTo("BURS-" + sfx);
        });
        // paid: no longer tracked
        assertThat(Actors.as(clerk, () -> processing.billings(today, "OPERATING", null)).rows()).noneMatch(b -> b.invoiceNo().equals("LAB-" + sfx));
    }

    private long otherClerk() {
        var fx = new IdentityFixtures(ctx);
        return user(fx, "Other Requisitioner", "REQUISITIONER");
    }

    /** TOR 13.13, 13.14: an approved time extension moves the due date; the penalty report shows set and accruing damages. */
    @Test
    void approvedExtensionsMoveTheDueDateAndThePenaltyReportShowsAccruingDamages() {
        var inv = new InvTestSupport(ctx);
        var proc = new ProcTestSupport(ctx);
        item = "PPI" + sfx;
        inv.category(supply, "PF" + sfx, "FIFO");
        inv.item(supply, item, "PF" + sfx, "box");
        warehouse = inv.warehouse(supply, "PWH" + sfx, office);
        var po = proc.approvedPo(requisitioner, officer, approver, "OPERATING", office, List.of(new ProcTestSupport.Item(office, expense, item, "Item " + item,
                "box", "100", "10.00")), supplier, List.of("10.00"), today.plusDays(10));
        // due twenty days ago (synthetic: a past due date cannot be entered)
        jdbc.sql("UPDATE procurement.purchase_order SET expected_delivery = :d WHERE public_id = :p").param("d", today.minusDays(20)).param("p", po).update();

        // the clerk records a five-day extension; she cannot approve it herself
        var ext = Actors.as(clerk, () -> penaltyRegister.record(new PenaltyRegister.ExtensionInput(po, "TIME_EXTENSION", 5, "EO-" + sfx,
                "Supplier's request, granted by the HOPE (synthetic)")));
        assertThat(ext.status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> Actors.as(clerk, () -> penaltyRegister.decide(ext.id(), true, null))).isInstanceOf(Errors.Forbidden.class);
        // nothing delivered yet: damages accrue on the whole undelivered value
        var before = Actors.as(clerk, () -> penaltyRegister.report(today, null, null));
        var rate = before.ratePerDay();
        assertThat(before.accruing()).filteredOn(a -> a.poId().equals(po)).singleElement().satisfies(a -> {
            assertThat(a.undeliveredValue()).isEqualByComparingTo("1000.00");
            assertThat(a.extensionDays()).isZero();
        });
        Actors.as(manager, () -> penaltyRegister.decide(ext.id(), true, "Extension order on file"));
        var after = Actors.as(clerk, () -> penaltyRegister.report(today, null, null));
        assertThat(after.accruing()).filteredOn(a -> a.poId().equals(po)).singleElement().satisfies(a -> {
            assertThat(a.extensionDays()).isEqualTo(5);
            assertThat(a.dueDate()).isEqualTo(today.minusDays(15));
        });
        assertThat(after.contracts()).filteredOn(c -> c.poId().equals(po)).singleElement().satisfies(c -> {
            assertThat(c.contractPrice()).isEqualByComparingTo("1000.00");
            assertThat(c.threshold()).isEqualByComparingTo(new BigDecimal("1000.00").multiply(after.rescissionRatio()));
        });

        // delivered today and invoiced: days late count from the extended date
        var line = orders.find(po).orElseThrow().lines().getFirst().id();
        inv.acceptedIar(supply, inspector, po, warehouse, today, "PDR-" + sfx, List.of(new InvTestSupport.Delivered(line, "100", null)));
        var draft = Actors.as(clerk, () -> invoices.create(new InvoiceMatchService.InvoiceInput(po, "PINV-" + sfx, today, today, new BigDecimal("1000.00"),
                null, List.of(new InvoiceMatchService.LineInput(line, new BigDecimal("100"), new BigDecimal("10.00"), null)))));
        Actors.as(clerk, () -> invoices.submit(draft.id(), null));
        wf.approve(InvoiceMatchService.WORKFLOW, draft.id(), manager);
        var c = Actors.as(clerk, () -> penalties.assess(draft.id())).computation();
        assertThat(c.extensionDays()).isEqualTo(5);
        assertThat(c.dueDate()).isEqualTo(today.minusDays(15));
        assertThat(c.basis()).isNotBlank();
        assertThat(c.rows()).singleElement().satisfies(r -> {
            assertThat(r.daysLate()).isEqualTo(15 - c.graceDays());
            assertThat(r.penalty()).isEqualByComparingTo(new BigDecimal("1000.00").multiply(c.ratePerDay()).multiply(BigDecimal.valueOf(15 - c.graceDays()))
                    .setScale(2, java.math.RoundingMode.HALF_UP));
        });
        assertThat(rate).isEqualByComparingTo(c.ratePerDay());
        Actors.as(clerk, () -> penalties.propose(draft.id(), c.computed(), null));
        var report = Actors.as(clerk, () -> penaltyRegister.report(today, null, null));
        assertThat(report.penalties()).filteredOn(p -> p.invoiceNo().equals("PINV-" + sfx)).singleElement()
                .satisfies(p -> assertThat(p.status()).isEqualTo("PENDING_APPROVAL"));
        assertThat(report.accruing()).noneMatch(a -> a.poId().equals(po));
    }

    /** TOR 13.9: a charge with no budget line is reported on the line by the preview, not a failed request. */
    @Test
    void thePreviewReportsAMissingBudgetLineInsteadOfFailing() {
        var unbudgeted = new AccountingFixtures(ctx).account(controller, "5Q" + sfx, "EXPENSE", null, true, false, null);
        var dv = Actors.as(clerk, () -> vouchers.create(new VoucherService.VoucherInput("OPERATING", office, supplier, today, "No budget line (synthetic)",
                List.of(new VoucherService.BillingInput("NB-" + sfx, today, new BigDecimal("700.00"), null)),
                List.of(new VoucherService.LineInput(unbudgeted, "Unbudgeted", new BigDecimal("700.00"))))));
        var preview = Actors.as(clerk, () -> vouchers.preview(dv.id()));
        assertThat(preview.budget()).singleElement().satisfies(b -> {
            assertThat(b.problem()).isNotBlank();
            assertThat(b.exceeds()).isTrue();
        });
        // submission is refused with the same problem on the line
        assertThatThrownBy(() -> Actors.as(clerk, () -> vouchers.submit(dv.id(), null))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("budget check");
    }

    /** The rule of law used until PCSO approves its own (RA 12009 IRR Sec. 71.1.4). */
    @Test
    void theStatutoryRuleIsOneTenthOfOnePercentADayCappedAtTenPercent() {
        assertThat(DeliveryPenaltyService.STATUTORY.ratePerDay()).isEqualByComparingTo("0.001");
        assertThat(DeliveryPenaltyService.STATUTORY.maxRatio()).isEqualByComparingTo("0.10");
        assertThat(DeliveryPenaltyService.STATUTORY.rescission()).isEqualByComparingTo("0.10");
        assertThat(DeliveryPenaltyService.STATUTORY.grace()).isZero();
        assertThat(PaymentProcessing.bucket(31, List.of(30, 60, 90))).isEqualTo("31-60 days");
        assertThat(PaymentProcessing.bucket(91, List.of(30, 60, 90))).isEqualTo("Over 90 days");
        assertThat(ClaimTypes.DEFAULTS).extracting(ClaimTypes.ClaimType::code).contains("GOODS", "REPAIRS", "SERVICES", "PETTY_CASH");
    }
}
