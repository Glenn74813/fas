package ph.gov.pcso.fas.documents.internal;

import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Document templates and printing through them (TOR 1.22). */
@RestController
@RequestMapping("/api/v1/documents")
class DocumentTemplateController {

    private final DocumentTemplateService templates;
    private final DocumentTimelineService timelines;

    DocumentTemplateController(DocumentTemplateService templates, DocumentTimelineService timelines) {
        this.templates = templates;
        this.timelines = timelines;
    }

    /** A document's history in the shared lifecycle: its approvals and audited events (MP 5.2). */
    @GetMapping("/timeline")
    public DocumentTimelineService.Timeline timeline(@RequestParam List<String> types,
            @RequestParam List<String> refs) {
        return timelines.timeline(types, refs);
    }

    @GetMapping("/types")
    public List<DocumentTemplateService.TypeView> types() {
        return templates.types();
    }

    @GetMapping("/types/{type}/versions")
    public List<DocumentTemplateService.VersionView> versions(@PathVariable String type) {
        return templates.versions(type);
    }

    @PostMapping("/templates")
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentTemplateService.VersionView propose(@RequestBody DocumentTemplateService.ProposeInput body) {
        return templates.propose(body);
    }

    record PreviewInput(String documentType, String body) {
    }

    record Html(String html) {
    }

    /** A draft template filled with synthetic sample data. */
    @PostMapping("/templates/preview")
    public Html preview(@RequestBody PreviewInput body) {
        return new Html(templates.preview(body.documentType(), body.body()));
    }

    record PrintInput(String documentType, String ref, Map<String, String> params) {
    }

    /** Prints a document through its approved template; each call is a logged copy. */
    @PostMapping("/print")
    public DocumentTemplateService.Printed print(@RequestBody PrintInput body) {
        return templates.print(body.documentType(), body.ref(), body.params());
    }

    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    /** The document in its report's Excel layout (PCSO's own workbook, filled with the data); each export is audited. */
    @PostMapping(value = "/export-excel", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<byte[]> exportExcel(@RequestBody PrintInput body) {
        var wb = templates.excel(body.documentType(), body.ref(), body.params());
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(wb.fileName()).build().toString())
                .contentType(XLSX).body(wb.content());
    }

    /** A template version's Excel layout, to check it before approving. */
    @GetMapping(value = "/templates/{id}/excel", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<byte[]> layout(@PathVariable java.util.UUID id) {
        var wb = templates.layout(id);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(wb.fileName()).build().toString())
                .contentType(XLSX).body(wb.content());
    }

    /** The document's lines as a CSV file with the BIR header (RMC 5-2021 Annex B item 5; RR 9-2009); each export is audited. */
    @PostMapping(value = "/export", produces = "text/csv")
    public ResponseEntity<byte[]> export(@RequestBody PrintInput body) {
        var csv = templates.export(body.documentType(), body.ref(), body.params());
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(csv.fileName()).build().toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(csv.content().getBytes(StandardCharsets.UTF_8));
    }
}
