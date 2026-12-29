package de.jadventure.world.terrain;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Compare whole activations with one or two precise physics steps per input and output pulse. */
@Tag("JADV-153")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class PulseTest {
    /** One stable visitor across repetitions. */
    private static final UUID RUNNER=new UUID(3,1);
    /** Independent caster on the same road. */
    private static final UUID MAGE=new UUID(3,2);
    /** Viewer of the door. */
    private static final UUID EYE=new UUID(3,3);
    /** Common physical and optical attributes. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);

    /** A single clock for all real deadlines and actors within this activation. */
    @lombok.NoArgsConstructor
    private static final class Road extends Clock implements Party.Store {
        /** UTC increment in milliseconds. */
        int elapsed;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(900000+elapsed); }
        @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
        @Override public boolean smith() { return true; }
        @Override public List<Point> residents() { return List.of(new Point(68.5,15.5)); }
        @Override public boolean commit(ItemStock value,UUID id,String request) { return fail(); }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
    }

    /** Compare at identical physical boundaries, independent of speculative work.
     * @param positions all active actors
     * @param runner personal combat view
     * @param magic damage from the cast
     * @param hits cumulative damage received after crossing */
    private record Sample(Map<UUID,Party.Location> positions,Frame runner,long magic,long hits) {}

    /** A slower pulse keeps swept collision checks, clocks and effect durations in 50 ms substeps.
     * @param pulse initial admission interval
     * @param change switch to a slower pulse during wind-up
     * @param depart leave before release
     * @param preload run optional work at every substep
     * @param coarse admit and settle only once per pulse
     * @return observations every 100 ms */
    private static List<Sample> play(int pulse,boolean change,boolean depart,boolean preload,boolean coarse) {
        var clock=new Road();
        var party=new Party(clock,clock,"drachenwiese",new ChunkMap(256,96,4,(x,y)->'g'),
                new Point(31.3,15),new Point(31.3,13.65));
        party.seed(23);
        party.enter(new Hero(RUNNER,"Anna","human","mage"),HUMAN,null);
        party.enter(new Hero(MAGE,"Ida","human","mage"),HUMAN,new Party.Location("drachenwiese",new Point(14,15)));
        party.enter(new Hero(EYE,"Ada","human"),HUMAN,new Party.Location("drachenwiese",new Point(55.5,15.5)));
        party.abilities(RUNNER,new Abilities(8,16,12,6));
        party.train(RUNNER,"MAGE",50,"Feuermagier",List.of(6,10,8,16,12,8));
        party.abilities(MAGE,new Abilities(8,16,12,6));
        party.train(MAGE,"MAGE",50,"Feuermagier",List.of(6,10,8,16,12,8));
        var smith=party.view(MAGE).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow();
        var pursuer=party.view(RUNNER).actors().stream().filter(a->a.name().equals(Game.ACCOUNT_DRAGON)).findFirst().orElseThrow();
        var witness=party.view(EYE).actors().stream().filter(a->a.x()>65).findFirst().orElseThrow();
        var door=new Surface((char)Surface.FIRST,"door",1,"Tür","Zu","#112233","",false,100,0,300);
        party.terrain().register(door);
        var regions=party.terrain().getRegions();
        var trace=new ArrayList<Sample>();
        var next=new Point(38,15);
        var origin=new Point(31,15);
        long magic=0,hits=0;
        int withdrawal=0;
        var decisions=new java.util.concurrent.atomic.AtomicInteger();
        int initial=pulse;
        boolean pursuit=false;
        long start=System.nanoTime();
        for (int end=pulse;end<=8000;end+=pulse) {
            int interval=coarse?pulse:50;
            for (int ms=end-pulse+interval;ms<=end;ms+=interval) {
                clock.elapsed=ms;
                party.advance(interval/50,true,preload || ms<100,decisions::incrementAndGet,()->{
                    if (clock.elapsed==(coarse?initial:50)) {
                        party.command(RUNNER,new Command("once","start",Long.toString(pursuer.reference()),0,0));
                        party.technique(MAGE,new UUID(3,4),"Feuerball 1",Long.toString(smith.reference()),"",false);
                    }
                    if (clock.elapsed==200 && depart) party.leave(MAGE);
                    if (clock.elapsed==1500) party.command(RUNNER,new Command("move","run","",next.x(),next.y()));
                },phase->{});
                if (ms==interval) assertEquals(Regions.Activity.READY,regions.activity(new Point(65,15)));
                for (var credit:party.credits()) {
                    if (MAGE.equals(credit.source().getHero())) magic+=credit.amount();
                    if (RUNNER.equals(credit.target().getHero()) && credit.source().getName().equals(pursuer.name())
                            && credit.source().getPosition().x()>=32 && party.point(RUNNER).x()>=32) hits+=credit.amount();
                }
            }
            if (end>101 && withdrawal==0) {
                party.edit(GroundDraft.Target.INSTANCE,party.terrain().version(),
                        List.of(new GroundDraft.Cell(65,15,door.symbol())),0,EYE,"Sicht",ignored->{});
                assertTrue(party.view(EYE).actors().stream().noneMatch(a->a.name().equals(witness.name())));
                withdrawal=end;
            }
            if (end%100==0) {
                var view=party.view(RUNNER);
                if (party.point(RUNNER).x()>=32 && view.actors().stream().anyMatch(a->a.name().equals(pursuer.name()) && a.x()>=32))
                    pursuit=true;
                trace.add(new Sample(party.locations(),view,magic,hits));
            }
            if (change && end==100) pulse=100;
        }
        long elapsed=System.nanoTime()-start;
        assertEquals(100+pulse,withdrawal);
        assertEquals(160,party.step());
        assertEquals(coarse?(change?81:80):160,decisions.get());
        assertEquals(!depart,magic>0);
        assertEquals(next,party.point(RUNNER));
        assertTrue(pursuit,"pursuit "+initial+" "+decisions.get());
        assertTrue(hits>0,"hits "+initial+" "+decisions.get());
        assertEquals(Regions.Activity.ACTIVE,regions.activity(next));
        for (var id:List.of(RUNNER,MAGE,EYE)) if (party.present(id)) party.leave(id);
        for (int i=0;i<41;i++) {
            clock.elapsed+=50;
            party.tick();
        }
        assertEquals(Regions.Activity.DORMANT,regions.activity(origin));
        assertEquals(Regions.Activity.DORMANT,regions.activity(next));
        party.retire();
        assertEquals(Regions.Activity.UNLOADED,regions.activity(next));
        System.out.println("PulseTrial,"+initial+","+decisions.get()+","+change+","+depart+","+preload+","+withdrawal+","+magic+","+hits+","+elapsed);
        return trace;
    }

    /** A single door edit after 101 ms is admitted later at 100 ms. Matched game durations agree. */
    @Test void activation() {
        for (boolean depart:List.of(false,true)) {
            var expected=play(50,false,depart,true,false);
            assertEquals(expected,play(50,false,depart,false,false));
            assertEquals(expected,play(100,false,depart,false,false));
            assertEquals(expected,play(50,true,depart,false,false));
            assertEquals(expected.getLast().positions,play(50,true,depart,false,true).getLast().positions);
            var slower=play(100,false,depart,false,true);
            assertEquals(expected.getLast().positions,slower.getLast().positions);
            assertEquals(expected.getLast().magic>0,slower.getLast().magic>0);
        }
    }
}
