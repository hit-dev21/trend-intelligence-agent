package com.trendintelligence.research;

import com.trendintelligence.research.collector.SocialDataCollector;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** Test collector whose behaviour is given as a function; counts its calls. */
public final class StubCollector implements SocialDataCollector {

    private final String id;
    private final String platform;
    private final Function<ResearchRequest, List<SocialContent>> behaviour;
    private final AtomicInteger calls = new AtomicInteger();

    public StubCollector(String id, String platform, Function<ResearchRequest, List<SocialContent>> behaviour) {
        this.id = id;
        this.platform = platform;
        this.behaviour = behaviour;
    }

    public static StubCollector returning(String id, String platform, List<SocialContent> items) {
        return new StubCollector(id, platform, request -> items);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String platform() {
        return platform;
    }

    @Override
    public List<SocialContent> collect(ResearchRequest request) {
        calls.incrementAndGet();
        return behaviour.apply(request);
    }

    public int calls() {
        return calls.get();
    }
}
