package ph.gov.pcso.fas.checkmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** TOR 15.7: when a check becomes stale, by months (banking practice: six) or days, and the setting's checks. */
class StalePeriodTest {

    @Test
    void aCheckIsStaleTheDayAfterSixMonthsFromItsDate() {
        var six = new StalePeriod.Rule(6, null);
        assertThat(six.staleOn(LocalDate.of(2026, 1, 15))).isEqualTo(LocalDate.of(2026, 7, 16));
        assertThat(six.staleOn(LocalDate.of(2026, 8, 31))).isEqualTo(LocalDate.of(2027, 3, 1)); // Feb 28 is six months on
        assertThat(six.label()).isEqualTo("6 months");
    }

    @Test
    void inDaysWhileNoMonthCountIsApproved() {
        var days = new StalePeriod.Rule(null, 180);
        assertThat(days.staleOn(LocalDate.of(2026, 1, 1))).isEqualTo(LocalDate.of(2026, 6, 30));
        assertThat(days.label()).isEqualTo("180 days");
    }

    @Test
    void theMonthCountIsAWholeNumberFromOneToTwentyFour() {
        var v = new StalePeriodValidator();
        assertThat(v.supports(StalePeriod.MONTHS_KEY)).isTrue();
        assertThat(v.validate(StalePeriod.MONTHS_KEY, "6")).isEmpty();
        assertThat(v.validate(StalePeriod.MONTHS_KEY, "0")).isNotEmpty();
        assertThat(v.validate(StalePeriod.MONTHS_KEY, "six")).isNotEmpty();
    }

    @Test
    void aSpoiledCheckIsTheVoidEvent() {
        assertThat(CheckJournalVouchers.eventOfCancelKind("SPOILED")).isEqualTo("VOID");
        assertThat(CheckJournalVouchers.eventOfCancelKind(null)).isEqualTo("CANCELLED");
        assertThat(CheckJournalVouchers.reversal("STALE")).isFalse();
        assertThat(CheckJournalVouchers.reversal("VOID")).isTrue();
    }
}
