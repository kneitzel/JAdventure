package de.jadventure.client;

import com.jme3.asset.AssetManager;
import com.jme3.scene.Node;
import de.jadventure.facade.game.client.protocol.MeadowProtocol;
import de.jadventure.facade.game.client.protocol.Transport;

/**
 * Drive the local meadow session on the render thread.
 *
 * <p>Create a session with the selected local profile, scene root and camera.
 * {@link #update()} drains link events and advances the greeting and entry flow.
 * An accepted world frame replaces the current {@link LocalMeadowScene} and updates
 * the camera. Requests staged by the input handlers affect the projection only
 * when the server confirms the new state.
 * The transport's callback and frame responsibilities belong to {@link MeadowLink}.</p>
 */
final class MeadowSession {
    /** Named local profile chosen at startup. */
    private final String profile;
    /** Network link for precisely one visit. */
    private final MeadowLink link;
    /** Confirmed player and item markers. */
    private final LocalMeadowScene scene;
    /** Camera route shared by the standalone preview and the demo. */
    private final CameraRig camera;
    /** Current connection status. */
    private String status = "CONNECTING";
    /** Current action receipt status for the local profile. */
    private String outcome = "";
    /** Whether the server accepted entry. */
    private boolean joined;
    /** Whether local input requested leave. */
    private boolean leaving;
    /** Whether the server confirmed persistence of the visit on exit. */
    private boolean left;

    /**
     * Attach the display and request a direct loopback connection.
     * @param options profile and port values
     * @param world scene root
     * @param assets packaged jME material and font loader
     * @param camera current camera
     */
    MeadowSession(Options options, Node world, AssetManager assets, CameraRig camera) {
        this.camera = camera;
        profile = options.profile();
        scene = new LocalMeadowScene(world, assets);
        link = new MeadowLink(profile, options.port());
    }

    /**
     * Observe ordered network events on the rendering owner and update the window.
     * @return profile, connection status and current command outcome for the window title
     */
    String update() {
        Object event;
        while ((event = link.poll()) != null) {
            switch (event) {
                case MeadowLink.Opened ignored -> link.greet();
                case MeadowLink.End end -> {
                    if (joined || "CONNECTING".equals(status)) {
                        status = end.status();
                    }
                    joined = false;
                }
                case Transport message -> receive(message);
                default -> throw new IllegalStateException("Unknown meadow event");
            }
        }
        return "JAdventure V2 - " + profile + "  " + status + (outcome.isEmpty() ? "" : "  " + outcome);
    }

    /**
     * Accept responses from the local dialect and apply complete private frames to the renderer.
     * @param message binary envelope now decoded
     */
    private void receive(Transport message) {
        if (message.hasReady() && message.getVisit() == 0 && message.getRelease() == 0
                && MeadowProtocol.matches(message.getReady())) {
            link.enter();
        } else if (message.hasResponse() && message.getResponse().getVersion() == MeadowProtocol.VERSION) {
            var account = message.getResponse();
            switch (account.getOperation()) {
                case "enter" -> {
                    status = account.getMessage();
                    joined = "ENTERED".equals(status) && message.getVisit() == 1 && message.getRelease() == 1;
                    if (!joined) {
                        link.close();
                    }
                }
                case "play" -> {
                    if (joined && message.getVisit() == 1 && message.getRelease() == 1) {
                        outcome = account.getPlay().hasReceipt()
                                ? account.getPlay().getReceipt().getAction() + " " + account.getPlay().getReceipt().getMessage()
                                : "move " + account.getMessage();
                    }
                }
                case "leave" -> left = message.getVisit() == 1 && message.getRelease() == 1
                        && "LEFT".equals(account.getMessage());
                default -> { }
            }
        } else if (joined && message.hasUpdate() && message.getVisit() == 1 && message.getRelease() == 1
                && message.getUpdate().getVersion() == MeadowProtocol.VERSION) {
            var play = message.getUpdate().getPlay();
            if (play.getSequence() <= scene.confirmed().getSequence() || !play.getTerrain().hasExtent()) {
                return;
            }
            int extent = play.getTerrain().getExtent();
            int width = (extent & 0x7fff) + 1;
            int height = (extent >>> 15) + 1;
            if (width > 64 || height > 64) {
                status = "INVALID_MEADOW_EXTENT";
                joined = false;
                link.close();
                return;
            }
            play.getActorsList().stream().filter(actor -> profile.equals(actor.getName())).findFirst().ifPresent(actor -> {
                camera.accept(actor.getX(), actor.getY(), width, height);
                scene.apply(play);
            });
        }
    }

