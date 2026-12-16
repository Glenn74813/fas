package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountsreceivable.ReceivablesApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Agents' receivables (TOR 19.12) and the AR reports: balance for the day per game, area and agent (TOR 25.1.12),
 * aging (TOR 25.1.15(2)) and the agent's subsidiary ledger (TOR 25.1.15(1)).
 */
@Service
class ReceivableService implements ReceivablesApi {

    private final ReceivableRepository receivables;
    private final RemittanceRepository remittances;
    private final WriteOffRepository writeOffs;
    private final AgentRepository agents;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;

    private final ph.gov.pcso.fas.organization.ReportingDimensions dimensions;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    /** Increment 160: write-offs under the write-off policy and their recoveries, shown on the agent's ledger. */
    private ObjectProvider<WriteOffRequestRepository> policyWriteOffs;
    private ObjectProvider<WriteOffRecoveryRepository> policyRecoveries;

    @Autowired
    void setPolicyWriteOffs(ObjectProvider<WriteOffRequestRepository> requests,
            ObjectProvider<WriteOffRecoveryRepository> recoveries) {
        this.policyWriteOffs = requests;
        this.policyRecoveries = recoveries;
    }

    /** Agent credits applied to the agent's dues (CL-068c), shown on the agent's ledger. */
    private AgentCredits credits;

    @Autowired
    void setCredits(AgentCredits credits) {
        this.credits = credits;
    }

