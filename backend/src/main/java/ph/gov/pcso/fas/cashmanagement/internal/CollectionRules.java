package ph.gov.pcso.fas.cashmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * PCSO's rules for collections at the counter (setting {@value #KEY}; TOR 10.2.1, 10.2.3):
 * <ul>
 * <li>{@code acknowledgmentNatures}: natures of collection that are not sales of goods or services, for which the
 * cashier issues an Acknowledgment Receipt instead of an invoice (RA 11976, Ease of Paying Taxes Act; RR 7-2024).
 * One order of payment holds either sales or non-sales charges, never both, so each document is one or the other.</li>
 * <li>{@code staleCheckDays}: a check dated longer ago than this is stale and refused (default 180 days, the banks'
 * six months);</li>
 * <li>{@code acceptPostdatedChecks}: whether a check dated after the day of collection is accepted (default no:
 * a postdated check is not cash, GAM Vol. I ch. 5).</li>
 * </ul>
 * Until PCSO approves a value the defaults apply and every receipt prints as an invoice (CL-021).
 */
@Component
class CollectionRules {

    static final String KEY = "cash.collection-rules";
    static final int DEFAULT_STALE_DAYS = 180;

    record Rules(List<String> acknowledgmentNatures, Integer staleCheckDays, Boolean acceptPostdatedChecks) {

        static final Rules DEFAULT = new Rules(List.of(), DEFAULT_STALE_DAYS, false);

        List<String> natures() {
            return acknowledgmentNatures == null ? List.of() : acknowledgmentNatures.stream().map(n -> n.trim().toUpperCase(Locale.ROOT)).toList();
        }

        int staleDays() {
            return staleCheckDays == null ? DEFAULT_STALE_DAYS : staleCheckDays;
        }

        boolean postdatedAccepted() {
            return Boolean.TRUE.equals(acceptPostdatedChecks);
        }

        /** Whether a receipt for these natures is an Acknowledgment Receipt (all of them non-sales). */
        boolean acknowledgment(List<String> natures) {
            var ack = natures();
            return !natures.isEmpty() && !ack.isEmpty() && natures.stream().allMatch(n -> n != null && ack.contains(n.toUpperCase(Locale.ROOT)));
        }
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    CollectionRules(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    Rules on(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json)).orElse(Rules.DEFAULT);
    }

    /** Why a check dated {@code checkDate} cannot be taken on {@code collected}, or null if it can. */
    String checkDateProblem(java.time.LocalDate checkDate, LocalDate collected) {
        if (checkDate == null) {
            return null;
        }
        var r = on(collected);
        if (!r.postdatedAccepted() && checkDate.isAfter(collected)) {
            return "the check is postdated (dated " + checkDate + "); only checks dated today or earlier are accepted";
        }
        if (checkDate.isBefore(collected.minusDays(r.staleDays()))) {
            return "the check is stale (dated " + checkDate + ", more than " + r.staleDays() + " days ago)";
        }
        return null;
    }

    static Rules parse(String value, ObjectMapper json) {
        Rules r;
        try {
            r = json.readValue(value, Rules.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give {\"acknowledgmentNatures\": [\"BID_SECURITY\"], \"staleCheckDays\": 180, \"acceptPostdatedChecks\": false}");
        }
        if (r.staleCheckDays() != null && (r.staleCheckDays() < 1 || r.staleCheckDays() > 366)) {
            throw new IllegalArgumentException("A check goes stale after 1 to 366 days");
        }
        if (r.acknowledgmentNatures() != null && r.acknowledgmentNatures().stream().anyMatch(n -> n == null || n.isBlank())) {
            throw new IllegalArgumentException("Name each nature of collection that gets an acknowledgment receipt");
        }
        return r;
    }
}

/** Checks the setting when proposed and at approval (kept apart from {@link CollectionRules}, which reads settings). */
@Component
class CollectionRulesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    CollectionRulesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return CollectionRules.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            CollectionRules.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
