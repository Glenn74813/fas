package ph.gov.pcso.fas.accounting.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The General Journal and General Ledger books have sample templates that use only their declared fields. */
class BookDocumentsTest {

    @Test
    void theJournalAndLedgerBooksHaveMatchingSampleTemplates() throws Exception {
        TemplateFieldCheck.check(new BookDocuments(null, null, null, null));
    }
}
