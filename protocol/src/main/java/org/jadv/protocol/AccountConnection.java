package org.jadv.protocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/** Serial request/response transport for a single game account. Call from a background worker. */
public final class AccountConnection implements AutoCloseable, WebSocket.Listener {
    /** One outstanding operation. A zero-length response indicates connection loss. */
    private final ArrayBlockingQueue<byte[]> replies = new ArrayBlockingQueue<>(1);
    /** Bounded fragment accumulator. */
    private final ByteArrayOutputStream fragments = new ByteArrayOutputStream();
    /** Shared daemon client for reconnects. */
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    /** Transport to close after use. */
    private final WebSocket socket;
    /** Optional viewport, independent of the character's target. */
    private Point camera;

    /** @param centre detached viewport, null returns to following the character */
    public synchronized void look(Point centre) { camera=centre; }

    /** Last view accepted from this connection. */
    private final Updates updates=new Updates();
    /** Revision of the last reconstructed personal inventory. */
    private Long inventoryRevision;
    /** Original preconditions for deliberate retries on the same connection. */
    private final java.util.LinkedHashMap<String,Long> submitted = new java.util.LinkedHashMap<>();
    /** Per-connection request counter. */
    private long sequence;
    /** A failed exchange cannot be correlated with another request. */
    private volatile boolean closed;

