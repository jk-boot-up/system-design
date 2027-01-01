package com.jkbootup.cache.cluster;

/**
 * A member of the cluster. The incarnation is new each time the process starts: a node that restarted has the same name and the same
 * place on the ring, but an empty memory, so the others must treat it as a new member and fill it again.
 */
public record NodeInfo(String id, String host, int port, long incarnation) implements Comparable<NodeInfo> {
    public NodeInfo {
        if (!id.matches("[A-Za-z0-9._-]{1,63}")) throw new IllegalArgumentException("bad node id: " + id);
        if (!host.matches("[A-Za-z0-9._-]{1,253}")) throw new IllegalArgumentException("bad host: " + host);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("bad port: " + port);
    }

    public String address() {
        return host + ":" + port;
    }

    public String encode() {
        return id + "@" + host + ":" + port + "#" + incarnation;
    }

    public static NodeInfo decode(String s) {
        int at = s.indexOf('@'), colon = s.lastIndexOf(':'), hash = s.lastIndexOf('#');
        if (at < 1 || colon < at || hash < colon) throw new IllegalArgumentException("bad node: " + s);
        return new NodeInfo(s.substring(0, at), s.substring(at + 1, colon), Integer.parseInt(s.substring(colon + 1, hash)),
                Long.parseLong(s.substring(hash + 1)));
    }

    @Override
    public int compareTo(NodeInfo o) {
        return id.compareTo(o.id);
    }
}
