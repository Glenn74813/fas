package ph.gov.pcso.fas.cashmanagement.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The cash documents (official receipt, collection register, PCV with its receipts, RPPCV) use only their declared fields. */
class CashDocumentsTest {

    @Test
    void samplesMatchTheFields() throws Exception {
        TemplateFieldCheck.check(new CashDocuments(null, null, null, null, null, null, null, null));
    }
}
