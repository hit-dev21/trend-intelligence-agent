package com.trendintelligence.browser.session;

import com.trendintelligence.browser.UrlNotAllowedException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Web layer only: the manager is mocked, so no browser is started. */
@WebMvcTest(controllers = BrowserSessionController.class, properties = "browser.sessions.enabled=true")
class BrowserSessionControllerTest {

    private static final String ID = "abc123";
    private static final String TOKEN = "secret-token";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BrowserSessionManager manager;

    private static SessionView view(SessionState state) {
        Instant now = Instant.parse("2026-12-07T10:00:00Z");
        return new SessionView(ID, state, "https://example.com/", "Example Domain", now, now,
                now.plusSeconds(600), null);
    }

    @Test
    void createReturnsTokenOnceWithNoStore() throws Exception {
        given(manager.create("https://example.com", true))
                .willReturn(new CreatedSessionResponse(TOKEN, view(SessionState.WAITING_FOR_HUMAN)));

        mockMvc.perform(post("/api/browser/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.accessToken").value(TOKEN))
                .andExpect(jsonPath("$.session.sessionId").value(ID))
                .andExpect(jsonPath("$.session.state").value("WAITING_FOR_HUMAN"));
    }

    @Test
    void createWithBlankUrlIsRejected() throws Exception {
        mockMvc.perform(post("/api/browser/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\" \"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(manager);
    }

    @Test
    void createForUnapprovedSiteIsRejected() throws Exception {
        given(manager.create(anyString(), anyBoolean()))
                .willThrow(new UrlNotAllowedException("This site is not on the approved list"));

        mockMvc.perform(post("/api/browser/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://evil.example\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("This site is not on the approved list"));
    }

    @Test
    void wrongOrMissingTokenLooksLikeAnUnknownSession() throws Exception {
        given(manager.status(eq(ID), any())).willThrow(new SessionNotFoundException());

        mockMvc.perform(get("/api/browser/sessions/" + ID).header("X-Session-Token", "wrong"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Session not found"));
        mockMvc.perform(get("/api/browser/sessions/" + ID))
                .andExpect(status().isNotFound());
    }

    @Test
    void actionInTheWrongStateIsAConflict() throws Exception {
        given(manager.resume(ID, TOKEN))
                .willThrow(new SessionStateException("This action is not allowed while the session is RUNNING"));

        mockMvc.perform(post("/api/browser/sessions/" + ID + "/resume").header("X-Session-Token", TOKEN))
                .andExpect(status().isConflict());
    }

    @Test
    void resumeReturnsTheExtractedPage() throws Exception {
        given(manager.resume(ID, TOKEN)).willReturn(new PageExtraction("Example Domain", "https://example.com/",
                "An example", "en", "Example text", false));

        mockMvc.perform(post("/api/browser/sessions/" + ID + "/resume").header("X-Session-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.title").value("Example Domain"))
                .andExpect(jsonPath("$.language").value("en"))
                .andExpect(jsonPath("$.content").value("Example text"));
    }

    @Test
    void screenshotIsReturnedAsPng() throws Exception {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G'};
        given(manager.screenshot(ID, TOKEN)).willReturn(png);

        mockMvc.perform(get("/api/browser/sessions/" + ID + "/screenshot").header("X-Session-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(png));
    }
}
