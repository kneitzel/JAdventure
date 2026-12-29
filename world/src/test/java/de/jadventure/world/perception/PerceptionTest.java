package de.jadventure.world.perception;

import de.jadventure.world.combat.Actions;
import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Combat;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import de.jadventure.world.terrain.Editions;
import de.jadventure.world.terrain.GroundDraft;
import java.io.IOException;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The same world observed through distinct protobuf streams. */
@Tag("JADV-55")
@Tag("JADV-56")
final class PerceptionTest {
    /** Created by JUnit. */
    PerceptionTest() {}

    /** Test protection is applied separately where a refusal is being observed. */
    private static final Combat.Policy OPEN=new Combat.Policy(point->false,(first,second)->false,false);

    /** Wall inserted between two successive observations in one step. */
    private int wall=-1;
    /** Test map has a long, initially open road. */
    private final ChunkMap map=new ChunkMap(256,20,(x,y)->x==wall?'#':'g');
    /** Origin shared by both observers. */
    private final Point start=new Point(15.5,15.5);
    /** Loose piece at outline distance. */
    private final ItemStock stock=ItemStock.fresh(Map.of("secret",new ItemSpawn("sword",new Point(25,15.5),null)));
    /** Do not allow this test to write any piece. */
    private final Party party=new Party(Clock.systemUTC(),new Party.Store() {
        @Override public ItemStock load() { return stock; }
        @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
    },"grenzland",map,start,new Point(85.5,15.5),new Point(160.5,15.5));

    /**
     * @param name test character
     * @param strength observer attribute
     * @param x initial position along road
     * @return public test character
     */
    private Hero enter(String name,int strength,double x) {
        var hero=new Hero(UUID.randomUUID(),name,"human");
        party.enter(hero,new Race("human","Mensch","",180,43,strength,100,"human",true),
                new Party.Location("grenzland",new Point(x,15.5)));
        return hero;
    }

    /** One receiver with its own sequence and independent reconstructed state. */
    private final class Stream {
        /** Sending side. */
        final Updates tx=new Updates();
        /** Receiving side. */
        final Updates rx=new Updates();

        /** Request and join the next view from this observer’s base.
         * @param world current authority
         * @param hero observer
         * @return reconstructed state
         * @throws IOException on invalid exchange */
        Frame exchange(Party world,UUID hero) throws IOException {
            return apply(tx.send(world.view(hero),world.step(),rx.sequence()));
        }

        /** Pass a candidate through the account codec before applying it.
         * @param play one projection
         * @return complete release or null after a gap
         * @throws IOException on invalid exchange */
        Frame apply(Play play) throws IOException {
            var bytes=AccountPacket.command(1,"frame","","","","").withPlay(play).encode();
            return rx.apply(AccountPacket.decode(bytes,true).play());
        }

        /** Start without a baseline. */
        Stream() {}

        /**
         * @param hero observer
         * @param full request a fresh projection
         * @return decoded and merged frame
         * @throws IOException on invalid response
         */
        Frame read(Hero hero,boolean full) throws IOException {
            var play=tx.send(party.view(hero.id()),party.step(),full?0:rx.sequence());
            return apply(play);
        }
    }

    /** Release the actual body only with identity and remove it as the actor moves away.
     * @throws IOException on invalid full or incremental encoding
     */
    @Test @Tag("JADV-166") @Tag("JADV-167") void forms() throws IOException {
        var observer=enter("Asta",100,start.x());
        var orc=new Hero(UUID.randomUUID(),"Mira","orc","mage",BodyForm.ORC_FEMALE);
        var race=new Race("orc","Ork","",180,43,100,100,"orc",true);
        party.enter(orc,race,new Party.Location("grenzland",new Point(24.5,15.5)));
        var view=new Stream();
        var seen=view.read(observer,true).actors().stream().filter(a->a.name().equals("Mira")).findFirst().orElseThrow();
        assertSame(BodyForm.ORC_FEMALE,seen.form());
        assertEquals("mage",seen.vocation());
        party.command(orc.id(),new Command("move","approach-limit","",31.5,15.5));
        for (int step=0;step<140;step++) party.tick();
        var own=new Stream().read(orc,true).actors().stream().filter(a->a.observation()==0).findFirst().orElseThrow();
        assertSame(BodyForm.ORC_FEMALE,own.form());
        assertEquals("mage",own.vocation());
        var distant=view.read(observer,false).actors();
        assertTrue(distant.stream().anyMatch(a->a.name().startsWith("Ork · ") && a.form()==null && a.vocation().isEmpty()));
        assertTrue(distant.stream().noneMatch(a->a.form()==BodyForm.ORC_FEMALE));
        party.command(orc.id(),new Command("move","outline-limit","",37.5,15.5));
        for (int step=0;step<140;step++) party.tick();
        assertTrue(view.read(observer,false).actors().stream().anyMatch(a->a.x()==37.5
                && a.name().startsWith("Gestalt · ") && a.form()==null && a.vocation().isEmpty()));
        party.command(orc.id(),new Command("move","out-of-range","",60.5,15.5));
        for (int step=0;step<240;step++) party.tick();
        assertTrue(view.read(observer,false).actors().stream().noneMatch(a->a.x()>31.5 && a.x()<65));
    }

