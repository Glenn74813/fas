package ph.gov.pcso.fas.billing.internal;

import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Saved bill templates (TOR 16.1): kept by billing staff, retired not deleted; one-time bills are drafted from them. */
@RestController
@RequestMapping("/api/v1/billing/content-templates")
class BillContentTemplatesController {

    private final BillContentTemplates templates;

    BillContentTemplatesController(BillContentTemplates templates) {
        this.templates = templates;
    }

    @GetMapping
    public List<BillContentTemplates.ContentTemplateView> list(@RequestParam(defaultValue = "false") boolean includeRetired) {
        return templates.list(includeRetired);
    }

    @GetMapping("/{id}")
    public BillContentTemplates.ContentTemplateView get(@PathVariable UUID id) {
        return templates.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BillContentTemplates.ContentTemplateView create(@RequestBody BillContentTemplates.ContentTemplateInput body) {
        return templates.create(body);
    }

    @PutMapping("/{id}")
    public BillContentTemplates.ContentTemplateView update(@PathVariable UUID id, @RequestBody BillContentTemplates.ContentTemplateInput body) {
        return templates.update(id, body);
    }

    record ContentTemplateRetire(@Size(max = 1000) String reason) {
    }

    @PostMapping("/{id}/retire")
    public BillContentTemplates.ContentTemplateView retire(@PathVariable UUID id, @RequestBody ContentTemplateRetire body) {
        return templates.retire(id, body.reason());
    }

    @PostMapping("/{id}/bill")
    @ResponseStatus(HttpStatus.CREATED)
    public BillService.BillView bill(@PathVariable UUID id, @RequestBody(required = false) BillContentTemplates.ContentTemplateBill body) {
        return templates.draftBill(id, body);
    }
}
