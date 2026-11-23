package ph.gov.pcso.fas.systemconfiguration;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Read access to approved, effective-dated configuration (G §7). Values are returned only from APPROVED versions
 * effective on the requested date, so a calculation always uses the rule in force on its business date.
 *
 * <p>{@code scopeRef} is {@code ""} for global keys, otherwise the org unit public ID or fund code the value
 * applies to.
 */
public interface ConfigLookup {

    record Value(String key, String scopeRef, String value, LocalDate effectiveFrom, java.util.UUID versionId) {
    }

    Optional<Value> effective(String key, String scopeRef, LocalDate date);

    default Optional<Value> effective(String key, LocalDate date) {
        return effective(key, "", date);
    }
}
