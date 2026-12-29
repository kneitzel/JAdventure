package org.jadv.client.session.facade;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jadv.client.render.asset.TerrainImages;
import org.jadv.client.render.asset.TextureCache;
import org.jadv.client.session.CareerView;
import org.jadv.client.session.OutfitSelection;
import org.jadv.client.session.VisitRewards;
import org.jadv.client.session.VisitStory;
import org.jadv.client.session.VisitTrade;
import org.jadv.client.session.VisitWorkshop;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.PersonalMap;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

/** One admitted character on one transport. Only the game thread consumes completions.
 * The receiver owns reconstruction, including replacement after a withdrawal. */
@Accessors(fluent = true)
public final class WorldVisit {
    /** Distinguish tool reads from view requests and read-only settlement from a write. */
    private enum Kind {
        /** Initial subscription, explicit correction or viewport change. */ VIEW,
        /** Private display data, valid only until the next context change. */ ITEMS,
        /** Direct play command, including walking to a position. */ ACTION,
        /** Conditional item operation, including moving between bags. */ MANAGE,
        /** Save an outfit without modifying the inventory. */ SAVE,
        /** Private receipt lookup without resubmitting the command. */ LOOKUP
    }

    /** One admitted request. A lookup retains the original action for validation only.
     * @param intent original action, null for a view or private read
     * @param kind purpose of the correlated completion
     * @param generation permission generation before submission
     * @param result correlated completion
     */
    private record Request(Command intent, Kind kind, long generation, CompletableFuture<AccountPacket> result) {}

    /** One hover selection, with a specific released identity, position and current equipment revision. */
    private record GroundRead(String item,Point point,long generation,long revision,CompletableFuture<AccountPacket> result) {}

    /** Temporary feedback while an invalidated base is being repaired. */
    private static final String REBUILDING = "Ansicht wird erneuert …";
    /** Keep room in the transport for a receipt, departure and control traffic. */
    private static final int LIMIT = 4;
    /** Check once after this delay even if the final action feedback was superseded. */
    private static final long RECEIPT_WAIT = TimeUnit.SECONDS.toNanos(5);
    /** Delay an early receipt recheck or a single retry after overload. */
    private static final long RECHECK_DELAY = TimeUnit.SECONDS.toNanos(2);
    /** Transport never shared with a replacement login. */
    private final AccountConnection connection;
    /** Server visit number on this connection, unchanged by a view rebuild. */
    private final long stay;
    /** Only this identity can supply the personal actor. */
    private final Hero hero;
    /** Live communication on this visit only, sharing the ordinary transport budget. */
    @Getter(AccessLevel.PACKAGE)
    private final VisitSocial social;
    /** Shared merchant and player trade channel for this visit. */
    @Getter(AccessLevel.PACKAGE)
    private final VisitTrade trade;
    /** Personal conversations, journal and historical receipts for this visit. */
    @Getter(AccessLevel.PACKAGE)
    private final VisitStory story;
    /** One shared slot for personal combat tools and explicit casts. */
    @Getter(AccessLevel.PACKAGE)
    private final VisitCombat combat;
    /** Private class progression on the same connection. */
    @Getter(AccessLevel.PACKAGE)
    private final VisitCareer career;
    /** Personal rewards and resurrection offers tied to this visit. */
    @Getter(AccessLevel.PACKAGE)
    private final VisitRewards rewards;
    /** Private workshop released only for this visit. */
    @Getter(AccessLevel.PACKAGE)
    private final VisitWorkshop workshop;
    /** Commands awaiting replies, including at most one unresolved inventory operation. */
    private final ArrayList<Request> requests = new ArrayList<>();
    /** One extra ordered release slot. A new action must wait until this release is confirmed. */
    private CompletableFuture<AccountPacket> stopping;
    /** One spell interruption can coexist with a pending movement stop. */
    private CompletableFuture<AccountPacket> interrupting;
    /** Current hovered piece and one in-flight comparison, independent of pickup. */
    private String groundHover;
    private String groundRequested;
    private long groundReady;
    private GroundRead groundRead;
    private GroundRead groundCompared;
    private Struct groundComparison;
    /** Most recent unconsumed action refusal, never arbitrary server text. */
    private String rejection = "";
    /** One possibly committed operation, retained across automatic resume only. */
    @Getter(AccessLevel.PACKAGE)
    private Command uncertain;
    /** When to check an unresolved inventory action even if the actor is idle. */
    private long receiptDue;
    /** Release at the last lookup refusal. Negative when not waiting. */
    private long refusedGeneration = -1;
    /** Limit a refused lookup to one automatic retry per inventory action and visit. */
    private boolean retried;
    /** First empty result needs a delayed check because feedback can precede a booking. */
    private boolean recheck;
    /** Whether the last confirmed personal actor is moving towards a target. */
    private boolean approaching;
    /** Most recent historical result. Never applied to the live projection. */
    @Getter(AccessLevel.PACKAGE)
    private InventoryResult receipt;
    /** Only this read may supply the next private snapshot. Forgotten reads keep their queue slot. */
    private Request reading;
    /** Time when we requested the current in-flight read. */
    private long startedReading;
    /** Monotonic request time of the displayed owner information. */
    private long sampled;
    /** Position, contact and revision generation sampled before the current display. */
    @Getter(AccessLevel.PACKAGE)
    private long itemChanges;
    /** Last permitted tool reply, never used to update the personal stream. */
    private Struct items;
    /** One targeted view request when a receipt precedes its personal update. */
    private boolean refresh;
    /** Locally authored feedback. No server message is displayed verbatim. */
    private String status;
    /** A public area caption expires without clearing feedback from newer player input. */
    private String arrivalCaption="";
    /** Monotonic end of the arrival caption. */
    private long arrivalCaptionUntil;

    /** @return current action feedback or the brief arrival caption */
    String status() {
        return status.equals(arrivalCaption) && System.nanoTime()-arrivalCaptionUntil>=0?"":status;
    }

