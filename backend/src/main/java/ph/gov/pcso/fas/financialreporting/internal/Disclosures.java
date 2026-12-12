package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * What PFRS asks the notes to disclose that no other module keeps (TOR 1.1, 2.1.1): provisions and contingent
 * liabilities and assets (PAS 37 ¶84-92), related-party relationships, transactions and balances (PAS 24 ¶13-19), and
 * events after the reporting period (PAS 10 ¶8-22). The accountant records them for a fiscal year; someone else
 * approves them; the approved ones print as schedules a note carries. Recognising a provision or an adjusting event is
 * an ordinary journal, whose number is kept here.
 */
@Service
class Disclosures {

    enum Kind { PROVISION, CONTINGENT_LIABILITY, CONTINGENT_ASSET, RELATED_PARTY, SUBSEQUENT_EVENT }

    record DisclosureInput(int yearNo, String kind, String title, String details, String party, String relationship, BigDecimal amount,
            BigDecimal balance, LocalDate eventDate, Boolean adjusting, String journalNo) {
    }

    record DisclosureView(UUID id, int yearNo, String kind, String title, String details, String party, String relationship, BigDecimal amount,
            BigDecimal balance, LocalDate eventDate, Boolean adjusting, String journalNo, String status, String preparedBy, String approvedBy,
            boolean mine) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    private final FrApprovals approvals;

