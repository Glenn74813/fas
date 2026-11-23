package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;

/**
 * Straight-line depreciation of PPE (MP-10.3-02), pure: (cost − residual value) spread evenly over the useful life in
 * months, rounded to centavos per month; the last month takes exactly what is left, so an asset ends at its residual
 * value. When an asset's first month is depends on PCSO's approved {@code fa.depreciation-policy}; nothing is assumed.
 *
 * <p>After an impairment (TOR 22.4.18) or a capitalized improvement (MP-10.3-04) the carrying amount less the residual
 * value is spread evenly over the remaining useful life instead.
 */
final class Depreciation {

    /** MID_MONTH: the month of acquisition when acquired on or before the 15th, else the next month (GAM Vol. I ch. 10). */
    enum Start { SAME_MONTH, NEXT_MONTH, MID_MONTH }

    /** @param months number of months charged; 0 when nothing is due */
    record Charge(int months, BigDecimal amount) {
        static final Charge NONE = new Charge(0, BigDecimal.ZERO);
    }

    private Depreciation() {
    }

    static YearMonth firstMonth(LocalDate acquired, Start start) {
        var m = YearMonth.from(acquired);
        return switch (start) {
            case NEXT_MONTH -> m.plusMonths(1);
            case MID_MONTH -> acquired.getDayOfMonth() <= 15 ? m : m.plusMonths(1);
            case SAME_MONTH -> m;
        };
    }

    static BigDecimal monthly(BigDecimal cost, BigDecimal residual, int lifeMonths) {
        return cost.subtract(residual).divide(BigDecimal.valueOf(lifeMonths), 2, RoundingMode.HALF_UP);
    }

    /**
     * What is due for the months after {@code lastDone} (null = none yet) up to and including {@code upTo}.
     *
     * @param accumulated depreciation recorded so far
     * @param impairment  impairment losses recorded so far
     */
    static Charge through(BigDecimal cost, BigDecimal residual, int lifeMonths, YearMonth first, YearMonth lastDone, BigDecimal accumulated,
            BigDecimal impairment, YearMonth upTo) {
        return through(cost, residual, lifeMonths, first, lastDone, accumulated, impairment, impairment.signum() > 0, upTo);
    }

    /** @param remeasured spread what is left over the remaining life (after an impairment or a capitalized improvement) */
    static Charge through(BigDecimal cost, BigDecimal residual, int lifeMonths, YearMonth first, YearMonth lastDone, BigDecimal accumulated,
            BigDecimal impairment, boolean remeasured, YearMonth upTo) {
        if (lifeMonths <= 0) {
            throw new IllegalArgumentException("Useful life must be positive");
        }
        var depreciable = cost.subtract(residual);
        var left = depreciable.subtract(accumulated).subtract(impairment);
        if (left.signum() <= 0) {
            return Charge.NONE;
        }
        var from = lastDone == null || lastDone.isBefore(first) ? first : lastDone.plusMonths(1);
        if (from.isAfter(upTo)) {
            return Charge.NONE;
        }
        var already = lastDone == null || lastDone.isBefore(first) ? 0 : (int) ChronoUnit.MONTHS.between(first, lastDone) + 1;
        var remainingLife = lifeMonths - already;
        if (remainingLife <= 0) {
            return new Charge(1, left); // past its life with something left (e.g. rounding): settle it
        }
        var months = (int) Math.min(ChronoUnit.MONTHS.between(from, upTo) + 1, remainingLife);
        var perMonth = remeasured ? left.divide(BigDecimal.valueOf(remainingLife), 2, RoundingMode.HALF_UP) : monthly(cost, residual, lifeMonths);
        var amount = months == remainingLife ? left : perMonth.multiply(BigDecimal.valueOf(months)).min(left);
        return new Charge(months, amount);
    }

    /** The monthly charge now: the original one, or after an impairment what is left over the remaining months. */
    static BigDecimal monthlyNow(BigDecimal cost, BigDecimal residual, int lifeMonths, BigDecimal accumulated, BigDecimal impairment, int remainingMonths) {
        return monthlyNow(cost, residual, lifeMonths, accumulated, impairment, impairment.signum() > 0, remainingMonths);
    }

    static BigDecimal monthlyNow(BigDecimal cost, BigDecimal residual, int lifeMonths, BigDecimal accumulated, BigDecimal impairment, boolean remeasured,
            int remainingMonths) {
        if (!remeasured) {
            return monthly(cost, residual, lifeMonths);
        }
        if (remainingMonths <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return cost.subtract(residual).subtract(accumulated).subtract(impairment).divide(BigDecimal.valueOf(remainingMonths), 2, RoundingMode.HALF_UP);
    }

    /** Residual value from the class's residual percentage of cost, in centavos. */
    static BigDecimal residual(BigDecimal cost, BigDecimal percent) {
        return percent == null ? BigDecimal.ZERO : cost.multiply(percent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }
}
