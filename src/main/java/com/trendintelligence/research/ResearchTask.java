package com.trendintelligence.research;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One research objective and where it is in its lifecycle. Immutable: each transition returns a new
 * instance, so a task can be handed between threads and serialized without locking.
 *
 * @param completedAt set exactly when the status is terminal
 */
public record ResearchTask(String id, String objective, ResearchStatus status, Instant createdAt,
        Instant completedAt) {

    public ResearchTask {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(objective, "objective");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        if (status.terminal() != (completedAt != null)) {
            throw new IllegalArgumentException("completedAt must be set exactly when the task has finished");
        }
    }

    public static ResearchTask create(String objective, Instant now) {
        return new ResearchTask(UUID.randomUUID().toString(), objective, ResearchStatus.PENDING, now, null);
    }

    public ResearchTask start() {
        if (status != ResearchStatus.PENDING) {
            throw new IllegalStateException("Only a pending task can be started, this one is " + status);
        }
        return new ResearchTask(id, objective, ResearchStatus.RUNNING, createdAt, null);
    }

    public ResearchTask finish(ResearchStatus outcome, Instant now) {
        if (!outcome.terminal()) {
            throw new IllegalArgumentException("A task must finish in a terminal status, not " + outcome);
        }
        if (status != ResearchStatus.RUNNING) {
            throw new IllegalStateException("Only a running task can finish, this one is " + status);
        }
        return new ResearchTask(id, objective, outcome, createdAt, now);
    }
}
