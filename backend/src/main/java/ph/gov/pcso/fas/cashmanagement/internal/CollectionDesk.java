package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The cashier's counter and the deposit of collections (TOR 10.2.1, 10.2.2, 10.2.4, 10.2.6, 10.2.7, 10.2.9):
 * <ul>
 * <li>the cashier's session: opened with the change fund, or by the first receipt of the day, and closed with a cash
 * count by denomination against the cash the cashier should hold; a shortage or overage needs an explanation and is
 * then recorded as a cash variance (Dishonored checks and cash counts);</li>
 * <li>cash tendered and change given on each receipt;</li>
 * <li>every receipt listed with the bank account its collection is assigned to for deposit; a reassignment before the
 * deposit needs a reason, and each assignment is kept;</li>
 * <li>the deposit slip's cash by denomination, the bank's validation of the slip, and deposits in transit;</li>
 * <li>the summary of collections and deposits per fund, by nature of collection and by type (cash, check).</li>
 * </ul>
 * The receipts and deposits themselves are {@link CollectionService}'s; this class keeps what is around them.
 */
@Service
class CollectionDesk {

    static final String MODULE = CollectionService.MODULE;
    /** Peso bills and coins in circulation (BSP New Generation Currency; the 20-peso bill and coin count together). */
    static final List<BigDecimal> DENOMINATIONS = List.of(new BigDecimal("1000"), new BigDecimal("500"), new BigDecimal("200"), new BigDecimal("100"),
            new BigDecimal("50"), new BigDecimal("20"), new BigDecimal("10"), new BigDecimal("5"), new BigDecimal("1"), new BigDecimal("0.25"),
            new BigDecimal("0.05"), new BigDecimal("0.01"));

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final OrgDirectory org;
    private final ReportingDimensions dimensions;
    private final ph.gov.pcso.fas.workflow.WorkflowApi workflow;
    private final ph.gov.pcso.fas.accounting.PostingApi posting;
    private final ph.gov.pcso.fas.accounting.AccountDetermination rules;
    private final CashVarianceRepository variances;

    /** The supervisor's approval of a closing count's shortage or overage before it is posted (TOR 10.2.4). */
    static final String VARIANCE_WORKFLOW = "CASH_COUNT_VARIANCE";

    CollectionDesk(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, OrgDirectory org,
            ReportingDimensions dimensions, ph.gov.pcso.fas.workflow.WorkflowApi workflow, ph.gov.pcso.fas.accounting.PostingApi posting,
            ph.gov.pcso.fas.accounting.AccountDetermination rules, CashVarianceRepository variances) {
        this.workflow = workflow;
        this.posting = posting;
        this.rules = rules;
        this.variances = variances;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.org = org;
        this.dimensions = dimensions;
    }

    /** Pieces of one peso denomination. */
    record Pieces(BigDecimal denomination, int pieces) {
    }

    record CountLine(BigDecimal denomination, int pieces, BigDecimal amount) {
    }

    record SessionReceipt(UUID id, String receiptNo, LocalDate receiptDate, String payorName, BigDecimal cash, BigDecimal check,
            BigDecimal cashTendered, BigDecimal changeGiven, String status, String depositNo) {
    }

    /**
     * A cashier's session. {@code cashOnHand}: the cash the cashier should hold now (the change fund plus the cash of
     * the session's receipts not yet deposited); at closing it is kept as {@code expectedCash}.
     */
    record SessionView(UUID id, String cashierName, LocalDate sessionDate, BigDecimal openingFloat, String openedHow, Instant openedAt, String status,
            Instant closedAt, int receiptCount, BigDecimal cashCollected, BigDecimal checkCollected, BigDecimal cashDeposited, BigDecimal cashOnHand,
            BigDecimal checksOnHand, int checksOnHandCount, BigDecimal expectedCash, BigDecimal countedCash, BigDecimal variance, String explanation,
            List<CountLine> counts, List<SessionReceipt> receipts, String varianceStatus, String varianceFundCode, String varianceJournalNo) {
    }

    record CurrentSession(SessionView session, List<BigDecimal> denominations) {
    }

    // --- sessions (TOR 10.2.4) ---

    @Transactional(readOnly = true)
    public CurrentSession current() {
        access.requireAny(CollectionService.ISSUE_RECEIPT); // the cashier's own session
        var id = jdbc.sql("SELECT id FROM cash.cashier_session WHERE cashier_id = :u AND status = 'OPEN'").param("u", currentUser.requireId())
                .query(Long.class).optional();
        return new CurrentSession(id.map(this::session).orElse(null), DENOMINATIONS);
    }

