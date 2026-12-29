package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Settlement;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Damage;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises actual spawn cascades and releases from disposable actors in the ordinary simulation. */
@Tag("JADV-204")
final class EncounterSummonsTest {
    /** Created by the test runner. */
    EncounterSummonsTest() {}

    /** Timers advance only on explicit simulation steps. */
    private static final Clock CLOCK=Clock.fixed(Instant.ofEpochMilli(1000),ZoneOffset.UTC);
    /** Standard dimensions and sufficient optical reach for inspection of the summon graph. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,180,100,"human",true);
    /** Regular starting position used to initiate the fight with an ordinary unarmed attack. */
    private static final Point START=new Point(18.5,15.5);
    /** The main opponent remains bound to this placement through recreation. */
    private static final Point HOME=new Point(20.5,15.5);
    /** A physically observable blocker on a traversable side corridor. */
    private static final Point ROCK=new Point(21.5,19.5);
    /** Observation key is distinct from instance and actor identities. */
    private static final String BOSS="Boss";

    /** A passive authored wolf must enter combat before triggering a ground trap.
     * @throws ReflectiveOperationException on fixture field failure */
    @Test void residentTrap() throws ReflectiveOperationException {
        var game=new Arena(EncounterPlan.SummonReward.NONE,true);
        var id=UUID.randomUUID();
        game.party.enter(new Hero(id,"Kaja","human","rogue"),HUMAN,new Party.Location("arena",START));
        game.party.train(id,"ROGUE",50,"",List.of(10,10,20,10,10,10));
        var visitor=game.visitor(id);
        var wolf=game.resident("Bestandswolf");
        var rogue=de.jadventure.world.profession.Training.of(visitor).getRogue();
        rogue.setTrap(wolf.getPosition());
        game.steps(1);
        assertNotNull(rogue.getTrap());
        wolf.getThreat().add(visitor,100,1);
        game.steps(1);
        assertNull(rogue.getTrap());
        assertTrue(wolf.getTraining().has("Frostkreis",2));
    }

