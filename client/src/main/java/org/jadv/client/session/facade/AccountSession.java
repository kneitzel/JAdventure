package org.jadv.client.session.facade;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jadv.client.render.asset.TerrainImages;
import org.jadv.client.session.CareerView;
import org.jadv.client.session.Login;
import org.jadv.client.session.OutfitSelection;
import org.jadv.client.session.VisitRewards;
import org.jadv.client.session.VisitStory;
import org.jadv.client.session.VisitTrade;
import org.jadv.client.session.VisitWorkshop;
import org.jadv.client.window.ProfileFile;
import org.jadv.client.wizard.WizardVisit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.connection.LocalGameCertificate;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;

/** One game login. Only the render thread applies results, including the periodic authority check. */
@Accessors(fluent = true)
public final class AccountSession implements AutoCloseable {
    /** Available controls depend on the last confirmed state. */
    public enum Page {
        /** Editable address and credentials. */ ENTRY,
        /** A user command is outstanding. */ BUSY,
        /** Only explicit confirmation may transfer ownership. */ OFFER,
        /** Account actions subject to password replacement. */ ACCOUNT,
        /** Current player's authorised character list. */ ROSTER,
        /** Confirmed stay, including initial loading and view repair. */ WORLD,
        /** Price is visible, and the original visit cannot accept gameplay input. */ FARE,
        /** Old private data is hidden while trying the resume credential. */ RECOVERING
    }

    /** Commands admitted by the form and the connection monitor. */
    private enum Operation {
        /** No request in flight. */ IDLE,
        /** Register without signing in. */ REGISTER,
        /** Start an account session. */ LOGIN,
        /** Confirm a takeover. */ TAKE,
        /** Replace the current password. */ PASSWORD,
        /** Load authorised characters. */ ROSTER,
        /** Submit a new name, race and class. */ CREATE,
        /** Bind an existing character outside play. */ SELECT,
        /** Enter the previously selected character. */ ENTER,
        /** Release this character without ending the account session. */ LEAVE,
        /** Request a local transfer or a paid travel quote. */ JOURNEY,
        /** Confirm the exact original trip and fare. */ DEPART,
        /** Present the one-use permit on the authorised target socket. */ ARRIVE,
        /** Ask for a single-use deletion prompt. */ PREPARE_DELETE,
        /** Consume the prompt with an exact name and UUID. */ DELETE,
        /** Withdraw the prompt with a fresh list request. */ KEEP,
        /** Revoke the current binding. */ LOGOUT,
        /** Check existing authority. */ STATE,
        /** Recover one connection. */ RESUME;

        /** Preserve the uncertainty of a write when a reply is lost.
         * @param fallback previous warning for a read or a retry
         * @return message prefix for cancellation or recovery
         */
        String uncertain(String fallback) {
            return switch (this) {
                case PASSWORD -> UNCERTAIN;
                case CREATE, SELECT, DELETE -> ROSTER_UNCERTAIN;
                case ENTER, LEAVE -> "Aufenthalt unbestätigt. ";
                case JOURNEY, DEPART -> "Reise unbestätigt. ";
                case ARRIVE -> "Ankunft unbestätigt. ";
                case REGISTER -> "Registrierung unbestätigt. ";
                case TAKE -> "Übernahme unbestätigt. ";
                case LOGOUT -> "Abmeldung unbestätigt. ";
                default -> fallback;
            };
        }

        /** Map each local intent to its protocol spelling.
         * @return command operation for this exchange
         */
        String command() {
            return switch (this) {
                case KEEP -> "roster";
                case PREPARE_DELETE -> "prepareDelete";
                default -> name().toLowerCase(java.util.Locale.ROOT);
            };
        }
    }

    /** Completion owned exclusively by the future currently installed on the render thread.
     * @param socket candidate or existing connection
     * @param packet correlated reply, absent on failure
     * @param failure local diagnostic without server or exception text
     */
    private record Result(AccountConnection socket, AccountPacket packet, String failure) {}

    /** Authentication scope for read-only commerce reconciliation.
     * @param endpoint validated game address
     * @param account authenticated name on that address
     */
    private record ReceiptAccount(URI endpoint, String account) {}

    /** Delay between authority checks and between reconnects. */
    private static final long INTERVAL = SECONDS.toNanos(2);
    /** Terminal message for expiry or revocation at the authority. */
    private static final String ENDED = "Sitzung beendet. Bitte erneut anmelden.";
    /** A server may already have applied this command when the user stops waiting. */
    private static final String UNCERTAIN = "Passwortwechsel unbestätigt. ";
    /** A character command may have committed even if the acknowledgement was lost. */
    private static final String ROSTER_UNCERTAIN = "Figurenänderung unbestätigt. ";
    /** Known server outage with no input correction required. */
    private static final String UNAVAILABLE = "Dienst nicht verfügbar. Später erneut versuchen.";
    /** Fare supported by this client and the current zone protocol in copper. */
    private static final long TRAVEL_FARE = 1;
    /** Recovery instructions after the server has supplied an arrival endpoint. */
    private static final String ARRIVAL_UNCERTAIN =
            "Ankunft unbestätigt. Am Ziel erneut anmelden. Reise nicht erneut buchen.";
    /** Recovery instructions while the source must resolve the original trip. */
    private static final String TRAVEL_UNCERTAIN =
            "Reise unbestätigt. An der Quelle erneut anmelden. Reise nicht erneut buchen.";
    /** Local address list shared with the previous client. */
    private final Path file;
    /** Maximum duration of a complete recovery, including handshakes, in nanoseconds. */
    private final long window;
    /** Delay before each retry in nanoseconds. */
    private final long retry;
    /** Most recent successful addresses, newest first. */
    @Getter(AccessLevel.PUBLIC)
    private List<String> history;
    /** Current form, including progress and takeover confirmation. */
    @Getter(AccessLevel.PUBLIC)
    private Page page = Page.ENTRY;
    /** Display-safe German feedback for account actions. */
    private String status = "";
    /** Login name retained for correction, never persisted. */
    @Getter(AccessLevel.PUBLIC)
    private String login = "";
    /** Whether credentials must be replaced before character access. */
    @Getter(AccessLevel.PUBLIC)
    private boolean mandatory;
    /** Number of nanoseconds a deletion prompt may remain active from request submission. */
    private final long confirmation;
    /** Deadline for the current preparation, measured with the monotonic clock. */
    private long deleteUntil;
    /** One exact target acknowledged by the server, or null until preparation completes. */
    @Getter(AccessLevel.PUBLIC)
    private Hero deletion;
    /** Whether the creation form should retain the refused input for correction. */
    @Getter(AccessLevel.PUBLIC)
    private boolean creationFailed;
    /** Character fields to compare with the current reply. Contains no login credentials. */
    private Roster requested = Roster.EMPTY;
    /** Last authorised list, retained through a refresh or a refused change. */
    @Getter(AccessLevel.PUBLIC)
    private Roster roster = Roster.EMPTY;
    /** Original source level, journey UUID and character kept across the confirmation or resume. */
    private Roster trip = Roster.EMPTY;
    /** Exact identity before the travel decision, retained across loss of source authority. */
    private Hero traveller;
    /** Expected next level during travel or recovery. */
    private String destinationLevel = "";
    /** Exact next wire visit required for this admission, handoff or departure. */
    private long expectedVisit;
    /** Detached on departure or loss. No old callback can reach a new visit. */
    private WorldVisit visit;
    /** Original character expected on automatic resume, never on a new login. */
    private UUID resuming;
    /** A read-only skill receipt retained only for an automatic resume of the same character. */
    private Struct skillReceipt;
    /** Original read-only collection query from this character life. */
    private Struct claimReceipt;
    /** Original story receipt query retained only across a same-character reconnect. */
    private Struct storyReceipt;
    /** Inventory operation retained while reconnecting, used solely for a read. */
    private Command uncertain;
    /** Validated endpoint bound to this login. */
    private URI address;
    /** Optional trust for just the local server selected on this launch. */
    private final LocalGameCertificate certificate;
    /** Last authenticated account allowed to read retained trade receipts. */
    private ReceiptAccount receiptAccount;
    /** Unresolved read-only commerce keys, indexed by admitted character. */
    private final Map<UUID, VisitTrade.Receipts> outstandingTrade = new java.util.HashMap<>();
    /** Private unresolved workshop lookup for a specific character. */
    private final java.util.Map<UUID, Struct> outstandingWorkshop = new java.util.HashMap<>();
    /** Current session credential, exchanged only on the original endpoint. */
    private String token = "";
    /** Confirmed transport, including an unaccepted offer. */
    private AccountConnection active;
    /** Cancellation fence for a transport still opening or negotiating. */
    private Login.Recovery opening;
    /** Only this future may change the display. Replacing it retires any late result. */
    private CompletableFuture<Result> pending;
    /** Command associated with the current future, never its credentials. */
    private Operation operation = Operation.IDLE;
    /** Next scheduled state check or retry in monotonic nanoseconds. */
    private long due;
    /** Original recovery deadline in monotonic nanoseconds. */
    private long until;
    /** Retain an uncertain password result through the final recovery message. */
    private String warning = "";
    /** Prevent a disposed window from starting another request. */
    private boolean closed;

