package ph.gov.pcso.fas.organization.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Reporting dimensions (TOR 1.2): the sector, department, division, area, region and branch each office falls under,
 * from the structure (the nearest unit of that type above it) or set across the structure by a placement.
 *
 * <p>Placements are effective-dated (TOR 1.3, 1.4): a new placement or the end of one takes effect from a date, the one
 * before it is closed the day before, and nothing is deleted or rewritten. A placement superseded on or before the day
 * it was to start, and not yet in force, is kept as withdrawn. Reports resolve offices as the structure stood on any date.
 */
@Service
class ReportingDimensionService implements ReportingDimensions {

    /** The unit types offices are reported by, in menu order. */
    static final List<String> DIMENSIONS = List.of("SECTOR", "DEPARTMENT", "DIVISION", "AREA", "REGION", "BRANCH");

    record Dimension(String code, String name) {
    }

    record Value(UUID id, String code, String name) {
    }

    /**
     * A unit's value for one dimension on a date, whether it was set by a placement rather than the structure, and from
     * when that placement applies.
     */
    record UnitDimension(String dimension, String dimensionName, UUID valueId, String valueCode, String valueName, boolean assigned, String reason,
            LocalDate assignedFrom) {
    }

    /** One placement in a unit's history: in force, ended, still to come, or withdrawn before it took effect. */
    record PlacementView(String dimension, String dimensionName, String valueCode, String valueName, LocalDate validFrom, LocalDate validTo,
            String state, String reason, String setBy, Instant setAt, String endedBy, Instant endedAt, String endReason) {
    }

    /** {@code effectiveFrom} defaults to today; it may be earlier (an office order recorded late) or later (a reorganisation to come). */
    record AssignInput(UUID valueUnitId, String reason, LocalDate effectiveFrom) {

        AssignInput(UUID valueUnitId, String reason) {
            this(valueUnitId, reason, null);
        }
    }

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    ReportingDimensionService(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    @Override
    @Transactional(readOnly = true)
    public Filter filter(UUID dimensionUnitId) {
        return filter(dimensionUnitId, clock.today(), true);
    }

    @Override
    @Transactional(readOnly = true)
    public Filter filter(UUID dimensionUnitId, LocalDate asOf) {
        var date = asOf == null ? clock.today() : asOf;
        return filter(dimensionUnitId, date, false);
    }

    private Filter filter(UUID dimensionUnitId, LocalDate date, boolean current) {
        if (dimensionUnitId == null) {
            return Filter.ALL;
        }
        // the dimension unit as it stood on the date (a unit closed since is still a valid basis for an earlier report)
        var v = jdbc.sql("""
                SELECT s.id, s.name, s.unit_type, t.name FROM org.fn_unit_on(:d) s JOIN org.unit_type t ON t.code = s.unit_type WHERE s.public_id = :id""")
                .param("d", date).param("id", dimensionUnitId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)}).optional()
                .orElseThrow(() -> new Errors.RuleViolation("NOT_IN_STRUCTURE", "That unit was not yet in the structure on " + date));
        if (!DIMENSIONS.contains((String) v[2])) {
            throw new Errors.RuleViolation("NOT_A_DIMENSION", v[1] + " is a " + v[3] + "; reports are run by sector, department, division, area, region or branch");
        }
        var ids = new HashSet<>(jdbc.sql("SELECT unit_id FROM org.fn_unit_dimension(:asOf) WHERE dimension = :d AND value_unit_id = :v")
                .param("asOf", date).param("d", v[2]).param("v", v[0]).query(Long.class).list());
        return new Filter((String) v[2], (String) v[3], dimensionUnitId, (String) v[1], ids, date, current);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, ReportingDimensions.Value> dimensionsOf(long orgUnitId, LocalDate asOf) {
        var date = asOf == null ? clock.today() : asOf;
        var out = new LinkedHashMap<String, ReportingDimensions.Value>();
        jdbc.sql("""
                SELECT d.dimension, s.id, s.public_id, s.code, s.name FROM org.fn_unit_dimension(:d) d JOIN org.fn_unit_on(:d) s ON s.id = d.value_unit_id
                WHERE d.unit_id = :u AND d.dimension IN (:dims)""").param("d", date).param("u", orgUnitId).param("dims", DIMENSIONS)
                .query((rs, n) -> Map.entry(rs.getString(1), new ReportingDimensions.Value(rs.getLong(2), rs.getObject(3, UUID.class), rs.getString(4),
                        rs.getString(5)))).list().forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    @Transactional(readOnly = true)
    public List<Dimension> dimensions() {
        // reference data for every report's filter: any signed-in user
        return jdbc.sql("SELECT code, name FROM org.unit_type WHERE code IN (:c) ORDER BY sort_order").param("c", DIMENSIONS)
                .query((rs, n) -> new Dimension(rs.getString(1), rs.getString(2))).list();
    }

    /** The units of a dimension in force on {@code asOf} (today when null): a closed unit is not offered for current reports. */
    @Transactional(readOnly = true)
    public List<Value> values(String dimension, LocalDate asOf) {
        return jdbc.sql("SELECT public_id, code, name FROM org.fn_unit_on(:d) WHERE unit_type = :t AND in_force = 1 ORDER BY name")
                .param("d", asOf == null ? clock.today() : asOf).param("t", dimension)
                .query((rs, n) -> new Value(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))).list();
    }

