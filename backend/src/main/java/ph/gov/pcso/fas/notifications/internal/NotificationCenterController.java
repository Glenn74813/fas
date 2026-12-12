package ph.gov.pcso.fas.notifications.internal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.context.RequestContext;

/**
 * The user's own notification settings, the delivery log and SMS usage for administrators, and the SMS gateway's
 * delivery reports (TOR 8.1, 8.2).
 */
@RestController
class NotificationCenterController {

    static final String DLR_PATH = "/api/v1/notifications/sms/delivery-reports";

    private final NotificationSettings settings;
    private final DeliveryAdmin delivery;
    private final String dlrToken;
    private final String dlrHeader;

    NotificationCenterController(NotificationSettings settings, DeliveryAdmin delivery,
            @Value("${fas.notifications.sms.dlr-token:}") String dlrToken,
            @Value("${fas.notifications.sms.dlr-header:X-FAS-DLR-Token}") String dlrHeader) {
        this.settings = settings;
        this.delivery = delivery;
        this.dlrToken = dlrToken == null ? "" : dlrToken.trim();
        this.dlrHeader = dlrHeader;
    }

    // --- my settings ---

    @GetMapping("/api/v1/notifications/settings")
    public NotificationSettings.MySettings mySettings() {
        return settings.mine();
    }

    @PutMapping("/api/v1/notifications/settings")
    public NotificationSettings.MySettings update(@RequestBody NotificationSettings.Update body) {
        return settings.update(body);
    }

    @PostMapping("/api/v1/notifications/settings/mobile/send-code")
    public NotificationSettings.MySettings sendCode() {
        return settings.sendCode();
    }

    record Code(@NotBlank @Size(max = 12) String code) {
    }

    @PostMapping("/api/v1/notifications/settings/mobile/confirm")
    public NotificationSettings.MySettings confirm(@Valid @RequestBody Code body) {
        return settings.confirmCode(body.code());
    }

    @PostMapping("/api/v1/notifications/settings/mobile/withdraw")
    public NotificationSettings.MySettings withdraw() {
        return settings.forgetMobile();
    }

    // --- delivery log and SMS usage (administrators) ---

    @GetMapping("/api/v1/notifications/delivery")
    public List<DeliveryAdmin.LogRow> log(@RequestParam(required = false) String channel, @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "false") boolean problems, @RequestParam(defaultValue = "200") int limit) {
        return delivery.log(channel, status, from, to, problems, limit);
    }

    @GetMapping("/api/v1/notifications/delivery/summary")
    public DeliveryAdmin.Summary summary() {
        return delivery.summary();
    }

    record Reason(@NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/api/v1/notifications/delivery/{id}/cancel")
    public DeliveryAdmin.LogRow cancel(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return delivery.cancel(id, body.reason());
    }

    @PostMapping("/api/v1/notifications/delivery/{id}/resend")
    public DeliveryAdmin.LogRow resend(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return delivery.resend(id, body.reason());
    }

    @GetMapping("/api/v1/notifications/sms-usage")
    public DeliveryAdmin.Usage usage(@RequestParam int year) {
        return delivery.usage(year);
    }

    // --- the gateway's delivery reports ---

    record DeliveryReport(String messageId, String status, String detail) {
    }

    /**
     * A delivery report (DLR) from the SMS gateway: no session; the shared token in the header {@code FAS_SMS_DLR_HEADER}
     * (default {@code X-FAS-DLR-Token}) must equal {@code FAS_SMS_DLR_TOKEN}. Refused (404) while no token is configured;
     * 401 for a wrong token; 202 when recorded, 404 when no SMS has that message ID.
     */
    @PostMapping(DLR_PATH)
    public ResponseEntity<Map<String, Object>> deliveryReport(@RequestBody DeliveryReport body, HttpServletRequest request) {
        if (dlrToken.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        var given = request.getHeader(dlrHeader);
        if (given == null || !MessageDigest.isEqual(given.trim().getBytes(StandardCharsets.UTF_8), dlrToken.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        var previous = RequestContext.current();
        RequestContext.set(RequestContext.system("sms-delivery-report"));
        try {
            boolean found = delivery.deliveryReport(body.messageId(), body.status(), body.detail());
            return ResponseEntity.status(found ? HttpStatus.ACCEPTED : HttpStatus.NOT_FOUND).body(Map.of("recorded", found));
        } finally {
            RequestContext.set(previous);
        }
    }
}
