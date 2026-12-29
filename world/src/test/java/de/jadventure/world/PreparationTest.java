package de.jadventure.world;

import de.jadventure.world.movement.Preparation.Version;
import de.jadventure.world.movement.Preparation.Work;
import de.jadventure.world.movement.Preparation;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The only crossing between the trial workers and the writer consists of immutable values. */
@Tag("JADV-153")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class PreparationTest {
    /** First admission, open gate. */
    private final Preparation first=Preparation.create(new Version(1,2,3,4,5,6,0));
    /** Second admission. */
    private final Preparation second=Preparation.create(new Version(1,2,3,5,5,6,0));

    /** Ensure every job and scope reproduces the serial result.
     * @throws Exception on interrupted execution */
    @Test void order() throws Exception {
        var wave=List.of(first,second);
        for (var mode:Partitions.Mode.values()) try (var pool=new Partitions(mode,2)) {
            for (var work:Work.values()) {
                var expected=wave.stream().map(input->input.calculate(work)).toList();
                var both=new CountDownLatch(mode==Partitions.Mode.SERIAL?0:2);
                var ready=new CountDownLatch(mode==Partitions.Mode.SERIAL?0:1);
                var actual=pool.apply(wave,input->{
                    both.countDown();
                    await(both);
                    if (input==first) await(ready);
                    var answer=input.calculate(work);
                    if (input==second) ready.countDown();
                    return answer;
                },System.nanoTime()+TimeUnit.SECONDS.toNanos(5));
                assertEquals(expected,actual);
            }
            if (mode!=Partitions.Mode.SERIAL) assertEquals("2,0,0",pool.counters());
        }
    }

    /** Never block indefinitely in a failed scheduling test.
     * @param signal test barrier */
    private static void await(CountDownLatch signal) {
        try { assertTrue(signal.await(3,TimeUnit.SECONDS)); }
        catch (InterruptedException stopped) { throw new AssertionError(stopped); }
    }

    /** A shut door removes a candidate and changes the route before adoption. */
    @Test void revisions() {
        var closed=Preparation.create(new Version(1,2,3,4,5,6,1));
        for (var work:List.of(Work.SIGHT,Work.ROUTE)) {
            var old=first.calculate(work);
            assertNotEquals(old.result(),closed.calculate(work).result());
            assertEquals(closed.calculate(work),closed.resolve(work,old));
        }
        var packet=first.calculate(Work.ENCODE);
        for (var stamp:List.of(new Version(2,2,3,4,5,6,0),new Version(1,3,3,4,5,6,0),
                new Version(1,2,4,4,5,6,0),second.version(),new Version(1,2,3,4,6,6,0),new Version(1,2,3,4,5,7,0))) {
            var current=Preparation.create(stamp);
            assertSame(packet,first.resolve(Work.ENCODE,packet));
            assertEquals(current.calculate(Work.ENCODE),current.resolve(Work.ENCODE,packet));
        }
        assertEquals(first.calculate(Work.INPUT),first.resolve(Work.INPUT,packet));
    }

    /** Two stalled partitions cannot occupy the writer or create more queued work.
     * @throws Exception on interrupted execution */
    @Test void overdue() throws Exception {
        var blocked=new CountDownLatch(1);
        var cancelled=new CountDownLatch(2);
        var writer=Thread.currentThread();
        var wave=List.of(first,second);
        var expected=wave.stream().map(input->input.calculate(Work.ROUTE)).toList();
        try (var pool=new Partitions(Partitions.Mode.VIRTUAL,2)) {
            try {
                assertEquals(expected,pool.apply(wave,input->{
                    if (Thread.currentThread()!=writer) {
                        try { assertFalse(blocked.await(3,TimeUnit.SECONDS)); }
                        catch (InterruptedException stopped) {
                            cancelled.countDown();
                            await(blocked);
                        }
                    }
                    return input.calculate(Work.ROUTE);
                },System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(400)));
                await(cancelled);
                assertEquals(expected,pool.apply(wave,input->input.calculate(Work.ROUTE),
                        System.nanoTime()+TimeUnit.SECONDS.toNanos(1)));
                assertEquals("2,2,4",pool.counters());
            } finally { blocked.countDown(); }
        }
    }

    /** A failed preparation must not lose the accepted intention.
     * @throws Exception on interrupted execution */
    @Test void failure() throws Exception {
        var failOnce=new AtomicBoolean(true);
        try (var pool=new Partitions(Partitions.Mode.PLATFORM,1)) {
            assertEquals(List.of(first.calculate(Work.INPUT)),pool.apply(List.of(first),input->{
                if (failOnce.getAndSet(false)) throw new IllegalStateException();
                return input.calculate(Work.INPUT);
            },System.nanoTime()+TimeUnit.SECONDS.toNanos(2)));
            assertEquals("1,0,1",pool.counters());
            assertThrows(AssertionError.class,()->pool.apply(List.of(first),input->{
                throw new AssertionError("Worker failure");
            },System.nanoTime()+TimeUnit.SECONDS.toNanos(2)));
            assertEquals("1,0,1",pool.counters());
        }
    }
}
