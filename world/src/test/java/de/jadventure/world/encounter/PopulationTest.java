package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ordinary authored actors use independent, activation-local lifecycles. */
@Tag("JADV-173")
final class PopulationTest {
    /** Shared race fixture, without any world-specific birth assignment. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);
    /** Weighted test levels. */
    private static final List<Population.LevelWeight> WEIGHTS=List.of(new Population.LevelWeight(1,2),
            new Population.LevelWeight(2,1));

    /** A due slot may wait for both valid geometry and its exclusive content authorization.
     * @throws ReflectiveOperationException if the fixture no longer exposes the local bodies */
    @Test
    void replacesOnlyTheDefeatedSlotAfterAnAuthorizedFreeTurn() throws ReflectiveOperationException {
        var old=kind("Hase","hare",false);
        var first=slot(old,0,new Point(16.5,16.5),WEIGHTS);
        var second=slot(old,1,new Point(19.5,16.5),WEIGHTS);
        var source=new Levels(1,2);
        var party=party(List.of(first,second),source);
        party.coordinatePopulation();
        party.prepare();
        var initial=party.inhabitants();
        assertEquals(List.of(1,2),initial.stream().map(Population.Resident::level).toList());
        assertNotEquals(initial.getFirst().incarnation(),initial.getLast().incarnation());
        assertTrue(source.choices.isEmpty());

        var defeated=resident(party,initial.getFirst().incarnation());
        defeated.getBook().adjust("Leben",-defeated.getBook().amount("Leben"),0);
        party.tick();
        assertFalse(party.inhabitants().getFirst().alive());
        assertEquals(initial.getFirst().incarnation(),party.inhabitants().getFirst().incarnation());
        var visitor=enter(party,first.home());
        party.tick();
        assertTrue(party.populationDueSlots().isEmpty());
        party.land(visitor,new Point(10.5,10.5));
        assertEquals(List.of(first),party.populationDueSlots());
        party.tick();
        assertFalse(party.inhabitants().getFirst().alive());

        var revised=new Population.Kind(old.blueprint(),"Feldhase",old.role(),old.species(),false,old.footprint(),
                old.aggression(),old.roam(),old.chase(),old.aggroRange(),old.attackRange());
        var changed=List.of(slot(revised,0,first.home(),List.of(new Population.LevelWeight(3,1))),
                slot(revised,1,second.home(),List.of(new Population.LevelWeight(4,1))));
        party.updatePopulation(changed);
        party.tick();
        var actual=party.inhabitants();
        assertEquals("Feldhase",actual.getFirst().name());
        assertEquals(3,actual.getFirst().level());
        assertTrue(actual.getFirst().alive());
        assertNotEquals(initial.getFirst().incarnation(),actual.getFirst().incarnation());
        assertEquals(initial.getFirst().placement(),actual.getFirst().placement());
        assertEquals(initial.getFirst().slot(),actual.getFirst().slot());
        assertEquals(initial.getLast(),actual.getLast());
        assertTrue(party.populationDueSlots().isEmpty());
    }

    /** A slot freed after the exclusive check still needs its own next-spawn authorization.
     * @throws ReflectiveOperationException if the fixture no longer exposes the local bodies */
    @Test
    void doesNotUseAnotherSlotsAuthorization() throws ReflectiveOperationException {
        var type=kind("Hase","hare",false);
        var level=List.of(new Population.LevelWeight(1,1));
        var a=slot(type,0,new Point(16.5,16.5),level);
        var b=slot(type,1,new Point(19.5,16.5),level);
        var definitions=List.of(a,b);
        var party=party(definitions,new Levels());
        party.coordinatePopulation();
        party.prepare();
        for (var body:party.inhabitants()) {
            var npc=resident(party,body.incarnation());
            npc.getBook().adjust("Leben",-npc.getBook().amount("Leben"),0);
        }
        party.tick();
        var visitor=enter(party,b.home());
        party.tick();
        assertEquals(List.of(a),party.populationDueSlots());
        party.updatePopulation(definitions);
        party.land(visitor,new Point(10.5,10.5));
        party.tick();
        assertTrue(party.inhabitants().getFirst().alive());
        assertFalse(party.inhabitants().getLast().alive());
        assertEquals(List.of(b),party.populationDueSlots());
        party.updatePopulation(definitions);
        party.tick();
        assertTrue(party.inhabitants().getLast().alive());
    }

    /** Freshly identified animals can be targeted while individually protected services cannot. */
    @Test @Tag("JADV-174")
    void grantsOnlyVisibleUnprotectedCombatTargets() {
        var hare=slot(kind("Hase","hare",false),0,new Point(16.5,16.5),List.of(new Population.LevelWeight(2,1)));
        var merchant=slot(kind("Händler","civilian",true),1,new Point(19.5,16.5),List.of(new Population.LevelWeight(1,1)));
        var party=party(List.of(hare,merchant),new Levels());
        var hero=enter(party,new Point(13.5,16.5));
        var actors=party.view(hero).actors();
        var animal=actors.stream().filter(a->a.name().equals("Hase")).findFirst().orElseThrow();
        var service=actors.stream().filter(a->a.name().equals("Händler")).findFirst().orElseThrow();
        assertEquals(new Actor.Inspection(2,100,true),animal.inspection());
        assertEquals(0,animal.attitude());
        assertTrue(animal.harmfulTarget());
        assertFalse(service.harmfulTarget());
        assertTrue(party.battle(hero,Long.toString(animal.reference())).target().contains("Stufe 2"));
        assertEquals("",party.battle(hero,Long.toString(service.reference())).target());
        assertEquals(1,service.attitude());
        party.land(hero,new Point(106,45));
        assertEquals("",party.battle(hero,Long.toString(animal.reference())).target());
    }

