package ph.gov.pcso.fas.imports.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

@RestController
@RequestMapping("/api/v1/imports")
class ImportController {

    private final ImportService imports;

    ImportController(ImportService imports) {
        this.imports = imports;
    }

    @GetMapping("/types")
    public List<ImportService.TypeView> types() {
        return imports.types();
    }

    @GetMapping("/types/{code}/template.csv")
    public ResponseEntity<byte[]> templateCsv(@PathVariable String code) throws IOException {
        return file(imports.templateCsv(code).getBytes(StandardCharsets.UTF_8), code.toLowerCase() + "-template.csv",
                "text/csv");
    }

    @GetMapping("/types/{code}/template.xlsx")
    public ResponseEntity<byte[]> templateXlsx(@PathVariable String code) throws IOException {
        return file(imports.templateXlsx(code), code.toLowerCase() + "-template.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ImportService.JobView upload(@RequestParam String type, @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) Integer declaredRows,
            @RequestParam(required = false) BigDecimal declaredTotal,
            @RequestParam(required = false) BigDecimal declaredHash, @RequestParam(required = false) String reference,
            @RequestParam(required = false) String period, @RequestParam(required = false) String fundCode,
            @RequestParam(required = false) String officeCode, @RequestParam(required = false) String remarks) throws IOException {
        // TOR 9.3: the details stated with the file (reference, period yyyy-mm, fund, office, remarks)
        var details = UploadDetails.of(reference, period, fundCode, officeCode, remarks);
        try (var in = file.getInputStream()) {
            return imports.upload(type, file.getOriginalFilename(), in, declaredRows, declaredTotal, declaredHash, details);
        }
    }

    /** Committed uploads whose read-back did not agree with the file's figures (reconciliation exceptions). */
    @GetMapping("/reconciliation-exceptions")
    public List<ImportService.JobView> reconciliationExceptions() {
        return imports.reconciliationExceptions();
    }

    @GetMapping
    public List<ImportService.JobView> history(@RequestParam(defaultValue = "false") boolean all) {
        return imports.history(all);
    }

    @GetMapping("/{id}")
    public ImportService.JobView job(@PathVariable UUID id) {
        return imports.job(id);
    }

    @GetMapping("/{id}/rows")
    public List<ImportService.RowView> rows(@PathVariable UUID id, @RequestParam(required = false) String status) {
        return imports.rows(id, status);
    }

    @GetMapping("/{id}/errors.csv")
    public ResponseEntity<byte[]> errors(@PathVariable UUID id) throws IOException {
        return file(imports.errorReportCsv(id).getBytes(StandardCharsets.UTF_8), "import-errors-" + id + ".csv", "text/csv");
    }

    @PostMapping("/{id}/submit")
    public ImportService.JobView submit(@PathVariable UUID id) {
        return imports.submit(id);
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/{id}/reconciliation/resolve")
    public ImportService.JobView resolveReconciliation(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return imports.resolveReconciliation(id, body.reason());
    }

    @PostMapping("/{id}/cancel")
    public ImportService.JobView cancel(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return imports.cancel(id, body.reason());
    }

    private static ResponseEntity<byte[]> file(byte[] body, String name, String type) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .header("X-Content-Type-Options", "nosniff").body(body);
    }
}

/** Commits or closes uploads when their approval workflow ends. Synchronous: a failed commit rolls the approval back. */
@Component
class ImportWorkflowListener {

    private final ImportService imports;

    ImportWorkflowListener(ImportService imports) {
        this.imports = imports;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted event) {
        if (event.documentType().startsWith(ImportService.WORKFLOW_PREFIX)) {
            imports.complete(event);
        }
    }
}
