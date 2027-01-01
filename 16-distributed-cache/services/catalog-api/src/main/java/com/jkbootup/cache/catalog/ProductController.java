package com.jkbootup.cache.catalog;

import com.jkbootup.cache.client.CacheClient;
import com.jkbootup.cache.client.LoadingCache;
import com.jkbootup.cache.client.Protection;
import com.jkbootup.cache.cluster.NodeInfo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class ProductController {
    record Change(@NotBlank @Size(max = 200) String name, @NotNull @PositiveOrZero Long priceCents) {
    }

    private final ProductService products;
    private final CacheClient client;
    private final LoadingCache cache;
    private final CatalogProperties properties;

    ProductController(ProductService products, CacheClient client, LoadingCache cache, CatalogProperties properties) {
        this.products = products;
        this.client = client;
        this.cache = cache;
        this.properties = properties;
    }

    /** The header X-Cache says where the answer came from. */
    @GetMapping("/products/{id}")
    ResponseEntity<byte[]> get(@PathVariable long id, @RequestParam(required = false) String protection) {
        if (id < 1) throw problem(HttpStatus.BAD_REQUEST, "A product id is a positive number.");
        if (protection != null && !properties.demoMode()) throw problem(HttpStatus.BAD_REQUEST, "The parameter protection only works in demo mode.");
        Protection p;
        try {
            p = protection == null ? Protection.FULL : Protection.named(protection);
        } catch (IllegalArgumentException e) {
            throw problem(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        ProductService.Read r = products.read(id, p);
        if (r.json() == null) {
            ErrorResponseException missing = problem(HttpStatus.NOT_FOUND, "There is no product " + id + ".");
            missing.getHeaders().set("X-Cache", r.source().name());
            throw missing;
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).header("X-Cache", r.source().name()).body(r.json());
    }

    @PutMapping("/products/{id}")
    Map<String, Object> put(@PathVariable long id, @RequestHeader(name = "X-Api-Key", defaultValue = "") String key, @Valid @RequestBody Change change) {
        if (!MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), properties.adminKey().getBytes(StandardCharsets.UTF_8)))
            throw problem(HttpStatus.UNAUTHORIZED, "Changing a product needs a valid X-Api-Key.");
        long version = products.update(id, change.name(), change.priceCents()).orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "There is no product " + id + "."));
        return Map.of("id", id, "version", version);
    }

    /** Which node owns the key of a product, and which one has the copy. */
    @GetMapping("/products/{id}/location")
    Map<String, Object> location(@PathVariable long id) {
        var map = client.map();
        String key = ProductService.key(id);
        NodeInfo owner = map.primary(key), copy = map.replica(key);
        if (owner == null) throw problem(HttpStatus.SERVICE_UNAVAILABLE, "No cluster map yet.");
        return Map.of("key", key, "epoch", map.epoch(), "owner", owner.id(), "copy", copy == null ? "" : copy.id());
    }

    @GetMapping("/stats")
    Map<String, Object> stats() {
        var c = cache.counters;
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("epoch", client.map().epoch());
        s.put("nodes", client.map().nodes().stream().map(NodeInfo::id).toList());
        s.put("near", c.near.sum());
        s.put("hits", c.hits.sum());
        s.put("loads", c.loads.sum());
        s.put("shared", c.shared.sum());
        s.put("waited", c.waited.sum());
        s.put("direct", c.direct.sum());
        s.put("earlyRefreshes", c.earlyRefreshes.sum());
        s.put("refusedStores", c.refusedStores.sum());
        s.put("rejectedLoads", c.rejectedLoads.sum());
        s.put("copyReads", client.replicaReads.sum());
        return s;
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> tooManyLoads(LoadingCache.LoadRejectedException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "1")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "The database has as many loads as it can take. Try again in a moment."));
    }

    private static ErrorResponseException problem(HttpStatus status, String detail) {
        return new ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), null);
    }
}
