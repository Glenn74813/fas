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

    /**
     * A supplier or claimant in {@code group}; a null {@code code} takes the next number of the group's series. Approved
     * when {@code approver} is given. Returns the code.
     */
    public String create(long admin, Long approver, String code, String group, String name, String type, String tin, String vat, String address,
            String email, String phone, String contact, Integer termsDays, String taxCategory, String reconciliationAccount, String reason) {
        var c = Actors.as(admin, () -> service.requestCreate(code, new SupplierService.Details(name, null, type, tin, vat, address, email, phone, null,
                contact, null, termsDays, group, taxCategory, reconciliationAccount), reason));
        if (approver != null) {
            new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        }
        return c.supplierCode();
    }

    /** Changes the address and contact person from {@code effectiveFrom} (approved when {@code approver} is given). */
    public void moveOffice(long admin, Long approver, String code, String address, String contact, java.time.LocalDate effectiveFrom, String reason) {
        var current = Actors.as(admin, () -> service.get(code));
        var d = new SupplierService.Details(current.name(), current.tradeName(), current.supplierType(), current.tin(), current.vatStatus(), address,
                current.email(), current.phone(), current.philgepsNo(), contact == null ? current.contactPerson() : contact, current.fax(),
                current.paymentTermsDays(), current.accountGroup(), current.taxCategory(), current.reconciliationAccount());
        var c = Actors.as(admin, () -> service.requestDetails(code, d, reason, effectiveFrom, false));
        if (approver != null) {
            new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
        }
    }

    /** A status change from {@code effectiveFrom}, approved. */
    public void statusFrom(long admin, long approver, String code, String status, String reason, java.time.LocalDate effectiveFrom) {
        var c = Actors.as(admin, () -> service.requestStatus(code, status, reason, effectiveFrom));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
    }

    /** A bank account confirmed as {@code verification} states, approved. */
    public void verifiedBankAccount(long admin, long approver, String code, String bank, String branch, String accountName, String number,
            String verification) {
        var c = Actors.as(admin, () -> service.requestBankAccount(code, new SupplierService.BankSpec(bank, branch, accountName, number, null, verification),
                "Bank details from the payee's letter (demo)"));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
    }

    /** Changes the supplier's status (ACTIVE, ON_HOLD, BLOCKED or INACTIVE), approved. */
    public void status(long admin, long approver, String code, String status, String reason) {
        var c = Actors.as(admin, () -> service.requestStatus(code, status, reason));
        new WorkflowFixtures(ctx).approve(SupplierService.WORKFLOW, c.id(), approver);
    }
}
