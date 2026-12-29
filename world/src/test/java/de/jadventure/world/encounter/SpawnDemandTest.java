package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.HomeRecovery;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Actual release and replacement steps in an authored level on a controlled simulation clock. */
@Tag("JADV-189")
final class SpawnDemandTest {
    /** The hunter must stand inside this authored area regardless of movement confinement. */
    private static final Point LOOKOUT=new Point(16.5,23.5);
    /** Location still within wand reach but outside the tested hunting area. */
    private static final Point OUTSIDE=new Point(13.5,23.5);
    /** Sufficient personal sight to inspect the placements through ordinary views. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,200,100,"human",true);
    /** Usual window and exact game clock. */
    private static final int SECOND=1000/Party.STEP_MILLIS;

    /** Test construction is managed by JUnit. */
    SpawnDemandTest() {}

    /** An unauthorised ordinary selection and unqualified release never change the 300-second threshold.
     * @throws ReflectiveOperationException if test access to the existing simulation changes */
    @Test
    void baseTimeAndOccupiedHome() throws ReflectiveOperationException {
        var game=new GameFixture(true);
        UUID killer=game.enter(LOOKOUT);
        var hare=game.resident("Hase");
        var original=hare.getCharacter().getId().value();
        game.nearDefeat(hare);
        game.attack(killer,"Hase");
        game.steps(8);
        assertFalse(hare.alive());
        long defeated=game.party.step();
        var observers=game.spectators();
        for (UUID observer:observers) {
            var target=game.actor(observer,"Zweiter Hase");
            assertFalse(game.party.battle(observer,Long.toString(target.reference())).target().isBlank());
            game.attack(observer,"Zweiter Hase");
            game.party.stop(observer);
        }
        game.steps(40);
        for (int i=0;i<observers.size();i++) {
            UUID observer=observers.get(i);
            game.party.land(observer,new Point(OUTSIDE.x(),OUTSIDE.y()+i));
            game.attack(observer,"Zweiter Hase");
        }
        game.steps(8);
        for (int i=0;i<observers.size();i++) game.party.land(observers.get(i),lookout(i+1));
        assertTrue(game.resident("Zweiter Hase").lifePercent()<100);
        game.advanceTo(defeated+300*SECOND-1);
        assertFalse(game.snapshot("Hase").alive());
        assertEquals(original,game.snapshot("Hase").incarnation());
        assertTrue(game.party.populationDue());

        UUID blocker=observers.getFirst();
        game.party.land(blocker,hare.getPlacement().home());
        game.steps(1);
        assertEquals(defeated+300*SECOND,game.party.step());
        assertFalse(game.snapshot("Hase").alive());
        assertEquals(hare.getPlacement().home(),game.party.locations().get(blocker).point());
        assertFalse(game.party.populationDue());
        game.party.land(blocker,lookout(1));
        game.steps(1);
        var replacement=game.snapshot("Hase");
        assertTrue(replacement.alive());
        assertNotEquals(original,replacement.incarnation());
        assertEquals(hare.getPlacement().home(),replacement.home());
        assertTrue(game.resident("Hase").quiet(game.party.step()+3*SECOND-1));
        assertFalse(game.resident("Hase").quiet(game.party.step()+3*SECOND));
        game.attack(killer,"Hase");
        game.steps(7);
        var body=game.resident("Hase");
        assertTrue(body.quiet(game.party.step()));
        assertFalse(body.getThreat().busy());
        game.steps(1);
        assertFalse(body.quiet(game.party.step()));
        assertTrue(body.getThreat().busy());
        assertEquals(replacement.incarnation(),game.snapshot("Hase").incarnation());
    }

