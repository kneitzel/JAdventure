package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import org.jadv.client.render.asset.TerrainImages;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.terrain.Surface;
import org.jadv.protocol.terrain.Texture;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static org.jadv.protocol.extension.Wizard.*;

/** Authorisation-scoped palette with an explicit preview, bounded PNG upload and immutable publication. */
public final class TerrainPalette {
    /** Existing wizard payload bound, before Base64 conversion. */
    private static final int FRAGMENT = 2048;
    /** Server palette page bound. */
    private static final int PAGE = 64;

    /** Authoring input captured by Preview before any network mutation.
     * @param id stable public family
     * @param name displayed name
     * @param description author description
     * @param colour opaque RGB backdrop
     * @param walkable movement permission
     * @param speed stride percentage
     * @param light full or blocked visibility
     * @param height decorative height in centimetres
     * @param path explicitly chosen local PNG or empty for a solid colour
     * @param origin provenance statement for the exact PNG
     * @param rights confirmed rights for use, transfer and cache
     */
    record Form(String id, String name, String description, String colour, boolean walkable, int speed, int light,
                int height, String path, String origin, boolean rights) {
        /** @param digest checked content reference or empty
         * @return validated local material preview with unassigned transport identity
         */
        Surface material(String digest) {
            return new Surface((char) Surface.FIRST, id, 1, name, description, colour, digest, walkable, speed, light, height);
        }
    }

    /** Immutable local preview, separate from the durable palette.
     * @param form original author inputs
     * @param surface preview properties
     * @param bytes checked original bytes or empty for solid colour
     * @param image original PNG pixels, null for solid colour
     */
    record Preview(Form form, Surface surface, byte[] bytes, BufferedImage image) {}

    /** Existing privileged resource reader for this exact editor release. */
    @FunctionalInterface
    public interface Download {
        /** @param symbol assigned terrain version
         * @return correlated authorised resource response
         * @throws IOException if the wire cannot accept the request
         */
        CompletableFuture<AccountPacket> image(char symbol) throws IOException;
    }

    /** Sender using the already authenticated game connection. */
    private final TerrainWorkbench.Wire wire;
    /** Texture reads using the same editor release. */
    private final Download download;
    /** Current editor permission, rechecked before accepting local or remote work. */
    private final BooleanSupplier active;
    /** Immutable confirmed versions, retained only while this palette is open. */
    private final List<Surface> entries = new ArrayList<>();
    /** Current form preview only. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Preview preview;
    /** Selected confirmed version, which may be older than the newest family version. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Surface selected;
    /** Authorised selected version image or null for a solid representation. */
    private BufferedImage selectedImage;
    /** Committed author inputs changed since opening or the last confirmed publication. */
    private boolean formChanged;
    /** Path preview in progress, retired on change or revocation before consumption. */
    private CompletableFuture<Preview> source;
    /** Edits retire a file check even if its completion has already reached the client. */
    private long formRevision;
    /** Revision of the input when the current local file check was started. */
    private long sourceRevision;
    /** Selected texture load in progress, independent of the author form. */
    private CompletableFuture<BufferedImage> selectedRead;
    /** Selected catalogue version generation captured by the current image read. */
    private long selectedReadGrant;
    /** Latest replacement selection still needs a read. */
    private boolean selectedNeeded;
    /** Permission fence also visible to background PNG validation. */
    private volatile long selection;
    /** One correlated privileged operation at a time. */
    private CompletableFuture<AccountPacket> pending;
    /** Sent operation awaiting its response. */
    private String verb = "";
    /** Offset or fragment end expected from the current reply. */
    private int expected;
    /** Position for the next exact fragment. */
    private int offset;
    /** Next palette page, or -1 once all rows are loaded. */
    private int page;
    /** Approved immutable snapshot currently being published. */
    private Preview publishing;
    /** One successful final upload acknowledgement. */
    private boolean uploaded;
    /** Closure fence for pending file and resource work. */
    private volatile boolean closed;
    /** Latest controlled feedback for the local author. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private String notice = "";
    /** Whether the native palette should repaint. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private long stamp;

    /** Bind only the currently active workbench release.
     * @param wire privileged asynchronous sender
     * @param download scoped texture reader
     * @param active original authority fence
     */
    public TerrainPalette(TerrainWorkbench.Wire wire, Download download, BooleanSupplier active) {
        this.wire = wire;
        this.download = download;
        this.active = active;
    }

    /** @return detached confirmed palette entries */
    public List<Surface> entries() { return List.copyOf(entries); }

    /** @return whether an explicit publication is still being confirmed */
    boolean publishing() { return publishing != null; }

    /** @return the selected in-memory image only while this editor release still holds */
    public BufferedImage getSelectedImage() { return live() ? selectedImage : null; }

    /** @return whether unconfirmed author inputs or a preview would be lost by closing */
    boolean dirty() { return formChanged || preview != null || source != null || publishing(); }

    /** Forget an old preview immediately when the author changes its inputs. */
    void edited() {
        if (publishing()) return;
        formChanged = true;
        invalidatePreview();
    }

