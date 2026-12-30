package de.jadventure.application.world.authoring;

import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;

import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Read and write manifest-based world folders as complete offline packages.
 *
 * <p>Read from a selected local root and verify the referenced definitions and media before constructing a checked
 * catalog. Publication stages the manifest and all its files before moving the complete package to an unoccupied
 * destination. The source remains available and the active edition remains a separate decision owned by {@link
 * WorldPublication}.</p>
 */
final class WorldFolder {
    /** Single manifest for one offline definition set. */
    private static final String MANIFEST = "World.json";
    /** Directory of original V2 definition documents. */
    private static final String DEFINITIONS = "definitions";
    /** Directory of opaque media with manifest evidence. */
    private static final String MEDIA = "media";
    /** Stable sibling file whose operating-system lock coordinates Windows publishers. */
    private static final String WINDOWS_PUBLICATION_LOCK = ".jadventure-world.lock";
    /** Format version of the manifest independent of map identity. */
    private static final int FORMAT = 1;
    /** Manifest header and the two resource inventories. */
    private static final Set<String> WORLD_FIELDS = Set.of("format", "uuid", DEFINITIONS, MEDIA);
    /** Definition identity, attribution and required media metadata. */
    private static final Set<String> DEFINITION_FIELDS = Set.of("id", "uuid", "origin", "license", MEDIA);

    /** Prevent instantiation. */
    private WorldFolder() {
    }