    /** Only personally recognized, explicitly approved appearances carry artwork or pose details. */
    @Test @Tag("JADV-174") void animalRelease() {
        var eyes=new Perception(100);
        var size=new Sight.Target(1800,100);
        var wolf=resident(true);
        wolf.animate("walk",0,true);
        var near=eyes.actor(map,start,wolf,size,2,Set.of());
        assertSame(AnimalAppearance.WOLF,near.animal());
        assertEquals("Wache · Prüfrolle",near.name());
        assertEquals(new Actor.Inspection(1,100,false),near.inspection());
        var shared=new HashSet<Npc>();
        eyes.share(shared);
        assertTrue(shared.isEmpty());
        wolf.struck(3);
        assertEquals("hit",eyes.actor(map,start,wolf,size,4,Set.of()).action());
        wolf.setPosition(new Point(31.5,15.5));
        var appearance=eyes.actor(map,start,wolf,size,6,Set.of());
        assertSame(AnimalAppearance.WOLF,appearance.animal());
        assertTrue(appearance.name().startsWith("Tier · "));
        assertNull(appearance.inspection());
        assertNotEquals(near.observation(),appearance.observation());
        wolf.setPosition(new Point(37.5,15.5));
        var outline=eyes.actor(map,start,wolf,size,8,Set.of());
        assertNull(outline.animal());
        assertNull(outline.inspection());
        assertEquals("idle",outline.action());
        assertTrue(outline.name().startsWith("Gestalt · "));
        assertNull(eyes.actor(map,start,resident(false),size,10,Set.of()).animal());
    }

    /** A neutral animal has an exact personal action grant and independent per-viewer hostility. */
    @Test @Tag("JADV-174") void personalResidentStatus() {
        var eyes=new Perception(100);
        var first=new Body(map,"Mira",start,.43);
        var witness=new Body(map,"Noah",start,.43);
        var size=new Sight.Target(1800,100);
        var wolf=resident(true);
        var neutral=eyes.resident(map,first,wolf,size,1,Set.of(),OPEN);
        assertEquals(0,neutral.attitude());
        assertTrue(neutral.harmfulTarget());
        wolf.getThreat().add(first,5,1);
        var opponent=eyes.resident(map,first,wolf,size,2,Set.of(),OPEN);
        assertEquals(neutral.key(),opponent.key());
        assertEquals(-1,opponent.attitude());
        var unrelated=new Perception(101).resident(map,witness,wolf,size,2,Set.of(),OPEN);
        assertEquals(0,unrelated.attitude());
        assertTrue(unrelated.harmfulTarget());
        var protectedView=eyes.resident(map,first,wolf,size,3,Set.of(),new Combat.Policy(start::equals,(a,b)->false,false));
        assertEquals(opponent.reference(),protectedView.reference());
        assertFalse(protectedView.harmfulTarget());
        assertFalse(opponent.sameObservation(protectedView));
    }

    /** Releasing an interrupted attack immediately replaces the previously published windup. */
    @Test @Tag("JADV-174") void animalWindup() {
        var wolf=resident(true);
        var quarry=new Body(map,"Mira",new Point(25.5,15.5),.43);
        var weapon=new Actions.Weapon("hand",1,AnimalAppearance.WINDUP_STEPS,AnimalAppearance.RECOVERY_STEPS,30,0);
        assertTrue(wolf.getActions().request(2,new Actions.Order(quarry,0,false)));
        assertNull(wolf.getActions().step(2,weapon,order->true,null,actor->true));
        assertEquals("attack",wolf.view(4,Set.of()).action());
        assertEquals(.1,wolf.view(4,Set.of()).elapsed());
        assertNull(wolf.getActions().step(5,weapon,order->false,null,actor->true));
        assertEquals("idle",wolf.view(5,Set.of()).action());
    }

