package ph.gov.pcso.fas.cashmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.TransferControls;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Transfer limits and the transfer exception log (TOR 1.20). The treasurer proposes a limit for one bank account, for
 * all accounts of a fund, or for every account: the most per transfer, the most per day out of one account, the
 * accounts allowed to receive, and the cut-off time after which a transfer dated today is refused. It takes effect on
 * its effective date once another person approves it ({@value #WORKFLOW}); earlier versions are kept. The limit for a
 * transfer is the latest approved one in force on the transfer date for its source account, else for the account's
 * fund, else for all accounts. Larger amounts also need higher approval levels: the amount bands of the transfer
 * workflows (CASH_FUND_TRANSFER, AR_REMITTANCE_TRANSFER) add the Finance head and the General Manager from set amounts.
 * Every refused attempt is logged in its own transaction (so it survives the refusal) and resolved with a note.
 */
@Service
class TransferLimits implements TransferControls {

    static final String MANAGE = "cash:limit:manage";
    static final String APPROVE = "cash:limit:approve";
    static final String RESOLVE = "cash:transfer:approve";
    static final String WORKFLOW = "CASH_TRANSFER_LIMIT";
    private static final Logger LOG = LoggerFactory.getLogger(TransferLimits.class);

    private final JdbcClient jdbc;
    private final BankAccountRepository banks;
    private final WorkflowApi workflow;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate separate;

    TransferLimits(JdbcClient jdbc, BankAccountRepository banks, WorkflowApi workflow, ObjectMapper json, AccessGuard access, CurrentUser currentUser,
            UserDirectory users, BusinessClock clock, AuditTrail audit, PlatformTransactionManager txm) {
        this.separate = new TransactionTemplate(txm);
        this.separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.jdbc = jdbc;
        this.banks = banks;
        this.workflow = workflow;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    /** The scope of a limit: {@code ACCOUNT} (one bank account), {@code FUND} (every account of a fund) or {@code ALL}. */
    record LimitInput(String scope, UUID bankAccountId, String fundCode, BigDecimal perTransactionMax, BigDecimal dailyMax,
            List<String> allowedCounterparties, LocalTime cutoffTime, LocalDate effectiveFrom, String reason) {
    }

    record LimitView(UUID id, String scope, String bankAccount, String fundCode, BigDecimal perTransactionMax, BigDecimal dailyMax,
            List<String> allowedCounterparties, LocalTime cutoffTime, LocalDate effectiveFrom, String status, boolean inForce, String reason,
            String proposedBy, Instant proposedAt, String decidedBy, Instant decidedAt, String decisionReason) {
    }

    /** @param withoutLimit active peso accounts that no approved limit covers today */
    record LimitsSummary(List<LimitView> limits, List<String> withoutLimit) {
    }

    record ExceptionView(UUID id, Instant occurredAt, String transferKind, String ruleCode, String message, String fromAccount, String toAccount,
            BigDecimal amount, LocalDate transferDate, String details, String user, String transactionRef, boolean resolved, String resolvedBy,
            Instant resolvedAt, String resolutionNote) {
    }

    record ExceptionSummary(long open, long resolved, List<ExceptionView> items) {
    }

    /** Filters of the exception log. */
    record Filter(String status, LocalDate from, LocalDate to, String kind, String rule, String account) {
    }

    private record Limit(long id, String scope, BigDecimal perTxn, BigDecimal daily, String allowed, LocalTime cutoff, LocalDate from) {
    }

    // --- enforcement ---

    @Override
    @Transactional
    public void enforce(Attempt a) {
        if (a.fromAccountId() == null || a.amount() == null) {
            return;
        }
        var from = banks.findById(a.fromAccountId()).orElse(null);
        if (from == null) {
            return;
        }
        var date = a.transferDate() == null ? clock.today() : a.transferDate();
        var limit = limitFor(from.getId(), from.getFundCode(), date).orElse(null);
        if (limit == null) {
            return;
        }
        var where = " (limit of " + scopeText(limit.scope(), from.getCode(), from.getFundCode()) + ", in force from " + limit.from() + ")";
        Errors.RuleViolation breach = null;
        if (limit.perTxn() != null && a.amount().compareTo(limit.perTxn()) > 0) {
            breach = new Errors.RuleViolation("TRANSFER_OVER_TRANSACTION_LIMIT", "The transfer of " + money(a.amount())
                    + " is over the most allowed per transfer out of " + from.getCode() + ", " + money(limit.perTxn()) + where);
        }
        if (breach == null && limit.daily() != null) {
            var today = jdbc.sql("""
                    SELECT COALESCE((SELECT SUM(amount) FROM cash.fund_transfer WHERE from_account_id = :a AND transfer_date = :d
                                     AND status IN ('PENDING_APPROVAL', 'POSTED')), 0)
                         + COALESCE((SELECT SUM(amount) FROM ar.remittance_transfer WHERE collecting_account_id = :a AND transfer_date = :d
                                     AND status IN ('PENDING', 'POSTED')), 0)""").param("a", from.getId()).param("d", date).query(BigDecimal.class).single();
            if (today.add(a.amount()).compareTo(limit.daily()) > 0) {
                breach = new Errors.RuleViolation("TRANSFER_OVER_DAILY_LIMIT", "Transfers out of " + from.getCode() + " on " + date + " would come to "
                        + money(today.add(a.amount())) + " (" + money(today) + " already requested or posted), over the daily limit of "
                        + money(limit.daily()) + where);
            }
        }
        if (breach == null && limit.allowed() != null && a.toAccountId() != null) {
            var to = banks.findById(a.toAccountId()).map(BankAccount::getCode).orElse("?");
            var allowed = codes(limit.allowed());
            if (allowed.stream().noneMatch(c -> c.equalsIgnoreCase(to))) {
                breach = new Errors.RuleViolation("TRANSFER_COUNTERPARTY_NOT_ALLOWED", to + " is not among the accounts allowed to receive transfers from "
                        + from.getCode() + " (" + String.join(", ", allowed) + ")" + where);
            }
        }
        if (breach == null && limit.cutoff() != null && date.equals(clock.today())) {
            var nowManila = clock.now().atZone(BusinessClock.BUSINESS_ZONE).toLocalTime();
            if (nowManila.isAfter(limit.cutoff())) {
                breach = new Errors.RuleViolation("TRANSFER_AFTER_CUTOFF", "Transfers out of " + from.getCode() + " dated today are requested before "
                        + limit.cutoff() + " (Manila time); date it the next banking day" + where);
            }
        }
        if (breach != null) {
            log(a, breach, limit.id());
            throw breach;
        }
    }

    @Override
    public void refused(Attempt a, DomainException e) {
        log(a, e, null);
    }

    /** Writes the refusal in a transaction of its own; never throws (a failure goes to the application log). */
    private void log(Attempt a, DomainException e, Long limitId) {
        try {
            separate.executeWithoutResult(s -> write(a, e, limitId));
        } catch (RuntimeException failure) {
            LOG.error("Could not record the refused transfer ({})", e.code(), failure);
        }
    }

    private void write(Attempt a, DomainException e, Long limitId) {
        var ctx = RequestContext.current();
        var rule = e.violations().isEmpty() ? e.code() : e.violations().get(0).code();
        var details = new LinkedHashMap<String, Object>();
        details.put("violations", e.violations());
        details.put("amount", a.amount());
        details.put("transferDate", a.transferDate());
        String text;
        try {
            text = json.writeValueAsString(details);
        } catch (IOException io) {
            text = null;
        }
        jdbc.sql("""
                INSERT INTO cash.transfer_exception (public_id, occurred_at, transfer_kind, rule_code, message, from_account_id, to_account_id, amount,
                    transfer_date, limit_id, details_json, user_id, transaction_ref, resolved)
                VALUES (:id, :at, :k, :rule, :msg, :from, :to, :amt, :d, :lim, :details, :u, :tx, 0)""")
                .param("id", UUID.randomUUID()).param("at", utc(clock.now())).param("k", a.kind().name()).param("rule", cut(rule, 60))
                .param("msg", cut(e.getMessage() == null ? e.code() : e.getMessage(), 2000)).param("from", a.fromAccountId(), Types.BIGINT)
                .param("to", a.toAccountId(), Types.BIGINT).param("amt", a.amount() == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(a.amount()))
                .param("d", a.transferDate()).param("lim", limitId, Types.BIGINT).param("details", text, Types.NVARCHAR)
                .param("u", ctx.actorUserId(), Types.BIGINT).param("tx", cut(ctx.correlationId(), 100), Types.NVARCHAR).update();
        audit.record(AuditEntry.of(CollectionService.MODULE, "transfers", "TRANSFER_REFUSED").object("BankAccount", String.valueOf(a.fromAccountId()))
                .severity(AuditEntry.Severity.MEDIUM).reason(cut(rule + ": " + e.getMessage(), 1000)).build());
    }

    private Optional<Limit> limitFor(long accountId, String fund, LocalDate date) {
        return jdbc.sql("""
                SELECT TOP 1 id, CASE WHEN bank_account_id IS NOT NULL THEN 'ACCOUNT' WHEN fund_code IS NOT NULL THEN 'FUND' ELSE 'ALL' END,
                    per_transaction_max, daily_max, allowed_counterparties, cutoff_time, effective_from
                FROM cash.transfer_limit
                WHERE status = 'APPROVED' AND effective_from <= :d AND (bank_account_id = :a OR fund_code = :f OR (bank_account_id IS NULL AND fund_code IS NULL))
                ORDER BY CASE WHEN bank_account_id IS NOT NULL THEN 0 WHEN fund_code IS NOT NULL THEN 1 ELSE 2 END, effective_from DESC, id DESC""")
                .param("d", date).param("a", accountId).param("f", fund)
                .query((rs, n) -> new Limit(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getString(5),
                        rs.getObject(6, LocalTime.class), rs.getObject(7, LocalDate.class))).optional();
    }

    // --- limits ---

    @Transactional(readOnly = true)
    public LimitsSummary limits() {
        var visible = access.requireAny(CollectionService.REPORT);
        // a branch user sees the limits of their offices' accounts and the fund-wide and entity-wide limits (Inc 164)
        var office = BankAccountDirectory.inScope(visible, "l.bank_account_id", "tlm");
        var today = clock.today();
        var rows = jdbc.sql("""
                SELECT l.id, l.public_id, CASE WHEN l.bank_account_id IS NOT NULL THEN 'ACCOUNT' WHEN l.fund_code IS NOT NULL THEN 'FUND' ELSE 'ALL' END,
                    b.code, l.fund_code, l.per_transaction_max, l.daily_max, l.allowed_counterparties, l.cutoff_time, l.effective_from, l.status, l.reason,
                    l.proposed_by, l.proposed_at, l.decided_by, l.decided_at, l.decision_reason, l.bank_account_id
                FROM cash.transfer_limit l LEFT JOIN cash.bank_account b ON b.id = l.bank_account_id
                WHERE l.bank_account_id IS NULL OR\s""" + office.sql() + """
                ORDER BY l.effective_from DESC, l.id DESC""").params(office.params()).query((rs, n) -> new Object[] {rs.getLong(1), new LimitView(rs.getObject(2, UUID.class),
                        rs.getString(3), rs.getString(4), rs.getString(5), two(rs.getBigDecimal(6)), two(rs.getBigDecimal(7)), codes(rs.getString(8)),
                        rs.getObject(9, LocalTime.class), rs.getObject(10, LocalDate.class), rs.getString(11), false, rs.getString(12),
                        name(rs.getObject(13, Long.class)), utc(rs.getObject(14, LocalDateTime.class)), name(rs.getObject(15, Long.class)),
                        utc(rs.getObject(16, LocalDateTime.class)), rs.getString(17))}).list();
        var inForce = new java.util.HashSet<Long>();
        var withoutLimit = new ArrayList<String>();
        for (var b : banks.findAllByOrderByCodeAsc()) {
            if (!b.active() || !"PHP".equals(b.getCurrencyCode()) || !visible.allows(b.getOrgUnitId(), b.getFundCode())) {
                continue;
            }
            var l = limitFor(b.getId(), b.getFundCode(), today);
            if (l.isPresent()) {
                inForce.add(l.get().id());
            } else {
                withoutLimit.add(b.getCode());
            }
        }
        withoutLimit.sort(String::compareTo);
        var views = rows.stream().map(r -> {
            var v = (LimitView) r[1];
            return inForce.contains((Long) r[0]) ? new LimitView(v.id(), v.scope(), v.bankAccount(), v.fundCode(), v.perTransactionMax(), v.dailyMax(),
                    v.allowedCounterparties(), v.cutoffTime(), v.effectiveFrom(), v.status(), true, v.reason(), v.proposedBy(), v.proposedAt(), v.decidedBy(),
                    v.decidedAt(), v.decisionReason()) : v;
        }).toList();
        return new LimitsSummary(views, withoutLimit);
    }

    /** Proposes a limit; it applies once another person approves it ({@value #WORKFLOW}). */
    @Transactional
    public LimitView propose(LimitInput in) {
        access.requireAny(MANAGE);
        var scope = in.scope() == null ? "" : in.scope().trim().toUpperCase(Locale.ROOT);
        Long accountId = null;
        String fund = null;
        String scopeLabel;
        Long orgUnit = null;
        switch (scope) {
            case "ACCOUNT" -> {
                var b = banks.findByPublicId(in.bankAccountId() == null ? new UUID(0, 0) : in.bankAccountId())
                        .orElseThrow(() -> new Errors.NotFound("Bank account"));
                access.requireRecord(MANAGE, b.getOrgUnitId(), b.getFundCode(), "Bank account");
                accountId = b.getId();
                fund = null;
                scopeLabel = "bank account " + b.getCode();
                orgUnit = b.getOrgUnitId();
            }
            case "FUND" -> {
                if (in.fundCode() == null || in.fundCode().isBlank()) {
                    throw new Errors.RuleViolation("FUND_REQUIRED", "Choose the fund");
                }
                fund = in.fundCode().trim();
                scopeLabel = "every account of the " + fund + " fund";
                access.require(MANAGE, AccessGuard.Scope.of(null, fund)); // every office's accounts of the fund: a grant not limited to offices
            }
            case "ALL" -> {
                access.require(MANAGE); // every account of every office: head office only (Inc 164)
                scopeLabel = "every bank account";
            }
            default -> throw new Errors.RuleViolation("SCOPE_REQUIRED", "Say whether the limit is for one bank account, a fund or every account");
        }
        var perTxn = positive(in.perTransactionMax(), "per transfer");
        var daily = positive(in.dailyMax(), "per day");
        if (perTxn != null && daily != null && daily.compareTo(perTxn) < 0) {
            throw new Errors.RuleViolation("DAILY_BELOW_TRANSACTION", "The daily limit cannot be less than the limit per transfer");
        }
        String allowed = null;
        if (in.allowedCounterparties() != null && !in.allowedCounterparties().isEmpty()) {
            var list = new ArrayList<String>();
            for (var c : in.allowedCounterparties()) {
                if (c == null || c.isBlank()) {
                    continue;
                }
                var b = banks.findByCode(c.trim()).orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ACCOUNT", "No bank account " + c.trim()));
                list.add(b.getCode());
            }
            allowed = list.isEmpty() ? null : String.join(",", list);
            if (allowed != null && allowed.length() > 2000) {
                throw new Errors.RuleViolation("TOO_MANY_ACCOUNTS", "List fewer accounts allowed to receive");
            }
        }
        if (perTxn == null && daily == null && allowed == null && in.cutoffTime() == null) {
            throw new Errors.RuleViolation("LIMIT_EMPTY", "Set at least one limit: per transfer, per day, accounts allowed to receive or cut-off time");
        }
        if (in.effectiveFrom() == null || in.effectiveFrom().isBefore(clock.today())) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE", "The limit takes effect today or later");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for the limit");
        }
        var pending = jdbc.sql("""
                SELECT COUNT(*) FROM cash.transfer_limit WHERE status = 'PENDING_APPROVAL'
                  AND ((:a IS NOT NULL AND bank_account_id = :a) OR (:f IS NOT NULL AND fund_code = :f)
                       OR (:a IS NULL AND :f IS NULL AND bank_account_id IS NULL AND fund_code IS NULL))""")
                .param("a", accountId, Types.BIGINT).param("f", fund, Types.NVARCHAR).query(Long.class).single();
        if (pending > 0) {
            throw new Errors.Conflict("LIMIT_PENDING", "A limit for " + scopeLabel + " is already waiting for approval");
        }
        var id = UUID.randomUUID();
        var now = utc(clock.now());
        jdbc.sql("""
                INSERT INTO cash.transfer_limit (public_id, bank_account_id, fund_code, per_transaction_max, daily_max, allowed_counterparties, cutoff_time,
                    effective_from, status, reason, proposed_by, proposed_at, row_version)
                VALUES (:id, :a, :f, :p, :d, :allowed, :cut, :from, 'PENDING_APPROVAL', :r, :by, :at, 0)""")
                .param("id", id).param("a", accountId, Types.BIGINT).param("f", fund, Types.NVARCHAR)
                .param("p", perTxn == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(perTxn))
                .param("d", daily == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(daily)).param("allowed", allowed, Types.NVARCHAR)
                .param("cut", in.cutoffTime() == null ? null : java.sql.Time.valueOf(in.cutoffTime().withSecond(0).withNano(0)), Types.TIME)
                .param("from", in.effectiveFrom()).param("r", in.reason().trim()).param("by", currentUser.requireId()).param("at", now).update();
        var summary = new StringBuilder("Transfer limit for ").append(scopeLabel).append(" from ").append(in.effectiveFrom());
        if (perTxn != null) {
            summary.append(": ").append(money(perTxn)).append(" per transfer");
        }
        if (daily != null) {
            summary.append(", ").append(money(daily)).append(" per day");
        }
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), summary.toString(), perTxn != null ? perTxn : daily, "PHP", fund,
                orgUnit, Set.of()));
        audit.record(AuditEntry.of(CollectionService.MODULE, "transfers", "TRANSFER_LIMIT_PROPOSED").object("TransferLimit", id).reason(in.reason())
                .after(Map.of("scope", scopeLabel, "perTransaction", perTxn == null ? "" : perTxn.toPlainString(), "daily",
                        daily == null ? "" : daily.toPlainString(), "allowed", allowed == null ? "" : allowed, "cutoff",
                        in.cutoffTime() == null ? "" : in.cutoffTime().toString(), "effectiveFrom", in.effectiveFrom().toString()))
                .build());
        return limits().limits().stream().filter(l -> l.id().equals(id)).findFirst().orElseThrow();
    }

    /** The approval outcome of a proposed limit (the approver must not be the proposer; the database checks it too). */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var status = switch (e.outcome()) {
            case APPROVED -> "APPROVED";
            case CANCELLED -> "WITHDRAWN";
            default -> "REJECTED";
        };
        var updated = jdbc.sql("""
                UPDATE cash.transfer_limit SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                WHERE public_id = :id AND status = 'PENDING_APPROVAL'""").param("s", status)
                .param("by", e.outcome() == WorkflowEvents.Outcome.CANCELLED ? null : e.actorUserId(), Types.BIGINT).param("at", utc(clock.now()))
                .param("r", e.reason(), Types.NVARCHAR).param("id", UUID.fromString(e.documentRef())).update();
        if (updated > 0) {
            audit.record(AuditEntry.of(CollectionService.MODULE, "transfers", "TRANSFER_LIMIT_" + status).object("TransferLimit", e.documentRef())
                    .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
        }
    }

    // --- exception log ---

    @Transactional(readOnly = true)
    public ExceptionSummary exceptions(Filter f) {
        var visible = access.requireAny(CollectionService.REPORT);
        // refusals of transfers out of or into the user's offices' accounts (Inc 164)
        var fromOffice = BankAccountDirectory.inScope(visible, "x.from_account_id", "txf");
        var toOffice = BankAccountDirectory.inScope(visible, "x.to_account_id", "txt");
        var inScope = visible.everything() ? "1 = 1" : "(" + fromOffice.sql() + " OR " + toOffice.sql() + ")";
        var where = new StringBuilder("WHERE " + inScope);
        var params = new LinkedHashMap<String, Object>();
        params.putAll(fromOffice.params());
        params.putAll(toOffice.params());
        if ("OPEN".equals(f.status())) {
            where.append(" AND x.resolved = 0");
        } else if ("RESOLVED".equals(f.status())) {
            where.append(" AND x.resolved = 1");
        }
        if (f.from() != null) {
            where.append(" AND x.occurred_at >= :from");
            params.put("from", f.from().atStartOfDay());
        }
        if (f.to() != null) {
            where.append(" AND x.occurred_at < :to");
            params.put("to", f.to().plusDays(1).atStartOfDay());
        }
        if (f.kind() != null && !f.kind().isBlank()) {
            where.append(" AND x.transfer_kind = :kind");
            params.put("kind", f.kind().trim());
        }
        if (f.rule() != null && !f.rule().isBlank()) {
            where.append(" AND x.rule_code = :rule");
            params.put("rule", f.rule().trim());
        }
        if (f.account() != null && !f.account().isBlank()) {
            where.append(" AND (fa.code = :acct OR ta.code = :acct)");
            params.put("acct", f.account().trim());
        }
        var q = jdbc.sql("""
                SELECT TOP 1000 x.public_id, x.occurred_at, x.transfer_kind, x.rule_code, x.message, fa.code, ta.code, x.amount, x.transfer_date,
                    x.details_json, x.user_id, x.transaction_ref, x.resolved, x.resolved_by, x.resolved_at, x.resolution_note
                FROM cash.transfer_exception x LEFT JOIN cash.bank_account fa ON fa.id = x.from_account_id
                LEFT JOIN cash.bank_account ta ON ta.id = x.to_account_id %s ORDER BY x.occurred_at DESC, x.id DESC""".formatted(where));
        for (var p : params.entrySet()) {
            q = q.param(p.getKey(), p.getValue());
        }
        var items = q.query((rs, n) -> new ExceptionView(rs.getObject(1, UUID.class), utc(rs.getObject(2, LocalDateTime.class)), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), two(rs.getBigDecimal(8)), rs.getObject(9, LocalDate.class),
                rs.getString(10), name(rs.getObject(11, Long.class)), rs.getString(12), rs.getBoolean(13), name(rs.getObject(14, Long.class)),
                utc(rs.getObject(15, LocalDateTime.class)), rs.getString(16))).list();
        var counts = jdbc.sql("SELECT SUM(CASE WHEN x.resolved = 0 THEN 1 ELSE 0 END), SUM(CASE WHEN x.resolved = 1 THEN 1 ELSE 0 END) FROM cash.transfer_exception x"
                + " WHERE " + inScope).params(fromOffice.params()).params(toOffice.params())
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();
        return new ExceptionSummary(counts[0], counts[1], items);
    }

    @Transactional
    public ExceptionView resolve(UUID id, String note) {
        var visible = access.requireAny(RESOLVE);
        if (note == null || note.isBlank() || note.length() > 1000) {
            throw new Errors.RuleViolation("NOTE_REQUIRED", "Say what was done about the refused transfer (up to 1,000 characters)");
        }
        if (!visible.everything()) {
            var fromOffice = BankAccountDirectory.inScope(visible, "x.from_account_id", "txf");
            var toOffice = BankAccountDirectory.inScope(visible, "x.to_account_id", "txt");
            if (jdbc.sql("SELECT COUNT(*) FROM cash.transfer_exception x WHERE x.public_id = :id AND (" + fromOffice.sql() + " OR " + toOffice.sql() + ")")
                    .params(fromOffice.params()).params(toOffice.params()).param("id", id).query(Long.class).single() == 0) {
                throw access.outOfScope(RESOLVE, "Transfer exception");
            }
        }
        var updated = jdbc.sql("""
                UPDATE cash.transfer_exception SET resolved = 1, resolved_by = :u, resolved_at = :at, resolution_note = :n
                WHERE public_id = :id AND resolved = 0""").param("u", currentUser.requireId()).param("at", utc(clock.now())).param("n", note.trim())
                .param("id", id).update();
        if (updated == 0) {
            var exists = jdbc.sql("SELECT COUNT(*) FROM cash.transfer_exception WHERE public_id = :id").param("id", id).query(Long.class).single() > 0;
            throw exists ? new Errors.Conflict("ALREADY_RESOLVED", "The exception is already resolved") : new Errors.NotFound("Transfer exception");
        }
        audit.record(AuditEntry.of(CollectionService.MODULE, "transfers", "TRANSFER_EXCEPTION_RESOLVED").object("TransferException", id)
                .reason(note.trim()).build());
        return exceptions(new Filter(null, null, null, null, null, null)).items().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    static final List<String> HEADERS = List.of("Occurred (UTC)", "Transfer", "Rule broken", "Message", "From account", "To account", "Amount",
            "Transfer date", "Requested by", "Transaction", "Resolved", "Resolved by", "Resolved at", "Resolution note");

    private static List<Object> cells(ExceptionView v) {
        return Arrays.asList(v.occurredAt(), "FUND_TRANSFER".equals(v.transferKind()) ? "Fund transfer" : "Transfer of allocated collections",
                v.ruleCode(), v.message(), v.fromAccount(), v.toAccount(), v.amount(), v.transferDate(), v.user(), v.transactionRef(),
                v.resolved() ? "Yes" : "No", v.resolvedBy(), v.resolvedAt(), v.resolutionNote());
    }

    @Transactional(readOnly = true)
    public String csv(Filter f) {
        var out = new StringBuilder(String.join(",", HEADERS)).append('\n');
        for (var v : exceptions(f).items()) {
            out.append(String.join(",", cells(v).stream().map(TransferLimits::cell).toList())).append('\n');
        }
        return out.toString();
    }

    @Transactional(readOnly = true)
    public byte[] xlsx(Filter f) {
        var items = exceptions(f).items();
        try (Workbook wb = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var bold = wb.createFont();
            bold.setBold(true);
            var head = wb.createCellStyle();
            head.setFont(bold);
            var sheet = wb.createSheet("Transfer exceptions");
            var h = sheet.createRow(0);
            for (int i = 0; i < HEADERS.size(); i++) {
                h.createCell(i).setCellValue(HEADERS.get(i));
                h.getCell(i).setCellStyle(head);
            }
            int n = 1;
            for (var v : items) {
                var row = sheet.createRow(n++);
                var c = cells(v);
                for (int i = 0; i < c.size(); i++) {
                    var val = c.get(i);
                    if (val instanceof BigDecimal d) {
                        row.createCell(i).setCellValue(d.doubleValue());
                    } else {
                        row.createCell(i).setCellValue(val == null ? "" : val.toString());
                    }
                }
            }
            for (int i = 0; i < HEADERS.size(); i++) {
                sheet.autoSizeColumn(i);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // --- helpers ---

    private static BigDecimal positive(BigDecimal v, String what) {
        if (v == null) {
            return null;
        }
        if (v.signum() <= 0 || v.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "The limit " + what + " is a positive amount in centavos");
        }
        return v;
    }

    private static String scopeText(String scope, String account, String fund) {
        return switch (scope) {
            case "ACCOUNT" -> account;
            case "FUND" -> "the " + fund + " fund";
            default -> "all accounts";
        };
    }

    private static List<String> codes(String s) {
        return s == null || s.isBlank() ? List.of() : Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    private String name(Long id) {
        return id == null ? null : users.find(id).map(UserDirectory.UserRef::displayName).orElse("#" + id);
    }

    static String money(BigDecimal v) {
        return "₱" + String.format(Locale.US, "%,.2f", v);
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v.setScale(4, RoundingMode.HALF_UP));
    }

    private static BigDecimal two(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static LocalDateTime utc(Instant t) {
        return LocalDateTime.ofInstant(t, ZoneOffset.UTC);
    }

    private static Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    private static String cell(Object v) {
        if (v == null) {
            return "";
        }
        var s = v instanceof BigDecimal d ? d.toPlainString() : v.toString();
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !(v instanceof Number)) {
            s = "'" + s;
        }
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}

@RestController
@RequestMapping("/api/v1/cash/transfer-controls")
class TransferControlsController {

    private final TransferLimits limits;

    TransferControlsController(TransferLimits limits) {
        this.limits = limits;
    }

    record Note(String note) {
    }

    @GetMapping("/limits")
    public TransferLimits.LimitsSummary limits() {
        return limits.limits();
    }

    /** Proposes a limit; it applies from its effective date once approved by another person (CASH_TRANSFER_LIMIT). */
    @PostMapping("/limits")
    public TransferLimits.LimitView propose(@RequestBody TransferLimits.LimitInput in) {
        return limits.propose(in);
    }

    /** The exception log of refused transfers; {@code status} OPEN, RESOLVED or ALL. */
    @GetMapping("/exceptions")
    public TransferLimits.ExceptionSummary exceptions(@RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String kind, @RequestParam(required = false) String rule, @RequestParam(required = false) String account) {
        return limits.exceptions(new TransferLimits.Filter(status, from, to, kind, rule, account));
    }

    @GetMapping(value = "/exceptions/export", produces = {"text/csv", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"})
    public ResponseEntity<byte[]> export(@RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String kind, @RequestParam(required = false) String rule, @RequestParam(required = false) String account,
            @RequestParam(defaultValue = "csv") String format) {
        var f = new TransferLimits.Filter(status, from, to, kind, rule, account);
        if ("xlsx".equalsIgnoreCase(format)) {
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"transfer-exceptions.xlsx\"").body(limits.xlsx(f));
        }
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"transfer-exceptions.csv\"")
                .body(limits.csv(f).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping("/exceptions/{id}/resolve")
    public TransferLimits.ExceptionView resolve(@PathVariable UUID id, @RequestBody Note body) {
        return limits.resolve(id, body == null ? null : body.note());
    }
}
