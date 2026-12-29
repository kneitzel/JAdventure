package org.jadv.protocol.connection;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Recall;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.map.PersonalMap;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

/** Independent account channels on one ordered connection. Blocking calls belong on background workers. */
public final class AccountConnection implements AutoCloseable {
    /** Validated origin for cross-server transport policy. */
    private final URI origin;
    /** Optional local trust override, bound to its one explicitly selected origin. */
    private final LocalGameCertificate certificate;
    /** One reader, one writer, independently correlated operations. */
    private final ClientTransport transport;
    /** Optional viewport, independent of the character's target. */
    private volatile Point camera;

    /** Choose the centre for the next view request.
     * @param centre detached viewport, null returns to following the character */
    public void look(Point centre) { camera=centre; }

    /** Confirm exactly the displayed fare for a previously selected trip.
     * @param trip intended crossing
     * @param copper accepted price
     * @return rejection or single-use destination credential
     * @throws IOException on an unconfirmed response */
    public synchronized AccountPacket depart(Roster trip,long copper) throws IOException {
        var price=Long.toString(copper);
        var plan=send(new AccountPacket(0,AccountPacket.VERSION,"prepareTrip","","","","",price,
                false,false,false,trip,null,null));
        if (!"route".equals(plan.operation())) return plan;
        String answer;
        try (var target=new AccountConnection(destination(plan.message()),false,certificate)) {
            if (!"ready".equals(target.send("hello").operation())) throw new IOException();
            var probe=target.send("probe","","","",plan.token());
            if (!"reachable".equals(probe.operation()) || probe.token().isEmpty()) throw new IOException();
            answer=probe.token();
        } catch (IOException | RuntimeException unreachable) {
            return new AccountPacket(plan.request(),AccountPacket.VERSION,"error","","","","",
                    "Ziel nicht erreichbar. Keine Abreise.",false,false,false,Roster.EMPTY,null,null);
        }
        return send(new AccountPacket(0,AccountPacket.VERSION,"depart","","","",answer,price,
                false,false,false,trip,null,null));
    }

    /** Apply the same transport protection to both the public probe and game connection.
     * @param supplied approved destination from the source
     * @return validated origin
     * @throws IllegalArgumentException for unsafe addresses or a TLS downgrade */
    public URI destination(String supplied) {
        var target=endpoint(supplied);
        if ("wss".equals(origin.getScheme()) && !"wss".equals(target.getScheme()))
            throw new IllegalArgumentException("Unsicherer Zielserver.");
        return target;
    }

    /** Present an opaque one-time credential on the destination socket only.
     * @param proof credential from the departure or recovery reply
     * @param trip exact journey and character
     * @return new account session or a rejection
     * @throws IOException on an unconfirmed response */
    public synchronized AccountPacket arrive(String proof,Roster trip) throws IOException {
        return send(AccountPacket.command(0,"arrive","","","",proof).withRoster(trip));
    }

    /** Revision of the last reconstructed personal inventory. */
    private Long inventoryRevision;
    /** Original preconditions for deliberate retries on the same connection. */
    private final java.util.LinkedHashMap<String,Long> submitted = new java.util.LinkedHashMap<>();
    /**
     * Open the explicit pull reference for manual consumers.
     * @param address base server URI
     * @throws IllegalArgumentException for malformed or unprotected remote addresses
     * @throws java.util.concurrent.CompletionException when the socket cannot be opened
     */
    public AccountConnection(URI address) { this(address,false); }

    /** Open an account connection in the chosen delivery mode.
     * @param address base server URI
     * @param streaming request autonomous updates starting with the first view
     * @throws IllegalArgumentException for malformed or unprotected remote addresses
     * @throws java.util.concurrent.CompletionException when the socket cannot be opened
     */
    public AccountConnection(URI address,boolean streaming) {
        this(address,streaming,null);
    }

    /** Open an account connection, applying an explicit certificate only at its matching local origin.
     * @param address base server URI
     * @param streaming request autonomous updates starting with the first view
     * @param certificate optional origin-bound local certificate
     */
    public AccountConnection(URI address,boolean streaming,LocalGameCertificate certificate) {
        validate(address);
        origin=address;
        this.certificate=certificate;
        var client=certificate==null?ClientTransport.CLIENT:certificate.client(address);
        transport=new ClientTransport(address,streaming,client);
    }

    /** Register a lightweight stream observer.
     * @param notice enqueue a check for updated or revoked state, without blocking the listener */
    public void observe(Runnable notice) { transport.observe(notice); }

    /** One receiver publication, including all terrain changes skipped between display frames.
     * @param packet complete reconstructed personal view
     * @param map matching local projection, including the independent observation window */
    public record Display(AccountPacket packet,PersonalMap.Projection map) {}

    /** Read frame and terrain from one publication.
     * @return the latest personal display, absent during withdrawal or repair */
    public Display display() { return transport.feed.display(); }

    /** Read the current personal view without a network request.
     * @return most recent complete stream projection, absent after withdrawal or loss */
    public AccountPacket latest() { return transport.feed.latest(); }

    /**
     * Anonymous measurements for this socket.
     * @param requests admitted commands
     * @param sent binary bytes sent
     * @param received binary bytes received
     * @param applied views reconstructed
     * @param rebuilds gap reports
     * @param withdrawals scope changes
     * @param lastView monotonic time of the latest accepted view, zero when unavailable
     * @param maximumWait longest output delay in nanoseconds
     * @param peak maximum concurrent pending requests
     * @param retained encoded bytes still charged
     */
    public record Statistics(long requests,long sent,long received,long applied,long rebuilds,long withdrawals,
                             long lastView,long maximumWait,long peak,int retained) {}

    /** Inspect the transport counters.
     * @return a consistent measurement for this endpoint */
    public Statistics statistics() { return transport.statistics(); }