    /** A stationary observer's cached rows expire when an animal starts or finishes a one-shot pose. */
    @Test @Tag("JADV-174") void animalPoseCache() {
        var geometry=new Editions(map);
        var eyes=new Perception(100);
        var audience=new Audience();
        var observer=new Body(geometry,"Mira",start,.43);
        var wolf=resident(true);
        var size=new Sight.Target(1800,100);
        var initial=watch(audience,geometry,observer,eyes,wolf,size,1);
        assertTrue(audience.current(initial,geometry,observer,eyes,OPEN,2));
        wolf.getBook().adjust("Leben",-wolf.getBook().maximum("Leben")/2,0);
        assertFalse(audience.current(initial,geometry,observer,eyes,OPEN,2));
        var injured=watch(audience,geometry,observer,eyes,wolf,size,2);
        assertTrue(audience.current(injured,geometry,observer,eyes,OPEN,2));
        wolf.struck(3);
        assertFalse(audience.current(injured,geometry,observer,eyes,OPEN,3));
        var hit=watch(audience,geometry,observer,eyes,wolf,size,3);
        assertTrue(audience.current(hit,geometry,observer,eyes,OPEN,4));
        assertFalse(audience.current(hit,geometry,observer,eyes,OPEN,3+AnimalAppearance.HIT_STEPS));
        wolf.getBook().adjust("Leben",-wolf.getBook().maximum("Leben"),0);
        wolf.defeated(12);
        var death=watch(audience,geometry,observer,eyes,wolf,size,12);
        var corpse=eyes.resident(geometry,observer,wolf,size,12,Set.of(),OPEN);
        assertEquals("death",corpse.action());
        assertEquals(0,corpse.reference());
        assertTrue(corpse.observation()>0);
        assertSame(AnimalAppearance.WOLF,corpse.animal());
        assertEquals(new Actor.Inspection(1,0,false),corpse.inspection());
        assertTrue(audience.current(death,geometry,observer,eyes,OPEN,13));
        assertFalse(audience.current(death,geometry,observer,eyes,OPEN,12+AnimalAppearance.DEATH_STEPS));
        assertEquals("dead",wolf.view(12+AnimalAppearance.DEATH_STEPS,Set.of()).action());
    }

    /** A protected return is personal identity data. A confirmed positional correction has its own display marker. */
    @Test @Tag("JADV-188") void personalRecovery() {
        var geometry=new Editions(map);
        var eyes=new Perception(100);
        var audience=new Audience();
        var observer=new Body(geometry,"Mira",start,.43);
        var guard=new Npc(geometry,Game.SMITH,new Point(24.5,15.5),.43);
        var size=new Sight.Target(1800,100);
        eyes.begin(geometry,start,false);
        eyes.begin(geometry,start,true);
        var original=eyes.actor(geometry,start,guard,size,1,Set.of());
        assertNull(original.inspection());
        assertNull(original.recovery());
        assertTrue(original.harmfulTarget());
        audience.watch(guard,observer,size,eyes,original,1);
        var before=audience.finish(geometry,observer,eyes);
        assertTrue(audience.current(before,geometry,observer,eyes,OPEN,1));
        assertTrue(guard.startReturn(2));
        assertFalse(audience.current(before,geometry,observer,eyes,OPEN,2));

        guard.getBook().adjust("Leben",-guard.getBook().maximum("Leben")/2,0);
        guard.correct(new Point(24.75,15.5));
        var returning=eyes.actor(geometry,start,guard,size,2,Set.of());
        assertEquals(original.key(),returning.key());
        assertEquals(original.reference(),returning.reference());
        assertEquals(1,returning.correctionEpoch());
        assertEquals(new Actor.Recovery(50),returning.recovery());
        assertFalse(returning.harmfulTarget());
        assertNull(returning.inspection());

        var shared=new HashSet<Npc>();
        eyes.share(shared);
        var borrowed=new Perception(500).combine(List.of(),shared,2).getFirst();
        assertEquals(0,borrowed.reference());
        assertEquals(1,borrowed.correctionEpoch());
        assertNull(borrowed.recovery());
        guard.setPosition(new Point(31.5,15.5));
        var appearance=eyes.actor(geometry,start,guard,size,4,Set.of());
        assertNotNull(appearance);
        assertNull(appearance.recovery());
        guard.setPosition(new Point(37.5,15.5));
        var outline=eyes.actor(geometry,start,guard,size,6,Set.of());
        assertNotNull(outline);
        assertNull(outline.recovery());
    }

    /** @param audience observer's cache @param map current terrain @param observer viewing actor
     * @param eyes observer sight @param wolf displayed subject @param size optical size @param tick current time
     * @return marker of the published pose dependencies
     */
    private static Updates.Mark watch(Audience audience,Editions map,Body observer,Perception eyes,ResidentNpc wolf,
                                       Sight.Target size,long tick) {
        audience.clear();
        eyes.begin(map,observer.getPosition(),false);
        eyes.begin(map,observer.getPosition(),true);
        var view=eyes.resident(map,observer,wolf,size,tick,Set.of(),OPEN);
        assertNotNull(view);
        audience.watch(wolf,observer,size,eyes,view,tick);
        return audience.finish(map,observer,eyes);
    }

    /** @param approved whether the effective model was approved @return a local authored animal */
    private ResidentNpc resident(boolean approved) {
        var kind=new Population.Kind(UUID.randomUUID(),"Wache · Prüfrolle","WOLF","wolf",false,.43,
                Population.Aggression.PASSIVE,0,0,0,1,approved);
        return new ResidentNpc(map,new Population.Slot("wolf",0,kind,new Point(24.5,15.5),0.0,0,
                List.of(new Population.LevelWeight(1,1)),0,0,false,null),1,0);
    }

