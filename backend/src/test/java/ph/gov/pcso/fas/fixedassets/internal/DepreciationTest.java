package ph.gov.pcso.fas.fixedassets.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Straight-line depreciation and the property settings, with synthetic costs, lives and residual values. */
@Tag("MP-10.3-02")
class DepreciationTest {

    static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void startsInTheMonthThePolicySays() {
        assertThat(Depreciation.firstMonth(LocalDate.of(2026, 3, 20), Depreciation.Start.SAME_MONTH)).isEqualTo(YearMonth.of(2026, 3));
        assertThat(Depreciation.firstMonth(LocalDate.of(2026, 12, 2), Depreciation.Start.NEXT_MONTH)).isEqualTo(YearMonth.of(2027, 1));
        // GAM Vol. I ch. 10: acquired on or before the 15th, the same month; after it, the next
        assertThat(Depreciation.firstMonth(LocalDate.of(2026, 3, 15), Depreciation.Start.MID_MONTH)).isEqualTo(YearMonth.of(2026, 3));
        assertThat(Depreciation.firstMonth(LocalDate.of(2026, 3, 16), Depreciation.Start.MID_MONTH)).isEqualTo(YearMonth.of(2026, 4));
    }

    @Test
    void chargesEvenMonthsAndCatchesUp() {
        var first = YearMonth.of(2026, 1);
        // 60,000 less 5% residual over 60 months: 950.00 a month
        assertThat(Depreciation.monthly(d("60000.00"), d("3000.00"), 60)).isEqualByComparingTo("950.00");
        var one = Depreciation.through(d("60000.00"), d("3000.00"), 60, first, null, BigDecimal.ZERO, BigDecimal.ZERO, first);
        assertThat(one.months()).isEqualTo(1);
        assertThat(one.amount()).isEqualByComparingTo("950.00");
        // three months not yet run are charged together
        var three = Depreciation.through(d("60000.00"), d("3000.00"), 60, first, first, d("950.00"), BigDecimal.ZERO, YearMonth.of(2026, 4));
        assertThat(three.months()).isEqualTo(3);
        assertThat(three.amount()).isEqualByComparingTo("2850.00");
        // nothing before the first month, nothing twice
        assertThat(Depreciation.through(d("60000.00"), d("3000.00"), 60, first, null, BigDecimal.ZERO, BigDecimal.ZERO, YearMonth.of(2025, 12)).months()).isZero();
        assertThat(Depreciation.through(d("60000.00"), d("3000.00"), 60, first, YearMonth.of(2026, 4), d("3800.00"), BigDecimal.ZERO, YearMonth.of(2026, 4)).months()).isZero();
    }

    @Test
    void theLastMonthEndsExactlyAtTheResidualValue() {
        var first = YearMonth.of(2026, 1);
        var m1 = Depreciation.through(d("1000.00"), BigDecimal.ZERO, 3, first, null, BigDecimal.ZERO, BigDecimal.ZERO, first);
        var m2 = Depreciation.through(d("1000.00"), BigDecimal.ZERO, 3, first, first, m1.amount(), BigDecimal.ZERO, first.plusMonths(1));
        var m3 = Depreciation.through(d("1000.00"), BigDecimal.ZERO, 3, first, first.plusMonths(1), m1.amount().add(m2.amount()), BigDecimal.ZERO, first.plusMonths(2));
        assertThat(m1.amount()).isEqualByComparingTo("333.33");
        assertThat(m2.amount()).isEqualByComparingTo("333.33");
        assertThat(m3.amount()).isEqualByComparingTo("333.34");
        // fully depreciated: nothing more, even when months remain to run
        assertThat(Depreciation.through(d("1000.00"), BigDecimal.ZERO, 3, first, first.plusMonths(2), d("1000.00"), BigDecimal.ZERO, first.plusMonths(10)).months()).isZero();
        // a catch-up past the end of life stops at the life
        var all = Depreciation.through(d("1000.00"), BigDecimal.ZERO, 3, first, null, BigDecimal.ZERO, BigDecimal.ZERO, first.plusMonths(10));
        assertThat(all.months()).isEqualTo(3);
        assertThat(all.amount()).isEqualByComparingTo("1000.00");
        assertThatThrownBy(() -> Depreciation.through(d("1000.00"), BigDecimal.ZERO, 0, first, null, BigDecimal.ZERO, BigDecimal.ZERO, first))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void residualValueIsAPercentageOfCost() {
        assertThat(Depreciation.residual(d("33333.33"), d("5"))).isEqualByComparingTo("1666.67");
        assertThat(Depreciation.residual(d("100.00"), null)).isEqualByComparingTo("0");
    }

    @Test
    void afterAnImpairmentTheReducedCarryingAmountIsSpreadOverTheRemainingLife() {
        var first = YearMonth.of(2026, 1);
        var twelfth = first.plusMonths(11);
        // 60,000 less 3,000 residual over 60 months = 950 a month; after 12 months 11,400 depreciated, carrying 48,600.
        // Recoverable 30,000 => impairment 18,600; 27,000 is left to depreciate over the remaining 48 months = 562.50.
        var next = Depreciation.through(d("60000.00"), d("3000.00"), 60, first, twelfth, d("11400.00"), d("18600.00"), twelfth.plusMonths(1));
        assertThat(next.months()).isEqualTo(1);
        assertThat(next.amount()).isEqualByComparingTo("562.50");
        assertThat(Depreciation.monthlyNow(d("60000.00"), d("3000.00"), 60, d("11400.00"), d("18600.00"), 48)).isEqualByComparingTo("562.50");
        assertThat(Depreciation.monthlyNow(d("60000.00"), d("3000.00"), 60, d("11400.00"), BigDecimal.ZERO, 48)).isEqualByComparingTo("950.00");
        var rest = Depreciation.through(d("60000.00"), d("3000.00"), 60, first, twelfth, d("11400.00"), d("18600.00"), first.plusMonths(100));
        assertThat(rest.months()).isEqualTo(48);
        assertThat(rest.amount()).isEqualByComparingTo("27000.00"); // ends exactly at the residual value
        // fully impaired down to the residual value: nothing more to depreciate
        assertThat(Depreciation.through(d("60000.00"), d("3000.00"), 60, first, twelfth, d("11400.00"), d("45600.00"), twelfth.plusMonths(1)).months()).isZero();
    }

    @Test
    void settingsAreChecked() {
        var json = new ObjectMapper();
        var v = new FaConfigValidator(json);
        assertThat(v.validate(Fa.POLICY_KEY, "{\"start\":\"NEXT_MONTH\"}")).isEmpty();
        assertThat(v.validate(Fa.POLICY_KEY, "{\"start\":\"MID_MONTH\"}")).isEmpty();
        assertThat(v.validate(Fa.POLICY_KEY, "{\"start\":\"END_OF_YEAR\"}")).hasSize(1);
        assertThat(v.validate(Fa.MODES_KEY, "[{\"code\":\"PUBLIC_AUCTION\",\"name\":\"Public auction\",\"proceeds\":true}]")).isEmpty();
        assertThat(v.validate(Fa.MODES_KEY, "[{\"code\":\"x\",\"name\":\"bad\"}]")).hasSize(1);
        assertThat(v.validate(Fa.MODES_KEY, "[]")).hasSize(1);
        assertThat(v.validate(Fa.THRESHOLD_KEY, "50000.00")).isEmpty();
        assertThat(v.validate(Fa.THRESHOLD_KEY, "-1")).hasSize(1);
        assertThat(v.validate(Fa.THRESHOLD_KEY, "abc")).hasSize(1);
    }
}
