package ph.gov.pcso.fas.systemconfiguration.internal;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.PrintSettings;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/** The approved settings that printed documents show, from the configuration in force. */
@Component
class ConfigPrintSettings implements PrintSettings {

    private final ConfigLookup config;

    ConfigPrintSettings(ConfigLookup config) {
        this.config = config;
    }

    @Override
    public Optional<String> value(String key, LocalDate on) {
        return config.effective(key, on).map(ConfigLookup.Value::value);
    }
}
