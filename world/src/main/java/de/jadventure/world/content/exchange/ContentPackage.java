package de.jadventure.world.content.exchange;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.ContentSchema;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jadv.protocol.terrain.Texture;

import static de.jadventure.world.content.WorldProject.Definition;
import static de.jadventure.world.content.WorldProject.Kind;

/** Exchanges checked authoring definitions and explicitly approved local media in versioned directories. */
public final class ContentPackage {
    /** Selects how an importing author may interpret omitted definitions. */
    public enum Mode {
        /** Every definition in the source snapshot. Missing active entries may be proposed for removal. */
        FULL,
        /** Selected definitions and their dependencies. An omitted definition implies no change. */
        PARTIAL
    }

    /**
     * A data-only asset entry. The digest identifies its exact bytes and does not authenticate any rights.
     * @param path original project-relative runtime asset path
     * @param sha256 lowercase SHA-256 of the bytes
     * @param size exact byte count
     */
    public record Media(String path, String sha256, long size) {}

    /**
     * Checked source definitions and the identity of their package.
     * @param world stable world identifier
     * @param fingerprint checksum of the canonical manifest body
     * @param baseFingerprint fingerprint of the shared ancestor, or null when no ancestor is declared
     * @param mode whether the package represents a full or partial authoring snapshot
     * @param definitions immutable authoring entries, including World.json
     * @param media inspected runtime asset descriptors
     */
    public record Edition(UUID world, String fingerprint, String baseFingerprint, Mode mode,
                          List<Definition> definitions, List<Media> media) {
        /**
         * Retains immutable copies of the input lists.
         * @param world stable world identifier
         * @param fingerprint checksum of the canonical manifest body
         * @param baseFingerprint fingerprint of a shared ancestor, when supplied
         * @param mode coverage of the package
         * @param definitions checked authoring entries
         * @param media runtime asset descriptors
         */
        public Edition {
            definitions = List.copyOf(definitions);
            media = List.copyOf(media);
        }
    }

    /**
     * A checked edition and the exact manifest, definition and media bytes used to check it.
     * @param edition verified package contents and identity
     * @param files package-relative file paths and their exact contents
     */
    public record Snapshot(Edition edition, Map<String, byte[]> files) {
        /**
         * Takes ownership of independent copies of the byte arrays.
         * @param edition checked package identifier and definitions
         * @param files exact file data
         */
        public Snapshot {
            Objects.requireNonNull(edition);
            files = copyFiles(files);
        }

        /**
         * Returns independent copies suitable for storing or transferring.
         * @return all files indexed by their packaged paths
         */
        @Override
        public Map<String, byte[]> files() {
            return copyFiles(files);
        }
    }

    /**
     * @param files exact names of all inventoried regular files
     * @param directories enclosing directories expected on disk
     */
    private record Inventory(Set<String> files, Set<String> directories) {}

    /** Obtains exact bounded bytes from one source. */
    @FunctionalInterface
    private interface FileReader {
        /**
         * @param path package-relative file
         * @param limit maximum bytes
         * @return exact file contents
         * @throws IOException if the file is absent, invalid or too large
         */
        byte[] read(String path, int limit) throws IOException;
    }

    /**
     * Writes and optionally validates one staged package.
     * @param <T> result returned after publication
     */
    @FunctionalInterface
    public interface StageWriter<T> {
        /**
         * @param stage private output directory
         * @return result of preparing the stage
         * @throws IOException if preparation fails
         */
        T write(Path stage) throws IOException;
    }

    /**
     * Manifest metadata for one authored JSON file.
     * @param path original path from the world root
     * @param kind content type implied by that path
     * @param id stable definition identifier
     * @param revision authored revision
     * @param sha256 checksum of the exact bundled JSON file
     * @param size byte count of the bundled JSON file
     */
    private record Entry(String path, Kind kind, String id, long revision, String sha256, long size) {}

    /**
     * Directory inventory and the identity of the declared common ancestor.
     * @param format manifest format version
     * @param world stable world identifier
     * @param baseFingerprint shared ancestor fingerprint or null
     * @param mode scope of this inventory
     * @param definitions JSON file inventory
     * @param media runtime asset inventory
     * @param fingerprint checksum over the other manifest fields
     */
    private record Manifest(int format, String world, String baseFingerprint, Mode mode,
                            List<Entry> definitions, List<Media> media, String fingerprint) {}

