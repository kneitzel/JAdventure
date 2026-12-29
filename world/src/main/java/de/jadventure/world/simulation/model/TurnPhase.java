package de.jadventure.world.simulation.model;

/** Fixed order of authoritative work in a local level. */
public enum TurnPhase {
    /** Freeze accepted input. */
    INPUT,
    /** Resolve real and simulated time limits. */
    DEADLINES,
    /** Validate intentions and reserve resources. */
    INTENTIONS,
    /** Advance actors and update indexes. */
    MOTION,
    /** Resolve simultaneous actions. */
    EFFECTS,
    /** Settle local consequences. */
    COMPLETION;

    /** Authoritative turns per second. */
    public static final int HZ = 20;
    /** Logical milliseconds per turn, independent of scheduler lag. */
    public static final int STEP_MILLIS = 1000 / HZ;
}
