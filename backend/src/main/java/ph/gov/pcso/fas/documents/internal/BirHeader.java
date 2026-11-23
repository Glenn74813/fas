package ph.gov.pcso.fas.documents.internal;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.documents.PrintSettings;

/**
 * What every printout and electronic copy of the books and reports shows (RMC 5-2021 Annex B item 4): the taxpayer's
 * registered name, address and TIN line (approved settings {@code bir.*}), the software name and version (from the
 * build), and who generated it and when (added by the print). Invoices also show the Acknowledgment Certificate, its
 * date and the series range (item 1.p). A setting not yet approved prints as a blank line to be filled by hand.
 */
@Component
class BirHeader {

    static final String SOFTWARE = "PCSO Financial Accounting System (FAS)";

    private final PrintSettings config;
    private final ObjectProvider<BuildProperties> build;

    BirHeader(PrintSettings config, ObjectProvider<BuildProperties> build) {
        this.config = config;
        this.build = build;
    }

    Map<String, Object> fields(LocalDate on) {
        var m = new LinkedHashMap<String, Object>();
        m.put("taxpayerName", value("bir.taxpayer-name", on));
        m.put("taxpayerAddress", value("bir.registered-address", on));
        m.put("taxpayerTin", value("bir.tin", on));
        m.put("softwareName", SOFTWARE);
        m.put("softwareVersion", version());
        m.put("acNumber", value("bir.acknowledgment-certificate", on));
        var acDate = value("bir.acknowledgment-date", on);
        m.put("acDate", acDate.isEmpty() ? "" : DocumentFormat.date(LocalDate.parse(acDate)));
        m.put("invoiceSeries", value("bir.invoice-series", on));
        return m;
    }

    String version() {
        var b = build.getIfAvailable();
        return b == null ? "development build" : b.getVersion();
    }

    private String value(String key, LocalDate on) {
        return config.value(key, on).orElse("");
    }
}
