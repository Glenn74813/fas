package ph.gov.pcso.fas.suppliers.internal;

import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Demo portal suppliers with full details (TOR 12.2), made by the supplier administrator and decided by the approver. */
public final class SupplierDemoSupport {

    /** The details the supplier master requires; synthetic. */
    public record Spec(String code, String name, String type, String tin, String vat, String address, String email, String phone, String contact,
            int termsDays, String taxCategory) {
    }

    private final ApplicationContext ctx;
    private final SupplierService service;

    public SupplierDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.service = ctx.getBean(SupplierService.class);
    }

    /** Requests the new supplier; when {@code approver} is given, it is approved. Returns the supplier's ID (null while pending). */
    public UUID supplier(long admin, Long approver, Spec s, String reason) {
        var c = Actors.as(admin, () -> service.requestCreate(s.code(), new SupplierService.Details(s.name(), null, s.type(), s.tin(), s.vat(), s.address(),
                s.email(), s.phone(), null, s.contact(), null, s.termsDays(), "REGULAR", s.taxCategory(), "20101010"), reason));
        if (approver == null) {
            return null;
        }
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        return service.findByCode(s.code()).orElseThrow().publicId();
    }

    /** Adds the supplier's bank account for payments, approved. */
    public void bankAccount(long admin, long approver, String code, String bank, String branch, String accountName, String number) {
        var c = Actors.as(admin, () -> service.requestBankAccount(code, new SupplierService.BankSpec(bank, branch, accountName, number, null),
                "Bank details from the supplier's letter (demo)"));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
    }

    /** Changes the supplier's status (ACTIVE, ON_HOLD, BLOCKED or INACTIVE), approved. */
    public void status(long admin, long approver, String code, String status, String reason) {
        var c = Actors.as(admin, () -> service.requestStatus(code, status, reason));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
    }
}