    /** @param caption confirmed public destination shown briefly after a level transfer */
    void arrivalCaption(String caption) {
        arrivalCaption=caption;
        arrivalCaptionUntil=System.nanoTime()+3_000_000_000L;
        status=caption;
    }
    /** Permission generation for the displayed projection. */
    private long generation;
    /** Last examined listener output. */
    private Play source;
    /** Corresponding display state with historical results removed. */
    private Play world;

    /** Terrain of exactly the displayed receiver publication. */
    private PersonalMap.Projection projection;
    /** Last detached viewport sent to the server. Null follows the actor. */
    private Point sent;
    /** Limit traffic while dragging across several aligned windows. */
    private long nextRead;
    /** One retry after a refused read, then wait for a different viewport or baseline. */
    private int refusals;
    /** Version descriptions permitted for this visit. */
    private final Descriptions descriptions = new Descriptions();
    /** Images only for actually observed terrain in the current release. */
    private final TerrainImages images;
    /** At most one background description read on this transport. */
    private CompletableFuture<AccountPacket> description;

    /** Subscribe once. A resumed inventory request is reconciled independently.
     * @param connection authorised streaming transport
     * @param hero server-confirmed character
     * @param uncertain original inventory action or null
     * @param message admission or recovery feedback
     * @param profile local per-user game directory
     */
    WorldVisit(AccountConnection connection, Hero hero, Command uncertain, String message, java.nio.file.Path profile) {
        this.connection = connection;
        this.hero = hero;
        stay = connection.visit();
        images = new TerrainImages(connection, stay, new TextureCache(profile.resolve("textures")));
        social = new VisitSocial(connection, stay, hero.name());
        this.uncertain = uncertain;
        status = message;
        generation = connection.invalidations();
        combat = new VisitCombat(connection, stay);
        career = new VisitCareer(connection, stay, Vocation.require(hero.vocation()));
        rewards = new VisitRewards(connection, stay);
        trade = new VisitTrade(connection, stay);
        workshop = new VisitWorkshop(connection, stay);
        story = new VisitStory(connection, stay);
        submit(null, false);
        if (uncertain != null) submit(uncertain, true);
    }

    /** Preserve the visit when the server refuses a departure.
     * @param reason untrusted reason, used only for matching a known combat lock
     */
    void refused(String reason) {
        status = switch (reason) {
            case "Zehn Sekunden ohne weitere Kampfhandlung abwarten.",
                    "Aufgabenauftrag läuft. Ergebnis oder Beleg prüfen." -> reason;
            default -> "Verlassen nicht bestätigt. Bitte erneut versuchen.";
        };
    }

    /** Refresh the visible private journal within the visit request budget.
     * @param now monotonic render time
     * @param visible whether a journal-dependent tab is active
     */
    void pollStory(long now, boolean visible) {
        if (world() != null) story.poll(now, world, generation, itemChanges, visible, !full());
    }

    /** Submit an exact conversation or journal command from a current view.
     * @param command player-selected action
     * @return whether the ordered connection accepted it
     */
    boolean story(Struct command) {
        return world() != null && !full() && story.send(command, world, generation, itemChanges);
    }

    /** Poll an exchange while its viewer is visible and the visit has capacity.
     * @param now monotonic display time
     */
    void pollExchange(long now) {
        if (world() != null && !full()) trade.poll(now, world, generation, itemChanges);
    }

    /** Enqueue an explicit visit-scoped transaction.
     * @param order exact released commerce action
     * @return whether the shared request slot accepted the order
     */
    boolean trade(Struct order) {
        return world() != null && !full() && trade.send(order, world, generation, itemChanges);
    }

    /** Submit a workshop action against the actual personal release.
     * @param order displayed local choice
     * @return whether admission succeeded
     */
    boolean workshop(com.google.protobuf.Struct order) {
        var view = workshopView();
        return view != null && !full() && workshop.choose(order, view);
    }

    /** Keep private work bound to one position and admission.
     * @return current confirmed workshop context or null
     */
    private VisitWorkshop.View workshopView() {
        var view=world();
        return view == null || view.inventoryRevision()==null ? null
                :new VisitWorkshop.View(view,generation,itemChanges,System.nanoTime());
    }

    /** Give feedback when an exit would interrupt a running work order. */
    void deferWorkshopDeparture() { status = "Laufende Arbeit abschließen oder abbrechen."; }

    /** Hide the old view immediately on loss, even between two game ticks.
     * @return complete personal projection or null during loading or repair
     */
    Play world() {
        return connection.revoked() || connection.inputClosed() || connection.visit() != stay
                || connection.invalidations() != generation ? null : world;
    }

    /** Project only this tick's confirmed terrain. An immediate pan needs no network round trip.
     * @param centre world point to display, null for the released viewport
     * @return matching terrain or null during reconstruction
     */
    Patch window(Point centre) {
        var current = world();
        if (current == null || current.patch() == null) return null;
        var patch = current.patch();
        return centre == null || patch.aligned(centre) ? patch : projection.window(centre);
    }

    /** Keep travel behind the existing visit work and unresolved item changes.
     * @return whether the current view can ask the server to cross
     */
    boolean canTravel() {
        return world() != null && requests.stream().noneMatch(r -> r.intent() != null)
                && uncertain == null && !pendingGroupChange() && !combat.casting()
                && !career.mutating() && !rewards.mutating() && !trade.mutating() && !workshop.mutating()
                && !story.mutating()
                && stopping == null && interrupting == null;
    }

    /** Keep a queued party or messaging change tied to its source visit until confirmed.
     * @return whether leaving the current visit would abandon a pending change
     */
    boolean pendingGroupChange() { return social.mutating(); }

    /** Count the resource slot even after a release was withdrawn.
     * @return whether the shared admission limit has been reached
     */
    private boolean full() { return admissionUse()>=LIMIT; }

