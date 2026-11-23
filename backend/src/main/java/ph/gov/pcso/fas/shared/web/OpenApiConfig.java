package ph.gov.pcso.fas.shared.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The API description served at {@code /v3/api-docs} (MP §17). The UI's calls are checked against the exported copy
 * in {@code frontend/src/api/openapi.json}, so a renamed or removed endpoint fails the frontend tests.
 */
@Configuration
class OpenApiConfig {

    @Bean
    OpenAPI fasOpenApi() {
        return new OpenAPI().info(new Info()
                .title("PCSO Financial Accounting System API")
                .version("v1")
                .description("Versioned REST API of the FAS. Errors are RFC 9457 Problem Details; the browser "
                        + "authenticates with the session cookie from Entra ID sign-in and sends the XSRF-TOKEN cookie "
                        + "back as X-XSRF-TOKEN on changes."));
    }
}
