package com.jkbootup.scheduler.core;

/** What to do with fire times that passed while nobody could fire them. */
public enum MisfirePolicy {
    /** One run stands for all missed ones. Right for "bring the state up to date" jobs, which is most of them. */
    FIRE_ONCE,
    /** Every missed time gets its own run, up to a limit. Right when each run handles its own hour or day. */
    FIRE_ALL,
    /** Missed is missed. Right for work that is useless when late, such as "remind me at nine". */
    SKIP
}
