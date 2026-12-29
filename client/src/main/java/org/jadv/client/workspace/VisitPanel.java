package org.jadv.client.workspace;

import java.awt.Graphics2D;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jadv.client.combat.TargetPanel;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.exploration.ExploreMap;
import org.jadv.client.exploration.Movement;
import org.jadv.client.inventory.VisitItems;
import org.jadv.client.meadow.MeadowFeedback;
import org.jadv.client.render.model.Dragon;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.session.facade.WorldVisit;
import org.jadv.client.workspace.PlayerActions;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.QuestGuide;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

import static org.jadv.client.workspace.tools.ToolPaint.*;

/** One visit's workspace projection. Both views use the same release and discard it together. */
@lombok.experimental.Accessors(fluent = true)
public final class VisitPanel {
    /** Confirmed current player. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private final Hero hero;
    /** Attributes from this admission. */
    private final Race race;
    /** Localised class label. */
    private final String vocation;
    /** Server-selected level. */
    private final String level;
    /** Only available with a valid personal view. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private CameraRig camera;
    /** Two authorised endpoints per observation, recreated after withdrawal. */
    private Movement movement;
    /** Actions and targeting exist only for this personal release. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private PlayerActions actions;
    /** Labels, inventory and confirmations for the same release as the target map. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private VisitItems items;
    /** Forms and drafts for this admission, independent of temporary map repairs. */
    VisitForms forms;

    /** @return forms and drafts for this admission, independent of temporary map repairs */
    public VisitForms forms() { return forms; }

    /** @param value forms and drafts for this admission, independent of temporary map repairs */
    public void attachForms(VisitForms value) { forms=value; }
    /** Confirmed gait for the current personal release. */
    private String gait = "";
    /** Voluntary return option from the current authorized frame. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private boolean returnEnabled;
    /** Highest priority warning for an authorised dragon, drawn above other world badges. */
    private String warning = "";
    /** Last observed permission generation. */
    private long release;
    /** Personal display, never used to reconstruct subsequent views. */
    private Patch patch;
    /** Immutable definitions for this release. */
    private Map<Character,Surface> surfaces = Map.of();
    /** Confirmed location for the gold marker. */
    private Point player;
    /** Same immediate or confirmed ring as in the scene. */
    private Point destination;
    /** Previous camera location, used to avoid unchanged map uploads. */
    private Point centre;
    /** Confirmed current quest guidance for this personal map. */
    private List<QuestGuide> questGuides=List.of();
    /** Local feedback for the current view. */
    private String status = "";

    /** Read only the identity confirmed in the admission response.
     * @param roster validated admission, including the playable race and permanent class
     * @throws java.util.NoSuchElementException if the character or race is missing
     * @throws IllegalArgumentException if the class is unknown
     */
    public VisitPanel(Roster roster) {
        hero = roster.heroes().stream().filter(h -> h.id().equals(roster.selected())).findFirst().orElseThrow();
        race = roster.races().stream().filter(r -> r.id().equals(hero.race())).findFirst().orElseThrow();
        vocation = Vocation.require(hero.vocation()).name();
        level = switch (roster.level()) {
            case "grenzland" -> "Grenzland";
            case "drachenwiese" -> "Drachenwiese";
            default -> "Spielwelt";
        };
    }

    /** Project one coherent release after applying the most recent dock layout.
     * @param desk tools of this character
     * @param session current connection
     * @param scene game renderer
     * @param pixelsX framebuffer width
     * @param pixelsY framebuffer height
     */
    public void display(Desk desk, AccountSession session, PersonalScene scene, int pixelsX, int pixelsY) {
        long current = session.invalidations();
        if (release != current) {
            clear(desk, scene);
            release = current;
        }
        var play = session.world();
        boolean offered=play!=null && play.returnEnabled();
        if (offered!=returnEnabled) {
            returnEnabled=offered;
            desk.releaseChanged();
            desk.dirty=true;
        }
        long now = System.nanoTime();
        String message = session.status();
        if (play != null) {
            if (camera == null) {
                camera = new CameraRig();
                movement = new Movement();
                actions = new PlayerActions(session, new TargetPanel(hero.name()));
                items = new VisitItems(session, actions, hero);
                desk.releaseChanged();
                desk.dirty = true;
            }
            var b = desk.getTools().world();
            camera.layout(desk.width, desk.height + Desk.BAR,
                    new Tools.Box(b.x(), b.y() + Desk.BAR, b.width(), b.height()));
            var self = WorldVisit.self(hero, play);
            var actors = movement.sample(play, now);
            String cue = warning(actors);
            if (!cue.equals(warning)) desk.dirty = true;
            warning = cue;
            var shown = actors.stream().filter(a -> a.observation() == 0).findFirst().orElseThrow();
            camera.accept(shown, play.patch());
            desk.dirty |= actions.targets().update(actors, camera);
            if (!gait.equals(play.frame().gait())) desk.dirty = true;
            gait = play.frame().gait();
            desk.dirty |= items.update(desk.getTools(), play, self, camera, now);
            desk.dirty |= forms.update(desk, actions, now);
            message = actions.status(play, now);
            String imageNotice = session.imageNotice();
            if (!imageNotice.isEmpty()) message = message.isEmpty() ? imageNotice : message + " · " + imageNotice;
            session.look(camera.free());
            var next = session.window(camera.centre());
            var definitions = session.surfaces();
            var position = new Point(shown.x(), shown.y());
            if (!Objects.equals(next, patch) || !definitions.equals(surfaces)
                    || !position.equals(player) || !camera.centre().equals(centre)) desk.dirty = true;
            var goal = actions.destination(play, self, now);
            if (!Objects.equals(destination, goal)) desk.dirty = true;
            destination = goal;
            centre = camera.centre();
            player = position;
            patch = next;
            surfaces = definitions;
            if (!questGuides.equals(play.questGuides())) {
                questGuides=play.questGuides();
                desk.dirty=true;
            }
            if (release != session.invalidations() || session.world() != play) clear(desk, scene);
            else scene.show(pixelsX, pixelsY, hero, play, camera, patch, surfaces, session.terrainImages(), actors,
                    destination, actions.targets().selected());
        } else clear(desk, scene);
        String animalNotice=scene.animalNotice();
        if (!animalNotice.isEmpty()) message=message.isEmpty()?animalNotice:animalNotice+" · "+message;
        if (scene.isUnavailable()) message = "Spielansicht nicht verfügbar. Bitte verlasse die Welt.";
        if (!status.equals(message)) desk.dirty = true;
        status = message;
    }