    private int admissionUse() {
        return requests.size() + (groundRead==null?0:1) + (description == null ? 0 : 1) + (images.busy() ? 1 : 0) + (social.busy() ? 1 : 0)
                + (combat.busy() ? 1 : 0) + (career.busy() ? 1 : 0)
                + (rewards.busy() ? 1 : 0) + (trade.busy() ? 1 : 0) + (workshop.busy() ? 1 : 0)
                + (story.busy() ? 1 : 0);
    }

    /** Coalesce pans into a single pending view read. Recall private history separately, only on demand.
     * @param free detached camera position, null for follow
     */
    void look(Point free) {
        var current = world();
        if (current == null || current.patch() == null || full()
                || free != null && (!Double.isFinite(free.x()) || !Double.isFinite(free.y()))) return;
        var patch = current.patch();
        boolean shifted = free == null ? sent != null : !patch.aligned(free);
        if (!shifted && !connection.needsMemory() && refusals == 0) return;
        var latest = connection.latest();
        if (latest == null || latest.play().patch() != patch
                || requests.stream().anyMatch(request -> request.kind == Kind.VIEW)) return;
        if (free == null ? sent != null : sent == null || !patch.origin(free).equals(patch.origin(sent))) refusals = 0;
        long now = System.nanoTime();
        if (refusals > 1 || nextRead != 0 && now - nextRead < 0) return;
        nextRead = now + TimeUnit.MILLISECONDS.toNanos(120);
        sent = free;
        connection.look(free);
        submit(null, false);
    }

    /** Inspect permitted immutable versions without waiting for unresolved descriptions.
     * @return authorised versions or an empty map after withdrawal
     */
    Map<Character, Surface> surfaces() {
        return world() == null ? Map.of() : descriptions.definitions();
    }

    /** @return textures only for currently released ordinary fields */
    Map<Character, TerrainImages.Sample> images() {
        return world() == null ? Map.of() : images.visible();
    }

    /** @return safe diagnostic when an observed image keeps its base colour */
    String imageNotice() { return images.notice(); }

    /** A release can grant an immutable version temporarily without granting cartography. */
    @lombok.NoArgsConstructor(access = AccessLevel.PACKAGE)
    @Accessors(fluent = true)
    static final class Descriptions {
        /** Surface descriptions currently allowed for the displayed window. */
        @Getter(AccessLevel.PACKAGE)
        private Map<Character, Surface> definitions = Map.of();
        /** Unresolved versions, in order of appearance. */
        private final Set<Character> needed = new LinkedHashSet<>();
        /** Versions for which a request has already been attempted in this window. */
        private final Set<Character> attempted = new LinkedHashSet<>();
        /** Earliest retry per temporarily refused symbol, without delaying other definitions. */
        private final Map<Character, Long> delayed = new java.util.LinkedHashMap<>();
        /** A second refusal must never create a polling loop. */
        private boolean retrying;
        /** Version selected when the current request was queued. */
        private char symbol;

        /** Remove withdrawn symbols before considering any outstanding resource reply.
         * @param patch new filtered viewport or null on withdrawal
         */
        void select(Patch patch) {
            needed.clear();
            if (patch != null) {
                var cells = patch.cells();
                for (int i = 0; i < cells.length(); i++) {
                    char value = cells.charAt(i);
                    if (Surface.dynamic(value)) needed.add(value);
                }
            }
            attempted.retainAll(needed);
            delayed.keySet().retainAll(needed);
            // Discard the result but keep its slot occupied until the transport settles the request.
            if (!needed.contains(symbol)) symbol = 0;
            if (!needed.containsAll(definitions.keySet())) {
                var kept = new HashMap<>(definitions);
                kept.keySet().retainAll(needed);
                definitions = Map.copyOf(kept);
            }
            needed.removeAll(attempted);
        }

        /** Reserve one visible version, allowing a single retry after explicit overload.
         * @param now monotonic time in nanoseconds
         * @return dynamic symbol or zero when no description is due
         */
        char next(long now) {
            retrying = false;
            if (!delayed.isEmpty()) {
                var first = delayed.entrySet().iterator().next();
                if (now - first.getValue() >= 0) {
                    retrying = true;
                    symbol = first.getKey();
                    delayed.remove(symbol);
                    return symbol;
                }
            }
            if (needed.isEmpty()) return 0;
            symbol = needed.iterator().next();
            needed.remove(symbol);
            attempted.add(symbol);
            return symbol;
        }

        /** Reject a late result even after the same symbol has been granted again.
         * @param reply completed resource read
         * @param now monotonic time in nanoseconds
         * @throws IllegalArgumentException on invalid definition fields
         */
        void accept(AccountPacket reply, long now) {
            if (symbol != 0 && !retrying && AccountConnection.backgroundBusy(reply)) {
                delayed.put(symbol, now + RECHECK_DELAY);
                return;
            }
            var body = reply.special();
            if (symbol == 0 || !"resource".equals(reply.operation()) || body == null
                    || Wizard.index(body, "symbol") != symbol) return;
            var value = Surface.read(body, symbol, Wizard.index(body, "version"));
            var next = new HashMap<>(definitions);
            next.put(symbol, value);
            definitions = Map.copyOf(next);
        }
    }

    /** Admit only public version metadata. Missing or malformed definitions keep the neutral fallback. */
    private void resolve() {
        try {
            if (description != null) {
                if (!description.isDone()) return;
                descriptions.accept(description.join(), System.nanoTime());
                description = null;
            }
            if (full()) return;
            char symbol = descriptions.next(System.nanoTime());
            if (symbol != 0) description = connection.definition(symbol, generation);
        } catch (IOException | CompletionException | IllegalArgumentException unavailable) {
            description = null;
        }
    }

    /** Consume the most recent refusal.
     * @return locally authored feedback, empty if there is none
     */
    String rejection() {
        String message = rejection;
        rejection = "";
        return message;
    }

