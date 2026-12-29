package de.jadventure.world.combat.model;

import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.movement.SettlementProtection;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The live local death step seals ordinary proximity without weakening existing contribution and flight rules. */
@Tag("JADV-192")
final class ParticipationBoundaryTest {
    /** Ordinary race with the standard capsule footprint. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);
    /** Stable animal at the death point selected for the exact distance checks. */
    private static final Point DEN=new Point(20.5,20.5);
    /** A reserved starting point outside the cook's full protection. */
    private static final Point START=new Point(18.5,20.5);

    /** The wall blocks direct sight and travel, while a live connected member at exactly 30 m receives proximity.
     * @throws ReflectiveOperationException if the simulation fixture can no longer identify bodies */
    @Test void sealsTheInclusiveDirectRadiusBehindAWall() throws ReflectiveOperationException {
        var game=new Ground("abode",30.0);
        var owner=game.visitor("Jora",START);
        var edgePoint=new Point(50.5,20.5);
        var outsidePoint=new Point(20.5,50.501);
        var kitchenPoint=new Point(24.5,15.5);
        var edge=game.visitor("Lio",edgePoint);
        var outside=game.visitor("Nia",outsidePoint);
        var protectedPeer=game.visitor("Pia",kitchenPoint);
        var disconnected=game.visitor("Ria",new Point(22.5,20.5));
        game.connected.remove(disconnected.id());
        game.party.stop(disconnected.id());
        assertTrue(game.party.present(disconnected.id()));
        assertEquals(edgePoint,game.party.point(edge.id()));
        assertEquals(outsidePoint,game.party.point(outside.id()));
        assertEquals(30.0,Navigation.distance(DEN,edgePoint));
        assertTrue(Navigation.distance(DEN,outsidePoint)>30.0);
        assertFalse(new Navigation(game.party.terrain(),HUMAN.radiusCm()/100.0,List.of()).clearMove(edgePoint,DEN));
        assertTrue(game.party.view(edge.id()).actors().stream().noneMatch(row->row.name().equals("Hase")));
        var cook=game.party.view(protectedPeer.id()).actors().stream().filter(row->row.name().equals("Koch"))
                .findFirst().orElseThrow();
        assertTrue(game.party.protectedAt(kitchenPoint));
        assertNotNull(game.party.serviceContact(protectedPeer.id(),cook.reference(),"COOK"));

        var victory=game.finish(owner);
        assertEquals(DEN,victory.resident().position());
        assertEquals(Set.of(owner.id(),edge.id()),eligible(victory));
        var right=victory.records().get(edge.id());
        assertTrue(right.proximity());
        assertEquals(game.group,right.circle());
        assertEquals(-1,right.first());
        assertTrue(right.amounts().isEmpty());
        assertEquals(Map.of(owner.id(),1,edge.id(),1),victory.resident().participantLevels());
    }

    /** Contributors remain eligible after their own death or a real local detachment caused by a lost connection.
     * @throws ReflectiveOperationException if the simulation fixture can no longer identify bodies */
    @Test void retainsActualContributionAfterDeathAndDisconnection() throws ReflectiveOperationException {
        var game=new Ground("abode",30.0);
        var owner=game.visitor("Jora",START);
        var deceased=game.visitor("Lio",new Point(20.5,23.5));
        var disconnected=game.visitor("Nia",new Point(22.5,20.5));
        game.hit(game.body(owner),game.hare(),3);
        game.hit(game.body(deceased),game.hare(),3);
        game.hit(game.body(disconnected),game.hare(),3);
        game.party.tick();
        assertNull(game.party.victory());
        assertTrue(game.hare().alive());

        game.hit(game.hare(),game.body(deceased),1_000);
        game.party.tick();
        assertFalse(game.party.living(deceased.id()));
        game.connected.remove(disconnected.id());
        game.party.stop(disconnected.id());
        game.party.detach(disconnected.id());
        assertFalse(game.party.present(disconnected.id()));

        var victory=game.finish(owner);
        assertEquals(Set.of(owner.id(),deceased.id(),disconnected.id()),eligible(victory));
        var dead=victory.records().get(deceased.id());
        var detached=victory.records().get(disconnected.id());
        assertTrue(dead.died());
        for (var contributor:List.of(dead,detached)) {
            assertFalse(contributor.proximity());
            assertFalse(contributor.fled());
            assertTrue(contributor.first()>=0);
            assertTrue(contributor.amounts().get("damage")>0);
        }
        assertEquals(1,victory.resident().participantLevels().get(disconnected.id()));
    }

