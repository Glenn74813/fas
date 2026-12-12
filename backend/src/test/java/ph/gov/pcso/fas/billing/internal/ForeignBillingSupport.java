package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Foreign-currency bills and customer payments for tests and the demo (TOR 1.14). */
public final class ForeignBillingSupport {

    /** A bill's peso and foreign figures. */
    public record Bill(UUID id, String billNo, String status, BigDecimal total, BigDecimal paid, String currency, BigDecimal fcTotal, BigDecimal fcPaid,
            BigDecimal rate) {
    }

    /** A payment's peso amount, foreign amount, rate and realized exchange difference. */
    public record Payment(UUID id, BigDecimal amount, BigDecimal unapplied, String currency, BigDecimal foreignAmount, BigDecimal rate, BigDecimal realizedFx,
            String documentNo) {
    }

    private final BillService bills;
    private final PaymentService payments;

    public ForeignBillingSupport(ApplicationContext ctx) {
        this.bills = ctx.getBean(BillService.class);
        this.payments = ctx.getBean(PaymentService.class);
    }

    /** A finalized one-line bill priced in {@code currency} (quantity 1, the revenue code and tax code given). */
    public Bill finalizedBill(long officer, UUID customer, String fund, UUID office, LocalDate date, int dueDays, String particulars, String revenueCode,
            String taxCode, String currency, String price, String rate, String rateReason) {
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, fund, office, date, date.plusDays(dueDays), particulars,
                List.of(new BillService.LineInput("ITEM", "PRINCIPAL", revenueCode, particulars, BigDecimal.ONE, new BigDecimal(price), BigDecimal.ZERO, taxCode)),
                currency, rate == null ? null : new BigDecimal(rate), rateReason)));
        Actors.as(officer, () -> bills.finalizeBill(draft.id()));
        return get(officer, draft.id());
    }

    public Bill get(long user, UUID id) {
        var b = Actors.as(user, () -> bills.get(id));
        var f = b.foreign();
        return new Bill(b.id(), b.billNo(), b.status(), b.total(), b.paid(), f == null ? null : f.currency(), f == null ? null : f.total(),
                f == null ? null : f.paid(), f == null ? null : f.rate());
    }

    /** A payment received in {@code currency} for the bills given, by bank transfer. */
    public Payment pay(long officer, UUID customer, LocalDate date, String fund, UUID office, List<UUID> billIds, String currency, String amount, String reference,
            String rate, String rateReason) {
        var p = Actors.as(officer, () -> payments.record(new PaymentService.PaymentInput(customer, date, "BANK_TRANSFER", reference, new BigDecimal(amount), fund,
                office, billIds, List.of("PENALTY", "INTEREST", "PRINCIPAL"), null, currency, rate == null ? null : new BigDecimal(rate), rateReason)));
        return new Payment(p.id(), p.amount(), p.unapplied(), p.currency(), p.foreignAmount(), p.fxRate(), p.realizedFx(), p.documentNo());
    }

    public void requestVoid(long officer, UUID payment, String reason) {
        Actors.as(officer, () -> payments.requestVoid(payment, reason));
    }
}
