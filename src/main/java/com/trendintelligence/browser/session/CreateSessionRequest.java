package com.trendintelligence.browser.session;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * @param url          first page to open; must be on an approved site
 * @param waitForHuman true or absent: hand the session to the operator after the page opens;
 *                     false: stay under automation control
 */
public record CreateSessionRequest(
        @NotBlank(message = "url is required")
        @Size(max = 2048, message = "url must be at most 2048 characters")
        String url,
        Boolean waitForHuman) {

    public boolean startWithHuman() {
        return waitForHuman == null || waitForHuman;
    }
}
