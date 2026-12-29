package org.jadv.server.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** One immutable deployment selection, shared by offline commands and the service. */
public final class ServerSettings {
    /** Server topology. */
    public enum Mode {
        /** Legacy local world. */
        DEMO,
        /** All roles on one account server. */
        STANDALONE,
        /** Explicitly assigned roles with a PostgreSQL registry. */
        CLUSTER
    }

    /** Responsibilities of an installed process. */
    public enum Role {
        /** Authenticate entries. */
        LOGIN,
        /** Manage player accounts. */
        PLAYERS,
        /** Prepare shared storage. */
        REGISTRY,
        /** Run levels. */
        SIMULATION
    }

    /** Values available only from the process environment. */
    private static final Set<String> PRIVATE=Set.of("JADV_RECOVERY_USER","JADV_RECOVERY_PASSWORD",
            "JADV_RECOVERY_REASON","JADV_RECOVERY_APPROVAL","JADV_DB_USER","JADV_DB_PASSWORD","JADV_WEB_KEYSTORE_PASSWORD",
            "JADV_DB2_USER","JADV_DB2_PASSWORD","JADV_MOVE_USER","JADV_MOVE_PASSWORD",
            "JADV_INTERNAL_KEY_PASSWORD","JADV_INTERNAL_TRUST_PASSWORD","JADV_REGISTRY_USER","JADV_REGISTRY_PASSWORD");
    /** Optional fields without a default. */
    private static final Set<String> OPTIONAL=Set.of("JADV_MODE","JADV_ROLES","JADV_DB_PROFILE","JADV_DB_PATH",
            "JADV_WORLD_MEDIA_APPROVALS","JADV_LOCAL_TEST",
            "JADV_DB_URL","JADV_WEB_KEYSTORE","JADV_WORLD","JADV_LEVEL","JADV_SPAWNS","JADV_QUEST_PREVIEW");
    /** Cluster-only operator inputs. Server identities and endpoint pins never come from the network. */
    private static final Set<String> CLUSTER=Set.of("JADV_FIXED_ZONES","JADV_STATUS_PORT","JADV_REPLICAS",
            "JADV_RESIDENTS","JADV_DB2_URL","JADV_DB2_USER","JADV_DB2_PASSWORD","JADV_POOL_BUDGET",
            "JADV_TARGET_DEFAULT","JADV_TARGET_LEVELS","JADV_TARGET_INSTANCES","JADV_MOVE_USER","JADV_MOVE_PASSWORD","JADV_SERVER_ID","JADV_SERVER_NAME",
            "JADV_INTERNAL_KEY","JADV_INTERNAL_TRUST","JADV_REGISTRY_URL","JADV_INTERNAL_KEY_PASSWORD",
            "JADV_INTERNAL_TRUST_PASSWORD","JADV_REGISTRY_USER","JADV_REGISTRY_PASSWORD");
    /** Settings handled by the launcher or diagnostics outside this process. */
    private static final Set<String> EXTERNAL=Set.of("JADV_JAVA_HOME","JADV_TRACE_LIBRARIES");
    /** Versioned common settings. */
    private static final Map<String,String> COMMON=Map.of("JADV_CONFIG_VERSION","1","JADV_PORT","8787");
    /** Demo defaults. */
    private static final Map<String,String> DEMO=Map.of("JADV_SAVE","saves","JADV_SEED","1937");
    /** Account defaults, also defining the accepted account keys. */
    private static final Map<String,String> ACCOUNT=Map.ofEntries(
            Map.entry("JADV_DB_POOL_SIZE","6"),Map.entry("JADV_ACCOUNT_LEVEL","drachenwiese"),
            Map.entry("JADV_WEB_HOST","127.0.0.1"),Map.entry("JADV_WEB_PORT","8788"),
            Map.entry("JADV_HERO_LIMIT","5"),Map.entry("JADV_GROUP_SIZE","6"),
            Map.entry("JADV_SIMULATION_THREADS","2"),
            Map.entry("JADV_EXPLORATION_PAGES","128"),Map.entry("JADV_IDLE_SECONDS","60"),
            Map.entry("JADV_LEVEL_CAPACITY","1000"),Map.entry("JADV_FOLLOW_DISTANCE","2"),
            Map.entry("JADV_FRONTIER_BOSS","false"),Map.entry("JADV_OPEN_DRAGON_LOOT","false"),
            Map.entry("JADV_CHAT_SAY","OFF"),Map.entry("JADV_CHAT_GROUP","OFF"),
            Map.entry("JADV_CHAT_SYSTEM","OFF"),Map.entry("JADV_CHAT_WHISPER","OFF"),
            Map.entry("JADV_CHAT_META_DAYS","14"),Map.entry("JADV_CHAT_CONTENT_DAYS","7"),
            Map.entry("JADV_OPERATION_DAYS","90"),Map.entry("JADV_DIAGNOSTIC_DAYS","14"));
    /** Legacy demo properties understood by the launcher. */
    private static final Map<String,String> PROPERTIES=Map.of("JADV_PORT","quarkus.http.port","JADV_SAVE","jadv.save",
            "JADV_SEED","jadv.seed","JADV_SPAWNS","jadv.spawns","JADV_WORLD","jadv.world","JADV_LEVEL","jadv.level","JADV_QUEST_PREVIEW","jadv.quest-preview");

