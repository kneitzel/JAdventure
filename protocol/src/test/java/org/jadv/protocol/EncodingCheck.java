package org.jadv.protocol;

import com.google.protobuf.ByteString;
import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.TerrainDelta;
import org.jadv.protocol.codec.Wire;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;

/** Standalone allocation and time comparison for ten independent recipients. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class EncodingCheck {
    /** Common fixture order for reconstruction tests and isolated timing. */
    public static final List<String> SCENARIOS=List.of("idle","move","crowd","stock","map","mixed");
    /** Allocation counters require a platform thread on the test JVM. */
    private static final ThreadMXBean HEAP=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    /** Collection time is process-wide. */
    private static final List<GarbageCollectorMXBean> COLLECTORS=ManagementFactory.getGarbageCollectorMXBeans();
    /** Model handing the completed array to the socket, outside the fixtures. */
    private static volatile byte[] latest;

    /** Prepare a complete permitted baseline. Each guest has distinct identifiers of equal length.
     * @param scenario payload family
     * @param guest single digit recipient index
     * @return complete account response */
    public static AccountPacket input(String scenario,int guest) {
        var actors=new ArrayList<Actor>();
        var types=new LinkedHashMap<String,String>();
        var ground=new LinkedHashMap<String,Point>();
        var bag=new LinkedHashSet<String>();
        int people=switch (scenario) {
            case "crowd" -> 100;
            case "mixed" -> 9;
            case "move" -> 1;
            default -> 0;
        };
        if (people>0) types.put("worn-sword","sword");
        for (int i=0;i<people;i++) actors.add(new Actor("Reisende "+guest+"·"+i,11+i*.05,15,-.5,
                "walk",.35,Set.of("worn-sword"),null,i+1,-1));
        int pieces=scenario.equals("stock")?120:scenario.equals("mixed")?3:0;
        for (int i=0;i<pieces;i++) {
            String key=new UUID(guest,i).toString();
            types.put(key,"sword");
            if (i%3==0) ground.put(key,new Point(11+i*.05,15));
            else bag.add(key);
        }
        var frame=new Frame(8,actors,ground,types,bag,"walk","ok","guest-"+guest);
        int known=scenario.equals("map")?2400:scenario.equals("mixed")?16:0;
        var play=new Play(null,frame,1,0,List.of(),true,true,100,null,null,1L,null,null,
                known==0?null:memory(known),null,List.of());
        return AccountPacket.command(0,"frame","","","","").withPlay(play);
    }

    /** Create bounded historical symbols without a present terrain grant.
     * @param known number of recalled symbols
     * @return personal baseline */
    private static TerrainDelta memory(int known) {
        var bytes=java.nio.ByteBuffer.allocate(known*4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i=0;i<known;i++) bytes.putShort((short)i).putChar('g');
        var e=ByteString.EMPTY;
        return new TerrainDelta(0,0,TerrainDelta.pair(95,95),new Point(11,15),0,
                e,e,e,ByteString.copyFrom(bytes.array()),e,e,e,e,e);
    }

    /** Encode a delivered view with the ordinary transport copy and headers.
     * @param packet personal response
     * @return exact transport bytes */
    private static byte[] transmit(AccountPacket packet) {
        return new Wire(Wire.Kind.UPDATE,1,1,0,0,ByteString.copyFrom(packet.encode())).encode();
    }

    /** Validate every recipient before inclusion in the timed loop.
     * @param fixtures ten independent messages
     * @return common length in bytes
     * @throws IOException on invalid encoding */
    private static int validate(AccountPacket[] fixtures) throws IOException {
        int length=0;
        for (var packet:fixtures) {
            var bytes=transmit(packet);
            var decoded=AccountPacket.decode(Wire.decode(bytes).body().toByteArray(),true);
            var receiver=new Updates();
            if (length!=0 && bytes.length!=length || !packet.equals(decoded)
                    || !packet.play().frame().equals(receiver.apply(decoded.play())))
                throw new AssertionError("Invalid fixture");
            var terrain=packet.play().terrain();
            if (terrain!=null && receiver.terrain().cells().chars().filter(c->c=='g').count()!=terrain.count())
                throw new AssertionError("Missing memory");
            length=bytes.length;
        }
        return length;
    }

    /** Sum JVM garbage collections.
     * @return number of collections so far */
    private static long count() {
        long total=0;
        for (var collector:COLLECTORS) total+=collector.getCollectionCount();
        return total;
    }

    /** Sum JVM time spent collecting.
     * @return elapsed collection milliseconds */
    private static long duration() {
        long total=0;
        for (var collector:COLLECTORS) total+=collector.getCollectionTime();
        return total;
    }

    /** Measure only sending, including the final handoff.
     * @param round zero for initial warm-up
     * @param scenario type of authorised data
     * @throws IOException on invalid reference data */
    private static void run(int round,String scenario) throws IOException {
        var fixtures=new AccountPacket[10];
        for (int i=0;i<fixtures.length;i++) fixtures[i]=input(scenario,i);
        int length=validate(fixtures);
        for (int i=0;i<2000;i++) latest=transmit(fixtures[i%fixtures.length]);
        var elapsed=new long[6000];
        long collections=count(),millis=duration(),allocated=HEAP.getCurrentThreadAllocatedBytes();
        long start=System.nanoTime();
        for (int i=0;i<elapsed.length;i++) {
            long begin=System.nanoTime();
            byte[] result=transmit(fixtures[i%fixtures.length]);
            latest=result;
            if (result.length!=length) throw new AssertionError("Changed length");
            elapsed[i]=System.nanoTime()-begin;
        }
        long time=System.nanoTime()-start;
        long bytes=HEAP.getCurrentThreadAllocatedBytes()-allocated;
        long cycles=count()-collections,spent=duration()-millis;
        latest=null;
        Arrays.sort(elapsed);
        if (round>0) System.out.printf("%d,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",round,scenario,elapsed.length,
                length,bytes/elapsed.length,(long)(1e9*elapsed.length/time),elapsed[2999],elapsed[5699],elapsed[5939],cycles,spent);
    }

    /** Run after packaging with a fixed heap and collector.
     * @param args unused
     * @throws IOException on invalid encoding
     * @throws IllegalStateException if allocation accounting is unavailable */
    public static void main(String[] args) throws IOException {
        if (HEAP==null || !HEAP.isThreadAllocatedMemorySupported() || !HEAP.isThreadAllocatedMemoryEnabled()
                || HEAP.getCurrentThreadAllocatedBytes()<0) throw new IllegalStateException("Allocation counters unavailable");
        System.out.println("round,case,count,bytes,allocated,perSecond,p50ns,p95ns,p99ns,collections,gcMillis");
        for (int round=0;round<=3;round++)
            for (String scenario:SCENARIOS) run(round,scenario);
    }
}