    /** Read this OS user's local server history without connecting. */
    public AccountSession() {
        this(Path.of(System.getProperty("user.home")));
    }

    /** Read this OS user's history and keep trust for the selected local server in memory.
     * @param certificate optional local origin certificate */
    public AccountSession(LocalGameCertificate certificate) {
        this(Path.of(System.getProperty("user.home")), Duration.ofSeconds(30), Duration.ofNanos(INTERVAL),
                Duration.ofSeconds(60),certificate);
    }

    /** Use the standard recovery policy in a specific profile.
     * @param home OS user home or disposable test home
     */
    public AccountSession(Path home) {
        this(home, Duration.ofSeconds(30), Duration.ofNanos(INTERVAL));
    }

    /** Allow shorter real-time deadlines for loopback checks.
     * @param home isolated home directory
     * @param window entire recovery budget
     * @param retry delay between attempts
     */
    AccountSession(Path home, Duration window, Duration retry) {
        this(home, window, retry, Duration.ofSeconds(60));
    }

    /** Exercise expiry without waiting for the full server interval.
     * @param home isolated home directory
     * @param window entire recovery budget
     * @param retry delay between attempts
     * @param confirmation local deletion budget including the round trip
     */
    AccountSession(Path home, Duration window, Duration retry, Duration confirmation) {
        this(home,window,retry,confirmation,null);
    }

    private AccountSession(Path home, Duration window, Duration retry, Duration confirmation,
                           LocalGameCertificate certificate) {
        this.certificate=certificate;
        this.confirmation = confirmation.toNanos();
        this.window = window.toNanos();
        this.retry = retry.toNanos();
        file = home.resolve(".jadventure").resolve("servers.txt");
        try {
            history = Login.recent(new String(ProfileFile.read(file, 16384), UTF_8).lines().toList());
        } catch (IOException | UnsupportedOperationException ignored) {
            history = List.of();
        }
    }

    /** Locate the same local profile for character-specific equipment shortcuts.
     * @return directory beside the server history
     */
    public Path profile() {
        return file.getParent();
    }

    /** Remember only a successful address. A failed write does not revoke a valid login. */
    private void remember() {
        var entries = new ArrayList<>(history);
        entries.addFirst(address.toString());
        history = Login.recent(entries);
        try {
            ProfileFile.write(file, (String.join("\n", history) + "\n").getBytes(UTF_8));
        } catch (IOException | UnsupportedOperationException ignored) {
            status += " Serverliste konnte nicht gespeichert werden.";
        }
    }

    /** Validate the endpoint before starting a credential-free handshake.
     * @param server edited base URI
     * @param login private account name
     * @param password current or initial password
     * @param register request a new account instead of authenticating
     */
    public void enter(String server, String login, String password, boolean register) {
        if (closed || page != Page.ENTRY) return;
        this.login = login;
        try {
            address = AccountConnection.endpoint(server);
        } catch (IllegalArgumentException invalid) {
            status = "Serveradresse prüfen. Für externe Server wss:// verwenden.";
            return;
        }
        request(register ? Operation.REGISTER : Operation.LOGIN, login, password, "", "");
    }

    /** Transfer control only after a visible offer and explicit confirmation. */
    public void takeover() {
        if (page == Page.OFFER) request(Operation.TAKE);
    }

    /** Submit one replacement, never queued for a retry.
     * @param oldPassword current password
     * @param next replacement password
     */
    public void change(String oldPassword, String next) {
        if (page == Page.ACCOUNT) request(Operation.PASSWORD, "", oldPassword, next, "");
    }

    /** Ask for the authorised list only after satisfying the password requirement. */
    public void list() {
        if ((page == Page.ACCOUNT || page == Page.ROSTER) && !mandatory) request(Operation.ROSTER);
    }

    /** Request a permanent class for a new character. The server owns name and quota checks.
     * @param name proposed public name
     * @param race playable catalogue key
     * @param vocation published class key
     */
    public void create(String name, String race, String vocation) {
        create(name, race, vocation, null);
    }

    /** Request a permanent form alongside the new character's class.
     * @param name proposed public name
     * @param race playable catalogue key
     * @param vocation published class key
     * @param form appearance, or null for a legacy request
     */
    public void create(String name, String race, String vocation, BodyForm form) {
        if (page != Page.ROSTER) return;
        deletion = null;
        if (roster.races().stream().noneMatch(type -> type.id().equals(race))
                || form != null && !form.race().equals(race)) {
            status = "Spielbare Rasse wählen.";
            creationFailed = true;
        } else if (!published(vocation)) {
            status = "Klasse wählen.";
            creationFailed = true;
        } else {
            var normalized = Normalizer.normalize(name.strip(), Normalizer.Form.NFC);
            request(Operation.CREATE, Roster.command(normalized, race, null).choose(vocation).withForm(form));
        }
    }

    /** Check the shared class catalogue.
     * @param key class identifier
     * @return true for a published human class
     */
    private static boolean published(String key) {
        return Vocation.HUMAN.stream().anyMatch(type -> type.key().equals(key));
    }

    /** Confirm a choice without entering the world.
     * @param id character from the current list
     */
    public void select(UUID id) {
        target(Operation.SELECT, id);
    }

    /** Enter only the selection already confirmed by the server.
     * @param vocation published class for an untrained character, empty for an existing class
     */
    public void join(String vocation) {
        if (page != Page.ROSTER || deletion != null) return;
        var selected = hero(roster, roster.selected());
        if (selected == null) {
            status = "Zuerst eine Figur auswählen.";
        } else if (selected.vocation().isEmpty() ? !published(vocation) : !"".equals(vocation)) {
            status = selected.vocation().isEmpty() ? "Klasse wählen." : "Klasse bereits festgelegt.";
        } else {
            request(Operation.ENTER, Roster.command("", "", selected.id()).choose(vocation));
            status = "Welt wird betreten …";
        }
    }

    /** Start travel only from a confirmed world after outstanding mutations settle. */
    public void journey() { journey(false); }

