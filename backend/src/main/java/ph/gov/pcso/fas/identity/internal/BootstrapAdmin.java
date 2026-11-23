package ph.gov.pcso.fas.identity.internal;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Break-glass bootstrap: on an empty system nobody can approve the first role grant. If
 * {@code fas.security.bootstrap-admin-oid} is set and no unscoped Security Administrator grant is active, this
 * grants that Entra user SECURITY_ADMIN once, audited as a CRITICAL alert. Ignored once an administrator exists,
 * so the property cannot be used to mint more administrators later. Remove it after first use.
 */
@Component
class BootstrapAdmin implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdmin.class);
    static final String ROLE = "SECURITY_ADMIN";

    private final String bootstrapOid;
    private final FasUserRepository users;
    private final RoleRepository roles;
    private final RoleGrantRepository grants;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate tx;

    BootstrapAdmin(@Value("${fas.security.bootstrap-admin-oid:}") String bootstrapOid, FasUserRepository users,
            RoleRepository roles, RoleGrantRepository grants, BusinessClock clock, AuditTrail audit,
            PlatformTransactionManager txManager) {
        this.bootstrapOid = bootstrapOid;
        this.users = users;
        this.roles = roles;
        this.grants = grants;
        this.clock = clock;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        // No transaction unless there is work: startup must not touch the database for nothing.
        if (StringUtils.hasText(bootstrapOid)) {
            tx.executeWithoutResult(s -> bootstrap());
        }
    }

    private void bootstrap() {
        var role = roles.findByCode(ROLE).orElseThrow(() -> new IllegalStateException("Role " + ROLE + " missing"));
        if (grants.existsUnscopedActive(role.getId(), clock.today())) {
            log.warn("fas.security.bootstrap-admin-oid is set but a Security Administrator already exists; ignoring it. "
                    + "Remove the property.");
            return;
        }
        var oid = UUID.fromString(bootstrapOid.trim());
        RequestContext.set(RequestContext.system("bootstrap-admin"));
        try {
            var user = users.findByEntraOid(oid)
                    .orElseGet(() -> users.save(new FasUser(oid, null, null, null, clock.now())));
            var grant = grants.save(RoleGrant.bootstrap(user.getId(), role.getId(), clock.today(), clock.now()));
            audit.record(AuditEntry.of("identity", "grants", "BOOTSTRAP_ADMIN_GRANTED").object("RoleGrant", grant.getPublicId())
                    .severity(AuditEntry.Severity.CRITICAL).alert()
                    .reason("First Security Administrator granted from configuration").after(java.util.Map.of(
                            "entraOid", oid.toString(), "role", ROLE))
                    .build());
            log.warn("Bootstrap Security Administrator granted to Entra oid {}. Remove fas.security.bootstrap-admin-oid.", oid);
        } finally {
            RequestContext.clear();
        }
    }
}
