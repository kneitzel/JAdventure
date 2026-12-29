package de.jadventure.world.combat.model;

import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A sealed authored victory and the separate, short-lived interaction with its exact corpse. */
@Tag("JADV-176")
final class OrdinaryVictoryTest {
    /** Created by JUnit. */
    OrdinaryVictoryTest() {}

    /** Local valid approaches within ordinary collection reach of the two incarnations. */
    private static final Point START=new Point(15.5,15.5);
    /** Shared placement deliberately reused by a different authored incarnation. */
    private static final Point HOME=new Point(17,15.5);
    /** Common dimensions and sufficient personal vision to identify the body. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,200,100,"human",true);

    /** The old table remains bound to its living body and its alias never opens a later corpse. */
    @Test void sealedCorpseAndReplacement() throws ReflectiveOperationException {
        var fixture=new Fixture();
        var hero=fixture.enter("Mira",5);
        var other=fixture.enter("Toma",3);
        var before=fixture.actor(hero,true);
        var original=fixture.resident();
        var replacementTable=UUID.randomUUID();
        fixture.party.updatePopulation(List.of(fixture.slot(replacementTable,4)));
        hit(fixture.party,body(fixture.party,hero),original,1_000);
        fixture.party.tick();
        var victory=fixture.party.victory();
        var defeat=victory.resident();
        assertEquals("hare",victory.enemy());
        assertEquals(fixture.blueprint,defeat.blueprint());
        assertEquals(fixture.table,defeat.lootTable());
        assertEquals("Wiese",defeat.level());
        assertEquals(HOME,defeat.position());
        assertEquals(fixture.party.step(),defeat.defeatedAt());
        assertEquals(3,defeat.npcLevel());
        assertEquals(0,new BigDecimal("15").compareTo(defeat.baseExperience()));
        assertEquals(Map.of(hero,5),defeat.participantLevels());
        assertTrue(victory.records().get(hero).eligible());
        assertFalse(victory.records().get(other).eligible());
        assertNull(fixture.party.lootCorpse(other,before.key()));

        var firstCorpse=fixture.actor(hero,false);
        assertEquals(before.key(),firstCorpse.key());
        assertEquals(0,firstCorpse.reference());
        var firstClaim=new Party.LootCorpse(victory.attempt(),original.getCharacter().getId().value());
        assertEquals(firstClaim,fixture.party.lootCorpse(hero,firstCorpse.key()));
        assertNull(fixture.party.lootCorpse(hero,Long.toString(before.reference())));
        fixture.party.land(hero,new Point(11,15.5));
        assertNull(fixture.party.lootCorpse(hero,firstCorpse.key()));
        fixture.party.land(hero,START);
        var currentFirst=fixture.actor(hero,false);
        assertEquals(firstClaim,fixture.party.lootCorpse(hero,currentFirst.key()));

        fixture.party.delivered(victory.attempt());
        steps(fixture.party,2);
        var replacement=fixture.resident();
        var nextActor=fixture.actor(hero,true);
        assertNotEquals(original.getCharacter().getId(),replacement.getCharacter().getId());
        assertNotEquals(currentFirst.key(),nextActor.key());
        assertNull(fixture.party.lootCorpse(hero,nextActor.key()));
        assertEquals(firstClaim,fixture.party.lootCorpse(hero,currentFirst.key()));
        hit(fixture.party,body(fixture.party,hero),replacement,1_000);
        fixture.party.tick();
        var second=fixture.party.victory();
        assertEquals(replacementTable,second.resident().lootTable());
        assertEquals(4,second.resident().npcLevel());
        fixture.party.view(hero);
        assertEquals(new Party.LootCorpse(second.attempt(),replacement.getCharacter().getId().value()),
                fixture.party.lootCorpse(hero,nextActor.key()));
        assertEquals(firstClaim,fixture.party.lootCorpse(hero,currentFirst.key()));
        steps(fixture.party,30*Body.HZ);
        assertNull(fixture.party.lootCorpse(hero,currentFirst.key()));
        assertNull(fixture.party.lootCorpse(hero,nextActor.key()));
    }

    /** A confirmed same-step victory precedes voluntary travel; earlier successful flight excludes that attempt. */
    @Test void victoryAndFlightOrder() throws ReflectiveOperationException {
        for (boolean settledBeforeFlight:List.of(false,true)) {
            var fixture=new Fixture();
            var departing=fixture.enter("Mira",3);
            var staying=fixture.enter("Toma",4);
            var first=body(fixture.party,departing);
            var second=body(fixture.party,staying);
            var resident=fixture.resident();
            hit(fixture.party,first,resident,5);
            hit(fixture.party,second,resident,5);
            fixture.party.tick();
            assertTrue(resident.getThreat().amount(first)>0);
            assertTrue(resident.getThreat().amount(second)>0);
            if (settledBeforeFlight) {
                hit(fixture.party,second,resident,1_000);
                fixture.party.tick();
            }
            fixture.party.finishDeparture(departing,true);
            fixture.party.detach(departing);
            if (!settledBeforeFlight) {
                assertFalse(resident.returning());
                assertEquals(0,resident.getThreat().amount(first));
                assertTrue(resident.getThreat().amount(second)>0);
                hit(fixture.party,second,resident,1_000);
                fixture.party.tick();
            }
            var victory=fixture.party.victory();
            assertEquals(settledBeforeFlight,victory.records().get(departing).eligible());
            assertTrue(victory.records().get(staying).eligible());
            assertEquals(settledBeforeFlight,victory.resident().participantLevels().containsKey(departing));
        }
    }

