package ph.gov.pcso.fas.systemconfiguration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Number patterns are PCSO configuration (CL-019); these tests use illustrative patterns, not PCSO formats.
 */
@Tag("MP-13.2-04")
@Tag("MP-4.4-02")
class NumberFormatTest {

    private static final LocalDate D = LocalDate.of(2027, 3, 15);

    @Test
    void rendersTokens() {
        assertThat(NumberFormat.render("DV-{FUND}-{YYYY}-{MM}-{SEQ:6}", 42, Map.of("FUND", "CHARITY"), D))
                .isEqualTo("DV-CHARITY-2027-03-000042");
        assertThat(NumberFormat.render("{YY}{SEQ:4}", 7, Map.of(), D)).isEqualTo("270007");
    }

    @Test
    void aMonthlySeriesShowsItsYearAndMonth() {
        assertThat(NumberFormat.validate("JEV-{FUNDPREFIX}-{BOOK}-{YYYY}-{MM}-{SEQ:4}", Set.of("FUNDPREFIX", "BOOK"), true, true)).isEmpty();
        assertThat(NumberFormat.validate("JEV-{BOOK}-{YYYY}-{SEQ:4}", Set.of("BOOK"), true, true)).anyMatch(p -> p.contains("{MM}"));
        assertThat(NumberFormat.validate("JEV-{BOOK}-{MM}-{SEQ:4}", Set.of("BOOK"), true, true)).anyMatch(p -> p.contains("monthly"));
        assertThat(NumberFormat.render("JEV-{FUNDPREFIX}-{BOOK}-{YYYY}-{MM}-{SEQ:4}", 1, Map.of("FUNDPREFIX", "CF", "BOOK", "GJ"), D))
                .isEqualTo("JEV-CF-GJ-2027-03-0001");
        // a dimension with "_" (e.g. ORG_UNIT) is a token like any other
        assertThat(NumberFormat.validate("AR-{ORG_UNIT}-{CASHIER}-{YYYY}-{SEQ:5}", Set.of("ORG_UNIT", "CASHIER"), true)).isEmpty();
        assertThat(NumberFormat.render("AR-{ORG_UNIT}-{CASHIER}-{YYYY}-{SEQ:5}", 3, Map.of("ORG_UNIT", "HO", "CASHIER", "C01"), D)).isEqualTo("AR-HO-C01-2027-00003");
    }

    @Test
    void sequenceOverflowIsAnErrorNotATruncation() {
        assertThatThrownBy(() -> NumberFormat.render("X{SEQ:2}", 100, Map.of(), D)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void validPatternHasNoProblems() {
        assertThat(NumberFormat.validate("DV-{FUND}-{YYYY}-{SEQ:6}", Set.of("FUND"), true)).isEmpty();
    }

    @Test
    void patternMustContainExactlyOneSequence() {
        assertThat(NumberFormat.validate("DV-{YYYY}", Set.of(), false)).anyMatch(p -> p.contains("exactly once"));
        assertThat(NumberFormat.validate("{SEQ:3}-{SEQ:3}", Set.of(), false)).anyMatch(p -> p.contains("exactly once"));
    }

    @Test
    void everyScopeDimensionMustAppearSoNumbersStayUnique() {
        assertThat(NumberFormat.validate("DV-{SEQ:6}", Set.of("FUND"), false)).anyMatch(p -> p.contains("{FUND}"));
    }

    @Test
    void yearlyResetNeedsAYearToken() {
        assertThat(NumberFormat.validate("DV-{SEQ:6}", Set.of(), true)).anyMatch(p -> p.contains("yearly"));
        assertThat(NumberFormat.validate("DV-{YY}-{SEQ:6}", Set.of(), true)).isEmpty();
    }

    @Test
    void rejectsUnknownTokensAndUnsafeLiterals() {
        assertThat(NumberFormat.validate("{BRANCH}-{SEQ:6}", Set.of("FUND"), false)).anyMatch(p -> p.contains("Unknown token"));
        assertThat(NumberFormat.validate("dv<script>{SEQ:6}", Set.of(), false)).anyMatch(p -> p.contains("Literal text"));
        assertThat(NumberFormat.validate("X{SEQ:0}", Set.of(), false)).anyMatch(p -> p.contains("width"));
    }
}
