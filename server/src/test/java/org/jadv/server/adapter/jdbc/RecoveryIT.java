package org.jadv.server.adapter.jdbc;

import java.net.CookieManager;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.server.LoadSeed;
import org.jadv.server.TakeoverCrash;
import org.jadv.server.ZoneFixture;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.OperationsIT;
import org.jadv.server.cluster.Registry;
import org.jadv.server.cluster.TakeoverIT;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.config.StoreProfiles;
import org.jadv.server.content.Frontier;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.recovery.RecoveryInventory;
import org.jadv.server.recovery.RecoverySet;
import org.jadv.server.recovery.StoreCopy;
import org.jadv.server.reward.Rewards;
import org.jadv.server.trade.BuybackProbe;
import org.jadv.server.trade.MarketProbe;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the packaged operator path against separate databases on the isolated runner. */
@Tag("JADV-156")
@EnabledIfEnvironmentVariable(named="JADV_TEST_ZONE_PORT",matches="[0-9]+")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class RecoveryIT {
    /** One independent source and destination per case. */
    private enum Setup {
        /** Closed file. */ FILE,
        /** Standalone PostgreSQL. */ SERVICE,
        /** Two simulations and the directory on db1. */ SHARED,
        /** A single process running residents across two targets. */ RESIDENT,
        /** Two simulations, a content store and a dedicated registry. */ SPLIT
    }

    /** Create only in the independently verified runner and verify every new endpoint.
     * @param fixture running test cluster
     * @param name test constant
     * @param values profile being provisioned
     * @param prefix database role prefix
     * @throws IllegalArgumentException on incorrect provisioning
     * @throws Exception on wrong deployment or nonempty store */
    private static void fresh(ZoneFixture fixture,String name,Map<String,String> values,String prefix) throws Exception {
        assertTrue(name.matches("recovery_[a-z_]+"));
        try (var db=fixture.administrator();var sql=db.createStatement()) {
            sql.execute("CREATE DATABASE "+name);
        }
        var admin=new HashMap<>(fixture.store);
        admin.put("JADV_DB_URL",admin.get("JADV_DB_URL").replace("/jadv_test","/"+name));
        LoadSeed.disposable(admin,true);
        var profile=ZoneFixture.restricted(admin,name,name+"_role");
        LoadSeed.disposable(profile,true);
        for (String part:java.util.List.of("URL","USER","PASSWORD"))
            values.put(prefix+"_"+part,profile.get("JADV_DB_"+part));
    }

    /** Obtain an unprivileged ephemeral listener port.
     * @return released TCP port
     * @throws Exception on binding failure */
    private static int port() throws Exception {
        try (var free=new ServerSocket(0)) { return free.getLocalPort(); }
    }

    /** Prepare a fresh file or private databases, preserving the original configured route identities.
     * @param fixture isolated deployment
     * @param setup test profile
     * @param root test directory
     * @param name source or destination
     * @return primary profile
     * @throws Exception on failed provisioning */
    private static ServerSettings configure(ZoneFixture fixture,Setup setup,Path root,String name) throws Exception {
        String prefix="recovery_"+name+"_"+setup.name().toLowerCase(java.util.Locale.ROOT);
        var values=new HashMap<String,String>();
        if (setup==Setup.SHARED || setup==Setup.SPLIT || setup==Setup.RESIDENT) {
            values.putAll(fixture.meadow.getValues());
            values.put("JADV_ROLES","LOGIN,PLAYERS,SIMULATION,REGISTRY");
            // Accelerating the refund clock leaves the real destination's unused first seat until its normal expiry.
            if (setup==Setup.SHARED) values.put("JADV_LEVEL_CAPACITY","2");
            if (setup==Setup.SHARED) values.remove("JADV_REGISTRY_URL");
            else {
                if (setup==Setup.RESIDENT) {
                    values.put("JADV_RESIDENTS","drachenwiese/west@drachenwiese,grenzland/east@drachenwiese");
                    values.remove("JADV_REGISTRY_URL");
                } else {
                    values.put("JADV_RESIDENTS","drachenwiese/west@drachenwiese");
                    fresh(fixture,prefix+"_registry",values,"JADV_REGISTRY");
                }
                fresh(fixture,prefix+"_content",values,"JADV_DB2");
                values.put("JADV_TARGET_LEVELS","grenzland=db2");
            }
        } else {
            values.put("JADV_MODE","STANDALONE");
            values.put("JADV_PORT",Integer.toString(port()));
            if (setup==Setup.FILE) {
                values.put("JADV_DB_PROFILE","h2");
                values.put("JADV_DB_PATH",root.resolve(prefix).toString());
            } else values.putAll(fixture.store);
        }
        if (setup!=Setup.FILE) fresh(fixture,prefix,values,"JADV_DB");
        values.put("JADV_WEB_PORT",Integer.toString(port()));
        return new ServerSettings(values);
    }

    /** Share data profiles without sharing a transport identity.
     * @param fixture checked deployment
     * @param primary current data targets
     * @return matching second process */
    private static ServerSettings other(ZoneFixture fixture,ServerSettings primary) {
        var values=new HashMap<>(primary.getValues());
        for (String key:java.util.List.of("JADV_PORT","JADV_WEB_PORT","JADV_SERVER_ID","JADV_SERVER_NAME","JADV_INTERNAL_KEY"))
            values.put(key,fixture.frontier.getValues().get(key));
        return new ServerSettings(values);
    }

    /** Authenticate a new operator session with its own CSRF token.
     * @param web dedicated cookie jar
     * @param base primary web address
     * @return signed-in operator
     * @throws Exception on denied access */
    private static OperationsIT.Browser manager(HttpClient web,String base) throws Exception {
        var browser=new OperationsIT.Browser(web,base+"/admin/operations");
        browser.request(base+"/",null,200);
        browser.request(base+"/login","login=Manager&password=manager-test-only",303);
        browser.request(base+"/admin",null,200);
        return browser;
    }

    /** Use the real browser form and its current authority and CSRF token.
     * @param source running primary
     * @param unit scope of the operation
     * @param route observed activation
     * @param revision maintenance edition
     * @return original receipt
     * @throws Exception on failed authorization or missing confirmation */
    private static String announce(ServerSettings source,String unit,String route,int revision) throws Exception {
        String base="http://127.0.0.1:"+source.getValues().get("JADV_WEB_PORT");
        try (var web=HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            var browser=manager(web,base);
            String change=unit.equals("DEPLOYMENT")?"COMMON":"COMPATIBLE";
            var id=browser.preview(browser.scope(route,0)+"&verb=MAINTAIN&lead=3&unit="+unit+"&upgrade="+change+"&edition="+revision);
            String answer=browser.request(base+"/admin/operations","action=confirm&confirm=yes&id="+id,200);
            assertTrue(answer.contains("SOLL · "+id));
            assertTrue(answer.contains("ANGEKÜNDIGT"));
            return id;
        }
    }

    /** Add operator access only to offline commands.
     * @param profile original or isolated deployment
     * @param approval verified generation or null
     * @return restricted command environment */
    private static ServerSettings operator(ServerSettings profile,UUID approval) {
        var env=new HashMap<>(profile.getValues());
        env.put("JADV_RECOVERY_USER","Manager");
        env.put("JADV_RECOVERY_PASSWORD","manager-test-only");
        env.put("JADV_RECOVERY_REASON","Test ohne externe Folgen");
        if (approval!=null) {
            env.put("JADV_RECOVERY_APPROVAL",approval.toString());
        }
        return new ServerSettings(env);
    }

    /** Wait for an acknowledged automatic shutdown, never kill to satisfy the assertion.
     * @param node affected process
     * @throws Exception on unsuccessful stop */
    private static void stopped(Process node) throws Exception {
        assertTrue(node.waitFor(20,TimeUnit.SECONDS));
        assertEquals(0,node.exitValue());
    }

    /** Persistent consequences seeded before the interruption.
     * @param hero traveller
     * @param buyer rewarded character
     * @param attempt paid victory
     * @param cart merchant receipt */
    private record Stock(UUID hero,UUID buyer,UUID attempt,String cart) {
        /** Add real inventory, claims, a wallet, expiry times and single-use receipts.
         * @param accounts isolated repository
         * @return identities to compare on the new stores
         * @throws Exception on inconsistent initial state */
        static Stock seed(Accounts accounts) throws Exception {
            var db=accounts.getDatabase();
            var user=accounts.create("Walker","walker-test-only",false,false,false);
            var hero=accounts.getHeroes().create(user.id(),"Winta","human","paladin").id();
            accounts.getPositions().save(Map.of(hero,new de.jadventure.world.simulation.facade.Party.Location("drachenwiese",Frontier.ROAD)),Map.of());
            db.transaction(c->Rewards.money(c,hero,5));
            var owner=accounts.create("Vendor","vendor-test-only",false,false,false);
            var seller=accounts.getHeroes().create(owner.id(),"Vera","human","paladin").id();
            BuybackProbe.sell(db,seller);
            var buyer=accounts.getHeroes().create(owner.id(),"Berta","human","paladin").id();
            var attempt=UUID.randomUUID();
            assertTrue(db.transaction(c->Rewards.book(c,TakeoverCrash.victory(buyer,attempt),
                    101,System.currentTimeMillis(),new java.util.Random(1))).fresh());
            var proposal=accounts.getMarket().respond(buyer,"smith",MarketProbe.preview(MarketProbe.line("ore",1)),System.currentTimeMillis());
            var paid=accounts.getMarket().respond(buyer,"smith",MarketProbe.pay(proposal),System.currentTimeMillis());
            assertEquals("paid",org.jadv.protocol.extension.Wizard.text(paid,"state"));
            return new Stock(hero,buyer,attempt,org.jadv.protocol.extension.Wizard.text(proposal,"key"));
        }

        /** Replay the already rewarded encounter and check the exact purchase and fare.
         * @param settings released destination
         * @param trip old receipt or null in standalone mode
         * @throws Exception on changed or duplicated effects */
        void verify(ServerSettings settings,AccountPacket trip) throws Exception {
            var db=new Database(settings,false);
            try {
                assertFalse(db.transaction(c->Rewards.book(c,TakeoverCrash.victory(buyer,attempt),
                        101,System.currentTimeMillis(),new java.util.Random(2))).fresh());
                assertNotNull(new Accounts(db).getPossessions().receipt(buyer,"cart-"+cart));
                assertEquals(71,db.transaction(c->Rewards.money(c,buyer,0)).longValue());
                assertEquals(trip==null?5:4,db.transaction(c->Rewards.money(c,hero,0)).longValue());
                db.transaction(c->{
                    try (var sql=c.createStatement()) {
                        for (var entry:Map.of("claim",2,"victory",1,"buyback",3).entrySet())
                            try (var row=sql.executeQuery("SELECT count(*) FROM game_world."+entry.getKey())) {
                                assertTrue(row.next());
                                assertEquals(entry.getValue(),row.getInt(1));
                            }
                        if (trip!=null) try (var row=sql.executeQuery("SELECT count(*) FROM zone_store.passage WHERE status='ARRIVED'")) {
                            assertTrue(row.next());
                            assertEquals(1,row.getInt(1));
                        }
                    }
                    return null;
                });
            } finally { db.release(); }
        }
    }

    /** Exercise a paid departure spanning the confirmed announcement.
     * @param fixture running test pair
     * @param source origin
     * @param hero travelling character
     * @param revision current maintenance edition
     * @return used credential for a later replay
     * @throws Exception on refusal, missing notice or unwanted expiry */
    private static AccountPacket travel(ZoneFixture fixture,ServerSettings source,UUID hero,int revision) throws Exception {
        try (var client=TakeoverIT.open(source);var dest=TakeoverIT.open(other(fixture,source))) {
            assertEquals("account",client.send("login","Walker","walker-test-only","","").operation());
            assertEquals("roster",client.send("enter",Roster.command("","",hero)).operation());
            var paid=client.depart(Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero),1);
            assertEquals("destination",paid.operation());
            announce(source,"DEPLOYMENT","grenzland",revision);
            assertEquals("account",dest.arrive(paid.token(),paid.roster()).operation());
            for (int i=0;i<20;i++) {
                if (dest.send("frame").play().frame().notice().contains("Wartung")) return paid;
                Thread.sleep(100);
            }
            throw new AssertionError("Fehlende Wartungsmeldung");
        }
    }

    /** Check the original after verification without modifying a source file.
     * @param settings source still under the deployment barrier
     * @return file hash or canonical ledger and assignment observations
     * @throws Exception on missing or inconsistent state */
    private static Object original(ServerSettings settings) throws Exception {
        if (settings.getValues().containsKey("JADV_DB_PATH"))
            return RecoverySet.digest(Path.of(settings.getValues().get("JADV_DB_PATH")+".mv.db"));
        var db=new Database(settings,false);
        try (var registry=settings.getMode()==ServerSettings.Mode.CLUSTER?new Registry(db,NodeSettings.read(settings)):null) {
            return new RecoveryInventory(db,registry).inspect(false);
        } finally { db.release(); }
    }

    /** Use a supported offline command against a provably invalid copy.
     * @param fixture running test system
     * @param target fresh destination
     * @param directory current set
     * @param older prior offline content
     * @throws Exception on false confirmation or unexpected changes */
    private static void damage(ZoneFixture fixture,ServerSettings target,Path directory,Path older) throws Exception {
        var member=directory.resolve("db2.dump");
        var temp=directory.resolveSibling("detached");
        Files.move(member,temp);
        fixture.launch(target,false,"--verify-set="+directory);
        Files.copy(older,member);
        assertNotEquals(-1L,Files.mismatch(member,temp));
        fixture.launch(operator(target,null),false,"--restore="+directory);
        Files.move(temp,member,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Path code;
        try (var files=Files.list(directory.resolve("runtime/app"))) { code=files.findFirst().orElseThrow(); }
        Files.move(code,temp);
        fixture.launch(target,false,"--verify-set="+directory);
        Files.move(temp,code);
        var marker=directory.resolve("COMPLETE");
        var hash=Files.readString(marker);
        Files.writeString(marker,"0".repeat(64));
        fixture.launch(target,false,"--verify-set="+directory);
        Files.writeString(marker,hash);
        var changed=new HashMap<>(target.getValues());
        changed.put("JADV_TARGET_LEVELS","grenzland=db1");
        fixture.launch(new ServerSettings(changed),false,"--verify-set="+directory);
        fixture.launch(target,true,"--verify-set="+directory);
    }

    /** Force an overdue paid passage on a suspended origin and demand exactly one refund.
     * @param fixture running pair
     * @param source meadow server
     * @param process original boot
     * @param hero traveller with five coins
     * @param visitors substitute occupants arriving before maintenance
     * @return restarted origin
     * @throws Exception on missing refund, early release or failed restart */
    private static Process refund(ZoneFixture fixture,ServerSettings source,Process process,UUID hero,Map<String,UUID> visitors) throws Exception {
        String base="http://127.0.0.1:"+source.getValues().get("JADV_WEB_PORT");
        try (var client=TakeoverIT.open(source);var web=HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            assertEquals("account",client.send("login","Walker","walker-test-only","","").operation());
            assertEquals("roster",client.send("enter",Roster.command("","",hero)).operation());
            assertEquals("destination",client.depart(Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero),1).operation());
            try (var first=OperationsIT.join(source,"Lena",visitors.get("Lena"));
                    var second=OperationsIT.join(source,"Marta",visitors.get("Marta"))) {
                assertNotNull(first.send("frame").play());
                assertNotNull(second.send("frame").play());
                var page=base+"/admin/operations";
                var browser=manager(web,base);
                browser.perform(browser.scope("drachenwiese",0)+"&verb=PAUSE&argument=drachenwiese%401");
                var id=browser.preview(browser.scope("drachenwiese",1)
                        +"&verb=MAINTAIN&lead=2&unit=SERVER&upgrade=COMPATIBLE&edition=2");
                assertTrue(browser.request(page,"action=confirm&confirm=yes&id="+id,200).contains("SOLL · "+id));
                try (var c=ZoneFixture.connect(source.getValues());var sql=c.createStatement()) {
                    assertEquals(1,sql.executeUpdate("UPDATE zone_store.passage SET arrival=arrival-60000 WHERE status='PENDING'"));
                }
                stopped(process);
                fixture.launch(operator(source,null),true,"--reopen="+id);
            }
            try (var c=ZoneFixture.connect(source.getValues());var sql=c.createStatement();var row=sql.executeQuery("""
                    SELECT balance FROM zone_store.passage p JOIN game_world.wallet w ON p.hero=w.hero_id
                    WHERE p.status='RETURNED' AND p.proof IS NULL AND p.resume IS NULL
                    """)) {
                assertTrue(row.next());
                assertEquals(5,row.getLong(1));
                assertFalse(row.next());
            }
        }
        return fixture.launch(source,true);
    }

    /** Verify that a single affected route can retire while the host remains available.
     * @param fixture running test deployment
     * @param primary meadow listener
     * @param secondary other host
     * @param resident also stop and release just the additional route
     * @return replacement process
     * @throws Exception on incomplete release or admission under the barrier */
    private static Process partial(ZoneFixture fixture,ServerSettings primary,Process secondary,boolean resident) throws Exception {
        if (resident) {
            var id=announce(primary,"INSTANCE","drachenwiese/west",0);
            var booking=new Database(primary,false);
            try (var registry=new Registry(booking,NodeSettings.read(primary))) {
                long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);
                while (!registry.getDirectory().control(c->{
                    try (var sql=c.createStatement();var r=sql.executeQuery(
                            "SELECT phase FROM zone_registry.zone WHERE zone='drachenwiese/west'")) {
                        return r.next() && r.getString(1).equals("STOPPED");
                    }
                })) {
                    assertTrue(System.nanoTime()<end);
                    Thread.sleep(100);
                }
            } finally { booking.release(); }
            fixture.launch(operator(primary,null),true,"--reopen="+id);
        }
        var remote=other(fixture,primary);
        var id=announce(primary,"SERVER","grenzland",resident?2:0);
        try (var denied=TakeoverIT.open(remote);var local=TakeoverIT.open(primary)) {
            assertEquals("error",denied.send("login","Walker","walker-test-only","","").operation());
            assertEquals("account",local.send("login","Walker","walker-test-only","","").operation());
            assertEquals("signedOut",local.send("logout").operation());
        }
        stopped(secondary);
        fixture.launch(remote,false);
        fixture.launch(primary,true,"--check-ready");
        fixture.launch(remote,false,"--check-ready");
        var standalone=new HashMap<>(fixture.store);
        for (var key:java.util.List.of("JADV_DB_URL","JADV_DB_USER","JADV_DB_PASSWORD"))
            standalone.put(key,primary.getValues().get(key));
        standalone.put("JADV_MODE","STANDALONE");
        fixture.launch(operator(new ServerSettings(standalone),null),false,"--reopen="+id);
        try (var client=TakeoverIT.open(primary)) {
            assertEquals("account",client.send("login","Walker","walker-test-only","","").operation());
            assertEquals("signedOut",client.send("logout").operation());
        }
        fixture.launch(operator(primary,null),true,"--reopen="+id);
        return fixture.launch(remote,true);
    }

    /** Require the expected completion message and retain only the public status.
     * @param fixture running test system
     * @param setup case label
     * @param expected completed operation
     * @throws java.io.IOException on missing process output */
    private static void report(ZoneFixture fixture,Setup setup,String expected) throws java.io.IOException {
        var prefix="JAdventure · "+expected+" · Satz ";
        var status=fixture.latestLog().lines().filter(line->line.startsWith(prefix)).findFirst().orElseThrow();
        assertTrue(status.contains("mögliche Verlustspanne"));
        System.out.println(setup+" "+status);
    }

    /** Require all three planned writers, including the two residents, to run on one boot.
     * @param settings single-host setup with two data stores
     * @return verified boot
     * @throws Exception on missing or misplaced simulations */
    private static UUID residents(ServerSettings settings) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(16);
        var expected=Map.of("drachenwiese","db1","drachenwiese/west","db1","grenzland/east","db2");
        try (var c=ZoneFixture.connect(settings.getValues());var sql=c.createStatement()) {
            while (true) {
                var ready=new HashMap<String,String>();
                var boots=new java.util.HashSet<UUID>();
                try (var rows=sql.executeQuery("SELECT zone,target,boot FROM zone_registry.zone WHERE phase='READY' AND step_ns>0")) {
                    while (rows.next()) {
                        ready.put(rows.getString(1),rows.getString(2));
                        boots.add(rows.getObject(3,UUID.class));
                    }
                }
                if (ready.equals(expected)) {
                    assertEquals(1,boots.size());
                    return java.util.Objects.requireNonNull(boots.iterator().next());
                }
                assertTrue(System.nanoTime()<end,ready.toString());
                Thread.sleep(100);
            }
        }
    }

    /** Disconnect a starting process while its permission check waits for our row lock.
     * @param settings isolated standalone PostgreSQL service
     * @throws Exception on timeout, a separate lock session or a surviving startup */
    private static void interruptStart(ServerSettings settings) throws Exception {
        var starting=new Database(settings,false);
        try (var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var c=ZoneFixture.connect(settings.getValues());var sql=c.createStatement()) {
            starting.retain();
            c.setAutoCommit(false);
            Maintenance.read(c,true);
            var attempt=workers.submit(starting::allowStart);
            long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (true) {
                try (var row=sql.executeQuery("""
                        SELECT pg_terminate_backend(pid,5000) FROM pg_locks
                        WHERE locktype='advisory' AND database=(SELECT oid FROM pg_database WHERE datname=current_database())
                            AND classid=0 AND objid=1245996121 AND granted AND mode='ExclusiveLock'
                            AND pg_backend_pid()=ANY(pg_blocking_pids(pid))
                        """)) {
                    if (row.next()) {
                        assertTrue(row.getBoolean(1));
                        break;
                    }
                }
                assertTrue(System.nanoTime()<end,"Permission check did not run on the lock session");
                Thread.sleep(25);
            }
            c.rollback();
            var failed=assertThrows(java.util.concurrent.ExecutionException.class,
                    ()->attempt.get(5,java.util.concurrent.TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class,failed.getCause());
        } finally { starting.release(); }
    }

    /** Lose only the exclusive PostgreSQL session, leaving its pool usable.
     * @param settings freshly created standalone database in the verified test cluster
     * @throws Exception on unguarded writes or conflicting grants */
    private static void replace(ServerSettings settings) throws Exception {
        var old=new Database(settings,false);
        var next=new Database(settings,false);
        try {
            old.retain();
            old.allowStart();
            assertTrue(old.checkService());
            try (var c=ZoneFixture.connect(settings.getValues());var sql=c.createStatement();var row=sql.executeQuery("""
                    SELECT pg_terminate_backend(pid,5000) FROM pg_locks
                    WHERE locktype='advisory' AND database=(SELECT oid FROM pg_database WHERE datname=current_database())
                        AND classid=0 AND objid=1245996121 AND granted AND mode='ExclusiveLock'
                    """)) {
                assertTrue(row.next() && row.getBoolean(1));
                assertFalse(row.next());
            }
            next.retain();
            next.allowStart();
            assertThrows(java.sql.SQLException.class,()->old.transaction(c->{
                throw new AssertionError("Previous writer was admitted");
            }));
            assertFalse(old.checkService());
            assertEquals(1,next.transaction(c->1).intValue());
        } finally {
            old.release();
            next.release();
        }
    }

    /** Make the backup and check a cold launch in isolation without touching the old deployment.
     * @param fixture verified disposable runner
     * @param setup topology
     * @param root scratch directory
     * @throws Exception on any observed disagreement */
    private static void exercise(ZoneFixture fixture,Setup setup,Path root) throws Exception {
        System.out.println("Recovery start "+setup);
        var source=configure(fixture,setup,root,"source");
        var target=configure(fixture,setup,root,"copy");
        boolean twoProcesses=setup==Setup.SHARED || setup==Setup.SPLIT;
        fixture.launch(source,true,"--migrate");
        if (setup==Setup.SERVICE) {
            interruptStart(source);
            replace(source);
        }
        var database=new Database(source,false);
        var accounts=new Accounts(database);
        accounts.create("Manager","manager-test-only",false,true,false);
        var stock=Stock.seed(accounts);
        var visitors=new HashMap<String,UUID>();
        if (setup==Setup.SHARED) for (String name:java.util.List.of("Lena","Marta"))
            visitors.put(name,OperationsIT.create(accounts,name,"drachenwiese"));
        var older=root.resolve("db2.dump");
        if (setup==Setup.SPLIT) {
            try (var registry=new Registry(database,NodeSettings.read(source))) {
                new StoreCopy("db2",registry.getTargets().game(StoreProfiles.DatabaseId.DB2)).capture(root);
            }
        }
        var leader=fixture.launch(source,true);
        var boot=setup==Setup.RESIDENT?residents(source):null;
        var second=twoProcesses?fixture.launch(other(fixture,source),true):null;
        if (twoProcesses) second=partial(fixture,source,second,setup==Setup.SPLIT);
        if (setup==Setup.SHARED) leader=refund(fixture,source,leader,stock.hero(),visitors);
        var trip=twoProcesses?travel(fixture,source,stock.hero(),4):null;
        String id=twoProcesses?database.barrier().plan().toString():announce(source,"DEPLOYMENT",setup==Setup.RESIDENT?"drachenwiese":"Einzelserver",0);
        stopped(leader);
        if (twoProcesses) stopped(second);
        if (boot!=null) try (var c=ZoneFixture.connect(source.getValues());var sql=c.createStatement();
                var rows=sql.executeQuery("SELECT destination FROM accounts.shutdown_record WHERE state='GESICHERT'")) {
            var names=new java.util.HashSet<String>();
            while (rows.next()) assertTrue(names.add(rows.getString(1)));
            assertEquals(java.util.Set.of("drachenwiese","drachenwiese/west","grenzland/east"),names);
        }
        fixture.launch(source,false);
        var dir=root.resolve("set-"+setup);
        var operator=operator(source,null);
        if (setup==Setup.SPLIT) {
            for (String change:java.util.List.of("item_receipt SET at_ms=at_ms","passage SET destination=")) {
                boolean receipt=change.startsWith("item");
                for (boolean broken:new boolean[]{true,false}) {
                    try (var c=ZoneFixture.connect(source.getValues());var sql=c.createStatement()) {
                        String query=receipt?"UPDATE game_world."+change+(broken?"+1":"-1"):
                                "UPDATE zone_store."+change+(broken?"'drachenwiese'":"'grenzland'");
                        assertTrue(sql.executeUpdate(query)>0);
                    }
                    if (broken) fixture.launch(operator,false,"--backup="+root.resolve(receipt?"bad-receipt":"bad-trip"));
                }
            }
        }
        if (setup==Setup.FILE) {
            var changed=new HashMap<>(operator.getValues());
            changed.put("JADV_HERO_LIMIT","6");
            fixture.launch(new ServerSettings(changed),false,"--backup="+root.resolve("wrong-settings"));
        }
        if (setup==Setup.SERVICE) try (var busy=ZoneFixture.connect(source.getValues())) {
            assertTrue(busy.isValid(1));
            fixture.launch(operator,false,"--backup="+dir);
            assertTrue(busy.isValid(1));
            assertTrue(Files.notExists(dir));
        }
        fixture.launch(operator,true,"--backup="+dir);
        report(fixture,setup,"Vollständig");
        var set=RecoverySet.open(dir);
        assertEquals(id,set.index().getProperty("state.plan"));
        ZoneFixture.redacted(operator,Files.readString(dir.resolve("manifest.properties")));
        if (setup==Setup.SPLIT) {
            damage(fixture,target,dir,older);
            fixture.launch(operator,false,"--restore="+dir);
        }
        if (setup==Setup.FILE) {
            var file=Path.of(source.getValues().get("JADV_DB_PATH")+".mv.db");
            var saved=Files.move(file,root.resolve("offline-original"));
            try {
                fixture.launch(operator,false,"--restore="+dir);
                fixture.launch(operator,false,"--reopen="+id);
                fixture.launch(source,false);
                Files.move(file,root.resolve("quarantine"));
            } finally { Files.move(saved,file); }
        }
        var before=original(source);
        fixture.launch(operator(target,null),true,"--restore="+dir);
        report(fixture,setup,"Isoliert geprüft · Aufnahme gesperrt");
        fixture.launch(target,false);
        if (setup==Setup.FILE || setup==Setup.SPLIT) {
            for (var command:java.util.List.of("--check-ready","--migrate","--initialize")) fixture.launch(target,false,command);
        }
        fixture.launch(operator(target,null),false,"--reopen="+id);
        fixture.launch(operator(target,null),false,"--approve="+dir);
        if (setup==Setup.SPLIT) {
            fixture.launch(operator(target,UUID.randomUUID()),false,"--approve="+dir);
            var booking=new Database(target,false);
            try (var registry=new Registry(booking,NodeSettings.read(target))) {
                for (var db:java.util.List.of(registry.getDirectory(),booking)) {
                    String table=db==booking?"zone_store.writer":"zone_registry.zone";
                    for (String column:java.util.List.of("revision","term")) {
                        for (String step:new String[]{"+1","-1"}) {
                            db.control(c->{
                                try (var sql=c.createStatement()) {
                                    assertEquals(1,sql.executeUpdate("UPDATE "+table+" SET "+column+"="+column+step+" WHERE zone='grenzland'"));
                                }
                                return null;
                            });
                            if (step.equals("+1")) fixture.launch(operator(target,set.generation()),false,"--approve="+dir);
                        }
                    }
                }
            } finally { booking.release(); }
        }
        fixture.launch(operator(target,set.generation()),true,"--approve="+dir);
        report(fixture,setup,"Administrativ freigegeben");
        assertEquals(before,original(source));
        stock.verify(target,trip);
        var copy=fixture.launch(target,true);
        var remote=twoProcesses?fixture.launch(other(fixture,target),true):null;
        assertTrue(copy.isAlive());
        if (boot!=null) assertNotEquals(boot,residents(target));
        if (remote!=null) {
            try (var old=TakeoverIT.open(other(fixture,target))) {
                assertEquals("expired",old.arrive(trip.token(),trip.roster()).operation());
            }
            ZoneFixture.stop(remote);
        }
        ZoneFixture.stop(copy);
        assertEquals(id,database.barrier().plan().toString());
        fixture.launch(operator,true,"--reopen="+id);
        database.release();
        System.out.println("Recovery passed "+setup);
    }

    /** Verify all five profiles without using an existing cluster.
     * @throws Exception on isolation or comparison failure */
    @Test void recover() throws Exception {
        var root=Path.of(System.getenv("JADV_TEST_ZONE_DIR"));
        try (var fixture=new ZoneFixture(root)) {
            for (var setup:Setup.values()) exercise(fixture,setup,root);
        }
    }
}
