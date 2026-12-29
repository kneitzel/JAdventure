package de.jadventure.world.inventory;

import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/** Standard actions through real accepted Party commands and transactional inventory state. */
@Tag("JADV-187")
final class OrdinaryAttacksTest {
    /** Created by JUnit. */
    OrdinaryAttacksTest() {}

    /** Exact source point and nonmoving opponents keep timing and range measurable. */
    private static final Point START=new Point(14.5,15.5);
    /** No regeneration or booking expiry advances while examining individual simulation turns. */
    private static final Clock CLOCK=Clock.fixed(Instant.EPOCH,ZoneOffset.UTC);
    /** Vision sufficient to identify the named targets at the tested distances. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,200,100,"human",true);

    /** Staff stays in melee and wand releases neutral-range nonphysical damage without mana. */
    @Test void manaFreeWeapons() {
        var staff=new Encounter("priest",new Point(16.5,15.5));
        staff.enter(staff.weapon("staff",null));
        staff.emptyMana();
        staff.attack("once",staff.target("Ziel 1"));
        staff.steps(9);
        assertEquals(0,staff.damage("blunt"));
        staff.steps(1);
        assertEquals(1,staff.damage("blunt"));
        assertEquals(0,staff.party.abilities(staff.hero).amount("Mana"));
        assertTrue(staff.notice().startsWith("Stabschlag"));

        var wand=new Encounter("mage",new Point(21.5,15.5));
        wand.enter(wand.weapon("wand",null));
        wand.emptyMana();
        wand.attack("once",wand.target("Ziel 1"));
        wand.steps(7);
        assertEquals(START,wand.party.point(wand.hero));
        assertEquals(0,wand.damage("arcane"));
        wand.steps(1);
        assertEquals(1,wand.damage("arcane"));
        assertEquals(START,wand.party.point(wand.hero));
        assertEquals(0,wand.party.abilities(wand.hero).amount("Mana"));
        assertTrue(wand.notice().startsWith("Arkanimpuls"));
    }

    /** Only the equipped matching lot is decremented at release, and the final one cannot repeat. */
    @Test void arrowAtReleaseAndLastRepeat() {
        var world=new Encounter("rogue",12,new Point(22.5,15.5));
        var ammo=world.arrows(2,1,"standard",true);
        var spare=world.arrows(8,2,"fremd",false);
        world.enter(world.weapon("bow",null),ammo,spare);
        world.attack("attack",world.target("Ziel 1"));
        world.steps(11);
        assertEquals(2,world.units(ammo));
        assertEquals(0,world.writes);
        assertEquals(0,world.damage("pierce"));
        world.steps(1);
        assertEquals(1,world.units(ammo));
        assertEquals(1,world.writes);
        assertEquals(1,world.damage("pierce"));
        assertTrue(world.notice().startsWith("Bogenschuss"));
        world.steps(38);
        assertEquals(0,world.units(ammo));
        assertEquals(2,world.writes);
        assertEquals(1,world.damage("pierce"));
        world.steps(90);
        assertEquals(2,world.writes);
        assertEquals(8,world.units(spare));
        world.attack("once",world.target("Ziel 1"));
        assertEquals("Pfeile fehlen",world.notice());
    }

    /** A nonrenewed cost is rechecked and may not transfer an old windup to a replacement lot. */
    @Test void deferredCostAndChangedStack() {
        var world=new Encounter("rogue",new Point(20.5,15.5));
        var bow=world.weapon("bow",null);
        var ammo=world.arrows(2,1,"standard",true);
        var other=world.arrows(4,1,"standard",false);
        world.enter(bow,ammo,other);
        world.holdCost=true;
        world.attack("once",world.target("Ziel 1"));
        world.steps(12);
        assertEquals(0,world.writes);
        assertEquals(1,world.reservations);
        assertEquals(0,world.damage("pierce"));
        world.replace(bow,ammo.placed(false,null),other.placed(true,"ammo"));
        world.holdCost=false;
        world.steps(20);
        assertEquals(1,world.reservations);
        assertEquals(0,world.writes);
        assertEquals(2,world.units(ammo));
        assertEquals(4,world.units(other));
        assertEquals(100,world.target("Ziel 1").inspection().lifePercent());
    }

