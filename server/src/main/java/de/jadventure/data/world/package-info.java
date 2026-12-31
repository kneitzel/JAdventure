/**
 * External storage adapters for world attributes, database profiles and durable cluster records.
 *
 * <p>Both storage adapters implement {@link de.jadventure.application.world.Store}. JSON reads local snapshot files and
 * the selected authored edition. JDBC stores the same attributes in a separately configured H2 or PostgreSQL database.
 * The application layer owns the game rules governing the saved state.</p>
 */
package de.jadventure.data.world;
