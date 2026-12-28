package org.jadv.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.quarkus.qute.Engine;
import io.quarkus.qute.HtmlEscaper;
import io.quarkus.qute.Template;
import io.quarkus.qute.Variant;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.jboss.logging.Logger;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Independent browser listener. Sensitive operations use same-site cookies and a per-browser form token. */
final class AccountWeb implements AutoCloseable {
    /** Web and game share access control. */
    private final Sessions sessions;
    /** Listener owned by this service. */
    private final HttpServer server;
    /** Escaped HTML template. */
    private final Template page;
    /** Detached operational overview and two-stage confirmation. */
    private final Template operations;
    /** Two-step authoring of offline world data. */
    private final Template authoring;
    /** Static stylesheet. */
    private final String css;
    /** Request handlers block on JDBC. */
    private final java.util.concurrent.ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * @param sessions shared authority
     * @param settings process environment
     */
    AccountWeb(Sessions sessions, Map<String,String> settings) {
        this(sessions,settings,()->{});
    }

    /** Apply process-wide limits before either JDK HTTP server initializes. */
    static void boundListeners() {
        System.getProperties().putIfAbsent("sun.net.httpserver.maxReqTime","10");
        System.getProperties().putIfAbsent("sun.net.httpserver.maxRspTime","10");
        System.getProperties().putIfAbsent("jdk.httpserver.maxConnections","64");
    }

    /** Shutdown hook supplied by the owning runtime. */
    private final Runnable stop;

    /**
     * @param sessions shared authority
     * @param settings process environment
     * @param stop nonblocking shutdown after checkpoint
     */
    AccountWeb(Sessions sessions, Map<String,String> settings,Runnable stop) {
        // The pinned Temurin 25 listener converts seconds to milliseconds at startup.
        boundListeners();
        this.stop=stop;
        this.sessions = sessions;
        try {
            var engine = Engine.builder().addDefaults().addResultMapper(new HtmlEscaper(List.of("text/html"))).build();
            page = engine.parse(resource("account.html"), Variant.forContentType("text/html"));
            operations=engine.parse(resource("operations.html"),Variant.forContentType("text/html"));
            authoring=engine.parse(resource("authoring.html"),Variant.forContentType("text/html"));
            css = resource("style.css");
            var address = new InetSocketAddress(settings.getOrDefault("JADV_WEB_HOST","127.0.0.1"),
                    Integer.parseInt(settings.getOrDefault("JADV_WEB_PORT","8788")));
            if (settings.containsKey("JADV_WEB_KEYSTORE")) {
                var tls = new HttpsConfigurator(context(settings));
                var https = HttpsServer.create(address,32);
                https.setHttpsConfigurator(tls);
                server = https;
            } else {
                if (address.isUnresolved() || !address.getAddress().isLoopbackAddress()) {
                    throw new IllegalArgumentException("Externer Webzugriff erfordert TLS.");
                }
                server = HttpServer.create(address,32);
            }
            server.setExecutor(workers);
            server.createContext("/",this::handle);
        } catch (IOException | GeneralSecurityException failure) {
            throw new IllegalStateException("Webzugang prüfen: Port, Zertifikat und Schlüssel.");
        }
    }

    /**
     * @param name embedded resource
     * @return UTF-8 content
     * @throws IOException if missing or unreadable
     */
    private static String resource(String name) throws IOException {
        try (var input = AccountWeb.class.getResourceAsStream("/"+name)) {
            if (input == null) throw new IOException("Missing " + name);
            return new String(input.readAllBytes(),UTF_8);
        }
    }

    /**
     * @param settings deployment variables
     * @return HTTPS configuration
     * @throws IOException on invalid keystore
     * @throws GeneralSecurityException on invalid key material
     */
    private static SSLContext context(Map<String,String> settings) throws IOException, GeneralSecurityException {
        var password = settings.getOrDefault("JADV_WEB_KEYSTORE_PASSWORD","").toCharArray();
        if (password.length == 0) throw new IllegalArgumentException("JADV_WEB_KEYSTORE_PASSWORD fehlt.");
        try (var input = Files.newInputStream(Path.of(settings.get("JADV_WEB_KEYSTORE")))) {
            var store = KeyStore.getInstance("PKCS12");
            store.load(input,password);
            var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(store,password);
            var context = SSLContext.getInstance("TLS");
            context.init(keys.getKeyManagers(),null,null);
            return context;
        } finally {
            Arrays.fill(password,'\0');
        }
    }