    /**
     * Non-sensitive, validated simulation options shared by all session consumers.
     * @param workers maximum simultaneous platform workers for local levels
     * @param pages maximum clean personal exploration pages per stay
     * @param idleSeconds grace period before unloading an empty simulation
     * @param heroes maximum roster size
     * @param group maximum group size
     * @param capacity active characters per level
     * @param distance following gap in metres
     * @param openLoot admit additional dragon loot circles from step twenty onward
     * @param boss enforce admission locks for frontier boss attempts
     */
    public record Gameplay(int workers,int pages,int idleSeconds,int heroes,int group,int capacity,double distance,boolean openLoot,boolean boss) {}

    /** Gameplay consumers have no reason to read database credentials. */
    @lombok.Getter
    private final Gameplay gameplay;
    /** Channel policy independent of storage access. */
    @lombok.Getter
    private final AuditPolicy audit;

    /** Effective topology. */
    @lombok.Getter
    private final Mode mode;
    /** Process authority. */
    @lombok.Getter
    private final Set<Role> roles;
    /** Only the original local launch may combine migration and bootstrap. */
    @lombok.Getter
    private final boolean local;
    /** Validated server settings, never logged as a map. */
    @lombok.Getter
    private final Map<String,String> values;
    /** Non-sensitive winning source names. */
    private final Map<String,String> sources;
    /** One snapshot from preflight through application shutdown. */
    private static ServerSettings current;
    /** Parsed placements are used only when fixed PostgreSQL nodes are configured. */
    @lombok.Getter
    private final StoreProfiles.Policy placements;

    /**
     * Resolves the launcher's port and demo properties once before Quarkus listens.
     * @return process configuration
     * @throws IllegalArgumentException on an invalid deployment
     */
    public static synchronized ServerSettings deployment() {
        if (current==null) {
            var properties=new HashMap<String,String>();
            PROPERTIES.forEach((key,property)->{
                String value=System.getProperty(property);
                if (value!=null) properties.put(key,value);
            });
            current=new ServerSettings(System.getenv(),properties);
        }
        return current;
    }

    /** Apply only the numeric listener override. Demo paths remain literal strings. */
    public void configure() {
        System.setProperty("quarkus.http.port",values.get("JADV_PORT"));
    }

    /**
     * Merges the optional UTF-8 file and environment with fixed defaults.
     * @param environment deployment variables
     * @throws IllegalArgumentException for unsupported or inconsistent settings
     */
    public ServerSettings(Map<String,String> environment) {
        this(environment,Map.of());
    }

