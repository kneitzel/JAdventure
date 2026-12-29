package org.jadv.server;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jadv.server.simulation.BehaviorTest;
import org.jadv.server.simulation.GameEvents;

import static de.jadventure.world.simulation.Events.*;
import static org.junit.jupiter.api.Assertions.*;

/** The non-cooperative extension must run only in a disposable JVM. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class BlockingProbe implements Behavior {
    /** Reports entry into the deliberately stuck handler. */
    private final CountDownLatch started;
    /** Isolate the fault to one deployment. */
    private final boolean hang;

    @Override public List<Reaction> onEvent(NpcContext context,Event event) {
        if (!hang) return List.of();
        started.countDown();
        for (;;) {
            java.util.concurrent.locks.LockSupport.park();
            Thread.interrupted();
        }
    }

    /**
     * Exercise an independent activation while the first callback ignores cancellation.
     * @param args no input
     * @throws Exception on test failure or interrupted execution
     */
    public static void main(String[] args) throws Exception {
        var gate=new CountDownLatch(1);
        var bad=new GameEvents();
        var good=new GameEvents();
        var actor=UUID.randomUUID();
        for (var events:List.of(bad,good)) {
            var type=events.approve(BlockingProbe.class,1,()->new BlockingProbe(gate,events==bad),Map.of(),Set.of(Named.class));
            events.initialize(BehaviorTest.address(),23,(id,action)->null);
            events.attach(actor,new GameEvents.Assignment("test",type,30,Map.of()));
            events.post(new Named("test:start"),Set.of(actor));
        }
        var result=java.util.concurrent.CompletableFuture.runAsync(bad::decide,Thread::startVirtualThread);
        assertTrue(gate.await(3,TimeUnit.SECONDS));
        good.decide();
        assertEquals(1,good.getTrace().snapshot().size());
        assertFalse(good.stalled());
        assertThrows(java.util.concurrent.ExecutionException.class,()->result.get(2,TimeUnit.SECONDS));
        assertTrue(bad.stalled());
        assertFalse(bad.enabled(actor,"test"));
        assertThrows(IllegalStateException.class,()->bad.begin(2,0));
    }
}