    @Transactional
    public SessionView open(BigDecimal openingFloat) {
        access.requireAny(CollectionService.ISSUE_RECEIPT); // the cashier's own session
        var f = openingFloat == null ? BigDecimal.ZERO : openingFloat;
        if (f.signum() < 0 || f.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "The change fund is zero or a positive amount in centavos");
        }
        var cashier = currentUser.requireId();
        var open = openSession(cashier, true);
        if (open.isPresent()) {
            throw new Errors.Conflict("SESSION_OPEN", "Your session of " + open.get().date() + " is still open; close it with a cash count first");
        }
        var id = insertSession(cashier, f, "MANUAL");
        audit.record(AuditEntry.of(MODULE, "collections", "CASHIER_SESSION_OPENED").object("CashierSession", publicId(id))
                .after(Map.of("openingFloat", f.toPlainString())).build());
        return session(id);
    }

    /**
     * Closes the cashier's own session with the cash count. The variance is the count less the cash the cashier should
     * hold; a shortage or overage needs an explanation and is recorded as a cash variance by the one who keeps them.
     */
    @Transactional
    public SessionView close(UUID sessionId, List<Pieces> counts, String explanation) {
        access.requireAny(CollectionService.ISSUE_RECEIPT); // only the cashier's own session closes (checked below)
        var s = jdbc.sql("SELECT id, cashier_id, status, session_date, opening_float FROM cash.cashier_session WITH (UPDLOCK, ROWLOCK) WHERE public_id = :p")
                .param("p", sessionId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getObject(4, LocalDate.class),
                        rs.getBigDecimal(5)}).optional().orElseThrow(() -> new Errors.NotFound("Cashier session"));
        long id = (Long) s[0];
        if ((Long) s[1] != currentUser.requireId()) {
            throw new Errors.RuleViolation("NOT_YOUR_SESSION", "Only the cashier who holds the cash closes the session and counts it");
        }
        if (!"OPEN".equals(s[2])) {
            throw new Errors.Conflict("SESSION_CLOSED", "The session is already closed");
        }
        var problems = new ArrayList<DomainException.Violation>();
        var lines = pieces(counts, "counts", problems, true);
        var counted = lines.stream().map(CountLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var figures = figures(id);
        var expected = ((BigDecimal) s[4]).add(figures.cashOnHand());
        var variance = counted.subtract(expected);
        var why = explanation == null || explanation.isBlank() ? null : explanation.trim();
        if (variance.signum() != 0 && why == null) {
            problems.add(new DomainException.Violation("explanation", "EXPLANATION_REQUIRED", "The count is " + (variance.signum() < 0 ? "short" : "over")
                    + " by " + variance.abs().toPlainString() + "; explain the " + (variance.signum() < 0 ? "shortage" : "overage")));
        }
        if (why != null && why.length() > 1000) {
            problems.add(new DomainException.Violation("explanation", "TOO_LONG", "Keep the explanation within 1,000 characters"));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_CASH_COUNT", "The cash count has errors", problems);
        }
        for (var l : lines) {
            jdbc.sql("INSERT INTO cash.cashier_session_count (session_id, denomination, pieces) VALUES (:s, :d, :p)").param("s", id)
                    .param("d", dec(l.denomination())).param("p", l.pieces()).update();
        }
        // the variance's accounting is set in the closing update itself: a closed count is kept (trigger 52861)
        var where = variance.signum() == 0 ? null : varianceCharge(id);
        jdbc.sql("""
                UPDATE cash.cashier_session SET status = 'CLOSED', closed_at = :now, expected_cash = :e, counted_cash = :c, variance = :v,
                  checks_on_hand = :ch, check_count = :n, explanation = :x, variance_status = :vs, variance_fund_code = :vf, variance_org_unit_id = :vu
                WHERE id = :id""")
                .param("now", java.sql.Timestamp.from(clock.now())).param("e", dec(expected)).param("c", dec(counted)).param("v", dec(variance))
                .param("ch", dec(figures.checksOnHand())).param("n", figures.checksOnHandCount()).param("x", why, Types.NVARCHAR)
                .param("vs", variance.signum() == 0 ? null : where == null ? "MANUAL" : "PENDING_APPROVAL", Types.NVARCHAR)
                .param("vf", where == null ? null : where.fund(), Types.NVARCHAR).param("vu", where == null ? null : where.unit(), Types.BIGINT)
                .param("id", id).update();
        if (where != null) {
            workflow.start(new ph.gov.pcso.fas.workflow.WorkflowApi.StartRequest(VARIANCE_WORKFLOW, sessionId.toString(), "Cash " + (variance.signum() < 0
                    ? "shortage" : "overage") + " of " + variance.abs().toPlainString() + " at the count of " + s[3], variance.abs(), "PHP", where.fund(),
                    where.unit(), java.util.Set.of(currentUser.requireId())));
        }
        var entry = AuditEntry.of(MODULE, "collections", "CASHIER_SESSION_CLOSED").object("CashierSession", sessionId)
                .after(Map.of("expected", expected.toPlainString(), "counted", counted.toPlainString(), "variance", variance.toPlainString()));
        if (variance.signum() != 0) {
            entry.severity(AuditEntry.Severity.HIGH).reason(why);
        }
        audit.record(entry.build());
        return session(id);
    }

    /**
     * A shortage or overage goes to the cashier's supervisor (holders of cash:variance:record, never the cashier) for
     * approval, charged to the fund and office of most of the session's cash. A session with no receipts has nothing to
     * place it by: it is recorded by hand under Dishonored checks and cash counts.
     */
    private record Charge(String fund, long unit) {
    }

    private Charge varianceCharge(long id) {
        return jdbc.sql("""
                SELECT TOP 1 r.fund_code, r.org_unit_id FROM cash.receipt r JOIN cash.receipt_payment p ON p.receipt_id = r.id
                WHERE r.cashier_session_id = :s AND r.status <> 'CANCELLED' GROUP BY r.fund_code, r.org_unit_id
                ORDER BY SUM(CASE WHEN p.method = 'CASH' THEN p.amount ELSE 0 END) DESC, r.fund_code""").param("s", id)
                .query((rs, n) -> new Charge(rs.getString(1), rs.getLong(2))).optional().orElse(null);
    }

    /**
     * The supervisor's decision on a count's shortage or overage. Approved: a shortage is charged to the cashier
     * (Dr the receivable PCSO maps to COLLECTION / OFFICER_SHORTAGE, e.g. Receivables-Disallowances/Charges; Cr
     * undeposited collections) and an overage is recognized (Dr undeposited collections; Cr COLLECTION / OVERAGE, e.g.
     * Miscellaneous Income), kept as a cash variance the cashier can restitute or be relieved of. Refused: nothing posts.
     */
    @Transactional
    void completeVariance(ph.gov.pcso.fas.workflow.WorkflowEvents.InstanceCompleted e) {
        var s = jdbc.sql("""
                SELECT id, cashier_id, session_date, variance, explanation, variance_fund_code, variance_org_unit_id, variance_status
                FROM cash.cashier_session WITH (UPDLOCK, ROWLOCK) WHERE public_id = :p""").param("p", UUID.fromString(e.documentRef()))
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class), rs.getBigDecimal(4), rs.getString(5),
                        rs.getString(6), rs.getLong(7), rs.getString(8)}).single();
        long id = (Long) s[0];
        if (!"PENDING_APPROVAL".equals(s[7])) {
            return;
        }
        if (e.outcome() != ph.gov.pcso.fas.workflow.WorkflowEvents.Outcome.APPROVED) {
            jdbc.sql("UPDATE cash.cashier_session SET variance_status = 'REJECTED' WHERE id = :id").param("id", id).update();
            audit.record(AuditEntry.of(MODULE, "collections", "CASH_COUNT_VARIANCE_REFUSED").object("CashierSession", e.documentRef()).reason(e.reason()).build());
            return;
        }
        var variance = (BigDecimal) s[3];
        var kind = variance.signum() < 0 ? "SHORTAGE" : "OVERAGE";
        var amount = variance.abs();
        var fund = (String) s[5];
        var date = (LocalDate) s[2];
        var today = clock.today();
        var unit = org.unit((Long) s[6]).orElseThrow();
        var officer = jdbc.sql("SELECT display_name FROM iam.fas_user WHERE id = :u").param("u", s[1]).query(String.class).single();
        var cash = rules.account(CollectionService.EVENT, CollectionService.UNDEPOSITED, fund, null, today);
        var other = rules.account(CollectionService.EVENT, kind.equals("SHORTAGE") ? "OFFICER_SHORTAGE" : "OVERAGE", fund, null, today);
        var text = "Cash " + kind.toLowerCase(java.util.Locale.ROOT) + " of " + officer + " on the closing count of " + date;
        var debit = kind.equals("SHORTAGE") ? other : cash;
        var credit = kind.equals("SHORTAGE") ? cash : other;
        var approver = e.actorUserId() == null ? currentUser.requireId() : e.actorUserId();
        var posted = posting.post(new ph.gov.pcso.fas.accounting.PostingApi.PostingRequest(MODULE, "CASH_COUNT_" + kind, officer + " " + date + " count "
                + e.documentRef().substring(0, 8), "RECORDED", "cash-count-variance:" + e.documentRef(), today, today, false, text, List.of(
                        new ph.gov.pcso.fas.accounting.PostingApi.Line(debit, fund, unit.publicId(), amount, null, text, null, null),
                        new ph.gov.pcso.fas.accounting.PostingApi.Line(credit, fund, unit.publicId(), null, amount, text, null, null))));
        var v = variances.saveAndFlush(new CashVariance(kind, (Long) s[1], fund, unit.id(), date, amount, s[4] == null ? text : (String) s[4],
                posted.journalId(), approver, clock.now()));
        jdbc.sql("UPDATE cash.cashier_session SET variance_status = 'POSTED', cash_variance_id = :v WHERE id = :id").param("v", v.getId())
                .param("id", id).update();
        audit.record(AuditEntry.of(MODULE, "collections", "CASH_" + kind + "_RECORDED").object("CashVariance", v.getPublicId().toString())
                .transactionRef(e.documentRef()).severity(AuditEntry.Severity.HIGH).after(Map.of("officer", officer, "amount", amount.toPlainString(),
                        "journal", String.valueOf(posted.journalNo()))).build());
    }

    @Transactional(readOnly = true)
    public List<SessionView> sessions(LocalDate from, LocalDate to) {
        var visible = access.requireAny(CollectionService.REPORT);
        var params = new HashMap<String, Object>();
        var inScope = sessionCondition(visible, params);
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        return jdbc.sql("SELECT s.id FROM cash.cashier_session s WHERE (s.session_date BETWEEN :f AND :t OR s.status = 'OPEN')" + inScope
                + " ORDER BY s.session_date DESC, s.id DESC")
                .params(params).param("f", f).param("t", t).query(Long.class).list().stream().limit(500).map(this::session).toList();
    }

    @Transactional(readOnly = true)
    public SessionView sessionById(UUID id) {
        var visible = access.requireAny(CollectionService.REPORT);
        var sid = jdbc.sql("SELECT id FROM cash.cashier_session WHERE public_id = :p").param("p", id).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Cashier session"));
        if (!visible.everything()) {
            var params = new HashMap<String, Object>();
            params.put("sid", sid);
            var inScope = sessionCondition(visible, params);
            if (jdbc.sql("SELECT COUNT(*) FROM cash.cashier_session s WHERE s.id = :sid" + inScope).params(params).query(Long.class).single() == 0) {
                throw access.outOfScope(CollectionService.REPORT, "Cashier session");
            }
        }
        return session(sid);
    }

    /**
     * " AND ..." on sessions aliased s (Inc 164): a branch user sees their own sessions, those whose variance is charged to
     * their offices and those with a receipt of their offices; "" for head office.
     */
    private String sessionCondition(ph.gov.pcso.fas.shared.security.DataScope visible, Map<String, Object> params) {
        if (visible.everything()) {
            return "";
        }
        var v = OfficeFilter.of(visible, "s.variance_org_unit_id", "s.variance_fund_code", "csv");
        var r = OfficeFilter.of(visible, "sr.org_unit_id", "sr.fund_code", "csr");
        params.putAll(v.params());
        params.putAll(r.params());
        params.put("csMe", currentUser.requireId());
        return " AND (s.cashier_id = :csMe OR " + v.sql() + " OR EXISTS (SELECT 1 FROM cash.receipt sr WHERE sr.cashier_session_id = s.id AND " + r.sql() + "))";
    }

    /**
     * Called as a receipt is issued: puts it in the cashier's open session (opening one with no change fund if there is
     * none) and keeps the cash tendered and the change given.
     */
    void attach(long receiptId, long cashier, BigDecimal cashPaid, BigDecimal cashTendered) {
        var session = openSession(cashier, true).map(OpenSession::id).orElseGet(() -> {
            try {
                return insertSession(cashier, BigDecimal.ZERO, "AUTO");
            } catch (DataIntegrityViolationException e) { // opened meanwhile by another receipt of the same cashier
                return openSession(cashier, true).orElseThrow().id();
            }
        });
        var tendered = cashTendered == null ? null : cashTendered;
        var change = tendered == null ? null : tendered.subtract(cashPaid);
        jdbc.sql("UPDATE cash.receipt SET cashier_session_id = :s, cash_tendered = :t, change_given = :c WHERE id = :id").param("s", session)
                .param("t", tendered == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(tendered))
                .param("c", change == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(change)).param("id", receiptId).update();
    }

    /** Problems with the cash tendered for a receipt whose cash part is {@code cashPaid}. */
    static List<DomainException.Violation> tenderProblems(BigDecimal cashTendered, BigDecimal cashPaid) {
        if (cashTendered == null) {
            return List.of();
        }
        if (cashPaid.signum() == 0) {
            return List.of(new DomainException.Violation("cashTendered", "NO_CASH_PAYMENT", "Cash tendered applies only to a payment in cash"));
        }
        if (cashTendered.stripTrailingZeros().scale() > 2 || cashTendered.compareTo(cashPaid) < 0) {
            return List.of(new DomainException.Violation("cashTendered", "TENDERED_SHORT", "The cash tendered (" + cashTendered.toPlainString()
                    + ") must cover the cash payment of " + cashPaid.toPlainString() + "; a partial payment is not accepted"));
        }
        return List.of();
    }

    private record OpenSession(long id, LocalDate date) {
    }

    private Optional<OpenSession> openSession(long cashier, boolean lock) {
        return jdbc.sql("SELECT id, session_date FROM cash.cashier_session " + (lock ? "WITH (UPDLOCK, ROWLOCK) " : "")
                + "WHERE cashier_id = :u AND status = 'OPEN'").param("u", cashier)
                .query((rs, n) -> new OpenSession(rs.getLong(1), rs.getObject(2, LocalDate.class))).optional();
    }

    private long insertSession(long cashier, BigDecimal openingFloat, String how) {
        var pid = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO cash.cashier_session (public_id, cashier_id, session_date, opening_float, opened_how, opened_at, status)
                VALUES (:p, :u, :d, :f, :h, :at, 'OPEN')""").param("p", pid).param("u", cashier).param("d", clock.today())
                .param("f", dec(openingFloat)).param("h", how).param("at", java.sql.Timestamp.from(clock.now())).update();
        return jdbc.sql("SELECT id FROM cash.cashier_session WHERE public_id = :p").param("p", pid).query(Long.class).single();
    }

    private UUID publicId(long sessionId) {
        return jdbc.sql("SELECT public_id FROM cash.cashier_session WHERE id = :id").param("id", sessionId).query(UUID.class).single();
    }

    private record Figures(int receipts, BigDecimal cash, BigDecimal check, BigDecimal cashDeposited, BigDecimal cashOnHand, BigDecimal checksOnHand,
            int checksOnHandCount) {
    }

    private Figures figures(long sessionId) {
        return jdbc.sql("""
                SELECT COUNT(DISTINCT r.id),
                  COALESCE(SUM(CASE WHEN p.method = 'CASH' THEN p.amount END), 0),
                  COALESCE(SUM(CASE WHEN p.method = 'CHECK' THEN p.amount END), 0),
                  COALESCE(SUM(CASE WHEN p.method = 'CASH' AND r.deposit_id IS NOT NULL THEN p.amount END), 0),
                  COALESCE(SUM(CASE WHEN p.method = 'CASH' AND r.deposit_id IS NULL THEN p.amount END), 0),
                  COALESCE(SUM(CASE WHEN p.method = 'CHECK' AND r.deposit_id IS NULL THEN p.amount END), 0),
                  COUNT(CASE WHEN p.method = 'CHECK' AND r.deposit_id IS NULL THEN 1 END)
                FROM cash.receipt r JOIN cash.receipt_payment p ON p.receipt_id = r.id
                WHERE r.cashier_session_id = :s AND r.status <> 'CANCELLED'""").param("s", sessionId)
                .query((rs, n) -> new Figures(rs.getInt(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
                        rs.getBigDecimal(6), rs.getInt(7))).single();
    }

    private SessionView session(long id) {
        var f = figures(id);
        var counts = jdbc.sql("SELECT denomination, pieces FROM cash.cashier_session_count WHERE session_id = :s ORDER BY denomination DESC").param("s", id)
                .query((rs, n) -> new CountLine(rs.getBigDecimal(1).stripTrailingZeros(), rs.getInt(2), rs.getBigDecimal(1).multiply(BigDecimal.valueOf(rs.getInt(2)))
                        .setScale(2, RoundingMode.HALF_UP))).list();
        var receipts = jdbc.sql("""
                SELECT r.public_id, r.receipt_no, r.receipt_date, r.payor_name,
                  (SELECT COALESCE(SUM(p.amount), 0) FROM cash.receipt_payment p WHERE p.receipt_id = r.id AND p.method = 'CASH'),
                  (SELECT COALESCE(SUM(p.amount), 0) FROM cash.receipt_payment p WHERE p.receipt_id = r.id AND p.method = 'CHECK'),
                  r.cash_tendered, r.change_given, r.status, d.deposit_no
                FROM cash.receipt r LEFT JOIN cash.deposit d ON d.id = r.deposit_id WHERE r.cashier_session_id = :s ORDER BY r.id""").param("s", id)
                .query((rs, n) -> new SessionReceipt(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getString(9), rs.getString(10))).list();
        return jdbc.sql("""
                SELECT s.public_id, u.display_name, s.session_date, s.opening_float, s.opened_how, s.opened_at, s.status, s.closed_at, s.expected_cash,
                  s.counted_cash, s.variance, s.explanation, s.checks_on_hand, s.check_count, s.variance_status, s.variance_fund_code, v.journal_id
                FROM cash.cashier_session s JOIN iam.fas_user u ON u.id = s.cashier_id LEFT JOIN cash.cash_variance v ON v.id = s.cash_variance_id
                WHERE s.id = :id""").param("id", id)
                .query((rs, n) -> {
                    var closed = "CLOSED".equals(rs.getString(7));
                    var openingFloat = rs.getBigDecimal(4);
                    return new SessionView(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), openingFloat, rs.getString(5),
                            instant(rs.getTimestamp(6)), rs.getString(7), instant(rs.getTimestamp(8)), f.receipts(), f.cash(), f.check(), f.cashDeposited(),
                            closed ? rs.getBigDecimal(9) : openingFloat.add(f.cashOnHand()), closed ? rs.getBigDecimal(13) : f.checksOnHand(),
                            closed ? rs.getInt(14) : f.checksOnHandCount(), rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getString(12),
                            counts, receipts, rs.getString(15), rs.getString(16), journalNo(rs.getObject(17, UUID.class)));
                }).single();
    }

    // --- receipts and their depository bank account (TOR 10.2.2) ---

    record ReceiptRow(UUID id, String receiptNo, LocalDate receiptDate, String opNo, String payorName, String fundCode, String orgUnitCode,
            BigDecimal cash, BigDecimal check, BigDecimal totalAmount, String status, String cashierName, UUID bankAccountId, String bankAccountCode,
            String bankName, String depositNo, LocalDate depositDate, BigDecimal cashTendered, BigDecimal changeGiven, int assignments,
            BigDecimal card, BigDecimal bankTransfer) {
    }

    record Assignment(String fromBankAccountCode, String toBankAccountCode, String reason, String assignedBy, Instant assignedAt) {
    }

    /**
     * All cash receipts of a period (TOR 10.2.2) with the bank account each is assigned to. {@code state}: UNDEPOSITED,
     * UNASSIGNED (undeposited, no bank account yet), DEPOSITED, CANCELLED (cancelled, pending cancellation or a
     * dishonored check), or empty for all.
     */
    @Transactional(readOnly = true)
    public List<ReceiptRow> receipts(LocalDate from, LocalDate to, String fund, String state, UUID bankAccountId) {
        var visible = access.requireAny(CollectionService.REPORT);
        var office = OfficeFilter.of(visible, "r.org_unit_id", "r.fund_code", "crv");
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        if (t.isBefore(f)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The from date is after the to date");
        }
        var s = state == null || state.isBlank() ? "" : state.trim().toUpperCase();
        var where = switch (s) {
            case "" -> "";
            case "UNDEPOSITED" -> " AND r.status = 'ISSUED' AND r.deposit_id IS NULL" + TO_DEPOSIT;
            case "UNASSIGNED" -> " AND r.status = 'ISSUED' AND r.deposit_id IS NULL AND r.bank_account_id IS NULL" + TO_DEPOSIT;
            case "DEPOSITED" -> " AND r.deposit_id IS NOT NULL";
            case "CANCELLED" -> " AND r.status IN ('CANCELLED', 'CANCEL_PENDING', 'DISHONORED')";
            default -> throw new Errors.RuleViolation("INVALID_STATE", "Show all, undeposited, unassigned, deposited or cancelled receipts");
        };
        return jdbc.sql(RECEIPT_ROWS + " WHERE r.receipt_date BETWEEN :f AND :t AND (:fund IS NULL OR r.fund_code = :fund)"
                + " AND (:bank IS NULL OR b.public_id = :bank) AND " + office.sql() + where + " ORDER BY r.receipt_date DESC, r.id DESC")
                .params(office.params()).param("f", f).param("t", t).param("fund", fund == null || fund.isBlank() ? null : fund.trim().toUpperCase(), Types.NVARCHAR)
                .param("bank", bankAccountId == null ? null : bankAccountId.toString(), Types.VARCHAR).query(this::receiptRow).list();
    }

    /** Receipts with cash or checks to deposit (a card or bank-transfer payment reaches the bank without a deposit slip). */
    static final String TO_DEPOSIT = " AND EXISTS (SELECT 1 FROM cash.receipt_payment q WHERE q.receipt_id = r.id AND q.method IN ('CASH', 'CHECK'))";

    private static final String RECEIPT_ROWS = """
            SELECT TOP 2000 r.public_id, r.receipt_no, r.receipt_date, o.op_no, r.payor_name, r.fund_code, r.org_unit_id,
              (SELECT COALESCE(SUM(p.amount), 0) FROM cash.receipt_payment p WHERE p.receipt_id = r.id AND p.method = 'CASH'),
              (SELECT COALESCE(SUM(p.amount), 0) FROM cash.receipt_payment p WHERE p.receipt_id = r.id AND p.method = 'CHECK'),
              r.total_amount, r.status, u.display_name, b.public_id, b.code, b.bank_name, d.deposit_no, d.deposit_date, r.cash_tendered, r.change_given,
              (SELECT COUNT(*) FROM cash.receipt_bank_assignment a WHERE a.receipt_id = r.id),
              (SELECT COALESCE(SUM(p.amount), 0) FROM cash.receipt_payment p WHERE p.receipt_id = r.id AND p.method = 'CARD'),
              (SELECT COALESCE(SUM(p.amount), 0) FROM cash.receipt_payment p WHERE p.receipt_id = r.id AND p.method = 'BANK_TRANSFER')
            FROM cash.receipt r JOIN cash.order_of_payment o ON o.id = r.op_id JOIN iam.fas_user u ON u.id = r.cashier_id
              LEFT JOIN cash.bank_account b ON b.id = r.bank_account_id LEFT JOIN cash.deposit d ON d.id = r.deposit_id""";

    private ReceiptRow receiptRow(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new ReceiptRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getString(5),
                rs.getString(6), org.unit(rs.getLong(7)).map(OrgDirectory.UnitRef::code).orElse(null), rs.getBigDecimal(8), rs.getBigDecimal(9),
                rs.getBigDecimal(10), rs.getString(11), rs.getString(12), rs.getObject(13, UUID.class), rs.getString(14), rs.getString(15), rs.getString(16),
                rs.getObject(17, LocalDate.class), rs.getBigDecimal(18), rs.getBigDecimal(19), rs.getInt(20), rs.getBigDecimal(21), rs.getBigDecimal(22));
    }

    /**
     * Assigns undeposited receipts to a bank account of their fund for deposit. Moving a receipt already assigned to
     * another account needs a reason; every assignment is kept.
     */
    @Transactional
    public List<ReceiptRow> assign(Collection<UUID> receiptIds, UUID bankAccountId, String reason) {
        access.requireAny(CollectionService.DEPOSIT);
        if (receiptIds == null || receiptIds.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the receipts to assign");
        }
        var bank = bank(bankAccountId);
        access.requireRecord(CollectionService.DEPOSIT, bank.unit(), bank.fund(), "Bank account");
        var why = reason == null || reason.isBlank() ? null : reason.trim();
        var problems = new ArrayList<DomainException.Violation>();
        var changes = new ArrayList<long[]>();
        for (var rid : new java.util.LinkedHashSet<>(receiptIds)) {
            var r = jdbc.sql("SELECT id, receipt_no, fund_code, status, deposit_id, bank_account_id, CASE WHEN EXISTS (SELECT 1 FROM cash.receipt_payment q "
                    + "WHERE q.receipt_id = r.id AND q.method IN ('CASH', 'CHECK')) THEN 1 ELSE 0 END, org_unit_id FROM cash.receipt r WITH (UPDLOCK, ROWLOCK) WHERE public_id = :p")
                    .param("p", rid).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getObject(5) == null ? null : rs.getLong(5), rs.getObject(6) == null ? null : rs.getLong(6), rs.getInt(7), rs.getLong(8)}).optional()
                    .orElseThrow(() -> new Errors.NotFound("Receipt"));
            access.requireRecord(CollectionService.DEPOSIT, (Long) r[7], (String) r[2], "Receipt");
            var no = (String) r[1];
            if ((int) r[6] == 0) {
                problems.add(new DomainException.Violation("receiptIds", "NOTHING_TO_DEPOSIT", "Receipt " + no + " was paid by card or bank transfer: "
                        + "there is no cash or check to deposit"));
                continue;
            }
            if (!"ISSUED".equals(r[3]) || r[4] != null) {
                problems.add(new DomainException.Violation("receiptIds", "NOT_UNDEPOSITED", "Receipt " + no + " is not an undeposited receipt"));
                continue;
            }
            if (!bank.fund().equals(r[2])) {
                problems.add(new DomainException.Violation("receiptIds", "FUND_MISMATCH", "Receipt " + no + " is " + r[2] + " money; bank account "
                        + bank.code() + " is for " + bank.fund()));
                continue;
            }
            var current = (Long) r[5];
            if (current != null && current == bank.id()) {
                continue;
            }
            if (current != null && why == null) {
                problems.add(new DomainException.Violation("reason", "REASON_REQUIRED", "Receipt " + no + " is assigned to another bank account; "
                        + "give the reason for moving it"));
                continue;
            }
            changes.add(new long[] {(Long) r[0], current == null ? -1 : current});
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_ASSIGNMENT", "The receipts cannot be assigned", problems);
        }
        for (var c : changes) {
            record(c[0], c[1] < 0 ? null : c[1], bank.id(), c[1] < 0 ? null : why);
        }
        return jdbc.sql(RECEIPT_ROWS + " WHERE r.public_id IN (:ids) ORDER BY r.id").param("ids", List.copyOf(receiptIds)).query(this::receiptRow).list();
    }

    @Transactional(readOnly = true)
    public List<Assignment> assignments(UUID receiptId) {
        access.requireAny(CollectionService.REPORT);
        var office = jdbc.sql("SELECT org_unit_id, fund_code FROM cash.receipt WHERE public_id = :p").param("p", receiptId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional().orElseThrow(() -> new Errors.NotFound("Receipt"));
        access.requireRecord(CollectionService.REPORT, (Long) office[0], (String) office[1], "Receipt");
        return jdbc.sql("""
                SELECT fb.code, tb.code, a.reason, u.display_name, a.assigned_at FROM cash.receipt_bank_assignment a
                  JOIN cash.receipt r ON r.id = a.receipt_id LEFT JOIN cash.bank_account fb ON fb.id = a.from_bank_account_id
                  JOIN cash.bank_account tb ON tb.id = a.to_bank_account_id JOIN iam.fas_user u ON u.id = a.assigned_by
                WHERE r.public_id = :p ORDER BY a.id""").param("p", receiptId)
                .query((rs, n) -> new Assignment(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), instant(rs.getTimestamp(5)))).list();
    }

    private void record(long receiptId, Long from, long to, String reason) {
        jdbc.sql("""
                INSERT INTO cash.receipt_bank_assignment (receipt_id, from_bank_account_id, to_bank_account_id, reason, assigned_by, assigned_at)
                VALUES (:r, :f, :t, :why, :by, :at)""").param("r", receiptId).param("f", from, Types.BIGINT).param("t", to)
                .param("why", reason, Types.NVARCHAR).param("by", currentUser.requireId()).param("at", java.sql.Timestamp.from(clock.now())).update();
        jdbc.sql("UPDATE cash.receipt SET bank_account_id = :b WHERE id = :r").param("b", to).param("r", receiptId).update();
        var no = jdbc.sql("SELECT receipt_no FROM cash.receipt WHERE id = :r").param("r", receiptId).query(String.class).single();
        var toCode = jdbc.sql("SELECT code FROM cash.bank_account WHERE id = :b").param("b", to).query(String.class).single();
        var e = AuditEntry.of(MODULE, "deposits", from == null ? "RECEIPT_BANK_ASSIGNED" : "RECEIPT_BANK_REASSIGNED").object("Receipt", no)
                .after(Map.of("bankAccount", toCode));
        if (from != null) {
            e.before(Map.of("bankAccount", jdbc.sql("SELECT code FROM cash.bank_account WHERE id = :b").param("b", from).query(String.class).single()))
                    .reason(reason).severity(AuditEntry.Severity.MEDIUM);
        }
        audit.record(e.build());
    }

    private record BankRef(long id, String code, String fund, long unit) {
    }

    private BankRef bank(UUID id) {
        if (id == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the bank account");
        }
        var b = jdbc.sql("SELECT id, code, fund_code, status, currency_code, org_unit_id FROM cash.bank_account WHERE public_id = :p").param("p", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Bank account"));
        if (!"ACTIVE".equals(b[3])) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Bank account " + b[1] + " is closed");
        }
        if (!"PHP".equals(b[4])) {
            throw new Errors.RuleViolation("FOREIGN_CURRENCY_ACCOUNT", "Collections are in pesos; choose a peso account, not " + b[1]);
        }
        return new BankRef((Long) b[0], (String) b[1], (String) b[2], (Long) b[5]);
    }

    // --- deposits (TOR 10.2.6, 10.2.7) ---

    /** Before a deposit is recorded: the receipts are not assigned to another account, and the denominations add up to the cash. */
    void beforeDeposit(long bankAccountId, Collection<Long> receiptIds, BigDecimal cash, List<Pieces> denominations) {
        var problems = new ArrayList<DomainException.Violation>();
        var elsewhere = jdbc.sql("""
                SELECT r.receipt_no + ' (' + b.code + ')' FROM cash.receipt r JOIN cash.bank_account b ON b.id = r.bank_account_id
                WHERE r.id IN (:ids) AND r.bank_account_id <> :bank ORDER BY r.receipt_no""").param("ids", List.copyOf(receiptIds)).param("bank", bankAccountId)
                .query(String.class).list();
        if (!elsewhere.isEmpty()) {
            problems.add(new DomainException.Violation("receiptIds", "ASSIGNED_ELSEWHERE", "These receipts are assigned to another bank account: "
                    + String.join(", ", elsewhere) + ". Reassign them first, with the reason"));
        }
        if (denominations != null && !denominations.isEmpty()) {
            var lines = pieces(denominations, "denominations", problems, false);
            var total = lines.stream().map(CountLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (problems.isEmpty() && total.compareTo(cash) != 0) {
                problems.add(new DomainException.Violation("denominations", "DENOMINATIONS_MISMATCH", "The bills and coins add up to "
                        + total.toPlainString() + "; the cash deposited is " + cash.toPlainString()));
            }
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_DEPOSIT", "The deposit has errors", problems);
        }
    }

    /** After a deposit is recorded: receipts not yet assigned are assigned to its account; the slip's denominations are kept. */
    void afterDeposit(long depositId, long bankAccountId, Collection<Long> receiptIds, List<Pieces> denominations) {
        for (var rid : jdbc.sql("SELECT id FROM cash.receipt WHERE id IN (:ids) AND bank_account_id IS NULL ORDER BY id").param("ids", List.copyOf(receiptIds))
                .query(Long.class).list()) {
            record(rid, null, bankAccountId, null);
        }
        if (denominations != null) {
            for (var p : denominations) {
                if (p.pieces() > 0) {
                    jdbc.sql("INSERT INTO cash.deposit_denomination (deposit_id, denomination, pieces) VALUES (:d, :v, :p)").param("d", depositId)
                            .param("v", dec(p.denomination())).param("p", p.pieces()).update();
                }
            }
        }
    }

    record DepositRow(UUID id, String depositNo, LocalDate depositDate, UUID bankAccountId, String bankAccountCode, String bankName, String accountName,
            String fundCode, BigDecimal totalCash, BigDecimal totalCheck, BigDecimal totalAmount, int receipts, String depositedBy, String validationRef,
            LocalDate validatedOn, LocalDate clearedOn, boolean inTransit) {
    }

    /**
     * Deposits of a period. {@code state}: IN_TRANSIT (not yet credited on a bank statement), UNVALIDATED (no bank
     * validation recorded), CLEARED, or empty for all.
     */
    @Transactional(readOnly = true)
    public List<DepositRow> deposits(LocalDate from, LocalDate to, String state, UUID bankAccountId) {
        var visible = access.requireAny(CollectionService.REPORT);
        var office = OfficeFilter.of(visible, "b.org_unit_id", "b.fund_code", "cdr"); // a deposit is placed by its bank account
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        var s = state == null || state.isBlank() ? "" : state.trim().toUpperCase();
        var where = switch (s) {
            case "" -> "";
            case "IN_TRANSIT" -> " AND d.cleared_on IS NULL";
            case "UNVALIDATED" -> " AND d.validation_ref IS NULL";
            case "CLEARED" -> " AND d.cleared_on IS NOT NULL";
            default -> throw new Errors.RuleViolation("INVALID_STATE", "Show all, in-transit, unvalidated or cleared deposits");
        };
        return jdbc.sql(DEPOSIT_ROWS + " WHERE d.deposit_date BETWEEN :f AND :t AND (:bank IS NULL OR b.public_id = :bank) AND " + office.sql() + where
                + " ORDER BY d.deposit_date DESC, d.id DESC").params(office.params()).param("f", f).param("t", t)
                .param("bank", bankAccountId == null ? null : bankAccountId.toString(), Types.VARCHAR).query(this::depositRow).list();
    }

    private static final String DEPOSIT_ROWS = """
            SELECT TOP 2000 d.public_id, d.deposit_no, d.deposit_date, b.public_id, b.code, b.bank_name, b.account_name, d.fund_code, d.total_cash,
              d.total_check, d.total_amount, (SELECT COUNT(*) FROM cash.receipt r WHERE r.deposit_id = d.id), u.display_name, d.validation_ref,
              d.validated_on, d.cleared_on
            FROM cash.deposit d JOIN cash.bank_account b ON b.id = d.bank_account_id JOIN iam.fas_user u ON u.id = d.created_by""";

    private DepositRow depositRow(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        var cleared = rs.getObject(16, LocalDate.class);
        return new DepositRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8), rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getInt(12),
                rs.getString(13), rs.getString(14), rs.getObject(15, LocalDate.class), cleared, cleared == null);
    }

    /** Records the bank's validation of a deposit slip: its machine validation or transaction reference and the date stamped. */
    @Transactional
    public DepositRow validate(UUID depositId, String reference, LocalDate validatedOn) {
        access.requireAny(CollectionService.DEPOSIT);
        var ref = reference == null ? null : reference.trim();
        if (ref == null || ref.isEmpty() || ref.length() > 60) {
            throw new Errors.RuleViolation("REFERENCE_REQUIRED", "Give the bank's validation reference (up to 60 characters)");
        }
        var d = jdbc.sql("""
                SELECT d.id, d.deposit_no, d.deposit_date, d.validation_ref, b.org_unit_id, b.fund_code
                FROM cash.deposit d WITH (UPDLOCK, ROWLOCK) JOIN cash.bank_account b ON b.id = d.bank_account_id WHERE d.public_id = :p""").param("p", depositId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getLong(5),
                        rs.getString(6)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Deposit"));
        access.requireRecord(CollectionService.DEPOSIT, (Long) d[4], (String) d[5], "Deposit");
        if (d[3] != null) {
            throw new Errors.Conflict("DEPOSIT_VALIDATED", "Deposit " + d[1] + " was already validated by the bank (" + d[3] + ")");
        }
        var on = validatedOn == null ? clock.today() : validatedOn;
        if (on.isBefore((LocalDate) d[2]) || on.isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The bank validates the slip on or after the deposit date (" + d[2] + ") and not in the future");
        }
        jdbc.sql("UPDATE cash.deposit SET validation_ref = :r, validated_on = :on, validated_by = :by, validated_at = :at WHERE id = :id").param("r", ref)
                .param("on", on).param("by", currentUser.requireId()).param("at", java.sql.Timestamp.from(clock.now())).param("id", d[0]).update();
        audit.record(AuditEntry.of(MODULE, "deposits", "DEPOSIT_VALIDATED").object("Deposit", d[1]).after(Map.of("validationRef", ref, "validatedOn",
                on.toString())).build());
        return jdbc.sql(DEPOSIT_ROWS + " WHERE d.id = :id").param("id", d[0]).query(this::depositRow).single();
    }

    record SlipCheck(String checkNo, String checkBank, LocalDate checkDate, BigDecimal amount, String receiptNo, String payorName) {
    }

    record SlipReceipt(String receiptNo, LocalDate receiptDate, String payorName, BigDecimal cash, BigDecimal check, BigDecimal amount) {
    }

    /** What the deposit slip shows (TOR 10.2.6, 10.2.7), in the order the bank's slip asks for it. */
    record DepositSlip(UUID id, String depositNo, LocalDate depositDate, String bankName, String branch, String accountName, String accountNumber,
            String accountType, String fundCode, List<CountLine> cash, List<SlipCheck> checks, List<SlipReceipt> receipts, BigDecimal totalCash,
            BigDecimal totalCheck, BigDecimal totalAmount, String depositedBy, String validationRef, LocalDate validatedOn, LocalDate clearedOn) {
    }

    /**
     * The deposit slip. The full account number is shown to whoever makes deposits (they write it on the bank's slip)
     * or may unmask account numbers; others see it masked.
     */
    @Transactional(readOnly = true)
    public DepositSlip slip(UUID depositId) {
        access.requireAny(CollectionService.REPORT);
        var dep = jdbc.sql("""
                SELECT d.id, b.org_unit_id, b.fund_code FROM cash.deposit d JOIN cash.bank_account b ON b.id = d.bank_account_id WHERE d.public_id = :p""")
                .param("p", depositId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Deposit"));
        access.requireRecord(CollectionService.REPORT, (Long) dep[1], (String) dep[2], "Deposit");
        var id = (Long) dep[0];
        // the account's own office may deposit to it or unmask it (Inc 164)
        var account = AccessGuard.Scope.of((Long) dep[1], (String) dep[2]);
        var full = access.can(CollectionService.DEPOSIT, account) || access.can(PcsoBankAccountReveal.UNMASK, account);
        var cash = jdbc.sql("SELECT denomination, pieces FROM cash.deposit_denomination WHERE deposit_id = :d ORDER BY denomination DESC").param("d", id)
                .query((rs, n) -> new CountLine(rs.getBigDecimal(1).stripTrailingZeros(), rs.getInt(2), rs.getBigDecimal(1).multiply(BigDecimal.valueOf(rs.getInt(2)))
                        .setScale(2, RoundingMode.HALF_UP))).list();
        var checks = jdbc.sql("""
                SELECT p.check_no, p.check_bank, p.check_date, p.amount, r.receipt_no, r.payor_name FROM cash.receipt_payment p
                  JOIN cash.receipt r ON r.id = p.receipt_id WHERE r.deposit_id = :d AND p.method = 'CHECK' ORDER BY r.receipt_no, p.id""").param("d", id)
                .query((rs, n) -> new SlipCheck(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getBigDecimal(4), rs.getString(5),
                        rs.getString(6))).list();
        var receipts = jdbc.sql("""
                SELECT r.receipt_no, r.receipt_date, r.payor_name,
                  (SELECT COALESCE(SUM(p.amount), 0) FROM cash.receipt_payment p WHERE p.receipt_id = r.id AND p.method = 'CASH'),
                  (SELECT COALESCE(SUM(p.amount), 0) FROM cash.receipt_payment p WHERE p.receipt_id = r.id AND p.method = 'CHECK'), r.total_amount
                FROM cash.receipt r WHERE r.deposit_id = :d ORDER BY r.receipt_no""").param("d", id)
                .query((rs, n) -> new SlipReceipt(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
                        rs.getBigDecimal(6))).list();
        return jdbc.sql("""
                SELECT d.public_id, d.deposit_no, d.deposit_date, b.bank_name, b.branch, b.account_name, b.account_number, b.account_type, d.fund_code,
                  d.total_cash, d.total_check, d.total_amount, u.display_name, d.validation_ref, d.validated_on, d.cleared_on
                FROM cash.deposit d JOIN cash.bank_account b ON b.id = d.bank_account_id JOIN iam.fas_user u ON u.id = d.created_by WHERE d.id = :d""")
                .param("d", id).query((rs, n) -> new DepositSlip(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getString(5), rs.getString(6), full ? rs.getString(7) : mask(rs.getString(7)), rs.getString(8), rs.getString(9), cash, checks, receipts,
                        rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getBigDecimal(12), rs.getString(13), rs.getString(14), rs.getObject(15, LocalDate.class),
                        rs.getObject(16, LocalDate.class))).single();
    }

    static String mask(String number) {
        return number.length() <= 4 ? "****" : "*".repeat(Math.min(8, number.length() - 4)) + number.substring(number.length() - 4);
    }

    // --- summary (TOR 10.2.9) ---

    /**
     * {@code card} and {@code bankTransfer}: collected by card and by transfer (CL-021 demo), which reach the bank without
     * a deposit slip; {@code cardUnsettledAtEnd}: card payments the acquiring bank had not yet settled at the end.
     */
    record FundSummary(String fundCode, int receipts, BigDecimal cash, BigDecimal check, BigDecimal collected, BigDecimal depositedCash,
            BigDecimal depositedCheck, BigDecimal deposited, BigDecimal undepositedAtEnd, BigDecimal card, BigDecimal bankTransfer,
            BigDecimal cardUnsettledAtEnd) {
    }

    record NatureSummary(String fundCode, String nature, int receipts, BigDecimal amount) {
    }

    record TypeSummary(String fundCode, String type, int payments, BigDecimal amount) {
    }

    record BankSummary(String fundCode, String bankAccountCode, String bankName, int deposits, BigDecimal amount, BigDecimal inTransit) {
    }

    record Summary(LocalDate from, LocalDate to, String coverage, List<FundSummary> funds, FundSummary total, List<NatureSummary> natures,
            List<TypeSummary> types, List<BankSummary> banks) {
    }

    /**
     * Collections and deposits of a period summarized per fund (operating, charity, prize), by nature of collection and
     * by type (cash, check), with the deposits per bank account and what was still undeposited at the end of the period.
     * Cancelled receipts are left out; a receipt whose check was later dishonored stays in, as on the RCD.
     */
    @Transactional(readOnly = true)
    public Summary summary(LocalDate from, LocalDate to, ReportingDimensions.By by) {
        var visible = access.requireAny(CollectionService.REPORT);
        var rf = OfficeFilter.of(visible, "r.org_unit_id", "r.fund_code", "csr");
        var bf = OfficeFilter.of(visible, "b.org_unit_id", "b.fund_code", "csb");
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        var filter = dimensions.filter(by, to);
        var natures = jdbc.sql("""
                SELECT r.fund_code, l.nature, COUNT(DISTINCT r.id), SUM(l.amount) FROM cash.receipt r JOIN cash.order_of_payment_line l ON l.op_id = r.op_id
                WHERE r.receipt_date BETWEEN :f AND :t AND r.status <> 'CANCELLED' AND (:all = 1 OR r.org_unit_id IN (:units)) AND\s""" + rf.sql() + """
                GROUP BY r.fund_code, l.nature ORDER BY r.fund_code, l.nature""").params(rf.params()).param("f", from).param("t", to).param("all", filter.sqlAll())
                .param("units", filter.sqlUnits()).query((rs, n) -> new NatureSummary(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getBigDecimal(4))).list();
        var types = jdbc.sql("""
                SELECT r.fund_code, p.method, COUNT(*), SUM(p.amount) FROM cash.receipt r JOIN cash.receipt_payment p ON p.receipt_id = r.id
                WHERE r.receipt_date BETWEEN :f AND :t AND r.status <> 'CANCELLED' AND (:all = 1 OR r.org_unit_id IN (:units)) AND\s""" + rf.sql() + """
                GROUP BY r.fund_code, p.method ORDER BY r.fund_code, p.method""").params(rf.params()).param("f", from).param("t", to).param("all", filter.sqlAll())
                .param("units", filter.sqlUnits()).query((rs, n) -> new TypeSummary(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getBigDecimal(4))).list();
        var counts = new HashMap<String, Integer>();
        jdbc.sql("""
                SELECT r.fund_code, COUNT(*) FROM cash.receipt r WHERE r.receipt_date BETWEEN :f AND :t AND r.status <> 'CANCELLED'
                  AND (:all = 1 OR r.org_unit_id IN (:units)) AND\s""" + rf.sql() + " GROUP BY r.fund_code").params(rf.params()).param("f", from).param("t", to).param("all", filter.sqlAll())
                .param("units", filter.sqlUnits()).query((rs, n) -> counts.put(rs.getString(1), rs.getInt(2))).list();
        var banks = jdbc.sql("""
                SELECT d.fund_code, b.code, b.bank_name, COUNT(*), SUM(d.total_amount), SUM(d.total_cash), SUM(d.total_check),
                  SUM(CASE WHEN d.cleared_on IS NULL OR d.cleared_on > :t THEN d.total_amount ELSE 0 END)
                FROM cash.deposit d JOIN cash.bank_account b ON b.id = d.bank_account_id
                WHERE d.deposit_date BETWEEN :f AND :t AND (:all = 1 OR b.org_unit_id IN (:units)) AND\s""" + bf.sql() + """
                GROUP BY d.fund_code, b.code, b.bank_name ORDER BY d.fund_code, b.code""").params(bf.params()).param("f", from).param("t", to).param("all", filter.sqlAll())
                .param("units", filter.sqlUnits()).query((rs, n) -> new Object[] {new BankSummary(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4),
                        rs.getBigDecimal(5), rs.getBigDecimal(8)), rs.getBigDecimal(6), rs.getBigDecimal(7)}).list();
        var undeposited = new HashMap<String, BigDecimal>();
        jdbc.sql("""
                SELECT r.fund_code, SUM(p.amount) FROM cash.receipt r JOIN cash.receipt_payment p ON p.receipt_id = r.id AND p.method IN ('CASH', 'CHECK')
                  LEFT JOIN cash.deposit d ON d.id = r.deposit_id
                WHERE r.receipt_date <= :t AND r.status <> 'CANCELLED' AND (d.id IS NULL OR d.deposit_date > :t) AND (:all = 1 OR r.org_unit_id IN (:units))
                  AND\s""" + rf.sql() + """
                GROUP BY r.fund_code""").params(rf.params()).param("t", to).param("all", filter.sqlAll()).param("units", filter.sqlUnits())
                .query((rs, n) -> undeposited.put(rs.getString(1), rs.getBigDecimal(2))).list();
        var unsettled = new HashMap<String, BigDecimal>();
        jdbc.sql("""
                SELECT r.fund_code, SUM(p.amount) FROM cash.receipt r JOIN cash.receipt_payment p ON p.receipt_id = r.id AND p.method = 'CARD'
                  LEFT JOIN cash.card_settlement s ON s.id = p.card_settlement_id
                WHERE r.receipt_date <= :t AND r.status <> 'CANCELLED' AND (s.id IS NULL OR s.settlement_date > :t) AND (:all = 1 OR r.org_unit_id IN (:units))
                  AND\s""" + rf.sql() + """
                GROUP BY r.fund_code""").params(rf.params()).param("t", to).param("all", filter.sqlAll()).param("units", filter.sqlUnits())
                .query((rs, n) -> unsettled.put(rs.getString(1), rs.getBigDecimal(2))).list();
        var funds = new TreeMap<String, BigDecimal[]>();
        for (var t : types) {
            var f = funds.computeIfAbsent(t.fundCode(), k -> zeros());
            var i = switch (t.type()) {
                case "CASH" -> 0;
                case "CHECK" -> 1;
                case "CARD" -> 5;
                default -> 6;
            };
            f[i] = f[i].add(t.amount());
        }
        for (var b : banks) {
            var s = (BankSummary) b[0];
            var f = funds.computeIfAbsent(s.fundCode(), k -> zeros());
            f[2] = f[2].add((BigDecimal) b[1]);
            f[3] = f[3].add((BigDecimal) b[2]);
        }
        undeposited.keySet().forEach(k -> funds.computeIfAbsent(k, x -> zeros()));
        unsettled.keySet().forEach(k -> funds.computeIfAbsent(k, x -> zeros()));
        var rows = new ArrayList<FundSummary>();
        var total = zeros();
        int receipts = 0;
        for (var e : funds.entrySet()) {
            var v = e.getValue();
            var u = undeposited.getOrDefault(e.getKey(), BigDecimal.ZERO);
            var n = counts.getOrDefault(e.getKey(), 0);
            var c = unsettled.getOrDefault(e.getKey(), BigDecimal.ZERO);
            rows.add(new FundSummary(e.getKey(), n, v[0], v[1], v[0].add(v[1]).add(v[5]).add(v[6]), v[2], v[3], v[2].add(v[3]), u, v[5], v[6], c));
            for (int i = 0; i < 7; i++) {
                total[i] = total[i].add(i == 4 ? u : v[i]);
            }
            total[7] = total[7].add(c);
            receipts += n;
        }
        return new Summary(from, to, filter.label(), rows, new FundSummary(null, receipts, total[0], total[1], total[0].add(total[1]).add(total[5]).add(total[6]),
                total[2], total[3], total[2].add(total[3]), total[4], total[5], total[6], total[7]), natures, types,
                banks.stream().map(b -> (BankSummary) b[0]).toList());
    }

    private static BigDecimal[] zeros() {
        return new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO};
    }

    // --- helpers ---

    /** Validates denomination counts; {@code zeroAllowed}: a count may list a denomination with no pieces. */
    private static List<CountLine> pieces(List<Pieces> in, String field, List<DomainException.Violation> problems, boolean zeroAllowed) {
        var out = new LinkedHashMap<BigDecimal, CountLine>();
        for (var p : in == null ? List.<Pieces>of() : in) {
            var d = p.denomination() == null ? null : DENOMINATIONS.stream().filter(x -> x.compareTo(p.denomination()) == 0).findFirst().orElse(null);
            if (d == null) {
                problems.add(new DomainException.Violation(field, "UNKNOWN_DENOMINATION", "There is no " + (p.denomination() == null ? "blank"
                        : p.denomination().toPlainString()) + "-peso bill or coin"));
                continue;
            }
            if (p.pieces() < 0 || (!zeroAllowed && p.pieces() == 0)) {
                problems.add(new DomainException.Violation(field, "INVALID_PIECES", "Give the number of " + d.toPlainString() + "-peso pieces"));
                continue;
            }
            if (out.containsKey(d)) {
                problems.add(new DomainException.Violation(field, "DUPLICATE_DENOMINATION", "The " + d.toPlainString() + "-peso pieces are listed twice"));
                continue;
            }
            if (p.pieces() > 0) {
                out.put(d, new CountLine(d, p.pieces(), d.multiply(BigDecimal.valueOf(p.pieces())).setScale(2, RoundingMode.HALF_UP)));
            }
        }
        return List.copyOf(out.values());
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v.setScale(4, RoundingMode.HALF_UP));
    }

    private String journalNo(UUID journal) {
        if (journal == null) {
            return null;
        }
        var p = posting.posted(List.of(journal)).get(journal);
        return p == null ? null : p.journalNo();
    }

    private static Instant instant(java.sql.Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