    /** Colour and relief are based only on the confirmed grade that identity sight permits. */
    @Test @Tag("JADV-170") void equipmentGrades() {
        var eyes=new Perception(100);
        var blade="worn-dagger-main";
        var worn=java.util.Set.of(blade);
        var slots=Map.of("main",blade);
        var grades=Map.of(blade,ItemGrade.EPIC);
        var resource=new Sight.Target(1800,100);
        var body=new Body(map,"Mira",new Point(24.5,15.5),.43);
        var near=eyes.actor(map,start,body,resource,0,worn,slots,grades);
        assertEquals(grades,near.gearGrades());
        assertEquals(slots,near.slots());
        body.setPosition(new Point(31.5,15.5));
        var distant=eyes.actor(map,start,body,resource,2,worn,slots,grades);
        assertTrue(distant.gearGrades().isEmpty());
        assertTrue(distant.slots().isEmpty());
        assertTrue(distant.equipped().isEmpty());
    }

    /** At appearance distance a light can be distinguished from an outline. */
    @Test void beaconAppearance() {
        var observer=enter("Asta",100,110.5);
        assertTrue(party.view(observer.id()).types().containsValue("light"));
    }

    /** @throws IOException if the wire exchange fails */
    @Test void observers() throws IOException {
        var near=enter("Asta",100,start.x());
        var weak=enter("Bert",50,start.x());
        var a=new Stream();
        var b=new Stream();
        var clear=a.read(near,true);
        var shortRange=b.read(weak,true);
        assertFalse(clear.types().containsValue("light"));
        assertEquals(2,clear.ground().keySet().stream().filter(k->"outline".equals(clear.types().get(k))).count());
        assertTrue(clear.types().containsValue("outline"));
        assertFalse(clear.types().containsValue("sword"));
        assertTrue(clear.actors().stream().anyMatch(x->x.x()==85.5 && x.name().startsWith("Gestalt")));
        assertTrue(shortRange.ground().isEmpty());
        assertEquals(2,shortRange.actors().size());
        String key=stock.pieces().keySet().iterator().next();
        assertFalse(clear.types().containsKey(key));
        assertTrue(clear.ground().keySet().stream().anyMatch(k->"outline".equals(clear.types().get(k))));
        assertFalse(clear.ground().containsKey(key));
        for (String prefix:java.util.List.of("swap","cart","forge","job","death","skill","delivery","outfit","claim"))
            assertThrows(IllegalArgumentException.class,()->party.command(weak.id(),
                    new Command("take",prefix+"-"+weak.id(),key,0,0)));
        party.command(weak.id(),new Command("take","guess",key,0,0));
        var after=b.read(weak,false);
        assertTrue(after.actors().stream().allMatch(x->x.target()==null));
        assertTrue(after.inventory().isEmpty());
        wall=20;
        map.invalidate();
        assertTrue(a.read(near,false).ground().isEmpty());
        assertEquals(2,a.read(near,true).actors().size());
    }

    /** Each complete sprint step costs a quarter point. Stationary ticks are free. */
    @Test @Tag("JADV-89") void sprint() {
        var id=enter("Asta",100,start.x()).id();
        party.command(id,new Command("sprint","fast","",0,0));
        int before=party.stamina(id);
        party.tick();
        assertEquals(before,party.stamina(id));
        party.command(id,new Command("move","go","",24.5,15.5));
        for (int i=0;i<4;i++) party.tick();
        assertEquals(before-1000,party.stamina(id));
        assertEquals(17,party.point(id).x(),.00001);
    }

    /** The current body releases one server roll on the eighth step. */
    @Test @Tag("JADV-91") void liveStrike() {
        var eye=enter("Asta",100,84);
        party.setRolls(new java.util.Random(23));
        var target=party.view(eye.id()).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.command(eye.id(),new Command("once","live",Long.toString(target.reference()),0,0));
        for (int i=0;i<7;i++) party.tick();
        assertFalse(party.view(eye.id()).notice().startsWith("Trefferwert"));
        party.tick();
        assertTrue(party.view(eye.id()).notice().startsWith("Trefferwert"));
        var credit=party.credits().getFirst();
        assertEquals("damage",credit.kind());
        assertTrue(credit.amount()>0);
        assertEquals(150000-credit.amount()/10,credit.target().getBook().amount("Leben"));
    }

    /** Original target receives one confirmed spell after eight ticks. */
    @Test @Tag("JADV-93") void fireball() {
        var id=enter("Asta",100,80).id();
        var target=party.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        var command=new Command("fireball",UUID.randomUUID().toString(),Long.toString(target.reference()),0,0);
        assertThrows(IllegalArgumentException.class,()->party.command(id,command));
        party.abilities(id).learn(new Abilities.Grant("Erlernt","Feuerball",1,false,Map.of("Mana",10000),"fire",5000,false));
        party.command(id,command);
        for (int i=0;i<8;i++) party.tick();
        assertEquals(110000,party.abilities(id).amount("Mana"));
        assertEquals(1,party.credits().size());
        party.tick();
        assertTrue(party.credits().isEmpty());
    }

