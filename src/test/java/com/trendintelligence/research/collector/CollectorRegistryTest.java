package com.trendintelligence.research.collector;

import com.trendintelligence.research.StubCollector;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CollectorRegistryTest {

    @Test
    void registersCollectorsInOrderAndFindsThemById() {
        StubCollector first = StubCollector.returning("first", "alpha", List.of());
        StubCollector second = StubCollector.returning("second", "beta", List.of());

        CollectorRegistry registry = new CollectorRegistry(List.of(first, second));

        assertThat(registry.all()).containsExactly(first, second);
        assertThat(registry.find("second")).containsSame(second);
        assertThat(registry.find("missing")).isEmpty();
        assertThat(registry.find(null)).isEmpty();
    }

    @Test
    void noCollectorsIsAllowed() {
        assertThat(new CollectorRegistry(List.of()).all()).isEmpty();
    }

    @Test
    void duplicateIdsFailAtStartup() {
        List<SocialDataCollector> collectors = List.of(
                StubCollector.returning("same", "alpha", List.of()),
                StubCollector.returning("same", "beta", List.of()));

        assertThatThrownBy(() -> new CollectorRegistry(collectors)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invalidIdsOrMissingPlatformsFailAtStartup() {
        for (String badId : new String[] {null, "", "Has Space", "UPPER", "-leading"}) {
            List<SocialDataCollector> collectors = List.of(StubCollector.returning(badId, "alpha", List.of()));
            assertThatThrownBy(() -> new CollectorRegistry(collectors)).as(String.valueOf(badId))
                    .isInstanceOf(IllegalStateException.class);
        }
        List<SocialDataCollector> noPlatform = List.of(StubCollector.returning("ok", " ", List.of()));
        assertThatThrownBy(() -> new CollectorRegistry(noPlatform)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void mockCollectorRegistersUnderItsOwnId() {
        CollectorRegistry registry = new CollectorRegistry(List.of(new MockSocialDataCollector()));

        assertThat(registry.find(MockSocialDataCollector.ID))
                .hasValueSatisfying(c -> assertThat(c.platform()).isEqualTo("mock"));
    }
}
