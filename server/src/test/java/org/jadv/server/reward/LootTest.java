package org.jadv.server.reward;

import org.jadv.server.reward.model.Loot;

import de.jadventure.world.inventory.Craft.Quality;
import de.jadventure.world.inventory.Gear.Profession;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exact tier thresholds, independent roll counts and coverage. */
@Tag("JADV-101")
final class LootTest {
    /** Created by JUnit. */
    LootTest() {}
    /** Personal identity. */
    private final UUID me=UUID.randomUUID();

    /** Admission identity selects the victory stream independently of worker order.
     * @throws Exception on interrupted workers or missing outcome */
    @Test @Tag("JADV-153") void replay() throws Exception {
        var attempt=new UUID(1,2);
        var expected=Loot.BOSS.roll(me,Profession.MAGE,Map.of(me,0),Rewards.draws(37,attempt));
        assertNotNull(expected);
        try (var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var unrelated=workers.submit(()->Rewards.draws(37,new UUID(1,3)).nextLong());
            var repeated=workers.submit(()->Loot.BOSS.roll(me,Profession.MAGE,Map.of(me,0),Rewards.draws(37,attempt)));
            assertEquals(expected,repeated.get(3,java.util.concurrent.TimeUnit.SECONDS));
            assertNotEquals(Rewards.draws(37,attempt).nextLong(),unrelated.get(3,java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    /** Five gold filters plus silver and gold. */
    @Test void six() {
        var circle=new HashMap<UUID,Integer>();
        for (int i=0;i<5;i++) circle.put(UUID.randomUUID(),5);
        var gold=circle.keySet().iterator().next();
        circle.put(me,4);
        assertArrayEquals(new int[]{0,0,0,0,9900,1040},Loot.ORDINARY.distribution(me,circle));
        assertArrayEquals(new int[]{0,0,0,0,0,1040},Loot.ORDINARY.distribution(gold,circle));
        circle.put(me,5);
        assertEquals(1050,Loot.ORDINARY.distribution(me,circle)[5]);
        assertEquals(1000,Loot.ORDINARY.distribution(me,Map.of(me,5))[5]);
    }

    /** Budget and zero chance hold even with complete refusal. */
    @Test void limits() {
        var circle=Map.of(me,0,UUID.randomUUID(),6);
        assertArrayEquals(new int[]{194000,291000,110000,44000,9900,1100},Loot.ORDINARY.distribution(me,circle));
        assertArrayEquals(new int[]{0,0,500000,350000,140000,10000},Loot.BOSS.distribution(me,circle));
        var tight=new Loot.Table(List.of(0,100,0,200000,400000,0),Loot.BOSS.options());
        assertArrayEquals(new int[]{0,0,0,200033,400067,0},tight.distribution(me,circle));
        assertThrows(IllegalArgumentException.class,()->tight.distribution(me,Map.of()));
    }

    /** Reach every tier exactly once for each class. */
    @Test void all() {
        for (var job:Profession.values()) for (var quality:Quality.values()) {
            int mark=Loot.ORDINARY.chances().subList(0,quality.ordinal()).stream().mapToInt(Integer::intValue).sum();
            var rng=new java.util.Random(1) {
                @Override public int nextInt(int bound) { return mark; }
                @Override public long nextLong(long bound) { return bound-1; }
            };
            var drop=Loot.ORDINARY.roll(me,job,Map.of(me,0),rng);
            assertEquals(quality,drop.craft().quality());
            assertEquals(switch (job) {
                case MAGE,PRIEST -> "chest";
                case ROGUE,WARRIOR,PALADIN -> "sword";
            },drop.type());
        }
        assertThrows(IllegalArgumentException.class,()->Loot.series("cloth","sword","Klinge"));
        var cloth=Loot.ORDINARY.options().getFirst();
        var missing=new HashMap<>(cloth.variants());
        missing.remove(Quality.LEGENDARY);
        var family=new Loot.Option("cloth","chest",missing,1);
        assertThrows(IllegalArgumentException.class,()->new Loot.Table(Loot.BOSS.chances(),
                List.of(family,Loot.series("leather","legs","Hose"))));
        var rng=new java.util.Random(1);
        assertNull(Loot.BOSS.roll(me,Profession.MAGE,Map.of(me,6),rng));
        var same=new java.util.Random(1);
        same.nextInt(Loot.ALL);
        assertEquals(same.nextLong(),rng.nextLong());
    }
}
