package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Demo portal records for the GL controls of increment 79 (TOR 2.1.1, 2.1.14, 2.1.16): currency changes, typed rates,
 * revaluation runs and PAS 8 tags, through the services as the screens use them.
 */
public final class GlControlsDemoSupport {

    private final ApplicationContext ctx;
    private final WorkflowFixtures workflow;

    public GlControlsDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.workflow = new WorkflowFixtures(ctx);
    }

    /** Requests a new currency; approved by {@code approver} unless null (then it waits). */
    public void addCurrency(long requester, Long approver, String code, String name, int minorUnits, String reason) {
        var change = Actors.as(requester, () -> ctx.getBean(ExchangeRateService.class).addCurrency(new ExchangeRateService.CurrencyInput(code, name,
                minorUnits, reason)));
        if (approver != null) {
            workflow.approve(ExchangeRateService.CURRENCY_WORKFLOW, change.id(), approver);
        }
    }

    /** Requests the deactivation (or activation) of a currency; approved by {@code approver} unless null. */
    public void setActive(long requester, Long approver, String code, boolean active, String reason) {
        var change = Actors.as(requester, () -> ctx.getBean(ExchangeRateService.class).setActive(code, active, reason));
        if (approver != null) {
            workflow.approve(ExchangeRateService.CURRENCY_WORKFLOW, change.id(), approver);
        }
    }

    /** Enters a rate of a type (CLOSING, AVERAGE or TRANSACTION); approved by {@code approver} unless null. */
    public void rate(long maker, Long approver, String currency, LocalDate date, String rate, String source, String type) {
        var r = Actors.as(maker, () -> ctx.getBean(ExchangeRateService.class).propose(new ExchangeRateService.RateInput(currency, date,
                new BigDecimal(rate), source, type)));
        if (approver != null) {
            workflow.approve(ExchangeRateService.WORKFLOW, r.id(), approver);
        }
    }

    /** Prepares the revaluation as of a date (all funds) and has {@code approver} approve it, which posts it; the journal number, or null when
     * the balances are already stated at that date's closing rates. */
    public String revaluation(long preparer, long approver, LocalDate asOf, String description) {
        try {
            return new AccountingFixtures(ctx).revaluation(preparer, approver, asOf, null, description).journalNo();
        } catch (ph.gov.pcso.fas.shared.error.Errors.RuleViolation e) {
            if ("NOTHING_TO_REVALUE".equals(e.code())) {
                return null; // already revalued as of that date: nothing more to post
            }
            throw e;
        }
    }

    /** Tags a posted journal (TOR 2.1.1, PAS 8). */
    public void tag(long actor, UUID journal, String kind, Integer restatesYear, String reference) {
        Actors.as(actor, () -> ctx.getBean(JournalTags.class).tag(journal, new JournalTags.TagInput(kind, restatesYear, reference)));
    }
}
