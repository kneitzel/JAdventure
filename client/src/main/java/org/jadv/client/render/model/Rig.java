package org.jadv.client.render.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.jme3.anim.AnimComposer;
import com.jme3.anim.SkinningControl;
import com.jme3.math.Transform;
import com.jme3.scene.Geometry;
import com.jme3.scene.Spatial;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Independent copy of a reviewed full-detail character before attachments.
 * @param model detached scene
 * @param clock animation player
 * @param skin skeleton binding
 * @param data export contract
 * @param parts unassigned material groups consumed during fitting
 * @param actions verified state to clip mapping
 * @param detail interchangeable geometry on this skeleton
 */
public record Rig(Spatial model, AnimComposer clock, SkinningControl skin, JsonNode data,
           Map<String, Geometry> parts, Map<String, String> actions, GeometryDetail detail) {
    /** Mount art authored in model-space metres using a named joint's inverse bind transform.
     * @param skin existing body rig
     * @param joint attachment name
     * @param detail independent rigid detail
     */
    public static void attachInBind(SkinningControl skin, String joint, Spatial detail) {
        var rest = skin.getArmature().getJoint(joint).getInverseModelBindMatrix();
        detail.setLocalTransform(new Transform(rest.toTranslationVector(), rest.toRotationQuat(), rest.toScaleVector()));
        skin.getAttachmentsNode(joint).attachChild(detail);
    }

    /** Bind the unique controls and material partitions before showing the actor.
     * @param models per-window selection
     * @param art packaged identity
     * @param states mandatory animation states
     * @return independent model with validated clips
     * @throws IOException for missing data, controls or clips
     * @throws IllegalArgumentException for duplicate materials
     */
    public static Rig load(Models models, Artwork art, List<String> states) throws IOException {
        var mapping = art.mapping();
        var model = models.copy(art);
        var clocks = new ArrayList<AnimComposer>();
        var skins = new ArrayList<SkinningControl>();
        var parts = new HashMap<String, Geometry>();
        model.depthFirstTraversal(node -> {
            if (node.getControl(AnimComposer.class) != null) clocks.add(node.getControl(AnimComposer.class));
            if (node.getControl(SkinningControl.class) != null) skins.add(node.getControl(SkinningControl.class));
            if (node instanceof Geometry g && parts.put(g.getMaterial().getName(), g) != null) {
                throw new IllegalArgumentException("Doppelter Materialbereich: " + art.getId());
            }
        });
        if (clocks.size() != 1 || skins.size() != 1) throw new IOException("Animation oder Skelett fehlt: " + art.getId());
        var actions = new HashMap<String, String>();
        var clock = clocks.getFirst();
        for (String state : states) {
            String action = mapping.path("clips").path(state).asText();
            if (!clock.hasAnimClip(action)) throw new IOException("Bewegung fehlt: " + state);
            actions.put(state, action);
        }
        var skin = skins.getFirst();
        return new Rig(model, clock, skin, mapping, parts, Map.copyOf(actions),
                new GeometryDetail(models, skin, parts, art.simple()));
    }
}