    /** Send a release even if all ordinary slots are in use or the personal view is rebuilding.
     * A failed delivery uses the server's disconnect cancellation. Never retry in another visit.
     */
    void stop() {
        combat.cancelCast();
        if (stopping != null) return;
        try {
            stopping = connection.stop(stay, UUID.randomUUID().toString());
            if (stopping != null) status = "Stopp gesendet.";
        } catch (IOException | RuntimeException unavailable) {
            connection.close();
        }
    }

    /** Release spells independently of movement. Never delay behind a status poll. */
    void interruptSpell() {
        combat.cancelCast();
        if (interrupting != null) return;
        try {
            interrupting = connection.releaseAction(stay, UUID.randomUUID().toString(), true);
            if (interrupting != null) status = "Abbruch gesendet.";
        } catch (IOException | RuntimeException unavailable) {
            connection.close();
        }
    }

    /** Revalidate a selection under the receiver lock before reserving its receipt slot.
     * @param intent pickup or equipment action
     * @param displayed personal view used for the selection
     * @return whether the exact instance entered the queue
     */
    boolean item(Command intent, Play displayed) {
        if (world() == null || displayed == null || !available(intent, true)) return false;
        try {
            var result = connection.item(intent, displayed, stay, generation);
            if (result == null) return reject("Stück oder Inventar geändert. Bitte erneut wählen.");
            requests.add(new Request(intent, Kind.ACTION, generation, result));
            track(intent);
            return true;
        } catch (IOException | RuntimeException unavailable) {
            connection.close();
            return reject("Besitz nicht verfügbar.");
        }
    }

    /** Admit a directed attack against a released personal observation.
     * @param selected actor the player chose
     * @param repeat whether to continue until released
     * @return whether the attack entered the ordered queue
     */
    boolean strike(Actor selected, boolean repeat) {
        if (selected == null) return false;
        var intent = new Command(repeat ? "attack" : "once", UUID.randomUUID().toString(),
                Long.toString(selected.reference()), 0, 0);
        return play(intent, selected);
    }

    /** Display locally authored feedback in the world.
     * @param message text for the current visitor
     */
    void feedback(String message) { status = message; }

    /** Refresh private rewards and resurrection choices within the ordinary budget.
     * @param now monotonic display time
     * @param visible whether the player is viewing the panel
     * @param attached whether the tab remains part of the layout
     */
    void pollRewards(long now, boolean visible, boolean attached) {
        if (world() != null) rewards.poll(now, generation, visible, attached, !full());
    }

    /** Admit a reward or life decision from the displayed release.
     * @param request exact selection
     * @return whether the request entered the ordered queue
     */
    boolean chooseReward(com.google.protobuf.Struct request) {
        if (world()==null) return false;
        return switch (org.jadv.protocol.extension.Wizard.text(request,"action")) {
            case "automatic" -> rewards.toggleAutomatic(generation,!full());
            case "lootGlobal" -> rewards.showPending();
            default -> rewards.choose(request,generation,!full());
        };
    }

    /** @param corpse personally observed defeated actor chosen in the scene
     * @return whether the pending reward view can be scoped to that corpse */
    boolean inspectCorpse(Actor corpse) { return world()!=null && rewards.inspect(corpse,generation); }

    /** Refresh the selection even when another tool has taken the last transport slot.
     * @param now monotonic display time in nanoseconds
     * @param selected personal observation, null without a target
     * @param battle whether to read the combat display
     * @param skills whether to read available abilities
     */
    void pollCombat(long now, Actor selected, boolean battle, boolean skills) {
        if (world() != null) combat.poll(now, generation, selected, battle, skills && !career.changingGrants(), !full());
    }

    /** Keep one explicit cast behind an admitted read, never behind a release.
     * @param request original choice with its unique action key
     * @param selected authorised recipient, null without a target
     * @return whether the visit accepted this choice
     */
    boolean cast(Struct request, Actor selected) {
        return world() != null && stopping == null && interrupting == null && !career.changingGrants()
                && (combat.busy() || !full()) && combat.cast(request, generation, selected);
    }

    /** Refresh the currently selected class preview.
     * @param choice path and attribute requested
     * @param now monotonic display time
     */
    void pollCareer(CareerView.Selection choice, long now) {
        var current = world();
        if (current != null) career.poll(choice, AccountConnection.nearbyTrainer(current), generation, now, !full());
    }

    /** Recheck a painted preview against the current visit.
     * @param choice path and attribute selected
     * @return current confirmed class data or null
     */
    CareerView careerView(CareerView.Selection choice) {
        return world() == null ? null : career.view(choice, generation);
    }

    /** Commit one explicit choice, keeping skill admission and class changes ordered.
     * @param command exact displayed class or training selection
     * @return whether the request entered the transport
     */
    boolean career(CareerView.Command command) {
        var current = world();
        if (current == null || full() || combat.casting()
                || !career.submit(command, AccountConnection.nearbyTrainer(current), generation)) return false;
        if (career.changingGrants()) combat.invalidateGrants();
        return true;
    }

    /** Read current seats and pending messages only when the screen asks for them.
     * @param now monotonic display time in nanoseconds
     */
    void pollSocial(long now) {
        if (world() != null && !full()) social.poll(now, generation);
    }

    /** Bind this choice to the currently displayed visit and group.
     * @param intent single group or chat action
     * @param observed original observation or null for a manually addressed order
     * @return whether the action entered the local queue
     */
    boolean social(Struct intent, Actor observed) {
        return world() != null && (social.busy() || !full()) && social.submit(intent, generation, observed);
    }

    /** Request private details once on the same connection as movement and receipts.
     * @return whether the read was admitted
     */
    boolean readItems() {
        if (world() == null || behind()) return false;
        if (itemChanges != connection.itemChanges()) {
            forgetItems();
            return false;
        }
        if (reading != null) return false;
        if (full()) return reject("Anfragefenster voll. Bitte erneut versuchen.");
        return submit(Wizard.data("action", "read"), null);
    }

