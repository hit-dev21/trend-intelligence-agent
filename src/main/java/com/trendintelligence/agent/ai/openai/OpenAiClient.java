package com.trendintelligence.agent.ai.openai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.agent.ai.AiClient;
import com.trendintelligence.agent.ai.AiClientException;
import com.trendintelligence.agent.ai.AiReply;
import com.trendintelligence.agent.ai.AiRequest;
import com.trendintelligence.agent.ai.AiUsage;
import com.trendintelligence.usage.UsageRecord;
import com.trendintelligence.usage.UsageTracker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * {@link AiClient} backed by the OpenAI Chat Completions API, using Spring's {@link RestClient} on
 * the JDK HTTP client.
 *
 * <ul>
 *   <li>One HTTP request per call: no streaming and no automatic retries, so a failure never
 *       costs more than one request.</li>
 *   <li>Time limit: the smaller of {@code openai.timeout} and the time left in the agent run.</li>
 *   <li>Errors become {@link AiClientException}s with fixed, safe messages. Only the HTTP status,
 *       the error type/code and the request id are logged: OpenAI's error text can echo part of
 *       the API key, and response bodies may contain user content.</li>
 *   <li>Every call, successful or not, is reported to the {@link UsageTracker}.</li>
 * </ul>
 */
public class OpenAiClient implements AiClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiClient.class);

    static final String PROVIDER = "openai";
    /** A normal reply is a few kilobytes; anything far larger is refused rather than buffered. */
    static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    private final OpenAiProperties properties;
    private final OpenAiMapper mapper;
    private final UsageTracker usageTracker;
    private final HttpClient httpClient;
    private final RestClient restClient;
    private final Clock clock;

    public OpenAiClient(OpenAiProperties properties, RestClient.Builder restClientBuilder, ObjectMapper objectMapper,
            UsageTracker usageTracker) {
        this(properties, restClientBuilder, objectMapper, usageTracker, Clock.systemUTC());
    }

    OpenAiClient(OpenAiProperties properties, RestClient.Builder restClientBuilder, ObjectMapper objectMapper,
            UsageTracker usageTracker, Clock clock) {
        if (!properties.hasApiKey()) {
            throw new IllegalStateException("OPENAI_API_KEY is not set");
        }
        this.properties = properties;
        this.mapper = new OpenAiMapper(objectMapper);
        this.usageTracker = usageTracker;
        this.clock = clock;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                // Never send the key anywhere the configured host redirects to.
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.restClient = restClientBuilder
                .baseUrl(checkedBaseUrl(properties.baseUrl()))
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.apiKey().strip())
                .build();
    }

    @Override
    public AiReply complete(AiRequest request) {
        Duration timeout = request.timeout().compareTo(properties.timeout()) < 0 ? request.timeout() : properties.timeout();
        if (timeout.isZero() || timeout.isNegative()) {
            throw new AiClientException("No time is left for the AI call");
        }
        String body = mapper.requestBody(properties.model(), properties.maxOutputTokens(), request);

        long start = System.nanoTime();
        AiReply reply = null;
        try {
            String responseBody = send(body, timeout);
            reply = mapper.reply(responseBody, properties.model());
            return reply;
        } finally {
            track(request, reply, start);
        }
    }

    private String send(String body, Duration timeout) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeout);
        try {
            return restClient.mutate().requestFactory(requestFactory).build()
                    .post()
                    .uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((httpRequest, response) -> {
                        int status = response.getStatusCode().value();
                        String responseBody = readLimited(response.getBody());
                        if (status != 200) {
                            throw apiError(status, response.getHeaders().getFirst("x-request-id"), responseBody);
                        }
                        return responseBody;
                    });
        } catch (AiClientException e) {
            throw e;
        } catch (ResourceAccessException e) {
            if (isTimeout(e)) {
                log.warn("OpenAI call timed out after {} ms", timeout.toMillis());
                throw new AiClientException("The AI provider did not respond in time", e);
            }
            log.warn("OpenAI could not be reached: {}", e.getClass().getSimpleName());
            throw new AiClientException("The AI provider could not be reached", e);
        } catch (RestClientException e) {
            log.warn("OpenAI call failed: {}", e.getClass().getSimpleName());
            throw new AiClientException("The AI provider could not be reached", e);
        }
    }

    private AiClientException apiError(int status, String requestId, String body) {
        log.warn("OpenAI API error: status={}, error={}, requestId={}", status, mapper.errorSummary(body),
                OpenAiMapper.safe(requestId));
        String message;
        if (status == 401 || status == 403) {
            message = "The AI provider rejected the API credentials";
        } else if (status == 429) {
            message = "The AI provider's rate limit or quota has been reached";
        } else if (status == 408 || status == 504) {
            message = "The AI provider did not respond in time";
        } else if (status >= 500) {
            message = "The AI provider is temporarily unavailable";
        } else if (status >= 400) {
            message = "The AI provider rejected the request";
        } else {
            message = "The AI provider returned an unexpected response";
        }
        return new AiClientException(message);
    }

    private static String readLimited(InputStream body) throws IOException {
        if (body == null) {
            return "";
        }
        byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
        if (bytes.length > MAX_RESPONSE_BYTES) {
            throw new AiClientException("The AI provider returned an invalid response");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static boolean isTimeout(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException
                    || cause instanceof TimeoutException) {
                return true;
            }
        }
        return false;
    }

    private void track(AiRequest request, AiReply reply, long startNanos) {
        long durationMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        AiUsage usage = reply == null ? null : reply.usage();
        usageTracker.record(new UsageRecord(
                clock.instant(),
                request.context(),
                request.operation(),
                PROVIDER,
                usage == null || usage.model() == null ? properties.model() : usage.model(),
                usage == null ? null : usage.inputTokens(),
                usage == null ? null : usage.cachedInputTokens(),
                usage == null ? null : usage.outputTokens(),
                durationMillis,
                reply != null));
    }

    /** https only, except plain http to a loopback address (local test servers). */
    static String checkedBaseUrl(String baseUrl) {
        URI uri;
        try {
            uri = URI.create(baseUrl.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("openai.base-url is not a valid URL");
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (host == null || uri.getRawUserInfo() != null) {
            throw new IllegalStateException("openai.base-url must be an absolute URL without credentials");
        }
        if ("https".equalsIgnoreCase(scheme)) {
            return uri.toString();
        }
        if ("http".equalsIgnoreCase(scheme) && isLoopback(host)) {
            return uri.toString();
        }
        throw new IllegalStateException("openai.base-url must use https");
    }

    private static boolean isLoopback(String host) {
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }
        String literal = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (!literal.matches("[0-9.]+|[0-9a-fA-F:]+")) {
            return false; // only IP literals: never resolve a name here
        }
        try {
            return InetAddress.getByName(literal).isLoopbackAddress();
        } catch (IOException e) {
            return false;
        }
    }
}
