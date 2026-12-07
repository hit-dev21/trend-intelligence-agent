package com.trendintelligence.research;

import com.trendintelligence.research.collector.CollectorException;
import com.trendintelligence.research.collector.CollectorRegistry;
import com.trendintelligence.research.collector.SocialDataCollector;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs one research task: asks every matching collector in parallel, then normalizes and
 * deduplicates what they return.
 *
 * <p>A collector that throws, times out or misbehaves only affects its own {@link SourceReport};
 * the task still returns what the others found. Messages in the reports are safe to show: expected
 * failures use the collector's {@link CollectorException} message, anything else a generic text
 * (details go to the log only).
 */
@Service
public class ResearchExecutor {

    private static final Logger log = LoggerFactory.getLogger(ResearchExecutor.class);

    private final CollectorRegistry registry;
    private final ContentNormalizer normalizer;
    private final ResearchProperties properties;
    private final Clock clock;

    /** One virtual thread per collector run, so a time limit can be enforced without blocking a pool. */
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    public ResearchExecutor(CollectorRegistry registry, ContentNormalizer normalizer, ResearchProperties properties) {
        this(registry, normalizer, properties, Clock.systemUTC());
    }

    ResearchExecutor(CollectorRegistry registry, ContentNormalizer normalizer, ResearchProperties properties,
            Clock clock) {
        this.registry = registry;
        this.normalizer = normalizer;
        this.properties = properties;
        this.clock = clock;
    }

    public ResearchResult execute(ResearchRequest request) {
        Objects.requireNonNull(request, "request");
        ResearchTask task = ResearchTask.create(request.objective(), clock.instant()).start();
        long startNanos = System.nanoTime();
        long deadlineNanos = startNanos + properties.collectorTimeout().toNanos();

        List<SourceReport> sources = new ArrayList<>();
        List<SocialDataCollector> selected = new ArrayList<>();
        for (SocialDataCollector collector : registry.all()) {
            try {
                if (collector.supports(request)) {
                    selected.add(collector);
                }
            } catch (RuntimeException e) {
                log.error("Collector {} failed while checking the request", collector.id(), e);
                sources.add(failure(collector, SourceReport.Status.FAILED, "The collector failed unexpectedly", 0));
            }
        }

        List<Future<Attempt>> futures = new ArrayList<>();
        for (SocialDataCollector collector : selected) {
            futures.add(executor.submit(() -> attempt(collector, request)));
        }

        List<SocialContent> collected = new ArrayList<>();
        boolean interrupted = false;
        for (int i = 0; i < selected.size(); i++) {
            SocialDataCollector collector = selected.get(i);
            Future<Attempt> future = futures.get(i);
            if (interrupted) {
                future.cancel(true);
                sources.add(failure(collector, SourceReport.Status.FAILED, "The research was interrupted",
                        elapsedMillis(startNanos)));
                continue;
            }
            try {
                Attempt attempt = future.get(Math.max(0, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
                sources.add(report(collector, attempt));
                collected.addAll(attempt.items());
            } catch (TimeoutException e) {
                future.cancel(true);
                sources.add(failure(collector, SourceReport.Status.TIMED_OUT, "The collector did not finish within "
                        + properties.collectorTimeout().toMillis() + " ms", elapsedMillis(startNanos)));
            } catch (InterruptedException e) {
                interrupted = true;
                future.cancel(true);
                Thread.currentThread().interrupt();
                sources.add(failure(collector, SourceReport.Status.FAILED, "The research was interrupted",
                        elapsedMillis(startNanos)));
            } catch (ExecutionException e) {
                // attempt() catches RuntimeExceptions, so this is an Error such as StackOverflowError.
                log.error("Collector {} failed unexpectedly", collector.id(), e.getCause());
                sources.add(failure(collector, SourceReport.Status.FAILED, "The collector failed unexpectedly",
                        elapsedMillis(startNanos)));
            }
        }

        ContentNormalizer.NormalizationResult normalized = normalizer.normalizeAll(collected);
        List<SocialContent> contents = normalized.contents();
        boolean truncated = contents.size() > request.maxResults();
        if (truncated) {
            contents = contents.subList(0, request.maxResults());
        }

        long successes = sources.stream().filter(s -> s.status() == SourceReport.Status.SUCCESS).count();
        ResearchStatus outcome = successes == 0 ? ResearchStatus.FAILED
                : successes == sources.size() ? ResearchStatus.COMPLETED
                : ResearchStatus.PARTIALLY_COMPLETED;
        ResearchTask finished = task.finish(outcome, clock.instant());
        log.info("Research task {} finished {}: {} records from {} of {} collectors", finished.id(), outcome,
                contents.size(), successes, sources.size());
        return new ResearchResult(finished, contents, sources, normalized.invalidRemoved(),
                normalized.duplicatesRemoved(), truncated);
    }

    /** Runs one collector on its own thread; never throws a RuntimeException. */
    private Attempt attempt(SocialDataCollector collector, ResearchRequest request) {
        long start = System.nanoTime();
        try {
            List<SocialContent> items = collector.collect(request);
            if (items == null) {
                items = List.of();
            }
            int returned = items.size();
            int limit = properties.maxItemsPerCollector();
            // ArrayList, not List.copyOf: null entries are allowed here and dropped by the normalizer.
            List<SocialContent> kept = new ArrayList<>(returned > limit ? items.subList(0, limit) : items);
            return new Attempt(kept, returned, returned > limit, null, elapsedMillis(start));
        } catch (RuntimeException e) {
            return new Attempt(List.of(), 0, false, e, elapsedMillis(start));
        }
    }

    private SourceReport report(SocialDataCollector collector, Attempt attempt) {
        if (attempt.error() == null) {
            String message = attempt.limited()
                    ? "Only the first " + properties.maxItemsPerCollector() + " records were used"
                    : null;
            return new SourceReport(collector.id(), collector.platform(), SourceReport.Status.SUCCESS,
                    attempt.returned(), message, attempt.durationMillis());
        }
        String message;
        if (attempt.error() instanceof CollectorException expected && expected.getMessage() != null) {
            log.warn("Collector {} failed: {}", collector.id(), expected.getMessage());
            message = expected.getMessage();
        } else {
            // Unexpected errors may carry internal details: log them, report only that it failed.
            log.error("Collector {} failed unexpectedly", collector.id(), attempt.error());
            message = "The collector failed unexpectedly";
        }
        return failure(collector, SourceReport.Status.FAILED, message, attempt.durationMillis());
    }

    private static SourceReport failure(SocialDataCollector collector, SourceReport.Status status, String message,
            long durationMillis) {
        return new SourceReport(collector.id(), collector.platform(), status, 0, message, durationMillis);
    }

    private static long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private record Attempt(List<SocialContent> items, int returned, boolean limited, RuntimeException error,
            long durationMillis) {
    }
}
