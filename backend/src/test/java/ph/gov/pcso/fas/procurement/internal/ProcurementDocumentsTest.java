package ph.gov.pcso.fas.procurement.internal;

import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The PO summary has a sample template that uses only its declared fields. */
class ProcurementDocumentsTest {

    @Test
    void thePoSummaryHasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new ProcurementDocuments(null, null, null));
    }
}
