package org.jadv.server;

import java.io.IOException;
import java.sql.SQLException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** One fixed or automatically placed simulation, from provisional ownership through the final fenced checkpoint. */
@lombok.extern.jbosslog.JBossLog
final class ClusterNode implements AutoCloseable,Placement {
    /** Common booking store. */
    private final Database target;
    /** Public zone or additional simulation route without a public listener. */
    private final String zone;
    /** Shutdown must also drain workers created before a failed publication. */
    private boolean started;
    /** Other local activations share profiles but keep their own writers and lifetimes. */
    private final java.util.List<ClusterNode> residents=new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Local players and simulation. */
    private final Sessions sessions;
    /** Deployment, including approved peer endpoints. */
    private final NodeSettings nodes;
    /** Independent registration database. */
    private final Registry registry;
    /** Pinned internal credentials. */
    private final PeerKeys keys;
    /** Ephemeral communication between public owners. */
    final LiveFeed feed;
    /** No game executor can postpone the local cutoff. */
    private final java.util.concurrent.ScheduledExecutorService monitor=Executors.newScheduledThreadPool(4);
    /** Pauses consume the same safety allowance as slow calls. */
    private final LeaseClock clock=new LeaseClock(System::nanoTime,System::currentTimeMillis);
    /** Published only after a successful reservation. */
    private Registry.Owner owner;
    /** Bound content target for the local metrics. */
    private AreaStore measured;

    /** Present only the approved target name and aggregate metrics.
     * @return content database observations */
    String targets() {
        return measured==null?"Datenbankziel unbekannt\n":
                "Inhalte "+measured.mapping().store().key()+"\n"+measured.db().report();
    }

    /** Local authority for this instance's physical content row. */
    private ZoneFence content;
    /** Listener opened before reporting readiness. */
    private PlacementServer listener;
    /** A waiting boot owns no zone row but still excludes offline administration. */
    private Database.Standby waiting;
    /** One independent reader per JVM. */
    private VitalSigns signs;
    /** One published clock per clustered instance. */
    private LevelLoop loop;
    /** Stable handle for registration and removal, including the readiness callback. */
    private VitalSigns.Signal status;
    /** A resident loader must never delay lease renewals. */
    private final java.util.concurrent.ScheduledExecutorService loader=Executors.newSingleThreadScheduledExecutor();
    /** Synchronizes only installation and shutdown of a newly built resident. */
    private final Object installation=new Object();
    /** Prevent a late availability report during shutdown. */
    private volatile boolean draining;
    /** A preinstalled timer cannot advance the instance during publication. */
    private volatile boolean running;
    /** Fixed additional routes to reload only after an administrator reopens them. */
    private final java.util.Set<String> retired=new java.util.HashSet<>();

    /** Install fixed routes offline or check all identities without reserving or opening ports.
     * @param target common booking database
     * @param install explicit migration
     * @throws IllegalStateException on inconsistent deployment */
    static void prepare(Database target,boolean install) {
        var settings=target.settings;
        var nodes=NodeSettings.read(settings);
        new PeerKeys(nodes,settings.values);
        try (var registry=new Registry(target,nodes)) {
            if (install) registry.install(target);
            else {
                var routes=registry.assignments(target);
                target.control(c->{ c.setReadOnly(true); ZoneFence.verify(c,routes); return null; });
                selected(registry,routes.get(nodes.self().zone()));
            }
        } catch (SQLException failure) { throw unavailable(); }
    }

    /** Verify only the assigned area. A remote data outage must not prevent a local restart.
     * @param registry trusted directory
     * @param id local instance
     * @return existing checked area
     * @throws SQLException on missing data, changed deployment or unsupported content */
    private static AreaStore selected(Registry registry,java.util.UUID id) throws SQLException {
        var area=registry.area(registry.mapping(id));
        area.db().control(c->{ c.setReadOnly(true); return area.read(c); });
        registry.targets.game(Targets.DatabaseId.DB1).control(c->{
            c.setReadOnly(true);
            try (var q=c.prepareStatement("SELECT 1 FROM zone_store.writer WHERE instance=? AND revision=? AND zone=?")) {
                q.setObject(1,id);
                q.setLong(2,area.mapping().revision());
                q.setString(3,area.mapping().zone());
                try (var r=q.executeQuery()) { if (!r.next()) throw Registry.stale(); }
            }
            return null;
        });
        return area;
    }