    /** An actual round trip before the death step cannot reopen either kind of right.
     * @throws ReflectiveOperationException if the simulation fixture can no longer identify bodies */
    @Test void confirmedFlightBeatsContributionAndNearbyReturn() throws ReflectiveOperationException {
        for (boolean contributed:List.of(false,true)) {
            var game=new Ground("abode",30.0);
            var owner=game.visitor("Jora",START);
            var nearby=new Point(22.5,20.5);
            var escaped=game.visitor("Lio",nearby);
            game.hit(game.body(owner),game.hare(),3);
            if (contributed) game.hit(game.body(escaped),game.hare(),3);
            game.party.tick();
            assertNull(game.party.victory());
            if (!contributed) game.hare().getThreat().add(game.body(escaped),Damage.ONE,game.party.step());
            assertTrue(game.hare().getThreat().amount(game.body(escaped))>0);
            game.roundTrip(escaped,nearby);

            var victory=game.finish(owner);
            assertEquals(Set.of(owner.id()),eligible(victory));
            var excluded=victory.records().get(escaped.id());
            assertTrue(excluded.fled());
            assertFalse(excluded.proximity());
            assertEquals(contributed,excluded.first()>=0);
            assertFalse(victory.resident().participantLevels().containsKey(escaped.id()));
        }
    }

    /** A group member travelling without combat may regain ordinary eligibility on a timely return.
     * @throws ReflectiveOperationException if the simulation fixture can no longer identify bodies */
    @Test void passiveTravelIsNotFlightFromAnEncounter() throws ReflectiveOperationException {
        var game=new Ground("abode",30.0);
        var owner=game.visitor("Jora",START);
        var nearby=new Point(22.5,20.5);
        var traveler=game.visitor("Lio",nearby);
        game.hit(game.body(owner),game.hare(),3);
        game.party.tick();
        assertNull(game.party.victory());
        assertEquals(0,game.hare().getThreat().amount(game.body(traveler)));
        game.roundTrip(traveler,nearby);

        var victory=game.finish(owner);
        assertEquals(Set.of(owner.id(),traveler.id()),eligible(victory));
        var record=victory.records().get(traveler.id());
        assertTrue(record.proximity());
        assertFalse(record.fled());
        assertTrue(record.amounts().isEmpty());
    }

    /** A recent revived figure remains fully protected even after standing outside the settlement.
     * @throws ReflectiveOperationException if the simulation fixture can no longer identify bodies */
    @Test void revivalProtectionAlsoExcludesPureProximity() throws ReflectiveOperationException {
        var game=new Ground("abode",30.0);
        var owner=game.visitor("Jora",START);
        var returned=game.visitor("Lio",new Point(22.5,20.5));
        var state=game.party.abilities(returned.id());
        state.adjust("Leben",-state.amount("Leben"),game.clock.millis());
        game.party.tick();
        assertFalse(game.party.living(returned.id()));
        state.life().confirmed();
        game.clock.now=10_000;
        var request=game.party.choices(returned.id()).stream().filter(choice->choice.route()==Revival.Route.POINT)
                .findFirst().orElseThrow();
        assertTrue(game.party.revive(returned.id(),request.id(),(position,book)->{}));
        assertTrue(game.party.living(returned.id()));
        assertTrue(game.body(returned).isShielded());
        assertFalse(game.party.protectedAt(game.party.point(returned.id())));
        assertTrue(Navigation.distance(game.party.point(returned.id()),DEN)<30.0);

        var result=game.finish(owner);
        assertEquals(Set.of(owner.id()),eligible(result));
    }

    /** @param victory sealed result @return distinct eligible character identifiers */
    private static Set<UUID> eligible(Participation.Victory victory) {
        return victory.records().values().stream().filter(Participation.Record::eligible)
                .map(Participation.Record::actor).collect(Collectors.toUnmodifiableSet());
    }

    /** Local writer and real settlement logic with a synthetic built-in map and stable spawn. */
    private static final class Ground {
        /** Owning area for captures and arrivals. */
        final String level;
        /** Current trusted team identity per visitor. */
        final Map<UUID,UUID> teams=new HashMap<>();
        /** Connections can cease while a body remains in the world. */
        final Set<UUID> connected=new HashSet<>();
        /** All local visitors in this fixture start in one ordinary group. */
        final UUID group=UUID.randomUUID();
        /** Deterministic wall time for the lifetime of a revival choice. */
        final TestClock clock=new TestClock();
        /** The actual Party implementation owns the attempts and publishes the sealed verdict. */
        final Party party;

