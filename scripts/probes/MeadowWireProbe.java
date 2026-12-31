import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.MeadowProtocol;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.Transport;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Drive the packaged meadow WebSocket with a file-backed headless diagnostic.
 *
 * <p>Select a local profile and provide the port and exchange directory to
 * {@link #main(String[])}. The probe publishes observations after receiving
 * confirmed play frames, so it can debug the wire independently of native window
 * input and rendering.</p>
 */
final class MeadowWireProbe implements WebSocket.Listener {
    /** Ordered messages released by the endpoint. */
    private final LinkedBlockingQueue<Transport> messages = new LinkedBlockingQueue<>();
    /** One binary message, which the JDK may deliver in fragments. */
    private final ByteArrayOutputStream fragments = new ByteArrayOutputStream();
    /** Whether the network owner reported termination of this socket. */
    private volatile boolean closed;
    /** Next client request sequence. */
    private long sequence;
    /** Whether the profile was accepted. */
    private boolean joined;
    /** Window-equivalent test observation. */
    private String status = "CONNECTING";
    /** Current command outcome. */
    private String outcome = "";
    /** Last confirmed frame for this recipient. */
    private Play confirmed = Play.getDefaultInstance();

    /**
     * Open a single generated-wire test peer.
     * @param arguments profile, port, and temporary harness mailbox
     * @throws Exception if the probe cannot connect or publish observations
     */
    public static void main(String[] arguments) throws Exception {
        new MeadowWireProbe().run(arguments[0], Integer.parseInt(arguments[1]), Path.of(arguments[2]));
    }

    /** Create an isolated wire probe. */
    private MeadowWireProbe() { }

    /**
     * Send and receive one session from a temporary mailbox operated by P230.
     * @param profile exact local profile
     * @param port local TCP port
     * @param mailbox command and observation directory
     * @throws Exception if network or mailbox access fails
     */
    private void run(String profile, int port, Path mailbox) throws Exception {
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var socket = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(4))
                    .buildAsync(URI.create("ws://127.0.0.1:" + port + MeadowProtocol.PATH), this).join();
            send(socket, Transport.newBuilder().setHello(MeadowProtocol.greeting()));
            String previous = "";
            try {
                for (;;) {
                    Transport next;
                    while ((next = messages.poll()) != null) {
                        if (next.hasReady() && MeadowProtocol.matches(next.getReady())) {
                            send(socket, Transport.newBuilder().setRequest(command("enter")
                                    .setRoster(Roster.newBuilder().setSelected(profile))));
                        } else if (next.hasResponse()) {
                            var response = next.getResponse();
                            switch (response.getOperation()) {
                                case "enter" -> {
                                    status = response.getMessage();
                                    joined = "ENTERED".equals(status) && next.getVisit() == 1;
                                }
                                case "play" -> outcome = response.getPlay().hasReceipt()
                                        ? response.getPlay().getReceipt().getAction() + " "
                                            + response.getPlay().getReceipt().getMessage()
                                        : "move " + response.getMessage();
                                case "leave" -> {
                                    if (!"LEFT".equals(response.getMessage())) {
                                        throw new IllegalStateException("Server did not confirm leave");
                                    }
                                    status = "LEFT";
                                    publish(mailbox, observation(profile));
                                    return;
                                }
                                default -> throw new IllegalStateException("Unexpected operation");
                            }
                        } else if (next.hasUpdate()) {
                            confirmed = next.getUpdate().getPlay();
                        }
                    }
                    if (closed && joined) {
                        joined = false;
                        status = "CONNECTION_CLOSED";
                    }
                    String observed = observation(profile);
                    if (!observed.equals(previous)) {
                        publish(mailbox, observed);
                        previous = observed;
                    }
                    Path pending = mailbox.resolve("command");
                    if (Files.exists(pending)) {
                        String[] args = Files.readString(pending).strip().split(" ");
                        Files.delete(pending);
                        if ("leave".equals(args[0])) {
                            if (!joined) {
                                return;
                            }
                            send(socket, visit().setRequest(command("leave")));
                        } else if ("click".equals(args[0])) {
                            send(socket, visit().setRequest(command("play")
                                    .setPlay(click(Double.parseDouble(args[1]), Double.parseDouble(args[2])))));
                            Files.writeString(mailbox.resolve("dispatched"), "click");
                        } else if ("equip".equals(args[0])) {
                            send(socket, visit().setRequest(command("play")
                                    .setPlay(possession("equip", confirmed.getInventory(0)))));
                        } else {
                            throw new IllegalStateException("Unknown test command");
                        }
                    }
                    Thread.sleep(5);
                }
            } finally {
                socket.abort();
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer bytes, boolean last) {
        try {
            byte[] data = new byte[bytes.remaining()];
            bytes.get(data);
            fragments.writeBytes(data);
            if (last) {
                messages.add(Transport.parseFrom(fragments.toByteArray()));
                fragments.reset();
            }
            socket.request(1);
            return null;
        } catch (com.google.protobuf.InvalidProtocolBufferException failure) {
            socket.abort();
            return java.util.concurrent.CompletableFuture.failedFuture(failure);
        }
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
        closed = true;
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public void onError(WebSocket socket, Throwable error) {
        closed = true;
    }

    /**
     * Atomically hand over a complete decoded observation.
     * @param mailbox harness directory
     * @param observation current observation
     * @throws java.io.IOException if the harness directory cannot be written
     */
    private void publish(Path mailbox, String observation) throws java.io.IOException {
        Path pending = mailbox.resolve("observation.tmp");
        Files.writeString(pending, observation);
        Files.move(pending, mailbox.resolve("observation"), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Convert the test's selected ground position to an intent using the actual projection.
     * @param x ground east
     * @param y ground north
     * @return request body for a visible piece or empty ground
     */
    private Play click(double x, double y) {
        return confirmed.getItemsList().stream().filter(item -> item.hasX() && item.getX() == x && item.getY() == y)
                .findFirst().map(item -> possession("pickup", item.getId()))
                .orElseGet(() -> Play.newBuilder().setAction("move").setX(x).setY(y).build());
    }

    /**
     * Serialize the received details for comparison by the local harness.
     * @param profile the receiving profile
     * @return plain text observation of the wire frame
     */
    private String observation(String profile) {
        var result = new StringBuilder("status ").append(status).append("\noutcome ").append(outcome).append('\n');
        confirmed.getActorsList().forEach(actor -> {
            String name = actor.getName();
            result.append("actor ").append(name).append(' ').append(actor.getX()).append(' ').append(actor.getY()).append('\n');
            result.append("projection actor ").append(name).append('\n');
            if (actor.getEquipmentList().contains("SHIELD")) {
                result.append("projection shield ").append(name).append('\n');
            }
            if (profile.equals(name)) {
                actor.getSlotsList().forEach(slot -> result.append("equipped ")
                        .append(slot.getSlot()).append(' ').append(slot.getItem()).append('\n'));
            }
        });
        confirmed.getItemsList().stream().filter(item -> item.hasX()).forEach(item -> {
            result.append("ground ").append(item.getId()).append(' ').append(item.getType())
                    .append(' ').append(item.getX()).append(' ').append(item.getY()).append('\n');
            result.append("projection ground ").append(item.getId()).append('\n');
        });
        confirmed.getInventoryList().forEach(id -> result.append("inventory ").append(id).append('\n'));
        return result.toString();
    }

    /**
     * Wrap a freshly numbered account request.
     * @param operation command name
     * @return request builder
     */
    private Account.Builder command(String operation) {
        return Account.newBuilder().setRequest(++sequence).setVersion(MeadowProtocol.VERSION).setOperation(operation);
    }

    /** {@return an envelope addressed to the admitted visit} */
    private Transport.Builder visit() {
        return Transport.newBuilder().setVisit(1).setRelease(1);
    }

    /**
     * Submit a new possession operation.
     * @param action pickup or equip
     * @param item projected item identity
     * @return generated payload
     */
    private Play possession(String action, String item) {
        return Play.newBuilder().setAction(action).setItem(item).setActionId(UUID.randomUUID().toString()).build();
    }

    /**
     * Write one complete generated message.
     * @param socket connected transport
     * @param message outgoing envelope
     */
    private void send(WebSocket socket, Transport.Builder message) {
        socket.sendBinary(ByteBuffer.wrap(message.build().toByteArray()), true).join();
    }
}
