package com.jkbootup.exchange.gateway.api;

import com.jkbootup.exchange.gateway.core.Instruments;
import com.jkbootup.exchange.gateway.core.Money;
import com.jkbootup.exchange.gateway.store.Projection;
import com.jkbootup.exchange.gateway.store.Projector;
import com.jkbootup.exchange.gateway.wire.Answers;
import com.jkbootup.exchange.gateway.wire.EngineGateway;
import com.jkbootup.exchange.gateway.wire.Wire;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Orders and holdings of the member who calls. */
@RestController
@RequestMapping("/api/v1")
public class OrdersController {
    /** @param price text such as "101.25"; left out for a market order */
    public record NewOrder(Integer clientOrderId, String symbol, String side, String type, String price, Integer quantity) {}
    public record Change(Integer clientOrderId, String price, Integer quantity) {}
    public record Fill(String price, int quantity) {}

    /** @param eventSeq give it as {@code minSeq} to a later GET, and that GET will know about this answer */
    public record Placed(long orderId, String status, int quantity, int filled, int open, String averagePrice, String reason, List<Fill> fills, boolean repeated, Long eventSeq) {}
    public record Order(long orderId, int clientOrderId, String symbol, String side, String price, int quantity, int filled, int open, String averagePrice, String status, String reason,
                        Instant createdAt, Instant updatedAt) {}
    public record Holdings(int account, String cash, String reserved, String available, Map<String, Long> shares) {}

    private final EngineGateway engine;
    private final Projection projection;
    private final Projector projector;
    private final Auth auth;

    public OrdersController(EngineGateway engine, Projection projection, Projector projector, Auth auth) {
        this.engine = engine;
        this.projection = projection;
        this.projector = projector;
        this.auth = auth;
    }

    @PostMapping("/orders")
    ResponseEntity<Placed> place(@RequestHeader(value = "Authorization", required = false) String token, @RequestBody NewOrder o) {
        int account = auth.member(token).account();
        int client = clientOrderId(o.clientOrderId());
        int symbol = symbol(o.symbol());
        boolean buy = side(o.side());
        Wire.Kind kind = kind(o.type());
        if (kind == Wire.Kind.MARKET && o.price() != null) throw bad("A market order has no price.");
        int price = kind == Wire.Kind.MARKET ? 0 : price(o.price());
        Answers.Outcome a = engine.ask(new Wire.Command(Wire.NEW, account, client, symbol, buy, kind, price, quantity(o.quantity()), 0, 0));
        Wire.Event first = a.first();
        if (first.type() == Wire.REJECTED) {
            if (first.repeated() && first.orderId() > 0) return ResponseEntity.ok(known(account, first.orderId(), a.lastSeq()));
            throw refused(first);
        }
        return ResponseEntity.status(201).body(placed(first.orderId(), first.quantity(), a));
    }

    @PutMapping("/orders/{id}")
    Placed change(@RequestHeader(value = "Authorization", required = false) String token, @PathVariable long id, @RequestBody Change o) {
        int account = auth.member(token).account();
        Answers.Outcome a = engine.ask(new Wire.Command(Wire.REPLACE, account, clientOrderId(o.clientOrderId()), 0, true, null, price(o.price()), quantity(o.quantity()), id, 0));
        Wire.Event first = a.first();
        if (first.type() == Wire.REJECTED) {
            if (first.repeated() && first.orderId() > 0) return known(account, first.orderId(), a.lastSeq());
            throw refused(first);
        }
        return placed(id, first.quantity(), a);
    }

    /** Safe to repeat: the second time the order is unknown to the engine, and the answer comes from the history. */
    @DeleteMapping("/orders/{id}")
    Placed cancel(@RequestHeader(value = "Authorization", required = false) String token, @PathVariable long id) {
        int account = auth.member(token).account();
        Answers.Outcome a = engine.ask(new Wire.Command(Wire.CANCEL, account, 0, 0, true, null, 0, 0, id, 0));
        if (a.first().type() == Wire.REJECTED) return known(account, id, a.lastSeq());
        return new Placed(id, "CANCELED", a.first().quantity(), 0, 0, null, "BY_OWNER", List.of(), false, a.lastSeq());
    }

    @GetMapping("/orders/{id}")
    Order one(@RequestHeader(value = "Authorization", required = false) String token, @PathVariable long id, @RequestParam(defaultValue = "0") long minSeq) {
        int account = auth.member(token).account();
        upTo(minSeq);
        Projection.OrderRow r = projection.order(account, id);
        if (r == null) throw new ApiException(404, "UNKNOWN_ORDER", "There is no such order.");
        return view(r);
    }

    @GetMapping("/orders")
    List<Order> list(@RequestHeader(value = "Authorization", required = false) String token, @RequestParam(defaultValue = "false") boolean open,
                     @RequestParam(defaultValue = "9223372036854775807") long before, @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") long minSeq) {
        int account = auth.member(token).account();
        upTo(minSeq);
        return projection.orders(account, open, before, Math.clamp(limit, 1, 200)).stream().map(OrdersController::view).toList();
    }

