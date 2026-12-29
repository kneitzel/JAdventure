package org.jadv.server.recovery;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.cluster.Registry;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.config.StoreProfiles;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.operations.Orders;

/** Before any listener is started, operate only on the explicitly configured offline deployment. */
public final class Recovery {
    /** Common booking store. */
    private final Database database;
    /** Directory, if configured. */
    private final Registry registry;
    /** Physical members in booking, content, directory order. */
    private final List<StoreCopy> stores=new ArrayList<>();
    /** Logical roles including aliases of the same pool. */
    private final TreeMap<String,String> roles=new TreeMap<>();
    /** Compare every assignment and permanent booking before release. */
    private final RecoveryInventory inventory;

    /** Resolve canonical physical targets from trusted local settings.
     * @param booking operator connection
     * @param registry configured directory or null */
    private Recovery(Database booking,Registry registry) {
        this.database=booking;
        this.registry=registry;
        inventory=new RecoveryInventory(booking,registry);
        add("db1",booking);
        if (registry!=null) {
            if (registry.getTargets().split()) add("db2",registry.getTargets().game(StoreProfiles.DatabaseId.DB2));
            add("registry",registry.getDirectory());
        }
    }

    /** Collapse only identical configured profiles.
     * @param role persistent name
     * @param db resolved store */
    private void add(String role,Database db) {
        var existing=stores.stream().filter(s->s.database()==db).findFirst();
        if (existing.isEmpty()) stores.add(new StoreCopy(role,db));
        roles.put(role,existing.map(StoreCopy::role).orElse(role));
    }

    /** Dispatch a single offline operator command. Never echo connection details or arguments.
     * @param settings explicit standalone or cluster settings
     * @param command approved command with a single value
     * @throws IllegalStateException on incomplete confirmation */
    public static void run(ServerSettings settings,String command) {
        // The pre-launch logging handler otherwise flushes JDBC connection details to stderr on exit.
        java.util.logging.Logger.getLogger("org.postgresql").setLevel(java.util.logging.Level.OFF);
        var fields=command.split("=",2);
        if (fields.length!=2 || fields[1].isBlank() || settings.isLocal() || !settings.getRoles().contains(ServerSettings.Role.REGISTRY))
            throw new IllegalStateException("Eigenes Dienstprofil mit REGISTRY und Ziel angeben.");
        var db=new Database(settings,false);
        try (var registry=settings.getMode()==ServerSettings.Mode.CLUSTER?new Registry(db,NodeSettings.read(settings)):null) {
            var recovery=new Recovery(db,registry);
            if (fields[0].equals("--reopen")) {
                db.verify(true);
                if (registry!=null) registry.assignments(db);
                var id=UUID.fromString(fields[1]);
                if (registry!=null && db.barrier().scope()!=Maintenance.Scope.DEPLOYMENT) recovery.reopen(id,false);
                else recovery.lock(0,()->recovery.reopen(id,true));
                return;
            }
            var directory=Path.of(fields[1]).toAbsolutePath().normalize();
            boolean importSet=fields[0].equals("--restore");
            if (fields[0].equals("--verify-set")) {
                recovery.process(fields[0],directory);
                return;
            }
            for (var store:recovery.stores) {
                if (importSet) store.requireEmpty();
                else store.idle();
            }
            recovery.lock(0,()->{
                try { recovery.process(fields[0],directory); }
                catch (IOException failure) { throw new UncheckedIOException(failure); }
            });
        } catch (IOException | SQLException | RuntimeException failure) {
            throw new IllegalStateException("Wiederherstellung gesperrt. Stillstand, Ziel, Administrator, Satz und offene Vorgänge prüfen.");
        } finally { db.release(); }
    }

    /** Take each offline exclusion once without holding an open database transaction.
     * @param position next distinct store
     * @param step action while every guard is held
     * @throws SQLException on conflicting maintenance */
    private void lock(int position,Database.Offline step) throws SQLException {
        if (position==stores.size()) step.run();
        else stores.get(position).database().maintenance(()->lock(position+1,step));
    }

    /** Compare administrative identity with the original or restored account store.
     * @return unrestricted active operator
     * @throws IllegalArgumentException on failed authentication */
    private Accounts.User operator() {
        var env=database.getSettings().getValues();
        var user=new Accounts(database).authenticate(env.get("JADV_RECOVERY_USER"),env.get("JADV_RECOVERY_PASSWORD"));
        if (!user.admin() || user.change()) throw Orders.conflict();
        return user;
    }

    /** Require a non-secret summary of the external reconciliation.
     * @return bounded purpose
     * @throws IllegalArgumentException on missing review */
    private String reason() {
        String text=database.getSettings().getValues().getOrDefault("JADV_RECOVERY_REASON","").strip();
        if (text.isEmpty() || text.length()>160 || text.chars().anyMatch(Character::isISOControl)) throw Orders.conflict();
        return text;
    }

