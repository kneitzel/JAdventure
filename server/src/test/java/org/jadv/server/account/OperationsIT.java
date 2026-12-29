package org.jadv.server.account;

import java.net.CookieManager;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.server.ZoneFixture;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.Frontier;
import org.jadv.server.social.Groups;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Administrative changes and competing commands in two real JVMs without an in-process shortcut. */
@Tag("JADV-155")
@EnabledIfEnvironmentVariable(named="JADV_TEST_ZONE_PORT",matches="[0-9]+")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class OperationsIT {
    /** Common population with two competing applicants for the second seat.
     * @param base private endpoint
     * @param port private account listener
     * @return test profile */
    private static ServerSettings configure(ServerSettings base,int port) {
        var values=new java.util.HashMap<>(base.getValues());
        values.put("JADV_ROLES","LOGIN,PLAYERS,SIMULATION,REGISTRY");
        values.put("JADV_WEB_PORT",Integer.toString(port));
        values.put("JADV_GROUP_SIZE","2");
        values.put("JADV_LEVEL_CAPACITY","4");
        return new ServerSettings(values);
    }

    /** Create an isolated player at the entry point of one zone.
     * @param accounts test store
     * @param name test account
     * @param zone assigned zone
     * @return character */
    public static UUID create(Accounts accounts,String name,String zone) {
        var user=accounts.create(name,"visitor-test-only",false,false,name.equals("Berta"));
        var hero=accounts.getHeroes().create(user.id(),name,"human","paladin").id();
        accounts.getPositions().save(Map.of(hero,new de.jadventure.world.simulation.facade.Party.Location(zone,Frontier.ROAD)),Map.of());
        return hero;
    }

    /** Open and enter play.
     * @param settings endpoint
     * @param name account
     * @param hero local visit
     * @return real public connection
     * @throws Exception on login failure */
    public static AccountConnection join(ServerSettings settings,String name,UUID hero) throws Exception {
        var socket=new AccountConnection(NodeSettings.read(settings).self().game());
        assertEquals("ready",socket.send("hello").operation());
        assertEquals("account",socket.send("login",name,"visitor-test-only","","").operation());
        var reply=socket.send("enter",Roster.command("","",hero));
        assertEquals("roster",reply.operation(),reply.message());
        return socket;
    }

    /** Observe the common invitation before opening the gate.
     * @param socket invitee
     * @return acceptance command with displayed revision
     * @throws Exception if the offer is absent */
    private static com.google.protobuf.Struct accept(AccountConnection socket) throws Exception {
        var view=socket.social(data("action","read")).special();
        return data("action","accept","groupRevision",text(view,"groupRevision"),
                "key",text(rows(view,"offers").getFirst(),"key"));
    }

    /** Both invitees answer on the same base. The loser must see a conflict.
     * @param a leader
     * @param b first recipient
     * @param c second recipient
     * @throws Exception if any request fails */
    private static void race(AccountConnection a,AccountConnection b,AccountConnection c) throws Exception {
        assertNotNull(b.social(data("action","ignore","name","ALWIN")).special());
        assertNull(a.social(data("action","invite","name","Berta")).special());
        assertNotNull(b.social(data("action","unignore","name","Alwin")).special());
        for (String name:new String[]{"Berta","Clara"}) {
            var response=a.social(data("action","invite","name",name));
            assertNotNull(response.special(),response.message());
        }
        var first=accept(b);
        var second=accept(c);
        assertEquals(text(first,"groupRevision"),text(second,"groupRevision"));
        var gate=new java.util.concurrent.CyclicBarrier(2);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var one=pool.submit(()->{ gate.await(3,java.util.concurrent.TimeUnit.SECONDS); return b.social(first); });
            var two=pool.submit(()->{ gate.await(3,java.util.concurrent.TimeUnit.SECONDS); return c.social(second); });
            assertNotEquals(one.get().special()==null,two.get().special()==null);
        }
        var group=a.social(data("action","read")).special();
        assertEquals(2,rows(group,"members").size());
        assertNull(a.social(data("action","dissolve","groupRevision",text(first,"groupRevision"))).special());
        assertEquals(2,rows(a.social(data("action","read")).special(),"members").size());
        if (rows(group,"members").stream().noneMatch(m->text(m,"name").equals("Berta"))) {
            assertNotNull(a.social(data("action","dissolve")).special());
            assertNotNull(a.social(data("action","invite","name","Berta")).special());
            assertNotNull(b.social(accept(b)).special());
        }
        assertNotNull(a.social(data("action","chat","channel","GROUP","name","","body","LiveTest")).special());
        boolean message=false,vitals=false;
        for (int i=0;i<30 && !(message && vitals);i++) {
            Thread.sleep(150);
            var view=b.social(data("action","read")).special();
            message|=rows(view,"messages").stream().anyMatch(m->text(m,"body").equals("LiveTest"));
            vitals|=rows(view,"members").stream().anyMatch(m->text(m,"name").equals("Alwin")
                    && m.containsFields("vitals") && !m.containsFields("x") && !m.containsFields("y"));
        }
        assertTrue(message,"Gruppennachricht fehlt");
        assertTrue(vitals,"Zustand fehlt");
    }

    /** One authenticated account-web session exercising the deployed forms. */
    @lombok.RequiredArgsConstructor
    public static final class Browser {
        /** Cookie-preserving test transport. */
        private final HttpClient web;
        /** Operations endpoint. */
        private final String page;
        /** Session-bound form token. */
        private String csrf="";

        /** Build a request bound to the latest login and form.
         * @param path local URL
         * @param form submitted fields or null
         * @return request for inspection or deliberate reply loss */
        private HttpRequest submit(String path,String form) {
            var builder=HttpRequest.newBuilder(URI.create(path)).timeout(java.time.Duration.ofSeconds(10));
            if (form!=null) builder.header("Content-Type","application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("csrf="+csrf+"&"+form));
            return builder.build();
        }

        /** Real HTTP request with bounded wait.
         * @param path local URL
         * @param form submitted fields or null
         * @param status expected HTTP result
         * @return response body
         * @throws Exception on transport failure */
        public String request(String path,String form,int status) throws Exception {
            var answer=web.send(submit(path,form),HttpResponse.BodyHandlers.ofString());
            assertEquals(status,answer.statusCode());
            var token=java.util.regex.Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"").matcher(answer.body());
            if (token.find()) csrf=token.group(1);
            return answer.body();
        }

        /** Resolve a posted operation from the escaped receipt.
         * @param fields command fields
         * @return operation key
         * @throws Exception on missing preview */
        public String preview(String fields) throws Exception {
            var answer=request(page,"action=preview&reason=Testfall&"+fields,200);
            var match=java.util.regex.Pattern.compile("VORSCHAU · ([a-f0-9-]{36})").matcher(answer);
            assertTrue(match.find());
            return match.group(1);
        }

        /** Repeat confirmation after the first command has completed.
         * @param fields command
         * @return operation key
         * @throws Exception on rejection or missing delivery */
        public String perform(String fields) throws Exception {
            String id=preview(fields);
            String submit="action=confirm&confirm=yes&id="+id;
            assertTrue(request(page,submit,200).contains("AUSSTEHEND · "+id));
            for (int i=0;i<50;i++) {
                Thread.sleep(150);
                var view=request(page,"action=status&id="+id,200);
                if (view.contains("AUSGEFÜHRT · "+id)) {
                    assertTrue(request(page,submit,200).contains("AUSGEFÜHRT · "+id));
                    return id;
                }
            }
            throw new AssertionError("Fehlende Ausführung "+fields);
        }

        /** Build the real form for a currently observed remote activation.
         * @param revision expected local control number
         * @return posted target fields
         * @throws Exception if the report fails to converge */
        private String scope(int revision) throws Exception { return scope("grenzland",revision); }

        /** Obtain the precise release for a test operation.
         * @param route name from the installation
         * @param revision expected local control number
         * @return form fields
         * @throws Exception if the report fails to converge */
        public String scope(String route,int revision) throws Exception {
            var pattern=java.util.regex.Pattern.compile("Aktivierung ([a-f0-9-]{36}) · Besitz ([0-9]+) · Steuerung "+revision);
            for (int i=0;i<50;i++) {
                var view=request(page,null,200);
                var index=view.indexOf("<h2>"+route+"</h2>");
                assertTrue(index>=0);
                var match=pattern.matcher(view.substring(index,view.indexOf("</article>",index)));
                if (match.find()) return "route="+route+"&activation="+match.group(1)+"&term="+match.group(2)+"&revision="+revision;
                Thread.sleep(150);
            }
            throw new AssertionError("Fehlende Betriebsprobe");
        }

        /** Configure both processes, exercise remote control and close an explicit trace.
         * @param f private deployment
         * @param remote not-yet-started process
         * @throws Exception on failed comparison, wrong target or missing audit */
        private void operate(ZoneFixture f,ServerSettings remote) throws Exception {
            var base="verb=SETTINGS&revision=0&argument=false,true,37";
            var first=preview(base);
            var late=preview(base);
            var confirm="action=confirm&confirm=yes&id=";
            assertTrue(request(page,confirm+first,200).contains("SOLL · "+first));
            assertTrue(request(page,confirm+late,200).contains("VERALTET · "+late));
            assertTrue(request(page,null,200).contains("unbekannt · ausstehend · keine Probe"));
            f.launch(remote,true);
            for (int i=0;i<50;i++) {
                if (request(page,null,200).split("Ist 1 · bestätigt",-1).length==3) break;
                Thread.sleep(150);
            }
            assertEquals(3,request(page,null,200).split("Ist 1 · bestätigt",-1).length);
            String instance="&argument=grenzland%401";
            var target=scope(0);
            perform(target+"&verb=PAUSE"+instance);
            assertTrue(request(page,null,200).contains("grenzland@1 Pause"));
            perform(scope(1)+"&verb=RESUME"+instance);
            // Discard the first confirmation without reading its receipt. Check independent control progress.
            String recheck=preview(scope(2)+"&verb=RECHECK");
            web.send(submit(page,confirm+recheck),HttpResponse.BodyHandlers.discarding());
            String advanced=scope(3);
            assertTrue(request(page,confirm+recheck,200).contains("AUSGEFÜHRT · "+recheck));
            var trace=perform(advanced+"&verb=TRACE"+instance);
            perform(scope(4)+"&verb=FINISH&argument="+trace);
            request(page,"action=export&id="+trace,400);
            var file=request(page,"action=export&id="+trace+"&reason=SECRET_MARKER",200);
            assertTrue(file.contains("Lücke nach Ende"));
            for (String secret:new String[]{"SECRET_MARKER","manager-test-only","Berta","Testfall",csrf})
                assertFalse(file.contains(secret));
            var details=request(page,"action=detail&route=grenzland&reason=Messung",200);
            assertTrue(details.contains("Schrittdauer") && details.contains("Sicherungsalter") && details.contains("Verlauf"));
            var sample=java.util.regex.Pattern.compile("Probe ([0-9]{13})").matcher(details);
            assertTrue(sample.find());
            var selected="action=detail&route=grenzland&reason=Messung&sample=";
            assertTrue(request(page,selected+sample.group(1),200).contains("Schrittdauer"));
            request(page,selected+"1",400);
            assertTrue(request(page,confirm+preview("verb=SETTINGS&revision=1&argument=false,false,35"),200)
                    .contains("Sollfassung 2"));
        }
    }

    /** Observe both sides of storage recovery through committed operating data.
     * @param db disposable booking database
     * @param blocked expect a live incident and no new admissions
     * @throws Exception on absent or inconsistent recovery */
    private static void storage(java.sql.Connection db,boolean blocked) throws Exception {
        try (var q=db.prepareStatement("""
                SELECT summary, EXISTS (SELECT 1 FROM accounts.warning w WHERE w.activation=s.activation
                    AND w.category='STORAGE' AND w.resolved IS NULL)
                FROM accounts.sample s WHERE destination='drachenwiese' ORDER BY observed DESC FETCH FIRST ROW ONLY
                """)) {
            for (int attempt=0;attempt<120;attempt++) {
                try (var r=q.executeQuery()) {
                    if (r.next() && r.getBoolean(2)==blocked && r.getString(1).contains("Aufnahme "+!blocked)) return;
                }
                Thread.sleep(100);
            }
        }
        fail("Missing storage transition");
    }

    /** Force a failed group commit, recover the original token and retire the visit during another interruption.
     * @param f disposable booking database
     * @param a public endpoint
     * @param hero local visitor
     * @throws Exception on lost binding or missing withdrawal */
    private static void interrupted(ZoneFixture f,ServerSettings a,UUID hero) throws Exception {
        var address=NodeSettings.read(a).self().game();
        String token;
        try (var socket=new AccountConnection(address)) {
            socket.send("hello");
            token=socket.send("login","Dietrich","visitor-test-only","","").token();
            assertEquals("roster",socket.send("enter",Roster.command("","",hero)).operation());
        }
        String block="ALTER TABLE accounts.fellowship ADD CONSTRAINT paused CHECK(revision<0) NOT VALID";
        String release="ALTER TABLE accounts.fellowship DROP CONSTRAINT paused";
        try (var db=ZoneFixture.connect(f.store);var q=db.createStatement();var retry=new AccountConnection(address)) {
            retry.send("hello");
            for (int i=0;i<60;i++) {
                boolean absent;
                try (var r=q.executeQuery("SELECT roster FROM accounts.fellowship WHERE id=1")) {
                    assertTrue(r.next());
                    absent=!Groups.Codec.restore(java.time.Clock.systemUTC(),2,r.getString(1)).connected(hero);
                }
                if (absent) break;
                Thread.sleep(100);
            }
            q.execute(block);
            assertNotEquals("account",retry.send("resume","","","",token).operation());
            q.execute(release);
            assertEquals("account",retry.send("resume","","","",token).operation());
            q.execute(block);
            assertEquals("roster",retry.send("leave",Roster.command("","",hero)).operation());
            storage(db,true);
            q.execute(release);
            storage(db,false);
            assertEquals("roster",retry.send("enter",Roster.command("","",hero)).operation());
            assertEquals("signedOut",retry.send("logout").operation());
        }
    }

    /** A removed and subsequently restored flag cannot restore the old inspection grant.
     * @throws Exception on failure of either packaged process */
    @Test void coordinate() throws Exception {
        int port;
        try (var free=new ServerSocket(0)) { port=free.getLocalPort(); }
        String base="http://127.0.0.1:"+port;
        try (var f=new ZoneFixture(Path.of(System.getenv("JADV_TEST_ZONE_DIR")));
             var web=HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            var a=configure(f.meadow,port);
            var b=configure(f.frontier,0);
            f.launch(a,true,"--migrate");
            var accounts=new Accounts(new Database(a,false));
            accounts.create("Manager","manager-test-only",false,true,false);
            var first=create(accounts,"Alwin","drachenwiese");
            var second=create(accounts,"Berta","grenzland");
            try (var db=ZoneFixture.connect(f.store);var trip=db.prepareStatement(
                    "INSERT INTO game_world.journey VALUES(?,?,'drachenwiese','grenzland',17.5,15,0,1)")) {
                trip.setObject(1,second);
                trip.setObject(2,UUID.randomUUID());
                trip.executeUpdate();
            }
            var third=create(accounts,"Clara","drachenwiese");
            var visitor=create(accounts,"Dietrich","drachenwiese");
            var id=accounts.authenticate("Berta","visitor-test-only").id();
            f.launch(a,true);
            var browser=new Browser(web,base+"/admin/operations");
            browser.request(base+"/",null,200);
            browser.request(base+"/login","login=Manager&password=manager-test-only",303);
            browser.request(base+"/admin",null,200);
            browser.operate(f,b);
            interrupted(f,a,visitor);
            try (var leader=join(a,"Alwin",first);var target=join(b,"Berta",second);var other=join(a,"Clara",third)) {
                race(leader,target,other);
                var enable=data("action","enable");
                assertNotNull(target.wizard(enable).special());
                String flags="id="+id+"&active=on&authority=";
                browser.request(base+"/admin/flags",flags+"0",303);
                browser.request(base+"/admin/flags",flags+"0&wizard=on",400);
                browser.request(base+"/admin/flags",flags+"1&wizard=on",303);
                assertNull(target.wizard(data("action","inspect","offset",0)).special());
                assertNotNull(target.wizard(enable).special());
            }
        }
    }
}
