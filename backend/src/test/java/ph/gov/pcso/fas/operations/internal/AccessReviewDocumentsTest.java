package ph.gov.pcso.fas.operations.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The user access review has a sample template that uses only its declared fields. */
class AccessReviewDocumentsTest {

    @Test
    void hasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new AccessReviewDocuments(null, null, null));
    }
}
