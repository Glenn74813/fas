package ph.gov.pcso.fas.cashmanagement.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The deposit slip and the cashier's cash count have sample templates that use only their declared fields. */
class CollectionDeskDocumentsTest {

    @Test
    void samplesMatchTheFields() throws Exception {
        TemplateFieldCheck.check(new CollectionDeskDocuments(null, null));
    }
}
