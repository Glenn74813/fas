package ph.gov.pcso.fas.checkmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Increment 93: assignment rules, bank file layouts, exception findings and the absence of any funds override (TOR 15.11, 15.13-15.15). */
@Tag("TOR-15.11")
@Tag("TOR-15.13")
@Tag("TOR-15.14")
@Tag("TOR-15.15")
class CheckPreparationRulesTest {

    static final LocalDate D = LocalDate.of(2026, 12, 11);
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    static CheckAssignmentRules.Rule rule(String code, int version, int priority, String fund, String group, BigDecimal min, BigDecimal max, long bank,
            LocalDate from, LocalDate to) {
        return new CheckAssignmentRules.Rule(version * 100L + bank, code, version, "Rule " + code, priority, fund, group, null, null, null, min, max, bank,
                from, to);
    }

    static CheckAssignmentRules.Facts facts(String fund, String group, String amount) {
        return new CheckAssignmentRules.Facts(fund, group, null, List.of(1L), "PHP", new BigDecimal(amount));
    }

    @Test
    void theFirstMatchingRuleByPriorityPicksTheBankAccount() {
        var rules = List.of(rule("A", 1, 100, "OPERATING", null, null, null, 1, D.minusDays(10), null),
                rule("B", 1, 10, "OPERATING", "CLAIMANT", null, null, 2, D.minusDays(10), null),
                rule("C", 1, 50, "OPERATING", null, new BigDecimal("1000000"), null, 3, D.minusDays(10), null));
        assertThat(CheckAssignmentRules.pick(rules, facts("OPERATING", "REGULAR", "500.00"), D)).get().extracting(CheckAssignmentRules.Rule::bankAccountId)
                .isEqualTo(1L);
        assertThat(CheckAssignmentRules.pick(rules, facts("OPERATING", "CLAIMANT", "5000000"), D)).get()
                .extracting(CheckAssignmentRules.Rule::bankAccountId).isEqualTo(2L);
        assertThat(CheckAssignmentRules.pick(rules, facts("OPERATING", "REGULAR", "1000000"), D)).get()
                .extracting(CheckAssignmentRules.Rule::bankAccountId).isEqualTo(3L);
        assertThat(CheckAssignmentRules.pick(rules, facts("CHARITY", "REGULAR", "1"), D)).isEmpty();
    }

    @Test
    void aLaterVersionReplacesTheRuleFromItsDateAndAnEndDateEndsIt() {
        var v1 = rule("A", 1, 100, "OPERATING", null, null, null, 1, D.minusDays(30), null);
        var v2 = rule("A", 2, 100, "OPERATING", null, null, null, 2, D.plusDays(5), null);
        var f = facts("OPERATING", "REGULAR", "10");
        assertThat(CheckAssignmentRules.pick(List.of(v1, v2), f, D)).get().extracting(CheckAssignmentRules.Rule::bankAccountId).isEqualTo(1L);
        assertThat(CheckAssignmentRules.pick(List.of(v1, v2), f, D.plusDays(5))).get().extracting(CheckAssignmentRules.Rule::bankAccountId).isEqualTo(2L);
        var ended = rule("A", 3, 100, "OPERATING", null, null, null, 2, D.plusDays(10), D.plusDays(20));
        assertThat(CheckAssignmentRules.pick(List.of(v1, v2, ended), f, D.plusDays(21))).isEmpty();
    }

    @Test
    void positivePayCsvHasHeaderRecordsAndTrailer() {
        var l = BankFileLayouts.positivePay(BankFileLayouts.DEMO_POSITIVE_PAY, json);
        var text = BankFileLayouts.render(l, "000123", List.of(new BankFileLayouts.Item("ISSUE", "0005001", D, new BigDecimal("1234.5"), "Ana, Inc."),
                new BankFileLayouts.Item("VOID", "0004999", D, new BigDecimal("10"), "Ben")));
        assertThat(text.split("\r\n")).containsExactly("Account number,Check number,Issue date,Amount,Payee,Issue or void",
                "000123,0005001,2026-12-11,1234.50,\"Ana, Inc.\",I", "000123,0004999,2026-12-11,10.00,Ben,V", "TOTAL,2,1234.50");
    }

    @Test
    void positivePayFixedWidthPadsCutsAndCountsCents() {
        var l = BankFileLayouts.positivePay("""
                {"format":"FIXED","dateFormat":"MMddyy","amountFormat":"CENTS","issueCode":"20","voidCode":"26",
                 "fields":[{"field":"ACCOUNT_NUMBER","width":10,"pad":"0","align":"RIGHT"},{"field":"CHECK_NO","width":8,"pad":"0","align":"RIGHT"},
                           {"field":"AMOUNT","width":10,"pad":"0","align":"RIGHT"},{"field":"CHECK_DATE","width":6},{"field":"ACTION","width":2},
                           {"field":"PAYEE","width":5}],
                 "trailer":[{"field":"LITERAL","value":"T","width":1},{"field":"COUNT","width":4,"pad":"0","align":"RIGHT"}]}""", json);
        var lines = BankFileLayouts.render(l, "123456", List.of(new BankFileLayouts.Item("ISSUE", "5001", D, new BigDecimal("1234.50"), "Juan dela Cruz")))
                .split("\r\n");
        assertThat(lines[0]).isEqualTo("0000123456" + "00005001" + "0000123450" + "121126" + "20" + "Juan ");
        assertThat(lines[1]).isEqualTo("T0001");
    }

