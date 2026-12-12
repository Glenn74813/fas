package ph.gov.pcso.fas.checkmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.accounting.ChartApi;

/** The cash position settings (TOR 15.1, 15.2): parsing and checks of the due-date rule, the buckets and the cash accounts. */
@Tag("TOR-15.1")
@Tag("TOR-15.2")
class CashRequirementSettingsTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final LocalDate DV = LocalDate.of(2026, 11, 2);
    static final LocalDate RECEIVED = LocalDate.of(2026, 11, 20);
    static final LocalDate INVOICED = LocalDate.of(2026, 11, 15);

    @Test
    void thePlaceholdersAreValidAndKeepTheReportAsItWas() {
        var rule = CashRequirementSettings.parseDueRule(CashRequirementPlaceholders.DUE_RULE, JSON);
        assertThat(rule.basis()).isEqualTo(CashRequirementSettings.Basis.BILLING_RECEIVED_PLUS_TERMS);
        assertThat(rule.due(DV, RECEIVED, INVOICED, 30)).isEqualTo(RECEIVED.plusDays(30));
        assertThat(rule.due(DV, null, null, null)).isEqualTo(DV); // no billing, no terms: due on the voucher date
        var buckets = CashRequirementSettings.parseBuckets(CashRequirementPlaceholders.BUCKETS, JSON);
        assertThat(buckets).extracting(CashRequirementSettings.BucketDef::code).containsExactly("OVERDUE_31", "OVERDUE_1_30", "DUE_0_7", "DUE_8_30",
                "DUE_31_60", "DUE_61_90", "DUE_LATER");
        assertThat(CashRequirementSettings.bucket(-10_000, buckets)).isEqualTo("OVERDUE_31");
        assertThat(CashRequirementSettings.bucket(10_000, buckets)).isEqualTo("DUE_LATER");
        assertThat(CashRequirementSettings.parseBoolean(CashRequirementPlaceholders.OBLIGATIONS)).isFalse();
        var cash = FundSourcesCashAccounts.parse(CashRequirementPlaceholders.CASH_ACCOUNTS, JSON);
        assertThat(cash.accounts()).containsExactly("101");
        assertThat(cash.includeBankAccounts()).isTrue();
    }

    @Test
    void eachBasisWorksOutTheDueDate() {
        var invoice = CashRequirementSettings.parseDueRule("{\"basis\":\"INVOICE_DATE_PLUS_TERMS\",\"defaultTermsDays\":15}", JSON);
        assertThat(invoice.due(DV, RECEIVED, INVOICED, 30)).isEqualTo(INVOICED.plusDays(30));
        assertThat(invoice.due(DV, RECEIVED, INVOICED, null)).isEqualTo(INVOICED.plusDays(15));
        assertThat(invoice.due(DV, null, null, 30)).isEqualTo(DV.plusDays(30));
        var voucher = CashRequirementSettings.parseDueRule("{\"basis\":\"VOUCHER_DATE_PLUS_TERMS\"}", JSON);
        assertThat(voucher.due(DV, RECEIVED, INVOICED, 7)).isEqualTo(DV.plusDays(7));
        var fixed = CashRequirementSettings.parseDueRule("{\"basis\":\"VOUCHER_DATE_PLUS_FIXED_DAYS\",\"fixedDays\":45}", JSON);
        assertThat(fixed.due(DV, RECEIVED, INVOICED, 7)).isEqualTo(DV.plusDays(45));
        assertThat(fixed.obligationDue(DV, 7)).isEqualTo(DV.plusDays(45));
        assertThat(voucher.obligationDue(DV, 7)).isEqualTo(DV.plusDays(7));
    }

    @Test
    void aBadDueRuleIsRefusedWithTheReason() {
        assertThatThrownBy(() -> CashRequirementSettings.parseDueRule("{\"basis\":\"WHENEVER\"}", JSON)).hasMessageContaining("BILLING_RECEIVED_PLUS_TERMS");
        assertThatThrownBy(() -> CashRequirementSettings.parseDueRule("{\"basis\":\"VOUCHER_DATE_PLUS_FIXED_DAYS\"}", JSON)).hasMessageContaining("fixed");
        assertThatThrownBy(() -> CashRequirementSettings.parseDueRule("{\"basis\":\"VOUCHER_DATE_PLUS_TERMS\",\"fixedDays\":3}", JSON))
                .hasMessageContaining("only with");
        assertThatThrownBy(() -> CashRequirementSettings.parseDueRule("{\"basis\":\"VOUCHER_DATE_PLUS_TERMS\",\"defaultTermsDays\":400}", JSON))
                .hasMessageContaining("0 to 365");
        assertThatThrownBy(() -> CashRequirementSettings.parseDueRule("not json", JSON)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bucketsMustBeContiguousAndNotOverlap() {
        var ok = CashRequirementSettings.parseBuckets("""
                [{"code":"OVERDUE","label":"Overdue","to":-1},{"code":"WEEK","label":"This week","from":0,"to":6},{"code":"LATER","label":"Later","from":7}]""",
                JSON);
        assertThat(CashRequirementSettings.bucket(-1, ok)).isEqualTo("OVERDUE");
        assertThat(CashRequirementSettings.bucket(6, ok)).isEqualTo("WEEK");
        assertThat(CashRequirementSettings.bucket(7, ok)).isEqualTo("LATER");
        assertThat(CashRequirementSettings.parseBuckets("[{\"code\":\"ALL\",\"label\":\"Everything\"}]", JSON)).hasSize(1);
        // a gap
        assertThatThrownBy(() -> CashRequirementSettings.parseBuckets("""
                [{"code":"A","label":"A","to":-1},{"code":"B","label":"B","from":1}]""", JSON)).hasMessageContaining("neither overlap nor leave a gap");
        // an overlap
        assertThatThrownBy(() -> CashRequirementSettings.parseBuckets("""
                [{"code":"A","label":"A","to":5},{"code":"B","label":"B","from":3}]""", JSON)).hasMessageContaining("neither overlap nor leave a gap");
        // the first bounded below, the last bounded above
        assertThatThrownBy(() -> CashRequirementSettings.parseBuckets("""
                [{"code":"A","label":"A","from":-5,"to":-1},{"code":"B","label":"B","from":0}]""", JSON)).hasMessageContaining("first bucket has no from");
        assertThatThrownBy(() -> CashRequirementSettings.parseBuckets("""
                [{"code":"A","label":"A","to":-1},{"code":"B","label":"B","from":0,"to":9}]""", JSON)).hasMessageContaining("last bucket has no to");
        // from after to, a repeated code, no label, none at all
        assertThatThrownBy(() -> CashRequirementSettings.parseBuckets("""
                [{"code":"A","label":"A","to":-1},{"code":"B","label":"B","from":0,"to":-2},{"code":"C","label":"C","from":-1}]""", JSON))
                .hasMessageContaining("from is after to");
        assertThatThrownBy(() -> CashRequirementSettings.parseBuckets("""
                [{"code":"A","label":"A","to":-1},{"code":"A","label":"B","from":0}]""", JSON)).hasMessageContaining("used twice");
        assertThatThrownBy(() -> CashRequirementSettings.parseBuckets("""
                [{"code":"A","to":-1},{"code":"B","label":"B","from":0}]""", JSON)).hasMessageContaining("label");
        assertThatThrownBy(() -> CashRequirementSettings.parseBuckets("[]", JSON)).hasMessageContaining("1 to 12");
    }

    @Test
    void theCashAccountsTakeTheAccountsBelowEachCodeAndOptionallyTheBanks() {
        var chart = List.of(
                new ChartApi.AccountRef(1, "10101010", "Cash in vault", "ASSET", true, true, false, List.of(1L)),
                new ChartApi.AccountRef(2, "10102020", "Cash in bank - LBP", "ASSET", true, true, false, List.of(2L)),
                new ChartApi.AccountRef(3, "10301010", "Accounts receivable", "ASSET", true, true, false, List.of(3L)),
                new ChartApi.AccountRef(4, "1999", "Holding account", "ASSET", false, true, false, List.of(4L)),
                new ChartApi.AccountRef(5, "19990001", "Bank held elsewhere", "ASSET", true, true, false, List.of(5L, 4L)));
        var placeholder = FundSourcesCashAccounts.parse(CashRequirementPlaceholders.CASH_ACCOUNTS, JSON);
        assertThat(FundSourcesCashAccounts.resolve(placeholder, chart, List.of("19990001"))).containsExactlyInAnyOrder(1L, 2L, 5L);
        var onlyHolding = FundSourcesCashAccounts.parse("{\"accounts\":[\"1999\"],\"includeBankAccounts\":false}", JSON);
        assertThat(FundSourcesCashAccounts.resolve(onlyHolding, chart, List.of("10102020"))).containsExactlyInAnyOrder(4L, 5L);
        assertThat(FundSourcesCashAccounts.unknown(FundSourcesCashAccounts.parse("{\"accounts\":[\"101\",\"777\"]}", JSON), chart)).containsExactly("777");
        assertThatThrownBy(() -> FundSourcesCashAccounts.parse("{\"accounts\":[],\"includeBankAccounts\":false}", JSON)).hasMessageContaining("at least one");
        assertThatThrownBy(() -> FundSourcesCashAccounts.parse("{\"accounts\":[\"101\",\"101\"]}", JSON)).hasMessageContaining("twice");
    }
}
