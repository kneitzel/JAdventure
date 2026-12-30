package de.jadventure.facade.account;

import de.jadventure.application.account.LocalAccounts;
import io.vertx.core.Context;
import io.vertx.core.Vertx;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import io.vertx.ext.web.handler.BodyHandler;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Expose loopback account forms over the shared local account authority.
 *
 * <p>The browser routes validate their session and form tokens before applying a mutation. Credential and account
 * operations use the existing account worker. A cancelled, expired or closed request cannot leave a newly issued
 * browser session established merely because background work finished late.</p>
 *
 * <p>Use the account protocol adapter for live character play. Browser forms share the same register and authority
 * generation as that adapter.</p>
 */
final class AccountBrowser {
    /** Browser profile route independent of WebSocket admission. */
    private static final String PATH = "/account";
    /** Current browser account idle session lifetime. */
    private static final Duration IDLE = Duration.ofMinutes(30);
    /** Bounded browser request body. */
    private static final int BODY_LIMIT = 8192;
    /** Routing context entry containing this request's exchange state. */
    private static final String EXCHANGE = AccountBrowser.class.getName() + ".exchange";
    /** Response budget, including upload and queued credential checks. */
    private static final Duration REQUEST_LIMIT = Duration.ofSeconds(5);
    /** Shared account repository. */
    private final LocalAccounts accounts;
    /** Serial worker and shared revocation boundary. */
    private final AccountSocket server;
    /** Sessions owned by the serial worker, with conditional removal on transport failure. */
    private final Map<String, WebAccess> web = new ConcurrentHashMap<>();

    /**
     * Reuse the account service and its ordered commit worker.
     * @param accounts common authority
     * @param server local socket/runtime owner
     */
    AccountBrowser(LocalAccounts accounts, AccountSocket server) {
        this.accounts = accounts;
        this.server = server;
    }

    /**
     * Bind bounded browser forms on the explicitly enabled local router.
     * @param router Quarkus HTTP router
     */
    void route(Router router) {
        router.get(PATH).handler(context -> dispatch(context, false));
        router.post(PATH).order(0).handler(context -> {
            String origin = context.request().getHeader("Origin");
            String content = context.request().getHeader("Content-Type");
            String scheme = context.request().isSSL() ? "https://" : "http://";
            if (!AccountSocket.loopback(context.request())
                    || !(scheme + context.request().getHeader("Host")).equals(origin)
                    || content == null || !content.startsWith("application/x-www-form-urlencoded")) {
                context.response().setStatusCode(403).end();
            } else {
                context.put(EXCHANGE, exchange(context));
                context.next();
            }
        });
        router.post(PATH).order(1).handler(BodyHandler.create(false).setBodyLimit(BODY_LIMIT))
                .handler(context -> dispatch(context, true));
    }

    /**
     * Dispatch the request to the shared worker after closing the HTTP trust boundary.
     * @param context request and response context
     * @param post whether a checked form was submitted
     */
    private void dispatch(RoutingContext context, boolean post) {
        if (!AccountSocket.loopback(context.request())) {
            context.response().setStatusCode(403).end();
            return;
        }
        Context owner = Vertx.currentContext();
        Exchange exchange = post ? context.get(EXCHANGE) : exchange(context);
        String body = post ? context.body().asString() : "";
        String ticket = context.getCookie("jadv-account") == null ? "" : context.getCookie("jadv-account").getValue();
        String preflight = context.getCookie("jadv-form") == null ? "" : context.getCookie("jadv-form").getValue();
        var request = new BrowserRequest(context, owner, ticket, preflight, exchange);
        if (!server.submit(() -> {
            if (!exchange.open()) {
                return;
            }
            try {
                if (post) {
                    post(request, fields(body));
                } else {
                    render(request, session(ticket), "", null);
                }
            } catch (IllegalArgumentException rejected) {
                respond(request, 403, AccountSocket.reason(rejected), null, null);
            } catch (IOException | RuntimeException unavailable) {
                respond(request, 503, "ACCOUNT_OPERATION_FAILED", null, null);
            }
        })) {
            respond(request, 503, "ACCOUNT_BUSY", null, null);
        }
    }