    /** Create the launch coordinator before obtaining authority.
     * @param target booking store
     * @param sessions local service */
    ClusterNode(Database target,Sessions sessions) {
        this.target=target;
        this.sessions=sessions;
        nodes=NodeSettings.read(target.settings);
        keys=new PeerKeys(nodes,target.settings.values);
        feed=new LiveFeed(this,keys,nodes);
        registry=new Registry(target,nodes);
        zone=nodes.self().zone();
    }

    /** Share approved profiles with a separately fenced simulation on the same host.
     * @param host primary process
     * @param route registered simulation-only instance */
    private ClusterNode(ClusterNode host,String route) {
        zone=route;
        nodes=host.nodes;
        keys=host.keys;
        feed=new LiveFeed(this,keys,nodes);
        registry=host.registry;
        target=host.target.scope();
        sessions=new Sessions(new Accounts(target));
    }

    /** Distinguish the primary public route from auxiliary instances.
     * @return whether the process listener belongs to this activation */
    boolean primary() { return zone.equals(nodes.self().zone()); }

    /** Load each additional instance independently. A failed store never supplies a fallback. */
    private void startResidents() {
        for (var entry:nodes.routes().entrySet()) {
            if (!entry.getValue().equals(nodes.self()) || entry.getKey().equals(zone)
                    || nodes.automatic().contains(entry.getKey())) continue;
            if (residents.stream().anyMatch(node->node.zone.equals(entry.getKey()))) continue;
            var extra=new ClusterNode(this,entry.getKey());
            try {
                extra.load();
                extra.startResident(sessions);
                residents.add(extra);
                retired.remove(extra.zone);
                signs.watch(extra.status);
            } catch (RuntimeException unavailable) {
                extra.close();
                System.err.println("Zusatzinstanz nicht verfügbar · "+entry.getKey());
            }
        }
    }

    /** Start a fenced resident with the host's shared worker budget.
     * @param host primary service
     * @throws IllegalStateException on failed publication */
    private void startResident(Sessions host) {
        sessions.start(host);
        started=true;
        publish();
    }

    /** Open the private and diagnostic listeners before placing an offer.
     * @return whether the primary uses an explicit replacement policy
     * @throws IllegalStateException on binding failure, unavailable maintenance protection or missing roles */
    boolean standby() {
        if (!nodes.automatic().contains(zone)) return false;
        if (!target.settings.roles.contains(ServerSettings.Role.LOGIN)) throw unavailable();
        try { waiting=registry.directory.standby(); }
        catch (SQLException failure) { throw unavailable(); }
        sessions.cluster=this;
        listen();
        return true;
    }

    /** Bind only this process's reviewed endpoints.
     * @throws IllegalStateException on binding failure */
    private void listen() {
        try {
            listener=new PlacementServer(nodes.self(),keys,this);
            signs=new VitalSigns(Integer.parseInt(target.settings.values.getOrDefault("JADV_STATUS_PORT","0")));
            System.out.println("Zustand · 127.0.0.1:"+signs.port());
        } catch (IOException failure) { throw unavailable(); }
    }

    /** The public listener must confirm the challenge inside this specific JVM. */
    private final java.util.concurrent.atomic.AtomicReference<String> challenge=new java.util.concurrent.atomic.AtomicReference<>();

    /** Match a single transport check before authentication, without opening a game session.
     * @param value opaque local nonce or null on an ordinary connection
     * @return whether the socket was opened by this process */
    boolean probing(String value) {
        var nonce=challenge.get();
        return nonce!=null && nonce.equals(value) && challenge.compareAndSet(nonce,null);
    }

