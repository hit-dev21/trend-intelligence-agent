package com.trendintelligence.browser;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(BrowserController.class)
class BrowserControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BrowserService browserService;

    private org.springframework.test.web.servlet.ResultActions postInspect(String json) throws Exception {
        return mockMvc.perform(post("/api/browser/inspect").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void validRequestReturnsExtractedPage() throws Exception {
        given(browserService.inspect("https://example.com")).willReturn(
                new BrowserResponse("Example Domain", "https://example.com/", 200, "Example Domain text", false));

        postInspect("{\"url\":\"https://example.com\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Example Domain"))
                .andExpect(jsonPath("$.url").value("https://example.com/"))
                .andExpect(jsonPath("$.statusCode").value(200))
                .andExpect(jsonPath("$.content").value("Example Domain text"))
                .andExpect(jsonPath("$.truncated").value(false));
    }

    @Test
    void blankUrlIsRejectedBeforeReachingTheService() throws Exception {
        postInspect("{\"url\":\"  \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("url is required"));
        verifyNoInteractions(browserService);
    }

    @Test
    void missingUrlIsRejected() throws Exception {
        postInspect("{}").andExpect(status().isBadRequest());
        verifyNoInteractions(browserService);
    }

    @Test
    void overlongUrlIsRejected() throws Exception {
        postInspect("{\"url\":\"https://example.com/" + "a".repeat(2100) + "\"}")
                .andExpect(status().isBadRequest());
        verifyNoInteractions(browserService);
    }

    @Test
    void malformedJsonIsRejected() throws Exception {
        postInspect("{\"url\":").andExpect(status().isBadRequest());
        verifyNoInteractions(browserService);
    }

    @Test
    void disallowedUrlReturnsBadRequestWithSafeMessage() throws Exception {
        given(browserService.inspect(anyString()))
                .willThrow(new UrlNotAllowedException("Only http and https URLs are allowed"));

        postInspect("{\"url\":\"file:///etc/passwd\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Only http and https URLs are allowed"));
    }

    @Test
    void navigationTimeoutReturnsGatewayTimeout() throws Exception {
        given(browserService.inspect(anyString()))
                .willThrow(new BrowserException(BrowserException.Reason.TIMEOUT, new RuntimeException("internal detail")));

        postInspect("{\"url\":\"https://slow.example\"}")
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.detail").value("The page did not load within the time limit"));
    }

    @Test
    void pageLoadFailureReturnsBadGateway() throws Exception {
        given(browserService.inspect(anyString()))
                .willThrow(new BrowserException(BrowserException.Reason.PAGE_LOAD_FAILED));

        postInspect("{\"url\":\"https://broken.example\"}").andExpect(status().isBadGateway());
    }

    @Test
    void tooManySessionsReturnsServiceUnavailable() throws Exception {
        given(browserService.inspect(anyString()))
                .willThrow(new BrowserException(BrowserException.Reason.BUSY));

        postInspect("{\"url\":\"https://example.com\"}").andExpect(status().isServiceUnavailable());
    }
}