    /**
     * Tracks legacy launcher overrides separately from the service environment.
     * @param environment deployment variables
     * @param properties launcher properties mapped to the deployment vocabulary
     * @throws IllegalArgumentException for unsupported or inconsistent settings
     */
    private ServerSettings(Map<String,String> environment,Map<String,String> properties) {
        var input=new HashMap<String,String>();
        var origin=new HashMap<String,String>();
        if (environment.containsKey("JADV_CONFIG")) {
            read(input,environment.get("JADV_CONFIG"));
            input.keySet().forEach(key->origin.put(key,"file"));
        }
        environment.forEach((key,value)->{
            if (!key.startsWith("JADV_") || key.equals("JADV_CONFIG") || key.startsWith("JADV_TEST_") || EXTERNAL.contains(key)) return;
            check(key,value);
            input.put(key,value);
            origin.put(key,"environment");
        });
        if (environment.containsKey("QUARKUS_HTTP_PORT") && !environment.containsKey("JADV_PORT")) {
            input.put("JADV_PORT",environment.get("QUARKUS_HTTP_PORT"));
            origin.put("JADV_PORT","QUARKUS_HTTP_PORT");
        }
        properties.forEach((key,value)->{
            check(key,value);
            input.put(key,value);
            origin.put(key,"JVM");
        });
        local=!input.containsKey("JADV_MODE");
        if (local && (environment.containsKey("JADV_CONFIG") || input.containsKey("JADV_CONFIG_VERSION")))
            throw invalid("JADV_MODE");
        input.putIfAbsent("JADV_MODE",input.containsKey("JADV_DB_PROFILE")?"STANDALONE":"DEMO");
        try {
            mode=Mode.valueOf(input.get("JADV_MODE"));
        } catch (IllegalArgumentException failure) {
            throw invalid("JADV_MODE");
        }
        roles=roles(input);
        if (input.containsKey(ServerSettings.TEST_MODE)) {
            var profile=input.get("JADV_DB_PROFILE");
            boolean testStore="h2".equals(profile) || "postgresql".equals(profile)
                    && ServerSettings.AUTHORED_WORLD.equals(input.get("JADV_ACCOUNT_LEVEL"));
            if (local || mode!=Mode.STANDALONE || !"1".equals(input.get(ServerSettings.TEST_MODE)) || !testStore)
                throw invalid("JADV_LOCAL_TEST / JADV_MODE / JADV_DB_PROFILE");
        }

        for (String key:input.keySet()) {
            if (mode!=Mode.CLUSTER && CLUSTER.contains(key)) throw invalid("JADV_MODE / "+key);
            if (mode==Mode.DEMO && (ACCOUNT.containsKey(key) || PRIVATE.contains(key) || key.startsWith("JADV_DB_")
                    || key.startsWith("JADV_WEB_") || key.equals("JADV_WORLD_MEDIA_APPROVALS")))
                throw invalid("JADV_MODE / JADV_DB_PROFILE / "+key);
            if (mode!=Mode.DEMO && PROPERTIES.containsKey(key) && !key.equals("JADV_PORT"))
                throw invalid("JADV_MODE / "+key);
        }
        COMMON.forEach(input::putIfAbsent);
        (mode==Mode.DEMO?DEMO:ACCOUNT).forEach(input::putIfAbsent);
        if (input.containsKey("JADV_FIXED_ZONES")) {
            input.putIfAbsent("JADV_POOL_BUDGET","36");
            input.putIfAbsent("JADV_TARGET_DEFAULT","db1");
        }
        values=Map.copyOf(input);
        sources=Map.copyOf(origin);
        int port=number("JADV_PORT",0,65535);
        if (mode==Mode.DEMO) {
            if (input.containsKey("JADV_WORLD")!=input.containsKey("JADV_LEVEL")
                    || input.containsKey("JADV_WORLD") && input.containsKey("JADV_SPAWNS")
                    || input.containsKey("JADV_QUEST_PREVIEW") && !input.containsKey("JADV_WORLD"))
                throw invalid("JADV_WORLD / JADV_LEVEL / JADV_SPAWNS");
            try {
                Long.parseLong(input.get("JADV_SEED"));
            } catch (NumberFormatException failure) {
                throw invalid("JADV_SEED");
            }
        } else validateAccount(port);
        gameplay=gameplay();
        audit=AuditPolicy.read(values);
        if (mode==Mode.CLUSTER && input.keySet().stream().anyMatch(CLUSTER::contains)) {
            var nodes=NodeSettings.read(this);
            if (values.containsKey("JADV_STATUS_PORT")) {
                int status=number("JADV_STATUS_PORT",1,65535);
                if (status==port || status==nodes.self().internal().getPort() || status==number("JADV_WEB_PORT",0,65535))
                    throw invalid("JADV_STATUS_PORT");
            }
            placements=StoreProfiles.validate(values,nodes);
        } else placements=null;
    }

    /**
     * Checks process authority independently of storage access.
     * @param input merged settings
     * @return unique assigned roles
     * @throws IllegalArgumentException on missing, duplicated or unknown roles or a profile mismatch
     */
    private Set<Role> roles(Map<String,String> input) {
        if (mode!=Mode.CLUSTER) {
            if (input.containsKey("JADV_ROLES")) throw invalid("JADV_ROLES / JADV_MODE");
            return mode==Mode.DEMO?Set.of():Set.copyOf(EnumSet.allOf(Role.class));
        }
        if (!"postgresql".equals(input.get("JADV_DB_PROFILE"))) throw invalid("JADV_MODE / JADV_DB_PROFILE");
        var selected=EnumSet.noneOf(Role.class);
        try {
            for (String name:input.getOrDefault("JADV_ROLES","").split(",",-1))
                if (!selected.add(Role.valueOf(name))) throw invalid("JADV_ROLES");
        } catch (IllegalArgumentException failure) {
            throw invalid("JADV_ROLES");
        }
        return Set.copyOf(selected);
    }

