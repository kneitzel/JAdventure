package org.jadv.server.reward;

import org.jadv.server.reward.model.LootValue;

import org.jadv.server.reward.model.Loot;

import de.jadventure.world.content.WorldProject;
import de.jadventure.world.inventory.Gear.Profession;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.server.content.projection.AuthoredStartup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Values the same personal loot distribution used for ordinary account rewards. */
@Tag("JADV-197") @Tag("JADV-176")
final class AuthoredLootValueTest {
    /** @throws Exception on unreadable or invalid released definition */
    @Test
    void exactHareValueAndIndependentIndividualLimit() throws Exception {
        var world=WorldProject.read(Path.of("..","content","JAdventure"));
        var definition=world.resolve(WorldProject.Kind.LOOT_TABLES,"loot:Settlements/Hare").definition();
        var table=AuthoredStartup.check(world).loot().tables().get(definition.id());
        var exact=Game.JSON.readTree("{\"expectedCopper\":0.36,\"maxItemCopper\":3,\"maxItemLevel\":1}");
        var onlyTooValuable=Game.JSON.readTree("{\"expectedCopper\":1,\"maxItemCopper\":2}");
        var onlyMeanTooHigh=Game.JSON.readTree("{\"expectedCopper\":0.35,\"maxItemCopper\":3}");
        for (var job:Profession.values()) {
            var value=table.valuation(job);
            assertEquals(0,new BigDecimal("0.36").compareTo(value.standard()));
            assertEquals(value.standard(),value.ceiling());
        }
        table.check("HARE",1,exact);
        assertTrue(assertThrows(IllegalArgumentException.class,()->table.check("HARE",1,onlyTooValuable))
                .getMessage().contains("Einzelfund"));
        assertTrue(assertThrows(IllegalArgumentException.class,()->table.check("HARE",2,onlyMeanTooHigh))
                .getMessage().contains("Erwarteter Beutewert"));
        assertNull(LootValue.perHour(new BigDecimal("0.36"),0));
        System.out.println("AUTHORED_LOOT_VALUE classes=5 mean=0.36 rare-item-cap=independent quest-value=0 base=4.32 minimum=21.6");
    }

    /** Verify the upper bound against actual quality transfer including large historical circles and odd marks. */
    @Test
    void preferenceCeilingCoversRealTransfersWithoutDependingOnCircleSize() {
        var random=new Random(731);
        for (int iteration=0;iteration<120;iteration++) {
            var chances=new ArrayList<Integer>();
            var amounts=new long[Loot.NONE];
            for (int i=0;i<Loot.NONE;i++) {
                chances.add(random.nextInt(130_000));
                amounts[i]=random.nextInt(35);
            }
            var table=new Loot.Table(chances,List.of(Loot.series("cloth","chest","Test")));
            var ceiling=LootValue.withWaivers(chances,amounts);
            assertTrue(ceiling.compareTo(LootValue.standard(chances,amounts))>=0);
            for (int total:List.of(1,2,5,6,9,20,1000)) {
                var actor=new UUID(0,0);
                var circle=new HashMap<UUID,Integer>();
                for (int i=1;i<total;i++) circle.put(new UUID(0,i),random.nextInt(Loot.NONE+1));
                for (int floor=0;floor<=Loot.NONE;floor++) {
                    circle.put(actor,floor);
                    var awarded=java.util.Arrays.stream(table.distribution(actor,circle)).boxed().toList();
                    assertTrue(ceiling.compareTo(LootValue.standard(awarded,amounts))>=0);
                }
            }
        }
        var low=List.of(60_000,20_000,10_000,0,0,0);
        var prices=new long[]{1,2,30,0,0,0};
        assertTrue(LootValue.withWaivers(low,prices).compareTo(LootValue.standard(low,prices))>0);
    }
}
