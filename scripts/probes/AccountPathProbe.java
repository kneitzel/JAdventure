package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.AccountWire;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Exercise authenticated account operations over the packaged client route and browser forms.
 *
 * <p>Supply the package's loopback port to {@link #main(String[])}. The caller picks the
 * initial, restart, deletion or expanded desktop session check. Fixture accounts and the restart state belong
 * to the invoking acceptance script, so use the isolated server it provides.</p>
 */
public final class AccountPathProbe {
    /** Synthetic fixed order so the restart can request it without a second write. */
    private static final String ORDER = "00000000-0000-4000-8000-000000000031";
    /** Synthetic fixed travel order queried after losing its response and after a restart. */
    private static final String TRAVEL_ORDER = "00000000-0000-4000-8000-000000000040";
    /** Synthetic local accounts use the same test password. */
    private static final String TEST_PASSWORD = "Exercise-only-P231";
    /** Setup password belongs only to the disposable probe directory. */
    private static final String BOOTSTRAP = "Bootstrap-only-P231";
    /** Extract the actual browser-generated form key. */
    private static final Pattern FORM_KEY = Pattern.compile("name=csrf value=([A-Za-z0-9_-]+)");

    /** This proof needs no shared state. */
    private AccountPathProbe() { }

    /**
     * Execute one isolated startup or restart pass.
     * @param args port and optional restart mode
     * @throws Exception if a response or boundary differs from the accepted result
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        if (args.length > 1 && args[1].equals("deletion")) {
            if (args.length > 2) {
                deletionAfterRestart(port);
            } else {
                deletionBeforeRestart(port);
                revocationBeforeRestart(port);
            }
        } else if (args.length > 1 && args[1].equals("desktop-session")) {
            if (args.length > 2) {
                afterRestart(port, false);
            } else {
                first(port);
                desktopSession(port);
                travelBeforeRestart(port, false);
            }
        } else if (args.length > 1 && args[1].equals("paid-travel")) {
            if (args.length > 2) {
                afterRestart(port, true);
            } else {
                first(port);
                travelBeforeRestart(port, true);
            }
        } else if (args.length > 1) {
            afterRestart(port, false);
        } else {
            first(port);
            travelBeforeRestart(port, false);
        }
    }

    /**
     * Exercise two-step deletion, recovery from an actual save failure, and revoked game credentials.
     * @param port private test server
     * @throws Exception if a response or boundary differs from the accepted result
     */
    private static void deletionBeforeRestart(int port) throws Exception {
        try (var primary = new AccountLink(port); var recovering = new AccountLink(port);
             var challenger = new AccountLink(port); var stranger = new AccountLink(port)) {
            reply(primary, op("register").setLogin("robin").setPassword(TEST_PASSWORD), "REGISTERED");
            String ticket = reply(primary, op("login").setLogin("robin").setPassword(TEST_PASSWORD), "SIGNED_IN").getToken();
            String hero = reply(primary, create("Robin", "human"), "CHARACTER_CREATED").getRoster().getHeroes(0).getId();
            String spare = reply(primary, create("Mira", "orc"), "CHARACTER_CREATED").getRoster().getHeroes(1).getId();
            reply(primary, select(hero), "CHARACTER_SELECTED");
            status(primary, "enter", "ENTERED");
            reply(primary, deletion("delete-preview", hero, ""), "INVALID_ORDER");
            var owner = new Browser(port);
            require(owner.post(Map.of("action", "login", "login", "robin", "password", TEST_PASSWORD)).contains("SIGNED_IN"),
                    "separate browser owner is authenticated");
            require(owner.post(Map.of("action", "delete-preview", "hero", hero)).contains("CHARACTER_BUSY"),
                    "browser cannot prepare deletion while owner is in-world");

            reply(primary, op("play").setPlay(Play.newBuilder().setAction("move").setX(3).setY(1)), "ACCEPTED");
            long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
            while (status(primary, "frame", "").getPlay().getActors(0).getX() != 3.5 && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            require(status(primary, "frame", "").getPlay().getActors(0).getX() == 3.5, "arrived at distinct unsaved cell");
            Path path = Path.of("snapshots", "player~hero-" + hero + ".json");
            byte[] stale = Files.readAllBytes(path);
            Files.delete(path);
            Files.createDirectory(path);
            primary.close();
            try {
                deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
                String status;
                do {
                    status = recovering.request(op("resume").setToken(ticket)).getMessage();
                    Thread.sleep(25);
                } while (status.equals("RESUME_UNAVAILABLE") && System.nanoTime() < deadline);
                require(status.equals("ACCOUNT_OPERATION_FAILED"), "actual final-save failure retains recovery lease");
            } finally {
                Files.delete(path);
            }
            var recovered = reply(recovering, op("resume").setToken(ticket), "RESUMED");
            require(recovered.getRoster().getSelected().equals(hero), "same figure after transient cleanup failure");
            require(status(recovering, "frame", "").getPlay().getActors(0).getX() == 3.5, "retried save preserves the late position");

            String offer = robinOffer(challenger);
            Path register = Path.of("snapshots", "accounts~local.json");
            byte[] confirmedRegister = Files.readAllBytes(register);
            Files.delete(register);
            Files.createDirectory(register);
            try {
                reply(recovering, op("change").setPassword(TEST_PASSWORD).setReplacement("Temporary-change-P255"),
                        "ACCOUNT_OPERATION_FAILED");
                status(recovering, "frame", "");
            } finally {
                Files.delete(register);
                Files.write(register, confirmedRegister);
            }
            status(recovering, "logout", "SIGNED_OUT");
            reply(challenger, op("take").setReplacement(offer), "OFFER_UNAVAILABLE");
            reply(challenger, op("resume").setToken(recovered.getToken()), "RESUME_UNAVAILABLE");
            reply(challenger, op("login").setLogin("robin").setPassword(TEST_PASSWORD), "SIGNED_IN");
            reply(challenger, deletion("delete-confirm", hero, "00000000-0000-4000-8000-000000000055"), "DELETION_UNAVAILABLE");
            String order = reply(challenger, deletion("delete-preview", hero, ""), "DELETION_CONFIRM_REQUIRED").getReplacement();
            reply(challenger, deletion("delete-confirm", spare, order), "DELETION_UNAVAILABLE");
            reply(stranger, op("register").setLogin("wren").setPassword(TEST_PASSWORD), "REGISTERED");
            reply(stranger, op("login").setLogin("wren").setPassword(TEST_PASSWORD), "SIGNED_IN");
            reply(stranger, deletion("delete-confirm", hero, order), "DELETION_UNAVAILABLE");
            require(reply(challenger, deletion("delete-confirm", hero, order), "CHARACTER_DELETED").getRoster().getHeroesCount() == 1,
                    "confirmation removes exactly one roster entry");
            reply(challenger, deletion("delete-confirm", hero, order), "CHARACTER_DELETED");
            reply(stranger, deletion("delete-confirm", hero, order), "DELETION_UNAVAILABLE");
            Files.write(path, stale);
            Files.writeString(Path.of("deletion-probe-ids"), hero + "\n" + order + "\n" + spare);
        }
        System.out.println("DELETION_WIRE_OK owner-order revoked-leases retry-late-position");
    }

    /**
     * Revoke an active account while its specific visit is awaiting a recoverable save.
     * @param port private test server
     * @throws Exception if a response or boundary differs from the accepted result
     */
    private static void revocationBeforeRestart(int port) throws Exception {
        var admin = new Browser(port);
        require(admin.post(Map.of("action", "login", "login", "admin", "password", BOOTSTRAP)).contains("SIGNED_IN"),
                "bootstrap browser authenticated");
        require(admin.post(Map.of("action", "change", "password", BOOTSTRAP, "replacement", TEST_PASSWORD))
                .contains("PASSWORD_CHANGED"), "bootstrap password replaced");
        require(admin.post(Map.of("action", "login", "login", "admin", "password", TEST_PASSWORD)).contains("Kontoverwaltung"),
                "browser administrator is ready");
        String resetPassword = "Temporary-reset-P255";
        String nextPassword = "Changed-reset-P255";
        try (var active = new AccountLink(port); var replacement = new AccountLink(port)) {
            reply(active, op("register").setLogin("sparrow").setPassword(TEST_PASSWORD), "REGISTERED");
            String token = reply(active, op("login").setLogin("sparrow").setPassword(TEST_PASSWORD), "SIGNED_IN").getToken();
            String hero = reply(active, create("Sparrow", "orc"), "CHARACTER_CREATED").getRoster().getHeroes(0).getId();
            reply(active, select(hero), "CHARACTER_SELECTED");
            status(active, "enter", "ENTERED");
            String offer = reply(replacement, op("login").setLogin("sparrow").setPassword(TEST_PASSWORD), "TAKEOVER_OFFER")
                    .getReplacement();
            Path snapshot = Path.of("snapshots", "player~hero-" + hero + ".json");
            Files.delete(snapshot);
            Files.createDirectory(snapshot);
            try {
                require(admin.post(Map.of("action", "reset", "login", "sparrow", "replacement", resetPassword)).contains("UPDATED"),
                        "reset acknowledges despite the departing character's blocked save");
                reply(replacement, op("take").setReplacement(offer), "OFFER_UNAVAILABLE");
                reply(replacement, op("resume").setToken(token), "RESUME_UNAVAILABLE");
                try {
                    active.request(op("frame"));
                    throw new AssertionError("Revoked transport still requested a frame");
                } catch (IOException expected) {
                    // The retired connection has no route back to its old authority.
                }
                reply(replacement, op("login").setLogin("sparrow").setPassword(resetPassword), "PASSWORD_CHANGE_REQUIRED");
                reply(replacement, op("change").setPassword(resetPassword).setReplacement(nextPassword), "PASSWORD_CHANGED");
                reply(replacement, select(hero), "CHARACTER_SELECTED");
                status(replacement, "enter", "ACCOUNT_OPERATION_FAILED");
            } finally {
                Files.delete(snapshot);
            }
            status(replacement, "enter", "ENTERED");
        }
        System.out.println("DELETION_REVOKE_OK password-reset-fenced exact-save-retry");
    }

    /**
     * Recover the original receipt and reuse the case-insensitive name after process restart.
     * @param port reopened isolated server
     * @throws Exception if the restored result differs from the confirmed deletion
     */
    private static void deletionAfterRestart(int port) throws Exception {
        var ids = Files.readAllLines(Path.of("deletion-probe-ids"));
        try (var client = AccountLink.personal(port)) {
            var signed = reply(client, op("login").setLogin("robin").setPassword(TEST_PASSWORD), "SIGNED_IN");
            require(signed.getRoster().getHeroesCount() == 1 && signed.getRoster().getHeroes(0).getId().equals(ids.get(2)),
                    "only the unaffected character remains after restart");
            reply(client, select(ids.get(0)), "CHARACTER_UNAVAILABLE");
            reply(client, deletion("delete-confirm", ids.get(0), ids.get(1)), "CHARACTER_DELETED");
            var roster = reply(client, create("ROBIN", "human"), "CHARACTER_CREATED").getRoster();
            require(roster.getHeroesList().stream().noneMatch(character -> character.getId().equals(ids.get(0))),
                    "reused name has a new stable identity");
            var browser = new Browser(port);
            require(browser.post(Map.of("action", "login", "login", "robin", "password", TEST_PASSWORD)).contains("SIGNED_IN"),
                    "browser reopens owner account");
            var offered = browser.post(Map.of("action", "delete-preview", "hero", ids.get(2)));
            Matcher form = Pattern.compile("name=order value=([a-f0-9-]+)").matcher(offered);
            require(form.find(), "browser offers a separate confirmation form");
            require(browser.post(Map.of("action", "delete-confirm", "hero", ids.get(2), "order", form.group(1)))
                    .contains("CHARACTER_DELETED"), "browser confirms exactly its own offer");
            require(status(client, "roster", "ROSTER").getRoster().getHeroesCount() == 1, "both adapters share one roster");
        }
        System.out.println("DELETION_RESTART_OK private-receipt original-name browser-confirmation");
    }

    /**
     * Create an exact generated deletion operation without changing the protocol schema.
     * @param operation preview or confirmation discriminator
     * @param hero stable character UUID
     * @param order explicitly accepted deletion UUID or empty for preview
     * @return request builder
     */
    private static Account.Builder deletion(String operation, String hero, String order) {
        return op(operation).setRoster(Roster.newBuilder().setSelected(hero)).setReplacement(order);
    }

    /**
     * Verify browser administration, private roster, takeover, disconnect and durable order replay.
     * @param port private test server
     * @throws Exception on test or transport failure
     */
    private static void first(int port) throws Exception {
        try {
            new AccountLink(port, AccountWire.greeting(false).toBuilder().setMajor(2).build()).close();
            throw new AssertionError("Wrong account protocol version was accepted");
        } catch (IOException expected) {
            // The incompatible peer never gets an authenticated account connection.
        }
        var admin = new Browser(port);
        var visitor = new Browser(port);
        require(admin.foreignOrigin() == 403, "cross-origin browser form");
        require(admin.post(Map.of("action", "login", "login", "admin", "password", BOOTSTRAP)).contains("SIGNED_IN"),
                "browser bootstrap login");
        require(admin.post(Map.of("action", "change", "password", BOOTSTRAP, "replacement", BOOTSTRAP))
                .contains("PASSWORD_UNCHANGED"), "browser rejects identical mandatory password change");
        require(admin.post(Map.of("action", "create", "name", "Forbidden", "race", "human"))
                .contains("PASSWORD_CHANGE_REQUIRED"), "browser still requires mandatory password change");
        try (var firstAdmin = new AccountLink(port)) {
            reply(firstAdmin, op("login").setLogin("admin").setPassword(BOOTSTRAP), "PASSWORD_CHANGE_REQUIRED");
            reply(firstAdmin, op("change").setPassword(BOOTSTRAP).setReplacement(BOOTSTRAP), "PASSWORD_UNCHANGED");
            status(firstAdmin, "roster", "PASSWORD_CHANGE_REQUIRED");
        }
        require(admin.post(Map.of("action", "change", "password", BOOTSTRAP, "replacement", TEST_PASSWORD))
                .contains("PASSWORD_CHANGED"), "browser password change");
        require(admin.post(Map.of("action", "login", "login", "admin", "password", TEST_PASSWORD)).contains("Kontoverwaltung"),
                "browser administrator");
        require(admin.post(Map.of("action", "flags", "login", "admin", "active", "on")).contains("LAST_ADMIN"),
                "last active administrator");
        require(visitor.post(Map.of("action", "register", "login", "robin", "password", TEST_PASSWORD)).contains("REGISTERED"),
                "browser registration");
        require(visitor.post(Map.of("action", "login", "login", "robin", "password", TEST_PASSWORD))
                .contains("Eigene Figuren"), "user browser roster");
        require(visitor.post(Map.of("action", "flags", "login", "admin", "active", "on")).contains("ADMIN_REQUIRED"),
                "ordinary account cannot manage users");
        require(admin.post(Map.of("action", "registration")).contains("UPDATED"), "registration switch");
        require(visitor.post(Map.of("action", "logout")).contains("SIGNED_OUT"), "browser logout");

        try (var primary = new AccountLink(port); var replacement = new AccountLink(port);
             var resumed = new AccountLink(port); var observer = new AccountLink(port)) {
            status(primary, "roster", "ACCOUNT_REQUIRED");
            reply(primary, op("login").setLogin("robin").setPassword(TEST_PASSWORD), "SIGNED_IN");
            status(primary, "enter", "CHARACTER_UNAVAILABLE");
            Account created = reply(primary, create("Robin", "human"), "CHARACTER_CREATED");
            String hero = created.getRoster().getHeroes(0).getId();
            reply(primary, select(hero), "CHARACTER_SELECTED");
            status(primary, "enter", "ENTERED");
            String staleOffer = robinOffer(replacement);
            String currentOffer = robinOffer(replacement);
            require(!staleOffer.isEmpty() && !staleOffer.equals(currentOffer), "fresh exact takeover offer");
            status(replacement, "take", "OFFER_UNAVAILABLE");
            reply(replacement, op("take").setReplacement(staleOffer), "OFFER_UNAVAILABLE");
            status(primary, "frame", "");
            require(reply(replacement, op("take").setReplacement(currentOffer), "TAKEN_OVER")
                    .getRoster().getSelected().equals(hero), "retained hero on takeover");
            try {
                status(primary, "frame", "");
                throw new AssertionError("Old connection confirmed a new request");
            } catch (IOException expected) {
                // A fenced socket cannot request a frame or submit a possession change.
            }

            require(admin.post(Map.of("action", "registration", "open", "on")).contains("UPDATED"), "reopen registration");
            reply(observer, op("register").setLogin("mira").setPassword(TEST_PASSWORD), "REGISTERED");
            reply(observer, op("login").setLogin("mira").setPassword(TEST_PASSWORD), "SIGNED_IN");
            reply(observer, select(hero), "CHARACTER_UNAVAILABLE");
            Account other = reply(observer, create("Mira", "orc"), "CHARACTER_CREATED");
            reply(observer, select(other.getRoster().getHeroes(0).getId()), "CHARACTER_SELECTED");
            status(observer, "enter", "ENTERED");

            Account snapshot = status(replacement, "frame", "");
            String shield = snapshot.getPlay().getItemsList().stream()
                    .filter(item -> item.getX() == 2.5 && item.getY() == 1.5).findFirst().orElseThrow().getId();
            var otherView = status(observer, "frame", "").getPlay();
            require(otherView.getActorsCount() == 1 && otherView.getActors(0).getName().equals("Mira")
                    && !otherView.hasTerrain() && otherView.getInventoryCount() == 0
                    && otherView.getItemsCount() == 1 && otherView.getItems(0).getId().equals(shield),
                    "no foreign actors or terrain and only the reachable ground find");
            String ticket = reply(replacement, op("roster"), "ROSTER").getToken();
            replacement.submit(op("play").setPlay(Play.newBuilder().setAction("pickup").setActionId(ORDER).setItem(shield)));
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            boolean booked = false;
            while (System.nanoTime() < deadline) {
                if (status(observer, "frame", "").getPlay().getItemsList().stream().noneMatch(item -> item.getId().equals(shield))) {
                    booked = true;
                    break;
                }
                Thread.sleep(25);
            }
            require(booked, "observer sees claimed shield before owner consumes reply");
            replacement.close();
            Account recovery = null;
            deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (System.nanoTime() < deadline) {
                Account response = resumed.request(op("resume").setToken(ticket));
                if ("RESUMED".equals(response.getMessage())) {
                    recovery = response;
                    break;
                }
                Thread.sleep(25);
            }
            require(recovery != null && recovery.getRoster().getSelected().equals(hero), "same character on resume");
            require(!ticket.equals(recovery.getToken()), "resume rotates ticket");
            reply(observer, receipt(), "RECEIPT_UNAVAILABLE");
            var result = reply(resumed, receipt(), "").getPlay().getReceipt();
            require(result.getItem().equals(shield) && "APPLIED".equals(result.getMessage()) && result.getRevision() == 1,
                    "private original receipt retrieved without a second action");
            require(status(resumed, "frame", "").getPlay().getInventoryList().equals(java.util.List.of(shield)),
                    "one item after recovery");
            retryInterruptedTakeover(port, observer, other.getRoster().getHeroes(0).getId());
            require(visitor.post(Map.of("action", "login", "login", "mira", "password", TEST_PASSWORD))
                    .contains("SIGNED_IN"), "second browser session before revocation");
            require(admin.post(Map.of("action", "flags", "login", "mira", "wizard", "on"))
                    .contains("UPDATED"), "administrator locks account independently of wizard role");
            try (var denied = new AccountLink(port)) {
                reply(denied, op("login").setLogin("mira").setPassword(TEST_PASSWORD), "LOGIN_REJECTED");
            }
            require(!visitor.get().contains("Figur anlegen"), "revoked browser session loses roster access");
            require(admin.post(Map.of("action", "flags", "login", "mira", "active", "on", "wizard", "on"))
                    .contains("UPDATED"), "unlock wizard without granting account administration");
            String wizardPage = visitor.post(Map.of("action", "login", "login", "mira", "password", TEST_PASSWORD));
            require(wizardPage.contains("SIGNED_IN") && !wizardPage.contains("Kontoverwaltung"),
                    "same browser signs in again after revocation and wizard has no account administration");
            require(admin.get().contains("Kontoverwaltung"), "game takeover leaves browser admin session active");
            var selected = reply(resumed, career(CareerOrder.Operation.CHOOSE, "mage"), "").getPlay().getCareerState();
            require(selected.getProfession().equals("MAGE") && selected.getLevel() == 1
                    && selected.getResourceLimit() == 172 && selected.getVersion() == 1, "initial confirmed class");
            require(reply(resumed, career(CareerOrder.Operation.STATUS, ""), "").getPlay().getCareerState().equals(selected),
                    "own class status uses confirmed state");
            reply(resumed, career(CareerOrder.Operation.CHOOSE, "warrior"), "CAREER_ALREADY_CONFIRMED");
            reply(resumed, career(CareerOrder.Operation.START_EXERCISE, "arcane"), "CAREER_COURSE_UNAVAILABLE");
            status(resumed, "logout", "SIGNED_OUT");
        }
        System.out.println("ACCOUNT_WIRE_OK browser roles roster takeover resume receipt");
    }

    /**
     * Move to an authored public exit, lose its reply, and recover the new visit using the real client.
     * @param port private packaged server
     * @param paid whether the disposable map requires the quoted payment workflow
     * @throws Exception if travel, transport or receipt recovery fails
     */
    private static void travelBeforeRestart(int port, boolean paid) throws Exception {
        try (var source = new AccountLink(port); var target = new AccountLink(port)) {
            var login = reply(source, op("login").setLogin("robin").setPassword(TEST_PASSWORD), "SIGNED_IN");
            String id = login.getRoster().getHeroes(0).getId();
            if (paid) {
                seedTravelWallet(id);
            }
            reply(source, select(id), "CHARACTER_SELECTED");
            status(source, "enter", "ENTERED");
            reply(source, paid ? travelPreview() : travelOrder(), "TRAVEL_UNAVAILABLE");
            reply(source, op("play").setPlay(Play.newBuilder().setAction("move").setX(5).setY(1)), "ACCEPTED");
            long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
            boolean atExit = false;
            while (System.nanoTime() < deadline) {
                var actor = status(source, "frame", "").getPlay().getActors(0);
                if (actor.getX() == 5.5 && actor.getY() == 1.5) {
                    atExit = true;
                    break;
                }
                Thread.sleep(25);
            }
            require(atExit, "the current visit approached the exit on foot");
            var confirmation = travelOrder();
            if (paid) {
                var quote = reply(source, travelPreview(), "TRAVEL_QUOTED").getPlay();
                require(quote.hasLocalPassage() && quote.getLocalPassage().getFare() == 4
                        && quote.getLocalPassage().hasQuote()
                        && quote.getLocalPassage().getDestination().equals("zone:uebungsplatz") && quote.getX() == 1 && quote.getY() == 1,
                        "local quote fixes the charged fare and named destination");
                confirmation.setPlay(confirmation.getPlay().toBuilder().setPassageQuote(quote.getLocalPassage().getQuote()));
            }
            source.submit(confirmation);
            Path batch = Path.of("snapshots", ".possessions.json");
            deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
            while (!Files.readString(batch).contains(TRAVEL_ORDER) && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            require(Files.readString(batch).contains(TRAVEL_ORDER), "travel committed before reply was consumed");
            source.close();

            boolean resumed = false;
            deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
            while (System.nanoTime() < deadline) {
                var response = target.request(op("resume").setToken(login.getToken()));
                if (response.getMessage().equals("RESUMED")) {
                    resumed = true;
                    break;
                }
                Thread.sleep(25);
            }
            require(resumed, "new connection restored the committed arrival");
            var receipt = reply(target, travelReceipt(), "TRAVEL_CONFIRMED").getPlay();
            checkTravelReceipt(receipt, paid);
            require(receipt.equals(reply(target, travelOrder(), "TRAVEL_CONFIRMED").getPlay()), "exact travel replay");
            var actor = status(target, "frame", "").getPlay().getActors(0);
            require(actor.getX() == 1.5 && actor.getY() == 1.5, "confirmed target visit projects its arrival");
        }
        System.out.println("TRAVEL_WIRE_OK explicit-exit response-loss current-visit original-receipt");
        if (paid) {
            System.out.println("LOCAL_PASSAGE_P272_OK fare=4 original-receipt=retained response-loss=recovered");
        }
    }

    /**
     * Prepare the disposable owner's starting wallet before entering the paid-route exercise.
     * @param hero exact synthetic roster UUID confirmed by the packaged account flow
     * @throws java.io.IOException if the isolated snapshot cannot be seeded
     */
    private static void seedTravelWallet(String hero) throws java.io.IOException {
        String owner = "hero-" + UUID.fromString(hero);
        Files.writeString(Path.of("snapshots", "wallet~" + owner + ".json"), """
                {"class":"de.jadventure.business.world.trade.Wallet","name":"%s","balance":10}
                """.formatted(owner), java.nio.file.StandardOpenOption.CREATE_NEW);
    }

    /** {@return original public travel intent} */
    private static Account.Builder travelOrder() {
        return op("play").setPlay(Play.newBuilder().setAction("travel").setActionId(TRAVEL_ORDER)
                .setItem("zone:fundwiese/zum-uebungsplatz"));
    }

    /** {@return read-only exact request for the disposable paid public exit} */
    private static Account.Builder travelPreview() {
        return op("play").setPlay(Play.newBuilder().setAction("travel-preview").setActionId(TRAVEL_ORDER)
                .setItem("zone:fundwiese/zum-uebungsplatz"));
    }

    /** {@return historical travel lookup} */
    private static Account.Builder travelReceipt() {
        return op("play").setPlay(Play.newBuilder().setAction("travel-receipt").setActionId(TRAVEL_ORDER));
    }

    /**
     * Compare the exact historical location independently of the current view.
     * @param receipt private response for the test order
     * @param paid whether the exact route carried the original local payment fields
     */
    private static void checkTravelReceipt(Play receipt, boolean paid) {
        require(receipt.getActionId().equals(TRAVEL_ORDER) && receipt.getNotice().equals("zone:uebungsplatz")
                && receipt.getX() == 1 && receipt.getY() == 1, "original arrival on the public target");
        if (paid) {
            require(receipt.hasLocalPassage() && receipt.getLocalPassage().getFare() == 4
                    && receipt.getLocalPassage().getDepartureX() == 5 && !receipt.getLocalPassage().getSourceVisit().isEmpty()
                    && !receipt.getLocalPassage().hasQuoteUntilMs(), "exact original debit and departure survive lookup");
        }
    }

    /**
     * Force a temporary snapshot read failure during takeover of a disconnected character.
     * @param port isolated packaged server's bound port
     * @param original connection that owns the synthetic Mira character
     * @param hero exact synthetic character UUID
     * @throws Exception if the retained offer fails after restoring the snapshot
     */
    private static void retryInterruptedTakeover(int port, AccountLink original, String hero) throws Exception {
        Path snapshot = Path.of("snapshots", "player~hero-" + hero + ".json");
        FileTime marker = FileTime.fromMillis(0);
        Files.setLastModifiedTime(snapshot, marker);
        original.close();
        long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
        while (Files.getLastModifiedTime(snapshot).equals(marker) && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        require(!Files.getLastModifiedTime(snapshot).equals(marker), "disconnect saved the selected character");
        byte[] saved = Files.readAllBytes(snapshot);
        try (var successor = new AccountLink(port)) {
            String offer = reply(successor, op("login").setLogin("mira").setPassword(TEST_PASSWORD), "TAKEOVER_OFFER")
                    .getReplacement();
            try {
                Files.writeString(snapshot, "unreadable synthetic snapshot");
                reply(successor, op("take").setReplacement(offer), "ACCOUNT_OPERATION_FAILED");
            } finally {
                Files.write(snapshot, saved);
            }
            require(reply(successor, op("take").setReplacement(offer), "TAKEN_OVER")
                    .getRoster().getSelected().equals(hero), "takeover retains exact offer and figure on retry");
        }
    }

    /**
     * Read persisted account, hero and original possession receipt after a process restart.
     * @param port private restarted server
     * @throws Exception if the restored result differs
     */
    private static void afterRestart(int port, boolean paid) throws Exception {
        try (var client = new AccountLink(port)) {
            Account login = reply(client, op("login").setLogin("robin").setPassword(TEST_PASSWORD), "SIGNED_IN");
            require(login.getRoster().getHeroesCount() == 1, "persisted roster");
            reply(client, select(login.getRoster().getHeroes(0).getId()), "CHARACTER_SELECTED");
            status(client, "enter", "ENTERED");
            var receipt = reply(client, receipt(), "").getPlay().getReceipt();
            require("APPLIED".equals(receipt.getMessage()) && receipt.getRevision() == 1, "persisted receipt");
            var holdings = status(client, "frame", "").getPlay().getInventoryList();
            require(holdings.contains(receipt.getItem()) && holdings.size() > 1, "original shield and starter pieces after restart");
            var saved = reply(client, career(CareerOrder.Operation.STATUS, ""), "").getPlay().getCareerState();
            var replay = reply(client, career(CareerOrder.Operation.CHOOSE, "mage"), "").getPlay().getCareerState();
            require(saved.equals(replay) && saved.getProfession().equals("MAGE") && saved.getResourceLimit() == 172,
                    "same confirmed class after restart");
            require(status(client, "frame", "").getPlay().getInventoryList().equals(holdings),
                    "equivalent selection retains exact possessions");
            checkTravelReceipt(reply(client, travelReceipt(), "TRAVEL_CONFIRMED").getPlay(), paid);
            var actor = status(client, "frame", "").getPlay().getActors(0);
            require(actor.getX() == 1.5 && actor.getY() == 1.5, "confirmed destination after process restart");
        }
        System.out.println("CAREER_WIRE_OK choice=1 resources=172 restart=restored");
        System.out.println("ACCOUNT_RESTART_OK");
        System.out.println("TRAVEL_RESTART_OK");
        if (paid) {
            System.out.println("LOCAL_PASSAGE_RESTART_P272_OK original-fare=4 original-arrival=confirmed");
        }
    }

    /**
     * Start a generated operation.
     * @param name operation discriminator
     * @return request builder
     */
    private static Account.Builder op(String name) {
        return Account.newBuilder().setOperation(name);
    }

    /**
     * Request one authorized private career operation using the packaged protocol.
     * @param operation expected class operation
     * @param choice profession selection if requested
     * @return generated request
     */
    private static Account.Builder career(CareerOrder.Operation operation, String choice) {
        return op("play").setPlay(Play.newBuilder().setCareerOrder(
                CareerOrder.newBuilder().setOperation(operation).setChoice(choice)));
    }

    /**
     * Build a character creation request.
     * @param name displayed name
     * @param race catalogue ID
     * @return generated request
     */
    private static Account.Builder create(String name, String race) {
        return op("create").setRoster(Roster.newBuilder().setName(name).setRace(race));
    }

    /**
     * Build a character selection request.
     * @param hero character UUID
     * @return generated request
     */
    private static Account.Builder select(String hero) {
        return op("select").setRoster(Roster.newBuilder().setSelected(hero));
    }

    /**
     * Verify the desktop read-only roster and offer bound with packaged clients and two signed-in accounts.
     * The preceding account pass exercises the original receipt after losing the mutation reply.
     * @param port private test server initialized by {@link #first(int)}
     * @throws Exception if a response or boundary differs from the accepted result
     */
    private static void desktopSession(int port) throws Exception {
        var challengers = new ArrayList<AccountLink>();
        try (var owner = new AccountLink(port); var administrator = new AccountLink(port)) {
            reply(owner, op("register").setLogin("p261owner").setPassword(TEST_PASSWORD), "REGISTERED");
            Account entered = reply(owner, op("login").setLogin("p261owner").setPassword(TEST_PASSWORD), "SIGNED_IN");
            require(!entered.getAccountAdmin() && entered.hasRoster(), "ordinary account owns an unprivileged roster");
            Account created = reply(owner, create("Scout", "orc"), "CHARACTER_CREATED");
            String hero = created.getRoster().getHeroes(0).getId();
            reply(owner, op("admin-roster").setLogin("admin"), "ADMIN_REQUIRED");
            Account admin = reply(administrator, op("login").setLogin("admin").setPassword(TEST_PASSWORD), "SIGNED_IN");
            require(admin.getAccountAdmin(), "administrator receives its current capability");
            Account found = reply(administrator, op("admin-roster").setLogin("p261owner"), "ADMIN_ROSTER");
            require(found.getAdminRoster().getHeroesCount() == 1 && !found.hasRoster() && !found.hasPlay()
                    && found.getToken().isEmpty() && found.getReplacement().isEmpty(), "foreign roster is read-only and carries no authority");
            var label = found.getAdminRoster().getHeroes(0);
            require(label.getName().equals("Scout") && label.getRace().equals("orc") && label.getAllFields().size() == 2,
                    "only name and race are released");
            require(reply(administrator, op("admin-roster").setLogin("p261unknown"), "ADMIN_ROSTER")
                    .getAdminRoster().getHeroesCount() == 0, "unknown inspected account has an empty roster");
            reply(administrator, op("admin-roster").setLogin("p261owner").setRoster(Roster.newBuilder().setSelected(hero)), "INVALID_ORDER");
            reply(administrator, select(hero), "CHARACTER_UNAVAILABLE");
            status(administrator, "enter", "CHARACTER_UNAVAILABLE");

            reply(owner, select(hero), "CHARACTER_SELECTED");
            status(owner, "enter", "ENTERED");
            var offers = new HashSet<String>();
            String firstOffer = "";
            for (int count = 0; count <= 11; count++) {
                var challenger = new AccountLink(port);
                challengers.add(challenger);
                Account answer = reply(challenger, op("login").setLogin("p261owner").setPassword(TEST_PASSWORD),
                        count == 11 ? "ACCOUNT_BUSY" : "TAKEOVER_OFFER");
                if (count < 11) {
                    String offer = answer.getReplacement();
                    require(!offer.isEmpty() && offers.add(offer), "each accepted challenge has a distinct offer");
                    if (count == 0) {
                        firstOffer = offer;
                    }
                } else {
                    require(answer.getReplacement().isEmpty(), "the twelfth challenger receives no offer");
                }
            }
            status(owner, "frame", "");
            Account takeover = reply(challengers.getFirst(), op("take").setReplacement(firstOffer), "TAKEN_OVER");
            require(takeover.getRoster().getSelected().equals(hero), "confirmed offer restores the exact owner character");
            status(challengers.getFirst(), "logout", "SIGNED_OUT");
        } finally {
            challengers.forEach(AccountLink::close);
        }
        System.out.println("DESKTOP_SESSION_P261_OK offers=11 admin=name+race foreign-admission=denied");
    }

    /**
     * Request an exact takeover offer for the synthetic Robin account.
     * @param link new compatible generated connection
     * @return the opaque offer identifier
     * @throws Exception if the simulated network command fails
     */
    private static String robinOffer(AccountLink link) throws Exception {
        return reply(link, op("login").setLogin("robin").setPassword(TEST_PASSWORD), "TAKEOVER_OFFER")
                .getReplacement();
    }

    /** {@return original receipt read request} */
    private static Account.Builder receipt() {
        return op("frame").setPlay(Play.newBuilder().setReceiptQuery(ORDER));
    }

    /**
     * Send an operation without additional fields.
     * @param peer actual local desktop adapter
     * @param operation operation discriminator
     * @param expected expected status
     * @return permitted response
     * @throws Exception if the transport or expectation fails
     */
    private static Account status(AccountLink peer, String operation, String expected) throws Exception {
        return reply(peer, op(operation), expected);
    }

    /**
     * Confirm a response and avoid dumping user or session fields on test failures.
     * @param peer actual local desktop adapter
     * @param request generated request
     * @param expected expected outcome
     * @return verified response
     * @throws Exception on network or validation failure
     */
    private static Account reply(AccountLink peer, Account.Builder request, String expected) throws Exception {
        Account answer = peer.request(request);
        require(expected.equals(answer.getMessage()), request.getOperation() + " expected " + expected
                + " but received " + answer.getMessage());
        return answer;
    }

    /**
     * Fail the smoke test with a safe observation.
     * @param condition expected state
     * @param label named check
     */
    private static void require(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }

    /** Browser protocol harness using real same-origin forms and a private cookie jar. */
    private static final class Browser {
        /** Physical local origin. */
        private final String origin;
        /** DOM entry path. */
        private final URI uri;
        /** Isolated HTTP session. */
        private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .proxy(HttpClient.Builder.NO_PROXY).cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(4)).build();

        /**
         * Start a private cookie jar for one browser participant.
         * @param port bound local port
         */
        private Browser(int port) {
            origin = "http://127.0.0.1:" + port;
            uri = URI.create(origin + "/account");
        }

        /**
         * Load the current local form or dashboard.
         * @return HTML response body
         * @throws Exception if HTTP communication fails
         */
        private String get() throws Exception {
            return http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).body();
        }

        /**
         * Check the endpoint rejects a foreign-origin POST.
         * @return HTTP status
         * @throws Exception if HTTP communication fails
         */
        private int foreignOrigin() throws Exception {
            return send("action=login", "http://other.invalid").statusCode();
        }

        /**
         * Submit a real scoped browser form with its rendered token.
         * @param fields form's requested fields
         * @return updated page or safe rejection
         * @throws Exception if HTTP or token extraction fails
         */
        private String post(Map<String, String> fields) throws Exception {
            var matcher = FORM_KEY.matcher(get());
            require(matcher.find(), "rendered form token");
            String body = fields.entrySet().stream().map(entry -> entry.getKey() + "="
                            + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                    .collect(Collectors.joining("&", "csrf=" + matcher.group(1) + "&", ""));
            return send(body, origin).body();
        }

        /**
         * Send the actual URL-encoded POST.
         * @param body request body
         * @param source request origin header
         * @return HTTP response
         * @throws Exception if HTTP communication fails
         */
        private HttpResponse<String> send(String body, String source) throws Exception {
            return http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6))
                            .header("Content-Type", "application/x-www-form-urlencoded").header("Origin", source)
                            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
