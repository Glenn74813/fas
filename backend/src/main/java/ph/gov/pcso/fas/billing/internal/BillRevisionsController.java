package ph.gov.pcso.fas.billing.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A bill's collection instructions (TOR 16.5) and the revisions of an issued bill's wording before it is reprinted (TOR 16.4). */
@RestController
@RequestMapping("/api/v1/billing/bills/{id}")
class BillRevisionsController {

    private final BillService bills;

    BillRevisionsController(BillService bills) {
        this.bills = bills;
    }

    record Instructions(@Size(max = BillService.INSTRUCTIONS_MAX) String collectionInstructions) {
    }

    @PutMapping("/collection-instructions")
    public BillService.BillView instructions(@PathVariable UUID id, @Valid @RequestBody Instructions body) {
        return bills.setCollectionInstructions(id, body.collectionInstructions());
    }

    record Revision(@Size(max = 1000) String particulars, @Size(max = BillService.NARRATIVE_MAX) String narrative,
            @Size(max = BillService.INSTRUCTIONS_MAX) String collectionInstructions, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/revise")
    public BillService.BillView revise(@PathVariable UUID id, @Valid @RequestBody Revision body) {
        return bills.revise(id, body.particulars(), body.narrative(), body.collectionInstructions(), body.reason());
    }

    @GetMapping("/revisions")
    public List<BillService.RevisionView> revisions(@PathVariable UUID id) {
        return bills.revisions(id);
    }
}
