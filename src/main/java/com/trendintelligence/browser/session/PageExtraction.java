package com.trendintelligence.browser.session;

/**
 * Visible text and basic metadata of the session's current page.
 *
 * @param description the page's meta description, or empty
 * @param language    the page's declared language (html lang attribute), or empty
 * @param truncated   true when the visible text was longer than the maximum and was cut
 */
public record PageExtraction(
        String title,
        String url,
        String description,
        String language,
        String content,
        boolean truncated) {
}
