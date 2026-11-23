package ph.gov.pcso.fas;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

/**
 * The production defaults follow the secure configuration guides (TOR 27.2.11; OWASP ASVS V14, the Spring Boot and
 * Tomcat hardening notes): every relaxation needs an explicit deployment setting, and no secret is written in the
 * configuration. The browser-facing headers are tested over HTTP in SecurityWebTest and the E2E shell test.
 */
@Tag("TOR-27.2.11")
class SecureConfigurationTest {

    static PropertySource<?> yaml() throws Exception {
        return new YamlPropertySourceLoader().load("application", new FileSystemResource("src/main/resources/application.yml")).get(0);
    }

    /** The value a property takes when the deployment sets nothing: the default of a ${VAR:default} placeholder. */
    static String byDefault(PropertySource<?> p, String key) {
        var v = String.valueOf(p.getProperty(key));
        var m = Pattern.compile("^\\$\\{[A-Z0-9_]+:(.*)}$").matcher(v);
        return m.matches() ? m.group(1) : v;
    }

    @Test
    void productionDefaultsAreTheSecureOnes() throws Exception {
        var p = yaml();
        assertThat(byDefault(p, "server.error.include-stacktrace")).isEqualTo("never");
        assertThat(byDefault(p, "server.error.include-message")).isEqualTo("never");
        assertThat(byDefault(p, "server.servlet.session.cookie.http-only")).isEqualTo("true");
        assertThat(byDefault(p, "server.servlet.session.cookie.secure")).isEqualTo("true");
        assertThat(byDefault(p, "server.servlet.session.cookie.same-site")).isEqualTo("lax");
        assertThat(byDefault(p, "server.forward-headers-strategy")).isEqualTo("none");
        assertThat(byDefault(p, "management.endpoints.web.exposure.include")).isEqualTo("health,info");
        assertThat(byDefault(p, "springdoc.api-docs.enabled")).isEqualTo("false");
        assertThat(byDefault(p, "springdoc.swagger-ui.enabled")).isEqualTo("false");
        assertThat(byDefault(p, "fas.security.api.audience")).isEmpty(); // client tokens off until configured
    }

    @Test
    void noSecretIsWrittenInTheConfiguration() throws Exception {
        var text = Files.readString(Path.of("src/main/resources/application.yml"));
        // every password, secret, key or token setting comes from the environment, with no default value
        var m = Pattern.compile("(?im)^\\s*[a-z0-9.-]*(password|secret|api-key|token)[a-z0-9.-]*:\\s*(.+)$").matcher(text);
        while (m.find()) {
            assertThat(m.group(2).trim()).as(m.group(0).trim()).matches("\\$\\{[A-Z0-9_]+(:\\$\\{[A-Z0-9_]+})?}(\\s*#.*)?");
        }
        assertThat(text).doesNotContainPattern("(?i)jdbc:sqlserver://[^$\\s]*;password=");
    }

    @Test
    void theContentSecurityPolicyAllowsOnlyThisOrigin() {
        var csp = ph.gov.pcso.fas.identity.internal.SecurityConfigAccess.csp();
        assertThat(csp).contains("default-src 'self'", "script-src 'self'", "object-src 'none'", "frame-ancestors 'none'", "base-uri 'self'");
        assertThat(csp).doesNotContain("unsafe-eval", "script-src 'self' 'unsafe-inline'", "*");
    }
}
