package ph.gov.pcso.fas.systemconfiguration;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Checks the account codes held in settings (TOR 1.9, 1.10). The configuration module knows which parts of a setting are
 * account codes ({@code cfg.config_key.account_fields}); the accounting module, which keeps the chart, says whether a
 * code may be used there.
 */
public interface AccountCodes {

    /**
     * Why {@code code} cannot be named in a setting, or empty when it can: it exists and is active on {@code date}, and
     * is a detail (postable) account unless {@code summaryAllowed}.
     */
    Optional<String> problem(String code, boolean summaryAllowed, LocalDate date);
}
