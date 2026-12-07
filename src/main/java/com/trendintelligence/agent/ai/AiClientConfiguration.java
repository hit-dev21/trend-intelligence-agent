package com.trendintelligence.agent.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.agent.ai.openai.OpenAiClient;
import com.trendintelligence.agent.ai.openai.OpenAiProperties;
import com.trendintelligence.usage.UsageTracker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * Chooses the one {@link AiClient}: OpenAI when an API key is configured, otherwise
 * {@link UnconfiguredAiClient}, so the application still starts without a key.
 */
@Configuration(proxyBeanMethods = false)
public class AiClientConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AiClientConfiguration.class);

    @Bean
    AiClient aiClient(OpenAiProperties properties, RestClient.Builder restClientBuilder, ObjectMapper objectMapper,
            UsageTracker usageTracker) {
        if (!properties.hasApiKey()) {
            log.warn("OPENAI_API_KEY is not set; the agent endpoint will answer 503 until it is configured");
            return new UnconfiguredAiClient();
        }
        log.info("Using OpenAI model {} (max output tokens {}, timeout {})", properties.model(),
                properties.maxOutputTokens(), properties.timeout());
        return new OpenAiClient(properties, restClientBuilder, objectMapper, usageTracker);
    }
}
