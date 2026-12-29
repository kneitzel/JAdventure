package org.jadv.client.exploration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;

/** Render-thread clock for one uninterrupted visit. Discard on loss of the personal view. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PUBLIC)
public final class Movement {
    /** Current authoritative endpoints by observation key, independent of display order. */
    private final Map<String, Actor> endpoints = new HashMap<>();
    /** Start poses in the current release's order, with all withdrawn details removed. */
    private List<Actor> starts = List.of();
    /** Number of the latest reconstructed view. */
    private long sequence;
    /** Last confirmed step on the server's 20 Hz clock. */
    private long tick;
    /** Local monotonic time of the latest endpoint change, in nanoseconds. */
    private long received;
    /** Delay in seconds, zero for a discontinuity. */
    private double interval;

    /**
     * Sample only the segment ending at this release. Rendering repeatedly never
     * restarts the interval, advances a stopped actor or requests a future step.
     * @param play current validated personal projection
     * @param now monotonic render time in nanoseconds
     * @return immutable display poses in the current frame's order
     */
    public List<Actor> sample(Play play, long now) {
        var actors = play.frame().actors();
        if (sequence != play.sequence()) {
            long steps = play.tick() - tick;
            boolean continuous = sequence != 0 && play.base() == sequence && steps >= 1 && steps <= 2;
            interval = continuous ? Motion.interval(steps) : 0;
            starts = continuous ? starts(actors, "Versetzt".equals(play.frame().notice())) : List.of();
            endpoints.clear();
            for (var actor : actors) endpoints.put(actor.key(), actor);
            received = now;
            tick = play.tick();
            sequence = play.sequence();
        }
        if (interval == 0) return actors;
        double progress = Motion.fraction((now - received) / 1e9, interval);
        if (progress == 1) return actors;
        if (progress == 0) return starts;
        var result = new ArrayList<Actor>(actors.size());
        for (int i = 0; i < actors.size(); i++) {
            result.add(Motion.between(starts.get(i), actors.get(i), progress));
        }
        return List.copyOf(result);
    }

    /**
     * Match only continuous observations. Displacements and new appearances
     * start at their confirmed locations, including a namesake replacing a lost key.
     * @param actors authorised replacement in display order
     * @param relocated personal teleport notice for the controlled actor
     * @return starting poses without retaining old equipment, targets or permissions
     */
    private List<Actor> starts(List<Actor> actors, boolean relocated) {
        var result = new ArrayList<Actor>(actors.size());
        for (var actor : actors) {
            var prior = relocated && actor.observation() == 0 ? null : endpoints.get(actor.key());
            result.add(prior == null || Motion.jump(prior, actor) ? actor : Motion.between(prior, actor, 0));
        }
        return List.copyOf(result);
    }
}
