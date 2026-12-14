package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The Journal Entry Voucher of a check event (TOR 15.8, 15.10). When a check is tagged stale or lost, or asked to be
 * cancelled, returned or voided, its JEV is generated at once and held, unposted, with the tagging's approval
 * ({@code CHK_STALE} or {@code CHK_CANCEL}); the approver sees exactly the lines that will post. On approval those lines
 * post (the approver and the preparer named on the journal); a rejection, return or withdrawal posts nothing.
 * <ul>
 * <li>stale or lost (GAM: the check's amount returns to the bank against a liability): Dr cash in bank / Cr the account
 * PCSO's posting rule CHECK / STALE names (with the payee as supplier subledger when it is a control account);</li>
 * <li>cancelled, returned or void (spoiled) after issue: the check's own entry reversed, Dr cash in bank / Cr the
 * voucher's payable (the payable is reinstated and the voucher can be paid again).</li>
 * </ul>
 */
@Service
class CheckJournalVouchers {

    static final String MODULE = CheckService.MODULE;

    record JevLine(int lineNo, String accountCode, String accountName, String fundCode, UUID orgUnitId, String orgUnitName, BigDecimal debit,
            BigDecimal credit, String description, String subledgerType, String subledgerRef, String currency, BigDecimal foreignDebit,
            BigDecimal foreignCredit, BigDecimal fxRate) {
    }

    record Jev(UUID id, UUID checkId, String checkNo, String bankAccountCode, String payee, String event, String status, String description,
            BigDecimal total, String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason, LocalDate postingDate,
            UUID journalId, String journalNo, List<JevLine> lines) {
    }

    private final JdbcClient jdbc;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final ChartApi chart;
    private final BankAccountDirectory banks;
    private final DisbursementApi vouchers;
    private final OrgDirectory org;
    private final UserDirectory users;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CheckJournalVouchers(JdbcClient jdbc, PostingApi posting, AccountDetermination rules, ChartApi chart, BankAccountDirectory banks,
            DisbursementApi vouchers, OrgDirectory org, UserDirectory users, AccessGuard access, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.posting = posting;
        this.rules = rules;
        this.chart = chart;
        this.banks = banks;
        this.vouchers = vouchers;
        this.org = org;
        this.users = users;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    /** The JEV event of a check cancellation kind: SPOILED is the check voided. */
    static String eventOfCancelKind(String kind) {
        return kind == null || "CANCELLED".equals(kind) ? "CANCELLED" : "SPOILED".equals(kind) ? "VOID" : kind;
    }

    static boolean reversal(String event) {
        return !"STALE".equals(event) && !"LOST".equals(event);
    }

    /**
     * Generates and holds the JEV of a check just tagged (in the tagging's transaction), prepared by {@code preparedBy}.
     * {@code event}: STALE, LOST, CANCELLED, RETURNED, VOID or VOIDED (a released check voided, increment 110).
     */
    Jev generate(Check c, String event, String reason, long preparedBy) {
        var bank = banks.findById(c.getBankAccountId()).orElseThrow();
        var today = clock.today();
        List<PostingApi.Line> lines;
        UUID reverses = null;
        String text;
        if (reversal(event)) {
            reverses = c.getJournalId();
            text = switch (event) {
                case "VOID" -> "Void check ";
                case "VOIDED" -> "Voided released check (returned uncashed) ";
                case "RETURNED" -> "Returned check ";
                default -> "Cancelled check ";
            } + c.getCheckNo() + " (" + bank.code() + ") · " + c.getPayeeName() + ": " + reason;
            lines = reversedLines(c.getJournalId());
        } else {
            text = ("LOST".equals(event) ? "Lost check " : "Stale check ") + c.getCheckNo() + " (" + bank.code() + ") · " + c.getPayeeName();
            lines = staleLines(c, bank, text, today);
        }
        var id = UUID.randomUUID();
        var total = lines.stream().map(l -> l.debit() == null ? BigDecimal.ZERO : l.debit()).reduce(BigDecimal.ZERO, BigDecimal::add);
        jdbc.sql("""
                INSERT INTO chk.check_jev (public_id, check_id, event, status, description, total, reverses_journal_id, prepared_by, prepared_at)
                VALUES (:id, :c, :e, 'PENDING', :d, :t, :r, :by, :at)""").param("id", id).param("c", c.getId()).param("e", event)
                .param("d", abbreviate(text, 1000)).param("t", total).param("r", text(reverses == null ? null : reverses.toString()))
                .param("by", preparedBy).param("at", utc(clock.now())).update();
        var jevId = jdbc.sql("SELECT id FROM chk.check_jev WHERE public_id = :id").param("id", id).query(Long.class).single();
        int n = 0;
        for (var l : lines) {
            n++;
            var f = l.foreign();
            jdbc.sql("""
                    INSERT INTO chk.check_jev_line (jev_id, line_no, account_code, fund_code, org_unit_id, debit, credit, description, subledger_type,
                                                    subledger_ref, currency_code, fc_debit, fc_credit, fx_rate)
                    VALUES (:j, :n, :a, :f, :u, :dr, :cr, :d, :st, :sr, :cur, :fd, :fc, :fx)""").param("j", jevId).param("n", n)
                    .param("a", l.accountCode()).param("f", l.fundCode()).param("u", l.orgUnitId())
                    .param("dr", dec(l.debit())).param("cr", dec(l.credit())).param("d", text(abbreviate(l.description(), 1000)))
                    .param("st", text(l.subledgerType())).param("sr", text(l.subledgerRef())).param("cur", text(f == null ? null : f.currency()))
                    .param("fd", dec(f == null ? null : f.debit())).param("fc", dec(f == null ? null : f.credit()))
                    .param("fx", dec(f == null ? null : f.rate())).update();
        }
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_JEV_GENERATED").object("Check", bank.code() + ":" + c.getCheckNo())
                .after(Map.of("event", event, "total", total.toPlainString(), "lines", lines.size())).reason(reason).build());
        return find(id).orElseThrow();
    }

    /** Dr the bank (its foreign amount too) / Cr the stale-checks liability of PCSO's posting rule, with the payee when it is a control account. */
    private List<PostingApi.Line> staleLines(Check c, BankAccountDirectory.BankAccountRef bank, String text, LocalDate date) {
        var unit = org.unit(bank.orgUnitId()).orElseThrow().publicId();
        var liability = rules.account(CheckService.EVENT, "STALE", bank.fundCode(), null, date);
        var control = chart.account(liability, date).map(ChartApi.AccountRef::controlAccount).orElse(false);
        var supplier = control ? vouchers.findById(c.getDvId()).map(DisbursementApi.Payable::supplierCode).orElse(null) : null;
        return List.of(
                new PostingApi.Line(bank.glAccountCode(), bank.fundCode(), unit, c.getAmount(), null, text, null, null, foreign(c, bank, true)),
                new PostingApi.Line(liability, bank.fundCode(), unit, null, c.getAmount(), text, supplier == null ? null : "SUPPLIER", supplier,
                        foreign(c, bank, false)));
    }

    private static PostingApi.Foreign foreign(Check c, BankAccountDirectory.BankAccountRef bank, boolean debit) {
        if (c.getCurrencyCode() == null || !bank.foreign()) {
            return null;
        }
        var rate = c.getAmount().divide(c.getFcAmount(), 8, java.math.RoundingMode.HALF_UP);
        return new PostingApi.Foreign(c.getCurrencyCode(), debit ? c.getFcAmount() : BigDecimal.ZERO, debit ? BigDecimal.ZERO : c.getFcAmount(), rate);
    }

    /** The posted lines of the check's journal with debit and credit swapped: what its reversal will post. */
    private List<PostingApi.Line> reversedLines(UUID journalId) {
        return jdbc.sql("""
                SELECT a.code, l.fund_code, u.public_id, l.debit, l.credit, l.description, l.subledger_type, l.subledger_ref, l.fc_currency,
                       l.fc_debit, l.fc_credit, l.fx_rate
                FROM acct.journal j JOIN acct.journal_line l ON l.journal_id = j.id JOIN acct.account a ON a.id = l.account_id
                JOIN org.org_unit u ON u.id = l.org_unit_id
                WHERE j.public_id = :j ORDER BY l.line_no""").param("j", journalId)
                .query((rs, n) -> {
                    var dr = rs.getBigDecimal(4);
                    var cr = rs.getBigDecimal(5);
                    var cur = rs.getString(9);
                    var foreign = cur == null ? null : new PostingApi.Foreign(cur.trim(), rs.getBigDecimal(11), rs.getBigDecimal(10), rs.getBigDecimal(12));
                    return new PostingApi.Line(rs.getString(1), rs.getString(2), UUID.fromString(rs.getString(3)),
                            cr.signum() > 0 ? cr : null, dr.signum() > 0 ? dr : null, rs.getString(6), rs.getString(7), rs.getString(8), foreign);
                }).list();
    }

    /**
     * The tagging was approved: posts the check's held JEV (generating it first for a check tagged before JEVs were held)
     * and returns the posted journal. A stale or lost check's lines post as generated; a cancellation, return or void posts
     * the reversal of the check's journal, whose lines are the ones generated.
     */
    UUID post(Check c, WorkflowEvents.InstanceCompleted e, String event, String reason) {
        var bank = banks.findById(c.getBankAccountId()).orElseThrow();
        var jev = pendingOf(c.getId()).orElseGet(() -> generate(c, event, reason, e.initiatorUserId()));
        var today = clock.today();
        PostingApi.Posted posted;
        if (reversal(jev.event())) {
            posted = posting.reverse(c.getJournalId(), today, jev.description(), MODULE);
        } else {
            var lines = jev.lines().stream().map(l -> new PostingApi.Line(l.accountCode(), l.fundCode(), l.orgUnitId(), l.debit(), l.credit(),
                    l.description(), l.subledgerType(), l.subledgerRef(), l.currency() == null ? null
                            : new PostingApi.Foreign(l.currency(), l.foreignDebit(), l.foreignCredit(), l.fxRate()))).toList();
            posted = posting.post(new PostingApi.PostingRequest(MODULE, "CHECK", bank.code() + ":" + c.getCheckNo(), jev.event(),
                    "check-stale:" + c.getPublicId(), today, today, false, jev.description(), lines)
                    .approvedBy(e.initiatorUserId(), jev.preparedAt(), e.actorUserId(), clock.now()));
        }
        jdbc.sql("""
                UPDATE chk.check_jev SET status = 'POSTED', decided_by = :by, decided_at = :at, decision_reason = :r, posting_date = :d,
                       journal_id = :j, journal_no = :no WHERE public_id = :id AND status = 'PENDING'""")
                .param("by", e.actorUserId()).param("at", utc(clock.now())).param("r", text(abbreviate(e.reason(), 1000))).param("d", today)
                .param("j", posted.journalId()).param("no", text(posted.journalNo())).param("id", jev.id()).update();
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_JEV_POSTED").object("Check", bank.code() + ":" + c.getCheckNo())
                .transactionRef(posted.journalNo()).after(Map.of("event", jev.event(), "total", jev.total().toPlainString())).build());
        return posted.journalId();
    }

    /** The tagging was refused, returned or withdrawn: its JEV is closed and nothing posts. */
    void closed(Check c, WorkflowEvents.InstanceCompleted e) {
        var status = switch (e.outcome()) {
            case REJECTED -> "REJECTED";
            case RETURNED -> "RETURNED";
            default -> "WITHDRAWN";
        };
        Long by = "WITHDRAWN".equals(status) ? null : e.actorUserId();
        jdbc.sql("""
                UPDATE chk.check_jev SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r
                WHERE check_id = :c AND status = 'PENDING'""").param("s", status)
                .param("by", new SqlParameterValue(Types.BIGINT, by)).param("at", utc(clock.now()))
                .param("r", text(abbreviate(e.reason(), 1000))).param("c", c.getId()).update();
    }

    // --- queries ---

    private Optional<Jev> pendingOf(long checkId) {
        return jdbc.sql("SELECT public_id FROM chk.check_jev WHERE check_id = :c AND status = 'PENDING'").param("c", checkId).query(UUID.class)
                .optional().flatMap(this::find);
    }

    Optional<Jev> find(UUID id) {
        return list("j.public_id = :id", Map.of("id", id)).stream().findFirst();
    }

    /** The JEVs of a check, oldest first. */
    @Transactional(readOnly = true)
    public List<Jev> ofCheck(UUID checkId) {
        access.requireAny(CheckService.READ);
        var bankId = jdbc.sql("SELECT bank_account_id FROM chk.[check] WHERE public_id = :c").param("c", checkId).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Check"));
        var bank = banks.findById(bankId).orElseThrow(() -> new Errors.NotFound("Check"));
        access.requireRecord(CheckService.READ, bank.orgUnitId(), bank.fundCode(), "Check"); // Inc 164
        return list("c.public_id = :c", Map.of("c", checkId));
    }

    /** The JEVs of a status (PENDING: held for approval), or all, generated in a period. */
    @Transactional(readOnly = true)
    public List<Jev> search(String status, LocalDate from, LocalDate to) {
        var inScope = BankAccountDirectory.inScope(access.requireAny(CheckService.READ), "c.bank_account_id", "jv"); // Inc 164
        var f = from == null ? LocalDate.of(2000, 1, 1) : from;
        var t = to == null ? LocalDate.of(2200, 1, 1) : to;
        var params = new java.util.HashMap<String, Object>(inScope.params());
        params.put("s", new SqlParameterValue(Types.NVARCHAR, status == null || status.isBlank() ? null : status.trim()));
        params.put("f", utc(f));
        params.put("t", utc(t.plusDays(1)));
        return list("(:s IS NULL OR j.status = :s) AND j.prepared_at >= :f AND j.prepared_at < :t AND " + inScope.sql(), params);
    }

    private List<Jev> list(String where, Map<String, ?> params) {
        record Head(long id, UUID publicId, UUID checkId, String checkNo, long bankId, String payee, String event, String status, String description,
                BigDecimal total, long preparedBy, Instant preparedAt, Long decidedBy, Instant decidedAt, String reason, LocalDate postingDate,
                UUID journalId, String journalNo) {
        }
        var heads = jdbc.sql("""
                SELECT j.id, j.public_id, c.public_id, c.check_no, c.bank_account_id, c.payee_name, j.event, j.status, j.description, j.total,
                       j.prepared_by, j.prepared_at, j.decided_by, j.decided_at, j.decision_reason, j.posting_date, j.journal_id, j.journal_no
                FROM chk.check_jev j JOIN chk.[check] c ON c.id = j.check_id WHERE %s ORDER BY j.prepared_at DESC, j.id DESC""".formatted(where))
                .params(params).query((rs, n) -> new Head(rs.getLong(1), UUID.fromString(rs.getString(2)), UUID.fromString(rs.getString(3)), rs.getString(4),
                        rs.getLong(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getBigDecimal(10), rs.getLong(11),
                        instant(rs.getObject(12, LocalDateTime.class)), rs.getObject(13, Long.class), instant(rs.getObject(14, LocalDateTime.class)),
                        rs.getString(15), rs.getObject(16, LocalDate.class), rs.getString(17) == null ? null : UUID.fromString(rs.getString(17)),
                        rs.getString(18))).list();
        var out = new ArrayList<Jev>();
        var today = clock.today();
        for (var h : heads) {
            var lines = jdbc.sql("""
                    SELECT line_no, account_code, fund_code, org_unit_id, debit, credit, description, subledger_type, subledger_ref, currency_code,
                           fc_debit, fc_credit, fx_rate FROM chk.check_jev_line WHERE jev_id = :j ORDER BY line_no""").param("j", h.id())
                    .query((rs, n) -> {
                        var unit = UUID.fromString(rs.getString(4));
                        return new JevLine(rs.getInt(1), rs.getString(2), chart.account(rs.getString(2), today).map(ChartApi.AccountRef::name).orElse(rs.getString(2)),
                                rs.getString(3), unit, org.unitOn(unit, today).map(OrgDirectory.UnitRef::name).orElse(null), rs.getBigDecimal(5),
                                rs.getBigDecimal(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getBigDecimal(11),
                                rs.getBigDecimal(12), rs.getBigDecimal(13));
                    }).list();
            out.add(new Jev(h.publicId(), h.checkId(), h.checkNo(), banks.findById(h.bankId()).map(BankAccountDirectory.BankAccountRef::code).orElse(null),
                    h.payee(), h.event(), h.status(), h.description(), h.total(), name(h.preparedBy()), h.preparedAt(),
                    h.decidedBy() == null ? null : name(h.decidedBy()), h.decidedAt(), h.reason(), h.postingDate(), h.journalId(), h.journalNo(), lines));
        }
        return out;
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }

    // --- helpers ---

    static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    static LocalDateTime utc(LocalDate manilaDate) {
        return LocalDateTime.ofInstant(manilaDate.atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant(), ZoneOffset.UTC);
    }

    static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    static SqlParameterValue text(String s) {
        return new SqlParameterValue(Types.NVARCHAR, s);
    }

    static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, v);
    }

    static String abbreviate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    static String required(String s, String what) {
        if (s == null || s.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", what + " is required");
        }
        return s.trim();
    }
}