    /** Loss of personal recognition during a delayed release invalidates the old cost and target. */
    @Test void sightLossDuringDeferredCost() {
        var world=new Encounter("rogue",new Point(20.5,15.5));
        var ammo=world.arrows(2,1,"standard",true);
        world.enter(world.weapon("bow",null),ammo);
        var seen=world.target("Ziel 1");
        world.holdCost=true;
        world.attack("once",seen);
        world.steps(12);
        assertEquals(1,world.reservations);
        world.party.land(world.hero,new Point(58.5,35.5));
        world.holdCost=false;
        world.steps(1);
        assertEquals(1,world.reservations);
        assertEquals(2,world.units(ammo));
        assertEquals(0,world.writes);
        world.party.land(world.hero,START);
        assertNotEquals(seen.reference(),world.target("Ziel 1").reference());
        world.attack("once",seen);
        assertEquals("Ziel nicht freigegeben",world.notice());
    }

    /** Stop cancels a prepared arrow; a directed follow-up then uses only the newly selected target. */
    @Test void stopAndTargetChange() {
        var world=new Encounter("rogue",new Point(20.5,15.5),new Point(20.5,18.5));
        var ammo=world.arrows(3,1,"standard",true);
        world.enter(world.weapon("bow",null),ammo);
        var old=world.target("Ziel 1");
        world.attack("attack",old);
        world.steps(3);
        world.party.stop(world.hero);
        world.steps(45);
        assertEquals(3,world.units(ammo));
        assertEquals(100,world.target("Ziel 1").inspection().lifePercent());
        world.attack("once",world.target("Ziel 2"));
        world.steps(12);
        assertEquals(2,world.units(ammo));
        assertEquals(1,world.damage("pierce"));
        assertEquals(100,world.target("Ziel 1").inspection().lifePercent());
        assertTrue(world.target("Ziel 2").inspection().lifePercent()<100);
        world.steps(70);
        assertEquals(1,world.writes);
    }

    /** A broken or forbidden weapon never falls through to fists, whereas an off-hand dagger strikes once. */
    @Test void wornWeaponAndUnarmed() {
        var broken=new Encounter("priest",new Point(16.2,15.5));
        var state=broken.condition(0,null);
        broken.enter(broken.weapon("staff",null).crafted(state));
        broken.attack("once",broken.target("Ziel 1"));
        assertEquals("Waffe nicht verwendbar",broken.notice());
        broken.steps(24);
        assertEquals(100,broken.target("Ziel 1").inspection().lifePercent());

        var wrong=new Encounter("priest",new Point(16.2,15.5));
        wrong.enter(wrong.weapon("dagger","main"));
        wrong.attack("once",wrong.target("Ziel 1"));
        assertEquals("Waffe nicht verwendbar",wrong.notice());

        var dagger=new Encounter("rogue",new Point(16.2,15.5));
        dagger.enter(dagger.weapon("dagger","off"));
        dagger.attack("once",dagger.target("Ziel 1"));
        dagger.steps(6);
        assertEquals(1,dagger.damage("slash"));
        assertEquals(0,dagger.damage("blunt"));

        var dual=new Encounter("rogue",new Point(16.2,15.5));
        dual.enter(dual.weapon("dagger","main"),dual.weapon("dagger","off"));
        dual.attack("once",dual.target("Ziel 1"));
        dual.steps(6);
        assertEquals(2,dual.damage("slash"));

        var fist=new Encounter("warrior",new Point(15.8,15.5));
        fist.enter(fist.weapon("shield",null));
        fist.attack("once",fist.target("Ziel 1"));
        fist.steps(8);
        assertEquals(1,fist.damage("blunt"));
    }

    /** A zero weapon budget still retains the independently counted intellect contribution. */
    @Test @Tag("JADV-194") void zeroBudgetKeepsAttributes() {
        var world=new Encounter("mage",new Point(21.5,15.5));
        var profile=Game.JSON.createObjectNode();
        profile.putObject("slotFactor").put("ONE_HAND",0);
        world.party.ordinaryBudget(ItemBudget.fromProfile(profile));
        world.enter(world.weapon("wand",null).crafted(world.condition(100,1)));
        world.attack("once",world.target("Ziel 1"));
        world.steps(8);
        assertEquals(1,world.damage("arcane"));
        assertTrue(world.notice().matches("Arkanimpuls · Trefferwert (2|3|4)( · kritisch)?"),world.notice());
    }

    /** One exact isolated resident simulation and in-memory ledger for release tests. */
    private static final class Encounter implements Party.Store {
        /** Authenticated owner of every equipped test piece. */
        private final UUID hero=UUID.randomUUID();
        /** Character class chosen before admission. */
        private final String vocation;
        /** Authoritative simulation. */
        private final Party party;
        /** Last durable snapshot. */
        private ItemStock stock;
        /** Committed cost transactions. */
        private int writes;
        /** Material reservation attempts made after successful target rechecks. */
        private int reservations;
        /** An independent storage writer may temporarily own the ledger. */
        private boolean holdCost;

