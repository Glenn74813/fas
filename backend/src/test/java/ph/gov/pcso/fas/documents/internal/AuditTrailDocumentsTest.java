package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The printed audit trail has a sample template; the CSV export finds each type's main list and its columns. */
class AuditTrailDocumentsTest {

    @Test
    void theAuditTrailHasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new AuditTrailDocuments(null, null, null));
    }

    @Test
    void theExportFindsTheListAndItsColumnsIncludingGroupedOnes() {
        var plain = DocumentTemplateService.Csv.listOf(List.of("periodLabel", "rows[date, reference, amount]", "count"));
        assertThat(plain.getKey()).isEqualTo("rows");
        assertThat(plain.getValue()).containsExactly("date", "reference", "amount");
        var grouped = DocumentTemplateService.Csv.listOf(List.of("groups[accountCode, accountTitle, opening, rows[date, debit, credit], totalDebit]"));
        assertThat(grouped.getKey()).isEqualTo("groups");
        assertThat(grouped.getValue()).containsExactly("accountCode", "accountTitle", "opening", "date", "debit", "credit");
    }
}
