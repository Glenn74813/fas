package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** A journal prepared and submitted for approval, left waiting (the demo portal's approval matrix, increment 72). */
public final class SubmittedJournalSupport {

    private final ApplicationContext ctx;

    public SubmittedJournalSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    public static String workflow() {
        return JournalService.WORKFLOW;
    }

    /** Prepares and submits a two-line journal; its ID. */
    public UUID submitted(long accountant, LocalDate date, UUID unit, String debit, String credit, String amount, String text) {
        var journals = ctx.getBean(JournalService.class);
        var a = new BigDecimal(amount);
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, text, null, List.of(
                new JournalService.LineInput(debit, "OPERATING", unit, null, a, null, null, null),
                new JournalService.LineInput(credit, "OPERATING", unit, null, null, a, null, null)))));
        Actors.as(accountant, () -> journals.submit(d.id()));
        return d.id();
    }
}