    /** A summoned creature is an ordinary temporary NPC removed with its owner. */
    @Test @Tag("JADV-93") void summon() {
        var id=enter("Asta",100,80).id();
        var witness=enter("Bert",100,80).id();
        party.abilities(id).learn(new Abilities.Grant("Erlernt","Geist",1,false,Map.of("Mana",10000),"arcane",5000,false));
        party.command(id,new Command("summon",UUID.randomUUID().toString(),"",0,0));
        party.tick();
        assertTrue(party.view(witness).actors().stream().anyMatch(a->a.name().startsWith("Geist · ")));
        party.leave(id);
        assertFalse(party.view(witness).actors().stream().anyMatch(a->a.name().startsWith("Geist · ")));
    }

    /** A second group can join an open fight outside the normal one-second window. */
    @Test @Tag("JADV-129") void openDragon() {
        party.participation(id->null,true);
        var first=enter("Asta",100,84).id();
        var late=enter("Mira",100,84).id();
        for (var id:java.util.List.of(first,late)) {
            var enemy=party.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
            var ref=Long.toString(enemy.reference());
            assertFalse(party.battle(id,ref).target().contains("gesperrt"));
            party.command(id,new Command("once","start",ref,0,0));
            for (int i=0;i<32;i++) party.tick();
        }
        assertFalse(party.sealed());
        for (int i=0;i<55;i++) {
            var id=enter("Gast"+i,100,84).id();
            var enemy=party.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
            party.command(id,new Command("once","hit",Long.toString(enemy.reference()),0,0));
        }
        for (int i=0;i<9;i++) party.tick();
        assertTrue(party.victory().records().get(first).eligible());
        assertTrue(party.victory().records().get(late).eligible());
    }

    /** Effective hits survive the lethal step. The observer never inherits an attacker's right. */
    @Test @Tag("JADV-99") void entitlement() {
        var witness=enter("Mira",100,80);
        var a=enter("Asta",100,84);
        var dragon=party.view(a.id()).actors().stream().filter(x->x.attitude()<0).findFirst().orElseThrow();
        String key=Long.toString(dragon.reference());
        var other=party.view(witness.id()).actors().stream().filter(x->x.attitude()<0).findFirst().orElseThrow();
        String watcher=Long.toString(other.reference());
        party.command(a.id(),new Command("once","start",key,0,0));
        for (int i=0;i<27;i++) party.tick();
        assertFalse(party.battle(witness.id(),watcher).target().contains("gesperrt"));
        party.tick();
        assertTrue(party.battle(witness.id(),watcher).target().contains("Beute gesperrt"));
        assertFalse(party.battle(a.id(),key).target().contains("gesperrt"));
        var prior=party.attempt();
        party.abortEncounter();
        for (int i=0;i<55;i++) {
            var hitter=enter("Test"+i,100,84);
            var view=party.view(hitter.id()).actors().stream().filter(x->x.attitude()<0).findFirst().orElseThrow();
            party.command(hitter.id(),new Command("once","hit",Long.toString(view.reference()),0,0));
        }
        for (int i=0;i<9;i++) party.tick();
        var result=party.victory();
        assertNotNull(result);
        assertNotEquals(prior,result.attempt());
        assertFalse(result.records().get(witness.id()).eligible());
        assertFalse(result.records().get(a.id()).eligible());
        assertTrue(result.records().values().stream().anyMatch(Participation.Record::eligible));
        party.delivered(prior);
        assertSame(result,party.victory());
        party.delivered(result.attempt());
        assertNull(party.victory());
    }

    /** A released strike causes a visible opponent to answer through its own timeline. */
    @Test @Tag("JADV-95") void answerAttack() {
        var eye=enter("Asta",100,84);
        var target=party.view(eye.id()).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.command(eye.id(),new Command("once","live",Long.toString(target.reference()),0,0));
        for (int i=0;i<16;i++) party.tick();
        assertEquals(150000,party.abilities(eye.id()).amount("Leben"));
        party.tick();
        assertTrue(party.abilities(eye.id()).amount("Leben")<150000);
        assertEquals(eye.id(),party.credits().getFirst().target().getHero());
    }

    /** Only the personally identified boss has a phase. Never expose the attempt or a member key. */
    @Test @Tag("JADV-96") @Tag("JADV-97") void battlePhase() {
        party.boss(true);
        party.setRolls(new java.util.Random(23));
        var id=enter("Asta",100,84).id();
        var dragon=party.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        String key=Long.toString(dragon.reference());
        party.command(id,new Command("once","start",key,0,0));
        var before=party.battle(id,key);
        assertTrue(before.status().contains("Ausholen"));
        assertFalse(before.target().contains("Versuch"));
        for (int i=0;i<8;i++) party.tick();
        var active=party.battle(id,key);
        assertTrue(active.status().contains("Erholung"));
        assertTrue(active.target().contains("Versuch aktiv · Phase 1"));
        assertFalse(active.target().contains(party.attempt().toString()));
        assertFalse(active.target().contains(id.toString()));
        var health=party.credits().getFirst().target().getBook();
        health.adjust("Leben",100000-health.amount("Leben"),0);
        party.tick();
        assertTrue(party.battle(id,key).target().contains("Phase 2"));
        health.adjust("Leben",50000,0);
        party.tick();
        assertTrue(party.battle(id,key).target().contains("Phase 2"));
        wall=85;
        map.invalidate();
        var hidden=party.battle(id,key);
        assertEquals("",hidden.reference());
        assertEquals("",hidden.target());
        wall=-1;
        map.invalidate();
        assertEquals("",party.battle(id,key).target());
        var next=party.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        var fresh=Long.toString(next.reference());
        assertTrue(party.battle(id,fresh).target().contains("Phase 2"));
        party.abortEncounter();
        assertFalse(party.battle(id,fresh).target().contains("Versuch"));
    }

