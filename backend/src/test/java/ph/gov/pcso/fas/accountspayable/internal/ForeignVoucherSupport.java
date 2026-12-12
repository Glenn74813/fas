package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Foreign-currency disbursement vouchers for tests and the demo (TOR 1.14). */
public final class ForeignVoucherSupport {

    /** A voucher as the tests see it: peso and foreign amounts and the rate. */
    public record Voucher(String dvNo, String status, BigDecimal gross, BigDecimal net, String currency, BigDecimal fcGross, BigDecimal fcNet,
            BigDecimal rate) {
    }

    private final VoucherService vouchers;

    public ForeignVoucherSupport(ApplicationContext ctx) {
        this.vouchers = ctx.getBean(VoucherService.class);
    }

    /** A one-billing, one-line draft whose amount is in {@code currency}; {@code rate} null for the approved rate. */
    public UUID draft(long clerk, String fund, UUID unit, UUID supplier, LocalDate date, String particulars, String invoiceNo, String account,
            String currency, String amount, String rate, String rateReason) {
        var a = new BigDecimal(amount);
        return Actors.as(clerk, () -> vouchers.create(new VoucherService.VoucherInput(fund, unit, supplier, date, particulars,
                List.of(new VoucherService.BillingInput(invoiceNo, date, a, null)), List.of(new VoucherService.LineInput(account, null, a)), currency,
                rate == null ? null : new BigDecimal(rate), rateReason))).id();
    }

    public Voucher get(long user, UUID id) {
        var v = Actors.as(user, () -> vouchers.get(id));
        var f = v.foreign();
        return new Voucher(v.dvNo(), v.status(), v.grossAmount(), v.netAmount(), f == null ? null : f.currency(), f == null ? null : f.gross(),
                f == null ? null : f.net(), f == null ? null : f.rate());
    }
}
