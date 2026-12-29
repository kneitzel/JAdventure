package de.jadventure.world.combat.model;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Verifies the configured signed adjustment once, before the damage pipeline. */
@Tag("JADV-193")
final class CombatLevelsTest {
    /** @throws IOException if the current bundled profile cannot be loaded */
    @Test
    void appliesTheEffectiveProfileInBothDirectionsAndAtBounds() throws IOException {
        var world=WorldProject.read(Path.of("..","content","JAdventure"));
        var balance=world.definitions().getFirst().data().path("balance").asText();
        var definition=world.resolve(WorldProject.Kind.BALANCING,balance).definition();
        var factors=CombatLevels.fromProfile(ContentGraph.check(world).effective(definition.id()).values().path("combat"));
        assertEquals(11000,factors.basisPoints(5,3));
        assertEquals(9000,factors.basisPoints(3,5));
        assertEquals(10000,factors.basisPoints(5,5));
        assertEquals(13000,factors.basisPoints(Integer.MAX_VALUE,1));
        assertEquals(7000,factors.basisPoints(1,Integer.MAX_VALUE));
    }

    /** Sub-basis-point terms accumulate before rounding and the result cannot assign negative damage. */
    @Test
    void roundsAfterTheLevelDifferenceAndKeepsAZeroFactorValid() {
        var profile=JsonNodeFactory.instance.objectNode().put("damageStep",new BigDecimal("0.00004"));
        assertEquals(10000,CombatLevels.fromProfile(profile).basisPoints(2,1));
        assertEquals(10001,CombatLevels.fromProfile(profile).basisPoints(3,1));
        profile.put("damageStep",1).put("cap",3);
        assertEquals(0,CombatLevels.fromProfile(profile).basisPoints(1,8));
        profile.put("damageStep",0);
        assertEquals(10000,CombatLevels.fromProfile(profile).basisPoints(1,8));
        profile.put("cap",-1);
        assertThrows(IllegalArgumentException.class,()->CombatLevels.fromProfile(profile));
    }

    /** The engine's fixed range avoids materializing enormous decimal exponents. */
    @Test
    void boundsVeryLargeFactorsBeforeConvertingThemToGameUnits() {
        var profile=JsonNodeFactory.instance.objectNode()
                .put("damageStep",new BigDecimal("1E+2147483464"))
                .put("cap",new BigDecimal("1E+2147483464"));
        var large=CombatLevels.fromProfile(profile);
        assertEquals(Integer.MAX_VALUE,large.basisPoints(5,3));
        assertEquals(0,large.basisPoints(3,5));
        profile.put("damageStep",new BigDecimal("1E-2147483464"));
        assertEquals(10000,CombatLevels.fromProfile(profile).basisPoints(5,3));
    }
}
