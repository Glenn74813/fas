package ph.gov.pcso.fas.integration.internal;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;

/** The PCSO system feeds (increment 100): CSIS, HRIS and lottery sales; their runs, records, rejected queue and formats. */
@RestController
@RequestMapping("/api/v1/integration/feeds")
class PcsoFeedController {

    record RetryRequest(List<UUID> recordIds) {
    }

    record ResolveRequest(String reason) {
    }

    private final PcsoFeedService feeds;

    PcsoFeedController(PcsoFeedService feeds) {
        this.feeds = feeds;
    }

    /** Each feed with its source, schedule, account, last run and open rejected records. */
    @GetMapping
    List<PcsoFeedService.FeedView> list() {
        return feeds.feeds();
    }

    /** The published message format of each feed (demo formats until PCSO supplies the specifications). */
    @GetMapping("/formats")
    List<PcsoFeedFormats.FeedFormat> formats() {
        return feeds.formats();
    }

    @GetMapping("/{code}")
    PcsoFeedService.FeedView get(@PathVariable String code) {
        return feeds.feed(code);
    }

    /** Changes a feed's source, format, schedule or account; audited with the reason. */
    @PutMapping("/{code}")
    PcsoFeedService.FeedView update(@PathVariable String code, @RequestBody PcsoFeedService.Settings settings) {
        return feeds.update(code, settings);
    }

    /** Pulls the feed now for each business date from {@code from} to {@code to} (default yesterday). */
    @PostMapping("/{code}/pull")
    List<PcsoFeedService.RunView> pull(@PathVariable String code, @RequestBody(required = false) PcsoFeedService.PullRequest request) {
        return feeds.pull(code, request);
    }

    /** Retries the feed's rejected records (all, or those named), and records whose upload or voucher was refused. */
    @PostMapping("/{code}/retry")
    PcsoFeedService.RunView retry(@PathVariable String code, @RequestBody(required = false) RetryRequest request) {
        return feeds.retry(code, request == null ? null : request.recordIds());
    }

    @GetMapping("/runs")
    List<PcsoFeedService.RunView> runs(@RequestParam(required = false) String feed, @RequestParam(defaultValue = "100") int limit) {
        return feeds.runs(feed, limit);
    }

    @GetMapping("/runs/{id}")
    PcsoFeedService.RunView run(@PathVariable UUID id) {
        return feeds.run(id);
    }

    /** Records received; {@code status=REJECTED} is the rejected queue. */
    @GetMapping("/records")
    List<PcsoFeedService.RecordView> records(@RequestParam(required = false) String feed, @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID run, @RequestParam(defaultValue = "300") int limit) {
        return feeds.records(feed, status, run, limit);
    }

    /** Closes a rejected record without posting it, with the reason. */
    @PostMapping("/records/{id}/resolve")
    PcsoFeedService.RecordView resolve(@PathVariable UUID id, @RequestBody ResolveRequest request) {
        return feeds.resolve(id, request == null ? null : request.reason());
    }

    /**
     * An example message of the feed in its published format (JSON or CSV): the simulated system's message of the
     * business date, as the system's own endpoint is expected to answer.
     */
    @GetMapping("/{code}/example")
    ResponseEntity<byte[]> example(@PathVariable String code, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "JSON") String format) {
        var csv = "CSV".equalsIgnoreCase(format);
        var body = feeds.example(code, date, format).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(csv ? new MediaType("text", "csv", StandardCharsets.UTF_8) : MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(code.toLowerCase(java.util.Locale.ROOT) + "-example" + (csv ? ".csv" : ".json")).build().toString())
                .body(body);
    }
}

/** The scheduled pull of the PCSO system feeds: each feed that is on is pulled once a day from its pull time. */
@Component
class PcsoFeedJob {

    private static final Logger log = LoggerFactory.getLogger(PcsoFeedJob.class);

    private final PcsoFeedService feeds;
    private final ErrorRecorder errors;
    private final boolean enabled;

    PcsoFeedJob(PcsoFeedService feeds, ErrorRecorder errors, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.feeds = feeds;
        this.errors = errors;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${fas.integration.feeds.check-interval:PT10M}", initialDelayString = "PT2M")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("pcso-feeds"));
        try {
            feeds.pullDue();
        } catch (RuntimeException e) {
            log.error("Scheduled feed pull failed", e);
            errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "PCSO_FEED_SCHEDULE_FAILED", e.getMessage(), "pcso-feeds", "intg.pcso_feed",
                    "Retried on the next check", e));
        } finally {
            RequestContext.clear();
        }
    }
}
