package org.jadv.protocol;

import java.io.IOException;
import java.net.URI;

/** Independent account channels on one ordered connection. Blocking calls belong on background workers. */
public final class AccountConnection implements AutoCloseable {
    /** Validated origin for cross-server transport policy. */
    private final URI origin;
    /** One reader, one writer, independently correlated operations. */
    private final ClientTransport transport;
    /** Optional viewport, independent of the character's target. */
    private Point camera;

    /** @param centre detached viewport, null returns to following the character */
    public synchronized void look(Point centre) { camera=centre; }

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
        try (var target=new AccountConnection(destination(plan.message()))) {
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

    /**
     * @param address base server URI
     * @param streaming request autonomous updates starting with the first view
     * @throws IllegalArgumentException for malformed or unprotected remote addresses
     * @throws java.util.concurrent.CompletionException when the socket cannot be opened
     */
    public AccountConnection(URI address,boolean streaming) {
        validate(address);
        origin=address;
        transport=new ClientTransport(address,streaming);
    }

    /** Register a lightweight stream observer.
     * @param notice enqueue a check for updated or revoked state, without blocking the listener */
    public void observe(Runnable notice) { transport.observe(notice); }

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

    /**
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

    /**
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

    /**
     * @param op character operation
     * @param data creation or selection
     * @return correlated account response
     * @throws IOException if the exchange fails
     */
    public synchronized AccountPacket send(String op,Roster data) throws IOException {
        return send(AccountPacket.command(0,op,"","","","").withRoster(data));
    }

    /**
     * @param intent input without any player identity
     * @return correlated play response
     * @throws IOException if the exchange fails
     */
    public synchronized AccountPacket play(Command intent) throws IOException {
        var play = Play.request(intent, transport.pull.sequence());
        if (java.util.Set.of("take", "equip", "unequip").contains(intent.op())) {
            if (!submitted.containsKey(intent.requestId())) {
                if (submitted.size() >= 256) submitted.pollFirstEntry();
                var current=latest();
                submitted.put(intent.requestId(), current==null?inventoryRevision:current.play().inventoryRevision());
            }
            play = play.inventory(submitted.get(intent.requestId()), null, null);
        }
        return send(AccountPacket.command(0,"play","","","","").withPlay(play));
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

    /** @param body group action or read
     * @return permitted social state
     * @throws IOException on transport failure */
    public AccountPacket social(com.google.protobuf.Struct body) throws IOException {
        return transport.exchange(AccountPacket.command(0,"social","","","","").special(body));
    }

    /** @param body personal tools request
     * @return private snapshot or denial
     * @throws IOException on transport failure */
    public AccountPacket belongings(com.google.protobuf.Struct body) throws IOException {
        return transport.exchange(AccountPacket.command(0,"belongings","","","","").special(body));
    }

    /** @param body smith query or selected offer
     * @return private reply or denial
     * @throws IOException on transport failure */
    public AccountPacket dialogue(com.google.protobuf.Struct body) throws IOException {
        return transport.exchange(AccountPacket.command(0,"dialogue","","","","").special(body));
    }

    /**
     * @param body privilege request, never used to update the game stream
     * @return current wizard response or safe rejection
     * @throws IOException on transport failure
     */
    public AccountPacket wizard(com.google.protobuf.Struct body) throws IOException {
        return transport.exchange(AccountPacket.command(0,"wizard","","","","").special(body));
    }

    /**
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
            submitted.clear();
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

    /** @param fresh accepted replacement baseline
     * @param prior feedback from a discarded delta
     * @param intent command that caused the delta or null for a poll
     * @return current projection with the correlated response for the caller only */
    static Frame feedback(Frame fresh,Frame prior,Command intent) {
        if (intent==null || prior==null || !intent.requestId().equals(prior.replyId())
                || prior.replyId().isEmpty() || prior.replyId().equals(fresh.replyId())
                && (prior.notice().isEmpty() || prior.notice().equals(fresh.notice())))
            return fresh;
        return new Frame(fresh.revision(),fresh.actors(),fresh.ground(),fresh.types(),fresh.inventory(),fresh.gait(),
                prior.notice(),prior.replyId(),fresh.amounts());
    }

    /** Keep a confirmed booking independent of a lost view baseline.
     * @param full replacement projection
     * @param original validated receipt on the discarded delta, if present
     * @return replacement with the same historical result
     * @throws IOException if the authority contradicts the first result */
    static Play recovered(Play full,InventoryResult original) throws IOException {
        if (original==null) return full;
        if (full.result()!=null && !original.equals(full.result())) throw new IOException("Widersprüchliche Belege.");
        return full.inventory(full.inventoryRevision(),full.query(),original);
    }

    /**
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

    /**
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

    /** @param request original intention
     * @param reply prospective frame
     * @throws IOException on an unsolicited or unrelated receipt */
    static void validateReceipt(AccountPacket request,AccountPacket reply) throws IOException {
        if (reply.play()==null || reply.play().result()==null) return;
        if (!reply.operation().equals("frame") && !reply.operation().equals("outcome")) throw new IOException("Unerwarteter Beleg.");
        var result=reply.play().result();
        var play=request.play();
        if (play!=null) {
            var intent=play.intention();
            if (intent==null && request.operation().equals("frame") && result.request().equals(play.query())) return;
            if (intent!=null && request.operation().equals("play") && play.query()==null
                    && result.request().equals(intent.requestId()) && result.action().equals(intent.op())
                    && result.item().equals(intent.item())) return;
        }
        throw new IOException("Unerwarteter Beleg.");
    }
}
