package ph.gov.pcso.fas.shared.text;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The comparison of two template versions (TOR 1.22): changed fields and a minimal line diff of the text. */
@Tag("TOR-1.22")
class VersionComparisonTest {

    @Test
    void linesAreMatchedAndChangesMarked() {
        var c = VersionComparison.of("Version 1", "Version 2", List.<String[]>of(new String[] {"Name", "JEV", "JEV"}, new String[] {"Effective from", "01/01/2026", "02/01/2026"}),
                "<h1>JEV</h1>\n<p>Fund {{fund}}</p>\n<p>Old line</p>\n<footer>x</footer>", "<h1>JEV</h1>\n<p>Fund {{fund}}</p>\n<p>New line</p>\n<p>Extra</p>\n<footer>x</footer>");
        assertThat(c.fields()).extracting(VersionComparison.FieldChange::changed).containsExactly(false, true);
        assertThat(c.removed()).isEqualTo(1);
        assertThat(c.added()).isEqualTo(2);
        assertThat(c.approximate()).isFalse();
        assertThat(c.lines()).extracting(VersionComparison.DiffLine::change).containsExactly("SAME", "SAME", "REMOVED", "ADDED", "ADDED", "SAME");
        var removed = c.lines().get(2);
        assertThat(removed.leftNo()).isEqualTo(3);
        assertThat(removed.rightNo()).isNull();
        assertThat(c.lines().get(5).leftNo()).isEqualTo(4);
        assertThat(c.lines().get(5).rightNo()).isEqualTo(5);
        assertThat(c.differs()).isTrue();
    }

    @Test
    void identicalVersionsDoNotDiffer() {
        var c = VersionComparison.of("a", "b", List.of(), "x\ny", "x\r\ny");
        assertThat(c.differs()).isFalse();
        assertThat(c.lines()).hasSize(2).allMatch(l -> l.change().equals("SAME"));
        assertThat(VersionComparison.of("a", "b", List.of(), null, "one").added()).isEqualTo(1);
    }

    @Test
    void aMiddleChangeKeepsCommonLinesInOrder() {
        var c = VersionComparison.of("a", "b", List.of(), "a\nb\nc\nd\ne", "a\nc\nb\nd\ne");
        assertThat(c.added() + c.removed()).isEqualTo(2);
        assertThat(c.lines().stream().filter(l -> !l.change().equals("ADDED")).map(VersionComparison.DiffLine::text)).containsExactly("a", "b", "c", "d", "e");
        assertThat(c.lines().stream().filter(l -> !l.change().equals("REMOVED")).map(VersionComparison.DiffLine::text)).containsExactly("a", "c", "b", "d", "e");
    }
}