    /** Dropping the observation revokes even a previously accepted key.
     * @throws IOException on protocol failure */
    @Test @Tag("JADV-97") @Tag("JADV-88") void staleAttack() throws IOException {
        var eye=enter("Asta",100,84);
        var stream=new Stream();
        var dragon=stream.read(eye,true).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        String key=Long.toString(dragon.reference());
        assertTrue(party.battle(eye.id(),key).target().contains("Bedrohung"));
        assertEquals(key,party.battle(eye.id(),key).reference());
        party.command(eye.id(),new Command("attack","visible",key,0,0));
        assertTrue(party.view(eye.id()).actors().stream().anyMatch(a->a.action().equals("attack")));
        wall=85;
        map.invalidate();
        assertEquals(1,stream.read(eye,false).actors().size());
        wall=-1;
        map.invalidate();
        var again=stream.read(eye,false).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        assertNotEquals(dragon.reference(),again.reference());
        var stale=party.battle(eye.id(),key);
        assertEquals("",stale.reference());
        assertEquals("",stale.target());
        for (int i=0;i<100;i++) assertEquals(stale,party.battle(eye.id(),key));
        party.command(eye.id(),new Command("attack","stale",key,0,0));
        assertEquals("Ziel nicht freigegeben",party.view(eye.id()).notice());
    }

    /** The receiver must forget the name immediately and never learn the route.
     * @throws IOException if the test world cannot be loaded */
    @Test void downgrade() throws IOException {
        var near=enter("Asta",100,start.x());
        var other=enter("Secret",100,25.5);
        var a=new Stream();
        var b=new Stream();
        party.command(other.id(),new Command("move","trip","",45.5,15.5));
        assertTrue(b.read(other,true).actors().stream().anyMatch(x->x.target()!=null));
        var first=a.read(near,true);
        assertTrue(first.actors().stream().anyMatch(x->x.name().equals("Secret")));
        assertTrue(first.actors().stream().allMatch(x->x.target()==null));
        for (int step=1;step<=129;step++) {
            party.tick();
            var state=a.read(near,step==80);
            assertFalse(state.actors().stream().anyMatch(x->x.name().equals("Secret") || x.target()!=null));
            var actor=state.actors().stream().filter(x->x.x()>16 && x.x()<60).findFirst();
            if (step<=128) {
                assertTrue(actor.orElseThrow().name().startsWith(step<=70?"Mensch":"Gestalt"));
            } else assertTrue(actor.isEmpty());
        }
    }

    /** New dimensions in the same step must bypass a cached observation. */
    @Test
    void dimensions() {
        var eyes=new Perception(100);
        var actor=new Body(map,"Probe",new Point(22,15.5),.3);
        assertNotNull(eyes.actor(map,start,actor,new Sight.Target(1800,100),0,java.util.Set.of()));
        assertNull(eyes.actor(map,start,actor,new Sight.Target(100,1),0,java.util.Set.of()));
    }

    /** The home step settles a pending lethal hit before healing, then publishes one victory. */
    @Test @Tag("JADV-91") void lastHitAtHome() {
        liveStrike();
        var credit=party.credits().getFirst();
        var dragon=(Npc)credit.target();
        dragon.getBook().adjust("Leben",1000-dragon.getBook().amount("Leben"),0);
        dragon.getThreat().anchor(dragon.getPosition());
        dragon.getThreat().setReturning(true);
        long value=2*Damage.ONE;
        var hit=new Damage.Hit(Damage.Reaction.HIT,false,
                java.util.List.of(new Damage.Portion("slash",value,0,value)),value);
        party.getHealth().hit(credit.source(),dragon,hit,0);
        party.tick();
        assertFalse(dragon.alive());
        assertEquals(party.attempt(),party.victory().attempt());
        party.delivered(party.attempt());
        party.tick();
        assertNull(party.victory());
    }

