package ph.gov.pcso.fas.checkmanagement.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Increment 131, TOR 15.10: the default way a released check returned uncashed is handled, the approved setting
 * {@value #KEY}: {@code VOID_AFTER_RELEASE} (the reversal that reopens the voucher, increment 110) or
 * {@code LOST_STALE_REPLACE} (tagged lost or stale, then a replacement check). The checks screen offers the default first;
 * the other way stays available for the cases it suits. Until a value is approved the placeholder is
 * {@code VOID_AFTER_RELEASE}.
 */
@Component
class ReturnedUncashedHandling {

    static final String KEY = "checks.returned-uncashed-handling";
    static final String VOID_AFTER_RELEASE = "VOID_AFTER_RELEASE";
    static final String LOST_STALE_REPLACE = "LOST_STALE_REPLACE";
    static final String PLACEHOLDER = VOID_AFTER_RELEASE;

    private final ConfigLookup config;
    private final BusinessClock clock;

    ReturnedUncashedHandling(ConfigLookup config, BusinessClock clock) {
        this.config = config;
        this.clock = clock;
    }

    /**
     * @param way           the default way in force
     * @param placeholder   true while no value is approved (the built-in placeholder is in force)
     * @param effectiveFrom when the approved value took effect, null for the placeholder
     */
    record Handling(String way, String label, String otherWay, String otherLabel, boolean placeholder, LocalDate effectiveFrom, String settingKey) {
    }

    Handling inForce() {
        var v = config.effective(KEY, clock.today());
        var way = v.map(x -> x.value().trim().toUpperCase(Locale.ROOT)).orElse(PLACEHOLDER);
        var other = VOID_AFTER_RELEASE.equals(way) ? LOST_STALE_REPLACE : VOID_AFTER_RELEASE;
        return new Handling(way, label(way), other, label(other), v.isEmpty(), v.map(ConfigLookup.Value::effectiveFrom).orElse(null), KEY);
    }

    static String label(String way) {
        return VOID_AFTER_RELEASE.equals(way) ? "Void after release (reverse and reopen the voucher)" : "Tag lost or stale, then replace the check";
    }
}

/** The handling is one of the two ways. */
@Component
class ReturnedUncashedHandlingValidator implements ConfigValueValidator {

    @Override
    public boolean supports(String key) {
        return ReturnedUncashedHandling.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var v = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        return List.of(ReturnedUncashedHandling.VOID_AFTER_RELEASE, ReturnedUncashedHandling.LOST_STALE_REPLACE).contains(v) ? List.of()
                : List.of("Give VOID_AFTER_RELEASE (reverse and reopen the voucher) or LOST_STALE_REPLACE (lost or stale, then a replacement)");
    }
}
