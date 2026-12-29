package org.jadv.protocol.connection;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.codec.Wire;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Surface;

import static org.jadv.protocol.codec.Wire.Kind.*;

/** Serial binary writer and independent, ordered WebSocket listener. No caller holds the writer during a reply. */
final class ClientTransport implements WebSocket.Listener,AutoCloseable {
    /** Shared daemon client for reconnects. */
    static final HttpClient CLIENT=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    /** Request retained to check the purpose of the reply.
     * @param request original operation
     * @param result completed only by the listener
     * @param slot charged until the reply or disconnect */
    private record Pending(AccountPacket request,CompletableFuture<AccountPacket> result,Capacity.Reservation slot) {}
    /** Item in the one writer queue.
     * @param bytes validated message
     * @param until last permitted dispatch time in nanoseconds
     * @param slot retained until the send finishes */
    private record Send(byte[] bytes,long until,Capacity.Reservation slot) {}
    /** One connection-wide capacity including partial transfers. */
    private final Capacity capacity=new Capacity();
    /** Private receive window. */
    private final Transfers transfers=new Transfers(capacity);
    /** Fragments of a single WebSocket message, subject to binary limits. */
    private final Wire.Fragments fragments=new Wire.Fragments();
    /** Admission order of game commands. */
    private final ArrayDeque<Send> sends=new ArrayDeque<>();
    /** Control can pass pending commands before their binary handoff. */
    private final ArrayDeque<Send> control=new ArrayDeque<>();
    /** Outstanding replies, addressed by the local request number. */
    private final HashMap<Long,Pending> waiting=new HashMap<>();
    /** The server can reject cancelled transfers just after switching the visit.
     * Retain only their numbers, for at most one transition. */
    private final java.util.HashSet<Long> retired=new java.util.HashSet<>();
    /** Inbound reconstruction for streaming connections. */
    final ViewFeed feed=new ViewFeed();
    /** A pull request owns its cursor for the full exchange. Detach it at loss without
     * waiting on the request thread or mutating an in-progress reconstruction. */
    volatile Updates pull=new Updates();
    /** Negotiated on opening and unchanged throughout this connection. */
    final boolean streaming;
    /** Transport never reused after loss. */
    private final WebSocket socket;
    /** Monotonic receive deadline independent of view acknowledgements. */
    private final Heartbeat heartbeat=new Heartbeat(System.nanoTime());
    /** Connection-local identifiers, never sent as credentials. */
    private long request;
    /** Current inbound and outbound authority. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
    private volatile Wire.Scope scope=new Wire.Scope(0,0);
    /** Await an account roster after an autonomous visit transition. */
    private volatile boolean relocating;
    /** New authority for the display to install once. */
    private AccountConnection.Relocation relocation;

    /** @return true until the display consumes the authorized new visit */
    boolean relocating() { return relocating; }

    /** @return one authorized replacement roster, or null */
    synchronized AccountConnection.Relocation relocation() {
        var next=relocation;
        if (next!=null) {
            relocation=null;
            relocating=false;
        }
        return next;
    }
    /** Terminal revocation must not start a resume attempt. */
    volatile boolean revoked;
    /** FX must process a loss even when a replacement has already arrived. */
    volatile long invalidations;
    /** Count revision, storage contact and actor position changes even when the display skips an update. */
    long itemChanges;
    /** Change count for the personally accessible trainer, including unrendered releases. */
    long trainerChanges;
    /** Current trainer contact from the most recent ordered release. */
    private Actor mentor;
    /** Editor lifetime is independent of the ordinary frame cursor. */
    volatile long editorLosses;
    /** Current live texture permissions, updated on every reconstructed frame. */
    private final java.util.Map<Character, Long> imageGrants = new java.util.HashMap<>();
    /** Last patch considered for image access. */
    private Patch imagePatch;
    /** A removed and later rediscovered symbol must have a different grant. */
    private long imageGrant;
    /** Earlier answers may no longer disclose former group chat. */
    volatile long departed;
    /** Negotiation must complete before admission of account requests. */
    private boolean ready;
    /** Terminal on failure. */
    private volatile boolean closed;
    /** Notification only. UI processing must stay outside the callback. */
    private volatile Runnable listener=()->{};
    /** Only the feedback and receipt survive a broken view. Bounded by outstanding requests.
     * @param feedback personal message and action key without any observation or location
     * @param receipt validated historical result, if present */
    private record Outcome(Frame feedback,InventoryResult receipt) {}
    /** Replies awaiting the next valid baseline, keyed by their original request numbers. */
    private final HashMap<Long,Outcome> recovery=new HashMap<>();
    /** Byte, application and recovery counters for this transport. */
    private long sent,received,applied,rebuilds,withdrawals,lastView;
    /** Oldest queued packet delay and number of overlapping requests. */
    private long maximumWait,peak;

