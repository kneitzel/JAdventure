/**
 * Shared account and gameplay messages used at the client and server boundary.
 *
 * <p>The schema defines the generated message types, wire numbers and field presence.
 * The handwritten helpers establish version negotiation and represent shared values
 * such as actor identifiers and equipment artwork. Use
 * {@link de.jadventure.facade.game.client.protocol.AccountWire} for account greetings
 * and {@link de.jadventure.facade.game.client.protocol.ViewWire} for shared view encoding.
 * The server owns the game rules and authorizes requests before applying them.</p>
 */
package de.jadventure.facade.game.client.protocol;