    /** Neutral loss of control and death leave previously earned contribution rights intact. */
    @Test void disconnectAndDeathKeepTheReceipt() throws ReflectiveOperationException {
        var fixture=new Fixture();
        var disconnected=fixture.enter("Mira",6);
        var fallen=fixture.enter("Toma",3);
        var survivor=fixture.enter("Edda",5);
        var resident=fixture.resident();
        var fallenBody=body(fixture.party,fallen);
        var survivorBody=body(fixture.party,survivor);
        hit(fixture.party,body(fixture.party,disconnected),resident,5);
        hit(fixture.party,fallenBody,resident,5);
        hit(fixture.party,survivorBody,resident,5);
        fixture.party.tick();
        fixture.party.detach(disconnected);
        hit(fixture.party,resident,fallenBody,1_000);
        hit(fixture.party,survivorBody,resident,1_000);
        fixture.party.tick();
        var victory=fixture.party.victory();
        assertTrue(victory.records().values().stream().allMatch(Participation.Record::eligible));
        assertTrue(victory.records().get(fallen).died());
        assertEquals(Map.of(disconnected,6,fallen,3,survivor,5),victory.resident().participantLevels());
    }

    /** Simulation fixture with no durable changes during a normal turn. */
    private static final class Fixture implements Party.Store {
        /** Original blueprint identity across both table bindings. */
        final UUID blueprint=UUID.randomUUID();
        /** Initial table, pinned on the first living body. */
        final UUID table=UUID.randomUUID();
        /** Exact active test level. */
        final Party party=new Party(Clock.fixed(Instant.EPOCH,ZoneOffset.UTC),this,"Wiese",
                new ChunkMap(64,48,(x,y)->'g'),START,null);

        /** Adopt one test placement with a fixed level draw. */
        Fixture() { party.inhabitants(List.of(slot(table,3)),new Random(7)); }

        /** @param lootTable effectively bound table @param level fixed candidate level @return placement projection */
        Population.Slot slot(UUID lootTable,int level) {
            var kind=new Population.Kind(blueprint,"Hase","HARE","hare",false,.4,Population.Aggression.PASSIVE,0,20,0,1,
                    true,Population.Behavior.ROAM_MELEE,0,0,new Population.Reward(lootTable,BigDecimal.valueOf(5)));
            return new Population.Slot("wiese",0,kind,HOME,null,0,List.of(new Population.LevelWeight(level,1)),
                    100,100,false,null);
        }

        /** @param name display label @param level current player level @return active personal owner */
        UUID enter(String name,int level) {
            var hero=new Hero(UUID.randomUUID(),name,"human","mage");
            party.enter(hero,HUMAN,null);
            party.train(hero.id(),"MAGE",level,"",List.of(10,10,10,10,10,10));
            return hero.id();
        }

        /** @param id observer @param alive sought phase @return personally identified ordinary observation */
        Actor actor(UUID id,boolean alive) {
            return party.view(id).actors().stream().filter(actor->actor.name().equals("Hase") && actor.inspection()!=null
                    && (actor.inspection().lifePercent()>0)==alive).findFirst().orElseThrow();
        }

        /** @return original live body of the single placement
         * @throws ReflectiveOperationException if the fixture no longer agrees with world storage */
        ResidentNpc resident() throws ReflectiveOperationException {
            return ((List<?>)field("residents").get(party)).stream().filter(ResidentNpc.class::isInstance)
                    .map(ResidentNpc.class::cast).filter(ResidentNpc::alive).findFirst().orElseThrow();
        }

        @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
        @Override public boolean commit(ItemStock value,UUID id,String request) { return fail("Unerwartete Buchung"); }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail("Unerwartetes Löschen"); }
    }

    /** @param party authoritative level @param source original attacker @param target original receiver
     * @param points released fixed damage to be settled this step */
    private static void hit(Party party,Body source,Body target,long points) {
        long damage=points*Damage.ONE;
        party.getHealth().hit(source,target,new Damage.Hit(Damage.Reaction.HIT,false,
                List.of(new Damage.Portion("slash",damage,0,damage)),damage),0);
    }

    /** @param party active area @param count elapsed turns */
    private static void steps(Party party,int count) { for (int step=0;step<count;step++) party.tick(); }

    /** @param party active area @param hero local owner @return actual admitted body
     * @throws ReflectiveOperationException when the fixture no longer agrees with world storage */
    private static Body body(Party party,UUID hero) throws ReflectiveOperationException {
        return (Body)((Map<?,?>)field("walkers").get(party)).get(hero);
    }

    /** @param name authoritative fixture member @return accessible field for controlled input
     * @throws ReflectiveOperationException when the fixture no longer agrees with world storage */
    private static Field field(String name) throws ReflectiveOperationException {
        var field=Party.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
