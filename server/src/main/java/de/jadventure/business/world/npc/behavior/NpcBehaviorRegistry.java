package de.jadventure.business.world.npc.behavior;

import de.jadventure.model.world.AttributeMap;

import java.util.Map;
import java.util.Optional;

/**
 * Closed directory mapping NPC behavior IDs to server-supplied implementations.
 *
 * <p>{@link #builtIns()} provides the standard set of supported behavior keys. Use
 * {@link #require(NpcBehaviorId)} for a required implementation, or
 * {@link #fieldRule(NpcBehaviorProgress)} to check whether an actor's behavior supplies field
 * movement. {@link #observeGate(NpcBehaviorProgress, boolean)} applies a validated observation
 * and returns the actor's next progress.</p>
 *
 * @param implementations configured implementations by their typed IDs
 */
public record NpcBehaviorRegistry(Map<NpcBehaviorId, NpcBehavior> implementations) {
    /** Built-in registrations used for NPC creation, snapshots and observations. */
    private static final NpcBehaviorRegistry BUILT_INS = new NpcBehaviorRegistry(Map.of(
            new NpcBehaviorId("npc-behavior:gate-watch"), new GateWatch(),
            new NpcBehaviorId("npc-behavior:patrol-guard"), FieldBehavior.GUARD,
            new NpcBehaviorId("npc-behavior:prey"), FieldBehavior.PREY,
            new NpcBehaviorId("npc-behavior:pack"), FieldBehavior.PACK,
            new NpcBehaviorId("npc-behavior:alpha"), FieldBehavior.ALPHA,
            new NpcBehaviorId("npc-behavior:dragon"), FieldBehavior.DRAGON));

    /** Capture the registered implementations in an immutable directory. */
    public NpcBehaviorRegistry {
        implementations = Map.copyOf(implementations);
    }

    /**
     * Return the registered server implementations.
     * @return directory shared by NPCs
     */
    public static NpcBehaviorRegistry builtIns() {
        return BUILT_INS;
    }

    /**
     * Resolve an implementation from its stable typed address.
     * @param id behavior ID
     * @return registered implementation
     * @throws IllegalArgumentException if the ID is unknown
     */
    public NpcBehavior require(NpcBehaviorId id) {
        NpcBehavior implementation = implementations.get(id);
        if (implementation == null) {
            throw new IllegalArgumentException("Unknown NPC behavior: " + id.value());
        }
        return implementation;
    }

    /**
     * Resolve explicitly registered field behavior while retaining legacy gate-only actors.
     * @param progress saved behavior binding
     * @return typed rule, empty for an implementation without world intents
     */
    public Optional<NpcFieldRule> fieldRule(NpcBehaviorProgress progress) {
        return require(progress.reference().id()) instanceof NpcFieldRule field ? Optional.of(field) : Optional.empty();
    }

    /**
     * Dispatch one observation through the registered implementation.
     * @param progress behavior reference and current NPC state
     * @param open whether the observed gate is open
     * @return the same reference with the next state
     * @throws IllegalArgumentException if the registration is missing or the next state is invalid
     */
    public NpcBehaviorProgress observeGate(NpcBehaviorProgress progress, boolean open) {
        NpcBehaviorReference reference = progress.reference();
        NpcBehavior implementation = require(reference.id());
        implementation.validateParameters(reference.parameters());
        implementation.validateState(reference.parameters(), progress.state());
        AttributeMap state = implementation.observeGate(reference.parameters(), progress.state(), open);
        return new NpcBehaviorProgress(reference, state);
    }
}
