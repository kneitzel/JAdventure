package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Transport;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Hold the one unconsumed observation offered by the account socket.
 *
 * <p>The socket listener clears the slot on an authority change. A rendering
 * owner consumes only the exact frame it inspected for its visit and release,
 * so a former owner cannot remove the first observation of a newer visit.</p>
 */
final class PersonalViewMailbox {
    /** Waiting frame, or null until the server supplies another observation. */
    private final AtomicReference<Transport> pending = new AtomicReference<>();

    /**
     * Offer a scoped personal observation from the socket listener.
     * @param observation parsed view envelope
     * @return whether the single slot was available
     */
    boolean offer(Transport observation) {
        return pending.compareAndSet(null, observation);
    }

    /**
     * Claim a frame for the renderer that owns its exact authority.
     * @param visit rendering owner's expected visit
     * @param release rendering owner's expected release
     * @return the claimed frame, or null if the slot is empty, foreign or already changed
     */
    Transport take(long visit, long release) {
        Transport observation = pending.get();
        if (observation == null || observation.getVisit() != visit || observation.getRelease() != release) {
            return null;
        }
        return pending.compareAndSet(observation, null) ? observation : null;
    }

    /** Discard a pending observation when its socket authority expires or is replaced. */
    void clear() {
        pending.set(null);
    }
}
