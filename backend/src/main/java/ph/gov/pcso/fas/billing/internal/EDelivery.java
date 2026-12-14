package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.notifications.OutboundMail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * A document made available to its buyer electronically (RMC 98-2026: an e-invoice is "transmitted to the buyer
 * electronically", by e-mail, online viewing or QR code). The row holds the document as issued, the secret of its
 * private link, and what became of the e-mail that carried the link.
 */
@Entity
@Table(name = "e_delivery", schema = "bill")
class EDelivery extends BaseEntity {

    enum Status { NOT_SENT, PENDING, SENT, FAILED }

    @Column(name = "doc_type", nullable = false, updatable = false, length = 10)
    private String docType;
    @Column(name = "doc_public_id", nullable = false, updatable = false)
    private UUID docPublicId;
    @Column(name = "doc_no", nullable = false, updatable = false, length = 60)
    private String docNo;
    @Column(name = "token", nullable = false, updatable = false, length = 64)
    private String token;
    @Column(name = "recipient_name", nullable = false, updatable = false, length = 300)
    private String recipientName;
    @Column(name = "email", length = 254)
    private String email;
    @Column(name = "content", nullable = false, updatable = false)
    private String content;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;
    @Column(name = "simulated", nullable = false)
    private boolean simulated;
    @Column(name = "attempts", nullable = false)
    private int attempts;
    @Column(name = "last_error", length = 1000)
    private String lastError;
    @Column(name = "sent_at")
    private Instant sentAt;
    @Column(name = "view_count", nullable = false)
    private int viewCount;
    @Column(name = "last_viewed_at")
    private Instant lastViewedAt;
    @Column(name = "cancelled", nullable = false)
    private boolean cancelled;
    @Column(name = "cancel_reason", length = 1000)
    private String cancelReason;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected EDelivery() {
    }

    EDelivery(String docType, UUID docPublicId, String docNo, String token, String recipientName, String email, String content, Instant now) {
        this.docType = docType;
        this.docPublicId = docPublicId;
        this.docNo = docNo;
        this.token = token;
        this.recipientName = recipientName;
        this.email = email;
        this.content = content;
        this.status = Status.NOT_SENT;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Queues the e-mail, to {@code address} when one is given. */
    void queue(String address, Instant now) {
        if (address != null) {
            email = address;
        }
        status = Status.PENDING;
        attempts = 0;
        lastError = null;
        updatedAt = now;
    }

    void sent(boolean simulated, Instant now) {
        attempts++;
        status = Status.SENT;
        this.simulated = simulated;
        lastError = null;
        sentAt = now;
        updatedAt = now;
    }

    void failed(String error, boolean giveUp, Instant now) {
        attempts++;
        status = giveUp ? Status.FAILED : Status.PENDING;
        lastError = error == null ? null : error.substring(0, Math.min(error.length(), 1000));
        updatedAt = now;
    }

    void viewed(Instant now) {
        viewCount++;
        lastViewedAt = now;
    }

    void cancelled(String reason) {
        cancelled = true;
        cancelReason = reason;
    }

    String getDocType() {
        return docType;
    }

    UUID getDocPublicId() {
        return docPublicId;
    }

    String getDocNo() {
        return docNo;
    }

    String getToken() {
        return token;
    }

    String getRecipientName() {
        return recipientName;
    }

    String getEmail() {
        return email;
    }

    String getContent() {
        return content;
    }

    Status getStatus() {
        return status;
    }

    boolean isSimulated() {
        return simulated;
    }

    int getAttempts() {
        return attempts;
    }

    String getLastError() {
        return lastError;
    }

    Instant getSentAt() {
        return sentAt;
    }

    int getViewCount() {
        return viewCount;
    }

    Instant getLastViewedAt() {
        return lastViewedAt;
    }

    boolean isCancelled() {
        return cancelled;
    }

    String getCancelReason() {
        return cancelReason;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}

interface EDeliveryRepository extends JpaRepository<EDelivery, Long> {

    Optional<EDelivery> findByDocTypeAndDocPublicId(String docType, UUID docPublicId);

    Optional<EDelivery> findByToken(String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from EDelivery d where d.id = :id")
    Optional<EDelivery> lockById(@Param("id") long id);

    @Query("select d.id from EDelivery d where d.status = ph.gov.pcso.fas.billing.internal.EDelivery.Status.PENDING and d.updatedAt <= :before order by d.updatedAt")
    List<Long> due(@Param("before") Instant before, org.springframework.data.domain.Pageable page);

    @Query("select d from EDelivery d order by d.createdAt desc")
    List<EDelivery> latest(org.springframework.data.domain.Pageable page);
}

/**
 * Makes documents available to their buyers: a private link for viewing each online, the same link as a QR code on the
 * printed document, and an e-mail carrying the link. The e-mail goes out after the document commits and is retried.
 */
@Service
class EDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(EDeliveryService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EDeliveryRepository deliveries;
    private final EDeliverySender sender;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final String baseUrl;
    private final boolean scheduling;
    private final BillScope scopes;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    EDeliveryService(EDeliveryRepository deliveries, EDeliverySender sender, AccessGuard access, BusinessClock clock, AuditTrail audit, ObjectMapper json,
            @Value("${fas.public-base-url:}") String baseUrl, @Value("${fas.scheduling.enabled:true}") boolean scheduling, BillScope scopes,
            org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.scopes = scopes;
        this.jdbc = jdbc;
        this.deliveries = deliveries;
        this.sender = sender;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.scheduling = scheduling;
    }

    record DeliveryView(UUID id, String docType, UUID docId, String docNo, String recipientName, String email, String status, boolean simulated,
            String lastError, Instant sentAt, int viewCount, Instant lastViewedAt, boolean cancelled, String url, Instant createdAt) {
    }

    /**
     * Registers a document in its own transaction's caller: it gets its link at once; the e-mail is sent after the commit
     * when {@code sendNow} and the buyer has an address.
     */
    @SuppressWarnings("unchecked")
    EDelivery register(String docType, UUID docId, String docNo, Map<String, Object> content, boolean sendNow) {
        var existing = deliveries.findByDocTypeAndDocPublicId(docType, docId);
        if (existing.isPresent()) {
            return existing.get();
        }
        var buyer = (Map<String, Object>) content.getOrDefault("buyer", Map.of());
        var email = buyer.get("email") == null || String.valueOf(buyer.get("email")).isBlank() ? null : String.valueOf(buyer.get("email")).trim();
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String text;
        try {
            text = json.writeValueAsString(content);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        var d = deliveries.save(new EDelivery(docType, docId, docNo, Base64.getUrlEncoder().withoutPadding().encodeToString(bytes),
                String.valueOf(buyer.getOrDefault("name", "")), email, text, clock.now()));
        if (sendNow && email != null) {
            d.queue(null, clock.now());
            deliveries.flush();
            afterCommit(d.getId());
        }
        return d;
    }

    /** Sends (or sends again) the document's link, to {@code address} or the address on record. */
    DeliveryView send(String docType, UUID docId, String address) {
        var d = deliveries.findByDocTypeAndDocPublicId(docType, docId).flatMap(x -> deliveries.lockById(x.getId()))
                .orElseThrow(() -> new Errors.NotFound("The document's online copy"));
        var to = address == null || address.isBlank() ? d.getEmail() : address.trim();
        if (to == null) {
            throw new Errors.RuleViolation("NO_ADDRESS", "There is no e-mail address on record for " + d.getRecipientName() + "; give one");
        }
        if (!to.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || to.length() > 254) {
            throw new Errors.RuleViolation("INVALID_EMAIL", "Not an e-mail address: " + to);
        }
        d.queue(to, clock.now());
        audit.record(AuditEntry.of(Bill.MODULE, "delivery", "E_DOCUMENT_SENT").object("EDelivery", d.getDocNo()).after(Map.of("to", to)).build());
        deliveries.flush();
        afterCommit(d.getId());
        return view(d);
    }

    @Transactional
    public DeliveryView sendAgain(String docType, UUID docId, String address) {
        if (access.scopeOf(Bill.CREATE).isEmpty()) {
            access.requireAny(Bill.PAYMENT);
        }
        // the document must be of the user's offices and funds under either permission (Inc 165)
        if (!scopes.visible(Bill.CREATE, docType, docId) && !scopes.visible(Bill.PAYMENT, docType, docId)) {
            throw access.outOfScope(Bill.CREATE, "The document's online copy");
        }
        return send(docType, docId, address);
    }

    /** The document was cancelled or voided: its online copy says so from now on. */
    void cancelled(String docType, UUID docId, String reason) {
        deliveries.findByDocTypeAndDocPublicId(docType, docId).ifPresent(d -> d.cancelled(reason));
    }

    private void afterCommit(long id) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    sender.attempt(id);
                } catch (RuntimeException e) {
                    log.warn("E-document {} not e-mailed yet: {}", id, e.getMessage());
                }
            }
        });
    }

    @Scheduled(fixedDelayString = "${fas.billing.delivery-interval:PT5M}")
    void scheduled() {
        if (!scheduling) {
            return;
        }
        RequestContext.set(RequestContext.system("e-delivery"));
        try {
            processDue();
        } finally {
            RequestContext.clear();
        }
    }

    /** Retries the e-mails that did not go out; returns how many were tried. */
    int processDue() {
        var due = deliveries.due(clock.now().minusSeconds(120), PageRequest.of(0, 100));
        for (var id : due) {
            try {
                sender.attempt(id);
            } catch (RuntimeException e) {
                log.warn("E-document {} not e-mailed: {}", id, e.getMessage());
            }
        }
        return due.size();
    }

    @Transactional(readOnly = true)
    public Optional<DeliveryView> find(String docType, UUID docId) {
        access.requireAny(Bill.READ);
        if (!scopes.visible(Bill.READ, docType, docId)) {
            return Optional.empty();
        }
        return deliveries.findByDocTypeAndDocPublicId(docType, docId).map(this::view);
    }

    @Transactional(readOnly = true)
    public List<DeliveryView> list() {
        var visible = access.requireAny(Bill.READ);
        if (visible.everything()) {
            return deliveries.latest(PageRequest.of(0, 500)).stream().map(this::view).toList();
        }
        var f = BillScope.documents(visible, "d.doc_type", "d.doc_public_id", "sc");
        var ids = jdbc.sql("SELECT TOP 500 d.id FROM bill.e_delivery d WHERE " + f.sql() + " ORDER BY d.created_at DESC").params(f.params())
                .query(Long.class).list();
        return deliveries.findAllById(ids).stream().sorted(java.util.Comparator.comparing(EDelivery::getCreatedAt).reversed()).map(this::view).toList();
    }

    Optional<EDelivery> entity(String docType, UUID docId) {
        return deliveries.findByDocTypeAndDocPublicId(docType, docId);
    }

    DeliveryView view(EDelivery d) {
        return new DeliveryView(d.getPublicId(), d.getDocType(), d.getDocPublicId(), d.getDocNo(), d.getRecipientName(), d.getEmail(), d.getStatus().name(),
                d.isSimulated(), d.getLastError(), d.getSentAt(), d.getViewCount(), d.getLastViewedAt(), d.isCancelled(), url(d), d.getCreatedAt());
    }

    /** The private link of a document; relative when the site's public address is not configured. */
    String url(EDelivery d) {
        return baseUrl + "/e-invoice/" + d.getToken();
    }

    /** The link as a QR code, a PNG data URI for a printed document; empty when the document has no online copy. */
    String qr(String docType, UUID docId) {
        return deliveries.findByDocTypeAndDocPublicId(docType, docId).map(d -> qrImage(url(d))).orElse("");
    }

    static String qrImage(String text) {
        try {
            var matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 2));
            int scale = 4, n = matrix.getWidth();
            var image = new BufferedImage(n * scale, n * scale, BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < n * scale; y++) {
                for (int x = 0; x < n * scale; x++) {
                    image.setRGB(x, y, matrix.get(x / scale, y / scale) ? 0x000000 : 0xFFFFFF);
                }
            }
            var out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException("QR code: " + e.getMessage(), e);
        }
    }
}

