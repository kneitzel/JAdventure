package de.jadventure.business.world.npc.behavior;

import de.jadventure.model.world.AttributeMap;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;

/**
 * Persist one finite resting or return-regeneration deadline of a placed hunter.
 *
 * <p>The due instant uses the server's wall clock, so reopening an area's snapshot preserves the
 * original deadline even when its logical simulation step starts again. No player or target
 * identity belongs to this snapshot.</p>
 *
 * @param kind exact field phase that owns this deadline
 * @param startedAt server wall time when that interval was scheduled
 * @param dueAt first instant at which the scheduled action can proceed
 */
public record NpcHuntTiming(Kind kind, Instant startedAt, Instant dueAt) {
    /**
     * Check that the time window can be produced by an authorized hunt profile.
     * @throws IllegalArgumentException if the time window is empty, inverted or too long
     */
    public NpcHuntTiming {
        java.util.Objects.requireNonNull(kind, "NPC hunt timing kind");
        var length = Duration.between(startedAt, dueAt);
        if (length.compareTo(Duration.ofSeconds(1)) < 0
                || length.compareTo(Duration.ofSeconds(NpcHuntProfile.MAX_SECONDS)) > 0 || length.getNano() != 0) {
            throw new IllegalArgumentException("huntTiming must use a whole interval within the authored bounds");
        }
    }

    /**
     * Create a deadline at the original wall-clock instant for a validated phase.
     * @param kind exact phase that owns the deadline
     * @param now authoritative current wall time
     * @param seconds configured bounded duration
     * @return immutable deadline for one actor
     */
    public static NpcHuntTiming after(Kind kind, Instant now, int seconds) {
        return new NpcHuntTiming(kind, now, now.plusSeconds(seconds));
    }

    /**
     * Restore the original wall timestamps without starting a new interval.
     * @param attributes validated attributes under the NPC's {@code huntTiming}
     * @return the same scheduled deadline
     * @throws IllegalArgumentException if the fields, kind or timestamps are invalid
     */
    public static NpcHuntTiming read(AttributeMap attributes) {
        if (!attributes.values().keySet().equals(Set.of("kind", "startedAt", "dueAt"))) {
            throw new IllegalArgumentException("huntTiming requires kind, startedAt and dueAt");
        }
        try {
            return new NpcHuntTiming(Kind.valueOf(attributes.require("kind", String.class)),
                    Instant.parse(attributes.require("startedAt", String.class)), Instant.parse(attributes.require("dueAt", String.class)));
        } catch (DateTimeParseException invalidTime) {
            throw new IllegalArgumentException("Invalid huntTiming timestamp", invalidTime);
        }
    }

    /** {@return embedded attributes including the original start and deadline} */
    public AttributeMap attributes() {
        return new AttributeMap(Map.of("kind", kind.name(), "startedAt", startedAt.toString(), "dueAt", dueAt.toString()));
    }

    /** Owner of a running deadline in a particular actor's current field phase. */
    public enum Kind {
        /** End of passive rest after physically reaching home or replacing a defeated occupant. */
        REST,
        /** Next healing tick while returning without reaching home. */
        REGENERATION
    }
}