    /** Run only an installation-compatible recovery path.
     * @param command selected step
     * @param directory exact operator-supplied path
     * @throws IOException on unsuccessful copy
     * @throws SQLException on failed verification or missing authority */
    private void process(String command,Path directory) throws IOException,SQLException {
        long start=System.nanoTime();
        if (command.equals("--backup")) {
            operator();
            var state=database.barrier();
            if (state.restored()!=null || !database.control(Maintenance::location).equals(state.origin())) throw Registry.stale();
            var set=RecoverySet.create(directory);
            compare(set,true,false);
            for (var store:stores) store.capture(directory);
            set.verify(database.getSettings(),stores,roles,true);
            compare(set,false,false);
            set.verify(database.getSettings(),stores,roles,false);
            set.finish(elapsed(start));
            report(Result.CAPTURED,set,start);
            return;
        }
        var set=RecoverySet.open(directory);
        set.verify(database.getSettings(),stores,roles,false);
        if (command.equals("--restore")) {
            for (var store:stores) store.restore(directory);
            quarantine(set);
            compare(set,false,false);
            var actor=operator();
            inventory.retire();
            isolate(actor,set,start);
            compare(set,false,true);
            report(Result.ISOLATED,set,start);
        } else if (command.equals("--approve")) {
            compare(set,false,true);
            approve(set);
            report(Result.RELEASED,set,start);
        } else if (command.equals("--verify-set")) report(Result.VERIFIED,set,start);
        else throw Orders.conflict();
    }

    /** Compare the full set of ledger and assignment observations, including missing members.
     * @param set selected generation
     * @param write build the manifest
     * @param retired expect a new ownership epoch
     * @throws IOException on changed data
     * @throws SQLException on inconsistent deployment */
    private void compare(RecoverySet set,boolean write,boolean retired) throws IOException,SQLException {
        var observations=inventory.inspect(retired);
        if (!RecoverySet.installation(database.getSettings()).equals(observations.get("installation"))) throw Registry.stale();
        set.field("entries",observations.size(),write);
        for (var entry:observations.entrySet()) set.field("state."+entry.getKey(),entry.getValue(),write);
    }

    /** Construct only a quarantined barrier. Unfinished members have no original release authority.
     * @param set fully verified files
     * @throws SQLException on an unexpected existing row, original location or invalid import */
    private void quarantine(RecoverySet set) throws SQLException {
        var index=set.index();
        database.control(c->{
            String origin=index.getProperty("state.origin");
            if (Maintenance.location(c).equals(origin)) throw Registry.stale();
            try (var q=c.prepareStatement("INSERT INTO accounts.maintenance VALUES(1,?,?,'DEPLOYMENT',?,?,?,?,?)")) {
                q.setLong(1,Long.parseLong(index.getProperty("state.maintenance.revision")));
                q.setObject(2,UUID.fromString(index.getProperty("state.plan")));
                q.setString(3,index.getProperty("state.route"));
                String server=index.getProperty("state.server");
                q.setObject(4,server.isEmpty()?null:UUID.fromString(server));
                q.setLong(5,Long.parseLong(index.getProperty("state.due")));
                q.setString(6,origin);
                q.setObject(7,set.generation());
                q.executeUpdate();
            }
            return null;
        });
    }

    /** Remove volatile coordination, retaining durable evidence. Service admission stays closed.
     * @param actor operator in the copy
     * @param set restored generation
     * @param start monotonic beginning
     * @throws SQLException on unsuccessful isolation
     * @throws IOException on failed manifest read */
    private void isolate(Accounts.User actor,RecoverySet set,long start) throws SQLException,IOException {
        String hash=set.fingerprint();
        database.control(c->{
            Accounts.operator(c,actor.id(),actor.authority());
            var barrier=Maintenance.read(c,true);
            if (!set.generation().equals(barrier.restored()) || barrier.scope()!=Maintenance.Scope.DEPLOYMENT) throw Registry.stale();
            try (var sql=c.createStatement()) {
                sql.executeUpdate("UPDATE accounts.fellowship SET revision=revision+1,roster='' WHERE id=1");
                sql.executeUpdate("DELETE FROM accounts.sample");
                sql.executeUpdate("UPDATE accounts.operation SET outcome='ABGELAUFEN' WHERE outcome='VORSCHAU'");
            }
            try (var q=c.prepareStatement("INSERT INTO accounts.restore_record VALUES(?,?,?,?,?,?,NULL,NULL,NULL)")) {
                q.setObject(1,set.generation());
                q.setObject(2,barrier.plan());
                q.setString(3,hash);
                q.setLong(4,set.captured());
                q.setLong(5,System.currentTimeMillis());
                q.setLong(6,elapsed(start));
                q.executeUpdate();
            }
            return null;
        });
    }

