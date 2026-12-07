package com.trendintelligence.research;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** ResearchRequest validation and the ResearchTask lifecycle. */
class ResearchModelTest {

    private static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");

    @Test
    void requestIsTrimmedAndNormalized() {
        ResearchRequest request = new ResearchRequest("  coffee trends  ",
                Arrays.asList(" cold brew ", "", null, "cold brew", "matcha"), Set.of(" Mock "), 10);

        assertThat(request.objective()).isEqualTo("coffee trends");
        assertThat(request.keywords()).containsExactly("cold brew", "matcha");
        assertThat(request.platforms()).containsExactly("mock");
        assertThat(request.includesPlatform("MOCK")).isTrue();
        assertThat(request.includesPlatform("other")).isFalse();
    }

    @Test
    void noPlatformFilterIncludesEveryPlatform() {
        ResearchRequest request = new ResearchRequest("x", null, null, 1);

        assertThat(request.keywords()).isEmpty();
        assertThat(request.includesPlatform("anything")).isTrue();
    }

    @Test
    void invalidRequestsAreRejected() {
        assertThatThrownBy(() -> new ResearchRequest(" ", List.of(), Set.of(), 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResearchRequest("x".repeat(ResearchRequest.MAX_OBJECTIVE_LENGTH + 1),
                List.of(), Set.of(), 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResearchRequest("x",
                Collections.nCopies(1, "k".repeat(ResearchRequest.MAX_KEYWORD_LENGTH + 1)), Set.of(), 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResearchRequest("x",
                IntStream.rangeClosed(0, ResearchRequest.MAX_KEYWORDS).mapToObj(i -> "k" + i).toList(),
                Set.of(), 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResearchRequest("x", List.of(), Set.of(), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResearchRequest("x", List.of(), Set.of(), ResearchRequest.MAX_RESULTS_LIMIT + 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void taskMovesFromPendingToRunningToFinished() {
        ResearchTask task = ResearchTask.create("objective", T0);
        assertThat(task.id()).isNotBlank();
        assertThat(task.status()).isEqualTo(ResearchStatus.PENDING);
        assertThat(task.completedAt()).isNull();

        ResearchTask running = task.start();
        ResearchTask finished = running.finish(ResearchStatus.COMPLETED, T0.plusSeconds(5));

        assertThat(running.status()).isEqualTo(ResearchStatus.RUNNING);
        assertThat(finished.id()).isEqualTo(task.id());
        assertThat(finished.createdAt()).isEqualTo(T0);
        assertThat(finished.completedAt()).isEqualTo(T0.plusSeconds(5));
    }

    @Test
    void invalidTaskTransitionsAreRejected() {
        ResearchTask pending = ResearchTask.create("objective", T0);
        ResearchTask running = pending.start();

        assertThatThrownBy(() -> pending.finish(ResearchStatus.COMPLETED, T0)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(running::start).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> running.finish(ResearchStatus.RUNNING, T0)).isInstanceOf(IllegalArgumentException.class);
        ResearchTask done = running.finish(ResearchStatus.FAILED, T0);
        assertThatThrownBy(() -> done.finish(ResearchStatus.COMPLETED, T0)).isInstanceOf(IllegalStateException.class);
    }
}