    /** Connect using the ordinary shared client.
     * @param address validated base address
     * @param streaming true for autonomous updates
     */
    ClientTransport(URI address,boolean streaming) {
        this(address,streaming,CLIENT);
    }

    /**
     * Connect the listener before starting the sole outbound worker.
     * @param address validated base address
     * @param streaming true for autonomous updates
     * @param client HTTP client with the trust policy for this origin
     * @throws java.util.concurrent.CompletionException when the socket cannot be opened
     */
    ClientTransport(URI address,boolean streaming,HttpClient client) {
        this.streaming=streaming;
        socket=client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                .buildAsync(address.resolve("/account"),this).join();
        Thread.startVirtualThread(this::write);
    }

    /** Replace the UI dispatch notification.
     * @param action lightweight notice after application, withdrawal or loss */
    void observe(Runnable action) { listener=action; }

    /** Check whether this transport has ended.
     * @return whether the connection is unusable */
    boolean closed() { return closed || socket.isInputClosed(); }

    /** Snapshot the counters under the admission lock.
     * @return monotonic time and bounded transport counters without account data */
    synchronized AccountConnection.Statistics statistics() {
        return new AccountConnection.Statistics(request,sent,received,applied,rebuilds,withdrawals,
                lastView,maximumWait,peak,capacity.bytes());
    }

    /** Record application in either delivery mode, after reconstruction has succeeded.
     * @param play accepted view in this visit */
    synchronized void reconstructed(Play play) {
        if (closed || !streaming && !feed.confirm(play)) return;
        if (streaming) images(play.patch());
        lastView=System.nanoTime();
        applied++;
    }

    /** Withdraw the rendered view before either receiver waits for recovery. */
    synchronized void gap() {
        lastView=0;
        invalidations++;
        images(null);
        if (!streaming) feed.lost();
        rebuilds++;
        listener.run();
    }

    /** Maintain live image permissions before notifying a possibly slower display.
     * @param patch newly accepted terrain, null on withdrawal
     */
    private void images(Patch patch) {
        if (patch == imagePatch) return;
        imagePatch = patch;
        if (patch == null) {
            imageGrants.clear();
            return;
        }
        var visible = new java.util.HashSet<Character>();
        String cells = patch.cells();
        for (int i = 0; i < cells.length(); i++) {
            char symbol = cells.charAt(i);
            if (Surface.dynamic(symbol) && !patch.remembered(i)) visible.add(symbol);
        }
        imageGrants.keySet().retainAll(visible);
        visible.forEach(symbol -> imageGrants.computeIfAbsent(symbol, ignored -> ++imageGrant));
    }

    /** Read one permission under the caller's transport lock.
     * @param symbol currently visible terrain version
     * @return the active grant, or zero when absent
     */
    long imageGrant(char symbol) { return imageGrants.getOrDefault(symbol, 0L); }

    /** Capture age and observation time under the same lock.
     * @return nanoseconds since the most recently applied view or negative on loss */
    synchronized long age() { return lastView==0 || closed?-1:System.nanoTime()-lastView; }

    /** Assign request IDs at writer admission, independent of caller scheduling.
     * @param packet local command
     * @return matching reply
     * @throws IOException on rejection, connection loss, timeout or protocol violation */
    AccountPacket exchange(AccountPacket packet) throws IOException {
        try {
            return admit(packet).get(10,TimeUnit.SECONDS);
        } catch (InterruptedException stopped) {
            close();
            Thread.currentThread().interrupt();
            throw new IOException("Abgebrochen.",stopped);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
            close();
            if (failure.getCause() instanceof IOException reason) throw reason;
            throw new IOException("Server nicht erreichbar.",failure);
        }
    }

