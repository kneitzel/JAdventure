package org.jadv.protocol;

import com.google.protobuf.ByteString;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Wire;
import org.jadv.protocol.connection.Capacity;
import org.jadv.protocol.connection.Transfers;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.PersonalMap;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.sync.TerrainSurvey;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.sync.ViewWindow;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

/** Standalone test agent measuring reachable map, sender and receive objects. */
public final class MapFootprint {
    /** Object size estimates from this test JVM. */
    private static Instrumentation sizes;

    /** Command line only. */
    private MapFootprint() {}

    /** Receive the measurement handle at startup.
     * @param arguments unused
     * @param instrumentation test JVM measurement service */
    public static void premain(String arguments,Instrumentation instrumentation) { sizes=instrumentation; }

    /** Sum instance sizes once per identity, without following static fields.
     * @param map root of the measured graph
     * @return bytes reachable through the map, including shared constants
     * @throws IllegalAccessException when the test JVM cannot inspect a field */
    private static long bytes(Object map) throws IllegalAccessException {
        var seen=new IdentityHashMap<Object,Boolean>();
        var pending=new ArrayDeque<Object>();
        pending.push(map);
        long total=0;
        while (!pending.isEmpty()) {
            var object=pending.pop();
            if (seen.put(object,true)!=null) continue;
            total+=sizes.getObjectSize(object);
            if (object instanceof Object[] elements) {
                for (var child:elements) if (child!=null) pending.push(child);
            } else {
                for (var type=object.getClass();type!=null;type=type.getSuperclass()) {
                    for (var field:type.getDeclaredFields()) {
                        if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                        field.setAccessible(true);
                        var child=field.get(object);
                        if (child!=null) pending.push(child);
                    }
                }
            }
        }
        return total;
    }

    /** Hold four pending releases for one hundred nearby actors and a private
     * stock, then measure the same visit after acknowledgement and withdrawal.
     * @throws IllegalAccessException when the test agent cannot traverse a field */
    private static void stream() throws IllegalAccessException {
        var sender=new Updates();
        var viewport=new Patch(0,0,"?".repeat(Patch.SIDE*Patch.SIDE));
        var survey=new TerrainSurvey(new Point(18,18),0,viewport,viewport,viewport);
        var pieces=new java.util.LinkedHashMap<String,String>();
        for (int i=0;i<120;i++) pieces.put("piece-"+i,"sword");
        System.out.println("visit,windowBytes,senderBytes,combinedBytes,confirmedBytes,clearedBytes");
        for (int visit=1;visit<=100;visit++) {
            var window=new ViewWindow();
            var roots=new Object[]{sender,window};
            for (int tick=1;tick<=4;tick++) {
                var actors=new ArrayList<Actor>();
                for (int i=0;i<100;i++) actors.add(new Actor("Observer "+i,17+i*.01,15,0,
                        "idle",tick/20.0,Set.of(),null,i,0));
                var frame=new Frame(tick,actors,Map.of(),Map.copyOf(pieces),pieces.keySet(),"walk","","");
                var release=sender.project(frame,tick,tick-1,survey,null);
                window.sent(release,1024,tick);
            }
            if (window.outstanding()!=4) throw new AssertionError("Missing frames");
            long ledger=bytes(window),issued=bytes(sender),combined=bytes(roots);
            if (!window.applied(4)) throw new AssertionError("Missing acknowledgement");
            long confirmed=bytes(roots);
            window.invalidate();
            sender.clear();
            if (window.outstanding()!=0 || sender.sequence()!=0 || sender.terrain()!=null)
                throw new AssertionError("Retained visit");
            System.out.printf("%d,%d,%d,%d,%d,%d%n",visit,ledger,issued,combined,confirmed,bytes(roots));
        }
    }

    /** Measure both client receive buffers through cancellation and normal delivery.
     * @throws IllegalAccessException on denied graph inspection
     * @throws java.io.IOException on invalid input */
    private static void transfers() throws IllegalAccessException,java.io.IOException {
        var packet=AccountPacket.command(9,"resource","","","","").special(Wizard.data("bytes","x".repeat(90000)));
        var bytes=packet.encode();
        var quota=new Capacity();
        var fragments=new Wire.Fragments();
        var transfers=new Transfers(quota);
        var roots=new Object[]{fragments,transfers};
        long reference=0;
        System.out.println("visit,partialBytes,closedBytes,deliveredBytes");
        for (int visit=1;visit<=100;visit++) {
            var start=new Wire(Wire.Kind.START,visit,1,9,bytes.length,ByteString.EMPTY);
            transfers.read(start,0);
            var first=new Wire(Wire.Kind.BLOCK,visit,1,9,0,ByteString.copyFrom(bytes,0,Wire.PART));
            var part=first.encode();
            fragments.append(java.nio.ByteBuffer.wrap(part,0,Wire.PART),false);
            long partial=bytes(roots);
            fragments.clear();
            transfers.close();
            if (quota.bytes()!=0) throw new AssertionError("Retained reservation");
            long closed=bytes(roots);
            transfers.read(start,0);
            for (int i=0;i<bytes.length;i+=Wire.PART) {
                var block=new Wire(Wire.Kind.BLOCK,visit,1,9,i/Wire.PART,
                        ByteString.copyFrom(bytes,i,Math.min(Wire.PART,bytes.length-i)));
                transfers.read(Wire.decode(fragments.append(java.nio.ByteBuffer.wrap(block.encode()),true)),1);
            }
            var completed=transfers.read(Wire.control(Wire.Kind.FINISH,visit,1,9),2);
            long delivered=bytes(roots);
            if (visit==1) reference=closed;
            if (!packet.equals(completed) || quota.bytes()!=0 || closed>=partial || delivered!=closed || closed!=reference)
                throw new AssertionError("Receive buffer retained or packet changed");
            System.out.printf("%d,%d,%d,%d%n",visit,partial,closed,delivered);
        }
    }

    /** Select the page limit, pending sender or interrupted receiver measurement.
     * @param arguments stream for sender state, transfer for receive buffers, empty for personal pages
     * @throws java.io.IOException on invalid transfer
     * @throws IllegalAccessException when the JVM lacks the documented package openings */
    public static void main(String[] arguments) throws IllegalAccessException,java.io.IOException {
        if (arguments.length==1 && "transfer".equals(arguments[0])) {
            transfers();
            return;
        }
        if (arguments.length==1 && "stream".equals(arguments[0])) {
            stream();
            return;
        }
        var bits=new byte[Patch.SIDE*Patch.SIDE/8];
        Arrays.fill(bits,(byte)255);
        var grey=ByteString.copyFrom(bits);
        var map=new PersonalMap();
        System.out.println("visit,pages,reachableBytes,clearedBytes");
        for (int visit=1;visit<=100;visit++) {
            for (int part=0;part<16;part++) {
                int left=part*Patch.SIDE;
                var cells=String.valueOf((char)(Surface.FIRST+part)).repeat(Patch.SIDE*Patch.SIDE);
                map.replace(new Patch(left,0,cells,grey));
                map.window(new Point(left+112,15));
                if (map.resident()>64) throw new AssertionError("Page overflow");
            }
            int pages=map.resident();
            long full=bytes(map);
            map.clear();
            if (pages!=64 || map.resident()!=0 || map.window(null)!=null) throw new AssertionError("Visit retained");
            System.out.printf("%d,%d,%d,%d%n",visit,pages,full,bytes(map));
        }
    }
}
