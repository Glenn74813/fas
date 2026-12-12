package localportal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;
import ph.gov.pcso.fas.financialreporting.internal.ReportingTestSupport;

/**
 * Increment 56 on the demo data: the subsidiary ledgers reconcile with the general ledger where their records and the
 * ledger are kept together, and COA's auditors can extract the journal lines with who made and approved them, the
 * receipts, checks, stock movements and the audit log.
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class AuditDataIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext ctx;

    private long user(String name) {
        return jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", name).query(Long.class).single();
    }

    @Test
    void subsidiaryLedgersAreReconciledWithTheLedger() {
        var sections = new ReportingTestSupport(ctx).subledgerReconciliation(user("Demo All Roles"));
        assertThat(sections).extracting(s -> s.split("\\|")[0]).contains("AGENT_RECEIVABLES", "CASH_ADVANCES", "SUPPLIER_PAYABLES", "PROPERTY_REGISTER",
                "PETTY_CASH_FUNDS", "INVENTORY_STOCK", "CONTROL_ACCOUNT_SUBLEDGERS");
        // stock and its ledger are written together (the inventory audit checks the same)
        assertThat(sections).filteredOn(s -> s.startsWith("INVENTORY_STOCK|")).singleElement().satisfies(s -> assertThat(s).startsWith("INVENTORY_STOCK|true|"));
    }

    @Test
    void theSubsidiaryLedgersReconcileAsOfAMonthEndAndEverySourceDocumentPosted() {
        var lastMonthEnd = LocalDate.now().withDayOfMonth(1).minusDays(1);
        var sections = new ReportingTestSupport(ctx).subledgerReconciliation(user("Demo All Roles"), lastMonthEnd);
        assertThat(sections).extracting(s -> s.split("\\|")[0]).contains("BILLING_RECEIVABLES", "INVESTMENTS", "LEASE_LIABILITIES", "UNDEPOSITED_COLLECTIONS",
                "INTER_BRANCH", "CASH_IN_BANK", "AGENT_RECEIVABLES", "PROPERTY_REGISTER");
        // the recovery check finds no approved or issued document of the demo without its posted journal (TOR 1.5)
        var found = ctx.getBean("sourceDocumentsPosted", ph.gov.pcso.fas.shared.integrity.IntegrityCheck.class).run();
        assertThat(found.examples()).isEmpty();
        assertThat(found.problems()).isZero();
    }

    @Test
    void auditorsCanExtractTheRecords() {
        var auditor = user("Ana Administrator"); // holds the AUDITOR role
        var r = new ReportingTestSupport(ctx);
        var from = LocalDate.now().withDayOfYear(1);
        var to = LocalDate.now();
        var gl = r.adHoc(auditor, "GL_LINES", List.of("journalNo", "preparedBy", "approvedBy", "postedAt"), from, to);
        assertThat(gl).isNotEmpty().anyMatch(row -> row.get(1) != null && row.get(3) != null);
        assertThat(r.adHoc(auditor, "COLLECTIONS", List.of("receiptNo", "amount", "cashier"), from, to)).isNotEmpty();
        assertThat(r.adHoc(auditor, "CHECKS", List.of("checkNo", "amount", "preparedBy"), from, to)).isNotEmpty();
        assertThat(r.adHoc(auditor, "STOCK_MOVEMENTS", List.of("docNo", "type", "totalCost"), from, to)).isNotEmpty();
        assertThat(r.adHoc(auditor, "AUDIT_LOG", List.of("occurredAt", "actor", "action"), from, to)).isNotEmpty();
    }
}
