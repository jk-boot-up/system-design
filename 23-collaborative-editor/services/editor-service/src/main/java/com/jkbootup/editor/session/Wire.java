package com.jkbootup.editor.session;

import com.jkbootup.editor.core.Id;
import com.jkbootup.editor.core.Op;
import com.jkbootup.editor.core.PresenceBoard;
import com.jkbootup.editor.core.Replica;
import com.jkbootup.editor.core.Side;
import com.jkbootup.editor.core.Update;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The JSON that travels between editor and server, and between servers. Operations are arrays, because they are sent for every key press:
 * <pre>
 * insert  [0 or 1 (left or right), counter, parent site, parent counter, "text"]
 * delete  [2, counter, site, start, length, site, start, length, …]
 * block   [0 or 1, site, start, parent site, parent counter, "text" or length of a tombstone]
 * </pre>
 */
public final class Wire {

    /** The client sent something that does not follow the protocol. */
    public static final class BadMessageException extends RuntimeException {
        public BadMessageException(String message) {
            super(message);
        }
    }

    public sealed interface FromClient {
        record Hello(String token, String document, long seq, int site) implements FromClient { }

        record Edit(Update update) implements FromClient { }

        record Move(Id anchor, Id head) implements FromClient { }

        record Ping() implements FromClient { }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Wire() { }

    // ---------- reading ----------

    public static FromClient parse(String message) {
        try {
            JsonNode n = JSON.readTree(message);
            return switch (n.path("type").asString("")) {
                case "hello" -> new FromClient.Hello(n.path("token").asString(""), n.path("doc").asString(""), n.path("seq").asLong(0), n.path("site").asInt(0));
                case "update" -> new FromClient.Edit(update(n));
                case "presence" -> new FromClient.Move(id(n.get("anchor")), id(n.get("head")));
                case "ping" -> new FromClient.Ping();
                default -> throw new BadMessageException("unknown type of message");
            };
        } catch (JacksonException e) {
            throw new BadMessageException("not JSON");
        }
    }

    public static Update update(JsonNode n) {
        int site = whole(n.get("site"), 1);
        JsonNode list = n.get("ops");
        if (list == null || !list.isArray() || list.isEmpty()) throw new BadMessageException("an update needs operations");
        List<Op> ops = new ArrayList<>(list.size());
        for (JsonNode o : list) ops.add(op(o));
        try {
            return new Update(site, ops);
        } catch (IllegalArgumentException e) {
            throw new BadMessageException(e.getMessage());
        }
    }

    private static Op op(JsonNode o) {
        int kind = whole(o.get(0), 0);
        int counter = whole(o.get(1), 0);
        if (kind == 2) {
            if (o.size() < 5 || (o.size() - 2) % 3 != 0) throw new BadMessageException("a delete needs ranges");
            List<Op.Range> ranges = new ArrayList<>((o.size() - 2) / 3);
            for (int i = 2; i < o.size(); i += 3) {
                Op.Range r = new Op.Range(whole(o.get(i), 1), whole(o.get(i + 1), 0), whole(o.get(i + 2), 1));
                if (r.end() < 0) throw new BadMessageException("a range is too long");
                ranges.add(r);
            }
            return new Op.Delete(counter, ranges);
        }
        JsonNode text = o.get(4);
        if (kind > 1 || o.size() != 5 || text == null || !text.isString() || text.asString().isEmpty()) throw new BadMessageException("not an operation");
        if (counter > Integer.MAX_VALUE - text.asString().length()) throw new BadMessageException("the counter is too high");
        return new Op.Insert(counter, new Id(whole(o.get(2), 0), whole(o.get(3), 0)), kind == 0 ? Side.LEFT : Side.RIGHT, text.asString());
    }

    private static int whole(JsonNode n, int least) {
        if (n == null || !n.isInt() || n.asInt() < least) throw new BadMessageException("expected a whole number from " + least);
        return n.asInt();
    }

    private static Id id(JsonNode n) {
        if (n == null || n.isNull()) return null;
        return new Id(whole(n.get(0), 0), whole(n.get(1), 0));
    }

    // ---------- writing ----------

    static String snapshot(Replica replica) {
        ObjectNode s = JSON.createObjectNode();
        ArrayNode versions = s.putArray("versions");
        replica.versions().forEach((site, next) -> versions.add(site).add(next));
        ArrayNode blocks = s.putArray("blocks");
        replica.doc().forEachBlock(b -> {
            ArrayNode a = blocks.addArray().add(b.side() == Side.LEFT ? 0 : 1).add(b.site()).add(b.start()).add(b.parent().site()).add(b.parent().counter());
            if (b.text() == null) a.add(b.length()); else a.add(b.text());
        });
        return s.toString();
    }