    /**
     * Validates listener and operational retention settings without opening resources.
     * @param port effective game port
     * @throws IllegalArgumentException on a missing profile, conflicting listener or invalid retention policy
     */
    private void validateAccount(int port) {
        if (!values.containsKey("JADV_DB_PROFILE")) throw invalid("JADV_DB_PROFILE");
        if (number("JADV_WEB_PORT",0,65535)==port && port!=0) throw invalid("JADV_PORT / JADV_WEB_PORT");
        boolean tls=values.containsKey("JADV_WEB_KEYSTORE");
        if (tls!=values.containsKey("JADV_WEB_KEYSTORE_PASSWORD")) throw invalid("JADV_WEB_KEYSTORE / JADV_WEB_KEYSTORE_PASSWORD");
        String host=values.get("JADV_WEB_HOST");
        if (!tls && !"localhost".equalsIgnoreCase(host) && !loopback(host))
            throw invalid("JADV_WEB_HOST / JADV_WEB_KEYSTORE");
        number("JADV_OPERATION_DAYS",1,3650);
        number("JADV_DIAGNOSTIC_DAYS",1,3650);
    }

    /**
     * Supplies defaults to inactive account components in demo mode.
     * @return bounded gameplay settings
     * @throws IllegalArgumentException on an invalid limit or flag
     */
    private Gameplay gameplay() {
        var settings=mode==Mode.DEMO?ACCOUNT:values;
        double distance;
        try {
            distance=Double.parseDouble(settings.get("JADV_FOLLOW_DISTANCE"));
            if (!(distance>=1 && distance<=10)) throw invalid("JADV_FOLLOW_DISTANCE");
        } catch (NumberFormatException failure) {
            throw invalid("JADV_FOLLOW_DISTANCE");
        }
        for (String key:Set.of("JADV_FRONTIER_BOSS","JADV_OPEN_DRAGON_LOOT"))
            if (!Set.of("true","false").contains(settings.get(key))) throw invalid(key);
        return new Gameplay(number("JADV_SIMULATION_THREADS",1,16),number("JADV_EXPLORATION_PAGES",16,16384),
                number("JADV_IDLE_SECONDS",1,86400),number("JADV_HERO_LIMIT",1,25),number("JADV_GROUP_SIZE",2,6),
                number("JADV_LEVEL_CAPACITY",1,Integer.MAX_VALUE),distance,
                Boolean.parseBoolean(settings.get("JADV_OPEN_DRAGON_LOOT")),
                Boolean.parseBoolean(settings.get("JADV_FRONTIER_BOSS")));
    }

    /**
     * Parses a literal without performing DNS resolution.
     * @param host configured host
     * @return whether the listener is loopback-only
     */
    private static boolean loopback(String host) {
        try {
            return java.net.InetAddress.ofLiteral(host).isLoopbackAddress();
        } catch (IllegalArgumentException failure) {
            return false;
        }
    }

    /**
     * Checks one inclusive integer range without leaking rejected values.
     * @param key variable
     * @param min first permitted number
     * @param max last permitted number
     * @return bounded value
     * @throws IllegalArgumentException on missing, out-of-range or malformed input
     */
    private int number(String key,int min,int max) {
        try {
            int value=Integer.parseInt(values.getOrDefault(key,ACCOUNT.get(key)));
            if (value>=min && value<=max) return value;
        } catch (NumberFormatException failure) {
            throw invalid(key);
        }
        throw invalid(key);
    }

    /**
     * Parses a single versioned file with no includes, escapes or expansion.
     * @param input destination
     * @param file local path
     * @throws IllegalArgumentException for an unreadable or malformed file
     */
    private static void read(Map<String,String> input,String file) {
        try {
            for (String line:Files.readAllLines(Path.of(file))) {
                if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
                int index=line.indexOf('=');
                if (index<=0) throw invalid("JADV_CONFIG");
                String key=line.substring(0,index).strip();
                String value=line.substring(index+1).strip();
                check(key,value);
                if (PRIVATE.contains(key) || input.putIfAbsent(key,value)!=null) throw invalid("JADV_CONFIG / "+key);
            }
        } catch (IOException | InvalidPathException failure) {
            throw invalid("JADV_CONFIG");
        }
        if (!input.containsKey("JADV_CONFIG_VERSION")) throw invalid("JADV_CONFIG_VERSION");
    }

