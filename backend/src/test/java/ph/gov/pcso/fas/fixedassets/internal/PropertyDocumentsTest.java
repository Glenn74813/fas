package ph.gov.pcso.fas.fixedassets.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** Each COA property form and register has a sample template that uses only its declared fields. */
class PropertyDocumentsTest {

    @Test
    void everyPropertyReportHasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new PropertyDocuments(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
    }
}
