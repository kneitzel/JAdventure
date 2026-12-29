package org.jadv.client.render.asset;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static java.nio.ByteOrder.LITTLE_ENDIAN;

/** Validate local edits against one reviewed Blender export before invoking the engine. */
public final class LocalGlb {
    /** Maximum size in bytes, enforced before reading and before parsing. */
    public static final int LIMIT = 4 * 1024 * 1024;
    /** Little-endian glTF container signature. */
    private static final int MAGIC = 0x46546c67;
    /** First chunk, padded with spaces. */
    private static final int JSON = 0x4e4f534a;
    /** Final chunk, containing the one buffer. */
    private static final int BIN = 0x004e4942;
    /** Bound syntax independently of the size of the binary geometry. */
    private static final JsonMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32)
                            .maxTokenCount(100_000).maxNumberLength(64).maxNameLength(128)
                            .maxStringLength(512).build())
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    /** Private tree including all scene, rig and buffer descriptions. */
    private final JsonNode document;
    /** Private copy of the binary payload, starting at offset zero. */
    private final ByteBuffer binary;

    /**
     * Take ownership of a fresh tree and isolate the payload from both caller arrays.
     * @param document parsed metadata
     * @param payload file positioned at the start of its binary chunk
     */
    private LocalGlb(JsonNode document, ByteBuffer payload) {
        this.document = document;
        binary = ByteBuffer.allocate(payload.remaining()).order(LITTLE_ENDIAN);
        binary.put(payload).flip();
    }

    /**
     * Apply only checked changes to a private copy of the bundled model. The engine
     * never parses the original local JSON or follows any of its buffer references.
     * @param candidate complete local file
     * @param bundled approved export for the selected identifier
     * @return rebuilt GLB with the approved layout
     * @throws IOException if the local variant cannot be used
     */
    public static byte[] check(byte[] candidate, byte[] bundled) throws IOException {
        var local = read(candidate);
        var model = read(bundled);
        if (model.binary.capacity() != local.binary.capacity()) throw new IOException("GLB-Datenlänge geändert");
        if (!model.document.path("nodes").equals(local.document.path("nodes"))
                || !model.document.path("skins").equals(local.document.path("skins"))) {
            throw new IOException("Skelett oder Anker geändert");
        }
        model.materials(local.document.path("materials"));
        for (var mesh : model.document.path("meshes")) {
            for (var primitive : mesh.path("primitives")) {
                var attributes = primitive.path("attributes");
                model.vectors(local, attributes.path("POSITION").intValue(), true);
                model.vectors(local, attributes.path("NORMAL").intValue(), false);
            }
        }
        if (!model.document.equals(local.document)) throw new IOException("GLB-Struktur oder Verweise geändert");
        if (!model.binary.equals(local.binary)) throw new IOException("Indizes, Bindung oder Bewegung geändert");
        return model.encode();
    }

    /**
     * Accept exactly GLB 2.0 with one UTF-8 document and one binary chunk.
     * @param bytes complete snapshot
     * @return independently editable container
     * @throws IOException for malformed framing or JSON
     */
    private static LocalGlb read(byte[] bytes) throws IOException {
        var file = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN);
        if (bytes.length < 32 || bytes.length > LIMIT || bytes.length % 4 != 0
                || file.getInt() != MAGIC || file.getInt() != 2 || file.getInt() != bytes.length) {
            throw new IOException("Ungültiger GLB-Kopf");
        }
        int size = file.getInt();
        if (size <= 0 || size > 512 * 1024 || size % 4 != 0 || file.getInt() != JSON || size > file.remaining() - 8) {
            throw new IOException("Ungültiger GLB-JSON-Block");
        }
        var text = file.slice(file.position(), size);
        file.position(file.position() + size);
        int length = file.getInt();
        if (length <= 0 || file.getInt() != BIN || length != file.remaining()) {
            throw new IOException("Ungültiger GLB-Binärblock");
        }
        JsonNode tree;
        try {
            tree = MAPPER.readTree(StandardCharsets.UTF_8.newDecoder().decode(text).toString());
        } catch (IOException | RuntimeException invalid) {
            throw new IOException("Ungültiges GLB-JSON");
        }
        return new LocalGlb(tree, file);
    }

    /**
     * Transfer explicit opaque PBR factors only. All other fields must still match.
     * @param materials local array in reviewed order
     * @throws IOException for unavailable, transparent or out-of-range values
     */
    private void materials(JsonNode materials) throws IOException {
        var expected = document.path("materials");
        if (!materials.isArray() || materials.size() != expected.size()) throw new IOException("Materialliste geändert");
        for (int i = 0; i < expected.size(); i++) {
            var source = materials.path(i).path("pbrMetallicRoughness");
            var target = (ObjectNode) expected.path(i).path("pbrMetallicRoughness");
            var colour = source.path("baseColorFactor");
            if (!colour.isArray() || colour.size() != 4 || factor(colour.get(3)).compareTo(BigDecimal.ONE) != 0) {
                throw new IOException("Deckende Farbe erforderlich");
            }
            for (int channel = 0; channel < 3; channel++) factor(colour.get(channel));
            target.set("baseColorFactor", colour);
            for (String key : new String[]{"metallicFactor", "roughnessFactor"}) {
                factor(source.path(key));
                target.set(key, source.get(key));
            }
        }
    }

    /**
     * Check exact decimals before any conversion to the renderer's floats.
     * @param value one PBR channel
     * @return bounded value
     * @throws IOException if absent, outside the unit interval or unsafe to convert
     */
    private static BigDecimal factor(JsonNode value) throws IOException {
        var number = decimal(value);
        if (number.signum() < 0 || number.compareTo(BigDecimal.ONE) > 0) throw new IOException("Ungültiger Materialwert");
        return number;
    }

    /**
     * Exclude coercions, excessive exponents and values lost on conversion to float.
     * @param value local factor or position bound
     * @return exact decimal
     * @throws IOException for a value outside the supported numeric range
     */
    private static BigDecimal decimal(JsonNode value) throws IOException {
        if (!value.isNumber()) throw new IOException("Zahlenwert fehlt");
        var number = value.decimalValue();
        if (number.scale() > 64 || number.scale() < -64 || !Float.isFinite(number.floatValue())
                || number.signum() != 0 && number.floatValue() == 0) {
            throw new IOException("Ungültiger GLB-Zahlenwert");
        }
        return number;
    }

    /**
     * Use only trusted offsets. Each reviewed accessor occupies one tightly packed
     * float32 view. Keep positions close to their originals and normals unit length.
     * @param local untrusted snapshot with the same binary size
     * @param index approved accessor number
     * @param position true for positions, false for normals
     * @throws IOException on invalid geometry or inconsistent bounds
     */
    private void vectors(LocalGlb local, int index, boolean position) throws IOException {
        var accessor = (ObjectNode) document.path("accessors").get(index);
        var view = document.path("bufferViews").get(accessor.path("bufferView").intValue());
        int offset = view.path("byteOffset").intValue();
        int end = offset + view.path("byteLength").intValue();
        float[] min = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] max = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        while (offset < end) {
            double squared = 0;
            for (int axis = 0; axis < 3; axis++, offset += Float.BYTES) {
                float value = local.binary.getFloat(offset);
                if (!Float.isFinite(value)) throw new IOException("Ungültiger Vektor");
                if (position) {
                    if (Math.abs((double) value - binary.getFloat(offset)) > .5) {
                        throw new IOException("Punkt um mehr als 0,5 m verschoben");
                    }
                    min[axis] = Math.min(min[axis], value);
                    max[axis] = Math.max(max[axis], value);
                } else {
                    squared += (double) value * value;
                }
                binary.putFloat(offset, value);
            }
            if (!position && Math.abs(Math.sqrt(squared) - 1) > .0001) {
                throw new IOException("Normale hat falsche Länge");
            }
        }
        if (position) {
            var source = local.document.path("accessors").path(index);
            accessor.set("min", bounds(source.path("min"), min));
            accessor.set("max", bounds(source.path("max"), max));
        }
    }

    /**
     * Verify declared extrema at the precision of the exported vertex data.
     * @param values local accessor bounds
     * @param actual measured values in metres
     * @return verified three-component array
     * @throws IOException for absent or inaccurate bounds
     */
    private static JsonNode bounds(JsonNode values, float[] actual) throws IOException {
        if (!values.isArray() || values.size() != 3) throw new IOException("Modellgrenzen fehlen");
        for (int axis = 0; axis < 3; axis++) {
            if (decimal(values.get(axis)).floatValue() != actual[axis]) {
                throw new IOException("Modellgrenzen stimmen nicht");
            }
        }
        return values;
    }

    /**
     * Serialize the accepted changes in the trusted document's field order.
     * @return GLB 2.0 with aligned chunks
     * @throws IOException on serialization failure
     */
    private byte[] encode() throws IOException {
        byte[] text = MAPPER.writeValueAsBytes(document);
        int padded = (text.length + 3) & ~3;
        var file = ByteBuffer.allocate(28 + padded + binary.capacity()).order(LITTLE_ENDIAN);
        file.putInt(MAGIC).putInt(2).putInt(file.capacity()).putInt(padded).putInt(JSON).put(text);
        while (file.position() % 4 != 0) file.put((byte) ' ');
        file.putInt(binary.capacity()).putInt(BIN).put(binary);
        return file.array();
    }
}
