package de.jadventure.world.combat.model;

import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Observes accepted paths and arrival eligibility through the actual world simulation. */
final class JourneyMotionTest {
    /** Ground footprint and baseline sight of an ordinary player. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);
    /** Training inputs for targeted warrior and priest actions. */
    private static final List<Integer> STATS=List.of(12,16,13,7,11,10);

    /** An own click continues to report accepted steps across search sections and prior follow/teleport commands. */
    @Test @Tag("JADV-185")
    void reportsOnlyAcceptedOwnStepsAndStopsAtARefusal() {
        var party=party(new StepClock(),null);
        party.ownSteps(true);
        var hero=enter(party,"Una","warrior",new Point(5.5,20.5));
        party.membership(hero,true);
        party.land(hero,new Point(9.5,20.5));
        assertTrue(party.drainOwnSteps().isEmpty());

        assertTrue(party.follow(hero,new Point(17.5,20.5),1));
        for (int step=0;step<24;step++) {
            party.tick();
            assertTrue(party.drainOwnSteps().isEmpty());
        }
        var start=party.point(hero);
        assertTrue(start.x()>9.5);
        var goal=new Point(72.5,20.5);
        party.command(hero,new Command("run","pace","",0,0));
        party.command(hero,new Command("move","own-route","",goal.x(),goal.y()));
        var steps=new ArrayList<Party.OwnStep>();
        for (int tick=0;tick<450 && !party.point(hero).equals(goal);tick++) {
            party.tick();
            steps.addAll(party.drainOwnSteps());
        }
        assertEquals(goal,party.point(hero));
        assertTrue(steps.size()>200);
        Point previous=start;
        for (var step:steps) {
            assertEquals(hero,step.hero());
            assertEquals(previous,step.from());
            assertTrue(Navigation.distance(step.from(),step.to())<=Packing.Load.NORMAL.speed(true)/Body.HZ+1e-8);
            previous=step.to();
        }
        assertEquals(goal,previous);
        assertTrue(party.drainOwnSteps().isEmpty());

        party.command(hero,new Command("move","next-route","",80.5,20.5));
        party.tick();
        var entered=party.drainOwnSteps().getFirst().to();
        party.travelRefused(hero,"Zielgebiet gesperrt.");
        for (int tick=0;tick<4;tick++) party.tick();
        assertEquals(entered,party.point(hero));
        assertTrue(party.drainOwnSteps().isEmpty());
        assertEquals("Zielgebiet gesperrt.",party.view(hero).notice());

        party.command(hero,new Command("move","own-retry","",goal.x(),goal.y()));
        party.tick();
        assertEquals(entered,party.drainOwnSteps().getFirst().from());

        party.command(hero,new Command("move","interrupted-route","",90.5,20.5));
        party.tick();
        assertFalse(party.drainOwnSteps().isEmpty());
        var pickupStart=party.point(hero);
        String item=party.intervene("createItem","",new Point(80,20.5),"shield",change->{});
        party.command(hero,new Command("take","pickup-route",item,0,0));
        for (int tick=0;tick<6;tick++) party.tick();
        assertTrue(party.point(hero).x()>pickupStart.x());
        assertTrue(party.drainOwnSteps().isEmpty());
    }

    /** The regular attack approach is real movement with no own-route transition permission. */
    @Test @Tag("JADV-185")
    void ignoresAutomaticMeleeApproach() {
        var party=party(new StepClock(),new Point(22,20));
        party.ownSteps(true);
        var start=new Point(16,20);
        var hero=enter(party,"Una","warrior",start);
        var dragon=party.view(hero).actors().stream().filter(a->a.name().equals(Game.ACCOUNT_DRAGON))
                .findFirst().orElseThrow();
        party.command(hero,new Command("once","seek-target",Long.toString(dragon.reference()),0,0));
        for (int tick=0;tick<8;tick++) party.tick();
        assertTrue(party.point(hero).x()>start.x());
        assertTrue(party.drainOwnSteps().isEmpty());
    }

    /** The first acknowledgement anchors the interval, with a bounded fallback when no view was acknowledged. */
    @Test @Tag("JADV-186")
    void startsAtTheFirstReadyAcknowledgementOrItsDeadline() {
        var clock=new StepClock();
        var party=party(clock,null);
        var hero=enter(party,"Una","warrior",new Point(5.5,20.5));
        party.arrivalQuiet(hero,100_000,2_000,3_000);
        clock.now=101_250;
        assertTrue(party.arrivalQuiet(hero));
        party.arrivalReady(hero);
        clock.now=101_900;
        party.arrivalReady(hero);
        clock.now=104_249;
        assertTrue(party.arrivalQuiet(hero));
        clock.now=104_250;
        assertFalse(party.arrivalQuiet(hero));

        party.arrivalQuiet(hero,110_000,2_000,3_000);
        clock.now=114_000;
        assertTrue(party.arrivalQuiet(hero));
        party.arrivalReady(hero);
        clock.now=114_999;
        assertTrue(party.arrivalQuiet(hero));
        clock.now=115_000;
        assertFalse(party.arrivalQuiet(hero));
        party.arrivalReady(hero);
        assertFalse(party.arrivalQuiet(hero));

        party.arrivalQuiet(hero,120_000,Long.MAX_VALUE,Long.MAX_VALUE);
        clock.now=120_001;
        party.arrivalReady(hero);
        assertTrue(party.arrivalQuiet(hero));
        clock.now=Long.MAX_VALUE-1;
        assertTrue(party.arrivalQuiet(hero));
        clock.now=Long.MAX_VALUE;
        assertFalse(party.arrivalQuiet(hero));
    }

