package ph.gov.pcso.fas.suppliers.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Supplier master with maker-checker, TIN uniqueness, masked bank accounts and status control. Synthetic data. */
class SupplierIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    SupplierService suppliers;
    @Autowired
    SupplierDirectory directory;

    long admin, approver;
    String sfx;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        admin = fx.user("Supplier Admin");
        approver = fx.user("Supplier Approver");
        fx.activeGrant(admin, "SUPPLIER_ADMIN");
        fx.activeGrant(approver, "SUPPLIER_APPROVER");
        sfx = String.format("%06d", System.nanoTime() % 1_000_000);
    }

    /** A synthetic 9-digit TIN plus a 5-digit branch code that is unique per test. */
    private String tin(int n) {
        return "9" + sfx + n + "0" + "-00000";
    }

    private SupplierService.Details details(String name, String tin) {
        return new SupplierService.Details(name, null, "CORPORATION", tin, "VAT", "Manila", "ap@example.invalid", "02-8888-0000",
                null, "Juan Contact", null, 30, "REGULAR", null, null);
    }

    private String approvedSupplier(String code, String tin) {
        var c = Actors.as(admin, () -> suppliers.requestCreate(code, details("Supplier " + code, tin), "accreditation"));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        return code;
    }

    @Test
    void newSupplierExistsOnlyAfterAnotherPersonApproves() {
        var code = "S" + sfx;
        var c = Actors.as(admin, () -> suppliers.requestCreate(code, details("Acme " + sfx, tin(1)), "new vendor"));
        assertThat(directory.findByCode(code)).isEmpty();
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), admin))
                .isInstanceOf(Errors.SodViolation.class);
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        var s = directory.findByCode(code).orElseThrow();
        assertThat(s.active()).isTrue();
        assertThat(s.tin()).isEqualTo(tin(1).replace("-", ""));
    }

    @Test
    void mandatoryFieldsFollowTor12() {
        var missing = new SupplierService.Details("No contact", null, "CORPORATION", tin(7), "VAT", null, null, null, null, null,
                null, null, "WEEKLY", null, null);
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestCreate("X" + sfx, missing, "incomplete")))
                .isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.violations())
                        .extracting(v -> v.field()).contains("address", "email", "contactPerson", "phone", "paymentTermsDays", "accountGroup"));
    }

    @Test
    void tinIsValidatedAndUnique() {
        approvedSupplier("T" + sfx, tin(2));
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestCreate("U" + sfx, details("Copy", tin(2)), "dup")))
                .isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.violations())
                        .anySatisfy(v -> assertThat(v.code()).isEqualTo("DUPLICATE_TIN")));
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestCreate("V" + sfx, details("Bad", "12345"), "bad")))
                .isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void bankAccountsAreApprovedAndShownMasked() {
        var code = approvedSupplier("B" + sfx, tin(3));
        var change = Actors.as(admin, () -> suppliers.requestBankAccount(code, new SupplierService.BankSpec("Land Bank",
                "Quezon City", "Supplier " + code, "1234-5678-90", null), "for LDDAP-ADA"));
        assertThat(change.payload().bank().accountNumber()).endsWith("7890").doesNotContain("123456");
        assertThat(directory.paymentAccounts(directory.findByCode(code).orElseThrow().publicId())).isEmpty();
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, change.id(), approver);

        var view = Actors.as(admin, () -> suppliers.get(code));
        assertThat(view.bankAccounts()).singleElement().satisfies(b -> assertThat(b.accountNumberMasked()).isEqualTo("******7890"));
        assertThat(directory.paymentAccounts(view.id())).singleElement()
                .satisfies(a -> assertThat(a.accountNumber()).isEqualTo("1234567890"));
    }

    @Test
    void blockedSupplierIsNotActive() {
        var code = approvedSupplier("K" + sfx, tin(4));
        var c = Actors.as(admin, () -> suppliers.requestStatus(code, "BLOCKED", "GPPB blacklisting order"));
        assertThatThrownBy(() -> Actors.as(admin, () -> suppliers.requestDetails(code, details("x", tin(4)), "while pending")))
                .isInstanceOf(Errors.Conflict.class);
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        assertThat(directory.findByCode(code).orElseThrow().active()).isFalse();
        assertThat(Actors.as(admin, () -> suppliers.get(code)).statusReason()).isEqualTo("GPPB blacklisting order");
    }

    @Test
    void uploadCreatesSuppliersAndRejectsRepeatedTins() {
        var header = "code,name,supplier_type,tin,vat_status,address,email,phone,contact_person,payment_terms_days,account_group\n";
        var tail = ",Manila,ap@example.invalid,02-8888-0000,Juan Contact,30,REGULAR\n";
        var ok = header + "M1" + sfx + ",Uploaded One,CORPORATION," + tin(5) + ",VAT" + tail
                + "M2" + sfx + ",Uploaded Two,FOREIGN,,NON_VAT" + tail.replace("REGULAR", "ONE_TIME");
        var job = Actors.as(admin, () -> ImportTestSupport.upload(ctx, "SUPPLIERS", "suppliers.csv",
                new ByteArrayInputStream(ok.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).isEqualTo("VALIDATED");
        Actors.as(admin, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_SUPPLIERS", job.id(), approver);
        assertThat(directory.findByCode("M1" + sfx)).isPresent();
        assertThat(directory.findByCode("M2" + sfx)).isPresent();

        var twice = header + "N1" + sfx + ",A,CORPORATION," + tin(6) + ",VAT" + tail + "N2" + sfx + ",B,CORPORATION," + tin(6) + ",VAT" + tail;
        var bad = Actors.as(admin, () -> ImportTestSupport.upload(ctx, "SUPPLIERS", "twice.csv",
                new ByteArrayInputStream(twice.getBytes(StandardCharsets.UTF_8))));
        assertThat(bad.status()).isEqualTo("HAS_ERRORS");
    }
}
