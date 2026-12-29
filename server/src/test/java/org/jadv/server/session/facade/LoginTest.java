// JADV-68 · P63
package org.jadv.server.session.facade;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Hold real sign-ins between the first read and password verification. */
@Tag("JADV-68")
@Timeout(30)
final class LoginTest {
    /** Temporary two-connection store. */
    private Database db;
    /** Shared web and game authority. */
    private Sessions sessions;
    /** Current operator token. */
    private String admin;
    /** Player under test. */
    private UUID player;
    /** Number of active checks needed for this scenario. */
    private volatile CountDownLatch arrived;
    /** Held until the competing change has completed. */
    private final CountDownLatch resume=new CountDownLatch(1);
    /** Total visits to the password check after setup. */
    private final AtomicInteger visits=new AtomicInteger();

    /** Created by JUnit. */
    LoginTest() {}

    /** @param temp disposable database directory */
    @BeforeEach
    void prepare(@TempDir Path temp) {
        db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("test").toString(),
                "JADV_DB_POOL_SIZE","2"));
        db.initialize();
        db.retain();
        var accounts=new Accounts(db,this::pause);
        accounts.create("root","root-test-password",false,true,false);
        player=accounts.create("player","user-test-password",false,false,true).id();
        sessions=new Sessions(accounts);
        admin=sessions.login("root","root-test-password",true).token();
    }

    /** Release the temporary pool. */
    @AfterEach void close() { db.release(); }

    /** Barrier immediately before the unmodified password algorithm. */
    private void pause() {
        if (arrived==null) return;
        visits.incrementAndGet();
        arrived.countDown();
        try {
            if (!resume.await(20,TimeUnit.SECONDS)) throw new AssertionError("Blocked verification");
        } catch (InterruptedException stopped) {
            throw new AssertionError(stopped);
        }
    }

    /**
     * @throws Exception on unexpected task failure
     */
    @Test void boundedWithoutBlockingPlay() throws Exception {
        arrived=new CountDownLatch(4);
        try (var workers=new ProbeTasks()) {
            var results=new ArrayList<Future<Sessions.Access>>();
            try {
                for (int i=0;i<8;i++) {
                    boolean web=i%2==0;
                    results.add(workers.submit(()->sessions.login("player","user-test-password",web)));
                }
                assertTrue(arrived.await(5,TimeUnit.SECONDS));
                for (int i=0;i<2;i++)
                    workers.submit(()->{ sessions.update(); return null; }).get(2,TimeUnit.SECONDS);
                assertTrue(results.stream().noneMatch(Future::isDone));
                var report=sessions.report(admin);
                assertTrue(report.contains("Schritte 2 >50ms"));
                assertTrue(report.contains("Pool 0 frei"));
                assertTrue(report.contains("Anmeldungen 4 Maximum 4"));
                assertEquals(4,visits.get());
                var interrupted=workers.submit(()->{
                    Thread.currentThread().interrupt();
                    assertThrows(IllegalStateException.class,()->sessions.login("player","user-test-password",false));
                    return Thread.interrupted();
                });
                assertTrue(interrupted.get(2,TimeUnit.SECONDS));
            } finally { resume.countDown(); }
            int offers=0;
            for (var access:results) if (workers.read(access).offer()) offers++;
            assertEquals(3,offers);
            assertEquals(1,sessions.list(admin).stream().filter(v->!v.web()).count());
            assertEquals(4,sessions.list(admin).stream().filter(v->v.web() && player.equals(v.user())).count());
            assertThrows(IllegalArgumentException.class,()->sessions.login("player","wrong",true));
            assertTrue(sessions.report(admin).contains("Anmeldungen 0 Maximum 4 Wartende 0"));
        }
    }

    /**
     * @param change administrative or self-service change
     * @param expected rejection after the change
     * @throws Exception on unexpected task failure
     */
    private void race(Runnable change,Class<? extends RuntimeException> expected) throws Exception {
        arrived=new CountDownLatch(2);
        try (var workers=new ProbeTasks()) {
            var web=workers.submit(()->sessions.login("player","user-test-password",true));
            var game=workers.submit(()->sessions.login("player","user-test-password",false));
            try {
                assertTrue(arrived.await(5,TimeUnit.SECONDS));
                workers.read(workers.submit(()->{ change.run(); return null; }));
            } finally { resume.countDown(); }
            for (var result:java.util.List.of(web,game)) {
                assertInstanceOf(expected,assertThrows(ExecutionException.class,()->workers.read(result)).getCause());
            }
        }
    }

    /** @throws Exception on unexpected task failure */
    @Test void changedPassword() throws Exception {
        var current=sessions.login("player","user-test-password",true).token();
        race(()->sessions.password(current,true,"user-test-password","changed-password"),IllegalArgumentException.class);
        assertFalse(sessions.login("player","changed-password",false).offer());
    }

    /** @throws Exception on unexpected task failure */
    @Test void reset() throws Exception {
        race(()->sessions.reset(admin,player),IllegalArgumentException.class);
    }

    /** @throws Exception on unexpected task failure */
    @Test void disabled() throws Exception {
        race(()->sessions.flags(admin,player,false,false,false),IllegalArgumentException.class);
    }

    /** @throws Exception on unexpected task failure */
    @Test void shutdown() throws Exception {
        race(()->sessions.drain(admin,true),SecurityException.class);
        assertThrows(SecurityException.class,()->sessions.login("player","user-test-password",true));
    }

    /** @throws Exception on unexpected task failure */
    @Test void boundedQueueAndTimeout() throws Exception {
        arrived=new CountDownLatch(4);
        try (var workers=new ProbeTasks()) {
            var active=new ArrayList<Future<Sessions.Access>>();
            var waiting=new ArrayList<Future<Sessions.Access>>();
            try {
                for (int i=0;i<4;i++) active.add(workers.submit(()->sessions.login("player","user-test-password",true)));
                assertTrue(arrived.await(5,TimeUnit.SECONDS));
                long begin=System.nanoTime();
                for (int i=0;i<124;i++) waiting.add(workers.submit(()->sessions.login("player","unused",false)));
                while (!sessions.report(admin).contains("Anmeldungen 4 Maximum 4 Wartende 124")) {
                    assertTrue(System.nanoTime()-begin<TimeUnit.SECONDS.toNanos(3),"queue did not fill");
                    Thread.sleep(10);
                }
                var excess=workers.submit(()->sessions.login("player","unused",true));
                assertInstanceOf(IllegalStateException.class,
                        assertThrows(ExecutionException.class,()->excess.get(1,TimeUnit.SECONDS)).getCause());
                for (var entry:waiting) {
                    assertInstanceOf(IllegalStateException.class,assertThrows(ExecutionException.class,()->workers.read(entry)).getCause());
                }
                assertTrue(System.nanoTime()-begin>=TimeUnit.SECONDS.toNanos(5));
                assertEquals(4,visits.get());
            } finally { resume.countDown(); }
            for (var check:active) assertFalse(workers.read(check).offer());
            assertFalse(sessions.login("player","user-test-password",false).offer());
        }
    }

    /** @throws Exception on unexpected task failure */
    @Test void changedRole() throws Exception {
        arrived=new CountDownLatch(1);
        try (var workers=new ProbeTasks()) {
            var game=workers.submit(()->sessions.login("player","user-test-password",false));
            try {
                assertTrue(arrived.await(5,TimeUnit.SECONDS));
                workers.submit(()->{ sessions.flags(admin,player,true,false,false); return null; }).get(2,TimeUnit.SECONDS);
            } finally { resume.countDown(); }
            assertFalse(sessions.user(workers.read(game).token(),false).wizard());
        }
    }
}
