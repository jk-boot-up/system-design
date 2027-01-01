package com.jkbootup.exchange.ha;

/**
 * The third voice. Two nodes that cannot hear each other cannot know which of them is alone, so one small row outside both of them decides.
 * There is no lease and no clock in it: see {@link Seat#inSync}.
 */
public interface Witness {
    /**
     * @param epoch  grows with every change of leader
     * @param leader the node that may confirm orders
     * @param inSync true: the standby has everything that was ever confirmed, and the leader may not confirm anything without it.
     *               false: the leader works alone, and nobody may take over from it.
     */
    record Seat(int epoch, String leader, boolean inSync) {}

    /** Any answer that did not arrive. The question may be asked again: every change below is safe to repeat. */
    final class UnreachableException extends Exception {
        public UnreachableException(Throwable cause) {
            super(cause);
        }
    }

    /** @return null on the very first start of the exchange */
    Seat read() throws UnreachableException;

    /** Takes the seat if there is none yet; returns who has it now. */
    Seat claimFirst(String node) throws UnreachableException;

    /** The leader wants to go on without its standby. False: it is no longer the leader, and must stop. */
    boolean goSolo(int epoch, String leader) throws UnreachableException;

    /** The standby has caught up. False: no longer the leader. */
    boolean inSync(int epoch, String leader) throws UnreachableException;

    /** The standby takes over: only from this epoch, and only while it is in sync. */
    boolean promote(int fromEpoch, String node) throws UnreachableException;
}