    /** A whole attempt graph disappears while an alarmed, pre-existing wolf keeps its own fight. */
    @Test void cascadeAndRecreate() throws ReflectiveOperationException {
        var game=new Arena(EncounterPlan.SummonReward.NONE,true);
        var fighter=game.enter("Kaja",START);
        var boss=game.resident(BOSS);
        var local=game.resident("Bestandswolf");
        var hero=game.visitor(fighter);
        var straight=new Navigation(game.party.terrain(),.3,List.of());
        var beforeRock=new Point(20,19.5);
        var afterRock=new Point(23,19.5);
        assertTrue(straight.canMove(beforeRock,afterRock));
        assertTrue(game.party.summons().isEmpty());
        game.start(fighter);
        long oldLateDeadline=game.party.step()+51;
        assertTrue(local.getThreat().amount(hero)>0);
        game.steps(1);
        assertEquals(Set.of("A"),game.summonNames());
        game.steps(2);
        assertEquals(Set.of("A","B","C"),game.summonNames());
        game.steps(3);
        assertEquals(Set.of("A","B","C","D","E"),game.summonNames());
        var obstacle=game.party.terrain().obstacles().getFirst();
        assertEquals(ROCK,new Point(obstacle.x(),obstacle.y()));
        assertTrue(obstacle.solid());
        assertTrue(obstacle.opaque());
        assertFalse(straight.canMove(beforeRock,afterRock));
        assertTrue(game.party.terrain().newInstance().obstacles().isEmpty());
        var observed=game.targets(fighter);
        assertEquals(Set.of("A","B","C","D","E",BOSS),observed.keySet());
        var oldIds=game.party.summons().stream().map(Population.Resident::incarnation).collect(Collectors.toSet());
        var areaCaster=game.resident("A");
        boolean effectiveField=false;
        for (int step=0;step<40 && !effectiveField;step++) {
            game.steps(1);
            effectiveField=game.party.credits().stream().anyMatch(credit->credit.source()==areaCaster && credit.target()==hero
                    && credit.kind().equals("damage") && credit.amount()>0);
        }
        assertTrue(effectiveField,"the registered area pulse must use normal combat settlement");
        assertFalse(areaCaster.getActions().busy(),"the passive helper did not release a separate melee attack");
        int stamina=hero.getBook().amount("Ausdauer");
        var here=game.party.point(fighter);
        game.party.command(fighter,new Command("move","retreat","",here.x()-.8,here.y()));
        game.party.command(fighter,new Command("sprint","sprint","",0,0));
        game.steps(2);
        int spent=hero.getBook().amount("Ausdauer");
        assertTrue(spent<stamina,"an ordinary accepted sprint must consume stamina");
        game.party.wound(hero,local,"poison",50_000,1,2);
        game.party.wound(areaCaster,hero,"poison",5_000_000,1,3);
        game.party.abortEncounter();
        assertEquals(spent,hero.getBook().amount("Ausdauer"));
        assertFalse(game.party.sealed());
        assertTrue(game.party.summons().isEmpty());
        assertTrue(game.party.terrain().obstacles().isEmpty());
        assertTrue(straight.canMove(beforeRock,afterRock));
        var replacement=game.resident(BOSS);
        assertNotSame(boss,replacement);
        assertEquals(boss.getPlacement().home(),replacement.getPlacement().home());
        assertEquals(boss.getLevel(),replacement.getLevel());
        assertEquals(boss.getCharacter().getPlacement(),replacement.getCharacter().getPlacement());
        assertEquals(boss.getCombatStats(),replacement.getCombatStats());
        assertSame(local,game.resident("Bestandswolf"));
        assertTrue(local.getThreat().amount(hero)>0);
        assertNull(game.party.victory());

        // Submit prior personal references, a queued hit and a new effect from the exact retired bodies.
        for (var entry:observed.values()) game.strike(fighter,entry);
        game.hit(areaCaster,hero,5_000_000);
        game.party.wound(boss,hero,"poison",5_000_000,1,3);
        game.steps(2);
        assertTrue(game.party.credits().stream().anyMatch(credit->credit.target()==local && credit.attached() && credit.amount()>0));
        game.steps(1);
        assertTrue(hero.alive());
        assertTrue(game.party.credits().stream().noneMatch(credit->credit.source()==areaCaster || credit.source()==boss));
        assertNull(hero.getActions().target());
        game.steps(4);
        game.party.land(fighter,START);
        game.start(fighter);
        game.steps(6);
        assertEquals(Set.of("A","B","C","D","E"),game.summonNames());
        assertTrue(game.party.summons().stream().noneMatch(row->oldIds.contains(row.incarnation())));
        var fresh=game.targets(fighter);
        for (var entry:observed.entrySet()) assertNotEquals(entry.getValue().reference(),fresh.get(entry.getKey()).reference());
        while (game.party.step()<=oldLateDeadline) game.steps(1);
        assertFalse(game.summonNames().contains("Late"));
        assertNull(game.party.victory());
        game.party.abortEncounter();
        game.party.finishDeparture(fighter,true);
        game.party.detach(fighter);
        for (int step=0;step<120 && local.returning();step++) game.steps(1);
        assertSame(local,game.resident("Bestandswolf"));
        assertEquals(local.getPlacement().home(),local.getPosition());
        assertFalse(local.returning());
    }

    /** The only permitted exception incorporates positive contribution into the one real boss settlement. */
    @Test void earnedContributionOnlyAtBossVictory() throws ReflectiveOperationException {
        for (var reward:EncounterPlan.SummonReward.values()) {
            var game=new Arena(reward,false);
            var fighter=game.enter("Kaja",START);
            var helper=game.enter("Edda",new Point(19.5,12.5));
            var original=game.resident(BOSS);
            game.start(fighter);
            game.steps(1);
            var first=game.resident("A");
            game.hit(game.visitor(helper),first,5_000_000);
            game.steps(1);
            assertFalse(first.alive());
            assertNull(game.party.victory());
            assertTrue(game.party.lootTablesInUse().stream().noneMatch(table->table.equals(first.getPlacement().kind().reward().lootTable())));
            game.party.abortEncounter();
            game.steps(30);
            assertTrue(game.party.summons().isEmpty());
            assertNull(game.party.victory());
            game.party.land(fighter,START);
            game.start(fighter);
            game.steps(1);
            var second=game.resident("A");
            assertNotSame(first,second);
            game.hit(game.visitor(helper),second,5_000_000);
            game.steps(1);
            assertFalse(second.alive());
            assertNull(game.party.victory());
            game.hit(game.visitor(fighter),game.resident(BOSS),5_000_000);
            game.steps(1);
            var result=game.party.victory();
            assertNotNull(result);
            assertTrue(game.party.summons().isEmpty());
            assertEquals("anchor/0",result.enemy());
            assertEquals(original.getPlacement().kind().reward().lootTable(),result.resident().lootTable());
            assertEquals(original.getPlacement().kind().reward().experience(original.getLevel()),result.resident().baseExperience());
            assertEquals(reward==EncounterPlan.SummonReward.BUDGETED,result.records().get(helper).eligible());
            game.party.delivered(result.attempt());
            game.steps(45);
            assertNull(game.party.victory());
        }
    }