    /**
     * Parse the address separately from network and protocol operations.
     * @param text editable base address
     * @return validated base address without credentials
     * @throws IllegalArgumentException for invalid syntax or an unsafe endpoint
     */
    public static URI endpoint(String text) {
        try {
            var uri=URI.create(text.strip());
            validate(uri);
            return uri;
        } catch (IllegalArgumentException invalid) {
            // The parser exception can contain credentials. Never carry the input forward.
            throw new IllegalArgumentException("Serveradresse prüfen. Für externe Server wss:// verwenden.");
        }
    }

    /** Reject unsafe or ambiguous game origins.
     * @param address base address before resolving the game path
     * @throws IllegalArgumentException for invalid authority, path or transport
     */
    private static void validate(URI address) {
        String host = address.getHost();
        boolean local = "127.0.0.1".equals(host) || "[::1]".equals(host) || "localhost".equalsIgnoreCase(host);
        if (host == null || address.getPort()==0 || address.getPort()>65535
                || address.getRawAuthority().endsWith(":") || address.getUserInfo()!=null || address.getFragment()!=null || address.getQuery()!=null
                || !("".equals(address.getPath()) || "/".equals(address.getPath()))
                || !("wss".equals(address.getScheme()) || (local && "ws".equals(address.getScheme())))) {
            throw new IllegalArgumentException("Serveradresse prüfen. Entfernte Server erfordern wss://.");
        }
    }

    /** Send a numbered authentication or account operation.
     * @param op command
     * @param login supplied name
     * @param password current password
     * @param next replacement
     * @param token resume credential
     * @return matching response
     * @throws IOException on timeout, disconnect or unexpected response
     */
    public synchronized AccountPacket send(String op,String login,String password,String next,String token)
            throws IOException {
        return send(AccountPacket.command(0,op,login,password,next,token));
    }

    /** Exchange a character command for its matching reply.
     * @param op character operation
     * @param data creation or selection
     * @return correlated account response
     * @throws IOException if the exchange fails
     */
    public synchronized AccountPacket send(String op,Roster data) throws IOException {
        return send(AccountPacket.command(0,op,"","","","").withRoster(data));
    }

    /** Send a play command with its original inventory precondition when applicable.
     * @param intent input without any player identity
     * @return correlated play response
     * @throws IOException if the exchange fails
     */
    public synchronized AccountPacket play(Command intent) throws IOException {
        return send(intention(intent));
    }

    /** Admit a streaming request in caller order. No network wait occurs on the calling thread.
     * The connection retains the deadline and capacity charge even if the caller drops the future.
     * @param intent action, or null for a view or read-only receipt request
     * @param query original request key for a receipt, otherwise null
     * @param generation invalidation counter observed before selecting the view or action
     * @return independent result, or null for a stale view request or an action that lost its release before admission
     * @throws IOException if the stream is unavailable or full
     * @throws IllegalArgumentException on a mixed or invalid receipt request or oversized command */
    public CompletableFuture<AccountPacket> stream(Command intent,String query,long generation) throws IOException {
        if (query!=null && (intent!=null || query.isBlank() || query.length()>120))
            throw new IllegalArgumentException("Ungültige Belegabfrage.");
        synchronized (transport) {
            if (!transport.streaming) throw new IOException("Sendebetrieb erforderlich.");
            if (query==null && (generation!=invalidations() || intent!=null && latest()==null)) return null;
            var centre=camera;
            var recall=intent==null && query==null?missing():null;
            if (recall!=null && centre!=null) {
                var patch=latest().play().patch();
                var origin=patch.origin(centre);
                if (origin.left()!=recall.left() || origin.top()!=recall.top()) recall=null;
            }
            var packet=intent!=null?intention(intent):AccountPacket.command(0,"frame","","","","")
                    .withPlay(Play.request(null,0).inventory(null,query,null).exploring(recall));
            return enqueue(packet.withPlay(packet.play().looking(centre)));
        }
    }

    /** Admit only the piece at the displayed location and private revision.
     * A later animation tick is harmless. Moving an offer or replacing the release is not.
     * @param intent single instance command
     * @param displayed personal view chosen by the player
     * @param stay visit at selection
     * @param generation invalidation counter at selection
     * @return correlated completion, or null after any relevant change
     * @throws IOException if the stream is unavailable or full
     * @throws IllegalArgumentException on an oversized command
     */
    public CompletableFuture<AccountPacket> item(Command intent, Play displayed, long stay, long generation)
            throws IOException {
        synchronized (transport) {
            var current = latest();
            if (current == null || stay <= 0 || stay != visit() || generation != invalidations()
                    || revoked() || inputClosed() || !InventoryResult.supports(intent.op())
                    || displayed.inventoryRevision() == null
                    || !displayed.inventoryRevision().equals(current.play().inventoryRevision())) return null;
            var id = intent.item();
            var before = displayed.frame();
            var after = current.play().frame();
            if (!ItemOrder.canonical(id) || !before.types().containsKey(id) || !before.types().get(id).equals(after.types().get(id))
                    || !offered(before, intent) || !offered(after, intent)) return null;
            if ("take".equals(intent.op()) && !before.ground().get(id).equals(after.ground().get(id))) return null;
            return stream(intent, null, generation);
        }
    }

    /** Match the requested source location without trusting another actor's equipment.
     * @param frame personal projection
     * @param intent operation for a single instance
     * @return whether the selected piece occupies the required location
     */
    private static boolean offered(Frame frame, Command intent) {
        String id = intent.item();
        return switch (intent.op()) {
            case "take" -> frame.ground().containsKey(id);
            case "equip" -> frame.inventory().contains(id);
            case "unequip" -> frame.actors().stream().anyMatch(a -> a.observation() == 0 && a.equipped().contains(id));
            default -> false;
        };
    }

