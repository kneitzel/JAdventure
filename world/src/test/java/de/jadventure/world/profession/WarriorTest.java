package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Settlement;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Boundary and live path checks with a real world and a single deterministic target. */
@Tag("JADV-104")
final class WarriorTest {
    /** Test geometry. */
    private final ChunkMap map=new ChunkMap(256,20,(x,y)->'g');
    /** Human starting profile. */
    private final List<Integer> stats=List.of(14,10,14,6,8,8);
    /** Test combatant. */
    private final TrainedBody unit=new TrainedBody(map,"Ida",new Point(15,15),.43);
    /** Equipment-independent defence. */
    private final Warrior fighter=unit.getTraining().getWarrior();

    /** Full stamina and no rage. */
    WarriorTest() {
        unit.getTraining().load("WARRIOR",1,"",stats);
        unit.setBook(new Abilities(14,6,8,14));
        unit.getBook().physical(true);
    }

    /** Half the ordinary cost, perfect boundary, repeated raising and quarter recovery. */
    @Test void block() {
        unit.getBook().adjust("Ausdauer",11000-unit.getBook().amount("Ausdauer"),0);
        fighter.guard(1,true);
        assertEquals(500000,fighter.block(7,1000000,0));
        assertEquals(0,unit.getBook().amount("Ausdauer"));
        for (int i=0;i<20;i++) unit.getBook().step(1000+i*50,true,2500);
        assertEquals(1850,unit.getBook().amount("Ausdauer"));
        unit.getBook().adjust("Ausdauer",9150,2000);
        fighter.guard(10,false);
        fighter.guard(11,true);
        assertEquals(500000,fighter.block(12,1000000,2000));
        fighter.guard(19,false);
        fighter.guard(21,true);
        unit.getBook().adjust("Ausdauer",11000,3000);
        assertEquals(1000000,fighter.block(26,1000000,3000));
        assertTrue(unit.getTraining().has("Konter",65));
        assertFalse(unit.getTraining().has("Konter",66));
    }

    /** Sliding cap, weighted defence, recovery during absence and death. */
    @Test void anger() {
        for (int interval:List.of(20,28,36,56,64)) {
            fighter.gain(250*interval,0,false);
            assertEquals(250*interval,unit.getBook().amount("Wut"));
            unit.getBook().adjust("Wut",-100000,0);
        }
        fighter.taken(1,190000,100);
        assertEquals(5000,unit.getBook().amount("Wut"));
        fighter.taken(1,190000,75);
        fighter.taken(1,190000,50);
        assertEquals(11250,unit.getBook().amount("Wut"));
        for (int i=0;i<100;i++) fighter.taken(19,190000,100);
        fighter.taken(20,190000,100);
        assertEquals(25000,unit.getBook().amount("Wut"));
        fighter.taken(21,190000,100);
        assertEquals(30000,unit.getBook().amount("Wut"));
        for (int i=0;i<20;i++) unit.getBook().step(50*i,false);
        assertEquals(25000,unit.getBook().amount("Wut"));
        var next=new Abilities(unit.getBook().save(1000,true),3000);
        assertEquals(15000,next.amount("Wut"));
        next.adjust("Leben",-200000,3000);
        next.step(3050,true);
        assertEquals(0,next.amount("Wut"));
    }

    /** Losing a milestone ends its effect without losing earlier techniques. */
    @Test void lowerLevel() {
        unit.getTraining().load("WARRIOR",40,"Berserker",stats);
        unit.getTraining().begin("Kampfrausch",0,200);
        unit.getTraining().begin("Raserei",0,100);
        unit.getTraining().load("WARRIOR",39,"Berserker",stats);
        assertFalse(unit.getTraining().has("Kampfrausch",1));
        assertTrue(unit.getTraining().has("Raserei",1));
        unit.getTraining().begin("Letztes Aufgebot",0,200);
        unit.getBook().maximum("Leben",200,true);
        unit.getTraining().load("WARRIOR",29,"Berserker",stats);
        assertEquals((50+10*stats.get(2))*1000,unit.getBook().maximum("Leben"));
    }

