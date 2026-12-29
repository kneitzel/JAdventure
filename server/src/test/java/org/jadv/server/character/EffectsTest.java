package org.jadv.server.character;

import de.jadventure.world.simulation.facade.Party;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.Possessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.server.character.Effects.*;
import static org.junit.jupiter.api.Assertions.*;

/** Simulated time only. Tests have no dependency on machine timing. */
@Tag("JADV-80")
public final class EffectsTest {
    /** First source. */
    private final UUID a=UUID.randomUUID();
    /** Second source. */
    private final UUID b=UUID.randomUUID();
    /** Isolated target. */
    private final Effects effects=new Effects(UUID.randomUUID(),0);

    /** Pulses due before a stack change retain the former strength even across a checkpoint.
     * @throws java.sql.SQLException on snapshot failure */
    @Test void stackedDebt() throws java.sql.SQLException {
        var rule=new Rule("stack",1,"stack","heal",Basis.PLAY,2000,1,1,Repeat.STACK,Scope.GLOBAL,3,false,true,false);
        effects.apply(rule,a,a);
        assertEquals(256,effects.advance(300,300,true,true).size());
        effects.apply(rule,a,a);
        var batch=effects.advance(600,300,true,true);
        assertEquals(44+212*2,batch.stream().map(Pulse.class::cast).mapToInt(Pulse::amount).sum());
        effects.apply(rule,a,a);
        var resumed=restore(CatalogStore.decode(CatalogStore.encode(effects.snapshot()),Snapshot.class),600);
        var rest=resumed.advance(601,1,true,true);
        assertEquals(88*2+3,rest.stream().map(Pulse.class::cast).mapToInt(Pulse::amount).sum());
    }

    /** Created by JUnit. */
    EffectsTest() {}

    /** @param basis time source
     * @return ordinary healing definition */
    private static Rule heal(Basis basis) {
        return new Rule("renew",1,"renew","heal",basis,3000,1000,7,Repeat.REFRESH,
                Scope.PER_CASTER,1,false,true,false);
    }

    /** @param value bonus
     * @return continuous local aura */
    private static Rule aura(int value) {
        return new Rule("light"+value,1,"light","vision",Basis.INSTANCE,100,0,value,Repeat.STRONGEST,
                Scope.GLOBAL,1,true,false,true);
    }

    /** @param events individual pulse stream
     * @return total healing */
    private static int points(List<de.jadventure.world.simulation.Events.Signal> events) {
        return events.stream().filter(Pulse.class::isInstance).map(Pulse.class::cast).mapToInt(Pulse::amount).sum();
    }

    /** The last pulse is delivered at the exact end, independent of behavior timers. */
    @Test @Tag("JADV-144") void fivePulses() {
        effects.apply(new Rule("renew",1,"renew","heal",Basis.PLAY,5000,1000,7,Repeat.REFRESH,
                Scope.PER_CASTER,1,false,true,false),a,a);
        for (int i=1;i<=5;i++) {
            var batch=effects.advance(1000L*i,1000,true,true);
            assertEquals(7,points(batch));
            assertEquals(1000L*i,batch.stream().filter(Pulse.class::isInstance)
                    .map(Pulse.class::cast).findFirst().orElseThrow().due());
        }
        assertEquals(0,points(effects.advance(6000,1000,true,true)));
    }

    /** Inspecting a removable category cannot consume it or remove a beneficial effect. */
    @Test @Tag("JADV-106") void cleanse() {
        effects.apply(heal(Basis.PLAY),a,a);
        effects.apply(new Rule("toxin",1,"toxin","poison",Basis.PLAY,3000,1000,-4,Repeat.REFRESH,
                Scope.PER_CASTER,1,false,true,false),b,b);
        assertFalse(effects.dispel(true,true));
        assertTrue(effects.dispel(false,false));
        assertTrue(effects.dispel(false,true));
        assertFalse(effects.dispel(false,true));
        assertEquals(7,points(effects.advance(1000,1000,true,true)));
    }

