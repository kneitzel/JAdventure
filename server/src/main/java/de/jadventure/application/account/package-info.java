/**
 * Account authority, password proof verification and the bridge from authenticated characters to live visits.
 *
 * <p>{@link de.jadventure.application.account.LocalAccounts} owns persistent identity and character ownership. The
 * browser and account protocol adapters use that register before issuing session-bound commands. {@link
 * de.jadventure.application.account.AccountWorld} coordinates authorized play with world services.</p>
 */
package de.jadventure.application.account;
