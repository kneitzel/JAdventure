package de.jadventure.business.world.combat;

import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.RestoreDefault;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;


/**
 * Authored NPC protections and the independently consumed absorption budget of a living NPC.
 *
 * <p>A placed NPC captures the authored defense. {@link #rate(boolean, boolean)} turns that state
 * into the damage resolver's input for an attack category and the availability of the protector.
 * {@link #spend(int)} returns the independently staged remaining shield budget following an impact.</p>
 */
public final class NpcDefense extends GameObject {
    /** Default for existing definitions and saved NPCs. */
    private static final NpcDefense NONE = new NpcDefense(0, 0, 0, 0, 0, "", 0);

    /** All-damage passive reduction in basis points. */
    @RestoreDefault(value = "0", acceptNull = true)
    @StoredAttribute("passive")
    private final int passive;
    /** Reduction specific to physical attacks. */
    @RestoreDefault(value = "0", acceptNull = true)
    @StoredAttribute("armor")
    private final int armor;
    /** Reduction specific to magical attacks. */
    @RestoreDefault(value = "0", acceptNull = true)
    @StoredAttribute("resistance")
    private final int resistance;
    /** Absorption units still available on this particular NPC. */
    @RestoreDefault(value = "0", acceptNull = true)
    @StoredAttribute("absorption")
    private final int absorption;
    /** Fraction diverted if the separate protector is available. */
    @RestoreDefault(value = "0", acceptNull = true)
    @StoredAttribute("diversion")
    private final int diversion;
    /** Local map placement of the separate protector, empty when unconfigured. */
    @RestoreDefault(value = "", omit = true, acceptNull = true)
    @StoredAttribute("protector")
    private final String protector;
    /** Fraction of effective damage reflected to the source. */
    @RestoreDefault(value = "0", acceptNull = true)
    @StoredAttribute("reflection")
    private final int reflection;

    /**
     * Construct one authored protection profile or detached remaining budget.
     * @param passive shared passive reduction
     * @param armor physical reduction
     * @param resistance magical reduction
     * @param absorption available shield units
     * @param diversion fraction redirected
     * @param protector local protector placement or empty
     * @param reflection fraction reflected to the attacker
     */
    @RestoreConstructor(derivedKeys = {"name", "stackSize"})
    public NpcDefense(int passive, int armor, int resistance, int absorption, int diversion, String protector, int reflection) {
        super("npc-defense");
        new DamageResolution.Defense(false, passive, 0, armor, resistance, !protector.isEmpty(), diversion, absorption, reflection);
        if (diversion == 0 ? !protector.isEmpty() : !protector.matches("[a-z0-9][a-z0-9_-]{0,79}")) {
            throw new IllegalArgumentException("Invalid protector placement");
        }
        this.passive = passive;
        this.armor = armor;
        this.resistance = resistance;
        this.absorption = absorption;
        this.diversion = diversion;
        this.protector = protector;
        this.reflection = reflection;
    }

    /** @return passive avoidance */
    int passive() {
        return passive;
    }

    /** @return physical armor */
    int armor() {
        return armor;
    }

    /** @return magical resistance */
    int resistance() {
        return resistance;
    }

    /** @return fraction diverted to the linked protector */
    int diversion() {
        return diversion;
    }

    /** @return default defense for NPCs without a configured profile */
    public static NpcDefense none() {
        return NONE;
    }

    /** @return whether the default-free profile may be omitted from an NPC snapshot */
    public boolean empty() {
        return passive == 0 && armor == 0 && resistance == 0 && absorption == 0 && diversion == 0 && reflection == 0;
    }

    /** @return map placement ID of the potential protector, or an empty string */
    public String protector() {
        return protector;
    }

    /** @return configured basis-point share reflected from actually allocated damage */
    public int reflection() {
        return reflection;
    }

    /** @return remaining absorption units for this person */
    public int absorption() {
        return absorption;
    }

    /**
     * Rate the one applicable mitigation category against the exact currently available protector.
     * @param magical whether armor gives way to magical resistance
     * @param protectedByAlly whether the exact distinct protector is eligible in this phase
     * @return detached inputs for simultaneous damage evaluation
     */
    public DamageResolution.Defense rate(boolean magical, boolean protectedByAlly) {
        return new DamageResolution.Defense(false, passive, 0, magical ? 0 : armor, magical ? resistance : 0,
                protectedByAlly, diversion, absorption, reflection);
    }

    /**
     * Stage the remaining shield budget following an independently validated impact.
     * @param used exact absorbed units
     * @return complete revised profile including the unchanged authored protections
     */
    public NpcDefense spend(int used) {
        if (used < 0 || used > absorption) {
            throw new IllegalArgumentException("Absorption exceeds the confirmed shield");
        }
        return used == 0 ? this : new NpcDefense(passive, armor, resistance, absorption - used, diversion, protector, reflection);
    }

}
