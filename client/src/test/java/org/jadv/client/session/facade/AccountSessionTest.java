package org.jadv.client.session.facade;

import com.google.protobuf.ByteString;
import com.google.protobuf.Struct;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.account.AccountForm;
import org.jadv.client.account.AccountView;
import org.jadv.client.account.HumanPreview;
import org.jadv.client.menu.Overlay;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.quest.StoryPanel;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.model.ModelsTest;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.session.CareerView;
import org.jadv.client.session.Commands;
import org.jadv.client.session.OutfitSelection;
import org.jadv.client.trade.CartPanel;
import org.jadv.client.workspace.tools.ScrollableToolForm;
import org.jadv.client.wizard.WizardCanvas;
import org.jadv.client.wizard.WizardPreference;
import org.jadv.client.wizard.WizardVisit;
import org.jadv.client.wizard.authoring.TerrainPaletteTest;
import org.jadv.client.wizard.model.WizardIntervention;
import org.jadv.client.wizard.model.WizardMap;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.DeskView;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.codec.Wire;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.jadv.client.session.facade.AccountSession.Page.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Exercise the production binary connection with disposable loopback peers and home directories. */
@Tag("JADV-40")
@Timeout(15)
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class AccountSessionTest {
    /** Isolated profile, including the server address list. */
    @TempDir Path home;

    /** Send an incompatible version and a greeting without required capabilities. Neither permits login.
     * @throws Exception if the loopback exchange cannot complete
     */
    @Test @Tag("JADV-137") void incompatibleGreeting() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home)) {
            for (var body : List.of(new byte[]{8, 2, 16, 63, 24, 63}, new byte[]{8, 3, 16, 1, 24, 63})) {
                session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
                try (var peer = hello(listener)) {
                    send(peer, new Wire(Wire.Kind.READY, 0, 0, 0, 0, ByteString.copyFrom(body)));
                    await(session, ENTRY);
                    assertTrue(session.status().contains("Protokollversion"));
                    assertEquals(-1, peer.getInputStream().read());
                }
            }
            assertTrue(session.history().isEmpty());
            assertFalse(Files.exists(home.resolve(".jadventure/servers.txt")));
        }
    }

    /** Registration obeys the announced policy. Invalid addresses and server text never enter history.
     * @throws Exception if the loopback exchange or profile check fails
     */
    @Test @Tag("JADV-69") @Tag("JADV-37") void registrationAndCorrections() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home)) {
            session.enter("ws://Geheim-Test12@localhost", "Testkonto", "Geheim-Test12", false);
            assertEquals(ENTRY, session.page());
            assertTrue(session.status().startsWith("Serveradresse prüfen"));
            assertFalse(session.status().contains("Geheim"));
            String url = address(listener);
            session.enter(url, "Testkonto", "Geheim-Test12", true);
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, false));
                await(session, ENTRY);
                assertEquals("Registrierung geschlossen.", session.status());
                assertEquals(-1, peer.getInputStream().read());
            }
            session.enter(url, "Testkonto", "Geheim-Test12", true);
            try (var peer = ready(listener, "register")) {
                reply(peer, AccountPacket.command(2, "registered", "", "", "", ""));
                await(session, ENTRY);
                assertEquals("Konto erstellt. Bitte anmelden.", session.status());
                assertEquals("Testkonto", session.login());
                assertEquals(List.of(url), session.history());
            }
            session.enter(url, "Testkonto", "Geheim-Test12", false);
            try (var peer = ready(listener, "login")) {
                reply(peer, new AccountPacket(2, 3, "error", "", "", "", "", "Geheim-Test12",
                        false, false, false, Roster.EMPTY, null, null));
                await(session, ENTRY);
                assertTrue(session.status().contains("Anmeldung fehlgeschlagen"));
                assertFalse(session.status().contains("Geheim"));
            }
            assertEquals(List.of(url), Files.readAllLines(home.resolve(".jadventure/servers.txt")));
            try (var fresh = new AccountSession(home)) {
                assertEquals(List.of(url), fresh.history());
                assertEquals("", fresh.login());
            }
        }
    }

    /** A successful hello after the budget cannot send the resume credential, even without a render tick.
     * @throws Exception if the loopback exchange fails
     */
    @Test void deadlineAfterHello() throws Exception {
        try (var listener = listener();
             var session = new AccountSession(home, Duration.ofMillis(750), Duration.ZERO)) {
            session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
            try (var peer = ready(listener, "login")) {
                reply(peer, account(2, "erster", false));
                await(session, ACCOUNT);
                session.disconnect();
                session.tick();
                assertEquals(RECOVERING, session.page());
                session.tick();
            }
            try (var candidate = hello(listener)) {
                Thread.sleep(800);
                send(candidate, Wire.greeting(true, true, true));
                assertEquals(-1, candidate.getInputStream().read());
                session.tick();
                assertEquals(ENTRY, session.page());
                assertTrue(session.status().contains("Frist abgelaufen"));
            }
        }
    }

    /** Lost password confirmation leads only to resume. The next command must carry no password.
     * @throws Exception if the loopback exchange fails
     */
    @Test @Tag("JADV-42") void interruptedChange() throws Exception {
        try (var listener = listener();
             var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
            try (var peer = ready(listener, "login")) {
                reply(peer, account(2, "erster", true));
                await(session, ACCOUNT);
                assertTrue(session.mandatory());
                session.list();
                assertEquals(ACCOUNT, session.page());
                session.change("Geheim-Test12", "Ersatz-Test12");
                session.change("Geheim-Test12", "Ersatz-Test12");
                assertEquals("password", request(peer).operation());
            }
            await(session, RECOVERING);
            assertTrue(session.status().contains("Passwortwechsel unbestätigt"));
            session.tick();
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, true));
                assertEquals(AccountPacket.command(2, "resume", "", "", "", "erster"), request(peer));
                reply(peer, account(2, "zweiter", false));
                await(session, ACCOUNT);
                assertTrue(session.status().contains("Passwortwechsel unbestätigt"));
                assertTrue(session.status().contains("wiederhergestellt"));
                assertFalse(session.mandatory());
                session.list();
                assertEquals(AccountPacket.command(3, "roster", "", "", "", ""), request(peer));
                var roster = characters(ANJA.id(), ANJA);
                reply(peer, AccountPacket.command(3, "roster", "", "", "", "").withRoster(roster));
                await(session, ROSTER);
                assertEquals(roster, session.roster());
                send(peer, Wire.control(Wire.Kind.WITHDRAW, 0, 1, Wire.Loss.SESSION.getCode()));
                await(session, ENTRY);
                assertEquals(Roster.EMPTY, session.roster());
            }
        }
    }

    /** Do not let an unsolicited revocation redirect password input into a visible field.
     * @throws Exception on loopback failure
     */
    @Test void typingDuringRevocation() throws Exception {
        var image = new java.awt.image.BufferedImage(AccountForm.WIDTH, AccountForm.HEIGHT,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        var session = new AccountSession(home);
        try (var listener = listener();
             var form = new AccountView(0, session, StartMenu.Options.parse())) {
            session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
            try (var peer = ready(listener, "login")) {
                reply(peer, account(2, "erster", true));
                await(session, ACCOUNT);
                form.tick();
                form.paint(g);
                assertEquals(AccountForm.CURRENT, form.getFocus());
                form.input("Anfang", true);
                assertTrue(form.hasPassword());
                send(peer, Wire.control(Wire.Kind.WITHDRAW, 0, 1, Wire.Loss.SESSION.getCode()));
                await(session, ENTRY);
                form.tick();
                form.paint(g);
                form.input("Rest", true);
                assertEquals(AccountForm.HOME, form.getFocus());
                assertFalse(form.hasPassword());
                assertTrue(form.name().isEmpty());
            }
        } finally {
            g.dispose();
        }
    }

    /** Missing service and invalid registration need different user actions.
     * @throws Exception on loopback failure
     */
    @Test void knownErrors() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home)) {
            for (String message : List.of("Dienst nicht verfügbar.",
                    "Benutzername mit 1–128 Buchstaben, Ziffern, Punkt, Unter- oder Bindestrich eingeben.")) {
                session.enter(address(listener), "Testkonto", "Geheim-Test12", true);
                try (var peer = ready(listener, "register")) {
                    reply(peer, new AccountPacket(2, 3, "error", "", "", "", "", message,
                            false, false, false, Roster.EMPTY, null, null));
                    await(session, ENTRY);
                    assertTrue(session.status().startsWith(message));
                }
            }
        }
    }

    /** Stopping a submitted change cannot promise that the server discarded it.
     * @throws Exception if the loopback exchange fails
     */
    @Test void cancelChange() throws Exception {
        for (boolean afterLoss : List.of(false, true)) {
            try (var listener = listener(); var session = new AccountSession(home)) {
                session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
                try (var peer = ready(listener, "login")) {
                    reply(peer, account(2, "erster", false));
                    await(session, ACCOUNT);
                    session.change("Geheim-Test12", "Ersatz-Test12");
                    assertEquals("password", request(peer).operation());
                    if (afterLoss) {
                        session.disconnect();
                        await(session, RECOVERING);
                    }
                    session.cancel();
                    session.tick();
                    assertEquals(ENTRY, session.page());
                    assertTrue(session.status().startsWith("Passwortwechsel unbestätigt"));
                }
            }
        }
    }

    /** A queued old login and a cancelled recovery cannot restore an account on the next form.
     * @throws Exception if the loopback exchange fails
     */
    @Test void obsoleteResults() throws Exception {
        try (var listener = listener();
             var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
            try (var prior = ready(listener, "login")) {
                reply(prior, account(2, "alt", true));
                session.cancel();
                session.tick();
                assertEquals(ENTRY, session.page());
                assertTrue(session.history().isEmpty());
            }
            session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
            try (var peer = ready(listener, "login")) {
                reply(peer, account(2, "neu", false));
                await(session, ACCOUNT);
                assertFalse(session.mandatory());
            }
            await(session, RECOVERING);
            session.tick();
            try (var candidate = hello(listener)) {
                session.cancel();
                assertEquals(-1, candidate.getInputStream().read());
            }
            session.enter("ws://localhost:0", "AnderesKonto", "", false);
            session.tick();
            assertEquals(ENTRY, session.page());
            assertEquals("AnderesKonto", session.login());
            assertTrue(session.status().startsWith("Serveradresse prüfen"));
        }
    }

    /** Waiting requires another confirmation. A transient resume failure retains the original token,
     * and a successful handoff replaces it for the next loss.
     * @throws Exception if the scripted exchanges fail
     */
    @Test void confirmedTakeoverAndRotatedCredential() throws Exception {
        try (var listener = listener();
             var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
            try (var peer = ready(listener, "login")) {
                reply(peer, AccountPacket.command(2, "offer", "", "", "", ""));
                await(session, OFFER);
                assertTrue(session.history().isEmpty());
                session.takeover();
                assertEquals("take", request(peer).operation());
                reply(peer, AccountPacket.command(3, "waiting", "", "", "", ""));
                await(session, OFFER);
                session.takeover();
                assertEquals("take", request(peer).operation());
                reply(peer, account(4, "erstes", false));
                await(session, ACCOUNT);
            }
            await(session, RECOVERING);
            try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var response = workers.submit(() -> {
                    try (var peer = hello(listener)) {
                        send(peer, Wire.greeting(true, true, true));
                        assertEquals(AccountPacket.command(2, "resume", "", "", "", "erstes"), request(peer));
                        reply(peer, AccountPacket.command(2, "resync", "", "", "", ""));
                    }
                    try (var peer = hello(listener)) {
                        send(peer, Wire.greeting(true, true, true));
                        assertEquals(AccountPacket.command(2, "resume", "", "", "", "erstes"), request(peer));
                        reply(peer, account(2, "zweites", false));
                        assertEquals("state", request(peer).operation());
                        reply(peer, account(3, "", false));
                    }
                    return true;
                });
                await(session, ACCOUNT);
                long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (!response.isDone() && System.nanoTime() - until < 0) {
                    session.tick();
                    Thread.sleep(2);
                }
                assertTrue(response.get(1, java.util.concurrent.TimeUnit.SECONDS));
                // Make the second loss explicit even if the JDK has yet to report the peer's EOF.
                session.disconnect();
                await(session, RECOVERING);
            }
            session.tick();
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, true));
                assertEquals(AccountPacket.command(2, "resume", "", "", "", "zweites"), request(peer));
                reply(peer, AccountPacket.command(2, "expired", "", "", "", ""));
                await(session, ENTRY);
                assertTrue(session.status().startsWith("Sitzung beendet"));
            }
        }
    }

    /** Supported race with all public attributes. */
    private static final Race HUMAN = new Race("human", "Mensch", "", 180, 43, 100, 100, "human", true);
    /** Owned legacy character without a permanent class. */
    private static final Hero ANJA = new Hero(UUID.randomUUID(), "Anja", "human");
    /** Owned character with a permanent class. */
    private static final Hero BERTA = new Hero(UUID.randomUUID(), "Berta", "human", "mage");

    /** Model a server list with a non-default account limit.
     * @param selected confirmed selection, or deletion target during preparation
     * @param heroes public character records
     * @return reply data
     */
    private static Roster characters(UUID selected, Hero... heroes) {
        return new Roster("", "", selected, List.of(heroes), List.of(HUMAN), "meadow", "", 7);
    }

    /** Establish the test binding on a disposable transport.
     * @param listener local endpoint
     * @param session window to authenticate
     * @return accepted peer, owned by the caller
     * @throws Exception on login or transport failure
     */
    private static Socket login(ServerSocket listener, AccountSession session) throws Exception {
        session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
        var peer = ready(listener, "login");
        try {
            reply(peer, account(2, "erster", false));
            await(session, ACCOUNT);
            return peer;
        } catch (Exception | AssertionError failure) {
            peer.close();
            throw failure;
        }
    }

    /** Check every field sent for a character command.
     * @param peer authenticated socket
     * @param action expected wire operation
     * @param command character fields, without server data
     * @return request number for the matching response
     * @throws IOException on transport failure
     */
    private static long command(Socket peer, String action, Roster command) throws IOException {
        var packet = request(peer);
        long number = packet.request();
        assertEquals(AccountPacket.command(number, action, "", "", "", "").withRoster(command), packet);
        return number;
    }

    /** Answer a character request with a list, possibly contradicting the requested change.
     * @param session waiting test window
     * @param peer authenticated socket
     * @param action expected wire operation
     * @param command expected fields
     * @param result returned list
     * @throws Exception on transport failure
     */
    private static void exchange(AccountSession session, Socket peer, String action, Roster command,
                                 Roster result) throws Exception {
        assertEquals(BUSY, session.page());
        long number = command(peer, action, command);
        reply(peer, AccountPacket.command(number, "roster", "", "", "", "").withRoster(result));
        await(session, ROSTER);
    }

    /** Refuse a character request without revoking account access.
     * @param session waiting test window
     * @param peer authenticated socket
     * @param action expected wire operation
     * @param command expected fields
     * @param message untrusted error text
     * @param expected page reached after refusal
     * @throws Exception on transport failure
     */
    private static void refuse(AccountSession session, Socket peer, String action, Roster command,
                               String message, AccountSession.Page expected) throws Exception {
        assertEquals(BUSY, session.page());
        long number = command(peer, action, command);
        reply(peer, new AccountPacket(number, 3, "error", "", "", "", "", message,
                false, false, false, Roster.EMPTY, null, null));
        await(session, expected);
    }

    /** A failed refresh keeps the last released list. A retry applies the new selection.
     * @throws Exception if a scripted exchange cannot complete
     */
    @Test @Tag("JADV-42") @Tag("JADV-47") void refreshRoster() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            session.list();
            refuse(session, peer, "roster", Roster.EMPTY, "Geheim-Test12", ACCOUNT);
            assertFalse(session.status().contains("Geheim"));
            session.list();
            var other = new Race("other", "Fremd", "", 1, 1, 1, 1, "human", true);
            var unsupported = new Hero(UUID.randomUUID(), "Andere", "other");
            var unknown = new Hero(UUID.randomUUID(), "Unbekannt", "human", "absent");
            exchange(session, peer, "roster", Roster.EMPTY, new Roster("", "", ANJA.id(),
                    List.of(ANJA, BERTA, unsupported, unknown), List.of(other, HUMAN), "meadow", "", 7));
            var original = characters(ANJA.id(), ANJA, BERTA);
            assertEquals(original, session.roster());
            session.select(unsupported.id());
            session.prepareDelete(UUID.randomUUID());
            assertEquals(ROSTER, session.page());
            assertNull(session.deletion());
            session.list();
            refuse(session, peer, "roster", Roster.EMPTY, "Geheim-Test12", ROSTER);
            assertFalse(session.status().contains("Geheim"));
            assertEquals(original, session.roster());
            session.list();
            var changed = characters(BERTA.id(), ANJA, BERTA);
            exchange(session, peer, "roster", Roster.EMPTY, changed);
            assertEquals(changed, session.roster());
        }
    }

    /** Creation needs a released class. Selection changes only after exact confirmation.
     * @throws Exception if a scripted exchange cannot complete
     */
    @Test @Tag("JADV-46") @Tag("JADV-103") void createAndSelect() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            session.list();
            var before = characters(ANJA.id(), ANJA);
            exchange(session, peer, "roster", Roster.EMPTY, before);
            session.create("Berta", "other", "mage");
            assertTrue(session.creationFailed());
            session.create("Berta", "human", "absent");
            assertEquals("Klasse wählen.", session.status());
            var command = Roster.command("Berta", "human", null).choose("mage");
            for (var message : List.of("Figurenname bereits vergeben.", "Figurenplätze belegt.", "Geheim-Test12")) {
                session.create("Berta", "human", "mage");
                assertFalse(session.creationFailed());
                refuse(session, peer, "create", command, message, ROSTER);
                assertTrue(session.creationFailed());
                assertEquals(before, session.roster());
                if (message.startsWith("Geheim")) assertFalse(session.status().contains("Geheim"));
                else assertEquals(message, session.status());
            }
            session.create(" Berta ", "human", "mage");
            var created = characters(ANJA.id(), ANJA, BERTA);
            exchange(session, peer, "create", command, created);
            assertFalse(session.creationFailed());
            assertEquals(created, session.roster());
            var select = Roster.command("", "", BERTA.id());
            session.select(BERTA.id());
            exchange(session, peer, "select", select, characters(null, ANJA, BERTA));
            assertEquals(created, session.roster());
            session.select(BERTA.id());
            var confirmed = characters(BERTA.id(), ANJA, BERTA);
            exchange(session, peer, "select", select, confirmed);
            assertEquals(confirmed, session.roster());
        }
    }

    /** Reject wrong identities and changed names. Never confuse preparation with selection.
     * @throws Exception if a scripted exchange cannot complete
     */
    @Test @Tag("JADV-46") void confirmDeletion() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            var list = characters(ANJA.id(), ANJA, BERTA);
            session.list();
            exchange(session, peer, "roster", Roster.EMPTY, list);
            var target = Roster.command("", "", BERTA.id());
            var renamed = new Hero(BERTA.id(), "Andere", "human", "mage");
            for (var invalid : List.of(list, characters(BERTA.id(), ANJA, renamed), characters(BERTA.id(), ANJA))) {
                session.prepareDelete(BERTA.id());
                exchange(session, peer, "prepareDelete", target, invalid);
                assertNull(session.deletion());
                session.delete();
                assertEquals(ROSTER, session.page());
                assertEquals(list, session.roster());
            }
            var prompt = new Roster("", "", BERTA.id(), list.heroes(), list.races(), list.level());
            session.prepareDelete(BERTA.id());
            exchange(session, peer, "prepareDelete", target, prompt);
            assertEquals(BERTA, session.deletion());
            assertEquals(list, session.roster());
            session.keep();
            assertNull(session.deletion());
            refuse(session, peer, "roster", Roster.EMPTY, "Geheim-Test12", ROSTER);
            assertNull(session.deletion());
            assertEquals(list, session.roster());
            session.prepareDelete(BERTA.id());
            exchange(session, peer, "prepareDelete", target, prompt);
            session.keep();
            exchange(session, peer, "roster", Roster.EMPTY, list);
            session.delete();
            assertEquals(ROSTER, session.page());
            session.prepareDelete(BERTA.id());
            exchange(session, peer, "prepareDelete", target, prompt);
            session.select(ANJA.id());
            exchange(session, peer, "select", Roster.command("", "", ANJA.id()), list);
            assertNull(session.deletion());
            var confirm = Roster.command(BERTA.name(), "", BERTA.id());
            session.prepareDelete(BERTA.id());
            exchange(session, peer, "prepareDelete", target, prompt);
            session.delete();
            exchange(session, peer, "delete", confirm, characters(ANJA.id(), ANJA,
                    new Hero(BERTA.id(), BERTA.name(), "human", "unknown")));
            assertEquals(list, session.roster());
            assertNull(session.deletion());
            for (boolean rejected : List.of(true, false)) {
                session.prepareDelete(BERTA.id());
                exchange(session, peer, "prepareDelete", target, prompt);
                session.delete();
                assertNull(session.deletion());
                session.delete();
                var remaining = characters(ANJA.id(), ANJA);
                if (rejected) refuse(session, peer, "delete", confirm, "Geheim-Test12", ROSTER);
                else exchange(session, peer, "delete", confirm, remaining);
                assertFalse(session.status().contains("Geheim"));
                assertEquals(rejected ? list : remaining, session.roster());
                session.delete();
                assertEquals(ROSTER, session.page());
            }
        }
    }

    /** Losing the deletion response permits only resume, followed by an explicit list request.
     * @throws Exception if a scripted exchange cannot complete
     */
    @Test @Tag("JADV-42") @Tag("JADV-46") void interruptedDeletion() throws Exception {
        try (var listener = listener();
             var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            try (var peer = login(listener, session)) {
                session.list();
                exchange(session, peer, "roster", Roster.EMPTY, characters(ANJA.id(), ANJA, BERTA));
                session.prepareDelete(BERTA.id());
                exchange(session, peer, "prepareDelete", Roster.command("", "", BERTA.id()),
                        characters(BERTA.id(), ANJA, BERTA));
                session.delete();
                command(peer, "delete", Roster.command(BERTA.name(), "", BERTA.id()));
            }
            await(session, RECOVERING);
            assertNull(session.deletion());
            assertEquals(Roster.EMPTY, session.roster());
            session.tick();
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, true));
                assertEquals(AccountPacket.command(2, "resume", "", "", "", "erster"), request(peer));
                reply(peer, account(2, "zweiter", false));
                await(session, ACCOUNT);
                assertTrue(session.status().contains("unbestätigt"));
                session.list();
                var remaining = characters(ANJA.id(), ANJA);
                exchange(session, peer, "roster", Roster.EMPTY, remaining);
                session.delete();
                assertEquals(ROSTER, session.page());
                assertEquals(remaining, session.roster());
            }
        }
    }

    /** A late preparation cannot open a usable prompt.
     * @throws Exception if a scripted exchange cannot complete
     */
    @Test @Tag("JADV-46") void expiredDeletion() throws Exception {
        try (var listener = listener();
             var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO, Duration.ZERO);
             var peer = login(listener, session)) {
            session.list();
            exchange(session, peer, "roster", Roster.EMPTY, characters(null, ANJA));
            session.prepareDelete(ANJA.id());
            exchange(session, peer, "prepareDelete", Roster.command("", "", ANJA.id()), characters(ANJA.id(), ANJA));
            assertTrue(session.status().contains("abgelaufen"));
            assertNull(session.deletion());
            session.delete();
            session.back();
            assertEquals(ACCOUNT, session.page());
        }
    }

    /** A queued reply cannot replace another binding's selected character after cancellation.
     * @throws Exception if a scripted exchange cannot complete
     */
    @Test @Tag("JADV-42") void lateRoster() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home)) {
            try (var old = login(listener, session)) {
                session.list();
                assertEquals("roster", request(old).operation());
                reply(old, AccountPacket.command(3, "roster", "", "", "", "").withRoster(characters(ANJA.id(), ANJA)));
                session.cancel();
            }
            try (var current = login(listener, session)) {
                assertEquals(Roster.EMPTY, session.roster());
                session.list();
                exchange(session, current, "roster", Roster.EMPTY, characters(null, BERTA));
                session.select(BERTA.id());
                var selected = characters(BERTA.id(), BERTA);
                exchange(session, current, "select", Roster.command("", "", BERTA.id()), selected);
                session.tick();
                assertEquals(selected, session.roster());
            }
        }
    }

    /** First approved stay on a fresh socket. */
    private static final Wire.Scope FIRST = new Wire.Scope(1, 1);

    /** Publish under the exact server authority.
     * @param peer authenticated socket
     * @param scope current or deliberately stale permission
     * @param packet personal reply or automatic update
     * @throws IOException on write failure
     */
    private static void publish(Socket peer, Wire.Scope scope, AccountPacket packet) throws IOException {
        var kind = packet.request() == 0 ? Wire.Kind.UPDATE : Wire.Kind.RESPONSE;
        send(peer, scope.message(kind, 0, 0, ByteString.copyFrom(packet.encode())));
    }

    /** Create a personal view. Deltas deliberately omit the unchanged self.
     * @param request original command or zero for a push
     * @param sequence next view number
     * @param base zero for a complete base
     * @param revision authorised world revision
     * @param others released or changed observations
     * @return prepared wire reply
     */
    private static AccountPacket frame(long request, long sequence, long base, long revision, Actor... others) {
        return frameFor(BERTA, request, sequence, base, revision, others);
    }

    /** Project a personal frame for the admitted character.
     * @param hero owner of the view
     * @param request original frame request
     * @param sequence released update index
     * @param base preceding update or zero for a fresh view
     * @param revision current terrain and frame revision
     * @param others other authorised actors
     * @return detached wire packet
     */
    private static AccountPacket frameFor(Hero hero, long request, long sequence, long base, long revision, Actor... others) {
        var actors = new java.util.ArrayList<>(List.of(others));
        if (base == 0) actors.addFirst(new Actor(hero.name(), 17, 15, 0, "idle", 0, Set.of(), null));
        var view = new Frame(revision, actors, Map.of(), Map.of(), Set.of(), "walk", "", "");
        var play = new Play(null, view, sequence, base, List.of(), base == 0, base == 0, sequence,
                null, null, 8L, null, null, null, null, List.of());
        return AccountPacket.command(request, "frame", "", "", "", "").withPlay(play);
    }

    /** Admit Berta and synchronise with the first receiver acknowledgement.
     * @param session window to enter
     * @param peer authenticated socket
     * @throws Exception on handshake or protocol failure
     */
    private static void visit(AccountSession session, Socket peer) throws Exception {
        visit(session, peer, null);
    }

    /** Optionally include a real terrain release in the first admitted view.
     * @param session window to enter
     * @param peer authenticated socket
     * @param patch authorised window or null
     * @throws Exception on handshake or protocol failure
     */
    private static void visit(AccountSession session, Socket peer, org.jadv.protocol.map.Patch patch) throws Exception {
        visit(session, peer, patch, new org.jadv.protocol.sync.Updates());
    }

    /** Enter with the same simulated server cursor used for subsequent frame deliveries.
     * @param session window to enter
     * @param peer authenticated socket
     * @param patch authorised window or null
     * @param cursor simulated visit's frame sequence
     * @throws Exception on handshake or protocol failure
     */
    private static void visit(AccountSession session, Socket peer, org.jadv.protocol.map.Patch patch,
                              org.jadv.protocol.sync.Updates cursor) throws Exception {
        visitAt(session, peer, patch, characters(BERTA.id(), BERTA), cursor);
    }

    /** Enter the selected trained hero from the authenticated list.
     * @param session window to enter
     * @param peer authenticated socket
     * @param patch authorised window or null
     * @param hero trained character confirmed for this visit
     * @throws Exception on handshake or protocol failure
     */
    private static void visitAs(AccountSession session, Socket peer, org.jadv.protocol.map.Patch patch, Hero hero) throws Exception {
        var roster = hero.equals(BERTA) ? characters(BERTA.id(), BERTA) : characters(hero.id(), hero, BERTA);
        visitAt(session, peer, patch, roster);
    }

    /** Enter the exact test level, including the location eligible for travel.
     * @param session window to enter
     * @param peer authenticated socket
     * @param patch authorised terrain or null
     * @param roster confirmed account roster and level
     * @throws Exception on handshake or protocol failure
     */
    private static void visitAt(AccountSession session, Socket peer, org.jadv.protocol.map.Patch patch, Roster roster) throws Exception {
        visitAt(session, peer, patch, roster, new org.jadv.protocol.sync.Updates());
    }

    /** Enter an exact test level using the supplied frame cursor.
     * @param session window to enter
     * @param peer authenticated socket
     * @param patch authorised terrain or null
     * @param roster confirmed account roster and level
     * @param cursor simulated visit frame sequence
     * @throws Exception on handshake or protocol failure
     */
    private static void visitAt(AccountSession session, Socket peer, org.jadv.protocol.map.Patch patch,
                                Roster roster, org.jadv.protocol.sync.Updates cursor) throws Exception {
        var hero = roster.heroes().stream().filter(item -> item.id().equals(roster.selected())).findFirst().orElseThrow();
        session.list();
        exchange(session, peer, "roster", Roster.EMPTY, roster);
        session.join("mage");
        assertEquals(ROSTER, session.page());
        session.join("");
        long enter = command(peer, "enter", Roster.command("", "", hero.id()));
        send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
        publish(peer, FIRST, AccountPacket.command(enter, "roster", "", "", "", "").withRoster(roster));
        await(session, WORLD);
        assertNull(session.world());
        var first = request(peer);
        assertEquals("frame", first.operation());
        assertEquals(Play.request(null, 0), first.play());
        var initial = frameFor(hero, first.request(), 1, 0, 10);
        if (patch != null) {
            var survey = new org.jadv.protocol.sync.TerrainSurvey(new Point(17, 15), 100, patch, patch, patch);
            var view = cursor.project(initial.play().frame(), 1, 0, survey, null);
            initial = initial.withPlay(view.inventory(8L, null, null));
        }
        publish(peer, FIRST, initial);
        assertEquals(FIRST.control(Wire.Kind.APPLIED, 1), read(peer));
        session.tick();
        assertEquals(10, session.world().frame().revision());
    }

    /** Authorise map reads on the already admitted wire and drop old responses after withdrawal.
     * @throws Exception on loopback or confirmation failure
     */
    @Test @Tag("JADV-59") @Tag("JADV-137") @Tag("JADV-147") void wizardInspection() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            assertFalse(session.wizardAvailable());
            assertNull(session.wizardInspection());

            var scope = FIRST;
            advertiseWizard(peer, scope, 2, true);
            var wizard = session.wizardInspection();
            assertNotNull(wizard);
            assertTrue(session.owns(wizard));
            long now = System.nanoTime();
            var enable = wizardRequest(peer, wizard, now, "enable");
            wizardReply(peer, scope, enable, Wizard.data("action", "enable", "level", "Probe", "width", 270, "height", 265));
            settledWizard(wizard, now, () -> wizard.getMap() != null);

            var inspect = wizardRequest(peer, wizard, now += 60_000_000L, "inspect");
            var hidden = Wizard.data("kind", "vacant", "key", "only-inspector", "label", "Poison",
                    "x", 19, "y", 20, "seconds", 14);
            wizardReply(peer, scope, inspect, Wizard.data("action", "inspect", "offset", 0,
                    "total", 1, "version", 1, "rows", List.of(hidden)));
            settledWizard(wizard, now, () -> wizard.getMap().getEntities().size() == 1);
            assertEquals(14, wizard.getMap().getEntities().getFirst().seconds());
            assertEquals(List.of("Berta"), session.world().frame().actors().stream().map(Actor::name).toList());

            wizard.choose(WizardVisit.Mode.DETAIL, new Point(269.5, 264.5));
            var region = wizardRequest(peer, wizard, now += 60_000_000L, "region");
            var lost = scope.next(false);
            send(peer, lost.control(Wire.Kind.WITHDRAW, Wire.Loss.EDITOR.getCode()));
            wizardReply(peer, scope, region, Wizard.data("action", "region", "x", 256, "y", 256,
                    "width", 14, "height", 9, "version", 1, "cells", "f".repeat(14 * 9)));
            publish(peer, lost, AccountPacket.command(region.request(), "error", "", "", "", ""));
            advertiseWizard(peer, lost, 3, false);
            session.tick();
            wizard.tick(now);
            assertFalse(session.owns(wizard));
            assertTrue(wizard.isFinished());
            assertNull(wizard.getMap());
            assertNull(session.wizardInspection());
            assertNull(session.world().patch());
            assertEquals(List.of("Berta"), session.world().frame().actors().stream().map(Actor::name).toList());

            advertiseWizard(peer, lost, 4, true);
            var reopened = session.wizardInspection();
            assertNotNull(reopened);
            assertNotSame(wizard, reopened);
            var again = wizardRequest(peer, reopened, now += 60_000_000L, "enable");
            wizardReply(peer, lost, again, Wizard.data("action", "enable", "level", "Probe", "width", 270, "height", 265));
            settledWizard(reopened, now, () -> reopened.getMap() != null);
            assertTrue(reopened.getMap().getEntities().isEmpty());
            assertEquals(0, reopened.getMap().loaded());
            reopened.close();
            var disable = wizardRequest(peer, reopened, now += 60_000_000L, "disable");
            assertNull(reopened.getMap());
            var closed = lost.next(false);
            send(peer, closed.control(Wire.Kind.WITHDRAW, Wire.Loss.EDITOR.getCode()));
            wizardReply(peer, closed, disable, Wizard.data("action", "disable", "level", "Probe", "width", 270, "height", 265));
            advertiseWizard(peer, closed, 5, true);
            settledWizard(reopened, now, reopened::isFinished);

            var afterClose = session.wizardInspection();
            assertNotNull(afterClose);
            var beforeLogout = wizardRequest(peer, afterClose, now += 60_000_000L, "enable");
            session.leave();
            var leave = request(peer);
            assertEquals("leave", leave.operation());
            var next = closed.next(true);
            send(peer, next.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            wizardReply(peer, closed, beforeLogout, Wizard.data("action", "enable", "level", "Probe", "width", 270, "height", 265));
            publish(peer, next, AccountPacket.command(beforeLogout.request(), "error", "", "", "", ""));
            publish(peer, next, AccountPacket.command(leave.request(), "roster", "", "", "", "")
                    .withRoster(characters(BERTA.id(), BERTA)));
            await(session, ROSTER);
            session.logout();
            var logout = request(peer);
            assertEquals("logout", logout.operation());
            var signedOut = next.next(true);
            send(peer, signedOut.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            publish(peer, signedOut, AccountPacket.command(logout.request(), "signedOut", "", "", "", ""));
            await(session, ENTRY);
            afterClose.tick(now);
            assertTrue(afterClose.isFinished());
            assertNull(afterClose.getMap());
            assertNull(session.wizardInspection());
        }
    }

    /** Issue each confirmed intervention once and preserve the original scope through confirmation.
     * @throws Exception on loopback or confirmation failure
     */
    @Test @Tag("JADV-60") void wizardWrites() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            assertNull(session.wizardInspection());
            advertiseWizard(peer, FIRST, 2, true);
            var wizard = session.wizardInspection();
            assertNotNull(wizard);
            long now = System.nanoTime();
            var enable = wizardRequest(peer, wizard, now, "enable");
            wizardReply(peer, FIRST, enable, Wizard.data("action", "enable", "level", "Probe", "width", 32, "height", 25));
            settledWizard(wizard, now, () -> wizard.getMap() != null);

            var player = new WizardMap.Entity("player", BERTA.id().toString(), "arrival-proof", "Berta", new Point(17, 15), -1);
            var dragon = new WizardMap.Entity("npc", "dragon", "", "Drache", new Point(5, 5), -1);
            var piece = new WizardMap.Entity("item", UUID.randomUUID().toString(), "", "shield", new Point(16, 15), -1);
            var site = new WizardMap.Entity("vacant", "meadow-sword", "", "Schwert", new Point(18, 15), 14);
            var target = new Point(19.5, 15.5);
            var src = List.of(player, dragon, piece, site);
            var commands = List.of(
                    new WizardIntervention(WizardIntervention.Action.TELEPORT, player, target, ""),
                    new WizardIntervention(WizardIntervention.Action.RELOCATE, dragon, target, ""),
                    new WizardIntervention(WizardIntervention.Action.CREATE, null, target, "shield"),
                    new WizardIntervention(WizardIntervention.Action.MOVE, piece, target, ""),
                    new WizardIntervention(WizardIntervention.Action.CHANGE, piece, null, "sword"),
                    new WizardIntervention(WizardIntervention.Action.REMOVE, piece, null, ""),
                    new WizardIntervention(WizardIntervention.Action.REFILL, site, null, ""));
            for (var command : commands) {
                wizardEntities(peer, wizard, now += 60_000_000L, src);
                if (command.action() == WizardIntervention.Action.CREATE) confirmCreateOnCanvas(wizard);
                else assertTrue(wizard.intervene(command));
                assertFalse(wizard.intervene(command));
                var request = wizardRequest(peer, wizard, now, command.action().getVerb());
                assertEquals(command.body(), request.special());
                assertFalse(wizard.getFeedback().startsWith("Bestätigt"));
                assertEquals(src, wizard.getMap().getEntities());
                assertEquals(List.of("Berta"), session.world().frame().actors().stream().map(Actor::name).toList());
                String key = command.target() == null || command.action() == WizardIntervention.Action.REFILL
                        ? UUID.randomUUID().toString() : command.target().key();
                wizardReply(peer, FIRST, request, Wizard.data("action", command.action().getVerb(), "key", key));
                settledWizard(wizard, now, () -> wizard.getFeedback().startsWith("Bestätigt"));
                assertTrue(wizard.getFeedback().endsWith(key));
                assertTrue(wizard.getMap().getEntities().isEmpty());
            }

            wizardEntities(peer, wizard, now += 60_000_000L, src);
            var missing = commands.get(5);
            assertTrue(wizard.intervene(missing));
            var remove = wizardRequest(peer, wizard, now, "removeItem");
            publish(peer, FIRST, new AccountPacket(remove.request(), AccountPacket.VERSION, "error", "", "", "", "",
                    "Kein Bodenstück.", false, false, false, Roster.EMPTY, null, null));
            settledWizard(wizard, now, () -> wizard.getFeedback().startsWith("Abgelehnt"));
            assertFalse(wizard.writePending());
            wizardEntities(peer, wizard, now += 60_000_000L, List.of(player, dragon, site));
            assertFalse(wizard.intervene(missing));

            var teleport = commands.getFirst();
            assertTrue(wizard.intervene(teleport));
            var crossing = wizardRequest(peer, wizard, now, "teleport");
            var lost = FIRST.next(false);
            send(peer, lost.control(Wire.Kind.WITHDRAW, Wire.Loss.EDITOR.getCode()));
            wizardReply(peer, FIRST, crossing, Wizard.data("action", "teleport", "key", player.key()));
            publish(peer, lost, AccountPacket.command(crossing.request(), "error", "", "", "", ""));
            advertiseWizard(peer, lost, 3, false);
            settledWizard(wizard, now, wizard::isFinished);
            assertEquals("", wizard.getFeedback());
            assertNull(wizard.getMap());
            assertNull(session.wizardInspection());
        }
    }

    /** Keep an online draft on the current wizard wire and erase it before applying a late history reply.
     * @throws Exception on loopback or confirmation failure
     */
    @Test @Tag("JADV-61") @Tag("JADV-62") @Tag("JADV-64") void wizardTerrain() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            assertNull(session.wizardInspection());
            advertiseWizard(peer, FIRST, 2, true);
            var wizard = session.wizardInspection();
            assertNotNull(wizard);
            long now = System.nanoTime();
            var enabled = wizardRequest(peer, wizard, now, "enable");
            wizardReply(peer, FIRST, enabled, Wizard.data("action", "enable", "level", "Probe", "width", 32, "height", 25));
            settledWizard(wizard, now, () -> wizard.getMap() != null);
            var workbench = wizard.openTerrain();
            assertNotNull(workbench);
            var scope = wizardRequest(peer, wizard, now, "editScope");
            assertEquals("INSTANCE", Wizard.text(scope.special(), "target"));
            wizardReply(peer, FIRST, scope, Wizard.data("action", "editScope", "target", "INSTANCE", "version", 1,
                    "width", 32, "height", 25, "uses", "Nur laufende Instanz"));
            settledWizard(wizard, now, () -> workbench.getDraft() != null);
            var palette = workbench.openPalette();
            var list = wizardRequest(peer, wizard, now, "palette");
            var original = TerrainPaletteTest.png(16, 5);
            var digest = org.jadv.protocol.terrain.Texture.digest(original);
            var type = new org.jadv.protocol.terrain.Surface((char) org.jadv.protocol.terrain.Surface.FIRST, "marsh", 1,
                    "Moor", "Demoboden", "#526e3b", digest, true, 50, 100, 8);
            wizardReply(peer, FIRST, list, Wizard.data("action", "palette", "total", 1, "rows", List.of(type.wire())));
            settledWizard(wizard, now, () -> palette.entries().equals(List.of(type)));
            palette.select(type);
            wizard.tick(now);
            var preview = request(peer);
            assertEquals("resource", preview.operation());
            assertEquals("image", Wizard.text(preview.special(), "action"));
            resource(peer, preview, imageBytes(original));
            settledWizard(wizard, now, () -> palette.getSelectedImage() != null);
            assertEquals(16, palette.getSelectedImage().getWidth());
            assertFalse(Files.exists(home.resolve(".jadventure/textures/" + digest + ".png")));
            workbench.leavePalette();
            assertNull(palette.getSelectedImage());
            workbench.paint(20, 12, 1, 1, '~');
            workbench.check("Wasser");
            var check = wizardRequest(peer, wizard, now, "editCheck");
            assertEquals(1, Wizard.index(check.special(), "base"));
            assertEquals(List.of(new de.jadventure.world.terrain.GroundDraft.Cell(20, 12, '~')),
                    de.jadventure.world.terrain.GroundDraft.unpack(Wizard.text(check.special(), "packed")));
            var fields = List.of(Wizard.data("x", 20, "y", 12, "before", "g", "value", "~"));
            var author = UUID.randomUUID().toString();
            wizardReply(peer, FIRST, check, Wizard.data("action", "editCheck", "target", "INSTANCE", "version", 2,
                    "author", author, "time", 1_000, "description", "Wasser", "cells", fields));
            settledWizard(wizard, now, () -> workbench.getPreview() != null);
            assertNull(workbench.getComparison());
            assertTrue(workbench.dirty());
            workbench.compare(1);
            var history = wizardRequest(peer, wizard, now, "editHistory");
            var lost = FIRST.next(false);
            send(peer, lost.control(Wire.Kind.WITHDRAW, Wire.Loss.EDITOR.getCode()));
            wizardReply(peer, FIRST, history, Wizard.data("action", "editHistory", "target", "INSTANCE", "version", 1,
                    "author", author, "time", 1_000, "description", "Alt", "cells", fields));
            publish(peer, lost, AccountPacket.command(history.request(), "error", "", "", "", ""));
            advertiseWizard(peer, lost, 3, false);
            settledWizard(wizard, now, wizard::isFinished);
            assertNull(workbench.getDraft());
            assertNull(workbench.getPreview());
            assertNull(workbench.getComparison());
            assertTrue(workbench.getTerrain().isEmpty());
            session.tick();
            assertNull(session.world().patch());
            assertNull(session.wizardInspection());
        }
    }

    /** Refuse an old image even when an ordinary view loses and regains the symbol between game ticks.
     * The next corrupt image leaves the verified base colour visible and the visit active.
     * @throws Exception on loopback or synthetic image failure
     */
    @Test @Tag("JADV-64") @Tag("JADV-148") void coalescedTerrainImage() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            int index = 15 * org.jadv.protocol.map.Patch.SIDE + 17;
            char symbol = (char) org.jadv.protocol.terrain.Surface.FIRST;
            var cells = new StringBuilder("?".repeat(org.jadv.protocol.map.Patch.SIDE * org.jadv.protocol.map.Patch.SIDE));
            cells.setCharAt(index, symbol);
            var visible = new org.jadv.protocol.map.Patch(0, 0, cells.toString());
            byte[] mask = new byte[index / 8 + 1];
            mask[index / 8] = (byte) (1 << index % 8);
            var remembered = new org.jadv.protocol.map.Patch(0, 0, cells.toString(), ByteString.copyFrom(mask));
            byte[] original = TerrainPaletteTest.png(16, 5);
            String digest = org.jadv.protocol.terrain.Texture.digest(original);
            var type = new org.jadv.protocol.terrain.Surface(symbol, "marsh", 1, "Moor", "Demoboden", "#526e3b", digest, true, 50, 100, 8);

            var cursor = new org.jadv.protocol.sync.Updates();
            visit(session, peer, visible, cursor);
            var definition = request(peer);
            assertEquals("definition", Wizard.text(definition.special(), "action"));
            resource(peer, definition, type.wire());
            awaitMaterial(session, symbol);
            var old = request(peer);
            assertEquals("image", Wizard.text(old.special(), "action"));

            terrainFrame(peer, cursor, remembered, 2);
            terrainFrame(peer, cursor, visible, 3);
            resource(peer, old, imageBytes(original));
            session.tick();
            var returned = request(peer);
            assertEquals("definition", Wizard.text(returned.special(), "action"));
            resource(peer, returned, type.wire());
            awaitMaterial(session, symbol);
            long end = System.nanoTime() + Duration.ofSeconds(2).toNanos();
            while (System.nanoTime() - end < 0 && peer.getInputStream().available() == 0) {
                session.tick();
                Thread.sleep(2);
            }
            var fresh = request(peer);
            assertEquals("image", Wizard.text(fresh.special(), "action"));
            assertTrue(session.terrainImages().isEmpty());
            assertFalse(Files.exists(home.resolve(".jadventure/textures/" + digest + ".png")));
            publish(peer, FIRST, new AccountPacket(fresh.request(), AccountPacket.VERSION, "error", "", "", "", "",
                    "Hintergrundübertragungen ausgelastet. Später erneut versuchen.", false, false, false, Roster.EMPTY, null, null));
            var retry = request(peer);
            assertEquals(fresh.special(), retry.special());
            assertTrue(retry.request() > fresh.request());
            assertEquals("", session.imageNotice());
            resource(peer, retry, imageBytes(TerrainPaletteTest.png(16, 17)));
            end = System.nanoTime() + Duration.ofSeconds(2).toNanos();
            while (session.imageNotice().isEmpty() && System.nanoTime() - end < 0) {
                session.tick();
                Thread.sleep(2);
            }
            assertTrue(session.imageNotice().contains("Grundfarbe"));
            assertNotNull(session.world());
            assertEquals("#526e3b", session.surfaces().get(symbol).colour());
            assertTrue(session.terrainImages().isEmpty());
        }
    }

    /** Reply independently of the ordinary frame transport.
     * @param peer authenticated loopback socket
     * @param request original resource request
     * @param body checked synthetic resource body
     * @throws IOException on write failure
     */
    private static void resource(Socket peer, AccountPacket request, Struct body) throws IOException {
        publish(peer, FIRST, AccountPacket.command(request.request(), "resource", "", "", "", "").special(body));
    }

    /** @param png synthetic PNG fixture
     * @return server resource envelope
     */
    private static Struct imageBytes(byte[] png) {
        return Wizard.data("bytes", Base64.getEncoder().encodeToString(png));
    }

    /** Deliver a complete terrain window without waiting for the game thread.
     * @param peer authenticated loopback socket
     * @param cursor simulated visit's frame sequence
     * @param patch filtered personal window
     * @param sequence next frame sequence
     * @throws IOException on wire failure
     */
    private static void terrainFrame(Socket peer, org.jadv.protocol.sync.Updates cursor,
                                     org.jadv.protocol.map.Patch patch, int sequence) throws IOException {
        var initial = frame(0, sequence, 0, 10 + sequence);
        var survey = new org.jadv.protocol.sync.TerrainSurvey(new Point(17, 15), 100, patch, patch, patch);
        var view = cursor.project(initial.play().frame(), sequence, 0, survey, null);
        publish(peer, FIRST, initial.withPlay(view.inventory(8L, null, null)));
        assertEquals(FIRST.control(Wire.Kind.APPLIED, sequence), read(peer));
    }

    /** Wait for a public definition to reach the game thread, allowing its image job to start.
     * @param session active test account
     * @param symbol observed version
     * @throws InterruptedException on cancelled loopback check
     */
    private static void awaitMaterial(AccountSession session, char symbol) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (!session.surfaces().containsKey(symbol) && System.nanoTime() - end < 0) {
            session.tick();
            Thread.sleep(2);
        }
        assertTrue(session.surfaces().containsKey(symbol));
    }

    /** Exercise the same graphical controls used in the native window without acquiring desktop focus.
     * @param wizard authorised, loaded inspection
     */
    private static void confirmCreateOnCanvas(WizardVisit wizard) {
        int width = 780;
        int height = 540;
        var image = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var canvas = new WizardCanvas(wizard, new WizardPreference(null, new Point(16, 12.5), 1));
        var g = image.createGraphics();
        try {
            canvas.paint(g, width, height, 100);
            int line = Math.round(Math.min(24, width / 49f) + 11);
            var interventions = WizardCanvas.button(4, width, line);
            assertFalse(canvas.click((int) interventions.getCenterX(), (int) interventions.getCenterY()));
            assertFalse(canvas.click(530, 97)); // Stück erzeugen
            assertFalse(canvas.click(311, 219)); // Ziel 19.5 / 15.5
            assertFalse(canvas.click(530, 184)); // Prüfen
            assertFalse(wizard.writePending());
            assertFalse(canvas.click(530, 184)); // Bestätigen
            assertTrue(wizard.writePending());
            assertFalse(canvas.click(530, 184)); // No second command after the proposal is cleared
        } finally {
            g.dispose();
        }
    }

    /** Settle one authoritative entity page without advancing polling time.
     * @param peer authenticated loopback socket
     * @param wizard current wizard visit
     * @param now fixed model timestamp
     * @param entities known rows for the following intervention
     * @throws Exception on wire or model failure
     */
    private static void wizardEntities(Socket peer, WizardVisit wizard, long now, List<WizardMap.Entity> entities)
            throws Exception {
        var inspect = wizardRequest(peer, wizard, now, "inspect");
        var rows = entities.stream().map(entity -> Wizard.data("kind", entity.kind(), "key", entity.key(),
                "arrival", entity.arrival(), "label", entity.label(), "x", entity.position().x(),
                "y", entity.position().y(), "seconds", entity.seconds())).toList();
        wizardReply(peer, FIRST, inspect, Wizard.data("action", "inspect", "offset", 0, "total",
                rows.size(), "version", 1, "rows", rows));
        settledWizard(wizard, now, () -> wizard.getMap().getEntities().equals(entities));
    }

    /** Publish the wizard flag without injecting any special data into personal frames.
     * @param peer authenticated loopback socket
     * @param scope current wire scope
     * @param sequence next personal frame
     * @param allowed current server role flag
     * @throws IOException on invalid or broken wire
     */
    private static void advertiseWizard(Socket peer, Wire.Scope scope, int sequence, boolean allowed) throws IOException {
        var play = frame(0, sequence, 0, 10 + sequence).play();
        publish(peer, scope, new AccountPacket(0, AccountPacket.VERSION, "frame", "", "", "", "", "",
                false, allowed, false, Roster.EMPTY, play, null));
        assertEquals(scope.control(Wire.Kind.APPLIED, sequence), read(peer));
    }

    /** Read a single wizard request on the original connection.
     * @param peer authenticated loopback socket
     * @param visit current special window session
     * @param now model timestamp
     * @param action expected privileged verb
     * @return request for a correlated response
     * @throws IOException on invalid or broken wire
     */
    private static AccountPacket wizardRequest(Socket peer, WizardVisit visit, long now, String action) throws IOException {
        visit.tick(now);
        var request = request(peer);
        assertEquals("wizard", request.operation());
        assertEquals(action, Wizard.text(request.special(), "action"));
        return request;
    }

    /** Respond with privileged data independently of the personal view.
     * @param peer authenticated loopback socket
     * @param scope applicable wire authority
     * @param request original correlated request
     * @param body response extension
     * @throws IOException on broken wire
     */
    private static void wizardReply(Socket peer, Wire.Scope scope, AccountPacket request, Struct body) throws IOException {
        publish(peer, scope, AccountPacket.command(request.request(), "wizard", "", "", "", "").special(body));
    }

    /** Drain a settled reply without advancing the polling interval.
     * @param visit special window session
     * @param now fixed model timestamp
     * @param expected completion assertion
     * @throws InterruptedException if cancelled
     */
    private static void settledWizard(WizardVisit visit, long now, java.util.function.BooleanSupplier expected)
            throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (!expected.getAsBoolean() && System.nanoTime() - end < 0) {
            visit.tick(now);
            Thread.sleep(2);
        }
        assertTrue(expected.getAsBoolean());
    }

    /** Count a pending definition against the shared admission budget.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-148") void definitionBudget() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            var symbols = new StringBuilder("?".repeat(96 * 96));
            symbols.setCharAt(15 * 96 + 17, (char) org.jadv.protocol.terrain.Surface.FIRST);
            visit(session, peer, new org.jadv.protocol.map.Patch(0, 0, symbols.toString()));
            assertEquals("resource", request(peer).operation());
            for (int i = 0; i < 3; i++) assertTrue(session.play(new Command("move", "step" + i, "", 18, 15)));
            assertFalse(session.play(new Command("move", "extra", "", 19, 15)));
            assertFalse(session.play(Commands.action("take", UUID.randomUUID().toString())));
            assertTrue(session.rejection().contains("Anfragefenster voll"));
        }
    }

    /** A failed admission cannot train a legacy character. Leave can pass a pending first view.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-48") @Tag("JADV-103") void admissionAndDeparture() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            session.list();
            exchange(session, peer, "roster", Roster.EMPTY, characters(null, ANJA));
            session.join("mage");
            assertEquals(ROSTER, session.page());
            session.select(ANJA.id());
            var selected = characters(ANJA.id(), ANJA);
            var target = Roster.command("", "", ANJA.id());
            exchange(session, peer, "select", target, selected);
            session.join("");
            session.join("unknown");
            assertEquals(ROSTER, session.page());
            session.join("mage");
            refuse(session, peer, "enter", target.choose("mage"), "Geheim-Test12", ROSTER);
            assertFalse(session.status().contains("Geheim"));
            assertEquals(selected, session.roster());
            assertNull(session.world());
            session.join("paladin");
            var trained = characters(ANJA.id(), new Hero(ANJA.id(), ANJA.name(), ANJA.race(), "paladin"));
            long enter = command(peer, "enter", target.choose("paladin"));
            send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            publish(peer, FIRST, AccountPacket.command(enter, "roster", "", "", "", "").withRoster(trained));
            await(session, WORLD);
            assertEquals(trained, session.roster());
            var initial = request(peer);
            session.leave();
            long leave = command(peer, "leave", Roster.EMPTY);
            assertTrue(session.statistics().peak() >= 2);
            var next = FIRST.next(true);
            send(peer, next.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            publish(peer, FIRST, frame(initial.request(), 1, 0, 11));
            publish(peer, next, AccountPacket.command(initial.request(), "error", "", "", "", ""));
            publish(peer, next, AccountPacket.command(leave, "roster", "", "", "", "").withRoster(trained));
            await(session, ROSTER);
            assertEquals(trained, session.roster());
            assertNull(session.world());
            assertEquals(0, session.statistics().applied());
            assertEquals(0, session.statistics().retained());
        }
    }

    /** A matching list cannot stand in for the required change of visit on the same connection.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-137") void missingVisitBoundary() throws Exception {
        for (boolean entering : List.of(true, false)) {
            try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
                var roster = characters(BERTA.id(), BERTA);
                if (entering) {
                    session.list();
                    exchange(session, peer, "roster", Roster.EMPTY, roster);
                    session.join("");
                    long enter = command(peer, "enter", Roster.command("", "", BERTA.id()));
                    reply(peer, AccountPacket.command(enter, "roster", "", "", "", "").withRoster(roster));
                } else {
                    visit(session, peer);
                    session.leave();
                    long leave = command(peer, "leave", Roster.EMPTY);
                    publish(peer, FIRST, AccountPacket.command(leave, "roster", "", "", "", "").withRoster(roster));
                }
                await(session, ENTRY);
                assertEquals(Roster.EMPTY, session.roster());
                assertNull(session.world());
                assertEquals(-1, peer.getInputStream().read());
            }
        }
    }

    /** Refusing a departure must apply an ordinary removal before the first redisplay.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-51") void refusedDeparture() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var guard = new Actor("Wache", 4, 3, 0, "idle", 0, Set.of(), null, 1, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11, guard));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            assertEquals(2, session.world().frame().actors().size());
            session.leave();
            long leave = command(peer, "leave", Roster.EMPTY);
            var delta = frame(0, 3, 2, 12);
            var removed = new Play(null, delta.play().frame(), 3, 2, List.of(guard.key()), false, false,
                    3, null, null, 8L, null, null, null, null, List.of());
            publish(peer, FIRST, delta.withPlay(removed));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            publish(peer, FIRST, AccountPacket.command(leave, "error", "", "", "", ""));
            await(session, WORLD);
            assertEquals(3, session.world().sequence());
            assertEquals(1, session.world().frame().actors().size());
        }
    }

    /** Exercise both departure controls, including pointer capture on the rendered form.
     * @throws Exception on loopback failure or missing local model
     */
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    @Test @Tag("JADV-47") void worldControls() throws Exception {
        String previous = System.setProperty("user.home", home.toString());
        try {
            visitControls();
        } finally {
            System.setProperty("user.home", previous);
        }
    }

    /** Keep the item and movement fixtures independent of live message requests.
     * @param form rendered account with an admitted character
     */
    private static void singleDock(AccountView form) {
        var desk = form.getDesk();
        desk.getTools().hide(Tools.Tool.GROUP);
        desk.getTools().hide(Tools.Tool.CHAT);
        desk.releaseChanged();
    }

    /** Exercise both departure routes with disposable layout storage.
     * @throws Exception on loopback failure
     */
    private void visitControls() throws Exception {
        var assets = new com.jme3.asset.DesktopAssetManager(true);
        var renderer = new com.jme3.renderer.RenderManager(new com.jme3.system.NullRenderer());
        var overlay = new Overlay(assets);
        try (var preview = new HumanPreview(assets, renderer); var scene = new PersonalScene(assets, renderer)) {
            for (boolean escape : List.of(true, false)) {
                try (var listener = listener(); var session = new AccountSession(home);
                     var peer = login(listener, session); var form = new AccountView(0, session, StartMenu.Options.parse())) {
                    var grass = ("g".repeat(36) + "?".repeat(60)).repeat(32) + "?".repeat(96 * 64);
                    visit(session, peer, new org.jadv.protocol.map.Patch(0, 0, grass));
                    form.tick();
                    form.resize(overlay, 1200, 660, 2400, 1320, 100);
                    singleDock(form);
                    form.display(overlay, preview, scene);
                    initialItems(session, peer);
                    var desk = form.getDesk();
                    assertNotNull(desk.visit().camera());
                    if (escape) checkCamera(form, desk);
                    try (var event = org.lwjgl.sdl.SDL_Event.calloc()) {
                        if (escape) {
                            click(form, event, 40, 20);
                            assertEquals(Tools.Action.VIEW, desk.popup());
                            click(form, event, 40, Desk.BAR + 18);
                        }
                        // On the second visit the saved layout already has this tab open.
                        assertFalse(desk.group(Tools.Tool.CHARACTER).collapsed());
                        form.display(overlay, preview, scene);
                        if (escape) {
                            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN);
                            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_ESCAPE).repeat(false);
                            form.workspace(event);
                        } else click(form, event, 1150, 20);
                    }
                    assertNull(form.getDesk());
                    long leave = command(peer, "leave", Roster.EMPTY);
                    assertNull(session.world());
                    var next = FIRST.next(true);
                    send(peer, next.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                    publish(peer, next, AccountPacket.command(leave, "roster", "", "", "", "")
                            .withRoster(characters(BERTA.id(), BERTA)));
                    await(session, ROSTER);
                    form.tick();
                    form.display(overlay, preview, scene);
                    assertEquals(BERTA.id(), session.roster().selected());
                    assertEquals(AccountForm.JOIN, form.getFocus());
                }
            }
        }
    }

    /** Replacing and resetting art leaves the same admitted visit able to send the next action.
     * @throws Exception on loopback, file or scene failure
     */
    @Test @Tag("JADV-18")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void privateModels() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var snapshot = session.world();
            var desk = form.getDesk();
            var assets = new com.jme3.asset.DesktopAssetManager(true);
            var renderer = new com.jme3.renderer.RenderManager(new com.jme3.system.NullRenderer());
            var overlay = new Overlay(assets);
            var files = Files.createDirectory(home.resolve("models"));
            ModelsTest.violet(files);
            Files.writeString(files.resolve("gear.glb"), "invalid");
            for (var models : List.of(Models.open(assets, files), Models.open(assets, null))) {
                try (var preview = new HumanPreview(models, renderer); var scene = new PersonalScene(models, renderer)) {
                    form.display(overlay, preview, scene);
                    scene.update();
                    assertSame(desk, form.getDesk());
                    assertFalse(form.composing());
                    assertSame(snapshot, session.world());
                    assertFalse(scene.isUnavailable());
                }
            }
            click(form, event, 600, 350);
            assertEquals("move", request(peer).play().intention().op());
        });
    }

    /** A modifier released in a different window cannot turn the next click into a pin.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-85") @Tag("JADV-88")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void lostShift() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            openChat(session, peer, form.getDesk(), repaint);
            event.type(SDL_EVENT_KEY_DOWN).key().key(SDLK_LSHIFT).mod((short) SDL_KMOD_SHIFT).repeat(false);
            form.workspace(event);
            form.workspace(event.type(SDL_EVENT_WINDOW_FOCUS_LOST));
            form.workspace(event.type(SDL_EVENT_WINDOW_FOCUS_GAINED));
            click(form, event, 600, 300);
            var order = request(peer);
            assertNotNull(order.play());
            assertEquals("move", order.play().intention().op());
        });
    }

    /** Check that a click replaces intent without waiting for a position or revealing a route.
     * Held movement must submit a stop on focus loss even with a full queue.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-09") @Tag("JADV-51") @Tag("JADV-88") @Tag("JADV-152")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void groundInput() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            var camera = desk.visit().camera();
            var play = session.world();
            var self = WorldVisit.self(desk.visit().hero(), play);
            for (int x : List.of(600, 730)) {
                click(form, event, x, 350);
                var point = camera.ground(x, 350);
                assertEquals(point, desk.visit().actions().destination(play, self, System.nanoTime()));
                assertEquals(new Point(17, 15), camera.centre());
                var command = request(peer).play().intention();
                assertEquals("move", command.op());
                assertEquals(point, new Point(command.x(), command.y()));
            }
            click(form, event, 40, 20);
            click(form, event, 40, Desk.BAR + 198);
            repaint.run();
            var body = desk.group(Tools.Tool.MAP).body();
            int col = body.x() + body.width() / 2 + 17;
            int row = body.y() + body.height() / 2 - 13;
            click(form, event, col, row + Desk.BAR);
            var explore = request(peer).play().intention();
            assertEquals(0.5, explore.x() % 1);
            assertEquals(0.5, explore.y() % 1);
            assertTrue(explore.x() > 17 && explore.y() > 15);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_MOTION);
            event.motion().x(660).y(320);
            form.workspace(event);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN);
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_W).repeat(false).mod((short) 0);
            form.workspace(event);
            assertEquals("move", request(peer).play().intention().op());
            long count = session.statistics().requests();
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_LOST);
            form.workspace(event);
            form.workspace(event);
            assertEquals("stop", request(peer).play().intention().op());
            assertEquals(count + 1, session.statistics().requests());
            assertNull(desk.visit().actions().destination(play, self, System.nanoTime()));
        });
    }

    /** Clicking the ground must never overwrite the pending release for a repeated strike.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-88") @Tag("JADV-149")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void heldAttack() throws Exception {
        var enemy = new Actor("Wache", 18, 15, 0, "idle", 0, Set.of(), null, 47, -1);
        inWorld(enemy, (session, peer, form, event, repaint) -> {
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN);
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_TAB);
            form.workspace(event);
            assertEquals(47, form.getDesk().visit().actions().targets().attack());
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_SPACE);
            form.workspace(event);
            var order = request(peer).play().intention();
            assertEquals("attack", order.op());
            assertEquals("47", order.item());
            for (var operation : List.of("walk", "run", "walk")) {
                assertTrue(session.play(new Command(operation, UUID.randomUUID().toString(), "", 0, 0)));
                assertEquals(operation, request(peer).play().intention().op());
            }
            click(form, event, 730, 350);
            long count = session.statistics().requests();
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_LOST);
            form.workspace(event);
            form.workspace(event);
            assertEquals("stop", request(peer).play().intention().op());
            assertEquals(count + 1, session.statistics().requests());
        });
    }

    /** Protect a friendly NPC during approach even if the current selection has changed.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-88")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void restoreProtection() throws Exception {
        var smith = new Actor("Schmied", 19, 15, 0, "idle", 0, Set.of(), null, 47, 1);
        inWorld(smith, (session, peer, form, event, repaint) -> {
            var visit = form.getDesk().visit();
            var point = visit.camera().screen(smith.x(), smith.y(), .5);
            var actions = visit.actions();
            click(form, event, (int) point.x(), (int) point.y());
            assertEquals(0, actions.targets().attack());
            actions.perform(Tools.Action.PROTECT);
            actions.strike(true);
            assertEquals("attack", request(peer).play().intention().op());
            actions.targets().key(org.lwjgl.sdl.SDLKeycode.SDLK_S, false);
            assertEquals(0, actions.targets().target().observation());
            actions.perform(Tools.Action.PROTECT);
            assertTrue(actions.targets().protect());
            assertEquals("stop", request(peer).play().intention().op());
        });
    }

    /** A move after a single friendly strike need not cancel its windup on the server.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-88")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void protectWindup() throws Exception {
        var smith = new Actor("Schmied", 19, 15, 0, "idle", 0, Set.of(), null, 47, 1);
        for (boolean withdraw : List.of(false, true)) {
            inWorld(smith, (session, peer, form, event, repaint) -> {
                var visit = form.getDesk().visit();
                var point = visit.camera().screen(smith.x(), smith.y(), .5);
                var actions = visit.actions();
                click(form, event, (int) point.x(), (int) point.y());
                actions.perform(Tools.Action.PROTECT);
                actions.strike(false);
                assertEquals("once", request(peer).play().intention().op());
                visit.move(new Point(18, 15), false);
                assertEquals("move", request(peer).play().intention().op());
                if (withdraw) actions.withdraw();
                else actions.perform(Tools.Action.PROTECT);
                assertEquals("stop", request(peer).play().intention().op());
            });
        }
    }

    /** Retire only the matching ring, including outcome replies preceding newer views.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-51")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void rejectedMarker() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var visit = form.getDesk().visit();
            var actions = visit.actions();
            var self = WorldVisit.self(visit.hero(), session.world());
            visit.move(new Point(18, 19), false);
            var older = request(peer);
            var last = new Point(24, 12);
            visit.move(last, false);
            var latest = request(peer);
            publish(peer, FIRST, frame(older.request(), 2, 1, 11));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            assertEquals(last, actions.destination(session.world(), self, System.nanoTime()));
            actions.perform(Tools.Action.RUN);
            var gait = request(peer);
            publish(peer, FIRST, new AccountPacket(latest.request(), 3, "outcome", "", "", "", "",
                    "Ziel nicht erreichbar", false, false, false, Roster.EMPTY, null, null));
            publish(peer, FIRST, frame(gait.request(), 3, 2, 12));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            session.tick();
            assertNull(actions.destination(session.world(), self, System.nanoTime()));
            assertEquals("Ziel nicht erreichbar.", actions.status(session.world(), System.nanoTime()));
        });
    }

    /** Exercise real controls in a synthetic visit without writing to the normal player profile. */
    @FunctionalInterface
    private interface Gesture {
        /** Send the gesture and observe the actual wire commands.
         * @param session connected game
         * @param peer synthetic server socket
         * @param form personal workspace
         * @param event cleared input storage
         * @param repaint draw after layout changes
         * @throws Exception on loopback or scene failure
         */
        void exercise(AccountSession session, Socket peer, AccountView form, org.lwjgl.sdl.SDL_Event event,
                      Runnable repaint) throws Exception;
    }

    /** Isolate the home directory before constructing any assets or layout stores.
     * @param enemy optional adversary in the new view
     * @param gesture interaction under test
     * @throws Exception on loopback or scene failure
     */
    private void inWorld(Actor enemy, Gesture gesture) throws Exception {
        String previous = System.setProperty("user.home", home.toString());
        try {
            var assets = new com.jme3.asset.DesktopAssetManager(true);
            var renderer = new com.jme3.renderer.RenderManager(new com.jme3.system.NullRenderer());
            var overlay = new Overlay(assets);
            try (var preview = new HumanPreview(assets, renderer); var scene = new PersonalScene(assets, renderer);
                 var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session);
                 var form = new AccountView(0, session, StartMenu.Options.parse());
                 var event = org.lwjgl.sdl.SDL_Event.calloc()) {
                visit(session, peer, new org.jadv.protocol.map.Patch(0, 0, "?".repeat(96 * 96)));
                if (enemy != null) {
                    publish(peer, FIRST, frame(0, 2, 1, 11, enemy));
                    assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
                }
                form.tick();
                form.resize(overlay, 1200, 660, 2400, 1320, 100);
                singleDock(form);
                Runnable repaint = () -> form.display(overlay, preview, scene);
                repaint.run();
                initialItems(session, peer);
                gesture.exercise(session, peer, form, event, repaint);
            }
        } finally {
            System.setProperty("user.home", previous);
        }
    }

    /** Check pointer ownership against real logical window units and double framebuffer resolution.
     * @param form personal workspace
     * @param desk tools of the admitted character
     */
    private static void checkCamera(AccountView form, Desk desk) {
        var camera = desk.visit().camera();
        try (var event = org.lwjgl.sdl.SDL_Event.calloc()) {
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_WHEEL);
            event.wheel().y(5).mouse_x(1100).mouse_y(240);
            form.workspace(event);
            assertEquals(100, camera.percent(), "Inventory intercepts the wheel");
            event.wheel().mouse_x(440);
            form.workspace(event);
            assertEquals(150, camera.percent());
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_BUTTON_DOWN);
            event.button().x(640).y(240).button((byte) 3);
            form.workspace(event);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_MOTION);
            event.motion().x(300).y(220);
            form.workspace(event);
            assertFalse(camera.following());
            var free = camera.centre();
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_LOST);
            form.workspace(event);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_GAINED);
            form.workspace(event);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_MOTION);
            event.motion().x(500).y(220);
            form.workspace(event);
            assertEquals(free, camera.centre());
            click(form, event, 990, 20);
            assertTrue(camera.following());
            click(form, event, 40, 20);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN);
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_UP).repeat(false).mod((short) 0);
            form.workspace(event);
            assertTrue(camera.following(), "Menu owns the arrow");
            click(form, event, 40, Desk.BAR + 198);
            var map = desk.group(Tools.Tool.MAP).box();
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN);
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_UP).repeat(false)
                    .mod((short) org.lwjgl.sdl.SDLKeycode.SDL_KMOD_SHIFT);
            form.workspace(event);
            assertEquals(new Point(17, 47), camera.centre());
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_BUTTON_DOWN);
            event.button().x(map.x() + 50).y(map.y() + Desk.BAR + 60).button((byte) 3);
            form.workspace(event);
            assertTrue(camera.following());
            assertEquals(150, camera.percent());
            desk.getTools().opacity(Tools.Tool.MAP, 30);
            var raster = new java.awt.image.BufferedImage(1200, 660, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var graphics = raster.createGraphics();
            try {
                new DeskView(desk).draw(graphics);
            } finally {
                graphics.dispose();
            }
            int x = map.x() + map.width() / 2 + 16;
            int y = map.y() + Desk.BAR + (map.height() + Tools.TITLE) / 2;
            assertEquals(77, raster.getRGB(x, y) >>> 24, 1);
            assertEquals(Tools.Action.HANDLED, desk.hit(x, y - Desk.BAR).action());
        }
    }

    /** Deliver a complete gesture in logical SDL units.
     * @param form displayed workspace
     * @param event reusable native buffer
     * @param x column
     * @param y row
     */
    private static void click(AccountView form, org.lwjgl.sdl.SDL_Event event, int x, int y) {
        event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_BUTTON_DOWN);
        event.button().x(x).y(y).button((byte) 1);
        form.workspace(event);
        event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_BUTTON_UP);
        form.workspace(event);
    }

    /** A stationary viewer accepts distinct namesakes but never a broken sequence, rollback or duplicate.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-51") @Tag("JADV-149") @Tag("JADV-150") void filteredReplacement() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            long count = session.statistics().requests();
            var first = new Actor("Wache", 4, 3, 0, "idle", 0, Set.of(), null, 1, 0);
            var second = new Actor("Wache", 4, 3, 0, "idle", 0, Set.of(), null, 2, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11, first, second));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            assertEquals(3, session.world().frame().actors().size());
            var scope = FIRST;
            for (var invalid : List.of(frame(0, 4, 3, 12), frame(0, 6, 0, 9), frame(0, 8, 7, 18, first, first))) {
                publish(peer, scope, invalid);
                assertEquals(scope.control(Wire.Kind.REBUILD, 0), read(peer));
                assertNull(session.world());
                assertFalse(session.play(new Command("move", "stale", "", 4, 3)));
                session.tick();
                assertNull(session.world());
                var prior = scope;
                scope = scope.next(false);
                send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VIEW.getCode()));
                publish(peer, prior, frame(0, 99, 0, 99, first));
                long sequence = invalid.play().sequence() + 1;
                var replacement = frame(0, sequence, 0, sequence + 10, second);
                publish(peer, scope, replacement);
                assertEquals(scope.control(Wire.Kind.APPLIED, sequence), read(peer));
                session.tick();
                assertEquals(replacement.play().frame(), session.world().frame());
                assertFalse(session.status().contains("wird erneuert"));
            }
            assertEquals(3, session.statistics().rebuilds());
            assertEquals(count, session.statistics().requests());
            for (int i = 0; i < 4; i++) {
                assertTrue(session.play(new Command("move", "step" + i, "", 4, 3)));
                assertEquals("step" + i, request(peer).play().intention().requestId());
            }
            assertFalse(session.play(new Command("move", "overflow", "", 5, 3)));
            assertEquals(4, session.statistics().peak());
            send(peer, scope.next(false).control(Wire.Kind.WITHDRAW, Wire.Loss.SESSION.getCode()));
            await(session, ENTRY);
            assertNull(session.world());
            assertEquals(Roster.EMPTY, session.roster());
        }
    }

    /** Answer the single explicit read when the inventory opens in the default layout.
     * @param session controlling client
     * @param peer authenticated loopback connection
     * @throws IOException on socket failure
     */
    private static void initialItems(AccountSession session, Socket peer) throws IOException {
        var read = request(peer);
        assertEquals("belongings", read.operation());
        assertEquals(Wizard.data("action", "read"), read.special());
        answer(session, peer, read.special(Wizard.data("version", "8", "items", List.of(), "message", "",
                "bank", "Lager beim Dorfschmied", "load", "0 / 20 Plätze · 0 / 30000 g", "strength", "Kraft 10",
                "sources", "Grundwert 10", "effects", "")));
    }

    /** Wait until the listener has completed an answer without an associated picture.
     * @param session controlling client
     * @param peer authenticated loopback connection
     * @param packet personal reply to consume on the next display tick
     * @throws IOException on socket failure
     */
    private static void answer(AccountSession session, Socket peer, AccountPacket packet) throws IOException {
        publish(peer, FIRST, packet);
        send(peer, FIRST.control(Wire.Kind.PING, packet.request()));
        assertEquals(FIRST.control(Wire.Kind.PONG, packet.request()), read(peer));
        session.tick();
    }

    /** Make an owner reply containing only the supplied ability grants.
     * @param grants released sources and cooldowns
     * @return personal skill list
     */
    private static Struct abilities(Struct... grants) {
        return Wizard.data("skills", List.of(grants), "resources", "Mana 110 / 120", "preparing", "", "message", "");
    }

    /** Create a spell addressed to exactly one appearance.
     * @param target decimal attack reference or zero
     * @param ally displayed recipient or empty for an untargeted action
     * @return one immutable activation
     */
    private static Struct activation(String target, String ally) {
        return Wizard.data("action", "cast", "request", UUID.randomUUID().toString(),
                "selection", "Technik/Feuerball", "target", target, "ally", ally, "extra", false);
    }

    /** Build the bounded personal result with an optional approved opponent.
     * @param reference decimal opponent key or empty
     * @param sequence private history numbers in wire order
     * @return synthetic battle status
     */
    private static Struct battle(String reference, String... sequence) {
        return Wizard.data("offers", List.of(), "status", "Bereit", "reference", reference,
                "target", reference.isEmpty() ? "" : "Wache · Leben 20",
                "lines", java.util.Arrays.stream(sequence)
                        .map(n -> Wizard.data("sequence", n, "line", "Trefferwert 5")).toList());
    }

    /** Build the Mage's authorised class release for development requests.
     * @param current active specialisation
     * @param learned whether the selected path was earned
     * @param preview omitted label for synthetic protocol checks
     * @return whole practice-independent class release
     */
    private static Struct careerReply(String current, boolean learned, String preview) {
        return Wizard.data("name", "Magier", "level", 15, "remaining", 28, "current", current, "info", "Kraft 12",
                "preview", preview, "lesson", "Übungszauber unterbrechen", "change", " +1", "canSpend", 1,
                "learned", learned ? 1 : 0, "ready", 1, "training", 1);
    }

    /** Discard a failed class preview and prevent a pre-switch skills reply from granting a cast.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-90") @Tag("JADV-103") void careerGrantRefresh() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var choice = new CareerView.Selection("Arkanist", 0);
            session.pollCareer(choice, 0);
            var query = request(peer);
            assertEquals(choice.request("career"), query.special());
            answer(session, peer, query.special(careerReply("", true, "Vorbereitet")));
            var old = new CareerView.Command(CareerView.Action.SWITCH, session.career(choice), null, "");
            assertNotNull(old.view());
            session.pollCareer(choice, 1_000_000_000);
            var failed = request(peer);
            answer(session, peer, AccountPacket.command(failed.request(), "error", "", "", "", ""));
            assertNull(session.career(choice));
            assertFalse(session.career(old));

            session.pollCareer(choice, 2_000_000_000);
            answer(session, peer, request(peer).special(careerReply("", true, "Vorbereitet")));
            session.pollCombat(0, null, false, true);
            var outstanding = request(peer);
            assertTrue(session.career(old));
            assertTrue(session.careerMutation());
            var change = request(peer);
            assertEquals(choice.request("specialise"), change.special());
            var grant = Wizard.data("name", "Feuerball", "selection", "Technik/Feuerball",
                    "cost", "10 Mana", "wait", 0, "passive", false);
            answer(session, peer, outstanding.special(abilities(grant)));
            assertNull(session.skills());
            assertFalse(session.cast(activation("0", ""), null));
            answer(session, peer, change.special(careerReply("Arkanist", true, "Bestätigt")));
            assertNull(session.skills());
            assertFalse(session.cast(activation("0", ""), null));
            session.pollCombat(200_000_000, null, false, true);
            answer(session, peer, request(peer).special(abilities()));
            assertFalse(session.cast(activation("0", ""), null));
            session.pollCareer(choice, 2_010_000_000);
            answer(session, peer, request(peer).special(careerReply("Arkanist", true, "Bestätigt")));
            assertEquals("Arkanist", session.career(choice).current());
            assertFalse(session.career(old));
        }
    }

    /** Practice stays bound to the original farmer, attempt and revision.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-124") void careerPractice() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var choice = new CareerView.Selection("Arkanist", 0);
            session.pollCareer(choice, 0);
            var query = request(peer);
            answer(session, peer, query.special(careerReply("", false, "Ab Stufe 10").toBuilder()
                    .putAllFields(Wizard.data("ready", 0).getFieldsMap()).build()));
            var start = new CareerView.Command(CareerView.Action.BEGIN, session.career(choice), null, "");
            assertFalse(session.career(start));
            var mentor = new Actor(Game.FARMER, 18.5, 16, 0, "idle", 0, Set.of(), null, 47, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11, mentor));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            assertTrue(session.career(start));
            var trial = request(peer);
            assertEquals(Wizard.data("action", "trial", "path", "Arkanist"), trial.special());
            String key = UUID.randomUUID().toString();
            var options = List.of(Wizard.data("title", "Abwarten"), Wizard.data("title", "Unterbrechen"));
            answer(session, peer, trial.special(Wizard.data("message", "Schritt 0", "key", key, "turn", 0, "moves", options)));
            var first = session.practice();
            assertEquals(0, first.turn());
            assertFalse(session.career(start));
            var move = new CareerView.Command(CareerView.Action.MOVE, session.career(choice), first, "Abwarten");
            assertTrue(session.career(move));
            var step = request(peer);
            assertEquals(first.exercise("Arkanist", "Abwarten"), step.special());
            answer(session, peer, step.special(Wizard.data("message", "Schritt 1", "key", key, "turn", 1, "moves", options)));
            assertFalse(session.career(move));

            // Contact expires on receiver updates even while no tool polls its career view.
            var former = new CareerView.Command(CareerView.Action.MOVE, session.career(choice),
                    session.practice(), "Unterbrechen");
            var out = new Actor("Berta", 23, 15, 0, "idle", 0, Set.of(), null);
            publish(peer, FIRST, frame(0, 3, 2, 12, out));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            // No display tick between the two releases. The receiver still records the contact loss.
            var returned = new Actor("Berta", 17, 15, 0, "idle", 0, Set.of(), null);
            publish(peer, FIRST, frame(0, 4, 3, 13, returned));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
            session.tick();
            assertNull(session.practice());
            assertFalse(session.career(former));
            session.pollCareer(choice, 2_000_000_000L);
            var blocked = careerReply("", false, "Im Kampf gesperrt").toBuilder()
                    .putAllFields(Wizard.data("ready", 0, "training", 0).getFieldsMap()).build();
            answer(session, peer, request(peer).special(blocked));
            assertFalse(session.career(new CareerView.Command(CareerView.Action.BEGIN, session.career(choice), null, "")));
            session.pollCareer(choice, 3_000_000_000L);
            var released = careerReply("", false, "Beim Bauern").toBuilder()
                    .putAllFields(Wizard.data("ready", 0).getFieldsMap()).build();
            answer(session, peer, request(peer).special(released));
            assertTrue(session.career(new CareerView.Command(CareerView.Action.BEGIN, session.career(choice), null, "")));
            var another = request(peer);
            answer(session, peer, another.special(Wizard.data("message", "Schritt 0", "key", UUID.randomUUID().toString(),
                    "turn", 0, "moves", options)));
            var newer = new CareerView.Command(CareerView.Action.MOVE, session.career(choice), session.practice(), "Unterbrechen");
            assertTrue(session.career(newer));
            var finishing = request(peer);
            var scope = FIRST.next(false);
            send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VIEW.getCode()));
            publish(peer, scope, finishing.special(Wizard.data("message", "Arkanist erlernt")));
            publish(peer, scope, frame(0, 5, 0, 14));
            assertEquals(scope.control(Wire.Kind.APPLIED, 5), read(peer));
            session.tick();
            assertNull(session.practice());
            assertNull(session.career(choice));
            assertFalse(session.career(newer));
        }
    }

    /** A filter owns combat keys. Only explicit ground aiming may set the next cast location.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-88") @Tag("JADV-90")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void skillInput() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            var point = desk.camera().ground(600, 300);
            long start = session.statistics().requests();
            event.type(SDL_EVENT_KEY_DOWN).key().key(SDLK_LCTRL).mod((short) SDL_KMOD_CTRL).repeat(false);
            form.workspace(event);
            click(form, event, 600, 300);
            event.type(SDL_EVENT_KEY_UP).key().key(SDLK_LCTRL).mod((short) 0);
            form.workspace(event);
            assertEquals(start, session.statistics().requests());
            desk.getTools().show(Tools.Tool.SKILLS);
            desk.releaseChanged();
            desk.focusBody(Tools.Tool.SKILLS);
            session.pollCombat(System.nanoTime() + Duration.ofSeconds(15).toNanos(), null, false, true);
            var view = abilities(Wizard.data("name", "Heilkreis", "selection", "Technik/Heilkreis",
                    "cost", "15 Mana", "wait", 0, "passive", false));
            answer(session, peer, request(peer).special(view));
            repaint.run();
            press(form, event, SDLK_TAB);
            assertTrue(form.editing());
            for (var key : List.of(SDLK_3, SDLK_4, SDLK_5, SDLK_C, SDLK_X, SDLK_SPACE)) press(form, event, key);
            assertEquals(start + 1, session.statistics().requests());
            chatText(form, SDL_EVENT_TEXT_INPUT, "Heilkreis");
            press(form, event, SDLK_TAB);
            press(form, event, SDLK_RETURN);
            var sent = request(peer);
            assertEquals("Technik/Heilkreis", Wizard.text(sent.special(), "selection"));
            assertEquals(point.x(), Wizard.number(sent.special(), "x"));
            assertEquals(point.y(), Wizard.number(sent.special(), "y"));
            answer(session, peer, sent.special(view));
            press(form, event, SDLK_ESCAPE);
            press(form, event, SDLK_ESCAPE);
            press(form, event, SDLK_C);
            assertEquals("cancel", request(peer).play().intention().op());
        });
    }

    /** Share one five-hertz clock fairly, preserving the last explicit result during later reads.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-90") @Tag("JADV-97") void combatPoll() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            long start = session.statistics().requests();
            session.pollCombat(0, null, false, false);
            assertEquals(start, session.statistics().requests());
            session.pollCombat(0, null, true, true);
            var first = request(peer);
            assertEquals("belongings", first.operation());
            assertEquals(Wizard.data("action", "battle", "reference", ""), first.special());
            var state = battle("", "1");
            answer(session, peer, first.special(state));
            session.pollCombat(199_999_999, null, true, true);
            assertEquals(start + 1, session.statistics().requests());
            session.pollCombat(200_000_000, null, true, true);
            var second = request(peer);
            assertEquals(Wizard.data("action", "skills"), second.special());
            var grant = Wizard.data("name", "Feuerball", "selection", "Technik/Feuerball",
                    "cost", "10 Mana", "wait", 0, "passive", false);
            var known = abilities(grant);
            answer(session, peer, second.special(known));
            assertEquals(known, session.skills());
            session.pollCombat(400_000_000, null, true, true);
            var third = request(peer);
            assertEquals(first.special(), third.special());
            assertEquals(state, session.battle());
            session.pollCombat(600_000_000, null, true, true);
            assertEquals(start + 3, session.statistics().requests());
            var cast = activation("0", "");
            assertTrue(session.cast(cast, null));
            assertTrue(session.casting());
            assertFalse(session.cast(activation("0", ""), null));
            answer(session, peer, third.special(state));
            var sent = request(peer);
            assertEquals("belongings", sent.operation());
            assertEquals(cast, sent.special());
            assertTrue(session.casting());
            assertFalse(session.cast(cast, null));
            answer(session, peer, sent.special(abilities()));
            assertFalse(session.casting());
            assertEquals(abilities(), session.skills());
            assertEquals("Fähigkeit angenommen.", session.combatStatus());
            assertFalse(session.cast(cast, null));
            session.pollCombat(600_000_000, null, true, true);
            var fourth = request(peer);
            assertEquals(second.special(), fourth.special());
            answer(session, peer, fourth.special(known));
            assertEquals("Fähigkeit angenommen.", session.combatStatus());
            assertTrue(session.cast(activation("0", ""), null));
            var denied = request(peer);
            answer(session, peer, AccountPacket.command(denied.request(), "error", "", "", "", ""));
            assertTrue(session.combatStatus().contains("abgewiesen"));
            session.pollCombat(800_000_000, null, true, true);
            answer(session, peer, request(peer).special(state));
            assertTrue(session.combatStatus().contains("abgewiesen"));
            assertEquals(start + 7, session.statistics().requests());
        }
    }

    /** The combat slot counts once alongside items, chat and movement. A release always passes.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-88") @Tag("JADV-97") void combatBudget() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            session.pollCombat(0, null, true, true);
            var read = request(peer);
            assertTrue(session.readItems());
            assertEquals(Wizard.data("action", "read"), request(peer).special());
            session.pollSocial(0);
            assertEquals("social", request(peer).operation());
            assertTrue(session.play(new Command("move", "step", "", 4, 3)));
            assertEquals("play", request(peer).operation());
            assertFalse(session.play(new Command("move", "over", "", 4, 3)));
            assertTrue(session.cast(activation("0", ""), null));
            session.stop();
            var stop = request(peer);
            assertEquals("stop", stop.play().intention().op());
            assertEquals(5, session.statistics().peak());
            assertFalse(session.casting());
            assertFalse(session.cast(activation("0", ""), null));
            answer(session, peer, read.special(battle("", "2")));
            assertEquals(stop.request(), session.statistics().requests());
            assertFalse(session.cast(activation("0", ""), null));
        }
    }

    /** Match the observer-local key and recipient after a delay and even between two ticks.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-88") @Tag("JADV-93") @Tag("JADV-97") void combatRecipient() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var guard = new Actor("Wache", 4, 3, 0, "idle", 0, Set.of(), null, 47, -1);
            var ally = new Actor("Anja", 4, 5, 0, "idle", 0, Set.of(), null, 48, 0);
            var shared = new Actor("Petra", 4, 6, 0, "idle", 0, Set.of(), null, 0, 0, 23);
            publish(peer, FIRST, frame(0, 2, 1, 11, guard, ally, shared));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            assertFalse(session.cast(activation("48", "Wache"), guard));
            assertFalse(session.cast(activation("47", "Anja"), guard));
            assertFalse(session.cast(activation("0", "Anja"), null));
            assertFalse(session.cast(activation("0", "Petra"), shared));
            session.pollCombat(0, guard, true, false);
            var first = request(peer);
            assertEquals(Wizard.data("action", "battle", "reference", "47"), first.special());
            var approved = battle("47", "1");
            answer(session, peer, first.special(approved));
            assertEquals(approved, session.battle());
            session.pollCombat(200_000_000, guard, true, false);
            var read = request(peer);
            assertTrue(session.cast(activation("0", "Anja"), ally));
            var replacement = new Actor("Wache", 4, 3, 0, "idle", 0, Set.of(), null, 49, -1);
            publish(peer, FIRST, frame(0, 3, 0, 12, replacement));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            assertNull(session.battle());
            answer(session, peer, read.special(approved));
            assertNull(session.battle());
            assertFalse(session.casting());
            assertTrue(session.combatStatus().contains("Nicht gesendet"));
            assertFalse(session.cast(activation("47", "Wache"), guard));
            assertEquals(read.request(), session.statistics().requests());
            assertTrue(session.cast(activation("49", "Wache"), replacement));
            var direct = request(peer);
            publish(peer, FIRST, frame(0, 4, 0, 13));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
            answer(session, peer, direct.special(abilities()));
            assertNull(session.skills());
            assertFalse(session.casting());
            assertTrue(session.combatStatus().contains("Ergebnis prüfen"));
        }
    }

    /** A changed selection cancels the old detail. Withdrawal invalidates even an identical new release.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-88") @Tag("JADV-97") void combatWithdrawal() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var guard = new Actor("Wache", 4, 3, 0, "idle", 0, Set.of(), null, 47, -1);
            publish(peer, FIRST, frame(0, 2, 1, 11, guard));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            session.pollCombat(0, guard, true, false);
            var first = request(peer);
            session.pollCombat(1, null, true, false);
            session.pollCombat(2, guard, true, false);
            answer(session, peer, first.special(battle("47", "1")));
            assertNull(session.battle());
            session.pollCombat(200_000_000, guard, false, true);
            var read = request(peer);
            assertTrue(session.cast(activation("47", "Wache"), guard));
            session.cancelCast();
            assertFalse(session.casting());
            answer(session, peer, read.special(abilities()));
            assertNotNull(session.skills());
            assertEquals(read.request(), session.statistics().requests());
            session.pollCombat(400_000_000, guard, true, false);
            var last = request(peer);
            assertTrue(session.cast(activation("47", "Wache"), guard));
            var scope = FIRST.next(false);
            send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VIEW.getCode()));
            publish(peer, scope, last.special(battle("47", "1")));
            publish(peer, scope, frame(0, 3, 0, 12, guard));
            assertEquals(scope.control(Wire.Kind.APPLIED, 3), read(peer));
            assertNull(session.skills());
            session.tick();
            assertNotNull(session.world());
            assertNull(session.skills());
            assertNull(session.battle());
            assertFalse(session.casting());
            assertEquals(last.request(), session.statistics().requests());
        }
    }

    /** Invalidating the last allowed receipt cannot bypass the retry limit.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-90") void receiptLimit() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var order = activation("0", "");
            assertTrue(session.cast(order, null));
            var cast = request(peer);
            answer(session, peer, cast.special(Wizard.data("message", "unvollständig")));
            var scope = FIRST;
            for (int attempt = 0; attempt < 5; attempt++) {
                session.pollCombat(attempt * 200_000_000L, null, false, false);
                var lookup = request(peer);
                assertEquals("skillReceipt", Wizard.text(lookup.special(), "action"));
                scope = scope.next(false);
                send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VIEW.getCode()));
                publish(peer, scope, lookup.special(abilities()));
                publish(peer, scope, frame(0, 2 + attempt, 0, 12 + attempt));
                assertEquals(scope.control(Wire.Kind.APPLIED, 2 + attempt), read(peer));
                session.tick();
            }
            session.pollCombat(1_000_000_000, null, false, false);
            assertFalse(session.casting());
            assertEquals(cast.request() + 5, session.statistics().requests());
            assertTrue(session.combatStatus().contains("unbestätigt"));
        }
    }

    /** A cooldown change, invalid response or removed source revokes a queued activation.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-90") void queuedRank() throws Exception {
        var grant = Wizard.data("name", "Feuerball", "selection", "Technik/Feuerball",
                "cost", "10 Mana", "wait", 0, "passive", false);
        var delayed = grant.toBuilder().putAllFields(Wizard.data("wait", 1).getFieldsMap()).build();
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            long now = 0;
            for (var state : List.of(abilities(), abilities(delayed), abilities(Wizard.data("name", "Feuerball")))) {
                session.pollCombat(now, null, false, true);
                answer(session, peer, request(peer).special(abilities(grant)));
                session.pollCombat(now + 200_000_000, null, false, true);
                var read = request(peer);
                assertTrue(session.cast(activation("0", ""), null));
                answer(session, peer, read.special(state));
                assertFalse(session.casting());
                assertEquals(read.request(), session.statistics().requests());
                assertTrue(session.combatStatus().contains("Nicht gesendet"));
                now += 400_000_000;
            }
        }
    }

    /** Reject malformed private releases without losing the underlying game or exposing raw errors.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-90") @Tag("JADV-97") void combatValidation() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            long now = 0;
            for (var body : List.of(battle("47", "1"), battle("", "1.5"), battle("", "-1"), battle("", "01"),
                    battle("", "2", "1"), battle("", "2", "2"))) {
                session.pollCombat(now, null, true, false);
                answer(session, peer, request(peer).special(body));
                assertNull(session.battle());
                now += 200_000_000;
            }
            for (var wait : List.of(-1, 0.1, "1")) {
                var invalid = Wizard.data("name", "Feuerball", "selection", "Technik/Feuerball",
                        "cost", "10 Mana", "wait", wait, "passive", false);
                session.pollCombat(now, null, false, true);
                answer(session, peer, request(peer).special(abilities(invalid)));
                assertNull(session.skills());
                now += 200_000_000;
            }
            session.pollCombat(now, null, false, true);
            answer(session, peer, request(peer).special(abilities()));
            assertNotNull(session.skills());
            assertNotNull(session.world());
        }
    }

    /** Provide a synthetic roster with all revocable fields and an operator notice.
     * @param revision group version as displayed, empty for a standalone deployment
     * @param messages pending messages delivered once
     * @return individual response for Berta
     */
    private static Struct group(String revision, List<Struct> messages) {
        var seat = Wizard.data("seat", 1, "name", "Anja", "state", "Online", "x", 5, "y", 7);
        var pin = Wizard.data("name", "Anja", "label", "Hier", "x", 5, "y", 7);
        var offer = Wizard.data("name", "Anja", "key", UUID.randomUUID().toString(), "kind", "Einladung");
        var body = Wizard.data("self", "Berta", "members", List.of(seat), "pins", List.of(pin),
                "offers", List.of(offer), "symbol", "2", "following", "Folgen aktiv",
                "messages", messages, "logging", "Protokoll · SAY · Metadaten 2 Tage");
        return revision.isEmpty() ? body : body.toBuilder()
                .putAllFields(Wizard.data("groupRevision", revision).getFieldsMap()).build();
    }

    /** Open the chat with a current membership. Keep the next idle poll beyond the test timeout.
     * @param session connected game
     * @param peer authenticated loopback connection
     * @param desk personal tools
     * @param repaint draw the released controls
     * @return unchanged social response for subsequent acknowledgements
     * @throws IOException on socket failure
     */
    private static Struct openChat(AccountSession session, Socket peer, Desk desk, Runnable repaint) throws IOException {
        desk.getTools().show(Tools.Tool.CHAT);
        desk.releaseChanged();
        desk.visit().forms().update(desk, desk.visit().actions(), System.nanoTime() + Duration.ofSeconds(15).toNanos());
        var read = request(peer);
        assertEquals("social", read.operation());
        assertEquals(Wizard.data("action", "read"), read.special());
        var captain = Wizard.data("seat", 1, "name", "Anja", "state", "Online", "role", "Leitung",
                "race", "Mensch", "x", 18, "y", 16);
        var self = Wizard.data("seat", 2, "name", "Berta", "state", "Online", "role", "Mitglied", "race", "Mensch");
        var state = Wizard.data("self", "Berta", "members", List.of(captain, self), "offers", List.of(),
                "pins", List.of(), "symbol", "", "following", "", "messages", List.of(), "logging", "Chatprotokoll aus");
        answer(session, peer, read.special(state));
        repaint.run();
        return state;
    }

    /** Send an unmodified key press through the active workspace.
     * @param form personal workspace
     * @param event reusable event storage
     * @param key SDL key code
     */
    private static void press(AccountView form, SDL_Event event, int key) {
        event.type(SDL_EVENT_KEY_DOWN);
        event.key().key(key).mod((short) 0).repeat(false);
        assertEquals(Tools.Action.HANDLED, form.workspace(event));
    }

    /** Navigate from the world into the group draft without a pointer click.
     * @param form personal workspace with visible chat
     * @param event reusable event storage
     */
    private static void focusChat(AccountView form, SDL_Event event) {
        var desk = form.getDesk();
        event.type(SDL_EVENT_KEY_DOWN);
        event.key().key(SDLK_TAB).mod((short) SDL_KMOD_CTRL).repeat(false);
        for (int i = 0; i < desk.getControls().size(); i++) {
            form.workspace(event);
            if (desk.focus() != null && desk.focus().action() == Tools.Action.HANDLED
                    && desk.focus().tool() == Tools.Tool.CHAT) break;
        }
        assertNotNull(desk.focus());
        assertEquals(Tools.Action.HANDLED, desk.focus().action());
        assertEquals(Tools.Tool.CHAT, desk.focus().tool());
        press(form, event, SDLK_TAB);
        assertFalse(form.editing());
        press(form, event, SDLK_TAB);
        assertTrue(form.editing());
    }

    /** Deliver temporary UTF-8 data with the same lifetime as a native SDL text event.
     * @param form personal workspace
     * @param type composition or committed text event
     * @param value provisional or final characters
     */
    private static void chatText(AccountView form, int type, String value) {
        try (var stack = MemoryStack.stackPush()) {
            var event = SDL_Event.calloc(stack).type(type);
            if (type == SDL_EVENT_TEXT_EDITING) event.edit().text(stack.UTF8(value));
            else event.text().text(stack.UTF8(value));
            assertEquals(Tools.Action.HANDLED, form.workspace(event));
        }
    }

    /** A receiver-side handover must not cancel an active composition.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-86")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void pollDuringComposition() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var state = openChat(session, peer, form.getDesk(), repaint);
            focusChat(form, event);
            chatText(form, SDL_EVENT_TEXT_INPUT, "Gr");
            chatText(form, SDL_EVENT_TEXT_EDITING, "ü");
            session.pollSocial(System.nanoTime() + Duration.ofSeconds(30).toNanos());
            var refresh = request(peer);
            publish(peer, FIRST, refresh.special(state));
            send(peer, FIRST.control(Wire.Kind.PING, refresh.request()));
            assertEquals(FIRST.control(Wire.Kind.PONG, refresh.request()), read(peer));
            repaint.run();
            assertTrue(form.editing());
            session.tick();
            repaint.run();
            long count = session.statistics().requests();
            press(form, event, SDLK_RETURN);
            assertEquals(count, session.statistics().requests());
            chatText(form, SDL_EVENT_TEXT_INPUT, "üße");
            press(form, event, SDLK_RETURN);
            assertEquals("Grüße", Wizard.text(request(peer).special(), "body"));
        });
    }

    /** Losing the observation cancels a preview but still permits a manual address.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-84")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void invitePreview() throws Exception {
        var player = new Actor("Anja", 18, 16, 0, "idle", 0, Set.of(), null, 47, 0);
        inWorld(player, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            openChat(session, peer, desk, repaint);
            desk.invite(player);
            repaint.run();
            publish(peer, FIRST, frame(0, 3, 0, 12));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            session.tick();
            repaint.run();
            long before = session.statistics().requests();
            press(form, event, SDLK_RETURN);
            assertEquals(before, session.statistics().requests());
            chatText(form, SDL_EVENT_TEXT_INPUT, "Nia");
            press(form, event, SDLK_RETURN);
            assertEquals("Nia", Wizard.text(request(peer).special(), "name"));
        });
    }

    /** Opening a hidden group dock keeps the personally observed address until confirmation.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-84")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void firstInvite() throws Exception {
        var player = new Actor("Anja", 18, 16, 0, "idle", 0, Set.of(), null, 47, 0);
        inWorld(player, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            desk.invite(session.world().frame().actors().stream().filter(a -> a.name().equals("Anja"))
                    .findFirst().orElseThrow());
            repaint.run();
            assertTrue(form.editing());
            var read = request(peer);
            var state = group("4", List.of()).toBuilder()
                    .putAllFields(Wizard.data("members", List.of(), "offers", List.of()).getFieldsMap()).build();
            answer(session, peer, read.special(state));
            repaint.run();
            assertTrue(form.editing());
            press(form, event, SDLK_RETURN);
            assertEquals("Anja", Wizard.text(request(peer).special(), "name"));
        });
    }

    /** Reject a vanished context individually, then deliver an independent queued chat exactly once.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-84") @Tag("JADV-86") void queuedInvite() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var player = new Actor("Anja", 18, 16, 0, "idle", 0, Set.of(), null, 47, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11, player));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            session.pollSocial(0);
            var state = group("4", List.of());
            answer(session, peer, request(peer).special(state));
            session.pollSocial(1_000_000_000L);
            var read = request(peer);
            assertTrue(session.social(Wizard.data("action", "invite", "name", "Anja"), player));
            var chat = Wizard.data("action", "chat", "channel", "SAY", "name", "", "body", "Hallo");
            assertTrue(session.social(chat));
            publish(peer, FIRST, frame(0, 3, 0, 12));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            answer(session, peer, read.special(state));
            assertEquals("Einladung · Ziel nicht mehr verfügbar. Nicht gesendet.", session.socialResult());
            var next = request(peer);
            assertEquals(chat, next.special());
            answer(session, peer, next.special(state));
            assertEquals("Chat · Auftrag bestätigt.", session.socialResult());
            assertEquals("", session.socialResult());
        }
    }

    /** A successful refresh preserves a selected seat without offering stale actions during handover.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-85")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void seatDuringRefresh() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            var state = openChat(session, peer, desk, repaint);
            desk.getTools().show(Tools.Tool.GROUP);
            desk.releaseChanged();
            desk.focusBody(Tools.Tool.GROUP);
            repaint.run();
            for (int i = 0; i < 5; i++) press(form, event, SDLK_TAB);
            press(form, event, SDLK_RETURN);
            session.pollSocial(System.nanoTime() + Duration.ofSeconds(30).toNanos());
            var refresh = request(peer);
            publish(peer, FIRST, refresh.special(state));
            send(peer, FIRST.control(Wire.Kind.PING, refresh.request()));
            assertEquals(FIRST.control(Wire.Kind.PONG, refresh.request()), read(peer));
            repaint.run();
            long count = session.statistics().requests();
            press(form, event, SDLK_RETURN);
            assertEquals(count, session.statistics().requests());
            session.tick();
            repaint.run();
            press(form, event, SDLK_RETURN);
            assertEquals(Wizard.data("action", "follow", "name", "Anja"), request(peer).special());
        });
    }

    /** A partial map pin revokes the complete view before the next paint.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-85") void incompletePin() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            session.pollSocial(0);
            answer(session, peer, request(peer).special(group("1", List.of())));
            assertNotNull(session.group());
            var pin = Wizard.data("name", "Anja", "label", "Hier", "y", 7);
            var partial = group("2", List.of()).toBuilder()
                    .putAllFields(Wizard.data("pins", List.of(pin)).getFieldsMap()).build();
            session.pollSocial(1_000_000_000L);
            answer(session, peer, request(peer).special(partial));
            assertNull(session.group());
        }
    }

    /** Text focus ends held movement once and isolates composition, editing and repeated Enter.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-86") @Tag("JADV-88")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void chatFocus() throws Exception {
        var enemy = new Actor("Wache", 18, 15, 0, "idle", 0, Set.of(), null, 47, -1);
        inWorld(enemy, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            var state = openChat(session, peer, desk, repaint);
            event.type(SDL_EVENT_MOUSE_MOTION);
            event.motion().x(660).y(320);
            form.workspace(event);
            press(form, event, SDLK_W);
            assertEquals("move", request(peer).play().intention().op());
            long moving = session.statistics().requests();
            focusChat(form, event);
            assertEquals("stop", request(peer).play().intention().op());
            event.type(SDL_EVENT_KEY_UP);
            event.key().key(SDLK_W);
            form.workspace(event);

            press(form, event, SDLK_W);
            chatText(form, SDL_EVENT_TEXT_INPUT, "Gr");
            chatText(form, SDL_EVENT_TEXT_EDITING, "ü");
            press(form, event, SDLK_RETURN);
            press(form, event, SDLK_TAB);
            assertTrue(form.editing());
            press(form, event, SDLK_ESCAPE);
            assertTrue(form.editing());
            press(form, event, SDLK_TAB);
            assertFalse(form.editing(), "After cancellation Tab must reach the send button");
            event.key().mod((short) SDL_KMOD_SHIFT);
            form.workspace(event);
            assertTrue(form.editing());
            chatText(form, SDL_EVENT_TEXT_EDITING, "ö");
            form.workspace(event.type(SDL_EVENT_WINDOW_FOCUS_LOST));
            assertFalse(form.editing());
            chatText(form, SDL_EVENT_TEXT_INPUT, "fremd");
            form.workspace(event.type(SDL_EVENT_WINDOW_FOCUS_GAINED));
            assertFalse(form.editing());
            focusChat(form, event);
            chatText(form, SDL_EVENT_TEXT_INPUT, "üe");
            press(form, event, SDLK_LEFT);
            chatText(form, SDL_EVENT_TEXT_INPUT, "ß");
            assertTrue(desk.visit().camera().following());
            assertNull(desk.visit().actions().targets().target());
            assertEquals(moving + 1, session.statistics().requests());

            press(form, event, SDLK_RETURN);
            var sent = request(peer);
            assertEquals("social", sent.operation());
            assertEquals(Wizard.data("action", "chat", "channel", "GROUP", "name", "", "body", "Grüße"),
                    sent.special());
            chatText(form, SDL_EVENT_TEXT_INPUT, "Weiter");
            event.key().key(SDLK_RETURN).repeat(true);
            form.workspace(event);
            answer(session, peer, sent.special(state));
            assertEquals(moving + 2, session.statistics().requests(), "Repeat must not submit the new draft");
        });
    }

    /** The tenth message remains editable until an explicit retry after the queue drains.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-86")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void chatQueueFull() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var state = openChat(session, peer, form.getDesk(), repaint);
            focusChat(form, event);
            var waiting = Wizard.data("action", "chat", "channel", "GROUP", "name", "", "body", "Hallo");
            long before = session.statistics().requests();
            for (int i = 0; i < 9; i++) assertTrue(session.social(waiting));
            chatText(form, SDL_EVENT_TEXT_INPUT, "Bis später");
            press(form, event, SDLK_RETURN);
            repaint.run();
            assertTrue(form.editing());
            assertEquals(before + 1, session.statistics().requests());
            for (int i = 0; i < 9; i++) {
                var sent = request(peer);
                assertEquals(waiting, sent.special());
                answer(session, peer, sent.special(state));
            }
            assertEquals(before + 9, session.statistics().requests(), "No automatic retry");
            press(form, event, SDLK_RETURN);
            var retry = request(peer);
            assertEquals("social", retry.operation());
            assertEquals(Wizard.data("action", "chat", "channel", "GROUP", "name", "", "body", "Bis später"),
                    retry.special());
            answer(session, peer, retry.special(state));
            assertEquals(before + 10, session.statistics().requests());
        });
    }

    /** Exercise the idle cadence, bounded history and immediate withdrawal on a failed read.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-84") @Tag("JADV-85") @Tag("JADV-86") void socialRefresh() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            var invite = Wizard.data("action", "invite", "name", "Anja");
            session.pollSocial(0);
            assertFalse(session.social(invite));
            visit(session, peer);
            long count = session.statistics().requests();
            session.tick();
            assertEquals(count, session.statistics().requests());
            session.pollSocial(0);
            var first = request(peer);
            assertEquals("social", first.operation());
            assertEquals(Wizard.data("action", "read"), first.special());
            var lines = java.util.stream.IntStream.range(0, 110)
                    .mapToObj(i -> Wizard.data("channel", "SAY", "name", "Anja", "body", Integer.toString(i))).toList();
            var initial = group("", lines.subList(0, 30));
            answer(session, peer, first.special(initial));
            assertEquals(initial, session.group());
            var previous = session.messages();
            assertEquals(lines.subList(0, 30), previous);
            assertThrows(UnsupportedOperationException.class, previous::clear);
            session.pollSocial(499_999_999L);
            assertEquals(first.request(), session.statistics().requests());
            for (int i = 30; i < 110; i += 20) {
                session.pollSocial((i - 10) * 25_000_000L);
                var read = request(peer);
                assertEquals(first.special(), read.special());
                answer(session, peer, read.special(group("", lines.subList(i, i + 20))));
                session.tick();
            }
            assertEquals(lines.subList(0, 30), previous);
            assertEquals(lines.subList(10, 110), session.messages());
            session.pollSocial(2_500_000_000L);
            var last = request(peer);
            publish(peer, FIRST, AccountPacket.command(last.request(), "error", "", "", "", ""));
            send(peer, FIRST.control(Wire.Kind.PING, 1));
            assertEquals(FIRST.control(Wire.Kind.PONG, 1), read(peer));
            assertNull(session.group(), "The listener must hide old seats even before the next tick");
            session.tick();
            assertFalse(session.social(invite));
            assertFalse(session.socialStatus().isBlank());
            session.pollSocial(3_000_000_000L);
            var renewed = group("", List.of());
            answer(session, peer, request(peer).special(renewed));
            assertEquals(renewed, session.group());
            assertEquals(lines.subList(10, 110), session.messages());
            assertTrue(session.social(invite));
            assertEquals(invite, request(peer).special());
            session.disconnect();
            assertNull(session.group());
            assertTrue(session.messages().isEmpty());
        }
    }

    /** One active send plus eight waiting. The revision is taken at selection and never rebased.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-84") @Tag("JADV-86") void socialQueue() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            session.pollSocial(0);
            var initial = request(peer);
            answer(session, peer, initial.special(group("12", List.of())));
            var chat = Wizard.data("action", "chat", "channel", "SAY", "name", "", "body", "Juhu");
            var mute = Wizard.data("action", "ignore", "name", "Anja");
            for (int i = 0; i < 9; i++) assertTrue(session.social(i == 1 ? mute : chat));
            assertFalse(session.social(chat));
            session.pollSocial(1_000_000_000L);
            assertEquals(initial.request() + 1, session.statistics().requests());
            var echo = Wizard.data("channel", "SAY", "name", "Berta", "body", "Juhu");
            for (int i = 0; i < 9; i++) {
                var sent = request(peer);
                var expected = i == 1 ? Wizard.data("action", "ignore", "name", "Anja", "groupRevision", "12") : chat;
                assertEquals(expected, sent.special());
                if (i == 0 || i == 8) {
                    var error = new AccountPacket(sent.request(), AccountPacket.VERSION, "error", "", "", "", "",
                            "Höchstens fünf Nachrichten in zehn Sekunden.", false, false, false, Roster.EMPTY, null, null);
                    answer(session, peer, error);
                    if (i == 8) assertEquals(error.message(), session.socialStatus());
                } else answer(session, peer, sent.special(group("13", i == 1 ? List.of() : List.of(echo))));
            }
            session.tick();
            assertEquals(initial.request() + 9, session.statistics().requests());
            assertEquals(java.util.Collections.nCopies(6, echo), session.messages());
            assertEquals("Chat · Höchstens fünf Nachrichten in zehn Sekunden.", session.socialResult());
            assertEquals("Ignorierliste · Auftrag bestätigt.", session.socialResult());
            for (int i = 2; i < 8; i++) assertEquals("Chat · Auftrag bestätigt.", session.socialResult());
            assertEquals("Chat · Höchstens fünf Nachrichten in zehn Sekunden.", session.socialResult());
            assertEquals("", session.socialResult());
            assertNull(session.group());
        }
    }

    /** Delayed callbacks never restore withdrawn seats or messages from an expired membership.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-85") @Tag("JADV-86") @Tag("JADV-147") void socialWithdrawal() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var whisper = Wizard.data("channel", "WHISPER", "name", "Anja", "body", "Hallo");
            var team = Wizard.data("channel", "GROUP", "name", "Anja", "body", "Treffen");
            var body = group("4", List.of(whisper, team));
            session.pollSocial(0);
            answer(session, peer, request(peer).special(group("4", List.of())));
            assertTrue(session.social(Wizard.data("action", "follow", "name", "Anja")));
            assertTrue(session.social(Wizard.data("action", "leave")));
            var sent = request(peer);
            publish(peer, FIRST, sent.special(body));
            var scope = FIRST.next(false);
            send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.GROUP.getCode()));
            publish(peer, scope, frame(0, 2, 0, 11));
            assertEquals(scope.control(Wire.Kind.APPLIED, 2), read(peer));
            assertNull(session.group());
            session.tick();
            assertNotNull(session.world());
            assertNull(session.group());
            assertEquals(List.of(whisper), session.messages());
            assertEquals(sent.request(), session.statistics().requests());
            session.pollSocial(500_000_000L);
            publish(peer, scope, request(peer).special(body).messagesOnly(false));
            publish(peer, scope, frame(0, 3, 2, 12));
            assertEquals(scope.control(Wire.Kind.APPLIED, 3), read(peer));
            session.tick();
            assertNull(session.group());
            assertEquals(List.of(whisper, whisper, team), session.messages());
            session.pollSocial(1_000_000_000L);
            var foreign = body.toBuilder().putAllFields(Wizard.data("self", "Anja").getFieldsMap()).build();
            publish(peer, scope, request(peer).special(foreign));
            publish(peer, scope, frame(0, 4, 3, 13));
            assertEquals(scope.control(Wire.Kind.APPLIED, 4), read(peer));
            session.tick();
            assertNull(session.group());
            assertEquals(List.of(whisper, whisper, team), session.messages());
        }
    }

    /** Even a replacement delivered before the next tick cannot rescue an earlier group release.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-85") @Tag("JADV-147") void socialRepair() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            session.pollSocial(0);
            answer(session, peer, request(peer).special(group("", List.of())));
            assertNotNull(session.group());
            session.pollSocial(500_000_000L);
            var prior = request(peer);
            var scope = FIRST.next(false);
            send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VIEW.getCode()));
            publish(peer, scope, frame(0, 2, 0, 11));
            var team = Wizard.data("channel", "GROUP", "name", "Anja", "body", "Treffen");
            publish(peer, scope, prior.special(group("", List.of(team))));
            send(peer, scope.control(Wire.Kind.PING, 1));
            assertEquals(scope.control(Wire.Kind.APPLIED, 2), read(peer));
            assertEquals(scope.control(Wire.Kind.PONG, 1), read(peer));
            assertNull(session.group());
            session.tick();
            assertNotNull(session.world());
            assertNull(session.group());
            assertEquals(List.of(team), session.messages());
            assertFalse(session.social(Wizard.data("action", "follow", "name", "Anja")));
            session.pollSocial(1_000_000_000L);
            var restored = group("", List.of());
            publish(peer, scope, request(peer).special(restored));
            publish(peer, scope, frame(0, 3, 2, 12));
            assertEquals(scope.control(Wire.Kind.APPLIED, 3), read(peer));
            session.tick();
            assertEquals(restored, session.group());
            assertEquals(List.of(team), session.messages());
        }
    }

    /** Switch characters with an unanswered poll. No old message or timeout may follow.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-86") @Tag("JADV-137") void socialCharacter() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var whisper = Wizard.data("channel", "WHISPER", "name", "Anja", "body", "Hallo");
            var body = group("", List.of(whisper));
            session.pollSocial(0);
            answer(session, peer, request(peer).special(body));
            assertEquals(List.of(whisper), session.messages());
            session.pollSocial(500_000_000L);
            var old = request(peer);
            session.leave();
            assertTrue(session.messages().isEmpty());
            long leave = command(peer, "leave", Roster.EMPTY);
            var next = FIRST.next(true);
            send(peer, next.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            publish(peer, FIRST, old.special(body));
            publish(peer, next, AccountPacket.command(old.request(), "error", "", "", "", ""));
            publish(peer, next, AccountPacket.command(leave, "roster", "", "", "", "")
                    .withRoster(characters(BERTA.id(), BERTA, ANJA)));
            await(session, ROSTER);
            assertNull(session.group());
            assertTrue(session.messages().isEmpty());
            assertEquals(0, session.statistics().retained());
            session.select(ANJA.id());
            var target = Roster.command("", "", ANJA.id());
            long select = command(peer, "select", target);
            publish(peer, next, AccountPacket.command(select, "roster", "", "", "", "")
                    .withRoster(characters(ANJA.id(), BERTA, ANJA)));
            await(session, ROSTER);
            session.join("mage");
            long enter = command(peer, "enter", target.choose("mage"));
            var newVisit = next.next(true);
            var trained = new Hero(ANJA.id(), ANJA.name(), ANJA.race(), "mage");
            send(peer, newVisit.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            publish(peer, newVisit, AccountPacket.command(enter, "roster", "", "", "", "")
                    .withRoster(characters(ANJA.id(), BERTA, trained)));
            await(session, WORLD);
            var first = request(peer);
            var self = new Actor("Anja", 17, 15, 0, "idle", 0, Set.of(), null);
            var view = new Frame(1, List.of(self), Map.of(), Map.of(), Set.of(), "walk", "", "");
            publish(peer, newVisit, first.withPlay(new Play(null, view, 1, 0, List.of(), true, true, 1,
                    null, null, 8L, null, null, null, null, List.of())));
            assertEquals(newVisit.control(Wire.Kind.APPLIED, 1), read(peer));
            session.tick();
            assertNotNull(session.world());
            assertNull(session.group());
            assertTrue(session.messages().isEmpty());
            assertEquals(first.request(), session.statistics().requests());
        }
    }

    /** Keep reads private to the open tool and its uninterrupted position and contact.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-82") @Tag("JADV-149") void privateItems() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            assertFalse(session.readItems());
            visit(session, peer);
            var smith = new Actor(Game.SMITH, 15.5, 15, 0, "idle", 0, Set.of(), null, 47, 1);
            publish(peer, FIRST, frame(0, 2, 1, 11, smith));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            var row = Wizard.data("id", UUID.randomUUID().toString(), "place", "Lager", "units", 7);
            var privateView = Wizard.data("version", "8", "bank", "Lager zugänglich", "items", List.of(row));
            assertTrue(session.readItems());
            assertFalse(session.readItems());
            var forgotten = request(peer);
            assertEquals("belongings", forgotten.operation());
            assertEquals(Wizard.data("action", "read"), forgotten.special());
            session.forgetItems();
            assertTrue(session.readItems());
            var current = request(peer);
            answer(session, peer, forgotten.special(privateView));
            assertNull(session.items());
            answer(session, peer, current.special(privateView));
            assertEquals(privateView, session.items());
            var moved = new Actor("Berta", 19, 15, 0, "idle", 0, Set.of(), null);
            publish(peer, FIRST, frame(0, 3, 2, 12, moved));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            publish(peer, FIRST, frame(0, 4, 0, 13, smith));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
            assertNull(session.items(), "An intervening step is not erased by returning before the tick");
            session.tick();
            assertTrue(session.readItems());
            var late = request(peer);
            publish(peer, FIRST, frame(0, 5, 0, 14));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 5), read(peer));
            answer(session, peer, late.special(privateView));
            assertNull(session.items());
            assertTrue(session.readItems());
            answer(session, peer, request(peer).special(privateView));
            assertNull(session.items(), "Storage requires a current personal observation");
            var regular = Wizard.data("version", "8", "bank", "Lager beim Dorfschmied", "items", List.of());
            assertTrue(session.readItems());
            answer(session, peer, request(peer).special(regular));
            assertEquals(regular, session.items());
            var next = frame(0, 6, 5, 15);
            publish(peer, FIRST, next.withPlay(next.play().inventory(9L, null, null)));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 6), read(peer));
            session.tick();
            assertNull(session.items());
            assertTrue(session.readItems());
            answer(session, peer, request(peer).special(regular));
            assertNull(session.items(), "The body must match the private revision");
            assertTrue(session.readItems());
            var expired = request(peer);
            var scope = FIRST.next(false);
            send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VIEW.getCode()));
            var fresh = frame(0, 7, 0, 16);
            publish(peer, scope, expired.special(Wizard.data("version", "9", "bank", "", "items", List.of())));
            publish(peer, scope, fresh.withPlay(fresh.play().inventory(9L, null, null)));
            assertEquals(scope.control(Wire.Kind.APPLIED, 7), read(peer));
            session.tick();
            assertNull(session.items());
            assertEquals(expired.request(), session.statistics().requests());
        }
    }

    /** Release the same private stack and nearby ore to both input paths.
     * @param session connected game
     * @param peer synthetic server socket
     * @param form personal workspace
     * @param repaint display the updated stock
     * @param id carried stack
     * @param loose ground token
     * @param point location of the token
     * @throws Exception on loopback or scene setup failure
     */
    private static void supply(AccountSession session, Socket peer, AccountView form, Runnable repaint,
                               String id, String loose, Point point) throws Exception {
        var view = new Frame(11, List.of(), Map.of(loose, point), Map.of(loose, "ore", id, "bread"),
                Set.of(id), "walk", "", "", Map.of(id, 5));
        var play = new Play(null, view, 2, 1, List.of(), true, true, 2, null, null, 9L, null, null, null, null, List.of());
        publish(peer, FIRST, AccountPacket.command(0, "frame", "", "", "", "").withPlay(play));
        assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
        form.tick();
        repaint.run();
        var read = request(peer);
        assertEquals("read", Wizard.text(read.special(), "action"));
        var bread = Wizard.data("id", id, "name", "Brot", "type", "bread", "units", 5,
                "place", "Inventar", "detail", "", "warning", "CONFIRMED");
        answer(session, peer, read.special(Wizard.data("version", "9", "bank", "Lager beim Dorfschmied",
                "items", List.of(bread))));
        repaint.run();
    }

    /** Select and divide a stack without any pointer coordinates after focus loss.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-73") @Tag("JADV-82") @Tag("JADV-149")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void keyboardInventory() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            var id = UUID.randomUUID().toString();
            var loose = UUID.randomUUID().toString();
            var point = new Point(18, 15);
            supply(session, peer, form, repaint, id, loose, point);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_LOST);
            form.workspace(event);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_GAINED);
            form.workspace(event);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN);
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_TAB).repeat(false)
                    .mod((short) org.lwjgl.sdl.SDLKeycode.SDL_KMOD_CTRL);
            for (int i = 0; i < desk.getControls().size(); i++) {
                form.workspace(event);
                if (desk.focus() != null && desk.focus().action() == Tools.Action.HANDLED
                        && desk.focus().tool() == Tools.Tool.INVENTORY) break;
            }
            assertNotNull(desk.focus());
            assertEquals(Tools.Action.HANDLED, desk.focus().action());
            assertEquals(Tools.Tool.INVENTORY, desk.focus().tool());
            repaint.run();
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_T).mod((short) 0);
            form.workspace(event);
            repaint.run();
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_RETURN);
            form.workspace(event);
            var order = request(peer).special();
            assertEquals("split", Wizard.text(order, "action"));
            assertEquals(id, Wizard.text(order, "id"));
            assertEquals("9", Wizard.text(order, "version"));
            assertEquals(1, order.getFieldsOrThrow("units").getNumberValue());
        });
    }

    /** Project a personal release, click a non-weapon token and verify keyboard consent after focus loss.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-73") @Tag("JADV-82") @Tag("JADV-149")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void inventoryControls() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            var id = UUID.randomUUID().toString();
            var loose = UUID.randomUUID().toString();
            var point = new Point(18, 15);
            supply(session, peer, form, repaint, id, loose, point);
            long previous = session.statistics().requests();
            var box = desk.group(Tools.Tool.INVENTORY).body();
            int x = box.x() + box.width() * 7 / 8;
            int y = box.y() + Desk.BAR + 39;
            click(form, event, x, y);
            repaint.run();
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_LOST);
            form.workspace(event);
            repaint.run();
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_GAINED);
            form.workspace(event);
            repaint.run();
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN);
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_J).repeat(false).mod((short) 0);
            form.workspace(event);
            assertEquals(previous, session.statistics().requests());
            repaint.run();
            click(form, event, x, y);
            repaint.run();
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_MOTION);
            event.motion().x(480).y(310);
            form.workspace(event);
            event.type(org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN);
            event.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_ESCAPE).repeat(false).mod((short) 0);
            form.workspace(event);
            assertSame(desk, form.getDesk());
            assertEquals(previous, session.statistics().requests());
            repaint.run();
            var spot = desk.visit().camera().screen(point.x(), point.y(), .18);
            click(form, event, (int) spot.x(), (int) spot.y());
            var pickup = request(peer).play().intention();
            assertEquals("take", pickup.op());
            assertEquals(loose, pickup.item());
            assertEquals(point, desk.visit().actions().destination(session.world(),
                    WorldVisit.self(desk.visit().hero(), session.world()), System.nanoTime()));
        });
    }

    /** The receiver can replace an offer or a private revision between display and click.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-73") @Tag("JADV-149") void stalePiece() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var ground = UUID.randomUUID().toString();
            var inventory = UUID.randomUUID().toString();
            Play displayed = null;
            for (int step = 2; step <= 4; step++) {
                var point = new Point(step == 2 ? 18 : 19, 15);
                var frame = new Frame(10 + step, List.of(), Map.of(ground, point),
                        Map.of(ground, "shield", inventory, "sword"), Set.of(inventory), "walk", "", "");
                var release = new Play(null, frame, step, step - 1, List.of(), true, true, step, null, null,
                        step == 4 ? 10L : 9L, null, null, null, null, List.of());
                publish(peer, FIRST, AccountPacket.command(0, "frame", "", "", "", "").withPlay(release));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, step), read(peer));
                long count = session.statistics().requests();
                if (step == 3) assertFalse(session.item(Commands.action("take", ground), displayed));
                if (step == 4) assertFalse(session.item(Commands.action("equip", inventory), displayed));
                assertEquals(count, session.statistics().requests());
                session.tick();
                displayed = session.world();
            }
            assertTrue(session.item(Commands.action("equip", inventory), displayed));
            var request = request(peer);
            assertEquals(10L, request.play().inventoryRevision());
            assertEquals(inventory, request.play().intention().item());
        }
    }

    /** Revoke the current store and an outstanding read on denial even while standing still.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-82") void lostStorage() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var smith = new Actor(Game.SMITH, 15.5, 15, 0, "idle", 0, Set.of(), null, 47, 1);
            publish(peer, FIRST, frame(0, 2, 1, 11, smith));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            String item = UUID.randomUUID().toString();
            var stored = Wizard.data("id", item, "place", "Lager", "units", 5);
            var details = Wizard.data("version", "8", "bank", "Lager zugänglich", "items", List.of(stored));
            assertTrue(session.readItems());
            answer(session, peer, request(peer).special(details));
            assertEquals(details, session.items());
            assertTrue(session.readItems());
            var late = request(peer);
            assertTrue(session.manage(new ItemOrder(Commands.action("fetch", item), 8, "NONE")));
            var write = request(peer);
            answer(session, peer, new AccountPacket(write.request(), 3, "error", "", "", "", "",
                    "Lager nicht verfügbar", false, false, false, Roster.EMPTY, null, null));
            assertNull(session.items());
            answer(session, peer, late.special(details));
            assertNull(session.items());
        }
    }

    /** An unrelated tick may overtake the rendered view. A move away and back invalidates it.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-82") @Tag("JADV-149") void itemAdmission() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var changes = session.itemChanges();
            var intent = new Command("drop", UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            assertEquals(1, session.world().sequence());
            assertTrue(session.readItems());
            assertTrue(session.manage(new ItemOrder(intent, 8, "CONFIRMED")));
            var initial = request(peer);
            var write = request(peer);
            assertEquals("read", Wizard.text(initial.special(), "action"));
            assertEquals("drop", Wizard.text(write.special(), "action"));
            answer(session, peer, new AccountPacket(write.request(), 3, "error", "", "", "", "",
                    "Gebundenes Stück", false, false, false, Roster.EMPTY, null, null));
            assertEquals(changes, session.itemChanges());
            var moved = new Actor("Berta", 19, 15, 0, "idle", 0, Set.of(), null);
            publish(peer, FIRST, frame(0, 3, 2, 12, moved));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            publish(peer, FIRST, frame(0, 4, 0, 13));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
            assertFalse(session.manage(new ItemOrder(intent, 8, "CONFIRMED")));
            assertFalse(session.readItems());
            session.tick();
            assertTrue(session.itemChanges() > changes);
            assertTrue(session.readItems(), "A read at the former position cannot block this one");
            var current = request(peer);
            var regular = Wizard.data("version", "8", "bank", "Lager beim Dorfschmied", "items", List.of());
            answer(session, peer, initial.special(regular));
            assertNull(session.items());
            answer(session, peer, current.special(regular));
            assertEquals(regular, session.items());
        }
    }

    /** Drop delayed details at the same revision and read a changed effect while stationary.
     * @throws Exception on loopback or scene setup failure
     */
    @Test @Tag("JADV-80") @Tag("JADV-83")
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void timedDetails() throws Exception {
        inWorld(null, (session, peer, form, event, repaint) -> {
            var desk = form.getDesk();
            desk.getTools().show(Tools.Tool.EFFECTS);
            desk.getTools().show(Tools.Tool.STATS);
            var view = session.world();
            var items = desk.visit().items();
            var actor = WorldVisit.self(BERTA, view);
            var camera = desk.visit().camera();
            long now = System.nanoTime();
            items.update(desk.getTools(), view, actor, camera, now);
            var read = request(peer);
            var active = Wizard.data("version", "8", "bank", "", "items", List.of(),
                    "strength", "Kraft 12", "effects", "Heilung ×2 · 1 s");
            answer(session, peer, read.special(active));
            assertTrue(items.update(desk.getTools(), view, actor, camera, now + 1));
            assertEquals(active, session.recentItems(now + 1));
            assertEquals(read.request(), session.statistics().requests());
            items.update(desk.getTools(), view, actor, camera, now + 1_000_000_000L);
            var next = request(peer);
            assertEquals("read", Wizard.text(next.special(), "action"));
            assertNull(session.recentItems(now + 2_000_000_000L));
            assertNull(session.items(), "Closing the timed tool must not restore expired details");
            var expired = Wizard.data("version", "8", "bank", "", "items", List.of(),
                    "strength", "Kraft 10", "effects", "");
            answer(session, peer, next.special(expired));
            assertTrue(items.update(desk.getTools(), view, actor, camera, now + 1_000_000_001L));
            assertEquals(expired, session.recentItems(now + 1_000_000_001L));
            assertEquals(next.request(), session.statistics().requests());
        });
    }

    /** Save one learned outfit, then reconcile an apply without reading a second owner's preset.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-78") void trainer() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var trainer = new Actor(Game.FARMER, 18.5, 16, 0, "idle", 0, Set.of(), null, 47, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11, trainer));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            var save = new OutfitSelection("Arkanist", 8, true);
            assertFalse(session.outfit(save));
            assertTrue(session.readItems());
            var details = Wizard.data("version", "8", "bank", "", "items", List.of(), "sets", "Arkanist", "saved", "");
            answer(session, peer, request(peer).special(details));
            assertTrue(session.readItems());
            var delayed = request(peer);
            var borrowed = new Actor(Game.FARMER, 18.5, 16, 0, "idle", 0, Set.of(), null, 0, 0, 47);
            publish(peer, FIRST, frame(0, 3, 0, 12, borrowed));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            assertNull(session.items());
            session.tick();
            answer(session, peer, delayed.special(details));
            assertFalse(session.outfit(save));
            publish(peer, FIRST, frame(0, 4, 0, 13, trainer));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
            session.tick();
            assertTrue(session.readItems());
            answer(session, peer, request(peer).special(details));
            assertFalse(session.outfit(new OutfitSelection("Arkanist", 7, false)));
            assertFalse(session.outfit(new OutfitSelection("Frostmagier", 8, false)));
            assertTrue(session.outfit(save));
            assertTrue(session.saving());
            assertFalse(session.outfit(save));
            var write = request(peer);
            assertEquals("gearSave", Wizard.text(write.special(), "action"));
            assertEquals("8", Wizard.text(write.special(), "version"));
            answer(session, peer, write.special(Wizard.data("message", "Satz gespeichert")));
            assertFalse(session.saving());
            assertEquals("Satz gespeichert.", session.status());
            assertTrue(session.outfit(new OutfitSelection("Arkanist", 8, false)));
            var apply = request(peer);
            assertEquals("gearApply", Wizard.text(apply.special(), "action"));
            assertEquals("Arkanist", Wizard.text(apply.special(), "path"));
            String key = Wizard.text(apply.special(), "key");
            assertEquals(key, session.uncertain().requestId());
            answer(session, peer, apply.special(Wizard.data("message", "Satz angelegt")));
            var query = request(peer);
            assertEquals(key, query.play().query());
            var receipt = new InventoryResult(key, "gearApply", key, 9, 1, "",
                    Map.of(UUID.randomUUID().toString(), true));
            answer(session, peer, AccountPacket.command(query.request(), "outcome", "", "", "", "")
                    .withPlay(Play.request(null, 0).inventory(null, null, receipt)));
            assertEquals(receipt, session.receipt());
            assertNull(session.items());
            assertNull(session.uncertain());
        }
    }

    /** Verify each exact conditional operation. A receipt without a picture prompts one correction.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-72") @Tag("JADV-82") void managedItems() throws Exception {
        for (var verb : List.of("store", "fetch", "drop", "destroy")) {
            try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
                visit(session, peer);
                var consent = switch (verb) {
                    case "drop" -> "CONFIRMED";
                    case "destroy" -> "VALUABLE";
                    default -> "NONE";
                };
                String item = UUID.randomUUID().toString();
                String key = UUID.randomUUID().toString();
                var command = new Command(verb, key, item, 0, 0);
                assertFalse(session.play(command));
                assertFalse(session.manage(new ItemOrder(command, 7, consent)));
                assertFalse(session.manage(new ItemOrder(command, 8, "NONE".equals(consent) ? "CONFIRMED" : "NONE")));
                assertFalse(session.manage(new ItemOrder(new Command("toggle", key, item, 0, 0), 8, "NONE")));
                assertFalse(session.manage(new ItemOrder(new Command(verb, "bad", item, 0, 0), 8, consent)));
                assertTrue(session.manage(new ItemOrder(command, 8, consent)));
                assertFalse(session.play(new Command("equip", "second", item, 0, 0)));
                var write = request(peer);
                assertEquals("belongings", write.operation());
                assertNull(write.play());
                assertEquals(Wizard.data("action", verb, "request", key, "version", "8", "id", item, "units", 1,
                        "target", "", "consent", consent), write.special());
                answer(session, peer, write.special(Wizard.data("message", "Bestätigt", "version", "9")));
                assertNull(session.items());
                assertNull(session.receipt());
                assertTrue(session.pending(command));
                session.forgetItems();
                var query = request(peer);
                assertEquals("frame", query.operation());
                assertEquals(Play.request(null, 0).inventory(null, key, null), query.play());
                var receipt = new InventoryResult(key, verb, item, 9, 1, "",
                        "fetch".equals(verb) ? Map.of(item, false) : Map.of());
                answer(session, peer, AccountPacket.command(query.request(), "outcome", "", "", "", "")
                        .withPlay(Play.request(null, 0).inventory(null, null, receipt)));
                assertEquals(receipt, session.receipt());
                assertFalse(session.pending(command));
                assertEquals(8, session.world().inventoryRevision());
                assertFalse(session.manage(new ItemOrder(command, 8, consent)));
                var correction = request(peer);
                assertEquals("frame", correction.operation());
                assertEquals(Play.request(null, 0), correction.play());
                var corrected = frame(correction.request(), 2, 0, 12);
                publish(peer, FIRST, corrected.withPlay(corrected.play().inventory(10L, null, null)));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
                session.tick();
                assertEquals(10, session.world().inventoryRevision());
                assertTrue(session.world().frame().inventory().isEmpty());
                assertNull(session.world().result());
                assertEquals(receipt, session.receipt());
                assertEquals(correction.request(), session.statistics().requests());
            }
        }
    }

    /** Admission failures and correlated competition feedback are definitive. Ignore untrusted diagnostics.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-82") void inventoryRefusals() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            String item = UUID.randomUUID().toString();
            var store = new Command("store", UUID.randomUUID().toString(), item, 0, 0);
            assertTrue(session.manage(new ItemOrder(store, 8, "NONE")));
            var write = request(peer);
            answer(session, peer, new AccountPacket(write.request(), 3, "error", "", "", "", "",
                    "Lager nicht verfügbar", false, false, false, Roster.EMPTY, null, null));
            assertNull(session.uncertain());
            assertEquals("Lager nicht verfügbar.", session.rejection());
            assertEquals(write.request(), session.statistics().requests());
            assertTrue(session.manage(new ItemOrder(store, 8, "NONE")));
            var repeated = request(peer);
            answer(session, peer, new AccountPacket(repeated.request(), 3, "error", "", "", "", "",
                    "Vorgangs-ID bereits anders verwendet.", false, false, false, Roster.EMPTY, null, null));
            assertNull(session.uncertain());
            assertNull(session.receipt());
            assertEquals("Vorgangs-ID bereits anders verwendet.", session.rejection());
            assertEquals(repeated.request(), session.statistics().requests());
            assertTrue(session.play(new Command("take", "too-late", item, 0, 0)));
            var take = request(peer);
            publish(peer, FIRST, frame(take.request(), 2, 1, 11));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            var feedback = new Frame(12, List.of(), Map.of(), Map.of(), Set.of(), "walk",
                    "Bereits aufgenommen oder außer Sicht", "too-late");
            publish(peer, FIRST, AccountPacket.command(0, "frame", "", "", "", "").withPlay(
                    new Play(null, feedback, 3, 2, List.of(), false, false, 3, null, null,
                            8L, null, null, null, null, List.of())));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            session.tick();
            assertNull(session.uncertain());
            assertEquals("Bereits aufgenommen oder außer Sicht.", session.rejection());
            assertEquals(take.request(), session.statistics().requests());
            assertTrue(session.readItems());
            answer(session, peer, new AccountPacket(request(peer).request(), 3, "error", "", "", "", "",
                    "Geheim-Test12", false, false, false, Roster.EMPTY, null, null));
            assertFalse(session.status().contains("Geheim"));
            assertEquals("Besitz nicht verfügbar. Bitte erneut versuchen.", session.rejection());
        }
    }

    /** A buyback whose lease ended in transit offers neither a row nor a confirmation.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-112") void expiredBuyback() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var smith = new Actor(Game.SMITH, 6, 6, 0, "idle", 0, Set.of(), null, 47, 1);
            publish(peer, FIRST, frame(0, 2, 1, 11, smith));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            var load = Wizard.data("action", "market", "mode", "menu");
            var item = "back/" + UUID.randomUUID();
            var offers = Wizard.data("state", "menu", "message", "Saldo", "validFor", 1,
                    "offers", List.of(Wizard.data("id", item, "label", "Rückkauf · Dolch")));
            var cart = Wizard.data("action", "market", "mode", "preview", "cart",
                    List.of(Wizard.data("id", item, "count", 1)));
            assertTrue(session.trade(load));
            var request = request(peer);
            Thread.sleep(Duration.ofMillis(2));
            answer(session, peer, request.special(offers));
            assertNull(session.merchant());
            assertFalse(session.trade(cart));

            assertTrue(session.trade(load));
            answer(session, peer, request(peer).special(offers.toBuilder()
                    .putAllFields(Wizard.data("validFor", 30000).getFieldsMap()).build()));
            assertNotNull(session.merchant());
            assertTrue(session.trade(cart));
            var preview = request(peer);
            String key = UUID.randomUUID().toString();
            Thread.sleep(Duration.ofMillis(2));
            answer(session, peer, preview.special(Wizard.data("state", "preview", "key", key, "validFor", 1,
                    "message", "Rückkauf · Dolch")));
            assertNull(session.cartQuote());
            assertFalse(session.trade(Wizard.data("action", "market", "mode", "confirm", "key", key)));
        }
    }

    /** Tie forge approval to the exact unit, recover an uncertain job without resending the mutation.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-114") @Tag("JADV-115") void workshopReceipt() throws Exception {
        try (var listener=listener(); var session=new AccountSession(home)) {
            var counter=new Actor(Game.SMITH,6,6,0,"idle",0,Set.of(),null,47,1);
            var station=UUID.randomUUID().toString();
            try (var peer=login(listener,session)) {
                visit(session,peer);
                publish(peer,FIRST,frame(0,2,1,11,counter));
                assertEquals(FIRST.control(Wire.Kind.APPLIED,2),read(peer));
                session.tick();
                assertTrue(session.workshop(Wizard.data("mode","menu")));
                var menu=request(peer);
                answer(session,peer,menu.special(workshopReply(menu.special(),Wizard.data("message","Schmiede",
                        "station",station,"trained",true,"studied",true,"busy",false,"targets",List.of(),
                        "forgeHistory",List.of(),"jobHistory",List.of()))));
                assertNotNull(session.workshop().menu());
                assertTrue(session.workshop(Wizard.data("mode","preview","recipe","white","item","","total",2,"station",station)));
                var preview=request(peer);
                String key=Wizard.text(preview.special(),"key");
                answer(session,peer,preview.special(workshopReply(preview.special(),
                        Wizard.data("message","Einheit eins","revision","11"))));
                var approve=Wizard.data("action","workshop","mode","start","key",key,"unit",1);
                assertFalse(session.workshop(Wizard.data("action","workshop","mode","start","key",key,"unit",2)));
                assertTrue(session.workshop(approve));
                var start=request(peer);
                assertEquals("11",Wizard.text(start.special(),"revision"));
                answer(session,peer,start.special(workshopReply(start.special(),Wizard.data("message","Läuft","running",true))));
                assertTrue(session.workshop().working());
                session.leave();
                assertEquals(WORLD,session.page());
                assertTrue(session.status().contains("Laufende Arbeit"));
                assertTrue(session.workshop(Wizard.data("mode","cancel")));
                var denied=request(peer);
                answer(session,peer,new AccountPacket(denied.request(),3,"error","","","","",
                        "Abbruch abgelehnt",false,false,false,Roster.EMPTY,null,null));
                assertTrue(session.workshop().working());
                assertNull(session.workshop().receipt());
                assertTrue(session.workshop().status().contains("Auftrag läuft weiter"));
                assertTrue(session.workshop(Wizard.data("mode","cancel")));
                var cancel=request(peer);
                assertEquals(1,Wizard.index(cancel.special(),"unit"));
                assertEquals(key,Wizard.text(cancel.special(),"key"));
                var wrong=cancel.special().toBuilder().putAllFields(Wizard.data("unit",2).getFieldsMap()).build();
                answer(session,peer,cancel.special(workshopReply(wrong,Wizard.data("message","Abgebrochen"))));
                assertNotNull(session.workshop().receipt());
                assertTrue(session.workshop(Wizard.data("mode","receipt")));
                var lookup=request(peer);
                assertEquals("receipt",Wizard.text(lookup.special(),"mode"));
                assertEquals(key,Wizard.text(lookup.special(),"key"));
                assertEquals(1,Wizard.index(lookup.special(),"unit"));
                assertEquals("white",Wizard.text(lookup.special(),"recipe"));
                answer(session,peer,lookup.special(workshopReply(lookup.special(),Wizard.data("message","Ungebucht","state","absent"))));
                assertNull(session.workshop().receipt());
                assertTrue(session.workshop().working());
                assertTrue(session.workshop(Wizard.data("mode","cancel")));
                var rest=request(peer);
                assertEquals(1,Wizard.index(rest.special(),"unit"));
                answer(session,peer,rest.special(workshopReply(rest.special(),Wizard.data("message","Abgebrochen"))));
                assertFalse(session.workshop().working());
            }
        }
    }

    /** Put the original correlation fields next to a verified workshop result.
     * @param request original sent payload
     * @param answer approved result
     * @return complete specialised reply
     */
    private static Struct workshopReply(Struct request,Struct answer) {
        return request.toBuilder().putAllFields(answer.getFieldsMap()).build();
    }

    /** A pending exclusive find retains its own claim identity and remains separate from collected quest stock.
     * @throws Exception on loopback or protocol failure */
    @Test @Tag("JADV-191") void personalQuestPieces() throws Exception {
        try (var listener=listener();var session=new AccountSession(home);var peer=login(listener,session)) {
            visit(session,peer);
            String run=UUID.randomUUID().toString();
            var chapter=Wizard.data("run",run,"story","soup","phase","active","label","Hasenohren 8/10 · 2 offen");
            var ears=Wizard.data("run",run,"objective","ears","name","Hasenohr","units",8,"required",10);
            var other=ears.toBuilder().putAllFields(Wizard.data("objective","other","units",1).getFieldsMap()).build();
            var book=journal(0,chapter).toBuilder().putAllFields(Wizard.data("questItems",List.of(ears,other)).getFieldsMap()).build();
            var readBook=Wizard.data("action","journal","page",0);
            assertTrue(session.story(readBook));
            answer(session,peer,request(peer).special(book));
            assertEquals(List.of(ears,other),Wizard.rows(session.story().book(),"questItems"));

            String piece=UUID.randomUUID().toString(), collectKey=UUID.randomUUID().toString();
            var find=Wizard.data("key",piece,"name","2 × Hasenohr","quest",true,"quantity",2);
            var claims=session.rewards(0,true,true);
            answer(session,peer,request(peer).special(rewards("","",List.of(find),false)));
            assertEquals(List.of(find),Wizard.rows(claims.view(),"items"));
            var collect=Wizard.data("action","collect","request",collectKey,"item",piece);
            assertTrue(session.chooseReward(collect));
            var sent=request(peer);
            assertEquals(collect,sent.special());
            answer(session,peer,sent.special(rewards(collectKey,piece,List.of(),true)));
            assertEquals("Abholung bestätigt.",claims.notice());
            assertTrue(Wizard.rows(claims.view(),"items").isEmpty());
            var updated=ears.toBuilder().putAllFields(Wizard.data("units",10).getFieldsMap()).build();
            assertTrue(session.story(readBook));
            answer(session,peer,request(peer).special(book.toBuilder()
                    .putAllFields(Wizard.data("questItems",List.of(updated,other)).getFieldsMap()).build()));
            assertEquals(List.of(updated,other),Wizard.rows(session.story().book(),"questItems"));
        }
    }

    /** The native journal sends an explicit personal pin and renders the confirmed chapter on later pages.
     * @throws Exception on loopback or protocol failure */
    @Test @Tag("JADV-191") void savedQuestPin() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            String run = UUID.randomUUID().toString();
            var chapter = Wizard.data("run", run, "story", "soup", "phase", "active", "pinned", false,
                    "label", "Hasenohren 8/10 · 2 offen", "pinLabel", "Hasenohren 8/10");
            var read = Wizard.data("action", "journal", "page", 0);
            assertTrue(session.story(read));
            answer(session, peer, request(peer).special(journal(0, chapter)));
            var story = session.story();
            var form = new StoryPanel(session, Tools.Tool.JOURNAL);
            assertTrue(form.update());
            assertFalse(story.pinned(run));
            assertFalse(session.story(Wizard.data("action", "journal", "mode", "pin", "page", 0,
                    "key", UUID.randomUUID().toString(), "pinned", true)));
            form.activate(new ScrollableToolForm.Control("pin", run, null));
            var pin = request(peer);
            assertEquals(Wizard.data("action", "journal", "mode", "pin", "page", 0, "key", run, "pinned", true),
                    pin.special());
            assertFalse(story.pinned(run));
            var pinned = chapter.toBuilder().putAllFields(Wizard.data("pinned", true).getFieldsMap()).build();
            answer(session, peer, pin.special(journal(0, pinned)));
            assertTrue(story.pinned(run));

            assertTrue(session.story(Wizard.data("action", "journal", "page", 1)));
            var ready = pinned.toBuilder().putAllFields(Wizard.data("phase", "ready", "label", "Hasenohren 10/10",
                    "pinLabel", "Hasenohren 10/10 · Zum Koch zurück").getFieldsMap()).build();
            answer(session, peer, request(peer).special(journal(1, ready)));
            assertTrue(story.pinned(run));
            assertEquals("Hasenohren 10/10 · Zum Koch zurück", Wizard.text(Wizard.rows(story.book(), "chapters").getFirst(), "pinLabel"));
            form.update();
            form.activate(new ScrollableToolForm.Control("pin", run, null));
            var unpin = request(peer);
            assertEquals(Wizard.data("action", "journal", "mode", "pin", "page", 1, "key", run, "pinned", false),
                    unpin.special());
            var closed = ready.toBuilder().removeFields("pinned").removeFields("pinLabel")
                    .putAllFields(Wizard.data("phase", "closed").getFieldsMap()).build();
            answer(session, peer, unpin.special(journal(1, closed)));
            assertFalse(story.pinned(run));
            assertFalse(session.story(unpin.special()));
        }
    }

    /** A journal-only abandonment requires a bound confirmation with a matching read-back.
     * @throws Exception on loopback or protocol failure */
    @Test @Tag("JADV-178") void confirmedAbandonment() throws Exception {
        try (var listener=listener();var session=new AccountSession(home);var peer=login(listener,session)) {
            visit(session,peer);
            String run=UUID.randomUUID().toString(), changedRun=UUID.randomUUID().toString(), key=UUID.randomUUID().toString();
            var chapter=Wizard.data("run",run,"story","soup","phase","ready","label","Hasenohren 10/10","abandon",true);
            var readBook=Wizard.data("action","journal","page",0);
            assertTrue(session.story(readBook));
            answer(session,peer,request(peer).special(journal(0,chapter)));
            var approve=Wizard.data("action","quest","mode","confirm","run",run,"key",key);
            assertFalse(session.story(approve));
            var proposed=Wizard.data("action","quest","mode","preview","run",run);
            assertTrue(session.story(proposed));
            var request=request(peer);
            assertEquals(proposed,request.special());
            answer(session,peer,request.special(Wizard.data("state","preview","key",key,"run",run,"runRevision","3",
                    "validFor",20_000,"status","READY","message","Auftrag abbrechen?")));
            assertFalse(session.story(approve.toBuilder().putAllFields(Wizard.data("run",changedRun).getFieldsMap()).build()));
            assertTrue(session.story(approve));
            var confirmation=request(peer);
            assertEquals(approve,confirmation.special());
            var receipt=Wizard.data("action","quest","mode","receipt","run",run,"key",key);
            var story=session.story();
            assertEquals(receipt,story.receipt());
            var result=Wizard.data("state","done","key",key,"run",run,"runRevision","4","status","ABANDONED",
                    "message","Auftrag abgebrochen.");
            answer(session,peer,confirmation.special(result.toBuilder().putAllFields(Wizard.data("run",changedRun).getFieldsMap()).build()));
            assertEquals(receipt,story.receipt());
            assertFalse(session.story(approve));
            assertTrue(session.story(receipt));
            var reread=request(peer);
            assertEquals(receipt,reread.special());
            answer(session,peer,reread.special(result));
            assertNull(story.receipt());
            assertNull(story.abandonment());
            assertEquals("Auftrag abgebrochen.",story.journalStatus());
        }
    }

    /** @param reference current personal interaction reference @param role released settlement service
     * @return an identified contact one metre from the character */
    private static Actor settlementService(long reference,Actor.ServiceRole role) {
        return new Actor(role==Actor.ServiceRole.COOK?"Köchin":"Händler",18,15,0,"idle",0,Set.of(),null,
                reference,1,reference,null,"",Map.of(),Map.of(),null,null,0,null,role,null);
    }

    /** Authoring keeps an exact cook selection and recovers only the original decision.
     * @throws Exception on loopback or protocol failure */
    @Test @Tag("JADV-178") void authoredCookContact() throws Exception {
        try (var listener=listener();var session=new AccountSession(home);var peer=login(listener,session)) {
            visit(session,peer);
            var contact=settlementService(47,Actor.ServiceRole.COOK).withQuestHint(Actor.QuestHint.OFFER);
            var other=settlementService(53,Actor.ServiceRole.COOK);
            publish(peer,FIRST,frame(0,2,1,11,contact,other));
            assertEquals(FIRST.control(Wire.Kind.APPLIED,2),read(peer));
            session.tick();

            String quest=UUID.randomUUID().toString(), menu=UUID.randomUUID().toString(), quote=UUID.randomUUID().toString();
            var open=Wizard.data("action","cook","mode","menu","reference","47");
            var offers=Wizard.data("state","menu","key",menu,"message","Zehn Ohren für die Suppe",
                    "greeting","Guten Morgen", "quest",quest,"status","OFFER","validFor",30000,
                    "rows",List.of(Wizard.data("id","accept","label","Annehmen")));
            assertTrue(session.story(open));
            var opened=request(peer);
            assertEquals(open,opened.special());
            answer(session,peer,opened.special(offers));
            var story=session.story();
            var preview=story.offerCommand("preview",menu,"accept");
            assertFalse(session.story(preview.toBuilder().putAllFields(Wizard.data("reference","53").getFieldsMap()).build()));
            assertTrue(session.story(preview));
            var chosen=request(peer);
            assertEquals(preview,chosen.special());
            answer(session,peer,chosen.special(Wizard.data("state","preview","key",quote,"message","Annehmen bestätigen",
                    "greeting","Guten Morgen","quest",quest,"status","OFFER","id","accept","replaces",menu,"validFor",30000)));
            var confirm=story.offerCommand("confirm",quote,null);
            assertTrue(session.story(confirm));
            var accepted=request(peer);
            assertEquals(confirm,accepted.special());
            assertEquals(Wizard.data("action","cook","mode","receipt","key",quote),story.receipt());
            answer(session,peer,accepted.special(Wizard.data("state","done","key",quote,"message","Auftrag angenommen.")));
            assertNull(story.receipt());
            assertEquals("Auftrag angenommen.",story.dialogueStatus());
        }
    }

    /** A priced authored menu keeps the observed counter and protects the displayed comparison.
     * @throws Exception on loopback or protocol failure */
    @Test @Tag("JADV-177") void authoredMerchantContact() throws Exception {
        try (var listener=listener();var session=new AccountSession(home);var peer=login(listener,session)) {
            visit(session,peer);
            var merchant=settlementService(47,Actor.ServiceRole.MERCHANT);
            publish(peer,FIRST,frame(0,2,1,11,merchant));
            assertEquals(FIRST.control(Wire.Kind.APPLIED,2),read(peer));
            session.tick();
            var menu=Wizard.data("action","market","mode","menu","reference","47");
            var good=Wizard.data("id","shortsword","label","Kurzschwert","itemLevel",2,"minimumLevel",2,
                    "usable",false,"reason","Benötigt Stufe 2");
            assertTrue(session.trade(menu));
            var offered=request(peer);
            assertEquals(menu,offered.special());
            answer(session,peer,offered.special(Wizard.data("state","menu","message","Saldo","offers",List.of(good))));
            assertEquals("Itemlevel 2 · Mindeststufe 2 · Benötigt Stufe 2",CartPanel.suitability(good).text());
            assertNotNull(CartPanel.suitability(good).ink());
            var preview=Wizard.data("action","market","mode","preview","cart",List.of(Wizard.data("id","shortsword","count",1)));
            assertFalse(session.trade(preview.toBuilder().putAllFields(Wizard.data("reference","52").getFieldsMap()).build()));
            assertTrue(session.trade(preview));
            var priced=request(peer);
            assertEquals("47",Wizard.text(priced.special(),"reference"));
            String quote=UUID.randomUUID().toString();
            answer(session,peer,priced.special(Wizard.data("state","preview","key",quote,"message","Benötigt Stufe 2")));
            assertNotNull(session.cartQuote());
            publish(peer,FIRST,frame(0,3,0,12,settlementService(52,Actor.ServiceRole.MERCHANT)));
            assertEquals(FIRST.control(Wire.Kind.APPLIED,3),read(peer));
            session.tick();
            assertFalse(session.trade(Wizard.data("action","market","mode","confirm","key",quote)));
            assertNull(session.cartQuote());
        }
    }

    /** Cancel a delayed preview and invalidate a contact lost between game ticks.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-119") void storyContact() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var farmer = new Actor(Game.FARMER, 18, 15, 0, "idle", 0, Set.of(), null, 47, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11, farmer));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            String menu = UUID.randomUUID().toString(), quote = UUID.randomUUID().toString();
            var open = Wizard.data("action", "farmer", "mode", "menu");
            var choices = Wizard.data("state", "menu", "message", "Beim Bauern", "key", menu, "validFor", 30000,
                    "rows", List.of(Wizard.data("id", "accept", "label", "Auftrag annehmen")));
            var preview = Wizard.data("action", "farmer", "mode", "preview", "id", "accept", "key", menu);
            var terms = Wizard.data("state", "preview", "message", "Verbindliche Wahl", "key", quote,
                    "replaces", menu, "id", "accept", "validFor", 29000);
            var approve = Wizard.data("action", "farmer", "mode", "confirm", "key", quote);
            assertTrue(session.story(open));
            answer(session, peer, request(peer).special(choices));
            assertTrue(session.story(preview));
            var pending = request(peer);
            session.story().dismiss();
            answer(session, peer, pending.special(terms));
            assertNull(session.story().offer());
            assertFalse(session.story(approve));

            assertTrue(session.story(open));
            answer(session, peer, request(peer).special(choices));
            assertTrue(session.story(preview));
            answer(session, peer, request(peer).special(terms));
            assertEquals(terms, session.story().offer());
            publish(peer, FIRST, frame(0, 3, 0, 12));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            publish(peer, FIRST, frame(0, 4, 3, 13, farmer));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
            assertNull(session.story().offer());
            long last = session.statistics().requests();
            assertFalse(session.story(approve));
            assertEquals(last, session.statistics().requests());
            session.tick();
            assertTrue(session.story(open));
            answer(session, peer, request(peer).special(choices));
            assertTrue(session.story(preview));
            answer(session, peer, request(peer).special(terms));
            assertTrue(session.story(approve));
            var accepted = request(peer);
            assertEquals(approve, accepted.special());
            answer(session, peer, accepted.special(Wizard.data("state", "done", "key", menu, "message", "Falscher Beleg")));
            assertNotNull(session.story().receipt());
            assertFalse(session.story(approve));
            var lookup = Wizard.data("action", "farmer", "mode", "receipt", "key", quote);
            assertTrue(session.story(lookup));
            var read = request(peer);
            assertEquals(lookup, read.special());
            answer(session, peer, read.special(Wizard.data("state", "done", "key", quote, "message", "Bestätigt")));
            assertNull(session.story().receipt());
            assertEquals("Bestätigt", session.story().dialogueStatus());
        }
    }

    /** Keep active pins across pages but invalidate stale revisions and private data after reconnect.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-121") @Tag("JADV-123") void journalRevision() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            String run = UUID.randomUUID().toString(), order = UUID.randomUUID().toString();
            var original = Wizard.data("run", run, "story", "eicheln", "phase", "acorns", "label", "Eicheln 0/3",
                    "coins", 20, "revision", "1");
            var old = Wizard.data("action", "delivery", "mode", "deliver", "run", run, "story", "eicheln",
                    "key", order, "revision", "1");
            var current = old.toBuilder().putAllFields(Wizard.data("revision", "2").getFieldsMap()).build();
            var receipt = current.toBuilder().putAllFields(Wizard.data("action", "deliveryReceipt").getFieldsMap()).build();
            try (var peer = login(listener, session)) {
                visit(session, peer);
                var farmer = new Actor(Game.FARMER, 18, 15, 0, "idle", 0, Set.of(), null, 47, 0);
                publish(peer, FIRST, frame(0, 2, 1, 11, farmer));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
                session.tick();
                assertTrue(session.story(Wizard.data("action", "journal", "page", 0)));
                answer(session, peer, request(peer).special(journal(0, original)));
                session.story().pin(run);
                assertTrue(session.story().pinned(run));
                assertTrue(session.story(Wizard.data("action", "journal", "page", 1)));
                var revised = original.toBuilder().putAllFields(Wizard.data("revision", "2", "label", "Eicheln 2/3").getFieldsMap()).build();
                answer(session, peer, request(peer).special(journal(1, revised)));
                assertEquals(1, Wizard.index(session.story().book(), "page"));
                assertTrue(session.story().pinned(run));
                assertFalse(session.story(old));
                assertTrue(session.story(current));
                assertEquals(current, request(peer).special());
            }
            await(session, RECOVERING);
            assertNull(session.story());
            session.tick();
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, true));
                assertEquals("resume", request(peer).operation());
                send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                publish(peer, FIRST, account(2, "zweiter", false).withRoster(characters(BERTA.id(), BERTA)));
                await(session, WORLD);
                var initial = request(peer);
                publish(peer, FIRST, frame(initial.request(), 1, 0, 17));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 1), read(peer));
                session.tick();
                assertNull(session.story().book());
                assertFalse(session.story().pinned(run));
                assertEquals(receipt, session.story().receipt());
                assertFalse(session.story(current));
                assertTrue(session.story(receipt));
                var originalRead = request(peer);
                assertEquals(receipt, originalRead.special());
                answer(session, peer, originalRead.special(Wizard.data("state", "done", "key", order, "message", "Abgegeben · 2")));
                assertNull(session.story().receipt());
                assertEquals("Abgegeben · 2", session.story().journalStatus());
            }
        }
    }

    /** A late journal response cannot show another character's task, pin or warrant.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-123") void journalCharacterChange() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            String run = UUID.randomUUID().toString();
            String warrant = UUID.randomUUID().toString();
            var chapter = Wizard.data("run", run, "story", "eicheln", "phase", "acorns", "label", "Bertas Eicheln",
                    "coins", 20, "revision", "1", "pinned", true);
            var book = journal(0, chapter).toBuilder().putAllFields(Wizard.data("warrants",
                    List.of(Wizard.data("id", warrant, "label", "Persönlicher Vorfall"))).getFieldsMap()).build();
            var read = Wizard.data("action", "journal", "page", 0);
            assertTrue(session.story(read));
            answer(session, peer, request(peer).special(book));
            assertTrue(session.story().pinned(run));
            assertTrue(session.story(read));
            var late = request(peer);
            session.leave();
            assertNull(session.story());
            var next = FIRST.next(true);
            long leave = command(peer, "leave", Roster.EMPTY);
            send(peer, next.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            publish(peer, FIRST, late.special(book));
            publish(peer, next, AccountPacket.command(late.request(), "error", "", "", "", ""));
            var alternate = new Hero(ANJA.id(), ANJA.name(), ANJA.race(), "mage");
            publish(peer, next, AccountPacket.command(leave, "roster", "", "", "", "")
                    .withRoster(characters(BERTA.id(), BERTA, alternate)));
            await(session, ROSTER);
            session.select(alternate.id());
            var choice = Roster.command("", "", alternate.id());
            long selection = command(peer, "select", choice);
            var selected = characters(alternate.id(), BERTA, alternate);
            publish(peer, next, AccountPacket.command(selection, "roster", "", "", "", "").withRoster(selected));
            await(session, ROSTER);
            session.join("");
            long enter = command(peer, "enter", choice);
            var newVisit = next.next(true);
            send(peer, newVisit.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            publish(peer, newVisit, AccountPacket.command(enter, "roster", "", "", "", "").withRoster(selected));
            await(session, WORLD);
            var initial = request(peer);
            publish(peer, newVisit, frameFor(alternate, initial.request(), 1, 0, 20));
            assertEquals(newVisit.control(Wire.Kind.APPLIED, 1), read(peer));
            session.tick();
            assertNotNull(session.story());
            assertNull(session.story().book());
            assertFalse(session.story().pinned(run));
            assertFalse(session.story(Wizard.data("action", "mediate", "mode", "coins", "id", warrant)));
        }
    }

    /** Make a filtered synthetic page with one current chapter.
     * @param page requested zero-based page
     * @param chapter active visiting character's chapter
     * @return owner-only journal reply
     */
    private static Struct journal(int page, Struct chapter) {
        return Wizard.data("chapters", List.of(chapter), "daily", "no", "factions", "dorf · Ruf 0",
                "warrants", List.of(), "page", page, "more", page == 0);
    }

    /** Repricing leaves a new explicit confirmation; lost payment only retains its original read key.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-111") @Tag("JADV-142") void recoveredCart() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            String first = UUID.randomUUID().toString();
            String second = UUID.randomUUID().toString();
            var counter = new Actor(Game.SMITH, 6, 6, 0, "idle", 0, Set.of(), null, 47, 1);
            var menu = Wizard.data("action", "market", "mode", "menu");
            var list = Wizard.data("state", "menu", "message", "Saldo", "offers",
                    List.of(Wizard.data("id", "bread", "label", "Brot · 0 Kupfer")));
            var line = Wizard.data("id", "bread", "count", 1);
            var preview = Wizard.data("action", "market", "mode", "preview", "cart", List.of(line));
            var confirm = Wizard.data("action", "market", "mode", "confirm", "key", first);
            var confirmChanged = Wizard.data("action", "market", "mode", "confirm", "key", second);
            var lookup = Wizard.data("action", "market", "mode", "receipt", "key", second);
            try (var peer = login(listener, session)) {
                visit(session, peer);
                publish(peer, FIRST, frame(0, 2, 1, 11, counter));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
                session.tick();
                assertTrue(session.trade(menu));
                var request = request(peer);
                assertEquals(menu, request.special());
                answer(session, peer, request.special(list));
                assertTrue(session.trade(preview));
                replyQuote(session, peer, first);
                session.editCart();
                assertNull(session.cartQuote());
                assertFalse(session.trade(confirm));
                assertTrue(session.trade(preview));
                replyQuote(session, peer, first);
                assertTrue(session.trade(confirm));
                var booking = request(peer);
                assertEquals(confirm, booking.special());
                answer(session, peer, booking.special(Wizard.data("state", "preview", "key", second,
                        "message", "Geändert · Brot · 1 Kupfer", "replaces", first)));
                assertFalse(session.tradeReceipts().present());
                assertFalse(session.trade(confirm));
                assertEquals(second, Wizard.text(session.cartQuote(), "key"));
                assertTrue(session.trade(confirmChanged));
                assertEquals(confirmChanged, request(peer).special());
            }
            await(session, RECOVERING);
            session.tick();
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, true));
                assertEquals("resume", request(peer).operation());
                send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                publish(peer, FIRST, account(2, "zweiter", false).withRoster(characters(BERTA.id(), BERTA)));
                await(session, WORLD);
                var initial = request(peer);
                publish(peer, FIRST, frame(initial.request(), 1, 0, 40));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 1), read(peer));
                session.tick();
                assertNull(session.merchant());
                assertFalse(session.trade(confirmChanged));
                assertTrue(session.trade(lookup));
                var original = request(peer);
                assertEquals(lookup, original.special());
                answer(session, peer, original.special(Wizard.data("state", "paid", "key", first,
                        "message", "Falscher Beleg")));
                assertTrue(session.tradeReceipts().present());
                assertEquals("Buchung unklar. Beleg prüfen.", session.marketStatus());
                assertTrue(session.trade(lookup));
                var exact = request(peer);
                assertEquals(lookup, exact.special());
                answer(session, peer, exact.special(Wizard.data("state", "paid", "key", second, "message", "Gebucht · Brot")));
                assertEquals("Gebucht · Brot", session.marketStatus());
                assertFalse(session.tradeReceipts().present());
                assertFalse(session.trade(lookup));
                assertEquals(initial.request() + 2, session.statistics().requests());
            }
        }
    }

    /** A fresh login may reconcile only the original account, endpoint and character.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-111") @Tag("JADV-113") @Tag("JADV-142") void freshTradeReceipt() throws Exception {
        freshTradeReceipt(0, BERTA, "Testkonto", true);
        freshTradeReceipt(0, BERTA, "AnderesKonto", false);
        freshTradeReceipt(1, BERTA, "Testkonto", false);
        freshTradeReceipt(0, new Hero(ANJA.id(), ANJA.name(), ANJA.race(), "mage"), "Testkonto", false);
    }

    /** Lose the confirmation and compare the later authorised lookup with the original.
     * @param endpoint index of the server receiving the new login
     * @param character confirmed selection at the new visit
     * @param account authenticated name of the new login
     * @param recover whether this login owns the original request
     * @throws Exception on loopback or protocol failure
     */
    private void freshTradeReceipt(int endpoint, Hero character, String account, boolean recover) throws Exception {
        try (var source = listener(); var other = listener();
             var session = new AccountSession(home, Duration.ofMillis(120), Duration.ofSeconds(2))) {
            String key = UUID.randomUUID().toString();
            var lookup = Wizard.data("action", "market", "mode", "receipt", "key", key);
            String swap = UUID.randomUUID().toString();
            var swapLookup = Wizard.data("action", "exchange", "mode", "receipt", "key", swap, "revision", 2);
            try (var peer = login(source, session)) {
                visit(session, peer);
                var smith = new Actor(Game.SMITH, 6, 6, 0, "idle", 0, Set.of(), null, 47, 1);
                var partner = new Actor("Luna", 17, 15, 0, "idle", 0, Set.of(), null, 48, 0);
                publish(peer, FIRST, frame(0, 2, 1, 11, smith, partner));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
                session.tick();
                session.pollExchange(0);
                var terms = Wizard.data("key", swap, "revision", 2, "message", "Schild gegen 1 Kupfer",
                        "peer", "Luna", "signed", false, "items", List.of());
                answer(session, peer, request(peer).special(terms));
                assertTrue(session.trade(Wizard.data("action", "exchange", "mode", "sign", "key", swap, "revision", 2)));
                var signed = terms.toBuilder().putAllFields(Wizard.data("signed", true).getFieldsMap()).build();
                answer(session, peer, request(peer).special(signed));
                assertEquals(swap, session.tradeReceipts().swap());
                assertTrue(session.trade(Wizard.data("action", "market", "mode", "menu")));
                var offers = List.of(Wizard.data("id", "bread", "label", "Brot · 0 Kupfer"));
                answer(session, peer, request(peer).special(Wizard.data("state", "menu", "message", "Saldo", "offers", offers)));
                var cart = List.of(Wizard.data("id", "bread", "count", 1));
                assertTrue(session.trade(Wizard.data("action", "market", "mode", "preview", "cart", cart)));
                replyQuote(session, peer, key);
                var confirm = Wizard.data("action", "market", "mode", "confirm", "key", key);
                assertTrue(session.trade(confirm));
                assertEquals(confirm, request(peer).special());
            }
            await(session, RECOVERING);
            await(session, ENTRY);
            assertFalse(session.tradeReceipts().present());
            var server = List.of(source, other).get(endpoint);
            session.enter(address(server), account, "Geheim-Test12", false);
            try (var peer = hello(server)) {
                send(peer, Wire.greeting(true, true, true));
                var command = request(peer);
                assertEquals("login", command.operation());
                assertEquals(account, command.login());
                reply(peer, AccountPacket.command(command.request(), "account", account, "", "", "frisch"));
                await(session, ACCOUNT);
                assertFalse(session.tradeReceipts().present());
                visitAs(session, peer, null, character);
                long last = session.statistics().requests();
                assertEquals(recover, session.tradeReceipts().present());
                assertNull(session.cartQuote());
                assertEquals(recover, session.trade(lookup));
                if (recover) {
                    var original = request(peer);
                    assertEquals(lookup, original.special());
                    answer(session, peer, original.special(Wizard.data("state", "paid", "key", key, "message", "Gebucht · Brot")));
                    assertEquals("Gebucht · Brot", session.marketStatus());
                }
                assertEquals(recover, session.trade(swapLookup));
                if (recover) {
                    var original = request(peer);
                    assertEquals(swapLookup, original.special());
                    answer(session, peer, original.special(Wizard.data("key", "", "revision", 0, "items", List.of(),
                            "message", "Tausch gebucht", "receipt", swap, "receiptRevision", 2, "result", "paid")));
                }
                assertEquals(last + (recover ? 2 : 0), session.statistics().requests());
                assertFalse(session.tradeReceipts().present());
            }
        }
    }

    /** Release the given merchant proposal as a correlated preview result.
     * @param session receiving account
     * @param peer synthetic server socket
     * @param key exact quote identity
     * @throws IOException on socket failure
     */
    private static void replyQuote(AccountSession session, Socket peer, String key) throws IOException {
        var request = request(peer);
        assertEquals("preview", Wizard.text(request.special(), "mode"));
        answer(session, peer, request.special(Wizard.data("state", "preview", "key", key, "message", "Brot · 0 Kupfer")));
    }

    /** A newer exchange revision cannot receive a click on earlier terms.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-113") void exchangeRevision() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var observer = new Actor("Luna", 6, 6, 0, "idle", 0, Set.of(), null, 47, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11, observer));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            String key = UUID.randomUUID().toString();
            session.pollExchange(0);
            var first = request(peer);
            var terms = Wizard.data("key", key, "revision", 2, "message", "Schild gegen 1 Kupfer",
                    "peer", "Luna", "signed", false, "items", List.of());
            answer(session, peer, first.special(terms));
            assertEquals(terms, session.exchange());
            var old = Wizard.data("action", "exchange", "mode", "sign", "key", key, "revision", 2);
            session.pollExchange(749_999_999);
            assertEquals(first.request(), session.statistics().requests());
            session.pollExchange(750_000_000);
            var poll = request(peer);
            assertFalse(session.trade(old));
            var next = terms.toBuilder().putAllFields(Wizard.data("revision", 3).getFieldsMap()).build();
            answer(session, peer, poll.special(next));
            assertFalse(session.trade(old));
            var note = Wizard.data("action", "exchange", "mode", "sign", "key", key, "revision", 3);
            assertTrue(session.trade(note));
            var signed = request(peer);
            assertEquals(note, signed.special());
            var mismatched = Wizard.data("key", "", "revision", 0, "items", List.of(), "message", "Bezahlt",
                    "receipt", key, "receiptRevision", 2, "result", "paid");
            answer(session, peer, signed.special(mismatched));
            assertEquals(key, session.tradeReceipts().swap());
            assertFalse(session.trade(note));
            var lookup = Wizard.data("action", "exchange", "mode", "receipt", "key", key, "revision", 3);
            assertTrue(session.trade(lookup));
            var read = request(peer);
            var exact = mismatched.toBuilder().putAllFields(Wizard.data("receiptRevision", 3).getFieldsMap()).build();
            answer(session, peer, read.special(exact));
            assertTrue(session.exchangeStatus().equals("Bezahlt"));
            assertFalse(session.tradeReceipts().present());
        }
    }

    /** Retain the exact first signature until payment or an authoritative revision change.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-113") void exchangeFirstSigner() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var observer = new Actor("Luna", 6, 6, 0, "idle", 0, Set.of(), null, 47, 0);
            publish(peer, FIRST, frame(0, 2, 1, 11, observer));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            String key = UUID.randomUUID().toString();
            session.pollExchange(0);
            var terms = Wizard.data("key", key, "revision", 2, "message", "Schild gegen 1 Kupfer",
                    "peer", "Luna", "signed", false, "items", List.of());
            answer(session, peer, request(peer).special(terms));
            var sign = Wizard.data("action", "exchange", "mode", "sign", "key", key, "revision", 2);
            assertTrue(session.trade(sign));
            var signed = terms.toBuilder().putAllFields(Wizard.data("signed", true).getFieldsMap()).build();
            answer(session, peer, request(peer).special(signed));
            assertEquals(key, session.tradeReceipts().swap());
            assertEquals(2, session.tradeReceipts().revision());
            assertFalse(session.tradeReceipts().checking());
            var edit = Wizard.data("action", "exchange", "mode", "edit", "key", key, "revision", 2, "copper", 1);
            assertTrue(session.trade(edit));
            answer(session, peer, request(peer).special(terms.toBuilder()
                    .putAllFields(Wizard.data("revision", 3).getFieldsMap()).build()));
            assertFalse(session.tradeReceipts().present());
            assertFalse(session.trade(sign));

            var next = sign.toBuilder().putAllFields(Wizard.data("revision", 3).getFieldsMap()).build();
            assertTrue(session.trade(next));
            answer(session, peer, request(peer).special(signed.toBuilder()
                    .putAllFields(Wizard.data("revision", 3).getFieldsMap()).build()));
            session.pollExchange(750_000_000);
            answer(session, peer, request(peer).special(Wizard.data("key", "", "revision", 0,
                    "message", "Einladung möglich", "items", List.of())));
            assertTrue(session.tradeReceipts().checking());
            var lookup = Wizard.data("action", "exchange", "mode", "receipt", "key", key, "revision", 3);
            assertTrue(session.trade(lookup));
            answer(session, peer, request(peer).special(Wizard.data("key", "", "revision", 0,
                    "message", "Tausch gebucht", "items", List.of(), "receipt", key,
                    "receiptRevision", 3, "result", "paid")));
            assertFalse(session.tradeReceipts().present());
        }
    }

    /** A lost activation returns as a pure receipt lookup on exactly the original character.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-90") @Tag("JADV-93") void recoveredSkill() throws Exception {
        recoverSelection("Technik/Feuerball", "Annahme der Technik bestätigt.");
        recoverSelection("Erlernt/Atemholen/1", "Abrechnung des Rangs bestätigt.");
    }

    /** Exercise both acceptance of a technique and durable payment for a rank.
     * @param selection exact original grant
     * @param status expected owner feedback
     * @throws Exception on loopback or protocol failure
     */
    private void recoverSelection(String selection, String status) throws Exception {
        try (var listener = listener(); var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            var order = activation("0", "").toBuilder()
                    .putAllFields(Wizard.data("selection", selection).getFieldsMap()).build();
            String key = Wizard.text(order, "request");
            var query = Wizard.data("action", "skillReceipt", "request", key, "selection", selection);
            try (var peer = login(listener, session)) {
                visit(session, peer);
                assertTrue(session.cast(order, null));
                assertEquals(order, request(peer).special());
            }
            await(session, RECOVERING);
            session.tick();
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, true));
                assertEquals("resume", request(peer).operation());
                send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                publish(peer, FIRST, account(2, "zweiter", false).withRoster(characters(BERTA.id(), BERTA)));
                await(session, WORLD);
                var initial = request(peer);
                publish(peer, FIRST, frame(initial.request(), 1, 0, 40));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 1), read(peer));
                session.tick();
                assertTrue(session.casting());
                assertFalse(session.cast(activation("0", ""), null));
                long now = 0;
                for (String result : List.of("pending", "wrong", "rank", "confirmed")) {
                    session.pollCombat(now, null, false, false);
                    var lookup = request(peer);
                    assertEquals(query, lookup.special());
                    var reply = Wizard.data("request", result.equals("wrong") ? UUID.randomUUID().toString() : key,
                            "selection", result.equals("rank") ? "Technik/Eis" : selection,
                            "result", result.equals("pending") ? result : "confirmed");
                    answer(session, peer, lookup.special(reply));
                    assertEquals(!result.equals("confirmed"), session.casting());
                    assertNull(session.skills());
                    now += 200_000_000;
                }
                assertEquals(status, session.combatStatus());
                assertFalse(session.cast(order, null));
                session.pollCombat(now, null, false, false);
                assertEquals(initial.request() + 4, session.statistics().requests());
            }
        }
    }

    /** A waiting life decision can only use the exact offer confirmed after refresh.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-98") void revivalChoice() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var corpse = new Actor("Berta", 17, 15, 0, "dead", 0, Set.of(), null);
            publish(peer, FIRST, frame(0, 2, 1, 11, corpse));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            var rewards = session.rewards(0, true, true);
            assertTrue(rewards.fallen());
            var initial = request(peer);
            var old = UUID.randomUUID().toString();
            var current = UUID.randomUUID().toString();
            answer(session, peer, initial.special(revival(old)));
            session.rewards(500_000_000L, true, true);
            var poll = request(peer);
            assertFalse(session.chooseReward(Wizard.data("action", "decline", "reference", "", "choice", old)));
            assertTrue(session.chooseReward(Wizard.data("action", "revive", "reference", "", "choice", old)));
            session.leave();
            assertEquals(WORLD, session.page());
            assertEquals("Erst die ausstehende Beute- oder Wiederkehraktion klären.", session.status());
            assertEquals(poll.request(), session.statistics().requests());
            answer(session, peer, poll.special(revival(current)));
            assertEquals("Auswahl nicht gesendet. Angebot erneut prüfen.", rewards.notice());
            assertEquals(poll.request(), session.statistics().requests());
            session.rewards(1_000_000_000L, true, true);
            var next = request(peer);
            var selected = Wizard.data("action", "revive", "reference", "", "choice", current);
            assertTrue(session.chooseReward(selected));
            answer(session, peer, next.special(revival(current)));
            var decision = request(peer);
            assertEquals(selected, decision.special());
            session.leave();
            assertEquals(WORLD, session.page());
            assertEquals(decision.request(), session.statistics().requests());
            answer(session, peer, decision.special(battle("", "1").toBuilder()
                    .putAllFields(Wizard.data("choice", current, "decision", "revived").getFieldsMap()).build()));
            assertEquals("Wiederkehr bestätigt.", rewards.notice());
            assertFalse(session.chooseReward(selected));
        }
    }

    /** Provide an offer to one fallen character.
     * @param key exact offer identity
     * @return complete personal battle response
     */
    private static Struct revival(String key) {
        return battle("", "1").toBuilder()
                .putAllFields(Wizard.data("offers", List.of(Wizard.data("key", key, "label", "Ankunft", "declinable", false))).getFieldsMap())
                .build();
    }

    /** A lost collection response can only be checked through its original UUID and piece.
     * @throws Exception on protocol or loopback failure
     */
    @Test @Tag("JADV-102") void rewardReceipt() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            String key = UUID.randomUUID().toString();
            String piece = UUID.randomUUID().toString();
            var collect = Wizard.data("action", "collect", "request", key, "item", piece);
            try (var peer = login(listener, session)) {
                visit(session, peer);
                session.rewards(0, true, true);
                answer(session, peer, request(peer).special(rewards("", "",
                        List.of(Wizard.data("key", piece, "name", "Erz")), false)));
                assertTrue(session.chooseReward(collect));
                assertEquals(collect, request(peer).special());
            }
            await(session, RECOVERING);
            session.tick();
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, true));
                assertEquals("resume", request(peer).operation());
                send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                publish(peer, FIRST, account(2, "zweiter", false).withRoster(characters(BERTA.id(), BERTA)));
                await(session, WORLD);
                var initial = request(peer);
                publish(peer, FIRST, frame(initial.request(), 1, 0, 40));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 1), read(peer));
                session.tick();
                var state = session.rewards(0, false, false);
                var lookup = request(peer);
                assertEquals(Wizard.data("action", "claimReceipt", "request", key, "item", piece), lookup.special());
                answer(session, peer, lookup.special(rewards(key, piece, List.of(), true)));
                assertEquals("Abholung bestätigt.", state.notice());
                assertNull(state.receipt());
                assertTrue(Wizard.rows(state.view(), "items").isEmpty());
                assertFalse(session.chooseReward(collect));
                session.rewards(1_000_000_000L, false, false);
                assertEquals(lookup.request(), session.statistics().requests());
            }
        }
    }

    /** A corpse reads and collects its own attempt while the authored preference stays server-controlled.
     * @throws Exception on protocol or loopback failure
     */
    @Test @Tag("JADV-176") void personalCorpseLoot() throws Exception {
        try (var listener=listener();var session=new AccountSession(home);var peer=login(listener,session)) {
            visit(session,peer);
            var corpse=new Actor("Hase",17.8,15,0,"dead",0,Set.of(),null,0,-1,47,null,"",Map.of(),Map.of(),
                    org.jadv.protocol.model.AnimalAppearance.HARE,new Actor.Inspection(1,0,false));
            publish(peer,FIRST,frame(0,2,1,11,corpse));
            assertEquals(FIRST.control(Wire.Kind.APPLIED,2),read(peer));
            session.tick();
            assertFalse(corpse.harmfulTarget());
            assertTrue(session.inspectCorpse(corpse));
            var controller=session.rewards(0,true,true);
            var read=request(peer);
            assertEquals(Wizard.data("action","loot","reference",corpse.key()),read.special());

            String attempt=UUID.randomUUID().toString();
            String piece=UUID.randomUUID().toString();
            var items=List.of(Wizard.data("key",piece,"name","Hasenfell"));
            answer(session,peer,read.special(rewards("","",items,false).toBuilder()
                    .putAllFields(Wizard.data("attempt",attempt,"automatic",false).getFieldsMap()).build()));
            var wrong=Wizard.data("action","collect","request",UUID.randomUUID().toString(),"item",piece,
                    "attempt",UUID.randomUUID().toString());
            assertFalse(session.chooseReward(wrong));
            String key=UUID.randomUUID().toString();
            var collect=Wizard.data("action","collect","request",key,"item","all","attempt",attempt);
            assertTrue(session.chooseReward(collect));
            var issued=request(peer);
            assertEquals(collect,issued.special());
            assertEquals(Wizard.data("action","claimReceipt","request",key,"item","all","attempt",attempt),
                    controller.receipt());
            answer(session,peer,issued.special(rewards(key,"all",List.of(),true).toBuilder()
                    .putAllFields(Wizard.data("attempt",attempt,"automatic",false).getFieldsMap()).build()));
            assertNull(controller.receipt());
            assertEquals("Abholung bestätigt.",controller.notice());

            assertTrue(session.chooseReward(Wizard.data("action","lootGlobal")));
            session.rewards(500_000_000L,true,true);
            var all=request(peer);
            assertEquals(Wizard.data("action","loot"),all.special());
            answer(session,peer,all.special(rewards("","",List.of(),false).toBuilder()
                    .putAllFields(Wizard.data("attempt","","automatic",true).getFieldsMap()).build()));
            assertTrue(controller.automatic());
            assertTrue(session.chooseReward(Wizard.data("action","automatic")));
            var preference=request(peer);
            assertEquals(Wizard.data("action","lootPreference","automatic",false),preference.special());
            answer(session,peer,preference.special(rewards("","",List.of(),false).toBuilder()
                    .putAllFields(Wizard.data("attempt","","automatic",false).getFieldsMap()).build()));
            assertFalse(controller.automatic());
        }
    }

    /** A denied lookup keeps a prior continuation label until collection succeeds or the list is empty.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-102") void rewardContinuation() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            String piece = UUID.randomUUID().toString();
            var items = List.of(Wizard.data("key", piece, "name", "Erz"));
            var view = rewards("", "", items, false);
            var controller = session.rewards(0, true, true);
            answer(session, peer, request(peer).special(view));
            String batch = UUID.randomUUID().toString();
            assertTrue(session.chooseReward(Wizard.data("action", "collect", "request", batch, "item", "all")));
            answer(session, peer, request(peer).special(rewards(batch, "all", items, true).toBuilder()
                    .putAllFields(Wizard.data("more", true).getFieldsMap()).build()));
            assertTrue(controller.more());
            String single = UUID.randomUUID().toString();
            assertTrue(session.chooseReward(Wizard.data("action", "collect", "request", single, "item", piece)));
            var first = request(peer);
            answer(session, peer, new AccountPacket(first.request(), 3, "error", "", "", "", "",
                    "Beute nicht verfügbar", false, false, false, Roster.EMPTY, null, null));
            session.rewards(500_000_000L, true, true);
            var missed = request(peer);
            answer(session, peer, new AccountPacket(missed.request(), 3, "error", "", "", "", "",
                    "Beute nicht verfügbar", false, false, false, Roster.EMPTY, null, null));
            assertTrue(controller.more());
            assertNotNull(controller.receipt());
            session.rewards(1_000_000_000L, true, true);
            var again = request(peer);
            assertEquals(missed.special(), again.special());
            answer(session, peer, again.special(rewards(single, piece, items, false)));
            assertTrue(controller.more());
            assertTrue(controller.notice().contains("Kein Abholbeleg"));
            session.rewards(1_500_000_000L, true, true);
            answer(session, peer, request(peer).special(rewards("", "", List.of(), false)));
            assertFalse(controller.more());
        }
    }

    /** Automatic collection needs opt-in and an attached tab, including background tabs.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-102") void rewardAutomation() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            var items = List.of(Wizard.data("key", UUID.randomUUID().toString(), "name", "Erz"));
            var controller = session.rewards(0, true, true);
            var initial = request(peer);
            answer(session, peer, initial.special(rewards("", "", items, false)));
            assertFalse(controller.automatic());
            assertTrue(session.chooseReward(Wizard.data("action","automatic")));
            assertTrue(controller.automatic());
            session.rewards(500_000_000L, false, false);
            assertEquals(initial.request(),session.statistics().requests());
            session.rewards(1_000_000_000L, false, true);
            var collection = request(peer);
            assertEquals("collect",Wizard.text(collection.special(),"action"));
            assertEquals("all",Wizard.text(collection.special(),"item"));
            String key = Wizard.text(collection.special(),"request");
            answer(session, peer, collection.special(rewards(key, "all", List.of(), true)));
            assertTrue(controller.automatic());
            assertTrue(Wizard.rows(controller.view(),"items").isEmpty());
        }
    }

    /** Provide a current state and optionally a receipt bound to one original request.
     * @param key original collection key or empty
     * @param piece claimed piece or empty
     * @param items remaining claims
     * @param confirmed whether the exact lookup found a result
     * @return a complete personal rewards release
     */
    private static Struct rewards(String key, String piece, List<Struct> items, boolean confirmed) {
        return Wizard.data("request", key, "item", piece, "confirmed", confirmed, "more", false, "items", items,
                "minimum", 0, "balance", "25", "level", "Stufe 2", "history", List.of(), "active", List.of());
    }

    /** Departure waits for a party action while permitting travel after its reply.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-87") void pendingGroupDeparture() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visitAt(session, peer, null, travelRoster("drachenwiese"));
            session.pollSocial(0);
            answer(session, peer, request(peer).special(group("12", List.of())));
            session.pollSocial(500_000_000L);
            var poll = request(peer);
            assertTrue(session.social(Wizard.data("action", "ignore", "name", "Anja")));
            session.leave();
            assertEquals(WORLD, session.page());
            assertEquals(poll.request(), session.statistics().requests());
            answer(session, peer, poll.special(group("12", List.of())));
            var groupChange = request(peer);
            session.leave();
            assertEquals(WORLD, session.page());
            assertEquals("Erst offene Gruppenaktionen abschließen.", session.status());
            session.journey();
            assertEquals(WORLD, session.page());
            assertEquals(groupChange.request(), session.statistics().requests());
            answer(session, peer, groupChange.special(group("13", List.of())));
            session.journey();
            assertEquals(AccountSession.Page.BUSY, session.page());
            assertEquals("journey", request(peer).operation());
        }
    }

    /** A local trip removes the previous release before installing a newly confirmed level view.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-87") @Tag("JADV-137") @Tag("JADV-147") void localJourney() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visitAt(session, peer, null, travelRoster("drachenwiese"));
            session.journey();
            assertEquals(AccountSession.Page.BUSY, session.page());
            assertNull(session.world());
            assertFalse(session.play(new Command("move", "blocked", "", 16, 16)));
            var first = request(peer);
            var trip = first.roster();
            assertEquals("journey", first.operation());
            assertTrue(org.jadv.protocol.message.ItemOrder.canonical(trip.name()));
            assertEquals("drachenwiese", trip.race());
            assertEquals(BERTA.id(), trip.selected());
            var scope = FIRST.next(true);
            send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
            publish(peer, scope, AccountPacket.command(first.request(), "roster", "", "", "", "").withRoster(travelRoster("grenzland")));
            await(session, WORLD);
            assertEquals("grenzland", session.roster().level());
            assertNull(session.world());
            var appearance = new Actor("Alt", 4, 3, 0, "idle", 0, Set.of(), null, 47, -1);
            var initial = request(peer);
            publish(peer, FIRST, frame(0, 77, 0, 77, appearance));
            publish(peer, scope, frame(initial.request(), 1, 0, 1));
            assertEquals(scope.control(Wire.Kind.APPLIED, 1), read(peer));
            session.tick();
            assertEquals(1, session.world().sequence());
            assertFalse(session.world().frame().actors().contains(appearance));
        }
    }

    /** Cancellation before price approval keeps the old visit and sends no transfer command.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-139") void cancelFare() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visitAt(session, peer, null, travelRoster("drachenwiese"));
            session.journey();
            var quote = request(peer);
            answer(session, peer, travelReply(quote.request(),"fare","","1",Roster.EMPTY));
            await(session, AccountSession.Page.FARE);
            assertTrue(session.status().contains("1 Kupfer"));
            assertNull(session.world());
            session.cancel();
            assertEquals(WORLD, session.page());
            assertEquals("Reise abgebrochen.", session.status());
            assertNotNull(session.world());
            assertEquals(quote.request(), session.statistics().requests());
            for (String refusal : List.of("Ziel voll.", "Ziel gesperrt.", "Vor dem Serverwechsel die Gruppe verlassen.",
                    "Abreiseort gesperrt.", "Für die Rückkehr das Kampfende abwarten.", "Zum Übergang bei 17,5 / 15 gehen.")) {
                session.journey();
                var attempt = request(peer);
                answer(session, peer, travelReply(attempt.request(), "error", "", refusal, Roster.EMPTY));
                await(session, WORLD);
                assertEquals(refusal, session.status());
            }
        }
    }

    /** A paid trip probes the target and presents the resulting permit on a new socket exactly once.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-139") void paidJourney() throws Exception {
        try (var source = listener(); var target = listener(); var session = new AccountSession(home);
             var origin = login(source, session)) {
            visitAt(session, origin, null, travelRoster("drachenwiese"));
            session.journey();
            var quote = request(origin);
            answer(session, origin, travelReply(quote.request(),"fare","","1",Roster.EMPTY));
            assertEquals(AccountSession.Page.FARE, session.page());
            session.confirmTrip();
            var prepare = request(origin);
            assertEquals("prepareTrip", prepare.operation());
            assertEquals(quote.roster(), prepare.roster());
            assertEquals("1", prepare.message());
            String endpoint = "ws://127.0.0.1:" + target.getLocalPort();
            answer(session, origin, travelReply(prepare.request(),"route","plan",endpoint,Roster.EMPTY));
            try (var probe = hello(target, false)) {
                send(probe, Wire.greeting(true, false, true));
                var check = request(probe);
                assertEquals("probe", check.operation());
                assertEquals("plan", check.token());
                publish(probe, new Wire.Scope(0, 0), travelReply(check.request(),"reachable","answer","",Roster.EMPTY));
            }
            var depart = request(origin);
            assertEquals("depart", depart.operation());
            assertEquals(quote.roster(), depart.roster());
            assertEquals("answer", depart.token());
            var permit = Roster.command(quote.roster().name(),"",BERTA.id());
            answer(session, origin, travelReply(depart.request(),"destination","permit",endpoint,permit));
            try (var arrival = hello(target)) {
                send(arrival, Wire.greeting(true, true, true));
                var request = request(arrival);
                assertEquals("arrive", request.operation());
                assertEquals("permit", request.token());
                assertEquals(permit, request.roster());
                send(arrival, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                publish(arrival, FIRST, account(request.request(),"ziel-session",false).withRoster(travelRoster("grenzland")));
                await(session, WORLD);
                assertEquals("grenzland", session.roster().level());
                assertEquals(java.net.URI.create(endpoint), session.destinationAddress());
                assertNull(session.world());
            }
        }
    }

    /** Reconcile a paid passage after the original session and local drafts have expired.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-139") void loginAfterPaidJourney() throws Exception { redirectedLogin(false); }

    /** Cancelling a pending paid arrival preserves the approved address for reconciliation.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-139") void cancelPaidArrival() throws Exception { redirectedLogin(true); }

    /** Use a fresh account sign-in to recover a committed trip.
     * @param cancel whether to leave while the original arrival is still unconfirmed
     * @throws Exception on loopback or protocol failure
     */
    private void redirectedLogin(boolean cancel) throws Exception {
        try (var source = listener(); var target = listener(); var session = new AccountSession(home)) {
            String endpoint = "ws://127.0.0.1:" + target.getLocalPort();
            var permit = new Roster(UUID.randomUUID().toString(), "", BERTA.id(), List.of(), List.of(), "grenzland");
            session.enter(address(source), "Testkonto", "fixture-password", false);
            try (var origin = hello(source)) {
                send(origin, Wire.greeting(true, true, true));
                var request = request(origin);
                assertEquals("login", request.operation());
                reply(origin, travelReply(request.request(), "destination", "permit", endpoint, permit));
                var expected = java.net.URI.create(endpoint);
                long end = System.nanoTime() + Duration.ofSeconds(4).toNanos();
                while (!expected.equals(session.destinationAddress()) && System.nanoTime() - end < 0) {
                    session.tick();
                    Thread.sleep(2);
                }
                assertEquals(expected, session.destinationAddress(), session.status());
            }
            try (var arrival = hello(target)) {
                send(arrival, Wire.greeting(true, true, true));
                var request = request(arrival);
                assertEquals("arrive", request.operation());
                assertEquals(permit, request.roster());
                assertTrue(request.password().isEmpty());
                assertEquals("permit", request.token());
                if (cancel) {
                    session.cancel();
                    assertEquals(ENTRY, session.page());
                    assertEquals(java.net.URI.create(endpoint), session.arrivalRecoveryAddress());
                    assertTrue(session.status().contains("Reise nicht erneut buchen."));
                    assertNull(session.world());
                    assertEquals(-1, arrival.getInputStream().read());
                    return;
                }
                send(arrival, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                publish(arrival, FIRST, account(request.request(), "ziel-session", false).withRoster(travelRoster("grenzland")));
                await(session, WORLD);
                assertEquals(BERTA.id(), session.roster().selected());
                assertEquals("grenzland", session.roster().level());
                assertNull(session.world());
            }
        }
    }

    /** Build the authorised roster for the requested test level.
     * @param level selected source or destination level
     * @return the same player on that level
     */
    private static Roster travelRoster(String level) {
        var roster = characters(BERTA.id(), BERTA);
        return new Roster("", "", BERTA.id(), roster.heroes(), roster.races(), level);
    }

    /** Generate a correlated reply whose credentials and destination are visible only to this fixture.
     * @param id matching request
     * @param operation response type
     * @param token fixture proof or empty
     * @param message test reason, price or address
     * @param roster permission release or empty
     * @return synthetic authority answer
     */
    private static AccountPacket travelReply(long id, String operation, String token, String message, Roster roster) {
        return new AccountPacket(id, AccountPacket.VERSION, operation, "", "", "", token, message,
                false, false, false, roster, null, null);
    }

    /** Reconcile a lost destruction response through the original key, even across a missing view.
     * @throws Exception on loopback or protocol failure
     */
    @Test @Tag("JADV-73") @Tag("JADV-137") void recoveredManagement() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
            String item = UUID.randomUUID().toString();
            String key = UUID.randomUUID().toString();
            var action = new Command("destroy", key, item, 0, 0);
            try (var peer = login(listener, session)) {
                visit(session, peer);
                assertTrue(session.manage(new ItemOrder(action, 8, "VALUABLE")));
                assertEquals("belongings", request(peer).operation());
            }
            await(session, RECOVERING);
            assertEquals(action, session.uncertain());
            assertNull(session.items());
            session.tick();
            try (var peer = hello(listener)) {
                send(peer, Wire.greeting(true, true, true));
                assertEquals("resume", request(peer).operation());
                send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                publish(peer, FIRST, account(2, "zweiter", false).withRoster(characters(BERTA.id(), BERTA)));
                await(session, WORLD);
                var initial = request(peer);
                var query = request(peer);
                assertEquals(Play.request(null, 0), initial.play());
                assertEquals(Play.request(null, 0).inventory(null, key, null), query.play());
                var receipt = new InventoryResult(key, "destroy", item, 9, 1, "", Map.of());
                var broken = frame(query.request(), 3, 2, 13);
                publish(peer, FIRST, broken.withPlay(broken.play().inventory(9L, null, receipt)));
                assertEquals(FIRST.control(Wire.Kind.REBUILD, 0), read(peer));
                session.tick();
                assertNull(session.world());
                assertEquals(action, session.uncertain());
                var replacement = frame(initial.request(), 4, 0, 14);
                publish(peer, FIRST, replacement.withPlay(replacement.play().inventory(10L, null, null)));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
                session.tick();
                assertNull(session.uncertain());
                assertEquals(receipt, session.receipt());
                assertEquals(10, session.world().inventoryRevision());
                assertNull(session.world().result());
                assertEquals(query.request(), session.statistics().requests());
            }
        }
    }

    /** Drop an inventory response. Resume can ask only for a receipt under the same character.
     * A result from an earlier revision must not reinstate the original item.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-73") @Tag("JADV-137") void recoveredInventory() throws Exception {
        for (boolean sameHero : List.of(true, false)) {
            try (var listener = listener();
                 var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
                String item = UUID.randomUUID().toString();
                var action = new Command("take", "original", item, 0, 0);
                try (var peer = login(listener, session)) {
                    visit(session, peer);
                    assertTrue(session.play(action));
                    assertFalse(session.play(action));
                    var submitted = request(peer);
                    assertEquals(action, submitted.play().intention());
                    assertEquals(8L, submitted.play().inventoryRevision());
                }
                await(session, RECOVERING);
                assertNull(session.world());
                session.tick();
                try (var peer = hello(listener)) {
                    send(peer, Wire.greeting(true, true, true));
                    assertEquals(AccountPacket.command(2, "resume", "", "", "", "erster"), request(peer));
                    var hero = sameHero ? BERTA : new Hero(ANJA.id(), "Anja", "human", "mage");
                    send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                    publish(peer, FIRST, account(2, "zweiter", false).withRoster(characters(hero.id(), hero)));
                    if (!sameHero) {
                        await(session, ENTRY);
                        assertNull(session.receipt());
                        assertEquals(-1, peer.getInputStream().read());
                        continue;
                    }
                    await(session, WORLD);
                    var initial = request(peer);
                    var lookup = request(peer);
                    assertEquals(Play.request(null, 0), initial.play());
                    assertEquals("frame", lookup.operation());
                    assertEquals(Play.request(null, 0).inventory(null, action.requestId(), null), lookup.play());
                    assertTrue(session.statistics().peak() >= 2);
                    var result = new InventoryResult("original", "take", item, 7, 1, "", Map.of(item, false));
                    var replacement = frame(lookup.request(), 1, 0, 40);
                    publish(peer, FIRST, replacement.withPlay(replacement.play().inventory(8L, null, result)));
                    assertEquals(FIRST.control(Wire.Kind.APPLIED, 1), read(peer));
                    session.tick();
                    assertEquals(result, session.receipt());
                    assertNull(session.world().result());
                    assertTrue(session.world().frame().inventory().isEmpty());
                    publish(peer, FIRST, frame(initial.request(), 2, 1, 41));
                    assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
                    session.tick();
                    assertEquals(41, session.world().frame().revision());
                    assertEquals(result, session.receipt());
                }
            }
        }
    }

    /** Two answers can lose the same view. Keep the original pickup receipt separate from both
     * the replacement and the second action, even when the latter completes first.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-51") @Tag("JADV-73") void concurrentGap() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            String item = UUID.randomUUID().toString();
            assertTrue(session.play(new Command("take", "pickup", item, 0, 0)));
            assertTrue(session.play(new Command("cancel", "halt", "", 0, 0)));
            var first = request(peer);
            var second = request(peer);
            assertEquals("pickup", first.play().intention().requestId());
            assertEquals("halt", second.play().intention().requestId());
            publish(peer, FIRST, frame(second.request(), 3, 2, 13));
            assertEquals(FIRST.control(Wire.Kind.REBUILD, 0), read(peer));
            var skipped = frame(first.request(), 4, 3, 14);
            var result = new InventoryResult("pickup", "take", item, 9, 1, "", Map.of(item, false));
            publish(peer, FIRST, skipped.withPlay(skipped.play().inventory(9L, null, result)));
            assertEquals(FIRST.control(Wire.Kind.REBUILD, 0), read(peer));
            session.tick();
            assertNull(session.world());
            assertNull(session.receipt());
            session.stop();
            session.stop();
            var stop = request(peer);
            assertEquals("play", stop.operation());
            assertEquals("stop", stop.play().intention().op());
            var scope = FIRST.next(false);
            send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VIEW.getCode()));
            var fresh = frame(0, 5, 0, 15);
            publish(peer, scope, fresh.withPlay(fresh.play().inventory(10L, null, null)));
            assertEquals(scope.control(Wire.Kind.APPLIED, 5), read(peer));
            session.tick();
            assertEquals(10, session.world().inventoryRevision());
            assertEquals(fresh.play().frame(), session.world().frame());
            assertNull(session.world().result());
            assertEquals(result, session.receipt());
        }
    }

    /** A pending pickup without final feedback does not trigger an immediate lookup. Reject a receipt for another operation
     * even when the response repeats the right key and item.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-73") void pendingPickup() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            String item = UUID.randomUUID().toString();
            assertTrue(session.play(new Command("take", "walk", item, 0, 0)));
            var pickup = request(peer);
            long count = session.statistics().requests();
            publish(peer, FIRST, frame(pickup.request(), 2, 1, 11));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            assertEquals(count, session.statistics().requests());
            var arrived = new Frame(12, List.of(), Map.of(), Map.of(), Set.of(), "walk", "", "walk");
            var update = new Play(null, arrived, 3, 2, List.of(), false, false, 3, null, null,
                    9L, null, null, null, null, List.of());
            publish(peer, FIRST, AccountPacket.command(0, "frame", "", "", "", "").withPlay(update));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            session.tick();
            var query = request(peer);
            assertEquals(Play.request(null, 0).inventory(null, "walk", null), query.play());
            var result = new InventoryResult("walk", "equip", item, 9, 1, "", Map.of(item, true));
            publish(peer, FIRST, AccountPacket.command(query.request(), "outcome", "", "", "", "")
                    .withPlay(Play.request(null, 0).inventory(null, null, result)));
            await(session, ENTRY);
            assertNull(session.receipt());
            assertNull(session.world());
        }
    }

    /** A matching reply can mean preparation. Wait through a delayed booking and the complete
     * approach, then issue one read-only check for the original item and operation.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-73") void earlyEmptyReceipt() throws Exception {
        for (String action : List.of("equip", "take")) {
            try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
                visit(session, peer);
                boolean walking = action.equals("take");
                String item = UUID.randomUUID().toString();
                var result = new InventoryResult("delayed", action, item, 9, 1, "", Map.of(item, !walking));
                var lookup = Play.request(null, 0).inventory(null, result.request(), null);
                assertTrue(session.play(new Command(action, result.request(), item, 0, 0)));
                var intent = request(peer);
                var actor = new Actor("Berta", 17, 15, 0, walking ? "walk" : "idle", 0, Set.of(),
                        walking ? new Point(32, 13) : null);
                var prepared = new Frame(11, List.of(actor), Map.of(), Map.of(), Set.of(), "walk",
                        walking ? "" : "Waffenwechsel vorbereitet", result.request());
                var command = new Play(null, prepared, 2, 1, List.of(), false, false, 2, null, null,
                        8L, null, null, null, null, List.of());
                publish(peer, FIRST, AccountPacket.command(intent.request(), "frame", "", "", "", "").withPlay(command));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
                session.tick();
                var early = request(peer);
                assertEquals(lookup, early.play());
                publish(peer, FIRST, frame(early.request(), 3, 2, 12));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
                session.tick();
                assertNull(session.receipt());
                assertFalse(session.play(new Command(action, "second", item, 0, 0)));
                assertEquals(early.request(), session.statistics().requests());
                Thread.sleep(2100);
                session.tick();
                if (walking) {
                    assertEquals(early.request(), session.statistics().requests());
                    assertFalse(session.play(new Command(action, "third", item, 0, 0)));
                    publish(peer, FIRST, frame(0, 4, 0, 13));
                    assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
                    session.tick();
                }
                var retry = request(peer);
                assertEquals("frame", retry.operation());
                assertEquals(lookup, retry.play());
                var settled = frame(retry.request(), 5, 0, 16);
                publish(peer, FIRST, settled.withPlay(settled.play().inventory(10L, null, result)));
                assertEquals(FIRST.control(Wire.Kind.APPLIED, 5), read(peer));
                session.tick();
                assertEquals(result, session.receipt());
                assertEquals(10, session.world().inventoryRevision());
            }
        }
    }

    /** A busy service can refuse a lookup while the current release continues unchanged.
     * @throws Exception on loopback failure or timeout
     */
    @Test @Tag("JADV-73") void busyLookup() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home); var peer = login(listener, session)) {
            visit(session, peer);
            String item = UUID.randomUUID().toString();
            assertTrue(session.play(new Command("equip", "busy", item, 0, 0)));
            var intent = request(peer);
            publish(peer, FIRST, frame(intent.request(), 2, 1, 11));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
            session.tick();
            var lookup = request(peer);
            assertEquals("busy", lookup.play().query());
            publish(peer, FIRST, AccountPacket.command(lookup.request(), "error", "", "", "", ""));
            publish(peer, FIRST, frame(0, 3, 2, 12));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 3), read(peer));
            session.tick();
            assertEquals(lookup.request(), session.statistics().requests());
            long until = System.nanoTime() + Duration.ofSeconds(4).toNanos();
            while (session.statistics().requests() == lookup.request() && System.nanoTime() < until) {
                Thread.sleep(10);
                session.tick();
            }
            assertEquals(lookup.request() + 1, session.statistics().requests());
            var retry = request(peer);
            assertEquals("frame", retry.operation());
            assertEquals(lookup.play(), retry.play());
            answer(session, peer, AccountPacket.command(retry.request(), "error", "", "", "", ""));
            assertTrue(session.needsLookup());
            assertTrue(session.retryReceipt());
            assertFalse(session.retryReceipt());
            var manual = request(peer);
            assertEquals("frame", manual.operation());
            assertEquals(lookup.play(), manual.play());
            var result = new InventoryResult("busy", "equip", item, 9, 1, "", Map.of(item, true));
            var answer = frame(manual.request(), 4, 3, 14);
            publish(peer, FIRST, answer.withPlay(answer.play().inventory(10L, null, result)));
            assertEquals(FIRST.control(Wire.Kind.APPLIED, 4), read(peer));
            session.tick();
            assertEquals(result, session.receipt());
            assertTrue(session.play(new Command("unequip", "next", item, 0, 0)));
        }
    }

    /** A transfer refusal is not an authoritative negative lookup. Retry only after the new
     * permission has delivered a usable base. A second refusal preserves the key across resume.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-73") @Tag("JADV-137") void interruptedLookup() throws Exception {
        for (boolean repeated : List.of(false, true)) {
            try (var listener = listener();
                 var session = new AccountSession(home, Duration.ofSeconds(10), Duration.ZERO)) {
                String item = UUID.randomUUID().toString();
                var result = new InventoryResult("gear", "equip", item, 9, 1, "", Map.of(item, true));
                var lookup = Play.request(null, 0).inventory(null, result.request(), null);
                try (var peer = login(listener, session)) {
                    visit(session, peer);
                    assertTrue(session.play(new Command("equip", result.request(), item, 0, 0)));
                    var action = request(peer);
                    publish(peer, FIRST, frame(action.request(), 2, 1, 11));
                    assertEquals(FIRST.control(Wire.Kind.APPLIED, 2), read(peer));
                    session.tick();
                    var query = request(peer);
                    assertEquals(lookup, query.play());
                    var scope = FIRST.next(false);
                    interrupted(session, peer, scope, query.request(), 3);
                    var retry = request(peer);
                    assertEquals("frame", retry.operation());
                    assertEquals(lookup, retry.play());
                    assertTrue(retry.request() > query.request());
                    if (repeated) {
                        interrupted(session, peer, scope.next(false), retry.request(), 4);
                        assertEquals(retry.request(), session.statistics().requests());
                        assertFalse(session.play(new Command("equip", "new", item, 0, 0)));
                    } else {
                        var answer = frame(retry.request(), 4, 3, 14);
                        publish(peer, scope, answer.withPlay(answer.play().inventory(10L, null, result)));
                        assertEquals(scope.control(Wire.Kind.APPLIED, 4), read(peer));
                        session.tick();
                        assertEquals(result, session.receipt());
                        assertEquals(10, session.world().inventoryRevision());
                        assertNull(session.world().result());
                    }
                }
                if (!repeated) continue;
                await(session, RECOVERING);
                session.tick();
                try (var peer = hello(listener)) {
                    send(peer, Wire.greeting(true, true, true));
                    assertEquals("resume", request(peer).operation());
                    send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                    publish(peer, FIRST, account(2, "zweiter", false).withRoster(characters(BERTA.id(), BERTA)));
                    await(session, WORLD);
                    assertEquals(Play.request(null, 0), request(peer).play());
                    assertEquals(lookup, request(peer).play());
                }
            }
        }
    }

    /** Deliver the rejection before the replacement. A ping provides an ordered read barrier.
     * @param session active test window
     * @param peer authenticated socket
     * @param scope next permission
     * @param query number of the aborted lookup
     * @param sequence fresh baseline number
     * @throws IOException on transport failure
     */
    private static void interrupted(AccountSession session, Socket peer, Wire.Scope scope,
                                    long query, long sequence) throws IOException {
        send(peer, scope.control(Wire.Kind.WITHDRAW, Wire.Loss.VIEW.getCode()));
        publish(peer, scope, new AccountPacket(query, 3, "error", "", "", "", "",
                "Übertragung verworfen. Beleg prüfen.", false, false, false, Roster.EMPTY, null, null));
        send(peer, scope.control(Wire.Kind.PING, sequence));
        assertEquals(scope.control(Wire.Kind.PONG, sequence), read(peer));
        session.tick();
        assertNull(session.world());
        assertNull(session.receipt());
        assertEquals(query, session.statistics().requests());
        publish(peer, scope, frame(0, sequence, 0, sequence + 10));
        assertEquals(scope.control(Wire.Kind.APPLIED, sequence), read(peer));
        session.tick();
        assertEquals(sequence, session.world().sequence());
    }

    /** A confirmed takeover starts a fresh personal stream. Do not mix in another local actor.
     * @throws Exception on loopback failure
     */
    @Test @Tag("JADV-42") @Tag("JADV-137") void playingTakeover() throws Exception {
        try (var listener = listener(); var session = new AccountSession(home)) {
            session.enter(address(listener), "Testkonto", "Geheim-Test12", false);
            try (var peer = ready(listener, "login")) {
                reply(peer, AccountPacket.command(2, "offer", "", "", "", ""));
                await(session, OFFER);
                session.takeover();
                long take = command(peer, "take", Roster.EMPTY);
                var selected = characters(BERTA.id(), BERTA);
                send(peer, FIRST.control(Wire.Kind.WITHDRAW, Wire.Loss.VISIT.getCode()));
                publish(peer, FIRST, account(take, "first", false).withRoster(selected));
                await(session, WORLD);
                assertEquals(selected, session.roster());
                var initial = request(peer);
                assertEquals("frame", initial.operation());
                assertNull(initial.play().query());
                publish(peer, FIRST, frame(initial.request(), 1, 0, 1,
                        new Actor("Andere", 10, 12, 0, "idle", 0, Set.of(), null)));
                await(session, ENTRY);
                assertNull(session.world());
            }
        }
    }

    /** Poll as the render thread would.
     * @param session active test window
     * @param expected target form
     * @throws InterruptedException on test cancellation
     */
    private static void await(AccountSession session, AccountSession.Page expected) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (session.page() != expected && System.nanoTime() - end < 0) {
            session.tick();
            Thread.sleep(2);
        }
        assertEquals(expected, session.page(), session.status());
    }

    /** Create an isolated local endpoint.
     * @return bounded loopback listener
     * @throws IOException on socket failure
     */
    private static ServerSocket listener() throws IOException {
        var listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        listener.setSoTimeout(5000);
        return listener;
    }

    /** Identify a disposable listener.
     * @param listener local server
     * @return profile-safe base URI
     */
    private static String address(ServerSocket listener) {
        return "ws://127.0.0.1:" + listener.getLocalPort();
    }

    /** Answer the JDK WebSocket upgrade and require a credential-free first message.
     * @param listener isolated server
     * @return open connection owned by the caller
     * @throws Exception on handshake or protocol failure
     */
    private static Socket hello(ServerSocket listener) throws Exception { return hello(listener, true); }

    /** Negotiate a loopback socket in streaming or explicit pull mode.
     * @param listener isolated server
     * @param streaming whether the client requests automatic views
     * @return upgraded socket owned by the caller
     * @throws Exception on handshake or protocol failure
     */
    private static Socket hello(ServerSocket listener, boolean streaming) throws Exception {
        var peer = listener.accept();
        try {
            peer.setSoTimeout(5000);
            var input = new java.io.BufferedReader(new java.io.InputStreamReader(peer.getInputStream(), US_ASCII));
            String key = null;
            for (String line; !(line = input.readLine()).isEmpty();) {
                if (line.startsWith("Sec-WebSocket-Key:")) key = line.substring(line.indexOf(':') + 1).strip();
            }
            assertNotNull(key);
            var digest = MessageDigest.getInstance("SHA-1");
            var value = digest.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(US_ASCII));
            String handshake = "HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n"
                    + "Sec-WebSocket-Accept: " + Base64.getEncoder().encodeToString(value) + "\r\n\r\n";
            peer.getOutputStream().write(handshake.getBytes(US_ASCII));
            assertEquals(Wire.greeting(false, streaming, false), read(peer));
            return peer;
        } catch (Exception | AssertionError failure) {
            peer.close();
            throw failure;
        }
    }

    /** Complete the negotiation and read the first account request.
     * @param listener isolated server
     * @param operation expected explicit action
     * @return open connection owned by the caller
     * @throws Exception on handshake or protocol failure
     */
    private static Socket ready(ServerSocket listener, String operation) throws Exception {
        var peer = hello(listener);
        try {
            send(peer, Wire.greeting(true, true, true));
            assertEquals(AccountPacket.command(2, operation, "Testkonto", "Geheim-Test12", "", ""), request(peer));
            return peer;
        } catch (Exception | AssertionError failure) {
            peer.close();
            throw failure;
        }
    }

    /** Read one masked, unfragmented binary message from the JDK client.
     * @param peer accepted connection
     * @return unmasked transport payload
     * @throws IOException on truncated input
     */
    private static Wire read(Socket peer) throws IOException {
        var input = new DataInputStream(peer.getInputStream());
        assertEquals(0x82, input.readUnsignedByte());
        int header = input.readUnsignedByte();
        assertTrue(header >= 128 && header <= 254);
        int size = header == 254 ? input.readUnsignedShort() : header & 127;
        byte[] mask = input.readNBytes(4);
        byte[] bytes = input.readNBytes(size);
        for (int i = 0; i < bytes.length; i++) bytes[i] ^= mask[i % 4];
        return Wire.decode(bytes);
    }

    /** Decode an account command.
     * @param peer accepted connection
     * @return input from the client
     * @throws IOException on malformed data
     */
    private static AccountPacket request(Socket peer) throws IOException {
        var wire = read(peer);
        assertEquals(Wire.Kind.REQUEST, wire.kind());
        return AccountPacket.decode(wire.body().toByteArray());
    }

    /** Send one binary message of at most 65535 bytes.
     * @param peer accepted connection
     * @param wire greeting, control or reply
     * @throws IOException on write failure
     */
    private static void send(Socket peer, Wire wire) throws IOException {
        var output = new DataOutputStream(peer.getOutputStream());
        var bytes = wire.encode();
        assertTrue(bytes.length <= 65535);
        output.writeByte(0x82);
        if (bytes.length < 126) output.writeByte(bytes.length);
        else {
            output.writeByte(126);
            output.writeShort(bytes.length);
        }
        output.write(bytes);
    }

    /** Send a numbered reply under the initial authority.
     * @param peer accepted connection
     * @param response synthetic server result
     * @throws IOException on write failure
     */
    private static void reply(Socket peer, AccountPacket response) throws IOException {
        send(peer, new Wire(Wire.Kind.RESPONSE, 0, 0, 0, 0, ByteString.copyFrom(response.encode())));
    }

    /** Build the test account's current grant.
     * @param id matching request number
     * @param token resume credential
     * @param mandatory require password change
     * @return private account response
     */
    private static AccountPacket account(long id, String token, boolean mandatory) {
        return new AccountPacket(id, 3, "account", "Testkonto", "", "", token, "", mandatory,
                false, false, Roster.EMPTY, null, null);
    }
}