        /** @param level stable fixture route @param partyRadius enabled range or null for a contribution-only table */
        Ground(String level,Double partyRadius) {
            this.level=level;
            var terrain=new ChunkMap(64,64,16,(x,y)->x==32?'#':'g');
            party=new Party(clock,new Party.Store() {
                @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
                @Override public boolean commit(ItemStock value,UUID actor,String request) { return fail("Unexpected item booking"); }
                @Override public void delete(UUID owner,UUID id,ItemStock value) { fail("Unexpected deletion"); }
            },level,terrain,START,null);
            party.participation(teams::get,false,connected::contains);
            party.settlementProtection(new SettlementProtection() {
                @Override public boolean contains(Point point) { return point.y()<=17; }
                @Override public boolean crosses(Point from,Point to,double radius) {
                    return Math.min(from.y(),to.y())-radius<=17;
                }
            });
            var reward=new Population.Reward(UUID.randomUUID(),BigDecimal.valueOf(5),partyRadius);
            var kind=new Population.Kind(UUID.randomUUID(),"Hase","HARE","hare",false,.4,
                    Population.Aggression.PASSIVE,0,12,0,1,false,Population.Behavior.ROAM_MELEE,0,0,reward);
            var cook=new Population.Kind(UUID.randomUUID(),"Koch","COOK","civilian",true,.4,
                    Population.Aggression.PASSIVE,0,0,0,1);
            var levels=List.of(new Population.LevelWeight(1,1));
            party.inhabitants(List.of(new Population.Slot("Hare",0,kind,DEN,null,0,levels,0,0,false,null),
                    new Population.Slot("Cook",0,cook,new Point(24.5,14),null,0,levels,0,0,false,null)),new Random(7));
        }

        /** @param name displayed visitor label @param at verified local position @return ordinary character */
        Hero visitor(String name,Point at) {
            var hero=new Hero(UUID.randomUUID(),name,"human","warrior");
            admit(hero,at,group);
            return hero;
        }

        /** @param hero existing character @param at valid local position @param circle actual social membership */
        private void admit(Hero hero,Point at,UUID circle) {
            teams.put(hero.id(),circle);
            connected.add(hero.id());
            party.enter(hero,HUMAN,new Party.Location(level,at));
        }

        /** @param hero current visitor @param returnedAt exact landing back in the current group encounter */
        void roundTrip(Hero hero,Point returnedAt) {
            var foreign=new Ground("next",null);
            long originalStep=party.step();
            transfer(hero,foreign,START);
            assertFalse(party.present(hero.id()));
            assertTrue(foreign.party.present(hero.id()));
            foreign.transfer(hero,this,returnedAt);
            assertEquals(originalStep,party.step());
            assertEquals(returnedAt,party.point(hero.id()));
            assertTrue(connected.contains(hero.id()));
            assertTrue(party.living(hero.id()));
            assertFalse(party.protectedAt(returnedAt));
            assertEquals(group,teams.get(hero.id()));
        }

        /** @param hero current visitor @param target accepted next world @param at known landing point */
        private void transfer(Hero hero,Ground target,Point at) {
            var state=party.finishDeparture(hero.id(),true);
            party.detach(hero.id());
            connected.remove(hero.id());
            target.admit(hero,at,teams.get(hero.id()));
            target.party.arrivedFromFlight(hero.id(),state);
        }

        /** @param hero current visitor @return exact live body for a confirmed contact
         * @throws ReflectiveOperationException if the simulation fixture has changed */
        Body body(Hero hero) throws ReflectiveOperationException {
            return (Body)((Map<?,?>)field("walkers").get(party)).get(hero.id());
        }

        /** @return exact ordinary inhabitant @throws ReflectiveOperationException if the simulation fixture has changed */
        ResidentNpc hare() throws ReflectiveOperationException {
            return ((List<?>)field("residents").get(party)).stream().filter(ResidentNpc.class::isInstance)
                    .map(ResidentNpc.class::cast).filter(npc->npc.getPlacement().kind().role().equals("HARE")).findFirst().orElseThrow();
        }

        /** @param source body that released the hit @param target exact recipient @param life effective physical release before settlement */
        void hit(Body source,Body target,long life) {
            long damage=life*Damage.ONE;
            party.getHealth().hit(source,target,new Damage.Hit(Damage.Reaction.HIT,false,
                    List.of(new Damage.Portion("slash",damage,0,damage)),damage),0);
        }

        /** @param hero authenticated killer @return sealed victory from the actual death step
         * @throws ReflectiveOperationException if the fixture can no longer identify either body */
        Participation.Victory finish(Hero hero) throws ReflectiveOperationException {
            hit(body(hero),hare(),1_000);
            party.tick();
            var result=party.victory();
            assertNotNull(result);
            assertNotNull(result.resident());
            assertFalse(hare().alive());
            return result;
        }
    }

    /** Offers advance in wall time separately from the world writer's fixed turns. */
    private static final class TestClock extends Clock {
        /** Current test time in milliseconds. */
        private long now;

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    }

    /** @param name private field exposing the exact fixture identity @return accessible field
     * @throws ReflectiveOperationException if the world no longer supplies the same fixture seam */
    private static Field field(String name) throws ReflectiveOperationException {
        var field=Party.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
