package de.jadventure.facade.account;

import de.jadventure.application.account.AccountWorld;
import de.jadventure.application.account.BootstrapSecret;
import de.jadventure.application.account.LocalAccounts;
import de.jadventure.application.world.Store;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import io.quarkus.runtime.ShutdownEvent;
import io.vertx.core.Vertx;
import io.vertx.ext.web.Router;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise browser session and operation deadlines through the ordinary account worker.
 *
 * <p>Separate a write that is still queued from one that has already started. Expired attachment cannot reset the
 * original deadline or reverse a durable in-flight result.</p>
 */
class AccountBrowserTest {
    /** Isolated synthetic register and initial administrator input. */
    @TempDir
    Path directory;
    /** Browser's hidden form key. */
    private static final Pattern FORM_KEY = Pattern.compile("name=csrf value=([A-Za-z0-9_-]+)");
    /** Synthetic credentials for the disposable server. */
    private static final String PASSWORD = "Local-test-only-P231";

    /** A storage read can advance the clock but cannot extend either original deadline. */
    @Test
    @Tag("JADV-246/B")
    void preservesOriginalDeadlinesWhenCheckingAttachmentAfterStorage() {
        Instant before = Instant.parse("2026-12-30T01:00:00Z");
        Instant resumeEnd = before.plusSeconds(2);
        Instant offerEnd = before.plusSeconds(4);

        assertTrue(AccountSocket.takeoverValid(offerEnd, resumeEnd, false, before));
        assertFalse(AccountSocket.takeoverValid(offerEnd, resumeEnd, false, resumeEnd));
        assertTrue(AccountSocket.takeoverValid(offerEnd, null, true, resumeEnd));
        assertFalse(AccountSocket.takeoverValid(offerEnd, null, true, offerEnd));
        assertFalse(AccountSocket.takeoverValid(offerEnd, null, false, before));
        assertFalse(AccountSocket.valid(resumeEnd, resumeEnd));
    }

    /**
     * Let an atomic write finish after its response expires, and skip the expired request waiting behind it.
     * @throws Exception if the test endpoint or controlled local store does not complete
     */
    @Test
    @Tag("JADV-226")
    @Tag("JADV-226/E")
    void expiresQueuedBrowserWritesWithoutReversingAnInFlightCommit() throws Exception {
        Path bootstrap = directory.resolve("bootstrap");
        BootstrapSecret.create(bootstrap, PASSWORD);
        var store = new DelayedStore(new JsonAttributeStore(directory));
        var accounts = new LocalAccounts(store, new de.jadventure.application.world.Persistence(store));
        var world = new AccountWorld(null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        var socket = new AccountSocket(true, false, Optional.of(directory.toString()), "json",
                Optional.of(bootstrap.toString()), accounts, world);
        var vertx = Vertx.vertx();
        try {
            var router = Router.router(vertx);
            socket.route(router);
            var listener = vertx.createHttpServer().requestHandler(router).listen(0, "127.0.0.1")
                    .toCompletionStage().toCompletableFuture().get(6, TimeUnit.SECONDS);
            String origin = "http://127.0.0.1:" + listener.actualPort();
            URI account = URI.create(origin + "/account");
            try (var browser = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                    .proxy(HttpClient.Builder.NO_PROXY).cookieHandler(new CookieManager()).build()) {
                var form = browser.send(HttpRequest.newBuilder(account).timeout(Duration.ofSeconds(6)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                var key = FORM_KEY.matcher(form.body());
                assertTrue(key.find());
                var first = browser.sendAsync(registration(account, origin, key.group(1), "first"),
                        HttpResponse.BodyHandlers.ofString());
                assertTrue(store.started.await(5, TimeUnit.SECONDS));
                var queued = browser.sendAsync(registration(account, origin, key.group(1), "queued"),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals("ACCOUNT_REQUEST_TIMEOUT", first.get(7, TimeUnit.SECONDS).body());
                assertEquals("ACCOUNT_REQUEST_TIMEOUT", queued.get(7, TimeUnit.SECONDS).body());
            }
            store.finish.countDown();
            drainWorker(socket);
            drainPasswordWorkers(socket);
            drainWorker(socket);
            assertNotNull(accounts.verify("first", PASSWORD));
            assertNull(accounts.verify("queued", PASSWORD));
            socket.stop(new ShutdownEvent());
            assertFalse(socket.submit(() -> { }));
            assertFalse(socket.password(() -> { }));
        } finally {
            store.finish.countDown();
            socket.stop(new ShutdownEvent());
            vertx.close().toCompletionStage().toCompletableFuture().get(6, TimeUnit.SECONDS);
        }
    }

    /**
     * Wait for serial tasks queued before the marker to finish.
     * @param socket active account runtime
     * @throws InterruptedException if waiting for the marker is interrupted
     */
    private static void drainWorker(AccountSocket socket) throws InterruptedException {
        var marker = new CountDownLatch(1);
        assertTrue(socket.submit(marker::countDown));
        assertTrue(marker.await(5, TimeUnit.SECONDS));
    }

    /**
     * Occupy both credential workers so that any earlier preparation has returned.
     * @param socket active account runtime
     * @throws InterruptedException if waiting for the workers is interrupted
     */
    private static void drainPasswordWorkers(AccountSocket socket) throws InterruptedException {
        var started = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        Runnable marker = () -> {
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        };
        try {
            assertTrue(socket.password(marker));
            assertTrue(socket.password(marker));
            assertTrue(started.await(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    /**
     * Submit the actual browser form through its generated key and matching origin.
     * @param account bound browser route
     * @param origin matching origin for the form
     * @param key delivered form token
     * @param login synthetic login selected for this request
     * @return encoded browser request
     */
    private static HttpRequest registration(URI account, String origin, String key, String login) {
        return HttpRequest.newBuilder(account).timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Origin", origin)
                .POST(HttpRequest.BodyPublishers.ofString("action=register&csrf=" + key
                        + "&login=" + login + "&password=" + PASSWORD)).build();
    }

    /** Controlled delay at the start of the first ordinary write after bootstrap. */
    private static final class DelayedStore implements Store {
        /** Store providing ordinary persistence and read behavior. */
        private final Store disk;
        /** Marks the first post-bootstrap write as started. */
        private final CountDownLatch started = new CountDownLatch(1);
        /** Lets the first write commit after both browser responses time out. */
        private final CountDownLatch finish = new CountDownLatch(1);
        /** Serial count including bootstrap. */
        private int writes;

        /**
         * Wrap the real isolated store.
         * @param disk ordinary store
         */
        private DelayedStore(Store disk) {
            this.disk = disk;
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            if (++writes == 2) {
                started.countDown();
                try {
                    if (!finish.await(12, TimeUnit.SECONDS)) {
                        throw new IOException("Controlled write was never released");
                    }
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Controlled write interrupted", stopped);
                }
            }
            disk.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            return disk.load(id);
        }
    }
}
