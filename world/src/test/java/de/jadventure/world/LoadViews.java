package de.jadventure.world;

import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LongSummaryStatistics;
import java.util.concurrent.ConcurrentHashMap;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Frame;

/** JADV-132. Injection points exist only in the disposable load server, never in the app image. */
public final class LoadViews {
    /** Group actual completions by level. Count transactions from the reported booking pool. */
    private static final ConcurrentHashMap<String,Window> DURATIONS=new ConcurrentHashMap<>();

    /** Fixed storage even with millions of transactions. Round each percentile up to 0.1 ms. */
    private static final class Window {
        /** Cover up to ten seconds. Report longer tails using the exact maximum. */
        final int[] histogram=new int[100002];
        /** Counts, number over 50 ms, accumulated duration and process maximum within the markers. */
        long count,late,sum,maximum;

        /** Create the first sample window for this level or the database. */
        Window() {}

        /** Record a duration within the active measurement.
         * @param elapsed nanoseconds */
        synchronized void add(long elapsed) {
            histogram[(int)Math.min(histogram.length-1,Math.ceilDiv(elapsed,100_000L))]++;
            count++;
            sum+=elapsed;
            if (elapsed>50_000_000L) late++;
            maximum=Math.max(maximum,elapsed);
        }

        /** Compute the nearest rank from absolute frequencies.
         * @param percent requested percentile
         * @return conservative upper bound in nanoseconds */
        long rank(int percent) {
            long left=Math.ceilDiv(count*percent,100);
            for (int i=0;i<histogram.length-1;i++) {
                left-=histogram[i];
                if (left<=0) return Math.min(maximum,i*100_000L);
            }
            return maximum;
        }

        /** Summarize the measurement without including any character data.
         * @param key series name
         * @return counters and nearest ranks in nanoseconds */
        synchronized String report(String key) {
            return key+" count="+count+" late="+late+" sum="+sum+" p50="+rank(50)
                    +" p95="+rank(95)+" p99="+rank(99)+" max="+maximum;
        }
    }

    /** Test-only hook after measured work, outside the duration of the operation itself.
     * @param key simulation level or transaction counter
     * @param elapsed elapsed nanoseconds */
    public static void completed(String key,long elapsed) {
        if (measuring()) DURATIONS.computeIfAbsent(key,unused->new Window()).add(elapsed);
    }

    /** Count real melee releases, including defended blows. */
    private static final java.util.concurrent.atomic.LongAdder STRIKES=new java.util.concurrent.atomic.LongAdder();

    /** Count only full-seat refusals on the actual entry path. */
    private static final java.util.concurrent.atomic.LongAdder REFUSALS=new java.util.concurrent.atomic.LongAdder();

    /** Check pressure independently from the public refusal message. */
    public static void refusal() {
        if (measuring()) REFUSALS.increment();
    }

    /** Observe the point at which the attacker reaches the target. */
    public static void strike() {
        if (measuring()) STRIKES.increment();
    }

    /** Shared monotonic measurement boundaries follow the driver's start and end signals.
     * @return true after admission and warmup and before the sample marker */
    private static boolean measuring() {
        return Files.exists(Run.SYNC.resolve("begin")) && !Files.exists(Run.SYNC.resolve("sample"));
    }

    /** Return the allocated byte counter across the entire server process.
     * @return bytes or -1 if unavailable */
    public static long allocated() {
        return MEMORY!=null && MEMORY.isThreadAllocatedMemorySupported() && MEMORY.isThreadAllocatedMemoryEnabled()
                ?MEMORY.getTotalThreadAllocatedBytes():-1;
    }

    /** Directory shared by this test's server, clients and operator. */
    private static final class Run {
        /** Parent directory for exactly one disposable process. */
        static final Path SYNC=Path.of(System.getenv("JADV_TEST_SYNC"));
        static {
            Runtime.getRuntime().addShutdownHook(new Thread(LoadViews::save));
        }
        /** Static holder initialized only in the instrumented deployment. */
        private Run() {}
    }
    /** Counts survive replacement of the physical connection. */
    private static final ConcurrentHashMap<String,LoadViews> TOTALS=new ConcurrentHashMap<>();
    /** The server builds and encodes a poll synchronously on one worker. */
    private static final ThreadLocal<LoadViews> CURRENT=new ThreadLocal<>();
    /**
     * Capture the production measurements before resolving the authenticated actor.
     * @param arrival start of view queue wait in monotonic nanoseconds
     * @param entry level writer admission in monotonic nanoseconds
     */
    private record Admission(long arrival,long entry) {}
    /** Per-call marks cleared after every dispatch, including rejected requests. */
    private static final ThreadLocal<Admission> ADMISSION=new ThreadLocal<>();
    /** Per-guest nanoseconds spent awaiting and preparing projections and spacing between requests. */
    private final LongSummaryStatistics wait=new LongSummaryStatistics(),build=new LongSummaryStatistics(),
            interval=new LongSummaryStatistics();
    /** Most recent measured request and current entry instant on the projection worker. */
    private long lastRequest,entered;
    /** Optional platform thread allocation counters. */
    private static final ThreadMXBean MEMORY=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    /** Encoded replies and full snapshots. */
    private long events,full;
    /** Maximum view credits and encoded bytes committed to one recipient. */
    private int credits,unacknowledged;
    /** Complete views computed before compression and item metadata entries sent. */
    private long builds,types;
    /** Unchanged object permissions, indexed ground searches and lost spatial histories. */
    private long reused,floors,expired;