    /** A player and two exact, identically named creatures cannot alias across defeat and replacement.
     * @throws ReflectiveOperationException if the fixture can no longer reach the exact local body */
    @Test @Tag("JADV-174") void creatureNamesakes() throws ReflectiveOperationException {
        var type=kind("Hase","hare",false);
        var first=slot(type,0,new Point(16.5,16.5),List.of(new Population.LevelWeight(1,1)));
        var second=slot(type,1,new Point(16.5,19.5),List.of(new Population.LevelWeight(2,1)));
        var party=party(List.of(first,second),new Levels());
        UUID id=UUID.randomUUID();
        party.enter(new Hero(id,"Hase","human","warrior"),HUMAN,new Party.Location("habitat",new Point(13.5,16.5)));
        var visible=party.view(id).actors().stream().filter(a->a.name().equals("Hase")).toList();
        assertEquals(3,visible.size());
        assertEquals(3,visible.stream().map(Actor::key).distinct().count());
        var self=visible.stream().filter(actor->actor.observation()==0).findFirst().orElseThrow();
        assertEquals(new Actor.Inspection(1,100,false),self.inspection());
        var hare=visible.stream().filter(actor->actor.observation()>0 && actor.inspection().level()==1).findFirst().orElseThrow();
        String old=Long.toString(hare.reference());
        assertTrue(party.battle(id,old).target().contains("Stufe 1"));
        var body=resident(party,party.inhabitants().getFirst().incarnation());
        body.getBook().adjust("Leben",-body.getBook().amount("Leben"),0);
        party.tick();
        var corpse=party.view(id).actors().stream().filter(actor->actor.observation()>0 && actor.inspection()!=null
                && actor.inspection().lifePercent()==0).findFirst().orElseThrow();
        assertEquals(0,corpse.reference());
        assertEquals(hare.key(),corpse.key());
        assertEquals("",party.battle(id,old).target());
        for (int step=0;step<3;step++) party.tick();
        var replacement=party.view(id).actors().stream().filter(actor->actor.harmfulTarget()
                && actor.inspection().level()==1).findFirst().orElseThrow();
        assertNotEquals(hare.key(),replacement.key());
        assertNotEquals(corpse.key(),replacement.key());
        assertEquals("",party.battle(id,old).target());
        assertTrue(party.battle(id,Long.toString(replacement.reference())).target().contains("Stufe 1"));
        for (int step=3;step<30*Body.HZ-1;step++) party.tick();
        var retained=party.view(id).actors().stream().filter(actor->actor.key().equals(corpse.key())).findFirst().orElseThrow();
        assertEquals("dead",retained.action());
        assertEquals(0,retained.reference());
        assertEquals(2,party.inhabitants().size());
        party.tick();
        assertFalse(party.view(id).actors().stream().anyMatch(actor->actor.key().equals(corpse.key())));
        assertTrue(party.battle(id,Long.toString(replacement.reference())).target().contains("Stufe 1"));
    }

    /** @param name displayed label @param species appearance family @param protectedBody role protection @return fixture blueprint */
    private static Population.Kind kind(String name,String species,boolean protectedBody) {
        return new Population.Kind(UUID.randomUUID(),name,protectedBody?"MERCHANT":"HARE",species,protectedBody,.4,
                Population.Aggression.PASSIVE,0,8,0,1);
    }

    /** @param kind authored fixture @param index slot number @param home initial point @param levels draw options @return slot fixture */
    private static Population.Slot slot(Population.Kind kind,int index,Point home,List<Population.LevelWeight> levels) {
        return new Population.Slot("Ground",index,kind,home,null,3,levels,100,100,false,null);
    }

    /** @param slots installed fixture @param draws dedicated level draws @return unprepared simulation */
    private static Party party(List<Population.Slot> slots,RandomGenerator draws) {
        var party=new Party(Clock.fixed(Instant.EPOCH,ZoneOffset.UTC),new Party.Store() {
            @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
            @Override public boolean commit(ItemStock value,UUID id,String request) { return true; }
            @Override public void delete(UUID owner,UUID id,ItemStock value) {}
        },"habitat",new ChunkMap(128,64,16,(x,y)->'g'),new Point(7,7),null);
        party.inhabitants(slots,draws);
        return party;
    }

    /** @param party owning simulation @param home accepted position @return authenticated visitor */
    private static UUID enter(Party party,Point home) {
        UUID id=UUID.randomUUID();
        party.enter(new Hero(id,"Una","human","warrior"),HUMAN,new Party.Location("habitat",home));
        return id;
    }

    /** @param party owning simulation @param id incarnation @return exact test fixture @throws ReflectiveOperationException on changed fixture */
    private static ResidentNpc resident(Party party,UUID id) throws ReflectiveOperationException {
        var field=Party.class.getDeclaredField("residents");
        field.setAccessible(true);
        for (var body:(List<?>)field.get(party)) {
            if (body instanceof ResidentNpc resident && resident.getCharacter().getId().value().equals(id)) return resident;
        }
        throw new IllegalStateException("Fixture missing");
    }

    /** Supplies only the intended weighted selections, making extra draws fail. */
    private static final class Levels implements RandomGenerator {
        /** Expected sequence of draws. */
        private final ArrayDeque<Long> choices=new ArrayDeque<>();

        /** @param expected chosen weight indices */
        private Levels(long... expected) { for (long value:expected) choices.add(value); }

        @Override public long nextLong() { throw new UnsupportedOperationException(); }
        @Override public long nextLong(long bound) {
            assertEquals(3,bound);
            return choices.removeFirst();
        }
    }
}
