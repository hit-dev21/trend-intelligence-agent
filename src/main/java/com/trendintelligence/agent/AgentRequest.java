package com.trendintelligence.agent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AgentRequest(
        @NotBlank(message = "objective is required")
        @Size(max = 2000, message = "objective must be at most 2000 characters")
        String objective) {
}