    /**
     * Track the response from upload through completion or transport failure.
     * @param context this browser exchange
     * @return request state shared by the event loop and worker
     */
    private static Exchange exchange(RoutingContext context) {
        var exchange = new Exchange();
        var response = context.response();
        long timer = context.vertx().setTimer(REQUEST_LIMIT.toMillis(), ignored -> {
            if (!response.ended() && !response.closed()) {
                exchange.delivery.complete(null);
                response.setStatusCode(503).end("ACCOUNT_REQUEST_TIMEOUT");
            }
        });
        response.closeHandler(ignored -> {
            exchange.delivery.complete(null);
            context.vertx().cancelTimer(timer);
        });
        context.addEndHandler(result -> {
            context.vertx().cancelTimer(timer);
            if (result.failed()) {
                exchange.delivery.complete(null);
            }
        });
        return exchange;
    }

    /**
     * Check both form tokens and authenticated session before dispatching mutations.
     * @param request accepted browser request
     * @param values decoded local form fields
     * @throws IOException if a confirmed write fails
     */
    private void post(BrowserRequest request, Map<String, String> values) throws IOException {
        WebAccess session = session(request.ticket());
        String expected = session == null ? request.preflight() : session.form;
        if (!expected.matches("[A-Za-z0-9_-]{43}") || !expected.equals(values.get("csrf"))
                || (!request.ticket().isEmpty() && session == null)) {
            respond(request, 403, "FORM_REJECTED", null, session == null ? "" : null);
            return;
        }
        String action = value(values, "action");
        if (session == null) {
            switch (action) {
                case "register" -> background(request, () -> {
                    String digest = accounts.preparePassword(value(values, "password"));
                    return () -> {
                        accounts.register(value(values, "login"), digest);
                        render(request, null, "REGISTERED", null);
                    };
                });
                case "login" -> background(request, () -> {
                    var proof = accounts.verify(value(values, "login"), value(values, "password"));
                    return () -> {
                        var user = accounts.authenticate(proof);
                        web.values().removeIf(access -> !AccountSocket.valid(access.expires, Instant.now()));
                        if (web.size() >= 128) {
                            throw new IllegalArgumentException("LOGIN_REJECTED");
                        }
                        String ticket = accounts.token();
                        var access = new WebAccess(user.id(), user.authorization(), accounts.token());
                        web.put(ticket, access);
                        request.exchange().delivery.thenAccept(delivered -> {
                            if (!ticket.equals(delivered)) {
                                web.remove(ticket, access);
                            }
                        });
                        render(request, access, "SIGNED_IN", ticket);
                    };
                });
                default -> throw new IllegalArgumentException("ACCOUNT_REQUIRED");
            }
            return;
        }
        LocalAccounts.User user = accounts.active(session.account);
        if ("logout".equals(action)) {
            web.remove(request.ticket());
            render(request, null, "SIGNED_OUT", "");
        } else if ("change".equals(action)) {
            background(request, () -> {
                var change = accounts.preparePasswordChange(user.login(), value(values, "password"),
                        value(values, "replacement"));
                return () -> {
                    requireSession(request, session);
                    accounts.changePassword(user.id(), change);
                    server.revoke(user.id());
                    render(request, null, "PASSWORD_CHANGED", "");
                };
            });
        } else if (user.change()) {
            throw new IllegalArgumentException("PASSWORD_CHANGE_REQUIRED");
        } else {
            manage(request, values, action, session);
        }
    }

    /**
     * Handle only scoped roster or administrative mutations for a verified browser session.
     * @param request current form request
     * @param values form fields
     * @param action checked action name
     * @param session active browser session
     * @throws IOException if a confirmed write fails
     */
    private void manage(BrowserRequest request, Map<String, String> values, String action, WebAccess session)
            throws IOException {
        UUID id = session.account;
        String ticket = null;
        switch (action) {
            case "create" -> accounts.create(id, value(values, "name"), value(values, "race"), "default");
            case "select" -> session.selected = accounts.hero(id, UUID.fromString(value(values, "hero"))).id();
            case "delete-preview" -> session.deletion = server.previewDeletion(id, UUID.fromString(value(values, "hero")));
            case "delete-confirm" -> {
                server.confirmDeletion(id, UUID.fromString(value(values, "hero")), UUID.fromString(value(values, "order")),
                        session.deletion);
                session.deletion = null;
                render(request, session, "CHARACTER_DELETED", null);
                return;
            }
            case "flags" -> {
                UUID affected = accounts.flags(id, value(values, "login"), checked(values, "active"),
                        checked(values, "admin"), checked(values, "wizard"));
                server.revoke(affected);
                if (affected.equals(id)) {
                    ticket = "";
                    session = null;
                }
            }
            case "registration" -> accounts.registrations(id, checked(values, "open"));
            case "reset" -> {
                accounts.users(id);
                WebAccess expected = session;
                background(request, () -> {
                    String digest = accounts.preparePassword(value(values, "replacement"));
                    return () -> {
                        requireSession(request, expected);
                        UUID affected = accounts.reset(id, value(values, "login"), digest);
                        server.revoke(affected);
                        render(request, affected.equals(id) ? null : expected, "UPDATED", affected.equals(id) ? "" : null);
                    };
                });
                return;
            }
            default -> throw new IllegalArgumentException("INVALID_ORDER");
        }
        render(request, session, "UPDATED", ticket);
    }

