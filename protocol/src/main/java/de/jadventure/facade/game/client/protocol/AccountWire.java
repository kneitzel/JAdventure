package de.jadventure.facade.game.client.protocol;

/**
 * Define the version, size limits and greeting profiles shared by both account endpoints.
 *
 * <p>Use {@link #greeting(boolean)} for the ordinary account profile. Use
 * {@link #personalGreeting(boolean)} when the peer must support both sparse terrain
 * and object deltas together. {@link #matches(Greeting)} validates the negotiated
 * version and the required-feature mask. The personal profile opts in to both
 * features rather than accepting a degraded observation format.
 * Once negotiated, exchange generated transport messages within the frame size
 * appropriate to each direction. This class defines framing capabilities. Sign-in
 * and per-visit permissions are decided by the server.</p>
 */
public final class AccountWire {
    /** Dedicated loopback WebSocket path. */
    public static final String PATH = "/v2/account/stream";
    /** Shared schema's wire version. */
    public static final int VERSION = 3;
    /** Maximum byte count for one account command. */
    public static final int MAX_REQUEST_BYTES = 4096;
    /** Request correlation and permission generations supported by this local profile. */
    private static final int FEATURES = 1 | 4;

    /** Sparse terrain and object deltas form one optional personal-view feature pair. */
    private static final int PERSONAL = 16 | 32;
    /** Local header allowance for a complete generated observation. */
    public static final int MAX_FRAME_BYTES = 64 * 1024;

    /** This profile has no instance state. */
    private AccountWire() { }

    /**
     * Build the local profile's compatible greeting.
     * @param registrations whether the server currently accepts registrations
     * @return required and supported local capabilities
     */
    public static Greeting greeting(boolean registrations) {
        return Greeting.newBuilder().setMajor(VERSION).setRequiredFeatures(FEATURES).setSupportedFeatures(FEATURES)
                .setRegistrations(registrations).build();
    }

    /**
     * Request the two additional capabilities required by the personal-view client.
     * @param registrations whether the server currently accepts registrations
     * @return greeting that cannot fall back to the narrow view
     */
    public static Greeting personalGreeting(boolean registrations) {
        return greeting(registrations).toBuilder().setRequiredFeatures(FEATURES | PERSONAL)
                .setSupportedFeatures(FEATURES | PERSONAL).build();
    }

    /**
     * Check if the compatible peer explicitly requires the complete personal-view dialect.
     * @param greeting first negotiated message
     * @return whether the personal view capability pair is in force
     */
    public static boolean personal(Greeting greeting) {
        return matches(greeting) && greeting.getRequiredFeatures() == (FEATURES | PERSONAL);
    }

    /**
     * Check both peers can honor the local profile and no unavailable required feature was requested.
     * @param hello first received greeting
     * @return whether the peers can communicate under this local profile
     */
    public static boolean matches(Greeting hello) {
        int required = hello.getRequiredFeatures();
        return hello.getMajor() == VERSION && (required == FEATURES || required == (FEATURES | PERSONAL))
                && (hello.getSupportedFeatures() & required) == required;
    }
}
