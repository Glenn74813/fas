package ph.gov.pcso.fas.cashmanagement.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Card payments taken at the counter and the acquiring bank's settlements of them (CL-021 demo). */
@RestController
@RequestMapping("/api/v1/cash/card-payments")
class CardSettlementController {

    private final CardSettlements settlements;

    CardSettlementController(CardSettlements settlements) {
        this.settlements = settlements;
    }

    /** Card payments on receipts of the period; {@code unsettled=true}: only those the bank has not yet settled. */
    @GetMapping
    public List<CardSettlements.CardPayment> payments(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(defaultValue = "false") boolean unsettled) {
        return settlements.payments(from, to, fund, unsettled);
    }

    @GetMapping("/settlements")
    public List<CardSettlements.SettlementView> list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return settlements.settlements(from, to);
    }

    @PostMapping("/settlements")
    @ResponseStatus(HttpStatus.CREATED)
    public CardSettlements.SettlementView settle(@RequestBody CardSettlements.SettleInput body) {
        return settlements.settle(body);
    }
}
