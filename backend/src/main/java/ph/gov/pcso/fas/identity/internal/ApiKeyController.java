package ph.gov.pcso.fas.identity.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** System clients and their API keys (TOR 27.3.3). Roles are granted to a client through the usual grant requests. */
@RestController
@RequestMapping("/api/v1/iam/clients")
class ApiKeyController {

    private final ApiKeyService service;

    ApiKeyController(ApiKeyService service) {
        this.service = service;
    }

    @GetMapping
    public List<ApiKeyService.ClientView> clients() {
        return service.clients();
    }

    record NewClient(@NotBlank @Size(max = 200) String name, UUID servicePrincipalId) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiKeyService.ClientView register(@Valid @RequestBody NewClient body) {
        return service.register(body.name(), body.servicePrincipalId());
    }

    record NewKey(@NotBlank @Size(max = 100) String name, LocalDate expiresOn) {
    }

    /** The answer holds the key itself, once; it is never cached. */
    @PostMapping("/{id}/keys")
    public ResponseEntity<ApiKeyService.IssuedKey> issue(@PathVariable UUID id, @Valid @RequestBody NewKey body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(service.issue(id, body.name(), body.expiresOn()));
    }

    record Reason(@NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/keys/{keyId}/revoke")
    public ApiKeyService.ApiKeyView revoke(@PathVariable UUID keyId, @Valid @RequestBody Reason body) {
        return service.revoke(keyId, body.reason());
    }
}
