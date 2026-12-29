package de.jadventure.world.movement;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Settlement;
import de.jadventure.world.combat.model.CombatLevels;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.NpcCorrections;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Real authored resident movement, pressure and personal target grants in a controlled world. */
@Tag("JADV-175")
final class ResidentCombatTest {
    /** Created by JUnit. */
    ResidentCombatTest() {}

    /** Fixed starting point, outside the resident's weapon reach. */
    private static final Point START=new Point(14.5,15.5);
    /** Both the visitor and test placements have time-invariant perception and resources. */
    private static final Clock CLOCK=Clock.fixed(Instant.EPOCH,ZoneOffset.UTC);
    /** Sufficient personal sight to legally attempt the controlled wand hit. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,200,100,"human",true);

    /** Neither observation nor a cancelled preparation provokes; a dodged release does. */
    @Test void passiveMiss() throws ReflectiveOperationException {
        for (String role:List.of("HARE","RAT")) {
            var scenario=new Scenario(animal("Ziel",role,21.5,15.5,0,0,1));
            UUID hero=scenario.enter("Mira",START,1,"wand");
            Body visitor=scenario.visitor(hero);
            var target=scenario.resident("Ziel");
            target.setDefence(new Damage.Defence(new Damage.Chances(7500,0,0),0,0,0,Set.of(),List.of(),0,0));
            scenario.party.setRolls(new Hits());
            var approved=scenario.observe(hero,"Ziel");
            assertTrue(approved.harmfulTarget());
            assertEquals(0,approved.attitude());
            assertEquals(0,target.getThreat().amount(visitor));
            scenario.strike(hero,approved);
            scenario.steps(4);
            assertFalse(scenario.party.retained(hero));
            assertFalse(target.getThreat().busy());
            scenario.party.stop(hero);
            scenario.steps(34);
            assertFalse(scenario.party.retained(hero));
            assertFalse(target.getThreat().busy());
            assertEquals(target.getPlacement().home(),target.getPosition());
            int life=target.getBook().amount("Leben");
            scenario.strike(hero,scenario.observe(hero,"Ziel"));
            scenario.steps(7);
            assertFalse(target.getThreat().busy());
            scenario.steps(1);
            assertEquals(life,target.getBook().amount("Leben"));
            assertTrue(target.getThreat().amount(visitor)>0);
            assertEquals(-1,scenario.observe(hero,"Ziel").attitude());
            boolean bit=false;
            for (int step=0;step<90 && !bit;step++) {
                scenario.steps(1);
                bit=scenario.party.credits().stream().anyMatch(c->c.source()==target && c.target()==visitor
                        && c.kind().equals("damage") && c.type().equals("pierce") && c.amount()>0);
            }
            assertTrue(bit,role);
            assertTrue(Navigation.distance(target.getPosition(),visitor.getPosition())<=target.getRadius()+visitor.getRadius()+1);
        }
    }

    /** A released hostile control provokes even when the recipient had no spell to interrupt. */
    @Test void releasedControl() throws ReflectiveOperationException {
        var world=new Scenario(animal("Ziel","RAT",21.5,15.5,0,0,1));
        UUID hero=world.enter("Mira",START,8,"staff","priest");
        var resident=world.resident("Ziel");
        var player=world.visitor(hero);
        assertFalse(resident.getSpells().active());
        var target=world.observe(hero,"Ziel");
        world.party.technique(hero,UUID.randomUUID(),"Stille",Long.toString(target.reference()),"",false);
        assertFalse(resident.getThreat().busy());
        for (int i=0;i<45 && !resident.getThreat().busy();i++) world.steps(1);
        assertTrue(resident.getThreat().amount(player)>0);
        assertTrue(world.party.credits().stream().noneMatch(c->c.source()==player && c.target()==resident
                && c.kind().equals("damage")));
    }

