package com.trendintelligence.research;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Cleans collected content and removes duplicates.
 *
 * <p>Text: Unicode NFC, control characters and bidirectional-override characters removed (they can
 * hide or reorder text shown to people and to the AI), whitespace collapsed, lengths capped.
 *
 * <p>Identity: platform names are lower-cased; content ids are only trimmed, never case-folded or
 * cut, because many platforms use case-sensitive ids and a shortened id could collide with another.
 * A record whose platform or id is missing or invalid is dropped rather than guessed.
 *
 * <p>Duplicates: two records are the same content only when their {@link ContentKey} (platform plus
 * content id) is equal. The first occurrence is kept. Captions and URLs are never used to merge,
 * so unrelated posts with the same text or a shared link stay separate.
 */
@Component
public class ContentNormalizer {

    static final int MAX_CONTENT_ID_LENGTH = 256;
    static final int MAX_URL_LENGTH = 2_048;
    static final int MAX_AUTHOR_LENGTH = 200;
    static final int MAX_CAPTION_LENGTH = 5_000;

    private static final Pattern PLATFORM_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    /** Bidirectional embedding, override and isolate controls. */
    private static final Pattern BIDI_CONTROLS = Pattern.compile("[\\u202A-\\u202E\\u2066-\\u2069]");
    private static final Pattern LINE_SEPARATORS = Pattern.compile("\\r\\n|[\\r\\u0085\\u2028\\u2029]");
    private static final Pattern CONTROLS_EXCEPT_NEWLINE = Pattern.compile("[\\p{Cc}&&[^\\n]]");
    private static final Pattern ANY_CONTROL = Pattern.compile("\\p{Cc}");
    private static final Pattern HORIZONTAL_SPACE = Pattern.compile("\\h+");
    private static final Pattern ANY_SPACE = Pattern.compile("[\\h\\v]+");
    private static final Pattern SPACE_AROUND_NEWLINE = Pattern.compile(" ?\\n ?");
    private static final Pattern EXTRA_BLANK_LINES = Pattern.compile("\\n{3,}");

    /** Normalized, deduplicated content plus how many records were dropped and why. */
    public record NormalizationResult(List<SocialContent> contents, int invalidRemoved, int duplicatesRemoved) {

        public NormalizationResult {
            contents = List.copyOf(contents);
        }
    }

    /** Cleans one record; empty if it has no usable platform or content id. */
    public Optional<SocialContent> normalize(SocialContent raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String platform = normalizePlatform(raw.platform());
        String contentId = normalizeContentId(raw.contentId());
        if (platform == null || contentId == null) {
            return Optional.empty();
        }
        EngagementMetrics metrics = raw.engagement();
        return Optional.of(new SocialContent(
                platform,
                contentId,
                safeUrl(raw.url()),
                cleanSingleLine(raw.author(), MAX_AUTHOR_LENGTH),
                cleanMultiline(raw.caption(), MAX_CAPTION_LENGTH),
                raw.contentType(),
                raw.publishedAt(),
                new EngagementMetrics(
                        nonNegative(metrics.likes()),
                        nonNegative(metrics.comments()),
                        nonNegative(metrics.shares()),
                        nonNegative(metrics.views()))));
    }

    /** Normalizes every record, drops invalid ones and removes duplicates, keeping input order. */
    public NormalizationResult normalizeAll(Collection<SocialContent> raw) {
        Map<ContentKey, SocialContent> unique = new LinkedHashMap<>();
        int invalid = 0;
        int duplicates = 0;
        for (SocialContent item : raw) {
            Optional<SocialContent> normalized = normalize(item);
            if (normalized.isEmpty()) {
                invalid++;
            } else if (unique.putIfAbsent(normalized.get().key(), normalized.get()) != null) {
                duplicates++;
            }
        }
        return new NormalizationResult(new ArrayList<>(unique.values()), invalid, duplicates);
    }

    private static String normalizePlatform(String value) {
        String platform = cleanSingleLine(value, 64);
        if (platform == null) {
            return null;
        }
        platform = platform.toLowerCase(Locale.ROOT);
        return PLATFORM_PATTERN.matcher(platform).matches() ? platform : null;
    }

    private static String normalizeContentId(String value) {
        if (value == null) {
            return null;
        }
        String id = value.strip();
        if (id.isEmpty() || id.length() > MAX_CONTENT_ID_LENGTH
                || ANY_CONTROL.matcher(id).find() || BIDI_CONTROLS.matcher(id).find()) {
            return null;
        }
        return id;
    }

    /** Keeps only absolute http(s) URLs with a host and no embedded credentials. */
    private static String safeUrl(String value) {
        if (value == null) {
            return null;
        }
        String url = value.strip();
        if (url.isEmpty() || url.length() > MAX_URL_LENGTH) {
            return null;
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return null;
            }
            if (uri.getHost() == null || uri.getRawUserInfo() != null) {
                return null;
            }
            return uri.toString();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** One line of text: every run of whitespace (including line breaks) becomes one space. */
    static String cleanSingleLine(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String text = Normalizer.normalize(value, Normalizer.Form.NFC);
        text = BIDI_CONTROLS.matcher(text).replaceAll("");
        text = ANY_CONTROL.matcher(text).replaceAll(" ");
        text = ANY_SPACE.matcher(text).replaceAll(" ").strip();
        text = cut(text, maxLength).strip();
        return text.isEmpty() ? null : text;
    }

    /** Multi-line text: line breaks kept (at most one blank line in a row), other whitespace collapsed. */
    static String cleanMultiline(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String text = Normalizer.normalize(value, Normalizer.Form.NFC);
        text = LINE_SEPARATORS.matcher(text).replaceAll("\n");
        text = BIDI_CONTROLS.matcher(text).replaceAll("");
        text = CONTROLS_EXCEPT_NEWLINE.matcher(text).replaceAll(" ");
        text = HORIZONTAL_SPACE.matcher(text).replaceAll(" ");
        text = SPACE_AROUND_NEWLINE.matcher(text).replaceAll("\n");
        text = EXTRA_BLANK_LINES.matcher(text).replaceAll("\n\n").strip();
        text = cut(text, maxLength).strip();
        return text.isEmpty() ? null : text;
    }

    private static Long nonNegative(Long value) {
        return value == null || value < 0 ? null : value;
    }

    /** Cuts to at most maxLength chars without splitting a surrogate pair (e.g. an emoji). */
    private static String cut(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
        return value.substring(0, end);
    }
}
