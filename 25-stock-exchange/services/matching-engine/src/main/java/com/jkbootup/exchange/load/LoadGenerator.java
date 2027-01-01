package com.jkbootup.exchange.load;

import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.core.Rules;
import com.jkbootup.exchange.net.ExchangeClient;
import com.jkbootup.exchange.net.Hello;
import com.jkbootup.exchange.ops.LatencyHistogram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/**
 * Members who send orders over the real order port and wait for the real, durable answer.
 *
 * <p>With a rate, every order has a planned time, and its latency counts from the plan and not from the moment it was really sent. If the exchange stops for
 * 50 ms, all orders planned in that time are late, and the result says so. A generator that waits for one answer before it sends the next order would leave
 * out exactly the moments that matter ("coordinated omission"). With rate 0 each member keeps a fixed number of orders under way, which finds the maximum.
 *
 * <pre>load host:port[,host:port] rate seconds members</pre>
 */
public final class LoadGenerator {
    private static final int WINDOW = 512, KEEP_OPEN = 200, FIRST_MEMBER = 9_000;
    /** Both sides start cold: until their code is compiled, latencies describe the compiler. Orders of this time are sent and checked, but not measured. */
    private static final long WARM_UP = 5_000_000_000L;

    private final String[] hosts;
    private final String secret;
    private final int rate, seconds, members, base;
    private final LatencyHistogram latency = new LatencyHistogram();
    private final AtomicLong orders = new AtomicLong(), cancels = new AtomicLong(), answers = new AtomicLong(), trades = new AtomicLong(), rejects = new AtomicLong();

    private LoadGenerator(String hosts, String secret, int rate, int seconds, int members) {
        this.hosts = hosts.split(",");
        this.secret = secret;
        this.rate = rate;
        this.seconds = seconds;
        this.members = members;
        base = (int) (System.currentTimeMillis() / 1000 % 200) * 10_000_000 + 1;
    }

