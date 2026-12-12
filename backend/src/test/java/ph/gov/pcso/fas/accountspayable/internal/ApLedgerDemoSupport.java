package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Lets the local portal's demo prove posting days and send supplier confirmation letters through the real services (TOR 14.1-14.3). */
public final class ApLedgerDemoSupport {

    private final DailyPostingProof proof;
    private final SupplierConfirmations confirmations;

    public ApLedgerDemoSupport(ApplicationContext ctx) {
        this.proof = ctx.getBean(DailyPostingProof.class);
        this.confirmations = ctx.getBean(SupplierConfirmations.class);
    }

    /** Runs the proof of a day as one accountant and, when a reviewer is given, reviews it as another. */
    public void proveDay(long runner, Long reviewer, LocalDate date, String note) {
        var day = Actors.as(runner, () -> proof.runNow(date));
        if (reviewer != null) {
            Actors.as(reviewer, () -> proof.review(date, note, day.rowVersion()));
        }
    }

    /** The suppliers with a balance per books of at least the amount as of the date, largest first. */
    public List<UUID> suppliersWithBalance(long actor, LocalDate asOf, String minBalance) {
        return Actors.as(actor, () -> confirmations.balances(asOf, new BigDecimal(minBalance)).stream()
                .sorted((a, b) -> b.balanceBooks().compareTo(a.balanceBooks())).map(SupplierConfirmations.Balance::supplierId).toList());
    }

    /** Prepares a batch of letters for the suppliers and e-mails them; returns the letter ids in the suppliers' order. */
    public List<UUID> sendLetters(long clerk, LocalDate asOf, List<UUID> suppliers) {
        return Actors.as(clerk, () -> confirmations.prepare(new SupplierConfirmations.BatchInput(asOf, asOf, suppliers, null, true))).letters().stream()
                .map(SupplierConfirmations.Letter::id).toList();
    }

    /** The supplier agrees, through the letter's private link. */
    public void agreeOnline(long clerk, UUID letter, String name) {
        var link = Actors.as(clerk, () -> confirmations.get(letter)).onlineLink();
        confirmations.replyOnline(link.substring(link.lastIndexOf('/') + 1), new SupplierConfirmations.ReplyInput("AGREED", null, null, null, name, "ONLINE",
                null));
    }

    /** A reply received by mail giving another balance, recorded by the clerk. */
    public void disputedByMail(long clerk, UUID letter, BigDecimal theirBalance, String explanation, String reference, String name, LocalDate on) {
        Actors.as(clerk, () -> confirmations.recordReply(letter, new SupplierConfirmations.ReplyInput("DISPUTED", theirBalance, explanation, reference, name,
                "MAIL", on)));
    }

    public BigDecimal balanceOf(long clerk, UUID letter) {
        return Actors.as(clerk, () -> confirmations.get(letter)).balanceBooks();
    }
}