    @Transactional(readOnly = true)
    public List<UnitDimension> of(UUID unitId) {
        return of(unitId, null);
    }

    /** The unit's dimensions on {@code asOf} (today when null). */
    @Transactional(readOnly = true)
    public List<UnitDimension> of(UUID unitId, LocalDate asOf) {
        access.require(OrgService.READ);
        var id = unitId(unitId);
        var date = asOf == null ? clock.today() : asOf;
        return jdbc.sql("""
                SELECT t.code, t.name, c.public_id, c.code, c.name, CASE WHEN a.id IS NULL THEN 0 ELSE 1 END, a.reason, a.valid_from
                FROM org.unit_type t
                LEFT JOIN org.fn_unit_dimension(:d) d ON d.dimension = t.code AND d.unit_id = :u
                LEFT JOIN org.fn_unit_on(:d) c ON c.id = d.value_unit_id
                LEFT JOIN org.unit_dimension a ON a.org_unit_id = :u AND a.dimension = t.code AND a.withdrawn = 0 AND a.valid_from <= :d
                     AND (a.valid_to IS NULL OR a.valid_to >= :d)
                WHERE t.code IN (:dims) ORDER BY t.sort_order""").param("u", id).param("d", date).param("dims", DIMENSIONS)
                .query((rs, n) -> new UnitDimension(rs.getString(1), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5),
                        rs.getInt(6) == 1, rs.getString(7), rs.getObject(8, LocalDate.class))).list();
    }

    /** Every placement the unit has had, newest first, with who set and ended each (TOR 1.3: the history of changes). */
    @Transactional(readOnly = true)
    public List<PlacementView> history(UUID unitId) {
        access.require(OrgService.READ);
        var id = unitId(unitId);
        var today = clock.today();
        return jdbc.sql("""
                SELECT a.dimension, t.name, c.code, c.name, a.valid_from, a.valid_to, a.withdrawn, a.reason, su.display_name, a.set_at,
                       eu.display_name, a.ended_at, a.end_reason
                FROM org.unit_dimension a
                JOIN org.unit_type t ON t.code = a.dimension
                JOIN org.v_unit c ON c.id = a.value_unit_id
                LEFT JOIN iam.v_user su ON su.id = a.set_by
                LEFT JOIN iam.v_user eu ON eu.id = a.ended_by
                WHERE a.org_unit_id = :u
                ORDER BY t.sort_order, a.valid_from DESC, a.id DESC""").param("u", id)
                .query((rs, n) -> {
                    var from = rs.getObject(5, LocalDate.class);
                    var to = rs.getObject(6, LocalDate.class);
                    var state = rs.getBoolean(7) ? "WITHDRAWN" : from.isAfter(today) ? "FUTURE" : to != null && to.isBefore(today) ? "ENDED" : "IN_FORCE";
                    return new PlacementView(rs.getString(1), rs.getString(2), rs.getString(3), valueName(rs.getString(3), from), from, to, state,
                            rs.getString(8), rs.getString(9), instant(rs.getObject(10, LocalDateTime.class)), rs.getString(11),
                            instant(rs.getObject(12, LocalDateTime.class)), rs.getString(13));
                }).list();
    }

    private String valueName(String code, LocalDate on) {
        return jdbc.sql("SELECT name FROM org.fn_unit_on(:d) WHERE code = :c").param("d", on).param("c", code).query(String.class).optional()
                .orElse(code);
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    @Transactional
    public List<UnitDimension> assign(UUID unitId, String dimension, AssignInput in) {
        access.require(OrgService.MANAGE);
        var id = unitId(unitId);
        if (!DIMENSIONS.contains(dimension)) {
            throw new Errors.RuleViolation("NOT_A_DIMENSION", "Reports are run by sector, department, division, area, region or branch");
        }
        if (in == null || in.valueUnitId() == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the unit to place it under");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the reason, e.g. the office order");
        }
        var from = in.effectiveFrom() == null ? clock.today() : in.effectiveFrom();
        var value = jdbc.sql("SELECT id, unit_type, name, in_force FROM org.fn_unit_on(:d) WHERE public_id = :v").param("d", from).param("v", in.valueUnitId())
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)}).optional()
                .orElseThrow(() -> new Errors.RuleViolation("NOT_IN_STRUCTURE", "That unit is not in the structure on " + from));
        if (!(boolean) value[3]) {
            throw new Errors.RuleViolation("UNIT_CLOSED", value[2] + " is closed by " + from);
        }
        if (!dimension.equals(value[1])) {
            throw new Errors.RuleViolation("WRONG_TYPE", value[2] + " is not a unit of that kind");
        }
        if ((long) value[0] == id) {
            throw new Errors.RuleViolation("SELF", "A unit is not placed under itself");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM org.fn_unit_on(:d) WHERE id = :u AND in_force = 1").param("d", from).param("u", id).query(Integer.class).single() == 0) {
            throw new Errors.RuleViolation("NOT_IN_STRUCTURE", "The unit is not in the structure on " + from);
        }
        var reason = in.reason().trim();
        endOpen(id, dimension, from, reason);
        jdbc.sql("""
                INSERT INTO org.unit_dimension (org_unit_id, dimension, value_unit_id, reason, set_by, set_at, valid_from)
                VALUES (:u, :d, :v, :r, :by, :at, :from)""")
                .param("u", id).param("d", dimension).param("v", value[0]).param("r", reason).param("by", currentUser.requireId())
                .param("at", Timestamp.from(clock.now())).param("from", from).update();
        audit.record(AuditEntry.of("organization", "org-unit", "UNIT_DIMENSION_SET").object("OrgUnit", unitId).severity(AuditEntry.Severity.MEDIUM)
                .after(Map.of("dimension", dimension, "value", (String) value[2], "effectiveFrom", from.toString())).reason(reason).build());
        return of(unitId, from);
    }

    @Transactional
    public List<UnitDimension> clear(UUID unitId, String dimension) {
        return clear(unitId, dimension, null, null);
    }

    /** Ends the unit's placement from {@code effectiveFrom} (today when null): from then the structure decides again. */
    @Transactional
    public List<UnitDimension> clear(UUID unitId, String dimension, LocalDate effectiveFrom, String reason) {
        access.require(OrgService.MANAGE);
        var id = unitId(unitId);
        var from = effectiveFrom == null ? clock.today() : effectiveFrom;
        var why = reason == null || reason.isBlank() ? "Placement ended" : reason.trim();
        if (endOpen(id, dimension, from, why)) {
            audit.record(AuditEntry.of("organization", "org-unit", "UNIT_DIMENSION_CLEARED").object("OrgUnit", unitId).severity(AuditEntry.Severity.MEDIUM)
                    .before(Map.of("dimension", dimension, "endsBefore", from.toString())).reason(why).build());
        }
        return of(unitId, from);
    }

    /**
     * Ends the open placement of a unit's dimension the day before {@code from}; one that would start on or after
     * {@code from} and is not yet in force is withdrawn. History already in force is never rewritten.
     */
    private boolean endOpen(long unitId, String dimension, LocalDate from, String reason) {
        var lastEnd = jdbc.sql("""
                SELECT MAX(valid_to) FROM org.unit_dimension WHERE org_unit_id = :u AND dimension = :d AND withdrawn = 0 AND valid_to IS NOT NULL""")
                .param("u", unitId).param("d", dimension).query(LocalDate.class).optional().orElse(null);
        if (lastEnd != null && !from.isAfter(lastEnd)) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_TOO_EARLY", "An earlier placement already ended on " + lastEnd
                    + "; a change takes effect after that. History is not rewritten.");
        }
        var open = jdbc.sql("SELECT id, valid_from FROM org.unit_dimension WHERE org_unit_id = :u AND dimension = :d AND withdrawn = 0 AND valid_to IS NULL")
                .param("u", unitId).param("d", dimension).query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, LocalDate.class)}).optional();
        if (open.isEmpty()) {
            return false;
        }
        var openFrom = (LocalDate) open.get()[1];
        var by = currentUser.requireId();
        var at = Timestamp.from(clock.now());
        if (openFrom.isBefore(from)) {
            jdbc.sql("UPDATE org.unit_dimension SET valid_to = :to, ended_by = :by, ended_at = :at, end_reason = :r WHERE id = :id")
                    .param("to", from.minusDays(1)).param("by", by).param("at", at).param("r", reason).param("id", open.get()[0]).update();
        } else if (!openFrom.isBefore(clock.today())) {
            // starts on the new date or later and is not yet in force (or starts today): it never takes effect
            jdbc.sql("UPDATE org.unit_dimension SET withdrawn = 1, ended_by = :by, ended_at = :at, end_reason = :r WHERE id = :id")
                    .param("by", by).param("at", at).param("r", reason).param("id", open.get()[0]).update();
        } else {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_TOO_EARLY", "The current placement has applied since " + openFrom
                    + "; a change takes effect after that. History is not rewritten.");
        }
        return true;
    }

    long unitId(UUID publicId) {
        return jdbc.sql("SELECT id FROM org.org_unit WHERE public_id = :id").param("id", publicId).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Org unit " + publicId));
    }
}

