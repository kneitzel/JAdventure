package org.jadv.protocol.connection;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Use one explicitly selected local server certificate without changing system or JVM defaults. */
public final class LocalGameCertificate {
    private static final int MAX_BYTES=16_384;
    private final URI endpoint;
    private final HttpClient client;

    private LocalGameCertificate(URI origin,HttpClient client) {
        endpoint=origin.resolve("/account");
        this.client=client;
    }

    /** Load a public certificate for a single loopback WSS origin.
     * @param origin explicitly selected game address
     * @param file absolute path to the exported public certificate
     * @return scoped trust policy retaining HTTPS hostname verification
     * @throws IllegalArgumentException for an invalid address or certificate
     */
    public static LocalGameCertificate read(URI origin,Path file) {
        if (!"wss".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort()<1)
            throw new IllegalArgumentException("Lokales Zertifikat erfordert wss://127.0.0.1 mit Port.");
        if (!file.isAbsolute() || !Files.isRegularFile(file))
            throw new IllegalArgumentException("Absoluten Pfad zum lokalen Serverzertifikat angeben.");
        try (var input=Files.newInputStream(file)) {
            byte[] bytes=input.readNBytes(MAX_BYTES+1);
            if (bytes.length>MAX_BYTES) throw invalid();
            var certificates=CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(bytes));
            if (certificates.size()!=1 || !(certificates.iterator().next() instanceof X509Certificate certificate))
                throw invalid();
            certificate.checkValidity();
            var store=KeyStore.getInstance("PKCS12");
            store.load(null,null);
            store.setCertificateEntry("local-game",certificate);
            var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            var tls=SSLContext.getInstance("TLS");
            tls.init(null,trust.getTrustManagers(),null);
            return new LocalGameCertificate(origin,HttpClient.newBuilder().sslContext(tls)
                    .connectTimeout(Duration.ofSeconds(5)).build());
        } catch (IOException | GeneralSecurityException rejected) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Lokales Serverzertifikat prüfen.");
    }

    HttpClient client(URI origin) {
        return endpoint.equals(origin.resolve("/account"))?client:ClientTransport.CLIENT;
    }
}
