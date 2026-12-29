package org.jadv.client.render.asset;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import org.jadv.client.window.ProfileFile;
import org.jadv.protocol.terrain.Texture;

/** Content-addressed PNG cache. No server-controlled paths or executable content. */
@lombok.RequiredArgsConstructor
public final class TextureCache {
    /** Directory containing only verified content. */
    private final Path directory;

    /** Fetch only when the exact bytes are unavailable. */
    @FunctionalInterface public interface Source {
        /**
         * @return server-approved PNG
         * @throws IOException on transport failure
         */
        byte[] download() throws IOException;
    }

    /**
     * @param digest exact permitted content key
     * @param source request using the observed terrain symbol
     * @return validated PNG bytes
     * @throws IOException on an invalid key or failed download
     * @throws IllegalArgumentException on a corrupt image or digest mismatch
     */
    byte[] load(String digest,Source source) throws IOException {
        return load(digest, source, () -> true);
    }

    /** Check the release before cache reuse, downloading and store promotion.
     * @param digest exact permitted content key
     * @param source request using the observed terrain symbol
     * @param current whether the original release is still current
     * @return validated PNG bytes
     * @throws IOException if the original grant ended or the transport fails
     * @throws IllegalArgumentException on an invalid received image
     */
    byte[] load(String digest, Source source, BooleanSupplier current) throws IOException {
        if (!digest.matches("[a-f0-9]{64}")) throw new IOException("Ungültige Bildkennung.");
        authorised(current);
        Path path = directory.resolve(digest + ".png");
        byte[] file = null;
        try {
            var candidate = ProfileFile.read(path, Texture.LIMIT);
            if (digest.equals(Texture.digest(candidate))) {
                Texture.check(candidate);
                file = candidate;
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // Invalid or unavailable local content is fetched again in the current release.
        }
        authorised(current);
        if (file != null) return file;
        byte[] bytes = source.download();
        authorised(current);
        if (!digest.equals(Texture.digest(bytes))) throw new IllegalArgumentException("Bildprüfung fehlgeschlagen.");
        Texture.check(bytes);
        authorised(current);
        try {
            ProfileFile.write(path, bytes);
        } catch (IOException ignored) { /* A read-only profile can still display the image. */ }
        authorised(current);
        return bytes;
    }

    /** @param current permission for the original load
     * @throws IOException on an expired release
     */
    private static void authorised(BooleanSupplier current) throws IOException {
        if (!current.getAsBoolean()) throw new IOException("Bildfreigabe beendet.");
    }
}
