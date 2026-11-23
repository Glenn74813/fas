package ph.gov.pcso.fas.accountspayable.internal;

import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Requests for Payment (TOR 13.1, 13.2, 13.5). */
@RestController
@RequestMapping("/api/v1/ap/payment-requests")
class PaymentRequestController {

    private final PaymentRequestService requests;

    PaymentRequestController(PaymentRequestService requests) {
        this.requests = requests;
    }

    @GetMapping
    public List<PaymentRequestService.RequestView> list(@RequestParam(required = false) String status) {
        return requests.list(status);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentRequestService.RequestView create(@RequestBody PaymentRequestService.RequestInput body) {
        return requests.create(body);
    }

    @GetMapping("/from-po/{poId}")
    public PaymentRequestService.PoSuggestion fromPo(@PathVariable UUID poId) {
        return requests.fromPo(poId);
    }

    @GetMapping("/{id}")
    public PaymentRequestService.RequestView get(@PathVariable UUID id) {
        return requests.get(id);
    }

    @PutMapping("/{id}")
    public PaymentRequestService.RequestView update(@PathVariable UUID id, @RequestBody PaymentRequestService.RequestInput body) {
        return requests.update(id, body);
    }

    @PostMapping(value = "/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public PaymentRequestService.FileView attach(@PathVariable UUID id, @RequestPart("file") MultipartFile file) throws IOException {
        return requests.attach(id, file.getOriginalFilename(), file.getInputStream());
    }

    @PostMapping("/{id}/submit")
    public PaymentRequestService.RequestView submit(@PathVariable UUID id) {
        return requests.submit(id);
    }

    record Reason(@Size(max = 1000) String reason) {
    }

    @PostMapping("/{id}/cancel")
    public PaymentRequestService.RequestView cancel(@PathVariable UUID id, @RequestBody Reason body) {
        return requests.cancel(id, body.reason());
    }

    record PrepareVoucher(LocalDate dvDate) {
    }

    @PostMapping("/{id}/voucher")
    public PaymentRequestService.RequestView prepareVoucher(@PathVariable UUID id, @RequestBody(required = false) PrepareVoucher body) {
        return requests.prepareVoucher(id, body == null ? null : body.dvDate());
    }
}
