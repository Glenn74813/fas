package ph.gov.pcso.fas.suppliers.internal;

import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Approved suppliers for other modules' tests and the demo. Synthetic data. */
public final class SupplierFixtures {

    private final ApplicationContext ctx;

    public SupplierFixtures(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** @param tin 9 digits plus branch code, unique per supplier */
    public UUID supplier(long admin, long approver, String code, String name, String tin, String taxCategory,
            String reconciliationAccount) {
        var service = ctx.getBean(SupplierService.class);
        var c = Actors.as(admin, () -> service.requestCreate(code, new SupplierService.Details(name, null, "CORPORATION", tin, "VAT",
                "Manila", "billing@example.invalid", "02-8000-0000", null, "Accounts Receivable", null, 30, "REGULAR", taxCategory,
                reconciliationAccount), "test fixture"));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        return service.findByCode(code).orElseThrow().publicId();
    }

    /** Adds an approved bank account to the supplier and returns its ID. */
    public UUID bankAccount(long admin, long approver, String code, String number) {
        var service = ctx.getBean(SupplierService.class);
        var c = Actors.as(admin, () -> service.requestBankAccount(code, new SupplierService.BankSpec("Synthetic Bank", "Manila", "Supplier " + code,
                number, null), "test fixture"));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        return Actors.as(admin, () -> service.get(code)).bankAccounts().getFirst().id();
    }
}
