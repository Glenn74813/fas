package ph.gov.pcso.fas.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The statement of account has a sample template that uses only its declared fields, and a preview with one statement. */
class AccountStatementDocumentsTest {

    @Test
    void hasAMatchingSampleTemplate() throws Exception {
        var docs = new AccountStatementDocuments(null, null, null, null);
        TemplateFieldCheck.check(docs);
        @SuppressWarnings("unchecked")
        var groups = (List<Map<String, Object>>) docs.sample(AccountStatementDocuments.TYPE).get("groups");
        assertThat(groups).singleElement().satisfies(g -> assertThat(g).containsKeys("rows", "openBills", "accounts", "agingOver90"));
    }
}
