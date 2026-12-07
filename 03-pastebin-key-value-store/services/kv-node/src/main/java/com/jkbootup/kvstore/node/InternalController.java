package com.jkbootup.kvstore.node;

import com.jkbootup.kvstore.core.Node;
import com.jkbootup.kvstore.core.PeerUnavailableException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Node-to-node API: this node's own replica data. Never exposed to clients; guarded by a shared token. */
@RestController
@RequestMapping("/internal/v1")
class InternalController {
    record HintRequest(String target, String key, VersionedDto version) {}

    private final Node node;
    private final byte[] token;

    InternalController(Node node, KvProperties props) {
        this.node = node;
        this.token = props.internalToken().getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/kv/{key}")
    ResponseEntity<List<VersionedDto>> get(@PathVariable String key, @RequestHeader(value = "X-Internal-Token", required = false) String t) {
        if (!authorised(t)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return ResponseEntity.ok(node.get(key).stream().map(VersionedDto::of).toList());
    }

    @PutMapping("/kv/{key}")
    ResponseEntity<Void> put(@PathVariable String key, @RequestBody VersionedDto v, @RequestHeader(value = "X-Internal-Token", required = false) String t) {
        if (!authorised(t)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        node.put(key, v.toVersioned());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/hints")
    ResponseEntity<Void> hint(@RequestBody HintRequest h, @RequestHeader(value = "X-Internal-Token", required = false) String t) throws PeerUnavailableException {
        if (!authorised(t)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        node.hint(h.target(), h.key(), h.version().toVersioned());
        return ResponseEntity.noContent().build();
    }

    private boolean authorised(String presented) {
        return presented != null && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), token);
    }
}
