package ph.gov.pcso.fas.revenueallocation.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.AgentDirectory;
import ph.gov.pcso.fas.accountsreceivable.ReceivablesApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Recalculation of posted revenue allocation (MP 8.1-10), only through a controlled, approved procedure. A request names
 * a game and sales date and why (e.g. PCSO approved corrected ratios effective from that date); every sales line of
 * that game and date is split again by the ratios now approved for its date, and its old and new shares are kept. A
 * person other than the requester approves it ({@value #WORKFLOW}); approval then, in one transaction:
 * <ul>
 * <li>checks nothing changed since the request and nothing was collected or written off on those receivables;</li>
 * <li>splits the agents' receivables anew (their totals stay the same);</li>
 * <li>replaces the sales lines' shares and records the ratio version they now use;</li>
 * <li>posts one journal of the differences per branch, fund and category, on the request's posting date: the
 * receivable (with the agent), the deduction, and revenue, or advance sales not yet drawn.</li>
 * </ul>
 * A posted journal is never edited; the differences journal is the reversal of the old shares and the posting of the
 * new ones, netted.
 */
@Service
class ReallocationService {

    static final String REQUEST = "rev:realloc:request";
    static final String WORKFLOW = "REV_REALLOCATION";

    private final SalesLineRepository sales;
    private final RevSettings settings;
    private final AgentDirectory agents;
    private final ReceivablesApi receivables;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;

    ReallocationService(SalesLineRepository sales, RevSettings settings, AgentDirectory agents, ReceivablesApi receivables, PostingApi posting,
            AccountDetermination rules, OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit, JdbcClient jdbc) {
        this.sales = sales;
        this.settings = settings;
        this.agents = agents;
        this.receivables = receivables;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    record RequestInput(String gameCode, LocalDate businessDate, LocalDate postingDate, String reason) {
    }

    /** One fund/category, summed over the sales lines: shares before and after. */
    record Change(String fundCode, String category, BigDecimal oldRate, BigDecimal newRate, BigDecimal oldGross, BigDecimal newGross,
            BigDecimal oldNet, BigDecimal newNet) {
    }

    /** {@code blockedAgencies}: agents with something already collected or written off on these sales; they block the request. */
    record Preview(String gameCode, LocalDate businessDate, LocalDate ruleEffectiveFrom, int lines, int changedLines, BigDecimal grossSales,
            List<Change> changes, List<String> blockedAgencies) {
    }

    record ReallocationView(UUID id, String gameCode, LocalDate businessDate, LocalDate postingDate, String reason, int lines, BigDecimal grossSales,
            String status, UUID journalId, String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason,
            List<Change> changes) {
    }

    private record Split(SalesLine line, Map<String, AllocationRules.Share> before, Map<String, AllocationRules.Share> after) {
        boolean changed() {
            if (!before.keySet().equals(after.keySet())) {
                return true;
            }
            return before.entrySet().stream().anyMatch(e -> {
                var a = after.get(e.getKey());
                var b = e.getValue();
                return a.gross().compareTo(b.gross()) != 0 || a.deduction().compareTo(b.deduction()) != 0 || a.rate().compareTo(b.rate()) != 0;
            });
        }
    }

    // --- request ---

    @Transactional
    public Preview preview(String gameCode, LocalDate businessDate) {
        access.require(REQUEST);
        var game = code(gameCode);
        var lines = sales.lockGameDate(game, date(businessDate));
        var rule = rule(game, businessDate);
        return preview(game, businessDate, rule, splits(lines, rule));
    }

    @Transactional
    public ReallocationView request(RequestInput in) {
        access.require(REQUEST);
        var game = code(in.gameCode());
        var day = date(in.businessDate());
        if (in.reason() == null || in.reason().isBlank() || in.reason().length() > 1000) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason and its authority (e.g. the approved corrected ratios), up to 1,000 characters");
        }
        var postingDate = in.postingDate() == null ? clock.today() : in.postingDate();
        if (postingDate.isBefore(day)) {
            throw new Errors.RuleViolation("POSTING_DATE", "The differences cannot be posted before the sales date " + day);
        }
        var rule = rule(game, day);
        var splits = splits(sales.lockGameDate(game, day), rule);
        var p = preview(game, day, rule, splits);
        if (!p.blockedAgencies().isEmpty()) {
            throw new Errors.RuleViolation("RECEIVABLES_SETTLED", "Collections or write-offs were already applied for "
                    + String.join(", ", p.blockedAgencies()) + "; reverse them first, then request the recalculation");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM rev.reallocation WHERE game_code = :g AND business_date = :d AND status = 'PENDING'")
                .param("g", game).param("d", day).query(Long.class).single() > 0) {
            throw new Errors.Conflict("REALLOCATION_PENDING", "A recalculation of " + game + " sales of " + day + " is already waiting for approval");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO rev.reallocation (public_id, game_code, business_date, posting_date, reason, rule_version, lines, gross_sales, status,
                                              prepared_by, prepared_at)
                VALUES (:id, :g, :d, :pd, :why, :v, :n, :gross, 'PENDING', :by, :at)""")
                .param("id", id).param("g", game).param("d", day).param("pd", postingDate).param("why", in.reason().trim())
                .param("v", rule.versionId()).param("n", p.changedLines()).param("gross", p.grossSales())
                .param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        var rid = jdbc.sql("SELECT id FROM rev.reallocation WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (var s : splits) {
            if (!s.changed()) {
                continue;
            }
            var keys = new TreeSet<String>(s.before().keySet());
            keys.addAll(s.after().keySet());
            for (var k : keys) {
                var b = s.before().get(k);
                var a = s.after().get(k);
                var i = k.indexOf('/');
                jdbc.sql("""
                        INSERT INTO rev.reallocation_line (reallocation_id, sales_line_id, fund_code, category, old_rate, old_gross, old_deduction,
                                                           new_rate, new_gross, new_deduction)
                        VALUES (:r, :s, :f, :c, :or, :og, :od, :nr, :ng, :nd)""")
                        .param("r", rid).param("s", s.line().getId()).param("f", k.substring(0, i)).param("c", k.substring(i + 1))
                        .param("or", b == null ? BigDecimal.ZERO : b.rate()).param("og", b == null ? BigDecimal.ZERO : b.gross())
                        .param("od", b == null ? BigDecimal.ZERO : b.deduction()).param("nr", a == null ? BigDecimal.ZERO : a.rate())
                        .param("ng", a == null ? BigDecimal.ZERO : a.gross()).param("nd", a == null ? BigDecimal.ZERO : a.deduction()).update();
            }
        }
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Revenue reallocation " + game + " sales of " + day,
                p.grossSales(), "PHP", null, null, Set.of()));
        jdbc.sql("UPDATE rev.reallocation SET workflow_instance_id = :wf WHERE id = :id").param("wf", instance).param("id", rid).update();
        audit.record(AuditEntry.of(GameService.MODULE, "reallocation", "REALLOCATION_REQUESTED").object("RevenueReallocation", id)
                .severity(AuditEntry.Severity.HIGH).transactionRef(game + " " + day).reason(in.reason().trim())
                .after(Map.of("lines", p.changedLines(), "ruleVersion", rule.versionId().toString())).build());
        return get(id);
    }

    // --- approval ---

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("SELECT id, game_code, business_date, posting_date, rule_version, status FROM rev.reallocation WHERE public_id = :id")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getObject(4, LocalDate.class), rs.getObject(5, UUID.class), rs.getString(6)}).single();
        if (!"PENDING".equals(row[5])) {
            return;
        }
        var rid = (long) row[0];
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            decide(rid, "REJECTED", null, e);
            audit.record(AuditEntry.of(GameService.MODULE, "reallocation", "REALLOCATION_REJECTED").object("RevenueReallocation", id).reason(e.reason()).build());
            return;
        }
        var game = (String) row[1];
        var day = (LocalDate) row[2];
        var postingDate = (LocalDate) row[3];
        var version = (UUID) row[4];
        var stored = new HashMap<Long, Map<String, BigDecimal[]>>();   // sales line → key → old gross, old deduction, new gross, new deduction, new rate
        jdbc.sql("""
                SELECT sales_line_id, fund_code, category, old_gross, old_deduction, new_gross, new_deduction, new_rate
                FROM rev.reallocation_line WHERE reallocation_id = :r""").param("r", rid).query(rs -> {
                    stored.computeIfAbsent(rs.getLong(1), k -> new TreeMap<>()).put(rs.getString(2) + "/" + rs.getString(3),
                            new BigDecimal[] {rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8)});
                });
        var receivable = new TreeMap<String, BigDecimal>();   // agency|branch|fund|category
        var deduction = new TreeMap<String, BigDecimal>();    // branch|fund|category
        var credit = new TreeMap<String, BigDecimal>();       // branch|fund|category|role
        for (var line : sales.lockGameDate(game, day)) {
            var keyed = stored.get(line.getId());
            if (keyed == null) {
                continue;
            }
            var current = new TreeMap<String, BigDecimal[]>();
            line.getAllocation().forEach(a -> current.put(a.getFundCode() + "/" + a.getCategory(), new BigDecimal[] {a.getGrossShare(), a.getDeductionShare()}));
            for (var k : keyed.entrySet()) {
                var now = current.getOrDefault(k.getKey(), new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                if (now[0].compareTo(k.getValue()[0]) != 0 || now[1].compareTo(k.getValue()[1]) != 0) {
                    throw new Errors.Conflict("ALLOCATION_CHANGED", "The allocation of " + game + " sales of " + day
                            + " changed after the request; reject it and request again");
                }
            }
            if (!receivables.unpaid("SALES", line.getPublicId().toString())) {
                throw new Errors.Conflict("RECEIVABLES_SETTLED", "Something was collected or written off on these sales after the request; reject it");
            }
            var agency = agents.findById(line.getAgentId()).orElseThrow().agencyCode();
            var role = line.advance() && line.getRecognizedJournalId() == null ? "ADVANCE" : "REVENUE";
            var shares = new ArrayList<AllocationRules.Share>();
            for (var k : keyed.entrySet()) {
                var v = k.getValue();
                var i = k.getKey().indexOf('/');
                var fund = k.getKey().substring(0, i);
                var category = k.getKey().substring(i + 1);
                var at = line.getBranchUnitId() + "|" + fund + "|" + category;
                var dGross = v[2].subtract(v[0]);
                var dDeduction = v[3].subtract(v[1]);
                receivable.merge(agency + "|" + at, dGross.subtract(dDeduction), BigDecimal::add);
                deduction.merge(at, dDeduction, BigDecimal::add);
                credit.merge(at + "|" + role, dGross, BigDecimal::add);
                if (v[2].signum() > 0 || v[3].signum() > 0) {
                    shares.add(new AllocationRules.Share(fund, category, v[4], v[2], v[3], v[2].subtract(v[3])));
                }
            }
            // shares the request did not touch stay as they were
            line.getAllocation().stream().filter(a -> !keyed.containsKey(a.getFundCode() + "/" + a.getCategory()))
                    .forEach(a -> shares.add(new AllocationRules.Share(a.getFundCode(), a.getCategory(), a.getRate(), a.getGrossShare(),
                            a.getDeductionShare(), a.getNetShare())));
            receivables.resplit("SALES", line.getPublicId().toString(),
                    shares.stream().map(s -> new ReceivablesApi.Share(s.fund(), s.category(), s.net())).toList());
            line.reallocated(version, shares.stream().map(AllocationLine::new).toList());
        }
        var text = "Revenue reallocation · " + game + " sales of " + day;
        var units = new HashMap<Long, UUID>();
        var out = new ArrayList<PostingApi.Line>();
        receivable.forEach((k, amount) -> {
            var p = k.split("\\|");
            if (amount.signum() != 0) {
                out.add(side(rules.account(SalesService.EVENT, ReceivablesApi.RECEIVABLE_ROLE, p[2], p[3], postingDate), p[2], unit(units, p[1]),
                        amount, true, text, ReceivablesApi.SUBLEDGER, p[0]));
            }
        });
        deduction.forEach((k, amount) -> {
            var p = k.split("\\|");
            if (amount.signum() != 0) {
                out.add(side(rules.account(SalesService.EVENT, "DEDUCTION", p[1], p[2], postingDate), p[1], unit(units, p[0]), amount, true, text, null, null));
            }
        });
        credit.forEach((k, amount) -> {
            var p = k.split("\\|");
            if (amount.signum() != 0) {
                out.add(side(rules.account(SalesService.EVENT, p[3], p[1], p[2], postingDate), p[1], unit(units, p[0]), amount, false, text, null, null));
            }
        });
        UUID journal = null;
        if (!out.isEmpty()) {
            journal = posting.post(new PostingApi.PostingRequest(GameService.MODULE, "REV_REALLOCATION", id.toString(), "POSTED", "realloc:" + id,
                    day, postingDate, false, text, out)
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now())).journalId();
        }
        decide(rid, "POSTED", journal, e);
        audit.record(AuditEntry.of(GameService.MODULE, "reallocation", "REALLOCATION_POSTED").object("RevenueReallocation", id)
                .severity(AuditEntry.Severity.HIGH).transactionRef(game + " " + day).after(Map.of("journalLines", out.size())).build());
    }

    /** A debit-side line ({@code debitSide}) for a positive difference, the other side for a negative one. */
    private static PostingApi.Line side(String account, String fund, UUID unit, BigDecimal amount, boolean debitSide, String text, String slType,
            String slRef) {
        var debit = debitSide == amount.signum() > 0;
        var a = amount.abs();
        return new PostingApi.Line(account, fund, unit, debit ? a : null, debit ? null : a, text, slType, slRef);
    }

    // --- views ---

    public List<ReallocationView> list() {
        access.require(GameService.READ);
        return jdbc.sql("SELECT TOP 200 public_id FROM rev.reallocation ORDER BY id DESC").query(UUID.class).list().stream().map(this::get).toList();
    }

    public ReallocationView get(UUID id) {
        access.require(GameService.READ);
        var row = jdbc.sql("""
                SELECT id, game_code, business_date, posting_date, reason, lines, gross_sales, status, journal_id, prepared_by, prepared_at,
                       decided_by, decided_at, decision_reason
                FROM rev.reallocation WHERE public_id = :id""").param("id", id).query((rs, n) -> {
                    var decidedBy = rs.getObject(12) == null ? null : rs.getLong(12);
                    var decidedAt = rs.getObject(13, LocalDateTime.class);
                    return new Object[] {rs.getLong(1), new ReallocationView(id, rs.getString(2), rs.getObject(3, LocalDate.class), rs.getObject(4, LocalDate.class),
                            rs.getString(5), rs.getInt(6), rs.getBigDecimal(7).setScale(2), rs.getString(8), rs.getObject(9, UUID.class), name(rs.getLong(10)),
                            rs.getObject(11, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                            decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(14), List.of())};
                }).optional().orElseThrow(() -> new Errors.NotFound("Revenue reallocation " + id));
        var changes = jdbc.sql("""
                SELECT fund_code, category, MAX(old_rate), MAX(new_rate), SUM(old_gross), SUM(new_gross), SUM(old_gross - old_deduction),
                       SUM(new_gross - new_deduction)
                FROM rev.reallocation_line WHERE reallocation_id = :r GROUP BY fund_code, category ORDER BY fund_code, category""")
                .param("r", row[0]).query((rs, n) -> new Change(rs.getString(1), rs.getString(2), rs.getBigDecimal(3).stripTrailingZeros(),
                        rs.getBigDecimal(4).stripTrailingZeros(), money(rs.getBigDecimal(5)), money(rs.getBigDecimal(6)), money(rs.getBigDecimal(7)),
                        money(rs.getBigDecimal(8)))).list();
        var v = (ReallocationView) row[1];
        return new ReallocationView(v.id(), v.gameCode(), v.businessDate(), v.postingDate(), v.reason(), v.lines(), v.grossSales(), v.status(),
                v.journalId(), v.preparedBy(), v.preparedAt(), v.decidedBy(), v.decidedAt(), v.decisionReason(), changes);
    }

    // --- helpers ---

    private RevSettings.VersionedRule rule(String game, LocalDate day) {
        return settings.rule(game, day).orElseThrow(() -> new Errors.RuleViolation("NO_ALLOCATION_RULE", "No approved allocation ratios for "
                + game + " on " + day + " (" + RevSettings.RULES + ")"));
    }

    private List<Split> splits(List<SalesLine> lines, RevSettings.VersionedRule rule) {
        if (lines.isEmpty()) {
            throw new Errors.RuleViolation("NO_SALES", "No sales of this game on this date");
        }
        return lines.stream().map(l -> {
            var before = new TreeMap<String, AllocationRules.Share>();
            l.getAllocation().forEach(a -> before.put(a.getFundCode() + "/" + a.getCategory(), new AllocationRules.Share(a.getFundCode(),
                    a.getCategory(), a.getRate(), a.getGrossShare(), a.getDeductionShare(), a.getNetShare())));
            var after = new TreeMap<String, AllocationRules.Share>();
            AllocationRules.split(rule.rule(), l.getGrossSales(), l.getDeductions()).forEach(s -> after.put(s.fund() + "/" + s.category(), s));
            return new Split(l, before, after);
        }).toList();
    }

    private Preview preview(String game, LocalDate day, RevSettings.VersionedRule rule, List<Split> splits) {
        var changed = splits.stream().filter(Split::changed).toList();
        if (changed.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_RECALCULATE", "The " + game + " sales of " + day + " are already allocated by the ratios approved for that date");
        }
        var sums = new TreeMap<String, BigDecimal[]>();   // key → old rate, new rate, old gross, new gross, old net, new net
        var blocked = new TreeSet<String>();
        for (var s : changed) {
            var keys = new TreeSet<String>(s.before().keySet());
            keys.addAll(s.after().keySet());
            for (var k : keys) {
                var b = s.before().get(k);
                var a = s.after().get(k);
                var v = sums.computeIfAbsent(k, x -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO});
                if (b != null) {
                    v[0] = b.rate();
                    v[2] = v[2].add(b.gross());
                    v[4] = v[4].add(b.net());
                }
                if (a != null) {
                    v[1] = a.rate();
                    v[3] = v[3].add(a.gross());
                    v[5] = v[5].add(a.net());
                }
            }
            if (!receivables.unpaid("SALES", s.line().getPublicId().toString())) {
                blocked.add(agents.findById(s.line().getAgentId()).map(AgentDirectory.AgentRef::agencyCode).orElse("?"));
            }
        }
        var changes = sums.entrySet().stream().map(e -> {
            var i = e.getKey().indexOf('/');
            var v = e.getValue();
            return new Change(e.getKey().substring(0, i), e.getKey().substring(i + 1), v[0].stripTrailingZeros(), v[1].stripTrailingZeros(),
                    money(v[2]), money(v[3]), money(v[4]), money(v[5]));
        }).toList();
        var gross = changed.stream().map(s -> s.line().getGrossSales()).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Preview(game, day, rule.effectiveFrom(), splits.size(), changed.size(), money(gross), changes, List.copyOf(blocked));
    }

    private void decide(long id, String status, UUID journal, WorkflowEvents.InstanceCompleted e) {
        jdbc.sql("""
                UPDATE rev.reallocation SET status = :s, journal_id = (SELECT public_id FROM acct.journal WHERE public_id = :j),
                       decided_by = :by, decided_at = :at, decision_reason = :why WHERE id = :id""")
                .param("s", status).param("j", journal == null ? new UUID(0, 0) : journal)
                .param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId())).param("at", utc(clock.now()))
                .param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null : e.reason().length() > 500 ? e.reason().substring(0, 500)
                        : e.reason())).param("id", id).update();
    }

    private static String code(String gameCode) {
        if (gameCode == null || gameCode.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the game");
        }
        return gameCode.trim().toUpperCase(Locale.ROOT);
    }

    private static LocalDate date(LocalDate d) {
        if (d == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the sales date");
        }
        return d;
    }

    private UUID unit(Map<Long, UUID> cache, String id) {
        return cache.computeIfAbsent(Long.valueOf(id), u -> org.unit(u).orElseThrow().publicId());
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
