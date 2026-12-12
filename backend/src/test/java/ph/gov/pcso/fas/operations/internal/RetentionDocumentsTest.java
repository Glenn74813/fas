package ph.gov.pcso.fas.operations.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The records retention reports have sample templates that use only their declared fields. */
class RetentionDocumentsTest {

    @Test
    void hasMatchingSampleTemplates() throws Exception {
        TemplateFieldCheck.check(new RetentionDocuments(null, null, null, null));
    }
}
