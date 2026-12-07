package com.jkbootup.kvstore.node;

import com.jkbootup.kvstore.core.Coordinator;
import com.jkbootup.kvstore.core.HashRing;
import com.jkbootup.kvstore.core.Node;
import com.jkbootup.kvstore.core.Peer;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration
class NodeConfig {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    Node node(KvProperties p, Clock clock) {
        return new Node(p.nodeId(), clock::millis, p.hintCapacity());
    }

    @Bean
    Map<String, Peer> peers(KvProperties p, Node self, ObjectMapper json) {
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(300)).build();
        Map<String, Peer> peers = new HashMap<>();
        p.peers().forEach((id, url) -> peers.put(id, id.equals(p.nodeId()) ? self : new HttpPeer(id, url, client, json, p.timeout(), p.internalToken())));
        return peers;
    }

    @Bean(destroyMethod = "close")
    Coordinator coordinator(KvProperties p, Map<String, Peer> peers, Clock clock) {
        var config = new Coordinator.Config(p.n(), p.r(), p.w(), p.standIns(), p.sloppyQuorum(), p.timeout());
        return new Coordinator(p.nodeId(), new HashRing(p.peers().keySet(), p.virtualNodes()), peers, config, clock::millis);
    }
}
