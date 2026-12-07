package com.trendintelligence.browser.session;

import com.trendintelligence.browser.BrowserRequest;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Human-in-the-loop browser sessions. Every call except create needs the session's access token in
 * the X-Session-Token header (a header, not the URL, so it does not end up in access logs).
 * Responses are marked no-store because they can contain tokens, page content or screenshots.
 */
@RestController
@RequestMapping("/api/browser/sessions")
@ConditionalOnProperty(prefix = "browser.sessions", name = "enabled", havingValue = "true")
public class BrowserSessionController {

    static final String TOKEN_HEADER = "X-Session-Token";

    private final BrowserSessionManager manager;

    public BrowserSessionController(BrowserSessionManager manager) {
        this.manager = manager;
    }

    @PostMapping
    public ResponseEntity<CreatedSessionResponse> create(@Valid @RequestBody CreateSessionRequest request) {
        CreatedSessionResponse created = manager.create(request.url(), request.startWithHuman());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(created);
    }

    @GetMapping("/{sessionId}")
    public ResponseEntity<SessionView> status(@PathVariable String sessionId,
            @RequestHeader(name = TOKEN_HEADER, required = false) String token) {
        return noStore(manager.status(sessionId, token));
    }

    @PostMapping("/{sessionId}/navigate")
    public ResponseEntity<SessionView> navigate(@PathVariable String sessionId,
            @RequestHeader(name = TOKEN_HEADER, required = false) String token,
            @Valid @RequestBody BrowserRequest request) {
        return noStore(manager.navigate(sessionId, token, request.url()));
    }

    @PostMapping("/{sessionId}/handover")
    public ResponseEntity<SessionView> handOverToHuman(@PathVariable String sessionId,
            @RequestHeader(name = TOKEN_HEADER, required = false) String token) {
        return noStore(manager.handOverToHuman(sessionId, token));
    }

    @PostMapping("/{sessionId}/resume")
    public ResponseEntity<PageExtraction> resume(@PathVariable String sessionId,
            @RequestHeader(name = TOKEN_HEADER, required = false) String token) {
        return noStore(manager.resume(sessionId, token));
    }

    @PostMapping("/{sessionId}/extract")
    public ResponseEntity<PageExtraction> extract(@PathVariable String sessionId,
            @RequestHeader(name = TOKEN_HEADER, required = false) String token) {
        return noStore(manager.extract(sessionId, token));
    }

    /** No "produces" on purpose: errors must still be able to answer as JSON problem details. */
    @GetMapping("/{sessionId}/screenshot")
    public ResponseEntity<byte[]> screenshot(@PathVariable String sessionId,
            @RequestHeader(name = TOKEN_HEADER, required = false) String token) {
        byte[] png = manager.screenshot(sessionId, token);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(png);
    }

    @DeleteMapping("/{sessionId}")
    public ResponseEntity<SessionView> complete(@PathVariable String sessionId,
            @RequestHeader(name = TOKEN_HEADER, required = false) String token) {
        return noStore(manager.complete(sessionId, token));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
