package org.jadv.client.render.model;

import com.jme3.anim.AnimComposer;
import com.jme3.anim.SkinningControl;
import com.jme3.anim.tween.action.ClipAction;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.AnimalAppearance;

/** An independent animal body driven by the most recent released animation pose.
 * @param model parent for position and heading on the ground
 * @param clock animation player
 * @param skin armature attached to the weighted meshes
 * @param actions verified state to clip mapping
 */
public record AnimalRig(Node model,AnimComposer clock,SkinningControl skin,Map<String,String> actions) {
    /** Authored bite contact at frame 9 of 16 intervals in the GLB. */
    public static final double CONTACT=.5625;
    /** Required server pose states and their trusted clip mappings. */
    public static final List<String> STATES=List.of("idle","walk","run","attack","hit","death","dead");

    /** @param models game-window assets
     * @param family visual family on a personal release
     * @return detached animal instance with independent animation state
     * @throws IOException when the reviewed art cannot be shown
     */
    public static AnimalRig load(Models models,AnimalAppearance family) throws IOException {
        var art=Artwork.animal(family);
        return bind(art,models.copy(art));
    }

    /** Bind the unique controls before attaching a sanitized package or local model.
     * @param art exact catalog entry
     * @param body detached model instance
     * @return validated model and controls
     * @throws IOException for incompatible art
     */
    static AnimalRig bind(Artwork art,Spatial body) throws IOException {
        var data=art.mapping();
        if (!"-Z".equals(data.path("forward").asText()) || data.path("groundOffset").asDouble(Double.NaN)!=0
                || data.path("attackContact").asDouble(Double.NaN)!=CONTACT) {
            throw new IOException("Ausrichtung oder Kontaktphase des Tiermodells fehlt");
        }
        var rig=controls(art.getId(),body);
        var clock=rig.clock();
        var actions=new HashMap<String,String>();
        for (String state:STATES) {
            String clip=data.path("clips").path(state).asText();
            if (!clock.hasAnimClip(clip) || !(clock.action(clip) instanceof ClipAction action)
                    || !(action.getLength()>0)) throw new IOException("Tierbewegung fehlt: "+state);
            action.setTransitionLength(0);
            actions.put(state,clip);
        }
        return new AnimalRig(rig.model(),clock,rig.skin(),Map.copyOf(actions));
    }

    /** The editor uses the same rig checks before it assigns a draft's clips. */
    public static AnimalRig controls(String id,Spatial body) throws IOException {
        var clocks=new ArrayList<AnimComposer>();
        var skins=new ArrayList<SkinningControl>();
        body.depthFirstTraversal(part->{
            if (part.getControl(AnimComposer.class)!=null) clocks.add(part.getControl(AnimComposer.class));
            if (part.getControl(SkinningControl.class)!=null) skins.add(part.getControl(SkinningControl.class));
        });
        if (clocks.size()!=1 || skins.size()!=1 || skins.getFirst().getArmature().getJoint("root")==null) {
            throw new IOException("Skelett oder Animation des Tiermodells fehlt");
        }
        var clock=clocks.getFirst();
        var root=new Node(id);
        root.attachChild(body);
        return new AnimalRig(root,clock,skins.getFirst(),Map.of());
    }

    /** Sample the last confirmed state. Contact is visual and has no simulation callback.
     * @param actor sanitized observation, possibly first seen partway through an action
     */
    public void seek(Actor actor) {
        String clip=actions.getOrDefault(actor.action(),actions.get("idle"));
        var action=clock.action(clip);
        if (clock.getCurrentAction()!=action) clock.setCurrentAction(clip);
        double length=action.getLength();
        double elapsed=actor.elapsed();
        double phase=switch (actor.action()) {
            case "attack" -> elapsed<AnimalAppearance.CONTACT_SECONDS
                    ? CONTACT*elapsed/AnimalAppearance.CONTACT_SECONDS
                    : CONTACT+(1-CONTACT)*(elapsed-AnimalAppearance.CONTACT_SECONDS)/AnimalAppearance.RECOVERY_SECONDS;
            case "hit" -> elapsed/AnimalAppearance.HIT_SECONDS;
            case "death" -> elapsed/AnimalAppearance.DEATH_SECONDS;
            case "dead" -> 1;
            default -> elapsed%length/length;
        };
        clock.setTime(Math.clamp(phase*length,0,Math.nextDown(length)));
    }

    /** @param actor personally released animal @return nominal appearance height in metres */
    public static double height(Actor actor) {
        double upright=switch (actor.animal()) {
            case HARE -> .8;
            case RAT -> .35;
            case WOLF -> .92;
            case ALPHA -> 1.17;
        };
        return actor.action().equals("dead")?upright*.7:upright;
    }

    /** @param family personally released animal @return conservative horizontal pick span in metres */
    public static double pickRadius(AnimalAppearance family) {
        return switch (family) {
            case HARE -> .45;
            case RAT -> .55;
            case WOLF -> .85;
            case ALPHA -> 1.05;
        };
    }

    /** @param actor visible actor heading @return rotation from the authored forward axis to the map heading */
    public static Quaternion facing(Actor actor) {
        return new Quaternion().fromAngleAxis(FastMath.PI+(float)Math.toRadians(actor.heading()),Vector3f.UNIT_Y);
    }
}
