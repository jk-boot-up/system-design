package com.jkbootup.search.root;

import com.jkbootup.search.SearchProperties;
import com.jkbootup.search.core.query.QueryParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Sends a few real searches before the root reports ready; Spring waits for this class to end. They open the connections, load the classes and teach the root how
 * fast its leaves are. It is limited in time: with dead leaves the root must still start.
 */
@Component
@ConditionalOnProperty(name = "search.role", havingValue = "root")
class WarmUp implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(WarmUp.class);
    private static final String[] WORDS = {"the morning", "old village", "in the winter market", "quiet river"};

    private final RootService root;
    private final SearchProperties props;

    WarmUp(RootService root, SearchProperties props) { this.root = root; this.props = props; }

    @Override public void run(ApplicationArguments args) throws InterruptedException {
        long end = System.nanoTime() + props.root().warmUp().toNanos();
        int good = 0, bad = 0;
        while (System.nanoTime() < end) {
            try {
                root.search(new SearchRequest(WORDS[(good + bad) % WORDS.length], 0, 10, good % 2 == 0 ? QueryParser.Mode.ALL : QueryParser.Mode.ANY, false, false, false));
                good++;
            } catch (RootService.NothingAnswered | RootService.Overloaded e) {
                bad++;
                Thread.sleep(50);
            }
        }
        log.info("warmed up with {} searches, {} without an answer", good, bad);
    }
}