    /**
     * Compute a verifier outside the serial worker and validate the session again before committing.
     * @param request accepted form request
     * @param preparation bounded password operation
     */
    private void background(BrowserRequest request, java.util.function.Supplier<FormCompletion> preparation) {
        if (!server.password(() -> {
            if (!request.exchange().open()) {
                return;
            }
            FormCompletion completion;
            try {
                completion = preparation.get();
            } catch (IllegalArgumentException rejected) {
                completion = () -> respond(request, 403, AccountSocket.reason(rejected), null, null);
            } catch (RuntimeException unavailable) {
                completion = () -> respond(request, 503, "ACCOUNT_OPERATION_FAILED", null, null);
            }
            FormCompletion prepared = completion;
            if (!server.submit(() -> {
                if (!request.exchange().open()) {
                    return;
                }
                try {
                    prepared.run();
                } catch (IllegalArgumentException rejected) {
                    respond(request, 403, AccountSocket.reason(rejected), null, null);
                } catch (IOException | RuntimeException unavailable) {
                    respond(request, 503, "ACCOUNT_OPERATION_FAILED", null, null);
                }
            })) {
                respond(request, 503, "ACCOUNT_BUSY", null, null);
            }
        })) {
            respond(request, 503, "ACCOUNT_BUSY", null, null);
        }
    }

    /**
     * Retire browser selections and uncommitted challenges for the removed exact identity.
     * @param account owning account
     * @param character confirmed deleted figure
     */
    void forgetCharacter(UUID account, UUID character) {
        web.values().forEach(session -> {
            if (session.account.equals(account)) {
                if (character.equals(session.selected)) {
                    session.selected = null;
                }
                if (session.deletion != null && character.equals(session.deletion.character())) {
                    session.deletion = null;
                }
            }
        });
    }

    /**
     * Remove every browser login for a revoked account.
     * @param id revoked account UUID
     */
    void revoke(UUID id) {
        web.values().removeIf(access -> access.account.equals(id));
    }

    /**
     * Resolve a live browser session and bump its idle deadline.
     * @param ticket opaque cookie value
     * @return session or null when absent, expired or no longer active
     */
    private WebAccess session(String ticket) {
        WebAccess access = web.get(ticket);
        Instant now = Instant.now();
        if (access == null || !AccountSocket.valid(access.expires, now)) {
            web.remove(ticket);
            return null;
        }
        try {
            if (accounts.active(access.account).authorization() != access.authorization) {
                web.remove(ticket);
                return null;
            }
        } catch (IllegalArgumentException locked) {
            web.remove(ticket);
            return null;
        }
        access.expires = now.plus(IDLE);
        return access;
    }

    /**
     * Recheck the exact browser authorization after background computation.
     * @param request original browser ticket
     * @param expected session that authorized the work
     */
    private void requireSession(BrowserRequest request, WebAccess expected) {
        if (session(request.ticket()) != expected) {
            throw new IllegalArgumentException("ACCOUNT_REQUIRED");
        }
    }

    /**
     * Render either public forms or privately authorized account/roster data.
     * @param request owning browser request
     * @param session active browser session, if any
     * @param status safe UI message
     * @param ticket replacement cookie, empty to clear and null to retain
     */
    private void render(BrowserRequest request, WebAccess session, String status, String ticket) {
        String csrf = session == null ? accounts.token() : session.form;
        var page = new StringBuilder("<!doctype html><meta charset=utf-8><title>JAdventure Konto</title>"
                + "<h1>JAdventure Konto</h1><p>" + status + "</p>");
        if (session == null) {
            page.append(form(csrf, "login", "Anmelden", loginFields()));
            if (accounts.registrations()) {
                page.append(form(csrf, "register", "Registrieren", loginFields()));
            }
        } else {
            var user = accounts.active(session.account);
            page.append("<p>").append(escape(user.login())).append("</p>");
            page.append(form(csrf, "change", "Passwort ändern",
                    "<label>Altes Passwort <input type=password name=password></label>"
                            + "<label>Neues Passwort <input type=password name=replacement></label>"));
            page.append(form(csrf, "logout", "Abmelden", ""));
            if (!user.change()) {
                roster(page, csrf, session);
                if (user.admin()) {
                    admin(page, csrf, user.id());
                }
            }
        }
        respond(request, 200, page.toString(), csrf, session == null ? "" : ticket);
    }