    /**
     * Aim at a confirmed floor marker or walk towards an open spot.
     * @param x design pixel east
     * @param y design pixel south
     */
    void click(double x, double y) {
        if (!joined || leaving || !scene.confirmed().hasTerrain()) {
            return;
        }
        CameraRig.Point point = camera.ground(x, y);
        for (var item : scene.confirmed().getItemsList()) {
            if (item.hasX() && Math.floor(item.getX()) == Math.floor(point.x()) && Math.floor(item.getY()) == Math.floor(point.y())) {
                link.possess("pickup", item.getId());
                return;
            }
        }
        link.move(point);
    }

    /** Ask the server to equip the earliest carried shield. */
    void equip() {
        if (joined && !leaving) {
            var frame = scene.confirmed();
            frame.getItemsList().stream().filter(item -> !item.hasX() && "SHIELD".equals(item.getType())
                            && frame.getInventoryList().contains(item.getId()))
                    .findFirst().ifPresent(item -> link.possess("equip", item.getId()));
        }
    }

    /**
     * Start a graceful exit when playing.
     * @return whether the window can close immediately
     */
    boolean exit() {
        if (!joined) {
            return true;
        }
        if (!leaving) {
            leaving = true;
            status = "LEAVING";
            link.leave();
        }
        return false;
    }

    /**
     * Inspect whether an exit is confirmed or interrupted.
     * @return whether the window may now close
     */
    boolean done() {
        return leaving && (left || !joined);
    }

    /** Close an abandoned desktop or a confirmed visit. */
    void close() {
        link.close();
    }

    /**
     * Record confirmed state and actual attached geometry from the render thread.
     * @return ordered text state used by the local desktop probe
     */
    String observation() {
        var frame = scene.confirmed();
        var result = new StringBuilder("status ").append(left ? "LEFT" : status).append('\n');
        result.append("outcome ").append(outcome).append('\n');
        frame.getActorsList().forEach(actor -> {
            result.append("actor ").append(actor.getName()).append(' ').append(actor.getX())
                    .append(' ').append(actor.getY()).append('\n');
            if (actor.getName().equals(profile)) {
                actor.getSlotsList().forEach(slot -> result.append("equipped ")
                        .append(slot.getSlot()).append(' ').append(slot.getItem()).append('\n'));
            }
        });
        frame.getItemsList().stream().filter(item -> item.hasX()).forEach(item -> result.append("ground ").append(item.getId()).append(' ')
                .append(item.getType()).append(' ').append(item.getX()).append(' ').append(item.getY()).append('\n'));
        frame.getInventoryList().forEach(id -> result.append("inventory ").append(id).append('\n'));
        scene.rendered().forEach(marker -> result.append("marker ").append(marker).append('\n'));
        return result.toString();
    }

    /**
     * Settings of one local desktop run.
     * @param profile exact demo profile name
     * @param port local TCP port
     */
    record Options(String profile, int port) {
        /** Validate the user-facing profile and port before opening a native window. */
        Options {
            if (!MeadowProtocol.PROFILES.contains(profile) || port < 1 || port > 65535) {
                throw new IllegalArgumentException("Expected Robin or Mira and a port from 1 to 65535");
            }
        }
    }
}
