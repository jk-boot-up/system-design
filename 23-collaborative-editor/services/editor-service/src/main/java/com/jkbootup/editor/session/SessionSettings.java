package com.jkbootup.editor.session;

import com.jkbootup.editor.core.Admission;

/**
 * @param node              the name of this server
 * @param snapshotEvery     updates between two snapshots
 * @param maxBatch          updates that share one transaction at most
 * @param catchUpByLog      a client that misses at most so many updates gets those; one that misses more gets the whole document
 * @param presenceEveryMs   cursors are told at most this often
 * @param presenceLeaseMs   cursors of a silent server disappear after this time
 * @param idleMs            a document that nobody has open leaves the memory after this time
 */
public record SessionSettings(String node, int snapshotEvery, int maxBatch, int catchUpByLog, long presenceEveryMs, long presenceLeaseMs, long idleMs,
                              Admission.Limits limits) {
    public static SessionSettings standard(String node) {
        return new SessionSettings(node, 500, 64, 1_000, 100, 30_000, 30_000, Admission.Limits.DEFAULT);
    }
}
