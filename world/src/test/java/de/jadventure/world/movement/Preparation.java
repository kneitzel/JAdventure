package de.jadventure.world.movement;

import com.google.protobuf.ByteString;
import de.jadventure.world.perception.model.Sight;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Immutable test work sent to either kind of worker. No worker has a live world reference.
 * @param version local identities and dependencies
 * @param request client movement bytes
 * @param frame already released personal rows for the encoding experiment
 * @param centre authoritative origin
 * @param candidates spatial shortlist for visibility and independent NPC contact checks */
public record Preparation(Version version,ByteString request,AccountPacket frame,Point centre,List<Point> candidates) {
    /** Own the ordered shortlist even if the caller reuses its buffer. */
    public Preparation { candidates=List.copyOf(candidates); }

    /** Approval belongs to the writer, never to the worker.
     * @param activation running incarnation
     * @param owner execution fence
     * @param visit personal stay
     * @param sequence admission number
     * @param step intended turn
     * @param rights visibility authority
     * @param terrain door and obstruction revision */
    public record Version(long activation,long owner,long visit,long sequence,long step,long rights,long terrain) {}

    /** A remembered map, with a closable gap and a second longer detour.
     * @param closed whether the direct gap has shut */
    private record Ground(boolean closed) implements Terrain {
        @Override public int width() { return 64; }
        @Override public int height() { return 48; }
        @Override public List<org.jadv.protocol.terrain.Obstacle> obstacles() { return List.of(); }
        @Override public char cell(double x,double y) {
            return (int)x==16 && y<20 && (closed || (int)y!=15)?'#':'g';
        }
    }

    /** One optional calculation or a batch containing all of them. */
    public enum Work {
        /** Decode and validate the personal movement request. */
        INPUT,
        /** Test candidates through visible geometry. */
        SIGHT,
        /** Encode only a previously approved frame. */
        ENCODE,
        /** Plan the personal route. */
        ROUTE,
        /** Prepare visible, accessible candidates without mutating threat or combat state. */
        NPC,
        /** All calculations in the same partition. */
        ALL
    }

    /** Build the same deterministic traffic for a given admission.
     * @param version immutable replay coordinates
     * @return owned worker input */
    public static Preparation create(Version version) {
        long id=version.sequence();
        var centre=new Point(12.5,15.5);
        var command=new Command("move","m"+id,"",21.5,15.5+id%3);
        var packet=AccountPacket.command(id,"play","","","","").withPlay(Play.request(command,0));
        var points=new ArrayList<Point>();
        var actors=new ArrayList<Actor>();
        for (int i=0;i<32;i++) {
            var point=new Point(10.5+(id+i)%12,12.5+i%8);
            points.add(point);
            if (i<8) actors.add(new Actor("A"+id+"-"+i,11+i*.1,15,0,"walk",.1,Set.of(),null));
        }
        var view=new Frame(version.step(),actors,Map.of(),Map.of(),Set.of(),"walk","","");
        var reply=AccountPacket.command(id,"frame","","","","").withPlay(new Updates().send(view,version.step(),0));
        return new Preparation(version,ByteString.copyFrom(packet.encode()),reply,centre,points);
    }

    /** Complete values for exact ordered comparison.
     * @param version writer dependencies
     * @param work exact computation
     * @param result immutable work product */
    public record Answer(Version version,Work work,Object result) {}

    /** Accept only a result for the exact target. Redo missed work using the writer's current snapshot.
     * @param work kind of preparation
     * @param candidate completed result for that kind or null
     * @return current answer */
    public Answer resolve(Work work,Answer candidate) {
        return candidate!=null && candidate.work==work && version.equals(candidate.version)?candidate:calculate(work);
    }

    /** Decode without granting the requested movement.
     * @return correlated move
     * @throws UncheckedIOException on malformed bytes */
    private Command input() {
        try {
            var packet=AccountPacket.decode(request.toByteArray());
            if (packet.request()!=version.sequence() || !"play".equals(packet.operation())) throw new AssertionError();
            return packet.play().intention();
        } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }

    /** Run only the requested pure calculation.
     * @param work tested scope
     * @return complete output, never a hash of the result */
    public Answer calculate(Work work) {
        var terrain=new Ground(version.terrain()!=0);
        Object result=switch (work) {
            case INPUT -> input();
            case SIGHT -> {
                var eyes=new Sight(100);
                var target=new Sight.Target(1800,100);
                yield candidates.stream().map(p->eyes.detail(terrain,centre,p,target,false)).toList();
            }
            case ENCODE -> ByteString.copyFrom(frame.encode());
            case ROUTE -> {
                var move=input();
                var search=new RouteSearch(new Navigation(terrain,.43,List.of()));
                var route=search.plan(centre,new Point(move.x(),move.y()),0);
                yield List.of(route.outcome(),List.copyOf(route.points()),route.nodes(),route.probes());
            }
            case NPC -> {
                var eyes=new Sight(100);
                var target=new Sight.Target(1800,100);
                var path=new Navigation(terrain,.5,List.of());
                yield candidates.stream().filter(p->eyes.detail(terrain,centre,p,target,true)!=Sight.Detail.HIDDEN)
                        .filter(p->path.canMove(centre,p)).min(java.util.Comparator.comparingDouble(p->Sight.distance(centre,p)));
            }
            case ALL -> List.of(calculate(Work.INPUT),calculate(Work.SIGHT),calculate(Work.ENCODE),
                    calculate(Work.ROUTE),calculate(Work.NPC));
        };
        return new Answer(version,work,result);
    }
}
