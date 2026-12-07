package com.trendintelligence.agent.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.agent.ai.openai.OpenAiClient;
import com.trendintelligence.agent.ai.openai.OpenAiProperties;
import com.trendintelligence.usage.InMemoryUsageTracker;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Only builds clients; no request is sent. */
class AiClientConfigurationTest {

    private static OpenAiProperties properties(String apiKey) {
        return new OpenAiProperties(apiKey, "https://api.openai.com/v1", "gpt-test", Duration.ofSeconds(30),
                Duration.ofSeconds(5), 1_000);
    }

    private static AiClient build(String apiKey) {
        return new AiClientConfiguration().aiClient(properties(apiKey), RestClient.builder(), new ObjectMapper(),
                new InMemoryUsageTracker());
    }

    @Test
    void withoutAKeyTheFallbackIsUsed() {
        AiClient client = build("");

        assertThat(client).isInstanceOf(UnconfiguredAiClient.class);
        assertThatThrownBy(() -> client.complete(new AiRequest(List.of(AiMessage.user("x")), List.of(),
                Duration.ofSeconds(1))))
                .isInstanceOf(AiClientException.class)
                .hasMessage("No AI provider is configured yet");
    }

    @Test
    void withAKeyOpenAiIsUsed() {
        assertThat(build("sk-test-not-a-real-key")).isInstanceOf(OpenAiClient.class);
    }
}
