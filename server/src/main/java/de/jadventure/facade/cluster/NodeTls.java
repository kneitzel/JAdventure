package de.jadventure.facade.cluster;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Load operator-owned JSSE trust and identity for the private node protocol.
 *
 * <p>The peer name is the single node URI in the validated end-entity certificate. It must
 * match the expected node or private listener allowlist. Key material and file passwords
 * stay in JSSE and local configuration.</p>
 */
final class NodeTls {
    /** Canonical stable node name used by the database directory. */
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,62}");
    /** URI namespace for the node identity in the leaf certificate. */
    private static final String NODE_URI = "urn:jadventure:node:";
    /** X.509 subject alternative name tag for a URI. */
    private static final int URI = 6;
    /** Configuration names accepted from the local operator. */
    private static final Set<String> SETTINGS = Set.of(
            "bind", "port", "peers", "keyStore", "keyPasswordFile", "trustStore", "trustPasswordFile");

    /** Utility for prepared TLS settings and validated connections. */
    private NodeTls() { }

    /**
     * Load one complete private listener and connector profile.
     * @param file local properties file with paths relative to its directory
     * @return detached TLS material with validated names and private bind address
     * @throws IOException if a configured value or TLS input is unavailable or invalid
     */
    static Profile load(Path file) throws IOException {
        var settings = new Properties();
        try {
            try (var input = Files.newBufferedReader(file)) {
                settings.load(input);
            }
            if (!settings.stringPropertyNames().equals(SETTINGS)) {
                throw new IllegalArgumentException("Expected bind, port, peers and four local TLS paths");
            }
            var bind = new InetSocketAddress(privateAddress(settings.getProperty("bind")), port(settings.getProperty("port")));
            var peers = new HashSet<String>();
            for (String value : settings.getProperty("peers").split(",", -1)) {
                if (!peers.add(node(value.strip()))) {
                    throw new IllegalArgumentException("Duplicate private node name");
                }
            }

            var keys = KeyStore.getInstance("PKCS12");
            var manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            char[] keyPassword = password(path(file, settings, "keyPasswordFile"));
            String local;
            try {
                load(keys, path(file, settings, "keyStore"), keyPassword);
                local = localIdentity(keys);
                manager.init(keys, keyPassword);
            } finally {
                Arrays.fill(keyPassword, '\0');
            }
            if (peers.contains(local)) {
                throw new IllegalArgumentException("The private peer list contains the local node");
            }

            var trust = KeyStore.getInstance("PKCS12");
            char[] trustPassword = password(path(file, settings, "trustPasswordFile"));
            try {
                load(trust, path(file, settings, "trustStore"), trustPassword);
            } finally {
                Arrays.fill(trustPassword, '\0');
            }
            if (trust.size() == 0) {
                throw new IllegalArgumentException("Node trust store is empty");
            }
            var trusted = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trusted.init(trust);
            var context = SSLContext.getInstance("TLSv1.3");
            context.init(manager.getKeyManagers(), trusted.getTrustManagers(), null);
            return new Profile(bind, local, Set.copyOf(peers), context);
        } catch (GeneralSecurityException | IllegalArgumentException invalid) {
            throw new IOException("Invalid private node TLS configuration");
        }
    }

    /**
     * Verify the local private store carries one unambiguous node identity.
     * @param keys configured PKCS12 private identity store
     * @return canonical URI identity of its sole certificate-bearing key
     * @throws GeneralSecurityException if the private store or certificate data cannot be read
     */
    private static String localIdentity(KeyStore keys) throws GeneralSecurityException {
        var keyAliases = new ArrayList<String>();
        for (String alias : java.util.Collections.list(keys.aliases())) {
            if (keys.isKeyEntry(alias)) {
                keyAliases.add(alias);
            }
        }
        if (keyAliases.size() != 1 || !(keys.getCertificate(keyAliases.getFirst()) instanceof X509Certificate certificate)) {
            throw new IllegalArgumentException("Expected exactly one node identity key");
        }
        return identity(certificate);
    }

    /**
     * Validate the name from an already authenticated TLS connection.
     * @param socket socket whose mutual TLS handshake succeeded
     * @return stable node named by the validated peer leaf
     * @throws IOException if the session has no authorized node identity
     */
    static String peer(SSLSocket socket) throws IOException {
        var certificates = socket.getSession().getPeerCertificates();
        if (certificates.length == 0 || !(certificates[0] instanceof X509Certificate leaf)) {
            throw new IOException("Private node identity unavailable");
        }
        try {
            return identity(leaf);
        } catch (GeneralSecurityException | IllegalArgumentException invalid) {
            throw new IOException("Private node identity unavailable");
        }
    }

    /**
     * Extract the sole node URI and reject missing or ambiguous identity declarations.
     * @param certificate validated end-entity certificate
     * @return canonical stable node name
     * @throws GeneralSecurityException if the certificate data cannot be read
     * @throws IllegalArgumentException if the node URI is missing, ambiguous or malformed
     */
    private static String identity(X509Certificate certificate) throws GeneralSecurityException {
        var names = certificate.getSubjectAlternativeNames();
        var found = new ArrayList<String>();
        if (names != null) {
            for (List<?> name : names) {
                if (name.size() >= 2 && Integer.valueOf(URI).equals(name.getFirst())
                        && name.get(1) instanceof String uri && uri.startsWith(NODE_URI)) {
                    found.add(node(uri.substring(NODE_URI.length())));
                }
            }
        }
        if (found.size() != 1) {
            throw new IllegalArgumentException("Expected one private node certificate URI");
        }
        return found.getFirst();
    }

    /**
     * Validate a stable node name from local configuration or the TLS certificate.
     * @param value exact node name
     * @return canonical stable name
     */
    static String node(String value) {
        if (!NAME.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid private node name");
        }
        return value;
    }

    /**
     * Require an explicit private network interface or loopback, without DNS resolution.
     * @param value configured target or bind address
     * @return private literal IP address
     */
    static InetAddress privateAddress(String value) {
        var address = InetAddress.ofLiteral(value);
        boolean uniqueLocal = address instanceof Inet6Address && (address.getAddress()[0] & 0xfe) == 0xfc;
        if (!(address.isLoopbackAddress() || address.isSiteLocalAddress() || uniqueLocal)
                || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            throw new IllegalArgumentException("Use an explicit private or loopback address");
        }
        return address;
    }

    /**
     * Require an explicitly assigned private listener port.
     * @param number configured decimal port
     * @return port in the valid TCP range
     */
    static int port(String number) {
        int value = Integer.parseInt(number);
        if (value < 1 || value > 65_535) {
            throw new IllegalArgumentException("Invalid private node port");
        }
        return value;
    }

    /**
     * Resolve one configured file without logging its contents.
     * @param config original properties file
     * @param properties local input
     * @param name exact setting
     * @return normalized local path
     */
    private static Path path(Path config, Properties properties, String name) {
        return config.toAbsolutePath().resolveSibling(properties.getProperty(name)).normalize();
    }

    /**
     * Read a local store passphrase for one JSSE initialization.
     * @param path operator's local passphrase file
     * @return transient characters to be cleared by the caller
     * @throws IOException if the file is unreadable or does not contain one bounded nonempty line
     */
    private static char[] password(Path path) throws IOException {
        if (Files.size(path) > 4_096) {
            throw new IOException("Invalid private node password file");
        }
        try (var reader = Files.newBufferedReader(path)) {
            String password = reader.readLine();
            if (password == null || password.isEmpty() || reader.readLine() != null) {
                throw new IOException("Invalid private node password file");
            }
            return password.toCharArray();
        }
    }

    /**
     * Load operator-supplied PKCS12 material into the chosen key or trust store.
     * @param store selected local key or trust store
     * @param file configured local store path
     * @param password transient store password
     * @throws IOException if the local store cannot be read
     * @throws GeneralSecurityException if its certificates cannot be initialized
     */
    private static void load(KeyStore store, Path file, char[] password) throws IOException, GeneralSecurityException {
        try (var input = Files.newInputStream(file)) {
            store.load(input, password);
        }
    }

    /**
     * Startup-scoped settings shared by the private listener and the corresponding connector.
     * @param bind private listener address
     * @param local stable certificate identity
     * @param peers permitted remote stable node names
     * @param context JSSE holding initialized key and trust managers
     */
    record Profile(InetSocketAddress bind, String local, Set<String> peers, SSLContext context) { }
}
