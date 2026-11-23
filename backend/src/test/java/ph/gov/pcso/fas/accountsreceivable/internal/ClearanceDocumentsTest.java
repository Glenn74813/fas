package ph.gov.pcso.fas.accountsreceivable.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The officer clearance has a sample template that uses only its declared fields. */
class ClearanceDocumentsTest {

    @Test
    void hasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new ClearanceDocuments(null, null, null, null));
    }
}