    /** Four new releases at the 120-second boundary pull an overdue deadline forward on the next step.
     * @throws ReflectiveOperationException if test access to the existing simulation changes */
    @Test
    void fourNewActionsAt120SecondsPullOneReplacement() throws ReflectiveOperationException {
        var game=new GameFixture(true);
        game.party.coordinatePopulation();
        UUID first=game.enter(LOOKOUT);
        var initial=game.snapshot("Hase");
        game.nearDefeat(game.resident("Hase"));
        game.attack(first,"Hase");
        game.steps(8);
        long defeated=game.party.step();
        var others=game.spectators();
        game.advanceTo(defeated+120*SECOND-8);
        others.forEach(hunter->game.attack(hunter,"Zweiter Hase"));
        game.steps(7);
        assertFalse(game.party.populationDue());
        assertFalse(game.snapshot("Hase").alive());
        game.steps(1);
        assertEquals(defeated+120*SECOND,game.party.step());
        assertEquals(initial.incarnation(),game.snapshot("Hase").incarnation());
        assertFalse(game.snapshot("Hase").alive());
        assertEquals(1,game.party.populationDueSlots().size());
        game.steps(1);
        var replacement=game.snapshot("Hase");
        assertTrue(replacement.alive());
        assertNotEquals(initial.incarnation(),replacement.incarnation());
        game.steps(3*SECOND);
        assertEquals(replacement.incarnation(),game.snapshot("Hase").incarnation());
        assertFalse(game.party.populationDue());
    }

    /** Cohabiting group members count once. Splitting into five pulls only the hare's waiting slot forward.
     * @throws ReflectiveOperationException if test access to the existing simulation changes */
    @Test
    void groupsAreCurrentAndFallingDemandNeverExtends() throws ReflectiveOperationException {
        var game=new GameFixture(true);
        game.party.coordinatePopulation();
        UUID killer=game.enter(LOOKOUT);
        var others=game.spectators();
        var group=UUID.randomUUID();
        others.forEach(hunter->game.groups.put(hunter,group));
        game.nearDefeat(game.resident("Hase"));
        game.nearDefeat(game.resident("Wolf"));
        game.nearDefeat(game.resident("Alpha"));
        game.attack(killer,"Hase");
        game.advanceTo(7);
        game.defeat(game.resident("Wolf"));
        game.defeat(game.resident("Alpha"));
        game.steps(1);
        long defeated=game.party.step();
        assertFalse(game.snapshot("Hase").alive());
        assertFalse(game.snapshot("Wolf").alive());
        assertFalse(game.snapshot("Alpha").alive());
        var oldWolf=game.snapshot("Wolf").incarnation();
        var oldAlpha=game.snapshot("Alpha").incarnation();
        game.advanceTo(defeated+30*SECOND-8);
        others.forEach(hunter->game.attack(hunter,"Zweiter Hase"));
        game.steps(8);
        assertTrue(game.resident("Zweiter Hase").lifePercent()<100);
        game.advanceTo(defeated+120*SECOND);
        assertFalse(game.snapshot("Hase").alive(),"Four current members of one group only add one unit");
        assertTrue(game.party.populationDueSlots().isEmpty());
        game.groups.clear();
        game.party.refreshPopulationDeadlines();
        assertEquals(List.of("HareGround"),game.party.populationDueSlots().stream().map(Population.Slot::placement).toList());
        for (int i=0;i<others.size();i++) game.party.land(others.get(i),new Point(OUTSIDE.x(),OUTSIDE.y()+i));
        game.party.refreshPopulationDeadlines();
        assertEquals(1,game.party.populationDueSlots().size(),"Loss of demand leaves the pulled deadline intact");
        game.steps(1);
        var replacement=game.snapshot("Hase");
        assertTrue(replacement.alive());
        assertEquals(4,game.party.inhabitants().size());
        game.advanceTo(defeated+300*SECOND-1);
        assertEquals(replacement.incarnation(),game.snapshot("Hase").incarnation());
        assertEquals(oldWolf,game.snapshot("Wolf").incarnation());
        assertFalse(game.snapshot("Wolf").alive());
        game.steps(1);
        assertTrue(game.snapshot("Wolf").alive());
        assertNotEquals(oldWolf,game.snapshot("Wolf").incarnation());
        game.advanceTo(defeated+600*SECOND-1);
        assertFalse(game.snapshot("Alpha").alive());
        game.steps(1);
        assertTrue(game.snapshot("Alpha").alive());
        assertNotEquals(oldAlpha,game.snapshot("Alpha").incarnation());
    }

