package ph.gov.pcso.fas.accountsreceivable.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The employees' overdue cash advance statement (TOR 16.2(a)) has a sample template that uses only its declared fields. */
class EmployeeAdvanceStatementDocumentsTest {

    @Test
    void hasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new EmployeeAdvanceStatementDocuments(null, null, null));
    }
}
