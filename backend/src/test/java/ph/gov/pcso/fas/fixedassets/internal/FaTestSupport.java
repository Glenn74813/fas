package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Property set-up for the local demo portal (synthetic classes). */
public final class FaTestSupport {

    private final ApplicationContext ctx;
    private final RegisterService register;

    public FaTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.register = ctx.getBean(RegisterService.class);
    }

    /** Opening property (held before the system), approved; returns its public ID. */
    public java.util.UUID approvedOpening(long propertyOfficer, long propertyApprover, String classCode, String description, String serialNo, String cost,
            java.time.LocalDate acquired, String fund, java.util.UUID office, String location) {
        var a = Actors.as(propertyOfficer, () -> register.registerOpening(new RegisterService.OpeningInput(classCode, description, null, serialNo, "unit",
                new BigDecimal(cost), acquired, null, null, fund, office, location, null, "Opening inventory (demo)")));
        new WorkflowFixtures(ctx).approve(Fa.REGISTER_WORKFLOW, a.id(), propertyApprover);
        return a.id();
    }

    /** Issues the items to the employee on a PAR (PPE) or ICS (semi-expendable). */
    public void issued(long propertyOfficer, java.util.UUID employee, java.time.LocalDate date, java.util.List<java.util.UUID> assets) {
        var acc = ctx.getBean(AccountabilityService.class);
        var doc = Actors.as(propertyOfficer, () -> acc.create(new AccountabilityService.AccInput(employee, date, null, assets)));
        Actors.as(propertyOfficer, () -> acc.issue(doc.id()));
    }

    public void approvedClass(long propertyOfficer, long chiefAccountant, String code, String name, String kind, Integer lifeMonths, String residualPercent) {
        var c = Actors.as(propertyOfficer, () -> register.requestClass(new RegisterService.ClassInput(code, name, kind, lifeMonths,
                residualPercent == null ? null : new BigDecimal(residualPercent))));
        new WorkflowFixtures(ctx).approve(Fa.CLASS_WORKFLOW, c.id(), chiefAccountant);
    }

    /** Reports property lost, stolen, damaged or destroyed; returns the report's ID. */
    public java.util.UUID loss(long officer, java.util.UUID asset, String kind, java.time.LocalDate date, String circumstances, java.util.UUID accountable,
            String replacementCost) {
        return Actors.as(officer, () -> ctx.getBean(LossService.class).report(new LossService.ReportInput(asset, kind, date, circumstances, accountable,
                replacementCost == null ? null : new BigDecimal(replacementCost)))).id();
    }

    public String reliefRequested(long officer, java.util.UUID loss, java.time.LocalDate date, String reference) {
        return Actors.as(officer, () -> ctx.getBean(LossService.class).requestRelief(loss, new LossService.ReliefInput(date, reference))).status();
    }

    public String reliefDecided(long officer, java.util.UUID loss, boolean granted, java.time.LocalDate date, String reference) {
        return Actors.as(officer, () -> ctx.getBean(LossService.class).decide(loss, new LossService.DecisionInput(granted, date, reference))).status();
    }

    /** Runs the daily property duties for {@code today}: low-valued lives ended, unrequested losses charged. */
    public int[] daily(java.time.LocalDate today) {
        return new int[] {ctx.getBean(AccountabilityService.class).endLowValuedLives(today), ctx.getBean(LossService.class).chargeUnrequested(today)};
    }

    /** A lease of real property in the lease register (demo / test). */
    public void lease(long propertyOfficer, String role, String property, String location, String party, String contractNo, java.time.LocalDate start,
            java.time.LocalDate end, String monthlyRental, java.util.UUID office) {
        var forms = ctx.getBean(PropertyForms.class);
        ph.gov.pcso.fas.support.Actors.as(propertyOfficer, () -> forms.createLease(new PropertyForms.LeaseInput(role, property, location, null, null, party,
                contractNo, start, end, new java.math.BigDecimal(monthlyRental), null, null, "OPERATING", office, null)));
    }

    /** A PPE class that is not depreciated (land, construction in progress), approved. */
    public void approvedNonDepreciableClass(long propertyOfficer, long chiefAccountant, String code, String name) {
        var c = Actors.as(propertyOfficer, () -> register.requestClass(new RegisterService.ClassInput(code, name, "PPE", null, null, false)));
        new WorkflowFixtures(ctx).approve(Fa.CLASS_WORKFLOW, c.id(), chiefAccountant);
    }

    /** Requests a change in estimate (new total life and residual value) and, with {@code approver}, approves it; returns the asset's life after. */
    public Integer reviseEstimate(long officer, Long approver, java.util.UUID asset, int lifeMonths, String residual, String reason) {
        var adj = Actors.as(officer, () -> ctx.getBean(AdjustmentService.class).reviseEstimate(new AdjustmentService.EstimateInput(asset, null, lifeMonths,
                new BigDecimal(residual), reason)));
        if (approver != null) {
            new WorkflowFixtures(ctx).approve(AdjustmentService.WORKFLOW, adj.id(), approver);
        }
        return Actors.as(officer, () -> register.get(asset)).usefulLifeMonths();
    }

    /** Requests an impairment (or its reversal) at the recoverable amount and approves it; returns the accumulated impairment after. */
    public BigDecimal impair(long accountant, long approver, java.util.UUID asset, String recoverable, String basis) {
        var imp = Actors.as(accountant, () -> ctx.getBean(ImpairmentService.class).request(new ImpairmentService.Request(asset, null, new BigDecimal(recoverable),
                basis)));
        new WorkflowFixtures(ctx).approve(Fa.IMPAIRMENT_WORKFLOW, imp.id(), approver);
        return Actors.as(accountant, () -> register.get(asset)).accumulatedImpairment();
    }

    public java.time.LocalDate depreciationStart(long actor, java.util.UUID asset) {
        return Actors.as(actor, () -> register.get(asset)).depreciationStart();
    }

    /** Property acquired other than by purchase (DONATION, TRANSFER_IN or CONSTRUCTION), approved; returns its public ID. */
    public java.util.UUID approvedAcquisition(long propertyOfficer, long propertyApprover, String source, String classCode, String description, String serialNo,
            String cost, String accumulated, java.time.LocalDate acquired, String fund, java.util.UUID office, String location, String reference) {
        var a = Actors.as(propertyOfficer, () -> register.registerOpening(new RegisterService.OpeningInput(classCode, description, null, serialNo, "unit",
                new BigDecimal(cost), acquired, accumulated == null ? null : new BigDecimal(accumulated), accumulated == null ? null : acquired, fund, office, location,
                null, reference, source)));
        new WorkflowFixtures(ctx).approve(Fa.REGISTER_WORKFLOW, a.id(), propertyApprover);
        return a.id();
    }

    /** Measures a lessee lease under PFRS 16 (by contract number) and, with {@code approver}, approves it; returns the measurement's ID. */
    public java.util.UUID leaseMeasured(long officer, Long approver, String contractNo, java.time.LocalDate commencement, String rate, String directCosts, String basis) {
        var lease = ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class).sql("SELECT public_id FROM fa.lease WHERE contract_no = :c").param("c", contractNo)
                .query(java.util.UUID.class).single();
        var m = ph.gov.pcso.fas.support.Actors.as(officer, () -> ctx.getBean(LeaseAccounting.class).measure(lease, new LeaseAccounting.MeasureInput(commencement,
                new BigDecimal(rate), new BigDecimal(directCosts), basis)));
        if (approver != null) {
            new WorkflowFixtures(ctx).approve(LeaseAccounting.WORKFLOW, m.id(), approver);
        }
        return m.id();
    }

    /** Posts the month-ends of approved leases up to {@code today}, as the daily job does; returns how many. */
    public int leaseMonthEnds(java.time.LocalDate today) {
        ph.gov.pcso.fas.shared.context.RequestContext.set(ph.gov.pcso.fas.shared.context.RequestContext.system("fa-leases"));
        try {
            return ctx.getBean(LeaseAccounting.class).postEnded(today);
        } finally {
            ph.gov.pcso.fas.shared.context.RequestContext.clear();
        }
    }

    /** The PFRS 16 lease liability: the present value of the rentals at the annual rate. */
    public static BigDecimal presentValue(BigDecimal payment, int months, BigDecimal annualRate) {
        return LeaseAccounting.presentValue(payment, months, annualRate);
    }
}
