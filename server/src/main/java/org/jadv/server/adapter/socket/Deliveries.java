package org.jadv.server.adapter.socket;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.util.ArrayDeque;
import org.jadv.protocol.codec.Wire;
import org.jadv.protocol.connection.Capacity;

import static org.jadv.protocol.codec.Wire.Kind.*;

/** A bounded set of charged responses. Only the next permitted part is constructed. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Deliveries implements AutoCloseable {
    /** Connection accounting. */
    private final Capacity capacity;
    /** One view at a time maintains continuity between dependent changes. */
    private final ArrayDeque<Transfer> active=new ArrayDeque<>();

    /** One unencoded start, sequence of parts and finish. */
    @lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    static final class Transfer implements AutoCloseable {
        /** Corresponding request, zero only for an autonomous update. */
        final long request;
        /** Only the sender may replace the source with a smaller, further filtered payload. */
        @lombok.NonNull private byte[] bytes;
        /** Admission retained until the final part. */
        private final Capacity.Reservation charge;
        /** Stream dependency prevents a later projection overtaking this one. */
        final boolean view;
        /** Avoid continuing an editor transfer after leaving inspection. */
        final boolean privileged;
        /** Dynamic terrain version for resources, negative for other payloads. */
        final int symbol;
        /** Group replies are invalid after a change of sources. */
        final boolean group;

        /** Reissue only a still-authorised independent reply from its original immutable bytes.
         * Keep the initial deadline and reservation across restarts.
         * @param loss invalidated channels
         * @return whether the transfer can start again */
        boolean restart(Wire.Loss loss) {
            if (view || symbol>=0 || loss.travel() || loss==Wire.Loss.SESSION
                    || privileged && loss.editor()) return false;
            offset=-1;
            return true;
        }
        /** Remove view-dependent fields before restarting a group transfer.
         * @param departed whether the previous group was lost
         * @return small replacement to send directly or null for a still-large transfer
         * @throws IOException on invalid local payload or unexpected expansion */
        byte[] filterGroup(boolean departed) throws IOException {
            var packet=org.jadv.protocol.codec.AccountPacket.decode(bytes,true);
            var filtered=packet.messagesOnly(departed).encode();
            if (filtered.length<=Wire.PART) return filtered;
            if (filtered.length>bytes.length) throw new IOException("Ungültige Gruppenfreigabe.");
            bytes=filtered;
            return null;
        }

        /** Deadline independent of the number of interruptions. */
        private final long until=System.nanoTime()+5_000_000_000L;
        /** Negative before the start, then byte offset. */
        private int offset=-1;

        /** Prepare the next scoped message immediately before its handoff.
         * @param scope current visit and verified permission generation
         * @return one part or the final publication marker
         * @throws IOException on expiry */
        Wire next(Wire.Scope scope) throws IOException {
            if (System.nanoTime()-until>=0) throw new IOException("Übertragung abgelaufen.");
            if (offset<0) {
                offset=0;
                return scope.message(START,request,bytes.length,ByteString.EMPTY);
            }
            if (offset==bytes.length) return scope.control(FINISH,request);
            int start=offset;
            offset=Math.min(bytes.length,offset+Wire.PART);
            return scope.message(BLOCK,request,start/Wire.PART,ByteString.copyFrom(bytes,start,offset-start));
        }

        @Override public void close() { charge.close(); }
    }

    /** Count pending transfers before restamping them.
     * @return bounded number of pending replies */
    int count() { return active.size(); }

    /** Keep the fourth transfer available for a result or view.
     * @return whether further background requests need to wait */
    boolean busy() { return active.size()>=3; }

    /** Reserve space for a complete outgoing transfer.
     * @param request request number or zero
     * @param bytes validated full reply
     * @param view whether later views must wait
     * @param privileged whether current editor permission is required
     * @param symbol requested terrain version or negative sentinel
     * @param group true for a group reply
     * @throws IOException on bounded writer pressure */
    void add(long request,byte[] bytes,boolean view,boolean privileged,int symbol,boolean group) throws IOException {
        if (active.size()>=4 || bytes.length>Wire.LIMIT || bytes.length<=Wire.PART)
            throw new IOException("Übertragungsgrenze erreicht.");
        var charge=capacity.take(bytes.length,view || request>0 && !privileged);
        if (charge==null) throw new IOException("Ausgabe voll.");
        active.addLast(new Transfer(request,bytes,charge,view,privileged,symbol,group));
    }

    /** Check whether the next view depends on an unfinished transfer.
     * @return true while the preceding view has not been published completely */
    boolean projecting() { return active.stream().anyMatch(transfer->transfer.view); }

    /** Inspect the next transfer without advancing its offset.
     * @return oldest ready transfer or null */
    Transfer first() { return active.peekFirst(); }

    /** Retire a completed transfer or yield to another ready response.
     * @param finished release the charge on completion or yield to another ready transfer */
    void advance(boolean finished) {
        var transfer=active.removeFirst();
        if (finished) transfer.close();
        else active.addLast(transfer);
    }

    @Override public void close() {
        active.forEach(Transfer::close);
        active.clear();
    }
}