    /**
     * Render the signed-in account's roster and allow preview selection.
     * @param page browser response
     * @param csrf current form key
     * @param session authorized browser account
     */
    private void roster(StringBuilder page, String csrf, WebAccess session) {
        page.append("<h2>Eigene Figuren</h2>");
        for (var hero : accounts.heroes(session.account)) {
            page.append(form(csrf, "select", escape(hero.name()) + " · " + escape(hero.race()),
                    "<input type=hidden name=hero value=" + hero.id() + ">"));
            if (hero.id().equals(session.selected)) {
                page.append("<p>Ausgewählt</p>");
            }
            String identity = "<input type=hidden name=hero value=" + hero.id() + ">";
            if (session.deletion != null && hero.id().equals(session.deletion.character())
                    && AccountSocket.valid(session.deletion.deadline(), Instant.now())) {
                page.append(form(csrf, "delete-confirm", "Endgültig löschen: " + escape(hero.name()),
                        identity + "<input type=hidden name=order value=" + session.deletion.order() + ">"));
            } else {
                page.append(form(csrf, "delete-preview", "Löschen vormerken: " + escape(hero.name()), identity));
            }
        }
        page.append(form(csrf, "create", "Figur anlegen", "<label>Name <input name=name maxlength=24></label>"
                + "<label>Rasse <select name=race><option value=human>Mensch</option>"
                + "<option value=orc>Ork</option></select></label>"));
    }

    /**
     * Render permitted administrative changes after the current role check.
     * @param page browser response
     * @param csrf current form key
     * @param id authorized admin identity
     */
    private void admin(StringBuilder page, String csrf, UUID id) {
        page.append("<h2>Kontoverwaltung</h2>");
        page.append(form(csrf, "registration", "Registrierung speichern",
                checkbox("open", "Offen", accounts.registrations())));
        for (var entry : accounts.users(id)) {
            var user = entry.user();
            String target = "<input type=hidden name=login value=" + escape(user.login()) + ">";
            page.append("<h3>").append(escape(user.login())).append("</h3><ul>");
            entry.heroes().forEach(hero -> page.append("<li>").append(escape(hero.name())).append(" · ")
                    .append(escape(hero.race())).append("</li>"));
            page.append("</ul>").append(form(csrf, "flags", "Rollen speichern",
                    target + checkbox("active", "Aktiv", user.active()) + checkbox("admin", "Admin", user.admin())
                            + checkbox("wizard", "Magier", user.wizard())));
            page.append(form(csrf, "reset", "Passwort zurücksetzen",
                    target + "<label>Vorläufiges Passwort <input type=password name=replacement></label>"));
        }
    }

    /** @return common login and registration fields */
    private static String loginFields() {
        return "<label>Login <input name=login maxlength=32></label>"
                + "<label>Passwort <input type=password name=password maxlength=128></label>";
    }

    /**
     * Render the validated action form with a bound form token.
     * @param csrf current form key
     * @param action fixed action discriminator
     * @param label escaped button caption
     * @param fields trusted rendered controls
     * @return HTML form
     */
    private static String form(String csrf, String action, String label, String fields) {
        return "<form method=post action=/account><input type=hidden name=csrf value=" + csrf
                + "><input type=hidden name=action value=" + action + ">" + fields + "<button>" + label + "</button></form>";
    }

    /**
     * Render one independent admin flag checkbox.
     * @param key fixed control name
     * @param caption display label
     * @param selected current value
     * @return HTML label
     */
    private static String checkbox(String key, String caption, boolean selected) {
        return "<label><input type=checkbox name=" + key + (selected ? " checked" : "") + ">" + caption + "</label>";
    }