    /** Starts the listener once the store is ready. */
    void start() {
        server.start();
        Logger.getLogger(AccountWeb.class).infof("JAdventure Web · %s://%s:%d",
                server instanceof HttpsServer ? "https" : "http",server.getAddress().getHostString(),port());
    }

    /** @return actual port including an OS-assigned test port */
    int port() { return server.getAddress().getPort(); }

    @Override public void close() {
        server.stop(0);
        workers.shutdownNow();
    }

    /**
     * @param exchange browser request
     * @param name expected cookie
     * @return opaque credential, or empty
     */
    private static String cookie(HttpExchange exchange, String name) {
        for (String line : exchange.getRequestHeaders().getOrDefault("Cookie",List.of())) {
            for (String part : line.split(";")) {
                String value = part.trim();
                if (value.startsWith(name+"=")) return value.substring(name.length()+1).replace("\"","");
            }
        }
        return "";
    }

    /**
     * @param exchange response
     * @param name cookie key
     * @param value opaque credential or empty to clear
     */
    private void set(HttpExchange exchange, String name, String value) {
        exchange.getResponseHeaders().add("Set-Cookie",name+"="+value+"; Path=/; HttpOnly; SameSite=Strict"
                +(server instanceof HttpsServer ? "; Secure" : "")+(value.isEmpty() ? "; Max-Age=0" : ""));
    }

