// JADV-68 · P63
package org.jadv.server;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;

/** Concurrent loopback sign-ins against the packaged server while another player polls. */
public final class LoginProbe {
    /** Launcher only. */
    private LoginProbe() {}

    /** One independent browser form and socket per pair. */
    private static final int PAIRS=12;

    /**
     * @param args temporary loopback game address
     * @throws Exception on test failure
     */
    public static void main(String[] args) throws Exception {
        var address=URI.create(args[0]);
        if (!"127.0.0.1".equals(address.getHost())) throw new IllegalArgumentException("Loopback required");
        var web=URI.create("http://127.0.0.1:"+Integer.parseInt(System.getenv("JADV_WEB_PORT"))+"/");
        String secret=System.getenv("JADV_TEST_SECRET");
        var sockets=new ArrayList<AccountConnection>();
        var start=new CountDownLatch(1);
        var ready=new CountDownLatch(PAIRS*2);
        var results=new ArrayList<Future<String>>();
        var attempts=new ArrayList<java.util.concurrent.Callable<String>>();
        var finished=new java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE);
        try (var player=new AccountConnection(address); var browser=HttpClient.newHttpClient()) {
            player.send("hello");
            player.send("login","Visitor",secret,"","");
            var id=player.send("roster").roster().heroes().getFirst().id();
            player.send("enter",Roster.command("","",id).choose("paladin"));
            player.send("frame");
            try {
                for (int i=0;i<PAIRS;i++) {
                    var game=new AccountConnection(address);
                    sockets.add(game);
                    game.send("hello");
                    var form=browser.send(HttpRequest.newBuilder(web).timeout(java.time.Duration.ofSeconds(5)).GET().build(),BodyHandlers.discarding());
                    String cookie=form.headers().allValues("Set-Cookie").stream()
                            .filter(c->c.startsWith("jadv-form=")).findFirst().orElseThrow().split(";")[0];
                    var request=HttpRequest.newBuilder(web.resolve("/login")).timeout(java.time.Duration.ofSeconds(15))
                            .header("Cookie",cookie).header("Content-Type","application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString("csrf="+encode(cookie.substring(cookie.indexOf('=')+1))
                                    +"&login="+encode("Guide")+"&password="+encode(secret))).build();
                    attempts.add(()->{
                        ready.countDown();
                        start.await();
                        return game.send("login","Guide",secret,"","").operation();
                    });
                    attempts.add(()->{
                        ready.countDown();
                        start.await();
                        var response=browser.send(request,BodyHandlers.discarding());
                        if (response.statusCode()!=303 || response.headers().allValues("Set-Cookie").stream()
                                .noneMatch(c->c.startsWith("jadv-session="))) throw new AssertionError("Web login");
                        return "web";
                    });
                }
                try (var workers=new ProbeTasks(sockets.toArray(AccountConnection[]::new))) {
                    for (var attempt:attempts) results.add(workers.submit(()->{
                        var result=attempt.call();
                        finished.accumulateAndGet(System.nanoTime(),Math::max);
                        return result;
                    }));
                    if (!ready.await(10,java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("Login start timed out");
                    long first=player.send("frame").play().tick();
                    long begin=System.nanoTime(), longest=0, last=first;
                    start.countDown();
                    int samples=0;
                    long completed=0;
                    // The controlled stall is exercised in LoginTest. Fast HTTP responses
                    // may finish before the next tick, so observe progress independently.
                    while (completed==0 || samples<2 || last<=first) {
                        if (completed==0 && results.stream().allMatch(Future::isDone)) completed=finished.get();
                        if (System.nanoTime()-begin>30_000_000_000L) throw new AssertionError("Login deadline");
                        long before=System.nanoTime();
                        last=player.send("frame").play().tick();
                        longest=Math.max(longest,System.nanoTime()-before);
                        samples++;
                        if (completed==0 || samples<2 || last<=first) Thread.sleep(50);
                    }
                    long elapsed=completed-begin;
                    int owners=0, offers=0, browsers=0;
                    for (var result:results) {
                        switch (result.get()) {
                            case "account" -> owners++;
                            case "offer" -> offers++;
                            case "web" -> browsers++;
                            default -> throw new AssertionError("Unexpected response");
                        }
                    }
                    if (owners!=1 || offers!=PAIRS-1 || browsers!=PAIRS) throw new AssertionError("Control");
                    System.out.printf(Locale.ROOT,"24 logins %.1f ms, %d frames, max %.1f ms, %d ticks%n",
                            elapsed/1e6,samples,longest/1e6,last-first);
                }
            } finally {
                sockets.forEach(AccountConnection::close);
                results.forEach(f->f.cancel(true));
                start.countDown();
            }
        } finally {
            sockets.forEach(AccountConnection::close);
        }
    }

    /** @param field literal value
     * @return UTF-8 form component */
    private static String encode(String field) {
        return java.net.URLEncoder.encode(field,java.nio.charset.StandardCharsets.UTF_8);
    }
}
