package org.jadv.server.recovery;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.message.Game;
import org.jadv.server.config.ServerSettings;

/** One offline generation, including the exact packaged code, implementation classes and built-in resources.
 * @param directory private directory exclusively controlled by the operator
 * @param generation unique set ID
 * @param captured UTC milliseconds at the start of the offline copy
 * @param index manifest without credential material */
public record RecoverySet(Path directory,UUID generation,long captured,Properties index) {
    /** Select a new directory without reusing a previous, possibly failed attempt.
     * @param destination new directory
     * @return unpublished empty set
     * @throws IOException on an occupied or inaccessible path */
    static RecoverySet create(Path destination) throws IOException {
        if (destination.getFileSystem().supportedFileAttributeViews().contains("posix"))
            Files.createDirectory(destination,java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                    java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")));
        else Files.createDirectory(destination);
        return new RecoverySet(destination,UUID.randomUUID(),System.currentTimeMillis(),new Properties());
    }

    /** Open only a previously completed set and validate the index before consuming its contents.
     * @param path trusted offline directory
     * @return manifest for subsequent full validation
     * @throws IOException on missing or inconsistent data
     * @throws IllegalArgumentException on unsupported manifest fields */
    public static RecoverySet open(Path path) throws IOException {
        var index=new Properties();
        var manifest=path.resolve("manifest.properties");
        var marker=path.resolve("COMPLETE");
        if (!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)
                || Files.size(marker)!=64 || !digest(manifest).equals(Files.readString(marker))) throw invalid();
        try (var input=Files.newInputStream(manifest)) { index.load(input); }
        var generation=UUID.fromString(index.getProperty("generation",""));
        long time=Long.parseLong(index.getProperty("captured",""));
        if (time<=0 || time>System.currentTimeMillis() || Long.parseLong(index.getProperty("duration",""))<0
                || Long.parseLong(index.getProperty("entries",""))!=index.stringPropertyNames().stream()
                        .filter(key->key.startsWith("state.")).count()
                || !"0".equals(index.getProperty("state.open"))) throw invalid();
        return new RecoverySet(path,generation,time,index);
    }

    /** Publish the completion marker last.
     * @param elapsed elapsed copy and validation time in milliseconds
     * @throws IOException when the durable marker cannot be created */
    void finish(long elapsed) throws IOException {
        index.setProperty("duration",Long.toString(elapsed));
        var file=directory.resolve("manifest.properties");
        try (var out=Files.newOutputStream(file,StandardOpenOption.CREATE_NEW)) {
            index.store(out,"JAdventure offline");
        }
        Files.writeString(directory.resolve("COMPLETE"),digest(file),StandardOpenOption.CREATE_NEW);
    }

    /** Identify the exact examined manifest across restore and approval.
     * @return SHA-256 hex fingerprint
     * @throws IOException on missing manifest */
    String fingerprint() throws IOException { return digest(directory.resolve("manifest.properties")); }

    /** Check expected fields on read, or record them once during construction.
     * @param key stable manifest key
     * @param value independently measured value
     * @param write construction mode
     * @throws IOException on discrepancy */
    void field(String key,Object value,boolean write) throws IOException {
        if (write) index.setProperty(key,value.toString());
        else if (!value.toString().equals(index.getProperty(key))) throw invalid();
    }

