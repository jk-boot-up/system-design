package com.jkbootup.cache.node;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import com.jkbootup.cache.node.Membership.Message;

/** Membership messages as one line of text each, so that a person can read them with redis-cli or tcpdump. */
final class GossipCodec {
    private GossipCodec() {
    }

    static String encode(Message m) {
        return switch (m) {
            case Membership.Ping p -> "PING " + p.from().encode() + " " + p.sentAt() + " " + p.leaving() + " " + p.map().encode();
            case Membership.Pong p -> "PONG " + p.from().encode() + " " + p.echoOfSentAt() + " " + p.leaving() + " " + p.map().encode();
            case Membership.Propose p -> "PROPOSE " + p.from().encode() + " " + p.baseEpoch() + " " + p.map().encode();
            case Membership.Vote v -> "VOTE " + v.from().encode() + " " + v.epoch() + " " + v.granted() + " " + v.highestVoted();
        };
    }

    static Message decode(String s) {
        String[] f = s.split(" ");
        try {
            NodeInfo from = NodeInfo.decode(f[1]);
            return switch (f[0]) {
                case "PING" -> new Membership.Ping(from, Long.parseLong(f[2]), Boolean.parseBoolean(f[3]), ClusterMap.decode(f[4]));
                case "PONG" -> new Membership.Pong(from, Long.parseLong(f[2]), Boolean.parseBoolean(f[3]), ClusterMap.decode(f[4]));
                case "PROPOSE" -> new Membership.Propose(from, Long.parseLong(f[2]), ClusterMap.decode(f[3]));
                case "VOTE" -> new Membership.Vote(from, Long.parseLong(f[2]), Boolean.parseBoolean(f[3]), Long.parseLong(f[4]));
                default -> throw new IllegalArgumentException("unknown message " + f[0]);
            };
        } catch (ArrayIndexOutOfBoundsException e) {
            throw new IllegalArgumentException("bad cluster message", e);
        }
    }
}
