package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/**
 * Billing actions for the local demo portal ({@code localportal.ReceivablesDemo}), each as the given user through the
 * module's services: customers, bills (one rent or service line each), payments with their e-receipts, cash sales with
 * their e-invoices, cancellations and recurring schedules. Cancellations and voids are approved by the caller through
 * the workflow, as a second person.
 */
public final class BillingDemoSupport {

    public static final String CANCEL_WORKFLOW = Bill.CANCEL_WORKFLOW;

    /** A bill: its number (null while a draft), total and the workflow reference of its cancellation. */
    public record BillRef(UUID id, String billNo, BigDecimal total) {

        public String cancelRef() {
            return "BILL:" + id;
        }
    }

    private final MasterService master;
    private final BillService bills;
    private final PaymentService payments;
    private final BillingStatements statements;
    private final AdjustmentNoteService notes;

    public BillingDemoSupport(ApplicationContext ctx) {
        this.notes = ctx.getBean(AdjustmentNoteService.class);
        this.master = ctx.getBean(MasterService.class);
        this.bills = ctx.getBean(BillService.class);
        this.payments = ctx.getBean(PaymentService.class);
        this.statements = ctx.getBean(BillingStatements.class);
    }

    /** Requests a credit or debit note on a bill; it waits for approval ({@code BILL_NOTE}). Returns its ID. */
    public UUID note(long actor, String kind, UUID bill, BigDecimal amount, String reason) {
        return Actors.as(actor, () -> notes.request(new AdjustmentNoteService.NoteInput(kind, bill, amount, reason))).id();
    }

    public UUID customer(long actor, String no, String name, String tin, String address, String email, String phone, String type) {
        return Actors.as(actor, () -> master.saveCustomer(null, new MasterService.CustomerInput(no, name, tin, address, email, phone, type, true))).id();
    }

    private static BillService.LineInput line(String revenueCode, String description, String amount, String tax) {
        return new BillService.LineInput("ITEM", "PRINCIPAL", revenueCode, description, BigDecimal.ONE, new BigDecimal(amount), null, tax);
    }

    /** A one-line bill in the OPERATING fund; finalized (numbered, posted and reported to EIS) unless {@code finalize} is false. */
    public BillRef bill(long actor, UUID customer, UUID office, LocalDate date, LocalDate due, String particulars, String revenueCode, String description,
            String amount, String tax, boolean finalize) {
        var draft = Actors.as(actor, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, date, due, particulars,
                List.of(line(revenueCode, description, amount, tax)))));
        var b = finalize ? Actors.as(actor, () -> bills.finalizeBill(draft.id())) : draft;
        return new BillRef(b.id(), b.billNo(), b.total());
    }

    /** Sends the bill to the customer's e-mail address. */
    public void send(long actor, UUID bill) {
        Actors.as(actor, () -> bills.send(bill, null));
    }

    public void requestCancel(long actor, UUID bill, String reason) {
        Actors.as(actor, () -> bills.requestCancel(bill, reason));
    }

    /** Records a payment applied to the bills by the approved default priority; returns the workflow reference of its void. */
    public String pay(long actor, UUID customer, UUID office, LocalDate date, String method, String reference, BigDecimal amount, List<UUID> billIds) {
        var p = Actors.as(actor, () -> payments.record(new PaymentService.PaymentInput(customer, date, method, reference, amount, "OPERATING", office, billIds,
                null, null)));
        return "PAYMENT:" + p.id();
    }

    /** Asks to void a payment and its e-receipt; {@code voidRef} is what {@link #pay} returned. */
    public void requestVoid(long actor, String voidRef, String reason) {
        var id = UUID.fromString(voidRef.substring("PAYMENT:".length()));
        Actors.as(actor, () -> payments.requestVoid(id, reason));
    }

    /** A sale paid on the spot: its bill, payment and e-invoice. */
    public void cashSale(long actor, UUID customer, UUID office, LocalDate date, String method, String reference, String particulars, String revenueCode,
            String description, String amount, String tax) {
        Actors.as(actor, () -> payments.cashSale(new PaymentService.CashSaleInput(customer, date, method, reference, "OPERATING", office, particulars,
                List.of(line(revenueCode, description, amount, tax)))));
    }

    /** A recurring schedule of one line; returns its ID. */
    public UUID recurring(long actor, UUID customer, UUID office, String particulars, String narrative, String description, String amount, String frequency,
            LocalDate first, LocalDate end, int dueDays, boolean autoFinalize) {
        return Actors.as(actor, () -> statements.createRecurring(new BillingStatements.RecurringInput(customer, "OPERATING", office, particulars, narrative,
                List.of(line("RENT", description, amount, null)), frequency, first, end, dueDays, autoFinalize))).id();
    }

    public void setRecurringStatus(long actor, UUID schedule, String status) {
        Actors.as(actor, () -> statements.setRecurringStatus(schedule, status));
    }

    /** Raises the bills of every schedule due by the date; returns how many were raised. */
    public int generateDue(long actor, LocalDate asOf) {
        return Actors.as(actor, () -> statements.generateDue(asOf)).raised();
    }
}
