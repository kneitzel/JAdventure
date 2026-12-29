package org.jadv.protocol.message;

import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.model.ItemType;
import org.jadv.protocol.terrain.MapData;

/** First message of an accepted connection.
 * @param version protocol version
 * @param content shared content version
 * @param player assigned character
 * @param mapId terrain key
 * @param levelId selected level
 * @param title public level title
 * @param instanceId durable playthrough identity
 * @param map public geometry only
 * @param itemTypes type catalog
 */
public record Welcome(int version,
                      String content,
                      String player,
                      String mapId,
                      String levelId,
                      String title,
                      UUID instanceId,
                      MapData map,
                      Map<String,ItemType> itemTypes) {}