    /** Require a local challenge match and wait for the public listener to close its probe normally.
     * @param node approved listener
     * @throws IOException on timeout or mismatched process */
    private void publicListener(NodeSettings.Node node) throws IOException {
        var nonce=java.util.UUID.randomUUID().toString();
        var client=java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(2)).build();
        boolean confirmed=false;
        challenge.set(nonce);
        try {
            var closed=new java.util.concurrent.CompletableFuture<Integer>();
            var opened=new java.util.concurrent.CompletableFuture<java.net.http.WebSocket>();
            var connecting=client.newWebSocketBuilder().header("X-JAdventure-Probe",nonce)
                    .buildAsync(node.game().resolve("/account"),new java.net.http.WebSocket.Listener(){
                        @Override public void onOpen(java.net.http.WebSocket channel) {
                            if (opened.complete(channel)) channel.request(1);
                            else channel.abort();
                        }
                        @Override public java.util.concurrent.CompletionStage<?> onClose(java.net.http.WebSocket channel,
                                int code,String reason) {
                            closed.complete(code);
                            return null;
                        }
                        @Override public void onError(java.net.http.WebSocket channel,Throwable failure) {
                            closed.completeExceptionally(failure);
                        }
                    });
            try {
                connecting.get(3,TimeUnit.SECONDS);
                if (closed.get(2,TimeUnit.SECONDS)!=1000 || challenge.get()!=null)
                    throw new IOException("Spieladresse nicht bestätigt.");
                confirmed=true;
            } finally {
                if (!confirmed) {
                    // Cover a handshake racing with timeout, both before and after the opening callback.
                    opened.cancel(false);
                    opened.thenAccept(java.net.http.WebSocket::abort);
                    connecting.cancel(true);
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("Prüfung unterbrochen.");
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
            throw new IOException("Spieladresse nicht erreichbar.");
        } finally {
            challenge.set(null);
            if (confirmed) client.shutdown();
            else client.shutdownNow();
        }
    }

    /** Check the advertised origins needed for this route before competing.
     * @param route intended instance
     * @throws IOException if a listener or pinned identity is unavailable */
    private void reachable(String route) throws IOException {
        var node=nodes.self();
        if (!AreaStore.Mapping.resident(route)) publicListener(node);
        try (var tls=(javax.net.ssl.SSLSocket)keys.context(node.id()).getSocketFactory().createSocket()) {
            tls.connect(new java.net.InetSocketAddress(node.internal().getHost(),node.internal().getPort()),1000);
            tls.setSoTimeout(2000);
            var parameters=tls.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(parameters);
            tls.startHandshake();
            keys.verify(node.id(),tls.getSession());
        }
    }

    /** Offer the primary once both listeners are reachable. A losing boot remains uninitialized.
     * @return whether the host has won and loaded the public zone
     * @throws IllegalStateException on lost maintenance protection or unsafe activation */
    boolean compete() {
        if (waiting==null || !waiting.valid()) throw unavailable();
        try {
            return compete(zone);
        } catch (SQLException | IOException unavailable) {
            if (owner!=null) throw unavailable();
            return false;
        }
    }

    /** Attempt the same resident on all approved hosts until one has acquired the route and the slot.
     * Keep all I/O out of the installation monitor and the heartbeat.
     */
    private void residents() {
        if (!accepting()) return;
        for (var extra:residents) {
            if (!nodes.automatic().contains(extra.zone)) continue;
            if (extra.clock.valid()) return;
            synchronized (installation) {
                if (draining) return;
                residents.remove(extra);
                signs.withdraw(extra.status);
            }
            try { extra.close(); }
            catch (RuntimeException failure) { System.err.println("Zusatzinstanz ohne bestätigten Abschluss."); }
        }
        for (String route:nodes.automatic().stream().sorted().toList()) {
            if (!AreaStore.Mapping.resident(route) || !accepting()) continue;
            try {
                if (compete(route)) return;
            } catch (SQLException | IOException | RuntimeException unavailable) {
                if (!draining) System.err.println("Platzierung zurückgestellt · "+route);
            }
        }
    }

    /** Check target access before reporting, then use a new conservative deadline for the actual claim.
     * @param route instance to offer
     * @throws IOException if a process listener cannot be reached
     * @return whether this boot won and loaded the instance
     * @throws SQLException on directory or storage failure
     * @throws IllegalStateException on lost maintenance protection or unsafe activation */
    private boolean compete(String route) throws SQLException,IOException {
        requireStart(route);
        var sampled=registry.sample();
        reachable(route);
        var area=selected(registry,registry.assignments(target).get(route));
        var offers=new Offers(registry);
        var load=route.equals(zone)?sessions.pressure(0,0,0,0):sessions.load();
        if (!route.equals(zone) && !accepting()) return false;
        offers.report(area,load,target.settings.gameplay.capacity(),sampled);
        var start=clock.sample();
        try (var guard=Maintenance.Startup.begin(target,route,nodes.self().id())) {
            return install(route,area,start,offers.tryStart(area.mapping()));
        }
    }

    /** Load a successful assignment while excluding an announcement before the booking grant.
     * @param route proposed assignment
     * @param area content target
     * @param start time before acquiring the start guard
     * @param claim elected owner or null if another process won
     * @return whether the local owner loaded the instance
     * @throws SQLException on failed storage access */
    private boolean install(String route,AreaStore area,LeaseClock.Sample start,Registry.Owner claim) throws SQLException {
        if (claim==null) return false;
        if (route.equals(zone)) {
            if (!waiting.valid()) throw unavailable();
            waiting.close();
            waiting=null;
            initialize(area,start,claim);
            return true;
        }
        var extra=new ClusterNode(this,route);
        boolean installed=false;
        try {
            extra.initialize(area,start,claim);
            extra.startResident(sessions);
            synchronized (installation) {
                if (!accepting()) throw Registry.stale();
                residents.add(extra);
                signs.watch(extra.status);
                installed=true;
            }
            return true;
        } finally { if (!installed) extra.close(); }
    }

    /** Check the shared barrier before publishing an offer or taking a reservation.
     * @param route proposed simulation
     * @throws SQLException when a stop bars this route or host */
    private void requireStart(String route) throws SQLException {
        target.control(c->{ Maintenance.permit(c,route,nodes.self().id()); return null; });
    }

    /** Retire an affected standby before attempting the next allocation.
     * @param plan booking barrier
     * @return whether the process must exit without loading */
    boolean excluded(Maintenance plan) { return plan.covers(zone,nodes.self().id()); }

    /** Retire additional instances independently and leave every failed checkpoint fenced.
     * @param plan confirmed deployment schedule
     * @param now UTC milliseconds
     * @return whether the primary and all affected residents have confirmed storage
     * @throws IllegalStateException on incomplete confirmation */
    boolean service(Maintenance plan,long now) {
        if (plan.plan()==null) {
            if (!retired.isEmpty()) startResidents();
            return false;
        }
        boolean host=excluded(plan);
        boolean confirmed=false;
        boolean failed=false;
        try { confirmed=sessions.service(plan,now); }
        catch (RuntimeException pending) { failed=true; }
        for (var extra:residents) {
            try {
                boolean stopped=extra.sessions.service(plan,now);
                if (host) {
                    confirmed&=stopped;
                    continue;
                }
                if (!stopped) continue;
                synchronized (installation) {
                    if (!residents.remove(extra)) continue;
                    signs.withdraw(extra.status);
                }
                if (!nodes.automatic().contains(extra.zone)) retired.add(extra.zone);
                extra.drain();
                extra.stopResident();
            } catch (RuntimeException pending) { failed=true; }
        }
        if (failed) throw new IllegalStateException("Wartungsstopp nicht bestätigt.");
        return confirmed;
    }

    /** Reserve the explicitly configured route.
     * @throws IllegalStateException on failed registration, binding or loading */
    void load() {
        try {
            requireStart(zone);
            var area=selected(registry,registry.assignments(target).get(zone));
            var start=clock.sample();
            try (var guard=Maintenance.Startup.begin(target,zone,nodes.self().id())) {
                initialize(area,start,registry.reserve(area.mapping()));
            }
            if (primary()) listen();
        } catch (SQLException failure) { throw unavailable(); }
    }

    /** Fence each mandatory target in order before reading game state. No simulation runs here.
     * @param area verified instance store
     * @param start instant before allocation
     * @param claim exclusive start reservation
     * @throws SQLException on lost authority or missing data */
    private void initialize(AreaStore area,LeaseClock.Sample start,Registry.Owner claim) throws SQLException {
        owner=claim;
        var fence=new ZoneFence(target,owner,clock,zone);
        clock.loading(start);
        fence.acquire(registry.predecessor(owner,Registry.Grant.BOOKING));
        registry.fenced(owner,Registry.Grant.BOOKING);
        measured=area;
        content=fence.content(area.db());
        content.acquire(registry.predecessor(owner,Registry.Grant.CONTENT));
        registry.fenced(owner,Registry.Grant.CONTENT);
        sessions.worlds.edition=area.load(content);
        target.fence=fence;
        sessions.cluster=this;
        sessions.groups.feed=feed;
        loop=sessions.worlds.load(area.mapping().destination().level().key()).loop();
        var roles=primary()?target.settings.roles:java.util.Set.of(ServerSettings.Role.SIMULATION);
        status=new VitalSigns.Signal(roles,clock,loop,sessions::admitting);
    }

    /** Make the simulation available only after all execution grants and complete initialization.
     * @throws IllegalStateException if any confirmation is late */
    void publish() {
        try {
            renew(true);
            var start=clock.sample();
            registry.ready(owner);
            var sampled=registry.sample();
            synchronized (sessions) {
                registry.report(owner,sessions.load(),sampled);
                if (!clock.valid() || !clock.recent(start)) throw Registry.stale();
                sessions.begin();
                clock.reported(start);
                running=true;
            }
            monitor.scheduleWithFixedDelay(this::heartbeat,250,250,TimeUnit.MILLISECONDS);
            monitor.scheduleWithFixedDelay(this::report,250,250,TimeUnit.MILLISECONDS);
            monitor.scheduleWithFixedDelay(this::probe,500,500,TimeUnit.MILLISECONDS);
            if (primary()) {
                monitor.scheduleWithFixedDelay(this::recover,1,1,TimeUnit.SECONDS);
                signs.watch(status);
                startResidents();
                if (nodes.automatic().stream().anyMatch(AreaStore.Mapping::resident))
                    loader.scheduleWithFixedDelay(this::residents,1,5,TimeUnit.SECONDS);
            }
        } catch (SQLException failure) { throw unavailable(); }
    }

    /** Enumerate configured routes without performing a registry query.
     * @return targets monitored for absent reports */
    java.util.Set<String> routes() { return nodes.routes().keySet(); }

    /** Reuse the same role and progress observations as the independent probe.
     * @return bounded readiness fields */
    String readiness() { return status.state(); }

    /** A recent directory update cannot hide a stalled local simulation.
     * @return whether the listener can start a new operation */
    boolean accepting() {
        return !draining && clock.accepting() && loop!=null && !loop.stalled() && sessions.available();
    }

    /** Wake all local activations from the hub's shared five-millisecond timer. */
    void pulse() {
        if (!running) return;
        sessions.pulse();
        for (var extra:residents) extra.sessions.pulse();
    }

    /** Leave unsafe or disputed arrivals visible for a later pass. */
    private void recover() {
        if (!accepting()) return;
        try {
            for (var pending:sessions.overdue()) {
                if (!accepting()) break;
                try { sessions.repatriate(pending); }
                catch (RuntimeException unresolved) { /* Another winner or no safe landing. Keep examining later trips. */ }
            }
        } catch (RuntimeException unavailable) { /* The independent probe enforces loss of the booking store. */ }
    }

    /** Renew separately. Only all three confirmations extend the local horizon.
     * @param first convert a live reservation into an execution right
     * @throws SQLException when any owner changed or the prior deadline elapsed */
    private void renew(boolean first) throws SQLException {
        var start=clock.sample();
        registry.renew(owner,first);
        verifyStores(true);
        registry.confirmed(owner,first);
        if (!clock.confirm(start)) throw Registry.stale();
    }

    /** Exclude uncertain admissions and stop on definitive loss of authority.
     * @param failure renewal or report failure */
    private void rejected(SQLException failure) {
        clock.exclude();
        if ("JA207".equals(failure.getSQLState())) clock.stop();
    }

    /** An unavailable registry stops admission. A definitive rejection also stops execution. */
    private synchronized void heartbeat() {
        if (draining || !clock.valid()) return;
        try {
            if (clock.renew()) renew(false);
        } catch (SQLException failure) { rejected(failure); }
        catch (RuntimeException failure) { clock.stop(); }
    }

    /** A slow session monitor must not starve the independent renewal task. */
    private void report() {
        if (draining || !clock.valid() || !clock.report()) return;
        try {
            var start=clock.sample();
            var sampled=registry.sample();
            var load=sessions.load();
            synchronized (this) {
                if (draining || !clock.valid()) return;
                if (loop.stalled() || !clock.recent(start)) {
                    clock.exclude();
                    return;
                }
                registry.report(owner,load,sampled);
                clock.reported(start);
            }
        } catch (SQLException failure) { rejected(failure); }
        catch (RuntimeException failure) { clock.stop(); }
    }

    /** Stop before reporting a failed mandatory grant. Never log the exception or connection parameters.
     * @param renewal extend both grants instead of probing them
     * @throws SQLException when a target is unavailable or refuses the activation */
    private void verifyStores(boolean renewal) throws SQLException {
        boolean data=true;
        try {
            if (renewal) content.update(false);
            else content.probe();
            data=false;
            if (renewal) target.fence.update(false);
            else target.transaction(c->null);
        } catch (SQLException | RuntimeException failure) {
            clock.stop();
            if (failure instanceof SQLException sql && "JA207".equals(sql.getSQLState())) throw sql;
            log.errorf("operation_time=%d route=%s activation=%s alert=STORAGE target=%s grant=%s state=STOP",
                    System.currentTimeMillis(),zone,owner.activation(),data?measured.mapping().store().key():"db1",
                    data?"CONTENT":"BOOKING");
            throw failure;
        }
    }

    /** The booking database is mandatory even during a registry outage. */
    private void probe() {
        if (draining) return;
        try { if (clock.valid()) verifyStores(false); }
        catch (SQLException | RuntimeException failure) { /* Already stopped and reported by target. */ }
        if (!clock.valid() && !draining) {
            clock.stop();
            log.warnf("operation_time=%d route=%s activation=%s alert=LEASE state=STOP",
                    System.currentTimeMillis(),zone,owner.activation());
            if (primary()) io.quarkus.runtime.Quarkus.asyncExit(1);
            else {
                System.err.println("Zusatzinstanz angehalten · "+zone);
                monitor.shutdown();
            }
        }
    }

    /** One retry slot per source visit, preserved across socket recovery. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
    static final class Attempt {
        /** Keep even an unconfirmed request until the target changes or its deadline expires. */
        private Placement.Request request;

        /** Replay exactly the original internal operation for this visit.
         * @param sender source activation
         * @param target freshly resolved target activation
         * @param now current UTC millisecond
         * @return request with a stable key and absolute deadline */
        synchronized Placement.Request reserve(Registry.Owner sender,Registry.Owner target,long now) {
            if (request==null || !request.target().equals(target) || !request.sender().equals(sender) || request.until()<=now)
                request=new Placement.Request(java.util.UUID.randomUUID(),now+30_000,sender,target);
            return request;
        }

        /** A definitive refusal holds no seat. A fresh check may observe newly available capacity.
         * @param refused confirmed negative decision */
        synchronized void refused(Placement.Request refused) { if (request==refused) request=null; }
    }

