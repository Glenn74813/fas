package ph.gov.pcso.fas.fixedassets.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** PFRS 16 measurement: the liability is the present value of the rentals, and the schedule runs it down to nil. */
class LeaseAccountingTest {

    @Test
    void theLiabilityIsThePresentValueOfTheRentalsAndRunsDownToNil() {
        var pv = LeaseAccounting.presentValue(new BigDecimal("10000.00"), 12, new BigDecimal("6"));
        assertThat(pv).isEqualByComparingTo("116189.32");
        assertThat(LeaseAccounting.presentValue(new BigDecimal("10000.00"), 12, BigDecimal.ZERO)).isEqualByComparingTo("120000.00");
        var rou = pv.add(new BigDecimal("5000.00"));
        var s = LeaseAccounting.schedule(LocalDate.of(2026, 1, 1), 12, new BigDecimal("10000.00"), new BigDecimal("6"), pv, rou, Set.of(LocalDate.of(2026, 1, 31)));
        assertThat(s).hasSize(12);
        assertThat(s.get(0).interest()).isEqualByComparingTo("580.95");
        assertThat(s.get(0).posted()).isTrue();
        assertThat(s.get(11).closing()).isEqualByComparingTo("0");
        assertThat(s.get(11).monthEnd()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(s.stream().map(LeaseAccounting.Month::depreciation).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(rou);
        // the interest is what the rentals pay above the liability
        var interest = s.stream().map(LeaseAccounting.Month::interest).reduce(BigDecimal.ZERO, BigDecimal::add);
        var paid = s.stream().map(LeaseAccounting.Month::payment).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(paid.subtract(pv)).isEqualByComparingTo(interest);
    }
}
