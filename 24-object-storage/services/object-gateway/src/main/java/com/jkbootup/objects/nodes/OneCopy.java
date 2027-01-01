package com.jkbootup.objects.nodes;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * Bodies that exist once. The publishers and handlers that come with Java copy a byte array before they send it and collect an answer in pieces before they
 * join it, so a shard takes twice its size for a moment. The gateway counts the bytes it holds, and bytes that nobody counts end it.
 */
final class OneCopy {
    private static final int PIECE = 64 << 10;

    private OneCopy() {}

    static HttpRequest.BodyPublisher send(byte[] data, int offset, int length) {
        return length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.fromPublisher(to -> to.onSubscribe(new Pieces(data, offset, offset + length, to)), length);
    }

    /** Receives into an array of the announced length. */
    static HttpResponse.BodyHandler<byte[]> receive() {
        return info -> {
            long length = info.headers().firstValueAsLong("Content-Length").orElse(-1);
            return length <= 0 || length > Integer.MAX_VALUE ? HttpResponse.BodySubscribers.ofByteArray() : new Into(new byte[(int) length]);
        };
    }

    private static final class Pieces implements Flow.Subscription {
        private final byte[] data;
        private final int end;
        private final Flow.Subscriber<? super ByteBuffer> to;
        private int at;
        private long wanted;
        private boolean sending, over;

        Pieces(byte[] data, int from, int end, Flow.Subscriber<? super ByteBuffer> to) {
            this.data = data;
            this.at = from;
            this.end = end;
            this.to = to;
        }

        @Override
        public void request(long n) {
            synchronized (this) {
                if (over) return;
                wanted = n <= 0 || wanted + n < 0 ? Long.MAX_VALUE : wanted + n;
                if (sending) return;              // called from inside onNext: the loop below goes on
                sending = true;
            }
            while (true) {
                ByteBuffer piece;
                boolean last;
                synchronized (this) {
                    if (over || wanted == 0) { sending = false; return; }
                    wanted--;
                    int n1 = Math.min(PIECE, end - at);
                    piece = ByteBuffer.wrap(data, at, n1).asReadOnlyBuffer();
                    at += n1;
                    last = over = at == end;
                }
                to.onNext(piece);
                if (last) { to.onComplete(); return; }
            }
        }

        @Override
        public synchronized void cancel() { over = true; }
    }

    private static final class Into implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final ByteBuffer into;

        Into(byte[] target) { into = ByteBuffer.wrap(target); }

        @Override public CompletionStage<byte[]> getBody() { return body; }
        @Override public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
        @Override public void onNext(List<ByteBuffer> pieces) { pieces.forEach(into::put); }
        @Override public void onError(Throwable e) { body.completeExceptionally(e); }
        @Override public void onComplete() {
            if (into.hasRemaining()) body.completeExceptionally(new java.io.EOFException("the answer ended early"));
            else body.complete(into.array());
        }
    }
}
