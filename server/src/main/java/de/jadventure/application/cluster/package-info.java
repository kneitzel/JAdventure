/**
 * Ports for durable area assignments, activation authority and the shared decision clock.
 *
 * <p>Game services access this boundary through the configured store. {@link
 * de.jadventure.application.cluster.ClusterAccess} distinguishes a recorded assignment from a process that has
 * activated the assignment and may advance its area.</p>
 */
package de.jadventure.application.cluster;
