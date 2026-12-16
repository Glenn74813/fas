package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.ReceivablesApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * An agent's credit from excess remittances (Cr {@code REMITTANCE/AGENT_CREDIT}, kept when the approved
 * {@code ar.remittance-allocation} rule makes the excess a credit) applied to the agent's later dues (CL-068c): every
 * open receivable dated up to the day, oldest first, from the oldest credit first. This is legal compensation
 * (Civil Code arts. 1278-1279 and 1290: two debts that are due, liquidated and demandable are extinguished by operation
 * of law), so it needs no approval; it is applied every evening by the daily job ({@link ArJobs}).
 * A refundable excess of an agent no longer active ({@code REFUND}) is not a credit and is never applied.
 *
 * <p>One journal per agent and run, source {@code AGENT_CREDIT}: in the credit's fund Dr {@code REMITTANCE/AGENT_CREDIT}
 * (the agent's subledger) and, per due, Cr {@code SALES/RECEIVABLE} (the agent's subledger) in the due's fund. When the
 * due is in another fund the collected cash moves with it, Dr {@code REMITTANCE/UNTRANSFERRED} in the due's fund / Cr
 * it in the credit's fund, so each fund balances and the transfers to the funds' accounts (TOR 25.1.7) follow.
 */
@Service
class AgentCredits {

    static final String SOURCE = "AGENT_CREDIT";

    private final JdbcClient jdbc;
    private final ReceivableRepository receivables;
    private final AgentRepository agents;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate tx;

    AgentCredits(JdbcClient jdbc, ReceivableRepository receivables, AgentRepository agents, PostingApi posting, AccountDetermination rules,
            OrgDirectory org, BusinessClock clock, AuditTrail audit, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.receivables = receivables;
        this.agents = agents;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.clock = clock;
        this.audit = audit;
        this.tx = tx;
    }

    /** A credit still held: what is left of one excess remittance. */
    record Credit(long remittanceId, long agentId, String bankRef, LocalDate remittanceDate, String fund, BigDecimal remaining) {
    }

    /** One application: {@code amount} of the credit of remittance {@code bankRef} paid a due of {@code fundCode}. */
    record ApplicationView(String agencyCode, String bankRef, String creditFund, String fundCode, String category, LocalDate dueDate,
            BigDecimal amount, LocalDate appliedOn, UUID journalId) {
    }

    /** A run: what was applied, and the agents whose credits could not be applied (with the reason; retried next run). */
    record Applied(LocalDate asOf, int agents, List<ApplicationView> applications, BigDecimal total, List<UUID> journals, List<String> problems) {
    }

    /** The daily job: every agent, as no user. */
    Applied applyScheduled(LocalDate asOf) {
        return apply(asOf, DataScope.all(), null);
    }

    private Applied apply(LocalDate d, DataScope visible, Long by) {
        var byAgent = new LinkedHashMap<Long, List<Credit>>();
        held(null).forEach(c -> byAgent.computeIfAbsent(c.agentId(), k -> new ArrayList<>()).add(c));
        var out = new ArrayList<ApplicationView>();
        var journals = new ArrayList<UUID>();
        var problems = new ArrayList<String>();
        int count = 0;
        for (var agentId : byAgent.keySet()) {
            try {
                // each agent in a transaction of its own: one agent's missing posting rule does not hold up the others
                var made = tx.execute(s -> applyFor(agentId, d, visible, by));
                if (made != null && !made.isEmpty()) {
                    out.addAll(made);
                    journals.add(made.get(0).journalId());
                    count++;
                }
            } catch (RuntimeException e) {
                var code = agents.findById(agentId).map(Agent::getAgencyCode).orElse("#" + agentId);
                problems.add(code + ": " + e.getMessage());
            }
        }
        return new Applied(d, count, out, out.stream().map(ApplicationView::amount).reduce(BigDecimal.ZERO, BigDecimal::add), journals, problems);
    }

