package de.jadventure.facade.account;

/**
 * Bound unsolicited view delivery to one unapplied observation for an exact admission.
 *
 * <p>The account worker calls {@link #ready(long)} before producing a view and
 * {@link #issued(long)} before handing it to the socket context. A matching
 * {@link #feedback(long, long, boolean) confirmation} advances the applied basis.
 * The socket context can release an unsent frame when the transport is backed up.
 * The account worker still controls projection and all account command ordering.</p>
 */
final class PersonalViewDelivery {
    /** Current visit and release wire number. */
    private long scope;
    /** Last sequence explicitly applied by this visit, or zero for a fresh baseline. */
    private long base;
    /** Sole unapplied sequence, or zero when a new frame can be issued. */
    private long outstanding;
    /** Whether the world advanced or a fresh baseline is required. */
    private boolean due;

    /**
     * Select the active admission and determine whether it has delivery credit.
     * @param visit strictly positive exact admission
     * @return whether one observation can now be issued
     */
    synchronized boolean ready(long visit) {
        if (scope != visit) {
            scope = visit;
            base = 0;
            outstanding = 0;
            due = true;
        }
        return visit > 0 && outstanding == 0 && due;
    }

    /** Coalesce any number of world changes until the receiver can use another observation. */
    synchronized void changed() {
        due = true;
    }

    /** {@return the applied sequence to use when constructing the next observation} */
    synchronized long base() {
        return base;
    }

    /**
     * Consume the admission's single delivery slot.
     * @param sequence positive issued view sequence
     */
    synchronized void issued(long sequence) {
        outstanding = sequence;
        due = false;
    }

    /**
     * Accept only feedback for this admission's issued observation.
     * An explicit rebuild also accepts the last applied sequence when delivery is idle.
     * @param visit claimed admission
     * @param sequence acknowledged or discarded sequence
     * @param rebuild whether the client needs a new filtered baseline
     * @return whether the feedback changed the admission's delivery state
     */
    synchronized boolean feedback(long visit, long sequence, boolean rebuild) {
        if (scope != visit || sequence <= 0
                || sequence != outstanding && !(rebuild && outstanding == 0 && sequence == base)) {
            return false;
        }
        base = rebuild ? 0 : sequence;
        outstanding = 0;
        due |= rebuild;
        return true;
    }

    /**
     * Release delivery credit when the socket has not accepted this observation.
     * The old applied basis stays intact so the projector can generate a fresh baseline.
     * @param visit originally queued admission
     * @param sequence originally queued observation
     */
    synchronized void unsent(long visit, long sequence) {
        if (scope == visit && outstanding == sequence) {
            outstanding = 0;
            due = true;
        }
    }
}
