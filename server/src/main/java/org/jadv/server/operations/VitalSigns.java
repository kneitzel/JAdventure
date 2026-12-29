package org.jadv.server.operations;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jadv.server.cluster.LeaseClock;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.simulation.LevelLoop;

/** Minimal local state, independent of the web service, registry, session and simulation workers. */
public final class VitalSigns implements AutoCloseable {
    /** One loopback listener with a bounded backlog. */
    private final ServerSocket socket;
    /** Never queue successive samples. */
    private final java.util.concurrent.ScheduledExecutorService reader=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    /** At most ten configured routes, public first. */
    private final java.util.List<Signal> probes=new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Last coherent observation, without characters, addresses, identities or detailed diagnostics. */
    private volatile Snapshot latest;

    /** Immutable inputs with no reference to a database operation.
     * @param roles local process functions
     * @param clock separate report and lease deadlines
     * @param loop one activation
     * @param available volatile storage and shutdown checks */
    public record Signal(Set<ServerSettings.Role> roles,LeaseClock clock,LevelLoop loop,java.util.function.BooleanSupplier available) {
        /** Capture one availability line without calling the worker.
         * @return role eligibility and independent progress */
        public String state() {
            var state=loop.observe().state();
            boolean valid=clock.valid();
            boolean fresh=clock.accepting();
            boolean eligible=fresh && state!=LevelLoop.Work.STALLED && available.getAsBoolean();
            return "SIMULATION="+(valid?"LEASED":"STOPPED")+" LOGIN="+availability(ServerSettings.Role.LOGIN,eligible)
                    +" PLAYERS="+availability(ServerSettings.Role.PLAYERS,eligible)+" WORK="+state
                    +" REPORT="+(fresh?"CURRENT":"UNKNOWN");
        }

        /** Distinguish an unassigned role from temporary unavailability.
         * @param role configured service
         * @param eligible whether admission may proceed
         * @return role state */
        private String availability(ServerSettings.Role role,boolean eligible) {
            return !roles.contains(role)?"OFF":eligible?"READY":"CLOSED";
        }
    }

    /** A suspended observer cannot keep an earlier readiness indication alive.
     * @param nanos start of collection
     * @param wall observation time for the caller
     * @param text one line per activation */
    record Snapshot(long nanos,long wall,String text) {
        /** Expire reports after one second on either clock.
         * @param now current monotonic time
         * @param millis current UTC milliseconds
         * @return fresh observation or explicit absence */
        String read(long now,long millis) {
            return now-nanos<0 || now-nanos>=TimeUnit.SECONDS.toNanos(1) || millis<wall || millis-wall>=1000
                    ?"UNKNOWN\n":wall+"\n"+text;
        }
    }

    /** Bind only the local IPv4 loopback interface.
     * @param port requested port, zero to allocate locally
     * @throws IOException if the local endpoint is unavailable */
    public VitalSigns(int port) throws IOException {
        socket=new ServerSocket(port,8,java.net.InetAddress.getByName("127.0.0.1"));
        reader.scheduleWithFixedDelay(this::sample,0,100,TimeUnit.MILLISECONDS);
        Thread.ofVirtual().name("local-status").start(this::serve);
    }

    /** Report the actual bound port.
     * @return local TCP port */
    public int port() { return socket.getLocalPort(); }

    /** Register once at publication.
     * @param signal independent probe */
    public void watch(Signal signal) { probes.add(signal); }

    /** Forget a retired instance before another can replace it.
     * @param signal original activation */
    public void withdraw(Signal signal) { probes.remove(signal); }

    /** Sample from a dedicated thread, including during a blocked turn. */
    private void sample() {
        long now=System.nanoTime(),wall=System.currentTimeMillis();
        var text=new StringBuilder();
        for (var probe:probes) text.append(probe.state()).append('\n');
        latest=new Snapshot(now,wall,text.isEmpty()?"WAITING\n":text.toString());
    }

    /** Send a single bounded reply on connect. No caller input, HTTP headers or worker queues. */
    private void serve() {
        while (!socket.isClosed()) {
            try (var client=socket.accept()) {
                var value=latest;
                String status=value==null?"UNKNOWN\n":value.read(System.nanoTime(),System.currentTimeMillis());
                client.getOutputStream().write(("ALIVE\n"+status).getBytes(StandardCharsets.US_ASCII));
            } catch (IOException disconnected) { /* Local caller closed or service stopped. */ }
        }
    }

    @Override public void close() {
        reader.shutdownNow();
        try { socket.close(); }
        catch (IOException failure) { System.err.println("Zustandsabfrage nicht geschlossen."); }
    }
}
