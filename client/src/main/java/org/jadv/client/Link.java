package org.jadv.client;

import javafx.application.Platform;
import org.jadv.protocol.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** One disposable, ordered connection. No commands survive a reconnect. */
final class Link implements WebSocket.Listener, AutoCloseable {
    /** Shared transport for successive sessions. */
    private static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    /** Message receiver on the application thread. */
    private final Consumer<Message> receiver;
    /** Disconnect handler. */
    private final Consumer<String> error;
    /** Partial text frame. */
    private final StringBuilder buffer=new StringBuilder();
    /** Avoids events from a previous login. */
    private final AtomicBoolean closed=new AtomicBoolean();
    /** Current socket. */
    private volatile WebSocket socket;
    /** Serializes outgoing writes. */
    private CompletableFuture<?> pending=CompletableFuture.completedFuture(null);

    /** Creates one client connection.
     * @param receiver incoming complete events
     * @param error reason for disconnection
     */
    Link(Consumer<Message> receiver,Consumer<String> error) {
        this.receiver=receiver;
        this.error=error;
    }

    /** Opens the session with a local WS or verified WSS server.
     * @param address base address
     * @param profile selected test identity
     */
    void connect(String address,String profile) {
        try {
            var uri=URI.create(address.strip());
            if (uri.getHost()==null || uri.getRawUserInfo()!=null || uri.getQuery()!=null || uri.getFragment()!=null
                    || !Set.of("","/").contains(uri.getPath())
                    || !("wss".equals(uri.getScheme()) || ("ws".equals(uri.getScheme())
                        && Set.of("127.0.0.1","localhost","[::1]").contains(uri.getHost())))) {
                throw new IllegalArgumentException();
            }
            HTTP.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(4))
                    .buildAsync(uri.resolve("/play/"+profile),this)
                    .exceptionally(e -> { fail("Verbindung fehlgeschlagen. Läuft der Server?"); return null; });
        } catch (IllegalArgumentException ex) {
            fail("Bitte eine gültige Adresse wie ws://127.0.0.1:8787 eingeben.");
        }
    }

    /** {@inheritDoc} */
    @Override public void onOpen(WebSocket ws) {
        socket=ws;
        if (closed.get()) ws.abort();
        else ws.request(1);
    }

    /** {@inheritDoc} */
    @Override public CompletionStage<?> onText(WebSocket ws,CharSequence part,boolean last) {
        if (buffer.length()+part.length()>65536) {
            fail("Spielnachricht zu groß.");
        } else if (!last) {
            buffer.append(part);
            ws.request(1);
        } else {
            try {
                var response=Game.JSON.readValue(buffer.append(part).toString(),Message.class);
                buffer.setLength(0);
                if (response.error()!=null) fail(response.error());
                else Platform.runLater(()-> {
                    if (!closed.get()) {
                        try {
                            receiver.accept(response);
                            ws.request(1);
                        } catch (RuntimeException e) {
                            e.printStackTrace();
                            fail("Spielstand oder Modell konnte nicht geladen werden.");
                        }
                    }
                });
            } catch (IOException | RuntimeException e) {
                fail("Spielnachricht unlesbar.");
            }
        }
        return null;
    }

    /** {@inheritDoc} */
    @Override public CompletionStage<?> onClose(WebSocket ws,int status,String reason) {
        fail("Verbindung zum Server beendet.");
        return null;
    }

    /** {@inheritDoc} */
    @Override public void onError(WebSocket ws,Throwable problem) {
        fail("Verbindung unterbrochen. Bitte erneut verbinden.");
    }

    /** Reports exactly one disconnection.
     * @param reason localized explanation
     */
    private void fail(String reason) {
        if (closed.compareAndSet(false,true)) {
            if (socket!=null) socket.abort();
            Platform.runLater(()->error.accept(reason));
        }
    }

    /** Queues one intention on the current session.
     * @param cmd operation with fresh ID
     */
    void send(Command cmd) {
        if (closed.get() || socket==null) return;
        try {
            String text=Game.JSON.writeValueAsString(cmd);
            pending=pending.thenCompose(ignored->socket.sendText(text,true)).exceptionally(e-> {
                fail("Befehl konnte nicht gesendet werden.");
                return null;
            });
        } catch (IOException e) {
            fail("Ungültiger Befehl.");
        }
    }

    /** Creates a non-movement intention.
     * @param op operation
     * @param item optional item ID
     * @return command
     */
    static Command action(String op,String item) {
        return new Command(op,UUID.randomUUID().toString(),item,0,0);
    }

    /** {@inheritDoc} */
    @Override public void close() {
        if (closed.compareAndSet(false,true) && socket!=null) {
            pending.whenComplete((v,e)->socket.sendClose(WebSocket.NORMAL_CLOSURE,""));
        }
    }
}
