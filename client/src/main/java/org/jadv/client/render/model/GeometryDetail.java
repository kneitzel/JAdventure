package org.jadv.client.render.model;

import com.jme3.anim.SkinningControl;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.control.AbstractControl;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jadv.client.render.quality.ModelQuality;

/** Replace skinned meshes while retaining the actor's materials, controls and attachments. */
public final class GeometryDetail {
    /** Per-window source of verified alternative geometry. */
    private final Models models;
    /** Original figure and current armature. */
    private final SkinningControl skin;
    /** Full-detail geometry indexed by unique material before clothes consume their assignments. */
    private final Map<String, Geometry> originals;
    /** Name of the simpler export; absent on a figure used only to validate the simpler export. */
    private final Artwork alternate;
    /** Independent buffers in both levels, allocated on first use of the alternative. */
    private List<Part> parts = List.of();
    /** Optional diagnostic sample attached only when requested. */
    private SkinningTrace trace;
    /** Current geometry level. */
    private boolean simplified;

    /** Set up one actor without loading any alternative resources.
     * @param models game artwork
     * @param skin the actor's permanent animation binding
     * @param originals meshes from the full variant
     * @param alternate compatible simpler export or null
     */
    GeometryDetail(Models models, SkinningControl skin, Map<String, Geometry> originals, Artwork alternate) {
        this.models = models;
        this.skin = skin;
        this.originals = Map.copyOf(originals);
        this.alternate = alternate;
    }

    /** Clear the diagnostic result before the next render for this known rig. */
    public void observeSkinning() {
        if (trace == null) {
            trace = new SkinningTrace();
            skin.getSpatial().addControl(trace);
        }
        trace.seen = false;
    }

    /** @return the observed renderer mode, or null until this rig reaches the renderer */
    public Boolean hardwareSkinning() { return trace == null || !trace.seen ? null : skin.isHardwareSkinningUsed(); }

    /** A culling-aware marker after the existing skin control in jME's render order. */
    @lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
    private static final class SkinningTrace extends AbstractControl {
        /** Whether the renderer actually visited this rig after the most recent reset. */
        private boolean seen;

        /** No logical update is required.
         * @param elapsed ignored frame duration */
        @Override protected void controlUpdate(float elapsed) { }

        /** Record a render of the bound actor after the skin control.
         * @param manager active renderer
         * @param viewport camera view being drawn */
        @Override protected void controlRender(RenderManager manager, ViewPort viewport) { seen = true; }
    }

    /** Select one mesh level without modifying a joint, phase or culling flag.
     * @param quality selected manual thresholds
     * @param pixels projected height
     * @param important whether the local player deliberately inspects this actor
     * @throws IllegalStateException on inconsistent packaged material regions
     */
    public void choose(ModelQuality quality, float pixels, boolean important) {
        boolean next = alternate != null && !important && quality.simplify(pixels, simplified);
        if (next == simplified) return;
        if (parts.isEmpty()) prepare();
        for (Part part : parts) part.select(next, skin.isHardwareSkinningUsed());
        simplified = next;
        // New mesh buffers require the existing armature even when the clip sample is still current.
        skin.update(0);
    }

    /** Bind corresponding material regions in both stages. The loaded armature is never swapped.
     * @throws IllegalStateException on an incomplete or unweighted replacement
     */
    private void prepare() {
        var reduced = models.parts(alternate);
        if (!reduced.keySet().equals(originals.keySet())) {
            throw new IllegalStateException("Modellstufen haben unterschiedliche Materialien");
        }
        var buffers = new ArrayList<Part>();
        originals.forEach((key, original) -> {
            Geometry source = reduced.get(key);
            if (!source.getMesh().isAnimated()) throw new IllegalStateException("Gewichte fehlen: " + key);
            buffers.add(new Part(original, original.getMesh(), source.getMesh().deepClone()));
        });
        parts = List.copyOf(buffers);
    }

    /** Pair of independently writable meshes for a permanent geometry node.
     * @param target existing region of the figure
     * @param full original mesh
     * @param reduced simpler mesh
     */
    private record Part(Geometry target, Mesh full, Mesh reduced) {
        /** Prepare the replacement for the active skinning path before the next render pass.
         * @param simpler whether to show the smaller mesh
         * @param hardware whether the engine has enabled hardware skinning
         */
        void select(boolean simpler, boolean hardware) {
            Mesh mesh = simpler ? reduced : full;
            mesh.prepareForAnim(!hardware);
            target.setMesh(mesh);
        }
    }
}