    /** Inactive lookback and disabled placement demand preserve the configured full delay.
     * @throws ReflectiveOperationException if test access to the existing simulation changes */
    @Test
    void recentWindowAndDynamicFlag() throws ReflectiveOperationException {
        for (boolean dynamic:List.of(true,false)) {
            var game=new GameFixture(dynamic);
            game.party.spawnDemand(new SpawnDemand.Profile(SECOND));
            UUID first=game.enter(LOOKOUT);
            var others=game.spectators();
            others.forEach(hunter->game.attack(hunter,"Zweiter Hase"));
            game.steps(8);
            assertTrue(game.resident("Zweiter Hase").lifePercent()<100);
            if (dynamic) game.steps(SECOND-8);
            game.nearDefeat(game.resident("Hase"));
            game.attack(first,"Hase");
            game.steps(8);
            long defeated=game.party.step();
            assertFalse(game.snapshot("Hase").alive());
            game.advanceTo(defeated+300*SECOND-1);
            assertFalse(game.snapshot("Hase").alive());
            game.steps(1);
            assertTrue(game.snapshot("Hase").alive());
        }
    }

    /** A lethal pulse qualifies through settlement, while an earlier non-lethal pulse never adds demand.
     * @throws ReflectiveOperationException if test access to the existing simulation changes */
    @Test
    void onlyLethalResidualDamageAddsAnIndependentUnit() throws ReflectiveOperationException {
        var game=new GameFixture(true);
        UUID first=game.enter(LOOKOUT);
        UUID second=game.enter(lookout(1));
        game.nearDefeat(game.resident("Hase"));
        game.attack(first,"Hase");
        game.steps(8);
        long defeated=game.party.step();
        var other=game.resident("Zweiter Hase");
        game.advanceTo(defeated+50*SECOND);
        game.poison(second,other);
        game.steps(1);
        assertTrue(other.alive());
        game.advanceTo(defeated+150*SECOND);
        assertFalse(game.snapshot("Hase").alive());
        game.nearDefeat(other);
        game.poison(second,other);
        game.steps(1);
        assertFalse(other.alive());
        assertTrue(game.party.populationDue());
        assertFalse(game.snapshot("Hase").alive());
        game.steps(1);
        assertTrue(game.snapshot("Hase").alive());
        assertFalse(game.snapshot("Zweiter Hase").alive());
    }

    /** Activity requires the same blueprint and placement, and disappears while the member is absent. */
    @Test
    void areaAndActorPresenceAreCurrent() {
        var spawn=new SpawnDemand(new SpawnDemand.Profile(SECOND));
        var hare=slot("Hase","HARE",0,new Point(20,25),300000,60000,true);
        var other=new Population.Slot("FarGround",0,hare.kind(),hare.home(),null,0,hare.levels(),300000,60000,true,
                null,hare.huntingArea());
        var ratKind=slot("Ratte","RAT",0,hare.home(),180000,60000,true).kind();
        var rat=new Population.Slot(hare.placement(),2,ratKind,hare.home(),null,0,hare.levels(),180000,60000,true,
                null,hare.huntingArea());
        var first=UUID.randomUUID();
        var second=UUID.randomUUID();
        var local=new HashMap<UUID,Point>();
        local.put(first,LOOKOUT);
        local.put(second,lookout(1));
        spawn.record(hare,first,LOOKOUT,10);
        spawn.record(hare,second,lookout(1),10);
        assertEquals(150L*SECOND,spawn.delay(hare,local::get,id->null,29));
        assertEquals(300L*SECOND,spawn.delay(other,local::get,id->null,29));
        assertEquals(180L*SECOND,spawn.delay(rat,local::get,id->null,29));
        local.put(second,OUTSIDE);
        assertEquals(300L*SECOND,spawn.delay(hare,local::get,id->null,29));
        local.remove(second);
        assertEquals(300L*SECOND,spawn.delay(hare,local::get,id->null,29));
        local.put(second,lookout(1));
        assertEquals(300L*SECOND,spawn.delay(hare,local::get,id->null,30));
    }

