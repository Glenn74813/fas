package ph.gov.pcso.fas.billing.internal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Online payment of bills (MP 14). The callback path takes no session: the gateway's signature is checked instead. */
@RestController
class OnlinePaymentController {

    static final String CALLBACKS = "/api/v1/payments/callbacks/";

    private final OnlinePayments online;

    OnlinePaymentController(OnlinePayments online) {
        this.online = online;
    }

    @GetMapping("/api/v1/billing/payment-gateways")
    public List<OnlinePayments.GatewayView> gateways() {
        return online.gateways();
    }

    @GetMapping("/api/v1/billing/bills/{id}/payment-links")
    public List<OnlinePayments.IntentView> links(@PathVariable UUID id) {
        return online.forBill(id);
    }

    record NewLink(@NotBlank String gateway) {
    }

    @PostMapping("/api/v1/billing/bills/{id}/payment-links")
    @ResponseStatus(HttpStatus.CREATED)
    public OnlinePayments.IntentView create(@PathVariable UUID id, @Valid @RequestBody NewLink body) {
        return online.create(id, body.gateway());
    }

    @GetMapping("/api/v1/billing/payment-links/exceptions")
    public List<OnlinePayments.IntentView> exceptions() {
        return online.exceptions();
    }

    record Reason(@NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/api/v1/billing/payment-links/{id}/refund")
    public OnlinePayments.IntentView refund(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return online.refund(id, body.reason());
    }

    /** The gateway's notification; answered 204 when genuine (whatever it said), 401 when its signature fails. */
    @PostMapping(CALLBACKS + "{gateway}")
    public ResponseEntity<Void> callback(@PathVariable String gateway, @RequestBody(required = false) String body, HttpServletRequest request) {
        var headers = new HashMap<String, String>();
        for (var name : Collections.list(request.getHeaderNames())) {
            headers.put(name.toLowerCase(Locale.ROOT), request.getHeader(name));
        }
        var ok = online.callback(gateway, headers, body == null ? "" : body);
        return ResponseEntity.status(ok ? HttpStatus.NO_CONTENT : HttpStatus.UNAUTHORIZED).build();
    }
}
