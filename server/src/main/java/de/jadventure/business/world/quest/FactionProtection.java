package de.jadventure.business.world.quest;

import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.Map;

/**
 * Authored protection terms copied into each incarnation of a protected resident.
 * @param faction faction which identifies and records a recognized offence
 * @param standingLoss permanent amount deducted once from the offender's standing
 * @param restitution exact minor currency units that can close this local incident
 */
public record FactionProtection(String faction, int standingLoss, long restitution) {
    /** Validate the rule before the resident can be placed. */
    public FactionProtection {
        QuestDefinition.requireKey(faction);
        if (standingLoss < 1 || standingLoss > 1000 || restitution < 0) {
            throw new IllegalArgumentException("Invalid faction protection terms");
        }
    }

    /** {@return portable rule attributes for the NPC template or incarnation} */
    public AttributeMap attributes() {
        return new AttributeMap(Map.of("faction", faction, "standingLoss", standingLoss, "restitution", restitution));
    }

    /**
     * Restore the immutable terms used by this exact incarnation.
     * @param attributes saved authored protection fields
     * @return validated terms
     */
    public static FactionProtection read(AttributeMap attributes) {
        return new FactionProtection(attributes.require("faction", String.class),
                attributes.require("standingLoss", BigInteger.class).intValueExact(),
                attributes.require("restitution", BigInteger.class).longValueExact());
    }
}
