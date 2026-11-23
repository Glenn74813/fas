package ph.gov.pcso.fas.shared.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("MP-4.4-05")
class EffectivePeriodTest {

    private static final LocalDate JAN1 = LocalDate.of(2027, 1, 1);
    private static final LocalDate JUN30 = LocalDate.of(2027, 6, 30);
    private static final LocalDate JUL1 = LocalDate.of(2027, 7, 1);

    @Test
    void boundsAreInclusiveAndOpenEndedMeansForever() {
        var p = new EffectivePeriod(JAN1, JUN30);
        assertThat(p.contains(JAN1)).isTrue();
        assertThat(p.contains(JUN30)).isTrue();
        assertThat(p.contains(JUL1)).isFalse();
        assertThat(p.contains(JAN1.minusDays(1))).isFalse();
        assertThat(EffectivePeriod.openFrom(JAN1).contains(LocalDate.of(2099, 12, 31))).isTrue();
    }

    @Test
    void rejectsInvertedPeriods() {
        assertThatThrownBy(() -> new EffectivePeriod(JUL1, JUN30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EffectivePeriod(null, JUN30)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void overlapDetection() {
        var h1 = new EffectivePeriod(JAN1, JUN30);
        assertThat(h1.overlaps(EffectivePeriod.openFrom(JUL1))).isFalse();
        assertThat(h1.overlaps(EffectivePeriod.openFrom(JUN30))).isTrue();
        assertThat(EffectivePeriod.openFrom(JAN1).overlaps(new EffectivePeriod(JUL1, JUL1))).isTrue();
    }

    @Test
    void resolvePicksTheVersionInForceAndRefusesOverlaps() {
        record V(String name, EffectivePeriod p) {
        }
        var versions = List.of(new V("v1", new EffectivePeriod(JAN1, JUN30)), new V("v2", EffectivePeriod.openFrom(JUL1)));
        assertThat(EffectivePeriod.resolve(versions, V::p, JUN30)).map(V::name).contains("v1");
        assertThat(EffectivePeriod.resolve(versions, V::p, JUL1)).map(V::name).contains("v2");
        assertThat(EffectivePeriod.resolve(versions, V::p, JAN1.minusDays(1))).isEmpty();

        var corrupt = List.of(new V("a", EffectivePeriod.openFrom(JAN1)), new V("b", EffectivePeriod.openFrom(JUL1)));
        assertThatThrownBy(() -> EffectivePeriod.resolve(corrupt, V::p, JUL1)).isInstanceOf(IllegalStateException.class);
    }
}