    /** @param returning whether the player chose the authorized personal return */
    public void journey(boolean returning) {
        if (page != Page.WORLD || active.relocating()) return;
        if (returning && (world()==null || !world().returnEnabled())) return;
        if (!validLevel(roster.level()) || !visit.canTravel()) {
            visit.feedback("Erst offene Aktionen abschließen und den Übergang aufsuchen.");
            return;
        }
        trip = Roster.command(UUID.randomUUID().toString(), roster.level(), roster.selected());
        if (returning) trip=trip.choose("return");
        traveller = hero(roster, roster.selected());
        destinationLevel = "";
        visit.forgetItems();
        visit.social().withdraw();
        visit.combat().withdraw();
        request(Operation.JOURNEY, trip);
        status = "Übergang wird geprüft …";
    }

    /** Send the exact priced trip. Local travel never needs this prompt. */
    public void confirmTrip() {
        if (page != Page.FARE || trip == Roster.EMPTY) return;
        request(Operation.DEPART, trip);
        status = "Ziel und Zahlung werden geprüft …";
    }

    /** Return to play after a refusal or a decision to stay at the source. */
    private void remain(String reason) {
        trip = Roster.EMPTY;
        traveller = null;
        destinationLevel = "";
        if (visit == null || !visit.tick()) {
            entry(ENDED);
            return;
        }
        page = Page.WORLD;
        operation = Operation.IDLE;
        visit.feedback(reason);
    }

    /** Withdraw the scene once previously submitted group changes settle. */
    public void leave() {
        if (page != Page.WORLD) return;
        if (visit.pendingGroupChange()) {
            visit.feedback("Erst offene Gruppenaktionen abschließen.");
            return;
        }
        if (visit.rewards().mutating()) {
            visit.feedback("Erst die ausstehende Beute- oder Wiederkehraktion klären.");
            return;
        }
        if (visit.career().mutating() || visit.trade().mutating()) {
            visit.feedback("Erst offene Entwicklungs- oder Handelsaktionen abschließen.");
            return;
        }
        if (visit.workshop().mutating()) {
            visit.deferWorkshopDeparture();
            return;
        }
        if (visit.story().mutating()) {
            visit.feedback("Aufgabenauftrag läuft. Ergebnis oder Beleg prüfen.");
            return;
        }
        visit.story().dismiss();
        visit.forgetItems();
        visit.social().withdraw();
        visit.combat().withdraw();
        visit.career().withdraw();
        visit.rewards().withdraw(false);
        rememberTrade();
        visit.trade().withdraw();
        visit.workshop().withdraw();
        request(Operation.LEAVE);
        status = "Welt wird verlassen …";
    }

    /** Return the approved endpoint for recovery instructions.
     * @return current or last admitted address
     */
    URI destinationAddress() { return address; }

    /** Use the approved target as the entry form's initial server after an uncertain arrival.
     * @return the target address for sign-in, or null during other account flows
     */
    public URI arrivalRecoveryAddress() { return ARRIVAL_UNCERTAIN.equals(status) ? address : null; }

    /** Read the most recent feedback for the active screen.
     * @return locally authored message
     */
    public String status() {
        return page == Page.WORLD ? visit.status() : status;
    }

    /** Inspect the receiver's personal reconstruction.
     * @return complete confirmed view or null outside an active release
     */
    public Play world() {
        return page == Page.WORLD && !active.relocating() ? visit.world() : null;
    }

    /** Obtain the current personal reward view and schedule a bounded read if needed.
     * @param now monotonic display time
     * @param visible whether the panel is visible
     * @param attached whether the panel remains in an open tab
     * @return this character's current reward controller or null during loss
     */
    public VisitRewards rewards(long now, boolean visible, boolean attached) {
        if (world() == null) return null;
        visit.pollRewards(now, visible, attached);
        return visit.rewards();
    }

    /** Submit a personal reward or life decision through this visit.
     * @param choice exact action and selection
     * @return whether it was retained for dispatch
     */
    public boolean chooseReward(Struct choice) {
        return page == Page.WORLD && visit.chooseReward(choice);
    }

    /** @param corpse personally identified defeated observation selected in this visit
     * @return whether the corpse's personal claims may be requested */
    public boolean inspectCorpse(Actor corpse) { return world()!=null && visit.inspectCorpse(corpse); }

    /** Check the current server-advertised flag in this character's reconstructed stream.
     * @return whether to offer the separate inspection window
     */
    public boolean wizardAvailable() {
        if (page != Page.WORLD || active == null || active.inputClosed() || active.revoked()) return false;
        var frame = active.latest();
        return frame != null && frame.wizard();
    }

    /** Attach a local inspection to the current account and its existing wire.
     * @return new inspection, or null without an eligible playing character
     */
    public WizardVisit wizardInspection() {
        if (!wizardAvailable() || roster.selected() == null) return null;
        var frame = active.latest();
        if (frame == null || !frame.wizard()) return null;
        var hero = hero(roster, roster.selected());
        var self = hero == null ? null : WorldVisit.self(hero, frame.play());
        return self == null ? null : new WizardVisit(active, roster.selected(), profile(), new Point(self.x(), self.y()));
    }

    /** Verify ownership before accepting or drawing a privileged completion.
     * @param inspection earlier window request
     * @return whether the game is still in the owning visit
     */
    public boolean owns(WizardVisit inspection) {
        return page == Page.WORLD && inspection.current(active);
    }

    /** Refresh the current combat selection and the visible personal tools.
     * @param now monotonic display time in nanoseconds
     * @param selected current personal observation, null without a target
     * @param battle whether to read combat state
     * @param skills whether to read ability sources
     */
    public void pollCombat(long now, Actor selected, boolean battle, boolean skills) {
        if (page == Page.WORLD) visit.pollCombat(now, selected, battle, skills);
    }

    /** Read current exchange terms while the corresponding tool is open.
     * @param now monotonic display time
     */
    public void pollExchange(long now) {
        if (page == Page.WORLD) visit.pollExchange(now);
    }

    /** Send an explicit private commerce action.
     * @param order exact action, proposal or receipt address
     * @return whether it entered the shared visit channel
     */
    public boolean trade(Struct order) { return page == Page.WORLD && visit.trade(order); }

    /** Read the latest merchant offers while the contact still applies.
     * @return current menu or null
     */
    public Struct merchant() { return world() == null ? null : visit.trade().menu(); }

    /** Read the priced cart currently eligible for confirmation.
     * @return current quote or null
     */
    public Struct cartQuote() { return world() == null ? null : visit.trade().quote(); }

    /** Prevent draft edits while the server is pricing or confirming them.
     * @return whether a merchant request is active
     */
    public boolean cartBusy() { return page == Page.WORLD && visit.trade().cartBusy(); }

    /** Invalidate an existing quote when the player edits its draft. */
    public void editCart() {
        if (page == Page.WORLD) visit.trade().editCart();
    }

    /** Obtain the current private terms associated with a still visible partner.
     * @return latest exchange release or null
     */
    public Struct exchange() { return world() == null ? null : visit.trade().exchange(); }

    /** Show merchant feedback without exposing transport diagnostics.
     * @return current invitation, preview or booking status
     */
    public String marketStatus() { return page == Page.WORLD ? visit.trade().marketStatus() : ""; }

    /** Check whether the current visit has an authorised story controller.
     * @return private controller or null during withdrawal
     */
    public VisitStory story() { return world() == null ? null : visit.story(); }

    /** Refresh the current journal page while a story tool is visible.
     * @param now monotonic display time
     * @param visible whether a book tool is active
     */
    public void pollStory(long now, boolean visible) {
        if (world() != null) visit.pollStory(now, visible);
    }