    /**
     * Escape user-authored text before rendering browser content.
     * @param input displayed text
     * @return safely escaped text
     */
    private static String escape(String input) {
        return input.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /**
     * Read a checked HTML checkbox.
     * @param fields form fields
     * @param key checked control name
     * @return whether the box was selected
     */
    private static boolean checked(Map<String, String> fields, String key) {
        return "on".equals(value(fields, key));
    }

    /**
     * Read an optional form field as an empty string when omitted.
     * @param fields form values
     * @param key field name
     * @return supplied user input
     */
    private static String value(Map<String, String> fields, String key) {
        return fields.getOrDefault(key, "");
    }

    /**
     * Parse the bounded URL-encoded body and reject duplicate fields.
     * @param body request body
     * @return decoded form map
     */
    private static Map<String, String> fields(String body) {
        var fields = new HashMap<String, String>();
        for (String pair : body.split("&")) {
            int separator = pair.indexOf('=');
            if (separator <= 0 || fields.putIfAbsent(URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8)) != null) {
                throw new IllegalArgumentException("INVALID_REQUEST");
            }
        }
        return fields;
    }

    /**
     * Return a noncacheable browser form and schedule all writes on its own context.
     * @param request browser exchange owner
     * @param status HTTP status
     * @param content rendered safe text
     * @param csrf new form cookie if present
     * @param ticket replacement session cookie, empty to clear
     */
    private static void respond(BrowserRequest request, int status, String content, String csrf, String ticket) {
        request.owner().runOnContext(ignored -> {
            var response = request.context().response();
            if (response.ended() || response.closed() || !request.exchange().open()) {
                request.exchange().delivery.complete(null);
                return;
            }
            response.setStatusCode(status).putHeader("Content-Type", "text/html; charset=UTF-8")
                    .putHeader("Cache-Control", "no-store")
                    .putHeader("Content-Security-Policy", "default-src 'none'; form-action 'self'; frame-ancestors 'none'")
                    .putHeader("X-Content-Type-Options", "nosniff");
            if (csrf != null) {
                response.headers().add("Set-Cookie", cookie("jadv-form", csrf, request.context().request().isSSL()));
            }
            if (ticket != null) {
                response.headers().add("Set-Cookie", cookie("jadv-account", ticket, request.context().request().isSSL()));
            }
            response.end(content).onComplete(result -> request.exchange().delivery.complete(
                    result.succeeded() ? ticket : null));
        });
    }

    /**
     * Format an opaque browser cookie scoped to this loopback account path and transport.
     * @param name fixed cookie name
     * @param value opaque token, empty when deleting
     * @param tls whether the current request uses the protected HTTPS profile
     * @return cookie header
     */
    private static String cookie(String name, String value, boolean tls) {
        return name + "=" + value + "; Path=/account; HttpOnly; SameSite=Strict"
                + (tls ? "; Secure" : "") + (value.isEmpty() ? "; Max-Age=0" : "");
    }

    /**
     * Browser exchange and caller-supplied tokens.
     * @param context request and response
     * @param owner HTTP event loop
     * @param ticket browser session cookie
     * @param preflight initial form cookie
     * @param exchange deadline and response outcome
     */
    private record BrowserRequest(RoutingContext context, Context owner, String ticket, String preflight, Exchange exchange) { }

    /** Request budget and confirmation of the cookie delivered by a successful response. */
    private static final class Exchange {
        /** Monotonic decision boundary for starting work. */
        private final long deadline = System.nanoTime() + REQUEST_LIMIT.toNanos();
        /** Completes with the delivered cookie or null on timeout, closure or failed delivery. */
        private final CompletableFuture<String> delivery = new CompletableFuture<>();

        /** @return whether the worker can still begin the requested operation */
        private boolean open() {
            return !delivery.isDone() && System.nanoTime() - deadline < 0;
        }
    }

    /** Current browser facts kept independently of game connections. */
    private static final class WebAccess {
        /** Owner account UUID. */
        private final UUID account;
        /** Persisted authorization at login. */
        private final long authorization;
        /** Token bound to this browser session. */
        private final String form;
        /** Last permissible idle deadline. */
        private Instant expires = Instant.now().plus(IDLE);
        /** Selected preview character, independent of the game lease. */
        private UUID selected;
        /** Uncommitted confirmation bound to this exact browser authorization. */
        private AccountSocket.DeletionOffer deletion;

        /**
         * Start a separate browser session.
         * @param account authenticated owner
         * @param authorization persisted authorization of the verified account
         * @param form fresh form token
         */
        private WebAccess(UUID account, long authorization, String form) {
            this.account = account;
            this.authorization = authorization;
            this.form = form;
        }
    }

    /** Final authorization and form result on the serial worker. */
    @FunctionalInterface
    private interface FormCompletion {
        /**
         * Finish the prepared operation.
         * @throws IOException if its durable state cannot commit
         */
        void run() throws IOException;
    }
}
