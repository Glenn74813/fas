package ph.gov.pcso.fas.accountspayable.internal;

import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Late-delivery penalties of supplier invoices (TOR 13.13, 13.14). */
@RestController
@RequestMapping("/api/v1/ap/invoices/{id}/penalty")
class PenaltyController {

    private final DeliveryPenaltyService penalties;

    PenaltyController(DeliveryPenaltyService penalties) {
        this.penalties = penalties;
    }

    @GetMapping
    public DeliveryPenaltyService.Assessment assess(@PathVariable UUID id) {
        return penalties.assess(id);
    }

    record Proposal(BigDecimal finalAmount, @Size(max = 1000) String reason) {
    }

    @PostMapping
    public DeliveryPenaltyService.Assessment propose(@PathVariable UUID id, @RequestBody Proposal body) {
        return penalties.propose(id, body.finalAmount(), body.reason());
    }
}
