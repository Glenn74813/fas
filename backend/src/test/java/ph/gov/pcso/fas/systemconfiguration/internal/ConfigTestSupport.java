package ph.gov.pcso.fas.systemconfiguration.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Approved configuration for other modules' integration tests, through the real maker-checker flow. */
public final class ConfigTestSupport {

    private final ApplicationContext ctx;
    private final ConfigService config;
    private final NumberingService numbering;

    public ConfigTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.config = ctx.getBean(ConfigService.class);
        this.numbering = ctx.getBean(NumberingService.class);
    }

    /** Proposes {@code value} for a global key as {@code maker} and approves it as {@code approver}. */
    public void approved(long maker, long approver, String key, String value, LocalDate from) {
        approved(maker, approver, key, "", value, from);
    }

    /** As {@link #approved(long, long, String, String, LocalDate)} for a scoped key (fund code or org unit ID). */
    public void approved(long maker, long approver, String key, String scopeRef, String value, LocalDate from) {
        var v = Actors.as(maker, () -> config.propose(key, scopeRef, value, from, "test fixture"));
        new WorkflowFixtures(ctx).approve(ConfigService.WORKFLOW, v.id(), approver);
    }

    /** Approves {@code rulesJson} ({@code {"rules":[...]}}) as the validation rules of {@code target} from {@code from} (TOR 1.12). */
    public void validationRules(long maker, long approver, String target, String rulesJson, LocalDate from) {
        var key = ValidationRuleValidator.key(target);
        Actors.as(maker, () -> {
            if (!config.hasKey(key)) {
                config.defineInternal(key, "Validation rules for " + target, ConfigKey.ValueType.JSON, ConfigKey.ScopeType.GLOBAL);
            }
        });
        approved(maker, approver, key, rulesJson, from);
    }

    /** Increment 102: the gap report of a series per scope, as "scope key|last number|missing" (read as {@code user}). */
    public List<String> scopes(long user, String code) {
        return Actors.as(user, () -> numbering.scopes(code)).stream().map(s -> s.scopeKey() + "|" + s.lastNumber() + "|" + s.missing()).toList();
    }

    /** A series without scope dimensions, reset yearly, with an approved format. */
    public void series(long maker, long approver, String code, String name, String documentType, String format, LocalDate from) {
        series(maker, approver, code, name, documentType, List.of(), format, from);
    }

    /** A series kept separately per {@code dimensions} (e.g. FUND), reset yearly, with an approved format. */
    public void series(long maker, long approver, String code, String name, String documentType, List<String> dimensions,
            String format, LocalDate from) {
        Actors.as(maker, () -> numbering.create(code, name, documentType, dimensions, "YEARLY"));
        approved(maker, approver, NumberSeries.formatKey(code), format, from);
    }

    /** As above with the reset policy, NEVER (one running series, e.g. supplier codes) or YEARLY. */
    public void series(long maker, long approver, String code, String name, String documentType, List<String> dimensions,
            String format, LocalDate from, String resetPolicy) {
        Actors.as(maker, () -> numbering.create(code, name, documentType, dimensions, resetPolicy));
        approved(maker, approver, NumberSeries.formatKey(code), format, from);
    }
}
