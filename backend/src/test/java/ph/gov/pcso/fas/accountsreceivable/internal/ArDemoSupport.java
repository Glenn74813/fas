package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.support.Actors;

/**
 * Accounts receivable actions for the local demo portal ({@code localportal.ReceivablesDemo}), each as the given user
 * through the module's services: write-offs, penalties and fees, letters, collection cases, employees, cash advances
 * and their liquidations. Approvals are given by the caller through the workflow, as a second person.
 */
public final class ArDemoSupport {

    public static final String WRITE_OFF_WORKFLOW = WriteOffService.WORKFLOW;
    public static final String FEE_WORKFLOW = PenaltyService.WORKFLOW;
    public static final String LETTER_WORKFLOW = LetterService.WORKFLOW;
    public static final String LIQUIDATION_WORKFLOW = EmployeeAdvanceService.WORKFLOW;
    /** Increment 182: the demo rule for short and excess remittances (TOR 25.1.6). */
    public static final String DEMO_REMITTANCE_RULE = ArConfigSchemas.DEFAULT_REMITTANCE_RULE;

    /** A cash advance as requested: its number and the voucher that pays it. */
    public record Advance(UUID id, String caNo, UUID dvId) {
    }

    /** One expense of a liquidation: account, description, supporting receipt and amount. */
    public record Expense(String account, String description, String receipt, String amount) {
    }

    private final JdbcClient jdbc;
    private final RemittanceService remittances;
    private final WriteOffService writeOffs;
    private final PenaltyService penalties;
    private final LetterService letters;
    private final CollectionCaseService cases;
    private final EmployeeAdvanceService employees;

    public ArDemoSupport(ApplicationContext ctx) {
        this.jdbc = ctx.getBean(JdbcClient.class);
        this.remittances = ctx.getBean(RemittanceService.class);
        this.writeOffs = ctx.getBean(WriteOffService.class);
        this.penalties = ctx.getBean(PenaltyService.class);
        this.letters = ctx.getBean(LetterService.class);
        this.cases = ctx.getBean(CollectionCaseService.class);
        this.employees = ctx.getBean(EmployeeAdvanceService.class);
    }

    /** The agent as the agent master upload template has it (TOR 1.19: the base of an update with before values). */
    public java.util.Map<String, String> agentFileValues(org.springframework.context.ApplicationContext ctx, String code) {
        return ctx.getBean(AgentService.class).templateValues(code).orElseThrow();
    }

    private UUID agent(String code) {
        return jdbc.sql("SELECT public_id FROM ar.agent WHERE agency_code = :c").param("c", code).query(UUID.class).single();
    }

    /** Puts a loaded remittance on hold with the reason (TOR 25.1.16). */
    public void hold(long actor, String bankRef, String note) {
        var id = jdbc.sql("SELECT public_id FROM ar.remittance WHERE bank_ref = :r").param("r", bankRef).query(UUID.class).single();
        Actors.as(actor, () -> remittances.hold(id, note));
    }

    /** Requests the write-off of the agent's small residual balance; returns the workflow document reference. */
    /** Applies a remittance that waited, e.g. once the rule for short and excess remittances is approved. */
    public String retry(long actor, String bankRef) {
        var id = jdbc.sql("SELECT public_id FROM ar.remittance WHERE bank_ref = :r").param("r", bankRef).query(UUID.class).single();
        return Actors.as(actor, () -> remittances.retry(id)).status();
    }

    public UUID requestWriteOff(long actor, String agencyCode, String reason) {
        return Actors.as(actor, () -> writeOffs.request(agent(agencyCode), reason)).id();
    }

    /** Charges the overdue penalties due as of the date. */
    public void assessPenalties(long actor, LocalDate asOf) {
        Actors.as(actor, () -> penalties.assess(asOf));
    }

    /** Requests a manual fee (e.g. a returned check) from the agent; returns the workflow document reference. */
    public UUID requestFee(long actor, String agencyCode, String ruleCode, String reason) {
        return Actors.as(actor, () -> penalties.requestFee(agent(agencyCode), ruleCode, null, reason)).id();
    }

    /** Drafts the dunning letters due as of the date; returns the batch. */
    public UUID dunning(long actor, String debtorType, LocalDate asOf) {
        return Actors.as(actor, () -> letters.generateDunning(debtorType, asOf)).id();
    }

    /** Drafts demand letters to agents owing at least {@code minAmount} since {@code oldestTo} or earlier; returns the batch. */
    public UUID demand(long actor, String templateCode, String minAmount, LocalDate oldestTo) {
        return Actors.as(actor, () -> letters.generateDemand(new LetterService.DemandCriteria("AGENT", templateCode, new BigDecimal(minAmount), null,
                oldestTo, null))).id();
    }

    /** Submits a batch of letters for release. */
    public void submitLetters(long actor, UUID batchId) {
        Actors.as(actor, () -> letters.submit(batchId));
    }

    public UUID openCase(long actor, String debtorType, String debtorCode) {
        return Actors.as(actor, () -> cases.open(debtorType, debtorCode)).id();
    }

    public void caseAction(long actor, UUID caseId, String type, LocalDate date, String notes, String amount, String reference) {
        Actors.as(actor, () -> cases.record(caseId, new CollectionCaseService.ActionInput(type, date, notes, amount == null ? null : new BigDecimal(amount),
                reference)));
    }

    public void closeCase(long actor, UUID caseId, String reason) {
        Actors.as(actor, () -> cases.close(caseId, reason));
    }

    /** An active employee debtor at the office; {@code payee} is the supplier-master record that is paid (null: none yet). */
    public UUID employee(long actor, String no, String name, UUID orgUnit, String position, String email, UUID payee) {
        return Actors.as(actor, () -> employees.saveEmployee(null, new EmployeeAdvanceService.EmployeeInput(no, name, orgUnit, position, email, payee, null,
                null, null))).id();
    }

    /** Requests a cash advance in the OPERATING fund; its voucher goes for approval. */
    public Advance advance(long actor, UUID employee, UUID orgUnit, String purpose, String amount, LocalDate liquidationDue) {
        var a = Actors.as(actor, () -> employees.requestAdvance(new EmployeeAdvanceService.AdvanceInput(employee, "OPERATING", orgUnit, purpose,
                new BigDecimal(amount), liquidationDue)));
        return new Advance(a.id(), a.caNo(), a.dvId());
    }

    /** Submits a liquidation of the advance; returns the workflow document reference. */
    public UUID liquidate(long actor, UUID advance, LocalDate date, List<Expense> expenses, String refund, String refundReceipt) {
        var lines = expenses.stream().map(e -> new EmployeeAdvanceService.LiquidationLineInput(e.account(), e.description(), e.receipt(),
                new BigDecimal(e.amount()))).toList();
        return Actors.as(actor, () -> employees.submitLiquidation(advance, new EmployeeAdvanceService.LiquidationInput(date, lines,
                refund == null ? BigDecimal.ZERO : new BigDecimal(refund), refundReceipt, null))).id();
    }

    /**
     * Dates an advance back (granted on {@code caDate}, to be liquidated by {@code due}), so the demo's schedule and the
     * employees' notices have overdue advances to show; the services only date new advances today.
     */
    public void backdate(String caNo, LocalDate caDate, LocalDate due) {
        jdbc.sql("UPDATE ar.cash_advance SET ca_date = :c, liquidation_due = :d WHERE ca_no = :n").param("c", caDate).param("d", due).param("n", caNo)
                .update();
    }
}
