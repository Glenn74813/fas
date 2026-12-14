package ph.gov.pcso.fas.checkmanagement.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Check assignment rules (TOR 15.11): PCSO's predefined rules that assign a voucher's check to the bank account it is
 * drawn on, and so to that account's cash-in-bank GL account and its check booklet (numbers in order). A rule names any
 * of the voucher's fund, the payee's account group (e.g. claimants), the kind of claim, the office (and the offices
 * under it), the currency and an amount band, and the bank account. Rules are proposed by the treasury officer and
 * apply from their effective date once another person approves them ({@value #WORKFLOW}); every version is kept. The
 * first matching rule in force on the check date (lowest priority number) decides: the check cannot be drawn on another
 * account. Vouchers no rule covers are drawn on an account the preparer chooses, of the voucher's fund.
 */
@Service
class CheckAssignmentRules {

    static final String MANAGE = "chk:rule:manage";
    static final String APPROVE = "chk:rule:approve";
    static final String WORKFLOW = "CHK_ASSIGN_RULE";

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CheckAssignmentRules(JdbcClient jdbc, BankAccountDirectory banks, OrgDirectory org, WorkflowApi workflow, ConfigLookup config, ObjectMapper json,
            AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.org = org;
        this.workflow = workflow;
        this.config = config;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    /** What a rule may test about a voucher. */
    record Facts(String fundCode, String payeeGroup, String claimType, List<Long> orgUnits, String currency, BigDecimal amount) {
    }

    /** One rule version as stored. */
    record Rule(long id, String code, int version, String name, int priority, String fundCode, String payeeGroup, String claimType, Long orgUnitId,
            String currency, BigDecimal minAmount, BigDecimal maxAmount, long bankAccountId, LocalDate effectiveFrom, LocalDate effectiveTo) {

        boolean matches(Facts f) {
            return (fundCode == null || fundCode.equals(f.fundCode())) && (payeeGroup == null || payeeGroup.equals(f.payeeGroup()))
                    && (claimType == null || claimType.equals(f.claimType())) && (orgUnitId == null || f.orgUnits().contains(orgUnitId))
                    && (currency == null || currency.equals(f.currency())) && (minAmount == null || f.amount().compareTo(minAmount) >= 0)
                    && (maxAmount == null || f.amount().compareTo(maxAmount) <= 0);
        }

        boolean inForceOn(LocalDate d) {
            return !effectiveFrom.isAfter(d) && (effectiveTo == null || !effectiveTo.isBefore(d));
        }
    }

    record Match(long ruleId, String ruleCode, String name, long bankAccountId) {
    }

    /**
     * The rule that decides among the approved versions: per rule code only its latest version effective on {@code date}
     * counts (a later version replaces it; one with an end date before {@code date} ends the rule), then the lowest
     * priority (and lowest code) that matches.
     */
    static Optional<Rule> pick(List<Rule> approved, Facts f, LocalDate date) {
        var latest = new LinkedHashMap<String, Rule>();
        approved.stream().filter(r -> !r.effectiveFrom().isAfter(date)).sorted(Comparator.comparing(Rule::effectiveFrom).thenComparing(Rule::version))
                .forEach(r -> latest.put(r.code(), r));
        return latest.values().stream().filter(r -> r.inForceOn(date) && r.matches(f))
                .min(Comparator.comparingInt(Rule::priority).thenComparing(Rule::code));
    }

    Optional<Match> resolve(DisbursementApi.Payable dv, LocalDate date) {
        return resolveById(dv.id(), date);
    }

    Optional<Match> resolveById(long dvId, LocalDate date) {
        var d = date == null ? clock.today() : date;
        var facts = facts(dvId, d);
        if (facts.isEmpty()) {
            return Optional.empty();
        }
        return pick(approved(), facts.get(), d).map(r -> new Match(r.id(), r.code(), r.name(), r.bankAccountId()));
    }

    private Optional<Facts> facts(long dvId, LocalDate date) {
        return jdbc.sql("""
                SELECT dv.fund_code, s.account_group, dv.claim_type, dv.org_unit_id, dv.currency_code, dv.net_amount
                FROM ap.disbursement_voucher dv JOIN sup.supplier s ON s.id = dv.supplier_id WHERE dv.id = :id""").param("id", dvId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getBigDecimal(6)})
                .optional().map(r -> new Facts((String) r[0], trim((String) r[1]), trim((String) r[2]), org.selfAndAncestorsOn((long) r[3], date),
                        r[4] == null ? "PHP" : ((String) r[4]).trim(), (BigDecimal) r[5]));
    }

    private List<Rule> approved() {
        return jdbc.sql(SELECT + " WHERE r.status = 'APPROVED'").query((rs, n) -> rule(rs)).list();
    }

    private static final String SELECT = """
            SELECT r.id, r.rule_code, r.version_no, r.name, r.priority, r.fund_code, r.payee_group, r.claim_type, r.org_unit_id, r.currency_code,
                   r.min_amount, r.max_amount, r.bank_account_id, r.effective_from, r.effective_to
            FROM chk.assignment_rule r""";

    private static Rule rule(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Rule(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getInt(5), rs.getString(6), trim(rs.getString(7)),
                trim(rs.getString(8)), rs.getObject(9, Long.class), trim(rs.getString(10)), rs.getBigDecimal(11), rs.getBigDecimal(12), rs.getLong(13),
                rs.getObject(14, LocalDate.class), rs.getObject(15, LocalDate.class));
    }

    // --- screen ---

    record RuleView(UUID id, String ruleCode, int version, String name, int priority, String fundCode, String payeeGroup, String payeeGroupName,
            String claimType, String claimTypeName, String office, String currency, BigDecimal minAmount, BigDecimal maxAmount, String bankAccount,
            String bankAccountName, String bankName, String glAccount, LocalDate effectiveFrom, LocalDate effectiveTo, String status, boolean inForce,
            String reason, String proposedBy, Instant proposedAt, String decidedBy, Instant decidedAt, String decisionReason) {
    }

    record Option(String code, String name) {
    }

    record Options(List<Option> payeeGroups, List<Option> claimTypes) {
    }

    /** Every version of every rule, newest first, with names; the versions in force today are marked. */
    @Transactional(readOnly = true)
    public List<RuleView> list() {
        var visible = access.requireAny(CheckService.READ);
        var today = clock.today();
        var all = jdbc.sql(SELECT).query((rs, n) -> rule(rs)).list();
        var inForce = new HashSet<Long>();
        var latest = new LinkedHashMap<String, Rule>();
        approved().stream().filter(r -> !r.effectiveFrom().isAfter(today))
                .sorted(Comparator.comparing(Rule::effectiveFrom).thenComparing(Rule::version)).forEach(r -> latest.put(r.code(), r));
        latest.values().stream().filter(r -> r.inForceOn(today)).forEach(r -> inForce.add(r.id()));
        var opts = options();
        var groups = names(opts.payeeGroups());
        var claims = names(opts.claimTypes());
        return jdbc.sql("""
                SELECT r.id, r.public_id, r.status, r.reason, r.proposed_by, r.proposed_at, r.decided_by, r.decided_at, r.decision_reason
                FROM chk.assignment_rule r ORDER BY r.rule_code, r.version_no DESC""")
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getObject(5, Long.class),
                        rs.getObject(6, LocalDateTime.class), rs.getObject(7, Long.class), rs.getObject(8, LocalDateTime.class), rs.getString(9)})
                .list().stream().map(x -> {
                    var r = all.stream().filter(a -> a.id() == (long) x[0]).findFirst().orElseThrow();
                    var bank = banks.findById(r.bankAccountId()).orElseThrow();
                    // Inc 164: a branch user sees the rules drawing on their accounts or naming their office and fund
                    if (!visible.allows(bank.orgUnitId(), bank.fundCode()) && !visible.allows(r.orgUnitId(), r.fundCode())) {
                        return null;
                    }
                    return new RuleView((UUID) x[1], r.code(), r.version(), r.name(), r.priority(), r.fundCode(), r.payeeGroup(),
                            r.payeeGroup() == null ? null : groups.getOrDefault(r.payeeGroup(), words(r.payeeGroup())), r.claimType(),
                            r.claimType() == null ? null : claims.getOrDefault(r.claimType(), words(r.claimType())),
                            r.orgUnitId() == null ? null : org.unit(r.orgUnitId()).map(u -> u.name()).orElse(null), r.currency(), two(r.minAmount()),
                            two(r.maxAmount()), bank.code(), bank.accountName(), bank.bankName(), bank.glAccountCode(), r.effectiveFrom(), r.effectiveTo(),
                            (String) x[2], inForce.contains(r.id()), (String) x[3], name((Long) x[4]), instant((LocalDateTime) x[5]), name((Long) x[6]),
                            instant((LocalDateTime) x[7]), (String) x[8]);
                }).filter(java.util.Objects::nonNull).toList();
    }

    /** The payee groups and kinds of claim a rule may name, with their names (PCSO's approved lists, else the built-in ones). */
    Options options() {
        var today = clock.today();
        var groups = new ArrayList<Option>();
        config.effective("sup.account-groups", today).ifPresentOrElse(v -> list(v.value()).forEach(m -> groups.add(new Option(str(m.get("code")),
                str(m.get("name"))))), () -> {
                    groups.add(new Option("REGULAR", "Regular suppliers"));
                    groups.add(new Option("ONE_TIME", "One-time suppliers"));
                    groups.add(new Option("CLAIMANT", "Claimants (prize winners, beneficiaries)"));
                });
        var claims = new ArrayList<Option>();
        config.effective("ap.claim-types", today).ifPresent(v -> list(v.value()).forEach(m -> claims.add(new Option(str(m.get("code")), str(m.get("name"))))));
        jdbc.sql("SELECT DISTINCT claim_type FROM ap.disbursement_voucher WHERE claim_type IS NOT NULL").query(String.class).list().forEach(c -> {
            if (claims.stream().noneMatch(o -> o.code().equals(c.trim()))) {
                claims.add(new Option(c.trim(), words(c.trim())));
            }
        });
        return new Options(groups, claims);
    }

    /** A rule, or a change to one (a new version of {@code ruleCode}), for another person's approval. */
    record Proposal(String ruleCode, String name, Integer priority, String fundCode, String payeeGroup, String claimType, UUID orgUnitId,
            String currency, BigDecimal minAmount, BigDecimal maxAmount, UUID bankAccountId, LocalDate effectiveFrom, LocalDate effectiveTo,
            String reason) {
    }

    @Transactional
    public RuleView propose(Proposal p) {
        access.require(MANAGE);
        var name = required(p.name(), "Name the rule", 200);
        var reason = required(p.reason(), "Give the reason for the rule", 1000);
        var priority = p.priority() == null ? 100 : p.priority();
        if (priority < 1 || priority > 9999) {
            throw new Errors.RuleViolation("INVALID_PRIORITY", "Priority is from 1 (first) to 9999");
        }
        var bank = banks.find(p.bankAccountId() == null ? new UUID(0, 0) : p.bankAccountId())
                .orElseThrow(() -> new Errors.RuleViolation("BANK_ACCOUNT_REQUIRED", "Choose the bank account the checks are drawn on"));
        if (!bank.active()) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Bank account " + bank.code() + " is closed");
        }
        var fund = trim(p.fundCode());
        if (fund != null && !fund.equals(bank.fundCode())) {
            throw new Errors.RuleViolation("FUND_MISMATCH", "Bank account " + bank.code() + " holds " + bank.fundCode() + " money; a rule for the "
                    + fund + " fund must name an account of that fund");
        }
        if (fund == null) {
            fund = bank.fundCode(); // a check is always drawn on an account of the voucher's fund
        }
        var currency = trim(p.currency()) == null ? null : p.currency().trim().toUpperCase(Locale.ROOT);
        if (bank.foreign() && !bank.currency().equals(currency)) {
            currency = bank.currency();
        }
        if (p.minAmount() != null && p.minAmount().signum() < 0 || p.maxAmount() != null && p.maxAmount().signum() <= 0
                || p.minAmount() != null && p.maxAmount() != null && p.maxAmount().compareTo(p.minAmount()) < 0) {
            throw new Errors.RuleViolation("INVALID_AMOUNTS", "The amount band runs from an amount to a larger one");
        }
        var from = p.effectiveFrom() == null ? clock.today() : p.effectiveFrom();
        if (from.isBefore(clock.today())) {
            throw new Errors.RuleViolation("BACKDATED", "A rule takes effect today or later");
        }
        if (p.effectiveTo() != null && p.effectiveTo().isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_DATES", "The end date is on or after the effective date");
        }
        var opts = options();
        var group = trim(p.payeeGroup());
        if (group != null && opts.payeeGroups().stream().noneMatch(o -> o.code().equals(group))) {
            throw new Errors.RuleViolation("UNKNOWN_PAYEE_GROUP", "No payee group " + group);
        }
        Long unit = null;
        if (p.orgUnitId() != null) {
            unit = org.unitOn(p.orgUnitId(), from).orElseThrow(() -> new Errors.NotFound("Office")).id();
        }
        String code;
        int version;
        if (trim(p.ruleCode()) == null) {
            var next = jdbc.sql("SELECT COUNT(DISTINCT rule_code) FROM chk.assignment_rule").query(Long.class).single() + 1;
            code = String.format("CAR-%03d", next);
            while (jdbc.sql("SELECT COUNT(*) FROM chk.assignment_rule WHERE rule_code = :c").param("c", code).query(Long.class).single() > 0) {
                code = String.format("CAR-%03d", ++next);
            }
            version = 1;
        } else {
            code = p.ruleCode().trim();
            if (jdbc.sql("SELECT COUNT(*) FROM chk.assignment_rule WHERE rule_code = :c AND status = 'PENDING'").param("c", code).query(Long.class)
                    .single() > 0) {
                throw new Errors.Conflict("CHANGE_PENDING", "Rule " + code + " already has a change awaiting approval");
            }
            version = jdbc.sql("SELECT COALESCE(MAX(version_no), 0) + 1 FROM chk.assignment_rule WHERE rule_code = :c").param("c", code)
                    .query(Integer.class).single();
            if (version == 1) {
                throw new Errors.NotFound("Rule " + code);
            }
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO chk.assignment_rule (public_id, rule_code, version_no, name, priority, fund_code, payee_group, claim_type, org_unit_id,
                    currency_code, min_amount, max_amount, bank_account_id, effective_from, effective_to, status, reason, proposed_by, proposed_at, row_version)
                VALUES (:id, :code, :v, :name, :p, :fund, :grp, :claim, :unit, :cur, :min, :max, :bank, :from, :to, 'PENDING', :reason, :by, :at, 0)""")
                .param("id", id).param("code", code).param("v", version).param("name", name).param("p", priority).param("fund", fund, Types.NVARCHAR)
                .param("grp", group, Types.NVARCHAR).param("claim", trim(p.claimType()), Types.NVARCHAR).param("unit", unit, Types.BIGINT)
                .param("cur", currency, Types.NVARCHAR).param("min", p.minAmount(), Types.DECIMAL).param("max", p.maxAmount(), Types.DECIMAL)
                .param("bank", bank.id()).param("from", from).param("to", p.effectiveTo(), Types.DATE).param("reason", reason)
                .param("by", currentUser.requireId()).param("at", CheckControls.utc(clock.now())).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Check assignment rule " + code + " v" + version + ": " + name + " → "
                + bank.code(), null, null, null, null, Set.of()));
        audit.record(AuditEntry.of(CheckService.MODULE, "assignment-rules", "CHECK_RULE_PROPOSED").object("CheckAssignmentRule", code + " v" + version)
                .reason(reason).after(Map.of("bankAccount", bank.code(), "priority", priority, "effectiveFrom", from.toString())).build());
        return list().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    /** The approval outcome (the approver is never the proposer: the workflow and the database both check it). */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var status = switch (e.outcome()) {
            case APPROVED -> "APPROVED";
            case CANCELLED -> "WITHDRAWN";
            default -> "REJECTED";
        };
        var n = jdbc.sql("""
                UPDATE chk.assignment_rule SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                WHERE public_id = :id AND status = 'PENDING'""").param("s", status)
                .param("by", e.outcome() == WorkflowEvents.Outcome.CANCELLED ? null : e.actorUserId(), Types.BIGINT)
                .param("at", CheckControls.utc(clock.now())).param("r", e.reason(), Types.NVARCHAR).param("id", UUID.fromString(e.documentRef())).update();
        if (n > 0) {
            audit.record(AuditEntry.of(CheckService.MODULE, "assignment-rules", "CHECK_RULE_" + status).object("CheckAssignmentRule", e.documentRef())
                    .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
        }
    }

    record Preview(String dvNo, String bankAccount, String bankAccountName, String glAccount, String ruleCode, String ruleName, boolean byRule) {
    }

    /** The bank account a voucher's check goes to on {@code date}, and the rule that says so (none: the preparer chooses). */
    @Transactional(readOnly = true)
    public Preview preview(DisbursementApi.Payable dv, LocalDate date) {
        access.requireRecord(CheckService.READ, dv.orgUnitId(), dv.fundCode(), "Voucher");
        var m = resolve(dv, date);
        if (m.isEmpty()) {
            return new Preview(dv.dvNo(), null, null, null, null, null, false);
        }
        var bank = banks.findById(m.get().bankAccountId()).orElseThrow();
        return new Preview(dv.dvNo(), bank.code(), bank.accountName(), bank.glAccountCode(), m.get().ruleCode(), m.get().name(), true);
    }

    // --- helpers ---

    private List<Map<String, Object>> list(String value) {
        try {
            return json.readValue(value, new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static Map<String, String> names(List<Option> options) {
        var m = new LinkedHashMap<String, String>();
        options.forEach(o -> m.put(o.code(), o.name()));
        return m;
    }

    private String name(Long id) {
        return id == null ? null : users.find(id).map(UserDirectory.UserRef::displayName).orElse(null);
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static BigDecimal two(BigDecimal v) {
        return CheckControls.two(v);
    }

    static String words(String code) {
        if (code == null || code.isBlank()) {
            return code;
        }
        var s = code.trim().replace('_', ' ').replace('-', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static String required(String s, String message, int max) {
        if (s == null || s.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", message);
        }
        if (s.trim().length() > max) {
            throw new Errors.RuleViolation("TOO_LONG", message + " in at most " + max + " characters");
        }
        return s.trim();
    }
}
