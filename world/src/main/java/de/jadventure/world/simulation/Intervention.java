package de.jadventure.world.simulation;

import de.jadventure.world.inventory.ItemStock;
import org.jadv.protocol.terrain.Point;

/**
 * Validated write set for one direct intervention. The stock is not part of the audit payload.
 * @param action accepted command
 * @param key affected character, NPC, piece or site
 * @param before prior location or null for a new object
 * @param after new location or null for removal
 * @param previous previous type or empty
 * @param type replacement type or empty
 * @param next replacement stock only for inventory operations
 */
public record Intervention(String action,String key,Point before,Point after,String previous,String type,ItemStock next) {}