    /** Send an exact private choice or read to the current visit.
     * @param command selected operation
     * @return whether the connection accepted the request
     */
    public boolean story(Struct command) { return world() != null && visit.story(command); }

    /** Show distinct results for an explicitly selected exchange.
     * @return current exchange notice
     */
    public String exchangeStatus() { return page == Page.WORLD ? visit.trade().exchangeStatus() : ""; }

    /** Read receipt keys for the current character only.
     * @return unresolved merchant and exchange identifiers, possibly both empty
     */
    public VisitTrade.Receipts tradeReceipts() {
        return page == Page.WORLD ? visit.trade().receipts() : new VisitTrade.Receipts("", "", 0, false);
    }

    /** Save only private lookup addresses before transport or visit replacement. */
    private void rememberTrade() {
        var keys = visit.trade().receipts();
        if (keys.present()) outstandingTrade.put(roster.selected(), keys);
        else outstandingTrade.remove(roster.selected());
    }

    /** Obtain the authorised workshop for the current character.
     * @return visit-scoped controller, or null during withdrawal
     */
    public VisitWorkshop workshop() { return world() == null ? null : visit.workshop(); }

    /** Dispatch one exact displayed offer or receipt.
     * @param order local workshop intent
     * @return whether the visit admitted it
     */
    public boolean workshop(Struct order) { return page == Page.WORLD && visit.workshop(order); }

    /** Retain only the authenticated character's exact lookup before replacing the connection. */
    private void rememberWorkshop() {
        var lookup = visit.workshop().receipt();
        if (lookup != null) outstandingWorkshop.put(roster.selected(), lookup);
        else outstandingWorkshop.remove(roster.selected());
    }

    /** Obtain the latest combat release after rechecking the recipient.
     * @return personal combat state or null while unavailable
     */
    public Struct battle() {
        return world() == null ? null : visit.combat().battle();
    }

    /** Read confirmed sources and resource balances.
     * @return private skill state or null while unavailable
     */
    public Struct skills() {
        return world() == null ? null : visit.combat().skills();
    }

    /** Request exactly one skill activation.
     * @param request immutable choice including its unique request key
     * @param selected original personal observation, null without a target
     * @return whether the visit accepted the choice for delivery
     */
    public boolean cast(Struct request, Actor selected) {
        return page == Page.WORLD && visit.cast(request, selected);
    }

    /** Discard an unsent choice on cancellation or restored friendly protection. */
    public void cancelCast() {
        if (page == Page.WORLD) visit.combat().cancelCast();
    }

    /** Check whether the player already has an outstanding activation.
     * @return true for a queued or dispatched cast in the current release
     */
    public boolean casting() {
        return world() != null && visit.combat().casting();
    }

    /** Keep ability feedback independent of subsequent tool reads.
     * @return locally authored feedback, empty outside the current release
     */
    public String combatStatus() {
        return world() == null ? "" : visit.combat().status();
    }

    /** Refresh the selected path and attribute preview in the active visit.
     * @param selection displayed choice
     * @param now monotonic render time
     */
    public void pollCareer(CareerView.Selection selection, long now) {
        if (page == Page.WORLD) visit.pollCareer(selection, now);
    }

    /** Read the exact class preview from the current visit.
     * @param selection displayed choice
     * @return currently confirmed preview or null
     */
    public CareerView career(CareerView.Selection selection) {
        return page == Page.WORLD ? visit.careerView(selection) : null;
    }

    /** Confirm a class or training command once.
     * @param command displayed action
     * @return whether the active visit admitted it
     */
    public boolean career(CareerView.Command command) {
        return page == Page.WORLD && visit.career(command);
    }

    /** Read approved training progress only within the same visit.
     * @return current step or null
     */
    public CareerView.Practice practice() {
        return world() == null ? null : visit.career().practice();
    }

    /** Surface pending mutations to the career tool.
     * @return whether a change or practice step is awaiting a reply
     */
    public boolean careerMutation() {
        return world() != null && visit.career().mutating();
    }

    /** Read player feedback only within the current visit.
     * @return local class status or empty
     */
    public String careerStatus() {
        return world() == null ? "" : visit.career().status();
    }

    /** Allow one periodic group and chat read in a confirmed world.
     * @param now monotonic display time in nanoseconds
     */
    public void pollSocial(long now) {
        if (page == Page.WORLD) visit.pollSocial(now);
    }

    /** Submit one group or chat action without waiting for its answer.
     * @param intent immutable fields selected by the player
     * @return local admission only, false if the draft must be retained
     */
    public boolean social(Struct intent) {
        return social(intent, null);
    }

    /** Keep an observation-bound command tied to its original target.
     * @param intent selected social action
     * @param observed original released actor, null for a free name or untargeted action
     * @return whether the command entered the local queue
     */
    public boolean social(Struct intent, org.jadv.protocol.message.Actor observed) {
        return page == Page.WORLD && visit.social(intent, observed);
    }

    /** Distinguish handover to a new reply from a confirmed withdrawal.
     * @return true while this view still has a previous reply and a replacement in flight
     */
    public boolean replacingGroup() {
        return world() != null && visit.social().replacing();
    }

    /** Check group permission again immediately before display.
     * @return complete personal reply including the logging notice, or null without authority
     */
    public Struct group() {
        return world() == null ? null : visit.social().group();
    }

    /** Inspect this visit's live conversation without consuming it.
     * @return immutable snapshot of the last hundred lines at most
     */
    public List<Struct> messages() {
        return page == Page.WORLD ? visit.social().messages() : List.of();
    }

    /** Keep group feedback separate from motion and inventory results.
     * @return local status or an empty string outside a visit
     */
    public String socialStatus() {
        return page == Page.WORLD ? visit.social().status() : "";
    }

    /** Consume one completed group or chat outcome on the display thread.
     * @return a local result or empty if nothing is waiting
     */
    public String socialResult() {
        return page == Page.WORLD ? visit.social().result() : "";
    }

    /** Update the desired viewport without changing the actor's destination.
     * @param free detached camera centre, null for follow
     */
    public void look(Point free) {
        if (page == Page.WORLD) visit.look(free);
    }

    /** Reframe the same personal release for the scene and exploration tool.
     * @param centre camera centre or null for the issued viewport
     * @return bounded window or null outside an active release
     */
    public Patch window(Point centre) {
        return page == Page.WORLD ? visit.window(centre) : null;
    }

    /** Read only server-defined versions available for the current personal window.
     * @return immutable version descriptions or an empty map after withdrawal
     */
    public Map<Character, Surface> surfaces() {
        return page == Page.WORLD ? visit.surfaces() : Map.of();
    }

    /** @return image samples from the current ordinary release only */
    public Map<Character, TerrainImages.Sample> terrainImages() {
        return page == Page.WORLD ? visit.images() : Map.of();
    }

    /** @return ordinary terrain fallback diagnostic, empty without a visible failure */
    public String imageNotice() {
        return page == Page.WORLD ? visit.imageNotice() : "";
    }

    /** Identify the original inventory intent during settlement, including automatic resume.
     * @return pending intent or null after settlement, departure or session loss
     */
    public Command uncertain() {
        return visit == null ? uncertain : visit.uncertain();
    }

    /** Read a historical inventory result without changing current ownership.
     * @return correlated receipt, absent outside this visit or before confirmation
     */
    public InventoryResult receipt() {
        return world() == null ? null : visit.receipt();
    }

    /** Detect an intervening change of inventory, location or smith contact.
     * @return count for the displayed context on this connection, zero outside an active visit
     */
    public long itemChanges() {
        return page == Page.WORLD ? visit.itemChanges() : 0;
    }

