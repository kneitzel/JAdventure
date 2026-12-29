package org.jadv.protocol.connection;

import org.jadv.protocol.codec.Wire;

/** Bounded reservations for queued and in-flight work, including room for urgent control. */
@lombok.NoArgsConstructor
public final class Capacity {
    /** Process limits across all transports. */
    private static final Counter PROCESS=new Counter();
    /** Counts both messages and retained encoded bytes. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Counter {
        /** Slots held, including those being written. */
        int count;
        /** Encoded length or declared storage. */
        int bytes;
    }

    /** Active reservations on this connection. */
    private final Counter local=new Counter();

    /** A single charge, safe to release on either failure or completion. */
    @lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    public final class Reservation implements AutoCloseable {
        /** Bytes held by this operation. */
        private final int length;
        /** Set under the global accounting lock. */
        private boolean returned;

        @Override public void close() {
            synchronized (PROCESS) {
                if (returned) return;
                returned=true;
                PROCESS.count--;
                PROCESS.bytes-=length;
                local.count--;
                local.bytes-=length;
            }
        }
    }

    /** Charge before accepting work. The last slots and bytes are reserved for completions and control.
     * @param length encoded or reserved bytes
     * @param urgent true for control or final outcomes
     * @return the charge, or null when capacity is exhausted */
    public Reservation take(int length,boolean urgent) {
        synchronized (PROCESS) {
            if (length<0 || length>Wire.LIMIT || local.count>=(urgent?64:48)
                    || local.bytes+length>(urgent?8:6)*Wire.LIMIT || PROCESS.count>=(urgent?8192:6144)
                    || PROCESS.bytes+length>(urgent?512:384)*Wire.LIMIT) return null;
            local.count++;
            local.bytes+=length;
            PROCESS.count++;
            PROCESS.bytes+=length;
            return new Reservation(length);
        }
    }

    /** Read the encoded byte charge.
     * @return current retained bytes, for diagnostics only */
    public int bytes() { synchronized (PROCESS) { return local.bytes; } }
}
