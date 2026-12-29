package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Revival;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Runs placed boss policies through admitted player input, moves, effects and preparation. */
@Tag("JADV-204")
final class BossEncounterTest {
    /** Created by the test runner. */
    BossEncounterTest() {}

    /** Test geometry and resources use explicit logical steps. */
    private static final Clock CLOCK=Clock.fixed(Instant.ofEpochMilli(1000),ZoneOffset.UTC);
    /** The main opponent starts on the west side of the optional wall. */
    private static final Point HOME=new Point(20.5,15.5);
    /** A release can be prepared from just outside the opponent's melee reach. */
    private static final Point ATTACK=new Point(18.5,15.5);
    /** Standard dimensions with sufficient personal sight to inspect the opposite gate. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,160,100,"human",true);
    /** The bounded area admits from the west and is open to ordinary outbound movement. */
    private static final EncounterPlan.Region AREA=new EncounterPlan.Region() {
        @Override public boolean contains(Point point) { return point.x()>=17.5; }
        @Override public boolean crosses(Point from,Point to,double radius) { return Math.max(from.x(),to.x())+radius>=17.5; }
    };

    /** An open encounter never seals, and an area lock applies only between release and reset. */
    @Test void accessAndSameStay() {
        for (var scope:EncounterPlan.Scope.values()) {
            var game=new Arena(scope,EncounterPlan.Reset.RESET_STATE,false,4,8,false);
            var fighter=game.enter("Kaja",ATTACK,"warrior");
            var outsider=game.enter("Jona",new Point(15.5,17.5),"warrior");
            var stranger=UUID.randomUUID();
            var original=game.target(fighter);
            game.strike(fighter);
            assertFalse(game.party.encounterOngoing());
            assertFalse(game.party.encounterEntryBlocked(stranger,HOME,false));
            game.steps(1);
            assertFalse(game.party.encounterOngoing());
            game.untilActive();
            boolean locked=scope!=EncounterPlan.Scope.OPEN;
            assertEquals(locked,game.party.encounterEntryBlocked(stranger,HOME,false));
            assertEquals(locked,game.party.encounterRecallBlocked(fighter));
            assertEquals(scope==EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,game.party.sealed());
            assertFalse(game.party.encounterEntryBlocked(fighter,HOME,true));
            assertEquals(locked,game.party.encounterEntryBlocked(stranger,HOME,true));
            assertEquals(scope==EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,
                    game.party.encounterEntryBlocked(stranger,new Point(15.5,17.5),false));
            if (scope==EncounterPlan.Scope.AREA_WHILE_ACTIVE) {
                assertTrue(game.party.encounterEntryBlocked(stranger,new Point(17.25,17.5),.43,false));
                assertFalse(game.party.encounterEntryBlocked(stranger,new Point(17.25,17.5),.2,false));
                game.party.command(outsider,new Command("move","enter", "",22.5,17.5));
                game.steps(20);
                assertFalse(AREA.contains(game.party.point(outsider)));
                game.party.stop(fighter);
                game.party.command(fighter,new Command("move","exit","",15.5,15.5));
                for (int step=0;step<40 && AREA.contains(game.party.point(fighter));step++) game.steps(1);
                assertFalse(AREA.contains(game.party.point(fighter)));
            }
            game.party.abortEncounter();
            assertFalse(game.party.encounterEntryBlocked(stranger,HOME,false));
            assertTrue(game.party.encounterOngoing());
            // Deliberate preparation of the same body keeps its observational identity and removes harmful permission.
            game.party.land(fighter,ATTACK);
            var preparing=game.target(fighter);
            assertEquals(original.key(),preparing.key());
            assertFalse(preparing.harmfulTarget());
            assertTrue(game.party.battle(fighter,Long.toString(preparing.reference())).target().contains("Vorbereitung"));
            game.steps(8);
            assertFalse(game.party.encounterOngoing());
            assertTrue(game.target(fighter).harmfulTarget());
            assertNull(game.party.victory());
        }
    }

