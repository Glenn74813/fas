package ph.gov.pcso.fas.accountspayable.internal;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Demo portal records for accounts payable, made as the given users: Requests for Payment, matched supplier invoices,
 * prepaid and accrued schedules, and the decisions on vouchers that {@link ApTestSupport} does not cover.
 */
public final class ApDemoSupport {

    /** One invoiced PO line: quantity at a unit price. */
    public record InvoiceLine(long poLineId, String quantity, String unitPrice) {
    }

    private final ApplicationContext ctx;
    private final PaymentRequestService requests;
    private final InvoiceMatchService invoices;
    private final ExpenseScheduleService schedules;
    private final VoucherService vouchers;
    private final WorkflowFixtures wf;

    public ApDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.requests = ctx.getBean(PaymentRequestService.class);
        this.invoices = ctx.getBean(InvoiceMatchService.class);
        this.schedules = ctx.getBean(ExpenseScheduleService.class);
        this.vouchers = ctx.getBean(VoucherService.class);
        this.wf = new WorkflowFixtures(ctx);
    }

    // --- vouchers ---

    public void approveVoucher(long approver, UUID dv) {
        wf.approve(VoucherService.WORKFLOW, dv, approver);
    }

    public void rejectVoucher(long approver, UUID dv, String reason) {
        wf.reject(VoucherService.WORKFLOW, dv, approver, reason);
    }

    /** The preparer asks to cancel an approved, unpaid voucher and the approver agrees. */
    public void cancelApprovedVoucher(long clerk, long approver, UUID dv, String reason) {
        Actors.as(clerk, () -> vouchers.requestCancel(dv, reason));
        wf.approve(VoucherService.CANCEL_WORKFLOW, dv, approver);
    }

    /** Sets the voucher's kind of claim (setting ap.claim-types). */
    public void claimType(long clerk, UUID dv, String code) {
        Actors.as(clerk, () -> vouchers.setClaimType(dv, code));
    }

    public void submitVoucher(long clerk, UUID dv) {
        Actors.as(clerk, () -> vouchers.submit(dv, null));
    }

    // --- Requests for Payment (TOR 13.1, 13.5) ---

    /** A one-charge, one-billing request saved as a draft, with its supporting document attached; returns its ID. */
    public UUID request(long requisitioner, String fund, UUID office, UUID supplier, LocalDate date, String purpose, String account,
            String description, String computation, String amount, String soaNo, String fileName) {
        var a = new BigDecimal(amount);
        var r = Actors.as(requisitioner, () -> requests.create(new PaymentRequestService.RequestInput(fund, office, supplier, date, purpose, null,
                List.of(new PaymentRequestService.LineInput(account, description, computation, a)),
                List.of(new PaymentRequestService.BillingInput(soaNo, date, a, null)))));
        Actors.as(requisitioner, () -> {
            try {
                return requests.attach(r.id(), fileName, new ByteArrayInputStream(("Synthetic supporting document for " + purpose)
                        .getBytes(StandardCharsets.UTF_8)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
        return r.id();
    }

    public void submitRequest(long requisitioner, UUID id) {
        Actors.as(requisitioner, () -> requests.submit(id));
    }

    public void approveRequest(long manager, UUID id) {
        wf.approve(PaymentRequestService.WORKFLOW, id, manager);
    }

    public void rejectRequest(long manager, UUID id, String reason) {
        wf.reject(PaymentRequestService.WORKFLOW, id, manager, reason);
    }

    /** AP prepares the voucher of an approved request (a draft by the clerk); returns the voucher's ID. */
    public UUID voucherFromRequest(long clerk, UUID id, LocalDate dvDate) {
        return Actors.as(clerk, () -> requests.prepareVoucher(id, dvDate)).dvId();
    }

    // --- supplier invoices matched with the PO and the accepted deliveries (TOR 13.2-13.4) ---

    /** Enters the invoice as a draft (matched, or with its exceptions); returns its ID. */
    public UUID invoice(long clerk, UUID po, String invoiceNo, LocalDate date, String statedTotal, String remarks, List<InvoiceLine> lines) {
        return Actors.as(clerk, () -> invoices.create(new InvoiceMatchService.InvoiceInput(po, invoiceNo, date, date, new BigDecimal(statedTotal), remarks,
                lines.stream().map(l -> new InvoiceMatchService.LineInput(l.poLineId(), new BigDecimal(l.quantity()), new BigDecimal(l.unitPrice()), null))
                        .toList()))).id();
    }

    public String matchStatus(long user, UUID invoice) {
        return Actors.as(user, () -> invoices.get(invoice)).matchStatus();
    }

    public void submitInvoice(long clerk, UUID invoice) {
        Actors.as(clerk, () -> invoices.submit(invoice, null));
    }

    /** The Department Manager approves the matched invoice (its AP clearing entry posts). */
    public void approveInvoice(long manager, UUID invoice) {
        wf.approve(InvoiceMatchService.WORKFLOW, invoice, manager);
    }

    public void cancelInvoice(long clerk, UUID invoice, String reason) {
        Actors.as(clerk, () -> invoices.cancel(invoice, reason));
    }

    /** The voucher of an approved invoice, submitted for approval; returns the voucher's ID. */
    public UUID voucherFromInvoice(long clerk, UUID invoice, LocalDate dvDate, String particulars) {
        return Actors.as(clerk, () -> invoices.prepareVoucher(invoice, dvDate, particulars)).dvId();
    }

    // --- prepaid and accrued expenses (TOR 13.8(3)) ---

    /** A schedule sent for approval; when {@code chief} is given, it is approved. Returns its ID. */
    public UUID schedule(long accountant, Long chief, String kind, String fund, UUID unit, UUID supplier, String description, String reference,
            String balanceAccount, String expenseAccount, String total, LocalDate startMonth, int months) {
        var s = Actors.as(accountant, () -> schedules.create(new ExpenseScheduleService.ScheduleInput(kind, fund, unit, supplier, description, reference,
                balanceAccount, expenseAccount, new BigDecimal(total), startMonth, months)));
        if (chief != null) {
            wf.approve(ExpenseScheduleService.WORKFLOW, s.id(), chief);
        }
        return s.id();
    }

    /** Posts every approved schedule's months ended by {@code asOf}; returns how many were posted. */
    public int postDue(long accountant, LocalDate asOf) {
        return Actors.as(accountant, () -> schedules.postDue(asOf)).posted();
    }
}
