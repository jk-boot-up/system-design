package com.jkbootup.editor.session;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.editor.bus.DocumentBus;
import com.jkbootup.editor.core.Admission;
import com.jkbootup.editor.core.Id;
import com.jkbootup.editor.core.Op;
import com.jkbootup.editor.core.Side;
import com.jkbootup.editor.core.Update;
import com.jkbootup.editor.session.DocumentSession.Command;
import com.jkbootup.editor.store.DocumentLoader;
import com.jkbootup.editor.store.Role;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One or two servers without network, threads or database: each test decides what happens in which order. */
class DocumentSessionTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MemoryStore store = new MemoryStore();
    private final UUID doc = store.document("ada", "hello");        // site 1, sequence number 1
    private final TestBus bus = new TestBus();
    private long now = 1_000_000;

    private static final class TestBus implements DocumentBus {
        final List<String> said = new ArrayList<>();

        @Override
        public void publish(UUID document, String message) {
            said.add(message);
        }

        @Override
        public void subscribe(UUID document) { }

        @Override
        public void unsubscribe(UUID document) { }

        @Override
        public void onMessage(BiConsumer<UUID, String> listener) { }
    }

    private static final class TestClient implements Client {
        final String id;
        final String user;
        final List<JsonNode> got = new ArrayList<>();
        int closed;

        TestClient(String id, String user) {
            this.id = id;
            this.user = user;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String user() {
            return user;
        }

        @Override
        public void send(String json) {
            got.add(JSON.readTree(json));
        }

        @Override
        public void close(int code, String reason) {
            closed = code;
        }

        List<JsonNode> of(String type) {
            return got.stream().filter(n -> n.path("type").asString().equals(type)).toList();
        }

        JsonNode last(String type) {
            return of(type).getLast();
        }

        int site() {
            return last("welcome").get("site").asInt();
        }

        List<Long> sequence() {
            return of("updates").stream().flatMap(u -> u.get("items").valueStream()).map(i -> i.get("seq").asLong()).toList();
        }
    }

    private DocumentSession session(String node, int snapshotEvery) {
        return new DocumentSession(doc, store, bus, new SessionSettings(node, snapshotEvery, 64, 5, 100, 30_000, 30_000, Admission.Limits.DEFAULT),
                new SimpleMeterRegistry(), () -> now, () -> { });
    }

    private TestClient join(DocumentSession s, String user, long seq, int site) {
        TestClient c = new TestClient(user + "-" + System.nanoTime(), user);
        s.step(List.of(new Command.Join(c, seq, site)));
        return c;
    }

    private static Update typed(int site, int counter, String text) {
        return Update.of(site, new Op.Insert(counter, counter == 0 ? new Id(1, 4) : new Id(site, counter - 1), Side.RIGHT, text));
    }

    @Test
    void aNewcomerGetsTheDocumentAndASite() {
        TestClient ada = join(session("one", 500), "ada", 0, 0);
        JsonNode w = ada.last("welcome");
        assertThat(w.get("seq").asLong()).isEqualTo(1);
        assertThat(w.get("site").asInt()).isEqualTo(2);
        assertThat(w.get("role").asString()).isEqualTo("owner");
        assertThat(w.at("/snapshot/blocks/0").toString()).isEqualTo("[1,1,0,0,0,\"hello\"]");
        assertThat(w.at("/snapshot/versions").toString()).isEqualTo("[1,5]");
    }

    @Test
    void theAuthorGetsAReceiptAndTheOthersTheText() {
        store.setRole(doc, "ben", Role.EDITOR);
        DocumentSession s = session("one", 500);
        TestClient ada = join(s, "ada", 0, 0);
        TestClient ben = join(s, "ben", 0, 0);
        s.step(List.of(new Command.Submit(ada, typed(ada.site(), 0, "!"))));
        assertThat(ada.last("updates").at("/items/0").toString()).isEqualTo("{\"seq\":2,\"site\":2,\"next\":1}");
        assertThat(ben.last("updates").at("/items/0").toString()).isEqualTo("{\"seq\":2,\"site\":2,\"ops\":[[1,0,1,4,\"!\"]]}");
        assertThat(s.text()).isEqualTo("hello!");
    }

    @Test
    void updatesThatWaitTogetherShareOneTransactionAndOneMessage() {
        DocumentSession s = session("one", 500);
        TestClient ada = join(s, "ada", 0, 0);
        TestClient tab = join(s, "ada", 0, 0);
        s.step(List.of(new Command.Submit(ada, typed(2, 0, "a")), new Command.Submit(tab, typed(3, 0, "b")), new Command.Submit(ada, typed(2, 1, "c"))));
        assertThat(ada.of("updates")).hasSize(1);
        assertThat(ada.sequence()).containsExactly(2L, 3L, 4L);
        assertThat(bus.said).filteredOn(m -> !m.contains("changed")).containsExactly("{\"node\":\"one\",\"head\":4}");
    }

    @Test
    void aResentUpdateIsConfirmedAndNotStoredAgain() {
        DocumentSession s = session("one", 500);
        TestClient ada = join(s, "ada", 0, 0);
        s.step(List.of(new Command.Submit(ada, typed(2, 0, "!"))));
        s.step(List.of(new Command.Submit(ada, typed(2, 0, "!"))));
        assertThat(ada.last("stored").toString()).isEqualTo("{\"type\":\"stored\",\"site\":2,\"next\":1}");
        assertThat(store.logLength(doc)).isEqualTo(2);
    }

    @Test
    void whenTheDatabaseFailsBeforeTheCommitTheClientSendsAgain() {
        DocumentSession s = session("one", 500);
        TestClient ada = join(s, "ada", 0, 0);
        store.failBeforeCommit = true;
        s.step(List.of(new Command.Submit(ada, typed(2, 0, "!"))));
        assertThat(ada.of("retry")).hasSize(1);
        assertThat(s.text()).isEqualTo("hello");
        store.failBeforeCommit = false;
        s.step(List.of(new Command.Submit(ada, typed(2, 0, "!"))));
        assertThat(s.text()).isEqualTo("hello!");
        assertThat(store.logLength(doc)).isEqualTo(2);
    }

    @Test
    void whenTheCommitHappenedButTheAnswerWasLostNothingIsStoredTwice() {
        DocumentSession s = session("one", 500);
        TestClient ada = join(s, "ada", 0, 0);
        store.failAfterCommit = true;
        s.step(List.of(new Command.Submit(ada, typed(2, 0, "!"))));
        assertThat(ada.of("retry")).hasSize(1);
        assertThat(s.text()).isEqualTo("hello");                // this server does not know yet
        store.failAfterCommit = false;
        s.step(List.of(new Command.Submit(ada, typed(2, 0, "!"))));
        assertThat(ada.of("stored")).hasSize(1);
        assertThat(ada.sequence()).containsExactly(2L);
        assertThat(s.text()).isEqualTo("hello!");
        assertThat(store.logLength(doc)).isEqualTo(2);
    }

    @Test
    void twoServersWithTheSameDocumentGiveTheirClientsTheSameSequence() {
        DocumentSession one = session("one", 500);
        DocumentSession two = session("two", 500);
        TestClient ada = join(one, "ada", 0, 0);
        TestClient tab = join(two, "ada", 0, 0);
        one.step(List.of(new Command.Submit(ada, typed(2, 0, "a"))));
        two.step(List.of(new Command.Submit(tab, typed(3, 0, "b"))));       // finds number 2 in the log before it stores number 3
        assertThat(tab.sequence()).containsExactly(2L, 3L);
        one.step(List.of(new Command.Heard(Wire.heard(bus.said.getLast()))));
        assertThat(ada.sequence()).containsExactly(2L, 3L);
        assertThat(one.text()).isEqualTo(two.text()).isEqualTo("helloab");
    }

    @Test
    void aLostMessageBetweenServersIsFoundByTheRegularLook() {
        DocumentSession one = session("one", 500);
        DocumentSession two = session("two", 500);
        TestClient ada = join(one, "ada", 0, 0);
        TestClient tab = join(two, "ada", 0, 0);
        one.step(List.of(new Command.Submit(ada, typed(2, 0, "a"))));
        assertThat(two.text()).isEqualTo("hello");
        two.step(List.of(new Command.Observed(store.heads(List.of(doc)).get(doc))));
        assertThat(tab.sequence()).containsExactly(2L);
    }

    @Test
    void aReturningClientGetsOnlyWhatItMissed() {
        DocumentSession s = session("one", 500);
        TestClient ada = join(s, "ada", 0, 0);
        for (int i = 0; i < 4; i++) s.step(List.of(new Command.Submit(ada, typed(2, i, "x"))));
        TestClient again = join(s, "ada", 3, 2);
        assertThat(again.site()).isEqualTo(2);                               // the same editor keeps its site
        assertThat(again.last("welcome").get("items").valueStream().map(i -> i.get("seq").asLong())).containsExactly(4L, 5L);
        s.step(List.of(new Command.Submit(ada, typed(2, 4, "x")), new Command.Submit(ada, typed(2, 5, "x")), new Command.Submit(ada, typed(2, 6, "x"))));
        assertThat(join(s, "ada", 2, 0).last("welcome").has("snapshot")).isTrue();       // six behind, and the limit here is five
        assertThat(join(s, "ada", 99, 0).last("welcome").has("snapshot")).isTrue();      // has seen more than exists: the database was restored
    }

    @Test
    void aSiteOfSomebodyElseCannotBeUsed() {
        store.setRole(doc, "eve", Role.EDITOR);
        DocumentSession s = session("one", 500);
        TestClient eve = join(s, "eve", 0, 1);                               // asks for the site of ada
        assertThat(eve.site()).isEqualTo(2);
        s.step(List.of(new Command.Submit(eve, typed(1, 5, "forged"))));
        assertThat(eve.last("error").get("code").asString()).isEqualTo("not-your-site");
        assertThat(s.text()).isEqualTo("hello");
    }

    @Test
    void rolesAreCheckedAtTheDoorAndWhileInside() {
        store.setRole(doc, "ben", Role.EDITOR);
        DocumentSession s = session("one", 500);
        assertThat(join(s, "eve", 0, 0).closed).isEqualTo(CloseCodes.NO_ACCESS);
        TestClient ben = join(s, "ben", 0, 0);
        store.setRole(doc, "ben", Role.VIEWER);
        s.step(List.of(new Command.Observed(store.heads(List.of(doc)).get(doc))));
        assertThat(ben.last("role").get("role").asString()).isEqualTo("viewer");
        s.step(List.of(new Command.Submit(ben, typed(2, 0, "x"))));
        assertThat(ben.last("error").get("code").asString()).isEqualTo("read-only");
        store.setRole(doc, "ben", null);
        s.step(List.of(new Command.Observed(store.heads(List.of(doc)).get(doc))));
        assertThat(ben.closed).isEqualTo(CloseCodes.NO_ACCESS);
    }

    @Test
    void aDeletedDocumentClosesItsEditors() {
        DocumentSession s = session("one", 500);
        TestClient ada = join(s, "ada", 0, 0);
        store.delete(doc);
        s.step(List.of(new Command.Submit(ada, typed(2, 0, "x"))));
        assertThat(ada.closed).isEqualTo(CloseCodes.GONE);
    }

    @Test
    void snapshotsCutTheLogAndADamagedOneIsReplacedByTheOneBefore() {
        DocumentSession s = session("one", 10);
        TestClient ada = join(s, "ada", 0, 0);
        for (int i = 0; i < 34; i++) s.step(List.of(new Command.Submit(ada, typed(2, i, "x"))));
        assertThat(store.snapshots(doc)).extracting(x -> x.seq()).containsExactly(30L, 20L);
        assertThat(store.logLength(doc)).isEqualTo(15);                      // 21 to 35
        store.damageNewestSnapshot(doc);
        DocumentLoader.Loaded l = DocumentLoader.load(store, doc);
        assertThat(l.damagedSnapshots()).isEqualTo(1);
        assertThat(l.seq()).isEqualTo(35);
        assertThat(l.replica().text()).isEqualTo(s.text());
    }

    @Test
    void aSnapshotThatFailsIsTriedAgainAndLosesNothing() {
        DocumentSession s = session("one", 10);
        TestClient ada = join(s, "ada", 0, 0);
        store.failSnapshots = true;
        for (int i = 0; i < 12; i++) s.step(List.of(new Command.Submit(ada, typed(2, i, "x"))));
        assertThat(store.snapshots(doc)).isEmpty();
        assertThat(ada.sequence()).hasSize(12);
        store.failSnapshots = false;
        s.step(List.of(new Command.Submit(ada, typed(2, 12, "x"))));
        assertThat(store.snapshots(doc)).hasSize(1);
        assertThat(DocumentLoader.load(store, doc).replica().text()).isEqualTo(s.text());
    }

    @Test
    void cursorsAreToldAtMostTenTimesASecondAndTheCursorsOfADeadServerFade() {
        DocumentSession s = session("one", 500);
        TestClient ada = join(s, "ada", 0, 0);
        now += 200;
        s.step(List.of());
        int before = ada.of("presence").size();
        for (int i = 0; i < 5; i++) {
            now += 10;
            s.step(List.of(new Command.Move(ada, new Id(1, i), new Id(1, i))));
        }
        assertThat(ada.of("presence")).hasSize(before);
        s.step(List.of(new Command.Heard(Wire.heard("{\"node\":\"two\",\"changed\":[{\"id\":\"two-7\",\"user\":\"ben\",\"anchor\":[1,2],\"head\":[1,2]}],\"gone\":[]}"))));
        now += 100;
        s.step(List.of());
        assertThat(ada.of("presence")).hasSize(before + 1);
        assertThat(ada.last("presence").get("changed").toString()).contains("[1,4]").contains("ben");
        now += 30_001;
        s.step(List.of());
        assertThat(ada.last("presence").get("gone").toString()).isEqualTo("[\"two-7\"]");
    }
}