    /** Report an exhausted automatic retry separately from ordinary progress.
     * @return true if the pending order needs an explicit lookup
     */
    public boolean needsLookup() {
        return page == Page.WORLD && visit.needsLookup();
    }

    /** Request a read of the original key without issuing a second order.
     * @return whether a manual retry was admitted
     */
    public boolean retryReceipt() {
        return page == Page.WORLD && visit.retryReceipt();
    }

    /** Select the authorized ground row under the current pointer. */
    public void hoverGround(String item) {
        if (visit!=null) visit.hoverGround(item);
    }

    /** @return only the current hovered item comparison released for this visit */
    public Struct groundComparison() { return world()==null?null:visit.groundComparison(); }

    /** Request one private snapshot for the open tool.
     * @return whether the read entered the current visit's queue
     */
    public boolean readItems() {
        return page == Page.WORLD && visit.readItems();
    }

    /** Inspect the last private snapshot while its release, position and revision still match.
     * @return approved personal details or null outside their original context
     */
    public Struct items() {
        return page == Page.WORLD ? visit.items() : null;
    }

    /** Read the latest time-sensitive details within their original lifetime.
     * @param now monotonic display time
     * @return current values or null if delayed, superseded or withdrawn
     */
    public Struct recentItems(long now) {
        return page == Page.WORLD ? visit.recentItems(now) : null;
    }

    /** Discard displayed details and any pending read, leaving settlement independent. */
    public void forgetItems() {
        if (visit != null) visit.forgetItems();
    }

    /** Use a named equipment set only during the current admission.
     * @param selection name and revision chosen at the trainer
     * @return whether the request was queued
     */
    public boolean outfit(OutfitSelection selection) {
        return page == Page.WORLD && visit.outfit(selection);
    }

    /** Check whether the trainer has replied to the latest save.
     * @return true while the save request is still in flight
     */
    public boolean saving() {
        return page == Page.WORLD && visit.saving();
    }

    /** Request a conditional item change or confirmed loss.
     * @param order conditional operation selected in the tool
     * @return whether this visit admitted the conditional operation
     */
    public boolean manage(ItemOrder order) {
        return page == Page.WORLD && visit.manage(order);
    }

    /** Queue a single intention.
     * @param intent input without any player identity
     * @return whether the current visit accepted the command
     */
    public boolean play(Command intent) {
        return page == Page.WORLD && visit.play(intent);
    }

    /** Queue a click on a specific displayed instance.
     * @param intent pickup or equipment action
     * @param displayed personal view the player acted on
     * @return whether the exact selection was still actionable
     */
    public boolean item(Command intent, Play displayed) {
        return page == Page.WORLD && visit.item(intent, displayed);
    }

    /** Recheck a directed attack at admission to the ordered stream.
     * @param selected personal observation chosen by the player
     * @param repeat whether to continue until released
     * @return whether the attack entered the current visit's queue
     */
    public boolean strike(Actor selected, boolean repeat) {
        return page == Page.WORLD && visit.strike(selected, repeat);
    }

    /** Interrupt an active spell or charge even when the regular request slots are full. */
    public void interruptSpell() {
        if (page == Page.WORLD) visit.interruptSpell();
    }

    /** Release held movement and attacks on this visit only, including during view repair. */
    public void stop() {
        if (page == Page.WORLD) visit.stop();
    }

    /** Resolve an input independently of superseding displayed replies.
     * @param intent original action instance
     * @return whether the current visit is still waiting for its answer
     */
    public boolean pending(Command intent) {
        return intent != null && (intent == uncertain() || page == Page.WORLD && visit.pending(intent));
    }

    /** Consume the most recent local or server rejection once.
     * @return safe feedback or an empty string outside a visit or without a rejection
     */
    public String rejection() {
        return page == Page.WORLD ? visit.rejection() : "";
    }

    /** Compare before reusing a scene or selection across game ticks.
     * @return cumulative authority changes on this socket, or zero when disconnected
     */
    public long invalidations() {
        return active == null ? 0 : active.invalidations();
    }

    /** Inspect only the active transport.
     * @return anonymous counters or null when disconnected
     */
    public AccountConnection.Statistics statistics() {
        return active == null ? null : active.statistics();
    }

    /** Request a separate, time-limited confirmation for one character.
     * @param id character from the current list
     */
    public void prepareDelete(UUID id) {
        target(Operation.PREPARE_DELETE, id);
    }

    /** Only offer identities from this binding's last released list.
     * @param action choice or deletion preparation
     * @param id proposed identity
     */
    private void target(Operation action, UUID id) {
        if (page != Page.ROSTER) return;
        deletion = null;
        creationFailed = false;
        if (hero(roster, id) == null) {
            status = "Figur nicht verfügbar. Liste aktualisieren.";
            return;
        }
        if (action == Operation.PREPARE_DELETE) deleteUntil = System.nanoTime() + confirmation;
        request(action, Roster.command("", "", id));
    }

    /** Find a character by its permanent identity.
     * @param list authorised roster
     * @param id proposed identity
     * @return the owned character or null when absent
     */
    private static Hero hero(Roster list, UUID id) {
        return list.heroes().stream().filter(item -> item.id().equals(id)).findFirst().orElse(null);
    }

    /** Confirm only a live prompt. The request consumes it before the worker starts. */
    public void delete() {
        expireDeletion();
        if (page == Page.ROSTER && deletion != null) {
            request(Operation.DELETE, Roster.command(deletion.name(), "", deletion.id()));
        }
    }

    /** Clear the local prompt and consume the server preparation by reading the actual list. */
    public void keep() {
        if (page == Page.ROSTER && deletion != null) request(Operation.KEEP);
    }

    /** Expire even if the display paused between painting the prompt and accepting input. */
    private void expireDeletion() {
        if (deletion != null && System.nanoTime() - deleteUntil >= 0) {
            deletion = null;
            status = "Bestätigung abgelaufen. Löschen erneut anfordern.";
        }
    }

    /** Withdraw every piece of private character state together. */
    private void clearRoster() {
        roster = Roster.EMPTY;
        requested = Roster.EMPTY;
        deletion = null;
        creationFailed = false;
    }

    /** Leave the character list without changing the account binding. */
    public void back() {
        if (page != Page.ROSTER || deletion != null) return;
        clearRoster();
        page = Page.ACCOUNT;
        status = "Angemeldet.";
    }

    /** End the current account binding or refuse an outstanding takeover offer. */
    public void logout() {
        if (page == Page.ACCOUNT || page == Page.ROSTER || page == Page.OFFER) request(Operation.LOGOUT);
    }

    /** Discard every pending completion before allowing another login. */
    public void cancel() {
        if (page == Page.FARE) {
            remain("Reise abgebrochen.");
            return;
        }
        if (page == Page.OFFER) {
            logout();
            return;
        }
        if (operation == Operation.ARRIVE) {
            entry(ARRIVAL_UNCERTAIN);
        } else if (trip != Roster.EMPTY) {
            entry(TRAVEL_UNCERTAIN);
        } else {
            String outcome = operation.uncertain(warning);
            entry(outcome.isEmpty() ? "Abgebrochen." : outcome + "Bitte erneut anmelden.");
        }
    }

    /** Interrupt the live transport without signing out, exercising normal loss detection. */
    public void disconnect() {
        deletion = null;
        if (active != null) active.close();
    }

    /** Invalidate pending work and close all owned transports on disposal. */
    @Override public void close() {
        closed = true;
        entry("");
    }

    /** Send an account command that requires no credentials.
     * @param action requested operation
     */
    private void request(Operation action) {
        request(action, "", "", "", "");
    }