    /** What a new or returning editor gets first; {@code body} is either {@code "snapshot":…} or {@code "items":[…]}. */
    static String welcome(String you, String role, int site, long seq, String body, Collection<PresenceBoard.Presence> present) {
        ArrayNode people = JSON.createArrayNode();
        present.forEach(p -> people.add(presence(p)));
        return "{\"type\":\"welcome\",\"you\":\"" + you + "\",\"role\":\"" + role + "\",\"site\":" + site + ",\"seq\":" + seq + "," + body + ",\"present\":" + people + "}";
    }

    static String item(long seq, Update u) {
        ObjectNode n = JSON.createObjectNode().put("seq", seq).put("site", u.site());
        ArrayNode ops = n.putArray("ops");
        for (Op op : u.ops()) ops.add(op(op));
        return n.toString();
    }

    public static ArrayNode op(Op op) {
        ArrayNode a = JSON.createArrayNode();
        switch (op) {
            case Op.Insert in -> a.add(in.side() == Side.LEFT ? 0 : 1).add(in.counter()).add(in.parent().site()).add(in.parent().counter()).add(in.text());
            case Op.Delete del -> {
                a.add(2).add(del.counter());
                for (Op.Range r : del.ranges()) a.add(r.site()).add(r.start()).add(r.length());
            }
        }
        return a;
    }

    /** The sender has the text already; it only needs to know the sequence number and how much of its typing is safe. */
    static String receipt(long seq, Update u) {
        return "{\"seq\":" + seq + ",\"site\":" + u.site() + ",\"next\":" + u.next() + "}";
    }

    static String updates(List<String> items) {
        return "{\"type\":\"updates\",\"items\":[" + String.join(",", items) + "]}";
    }

    static String stored(int site, int next) {
        return "{\"type\":\"stored\",\"site\":" + site + ",\"next\":" + next + "}";
    }

    static String retry(int afterMillis) {
        return "{\"type\":\"retry\",\"afterMs\":" + afterMillis + "}";
    }

    static String role(String role) {
        return "{\"type\":\"role\",\"role\":\"" + role + "\"}";
    }

    static String pong(long seq) {
        return "{\"type\":\"pong\",\"seq\":" + seq + "}";
    }

    public static String error(String code, String detail) {
        return JSON.createObjectNode().put("type", "error").put("code", code).put("detail", detail).toString();
    }

    static String presence(PresenceBoard.Delta d) {
        return presence("presence", null, d);
    }

    // ---------- between servers ----------

    record Heard(String node, long head, PresenceBoard.Delta presence) { }

    static String busHead(String node, long seq) {
        return "{\"node\":\"" + node + "\",\"head\":" + seq + "}";
    }

    static String busPresence(String node, PresenceBoard.Delta d) {
        return presence(null, node, d);
    }

    static Heard heard(String message) {
        JsonNode n = JSON.readTree(message);
        List<PresenceBoard.Presence> changed = new ArrayList<>();
        for (JsonNode p : n.path("changed")) changed.add(new PresenceBoard.Presence(p.get("id").asString(), p.get("user").asString(), id(p.get("anchor")), id(p.get("head"))));
        List<String> gone = new ArrayList<>();
        for (JsonNode g : n.path("gone")) gone.add(g.asString());
        return new Heard(n.path("node").asString(""), n.path("head").asLong(0), new PresenceBoard.Delta(changed, gone));
    }

    private static String presence(String type, String node, PresenceBoard.Delta d) {
        ObjectNode n = JSON.createObjectNode();
        if (type != null) n.put("type", type);
        if (node != null) n.put("node", node);
        ArrayNode changed = n.putArray("changed");
        d.changed().forEach(p -> changed.add(presence(p)));
        ArrayNode gone = n.putArray("gone");
        d.gone().forEach(gone::add);
        return n.toString();
    }

    private static ObjectNode presence(PresenceBoard.Presence p) {
        ObjectNode n = JSON.createObjectNode().put("id", p.id()).put("user", p.user());
        put(n, "anchor", p.anchor());
        put(n, "head", p.head());
        return n;
    }

    private static void put(ObjectNode n, String name, Id id) {
        if (id == null) n.putNull(name);
        else n.putArray(name).add(id.site()).add(id.counter());
    }
}