    /** A live, connected instance member behind a full barrier cannot delay a failed attempt. */
    @Test void blockedRemoteDoesNotHold() {
        var game=new Arena(EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,EncounterPlan.Reset.RESET_STATE,true,6,9,false);
        var fighter=game.enter("Kaja",ATTACK,"warrior");
        var blocked=game.enter("Jona",new Point(29.5,15.5),"warrior");
        game.strike(fighter);
        game.untilActive();
        assertTrue(game.party.encounterRecallBlocked(blocked));
        game.depart(fighter);
        game.steps(6);
        assertTrue(game.party.sealed());
        game.steps(1);
        assertFalse(game.party.sealed());
        assertTrue(game.party.living(blocked));
        assertTrue(game.party.encounterOngoing());
        assertNull(game.party.victory());
    }

    /** A reserved body can resume before the deadline, while a disconnected body cannot sustain the fight. */
    @Test void reconnectResumesTheExactBody() {
        var game=new Arena(EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,EncounterPlan.Reset.RESET_STATE,false,6,9,false);
        var fighter=game.enter("Kaja",ATTACK,"warrior");
        game.strike(fighter);
        game.untilActive();
        game.connected.remove(fighter);
        game.steps(6);
        assertTrue(game.party.sealed());
        assertFalse(game.party.encounterEntryBlocked(fighter,game.party.point(fighter),true));
        assertTrue(game.party.encounterEntryBlocked(fighter,game.party.point(fighter),false));
        game.connected.add(fighter);
        game.steps(7);
        assertTrue(game.party.sealed());
        assertTrue(game.party.living(fighter));
        game.connected.remove(fighter);
        game.steps(7);
        assertFalse(game.party.sealed());
        assertTrue(game.party.present(fighter));
        assertNull(game.party.victory());
    }

    /** A reachable cast keeps an otherwise unreachable fight open until the death-bound receipt is accepted. */
    @Test void reachableInternalRescue() {
        var game=new Arena(EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,EncounterPlan.Reset.RESET_STATE,true,4,10,false);
        var fighter=game.enter("Kaja",ATTACK,"warrior");
        var priest=game.enter("Jona",new Point(27.5,15.5),"priest");
        var companion=game.enter("Edda",new Point(28.5,15.5),"warrior");
        game.strike(fighter);
        game.untilActive();
        var life=game.party.abilities(companion);
        life.adjust("Leben",-life.amount("Leben"),CLOCK.millis());
        game.steps(1);
        life.life().confirmed();
        game.depart(fighter);
        assertTrue(game.party.choices(companion).isEmpty());
        game.party.technique(priest,UUID.randomUUID(),"Rückruf","","Edda",false);
        game.steps(79);
        assertTrue(game.party.sealed());
        assertTrue(game.party.choices(companion).isEmpty());
        game.steps(1);
        var choice=game.party.choices(companion).getFirst();
        assertEquals(Revival.Route.RECALL,choice.route());
        assertTrue(game.party.revive(companion,choice.id(),(point,state)->assertEquals(choice.id(),state.revival().accepted())));
        assertTrue(game.party.living(companion));
        assertTrue(game.party.sealed());
        game.steps(5);
        assertFalse(game.party.sealed());
        assertNull(game.party.victory());
    }

    /** Independent poison on the actual boss resolves before the unsuccessful attempt deadline even in an empty area. */
    @Test void poisonOnDeadline() throws ReflectiveOperationException {
        var game=new Arena(EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,EncounterPlan.Reset.RESET_STATE,false,6,18,false);
        var fighter=game.enter("Kaja",ATTACK,"warrior");
        game.strike(fighter);
        game.untilActive();
        game.party.wound(game.visitor(fighter),game.resident("anchor"),"poison",5_000_000,1,7);
        game.depart(fighter);
        game.steps(6);
        assertNull(game.party.victory());
        assertTrue(game.party.sealed());
        game.steps(1);
        assertFalse(game.party.sealed());
        assertFalse(game.party.encounterOngoing());
        var victory=game.party.victory();
        assertNotNull(victory);
        assertEquals("anchor/0",victory.enemy());
        assertFalse(victory.records().get(fighter).eligible());
        game.party.delivered(victory.attempt());
        game.steps(30);
        assertNull(game.party.victory());
    }