    /** A blocked parent cannot create its children early, and graph cycles are rejected before play. */
    @Test void childrenDependOnTheActualParent() {
        var game=new Arena(EncounterPlan.SummonReward.NONE,false);
        var blocked=game.enter("Edda",new Point(19.5,13.5));
        var fighter=game.enter("Kaja",START);
        game.start(fighter);
        game.steps(8);
        assertEquals(Set.of("B","E"),game.summonNames());
        game.party.land(blocked,new Point(16.5,12.5));
        game.steps(1);
        assertEquals(Set.of("A","B","E"),game.summonNames());
        game.steps(3);
        assertEquals(Set.of("A","B","C","D","E"),game.summonNames());
        var a=Arena.summon("A","B",0,19.5,13.5);
        var b=Arena.summon("B","A",0,21.5,13.5);
        assertThrows(IllegalArgumentException.class,()->Arena.plan(EncounterPlan.SummonReward.NONE,List.of(a,b)));
    }

    /** A generated obstacle cannot materialize around an ordinary visitor. */
    @Test void avoidPlacingObstaclesOnPlayers() {
        var game=new Arena(EncounterPlan.SummonReward.NONE,true);
        var blocker=game.enter("Edda",ROCK);
        var fighter=game.enter("Kaja",START);
        game.start(fighter);
        game.steps(8);
        assertEquals(ROCK,game.party.point(blocker));
        assertEquals(Set.of("B","E"),game.summonNames());
        assertTrue(game.party.terrain().obstacles().isEmpty());
        game.party.land(blocker,new Point(24.5,21.5));
        game.steps(1);
        assertEquals(Set.of("A","B","E"),game.summonNames());
        assertEquals(1,game.party.terrain().obstacles().size());
    }

    /** A pulse splits one outgoing budget before individual mitigation. */
    @Test void areaSharesOneDamageBudget() throws ReflectiveOperationException {
        long single=areaDamage(false);
        assertTrue(single>0);
        assertEquals(single,areaDamage(true));
    }

    /** @param multiple whether a second eligible player is inside the field
     * @return actual confirmed damage for the first scheduled application
     * @throws ReflectiveOperationException on fixture field failure */
    private static long areaDamage(boolean multiple) throws ReflectiveOperationException {
        var game=new Arena(EncounterPlan.SummonReward.NONE,true);
        var fighter=game.enter("Kaja",START);
        if (multiple) game.enter("Edda",new Point(18.5,17));
        game.party.setRolls(new Random(1) {
            @Override public int nextInt(int bound) { return bound/2; }
            @Override public long nextLong(long origin,long bound) { return origin; }
        });
        game.start(fighter);
        game.steps(1);
        var caster=game.resident("A");
        game.steps(20);
        var credits=game.party.credits().stream().filter(credit->credit.source()==caster && credit.kind().equals("damage")).toList();
        assertEquals(multiple?2:1,credits.size());
        return credits.stream().mapToLong(Settlement.Credit::amount).sum();
    }

    /** A generated arena used solely through the authoritative world runtime. */
    private static final class Arena {
        /** Owning simulation. */
        private final Party party;

        /** @param reward contribution policy @param scenery whether to add the test field and blocker */
        Arena(EncounterPlan.SummonReward reward,boolean scenery) {
            party=new Party(CLOCK,new Party.Store() {
                @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
                @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
                @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
            },"arena",new ChunkMap(64,12,(x,y)->'g'),START,null);
            party.seed(88);
            var boss=slot("anchor",BOSS,HOME,scenery?1:0);
            var wolf=slot("wolf","Bestandswolf",new Point(20.5,17.5),0);
            party.inhabitants(scenery?List.of(boss,wolf):List.of(boss),new Random(59));
            var plans=new ArrayList<>(List.of(summon("A",null,0,19.5,13.5),summon("B",null,2,21.5,13.5),
                    summon("C","A",2,19.5,11.5),summon("D","A",3,21.5,11.5),
                    summon("E","B",2,23.5,13.5),summon("Late","A",50,23.5,11.5)));
            if (scenery) {
                var original=plans.getFirst();
                plans.set(0,new EncounterPlan.Summon(original.key(),null,0,original.placement(),
                        List.of(new Obstacle("rock",ROCK.x(),ROCK.y(),.48)),
                        List.of(new EncounterPlan.Pulse(START,2,20,4))));
            }
            party.encounters(List.of(plan(reward,plans)));
            party.prepare();
        }

