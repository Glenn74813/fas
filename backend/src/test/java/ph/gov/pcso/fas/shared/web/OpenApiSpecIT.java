package ph.gov.pcso.fas.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Exports the OpenAPI description to {@code frontend/src/api/openapi.json}, where the frontend's contract test checks
 * every call the UI makes against it. The exported copy must be current: when the API changes, this test fails until
 * the copy is regenerated with {@code ./mvnw verify -Dit.test=OpenApiSpecIT -Dfas.openapi.write=true}.
 */
@AutoConfigureMockMvc
@org.springframework.test.context.TestPropertySource(properties = {"springdoc.api-docs.enabled=true"})
@Tag("MP-17-01")
class OpenApiSpecIT extends SqlServerIntegrationTest {

    static final Path EXPORT = Path.of("..", "frontend", "src", "api", "openapi.json");

    @Autowired
    MockMvc mvc;

    @Test
    void theExportedSpecIsCurrent() throws Exception {
        var body = mvc.perform(get("/v3/api-docs").with(user("spec-reader"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        var spec = (ObjectNode) mapper.readTree(body);
        spec.remove("servers"); // the request's host, not part of the contract
        assertThat(spec.path("paths").size()).isPositive();
        spec.path("paths").fieldNames().forEachRemaining(p -> assertThat(p).startsWith("/api/v1/"));

        var json = mapper.writeValueAsString(mapper.treeToValue(spec, Object.class)) + "\n";
        if (Boolean.getBoolean("fas.openapi.write") || !Files.exists(EXPORT)) {
            Files.writeString(EXPORT, json, StandardCharsets.UTF_8);
        }
        assertThat(Files.readString(EXPORT, StandardCharsets.UTF_8))
                .as("frontend/src/api/openapi.json is out of date: rerun with -Dfas.openapi.write=true")
                .isEqualTo(json);
    }
}
