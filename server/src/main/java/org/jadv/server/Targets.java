package org.jadv.server;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** The process-wide set of authorised PostgreSQL profiles for one server. */
final class Targets implements AutoCloseable {
    /** Each auxiliary profile can progress while another connection is busy. */
    private static final int AUXILIARY=2;
    /** One pool per distinct login, password and JDBC endpoint. */
    private final Map<Profile,Database> profiles=new HashMap<>();
    /** Main pool belongs to the hub. Offline commands use direct connections. */
    private final Database booking;
    /** Logical roles resolved before a transaction begins. */
    private final Map<String,Profile> roles;
    /** Closing is final, even for an as yet unused profile. */
    private boolean closed;

    /** Connection identity. No credentials in diagnostics.
     * @param url approved endpoint
     * @param user database role
     * @param password environment secret */
    private record Profile(String url,String user,String password) {
        @Override public String toString() { return "Profile[redacted]"; }
    }

    /** Approved game databases. The registry cannot be selected as an instance store. */
    enum DatabaseId {
        /** Shared bookings and default content. */
        DB1,
        /** Optional second store. */
        DB2;

        /** Convert at the JDBC and configuration boundary.
         * @return canonical profile name */
        String key() { return name().toLowerCase(java.util.Locale.ROOT); }

        /** Parse a persistent identifier.
         * @param key stored profile name
         * @return approved identifier
         * @throws java.sql.SQLException on unsupported content */
        static DatabaseId stored(String key) throws java.sql.SQLException {
            for (var id:values()) if (id.key().equals(key)) return id;
            throw Registry.stale();
        }
    }

    /** Immutable initial selections. Never consulted on a reload.
     * @param instances per-route settings
     * @param levels per-template settings
     * @param fallback global default */
    record Policy(Map<String,DatabaseId> instances,Map<String,DatabaseId> levels,DatabaseId fallback) {
        /** Resolve exactly one new playthrough.
         * @param level stable template key
         * @param route admission key
         * @return chosen logical store */
        DatabaseId initial(String level,String route) {
            return instances.getOrDefault(level+"/"+route,levels.getOrDefault(level,fallback));
        }
    }

    /** Validate before opening a listener or a database.
     * @param env validated server settings
     * @param nodes public routes
     * @return immutable creation policy
     * @throws IllegalArgumentException on unknown routes, unapproved destinations or excessive capacity */
    static Policy validate(Map<String,String> env,NodeSettings nodes) {
        var allowed=profiles(env);
        if (env.containsKey("JADV_MOVE_USER")!=env.containsKey("JADV_MOVE_PASSWORD"))
            throw invalid("JADV_MOVE_USER / JADV_MOVE_PASSWORD");
        try {
            int ceiling=Integer.parseInt(env.get("JADV_POOL_BUDGET"));
            int capacity=Integer.parseInt(env.get("JADV_DB_POOL_SIZE"))+AUXILIARY*(Set.copyOf(allowed.values()).size()-1);
            if (capacity>ceiling || ceiling>36) throw invalid("JADV_POOL_BUDGET");
        } catch (NumberFormatException bad) { throw invalid("JADV_DB_POOL_SIZE / JADV_POOL_BUDGET"); }
        var levels=new java.util.HashSet<String>();
        var routes=new java.util.HashSet<String>();
        for (String zone:nodes.routes().keySet()) {
            levels.add(zone.split("/")[0]);
            routes.add(zone.contains("/")?zone:zone+"/public");
        }
        return new Policy(choices(env,"JADV_TARGET_INSTANCES",routes,allowed),choices(env,"JADV_TARGET_LEVELS",levels,allowed),
                require(env.get("JADV_TARGET_DEFAULT"),allowed,"JADV_TARGET_DEFAULT"));
    }

