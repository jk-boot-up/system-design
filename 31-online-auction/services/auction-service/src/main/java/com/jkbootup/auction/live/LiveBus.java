package com.jkbootup.auction.live;

import com.jkbootup.auction.core.AuctionView;
import java.util.function.Consumer;

/** Carries new states between nodes, quickly and without a promise: a message may be lost, repeated or late. */
public interface LiveBus extends AutoCloseable {
    void onMessage(Consumer<AuctionView> receiver);

    /** Must return at once and never throw: a bid is already saved when this is called. */
    void publish(AuctionView view);

    void subscribe(long auctionId);

    void unsubscribe(long auctionId);

    @Override void close();
}
