package ph.gov.pcso.fas.budget.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Budget preparation (TOR 21.1, 21.7). The budget officer proposes the year's budget from the planned expenditures
 * and the planned sales and other income, per account, cost center (office) and fund. Each line is phased over the
 * twelve months: evenly, by percentage, or by monthly amount. The budget approver approves it:
 * <ul>
 * <li>each expenditure line becomes an original budget line with its monthly allotment, under budget control from
 * then on;</li>
 * <li>each revenue line becomes the revenue budget, monitored against the income posted.</li>
 * </ul>
 * A line already budgeted for the year is changed by an amendment, not by another proposal.
 */
@Service
class BudgetProposalService {

    static final String WORKFLOW = "BUDGET_PROPOSAL";

    private final JdbcClient jdbc;
    private final BudgetService budget;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    BudgetProposalService(JdbcClient jdbc, BudgetService budget, ChartApi chart, OrgDirectory org, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.budget = budget;
        this.chart = chart;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /**
     * {@code months}: for PERCENT the twelve percentages (summing to 100), for MONTHLY the twelve amounts (summing to the
     * annual amount, which may be left out); ignored for EVEN.
     */
    record LineInput(String kind, String fundCode, UUID orgUnitId, String accountCode, String phasing, BigDecimal annualAmount, List<BigDecimal> months,
            String basis) {
    }

    record ProposalInput(int yearNo, String title, String basis, List<LineInput> lines) {
    }

    record LineView(int lineNo, String kind, String fundCode, UUID orgUnitId, String orgUnitCode, String accountCode, String phasing,
            BigDecimal annualAmount, List<BigDecimal> percents, List<BigDecimal> months, String basis) {
    }

    record ProposalView(UUID id, int yearNo, String title, String basis, String status, boolean mine, String preparedByName, String decisionReason,
            BigDecimal expenseTotal, BigDecimal revenueTotal, List<LineView> lines) {
    }

    // --- phasing ---

    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** The twelve monthly amounts of an annual amount; rounding goes to December. */
    static List<BigDecimal> phase(String phasing, BigDecimal annual, List<BigDecimal> months) {
        var out = new ArrayList<BigDecimal>();
        switch (phasing) {
            case "EVEN" -> {
                var each = annual.divide(BigDecimal.valueOf(12), 2, RoundingMode.DOWN);
                for (int i = 0; i < 11; i++) {
                    out.add(each);
                }
                out.add(annual.subtract(each.multiply(BigDecimal.valueOf(11))));
            }
            case "PERCENT" -> {
                var sum = BigDecimal.ZERO;
                for (int i = 0; i < 11; i++) {
                    var a = annual.multiply(months.get(i)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
                    out.add(a);
                    sum = sum.add(a);
                }
                out.add(annual.subtract(sum));
            }
            case "MONTHLY" -> months.forEach(m -> out.add(m.setScale(2, RoundingMode.UNNECESSARY)));
            default -> throw new IllegalArgumentException(phasing);
        }
        return out;
    }

    // --- drafts ---

    record AccountOption(String code, String name) {
    }

    /**
     * The accounts a proposal line of {@code kind} may use in {@code yearNo}: active, postable, not control accounts, and
     * EXPENSE accounts for expenditure or INCOME accounts for revenue, as the chart stands at the year's end.
     */
    @Transactional(readOnly = true)
    public java.util.List<AccountOption> accounts(int yearNo, String kind) {
        access.requireAny(BudgetService.READ);
        var year = chart.fiscalYear(yearNo).orElseThrow(() -> new Errors.RuleViolation("NO_FISCAL_YEAR", "Fiscal year " + yearNo + " is not set up"));
        var type = "REVENUE".equalsIgnoreCase(kind) ? "INCOME" : "EXPENSE";
        return chart.chartOn(year.endDate()).stream().filter(a -> a.type().equals(type) && a.active() && a.postable() && !a.controlAccount())
                .sorted(java.util.Comparator.comparing(ChartApi.AccountRef::code)).map(a -> new AccountOption(a.code(), a.name())).toList();
    }

    @Transactional
    public ProposalView create(ProposalInput in) {
        access.requireAny(BudgetService.MANAGE);
        var lines = validate(in, null);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO bud.budget_proposal (public_id, year_no, title, basis, status, prepared_by, created_at, row_version)
                VALUES (:id, :y, :t, :b, 'DRAFT', :by, :at, 0)""").param("id", id).param("y", in.yearNo()).param("t", in.title().trim())
                .param("b", blank(in.basis())).param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        writeLines(internalId(id), lines);
        audit.record(AuditEntry.of("budget", "proposal", "PROPOSAL_DRAFTED").object("BudgetProposal", id).after(Map.of("year", in.yearNo(),
                "lines", lines.size())).build());
        return get(id);
    }

    @Transactional
    public ProposalView update(UUID id, ProposalInput in) {
        var p = ownDraft(id);
        var lines = validate(in, p.id);
        jdbc.sql("UPDATE bud.budget_proposal SET year_no = :y, title = :t, basis = :b, row_version = row_version + 1 WHERE id = :p")
                .param("y", in.yearNo()).param("t", in.title().trim()).param("b", blank(in.basis())).param("p", p.id).update();
        jdbc.sql("DELETE m FROM bud.proposal_month m JOIN bud.proposal_line l ON l.id = m.line_id WHERE l.proposal_id = :p").param("p", p.id).update();
        jdbc.sql("DELETE FROM bud.proposal_line WHERE proposal_id = :p").param("p", p.id).update();
        writeLines(p.id, lines);
        return get(id);
    }

    @Transactional
    public ProposalView cancel(UUID id, String reason) {
        var p = ownDraft(id);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the proposal is cancelled");
        }
        jdbc.sql("UPDATE bud.budget_proposal SET status = 'CANCELLED', decision_reason = :r, row_version = row_version + 1 WHERE id = :p")
                .param("r", reason.trim()).param("p", p.id).update();
        return get(id);
    }

    @Transactional
    public ProposalView submit(UUID id) {
        var p = ownDraft(id);
        var view = get(id);
        if (view.lines().isEmpty()) {
            throw new Errors.RuleViolation("EMPTY_PROPOSAL", "Add the budget lines first");
        }
        // the year may have been budgeted since the draft was saved
        var problems = new ArrayList<DomainException.Violation>();
        for (var l : view.lines()) {
            alreadyBudgeted(view.yearNo(), l.kind(), l.fundCode(), l.orgUnitId(), l.accountCode()).ifPresent(m ->
                    problems.add(new DomainException.Violation("lines[" + (l.lineNo() - 1) + "]", "ALREADY_BUDGETED", "Line " + l.lineNo() + ": " + m)));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_PROPOSAL", "The proposal has errors", problems);
        }
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Budget FY " + view.yearNo() + " · " + view.title(),
                view.expenseTotal(), "PHP", null, null, Set.of()));
        jdbc.sql("""
                UPDATE bud.budget_proposal SET status = 'PENDING_APPROVAL', submitted_at = :at, workflow_instance_id = :wf, decision_reason = NULL,
                    row_version = row_version + 1 WHERE id = :p""").param("at", utc(clock.now())).param("wf", instance).param("p", p.id).update();
        audit.record(AuditEntry.of("budget", "proposal", "PROPOSAL_SUBMITTED").object("BudgetProposal", id)
                .after(Map.of("expense", view.expenseTotal().toPlainString(), "revenue", view.revenueTotal().toPlainString())).build());
        return get(id);
    }

    /** Approval applies the budget in the approver's transaction: if any line fails, the approval rolls back. */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var p = load(id).orElseThrow();
        var status = switch (e.outcome()) {
            case APPROVED -> "APPROVED";
            case REJECTED -> "REJECTED";
            case RETURNED, CANCELLED -> "DRAFT";
        };
        if (status.equals("APPROVED")) {
            apply(p.id, id);
        }
        jdbc.sql("""
                UPDATE bud.budget_proposal SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why, row_version = row_version + 1
                WHERE id = :p AND status = 'PENDING_APPROVAL'""").param("s", status).param("by", e.actorUserId()).param("at", utc(clock.now()))
                .param("why", e.reason()).param("p", p.id).update();
        audit.record(AuditEntry.of("budget", "proposal", "PROPOSAL_" + e.outcome().name()).object("BudgetProposal", id).reason(e.reason()).build());
    }

    private void apply(long proposalId, UUID id) {
        var view = get(id);
        for (var l : view.lines()) {
            var errors = new ArrayList<String>();
            var k = budget.key(view.yearNo(), l.fundCode(), l.orgUnitId(), null, l.accountCode(), errors);
            if (k == null) {
                throw new Errors.RuleViolation("INVALID_PROPOSAL", "Line " + l.lineNo() + ": " + String.join("; ", errors));
            }
            alreadyBudgeted(view.yearNo(), l.kind(), l.fundCode(), l.orgUnitId(), l.accountCode()).ifPresent(m -> {
                throw new Errors.Conflict("ALREADY_BUDGETED", "Line " + l.lineNo() + ": " + m);
            });
            if (l.kind().equals("EXPENSE")) {
                var lineId = budget.createApproved(k, l.annualAmount(), "BUDGET_PROPOSAL", id.toString());
                for (int m = 0; m < 12; m++) {
                    jdbc.sql("INSERT INTO bud.budget_month (budget_line_id, month_no, amount) VALUES (:l, :m, :a)").param("l", lineId).param("m", m + 1)
                            .param("a", l.months().get(m)).update();
                }
            } else {
                var rid = UUID.randomUUID();
                jdbc.sql("""
                        INSERT INTO bud.revenue_budget (public_id, year_no, fund_code, org_unit_id, account_id, amount, proposal_id, created_at)
                        VALUES (:id, :y, :f, :u, :a, :amt, :p, :at)""").param("id", rid).param("y", k.yearNo()).param("f", k.fundCode())
                        .param("u", k.orgUnitId()).param("a", k.accountId()).param("amt", l.annualAmount()).param("p", proposalId)
                        .param("at", utc(clock.now())).update();
                var rbId = jdbc.sql("SELECT id FROM bud.revenue_budget WHERE public_id = :id").param("id", rid).query(Long.class).single();
                for (int m = 0; m < 12; m++) {
                    jdbc.sql("INSERT INTO bud.revenue_month (revenue_budget_id, month_no, amount) VALUES (:r, :m, :a)").param("r", rbId).param("m", m + 1)
                            .param("a", l.months().get(m)).update();
                }
            }
        }
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public List<ProposalView> list(Integer yearNo) {
        var visible = access.requireAny(BudgetService.READ);
        var params = new java.util.HashMap<String, Object>();
        var inScope = proposalCondition(visible, params);
        return jdbc.sql("SELECT p.public_id FROM bud.budget_proposal p WHERE (:y IS NULL OR p.year_no = :y)" + inScope + " ORDER BY p.id DESC")
                .params(params).param("y", yearNo).query(UUID.class).list().stream().map(this::get).toList();
    }

    /**
     * " AND ..." on proposals aliased p: a branch user sees the proposals they prepared and those with a line of their
     * offices and funds; "" for head office (Inc 163).
     */
    private String proposalCondition(ph.gov.pcso.fas.shared.security.DataScope visible, java.util.Map<String, Object> params) {
        if (visible.everything()) {
            return "";
        }
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "pl.org_unit_id", "pl.fund_code", "bps");
        params.putAll(f.params());
        params.put("bpsMe", currentUser.requireId());
        return " AND (p.prepared_by = :bpsMe OR EXISTS (SELECT 1 FROM bud.proposal_line pl WHERE pl.proposal_id = p.id AND " + f.sql() + "))";
    }

    @Transactional(readOnly = true)
    public ProposalView get(UUID id) {
        var visible = access.requireAny(BudgetService.READ);
        var p = load(id).orElseThrow(() -> new Errors.NotFound("Budget proposal"));
        if (!visible.everything()) {
            var params = new java.util.HashMap<String, Object>();
            params.put("bpid", p.id);
            var inScope = proposalCondition(visible, params);
            if (jdbc.sql("SELECT COUNT(*) FROM bud.budget_proposal p WHERE p.id = :bpid" + inScope).params(params).query(Long.class).single() == 0) {
                throw access.outOfScope(BudgetService.READ, "Budget proposal");
            }
        }
        var lines = jdbc.sql("""
                SELECT l.id, l.line_no, l.kind, l.fund_code, l.org_unit_id, a.code, l.phasing, l.annual_amount, l.basis
                FROM bud.proposal_line l JOIN acct.account a ON a.id = l.account_id WHERE l.proposal_id = :p ORDER BY l.line_no""").param("p", p.id)
                .query((rs, n) -> {
                    var lid = rs.getLong(1);
                    var months = jdbc.sql("SELECT share_percent, amount FROM bud.proposal_month WHERE line_id = :l ORDER BY month_no").param("l", lid)
                            .query((m, k) -> new BigDecimal[] {m.getBigDecimal(1), m.getBigDecimal(2).setScale(2)}).list();
                    var unit = org.unit(rs.getLong(5));
                    return new LineView(rs.getInt(2), rs.getString(3), rs.getString(4), unit.map(OrgDirectory.UnitRef::publicId).orElse(null),
                            unit.map(OrgDirectory.UnitRef::code).orElse(null), rs.getString(6), rs.getString(7), rs.getBigDecimal(8).setScale(2),
                            "PERCENT".equals(rs.getString(7)) ? months.stream().map(m -> m[0]).toList() : null, months.stream().map(m -> m[1]).toList(),
                            rs.getString(9));
                }).list();
        var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        var sum = (java.util.function.Function<String, BigDecimal>) kind -> lines.stream().filter(l -> l.kind().equals(kind)).map(LineView::annualAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
        return new ProposalView(id, p.yearNo, p.title, p.basis, p.status, me != null && me == p.preparedBy, p.preparedByName, p.decisionReason,
                sum.apply("EXPENSE"), sum.apply("REVENUE"), lines);
    }

    // --- internals ---

    private record Loaded(long id, int yearNo, String title, String basis, String status, long preparedBy, String preparedByName, String decisionReason) {
    }

    private record Valid(LineInput in, String kind, long orgUnitId, long accountId, String phasing, BigDecimal annual, List<BigDecimal> percents,
            List<BigDecimal> months) {
    }

    private Optional<Loaded> load(UUID id) {
        return jdbc.sql("""
                SELECT p.id, p.year_no, p.title, p.basis, p.status, p.prepared_by, u.display_name, p.decision_reason
                FROM bud.budget_proposal p JOIN iam.fas_user u ON u.id = p.prepared_by WHERE p.public_id = :id""").param("id", id)
                .query((rs, n) -> new Loaded(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6), rs.getString(7),
                        rs.getString(8))).optional();
    }

    private Loaded ownDraft(UUID id) {
        access.requireAny(BudgetService.MANAGE);
        var p = load(id).orElseThrow(() -> new Errors.NotFound("Budget proposal"));
        if (p.preparedBy != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this budget proposal");
        }
        if (!p.status.equals("DRAFT")) {
            throw new Errors.Conflict("PROPOSAL_STATUS", "Only a draft can be changed; this proposal is " + p.status);
        }
        return p;
    }

    private long internalId(UUID id) {
        return jdbc.sql("SELECT id FROM bud.budget_proposal WHERE public_id = :id").param("id", id).query(Long.class).single();
    }

    private Optional<String> alreadyBudgeted(int year, String kind, String fund, UUID orgUnitId, String accountCode) {
        var errors = new ArrayList<String>();
        var k = budget.key(year, fund, orgUnitId, null, accountCode, errors);
        if (k == null) {
            return Optional.empty();
        }
        if (kind.equals("EXPENSE")) {
            return budget.lineExists(k) ? Optional.of("account " + accountCode + " is already budgeted for this fund and office in FY " + year
                    + "; change it by an amendment") : Optional.empty();
        }
        var n = jdbc.sql("SELECT COUNT(*) FROM bud.revenue_budget WHERE year_no = :y AND fund_code = :f AND org_unit_id = :u AND account_id = :a")
                .param("y", k.yearNo()).param("f", k.fundCode()).param("u", k.orgUnitId()).param("a", k.accountId()).query(Long.class).single();
        return n > 0 ? Optional.of("revenue account " + accountCode + " already has a budget for this fund and office in FY " + year) : Optional.empty();
    }

    private List<Valid> validate(ProposalInput in, Long proposalId) {
        var p = new ArrayList<DomainException.Violation>();
        if (in.title() == null || in.title().isBlank() || in.title().length() > 200) {
            p.add(v("title", "REQUIRED", "Give the proposal a title (up to 200 characters)"));
        }
        if (in.basis() != null && in.basis().length() > 2000) {
            p.add(v("basis", "TOO_LONG", "The basis is up to 2,000 characters"));
        }
        var year = chart.fiscalYear(in.yearNo());
        if (year.isEmpty()) {
            p.add(v("yearNo", "UNKNOWN_YEAR", "Fiscal year " + in.yearNo() + " has not been created"));
        }
        var out = new ArrayList<Valid>();
        var seen = new HashSet<String>();
        var ls = in.lines() == null ? List.<LineInput>of() : in.lines();
        for (int i = 0; i < ls.size(); i++) {
            var l = ls.get(i);
            var f = "lines[" + i + "]";
            var n = "Line " + (i + 1) + ": ";
            var kind = l.kind() == null ? "" : l.kind().trim().toUpperCase(Locale.ROOT);
            if (!kind.equals("EXPENSE") && !kind.equals("REVENUE")) {
                p.add(v(f + ".kind", "INVALID_KIND", n + "EXPENSE or REVENUE"));
                continue;
            }
            if (year.isEmpty()) {
                continue;
            }
            var errors = new ArrayList<String>();
            var k = budget.key(in.yearNo(), l.fundCode(), l.orgUnitId(), null, l.accountCode() == null ? null : l.accountCode().trim(), errors);
            if (k == null) {
                p.add(v(f, "INVALID_LINE", n + String.join("; ", errors)));
                continue;
            }
            var account = chart.account(k.accountId(), year.get().endDate()).orElseThrow();
            var type = kind.equals("EXPENSE") ? "EXPENSE" : "INCOME";
            if (!account.type().equals(type)) {
                p.add(v(f + ".accountCode", "WRONG_ACCOUNT_TYPE", n + (kind.equals("EXPENSE") ? "an expenditure is budgeted on an EXPENSE account"
                        : "revenue is budgeted on an INCOME account")));
                continue;
            }
            if (!seen.add(kind + "|" + k.fundCode() + "|" + k.orgUnitId() + "|" + k.accountId())) {
                p.add(v(f, "DUPLICATE_LINE", n + "the same account, fund and office appears twice"));
                continue;
            }
            alreadyBudgeted(in.yearNo(), kind, k.fundCode(), l.orgUnitId(), account.code()).ifPresent(m -> p.add(v(f, "ALREADY_BUDGETED", n + m)));
            budget.userRules(in.yearNo(), kind, "PROPOSAL", k.fundCode(), l.orgUnitId(), null, account.code(), l.annualAmount())
                    .forEach(m -> p.add(v(f, "USER_RULE", n + m)));
            var phasing = l.phasing() == null ? "EVEN" : l.phasing().trim().toUpperCase(Locale.ROOT);
            var months = l.months() == null ? List.<BigDecimal>of() : l.months();
            BigDecimal annual = l.annualAmount();
            List<BigDecimal> percents = null;
            switch (phasing) {
                case "EVEN" -> {
                }
                case "PERCENT" -> {
                    if (months.size() != 12 || months.stream().anyMatch(m -> m == null || m.signum() < 0)
                            || months.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(HUNDRED) != 0) {
                        p.add(v(f + ".months", "INVALID_PERCENTAGES", n + "twelve percentages, none negative, adding up to 100"));
                        continue;
                    }
                    percents = months;
                }
                case "MONTHLY" -> {
                    if (months.size() != 12 || months.stream().anyMatch(m -> m == null || m.signum() < 0 || m.stripTrailingZeros().scale() > 2)) {
                        p.add(v(f + ".months", "INVALID_MONTHS", n + "twelve monthly amounts in centavos, none negative"));
                        continue;
                    }
                    var sum = months.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
                    if (annual == null) {
                        annual = sum;
                    } else if (annual.compareTo(sum) != 0) {
                        p.add(v(f + ".months", "MONTHS_MISMATCH", n + "the months add up to " + sum.toPlainString() + ", not " + annual.toPlainString()));
                        continue;
                    }
                }
                default -> {
                    p.add(v(f + ".phasing", "INVALID_PHASING", n + "phase EVEN, by PERCENT or MONTHLY"));
                    continue;
                }
            }
            if (annual == null || annual.signum() < 0 || annual.stripTrailingZeros().scale() > 2) {
                p.add(v(f + ".annualAmount", "INVALID_AMOUNT", n + "an annual amount in centavos, not negative"));
                continue;
            }
            if (l.basis() != null && l.basis().length() > 500) {
                p.add(v(f + ".basis", "TOO_LONG", n + "the basis is up to 500 characters"));
                continue;
            }
            annual = annual.setScale(2);
            access.require(BudgetService.MANAGE, ph.gov.pcso.fas.shared.security.AccessGuard.Scope.of(k.orgUnitId(), k.fundCode())); // own offices (Inc 163)
            out.add(new Valid(l, kind, k.orgUnitId(), k.accountId(), phasing, annual, percents, phase(phasing, annual, months)));
        }
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_PROPOSAL", "The proposal has errors", p);
        }
        return out;
    }

    private void writeLines(long proposalId, List<Valid> lines) {
        int no = 0;
        for (var l : lines) {
            no++;
            jdbc.sql("""
                    INSERT INTO bud.proposal_line (proposal_id, line_no, kind, fund_code, org_unit_id, account_id, phasing, annual_amount, basis)
                    VALUES (:p, :n, :k, :f, :u, :a, :ph, :amt, :b)""").param("p", proposalId).param("n", no).param("k", l.kind())
                    .param("f", l.in().fundCode().trim().toUpperCase(Locale.ROOT)).param("u", l.orgUnitId()).param("a", l.accountId()).param("ph", l.phasing())
                    .param("amt", l.annual()).param("b", blank(l.in().basis())).update();
            var lineId = jdbc.sql("SELECT id FROM bud.proposal_line WHERE proposal_id = :p AND line_no = :n").param("p", proposalId).param("n", no)
                    .query(Long.class).single();
            for (int m = 0; m < 12; m++) {
                jdbc.sql("INSERT INTO bud.proposal_month (line_id, month_no, share_percent, amount) VALUES (:l, :m, :pc, :a)").param("l", lineId).param("m", m + 1)
                        .param("pc", l.percents() == null ? null : l.percents().get(m)).param("a", l.months().get(m)).update();
            }
        }
    }

    private static DomainException.Violation v(String field, String code, String message) {
        return new DomainException.Violation(field, code, message);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