    /**
     * @param exchange URL-encoded POST
     * @param maximum maximum UTF-8 bytes after URL encoding
     * @return bounded unique form fields
     * @throws IOException on network failure
     */
    private static Map<String,String> fields(HttpExchange exchange, int maximum) throws IOException {
        var type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";",2)[0].equalsIgnoreCase("application/x-www-form-urlencoded")) {
            throw new IllegalArgumentException("Formulardaten erwartet.");
        }
        byte[] body = exchange.getRequestBody().readNBytes(maximum + 1);
        if (body.length > maximum) throw new IllegalArgumentException("Formular zu groß.");
        var values = new HashMap<String,String>();
        for (var pair : new String(body,UTF_8).split("&")) {
            int at = pair.indexOf('=');
            if (at < 1 || values.put(pair.substring(0,at),URLDecoder.decode(pair.substring(at+1),UTF_8)) != null) {
                throw new IllegalArgumentException("Ungültiges Formular.");
            }
        }
        return values;
    }

    /**
     * @param token current web session
     * @param path action path
     * @param form submitted fields
     * @return one-time credential for creation or reset only
     */
    private String manage(String token, String path, Map<String,String> form) {
        String id = form.getOrDefault("id","");
        switch (path) {
            case "/admin/create" -> { return sessions.create(token,form.get("login")); }
            case "/admin/reset" -> { return sessions.reset(token,UUID.fromString(id)); }
            case "/admin/registration" -> sessions.registrations(token,"true".equals(form.get("enabled")));
            case "/admin/flags" -> sessions.flags(token,UUID.fromString(id),form.containsKey("active"),
                    form.containsKey("admin"),form.containsKey("wizard"),
                    form.containsKey("authority")?Long.valueOf(form.get("authority")):null);
            case "/admin/end" -> sessions.end(token,UUID.fromString(id));
            default -> throw new SecurityException("Zugriff verweigert.");
        }
        return null;
    }

    /**
     * @param token administrator session
     * @param query case-insensitive name filter
     * @return user and session summaries free of access credentials
     */
    private List<Map<String,Object>> users(String token, String query) {
        var active = sessions.list(token);
        var characters = sessions.overview(token);
        return sessions.users(token).stream()
                .filter(u -> u.login().toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))
                .map(u -> Map.<String,Object>of("id",u.id(), "name",u.login(), "operator",u.admin(),
                        "heroes",characters.getOrDefault(u.id(),List.of()),
                        "active",u.active(), "wizard",u.wizard(),"authority",u.authority(), "sessions",active.stream()
                        .filter(v -> v.user().equals(u.id()))
                        .map(v -> Map.of("id",v.id(), "channel",v.web() ? "Browser" :
                                v.paused() ? "Spiel · Verbindung unterbrochen" : "Spiel")).toList()))
                .toList();
    }

    /**
     * @param exchange incoming request with response channel
     * @throws IOException on client disconnect
     */
    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            headers.set("Cache-Control","no-store");
            headers.set("Content-Security-Policy","default-src 'none'; style-src 'self'; form-action 'self'; frame-ancestors 'none'");
            headers.set("X-Content-Type-Options","nosniff");
            headers.set("Referrer-Policy","same-origin");
            try {
                serve(exchange);
            } catch (SecurityException denied) {
                if (exchange.getResponseCode()!=-1) throw denied;
                send(exchange,403,"text/plain","Zugriff verweigert.");
            } catch (IllegalStateException unavailable) {
                if (exchange.getResponseCode()!=-1) throw unavailable;
                send(exchange,503,"text/plain","Dienst nicht verfügbar. Bitte später erneut versuchen.");
            }
        }
    }

    /**
     * @param exchange form request with security headers already set
     * @throws IOException on transport failure
     */
    private void serve(HttpExchange exchange) throws IOException {
        var headers=exchange.getResponseHeaders();
        String path = exchange.getRequestURI().getPath();
        if ("/style.css".equals(path)) {
            send(exchange,200,"text/css",css);
            return;
        }
        String token = cookie(exchange,"jadv-session");
        String bound=sessions.form(token);
        String supplied=cookie(exchange,"jadv-form");
        String csrf=bound.isEmpty()?supplied:bound;
        if (!csrf.matches("[A-Za-z0-9_-]{43}")) csrf=Passwords.token();
        if (!csrf.equals(supplied)) set(exchange,"jadv-form",csrf);
        boolean panel = "/admin".equals(path) || path.startsWith("/admin/");
        String query = "";
        boolean signup = "/register".equals(path);
        int status = 200;
        String message = "";
        try {
            if ("POST".equals(exchange.getRequestMethod())) {
                var origins=exchange.getRequestHeaders().get("Origin");
                String expected=(server instanceof HttpsServer?"https://":"http://")+exchange.getRequestHeaders().getFirst("Host");
                if (origins!=null && (origins.size()!=1 || !expected.equalsIgnoreCase(origins.getFirst())))
                    throw new SecurityException("Fremde Herkunft.");
                if (!token.isEmpty() && bound.isEmpty() && (signup || "/login".equals(path))) {
                    token="";
                    set(exchange,"jadv-session","");
                }
                if (!csrf.equals(supplied) || !token.isEmpty() && bound.isEmpty())
                    throw new SecurityException("Formular neu laden.");
                boolean publishing = path.equals("/world-authoring");
                Map<String,String> form = fields(exchange, publishing ? 3 * MapReleases.MAX_BYTES + 2048 : 8192);
                if (!csrf.equals(form.get("csrf"))) throw new SecurityException("Formular neu laden.");
                if (publishing) {
                    authoring(exchange,token,csrf,form);
                    return;
                }
                String login = form.getOrDefault("login","");
                String password = form.getOrDefault("password","");
                if (panel) {
                    if ("/admin/operations".equals(path)) {
                        overview(exchange,token,csrf,form);
                        return;
                    }
                    if ("/admin/stop".equals(path)) {
                        sessions.drain(token,"stop".equals(form.get("confirm")));
                        try {
                            send(exchange,200,"text/plain","Spielstand gesichert. Server wird beendet.");
                            exchange.getResponseBody().close();
                        } finally {
                            stop.run();
                        }
                        return;
                    }
                    if (path.equals("/admin/evidence")) {
                        send(exchange,200,"text/plain",sessions.reviewReward(token,form));
                        return;
                    }
                    if (path.equals("/admin/chat")) {
                        try {
                            var entries=sessions.chatRecords(token,form.getOrDefault("reason",""),
                                    Long.parseLong(form.getOrDefault("from","")),Long.parseLong(form.getOrDefault("until","")),
                                    form.getOrDefault("cursor",""));
                            var result=new StringBuilder("Chatbelege · ").append(entries.size());
                            if (entries.size()==100) result.append("\nFortsetzung · ").append(entries.getLast().at())
                                    .append("/").append(entries.getLast().id());
                            for (var entry:entries) result.append("\n").append(entry.at()).append(" · ").append(entry.channel())
                                    .append(" · ").append(entry.sender()).append(" · ").append(entry.count())
                                    .append(" · ").append(entry.body()==null?"":entry.body().replaceAll("\\p{Cntrl}"," "));
                            send(exchange,200,"text/plain",result.toString());
                            return;
                        } catch (java.sql.SQLException failure) { throw new IllegalStateException("Zugriff nicht bestätigt",failure); }
                    }
                    String secret = manage(token,path,form);
                    if (secret == null) {
                        headers.set("Location","/admin");
                        exchange.sendResponseHeaders(303,-1);
                        return;
                    }
                    // Return the committed credential without another session or database lookup.
                    send(exchange,200,"text/plain","Einmalpasswort · "+secret);
                    return;
                } else {
                    switch (path) {
                    case "/login" -> {
                        String next = sessions.login(login,password,true).token();
                        sessions.logout(token);
                        token = next;
                        // Replace any stale credentials with the new session and its matching form token.
                        headers.remove("Set-Cookie");
                        set(exchange,"jadv-session",token);
                        set(exchange,"jadv-form",sessions.form(next));
                    }
                    case "/logout" -> {
                        sessions.logout(token);
                        set(exchange,"jadv-session","");
                        set(exchange,"jadv-form","");
                    }
                    case "/register" -> sessions.register(login,password);
                    case "/password" -> sessions.password(token,true,form.getOrDefault("old",""),password);
                    default -> throw new SecurityException("Zugriff verweigert.");
                }
                    headers.set("Location","/");
                    exchange.sendResponseHeaders(303,-1);
                    return;
                }
            } else if ("/world-authoring".equals(path) && "GET".equals(exchange.getRequestMethod())) {
                authoring(exchange,token,csrf,Map.of());
                return;
            } else if ("/admin/operations".equals(path) && "GET".equals(exchange.getRequestMethod())) {
                overview(exchange,token,csrf,Map.of());
                return;
            } else if ("/admin".equals(path) && "GET".equals(exchange.getRequestMethod())) {
                String raw = exchange.getRequestURI().getRawQuery();
                if (raw != null && raw.startsWith("q=")) query = URLDecoder.decode(raw.substring(2),UTF_8);
            } else if (!"GET".equals(exchange.getRequestMethod()) || (!"/".equals(path) && !signup)) {
                send(exchange,404,"text/plain","Nicht gefunden");
                return;
            }
        } catch (SecurityException denied) {
            status = 403;
            message = denied.getMessage();
        } catch (IllegalArgumentException invalid) {
            status = 400;
            message = invalid.getMessage();
        }
        if (status>=400) panel=false;
        Accounts.User user = null;
        if (!token.isEmpty()) {
            try { user = sessions.current(token,true); }
            catch (SecurityException expired) { set(exchange,"jadv-session",""); }
        }
        boolean operator = user != null && user.admin() && !user.change();
        if (panel && !operator && message.isEmpty()) {
            status = 403;
            message = "Administrator erforderlich.";
        }
        send(exchange,status,"text/html",page.data("csrf",csrf).data("signed",user!=null)
                .data("login",user == null ? "" : user.login()).data("message",message)
                .data("panel",panel && operator).data("operator",operator).data("query",query)
                .data("metrics",panel && operator ? sessions.report(token) : "")
                .data("users",panel && operator ? users(token,query) : List.of())
                .data("signup",signup).data("registration",sessions.registrations())
                .data("author",user!=null && user.wizard() && !user.change())
                .data("change",user!=null && user.change()).render());
    }

    /** Serve the authoring view with the current session proof and one checked proposal.
     * @param exchange browser request
     * @param token live web session
     * @param csrf session form proof
     * @param form declared operation or an empty overview request
     * @throws IOException on disconnection
     */
    private void authoring(HttpExchange exchange, String token, String csrf, Map<String,String> form) throws IOException {
        var view = authoring.data("csrf",csrf);
        sessions.authorMap(token,form).forEach(view::data);
        send(exchange,200,"text/html",view.render());
    }

    /** Serve an escaped overview or explicitly requested plain-text download.
     * @param exchange account listener
     * @param token web credential
     * @param csrf session form token
     * @param form validated POST fields or empty on initial access
     * @throws IOException on disconnection
     * @throws SecurityException on revoked or missing authority
     * @throws IllegalArgumentException on a stale basis or invalid operation
     * @throws IllegalStateException if the store cannot confirm the transaction */
    private void overview(HttpExchange exchange,String token,String csrf,Map<String,String> form) throws IOException {
        var user=sessions.user(token,true);
        if (!user.admin()) throw new SecurityException("Administrator erforderlich.");
        var response=new Dashboard(sessions.operations).request(user,form);
        if (response.get("file") instanceof String file) {
            exchange.getResponseHeaders().set("Content-Disposition","attachment; filename=diagnose.txt");
            send(exchange,200,"text/plain",file);
        } else {
            var view=operations.data("csrf",csrf);
            response.forEach(view::data);
            send(exchange,200,"text/html",view.render());
        }
    }

    /**
     * @param exchange response
     * @param status HTTP status
     * @param type media type
     * @param content text response
     * @throws IOException on connection failure
     */
    private static void send(HttpExchange exchange,int status,String type,String content) throws IOException {
        byte[] bytes = content.getBytes(UTF_8);
        exchange.getResponseHeaders().set("Content-Type",type+"; charset=utf-8");
        exchange.sendResponseHeaders(status,bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
