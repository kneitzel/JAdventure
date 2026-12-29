package org.jadv.client.render.asset;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.terrain.Surface;
import org.jadv.protocol.terrain.Texture;

/** One ordinary visitor's texture reads, fenced by the live image grants on its existing connection. */
public final class TerrainImages {
    /** Match the metadata read's two-second backoff for a confirmed capacity refusal. */
    private static final long RETRY_MILLIS = 2_000;

    /** The server explicitly rejected this read before executing it. */
    private static final class BackgroundBusy extends IOException {
        /** Serial compatibility of this local distinction. */
        private static final long serialVersionUID = 1L;
    }

    /** Verified source pixels and the immutable definition that authorised them.
     * @param surface observed terrain version
     * @param image decoded image with its original alpha
     */
    public record Sample(Surface surface, BufferedImage image) {}

    /** Held only while the matching current image permission remains in force.
     * @param surface current observed symbol and expected digest
     * @param grant exact image permission at admission
     * @param result async source image, null after a safe refusal
     */
    private record Read(Surface surface, long grant, CompletableFuture<Sample> result) {}

    /** The single ordinary wire owned by the active WorldVisit. */
    private final AccountConnection connection;
    /** Current controlling visit on that wire. */
    private final long stay;
    /** Per-profile cache whose bytes are revalidated on every reuse. */
    private final TextureCache cache;
    /** Each visible grant starts at most one job, with a bounded overload retry. */
    private final Map<Character, Long> tried = new HashMap<>();
    /** Successful images and the release under which they arrived. */
    private final Map<Character, Read> accepted = new HashMap<>();
    /** A failed image remains a solid colour until a fresh grant. */
    private final Map<Character, Long> failed = new HashMap<>();
    /** At most one background file read or image transfer per ordinary visit. */
    private Read pending;

    /** Attach a cache to the visit without loading any file.
     * @param connection current game wire
     * @param stay captured visit identity
     * @param cache independent local cache
     */
    public TerrainImages(AccountConnection connection, long stay, TextureCache cache) {
        this.connection = connection;
        this.stay = stay;
        this.cache = cache;
    }

    /** @return whether the current visit has an image job in flight */
    public boolean busy() { return pending != null; }

    /** Remove withdrawn assets and accept one correlated image without waiting on the game thread.
     * @param definitions current visible or remembered definitions
     * @param allow whether the connection has room for a background job
     */
    public void tick(Map<Character, Surface> definitions, boolean allow) {
        tried.entrySet().removeIf(entry -> !current(entry.getKey(), entry.getValue()));
        failed.entrySet().removeIf(entry -> !current(entry.getKey(), entry.getValue()));
        accepted.entrySet().removeIf(entry -> !current(entry.getKey(), entry.getValue().grant));
        if (pending != null) {
            if (!pending.result.isDone()) return;
            var finished = pending;
            pending = null;
            char symbol = finished.surface.symbol();
            if (current(symbol, finished.grant) && finished.surface.equals(definitions.get(symbol))) {
                if (finished.result.join() != null) accepted.put(symbol, finished);
                else failed.put(symbol, finished.grant);
            }
        }
        if (!allow) return;
        for (var surface : definitions.values()) {
            if (surface.texture().isEmpty()) continue;
            char symbol = surface.symbol();
            long grant = connection.imageGrant(symbol, stay);
            if (grant <= 0 || tried.containsKey(symbol)) continue;
            tried.put(symbol, grant);
            var result = new CompletableFuture<Sample>();
            pending = new Read(surface, grant, result);
            Thread.startVirtualThread(() -> result.complete(read(surface, grant)));
            return;
        }
    }

    /** Recheck a release at display sampling, even before the next visit update.
     * @return textures for currently visible terrain versions only
     */
    public Map<Character, Sample> visible() {
        if (accepted.isEmpty()) return Map.of();
        var result = new HashMap<Character, Sample>();
        accepted.forEach((symbol, read) -> {
            if (current(symbol, read.grant)) result.put(symbol, read.result.join());
        });
        return Map.copyOf(result);
    }

    /** @return local fallback notice only while a failed material remains visible */
    public String notice() {
        return failed.entrySet().stream().anyMatch(entry -> current(entry.getKey(), entry.getValue()))
                ? "Geländebild nicht verfügbar. Grundfarbe wird angezeigt." : "";
    }

    /** Verify a potentially coalesced live grant independently of the displayed patch.
     * @param symbol terrain version
     * @param grant grant captured at admission
     * @return whether the original observation still allows the image
     */
    private boolean current(char symbol, long grant) { return grant == connection.imageGrant(symbol, stay); }

    /** Load or fetch a checked image without holding the render thread or reviving an old grant.
     * @param surface originally released material
     * @param grant permission captured at admission
     * @return verified image, or null after withdrawal or a validation error
     */
    private Sample read(Surface surface, long grant) {
        try {
            BooleanSupplier permitted = () -> current(surface.symbol(), grant);
            var bytes = cache.load(surface.texture(), () -> retry(() ->
                    bytes(connection.terrainTexture(surface.symbol(), stay, grant)), permitted), permitted);
            var image = Texture.check(bytes);
            return current(surface.symbol(), grant) ? new Sample(surface, image) : null;
        } catch (IOException | CompletionException | IllegalArgumentException unavailable) {
            return null;
        }
    }

    /** Retry only a known capacity refusal and only while the original release still holds.
     * @param source one read that may report local or server overload
     * @param permitted authority at admission, including before a retry
     * @return resource bytes returned under the same active release
     * @throws IOException on an expired release, interrupted worker or failed read
     */
    public static byte[] retry(TextureCache.Source source, BooleanSupplier permitted) throws IOException {
        try {
            return read(source, permitted);
        } catch (AccountConnection.AdmissionFull | BackgroundBusy busy) {
            try {
                Thread.sleep(RETRY_MILLIS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Bildabruf abgebrochen.", stopped);
            }
            return read(source, permitted);
        }
    }

    /** @param source checked request admission
     * @param permitted captured release
     * @return resource bytes under the captured release
     * @throws IOException if the request cannot proceed
     */
    private static byte[] read(TextureCache.Source source, BooleanSupplier permitted) throws IOException {
        if (!permitted.getAsBoolean()) throw new IOException("Bildfreigabe beendet.");
        return source.download();
    }

    /** Decode only the body correlated with the resource request.
     * @param request original asynchronous resource read
     * @return untrusted encoded image bytes for the checked cache
     * @throws IOException if the server refuses the read
     */
    public static byte[] bytes(CompletableFuture<AccountPacket> request) throws IOException {
        if (request == null) throw new IOException("Keine aktuelle Bildfreigabe.");
        var reply = request.join();
        if (AccountConnection.backgroundBusy(reply)) throw new BackgroundBusy();
        if (!"resource".equals(reply.operation()) || reply.special() == null) throw new IOException("Bild nicht freigegeben.");
        return Base64.getDecoder().decode(Wizard.text(reply.special(), "bytes"));
    }
}