    /** Hide contact and inventory details immediately, even between display ticks.
     * @return current private response or null without an uninterrupted release
     */
    Struct items() {
        if (world() == null || behind() || itemChanges != connection.itemChanges()) forgetItems();
        return items;
    }

    /** Check timed owner data against its request, even after a delayed answer.
     * @param now monotonic display time
     * @return the private release only for the first 1.5 seconds after requesting it
     */
    Struct recentItems(long now) {
        if (now - sampled >= TimeUnit.MILLISECONDS.toNanos(1500)) items = null;
        return items();
    }

    /** Select a single personally identified ground item without ordering pickup. */
    void hoverGround(String item) {
        if (java.util.Objects.equals(groundHover,item)) return;
        groundHover=item;
        groundRequested=null;
        groundCompared=null;
        groundComparison=null;
        groundReady=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(320);
    }

    /** A later frame, lost observation or replacement visit immediately hides these details. */
    Struct groundComparison() { return currentGround(groundCompared)?groundComparison:null; }

    private boolean currentGround(GroundRead read) {
        var view=world();
        return read!=null && view!=null && !behind() && read.generation()==generation && read.item().equals(groundHover)
                && view.inventoryRevision()!=null && read.revision()==view.inventoryRevision()
                && read.point().equals(view.frame().ground().get(read.item()));
    }

    /** Admit at most one lookup per hover and leave a slot available for immediate player actions. */
    private void tickGroundComparison() {
        if (groundRead!=null && groundRead.result().isDone()) {
            var completed=groundRead;
            groundRead=null;
            if (currentGround(completed)) {
                try {
                    var reply=completed.result().join();
                    if (reply!=null && reply.special()!=null && reply.special().containsFields("item")
                            && completed.item().equals(Wizard.text(reply.special(),"item"))) {
                        groundCompared=completed;
                        groundComparison=reply.special();
                    }
                } catch (CompletionException | IllegalArgumentException ignored) {
                    // A read-only hover cannot affect movement, pickup or the visit.
                }
            }
        }
        var view=world();
        if (groundRead!=null || view==null || behind() || view.inventoryRevision()==null || admissionUse()>=LIMIT-1
                || System.nanoTime()<groundReady || groundHover==null || groundHover.equals(groundRequested) || !ItemOrder.canonical(groundHover)) return;
        var point=view.frame().ground().get(groundHover);
        if (point==null) return;
        groundRequested=groundHover;
        try {
            var result=connection.belongings(Wizard.data("action","groundComparison","item",groundHover),
                    stay,generation,itemChanges,view.inventoryRevision());
            if (result!=null) groundRead=new GroundRead(groundHover,point,generation,view.inventoryRevision(),result);
        } catch (IOException ignored) {
            // Reading an optional comparison must never interrupt a playable command.
        }
    }

    /** Invalidate pending results without releasing their actual transport reservation. */
    void forgetItems() {
        reading = null;
        items = null;
    }

    /** Keep private actions separate from movement, even though they share the same receipt path.
     * @param order instance, precondition and confirmation shown to the owner
     * @return whether the conditional operation was queued
     */
    boolean manage(ItemOrder order) {
        var intent = order.intent();
        long version = order.version();
        if (intent == null || !InventoryResult.managed(intent.op()) || !ItemOrder.canonical(intent.requestId())
                || !ItemOrder.canonical(intent.item())) return reject("Ungültiger Besitzauftrag.");
        if (!ItemOrder.accepts(intent.op(), order.consent(), order.target(), order.units())
                || intent.item().equals(order.target())) return reject("Ziel, Menge und Bestätigung prüfen.");
        if (world() == null || version != world.inventoryRevision() || behind())
            return reject("Inventar veraltet. Neu laden.");
        if (!available(intent, true)) return false;
        var body = Wizard.data("action", intent.op(), "id", intent.item(), "target", order.target(), "units", order.units(),
                "consent", order.consent(), "request", intent.requestId(), "version", Long.toString(version));
        if (!submit(body, intent)) return false;
        track(intent);
        return true;
    }

    /** Save the current outfit or apply a learned set at the trainer.
     * @param selection choice from the authorised character tool
     * @return whether the conditional request was queued
     */
    boolean outfit(OutfitSelection selection) {
        var current = recentItems(System.nanoTime());
        if (current == null || selection.version() != world.inventoryRevision()
                || !OutfitSelection.offers(current).contains(selection.path())) return reject("Satz nicht mehr verfügbar. Neu laden.");
        String key = UUID.randomUUID().toString();
        String operation = selection.save() ? "gearSave" : "gearApply";
        var intent = new Command(operation, key, key, 0, 0);
        if (!available(intent, true)) return false;
        var body = Wizard.data("action", operation, "path", selection.path(), "key", key,
                "version", Long.toString(selection.version()));
        if (!submit(body, intent)) return false;
        if (!selection.save()) track(intent);
        else status = "Satz wird gespeichert …";
        return true;
    }

    /** Indicate a pending preset save independently of incoming movement replies.
     * @return true until the trainer answers
     */
    boolean saving() {
        return requests.stream().anyMatch(r -> r.kind == Kind.SAVE);
    }

    /** Queue a private operation without waiting on the rendering thread.
     * @param body read or conditional write
     * @param intent original operation, null for a snapshot read
     * @return whether the selected release remained current through admission
     */
    private boolean submit(Struct body, Command intent) {
        try {
            var result = connection.belongings(body, stay, generation, itemChanges, world.inventoryRevision());
            if (result == null) return reject("Ansicht geändert. Bitte erneut versuchen.");
            Kind kind = intent == null ? Kind.ITEMS : "gearSave".equals(intent.op()) ? Kind.SAVE : Kind.MANAGE;
            var request = new Request(intent, kind, generation, result);
            requests.add(request);
            if (intent == null) {
                reading = request;
                startedReading = System.nanoTime();
            }
            return true;
        } catch (IOException | RuntimeException unavailable) {
            connection.close();
            return reject("Besitz nicht verfügbar.");
        }
    }

