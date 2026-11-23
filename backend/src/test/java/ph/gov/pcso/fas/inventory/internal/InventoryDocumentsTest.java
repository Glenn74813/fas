package ph.gov.pcso.fas.inventory.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** Each COA supplies form and register has a sample template that uses only its declared fields. */
class InventoryDocumentsTest {

    @Test
    void everyInventoryReportHasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new InventoryDocuments(null, null, null, null, null, null, null, null));
    }
}
