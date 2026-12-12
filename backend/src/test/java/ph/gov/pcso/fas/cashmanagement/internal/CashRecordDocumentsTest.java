package ph.gov.pcso.fas.cashmanagement.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The COA cash records (CRRec, CDRec, RCDisb, PCFRec) have sample templates that use only their declared fields. */
class CashRecordDocumentsTest {

    @Test
    void samplesMatchTheFields() throws Exception {
        TemplateFieldCheck.check(new CashRecordDocuments(null, null, null));
    }
}
