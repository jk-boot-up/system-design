package com.jkbootup.auction.api;

import com.jkbootup.auction.AuctionProperties;
import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.core.AuctionView;
import com.jkbootup.auction.core.BidResult;
import com.jkbootup.auction.core.BidResult.Outcome;
import com.jkbootup.auction.live.LiveHub;
import com.jkbootup.auction.service.AuctionService;
import com.jkbootup.auction.service.BiddingService;
import com.jkbootup.auction.service.Problems;
import com.jkbootup.auction.store.NoticeStore;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/v1")
class AuctionController {
    private static final long HIGHEST_AMOUNT = 100_000_000_00L;
    private static final String KEY = "Idempotency-Key", KEY_SHAPE = "[A-Za-z0-9_-]{8,64}", USER_SHAPE = "[a-z][a-z0-9-]{1,39}";

    private final AuctionService auctions;
    private final BiddingService bidding;
    private final NoticeStore notices;
    private final LiveHub hub;
    private final Tokens tokens;
    private final JsonMapper json;
    private final Clock clock;
    private final AuctionProperties p;

    AuctionController(AuctionService auctions, BiddingService bidding, NoticeStore notices, LiveHub hub, Tokens tokens, JsonMapper json, Clock clock, AuctionProperties p) {
        this.auctions = auctions;
        this.bidding = bidding;
        this.notices = notices;
        this.hub = hub;
        this.tokens = tokens;
        this.json = json;
        this.clock = clock;
        this.p = p;
    }

    record NewAuction(@NotBlank @Size(max = 120) String title, @NotNull @Min(1) @Max(HIGHEST_AMOUNT) Long startPrice,
                      @Min(1) @Max(HIGHEST_AMOUNT) Long reservePrice, Instant startsAt, @NotNull @Min(1) Long durationSeconds) { }

    record NewBid(@NotNull @Min(1) @Max(HIGHEST_AMOUNT) Long maxAmount) { }

    record TokenRequest(@NotNull @Pattern(regexp = USER_SHAPE) String user) { }

    /** What everybody may see. {@code yourMaximum} is filled for the leader only. */
    record AuctionBody(long id, String title, String status, long price, long minimumBid, String leader, int bidCount, Instant startsAt,
                       Instant endsAt, int extensions, boolean reserveMet, long seq, Instant serverTime, Boolean youLead, Long yourMaximum) { }

    record LiveBody(long id, long seq, String status, long price, long minimumBid, String leader, int bidCount, Instant endsAt, int extensions, boolean reserveMet) { }

    record BidBody(String outcome, boolean leading, long seq, long price, long minimumBid, Instant endsAt, boolean replayed) { }

    record HistoryLine(long seq, String bidder, long priceAfter, Instant placedAt) { }

    @PostMapping("/auctions")
    ResponseEntity<AuctionBody> create(@RequestHeader(value = "Authorization", required = false) String auth, @RequestHeader(KEY) @Pattern(regexp = KEY_SHAPE) String key,
                                       @Valid @RequestBody NewAuction r) {
        String seller = user(auth);
        Auction a = auctions.create(seller, r.title(), r.startPrice(), r.reservePrice(), r.startsAt(), Duration.ofSeconds(r.durationSeconds()), key);
        return ResponseEntity.status(HttpStatus.CREATED).header("Location", "/v1/auctions/" + a.id()).body(body(a, seller));
    }

    @GetMapping("/auctions")
    List<AuctionBody> endingSoon(@RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return auctions.endingSoon(limit).stream().map(a -> body(a, null)).toList();
    }

    @GetMapping("/auctions/{id}")
    AuctionBody get(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable long id) {
        return body(auctions.get(id), auth == null ? null : user(auth));
    }

    @PostMapping("/auctions/{id}/cancel")
    AuctionBody cancel(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable long id) {
        String user = user(auth);
        return body(auctions.cancel(id, user), user);
    }