    /** Fractional durations preserve the correct rounding order and an unknown rule is rejected. */
    @Test
    void profileWindowDivisorAndPreciseDivision() {
        var spawn=Game.JSON.createObjectNode().put("lookbackSeconds",0.075).put("divisor","HUNTING_UNITS");
        assertEquals(2,SpawnDemand.Profile.fromProfile(spawn).lookbackSteps());
        assertEquals(300L*SECOND,SpawnDemand.Profile.fromProfile(Game.JSON.createObjectNode()).lookbackSteps());
        assertEquals(0,SpawnDemand.Profile.fromProfile(spawn.deepCopy().put("lookbackSeconds",0)).lookbackSteps());
        assertThrows(IllegalArgumentException.class,()->SpawnDemand.Profile.fromProfile(spawn.deepCopy().put("lookbackSeconds",-1)));
        assertThrows(IllegalArgumentException.class,()->SpawnDemand.Profile.fromProfile(spawn.deepCopy().put("divisor","NEARBY")));
        assertEquals(2,SpawnDemand.delay(slot("Hase","HARE",0,new Point(20,20),101,0,true),2));
        assertEquals(7,SpawnDemand.delay(slot("Hase","HARE",0,new Point(20,20),1000,301,true),6));
        var hare=slot("Hase","HARE",0,new Point(20,20),300000,60000,true);
        assertEquals(List.of(300L,150L,100L,75L,60L,60L),
                java.util.stream.LongStream.rangeClosed(1,6).map(units->SpawnDemand.delay(hare,units)/SECOND).boxed().toList());
    }

    /** @param index deterministic position index @return distinct standing point within the hunting ground */
    private static Point lookout(int index) { return new Point(LOOKOUT.x(),LOOKOUT.y()+index); }

    /** @param name displayed name @param role wildlife role @param index area slot number @param at home
     * @param base milliseconds from defeat @param minimum milliseconds after adjusting @param dynamic demand enabled
     * @return authored test placement with the corresponding hunting ground */
    private static Population.Slot slot(String name,String role,int index,Point at,long base,long minimum,boolean dynamic) {
        return slot(new Population.Kind(UUID.randomUUID(),name,role,role.toLowerCase(java.util.Locale.ROOT),false,.4,
                Population.Aggression.PASSIVE,0,1,0,1),index,at,base,minimum,dynamic);
    }

    /** @param kind original animal definition @param index occurrence @param at location
     * @param base milliseconds from defeat @param minimum milliseconds after adjusting @param dynamic demand enabled
     * @return authored test placement with no movement confinement */
    private static Population.Slot slot(Population.Kind kind,int index,Point at,long base,long minimum,boolean dynamic) {
        String placement=kind.role().equals("HARE")?"HareGround":kind.role();
        return new Population.Slot(placement,index,kind,at,null,0,List.of(new Population.LevelWeight(1,1)),base,minimum,
                dynamic,null,point->point.x()>=16 && point.x()<=32 && point.y()>=20 && point.y()<=31);
    }

    /** Exercise real personal action grants with a small local store and manually stepped simulation. */
    private static final class GameFixture implements Party.Store {
        /** Clock stable across deliberate test simulation steps. */
        private final Clock clock=Clock.fixed(Instant.EPOCH,ZoneOffset.UTC);
        /** Valid item state loaded by the normal local simulation. */
        private ItemStock stock=ItemStock.fresh(Map.of());
        /** Current trusted group membership supplied by this fixture. */
        final Map<UUID,UUID> groups=new HashMap<>();
        /** Installed authored area. */
        final Party party=new Party(clock,this,"hunting",new ChunkMap(64,48,(x,y)->'g'),OUTSIDE,null);
        /** Immutable baseline for the exclusive spawn authorization. */
        final List<Population.Slot> slots;
        /** Number of already admitted synthetic characters. */
        private int visitors;

        /** @param dynamic whether the two hare slots may be accelerated */
        GameFixture(boolean dynamic) {
            var baseline=slot("Hase","HARE",0,new Point(22.5,23.5),300000,60000,dynamic);
            var type=baseline.kind();
            var namesake=new Population.Kind(type.blueprint(),"Zweiter Hase",type.role(),type.species(),false,.4,
                    Population.Aggression.PASSIVE,0,1,0,1);
            slots=List.of(baseline,slot(namesake,1,new Point(24.5,27.5),300000,60000,dynamic),
                    slot("Wolf","WOLF",0,new Point(35.5,31.5),300000,300000,false),
                    slot("Alpha","ALPHA",0,new Point(39.5,31.5),600000,600000,false));
            party.homeRecovery(HomeRecovery.standard());
            party.inhabitants(slots,new Random(9));
            party.participation(groups::get,false);
            party.setRolls(new Random(1) {
                @Override public int nextInt(int bound) { return bound-1; }
            });
        }

