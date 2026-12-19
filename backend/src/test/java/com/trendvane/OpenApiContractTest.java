package com.trendvane;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * docs/api/openapi.json is the API contract the frontend's types are generated from (npm run api:types).
 * If the API changed, this test rewrites the file and fails once, so the change is committed with the code.
 */
@IntegrationTest
class OpenApiContractTest {

    static final Path SPEC = Path.of("..", "docs", "api", "openapi.json");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void committedSpecMatchesTheApi() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()) // fails plainly if springdoc is switched off
            .andReturn().getResponse().getContentAsString();
        ObjectNode spec = (ObjectNode) json.readTree(body);
        spec.remove("servers"); // host and port differ per run
        String current = json.writerWithDefaultPrettyPrinter().writeValueAsString(spec) + "\n";
        String committed = Files.exists(SPEC) ? Files.readString(SPEC, StandardCharsets.UTF_8).replace("\r\n", "\n") : "";
        if (!current.equals(committed)) {
            Files.createDirectories(SPEC.getParent());
            Files.writeString(SPEC, current, StandardCharsets.UTF_8);
        }
        assertThat(committed).as("API changed: docs/api/openapi.json was rewritten. Commit it, then run `npm run api:types` in frontend/.")
            .isEqualTo(current);
    }
}
