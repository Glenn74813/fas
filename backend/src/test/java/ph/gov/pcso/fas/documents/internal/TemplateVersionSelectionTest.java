package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.DocumentDataSource;

/** Which template version prints a document (TOR 1.22): the one in force on the document's date. */
@Tag("TOR-1.22")
class TemplateVersionSelectionTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);

    private static DocumentTemplateService.Row v(int no, LocalDate from) {
        return new DocumentTemplateService.Row(UUID.randomUUID(), "X", no, "v" + no, "", "", "APPROVED", 1L, Instant.EPOCH, 2L, Instant.EPOCH, null, null, from,
                null, null, null, null);
    }

    @Test
    void theVersionInForceOnTheDocumentsDateIsChosen() {
        var v1 = v(1, LocalDate.of(2026, 1, 1));
        var v2 = v(2, LocalDate.of(2026, 6, 1));
        var v3 = v(3, LocalDate.of(2026, 6, 1));
        var v4 = v(4, LocalDate.of(2027, 1, 1)); // scheduled
        var all = List.of(v1, v2, v3, v4);
        assertThat(DocumentTemplateService.inForce(all, LocalDate.of(2026, 3, 1), TODAY)).contains(v1);
        // same date: the higher version
        assertThat(DocumentTemplateService.inForce(all, LocalDate.of(2026, 6, 1), TODAY)).contains(v3);
        assertThat(DocumentTemplateService.inForce(all, TODAY, TODAY)).contains(v3);
        assertThat(DocumentTemplateService.inForce(all, LocalDate.of(2027, 2, 1), TODAY)).contains(v4);
        // a document older than the first version: the first version already in force
        assertThat(DocumentTemplateService.inForce(all, LocalDate.of(2020, 1, 1), TODAY)).contains(v1);
        // nothing in force yet: only a scheduled version
        assertThat(DocumentTemplateService.inForce(List.of(v4), TODAY, TODAY)).isEmpty();
        assertThat(DocumentTemplateService.inForce(List.of(v4), LocalDate.of(2027, 1, 5), TODAY)).contains(v4);
    }

    @Test
    void theDocumentsDateComesFromItsSourceItsDateFieldOrItsReference() {
        var explicit = new HashMap<String, Object>(Map.of(DocumentDataSource.DOCUMENT_DATE, LocalDate.of(2026, 2, 3), "date", "04/05/2026"));
        assertThat(DocumentTemplateService.documentDate(explicit, "x", TODAY)).isEqualTo(LocalDate.of(2026, 2, 3));
        assertThat(explicit).doesNotContainKey(DocumentDataSource.DOCUMENT_DATE);
        assertThat(DocumentTemplateService.documentDate(new HashMap<>(Map.of("date", "04/05/2026")), "x", TODAY)).isEqualTo(LocalDate.of(2026, 4, 5));
        assertThat(DocumentTemplateService.documentDate(new HashMap<>(Map.of("date", "not a date", "asOf", "07/08/2026")), "x", TODAY))
                .isEqualTo(LocalDate.of(2026, 7, 8));
        assertThat(DocumentTemplateService.documentDate(new HashMap<>(), "2026-09-30", TODAY)).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(DocumentTemplateService.documentDate(new HashMap<>(), "2026-01-01:2026-03-31", TODAY)).isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(DocumentTemplateService.documentDate(new HashMap<>(), UUID.randomUUID().toString(), TODAY)).isEqualTo(TODAY);
    }
}
