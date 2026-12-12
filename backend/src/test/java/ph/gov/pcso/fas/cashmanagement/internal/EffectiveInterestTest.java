package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

/** The effective interest rate of PFRS 9 Appendix A: it takes the cost to the face value by maturity. */
class EffectiveInterestTest {

    private static BigDecimal runTo(BigDecimal cost, BigDecimal face, BigDecimal nominal, LocalDate placed, LocalDate matures) {
        var eir = Investments.effectiveRate(cost, face, nominal, placed, matures);
        var carrying = cost;
        for (var p : Investments.periods(placed, matures)) {
            carrying = carrying.add(Investments.interest(carrying, eir, p[0], p[1])).subtract(Investments.interest(face, nominal, p[0], p[1]));
        }
        return carrying;
    }

    @Test
    void atFaceValueTheEffectiveRateIsTheNominalRate() {
        assertThat(Investments.effectiveRate(new BigDecimal("500000"), new BigDecimal("500000"), new BigDecimal("5.25"), LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 7, 1))).isEqualByComparingTo("5.25");
    }

    @Test
    void aDiscountIsAmortisedUpToTheFaceValue() {
        var placed = LocalDate.of(2026, 9, 1);
        var end = runTo(new BigDecimal("975000.00"), new BigDecimal("1000000.00"), BigDecimal.ZERO, placed, placed.plusDays(364));
        assertThat(end).isCloseTo(new BigDecimal("1000000.00"), Offset.offset(new BigDecimal("0.50")));
        assertThat(Investments.effectiveRate(new BigDecimal("975000.00"), new BigDecimal("1000000.00"), BigDecimal.ZERO, placed, placed.plusDays(364)))
                .isBetween(new BigDecimal("2.5"), new BigDecimal("2.6"));
    }

    @Test
    void aPremiumIsAmortisedDownToTheFaceValueWithTheCouponBelowTheNominalRate() {
        var placed = LocalDate.of(2026, 8, 1);
        var eir = Investments.effectiveRate(new BigDecimal("2050000.00"), new BigDecimal("2000000.00"), new BigDecimal("6.5"), placed, placed.plusYears(3));
        assertThat(eir).isLessThan(new BigDecimal("6.5"));
        var end = runTo(new BigDecimal("2050000.00"), new BigDecimal("2000000.00"), new BigDecimal("6.5"), placed, placed.plusYears(3));
        assertThat(end).isCloseTo(new BigDecimal("2000000.00"), Offset.offset(new BigDecimal("1.00")));
    }
}