    /** Distinguish physical homeward movement, recovery in the same body and fresh participant incarnations. */
    @Test void separateResets() throws ReflectiveOperationException {
        for (var reset:EncounterPlan.Reset.values()) {
            var game=new Arena(EncounterPlan.Scope.OPEN,reset,false,4,10,true);
            var fighter=game.enter("Kaja",ATTACK,"warrior");
            var anchor=game.resident("anchor");
            var helper=game.resident("helper");
            var oldId=anchor.getCharacter().getId().value();
            var helperId=helper.getCharacter().getId().value();
            game.strike(fighter);
            game.untilActive();
            var displaced=new Point(21.7,15.5);
            anchor.relocate(displaced);
            helper.getBook().adjust("Leben",-helper.getBook().amount("Leben"),CLOCK.millis());
            game.party.abortEncounter();
            var current=game.resident("anchor");
            assertTrue(game.party.encounterOngoing());
            assertFalse(game.party.sealed());
            assertNull(game.party.victory());
            assertEquals(reset==EncounterPlan.Reset.RECREATE,!oldId.equals(current.getCharacter().getId().value()));
            assertEquals(anchor.getLevel(),current.getLevel());
            if (reset==EncounterPlan.Reset.RETURN_HOME) {
                assertEquals(displaced,current.getPosition());
                assertTrue(current.returning());
                game.steps(1);
                assertNotEquals(HOME,current.getPosition());
                assertTrue(Navigation.distance(current.getPosition(),HOME)<Navigation.distance(displaced,HOME));
                assertEquals(0,current.correctionEpoch());
            } else assertEquals(HOME,current.getPosition());
            for (int step=0;step<40 && game.party.encounterOngoing();step++) game.steps(1);
            assertFalse(game.party.encounterOngoing());
            var recovered=game.resident("helper");
            assertEquals(reset==EncounterPlan.Reset.RECREATE,!helperId.equals(recovered.getCharacter().getId().value()));
            assertTrue(recovered.alive());
            assertEquals(HOME,current.getPosition());
            assertEquals(current.getBook().maximum("Leben"),current.getBook().amount("Leben"));
            assertNull(game.party.victory());
        }
    }

    /** A confirmed stage can reconstruct the exact configured body without any victory side effect. */
    @Test void projectionOfConfirmedStage() {
        var game=new Arena(EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,EncounterPlan.Reset.RECREATE,false,6,10,false);
        assertThrows(IllegalArgumentException.class,()->game.party.milestoneVictory("anchor"));
        game.party.milestoneVictory("anchor/0");
        game.steps(20);
        assertFalse(game.party.inhabitants().getFirst().alive());
        assertFalse(game.party.sealed());
        assertFalse(game.party.encounterOngoing());
        assertNull(game.party.victory());
    }

    /** The same durable run chooses the same opponent level after reopening, independent of ordinary draws. */
    @Test void coldReopenKeepsWithinRunDraw() {
        var plan=UUID.randomUUID();
        var run=UUID.randomUUID();
        var first=new Arena(EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,EncounterPlan.Reset.RECREATE,false,6,10,false,plan,run,0);
        var second=new Arena(EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,EncounterPlan.Reset.RECREATE,false,6,10,false,plan,run,16);
        var original=first.party.inhabitants().getFirst();
        var reopened=second.party.inhabitants().getFirst();
        assertEquals(original.level(),reopened.level());
        assertNotEquals(original.incarnation(),reopened.incarnation());
        assertNull(second.party.victory());
    }

    /** Isolated world with no database, deterministic slots and authentic player action entry points. */
    private static final class Arena {
        /** Player owners currently connected to this simulation. */
        private final HashSet<UUID> connected=new HashSet<>();
        /** Full game simulation. */
        private final Party party;

        /** @param scope active access rule @param reset failure strategy @param walls whether a full wall cuts off the east
         * @param rescue empty steps required for failure @param delay preparation interval @param helper explicit second slot */
        Arena(EncounterPlan.Scope scope,EncounterPlan.Reset reset,boolean walls,int rescue,int delay,boolean helper) {
            this(scope,reset,walls,rescue,delay,helper,UUID.randomUUID(),null,59);
        }

