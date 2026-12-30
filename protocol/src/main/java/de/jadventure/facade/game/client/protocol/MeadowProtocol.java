package de.jadventure.facade.game.client.protocol;

import java.util.List;

/**
 * Define the greeting and WebSocket entry contract for the small local demo.
 *
 * <p>The demo reuses the generated transport schema but applies its own path and
 * scoped profiles. Exchange {@link #greeting()} before requesting a listed
 * profile. The greeting reserves account registration and feature negotiation
 * for the separate {@link AccountWire} endpoint.</p>
 */
public final class MeadowProtocol {
    /** Dedicated loopback WebSocket path for local profiles. */
    public static final String PATH = "/local/meadow";
    /** Version carried by local account envelopes and greetings. */
    public static final int VERSION = 3;
    /** Allowed profile names in rendering order. */
    public static final List<String> PROFILES = List.of("Robin", "Mira");
    /** Maximum byte count for one demo command. */
    public static final int MAX_REQUEST_BYTES = 4096;

    /** Prevent instantiation. */
    private MeadowProtocol() {
    }

    /**
     * Recognize the scoped demo handshake without negotiating features of the full account protocol.
     * @param greeting first message body
     * @return whether the client or server uses the local dialect
     */
    public static boolean matches(Greeting greeting) {
        return greeting.getMajor() == VERSION && greeting.getRequiredFeatures() == 0
                && greeting.getSupportedFeatures() == 0 && !greeting.getRegistrations();
    }

    /** {@return greeting for this local demo without account features} */
    public static Greeting greeting() {
        return Greeting.newBuilder().setMajor(VERSION).build();
    }
}