    /** Discard map, camera and gestures even when replacement arrives within one frame.
     * @param desk current input owner
     * @param scene renderer to hide
     */
    private void clear(Desk desk, PersonalScene scene) {
        scene.hide();
        if (camera == null) return;
        forms.withdraw();
        items.withdraw();
        items = null;
        actions.withdraw();
        actions = null;
        movement = null;
        gait = warning = "";
        camera = null;
        player = centre = destination = null;
        patch = null;
        questGuides=List.of();
        surfaces = Map.of();
        desk.releaseChanged();
        desk.dirty = true;
    }

    /** Convert a user request on the map or the scene to an unverified destination.
     * @param destination pointer projection in metres
     * @param held release the movement on key up
     */
    public void move(Point destination, boolean held) {
        if (actions != null) actions.move(destination, patch, held);
    }

    /** Choose an exploration cell at its centre, including in the unknown area.
     * @param body available map
     * @param x design column
     * @param y row below the menu
     */
    void explore(Tools.Box body, int x, int y) {
        move(ExploreMap.destination(body, centre, x, y), false);
    }

    /** Keep a bite legible even among overlapping nameplates and transient effects.
     * @param actors currently released display poses
     * @return the strongest visible cue, empty without a relevant observation
     */
    public static String warning(java.util.List<org.jadv.protocol.message.Actor> actors) {
        String cue = "";
        for (var actor : actors) {
            if (!Dragon.visible(actor)) continue;
            if (Dragon.biting(actor)) return "Biss!";
            if ("fire".equals(actor.action())) cue = "Feuer · harmlos";
        }
        return cue;
    }

    /** Draw status above the unobstructed area, leaving the middle clear.
     * @param g clipped to the playable area
     * @param world remaining viewport
     */
    void indicators(Graphics2D g, Tools.Box world) {
        int x = world.x() + 8;
        int y = world.y() + 6;
        int w = world.width() - 16;
        String tracking = camera == null ? "Welt wird geladen …"
                : (camera.following() ? "Folgen" : "Frei") + "   ·   " + camera.percent() + " %";
        int available = warning.isEmpty() ? w : w - 152;
        if ((world.height() >= 180 || camera == null) && available >= 100) {
            badge(g, x, y, Math.min(290, available), available < 290 ? tracking : level + "    /    " + tracking);
        }
        if (actions != null) {
            g.translate(0, -Desk.BAR);
            actions.targets().draw(g);
            items.ground().draw(g);
            forms.social.markers(g, camera);
            g.translate(0, Desk.BAR);
        }
        if (!warning.isEmpty()) {
            int span = Math.min(w, 145);
            badge(g, x + w - span, y, span, warning);
        }
        if (!status.isBlank()) {
            String prefix = camera == null || world.height() < 224 || w < 360 ? "" : ("run".equals(gait) ? "Laufen" : "Gehen") + "   ·   ";
            MeadowFeedback.report(g, world, prefix + status, true);
        }
    }

    /** Draw choices above all non-modal tools in the same coordinates as the click.
     * @param g overlay below the menu
     */
    void drawPopup(Graphics2D g) {
        if (actions == null || !actions.targets().popup()) return;
        g.translate(0, -Desk.BAR);
        actions.targets().drawPopup(g);
        g.translate(0, Desk.BAR);
    }

    /** Display only the current personal map or admitted character.
     * @param g clipped group contents
     * @param tool selected tab
     * @param body available area below the title
     * @return true if this tool has a personal display
     */
    boolean content(Graphics2D g, Tools.Tool tool, Tools.Box body) {
        if (actions != null && VisitForms.handles(tool)) {
            forms.draw(g, tool, body);
            return true;
        }
        if (items != null && items.content(g, tool, body)) return true;
        if (tool == Tools.Tool.SURROUNDINGS && actions != null) {
            actions.targets().surroundings(g, body);
            return true;
        }
        if (tool != Tools.Tool.MAP && tool != Tools.Tool.CHARACTER) return false;
        int x = body.x() + 10;
        int y = body.y() + 18;
        if (tool == Tools.Tool.MAP) {
            ExploreMap.draw(g, body, patch, player, centre, surfaces, destination, questGuides);
            if (patch == null) label(g, camera == null ? "Warte auf Sicht …" : "Keine Geländedaten", x, y, 13, LIGHT);
        } else if (camera == null) label(g, "Warte auf Sicht …", x, y, 13, LIGHT);
        else {
            label(g, hero.name(), x, y, 14, GOLD);
            label(g, race.label() + "   ·   " + vocation, x, y + 18, 13, CREAM);
            label(g, "Größe " + race.heightCm() + " cm · Radius " + race.radiusCm() + " cm", x, y + 36, 12, LIGHT);
            label(g, "Sicht " + race.vision() + " · Sichtbarkeit " + race.visibility() + " %", x, y + 54, 12, LIGHT);
        }
        return true;
    }
}
