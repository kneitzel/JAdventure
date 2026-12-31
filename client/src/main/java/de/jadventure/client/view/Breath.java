package de.jadventure.client.view;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.shape.Sphere;

/**
 * Render the original dragon's local mouth effect during a released phase.
 *
 * <p>Attach this effect to the mouth node. Pose it using the elapsed time in that
 * phase and the visual attack distinction supplied by the actor renderer. Its
 * sparks and fangs are cosmetic. Combat decisions remain with the confirmed
 * actor update that selected the phase.</p>
 */
final class Breath {
    /** The forward direction on the exported mouth bone is local positive Y. */
    private final Node fire = new Node("Funken");
    /** Independent combat cue without a flame. */
    private final Node warning = new Node("Biss");

    /** Prepare small faceted sparks with a bright core. No textures or independent particles.
     * @param assets local material loader
     * @param mouth attachment point on this skeleton
     */
    Breath(AssetManager assets, Node mouth) {
        var sphere = new Sphere(5, 6, 1);
        for (int i = 0; i < 16; i++) {
            var spark = new Geometry("Glut", sphere);
            spark.setMaterial(colour(assets, i % 3 == 0 ? 0xff7629 : i % 3 == 1 ? 0xffbf32 : 0xffee8c));
            fire.attachChild(spark);
        }
        for (int side : new int[]{-1, 1}) {
            var fang = new Geometry("Fangzahn", sphere);
            fang.setMaterial(colour(assets, 0xff163d));
            fang.setLocalTranslation(.21f * side, .39f, 0);
            fang.setLocalScale(.08f, .35f, .08f);
            fang.rotate(0, 0, .48f * side);
            warning.attachChild(fang);
        }
        mouth.attachChild(fire);
        mouth.attachChild(warning);
        show(-1, false);
    }

    /** Keep the signals legible without a light source.
     * @param assets local material loader
     * @param rgb opaque display colour
     * @return unlit material
     */
    private static Material colour(AssetManager assets, int rgb) {
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", ColorRGBA.fromRGBA255(rgb >> 16, rgb >> 8 & 255, rgb & 255, 255));
        return material;
    }

    /** Evaluate the entire plume from a single sample. No residual trail survives a withdrawal.
     * @param seconds confirmed fire time or negative when absent
     * @param bite whether this sample shows an attack warning
     */
    void show(double seconds, boolean bite) {
        warning.setCullHint(bite ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
        float envelope = (float) Math.clamp((Math.min(seconds, 3 - seconds) - .16) * 4, 0, 1);
        fire.setCullHint(envelope > 0 ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
        if (envelope == 0) return;
        for (int i = 0; i < fire.getQuantity(); i++) {
            var spark = fire.getChild(i);
            float travel = (float) ((seconds * 1.8 + (double) i / fire.getQuantity()) % 1);
            float angle = 2.4f * i + travel * 3;
            float radius = travel * travel * .32f;
            float size = (.07f + .11f * FastMath.sin(travel * FastMath.PI)) * envelope;
            spark.setLocalScale(size, size * 1.7f, size);
            spark.setLocalTranslation(radius * FastMath.cos(angle), 1.5f * travel * envelope,
                    radius * FastMath.sin(angle));
        }
    }
}
