package org.jadv.client.render.asset;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.terrain.Surface;

import static org.jadv.protocol.extension.Wizard.*;

/** One ordinary login's public material set. Never shared with the wizard session. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Materials {
    /** Public versions actually installed on this connection. */
    private final java.util.Set<Character> known=new java.util.HashSet<>();

    /** Commit only after the session owner accepted this entire batch in the current generation.
     * @param surfaces approved versions installed before the next fetch */
    void applied(java.util.Set<Surface> surfaces) {
        surfaces.forEach(surface->known.add(surface.symbol()));
    }

    /** Load an authorised texture through the per-user cache.
     * @param connection authorised source
     * @param type visible definition
     * @return checked PNG or empty for a solid colour
     * @throws IOException on an interrupted transfer
     */
    static byte[] image(AccountConnection connection,Surface type) throws IOException {
        if (type.texture().isEmpty()) return new byte[0];
        var cache=new TextureCache(Path.of(System.getProperty("user.home"),".jadventure","textures"));
        return cache.load(type.texture(),()->Base64.getDecoder().decode(text(connection.resource(type.symbol(),true),"bytes")));
    }

    /** Fall back to the surface colour for invalid image data.
     * @param image fetch and validate one observed surface image
     * @return image or empty bytes to use the surface colour for this visit
     * @throws IOException on an interrupted transfer */
    static byte[] optionalImage(TextureCache.Source image) throws IOException {
        try {
            return image.download();
        } catch (IllegalArgumentException invalidImage) {
            return new byte[0];
        }
    }

    /** Fetch each unseen dynamic definition at most once in this patch.
     * @param connection current game transport
     * @param patch newly observed terrain
     * @return newly required definitions and their verified images
     * @throws IOException on a broken connection
     */
    Map<Surface,byte[]> fetch(AccountConnection connection,Patch patch) throws IOException {
        var result=new HashMap<Surface,byte[]>();
        if (patch==null) return result;
        var seen=new java.util.HashSet<>(known);
        for (int i=0;i<patch.cells().length();i++) {
            char c=patch.cells().charAt(i);
            if (!Surface.dynamic(c) || !seen.add(c)) continue;
            var reply=connection.resource(c,false);
            if (index(reply,"symbol")!=c) throw new IOException("Unpassende Version.");
            var surface=Surface.read(reply,c,index(reply,"version"));
            result.put(surface,optionalImage(()->image(connection,surface)));
        }
        return result;
    }
}