    @GetMapping("/account")
    Holdings account(@RequestHeader(value = "Authorization", required = false) String token, @RequestParam(defaultValue = "0") long minSeq) {
        int account = auth.member(token).account();
        upTo(minSeq);
        Map<Integer, Long> b = projection.balances(account);
        long cash = b.getOrDefault(Wire.CASH, 0L), reserved = projection.reservedCash(account);
        Map<String, Long> shares = new TreeMap<>();
        b.forEach((s, n) -> { if (s != Wire.CASH && n != 0) shares.put(Instruments.symbol(s), n); });
        return new Holdings(account, Money.text(cash), Money.text(reserved), Money.text(cash - reserved), shares);
    }

    // ---------------------------------------------------------------- helpers

    private void upTo(long minSeq) {
        if (minSeq > 0 && !projector.reached(minSeq, 2_000)) throw new ApiException(503, "HISTORY_LATE", "The history has not reached event " + minSeq + " yet.");
    }

    private Placed known(int account, long id, long seq) {
        upTo(seq);
        Projection.OrderRow r = projection.order(account, id);
        if (r == null) throw new ApiException(404, "UNKNOWN_ORDER", "There is no such order.");
        return new Placed(id, r.status(), r.quantity(), r.filled(), r.open(), average(r.filledValue(), r.filled()), r.reason(), List.of(), true, seq);
    }

    /** Adds up what the engine said about the order in this one command. */
    static Placed placed(long id, int quantity, Answers.Outcome a) {
        int open = quantity, filled = 0;
        long value = 0;
        String reason = null;
        List<Fill> fills = new java.util.ArrayList<>();
        for (Wire.Event e : a.events()) {
            if (e.orderId() != id) continue;
            if (e.type() == Wire.TRADE) {
                fills.add(new Fill(Money.text(e.price()), e.quantity()));
                filled += e.quantity();
                value += (long) e.price() * e.quantity();
                open = e.remaining();
            } else if (e.type() == Wire.CANCELED) {
                open = 0;
                reason = Wire.reason(e.reason());
            }
        }
        return new Placed(id, reason != null ? "CANCELED" : open == 0 ? "FILLED" : "OPEN", quantity, filled, open, average(value, filled), reason, fills, false, a.lastSeq());
    }

    private static String average(long value, int filled) {
        return filled == 0 ? null : java.math.BigDecimal.valueOf(value, 2).divide(java.math.BigDecimal.valueOf(filled), 4, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static Order view(Projection.OrderRow r) {
        return new Order(r.id(), r.clientOrderId(), Instruments.symbol(r.symbol()), r.buy() ? "BUY" : "SELL", Money.text(r.price()), r.quantity(), r.filled(), r.open(), average(r.filledValue(), r.filled()),
                r.status(), r.reason(), r.createdAt().toInstant(), r.updatedAt().toInstant());
    }

    static ApiException refused(Wire.Event e) {
        String code = Wire.reason(e.reason());
        return new ApiException(switch (code) {
            case "UNKNOWN_ORDER" -> 404;
            case "HALTED" -> 409;
            case "BOOK_FULL" -> 503;
            default -> 422;
        }, code, switch (code) {
            case "INSUFFICIENT_FUNDS" -> "The money that no other order has reserved is not enough.";
            case "INSUFFICIENT_SHARES" -> "There are not enough shares that no other order has reserved.";
            case "PRICE_BAND" -> "The price is more than 10% through the last trade price.";
            case "WOULD_CROSS" -> "A post-only order may not trade at once.";
            case "CANNOT_FILL" -> "The whole quantity cannot be traded now, so nothing was.";
            case "HALTED" -> "Trading in this instrument is stopped.";
            case "UNKNOWN_ORDER" -> "There is no such open order.";
            case "TOO_LARGE" -> "The quantity or the value is above the limit.";
            default -> "The exchange refused the order.";
        });
    }

    static ApiException bad(String why) {
        return new ApiException(400, "BAD_REQUEST", why);
    }

    static int symbol(String s) {
        int id = s == null ? -1 : Instruments.id(s);
        if (id < 0) throw new ApiException(404, "UNKNOWN_SYMBOL", "There is no such instrument.");
        return id;
    }

    static int clientOrderId(Integer id) {
        if (id == null || id < 1) throw bad("clientOrderId must be a positive number that you use only once.");
        return id;
    }

    private static int quantity(Integer q) {
        if (q == null || q < 1) throw bad("quantity must be at least 1.");
        return q;
    }

    private static int price(String text) {
        long c;
        try {
            c = Money.cents(text);
        } catch (IllegalArgumentException e) {
            throw bad("price must be text like \"101.25\".");
        }
        if (c < 1 || c > 65_535) throw bad("price must lie between 0.01 and 655.35.");
        return (int) c;
    }

    private static boolean side(String s) {
        if (!"BUY".equals(s) && !"SELL".equals(s)) throw bad("side must be BUY or SELL.");
        return s.equals("BUY");
    }

    private static Wire.Kind kind(String s) {
        try {
            return s == null ? Wire.Kind.LIMIT : Wire.Kind.valueOf(s);
        } catch (IllegalArgumentException e) {
            throw bad("type must be LIMIT, POST_ONLY, IOC, FOK or MARKET.");
        }
    }
}
