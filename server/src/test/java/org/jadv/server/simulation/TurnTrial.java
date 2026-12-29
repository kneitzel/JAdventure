package org.jadv.server.simulation;

import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.LoadSeed;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.ParallelProbe;
import org.jadv.server.travel.Positions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Repeatable fixed-grid replay on H2 and a verified empty PostgreSQL cluster. */
@Tag("JADV-153")
@EnabledIfEnvironmentVariable(named="JADV_TEST_TURNS",matches="yes")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class TurnTrial {
    /** Ordered wave count per replay, independent of CPU speed. */
    private static final int STEPS=12;
    /** Fixed starting time for the test world. */
    private static final Clock CLOCK=Clock.fixed(Instant.ofEpochMilli(900000),ZoneOffset.UTC);
    /** CPU use includes both caller and workers. */
    private static final com.sun.management.OperatingSystemMXBean CPU=
            java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
    /** Allocations count all threads, including GC and harness work where reported. */
    private static final com.sun.management.ThreadMXBean MEMORY=
            java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);

    /** No persisted inventory or modifications are needed to measure admissions. */
    private static final Party.Store EMPTY=new Party.Store() {
        @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
        @Override public boolean commit(ItemStock value,UUID id,String request) { throw new AssertionError(); }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { throw new AssertionError(); }
    };

    /** Keep one additional empty activation beside the populated ones.
     * @param loop real admission queue with synthetic clock
     * @param party separate writer-owned world
     * @param players stable ordered visits */
    private record Level(LevelLoop loop,Party party,List<UUID> players) {
        /** Create the experiment without databases inside a writer.
         * @param time controlled start grid
         * @param offset characters assigned to earlier levels
         * @param size local participants
         * @return live level */
        static Level create(AtomicLong time,int offset,int size) {
            var party=new Party(CLOCK,EMPTY,"road",new ChunkMap(128,8,(x,y)->'g'),
                    new Point(10.5,15.5),new Point(100,15.5));
            party.seed(12345+offset);
            var ids=new ArrayList<UUID>();
            var race=new Race("human","Mensch","",180,43,100,100,"human",true);
            for (int i=1;i<=size;i++) {
                var id=new UUID(0,offset+i);
                party.enter(new Hero(id,"A"+(offset+i),"human"),race,null);
                ids.add(id);
            }
            return new Level(new LevelLoop(time::get),party,List.copyOf(ids));
        }

        /** Each admission carries a unique correlation. The trial verifies both order and acknowledgement.
         * @param turn one-based grid point
         * @param accepted pending completion handles */
        void admit(int turn,List<LevelLoop.Ticket> accepted) {
            for (var id:players) {
                var command=new Command("move",turn+"-"+id.getLeastSignificantBits(),"",turn%2==0?13.5:15.5,15.5);
                var ticket=loop.accept(id,()->party.command(id,command));
                assertEquals(turn,ticket.target());
                accepted.add(ticket);
            }
        }
    }

    /** Exercise both profiles only through the dedicated disposable runner.
     * @param directory private JUnit directory for H2
     * @throws Exception on inconsistent results or failed isolation */
    @Test void series(@TempDir Path directory) throws Exception {
        ParallelProbe.cancellation();
        String port=System.getenv("JADV_TEST_PG_PORT");
        if (port==null || !port.matches("[0-9]+")) throw new IllegalArgumentException();
        var pg=Map.of("JADV_DB_PROFILE","postgresql","JADV_DB_USER","jadv","JADV_DB_PASSWORD",
                System.getenv("JADV_TEST_PG_PASSWORD"),"JADV_TEST_PG_CLUSTER",System.getenv("JADV_TEST_PG_CLUSTER"),
                "JADV_DB_URL","jdbc:postgresql://127.0.0.1:"+port+"/jadv_test");
        LoadSeed.disposable(pg,true);
        for (var config:List.of(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("trial").toString()),pg)) {
            var profile=config.get("JADV_DB_PROFILE");
            var database=new Database(config);
            database.boundRegistry();
            assertTrue(database.initialize());
            database.retain();
            try {
                ParallelProbe.queries(database,profile);
                held(database);
                for (var sizes:List.of(List.of(10),List.of(50),List.of(100),
                        java.util.Collections.nCopies(10,10),java.util.Collections.nCopies(50,2),List.of(80,5,5,5,5))) {
                    var expected=replay(database,profile,sizes,1,0);
                    for (int round=1;round<=2;round++) for (int i=0;i<2;i++) {
                        var actual=replay(database,profile,sizes,1+(i+round)%2,round);
                        assertEquals(expected,actual);
                    }
                }
                SimulationProbe.transfer(database);
            } finally { database.release(); }
        }
    }

    /** Hold two actual JDBC loans on virtual workers while a different level advances.
     * @param db verified database
     * @throws Exception if a connection, turn or shutdown is blocked */
    private static void held(Database db) throws Exception {
        var entered=new java.util.concurrent.CountDownLatch(2);
        var resume=new java.util.concurrent.CountDownLatch(1);
        var time=new AtomicLong();
        var level=Level.create(time,0,1);
        try (var service=new SimulationWorkers(2,db.getCapacity());
             var clients=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var answers=new ArrayList<java.util.concurrent.Future<Boolean>>();
            try {
                for (var token:List.of("first","second")) answers.add(clients.submit(()->service.lookup(token,()->{
                    assertTrue(Thread.currentThread().isVirtual());
                    try {
                        return db.transaction(connection->{
                            try (var sql=connection.createStatement(); var row=sql.executeQuery("SELECT 1")) {
                                if (!row.next()) return false;
                                entered.countDown();
                                try { return resume.await(5,TimeUnit.SECONDS) && row.getInt(1)==1; }
                                catch (InterruptedException stopped) { throw new AssertionError(stopped); }
                            }
                        });
                    } catch (java.sql.SQLException failure) { throw new AssertionError(failure); }
                })));
                assertTrue(entered.await(3,TimeUnit.SECONDS));
                var accepted=new ArrayList<LevelLoop.Ticket>();
                var actor=level.players.getFirst();
                var start=level.party.point(actor);
                level.admit(1,accepted);
                time.set(LevelLoop.PERIOD);
                level.loop.wake(service.getTurns(),inputs->level.party.tick(true,()->{},inputs,phase->{}));
                accepted.getFirst().result().get(2,TimeUnit.SECONDS);
                assertEquals(1,level.party.step());
                var frame=level.loop.view(()->level.party.view(actor));
                assertEquals("1-1",frame.replyId());
                assertNotEquals(start,level.party.point(actor));
                assertNull(new Positions(db).load(actor));
            } finally { resume.countDown(); }
            for (var answer:answers) assertTrue(answer.get(3,TimeUnit.SECONDS));
        } finally { level.loop.close(); }
    }

    /** Shared scheduling across activations. JDBC work always runs outside the writers.
     * @param db verified database for personal position checks
     * @param profile profile name
     * @param sizes occupants per level
     * @param workers maximum active writers
     * @param round zero for reference
     * @return complete personal frames in step and submission order
     * @throws Exception on missed deadline or failed work */
    private List<Frame> replay(Database db,String profile,List<Integer> sizes,int workers,int round) throws Exception {
        var time=new AtomicLong();
        var levels=new ArrayList<Level>();
        int count=0;
        for (int size:sizes) {
            levels.add(Level.create(time,count,size));
            count+=size;
        }
        levels.add(Level.create(time,count,0));
        var active=new AtomicInteger();
        var peak=new AtomicInteger();
        var frames=new ArrayList<Frame>();
        var positions=new Positions(db);
        long[] maxima=new long[levels.size()];
        long[] totals=new long[levels.size()];
        int slowest=0;
        int deepest=0;
        try (var service=new SimulationWorkers(workers,db.getCapacity())) {
            long start=System.nanoTime(),cpu=CPU.getProcessCpuTime(),initial=MEMORY.getTotalThreadAllocatedBytes();
            for (int step=1;step<=STEPS;step++) {
                var accepted=new ArrayList<LevelLoop.Ticket>();
                for (var level:levels) {
                    level.admit(step,accepted);
                    deepest=Math.max(deepest,level.loop.inputs());
                }
                var finished=new ArrayList<java.util.concurrent.CompletableFuture<Long>>();
                time.set(step*LevelLoop.PERIOD);
                long launch=System.nanoTime();
                for (var level:levels) {
                    var done=new java.util.concurrent.CompletableFuture<Long>();
                    finished.add(done);
                    level.loop.wake(task->service.getTurns().execute(()->{
                        peak.accumulateAndGet(active.incrementAndGet(),Math::max);
                        try { task.run(); }
                        catch (Throwable failure) { done.completeExceptionally(failure); throw failure; }
                        finally { active.decrementAndGet(); }
                        done.complete(System.nanoTime()-launch);
                    }),inputs->level.party.tick(true,()->{},inputs,phase->{}));
                }
                for (int i=0;i<finished.size();i++) {
                    long duration=finished.get(i).get(10,TimeUnit.SECONDS);
                    totals[i]+=duration;
                    maxima[i]=Math.max(maxima[i],duration);
                    if (i<sizes.size() && maxima[i]>maxima[slowest]) slowest=i;
                }
                for (var ticket:accepted) ticket.result().get(10,TimeUnit.SECONDS);
                for (var level:levels) {
                    assertEquals(step,level.party.step());
                    for (var id:level.players) {
                        var frame=level.loop.view(()->level.party.view(id));
                        assertEquals(step+"-"+id.getLeastSignificantBits(),frame.replyId());
                        frames.add(frame);
                    }
                }
                assertNull(positions.load(new UUID(0,1)));
            }
            long elapsed=System.nanoTime()-start;
            long used=CPU.getProcessCpuTime()-cpu;
            long allocated=MEMORY.getTotalThreadAllocatedBytes()-initial;
            assertEquals(count*STEPS,frames.size());
            assertTrue(peak.get()<=workers);
            System.out.println("TurnTrial,"+profile+","+count+","+sizes.size()+","+round+","+workers+","+frames.size()
                    +","+elapsed+","+used+","+allocated+","+maxima[slowest]+","+deepest+","+peak.get()
                    +","+STEPS+","+slowest);
            for (int i=0;i<levels.size();i++)
                System.out.println("LevelTrial,"+profile+","+count+","+sizes.size()+","+round+","+workers+","+i
                        +","+levels.get(i).players.size()+","+totals[i]+","+maxima[i]);
        } finally { levels.forEach(level->level.loop.close()); }
        return frames;
    }
}