    /**
     * Read a world directory or its manifest and validate its complete contents.
     * @param path input directory or exact manifest
     * @return the checked offline catalog
     * @throws IOException if a manifest, file or server definition is invalid
     */
    static WorldCatalog read(Path path) throws IOException {
        Path root = inputRoot(path);
        Path manifest = root.resolve(MANIFEST);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Missing world directory or manifest: " + manifest);
        }
        try {
            AttributeMap attributes = JsonAttributeStore.readAttributes(manifest);
            requireFields(attributes, WORLD_FIELDS);
            if (!BigInteger.valueOf(FORMAT).equals(attributes.require("format", BigInteger.class))) {
                throw new IllegalArgumentException("Unsupported world folder format");
            }
            var definitions = readDefinitions(root.resolve(DEFINITIONS), attributes.requireList(DEFINITIONS, AttributeMap.class));
            var media = readMedia(root.resolve(MEDIA), attributes.requireList(MEDIA, AttributeMap.class));
            return new WorldCatalog(WorldAddress.uuid(attributes.require("uuid", String.class)), definitions, media);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid " + manifest + ": " + invalid.getMessage(), invalid);
        }
    }

    /**
     * Resolve the underlying directory of a world or its manifest.
     * @param path input directory or manifest
     * @return existing canonical input root
     * @throws IOException if the input root does not exist
     */
    static Path inputRoot(Path path) throws IOException {
        Path root = path.toAbsolutePath();
        if (root.getFileName() != null && MANIFEST.equals(root.getFileName().toString())
                && !Files.isDirectory(root)) {
            root = root.getParent();
        }
        return root.toRealPath();
    }

    /**
     * Load declared V2 definitions from their canonical paths.
     * @param directory exact definition inventory directory
     * @param entries manifest definitions
     * @return definition metadata and their decoded attributes
     * @throws IOException if an entry or its inventory is invalid
     */
    private static List<WorldDefinition> readDefinitions(Path directory, List<AttributeMap> entries) throws IOException {
        var result = new ArrayList<WorldDefinition>();
        var expected = new HashSet<String>();
        requireDirectory(directory);
        for (AttributeMap entry : entries) {
            requireFields(entry, DEFINITION_FIELDS);
            var address = new WorldAddress(entry.require("id", String.class));
            if (!expected.add(address.filename())) {
                throw new IOException("Duplicate definition ID: " + address.value());
            }
            AttributeMap definition = readDefinition(directory, address);
            result.add(new WorldDefinition(address, WorldAddress.uuid(entry.require("uuid", String.class)),
                    entry.require("origin", String.class), entry.require("license", String.class),
                    entry.requireList(MEDIA, String.class), definition));
        }
        checkInventory(directory, expected);
        return result;
    }

    /**
     * Decode the exact file for the authoring address.
     * @param directory directory of definition files
     * @param address expected definition ID
     * @return V2 attributes of the declared definition
     * @throws IOException if the file is absent, invalid or is not a regular file
     */
    private static AttributeMap readDefinition(Path directory, WorldAddress address) throws IOException {
        Path file = directory.resolve(address.filename());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Missing or invalid file for definition " + address.value() + ": " + file);
        }
        try {
            return JsonAttributeStore.readAttributes(file);
        } catch (IOException invalid) {
            throw new IOException("Cannot read definition " + address.value() + " from " + file, invalid);
        }
    }

    /**
     * Read and verify every declared media file.
     * @param directory exact media inventory directory
     * @param entries manifest media evidence
     * @return media with verified bytes
     * @throws IOException if a file or its inventory is invalid
     */
    private static List<WorldMedia> readMedia(Path directory, List<AttributeMap> entries) throws IOException {
        if (entries.isEmpty() && Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        requireDirectory(directory);
        var result = new ArrayList<WorldMedia>();
        var expected = new HashSet<String>();
        int remaining = WorldMedia.MAX_TOTAL_BYTES;
        for (AttributeMap entry : entries) {
            String name = WorldMedia.checkedName(entry.require("name", String.class));
            if (!expected.add(name)) {
                throw new IOException("Duplicate media name: " + name);
            }
            Path file = directory.resolve(name);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Missing or invalid media file: " + file);
            }
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                int allowance = Math.min(WorldMedia.MAX_FILE_BYTES, remaining);
                byte[] bytes = input.readNBytes(allowance + 1);
                if (bytes.length > allowance) {
                    if (remaining < WorldMedia.MAX_FILE_BYTES) {
                        throw new IOException("Total media exceeds 64 MiB at " + name);
                    }
                    throw new IOException("Media file exceeds 16 MiB: " + name);
                }
                result.add(new WorldMedia(entry, bytes));
                remaining -= bytes.length;
            }
        }
        checkInventory(directory, expected);
        return result;
    }

    /**
     * Check that an inventory path is a real directory.
     * @param directory expected directory
     * @throws IOException if the directory does not exist or is a symbolic link
     */
    private static void requireDirectory(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Missing or invalid world inventory directory: " + directory);
        }
    }

    /**
     * Reject undeclared or noncanonical content in the dedicated inventory directory.
     * @param directory inventory location
     * @param expected explicitly declared filenames
     * @throws IOException if an entry is not declared
     */
    private static void checkInventory(Path directory, Set<String> expected) throws IOException {
        try (var entries = Files.list(directory)) {
            var unexpected = entries.filter(path -> !expected.contains(path.getFileName().toString())).sorted().findFirst();
            if (unexpected.isPresent()) {
                throw new IOException("Undeclared world resource: " + unexpected.orElseThrow());
            }
        }
    }

    /**
     * Reject unsupported manifest data so exports cannot drop it silently.
     * @param attributes manifest or manifest entry
     * @param expected supported required fields
     * @throws IllegalArgumentException if fields are missing or unknown
     */
    private static void requireFields(AttributeMap attributes, Set<String> expected) {
        if (!attributes.values().keySet().equals(expected)) {
            throw new IllegalArgumentException("Expected manifest fields " + expected.stream().sorted().toList()
                    + ", found " + attributes.values().keySet().stream().sorted().toList());
        }
    }

    /**
     * Publish one validated catalog to a new directory in a single directory move.
     * @param catalog completed package with its exact media bytes
     * @param output unused destination whose parent is on the target filesystem
     * @param inputRoots real paths of all world folders used to produce the result
     * @throws IOException if the destination exists or staging or the atomic move fails
     */
    static void publish(WorldCatalog catalog, Path output, List<Path> inputRoots) throws IOException {
        Path absoluteOutput = output.toAbsolutePath();
        if (absoluteOutput.getParent() == null) {
            throw new IOException("World output needs an existing parent directory: " + output);
        }
        Path destination = absoluteOutput.getParent().toRealPath().resolve(absoluteOutput.getFileName()).normalize();
        if (inputRoots.stream().anyMatch(destination::startsWith)) {
            throw new IOException("World output must be outside every input folder: " + destination);
        }
        requireUnused(destination);
        Path staging = Files.createTempDirectory(destination.getParent(), ".jadventure-world-");
        BasicFileAttributes reservation = null;
        try {
            write(catalog, staging);
            if (File.separatorChar == '\\') {
                moveToUnoccupiedDestination(staging, destination);
            } else {
                Files.createDirectory(destination);
                reservation = Files.readAttributes(destination, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException failure) {
            if (reservation != null) {
                try {
                    deleteReservation(destination, reservation);
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            try {
                deleteStaging(staging);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /**
     * Atomically publish to an unoccupied destination on providers that cannot replace a directory.
     * The sibling file remains so every process locks the same file across successive publications.
     * @param staging complete staging tree on the destination filesystem, with all files closed
     * @param destination canonical unused output directory beside staging
     * @throws IOException if the destination is unavailable, the lock fails or the move cannot finish atomically
     */
    static synchronized void moveToUnoccupiedDestination(Path staging, Path destination) throws IOException {
        Path coordination = destination.resolveSibling(WINDOWS_PUBLICATION_LOCK);
        if (destination.equals(coordination)) {
            throw new IOException("World output is reserved for publication coordination: " + destination);
        }
        try (var channel = FileChannel.open(coordination, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
             var lock = channel.lock()) {
            requireUnused(destination);
            Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE);
        }
    }

    /**
     * Require a name that the filesystem confirms is unused, including symbolic links at that name.
     * @param destination target output directory
     * @throws IOException if the target already exists or its absence cannot be verified
     */
    private static void requireUnused(Path destination) throws IOException {
        if (!Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("World output already exists or cannot be accessed: " + destination);
        }
    }

    /**
     * Remove an empty reservation created by this command if it still owns the same directory.
     * @param destination output directory reserved by this command
     * @param reservation attributes of the original empty directory
     * @throws IOException if the owned reservation cannot be removed
     */
    private static void deleteReservation(Path destination, BasicFileAttributes reservation) throws IOException {
        if (!Files.isDirectory(destination, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        var current = Files.readAttributes(destination, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (Objects.equals(current.fileKey(), reservation.fileKey())
                && current.creationTime().equals(reservation.creationTime())) {
            Files.delete(destination);
        }
    }

    /**
     * Assemble all declarations, original attributes and validated media in staging.
     * @param catalog completed world
     * @param staging unpublished output directory
     * @throws IOException if any part of the package cannot be written
     */
    private static void write(WorldCatalog catalog, Path staging) throws IOException {
        Path definitions = Files.createDirectory(staging.resolve(DEFINITIONS));
        Path media = Files.createDirectory(staging.resolve(MEDIA));
        for (WorldDefinition definition : catalog.definitions()) {
            JsonAttributeStore.writeAttributes(definitions.resolve(definition.address().filename()), definition.attributes());
        }
        for (WorldMedia resource : catalog.media()) {
            Files.write(media.resolve(resource.name()), resource.bytes());
        }
        var manifest = new LinkedHashMap<String, Object>();
        manifest.put("format", FORMAT);
        manifest.put("uuid", catalog.identity().toString());
        manifest.put(DEFINITIONS, catalog.definitions().stream().map(WorldDefinition::manifestEntry).toList());
        manifest.put(MEDIA, catalog.media().stream().map(WorldMedia::evidence).toList());
        JsonAttributeStore.writeAttributes(staging.resolve(MANIFEST), new AttributeMap(manifest));
    }

    /**
     * Remove an unpublished staging tree after a failed write or publication.
     * @param staging private output tree
     * @throws IOException if cleanup fails
     */
    private static void deleteStaging(Path staging) throws IOException {
        List<Path> paths;
        try (var entries = Files.walk(staging)) {
            paths = entries.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : paths) {
            Files.delete(path);
        }
    }
}
