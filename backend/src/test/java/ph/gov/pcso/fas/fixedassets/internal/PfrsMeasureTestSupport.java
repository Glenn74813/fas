package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Increment 67 (PAS 16, 23, 40, PFRS 5) measurements of property for the demo portal and tests: prepared by one person, approved by another. */
public final class PfrsMeasureTestSupport {

    private final ApplicationContext ctx;
    private final AssetMeasures measures;

    public PfrsMeasureTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.measures = ctx.getBean(AssetMeasures.class);
    }

    private static BigDecimal dec(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    private UUID measure(long preparer, Long approver, AssetMeasures.MeasureInput in) {
        var m = Actors.as(preparer, () -> measures.propose(in));
        if (approver != null) {
            Actors.as((long) approver, () -> measures.approve(m.id()));
        }
        return m.id();
    }

    /** Classifies as held for sale at fair value less costs to sell (PFRS 5 ¶15). */
    public UUID heldForSale(long preparer, Long approver, UUID asset, LocalDate date, String fairValue, String costsToSell, int level, String basis) {
        return measure(preparer, approver, new AssetMeasures.MeasureInput("HFS_CLASSIFY", asset, date, dec(fairValue), dec(costsToSell), level, null, null, null, null,
                null, null, basis));
    }

    public UUID remeasureHeldForSale(long preparer, Long approver, UUID asset, LocalDate date, String fairValue, String costsToSell, int level, String basis) {
        return measure(preparer, approver, new AssetMeasures.MeasureInput("HFS_REMEASURE", asset, date, dec(fairValue), dec(costsToSell), level, null, null, null,
                null, null, null, basis));
    }

    /** No longer held for sale, with the recoverable amount at the date of the decision not to sell (PFRS 5 ¶27). */
    public UUID declassify(long preparer, Long approver, UUID asset, LocalDate date, String recoverable, String basis) {
        return measure(preparer, approver, new AssetMeasures.MeasureInput("HFS_DECLASSIFY", asset, date, new BigDecimal(recoverable), null, null, null, null, null,
                null, null, null, basis));
    }

    public UUID sold(long preparer, Long approver, UUID asset, LocalDate date, String proceeds, String basis) {
        return measure(preparer, approver, new AssetMeasures.MeasureInput("HFS_SALE", asset, date, null, null, null, dec(proceeds), null, null, null, null, null, basis));
    }

    public UUID revalued(long preparer, Long approver, UUID asset, LocalDate date, String fairValue, int level, String basis) {
        return measure(preparer, approver, new AssetMeasures.MeasureInput("REVALUATION", asset, date, dec(fairValue), null, level, null, null, null, null, null, null,
                basis));
    }

    public UUID borrowingCost(long preparer, Long approver, UUID asset, LocalDate from, LocalDate to, String ratePercent, String expenditure, String incurred,
            String borrowing, String basis) {
        return measure(preparer, approver, new AssetMeasures.MeasureInput("BORROWING_COST", asset, to, null, null, null, dec(incurred), dec(ratePercent), from, to,
                dec(expenditure), borrowing, basis));
    }

    public UUID investmentPropertyFairValue(long preparer, Long approver, UUID asset, LocalDate date, String fairValue, int level, String basis) {
        return measure(preparer, approver, new AssetMeasures.MeasureInput("IP_FAIR_VALUE", asset, date, dec(fairValue), null, level, null, null, null, null, null, null,
                basis));
    }

    /** Changes a class's measurement model (PAS 16 ¶29). */
    public void policy(long preparer, long approver, String classCode, String measurement, String reason) {
        var p = Actors.as(preparer, () -> measures.proposePolicy(new AssetMeasures.PolicyInput(classCode, measurement, reason)));
        Actors.as(approver, () -> measures.approvePolicy(p.id()));
    }

    /** The carrying amount as the PFRS register shows it. */
    public BigDecimal bookValue(long actor, UUID asset) {
        return Actors.as(actor, () -> measures.assets()).stream().filter(a -> a.id().equals(asset)).findFirst().orElseThrow().bookValue();
    }

    /** A lease where PCSO is the lessor of a registered asset (investment property earning rentals). */
    public void lessorLease(long propertyOfficer, UUID asset, String property, String location, String party, String contractNo, LocalDate start, LocalDate end,
            String monthlyRental, UUID office) {
        var forms = ctx.getBean(PropertyForms.class);
        Actors.as(propertyOfficer, () -> forms.createLease(new PropertyForms.LeaseInput("LESSOR", property, location, null, asset, party, contractNo, start, end,
                new BigDecimal(monthlyRental), null, null, "OPERATING", office, null)));
    }

    /** Reclassifies an asset to another class (e.g. PPE to investment property on a change in use) and approves it. */
    public void reclassified(long officer, long approver, UUID asset, LocalDate date, String toClass, String reason) {
        var adj = Actors.as(officer, () -> ctx.getBean(AdjustmentService.class).reclassify(new AdjustmentService.ReclassificationInput(asset, date, toClass, reason)));
        new WorkflowFixtures(ctx).approve(AdjustmentService.WORKFLOW, adj.id(), approver);
    }
}