    /** Enqueue in caller order without waiting for the peer. Keep the reservation until completion.
     * @param packet local command
     * @return the listener-owned reply
     * @throws IOException on connection loss or exhausted capacity */
    synchronized CompletableFuture<AccountPacket> admit(AccountPacket packet) throws IOException {
        boolean hello="hello".equals(packet.operation());
        if (closed) throw new IOException("Verbindung geschlossen.");
        if (hello && request!=0 || !hello && !ready)
            return CompletableFuture.completedFuture(new AccountPacket(0,AccountPacket.VERSION,"error","","","","","Zuerst Version vereinbaren.",
                    false,false,false,Roster.EMPTY,null,null));
        var command=packet.forRequest(++request);
        var wire=hello?Wire.greeting(false,streaming,false)
                :scope.message(REQUEST,0,0,ByteString.copyFrom(command.encode()));
        var bytes=wire.encode();
        var slot=capacity.take(bytes.length,false);
        if (slot==null) throw new AccountConnection.AdmissionFull("Anfragefenster voll.");
        var pending=new Pending(command,new CompletableFuture<>(),slot);
        try { enqueue(bytes,false); }
        catch (IOException failure) { slot.close(); throw failure; }
        waiting.put(request,pending);
        peak=Math.max(peak,waiting.size());
        return pending.result;
    }

    /** Charge and queue the encoded message in its priority class.
     * @param bytes complete encoded request
     * @param urgent control passes ordinary requests
     * @throws IOException on exhausted admission */
    private void enqueue(byte[] bytes,boolean urgent) throws IOException {
        var slot=capacity.take(bytes.length,urgent);
        if (slot==null) throw new AccountConnection.AdmissionFull("Sendewarteschlange voll.");
        (urgent?control:sends).addLast(new Send(bytes,System.nanoTime()+5_000_000_000L,slot));
        notifyAll();
    }

    /** Queue a connection control independently of game input.
     * @param kind acknowledgement, rebuild or heartbeat
     * @param value sequence or challenge
     * @throws IOException on bounded queue pressure */
    private void signal(Wire.Kind kind,long value) throws IOException {
        enqueue(scope.control(kind,value).encode(),true);
    }

    /** Poll deadlines even on quiet connections.
     * @return next charge or null after termination
     * @throws InterruptedException on writer cancellation
     * @throws IOException on liveness or transfer timeout */
    private synchronized Send next() throws InterruptedException,IOException {
        while (!closed) {
            long now=System.nanoTime();
            transfers.check(now);
            long ping=heartbeat.check(now);
            if (ping<0) throw new IOException("Lebenszeichen fehlt.");
            if (ping>0 && ready) signal(PING,ping);
            if (!control.isEmpty()) return control.removeFirst();
            if (!sends.isEmpty()) return sends.removeFirst();
            wait(100);
        }
        return null;
    }