    /** New targeting is blocked independently of existing target selection and poison/bleeding settlement.
     * @throws ReflectiveOperationException if the test's actor fixtures change */
    @Test @Tag("JADV-186")
    void leavesExistingTargetsAndPeriodicDamageAlone() throws ReflectiveOperationException {
        var clock=new StepClock();
        var party=party(clock,new Point(22,20));
        var hero=enter(party,"Una","warrior",new Point(18,20));
        var next=enter(party,"Mia","warrior",new Point(18,22));
        var npc=(Npc) fixture(party,"patrol");
        var existing=body(party,hero);
        var newTarget=body(party,next);
        npc.getThreat().add(existing,10,0);
        assertSame(existing,npc.getThreat().choose(0,b->true,b->true,b->party.mayAcquireTarget(npc,b)));
        party.arrivalQuiet(hero,clock.millis(),2_000,3_000);
        party.arrivalQuiet(next,clock.millis(),2_000,3_000);
        npc.getThreat().add(newTarget,500,0);
        assertSame(existing,npc.getThreat().choose(1,b->true,b->true,b->party.mayAcquireTarget(npc,b)));
        npc.getThreat().forget(existing);
        assertNull(npc.getThreat().choose(2,b->true,b->true,b->party.mayAcquireTarget(npc,b)));

        var life=newTarget.getBook().amount("Leben");
        for (var type:List.of("poison","bleed")) {
            var part=new Damage.Portion(type,5*Damage.ONE,0,5*Damage.ONE);
            party.getHealth().residual(npc,newTarget,new Damage.Hit(Damage.Reaction.HIT,false,List.of(part),part.remaining()));
        }
        party.tick();
        assertEquals(life-10_000,newTarget.getBook().amount("Leben"));
        assertTrue(party.arrivalQuiet(next));
    }

    /** Accepted attacks and committed active help end the grace; an invalid attempt leaves it active. */
    @Test @Tag("JADV-186")
    void cancelsQuietForAcceptedOffenceAndActiveProtection() {
        var clock=new StepClock();
        var party=party(clock,new Point(22,20));
        var warrior=enter(party,"Una","warrior",new Point(16,20));
        var priest=enter(party,"Mia","priest",new Point(16,22));
        party.train(warrior,"WARRIOR",50,"",STATS);
        party.abilities(warrior).physical(true);
        party.train(priest,"PRIEST",50,"Bewahrer",STATS);
        party.arrivalQuiet(warrior,clock.millis(),2_000,3_000);
        party.arrivalQuiet(priest,clock.millis(),2_000,3_000);
        party.command(warrior,new Command("once","bad-target","99999",0,0));
        assertTrue(party.arrivalQuiet(warrior));
        var dragon=party.view(warrior).actors().stream().filter(a->a.name().equals(Game.ACCOUNT_DRAGON))
                .findFirst().orElseThrow();
        party.technique(warrior,UUID.randomUUID(),"Provokation",Long.toString(dragon.reference()),"",false);
        assertFalse(party.arrivalQuiet(warrior));
        assertTrue(party.arrivalQuiet(priest));
        party.technique(priest,UUID.randomUUID(),"Schutzwort","","Una",false);
        for (int tick=0;tick<30 && party.arrivalQuiet(priest);tick++) party.tick();
        assertFalse(party.arrivalQuiet(priest));
    }

    /** @param clock deterministic playback clock
     * @param dragon optional enemy placement
     * @return world with ordinary account admission */
    private static Party party(Clock clock,Point dragon) {
        var party=new Party(clock,new Party.Store() {
            @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
            @Override public boolean commit(ItemStock value,UUID id,String request) { return true; }
            @Override public void delete(UUID owner,UUID id,ItemStock value) {}
        },"travel",new ChunkMap(128,64,16,(x,y)->'g'),new Point(5.5,20.5),dragon);
        party.rules(point->false,(a,b)->true,false,(id,session)->{});
        return party;
    }

    /** @param party owning simulation
     * @param name displayed name
     * @param vocation published class
     * @param point accepted starting position
     * @return admitted identity */
    private static UUID enter(Party party,String name,String vocation,Point point) {
        UUID id=UUID.randomUUID();
        party.enter(new Hero(id,name,"human",vocation),HUMAN,new Party.Location("travel",point));
        return id;
    }

    /** @param party owning simulation
     * @param id admitted character
     * @return actual admitted body
     * @throws ReflectiveOperationException if the fixture changes */
    private static Body body(Party party,UUID id) throws ReflectiveOperationException {
        return (Body)((Map<?,?>)fixture(party,"walkers")).get(id);
    }

    /** @param party owning simulation
     * @param name simulation fixture field
     * @return internal actor fixture
     * @throws ReflectiveOperationException if the fixture changes */
    private static Object fixture(Party party,String name) throws ReflectiveOperationException {
        var field=Party.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(party);
    }

    /** Real-time deadlines are advanced independently of simulation steps. */
    private static final class StepClock extends Clock {
        /** Current test time in milliseconds. */
        private long now=100_000;

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    }
}
