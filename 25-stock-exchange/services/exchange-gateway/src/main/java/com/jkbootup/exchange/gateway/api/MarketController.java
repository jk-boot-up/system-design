package com.jkbootup.exchange.gateway.api;

import com.jkbootup.exchange.gateway.core.Candle;
import com.jkbootup.exchange.gateway.core.Instruments;
import com.jkbootup.exchange.gateway.core.Money;
import com.jkbootup.exchange.gateway.core.PublicBook;
import com.jkbootup.exchange.gateway.store.Projection;
import com.jkbootup.exchange.gateway.wire.EngineGateway;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

/** What everybody may see, without a login: books, trades, candles, and a live stream. */
@RestController
@RequestMapping("/api/v1/market")
public class MarketController {
    private static final Map<String, Integer> SPANS = Map.of("1m", 60, "5m", 300, "1h", 3_600);
    private static final int MAX_STREAMS = 500;

    public record Level(String price, int quantity, int orders) {}
    public record Book(String symbol, long eventSeq, boolean halted, String lastPrice, List<Level> bids, List<Level> asks) {}
    public record Trade(long eventSeq, String price, int quantity, String takerSide, Instant at) {}
    public record Bar(Instant start, String open, String high, String low, String close, long volume, int trades) {}

    private final EngineGateway engine;
    private final Projection projection;
    private final Semaphore streams = new Semaphore(MAX_STREAMS);

    public MarketController(EngineGateway engine, Projection projection) {
        this.engine = engine;
        this.projection = projection;
    }

    @GetMapping
    List<Instruments.Instrument> instruments() {
        return Instruments.ALL;
    }

    @GetMapping("/{symbol}/book")
    Book book(@PathVariable String symbol, @RequestParam(defaultValue = "10") int depth) {
        return book(OrdersController.symbol(symbol), Math.clamp(depth, 1, 100));
    }

    private Book book(int symbol, int depth) {
        PublicBook.View v = engine.book(symbol, depth);
        return new Book(Instruments.symbol(symbol), v.event(), v.halted(), Money.text(v.lastPrice()), levels(v.bids()), levels(v.asks()));
    }

    private static List<Level> levels(List<PublicBook.Level> l) {
        return l.stream().map(x -> new Level(Money.text(x.price()), x.quantity(), x.orders())).toList();
    }

    @GetMapping("/{symbol}/trades")
    List<Trade> trades(@PathVariable String symbol, @RequestParam(defaultValue = "9223372036854775807") long before, @RequestParam(defaultValue = "50") int limit) {
        return projection.trades(OrdersController.symbol(symbol), before, Math.clamp(limit, 1, 500)).stream()
                .map(t -> new Trade(t.event(), Money.text(t.price()), t.quantity(), t.buy() ? "BUY" : "SELL", t.at().toInstant())).toList();
    }

    @GetMapping("/{symbol}/candles")
    List<Bar> candles(@PathVariable String symbol, @RequestParam(defaultValue = "1m") String interval, @RequestParam(defaultValue = "60") int count) {
        Integer span = SPANS.get(interval);
        if (span == null) throw OrdersController.bad("interval must be 1m, 5m or 1h.");
        int bars = Math.clamp(count, 1, 500);
        List<Candle> c = Candle.widen(projection.minutes(OrdersController.symbol(symbol), bars * span / 60), span);
        return c.subList(Math.max(0, c.size() - bars), c.size()).stream().map(x -> new Bar(Instant.ofEpochSecond(x.startSecond()), Money.text(x.open()), Money.text(x.high()),
                Money.text(x.low()), Money.text(x.close()), x.volume(), x.trades())).toList();
    }

    /**
     * Ten pictures a second at most, each with the newest book. A slow reader skips pictures and never causes a queue: nobody needs the book of two seconds ago.
     * Trades are different: each one counts, so the stream brings those since the last picture, up to the fifty that are kept.
     */
    @GetMapping(path = "/{symbol}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@PathVariable String symbol) {
        int id = OrdersController.symbol(symbol);
        if (!streams.tryAcquire()) throw new ApiException(503, "TOO_MANY_STREAMS", "All streams of this gateway are in use.");
        SseEmitter out = new SseEmitter(0L);
        Thread.ofVirtual().name("stream-" + symbol).start(() -> {
            long book = -1, trade = 0, quiet = 0;
            boolean halted = false;
            try {
                while (true) {
                    Book b = book(id, 10);
                    if (b.eventSeq() != book || b.halted() != halted) {
                        out.send(SseEmitter.event().name("book").id(String.valueOf(b.eventSeq())).data(b));
                        book = b.eventSeq();
                        halted = b.halted();
                        quiet = 0;
                    }
                    List<EngineGateway.PublicTrade> news = engine.tradesAfter(id, trade);
                    if (!news.isEmpty()) {
                        out.send(SseEmitter.event().name("trades").data(news.stream().map(t -> new Trade(t.event(), Money.text(t.price()), t.quantity(), t.buy() ? "BUY" : "SELL",
                                Instant.ofEpochMilli(t.atMillis()))).toList()));
                        trade = news.getLast().event();
                    }
                    if (++quiet % 100 == 0) out.send(SseEmitter.event().comment("still here"));     // finds readers that went away
                    Thread.sleep(100);
                }
            } catch (IOException | IllegalStateException e) {
                out.complete();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                streams.release();
            }
        });
        return out;
    }
}