@RestController
@RequestMapping("/api/v1/org")
class ReportingDimensionController {

    private final ReportingDimensionService dims;

    ReportingDimensionController(ReportingDimensionService dims) {
        this.dims = dims;
    }

    @GetMapping("/dimensions")
    public List<ReportingDimensionService.Dimension> dimensions() {
        return dims.dimensions();
    }

    /** The units of a dimension in force on {@code asOf} (today when omitted). */
    @GetMapping("/dimensions/{dimension}/values")
    public List<ReportingDimensionService.Value> values(@PathVariable String dimension,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return dims.values(dimension, asOf);
    }

    @GetMapping("/units/{id}/dimensions")
    public List<ReportingDimensionService.UnitDimension> of(@PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return dims.of(id, asOf);
    }

    @GetMapping("/units/{id}/dimensions/history")
    public List<ReportingDimensionService.PlacementView> history(@PathVariable UUID id) {
        return dims.history(id);
    }

    @PutMapping("/units/{id}/dimensions/{dimension}")
    public List<ReportingDimensionService.UnitDimension> assign(@PathVariable UUID id, @PathVariable String dimension,
            @RequestBody ReportingDimensionService.AssignInput in) {
        return dims.assign(id, dimension, in);
    }

    @DeleteMapping("/units/{id}/dimensions/{dimension}")
    @ResponseStatus(HttpStatus.OK)
    public List<ReportingDimensionService.UnitDimension> clear(@PathVariable UUID id, @PathVariable String dimension,
            @RequestParam(required = false) String why,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate effectiveFrom) {
        return dims.clear(id, dimension, effectiveFrom, why);
    }
}
