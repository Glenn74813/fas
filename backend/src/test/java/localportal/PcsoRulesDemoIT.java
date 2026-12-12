package localportal;

import static org.assertj.core.api.Assertions.assertThat;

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
import ph.gov.pcso.fas.accountspayable.internal.PcsoRulesDemoSupport;

/** Increment 101: the demo portal runs on approved PCSO-style rules, not on defaults waiting for PCSO. */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class PcsoRulesDemoIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext ctx;

    private long user(String name) {
        return jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", name).query(Long.class).single();
    }

    @Test
    @Tag("TOR-13.13")
    void theLateDeliveryPenaltyIsDeductedOnTheVoucherAndPostedToFinesAndPenalties() {
        var dv = jdbc.sql("""
                SELECT dv.dv_no, dv.status, dv.gross_amount, dv.penalty_amount, dv.penalty_account, dv.claim_type, dv.journal_id
                FROM ap.disbursement_voucher dv JOIN sup.supplier s ON s.id = dv.supplier_id WHERE s.code = :s""").param("s", PcsoRulesDemo.SUPPLIER)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getString(5), rs.getString(6),
                        rs.getString(7)}).single();
        assertThat(dv[1]).isEqualTo("APPROVED");
        assertThat((BigDecimal) dv[2]).isEqualByComparingTo("30000.00");
        // 25 days late x 0.1% x 30,000
        assertThat((BigDecimal) dv[3]).isEqualByComparingTo("750.00");
        assertThat(dv[4]).isEqualTo("40202230");
        assertThat(dv[5]).isEqualTo("GOODS");
        var credit = jdbc.sql("""
                SELECT SUM(l.credit) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.public_id = :j AND a.code = '40202230'""").param("j", UUID.fromString((String) dv[6])).query(BigDecimal.class).single();
        assertThat(credit).isEqualByComparingTo("750.00");
        // the penalty was set by the AP clerk and approved by the Department Manager, under the approved rule
        assertThat(jdbc.sql("""
                SELECT p.status + ':' + CAST(CASE WHEN p.prepared_by <> p.decided_by THEN 1 ELSE 0 END AS NVARCHAR(1)) + ':'
                    + CAST(CASE WHEN p.rule_version_id IS NULL THEN 0 ELSE 1 END AS NVARCHAR(1))
                FROM ap.delivery_penalty p JOIN ap.supplier_invoice i ON i.id = p.invoice_id WHERE i.invoice_no = :n""").param("n", PcsoRulesDemo.INVOICE)
                .query(String.class).single()).isEqualTo("APPROVED:1:1");
    }

    @Test
    void everySettingThatWaitedOnPcsoHasAnApprovedDemoVersionByASecondPerson() {
        for (var key : List.of("ap.late-delivery-penalty", "ap.claim-types", "ap.withholding-taxes", "ap.dst", "ap.lgu-shares", "ap.remittance-agencies",
                "ap.dv-fund-prefixes")) {
            var v = jdbc.sql("""
                    SELECT TOP 1 CAST(CASE WHEN decided_by <> proposed_by THEN 1 ELSE 0 END AS INT) FROM cfg.config_version
                    WHERE config_key = :k AND scope_ref = '' AND status = 'APPROVED' AND effective_from <= CAST(GETDATE() AS DATE) ORDER BY effective_from DESC""")
                    .param("k", key).query(Integer.class).optional();
            assertThat(v).as(key).contains(1);
        }
        var support = new PcsoRulesDemoSupport(ctx);
        long olga = user("Olga AP Clerk");
        assertThat(support.taxSettingsOnDefault(olga)).isEmpty();
        assertThat(support.claimTypeCodes()).as("an approved list is in force (CoaComplianceIT may have approved a later one)").isNotEmpty();
        // the demo's own version, approved by a second person
        var demoList = jdbc.sql("""
                SELECT value_text FROM cfg.config_version WHERE config_key = 'ap.claim-types' AND status = 'APPROVED' AND value_text LIKE '%CASH_ADVANCE%'""")
                .query(String.class).single();
        for (var code : List.of("GOODS", "INFRASTRUCTURE", "CONSULTANCY", "PROFESSIONAL", "SALARIES", "TRAVEL", "PRIZES", "CHARITY", "UTILITIES", "RENT",
                "CASH_ADVANCE", "PETTY_CASH")) {
            assertThat(demoList).contains("\"code\":\"" + code + "\"");
        }
        var invoice = jdbc.sql("SELECT public_id FROM ap.supplier_invoice WHERE invoice_no = :n").param("n", PcsoRulesDemo.INVOICE).query(UUID.class).single();
        assertThat(support.penaltyBasis(olga, invoice)).isEqualTo("PCSO's approved late-delivery penalty rule");
    }

    @Test
    @Tag("TOR-11.4")
    void everyDemoGameHasItsTicketPriceAndLguShareRule() {
        var dst = jdbc.sql("""
                SELECT TOP 1 value_text FROM cfg.config_version WHERE config_key = 'ap.dst' AND status = 'APPROVED' ORDER BY effective_from DESC""")
                .query(String.class).single();
        var lgu = jdbc.sql("""
                SELECT TOP 1 value_text FROM cfg.config_version WHERE config_key = 'ap.lgu-shares' AND status = 'APPROVED' ORDER BY effective_from DESC""")
                .query(String.class).single();
        var games = jdbc.sql("SELECT code, product_line FROM rev.game").query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list();
        assertThat(games).isNotEmpty();
        for (var g : games) {
            assertThat(dst).as(g[0]).contains("\"" + g[0] + "\":");
            assertThat(lgu).as(g[0]).contains("\"" + (g[1] == null || g[1].isBlank() ? g[0] : g[1].trim().toUpperCase()) + "\"");
        }
        assertThat(lgu).contains("\"LOTTO\"", "\"STL\"", "\"DIGIT\"");
        // the withholding table gives an ATC for every entry
        var wt = jdbc.sql("""
                SELECT TOP 1 value_text FROM cfg.config_version WHERE config_key = 'ap.withholding-taxes' AND status = 'APPROVED' ORDER BY effective_from DESC""")
                .query(String.class).single();
        assertThat(wt.split("\\{\"code\"").length - 1).isEqualTo(wt.split("\"atc\"").length - 1).isGreaterThanOrEqualTo(13);
    }

    @Test
    @Tag("TOR-13.15")
    void theTransmittalSlipInForceIsThePcsoStyleLayout() {
        var body = jdbc.sql("""
                SELECT TOP 1 body FROM doc.template_version WHERE document_type = 'TRANSMITTAL_SLIP' AND status = 'APPROVED'
                ORDER BY version_no DESC""").query(String.class).single();
        assertThat(body).contains("PCSO-AD Form No. TS-01 (demo)").contains("Noted by").doesNotContain("PCSO may replace this format");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM doc.template_version WHERE document_type = 'TRANSMITTAL_SLIP' AND status = 'PENDING'").query(Integer.class)
                .single()).isZero();
    }
}
