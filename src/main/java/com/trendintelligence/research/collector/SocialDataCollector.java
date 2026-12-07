package com.trendintelligence.research.collector;

import com.trendintelligence.research.ResearchRequest;
import com.trendintelligence.research.SocialContent;

import java.util.List;

/**
 * A source of social content. Every Spring bean implementing this interface is registered in
 * {@link CollectorRegistry} and run by {@link com.trendintelligence.research.ResearchExecutor}.
 *
 * <p>Implementations must only access sources they are permitted to use, must respect the time
 * limit (the executor interrupts the thread when it runs out) and should return what they have
 * rather than everything the source offers. Their output is normalized and deduplicated afterwards,
 * so they do not need to clean text themselves.
 */
public interface SocialDataCollector {

    /** Unique, stable name of this collector: lower-case letters, digits, '_' or '-'. */
    String id();

    /** Platform the content comes from, lower-case (several collectors may share one). */
    String platform();

    /**
     * Collects content for the request.
     *
     * @throws CollectorException for expected failures; its message is reported to the caller
     */
    List<SocialContent> collect(ResearchRequest request);

    /** Whether this collector should run for the request; by default, when its platform is wanted. */
    default boolean supports(ResearchRequest request) {
        return request.includesPlatform(platform());
    }
}
