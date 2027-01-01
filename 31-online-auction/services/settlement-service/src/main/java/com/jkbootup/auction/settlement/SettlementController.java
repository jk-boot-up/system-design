package com.jkbootup.auction.settlement;

import com.jkbootup.auction.settlement.SettlementStore.Order;
import com.jkbootup.auction.settlement.SettlementStore.Settlement;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Internal only: the network policy lets nobody but the auction service and operators in. */
@RestController
class SettlementController {
    private final SettlementStore store;
    private final HandoverSignature signature;
    private final JsonMapper json;

    SettlementController(SettlementStore store, HandoverSignature signature, JsonMapper json) {
        this.store = store;
        this.signature = signature;
        this.json = json;
    }

    /** 201 for a new order, 200 for one that is already here. Both mean "saved, stop sending". The body is read as text because the signature covers its bytes. */
    @PostMapping("/internal/v1/settlements")
    ResponseEntity<?> accept(@RequestHeader(value = "X-Handover-Time", required = false) String time,
                             @RequestHeader(value = "X-Handover-Signature", required = false) String given, @RequestBody String body) {
        if (!signature.valid(time, given, body)) return problem(HttpStatus.UNAUTHORIZED, "BAD_SIGNATURE", "The hand-over is not signed correctly or is too old.");
        Order order;
        try {
            order = json.readValue(body, Order.class);
        } catch (JacksonException e) {
            return problem(HttpStatus.BAD_REQUEST, "INVALID", "The order cannot be read.");
        }
        if (order.buyer() == null || order.seller() == null || order.title() == null || order.soldAt() == null || order.amount() <= 0) {
            return problem(HttpStatus.BAD_REQUEST, "INVALID", "The order is incomplete.");
        }
        boolean fresh = store.accept(order);
        if (!fresh) {
            Settlement there = store.find(order.auctionId()).orElseThrow();
            if (there.amount() != order.amount() || !there.buyer().equals(order.buyer())) {
                return problem(HttpStatus.CONFLICT, "DIFFERENT_ORDER", "This auction was handed over before with another buyer or amount.");
            }
        }
        return ResponseEntity.status(fresh ? HttpStatus.CREATED : HttpStatus.OK).body(Map.of("auctionId", order.auctionId(), "new", fresh));
    }

    @GetMapping("/internal/v1/settlements/{auctionId}")
    ResponseEntity<?> get(@PathVariable long auctionId) {
        return store.find(auctionId).<ResponseEntity<?>>map(ResponseEntity::ok)
            .orElseGet(() -> problem(HttpStatus.NOT_FOUND, "NO_SUCH_SETTLEMENT", "There is no settlement for auction " + auctionId + "."));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<?> database() { return problem(HttpStatus.SERVICE_UNAVAILABLE, "TRY_AGAIN", "The service cannot reach its data at the moment."); }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, String detail) {
        var body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setProperty("code", code);
        return ResponseEntity.status(status).body(body);
    }
}