    /** Resolve and reserve on the approved destination before acquiring the local movement lock.
     * @param zone intended level
     * @param previous original receipt on recovery, otherwise null
     * @param attempt retry slot of the current visitor
     * @return live seat and verified public address
     * @throws IllegalArgumentException on a full destination
     * @throws IllegalStateException when the destination cannot be reached */
    Passages.Place prepare(String zone,Passages.Pending previous,Attempt attempt) {
        if (!accepting()) throw unavailable();
        try {
            var destination=registry.destination(zone);
            var peer=nodes.peers().get(destination.server());
            long now=System.currentTimeMillis();
            if (previous!=null && destination.equals(previous.owner()) && previous.until()>now)
                return new Passages.Place(peer,destination,previous.seat(),previous.until());
            var request=attempt.reserve(owner,destination,now);
            Placement service=destination.equals(owner)?this:PlacementServer.remote(peer,keys);
            if (!service.reserve(request)) {
                attempt.refused(request);
                throw new IllegalArgumentException("Zielgebiet voll.");
            }
            return new Passages.Place(peer,destination,request.operation(),request.until());
        } catch (SQLException failure) {
            if (!"JA207".equals(failure.getSQLState())) clock.exclude();
            throw unavailable();
        } catch (IOException failure) { throw unavailable(); }
    }

