package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Chart of accounts (TOR 3.1-3.7, 1.9-1.11): multi-level, alphanumeric codes, descriptions up to 1,000 characters,
 * activation/deactivation, and effective-dated versions so history is never rewritten. Every new account and every
 * change is a request approved through the {@value #WORKFLOW} workflow by someone other than the requester (SOD-06).
 * Accounts are never deleted (TOR 3.5): they are deactivated from a date.
 */
@Service
class ChartService {

    static final String READ = "acct:coa:read";
    static final String MANAGE = "acct:coa:manage";
    static final String WORKFLOW = "ACCT_COA_CHANGE";
    static final String DELETE = "acct:coa:delete";
    static final String DELETE_WORKFLOW = "ACCT_COA_DELETE";
    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9.\\-]{0,49}");

    private final AccountRepository accounts;
    private final AccountVersionRepository versions;
    private final AccountChangeRepository changes;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final JdbcClient jdbc;
    private final CodeStructure structure;
    private final UserDirectory users;

    ChartService(AccountRepository accounts, AccountVersionRepository versions, AccountChangeRepository changes,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, JdbcClient jdbc, CodeStructure structure, UserDirectory users) {
        this.structure = structure;
        this.users = users;
        this.accounts = accounts;
        this.versions = versions;
        this.changes = changes;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
        this.jdbc = jdbc;
    }

    /** Full specification of an account version. Null fields in a CHANGE keep the current value. */
    /** {@code contra}: the account's normal balance is the opposite of its type's (set when the account is created). */
    record AccountSpec(String code, String type, String name, String parentCode, Boolean moveToRoot, Boolean postable,
            Boolean controlAccount, String subledgerType, Boolean active, LocalDate effectiveFrom, String reason, Boolean contra) {

        AccountSpec(String code, String type, String name, String parentCode, Boolean moveToRoot, Boolean postable, Boolean controlAccount,
                String subledgerType, Boolean active, LocalDate effectiveFrom, String reason) {
            this(code, type, name, parentCode, moveToRoot, postable, controlAccount, subledgerType, active, effectiveFrom, reason, null);
        }
    }

    /** {@code normalBalance}: DEBIT or CREDIT, from the type and whether the account is a contra account. */
    record AccountNode(UUID id, String code, String name, String type, String parentCode, boolean postable,
            boolean controlAccount, String subledgerType, boolean active, LocalDate validFrom, boolean contra, String normalBalance) {
    }

    record VersionView(String name, String parentCode, boolean postable, boolean controlAccount, String subledgerType,
            boolean active, LocalDate validFrom, LocalDate validTo, String changeReason) {
    }

    record ChangeView(UUID id, String accountCode, String kind, String status, String reason, AccountSpec spec,
            java.time.Instant requestedAt) {
    }

    /** What posting needs about an account on a date. */
    record Resolved(long accountId, Account account, AccountVersion version) {
        JournalRules.AccountState state() {
            return new JournalRules.AccountState(account.getCode(), version.isActive(), version.isPostable(),
                    version.isControlAccount());
        }
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public List<AccountNode> chart(LocalDate asOf) {
        access.require(READ);
        var date = asOf == null ? clock.today() : asOf;
        var effective = versions.findEffective(date);
        var byId = new HashMap<Long, Account>();
        accounts.findAllById(effective.stream().map(AccountVersion::getAccountId).toList()).forEach(a -> byId.put(a.getId(), a));
        return effective.stream().map(v -> node(byId.get(v.getAccountId()), v, byId))
                .sorted(Comparator.comparing(AccountNode::code)).toList();
    }

    @Transactional(readOnly = true)
    public List<VersionView> history(String code) {
        access.require(READ);
        var account = accounts.findByCode(code).orElseThrow(() -> new Errors.NotFound("Account " + code));
        return versions.findByAccountIdOrderByValidFromAsc(account.getId()).stream()
                .map(v -> new VersionView(v.getName(), codeOf(v.getParentAccountId()), v.isPostable(), v.isControlAccount(),
                        v.getSubledgerType(), v.isActive(), v.getValidFrom(), v.getValidTo(), v.getChangeReason()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ChangeView> pendingChanges() {
        access.require(READ);
        return changes.findByStatusOrderByRequestedAtAsc(AccountChange.Status.PENDING_APPROVAL).stream()
                .map(this::changeView).toList();
    }

    @Transactional(readOnly = true)
    Optional<Resolved> resolve(String code, LocalDate date) {
        return accounts.findByCode(code).flatMap(a -> versions.findEffective(a.getId(), date).map(v -> new Resolved(a.getId(), a, v)));
    }

    @Transactional(readOnly = true)
    Optional<Resolved> resolve(long accountId, LocalDate date) {
        return accounts.findById(accountId).flatMap(a -> versions.findEffective(a.getId(), date).map(v -> new Resolved(a.getId(), a, v)));
    }

    /** The account's latest version (scheduled ones included), without a permission check: for the chart changes upload. */
    @Transactional(readOnly = true)
    Optional<AccountNode> latest(String code) {
        return accounts.findByCode(code).flatMap(a -> {
            var h = versions.findByAccountIdOrderByValidFromAsc(a.getId());
            return h.isEmpty() ? Optional.<AccountNode>empty() : Optional.of(node(a, h.get(h.size() - 1), Map.of()));
        });
    }

    @Transactional(readOnly = true)
    boolean exists(String code) {
        return accounts.findByCode(code).isPresent() || changes.existsByAccountCodeAndStatus(code, AccountChange.Status.PENDING_APPROVAL);
    }

    @Transactional(readOnly = true)
    Map<Long, String> codes(Set<Long> ids) {
        var out = new HashMap<Long, String>();
        accounts.findAllById(ids).forEach(a -> out.put(a.getId(), a.getCode()));
        return out;
    }

    // --- change requests ---

    @Transactional
    public ChangeView requestCreate(AccountSpec spec) {
        access.require(MANAGE);
        var code = normalizeCode(spec.code());
        if (accounts.findByCode(code).isPresent() || changes.existsByAccountCodeAndStatus(code, AccountChange.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("ACCOUNT_EXISTS", "Account " + code + " already exists or has a pending request");
        }
        var normalized = new AccountSpec(code, spec.type(), spec.name(), blankToNull(spec.parentCode()), false,
                spec.postable() == null || spec.postable(), Boolean.TRUE.equals(spec.controlAccount()), blankToNull(spec.subledgerType()),
                spec.active() == null || spec.active(), spec.effectiveFrom() == null ? clock.today() : spec.effectiveFrom(), spec.reason());
        var problems = validateCreate(normalized, Set.of());
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_ACCOUNT", "The account is not valid", problems);
        }
        return submit(code, AccountChange.Kind.CREATE, normalized, WORKFLOW);
    }

    @Transactional
    public ChangeView requestChange(String code, AccountSpec spec) {
        access.require(MANAGE);
        var account = accounts.findByCode(code).orElseThrow(() -> new Errors.NotFound("Account " + code));
        if (changes.existsByAccountCodeAndStatus(code, AccountChange.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("CHANGE_PENDING", "Account " + code + " already has a pending change");
        }
        var from = spec.effectiveFrom() == null ? clock.today() : spec.effectiveFrom();
        var normalized = new AccountSpec(code, account.getType().name(), spec.name(), blankToNull(spec.parentCode()),
                Boolean.TRUE.equals(spec.moveToRoot()), spec.postable(), spec.controlAccount(), blankToNull(spec.subledgerType()),
                spec.active(), from, spec.reason());
        var problems = validateChange(account, normalized);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_CHANGE", "The change is not valid", problems);
        }
        return submit(code, AccountChange.Kind.CHANGE, normalized, WORKFLOW);
    }

    private ChangeView submit(String code, AccountChange.Kind kind, AccountSpec spec, String workflowType) {
        if (spec.reason() == null || spec.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the reason and authority for the change");
        }
        var change = changes.save(new AccountChange(code, kind, toJson(spec), currentUser.requireId(), clock.now(), spec.reason().trim()));
        audit.record(AuditEntry.of("accounting", "coa", "COA_CHANGE_REQUESTED").object("AccountChange", change.getPublicId())
                .reason(spec.reason()).after(spec).build());
        workflow.start(new WorkflowApi.StartRequest(workflowType, change.getPublicId().toString(),
                (kind == AccountChange.Kind.CREATE ? "New account " : kind == AccountChange.Kind.DELETE ? "Delete account " : "Change account ") + code
                        + (spec.name() == null ? "" : " — " + abbreviate(spec.name())),
                null, null, null, null, Set.of()));
        return changeView(change);
    }

    /** Applies or closes a change when its workflow ends (approver's transaction). */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var change = changes.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var spec = fromJson(change.getPayloadJson());
                if (change.getKind() == AccountChange.Kind.CREATE) {
                    var problems = validateCreate(spec, Set.of()); // re-check: the chart may have changed since
                    if (!problems.isEmpty()) {
                        throw new Errors.RuleViolation("INVALID_ACCOUNT", "The account is no longer valid", problems);
                    }
                    createUnchecked(spec, "COA_ACCOUNT_CREATED");
                } else if (change.getKind() == AccountChange.Kind.DELETE) {
                    deleteApproved(change, e.actorUserId());
                } else {
                    applyChange(spec);
                }
                change.decide(AccountChange.Status.APPLIED, e.actorUserId(), clock.now(), e.reason());
            }
            case REJECTED, RETURNED -> change.decide(AccountChange.Status.REJECTED, e.actorUserId(), clock.now(), e.reason());
            case CANCELLED -> change.decide(AccountChange.Status.WITHDRAWN, null, clock.now(), e.reason());
        }
    }

    /** Creates an account without a permission check: for an approved change request or an approved import. */
    @Transactional
    AccountNode createUnchecked(AccountSpec spec, String auditAction) {
        var by = currentUser.requireId();
        var account = accounts.save(new Account(spec.code(), Account.Type.valueOf(spec.type()), Boolean.TRUE.equals(spec.contra()), clock.now(), by));
        Long parentId = spec.parentCode() == null ? null : accounts.findByCode(spec.parentCode()).orElseThrow().getId();
        var v = versions.save(new AccountVersion(account.getId(), spec.name().trim(), parentId, spec.postable(), spec.controlAccount(),
                spec.subledgerType(), spec.active(), spec.effectiveFrom(), spec.reason(), clock.now(), by));
        var node = node(account, v, Map.of());
        audit.record(AuditEntry.of("accounting", "coa", auditAction).object("Account", account.getCode()).after(node).build());
        return node;
    }

    /** Checks a change of an existing account (the chart changes import). */
    List<DomainException.Violation> validateChangeOf(AccountSpec s) {
        return validateChange(accounts.findByCode(s.code()).orElseThrow(), s);
    }

    /** Applies a change without a permission check: for an approved import. */
    @Transactional
    void applyChangeUnchecked(AccountSpec spec) {
        applyChange(spec);
    }

    private void applyChange(AccountSpec spec) {
        var account = accounts.findByCode(spec.code()).orElseThrow();
        var problems = validateChange(account, spec);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_CHANGE", "The change is no longer valid", problems);
        }
        var history = versions.findByAccountIdOrderByValidFromAsc(account.getId());
        var latest = history.get(history.size() - 1);
        Long parentId = Boolean.TRUE.equals(spec.moveToRoot()) ? null
                : spec.parentCode() == null ? latest.getParentAccountId() : accounts.findByCode(spec.parentCode()).orElseThrow().getId();
        var before = node(account, latest, Map.of());
        latest.endOn(spec.effectiveFrom().minusDays(1));
        var v = versions.save(new AccountVersion(account.getId(),
                spec.name() == null ? latest.getName() : spec.name().trim(), parentId,
                spec.postable() == null ? latest.isPostable() : spec.postable(),
                spec.controlAccount() == null ? latest.isControlAccount() : spec.controlAccount(),
                spec.subledgerType() == null ? latest.getSubledgerType() : spec.subledgerType(),
                spec.active() == null ? latest.isActive() : spec.active(), spec.effectiveFrom(), spec.reason(), clock.now(),
                currentUser.requireId()));
        audit.record(AuditEntry.of("accounting", "coa", "COA_ACCOUNT_CHANGED").object("Account", account.getCode())
                .severity(AuditEntry.Severity.MEDIUM).before(before).after(node(account, v, Map.of())).build());
    }

    // --- deletion (TOR 3.5) ---

    /**
     * Requests deletion of an account created in error: only by a holder of {@value #DELETE}, approved through
     * {@value #DELETE_WORKFLOW} by someone else, and only while nothing uses it. An account that was ever used is
     * deactivated instead; its history stays.
     */
    @Transactional
    public ChangeView requestDelete(String code, String reason) {
        access.require(DELETE);
        var account = accounts.findByCode(code).orElseThrow(() -> new Errors.NotFound("Account " + code));
        if (changes.existsByAccountCodeAndStatus(code, AccountChange.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("CHANGE_PENDING", "Account " + code + " already has a pending request");
        }
        var blockers = deletionBlockers(account);
        if (!blockers.isEmpty()) {
            throw new Errors.RuleViolation("ACCOUNT_IN_USE", "Account " + code + " cannot be deleted; deactivate it instead",
                    blockers.stream().map(b -> v("code", "ACCOUNT_IN_USE", b)).toList());
        }
        var latest = versions.findByAccountIdOrderByValidFromAsc(account.getId());
        var name = latest.isEmpty() ? null : latest.get(latest.size() - 1).getName();
        return submit(code, AccountChange.Kind.DELETE, new AccountSpec(code, account.getType().name(), name, null, false, null, null, null,
                null, clock.today(), reason == null ? null : reason.trim()), DELETE_WORKFLOW);
    }

    /** What stops the account from being deleted; empty when it may be. */
    @Transactional(readOnly = true)
    public List<String> deletionBlockers(String code) {
        access.require(READ);
        return deletionBlockers(accounts.findByCode(code).orElseThrow(() -> new Errors.NotFound("Account " + code)));
    }

    private List<String> deletionBlockers(Account account) {
        var out = new ArrayList<String>();
        long id = account.getId();
        var lines = jdbc.sql("SELECT COUNT(*) FROM acct.journal_line WHERE account_id = :id").param("id", id).query(Long.class).single();
        if (lines > 0) {
            out.add("It is used on " + lines + " journal line(s), drafts included");
        }
        if (hasPostings(id)) {
            out.add("It has ledger balances");
        }
        var children = jdbc.sql("SELECT COUNT(DISTINCT account_id) FROM acct.account_version WHERE parent_account_id = :id")
                .param("id", id).query(Long.class).single();
        if (children > 0) {
            out.add("It is, or was, the parent of " + children + " account(s)");
        }
        // every other table that points at the account (budgets, rules, bank accounts, assets …)
        var refs = jdbc.sql("""
                SELECT s.name, t.name, c.name FROM sys.foreign_key_columns k
                JOIN sys.tables t ON t.object_id = k.parent_object_id JOIN sys.schemas s ON s.schema_id = t.schema_id
                JOIN sys.columns c ON c.object_id = k.parent_object_id AND c.column_id = k.parent_column_id
                WHERE k.referenced_object_id = OBJECT_ID('acct.account')
                  AND NOT (s.name = 'acct' AND t.name IN ('account_version', 'journal_line', 'gl_balance'))""")
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).list();
        for (var r : refs) {
            var n = jdbc.sql("SELECT COUNT(*) FROM " + quote(r[0]) + "." + quote(r[1]) + " WHERE " + quote(r[2]) + " = :id")
                    .param("id", id).query(Long.class).single();
            if (n > 0) {
                out.add("It is referred to by " + n + " record(s) in " + r[0] + "." + r[1]);
            }
        }
        // account codes kept as text (settings, posting rules, bank accounts …)
        var textRefs = jdbc.sql("""
                SELECT s.name, t.name, c.name FROM sys.columns c
                JOIN sys.tables t ON t.object_id = c.object_id JOIN sys.schemas s ON s.schema_id = t.schema_id
                JOIN sys.types ty ON ty.user_type_id = c.user_type_id
                WHERE ty.name IN ('nvarchar', 'varchar') AND c.max_length BETWEEN 1 AND 200
                  AND (c.name LIKE '%account_code' OR c.name LIKE '%gl_account%' OR c.name LIKE '%account_code_%')
                  AND NOT (s.name = 'acct' AND t.name IN ('account', 'account_change', 'account_deleted'))""")
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).list();
        for (var r : textRefs) {
            var n = jdbc.sql("SELECT COUNT(*) FROM " + quote(r[0]) + "." + quote(r[1]) + " WHERE " + quote(r[2]) + " = :code")
                    .param("code", account.getCode()).query(Long.class).single();
            if (n > 0) {
                out.add("It is named in " + n + " record(s) of " + r[0] + "." + r[1]);
            }
        }
        var settings = jdbc.sql("SELECT COUNT(*) FROM cfg.config_version WHERE status IN ('APPROVED', 'PENDING_APPROVAL') AND value_text LIKE :p")
                .param("p", "%\"" + account.getCode() + "\"%").query(Long.class).single();
        if (settings > 0) {
            out.add("It is named in " + settings + " setting version(s)");
        }
        return out;
    }

    private static String quote(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    /** Deletes the account on approval: re-checked, archived with its versions and the request, then removed. */
    private void deleteApproved(AccountChange change, Long approver) {
        var account = accounts.findByCode(change.getAccountCode()).orElseThrow(() -> new Errors.NotFound("Account " + change.getAccountCode()));
        var blockers = deletionBlockers(account);
        if (!blockers.isEmpty()) {
            throw new Errors.RuleViolation("ACCOUNT_IN_USE", "Account " + account.getCode() + " is now in use and cannot be deleted",
                    blockers.stream().map(b -> v("code", "ACCOUNT_IN_USE", b)).toList());
        }
        var history = versions.findByAccountIdOrderByValidFromAsc(account.getId()).stream()
                .map(x -> new VersionView(x.getName(), codeOf(x.getParentAccountId()), x.isPostable(), x.isControlAccount(), x.getSubledgerType(),
                        x.isActive(), x.getValidFrom(), x.getValidTo(), x.getChangeReason()))
                .toList();
        var snapshot = new java.util.LinkedHashMap<String, Object>();
        snapshot.put("code", account.getCode());
        snapshot.put("type", account.getType().name());
        snapshot.put("contra", account.isContra());
        snapshot.put("versions", history);
        snapshot.put("reason", change.getReason());
        String snapshotJson;
        try {
            snapshotJson = json.writeValueAsString(snapshot);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
        jdbc.sql("""
                INSERT INTO acct.account_deleted (account_code, account_type, snapshot_json, change_id, requested_by, approved_by, deleted_at)
                VALUES (:code, :type, :snap, :change, :by, :approver, :at)""")
                .param("code", account.getCode()).param("type", account.getType().name()).param("snap", snapshotJson)
                .param("change", change.getId()).param("by", change.getRequestedBy()).param("approver", approver)
                .param("at", java.time.LocalDateTime.ofInstant(clock.now(), java.time.ZoneOffset.UTC)).update();
        jdbc.sql("EXEC sp_set_session_context @key = N'fas.coa.delete', @value = :code").param("code", account.getCode()).update();
        try {
            jdbc.sql("DELETE FROM acct.account_version WHERE account_id = :id").param("id", account.getId()).update();
            jdbc.sql("DELETE FROM acct.account WHERE id = :id").param("id", account.getId()).update();
        } finally {
            jdbc.sql("EXEC sp_set_session_context @key = N'fas.coa.delete', @value = NULL").update();
        }
        accounts.flush();
        audit.record(AuditEntry.of("accounting", "coa", "COA_ACCOUNT_DELETED").object("Account", account.getCode())
                .severity(AuditEntry.Severity.HIGH).reason(change.getReason()).before(snapshot).build());
    }

    /** Accounts deleted through approved requests, with what they were (TOR 3.4: the record is kept). */
    record DeletedAccount(String code, String type, String name, String requestedBy, String approvedBy, java.time.Instant deletedAt, String reason) {
    }

    @Transactional(readOnly = true)
    public List<DeletedAccount> deleted() {
        access.require(READ);
        return jdbc.sql("""
                SELECT d.account_code, d.account_type, d.snapshot_json, d.requested_by, d.approved_by, d.deleted_at, c.reason
                FROM acct.account_deleted d JOIN acct.account_change c ON c.id = d.change_id ORDER BY d.deleted_at DESC""")
                .query((rs, n) -> {
                    String name = null;
                    try {
                        var versionsNode = json.readTree(rs.getString(3)).path("versions");
                        name = versionsNode.isEmpty() ? null : versionsNode.get(versionsNode.size() - 1).path("name").asText(null);
                    } catch (JsonProcessingException ex) {
                        // the code is still shown
                    }
                    return new DeletedAccount(rs.getString(1), rs.getString(2), name, userName(rs.getLong(4)), userName(rs.getLong(5)),
                            utcInstant(rs, 6), rs.getString(7));
                }).list();
    }

    // --- version control (TOR 3.4, 3.7) ---

    /** The first hard-closed period between {@code from} and today, when {@code from} is in the past. */
    private Optional<String> closedPeriodSince(LocalDate from) {
        var today = clock.today();
        if (from == null || !from.isBefore(today)) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT TOP 1 name FROM acct.accounting_period
                WHERE status = 'HARD_CLOSED' AND end_date >= :from AND start_date <= :today ORDER BY start_date""")
                .param("from", from).param("today", today).query(String.class).optional();
    }

    /** One request about an account: who asked, who decided and when (the chart's audit log, TOR 3.7). */
    record ChangeLogEntry(UUID id, String kind, String status, String reason, AccountSpec spec, String requestedBy,
            java.time.Instant requestedAt, String decidedBy, java.time.Instant decidedAt, String decisionReason) {
    }

    @Transactional(readOnly = true)
    public List<ChangeLogEntry> changeLog(String code) {
        access.require(READ);
        return jdbc.sql("""
                SELECT public_id, change_type, status, reason, payload_json, requested_by, requested_at, decided_by, decided_at, decision_reason
                FROM acct.account_change WHERE account_code = :code ORDER BY requested_at, id""").param("code", code)
                .query((rs, n) -> new ChangeLogEntry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4),
                        fromJson(rs.getString(5)), userName(rs.getLong(6)), utcInstant(rs, 7),
                        rs.getObject(8) == null ? null : userName(rs.getLong(8)),
                        utcInstant(rs, 9), rs.getString(10)))
                .list();
    }

    /** How an account differs between two dates of the chart. */
    record ChartDifference(String code, String kind, String nameBefore, String nameAfter, String parentBefore, String parentAfter,
            List<String> details) {
    }

    /**
     * Compares the chart as it stood on {@code from} with the chart on {@code to} (TOR 3.7: versions are comparable),
     * e.g. this year's chart with last year's, or today's with a scheduled revision.
     */
    @Transactional(readOnly = true)
    public List<ChartDifference> compare(LocalDate from, LocalDate to) {
        access.require(READ);
        var before = new HashMap<String, AccountNode>();
        chart(from).forEach(n -> before.put(n.code(), n));
        var after = new HashMap<String, AccountNode>();
        chart(to).forEach(n -> after.put(n.code(), n));
        var codes = new java.util.TreeSet<String>();
        codes.addAll(before.keySet());
        codes.addAll(after.keySet());
        var out = new ArrayList<ChartDifference>();
        for (var code : codes) {
            var a = before.get(code);
            var b = after.get(code);
            if (a == null) {
                out.add(new ChartDifference(code, "ADDED", null, b.name(), null, b.parentCode(), List.of("Added from " + b.validFrom())));
                continue;
            }
            if (b == null) {
                out.add(new ChartDifference(code, "REMOVED", a.name(), null, a.parentCode(), null, List.of("No longer in the chart on " + to)));
                continue;
            }
            var details = new ArrayList<String>();
            String kind = null;
            if (!a.name().equals(b.name())) {
                details.add("Title changed");
                kind = "RENAMED";
            }
            if (!java.util.Objects.equals(a.parentCode(), b.parentCode())) {
                details.add("Moved from " + (a.parentCode() == null ? "the top level" : a.parentCode()) + " to "
                        + (b.parentCode() == null ? "the top level" : b.parentCode()));
                kind = kind == null ? "MOVED" : kind;
            }
            if (a.active() != b.active()) {
                details.add(b.active() ? "Reactivated" : "Deactivated");
            }
            if (a.postable() != b.postable()) {
                details.add(b.postable() ? "Became a detail account" : "Became a summary account");
            }
            if (a.controlAccount() != b.controlAccount() || !java.util.Objects.equals(a.subledgerType(), b.subledgerType())) {
                details.add(b.controlAccount() ? "Control account for " + b.subledgerType() : "No longer a control account");
            }
            if (!details.isEmpty()) {
                out.add(new ChartDifference(code, kind == null ? "CHANGED" : kind, a.name(), b.name(), a.parentCode(), b.parentCode(), details));
            }
        }
        return out;
    }

    /** A version that takes effect after today: a scheduled change, already approved (TOR 3.7). */
    record ScheduledChange(String code, String name, LocalDate effectiveFrom, String reason, boolean newAccount) {
    }

    @Transactional(readOnly = true)
    public List<ScheduledChange> scheduled() {
        access.require(READ);
        return jdbc.sql("""
                SELECT a.code, v.name, v.valid_from, v.change_reason,
                       CASE WHEN EXISTS (SELECT 1 FROM acct.account_version e WHERE e.account_id = v.account_id AND e.valid_from < v.valid_from) THEN 0 ELSE 1 END
                FROM acct.account_version v JOIN acct.account a ON a.id = v.account_id
                WHERE v.valid_from > :today ORDER BY v.valid_from, a.code""").param("today", clock.today())
                .query((rs, n) -> new ScheduledChange(rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getString(4),
                        rs.getInt(5) == 1))
                .list();
    }

    /** Timestamps are kept in UTC (as JPA writes them, hibernate.jdbc.time_zone). */
    private static java.time.Instant utcInstant(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        var t = rs.getObject(i, java.time.LocalDateTime.class);
        return t == null ? null : t.toInstant(java.time.ZoneOffset.UTC);
    }

    private String userName(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("#" + id);
    }

    // --- validation ---

    /** @param earlierCodes codes created by earlier rows of the same import (may serve as parents) */
    List<DomainException.Violation> validateCreate(AccountSpec s, Set<String> earlierCodes) {
        var p = new ArrayList<DomainException.Violation>();
        if (s.code() == null || !CODE.matcher(s.code()).matches()) {
            p.add(v("code", "INVALID_CODE", "Codes are 1-50 characters: A-Z, 0-9, '.' and '-'"));
        }
        Account.Type type = null;
        try {
            type = Account.Type.valueOf(s.type());
        } catch (RuntimeException ex) {
            p.add(v("type", "INVALID_TYPE", "Type must be ASSET, LIABILITY, EQUITY, INCOME or EXPENSE"));
        }
        if (s.name() == null || s.name().isBlank() || s.name().length() > 1000) {
            p.add(v("name", "INVALID_NAME", "A name of 1-1000 characters is required"));
        }
        if (Boolean.TRUE.equals(s.controlAccount()) && (s.subledgerType() == null || s.subledgerType().isBlank())) {
            p.add(v("subledgerType", "REQUIRED", "A control account needs its subledger type (e.g. SUPPLIER, AGENT, EMPLOYEE)"));
        }
        if (s.code() != null && jdbc.sql("SELECT COUNT(*) FROM acct.account_deleted WHERE account_code = :c").param("c", s.code())
                .query(Long.class).single() > 0) {
            p.add(v("code", "CODE_DELETED", "Code " + s.code() + " belonged to a deleted account; its record is kept, so use another code"));
        }
        if (s.code() != null && CODE.matcher(s.code()).matches()) {
            var rules = structure.on(s.effectiveFrom() == null ? clock.today() : s.effectiveFrom());
            rules.ifPresent(r -> CodeStructure.problems(r, s.code(), s.type(), s.parentCode()).forEach(m -> p.add(v("code", "CODE_STRUCTURE", m))));
        }
        if (s.parentCode() != null && !earlierCodes.contains(s.parentCode())) {
            var parent = resolve(s.parentCode(), s.effectiveFrom());
            if (parent.isEmpty()) {
                p.add(v("parentCode", "UNKNOWN_PARENT", "Parent " + s.parentCode() + " does not exist on " + s.effectiveFrom()));
            } else {
                if (parent.get().version().isPostable()) {
                    p.add(v("parentCode", "PARENT_POSTABLE", "Parent " + s.parentCode() + " takes entries; only summary accounts can have children"));
                }
                if (type != null && parent.get().account().getType() != type) {
                    p.add(v("type", "TYPE_MISMATCH", "An account must have the same type as its parent (" + parent.get().account().getType() + ")"));
                }
            }
        }
        return p;
    }

    private List<DomainException.Violation> validateChange(Account account, AccountSpec s) {
        var p = new ArrayList<DomainException.Violation>();
        var history = versions.findByAccountIdOrderByValidFromAsc(account.getId());
        var latest = history.get(history.size() - 1);
        if (latest.getValidTo() != null) {
            p.add(v("code", "ACCOUNT_ENDED", "The account's last version ended on " + latest.getValidTo()));
            return p;
        }
        if (!s.effectiveFrom().isAfter(latest.getValidFrom())) {
            p.add(v("effectiveFrom", "EFFECTIVE_DATE_TOO_EARLY", "A change must take effect after " + latest.getValidFrom()
                    + "; history is not rewritten"));
        }
        if (s.name() != null && (s.name().isBlank() || s.name().length() > 1000)) {
            p.add(v("name", "INVALID_NAME", "Names are 1-1000 characters"));
        }
        closedPeriodSince(s.effectiveFrom()).ifPresent(name -> p.add(v("effectiveFrom", "CLOSED_PERIOD",
                "A change dated " + s.effectiveFrom() + " would alter " + name + ", which is hard-closed and already reported;"
                        + " date it after the closed periods")));
        if (s.parentCode() != null) {
            if (s.parentCode().equals(account.getCode())) {
                p.add(v("parentCode", "OWN_PARENT", "An account cannot be its own parent"));
            } else {
                var parent = resolve(s.parentCode(), s.effectiveFrom());
                if (parent.isEmpty() || parent.get().version().isPostable() || parent.get().account().getType() != account.getType()) {
                    p.add(v("parentCode", "INVALID_PARENT", "The parent must be a summary account of the same type that exists on "
                            + s.effectiveFrom()));
                } else if (isAncestorOrSelf(account.getId(), parent.get().accountId(), s.effectiveFrom())) {
                    p.add(v("parentCode", "CYCLE", "An account cannot be placed under one of its own sub-accounts"));
                }
            }
        }
        if (Boolean.FALSE.equals(s.postable()) && latest.isPostable() && hasPostings(account.getId())) {
            p.add(v("postable", "HAS_POSTINGS", "The account has postings; it cannot become a summary account"));
        }
        if (Boolean.TRUE.equals(s.postable()) && !latest.isPostable() && versions.hasChildrenOnOrAfter(account.getId(), s.effectiveFrom())) {
            p.add(v("postable", "HAS_CHILDREN", "Move its sub-accounts first; a summary account with children cannot take entries"));
        }
        var control = s.controlAccount() == null ? latest.isControlAccount() : s.controlAccount();
        var subledger = s.subledgerType() == null ? latest.getSubledgerType() : s.subledgerType();
        if (control && (subledger == null || subledger.isBlank())) {
            p.add(v("subledgerType", "REQUIRED", "A control account needs its subledger type"));
        }
        return p;
    }

    /** True if {@code candidate} is {@code account} itself or lies below it on {@code date}. */
    private boolean isAncestorOrSelf(long account, long candidate, LocalDate date) {
        var parents = new HashMap<Long, Long>();
        versions.findEffective(date).forEach(v -> parents.put(v.getAccountId(), v.getParentAccountId()));
        Long cur = candidate;
        var guard = 0;
        while (cur != null && guard++ < 10_000) {
            if (cur == account) {
                return true;
            }
            cur = parents.get(cur);
        }
        return false;
    }

    private boolean hasPostings(long accountId) {
        return jdbc.sql("SELECT COUNT(*) FROM acct.gl_balance WHERE account_id = :id").param("id", accountId)
                .query(Long.class).single() > 0;
    }

    // --- helpers ---

    private AccountNode node(Account a, AccountVersion v, Map<Long, Account> byId) {
        var parentCode = v.getParentAccountId() == null ? null
                : byId.containsKey(v.getParentAccountId()) ? byId.get(v.getParentAccountId()).getCode() : codeOf(v.getParentAccountId());
        return new AccountNode(a.getPublicId(), a.getCode(), v.getName(), a.getType().name(), parentCode, v.isPostable(),
                v.isControlAccount(), v.getSubledgerType(), v.isActive(), v.getValidFrom(), a.isContra(), a.debitNormal() ? "DEBIT" : "CREDIT");
    }

    private String codeOf(Long id) {
        return id == null ? null : accounts.findById(id).map(Account::getCode).orElse(null);
    }

    private ChangeView changeView(AccountChange c) {
        return new ChangeView(c.getPublicId(), c.getAccountCode(), c.getKind().name(), c.getStatus().name(), c.getReason(),
                fromJson(c.getPayloadJson()), c.getRequestedAt());
    }

    static String normalizeCode(String code) {
        return code == null ? null : code.trim().toUpperCase();
    }

    private String toJson(AccountSpec s) {
        try {
            return json.writeValueAsString(s);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private AccountSpec fromJson(String s) {
        try {
            return json.readValue(s, AccountSpec.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase();
    }

    private static String abbreviate(String s) {
        return s.length() <= 80 ? s : s.substring(0, 77) + "...";
    }
}