    /** Admit a directed attack only while the same personal observation is still actionable.
     * The listener cannot replace the view between the final check and queuing the command.
     * @param intent single or repeated attack addressed by decimal reference
     * @param selected actor the player chose
     * @param generation invalidation counter at selection
     * @return correlated completion, or null if the selection is stale or ineligible
     * @throws IOException if the stream is unavailable or full */
    public CompletableFuture<AccountPacket> strike(Command intent,Actor selected,long generation) throws IOException {
        synchronized (transport) {
            if (selected == null || !selected.harmfulTarget()
                    || !("attack".equals(intent.op()) || "once".equals(intent.op()))
                    || !Long.toString(selected.reference()).equals(intent.item())
                    || !currentObservation(visit(), generation, selected)) return null;
            return stream(intent,null,generation);
        }
    }

    /** Check the visit and the precise personal observation in one receiver publication.
     * A shared appearance has a display key but no interaction reference.
     * @param stay original character visit
     * @param generation permission generation at selection
     * @param selected original observation, null for a personal read without a target
     * @return whether the same authority still covers the selection
     */
    public boolean currentObservation(long stay, long generation, Actor selected) {
        synchronized (transport) {
            var view = latest();
            if (!transport.streaming || stay <= 0 || stay != visit() || generation != invalidations()
                    || view == null || revoked() || inputClosed()) return false;
            return selected == null || (selected.observation() == 0 ? selected.reference() == 0 : selected.reference() > 0)
                    && view.play().frame().actors().stream().anyMatch(selected::sameObservation);
        }
    }

    /** @param stay consented visit @param generation current personal release
     * @param corpse personally identified defeated appearance
     * @return whether the exact corpse observation still permits a private loot read */
    public boolean currentCorpse(long stay,long generation,Actor corpse) {
        synchronized (transport) {
            return corpse!=null && corpse.lootCorpse() && currentObservation(stay,generation,null)
                    && latest().play().frame().actors().stream().anyMatch(corpse::sameObservation);
        }
    }

    /** Immutable admission data checked at selection and again immediately before enqueue.
     * @param body read, cast or read-only receipt fields
     * @param stay original character visit
     * @param generation original visibility generation
     * @param selected original observation, null without an addressed actor
     */
    public record CombatOrder(com.google.protobuf.Struct body, long stay, long generation, Actor selected) {
        /** Identify the local request without trusting any peer response.
         * @return operation name
         * @throws IllegalArgumentException without a valid action string
         */
        public String action() { return Wizard.text(body, "action"); }

        /** Encode an optional target in the battle display protocol.
         * @param selected current observation, null for self status
         * @return empty or the personal decimal reference
         */
        public static String reference(Actor selected) {
            return selected == null || selected.reference() == 0 ? "" : Long.toString(selected.reference());
        }
    }

