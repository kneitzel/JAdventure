package de.jadventure.application.world.authoring;

import de.jadventure.model.world.AttributeMap;
import de.jadventure.data.world.JsonAttributeStore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/**
 * Prepare a validated authored world for import under ordinary store addresses.
 *
 * <p>{@link #read(Path)} loads and checks a complete world folder. The resulting definitions are indexed by their
 * storage addresses. The world fingerprint identifies the exact resolved input so that storage import can recognize the
 * original installation.</p>
 *
 * @param fingerprint identity computed from the checked authored definitions and media
 * @param definitions resolved snapshots keyed by their storage address
 */
public record WorldInstallation(String fingerprint, Map<String, AttributeMap> definitions) {
    /**
     * Validate the same manifest, media evidence, links, inheritance and live startup as the offline command.
     * @param path given manifest or world folder
     * @return detached installation candidate whose hash includes the original authored resources
     * @throws IOException if a manifest, definition or resource is invalid
     */
    public static WorldInstallation read(Path path) throws IOException {
        Path root = WorldFolder.inputRoot(path);
        var catalog = WorldFolder.read(root);
        var entries = catalog.definitions().stream().map(definition -> new AttributeMap(new TreeMap<>(Map.of(
                "manifest", definition.manifestEntry(), "attributes", definition.attributes())))).toList();
        var manifest = new AttributeMap(new TreeMap<>(Map.of("uuid", catalog.identity().toString(),
                "definitions", entries, "media", catalog.media().stream().map(WorldMedia::evidence).toList())));
        String encoded = JsonAttributeStore.encode(manifest);
        return new WorldInstallation(WorldMedia.sha256(encoded.getBytes(StandardCharsets.UTF_8)),
                catalog.resolved());
    }
}
