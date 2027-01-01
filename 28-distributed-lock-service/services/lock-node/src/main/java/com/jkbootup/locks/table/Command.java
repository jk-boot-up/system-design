package com.jkbootup.locks.table;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * Everything that can change the lock table. These, in log order, are the only input of the table: no clock and no random number, so that every node
 * ends up with the same table. "The lease ran out" is therefore a command too, decided once by the leader.
 */
public sealed interface Command {
    record OpenSession(String session, String principal, String owner, int ttlMs) implements Command { }

    record CloseSession(String session, String principal) implements Command { }

    record ExpireSession(String session) implements Command { }

    /** {@code request} grows with every acquire of a session; it tells a repeated message from a new wish. */
    record Acquire(String session, String principal, long request, String lock, boolean queue) implements Command { }

    record Release(String session, String principal, String lock, long token) implements Command { }

    record StopWaiting(String session, long request, String lock) implements Command { }

    default byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(96);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            switch (this) {
                case OpenSession c -> {
                    out.writeByte(1);
                    out.writeUTF(c.session);
                    out.writeUTF(c.principal);
                    out.writeUTF(c.owner);
                    out.writeInt(c.ttlMs);
                }
                case CloseSession c -> {
                    out.writeByte(2);
                    out.writeUTF(c.session);
                    out.writeUTF(c.principal);
                }
                case ExpireSession c -> {
                    out.writeByte(3);
                    out.writeUTF(c.session);
                }
                case Acquire c -> {
                    out.writeByte(4);
                    out.writeUTF(c.session);
                    out.writeUTF(c.principal);
                    out.writeLong(c.request);
                    out.writeUTF(c.lock);
                    out.writeBoolean(c.queue);
                }
                case Release c -> {
                    out.writeByte(5);
                    out.writeUTF(c.session);
                    out.writeUTF(c.principal);
                    out.writeUTF(c.lock);
                    out.writeLong(c.token);
                }
                case StopWaiting c -> {
                    out.writeByte(6);
                    out.writeUTF(c.session);
                    out.writeLong(c.request);
                    out.writeUTF(c.lock);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static Command decode(byte[] bytes) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int kind = in.readByte();
            return switch (kind) {
                case 1 -> new OpenSession(in.readUTF(), in.readUTF(), in.readUTF(), in.readInt());
                case 2 -> new CloseSession(in.readUTF(), in.readUTF());
                case 3 -> new ExpireSession(in.readUTF());
                case 4 -> new Acquire(in.readUTF(), in.readUTF(), in.readLong(), in.readUTF(), in.readBoolean());
                case 5 -> new Release(in.readUTF(), in.readUTF(), in.readUTF(), in.readLong());
                case 6 -> new StopWaiting(in.readUTF(), in.readLong(), in.readUTF());
                // A node that does not know a command must stop: skipping it would make its table differ from the others.
                default -> throw new IllegalStateException("unknown command kind " + kind + "; upgrade this node");
            };
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
