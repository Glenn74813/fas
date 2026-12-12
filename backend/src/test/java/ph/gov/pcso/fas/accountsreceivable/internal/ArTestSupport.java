package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Accounts receivable actions for other tests and the local demo portal, as the given user. */
public final class ArTestSupport {

    private final AgentService agents;
    private final EmployeeAdvanceService employees;

    private final ApplicationContext ctx;

    public ArTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.agents = ctx.getBean(AgentService.class);
        this.employees = ctx.getBean(EmployeeAdvanceService.class);
    }

    /** An active employee debtor at the org unit, paid as the given supplier-master payee. */
    public UUID employee(long actor, String no, String name, UUID orgUnit, UUID payeeSupplier) {
        return Actors.as(actor, () -> employees.saveEmployee(null, new EmployeeAdvanceService.EmployeeInput(no, name, orgUnit, "Field officer", null,
                payeeSupplier, null, null, null))).id();
    }

    /** As {@link #employee(long, String, String, UUID, UUID)}, linked to a FAS sign-in (public ID) for self-service. */
    public UUID employee(long actor, String no, String name, UUID orgUnit, UUID payeeSupplier, UUID userId) {
        return Actors.as(actor, () -> employees.saveEmployee(null, new EmployeeAdvanceService.EmployeeInput(no, name, orgUnit, "Field officer", null,
                payeeSupplier, null, userId, null))).id();
    }

    /** An active employee of the given employment type (PLANTILLA, CONTRACT_OF_SERVICE, JOB_ORDER), with no payee. */
    public UUID employee(long actor, String no, String name, UUID orgUnit, String position, String employmentType) {
        return Actors.as(actor, () -> employees.saveEmployee(null, new EmployeeAdvanceService.EmployeeInput(no, name, orgUnit, position, null,
                null, null, null, employmentType))).id();
    }

    /** The display name of the sign-in the employee master finds for {@code upn}. */
    public String signIn(long actor, String upn) {
        return Actors.as(actor, () -> employees.signIn(upn).displayName());
    }

    /** An active agent at the branch with a surety bond and agreement valid for a year (synthetic). */
    public UUID agent(long actor, String code, String name, String branchCode, LocalDate today) {
        return Actors.as(actor, () -> agents.create(new AgentService.AgentInput(code, name, branchCode, "INDIVIDUAL", "SURETY",
                new BigDecimal("50000.00"), today.plusYears(1), null, today.plusYears(1), "Demo address", null, null, null))).id();
    }

    /** Records an accountable officer's fidelity bond; returns its ID. */
    public UUID bond(long actor, UUID employee, String bondNo, String issuer, String amount, LocalDate from, LocalDate to) {
        return Actors.as(actor, () -> ctx.getBean(FidelityBondService.class).add(employee, new FidelityBondService.BondInput(bondNo, issuer,
                new java.math.BigDecimal(amount), from, to))).id();
    }

    /** Proposes the allowance for impairment of a fund's receivables and, with {@code approver}, approves it; returns the adjustment. */
    public java.math.BigDecimal allowance(long preparer, Long approver, String fund, UUID office, LocalDate asOf, String reason) {
        var run = Actors.as(preparer, () -> ctx.getBean(ImpairmentAllowanceService.class).propose(new ImpairmentAllowanceService.RunInput(asOf, fund, office,
                reason)));
        if (approver != null) {
            new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(ImpairmentAllowanceService.WORKFLOW, run.id(), approver);
        }
        return run.adjustment();
    }

    public java.math.BigDecimal allowanceRequired(long user, String fund, LocalDate asOf) {
        return Actors.as(user, () -> ctx.getBean(ImpairmentAllowanceService.class).preview(asOf, fund)).required();
    }
}
