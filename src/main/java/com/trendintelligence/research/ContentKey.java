package com.trendintelligence.research;

/**
 * Stable identity of one piece of content: the platform plus that platform's own id for it.
 * Two records are the same content only if both parts are equal; captions and URLs are never used,
 * because unrelated posts can share them.
 */
public record ContentKey(String platform, String contentId) {
}