    /** Every profession milestone directly before and at the training level. */
    @Test void curriculum() {
        var list=List.of("Verteidiger","Waffenmeister","Berserker");
        var unlocks=List.of(List.of("Schildwall","Herausforderungsruf","","","","Unüberwindbar"),
                List.of("Präzisionsschlag","Rüstungsspalter","","Meisterparade","Klingenwirbel","Schwachstelle erkennen"),
                List.of("Raserei","Doppelschlag","Schmerz ignorieren","Verwüstung","Unaufhaltsam","Kampfrausch"));
        for (int i=0;i<3;i++) {
            for (int gate=10;gate<=50;gate+=5) for (int level:List.of(gate-1,gate)) {
                unit.getTraining().load("WARRIOR",level,list.get(i),stats);
                var names=unit.getTraining().arts().stream().map(Training.Art::title).toList();
                assertEquals(names.size(),names.stream().distinct().count());
                assertEquals(level>=10,fighter.trained(list.get(i),10));
                for (int j=0;j<6;j++) {
                    var name=unlocks.get(i).get(j);
                    if (!name.isEmpty()) assertEquals(level>=15+5*j,names.contains(name));
                }
                assertFalse(names.contains("Konzentrationsübung") || names.contains("Erholung"));
                assertFalse(names.stream().anyMatch(x->x.contains(" · ")));
                assertEquals(level>=25 && i==0?.5:1,fighter.push());
                assertEquals(level>=25 && i==1?15:20,fighter.switchSteps());
                if (level>=15) assertEquals(List.of(60,8,45).get(i)*(level>=45?950L:1000L),
                        unit.getTraining().requireArt(unlocks.get(i).getFirst()).delay());
                assertEquals(level>=50?8:6,fighter.wallSeconds());
                assertEquals(level>=50?10:8,fighter.frenzySeconds());
                assertEquals(level>=50?2000:1500,fighter.precision());
            }
        }
        unit.getTraining().load("WARRIOR",50,"Verteidiger",stats);
        assertEquals(12500,fighter.threat());
        unit.getTraining().load("WARRIOR",50,"Waffenmeister",stats);
        assertEquals(11000,fighter.offence(0,unit));
        unit.getTraining().load("WARRIOR",50,"Berserker",stats);
        fighter.gain(10000,0,false);
        assertEquals(12000,unit.getBook().amount("Wut"));
    }

