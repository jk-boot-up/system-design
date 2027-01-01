package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.core.Reason;
import com.jkbootup.exchange.core.Rules;
import com.jkbootup.exchange.log.RecordFile;
import com.jkbootup.exchange.net.ExchangeClient;
import com.jkbootup.exchange.net.Hello;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.IntStream;

import static com.jkbootup.exchange.core.Rules.*;
import static com.jkbootup.exchange.ha.Cluster.ask;
import static com.jkbootup.exchange.ha.Cluster.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(90)
class FailoverTest {
    @TempDir Path dir;
    private Cluster x;

    @BeforeEach
    void open() throws IOException {
        x = new Cluster(dir);
    }

    @AfterEach
    void close() throws IOException {
        x.close();
    }

    private static Command buy(int client, int price) {
        return Command.order(1, client, 0, BUY, LIMIT, price, 1);
    }

    private long[] trade(Cluster.Member at, int from, int count) throws IOException {
        long[] ids = new long[count];
        if (from == 1) {
            try (ExchangeClient g = at.login(Hello.GATEWAY, 0, 0)) {
                Cluster.fund(g, 1);
                await("the money arrived", () -> at.node.committed() == 2);
            }
        }
        try (ExchangeClient c = at.login(Hello.ORDERS, 1, 0)) {
            Cluster.askAll(c, IntStream.range(0, count).mapToObj(i -> buy(from + i, 9_000 + i % 1_000)).toList(), e -> {
                assertThat(e.type).as(e.toString()).isEqualTo(Event.ACCEPTED);
                ids[e.clientOrderId - from] = e.orderId;
            });
        }
        return ids;
    }

    @Test
    void everyConfirmedOrderIsStillThereAfterTheStandbyTookOver() throws IOException {
        x.startBoth();
        long[] ids = trade(x.a, 1, 3_000);
        await("b followed", () -> x.b.node.lastSeq() == x.a.node.lastSeq());
        assertThat(x.b.node.checkpoint()).isEqualTo(x.a.node.checkpoint());
        x.a.kill();
        await("b leads", () -> x.b.leads());
        assertThat(x.b.node.epoch()).isEqualTo(2);
        try (ExchangeClient c = x.b.login(Hello.ORDERS, 1, 0)) {
            Cluster.askAll(c, IntStream.rangeClosed(1, ids.length).mapToObj(i -> buy(i, 9_000)).toList(), e -> {
                assertThat(e.reason).isEqualTo(Reason.DUPLICATE);
                assertThat(e.orderId).isEqualTo(ids[e.clientOrderId - 1]);
            });
            assertThat(ask(c, buy(99_999, 9_500)).type).isEqualTo(Event.ACCEPTED);
        }
    }

    @Test
    void theKilledNodeComesBackAsStandbyAndCatchesUp() throws IOException {
        x.startBoth();
        trade(x.a, 1, 1_500);
        x.a.kill();
        await("b leads", () -> x.b.leads());
        trade(x.b, 10_001, 1_500);
        x.a.start();
        await("a is in sync", () -> x.b.node.standbyInSync());
        await("same place", () -> x.a.node.lastSeq() == x.b.node.lastSeq());
        assertThat(x.a.node.role()).isEqualTo(ExchangeNode.Role.STANDBY);
        assertThat(x.a.node.checkpoint()).isEqualTo(x.b.node.checkpoint());
    }

    @Test
    void whenOnlyTheLineBreaksThePrimaryGoesOnAloneAndTheStandbyDoesNotTakeOver() throws Exception {
        x.startBoth();
        trade(x.a, 1, 10);
        x.toA.cut();
        try (ExchangeClient c = x.a.login(Hello.ORDERS, 1, 0)) {
            assertThat(ask(c, buy(500, 9_500)).type).as("answered after the witness allowed it").isEqualTo(Event.ACCEPTED);
        }
        assertThat(x.memory.seat).isEqualTo(new Witness.Seat(1, "a", false));
        Thread.sleep(1_500);
        assertThat(x.b.node.role()).isEqualTo(ExchangeNode.Role.STANDBY);
        x.toA.mend();
        await("in sync again", () -> x.a.node.standbyInSync());
        assertThat(x.memory.seat).isEqualTo(new Witness.Seat(1, "a", true));
    }

    @Test
    void withoutStandbyAndWithoutWitnessNobodyIsToldAnything() throws IOException {
        x.startBoth();
        trade(x.a, 1, 10);
        x.a.view.hidden = true;
        x.b.view.hidden = true;
        x.toA.cut();
        try (ExchangeClient c = new ExchangeClient("localhost", x.a.node.orderPort(), Cluster.SECRET, new Hello(Hello.ORDERS, 1, 0, 0), 8, 1_500)) {
            c.send(buy(600, 9_500));
            assertThatThrownBy(() -> c.read(new Event())).isInstanceOf(SocketTimeoutException.class);
            x.a.view.hidden = false;
            Event e = new Event();
            c.read(e);
            assertThat(e.type).isEqualTo(Event.ACCEPTED);
        }
    }

