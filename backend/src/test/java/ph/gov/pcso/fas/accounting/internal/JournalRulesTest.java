package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.DomainException;

/** Double-entry rules (MP §5.1, TOR 4.2-4.4). Accounts and funds are synthetic. */
@Tag("MP-5.1-01")
@Tag("MP-5.1-02")
@Tag("TOR-4.4")
class JournalRulesTest {

    static final JournalRules.AccountState CASH = new JournalRules.AccountState("1-01", true, true, false);
    static final JournalRules.AccountState INCOME = new JournalRules.AccountState("4-01", true, true, false);
    static final JournalRules.AccountState PAYABLE = new JournalRules.AccountState("2-01", true, true, true);
    static final JournalRules.AccountState SUMMARY = new JournalRules.AccountState("1", true, false, false);
    static final JournalRules.AccountState INACTIVE = new JournalRules.AccountState("1-99", false, true, false);

    static JournalRules.Line line(int no, JournalRules.AccountState a, String fund, String debit, String credit) {
        return new JournalRules.Line(no, a == null ? "X" : a.code(), a, fund, true, true,
                debit == null ? null : new BigDecimal(debit), credit == null ? null : new BigDecimal(credit), null);
    }

    static List<String> codes(List<DomainException.Violation> v) {
        return v.stream().map(DomainException.Violation::code).toList();
    }

    @Test
    void balancedJournalPasses() {
        assertThat(JournalRules.check(List.of(line(1, CASH, "OPERATING", "100.50", null),
                line(2, INCOME, "OPERATING", null, "100.50")))).isEmpty();
    }

    @Test
    void unbalancedJournalIsRejectedWithTheTotals() {
        var v = JournalRules.check(List.of(line(1, CASH, "OPERATING", "100.00", null), line(2, INCOME, "OPERATING", null, "99.99")));
        assertThat(codes(v)).contains("UNBALANCED", "FUND_UNBALANCED");
        assertThat(v.stream().filter(x -> x.code().equals("UNBALANCED")).findFirst().orElseThrow().message())
                .contains("100.00").contains("99.99");
    }

    @Test
    void eachFundMustBalanceOnItsOwn() {
        var v = JournalRules.check(List.of(line(1, CASH, "OPERATING", "50", null), line(2, INCOME, "CHARITY", null, "50")));
        assertThat(codes(v)).containsOnly("FUND_UNBALANCED");
    }

    @Test
    void oneLineIsNotAJournal() {
        assertThat(codes(JournalRules.check(List.of(line(1, CASH, "OPERATING", "1", null))))).containsExactly("MIN_LINES");
    }

    @Test
    void eachLineHasExactlyOnePositiveSide() {
        var v = JournalRules.check(List.of(line(1, CASH, "OPERATING", "10", "10"), line(2, INCOME, "OPERATING", null, null),
                line(3, INCOME, "OPERATING", "-5", null)));
        assertThat(codes(v)).contains("ONE_SIDE", "NEGATIVE");
    }

    @Test
    void amountsAreLimitedToCentavos() {
        var v = JournalRules.check(List.of(line(1, CASH, "OPERATING", "1.005", null), line(2, INCOME, "OPERATING", null, "1.005")));
        assertThat(codes(v)).contains("PRECISION");
        assertThat(JournalRules.check(List.of(line(1, CASH, "OPERATING", "1.5000", null),
                line(2, INCOME, "OPERATING", null, "1.50")))).isEmpty();
    }

    @Test
    void accountStatusIsChecked() {
        var v = JournalRules.check(List.of(line(1, SUMMARY, "OPERATING", "1", null), line(2, INACTIVE, "OPERATING", null, "1"),
                line(3, null, "OPERATING", "1", null), line(4, PAYABLE, "OPERATING", null, "1")));
        assertThat(codes(v)).contains("NOT_POSTABLE", "INACTIVE_ACCOUNT", "UNKNOWN_ACCOUNT", "SUBLEDGER_REQUIRED");
    }

    @Test
    void fundAndOrgUnitMustBeValid() {
        var bad = new JournalRules.Line(1, "1-01", CASH, "NOPE", false, false, new BigDecimal("1"), null, null);
        var v = JournalRules.check(List.of(bad, line(2, INCOME, "NOPE", null, "1")));
        assertThat(codes(v)).contains("UNKNOWN_FUND", "UNKNOWN_ORG_UNIT");
    }

    @Test
    void everyFailureNamesItsLine() {
        var v = JournalRules.check(List.of(line(7, SUMMARY, "OPERATING", "1", null), line(8, INCOME, "OPERATING", null, "1")));
        assertThat(v).anySatisfy(x -> assertThat(x.message()).startsWith("Line 7"));
    }
}
