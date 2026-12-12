package ph.gov.pcso.fas.systemconfiguration.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Checks proposed {@code numbering.<code>.format} values against their series' dimensions and reset policy. */
@Component
class NumberFormatValidator implements ConfigValueValidator {

    private final NumberSeriesRepository series;

    NumberFormatValidator(NumberSeriesRepository series) {
        this.series = series;
    }

    @Override
    public boolean supports(String key) {
        return key.startsWith("numbering.") && key.endsWith(".format");
    }

    @Override
    public List<String> validate(String key, String value) {
        var code = key.substring("numbering.".length(), key.length() - ".format".length());
        return series.findByCode(code)
                .map(s -> NumberFormat.validate(value, s.dimensions(), s.getResetPolicy() != NumberSeries.ResetPolicy.NEVER,
                        s.getResetPolicy() == NumberSeries.ResetPolicy.MONTHLY))
                .orElse(List.of("No numbering series " + code));
    }
}