    /** Exact name of the inventory file. All other files are listed there. */
    private static final String MANIFEST = "Manifest.json";
    /** Current on-disk manifest format. */
    private static final int FORMAT = 1;
    /** Maximum number of payload files in a package. */
    private static final int FILE_LIMIT = 4_096;
    /** Maximum number of directory entries traversed, including directories. */
    private static final int TREE_LIMIT = FILE_LIMIT * 4;
    /** Maximum bytes per definition or manifest, large enough for a chunk or multi-chunk map. */
    private static final int JSON_LIMIT = 4 * 1024 * 1024;
    /** Maximum bytes per individual media file. */
    private static final int MEDIA_LIMIT = 16 * 1024 * 1024;
    /** Maximum combined payload bytes. */
    private static final long PAYLOAD_LIMIT = 128L * 1024 * 1024;
    /** SHA-256 encoded in the package's canonical lowercase hexadecimal notation. */
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    /** Windows device names that must never appear as a portable package path segment. */
    private static final Pattern DEVICE = Pattern.compile("(?i)(?:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?:\\..*)?");
    /** Separates readable world JSON from the stricter record and key rules of the package envelope. */
    private static final JsonMapper PACKAGE_JSON = JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .enable(JsonNodeFeature.WRITE_PROPERTIES_SORTED)
            .build();

    /** Utility class. */
    private ContentPackage() {}

    /**
     * Writes a new package through a checked staging directory before making it available at the destination.
     * @param projectRoot directory containing World.json
     * @param destination new directory path in an existing parent directory
     * @param baseFingerprint shared ancestor fingerprint, or null for a package without a base
     * @param selection selected definition identities, or an empty set for the full authoring snapshot
     * @param approvedMedia independently reviewed checksum by exact project-relative runtime path
     * @return the same checked edition that can be read from the destination
     * @throws IOException if a project, asset, destination or resulting package is invalid
     */
    public static Edition export(Path projectRoot, Path destination, String baseFingerprint, Set<UUID> selection,
                                 Map<String, String> approvedMedia) throws IOException {
        if (baseFingerprint != null) requireDigest(baseFingerprint, "baseFingerprint");
        var root = projectRoot.toRealPath();
        var project = WorldProject.read(root);
        var graph = checked(project);
        var definitions = select(project, graph, selection);
        var media = mediaReferences(definitions, graph);
        require(definitions.size() + media.size() <= FILE_LIMIT, "too many package files");

        Path output = destination.toAbsolutePath().normalize();
        Path parent = output.getParent();
        require(parent != null && !output.startsWith(root) && !parent.toRealPath().startsWith(root),
                "package destination must be outside the authoring directory");
        return publish(output, stage -> {
            writeStage(root, stage, definitions, media, approvedMedia, baseFingerprint,
                    selection.isEmpty() ? Mode.FULL : Mode.PARTIAL);
            return read(stage);
        });
    }

    /**
     * Reads an inventory and checks its exact files, metadata, definition graph and asset references.
     * An independently supplied import approval can compare its expected media digests with the result.
     * @param directory package directory
     * @return verified contents and media inventory
     * @throws IOException if the package is malformed, unsafe to read or inconsistent
     */
    public static Edition read(Path directory) throws IOException {
        return readDirectory(directory, null, null);
    }

    /**
     * Reads a package for import and retains the same bytes used for each validation.
     * @param directory exported package directory
     * @param approvedMedia independently reviewed checksum by exact runtime path
     * @return checked package and its exact original bytes
     * @throws IOException if the package is inconsistent or an asset lacks approval for its exact bytes
     */
    public static Snapshot snapshot(Path directory, Map<String, String> approvedMedia) throws IOException {
        Objects.requireNonNull(approvedMedia);
        Map<String, byte[]> files = new HashMap<>();
        return new Snapshot(readDirectory(directory, files, approvedMedia), files);
    }

    /**
     * Restores and checks exact bytes already stored by the importer.
     * @param files inventory and all inventoried payload files
     * @return checked package and its exact original bytes
     * @throws IOException if stored files or their manifest disagree
     */
    public static Snapshot restore(Map<String, byte[]> files) throws IOException {
        require(files != null && files.size() <= FILE_LIMIT + 1, "invalid stored package file count");
        long total = 0;
        for (var entry : files.entrySet()) {
            checkPath(entry.getKey());
            byte[] bytes = entry.getValue();
            int limit = entry.getKey().startsWith("Assets/") ? MEDIA_LIMIT : JSON_LIMIT;
            require(bytes != null && bytes.length <= limit && (total += bytes.length) <= PAYLOAD_LIMIT + JSON_LIMIT,
                    entry.getKey() + ": invalid stored file byte count");
        }
        var copy = copyFiles(files);
        return new Snapshot(readFiles(copy), copy);
    }