    /** Preserve each healer's schedule and expire only after the last tick. */
    @Test void refresh() {
        var rule=heal(Basis.PLAY);
        var first=effects.apply(rule,a,a);
        var second=effects.apply(rule,b,b);
        assertNotEquals(first,second);
        assertEquals(0,points(effects.advance(999,999,true,true)));
        assertEquals(first,effects.apply(rule,a,a));
        assertEquals(14,points(effects.advance(1000,1,true,true)));
        assertEquals(first,effects.apply(rule,a,a));
        assertEquals(second,effects.apply(rule,b,b));
        var last=effects.advance(4000,3000,true,true);
        assertEquals(42,points(last));
        assertEquals(List.of(2000L,2000L,3000L,3000L,4000L,4000L),last.stream()
                .filter(Pulse.class::isInstance).map(Pulse.class::cast).map(Pulse::due).toList());
        assertInstanceOf(Ended.class,last.getLast());
        assertTrue(effects.empty());
    }

    /** Distinguish real-time pause, active participation and missed deadlines on restore.
     * @throws Exception on snapshot round trip failure */
    @Test void clocks() throws Exception {
        effects.apply(heal(Basis.REAL),a,a);
        effects.apply(heal(Basis.PLAY),b,b);
        effects.advance(900,900,true,true);
        var json=CatalogStore.encode(effects.snapshot());
        var restored=Effects.restore(CatalogStore.decode(json,Snapshot.class),2600);
        assertEquals(7,points(restored.advance(2700,100,true,true)));
        assertEquals(0,points(restored.advance(6000,3300,false,false)));
        assertEquals(7,points(restored.advance(7000,1000,true,true)));
        restored.death();
        assertEquals(0,points(restored.advance(9000,2000,true,true)));
        assertTrue(restored.empty());
    }

    /** Strongest remains exclusive. Source loss reactivates the weaker cause. */
    @Test void protection() {
        var low=effects.apply(aura(10),a,a);
        var high=effects.apply(aura(70),b,b);
        assertEquals(State.SUPPRESSED,effects.state(low));
        effects.suspend(high,true);
        assertEquals(10,effects.bonus("vision"));
        effects.suspend(high,false);
        assertEquals(70,effects.bonus("vision"));
        effects.lost(b);
        assertEquals(10,effects.bonus("vision"));
        effects.protect("vision",Immunity.PREVENT_NEW);
        assertNull(effects.apply(aura(70),b,b));
        assertEquals(10,effects.bonus("vision"));
        effects.protect("vision",Immunity.SUPPRESS_EXISTING);
        assertEquals(0,effects.bonus("vision"));
        effects.protect("vision",null);
        assertEquals(10,effects.bonus("vision"));
        effects.leave();
        assertEquals(0,effects.bonus("vision"));
        effects.apply(heal(Basis.PLAY),a,a);
        effects.protect("heal",Immunity.REMOVE_EXISTING);
        assertEquals(0,points(effects.advance(3000,3000,true,true)));
    }

    /** Keep persistent category rules independently of their past pulse gaps.
     * @throws java.sql.SQLException on snapshot failure */
    @Test void persistentProtection() throws java.sql.SQLException {
        var rule=heal(Basis.PLAY);
        var id=effects.apply(rule,a,a);
        effects.protect("heal",Immunity.PREVENT_NEW);
        var restored=restore(CatalogStore.decode(CatalogStore.encode(effects.snapshot()),Snapshot.class),0);
        assertNull(restored.apply(rule,b,b));
        assertEquals(State.ACTIVE,restored.state(id));
        restored.protect("heal",Immunity.SUPPRESS_EXISTING);
        var hidden=restore(CatalogStore.decode(CatalogStore.encode(restored.snapshot()),Snapshot.class),0);
        assertEquals(State.SUPPRESSED,hidden.state(id));
        assertEquals(0,points(hidden.advance(1000,1000,true,true)));
        hidden.protect("heal",null);
        assertEquals(State.ACTIVE,hidden.state(id));
    }

    /** Explicit extinction and suspension never accumulate missed pulses. */
    @Test void noBacklog() {
        var id=effects.apply(heal(Basis.PLAY),a,a);
        effects.suspend(id,true);
        assertEquals(0,points(effects.advance(2000,2000,true,true)));
        effects.suspend(id,false);
        assertEquals(7,points(effects.advance(3000,1000,true,true)));
        effects.apply(new Rule("channel",1,"channel","heal",Basis.PLAY,3000,1000,7,Repeat.REFRESH,
                Scope.PER_SOURCE,1,true,true,true),a,b);
        effects.lost(b);
        assertEquals(0,points(effects.advance(7000,4000,true,true)));
        effects.apply(heal(Basis.REAL),a,a);
        assertEquals(0,points(effects.advance(9500,0,false,false)));
        assertEquals(7,points(effects.advance(10000,500,true,true)));
    }

