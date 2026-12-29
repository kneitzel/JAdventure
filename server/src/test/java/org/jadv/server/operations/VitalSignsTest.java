package org.jadv.server.operations;

import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jadv.server.cluster.LeaseClock;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.simulation.LevelLoop;
import org.jadv.server.simulation.SimulationWorkers;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The probe must still answer while a worker is stalled inside application code. */
@Tag("JADV-154")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class VitalSignsTest {
    /** Read one bounded local response.
     * @param service local observer
     * @return all public lines
     * @throws Exception on slow or missing response */
    private static String probe(VitalSigns service) throws Exception {
        try (var socket=new Socket("127.0.0.1",service.port())) {
            socket.setSoTimeout(1000);
            return new String(socket.getInputStream().readNBytes(2048),StandardCharsets.US_ASCII);
        }
    }

    /** Hold one turn and keep another live, then lose only the report.
     * @throws Exception on an unreachable probe or a missing completion */
    @Test void blocked() throws Exception {
        var clock=new LeaseClock(System::nanoTime,System::currentTimeMillis);
        assertTrue(clock.confirm(clock.sample()));
        clock.reported(clock.sample());
        var first=new LevelLoop(System::nanoTime);
        var other=new LevelLoop(System::nanoTime);
        var roles=Set.of(ServerSettings.Role.LOGIN,ServerSettings.Role.SIMULATION);
        var held=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        try (var service=new VitalSigns(0);var workers=new SimulationWorkers(2,4)) {
            service.watch(new VitalSigns.Signal(roles,clock,first,()->true));
            service.watch(new VitalSigns.Signal(roles,clock,other,()->true));
            try {
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                String status="";
                while (System.nanoTime()<until) {
                    first.wake(workers.getTurns(),input->{
                        held.countDown();
                        try { release.await(8,TimeUnit.SECONDS); }
                        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    });
                    other.wake(workers.getTurns(),Runnable::run);
                    status=probe(service);
                    if (status.contains("WORK=STALLED") && status.contains("LOGIN=READY PLAYERS=OFF WORK=MOVING")) break;
                    Thread.sleep(5);
                }
                assertEquals(0,held.getCount());
                assertTrue(status.startsWith("ALIVE\n"),status);
                assertTrue(status.contains("LOGIN=CLOSED PLAYERS=OFF WORK=STALLED"),status);
                assertTrue(status.contains("LOGIN=READY PLAYERS=OFF WORK=MOVING"),status);
                assertTrue(other.observe().completed()>1);
                assertTrue(new VitalSigns.Signal(roles,clock,other,()->false).state().contains("LEASED LOGIN=CLOSED"));
                clock.exclude();
                assertTrue(clock.valid());
                assertTrue(new VitalSigns.Signal(roles,clock,other,()->true).state().contains("LEASED LOGIN=CLOSED"));
            } finally { release.countDown(); }
        }
    }

    /** A quiet turn advances deadlines. A missing observer has an independent timeout. */
    @Test void quiet() {
        var progress=new LevelLoop.Progress(90,4,true);
        assertEquals(LevelLoop.Work.IDLE,progress.state(89));
        assertEquals(LevelLoop.Work.DUE,progress.state(90));
        assertEquals(LevelLoop.Work.STALLED,progress.state(90+10*LevelLoop.PERIOD));
        var observation=new VitalSigns.Snapshot(0,0,"IDLE");
        assertEquals("0\nIDLE",observation.read(999_999_999,999));
        assertEquals("UNKNOWN\n",observation.read(1_000_000_000,999));
        assertEquals("UNKNOWN\n",observation.read(500,1000));
    }
}
