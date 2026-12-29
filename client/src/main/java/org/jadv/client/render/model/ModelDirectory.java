package org.jadv.client.render.model;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.jadv.client.render.asset.LocalGlb;
import org.jadv.protocol.terrain.Texture;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One explicitly selected, flat directory. No search path, discovery or fallback to another folder. */
final class ModelDirectory {
    /** Maximum byte count for one optional mapping. */
    private static final int MAPPING_LIMIT = 16 * 1024;
    /** Portable PNG names exclude separators, drive syntax and device names. */
    private static final Pattern PNG = Pattern.compile(
            "(?!(?i:con|prn|aux|nul|com[0-9]|lpt[0-9])\\.)[A-Za-z0-9_-]{1,60}\\.png");
    /** Reject ambiguous JSON before comparing it with the packaged assignment. */
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(16).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    /** Resolved directory for this read, independent of the process working directory. */
    private final Path root;

    /** Open only an explicitly chosen local directory.
     * @param folder absolute local pathname
     * @throws IOException for an unavailable or linked directory
     */
    ModelDirectory(Path folder) throws IOException {
        if (!folder.isAbsolute() || folder.toString().startsWith("\\\\")
                || !Files.isDirectory(folder, NOFOLLOW_LINKS)) throw new IOException("Modellordner prüfen");
        root = folder.toRealPath();
    }

    /** Collect the entire input once. Only verified memory is passed on to the renderer.
     * @param art fixed catalogue entry
     * @return validated model and bounded textures, or null when no local files exist
     * @throws IOException for invalid content or inaccessible input
     */
    Candidate read(Artwork art) throws IOException {
        var mapping = file(art.getId() + ".json", MAPPING_LIMIT);
        var glb = file(art.getId() + ".glb", LocalGlb.LIMIT);
        if (glb == null && mapping == null) return null;
        if (glb == null) throw new IOException("GLB-Datei fehlt");
        var textures = mapping == null ? Map.<String, byte[]>of() : images(art, mapping);
        return new Candidate(LocalGlb.check(glb, art.bundled()), textures);
    }

    /** Bind only the optional texture table to the otherwise unchanged descriptor.
     * @param art variant to verify
     * @param mapping bounded JSON bytes
     * @return local PNG bytes keyed by material
     * @throws IOException for unknown fields, incompatible mapping or invalid paths
     */
    private Map<String, byte[]> images(Artwork art, byte[] mapping) throws IOException {
        ObjectNode descriptor;
        try {
            if (!(JSON.readTree(mapping) instanceof ObjectNode data)) throw new IOException();
            descriptor = data;
        } catch (IOException error) {
            throw new IOException("Ungültige JSON-Zuordnung");
        }
        var textures = descriptor.remove("textures");
        var original = art.mapping();
        if (!original.path("file").equals(descriptor.path("file"))) throw new IOException("Unzulässiger Modellpfad");
        if (!original.path("rig").equals(descriptor.path("rig"))) throw new IOException("Falsches Skelett");
        if (!original.path("anchors").equals(descriptor.path("anchors"))) throw new IOException("Anker prüfen");
        if (!original.equals(descriptor)) throw new IOException("Zuordnung weicht vom Paket ab");
        if (textures == null) return Map.of();
        if (!textures.isObject() || textures.size() > 8) throw new IOException("Bis zu acht PNG-Zuordnungen erlaubt");
        var images = new HashMap<String, byte[]>();
        for (var entry : textures.properties()) {
            var name = entry.getValue().asText();
            if (!PNG.matcher(name).matches()) throw new IOException("Unzulässiger PNG-Pfad");
            var bytes = file(name, Texture.LIMIT);
            if (bytes == null) throw new IOException("PNG fehlt");
            images.put(entry.getKey(), bytes);
        }
        return Map.copyOf(images);
    }

    /** Read a single basename without following a link. Check replacement and growth during reading.
     * @param name fixed or validated basename
     * @param limit largest permitted byte count
     * @return bounded contents, null for a missing file
     * @throws IOException on an unsafe entry, change or read error
     */
    private byte[] file(String name, int limit) throws IOException {
        Path path = root.resolve(name);
        BasicFileAttributes before;
        try {
            before = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return null;
        } catch (IOException error) {
            throw new IOException("Datei nicht lesbar");
        }
        if (!before.isRegularFile() || !root.equals(path.toRealPath().getParent())) {
            throw new IOException("Nur direkte Dateien ohne Verknüpfungen");
        }
        if (before.size() > limit) throw new IOException("Datei zu groß (max. " + limit + " Bytes)");
        byte[] bytes;
        try (var channel = Files.newByteChannel(path, NOFOLLOW_LINKS)) {
            bytes = Channels.newInputStream(channel).readNBytes(limit + 1);
        } catch (IOException error) {
            throw new IOException("Datei nicht lesbar");
        }
        var after = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (bytes.length > limit || bytes.length != before.size() || after.size() != bytes.length
                || !after.isRegularFile() || !root.equals(path.toRealPath().getParent())
                || !before.lastModifiedTime().equals(after.lastModifiedTime())
                || !java.util.Objects.equals(before.fileKey(), after.fileKey())) {
            throw new IOException("Datei beim Laden geändert");
        }
        return bytes;
    }

    /** One read, discarded immediately after instantiation.
     * @param glb validated binary without external references
     * @param images bounded PNG inputs for the material check
     */
    record Candidate(byte[] glb, Map<String, byte[]> images) {}
}
