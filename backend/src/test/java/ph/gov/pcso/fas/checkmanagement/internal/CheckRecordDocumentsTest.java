package ph.gov.pcso.fas.checkmanagement.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The Checks and ADA Disbursements Record and the printed check have sample templates that use only their declared fields. */
class CheckRecordDocumentsTest {

    @Test
    void samplesMatchTheFields() throws Exception {
        TemplateFieldCheck.check(new CheckRecordDocuments(null, null, null, null, null, null, null));
    }
}
