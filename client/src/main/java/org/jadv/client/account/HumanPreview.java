package org.jadv.client.account;

import com.jme3.asset.AssetManager;
import com.jme3.light.DirectionalLight;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.scene.shape.Cylinder;
import com.jme3.util.BufferUtils;
import java.io.IOException;
import java.util.ArrayList;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.model.Models;
import org.jadv.protocol.model.BodyForm;

/** Private, render-thread-only turntable between the meadow and the GUI. */
public final class HumanPreview implements AutoCloseable {
    /** Per-window artwork and packaged colours before applying any preview dye. */
    private final Models models;
    /** Owns the sequence of views on this window. */
    private final RenderManager manager;
    /** Separate scene with its own lights and no world controls. */
    private final Node stage = new Node("Vorschau");
    /** Created on first use and removed on close. */
    private ViewPort view;
    /** Shared equipment to try on every form. */
    private final Gear gear;
    /** Active instance shown on the turntable. */
    private Human human;
    /** Requested body form of the active instance. */
    private BodyForm form = BodyForm.HUMAN_MALE;
    /** State already playing, cleared when leaving this screen. */
    private String playing;
    /** Current garment under the dye. */
    private Material dyed;
    /** Dye index applied to the tunic. */
    private int dye = -1;
    /** Initial colour per style, including a locally edited tunic. */
    private final java.util.Map<Material, ColorRGBA> originals = new java.util.IdentityHashMap<>();
    /** True after a model load failure, so the GUI can explain the missing preview. */
    @lombok.Getter
    private boolean unavailable;
    /** Prevent any late callback from reopening the view. */
    private boolean closed;

    /** Prepare the neutral model at startup before installing input handlers.
     * @param assets game class path loader
     * @param manager renderer owning the preview viewport
     */
    public HumanPreview(AssetManager assets, RenderManager manager) {
        this(new Models(assets), manager);
    }

    /** Prepare the current artwork before accepting the next frame.
     * @param models per-window artwork
     * @param manager renderer owning the view
     */
    public HumanPreview(Models models, RenderManager manager) {
        this.models = models;
        this.manager = manager;
        Gear library = null;
        try {
            library = Gear.load(models);
            human = Human.load(models, library);
        } catch (IOException | RuntimeException error) {
            unavailable(error);
        }
        gear = library;
    }

    /** Carry the visible pose over to a fresh set of compatible assets in this window.
     * @param models reloaded catalogue
     * @return replacement preview for the same picker
     */
    public HumanPreview replace(Models models) {
        var next = new HumanPreview(models, manager);
        if (playing != null && !next.unavailable && next.select(form)) {
            next.playing = playing;
            next.human.clock().setCurrentAction(next.human.actions().get(playing));
            next.human.clock().setTime(human.clock().getTime());
        }
        close();
        return next;
    }

    /** Keep the picker usable if its local media fail.
     * @param error local model or stage error
     */
    private void unavailable(Exception error) {
        unavailable = true;
        System.err.println("Figurenvorschau nicht verfügbar: " + error.getMessage());
    }

    /**
     * Show the chosen appearance without restarting an unchanged clip.
     * @param pixelsX full camera width
     * @param pixelsY full camera height
     * @param left normalised left edge
     * @param right normalised right edge
     * @param bottom normalised bottom edge
     * @param top normalised top edge
     * @param look local appearance and movement chosen in the picker
     */
    public void show(int pixelsX, int pixelsY, float left, float right, float bottom, float top,
              CharacterPicker.Look look) {
        if (closed || unavailable) return;
        if (pixelsX <= 0 || pixelsY <= 0 || left >= right || bottom >= top) {
            hide();
            return;
        }
        if (!select(look.form())) return;
        if (view == null) {
            try {
                open(pixelsX, pixelsY);
            } catch (RuntimeException error) {
                unavailable(error);
                return;
            }
        }
        Camera camera = view.getCamera();
        if (camera.getWidth() != pixelsX || camera.getHeight() != pixelsY) camera.resize(pixelsX, pixelsY, false);
        camera.setViewPort(left, right, bottom, top);
        float aspect = pixelsX * (right - left) / (pixelsY * (top - bottom));
        float halfHeight = Math.max(1.34f, (look.outfit().equipment().isEmpty() ? .86f : 1.55f) / aspect);
        camera.setFrustum(.1f, 10, -halfHeight * aspect, halfHeight * aspect, halfHeight, -halfHeight);
        human.clothes().wear(look.outfit());
        human.classMark(look.vocation());
        var tunic = human.clothes().tunic();
        int color = look.color();
        if (dye != color || dyed != tunic) {
            dyed = tunic;
            var standard = originals.computeIfAbsent(tunic, key -> {
                ColorRGBA original = key.getParamValue("BaseColor");
                return models.recoloured(human.art(), key)
                        ? original.clone() : new ColorRGBA(.035f, .22f, .62f, 1);
            });
            tunic.setColor("BaseColor", switch (color) {
                case 1 -> new ColorRGBA(.65f, .055f, .065f, 1);
                case 2 -> new ColorRGBA(.03f, .42f, .18f, 1);
                default -> standard;
            });
            dye = color;
        }
        float width = switch (look.body()) {
            case 1 -> 1.21f;
            case 2 -> .84f;
            default -> 1;
        };
        human.model().setLocalScale(width, 1, width);
        String clip = look.clip();
        if (!clip.equals(playing)) {
            human.clock().setCurrentAction(human.actions().get(clip));
            playing = clip;
        }
        view.setEnabled(true);
    }

