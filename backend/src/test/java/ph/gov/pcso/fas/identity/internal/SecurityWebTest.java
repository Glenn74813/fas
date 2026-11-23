package ph.gov.pcso.fas.identity.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.context.RequestContextFilter;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.error.ProblemDetailsAdvice;

/** HTTP security and error contract (TOR 27.2, 27.3.14; MP §16.1). No database: services are mocked. */
@WebMvcTest(controllers = SecurityWebTest.ProbeController.class)
@Import({SecurityConfig.class, ProblemDetailsAdvice.class, RequestContextFilter.class, SecurityWebTest.ProbeController.class})
@Tag("MP-16.1-01")
@Tag("MP-16.1-04")
@Tag("MP-17-02")
class SecurityWebTest {

    private static final UUID OID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    SessionLimiter sessionLimiter;

    @MockitoBean
    UserService users;

    @MockitoBean
    ApiKeyService apiKeys;

    @MockitoBean
    ClientTokenService clientTokens;

    @RestController
    static class ProbeController {
        record Body(@NotBlank String name) {
        }

        @GetMapping("/api/v1/probe/actor")
        String actor() {
            return String.valueOf(RequestContext.current().actorUserId());
        }

        @PostMapping("/api/v1/probe/echo")
        String echo(@Valid @RequestBody Body body) {
            return body.name();
        }

        @PostMapping("/api/v1/probe/rule")
        String rule() {
            throw new Errors.SodViolation("SOD-01", "The person who requested a grant cannot approve it");
        }

        @GetMapping("/api/v1/probe/boom")
        String boom() {
            throw new IllegalStateException("secret internal detail");
        }
    }

    @BeforeEach
    void activeUser() {
        var user = new FasUser(OID, "jdc@pcso.example", "Juan Dela Cruz", null, Instant.now());
        ReflectionTestUtils.setField(user, "id", 7L);
        when(users.byOid(any())).thenReturn(Optional.of(user));
    }

    private static OidcLoginRequestPostProcessor entraUser() {
        return oidcLogin().idToken(t -> t.claim("oid", OID.toString()).subject("sub-1"));
    }

    @Test
    void unauthenticatedApiCallsGet401NotARedirect() throws Exception {
        mvc.perform(get("/api/v1/probe/actor")).andExpect(status().isUnauthorized());
    }

    @Test
    void unauthenticatedBrowserNavigationRedirectsToEntra() throws Exception {
        mvc.perform(get("/some/page").accept(MediaType.TEXT_HTML)).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", org.hamcrest.Matchers.endsWith("/oauth2/authorization/entra")));
    }

    @Test
    void apiPathsAnswer401EvenWhenHtmlIsAccepted() throws Exception {
        mvc.perform(get("/api/v1/probe/actor").accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedRequestCarriesTheFasActor() throws Exception {
        mvc.perform(get("/api/v1/probe/actor").with(entraUser()))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string("7"));
    }

    @Test
    void disabledUserIsRefusedEvenWithAValidSession() throws Exception {
        var user = new FasUser(OID, null, null, null, Instant.now());
        ReflectionTestUtils.setField(user, "id", 7L);
        user.disable();
        when(users.byOid(any())).thenReturn(Optional.of(user));
        mvc.perform(get("/api/v1/probe/actor").with(entraUser())).andExpect(status().isForbidden());
    }

    @Test
    void stateChangingRequestsNeedACsrfToken() throws Exception {
        mvc.perform(post("/api/v1/probe/echo").with(entraUser()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/probe/echo").with(entraUser()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\"}")).andExpect(status().isOk());
    }

    @Test
    void validationErrorsAreProblemDetailsWithFieldViolations() throws Exception {
        mvc.perform(post("/api/v1/probe/echo").with(entraUser()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("application/problem+json")))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.violations[0].field").value("name"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void businessRuleBreachesCarryAStableCode() throws Exception {
        mvc.perform(post("/api/v1/probe/rule").with(entraUser()).with(csrf()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SOD-01"))
                .andExpect(jsonPath("$.type").value("urn:pcso:fas:problem:sod-01"));
    }

    @Test
    void unexpectedErrorsNeverLeakInternals() throws Exception {
        mvc.perform(get("/api/v1/probe/boom").with(entraUser()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("secret"))));
    }

    @Test
    void securityHeadersAndCorrelationIdArePresent() throws Exception {
        mvc.perform(get("/api/v1/probe/actor").with(entraUser()).header("X-Correlation-Id", "abc12345-test"))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("frame-ancestors 'none'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Correlation-Id", "abc12345-test"));
    }

    @Test
    void malformedCorrelationIdsAreReplaced() throws Exception {
        mvc.perform(get("/api/v1/probe/actor").with(entraUser()).header("X-Correlation-Id", "<script>"))
                .andExpect(header().string("X-Correlation-Id", org.hamcrest.Matchers.not("<script>")));
    }
}
