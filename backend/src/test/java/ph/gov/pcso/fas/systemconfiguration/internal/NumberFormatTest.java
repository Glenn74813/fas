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
