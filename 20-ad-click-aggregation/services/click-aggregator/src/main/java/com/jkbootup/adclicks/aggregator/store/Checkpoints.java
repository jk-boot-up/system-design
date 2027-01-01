package com.jkbootup.adclicks.aggregator.store;

import com.jkbootup.adclicks.aggregator.core.Checkpoint;
import java.sql.SQLException;

/** What the worker needs from the store; tests put a store that dies at the worst moment in its place. */
public interface Checkpoints {
    CheckpointStore.Progress claim(int partition, String owner) throws SQLException;

    void save(Checkpoint checkpoint) throws SQLException;
}