    @Test
    void aLayoutWithoutTheEssentialsIsRefused() {
        assertThatThrownBy(() -> BankFileLayouts.positivePay("{\"format\":\"FIXED\",\"fields\":[{\"field\":\"PAYEE\"}]}", json))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("check number").hasMessageContaining("width");
        assertThatThrownBy(() -> BankFileLayouts.positivePay("not json", json)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBankStatementIsTurnedIntoThePcsoUploadWithOpeningAndClosingBalances() {
        var l = BankFileLayouts.statement(BankFileLayouts.DEMO_STATEMENT, json);
        var out = BankFileLayouts.convertStatement(l, "HO-DSB-01", """
                Date,Ref,Narration,Check,Debit,Credit,Balance
                12/01/2026,R1,"Deposit, collections",,,"1,000.00","11,000.00"
                12/02/2026,R2,Check paid,0005001,250.00,,10750.00
                """).split("\r\n");
        assertThat(out[1]).isEqualTo("HO-DSB-01,2026-12-01,R1,\"Deposit, collections\",,,1000.00,11000.00,10000.00,");
        assertThat(out[2]).isEqualTo("HO-DSB-01,2026-12-02,R2,Check paid,0005001,250.00,,10750.00,,10750.00");
    }

    @Test
    void presentedChecksAreJudgedAgainstWhatWasIssued() {
        var p = new PositivePay.PresentedCheck("1", D, new BigDecimal("100.00"), "Ana", null);
        assertThat(PositivePay.finding(p, "RELEASED", new BigDecimal("100"), "ANA ", false, true)).isEqualTo("MATCHES");
        assertThat(PositivePay.finding(p, "RELEASED", new BigDecimal("10"), "Ana", false, true)).isEqualTo("AMOUNT_DIFFERS");
        assertThat(PositivePay.finding(p, "RELEASED", new BigDecimal("100"), "Ben", false, true)).isEqualTo("PAYEE_DIFFERS");
        assertThat(PositivePay.finding(p, "CANCELLED", new BigDecimal("100"), "Ana", false, true)).isEqualTo("VOIDED");
        assertThat(PositivePay.finding(p, "AVAILABLE", new BigDecimal("100"), "Ana", false, true)).isEqualTo("NOT_RELEASED");
        assertThat(PositivePay.finding(p, "RELEASED", new BigDecimal("100"), "Ana", true, true)).isEqualTo("ALREADY_PAID");
        assertThat(PositivePay.finding(p, "RELEASED", new BigDecimal("100"), "Ana", false, false)).isEqualTo("NOT_REPORTED");
    }

    /** TOR 15.13: no request body of the check APIs carries an override, force or skip of the funds check. */
    @Test
    void noCheckRequestCarriesAFundsOverride() {
        var found = new ArrayList<String>();
        for (var owner : List.of(CheckPreparationController.class, CheckController.class, CheckBatches.class, ManualChecks.class)) {
            for (var type : owner.getDeclaredClasses()) {
                if (type.isRecord()) {
                    for (RecordComponent c : type.getRecordComponents()) {
                        var n = c.getName().toLowerCase(Locale.ROOT);
                        if (n.contains("override") || n.contains("force") || n.contains("skip") || n.contains("bypass") || n.contains("ignorefunds")) {
                            found.add(type.getSimpleName() + "." + c.getName());
                        }
                    }
                }
            }
        }
        assertThat(found).isEmpty();
    }

    @Test
    void theBankReadsAPositivePayFileBackAndRefusesOneThatDoesNotAddUp() {
        var l = BankFileLayouts.positivePay(BankFileLayouts.DEMO_POSITIVE_PAY, json);
        var items = List.of(new BankFileLayouts.Item("ISSUE", "0005001", D, new BigDecimal("1234.50"), "Ana, Inc."),
                new BankFileLayouts.Item("VOID", "0004999", D, new BigDecimal("10.00"), "Ben"));
        var text = BankFileLayouts.render(l, "000123", items);
        assertThat(BankFileLayouts.parse(l, text)).containsExactlyElementsOf(items);
        assertThatThrownBy(() -> BankFileLayouts.parse(l, text.replace("TOTAL,2,", "TOTAL,3,"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("trailer counts 3");
        assertThatThrownBy(() -> BankFileLayouts.parse(l, text.replace(",1234.50,", ",1934.50,"))).hasMessageContaining("trailer total");
        assertThatThrownBy(() -> BankFileLayouts.parse(l, text.replace(",I\r\n", ",X\r\n"))).hasMessageContaining("issue/void code");
    }

    @Test
    void aStatementWrittenInTheBanksLayoutConvertsIntoTheUpload() {
        var l = BankFileLayouts.statement(BankFileLayouts.DEMO_STATEMENT, json);
        var text = BankFileLayouts.writeStatement(l, new BigDecimal("1000000"), List.of(
                new BankFileLayouts.StatementLine(D, "SIM000001", "Check encashed", "0005001", new BigDecimal("1234.50"), BigDecimal.ZERO)));
        var out = BankFileLayouts.convertStatement(l, "HO-DSB-01", text).split("\r\n");
        assertThat(out[1]).isEqualTo("HO-DSB-01,2026-12-11,SIM000001,Check encashed,0005001,1234.50,,998765.50,1000000.00,998765.50");
    }
}