    /** Select a rig independently of the preview wardrobe.
     * @param nextForm selected body form
     * @return whether the body could be loaded
     */
    private boolean select(BodyForm nextForm) {
        if (nextForm == form) return true;
        try {
            var next = Human.load(models, gear, nextForm);
            if (playing != null) {
                next.clock().setCurrentAction(next.actions().get(playing));
                next.clock().setTime(human.clock().getTime());
            }
            human.model().removeFromParent();
            human = next;
            form = nextForm;
            if (view != null) stage.attachChildAt(human.model(), 0);
            originals.clear();
            dyed = null;
            dye = -1;
            return true;
        } catch (IOException | RuntimeException error) {
            unavailable(error);
            return false;
        }
    }

    /**
     * Build the entire scene before registering it for rendering.
     * @param width camera width
     * @param height camera height
     */
    private void open(int width, int height) {
        stage.attachChild(human.model());
        Human.illuminate(stage);
        stage.addLight(new DirectionalLight(new Vector3f(-.18f, -.3f, -1).normalizeLocal(),
                new ColorRGBA(1.2f, 1.1f, .95f, 1)));
        disc(.60f, -.095f, .09f, 0x233440);
        disc(.61f, -.043f, .025f, 0xf3bd59);
        disc(.57f, -.016f, .030f, 0x476267);
        disc(.39f, -.001f, .003f, 0x354f55);
        var camera = new Camera(width, height);
        camera.setParallelProjection(true);
        camera.setLocation(new Vector3f(1.55f, 1.75f, 4));
        camera.lookAt(new Vector3f(0, .98f, 0), Vector3f.UNIT_Y);
        var backdrop = new Node("Bogen");
        backdrop.setLocalTranslation(camera.getLocation().add(camera.getDirection().mult(5.5f)));
        backdrop.setLocalRotation(camera.getRotation());
        // The camera looks along local +Z, while the arch faces local +Z.
        backdrop.rotate(0, FastMath.PI, 0);
        backdrop.attachChild(arch(0, 0x112f34, 0x112f34));
        backdrop.attachChild(arch(.016f, 0xd19b54, 0xd19b54));
        backdrop.attachChild(arch(.034f, 0x123f45, 0x378084));
        stage.attachChild(backdrop);
        view = manager.createMainView("Figurenvorschau", camera);
        view.setClearFlags(false, true, false);
        view.attachScene(stage);
    }

    /**
     * Draw an arched panel behind the silhouette, tapering into the pedestal.
     * @param inset distance from the outer rim
     * @param edge perimeter colour
     * @param centre colour behind the character
     * @return one front-facing layer
     */
    private Geometry arch(float inset, int edge, int centre) {
        var points = new ArrayList<Vector3f>();
        points.add(new Vector3f(0, .35f, 0));
        for (int i = 0; i <= 48; i++) {
            float angle = FastMath.PI * i / 48;
            points.add(new Vector3f((.77f - inset) * FastMath.cos(angle),
                    .62f + (.55f - inset) * FastMath.sin(angle), 0));
        }
        points.add(new Vector3f(-.77f + inset, -.61f, 0));
        points.add(new Vector3f(-.59f + inset, -.91f, 0));
        points.add(new Vector3f(.59f - inset, -.91f, 0));
        points.add(new Vector3f(.77f - inset, -.61f, 0));
        points.add(points.get(1));
        var colours = new ColorRGBA[points.size()];
        java.util.Arrays.fill(colours, paint(edge));
        colours[0] = paint(centre);
        var mesh = new Mesh();
        mesh.setMode(Mesh.Mode.TriangleFan);
        mesh.setBuffer(VertexBuffer.Type.Position, 3, BufferUtils.createFloatBuffer(points.toArray(Vector3f[]::new)));
        mesh.setBuffer(VertexBuffer.Type.Color, 4, BufferUtils.createFloatBuffer(colours));
        mesh.updateBound();
        var panel = new Geometry("Rahmen", mesh);
        var material = new Material(models.assets(), "Common/MatDefs/Misc/Unshaded.j3md");
        material.setBoolean("VertexColor", true);
        panel.setMaterial(material);
        panel.setLocalTranslation(0, 0, inset);
        return panel;
    }

    /** Convert a menu colour for the display-space renderer.
     * @param rgb packed colour
     * @return opaque jME colour
     */
    private static ColorRGBA paint(int rgb) {
        return ColorRGBA.fromRGBA255(rgb >> 16, rgb >> 8 & 255, rgb & 255, 255);
    }

    /**
     * Stack one horizontal tier of the pedestal.
     * @param radius outer radius in metres
     * @param y centre height relative to the soles
     * @param thickness height of this tier
     * @param rgb flat colour in the menu's display space
     */
    private void disc(float radius, float y, float thickness, int rgb) {
        var tier = new Geometry("Sockel", new Cylinder(2, 48, radius, thickness, true));
        var material = new Material(models.assets(), "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", paint(rgb));
        tier.setMaterial(material);
        tier.rotate(-FastMath.HALF_PI, 0, 0);
        tier.setLocalTranslation(0, y, 0);
        stage.attachChild(tier);
    }

    /** Advance only the visible preview. Its scene is outside the application's root node.
     * @param seconds frame duration
     */
    public void update(float seconds) {
        if (view == null || !view.isEnabled()) return;
        stage.updateLogicalState(seconds);
        stage.updateGeometricState();
    }

    /** Stop drawing and reset the animation for the next selection. */
    public void hide() {
        if (view != null) view.setEnabled(false);
        playing = null;
    }

    /** Permanently unregister this preview without touching any other main view. */
    @Override public void close() {
        closed = true;
        if (view != null) manager.removeMainView(view);
        view = null;
    }
}