    @PostMapping("/auctions/{id}/bids")
    ResponseEntity<?> bid(@RequestHeader(value = "Authorization", required = false) String auth, @RequestHeader(KEY) @Pattern(regexp = KEY_SHAPE) String key,
                          @PathVariable long id, @Valid @RequestBody NewBid r) {
        BidResult b = bidding.place(id, user(auth), r.maxAmount(), key);
        if (b.outcome().accepted()) {
            boolean leading = b.outcome() != Outcome.OUTBID_AT_ONCE;
            return ResponseEntity.status(b.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(new BidBody(b.outcome().name(), leading, b.seq(), b.price(), b.minimumBid(), b.endsAt(), b.replayed()));
        }
        var problem = ProblemDetail.forStatusAndDetail(b.outcome() == Outcome.OWN_AUCTION ? HttpStatus.FORBIDDEN : HttpStatus.CONFLICT, switch (b.outcome()) {
            case TOO_LOW -> "The bid must be at least " + b.minimumBid() + ".";
            case MAX_NOT_RAISED -> "You already lead with this maximum or a higher one.";
            case NOT_STARTED -> "The auction has not started.";
            case ENDED -> "The auction is over.";
            default -> "Sellers cannot bid on their own items.";
        });
        problem.setTitle("Bid refused");
        problem.setProperty("code", b.outcome().name());
        problem.setProperty("price", b.price());
        problem.setProperty("minimumBid", b.minimumBid());
        problem.setProperty("seq", b.seq());
        return ResponseEntity.of(problem).build();
    }

    @GetMapping("/auctions/{id}/bids")
    List<HistoryLine> history(@PathVariable long id, @RequestParam(defaultValue = "" + Long.MAX_VALUE) long before, @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return auctions.history(id, before, limit).stream()
            .map(b -> new HistoryLine(b.result().seq(), tokens.alias(id, b.bidder()), b.result().price(), b.placedAt())).toList();
    }

    /**
     * Server-sent events, written by the request's own virtual thread. "clock" comes at the start so that a page can count down without
     * trusting the computer it runs on; "price" is the complete state each time.
     */
    @GetMapping("/auctions/{id}/live")
    void live(@PathVariable long id, HttpServletResponse response) throws IOException {
        auctions.get(id);                                               // an unknown auction must be a 404, not an empty stream
        LiveHub.Sink sink = new LiveHub.Sink() {
            private OutputStream out;

            private OutputStream open() throws IOException {
                if (out == null) {
                    response.setContentType("text/event-stream");
                    response.setCharacterEncoding("UTF-8");
                    response.setHeader("Cache-Control", "no-store");
                    response.setHeader("X-Accel-Buffering", "no");      // proxies must pass each event on at once
                    out = response.getOutputStream();
                    clock();
                }
                return out;
            }

            private void clock() throws IOException {
                out.write(("retry: 2000\nevent: clock\ndata: {\"serverTime\":\"" + clock.instant() + "\"}\n\n").getBytes(StandardCharsets.UTF_8));
            }

            @Override public void send(byte[] frame) throws IOException {
                open().write(frame);
                response.flushBuffer();
            }

            @Override public void heartbeat() throws IOException {
                open();
                clock();
                response.flushBuffer();
            }
        };
        hub.watch(id, k -> AuctionView.of(auctions.get(k)), this::frame, sink);
    }

    private byte[] frame(AuctionView v) {
        var body = new LiveBody(v.id(), v.seq(), v.status().name(), v.price(), v.minimumBid(), tokens.alias(v.id(), v.leader()), v.bidCount(),
            v.endsAt(), v.extensions(), v.reserveMet());
        return ("id: " + v.seq() + "\nevent: " + (v.over() ? "ended" : "price") + "\ndata: " + json.writeValueAsString(body) + "\n\n")
            .getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/me/notices")
    List<NoticeStore.Line> notices(@RequestHeader(value = "Authorization", required = false) String auth) { return notices.of(user(auth), 50); }

    @PostMapping("/me/notices/read")
    Map<String, Integer> markRead(@RequestHeader(value = "Authorization", required = false) String auth) { return Map.of("marked", notices.markRead(user(auth))); }

    /** Stands in for a login. Switched off unless AUCTION_DEV_TOKENS is true. */
    @PostMapping("/dev/tokens")
    Map<String, String> token(@Valid @RequestBody TokenRequest r) {
        if (!p.devTokens()) throw Problems.forbidden("Development tokens are switched off.");
        return Map.of("token", tokens.issue(r.user()));
    }

    private String user(String auth) {
        if (auth == null || !auth.startsWith("Bearer ")) throw Problems.unauthorized();
        return tokens.user(auth.substring(7)).orElseThrow(Problems::unauthorized);
    }

    private AuctionBody body(Auction a, String user) {
        Boolean leads = user == null ? null : user.equals(a.leader());
        return new AuctionBody(a.id(), a.title(), a.status().name(), a.price(), a.minimumBid(), tokens.alias(a.id(), a.leader()), a.bidCount(),
            a.startsAt(), a.endsAt(), a.extensions(), a.reserveMet(), a.seq(), clock.instant(), leads, Boolean.TRUE.equals(leads) ? a.leaderMax() : null);
    }
}