    /** A newly discovered barrier must not clear the follow gap on the replacement route. */
    @Test @Tag("JADV-85") void followAroundBarrier() {
        var id=enter("Asta",100,start.x()).id();
        var target=new Point(24.75,15.5);
        party.follow(id,target,2);
        party.edit(GroundDraft.Target.INSTANCE,0,java.util.List.of(new GroundDraft.Cell(19,15,'~')),
                0,UUID.randomUUID(),"Fels",change->{});
        boolean detour=false;
        for (int i=0;i<180;i++) {
            party.tick();
            var point=party.locations().get(id).point();
            if (point.x()>=19 && point.x()<20) {
                assertTrue(point.y()<15 || point.y()>=16);
                detour=true;
            }
            assertTrue(Navigation.distance(point,target)>=2-1e-8);
        }
        assertTrue(detour);
        assertEquals(2,Navigation.distance(party.locations().get(id).point(),target),.05);
        party.command(id,new Command("move","free","",target.x(),target.y()));
        for (int i=0;i<40;i++) party.tick();
        assertEquals(target,party.locations().get(id).point());
    }

    /** The original circle still heals a member after a wall isolates the caster. */
    @Test @Tag("JADV-106") void fixedCircle() {
        var priest=UUID.randomUUID();
        party.enter(new Hero(priest,"Ari","human","priest"),
                new Race("human","Mensch","",180,43,100,100,"human",true),
                new Party.Location("grenzland",new Point(14.5,15.5)));
        var ally=enter("Cara",100,19.5).id();
        party.rules(p->false,(a,b)->true,false,(a,b)->{});
        party.train(priest,"PRIEST",50,"Heiler",java.util.List.of(7,8,11,11,15,8));
        party.abilities(priest,new Abilities(11,11,15,7));
        party.abilities(ally).adjust("Leben",-140000,0);
        party.technique(priest,UUID.randomUUID(),"Heilkreis","","",false,new Point(19.5,15.5));
        party.tick();
        int before=party.abilities(ally).amount("Leben");
        wall=16;
        map.invalidate();
        for (int i=0;i<20;i++) party.tick();
        int after=party.abilities(ally).amount("Leben");
        assertTrue(after>before);
        party.rules(p->false,(a,b)->false,false,(a,b)->{});
        for (int i=0;i<20;i++) party.tick();
        assertEquals(after,party.abilities(ally).amount("Leben"));
    }