    /**
     * The dangerous case: the old primary still runs, but hears neither standby nor witness. The standby takes over. What the old one accepted into its own journal in
     * the meantime was never confirmed, and it must vanish when the node returns.
     */
    @Test
    void anIsolatedPrimaryConfirmsNothingAndForgetsItsUnconfirmedOrdersWhenItReturns() throws IOException {
        x.startBoth();
        trade(x.a, 1, 1_200);
        x.a.view.hidden = true;
        x.toA.cut();
        try (ExchangeClient c = new ExchangeClient("localhost", x.a.node.orderPort(), Cluster.SECRET, new Hello(Hello.ORDERS, 1, 0, 0), 8, 1_000)) {
            c.send(buy(7_000, 9_600));
            assertThatThrownBy(() -> c.read(new Event())).isInstanceOf(SocketTimeoutException.class);
        }
        await("b leads", () -> x.b.leads());
        assertThat(x.a.node.durable()).isGreaterThan(x.a.node.committed());
        x.a.view.hidden = false;
        await("a was told to stop", () -> x.a.stopped);
        x.a.kill();
        trade(x.b, 20_001, 5);
        x.toA.mend();
        x.a.start();
        await("a follows b", () -> x.b.node.standbyInSync());
        await("same place", () -> x.a.node.lastSeq() == x.b.node.lastSeq());
        x.b.kill();
        await("a leads again", () -> x.a.leads());
        try (ExchangeClient c = x.a.login(Hello.ORDERS, 1, 0)) {
            assertThat(ask(c, buy(7_000, 9_600)).type).as("the exchange never heard of it").isEqualTo(Event.ACCEPTED);
            assertThat(ask(c, buy(20_001, 9_600)).reason).isEqualTo(Reason.DUPLICATE);
        }
    }

    @Test
    void aStandbyThatMissesConfirmedOrdersDoesNotTakeOver() throws Exception {
        x.startBoth();
        trade(x.a, 1, 10);
        x.toA.cut();
        trade(x.a, 11, 10);
        x.a.kill();
        Thread.sleep(2_000);
        assertThat(x.b.node.role()).isEqualTo(ExchangeNode.Role.STANDBY);
        x.toA.mend();
        x.a.start();
        await("a leads again", () -> x.a.leads());
        assertThat(x.a.node.epoch()).isEqualTo(1);
        await("b caught up", () -> x.a.node.standbyInSync());
    }

    @Test
    void aLeaderWithANewDiskFollowsInsteadOfOpeningEmpty() throws IOException {
        x.startBoth();
        trade(x.a, 1, 50);
        long last = x.a.node.lastSeq();
        x.a.kill();
        try (var files = Files.walk(x.a.dir)) {
            for (Path p : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
        }
        x.a.start();
        await("b leads", () -> x.b.leads());
        await("a got the history back", () -> x.a.node.lastSeq() == last);
    }

    @Test
    void aStandbyThatDiffersStopsBeforeItCountsAsInSync() throws IOException {
        x.a.start();
        await("a leads", () -> x.a.leads());
        trade(x.a, 1, 2_000);
        Files.createDirectories(x.b.dir);
        Files.writeString(x.b.dir.resolve("member"), "b");
        try (RecordFile f = new RecordFile(x.b.dir.resolve("journal"), "journal", Command.BYTES, 1 << 20)) {
            ByteBuffer bytes = RecordFile.buffer(1_500 * Command.BYTES);
            for (int i = 1; i <= 1_500; i++) {
                Command c = Command.deposit(5, i, CASH, i);
                c.seq = i;
                c.epoch = 1;
                c.encode(bytes, (i - 1) * Command.BYTES, new Crc());
            }
            f.append(bytes.clear());
        }
        x.b.start();
        await("b stops", () -> x.b.stopped);
        assertThat(x.b.node.stoppedBecause()).contains("differs from the primary at command 1024");
        assertThat(x.memory.seat.inSync()).isFalse();
    }

    @Test
    void aStandbyWithOtherRulesIsNotAccepted() throws Exception {
        x.a.start();
        await("a leads", () -> x.a.leads());
        Rules r = Rules.STANDARD;
        x.b.rules = new Rules(r.instruments(), r.maxAccounts(), r.maxOpenOrders(), r.dedupWindow(), r.maxQuantity(), r.maxNotional(), 50, r.haltPercent(), r.haltWindowNanos());
        x.b.start();
        Thread.sleep(800);
        assertThat(x.a.node.standbyConnected()).isFalse();
        assertThat(x.memory.seat.inSync()).isFalse();
    }

    @Test
    void aRestartUsesTheSnapshotOfTheStandbyAndReplaysOnlyTheRest() throws IOException {
        x.startBoth();
        trade(x.a, 1, 3_500);                       // the test cluster takes a snapshot every 3,000 commands
        await("b followed", () -> x.b.node.lastSeq() == x.a.node.lastSeq());
        x.b.kill();
        x.b.start();
        await("b is back", () -> x.a.node.standbyInSync());
        assertThat(x.b.node.replayedCommands()).isLessThan(1_500);
        trade(x.a, 50_001, 600);
        await("b followed", () -> x.b.node.lastSeq() == x.a.node.lastSeq());
        assertThat(x.b.node.checkpoint()).isEqualTo(x.a.node.checkpoint());
    }

    @Test
    void aSnapshotOfThePrimaryByHandKeepsTheNumbersOfTheEvents() throws Exception {
        x.a.start();
        await("a leads", () -> x.a.leads());
        trade(x.a, 1, 700);
        x.a.node.snapshot().get();
        long events = x.a.node.visibleEvents();
        x.a.kill();
        x.a.start();
        await("a leads", () -> x.a.leads());
        assertThat(x.a.node.replayedCommands()).isZero();
        assertThat(x.a.node.visibleEvents()).isEqualTo(events);
        trade(x.a, 5_001, 10);
    }
}
