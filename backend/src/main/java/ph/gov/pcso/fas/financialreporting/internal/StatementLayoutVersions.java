package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.text.VersionComparison;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Version control of financial statement layouts (TOR 1.22, 6.1): layouts are already approved and effective-dated
 * ({@link StatementService}); this numbers their versions, shows which is in force or scheduled, compares two versions
 * line by line and restores an earlier one as a new proposal through the same approval.
 */
@Service
class StatementLayoutVersions {

    private final JdbcClient jdbc;
    private final StatementService statements;
    private final StatementRepository statementRepo;
    private final StatementVersionRepository versions;
    private final AccessGuard access;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;

    StatementLayoutVersions(JdbcClient jdbc, StatementService statements, StatementRepository statementRepo, StatementVersionRepository versions,
            AccessGuard access, UserDirectory users, BusinessClock clock, AuditTrail audit, ObjectMapper json) {
        this.jdbc = jdbc;
        this.statements = statements;
        this.statementRepo = statementRepo;
        this.versions = versions;
        this.access = access;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
    }

    /**
     * @param versionNo the version's number, in the order versions were proposed
     * @param status    PENDING_APPROVAL, APPROVED (in force today), SCHEDULED, SUPERSEDED, REJECTED or WITHDRAWN
     */
    record LayoutVersion(UUID id, String code, String name, int versionNo, LocalDate effectiveFrom, String status, String reason, String requestedBy,
            Instant requestedAt, String decidedBy, Instant decidedAt) {
    }

    record RestoreInput(LocalDate effectiveFrom, String reason) {
    }

    private record Row(UUID id, long statementId, String code, String name, LocalDate effectiveFrom, String status, String reason, long requestedBy,
            Instant requestedAt, Long decidedBy, Instant decidedAt, String linesJson) {
    }

    private static final String SELECT = """
            SELECT v.public_id, v.statement_id, s.code, s.name, v.effective_from, v.status, v.reason, v.requested_by, v.requested_at, v.decided_by,
                   v.decided_at, v.lines_json
            FROM rpt.statement_version v JOIN rpt.statement s ON s.id = v.statement_id""";

    private static Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decidedAt = rs.getObject(11, LocalDateTime.class);
        return new Row(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getObject(5, LocalDate.class), rs.getString(6),
                rs.getString(7), rs.getLong(8), rs.getObject(9, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getObject(10) == null ? null : rs.getLong(10),
                decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(12));
    }

    /** Every layout version of every statement (or of one), newest first, numbered and with its state today. */
    @Transactional(readOnly = true)
    public List<LayoutVersion> history(String code) {
        access.require(StatementService.READ);
        var rows = jdbc.sql(SELECT + (code == null || code.isBlank() ? "" : " WHERE s.code = :c") + " ORDER BY s.code, v.requested_at, v.id")
                .params(code == null || code.isBlank() ? java.util.Map.<String, Object>of() : java.util.Map.<String, Object>of("c", code.trim().toUpperCase())).query((rs, n) -> row(rs))
                .list();
        var out = new ArrayList<LayoutVersion>();
        for (var r : rows) {
            out.add(view(r, rows));
        }
        out.sort(java.util.Comparator.comparing(LayoutVersion::code).thenComparing(LayoutVersion::versionNo, java.util.Comparator.reverseOrder()));
        return out;
    }

    private LayoutVersion view(Row r, List<Row> all) {
        var same = all.stream().filter(x -> x.statementId() == r.statementId()).toList();
        var no = same.indexOf(r) + 1;
        var status = r.status();
        if (status.equals("APPROVED")) {
            var today = clock.today();
            var inForce = same.stream().filter(x -> x.status().equals("APPROVED") && !x.effectiveFrom().isAfter(today))
                    .max(java.util.Comparator.comparing(Row::effectiveFrom)).orElse(null);
            status = inForce != null && inForce.id().equals(r.id()) ? "APPROVED" : r.effectiveFrom().isAfter(today) ? "SCHEDULED" : "SUPERSEDED";
        }
        return new LayoutVersion(r.id(), r.code(), r.name(), no, r.effectiveFrom(), status, r.reason(), name(r.requestedBy()), r.requestedAt(),
                name(r.decidedBy()), r.decidedAt());
    }

    private List<Row> rowsOf(long statementId) {
        return jdbc.sql(SELECT + " WHERE v.statement_id = :s ORDER BY v.requested_at, v.id").param("s", statementId).query((rs, n) -> row(rs)).list();
    }

