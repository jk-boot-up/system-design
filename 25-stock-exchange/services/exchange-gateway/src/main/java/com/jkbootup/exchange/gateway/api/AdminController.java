package com.jkbootup.exchange.gateway.api;

import com.jkbootup.exchange.gateway.GatewayProperties;
import com.jkbootup.exchange.gateway.core.Money;
import com.jkbootup.exchange.gateway.core.Tokens;
import com.jkbootup.exchange.gateway.wire.Answers;
import com.jkbootup.exchange.gateway.wire.EngineGateway;
import com.jkbootup.exchange.gateway.wire.Wire;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;

/** Funding and halting, for operators; and tokens for a local stack. */
@RestController
@RequestMapping("/api/v1")
public class AdminController {
    /** @param reference unique for the account; the same one twice is one deposit. @param symbol left out for money. @param amount "5000.00" for money, whole number for shares */
    public record Deposit(Integer reference, String symbol, String amount) {}
    public record Deposited(long eventSeq, boolean repeated) {}
    public record MarketState(String symbol, boolean halted, long eventSeq) {}
    public record TokenRequest(Integer account, boolean operator) {}
    public record Token(String token, long expiresInSeconds) {}

    private final EngineGateway engine;
    private final Auth auth;
    private final GatewayProperties properties;

    public AdminController(EngineGateway engine, Auth auth, GatewayProperties properties) {
        this.engine = engine;
        this.auth = auth;
        this.properties = properties;
    }

    @PostMapping("/dev/token")
    Token token(@RequestBody TokenRequest r) {
        if (!properties.devTokens()) throw new ApiException(404, "NOT_FOUND", "Tokens come from the identity provider.");
        if (r.account() == null || r.account() < 1 || r.account() > 9_999) throw OrdersController.bad("account must lie between 1 and 9999.");
        return new Token(auth.issue(new Tokens.Caller(r.account(), r.operator()), 3_600), 3_600);
    }

    @PostMapping("/admin/accounts/{account}/deposits")
    Deposited deposit(@RequestHeader(value = "Authorization", required = false) String token, @PathVariable int account, @RequestBody Deposit d) {
        auth.operator(token);
        int reference = OrdersController.clientOrderId(d.reference());
        int symbol = d.symbol() == null ? Wire.CASH : OrdersController.symbol(d.symbol());
        long amount;
        try {
            amount = symbol == Wire.CASH ? Money.cents(d.amount()) : Long.parseLong(d.amount());
        } catch (IllegalArgumentException e) {
            throw OrdersController.bad("amount must be text: \"5000.00\" for money, \"100\" for shares.");
        }
        // Negative numbers keep the references of operators apart from the client order ids of the member.
        Answers.Outcome a = engine.ask(new Wire.Command(Wire.DEPOSIT, account, -reference, symbol, true, null, 0, 0, 0, amount));
        if (a.first().type() == Wire.REJECTED && !a.first().repeated()) throw OrdersController.refused(a.first());
        return new Deposited(a.lastSeq(), a.first().repeated());
    }

    @PostMapping("/admin/market/{symbol}/halt")
    MarketState halt(@RequestHeader(value = "Authorization", required = false) String token, @PathVariable String symbol) {
        return change(token, symbol, Wire.HALT);
    }

    @PostMapping("/admin/market/{symbol}/resume")
    MarketState resume(@RequestHeader(value = "Authorization", required = false) String token, @PathVariable String symbol) {
        return change(token, symbol, Wire.RESUME);
    }

    private MarketState change(String token, String symbol, byte type) {
        auth.operator(token);
        Answers.Outcome a = engine.ask(new Wire.Command(type, 0, 0, OrdersController.symbol(symbol), true, null, 0, 0, 0, 0));
        return new MarketState(symbol, type == Wire.HALT, a.lastSeq());
    }

    @Configuration
    static class Time {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