    /** Build a character command without attaching any credentials or client lists.
     * @param action requested operation
     * @param data submitted character fields
     */
    private void request(Operation action, Roster data) {
        request(action, AccountPacket.command(0, action.command(), "", "", "", "").withRoster(data));
    }

    /** Start one user command, scheduled retry or background status check.
     * A user command may supersede a read. AccountConnection orders exchanges on the same socket.
     * @param action current operation
     * @param name account identifier when entering
     * @param password current password
     * @param next replacement password
     * @param credential resume token
     */
    private void request(Operation action, String name, String password, String next, String credential) {
        request(action, AccountPacket.command(0, action.command(), name, password, next, credential));
    }

    /** Install only this completion. A background authority check leaves a live prompt untouched.
     * @param action purpose of the pending exchange
     * @param packet unnumbered command
     */
    private void request(Operation action, AccountPacket packet) {
        operation = action;
        requested = packet.roster();
        if (operation != Operation.STATE && operation != Operation.RESUME) {
            if (operation == Operation.LOGOUT) clearRoster();
            deletion = null;
            creationFailed = false;
            page = Page.BUSY;
            status = "Verbindung wird geprüft …";
        }
        var socket = active;
        expectedVisit = socket == null ? 1 : socket.visit() + 1;
        var endpoint = address;
        var attempt = socket == null ? new Login.Recovery() : null;
        opening = attempt;
        long deadline = operation == Operation.RESUME ? until : System.nanoTime() + SECONDS.toNanos(30);
        pending = CompletableFuture.supplyAsync(() -> exchange(socket, endpoint, attempt, deadline, packet),
                Thread::startVirtualThread);
    }

    /** Negotiate version and mandatory features on every new socket before sending any credentials.
     * @param socket existing accepted connection or null
     * @param endpoint validated origin
     * @param attempt cancellation scope for a new transport
     * @param deadline latest permitted credential submission in monotonic nanoseconds
     * @param packet one account command
     * @return correlated response or a fixed diagnostic
     */
    private Result exchange(AccountConnection socket, URI endpoint, Login.Recovery attempt,
                            long deadline, AccountPacket packet) {
        String failure = "Server nicht erreichbar. Adresse und Zertifikat prüfen.";
        try {
            if (attempt != null) {
                attempt.check(deadline);
                socket = new AccountConnection(endpoint, true,certificate);
                attempt.opened(socket::close);
                attempt.check(deadline);
                failure = "Serverbegrüßung fehlgeschlagen. Protokollversion und Pflichtfunktionen prüfen.";
                var hello = socket.send("hello");
                if (!hello.operation().equals("ready")) return new Result(socket, null, failure);
                if (packet.operation().equals("register") && !hello.registration()) {
                    return new Result(socket, null, "Registrierung geschlossen.");
                }
                attempt.check(deadline);
            }
            failure = "Verbindung unterbrochen. Bitte erneut anmelden.";
            var response = switch (packet.operation()) {
                case "arrive" -> socket.arrive(packet.token(), packet.roster());
                case "depart" -> socket.depart(packet.roster(), TRAVEL_FARE);
                default -> packet.roster().equals(Roster.EMPTY)
                        ? socket.send(packet.operation(), packet.login(), packet.password(), packet.replacement(), packet.token())
                        : socket.send(packet.operation(), packet.roster());
            };
            return new Result(socket, response, "");
        } catch (IOException | RuntimeException unavailable) {
            if (attempt != null) attempt.cancel();
            return new Result(socket, null, failure);
        }
    }

    /** Apply only the current completion. Never wait for a request or a retry on the display thread. */
    public void tick() {
        if (closed || page == Page.ENTRY) return;
        expireDeletion();
        long now = System.nanoTime();
        if (page == Page.RECOVERING && now - until >= 0) {
            entry(trip != Roster.EMPTY ? TRAVEL_UNCERTAIN : warning + "Frist abgelaufen. Bitte erneut anmelden.");
            return;
        }
        if (active != null && active.revoked()) {
            entry(ENDED);
            return;
        }
        if (active!=null && active.relocating() && !active.inputClosed()) {
            var arrived=active.relocationDetail();
            if (arrived!=null) relocated(arrived);
            return;
        }
        if (pending != null && pending.isDone()) {
            var result = pending.join();
            pending = null;
            opening = null;
            active = result.socket();
            if (active != null && active.revoked()) entry(warning + ENDED);
            else if (result.packet() == null) failed(result.failure());
            else {
                accept(result.packet());
                if (pending == null) {
                    requested = Roster.EMPTY;
                    operation = Operation.IDLE;
                    if (active != null && active.inputClosed()) failed(ENDED);
                }
            }
            return;
        }
        if (active != null && active.inputClosed() && operation != Operation.LOGOUT) {
            failed("Verbindung unterbrochen. Bitte erneut anmelden.");
            return;
        }
        if (page == Page.WORLD) {
            if (!visit.tick()) entry(ENDED);
            return;
        }
        if (pending != null || now - due < 0) return;
        if (page == Page.RECOVERING) request(Operation.RESUME, "", "", "", token);
        else if (page == Page.ACCOUNT || page == Page.ROSTER) request(Operation.STATE);
    }

    /** @param arrived server-issued visit and optional public destination caption */
    private void relocated(AccountConnection.Relocation arrived) {
        if (visit!=null) {
            skillReceipt=visit.combat().receipt();
            claimReceipt=visit.rewards().receipt();
            storyReceipt=visit.story().receipt();
            rememberTrade();
            rememberWorkshop();
        }
        pending=null;
        requested=Roster.EMPTY;
        expectedVisit=active.visit();
        resuming=roster.selected();
        operation=Operation.RESUME;
        acceptRoster(arrived.roster());
        if (page==Page.WORLD) {
            if (arrived.notice().isBlank()) visit.feedback("Instanz beendet. Zurück am Eintrittsort.");
            else visit.arrivalCaption(arrived.notice());
        }
        operation=Operation.IDLE;
        resuming=null;
    }

    /** Schedule recovery once, preserving the original deadline and uncertain password outcome.
     * @param failure fallback for a transport with no resumable account
     */
    private void failed(String failure) {
        if (operation == Operation.ARRIVE) {
            entry(ARRIVAL_UNCERTAIN);
        } else if (operation == Operation.LOGOUT) {
            entry("Abmeldung unbestätigt. Verbindung getrennt.");
        } else if (token.isEmpty()) {
            entry(page == Page.OFFER || operation == Operation.TAKE ? ENDED : failure);
        } else {
            if (visit != null) {
                resuming = roster.selected();
                uncertain = visit.uncertain();
                skillReceipt = visit.combat().receipt();
                claimReceipt = visit.rewards().receipt();
                storyReceipt = visit.story().receipt();
                rememberTrade();
                rememberWorkshop();
            }
            release();
            long now = System.nanoTime();
            if (page != Page.RECOVERING) {
                warning = operation.uncertain("");
                until = now + window;
                page = Page.RECOVERING;
            }
            due = now + retry;
            status = warning + "Verbindung unterbrochen. Wiederanschluss läuft …";
        }
    }

