package com.jkbootup.pastebin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Talks to any key-value node and fails over to the next one when a node is unreachable or cannot reach a quorum (503).
 * Starting points rotate so load spreads across the nodes; the nodes coordinate the replicas themselves.
 */
@Component
class HttpKvClient implements KvClient {
    private static final Logger log = LoggerFactory.getLogger(HttpKvClient.class);

    private final List<RestClient> nodes = new ArrayList<>();
    private final List<String> urls;
    private final AtomicInteger next = new AtomicInteger();

    HttpKvClient(PasteProperties props) {
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(props.kvTimeout());
        this.urls = props.kvNodes();
        for (String url : urls) nodes.add(RestClient.builder().baseUrl(url).requestFactory(factory).build());
    }

    @Override
    @SuppressWarnings("unchecked")
    public String put(String key, String value, long ttlSeconds, String context) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("value", value);
        if (context != null) body.put("context", context);
        if (ttlSeconds > 0) body.put("ttlSeconds", ttlSeconds);
        Map<String, Object> r = onAnyNode(c -> c.put().uri("/api/v1/kv/{key}", key).body(body).retrieve().body(Map.class));
        return (String) r.get("context");
    }

    @Override
    @SuppressWarnings("unchecked")
    public Optional<Entry> get(String key) {
        try {
            Map<String, Object> r = onAnyNode(c -> c.get().uri("/api/v1/kv/{key}", key).retrieve().body(Map.class));
            List<Map<String, Object>> versions = (List<Map<String, Object>>) r.get("versions");
            return Optional.of(new Entry(versions.stream().map(v -> (String) v.get("value")).toList(), (String) r.get("context")));
        } catch (NotFound e) {
            return Optional.empty();
        }
    }

    @Override
    public void delete(String key, String context) {
        onAnyNode(c -> {
            c.delete().uri(b -> b.path("/api/v1/kv/{key}").queryParamIfPresent("context", Optional.ofNullable(context)).build(key)).retrieve().toBodilessEntity();
            return Map.of();
        });
    }

    private static final class NotFound extends RuntimeException {
        NotFound() { super(null, null, false, false); }
    }

    private <T> T onAnyNode(Function<RestClient, T> call) {
        int start = Math.floorMod(next.getAndIncrement(), nodes.size());
        RuntimeException last = null;
        for (int i = 0; i < nodes.size(); i++) {
            int idx = (start + i) % nodes.size();
            try {
                return call.apply(nodes.get(idx));
            } catch (RestClientResponseException e) {
                HttpStatusCode s = e.getStatusCode();
                if (s.value() == 404) throw new NotFound();
                if (s.is4xxClientError()) throw e;                         // our request is wrong: another node will not help
                last = e;                                                  // 5xx (e.g. quorum not reached): try the next node
                log.warn("kv node {} answered {}", urls.get(idx), s.value());
            } catch (RuntimeException e) {
                last = e;                                                  // refused or timed out
                log.warn("kv node {} unreachable: {}", urls.get(idx), e.toString());
            }
        }
        throw new Unavailable("no key-value node could serve the request", last);
    }
}
