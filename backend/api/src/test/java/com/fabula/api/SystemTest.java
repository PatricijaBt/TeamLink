package com.fabula.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fabula.api.common.ClientVersionFilter;
import com.fabula.api.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "fabula.min-client-version=2.0.0")
class SystemTest extends IntegrationTest {

    @Test
    void healthChecksTheDatabase() throws Exception {
        mvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.database").value("ok"));
    }

    @Test
    void unknownRoutesUseTheSharedErrorFormat() throws Exception {
        String token = data.registerWorkspace(mvc).token();
        mvc.perform(get("/api/v1/nope").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void openApiDocumentIsServed() throws Exception {
        mvc.perform(get("/docs/openapi.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Fabula API"));
    }

    @Test
    void outdatedMobileClientsGet426() throws Exception {
        mvc.perform(get("/health").header(ClientVersionFilter.HEADER, "1.9.9"))
                .andExpect(status().is(426))
                .andExpect(jsonPath("$.code").value("CLIENT_UPGRADE_REQUIRED"));
        mvc.perform(get("/health").header(ClientVersionFilter.HEADER, "2.0.1")).andExpect(status().isOk());
        mvc.perform(get("/health")).andExpect(status().isOk()); // web: no header
    }

    @Test
    void comparesVersionsNumerically() {
        assertThat(ClientVersionFilter.compareVersions("1.2.10", "1.2.9")).isPositive();
        assertThat(ClientVersionFilter.compareVersions("1.0", "1.0.0")).isZero();
        assertThat(ClientVersionFilter.compareVersions("0.9.9", "1.0.0")).isNegative();
    }
}
