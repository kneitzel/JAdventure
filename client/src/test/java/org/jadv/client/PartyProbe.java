package org.jadv.client;

import org.jadv.protocol.connection.AccountConnection;

import static org.jadv.protocol.extension.Wizard.*;

/** JADV-132. Exercise access withdrawal and recovery using the other member's own connection. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class PartyProbe {
    /** Current phase of one controlled member absence. */
    private enum Phase {
        /** Both players are present. */
        PRESENT,
        /** Expect the partner to observe a lost connection. */
        LEAVING,
        /** The observer verified the withdrawal. */
        HIDDEN,
        /** The member resumed and received a matching receipt. */
        RETURNING
    }

    /** Shared transitions are protected by this monitor, never held over a network request. */
    private Phase phase=Phase.PRESENT;
    /** Number of the observer, valid during a controlled absence. */
    private int observer;
    /** Additional probes and completed pairs of acknowledgements. */
    private int probes,cycles;

    /** Mark a single planned interruption.
     * @param other guest who stays online */
    synchronized void observing(int other) {
        if (phase!=Phase.PRESENT) throw new AssertionError("Overlapping absences");
        observer=other;
        phase=Phase.LEAVING;
    }

    /** Await an observed withdrawal before reconnecting.
     * @throws InterruptedException on worker shutdown */
    synchronized void awaitOffline() throws InterruptedException { await(Phase.HIDDEN); }

    /** Require the observer to recover access before ending this cycle.
     * @throws InterruptedException on worker shutdown */
    synchronized void awaitReturn() throws InterruptedException {
        phase=Phase.RETURNING;
        await(Phase.PRESENT);
    }

    /** Wait under a bounded monotonic budget.
     * @param expected required state
     * @throws InterruptedException on worker shutdown */
    private void await(Phase expected) throws InterruptedException {
        long until=System.nanoTime()+2_000_000_000L;
        while (phase!=expected) {
            if (System.nanoTime()-until>=0) throw new AssertionError("Missing party transition "+expected);
            wait(25);
        }
    }

    /** Request a supplementary read on the observing device only.
     * @param index guest number
     * @return whether the observer must check visibility */
    synchronized boolean needsCheck(int index) {
        if (index!=observer || phase!=Phase.LEAVING && phase!=Phase.RETURNING) return false;
        probes++;
        return true;
    }

    /** Check the public status and the complete position grant on an ordinary or extra read.
     * @param socket observer's connection
     * @param index guest number
     * @throws java.io.IOException on exchange failure */
    void read(AccountConnection socket,int index) throws java.io.IOException {
        var social=socket.social(data("action","read"));
        if (!"social".equals(social.operation()) || social.special()==null) throw new AssertionError("Group read "+index);
        check(rows(social.special(),"members"),index);
    }

    /** A disconnected member must have neither coordinate. Both must reappear on return.
     * @param members actual group projection
     * @param index viewer
     * @throws AssertionError on a hidden, disclosed or missing member outside its expected state */
    synchronized void check(java.util.List<com.google.protobuf.Struct> members,int index) {
        if (members.size()!=2 || !members.stream().map(m->text(m,"name")).collect(java.util.stream.Collectors.toSet())
                .equals(java.util.Set.of("Guest6","Guest7"))) throw new AssertionError("Unexpected party members");
        boolean hidden=false;
        for (var member:members) {
            boolean offline="Getrennt".equals(text(member,"state"));
            if (offline && (phase==Phase.PRESENT || observer!=index || ("Guest"+index).equals(text(member,"name")))
                    || !offline && !"Online".equals(text(member,"state"))
                    || member.containsFields("x")==offline || member.containsFields("y")==offline)
                throw new AssertionError("Invalid party visibility "+index+" "+phase);
            hidden|=offline;
        }
        if (index!=observer) return;
        if (hidden && phase==Phase.LEAVING) phase=Phase.HIDDEN;
        if (!hidden && phase==Phase.RETURNING) {
            phase=Phase.PRESENT;
            cycles++;
        }
        notifyAll();
    }

    /** Check all observed disconnects and returns.
     * @param expected planned arrivals */
    synchronized void report(int expected) {
        if (phase!=Phase.PRESENT || cycles!=expected) throw new AssertionError("Party probes incomplete");
        System.out.printf("partyVisibility hidden=%d restored=%d extraReads=%d%n",cycles,cycles,probes);
    }
}
