package ph.gov.pcso.fas.financialreporting.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The financial statements and their notes have sample templates that use only their declared fields. */
class StatementDocumentsTest {

    @Test
    void statementsAndNotesHaveMatchingSampleTemplates() throws Exception {
        TemplateFieldCheck.check(new StatementDocuments(null, null, null, null));
    }
}
