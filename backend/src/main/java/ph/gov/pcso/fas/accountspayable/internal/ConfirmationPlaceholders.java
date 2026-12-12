package ph.gov.pcso.fas.accountspayable.internal;

import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;

/**
 * The placeholder number format of supplier confirmation letters (TOR 14.3; CL-096), offered on Settings. The series
 * AP_CONFIRMATION is created on first use with it as the format in force ({@code NumberingApi.ensureSeries}), so letters
 * are numbered out of the box until PCSO approves its own.
 */
@Component
class ConfirmationPlaceholders implements ConfigPlaceholders {

    static final String FORMAT = "CL-{YYYY}-{SEQ:5}";

    @Override
    public Map<String, Placeholder> placeholders() {
        return Map.of("numbering." + SupplierConfirmations.SERIES + ".format", new Placeholder(FORMAT,
                "PLACEHOLDER — for PCSO to confirm (CL-096): supplier confirmation letters numbered CL-<year>-<5-digit sequence>, "
                        + "restarting each year. PCSO may approve its own format here."));
    }

}
