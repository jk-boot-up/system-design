package com.jkbootup.pastebin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {"paste.kv-nodes=http://unused", "paste.base-url=https://paste.example"})
@AutoConfigureMockMvc
class PasteApiTest {
    @TestConfiguration
    static class Fake {
        @Bean @Primary FakeKv fakeKv() { return new FakeKv(); }
    }

    @Autowired MockMvc mvc;
    @Autowired FakeKv kv;
    @Autowired ObjectMapper json;

    @BeforeEach
    void up() {
        kv.down = false;
    }

    private JsonNode create(String body) throws Exception {
        return json.readTree(mvc.perform(post("/api/v1/pastes").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void createReadRawAndDelete() throws Exception {
        JsonNode p = create("{\"content\":\"<script>alert(1)</script>\",\"language\":\"html\",\"expiresInSeconds\":3600}");
        String id = p.get("id").asString();
        assertThat(p.get("url").asString()).isEqualTo("https://paste.example/" + id);
        assertThat(p.has("content")).isFalse();                              // the create response does not echo the content
        String token = p.get("deleteToken").asString();

        mvc.perform(get("/api/v1/pastes/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<script>alert(1)</script>")).andExpect(jsonPath("$.language").value("html"))
                .andExpect(jsonPath("$.deleteToken").doesNotExist());
        mvc.perform(get("/api/v1/pastes/" + id + "/raw")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/plain"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "sandbox"))
                .andExpect(content().string("<script>alert(1)</script>"));

        mvc.perform(delete("/api/v1/pastes/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/pastes/" + id).header("Authorization", "Bearer nope")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/pastes/" + id).header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/pastes/" + id)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PASTE_NOT_FOUND"));
    }

    @Test
    void errorsAreProblemDocuments() throws Exception {
        mvc.perform(post("/api/v1/pastes").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Content-Type", "application/problem+json")).andExpect(jsonPath("$.code").value("EMPTY_CONTENT"));
        mvc.perform(post("/api/v1/pastes").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"" + "x".repeat(524_289) + "\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("CONTENT_TOO_LARGE"));
        mvc.perform(post("/api/v1/pastes").contentType(MediaType.APPLICATION_JSON).content("not json"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(post("/api/v1/pastes").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"x\",\"surprise\":1}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(get("/api/v1/pastes/AAAAAAAAAAAA")).andExpect(status().isNotFound());
    }

    @Test
    void aHugeDeclaredBodyIsRefusedBeforeItIsRead() throws Exception {
        mvc.perform(post("/api/v1/pastes").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"" + "x".repeat(1_048_600) + "\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("CONTENT_TOO_LARGE"));
    }

    @Test
    void whenTheStoreIsDownTheApiAnswers503WithRetryAfter() throws Exception {
        kv.down = true;
        mvc.perform(post("/api/v1/pastes").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"x\"}"))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After", "2")).andExpect(jsonPath("$.code").value("STORE_UNAVAILABLE"));
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
