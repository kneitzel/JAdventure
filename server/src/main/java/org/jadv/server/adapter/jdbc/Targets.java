package org.jadv.server.adapter.jdbc;

import java.util.HashMap;
import java.util.Map;
import org.jadv.server.adapter.jdbc.schema.ZoneSchema;
import org.jadv.server.config.StoreProfiles.DatabaseId;
import org.jadv.server.config.StoreProfiles.Profile;
import org.jadv.server.config.StoreProfiles;

/** The process-wide set of authorised PostgreSQL profiles for one server. */
public final class Targets implements AutoCloseable {
    /** One pool per distinct login, password and JDBC endpoint. */
    private final Map<Profile,Database> profiles=new HashMap<>();
    /** Main pool belongs to the hub. Offline commands use direct connections. */
    private final Database booking;
    /** Logical roles resolved before a transaction begins. */
    private final Map<String,Profile> roles;
    /** Closing is final, even for an as yet unused profile. */
    private boolean closed;

    /** Share the booking handle with every identical profile.
     * @param db hub-owned booking profile */
    public Targets(Database db) {
        booking=db;
        roles=StoreProfiles.profiles(db.getSettings().getValues());
        profiles.put(roles.get("db1"),db);
    }

    /** Return the approved catalogue connection without exposing it as a game destination.
     * @return registry database */
    public Database registry() { return open("registry"); }

    /** Open an approved game store.
     * @param id stable game database
     * @return pinned shared handle
     * @throws IllegalArgumentException if the deployment did not enable the profile
     * @throws IllegalStateException on shutdown or failure to open */
    public Database game(DatabaseId id) { return open(id.key()); }

    /** Check for an authorised secondary game store.
     * @return whether a second profile has been approved */
    public boolean split() { return roles.containsKey("db2"); }

    /** Enumerate game data stores in stable lock order, including a provisioned spare.
     * @return all configured logical game databases */
    public java.util.List<DatabaseId> games() {
        return split()?java.util.List.of(DatabaseId.DB1,DatabaseId.DB2):java.util.List.of(DatabaseId.DB1);
    }

    /** Select exactly once per operation. The returned object never changes its target.
     * @param name logical role
     * @return shared database handle
     * @throws IllegalArgumentException on an unapproved profile
     * @throws IllegalStateException on shutdown or failure to open */
    private synchronized Database open(String name) {
        if (closed) throw new IllegalStateException("Ziele geschlossen.");
        var role=roles.get(name);
        if (role==null) throw new IllegalArgumentException("Konfiguration prüfen · JADV_DB2_URL");
        var db=profiles.computeIfAbsent(role,p->{
            var auxiliary=new Database(Map.of("JADV_DB_PROFILE","postgresql","JADV_DB_POOL_SIZE",Integer.toString(StoreProfiles.AUXILIARY),
                    "JADV_DB_URL",p.url(),"JADV_DB_USER",p.user(),"JADV_DB_PASSWORD",p.password()),false);
            auxiliary.boundRegistry();
            return auxiliary;
        });
        if (db!=booking && booking.pooled()) db.retain();
        return db;
    }

    @Override public void close() {
        java.util.List<Database> opened;
        synchronized (this) {
            closed=true;
            opened=java.util.List.copyOf(profiles.values());
        }
        for (var db:opened) if (db!=booking) db.release();
    }

    /** Parse a persistent identifier.
     * @param key stored profile name
     * @return approved identifier
     * @throws java.sql.SQLException on unsupported content */
    public static DatabaseId stored(String key) throws java.sql.SQLException {
        for (var id:DatabaseId.values()) if (id.key().equals(key)) return id;
        throw ZoneSchema.stale();
    }
}