        /** @param reward contribution policy @param summons exact graph @return configured encounter */
        static EncounterPlan plan(EncounterPlan.SummonReward reward,List<EncounterPlan.Summon> summons) {
            return new EncounterPlan(UUID.randomUUID(),EncounterPlan.Scope.OPEN,null,EncounterPlan.Reset.RECREATE,30,6,
                    EncounterPlan.Draws.WITHIN_RUN,new EncounterPlan.Slot("anchor",0),List.of(),reward,summons);
        }

        /** @param key local spawn key @param parent originating body key @param delay steps after its appearance
         * @param x local coordinate @param y local coordinate @return checked generated body */
        static EncounterPlan.Summon summon(String key,String parent,int delay,double x,double y) {
            return new EncounterPlan.Summon(key,parent,delay,slot("summon-"+key,key,new Point(x,y),0),List.of(),List.of());
        }

        /** @param key stable local key @param name displayed name @param at home @param helpers ordinary wolf allies
         * @return pinned placement with a deliberately recognizable ordinary loot definition */
        private static Population.Slot slot(String key,String name,Point at,int helpers) {
            var kind=new Population.Kind(UUID.randomUUID(),name,"WOLF","wolf",false,.4,Population.Aggression.PASSIVE,0,20,0,1,
                    true,Population.Behavior.ROAM_MELEE,helpers,helpers==0?0:6,new Population.Reward(UUID.randomUUID(),BigDecimal.TEN));
            return new Population.Slot(key,0,kind,at,null,0,List.of(new Population.LevelWeight(3,1)),0,0,false,null);
        }

        /** @param name visitor label @param at exact intended spawn @return admitted identity */
        UUID enter(String name,Point at) {
            UUID id=UUID.randomUUID();
            party.enter(new Hero(id,name,"human","warrior"),HUMAN,new Party.Location("arena",at));
            party.train(id,"WARRIOR",50,"",List.of(10,10,20,10,10,10));
            var abilities=new Abilities(20,10,10,10);
            abilities.physical(true);
            party.abilities(id,abilities);
            return id;
        }

        /** @param actor ordinary fighter whose confirmed release opens the attempt */
        void start(UUID actor) {
            strike(actor,targets(actor).get(BOSS));
            for (int i=0;i<50 && !party.encounterOngoing();i++) steps(1);
            assertTrue(party.encounterOngoing());
        }

        /** @param actor viewer @return personally exposed encounter actors keyed by exact displayed test label */
        Map<String,Actor> targets(UUID actor) {
            return party.view(actor).actors().stream().filter(row->Set.of("A","B","C","D","E",BOSS).contains(row.name()))
                    .collect(Collectors.toMap(Actor::name,row->row));
        }

        /** @param actor approved owner @param target original personal reference */
        void strike(UUID actor,Actor target) {
            assertNotNull(target);
            party.command(actor,new Command("once",UUID.randomUUID().toString(),Long.toString(target.reference()),0,0));
        }

        /** @param source exact original body @param target actual target @param amount controlled points for one impact */
        void hit(Body source,Body target,long amount) {
            party.getHealth().hit(source,target,new Damage.Hit(Damage.Reaction.HIT,false,List.of(new Damage.Portion("slash",amount,0,amount)),amount),0);
        }

        /** @param count authoritative steps */
        void steps(int count) { for (int step=0;step<count;step++) party.tick(); }

        /** @return exact set of already realized generated bodies */
        Set<String> summonNames() { return party.summons().stream().map(Population.Resident::name).collect(Collectors.toSet()); }

        /** @param id admitted owner @return their source body for a controlled effect
         * @throws ReflectiveOperationException on fixture field failure */
        Body visitor(UUID id) throws ReflectiveOperationException { return (Body)((Map<?,?>)field("walkers").get(party)).get(id); }

        /** @param name exact fixture label @return current authoritative resident body
         * @throws ReflectiveOperationException on fixture field failure */
        ResidentNpc resident(String name) throws ReflectiveOperationException {
            return ((List<?>)field("residents").get(party)).stream().filter(ResidentNpc.class::isInstance)
                    .map(ResidentNpc.class::cast).filter(npc->npc.getName().equals(name)).findFirst().orElseThrow();
        }

        /** @param name existing simulation table @return one test-only fixture field
         * @throws ReflectiveOperationException on fixture field failure */
        private static Field field(String name) throws ReflectiveOperationException {
            var field=Party.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }
}
