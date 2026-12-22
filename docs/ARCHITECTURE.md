[![UK](images/uk.png) English](ARCHITECTURE.md) · [![DE](images/de.png) Deutsch](ARCHITECTURE_de.md) · [Guide index](README.md)

# Architecture and protocol

Use this reference to trace a click or implement a compatible client. [Rules](SPECIFICATION.md) describe what the players can rely on. [Implementation choices](ASSUMPTIONS.md) explain the local limits.

## Contents

1. [Runtime topology](#runtime-topology)
2. [Connection lifecycle](#connection-lifecycle)
3. [Client commands](#client-commands)
4. [Server messages](#server-messages)
5. [From click to ownership](#from-click-to-ownership)
6. [Save format](#save-format)
7. [Future scope](#future-scope)

## Runtime topology

```text
Robin  JavaFX → Link ── WS /play/Robin ─┐
                                        ├─ Quarkus JVM · Hub → Zone → SaveStore → drachenwiese.json
Mira   JavaFX → Link ── WS /play/Mira ──┘                       ├─ Player → Navigation
                                                              └─ Hatchling → Body
```

Both sockets are bidirectional. Only [Hub](../server/src/main/java/org/jadv/server/Hub.java) accepts connections. It binds a profile to a connection ID, checks input and calls [Zone](../world/src/main/java/de/jadventure/world/Zone.java) directly inside one JVM. No gateway, registry, gRPC, database or extra HTTP request is involved in a move. The two desktop processes share no memory. The shared protocol JAR supplies the default terrain, item rules and record types to both sides.

The hub synchronizes entry, input, departure, ticks and shutdown. A single scheduler requests a step every 50 ms. Without peers the step returns. Each active tick saves previous centres, advances the dragon first, then players in join order. Save operations run synchronously inside this boundary. A slow disk can delay both players. Network writes are asynchronous. A peer with an unfinished write skips an intermediate frame instead of building a backlog.

**Offline authoring.** [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) uses [WorldCatalog](../world/src/main/java/de/jadventure/world/WorldCatalog.java) from the same world JAR as the server. An editable `Source` retains every part, layout and anchor in schema 1. Resolving it validates all levels together. The editor publishes a complete JSON file by atomic replacement. The server independently loads that file at startup. No editor commands cross the WebSocket. The save schema and client messages stay unchanged.

**Reusable parts.** Each placement translates the part’s circles into shared visible and blocking terrain. Its local `items` become independent level sites keyed by `part/column/row/localID`. The loader checks each part and then the combined level, including blockers across seams and duplicate site IDs. A running instance owns its stock and timers. Editing a template cannot change a live session.

## Connection lifecycle

1. [Link](../client/src/main/java/org/jadv/client/Link.java) accepts a base URI without credentials, query, fragment or custom path. It permits `ws` on `127.0.0.1`, `localhost` and `[::1]`, or `wss` with normal JVM trust checks. The supplied server listens on IPv4 loopback only. Use `ws://127.0.0.1:8787`. Connection timeout is four seconds.
2. Open one WebSocket using the case-sensitive path `/play/Robin` or `/play/Mira`. An `Origin` header, unknown profile or concurrent login for that name causes rejection. There is no password, bearer token or TLS listener in the local setup. Browser clients sending Origin are refused. This check cannot prove identity.
3. On admission, read the welcome envelope, validate the entire catalog and map, then accept full frames. [Adventure](../client/src/main/java/org/jadv/client/Adventure.java) checks player, version `3`, content `jadventure-3` and item types against local values. It accepts a validated public map with a title and an instance UUID. A mismatch returns to the entry screen. Later frames with revision less than or equal to the last accepted one are ignored.
4. On leave, checkpoint positions and remove the actor. Reconnect with a new socket and reset the local revision and pending inputs. If the saved centre is occupied, the zone searches for a free position. A closed socket never grants control of a new session. The server sends automatic pings every 10 seconds.

## Client commands

Send one JSON object as a WebSocket text message. Use the complete [Command](../protocol/src/main/java/org/jadv/protocol/Command.java) shape below. `op` and `requestId` are strings. Generate a fresh ID matching `[A-Za-z0-9_-]{1,120}` for each new intent. `item` is an instance UUID in lowercase or null. Send finite numeric `x` and `y` in world units. Send zeroes when unused. The actor comes from the connection, never from a command field.

```json
{"op":"move","requestId":"m-1","item":null,"x":17.5,"y":18}
```

```json
{"op":"take","requestId":"t-2","item":"56b5c5d9-f20d-439b-b9a7-8d8f4903a4cf","x":0,"y":0}
```

```json
{"op":"equip","requestId":"e-3","item":"56b5c5d9-f20d-439b-b9a7-8d8f4903a4cf","x":0,"y":0}
```

| `op` | Required value | Effect |
| --- | --- | --- |
| `move` | `x`, `y` | Replace travel or pickup. A terrain violation cancels travel and reports an unreachable target. |
| `walk`, `run` | — | Select gait. Without a target play a short preview unless gesturing. |
| `attack`, `block` | — | Start or restart a cosmetic gesture. Pause travel for 24 ticks. |
| `take` | `item` | Approach its server location and check ownership and reach at arrival. |
| `equip`, `unequip` | `item` | Require ownership and correct source location. Resolve all conflicting slots atomically. |

A connection accepts at most 40 valid input attempts in its one-second counting window. Quarkus caps incoming frames and messages at 4096 bytes each. [Link](../client/src/main/java/org/jadv/client/Link.java) assembles received text fragments up to 65536 Java characters. Use [server settings](../server/src/main/resources/application.properties) and [Game](../protocol/src/main/java/org/jadv/protocol/Game.java) as the authoritative configuration. Do not send Java objects, polymorphic type tags or multiple JSON values.

## Server messages

[Message](../protocol/src/main/java/org/jadv/protocol/Message.java) has three keys. Exactly one value is non-null. JSON object order and set order have no meaning. The following is a complete example of a rejection.

```json
{"welcome":null,"frame":null,"error":"Robin ist bereits angemeldet."}
```

| Value | Fields and interpretation |
| --- | --- |
| [Welcome](../protocol/src/main/java/org/jadv/protocol/Welcome.java) | `version` integer, `content`, `player`, `mapId`, `levelId` and `title` strings, `instanceId` UUID, `map` object, `itemTypes` object from type ID to [ItemType](../protocol/src/main/java/org/jadv/protocol/ItemType.java). Sent once. |
| [MapData](../protocol/src/main/java/org/jadv/protocol/MapData.java) | Integer `width` and `height`, `obstacles` array of visible [Obstacle](../protocol/src/main/java/org/jadv/protocol/Obstacle.java) circles, `rows` array of terrain strings. Empty for [the meadow](../protocol/src/main/resources/meadow.json). |
| [Frame](../protocol/src/main/java/org/jadv/protocol/Frame.java) | `revision` long, `actors` list, `ground` maps UUIDs to points, `types` maps visible and privately carried UUIDs to type IDs, `inventory` array of UUIDs, `gait`, `notice` and `replyId` strings. The last four fields starting with `inventory` are personal. |
| [Actor](../protocol/src/main/java/org/jadv/protocol/Actor.java) | `name`, numeric `x`, `y`, `heading` in degrees from −Y towards +X, `action`, `elapsed` in seconds, `equipped` array of IDs and `target` point or null. Targets are visible to observers too. |
| `error` | Human-readable German text. Application-level rejection requests close code 1008. Network and size errors may just close the socket. |

An actor in a frame might look like this. A greatsword appears once even though it occupies both hands.

```json
{"name":"Robin","x":17.5,"y":15.0,"heading":20.0,"action":"block","elapsed":0.25,"equipped":["a35e6501-dbc0-4f0f-a424-468de4594523"],"target":null}
```

The map’s point records contain numeric `x` and `y`. Obstacle records add a positive `radius` and a string `kind`. Each item type carries string `id`, `name`, `modelId` and a `slots` array of strings. Valid human actions are `idle`, `walk`, `run`, `attack` and `block`. For the dragon, `fly` and `fire` replace the last two. A missing target is JSON `null`. Initial notices and reply IDs are empty strings.

[Full welcome](examples/welcome.json) and [restored frame](examples/frame.json) show the same session. Robin wears both armour pieces and carries three items. Ground is empty. Mira is offline.

## From click to ownership

1. [Field](../client/src/main/java/org/jadv/client/Field.java) tests item labels and projected geometry before intersecting the ground. [Link](../client/src/main/java/org/jadv/client/Link.java) queues `take`. The hub validates it. The zone resolves the item’s location. A new travel command cancels an outstanding pickup.
2. [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java) finds an approach. On a tick within reach, the first valid claim writes the new owner and reply. A second claimant receives `Bereits aufgenommen`. Join order can settle simultaneous arrivals. No reservation is made at click time.
3. The next frame for Robin includes the shield in `inventory`. Mira sees it leave `ground`. After `equip`, both see it in Robin’s `equipped`. The old inventory disappears from Robin’s view in the same revision.
4. `replyId` and `notice` contain only the latest reply. They can be superseded before delivery. Repeating the request ID of a completed item operation for the same profile returns the recorded notice with current state. Reusing the ID for a different action can suppress it. Movement and gesture deduplication is transient. Do not assume an event log or guaranteed per-command acknowledgements.

Invalid JSON, an unknown operation or malformed item UUID, invalid request ID or excessive rate triggers rejection. A known item held by someone else yields `Gegenstand nicht verfügbar` on equip and the session continues. On write failure the previous ownership remains active and the owner sees `Speichern fehlgeschlagen`. Inspect [recovery](OPERATIONS.md#troubleshooting) before retrying.

## Save format

[SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java) writes the [LevelInstance](../world/src/main/java/de/jadventure/world/LevelInstance.java) record as UTF-8. Schema 3 uses `content` = `jadventure-3`. It adds `id` (instance UUID) and `level` (the entire [resolved definition](../world/src/main/java/de/jadventure/world/LevelDefinition.java), including collision geometry) to the fields in the **schema 2 migration example** below. Upgrading preserves items, owners, deadlines and replies and assigns the meadow and a new UUID. Only the server reads the save.

```json
{
  "schema": 2, "content": "drachenwiese-2", "revision": 143,
  "positions": {"Robin":{"x":10.5,"y":10.0},"Mira":{"x":19.3,"y":15.9}},
  "stock": {
    "spawns":{"box":{"typeId":"shield","position":{"x":9.3,"y":10},"respawnSeconds":300}},
    "pieces":{"56b5c5d9-f20d-439b-b9a7-8d8f4903a4cf":{
      "id":"56b5c5d9-f20d-439b-b9a7-8d8f4903a4cf","typeId":"shield",
      "position":null,"spawnId":null,"owner":"Robin","equipped":true}},
    "vacant":{"box":1797941110000}
  },
  "replies":{"Robin/t-2":"Schild aufgenommen","Robin/e-3":"Schild angelegt"}
}
```

Each active site has exactly one loose piece with its `spawnId` or one `vacant` entry. Zero means exhausted. Positive values are UTC epoch milliseconds. Unbound drops have a point and no site. Held pieces have an owner and no point or site. A take commits ownership, deadline and reply together. Before admission and on active ticks the server replaces each due entry with one new UUID at the configured point. A failed tick write retries after 20 steps.

The loader requires matching content and sites, both profiles on valid terrain, valid types, owners and exclusive slots. Revision orders frames. Save schema, content and wire version are independent. Schema 1 with `drachenwiese-1` upgrades with the original five sites. An old missing ownership entry becomes a ground piece. Previous replies and equipped state survive. Dragon and pending movement remain transient. See [recovery](OPERATIONS.md#save-and-recovery).

## Future scope

These are design constraints for the next stages. No corresponding network methods or permissions exist yet.

- **JADV-21**. Keep the existing connection for local travel. A remote transfer needs a reserved target, a durable handoff with one owner, one-use admission, reconnect and recovery after interruption. Remove the actor at departure. The travel animation can finish locally.
- **JADV-22**. Register capacity, version, reachability and active modules. Reserve capacity before placing a zone. For an empty zone distinguish sleep, relocation and permitted reset.
- **JADV-23**. Bind a stored run to a person or group. Restore loot and admission after unloading. Only a permitted reset ends the run.
- **JADV-24**. Version content, use stable IDs and validate rights and migrations before activation. Untrusted wizard code needs a separate restricted execution environment. A class loader alone offers no permission boundary. Current JSON overrides are local artwork only.

---

[Guide index](README.md) · [![UK](images/uk.png) English](ARCHITECTURE.md) · [![DE](images/de.png) Deutsch](ARCHITECTURE_de.md)
