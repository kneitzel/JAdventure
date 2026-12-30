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
import java.util.Set;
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
 * {@link #sourcesFor(String, Instant)} for the owner-facing view of each current source at a specific time.
 * An equipment effect includes the exact original piece while an actor effect carries the original actor.
 * Use {@link #retainEquipped(Set)} before progressing a timeline to remove a revoked equipment source.</p>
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
        var identities = new HashSet<SourceKey>();
        if (auras.size() > CAPACITY || auras.stream().anyMatch(aura -> !identities.add(aura.key()))) {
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
        return sourcesFor(owner, now).stream().filter(aura -> !aura.suppressed())
                .map(aura -> new ActiveEffect(aura.kind(), aura.ownSource(), aura.ends())).toList();
    }

    /**
     * Project current and suppressed sources without giving the recipient another player's identifier or order.
     * @param owner canonical identity of the affected character
     * @param now wall time of the authorized read
     * @return detached effect rows, including a display-only source number for a multi-source family
     */
    public List<VisibleAura> sourcesFor(String owner, Instant now) {
        var visible = new ArrayList<VisibleAura>();
        for (Kind kind : Kind.values()) {
            var current = auras.stream().filter(aura -> aura.kind == kind && !now.isBefore(aura.starts) && now.isBefore(aura.ends))
                    .sorted(Comparator.comparing(Aura::starts).thenComparing(Aura::id)).toList();
            var winner = current.stream().min(PRIORITY).orElse(null);
            for (int index = 0; index < current.size(); index++) {
                Aura aura = current.get(index);
                visible.add(new VisibleAura(kind, aura.source.equals(owner), aura.ends, aura.equipment != null,
                        aura != winner, current.size() > 1 ? index + 1 : 0));
            }
        }
        return List.copyOf(visible);
    }

    /** {@return whether the timeline must be checked against the recipient's current equipment} */
    public boolean equipmentBound() {
        return auras.stream().anyMatch(aura -> aura.equipment != null);
    }

    /**
     * Withdraw every equipment effect whose exact supplying piece is no longer available.
     * Actor effects have independent deadlines and remain after their original visit ends.
     * @param equipped currently eligible pieces of the affected character
     * @return remaining immutable timeline
     */
    public CombatEffects retainEquipped(Set<UUID> equipped) {
        var retained = auras.stream().filter(aura -> aura.equipment == null || equipped.contains(aura.equipment)).toList();
        return retained.isEmpty() ? empty() : retained.size() == auras.size() ? this : new CombatEffects(retained);
    }

    /**
     * Check capacity or permit refresh of the exact source's existing effect.
     * @param kind effect family
     * @param source canonical original source
     * @return whether this lasting effect can be installed
     */
    public boolean accepts(Kind kind, String source) {
        return accepts(kind, source, null);
    }

    /**
     * Check capacity using the complete original authority, including its equipment when required.
     * @param kind effect family
     * @param source canonical casting actor
     * @param equipment exact required piece, or null for a portable actor effect
     * @return whether the timeline accepts this new or refreshed source
     */
    public boolean accepts(Kind kind, String source, UUID equipment) {
        var key = new SourceKey(kind, source, equipment);
        return auras.size() < CAPACITY || auras.stream().anyMatch(aura -> aura.key().equals(key));
    }

    /**
     * Install or refresh one effect after settling the old source's deadlines through the new start.
     *
     * <p>Use {@link #accepts(Kind, String, UUID)} before starting a new source when capacity may be
     * exhausted. A refresh with the same source uses its original provenance and keeps an earlier
     * unspent pulse when the interval remains the same.</p>
     * @param aura authorized new effect from the original source
     * @return complete new timeline
     * @throws IllegalArgumentException if the original source still has due work, a new source would exceed capacity,
     *                                  or the refresh would create an invalid schedule
     * @throws NullPointerException if the supplied aura is absent
     */
    public CombatEffects install(Aura aura) {
        Objects.requireNonNull(aura, "aura");
        var next = new ArrayList<>(auras);
        for (int i = 0; i < next.size(); i++) {
            var previous = next.get(i);
            if (previous.key().equals(aura.key())) {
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

    /**
     * Private display entry for one original source of an effect family.
     * @param kind effect family
     * @param ownSource whether the recipient also cast this effect
     * @param ends exclusive display deadline
     * @param equipment whether an equipped piece is the source
     * @param suppressed whether another current source supplies the effective pulses
     * @param sourceSlot deterministic display ordinal when this family has more than one active source, or zero
     */
    public record VisibleAura(Kind kind, boolean ownSource, Instant ends, boolean equipment,
                              boolean suppressed, int sourceSlot) { }

    /**
     * Identity of an independently refreshed effect source.
     * @param kind effect family
     * @param actor original canonical caster
     * @param equipment required piece, or null for a portable actor effect
     */
    private record SourceKey(Kind kind, String actor, UUID equipment) { }

    /** One independently restorable effect together with its original source and next absolute deadline. */
    public static final class Aura extends GameObject {
        /** Effect family used to determine which simultaneous auras compete. */
        @ManualAttributes("kind")
        private final Kind kind;
        /** Canonical character that installed the effect. */
        @ManualAttributes("source")
        private final String source;
        /** Optional exact equipped source, omitted for portable legacy actor effects. */
        @ManualAttributes("sourcePiece")
        private final UUID equipment;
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
         * @throws IllegalArgumentException if source, magnitude or the bounded schedule is invalid
         * @throws NullPointerException if the identity, family, source, visit or start time is absent
         * @throws java.time.DateTimeException if the absolute deadline is outside the supported clock range
         */
        public Aura(UUID id, Kind kind, String source, UUID visit, int magnitude, Instant starts, int periodMillis, int intervals) {
            this(id, kind, source, visit, magnitude, starts, starts.plusMillis((long) periodMillis * intervals),
                    starts.plusMillis(periodMillis), periodMillis, null);
        }

        /**
         * Create a personal effect bound to the exact piece supplying it.
         * @param id original action order
         * @param kind typed effect family
         * @param source original canonical piece owner
         * @param visit exact source visit used to credit pulses
         * @param equipment required equipped piece
         * @param magnitude positive authorized effect size
         * @param starts first active instant
         * @param periodMillis pulse interval
         * @param intervals how many whole intervals the effect lasts
         * @return initial equipment-dependent aura timeline
         * @throws IllegalArgumentException if source, magnitude or the bounded schedule is invalid
         * @throws NullPointerException if the identity, family, source, visit, start time or required piece is absent
         * @throws java.time.DateTimeException if the absolute deadline is outside the supported clock range
         */
        public static Aura fromEquipment(UUID id, Kind kind, String source, UUID visit, UUID equipment, int magnitude,
                                         Instant starts, int periodMillis, int intervals) {
            Objects.requireNonNull(equipment, "effect equipment");
            return new Aura(id, kind, source, visit, magnitude, starts, starts.plusMillis((long) periodMillis * intervals),
                    starts.plusMillis(periodMillis), periodMillis, equipment);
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
                    time(attributes, "ends"), time(attributes, "next"), attributes.require("periodMillis", BigInteger.class).intValueExact(),
                    attributes.map().values().containsKey("sourcePiece")
                            ? UUID.fromString(attributes.require("sourcePiece", String.class)) : null);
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
         * @param equipment optional exact equipped source
         * @throws IllegalArgumentException if the source is not a player, the magnitude is outside 1–1,000,
         *                                  or the pulse interval or cursor falls outside the bounded timeline
         * @throws NullPointerException if a required identity, family, source, visit or clock value is absent
         */
        private Aura(UUID id, Kind kind, String source, UUID visit, int magnitude, Instant starts,
                     Instant ends, Instant next, int periodMillis, UUID equipment) {
            super(id.toString());
            this.kind = Objects.requireNonNull(kind, "effect family");
            this.source = Objects.requireNonNull(source, "effect source");
            this.equipment = equipment;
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

        /** {@return the source identity used for independent refresh and capacity} */
        private SourceKey key() {
            return new SourceKey(kind, source, equipment);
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
            return new Aura(id(), kind, source, visit, magnitude, starts, ends, due, periodMillis, equipment);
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
            return new Aura(id(), kind, source, visit, renewal.magnitude, starts, until, due, renewal.periodMillis, equipment);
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
            if (equipment != null) {
                attributes.put("sourcePiece", equipment.toString());
            }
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
