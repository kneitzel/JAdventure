package org.jadv.server.adapter.web;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises real form submissions over the separate local listener. */
@Tag("JADV-37") @Tag("JADV-38") @Tag("JADV-39")
final class AccountWebTest {
    /** Temporary H2 files. */
    @TempDir Path temp;
    /** Live connection pool. */
    private Database database;
    /** Test repository. */
    private Accounts accounts;
    /** Both channels share this service. */
    private Sessions sessions;
    /** Listener on a random port. */
    private AccountWeb web;
    /** Cookie-preserving browser surrogate. */
    private final HttpClient client = HttpClient.newBuilder().cookieHandler(
            new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
    /** Current form value. */
    private String csrf;

    /** Created by JUnit. */
    AccountWebTest() {}

    /** Opens the isolated account site. */
    @BeforeEach
    void start() {
        database = new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("site").toString()));
        database.initialize();
        database.retain();
        accounts = new Accounts(database);
        accounts.create("root","root-test-password",true,true,false);
        sessions = new Sessions(accounts);
        web = new AccountWeb(sessions,Map.of("JADV_WEB_PORT","0"));
        web.start();
    }

    /** Releases listener and client threads. */
    @AfterEach
    void close() {
        try (client; var listener=web) {
            // Close the listener before its client, retaining suppressed cleanup failures.
        } finally {
            if (database!=null) database.release();
        }
    }

    /** Bound each local web exchange.
     * @param path local path
     * @return request builder with a finite response deadline */
    private HttpRequest.Builder builder(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+web.port()+path))
                .timeout(java.time.Duration.ofSeconds(15));
    }

    /**
     * @param path request path
     * @param body form or null for GET
     * @param status expected status
     * @return response markup
     * @throws Exception on transport failure
     */
    private String request(String path,String body,int status) throws Exception {
        var req = builder(path);
        if (body != null) req.header("Content-Type","application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("csrf="+csrf+"&"+body));
        var response = client.send(req.build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(status,response.statusCode());
        assertEquals("no-store",response.headers().firstValue("Cache-Control").orElseThrow());
        var matcher = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"").matcher(response.body());
        if (matcher.find()) csrf = matcher.group(1);
        return response.body();
    }

    /** Checks the two-stage publication on the author-only web route.
     * @throws Exception on invalid HTML, storage or transport failure */
    @Test @Tag("JADV-160")
    void authoring() throws Exception {
        accounts.create("author","author-test-password",false,false,true);
        request("/",null,200);
        request("/world-authoring",null,403);
        request("/login","login=author&password=author-test-password",303);
        assertTrue(request("/world-authoring",null,200).contains("Offline-Map freigeben"));
        var source = java.nio.file.Files.readString(Path.of("..","docs","examples","muehlenweg.json"));
        var encoded = java.net.URLEncoder.encode(source,java.nio.charset.StandardCharsets.UTF_8);
        var checked = request("/world-authoring",
                "action=check&map=hof&level=frei&source=drachenwiese&x=17.5&y=20&document=" + encoded,200);
        assertNull(sessions.getWorlds().getMaps().latest("hof"));
        var proof=Pattern.compile("name=\"draft\" value=\"([^\"]+)\"").matcher(checked);
        assertTrue(proof.find());
        request("/world-authoring","action=apply&draft=" + proof.group(1),200);
        assertEquals(1,sessions.getWorlds().getMaps().latest("hof").revision());
    }

    /**
     * Checks mandatory change, CSRF, logout and registration policy.
     * @throws Exception on transport failure
     */
    @Test
    void personal() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> new AccountWeb(sessions,Map.of("JADV_WEB_HOST","0.0.0.0","JADV_WEB_PORT","0")));
        request("/register",null,200);
        csrf = "invalid";
        request("/register","login=test&password=password-test",403);
        assertEquals(1,accounts.list().size());
        request("/register","login=test&password=password-test",303);
        request("/login","login=root&password=root-test-password",303);
        assertTrue(request("/",null,200).contains("Einmalpasswort"));
        var cross=builder("/logout")
                .header("Content-Type","application/x-www-form-urlencoded").header("Origin","https://other.invalid")
                .POST(HttpRequest.BodyPublishers.ofString("csrf="+csrf)).build();
        assertEquals(403,client.send(cross,HttpResponse.BodyHandlers.discarding()).statusCode());
        assertTrue(request("/",null,200).contains("Abmelden"));
        request("/password","old=root-test-password&password=replacement-password",303);
        assertFalse(request("/",null,200).contains("Einmalpasswort"));
        request("/logout","",303);
        accounts.registrations(false);
        assertTrue(request("/",null,200).contains("Registrierung geschlossen"));
        request("/register","login=blocked&password=password-test",400);
        assertEquals(2,accounts.list().size());
        request("/login","login=test&password=password-test",303);
        assertTrue(request("/",null,200).contains("Abmelden"));
        request("/password","old=password-test&password=changed-password",303);
        assertTrue(accounts.authenticate("test","changed-password").active());
    }

    /**
     * The browser may observe and revoke sessions but never sees their tokens.
     * @throws Exception on HTTP failure
     */
    @Test
    void admin() throws Exception {
        request("/admin",null,403);
        request("/login","login=root&password=root-test-password",303);
        request("/admin",null,403);
        request("/password","old=root-test-password&password=replacement-password",303);
        assertTrue(request("/admin",null,200).contains("Benutzerverwaltung"));
        assertTrue(request("/admin",null,200).contains("Keine Figuren"));
        assertTrue(request("/admin",null,200).contains("/admin/evidence"));
        assertTrue(request("/admin/chat","reason=Fall17&from=1&until=2",200).contains("Chatbelege"));
        assertFalse(request("/admin/chat","reason=&from=1&until=2",400).contains("id=\"metrics\""));
        String missing=java.util.UUID.randomUUID().toString();
        assertTrue(request("/admin/evidence","hero="+missing+"&attempt="+missing+"&reason=Fall17",200).contains("Kein passender Beleg"));
        String create = request("/admin/create","login=sample",200);
        assertTrue(create.startsWith("Einmalpasswort · "));
        var id = accounts.list().stream().filter(u -> u.login().equals("sample")).findFirst().orElseThrow().id();
        String root = accounts.authenticate("root","replacement-password").id().toString();
        request("/admin/flags","id="+root+"&active=on",400);
        request("/admin/flags","id="+id+"&active=on&wizard=on",303);
        assertTrue(accounts.get(id).wizard());
        assertFalse(accounts.get(id).admin());
        assertFalse(request("/admin?q=sample",null,200).contains("<h2>root</h2>"));
        var initial=create.substring("Einmalpasswort · ".length());
        var sample=sessions.login("sample",initial,false).token();
        sessions.password(sample,false,initial,"sample-test-password");
        var attempts=new java.util.concurrent.atomic.AtomicInteger();
        sessions.attach(sample,()->{},()->{
            if (attempts.incrementAndGet()==1) throw new IllegalStateException(new java.sql.SQLException());
        });
        String reset=request("/admin/reset","id="+id,200);
        assertTrue(reset.startsWith("Einmalpasswort · "));
        assertEquals(1,attempts.get());
        assertEquals(id,accounts.authenticate("sample",reset.substring("Einmalpasswort · ".length())).id());
        request("/admin/registration","enabled=false",303);
        assertFalse(sessions.registrations());
        request("/admin/flags","id="+id+"&admin=on",303);
        assertFalse(accounts.get(id).active());
        request("/logout","",303);
        for (int mask=0;mask<4;mask++) {
            String name = "role"+mask;
            boolean admin = (mask&1)!=0;
            accounts.create(name,"role-test-password",false,admin,mask>=2);
            request("/",null,200);
            request("/login","login="+name+"&password=role-test-password",303);
            request("/admin",null,admin?200:403);
            if (!admin) assertFalse(request("/admin/stop","confirm=stop",403).contains("Heapbytes"));
            request("/admin/registration","enabled=true",admin?303:403);
            request("/logout","",303);
        }
    }

    /** @throws Exception on web transport failure */
    @Tag("JADV-65") @Tag("JADV-67") @Test
    void shutdown() throws Exception {
        request("/",null,200);
        request("/login","login=root&password=root-test-password",303);
        request("/admin/stop","confirm=stop",403);
        request("/password","old=root-test-password&password=replacement-password",303);
        var closed=new java.util.concurrent.atomic.AtomicBoolean();
        assertTrue(sessions.opened("one",()->closed.set(true)));
        sessions.update();
        sessions.traffic(11,25);
        var page=request("/admin",null,200);
        assertTrue(page.contains("Verbindungen 1 Spieler 0"));
        assertTrue(page.contains("Schritte 1"));
        assertTrue(page.contains("Datenbank H2"));
        assertTrue(page.contains("Maximum 6 Wartende 0"));
        assertTrue(page.contains("Anmeldungen 0 Maximum 4 Wartende 0"));
        assertTrue(page.contains("Eingangsbytes 11 Ausgangsbytes 25"));
        request("/admin/stop","",400);
        assertFalse(closed.get());
        request("/admin/stop","confirm=stop",200);
        assertTrue(closed.get());
        assertFalse(sessions.opened("two",()->{}));
        assertThrows(SecurityException.class,()->sessions.login("root","replacement-password",false));
        request("/admin",null,403);
        database.release();
        assertFalse(request("/",null,503).contains(temp.toString()));
    }

    /** An expired browser token does not cost a login attempt or authorize account changes.
     * @throws Exception on transport failure */
    @Test void expiredCookie() throws Exception {
        var token=sessions.login("root","root-test-password",true).token();
        var form=sessions.form(token);
        sessions.logout(token);
        try (var browser=HttpClient.newHttpClient()) {
            for (String path:java.util.List.of("/password","/login")) {
                var request=builder(path).header("Content-Type","application/x-www-form-urlencoded")
                        .header("Cookie","jadv-session="+token+"; jadv-form="+form)
                        .POST(HttpRequest.BodyPublishers.ofString("csrf="+form+"&login=root&password=root-test-password")).build();
                assertEquals(path.equals("/login")?303:403,browser.send(request,HttpResponse.BodyHandlers.discarding()).statusCode());
            }
        }
    }

    /** Replacing both client values cannot authorize a different web session.
     * @throws Exception on transport failure */
    @Test
    void boundForm() throws Exception {
        assertTrue(Long.getLong("sun.net.httpserver.maxRspTime",0L)>0);
        String token=sessions.login("root","root-test-password",true).token();
        String fake=Passwords.token();
        var request=builder("/logout")
                .header("Content-Type","application/x-www-form-urlencoded")
                .header("Cookie","jadv-session="+token+"; jadv-form="+fake)
                .POST(HttpRequest.BodyPublishers.ofString("csrf="+fake)).build();
        try (var stranger=HttpClient.newHttpClient()) {
            assertEquals(403,stranger.send(request,HttpResponse.BodyHandlers.discarding()).statusCode());
        }
        assertNotNull(sessions.current(token,true));
    }

    /** Bound a partial request on the actual JDK listener, including its timer resolution.
     * @throws Exception on unexpected socket or form failures */
    @Test
    void incompleteForm() throws Exception {
        request("/register",null,200);
        try (var socket=new java.net.Socket("127.0.0.1",web.port())) {
            socket.setSoTimeout(16_000);
            String prefix="POST /register HTTP/1.1\r\nHost: 127.0.0.1:"+web.port()
                    +"\r\nContent-Type: application/x-www-form-urlencoded\r\nCookie: jadv-form="+csrf
                    +"\r\nContent-Length: 128\r\n\r\ncsrf="+csrf;
            long start=System.nanoTime();
            socket.getOutputStream().write(prefix.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            try {
                assertEquals(-1,socket.getInputStream().read());
            } catch (java.net.SocketException reset) {
                // A reset is also a closed connection. Read timeouts must still fail.
            }
            assertTrue(System.nanoTime()-start>=8_000_000_000L);
        }
        request("/register",null,200);
        assertEquals(1,accounts.list().size());
    }

    /** Invalid stored records must fail closed without running arbitrary work factors. */
    @Test void malformed() {
        String valid=Passwords.hash("test-only-value");
        var fields=valid.split(":",-1);
        assertEquals(4,fields.length);
        for (String rounds:java.util.List.of("0","xx","2147483647")) {
            fields[1]=rounds;
            assertFalse(Passwords.matches("test-only-value",String.join(":",fields)));
        }
        assertFalse(Passwords.matches("test-only-value",valid.substring(0,valid.length()-1)+"?"));
    }

    /** Exercise real HTML controls with an empty standalone instance list and old capabilities.
     * @throws Exception on web transport failure */
    @Tag("JADV-155") @Test void dashboard() throws Exception {
        String path="/admin/operations";
        request(path,null,403);
        request("/login","login=root&password=root-test-password",303);
        request(path,null,403);
        request("/password","old=root-test-password&password=replacement-password",303);
        assertTrue(request(path,null,200).contains("unbekannt · ausstehend"));
        var prefix="action=preview&verb=SETTINGS&revision=0&reason=Probe&argument=";
        request(path,prefix+"JADV_WEB_PORT=1",400);
        request(path,prefix+"false,true,0",400);
        var page=request(path,prefix+"true,true,42",200);
        var id=Pattern.compile("VORSCHAU · ([a-f0-9-]{36})").matcher(page);
        assertTrue(id.find());
        String confirm="action=confirm&id="+id.group(1);
        request(path,confirm,400);
        assertTrue(request(path,confirm+"&confirm=yes",200).contains("Sollfassung 1"));
        assertTrue(request(path,confirm+"&confirm=yes",200).contains("Sollfassung 1"));
        var operator=accounts.authenticate("root","replacement-password");
        var wizard=accounts.create("Mage","mage-test-password",false,false,true);
        var other=accounts.create("Ops","other-test-password",false,true,false);
        var board=new Dashboard(sessions.getOperations());
        assertThrows(SecurityException.class,()->board.request(wizard,Map.of()));
        var form=Map.of("action","preview","verb","SETTINGS","argument","false,false,35","revision","1","reason","Rollback");
        var proposal=board.request(operator,form);
        var body=Map.of("action","confirm","id",proposal.get("id").toString(),"confirm","yes");
        assertThrows(SecurityException.class,()->board.request(other,body));
        accounts.flags(operator.id(),true,false,false);
        assertThrows(SecurityException.class,()->board.request(operator,body));
        request(path,null,403);
        assertEquals(1L,board.request(other,Map.of()).get("revision"));
    }
}
