package org.jadv.server.config;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Validate deployment settings before opening any JDBC handles. */
public final class StoreProfiles {
    /** Static operations only. */
    private StoreProfiles() {}

    /** Maximum connections per auxiliary pool. */
    public static final int AUXILIARY = 2;

    /** Connection identity. No credentials in diagnostics.
     * @param url approved endpoint
     * @param user database role
     * @param password environment secret */
    public record Profile(String url,String user,String password) {
        @Override public String toString() { return "Profile[redacted]"; }
    }

    /** Approved game databases. The registry cannot be selected as an instance store. */
    public enum DatabaseId {
        /** Shared bookings and default content. */
        DB1,
        /** Optional second store. */
        DB2;

        /** Convert at the JDBC and configuration boundary.
         * @return canonical profile name */
        public String key() { return name().toLowerCase(java.util.Locale.ROOT); }


    }

    /** Immutable initial selections. Never consulted on a reload.
     * @param instances per-route settings
     * @param levels per-template settings
     * @param fallback global default */
    public record Policy(Map<String,DatabaseId> instances,Map<String,DatabaseId> levels,DatabaseId fallback) {
        /** Resolve exactly one new playthrough.
         * @param level stable template key
         * @param route admission key
         * @return chosen logical store */
        public DatabaseId initial(String level,String route) {
            return instances.getOrDefault(level+"/"+route,levels.getOrDefault(level,fallback));
        }
    }

    /** Validate before opening a listener or a database.
     * @param env validated server settings
     * @param nodes public routes
     * @return immutable creation policy
     * @throws IllegalArgumentException on unknown routes, unapproved destinations or excessive capacity */
    public static Policy validate(Map<String,String> env,NodeSettings nodes) {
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
    public static Map<String,Profile> profiles(Map<String,String> env) {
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


}