    ReceivableService(ReceivableRepository receivables, RemittanceRepository remittances, WriteOffRepository writeOffs, AgentRepository agents,
            OrgDirectory org, AccessGuard access, BusinessClock clock, ph.gov.pcso.fas.organization.ReportingDimensions dimensions,
            ph.gov.pcso.fas.systemconfiguration.DataValidation validation) {
        this.validation = validation;
        this.dimensions = dimensions;
        this.receivables = receivables;
        this.remittances = remittances;
        this.writeOffs = writeOffs;
        this.agents = agents;
        this.org = org;
        this.access = access;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recognize(long agentId, String sourceType, String sourceRef, LocalDate businessDate, String gameCode, List<Share> shares) {
        if (receivables.existsBySourceTypeAndSourceRef(sourceType, sourceRef)) {
            throw new Errors.Conflict("RECEIVABLE_EXISTS", "Receivables for " + sourceType + " " + sourceRef + " were already recognized");
        }
        var agent = agents.findById(agentId).orElseThrow(() -> new Errors.NotFound("Agent"));
        // TOR 1.11, 1.12: the user-defined rules for receivables
        validation.enforce(ArValidationTargets.RECEIVABLE, businessDate, new ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject(ph.gov.pcso.fas.systemconfiguration.DataValidation.values("agencyCode", agent.getAgencyCode(),
                "agencyName", agent.getAgencyName(), "sourceType", sourceType, "sourceRef", sourceRef, "businessDate", businessDate, "gameCode", gameCode,
                "totalAmount", shares.stream().map(ReceivablesApi.Share::amount).reduce(BigDecimal.ZERO, BigDecimal::add)),
                shares.stream().map(s -> ph.gov.pcso.fas.systemconfiguration.DataValidation.values("fund", s.fundCode(), "category", s.category(), "amount", s.amount())).toList()),
                "receivable of agent " + agent.getAgencyCode());
        var merged = new TreeMap<String, BigDecimal>();
        for (var s : shares) {
            if (s.amount().signum() < 0) {
                throw new IllegalArgumentException("A receivable share cannot be negative");
            }
            merged.merge(s.fundCode() + "/" + s.category(), s.amount(), BigDecimal::add);
        }
        var now = clock.now();
        merged.forEach((k, amount) -> {
            if (amount.signum() > 0) {
                var i = k.indexOf('/');
                receivables.save(new Receivable(agent.getId(), sourceType, sourceRef, businessDate, gameCode, k.substring(0, i),
                        k.substring(i + 1), amount, now));
            }
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean unpaid(String sourceType, String sourceRef) {
        var rows = receivables.lockBySource(sourceType, sourceRef);
        return !rows.isEmpty() && rows.stream().allMatch(r -> "OPEN".equals(r.getStatus()) && r.getOpenAmount().compareTo(r.getAmount()) == 0);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void resplit(String sourceType, String sourceRef, List<Share> shares) {
        var rows = receivables.lockBySource(sourceType, sourceRef);
        if (rows.isEmpty()) {
            throw new Errors.NotFound("Receivables for " + sourceType + " " + sourceRef);
        }
        if (!unpaid(sourceType, sourceRef)) {
            throw new Errors.Conflict("RECEIVABLE_SETTLED", "Something was already collected or written off on " + sourceType + " " + sourceRef
                    + "; its receivables cannot be split anew");
        }
        var merged = new TreeMap<String, BigDecimal>();
        for (var s : shares) {
            if (s.amount().signum() < 0) {
                throw new IllegalArgumentException("A receivable share cannot be negative");
            }
            merged.merge(s.fundCode() + "/" + s.category(), s.amount(), BigDecimal::add);
        }
        var oldTotal = rows.stream().map(Receivable::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var newTotal = merged.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (oldTotal.compareTo(newTotal) != 0) {
            throw new IllegalArgumentException("A new split must keep the agent's total of " + oldTotal.toPlainString());
        }
        var first = rows.get(0);
        var now = clock.now();
        var byKey = new java.util.HashMap<String, Receivable>();
        rows.forEach(r -> byKey.put(r.getFundCode() + "/" + r.getCategory(), r));
        merged.forEach((k, amount) -> {
            var existing = byKey.remove(k);
            if (amount.signum() == 0) {
                if (existing != null) {
                    receivables.delete(existing);
                }
            } else if (existing != null) {
                existing.resized(amount);
            } else {
                var i = k.indexOf('/');
                receivables.save(new Receivable(first.getAgentId(), sourceType, sourceRef, first.getBusinessDate(), first.getGameCode(),
                        k.substring(0, i), k.substring(i + 1), amount, now));
            }
        });
        byKey.values().forEach(receivables::delete);
        receivables.flush();
    }

    // --- reports ---

    record BalanceRow(String agencyCode, String agencyName, String areaCode, String regionCode, String branchCode, String gameCode,
            String fundCode, String category, BigDecimal open) {
    }

    record Total(String key, BigDecimal open) {
    }

    record Balance(LocalDate asOf, List<BalanceRow> rows, List<Total> byGame, List<Total> byArea, List<Total> byFund, BigDecimal total) {
    }

    /** Open receivables from sales up to {@code asOf}, as they stand now (TOR 25.1.12). */
    @Transactional(readOnly = true)
    public Balance balance(LocalDate asOf) {
        return balance(asOf, null);
    }

    /** As above, for the agents of the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public Balance balance(LocalDate asOf, UUID dimensionUnitId) {
        return balance(asOf, dimensionUnitId, null);
    }

    /** With the basis of the grouping (TOR 1.4): the structure as it stood on {@code asOf}, or as it stands now. */
    @Transactional(readOnly = true)
    public Balance balance(LocalDate asOf, UUID dimensionUnitId, String dimensionAsOf) {
        var visible = access.requireAny(AgentService.READ);
        var d = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimensionUnitId, dimensionAsOf, d);
        var grouped = new TreeMap<String, BalanceRow>();
        var places = new HashMap<Long, OrgDirectory.AreaRegionBranch>();
        var agentCache = new HashMap<Long, Agent>();
        for (var r : receivables.openAsOf(d)) {
            var a = agentCache.computeIfAbsent(r.getAgentId(), id -> agents.findById(id).orElseThrow());
            if (!by.includes(a.getBranchUnitId()) || !visible.allows(a.getBranchUnitId(), r.getFundCode())) {
                continue;
            }
            var p = places.computeIfAbsent(a.getBranchUnitId(), id -> org.areaRegionBranch(id, d));
            var key = a.getAgencyCode() + "|" + r.getGameCode() + "|" + r.getFundCode() + "|" + r.getCategory();
            var prev = grouped.get(key);
            grouped.put(key, new BalanceRow(a.getAgencyCode(), a.getAgencyName(), code(p.area()), code(p.region()),
                    org.unit(a.getBranchUnitId()).orElseThrow().code(), r.getGameCode(), r.getFundCode(), r.getCategory(),
                    (prev == null ? BigDecimal.ZERO : prev.open()).add(r.getOpenAmount())));
        }
        var rows = new ArrayList<>(grouped.values());
        return new Balance(d, rows, totals(rows, BalanceRow::gameCode), totals(rows, BalanceRow::areaCode), totals(rows, BalanceRow::fundCode),
                rows.stream().map(BalanceRow::open).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    record AgingRow(String agencyCode, String agencyName, String branchCode, List<BigDecimal> buckets, BigDecimal total) {
    }

    record Aging(LocalDate asOf, List<String> bucketLabels, List<AgingRow> rows, List<BigDecimal> totals) {
    }

    /** Aging of open receivables by days since the sales date; bucket limits are parameters (e.g. 30, 60, 90). */
    @Transactional(readOnly = true)
    public Aging aging(LocalDate asOf, List<Integer> limits) {
        return aging(asOf, limits, null);
    }

    /** As above, for the agents of the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public Aging aging(LocalDate asOf, List<Integer> limits, UUID dimensionUnitId) {
        return aging(asOf, limits, dimensionUnitId, null);
    }

    @Transactional(readOnly = true)
    public Aging aging(LocalDate asOf, List<Integer> limits, UUID dimensionUnitId, String dimensionAsOf) {
        var visible = access.requireAny(AgentService.READ);
        var d = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimensionUnitId, dimensionAsOf, d);
        var lim = limits == null || limits.isEmpty() ? List.<Integer>of() : limits.stream().sorted().distinct().toList();
        if (lim.isEmpty() || lim.get(0) <= 0) {
            throw new Errors.RuleViolation("INVALID_BUCKETS", "Give the aging bucket limits in days, e.g. 30,60,90");
        }
        var labels = new ArrayList<String>();
        int prev = 0;
        for (var l : lim) {
            labels.add(prev == 0 ? "0-" + l : (prev + 1) + "-" + l);
            prev = l;
        }
        labels.add("over " + prev);
        var byAgent = new TreeMap<String, BigDecimal[]>();
        var names = new HashMap<String, Agent>();
        for (var r : receivables.openAsOf(d)) {
            var a = agents.findById(r.getAgentId()).orElseThrow();
            if (!by.includes(a.getBranchUnitId()) || !visible.allows(a.getBranchUnitId(), r.getFundCode())) {
                continue;
            }
            names.putIfAbsent(a.getAgencyCode(), a);
            var b = byAgent.computeIfAbsent(a.getAgencyCode(), k -> zeros(labels.size()));
            var days = ChronoUnit.DAYS.between(r.getBusinessDate(), d);
            int idx = lim.size();
            for (int i = 0; i < lim.size(); i++) {
                if (days <= lim.get(i)) {
                    idx = i;
                    break;
                }
            }
            b[idx] = b[idx].add(r.getOpenAmount());
        }
        var rows = new ArrayList<AgingRow>();
        var totals = zeros(labels.size());
        byAgent.forEach((code, b) -> {
            var a = names.get(code);
            rows.add(new AgingRow(code, a.getAgencyName(), org.unit(a.getBranchUnitId()).orElseThrow().code(), List.of(b), sum(b)));
            for (int i = 0; i < b.length; i++) {
                totals[i] = totals[i].add(b[i]);
            }
        });
        return new Aging(d, labels, rows, List.of(totals));
    }

    record LedgerEntry(LocalDate date, String kind, String reference, String description, BigDecimal debit, BigDecimal credit,
            BigDecimal balance) {
    }

    record Ledger(String agencyCode, String agencyName, LocalDate from, LocalDate to, BigDecimal opening, List<LedgerEntry> entries,
            BigDecimal closing, BigDecimal agentCredit) {
    }

    /** The agent's subsidiary ledger: sales due (debits), remittances applied, agent credits applied and write-offs (credits). */
    @Transactional(readOnly = true)
    public Ledger ledger(UUID agentId, LocalDate from, LocalDate to) {
        var visible = access.requireAny(AgentService.READ);
        var a = agents.findByPublicId(agentId).orElseThrow(() -> new Errors.NotFound("Agent"));
        ArScopes.requireUnit(access, AgentService.READ, a.getBranchUnitId(), "Agent");
        // a grant limited to some funds at the branch sees only those funds' entries (Inc 165)
        var unit = a.getBranchUnitId();
        java.util.function.Predicate<String> fundOk = fund -> visible.allows(unit, null) || visible.allows(unit, fund);
        var allFunds = visible.allows(unit, null);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfMonth(1) : from;
        if (t.isBefore(f)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The from date is after the to date");
        }
        var all = new ArrayList<LedgerEntry>();
        var bySource = new TreeMap<String, Object[]>();
        for (var r : receivables.forAgent(a.getId(), LocalDate.of(1900, 1, 1), t)) {
            if (!fundOk.test(r.getFundCode())) {
                continue;
            }
            var e = bySource.computeIfAbsent(r.getSourceType() + "|" + r.getSourceRef(), k -> new Object[] {r.getBusinessDate(), r.getGameCode(),
                    BigDecimal.ZERO, r.getSourceType(), r.getSourceRef(), r.getCategory()});
            e[2] = ((BigDecimal) e[2]).add(r.getAmount());
        }
        bySource.forEach((key, e) -> all.add(new LedgerEntry((LocalDate) e[0], (String) e[3], (String) e[4], switch ((String) e[3]) {
            case "PENALTY" -> "Penalty (" + e[5] + "), " + e[1];
            case "FEE" -> "Fee (" + e[5] + ")";
            default -> "Sales due, " + e[1];
        }, (BigDecimal) e[2],
                BigDecimal.ZERO, null)));
        var credit = BigDecimal.ZERO;
        for (var r : remittances.appliedForAgent(a.getId(), LocalDate.of(1900, 1, 1), t)) {
            var applied = allFunds ? r.getAppliedAmount() : r.getApplications().stream().filter(x -> fundOk.test(x.getFundCode()))
                    .map(RemittanceApplication::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (!allFunds && applied.signum() == 0) {
                continue;
            }
            all.add(new LedgerEntry(r.getRemittanceDate(), "REMITTANCE", r.getBankRef(), r.getPaymentMode() + " remittance ("
                    + r.getOutcome().toLowerCase() + ")", BigDecimal.ZERO, applied, null));
            if (allFunds || (r.getExcessFund() != null && fundOk.test(r.getExcessFund()))) {
                credit = credit.add(r.getExcessAmount() == null ? BigDecimal.ZERO : r.getExcessAmount());
            }
        }
        // an agent's credit applied to later dues pays them, and is no longer held as credit (CL-068c)
        for (var x : credits.appliedFor(a.getId(), t)) {
            if (fundOk.test(x.fundCode())) {
                all.add(new LedgerEntry(x.appliedOn(), "AGENT_CREDIT", x.bankRef(), "Agent credit applied (excess of remittance " + x.bankRef() + ") to "
                        + x.fundCode().toLowerCase(java.util.Locale.ROOT) + " due of " + x.dueDate(), BigDecimal.ZERO, x.amount(), null));
            }
            if (allFunds || fundOk.test(x.creditFund())) {
                credit = credit.subtract(x.amount());
            }
        }
        for (var w : writeOffs.findAllByOrderByRequestedAtDesc()) {
            // the older write-offs carry no fund: shown to holders of every fund at the branch
            if (allFunds && w.getAgentId() == a.getId() && "POSTED".equals(w.getStatus())) {
                var date = LocalDate.ofInstant(w.getDecidedAt(), BusinessClock.BUSINESS_ZONE);
                if (!date.isAfter(t)) {
                    all.add(new LedgerEntry(date, "WRITE_OFF", w.getPublicId().toString(), "Write-off: " + w.getReason(), BigDecimal.ZERO,
                            w.getAmount(), null));
                }
            }
        }
        var policyRequests = policyWriteOffs == null ? null : policyWriteOffs.getIfAvailable();
        if (policyRequests != null) {
            for (var w : policyRequests.findByAgentIdAndStatus(a.getId(), "POSTED")) {
                if (!WriteOffRequestService.inScope(visible, w)) {
                    continue;
                }
                if (!w.getPostedOn().isAfter(t)) {
                    all.add(new LedgerEntry(w.getPostedOn(), "WRITE_OFF", w.getRequestNo(), "Write-off " + w.getRequestNo() + " ("
                            + WriteOffPolicy.groundName(w.getGround()) + ")", BigDecimal.ZERO, w.getAmount(), null));
                }
                for (var c : policyRecoveries.getObject().findByRequestIdOrderByRequestedAtAsc(w.getId())) {
                    if ("POSTED".equals(c.getStatus()) && !c.getRecoveredOn().isAfter(t)) {
                        all.add(new LedgerEntry(c.getRecoveredOn(), "RECOVERY", c.getReceiptRef(), "Written-off account reinstated (" + w.getRequestNo() + ")",
                                c.getAmount(), BigDecimal.ZERO, null));
                        all.add(new LedgerEntry(c.getRecoveredOn(), "RECOVERY", c.getReceiptRef(), "Recovery collected (" + w.getRequestNo() + ")",
                                BigDecimal.ZERO, c.getAmount(), null));
                    }
                }
            }
        }
        all.sort(Comparator.comparing(LedgerEntry::date).thenComparing(e -> e.debit().signum() > 0 ? 0 : 1));
        var opening = BigDecimal.ZERO;
        var out = new ArrayList<LedgerEntry>();
        var bal = BigDecimal.ZERO;
        for (var e : all) {
            bal = bal.add(e.debit()).subtract(e.credit());
            if (e.date().isBefore(f)) {
                opening = bal;
            } else {
                out.add(new LedgerEntry(e.date(), e.kind(), e.reference(), e.description(), e.debit(), e.credit(), bal));
            }
        }
        return new Ledger(a.getAgencyCode(), a.getAgencyName(), f, t, opening, out, bal, credit);
    }

    /** Agent's total open receivables, all dates (for monitoring and write-off). */
    BigDecimal openTotal(long agentId) {
        return receivables.open(agentId).stream().map(Receivable::getOpenAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static List<Total> totals(List<BalanceRow> rows, java.util.function.Function<BalanceRow, String> key) {
        var m = new TreeMap<String, BigDecimal>();
        rows.forEach(r -> m.merge(key.apply(r) == null ? "(none)" : key.apply(r), r.open(), BigDecimal::add));
        return m.entrySet().stream().map(e -> new Total(e.getKey(), e.getValue())).toList();
    }

    private static String code(OrgDirectory.Placement p) {
        return p == null ? null : p.code();
    }

    private static BigDecimal[] zeros(int n) {
        var b = new BigDecimal[n];
        java.util.Arrays.fill(b, BigDecimal.ZERO);
        return b;
    }

    private static BigDecimal sum(BigDecimal[] b) {
        var s = BigDecimal.ZERO;
        for (var x : b) {
            s = s.add(x);
        }
        return s;
    }
}
