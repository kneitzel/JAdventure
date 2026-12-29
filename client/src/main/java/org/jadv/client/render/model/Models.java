package org.jadv.client.render.model;

import com.jme3.asset.AssetManager;
import com.jme3.asset.ModelKey;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.scene.Geometry;
import com.jme3.scene.Spatial;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Private to one game window. Local replacements never enter the engine's shared asset cache. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PUBLIC)
public final class Models {
    /** Renderer and packaged model loader. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private final AssetManager assets;
    /** Local prototypes before posing or attachment. */
    private final Map<Artwork, Spatial> prototypes = new EnumMap<>(Artwork.class);
    /** Approved animal bytes decoded directly from their verified snapshot. */
    private final Map<Artwork, Spatial> animalPrototypes = new EnumMap<>(Artwork.class);
    /** Cached region prototypes for geometry variants, never posed or modified. */
    private final Map<Artwork, Map<String, Geometry>> regions = new EnumMap<>(Artwork.class);
    /** Packaged colours to compare with undyed garments in a local wardrobe. */
    private final Map<Artwork, Map<String, ColorRGBA>> palettes = new EnumMap<>(Artwork.class);
    /** Immutable class ornaments, decoded at first use by either body renderer. */
    private ClassMarks marks;
    /** Diagnostic for each individual load attempt. */
    private final List<String> report = new ArrayList<>();

    /** Read a fresh set, falling back only for a rejected or absent variant.
     * @param assets game class path
     * @param folder explicitly chosen directory, null for a full reset
     * @return complete replacement catalogue for this window
     */
    public static Models open(AssetManager assets, Path folder) {
        var next = new Models(assets);
        if (folder == null) return next;
        try {
            var directory = new ModelDirectory(folder);
            for (var art : Artwork.values()) next.select(art, directory);
        } catch (IOException | RuntimeException error) {
            for (var art : Artwork.values()) next.reject(art, "Modellordner prüfen");
        }
        return next;
    }

    /** Validate and decode in memory. Do not retain local paths, command data or raw exception text.
     * @param art one entry in the closed catalogue
     * @param directory current local selection
     */
    private void select(Artwork art, ModelDirectory directory) {
        try {
            var candidate = directory.read(art);
            if (candidate == null) return;
            if (art.full() != null && !candidate.images().isEmpty()) {
                throw new IOException("Textur der Detailform zuordnen");
            }
            var model = assets.loadAssetFromStream(new ModelKey(art.path()), new ByteArrayInputStream(candidate.glb()));
            if (!candidate.images().isEmpty()) ModelPaint.apply(model, candidate.images());
            if (art.wardrobe()) {
                var palette = new HashMap<String, ColorRGBA>();
                assets.loadModel(art.path()).depthFirstTraversal(part -> {
                    if (part instanceof Geometry piece) {
                        var material = piece.getMaterial();
                        palette.put(material.getName(), material.getParamValue("BaseColor"));
                    }
                });
                palettes.put(art, palette);
            }
            if (art.animal()) AnimalRig.bind(art,model).model().detachChild(model);
            prototypes.put(art, model);
            report.add(art.getId() + " · Lokal");
        } catch (FileSystemException error) {
            reject(art, "Datei nicht lesbar");
        } catch (IOException error) {
            reject(art, error.getMessage());
        } catch (RuntimeException error) {
            reject(art, "Modell nicht darstellbar");
        }
    }

    /** Explain which model kept the packaged appearance.
     * @param art rejected variant
     * @param reason bounded local diagnosis
     */
    private void reject(Artwork art, String reason) {
        report.add(art.getId() + " · Paket · " + reason);
    }

    /** Check whether the author changed this particular garment before applying a default dye.
     * @param art model actually used, possibly a fallback
     * @param material undyed wardrobe material
     * @return true for an explicit local colour change
     */
    public boolean recoloured(Artwork art, Material material) {
        var packaged = palettes.getOrDefault(art, Map.of()).get(material.getName());
        return packaged != null && !packaged.equals(material.getParamValue("BaseColor"));
    }

    /** Check which artwork passed local validation.
     * @param art model key
     * @return true if this variant passed all local checks
     */
    public boolean local(Artwork art) {
        return prototypes.containsKey(art);
    }

    /** Read the result for an explicit reload or reset.
     * @return short display lines
     */
    public List<String> notices() {
        return report.isEmpty() ? List.of("Alle Modelle aus dem Spielpaket") : List.copyOf(report);
    }

    /** @return class ornaments shared by this window's owned and observed characters */
    public ClassMarks marks() {
        if (marks == null) marks = ClassMarks.load(this);
        return marks;
    }

    /** Resolve immutable alternative region prototypes without cloning another armature for the actor.
     * @param art alternative model key
     * @return geometries indexed by their unique material
     * @throws IllegalStateException for ambiguous region names
     */
    public Map<String, Geometry> parts(Artwork art) {
        return regions.computeIfAbsent(art, key -> {
            var result = new HashMap<String, Geometry>();
            var model = prototype(key).deepClone();
            model.depthFirstTraversal(part -> {
                if (part instanceof Geometry g && result.put(g.getMaterial().getName(), g) != null) {
                    throw new IllegalStateException("Doppelter Materialbereich: " + key.getId());
                }
            });
            var full = key.full();
            if (full != null && local(full)) ModelPaint.inheritMaps(model, result, prototype(full));
            return Map.copyOf(result);
        });
    }

    /** Resolve the local or packaged model for the exact requested level.
     * @param art requested model key
     * @return scene prototype before per-actor pose or colouring
     */
    private Spatial prototype(Artwork art) {
        var local = prototypes.get(art);
        if (local!=null) return local;
        return art.animal()?animalPrototypes.computeIfAbsent(art,this::approvedAnimal):assets.loadModel(art.path());
    }

    /** @param art exact reviewed animal @return neutral prototype from the approved resource */
    private Spatial approvedAnimal(Artwork art) {
        try {
            return assets.loadAssetFromStream(new ModelKey(art.path()),new ByteArrayInputStream(art.bundled()));
        } catch (IOException error) {
            throw new IllegalStateException("Tiermodell aus dem Spielpaket nicht verfügbar",error);
        }
    }

    /** Obtain an independent, undressed instance for play or preview.
     * @param art requested model
     * @return copy with independent state
     */
    public Spatial copy(Artwork art) {
        return prototype(art).deepClone();
    }
}
