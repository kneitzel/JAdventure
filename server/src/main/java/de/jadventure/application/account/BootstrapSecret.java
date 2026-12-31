package de.jadventure.application.account;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.EnumSet;
import java.util.List;

/**
 * Create and verify an administrator password file for account bootstrap.
 *
 * <p>Use a path in a private working directory. Creation requires a new file and establishes owner-only access before
 * writing the password. Reading requires an owner-only regular file, refuses symbolic links and limits input to 1024
 * bytes. {@link LocalAccounts} decides whether an initial password is needed. The file format and permission checks
 * belong here.</p>
 */
public final class BootstrapSecret {
    /** Verification is shared by the isolated launcher and normal account startup. */
    private BootstrapSecret() { }

    /**
     * Create a fresh file and make its access explicit before writing any secret.
     * @param path path in the caller's private working directory
     * @param secret actual initial password
     * @throws IOException if the file cannot be created or made private
     */
    public static void create(Path path, String secret) throws IOException {
        if (Files.getFileStore(path.getParent()).supportsFileAttributeView(PosixFileAttributeView.class)) {
            Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else {
            Files.createFile(path);
            var acl = Files.getFileAttributeView(path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
            if (acl == null) {
                throw new IOException("Administrator bootstrap requires owner permissions or an access list");
            }
            var owner = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.getOwner())
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
            acl.setAcl(List.of(owner));
        }
        requirePrivate(path);
        Files.writeString(path, secret + "\n", java.nio.file.StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * Read the bounded password after checking the exact regular file and its filesystem access.
     * @param path operator's private bootstrap file
     * @return initial password, with trailing whitespace removed
     * @throws IOException if the file is absent, untrusted or too large
     */
    public static String read(Path path) throws IOException {
        requirePrivate(path);
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = input.readNBytes(1025);
            if (data.length > 1024) {
                throw new IOException("Administrator bootstrap file is too large");
            }
            return new String(data, StandardCharsets.UTF_8).stripTrailing();
        }
    }

    /**
     * Accept POSIX owner-only permissions or an ACL whose only allowed principal is the owner.
     * @param path exact file, with links rejected
     * @throws IOException if the file is accessible to other principals or the provider cannot verify it
     */
    private static void requirePrivate(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Administrator bootstrap requires an owner-only regular file");
        }
        var posix = Files.getFileAttributeView(path, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (posix != null && posix.readAttributes().permissions().stream().allMatch(p -> p.name().startsWith("OWNER_"))) {
            return;
        }
        var acl = Files.getFileAttributeView(path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (posix == null && acl != null) {
            var owner = acl.getOwner();
            var entries = acl.getAcl();
            if (entries.stream().anyMatch(entry -> entry.type() == AclEntryType.ALLOW && entry.principal().equals(owner))
                    && entries.stream().filter(entry -> entry.type() == AclEntryType.ALLOW).allMatch(entry -> entry.principal().equals(owner))) {
                return;
            }
        }
        throw new IOException("Administrator bootstrap requires an owner-only regular file");
    }
}