    /** Retire an earlier file result without treating a preview action as a form edit. */
    private void invalidatePreview() {
        preview = null;
        formRevision++;
        feedback("");
    }

    /** Validate author input before reading a deliberately selected local file.
     * @param form exact author inputs
     */
    void preview(Form form) {
        if (publishing() || !live()) return;
        if (source != null) {
            feedback("Die vorherige PNG-Prüfung läuft noch.");
            return;
        }
        invalidatePreview();
        try {
            var solid = form.material("");
            if (form.path.isBlank()) {
                preview = new Preview(form, solid, new byte[0], null);
                feedback("Farbvorschau bereit.");
                return;
            }
            if (!form.rights || form.origin.strip().length() < 5 || form.origin.strip().length() > 240) {
                feedback("Herkunft und Nutzungsrechte für das gewählte PNG bestätigen.");
                return;
            }
            var loading = new CompletableFuture<Preview>();
            source = loading;
            sourceRevision = formRevision;
            feedback("PNG wird geprüft …");
            Thread.startVirtualThread(() -> {
                try {
                    if (!live()) throw new IOException("Bildfreigabe beendet.");
                    loading.complete(local(form));
                } catch (IOException | RuntimeException invalid) {
                    loading.completeExceptionally(invalid);
                }
            });
        } catch (IllegalArgumentException invalid) {
            feedback("Geländeangaben prüfen.");
        }
    }

    /** Authorise publication only for the exact current checked preview.
     * @param form current unchanged author input
     */
    void publish(Form form) {
        if (publishing() || !live()) return;
        if (preview == null || !preview.form.equals(form)) {
            feedback("Aktuelle Angaben zuerst als Vorschau prüfen.");
            return;
        }
        publishing = preview;
        offset = 0;
        uploaded = publishing.bytes.length == 0;
        feedback("Auf Bestätigung des Servers warten …");
    }

    /** Choose an existing version for display with a scoped texture read when needed.
     * @param surface currently confirmed catalogue entry
     */
    public void select(Surface surface) {
        if (publishing() || !entries.contains(surface) || !live()) return;
        selection++;
        selected = surface;
        selectedImage = null;
        selectedNeeded = !surface.texture().isEmpty();
        feedback("");
    }

    /** Start at most one checked image read for the most recent confirmed selection. */
    private void readSelected() {
        if (!selectedNeeded || selectedRead != null || publishing()) return;
        selectedNeeded = false;
        var surface = selected;
        long grant = selection;
        selectedReadGrant = grant;
        var image = new CompletableFuture<BufferedImage>();
        selectedRead = image;
        Thread.startVirtualThread(() -> {
            try {
                BooleanSupplier permitted = () -> live() && grant == selection;
                byte[] bytes = TerrainImages.retry(() -> TerrainImages.bytes(download.image(surface.symbol())), permitted);
                if (!permitted.getAsBoolean() || !surface.texture().equals(Texture.digest(bytes))) {
                    image.complete(null);
                    return;
                }
                var checked = Texture.check(bytes);
                image.complete(permitted.getAsBoolean() ? checked : null);
            } catch (IOException | CompletionException | IllegalArgumentException invalid) {
                image.complete(null);
            }
        });
    }

    /** Load or finish at most one publication request in this wizard frame. */
    void tick() {
        if (!live()) {
            close();
            return;
        }
        completedImages();
        readSelected();
        if (pending != null) {
            if (!pending.isDone()) return;
            complete();
        }
        if (publishing != null) {
            if (uploaded) send("define", definition(publishing.surface));
            else fragment();
        } else if (page >= 0) send("palette", data("action", "palette", "offset", page));
    }

    /** Clear author data, unconfirmed images and in-flight replies on exit or revocation. */
    void close() {
        closed = true;
        selection++;
        entries.clear();
        formChanged = false;
        selected = null;
        selectedImage = null;
        selectedRead = null;
        selectedNeeded = false;
        source = null;
        preview = null;
        publishing = null;
        pending = null;
        notice = "";
    }

    /** @return whether any checked data from this editor may still be used */
    private boolean live() { return !closed && active.getAsBoolean(); }