    /** Require an explicit second call bound to the reviewed generation and exact manifest.
     * @param set original protected set
     * @throws SQLException on a stale or repeated approval
     * @throws IOException on unavailable manifest */
    private void approve(RecoverySet set) throws SQLException,IOException {
        var actor=operator();
        if (!set.generation().toString().equals(database.getSettings().getValues().get("JADV_RECOVERY_APPROVAL"))) throw Orders.conflict();
        var summary=reason();
        var hash=set.fingerprint();
        database.control(c->{
            Accounts.operator(c,actor.id(),actor.authority());
            var barrier=Maintenance.read(c,true);
            if (!set.generation().equals(barrier.restored()) || Maintenance.location(c).equals(barrier.origin())) throw Registry.stale();
            try (var q=c.prepareStatement("""
                    UPDATE accounts.restore_record SET approved=?,actor=?,reconciliation=?
                    WHERE generation=? AND plan=? AND manifest=? AND approved IS NULL
                    """)) {
                long end=System.currentTimeMillis();
                if (end<set.captured()) throw Registry.stale();
                q.setLong(1,end);
                q.setObject(2,actor.id());
                q.setString(3,summary);
                q.setObject(4,set.generation());
                q.setObject(5,barrier.plan());
                q.setString(6,hash);
                if (q.executeUpdate()!=1) throw Registry.stale();
            }
            enable(c);
            return null;
        });
    }

    /** Only the original store can end its own interruption. A restored copy always needs approval.
     * @param id original maintenance receipt
     * @param exclusive all offline locks held, mandatory for a full stop
     * @throws SQLException on wrong owner or incomplete storage */
    private void reopen(UUID id,boolean exclusive) throws SQLException {
        var summary=reason();
        var actor=operator();
        var current=database.barrier();
        if (!id.equals(current.plan()) || current.restored()!=null) throw Registry.stale();
        if (current.scope()==Maintenance.Scope.DEPLOYMENT) {
            if (!exclusive) throw Registry.stale();
            inventory.inspect(false);
        }
        else if (registry!=null) registry.getDirectory().control(c->{
            boolean host=current.scope()==Maintenance.Scope.SERVER;
            var condition=host?"server=?":"zone=?";
            try (var q=c.prepareStatement("SELECT 1 FROM zone_registry.zone WHERE "+condition+" AND phase<>'STOPPED'")) {
                q.setObject(1,host?current.server():current.route());
                try (var rows=q.executeQuery()) { if (rows.next()) throw Registry.stale(); }
            }
            return null;
        });
        database.control(c->{
            Accounts.operator(c,actor.id(),actor.authority());
            var barrier=Maintenance.read(c,true);
            if (!current.equals(barrier) || !Maintenance.location(c).equals(barrier.origin())) throw Registry.stale();
            RecoveryInventory.checkpoints(c,barrier);
            try (var q=c.prepareStatement("INSERT INTO accounts.reopen_record VALUES(?,?,?,?)")) {
                q.setObject(1,id);
                q.setObject(2,actor.id());
                q.setLong(3,System.currentTimeMillis());
                q.setString(4,summary);
                q.executeUpdate();
            }
            enable(c);
            return null;
        });
        System.out.println("JAdventure · Wartung beendet · "+id);
    }

    /** Reopen exactly one previously locked singleton.
     * @param c authorized booking transaction
     * @throws SQLException on lost barrier */
    private static void enable(java.sql.Connection c) throws SQLException {
        try (var sql=c.createStatement()) {
            if (sql.executeUpdate("""
                    UPDATE accounts.maintenance SET revision=revision+1,plan=NULL,scope='OPEN',route=NULL,
                    server=NULL,due=0,origin=NULL,restored=NULL WHERE id=1 AND plan IS NOT NULL
                    """)!=1) throw Registry.stale();
        }
    }

    /** Measure wall duration without relying on clock adjustments.
     * @param start monotonic start in nanoseconds
     * @return elapsed milliseconds */
    private static long elapsed(long start) { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start); }

    /** Completed operation, independent of the localized output. */
    @lombok.RequiredArgsConstructor
    private enum Result {
        /** All members written and verified. */ CAPTURED("Vollständig"),
        /** Installation and file checksums agree. */ VERIFIED("Dateien geprüft"),
        /** No admission pending independent reconciliation. */ ISOLATED("Isoliert geprüft · Aufnahme gesperrt"),
        /** Administrator confirmed the external review. */ RELEASED("Administrativ freigegeben");

        /** Safe operator message. */
        final String text;
    }

    /** Expose only set identity, times and remaining follow-up.
     * @param state completed step
     * @param set generation
     * @param start monotonic beginning */
    private static void report(Result state,RecoverySet set,long start) {
        System.out.printf("JAdventure · %s · Satz %s · Zeitpunkt %s · Dauer ms %d · mögliche Verlustspanne bis zu %d ms · Sicherung ms %s · %s%n",
                state.text,set.generation(),java.time.Instant.ofEpochMilli(set.captured()),elapsed(start),
                System.currentTimeMillis()-set.captured(),set.index().getProperty("duration"),
                state==Result.ISOLATED?"Offene Buchungen 0 · Externe Folgen seit Sicherung abgleichen.":"");
    }
}
