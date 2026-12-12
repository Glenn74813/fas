package ph.gov.pcso.fas.systemconfiguration;

import java.util.Map;

/**
 * Extension point for placeholder values of settings PCSO has not decided yet, each taken from a Philippine standard
 * where one applies (and citing it). The Settings screen shows it beside the setting, marked as a placeholder, and a
 * maker may propose it (or a changed copy) for approval like any other value. A module whose placeholders are
 * {@link #inForceUntilApproved() in force} has them used by {@code ConfigLookup.effective} until a value is approved,
 * so the feature works out of the box; the value then returned has no version ID.
 */
public interface ConfigPlaceholders {

    /** A suggested value and what PCSO has to confirm about it. */
    record Placeholder(String value, String note) {
    }

    /** Setting key → its placeholder. */
    Map<String, Placeholder> placeholders();

    /** Whether these placeholders apply while no value is approved (otherwise they are only offered on Settings). */
    default boolean inForceUntilApproved() {
        return false;
    }
}
