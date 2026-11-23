package ph.gov.pcso.fas.accountspayable.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The schedule of taxes withheld has a sample template that uses only its declared fields. */
class TaxesWithheldDocumentsTest {

    @Test
    void hasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new TaxesWithheldDocuments(null, null, null, null));
    }
}