    /**
     * Writes a stored snapshot unchanged, publishing the directory only after writing every file.
     * @param snapshot checked package and its original files
     * @param destination new directory path in an existing parent directory
     * @throws IOException if the edition disagrees with the files or the new directory cannot be published
     */
    public static void materialize(Snapshot snapshot, Path destination) throws IOException {
        var edition = readFiles(snapshot.files);
        require(edition.equals(snapshot.edition), "snapshot edition differs from its stored bytes");
        publish(destination.toAbsolutePath().normalize(), stage -> {
            for (var entry : snapshot.files.entrySet()) writeFile(stage, entry.getKey(), entry.getValue());
            return null;
        });
    }

    /**
     * @param directory source package directory
     * @param capture optional destination for the exact bytes that were read
     * @param approval optional additional approval check for every referenced asset
     * @return verified contents of the package
     * @throws IOException if the directory, inventory or data are invalid
     */
    private static Edition readDirectory(Path directory, Map<String, byte[]> capture, Map<String, String> approval)
            throws IOException {
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS), "package must be a regular directory");
        Path root = directory.toRealPath();
        byte[] descriptor = readBytes(root, MANIFEST, JSON_LIMIT);
        Manifest manifest = readManifest(descriptor);
        verifyDirectory(root, inventory(manifest));
        if (approval != null) {
            for (Media asset : manifest.media) {
                require(mediaApproved(identity(manifest.world,"world"),asset.path,asset.sha256,approval),
                        asset.path + ": import media approval does not match");
            }
        }
        if (capture != null) capture.put(MANIFEST, descriptor);
        return decode(manifest, (path, limit) -> {
            byte[] bytes = readBytes(root, path, limit);
            if (capture != null) capture.put(path, bytes);
            return bytes;
        });
    }

    /**
     * @param files an owned map containing immutable snapshots of the bytes
     * @return checked edition of the supplied files
     * @throws IOException if the data or manifest fail validation
     */
    private static Edition readFiles(Map<String, byte[]> files) throws IOException {
        byte[] descriptor = files.get(MANIFEST);
        require(descriptor != null && descriptor.length <= JSON_LIMIT, "missing or oversized package manifest");
        Manifest manifest = readManifest(descriptor);
        require(inventory(manifest).files.equals(files.keySet()), "stored files differ from package inventory");
        return decode(manifest, (path, limit) -> {
            byte[] bytes = files.get(path);
            require(bytes != null && bytes.length <= limit, path + ": missing or oversized stored file");
            return bytes;
        });
    }

    /**
     * @param bytes exact manifest file contents
     * @return verified manifest descriptor
     * @throws IOException if a manifest field or the fingerprint is malformed
     */
    private static Manifest readManifest(byte[] bytes) throws IOException {
        ObjectNode descriptor = readObject(bytes, MANIFEST);
        Manifest manifest = PACKAGE_JSON.treeToValue(descriptor, Manifest.class);
        require(manifest.format == FORMAT && manifest.mode != null, "unsupported package format or mode");
        if (manifest.baseFingerprint != null) requireDigest(manifest.baseFingerprint, "baseFingerprint");
        requireDigest(manifest.fingerprint, "fingerprint");
        require(manifest.fingerprint.equals(fingerprint(descriptor)), "package fingerprint does not match");
        require(manifest.definitions != null && !manifest.definitions.isEmpty() && manifest.media != null
                && manifest.definitions.size() + manifest.media.size() <= FILE_LIMIT, "invalid package file count");
        return manifest;
    }

    /**
     * @param manifest validated inventory and package metadata
     * @param source bounded exact bytes at each inventoried path
     * @return verified authoring contents and media inventory
     * @throws IOException if the manifest, bytes or definition graph disagree
     */
    private static Edition decode(Manifest manifest, FileReader source) throws IOException {
        UUID world = identity(manifest.world, "world");
        var definitions = new ArrayList<Definition>();
        for (Entry entry : manifest.definitions) {
            byte[] bytes = source.read(entry.path, JSON_LIMIT);
            verifyBytes(bytes, entry.path, entry.sha256, entry.size);
            require(entry.kind != null && entry.revision > 0, entry.path + ": invalid definition metadata");
            definitions.add(new Definition(entry.kind, identity(entry.id, entry.path), entry.revision,
                    entry.path, readObject(bytes, entry.path)));
        }
        var project = WorldProject.fromDefinitions(definitions);
        require(project.definitions().getFirst().id().equals(world), "package world does not match World.json");
        var references = mediaReferences(definitions, checked(project));
        require(references.keySet().equals(manifest.media.stream().map(Media::path)
                .collect(Collectors.toSet())), "media inventory differs from definition references");
        for (Media asset : manifest.media) {
            byte[] bytes = source.read(asset.path, MEDIA_LIMIT);
            verifyBytes(bytes, asset.path, asset.sha256, asset.size);
            checkMedia(world,asset.path,asset.sha256,references.get(asset.path),bytes);
        }
        return new Edition(world, manifest.fingerprint, manifest.baseFingerprint,
                manifest.mode, project.definitions(), manifest.media);
    }

    /**
     * @param files source package bytes
     * @return immutable map containing independent copies of each file
     */
    private static Map<String, byte[]> copyFiles(Map<String, byte[]> files) {
        Map<String, byte[]> copy = new HashMap<>();
        files.forEach((path, bytes) -> copy.put(path, bytes.clone()));
        return Map.copyOf(copy);
    }

    /**
     * @param output normalized absolute destination path
     * @param writer operation preparing one complete staged package
     * @param <T> stage result type
     * @return the result of the staged operation after successful publication
     * @throws IOException if preparation, output reservation or atomic move fails
     */
    public static <T> T publish(Path output, StageWriter<T> writer) throws IOException {
        Path parent = output.getParent();
        require(parent != null, "expected package destination within an existing parent directory");
        Path reservation = parent.resolve("." + output.getFileName() + ".package-lock");
        Files.createDirectory(reservation);
        try {
            require(!Files.exists(output, LinkOption.NOFOLLOW_LINKS), "package destination already exists");
            Path stage = Files.createTempDirectory(parent, ".world-package-");
            try {
                T result = writer.write(stage);
                require(!Files.exists(output, LinkOption.NOFOLLOW_LINKS), "package destination already exists");
                Files.move(stage, output, StandardCopyOption.ATOMIC_MOVE);
                return result;
            } finally {
                removeStage(stage);
            }
        } finally {
            Files.delete(reservation);
        }
    }

    /**
     * @param project structurally checked authoring definitions
     * @return checked graph
     * @throws IOException if a definition or reference is invalid
     */
    private static ContentGraph checked(WorldProject project) throws IOException {
        var graph = ContentGraph.check(project);
        require(graph.problems().isEmpty(), String.join("\n", graph.problems()));
        return graph;
    }

    /**
     * @param project checked source project
     * @param graph source definition dependencies
     * @param selection empty for full, otherwise the requested root definitions
     * @return selected definitions in stable path order, with World.json and all needed dependencies
     * @throws IOException if a requested identity is absent
     */
    private static List<Definition> select(WorldProject project, ContentGraph graph, Set<UUID> selection)
            throws IOException {
        var ordered = project.definitions().stream().sorted(Comparator.comparing(Definition::path)).toList();
        if (selection.isEmpty()) return ordered;
        var pending = new ArrayDeque<>(selection);
        pending.add(project.definitions().getFirst().id());
        var included = new HashSet<UUID>();
        while (!pending.isEmpty()) {
            UUID id = pending.removeFirst();
            require(project.definition(id).isPresent(), "unknown selected definition " + id);
            if (included.add(id)) pending.addAll(graph.directDependencies(id));
        }
        return ordered.stream().filter(definition -> included.contains(definition.id())).toList();
    }

    /**
     * @param definitions authored rows to exchange
     * @param graph same rows with their inherited fields resolved
     * @return referenced runtime paths, each with its declared model checksum or an empty string
     * @throws IOException if an inherited or local model's origin is absent or conflicting
     */
    public static Map<String, String> mediaReferences(List<Definition> definitions, ContentGraph graph) throws IOException {
        Map<String, String> paths = new TreeMap<>();
        for (Definition definition : definitions) {
            ObjectNode data = definition.data();
            Kind kind = definition.kind();
            if (kind == Kind.FEATURES) {
                kind = Kind.byPrefix(data.path("kind").asText());
                data = (ObjectNode) data.get("values");
            }
            collectAssets(paths, kind, data);
            ObjectNode effective = graph.effective(definition.id()).values();
            collectAssets(paths, kind, effective);
            if (definition.kind() == Kind.MODELS && effective.has("file")) {
                String file = effective.path("file").asText();
                String digest = effective.path("origin").path("sha256").asText();
                requireDigest(digest, definition.path() + " origin.sha256");
                String previous = paths.put(file, digest);
                require(previous == null || previous.isEmpty() || previous.equals(digest),
                        file + ": conflicting model origin checksums");
            }
        }
        for (String path : paths.keySet()) checkAssetPath(path);
        return paths;
    }

    /**
     * @param paths accumulated assets by authored path
     * @param kind schema describing the supplied fields
     * @param fields authored or effective fields
     */
    private static void collectAssets(Map<String, String> paths, Kind kind, ObjectNode fields) {
        ContentSchema.visit(kind.getDirectory(), fields, (field, value, schema) -> {
            if (schema.path("x-jadv-asset").asBoolean() && value.isTextual()) paths.putIfAbsent(value.asText(), "");
        });
    }

    /**
     * Reissues checked definitions with the exact archived assets they reference.
     * @param project mixed catalogue at the next activation boundary
     * @param baseFingerprint fingerprint of the preceding active edition
     * @param sources verified editions supplying the referenced media bytes
     * @return checked package suitable for durable storage
     * @throws IOException if a reference or archived asset cannot be verified
     */
    public static Snapshot compose(WorldProject project, String baseFingerprint, Snapshot... sources) throws IOException {
        return compose(project,baseFingerprint,null,sources);
    }

    /** @param project checked merged definitions @param baseFingerprint currently active edition
     * @param selected digests selected by the checked comparison, or null when sources must all agree
     * @param sources archives supplying the checked media bytes @return complete checked edition
     * @throws IOException if a selected file or digest is unavailable */
    public static Snapshot compose(WorldProject project,String baseFingerprint,Map<String,String> selected,
                                   Snapshot... sources) throws IOException {
        var definitions = project.definitions().stream().sorted(Comparator.comparing(Definition::path)).toList();
        var references = mediaReferences(definitions, checked(project));
        var approved = new HashMap<String, String>();
        var assets = new HashMap<String, byte[]>();
        for (Snapshot source : sources) {
            for (Media asset : source.edition.media) {
                if (!references.containsKey(asset.path)
                        || selected!=null && !asset.sha256.equals(selected.get(asset.path))) continue;
                String existing = approved.putIfAbsent(asset.path, asset.sha256);
                require(existing == null || existing.equals(asset.sha256), asset.path + ": archived media differ at the same path");
                assets.putIfAbsent(asset.path, source.files.get(asset.path));
            }
        }
        var files = new HashMap<String, byte[]>();
        writePackage(definitions, references, approved, baseFingerprint, Mode.FULL,
                (path, limit) -> assets.get(path), files::put);
        return new Snapshot(readFiles(files), files);
    }

    /** Receives one complete generated package file. */
    @FunctionalInterface
    private interface FileWriter {
        /**
         * @param path checked package path
         * @param data exact data to persist
         * @throws IOException if the file cannot be persisted
         */
        void write(String path, byte[] data) throws IOException;
    }

    /**
     * @param root original authoring directory
     * @param stage private output directory
     * @param definitions chosen entries in file order
     * @param references referenced media with any declared digest
     * @param approved independent approval by exact runtime path
     * @param baseFingerprint shared base edition when declared
     * @param mode whole or selected snapshot
     * @throws IOException if no complete verified package can be staged
     */
    private static void writeStage(Path root, Path stage, List<Definition> definitions, Map<String, String> references,
                                   Map<String, String> approved, String baseFingerprint, Mode mode) throws IOException {
        writePackage(definitions, references, approved, baseFingerprint, mode,
                (path, limit) -> readBytes(root, path, limit), (path, data) -> writeFile(stage, path, data));
    }

    /**
     * Encodes a canonical manifest and the files it covers.
     * @param definitions complete or selected definitions
     * @param references required assets and their declared digests
     * @param approved approved digest per path
     * @param baseFingerprint preceding edition, if present
     * @param mode package scope
     * @param source bounded media reader
     * @param destination output for verified files
     * @throws IOException on invalid data or failed storage
     */
    private static void writePackage(List<Definition> definitions, Map<String, String> references,
                                     Map<String, String> approved, String baseFingerprint, Mode mode,
                                     FileReader source, FileWriter destination) throws IOException {
        var entries = new ArrayList<Entry>();
        var media = new ArrayList<Media>();
        UUID world = null;
        long total = 0;
        for (Definition definition : definitions) {
            if (definition.kind() == Kind.WORLD) world = definition.id();
            checkPath(definition.path());
            ObjectNode data = definition.data();
            data.remove("$schema");
            byte[] bytes = (PACKAGE_JSON.writerWithDefaultPrettyPrinter().writeValueAsString(data) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
            require(bytes.length <= JSON_LIMIT && (total += bytes.length) <= PAYLOAD_LIMIT,
                    definition.path() + ": package size limit exceeded");
            destination.write(definition.path(), bytes);
            entries.add(new Entry(definition.path(), definition.kind(), definition.id().toString(),
                    definition.revision(), checksum(bytes), bytes.length));
        }
        for (var reference : references.entrySet()) {
            String path = reference.getKey();
            String expected = BundledAnimalMedia.expectedAsset(world,path,approved);
            requireDigest(expected, path + " approval");
            byte[] bytes = source.read(path, MEDIA_LIMIT);
            require(bytes != null && bytes.length > 0 && bytes.length <= MEDIA_LIMIT && (total += bytes.length) <= PAYLOAD_LIMIT, path + ": package size limit exceeded");
            verifyBytes(bytes, path, expected, bytes.length);
            checkMedia(world,path,expected,reference.getValue(),bytes);
            destination.write(path, bytes);
            media.add(new Media(path, expected, bytes.length));
        }
        require(world != null, "missing World.json");
        ObjectNode descriptor = PACKAGE_JSON.valueToTree(new Manifest(FORMAT, world.toString(), baseFingerprint,
                mode, entries, media, null));
        descriptor.put("fingerprint", fingerprint(descriptor));
        byte[] bytes = (PACKAGE_JSON.writerWithDefaultPrettyPrinter().writeValueAsString(descriptor) + "\n")
                .getBytes(StandardCharsets.UTF_8);
        require(bytes.length <= JSON_LIMIT, "manifest size limit exceeded");
        destination.write(MANIFEST, bytes);
    }

    /**
     * @param manifest declared inventory
     * @return canonical file and parent directory names expected in the package
     * @throws IOException if inventory sorting, paths or sizes do not match the format
     */
    private static Inventory inventory(Manifest manifest) throws IOException {
        var files = new HashSet<String>();
        var directories = new HashSet<String>();
        Map<String, String> aliases = new HashMap<>();
        register(MANIFEST, files, directories, aliases);
        long total = 0;
        String previous = "";
        for (Entry entry : manifest.definitions) {
            require(entry != null && entry.path != null && entry.path.compareTo(previous) > 0,
                    "definition inventory must have unique paths in order");
            previous = entry.path;
            require(entry.size > 0 && entry.size <= JSON_LIMIT && (total += entry.size) <= PAYLOAD_LIMIT,
                    entry.path + ": package size limit exceeded");
            register(entry.path, files, directories, aliases);
        }
        previous = "";
        for (Media asset : manifest.media) {
            require(asset != null && asset.path != null && asset.path.compareTo(previous) > 0,
                    "media inventory must have unique paths in order");
            previous = asset.path;
            require(asset.size > 0 && asset.size <= MEDIA_LIMIT && (total += asset.size) <= PAYLOAD_LIMIT,
                    asset.path + ": package size limit exceeded");
            checkAssetPath(asset.path);
            requireDigest(asset.sha256, asset.path);
            register(asset.path, files, directories, aliases);
        }
        return new Inventory(files, directories);
    }

    /**
     * @param root package directory
     * @param inventory expected path names
     * @throws IOException if any file or directory is missing, unlisted or unsafe
     */
    private static void verifyDirectory(Path root, Inventory inventory) throws IOException {
        var files = new HashSet<>(inventory.files);
        var directories = new HashSet<>(inventory.directories);
        try (var tree = Files.walk(root)) {
            var paths = tree.iterator();
            int count = 0;
            while (paths.hasNext()) {
                Path file = paths.next();
                if (file.equals(root)) continue;
                require(++count <= TREE_LIMIT, "package contains too many paths");
                String path = root.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
                require(Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS) && directories.remove(path)
                        || Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && files.remove(path),
                        path + ": unlisted entry, symbolic link or non-regular file");
            }
        } catch (java.io.UncheckedIOException failure) {
            throw failure.getCause();
        }
        require(files.isEmpty() && directories.isEmpty(), "missing package entries " + files);
    }

    /**
     * @param path declared canonical file path
     * @param files complete payload file inventory
     * @param parents expected enclosing directories
     * @param aliases normalized portable names already used
     * @throws IOException if any name is invalid or ambiguous on supported filesystems
     */
    private static void register(String path, Set<String> files, Set<String> parents, Map<String, String> aliases)
            throws IOException {
        checkPath(path);
        require(files.add(path) && !parents.contains(path), path + ": duplicate or conflicting path");
        String prefix = path;
        while (true) {
            String key = Normalizer.normalize(prefix, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
            String original = aliases.putIfAbsent(key, prefix);
            require(original == null || original.equals(prefix), prefix + ": conflicts with " + original);
            int separator = prefix.lastIndexOf('/');
            if (separator < 0) break;
            prefix = prefix.substring(0, separator);
            require(!files.contains(prefix), prefix + ": conflicts with a directory");
            parents.add(prefix);
        }
    }

    /**
     * @param object inventory fields, possibly including the declared fingerprint
     * @return checksum of its canonical JSON body
     * @throws IOException if the body cannot be encoded
     */
    private static String fingerprint(ObjectNode object) throws IOException {
        ObjectNode body = object.deepCopy();
        body.remove("fingerprint");
        return checksum(PACKAGE_JSON.writeValueAsBytes(body));
    }

    /**
     * @param bytes exact bytes already read and checked as part of this package
     * @param path path for diagnostics
     * @return parsed JSON object
     * @throws IOException if the data is not one JSON object encoded in UTF-8
     */
    private static ObjectNode readObject(byte[] bytes, String path) throws IOException {
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (WorldProject.JSON.readTree(json) instanceof ObjectNode data) return data;
        } catch (IOException problem) {
            throw new IOException(path + ": " + problem.getMessage(), problem);
        }
        throw new IOException(path + ": expected one JSON object");
    }

    /**
     * @param root canonical directory containing the file
     * @param name project-relative path
     * @param limit maximum file size in bytes
     * @return a bounded snapshot of the exact file bytes
     * @throws IOException if the path is unsafe or the file cannot be read within the limit
     */
    private static byte[] readBytes(Path root, String name, int limit) throws IOException {
        checkPath(name);
        Path file = root.resolve(name);
        require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && file.toRealPath().equals(file),
                name + ": expected a project-local regular file without symbolic links");
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(limit + 1);
            require(bytes.length <= limit, name + ": file size limit exceeded");
            return bytes;
        }
    }

    /**
     * @param root private staging directory
     * @param name checked relative name
     * @param bytes validated file data
     * @throws IOException if a file cannot be written
     */
    public static void writeFile(Path root, String name, byte[] bytes) throws IOException {
        Path file = root.resolve(name);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes, StandardOpenOption.CREATE_NEW);
    }

    /**
     * @param stage output created for this invocation
     * @throws IOException if a failed stage cannot be removed
     */
    private static void removeStage(Path stage) throws IOException {
        if (!Files.exists(stage, LinkOption.NOFOLLOW_LINKS)) return;
        try (var tree = Files.walk(stage)) {
            for (Path file : tree.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }

    /**
     * @param world package world identity
     * @param path relative media path
     * @param digest checked hash of bytes
     * @param declared model origin hash or empty when no model descriptor supplies one
     * @param bytes snapshot passed to the existing terrain image checker for PNG assets
     * @throws IOException if media does not match its declarations or if PNG data is invalid
     */
    public static void checkMedia(UUID world,String path,String digest,String declared,byte[] bytes) throws IOException {
        BundledAnimalMedia.verifyAsset(world,path,digest);
        require(declared.isEmpty() || declared.equals(digest), path + ": model origin checksum differs");
        String extension = path.toLowerCase(Locale.ROOT);
        if (extension.endsWith(".png")) {
            try {
                Texture.check(bytes);
            } catch (IllegalArgumentException problem) {
                throw new IOException(path + ": " + problem.getMessage(), problem);
            }
        } else if (extension.endsWith(".glb")) {
            checkModel(path, bytes);
        } else {
            throw new IOException(path + ": expected runtime PNG or GLB");
        }
    }

    /**
     * Confirms that the GLB is self-contained before treating it as one approved file.
     * @param path original project path
     * @param bytes validated media snapshot
     * @throws IOException if the framing is invalid or the model references other files
     */
    private static void checkModel(String path, byte[] bytes) throws IOException {
        var file = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        require(bytes.length >= 20 && bytes.length % 4 == 0 && file.getInt() == 0x46546c67
                && file.getInt() == 2 && file.getInt() == bytes.length, path + ": invalid GLB header");
        int length = file.getInt();
        require(file.getInt() == 0x4e4f534a && length > 0 && length % 4 == 0 && length <= file.remaining(),
                path + ": invalid GLB JSON chunk");
        byte[] json = new byte[length];
        file.get(json);
        var document = readObject(json, path);
        require(document.path("asset").path("version").asText().equals("2.0") && document.findValues("uri").isEmpty(),
                path + ": expected a self-contained glTF 2.0 document");
        if (file.hasRemaining()) {
            require(file.remaining() >= 8, path + ": truncated GLB binary chunk");
            int binaryLength = file.getInt();
            require(file.getInt() == 0x004e4942 && binaryLength == file.remaining(),
                    path + ": invalid GLB binary chunk");
        }
    }

    /**
     * @param path authored runtime asset name
     * @throws IOException if the path names editable sources or lies outside Assets
     */
    private static void checkAssetPath(String path) throws IOException {
        checkPath(path);
        require(path.startsWith("Assets/") && !path.equalsIgnoreCase("Assets/Sources")
                && !path.toLowerCase(Locale.ROOT).startsWith("assets/sources/"),
                path + ": expected a runtime asset outside Assets/Sources");
    }

    /**
     * @param path the relative path used in the inventory
     * @throws IOException if the name is not safe to exchange on the supported filesystems
     */
    private static void checkPath(String path) throws IOException {
        require(path != null && path.length() <= 512, "invalid package path length");
        for (String part : path.split("/", -1)) {
            require(!part.isBlank() && !part.endsWith(".") && !part.endsWith(" ") && !DEVICE.matcher(part).matches()
                    && part.chars().noneMatch(character -> Character.isISOControl(character)
                    || "<>:\\\"\\\\|?*#".indexOf(character) >= 0), path + ": invalid relative package path");
        }
    }

    /**
     * @param value UUID string from the manifest
     * @param field field or path for diagnostics
     * @return parsed canonical identity
     * @throws IOException if the UUID is invalid or noncanonical
     */
    private static UUID identity(String value, String field) throws IOException {
        try {
            UUID id = UUID.fromString(value);
            require(id.toString().equals(value), field + ": expected a canonical UUID");
            return id;
        } catch (IllegalArgumentException | NullPointerException problem) {
            throw new IOException(field + ": expected a canonical UUID", problem);
        }
    }

    /**
     * Matches independently approved media and the exact assets already approved for the shipped world.
     * @param world package world identity
     * @param path authored media path
     * @param digest checked SHA-256 of the asset bytes
     * @param explicit operator-supplied approvals for other assets
     * @return whether this exact asset has approval
     * @throws IOException when built-in approval cannot be established
     */
    public static boolean mediaApproved(UUID world,String path,String digest,Map<String,String> explicit) throws IOException {
        return digest.equals(BundledAnimalMedia.expectedAsset(world,path,explicit));
    }

    /**
     * @param bytes exact definition or asset data
     * @param path relative path associated with that data
     * @param digest declared digest in canonical notation
     * @param size declared byte count
     * @throws IOException if the data has changed
     */
    private static void verifyBytes(byte[] bytes, String path, String digest, long size) throws IOException {
        requireDigest(digest, path);
        require(bytes.length == size && digest.equals(checksum(bytes)), path + ": package bytes differ");
    }

    /**
     * @param bytes input to the standard SHA-256 digest
     * @return lowercase hexadecimal digest
     */
    public static String checksum(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * @param value declared digest
     * @param field field or path for diagnostics
     * @throws IOException if the digest is absent or malformed
     */
    private static void requireDigest(String value, String field) throws IOException {
        require(value != null && DIGEST.matcher(value).matches(), field + ": expected a lowercase SHA-256");
    }

    /**
     * @param condition required package invariant
     * @param message diagnostic on failure
     * @throws IOException if the invariant does not hold
     */
    private static void require(boolean condition, String message) throws IOException {
        if (!condition) throw new IOException(message);
    }
}
