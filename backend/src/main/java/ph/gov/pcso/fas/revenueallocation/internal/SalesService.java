package ph.gov.pcso.fas.revenueallocation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.AgentDirectory;
import ph.gov.pcso.fas.accountsreceivable.ReceivablesApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Revenue allocation of uploaded sales (TOR 19, 20). Each sales line is split over the funds and their categories by
 * the ratios approved for its game on the sales date (TOR 19.7, 19.10), which opens the agent's receivables per fund
 * (TOR 19.12). Per sales date, one journal records (TOR 20.1), linked to the upload job with the date in its event,
 * by branch and with the agent on the receivable lines: Dr {@code SALES/RECEIVABLE} (net due) and {@code SALES/DEDUCTION} (the agent's deductions) / Cr {@code SALES/REVENUE}
 * for drawn sales or {@code SALES/ADVANCE} for advance sales (TOR 20.3), each with the category as subtype. Once its
 * draw is held, an advance sale is recognized: Dr {@code SALES/ADVANCE} / Cr {@code SALES/REVENUE}.
 */
@Service
class SalesService {

    static final String UPLOAD = "rev:sales:upload";
    static final String EVENT = ReceivablesApi.RECEIVABLE_EVENT;

    private final SalesLineRepository sales;
    private final GameRepository games;
    private final RevSettings settings;
    private final AgentDirectory agents;
    private final ReceivablesApi receivables;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ReportingDimensions dimensions;

    SalesService(SalesLineRepository sales, GameRepository games, RevSettings settings, AgentDirectory agents, ReceivablesApi receivables,
            PostingApi posting, AccountDetermination rules, OrgDirectory org, AccessGuard access, BusinessClock clock, AuditTrail audit,
            ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.sales = sales;
        this.games = games;
        this.settings = settings;
        this.agents = agents;
        this.receivables = receivables;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    record SaleInput(LocalDate businessDate, LocalDate drawDate, String gameCode, String agencyCode, BigDecimal gross, BigDecimal deductions) {
    }

    /** Problems with one sales row: the game, the agent and an approved rule must exist, and the split must work. */
    List<String> problems(SaleInput in) {
        var out = new ArrayList<String>();
        var game = games.findByCode(in.gameCode().toUpperCase(Locale.ROOT));
        if (game.isEmpty() || !game.get().isActive()) {
            out.add("Unknown or inactive game " + in.gameCode());
        }
        var agent = agents.findByCode(in.agencyCode());
        if (agent.isEmpty()) {
            out.add("Agency " + in.agencyCode() + " is not in the agent master file; upload or add it first");
        } else if (!agent.get().active()) {
            out.add("Agency " + in.agencyCode() + " is inactive");
        }
        if (in.drawDate().isBefore(in.businessDate())) {
            out.add("The draw date is before the sales date");
        }
        if (in.gross().signum() <= 0 || in.gross().stripTrailingZeros().scale() > 2) {
            out.add("Gross sales must be a positive amount in centavos");
        }
        if (in.deductions().signum() < 0 || in.deductions().compareTo(in.gross()) > 0 || in.deductions().stripTrailingZeros().scale() > 2) {
            out.add("Deductions must be between zero and the gross sales, in centavos");
        }
        if (game.isPresent() && out.isEmpty()) {
            var rule = settings.rule(game.get().getCode(), in.businessDate());
            if (rule.isEmpty()) {
                out.add("No approved allocation ratios for " + game.get().getCode() + " on " + in.businessDate() + " (" + RevSettings.RULES + ")");
            } else {
                try {
                    AllocationRules.split(rule.get().rule(), in.gross(), in.deductions());
                } catch (IllegalArgumentException e) {
                    out.add(e.getMessage());
                }
            }
        }
        return out;
    }

    boolean exists(String agencyCode, String gameCode, LocalDate businessDate, LocalDate drawDate) {
        return agents.findByCode(agencyCode).map(a -> sales.existsByAgentIdAndGameCodeAndBusinessDateAndDrawDate(a.id(),
                gameCode.toUpperCase(Locale.ROOT), businessDate, drawDate)).orElse(false);
    }

    /** Allocates and posts an approved sales upload, all or nothing (called on import commit). */
    void allocate(List<SaleInput> inputs, String jobId) {
        var now = clock.now();
        var cache = new HashMap<String, RevSettings.VersionedRule>();
        var byDate = new TreeMap<LocalDate, List<SalesLine>>();
        for (var in : inputs) {
            var game = in.gameCode().toUpperCase(Locale.ROOT);
            var agent = agents.findByCode(in.agencyCode()).orElseThrow();
            var rule = cache.computeIfAbsent(game + "|" + in.businessDate(), k -> settings.rule(game, in.businessDate()).orElseThrow(
                    () -> new Errors.RuleViolation("NO_ALLOCATION_RULE", "No approved allocation ratios for " + game + " on " + in.businessDate())));
            var shares = AllocationRules.split(rule.rule(), in.gross(), in.deductions());
            var line = sales.save(new SalesLine(jobId, in.businessDate(), in.drawDate(), game, agent.id(), agent.branchUnitId(), in.gross(),
                    in.deductions(), rule.versionId(), shares.stream().map(AllocationLine::new).toList(), now));
            receivables.recognize(agent.id(), "SALES", line.getPublicId().toString(), in.businessDate(), game,
                    shares.stream().map(s -> new ReceivablesApi.Share(s.fund(), s.category(), s.net())).toList());
            byDate.computeIfAbsent(in.businessDate(), d -> new ArrayList<>()).add(line);
        }
        byDate.forEach((date, lines) -> post(date, lines, jobId));
        audit.record(AuditEntry.of(GameService.MODULE, "sales", "SALES_ALLOCATED").object("ImportJob", jobId).severity(AuditEntry.Severity.MEDIUM)
                .after(Map.of("lines", inputs.size(), "gross", inputs.stream().map(SaleInput::gross).reduce(BigDecimal.ZERO, BigDecimal::add)
                        .toPlainString())).build());
    }

    private void post(LocalDate date, List<SalesLine> lines, String jobId) {
        var receivable = new TreeMap<String, BigDecimal>();   // agent|branch|fund|category
        var deduction = new TreeMap<String, BigDecimal>();    // branch|fund|category
        var credit = new TreeMap<String, BigDecimal>();       // branch|fund|category|role
        for (var s : lines) {
            var agent = agents.findById(s.getAgentId()).orElseThrow();
            var role = s.advance() ? "ADVANCE" : "REVENUE";
            for (var a : s.getAllocation()) {
                var at = s.getBranchUnitId() + "|" + a.getFundCode() + "|" + a.getCategory();
                receivable.merge(agent.agencyCode() + "|" + at, a.getNetShare(), BigDecimal::add);
                deduction.merge(at, a.getDeductionShare(), BigDecimal::add);
                credit.merge(at + "|" + role, a.getGrossShare(), BigDecimal::add);
            }
        }
        var units = new HashMap<Long, UUID>();
        var out = new ArrayList<PostingApi.Line>();
        var text = "Sales of " + date + " (upload " + jobId + ")";
        receivable.forEach((k, amount) -> {
            var p = k.split("\\|");
            if (amount.signum() > 0) {
                out.add(new PostingApi.Line(rules.account(EVENT, ReceivablesApi.RECEIVABLE_ROLE, p[2], p[3], date), p[2], unit(units, p[1]), amount,
                        null, text, ReceivablesApi.SUBLEDGER, p[0]));
            }
        });
        deduction.forEach((k, amount) -> {
            var p = k.split("\\|");
            if (amount.signum() > 0) {
                out.add(new PostingApi.Line(rules.account(EVENT, "DEDUCTION", p[1], p[2], date), p[1], unit(units, p[0]), amount, null, text, null, null));
            }
        });
        credit.forEach((k, amount) -> {
            var p = k.split("\\|");
            out.add(new PostingApi.Line(rules.account(EVENT, p[3], p[1], p[2], date), p[1], unit(units, p[0]), null, amount, text, null, null));
        });
        // One journal per sales date, all linked to the upload job (the drilldown lists them all under it); the event
        // names the date, as the link (source type, job, event) is unique and would otherwise return the first date's
        // journal for every later date, leaving those dates out of the GL (Inc 184).
        var posted = posting.post(new PostingApi.PostingRequest(GameService.MODULE, "SALES_UPLOAD", jobId, allocatedEvent(date),
                "sales:" + jobId + ":" + date, date, date, false, text, out));
        lines.forEach(l -> l.posted(posted.journalId()));
    }

    /** The posting-link event of one sales date's journal in an upload: ALLOCATED_yyyy-mm-dd. */
    static String allocatedEvent(LocalDate date) {
        return "ALLOCATED_" + date;
    }

    private UUID unit(Map<Long, UUID> cache, String id) {
        return cache.computeIfAbsent(Long.valueOf(id), u -> org.unit(u).orElseThrow().publicId());
    }

    record Recognition(LocalDate upTo, int lines, BigDecimal gross, List<UUID> journals) {
    }

    /** Recognizes as revenue the advance sales whose draw was held on or before {@code upTo} (TOR 19.5, 20.3). */
    @Transactional
    public Recognition recognizeAdvance(LocalDate upTo) {
        access.require(UPLOAD);
        var d = upTo == null ? clock.today() : upTo;
        if (d.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Only draws already held can be recognized");
        }
        return recognize(d, true);
    }

    /**
     * The evening job ({@link AdvanceRecognitionJob}): recognizes the advance sales of every draw held up to
     * {@code upTo}. It takes only lines not yet recognized, under a row lock, so a second run (another node, or a user's
     * recognition the same day) finds nothing and posts nothing.
     */
    @Transactional
    public Recognition recognizeScheduled(LocalDate upTo) {
        return recognize(upTo, false);
    }

    private Recognition recognize(LocalDate d, boolean auditEmpty) {
        var byDraw = new TreeMap<LocalDate, List<SalesLine>>();
        sales.lockAdvanceDrawnBy(d).forEach(s -> byDraw.computeIfAbsent(s.getDrawDate(), k -> new ArrayList<>()).add(s));
        var journals = new ArrayList<UUID>();
        var gross = BigDecimal.ZERO;
        int count = 0;
        for (var e : byDraw.entrySet()) {
            var draw = e.getKey();
            var amounts = new TreeMap<String, BigDecimal>(); // branch|fund|category
            for (var s : e.getValue()) {
                s.getAllocation().forEach(a -> amounts.merge(s.getBranchUnitId() + "|" + a.getFundCode() + "|" + a.getCategory(), a.getGrossShare(),
                        BigDecimal::add));
                gross = gross.add(s.getGrossSales());
                count++;
            }
            var units = new HashMap<Long, UUID>();
            var lines = new ArrayList<PostingApi.Line>();
            var text = "Advance sales drawn on " + draw;
            amounts.forEach((k, amount) -> {
                var p = k.split("\\|");
                lines.add(new PostingApi.Line(rules.account(EVENT, "ADVANCE", p[1], p[2], draw), p[1], unit(units, p[0]), amount, null, text, null, null));
                lines.add(new PostingApi.Line(rules.account(EVENT, "REVENUE", p[1], p[2], draw), p[1], unit(units, p[0]), null, amount, text, null, null));
            });
            var posted = posting.post(new PostingApi.PostingRequest(GameService.MODULE, "ADVANCE_SALES", draw + ":" + e.getValue().get(0).getPublicId(), "DRAWN",
                    "advance-sales:" + draw + ":" + e.getValue().get(0).getPublicId(), draw, draw, false, text, lines));
            e.getValue().forEach(s -> s.recognized(posted.journalId(), draw));
            journals.add(posted.journalId());
        }
        if (count > 0 || auditEmpty) {
            audit.record(AuditEntry.of(GameService.MODULE, "sales", "ADVANCE_SALES_RECOGNIZED").object("AdvanceSales", d)
                    .after(Map.of("lines", count, "gross", gross.toPlainString())).build());
        }
        return new Recognition(d, count, gross, journals);
    }

    // --- reports ---

    record AllocationRow(String areaCode, String regionCode, String branchCode, String gameCode, String salesType, String fundCode,
            String category, BigDecimal gross, BigDecimal deductions, BigDecimal net, String period) {
    }

    record Reconciliation(BigDecimal sourceGross, BigDecimal allocatedGross, BigDecimal sourceNet, BigDecimal allocatedNet, int lines,
            int linesNotPosted, boolean balanced) {
    }

    /** {@code coverage}: the reporting dimension covered (TOR 1.2), empty for all offices. */
    record AllocationReport(LocalDate from, LocalDate to, String level, List<AllocationRow> rows, Map<String, BigDecimal> grossByFund,
            Reconciliation reconciliation, String coverage, String period) {
    }

    /**
     * Allocation by area, region or branch, game, fund and category for sales dated in the range (TOR 19.3, 19.7,
     * 25.1.8), reconciled to the source sales (MP-8.1-09).
     */
    @Transactional(readOnly = true)
    public AllocationReport allocation(LocalDate from, LocalDate to, String level, String salesType) {
        return allocation(from, to, level, salesType, ReportingDimensions.By.ALL);
    }

    /**
     * As above for the branches under a unit of a reporting dimension (TOR 1.2). Branches are grouped by area, region and
     * branch with their placements across the structure: as the structure stood on each sale's date, or, on the
     * {@value ReportingDimensions#AS_OF_CURRENT} basis, as it stands now (TOR 1.4: reports after a re-categorisation).
     */
    @Transactional(readOnly = true)
    public AllocationReport allocation(LocalDate from, LocalDate to, String level, String salesType, ReportingDimensions.By dimension) {
        return allocation(from, to, level, salesType, dimension, null);
    }

    /** Periods the allocation can be broken down by: the whole range, each day or each month (TOR 19.3). */
    static final List<String> PERIODS = List.of("TOTAL", "DAY", "MONTH");

    /**
     * As above, with each row also per day or per month of the sales date when {@code period} is DAY or MONTH, so the
     * daily and the monthly allocation come from the same figures (TOR 19.3, 19.5).
     */
    @Transactional(readOnly = true)
    public AllocationReport allocation(LocalDate from, LocalDate to, String level, String salesType, ReportingDimensions.By dimension, String period) {
        var visible = access.requireAny(GameService.READ);
        var per = period == null || period.isBlank() ? "TOTAL" : period.trim().toUpperCase(Locale.ROOT);
        if (!PERIODS.contains(per)) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Period is TOTAL, DAY or MONTH");
        }
        var t = to == null ? clock.today() : to;
        var f = from == null ? t : from;
        var by = dimensions.filter(dimension, t);
        var current = dimension != null && ReportingDimensions.AS_OF_CURRENT.equalsIgnoreCase(dimension.basis() == null ? "" : dimension.basis());
        var today = clock.today();
        var onDate = new HashMap<String, OrgDirectory.AreaRegionBranch>();
        var lv = level == null || level.isBlank() ? "BRANCH" : level.trim().toUpperCase(Locale.ROOT);
        if (!List.of("AREA", "REGION", "BRANCH").contains(lv)) {
            throw new Errors.RuleViolation("INVALID_LEVEL", "Level is AREA, REGION or BRANCH");
        }
        var type = salesType == null || salesType.isBlank() ? null : salesType.trim().toUpperCase(Locale.ROOT);
        var places = new HashMap<Long, OrgDirectory.AreaRegionBranch>();
        var grouped = new TreeMap<String, BigDecimal[]>();
        var keys = new HashMap<String, String[]>();
        var byFund = new TreeMap<String, BigDecimal>();
        BigDecimal srcGross = BigDecimal.ZERO, srcNet = BigDecimal.ZERO, allocGross = BigDecimal.ZERO, allocNet = BigDecimal.ZERO;
        int n = 0, unposted = 0;
        for (var s : sales.between(f, t)) {
            if (type != null && !type.equals(s.getSalesType()) || !by.includes(s.getBranchUnitId())) {
                continue;
            }
            if (!visible.allowsUnit(s.getBranchUnitId())) {
                continue; // another branch's sales (Inc 165)
            }
            n++;
            unposted += s.getJournalId() == null ? 1 : 0;
            srcGross = srcGross.add(s.getGrossSales());
            srcNet = srcNet.add(s.getNetDue());
            var p = current ? places.computeIfAbsent(s.getBranchUnitId(), id -> org.areaRegionBranch(id, today))
                    : onDate.computeIfAbsent(s.getBranchUnitId() + "|" + s.getBusinessDate(), k -> org.areaRegionBranch(s.getBranchUnitId(), s.getBusinessDate()));
            var area = p.area() == null ? null : p.area().code();
            var region = lv.equals("AREA") || p.region() == null ? null : p.region().code();
            var branch = lv.equals("BRANCH") ? (p.branch() == null ? org.unit(s.getBranchUnitId()).orElseThrow().code() : p.branch().code()) : null;
            var when = switch (per) {
                case "DAY" -> s.getBusinessDate().toString();
                case "MONTH" -> s.getBusinessDate().toString().substring(0, 7);
                default -> null;
            };
            for (var a : s.getAllocation()) {
                var k = when + "|" + area + "|" + region + "|" + branch + "|" + s.getGameCode() + "|" + s.getSalesType() + "|" + a.getFundCode() + "|"
                        + a.getCategory();
                keys.putIfAbsent(k, new String[] {area, region, branch, s.getGameCode(), s.getSalesType(), a.getFundCode(), a.getCategory(), when});
                var v = grouped.computeIfAbsent(k, x -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                v[0] = v[0].add(a.getGrossShare());
                v[1] = v[1].add(a.getDeductionShare());
                v[2] = v[2].add(a.getNetShare());
                byFund.merge(a.getFundCode(), a.getGrossShare(), BigDecimal::add);
                allocGross = allocGross.add(a.getGrossShare());
                allocNet = allocNet.add(a.getNetShare());
            }
        }
        var rows = grouped.entrySet().stream().map(e -> {
            var k = keys.get(e.getKey());
            return new AllocationRow(k[0], k[1], k[2], k[3], k[4], k[5], k[6], e.getValue()[0], e.getValue()[1], e.getValue()[2], k[7]);
        }).toList();
        var recon = new Reconciliation(srcGross, allocGross, srcNet, allocNet, n, unposted,
                srcGross.compareTo(allocGross) == 0 && srcNet.compareTo(allocNet) == 0 && unposted == 0);
        return new AllocationReport(f, t, lv, rows, byFund, recon, by.label(), per);
    }

    record AdvanceRow(LocalDate businessDate, LocalDate drawDate, String areaCode, String regionCode, String branchCode, String gameCode,
            String agencyCode, BigDecimal gross, String status, LocalDate recognizedOn) {
    }

    /** Advance sales sold in the range, with their draw and whether they are recognized yet (TOR 20.3). */
    @Transactional(readOnly = true)
    public List<AdvanceRow> advanceSales(LocalDate from, LocalDate to) {
        var visible = access.requireAny(GameService.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t : from;
        var places = new HashMap<Long, OrgDirectory.AreaRegionBranch>();
        return sales.advanceSoldBetween(f, t).stream().filter(s -> visible.allowsUnit(s.getBranchUnitId())).map(s -> {
            var p = places.computeIfAbsent(s.getBranchUnitId(), id -> org.areaRegionBranch(id, s.getBusinessDate()));
            return new AdvanceRow(s.getBusinessDate(), s.getDrawDate(), p.area() == null ? null : p.area().code(),
                    p.region() == null ? null : p.region().code(), org.unit(s.getBranchUnitId()).orElseThrow().code(), s.getGameCode(),
                    agents.findById(s.getAgentId()).orElseThrow().agencyCode(), s.getGrossSales(),
                    s.getRecognizedJournalId() == null ? "PENDING_DRAW" : "RECOGNIZED", s.getRecognizedOn());
        }).toList();
    }
}
