package ph.gov.pcso.fas.organization.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("TOR-1.3")
class OrgHierarchyTest {

    // HO(1) -> Visayas Dept(2) -> Cebu(3); HO -> Mindanao Dept(4)
    private final OrgHierarchy tree = new OrgHierarchy(map(1L, null, 2L, 1L, 3L, 2L, 4L, 1L));

    @Test
    void descendantsAndSelf() {
        assertThat(tree.isSelfOrDescendant(3, 1)).isTrue();
        assertThat(tree.isSelfOrDescendant(3, 2)).isTrue();
        assertThat(tree.isSelfOrDescendant(3, 3)).isTrue();
        assertThat(tree.isSelfOrDescendant(3, 4)).isFalse();
        assertThat(tree.isSelfOrDescendant(1, 3)).isFalse();
    }

    @Test
    void movingAUnitUnderItsOwnDescendantIsACycle() {
        assertThat(tree.wouldCycle(2, 3L)).isTrue();
        assertThat(tree.wouldCycle(2, 2L)).isTrue();
        assertThat(tree.wouldCycle(3, 4L)).isFalse();
        assertThat(tree.wouldCycle(3, null)).isFalse();
    }

    @Test
    void aGrantReachesItsUnitAndEverythingBelowIt() {
        assertThat(tree.selfAndDescendants(2)).containsExactlyInAnyOrder(2L, 3L);
        assertThat(tree.selfAndDescendants(1)).containsExactlyInAnyOrder(1L, 2L, 3L, 4L);
        assertThat(tree.selfAndDescendants(3)).containsExactly(3L);
        assertThat(tree.selfAndDescendants(99)).containsExactly(99L);
        assertThat(new OrgHierarchy(map(5L, 6L, 6L, 5L)).selfAndDescendants(5)).containsExactlyInAnyOrder(5L, 6L);
    }

    @Test
    void corruptCyclicDataFailsLoudly() {
        var cyclic = new OrgHierarchy(map(5L, 6L, 6L, 5L));
        assertThatThrownBy(() -> cyclic.isSelfOrDescendant(5, 99)).isInstanceOf(IllegalStateException.class);
    }

    private static Map<Long, Long> map(Long... kv) {
        var m = new HashMap<Long, Long>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }
}
