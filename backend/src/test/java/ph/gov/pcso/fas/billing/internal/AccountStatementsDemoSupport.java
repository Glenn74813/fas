package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Demo records for the statements of account (TOR 16.2, 16.3; {@code localportal.AccountStatementsDemo}): a PCSO
 * division billed as an internal customer, and a branch account grouped under the demo lessee with a bill, a part
 * payment and a credit note, so the consolidated statement has activity. All synthetic, marked "(demo)".
 */
public final class AccountStatementsDemoSupport {

    private final ApplicationContext ctx;

    public AccountStatementsDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    public void load(long officer, long supervisor, UUID billingOffice, UUID division, LocalDate today) {
        var billing = new BillingDemoSupport(ctx);
        var statements = ctx.getBean(BillingStatements.class);
        var master = ctx.getBean(MasterService.class);
        // the Accounting Division billed for the use of the function room (internal customer of a sub-office of Finance)
        var internal = Actors.as(officer, () -> statements.internalCustomer(new BillingStatements.InternalInput("INT-ACC", null, division))).id();
        billing.bill(officer, internal, billingOffice, today.minusDays(45), today.minusDays(30), "Function room, finance seminar (demo)", "RENT",
                "Use of the 5th-floor function room, 2 days (demo)", "4500.00", null, true);
        billing.bill(officer, internal, billingOffice, today.minusDays(10), today.plusDays(20), "Function room, budget call briefing (demo)", "RENT",
                "Use of the 5th-floor function room, 1 day (demo)", "1200.00", null, true);
        // a branch kiosk account consolidated under the demo lessee: a bill, a part payment and a credit note
        var lessee = Actors.as(officer, () -> master.customers("CUST-0001")).getFirst().id();
        var kiosk = billing.customer(officer, "CUST-0001-K", "Demo Lessee Corp. (branch kiosk) (demo)", "123-456-789-001", "Lobby kiosk, 1 Demo Street, Mandaluyong City",
                null, null, "CORPORATION");
        Actors.as(officer, () -> {
            statements.groupAccount(kiosk, lessee);
            return null;
        });
        var bill = billing.bill(officer, kiosk, billingOffice, today.minusDays(20), today.minusDays(5), "Kiosk space rent (demo)", "RENT",
                "Lobby kiosk space rent, 1 month (demo)", "8000.00", null, true);
        billing.pay(officer, kiosk, billingOffice, today.minusDays(2), "BANK_TRANSFER", "TRF-DEMO-KIOSK-01", new BigDecimal("3000.00"), List.of(bill.id()));
        var note = billing.note(officer, "CREDIT", bill.id(), new BigDecimal("500.00"), "Kiosk closed 2 days for lobby repairs (demo)");
        new WorkflowFixtures(ctx).approve(AdjustmentNoteService.WORKFLOW, note, supervisor);
    }
}
