package ph.gov.pcso.fas.imports.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Uploads on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class ImportRetention {

    @Bean
    RetainedRecords importJobRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "IMPORTS", "Uploaded files (imports)", "imp.import_job").module("Imports")
                .number("t.file_name").date("CAST(DATEADD(HOUR, 8, t.uploaded_at) AS DATE)").amount("t.computed_total").party("t.type_code")
                .settled("t.status IN ('COMMITTED', 'REJECTED', 'CANCELLED', 'FILE_REJECTED')", "committed, rejected or cancelled");
    }
}
