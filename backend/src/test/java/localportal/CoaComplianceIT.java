package localportal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;
import ph.gov.pcso.fas.documents.internal.SupportingDocumentsTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.FaTestSupport;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * The controls added after the review against the COA references (increment 52), on the demo data: what the demo
 * recorded holds together, and the rules refuse what the references forbid.
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class CoaComplianceIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext ctx;

    private long user(String name) {
        return jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", name).query(Long.class).single();
    }

    private BigDecimal journalTotal(String sourceType) {
        return jdbc.sql("""
                SELECT ISNULL(SUM(j.total_debit), 0) FROM acct.journal j WHERE j.status IN ('POSTED', 'REVERSED')
                  AND EXISTS (SELECT 1 FROM acct.posting_link pl WHERE pl.journal_id = j.id AND pl.source_type = :t)""")
                .param("t", sourceType).query(BigDecimal.class).single();
    }

    /** The code of the domain error {@code work} fails with, however it is wrapped. */
    private static String code(Runnable work) {
        try {
            work.run();
        } catch (Throwable t) {
            for (var c = t; c != null; c = c.getCause()) {
                if (c instanceof DomainException e) {
                    return e.code();
                }
            }
            throw t;
        }
        return null;
    }

    @Test
    void lostPropertyIsChargedAndRelievedAsTheCircularSays() {
        var rows = jdbc.sql("SELECT kind, issued, status, charge_journal_id, relief_journal_id, charge_amount FROM fa.loss_report ORDER BY id")
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getBoolean(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBigDecimal(6)}).list();
        // issued items are charged on the report; the stolen PPE was relieved and its charge reversed
        assertThat(rows).filteredOn(r -> r[0].equals("LOST")).singleElement().satisfies(r -> {
            assertThat(r[2]).isEqualTo("CHARGED");
            assertThat(r[3]).isNotNull();
            assertThat((BigDecimal) r[5]).isEqualByComparingTo("4800.00");
        });
        assertThat(rows).filteredOn(r -> r[0].equals("STOLEN")).singleElement().satisfies(r -> {
            assertThat(r[2]).isEqualTo("RELIEVED");
            assertThat(r[3]).isNotNull();
            assertThat(r[4]).isNotNull();
        });
        // in storage: 40 days without a request is charged by the daily run; a request filed in time stops the charge
        assertThat(rows).filteredOn(r -> r[0].equals("DESTROYED")).singleElement().satisfies(r -> assertThat(r[2]).isEqualTo("CHARGED"));
        assertThat(rows).filteredOn(r -> r[0].equals("DAMAGED")).singleElement().satisfies(r -> {
            assertThat(r[2]).isEqualTo("RELIEF_REQUESTED");
            assertThat(r[3]).isNull();
        });
        // the charge is Dr Due from Officers and Employees / Cr Other Deferred Credits
        var lines = jdbc.sql("""
                SELECT a.code, SUM(l.debit), SUM(l.credit) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND EXISTS (SELECT 1 FROM acct.posting_link pl WHERE pl.journal_id = j.id AND pl.source_type = 'LOSS_REPORT')
                GROUP BY a.code ORDER BY a.code""")
                .query((rs, n) -> rs.getString(1) + ":" + (rs.getBigDecimal(2).signum() > 0 ? "Dr" : "Cr")).list();
        assertThat(lines).containsExactly("10399020:Dr", "20501990:Cr");
    }

    @Test
    void lowAndHighValuedItemsGoOnSeparateIcsAndLowValuedAccountabilityEnds() {
        long pat = user("Pat Property Officer");
        long ray = user("Ray Property Approver");
        var today = ctx.getBean(BusinessClock.class).today();
        var fa = new FaTestSupport(ctx);
        var ho = jdbc.sql("SELECT public_id FROM org.org_unit WHERE code = 'HO'").query(UUID.class).single();
        var low1 = fa.approvedOpening(pat, ray, "FURN", "Visitor chair (test)", "VC-T1", "3500.00", today.minusYears(1), "OPERATING", ho, "Lobby");
        var low2 = fa.approvedOpening(pat, ray, "FURN", "Visitor chair (test)", "VC-T2", "3500.00", today.minusYears(1), "OPERATING", ho, "Lobby");
        var high = fa.approvedOpening(pat, ray, "FURN", "Executive desk (test)", "ED-T1", "18000.00", today.minusYears(1), "OPERATING", ho, "Office");
        var employee = jdbc.sql("SELECT TOP 1 public_id FROM ar.employee WHERE status = 'ACTIVE' AND employee_no = 'EMP-0002'").query(UUID.class).single();

        assertThatThrownBy(() -> fa.issued(pat, employee, today, List.of(low1, high))).isInstanceOf(DomainException.class)
                .hasFieldOrPropertyWithValue("code", "MIXED_VALUE_CLASSES");
        fa.issued(pat, employee, today, List.of(low1));
        fa.issued(pat, employee, today, List.of(high));
        assertThat(jdbc.sql("""
                SELECT d.value_class FROM fa.accountability d JOIN fa.accountability_line l ON l.accountability_id = d.id JOIN fa.asset a ON a.id = l.asset_id
                WHERE a.serial_no IN ('VC-T1', 'ED-T1') ORDER BY a.serial_no DESC""").query(String.class).list()).containsExactly("LOW", "HIGH");
        // a second low-valued chair while the first is within its life needs a reason
        assertThatThrownBy(() -> fa.issued(pat, employee, today, List.of(low2))).isInstanceOf(DomainException.class)
                .hasFieldOrPropertyWithValue("code", "SAME_NATURE_HELD");

        // 60 months on, the low-valued chair's accountability ends; the high-valued desk stays until returned
        fa.daily(today.plusMonths(60));
        assertThat(jdbc.sql("SELECT serial_no + ':' + status FROM fa.asset WHERE serial_no IN ('VC-T1', 'ED-T1') ORDER BY serial_no DESC").query(String.class)
                .list()).containsExactly("VC-T1:LIFE_ENDED", "ED-T1:ISSUED");
    }

    @Test
    void dishonoredChecksAndCashierVariancesAreRecorded() {
        assertThat(jdbc.sql("SELECT r.status FROM cash.dishonored_check d JOIN cash.receipt r ON r.id = d.receipt_id").query(String.class).list())
                .containsOnly("DISHONORED");
        assertThat(jdbc.sql("SELECT status FROM cash.dishonored_check ORDER BY id").query(String.class).list()).containsExactly("REDEEMED", "OPEN");
        assertThat(journalTotal("DISHONORED_CHECK")).isEqualByComparingTo("27700.00");
        assertThat(jdbc.sql("""
                SELECT kind + ':' + status FROM cash.cash_variance
                WHERE id NOT IN (SELECT cash_variance_id FROM cash.cashier_session WHERE cash_variance_id IS NOT NULL) ORDER BY id""").query(String.class).list())
                .containsExactly("SHORTAGE:RESTITUTED", "OVERAGE:RECORDED");
        assertThat(journalTotal("CASH_SHORTAGE")).isEqualByComparingTo("1250.00");
        assertThat(journalTotal("CASH_OVERAGE")).isEqualByComparingTo("340.00");
    }

    @Test
    void coaFindingsAreSummarized() {
        var summary = jdbc.sql("SELECT status, COUNT(*) FROM coa.audit_recommendation GROUP BY status ORDER BY status")
                .query((rs, n) -> rs.getString(1) + "=" + rs.getInt(2)).list();
        assertThat(summary).containsExactly("IMPLEMENTED=4", "NOT_APPLICABLE=1", "NOT_IMPLEMENTED=2", "PARTIAL=3");
        assertThat(jdbc.sql("SELECT notice_no + ':' + status + ':' + CAST(CAST(amount - settled_amount AS DECIMAL(19,2)) AS NVARCHAR(30)) FROM coa.audit_notice ORDER BY id")
                .query(String.class).list()).hasSize(4).anyMatch(s -> s.endsWith(":OPEN:90000.00")).anyMatch(s -> s.contains(":LIFTED:"))
                .anyMatch(s -> s.contains(":APPEALED:"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ar.fidelity_bond WHERE status = 'ACTIVE'").query(Integer.class).single()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void aVoucherNeedsTheDocumentsOfItsKindOfClaimBeforeApproval() {
        long maker = user("Ivan Config Maker");
        long checker = user("Joy Config Approver");
        long olga = user("Olga AP Clerk");
        long carla = user("Carla Chief Accountant");
        var pending = jdbc.sql("SELECT TOP 1 public_id, dv_date FROM ap.disbursement_voucher WHERE status = 'PENDING_APPROVAL' ORDER BY id")
                .query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)), rs.getObject(2, java.time.LocalDate.class)}).single();
        var dv = (UUID) pending[0];
        new ConfigTestSupport(ctx).approved(maker, checker, "ap.claim-types",
                "[{\"code\":\"SERVICES\",\"name\":\"Payment for services\",\"documents\":[\"Statement of account\",\"Certificate of service rendered\"]}]",
                (java.time.LocalDate) pending[1]);
        var wf = new WorkflowFixtures(ctx);
        assertThat(code(() -> wf.approve("AP_DV", dv, carla))).isEqualTo("CLAIM_TYPE_REQUIRED");
        new ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport(ctx).claimType(olga, dv, "SERVICES");
        assertThat(code(() -> wf.approve("AP_DV", dv, carla))).isEqualTo("SUPPORTING_DOCUMENTS_MISSING");
        var docs = new SupportingDocumentsTestSupport(ctx);
        docs.attach(olga, "DISBURSEMENT_VOUCHER", dv.toString(), "Statement of account");
        docs.attach(olga, "DISBURSEMENT_VOUCHER", dv.toString(), "Certificate of service rendered");
        wf.approve("AP_DV", dv, carla);
        assertThat(jdbc.sql("SELECT status FROM ap.disbursement_voucher WHERE public_id = :id").param("id", dv).query(String.class).single()).isEqualTo("APPROVED");
        assertThat(docs.kinds(carla, "DISBURSEMENT_VOUCHER", dv.toString())).hasSize(2);
    }
}
