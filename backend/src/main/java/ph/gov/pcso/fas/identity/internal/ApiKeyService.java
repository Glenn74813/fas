package ph.gov.pcso.fas.identity.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * System clients and their API keys (TOR 27.3.3). A system client is a service account: it gets roles through the
 * normal, approved grant requests, so a key can never do more than its account was granted. A key is generated
 * here, shown once, and kept only as a SHA-256 hash; it expires (at most {@code fas.security.api-key-max-days}
 * after issue) and can be revoked. Rotation is issuing a new key and revoking the old one once the client switched.
 */
@Service
class ApiKeyService {

    static final String MANAGE = "iam:apikey:manage";
    static final String HEADER = "X-API-Key";
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final ZoneId MANILA = ZoneId.of("Asia/Manila");
    private static final Duration TOUCH_EVERY = Duration.ofMinutes(1);

    private final FasUserRepository users;
    private final ApiKeyRepository keys;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final int maxDays;
    private final SecureRandom random = new SecureRandom();

    ApiKeyService(FasUserRepository users, ApiKeyRepository keys, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit, @Value("${fas.security.api-key-max-days:365}") int maxDays) {
        this.users = users;
        this.keys = keys;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.maxDays = maxDays;
    }

    record ApiKeyView(UUID id, String name, String prefix, String status, Instant createdAt, Instant expiresAt, Instant lastUsedAt,
            Instant revokedAt, String revokeReason, boolean expired) {
    }

    record ClientView(UUID id, String name, String status, List<ApiKeyView> keys) {
    }

    /** The key itself is in {@code key} only in this answer; it cannot be shown again. */
    record IssuedKey(ApiKeyView view, String key) {
    }

    /** A request authenticated by a key. */
    record Caller(long userId, String name, UUID keyId) {
    }

    @Transactional(readOnly = true)
    public List<ClientView> clients() {
        access.require(MANAGE);
        var now = clock.now();
        return users.findByAccountTypeOrderByDisplayNameAsc(FasUser.AccountType.SERVICE).stream().map(u -> new ClientView(u.getPublicId(),
                u.getDisplayName(), u.getStatus().name(), keys.findByUserIdOrderByCreatedAtDesc(u.getId()).stream().map(k -> view(k, now)).toList()))
                .toList();
    }

    @Transactional
    public ClientView register(String name, UUID servicePrincipalId) {
        access.require(MANAGE);
        if (name == null || name.isBlank() || name.length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Name the system client (up to 200 characters)");
        }
        var oid = servicePrincipalId == null ? UUID.randomUUID() : servicePrincipalId;
        if (users.findByEntraOid(oid).isPresent()) {
            throw new Errors.Conflict("USER_EXISTS", "An account with this Entra object ID already exists");
        }
        var u = users.save(FasUser.service(oid, name.trim(), clock.now()));
        audit.record(AuditEntry.of("identity", "apikeys", "SERVICE_ACCOUNT_REGISTERED").object("FasUser", u.getPublicId())
                .after(java.util.Map.of("name", u.getDisplayName())).build());
        return new ClientView(u.getPublicId(), u.getDisplayName(), u.getStatus().name(), List.of());
    }

    @Transactional
    public IssuedKey issue(UUID clientId, String name, LocalDate expiresOn) {
        access.require(MANAGE);
        var u = users.findByPublicId(clientId).filter(FasUser::isService)
                .orElseThrow(() -> new Errors.NotFound("System client"));
        if (!u.isActive()) {
            throw new Errors.RuleViolation("CLIENT_DISABLED", "The system client is disabled");
        }
        if (name == null || name.isBlank() || name.length() > 100) {
            throw new Errors.RuleViolation("REQUIRED", "Name the key (up to 100 characters), e.g. where it is installed");
        }
        var today = clock.today();
        var until = expiresOn == null ? today.plusDays(Math.min(90, maxDays)) : expiresOn;
        if (!until.isAfter(today) || until.isAfter(today.plusDays(maxDays))) {
            throw new Errors.RuleViolation("INVALID_EXPIRY", "A key expires after today and within " + maxDays + " days");
        }
        var prefix = "fas_" + random(10);
        var key = prefix + "_" + random(40);
        var k = keys.save(new ApiKey(u.getId(), name.trim(), prefix, hash(key), currentUser.requireId(), clock.now(),
                until.plusDays(1).atStartOfDay(MANILA).toInstant()));
        audit.record(AuditEntry.of("identity", "apikeys", "API_KEY_ISSUED").object("ApiKey", k.getPublicId()).severity(AuditEntry.Severity.MEDIUM)
                .after(java.util.Map.of("client", u.getDisplayName(), "name", k.getName(), "prefix", prefix, "expiresOn", until.toString())).build());
        return new IssuedKey(view(k, clock.now()), key);
    }

    @Transactional
    public ApiKeyView revoke(UUID keyId, String reason) {
        access.require(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for revoking the key");
        }
        var k = keys.findByPublicId(keyId).orElseThrow(() -> new Errors.NotFound("API key"));
        if (k.getStatus() == ApiKey.Status.REVOKED) {
            throw new Errors.Conflict("ALREADY_REVOKED", "The key is already revoked");
        }
        k.revoke(currentUser.requireId(), clock.now(), reason.trim());
        audit.record(AuditEntry.of("identity", "apikeys", "API_KEY_REVOKED").object("ApiKey", k.getPublicId()).severity(AuditEntry.Severity.MEDIUM)
                .reason(reason).after(java.util.Map.of("prefix", k.getKeyPrefix())).build());
        return view(k, clock.now());
    }

    /**
     * The caller a presented key stands for, if the key is well formed, known, active, unexpired, its hash matches and
     * its account is an active service account. Nothing tells a caller which of these failed.
     */
    @Transactional
    public Optional<Caller> authenticate(String presented) {
        if (presented == null || presented.length() > 100 || !presented.matches("fas_[A-Za-z0-9]{10}_[A-Za-z0-9]{40}")) {
            return Optional.empty();
        }
        var prefix = presented.substring(0, 14);
        var now = clock.now();
        return keys.findByKeyPrefix(prefix)
                .filter(k -> MessageDigest.isEqual(k.getKeyHash(), hash(presented)))
                .filter(k -> k.usableAt(now))
                .flatMap(k -> users.findById(k.getUserId()).filter(u -> u.isService() && u.isActive()).map(u -> {
                    if (k.getLastUsedAt() == null || k.getLastUsedAt().plus(TOUCH_EVERY).isBefore(now)) {
                        k.used(now);
                    }
                    return new Caller(u.getId(), u.getDisplayName(), k.getPublicId());
                }));
    }

    private ApiKeyView view(ApiKey k, Instant now) {
        return new ApiKeyView(k.getPublicId(), k.getName(), k.getKeyPrefix(), k.getStatus().name(), k.getCreatedAt(), k.getExpiresAt(),
                k.getLastUsedAt(), k.getRevokedAt(), k.getRevokeReason(), !now.isBefore(k.getExpiresAt()));
    }

    private String random(int length) {
        var sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    static byte[] hash(String key) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