    /** Stable equal-distance choice and a recruited helper do not create a second hop. */
    @Test void localPackCapsAndNoRelay() throws ReflectiveOperationException {
        for (int limit:List.of(1,2)) {
            var scenario=new Scenario(
                    animal("Anführer",limit==1?"WOLF":"ALPHA",18.5,15.5,4,limit,3),
                    animal("B", "WOLF",18.5,19.5,0,1,3),
                    animal("A", "WOLF",22.5,15.5,0,1,3),
                    animal("Kette", "WOLF",25.75,15.5,0,1,3));
            UUID hero=scenario.enter("Mira",START,1,"wand");
            UUID otherHero=scenario.enter("Toma",new Point(14.5,20.5),1,"wand");
            Body visitor=scenario.visitor(hero);
            scenario.steps(1);
            var caller=scenario.resident("Anführer");
            var selected=scenario.resident("A");
            var other=scenario.resident("B");
            var chained=scenario.resident("Kette");
            assertTrue(caller.getThreat().amount(visitor)>0);
            assertTrue(selected.getThreat().amount(visitor)>0);
            assertEquals(limit==2,other.getThreat().amount(visitor)>0);
            assertFalse(chained.getThreat().busy());
            scenario.strike(otherHero,scenario.observe(otherHero,"A"));
            scenario.steps(8);
            assertTrue(selected.getThreat().amount(scenario.visitor(otherHero))>0);
            assertTrue(Navigation.distance(selected.getPosition(),chained.getPosition())<=5);
            assertFalse(chained.getThreat().busy());
            assertEquals(limit==2,other.getThreat().amount(visitor)>0);
        }
    }

    /** A returning, protected or already engaged candidate does not become an extra helper. */
    @Test void rejectsUnavailableHelpers() throws ReflectiveOperationException {
        var village=new Scenario(
                animal("Leitwolf","ALPHA",18.5,15.5,4,2,5),
                animal("Heimkehr","WOLF",19.5,15.5,0,1,3),
                animal("Andere Jagd","WOLF",18.5,17,0,1,3),
                slot("Geschützt","WOLF",19.5,17,true,0,0,3),
                animal("Verfügbar","WOLF",21.5,15.5,0,1,3));
        UUID first=village.enter("Mira",START,1,"wand");
        UUID second=village.enter("Toma",new Point(22.5,20.5),1,"wand");
        var caller=village.visitor(first);
        var independent=village.visitor(second);
        var returning=village.resident("Heimkehr");
        returning.getThreat().add(independent,Damage.ONE,0);
        returning.getThreat().forget(independent);
        var engaged=village.resident("Andere Jagd");
        engaged.getThreat().add(independent,Damage.ONE,0);
        village.steps(1);
        assertEquals(0,returning.getThreat().amount(caller));
        assertEquals(0,engaged.getThreat().amount(caller));
        assertTrue(engaged.getThreat().amount(independent)>0);
        assertFalse(village.resident("Geschützt").getThreat().busy());
        assertTrue(village.resident("Verfügbar").getThreat().amount(caller)>0);
    }

    /** Arrival home ends the call restriction and a replacement never inherits it from its corpse. */
    @Test void packStateBelongsToCurrentFight() throws ReflectiveOperationException {
        var specimen=animal("Wolf","WOLF",20.5,15.5,0,1,3);
        var spawn=new Population.Slot(specimen.placement(),specimen.slot(),specimen.kind(),specimen.home(),null,
                0,specimen.levels(),50,50,false,null);
        var world=new Scenario(spawn);
        UUID hero=world.enter("Mira",START,1,"wand");
        var visitor=world.visitor(hero);
        var wolf=world.resident("Wolf");
        wolf.recruited();
        world.strike(hero,world.observe(hero,"Wolf"));
        world.steps(8);
        assertTrue(wolf.getThreat().amount(visitor)>0);
        wolf.getThreat().forget(visitor);
        assertFalse(wolf.availableForPack());
        for (int step=0;step<40 && !wolf.availableForPack();step++) {
            world.steps(1);
            if (!wolf.getPlacement().home().equals(wolf.getPosition())) assertFalse(wolf.availableForPack());
        }
        assertEquals(wolf.getPlacement().home(),wolf.getPosition());
        assertTrue(wolf.availableForPack());
        wolf.recruited();
        wolf.getBook().adjust("Leben",-wolf.getBook().amount("Leben"),0);
        world.steps(2);
        var fresh=world.residents("Wolf").stream().filter(ResidentNpc::alive).findFirst().orElseThrow();
        assertNotSame(wolf,fresh);
        assertFalse(wolf.availableForPack());
        assertTrue(fresh.availableForPack());
    }

