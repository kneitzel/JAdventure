package org.jadv.protocol;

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
import static org.jadv.protocol.Wire.Kind.*;

/** Serial binary writer and independent, ordered WebSocket listener. No caller holds the writer during a reply. */
final class ClientTransport implements WebSocket.Listener,AutoCloseable {
    /** Shared daemon client for reconnects. */
    private static final HttpClient CLIENT=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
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
    private Wire.Scope scope=new Wire.Scope(0,0);
    /** Terminal revocation must not start a resume attempt. */
    volatile boolean revoked;
    /** FX must process a loss even when a replacement has already arrived. */
    volatile long invalidations;
    /** Editor lifetime is independent of the ordinary frame cursor. */
    volatile long editorLosses;
    /** Earlier answers may no longer disclose former group chat. */
    volatile long departed;
    /** Negotiation must complete before admission of account requests. */
    private boolean ready;
    /** Terminal on failure. */
    private volatile boolean closed;
    /** Notification only. UI processing must stay outside the callback. */
    private volatile Runnable listener=()->{};
    /** A correlated outcome that arrived without a usable view basis. */
    private AccountPacket recovery;
    /** Byte, application and recovery counters for this transport. */
    private long sent,received,applied,rebuilds,withdrawals,lastView;
    /** Oldest queued packet delay and number of overlapping requests. */
    private long maximumWait,peak;

    /**
     * Connect the listener before starting the sole outbound worker.
     * @param address validated base address
     * @param streaming true for autonomous updates
     * @throws java.util.concurrent.CompletionException when the socket cannot be opened
     */
    ClientTransport(URI address,boolean streaming) {
        this.streaming=streaming;
        socket=CLIENT.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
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
        lastView=System.nanoTime();
        applied++;
    }

    /** Withdraw the rendered view before either receiver waits for recovery. */
    synchronized void gap() {
        lastView=0;
        invalidations++;
        if (!streaming) feed.lost();
        rebuilds++;
        listener.run();
    }

    /** Capture age and observation time under the same lock.
     * @return nanoseconds since the most recently applied view or negative on loss */
    synchronized long age() { return lastView==0 || closed?-1:System.nanoTime()-lastView; }

    /** Assign request IDs at writer admission, independent of caller scheduling.
     * @param packet local command
     * @return matching reply
     * @throws IOException on rejection, connection loss, timeout or protocol violation */
    AccountPacket exchange(AccountPacket packet) throws IOException {
        Pending pending;
        synchronized (this) {
            boolean hello="hello".equals(packet.operation());
            if (closed) throw new IOException("Verbindung geschlossen.");
            if (hello && request!=0 || !hello && !ready)
                return new AccountPacket(0,AccountPacket.VERSION,"error","","","","","Zuerst Version vereinbaren.",
                        false,false,false,Roster.EMPTY,null,null);
            var command=packet.forRequest(++request);
            var wire=hello?Wire.greeting(false,streaming,false)
                    :scope.message(REQUEST,0,0,ByteString.copyFrom(command.encode()));
            var bytes=wire.encode();
            var slot=capacity.take(bytes.length,false);
            if (slot==null) throw new IOException("Anfragefenster voll.");
            pending=new Pending(command,new CompletableFuture<>(),slot);
            try { enqueue(bytes,false); }
            catch (IOException failure) { slot.close(); throw failure; }
            waiting.put(request,pending);
            peak=Math.max(peak,waiting.size());
        }
        try {
            return pending.result.get(10,TimeUnit.SECONDS);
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

    /** Charge and queue the encoded message in its priority class.
     * @param bytes complete encoded request
     * @param urgent control passes ordinary requests
     * @throws IOException on exhausted admission */
    private void enqueue(byte[] bytes,boolean urgent) throws IOException {
        var slot=capacity.take(bytes.length,urgent);
        if (slot==null) throw new IOException("Sendewarteschlange voll.");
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
            boolean travel=loss==Wire.Loss.VISIT;
            if (!scope.next(travel).equals(wire.scope())) throw invalid();
            if (loss.editor()) editorLosses++;
            if (loss.group()) departed=request;
            scope=wire.scope();
            withdrawals++;
            if (loss==Wire.Loss.SESSION && streaming) {
                revoked=true;
                fail(new IOException("Sitzung beendet."));
                return;
            }
            transfers.close();
            feed.clear(travel,true);
            invalidations++;
            lastView=0;
            if (travel || loss==Wire.Loss.SESSION) {
                recovery=null;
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

    /** Reconstruct authorised views before completing a request or notifying observers.
     * @param packet unwrapped response or push
     * @param now monotonic receipt time
     * @throws IOException on receipt mismatch, invalid update or control overload */
    private void accept(AccountPacket packet,long now) throws IOException {
        var pending=waiting.get(packet.request());
        if (pending==null) {
            if (packet.request()!=0 || !streaming || !"frame".equals(packet.operation())
                    || packet.play()==null || packet.play().result()!=null) throw invalid();
        } else AccountConnection.validateReceipt(pending.request,packet);
        if (streaming && "frame".equals(packet.operation())) {
            var result=feed.apply(packet);
            if (result==null) {
                if (pending!=null) {
                    if (recovery!=null) throw invalid();
                    recovery=packet;
                }
                gap();
                signal(REBUILD,0);
                return;
            }
            reconstructed(result.play());
            signal(APPLIED,result.play().sequence());
            if (recovery!=null) {
                var original=recovery;
                recovery=null;
                var intent=waiting.get(original.request()).request.play().intention();
                var feedback=AccountConnection.feedback(result.play().frame(),original.play().frame(),intent);
                deliver(result.forRequest(original.request()).withPlay(
                        AccountConnection.recovered(result.play(),original.play().result()).merged(feedback,result.play().patch())));
            }
            if (pending==null) listener.run();
            else deliver(result);
        } else deliver(packet);
    }

    /** Release the request reservation and wake its original caller.
     * @param packet validated correlated reply
     * @throws IOException on unsolicited completion */
    private void deliver(AccountPacket packet) throws IOException {
        var pending=waiting.remove(packet.request());
        if (pending==null) throw invalid();
        pending.slot.close();
        if ("social".equals(packet.operation())) packet=feed.group(packet);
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
        recovery=null;
        feed.clear(true,false);
        invalidations++;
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