    /** Real pulses earned before logout survive offline expiry and restore. */
    @Test void earnedBeforeLogout() {
        var active=new Effects(a,0);
        active.apply(new Rule("real",1,"real","heal",Basis.REAL,400,1,1,Repeat.IGNORE,
                Scope.GLOBAL,1,false,true,false),a,a);
        assertEquals(256,points(active.advance(300,300,true,true)));
        var restored=Effects.restore(active.snapshot(),400);
        assertEquals(44,points(restored.advance(400,0,true,true)));
        assertTrue(restored.empty());
    }

    /** Cap work and keep pending active-time pulses for the next turn. */
    @Test void bounded() {
        effects.apply(new Rule("rapid",1,"rapid","heal",Basis.PLAY,300,1,1,Repeat.IGNORE,
                Scope.GLOBAL,1,true,true,true),a,a);
        assertEquals(256,points(effects.advance(300,300,true,true)));
        assertTrue(effects.visible().isEmpty());
        assertEquals(44,points(effects.advance(300,0,true,true)));
        assertTrue(effects.empty());
    }

    /** @param db disposable account store used by the real simulation adapter */
    public static void visibility(Database db) {
        var store=new Possessions(db);
        long[] now={0};
        var clock=new Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return Clock.fixed(instant(),zone); }
            @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now[0]); }
        };
        var party=new Party(clock,store);
        var id=UUID.randomUUID();
        var other=UUID.randomUUID();
        var race=new Race("human","Mensch","",180,43,1,100,"human",true);
        party.enter(new Hero(id,"Anna","human"),race,null);
        party.enter(new Hero(other,"Ben","human"),race,
                new Party.Location("drachenwiese",new Point(21,15)));
        assertFalse(party.knowledge(id).current(20,15));
        var location=party.locations().get(id);
        var source=UUID.randomUUID();
        store.aura(party,location.point(),1,source,aura(99),target->true,clock.millis());
        now[0]+=50;
        party.tick();
        assertTrue(party.knowledge(id).current(20,15));
        assertTrue(party.view(id).actors().stream().anyMatch(actor->actor.name().equals("Ben")));
        assertFalse(party.knowledge(other).current(17,15));
        now[0]+=50;
        party.tick();
        assertEquals(location,party.locations().get(id));
        assertFalse(party.knowledge(id).current(20,15));
        assertNotEquals('?',party.knowledge(id).known(20,15));
        assertFalse(party.view(id).actors().stream().anyMatch(actor->actor.name().equals("Ben")));
        var blind=new Rule("dark",1,"dark","blind",Basis.PLAY,100,0,1,Repeat.IGNORE,Scope.GLOBAL,1,true,true,true);
        store.effects(id,clock.millis()).apply(blind,id,source);
        now[0]+=50;
        party.tick();
        assertEquals(1,party.view(id).actors().size());
        assertFalse(party.canSpeak(id));
    }

    /** The inclusive last strong pulse suppresses only the first weaker pulse.
     * @throws java.sql.SQLException on snapshot failure */
    @Test void overlap() throws java.sql.SQLException {
        for (int n:new int[]{1,3}) effects.apply(new Rule("renew"+n,1,"renew","heal",Basis.PLAY,
                n*1000,1000,10-n,Repeat.STRONGEST,Scope.GLOBAL,1,false,true,false),a,n==1?a:b);
        assertEquals(9+7+7,points(effects.advance(3000,3000,true,true)));
        effects.apply(heal(Basis.REAL),a,a);
        var restored=Effects.restore(effects.snapshot(),7000);
        restored=restore(CatalogStore.decode(CatalogStore.encode(restored.snapshot()),Snapshot.class),7000);
        assertEquals(1,restored.advance(7000,0,false,false).stream().filter(Ended.class::isInstance).count());
        assertTrue(restored.empty());
    }

    /** No new deadline is required when the earlier effect is kept. */
    @Test void nearLimit() {
        for (var repeat:java.util.List.of(Repeat.IGNORE,Repeat.EXTEND)) {
            var clock=new Effects(a,0);
            var rule=new Rule("hold",1,"hold","heal",Basis.REAL,Long.MAX_VALUE,0,1,repeat,
                    Scope.GLOBAL,1,true,true,false);
            var id=clock.apply(rule,a,a);
            clock.advance(1,1,true,true);
            assertEquals(id,clock.apply(rule,a,a));
        }
    }

    /** In-place extensions retain their source and may already be at the representable cap. */
    @Test void origin() {
        var rule=new Rule("hold",1,"hold","heal",Basis.REAL,Long.MAX_VALUE,0,1,Repeat.EXTEND,
                Scope.GLOBAL,1,true,true,false);
        var original=effects.apply(rule,a,a);
        assertEquals(original,effects.apply(rule,b,b));
        effects.lost(b);
        assertTrue(effects.advance(0,0,false,false).isEmpty());
        assertFalse(effects.empty());
        effects.lost(a);
        assertEquals(1,effects.advance(0,0,false,false).size());
        assertTrue(effects.empty());
    }

    /** The last due or skipped pulse needs no representable successor. */
    @Test void finalInstant() {
        for (boolean present:new boolean[]{false,true}) {
            var timers=new Effects(a,0);
            timers.apply(new Rule("last",1,"last","heal",Basis.INSTANCE,Long.MAX_VALUE,Long.MAX_VALUE,1,
                    Repeat.IGNORE,Scope.GLOBAL,1,true,true,true),a,b);
            assertEquals(present?1:0,points(timers.advance(0,Long.MAX_VALUE,present,true)));
            assertTrue(timers.empty());
        }
    }

    /** Already earned pulses cannot be erased by cleansing a finished disease. */
    @Test void overdueDisease() {
        effects.apply(new Rule("rapid",1,"rapid","disease",Basis.PLAY,300,1,-1,Repeat.IGNORE,
                Scope.GLOBAL,1,true,true,true),a,b);
        assertEquals(-256,points(effects.advance(300,300,true,true)));
        assertFalse(effects.dispel(false,true));
        assertEquals(-44,points(effects.advance(300,0,true,true)));
        assertTrue(effects.empty());
    }

    /** Reject an overflowing step before any of the three clocks advances. */
    @Test void clockOverflow() {
        for (boolean play:List.of(false,true)) {
            var state=restore(new Snapshot(a,0,play?Long.MAX_VALUE:0,play?0:Long.MAX_VALUE,
                    List.of(),List.of(),List.of(),null,null),1);
            var prior=state.snapshot();
            assertThrows(ArithmeticException.class,()->state.advance(2,1,true,true));
            assertEquals(prior,state.snapshot());
        }
    }

    /** Negative clocks are rejected before updating timers. */
    @Test void negativeClocks() {
        assertThrows(IllegalArgumentException.class,()->new Effects(a,-1));
        assertThrows(IllegalArgumentException.class,()->effects.advance(-1,1,true,true));
        assertThrows(IllegalArgumentException.class,()->restore(new Snapshot(a,0,-1,0,List.of(),List.of(),List.of(),null,null),1));
    }

    /** One full cohort awaiting pulses leaves all live slots available. */
    @Test void backlog() {
        var rapid=new Rule("rapid",1,"rapid","heal",Basis.PLAY,300,1,1,Repeat.INDEPENDENT,
                Scope.INDEPENDENT,1,true,true,true);
        for (int i=0;i<256;i++) effects.apply(rapid,a,a);
        assertEquals(256,points(effects.advance(300,300,true,true)));
        assertTrue(effects.visible().isEmpty());
        for (int i=0;i<256;i++) effects.apply(rapid,a,a);
        assertThrows(IllegalArgumentException.class,()->effects.apply(rapid,a,a));
        assertEquals(256,points(effects.advance(600,300,true,true)));
        assertTrue(effects.visible().isEmpty());
        assertThrows(IllegalArgumentException.class,()->effects.apply(rapid,a,a));
        var bonus=effects.apply(new Rule("steady",1,"mode","vision",Basis.PLAY,100,0,9,Repeat.REPLACE,
                Scope.GLOBAL,1,true,true,true),a,a);
        var periodic=new Rule("blink",1,"mode","vision",Basis.PLAY,100,1,1,Repeat.REPLACE,
                Scope.GLOBAL,1,true,true,true);
        assertThrows(IllegalArgumentException.class,()->effects.apply(periodic,a,a));
        assertEquals(9,effects.bonus("vision"));
        assertTrue(effects.advance(600,0,true,true).stream().noneMatch(Ended.class::isInstance));
        effects.remove(bonus,End.CANCELLED);
        var light=new Rule("shine",1,"shine","vision",Basis.PLAY,100,0,1,Repeat.INDEPENDENT,
                Scope.INDEPENDENT,1,true,true,true);
        for (int i=0;i<256;i++) effects.apply(light,a,a);
        assertEquals(256,effects.bonus("vision"));
        assertThrows(IllegalArgumentException.class,()->effects.apply(light,a,a));
        assertEquals(256,points(effects.advance(600,0,true,true)));
    }

    /** Continuous arbitration ends before the pending final pulse is delivered. */
    @Test void deadline() {
        effects.apply(new Rule("weak",1,"light","vision",Basis.PLAY,500,0,2,Repeat.STRONGEST,
                Scope.GLOBAL,1,false,true,false),a,a);
        effects.apply(new Rule("strong",1,"light","vision",Basis.PLAY,300,1,7,Repeat.STRONGEST,
                Scope.GLOBAL,1,false,true,false),a,b);
        effects.advance(300,300,true,true);
        assertEquals(2,effects.bonus("vision"));
        assertEquals(44*7,points(effects.advance(300,0,true,true)));
    }

    /** Later winners cannot cancel debt already due at their start. */
    @Test void delayedWinner() {
        effects.apply(new Rule("weak",1,"mode","heal",Basis.PLAY,305,1,1,Repeat.STRONGEST,
                Scope.GLOBAL,1,false,true,false),a,a);
        assertEquals(256,points(effects.advance(300,300,true,true)));
        effects.apply(new Rule("strong",1,"mode","heal",Basis.PLAY,3,1,7,Repeat.STRONGEST,
                Scope.GLOBAL,1,false,true,false),b,b);
        assertEquals(44,points(effects.advance(300,0,true,true)));
        assertEquals(3*7+2,points(effects.advance(305,5,true,true)));
    }

    /** A continuous winner may expire before the next batch reaches its start. */
    @Test void delayedOverlap() {
        effects.apply(new Rule("weak",1,"mode","heal",Basis.PLAY,605,1,1,Repeat.STRONGEST,
                Scope.GLOBAL,1,false,true,false),a,a);
        assertEquals(256,points(effects.advance(600,600,true,true)));
        effects.apply(new Rule("strong",1,"mode","heal",Basis.PLAY,3,0,7,Repeat.STRONGEST,
                Scope.GLOBAL,1,false,true,false),b,b);
        assertEquals(256,points(effects.advance(605,5,true,true)));
        var last=effects.advance(605,0,true,true);
        assertEquals(90,points(last));
        assertFalse(last.stream().anyMatch(event->event instanceof Pulse p && p.due()>600 && p.due()<=603));
        assertTrue(effects.empty());
    }

    /** Already due pulses keep the eligibility of their original time, including through a save.
     * @throws Exception on failed serialization */
    @Test void delayedResume() throws Exception {
        for (var basis:List.of(Basis.PLAY,Basis.INSTANCE)) {
            var active=new Effects(a,0);
            var id=active.apply(new Rule("weak",1,"mode","heal",basis,610,1,1,Repeat.STRONGEST,
                    Scope.GLOBAL,1,false,true,false),a,a);
            assertEquals(256,points(active.advance(600,600,true,true)));
            active.apply(new Rule("strong",1,"mode","heal",basis,3,0,7,Repeat.STRONGEST,
                    Scope.GLOBAL,1,false,true,false),b,b);
            assertEquals(256,points(active.advance(605,5,true,true)));
            var restored=Effects.restore(CatalogStore.decode(CatalogStore.encode(active.snapshot()),Snapshot.class),605);
            restored.suspend(id,true);
            var events=restored.advance(608,3,true,true);
            assertEquals(90,points(events));
            assertFalse(events.stream().anyMatch(event->event instanceof Pulse p && p.due()>600 && p.due()<=603));
            restored.suspend(id,false);
            assertEquals(2,points(restored.advance(610,2,true,true)));
        }
    }

    /** Suspending a winner cannot resurrect suppressed pulses or suppress a former gap. */
    @Test void delayedSuspension() {
        effects.apply(new Rule("weak",1,"mode","heal",Basis.PLAY,1000,1,1,Repeat.STRONGEST,
                Scope.GLOBAL,1,false,true,false),a,a);
        assertEquals(256,points(effects.advance(900,900,true,true)));
        var strong=effects.apply(new Rule("strong",1,"mode","heal",Basis.PLAY,100,0,7,Repeat.STRONGEST,
                Scope.GLOBAL,1,false,true,false),b,b);
        assertEquals(256,points(effects.advance(910,10,true,true)));
        effects.suspend(strong,true);
        assertEquals(256,points(effects.advance(920,10,true,true)));
        effects.suspend(strong,false);
        assertEquals(142,points(effects.advance(930,10,true,true)));
    }
}