    /**
     * @param address base server URI
     * @throws IllegalArgumentException for malformed or unprotected remote addresses
     */
    public AccountConnection(URI address) {
        validate(address);
        socket = CLIENT.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                .buildAsync(address.resolve("/account"),this).join();
    }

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
        return send(AccountPacket.command(++sequence,op,login,password,next,token));
    }

    /**
     * @param op character operation
     * @param data creation or selection
     * @return correlated account response
     * @throws IOException if the exchange fails
     */
    public synchronized AccountPacket send(String op,Roster data) throws IOException {
        return send(AccountPacket.command(++sequence,op,"","","","").withRoster(data));
    }

    /**
     * @param intent input without any player identity
     * @return correlated play response
     * @throws IOException if the exchange fails
     */
    public synchronized AccountPacket play(Command intent) throws IOException {
        var play = Play.request(intent, updates.sequence());
        if (java.util.Set.of("take", "equip", "unequip").contains(intent.op())) {
            if (!submitted.containsKey(intent.requestId())) {
                if (submitted.size() >= 256) submitted.pollFirstEntry();
                submitted.put(intent.requestId(), inventoryRevision);
            }
            play = play.inventory(submitted.get(intent.requestId()), null, null);
        }
        return send(AccountPacket.command(++sequence,"play","","","","").withPlay(play));
    }

    /** Fetch the current full projection and a separate historical result. No intent is repeated.
     * @param request original inventory request key
     * @return fresh frame with a receipt if committed and permitted
     * @throws IOException on transport failure or mismatched response */
    public synchronized AccountPacket receipt(String request) throws IOException {
        if (request == null || request.isBlank() || request.length() > 120)
            throw new IllegalArgumentException("Ungültige Vorgangs-ID.");
        return send(AccountPacket.command(++sequence,"frame","","","","")
                .withPlay(Play.request(null, 0).inventory(null, request, null)));
    }

    /** @param body group action or read
     * @return permitted social state
     * @throws IOException on transport failure */
    public synchronized AccountPacket social(com.google.protobuf.Struct body) throws IOException {
        return checked(AccountPacket.command(++sequence,"social","","","","").special(body));
    }

    /** @param body personal tools request
     * @return private snapshot or denial
     * @throws IOException on transport failure */
    public synchronized AccountPacket belongings(com.google.protobuf.Struct body) throws IOException {
        return checked(AccountPacket.command(++sequence,"belongings","","","","").special(body));
    }

    /** @param body smith query or selected offer
     * @return private reply or denial
     * @throws IOException on transport failure */
    public synchronized AccountPacket dialogue(com.google.protobuf.Struct body) throws IOException {
        return checked(AccountPacket.command(++sequence,"dialogue","","","","").special(body));
    }

    /**
     * @param body privilege request, never used to update the game stream
     * @return current wizard response or safe rejection
     * @throws IOException on transport failure
     */
    public synchronized AccountPacket wizard(com.google.protobuf.Struct body) throws IOException {
        return checked(AccountPacket.command(++sequence,"wizard","","","","").special(body));
    }

    /**
     * @param symbol observed terrain version
     * @param image true for PNG, false for the public description
     * @return validated response header
     * @throws IOException on protocol failure or denied access
     */
    public synchronized com.google.protobuf.Struct resource(char symbol,boolean image) throws IOException {
        var request=Wizard.data("symbol",(int)symbol,"action",image?"image":"definition");
        var result=checked(AccountPacket.command(++sequence,"resource","","","","").special(request));
        if (result.special()==null) throw new IOException("Ressource nicht verfügbar.");
        return result.special();
    }

    /**
     * @param request numbered command
     * @return matching response
     * @throws IOException on a protocol error
     */
    private AccountPacket send(AccountPacket request) throws IOException {
        var op=request.operation();
        if (op.equals("frame") && request.play() == null) request=request.withPlay(Play.request(null,updates.sequence()));
        if (request.play()!=null) request=request.withPlay(request.play().looking(camera));
        var reply=checked(request);
        if (reply.operation().equals("signedOut") || reply.operation().equals("roster")
                && (op.equals("leave") || op.equals("journey") || op.equals("enter"))) {
            updates.clear();
            submitted.clear();
            inventoryRevision = null;
            camera=null;
        }
        if (!reply.operation().equals("frame")) return reply;
        if (reply.play()==null) throw new IOException("Spielstand fehlt.");
        var complete=updates.apply(reply.play());
        if (complete==null) {
            String query=request.play()==null?null:request.play().query();
            if (query==null && reply.play().result()!=null) query=reply.play().result().request();
            var recovery=AccountPacket.command(++sequence,"frame","","","","")
                    .withPlay(Play.request(null,0).looking(camera).inventory(null,query,null));
            var original=reply.play().result();
            var feedback=reply.play().frame();
            reply=checked(recovery);
            if (!reply.operation().equals("frame") || reply.play()==null) throw new IOException("Spielstand fehlt.");
            reply=reply.withPlay(recovered(reply.play(),original)).forRequest(request.request());
            if (request.play()!=null && request.play().intention()!=null) validateReceipt(request,reply);
            if (reply.play().base()!=0 || (complete=updates.apply(reply.play()))==null) {
                throw new IOException("Spielstand nicht synchron.");
            }
            complete=feedback(complete,feedback,request.play()==null?null:request.play().intention());
        }
        inventoryRevision = reply.play().inventoryRevision();
        return reply.withPlay(reply.play().merged(complete));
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
                prior.notice(),prior.replyId());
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
        var request=AccountPacket.command(++sequence,"frame","","","","").withPlay(Play.request(null,acknowledged).looking(camera));
        var reply=checked(request);
        return reply;
    }

    /**
     * @param request numbered request
     * @return validated wire reply
     * @throws IOException on mismatched headers or transport failure
     */
    private AccountPacket checked(AccountPacket request) throws IOException {
        var reply = exchange(request.encode());
        if (reply.request()!=sequence || reply.version()!=AccountPacket.VERSION) {
            close();
            throw new IOException("Protokollversion oder Antwortnummer ungültig.");
        }
        validateReceipt(request,reply);
        return reply;
    }

    /**
     * @param op command without fields
     * @return matching response
     * @throws IOException on communication failure
     */
    public AccountPacket send(String op) throws IOException { return send(op,"","","",""); }

    /**
     * @param bytes encoded request
     * @return decoded reply
     * @throws IOException on failed exchange
     */
    private AccountPacket exchange(byte[] bytes) throws IOException {
        if (closed) throw new IOException("Verbindung geschlossen.");
        try {
            socket.sendBinary(ByteBuffer.wrap(bytes),true).get(5,TimeUnit.SECONDS);
            byte[] response = replies.poll(10,TimeUnit.SECONDS);
            if (response == null || response.length==0) throw new IOException("Verbindung unterbrochen.");
            return AccountPacket.decode(response,true);
        } catch (IOException failure) {
            close();
            throw failure;
        } catch (InterruptedException interrupted) {
            close();
            Thread.currentThread().interrupt();
            throw new IOException("Abgebrochen.",interrupted);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
            close();
            throw new IOException("Server nicht erreichbar.",failure);
        }
    }

    @Override public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
        if (data.remaining()>262144-fragments.size()) {
            ws.abort();
            replies.offer(new byte[0]);
            return null;
        }
        while (data.hasRemaining()) fragments.write(data.get());
        if (last) {
            replies.offer(fragments.toByteArray());
            fragments.reset();
        }
        ws.request(1);
        return null;
    }

    /** @return whether the remote endpoint has closed the input side */
    public boolean inputClosed() { return socket.isInputClosed(); }

    @Override public CompletionStage<?> onClose(WebSocket ws,int status,String reason) {
        replies.offer(new byte[0]);
        return null;
    }

    @Override public void onError(WebSocket ws,Throwable error) { replies.offer(new byte[0]); }

    @Override public void close() {
        closed=true;
        socket.abort();
        replies.offer(new byte[0]);
    }

    /** @param request original intention
     * @param reply prospective frame
     * @throws IOException on an unsolicited or unrelated receipt */
    static void validateReceipt(AccountPacket request,AccountPacket reply) throws IOException {
        if (reply.play()==null || reply.play().result()==null) return;
        if (!reply.operation().equals("frame")) throw new IOException("Beleg ohne Spielstand.");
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
