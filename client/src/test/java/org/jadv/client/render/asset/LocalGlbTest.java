package org.jadv.client.render.asset;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.jadv.protocol.message.Game;
import org.junit.jupiter.api.Test;

import static java.nio.ByteOrder.LITTLE_ENDIAN;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic mutations of the three reviewed exports, independent of the renderer. */
@org.junit.jupiter.api.Tag("JADV-18")
public final class LocalGlbTest {
    /** Original export for independent document and framing mutations. */
    private final byte[] gear;

    /**
     * Isolate the shared equipment fixture for each test.
     * @throws IOException if the reviewed export cannot be read
     */
    LocalGlbTest() throws IOException {
        gear = model("human/gear");
    }

    /**
     * All three original pairs and re-encoded copies must remain valid.
     * @throws IOException on an unexpected rejection
     */
    @Test
    void roundTrip() throws IOException {
        for (String id : new String[]{"human/wardrobe", "human/gear", "dragon/hatchling"}) {
            byte[] source = model(id);
            byte[] snapshot = source.clone();
            byte[] checked = LocalGlb.check(snapshot, source);
            assertArrayEquals(source, snapshot);
            assertArrayEquals(checked, LocalGlb.check(checked, source));
        }
    }

    /**
     * Preserve one opaque finish, a new extremum and a unit normal after validation.
     * @throws IOException on an unexpected rejection
     */
    @Test
    void finishAndShape() throws IOException {
        var description = Game.JSON.readTree(json(gear));
        var appearance = description.at("/materials/0/pbrMetallicRoughness");
        var first = description.at("/accessors/0");
        var normal = description.at("/bufferViews/1/byteOffset").intValue();
        String modified = json(gear).replace(appearance.toString(),
                """
                {"baseColorFactor":[0.125,0.5,1,1],"roughnessFactor":0.2,"metallicFactor":1}
                """).replace(first.path("max").toString(), "[0.25,0.26899999380111694,0.17599999904632568]");
        var candidate = replaceJson(gear, modified);
        payload(candidate).putFloat(0, .25f).position(normal).putFloat(0).putFloat(1).putFloat(0);
        var checked = LocalGlb.check(candidate, gear);
        assertEquals(payload(candidate), payload(checked));
        var result = Game.JSON.readTree(json(checked)).at("/materials/0/pbrMetallicRoughness");
        assertEquals(.125, result.at("/baseColorFactor/0").doubleValue());
        assertEquals(.2, result.path("roughnessFactor").doubleValue());
        assertEquals(1, result.path("metallicFactor").intValue());
        assertThrows(IOException.class, () -> LocalGlb.check(replaceJson(candidate, json(gear)), gear));
    }

    /**
     * Reject extra resources, changed mappings, duplicate keys and invalid numbers.
     */
    @Test
    void restrictedDocument() {
        String text = json(gear);
        for (String altered : new String[]{
                text.replace("\"buffers\":[{", "\"buffers\":[{\"uri\":\"file:///secret\","),
                text.replace("\"scene\":0", "\"images\":[{\"uri\":\"data:image/png;base64,AA==\"}],\"scene\":0"),
                text.replace("\"scene\":0", "\"extensionsUsed\":[\"unknown\"],\"scene\":0"),
                text.replace("\"scene\":0", "\"sc\\u0065ne\":1,\"scene\":0"),
                text.replace("\"scene\":0", "\"scene\":0.0"),
                text.replace("\"POSITION\":0,", "\"POSITION\":1,"),
                text.replace("greatsword_second", "missing"),
                text.replace("-0.1599999964237213", "-0.15"),
                text.replace("0.5028864741325378", "1.00000000000000001"),
                text.replace("0.5028864741325378", "-1e-500"),
                text.replace("0.5028864741325378", "1e-50"),
                text.replace("0.5028864741325378", "1e999999999"),
                text.replace("0.5028864741325378", "\"0.5\""),
                text.replace("0.06480326503515244,1]", "0.5,0.9]"),
                text.replace("0.47999998927116394", "-1"),
                text.replace("0.11999999731779099", "2"),
                text + "{}", "[".repeat(100) + text + "]".repeat(100)}) {
            var failure = assertThrows(IOException.class, () -> LocalGlb.check(replaceJson(gear, altered), gear));
            assertFalse(failure.getMessage().contains("secret"));
        }
    }