        /** @param vocation controlled class @param targets exact resident origins */
        private Encounter(String vocation,Point... targets) { this(vocation,0,targets); }

        /** @param vocation controlled class @param chase allowed pursuit distance @param targets exact resident origins */
        private Encounter(String vocation,double chase,Point... targets) {
            this.vocation=vocation;
            party=new Party(CLOCK,this,"arena",new ChunkMap(64,48,(x,y)->'g'),START,null);
            var slots=new java.util.ArrayList<Population.Slot>();
            for (int i=0;i<targets.length;i++) {
                var kind=new Population.Kind(UUID.randomUUID(),"Ziel "+(i+1),"HARE","hare",false,.4,
                        Population.Aggression.PASSIVE,0,chase,0,0);
                slots.add(new Population.Slot("yard",i,kind,targets[i],null,0,
                        List.of(new Population.LevelWeight(1,1)),0,0,false,null));
            }
            party.inhabitants(slots,new java.util.Random(19));
            party.setRolls(new java.util.Random(9));
        }

        /** @param pieces initial private possession set */
        private void enter(ItemInstance... pieces) {
            replace(pieces);
            party.enter(new Hero(hero,"Probe","human",vocation),HUMAN,new Party.Location("arena",START));
            party.train(hero,vocation.toUpperCase(java.util.Locale.ROOT),1,"",List.of(10,10,10,10,10,10));
            if (vocation.equals("warrior") || vocation.equals("rogue")) party.abilities(hero).physical(vocation.equals("warrior"));
        }

        /** @param pieces replacement durable equipment snapshot */
        private void replace(ItemInstance... pieces) {
            var items=new LinkedHashMap<String,ItemInstance>();
            for (var item:pieces) items.put(item.id(),item);
            stock=new ItemStock(Map.of(),items,Map.of());
        }

        /** @param type selected equipment @param place optional alternate slot @return exact fixture weapon */
        private ItemInstance weapon(String type,String place) {
            return new ItemInstance(UUID.randomUUID().toString(),type,null,null,hero.toString(),true,null,place);
        }

        /** @param count initial arrows @param edition stack edition @param properties matching key
         * @param equipped whether selected in ammo @return exact fixture stack
         */
        private ItemInstance arrows(int count,long edition,String properties,boolean equipped) {
            return new ItemInstance(UUID.randomUUID().toString(),"arrow",null,null,hero.toString(),equipped,
                    new Packing.Lot(edition,count,properties),equipped?"ammo":null);
        }

        /** @param durability remaining wear @param level optional global item level @return individual equipment condition */
        private Craft.State condition(int durability,Integer level) {
            return new Craft.State("Probe",Craft.Quality.POOR,1,0,100,durability,-1,Craft.Clock.REAL,0,
                    new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,Map.of(),null,level);
        }

        /** @param name displayed opponent @return ordinary personal reference */
        private Actor target(String name) {
            return party.view(hero).actors().stream().filter(a->a.name().equals(name)).findFirst().orElseThrow();
        }

        /** @param action ordinary once or repeat verb @param target exact current observation */
        private void attack(String action,Actor target) {
            party.command(hero,new Command(action,UUID.randomUUID().toString(),Long.toString(target.reference()),0,0));
        }

        /** Exhaust mana while the clock remains fixed. */
        private void emptyMana() {
            var book=party.abilities(hero);
            book.adjust("Mana",-book.maximum("Mana"),0);
        }

        /** @param count logical turns to advance */
        private void steps(int count) { for (int i=0;i<count;i++) party.tick(); }

        /** @param type expected damage category @return count of positive credits this turn */
        private long damage(String type) {
            return party.credits().stream().filter(c->c.kind().equals("damage") && c.type().equals(type) && c.amount()>0).count();
        }

        /** @return latest private command feedback */
        private String notice() { return party.view(hero).notice(); }

        /** @param item exact committed stack @return current units or zero for an exhausted stack */
        private int units(ItemInstance item) {
            var present=stock.pieces().get(item.id());
            return present==null?0:present.units();
        }

        @Override public ItemStock load() { return stock; }
        @Override public ItemStock reconcile(ItemStock previous) { return stock; }
        @Override public boolean reserveCost() { reservations++; return !holdCost; }
        @Override public boolean commit(ItemStock value,UUID id,String request) {
            assertEquals(hero,id);
            assertTrue(request.startsWith("skill-"));
            stock=value;
            writes++;
            return true;
        }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail("Unerwartetes Löschen"); }
    }
}
