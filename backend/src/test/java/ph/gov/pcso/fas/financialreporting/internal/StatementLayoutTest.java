package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Kind;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Line;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Posted;
import ph.gov.pcso.fas.shared.error.DomainException;

/** Statement layouts as data (TOR 6.1-6.4). The layout below is synthetic, not a COA-prescribed format. */
class StatementLayoutTest {

    static final List<Line> LAYOUT = List.of(
            new Line(10, "Revenue", Kind.ACCOUNTS, List.of("4"), null, true),
            new Line(20, "Expenses", Kind.ACCOUNTS, List.of("5"), null, false),
            new Line(30, "Expenses (negated for the total)", Kind.ACCOUNTS, List.of("5"), null, true),
            new Line(40, "Surplus", Kind.TOTAL, null, List.of(10, 30), false));

    @Test
    void mapsAccountsWithEverythingBelowThemAndTotals() {
        var posted = List.of(new Posted("4-01", List.of("4-01", "4"), new BigDecimal("-1000")),
                new Posted("4-02", List.of("4-02", "4"), new BigDecimal("-250")),
                new Posted("5-01", List.of("5-01", "5"), new BigDecimal("400")),
                new Posted("1-01", List.of("1-01", "1"), new BigDecimal("850")));
        var c = StatementLayout.compute(LAYOUT, posted);
        assertThat(c.lines()).extracting(StatementLayout.Result::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("1250"), new BigDecimal("400"), new BigDecimal("-400"), new BigDecimal("850"));
        assertThat(c.unmappedAccounts()).containsExactly("1-01");
    }

    @Test
    void totalsMayOnlyAddEarlierLines() {
        var bad = List.of(new Line(10, "Total first", Kind.TOTAL, null, List.of(20), false),
                new Line(20, "Revenue", Kind.ACCOUNTS, List.of("4"), null, true));
        assertThat(StatementLayout.validate(bad)).extracting(DomainException.Violation::code).contains("FORWARD_REFERENCE");
        assertThat(StatementLayout.validate(LAYOUT)).isEmpty();
    }

    @Test
    void aTotalSubtractsALineGivenAsItsNegativeNumber() {
        var lines = List.of(new Line(10, "Income", Kind.ACCOUNTS, List.of("4"), null, true),
                new Line(20, "Expenses", Kind.ACCOUNTS, List.of("5"), null, false),
                new Line(30, "Net income", Kind.TOTAL, null, List.of(10, -20), false));
        var posted = List.of(new Posted("4-01", List.of("4-01", "4"), new BigDecimal("-1000")), new Posted("5-01", List.of("5-01", "5"), new BigDecimal("300")));
        assertThat(StatementLayout.validate(lines)).isEmpty();
        assertThat(StatementLayout.compute(lines, posted).lines().get(2).amount()).isEqualByComparingTo("700");
        var zero = List.of(new Line(0, "Zero", Kind.ACCOUNTS, List.of("4"), null, false));
        assertThat(StatementLayout.validate(zero)).extracting(DomainException.Violation::code).contains("LINE_NUMBER");
    }

    @Test
    void lineNumbersAscendAndLinesSayWhatTheyAdd() {
        var bad = List.of(new Line(20, "B", Kind.ACCOUNTS, List.of(), null, false), new Line(10, "A", Kind.HEADER, null, null, false));
        assertThat(StatementLayout.validate(bad)).extracting(DomainException.Violation::code).contains("ORDER", "NO_ACCOUNTS");
    }
}
