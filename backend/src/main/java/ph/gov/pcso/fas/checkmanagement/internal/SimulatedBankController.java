package ph.gov.pcso.fas.checkmanagement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The simulated bank's demo controls (only where simulators are allowed: local portal and tests). */
@RestController
@RequestMapping("/api/v1/checks/simulated-bank")
@ConditionalOnProperty(name = "fas.integrations.allow-simulators", havingValue = "true")
class SimulatedBankController {

    private final SimulatedBank bank;

    SimulatedBankController(SimulatedBank bank) {
        this.bank = bank;
    }

    @GetMapping
    public Map<String, String> about() {
        return Map.of("channel", SimulatedBank.CHANNEL, "name", "Simulated bank (demo)");
    }

    record Presentation(@NotNull UUID bankAccountId, @NotNull SimulatedBank.Presentation kind) {
    }

    /** Demo: a check that does not match what was reported is presented at the simulated bank, and comes back flagged. */
    @PostMapping("/presentations")
    @ResponseStatus(HttpStatus.CREATED)
    public List<PositivePay.ExceptionView> present(@Valid @RequestBody Presentation b) {
        return bank.present(b.bankAccountId(), b.kind());
    }

    /** The account's statement in the profile's statement layout, to load through the statement conversion. */
    @GetMapping(value = "/statement", produces = "text/csv")
    public ResponseEntity<byte[]> statement(@RequestParam UUID bankAccountId) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"simulated-bank-statement.csv\"")
                .body(bank.statement(bankAccountId).getBytes(StandardCharsets.UTF_8));
    }
}
