package com.jkbootup.urlshortener.url.api;

import com.jkbootup.urlshortener.url.config.ShortenerProperties;
import com.jkbootup.urlshortener.url.link.CreateCommand;
import com.jkbootup.urlshortener.url.link.CreateResult;
import com.jkbootup.urlshortener.url.link.LinkService;
import com.jkbootup.urlshortener.url.link.StoredLink;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/links")
class LinkController {
    private final LinkService service;
    private final ShortenerProperties props;

    LinkController(LinkService service, ShortenerProperties props) {
        this.service = service;
        this.props = props;
    }

    @PostMapping
    ResponseEntity<LinkResponse> create(@RequestBody CreateLinkRequest body,
                                        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        if (body == null || body.target() == null) throw new com.jkbootup.urlshortener.url.link.InvalidUrlException("target is required");
        CreateResult result = service.create(new CreateCommand(body.target(), body.alias(), body.expiresAt(), body.redirectCode(), idempotencyKey));
        var response = toResponse(result.link(), result.deleteToken());
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .location(URI.create("/api/v1/links/" + result.link().key()))
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @GetMapping("/{key}")
    LinkResponse get(@PathVariable String key) {
        return toResponse(service.get(key), null);
    }

    @DeleteMapping("/{key}")
    ResponseEntity<Void> delete(@PathVariable String key, @RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7).strip() : null;
        service.delete(key, token);
        return ResponseEntity.noContent().build();
    }

    private LinkResponse toResponse(StoredLink l, String deleteToken) {
        return new LinkResponse(l.key(), props.baseUrl() + "/" + l.key(), l.target(), l.redirectCode(), l.createdAt(), l.expiresAt(), deleteToken);
    }
}
