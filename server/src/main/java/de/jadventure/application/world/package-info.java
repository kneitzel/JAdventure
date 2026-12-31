/**
 * Server use cases for active visits, retained objects, and confirmed world actions.
 *
 * <p>{@link de.jadventure.application.world.WorldMaps} opens areas from offline definitions. {@link
 * de.jadventure.application.world.PlayerVisits} grants exact visit authority for movement, combat and other gameplay.
 * {@link de.jadventure.application.world.PersonalViews} gives each authorized visit its own projection. Object identity
 * and snapshot persistence are coordinated by {@link de.jadventure.application.world.ObjectManagement} and {@link
 * de.jadventure.application.world.Persistence}.</p>
 */
package de.jadventure.application.world;
