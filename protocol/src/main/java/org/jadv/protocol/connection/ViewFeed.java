package org.jadv.protocol.connection;

import java.io.IOException;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Recall;
import org.jadv.protocol.sync.Updates;

/** Receiver-owned reconstruction. Only complete, validated views become visible to readers. */
@lombok.NoArgsConstructor
public final class ViewFeed {
    /** One baseline for this recipient. */
    private final Updates updates=new Updates();
    /** Complete local projection, including the latest patch even if absent from the delta. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private volatile AccountConnection.Display display;

    /** Read one complete personal frame without a network request.
     * @return latest stream response or null during withdrawal */
    public AccountPacket latest() {
        var current=display;
        return current==null?null:current.packet();
    }
    /** Applied high-water mark, never lowered within the same visit. */
    private long sequence,tick,revision,inventory;
    /** Only a new full view can leave this state. */
    private boolean rebuilding;
    /** A locally detected gap blocks group locations even before the peer withdraws the base. */
    private boolean gap;
    /** Sequence eligible for a deferred pull callback. Withdrawals reset it before notifying the UI. */
    private volatile long pulled;

    /** Record a manual reply in receive order. A lost scope requires a complete replacement.
     * @param play raw pull response */
    public void received(Play play) {
        pulled=play.base()==0 || play.base()==pulled?play.sequence():0;
    }

    /** Guard a delayed callback, including one queued just before a withdrawal.
     * @param play reconstructed reply
     * @return whether the same sequence is still current */
    public boolean permits(Play play) { return play.sequence()>0 && play.sequence()==pulled; }

    /** Withdraw both display and locations before requesting a fresh baseline. */
    public void lost() {
        gap=true;
        clear(false,true);
    }

    /** Restore group locations only after validation on the manual receiver.
     * @param play reconstructed reply
     * @return false if a withdrawal has already overtaken this reply */
    public boolean confirm(Play play) {
        if (!permits(play) || gap && play.base()!=0) return false;
        gap=false;
        return true;
    }

    /** Report a replacement even if several updates coalesced before display.
     * @return latest map reset sequence */
    long mapReset() { return updates.mapReset(); }

    /** Find private history the display still needs.
     * @return pending selection or null */
    public Recall missing() { return updates.missing(); }

    /** Latest group answer still permitted to display locations. */
    volatile long social;

    /** @return latest group answer still permitted to display locations */
    public long social() { return social; }

    /** Restrict responses during recovery, including callbacks received before a missing delta.
     * @param reply complete group response
     * @return filtered chat or the current response */
    public AccountPacket group(AccountPacket reply) {
        if (gap) return reply.messagesOnly(false);
        social=reply.request();
        return reply;
    }

    /** Conceal untrusted data and retain revision floors until travel.
     * @param travel true on a new visit
     * @param reset true while awaiting a replacement baseline */
    public void clear(boolean travel,boolean reset) {
        pulled=0;
        social=0;
        if (travel) gap=false;
        display=null;
        updates.clear();
        rebuilding=reset;
        if (travel) sequence=tick=revision=inventory=0;
    }

    /** Reconstruct a view without rolling back published state.
     * @param reply complete wire payload
     * @return reconstructed frame or null when a new baseline is required
     * @throws IOException on invalid view or attempted rollback in a replacement */
    public AccountPacket apply(AccountPacket reply) throws IOException {
        var play=reply.play();
        if (play==null || play.frame()==null || play.inventoryRevision()==null) throw new IOException("Spielstand fehlt.");
        boolean earlier=play.sequence()<=sequence || play.tick()<tick || play.frame().revision()<revision
                || play.inventoryRevision()<inventory;
        var view=earlier || rebuilding && play.base()!=0?null:updates.apply(play);
        if (view==null) {
            if (play.base()==0 && rebuilding) throw new IOException("Veralteter Anfangsstand.");
            lost();
            return null;
        }
        gap=false;
        rebuilding=false;
        sequence=play.sequence();
        tick=play.tick();
        revision=view.revision();
        inventory=play.inventoryRevision();
        var result=reply.withPlay(play.merged(view,updates.terrain()));
        var map=play.base()==0 || play.terrain()!=null || display==null
                ?updates.projection():display.map();
        display=new AccountConnection.Display(result,map);
        return result;
    }
}
