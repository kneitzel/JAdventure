package org.jadv.protocol.sync;

import java.util.ArrayDeque;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Wire;

/** Compact, cumulative acknowledgement ledger for a single visit. Caller owns the current projection. */
@lombok.NoArgsConstructor
public final class ViewWindow {
    /** One outstanding delta, without a second copy of the map.
     * @param sequence issued view number
     * @param size encoded bytes
     * @param sent monotonic time in nanoseconds */
    private record Entry(long sequence,int size,long sent) {}
    /** Includes the baseline. */
    private final ArrayDeque<Entry> waiting=new ArrayDeque<>();
    /** Highest issued number, preserved across rebuilds. */
    private long highest;

    /** Observe the age of the oldest unacknowledged output without exposing a sequence or identity.
     * @return monotonic publication time or zero when caught up */
    public long oldest() { return waiting.isEmpty()?0:waiting.getFirst().sent; }
    /** Bytes awaiting application. */
    private int bytes;

    /** A withdrawal requires a filtered baseline but does not restart numbering. */
    private boolean baseline=true;
    /** Time and revision floors are independent of the delivery credits. */
    private long tick,revision;
    /** Last private inventory revision, if the sender supplies one. */
    private Long inventory;

    /** Check the remaining message and byte credits.
     * @param size proposed size, zero for admission before projection
     * @return whether the next ordinary frame must wait */
    public boolean full(int size) { return waiting.size()>=4 || bytes+size>2*Wire.LIMIT; }

    /** Test the age of the oldest unacknowledged view.
     * @param now monotonic time in nanoseconds
     * @return whether a fresh permission generation is required */
    public boolean expired(long now) { return !waiting.isEmpty() && now-waiting.getFirst().sent>=2_000_000_000L; }

    /** Retain only delivery metadata until cumulative confirmation.
     * @param delta newly delivered change
     * @param size encoded bytes
     * @param now monotonic delivery time
     * @throws IllegalStateException for invalid publication order */
    public void sent(Play delta,int size,long now) {
        long sequence=delta.sequence();
        if (sequence!=highest+1 || size<=0 || size>Wire.LIMIT || full(size)
                || delta.frame()==null || delta.tick()<tick || delta.frame().revision()<revision
                || delta.base()!=0 && (baseline || delta.base()!=highest)
                || inventory!=null && (delta.inventoryRevision()==null || delta.inventoryRevision()<inventory))
            throw new IllegalStateException("Ansichtsfenster voll oder Folge ungültig.");
        waiting.addLast(new Entry(sequence,size,now));
        baseline=false;
        tick=delta.tick();
        revision=delta.frame().revision();
        inventory=delta.inventoryRevision();
        highest=sequence;
        bytes+=size;
    }

    /** Release credits through a verified cumulative acknowledgement.
     * @param sequence highest fully applied view
     * @return true only on progress within the transmitted range */
    public boolean applied(long sequence) {
        if (waiting.isEmpty() || sequence<waiting.getFirst().sequence || sequence>highest) return false;
        while (!waiting.isEmpty() && waiting.getFirst().sequence<=sequence) {
            bytes-=waiting.removeFirst().size;
        }
        return true;
    }

    /** Drop dependent deltas without allowing the sequence to move backwards. */
    public void invalidate() { waiting.clear(); bytes=0; baseline=true; }

    /** Measure encoded data still in flight.
     * @return outstanding message bytes */
    public int bytes() { return bytes; }

    /** Inspect the unacknowledged count.
     * @return number of frames still waiting for a cumulative acknowledgement */
    public int outstanding() { return waiting.size(); }
}
