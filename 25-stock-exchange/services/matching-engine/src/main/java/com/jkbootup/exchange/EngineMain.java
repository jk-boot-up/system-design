package com.jkbootup.exchange;

import com.jkbootup.exchange.ha.ExchangeNode;
import com.jkbootup.exchange.ha.JdbcWitness;
import com.jkbootup.exchange.ha.Log;
import com.jkbootup.exchange.ha.Witness;
import com.jkbootup.exchange.load.LoadGenerator;
import com.jkbootup.exchange.ops.AdminServer;

import java.util.Arrays;

/** Starts one node; {@code load …} starts the load generator instead, so that one image is enough. */
public final class EngineMain {
    private EngineMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("load")) {
            LoadGenerator.main(Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        Config config = Config.fromEnvironment();
        JdbcWitness witness = new JdbcWitness(Config.env("WITNESS_URL", "jdbc:postgresql://localhost:21532/exchange"), Config.env("WITNESS_USER", "exchange"),
                Config.env("WITNESS_PASSWORD", "exchange"));
        while (true) {
            try {
                witness.createTable();
                break;
            } catch (Witness.UnreachableException e) {
                Log.info(config.nodeId(), "waiting for the witness", "why", String.valueOf(e.getCause().getMessage()));
                Thread.sleep(1_000);
            }
        }
        // A node that lost its place ends the whole process at once: no orderly farewell that could still send something. The platform starts it again as a standby.
        ExchangeNode node = new ExchangeNode(config, witness, () -> Runtime.getRuntime().halt(3));
        AdminServer admin = new AdminServer(Integer.parseInt(Config.env("ADMIN_PORT", "9100")), node, config.secret());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            Log.info(config.nodeId(), "closing");
            admin.close();
            node.close();
        }, "shutdown"));
        Thread.currentThread().join();
    }
}