    /** Match replies against the action, keeping account grants separate from takeover offers.
     * @param reply matching numbered response
     */
    private void accept(AccountPacket reply) {
        String answer = reply.operation();
        due = System.nanoTime() + INTERVAL;
        if (operation == Operation.REGISTER && answer.equals("registered")) {
            entry("Konto erstellt. Bitte anmelden.");
            remember();
        } else if (operation == Operation.LOGIN && answer.equals("offer")) {
            page = Page.OFFER;
            status = "Eine Übernahme beendet die Steuerung im anderen Fenster.";
        } else if (operation == Operation.TAKE && answer.equals("waiting")) {
            page = Page.OFFER;
            status = "Übernahme noch nicht möglich. Bitte erneut versuchen.";
        } else if (operation == Operation.LOGOUT && answer.equals("signedOut")) {
            entry("Abgemeldet.");
        } else if ((operation == Operation.RESUME || operation == Operation.JOURNEY || operation == Operation.DEPART) && answer.equals("resync")) {
            failed("");
        } else if (answer.equals("fare") && operation == Operation.JOURNEY
                && trip != Roster.EMPTY && active.visit() == expectedVisit - 1 && Long.toString(TRAVEL_FARE).equals(reply.message())
                && !oppositeLevel(trip.race()).isEmpty()) {
            destinationLevel = oppositeLevel(trip.race());
            page = Page.FARE;
            status = "Reisepreis · " + TRAVEL_FARE + " Kupfer";
        } else if (answer.equals("destination") && (operation == Operation.DEPART || operation == Operation.RESUME
                || operation == Operation.LOGIN)) {
            transfer(reply);
        } else if (answer.equals("roster") && operation != Operation.RESUME
                && !mandatory && !reply.change() && !token.isEmpty()) {
            acceptRoster(reply.roster());
        } else if (answer.equals("account") && login.equals(reply.login())) {
            account(reply);
        } else if (answer.equals("error")) {
            refused(reply.message());
        } else {
            entry(warning + ENDED);
        }
    }

    /** End source authority and present the server's one-use permit only at its approved target.
     * @param reply matching departure or recovery result on the current socket
     */
    private void transfer(AccountPacket reply) {
        var handoff = reply.roster();
        try {
            boolean fresh = operation == Operation.LOGIN;
            if (handoff.selected() == null || !ItemOrder.canonical(handoff.name())
                    || reply.token().isEmpty() || reply.change()
                    || !handoff.level().isEmpty() && oppositeLevel(handoff.level()).isEmpty()
                    || !fresh && (trip == Roster.EMPTY || !trip.selected().equals(handoff.selected())
                    || !trip.name().equals(handoff.name())
                    || !handoff.level().isEmpty() && !destinationLevel.equals(handoff.level())))
                throw new IllegalArgumentException("Unpassende Reise");
            address = active.destination(reply.message());
            if (fresh) {
                trip = handoff;
                destinationLevel = handoff.level();
            }
        } catch (IllegalArgumentException unsafe) {
            entry("Reiseziel unbestätigt. Am vorgesehenen Ziel erneut anmelden.");
            return;
        }
        resuming = trip.selected();
        disconnect();
        active = null;
        visit = null;
        token = "";
        request(Operation.ARRIVE, AccountPacket.command(0, "arrive", "", "", "", reply.token()).withRoster(handoff));
        status = "Ankunft am Ziel wird geprüft …";
    }

    /** @param level server-provided level key
     * @return true for a syntactically valid published or built-in level key */
    private static boolean validLevel(String level) {
        return level.matches("[a-z0-9-]{1,48}");
    }

    /** Resolve the other side of a supported crossing.
     * @param level current level or the published side of a pending trip
     * @return the other level, or an empty identifier for an unsupported route
     */
    private static String oppositeLevel(String level) {
        return switch (level) {
            case "drachenwiese" -> "grenzland";
            case "grenzland" -> "drachenwiese";
            default -> "";
        };
    }

    /** Publish only an unambiguous answer to the current command. The preparation response
     * uses selected for the deletion target and omits the configured limit. Neither replaces
     * the binding's actual selection or capacity.
     * @param data account-scoped response from the current socket
     */
    private void acceptRoster(Roster data) {
        var races = data.races().stream().filter(type -> BodyForm.defaultFor(type.id()).available(type)).toList();
        var heroes = data.heroes().stream().filter(item -> races.stream().anyMatch(type -> item.form().available(type)
                && item.race().equals(type.id()))
                && (item.vocation().isEmpty() || published(item.vocation()))).toList();
        var next = new Roster("", "", data.selected(), heroes, races, data.level(), "", data.limit());
        boolean travelling = operation == Operation.JOURNEY || operation == Operation.ARRIVE;
        boolean entering = operation == Operation.ENTER || operation == Operation.TAKE || operation == Operation.RESUME || travelling;
        boolean transition = entering || operation == Operation.LEAVE;
        if (transition && active.visit() != expectedVisit
                || data.races().isEmpty() || data.form() != null || data.limit() < 1 || data.limit() > 25
                || races.stream().map(type -> type.id()).distinct().count() != races.size()
                || data.heroes().stream().map(Hero::id).distinct().count() != data.heroes().size()
                || data.selected() != null && hero(next, data.selected()) == null
                || !confirmed(data, next)) {
            if (operation == Operation.ARRIVE) entry(ARRIVAL_UNCERTAIN);
            else if (transition) entry(ENDED);
            else refused("");
            return;
        }
        page = Page.ROSTER;
        if (operation == Operation.PREPARE_DELETE) {
            deletion = hero(next, requested.selected());
            status = "Löschen bestätigen oder Figur behalten.";
            expireDeletion();
            return;
        }
        roster = next;
        outstandingTrade.keySet().removeIf(id -> hero(data, id) == null);
        outstandingWorkshop.keySet().removeIf(id -> hero(data, id) == null);
        if (entering) {
            page = Page.WORLD;
            boolean arrived = travelling || operation == Operation.RESUME && (destinationLevel.equals(next.level())
                    || trip != Roster.EMPTY && !trip.race().equals(next.level()));
            String message = arrived ? "Reiseziel erreicht."
                    : operation == Operation.RESUME ? "Verbindung wiederhergestellt." : "Welt betreten.";
            visit = new WorldVisit(active, hero(next, next.selected()), uncertain, message, profile());
            if (operation == Operation.RESUME) {
                visit.combat().recover(skillReceipt);
                visit.rewards().recover(claimReceipt);
                visit.story().recover(storyReceipt);
            }
            visit.trade().recover(outstandingTrade.remove(next.selected()));
            visit.workshop().recover(outstandingWorkshop.remove(next.selected()));
            trip = Roster.EMPTY;
            traveller = null;
            destinationLevel = "";
            return;
        }
        visit = null;
        status = switch (operation) {
            case CREATE -> "Figur erstellt.";
            case SELECT -> "Figur ausgewählt.";
            case DELETE -> "Figur gelöscht.";
            case KEEP -> "Figur behalten.";
            case LEAVE -> "Welt verlassen.";
            default -> "Spielfiguren geladen.";
        };
    }

    /** Require the requested change in the returned list before acknowledging it.
     * @param data unfiltered answer, used to verify actual removal
     * @param next characters eligible for display and selection
     * @return whether the server confirmed this operation and exact target
     */
    private boolean confirmed(Roster data, Roster next) {
        return switch (operation) {
            case ROSTER, KEEP -> true;
            case ENTER -> {
                var selected = hero(roster, requested.selected());
                var trained = selected.vocation().isEmpty()
                        ? new Hero(selected.id(), selected.name(), selected.race(), requested.vocation(), selected.form()) : selected;
                yield !next.level().isBlank() && selected.id().equals(next.selected())
                        && trained.equals(hero(next, next.selected()));
            }
            case JOURNEY, ARRIVE -> trip != Roster.EMPTY && trip.selected().equals(next.selected())
                    && validLevel(next.level()) && !trip.race().equals(next.level())
                    && (destinationLevel.isEmpty() || destinationLevel.equals(next.level()))
                    && (traveller == null ? operation == Operation.ARRIVE && published(hero(next, next.selected()).vocation())
                    : traveller.equals(hero(next, next.selected())));
            case LEAVE -> roster.selected().equals(next.selected())
                    && hero(roster, roster.selected()).equals(hero(next, next.selected()));
            case TAKE, RESUME -> next.selected() != null && !next.level().isBlank()
                    && (resuming == null || resuming.equals(next.selected()))
                    && published(hero(next, next.selected()).vocation());
            case CREATE -> next.heroes().stream().anyMatch(item -> hero(roster, item.id()) == null
                    && item.name().equals(requested.name()) && item.race().equals(requested.race())
                    && item.vocation().equals(requested.vocation())
                    && item.form() == (requested.form() == null ? BodyForm.defaultFor(requested.race()) : requested.form()));
            case SELECT, PREPARE_DELETE -> requested.selected().equals(next.selected())
                    && hero(roster, requested.selected()).equals(hero(next, next.selected()));
            case DELETE -> hero(data, requested.selected()) == null
                    && roster.heroes().stream().filter(item -> !item.id().equals(requested.selected()))
                    .allMatch(item -> item.equals(hero(next, item.id())));
            default -> false;
        };
    }