    /**
     * Restricts both sources to the known vocabulary.
     * @param key candidate key
     * @param value supplied value
     * @throws IllegalArgumentException for unknown keys, empty values, unsupported versions or invalid addresses
     */
    private static void check(String key,String value) {
        if (!CLUSTER.contains(key) && !COMMON.containsKey(key) && !DEMO.containsKey(key) && !ACCOUNT.containsKey(key)
                && !PRIVATE.contains(key) && !OPTIONAL.contains(key))
            throw invalid(key.matches("JADV_[A-Z0-9_]{1,60}")?key:"JADV_CONFIG");
        if (value.isBlank() || key.equals("JADV_CONFIG_VERSION") && !value.equals("1")) throw invalid(key);
        if (Set.of("JADV_DB_URL","JADV_REGISTRY_URL","JADV_DB2_URL").contains(key)) validateAddress(key,value);
    }

    /**
     * Checks every supplied address, including a file value shadowed by the environment.
     * @param key original setting
     * @param url candidate PostgreSQL URL
     * @throws IllegalArgumentException on invalid syntax, credentials or unsupported options
     */
    private static void validateAddress(String key,String url) {
        if (!url.matches("jdbc:postgresql://[^/?@#\\s]+/[^/?#\\s]+([?][^#\\s]+)?")) {
            throw new IllegalArgumentException(key+" · PostgreSQL-Adresse prüfen.");
        }
        String address=url.substring("jdbc:postgresql://".length());
        for (String host:address.substring(0,address.indexOf('/')).split(",",-1)) {
            try {
                var endpoint=new java.net.URI("postgresql://"+host);
                if (endpoint.getHost()==null || host.endsWith(":") || endpoint.getPort()==0 || endpoint.getPort()>65535)
                    throw new IllegalArgumentException(key+" · Host und Port prüfen.");
            } catch (java.net.URISyntaxException failure) {
                throw new IllegalArgumentException(key+" · Host und Port prüfen.");
            }
        }
        int query=url.indexOf('?');
        if (query>=0 && !url.substring(query+1).matches("sslmode=(disable|allow|prefer|require|verify-ca|verify-full)"))
            throw new IllegalArgumentException(key+" · Unzulässige PostgreSQL-Option");
    }

    /**
     * Creates a value-free diagnostic.
     * @param key affected keys
     * @return safe configuration failure
     */
    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException("Konfiguration prüfen · "+key);
    }

    /** Reproduce the non-secret rules without binding a recovery to previous paths or passwords.
     * @return approved gameplay, placement, version and retention settings */
    public Map<String,String> recovery() {
        var config=new TreeMap<String,String>();
        values.forEach((key,value)->{
            if (ACCOUNT.containsKey(key) && !key.startsWith("JADV_WEB_")
                    || Set.of("JADV_CONFIG_VERSION","JADV_MODE","JADV_DB_PROFILE","JADV_POOL_BUDGET","JADV_RESIDENTS",
                    "JADV_TARGET_DEFAULT","JADV_TARGET_LEVELS","JADV_TARGET_INSTANCES").contains(key)) config.put(key,value);
        });
        return config;
    }

    /** Show only validated numbers, enumerations, booleans and non-secret placement choices. */
    public void describe() { describe(System.out); }

    /** Render validated settings for a trusted local diagnostic stream.
     * @param output local destination without credentials */
    public void describe(java.io.PrintStream output) {
        new TreeMap<>(values).forEach((key,value)->{
            boolean visible=COMMON.containsKey(key) || ACCOUNT.containsKey(key) && !key.equals("JADV_WEB_HOST")
                    || Set.of("JADV_MODE","JADV_ROLES","JADV_DB_PROFILE","JADV_SEED","JADV_POOL_BUDGET",
                    "JADV_RESIDENTS","JADV_TARGET_DEFAULT","JADV_TARGET_LEVELS","JADV_TARGET_INSTANCES").contains(key);
            output.printf("%s=%s (%s)%n",key,visible?value:"***",sources.getOrDefault(key,"default"));
        });
    }

    /** Explicit opt-in to a prepared test store. */
    public static final String TEST_MODE = "JADV_LOCAL_TEST";
    /** Authored account world. */
    public static final String AUTHORED_WORLD = "jadventure";
    /** Built-in frontier route. */
    public static final String FRONTIER = "grenzland";
}