        /** @param home checked point @return character admitted through the simulation's normal local API */
        UUID enter(Point home) {
            UUID hero=UUID.randomUUID();
            String key=UUID.randomUUID().toString();
            var items=new LinkedHashMap<>(stock.pieces());
            items.put(key,new ItemInstance(key,"wand",null,null,hero.toString(),true));
            stock=new ItemStock(Map.of(),items,Map.of());
            party.enter(new Hero(hero,"Jäger"+(++visitors),"human","mage"),HUMAN,new Party.Location("hunting",home));
            party.train(hero,"MAGE",1,"",List.of(10,10,10,10,10,10));
            return hero;
        }

        /** @return another four independent ordinary characters, spaced within the area */
        List<UUID> spectators() {
            return List.of(enter(lookout(1)),enter(lookout(2)),enter(lookout(3)),enter(lookout(4)));
        }

        /** @param observer ordinary visitor @param name visible animal name @return current personally released observation */
        Actor actor(UUID observer,String name) {
            return party.view(observer).actors().stream().filter(a->a.name().equals(name) && a.harmfulTarget()).findFirst().orElseThrow();
        }

        /** @param hero visitor @param name selected target */
        void attack(UUID hero,String name) {
            party.command(hero,new Command("once",UUID.randomUUID().toString(),Long.toString(actor(hero,name).reference()),0,0));
        }

        /** @param name configured test label @return external authoritative population snapshot */
        Population.Resident snapshot(String name) {
            return party.inhabitants().stream().filter(a->a.name().equals(name)).findFirst().orElseThrow();
        }

        /** @param name configured test label @return exact active or most recent body for fixed setup
         * @throws ReflectiveOperationException if the simulation field changes */
        ResidentNpc resident(String name) throws ReflectiveOperationException {
            var field=Party.class.getDeclaredField("residents");
            field.setAccessible(true);
            long current=party.step();
            var actor=((List<?>)field.get(party)).stream().filter(ResidentNpc.class::isInstance).map(ResidentNpc.class::cast)
                    .filter(npc->npc.getCharacter().getId().value().equals(snapshot(name).incarnation())).findFirst();
            assertTrue(actor.isPresent(),"Missing fixture body at step "+current);
            return actor.orElseThrow();
        }

        /** @param target fixture body to be defeated by the next genuine attack */
        void nearDefeat(ResidentNpc target) { target.getBook().adjust("Leben",1-target.getBook().amount("Leben"),0); }

        /** @param target independent baseline timer fixture */
        void defeat(ResidentNpc target) { target.getBook().adjust("Leben",-target.getBook().amount("Leben"),0); }

        /** @param hero owner of a previously committed pulse @param resident actual victim
         * @throws ReflectiveOperationException if the simulation field changes */
        void poison(UUID hero,ResidentNpc resident) throws ReflectiveOperationException {
            var walkers=Party.class.getDeclaredField("walkers");
            walkers.setAccessible(true);
            var source=(Body)((Map<?,?>)walkers.get(party)).get(hero);
            var part=new Damage.Portion("poison",Damage.ONE,0,Damage.ONE);
            party.getHealth().residual(source,resident,new Damage.Hit(Damage.Reaction.HIT,false,List.of(part),Damage.ONE));
        }

        /** @param step absolute deadline on the controlled clock */
        void advanceTo(long step) { steps(Math.toIntExact(step-party.step())); }

        /** @param count simulation steps to run, including exclusive authorization when due */
        void steps(int count) {
            assertTrue(count>=0);
            for (int index=0;index<count;index++) {
                party.refreshPopulationDeadlines();
                if (party.populationDue()) party.updatePopulation(slots);
                party.tick();
            }
        }

        @Override public ItemStock load() { return stock; }
        @Override public ItemStock reconcile(ItemStock previous) { return stock; }
        @Override public boolean commit(ItemStock value,UUID id,String request) { fail("Unexpected storage action"); return false; }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail("Unexpected removal"); }
    }
}
