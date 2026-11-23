package localportal;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.util.HtmlUtils;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.utility.DockerImageName;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** Local-only wiring for {@link LocalPortal}: database container, demo sign-in, demo data. */
@TestConfiguration(proxyBeanMethods = false)
class LocalPortalConfig {

    @Bean
    @ServiceConnection
    MSSQLServerContainer<?> sqlServer() {
        return ph.gov.pcso.fas.support.WatchedSqlServer.startWithRetries(6);
    }

    @Bean
    DemoData demoData(org.springframework.context.ApplicationContext ctx) {
        return new DemoData(ctx);
    }

    /** Demo sign-in instead of Entra ID: runs before the real chain and only for these paths. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain demoSignIn(HttpSecurity http) throws Exception {
        return http.securityMatcher("/dev-login", "/oauth2/authorization/**")
                .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .csrf(c -> c.disable())
                .build();
    }

    @Bean
    RouterFunction<ServerResponse> demoSignInRoutes(JdbcClient jdbc, ph.gov.pcso.fas.identity.internal.SessionLimiter limiter) {
        return RouterFunctions.route()
                .GET("/oauth2/authorization/entra", req -> ServerResponse.status(303).header("Location", "/dev-login").build())
                .GET("/dev-login", req -> ServerResponse.ok().contentType(MediaType.TEXT_HTML).body(page(jdbc)))
                .POST("/dev-login", req -> {
                    var oid = UUID.fromString(req.param("oid").orElseThrow());
                    var name = jdbc.sql("SELECT display_name FROM iam.fas_user WHERE entra_oid = :oid AND status = 'ACTIVE'")
                            .param("oid", oid.toString()).query(String.class).single();
                    var now = Instant.now();
                    var claims = Map.<String, Object>of("sub", oid.toString(), "oid", oid.toString(), "name", name,
                            "preferred_username", name.toLowerCase().replace(' ', '.') + "@demo.invalid");
                    var token = new OidcIdToken("demo", now, now.plus(8, ChronoUnit.HOURS), claims);
                    var user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), token, "oid");
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new OAuth2AuthenticationToken(user, user.getAuthorities(), "entra"));
                    var servlet = req.servletRequest();
                    servlet.getSession(true);
                    servlet.changeSessionId();
                    servlet.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
                    limiter.endOtherSessions(oid.toString(), servlet.getSession().getId()); // one session per user, as at a real sign-in
                    return ServerResponse.status(303).header("Location", "/").build();
                })
                .build();
    }

    private static String page(JdbcClient jdbc) {
        var rows = new StringBuilder();
        for (var u : DemoData.USERS) {
            var oid = jdbc.sql("SELECT entra_oid FROM iam.fas_user WHERE display_name = :n").param("n", u.name())
                    .query(String.class).optional();
            if (oid.isEmpty()) {
                continue;
            }
            rows.append("<form method=post><input type=hidden name=oid value='").append(oid.get()).append("'>")
                    .append("<button><b>").append(HtmlUtils.htmlEscape(u.name())).append("</b><span>")
                    .append(HtmlUtils.htmlEscape(u.description())).append("</span></button></form>");
        }
        return """
                <!doctype html><html lang=en><head><meta charset=utf-8><meta name=viewport content="width=device-width">
                <title>PCSO FAS – demo sign-in</title><style>
                body{font-family:system-ui,sans-serif;background:#f4f6f8;margin:0;padding:32px 16px;color:#1b2430}
                main{max-width:640px;margin:auto}h1{font-size:22px;margin:0 0 4px}p{color:#56606b;margin:0 0 20px}
                .warn{background:#fff4e5;border:1px solid #f0c27b;padding:10px 12px;border-radius:6px;margin-bottom:20px;color:#6b4a00}
                form{margin:0 0 8px}button{width:100%;text-align:left;padding:12px 14px;border:1px solid #d0d7de;border-radius:6px;
                background:#fff;cursor:pointer;display:flex;flex-direction:column;gap:2px;font:inherit}button:hover{border-color:#0038a8}
                span{color:#56606b;font-size:13px}</style></head><body><main>
                <h1>PCSO Financial Accounting System</h1><p>Local demo sign-in</p>
                <div class=warn>Local demo only: Entra ID sign-in is replaced by this page, and every record is synthetic test
                data in a throw-away database. Choose who to sign in as; maker-checker rules apply, so approve with a different user.</div>
                ROWS</main></body></html>""".replace("ROWS", rows);
    }
}