    private Row row(UUID id) {
        return jdbc.sql(SELECT + " WHERE v.public_id = :id").param("id", id).query((rs, n) -> row(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Statement layout version " + id));
    }

    /** Two layout versions of a statement side by side: the describing fields, and the layout line by line. */
    @Transactional(readOnly = true)
    public VersionComparison compare(UUID leftId, UUID rightId) {
        access.require(StatementService.READ);
        var a = row(leftId);
        var b = row(rightId);
        if (a.statementId() != b.statementId()) {
            throw new Errors.RuleViolation("DIFFERENT_TEMPLATES", "Compare two layout versions of the same statement");
        }
        var all = rowsOf(a.statementId());
        var l = view(all.stream().filter(x -> x.id().equals(a.id())).findFirst().orElseThrow(), all);
        var r = view(all.stream().filter(x -> x.id().equals(b.id())).findFirst().orElseThrow(), all);
        var fields = new ArrayList<String[]>();
        fields.add(new String[] {"Effective from", l.effectiveFrom().toString(), r.effectiveFrom().toString()});
        fields.add(new String[] {"Status", l.status(), r.status()});
        fields.add(new String[] {"Authority", l.reason(), r.reason()});
        fields.add(new String[] {"Proposed by", l.requestedBy(), r.requestedBy()});
        fields.add(new String[] {"Approved or rejected by", l.decidedBy(), r.decidedBy()});
        return VersionComparison.of("Version " + l.versionNo(), "Version " + r.versionNo(), fields, pretty(a.linesJson()), pretty(b.linesJson()));
    }

    private String pretty(String text) {
        try {
            return json.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(json.readTree(text));
        } catch (Exception e) {
            return text;
        }
    }

    /** Brings an earlier layout back: a new proposal with its lines and columns from {@code effectiveFrom}, approved like any other. */
    @Transactional
    public StatementService.VersionView restore(UUID id, RestoreInput in) {
        access.require(StatementService.MANAGE);
        var v = versions.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Statement layout version " + id));
        if (v.getStatus() != StatementVersion.Status.APPROVED) {
            throw new Errors.RuleViolation("NOT_RESTORABLE", "Only an approved layout can be restored");
        }
        if (in == null || in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the earlier layout is brought back, and on whose authority");
        }
        if (in.effectiveFrom() == null || !in.effectiveFrom().isAfter(clock.today().minusDays(1))) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_REQUIRED", "Give the date the restored layout takes effect (today or later)");
        }
        var s = statementRepo.findById(v.getStatementId()).orElseThrow();
        var all = rowsOf(s.getId());
        var no = all.stream().map(Row::id).toList().indexOf(id) + 1;
        List<StatementLayout.Line> lines;
        List<StatementLayout.Column> columns;
        try {
            var tree = json.readTree(v.getLinesJson());
            lines = json.convertValue(tree.isObject() ? tree.get("lines") : tree, new TypeReference<List<StatementLayout.Line>>() {
            });
            columns = tree.isObject() && tree.get("columns") != null ? json.convertValue(tree.get("columns"), new TypeReference<List<StatementLayout.Column>>() {
            }) : null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        var reason = "Restores version " + no + " (effective " + v.getEffectiveFrom() + "): " + in.reason().trim();
        var proposed = statements.propose(new StatementService.LayoutInput(s.getCode(), s.getName(), s.getBasis().name(), in.effectiveFrom(), lines,
                reason.length() > 1000 ? reason.substring(0, 1000) : reason, columns));
        audit.record(AuditEntry.of("financialreporting", "statement", "STATEMENT_LAYOUT_RESTORE_PROPOSED").object("StatementVersion", proposed.id())
                .transactionRef(s.getCode() + " v" + no).reason(in.reason().trim()).build());
        return proposed;
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }
}

/** Statement layout versions: history, comparison and restore (TOR 1.22). */
@RestController
@RequestMapping("/api/v1/reports/statement-layouts")
class StatementLayoutVersionController {

    private final StatementLayoutVersions versions;

    StatementLayoutVersionController(StatementLayoutVersions versions) {
        this.versions = versions;
    }

    @GetMapping
    public List<StatementLayoutVersions.LayoutVersion> history(@RequestParam(required = false) String code) {
        return versions.history(code);
    }

    @GetMapping("/compare")
    public VersionComparison compare(@RequestParam UUID left, @RequestParam UUID right) {
        return versions.compare(left, right);
    }

    @PostMapping("/{id}/restore")
    public StatementService.VersionView restore(@PathVariable UUID id, @RequestBody StatementLayoutVersions.RestoreInput body) {
        return versions.restore(id, body);
    }
}
