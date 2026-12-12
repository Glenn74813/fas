package ph.gov.pcso.fas.billing.internal;

import java.util.List;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Billing set-up for the local demo portal: approved demo templates and a customer (synthetic). */
public final class BillingTestSupport {

    private final ApplicationContext ctx;
    private final MasterService master;

    public BillingTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.master = ctx.getBean(MasterService.class);
    }

    public void demo(long officer, long supervisor) {
        for (var kind : List.of("BILL", "E_INVOICE", "E_RECEIPT")) {
            var title = switch (kind) {
                case "BILL" -> "BILLING STATEMENT (demo)";
                case "E_INVOICE" -> "E-INVOICE (demo)";
                default -> "E-ACKNOWLEDGEMENT RECEIPT (demo)";
            };
            var t = Actors.as(officer, () -> master.requestTemplate(kind, "Demo " + kind, new MasterService.Layout(title,
                    List.of("Philippine Charity Sweepstakes Office (demo layout, not approved by PCSO)", "TIN 000-000-000-000 (demo)"),
                    List.of("This is a demo document of the local portal."), List.of("TIN", "ADDRESS", "DUE_DATE", "TAX_BREAKDOWN", "BARCODE", "PAYMENT_DETAILS"))));
            new WorkflowFixtures(ctx).approve(Bill.TEMPLATE_WORKFLOW, t.id(), supervisor);
        }
        Actors.as(officer, () -> master.saveCustomer(null, new MasterService.CustomerInput("CUST-0001", "Demo Lessee Corp.", "123-456-789-000",
                "1 Demo Street, Mandaluyong City", "billing@demo-lessee.invalid", "0917-000-0001", "CORPORATION", true)));
    }

    /**
     * Template history for the demo (TOR 1.22): a second e-invoice template version in force (the first superseded), and
     * a second e-receipt version scheduled for a later date.
     */
    public void demoTemplateHistory(long officer, long supervisor, java.time.LocalDate scheduledFrom) {
        var wf = new WorkflowFixtures(ctx);
        var invoice = Actors.as(officer, () -> master.requestTemplate("E_INVOICE", "Demo E_INVOICE", new MasterService.Layout("E-INVOICE (demo)",
                List.of("Philippine Charity Sweepstakes Office (demo layout, not approved by PCSO)", "TIN 000-000-000-000 (demo)",
                        "Electronic invoice per RR 7-2024 and RMC 98-2026 (demo)"),
                List.of("This is a demo document of the local portal."), List.of("TIN", "ADDRESS", "DUE_DATE", "TAX_BREAKDOWN", "BARCODE", "PAYMENT_DETAILS")),
                null, "Adds the e-invoicing rule references to the header (demo)"));
        wf.approve(Bill.TEMPLATE_WORKFLOW, invoice.id(), supervisor);
        var receipt = Actors.as(officer, () -> master.requestTemplate("E_RECEIPT", "Demo E_RECEIPT", new MasterService.Layout("E-ACKNOWLEDGEMENT RECEIPT (demo)",
                List.of("Philippine Charity Sweepstakes Office (demo layout, not approved by PCSO)", "TIN 000-000-000-000 (demo)"),
                List.of("This is a demo document of the local portal.", "Not valid for claim of input tax (demo)"),
                List.of("TIN", "ADDRESS", "TAX_BREAKDOWN", "BARCODE", "PAYMENT_DETAILS")), scheduledFrom, "Supplementary-document footer from next month (demo)"));
        wf.approve(Bill.TEMPLATE_WORKFLOW, receipt.id(), supervisor);
    }

    /** Demo statements: an overdue rent bill (for penalties and statements) and a monthly recurring rent schedule. */
    public void demoStatements(long officer, java.util.UUID office, java.time.LocalDate today) {
        var bills = ctx.getBean(BillService.class);
        var customer = Actors.as(officer, () -> master.customers("CUST-0001")).getFirst().id();
        var line = new BillService.LineInput("ITEM", "PRINCIPAL", "RENT", "Canteen space rent, August (demo)", java.math.BigDecimal.ONE,
                new java.math.BigDecimal("15000.00"), null, null);
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, today.minusDays(70), today.minusDays(60),
                "Canteen space rent (demo)", List.of(line))));
        Actors.as(officer, () -> bills.finalizeBill(draft.id()));
        Actors.as(officer, () -> ctx.getBean(BillingStatements.class).createRecurring(new BillingStatements.RecurringInput(customer, "OPERATING", office,
                "Canteen space rent (demo)", "Ground-floor canteen space, about 40 square metres, under lease LC-DEMO-01 (demo).",
                List.of(new BillService.LineInput("ITEM", "PRINCIPAL", "RENT", "Canteen space rent, 1 month (demo)", java.math.BigDecimal.ONE,
                        new java.math.BigDecimal("15000.00"), null, null)), "MONTHLY", today.plusDays(5), null, 15, false)));
    }
}