    /** Visited history entries and actor poses, including attempts followed by a rebuild. */
    private long endpoints,poses;

    /** Count remaining work even when no object rows were built.
     * @param entries checked spatial endpoints
     * @param actors checked pose dependencies */
    public static void checks(long entries,long actors) {
        var current=CURRENT.get();
        if (current!=null && current.measuring) {
            current.endpoints+=entries;
            current.poses+=actors;
        }
    }

    /** Count one actual floor evaluation, including full comparison probes. */
    public static void floor() {
        var current=CURRENT.get();
        if (current!=null && current.measuring) current.floors++;
    }
    /** Frames with changed personal or public object data, and changed terrain cells. */
    private long objectChanges,cellChanges;
    /** Last personal view, kept locally to isolate retransmission from a real change. */
    private Frame previous;
    /** Last personal terrain for world-coordinate comparison. */
    private Patch terrain;
    /** Include measurements only between the two markers, retaining warm-up state. */
    private boolean measuring;
    /** Changed actor records, deleted actors, retired pieces, ground positions and private inventory entries. */
    private long actors,removed,retired,ground,bag;
    /** Sent terrain cells and encoded application payload size. */
    private long cells,bytes;
    /** Actual and exhaustive candidates, and actual line-of-sight queries. */
    private long candidates,reference,rays;
    /** Server worker allocation within the measured scope, or -1 if unavailable. */
    private long allocated;


    /** One aggregate per synthetic recipient. */
    private LoadViews() {}

    /** Sample the current worker allocation counter.
     * @return allocated bytes so far, or -1 without support */
    public static long memory() {
        return MEMORY!=null && MEMORY.isThreadAllocatedMemorySupported() && MEMORY.isThreadAllocatedMemoryEnabled()
                ?MEMORY.getCurrentThreadAllocatedBytes():-1;
    }

    /**
     * Bind both measurements from LevelLoop without attributing projection cost to queuing.
     * @param arrival start of view wait
     * @param entry acquisition of the level writer
     */
    public static void admitted(long arrival,long entry) { ADMISSION.set(new Admission(arrival,entry)); }

    /** Attach this projection to the authenticated guest.
     * @param name server-selected guest, never supplied by a poll */
    public static void begin(String name) {
        var current=TOTALS.computeIfAbsent(name,ignored->new LoadViews());
        current.measuring=measuring();
        if (current.measuring) {
            var admission=ADMISSION.get();
            long arrived=admission.arrival();
            long entered=admission.entry();
            if (current.wait.getCount()>0) current.interval.accept(arrived-current.lastRequest);
            current.lastRequest=arrived;
            current.wait.accept(entered-arrived);
            current.entered=entered;
        }
        CURRENT.set(current);
    }

    /** Count the cost of one complete personal view.
     * @param tested indexed candidates in this exact projection
     * @param exhaustive corresponding visits if every entry were considered */
    public static void work(long tested,long exhaustive) {
        var current=CURRENT.get();
        if (current!=null && current.measuring) {
            current.builds++;
            current.candidates+=tested;
            current.reference+=exhaustive;
        }
    }

    /** Attribute only rays issued on this projection worker, even with multiple local maps.
     * @param lines lines tested by this sight evaluation */
    public static void trace(long lines) {
        var current=CURRENT.get();
        if (current!=null && current.measuring) {
            current.rays+=lines;
        }
    }

    /** Compare successive permitted values before wire compression.
     * @param frame personal projection before compression
     * @param patch permitted terrain in the same state
     * @param steady only feedback and terrain required
     * @param reset spatial history expired for this observer */
    public static void compare(Frame frame,Patch patch,boolean steady,boolean reset) {
        var current=CURRENT.get();
        if (current.measuring) {
            current.build.accept(System.nanoTime()-current.entered);
            var prior=current.previous;
            if (steady) current.reused++;
            if (reset) current.expired++;
            if (!steady && (prior==null || !prior.actors().equals(frame.actors()) || !prior.ground().equals(frame.ground())
                    || !prior.amounts().equals(frame.amounts()) || !prior.types().equals(frame.types()) || !prior.inventory().equals(frame.inventory())))
                current.objectChanges++;
            current.cellChanges+=changes(current.terrain,patch);
        }
        if (!steady) current.previous=frame;
        current.terrain=patch;
    }

