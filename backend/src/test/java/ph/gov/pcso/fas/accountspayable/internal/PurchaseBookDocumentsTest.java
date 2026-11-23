package ph.gov.pcso.fas.accountspayable.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The Purchase Journal has a sample template that uses only its declared fields. */
class PurchaseBookDocumentsTest {

    @Test
    void thePurchaseJournalHasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new PurchaseBookDocuments(null, null, null, null));
    }
}