    /** Repeat the original idempotent reservation after the public handshake.
     * @param place original target and deadline
     * @throws IllegalStateException on lost ownership, closed admission or a failed content probe */
    void confirm(Passages.Place place) {
        try {
            var request=new Placement.Request(place.seat(),place.until(),owner,place.owner());
            if (!PlacementServer.remote(place.target(),keys).reserve(request)) throw unavailable();
        } catch (IOException failure) { throw unavailable(); }
    }

    /** Resolve both current boots before the one admission decision.
     * @param request fixed command
     * @return idempotent reservation result
     * @throws IOException on stale address or unknown authority */
    @Override public boolean reserve(Placement.Request request) throws IOException {
        try {
            if (!accepting() || !target.settings.roles.contains(ServerSettings.Role.LOGIN)
                    || !owner.equals(request.target())
                    || !nodes.peers().containsKey(request.sender().server())
                    || !registry.resolve(request.sender().server()).equals(request.sender())
                    || !registry.resolve(owner.server()).equals(owner)) throw Registry.stale();
            content.probe();
            return sessions.reserveSeat(request);
        } catch (SQLException changed) {
            if (!"JA207".equals(changed.getSQLState())) clock.exclude();
            throw new IOException("Ziel erneut auflösen.");
        } catch (RuntimeException changed) { throw new IOException("Ziel erneut auflösen."); }
    }