    /** Capacity may change on successive steps with exactly the same inventory revision. */
    @Test @Tag("JADV-89") void strengthChange() {
        var id=UUID.randomUUID();
        var ore=new ItemInstance(UUID.randomUUID().toString(),"ore",null,null,id.toString(),false,
                new Packing.Lot(1,40,"standard"),null);
        var pieces=new ItemStock(Map.of(),Map.of(ore.id(),ore),Map.of());
        var strength=new java.util.concurrent.atomic.AtomicInteger(10);
        var world=new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return pieces; }
            @Override public Integer stableStrength(ItemStock current,UUID owner) { return strength.get(); }
            @Override public Packing.Limits limits(ItemStock current,String owner) { return new Packing.Limits(40,strength.get()); }
            @Override public boolean commit(ItemStock value,UUID actor,String request) { fail(); return false; }
            @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
        },"grenzland",map,start,new Point(85.5,15.5));
        world.enter(new Hero(id,"Alva","human"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        world.command(id,new Command("move","go","",24.5,15.5));
        world.tick();
        var before=world.point(id);
        assertTrue(before.x()>start.x());
        strength.set(0);
        world.tick();
        assertEquals(before,world.point(id));
        assertEquals("Zu schwer",world.view(id).notice());
    }

    /** Current test stock with explicit transaction control. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static class StockStore implements Party.Store {
        /** Most recent committed inventory. */
        ItemStock items;
        @Override public ItemStock load() { return items; }
        @Override public ItemStock reconcile(ItemStock stock) { return items; }
        @Override public boolean commit(ItemStock value,UUID actor,String request) { return fail(); }
        @Override public void delete(UUID actor,UUID key,ItemStock value) { fail(); }
    }

    /** Observe one shared world from two independent characters.
     * @param store authoritative test inventory
     * @param owner controlling character
     * @param witness second observer
     * @return the active world */
    private Party pair(Party.Store store,UUID owner,UUID witness) {
        var world=new Party(Clock.systemUTC(),store,"grenzland",map,start,new Point(85.5,15.5));
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        world.enter(new Hero(owner,"Asta","human"),race,null);
        world.enter(new Hero(witness,"Bert","human"),race,null);
        return world;
    }

    /** Use two simultaneous observers and two pieces that merge into a single stack.
     * Discard the owner's reply before a split and retry the original intent.
     * @throws IOException on invalid wire data */
    @Test @Tag("JADV-149") void pickupAndSplit() throws IOException {
        var owner=UUID.randomUUID();
        var witness=UUID.randomUUID();
        String id=UUID.randomUUID().toString(),offer=UUID.randomUUID().toString();
        var kept=new ItemInstance(id,"potion",null,null,owner.toString(),false,new Packing.Lot(1,17,""));
        var loose=new ItemInstance(offer,"potion",start,null,null,false,new Packing.Lot(1,3,""));
        var store=new StockStore() {
            /** Immutable result of the winning command. */
            InventoryReceipt receipt;
            @Override public InventoryReceipt prior(InventoryOrder order) {
                return owner.equals(order.hero())?receipt:null;
            }
            @Override public boolean transfer(ItemStock value,InventoryOrder order,long now,String message) {
                assertNull(receipt);
                assertEquals(owner,order.hero());
                items=value;
                receipt=new InventoryReceipt(order,1,now,message,Map.of(id,false),Map.of(id,value.pieces().get(id).units()));
                return true;
            }
        };
        store.items=new ItemStock(Map.of(),Map.of(id,kept,offer,loose),Map.of());
        var world=pair(store,owner,witness);
        var a=new Stream();
        var b=new Stream();
        var first=a.exchange(world,owner);
        assertEquals(Map.of(id,17),first.amounts());
        assertTrue(first.ground().containsKey(offer));
        assertTrue(b.exchange(world,witness).ground().containsKey(offer));
        var take=new Command("take","contest",offer,0,0);
        world.command(owner,take);
        world.command(witness,take);
        var lost=a.tx.send(world.view(owner),world.step(),a.rx.sequence());
        assertEquals(java.util.List.of(offer),lost.retired());
        assertEquals(Map.of(id,20),lost.frame().amounts());
        var other=b.tx.send(world.view(witness),world.step(),b.rx.sequence());
        assertEquals(java.util.List.of(offer),other.retired());
        assertFalse(other.bag());
        assertTrue(other.frame().types().isEmpty());
        assertTrue(other.frame().amounts().isEmpty());
        assertFalse(b.apply(other).types().containsKey(offer));
        store.items=Packing.transfer(store.items,id,owner.toString(),owner.toString(),7,Packing.DEFAULT);
        world.reconcile();
        world.command(owner,take);
        var repaired=a.tx.send(world.view(owner),world.step(),a.rx.sequence());
        assertEquals(0,repaired.base());
        assertEquals(Map.of(id,20),store.receipt.amounts());
        var current=a.apply(repaired);
        assertEquals(13,current.amounts().get(id));
        assertTrue(current.amounts().containsValue(7));
        assertFalse(current.types().containsKey(offer));
        assertNull(a.apply(lost));
        assertTrue(b.exchange(world,witness).amounts().isEmpty());
    }

    /** Grant namesakes at the same point independently. Losing the donor or the body
     * invalidates the borrowed alias even if the spelling and coordinates survive. */
    @Test @Tag("JADV-149") void twins() {
        var personal=new Perception(100);
        var donor=new Perception(100);
        var first=new Npc(map,Game.FARMER,start,.3);
        var second=new Npc(map,Game.FARMER,start,.3);
        var size=new Sight.Target(1800,100);
        var empty=java.util.Set.<String>of();
        var one=personal.actor(map,start,first,size,0,empty);
        var two=personal.actor(map,start,second,size,0,empty);
        assertEquals(one.name(),two.name());
        assertNotEquals(one.key(),two.key());
        personal.forget(first);
        var shared=new java.util.LinkedHashSet<Npc>();
        donor.actor(map,start,first,size,0,empty);
        donor.actor(map,start,second,size,0,empty);
        donor.share(shared);
        var combined=personal.combine(java.util.List.of(two),shared,0);
        assertEquals(2,combined.size());
        var remote=combined.getLast();
        assertNotEquals(one.key(),remote.key());
        assertEquals(0,remote.reference());
        assertNull(remote.target());
        assertTrue(personal.combine(java.util.List.of(),java.util.Set.of(),1).isEmpty());
        var again=personal.combine(java.util.List.of(two),shared,2);
        assertNotEquals(remote.key(),again.getLast().key());
    }

    /** Activating ammunition, spending one arrow and returning the stack change only its owner.
     * @throws IOException on invalid account data */
    @Test @Tag("JADV-149") void ammunition() throws IOException {
        var archer=UUID.randomUUID();
        var witness=UUID.randomUUID();
        var id=UUID.randomUUID().toString();
        var store=new StockStore() {

            /** Install an authoritative change before refreshing the simulation.
             * @param worn active ammunition slot
             * @param count remaining units */
            void arrows(boolean worn,int count) {
                var item=new ItemInstance(id,"arrow",null,null,archer.toString(),worn,new Packing.Lot(1,count,""));
                items=new ItemStock(Map.of(),Map.of(id,item),Map.of());
            }
        };
        store.arrows(false,40);
        var world=pair(store,archer,witness);
        var a=new Stream();
        var b=new Stream();
        for (int step=0;step<4;step++) {
            boolean worn=step==1 || step==2;
            int units=step<2?40:39;
            store.arrows(worn,units);
            world.reconcile();
            var own=a.exchange(world,archer);
            assertEquals(Map.of(id,units),own.amounts());
            assertEquals(!worn,own.inventory().contains(id));
            assertEquals(worn,own.actors().stream().anyMatch(actor->actor.equipped().contains(id)));
            var other=b.exchange(world,witness);
            assertFalse(other.types().containsKey(id));
            assertTrue(other.amounts().isEmpty());
        }
    }
}
