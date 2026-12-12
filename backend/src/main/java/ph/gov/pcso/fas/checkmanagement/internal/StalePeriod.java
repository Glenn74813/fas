package ph.gov.pcso.fas.checkmanagement.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * When an unencashed check becomes stale (TOR 15.7, 15.8): {@value #MONTHS_KEY} months after its date (banking practice:
 * a check presented more than six months after its date is stale), or, while no month count is approved, the older
 * {@value CheckService#STALE_KEY} days. Both are settings approved by a second person and effective-dated.
 */
@Component
class StalePeriod {

    static final String MONTHS_KEY = "checks.stale-after-months";

    /** The period in force on a date, as months or days. */
    record Rule(Integer months, Integer days) {

        /** The first day a check dated {@code checkDate} is stale. */
        LocalDate staleOn(LocalDate checkDate) {
            return months != null ? checkDate.plusMonths(months).plusDays(1) : checkDate.plusDays(days);
        }

        String label() {
            return months != null ? months + (months == 1 ? " month" : " months") : days + " days";
        }
    }

    private final ConfigLookup config;

    StalePeriod(ConfigLookup config) {
        this.config = config;
    }

    Optional<Rule> on(LocalDate date) {
        var months = config.effective(MONTHS_KEY, date).map(v -> Integer.parseInt(v.value().trim()));
        if (months.isPresent()) {
            return Optional.of(new Rule(months.get(), null));
        }
        return config.effective(CheckService.STALE_KEY, date).map(v -> new Rule(null, Integer.parseInt(v.value().trim())));
    }
}

/** The stale period in months is a whole number from 1 to 24. */
@Component
class StalePeriodValidator implements ConfigValueValidator {

    @Override
    public boolean supports(String key) {
        return StalePeriod.MONTHS_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            var n = Integer.parseInt(value == null ? "" : value.trim());
            return n >= 1 && n <= 24 ? List.of() : List.of("The stale period is from 1 to 24 months (banking practice: 6)");
        } catch (NumberFormatException e) {
            return List.of("The stale period is a whole number of months");
        }
    }
}
