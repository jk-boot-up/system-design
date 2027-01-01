package com.jkbootup.exchange.gateway.store;

import com.jkbootup.exchange.gateway.core.PublicBook;
import com.jkbootup.exchange.gateway.wire.Events;
import com.jkbootup.exchange.gateway.wire.Wire;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The tables on a real PostgreSQL: each event counts once, whoever brings it and however often. */
@Tag("containers")
@Timeout(60)
class ProjectionIT {
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:18.7-alpine");
    private static JdbcTemplate jdbc;
    private static Projection projection;

    /** Account 1 sells 10 at 100.00; account 2 buys 4, then 10 (6 trade, 4 rest); account 2 cancels the rest. */
    private static final List<Wire.Event> STORY = List.of(
            Events.deposited(1, 1, 0, 100), Events.deposited(2, 2, Wire.CASH, 1_000_000),
            Events.accepted(3, 3, 1, 1, false, 10_000, 10, false), Events.level(4, 3, false, 10_000, 10, 1),
            Events.accepted(5, 4, 2, 1, true, 10_000, 4, false), Events.trade(6, 4, 4, 2, 0, 3, 1, 6, true, 10_000, 4), Events.level(7, 4, false, 10_000, 6, 1),
            Events.accepted(8, 5, 2, 2, true, 10_100, 10, false), Events.trade(9, 5, 5, 2, 4, 3, 1, 0, true, 10_000, 6), Events.level(10, 5, false, 10_000, 0, 0), Events.level(11, 5, true, 10_100, 4, 1),
            Events.of(12, 6, Wire.CANCELED, 5, 2, 2, 10_100, 4, 20, 0), Events.level(13, 6, true, 10_100, 0, 0));

    @BeforeAll
    static void start() {
        DB.start();
        DriverManagerDataSource ds = new DriverManagerDataSource(DB.getJdbcUrl() + (DB.getJdbcUrl().contains("?") ? "&" : "?") + "reWriteBatchedInserts=true", DB.getUsername(), DB.getPassword());
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE leadership (epoch int)");            // the engines are often faster and make their witness table first
        Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0").load().migrate();
        projection = new Projection(jdbc, new DataSourceTransactionManager(ds));
    }

    @AfterAll
    static void stop() {
        DB.stop();
    }

    @BeforeEach
    void empty() {
        jdbc.execute("TRUNCATE orders, trades, candles, book_levels, balances, market_state");
        jdbc.update("UPDATE feed_position SET next_event = 1");
    }

    private static void checkStory() {
        assertThat(projection.position()).isEqualTo(14);
        assertThat(projection.balances(1)).containsEntry(0, 90L).containsEntry(-1, 100_000L);
        assertThat(projection.balances(2)).containsEntry(0, 10L).containsEntry(-1, 900_000L);
        assertThat(projection.order(1, 3)).satisfies(o -> {
            assertThat(o.status()).isEqualTo("FILLED");
            assertThat(o.filled()).isEqualTo(10);
        });
        assertThat(projection.order(2, 5)).satisfies(o -> {
            assertThat(o.status()).isEqualTo("CANCELED");
            assertThat(o.quantity()).isEqualTo(10);
            assertThat(o.filled()).isEqualTo(6);
            assertThat(o.open()).isZero();
        });
        assertThat(projection.trades(0, Long.MAX_VALUE, 10)).extracting(Projection.TradeRow::quantity).containsExactly(6, 4);
        assertThat(projection.minutes(0, 10).stream().mapToLong(c -> c.volume()).sum()).isEqualTo(10);
        assertThat(projection.reservedCash(2)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM book_levels", Integer.class)).isZero();
    }

    @Test
    void oneLargeBatch() {
        assertThat(projection.apply(STORY)).isEqualTo(14);
        checkStory();
    }

    @Test
    void oneEventAtATimeGivesTheSameTables() {
        for (Wire.Event e : STORY) projection.apply(List.of(e));
        checkStory();
    }

    @Test
    void repeatedAndOverlappingBatchesCountOnce() {
        projection.apply(STORY.subList(0, 7));
        projection.apply(STORY.subList(0, 7));
        projection.apply(STORY.subList(3, 10));
        projection.apply(STORY);
        checkStory();
    }

    @Test
    void aGapIsNotAppliedAndTheWantedPlaceIsReturned() {
        assertThat(projection.apply(STORY.subList(4, 8))).isEqualTo(1);
        assertThat(projection.trades(0, Long.MAX_VALUE, 10)).isEmpty();
    }

    @Test
    void severalGatewaysWritingAtOnceDoTheWorkOnce() throws Exception {
        List<Thread> gateways = IntStream.range(0, 4).mapToObj(g -> Thread.ofPlatform().start(() -> {
            for (long next = 1; next < 14; ) next = projection.apply(STORY.subList((int) next - 1, Math.min(STORY.size(), (int) next - 1 + 1 + g)));
        })).toList();
        for (Thread t : gateways) t.join();
        checkStory();
    }

    @Test
    void aFailureInTheMiddleLeavesNothingBehind() {
        List<Wire.Event> broken = new java.util.ArrayList<>(STORY.subList(0, 7));
        broken.add(Events.of(8, 7, Wire.CANCELED, 3, 1, 1, 1, 4, 20, 1));
        broken.add(Events.accepted(9, 4, 2, 9, true, 1, 1, true));
        jdbc.update("INSERT INTO orders (id, account, client_order_id, symbol, side, price, quantity, open, status, created_at, updated_at) VALUES (4, 1, 1, 0, 1, 1, 1, 1, 'OPEN', now(), now())");
        assertThatThrownBy(() -> projection.apply(broken)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(projection.position()).isEqualTo(1);
        assertThat(projection.balances(1)).isEmpty();
    }

    @Test
    void aNewGatewayStartsWithTheBookOfTheSameMomentAsThePosition() {
        projection.apply(STORY.subList(0, 11));
        List<PublicBook> books = IntStream.range(0, 4).mapToObj(i -> new PublicBook(1)).toList();
        assertThat(projection.loadBooks(books)).isEqualTo(12);
        assertThat(books.getFirst().view(5).bids()).containsExactly(new PublicBook.Level(10_100, 4, 1));
        assertThat(books.getFirst().view(5).lastPrice()).isEqualTo(10_000);
    }
}