    /** Protection removes one target without removing another valid participant or crossing with an NPC. */
    @Test void independentTargetsAtProtection() throws ReflectiveOperationException {
        var world=new Scenario(animal("Wolf","WOLF",19.5,15.5,6,0,3),
                animal("Ratte","RAT",18.5,19.5,0,0,2));
        world.party.settlementProtection(new SettlementProtection() {
            @Override public boolean contains(Point point) { return point.x()>=22; }
            @Override public boolean crosses(Point from,Point to,double radius) {
                return Math.max(from.x(),to.x())+radius>=22;
            }
        });
        UUID a=world.enter("Mira",new Point(17.5,15.5),1,"wand");
        UUID b=world.enter("Toma",new Point(17.5,18.5),1,"wand");
        var first=world.visitor(a);
        var second=world.visitor(b);
        var wolf=world.resident("Wolf");
        var rat=world.resident("Ratte");
        world.steps(1);
        assertTrue(wolf.getThreat().amount(first)>0);
        assertFalse(rat.getThreat().busy());
        world.strike(b,world.observe(b,"Wolf"));
        world.strike(a,world.observe(a,"Ratte"));
        world.steps(8);
        assertTrue(wolf.getThreat().amount(second)>0);
        assertTrue(rat.getThreat().amount(first)>0);
        assertEquals(0,rat.getThreat().amount(second));
        world.party.land(a,new Point(22.5,15.5));
        assertEquals(0,wolf.getThreat().amount(first));
        assertEquals(0,rat.getThreat().amount(first));
        assertTrue(wolf.getThreat().amount(second)>0);
        for (int i=0;i<60;i++) {
            world.steps(1);
            assertTrue(wolf.getPosition().x()+wolf.getRadius()<22);
            assertTrue(rat.getPosition().x()+rat.getRadius()<22);
        }
    }

    /** The same 110%/90% rule precedes a flat block and real armour in both runtime directions. */
    @Test @Tag("JADV-193") void levelFactorBeforeDefence() throws ReflectiveOperationException {
        var world=new Scenario(animal("Ziel","WOLF",16.5,15.5,0,0,3));
        world.party.combatLevels(CombatLevels.fromProfile(null));
        UUID hero=world.enter("Mira",START,5,"staff");
        var visitor=world.visitor(hero);
        var target=world.resident("Ziel");
        target.setHeading(0);
        visitor.setDefence(blocking(1));
        target.setDefence(blocking(4));
        world.party.setRolls(new Hits());
        world.strike(hero,world.observe(hero,"Ziel"));
        world.steps(10);
        var outgoing=world.party.credits().stream().filter(c->c.source()==visitor && c.target()==target
                && c.kind().equals("damage")).findFirst().orElseThrow();
        assertEquals(62_500,outgoing.amount());
        Settlement.Credit incoming=null;
        for (int i=0;i<15 && incoming==null;i++) {
            world.steps(1);
            incoming=world.party.credits().stream().filter(c->c.source()==target && c.target()==visitor
                    && c.kind().equals("damage")).findFirst().orElse(null);
        }
        assertNotNull(incoming);
        assertEquals(8_500,incoming.amount());
    }

    /** A blocked adjacent home correction is observable without ending protection until home is free. */
    @Test @Tag("JADV-188") void occupiedHomeRemainsProtected() throws ReflectiveOperationException {
        var specimen=animal("Wolf","WOLF",22.5,15.5,0,0,3);
        var area=new Scenario(new ChunkMap(64,48,(x,y)->y==15?'g':'w'),specimen);
        var blocker=area.visitor(area.enter("Toma",new Point(19.5,15.5),1,"wand"));
        var homeOccupant=area.visitor(area.enter("Mira",START,1,"wand"));
        var wolf=area.resident("Wolf");
        blocker.relocate(new Point(20.35,15.5));
        homeOccupant.relocate(specimen.home());
        var lodged=new Point(19.5,15.5);
        wolf.relocate(lodged);
        wolf.getThreat().add(blocker,Damage.ONE,0);
        wolf.getThreat().forget(blocker);
        wolf.getTraining().restore("Frostkreis",30L);
        area.steps(29);
        assertEquals(0,wolf.correctionEpoch());
        assertEquals(lodged,wolf.getPosition());
        area.steps(19);
        assertEquals(0,wolf.correctionEpoch());
        area.steps(1);
        assertEquals(1,wolf.correctionEpoch());
        assertTrue(wolf.returning());
        assertNotEquals(lodged,wolf.getPosition());
        assertNotEquals(specimen.home(),wolf.getPosition());
        assertEquals(List.of("return"),area.party.corrections().stream().map(NpcCorrections.Entry::movement).toList());
        assertTrue(area.party.report().contains("(19, 15) return corrected 1 Ereignisse, 1 NPC"));
        assertEquals(List.of(new NpcCorrections.Hour(0,1,1)),area.party.hourlyCorrections().hours());
        assertEquals(List.of(new NpcCorrections.HourCell(0,19,15,1,1)),area.party.hourlyCorrections().cells());
        area.steps(40);
        assertEquals(1,wolf.correctionEpoch());
        assertTrue(wolf.returning());
        homeOccupant.relocate(new Point(27.5,15.5));
        for (int step=0;step<40 && wolf.returning();step++) area.steps(1);
        assertFalse(wolf.returning());
        assertEquals(specimen.home(),wolf.getPosition());
    }