    /** Real targeting, payment, replay and stance lock including loss of target. */
    @Test void live() {
        var id=UUID.randomUUID();
        var hero=new Hero(id,"Alva","human","warrior");
        var shield=new ItemInstance(UUID.randomUUID().toString(),"shield",null,null,id.toString(),true);
        var stock=new ItemStock(Map.of(),Map.of(shield.id(),shield),Map.of());
        // Isolate the smith so the nearby farmer cannot start a second fight.
        var map=new ChunkMap(256,20,(x,y)->x==17?'#':'g');
        var writes=new java.util.concurrent.atomic.AtomicInteger();
        var world=new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return stock; }
            @Override public boolean commit(ItemStock value,UUID key,String request) {
                assertFalse(value.pieces().get(shield.id()).equipped());
                assertEquals("swap",request);
                writes.incrementAndGet();
                return true;
            }
            @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
            @Override public boolean smith() { return true; }
        },"drachenwiese",map,new Point(16.2,15),new Point(90,15));
        world.enter(hero,new Race("human","Mensch","",180,43,100,100,"human",true),null);
        world.train(id,"WARRIOR",50,"Verteidiger",stats);
        world.abilities(id,unit.getBook());
        var key=UUID.randomUUID();
        world.technique(id,key,"Kampfschrei","","",false);
        assertEquals("Bereits ausgeführt",world.technique(id,key,"Kampfschrei","","",false));
        assertEquals(20000,unit.getBook().amount("Wut"));
        assertEquals(138000,unit.getBook().amount("Ausdauer"));
        world.tick();
        world.technique(id,UUID.randomUUID(),"Deckung","","",false);
        world.tick();
        world.technique(id,UUID.randomUUID(),"Defensiv","","",false);
        assertEquals("Defensiv · Deckung",world.posture(id));
        world.tick();
        assertThrows(IllegalArgumentException.class,()->world.technique(id,UUID.randomUUID(),"Offensiv","","",false));
        world.technique(id,UUID.randomUUID(),"Deckung","","",false);
        world.tick();
        assertThrows(IllegalArgumentException.class,()->world.technique(id,UUID.randomUUID(),"Schwerer Schlag","0","",false));
        assertEquals(138000,world.stamina(id));
        var target=world.view(id).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow();
        world.technique(id,UUID.randomUUID(),"Schwerer Schlag",Long.toString(target.reference()),"",false);
        world.tick();
        assertEquals(123000,world.stamina(id));
        assertTrue(world.credits().stream().anyMatch(c->c.kind().equals("damage") && c.amount()>0));
        assertTrue(world.retained(id));
        var smith=world.credits().stream().filter(c->c.target() instanceof Npc).findFirst().orElseThrow().target();
        world.command(id,new org.jadv.protocol.message.Command("unequip","swap",shield.id(),0,0));
        for (int step=1;step<20;step++) world.tick();
        assertEquals(0,writes.get());
        world.tick();
        assertEquals(1,writes.get());
        smith.getBook().adjust("Leben",-smith.getBook().amount("Leben"),0);
        assertFalse(smith.alive());
        for (int i=0;i<102;i++) {
            world.tick();
            assertFalse(world.credits().stream().anyMatch(c->c.target()==smith && c.kind().equals("damage")));
        }
        assertFalse(world.retained(id));
    }

    /** Watch and interception on the same actor produce one 40 percent transfer. */
    @Test void links() {
        var id=UUID.randomUUID();
        var victim=UUID.randomUUID();
        var party=new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
            @Override public boolean commit(ItemStock value,UUID key,String request) { fail(); return false; }
            @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
        },"grenzland",map,new Point(84,15.5),new Point(85.5,15.5));
        party.setRolls(new java.util.Random(23));
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        party.enter(new Hero(id,"Alva","human","warrior"),race,null);
        party.enter(new Hero(victim,"Berta","human"),race,null);
        party.train(id,"WARRIOR",15,"Verteidiger",stats);
        party.abilities(id,unit.getBook());
        unit.getBook().adjust("Wut",20000,0);
        assertThrows(IllegalArgumentException.class,()->party.technique(id,UUID.randomUUID(),"Abfangen","","Berta",false));
        party.rules(p->false,(a,b)->true,false,(a,b)->{});
        party.technique(id,UUID.randomUUID(),"Bewachen","","Berta",false);
        party.tick();
        var origin=party.point(id);
        var position=party.point(victim);
        party.intervene("teleport",id.toString(),new Point(position.x()-12,position.y()),"",ignored->{});
        party.technique(id,UUID.randomUUID(),"Abfangen","","Berta",false);
        party.intervene("teleport",id.toString(),origin,"",ignored->{});
        var dragon=party.view(victim).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.command(victim,new org.jadv.protocol.message.Command("once","live",Long.toString(dragon.reference()),0,0));
        for (int i=0;i<17;i++) party.tick();
        var links=party.credits().stream().filter(c->c.kind().equals("redirect")).toList();
        assertEquals(1,links.size());
        var link=links.getFirst();
        assertEquals(id,link.source().getHero());
        assertEquals(victim,link.target().getHero());
        long total=party.credits().stream().filter(c->c.kind().equals("damage") && c.source().getName().equals(dragon.name())
                && (c.target()==link.target() || c.target()==link.source())).mapToLong(Settlement.Credit::amount).sum();
        assertEquals(total*4/10,link.amount());
        party.intervene("teleport",id.toString(),new Point(position.x()-12,position.y()),"",ignored->{});
        party.tick();
        assertTrue(link.target().getLinks().stream().noneMatch(l->l.protector()==link.source()));
        party.intervene("teleport",id.toString(),new Point(position.x()-10,position.y()),"",ignored->{});
        party.tick();
        assertTrue(link.target().getLinks().stream().anyMatch(l->l.protector()==link.source() && l.share()==4000));
        party.intervene("teleport",id.toString(),position,"",ignored->{});
        for (int i=19;i<161;i++) party.tick();
        var remaining=link.target().getLinks().stream().filter(l->l.protector()==link.source()).toList();
        assertEquals(1,remaining.size());
        assertEquals(1000,remaining.getFirst().share());
        var hit=new Damage.Hit(Damage.Reaction.HIT,false,List.of(new Damage.Portion("blunt",100000,0,100000)),100000);
        party.getHealth().hit(new Npc(map,"Wolf",new Point(84,15),.3),link.target(),hit,0);
        party.tick();
        var resumed=party.credits().stream().filter(c->c.kind().equals("redirect") && c.target()==link.target()
                && c.source()==link.source()).toList();
        assertTrue(resumed.stream().anyMatch(c->c.amount()==10000));
    }

    /** Death during the temporary increase restores the normal maximum before removing effects. */
    @Test void lastStand() {
        var id=UUID.randomUUID();
        var world=new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
            @Override public boolean commit(ItemStock value,UUID key,String request) { fail(); return false; }
            @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
        },"grenzland",map,new Point(16.2,15),new Point(90,15));
        world.enter(new Hero(id,"Alva","human","warrior"),
                new Race("human","Mensch","",180,43,100,100,"human",true),null);
        world.train(id,"WARRIOR",50,"Verteidiger",stats);
        world.abilities(id,unit.getBook());
        unit.getBook().adjust("Wut",20000,0);
        int normal=unit.getBook().maximum("Leben");
        world.technique(id,UUID.randomUUID(),"Letztes Aufgebot","","",false);
        assertTrue(unit.getBook().maximum("Leben")>normal);
        unit.getBook().adjust("Leben",-unit.getBook().amount("Leben"),0);
        world.tick();
        assertEquals(normal,unit.getBook().maximum("Leben"));
        assertEquals(0,unit.getBook().amount("Leben"));
    }

    /** Only this protector's contributions disappear on reset. */
    @Test void clearLinks() {
        var recipient=new TrainedBody(map,"Ria",new Point(16,15),.3);
        var other=new Settlement.Link(recipient,2000,0);
        fighter.protect(recipient,3000,0);
        recipient.protect(other);
        assertTrue(fighter.protects(recipient));
        fighter.clear();
        assertEquals(List.of(other),recipient.getLinks());
        assertFalse(fighter.protects(recipient));
    }

    /** A new body with the same hero ID cannot inherit the original shout. */
    @Test void detached() {
        var id=UUID.randomUUID();
        var victim=UUID.randomUUID();
        var party=new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
            @Override public boolean commit(ItemStock value,UUID key,String request) { fail(); return false; }
            @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
        },"grenzland",map,new Point(84,15.5),new Point(85.5,15.5));
        party.setRolls(new java.util.Random(23));
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        party.enter(new Hero(id,"Alva","human","warrior"),race,null);
        party.enter(new Hero(victim,"Berta","human"),race,null);
        party.train(id,"WARRIOR",15,"Verteidiger",stats);
        party.abilities(id,unit.getBook());
        unit.getBook().adjust("Wut",20000,0);
        party.rules(p->false,(a,b)->true,false,(a,b)->{});
        party.technique(id,UUID.randomUUID(),"Schlachtruf","","",false);
        var dragon=party.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.command(id,new org.jadv.protocol.message.Command("once","live",Long.toString(dragon.reference()),0,0));
        for (int i=0;i<17;i++) party.tick();
        var caster=party.credits().stream().flatMap(c->java.util.stream.Stream.of(c.source(),c.target()))
                .filter(b->id.equals(b.getHero())).findFirst().orElseThrow();
        var shout=Training.of(caster).getWarrior();
        assertEquals(2,shout.getAllies().size());
        party.leave(victim);
        party.enter(new Hero(victim,"Berta","human"),race,null);
        party.tick();
        assertEquals(List.of(caster),shout.getAllies());
    }

    /** The client's explicit attack cancellation also stops the charge approach. */
    @Test void cancelCharge() {
        var id=UUID.randomUUID();
        var start=new Point(10,15);
        var world=new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
            @Override public boolean commit(ItemStock value,UUID key,String request) { fail(); return false; }
            @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
            @Override public boolean smith() { return true; }
        },"drachenwiese",map,start,new Point(90,15));
        world.enter(new Hero(id,"Alva","human","warrior"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        world.train(id,"WARRIOR",15,"Verteidiger",stats);
        world.abilities(id,unit.getBook());
        var target=world.view(id).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow();
        world.technique(id,UUID.randomUUID(),"Sturmangriff",Long.toString(target.reference()),"",false);
        world.command(id,new org.jadv.protocol.message.Command("cancel","halt","",0,0));
        for (int i=0;i<40;i++) {
            world.tick();
            assertEquals(start,world.point(id));
            assertFalse(world.credits().stream().anyMatch(c->id.equals(c.source().getHero())));
        }
    }

    /** A broken off-hand cannot pay for a second strike. A new smith starts free of the old slow. */
    @Test @Tag("JADV-91") void dualStrikeAndRespawn() {
        var id=UUID.randomUUID();
        var binding=new Craft.Binding(Craft.Trigger.EQUIP,Craft.Target.CHARACTER,null);
        var permanent=new Craft.State("Schwert",Craft.Quality.COMMON,20,0,0,0,3,Craft.Clock.PLAY,0,binding,null,Map.of());
        var blade=new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,id.toString(),true).crafted(permanent);
        var state=new Craft.State("Dolch",Craft.Quality.COMMON,20,0,10,9,3,Craft.Clock.PLAY,0,binding,null,Map.of());
        var dagger=new ItemInstance(UUID.randomUUID().toString(),"dagger",null,null,id.toString(),true,null,"off");
        for (boolean broken:new boolean[]{true,false}) {
            var off=dagger.crafted(broken?state.spend(9,0):state);
            var stock=new ItemStock(Map.of(),Map.of(blade.id(),blade,off.id(),off),Map.of());
            var world=new Party(Clock.systemUTC(),new Party.Store() {
                @Override public List<String> smithGear() { return List.of("sword","shield","greatsword","ring"); }
                @Override public ItemStock load() { return stock; }
                @Override public boolean commit(ItemStock value,UUID key,String request) { fail(); return false; }
                @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
                @Override public boolean smith() { return true; }
            },"drachenwiese",map,new Point(16.2,15),new Point(90,15));
            var ranges=new java.util.ArrayList<String>();
            world.setRolls(new java.util.Random(23) {
                @Override public long nextLong(long origin,long bound) {
                    ranges.add(origin+"-"+(bound-1));
                    return origin;
                }
                @Override public int nextInt(int bound) { return bound-1; }
            });
            world.enter(new Hero(id,"Alva","human","warrior"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
            world.train(id,"WARRIOR",50,"Berserker",stats);
            world.abilities(id,unit.getBook());
            unit.getBook().adjust("Wut",50000,0);
            var target=world.view(id).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow();
            assertEquals(java.util.Set.of("worn-sword","worn-shield"),target.equipped());
            var ref=Long.toString(target.reference());
            if (broken) {
                int rage=unit.getBook().available("Wut"),stamina=world.stamina(id);
                var error=assertThrows(IllegalArgumentException.class,()->world.technique(id,UUID.randomUUID(),"Doppelschlag",ref,"",false));
                assertEquals("Voraussetzung fehlt",error.getMessage());
                assertEquals(rage,unit.getBook().available("Wut"));
                assertEquals(stamina,world.stamina(id));
                continue;
            }
            world.technique(id,UUID.randomUUID(),"Doppelschlag",ref,"",false);
            assertEquals(List.of("18-26","6-10"),ranges);
            world.tick();
            var credit=world.credits().getFirst();
            var smith=(Npc)credit.target();
            assertEquals(java.util.Set.of("worn-greatsword"),world.view(id).actors().stream()
                    .filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow().equipped());
            assertEquals(List.of(24L*Damage.ONE,5L*Damage.ONE),world.credits().stream()
                    .filter(c->c.target()==smith && id.equals(c.source().getHero()) && c.kind().equals("damage"))
                    .map(Settlement.Credit::amount).toList());
            var attacker=Training.of(credit.source());
            attacker.getWarrior().setWeak(smith);
            attacker.getRogue().setMarked(smith);
            attacker.getPaladin().setMarked(smith);
            smith.getTraining().begin("Verlangsamung",1,1000);
            long value=300*Damage.ONE;
            var hit=new Damage.Hit(Damage.Reaction.HIT,false,List.of(new Damage.Portion("slash",value,0,value)),value);
            world.getHealth().hit(credit.source(),smith,hit,0);
            world.tick();
            assertFalse(smith.alive());
            smith.getWards().add(new Settlement.Ward(smith,1,1000,java.util.Set.of(),10));
            smith.protect(new Settlement.Link(credit.source(),3000,0));
            for (int i=0;i<600;i++) world.tick();
            assertFalse(smith.alive());
            assertNull(attacker.getWarrior().getWeak());
            assertNull(attacker.getRogue().getMarked());
            assertNull(attacker.getPaladin().getMarked());
            assertFalse(smith.getThreat().busy());
            var fresh=world.view(id).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow();
            assertNotEquals(target.reference(),fresh.reference());
            assertEquals(java.util.Set.of("worn-sword","worn-shield"),fresh.equipped());
            world.command(id,new org.jadv.protocol.message.Command("once","stale",ref,0,0));
            assertEquals("Ziel nicht freigegeben",world.view(id).notice());
            world.command(id,new org.jadv.protocol.message.Command("once","fresh",Long.toString(fresh.reference()),0,0));
            for (int step=0;step<40 && world.credits().isEmpty();step++) world.tick();
            var replacement=(Npc)world.credits().getFirst().target();
            assertNotSame(smith,replacement);
            assertNotEquals(smith.getCharacter().getId(),replacement.getCharacter().getId());
            assertEquals(smith.getCharacter().getPlacement(),replacement.getCharacter().getPlacement());
            assertTrue(replacement.alive());
            assertFalse(replacement.getTraining().has("Verlangsamung",world.step()));
            assertTrue(replacement.getWards().isEmpty());
            assertTrue(replacement.getLinks().isEmpty());
        }
    }
}
