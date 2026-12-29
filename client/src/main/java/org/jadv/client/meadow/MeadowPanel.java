package org.jadv.client.meadow;

import java.awt.Graphics2D;
import java.util.Map;
import java.util.Objects;
import org.jadv.client.combat.TargetPanel;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.exploration.DoorClicks;
import org.jadv.client.exploration.ExploreMap;
import org.jadv.client.exploration.Movement;
import org.jadv.client.inventory.GroundItems;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.session.Commands;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.terrain.Point;

import static org.jadv.client.workspace.tools.ToolPaint.*;

/** One live local view. The complete JSON frame already contains the player's private bag. */
public final class MeadowPanel implements AutoCloseable {
    /** Only the launcher starts a demo server. */
    private final MeadowHost host;
    /** Local profile and connection for the entire visit. */
    private final MeadowSession session;
    /** Display clock for confirmed poses. */
    private final Movement movement = new Movement();
    /** Projected figure captions shared with the account game. */
    private final TargetPanel labels;
    /** Inventory and ground labels for this connection. */
    private final MeadowItems items;
    /** Single camera for drawing and hit testing. */
    private final CameraRig camera = new CameraRig();
    /** Open the connection at most once per profile entry. */
    private boolean started;
    /** Last complete frame used for the controls. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private Play world;
    /** Local command status, independent of server ownership and scene state. */
    private final MeadowFeedback feedback = new MeadowFeedback();
    /** Unconfirmed click or confirmed goal in both views. */
    private Point destination;
    /** Last player position used by the map. */
    private Point position;
    /** Last camera position used by the map. */
    private Point centre;
    /** Last message drawn in the workspace. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private String status = "";

    /** Select a profile without starting the account path.
     * @param player selected local name
     * @param options validated launcher arguments
     */
    public MeadowPanel(String player, StartMenu.Options options) {
        host = new MeadowHost(options);
        session = new MeadowSession(player);
        items = new MeadowItems(this::request);
        labels = new TargetPanel(player);
        camera.zoom(-4, 0, 0);
    }

    /** Dispatch ordered callbacks even under a modal surface or when minimised. */
    public void tick() {
        if (!started) {
            var endpoint = host.address();
            if (endpoint == null) return;
            started = true;
            session.connect(endpoint);
        }
        session.tick();
    }

    /** Allow input only while the scene belongs to the current connection.
     * @return active camera or null
     */
    public CameraRig camera() {
        return world == null ? null : camera;
    }

    /** Reframe the view and refresh the HUD from a single server release.
     * @param desk tools of this local profile
     * @param scene shared renderer
     * @param width framebuffer width
     * @param height framebuffer height
     */
    public void display(Viewport desk, PersonalScene scene, int width, int height) {
        var play = session.world();
        String message = started ? session.status() : "Lokaler Server startet …";
        if (host.error() != null) message = host.error();
        if ((world == null) != (play == null)) {
            world = play;
            desk.releaseChanged();
        }
        if (play == null) {
            scene.hide();
        } else {
            desk.layout(camera);
            var actors = movement.sample(play, System.nanoTime());
            var self = actors.stream().filter(a -> a.observation() == 0).findFirst().orElseThrow();
            camera.accept(self, play.patch());
            var here = new Point(self.x(), self.y());
            boolean changed = labels.update(actors, camera);
            changed |= items.update(play.frame(), camera);
            var goal = feedback.update(play.frame(), self.target(), System.nanoTime());
            if (changed || !here.equals(position) || !camera.centre().equals(centre)
                    || !Objects.equals(destination, goal)) desk.redraw();
            destination = goal;
            centre = camera.centre();
            position = here;
            world = play;
            scene.showMeadow(width, height, session.hero(), play, camera, actors, destination);
            message = feedback.message(message) + "   ·   " + ("run".equals(play.frame().gait()) ? "Laufen" : "Gehen");
            if (scene.isUnavailable()) message = "Spielansicht fehlt. Bitte Welt verlassen.";
        }
        if (!message.equals(status)) desk.redraw();
        status = message;
    }

    /** Show an intention only after it has entered the socket queue.
     * @param command fresh request
     */
    private void request(Command command) {
        if (world != null && session.play(command)) feedback.sent(command, world.frame(), System.nanoTime());
    }

    /** Send only the four harmless local actions.
     * @param action activated control
     */
    public void perform(Tools.Action action) {
        if (world == null) return;
        String op = switch (action) {
            case WALK -> "walk";
            case RUN -> "run";
            case STRIKE -> "attack";
            case BLOCK -> "block";
            default -> null;
        };
        if (op != null) request(Commands.action(op, null));
    }

