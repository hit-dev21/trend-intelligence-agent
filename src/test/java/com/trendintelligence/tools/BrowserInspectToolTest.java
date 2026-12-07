package com.trendintelligence.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.browser.BrowserException;
import com.trendintelligence.browser.BrowserResponse;
import com.trendintelligence.browser.BrowserService;
import com.trendintelligence.browser.UrlNotAllowedException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/** Uses a mocked BrowserService: no browser is launched and no website is contacted. */
class BrowserInspectToolTest {

    private final BrowserService browserService = mock(BrowserService.class);
    private final BrowserInspectTool tool = new BrowserInspectTool(browserService, new ObjectMapper());

    @Test
    void definitionDeclaresARequiredUrlArgument() {
        assertThat(tool.definition().name()).isEqualTo("browser_inspect");
        assertThat(tool.definition().parameter("url")).hasValueSatisfying(p -> assertThat(p.required()).isTrue());
    }

    @Test
    void returnsThePageAsJson() {
        given(browserService.inspect("https://example.com")).willReturn(
                new BrowserResponse("Example Domain", "https://example.com/", 200, "Example text", false));

        String json = tool.execute(Map.of("url", "https://example.com"));

        assertThat(json).contains("\"title\":\"Example Domain\"", "\"url\":\"https://example.com/\"",
                "\"statusCode\":200", "\"truncated\":false");
    }

    @Test
    void blockedUrlBecomesToolFailureWithSafeMessage() {
        given(browserService.inspect("http://169.254.169.254/"))
                .willThrow(new UrlNotAllowedException("URL points to a non-public address"));

        assertThatThrownBy(() -> tool.execute(Map.of("url", "http://169.254.169.254/")))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessage("URL points to a non-public address");
    }

    @Test
    void browserFailureBecomesToolFailureWithClientMessageOnly() {
        given(browserService.inspect("https://slow.example")).willThrow(new BrowserException(
                BrowserException.Reason.TIMEOUT, new RuntimeException("internal playwright call log")));

        assertThatThrownBy(() -> tool.execute(Map.of("url", "https://slow.example")))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessage(BrowserException.Reason.TIMEOUT.clientMessage());
    }
}
