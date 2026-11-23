package ph.gov.pcso.fas.coaaudit.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** COA audit findings for tests and the demo portal, recorded as the given user. */
public final class CoaTestSupport {

    private final CoaFindingsService findings;

    public CoaTestSupport(ApplicationContext ctx) {
        this.findings = ctx.getBean(CoaFindingsService.class);
    }

    public UUID recommendation(long actor, int year, String reference, String observation, String recommendation, UUID office, String responsible,
            LocalDate target) {
        return Actors.as(actor, () -> findings.saveRecommendation(null, new CoaFindingsService.RecommendationInput(year, reference, observation,
                recommendation, office, responsible, target))).id();
    }

    public String status(long actor, UUID id, String status, String action, String reason, LocalDate date) {
        return Actors.as(actor, () -> findings.updateStatus(id, new CoaFindingsService.StatusInput(status, action, reason, date))).status();
    }

    public UUID notice(long actor, String type, String no, LocalDate date, LocalDate received, String transaction, String amount, String reason,
            String persons) {
        return Actors.as(actor, () -> findings.recordNotice(new CoaFindingsService.NoticeInput(type, no, date, received, transaction, new BigDecimal(amount),
                reason, persons, null))).id();
    }

    public String act(long actor, UUID id, String action, String amount, LocalDate date, String reference) {
        return Actors.as(actor, () -> findings.act(id, new CoaFindingsService.NoticeActionInput(action, amount == null ? null : new BigDecimal(amount), date,
                reference))).status();
    }
}
