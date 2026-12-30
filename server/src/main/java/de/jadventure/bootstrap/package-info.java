/**
 * Quarkus lifecycle and configuration for world storage and clustered startup.
 *
 * <p>The bootstrap layer selects the configured store, opens the active authored world when requested, warms explicitly
 * assigned areas, and closes resources when the server stops.</p>
 */
package de.jadventure.bootstrap;
