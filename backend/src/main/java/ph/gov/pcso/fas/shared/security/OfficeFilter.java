package ph.gov.pcso.fas.shared.security;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The SQL condition that limits a list, search, export or report query to a {@link DataScope}, so a branch user never
 * receives another branch's rows (F-security-model §1, "lists are filtered by scope in SQL").
 *
 * <pre>{@code
 * var f = OfficeFilter.of(access.requireAny(REPORT), "r.org_unit_id", "r.fund_code", "sc");
 * jdbc.sql("SELECT ... FROM cash.receipt r WHERE r.status = :s AND " + f.sql()).param("s", status).params(f.params())
 * }</pre>
 *
 * Offices go in as one comma-separated parameter read with {@code STRING_SPLIT}, so a region's hundreds of units never
 * reach SQL Server's 2,100-parameter limit. A record without an office or fund (column null) is outside every
 * office-limited reach and visible only to unlimited holders.
 */
public record OfficeFilter(String sql, Map<String, Object> params) {

    /**
     * @param unitColumn the record's office column, e.g. {@code r.org_unit_id}
     * @param fundColumn the record's fund column, or null when the records have no fund (fund-limited grants then see nothing)
     * @param prefix     a parameter-name prefix unique within the query (two filters in one query need two prefixes)
     */
    public static OfficeFilter of(DataScope scope, String unitColumn, String fundColumn, String prefix) {
        if (scope.everything()) {
            return new OfficeFilter("1 = 1", Map.of());
        }
        if (scope.reaches().isEmpty()) {
            return new OfficeFilter("1 = 0", Map.of());
        }
        var parts = new ArrayList<String>();
        var params = new LinkedHashMap<String, Object>();
        int i = 0;
        for (var reach : scope.reaches()) {
            var conditions = new ArrayList<String>();
            if (reach.orgUnitIds() != null) {
                if (reach.orgUnitIds().isEmpty()) {
                    i++;
                    continue;
                }
                var p = prefix + "_u" + i;
                conditions.add(unitColumn + " IN (SELECT CAST(value AS BIGINT) FROM STRING_SPLIT(:" + p + ", ','))");
                params.put(p, reach.orgUnitIds().stream().sorted().map(String::valueOf).collect(Collectors.joining(",")));
            }
            if (reach.fundCode() != null) {
                if (fundColumn == null) {
                    i++;
                    continue;
                }
                var p = prefix + "_f" + i;
                conditions.add(fundColumn + " = :" + p);
                params.put(p, reach.fundCode());
            }
            parts.add(conditions.isEmpty() ? "1 = 1" : "(" + String.join(" AND ", conditions) + ")");
            i++;
        }
        if (parts.isEmpty()) {
            return new OfficeFilter("1 = 0", Map.of());
        }
        return new OfficeFilter(parts.size() == 1 ? parts.get(0) : "(" + String.join(" OR ", parts) + ")", Map.copyOf(params));
    }

    /** Without a fund column: offices only (a fund-limited grant then reaches no row). */
    public static OfficeFilter of(DataScope scope, String unitColumn, String prefix) {
        return of(scope, unitColumn, null, prefix);
    }
}