    /** Record safe feedback for both status and the one-shot notification.
     * @param message locally chosen explanation
     * @return false to signal a rejected submission
     */
    private boolean reject(String message) {
        rejection = status = message;
        return false;
    }

    /** Admit an ordinary command. Directed attacks and releases have separate admission checks.
     * @param intent action with its own correlation key
     * @return whether the command entered the ordered queue
     */
    boolean play(Command intent) {
        if (intent == null || intent.op() == null || intent.requestId() == null
                || intent.requestId().isBlank() || intent.requestId().length() > 120
                || InventoryResult.managed(intent.op()) && !("move".equals(intent.op())
                        && (intent.item() == null || intent.item().isEmpty()))
                || Set.of("attack", "once", "stop", "gearSave").contains(intent.op())) return false;
        return play(intent, null);
    }

    /** Share capacity checks and correlation between ordinary input and directed attacks.
     * @param intent validated action
     * @param selected directed target, null for ordinary input
     * @return whether the action was admitted
     */
    private boolean play(Command intent, Actor selected) {
        if (world() == null) return false;
        boolean inventory = InventoryResult.supports(intent.op());
        if (!available(intent, inventory)) return false;
        if (!submit(intent, false, selected)) {
            return reject(selected == null ? "Ansicht nicht verfügbar." : "Ziel nicht freigegeben.");
        }
        if (inventory) track(intent);
        else status = "Auftrag gesendet.";
        return true;
    }

    /** Protect the single unsettled write across both channels.
     * @param intent action with its own correlation key
     * @param inventory whether this can change the private inventory
     * @return whether the request can be submitted
     */
    private boolean available(Command intent, boolean inventory) {
        if (inventory && behind()) return reject("Inventar wird aktualisiert.");
        if (full()) return reject("Anfragefenster voll. Bitte erneut versuchen.");
        if (stopping != null || interrupting != null || inventory && saving() || uncertain != null && (inventory || uncertain.requestId().equals(intent.requestId()))
                || requests.stream()
                .anyMatch(request -> request.intent != null && request.intent.requestId().equals(intent.requestId())))
            return reject("Auftrag noch offen. Bitte warten.");
        return true;
    }

    /** Retain the correlation key until a confirmed outcome or explicit refusal.
     * @param intent admitted inventory operation
     */
    private void track(Command intent) {
        receipt = null;
        uncertain = intent;
        recheck = false;
        refusedGeneration = -1;
        retried = false;
        receiptDue = System.nanoTime() + RECEIPT_WAIT;
        status = "Auftrag gesendet.";
    }

    /** Compare historical confirmation with live ownership without ever applying the receipt.
     * @return whether a newer inventory version is known to have committed
     */
    private boolean behind() {
        return receipt != null && (world == null || world.inventoryRevision() < receipt.revision());
    }

    /** Request a view or reconcile a prior inventory command.
     * @param intent action retained for correlation, null for the initial view or a camera read
     * @param lookup send only the original receipt key
     * @return true on successful admission
     */
    private boolean submit(Command intent, boolean lookup) {
        return submit(intent, lookup, null);
    }

    /** Only the explicit action path supplies a command to the transport.
     * @param intent action retained for correlation, null for a view request
     * @param lookup send only the original receipt key
     * @param selected required personal observation for an attack, otherwise null
     * @return true on successful admission
     */
    private boolean submit(Command intent, boolean lookup, Actor selected) {
        try {
            var result = selected == null
                    ? connection.stream(lookup ? null : intent, lookup ? intent.requestId() : null, generation)
                    : connection.strike(intent, selected, generation);
            if (result == null) return false;
            var kind = lookup ? Kind.LOOKUP : intent == null ? Kind.VIEW : Kind.ACTION;
            requests.add(new Request(intent, kind, generation, result));
            return true;
        } catch (IOException | RuntimeException unavailable) {
            connection.close();
            return false;
        }
    }

    /** Identify the single controlled actor. A name match alone never grants control.
     * @param hero admitted character
     * @param view current complete projection
     * @return controlled actor, or null if absent, ambiguous or inconsistent
     */
    public static Actor self(Hero hero, Play view) {
        Actor self = null;
        for (Actor actor : view.frame().actors()) {
            if (actor.observation() != 0) continue;
            if (self != null || actor.reference() != 0 || !actor.name().equals(hero.name())) return null;
            self = actor;
        }
        return self;
    }

    /** Consume one independent control acknowledgement.
     * @param result completed stop or interruption
     * @param message local confirmation
     * @return false on a terminal session rejection
     */
    private boolean released(CompletableFuture<AccountPacket> result, String message) {
        try {
            var answer = result.join();
            if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
            if ("frame".equals(answer.operation()) || "outcome".equals(answer.operation())) status = message;
            else connection.close();
        } catch (CompletionException failure) {
            connection.close();
        }
        return true;
    }

