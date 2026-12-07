package com.trendintelligence.research.collector;

import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The fixed set of collectors: every {@link SocialDataCollector} bean, collected once at start-up.
 * Ids must be valid and unique, so results can always be traced back to one collector.
 */
@Component
public class CollectorRegistry {

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    private final Map<String, SocialDataCollector> collectorsById;

    public CollectorRegistry(List<SocialDataCollector> collectors) {
        Map<String, SocialDataCollector> byId = new LinkedHashMap<>();
        for (SocialDataCollector collector : collectors) {
            String id = collector.id();
            if (id == null || !ID_PATTERN.matcher(id).matches()) {
                throw new IllegalStateException("Invalid collector id: " + id);
            }
            if (collector.platform() == null || collector.platform().isBlank()) {
                throw new IllegalStateException("Collector " + id + " has no platform");
            }
            if (byId.putIfAbsent(id, collector) != null) {
                throw new IllegalStateException("Two collectors are registered with the id " + id);
            }
        }
        this.collectorsById = Collections.unmodifiableMap(byId);
    }

    /** Every registered collector, in registration order. */
    public List<SocialDataCollector> all() {
        return List.copyOf(collectorsById.values());
    }

    public Optional<SocialDataCollector> find(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(collectorsById.get(id));
    }
}
