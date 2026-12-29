package org.jadv.client.render.model;

import com.jme3.anim.tween.action.ClipAction;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import java.io.IOException;
import java.util.List;
import org.jadv.protocol.message.Actor;

/** One continuous sighting. The presentation has no clock, collision volume or combat callbacks.
 * @param model parent for horizontal position and heading
 * @param figure independent wing rig
 * @param breath effects on the mouth joint
 */
public record Dragon(Node model, Rig figure, Breath breath) {
    /** Stable upright span for the projected size of the hatchling, in metres. */
    public static final float HEIGHT_METRES = 2f;
    /** Visual separation above ground actors in metres, independent of server hit volumes. */
    private static final float HEIGHT = 2.4f;
    /** Length of the one-shot folding clip. */
    private static final double LAND = .4;
    /** Display interval of the patrol's eight-step bite preparation. */
    private static final double BITE = .4;

    /** Recognise species only on a released account observation. Bare player names remain human.
     * @param actor personal observation
     * @return true for an identified dragon or released dragon species
     */
    public static boolean visible(Actor actor) {
        return actor.observation()!=0 && actor.animal()==null && actor.name().startsWith("Drache · ");
    }

    /** Identify the presentation interval only. Hit resolution stays on the server.
     * @param actor visible dragon
     * @return whether the bite cue belongs in the current pose and caption
     */
    public static boolean biting(Actor actor) {
        return actor.action().equals("attack") && actor.elapsed() < BITE;
    }

    /** Raise the visual body and nameplate together, including during a delayed landing.
     * @param actor timestamped display pose
     * @return metres above the normal pose
     */
    public static float elevation(Actor actor) {
        return switch (actor.action()) {
            case "fly" -> HEIGHT;
            case "land" -> {
                float t = (float) Math.clamp(actor.elapsed() / LAND, 0, 1);
                yield HEIGHT * (1 - t * t * (3 - 2 * t));
            }
            default -> 0;
        };
    }

    /** Resolve all material panels, motions and the animated mouth before use.
     * @param models per-window artwork
     * @return detached animal
     * @throws IOException for missing or incompatible art
     * @throws IllegalArgumentException for duplicate materials
     */
    public static Dragon load(Models models) throws IOException {
        var figure = Rig.load(models, Artwork.HATCHLING,
                List.of("idle", "walk", "run", "fly", "land", "fire"));
        for (var group : List.of("scales", "plates", "details")) {
            var colours = figure.data().path("materials").path(group);
            if (!colours.isArray() || colours.isEmpty()) throw new IOException("Farbgruppe fehlt: " + group);
            for (var name : colours) {
                if (figure.parts().remove(name.asText()) == null) throw new IOException("Unbekannte Drachenfarbe");
            }
        }
        if (!figure.parts().isEmpty()) throw new IOException("Drachenfarben nicht zugeordnet");
        var skin = figure.skin();
        String mouth = figure.data().path("anchors").path("mouth").asText();
        if (!"breath".equals(mouth) || skin.getArmature().getJoint(mouth) == null) {
            throw new IOException("Maulanker fehlt");
        }
        for (var name : figure.actions().values()) {
            // A reappearing actor has no prior pose to blend from.
            if (!(figure.clock().action(name) instanceof ClipAction clip) || !(clip.getLength() > 0)) {
                throw new IOException("Ungültiger Drachenclip: " + name);
            }
            clip.setTransitionLength(0);
        }
        var root = new Node("Jungdrache");
        root.attachChild(figure.model());
        return new Dragon(root, figure, new Breath(models.assets(), skin.getAttachmentsNode(mouth)));
    }

    /** Seek directly to the confirmed phase. Neither fire nor landing loops on an overdue update.
     * @param actor current display pose, also valid halfway through the first visible clip
     */
    public void pose(Actor actor) {
        seek(actor);
        present(actor);
    }

    /** Change the sampled clip time without conditioning elevation or warning visibility.
     * @param actor current released animation phase
     */
    public void seek(Actor actor) {
        double seconds = actor.elapsed();
        boolean bite = biting(actor);
        boolean fire = actor.action().equals("fire");
        boolean fallen = actor.action().equals("dead");
        String state = bite ? "fire" : actor.action();
        String clip = figure.actions().getOrDefault(state, figure.actions().get("idle"));
        var clock = figure.clock();
        var action = clock.action(clip);
        if (clock.getCurrentAction() != action) clock.setCurrentAction(clip);
        double time = bite ? seconds * action.getLength() / BITE : seconds;
        if (fire || state.equals("land")) time = Math.min(time, Math.nextDown(action.getLength()));
        clock.setTime(fallen ? 0 : time);
    }

    /** Keep movement and warning or effect visibility on the normal display timeline.
     * @param actor current released presentation state
     */
    public void present(Actor actor) {
        boolean fallen = actor.action().equals("dead");
        figure.model().setLocalTranslation(0, fallen ? .46f : elevation(actor), 0);
        figure.model().setLocalRotation(fallen
                ? new Quaternion().fromAngleAxis(FastMath.HALF_PI, Vector3f.UNIT_Z) : Quaternion.IDENTITY);
        breath.show(actor.action().equals("fire") ? actor.elapsed() : -1, biting(actor));
    }
}
