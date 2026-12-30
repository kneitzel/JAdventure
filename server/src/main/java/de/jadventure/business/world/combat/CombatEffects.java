package de.jadventure.business.world.combat;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.Attributes;

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Persistent timeline of source-bound effects, with suppression decided separately at each due instant.
 *
 * <p>Each aura has a source, lifetime and scheduled pulse cursor. {@link #advance(Instant)} accounts for
 * elapsed instants, selects the effective contribution at each scheduled instant and returns the
 * remaining timeline with the pulses that should be applied. Suppressed pulses do not reappear after
 * the stronger effect ends.</p>
 *
 * <p>Advance already due work before {@link #install(Aura)} refreshes or adds an effect. Use
 * {@link #activeFor(String, Instant)} for the owner-facing view at a specific time.</p>
 */
public final class CombatEffects extends GameObject {
    /** Bound the number of independently sourced simultaneous effects on one actor. */
    private static final int CAPACITY = 24;
    /** Compatibility value for a player without old effect attributes. */
    private static final CombatEffects EMPTY = new CombatEffects(List.of());
    /** Higher magnitude wins, followed by earlier creation and the stable original order identity. */
    private static final Comparator<Aura> PRIORITY = Comparator.comparingInt(Aura::magnitude).reversed()
            .thenComparing(Aura::starts).thenComparing(Aura::id);
    /** One chronological cursor per original effect. */
    @ManualAttributes("auras")
    private final List<Aura> auras;

    /**
     * Restore the independently scheduled effects bound to this character.
     * @param attributes saved timeline
     */
    @RestoreConstructor
    CombatEffects(Attributes attributes) {
        this(attributes.objects("auras", Aura.class));
    }

    /**
     * Capture a fully validated timeline.
     * @param auras valid independent cursors
     */
    private CombatEffects(List<Aura> auras) {
        super("combat-effects");
        this.auras = List.copyOf(auras);
        var identities = new HashSet<String>();
        if (auras.size() > CAPACITY || auras.stream().anyMatch(aura -> !identities.add(aura.kind.name() + " " + aura.source))) {
            throw new IllegalArgumentException("Invalid combat effect roster");
        }
    }

    /** @return default for a character without active effects */
    public static CombatEffects empty() {
        return EMPTY;
    }

    /** @return whether the timeline contains nothing to save or evaluate */
    public boolean inactive() {
        return auras.isEmpty();
    }

    /**
     * Read the strongest active effect of each kind with a source label safe for this character.
     * @param owner canonical identity of the affected character
     * @param now wall time of the authorized read
     * @return currently effective kinds and deadlines without foreign identities
     */
    public List<ActiveEffect> activeFor(String owner, Instant now) {
        var active = new ArrayList<ActiveEffect>();
        for (Kind kind : Kind.values()) {
            auras.stream().filter(aura -> aura.kind == kind && !now.isBefore(aura.starts) && now.isBefore(aura.ends))
                    .min(PRIORITY).ifPresent(aura -> active.add(new ActiveEffect(kind, aura.source.equals(owner), aura.ends)));
        }
        return List.copyOf(active);
    }

    /**
     * Check capacity or permit refresh of the exact source's existing effect.
     * @param kind effect family
     * @param source canonical original source
     * @return whether this lasting effect can be installed
     */
    public boolean accepts(Kind kind, String source) {
        return auras.size() < CAPACITY || auras.stream().anyMatch(aura -> aura.kind == kind && aura.source.equals(source));
    }

    /**
     * Install or refresh an effect after already due work has been accounted for.
     * @param aura authorized new effect from the original source
     * @return complete new timeline
     */
    public CombatEffects install(Aura aura) {
        var next = new ArrayList<>(auras);
        for (int i = 0; i < next.size(); i++) {
            var previous = next.get(i);
            if (previous.kind == aura.kind && previous.source.equals(aura.source)) {
                if (!previous.next.isAfter(aura.starts) && !previous.next.isAfter(previous.ends)) {
                    throw new IllegalArgumentException("An earlier due effect must settle before refresh");
                }
                next.set(i, previous.refreshedBy(aura));
                return new CombatEffects(next);
            }
        }
        next.add(aura);
        return new CombatEffects(next);
    }

    /**
     * Resolve all due cursors using only effects eligible at each exact scheduled wall instant.
     * @param until inclusive authoritative wall time
     * @return ordered effective pulses and next durable cursors
     */
    public Advance advance(Instant until) {
        if (inactive()) {
            return new Advance(this, List.of());
        }
        var pending = new ArrayList<>(auras);
        var pulses = new ArrayList<Pulse>();
        for (;;) {
            Instant due = pending.stream().filter(aura -> !aura.next.isAfter(aura.ends))
                    .map(aura -> aura.next).min(Instant::compareTo).orElse(null);
            if (due == null || due.isAfter(until)) {
                break;
            }
            for (Kind kind : Kind.values()) {
                var strongest = pending.stream().filter(aura -> aura.kind == kind
                        && !due.isBefore(aura.starts) && !due.isAfter(aura.ends)).min(PRIORITY).orElse(null);
                if (strongest != null && strongest.next.equals(due)) {
                    pulses.add(new Pulse(strongest.id(), strongest.source, strongest.visit, kind, strongest.magnitude, due));
                }
            }
            pending.replaceAll(aura -> aura.next.equals(due) && !due.isAfter(aura.ends)
                    ? aura.at(due.plusMillis(aura.periodMillis)) : aura);
        }
        pending.removeIf(aura -> !aura.ends.isAfter(until));
        return new Advance(pending.isEmpty() ? empty() : pending.equals(auras) ? this : new CombatEffects(pending), pulses);
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("auras", auras.stream().map(Aura::attributes).toList());
    }

    /** Incompatible effects of the same family suppress each other while both are active. */
    public enum Kind {
        /** Add healing to an authorized living actor. */
        RESTORATION,
        /** Restore the current authorized technique pool to its own capacity. */
        RESOURCE
    }

    /**
     * Read-only effect information for the exact authorized owner.
     * @param kind active effect family
     * @param ownSource whether the affected character was also the source
     * @param ends exclusive display deadline
     */
    public record ActiveEffect(Kind kind, boolean ownSource, Instant ends) { }

    /** One independently restorable effect together with its original source and next absolute deadline. */
    public static final class Aura extends GameObject {
        /** Effect family used to determine which simultaneous auras compete. */
        @ManualAttributes("kind")
        private final Kind kind;
        /** Canonical character that installed the effect. */
        @ManualAttributes("source")
        private final String source;
        /** Exact source visit used to credit pulses to the original admission. */
        @ManualAttributes("visit")
        private final UUID visit;
        /** Authorized amount delivered by a pulse. */
        @ManualAttributes("magnitude")
        private final int magnitude;
        /** First instant at which this aura can suppress another of the same kind. */
        @ManualAttributes("starts")
        private final Instant starts;
        /** Last eligible pulse instant. */
        @ManualAttributes("ends")
        private final Instant ends;
        /** Absolute cursor for the earliest pulse not yet accounted for. */
        @ManualAttributes("next")
        private final Instant next;
        /** Time in milliseconds between scheduled pulses. */
        @ManualAttributes("periodMillis")
        private final int periodMillis;

        /**
         * Construct the initial phase with the first due pulse exactly one interval after application.
         * @param id original action order
         * @param kind typed effect family
         * @param source original canonical actor identity
         * @param visit exact source token for credit during that same live visit
         * @param magnitude positive authorized effect size
         * @param starts first active instant
         * @param periodMillis pulse interval
         * @param intervals how many whole intervals the effect lasts
         */
        public Aura(UUID id, Kind kind, String source, UUID visit, int magnitude, Instant starts, int periodMillis, int intervals) {
            this(id, kind, source, visit, magnitude, starts, starts.plusMillis((long) periodMillis * intervals),
                    starts.plusMillis(periodMillis), periodMillis);
        }

        /**
         * Restore a validated original source and one absolute pulse cursor.
         * @param attributes saved effect attributes
         */
        @RestoreConstructor
        Aura(Attributes attributes) {
            this(UUID.fromString(attributes.require("name", String.class)), Kind.valueOf(attributes.require("kind", String.class)),
                    attributes.require("source", String.class), UUID.fromString(attributes.require("visit", String.class)),
                    attributes.require("magnitude", BigInteger.class).intValueExact(), time(attributes, "starts"),
                    time(attributes, "ends"), time(attributes, "next"), attributes.require("periodMillis", BigInteger.class).intValueExact());
        }

        /**
         * Construct one checked timeline from complete initial, restored or advanced state.
         * @param id original action order
         * @param kind effect family
         * @param source canonical actor identity
         * @param visit exact source visit
         * @param magnitude authorized amount of each pulse
         * @param starts original active boundary
         * @param ends last eligible pulse instant
         * @param next current absolute pulse cursor
         * @param periodMillis milliseconds between scheduled pulses
         * @throws IllegalArgumentException if the source, timing or magnitude is outside the supported bounds
         */
        private Aura(UUID id, Kind kind, String source, UUID visit, int magnitude, Instant starts,
                     Instant ends, Instant next, int periodMillis) {
            super(id.toString());
            this.kind = Objects.requireNonNull(kind, "effect family");
            this.source = Objects.requireNonNull(source, "effect source");
            this.visit = Objects.requireNonNull(visit, "effect visit");
            this.magnitude = magnitude;
            this.starts = starts;
            this.ends = ends;
            this.next = next;
            this.periodMillis = periodMillis;
            if (!source.startsWith("player:") || source.length() > 160 || magnitude < 1 || magnitude > 1_000
                    || periodMillis < 50 || periodMillis > 60_000 || Duration.between(starts, ends).compareTo(Duration.ofMillis(periodMillis)) < 0
                    || Duration.between(starts, ends).compareTo(Duration.ofMillis(60L * periodMillis)) > 0
                    || !next.isAfter(starts) || next.isAfter(ends.plusMillis(periodMillis))) {
                throw new IllegalArgumentException("Invalid bounded combat effect timeline");
            }
        }

        /**
         * Recover the original action order from the inherited name.
         * @return exact action UUID
         */
        private UUID id() { return UUID.fromString(name()); }

        /**
         * Read the effect size used to rank competing auras.
         * @return amount of an effective pulse
         */
        private int magnitude() { return magnitude; }

        /**
         * Read the original start used to resolve equally strong effects.
         * @return first active instant
         */
        private Instant starts() { return starts; }

        /**
         * Replace the due cursor while preserving original provenance.
         * @param due next instant to account for
         * @return the advanced timeline entry
         */
        private Aura at(Instant due) {
            return new Aura(id(), kind, source, visit, magnitude, starts, ends, due, periodMillis);
        }

        /**
         * Refresh a compatible same-source effect while retaining original provenance and any earlier future cursor.
         * @param renewal approved increase or extension
         * @return renewed effect bounded to at most sixty original intervals
         */
        private Aura refreshedBy(Aura renewal) {
            Instant due = periodMillis == renewal.periodMillis && next.isBefore(renewal.next) ? next : renewal.next;
            Instant cap = starts.plusMillis(60L * renewal.periodMillis);
            Instant until = renewal.ends.isBefore(cap) ? renewal.ends : cap;
            return new Aura(id(), kind, source, visit, renewal.magnitude, starts, until, due, renewal.periodMillis);
        }

        /**
         * Decode an absolute timeline boundary.
         * @param attributes saved aura attributes
         * @param name required attribute key
         * @return stored instant
         */
        private static Instant time(Attributes attributes, String name) {
            return Instant.parse(attributes.require(name, String.class));
        }

        /** {@inheritDoc} */
        @Override
        protected void writeAttributes(Map<String, Object> attributes) {
            super.writeAttributes(attributes);
            attributes.put("kind", kind.name());
            attributes.put("source", source);
            attributes.put("visit", visit.toString());
            attributes.put("magnitude", magnitude);
            attributes.put("starts", starts.toString());
            attributes.put("ends", ends.toString());
            attributes.put("next", next.toString());
            attributes.put("periodMillis", periodMillis);
        }
    }

    /**
     * One effective pulse, distinct from an inactive or suppressed deadline.
     * @param id original order
     * @param source canonical original actor
     * @param visit exact source visit used for current credit only
     * @param kind active effect family
     * @param amount effective source magnitude before resource bounds
     * @param due original wall deadline
     */
    public record Pulse(UUID id, String source, UUID visit, Kind kind, int amount, Instant due) { }

    /**
     * Complete next timeline and effects associated with the covered elapsed time.
     * @param remaining next immutable timeline
     * @param pulses ordered approved pulses
     */
    public record Advance(CombatEffects remaining, List<Pulse> pulses) {
        /** Hold an independently immutable pulse list. */
        public Advance {
            pulses = List.copyOf(pulses);
        }
    }
}
