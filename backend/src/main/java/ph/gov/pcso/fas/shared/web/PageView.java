package ph.gov.pcso.fas.shared.web;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * One page of a long list (MP 17-03, 21-02): the rows, the total that match, and the paging and sort used.
 *
 * @param page zero-based
 */
public record PageView<T>(List<T> items, long total, int page, int size, String sort, String direction) {

    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 200;

    /** A requested page: checked page and size, and a sort chosen from what the list allows. */
    public record Request(int page, int size, String sort, String column, boolean descending) {

        public long offset() {
            return (long) page * size;
        }

        public <T> PageView<T> of(List<T> items, long total) {
            return new PageView<>(items, total, page, size, sort, descending ? "desc" : "asc");
        }
    }

    /**
     * @param sortable the sort keys a caller may name, each to its column (or property)
     * @param defaultSort the key used when none is given, sorted descending
     */
    public static Request request(Integer page, Integer size, String sort, String direction, Map<String, String> sortable, String defaultSort) {
        var p = page == null ? 0 : page;
        var s = size == null ? DEFAULT_SIZE : size;
        if (p < 0 || p > 100_000) {
            throw new Errors.RuleViolation("INVALID_PAGE", "The page number is out of range");
        }
        if (s < 1 || s > MAX_SIZE) {
            throw new Errors.RuleViolation("INVALID_PAGE_SIZE", "A page holds 1 to " + MAX_SIZE + " rows");
        }
        var key = sort == null || sort.isBlank() ? defaultSort : sort.trim();
        var column = sortable.get(key);
        if (column == null) {
            throw new Errors.RuleViolation("INVALID_SORT", "Sort by one of " + String.join(", ", sortable.keySet().stream().sorted().toList()));
        }
        var dir = direction == null || direction.isBlank() ? (sort == null || sort.isBlank() ? "desc" : "asc") : direction.trim().toLowerCase(Locale.ROOT);
        if (!dir.equals("asc") && !dir.equals("desc")) {
            throw new Errors.RuleViolation("INVALID_SORT", "Sort direction is asc or desc");
        }
        return new Request(p, s, key, column, dir.equals("desc"));
    }
}
