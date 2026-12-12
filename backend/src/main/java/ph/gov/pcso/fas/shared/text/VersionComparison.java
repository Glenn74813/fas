package ph.gov.pcso.fas.shared.text;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Two versions of a template or setting side by side (TOR 1.22 version control): the fields that describe each
 * version, marked where they differ, and a line-by-line comparison of the text (a template's HTML, a layout, a value).
 * Lines are matched by the longest common subsequence after the common start and end are set aside; a very large
 * change (more than four million line pairs left to match) is shown as the old lines removed and the new ones added,
 * and says so ({@code approximate}).
 *
 * @param left    what the left side is, e.g. "Version 2"
 * @param right   what the right side is
 * @param fields  the describing fields, in order
 * @param lines   the text, line by line: unchanged, removed (left only) or added (right only)
 * @param added   lines only on the right
 * @param removed lines only on the left
 */
public record VersionComparison(String left, String right, List<FieldChange> fields, List<DiffLine> lines, int added, int removed, boolean approximate) {

    /** A describing field of both versions; {@code changed} when they differ. */
    public record FieldChange(String field, String left, String right, boolean changed) {
    }

    /**
     * One line of the comparison.
     *
     * @param change  SAME, REMOVED (only on the left) or ADDED (only on the right)
     * @param leftNo  its line number on the left, if it is there
     * @param rightNo its line number on the right, if it is there
     */
    public record DiffLine(String change, Integer leftNo, Integer rightNo, String text) {
    }

    public static final String SAME = "SAME";
    public static final String ADDED = "ADDED";
    public static final String REMOVED = "REMOVED";

    private static final long MAX_PAIRS = 4_000_000L;

    /** Builds the comparison; {@code fields} are {name, left value, right value} triples. */
    public static VersionComparison of(String left, String right, List<String[]> fields, String leftText, String rightText) {
        var changes = new ArrayList<FieldChange>();
        for (var f : fields) {
            var l = f[1] == null ? "" : f[1];
            var r = f[2] == null ? "" : f[2];
            changes.add(new FieldChange(f[0], l, r, !Objects.equals(l, r)));
        }
        var a = split(leftText);
        var b = split(rightText);
        var out = new ArrayList<DiffLine>();
        int start = 0;
        while (start < a.length && start < b.length && a[start].equals(b[start])) {
            start++;
        }
        int endA = a.length, endB = b.length;
        while (endA > start && endB > start && a[endA - 1].equals(b[endB - 1])) {
            endA--;
            endB--;
        }
        for (int i = 0; i < start; i++) {
            out.add(new DiffLine(SAME, i + 1, i + 1, a[i]));
        }
        int n = endA - start, m = endB - start;
        var approximate = (long) n * m > MAX_PAIRS;
        if (approximate) {
            for (int i = start; i < endA; i++) {
                out.add(new DiffLine(REMOVED, i + 1, null, a[i]));
            }
            for (int j = start; j < endB; j++) {
                out.add(new DiffLine(ADDED, null, j + 1, b[j]));
            }
        } else {
            // lcs[i][j]: the longest common subsequence of a[start+i..endA) and b[start+j..endB)
            var lcs = new int[(n + 1) * (m + 1)];
            for (int i = n - 1; i >= 0; i--) {
                for (int j = m - 1; j >= 0; j--) {
                    lcs[i * (m + 1) + j] = a[start + i].equals(b[start + j]) ? lcs[(i + 1) * (m + 1) + j + 1] + 1
                            : Math.max(lcs[(i + 1) * (m + 1) + j], lcs[i * (m + 1) + j + 1]);
                }
            }
            int i = 0, j = 0;
            while (i < n || j < m) {
                if (i < n && j < m && a[start + i].equals(b[start + j])) {
                    out.add(new DiffLine(SAME, start + i + 1, start + j + 1, a[start + i]));
                    i++;
                    j++;
                } else if (i < n && (j == m || lcs[(i + 1) * (m + 1) + j] >= lcs[i * (m + 1) + j + 1])) {
                    out.add(new DiffLine(REMOVED, start + i + 1, null, a[start + i])); // removed lines before the added ones that replace them
                    i++;
                } else {
                    out.add(new DiffLine(ADDED, null, start + j + 1, b[start + j]));
                    j++;
                }
            }
        }
        for (int k = 0; endA + k < a.length; k++) {
            out.add(new DiffLine(SAME, endA + k + 1, endB + k + 1, a[endA + k]));
        }
        int added = (int) out.stream().filter(d -> d.change().equals(ADDED)).count();
        int removed = (int) out.stream().filter(d -> d.change().equals(REMOVED)).count();
        return new VersionComparison(left, right, List.copyOf(changes), List.copyOf(out), added, removed, approximate);
    }

    /** Whether anything differs, in the fields or the text. */
    public boolean differs() {
        return added > 0 || removed > 0 || fields.stream().anyMatch(FieldChange::changed);
    }

    private static String[] split(String text) {
        if (text == null || text.isEmpty()) {
            return new String[0];
        }
        return text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    }
}
