package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Multi-branch accounting (TOR 1.6, 2.1.6, 6.8, 6.9). An org unit belongs to a branch when it is, or sits under, a unit
 * of one of the approved branch types; every other unit keeps the head office's books. With the approved reciprocal
 * accounts ({@code acct.reciprocal-accounts}):
 * <ul>
 * <li><b>Inter-branch entries</b> post both sides in one journal: on the head office's books the "due from branches"
 * account, kept per branch (subledger BRANCH), against the head office's account; on the branch's books its own
 * account against "due to head office".</li>
 * <li><b>Reciprocal reconciliation</b> (6.8): per branch, the head office's balance due from it against the branch's
 * balance due to the head office, with the entries that have no counterpart (one-sided or in transit).</li>
 * <li><b>Consolidated trial balance</b> (6.9): per account, the head office's books, each branch, the elimination of
 * the reciprocal accounts, and the consolidated balance; any reciprocal difference is shown, not hidden.</li>
 * </ul>
 */
@Service
class InterBranchService {

    static final String KEY = "acct.reciprocal-accounts";
    static final String POST = "acct:interbranch:post";

    private final JdbcClient jdbc;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    InterBranchService(JdbcClient jdbc, ConfigLookup config, ObjectMapper json, ChartApi chart, OrgDirectory org, PostingApi posting, AccessGuard access,
            BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.config = config;
        this.json = json;
        this.chart = chart;
        this.org = org;
        this.posting = posting;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    record Settings(String dueFromBranches, String dueToHeadOffice, List<String> branchTypes) {
    }

    // --- inter-branch entries ---

    /** {@code direction}: HO_TO_BRANCH (the head office charges or funds the branch) or BRANCH_TO_HO (the branch remits to it). */
    record EntryInput(LocalDate date, String fundCode, UUID headOfficeUnitId, UUID branchUnitId, String headOfficeAccount, String branchAccount,
            BigDecimal amount, String direction, String description) {
    }

    record EntryView(UUID journalId, String journalNo, String branchCode, BigDecimal amount) {
    }

    @Transactional
    public EntryView post(EntryInput in) {
        access.require(POST);
        var date = in.date() == null ? clock.today() : in.date();
        var s = settings(date);
        var direction = in.direction() == null ? "" : in.direction().trim().toUpperCase(Locale.ROOT);
        if (!direction.equals("HO_TO_BRANCH") && !direction.equals("BRANCH_TO_HO")) {
            throw new Errors.RuleViolation("INVALID_DIRECTION", "Choose whether the entry goes from the head office to the branch or the other way");
        }
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Enter a positive amount in pesos, with at most two decimal places");
        }
        if (in.description() == null || in.description().isBlank() || in.description().length() > 500) {
            throw new Errors.RuleViolation("REQUIRED", "Describe the inter-branch transaction (up to 500 characters)");
        }
        var ho = in.headOfficeUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.headOfficeUnitId(), date);
        var br = in.branchUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.branchUnitId(), date);
        if (ho.isEmpty() || branchOf(ho.get().id(), date, s).isPresent()) {
            throw new Errors.RuleViolation("NOT_HEAD_OFFICE", "Choose a head-office unit (one that is not in a branch)");
        }
        var branch = br.isEmpty() ? Optional.<OrgDirectory.Placement>empty() : branchOf(br.get().id(), date, s);
        if (branch.isEmpty()) {
            throw new Errors.RuleViolation("NOT_IN_BRANCH", "Choose a unit of a branch (of type " + String.join(", ", s.branchTypes()) + ")");
        }
        for (var a : List.of(in.headOfficeAccount(), in.branchAccount())) {
            var ref = a == null ? Optional.<ChartApi.AccountRef>empty() : chart.account(a.trim(), date);
            if (ref.isEmpty() || !ref.get().postable() || !ref.get().active() || a.trim().equals(s.dueFromBranches()) || a.trim().equals(s.dueToHeadOffice())) {
                throw new Errors.RuleViolation("INVALID_ACCOUNT", "Account " + a + ": an active detail account other than the reciprocal accounts");
            }
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        var amount = in.amount().setScale(2);
        var code = branch.get().code();
        var text = in.description().trim();
        var hoUnit = ho.get().publicId();
        var brUnit = br.get().publicId();
        var lines = new ArrayList<PostingApi.Line>();
        if (direction.equals("HO_TO_BRANCH")) {
            lines.add(new PostingApi.Line(s.dueFromBranches(), fund, hoUnit, amount, null, text, "BRANCH", code));
            lines.add(new PostingApi.Line(in.headOfficeAccount().trim(), fund, hoUnit, null, amount, text, null, null));
            lines.add(new PostingApi.Line(in.branchAccount().trim(), fund, brUnit, amount, null, text, null, null));
            lines.add(new PostingApi.Line(s.dueToHeadOffice(), fund, brUnit, null, amount, text, null, null));
        } else {
            lines.add(new PostingApi.Line(in.headOfficeAccount().trim(), fund, hoUnit, amount, null, text, null, null));
            lines.add(new PostingApi.Line(s.dueFromBranches(), fund, hoUnit, null, amount, text, "BRANCH", code));
            lines.add(new PostingApi.Line(s.dueToHeadOffice(), fund, brUnit, amount, null, text, null, null));
            lines.add(new PostingApi.Line(in.branchAccount().trim(), fund, brUnit, null, amount, text, null, null));
        }
        var ref = "IB-" + UUID.randomUUID();
        var posted = posting.post(new PostingApi.PostingRequest(JournalService.MODULE, "INTER_BRANCH", ref, direction, ref, date, date, false,
                "Inter-branch · " + code + " · " + text, lines));
        audit.record(AuditEntry.of(JournalService.MODULE, "interbranch", "INTER_BRANCH_POSTED").object("Journal", posted.journalNo())
                .after(Map.of("branch", code, "direction", direction, "amount", amount.toPlainString())).build());
        return new EntryView(posted.journalId(), posted.journalNo(), code, amount);
    }

    // --- reciprocal reconciliation ---

    record Item(LocalDate date, String journalNo, String side, BigDecimal amount, String description) {
    }

    record BranchRow(String branchCode, String branchName, BigDecimal headOfficeBalance, BigDecimal branchBalance, BigDecimal difference,
            List<Item> unmatched) {
    }

    record Reconciliation(LocalDate asOf, String fundCode, String dueFromBranches, String dueToHeadOffice, List<BranchRow> branches, BigDecimal difference) {
    }

    @Transactional(readOnly = true)
    public Reconciliation reconcile(LocalDate asOf, String fundCode) {
        access.require(LedgerReports.READ);
        var date = asOf == null ? clock.today() : asOf;
        var s = settings(date);
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        // every posted line on either reciprocal account up to the date: [journalId, journalNo, date, account, unit, subledgerRef, signed, description]
        var lines = jdbc.sql("""
                SELECT j.id, j.journal_no, j.posting_date, a.code, l.org_unit_id, l.subledger_ref, l.debit - l.credit, COALESCE(l.description, j.description)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d AND a.code IN (:accounts) AND (:fund IS NULL OR l.fund_code = :fund)
                ORDER BY j.posting_date, j.id""").param("d", date).param("accounts", List.of(s.dueFromBranches(), s.dueToHeadOffice())).param("fund", fund)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getLong(5),
                        rs.getString(6), rs.getBigDecimal(7), rs.getString(8)}).list();
        var branchOfUnit = new HashMap<Long, Optional<OrgDirectory.Placement>>();
        // per branch: head-office side (debit-positive) and branch side (credit-positive), and per journal what each side had
        var ho = new TreeMap<String, BigDecimal>();
        var br = new TreeMap<String, BigDecimal>();
        var names = new HashMap<String, String>();
        var perJournal = new LinkedHashMap<String, Object[]>(); // branch|journal -> [hoSum, brSum, journalNo, date, description]
        for (var l : lines) {
            var account = (String) l[3];
            var amount = (BigDecimal) l[6];
            String code;
            boolean headSide = account.equals(s.dueFromBranches());
            if (headSide) {
                code = l[5] == null ? "(no branch)" : (String) l[5];
            } else {
                var b = branchOfUnit.computeIfAbsent((Long) l[4], u -> branchOf(u, date, s));
                if (b.isEmpty()) {
                    code = "(head office)";
                } else {
                    code = b.get().code();
                    names.put(code, b.get().name());
                }
            }
            if (headSide) {
                ho.merge(code, amount, BigDecimal::add);
            } else {
                br.merge(code, amount.negate(), BigDecimal::add);
            }
            var key = code + "|" + l[0];
            var v = perJournal.computeIfAbsent(key, k -> new Object[] {BigDecimal.ZERO, BigDecimal.ZERO, l[1], l[2], l[7]});
            if (headSide) {
                v[0] = ((BigDecimal) v[0]).add(amount);
            } else {
                v[1] = ((BigDecimal) v[1]).add(amount.negate());
            }
        }
        var codes = new java.util.TreeSet<String>();
        codes.addAll(ho.keySet());
        codes.addAll(br.keySet());
        var rows = new ArrayList<BranchRow>();
        var total = BigDecimal.ZERO;
        for (var code : codes) {
            var h = ho.getOrDefault(code, BigDecimal.ZERO).setScale(2);
            var b = br.getOrDefault(code, BigDecimal.ZERO).setScale(2);
            var unmatched = new ArrayList<Item>();
            perJournal.forEach((k, v) -> {
                if (!k.startsWith(code + "|")) {
                    return;
                }
                var diff = ((BigDecimal) v[0]).subtract((BigDecimal) v[1]);
                if (diff.signum() != 0) {
                    var side = ((BigDecimal) v[0]).signum() != 0 && ((BigDecimal) v[1]).signum() == 0 ? "HEAD_OFFICE_ONLY"
                            : ((BigDecimal) v[1]).signum() != 0 && ((BigDecimal) v[0]).signum() == 0 ? "BRANCH_ONLY" : "BOTH_DIFFER";
                    unmatched.add(new Item((LocalDate) v[3], (String) v[2], side, diff.setScale(2), (String) v[4]));
                }
            });
            var difference = h.subtract(b);
            total = total.add(difference);
            rows.add(new BranchRow(code, names.get(code), h, b, difference, unmatched));
        }
        return new Reconciliation(date, fund, s.dueFromBranches(), s.dueToHeadOffice(), rows, total.setScale(2));
    }

    // --- consolidated trial balance ---

    record ConsolidatedRow(String accountCode, String accountName, String accountType, BigDecimal headOffice, Map<String, BigDecimal> branches,
            BigDecimal elimination, BigDecimal consolidated) {
    }

    record Consolidated(LocalDate asOf, String fundCode, List<String> branches, List<ConsolidatedRow> rows, BigDecimal totalDebit, BigDecimal totalCredit,
            BigDecimal reciprocalDifference) {
    }

    /**
     * Balances as of {@code asOf} (balance-sheet accounts since the beginning, income and expense for the fiscal year),
     * signed debit-positive, per account: head office, each branch, the elimination of the reciprocal accounts and the
     * consolidated balance. The eliminations remove both reciprocal balances; what does not offset is the reciprocal
     * difference, which the reconciliation explains.
     */
    @Transactional(readOnly = true)
    public Consolidated consolidate(LocalDate asOf, String fundCode) {
        access.require(LedgerReports.READ);
        var date = asOf == null ? clock.today() : asOf;
        var s = settings(date);
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var yearStart = jdbc.sql("SELECT start_date FROM acct.fiscal_year WHERE :d BETWEEN start_date AND end_date").param("d", date).query(LocalDate.class)
                .optional().orElseThrow(() -> new Errors.RuleViolation("NO_FISCAL_YEAR", "No fiscal year covers " + date));
        var balances = jdbc.sql("""
                SELECT a.code, a.account_type, l.org_unit_id, SUM(l.debit - l.credit)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d AND (:fund IS NULL OR l.fund_code = :fund)
                  AND (a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY') OR j.posting_date >= :ys)
                GROUP BY a.code, a.account_type, l.org_unit_id""").param("d", date).param("fund", fund).param("ys", yearStart)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4)}).list();
        var branchOfUnit = new HashMap<Long, Optional<OrgDirectory.Placement>>();
        var rows = new TreeMap<String, Object[]>(); // account -> [type, ho, Map<branch, amount>]
        var branchCodes = new java.util.TreeSet<String>();
        for (var b : balances) {
            var v = rows.computeIfAbsent((String) b[0], k -> new Object[] {b[1], BigDecimal.ZERO, new TreeMap<String, BigDecimal>()});
            var branch = branchOfUnit.computeIfAbsent((Long) b[2], u -> branchOf(u, date, s));
            if (branch.isEmpty()) {
                v[1] = ((BigDecimal) v[1]).add((BigDecimal) b[3]);
            } else {
                branchCodes.add(branch.get().code());
                @SuppressWarnings("unchecked")
                var m = (Map<String, BigDecimal>) v[2];
                m.merge(branch.get().code(), (BigDecimal) b[3], BigDecimal::add);
            }
        }
        var out = new ArrayList<ConsolidatedRow>();
        var debit = BigDecimal.ZERO;
        var credit = BigDecimal.ZERO;
        var reciprocal = BigDecimal.ZERO;
        for (var e : rows.entrySet()) {
            var v = e.getValue();
            @SuppressWarnings("unchecked")
            var m = (Map<String, BigDecimal>) v[2];
            var gross = ((BigDecimal) v[1]).add(m.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
            var isReciprocal = e.getKey().equals(s.dueFromBranches()) || e.getKey().equals(s.dueToHeadOffice());
            var elimination = isReciprocal ? gross.negate() : BigDecimal.ZERO;
            if (isReciprocal) {
                reciprocal = reciprocal.add(gross);
            }
            var consolidated = gross.add(elimination);
            if (gross.signum() == 0 && !isReciprocal) {
                continue;
            }
            if (consolidated.signum() > 0) {
                debit = debit.add(consolidated);
            } else {
                credit = credit.add(consolidated.negate());
            }
            var branches = new LinkedHashMap<String, BigDecimal>();
            branchCodes.forEach(c -> branches.put(c, m.getOrDefault(c, BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)));
            out.add(new ConsolidatedRow(e.getKey(), chart.account(e.getKey(), date).map(ChartApi.AccountRef::name).orElse(e.getKey()), (String) v[0],
                    ((BigDecimal) v[1]).setScale(2, RoundingMode.HALF_UP), branches, elimination.setScale(2, RoundingMode.HALF_UP),
                    consolidated.setScale(2, RoundingMode.HALF_UP)));
        }
        out.sort(Comparator.comparing(ConsolidatedRow::accountCode));
        // the reciprocal difference stays out of balance once both sides are eliminated, so it is shown on its own
        return new Consolidated(date, fund, List.copyOf(branchCodes), out, debit.setScale(2), credit.setScale(2), reciprocal.setScale(2));
    }

    // --- settings and branches ---

    Optional<OrgDirectory.Placement> branchOf(long unitId, LocalDate date, Settings s) {
        return org.lineageOn(unitId, date).stream().filter(p -> s.branchTypes().contains(p.unitType())).findFirst();
    }

    /** The approved reciprocal accounts on a date, if set. */
    Optional<Settings> reciprocalAccounts(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json));
    }

    private Settings settings(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json))
                .orElseThrow(() -> new Errors.RuleViolation("RECIPROCAL_ACCOUNTS_NOT_SET", "Approve " + KEY + " (the reciprocal accounts and branch types) first"));
    }

    static Settings parse(String value, ObjectMapper json) {
        Settings s;
        try {
            s = json.readValue(value, Settings.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object {\"dueFromBranches\", \"dueToHeadOffice\", \"branchTypes\"}");
        }
        if (s.dueFromBranches() == null || s.dueFromBranches().isBlank() || s.dueToHeadOffice() == null || s.dueToHeadOffice().isBlank()
                || s.dueFromBranches().trim().equals(s.dueToHeadOffice().trim())) {
            throw new IllegalArgumentException("Name two different accounts: dueFromBranches and dueToHeadOffice");
        }
        if (s.branchTypes() == null || s.branchTypes().isEmpty()) {
            throw new IllegalArgumentException("Name at least one org unit type that is a branch, e.g. [\"BRANCH\"]");
        }
        return new Settings(s.dueFromBranches().trim(), s.dueToHeadOffice().trim(), s.branchTypes().stream().map(t -> t.trim().toUpperCase(Locale.ROOT)).toList());
    }
}

/** Checks the reciprocal accounts setting when proposed and at approval. */
@Component
class ReciprocalAccountsValidator implements ConfigValueValidator {

    private final ObjectMapper json;
    private final ChartApi chart;
    private final BusinessClock clock;

    ReciprocalAccountsValidator(ObjectMapper json, ChartApi chart, BusinessClock clock) {
        this.json = json;
        this.chart = chart;
        this.clock = clock;
    }

    @Override
    public boolean supports(String key) {
        return InterBranchService.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            var s = InterBranchService.parse(value, json);
            var problems = new ArrayList<String>();
            for (var a : List.of(s.dueFromBranches(), s.dueToHeadOffice())) {
                var ref = chart.account(a, clock.today());
                if (ref.isEmpty() || !ref.get().postable()) {
                    problems.add("Account " + a + " is not an existing detail account");
                }
            }
            return problems;
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
