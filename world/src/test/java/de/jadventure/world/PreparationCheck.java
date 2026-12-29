package de.jadventure.world;

import de.jadventure.world.movement.Preparation;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Same immutable work and exact serial oracle in each round. No server or customer profile is opened. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class PreparationCheck {
    /** Allocation counters include the worker JVM and harness. */
    private static final com.sun.management.ThreadMXBean MEMORY=
            ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
    /** Process CPU includes scheduling, compilation and collection. */
    private static final com.sun.management.OperatingSystemMXBean CPU=
            ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);

    /** Exercise the full comparison and rotate the starting mode.
     * @param args optional shared limit, default two
     * @throws Exception on interrupted or inconsistent work */
    public static void main(String[] args) throws Exception {
        int workers=args.length==0?2:Integer.parseInt(args[0]);
        System.out.println("round,players,job,mode,limit,batches,done,p50Ns,p95Ns,maxNs,cpuNs,allocated,peak,backlog,fallback");
        for (int count:List.of(1,10,50,100)) {
            var wave=new ArrayList<Preparation>();
            for (int id=1;id<=count;id++)
                wave.add(Preparation.create(new Preparation.Version(1,2,id,id,5,6,id%8==0?1:0)));
            for (var work:Preparation.Work.values()) {
                var expected=wave.stream().map(input->input.calculate(work)).toList();
                var modes=Partitions.Mode.values();
                for (int round=0;round<modes.length;round++) for (int i=0;i<modes.length;i++) {
                    var mode=modes[(round+i)%modes.length];
                    try (var pool=new Partitions(mode,workers)) {
                        for (int n=0;n<10;n++) execute(pool,wave,work,expected);
                        pool.reset();
                        var times=new long[40];
                        long initial=MEMORY.getTotalThreadAllocatedBytes();
                        long cpu=CPU.getProcessCpuTime();
                        for (int n=0;n<times.length;n++) times[n]=execute(pool,wave,work,expected);
                        long cost=CPU.getProcessCpuTime()-cpu;
                        long allocated=MEMORY.getTotalThreadAllocatedBytes()-initial;
                        Arrays.sort(times);
                        System.out.println(round+","+count+","+work+","+mode+","+(mode==Partitions.Mode.SERIAL?1:workers)
                                +","+times.length+","+count*times.length+","+times[19]+","+times[37]+","+times[39]
                                +","+cost+","+allocated+","+pool.counters());
                    }
                }
            }
        }
    }

    /** Compare every field after timing the submitted work. Timing includes partition copies.
     * @param pool bounded workers or serial reference
     * @param wave private list of immutable inputs
     * @param work kind of calculation
     * @param expected reference results in admission order
     * @return elapsed nanoseconds without validation
     * @throws InterruptedException on shutdown */
    private static long execute(Partitions pool,List<Preparation> wave,Preparation.Work work,
                                List<Preparation.Answer> expected) throws InterruptedException {
        long start=System.nanoTime();
        var actual=pool.apply(wave,input->input.calculate(work),start+35_000_000L);
        long elapsed=System.nanoTime()-start;
        if (!expected.equals(actual)) throw new AssertionError(work);
        return elapsed;
    }
}
