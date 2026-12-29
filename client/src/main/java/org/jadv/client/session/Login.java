package org.jadv.client.session;

import java.io.IOException;
import java.util.List;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.connection.AccountConnection;

/** Account rules independent of the window, controls and display thread. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class Login {
    /** One candidate, including the time spent opening its transport. */
    @lombok.NoArgsConstructor
    public static final class Recovery {
        /** Cancellation also applies when the socket has not yet opened. */
        private boolean cancelled;
        /** Closing the socket interrupts hello or resume without blocking the display thread. */
        private Runnable abort;

        /** Close a late connection if cancellation won the race.
         * @param close candidate transport cleanup */
        public synchronized void opened(Runnable close) {
            if (cancelled) close.run();
            else abort=close;
        }

        /** Cancel before another login can reuse the screen. */
        public synchronized void cancel() {
            cancelled=true;
            if (abort!=null) abort.run();
            abort=null;
        }

        /** Determine whether this attempt may still send the resume credential.
         * @param until end of the recovery window in monotonic nanoseconds
         * @throws IOException if sending any more data would exceed the active attempt */
        public synchronized void check(long until) throws IOException {
            if (cancelled || System.nanoTime()-until>=0) throw new IOException("Wiederanschluss beendet.");
        }
    }

    /** Identify the matching closure confirmation and preserve an explicit refusal.
     * @param reply correlated server response
     * @return empty on confirmed closure, otherwise the reason to show */
    static String disableFailure(AccountPacket reply) {
        if ("wizard".equals(reply.operation()) && reply.special()!=null
                && "disable".equals(org.jadv.protocol.extension.Wizard.text(reply.special(),"action"))) return "";
        return reply.message().isBlank()?"Magiermodus nicht bestätigt.":reply.message();
    }

    /** Filter invalid and repeated addresses before displaying the history.
     * @param entries untrusted server history
     * @return the first ten distinct validated addresses in visit order */
    public static List<String> recent(List<String> entries) {
        var addresses=new java.util.LinkedHashSet<String>();
        for (String entry:entries) {
            try {
                addresses.add(AccountConnection.endpoint(entry).toString());
                if (addresses.size()==10) break;
            } catch (IllegalArgumentException ignored) {
                // Never display, log or persist an invalid address.
            }
        }
        return List.copyOf(addresses);
    }
}