    /** Use the projected item before falling through to a ground destination.
     * @param x absolute design column
     * @param y absolute design row
     */
    public void ground(int x, int y) {
        if (world==null || items.take(x,y)) return;
        String door=DoorClicks.hit(world.patch(),camera,x,y);
        if (door==null) move(camera.ground(x,y));
        else request(Commands.action("open-door",door));
    }

    /** Let the authoritative map decide whether the destination is reachable.
     * @param goal selected position or null outside the map
     */
    private void move(Point goal) {
        if (goal != null) request(new Command("move", java.util.UUID.randomUUID().toString(), null, goal.x(), goal.y()));
    }

    /** Operate only the active tool's contents below its title.
     * @param tool hit tab
     * @param body available area
     * @param x design column
     * @param y design row relative to workspace
     * @param right whether the secondary button was pressed
     */
    public void click(Tools.Tool tool, Tools.Box body, int x, int y, boolean right) {
        if (tool == Tools.Tool.MAP) {
            if (right) camera.centrePlayer();
            else move(ExploreMap.destination(body, centre, x, y));
        } else if (!right && inventory(tool)) items.click(tool, body, x, y);
    }

    /** Access the current local floor labels for wheel navigation.
     * @return visible offers of this player
     */
    public GroundItems offers() {
        return items.ground();
    }

    /** Move through visible items, never zoom through a tool.
     * @param tool hovered tab
     * @param delta signed rows
     */
    public void scroll(Tools.Tool tool, int delta) {
        if (inventory(tool)) items.scroll(tool, delta);
    }

    /** Activate the highlighted item by its confirmed identity.
     * @param tool hovered tab
     * @param key SDL key code
     * @return true for a consumed key
     */
    public boolean key(Tools.Tool tool, int key) {
        return inventory(tool) && items.key(tool, key);
    }

    /** Identify the two tabs that own item actions.
     * @param tool hovered tool or null
     * @return true for the bag or worn pieces
     */
    private static boolean inventory(Tools.Tool tool) {
        return tool == Tools.Tool.INVENTORY || tool == Tools.Tool.EQUIPMENT;
    }

    /** Draw confirmed names and loot behind floating windows.
     * @param g clipped workspace
     * @param world remaining game rectangle
     */
    public void indicators(Graphics2D g, Tools.Box world) {
        int x = world.x() + 8;
        int w = world.width() - 16;
        if (this.world != null && world.height() >= 105) {
            g.translate(0, -Tools.BAR);
            labels.captions(g);
            items.draw(g);
            g.translate(0, Tools.BAR);
        }
        if (this.world != null && world.height() >= 180) {
            String mode = (camera.following() ? "Folgen" : "Frei") + "   ·   " + camera.percent() + " %";
            String title = session.welcome().title();
            badge(g, x, world.y() + 6, Math.min(350, w), w < 300 ? mode : title + "   /   " + mode);
        }
        MeadowFeedback.report(g, world, status, this.world != null);
    }

    /** Draw the private tool content corresponding to the scene.
     * @param g clipped workspace
     * @param tool active tool
     * @param body content bounds
     * @return true for implemented tools
     */
    public boolean content(Graphics2D g, Tools.Tool tool, Tools.Box body) {
        if (world == null) return false;
        if (inventory(tool)) items.content(g, tool, body);
        else if (tool == Tools.Tool.MAP) {
            ExploreMap.draw(g, body, world.patch(), position, centre, Map.of(), destination);
        } else if (tool == Tools.Tool.SURROUNDINGS) labels.surroundings(g, body);
        else if (tool == Tools.Tool.CHARACTER || tool == Tools.Tool.EVENTS) {
            label(g, session.hero().name(), body.x() + 10, body.y() + 20, 15, GOLD);
            int row = body.y() + 42;
            for (var line : MeadowFeedback.lines(g, status, body.width() - 20)) {
                label(g, line, body.x() + 10, row, 13, CREAM);
                row += 17;
            }
        } else return false;
        return true;
    }

    /** Discard all callbacks and the connection on return to the menu. */
    @Override public void close() {
        session.close();
        world = null;
    }

    /** Changes to the host layout needed during one local frame. */
    public interface Viewport {
        /** Withdraw controls for a superseded release. */
        void releaseChanged();
        /** @param camera projector to align with the playable area */
        void layout(CameraRig camera);
        /** Schedule a repaint for the next presentation. */
        void redraw();
    }
}
