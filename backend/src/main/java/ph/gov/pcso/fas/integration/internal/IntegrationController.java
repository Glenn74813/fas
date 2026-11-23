package ph.gov.pcso.fas.integration.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/integration")
class IntegrationController {

    record ReleaseRequest(String reason) {
    }

    private final OutboxService outbox;

    IntegrationController(OutboxService outbox) {
        this.outbox = outbox;
    }

    @GetMapping("/outbox")
    List<OutboxService.MessageView> list(@RequestParam(required = false) String status, @RequestParam(required = false) String channel) {
        return outbox.list(status, channel);
    }

    @GetMapping("/outbox/{id}")
    OutboxService.MessageDetail detail(@PathVariable UUID id) {
        return outbox.detail(id);
    }

    @PostMapping("/outbox/{id}/release")
    OutboxService.MessageView release(@PathVariable UUID id, @RequestBody ReleaseRequest body) {
        return outbox.release(id, body == null ? null : body.reason());
    }

    @GetMapping("/channels")
    List<Channels.ChannelView> channels() {
        return outbox.channels();
    }
}