    /** Authorise account actions without ever reusing the token of a previous binding.
     * @param reply server-confirmed account flags and optional new session credential
     */
    private void account(AccountPacket reply) {
        mandatory = reply.change();
        switch (operation) {
            case LOGIN, TAKE, RESUME, ARRIVE -> {
                if (reply.token().isEmpty()) {
                    entry(operation == Operation.ARRIVE ? ARRIVAL_UNCERTAIN : warning + ENDED);
                    return;
                }
                if (operation == Operation.ARRIVE && (mandatory || reply.roster().equals(Roster.EMPTY))) {
                    entry(ARRIVAL_UNCERTAIN);
                    return;
                }
                var owner = new ReceiptAccount(address, reply.login());
                if (!owner.equals(receiptAccount)) {
                    outstandingTrade.clear();
                    outstandingWorkshop.clear();
                }
                receiptAccount = owner;
                token = reply.token();
                page = Page.ACCOUNT;
                if (operation == Operation.RESUME) status = warning + "Verbindung wiederhergestellt.";
                else {
                    status = "Angemeldet.";
                    if (operation != Operation.ARRIVE) remember();
                }
                warning = "";
                if (!reply.roster().equals(Roster.EMPTY)) {
                    if (mandatory || operation == Operation.LOGIN) entry(ENDED);
                    else acceptRoster(reply.roster());
                    if (operation == Operation.ARRIVE && page == Page.WORLD) remember();
                }
                resuming = null;
                skillReceipt = null;
                claimReceipt = null;
                storyReceipt = null;
                uncertain = null;
            }
            case PASSWORD -> {
                page = Page.ACCOUNT;
                status = "Passwort geändert.";
            }
            case STATE -> {
                if (mandatory) {
                    clearRoster();
                    page = Page.ACCOUNT;
                }
            }
            default -> entry(ENDED);
        }
    }

    /** Translate only known refusals. Remote peers cannot inject arbitrary text into the UI.
     * @param message untrusted server explanation
     */
    private void refused(String message) {
        if (message.equals("Sitzung beendet.")) {
            entry(operation == Operation.ARRIVE ? ARRIVAL_UNCERTAIN : warning + ENDED);
            return;
        }
        switch (operation) {
            case LOGIN -> entry(message.equals("Dienst nicht verfügbar.")
                    ? UNAVAILABLE : "Anmeldung fehlgeschlagen. Zugangsdaten prüfen.");
            case REGISTER -> entry(switch (message) {
                case "Dienst nicht verfügbar." -> UNAVAILABLE;
                case "Benutzername mit 1–128 Buchstaben, Ziffern, Punkt, Unter- oder Bindestrich eingeben.",
                        "Benutzername bereits vergeben.", "Registrierung geschlossen.",
                        "Passwort mit 12 bis 256 Zeichen eingeben." -> message;
                default -> "Registrierung fehlgeschlagen. Benutzername und Passwort prüfen.";
            });
            case JOURNEY, DEPART -> remain(switch (message) {
                case "Ziel nicht erreichbar. Keine Abreise.", "Ziel voll.", "Ziel gesperrt.",
                        "Abreiseort gesperrt.", "Für die Rückkehr das Kampfende abwarten.",
                        "Zum Übergang bei 17,5 / 15 gehen.",
                        "Vor dem Serverwechsel die Gruppe verlassen.", "Zuerst weitere Sitzungen abmelden.",
                        "Zum Übergang gehen und Kampf beenden.",
                        "Zum Übergang bei 17,5 / 15 gehen und Kampf beenden." -> message;
                default -> "Reise abgewiesen. Übergang, Ziel und Guthaben prüfen.";
            });
            case ARRIVE -> entry(ARRIVAL_UNCERTAIN);
            case ENTER -> {
                page = Page.ROSTER;
                status = "Eintritt nicht möglich. Auswahl prüfen und erneut versuchen.";
            }
            case LEAVE -> {
                // The receiver may have withdrawn observations during the departure request.
                if (!visit.tick()) {
                    entry(ENDED);
                    return;
                }
                page = Page.WORLD;
                visit.refused(message);
            }
            case ROSTER, KEEP, CREATE, SELECT, PREPARE_DELETE, DELETE -> {
                page = roster.equals(Roster.EMPTY) ? Page.ACCOUNT : Page.ROSTER;
                creationFailed = operation == Operation.CREATE;
                status = switch (message) {
                    case "Dienst nicht verfügbar." -> UNAVAILABLE;
                    case "Figurenname bereits vergeben.", "Höchstens fünf Figuren pro Konto.",
                            "Figurenplätze belegt.", "Rasse nicht spielbar.", "Figur nicht verfügbar.",
                            "1–32 Zeichen, mit Buchstaben beginnen. Ziffern, _ und - sind erlaubt.",
                            "Bitte Figur erneut auswählen und bestätigen.", "Zuerst die Welt verlassen." -> message;
                    case "Klasse wählen", "Klasse fehlt" -> "Klasse wählen.";
                    default -> operation == Operation.ROSTER || operation == Operation.KEEP
                            ? "Figurenliste nicht verfügbar. Bitte erneut versuchen."
                            : "Änderung unbestätigt. Liste aktualisieren.";
                };
            }
            case PASSWORD -> {
                page = Page.ACCOUNT;
                status = switch (message) {
                    case "Dienst nicht verfügbar." -> UNAVAILABLE;
                    case "Bisheriges Passwort stimmt nicht.", "Ein neues Passwort wählen.",
                            "Passwort mit 12 bis 256 Zeichen eingeben." -> message;
                    default -> "Passwort nicht geändert. Eingaben prüfen.";
                };
            }
            default -> entry(warning + ENDED);
        }
    }

    /** Abandon a transport including any work still opening it, and withdraw private data. */
    private void release() {
        pending = null;
        if (opening != null) opening.cancel();
        opening = null;
        disconnect();
        active = null;
        visit = null;
        clearRoster();
        mandatory = false;
    }

    /** End any recovery and return to the editable entry form.
     * @param message local feedback for the sign-in form
     */
    private void entry(String message) {
        if (closed || operation == Operation.LOGOUT) {
            receiptAccount = null;
            outstandingTrade.clear();
        } else if (visit != null) {
            rememberTrade();
            rememberWorkshop();
        }
        release();
        token = "";
        resuming = null;
        trip = Roster.EMPTY;
        traveller = null;
        destinationLevel = "";
        skillReceipt = null;
        claimReceipt = null;
        storyReceipt = null;
        uncertain = null;
        operation = Operation.IDLE;
        warning = "";
        page = Page.ENTRY;
        status = message;
    }
}
