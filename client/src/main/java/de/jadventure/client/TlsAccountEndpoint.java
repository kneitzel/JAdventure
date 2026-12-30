package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.AccountWire;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/**
 * Connect the V2 desktop to an explicitly trusted private TLS account endpoint.
 *
 * <p>Each selected loopback address gets its own JSSE trust context with exactly the chosen
 * server leaf certificate. Each negotiation checks the selected certificate's validity.
 * JSSE checks protocol parameters and the endpoint name presented by the WebSocket URI.
 * This endpoint remains fixed throughout sign-in and automatic session recovery.
 * The operating system's trust store is untouched.</p>
 * @param host original selected local endpoint
 * @param port original TLS port
 * @param certificate selected server leaf certificate
 * @param context JSSE trust context scoped to the selected certificate
 */
record TlsAccountEndpoint(String host, int port, X509Certificate certificate, SSLContext context) {
    /**
     * Load the exact server leaf certificate supplied for one local endpoint.
     * @param host loopback server name or canonical IPv4 loopback address from the private profile
     * @param port private account TLS port
     * @param certificate path of one selected X.509 server leaf certificate
     * @return bound private endpoint with independent trust
     * @throws IOException if the certificate is unreadable, invalid or not a single leaf certificate
     * @throws IllegalArgumentException if the endpoint is outside the local profile
     */
    static TlsAccountEndpoint open(String host, int port, Path certificate) throws IOException {
        if (!"127.0.0.1".equals(host) && !"localhost".equals(host) || port < 1 || port > 65_535) {
            throw new IllegalArgumentException("Expected a valid private loopback TLS address");
        }
        try (var input = Files.newInputStream(certificate)) {
            var certificates = CertificateFactory.getInstance("X.509").generateCertificates(input);
            if (certificates.size() != 1 || !(certificates.iterator().next() instanceof X509Certificate leaf)
                    || leaf.getBasicConstraints() >= 0) {
                throw new IOException("Select exactly one local server leaf certificate");
            }
            leaf.checkValidity();
            var trust = KeyStore.getInstance(KeyStore.getDefaultType());
            trust.load(null, null);
            trust.setCertificateEntry("private-account", leaf);
            var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(trust);
            var context = SSLContext.getInstance("TLS");
            context.init(null, factory.getTrustManagers(), null);
            return new TlsAccountEndpoint(host, port, leaf, context);
        } catch (GeneralSecurityException invalid) {
            throw new IOException("Cannot use the selected local server certificate", invalid);
        }
    }

    /** @return exact WSS address for a new connection or a recovery negotiation */
    URI address() {
        return URI.create("wss://" + host + ":" + port + AccountWire.PATH);
    }

    /**
     * Configure the ordinary transport with this endpoint's scoped trust and HTTPS hostname check.
     * @param transport ordinary account client builder
     * @return the same configured builder
     * @throws IOException if the originally selected certificate is no longer valid
     */
    HttpClient.Builder configure(HttpClient.Builder transport) throws IOException {
        try {
            certificate.checkValidity();
        } catch (java.security.cert.CertificateException invalid) {
            throw new IOException("The selected local server certificate is no longer valid", invalid);
        }
        var parameters = new SSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        return transport.sslContext(context).sslParameters(parameters);
    }
}
