package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Demo portal records for the cashier's counter and deposits (increment 86, TOR 10.2), made as the given users. */
public final class CollectionDeskDemoSupport {

    private final CollectionDesk desk;
    private final CollectionService collections;

    private final CardSettlements cards;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    public CollectionDeskDemoSupport(ApplicationContext ctx) {
        this.desk = ctx.getBean(CollectionDesk.class);
        this.collections = ctx.getBean(CollectionService.class);
        this.cards = ctx.getBean(CardSettlements.class);
        this.jdbc = ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class);
    }

    /** The cash the cashier's open session should hold, or null when no session is open. */
    public BigDecimal cashOnHand(long cashier) {
        var s = Actors.as(cashier, () -> desk.current()).session();
        return s == null ? null : s.cashOnHand();
    }

    /** Closes the cashier's open session with a count of {@code counted} in the fewest bills and coins; returns the session's ID. */
    public UUID close(long cashier, BigDecimal counted, String explanation) {
        var s = Actors.as(cashier, () -> desk.current()).session();
        return Actors.as(cashier, () -> desk.close(s.id(), pieces(counted), explanation)).id();
    }

    public UUID open(long cashier, String changeFund) {
        return Actors.as(cashier, () -> desk.open(new BigDecimal(changeFund))).id();
    }

    /** Collects an order: cash, and a check when {@code checkAmount} is given; {@code tendered} the cash handed over (optional). Returns the receipt's ID. */
    public UUID collect(long cashier, String opNo, String cash, String checkAmount, String checkNo, String checkBank, LocalDate checkDate, String tendered) {
        var payments = new ArrayList<CollectionService.PaymentInput>();
        if (cash != null) {
            payments.add(new CollectionService.PaymentInput("CASH", new BigDecimal(cash), null, null, null));
        }
        if (checkAmount != null) {
            payments.add(new CollectionService.PaymentInput("CHECK", new BigDecimal(checkAmount), checkNo, checkBank, checkDate));
        }
        return Actors.as(cashier, () -> collections.issueReceipt(opNo, payments, tendered == null ? null : new BigDecimal(tendered))).id();
    }

    /**
     * Increment 102 (CL-021): collects an order with any mix of payments. Each is "CASH|amount", "CHECK|amount|no|bank|date",
     * "CARD|amount|brand|last4|terminal|approval" or "TRANSFER|amount|bank|reference|date|credited account code". Returns the receipt's ID.
     */
    public UUID collectMixed(long cashier, String opNo, String tendered, String... payments) {
        var list = new ArrayList<CollectionService.PaymentInput>();
        for (var p : payments) {
            var f = p.split("\\|", -1);
            var amount = new BigDecimal(f[1]);
            list.add(switch (f[0]) {
                case "CASH" -> new CollectionService.PaymentInput("CASH", amount, null, null, null);
                case "CHECK" -> new CollectionService.PaymentInput("CHECK", amount, f[2], f[3], LocalDate.parse(f[4]));
                case "CARD" -> CollectionService.PaymentInput.card(amount, f[2], f[3], f[4], f[5]);
                case "TRANSFER" -> CollectionService.PaymentInput.transfer(amount, f[2], f[3], LocalDate.parse(f[4]), bankId(f[5]));
                default -> throw new IllegalArgumentException(p);
            });
        }
        return Actors.as(cashier, () -> collections.issueReceipt(opNo, list, tendered == null ? null : new BigDecimal(tendered))).id();
    }

    /** Records the acquiring bank's settlement of the card payments of the receipts; returns the settlement's ID. */
    public UUID settleCards(long user, String bankAccountCode, LocalDate date, String acquirerRef, String fee, List<UUID> receipts) {
        return Actors.as(user, () -> cards.settle(new CardSettlements.SettleInput(bankId(bankAccountCode), date, acquirerRef, new BigDecimal(fee), receipts))).id();
    }

    /** The receipt's number. */
    public String receiptNo(UUID receipt) {
        return jdbc.sql("SELECT receipt_no FROM cash.receipt WHERE public_id = :id").param("id", receipt).query(String.class).single();
    }

    private UUID bankId(String code) {
        return jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    public void assign(long cashier, List<UUID> receipts, UUID bankAccount, String reason) {
        Actors.as(cashier, () -> desk.assign(receipts, bankAccount, reason));
    }

    /** Deposits the receipts with their cash in the fewest bills and coins; returns the deposit's ID. */
    public UUID deposit(long cashier, UUID bankAccount, LocalDate date, List<UUID> receipts, BigDecimal cash) {
        return Actors.as(cashier, () -> collections.deposit(bankAccount, date, receipts, pieces(cash))).id();
    }

    public void validate(long cashier, UUID deposit, String reference, LocalDate on) {
        Actors.as(cashier, () -> desk.validate(deposit, reference, on));
    }

    static List<CollectionDesk.Pieces> pieces(BigDecimal amount) {
        var out = new ArrayList<CollectionDesk.Pieces>();
        var left = amount.setScale(2, RoundingMode.HALF_UP);
        for (var d : CollectionDesk.DENOMINATIONS) {
            var n = left.divideToIntegralValue(d).intValue();
            if (n > 0) {
                out.add(new CollectionDesk.Pieces(d, n));
                left = left.subtract(d.multiply(BigDecimal.valueOf(n)));
            }
        }
        return out;
    }
}
