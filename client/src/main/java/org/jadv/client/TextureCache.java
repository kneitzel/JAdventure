package org.jadv.client;

import org.jadv.protocol.Texture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.LinkOption;

/** Content-addressed PNG cache. No server-controlled paths or executable content. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class TextureCache {
    /** Directory containing only verified content. */
    private final Path directory;

    /** Fetch only when the exact bytes are unavailable. */
    @FunctionalInterface interface Source {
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
        if (!digest.matches("[a-f0-9]{64}")) throw new IOException("Ungültige Bildkennung.");
        Path path=directory.resolve(digest+".png");
        if (Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) {
            try (var input=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
                var file=input.readNBytes(Texture.LIMIT+1);
                if (digest.equals(Texture.digest(file))) {
                    Texture.check(file);
                    return file;
                }
            } catch (IOException | IllegalArgumentException ignored) { /* Fetch again. */ }
        }
        byte[] bytes=source.download();
        if (!digest.equals(Texture.digest(bytes))) throw new IllegalArgumentException("Bildprüfung fehlgeschlagen.");
        Texture.check(bytes);
        try {
            Files.createDirectories(directory);
            Path tmp=Files.createTempFile(directory,"png-",".tmp");
            try {
                Files.write(tmp,bytes);
                Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(tmp); }
        } catch (IOException ignored) { /* A read-only profile can still display the image. */ }
        return bytes;
    }
}
