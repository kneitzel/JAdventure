package de.jadventure.world.combat;

import de.jadventure.world.profession.Training;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.SettlementProtection;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Confirmed travel only carries personal effects and leaves spatial relationships in their origin. */
@Tag("JADV-190")
final class FlightTest {
    /** Created by JUnit. */
    FlightTest() {}

    /** Standard unhurried time lets tests advance only whole authoritative steps. */
    private static final Clock CLOCK=Clock.fixed(Instant.EPOCH,ZoneOffset.UTC);
    /** Compatible placement and a predictable walkable path. */
    private static final Point START=new Point(15.5,15.5);
    /** Shared valid dimensions for the ordinary visitors. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,200,100,"human",true);

    /** Attached harm travels into normal protection and only actual life loss renews the aftermath. */
    @Test void personalPoisonAndAftermath() throws ReflectiveOperationException {
        var source=world("start");
        var target=world("arrival");
        target.rules(point->true,(a,b)->false,false,(actor,fight)->{});
        var hero=new Hero(UUID.randomUUID(),"Mira","human");
        source.enter(hero,HUMAN,null);
        target.enter(hero,HUMAN,null);
        var traveller=body(source,hero.id());
        var opponent=new Npc(source.terrain(),"Gegner",new Point(20,15),.3);
        traveller.getCombat().engage(source.step(),opponent);
        Training.of(traveller).begin("Raserei",source.step(),80);
        Training.of(traveller).begin("Ruf",source.step(),80);
        traveller.getWards().add(new Settlement.Ward(traveller,1,source.step()+80,java.util.Set.of(),100));
        source.wound(opponent,traveller,"poison",50_000,2,40);
        var aftermath=source.combatAftermath(hero.id());
        var departure=source.finishDeparture(hero.id(),true);
        source.detach(hero.id());
        target.arrivedFromFlight(hero.id(),departure);
        var arrival=body(target,hero.id());
        assertEquals(aftermath.session(),target.combatAftermath(hero.id()).session());
        assertEquals(5_000,target.combatAftermath(hero.id()).releaseMillis());
        assertFalse(arrival.getCombat().active(target.step()));
        assertTrue(Training.of(arrival).has("Raserei",target.step()));
        assertFalse(Training.of(arrival).has("Ruf",target.step()));
        int life=arrival.getBook().amount("Leben");
        steps(target,40);
        assertEquals(life,arrival.getBook().amount("Leben"));
        assertEquals(3_000,target.combatAftermath(hero.id()).releaseMillis());
        arrival.getWards().clear();
        steps(target,39);
        assertEquals(life,arrival.getBook().amount("Leben"));
        steps(target,1);
        assertTrue(arrival.getBook().amount("Leben")<life);
        assertEquals(5_000,target.combatAftermath(hero.id()).releaseMillis());
        var pulse=target.credits().stream().filter(credit->credit.attached() && credit.amount()>0).findFirst().orElseThrow();
        assertSame(arrival,pulse.source());
        assertSame(arrival,pulse.target());
        assertFalse(arrival.getCombat().active(target.step()));
        steps(target,99);
        assertTrue(target.retained(hero.id()));
        steps(target,1);
        assertFalse(target.retained(hero.id()));
    }

    /** A paid receipt preserves simulation offsets without advancing effects during real-time transit. */
    @Test void paidEffectRoundTripWithoutCatchUp() throws ReflectiveOperationException {
        var source=world("start");
        var target=world("arrival");
        var hero=new Hero(UUID.randomUUID(),"Mira","human");
        source.enter(hero,HUMAN,null);
        var traveller=body(source,hero.id());
        var opponent=new Npc(source.terrain(),"Gegner",new Point(20,15),.3);
        Training.of(traveller).begin("Raserei",source.step(),80);
        Training.of(traveller).begin("Ruf",source.step(),80);
        source.wound(opponent,traveller,"poison",50_000,2,40);
        steps(source,12);
        assertTrue(traveller.getActions().request(source.step(),new Actions.Order(opponent,0,false)));
        var portable=source.personalEffects(hero.id());
        assertSame(opponent,traveller.getActions().target());
        assertTrue(source.present(hero.id()));
        assertFalse(portable.empty());
        var json=portable.encode();
        assertEquals(portable,Party.PersonalEffects.decode(json));
        assertThrows(IllegalArgumentException.class,()->Party.PersonalEffects.decode(json.replace("\"version\":1","\"version\":2")));
        assertThrows(IllegalArgumentException.class,()->Party.PersonalEffects.decode(json.replace("\"left\":2","\"left\":-1")));
        assertEquals(portable,source.finishDeparture(hero.id(),true).personal());
        assertNull(traveller.getActions().target());
        source.detach(hero.id());
        steps(target,180);
        target.enter(hero,HUMAN,null);
        target.arrivedWithPersonalEffects(hero.id(),Party.PersonalEffects.decode(json));
        var arrived=body(target,hero.id());
        int life=arrived.getBook().amount("Leben");
        assertEquals(Map.of("Raserei",68L),target.personalEffects(hero.id()).active());
        assertFalse(target.retained(hero.id()));
        steps(target,27);
        assertEquals(life,arrived.getBook().amount("Leben"));
        steps(target,1);
        assertTrue(arrived.getBook().amount("Leben")<life);
        assertEquals(5_000,target.combatAftermath(hero.id()).releaseMillis());
        int after=arrived.getBook().amount("Leben");
        steps(target,39);
        assertEquals(after,arrived.getBook().amount("Leben"));
        steps(target,1);
        assertTrue(arrived.getBook().amount("Leben")<after);
        assertFalse(Training.of(arrived).has("Raserei",target.step()));
    }