    /** Apply only complete results. The latest view can be newer than every correlated reply.
     * @return false on explicit loss of authority or contradictory personal data
     */
    boolean tick() {
        if (connection.visit() != stay) return false;
        long current = connection.invalidations();
        if (current != generation) {
            generation = current;
            social.withdraw();
            combat.withdraw();
            career.withdraw();
            rewards.withdraw(false);
            trade.withdraw();
            workshop.withdraw();
            story.withdraw();
            hoverGround(null);
            forgetItems();
            source = world = null;
            projection = null;
            descriptions.select(null);
            refusals = 0;
            approaching = false;
            status = REBUILDING;
        }
        // Sampling before the display prevents an earlier view from acquiring a later contact.
        long changes = connection.itemChanges();
        if (itemChanges != changes) {
            forgetItems();
            itemChanges = changes;
        }
        var display = connection.display();
        if (display != null && display.packet().play() != source) {
            var view = display.packet().play();
            var self = self(hero, view);
            if (self == null) return false;
            approaching = self.target() != null;
            rewards.state("dead".equals(self.action()));
            if (REBUILDING.equals(status)) status = "Ansicht aktualisiert.";
            if (view.base() == 0) descriptions.select(null);
            if (source == null || source.patch() != view.patch()) descriptions.select(view.patch());
            projection = display.map();
            source = view;
            world = view.result() == null ? view : view.inventory(view.inventoryRevision(), null, null);
            career.observe(world);
        }
        for (int i = 0; i < requests.size();) {
            var request = requests.get(i);
            if (!request.result.isDone()) {
                i++;
                continue;
            }
            requests.remove(i);
            try {
                if (!accept(request, request.result.join())) return false;
            } catch (CompletionException failure) {
                connection.close();
                break;
            }
        }
        tickGroundComparison();
        var workContext = workshopView();
        if (!social.tick(generation) || !combat.tick() || !career.tick() || !rewards.tick()
                || !trade.tick(generation, world()) || !workshop.tick(workContext) || !story.tick(generation)) return false;
        if (workContext != null) workshop.advance(workContext,!full());
        if (stopping != null && stopping.isDone()) {
            if (!released(stopping, "Stopp bestätigt.")) return false;
            stopping = null;
        }
        if (interrupting != null && interrupting.isDone()) {
            if (!released(interrupting, "Abbruch bestätigt.")) return false;
            interrupting = null;
        }
        if (uncertain != null && requests.stream().noneMatch(request -> request.intent == uncertain)) {
            if (world() != null && uncertain.requestId().equals(world.frame().replyId()))
                refuseInventory(world.frame().notice());
        }
        if (uncertain != null && !full() && lookupDue()
                && requests.stream().noneMatch(request -> request.intent == uncertain)) {
            if (refusedGeneration >= 0) {
                retried = true;
                refusedGeneration = -1;
            }
            status = "Beleg wird geprüft …";
            submit(uncertain, true);
        }
        if (world() != null) {
            if (!behind()) refresh = false;
            if (refresh && !full()) {
                refresh = false;
                submit(null, false);
            }
            resolve();
            images.tick(descriptions.definitions(), !full());
        }
        return true;
    }

    /** Tell the player when only a deliberate receipt lookup can settle this transfer.
     * @return true after the limited automatic retry was also refused
     */
    boolean needsLookup() {
        return uncertain != null && retried && refusedGeneration >= 0;
    }

    /** Allow exactly one deliberate read of the unresolved key, never repeat the write.
     * @return whether that read was admitted
     */
    boolean retryReceipt() {
        if (!needsLookup() || world() == null) return false;
        if (full()) return reject("Anfragefenster voll. Bitte erneut versuchen.");
        if (!submit(uncertain, true)) return false;
        refusedGeneration = -1;
        status = "Beleg wird geprüft …";
        return true;
    }

    /** Wait for a replacement after a withdrawal or back off after a temporary refusal.
     * A pickup may still be approaching its offer.
     * @return whether the unresolved action is eligible for a read-only lookup
     */
    private boolean lookupDue() {
        if (refusedGeneration >= 0) {
            return !retried && world() != null
                    && (generation > refusedGeneration || System.nanoTime() - receiptDue >= 0);
        }
        if (recheck) return world() != null && !awaitingArrival() && System.nanoTime() - receiptDue >= 0;
        return System.nanoTime() - receiptDue >= 0
                || world != null && uncertain.requestId().equals(world.frame().replyId());
    }

    /** Keep the original pickup key while the character can still reach the ground offer.
     * @return true when a pickup is outstanding and the released actor still has a destination
     */
    private boolean awaitingArrival() {
        return "take".equals(uncertain.op()) && approaching;
    }

    /** Check the visit's ordered requests even when their replies have no picture.
     * @param intent original action instance
     * @return true until this particular action has been processed
     */
    boolean pending(Command intent) {
        return requests.stream().anyMatch(request -> request.intent == intent);
    }

    /** Accept only locally known action feedback for display.
     * @param notice command response or the newest personal view's notice
     * @return local text without punctuation or an empty string
     */
    public static String refusal(String notice) {
        return switch (notice) {
            case "Ziel nicht erreichbar", "Suchgrenze erreicht", "Weg blockiert",
                    "Ziel nicht freigegeben", "Noch nicht bereit", "Ziel außer Reichweite" -> notice;
            default -> "";
        };
    }

    /** Recognise definitive inventory failures without treating lost confirmation as a refusal.
     * @param message untrusted reply to this exact operation
     * @return whether the original request is now settled
     */
    private boolean refuseInventory(String message) {
        String reason = switch (message) {
            case "Tasche nicht angelegt", "Tascheninhalt unzulässig", "Ungültige Menge",
                    "Unpassende Stapel", "Stück fehlt", "Ungültiger Auftrag", "Ungültige Übergabe", "Zuerst ablegen",
                    "Ausbilder außerhalb des Kampfes aufsuchen", "Prüfung fehlt", "Unbekannter Satz", "Unzulässiger Satz",
                    "Platzkonflikt oder Voraussetzung fehlt", "Platz oder Kampfstatus unzulässig", "Stufe 10 erforderlich",
                    "Bereits aufgenommen oder außer Sicht", "Gegenstand nicht verfügbar", "Geschützt oder abgelaufen",
                    "Geschützt oder Bestätigung fehlt", "Gebundenes Stück", "Stück nicht verfügbar",
                    "Lager nicht verfügbar", "Lager voll", "Inventar voll", "Zu schwer", "Kein freier Ablageort",
                    "Kein Ablageort", "Figur ist tot", "Klasse ungeeignet", "Nicht anlegbar", "Im Kampf gesperrt",
                    "Im Tausch reserviert", "Technik vorbereitet", "Schutzfrist" -> message + ".";
            case "Vorgangs-ID bereits anders verwendet.", "Eingang ausgelastet. Später erneut versuchen.",
                    "Aktion derzeit nicht möglich.",
                    "Inventar veraltet. Neu laden.", "Aufenthalt oder Freigabe geändert." -> message;
            default -> refusal(message).isEmpty() ? "" : refusal(message) + ".";
        };
        if (reason.isEmpty()) return false;
        if ("Lager nicht verfügbar".equals(message) || message.startsWith("Ausbilder ")
                || "Prüfung fehlt".equals(message)) forgetItems();
        uncertain = null;
        reject(reason);
        return true;
    }

