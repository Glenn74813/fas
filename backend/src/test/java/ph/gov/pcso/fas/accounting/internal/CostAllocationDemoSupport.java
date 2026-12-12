package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Cost allocation records for the demo portal (increment 77), through the services as the users would enter them:
 * statistics and their figures, rules of every basis, step-down runs. Each approval is by a second person. All values
 * are synthetic.
 */
public final class CostAllocationDemoSupport {

    public static final String STAT_WORKFLOW = AllocationStatistics.STAT_WORKFLOW;
    public static final String FIGURES_WORKFLOW = AllocationStatistics.FIGURES_WORKFLOW;
    public static final String RUN_WORKFLOW = CostAllocationService.RUN_WORKFLOW;
    public static final String RULE_WORKFLOW = CostAllocationService.RULE_WORKFLOW;

    private final ApplicationContext ctx;
    private final WorkflowFixtures workflow;

    public CostAllocationDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.workflow = new WorkflowFixtures(ctx);
    }

    /** A statistic proposed by {@code maker}, approved by {@code approver} unless null; its ID. */
    public UUID statistic(long maker, Long approver, String code, String name, String unit, String description) {
        var s = Actors.as(maker, () -> ctx.getBean(AllocationStatistics.class).propose(new AllocationStatistics.StatisticInput(code, name, unit, description)));
        if (approver != null) {
            workflow.approve(STAT_WORKFLOW, s.id(), approver);
        }
        return s.id();
    }

    /** A month's figures entered by {@code maker}, approved by {@code approver} unless null (left waiting); the set's ID. */
    public UUID figures(long maker, Long approver, UUID statistic, LocalDate month, String note, Map<UUID, String> values) {
        var list = new ArrayList<AllocationStatistics.FigureInput>();
        values.forEach((unit, v) -> list.add(new AllocationStatistics.FigureInput(unit, new BigDecimal(v))));
        var b = Actors.as(maker, () -> ctx.getBean(AllocationStatistics.class).submitFigures(statistic, new AllocationStatistics.FiguresInput(month, note, list)));
        if (approver != null) {
            workflow.approve(FIGURES_WORKFLOW, b.id(), approver);
        }
        return b.id();
    }

    /** A target: an office ({@code dimension} false) or a unit of a reporting dimension, its account, ratio (or null) and fund (or null). */
    public record Target(UUID unit, boolean dimension, String account, String ratio, String fund) {
    }

    /** A weighted criterion: a statistic, or an account (statistic null), with its weight in percent. */
    public record Criterion(UUID statistic, String account, String weight) {
    }

    /** A rule proposed by {@code maker}, approved by {@code approver} unless null; its ID. */
    public UUID rule(long maker, Long approver, String code, String name, String fund, List<String> pool, UUID poolUnit, String basis, UUID statistic,
            List<Criterion> criteria, List<Target> targets, String poolMode, String poolValue, String dueFrom, String dueTo, Integer sequence, String schedule,
            LocalDate scheduleFrom) {
        var t = targets.stream().map(x -> new CostAllocationService.TargetInput(x.dimension() ? null : x.unit(), x.account(),
                x.ratio() == null ? null : new BigDecimal(x.ratio()), x.dimension() ? x.unit() : null, x.fund())).toList();
        var c = criteria == null ? null : criteria.stream().map(x -> new CostAllocationService.CriterionInput(x.statistic() != null ? "STATISTIC" : "ACCOUNT",
                x.statistic(), x.account(), null, new BigDecimal(x.weight()))).toList();
        var r = Actors.as(maker, () -> ctx.getBean(CostAllocationService.class).propose(new CostAllocationService.RuleInput(code, name, fund, null, poolUnit,
                basis, null, null, t, null, statistic, null, c, pool, poolMode, poolValue == null ? null : new BigDecimal(poolValue), dueFrom, dueTo, sequence,
                schedule, scheduleFrom)));
        if (approver != null) {
            workflow.approve(RULE_WORKFLOW, r.id(), approver);
        }
        return r.id();
    }

    /** A step-down run of the given rules for the period, submitted by {@code maker}; the runs' IDs in step order. */
    public List<UUID> stepDown(long maker, LocalDate from, LocalDate to, List<UUID> rules) {
        return Actors.as(maker, () -> ctx.getBean(CostAllocationService.class).stepDown(new CostAllocationService.StepDownInput(from, to, rules), true))
                .stream().map(CostAllocationService.StepResult::runId).filter(java.util.Objects::nonNull).toList();
    }

    public void approve(String type, UUID id, long approver) {
        workflow.approve(type, id, approver);
    }
}