    /** Existing time never restarts when a recovering participant immediately crosses another eligible exit. */
    @Test void anotherCrossingKeepsTheRemainingTime() throws ReflectiveOperationException {
        var source=world("start");
        var target=world("arrival");
        var hero=new Hero(UUID.randomUUID(),"Mira","human");
        source.enter(hero,HUMAN,null);
        target.enter(hero,HUMAN,null);
        var traveller=body(source,hero.id());
        var opponent=new Npc(source.terrain(),"Gegner",new Point(20,15),.3);
        traveller.getCombat().engage(source.step(),opponent);
        traveller.getCombat().end(source.step(),opponent);
        steps(source,25);
        steps(target,8);
        var snapshot=source.combatAftermath(hero.id());
        assertEquals(3_750,snapshot.releaseMillis());
        assertEquals(8_750,snapshot.logoutMillis());
        target.arrivedWithAftermath(hero.id(),snapshot);
        assertEquals(snapshot,target.combatAftermath(hero.id()));
        steps(target,75);
        assertFalse(target.retained(hero.id()));
    }

    /** Ground departure neither extracts the victim's poison nor reattaches a stale attacker to its threat. */
    @Test void poisonRemainsWithTheOtherCombatant() throws ReflectiveOperationException {
        var source=world("start");
        var wolfPoint=new Point(22.5,15.5);
        var kind=new Population.Kind(UUID.randomUUID(),"Wolf","WOLF","wolf",false,.4,
                Population.Aggression.PASSIVE,0,20,0,1);
        source.inhabitants(List.of(new Population.Slot("wolf",0,kind,wolfPoint,null,0,
                List.of(new Population.LevelWeight(3,1)),0,0,false,null)),new Random(5));
        var escaped=new Hero(UUID.randomUUID(),"Mira","human");
        var stayed=new Hero(UUID.randomUUID(),"Toma","human");
        source.enter(escaped,HUMAN,null);
        source.enter(stayed,HUMAN,new Party.Location("start",new Point(19.5,15.5)));
        var old=body(source,escaped.id());
        var ally=body(source,stayed.id());
        var wolf=((List<?>)field("residents").get(source)).stream().filter(ResidentNpc.class::isInstance)
                .map(ResidentNpc.class::cast).findFirst().orElseThrow();
        wolf.getThreat().add(old,Damage.ONE,0);
        wolf.getThreat().add(ally,Damage.ONE,0);
        @SuppressWarnings("unchecked")
        var alerted=(java.util.Set<Npc>)field("alerted").get(source);
        alerted.add(wolf);
        source.wound(old,wolf,"poison",50_000,3,20);
        source.finishDeparture(escaped.id(),true);
        source.detach(escaped.id());
        assertEquals(0,wolf.getThreat().amount(old));
        assertTrue(wolf.getThreat().amount(ally)>0);
        assertFalse(wolf.returning());
        int life=wolf.getBook().amount("Leben");
        steps(source,20);
        assertTrue(wolf.getBook().amount("Leben")<life);
        assertEquals(0,wolf.getThreat().amount(old));
        assertSame(wolf,source.credits().stream().filter(credit->credit.attached() && credit.amount()>0)
                .findFirst().orElseThrow().source());
        wolf.getThreat().forget(ally);
        assertTrue(wolf.returning());
        life=wolf.getBook().amount("Leben");
        steps(source,20);
        assertTrue(wolf.getBook().amount("Leben")>=life);
        assertFalse(source.credits().stream().anyMatch(Settlement.Credit::attached));
    }