/** One attempt to e-mail one document's link, in its own transaction. */
@Component
class EDeliverySender {

    private static final int MAX_ATTEMPTS = 5;

    private final EDeliveryRepository deliveries;
    private final OutboundMail mail;
    private final BusinessClock clock;
    private final ObjectMapper json;
    private final String baseUrl;

    EDeliverySender(EDeliveryRepository deliveries, OutboundMail mail, BusinessClock clock, ObjectMapper json, @Value("${fas.public-base-url:}") String baseUrl) {
        this.deliveries = deliveries;
        this.mail = mail;
        this.clock = clock;
        this.json = json;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @SuppressWarnings("unchecked")
    public void attempt(long id) {
        var d = deliveries.lockById(id).orElseThrow();
        if (d.getStatus() != EDelivery.Status.PENDING) {
            return;
        }
        if (baseUrl.isBlank()) {
            d.failed("The site's public address is not set (fas.public-base-url), so the link cannot be e-mailed", true, clock.now());
            return;
        }
        Map<String, Object> content;
        try {
            content = json.readValue(d.getContent(), Map.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        var seller = String.valueOf(((Map<String, Object>) content.getOrDefault("seller", Map.of())).getOrDefault("name", "PCSO"));
        var title = EInvoiceView.title(content);
        var body = "Dear " + d.getRecipientName() + ",\n\n" + seller + " issued you " + title.toLowerCase(java.util.Locale.ROOT) + " no. " + d.getDocNo() + " dated "
                + DocumentFormat.date(LocalDate.parse(String.valueOf(content.get("documentDate")))) + " for PHP "
                + DocumentFormat.amount(new BigDecimal(String.valueOf(content.get("total")))) + ".\n\nView, print or download it here:\n" + baseUrl + "/e-invoice/"
                + d.getToken() + "\n\nKeep this link to yourself: whoever has it can open the document.";
        var r = mail.send(d.getEmail(), title.charAt(0) + title.substring(1).toLowerCase(java.util.Locale.ROOT) + " " + d.getDocNo(), body);
        if (r.sent()) {
            d.sent(r.simulated(), clock.now());
        } else {
            d.failed(r.error(), d.getAttempts() + 1 >= MAX_ATTEMPTS, clock.now());
        }
    }
}

/** The buyer's online view of a document: its page, and its data in the BIR's structured format. No sign-in; the link is the key. */
@RestController
@io.swagger.v3.oas.annotations.Hidden // a web page for buyers, not part of the FAS API
class EInvoiceViewController {

    private final EInvoicePages pages;

    EInvoiceViewController(EInvoicePages pages) {
        this.pages = pages;
    }

    @GetMapping(value = "/e-invoice/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(@PathVariable String token) throws Exception {
        var html = pages.page(token);
        if (html == null) {
            return ResponseEntity.status(404).contentType(MediaType.TEXT_HTML).body(EInvoiceView.notFound());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow").contentType(MediaType.TEXT_HTML).body(html);
    }

    /** The document in the BIR's e-invoice JSON format, so the buyer's own system can read it. */
    @GetMapping(value = "/e-invoice/{token}/data.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> data(@PathVariable String token) {
        var d = pages.data(token);
        if (d == null) {
            return ResponseEntity.status(404).contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"Not found\"}");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + d.fileName() + "\"")
                .contentType(MediaType.APPLICATION_JSON).body(d.json());
    }
}

/** What a buyer's private link shows: the document's page and its BIR JSON. No sign-in; the token is the key. */
@org.springframework.stereotype.Service
class EInvoicePages {

    record Data(String fileName, String json) {
    }

    private final EDeliveryRepository deliveries;
    private final EisSubmissionRepository submissions;
    private final BusinessClock clock;
    private final ObjectMapper json;
    private final String baseUrl;

    EInvoicePages(EDeliveryRepository deliveries, EisSubmissionRepository submissions, BusinessClock clock, ObjectMapper json,
            @Value("${fas.public-base-url:}") String baseUrl) {
        this.deliveries = deliveries;
        this.submissions = submissions;
        this.clock = clock;
        this.json = json;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
    }

    /** The page, counting the view; null when the link is unknown. */
    @Transactional
    @SuppressWarnings("unchecked")
    String page(String token) throws Exception {
        var d = find(token);
        if (d == null) {
            return null;
        }
        d.viewed(clock.now());
        var issue = submissions.findByDocTypeAndDocPublicIdAndEvent(d.getDocType(), d.getDocPublicId(), "ISSUE").orElse(null);
        return EInvoiceView.html(json.readValue(d.getContent(), Map.class), d.isCancelled(), d.getCancelReason(),
                issue == null ? null : issue.getEisUniqueIds(), EDeliveryService.qrImage(baseUrl + "/e-invoice/" + d.getToken()), "/e-invoice/" + d.getToken() + "/data.json",
                issue != null && issue.getBirJson() != null);
    }

    /** The BIR JSON; null when the link is unknown or the document has none. */
    @Transactional(readOnly = true)
    Data data(String token) {
        var d = find(token);
        var issue = d == null ? null : submissions.findByDocTypeAndDocPublicIdAndEvent(d.getDocType(), d.getDocPublicId(), "ISSUE").orElse(null);
        if (issue == null || issue.getBirJson() == null) {
            return null;
        }
        return new Data(d.getDocNo().replaceAll("[^A-Za-z0-9._-]", "_") + ".json", issue.getBirJson());
    }

    private EDelivery find(String token) {
        return token == null || !token.matches("^[A-Za-z0-9_-]{40,64}$") ? null : deliveries.findByToken(token).orElse(null);
    }
}

/** The page a buyer sees: the document with what the BIR requires on an invoice (RR 7-2024), self-contained. */
final class EInvoiceView {

    private EInvoiceView() {
    }

    static String title(Map<String, Object> content) {
        return switch (String.valueOf(content.get("documentType"))) {
            case "E_RECEIPT" -> "ACKNOWLEDGMENT RECEIPT";
            case "BILLING_STATEMENT" -> "BILLING INVOICE";
            default -> "INVOICE";
        };
    }

    /** VATable sales, VAT, VAT-exempt sales and zero-rated sales of a document. */
    @SuppressWarnings("unchecked")
    static BigDecimal[] breakdown(Map<String, Object> content) {
        BigDecimal vatable = BigDecimal.ZERO, vat = BigDecimal.ZERO, exempt = BigDecimal.ZERO, zero = BigDecimal.ZERO;
        for (var l : (List<Map<String, Object>>) content.getOrDefault("lines", List.of())) {
            var total = dec(l.get("total"));
            var tax = dec(l.get("taxAmount"));
            switch (BirEis.transClass(l)) {
                case "01" -> {
                    vatable = vatable.add(total.subtract(tax));
                    vat = vat.add(tax);
                }
                case "03" -> exempt = exempt.add(total);
                default -> zero = zero.add(total);
            }
        }
        return new BigDecimal[] {vatable, vat, exempt, zero};
    }

    @SuppressWarnings("unchecked")
    static String html(Map<String, Object> c, boolean cancelled, String cancelReason, String eisIds, String qr, String dataUrl, boolean hasData) {
        var seller = (Map<String, Object>) c.getOrDefault("seller", Map.of());
        var buyer = (Map<String, Object>) c.getOrDefault("buyer", Map.of());
        var sb = new StringBuilder(8000);
        sb.append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<meta name=\"robots\" content=\"noindex, nofollow\"><title>").append(e(title(c))).append(' ').append(e(c.get("documentNumber")))
                .append("</title><style>")
                .append("body{font-family:Arial,Helvetica,sans-serif;font-size:14px;color:#111;background:#f3f4f6;margin:0;padding:16px}")
                .append(".p{background:#fff;max-width:800px;margin:0 auto;padding:28px;border:1px solid #d1d5db;border-radius:6px}")
                .append("h1{font-size:20px;letter-spacing:.5px;margin:14px 0 4px;text-align:center}.s{text-align:center}.s b{font-size:17px}")
                .append("table{width:100%;border-collapse:collapse;margin-top:10px}td,th{border:1px solid #9ca3af;padding:5px 7px;vertical-align:top}")
                .append("th{background:#f3f4f6;text-align:center}.r{text-align:right}.n td{border:none;padding:2px 0}.t{width:55%;margin-left:45%}")
                .append(".t tr:last-child td{font-weight:bold;background:#f3f4f6}.x{background:#fee2e2;border:1px solid #b91c1c;color:#7f1d1d;padding:8px 10px;")
                .append("font-weight:bold;margin-bottom:12px}.f{font-size:12px;color:#374151;margin-top:14px;border-top:1px solid #9ca3af;padding-top:8px}")
                .append(".q{float:right;margin-left:12px;text-align:center;font-size:11px}.q img{width:120px;height:120px;display:block}")
                .append("a.b{display:inline-block;margin:10px 8px 0 0;padding:7px 14px;border:1px solid #1d4ed8;border-radius:4px;color:#1d4ed8;text-decoration:none}")
                .append("@media print{body{background:#fff;padding:0}.p{border:none}.np{display:none}}</style></head><body><div class=\"p\">");
        if (cancelled) {
            sb.append("<div class=\"x\">THIS DOCUMENT WAS CANCELLED").append(cancelReason == null ? "" : ": " + e(cancelReason)).append("</div>");
        }
        sb.append("<div class=\"s\"><b>").append(e(seller.get("name"))).append("</b><br>").append(e(seller.get("address"))).append("<br>")
                .append(Boolean.FALSE.equals(seller.get("vatRegistered")) ? "NON-VAT REG TIN " : "VAT REG TIN ").append(e(seller.get("tin")))
                .append(blank(seller.get("branchCode")) ? "" : " branch " + e(seller.get("branchCode"))).append("</div>");
        sb.append("<h1>").append(e(title(c))).append("</h1><table class=\"n\"><tr><td>No. <b>").append(e(c.get("documentNumber"))).append("</b></td><td class=\"r\">Date: <b>")
                .append(e(DocumentFormat.date(LocalDate.parse(String.valueOf(c.get("documentDate")))))).append("</b></td></tr></table>");
        sb.append("<table><tr><td style=\"width:24%\">Registered name</td><td><b>").append(e(buyer.get("name"))).append("</b></td></tr><tr><td>TIN</td><td>")
                .append(e(buyer.get("tin"))).append("</td></tr><tr><td>Address</td><td>").append(e(buyer.get("address"))).append("</td></tr></table>");
        sb.append("<table><tr><th style=\"width:10%\">Quantity</th><th>Item / nature of service</th><th style=\"width:17%\">Unit price</th><th style=\"width:18%\">Amount</th></tr>");
        for (var l : (List<Map<String, Object>>) c.getOrDefault("lines", List.of())) {
            sb.append("<tr><td class=\"r\">").append(blank(l.get("quantity")) ? "" : e(DocumentFormat.quantity(dec(l.get("quantity"))))).append("</td><td>")
                    .append(e(l.get("description"))).append(blank(l.get("billNumber")) ? "" : " (bill " + e(l.get("billNumber")) + ")").append("</td><td class=\"r\">")
                    .append(blank(l.get("unitPrice")) ? "" : e(DocumentFormat.amount(dec(l.get("unitPrice"))))).append("</td><td class=\"r\">")
                    .append(e(DocumentFormat.amount(dec(l.get("total"))))).append("</td></tr>");
        }
        var b = breakdown(c);
        sb.append("</table><table class=\"t\">");
        var labels = new String[] {"VATable sales", "VAT", "VAT-exempt sales", "Zero-rated sales"};
        for (int i = 0; i < 4; i++) {
            sb.append("<tr><td>").append(labels[i]).append("</td><td class=\"r\">").append(b[i].signum() == 0 ? "" : e(DocumentFormat.amount(b[i]))).append("</td></tr>");
        }
        sb.append("<tr><td>TOTAL AMOUNT DUE (PHP)</td><td class=\"r\">").append(e(DocumentFormat.amount(dec(c.get("total"))))).append("</td></tr></table>");
        var pay = (Map<String, Object>) c.get("payment");
        if (pay != null) {
            sb.append("<p>Paid by ").append(e(ph.gov.pcso.fas.documents.ReportDocuments.words(String.valueOf(pay.get("method"))).toLowerCase(java.util.Locale.ROOT)))
                    .append(blank(pay.get("reference")) ? "" : " " + e(pay.get("reference"))).append("</p>");
        }
        sb.append("<div class=\"f\"><div class=\"q\"><img alt=\"QR code of this page\" src=\"").append(qr).append("\">Scan to open this document</div>")
                .append("E_RECEIPT".equals(String.valueOf(c.get("documentType")))
                        // a receipt is a supplementary document (RR 7-2024): it says so instead of being an invoice
                        ? "This is an electronic supplementary document issued by the PCSO Financial Accounting System.<br><b>THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX.</b>"
                        : "This is an electronic invoice issued by the PCSO Financial Accounting System.")
                .append(blank(seller.get("ptiNumber")) ? "" : "<br>Permit to Issue electronic invoices no. <b>" + e(seller.get("ptiNumber")) + "</b>")
                .append(blank(eisIds) ? "" : "<br>BIR EIS unique invoice ID: " + e(eisIds.replace(",", ", ")))
                .append("<div class=\"np\">To print, use your browser's Print (Ctrl+P).<br>"); // the site allows no scripts on its pages
        if (hasData) {
            sb.append("<a class=\"b\" href=\"").append(e(dataUrl)).append("\">Download data (JSON, BIR format)</a>");
        }
        sb.append("</div><div style=\"clear:both\"></div></div></div></body></html>");
        return sb.toString();
    }

    static String notFound() {
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>Not found</title></head><body style=\"font-family:Arial,sans-serif;padding:32px\">"
                + "<h1 style=\"font-size:20px\">This link does not open a document</h1><p>Check that the whole link was copied, or ask the office that issued "
                + "the document to send it again.</p></body></html>";
    }

    private static BigDecimal dec(Object v) {
        return blank(v) ? BigDecimal.ZERO : new BigDecimal(String.valueOf(v)).setScale(2, RoundingMode.HALF_UP);
    }

    private static boolean blank(Object v) {
        return v == null || String.valueOf(v).isBlank() || "null".equals(String.valueOf(v));
    }

    private static String e(Object v) {
        if (blank(v)) {
            return "";
        }
        return String.valueOf(v).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
