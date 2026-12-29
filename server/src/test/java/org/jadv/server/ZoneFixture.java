package org.jadv.server;

import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.server.config.ServerSettings;

import static org.junit.jupiter.api.Assertions.*;

/** Disposable PostgreSQL databases, leaf certificates and packaged game processes. */
public final class ZoneFixture implements AutoCloseable {
    /** Second database holds independent content instead of the directory. */
    private final boolean split;
    /** Only this private temporary directory receives logs and disposable keys. */
    private final Path root;
    /** The runner preserves its private directory until all children have exited. */
    private final Path marker;
    /** Separate launch transcripts even when two JVMs start concurrently. */
    private final java.util.concurrent.atomic.AtomicInteger launches=new java.util.concurrent.atomic.AtomicInteger();
    /** Processes started by this fixture. */
    private final java.util.List<Process> children=java.util.Collections.synchronizedList(new ArrayList<>());
    /** Same private, random password for these short-lived test stores. */
    private final String secret=UUID.randomUUID().toString();
    /** Shared booking target and JDBC options. */
    public final Map<String,String> store;
    /** Separate registry database on the same disposable host. */
    public final Map<String,String> catalogue;
    /** Optional second endpoint for the same public frontier. */
    public final ServerSettings backup;
    /** Replacement policy used only for the automatic takeover trial. */
    private final String replicas;
    /** Third isolated database for production-like separation of both physical fences and the directory. */
    public final Map<String,String> content;
    /** Meadow settings. */
    public final ServerSettings meadow;
    /** Frontier settings. */
    public final ServerSettings frontier;

    /** Establish the runner identity before creating a second disposable database.
     * @param root test directory
     * @throws Exception on missing isolation or failed provisioning */
    public ZoneFixture(Path root) throws Exception { this(root,false); }

    /** Provision only this fixture's verified databases.
     * @param root isolated test directory
     * @param split use the second database for instanced content with restricted roles
     * @throws Exception on missing test identity or provisioning failure */
    public ZoneFixture(Path root,boolean split) throws Exception { this(root,split,false); }

