package org.jadv.server.account;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Texture;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.Textures;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Qualitative two-observer check with an original synthetic PNG and a real private H2 store. */
@Tag("JADV-63") @Tag("JADV-64") @Tag("JADV-148")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class TerrainMaterialsTest {
    /** Compare confirmed placements, permissions and exact persistent content with independent observers.
     * @param root isolated test database directory
     * @throws Exception on test storage or image failure
     */
    @Test void observers(@TempDir Path root) throws Exception {
        var db = new Database(Map.of("JADV_DB_PROFILE", "h2", "JADV_DB_PATH", root.resolve("textures").toString(),
                "JADV_ACCOUNT_LEVEL", "grenzland"));
        assertTrue(db.initialize());
        db.retain();
        try {
            var accounts = new Accounts(db);
            var sessions = new Sessions(accounts);
            var author = login(accounts, sessions, "Author", true);
            var close = login(accounts, sessions, "Nearby", false);
            var far = login(accounts, sessions, "Faraway", false);
            sessions.wizard(author.token, data("action", "enable"));
            move(sessions, author.token, close.hero, 24.5);
            move(sessions, author.token, far.hero, 61.5);
            var bytes = png();
            var digest = Texture.digest(bytes);
            var content = Base64.getEncoder().encodeToString(bytes);
            assertThrows(IllegalArgumentException.class, () -> sessions.wizard(author.token,
                    data("action", "upload", "offset", 0, "bytes", content, "digest", digest, "origin", "", "rights", "")));
            var upload = data("action", "upload", "offset", 0, "bytes", content, "digest", digest,
                    "origin", "Eigenes synthetisches JADV-Prüfraster", "rights", "own-game-transfer-cache");
            assertEquals(digest, text(sessions.wizard(author.token, upload), "digest"));
            var first = sessions.wizard(author.token, define("#526e3b", digest));
            var second = sessions.wizard(author.token, define("#704c3d", ""));
            assertEquals(1, index(first, "version"));
            assertEquals(2, index(second, "version"));
            char a = (char) index(first, "symbol");
            char b = (char) index(second, "symbol");
            assertNotEquals(a, b);
            var requested = data("action", "image", "symbol", (int) a);
            var nearView = new Updates();
            var farView = new Updates();
            assertThrows(IllegalArgumentException.class, () -> sessions.resource(close.token, requested, nearView));
            int x = 26;
            int y = 16;
            char original = cell(sessions, author.token, x + 1, y);
            var change = data("x", x, "y", y, "value", String.valueOf(a));
            sessions.wizard(author.token, edit("editCheck", 0, 0, List.of(change)));
            assertNotEquals(a, cell(sessions, author.token, x, y));
            sessions.wizard(author.token, edit("editApply", 0, 0, List.of(change)));
            sessions.wizard(author.token, edit("editApply", 1, 0,
                    List.of(data("x", x + 1, "y", y, "value", String.valueOf(b)))));
            assertEquals(a, cell(sessions, author.token, x, y));
            assertEquals(b, cell(sessions, author.token, x + 1, y));

            var nearPatch = observe(sessions, close.token, nearView);
            assertTrue(nearPatch.cells().indexOf(a) >= 0);
            assertFalse(nearPatch.remembered(nearPatch.cells().indexOf(a)));
            assertEquals(-1, observe(sessions, far.token, farView).cells().indexOf(a));
            assertEquals(content, text(sessions.resource(close.token, requested, nearView), "bytes"));
            assertThrows(IllegalArgumentException.class, () -> sessions.resource(far.token, requested, farView));
            move(sessions, author.token, far.hero, 26.5);
            assertTrue(observe(sessions, far.token, farView).cells().indexOf(a) >= 0);
            assertEquals(content, text(sessions.resource(far.token, requested, farView), "bytes"));

            var compare = sessions.wizard(author.token, data("action", "editHistory", "version", 2));
            assertEquals(String.valueOf(b), text(rows(compare, "cells").getFirst(), "value"));
            assertEquals(3, index(sessions.wizard(author.token, edit("editApply", 2, 2, List.of())), "version"));
            assertEquals(original, cell(sessions, author.token, x + 1, y));
            assertEquals(a, cell(sessions, author.token, x, y));
            assertEquals(List.of(first, second),
                    new Possessions(db).surfaces().stream().map(org.jadv.protocol.terrain.Surface::wire).toList());
            assertEquals(content, new Textures(db).content(digest));
        } finally {
            db.release();
        }
    }

    /** Disposable observer or wizard binding.
     * @param token authenticated game credential
     * @param hero selected character reference
     */
    private record Observer(String token, UUID hero) {}

    /** Create and admit one fixture player.
     * @param accounts isolated database fixture
     * @param sessions authoritative game
     * @param name fictional account and character name
     * @param wizard whether the fixture may edit
     * @return the admitted visit
     */
    private static Observer login(Accounts accounts, Sessions sessions, String name, boolean wizard) {
        var user = accounts.create(name, "Test-Gelände-35", false, false, wizard);
        var hero = accounts.getHeroes().create(user.id(), name + "Hero", "human");
        var token = sessions.login(name, "Test-Gelände-35", false).token();
        sessions.roster(token, "enter", Roster.command("", "", hero.id()).choose("mage"));
        return new Observer(token, hero.id());
    }

    /** Move the controlled fixture to a known walkable position before issuing a viewport.
     * @param sessions authoritative game
     * @param wizard permitted operator
     * @param hero subject of the temporary movement
     * @param x target column
     */
    private static void move(Sessions sessions, String wizard, UUID hero, double x) {
        var actors = rows(sessions.wizard(wizard, data("action", "inspect", "offset", 0)), "rows");
        var row = actors.stream().filter(item -> hero.toString().equals(text(item, "key"))).findFirst().orElseThrow();
        sessions.wizard(wizard, data("action", "teleport", "key", hero.toString(), "arrival", text(row, "arrival"),
                "x", x, "y", 15.5));
    }

    /** Observe the exact personal window used by subsequent resource authorisation.
     * @param sessions authoritative game
     * @param token playing observer
     * @param updates observer-specific issued projection
     * @return the filtered terrain window
     */
    private static Patch observe(Sessions sessions, String token, Updates updates) {
        return sessions.play(token, AccountPacket.command(1, "frame", "", "", "", ""), updates).patch();
    }

    /** Read one field through the separate active wizard map.
     * @param sessions authoritative game
     * @param wizard permitted operator
     * @param x column
     * @param y row
     * @return effective terrain version
     */
    private static char cell(Sessions sessions, String wizard, int x, int y) {
        return text(sessions.wizard(wizard, data("action", "region", "x", x, "y", y)), "cells").charAt(0);
    }

    /** @param colour opaque terrain colour
     * @param texture exact approved content key or empty
     * @return checked material definition request
     */
    private static Struct define(String colour, String texture) {
        return data("action", "define", "id", "marsh", "name", "Sumpf", "description", "Eigene Probe",
                "colour", colour, "texture", texture, "walkable", true, "speed", 50, "light", 100, "height", 8);
    }

    /** @param action preflight or apply
     * @param base observed revision
     * @param restore previous revision or zero
     * @param cells changed fields
     * @return bounded editor request
     */
    private static Struct edit(String action, int base, int restore, List<Struct> cells) {
        return data("action", action, "target", "INSTANCE", "base", base, "restore", restore, "description", "Probe", "cells", cells);
    }

    /** @return original small RGB pattern under the fixture's rights declaration
     * @throws IOException on encoder failure
     */
    private static byte[] png() throws IOException {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) image.setRGB(x, y, x * 8192 + y * 31);
        var out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) throw new IOException("Kein PNG-Encoder");
        return out.toByteArray();
    }
}
