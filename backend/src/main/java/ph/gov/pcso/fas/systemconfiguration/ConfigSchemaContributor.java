package ph.gov.pcso.fas.systemconfiguration;

import java.util.List;

/**
 * Extension point (Increment 161): a module lists the forms of its structured settings, so Settings draws an editor for
 * each instead of a raw-JSON box. Keep the implementation next to the module's {@link ConfigValueValidator} and free of
 * dependencies (the schema completeness test instantiates it directly). A key whose setting does not exist yet (e.g. one
 * a later migration adds) is simply not shown until it does.
 */
public interface ConfigSchemaContributor {

    List<ConfigSchema> schemas();
}
