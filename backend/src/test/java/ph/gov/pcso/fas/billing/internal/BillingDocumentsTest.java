package ph.gov.pcso.fas.billing.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The invoice, the credit or debit note and the Sales Journal have sample templates that use only their declared fields. */
class BillingDocumentsTest {

    @Test
    void everyBillingDocumentHasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new BillingDocuments(null, null, null, null, null, null, null, null, null));
    }
}