    /**
     * Alter a rig name, clip and each protected kind of binary data independently.
     * @throws IOException for missing approved inputs
     */
    @Test
    void bindingAndAnimation() throws IOException {
        var source = model("human/wardrobe");
        for (String name : new String[]{"MeadowHuman", "grip.R", "attack", "base_chest_tunic"}) {
            var candidate = replaceJson(source, json(source).replace(name, "unmapped"));
            assertThrows(IOException.class, () -> LocalGlb.check(candidate, source));
        }
        var doc = Game.JSON.readTree(json(source));
        for (String path : new String[]{"/meshes/0/primitives/0/attributes/JOINTS_0",
                "/meshes/0/primitives/0/attributes/WEIGHTS_0", "/meshes/0/primitives/0/indices",
                "/skins/0/inverseBindMatrices", "/animations/0/samplers/0/input", "/animations/0/samplers/0/output"}) {
            var candidate = source.clone();
            int accessor = doc.at(path).intValue();
            int view = doc.at("/accessors/" + accessor + "/bufferView").intValue();
            int offset = doc.at("/bufferViews/" + view + "/byteOffset").intValue();
            var data = payload(candidate);
            data.put(offset, (byte) (data.get(offset) ^ 1));
            assertThrows(IOException.class, () -> LocalGlb.check(candidate, source), path);
        }
    }

    /**
     * Reject changed geometry beyond the local envelope and invalid normals.
     * @throws IOException for missing approved inputs
     */
    @Test
    void vectors() throws IOException {
        var source = model("dragon/hatchling");
        int normal = Game.JSON.readTree(json(source)).at("/bufferViews/1/byteOffset").intValue();
        for (int offset : new int[]{0, normal}) {
            for (float value : new float[]{Float.NaN, Float.NEGATIVE_INFINITY, Float.MAX_VALUE, 5}) {
                var candidate = source.clone();
                payload(candidate).putFloat(offset, value);
                assertThrows(IOException.class, () -> LocalGlb.check(candidate, source));
            }
        }
        var zero = source.clone();
        payload(zero).position(normal).put(new byte[12]);
        assertThrows(IOException.class, () -> LocalGlb.check(zero, source));
    }

    /**
     * Reject malformed headers, extra chunks, bad UTF-8 and excessive JSON.
     */
    @Test
    void framing() {
        int size = json(gear).length();
        for (int offset : new int[]{0, 4, 8, 12, 16, 20, 20 + size, 24 + size}) {
            var candidate = gear.clone();
            ByteBuffer.wrap(candidate).order(LITTLE_ENDIAN).putInt(offset, -1);
            assertThrows(IOException.class, () -> LocalGlb.check(candidate, gear));
        }
        var longer = Arrays.copyOf(gear, gear.length + 8);
        ByteBuffer.wrap(longer).order(LITTLE_ENDIAN).putInt(8, longer.length);
        for (var candidate : new byte[][]{longer, new byte[0], Arrays.copyOf(gear, gear.length - 4),
                replaceJson(gear, json(gear) + " ".repeat(512 * 1024))}) {
            assertThrows(IOException.class, () -> LocalGlb.check(candidate, gear));
        }
    }

    /**
     * Read one bundled export as a fresh snapshot.
     * @param id body directory and variant basename
     * @return original GLB bytes
     * @throws IOException for a resource failure
     */
    private static byte[] model(String id) throws IOException {
        try (var input = LocalGlbTest.class.getResourceAsStream("/models/" + id + ".glb")) {
            assertNotNull(input);
            return input.readAllBytes();
        }
    }

    /**
     * Extract the padded JSON chunk.
     * @param bytes complete GLB
     * @return decoded description
     */
    public static String json(byte[] bytes) {
        return new String(bytes, 20, ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN).getInt(12), UTF_8);
    }

    /**
     * Expose a writable view relative to the binary chunk.
     * @param bytes complete GLB
     * @return binary payload
     */
    private static ByteBuffer payload(byte[] bytes) {
        var file = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN);
        return file.position(28 + file.getInt(12)).slice().order(LITTLE_ENDIAN);
    }

    /**
     * Reframe one modified document without disturbing the binary payload.
     * @param bytes original file
     * @param document replacement JSON
     * @return GLB with adjusted chunk offsets
     */
    public static byte[] replaceJson(byte[] bytes, String document) {
        byte[] text = document.getBytes(UTF_8);
        int size = (text.length + 3) & ~3;
        var binary = payload(bytes);
        var result = ByteBuffer.allocate(28 + size + binary.capacity()).order(LITTLE_ENDIAN);
        result.put(bytes, 0, 8).putInt(result.capacity()).putInt(size).put(bytes, 16, 4).put(text);
        while (result.position() % 4 != 0) result.put((byte) ' ');
        return result.putInt(binary.capacity()).putInt(0x004e4942).put(binary).array();
    }
}