    private List<ApplicationView> applyFor(long agentId, LocalDate d, DataScope visible, Long by) {
        var agent = agents.lockByAgencyCode(agents.findById(agentId).orElseThrow().getAgencyCode()).orElseThrow(); // one run per agent at a time
        var unitId = agent.getBranchUnitId();
        var credits = held(agentId).stream().filter(c -> visible.allows(unitId, c.fund())).toList();
        var dues = receivables.lockOpen(agentId, d).stream().filter(r -> visible.allows(unitId, r.getFundCode())).toList();
        if (credits.isEmpty() || dues.isEmpty()) {
            return List.of();
        }
        record Part(Credit credit, Receivable due, BigDecimal amount) {
        }
        var parts = new ArrayList<Part>();
        var left = new HashMap<Long, BigDecimal>();
        credits.forEach(c -> left.put(c.remittanceId(), c.remaining()));
        int ci = 0;
        for (var due : dues) {
            var open = due.getOpenAmount();
            while (open.signum() > 0 && ci < credits.size()) {
                var c = credits.get(ci);
                var take = open.min(left.get(c.remittanceId()));
                parts.add(new Part(c, due, take));
                open = open.subtract(take);
                left.merge(c.remittanceId(), take.negate(), BigDecimal::add);
                if (left.get(c.remittanceId()).signum() == 0) {
                    ci++;
                }
            }
            if (ci >= credits.size()) {
                break;
            }
        }
        var unit = org.unit(unitId).orElseThrow().publicId();
        var run = UUID.randomUUID();
        var text = "Agent credit applied to dues of " + agent.getAgencyCode();
        var creditDebit = new TreeMap<String, BigDecimal>();       // credit fund
        var receivableCredit = new TreeMap<String, BigDecimal>();  // fund/category
        var cashIn = new TreeMap<String, BigDecimal>();            // due fund (another fund than the credit's)
        var cashOut = new TreeMap<String, BigDecimal>();           // credit fund
        for (var p : parts) {
            creditDebit.merge(p.credit().fund(), p.amount(), BigDecimal::add);
            receivableCredit.merge(p.due().getFundCode() + "/" + p.due().getCategory(), p.amount(), BigDecimal::add);
            if (!p.due().getFundCode().equals(p.credit().fund())) {
                cashIn.merge(p.due().getFundCode(), p.amount(), BigDecimal::add);
                cashOut.merge(p.credit().fund(), p.amount(), BigDecimal::add);
            }
        }
        var lines = new ArrayList<PostingApi.Line>();
        creditDebit.forEach((fund, amount) -> lines.add(new PostingApi.Line(rules.account(RemittanceService.EVENT, RemittanceService.AGENT_CREDIT, fund,
                null, d), fund, unit, amount, null, text, ReceivablesApi.SUBLEDGER, agent.getAgencyCode())));
        receivableCredit.forEach((key, amount) -> {
            var fund = key.substring(0, key.indexOf('/'));
            var category = key.substring(key.indexOf('/') + 1);
            lines.add(new PostingApi.Line(rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, fund, category, d), fund, unit,
                    null, amount, text, ReceivablesApi.SUBLEDGER, agent.getAgencyCode()));
        });
        cashIn.forEach((fund, amount) -> lines.add(new PostingApi.Line(rules.account(RemittanceService.EVENT, RemittanceService.UNTRANSFERRED, fund, null,
                d), fund, unit, amount, null, text + " (collection moved to this fund)", null, null)));
        cashOut.forEach((fund, amount) -> lines.add(new PostingApi.Line(rules.account(RemittanceService.EVENT, RemittanceService.UNTRANSFERRED, fund,
                null, d), fund, unit, null, amount, text + " (collection moved to the dues' funds)", null, null)));
        var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, SOURCE, run.toString(), "APPLIED", "agent-credit:" + run, d, d,
                false, text, lines));
        var now = java.sql.Timestamp.from(clock.now());
        var made = new ArrayList<ApplicationView>();
        for (var p : parts) {
            p.due().pay(p.amount());
            jdbc.sql("""
                    INSERT INTO ar.agent_credit_application (agent_id, remittance_id, receivable_id, credit_fund, fund_code, amount, applied_on, run_ref,
                        journal_id, applied_by, applied_at)
                    VALUES (:a, :r, :rc, :cf, :f, :amt, :d, :run, :j, :by, :at)""")
                    .param("a", agentId).param("r", p.credit().remittanceId()).param("rc", p.due().getId()).param("cf", p.credit().fund())
                    .param("f", p.due().getFundCode()).param("amt", p.amount()).param("d", d).param("run", run).param("j", posted.journalId())
                    .param("by", by, Types.BIGINT).param("at", now).update();
            made.add(new ApplicationView(agent.getAgencyCode(), p.credit().bankRef(), p.credit().fund(), p.due().getFundCode(), p.due().getCategory(),
                    p.due().getBusinessDate(), p.amount(), d, posted.journalId()));
        }
        receivables.saveAll(dues);
        var total = parts.stream().map(Part::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        audit.record(AuditEntry.of(AgentService.MODULE, "remittances", "AGENT_CREDIT_APPLIED").object("Agent", agent.getPublicId())
                .transactionRef(agent.getAgencyCode()).after(Map.of("applied", total.toPlainString(), "dues", parts.size(), "journal",
                        posted.journalId().toString())).build());
        return made;
    }

    /** The credits still held, oldest first; of one agent, or of every agent when {@code agentId} is null. */
    List<Credit> held(Long agentId) {
        return jdbc.sql("""
                SELECT r.id, r.agent_id, r.bank_ref, r.remittance_date, r.excess_fund,
                    r.excess_amount - COALESCE((SELECT SUM(x.amount) FROM ar.agent_credit_application x WHERE x.remittance_id = r.id), 0) AS remaining
                FROM ar.remittance r
                WHERE r.status = 'APPLIED' AND r.excess_kind = 'CREDIT' AND r.excess_amount > 0 AND r.agent_id IS NOT NULL
                  AND (:agent IS NULL OR r.agent_id = :agent)
                  AND r.excess_amount > COALESCE((SELECT SUM(x.amount) FROM ar.agent_credit_application x WHERE x.remittance_id = r.id), 0)
                ORDER BY r.agent_id, r.remittance_date, r.id""").param("agent", agentId, Types.BIGINT)
                .query((rs, n) -> new Credit(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                        rs.getBigDecimal(6)))
                .list();
    }

    /** An agent's credit applications up to {@code to}, oldest first, for the subsidiary ledger. */
    List<ApplicationView> appliedFor(long agentId, LocalDate to) {
        return jdbc.sql("""
                SELECT a.agency_code, r.bank_ref, x.credit_fund, x.fund_code, rc.category, rc.business_date, x.amount, x.applied_on, x.journal_id
                FROM ar.agent_credit_application x JOIN ar.remittance r ON r.id = x.remittance_id JOIN ar.receivable rc ON rc.id = x.receivable_id
                JOIN ar.agent a ON a.id = x.agent_id
                WHERE x.agent_id = :a AND x.applied_on <= :to ORDER BY x.applied_on, x.id""").param("a", agentId).param("to", to)
                .query((rs, n) -> new ApplicationView(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), rs.getBigDecimal(7), rs.getObject(8, LocalDate.class), UUID.fromString(rs.getString(9))))
                .list();
    }

    /**
     * How the applications moved collections between funds at a collecting account: the credit's fund gives, the due's
     * fund receives (for the funds' allocated positions, TOR 25.1.7).
     */
    @Transactional(readOnly = true)
    Map<String, BigDecimal> fundShifts(long bankAccountId) {
        var out = new TreeMap<String, BigDecimal>();
        jdbc.sql("""
                SELECT x.credit_fund, x.fund_code, SUM(x.amount) FROM ar.agent_credit_application x JOIN ar.remittance r ON r.id = x.remittance_id
                WHERE r.bank_account_id = :b AND x.credit_fund <> x.fund_code GROUP BY x.credit_fund, x.fund_code""").param("b", bankAccountId)
                .query(rs -> {
                    out.merge(rs.getString(1), rs.getBigDecimal(3).negate(), BigDecimal::add);
                    out.merge(rs.getString(2), rs.getBigDecimal(3), BigDecimal::add);
                });
        return out;
    }
}
