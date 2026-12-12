package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Demo records of increment 94, TOR 16.1 (synthetic): two saved bill templates, a recurring schedule made from one and
 * changed once with its reason, and a penalty bill with a fee whose reduced penalty was approved by another person.
 */
public final class BillingTemplatesDemoSupport {

    private final ApplicationContext ctx;

    public BillingTemplatesDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** People: the billing officer prepares, the billing supervisor approves; the accountants and config users set the fee's rule and account. */
    public void load(long officer, long supervisor, long chief, long controller, long configMaker, long configApprover, UUID office, LocalDate today) {
        // the fee's revenue account, and the penalty rule's later version that keeps its rate, grace and account and adds two fees
        new AccountingFixtures(ctx).rule(chief, controller, "BILLING", "REVENUE", null, "COLLECTION_FEES", "40201990");
        var current = ctx.getBean(ConfigLookup.class).effective(BillingStatements.PENALTY_KEY, today).orElseThrow().value();
        var json = ctx.getBean(ObjectMapper.class);
        ObjectNode rule;
        try {
            rule = (ObjectNode) json.readTree(current);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        var fees = rule.putArray("fees");
        fees.addObject().put("code", "DEMAND_LETTER").put("name", "Demand letter fee (demo)").put("revenueCode", "COLLECTION_FEES")
                .put("amount", new BigDecimal("500.00"));
        fees.addObject().put("code", "COLLECTION").put("name", "Collection charge, 1% of the unpaid principal (demo)").put("revenueCode", "COLLECTION_FEES")
                .put("rate", new BigDecimal("0.01"));
        new ConfigTestSupport(ctx).approved(configMaker, configApprover, BillingStatements.PENALTY_KEY, rule.toString(), today);

        var master = ctx.getBean(MasterService.class);
        var templates = ctx.getBean(BillContentTemplates.class);
        var statements = ctx.getBean(BillingStatements.class);
        var bills = ctx.getBean(BillService.class);
        var customer = Actors.as(officer, () -> master.customers("CUST-0001")).getFirst().id();
        var instructions = "Pay at the Cash Division, PCSO Main Office, Mandaluyong, 8:00 a.m. to 3:00 p.m., or by bank transfer to the account on this bill;"
                + " quote the bill number. Questions: Billing Section, local 1234 (demo).";

        // TOR 16.1: two saved bill templates
        var kiosk = Actors.as(officer, () -> templates.create(new BillContentTemplates.ContentTemplateInput("Kiosk space rent (demo)",
                "Monthly rent of the lobby kiosk under lease LK-DEMO-02 (demo)", customer, "OPERATING", office, "Lobby kiosk space rent (demo)",
                "Lobby kiosk space, about 6 square metres, beside the main entrance, under lease LK-DEMO-02 (demo).\n\n"
                        + "Rent is due within 15 days of the bill date; late payment bears the penalty of the approved rule (demo).",
                instructions, List.of(new BillService.LineInput("ITEM", "PRINCIPAL", "RENT", "Lobby kiosk space rent, 1 month (demo)", BigDecimal.ONE,
                        new BigDecimal("8000.00"), null, null)), 15)));
        Actors.as(officer, () -> templates.create(new BillContentTemplates.ContentTemplateInput("Function hall rental (demo)",
                "One-time use of the function hall by an outside organization (demo)", null, "OPERATING", office, "Function hall rental (demo)",
                "Function hall, 8 hours, with sound system, projector and 100 chairs; cleaning included (demo).", instructions,
                List.of(new BillService.LineInput("ITEM", "PRINCIPAL", "RENT", "Function hall, 8 hours (demo)", BigDecimal.ONE, new BigDecimal("25000.00"), null,
                        null)), 7)));

        // a monthly schedule made from the kiosk template, changed once with its reason
        var schedule = Actors.as(officer, () -> statements.createRecurring(new BillingStatements.RecurringInput(null, null, null, null, null, null, "MONTHLY",
                today.plusDays(10), null, 15, false, null, kiosk.id())));
        var lines = List.of(new BillService.LineInput("ITEM", "PRINCIPAL", "RENT", "Lobby kiosk space rent, 1 month (demo)", BigDecimal.ONE,
                new BigDecimal("8400.00"), null, null));
        Actors.as(officer, () -> ctx.getBean(BillingRecurringChanges.class).edit(schedule.id(), new BillingRecurringChanges.RecurringEdit(
                schedule.particulars(), schedule.narrative(), schedule.collectionInstructions(), lines, today.plusMonths(12), 15, false,
                "Annual 5% escalation under the lease, and the lease ends in a year (demo)")));

        // a penalty bill on an overdue kiosk bill: the penalty reduced with the fee at its computed amount, approved by the supervisor
        var overdue = Actors.as(officer, () -> templates.draftBill(kiosk.id(), new BillContentTemplates.ContentTemplateBill(today.minusDays(75), null, null,
                null)));
        Actors.as(officer, () -> bills.finalizeBill(overdue.id()));
        var computed = Actors.as(officer, () -> statements.assessPenalties(today)).stream().filter(p -> p.billId().equals(overdue.id())).findFirst()
                .orElseThrow().computed();
        var penalty = Actors.as(officer, () -> statements.penaltyBill(overdue.id(), new BillingStatements.PenaltyBillInput(
                computed.divide(BigDecimal.valueOf(2), 2, java.math.RoundingMode.HALF_UP), "Half the penalty: first late payment in three years (demo)", null,
                List.of(new BillingStatements.PenaltyChargeInput("DEMAND_LETTER", null)))));
        var adjustment = Actors.as(officer, () -> ctx.getBean(BillingChargeAdjustments.class).forBill(penalty.id()));
        new WorkflowFixtures(ctx).approve(BillingChargeAdjustments.WORKFLOW, adjustment.id(), supervisor);
        Actors.as(officer, () -> bills.finalizeBill(penalty.id()));

        // a second overdue kiosk bill whose penalty the officer waived and the supervisor rejected: its draft waits for
        // "Change and resubmit" (CL-114)
        var overdue2 = Actors.as(officer, () -> templates.draftBill(kiosk.id(), new BillContentTemplates.ContentTemplateBill(today.minusDays(65), null, null,
                null)));
        Actors.as(officer, () -> bills.finalizeBill(overdue2.id()));
        var waived = Actors.as(officer, () -> statements.penaltyBill(overdue2.id(), new BillingStatements.PenaltyBillInput(BigDecimal.ZERO,
                "Waive the penalty: the lessee says the bill arrived late (demo)", null, List.of(new BillingStatements.PenaltyChargeInput("DEMAND_LETTER", null)))));
        var waiver = Actors.as(officer, () -> ctx.getBean(BillingChargeAdjustments.class).forBill(waived.id()));
        new WorkflowFixtures(ctx).reject(BillingChargeAdjustments.WORKFLOW, waiver.id(), supervisor,
                "The bill was e-mailed on its date; bill the penalty, or reduce it with a better reason (demo)");

        // the kiosk lessee's statement of account e-mailed (the portal's test mail service)
        Actors.as(officer, () -> ctx.getBean(AccountStatementMail.class).send(new AccountStatements.Query(overdue.customerId(), null, null, null, null, false,
                null, null, today, true), "accounts@kiosk-lessee.example"));
    }
}
