package ph.gov.pcso.fas.organization;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The reporting dimensions of financial units (TOR 1.2): every office falls under a sector, department, division, area,
 * region and branch. A report run "by" one of those units takes the records of every office that falls under it.
 *
 * <p>Placements and the structure are effective-dated (TOR 1.3, 1.4): a report after a re-categorisation can group
 * offices as the structure stood on the report date, or as it stands now.
 */
public interface ReportingDimensions {

    /** The basis a report groups offices on: the structure as it stood on the report's date, or as it stands now. */
    String AS_OF_REPORT_DATE = "REPORT_DATE";
    String AS_OF_CURRENT = "CURRENT";

    /**
     * The offices a report covers: all of them, or those under one unit of a dimension as the structure stood on
     * {@code asOf}; {@code current} when that is today's structure (the "as it stands now" basis).
     */
    record Filter(String dimension, String dimensionName, UUID valueId, String valueName, Set<Long> unitIds, LocalDate asOf, boolean current) {

        public static final Filter ALL = new Filter(null, null, null, null, null, null, true);

        private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);

        public boolean all() {
            return unitIds == null;
        }

        /** Whether an office's records belong in the report. */
        public boolean includes(Long orgUnitId) {
            return unitIds == null || (orgUnitId != null && unitIds.contains(orgUnitId));
        }

        /** For SQL: 1 when the report covers all offices ({@code (:allUnits = 1 OR x.org_unit_id IN (:units))}). */
        public int sqlAll() {
            return unitIds == null ? 1 : 0;
        }

        /** For SQL: the offices covered, never empty (an empty set matches no office). */
        public java.util.List<Long> sqlUnits() {
            return unitIds == null || unitIds.isEmpty() ? java.util.List.of(-1L) : java.util.List.copyOf(unitIds);
        }

        /**
         * For report headings, e.g. "Region: NCR (offices as the structure stood on December 31, 2026)"; empty for all
         * offices.
         */
        public String label() {
            if (unitIds == null) {
                return "";
            }
            return dimensionName + ": " + valueName + (current ? " (offices as the structure stands now)"
                    : " (offices as the structure stood on " + LONG_DATE.format(asOf) + ")");
        }

        /** A heading with the dimension after it, e.g. "For the period … · Region: NCR (…)"; the heading alone for all offices. */
        public String heading(String heading) {
            return unitIds == null ? heading : heading + " · " + label();
        }
    }

    /** The filter for a unit of a dimension (its type is the dimension) as the structure stands today; {@link Filter#ALL} when null. */
    Filter filter(UUID dimensionUnitId);

    /** The filter as the structure and the placements stood on {@code asOf} (TOR 1.4: reports before and after a change). */
    Filter filter(UUID dimensionUnitId, LocalDate asOf);

    /**
     * The filter on the basis a report asks for: {@value #AS_OF_REPORT_DATE} groups offices as the structure stood on
     * {@code reportDate}; anything else (or no report date) as it stands now.
     */
    default Filter filter(UUID dimensionUnitId, String basis, LocalDate reportDate) {
        return AS_OF_REPORT_DATE.equalsIgnoreCase(basis == null ? "" : basis.trim()) && reportDate != null
                ? filter(dimensionUnitId, reportDate) : filter(dimensionUnitId);
    }

    /**
     * What a report was asked to cover: the unit of a dimension ({@code dimensionUnitId}, none for all offices) and the
     * basis ({@code dimensionAsOf}: {@value #AS_OF_REPORT_DATE} or {@value #AS_OF_CURRENT}).
     */
    record By(UUID unitId, String basis) {

        public static final By ALL = new By(null, null);

        /** From a printed report's parameters ({@code dimensionUnitId}, {@code dimensionAsOf}); blank for all offices. */
        public static By of(String unitId, String basis) {
            return new By(unitId == null || unitId.isBlank() ? null : UUID.fromString(unitId.trim()), basis);
        }
    }

    /** The filter for what a report asked to cover, on its report date. */
    default Filter filter(By by, LocalDate reportDate) {
        return by == null || by.unitId() == null ? Filter.ALL : filter(by.unitId(), by.basis(), reportDate);
    }

    /** A dimension value of an office: the unit it falls under. */
    record Value(long id, UUID publicId, String code, String name) {
    }

    /** Each dimension of an office (SECTOR … BRANCH) and the unit it falls under on {@code asOf}, placements included. */
    Map<String, Value> dimensionsOf(long orgUnitId, LocalDate asOf);
}
