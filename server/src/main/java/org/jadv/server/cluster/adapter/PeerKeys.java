package org.jadv.server.cluster.adapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.cluster.Placement;
import org.jadv.server.config.NodeSettings;

/** Separate PKCS12 identity and pinned leaf certificates for internal HTTPS. */
public final class PeerKeys implements ClusterNode.Network {
    /** Single local signing identity. */
    private final KeyManagerFactory keys;
    /** Each certificate identifies exactly one approved server. */
    private final Map<UUID,X509Certificate> peers=new HashMap<>();

    /** Read explicitly approved certificates without relying on the workstation trust store.
     * @param nodes fixed peers
     * @param env validated server environment
     * @throws IllegalStateException if keys or aliases differ from the deployment */
    public PeerKeys(NodeSettings nodes,Map<String,String> env) {
        try {
            var trusted=read(nodes.trust(),env.get("JADV_INTERNAL_TRUST_PASSWORD"));
            if (trusted.size()!=nodes.peers().size()) throw new GeneralSecurityException();
            for (var id:nodes.peers().keySet()) {
                var alias=id.toString();
                if (!trusted.isCertificateEntry(alias) ||
                        !(trusted.getCertificate(alias) instanceof X509Certificate cert)
                        || peers.containsValue(cert) || cert.getBasicConstraints()>=0) throw new GeneralSecurityException();
                cert.checkValidity();
                peers.put(id,cert);
            }
            var password=env.get("JADV_INTERNAL_KEY_PASSWORD");
            var identity=read(nodes.key(),password);
            var alias=nodes.self().id().toString();
            if (identity.size()!=1 || !identity.isKeyEntry(alias)
                    || !peers.get(nodes.self().id()).equals(identity.getCertificate(alias))) throw new GeneralSecurityException();
            keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(identity,password.toCharArray());
        } catch (GeneralSecurityException | IOException failure) {
            throw new IllegalStateException("Interne Serveridentitäten und Schlüssel prüfen.");
        }
    }

    /** Read one password-protected store.
     * @param path operator-selected file
     * @param password environment secret
     * @return loaded store
     * @throws GeneralSecurityException on invalid content
     * @throws IOException on missing file or wrong password */
    private static KeyStore read(Path path,String password) throws GeneralSecurityException,IOException {
        var store=KeyStore.getInstance("PKCS12");
        try (var in=Files.newInputStream(path)) { store.load(in,password.toCharArray()); }
        return store;
    }

    /** Restrict client trust to the requested peer before transmitting the command.
     * @param target exact recipient or null for the inbound server context
     * @return context restricted to approved certificates
     * @throws IOException if the identity is unknown or configuration fails */
    public SSLContext context(UUID target) throws IOException {
        try {
            if (target!=null && !peers.containsKey(target)) throw new GeneralSecurityException();
            var trust=KeyStore.getInstance("PKCS12");
            trust.load(null,null);
            for (var entry:peers.entrySet()) if (target==null || target.equals(entry.getKey()))
                trust.setCertificateEntry(entry.getKey().toString(),entry.getValue());
            var factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(trust);
            var context=SSLContext.getInstance("TLS");
            context.init(keys.getKeyManagers(),factory.getTrustManagers(),null);
            return context;
        } catch (GeneralSecurityException failure) { throw new IOException("Interne Vertrauensstellung prüfen."); }
    }

    /** Check the actual TLS leaf against the declared participant, including resumed connections.
     * @param id expected peer
     * @param session negotiated session
     * @throws IOException on missing or unexpected identity */
    public void verify(UUID id,javax.net.ssl.SSLSession session) throws IOException {
        var cert=peers.get(id);
        if (cert==null || !cert.equals(session.getPeerCertificates()[0])) throw new IOException("Unbekannte Gegenstelle.");
        try { cert.checkValidity(); }
        catch (GeneralSecurityException expired) { throw new IOException("Zertifikat ungültig."); }
    }

    @Override public Placement remote(NodeSettings.Node peer) {
        return PlacementServer.remote(peer,this);
    }

    @Override public ClusterNode.Channel channel(ClusterNode owner,NodeSettings nodes) {
        return new LiveFeed(owner,this,nodes);
    }

    @Override public void probe(NodeSettings.Node node) throws IOException {
        try (var tls=(javax.net.ssl.SSLSocket)context(node.id()).getSocketFactory().createSocket()) {
            tls.connect(new java.net.InetSocketAddress(node.internal().getHost(),node.internal().getPort()),1000);
            tls.setSoTimeout(2000);
            var parameters=tls.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(parameters);
            tls.startHandshake();
            verify(node.id(),tls.getSession());
        }
    }
}
