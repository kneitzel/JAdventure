package de.jadventure.world.combat;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.movement.Preparation;
import de.jadventure.world.terrain.ChunkMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Isolate larger active steps in a test world. Keep all deadlines in the original 50 ms units. */
@Tag("JADV-153")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class CadenceTest {
    /** First admission after the request, in elapsed milliseconds.
     * @param request time since start
     * @param period active step duration
     * @return earliest non-retroactive cutoff */
    private static int admission(int request,int period) {
        return (request/period+1)*period;
    }

    /** Exercise both sides of the action boundary including an intervening change of visit. */
    @Test void deadlines() {
        for (int period:List.of(50,100)) {
            assertEquals(200,admission(199,period));
            assertEquals(200+period,admission(201,period));
            var fight=new Participation(new UUID(0,1),false);
            fight.credit(0,new UUID(1,1),null,"damage",1,true);
            var stranger=new UUID(1,2);
            assertFalse(fight.locked((1000-period)/50,stranger));
            assertTrue(fight.locked(1000/50,stranger));
            var ground=new ChunkMap(32,2,(x,y)->'g');
            for (boolean departed:List.of(false,true)) {
                var caster=new Body(ground,"A",new Point(5,5),.3);
                var target=new Body(ground,"B",new Point(8,5),.3);
                var grant=new Abilities.Grant("known","spell",1,false,Map.of("Mana",6000),"spell",0,false);
                var spell=new Spells.Definition(grant.key(),"fire",Spells.Shape.BOLT,3,1,4,5,25,8,20,true);
                caster.getBook().learn(grant);
                caster.getSpells().start(UUID.randomUUID(),spell,target,0,0);
                int release=0;
                for (int ms=period;ms<=200;ms+=period) {
                    if (departed && ms==100) caster.getSpells().forget(target);
                    var hits=caster.getSpells().step(ms/50,ms,List.of(target),(a,b)->true);
                    if (!hits.isEmpty()) release=ms;
                }
                assertEquals(departed?0:period==50?150:200,release);
            }
        }
    }

    /** Swept bodies must not cross even when both endpoints are clear. */
    @Test void crossing() {
        for (int period:List.of(50,100)) {
            var map=new ChunkMap(64,2,(x,y)->'g');
            var a=new Body(map,"A",new Point(5,5),.15);
            var b=new Body(map,"B",new Point(5.5,4.5),.15);
            a.getPath().add(new Point(7,5));
            b.setPosition(new Point(5.5,5.5));
            assertFalse(a.travel(20*period/50.0,List.of(b)));
            assertEquals(new Point(5,5),a.getPosition());
            assertTrue(a.travel(20*period/50.0,List.of()));
            assertEquals(5+period*.02,a.getPosition().x());
        }
    }

    /** Experimental intervals in milliseconds.
     * @param step active simulation
     * @param view regular view
     * @param prepare uncritical planning */
    private record Profile(int step,int view,int prepare) {}

    /** Compare regular output, speculative preparation and the larger step independently.
     * The measured duration covers two simulated seconds per repetition. */
    @Test void series() {
        for (int round=0;round<4;round++)
            for (var profile:List.of(new Profile(50,50,100),new Profile(50,100,100),new Profile(50,100,250),
                    new Profile(50,100,500),new Profile(100,100,100))) {
                int step=profile.step,view=profile.view,prepare=profile.prepare;
                var map=new ChunkMap(64,2,(x,y)->'g');
                var actor=new Body(map,"A",new Point(5,5),.3);
                actor.getPath().add(new Point(40,5));
                var open=Preparation.create(new Preparation.Version(1,2,3,4,1,1,0));
                var shut=Preparation.create(new Preparation.Version(1,2,3,4,1,1,1));
                int frames=0,probes=0,withdrawn=0;
                long start=System.nanoTime();
                for (int ms=step;ms<=2000;ms+=step) {
                    assertTrue(actor.travel(5*step/50.0,List.of()));
                    var input=ms>101?shut:open;
                    if (input==shut && withdrawn==0) {
                        assertNotEquals(open.calculate(Preparation.Work.SIGHT).result(),shut.calculate(Preparation.Work.SIGHT).result());
                        withdrawn=ms;
                    }
                    if (ms%view==0) {
                        input.calculate(Preparation.Work.SIGHT);
                        input.calculate(Preparation.Work.ENCODE);
                        frames++;
                    }
                    if (ms%prepare==0) {
                        input.calculate(Preparation.Work.ROUTE);
                        input.calculate(Preparation.Work.NPC);
                        probes++;
                    }
                }
                long elapsed=System.nanoTime()-start;
                assertEquals(15,actor.getPosition().x());
                assertEquals(admission(101,step),withdrawn);
                assertEquals(2000/view,frames);
                assertEquals(2000/prepare,probes);
                System.out.println("Cadence,"+round+","+step+","+view+","+prepare+","+frames+","+probes+","+withdrawn+","+elapsed);
            }
    }
}
