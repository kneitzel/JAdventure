package org.jadv.protocol.model;

/** Closed visual families released only for a personally observed animal appearance. */
public enum AnimalAppearance {
    /** Settlement hare. */ HARE("hare"),
    /** Settlement rat. */ RAT("rat"),
    /** Settlement wolf. */ WOLF("wolf"),
    /** Larger alpha variant. */ ALPHA("alpha");

    /** Current resident attack windup in simulation steps. */
    public static final int WINDUP_STEPS=8;
    /** Current resident attack recovery after contact in simulation steps. */
    public static final int RECOVERY_STEPS=16;
    /** Reaction and collapse presentation lengths in simulation steps. */
    public static final int HIT_STEPS=8, DEATH_STEPS=20;
    /** Current resident attack windup in seconds, sampled from the server's 20 Hz pose. */
    public static final double CONTACT_SECONDS=WINDUP_STEPS/20.0;
    /** Current resident attack recovery after contact in seconds. */
    public static final double RECOVERY_SECONDS=RECOVERY_STEPS/20.0;
    /** Reaction and collapse presentation lengths in seconds. */
    public static final double HIT_SECONDS=HIT_STEPS/20.0, DEATH_SECONDS=DEATH_STEPS/20.0;

    /** Stable public appearance key, independent of NPC or observation identity. */
    private final String key;

    /** @param key exact visual family */
    AnimalAppearance(String key) { this.key=key; }

    /** @return exact public artwork key */
    public String key() { return key; }

    /**
     * @param key stable non-localized visual family
     * @return matching artwork, or null when there is no approved animal appearance
     */
    public static AnimalAppearance find(String key) {
        return switch (key) {
            case "hare" -> HARE;
            case "rat" -> RAT;
            case "wolf" -> WOLF;
            case "alpha" -> ALPHA;
            case null, default -> null;
        };
    }
}