    Disclosures(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, FrApprovals approvals) {
        this.approvals = approvals;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<DisclosureView> list(int yearNo) {
        access.require(StatementService.READ);
        return jdbc.sql(SELECT + " WHERE d.year_no = :y ORDER BY d.kind, d.event_date, d.title").param("y", yearNo).query((rs, i) -> view(rs)).list();
    }

    @Transactional
    public DisclosureView create(DisclosureInput in) {
        access.require(StatementService.MANAGE);
        var kind = check(in);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO rpt.disclosure (public_id, year_no, kind, title, details, party, relationship, amount, balance, event_date, adjusting,
                    journal_no, status, prepared_by, prepared_at)
                VALUES (:id, :y, :k, :t, :d, :p, :r, :a, :b, :e, :adj, :j, 'DRAFT', :by, :at)""").param("id", id).param("y", in.yearNo())
                .param("k", kind.name()).params(fields(in, kind)).param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now()))
                .update();
        audit.record(AuditEntry.of("financialreporting", "statement", "DISCLOSURE_RECORDED").object("Disclosure", id.toString())
                .after(Map.of("kind", kind.name(), "year", in.yearNo(), "title", in.title().trim())).build());
        approvals.submit(FrApprovals.DISCLOSURE, id, "Disclosure " + in.yearNo() + ": " + in.title().trim(), in.amount(), null, null);
        return get(id);
    }

    @Transactional
    public DisclosureView update(UUID id, DisclosureInput in) {
        access.require(StatementService.MANAGE);
        var before = get(id);
        var kind = check(in);
        if (in.yearNo() != before.yearNo() || !kind.name().equals(before.kind())) {
            throw new Errors.RuleViolation("DISCLOSURE_MOVED", "A disclosure keeps its year and kind; record a new one for another");
        }
        // a changed disclosure is the writer's again and waits for approval anew
        jdbc.sql("""
                UPDATE rpt.disclosure SET title = :t, details = :d, party = :p, relationship = :r, amount = :a, balance = :b, event_date = :e,
                       adjusting = :adj, journal_no = :j, status = 'DRAFT', prepared_by = :by, prepared_at = :at, approved_by = NULL, approved_at = NULL
                WHERE public_id = :id""").params(fields(in, kind)).param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now()))
                .param("id", id).update();
        audit.record(AuditEntry.of("financialreporting", "statement", "DISCLOSURE_CHANGED").object("Disclosure", id.toString())
                .before(Map.of("title", before.title(), "status", before.status())).after(Map.of("title", in.title().trim())).build());
        approvals.submit(FrApprovals.DISCLOSURE, id, "Disclosure " + in.yearNo() + ": " + in.title().trim(), in.amount(), null, null);
        return get(id);
    }

    @Transactional
    public DisclosureView approve(UUID id) {
        access.require(StatementNotes.APPROVE);
        var d = get(id);
        if (d.mine()) {
            throw new Errors.SodViolation("SOD-DISCLOSURE", "A disclosure is approved by someone other than the person who recorded it");
        }
        if ("APPROVED".equals(d.status())) {
            return d;
        }
        if (!approvals.proceed(FrApprovals.DISCLOSURE, id)) {
            return get(id);
        }
        jdbc.sql("UPDATE rpt.disclosure SET status = 'APPROVED', approved_by = :by, approved_at = :at WHERE public_id = :id")
                .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).param("id", id).update();
        audit.record(AuditEntry.of("financialreporting", "statement", "DISCLOSURE_APPROVED").object("Disclosure", id.toString()).build());
        return get(id);
    }

    @Transactional
    public void delete(UUID id) {
        access.require(StatementService.MANAGE);
        var d = get(id);
        if ("APPROVED".equals(d.status())) {
            throw new Errors.RuleViolation("DISCLOSURE_APPROVED", "An approved disclosure is kept; change it if it needs correcting");
        }
        approvals.withdraw(FrApprovals.DISCLOSURE, id, "The disclosure was deleted");
        jdbc.sql("DELETE FROM rpt.disclosure WHERE public_id = :id").param("id", id).update();
        audit.record(AuditEntry.of("financialreporting", "statement", "DISCLOSURE_DELETED").object("Disclosure", id.toString())
                .before(Map.of("kind", d.kind(), "title", d.title())).build());
    }

    /** The approved disclosures of the kinds for a fiscal year, for the notes' schedules. */
    @Transactional(readOnly = true)
    List<DisclosureView> approved(int yearNo, List<Kind> kinds) {
        return jdbc.sql(SELECT + " WHERE d.year_no = :y AND d.status = 'APPROVED' AND d.kind IN (:k) ORDER BY d.kind, d.event_date, d.title")
                .param("y", yearNo).param("k", kinds.stream().map(Enum::name).toList()).query((rs, i) -> view(rs)).list();
    }

    private Kind check(DisclosureInput in) {
        Kind kind;
        try {
            kind = Kind.valueOf(in.kind() == null ? "" : in.kind());
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("KIND_INVALID", "Choose what is disclosed: a provision, a contingent liability or asset, a related party or an event after the reporting period");
        }
        if (in.yearNo() < 2000 || in.yearNo() > 2200) {
            throw new Errors.RuleViolation("YEAR_INVALID", "Give the fiscal year of the statements (2000-2200)");
        }
        if (blank(in.title()) == null || in.title().trim().length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Give it a title of up to 200 characters");
        }
        if (blank(in.details()) == null || in.details().trim().length() > 4000) {
            throw new Errors.RuleViolation("REQUIRED", "Describe it (up to 4,000 characters)");
        }
        for (var v : new BigDecimal[] {in.amount(), in.balance()}) {
            if (v != null && v.scale() > 2) {
                throw new Errors.RuleViolation("AMOUNT_INVALID", "Amounts are in pesos and centavos");
            }
        }
        switch (kind) {
            case PROVISION -> {
                // PAS 37 ¶14: recognised only when it can be measured reliably
                if (in.amount() == null || in.amount().signum() <= 0) {
                    throw new Errors.RuleViolation("AMOUNT_REQUIRED", "A provision is recognised at its best estimate: give the amount (PAS 37 ¶36)");
                }
            }
            case CONTINGENT_LIABILITY, CONTINGENT_ASSET -> {
                if (in.amount() != null && in.amount().signum() < 0) {
                    throw new Errors.RuleViolation("AMOUNT_INVALID", "Give the estimated amount as a positive figure, or leave it blank if it cannot be estimated");
                }
            }
            case RELATED_PARTY -> {
                if (blank(in.party()) == null || blank(in.relationship()) == null) {
                    throw new Errors.RuleViolation("REQUIRED", "Name the related party and its relationship to PCSO (PAS 24 ¶18)");
                }
            }
            case SUBSEQUENT_EVENT -> {
                if (in.eventDate() == null || !in.eventDate().isAfter(LocalDate.of(in.yearNo(), 12, 31))) {
                    throw new Errors.RuleViolation("EVENT_DATE", "An event after the reporting period happens after December 31, " + in.yearNo());
                }
                if (in.adjusting() == null) {
                    throw new Errors.RuleViolation("REQUIRED", "Say whether the event is adjusting (it is booked in " + in.yearNo() + ") or not (PAS 10 ¶8-10)");
                }
            }
        }
        return kind;
    }

    /** The kind's own fields; the others are kept empty. Typed, so a blank one is stored as NULL. */
    private static Map<String, Object> fields(DisclosureInput in, Kind kind) {
        boolean party = kind == Kind.RELATED_PARTY;
        boolean event = kind == Kind.SUBSEQUENT_EVENT;
        var m = new java.util.HashMap<String, Object>();
        m.put("t", in.title().trim());
        m.put("d", in.details().trim());
        m.put("p", text(party ? blank(in.party()) : null));
        m.put("r", text(party ? blank(in.relationship()) : null));
        m.put("a", new SqlParameterValue(java.sql.Types.DECIMAL, in.amount()));
        m.put("b", new SqlParameterValue(java.sql.Types.DECIMAL, party ? in.balance() : null));
        m.put("e", new SqlParameterValue(java.sql.Types.DATE, event && in.eventDate() != null ? java.sql.Date.valueOf(in.eventDate()) : null));
        m.put("adj", new SqlParameterValue(java.sql.Types.BIT, event ? in.adjusting() : null));
        m.put("j", text(kind == Kind.PROVISION || event ? blank(in.journalNo()) : null));
        return m;
    }

    private DisclosureView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.public_id = :id").param("id", id).query((rs, i) -> view(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Disclosure " + id));
    }

    private DisclosureView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        var date = rs.getDate("event_date");
        var adj = rs.getObject("adjusting");
        return new DisclosureView(rs.getObject("public_id", UUID.class), rs.getInt("year_no"), rs.getString("kind"), rs.getString("title"),
                rs.getString("details"), rs.getString("party"), rs.getString("relationship"), rs.getBigDecimal("amount"), rs.getBigDecimal("balance"),
                date == null ? null : date.toLocalDate(), adj == null ? null : rs.getBoolean("adjusting"), rs.getString("journal_no"), rs.getString("status"),
                rs.getString("preparer"), rs.getString("approver"), rs.getLong("prepared_by") == currentUser.requireId());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static SqlParameterValue text(String s) {
        return new SqlParameterValue(java.sql.Types.NVARCHAR, s);
    }

    static String amount(BigDecimal v) {
        return v == null ? "" : DocumentFormat.amount(v);
    }

    private static final String SELECT = """
            SELECT d.public_id, d.year_no, d.kind, d.title, d.details, d.party, d.relationship, d.amount, d.balance, d.event_date, d.adjusting,
                   d.journal_no, d.status, d.prepared_by, p.display_name AS preparer, a.display_name AS approver
            FROM rpt.disclosure d JOIN iam.v_user p ON p.id = d.prepared_by LEFT JOIN iam.v_user a ON a.id = d.approved_by""";
}

/** The schedules the notes carry from the approved disclosures of the statements' year. */
abstract class DisclosureSchedule implements NoteSchedule {

    final Disclosures disclosures;

    DisclosureSchedule(Disclosures disclosures) {
        this.disclosures = disclosures;
    }

    @Override
    public String permission() {
        return StatementService.READ;
    }

    @Override
    public List<List<String>> rows(LocalDate asOf) {
        var rows = new ArrayList<List<String>>();
        disclosures.approved(asOf.getYear(), kinds()).forEach(d -> rows.add(row(d)));
        return rows;
    }

    abstract List<Disclosures.Kind> kinds();

    abstract List<String> row(Disclosures.DisclosureView d);
}

@Component
class ProvisionsSchedule extends DisclosureSchedule {

    ProvisionsSchedule(Disclosures d) {
        super(d);
    }

    public String code() {
        return "PFRS_PROVISIONS";
    }

    public String title() {
        return "Provisions (PAS 37)";
    }

    public List<String> columns() {
        return List.of("Provision", "Nature and timing", "Amount", "Journal");
    }

    List<Disclosures.Kind> kinds() {
        return List.of(Disclosures.Kind.PROVISION);
    }

    List<String> row(Disclosures.DisclosureView d) {
        return List.of(d.title(), d.details(), Disclosures.amount(d.amount()), d.journalNo() == null ? "" : d.journalNo());
    }

    @Override
    public List<List<String>> rows(LocalDate asOf) {
        var rows = super.rows(asOf);
        if (!rows.isEmpty()) {
            var total = disclosures.approved(asOf.getYear(), kinds()).stream().map(Disclosures.DisclosureView::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            rows.add(List.of("Total", "", Disclosures.amount(total), ""));
        }
        return rows;
    }
}

@Component
class ContingenciesSchedule extends DisclosureSchedule {

    ContingenciesSchedule(Disclosures d) {
        super(d);
    }

    public String code() {
        return "PFRS_CONTINGENCIES";
    }

    public String title() {
        return "Contingent liabilities and contingent assets (PAS 37)";
    }

    public List<String> columns() {
        return List.of("Kind", "Item", "Nature and uncertainties", "Estimated amount");
    }

    List<Disclosures.Kind> kinds() {
        return List.of(Disclosures.Kind.CONTINGENT_LIABILITY, Disclosures.Kind.CONTINGENT_ASSET);
    }

    List<String> row(Disclosures.DisclosureView d) {
        return List.of("CONTINGENT_ASSET".equals(d.kind()) ? "Contingent asset" : "Contingent liability", d.title(), d.details(),
                d.amount() == null ? "Cannot be estimated" : Disclosures.amount(d.amount()));
    }
}

@Component
class RelatedPartiesSchedule extends DisclosureSchedule {

    RelatedPartiesSchedule(Disclosures d) {
        super(d);
    }

    public String code() {
        return "PFRS_RELATED_PARTIES";
    }

    public String title() {
        return "Related-party transactions and balances (PAS 24)";
    }

    public List<String> columns() {
        return List.of("Related party", "Relationship", "Transactions", "Amount for the year", "Outstanding at year end");
    }

    List<Disclosures.Kind> kinds() {
        return List.of(Disclosures.Kind.RELATED_PARTY);
    }

    List<String> row(Disclosures.DisclosureView d) {
        return List.of(d.party(), d.relationship(), d.title() + ": " + d.details(), Disclosures.amount(d.amount()), Disclosures.amount(d.balance()));
    }
}

@Component
class SubsequentEventsSchedule extends DisclosureSchedule {

    SubsequentEventsSchedule(Disclosures d) {
        super(d);
    }

    public String code() {
        return "PFRS_SUBSEQUENT_EVENTS";
    }

    public String title() {
        return "Events after the reporting period (PAS 10)";
    }

    public List<String> columns() {
        return List.of("Date", "Event", "Treatment", "Financial effect");
    }

    List<Disclosures.Kind> kinds() {
        return List.of(Disclosures.Kind.SUBSEQUENT_EVENT);
    }

    List<String> row(Disclosures.DisclosureView d) {
        var treatment = Boolean.TRUE.equals(d.adjusting()) ? "Adjusting: booked in the statements" + (d.journalNo() == null ? "" : " (" + d.journalNo() + ")")
                : "Non-adjusting: disclosed only";
        return List.of(d.eventDate().toString(), d.title() + ": " + d.details(), treatment,
                d.amount() == null ? "Cannot be estimated" : Disclosures.amount(d.amount()));
    }
}

@RestController
@RequestMapping("/api/v1/reports/disclosures")
class DisclosuresController {

    private final Disclosures disclosures;

    DisclosuresController(Disclosures disclosures) {
        this.disclosures = disclosures;
    }

    @GetMapping
    public List<Disclosures.DisclosureView> list(@RequestParam int year) {
        return disclosures.list(year);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Disclosures.DisclosureView create(@RequestBody Disclosures.DisclosureInput body) {
        return disclosures.create(body);
    }

    @PutMapping("/{id}")
    public Disclosures.DisclosureView update(@PathVariable UUID id, @RequestBody Disclosures.DisclosureInput body) {
        return disclosures.update(id, body);
    }

    @PostMapping("/{id}/approve")
    public Disclosures.DisclosureView approve(@PathVariable UUID id) {
        return disclosures.approve(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        disclosures.delete(id);
    }
}
