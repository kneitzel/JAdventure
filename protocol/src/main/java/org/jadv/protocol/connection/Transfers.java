package org.jadv.protocol.connection;

import java.io.IOException;
import java.util.HashMap;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Wire;

import static org.jadv.protocol.codec.Wire.Kind.*;

/** Incomplete private replies belong exclusively to one connection and permission generation. */
@lombok.RequiredArgsConstructor
public final class Transfers implements AutoCloseable {
    /** Connection and process quota. */
    private final Capacity capacity;
    /** At most four parallel assemblies, indexed by positive request or zero for updates. */
    private final HashMap<Long,Assembly> pending=new HashMap<>();

    /** Exact-sized, charged buffer. */
    private static final class Assembly {
        /** Declared length is exact. */
        private final byte[] bytes;
        /** Receive deadline independent of progress. */
        private final long until;
        /** Slot retained until completion or cancellation. */
        private final Capacity.Reservation slot;
        /** Bytes accepted in order. */
        private int offset;

        /** Allocate only the previously charged length.
         * @param length checked total
         * @param now monotonic start in nanoseconds
         * @param slot prior reservation */
        Assembly(int length,long now,Capacity.Reservation slot) {
            bytes=new byte[length];
            this.slot=slot;
            until=now+5_000_000_000L;
        }

        /** Append a full block or the exact final remainder.
         * @param part next numbered part
         * @throws IOException on invalid lengths or order */
        void append(Wire part) throws IOException {
            if (part.number()!=offset/Wire.PART || part.body().size()!=Math.min(bytes.length-offset,Wire.PART)
                    || part.body().isEmpty()) throw invalid();
            part.body().copyTo(bytes,offset);
            offset+=part.body().size();
        }
    }

    /** Validate a part and publish only a complete message. Caller checks visit and generation first.
     * @param part one start, block or finish
     * @param now monotonic clock in nanoseconds
     * @return complete packet or null
     * @throws IOException on deadline, quota or part violation */
    public synchronized AccountPacket read(Wire part,long now) throws IOException {
        try {
            check(now);
            var id=part.value();
            var building=pending.get(id);
            if (part.kind()==START) {
                if (building!=null || pending.size()>=4 || part.number()<=Wire.PART) throw invalid();
                var slot=capacity.take(part.number(),false);
                if (slot==null) throw invalid();
                pending.put(id,new Assembly(part.number(),now,slot));
                return null;
            }
            if (building==null) throw invalid();
            if (part.kind()==BLOCK) {
                building.append(part);
                return null;
            }
            if (part.kind()!=FINISH || building.offset!=building.bytes.length) throw invalid();
            var result=AccountPacket.decode(building.bytes,true);
            if (result.request()!=id) throw invalid();
            pending.remove(id).slot.close();
            return result;
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    /** Discard all assemblies when a transfer outlives its deadline.
     * @param now monotonic time in nanoseconds
     * @throws IOException after expiry of any unfinished transfer */
    public synchronized void check(long now) throws IOException {
        for (var entry:pending.values()) if (now-entry.until>=0) {
            close();
            throw invalid();
        }
    }

    /** Report invalid transfer data without exposing the contents.
     * @return safe diagnostic */
    private static IOException invalid() { return new IOException("Übertragung unvollständig oder ungültig."); }

    @Override public synchronized void close() {
        pending.values().forEach(entry->entry.slot.close());
        pending.clear();
    }
}
