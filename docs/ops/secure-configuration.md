# Secure configuration (TOR 27.2.11)

The FAS follows the vendors' hardening guides and OWASP ASVS V14. **Built in** items are tested on every build; **deployment** items are for the PCSO infrastructure team and are checked at installation and at each vulnerability assessment.

## Built in (tested)

| Area | Setting | Test |
|---|---|---|
| Errors | No stack traces or exception messages in responses; RFC 9457 problem details with a correlation ID | SecureConfigurationTest, SecurityWebTest |
| Session cookie | `FAS_SESSION`: HttpOnly, Secure, SameSite=Lax; tokens stay server-side | SecureConfigurationTest, E2E shell |
| CSRF | Double-submit token for browser calls; system clients use keys or tokens, not cookies | SecurityWebTest, ApiKeysIT |
| Headers | CSP limited to this origin (`object-src 'none'`, `frame-ancestors 'none'`); frames denied; strict referrer policy | SecureConfigurationTest, E2E shell |
| Management endpoints | Only `health` and `info` are exposed | SecureConfigurationTest |
| API documentation | `/v3/api-docs` and Swagger UI are off unless `FAS_API_DOCS=true` (development and test only) | SecureConfigurationTest |
| Proxy headers | Ignored unless `FAS_FORWARD_HEADERS=framework` behind the approved reverse proxy | SecureConfigurationTest |
| Secrets | None in source or configuration: every password, secret and token comes from the environment | SecureConfigurationTest, scripts/sca.py |
| Dependencies | Known-vulnerable libraries are checked against OSV on every build; exceptions are dated and reviewed | scripts/sca.py |
| Database | Least-privilege roles; the audit and transaction logs are append-only | DatabaseRolesIT |
| Rate limits, lockout signals | Mutating calls rate-limited; repeated failures alert | OperationsIT |

## Deployment (checklist)

| Area | What to do | Guide |
|---|---|---|
| TLS | TLS 1.2+ only (1.3 preferred) at the load balancer; HSTS; certificates from PCSO's CA | CIS benchmark for the proxy / load balancer |
| Operating system | Hardened image, automatic security updates, no shell access for the application account | CIS benchmark for the OS |
| Container runtime | Non-root user, read-only root file system, no privileged mode, resource limits | CIS Docker / Kubernetes benchmark |
| SQL Server | Entra authentication where available; `sa` disabled; TDE on; backups encrypted (docs/ops/backup-and-recovery.md); `xp_cmdshell` off; audit of logins | CIS Microsoft SQL Server benchmark |
| Java runtime | Supported JDK with current security updates; no remote debugging or JMX ports open | Oracle / Eclipse Temurin security notes |
| Network | Database reachable only from the application nodes; management ports only from the admin network | PCSO network policy |
| Secrets | Held in the platform's secret store; rotated per PCSO policy; never in images or logs | PCSO key management policy |