    /** Match a combat request to the exact observation and recipient shown at selection.
     * @param order immutable local choice
     * @return whether the request can still be sent as written
     */
    public boolean permitsCombat(CombatOrder order) {
        var selected = order.selected();
        var body = order.body();
        synchronized (transport) {
            if (body==null) return false;
            try {
                String action=Wizard.text(body,"action");
                if (action.equals("loot") && selected!=null)
                    return currentCorpse(order.stay(),order.generation(),selected)
                            && selected.key().equals(Wizard.text(body,"reference"));
                if (!currentObservation(order.stay(),order.generation(),selected)) return false;
                String reference=CombatOrder.reference(selected);
                return switch (action) {
                    case "skills", "loot" -> selected==null && (!body.containsFields("reference")
                            || Wizard.text(body,"reference").isEmpty());
                    case "lootPreference" -> selected==null && body.getFieldsOrThrow("automatic").hasBoolValue();
                    case "revive", "decline" -> selected == null && ItemOrder.canonical(Wizard.text(body,"choice"))
                            && "".equals(Wizard.text(body,"reference"));
                    case "filter" -> selected == null && Wizard.index(body,"minimum") <= 6;
                    case "collect", "claimReceipt" -> selected == null && ItemOrder.canonical(Wizard.text(body,"request"))
                            && (!body.containsFields("attempt") || ItemOrder.canonical(Wizard.text(body,"attempt")))
                            && ("all".equals(Wizard.text(body,"item")) || ItemOrder.canonical(Wizard.text(body,"item")));
                    case "skillReceipt" -> selected == null && ItemOrder.canonical(Wizard.text(body, "request"))
                            && !Wizard.text(body, "selection").isBlank();
                    case "battle" -> reference.equals(Wizard.text(body, "reference"));
                    case "cast" -> {
                        var target = Wizard.text(body, "target");
                        var ally = Wizard.text(body, "ally");
                        boolean directed = !target.isEmpty() && !"0".equals(target);
                        yield ItemOrder.canonical(Wizard.text(body, "request"))
                                && !Wizard.text(body, "selection").isBlank()
                                && (!directed || reference.equals(target) && selected.harmfulTarget())
                                && (ally.isEmpty() || selected != null && ally.equals(selected.name()));
                    }
                    default -> false;
                };
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
    }

    /** Admit a private combat operation on the ordered game stream without waiting for its answer.
     * @param order immutable local choice
     * @return correlated completion, or null when the visit or observation is stale
     * @throws IOException if the stream is unavailable or full
     * @throws IllegalArgumentException on an oversized command
     */
    public CompletableFuture<AccountPacket> combat(CombatOrder order) throws IOException {
        synchronized (transport) {
            if (!permitsCombat(order)) return null;
            return enqueue(AccountPacket.command(0, "belongings", "", "", "", "").special(order.body()));
        }
    }

    /** Count trainer contact changes before the display coalesces releases.
     * @return lifetime contact count for this connection
     */
    public long trainerChanges() {
        synchronized (transport) { return transport.trainerChanges; }
    }

    /** Submit one class choice or practice step against the current personal release.
     * @param body career query or explicit class action
     * @param stay character visit at selection
     * @param generation permission generation at selection
     * @param mentor exact trainer for practice, otherwise null
     * @param contact original trainer contact count
     * @return numbered completion, or null if its authority is no longer current
     * @throws IOException if the stream is unavailable or full
     * @throws IllegalArgumentException on a malformed request
     */
    public CompletableFuture<AccountPacket> career(com.google.protobuf.Struct body, long stay,
                                                    long generation, Actor mentor, long contact) throws IOException {
        synchronized (transport) {
            String action = Wizard.text(body, "action");
            if (!java.util.Set.of("career", "allocate", "specialise", "trial", "exercise").contains(action)
                    || (action.equals("trial") || action.equals("exercise")) != (mentor != null)
                    || !currentObservation(stay, generation, mentor)) return null;
            if (mentor != null) {
                var trainer = nearbyTrainer(latest().play());
                if (contact != transport.trainerChanges || trainer == null || !mentor.sameObservation(trainer)) return null;
            }
            return enqueue(AccountPacket.command(0, "belongings", "", "", "", "").special(body));
        }
    }

    /** Find a personally visible farmer within the practice radius. The server checks obstacles and combat.
     * @param view current personal projection
     * @return trainer eligible for a local practice choice, or null
     */
    public static Actor nearbyTrainer(Play view) {
        if (view == null) return null;
        var mentor = trainer(view);
        if (mentor == null) return null;
        return view.frame().actors().stream().anyMatch(a -> a.observation() == 0
                && Math.hypot(a.x() - mentor.x(), a.y() - mentor.y()) <= 3) ? mentor : null;
    }

    /** Release movement and attacks in submission order even during repair of this visit's view.
     * @param stay original visit number on this connection
     * @param key unique command identifier
     * @return correlated completion, or null when the visit has already ended
     * @throws IOException if the stream is unavailable or full */
    public CompletableFuture<AccountPacket> stop(long stay,String key) throws IOException {
        return releaseAction(stay, key, false);
    }

    /** Keep a spell interruption or movement stop on the original visit, even during view repair.
     * @param stay character visit at submission
     * @param key unique command identifier
     * @param spell whether to interrupt casting instead of movement
     * @return correlated completion or null after withdrawal
     * @throws IOException on an unavailable or full connection
     */
    public CompletableFuture<AccountPacket> releaseAction(long stay, String key, boolean spell) throws IOException {
        synchronized (transport) {
            if (!transport.streaming) throw new IOException("Sendebetrieb erforderlich.");
            if (stay<=0 || stay!=visit() || revoked() || inputClosed()) return null;
            var packet=intention(new Command(spell ? "cancel" : "stop",key,"",0,0));
            return enqueue(packet.withPlay(packet.play().looking(camera)));
        }
    }

    /** Queue one version description, rechecking its release at admission.
     * @param symbol dynamic terrain symbol in the displayed window
     * @param generation permission generation at selection
     * @return numbered answer, or null on withdrawal or an unrecognised symbol
     * @throws IOException if the stream is unavailable or full */
    public CompletableFuture<AccountPacket> definition(char symbol,long generation) throws IOException {
        synchronized (transport) {
            var view=latest();
            if (!Surface.dynamic(symbol) || generation!=invalidations() || view==null
                    || view.play().patch()==null || view.play().patch().cells().indexOf(symbol)<0) return null;
            var body=Wizard.data("symbol",(int)symbol,"action","definition");
            return enqueue(AccountPacket.command(0,"resource","","","","").special(body));
        }
    }

    /** Local admission could not reserve space before sending a request. */
    public static final class AdmissionFull extends IOException {
        /** Serial compatibility of this local transport error. */
        private static final long serialVersionUID = 1L;

        /** @param message exact exhausted queue */
        AdmissionFull(String message) { super(message); }
    }

    /** Recognise a confirmed refusal because the server's admission or background slot was full.
     * @param reply correlated server response
     * @return whether a bounded read retry can be useful
     */
    public static boolean backgroundBusy(AccountPacket reply) {
        return "error".equals(reply.operation()) && ("Eingang ausgelastet. Später erneut versuchen.".equals(reply.message())
                || "Hintergrundübertragungen ausgelastet. Später erneut versuchen.".equals(reply.message()));
    }

    /** Read an image permission from the latest reconstructed live observation.
     * @param symbol dynamic terrain version
     * @param stay original playing visit
     * @return active grant or zero if it was never supplied or has since been withdrawn
     */
    public long imageGrant(char symbol, long stay) {
        synchronized (transport) {
            return stay > 0 && stay == visit() && !revoked() && !inputClosed() ? transport.imageGrant(symbol) : 0;
        }
    }

    /** Queue a texture download only during its original live permission.
     * @param symbol original observed terrain version
     * @param stay original playing visit
     * @param grant original texture permission
     * @return correlated completion or null when the view changed
     * @throws IOException if the current transport cannot accept the request
     */
    public CompletableFuture<AccountPacket> terrainTexture(char symbol, long stay, long grant) throws IOException {
        synchronized (transport) {
            if (grant <= 0 || grant != imageGrant(symbol, stay)) return null;
            return texture(symbol);
        }
    }

    /** Send a privileged preview texture request, fenced separately from personal observations.
     * @param symbol selected surface version
     * @param stay original playing visit
     * @param editor original editor permission
     * @return correlated request or null on authority loss
     * @throws IOException if the transport cannot accept the request
     */
    public CompletableFuture<AccountPacket> wizardTexture(char symbol, long stay, long editor) throws IOException {
        synchronized (transport) {
            if (!Surface.dynamic(symbol) || !inspectionCurrent(stay, editor)) return null;
            return texture(symbol);
        }
    }

    /** Enqueue the existing resource protocol under the authority checked by the caller.
     * @param symbol requested terrain version
     * @return correlated texture body
     * @throws IOException if the current transport cannot accept the request
     */
    private CompletableFuture<AccountPacket> texture(char symbol) throws IOException {
        var body = Wizard.data("symbol", (int) symbol, "action", "image");
        return enqueue(AccountPacket.command(0, "resource", "", "", "", "").special(body));
    }

    /** Keep the deadline and transport reservation independent of a caller dropping its handle.
     * @param packet unnumbered command
     * @return independent completion
     * @throws IOException when admission fails */
    private CompletableFuture<AccountPacket> enqueue(AccountPacket packet) throws IOException {
        var answer=transport.admit(packet).copy().orTimeout(10,TimeUnit.SECONDS);
        answer.whenComplete((reply,error)->{
            if (error instanceof java.util.concurrent.TimeoutException) close();
        });
        return answer.copy();
    }

    /** Preserve each inventory precondition across deliberate repeats on the same connection.
     * @param intent action to submit
     * @return unnumbered request */
    private AccountPacket intention(Command intent) {
        var play = Play.request(intent, transport.pull.sequence());
        if (java.util.Set.of("take", "equip", "unequip").contains(intent.op())) synchronized (submitted) {
            if (!submitted.containsKey(intent.requestId())) {
                if (submitted.size() >= 256) submitted.pollFirstEntry();
                var current=latest();
                submitted.put(intent.requestId(), current==null?inventoryRevision:current.play().inventoryRevision());
            }
            play = play.inventory(submitted.get(intent.requestId()), null, null);
        }
        return AccountPacket.command(0,"play","","","","").withPlay(play);
    }

    /** Fetch the current reconstructed projection and a separate historical result. No intent is repeated.
     * @param request original inventory request key
     * @return fresh frame with a receipt if committed and permitted
     * @throws IOException on transport failure or mismatched response */
    public synchronized AccountPacket receipt(String request) throws IOException {
        if (request == null || request.isBlank() || request.length() > 120)
            throw new IllegalArgumentException("Ungültige Vorgangs-ID.");
        return send(AccountPacket.command(0,"frame","","","","")
                .withPlay(Play.request(null, 0).inventory(null, request, null)));
    }

    /** Perform a group operation on the current session.
     * @param body group action or read
     * @return permitted social state
     * @throws IOException on transport failure */
    public AccountPacket social(com.google.protobuf.Struct body) throws IOException {
        return transport.exchange(AccountPacket.command(0,"social","","","","").special(body));
    }

    /** Submit one live group or chat request on the ordered game connection.
     * @param body read or action with any revision bound when the player chose it
     * @param observed original observation for context actions, otherwise null
     * @param stay character visit at selection
     * @param generation permission generation at selection
     * @return numbered completion, or null if the personal view has been withdrawn
     * @throws IOException on an unavailable or full stream
     */
    public CompletableFuture<AccountPacket> social(com.google.protobuf.Struct body, long stay,
                                                   long generation, Actor observed) throws IOException {
        synchronized (transport) {
            if (!transport.streaming) throw new IOException("Sendebetrieb erforderlich.");
            if (stay <= 0 || stay != visit() || generation != invalidations() || latest() == null
                    || revoked() || inputClosed()) return null;
            if (observed != null && latest().play().frame().actors().stream().noneMatch(observed::sameObservation)) return null;
            return enqueue(AccountPacket.command(0, "social", "", "", "", "").special(body));
        }
    }

    /** Read or update private possessions and character tools.
     * @param body personal tools request
     * @return private snapshot or denial
     * @throws IOException on transport failure */
    public AccountPacket belongings(com.google.protobuf.Struct body) throws IOException {
        return transport.exchange(AccountPacket.command(0,"belongings","","","","").special(body));
    }

    /** Find a personally identified smith. A borrowed appearance cannot grant storage access.
     * @param view current personal projection
     * @return the released interaction partner or null without an unambiguous observation
     */
    public static Actor smith(Play view) {
        return contact(view, Game.SMITH, 1);
    }

    /** Require a personal trainer sighting for learned names.
     * @param view current personal projection
     * @return the trainer or null after withdrawal or ambiguity
     */
    public static Actor trainer(Play view) {
        return contact(view, Game.FARMER, 0);
    }

    /** Find a personally identified villager within the released contact distance.
     * @param view current personal projection
     * @param smith distinguish the smith's delivery point from the farmer
     * @return the released speaker or null when the speaker is unavailable
     */
    public static Actor storyContact(Play view, boolean smith) {
        var speaker=contact(view,smith?Game.SMITH:Game.FARMER,null);
        return nearby(view,speaker,smith?2:3);
    }

    /** Resolve an authored service by its exact role and positive personal reference.
     * @param view current personal projection
     * @param reference original decimal interaction reference
     * @param role permitted role
     * @return the same nearby individual or null */
    public static Actor service(Play view,String reference,Actor.ServiceRole role) {
        for (Actor actor:view.frame().actors()) {
            if (actor.serviceRole()==role && Long.toString(actor.reference()).equals(reference))
                return nearby(view,actor,3);
        }
        return null;
    }

    /** @param view current personal release
     * @param speaker personally identified contact
     * @param reach permitted contact radius
     * @return the same contact within reach of the living character */
    private static Actor nearby(Play view,Actor speaker,double reach) {
        if (speaker==null || "dead".equals(speaker.action()) || "death".equals(speaker.action())) return null;
        for (Actor self:view.frame().actors()) {
            if (self.observation()==0 && self.reference()==0 && !"dead".equals(self.action()) && !"death".equals(self.action()))
                return Math.hypot(self.x()-speaker.x(),self.y()-speaker.y())<=reach?speaker:null;
        }
        return null;
    }

    /** Queue a story action or an owner-only read on the ordered game connection.
     * @param body request chosen from the private tools
     * @param stay visit selected by the player
     * @param generation current permission generation
     * @param contactChanges captured movement and contact counter, null for a read without contact
     * @param speaker original personal observation, null for a read without contact
     * @return numbered completion, or null when the selection has been withdrawn
     * @throws IOException when the connection cannot accept the request
     */
    public CompletableFuture<AccountPacket> story(com.google.protobuf.Struct body,long stay,long generation,
                                                  Long contactChanges,Actor speaker) throws IOException {
        synchronized (transport) {
            if (!currentObservation(stay,generation,speaker)
                    || contactChanges!=null && contactChanges!=transport.itemChanges) return null;
            return enqueue(AccountPacket.command(0,"belongings","","","","").special(body));
        }
    }

    /** Identify a unique authorised partner independently of a public appearance.
     * @param view released personal projection
     * @param name server-defined NPC label
     * @param attitude selected relationship, null when the server decides contact independently
     * @return matching observation or null
     */
    private static Actor contact(Play view, String name, Integer attitude) {
        Actor found = null;
        for (Actor actor : view.frame().actors()) {
            if (actor.observation() == 0 || actor.reference() == 0 || attitude != null && actor.attitude() != attitude
                    || !name.equals(actor.name())) continue;
            if (found != null) return null;
            found = actor;
        }
        return found;
    }

    /** Detect intervening movement, smith or trainer contact or inventory changes, including coalesced updates.
     * @return lifetime counter on this connection, checked alongside visit and permission
     */
    public long itemChanges() {
        synchronized (transport) { return transport.itemChanges; }
    }

    /** Queue a private read or conditional write against the selected streaming view.
     * The receiver cannot replace the position or inventory version during admission.
     * @param body request without a player identity
     * @param stay visit in which the tool was opened
     * @param generation permission generation at selection
     * @param changes position and contact counter of the displayed view
     * @param version displayed inventory revision
     * @return numbered completion, or null if the selection is no longer current
     * @throws IOException if the stream is unavailable or full
     * @throws IllegalArgumentException on an oversized request */
    public CompletableFuture<AccountPacket> belongings(com.google.protobuf.Struct body, long stay,
                                                       long generation, long changes, long version) throws IOException {
        return personal("belongings", body, stay, generation, changes, version);
    }

    /** Bind a native dialogue action to the same personal release as the visible offer.
     * @param body request to display or execute one offer
     * @param stay character visit
     * @param generation permission generation
     * @param changes position and contact counter
     * @param version displayed inventory revision
     * @return numbered completion, or null when the view changed
     * @throws IOException on an unavailable or full connection
     */
    public CompletableFuture<AccountPacket> dialogue(com.google.protobuf.Struct body, long stay,
                                                     long generation, long changes, long version) throws IOException {
        return personal("dialogue", body, stay, generation, changes, version);
    }

    /** Admit a private operation against one confirmed contact and inventory.
     * @param operation private request channel
     * @param body wire arguments
     * @param stay original visit
     * @param generation permission generation
     * @param changes position and contact counter
     * @param version original inventory revision
     * @return numbered completion, or null if the context changed
     * @throws IOException on an unavailable or full connection
     */
    private CompletableFuture<AccountPacket> personal(String operation, com.google.protobuf.Struct body, long stay,
                                                      long generation, long changes, long version) throws IOException {
        synchronized (transport) {
            if (!transport.streaming) throw new IOException("Sendebetrieb erforderlich.");
            var current = latest();
            if (stay <= 0 || stay != visit() || generation != invalidations() || current == null
                    || transport.itemChanges != changes || current.play().inventoryRevision() != version
                    || revoked() || inputClosed()) return null;
            return enqueue(AccountPacket.command(0, operation, "", "", "", "").special(body));
        }
    }

    /** Request the current dialogue or act on a previous offer.
     * @param body smith query or selected offer
     * @return private reply or denial
     * @throws IOException on transport failure */
    public AccountPacket dialogue(com.google.protobuf.Struct body) throws IOException {
        return transport.exchange(AccountPacket.command(0,"dialogue","","","","").special(body));
    }

    /** Send a privileged operation separately from play commands.
     * @param body privilege request, never used to update the game stream
     * @return current wizard response or safe rejection
     * @throws IOException on transport failure
     */
    public AccountPacket wizard(com.google.protobuf.Struct body) throws IOException {
        return transport.exchange(AccountPacket.command(0,"wizard","","","","").special(body));
    }

    /** Queue an inspection on this game connection only while its original release is current.
     * @param body read-only inspection or activation request
     * @param stay original visit identifier
     * @param editor original editor withdrawal counter
     * @return correlated completion, or null once the inspection is obsolete
     * @throws IOException if the live transport cannot accept the request
     */
    public CompletableFuture<AccountPacket> inspect(com.google.protobuf.Struct body, long stay, long editor)
            throws IOException {
        switch (Wizard.text(body, "action")) {
            case "enable", "disable", "inspect", "region" -> { }
            default -> throw new IllegalArgumentException("Unbekannter Kartenauftrag.");
        }
        return editor(body, stay, editor);
    }

    /** Queue one explicit intervention on the still-current playing and editor release.
     * @param body original target and arguments proposed in the separate wizard window
     * @param stay original visit identifier
     * @param editor original editor withdrawal counter
     * @return correlated completion, or null once the inspection is obsolete
     * @throws IOException if the live transport cannot accept the request
     */
    public CompletableFuture<AccountPacket> intervene(com.google.protobuf.Struct body, long stay, long editor)
            throws IOException {
        switch (Wizard.text(body, "action")) {
            case "teleport", "relocate", "createItem", "moveItem", "changeItem", "removeItem", "refill" -> { }
            default -> throw new IllegalArgumentException("Unbekannter Magiereingriff.");
        }
        return editor(body, stay, editor);
    }

    /** Queue a supported terrain operation on the current wizard release.
     * @param body request to inspect, validate, compare or publish a terrain target
     * @param stay original visit identifier
     * @param editor original editor withdrawal counter
     * @return correlated completion, or null once the inspection is obsolete
     * @throws IOException if the live transport cannot accept the request
     */
    public CompletableFuture<AccountPacket> terrain(com.google.protobuf.Struct body, long stay, long editor)
            throws IOException {
        switch (Wizard.text(body, "action")) {
            case "editScope", "region", "editCheck", "editApply", "editHistory", "palette", "upload", "define" -> { }
            default -> throw new IllegalArgumentException("Unbekannter Geländeauftrag.");
        }
        return editor(body, stay, editor);
    }

    /** Queue a supported studio operation on the current wizard release.
     * @param body request to inspect, edit, compare or activate a content draft
     * @param stay original visit identifier
     * @param editor original editor withdrawal counter
     * @return correlated completion, or null once the inspection is obsolete
     * @throws IOException if the live transport cannot accept the request
     */
    public CompletableFuture<AccountPacket> studio(com.google.protobuf.Struct body, long stay, long editor)
            throws IOException {
        if (!Wizard.text(body, "action").equals("studio")) {
            throw new IllegalArgumentException("Unbekannter Studioauftrag.");
        }
        switch (Wizard.text(body, "mode")) {
            case "reload", "put", "rules", "undo", "redo", "preview", "export", "compare", "adopt",
                 "restore", "publish", "discard" -> { }
            default -> throw new IllegalArgumentException("Unbekannte Studioaktion.");
        }
        return editor(body, stay, editor);
    }

    /** @param body supported world authoring request @param stay original visit @param editor original editor grant
     * @return correlated completion, or null once the inspection is obsolete
     * @throws IOException if the live transport cannot accept the request */
    public CompletableFuture<AccountPacket> worldRelease(com.google.protobuf.Struct body,long stay,long editor)
            throws IOException {
        if (!Wizard.text(body,"action").equals("world-release"))
            throw new IllegalArgumentException("Unbekannter Weltfreigabeauftrag.");
        switch (Wizard.text(body,"mode")) {
            case "export","begin","part","compare","compare-page","compare-value","compare-choice","compare-apply",
                    "status","status-definitions","preview","preview-page","preview-dependencies","preview-yields",
                    "preview-items","preview-fights","confirm","rollback","discard" -> { }
            default -> throw new IllegalArgumentException("Unbekannte Aktion für Weltfreigaben.");
        }
        return editor(body,stay,editor);
    }

    /** Bind a supported privileged request to the current authority under the transport lock.
     * @param body validated operation envelope
     * @param stay original visit identifier
     * @param editor original editor withdrawal counter
     * @return correlated completion, or null once the inspection is obsolete
     * @throws IOException if the live transport cannot accept the request
     */
    private CompletableFuture<AccountPacket> editor(com.google.protobuf.Struct body, long stay, long editor)
            throws IOException {
        synchronized (transport) {
            if (!transport.streaming) throw new IOException("Sendebetrieb erforderlich.");
            if (!inspectionCurrent(stay, editor)) return null;
            return enqueue(AccountPacket.command(0, "wizard", "", "", "", "").special(body));
        }
    }

    /** Verify the privileged release on the transport that issued it.
     * @param stay original visit identifier
     * @param editor original editor withdrawal counter
     * @return whether the visit and inspection remain current
     */
    public boolean inspectionCurrent(long stay, long editor) {
        synchronized (transport) {
            return stay > 0 && stay == visit() && editor == editorLosses() && !revoked() && !inputClosed();
        }
    }

    /** Resolve an authorised terrain resource.
     * @param symbol observed terrain version
     * @param image true for PNG, false for the public description
     * @return validated response header
     * @throws IOException on protocol failure or denied access
     */
    public com.google.protobuf.Struct resource(char symbol,boolean image) throws IOException {
        var request=Wizard.data("symbol",(int)symbol,"action",image?"image":"definition");
        var result=transport.exchange(AccountPacket.command(0,"resource","","","","").special(request));
        if (result.special()==null) throw new IOException("Ressource nicht verfügbar.");
        return result.special();
    }

    /**
     * Dispatch the next game request and maintain its private merge state.
     * @param request unnumbered command
     * @return matching response
     * @throws IOException on a protocol error
     */
    private AccountPacket send(AccountPacket request) throws IOException {
        var updates=transport.pull;
        var op=request.operation();
        if (op.equals("frame") && request.play() == null) request=request.withPlay(Play.request(null,updates.sequence()));
        if (request.play()!=null) {
            var play=request.play().looking(camera);
            if ("frame".equals(op) && play.query()==null) play=play.exploring(missing());
            request=request.withPlay(play);
        }
        var reply=transport.exchange(request);
        if (reply.operation().equals("expired") || reply.operation().equals("signedOut")
                || reply.operation().equals("destination") || reply.operation().equals("roster")
                && (op.equals("leave") || op.equals("journey") || op.equals("enter"))) {
            updates.clear();
            synchronized (submitted) { submitted.clear(); }
            inventoryRevision = null;
            camera=null;
        }
        if (!reply.operation().equals("frame")) return reply;
        if (reply.play()==null) throw new IOException("Spielstand fehlt.");
        if (transport.streaming) {
            inventoryRevision=reply.play().inventoryRevision();
            return reply;
        }
        var complete=currentPull(reply)?updates.apply(reply.play()):null;
        if (complete==null) {
            transport.gap();
            String query=request.play()==null?null:request.play().query();
            if (query==null && reply.play().result()!=null) query=reply.play().result().request();
            var recovery=AccountPacket.command(0,"frame","","","","")
                    .withPlay(Play.request(null,0).looking(camera).inventory(null,query,null));
            long caller=reply.request();
            var original=reply.play().result();
            var feedback=reply.play().frame();
            reply=transport.exchange(recovery);
            if (!reply.operation().equals("frame") || reply.play()==null) throw new IOException("Spielstand fehlt.");
            reply=reply.withPlay(recovered(reply.play(),original)).forRequest(caller);
            if (request.play()!=null && request.play().intention()!=null) validateReceipt(request,reply);
            if (reply.play().base()!=0 || (complete=updates.apply(reply.play()))==null) {
                throw new IOException("Spielstand nicht synchron.");
            }
            complete=feedback(complete,feedback,request.play()==null?null:request.play().intention());
        }
        inventoryRevision = reply.play().inventoryRevision();
        transport.reconstructed(reply.play());
        return reply.withPlay(reply.play().merged(complete,updates.terrain()));
    }

    /** Preserve matching command feedback across a projection replacement.
     * @param fresh accepted replacement baseline
     * @param prior feedback from a discarded delta
     * @param intent command that caused the delta or null for a poll
     * @return current projection with the correlated response for the caller only */
    public static Frame feedback(Frame fresh,Frame prior,Command intent) {
        if (intent==null || prior==null || !intent.requestId().equals(prior.replyId())
                || prior.replyId().isEmpty() || prior.replyId().equals(fresh.replyId())
                && (prior.notice().isEmpty() || prior.notice().equals(fresh.notice())))
            return fresh;
        return new Frame(fresh.revision(),fresh.actors(),fresh.ground(),fresh.types(),fresh.inventory(),fresh.gait(),
                prior.notice(),prior.replyId(),fresh.amounts(),fresh.groundGrades());
    }

    /** Keep a confirmed booking independent of a lost view baseline.
     * @param full replacement projection
     * @param original validated receipt on the discarded delta, if present
     * @return replacement with the same historical result
     * @throws IOException if the authority contradicts the first result */
    public static Play recovered(Play full,InventoryResult original) throws IOException {
        if (original==null) return full;
        if (full.result()!=null && !original.equals(full.result())) throw new IOException("Widersprüchliche Belege.");
        return full.inventory(full.inventoryRevision(),full.query(),original);
    }

    /** Fetch an explicit comparison frame in pull mode.
     * @param acknowledged sequence managed by a manual consumer, zero for full state
     * @return wire changes without advancing the automatic consumer
     * @throws IOException on protocol failure
     */
    public synchronized AccountPacket poll(long acknowledged) throws IOException {
        if (transport.streaming) throw new IOException("Abruf im Sendebetrieb unzulässig.");
        var request=AccountPacket.command(0,"frame","","","","").withPlay(Play.request(null,acknowledged).looking(camera));
        var reply=transport.exchange(request);
        return reply;
    }

    /** Send a fieldless account request.
     * @param op command without fields
     * @return matching response
     * @throws IOException on communication failure
     */
    public AccountPacket send(String op) throws IOException { return send(op,"","","",""); }

    /** Locate the last change that may invalidate offscreen pages on the display thread.
     * @return sequence of a replacement within the current visit, or zero */
    public long mapReset() { return transport.streaming?transport.feed.mapReset():transport.pull.mapReset(); }

    /** Get the latest selection without blocking the rendering thread.
     * @return missing private history or null for a covered viewport */
    private Recall missing() { return transport.streaming?transport.feed.missing():transport.pull.missing(); }

    /** Check whether to issue a separate read for personal history.
     * @return true when the latest display has entered an unrequested region */
    public boolean needsMemory() { return missing()!=null; }

    /** Detect a lost transport before submitting new work.
     * @return whether the remote endpoint has closed the input side */
    public boolean inputClosed() { return transport.closed(); }

    /** Distinguish an explicit session end from an unexpected transport loss.
     * @return whether the server revoked this session */
    public boolean revoked() { return transport.revoked; }

    /** Distinguish a replacement permission from a change of visit on this transport.
     * @return visit number from the last accepted withdrawal, zero before any transition */
    public long visit() { return transport.scope().visit(); }

    /** @return whether a planned automatic transition is still being delivered */
    public boolean relocating() { return transport.relocating(); }

    /** @return newly authorized automatic arrival, once per transition */
    public Roster relocation() {
        var arrival=relocationDetail();
        return arrival==null?null:arrival.roster();
    }

    /** @param roster confirmed account visit
     * @param notice optional public destination caption */
    public record Relocation(Roster roster,String notice) {}

    /** @return newly authorized automatic arrival and caption, once per transition */
    public Relocation relocationDetail() {
        var arrival=transport.relocation();
        if (arrival!=null) {
            synchronized (submitted) { submitted.clear(); }
            inventoryRevision=null;
            camera=null;
        }
        return arrival;
    }

    /** Check whether local tools must revoke data before displaying a replacement.
     * @return monotonic count of losses on this connection */
    public long invalidations() { return transport.invalidations; }

    /** Distinguish a view refresh from an actual editor revocation.
     * @return editor loss generation */
    public long editorLosses() { return transport.editorLosses; }

    /** Reject a manually requested view after loss of its permission.
     * Callers must also match the owning visit because travel resets sequence numbers.
     * @param reply completed manual frame
     * @return whether it remains eligible for display */
    public boolean currentPull(AccountPacket reply) { return transport.feed.permits(reply.play()); }

    /** Validate a group answer queued for the screen.
     * @param reply completed request
     * @return whether it is still the current group result */
    public boolean currentGroup(AccountPacket reply) { return reply.request()==transport.feed.social; }

    /** Filter a group answer again at the UI boundary.
     * @param reply completed response for any tool
     * @return group summary after revocation or the original response */
    public AccountPacket authorised(AccountPacket reply) {
        if (reply==null || !"social".equals(reply.operation()) || currentGroup(reply)) return reply;
        return reply.messagesOnly(reply.request()<=transport.departed);
    }

    /** Sample the last reconstructed view at a single instant before the next request.
     * @return age in nanoseconds, negative while unavailable */
    public long viewAge() { return transport.age(); }

    @Override public void close() { transport.close(); }

    /** Reject unsolicited or mismatched inventory results.
     * @param request original intention
     * @param reply prospective frame
     * @throws IOException on an unsolicited or unrelated receipt */
    public static void validateReceipt(AccountPacket request,AccountPacket reply) throws IOException {
        if (reply.play()==null || reply.play().result()==null) return;
        if (!reply.operation().equals("frame") && !reply.operation().equals("outcome")) throw new IOException("Unerwarteter Beleg.");
        var result=reply.play().result();
        var play=request.play();
        if (play!=null) {
            var intent=play.intention();
            if (intent==null && request.operation().equals("frame") && result.request().equals(play.query())) return;
            if (intent!=null && request.operation().equals("play") && play.query()==null
                    && InventoryResult.supports(intent.op())
                    && result.request().equals(intent.requestId()) && result.action().equals(intent.op())
                    && result.item().equals(intent.item())) return;
        }
        throw new IOException("Unerwarteter Beleg.");
    }
}