    /** One writer. A failed transport cannot consume a later operation. */
    private void write() {
        try {
            for (Send send;(send=next())!=null;) {
                try (var slot=send.slot) {
                    long left=send.until-System.nanoTime();
                    if (left<=0) throw new IOException("Sendefrist abgelaufen.");
                    socket.sendBinary(ByteBuffer.wrap(send.bytes),true).get(left,TimeUnit.NANOSECONDS);
                    synchronized (this) {
                        sent+=send.bytes.length;
                        maximumWait=Math.max(maximumWait,5_000_000_000L-left);
                    }
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (Exception failed) {
            fail(new IOException("Übertragung fehlgeschlagen.",failed));
        } finally { close(); }
    }

    @Override public CompletionStage<?> onBinary(WebSocket ws,ByteBuffer data,boolean last) {
        try {
            synchronized (this) {
                if (closed) return null;
                var bytes=fragments.append(data,last);
                if (bytes!=null) receive(bytes);
            }
            ws.request(1);
        } catch (IOException failure) { fail(failure); }
        catch (RuntimeException failure) { fail(new IOException("Ungültige Antwort.",failure)); }
        return null;
    }

    /** Validate and dispatch one complete transport message under the connection lock.
     * @param bytes complete transport message
     * @throws IOException on invalid direction, greeting, scope or correlation */
    private void receive(byte[] bytes) throws IOException {
        received+=bytes.length;
        long now=System.nanoTime();
        Wire wire;
        try { wire=Wire.decode(bytes); }
        catch (IOException failure) {
            if (!ready) throw new IOException("Protokollversion oder Pflichtfunktion nicht unterstützt.",failure);
            throw failure;
        }
        heartbeat.heard(now,wire.kind()==PONG?wire.value():0);
        if (!ready) {
            if (wire.kind()!=READY || !waiting.containsKey(1L)) throw invalid();
            var agreement=wire.agree();
            if (agreement.push()!=streaming) throw new IOException("Pflichtfunktion nicht unterstützt.");
            ready=true;
            deliver(new AccountPacket(1,AccountPacket.VERSION,"ready","","","","","",
                    false,false,agreement.registrations(),Roster.EMPTY,null,null));
            return;
        }
        if (wire.kind()==PING) { signal(PONG,wire.value()); return; }
        if (wire.kind()==PONG) return;
        if (scope.supersedes(wire.scope())) return;
        if (wire.kind()==WITHDRAW) {
            var loss=Wire.Loss.from(wire.value());
            boolean travel=loss.travel();
            if (!scope.next(travel).equals(wire.scope())) throw invalid();
            if (loss.editor()) editorLosses++;
            if (loss.group()) departed=request;
            scope=wire.scope();
            if (travel) {
                relocation=null;
                relocating=loss==Wire.Loss.RELOCATION;
            }
            withdrawals++;
            if (loss==Wire.Loss.SESSION && streaming) {
                revoked=true;
                fail(new IOException("Sitzung beendet."));
                return;
            }
            transfers.close();
            feed.clear(travel,true);
            invalidations++;
            images(null);
            lastView=0;
            if (travel && streaming) retireViews();
            if (travel || loss==Wire.Loss.SESSION) {
                recovery.clear();
                if (!streaming) pull=new Updates();
            }
            listener.run();
            return;
        }
        if (!scope.equals(wire.scope())) throw invalid();
        AccountPacket reply=switch (wire.kind()) {
            case RESPONSE,UPDATE -> AccountPacket.decode(wire.body().toByteArray(),true);
            case START,BLOCK,FINISH -> transfers.read(wire,now);
            default -> throw invalid();
        };
        if (reply==null) return;
        if (reply.version()!=AccountPacket.VERSION || wire.kind()==UPDATE && reply.request()!=0
                || wire.kind()==RESPONSE && reply.request()==0) throw invalid();
        accept(reply,now);
    }

    /** Release outstanding play, belongings and social calls before a lost reply can time out a later visit. */
    private void retireViews() {
        retired.clear();
        waiting.values().removeIf(pending -> {
            if (pending.request.play()==null && !"belongings".equals(pending.request.operation())
                    && !"social".equals(pending.request.operation())) return false;
            retired.add(pending.request.request());
            pending.slot.close();
            pending.result.completeExceptionally(new IOException("Aufenthalt beendet."));
            return true;
        });
    }

    /** Reconstruct authorised views before completing a request or notifying observers.
     * @param packet unwrapped response or push
     * @param now monotonic receipt time
     * @throws IOException on receipt mismatch, invalid update or control overload */
    private void accept(AccountPacket packet,long now) throws IOException {
        if (packet.request()==0 && "relocated".equals(packet.operation())) {
            if (!relocating || relocation!=null || packet.play()!=null || packet.roster().equals(Roster.EMPTY)) throw invalid();
            relocation=new AccountConnection.Relocation(packet.roster(),packet.message());
            listener.run();
            return;
        }
        if (recovery.containsKey(packet.request())) throw invalid();
        var pending=waiting.get(packet.request());
        if (pending==null) {
            if ("error".equals(packet.operation()) && retired.remove(packet.request())) return;
            if (packet.request()!=0 || !streaming || !"frame".equals(packet.operation())
                    || packet.play()==null || packet.play().result()!=null) throw invalid();
        } else AccountConnection.validateReceipt(pending.request,packet);
        if (streaming && "frame".equals(packet.operation())) {
            var previous=feed.latest();
            var result=feed.apply(packet);
            if (result==null) {
                if (pending!=null) {
                    var frame=packet.play().frame();
                    var feedback=new Frame(0,java.util.List.of(),java.util.Map.of(),java.util.Map.of(),
                            java.util.Set.of(),"",frame.notice(),frame.replyId());
                    recovery.put(packet.request(),new Outcome(feedback,packet.play().result()));
                }
                gap();
                signal(REBUILD,0);
                return;
            }
            if (previous==null || movedOrChanged(previous.play(),result.play())) itemChanges++;
            var trainer = AccountConnection.nearbyTrainer(result.play());
            if (previous==null || (mentor == null ? trainer != null : !mentor.sameObservation(trainer))) trainerChanges++;
            mentor = trainer;
            reconstructed(result.play());
            signal(APPLIED,result.play().sequence());
            for (var entry:recovery.entrySet()) {
                long caller=entry.getKey();
                var original=entry.getValue();
                var intent=waiting.get(caller).request.play().intention();
                var feedback=AccountConnection.feedback(result.play().frame(),original.feedback(),intent);
                // The replacement can itself answer a different, concurrent receipt query.
                var fresh=result.play().inventory(result.play().inventoryRevision(),null,original.receipt());
                deliver(result.forRequest(caller).withPlay(fresh.merged(feedback,result.play().patch())));
            }
            recovery.clear();
            if (pending==null) listener.run();
            else deliver(result);
        } else deliver(packet);
    }

    /** Detect loss or change of a personal interaction partner.
     * @param prior previous permitted contact, possibly absent
     * @param next latest permitted contact, possibly absent
     * @return true if an earlier read can no longer be trusted
     */
    private static boolean changedContact(Actor prior, Actor next) {
        return prior != next && (prior == null || next == null || prior.observation() != next.observation()
                || prior.reference() != next.reference() || prior.x() != next.x() || prior.y() != next.y());
    }

    /** Detect loss of the context in which the player could inspect personal storage or trainer presets.
     * @param before prior personal projection
     * @param after latest complete projection
     * @return whether the private revision, own position, smith or trainer contact changed or cannot be verified */
    private static boolean movedOrChanged(Play before, Play after) {
        if (!java.util.Objects.equals(before.inventoryRevision(), after.inventoryRevision())) return true;
        if (changedContact(AccountConnection.smith(before), AccountConnection.smith(after))
                || changedContact(AccountConnection.trainer(before), AccountConnection.trainer(after))
                || changedContact(AccountConnection.storyContact(before,false), AccountConnection.storyContact(after,false))
                || changedContact(AccountConnection.storyContact(before,true), AccountConnection.storyContact(after,true))) return true;
        for (Actor prior : before.frame().actors()) {
            if (prior.observation() != 0) continue;
            for (Actor current : after.frame().actors()) {
                if (current.observation() == 0) return !current.name().equals(prior.name())
                        || prior.x() != current.x() || prior.y() != current.y();
            }
            break;
        }
        return true;
    }

    /** Release the request reservation and wake its original caller.
     * @param packet validated correlated reply
     * @throws IOException on unsolicited completion */
    private void deliver(AccountPacket packet) throws IOException {
        var pending=waiting.remove(packet.request());
        if (pending==null) throw invalid();
        pending.slot.close();
        if ("social".equals(packet.operation())) packet=feed.group(packet);
        else if ("social".equals(pending.request.operation())) feed.social=0;
        if (!streaming && "frame".equals(packet.operation()) && packet.play()!=null) feed.received(packet.play());
        pending.result.complete(packet);
    }

    /** Describe a protocol violation without disclosing packet data.
     * @return safe diagnostic */
    private static IOException invalid() { return new IOException("Unerwartete Spielnachricht."); }

    @Override public CompletionStage<?> onClose(WebSocket ws,int status,String reason) {
        close();
        return null;
    }

    @Override public void onError(WebSocket ws,Throwable error) { close(); }

    /** Close the stream once and fail every pending exchange.
     * @param reason failure propagated to every waiting caller */
    private synchronized void fail(IOException reason) {
        if (closed) return;
        closed=true;
        editorLosses++;
        if (socket!=null) socket.abort();
        pull=new Updates();
        fragments.clear();
        transfers.close();
        recovery.clear();
        feed.clear(true,false);
        invalidations++;
        images(null);
        for (var pending:waiting.values()) {
            pending.slot.close();
            pending.result.completeExceptionally(reason);
        }
        waiting.clear();
        for (var queue:java.util.List.of(control,sends)) {
            queue.forEach(send->send.slot.close());
            queue.clear();
        }
        notifyAll();
        listener.run();
    }

    @Override public void close() { fail(new IOException("Verbindung unterbrochen.")); }
}
