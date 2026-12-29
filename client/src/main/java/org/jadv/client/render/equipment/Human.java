package org.jadv.client.render.equipment;

import com.jme3.anim.AnimComposer;
import com.jme3.light.AmbientLight;
import com.jme3.light.DirectionalLight;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.jadv.client.render.model.Artwork;
import org.jadv.client.render.model.ClassMarks;
import org.jadv.client.render.model.Clip;
import org.jadv.client.render.model.Dragon;
import org.jadv.client.render.model.GeometryDetail;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.model.Rig;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.BodyForm;

/**
 * Resolve only the reviewed export and its state mapping on the game class path.
 * @param model independent scene instance
 * @param clock model animation player
 * @param clothes body regions and attachments of this instance
 * @param actions local state to animation clip name
 * @param detail geometry choice independent of clock and clothes
 * @param art artwork actually used after any fallback
 * @param decoration independent class attachment
 */
public record Human(Spatial model, AnimComposer clock, Wardrobe clothes, Map<String, String> actions, GeometryDetail detail,
             Artwork art, ClassMarks.Attachment decoration) {
    /** Stable upright height for the projection of all human poses, in metres. */
    public static final float HEIGHT_METRES = 1.8f;
    /** Create independent lights with matching colours for the preview and the world.
     * @param stage root of the local view
     */
    public static void illuminate(Node stage) {
        stage.addLight(new AmbientLight(ColorRGBA.White.mult(.8f)));
        stage.addLight(new DirectionalLight(new Vector3f(.55f, -1, -.65f).normalizeLocal(),
                ColorRGBA.White.mult(3.2f)));
        stage.addLight(new DirectionalLight(new Vector3f(-.73f, .34f, -.7f).normalizeLocal(),
                new ColorRGBA(1.7f, 1.85f, 2.2f, 1)));
        stage.addLight(new DirectionalLight(new Vector3f(-.6f, -.24f, 1).normalizeLocal(),
                new ColorRGBA(3.25f, 2.45f, 1.92f, 1)));
    }

    /** Check whether the released label identifies a human rather than a silhouette or a dragon.
     * @param actor personal observation
     * @return true for the controlled human, human species and identified humanoids
     */
    public static boolean visible(Actor actor) {
        return actor.observation()==0 || actor.animal()==null && !actor.name().startsWith("Gestalt · ")
                && !Dragon.visible(actor);
    }

    /** Dress the independent class attachment from a released choice.
     * @param vocation released class key or empty to clear
     */
    public void classMark(String vocation) {
        decoration.apply(vocation);
    }

    /** Sample the received clip at the confirmed time even when entering mid-action.
     * @param actor authorised display pose
     */
    public void pose(Actor actor) {
        String clip = actions.getOrDefault(actor.action(), actions.get("idle"));
        var action = clock.action(clip);
        if (clock.getCurrentAction() != action) clock.setCurrentAction(clip);
        clock.setTime("dead".equals(actor.action()) ? 0 : actor.elapsed() % action.getLength());
    }

    /** Verify required controls, hand anchors, garments and actions before the first frame.
     * @param models per-window artwork
     * @param gear verified item library
     * @return an independent human
     * @throws IOException if the mapping is missing or incompatible with the loaded rig
     * @throws IllegalArgumentException for duplicate materials or incompatible arm joints or controls
     */
    public static Human load(Models models, Gear gear) throws IOException {
        return load(models, gear, Artwork.WARDROBE);
    }

    /** Load a reviewed form, with the original rig as a usability fallback for damaged assets.
     * @param models per-window artwork
     * @param gear verified item library
     * @param form approved body form
     * @return independent figure
     * @throws IOException if the fallback is also unavailable
     */
    public static Human load(Models models, Gear gear, BodyForm form) throws IOException {
        if (form == BodyForm.HUMAN_MALE) return load(models, gear);
        var art = Artwork.humanoid(form);
        try {
            return load(models, gear, art);
        } catch (IOException | RuntimeException error) {
            System.err.println("Körperform " + art.getId() + " nicht verfügbar: " + error.getMessage());
            return load(models, gear);
        }
    }

    /** Assemble a verified rig and shared wardrobe.
     * @param models per-window artwork
     * @param gear verified item library
     * @param art exact model export
     * @return detached figure ready for animation
     * @throws IOException if the export lacks compatible actions or joints
     */
    private static Human load(Models models, Gear gear, Artwork art) throws IOException {
        var states = java.util.Arrays.stream(Clip.values()).map(Clip::key).toList();
        var figure = Rig.load(models, art, states);
        var rig = figure.skin().getArmature();
        for (String hand : List.of("main", "off")) {
            String anchor = figure.data().path("anchors").path(hand).asText();
            if (rig.getJoint(anchor) == null) throw new IOException("Griff fehlt: " + hand);
        }
        var grip = new Grip(figure.model(), figure.clock(), figure.skin());
        var clothes = new Wardrobe(figure.data(), figure.parts(), grip, gear, figure.skin());
        return new Human(figure.model(), figure.clock(), clothes, figure.actions(), figure.detail(), art,
                models.marks().new Attachment(figure.skin()));
    }
}
