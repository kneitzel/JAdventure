package org.jadv.server;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import static org.jadv.server.Orders.*;

/** One consumer per fenced route. Web requests post commands and read committed snapshots only. */
@lombok.extern.jbosslog.JBossLog
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Operations implements AutoCloseable {
    /** Local session boundary. */
    private final Sessions owner;
    /** Common booking store. */
    final Database db;
    /** Random process-local scope in the absence of a registry. */
    private final UUID boot=UUID.randomUUID();
    /** Full applied runtime edition. */
    volatile Settings settings=new Settings(0,false,false,35);
    /** Published admission check for the independent, non-blocking local probe. */
    volatile boolean held;
    /** Control revision covering accepted commands and automatic quarantines. */
    private long revision;
    /** Recovery after an ambiguous acknowledgement. */
    private UUID last;
    /** Single background worker independent of the liveness probe. */
    private final java.util.concurrent.ScheduledExecutorService worker=
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("operations").factory());
    /** First local observation, used when a configured peer has never reported. */
    private final long since=System.currentTimeMillis();
    /** Next regular sample. */
    private long next;
    /** Less frequent expiry pass. */
    private long sweep;
    /** At most one active capture in this activation. */
    private Recording recording;
    /** Exact selected dispatcher. */
    private EventTrace source;

    /** Identify an activation independently of a later owner of the same route.
     * @return non-transferable command destination */
    Target target() {
        var guard=db.fence;
        return guard==null?new Target("Einzelserver",boot,1):
                new Target(guard.zone,guard.owner.activation(),guard.owner.term());
    }

    /** Compare a concrete level generation within this activation.
     * @param level live simulation
     * @return instance control key */
    static String key(Worlds.LevelSimulation level) {
        return level.party().level()+"@"+level.activation().generation();
    }

    /** Read a full edition before accepting visitors. Synthetic unpooled fixtures have no background service.
     * @throws IllegalStateException if the initial settings cannot be read */
    void prepare() {
        if (!db.pooled()) return;
        try { settings=db.transaction(c->desired(c,false)); }
        catch (SQLException failure) { throw new IllegalStateException("Laufzeitwerte fehlen.",failure); }
    }

    /** Observe only running services, after initial publication in a cluster. */
    void start() {
        if (!db.pooled()) return;
        worker.scheduleWithFixedDelay(this::refresh,0,1,TimeUnit.SECONDS);
    }

    /** Read this activation's oldest pending command, resolving an interrupted confirmation first.
     * @return current settings and optional command
     * @throws SQLException on failed lookup */
    private Pending pending() throws SQLException {
        return db.transaction(c->{
            var wanted=desired(c,false);
            if (last!=null) return new Pending(wanted,last);
            try (var q=c.prepareStatement("""
                    SELECT id FROM accounts.operation WHERE activation=? AND outcome='AUSSTEHEND'
                    ORDER BY created,id FETCH FIRST ROW ONLY
                    """)) {
                q.setObject(1,target().activation());
                try (var r=q.executeQuery()) {
                    return new Pending(wanted,r.next()?r.getObject(1,UUID.class):null);
                }
            }
        });
    }

    /** Wait for the store and lifecycle boundary only on the dedicated worker. */
    private void refresh() {
        if (!owner.executing() || worker.isShutdown()) return;
        try {
            var pending=pending();
            long now=System.currentTimeMillis();
            boolean measure=next<=now || pending.id!=null || pending.settings.revision()!=settings.revision();
            var sample=owner.operate(pending,now,measure);
            save(now);
            if (sample!=null) {
                db.transaction(c->{
                    Monitor.publish(c,sample);
                    if (sweep<=now) Monitor.purge(c,now);
                    return null;
                });
                if (owner.cluster!=null && owner.cluster.primary())
                    db.transaction(c->{ Monitor.watch(c,owner.cluster.routes(),since,now); return null; });
                next=now+Monitor.PERIOD-500;
                if (sweep<=now) sweep=now+60_000;
            }
        } catch (SQLException | RuntimeException unavailable) {
            log.warn("Betriebsstand nicht bestätigt.");
        }
    }

    /** One read of the authoritative command queue.
     * @param settings observed complete edition
     * @param id unresolved local receipt first, otherwise oldest pending command, if any */
    record Pending(Settings settings,UUID id) {}

    /** Apply changes while holding exclusive local lifecycle access. Never replay a completed action.
     * @param pending latest edition and work
     * @param bookings proof coordinator
     * @param now UTC milliseconds
     * @return control revision
     * @throws SQLException on unavailable storage */
    long apply(Pending pending,Bookings bookings,long now) throws SQLException {
        for (var level:owner.worlds.levels()) if (level.events().consumeQuarantine()) revision++;
        if (pending.settings.revision()>settings.revision()) settings=pending.settings;
        if (recording!=null && (!settings.tracing() || owner.worlds.levels().stream().noneMatch(l->l.events().trace==source)))
            recording.close();
        if (pending.id!=null) db.transaction(c->{
            var command=find(c,pending.id);
            if (command.outcome()!=Outcome.AUSSTEHEND) return null;
            if (command.id().equals(last)) {
                finish(c,command.id(),Outcome.AUSGEFÜHRT,now);
                return null;
            }
            Outcome result;
            try {
                Accounts.operator(c,command.actor(),command.authority());
                if (!command.valid(Math.max(now,System.currentTimeMillis())) || !target().equals(command.target()) || command.revision()!=revision
                        || !owner.executing() || worker.isShutdown()) throw conflict();
                execute(c,command,bookings,now);
                revision++;
                last=command.id();
                result=Outcome.AUSGEFÜHRT;
            } catch (SecurityException denied) { result=Outcome.RECHT_ENTZOGEN; }
            catch (IllegalArgumentException obsolete) { result=Outcome.VERALTET; }
            finish(c,command.id(),result,now);
            return null;
        });
        // Only a confirmed commit allows the next command to replace this recovery key.
        last=null;
        held=owner.worlds.levels().stream().anyMatch(level->level.loop().held());
        return revision;
    }

    /** Resolve at most one previously accepted local action per service pass, including ambiguous commits.
     * @param bookings proof coordinator
     * @param now terminal review time
     * @return whether the queue is empty
     * @throws SQLException on a lost receipt or failed examination */
    boolean finishPending(Bookings bookings,long now) throws SQLException {
        var pending=pending();
        if (pending.id()==null) return true;
        apply(pending,bookings,now);
        return false;
    }

    /** Direct local adapter. Targets never change between resolution and execution.
     * @param c fenced transaction
     * @param command authorized command
     * @param bookings local proof coordinator
     * @param now UTC milliseconds
     * @throws SQLException on unavailable storage
     * @throws IllegalArgumentException on a stale basis or invalid operation */
    private void execute(Connection c,Order command,Bookings bookings,long now) throws SQLException {
        switch (command.verb()) {
            case RECHECK -> bookings.recheck(command.created());
            case FINISH -> {
                if (recording==null || !recording.id.toString().equals(command.argument())) throw conflict();
                recording.close();
            }
            case BLOCK,RELEASE,TRACE,PAUSE,RESUME -> {
                var scope=Scope.parse(command.verb(),command.argument());
                var level=owner.worlds.levels().stream().filter(l->key(l).equals(scope.level())).findFirst().orElseThrow(Orders::conflict);
                String filter=scope.filter();
                var events=level.events();
                switch (command.verb()) {
                    case PAUSE,RESUME -> level.loop().hold(command.verb()==Verb.PAUSE);
                    case BLOCK,RELEASE -> level.suspend(filter,command.verb()==Verb.BLOCK);
                    case TRACE -> {
                        if (!settings.tracing() || !desired(c,true).equals(settings) || !command.valid(System.currentTimeMillis()) || recording!=null
                                || !filter.isEmpty() && !filter.startsWith("#") && !events.assigned(filter)) throw conflict();
                        recording=new Recording(command.id(),filter,System::nanoTime);
                        source=events.trace;
                        source.recording=recording;
                    }
                    default -> throw conflict();
                }
            }
            default -> throw conflict();
        }
    }

    /** Persist only a completed bounded projection. Retry after an ambiguous commit without extending the trace.
     * @param now UTC milliseconds
     * @throws SQLException on unavailable storage */
    private void save(long now) throws SQLException {
        if (recording==null || !recording.ended()) return;
        source.recording=null;
        String details=recording.render();
        db.transaction(c->{
            try (var q=c.prepareStatement("SELECT id FROM accounts.cause_tree WHERE id=?")) {
                q.setObject(1,recording.id);
                try (var r=q.executeQuery()) { if (r.next()) return null; }
            }
            try (var q=c.prepareStatement("INSERT INTO accounts.cause_tree VALUES(?,?,?)")) {
                q.setObject(1,recording.id);
                q.setLong(2,now);
                q.setString(3,details);
                q.executeUpdate();
            }
            return null;
        });
        source=null;
        recording=null;
    }

    /** Observe the applied capture only. No raw events or credentials.
     * @return public administrative status */
    String trace() { return recording==null?"aus":recording.id.toString(); }

    /** Stop before retiring the activation. */
    @Override public void close() {
        worker.shutdownNow();
        worker.close();
    }
}