    /** Create an optional standby with its own address, certificate and game port.
     * @param root isolated test directory
     * @param split restrict two role-specific profiles
     * @param takeover add a third database and server
     * @throws Exception on unverified cluster identity or failed setup */
    public ZoneFixture(Path root,boolean split,boolean takeover) throws Exception {
        this.split=split;
        this.root=Files.createDirectory(root);
        marker=Files.createFile(root.resolveSibling("zone-children"));
        var address="jdbc:postgresql://127.0.0.1:"+Integer.parseInt(System.getenv("JADV_TEST_ZONE_PORT"))+"/";
        var first=profile(address+"jadv_test");
        LoadSeed.disposable(first,true);
        try (var connection=connect(first);var sql=connection.createStatement()) {
            sql.execute("CREATE DATABASE zone_catalogue");
            if (takeover) sql.execute("CREATE DATABASE zone_content");
        }
        content=takeover?profile(address+"zone_content"):Map.of();
        if (takeover) LoadSeed.disposable(content,true);
        var second=profile(address+"zone_catalogue");
        LoadSeed.disposable(second,true);
        store=split?restricted(first,"jadv_test","player1"):first;
        catalogue=split?restricted(second,"zone_catalogue","player2"):second;
        var a=identity();
        var b=identity();
        var c=takeover?identity():null;
        var ports=new ArrayList<ServerSocket>();
        try {
            for (int i=0;i<(takeover?6:4);i++) ports.add(new ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1")));
            var routes="drachenwiese,"+a+",ws://127.0.0.1:"+ports.get(0).getLocalPort()+",https://127.0.0.1:"
                    +ports.get(1).getLocalPort()+";grenzland,"+b+",ws://127.0.0.1:"+ports.get(2).getLocalPort()
                    +",https://127.0.0.1:"+ports.get(3).getLocalPort();
            replicas=takeover?"grenzland,"+c+",ws://127.0.0.1:"+ports.get(4).getLocalPort()
                    +",https://127.0.0.1:"+ports.get(5).getLocalPort():null;
            backup=takeover?settings(c,routes,ports.get(4).getLocalPort()):null;
            meadow=settings(a,routes,ports.get(0).getLocalPort());
            frontier=settings(b,routes,ports.get(2).getLocalPort());
        } finally { for (var port:ports) port.close(); }
    }

    /** Assemble a loopback profile with the original cluster marker.
     * @param url disposable JDBC endpoint
     * @return test profile including the expected server identity */
    private static Map<String,String> profile(String url) {
        return Map.of("JADV_DB_PROFILE","postgresql","JADV_DB_USER","jadv","JADV_DB_URL",url,
                "JADV_DB_PASSWORD",System.getenv("JADV_TEST_PG_PASSWORD"),
                "JADV_TEST_PG_CLUSTER",System.getenv("JADV_TEST_PG_CLUSTER"));
    }

    /** Restrict database access on the already identified disposable PostgreSQL cluster.
     * @param admin fixture administrator
     * @param database test database constant
     * @param role isolated role constant
     * @return non-administrative service credential
     * @throws Exception on provisioning failure */
    public static Map<String,String> restricted(Map<String,String> admin,String database,String role) throws Exception {
        var access=new HashMap<>(admin);
        String password=UUID.randomUUID().toString();
        try (var c=connect(admin);var sql=c.createStatement()) {
            sql.execute("CREATE ROLE "+role+" LOGIN NOINHERIT CONNECTION LIMIT 24 PASSWORD '"+password+"'");
            sql.execute("GRANT EXECUTE ON FUNCTION pg_control_system() TO "+role);
            sql.execute("REVOKE CONNECT ON DATABASE "+database+" FROM PUBLIC");
            sql.execute("GRANT CONNECT,CREATE ON DATABASE "+database+" TO "+role);
        }
        access.put("JADV_DB_USER",role);
        access.put("JADV_DB_PASSWORD",password);
        return Map.copyOf(access);
    }

    /** Keep failure injection separate from game privileges.
     * @return administrative connection for failure injection in the private cluster
     * @throws java.sql.SQLException if the disposable store cannot be reached */
    public java.sql.Connection administrator() throws java.sql.SQLException { return connect(profile(store.get("JADV_DB_URL"))); }

    /** Connect directly for a controlled outage.
     * @param profile JDBC options
     * @return direct connection for controlled fault injection
     * @throws java.sql.SQLException if the disposable store cannot be reached */
    public static java.sql.Connection connect(Map<String,String> profile) throws java.sql.SQLException {
        return java.sql.DriverManager.getConnection(profile.get("JADV_DB_URL"),profile.get("JADV_DB_USER"),profile.get("JADV_DB_PASSWORD"));
    }

    /** Issue a one-day leaf certificate and pin its public half for both test peers.
     * @return stable test server ID
     * @throws Exception if the JDK key utility fails */
    private UUID identity() throws Exception {
        var id=UUID.randomUUID();
        String alias=id.toString();
        keytool("-genkeypair","-alias",alias,"-keystore",alias+".p12","-keyalg","EC","-groupname","secp256r1",
                "-validity","1","-dname","CN="+alias,"-ext","SAN=ip:127.0.0.1");
        keytool("-exportcert","-keystore",alias+".p12","-alias",alias,"-file",alias+".cer");
        keytool("-importcert","-keystore","peers.p12","-alias",alias,"-file",alias+".cer","-noprompt");
        return id;
    }

    /** Run only the matching JDK utility and keep passwords out of process arguments.
     * @param args nonsecret keytool options
     * @throws Exception on tool failure */
    private void keytool(String... args) throws Exception {
        var builder=new ProcessBuilder(javaTool("keytool"),"-storetype","PKCS12","-storepass:env","ZONE_SECRET");
        builder.command().addAll(java.util.List.of(args));
        builder.environment().clear();
        builder.environment().put("ZONE_SECRET",secret);
        var process=builder.directory(root.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        children.add(process);
        try {
            assertTrue(process.waitFor(20,TimeUnit.SECONDS));
            assertEquals(0,process.exitValue());
        } finally { stop(process); }
    }

    /** Resolve the executable in the running test JDK.
     * @param name launcher
     * @return matching JDK tool */
    private static String javaTool(String name) { return Path.of(System.getProperty("java.home"),"bin",name).toString(); }

    /** Build one server profile without any inherited deployment options.
     * @param id stable server identity
     * @param routes common allowlist
     * @param port public listener
     * @return configuration with one free slot */
    private ServerSettings settings(UUID id,String routes,int port) {
        var env=new HashMap<>(store);
        env.put("JADV_MODE","CLUSTER");
        env.put("JADV_ROLES","LOGIN,SIMULATION,REGISTRY");
        if (!split) env.put("JADV_REGISTRY_URL",catalogue.get("JADV_DB_URL"));
        else {
            for (var field:java.util.List.of("URL","USER","PASSWORD"))
                env.put("JADV_DB2_"+field,catalogue.get("JADV_DB_"+field));
            env.put("JADV_POOL_BUDGET","8");
            env.put("JADV_RESIDENTS","drachenwiese/west@drachenwiese,grenzland/east@drachenwiese");
        }
        if (replicas!=null) {
            for (var field:java.util.List.of("URL","USER","PASSWORD"))
                env.put("JADV_DB2_"+field,content.get("JADV_DB_"+field));
            env.put("JADV_REPLICAS",replicas);
            env.put("JADV_TARGET_LEVELS","grenzland=db2");
            env.put("JADV_RESIDENTS","drachenwiese/first@auto:drachenwiese,drachenwiese/second@auto:grenzland");
        }
        env.put("JADV_FIXED_ZONES",routes);
        env.put("JADV_SERVER_ID",id.toString());
        env.put("JADV_SERVER_NAME","Zone "+port);
        env.put("JADV_PORT",Integer.toString(port));
        env.put("JADV_WEB_PORT","0");
        env.put("JADV_LEVEL_CAPACITY","1");
        env.put("JADV_INTERNAL_KEY",root.resolve(id+".p12").toString());
        env.put("JADV_INTERNAL_TRUST",root.resolve("peers.p12").toString());
        env.put("JADV_INTERNAL_KEY_PASSWORD",secret);
        env.put("JADV_INTERNAL_TRUST_PASSWORD",secret);
        return new ServerSettings(env);
    }

    /** Read the most recently launched process log after it has terminated.
     * @return local test output
     * @throws java.io.IOException on missing log */
    public String latestLog() throws java.io.IOException {
        return Files.readString(root.resolve("node-"+launches.get()+".log"));
    }

    /** Check credentials actually supplied to this child, including dedicated auxiliary roles.
     * @param settings process environment
     * @param text local output or manifest */
    public static void redacted(ServerSettings settings,String text) {
        settings.getValues().forEach((key,value)->{
            if (key.endsWith("_PASSWORD") && !value.isBlank()) assertFalse(text.contains(value),key);
        });
    }

    /** Run a packaged command or await a real listener in a separate JVM.
     * @param settings one node's configuration
     * @param success expected launch result
     * @param args optional offline command
     * @return tracked process
     * @throws Exception on unexpected status or exposure of secrets */
    public Process launch(ServerSettings settings,boolean success,String... args) throws Exception {
        var log=root.resolve("node-"+launches.incrementAndGet()+".log");
        var builder=new ProcessBuilder(javaTool("java"),"-jar",Path.of("target/quarkus-app/quarkus-run.jar").toAbsolutePath().toString());
        builder.command().addAll(java.util.List.of(args));
        builder.environment().clear();
        builder.environment().putAll(settings.getValues());
        builder.environment().put("HOME",root.toString());
        if (args.length==1 && (args[0].startsWith("--backup=") || args[0].startsWith("--restore=")))
            builder.environment().put("PATH",System.getenv("PATH"));
        var child=builder.directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        children.add(child);
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
        while (child.isAlive() && System.nanoTime()<end && !Files.readString(log).contains("Listening on:"))
            child.waitFor(100,TimeUnit.MILLISECONDS);
        var output=Files.readString(log);
        assertFalse(output.contains(secret) || output.contains(store.get("JADV_DB_PASSWORD"))
                || output.contains(catalogue.get("JADV_DB_PASSWORD"))
                || output.contains(settings.getValues().getOrDefault("JADV_MOVE_PASSWORD",secret)));
        redacted(settings,output);
        if (settings.getValues().containsKey("JADV_RECOVERY_USER"))
            assertFalse(output.contains("jdbc:postgresql:"),"Offline JDBC address");
        boolean serving=success && args.length==0;
        assertEquals(serving,output.contains("Listening on:"),output);
        assertEquals(serving,child.isAlive(),output);
        if (!serving) assertEquals(success,child.exitValue()==0,output);
        return child;
    }

    /** Start a private test counter on one of the checked roles.
     * @param node test deployment
     * @param hero visitor
     * @param shop counter identifier
     * @return process tracked until cleanup
     * @throws java.io.IOException on launch failure */
    Process counter(ServerSettings node,UUID hero,String shop) throws java.io.IOException {
        return probe(node,hero,shop,CounterProbe.class);
    }

    /** Run a disposable direct writer under the same pins and configuration as a game server.
     * @param node test deployment
     * @param hero synthetic hero
     * @param shop marker name or encounter key
     * @param type class of the isolated probe
     * @return tracked process
     * @throws java.io.IOException on launch failure */
    public Process probe(ServerSettings node,UUID hero,String shop,Class<?> type) throws java.io.IOException {
        var builder=new ProcessBuilder(javaTool("java"),"-cp",
                System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                type.getName(),root.toString(),hero.toString(),shop);
        builder.environment().clear();
        builder.environment().putAll(node.getValues());
        builder.environment().put("JADV_TEST_PG_CLUSTER",store.get("JADV_TEST_PG_CLUSTER"));
        var child=builder.redirectErrorStream(true).redirectOutput(root.resolve(shop+".log").toFile()).start();
        children.add(child);
        return child;
    }

    /** Shut down only our own JVMs.
     * @param child process to stop
     * @throws InterruptedException if shutdown is interrupted */
    public static void stop(Process child) throws InterruptedException {
        if (!child.isAlive()) return;
        child.destroy();
        if (!child.waitFor(12,TimeUnit.SECONDS)) assertTrue(child.destroyForcibly().waitFor(5,TimeUnit.SECONDS));
    }

    @Override public void close() throws java.io.IOException {
        boolean interrupted=Thread.interrupted();
        var errors=new java.io.IOException("Zone process shutdown not confirmed");
        for (var child:children) {
            try { stop(child); }
            catch (InterruptedException stopped) {
                interrupted=true;
                try { stop(child); }
                catch (InterruptedException | RuntimeException | AssertionError failure) { errors.addSuppressed(failure); }
            } catch (RuntimeException | AssertionError failure) { errors.addSuppressed(failure); }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (errors.getSuppressed().length>0 || children.stream().anyMatch(Process::isAlive)) throw errors;
        Files.delete(marker);
    }
}
