package ph.gov.pcso.fas.suppliers.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The supplier master list has a sample template that uses only its declared fields. */
class SupplierDocumentsTest {

    @Test
    void theSupplierMasterListHasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new SupplierDocuments(null, null));
    }
}