    /** An ordinary detour around static scenery counts as progress without a correction. */
    @Test @Tag("JADV-188") void walkingDetourIsProgress() throws ReflectiveOperationException {
        var specimen=animal("Wolf","WOLF",23.5,15.5,0,0,3);
        var map=new org.jadv.protocol.terrain.MapData(64,48,List.of(new org.jadv.protocol.terrain.Obstacle("rock",20,15.5,1.15)),List.of());
        var area=new Scenario(map,specimen);
        var visitor=area.visitor(area.enter("Mira",START,1,"wand"));
        var wolf=area.resident("Wolf");
        wolf.relocate(new Point(17.5,15.5));
        wolf.getThreat().add(visitor,Damage.ONE,0);
        wolf.getThreat().forget(visitor);
        area.steps(20);
        assertNotEquals(15.5,wolf.getPosition().y());
        assertTrue(wolf.returning());
        for (int step=0;step<60 && wolf.returning();step++) area.steps(1);
        assertEquals(specimen.home(),wolf.getPosition());
        assertFalse(wolf.returning());
        assertEquals(0,wolf.correctionEpoch());
        assertTrue(area.party.corrections().isEmpty());
    }

    /** Missing terrain cannot build a blocked streak during an actual protected return. */
    @Test @Tag("JADV-188") void pendingTerrainDoesNotCount() throws ReflectiveOperationException {
        var available=new java.util.concurrent.atomic.AtomicBoolean(true);
        var map=new ChunkMap(new ChunkMap.Atlas(64,48,4,(x,y)->'g',task->{
            if (!available.get()) throw new java.util.concurrent.RejectedExecutionException();
            task.run();
        }),4);
        var specimen=animal("Wolf","WOLF",30.5,15.5,0,0,3);
        var area=new Scenario(map,specimen);
        var visitor=area.visitor(area.enter("Mira",START,1,"wand"));
        var wolf=area.resident("Wolf");
        var position=new Point(32.45,15.5);
        wolf.relocate(position);
        wolf.getThreat().add(visitor,Damage.ONE,0);
        wolf.getThreat().forget(visitor);
        map.invalidate();
        map.cell(32,15);
        available.set(false);
        area.steps(25);
        assertEquals(position,wolf.getPosition());
        assertEquals(0,wolf.correctionEpoch());
        assertTrue(wolf.returning());
        assertTrue(area.party.corrections().isEmpty());
        available.set(true);
        for (int step=0;step<40 && wolf.returning();step++) area.steps(1);
        assertFalse(wolf.returning());
        assertEquals(specimen.home(),wolf.getPosition());
        assertEquals(0,wolf.correctionEpoch());
    }

    /** @param flat flat block points @return fixed armour and predictable block */
    private static Damage.Defence blocking(int flat) {
        return new Damage.Defence(new Damage.Chances(0,0,7500),100,0,flat,Set.of(),List.of(),0,0);
    }

    /** @param name placement identity @param role wildlife role @param x home column @param y home row
     * @param aggro proactive radius @param helpers allowed direct helpers @param level fixed drawn level
     * @return ordinary authored slot
     */
    private static Population.Slot animal(String name,String role,double x,double y,double aggro,int helpers,int level) {
        return slot(name,role,x,y,false,aggro,helpers,level);
    }

    /** @param name placement identity @param role wildlife role @param x home column @param y home row
     * @param protectedBody immutable protection @param aggro proximity radius @param helpers direct call cap
     * @param level fixed drawn level @return validated authored slot
     */
    private static Population.Slot slot(String name,String role,double x,double y,boolean protectedBody,
                                        double aggro,int helpers,int level) {
        var kind=new Population.Kind(UUID.randomUUID(),name,role,role.toLowerCase(java.util.Locale.ROOT),protectedBody,.4,
                aggro>0?Population.Aggression.PROXIMITY:Population.Aggression.PASSIVE,0,28,aggro,1,
                false,Population.Behavior.ROAM_MELEE,helpers,helpers==0?0:5);
        return new Population.Slot(name,0,kind,new Point(x,y),null,0,List.of(new Population.LevelWeight(level,1)),
                0,0,false,null);
    }

