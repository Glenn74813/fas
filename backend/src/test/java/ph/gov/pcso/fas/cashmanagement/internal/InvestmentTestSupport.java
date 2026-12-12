package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Increment 67 (PFRS 9, 13) investments for the demo portal and tests: classified placements, fair values and expected credit losses. */
public final class InvestmentTestSupport {

    private final ApplicationContext ctx;

    public InvestmentTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** A placement with its face value, cost, nominal rate and PFRS 9 classification, approved by the treasurer; returns its ID. */
    public UUID placed(long officer, long approver, String kind, String issuer, String reference, String bankAccount, String face, String cost, String nominalRate,
            LocalDate placed, LocalDate matures, String classification, String businessModel) {
        var i = Actors.as(officer, () -> ctx.getBean(Investments.class).place(new Investments.PlaceInput(kind, issuer, reference, bankAccount, new BigDecimal(face),
                new BigDecimal(cost), new BigDecimal(nominalRate), placed, matures, classification, businessModel)));
        new WorkflowFixtures(ctx).approve(Investments.WORKFLOW, i.id(), approver);
        return i.id();
    }

    /** A fair value (with its level) proposed and, with {@code approver}, approved; returns the valuation's ID. */
    public UUID fairValue(long preparer, Long approver, UUID investment, LocalDate on, String fairValue, int level, String basis) {
        return valued(preparer, approver, new InvestmentValuations.ValuationInput(investment, "FAIR_VALUE", on, new BigDecimal(fairValue), level, null, basis));
    }

    /** Expected credit losses at a stage proposed and, with {@code approver}, approved; returns the valuation's ID. */
    public UUID ecl(long preparer, Long approver, UUID investment, LocalDate on, int stage, String basis) {
        return valued(preparer, approver, new InvestmentValuations.ValuationInput(investment, "ECL", on, null, null, stage, basis));
    }

    private UUID valued(long preparer, Long approver, InvestmentValuations.ValuationInput in) {
        var v = Actors.as(preparer, () -> ctx.getBean(InvestmentValuations.class).propose(in));
        if (approver != null) {
            Actors.as((long) approver, () -> ctx.getBean(InvestmentValuations.class).approve(v.id()));
        }
        return v.id();
    }

    /** The closing amortised cost of each month of its effective interest schedule; the last is the face value. */
    public List<BigDecimal> scheduleClosings(long actor, UUID id) {
        return Actors.as(actor, () -> ctx.getBean(Investments.class).schedule(id)).stream().map(Investments.ScheduleRow::closing).toList();
    }

    public static BigDecimal effectiveRate(String cost, String face, String nominal, LocalDate placed, LocalDate matures) {
        return Investments.effectiveRate(new BigDecimal(cost), new BigDecimal(face), new BigDecimal(nominal), placed, matures);
    }
}
