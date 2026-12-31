package de.jadventure.business.world.reward;

import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.item.EquipmentValue.Quality;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verify a complete authored probability table, independent grade and variant draws, and a bounded waiver. */
class NpcLootTest {
    /** Reject missing grades, positive grades without all classes, and a missing part of the denominator. */
    @Test
    @Tag("JADV-229/K")
    void checksPublishedQualityAndClassWeights() {
        var complete = grades();
        var choices = List.of(any(Quality.WHITE, "white"), any(Quality.GREEN, "green"));
        new NpcLoot.Source("one", 100_000, complete, choices);
        var missing = new EnumMap<>(complete);
        missing.remove(Quality.GOLD);
        assertThrows(IllegalArgumentException.class, () -> new NpcLoot.Source("one", 100_000, missing, choices));
        assertThrows(IllegalArgumentException.class, () -> new NpcLoot.Source("one", 99_999, complete, choices));
        assertThrows(IllegalArgumentException.class, () -> new NpcLoot.Source("one", 100_000, complete,
                List.of(any(Quality.GREEN, "green"), new NpcLoot.Choice(Quality.WHITE, "item:mage", Set.of(Profession.MAGE), 3))));
    }

    /** Draw one grade and then a compatible item. Empty, declined and zero portions never roll a substitute. */
    @Test
    @Tag("JADV-229/K")
    void oneQualityDrawPrecedesOneClassCompatibleVariant() {
        var source = new NpcLoot.Source("one", 100_000, grades(), List.of(any(Quality.WHITE, "white"),
                new NpcLoot.Choice(Quality.WHITE, "item:mage", Set.of(Profession.MAGE), 3), any(Quality.GREEN, "green")));
        var mage = new Draws(0, 3);
        assertEquals("item:mage", source.roll(Profession.MAGE, 0, List.of(), mage).orElseThrow().template());
        assertEquals(2, mage.used());
        var warrior = new Draws(0, 0);
        assertEquals("item:white", source.roll(Profession.WARRIOR, 0, List.of(), warrior).orElseThrow().template());
        var empty = new Draws(950_000);
        assertTrue(source.roll(Profession.MAGE, 0, List.of(), empty).isEmpty());
        assertEquals(1, empty.used());
        var waived = new Draws(0);
        assertTrue(source.roll(Profession.MAGE, NpcLoot.DECLINE_ALL, List.of(0), waived).isEmpty());
        assertEquals(1, waived.used());
        assertEquals(100_000, source.distribution(0, List.of()).get(Quality.GREEN.ordinal()));
        assertEquals(110_000, source.distribution(0, List.of(NpcLoot.DECLINE_ALL)).get(Quality.GREEN.ordinal()));
        assertEquals(0, source.distribution(0, List.of(NpcLoot.DECLINE_ALL)).get(Quality.GOLD.ordinal()));
    }

    /** @return an explicit weight for each grade, including unused grades */
    private static EnumMap<Quality, Integer> grades() {
        var grades = new EnumMap<Quality, Integer>(Quality.class);
        for (Quality quality : Quality.values()) {
            grades.put(quality, 0);
        }
        grades.put(Quality.WHITE, 800_000);
        grades.put(Quality.GREEN, 100_000);
        return grades;
    }

    /**
     * Make a reusable variant available to all classes.
     * @param grade confirmed grade
     * @param key exact item template's unprefixed author key
     * @return checked alternative for this test
     */
    private static NpcLoot.Choice any(Quality grade, String key) {
        return new NpcLoot.Choice(grade, "item:" + key, Set.of(), 1);
    }

    /** Fixed discrete roll source that fails immediately if a source draws more often than expected. */
    private static final class Draws implements RandomGenerator {
        /** Input draws in expected call order. */
        private final int[] values;
        /** Number of consumed slots. */
        private int index;

        /** @param values successive original marks */
        private Draws(int... values) {
            this.values = values.clone();
        }

        /** @return consumed number of draws */
        private int used() {
            return index;
        }

        /** {@inheritDoc} */
        @Override
        public int nextInt(int bound) {
            int value = values[index++];
            assertTrue(value >= 0 && value < bound);
            return value;
        }

        /** {@inheritDoc} */
        @Override
        public long nextLong() {
            throw new AssertionError("Expected bounded marks");
        }
    }
}