    /** Keep exact package and database membership. All files come from fixed roles or the trusted installation.
     * @param settings current installation
     * @param stores unique physical files
     * @param roles role to canonical member name
     * @param write copy local code into the set and build the manifest
     * @throws IOException on any missing or changed member */
    void verify(ServerSettings settings,List<StoreCopy> stores,Map<String,String> roles,boolean write) throws IOException {
        field("state.installation",installation(settings),false);
        field("format",1,write);
        field("generation",generation,write);
        field("captured",captured,write);
        field("protocol",AccountPacket.VERSION,write);
        field("content",Game.CONTENT,write);
        field("stores",roles,write);
        field("settings",settings.recovery(),write);
        var launcher=Path.of(System.getProperty("java.class.path")).toAbsolutePath().normalize();
        if (!launcher.endsWith("quarkus-run.jar")) throw invalid();
        var installed=launcher.getParent();
        var saved=directory.resolve("runtime");
        if (saved.startsWith(installed)) throw invalid();
        var names=files(installed);
        if (!names.contains("quarkus-run.jar") || names.stream().noneMatch(n->n.startsWith("app/"))) throw invalid();
        field("implementation.files",names.size(),write);
        for (String name:names) {
            if (!(name.endsWith(".jar") || name.equals("quarkus-app-dependencies.txt") || name.equals("quarkus/quarkus-application.dat")))
                throw invalid();
            var source=installed.resolve(name);
            var copy=saved.resolve(name);
            String hash=digest(source);
            field("runtime."+name,hash,write);
            if (write) {
                Files.createDirectories(copy.getParent());
                Files.copy(source,copy);
            }
            if (!hash.equals(digest(copy))) throw invalid();
        }
        if (!files(saved).equals(names)) throw invalid();
        var expected=new java.util.HashSet<>(List.of("runtime"));
        if (!write && index.containsKey("duration")) expected.addAll(List.of("COMPLETE","manifest.properties"));
        for (var store:stores) {
            var member=store.member(directory);
            field("member."+store.role(),digest(member),write);
            expected.add(member.getFileName().toString());
        }
        try (var members=Files.list(directory)) {
            if (!expected.equals(members.map(path->path.getFileName().toString()).collect(java.util.stream.Collectors.toSet())))
                throw invalid();
        }
    }

    /** Enumerate the complete packaged runtime independently of the manifest.
     * @param root implementation directory
     * @return ordered slash-delimited relative names
     * @throws IOException on symbolic links or special files */
    private static List<String> files(Path root) throws IOException {
        var result=new java.util.ArrayList<String>();
        try (var paths=Files.walk(root)) {
            for (var path:paths.toList()) {
                if (Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw invalid();
                result.add(root.relativize(path).toString().replace(java.io.File.separatorChar,'/'));
            }
        }
        result.sort(String::compareTo);
        return result;
    }

    /** Bind the writer's actual installed artifacts and configuration to the checkpoint.
     * @param settings active process settings
     * @return fingerprint of non-secret settings, implementation and protocol */
    public static String installation(ServerSettings settings) {
        var hash=checksum();
        String key=AccountPacket.VERSION+" "+Game.CONTENT+" "+settings.recovery()+" "+PackageContents.VALUE;
        return HexFormat.of().formatHex(hash.digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    /** Snapshot the running package once, before the first admission in this process. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class PackageContents {
        /** In-process test classpaths cannot create a complete set. */
        static final String VALUE=installed();

        /** Fingerprint names and bytes independently from the later offline command.
         * @return startup digest or the explicit unpackaged test marker
         * @throws IllegalStateException on a damaged installation */
        private static String installed() {
            if (!System.getProperty("java.class.path").endsWith("quarkus-run.jar")) return "unpackaged";
            var root=Path.of(System.getProperty("java.class.path")).toAbsolutePath().normalize().getParent();
            try {
                var hash=checksum();
                for (String name:files(root)) {
                    hash.update(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    hash.update((byte)0);
                    hash.update(digest(root.resolve(name)).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                }
                return HexFormat.of().formatHex(hash.digest());
            } catch (IOException failure) { throw new IllegalStateException("Serverinstallation prüfen."); }
        }
    }

    /** Create a fresh streaming checksum.
     * @return SHA-256 accumulator */
    static MessageDigest checksum() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException missing) { throw new IllegalStateException(missing); }
    }

    /** Hash bytes from one nonempty, direct member.
     * @param file trusted path
     * @return SHA-256 in hexadecimal
     * @throws IOException on an empty, unsafe or unavailable member */
    public static String digest(Path file) throws IOException {
        if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)==0) throw invalid();
        var checksum=checksum();
        try (var in=new java.security.DigestInputStream(Files.newInputStream(file),checksum)) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(checksum.digest());
    }

    /** Avoid exceptions containing credentials or personal data in operator output.
     * @return generic refusal */
    private static IOException invalid() { return new IOException("Sicherungssatz unvollständig oder abweichend."); }
}
