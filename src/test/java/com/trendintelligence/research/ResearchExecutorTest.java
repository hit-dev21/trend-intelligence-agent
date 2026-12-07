package com.trendintelligence.research;

import com.trendintelligence.research.collector.CollectorException;
import com.trendintelligence.research.collector.CollectorRegistry;
import com.trendintelligence.research.collector.SocialDataCollector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** Uses in-memory stub collectors only: nothing is contacted over the network. */
class ResearchExecutorTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final List<ResearchExecutor> executors = new ArrayList<>();

    @AfterEach
    void shutDown() {
        executors.forEach(ResearchExecutor::shutdown);
    }

    private ResearchExecutor executor(Duration timeout, int maxItemsPerCollector, SocialDataCollector... collectors) {
        ResearchExecutor executor = new ResearchExecutor(new CollectorRegistry(List.of(collectors)),
                new ContentNormalizer(), new ResearchProperties(timeout, maxItemsPerCollector),
                Clock.fixed(NOW, ZoneOffset.UTC));
        executors.add(executor);
        return executor;
    }

    private ResearchExecutor executor(SocialDataCollector... collectors) {
        return executor(Duration.ofSeconds(5), 100, collectors);
    }

    private static ResearchRequest request(int maxResults, String... platforms) {
        return new ResearchRequest("coffee trends", List.of("coffee"), Set.of(platforms), maxResults);
    }

    private static SocialContent item(String platform, String id) {
        return new SocialContent(platform, id, null, null, "caption " + id, null, null, null);
    }

    private static SourceReport source(ResearchResult result, String collectorId) {
        return result.sources().stream().filter(s -> s.collectorId().equals(collectorId)).findFirst().orElseThrow();
    }

    @Test
    void collectsFromEveryCollectorAndDeduplicatesAcrossThem() {
        ResearchResult result = executor(
                StubCollector.returning("alpha-api", "alpha", List.of(item("alpha", "a-1"), item("alpha", "a-2"))),
                StubCollector.returning("alpha-feed", "alpha", List.of(item("alpha", "a-1"), item("alpha", "a-3"))),
                StubCollector.returning("beta-api", "beta", List.of(item("beta", "a-1"))))
                .execute(request(50));

        assertThat(result.task().status()).isEqualTo(ResearchStatus.COMPLETED);
        assertThat(result.task().objective()).isEqualTo("coffee trends");
        assertThat(result.task().createdAt()).isEqualTo(NOW);
        assertThat(result.task().completedAt()).isEqualTo(NOW);
        assertThat(result.contents()).extracting(SocialContent::platform, SocialContent::contentId)
                .containsExactly(
                        tuple("alpha", "a-1"),
                        tuple("alpha", "a-2"),
                        tuple("alpha", "a-3"),
                        tuple("beta", "a-1"));
        assertThat(result.duplicatesRemoved()).isEqualTo(1);
        assertThat(result.truncated()).isFalse();
        assertThat(result.sources()).extracting(SourceReport::collectorId)
                .containsExactly("alpha-api", "alpha-feed", "beta-api");
        assertThat(result.sources()).allSatisfy(s -> assertThat(s.status()).isEqualTo(SourceReport.Status.SUCCESS));
        assertThat(source(result, "alpha-feed").itemsCollected()).isEqualTo(2);
    }

    @Test
    void failingCollectorsDoNotStopTheOthers() {
        StubCollector expected = new StubCollector("expected", "alpha", r -> {
            throw new CollectorException("The source is unavailable");
        });
        StubCollector unexpected = new StubCollector("unexpected", "alpha", r -> {
            throw new IllegalStateException("connection to internal-db:5432 failed, password=secret");
        });
        StubCollector working = StubCollector.returning("working", "beta", List.of(item("beta", "b-1")));

        ResearchResult result = executor(expected, unexpected, working).execute(request(50));

        assertThat(result.task().status()).isEqualTo(ResearchStatus.PARTIALLY_COMPLETED);
        assertThat(result.contents()).extracting(SocialContent::contentId).containsExactly("b-1");
        assertThat(source(result, "expected").status()).isEqualTo(SourceReport.Status.FAILED);
        assertThat(source(result, "expected").message()).isEqualTo("The source is unavailable");
        assertThat(source(result, "unexpected").status()).isEqualTo(SourceReport.Status.FAILED);
        assertThat(source(result, "unexpected").message()).isEqualTo("The collector failed unexpectedly")
                .doesNotContain("secret", "internal-db");
        assertThat(source(result, "working").status()).isEqualTo(SourceReport.Status.SUCCESS);
    }

    @Test
    void slowCollectorTimesOutWithoutHoldingUpTheResult() {
        StubCollector slow = new StubCollector("slow", "alpha", r -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return List.of(item("alpha", "late"));
        });
        StubCollector fast = StubCollector.returning("fast", "beta", List.of(item("beta", "b-1")));

        long start = System.nanoTime();
        ResearchResult result = executor(Duration.ofMillis(300), 100, slow, fast).execute(request(50));
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

        assertThat(elapsedMillis).isLessThan(5_000);
        assertThat(result.task().status()).isEqualTo(ResearchStatus.PARTIALLY_COMPLETED);
        assertThat(source(result, "slow").status()).isEqualTo(SourceReport.Status.TIMED_OUT);
        assertThat(result.contents()).extracting(SocialContent::contentId).containsExactly("b-1");
    }

    @Test
    void taskFailsWhenEveryCollectorFails() {
        StubCollector broken = new StubCollector("broken", "alpha", r -> {
            throw new CollectorException("Quota reached");
        });

        ResearchResult result = executor(broken).execute(request(50));

        assertThat(result.task().status()).isEqualTo(ResearchStatus.FAILED);
        assertThat(result.task().completedAt()).isEqualTo(NOW);
        assertThat(result.contents()).isEmpty();
        assertThat(result.sources()).hasSize(1);
    }

    @Test
    void onlyCollectorsForTheRequestedPlatformsRun() {
        StubCollector alpha = StubCollector.returning("alpha-api", "alpha", List.of(item("alpha", "a-1")));
        StubCollector beta = StubCollector.returning("beta-api", "beta", List.of(item("beta", "b-1")));

        ResearchResult result = executor(alpha, beta).execute(request(50, "beta"));

        assertThat(alpha.calls()).isZero();
        assertThat(beta.calls()).isEqualTo(1);
        assertThat(result.sources()).extracting(SourceReport::collectorId).containsExactly("beta-api");
        assertThat(result.task().status()).isEqualTo(ResearchStatus.COMPLETED);
    }

    @Test
    void taskFailsWhenNoCollectorMatches() {
        StubCollector alpha = StubCollector.returning("alpha-api", "alpha", List.of(item("alpha", "a-1")));

        ResearchResult result = executor(alpha).execute(request(50, "unknown"));

        assertThat(alpha.calls()).isZero();
        assertThat(result.task().status()).isEqualTo(ResearchStatus.FAILED);
        assertThat(result.sources()).isEmpty();
        assertThat(result.contents()).isEmpty();
    }

    @Test
    void resultIsCappedAtMaxResults() {
        List<SocialContent> many = IntStream.range(0, 10).mapToObj(i -> item("alpha", "a-" + i)).toList();

        ResearchResult result = executor(StubCollector.returning("alpha-api", "alpha", many)).execute(request(4));

        assertThat(result.contents()).extracting(SocialContent::contentId).containsExactly("a-0", "a-1", "a-2", "a-3");
        assertThat(result.truncated()).isTrue();
    }

    @Test
    void recordsBeyondThePerCollectorLimitAreIgnored() {
        List<SocialContent> many = IntStream.range(0, 5).mapToObj(i -> item("alpha", "a-" + i)).toList();

        ResearchResult result = executor(Duration.ofSeconds(5), 3, StubCollector.returning("alpha-api", "alpha", many))
                .execute(request(50));

        assertThat(result.contents()).hasSize(3);
        SourceReport report = result.sources().get(0);
        assertThat(report.status()).isEqualTo(SourceReport.Status.SUCCESS);
        assertThat(report.itemsCollected()).isEqualTo(5);
        assertThat(report.message()).isEqualTo("Only the first 3 records were used");
    }

    @Test
    void nullResultsAndInvalidRecordsAreHandled() {
        StubCollector returnsNull = new StubCollector("returns-null", "alpha", r -> null);
        StubCollector messy = StubCollector.returning("messy", "beta",
                Arrays.asList(item("beta", "b-1"), null, item("beta", " "), item(null, "x")));

        ResearchResult result = executor(returnsNull, messy).execute(request(50));

        assertThat(result.task().status()).isEqualTo(ResearchStatus.COMPLETED);
        assertThat(source(result, "returns-null").itemsCollected()).isZero();
        assertThat(result.contents()).extracting(SocialContent::contentId).containsExactly("b-1");
        assertThat(result.invalidRemoved()).isEqualTo(3);
    }

    @Test
    void collectorThatFailsWhileCheckingTheRequestIsReported() {
        SocialDataCollector badSupports = new SocialDataCollector() {
            @Override
            public String id() {
                return "bad-supports";
            }

            @Override
            public String platform() {
                return "alpha";
            }

            @Override
            public List<SocialContent> collect(ResearchRequest request) {
                return List.of();
            }

            @Override
            public boolean supports(ResearchRequest request) {
                throw new IllegalStateException("bug");
            }
        };
        StubCollector working = StubCollector.returning("working", "beta", List.of(item("beta", "b-1")));

        ResearchResult result = executor(badSupports, working).execute(request(50));

        assertThat(result.task().status()).isEqualTo(ResearchStatus.PARTIALLY_COMPLETED);
        assertThat(source(result, "bad-supports").status()).isEqualTo(SourceReport.Status.FAILED);
        assertThat(result.contents()).extracting(SocialContent::contentId).containsExactly("b-1");
    }
}