    /** Withdraw admission before taking the final checkpoint. */
    synchronized void drain() {
        synchronized (installation) { draining=true; }
        loader.shutdownNow();
        clock.exclude();
        for (var extra:residents) extra.drain();
        try { registry.drain(owner); }
        catch (SQLException failure) {
            if ("JA207".equals(failure.getSQLState())) clock.stop();
        }
    }

    /** Release in the safe order. An uncertain shutdown leaves expiry as the only recovery path.
     * @throws IllegalStateException on incomplete confirmation */
    void release() {
        var failures=new java.util.ArrayList<RuntimeException>();
        for (var extra:residents) {
            try { extra.stopResident(); }
            catch (RuntimeException failure) { failures.add(failure); }
        }
        try {
            if (!clock.valid()) throw Registry.stale();
            clock.stop();
            content.update(true);
            target.fence.update(true);
            registry.stopped(owner);
        } catch (SQLException failure) { failures.add(unavailable()); }
        if (!failures.isEmpty()) {
            var incomplete=new IllegalStateException("Zonenstopp nicht vollständig bestätigt.");
            failures.forEach(incomplete::addSuppressed);
            throw incomplete;
        }
    }

    /** Hide connection and credential details.
     * @return safe operator diagnostic */
    private static IllegalStateException unavailable() {
        return new IllegalStateException("Zonenzuordnung, Datenbanken und interne Verbindung prüfen.");
    }

    /** Stop auxiliary workers before withdrawing this instance's two writer grants.
     * @throws IllegalStateException if the final checkpoint or release fails */
    private void stopResident() {
        try {
            started=false;
            sessions.stop();
            release();
        } finally { close(); }
    }

    /** Revalidate the primary host before the shared group authority checks both activation epochs.
     * @param request time-limited delivery
     * @param body approved social projection
     * @throws IOException on stale authority */
    void receive(Placement.Request request,com.google.protobuf.Struct body) throws IOException {
        if (draining || !clock.valid() || owner==null || !owner.equals(request.target())
                || !nodes.peers().containsKey(request.sender().server())) throw new IOException();
        sessions.receive(request,body);
    }

    @Override public void close() {
        feed.close();
        synchronized (installation) { draining=true; }
        loader.shutdownNow();
        loader.close();
        clock.stop();
        monitor.shutdownNow();
        if (signs!=null) signs.close();
        if (listener!=null) listener.close();
        if (waiting!=null) waiting.close();
        if (primary()) {
            for (var extra:residents) extra.close();
            registry.close();
        } else {
            try {
                if (started) {
                    started=false;
                    sessions.stop();
                }
            } finally { target.release(); }
        }
    }
}