    /** Apply only explicit reads for the still-open tool. An embedded write snapshot never proves success.
     * @param request original private read
     * @param answer corresponding permission-filtered response
     */
    private void acceptItems(Request request, AccountPacket answer) {
        if (reading != request) return;
        reading = null;
        if (request.generation != generation || world() == null || behind() || itemChanges != connection.itemChanges())
            return;
        var body = answer.special();
        items = null;
        if (!"belongings".equals(answer.operation()) || body == null) {
            reject("Eingang ausgelastet. Später erneut versuchen.".equals(answer.message())
                    ? answer.message() : "Besitz nicht verfügbar. Bitte erneut versuchen.");
            return;
        }
        try {
            if (!Long.toString(world.inventoryRevision()).equals(Wizard.text(body, "version"))) {
                reject("Inventar veraltet. Neu laden.");
                return;
            }
            boolean bank = "Lager zugänglich".equals(Wizard.text(body, "bank"));
            if (bank && AccountConnection.smith(world) == null) return;
            if (!OutfitSelection.offers(body).isEmpty() && AccountConnection.trainer(world) == null) return;
            var ids = new java.util.HashSet<String>();
            for (var item : Wizard.rows(body, "items")) {
                var id = Wizard.text(item, "id");
                if (!ItemOrder.canonical(id) || !ids.add(id) || !bank && "Lager".equals(Wizard.text(item, "place")))
                    throw new IllegalArgumentException("Ungültiger Besitz.");
            }
            sampled = startedReading;
            items = body;
        } catch (IllegalArgumentException invalid) {
            reject("Besitzdaten ungültig.");
        }
    }

    /** Match a business result independently of the view used to deliver it.
     * @param request original submission
     * @param answer correlated answer
     * @return false on revoked authority or an unrelated receipt
     */
    private boolean accept(Request request, AccountPacket answer) {
        if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
        boolean denied = "error".equals(answer.operation()) || "waiting".equals(answer.operation());
        if (request.kind == Kind.ITEMS) {
            acceptItems(request, answer);
            return true;
        }
        if (request.kind == Kind.SAVE) {
            if (request.generation != generation || world() == null) return true;
            if (denied) {
                if (!refuseInventory(answer.message())) reject("Satz nicht bestätigt. Beim Ausbilder prüfen.");
            } else if ("belongings".equals(answer.operation()) && answer.special() != null
                    && "Satz gespeichert".equals(answer.special().getFieldsMap().getOrDefault("message", com.google.protobuf.Value.getDefaultInstance()).getStringValue())) {
                status = "Satz gespeichert.";
            } else reject("Satz nicht bestätigt. Beim Ausbilder prüfen.");
            return true;
        }
        if (request.kind == Kind.MANAGE) {
            if (!denied && !"belongings".equals(answer.operation())) return false;
            if (denied && refuseInventory(answer.message())) return true;
            receiptDue = System.nanoTime();
            return true;
        }
        if (!denied && !"frame".equals(answer.operation()) && !"outcome".equals(answer.operation())) return false;
        if (request.kind == Kind.VIEW) {
            if (request.generation == generation) {
                boolean missed = sent != null && (answer.play() == null || answer.play().patch() == null
                        || !answer.play().patch().aligned(sent));
                refusals = denied || missed ? refusals + 1 : 0;
            }
            if (denied && world == null) status = "Ansicht nicht verfügbar. Welt verlassen und erneut betreten.";
            return true;
        }
        if (request.intent != uncertain) {
            var feedback = answer.play() == null ? null : answer.play().frame();
            String notice = feedback != null && request.intent.requestId().equals(feedback.replyId())
                    ? feedback.notice() : "outcome".equals(answer.operation()) ? answer.message() : "";
            String failure = denied ? "Auftrag abgewiesen" : refusal(notice);
            if (!failure.isEmpty()) rejection = status = failure + ".";
            else status = "Auftrag beantwortet.";
            return true;
        }
        if (request.kind == Kind.LOOKUP && denied) {
            refusedGeneration = request.generation;
            receiptDue = System.nanoTime() + RECHECK_DELAY;
            status = "Beleg unbestätigt. Inventar prüfen.";
            return true;
        }
        var result = answer.play() == null ? null : answer.play().result();
        if (result == null && request.kind != Kind.LOOKUP) {
            var feedback = answer.play() == null ? null : answer.play().frame();
            boolean matched = feedback != null && uncertain.requestId().equals(feedback.replyId());
            boolean outcome = "outcome".equals(answer.operation());
            if (refuseInventory(denied || outcome ? answer.message() : matched ? feedback.notice() : "")) return true;
            if (denied || outcome || matched || !"take".equals(uncertain.op())) receiptDue = System.nanoTime();
            return true;
        }
        if (result == null && (!recheck || awaitingArrival())) {
            recheck = true;
            receiptDue = System.nanoTime() + RECHECK_DELAY;
            status = "Buchung noch offen.";
            return true;
        }
        if (result != null && (!result.request().equals(uncertain.requestId())
                || !result.action().equals(uncertain.op()) || !result.item().equals(uncertain.item()))) return false;
        receipt = result;
        uncertain = null;
        refresh = behind();
        if (refresh) forgetItems();
        if (result == null) reject("Kein Beleg. Inventar prüfen.");
        else status = "Beleg bestätigt.";
        return true;
    }
}