    public static void main(String[] a) throws Exception {
        String secret = System.getenv("EXCHANGE_SECRET");
        if (a.length < 4 || secret == null) {
            System.err.println("EXCHANGE_SECRET=… load host:port[,host:port] rate seconds members");
            System.exit(64);
        }
        new LoadGenerator(a[0], secret, Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3])).run();
    }

    /** Only the primary accepts a login, so trying each address in turn finds it. */
    private ExchangeClient connect(Hello h, int batch) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 40; attempt++) {
            String[] host = hosts[attempt % hosts.length].split(":");
            try {
                return new ExchangeClient(host[0], Integer.parseInt(host[1]), secret, h, batch, 10_000);
            } catch (IOException e) {
                last = e;
                LockSupport.parkNanos(100_000_000);
            }
        }
        throw last;
    }

    private void run() throws Exception {
        fund();
        List<Thread> threads = new ArrayList<>();
        long start = System.nanoTime() + 200_000_000;
        List<Member> all = new ArrayList<>();
        for (int m = 0; m < members; m++) {
            Member member = new Member(FIRST_MEMBER + m, start);
            all.add(member);
            threads.add(Thread.ofPlatform().name("send-" + m).start(member::send));
        }
        for (Thread t : threads) t.join();
        double took = (System.nanoTime() - start) / 1e9;
        for (Member m : all) m.finish();
        long done = orders.get() + cancels.get();
        System.out.printf("plan: %s, %d members, 5 s of warm-up, then %d s measured%n", rate == 0 ? "as fast as possible, " + WINDOW + " orders under way per member" : rate + " commands/s", members, seconds);
        System.out.printf("sent: %d orders + %d cancels in %.1f s, warm-up included = %.0f commands/s%n", orders.get(), cancels.get(), took, done / took);
        System.out.printf("answered: %d of %d orders, %d trade reports, %d refused%n", answers.get(), orders.get(), trades.get(), rejects.get());
        System.out.println("order until durable answer: " + latency.summary());
        if (answers.get() != orders.get()) System.exit(1);
    }

    private void fund() throws IOException {
        try (ExchangeClient c = connect(new Hello(Hello.GATEWAY, 0, 0, 0), 8);
             ExchangeClient feed = connect(new Hello(Hello.FEED, 0, c.eventsThen() + 1, 0), 1)) {
            int reference = -base;
            for (int m = 0; m < members; m++) {
                c.send(Command.deposit(FIRST_MEMBER + m, reference, Rules.CASH, 1_000_000_000_00L));
                for (int s = 0; s < 4; s++) c.send(Command.deposit(FIRST_MEMBER + m, reference - 1 - s, s, 100_000_000));
            }
            Event e = new Event();
            for (int left = members * 5; left > 0; ) {
                feed.read(e);
                if (e.type == Event.DEPOSITED || e.type == Event.REJECTED) left--;
            }
        }
    }

    private final class Member {
        private final int account;
        private final long start;
        private final ExchangeClient client;
        private final Thread reader;
        private final ConcurrentLinkedQueue<long[]> open = new ConcurrentLinkedQueue<>();
        private final long[] planned = new long[1 << 20];
        private final AtomicLong answered = new AtomicLong();
        private volatile long sentOrders = -1;

        Member(int account, long start) throws IOException {
            this.account = account;
            this.start = start;
            client = connect(new Hello(Hello.ORDERS, account, 0, 0), 64);
            reader = Thread.ofPlatform().name("read-" + account).start(this::read);
        }

        void send() {
            SplittableRandom random = new SplittableRandom(account);
            long every = rate == 0 ? 0 : 1_000_000_000L * members / rate, end = start + WARM_UP + seconds * 1_000_000_000L;
            long n = 0, sent = 0;
            try {
                for (long i = 0; ; i++) {
                    long plan = rate == 0 ? System.nanoTime() : start + i * every;
                    if (plan >= end) break;
                    if (rate == 0) {
                        if (n - answered.get() >= WINDOW) {
                            client.flush();
                            while (n - answered.get() >= WINDOW / 2 && System.nanoTime() < end + 5_000_000_000L) LockSupport.parkNanos(20_000);
                            plan = System.nanoTime();
                        }
                    } else if (plan > System.nanoTime()) {
                        client.flush();
                        for (long left; (left = plan - System.nanoTime()) > 0; ) LockSupport.parkNanos(Math.min(left, 100_000));
                    }
                    if (open.size() > KEEP_OPEN || i % 5 == 4 && !open.isEmpty()) {
                        long[] o = open.poll();
                        client.add(Command.cancel(account, (int) o[1], o[0]));
                        cancels.incrementAndGet();
                    } else {
                        int symbol = random.nextInt() & 3, mid = Rules.STANDARD.instruments().get(symbol).listingPrice();
                        byte side = random.nextBoolean() ? Rules.BUY : Rules.SELL;
                        int away = random.nextInt(-3, 20);              // mostly behind the best price, sometimes through it
                        planned[(int) n & planned.length - 1] = plan;
                        client.add(Command.order(account, base + (int) n, symbol, side, Rules.LIMIT, side == Rules.BUY ? mid - away : mid + away, random.nextInt(1, 200)));
                        n++;
                    }
                    if (++sent % 64 == 0) client.flush();
                }
                client.flush();
            } catch (IOException e) {
                System.err.println("member " + account + ": " + e.getMessage());
            }
            orders.addAndGet(n);
            sentOrders = n;
        }

        void read() {
            Event e = new Event();
            long last = -1;
            try {
                while (sentOrders < 0 || answered.get() < sentOrders) {
                    client.read(e);
                    int n = e.clientOrderId - base;
                    if ((e.type == Event.ACCEPTED || e.type == Event.REJECTED) && n > last && e.clientOrderId != 0) {
                        last = n;
                        long plan = planned[n & planned.length - 1];
                        if (plan - start >= WARM_UP) latency.record(System.nanoTime() - plan);
                        answered.incrementAndGet();
                        if (e.type == Event.ACCEPTED) open.add(new long[]{e.orderId, e.symbol}); else rejects.incrementAndGet();
                    } else if (e.type == Event.TRADE) {
                        trades.incrementAndGet();
                    }
                }
            } catch (IOException ex) {
                System.err.println("member " + account + ": " + ex.getMessage());
            }
        }

        /** Takes the remaining orders out again, so that the next run, or a person, finds an empty market. */
        private void tidy() throws IOException {
            Event e = new Event();
            while (!open.isEmpty()) {
                int asked = 0;
                for (long[] o; asked < 64 && (o = open.poll()) != null; asked++) client.add(Command.cancel(account, (int) o[1], o[0]));
                client.flush();
                while (asked > 0) {
                    client.read(e);
                    if (e.type == Event.CANCELED || e.type == Event.REJECTED) asked--;
                }
            }
        }

        void finish() throws Exception {
            reader.join(20_000);
            tidy();
            client.close();
            answers.addAndGet(answered.get());
        }
    }
}
