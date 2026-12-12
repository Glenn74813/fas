package ph.gov.pcso.fas.revenueallocation.internal;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * Revenue prints no forms of its own; it names the documents whose history the revenue screens show (TOR 1.8): a
 * reallocation's approval and a sales upload's audit trail, for readers of the revenue reports.
 */
@Component
class RevenueTimeline implements DocumentDataSource {

    @Override
    public List<DocumentType> documentTypes() {
        return List.of();
    }

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        throw new Errors.NotFound("Document type " + documentType);
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        return Map.of();
    }

    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of(ReallocationService.WORKFLOW, GameService.READ, "REV_SALES", GameService.READ);
    }
}