    /** A refused transition keeps the current contribution; only confirmed escape disqualifies it. */
    @Test void refusalAndForcedDeparturePreserveParticipation() throws ReflectiveOperationException {
        for (boolean voluntary:List.of(false,true)) {
            var source=world("start");
            var hero=new Hero(UUID.randomUUID(),"Mira","human");
            source.enter(hero,HUMAN,null);
            var wolf=new Npc(source.terrain(),"Wolf",new Point(20,15),.4);
            var trial=Party.class.getDeclaredMethod("trial",Npc.class);
            trial.setAccessible(true);
            var ledger=(Participation)trial.invoke(source,wolf);
            ledger.credit(source.step(),hero.id(),null,"damage",Damage.ONE,true);
            var previousVictory=ledger.finish("wolf");
            source.travelRefused(hero.id(),new Point(16,15.5),"Ziel gesperrt.");
            assertEquals(new Point(16,15.5),source.point(hero.id()));
            assertTrue(ledger.eligible(hero.id()));
            source.finishDeparture(hero.id(),voluntary);
            source.detach(hero.id());
            ledger.member(source.step()+1,hero.id(),null);
            ledger.credit(source.step()+1,hero.id(),null,"damage",Damage.ONE,true);
            assertEquals(!voluntary,ledger.eligible(hero.id()));
            assertTrue(previousVictory.records().get(hero.id()).eligible());
        }
    }

    /** Shelter ends current participation after, not before, the same step's settled victory. */
    @Test void shelterPreservesOnlyASameStepVictory() throws ReflectiveOperationException {
        for (boolean sameStep:List.of(false,true)) {
            var world=world("start",true);
            world.settlementProtection(new SettlementProtection() {
                @Override public boolean contains(Point point) { return point.x()<=14; }
                @Override public boolean crosses(Point from,Point to,double radius) {
                    return Math.min(from.x(),to.x())-radius<=14;
                }
            });
            var fleeing=new Hero(UUID.randomUUID(),"Mira","human");
            var staying=new Hero(UUID.randomUUID(),"Toma","human");
            world.enter(fleeing,HUMAN,new Party.Location("start",new Point(17.5,15.5)));
            world.enter(staying,HUMAN,new Party.Location("start",new Point(19.5,15.5)));
            var smith=(Npc)field("smith").get(world);
            var first=body(world,fleeing.id());
            var second=body(world,staying.id());
            contact(world,first,smith,5);
            contact(world,second,smith,5);
            world.tick();
            assertTrue(smith.getThreat().amount(first)>0);
            assertTrue(smith.getThreat().amount(second)>0);
            world.land(fleeing.id(),new Point(13,15.5));
            assertEquals(0,smith.getThreat().amount(first));
            assertTrue(smith.getThreat().amount(second)>0);
            if (!sameStep) {
                world.tick();
                world.land(fleeing.id(),new Point(17.5,15.5));
                contact(world,first,smith,5);
            }
            contact(world,second,smith,1_000);
            world.tick();
            assertNotNull(world.victory());
            assertEquals(sameStep,world.victory().records().get(fleeing.id()).eligible());
            assertTrue(world.victory().records().get(staying.id()).eligible());
        }
    }

    /** @param party owning simulation @param source contributing player @param target original receiver
     * @param points authoritative fixed damage already released this step */
    private static void contact(Party party,Body source,Body target,long points) {
        long damage=points*Damage.ONE;
        party.getHealth().hit(source,target,new Damage.Hit(Damage.Reaction.HIT,false,
                List.of(new Damage.Portion("slash",damage,0,damage)),damage),0);
    }

    /** @param level stable test zone @return empty playable zone with its own clock */
    private static Party world(String level) { return world(level,false); }

    /** @param level test zone @param smith whether to add the legacy ordinary opponent @return local simulation */
    private static Party world(String level,boolean smith) {
        return new Party(CLOCK,new Party.Store() {
            @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
            @Override public boolean smith() { return smith; }
            @Override public boolean commit(ItemStock value,UUID id,String request) { return fail("Unerwartete Buchung"); }
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail("Unerwartetes Löschen"); }
        },level,new ChunkMap(64,48,(x,y)->'g'),START,null);
    }

    /** @param party simulation @param count elapsed turns */
    private static void steps(Party party,int count) { for (int step=0;step<count;step++) party.tick(); }

    /** @param party simulation @param hero verified local identity @return controlled body for test assertions
     * @throws ReflectiveOperationException if the fixture no longer agrees with world storage */
    private static Body body(Party party,UUID hero) throws ReflectiveOperationException {
        return (Body)((Map<?,?>)field("walkers").get(party)).get(hero);
    }

    /** @param name test fixture member @return accessible field for authoritative assertions
     * @throws ReflectiveOperationException if the fixture no longer agrees with world storage */
    private static Field field(String name) throws ReflectiveOperationException {
        var field=Party.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
