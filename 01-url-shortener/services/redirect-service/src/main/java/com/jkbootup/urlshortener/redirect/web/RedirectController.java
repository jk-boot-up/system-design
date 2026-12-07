package com.jkbootup.urlshortener.redirect.web;

import com.jkbootup.urlshortener.redirect.clicks.ClickSink;
import com.jkbootup.urlshortener.redirect.resolve.LinkResolver;
import com.jkbootup.urlshortener.redirect.resolve.Resolution;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import java.time.Duration;

@RestController
class RedirectController {
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{3,32}");
    private final LinkResolver resolver;
    private final ClickSink clicks;

    RedirectController(LinkResolver resolver, ClickSink clicks) {
        this.clicks = clicks;
        this.resolver = resolver;
    }

    @GetMapping("/{key}")
    ResponseEntity<Void> redirect(@PathVariable String key, @RequestHeader(value = "User-Agent", required = false) String userAgent) {
        if (!KEY.matcher(key).matches()) return status(HttpStatus.NOT_FOUND, CacheControl.noStore());   // cannot exist: no cache, no database
        return switch (resolver.resolve(key)) {
            case Resolution.Found f when safe(f.target()) -> {
                // 302 is never cached by the browser, so every visit can be counted; 301 is the owner's explicit choice.
                clicks.record(key, userAgent);
                CacheControl cc = f.redirectCode() == 301 ? CacheControl.maxAge(Duration.ofDays(1)).cachePublic() : CacheControl.noStore();
                yield ResponseEntity.status(f.redirectCode()).header(HttpHeaders.LOCATION, f.target())
                        .header("Referrer-Policy", "no-referrer").cacheControl(cc).build();
            }
            case Resolution.Found f -> status(HttpStatus.NOT_FOUND, CacheControl.noStore());   // defence in depth: only http(s) is ever emitted
            case Resolution.Gone g -> status(HttpStatus.GONE, CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic());
            case Resolution.NotFound n -> status(HttpStatus.NOT_FOUND, CacheControl.noStore());
        };
    }

    private static ResponseEntity<Void> status(HttpStatus s, CacheControl cc) {
        return ResponseEntity.status(s).cacheControl(cc).build();
    }

    private static boolean safe(String target) {
        return target.startsWith("https://") || target.startsWith("http://");
    }
}