    /** Keep connection details out of diagnostics.
     * @param key configuration field
     * @return operator diagnostic */
    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException("Konfiguration prüfen · "+key);
    }

    /** Assemble a role without opening its pool.
     * @param env validated settings
     * @param prefix configuration prefix
     * @return complete credential
     * @throws IllegalArgumentException on incomplete configuration */
    private static Profile profile(Map<String,String> env,String prefix) {
        var result=new Profile(env.get(prefix+"_URL"),env.get(prefix+"_USER"),env.get(prefix+"_PASSWORD"));
        if (result.url==null || result.user==null || result.password==null) throw invalid(prefix+"_URL / "+prefix+"_USER / "+prefix+"_PASSWORD");
        return result;
    }

    /** Resolve identical profiles to the same pool key.
     * @param env deployment
     * @return immutable roles
     * @throws IllegalArgumentException if two game stores refer to the same endpoint */
    private static Map<String,Profile> profiles(Map<String,String> env) {
        var db=profile(env,"JADV_DB");
        var result=new HashMap<String,Profile>();
        result.put("db1",db);
        if (env.keySet().stream().anyMatch(k->k.startsWith("JADV_DB2_"))) {
            var second=profile(env,"JADV_DB2");
            if (db.url.equals(second.url)) throw invalid("JADV_DB2_URL");
            result.put("db2",second);
        }
        result.put("registry",new Profile(env.getOrDefault("JADV_REGISTRY_URL",db.url),
                env.getOrDefault("JADV_REGISTRY_USER",db.user),env.getOrDefault("JADV_REGISTRY_PASSWORD",db.password)));
        return Map.copyOf(result);
    }

    /** Allow only configured game databases as destinations.
     * @param key candidate game store
     * @param roles approved roles
     * @param field configuration key
     * @return selected game profile
     * @throws IllegalArgumentException for unknown or non-game profiles */
    private static DatabaseId require(String key,Map<String,Profile> roles,String field) {
        for (var id:DatabaseId.values()) if (id.key().equals(key) && roles.containsKey(key)) return id;
        throw invalid(field);
    }

    /** Parse explicit assignments only. A changed default never updates a stored choice.
     * @param env deployment
     * @param field level or instance assignment list
     * @param routes allowed keys
     * @param roles approved profiles
     * @return unique assignments
     * @throws IllegalArgumentException on malformed or duplicate entries */
    private static Map<String,DatabaseId> choices(Map<String,String> env,String field,Set<String> routes,Map<String,Profile> roles) {
        var result=new HashMap<String,DatabaseId>();
        if (env.containsKey(field)) for (var entry:env.get(field).split(",",-1)) {
            var pair=entry.split("=",-1);
            if (pair.length!=2 || !routes.contains(pair[0]) || result.put(pair[0],require(pair[1],roles,field))!=null)
                throw invalid(field);
        }
        return Map.copyOf(result);
    }

    /** Share the booking handle with every identical profile.
     * @param db hub-owned booking profile */
    Targets(Database db) {
        booking=db;
        roles=profiles(db.settings.values);
        profiles.put(roles.get("db1"),db);
    }

    /** Return the approved catalogue connection without exposing it as a game destination.
     * @return registry database */
    Database registry() { return open("registry"); }

    /** Open an approved game store.
     * @param id stable game database
     * @return pinned shared handle
     * @throws IllegalArgumentException if the deployment did not enable the profile
     * @throws IllegalStateException on shutdown or failure to open */
    Database game(DatabaseId id) { return open(id.key()); }

    /** Check for an authorised secondary game store.
     * @return whether a second profile has been approved */
    boolean split() { return roles.containsKey("db2"); }

    /** Enumerate game data stores in stable lock order, including a provisioned spare.
     * @return all configured logical game databases */
    java.util.List<DatabaseId> games() {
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
        if (role==null) throw invalid("JADV_DB2_URL");
        var db=profiles.computeIfAbsent(role,p->{
            var auxiliary=new Database(Map.of("JADV_DB_PROFILE","postgresql","JADV_DB_POOL_SIZE",Integer.toString(AUXILIARY),
                    "JADV_DB_URL",p.url,"JADV_DB_USER",p.user,"JADV_DB_PASSWORD",p.password),false);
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
}
