package ph.gov.pcso.fas.documents.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Attachments and printed reports on the retention schedule (TOR 1.13; NAP GRDS): an attachment is kept with the
 * record it supports; the print log records every report and statement printed.
 */
@Configuration(proxyBeanMethods = false)
class DocumentRetention {

    @Bean
    RetainedRecords attachmentRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "ATTACHMENTS", "Attachments (supporting documents)", "doc.attachment").module("Documents")
                .number("t.file_name").date("CAST(DATEADD(HOUR, 8, t.uploaded_at) AS DATE)").party("t.owner_type")
                .settled("1 = 1", "kept with the record it supports");
    }

    @Bean
    RetainedRecords printedReportRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "PRINTED_REPORTS", "Printed reports and statements (print log)", "doc.print_log").module("Documents")
                .longKey("t.id").number("CONCAT(t.document_type, ' ', t.document_ref, ' copy ', t.copy_no)").date("CAST(DATEADD(HOUR, 8, t.printed_at) AS DATE)")
                .party("t.document_type");
    }
}
