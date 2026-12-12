package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Demo portal records for increment 93: assignment rules, bank interface profiles, batches, print runs, manual checks and positive pay. */
public final class CheckPreparationDemoSupport {

    private final ApplicationContext ctx;
    private final CheckAssignmentRules rules;
    private final BankInterfaces interfaces;
    private final CheckBatches batches;
    private final CheckPrinting printing;
    private final ManualChecks manual;
    private final PositivePay positivePay;

    public CheckPreparationDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.rules = ctx.getBean(CheckAssignmentRules.class);
        this.interfaces = ctx.getBean(BankInterfaces.class);
        this.batches = ctx.getBean(CheckBatches.class);
        this.printing = ctx.getBean(CheckPrinting.class);
        this.manual = ctx.getBean(ManualChecks.class);
        this.positivePay = ctx.getBean(PositivePay.class);
    }

    /** A rule proposed by {@code maker}; approved by {@code approver} when given. */
    public void rule(long maker, Long approver, String name, int priority, String fund, String payeeGroup, BigDecimal minAmount, UUID bank, LocalDate from,
            String reason) {
        var r = Actors.as(maker, () -> rules.propose(new CheckAssignmentRules.Proposal(null, name, priority, fund, payeeGroup, null, null, null, minAmount,
                null, bank, from, null, reason)));
        if (approver != null) {
            new WorkflowFixtures(ctx).approve(CheckAssignmentRules.WORKFLOW, r.id(), approver);
        }
    }

    /** A bank interface profile on the demo layouts (spec status DEMO), delivering by API to the simulated bank, approved. */
    public void demoProfile(long maker, long approver, String code, String name, String bankName, UUID bank, LocalDate from) {
        var p = Actors.as(maker, () -> interfaces.propose(new BankInterfaces.Proposal(code, name, bankName, "DEMO", null, true,
                BankFileLayouts.DEMO_POSITIVE_PAY, null, "API", SimulatedBank.CHANNEL.toLowerCase(java.util.Locale.ROOT), null, null,
                BankFileLayouts.DEMO_STATEMENT, PlaceholderLayouts.CHECK_STOCK, new BigDecimal("1.0"), BigDecimal.ZERO, List.of(bank), from,
                "Placeholder layouts PP-CSV-01 and ST-CSV-01 on the simulated bank until the bank sends its specifications (demo)")));
        new WorkflowFixtures(ctx).approve(BankInterfaces.WORKFLOW, p.id(), approver);
    }

    /**
     * Increment 132: a profile on the other placeholder layouts (PP-FIX-01 fixed-width positive pay, ST-940-01 MT940-style
     * statement, CS-BLK-01 blank check stock), files downloaded for the bank's portal, approved.
     */
    public void placeholderProfile(long maker, long approver, String code, String name, String bankName, UUID bank, LocalDate from) {
        var p = Actors.as(maker, () -> interfaces.propose(new BankInterfaces.Proposal(code, name, bankName, "DEMO", null, true,
                BankFileLayouts.PLACEHOLDER_POSITIVE_PAY_FIXED, null, "DOWNLOAD", null, null, null, BankFileLayouts.PLACEHOLDER_STATEMENT_MT940,
                PlaceholderLayouts.CHECK_STOCK, BigDecimal.ZERO, BigDecimal.ZERO, List.of(bank), from,
                "Placeholder layouts PP-FIX-01, ST-940-01 and CS-BLK-01 until the bank sends its specifications (demo)")));
        new WorkflowFixtures(ctx).approve(BankInterfaces.WORKFLOW, p.id(), approver);
    }

    /** Increment 132: an assignment rule scoped to an office (and currency), approved unless {@code approver} is null. */
    public void officeRule(long maker, Long approver, String name, int priority, String fund, UUID orgUnit, String currency, UUID bank, LocalDate from,
            String reason) {
        var r = Actors.as(maker, () -> rules.propose(new CheckAssignmentRules.Proposal(null, name, priority, fund, null, null, orgUnit, currency, null,
                null, bank, from, null, reason)));
        if (approver != null) {
            new WorkflowFixtures(ctx).approve(CheckAssignmentRules.WORKFLOW, r.id(), approver);
        }
    }

    /** Prepares a batch and returns its check IDs in number order. */
    public List<UUID> batch(long preparer, List<UUID> dvIds, UUID bank, LocalDate date, String key, String selection) {
        return Actors.as(preparer, () -> batches.prepare(new CheckBatches.BatchRequest(dvIds, bank, date, key, selection, null))).checks().stream()
                .map(CheckBatches.BatchCheck::checkId).toList();
    }

    /** A print run of the checks, confirmed with none spoiled. */
    public void printRun(long preparer, UUID bank, List<UUID> checkIds) {
        var run = Actors.as(preparer, () -> printing.run(bank, checkIds));
        Actors.as(preparer, () -> printing.alignment(bank));
        Actors.as(preparer, () -> printing.confirm(run.id(), List.of(), null));
    }

    /** A manual check request; approved by the approvers given (in order) and drawn by {@code drawer} when given. */
    public UUID manual(long requester, UUID dvId, UUID bank, LocalDate date, String ground, String reason, List<Long> approvers, Long drawer) {
        var r = Actors.as(requester, () -> manual.request(new ManualChecks.Request(dvId, bank, date, ground, reason)));
        for (var a : approvers) {
            new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, r.id(), a);
        }
        if (drawer != null) {
            Actors.as(drawer, () -> manual.draw(r.id(), null));
        }
        return r.id();
    }

    /**
     * A positive pay file for the account, sent to the simulated bank through the outbox and acknowledged by it (the
     * relay is run once here instead of waiting for its schedule); returns false when there was nothing to report.
     */
    public boolean positivePay(long user, UUID bank) {
        var f = Actors.as(user, () -> positivePay.generate(bank));
        if (f.isEmpty()) {
            return false;
        }
        Actors.as(user, () -> positivePay.send(f.get().id()));
        ph.gov.pcso.fas.integration.internal.OutboxRelaySupport.relayOnce(ctx);
        return true;
    }

    /** Someone presents an altered check at the simulated bank: it comes back as an exception waiting for the treasurer. */
    public void presentAltered(long user, UUID bank) {
        Actors.as(user, () -> ctx.getBean(SimulatedBank.class).present(bank, SimulatedBank.Presentation.ALTERED_AMOUNT));
    }

    /** A check presented to the bank that PCSO never issued, returned by the treasurer. */
    public void exception(long recorder, long decider, UUID bank, String checkNo, LocalDate on, BigDecimal amount) {
        var ex = Actors.as(recorder, () -> positivePay.recordExceptions(bank, List.of(new PositivePay.PresentedCheck(checkNo, on, amount,
                "Unknown payee (demo)", "Check not on the issue file (demo)"))));
        Actors.as(decider, () -> positivePay.decide(ex.getFirst().id(), "RETURN", "Not issued by PCSO; return to the presenting bank (demo)"));
    }
}
