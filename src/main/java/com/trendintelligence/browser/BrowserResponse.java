package com.trendintelligence.browser;

/**
 * Information extracted from an inspected page.
 *
 * @param title      the document title
 * @param url        the final URL after redirects
 * @param statusCode HTTP status of the final document, or null if the browser reported none
 * @param content    visible text of the page, cut to the configured maximum length
 * @param truncated  true when the visible text was longer than the maximum and was cut
 */
public record BrowserResponse(
        String title,
        String url,
        Integer statusCode,
        String content,
        boolean truncated) {
}