        /** @param scope active access rule @param reset failure strategy @param walls whether a full wall cuts off the east
         * @param rescue empty steps required for failure @param delay preparation interval @param helper explicit second slot
         * @param definition fixed plan identity @param run optional durable identities @param populationSeed ordinary draw seed */
        Arena(EncounterPlan.Scope scope,EncounterPlan.Reset reset,boolean walls,int rescue,int delay,boolean helper,
              UUID definition,UUID run,long populationSeed) {
            party=new Party(CLOCK,new Party.Store() {
                @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
                @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
                @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
            },"arena",new ChunkMap(64,12,(x,y)->walls && x==24?'#':'g'),ATTACK,null);
            UUID group=UUID.randomUUID();
            party.participation(id->group,false,connected::contains);
            party.rules(p->false,(a,b)->true,false,(hero,fight)->{});
            party.seed(42);
            var anchor=slot("anchor","Prüfboss",HOME);
            party.inhabitants(helper?List.of(anchor,slot("helper","Wache",new Point(21.5,18.5))):List.of(anchor),new Random(populationSeed));
            if (run!=null) party.encounterRun(run);
            party.encounters(List.of(new EncounterPlan(definition,scope,scope==EncounterPlan.Scope.AREA_WHILE_ACTIVE?AREA:null,
                    reset,rescue,delay,EncounterPlan.Draws.WITHIN_RUN,new EncounterPlan.Slot("anchor",0),
                    helper?List.of(new EncounterPlan.Slot("helper",0)):List.of())));
            party.prepare();
        }

        /** @param key local slot @param name displayed name @param home checked starting area @return eligible hostile placement */
        private static Population.Slot slot(String key,String name,Point home) {
            var kind=new Population.Kind(UUID.randomUUID(),name,"WOLF","wolf",false,.4,Population.Aggression.PASSIVE,0,20,0,1,
                    true,Population.Behavior.ROAM_MELEE,0,0,new Population.Reward(UUID.randomUUID(),BigDecimal.ONE));
            return new Population.Slot(key,0,kind,home,null,0,List.of(new Population.LevelWeight(2,1),new Population.LevelWeight(3,1)),
                    0,0,false,null);
        }

        /** @param name visitor label @param position intended legitimate landing @param vocation starting class
         * @return the admitted owner's identity */
        UUID enter(String name,Point position,String vocation) {
            UUID actor=UUID.randomUUID();
            party.enter(new Hero(actor,name,"human",vocation),HUMAN,new Party.Location("arena",position));
            party.train(actor,vocation.toUpperCase(java.util.Locale.ROOT),50,"",List.of(10,10,10,15,20,10));
            var resources=new Abilities(10,15,20,10);
            if (vocation.equals("warrior")) resources.physical(true);
            party.abilities(actor,resources);
            connected.add(actor);
            return actor;
        }

        /** @param actor currently admitted owner @return their fresh identified target */
        Actor target(UUID actor) {
            return party.view(actor).actors().stream().filter(a->a.name().equals("Prüfboss")).findFirst().orElseThrow();
        }

        /** @param actor admitted attacker */
        void strike(UUID actor) {
            party.command(actor,new Command("once",UUID.randomUUID().toString(),Long.toString(target(actor).reference()),0,0));
        }

        /** Wait for an authoritative release through the ordinary weapon channel. */
        void untilActive() {
            for (int step=0;step<50 && !party.encounterOngoing();step++) steps(1);
            assertTrue(party.encounterOngoing());
        }

        /** @param actor voluntarily departing hero */
        void depart(UUID actor) {
            party.finishDeparture(actor,true);
            party.detach(actor);
            connected.remove(actor);
        }

        /** @param count authoritative steps */
        void steps(int count) { for (int step=0;step<count;step++) party.tick(); }

        /** @param actor current owner @return fixture access to the applied poison source
         * @throws ReflectiveOperationException when the test fixture changed */
        Body visitor(UUID actor) throws ReflectiveOperationException {
            return (Body)((Map<?,?>)field("walkers").get(party)).get(actor);
        }

        /** @param slot actual placed participant @return its currently indexable body
         * @throws ReflectiveOperationException when the test fixture changed */
        ResidentNpc resident(String slot) throws ReflectiveOperationException {
            return ((List<?>)field("residents").get(party)).stream().filter(ResidentNpc.class::isInstance)
                    .map(ResidentNpc.class::cast).filter(npc->npc.getPlacement().placement().equals(slot)).findFirst().orElseThrow();
        }

        /** @param name existing simulation table @return one test-only fixture field
         * @throws ReflectiveOperationException when the fixture changed */
        private static Field field(String name) throws ReflectiveOperationException {
            var field=Party.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }
}
