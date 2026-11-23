package ph.gov.pcso.fas.systemconfiguration;

import java.util.List;

/**
 * Extension point for module-specific checks on proposed configuration values (e.g. numbering formats must
 * contain a sequence token). Beans implementing this are consulted when a value is proposed and again at approval.
 */
public interface ConfigValueValidator {

    boolean supports(String key);

    /** Returns problems with {@code value}; empty if acceptable. */
    List<String> validate(String key, String value);
}