    /** Prepare a private image from one explicitly acquired bounded file.
     * @param form earlier validated author input
     * @return checked preview without network or storage side effects
     * @throws IOException on an inaccessible file
     */
    private static Preview local(Form form) throws IOException {
        var path = Path.of(form.path).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Reguläre PNG-Datei wählen.");
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(Texture.LIMIT + 1);
            var image = Texture.check(bytes);
            return new Preview(form, form.material(Texture.digest(bytes)), bytes, image);
        }
    }

    /** Consume detached image checks without waiting or substituting an old selection. */
    private void completedImages() {
        if (source != null && source.isDone()) {
            var result = source;
            source = null;
            if (sourceRevision == formRevision) {
                try {
                    preview = result.join();
                    feedback("Geprüfte PNG-Vorschau bereit.");
                } catch (CompletionException invalid) {
                    feedback("PNG prüfen. Erlaubt sind 8–256 Pixel je Seite, bis 64 KiB und RGB oder RGBA.");
                }
            }
        }
        if (selectedRead != null && selectedRead.isDone()) {
            if (selectedReadGrant == selection) {
                selectedImage = selectedRead.join();
                if (selectedImage == null && !publishing()) feedback("Geländebild nicht verfügbar. Grundfarbe wird angezeigt.");
                else stamp++;
            }
            selectedRead = null;
        }
    }

    /** Prepare one bounded fragment, with exact origin and rights only on the final packet. */
    private void fragment() {
        var bytes = publishing.bytes;
        expected = Math.min(offset + FRAGMENT, bytes.length);
        String fragment = Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes, offset, expected));
        if (expected < bytes.length) send("upload", data("action", "upload", "offset", offset, "bytes", fragment));
        else send("upload", data("action", "upload", "offset", offset, "bytes", fragment,
                "digest", publishing.surface.texture(), "origin", publishing.form.origin.strip(), "rights", "own-game-transfer-cache"));
    }

    /** Add the approved operation without sending the local file name.
     * @param material checked surface properties
     * @return original public fields and the operation
     */
    private static Struct definition(Surface material) {
        return material.wire().toBuilder().putFields("action", com.google.protobuf.Value.newBuilder().setStringValue("define").build()).build();
    }

    /** Queue exactly one privileged request on the original release.
     * @param operation kind used to validate the correlated reply shape
     * @param body request attributes
     */
    private void send(String operation, Struct body) {
        try {
            verb = operation;
            pending = wire.send(body);
            if (pending == null) close();
        } catch (IOException unavailable) {
            failure();
        }
    }

    /** Accept only an exact page, fragment receipt or immutable definition. */
    private void complete() {
        var finished = pending;
        pending = null;
        try {
            var reply = finished.join();
            if (!"wizard".equals(reply.operation()) || reply.special() == null) {
                failure();
                return;
            }
            if (!live()) {
                close();
                return;
            }
            var data = reply.special();
            switch (verb) {
                case "palette" -> palette(data);
                case "upload" -> upload(data);
                case "define" -> defined(data);
                default -> failure();
            }
        } catch (CompletionException | IllegalArgumentException rejected) {
            failure();
        }
    }

    /** Append a complete, bounded catalogue page, leaving existing terrain versions immutable.
     * @param wirePage server catalogue segment
     */
    private void palette(Struct wirePage) {
        int total = index(wirePage, "total");
        var rows = rows(wirePage, "rows");
        if (total > 0xf900 - Surface.FIRST || page > total || rows.size() != Math.min(PAGE, total - page)) {
            throw new IllegalArgumentException("Unpassende Geländepalette.");
        }
        var fresh = rows.stream().map(TerrainPalette::surface).toList();
        if (page == 0) entries.clear();
        for (var entry : fresh) {
            if (entry.symbol() != Surface.FIRST + entries.size()) throw new IllegalArgumentException("Unpassende Geländeversion.");
            entries.add(entry);
        }
        page = entries.size() >= total ? -1 : entries.size();
        stamp++;
    }

    /** Match a server fragment acknowledgement to its original length and final content key.
     * @param body confirmed upload acknowledgement
     */
    private void upload(Struct body) {
        if (expected == publishing.bytes.length) {
            if (!publishing.surface.texture().equals(text(body, "digest"))
                    || index(body, "width") != publishing.image.getWidth()
                    || index(body, "height") != publishing.image.getHeight()) throw new IllegalArgumentException("Bildbeleg geändert.");
            uploaded = true;
        } else if (index(body, "offset") != expected) throw new IllegalArgumentException("Bildübertragung geändert.");
        offset = expected;
    }

    /** Accept an immutable publication receipt and refresh the palette before another selection.
     * @param body authoritative surface response
     */
    private void defined(Struct body) {
        var confirmed = surface(body);
        var draft = publishing.surface;
        if (!Surface.read(draft.wire(), confirmed.symbol(), confirmed.version()).equals(confirmed)) {
            throw new IllegalArgumentException("Geländebeleg geändert.");
        }
        selection++;
        selected = confirmed;
        selectedImage = publishing.image;
        selectedNeeded = false;
        publishing = null;
        preview = null;
        formChanged = false;
        page = 0;
        feedback("Geländeversion " + confirmed.id() + " v" + confirmed.version() + " bestätigt.");
    }

    /** Refuse a partial transfer without automatically sending a second write.
     * The old confirmed selection is left intact.
     */
    private void failure() {
        if (publishing != null) {
            publishing = null;
            feedback("Übernahme unbestätigt. Palette prüfen.");
            page = 0;
        } else {
            feedback("Geländepalette konnte nicht geladen werden.");
            page = -1;
        }
    }

    /** @param body authoritative public surface fields
     * @return checked durable version
     */
    private static Surface surface(Struct body) {
        return Surface.read(body, index(body, "symbol"), index(body, "version"));
    }

    /** @param value local feedback safe to render in the editor */
    private void feedback(String value) {
        notice = value;
        stamp++;
    }
}
