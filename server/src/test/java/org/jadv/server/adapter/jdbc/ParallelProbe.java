package org.jadv.server.adapter.jdbc;

import java.net.URI;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jadv.protocol.connection.AccountConnection;

/** Real independent connections, comparing the same fixed number of lanes for blocking work. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class ParallelProbe {
    /** Exercise the packaged endpoint, including setup and close, without a shared transport.
     * @param address disposable server
     * @param profile name of backing store
     * @throws Exception on lost handshake or overdue connection */
    public static void connections(URI address,String profile) throws Exception {
        Set<AccountConnection> clients=ConcurrentHashMap.newKeySet();
        compare(profile,"network",clients,()->{
            var connection=new AccountConnection(address);
            clients.add(connection);
            try (connection) {
                if (!connection.send("hello").operation().equals("ready")) throw new AssertionError();
            } finally { clients.remove(connection); }
            return null;
        });
    }

    /** Exercise the same lookup on separate pooled connections, without acquiring the writer.
     * @param database disposable database with no heroes
     * @param profile name of backing store
     * @throws Exception on incorrect result or overdue query */
    public static void queries(Database database,String profile) throws Exception {
        compare(profile,"database",Set.of(),()->{
            database.transaction(connection->{
                connection.setNetworkTimeout(Runnable::run,1500);
                try (var sql=connection.prepareStatement("SELECT level_id,x,y FROM game_world.location WHERE hero_id=?")) {
                    sql.setQueryTimeout(1);
                    sql.setObject(1,new java.util.UUID(0,1));
                    try (var rows=sql.executeQuery()) {
                        if (rows.next()) throw new AssertionError();
                    }
                }
                return null;
            });
            return null;
        });
    }

    /** Fixed independent lanes, using a stable identifier in the evidence. */
    @lombok.RequiredArgsConstructor
    private enum Mode {
        /** Serial control. */
        SERIAL(0,1),
        /** Two platform threads. */
        PLATFORM(1,2),
        /** Two virtual threads. */
        VIRTUAL(2,2);
        /** CSV identifier. */
        private final int code;
        /** Upper bound on simultaneous calls. */
        private final int lanes;
    }

    /** Rotate modes after a bounded warm-up.
     * @param profile name of backing store
     * @param path kind of blocking operation
     * @param clients owned transports to abort on failure
     * @param call independent verified unit
     * @throws Exception on delayed work or changed outcome */
    private static void compare(String profile,String path,Set<AccountConnection> clients,Callable<Void> call) throws Exception {
        var modes=Mode.values();
        for (int round=-1;round<3;round++) for (int i=0;i<modes.length;i++) {
            var mode=modes[Math.floorMod(i+round,modes.length)];
            var result=wave(mode,clients,call,30,TimeUnit.SECONDS);
            if (round>=0) System.out.println("IOTrial,"+profile+","+path+","+round+","+mode.code+",12,"+result);
        }
    }

    /** Offer the entire burst together. Bound the total wait and worker teardown separately.
     * @param mode worker strategy
     * @param clients disposable transports
     * @param call independent unit
     * @param timeout shared duration
     * @param unit duration scale
     * @return peak, completion time, backlog beyond available lanes and oldest start in nanoseconds
     * @throws Exception on failure, interruption or timeout */
    private static String wave(Mode mode,Set<AccountConnection> clients,Callable<Void> call,long timeout,TimeUnit unit)
            throws Exception {
        var factory=mode==Mode.VIRTUAL?Thread.ofVirtual().factory():Thread.ofPlatform().daemon().factory();
        var pool=Executors.newFixedThreadPool(mode.lanes,factory);
        var tasks=new ArrayList<java.util.concurrent.Future<?>>();
        var active=new AtomicInteger();
        var peak=new AtomicInteger();
        var start=new AtomicLong();
        var oldest=new AtomicLong();
        var ready=new CountDownLatch(mode.lanes);
        var open=new CountDownLatch(1);
        long deadline=System.nanoTime()+unit.toNanos(timeout);
        boolean complete=false;
        try {
            for (int n=0;n<12;n++) tasks.add(pool.submit(()->{
                ready.countDown();
                open.await();
                oldest.accumulateAndGet(System.nanoTime()-start.get(),Math::max);
                peak.accumulateAndGet(active.incrementAndGet(),Math::max);
                try { return call.call(); }
                finally { active.decrementAndGet(); }
            }));
            if (!ready.await(deadline-System.nanoTime(),TimeUnit.NANOSECONDS))
                throw new java.util.concurrent.TimeoutException("Worker admission");
            int backlog=tasks.size()-mode.lanes;
            start.set(System.nanoTime());
            open.countDown();
            for (var result:tasks) result.get(deadline-System.nanoTime(),TimeUnit.NANOSECONDS);
            complete=true;
            return peak.get()+","+(System.nanoTime()-start.get())+","+backlog+","+oldest.get();
        } finally {
            tasks.reversed().forEach(task->task.cancel(true));
            pool.shutdownNow();
            if (!complete) clients.forEach(AccountConnection::close);
            if (!pool.awaitTermination(2,TimeUnit.SECONDS)) throw new AssertionError("Worker shutdown");
        }
    }

    /** Cancel blocked calls with the same bounded cleanup as the warm-up.
     * @throws Exception if a different failure escapes */
    public static void cancellation() throws Exception {
        for (var mode:Mode.values()) {
            var interrupted=new AtomicInteger();
            try {
                wave(mode,Set.of(),()->{
                    try { new CountDownLatch(1).await(); }
                    catch (InterruptedException stopped) { interrupted.incrementAndGet(); throw stopped; }
                    return null;
                },500,TimeUnit.MILLISECONDS);
                throw new AssertionError("Unbounded operation");
            } catch (java.util.concurrent.TimeoutException expected) {
                if (interrupted.get()!=mode.lanes) throw new AssertionError("Missing cancellation");
            }
        }
    }
}
