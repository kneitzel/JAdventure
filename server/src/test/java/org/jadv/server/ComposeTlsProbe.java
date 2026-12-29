package org.jadv.server;

import java.nio.file.Path;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.connection.LocalGameCertificate;

/** Verifies the actual game client handshake against an explicitly enrolled local Compose certificate. */
public final class ComposeTlsProbe {
    /** Entry point only. */
    private ComposeTlsProbe() {}

    /**
     * @param arguments WSS base address and the public certificate for this isolated profile
     * @throws Exception if the profile cannot be trusted or the normal account greeting fails
     */
    public static void main(String[] arguments) throws Exception {
        var address=AccountConnection.endpoint(arguments[0]);
        var profile=LocalGameCertificate.read(address,Path.of(arguments[1]));
        try (var session=new AccountConnection(address,false,profile)) {
            var answer=session.send("hello");
            if (!"ready".equals(answer.operation())) throw new IllegalStateException("The secure account service did not greet the client.");
        }
        System.out.println("COMPOSE_WSS account-client-hello=ready");
    }
}
