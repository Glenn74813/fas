package ph.gov.pcso.fas.checkmanagement.internal;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** Increment 110: the sample templates of the stale list and the report of checks disbursed use only their declared fields. */
@Tag("TOR-15.7")
@Tag("TOR-15.12")
class CheckLifeCycleDocumentsTest {

    @Test
    void sampleTemplatesUseOnlyDeclaredFields() throws Exception {
        TemplateFieldCheck.check(new CheckLifeCycleDocuments(null, null, null, null));
    }
}