    /** Every defence roll chooses the first available reaction; every damage roll uses its minimum. */
    private static final class Hits extends Random {
        /** Track the next critical draw only when the previous damage roll happened. */
        private boolean critical;
        @Override public int nextInt(int bound) { boolean last=critical; critical=false; return last?bound-1:0; }
        @Override public long nextLong(long origin,long bound) { critical=true; return origin; }
    }

    /** World-authority fixture. Reflections expose bodies for assertions without widening the simulation API. */
    private static final class Scenario implements Party.Store {
        /** Local test authority. */
        final Party party;
        /** All issued test items, reconciled atomically for each admission. */
        ItemStock stock=new ItemStock(Map.of(),Map.of(),Map.of());

        /** @param slots validated resident placements */
        Scenario(Population.Slot... slots) {
            this(new ChunkMap(64,48,(x,y)->'g'),slots);
        }

        /** @param terrain authoritative fixture geometry @param slots validated resident placements */
        Scenario(org.jadv.protocol.terrain.Terrain terrain,Population.Slot... slots) {
            party=new Party(CLOCK,this,"arena",terrain,START,null);
            party.inhabitants(List.of(slots),new Random(3));
            party.setRolls(new Random(13));
        }

        /** @param name entrant name @param at verified initial point @param level trained level
         * @param weapon ordinary equipment type @return ordinary account-side identity
         */
        UUID enter(String name,Point at,int level,String weapon) {
            return enter(name,at,level,weapon,"mage");
        }

        /** @param name entrant name @param at verified initial point @param level trained level
         * @param weapon ordinary equipment type @param vocation trained profession @return character identity
         */
        UUID enter(String name,Point at,int level,String weapon,String vocation) {
            UUID hero=UUID.randomUUID();
            String key=UUID.randomUUID().toString();
            var item=new ItemInstance(key,weapon,null,null,hero.toString(),true);
            var items=new LinkedHashMap<>(stock.pieces());
            items.put(key,item);
            stock=new ItemStock(Map.of(),items,Map.of());
            party.enter(new Hero(hero,name,"human",vocation),HUMAN,new Party.Location("arena",at));
            party.train(hero,vocation.toUpperCase(java.util.Locale.ROOT),level,"",List.of(10,10,10,10,10,10));
            return hero;
        }

        /** @param hero viewer @param name visible authored actor @return current personally released observation */
        Actor observe(UUID hero,String name) {
            return party.view(hero).actors().stream().filter(a->a.name().equals(name)).findFirst().orElseThrow();
        }

        /** @param hero attacker @param actor selected current release */
        void strike(UUID hero,Actor actor) {
            party.command(hero,new Command("once",UUID.randomUUID().toString(),Long.toString(actor.reference()),0,0));
        }

        /** @param count simulation turns to advance */
        void steps(int count) { for (int i=0;i<count;i++) party.tick(); }

        /** @param name authored resident @return exact body @throws ReflectiveOperationException on changed fixture */
        ResidentNpc resident(String name) throws ReflectiveOperationException {
            return residents(name).getFirst();
        }

        /** @param name authored resident @return current bodies including any visible corpse
         * @throws ReflectiveOperationException when the isolated fixture changes
         */
        List<ResidentNpc> residents(String name) throws ReflectiveOperationException {
            return ((List<?>)field("residents").get(party)).stream().filter(ResidentNpc.class::isInstance)
                    .map(ResidentNpc.class::cast).filter(n->n.getName().equals(name)).toList();
        }

        /** @param hero admitted player @return exact walker @throws ReflectiveOperationException on changed fixture */
        Body visitor(UUID hero) throws ReflectiveOperationException {
            return (Body)((Map<?,?>)field("walkers").get(party)).get(hero);
        }

        /** @param name field already used by other simulation tests @return accessible fixture field
         * @throws ReflectiveOperationException on changed fixture
         */
        private static Field field(String name) throws ReflectiveOperationException {
            var result=Party.class.getDeclaredField(name);
            result.setAccessible(true);
            return result;
        }

        @Override public ItemStock load() { return stock; }
        @Override public ItemStock reconcile(ItemStock previous) { return stock; }
        @Override public boolean commit(ItemStock value,UUID id,String request) { fail("Unerwartete Buchung"); return false; }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail("Unerwartetes Löschen"); }
    }
}
