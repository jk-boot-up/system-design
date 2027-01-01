package com.jkbootup.locks.core;

import com.jkbootup.locks.table.Result;

/** What the caller of {@link LockServer} gets back, exactly once per call. */
public sealed interface Reply {
    record Done(Result result) implements Reply { }

    /** Nothing happened here; ask the leader, if one is known (0 if not). */
    record NotLeader(int leader) implements Reply { }

    /** Leadership was lost on the way. The command may or may not take effect, so ask again with the same request number. */
    record Unknown() implements Reply { }

    record Value(Object value) implements Reply { }
}
