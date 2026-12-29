package org.jadv.client.render.quality;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.message.Actor;

/** Visit-local scheduler for skeletal samples. Never advances the actor's confirmed phase. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PUBLIC)
public final class PoseTiming {
    /** Cadence state indexed by the currently released observation. */
    private final Map<String, Sample> samples = new HashMap<>();

    /** Last observed phase and last phase actually applied to the skeleton. */
    @lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
    private static final class Sample {
        /** Most recent animation state, including the bite window. */
        private String action;
        /** Last offered phase, also updated between samples to detect restarts. */
        private double observed;
        /** Last sampled phase in seconds. */
        private double applied;
        /** Time of the last sample, independent of the action clock. */
        private long at;
        /** Whether the previous frame protected this observation. */
        private boolean important;
    }

    /** Accept the actual current phase when the passage of time or a discontinuity requires it.
     * @param actor current display sample of a released actor
     * @param action wire animation state or its visible warning variant
     * @param rate ordinary pose budget in samples per second
     * @param important whether this frame protects the pose
     * @param now monotonic render time in nanoseconds
     * @return whether the skeleton needs the offered phase
     */
    public boolean due(Actor actor, String action, int rate, boolean important, long now) {
        var state = samples.computeIfAbsent(actor.key(), ignored -> new Sample());
        double phase = actor.elapsed();
        boolean immediate = !action.equals(state.action) || phase < state.observed || important && !state.important;
        boolean elapsed = phase != state.applied && now - state.at >= 1_000_000_000L / rate;
        state.action = action;
        state.observed = phase;
        state.important = important;
        if (!immediate && !elapsed) return false;
        state.applied = phase;
        state.at = now;
        return true;
    }

    /** Require a new sample after a body leaves this view or changes its visible outfit.
     * @param key temporary observation key
     */
    public void forget(String key) { samples.remove(key); }

    /** Withdraw every observation absent from the latest released frame.
     * @param visible authorised keys of the current release
     */
    public void retain(Set<String> visible) { samples.keySet().retainAll(visible); }

    /** Reset the entire phase history for this camera. */
    public void clear() { samples.clear(); }
}
