package ph.gov.pcso.fas.accounting.internal;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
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
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Journals tagged as the correction of a prior-period error (PPSAS 3 / PAS 8), naming the year it restates, or as an
 * adjustment the COA audit team asked for, naming the audit observation memorandum or report. A correction's posted
 * effect is then shown in the opening balances and in the restated comparative year of the financial statements.
 * PAS 8 changes are tagged too (TOR 2.1.1): a change in accounting policy is applied retrospectively, so it restates an
 * earlier year like an error; a change in an accounting estimate is prospective and restates nothing. All three are
 * listed in the PAS 8 schedule of the notes ({@link Pas8Schedule}).
 * A journal is tagged while it is prepared (by its preparer); once posted, only the chief accountant ({@value #MANAGE_POSTED}) may change a tag.
 */
@Service
class JournalTags {

    static final String MANAGE_POSTED = "acct:journal:tag";

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    private final JournalScope scope;

    JournalTags(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, JournalScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record TagInput(String kind, Integer restatesYear, String reference) {
    }

    record TagView(UUID journalId, String journalNo, LocalDate postingDate, String status, String description, java.math.BigDecimal amount, String kind,
            Integer restatesYear, String reference, String taggedBy) {
    }

    @Transactional(readOnly = true)
    public TagView get(UUID journalId) {
        var visible = access.requireAny(JournalService.READ);
        var params = new java.util.HashMap<String, Object>();
        var inScope = scope.journals(visible, "j", params);
        return jdbc.sql(SELECT + " WHERE j.public_id = :id" + inScope).params(params).param("id", journalId).query((rs, n) -> view(rs)).optional().orElse(null);
    }

    /** The kinds of tag; the first two restate an earlier year. */
    static final List<String> KINDS = List.of("PRIOR_PERIOD_ERROR", "CHANGE_IN_ACCOUNTING_POLICY", "CHANGE_IN_ESTIMATE", "COA_AUDIT_ADJUSTMENT");

    static boolean restates(String kind) {
        return "PRIOR_PERIOD_ERROR".equals(kind) || "CHANGE_IN_ACCOUNTING_POLICY".equals(kind);
    }

    /** Tagged journals posted (or dated) in a year: the prior-period adjustments and COA audit adjustments of the year. */
    @Transactional(readOnly = true)
    public List<TagView> list(int year) {
        return list(year, null);
    }

    /** As {@link #list(int)}, of one kind of tag when {@code kind} is given. */
    @Transactional(readOnly = true)
    public List<TagView> list(int year, String kind) {
        var visible = access.requireAny(JournalService.READ);
        var params = new java.util.HashMap<String, Object>();
        var inScope = scope.journals(visible, "j", params);
        var k = kind == null || kind.isBlank() ? null : kind.trim().toUpperCase();
        return jdbc.sql(SELECT + " WHERE YEAR(j.posting_date) = :y AND (:k IS NULL OR t.kind = :k)" + inScope + " ORDER BY j.posting_date, j.id").params(params).param("y", year)
                .param("k", new SqlParameterValue(java.sql.Types.NVARCHAR, k)).query((rs, n) -> view(rs)).list();
    }

    @Transactional
    public TagView tag(UUID journalId, TagInput in) {
        var j = journal(journalId);
        mayChange(j);
        var kind = in.kind() == null ? "" : in.kind().trim().toUpperCase();
        if (!KINDS.contains(kind)) {
            throw new Errors.RuleViolation("TAG_KIND", "Tag a journal as the correction of a prior-period error, a change in accounting policy,"
                    + " a change in an accounting estimate or an adjustment asked for by the COA auditor");
        }
        var reference = in.reference() == null ? "" : in.reference().trim();
        if (reference.isEmpty() || reference.length() > 200) {
            throw new Errors.RuleViolation("REFERENCE_REQUIRED", switch (kind) {
                case "COA_AUDIT_ADJUSTMENT" -> "Name the audit observation memorandum or report that asked for the adjustment";
                case "CHANGE_IN_ACCOUNTING_POLICY" -> "Name the new policy and why it gives more relevant and reliable information (PAS 8 ¶29), in up to 200 characters";
                case "CHANGE_IN_ESTIMATE" -> "Say what estimate changed and why (PAS 8 ¶39), in up to 200 characters";
                default -> "Say how the error was found (e.g. the audit finding or review) in up to 200 characters";
            });
        }
        Integer year = null;
        if (restates(kind)) {
            year = in.restatesYear();
            var posting = (LocalDate) j.get("posting");
            if (year == null || posting == null || year >= posting.getYear() || year < 2000) {
                throw new Errors.RuleViolation("RESTATED_YEAR", kind.equals("PRIOR_PERIOD_ERROR")
                        ? "A prior-period error correction restates a year before the journal's own"
                        : "A change in accounting policy is applied retrospectively: name the earliest earlier year it restates");
            }
        }
        var before = get(journalId);
        jdbc.sql("DELETE FROM acct.journal_tag WHERE journal_id = :j").param("j", j.get("id")).update();
        jdbc.sql("""
                INSERT INTO acct.journal_tag (journal_id, kind, restates_year, reference, tagged_by, tagged_at)
                VALUES (:j, :k, :y, :r, :by, :at)""").param("j", j.get("id")).param("k", kind).param("y", new SqlParameterValue(java.sql.Types.INTEGER, year))
                .param("r", reference).param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).update();
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_TAGGED").object("Journal", journalId)
                .before(before == null ? Map.of() : Map.of("kind", before.kind(), "reference", before.reference()))
                .after(Map.of("kind", kind, "reference", reference, "restatesYear", year == null ? "" : year.toString())).build());
        return get(journalId);
    }

    @Transactional
    public void untag(UUID journalId) {
        var j = journal(journalId);
        mayChange(j);
        var before = get(journalId);
        if (before == null) {
            return;
        }
        jdbc.sql("DELETE FROM acct.journal_tag WHERE journal_id = :j").param("j", j.get("id")).update();
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_UNTAGGED").object("Journal", journalId)
                .before(Map.of("kind", before.kind(), "reference", before.reference())).build());
    }

    private void mayChange(Map<String, Object> j) {
        var status = (String) j.get("status");
        if ("DRAFT".equals(status) || "PENDING_APPROVAL".equals(status)) {
            access.requireAny(JournalService.CREATE);
            if (((Number) j.get("preparedBy")).longValue() != currentUser.requireId()) {
                throw new Errors.Forbidden("journal preparer");
            }
        } else if ("POSTED".equals(status)) {
            access.require(MANAGE_POSTED);
        } else {
            throw new Errors.RuleViolation("JOURNAL_CLOSED", "A cancelled or rejected journal is not tagged");
        }
    }

    private Map<String, Object> journal(UUID id) {
        return jdbc.sql("SELECT id, status, prepared_by, posting_date FROM acct.journal WHERE public_id = :id").param("id", id)
                .query((rs, n) -> Map.<String, Object>of("id", rs.getLong(1), "status", rs.getString(2), "preparedBy", rs.getLong(3), "posting",
                        rs.getDate(4) == null ? LocalDate.MIN : rs.getDate(4).toLocalDate())).optional()
                .orElseThrow(() -> new Errors.NotFound("Journal"));
    }

    private static TagView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        var year = rs.getObject("restates_year");
        return new TagView(rs.getObject("public_id", UUID.class), rs.getString("journal_no"), rs.getDate("posting_date") == null ? null
                : rs.getDate("posting_date").toLocalDate(), rs.getString("status"), rs.getString("description"), rs.getBigDecimal("total_debit"),
                rs.getString("kind"), year == null ? null : ((Number) year).intValue(), rs.getString("reference"), rs.getString("tagger"));
    }

    private static final String SELECT = """
            SELECT j.public_id, j.journal_no, j.posting_date, j.status, j.description, j.total_debit, t.kind, t.restates_year, t.reference,
                   u.display_name AS tagger
            FROM acct.journal_tag t JOIN acct.journal j ON j.id = t.journal_id JOIN iam.fas_user u ON u.id = t.tagged_by""";
}

@RestController
@RequestMapping("/api/v1/accounting")
class JournalTagsController {

    private final JournalTags tags;

    JournalTagsController(JournalTags tags) {
        this.tags = tags;
    }

    @GetMapping("/journals/{id}/tag")
    public JournalTags.TagView get(@PathVariable UUID id) {
        return tags.get(id);
    }

    @PutMapping("/journals/{id}/tag")
    public JournalTags.TagView tag(@PathVariable UUID id, @RequestBody JournalTags.TagInput body) {
        return tags.tag(id, body);
    }

    @DeleteMapping("/journals/{id}/tag")
    public void untag(@PathVariable UUID id) {
        tags.untag(id);
    }

    @GetMapping("/journal-tags")
    public List<JournalTags.TagView> list(@RequestParam int year, @RequestParam(required = false) String kind) {
        return tags.list(year, kind);
    }
}
