package ph.gov.pcso.fas.suppliers.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 88, supplier and claimant master (TOR 12.1-12.10): account groups with their own mandatory fields, code
 * series and one-time limits; effective-dated, prospective changes with a field-level log; statuses that hold payments
 * or stop transactions; verified bank changes; confidential claimants; duplicates; the schedule and the subledger
 * reconciliation. Synthetic data.
 */
class SupplierMasterIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    SupplierService suppliers;
    @Autowired
    SupplierDirectory directory;
    @Autowired
    SupplierSchedule schedule;
    @Autowired
    BusinessClock clock;
    @Autowired
    JdbcClient jdbc;

    long admin, approver, procurement, apClerk;
    String sfx;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        admin = fx.user("Supplier Admin 88");
        approver = fx.user("Supplier Approver 88");
        procurement = fx.user("Procurement Officer 88");
        apClerk = fx.user("AP Clerk 88");
        fx.activeGrant(admin, "SUPPLIER_ADMIN");
        fx.activeGrant(approver, "SUPPLIER_APPROVER");
        fx.activeGrant(procurement, "PROCUREMENT_OFFICER");
        fx.activeGrant(apClerk, "AP_CLERK");
        sfx = String.format("%06d", System.nanoTime() % 1_000_000);
    }

    private String tin(int n) {
        return "8" + sfx + n + "0" + "00000";
    }

    private SupplierService.Details details(String name, String tin, String group) {
        return new SupplierService.Details(name, null, "CORPORATION", tin, "VAT", "Manila", "ap@example.invalid", "02-8888-0000",
                null, "Juan Contact", null, 30, group, null, null);
    }

    private String approved(String code, SupplierService.Details d) {
        var c = Actors.as(admin, () -> suppliers.requestCreate(code, d, "accreditation"));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        return c.supplierCode();
    }

    @Test
    void accountGroupsSetMandatoryFieldsAndOneTimeLimits() {
        var groups = Actors.as(admin, () -> suppliers.groups());
        assertThat(groups.groups()).extracting(SupplierService.GroupView::code).contains("REGULAR", "ONE_TIME", "CLAIMANT");
        // a one-time payee needs only its name, address and TIN (TOR 12.4); a regular one the TOR 12.2 list
        var minimal = new SupplierService.Details("One-time Vendor " + sfx, null, "INDIVIDUAL", tin(1), "NON_VAT", "Quezon City", null, null,
                null, null, null, null, "ONE_TIME", null, null);
        var code = approved("OT" + sfx, minimal);
        var ref = directory.findByCode(code).orElseThrow();
        assertThat(ref.maxVouchers()).isEqualTo(1);
        assertThat(directory.liveVouchers(ref.id(), null)).isZero();
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestCreate("RG" + sfx, new SupplierService.Details("Regular " + sfx, null,
                "CORPORATION", tin(2), "VAT", "Manila", null, null, null, null, null, null, "REGULAR", null, null), "incomplete")))
                .isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.violations()).extracting(v -> v.field())
                        .contains("email", "contactPerson", "phone", "paymentTermsDays"));
        // the setting is checked before approval: well formed, and no group that has suppliers dropped
        var validator = ctx.getBean(SupplierAccountGroupsValidator.class);
        assertThat(validator.validate(SupplierAccountGroups.KEY, "[{\"code\":\"X\",\"name\":\"\",\"kind\":\"OTHER\"}]")).isNotEmpty();
        assertThat(validator.validate(SupplierAccountGroups.KEY, """
                [{"code":"REGULAR","name":"Regular","kind":"SUPPLIER","manualCode":true,"requiredFields":["address"]}]""")).anyMatch(p -> p.contains("ONE_TIME"));
    }

    @Test
    void blankCodeTakesTheGroupSeriesAndARejectedRequestVoidsIt() {
        if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'SUPPLIER_REGULAR'").query(Long.class).single() == 0) {
            var fx = new IdentityFixtures(ctx);
            long maker = fx.user("Config Maker 88");
            long checker = fx.user("Config Approver 88");
            fx.activeGrant(maker, "CONFIG_MAKER");
            fx.activeGrant(checker, "CONFIG_APPROVER");
            new ConfigTestSupport(ctx).series(maker, checker, "SUPPLIER_REGULAR", "Regular supplier codes", "SUPPLIER", List.of(),
                    "RS-{SEQ:6}", AccountingFixtures.EPOCH, "NEVER");
        }
        var first = Actors.as(admin, () -> suppliers.requestCreate(null, details("Series One " + sfx, tin(3), "REGULAR"), "auto code"));
        var second = Actors.as(admin, () -> suppliers.requestCreate("", details("Series Two " + sfx, tin(4), "REGULAR"), "auto code"));
        assertThat(first.supplierCode()).isNotBlank().isNotEqualTo(second.supplierCode());
        new WorkflowFixtures(ctx).reject(SupplierService.WORKFLOW, second.id(), approver, "not accredited");
        assertThat(jdbc.sql("""
                SELECT a.status FROM cfg.number_allocation a JOIN sup.supplier_change c ON c.number_allocation_id = a.public_id
                WHERE c.public_id = :id""").param("id", second.id().toString()).query(String.class).single()).isEqualTo("VOID");
    }

    @Test
    void changesAreProspectiveAndOldDocumentsKeepTheOldDetails() {
        var code = approved("PV" + sfx, details("Old Name " + sfx, tin(5), "REGULAR"));
        var today = clock.today();
        var id = directory.findByCode(code).orElseThrow().id();
        // backdating is refused unless it is a correction
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestDetails(code, details("Back " + sfx, tin(5), "REGULAR"), "late",
                today.minusDays(3), false))).isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.code()).isEqualTo("CHANGE_NOT_PROSPECTIVE"));
        // a change from next month is approved now and waits for its date
        var later = today.plusMonths(1).withDayOfMonth(1);
        var c = Actors.as(admin, () -> suppliers.requestDetails(code, details("New Name " + sfx, tin(5), "REGULAR"), "renamed per SEC certificate",
                later, false));
        assertThat(c.fields()).anySatisfy(f -> {
            assertThat(f.field()).isEqualTo("name");
            assertThat(f.before()).isEqualTo("Old Name " + sfx);
            assertThat(f.after()).isEqualTo("New Name " + sfx);
        });
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        Actors.as(admin, () -> suppliers.applyDue());
        assertThat(directory.findByCode(code).orElseThrow().name()).isEqualTo("Old Name " + sfx);
        assertThat(directory.findAsOf(id, today).orElseThrow().name()).isEqualTo("Old Name " + sfx);
        assertThat(directory.findAsOf(id, later).orElseThrow().name()).isEqualTo("New Name " + sfx);
        var view = Actors.as(admin, () -> suppliers.get(code));
        assertThat(view.scheduled()).anySatisfy(s -> assertThat(s.effectiveFrom()).isEqualTo(later));
        assertThat(Actors.as(admin, () -> suppliers.versions(code))).hasSize(2).anySatisfy(v -> assertThat(v.scheduled()).isTrue());
        // versions are kept: the database refuses to rewrite or delete them
        assertThatThrownBy(() -> jdbc.sql("UPDATE sup.supplier_version SET name = 'x' WHERE supplier_id = :s").param("s", id).update())
                .hasMessageContaining("not rewritten");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM sup.supplier_version WHERE supplier_id = :s").param("s", id).update())
                .hasMessageContaining("kept");
    }

    @Test
    void aCorrectionMayBeBackdatedAndDocumentsOfThatDateUseIt() {
        var code = approved("CR" + sfx, details("Misspeled Co " + sfx, tin(6), "REGULAR"));
        var id = directory.findByCode(code).orElseThrow().id();
        var today = clock.today();
        var c = Actors.as(admin, () -> suppliers.requestDetails(code, details("Misspelled Co " + sfx, tin(6), "REGULAR"), "typo in the name",
                today, true));
        assertThat(c.correction()).isTrue();
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        assertThat(directory.findByCode(code).orElseThrow().name()).isEqualTo("Misspelled Co " + sfx);
        assertThat(directory.findAsOf(id, today).orElseThrow().name()).isEqualTo("Misspelled Co " + sfx);
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestDetails(code, details("Future fix " + sfx, tin(6), "REGULAR"), "x",
                today.plusDays(5), true))).isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.code()).isEqualTo("CORRECTION_IN_FUTURE"));
    }

    @Test
    void onHoldTakesDocumentsButNoPaymentsAndBlockedTakesNothing() {
        var code = approved("HD" + sfx, details("Hold Co " + sfx, tin(7), "REGULAR"));
        var hold = Actors.as(admin, () -> suppliers.requestStatus(code, "ON_HOLD", "unliquidated advance under review"));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, hold.id(), approver);
        var ref = directory.findByCode(code).orElseThrow();
        assertThat(ref.canTransact()).isTrue();
        assertThat(ref.payable()).isFalse();
        var block = Actors.as(admin, () -> suppliers.requestStatus(code, "BLOCKED", "GPPB blacklisting order"));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, block.id(), approver);
        ref = directory.findByCode(code).orElseThrow();
        assertThat(ref.canTransact()).isFalse();
        assertThat(ref.payable()).isFalse();
        // a deactivation from a later date waits for its date; the history names reason, approver and dates
        var later = clock.today().plusDays(20);
        var off = Actors.as(admin, () -> suppliers.requestStatus(code, "INACTIVE", "contract ends", later));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, off.id(), approver);
        Actors.as(admin, () -> suppliers.applyDue());
        assertThat(directory.findByCode(code).orElseThrow().status()).isEqualTo("BLOCKED");
        var history = Actors.as(admin, () -> suppliers.statusHistory(code));
        assertThat(history).anySatisfy(h -> {
            assertThat(h.toStatus()).isEqualTo("INACTIVE");
            assertThat(h.applied()).isFalse();
            assertThat(h.effectiveFrom()).isEqualTo(later);
        });
        assertThat(history).anySatisfy(h -> {
            assertThat(h.toStatus()).isEqualTo("ON_HOLD");
            assertThat(h.changedBy()).isNotBlank();
        });
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestStatus(code, "ACTIVE", "back", clock.today().minusDays(1))))
                .isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void claimantsAreConfidentialAndBankChangesAreVerified() {
        var claimant = new SupplierService.Details("Prize Winner " + sfx, null, "INDIVIDUAL", null, "NON_VAT", "Lucena City", null, null,
                null, null, null, null, "CLAIMANT", null, null);
        var code = approved("CL" + sfx, claimant);
        assertThat(directory.findByCode(code).orElseThrow().claimant()).isTrue();
        assertThat(Actors.as(apClerk, () -> suppliers.search(sfx, null))).extracting(SupplierService.SupplierView::code).contains(code);
        assertThat(Actors.as(procurement, () -> suppliers.search(sfx, null))).extracting(SupplierService.SupplierView::code).doesNotContain(code);
        assertThatThrownBy(() -> Actors.as(procurement, () -> suppliers.get(code))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestBankAccount(code, new SupplierService.BankSpec("Land Bank", "Lucena",
                "Prize Winner " + sfx, "001122334455", null, null), "prize payment"))).isInstanceOfSatisfying(Errors.RuleViolation.class,
                e -> assertThat(e.code()).isEqualTo("BANK_VERIFICATION_REQUIRED"));
        var bank = Actors.as(admin, () -> suppliers.requestBankAccount(code, new SupplierService.BankSpec("Land Bank", "Lucena",
                "Prize Winner " + sfx, "001122334455", null, "Bank certificate seen; called the winner at the number on the claim form"), "prize"));
        assertThat(bank.payload().bank().accountNumber()).doesNotContain("0011223");
        assertThat(bank.payload().bank().verification()).contains("Bank certificate");
    }

    @Test
    void duplicatesAreFlaggedByTinAndName() {
        var code = approved("DP" + sfx, details("Acme Trading Inc. " + sfx, tin(8), "REGULAR"));
        var branch = tin(8).substring(0, 9) + "00001";
        var similar = Actors.as(admin, () -> suppliers.similar("ACME TRADING, INCORPORATED " + sfx, branch, null));
        assertThat(similar).anySatisfy(s -> {
            assertThat(s.code()).isEqualTo(code);
            assertThat(s.why()).isEqualTo("same TIN, another branch");
        });
        assertThat(SupplierService.nameKey("Acme Trading, Inc.")).isEqualTo(SupplierService.nameKey("ACME TRADING CORPORATION"));
        var pending = Actors.as(admin, () -> suppliers.requestCreate("DQ" + sfx, details("Other " + sfx, tin(9), "REGULAR"), "new"));
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestCreate("DR" + sfx, details("Again " + sfx, tin(9), "REGULAR"), "dup")))
                .isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.violations()).anySatisfy(v -> assertThat(v.code()).isEqualTo("DUPLICATE_TIN")));
        assertThat(pending.status()).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void scheduleAndReconciliationRun() {
        var code = approved("SC" + sfx, details("Schedule Co " + sfx, tin(0), "REGULAR"));
        var s = Actors.as(apClerk, () -> schedule.schedule(code, null, null));
        assertThat(s.months()).hasSize(clock.today().getMonthValue());
        assertThat(s.balance()).isZero();
        assertThat(s.payablesShown()).isTrue();
        assertThat(s.aging()).containsKeys("Not yet due", "Over 90 days");
        var r = Actors.as(apClerk, () -> schedule.reconcile(null, null));
        assertThat(r.asOf()).isEqualTo(clock.today());
        assertThatThrownBy(() -> Actors.as(procurement, () -> schedule.reconcile(null, null))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(apClerk, () -> schedule.schedule(code, null, LocalDate.of(2199, 1, 1))))
                .isInstanceOf(Errors.RuleViolation.class);
    }
}