    /** Compare cell symbols and memory in world coordinates.
     * @param before previous window
     * @param after new window
     * @return new or changed cells including memory transitions within the new window */
    public static int changes(Patch before,Patch after) {
        if (after==null || after.equals(before)) return 0;
        if (before==null) return after.cells().length();
        int count=0;
        for (int i=0;i<after.cells().length();i++) {
            int x=after.left()-before.left()+i%Patch.SIDE;
            int y=after.top()-before.top()+i/Patch.SIDE;
            int j=y*Patch.SIDE+x;
            if (x<0 || y<0 || x>=Patch.SIDE || y>=Patch.SIDE ||
                    after.cells().charAt(i)!=before.cells().charAt(j) || after.remembered(i)!=before.remembered(j))
                count++;
        }
        return count;
    }

    /** Capture the measuring recipient before other commands can change the worker context.
     * @return recipient for a pending delivery */
    public static LoadViews recipient() { return CURRENT.get(); }

    /** Measure actual transmitted records before reconstruction.
     * @param view change before client reconstruction
     * @param size encoded frame packet bytes
     * @param start allocation counter at dispatch
     * @param count outstanding views including this admission
     * @param bytes outstanding bytes including this admission */
    public void sent(Play view,int size,long start,int count,int bytes) {
        var current=this;
        if (!measuring) return;
        long end=memory();
        current.events++;
        current.credits=Math.max(current.credits,count);
        current.unacknowledged=Math.max(current.unacknowledged,bytes);
        if (view.base()==0) current.full++;
        current.actors+=view.frame().actors().size();
        current.removed+=view.removed().size();
        current.retired+=view.retired().size();
        current.types+=view.frame().types().size();
        current.ground+=view.frame().ground().size();
        current.bag+=view.frame().inventory().size();
        if (view.terrain()!=null) current.cells+=view.terrain().count();
        else if (view.patch()!=null) current.cells+=view.patch().cells().length();
        current.bytes+=size;
        current.allocated=start<0 || end<start || current.allocated<0?-1:current.allocated+end-start;
    }

    /** Clear the association even if validation or encoding fails. */
    public static void clear() {
        CURRENT.remove();
        ADMISSION.remove();
    }

    /**
     * Export integer observations in nanoseconds for the per-guest comparison.
     * @param label unique column prefix
     * @param samples completed intervals
     * @return count, total and maximum, using zero for an empty sample
     */
    public static String duration(String label,LongSummaryStatistics samples) {
        return " "+label+"Count="+samples.getCount()+" "+label+"Ns="+samples.getSum()
                +" "+label+"MaxNs="+(samples.getCount()==0?0:samples.getMax());
    }

    /** Format the guest totals for the operator.
     * @return counters for a single recipient without any character data */
    private String report() {
        return " events="+events+" full="+full+" actors="+actors+" removed="+removed+" ground="+ground
                +" retired="+retired+" builds="+builds+" reused="+reused+" floors="+floors
                +" endpoints="+endpoints+" poses="+poses
                +" expired="+expired+" types="+types+" objectChanges="+objectChanges+" cellChanges="+cellChanges
                +" inventory="+bag+" cells="+cells+" bytes="+bytes+" candidates="+candidates
                +" reference="+reference+" avoided="+(reference-candidates)+" rays="+rays+" allocated="+allocated
                +" credits="+credits+" unacknowledged="+unacknowledged
                +duration("wait",wait)+duration("build",build)+duration("interval",interval);
    }

    /** Persist only aggregates after the server stops accepting requests. */
    private static void save() {
        try {
            String suffix="west".equals(System.getenv("JADV_TEST_SIDE"))?"-west":"";
            Files.write(Run.SYNC.resolve("durations"+suffix),DURATIONS.entrySet().stream()
                    .map(e->e.getValue().report(e.getKey())).sorted().toList());
            Files.writeString(Run.SYNC.resolve("durations"+suffix),"strikes="+STRIKES.sum()+"\nrefusals="+REFUSALS.sum()+"\n",
                    java.nio.file.StandardOpenOption.APPEND);
            Files.write(Run.SYNC.resolve("views"+suffix),TOTALS.entrySet().stream()
                    .map(e->e.getKey()+e.getValue().report()).sorted().toList());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
