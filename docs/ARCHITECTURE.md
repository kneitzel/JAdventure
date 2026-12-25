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
8. [Database storage](#database-storage)
9. [Account protocol](#account-protocol)

## Runtime topology

**JADV-75 · Visitor conditions.** Conditions uses a snapshot of role identities, typed properties, fixed draws, directional attitudes and UTC milliseconds. Resolve the highest active priority per ordered pair, otherwise NEUTRAL. For equal priority the first active attitude wins. HOSTILE_III through HOSTILE_I, NEUTRAL and FRIENDLY_I through FRIENDLY_III form the scale. The opposite direction never follows implicitly. Named rules bind an exact version. Unknown references, type errors and cycles fail closed. ERROR dominates ALL, ANY, NONE, NOT and AT_LEAST. Explicit suppression means absence. An omitted override inherits the property default.

**JADV-74 · Server events.** Only trusted deployment code may call GameEvents.approve. The level provides an exact Java class name, contract version, assignment ID, priority and parameter map. No reflective lookup. Resolve typed defaults before attach. ADD, CONFIGURE, OVERRIDE and DISABLE operate on assignment IDs. The server selects recipients, then exact signal subscriptions. Each decision grants requested areas together by descending priority and ascending assignment ID. Notify the loser of occupied areas. Timers target just one assignment and end with the actor. Direct responses retain origin and cause, with 16 levels and 256 successors per root. Timer callbacks retain origin and cause and count towards the same depth limit. All alarms retain the same 256-reaction budget as their origin, including sibling deliveries.

```text
Robin  JavaFX → Link ── WS /play/Robin ─┐
                                        ├─ Quarkus JVM · Hub → Zone → SaveStore → drachenwiese.json
Mira   JavaFX → Link ── WS /play/Mira ──┘                       ├─ Player → Navigation
                                                              └─ Hatchling → Body
```

In the local meadow both sockets are bidirectional. Only [Hub](../server/src/main/java/org/jadv/server/Hub.java) accepts connections. It binds a profile to a connection ID, checks input and calls [Zone](../world/src/main/java/de/jadventure/world/Zone.java) directly inside one JVM. No gateway, registry, gRPC, database or extra HTTP request is involved in a move. The two desktop processes share no memory. The shared protocol JAR supplies the default terrain, item rules and record types to both sides.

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
| [MapData](../protocol/src/main/java/org/jadv/protocol/MapData.java) | Integer `width` and `height`, `obstacles` array of visible [Obstacle](../protocol/src/main/java/org/jadv/protocol/Obstacle.java) circles, `rows` array of terrain strings. Empty for [the meadow](../server/src/main/resources/meadow.json). |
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

## Database storage

**JADV-72 · Inventory receipts.** Schema 14 adds item_receipt. The server derives the character from the session. It locks that character, compares the action, target UUID and expected private revision, then commits the old request key, result, UTC milliseconds, new revision, original equipment flags and stock together. On retry it checks the receipt first, even if the piece has since moved. A historical result never replaces the live view. A pre-existing key without a receipt remains spent. Character deletion cascades to both tables. Checkpoint skills, location and explored terrain in one transaction. Revoke a logged-out token even if combat delays removal.

**JADV-71 · Item migration.** Schema 13 splits the old JSON stock into item_state (global revision, spawns and UTC millisecond deadlines), binding (identity, template, edition, individual patch and revision) and item_location (hero UUID and equipment flag or ground coordinates in metres and optional site). SQL constraints protect exclusive placement. One transaction advances the expected global version and updates changed pieces only. Moving a piece preserves its overrides and advances its revision. Loading locks the header until reconstruction completes. Personal positions and map knowledge remain on the ten-second checkpoint and are flushed on exit and controlled shutdown.

**JADV-70 · Property editions.** Schema 12 stores groups, packs and templates in game_world.catalog. Each property_definition row belongs to one edition. The singleton catalog_head selects a validated snapshot. Publication writes the graph and advances the expected head in one transaction. A binding holds the UUID, edition, template, sparse JSON patch and optimistic revision. Only permanent changes can be persisted. At startup the account server checks the current release before opening the login listeners. These values remain server-side.

[Hub](../server/src/main/java/org/jadv/server/Hub.java) calls [Database](../server/src/main/java/org/jadv/server/Database.java) before opening the meadow. An explicit profile selects one JDBC store, independent of JSON. Test profile connections are declined. The JDK web listener renders Qute forms. GET opens the account page or registration. POST checks a browser form token and an HttpOnly SameSite cookie. HTTPS adds Secure. PostgreSQL serialises concurrent migration attempts with a transaction advisory lock.

Version 1 reserves `game_world` and creates `accounts.schema_history(version INTEGER PRIMARY KEY)` and `accounts.account`. Each account requires a UUID primary key, unique login (128 characters maximum) and password hash (512 maximum). Four required booleans track password change and active status (both default true), admin and wizard (both default false). A transaction commits only after its work returns. An SQL or unchecked failure rolls back the data writes. H2 can commit schema changes implicitly. An interrupted unrecorded account table creation blocks the next start until reviewed or restored.

The account service serialises initialisation and permission changes by locking version row 1 in the transaction. Only the successful creator writes to the terminal after commit. Password verifiers use PBKDF2-HMAC-SHA256 with 600,000 iterations and a fresh 32-byte salt. Only the private login, ID and status flags leave the repository.

Version 2 adds `accounts.policy`, a single row with registration enabled initially. The server serialises session transitions. A game offer refers to its exact predecessor for 30 seconds. Accepting replaces that session, declining preserves it. A disconnected game stops immediately. Resume rotates the credential. Logout or expiry releases control. Browser sessions expire after 30 minutes idle. A reset or block revokes all affected sessions. Credentials stay in memory and disappear at server restart.

Database version 3 adds `game_world.race` and `game_world.hero`. Race data uses centimetres and percentages. Each creation locks the owner account, enforces the configured limit per account (`JADV_HERO_LIMIT`, default 5, range 1–25) and inserts a UUID with a unique normalised name key and a race foreign key. A failed insert rolls back. The public projection omits the account ID.

Version 4 binds `game_world.location` to the character UUID with level key and double-precision coordinates in metres. Version 5 adds `game_world.stock` with a monotonically increasing version and a validated JSON snapshot, plus `game_world.item_action` indexed by owner and request ID. The account game runs in Party. Both launch paths share PlayScreen and the docking layout. Only the local profiles use Zone and SaveStore.

## Account protocol

[Actions and conditions](#actions-and-conditions) · [Inventory and effects](#inventory-and-effects) · [Groups and movement](#groups-and-movement) · [Combat and enemies](#combat-and-enemies) · [Revival and rewards](#revival-and-rewards) · [Character development](#character-development) · [Economy and crafting](#economy-and-crafting) · [Reputation and quests](#reputation-and-quests) · [Content authoring](#content-authoring) · [Reference game and checks](#reference-game-and-checks) · [Message exchange](#message-exchange)

### Actions and conditions

**JADV-73 · Private resync.** Account version 1 retains Play fields 1–21. Optional uint64 field 22 carries the expected private revision on input and the latest on output. An omitted value allows older clients. Send a frame with base 0 and string 23 containing the original request key. It has no action. The server selects the character from the current socket. Only that character can receive field 24 with the original action, item UUID, UTC milliseconds, revision, message and at most 256 carried or equipped UUIDs. An absent result conveys no proof of success. Keep the historical result apart from the fresh view. Unknown optional fields are skipped. Invalid directions and duplicate scalars fail. Roster field 8 carries the configured character limit. Readers assume five when absent. Check the receipt before adopting a snapshot and close the connection on transport failure. A lookup matches the request key in field 23. A direct reply to take, equip or unequip instead matches the command key, operation and item UUID. A gap after such a reply triggers a read by key only. Check both the query and the original intent before adopting the replacement. Field 9 of `InventoryResult` also counts equipped ammunition. Retain a validated receipt if the replacement frame omits it. Preserve matching command feedback for the caller while using the fresh view as the next delta baseline. Reject contradictory replacements and nonfinite actor or ground values.

**JADV-76 · Village smith.** Account operation dialogue uses [Account.special, field 18](../protocol/src/main/resources/account.proto). Send action menu, then action with the returned ticket. Replies contain message, fresh ticket and enabled offers with action and label. Keep one menu per active character session for 30 seconds. Under the movement lock, check sight, unobstructed distance, incarnation, disposition, contact and action again. Consume the selection even on denial. Schema 15 records the first introduction in game_world.smith_contact with the hero primary key and UTC milliseconds. Deletion cascades. Reopening after a lost response reads the committed state. Respawn replaces the transient relationship context. Disconnecting invalidates the ticket even when the character returns within the reservation period.

### Inventory and effects

**JADV-77 · Stack quantities.** Schema 16 adds item_lot keyed by item_location with cascading removal. Catalog migration publishes only missing material templates. Match type, edition and common traits. Individual gear never merges. On pickup fill existing targets by UUID before storing the remainder. Keep the target and retire an absorbed source. For splits keep the remainder and allocate one new UUID. Validate the entire proposal with all equipment, 40 direct places, 256 carried entries and the post-change weight limit. Existing excess may be reduced. Commit positions, quantities and the private receipt together. In InventoryResult, field 7 lists carried UUIDs and field 8 lists equipped UUIDs. Map field 9 repeats entries with UUID string 1 and uint32 quantity 2 at booking time. An equipped ammunition stack appears in field 8 with its count keyed by the same UUID in field 9. A merged pickup may refer to a retired source.

**JADV-78 · Bags and sets.** Schema 17 stores a parent UUID or chosen alternative slot in item_place. A mounted bag is equipped and removed from the 40 direct places. Contents still count towards 256 entries. Every contained piece belongs to that same character. Bags cannot be nested. gear_set stores a preset by character and name independently of the current inventory. A missing referenced piece invalidates the transition. Private containers and rings stay out of public equipment. For ordinary equipment the client keeps its existing hands and armour display.

**JADV-79 · Effective values.** An Attributes graph accepts typed fixed or derived bases and declared dependencies. Invalidate transitive readers when their sources change. Evaluate development and absolute additions, combine all basis points once, multiply factors, apply the winning override and limits, then round integers once with halves away from zero. Higher priority, newer activation and then the smallest stable source key win conflicts. Hard bounds always apply. Restrict text and Boolean properties to SET. Keep only the final value and approved sources in normal detail views.

**JADV-80 · Timed effects.** Each Effects instance belongs to one target. Keep the definition version, source, caster and instance ID separate. Compare per group, caster, source, definition or application. Support ignore, refresh, extend, replace, strongest, capped stacks and independent effects. Refresh preserves the next deadline. Execute due pulses in order before final removal. Immunity can prevent new, suppress existing or remove existing applications. End local effects on departure and dependent ones when their source disappears. Use real time, active play time, instance time or volatile lifetime. A snapshot of independent timers can be reconstructed without replaying real-time actions. For a dependent global effect, losing the original source ends the effect even after another actor extends it. An expired application can drain due pulses across turns. Exclude it from current bonuses, renewals and the timer display. Cursor zero means no later instant fits in a signed long. Allow 256 live applications, including paused ones. Reserve a separate pulse slot for each periodic source through delivery. When all 512 pulse slots are occupied, reject only new periodic sources. Continuous effects still have their full live capacity. Deliver at most 256 pulses per step. Each saved pulse cursor can carry disjoint suppression intervals in the optional gaps list. Each interval names its application and excludes its start but includes its last millisecond on the same clock. A missing list means no recorded intervals. A stacked timer records its previous count through the time of each increase, inclusive. Drop each boundary after the cursor passes it. A snapshot without history uses its saved count. The optional endings list in Effects.Snapshot preserves undelivered termination notices across further checkpoints until the next dispatch. Older snapshots start with an empty list. The optional protections map restores active immunity rules independently of past pulse gaps. Missing entries confer no protection.

**JADV-81 · Item variants.** Choose only a permitted base category and tier for the recipient class. POOR is grey, COMMON white, UNCOMMON green, RARE blue, EPIC silver and LEGENDARY gold. Individual state keeps physical rating, innate strength, independent versioned enchantments, current and maximum durability, charges, expiry clock and binding. A zero maximum denotes indestructible gear. A broken or expired piece grants no strength. A negative one charge count means unlimited uses. A socketed accessory retains its UUID and moves into the parent socket. Schema 18 adds item_craft with deletion tied to item_location.

**JADV-82 · Ground and storage.** Owner priority ends at 30 seconds. At 15 minutes pickup is impossible, even after unloading. Keep level, position, previous owner and both UTC deadlines with the item. Schema 19 ties item_guard to item_location. Check eligibility at pickup and again during the transaction. Expiry and public pickup compete for the same revision. Permanent terrain edits cannot invalidate a drop. Bank contents do not count as possessions on the body.

**JADV-83 · Personal tools.** The belongings operation uses the private account extension. The session binds the actor. A read returns approved display fields, a timer-only query omits items. Only active and released effect categories can appear. A write specifies the private revision as text, a unique request, the verb, the piece, optional target, units and consent. Validate within the simulation and use the same receipt and ledger transaction as basic actions. A repeated intent reads the current projection. Never send the raw item, arbitrary properties or effect origins.

### Groups and movement

**JADV-84 · Adventure groups.** Create a new identity on first acceptance. Check full name, current membership, invitation rights, capacity and original identity. A request through a member can be accepted by an authorized member. Invitations expire at 60 seconds. Refusal blocks that pair for 30 seconds. Limit incoming offers to five per actor. No seat is reserved until acceptance. Expire the original game session after 30 seconds disconnected. Prefer the longest connected membership for succession. Reserve the same seat for five minutes from session expiry, ending 330 seconds after disconnect. Process any succession due before locking a departing member’s seat. A voluntary exit releases membership immediately. Combat restrictions refer to the outgoing seat and old captain until recovery. Dissolve when fewer than two members remain. A process restart discards groups. The social reply extends each connected member row with optional area and combat strings, effects as public text and a vitals list. Example entry `{"name":"Leben","current":41500,"max":50000}` uses integer thousandths. No owner keys, sources, private skills, inventory or money. The client treats missing vitals as an old or disconnected row. Position permission is independent.

**JADV-85 · Group visibility.** Run the follow check after effect expiry before each movement step. Only a connected member of the same group in the same loaded world can be followed. Require personal identification or a current group.position grant. Cancel the route on loss or manual movement. The group.sight effect can add live cells and identified NPCs. Never copy a donor’s remembered terrain, inventory, route or item keys. Only group.map in conjunction with shared sight permits writing those cells to personal knowledge. A pin expires after 15 seconds. A symbol is filtered by current sight for 60 seconds at most. Scope it to the group and current hostile life.

**JADV-86 · Live chat.** GROUP requires the original membership at delivery. SYSTEM is server-only. SAY requires actual identification of the speaker within 20 metres. WHISPER accepts a full name. Suppressed and unreachable targets receive nothing and look identical to senders. Permit five messages per rolling ten seconds and 500 Unicode code points per message. Discard pending data on disconnect and takeover. Schema 20 adds accounts.chat_record and accounts.chat_access. Disable logging by default. Keep operator records separate from player delivery. Never include chat text in general server logs.

**JADV-87 · Local travel.** Maintain at most one loaded simulation per local level. Preserve the deployment realm as owner of historical spawns, terrain edits and ordinary loose pieces. Voluntary ground pieces retain their own level. Share owned items and advance character effects once. Followers stop on transfer. Local effects end. The group and current chat session persist. After 60 seconds without visitors, reservation, transfer or encounter, release the simulation when writes are available. Recreate transient NPCs from the definition. Require a travel receipt for a secondary saved level. Recover unknown or unconfirmed locations at the deployment spawn. Skip timed ground replenishment during empty ticks. Recheck overdue sites on entry. Count the ground limit per page across the level. After an ambiguous journey the server sends resync and rejects further game input on this socket. The desktop discards old deltas and reopens the session. A resync during resume permits another attempt with the same credential before rotation. Other players receive waiting on play or frame during reconciliation. No command is applied on waiting. For take, waiting leaves the takeover form open and preserves the offer until its original deadline unless the session ends or is replaced first. After locking the character row, install the reserved arrival only if the receipt exists. Otherwise discard it. Load the account and active roster before rotating the credential. A temporary read failure preserves the current offer or resume deadline. Stopping movement and attacks never waits for a revival receipt. A failed career lookup leaves neither a body nor a strength entry. Immediately retry entry.

**JADV-88 · Target and focus.** Each observer receives temporary references for personal sightings. Changing detail or losing sight invalidates the alias and every dependent selection. Self and forwarded observations have no attack reference. The server independently checks directed attacks against the current personal frame. Reset held shortcuts on focus change and discard the play screen on departure.

### Combat and enemies

**JADV-89 · Weapon timing.** An actor owns one weapon timeline alongside movement. Resolve it after movement. Check the original observation every step and physical range at release. Measure vertical gaps separately, use the terrain path for line of effect and preserve facing at coincident centres. A directed area excludes coincident secondary targets. Legacy gestures remain available without a target. Losing the original target after release cancels repetition while the recovery deadline stands.

**JADV-90 · Ability sources.** Each hero keeps learned and borrowed ranks separate. Build the latter from currently equipped items. The character retains balances and deadlines when changing maps. Only the authenticated character receives resource readings and sources. Reserve costs as one set. Revalidate the source and all balances before releasing. An involuntary loss may invalidate the entire reservation. Check release conditions against the current target. Preflight costs and deadlines under the simulation lock before writing a consumed item.

**JADV-91 · Damage components.** After personal sight and reach checks resolve one reaction per target. Dodge and parry end the hit. Choose inclusive weapon values and attribute contributions. Apply proficiency, offhand penalty and a shared critical decision. Remove immune types before sharing the flat block across eligible components. Apply penetration, armour, unique resistance sources and the incoming modifier before external protection.

**JADV-92 · Simultaneous healing.** Collect all released hits and healing offers before committing life. Split mitigated damage once, consume typed capacities at each recipient and avoid recursive reflection. Credit drain only for actual loss up to prior life. Keep excess and absorbed amounts separate. Apply one-use rescue before deciding death. Ordinary healing and regeneration cannot revive. Life steal and Light Bridge use a share of effective damage. Only a direct heal needs a separate caster power adjustment.

**JADV-93 · Spell release.** Only trusted definitions and the precise learned source enable a spell. Check movement, school lock and original target before consuming the reservation. Resolve a missile immediately. Branch explicitly for an area or chain. The spirit belongs to its caster and has no separate claim. Drop it on expiry, death or departure.

**JADV-94 · Combat participation.** A hostile windup starts one attacker link. Release involves the target. Effective assistance copies the current opponent links. Recheck both bodies, summon owners and their live party relationship at settlement. A protected endpoint forbids harm in both directions. The original leader’s combat identity controls reserved seats even after delegation.

**JADV-95 · NPC threat.** Each NPC keeps its own current opponents. A noise raises temporary attention without providing a target or position. An attack can alert neighbours within twelve metres for two hops. Each evaluates its own sight and assistance. Attribute one threat per actual damage point. Divide half of effective healing or absorption between distinct informed enemies. A transfer contributes one per point. Removing an opponent discards any pending strike against that body even if another threat remains.

**JADV-96 · Boss attempts.** Only the first released valid attack starts the trial. A locked trial includes every resident while effective contribution remains separate. Resume or authenticated takeover continues the existing body. Evaluate victory after simultaneous effects and before the reset timer. On reset remove threat and boss protections and restore the placed boss. Do not reverse personal spending. A reset clears temporary training effects as well as defences.

**JADV-97 · Combat display.** Only the simulation resolves attacks. Authorise target details again on every query. A changed observation clears the detail. A character change invalidates pending responses. Record visible pose transitions separately from the sequence of personal results.

### Revival and rewards

**JADV-98 · Death and recovery.** Apply prevention after simultaneous effects. Stop motion and reservations on death. Persist location and resource state with equipment wear. A dead body remains visible without collision. Reconnecting to a retained body preserves its death state. After removal, use the local return procedure on fresh entry. Recovery validates the death and commits before moving the body. A released poison may settle in the rescue interval. Even without an instance lock, wait for the individual combat clock to clear before offering the start point.

**JADV-99 · Contribution and eligibility.** Use persistent hero keys and actual settlement credits. Record membership at entry and on every change. Require actual overlap with a circle’s admission period. Process hostile credits before same-step support and attribute summoned contributions to the responsible hero. Seal a single result per enemy life. Death, expulsion and disconnection retain earned rights. Successful voluntary flight or travel abandons the current claim. A successful taunt is a hostile contribution and can open the same one-second window as damage. Failed attempts earn nothing.

**JADV-100 · Personal advancement.** Use one cause per hero. A repeated cause returns the previous receipt without restoring stale state. Scale the base by (4 + count) / (5 × count) across all eligible characters, then by the individual level factor, rounding once. Store growth, rest, free points and practice together.

**JADV-101 · Quality and opt out.** Use only eligible peers and their private final filters. From green up, add ten percent times the fraction of other eligible members declining that specific tier plus one percent per unanimously rejected lower positive tier. Both terms multiply the eligible tier’s base probability. Cap the relative bonus at ten percent. Spend declined mass first, then accepted grey and white proportionally, scaling all gains to the budget. Solo filters receive no bonus.

**JADV-102 · Victory and collection.** Seal eligible actors once and shuffle without replacement for the remainder. Store the result, wallet changes, class progression and claims together. Deliver the group summary only after commit. Keep filters and balances private. Use the same piece key from award to collection. Ordinary claims expire after seven real days. After booking, queue shares by attempt in memory. Resume at the first unconfirmed share after a failed class lookup. Persistent receipts prevent a second award. The pending victory owns the in-memory delivery queue. Load shares even for a repeat booking if no queue exists. Remove each recipient after notification. A restart preserves entitlements but discards live notices.

### Character development

**JADV-103 · Choosing a class.** Roster field 7 carries the requested vocation for creation or legacy assignment. Field 8 gives the character limit. Read each character’s class from Hero field 4. It stays empty for a legacy character until a class is assigned. In one transaction bind the permanent class, growth and starting kit. Reserve legacy gifts as permanent claims and replay earned experience. A mage receives no editor rights. At creation show the equipped models available in the client and identify weapons by text. For a legacy character, Sessions first admits a provisional actor. Training uses the assignment transaction. A rejected assignment removes the actor.

**JADV-104 · Warrior combat.** Use 20 steps per second and private observation references. Pay after equipment and target checks. Each second of normal weapon interval earns five rage on contact. Incoming loss and block count fully, parry at 75 percent, dodge and outside absorption at 50 percent. Cap hostile gains over the last twenty steps at 25. Decay five per second in peace and absence. Clear at death. Select the greatest effective transfer once. Roll each weapon with its own type and attribute bonuses, then halve only the off-hand contribution once.

**JADV-105 · Mage schools.** Use persistent fire proficiency thresholds 10, 25, 50, 75 and 100. Reserve 10, 18, 30, 45 or 65 mana for the selected rank. Confirm the original recipient again at release. Keep a single temporary companion with its own threat and one responsible owner. The mage class does not qualify as an editor.

**JADV-106 · Priest and recall.** Use living, visible allies or an identified death in the same instance. Repeat eligibility checks at release. Pay each valid combat offer 65 mana and start its personal 600 second timer. At acceptance recheck original death, position, team, permission and attempt. Spend the group allowance after the location and resource save under the instance lock. Reset invalidates offers. The accepted offer UUID shares the location and resource transaction. Its live offer links the group to the current attempt. If confirmation fails, re-read this UUID before publishing the local result, advancing time or accepting a competing offer. A failed lookup keeps the decision pending. New instances never inherit an attempt. A released healing circle checks current membership and line of effect from its centre independently of the caster’s new position. Effective support in an open dragon attempt admits the helper for combat recall. Spectators remain ineligible.

**JADV-107 · Rogue and ammunition.** Test personal visibility at the observer. At release recheck the original target, weapon and ammunition stack. Settle the inventory change before releasing the projectile. A wound pulse never activates the blade again.

**JADV-108 · Paladin and auras.** Use a shared defence for the physical and holy parts. Resolve absorption per recipient after the single highest transfer. Give Lichtbrücke only actual direct holy loss and prevent recursive healing. Keep gifts on the recipient with an absolute expiry.

**JADV-109 · Class comparison.** Keep the trial roster and increased target health in test scope. Use the actual party clock, action checks and damage settlement. Only the test reads comparison targets.

### Economy and crafting

**JADV-110 · Prices and purse.** Apply a pure condition before category selection. Highest priority wins, tied exclusions prevail and incompatible prices fail. Reject unknown, bound and starting goods. Keep the existing per-character wallet in signed long minor units.

**JADV-111 · Merchant cart.** Use private belongings action market with mode menu, preview, confirm or receipt. A cart contains up to 32 distinct id and count lines. Return an opaque key and priced summary. Lock the inventory ledger, rebuild the final state, then commit stock, copper and personal receipt together. Refresh changed terms and reject missing supply. After an uncertain confirmation, keep its key for receipt alone. Read the character’s committed result or return absent under the ledger lock. A new purchase requires a new visible quote.

**JADV-112 · Personal buyback.** Use private back/ identifiers in the cart. Store the original identity, property binding, condition, payment and exclusive UTC deadline. At sale, refill identical finite stock first. If only some units fit, split payment by unit before confirming the sale. Buy back the remaining private lot in full. Reject ambiguous mixed splits.

**JADV-113 · Direct exchange.** Use private belongings action exchange with invite, edit, view, sign and cancel. Send key, revision, copper as decimal text and pieces with id and count. Expose both proposals and only the requester’s available items. Recheck visibility, distance and combat before processing. Filter both the listing and the submitted IDs against the shared reservation set. Exempt only items already reserved by the requester’s own side of this exchange. Resolve a command by hero and swap key. Label receipt history separately.

**JADV-114 · Training and gathering.** Use private occupation operations train, study, start and gather with a request UUID and stable type. Bind preparation to one tool and the local smith within two metres. Recheck possession, ability and availability on release. Store practice, tool wear and yield with one receipt.

**JADV-115 · Work at the forge.** Use private workshop menu, preview, start, finish and cancel messages. Reserve changed pieces in memory. At release compare the inventory revision and original piece identities. Write one receipt with practice, wear and inventory. Keep the reservation on transaction failure. Drop expired work before starting or repeating a request. Mode receipt reads the personal job key or forge series and unit without starting or cancelling work. The login retains only read-only queries per character across automatic reconnect, including outstanding market confirmations. Discard these queries on sign-out. Send cancel with key and one-based unit for workshop. Gathering still uses its own key. Update both programs together because older clients omit the forge unit. A paid receipt releases only the matching pending unit or gathering task, even after a lost commit response. An absent receipt leaves it intact.

**JADV-116 · Continuity across ownership changes.** Use persistent piece identity across the profession, exchange, bank and shop services. Invalidate stale approvals before changing quantities. One committed sale owns the personal buyback entry. Salvage consumes the original permanently.

### Reputation and quests

**JADV-117 · Directed service access.** Apply a cause once under the character lock. Store original and resulting scores and ranks together. Use highest priority, most hostile grade and stable key for directed ties. Never propagate consequences recursively.

**JADV-118 · Personal quest history.** Use story and edition as definition key. Store phase, deadline, revision and status as columns and detailed counts and decisions in the run. Serialize acceptance on the character. Compare the previous revision on every update. Escape percent and slash in phase keys as %25 and %2F before appending a slash and the literal task key. Follow sole automatic next edges through completed phases in the same revision.

**JADV-119 · Farmer conversations.** Use private farmer menu, preview and confirm actions. Retire offers on leaving, combat, expiry and speaker change. Resolve the current run and standing again. Commit the answer receipt with the decision or membership change. Retain the offered farm definition with the menu and preview. Compare inside the acceptance transaction and roll back if a new edition won. A confirmed answer takes precedence over current offers.

**JADV-120 · Shared discoveries.** Use quest_event per run and cause in the source transaction. Evaluate only the original active section and advance once. Apply settlement to effective contributors separately from the loot filter.

**JADV-121 · Daily deliveries.** Use private delivery commands with request, run and action. Lock inventory before verifying origin, consuming pieces, updating the objective and booking the receipt. Final approval stores completion, reputation and exactly one reward.

**JADV-122 · Local restitution.** Use effective damage and actual perception in the inhabited level. Queue a personal report before settlement. Derive incident identity from actor, target, type and attempt. Apply permanent loss and a fifteen-minute local warrant together. Only a witnessed attack consumes the incident for this actor and attempt. Earlier healing or unseen damage cannot prevent identification. A visible challenge counts even without injury. A living witness can identify the attacker after a lethal first hit. Personal reports require identity even when appearance suffices for combat. Retry storage failures. Skip a queued report only once the database confirms its owner is gone.

**JADV-123 · Private journal.** Use a private journal read scoped to the current authentication binding. Send only current captions and valid personal references. Delivery and mediation are separate validated actions. No map, chat or group mutation is required. The optional journal request field page is a nonnegative integer starting at zero. Replies include page and the boolean more. Each page carries current chapters plus up to 20 closed chapters ordered by descending deadline and then run ID.

**JADV-124 · Learning a specialisation.** Use private trial and exercise commands bound to path, attempt and step. At level ten record successful training in career without changing the active path. Keep practice targets outside ordinary reward processing. On leaving discard the attempt.

### Content authoring

**JADV-125 · Editing definitions.** Use studio inside the wizard channel only. Resolve the author from the account. Validate kinds, parent chains, references, typed values and behaviour names before replacing the draft. Invalidate the working copy and clear the window when authority ends.

**JADV-126 · Connected rule forms.** Use studio rules to replace the connected draft after checking every field. Resolve both quest exits, the skill owner and the five equipment references. Validate the recipe against repeatable resale and the boss table against the shared loot model.

**JADV-127 · Isolated preview and exchange.** Use private preview, export, compare and adopt commands. Assemble ordered blocks under the active authorization. Validate the whole bundle before comparison. Adoption replaces only the working draft. No server path, user record or runtime object is accepted. Only a successful final block returns the boolean compared=true. Without it the client keeps adoption disabled. Use matching client and server builds.

**JADV-128 · Atomic publication and restoration.** Merge changes per definition and scenario key against the original revision. Validate the union, lock the author account and publish history and story together. Conflicting edits return both values. Keep restoration in the draft until confirmed.

### Reference game and checks

**JADV-129 · The meadow adventure.** Use the shared meadow and personal run records. Only confirmed crafting of a white or green shortsword advances the first objective. A credited victory unlocks settlement and a separate return visit. Protect each award with its run identity.

**JADV-130 · Audited corrections.** Use private form submissions with session, form token and fresh admin checks. Preview only the individual share to reverse, from 1 to 101 copper. The entire victory pays 101 copper. Confirm the same operator, reason, character, attempt, wallet revision and unchanged outstanding items within 120 seconds.

**JADV-131 · Controlled shutdown and recovery.** Check active and ready run snapshots against the referenced editions after migration and before listeners. Check the release sequence and story bindings. While holding the session monitor flush pending credits and save before releasing trades and workshop reservations. A failed save prevents success confirmation.

**JADV-132 · Role playing load tests.** Use a temporary copy with village services and 997 guards plus the farmer, smith and dragon. Keep test effects and positions outside the deployed service. Report visible effects, position grants, event subscriptions and timers separately.

**JADV-133 · Complete local rehearsal.** Use one shared active level per map. Keep player decisions, equipment, allegiance and awards private to the authorized recipient. Separate administration, editor and player roles. No private levels, persistent boss lockouts, PvP, guilds, raids, auctions, mail, personal shops or permanent companions in this version. Ability points accumulate without a spending interface. Only installed server implementations can execute. Allow each process launched by the layout test 60 seconds under external supervision and close both terminal descriptors even when launch fails.

### Message exchange

In database mode use a separate WebSocket at `/account`. Reject the handshake if an Origin header is present, regardless of its value. Reject external plaintext connections. Each binary message contains one [account.proto](../protocol/src/main/resources/account.proto) packet up to 4096 bytes per request or 262144 per response. Request numbers start at 1 and increase within one connection. The server echoes the number or uses zero for unreadable input. Known duplicate fields, invalid UTF-8 and repeated IDs are refused. Keep field numbers stable. The meadow retains JSON on `/play/{name}`.

1. Send `hello` with version 1 before credentials. Only `ready` permits account commands. It includes the registration switch.
2. Send `register` or `login` with name and password. Registration returns `registered`. Login returns `account` or `offer`. Confirm a session takeover with the account operation `take` only after an `offer`, or cancel with `logout`. The nested `take` command in Play picks up an item independently. After `account`, `logout` ends the session.
3. Store the returned token only in memory. `state` reads current flags. `password` requires the current password and replacement. While change is mandatory, only password change, status and logout are allowed. `logout` returns `signedOut`.
4. After loss open a new connection, negotiate again and send `resume` with the previous token. Success rotates it. On `expired` clear all state. On `error` show the message. Do not retry writes blindly.
5. After password replacement, send `roster`, `create` with field 16 such as `roster {name:"Luna" race:"human" vocation:"mage"}`, or `select` with `roster.selected` as a canonical UUID. Each success returns `roster` with own characters, races and optional current UUID. Lists in requests confer no rights. Failed choices leave the selection unchanged.
6. Send `enter` with the selected UUID, then `frame` or `play` with field 17, e.g. `play {action:"move" action_id:"abc" x:18 y:15}`. The server advances at 20 Hz and returns a revision, public actors in metres, headings in degrees, animation time in seconds and personal feedback. Only the server binding identifies the mover. Takeover and resume include the active roster. Send `leave` to save and return to selection.
7. Outside the world, send `prepareDelete` with `roster.selected`. Show the returned name and UUID binding. Send `delete` with the exact `roster.name` and `roster.selected`, or cancel with `roster`. Confirmation expires after 60 seconds or on disconnect. The next roster command (`roster`, `create`, `select`, `enter`, `journey`, `leave`, `prepareDelete` or `delete`) consumes it even on failure. Repeat `prepareDelete` to obtain a new confirmation. Delete the character under the verified owner key and update stock in one transaction. Cascades remove location and item requests.

For `take`, `equip` and `unequip`, send the instance UUID in `item` and a fresh `action_id`. Play fields 11 and 12 carry only projected items and private inventory. Actor field 9 lists personal worn instances or public model keys for others. A loose item has both coordinates. Only pickup requires a clear path to the ground item within 1.6 m. For all three actions commit the normalized inventory rows, UTC deadline, revision and receipt keyed by character and request together. The former JSON ItemStock write predates schema 13. Schema 14 adds receipts. An identical order returns the saved result without applying it again. Broadcast only after commit. Refill creates a different UUID.

On each socket Play field 14 confirms the last applied sequence (13). The server compares this acknowledgement with the last sequence it sent on that socket. On entry, zero or mismatch, the next ordinary reply contains the full projection with base zero. A lost reply therefore needs no separate request. Reject item or inventory data without its replacement flag and receipts outside matching frame replies. Otherwise merge actors by unique display name and remove names from 15. Advance unchanged animations by the difference in server ticks (18) divided by 20. Replace types and ground together when 16 is set. Replace the bag independently on 17. Empty replacements clear the corresponding entries. Reject stale or nonconsecutive changes and request a full frame without replaying the action. Discard both caches on exit.

JavaFX requests status two seconds after the last idle reply. A foreground action invalidates older callbacks. An interruption suspends input and starts a separate 30-second local timer. Only a fresh connection to the same address may resume. A successful response replaces the displayed account and credential. Explicit logout cancels monitoring.

Each accepted meadow connection creates a new local docking manager. Closing a panel does not log the player out. Leaving the world disposes the manager and its floating windows. No window coordinates or menu actions are exchanged with the server.

The desktop stores a version 1 LayoutSnapshot as JSON. Windows contain named root areas, split trees, groups, ordered tab identifiers, selection and floating geometry in logical pixels. Return positions and initial targets support redocking. The centre must contain only the game. A closed tool is absent from the tab list. The file contains no contents, messages or credentials. Read it into an empty manager and replace it atomically at normal shutdown.

In the account world the obstacle decides whether a player or another NPC must stop. Check both flags together before a transition. A delayed landing preserves the last flight position. Validate each motion segment against terrain and moving blockers. Pause patrols in an empty world and compare refill deadlines against UTC on entry.

JADV-50 and JADV-51. Grouping and selection stay local. The surroundings panel uses the entire permitted projection. Replace consecutive unsent movement commands with the latest destination. A pending ring survives unrelated replies until its own request ID arrives or A-26 expires. Interpolate the confirmed poses over 50 ms.

The display drivers run in disposable test processes. Each driver confirms completion explicitly before closing its windows. After a failed check [FxFailure](../client/src/test/java/org/jadv/client/FxFailure.java) retains the cause, closes the windows on the JavaFX thread and asks the toolkit to stop. The main thread reports failure only after the launcher returns. The coordinator waits for both group clients. This test lifecycle does not change player sessions, movement or target selection.

JADV-67, A-17 and A-37. After direct migration Hub calls Database.retain before bootstrap. HikariCP serves both account profiles. Each call to Database.transaction borrows an exclusive logical connection with automatic commit disabled. Commit on success, roll back on failure, then close the handle to return the connection. Never hold a statement or connection beyond the callback. Hub closes the pool after the final save or on failed startup. Released stores reject further transactions. During H2 operation one additional connection keeps the file open with WRITE_DELAY=0 until the pool closes. PostgreSQL uses only the pool. Offline callers that never retain continue to open direct connections.

JADV-68 and A-38. Sessions.login shares one fair semaphore between WebSockets and HTTP. A separate limit bounds the total number of attempts inside the service. Accounts.prove reads the account key and salted verifier, ends the transaction, then checks the password without the session monitor. Sessions.admit holds that monitor while checking shutdown, expiry and the current active account with the same verifier. Account changes also use this monitor. Only then can admission create a binding or an offer tied to an exact predecessor. Never retain the verifier in either. Release permits on every exit. Registration and password replacement still serialize their writes and password work.

JADV-69, A-39. AccountConnection.endpoint parses the form input and applies the same checks as direct socket creation. Only a failure in this step produces the address warning. A later connection failure restores the form without changing the saved address. The client never retries a password automatically.

Terrain abstracts grid reads. MapData retains the small legacy file limits. ChunkMap materialises one page on a cache miss, reading the absolute coordinates from the server source. Eviction discards only derived data. SpatialIndex maps identities to buckets and compares distances with Math.hypot only in intersecting buckets. Each update removes stale membership before adding the new position. The reference layout lives only in the server module.

Schema 6. The singleton game_world.realm row stores the validated level_id. The session authority constructs the corresponding Party and projects its spatial index after each step. The reference start is 17.5 / 15 and the patrol centre is 120 / 12. The reference planner stores reached half-metre points only. It also tests eight-metre strides, including diagonals, and checks each swept segment again during travel. A new obstacle can trigger a new search.

Roster field 6 identifies the account level. A request can include both finite camera coordinates in Play fields 19 and 20, e.g. play {base:7 camera_x:120 camera_y:12}. Omit both to follow. The server clamps the window to the map. Play field 21 returns a TerrainWindow with left and top in metres and 9,216 symbols by increasing y and then increasing x within each row. The receiver replaces its single window. An unchanged projection omits field 21 until a fresh baseline. A question mark carries no terrain data. Field 4 of TerrainWindow flags remembered cells in that same row-major order from the low bit of each byte. Missing high bytes are zero. The server projects knowledge before handling a free camera.

JADV-55 and JADV-56. Sight precomputes strength squared and size times squared visibility. With size G in mm and percentages S and F from 1 to 1000, compare squared distances in metres with max(4, G × S² × F² / 288000000). The largest size of 100000 mm gives at most 10¹⁷ before division, within a signed long. Use the existing continuous positions. At corners both side cells must allow sight. A blocking cell can itself be discovered. Its contents and cells beyond remain hidden. See A-30 for cover.

Account play only. Perception projects the recipient before Updates compares frames. Revision counts views for this recipient. Each view checks the current positions and geometry generation. Stationary observations are reused within each 100 ms period. Movement, a changed map, equipment, pickup or departure affects the next projection even within that period. Only self receives target fields 7 and 8. Losing detail removes the former name and equipment. Anonymous names include a private ordinal. Ground handles starting with view- are display only. Neither those nor worn- keys grant possession. The server verifies visibility at selection and arrival.

JADV-43 and JADV-57. Each account database has one primary level. Each loaded local level has one active instance sharing the same store under JADV-87. Knowledge observes cell centres every second simulation step during travel and on entry, arrival and geometry changes. Static meadow shapes use their footprint on the metre grid. A page contains 32 × 32 symbols. The page key is 1024 times the page row plus the page column. Only changed pages join the location transaction. After commit the session clears their dirty flags. Camera requests only read known cells. Dynamic actors, offers and clocks never enter the page store.

The account client receives both terrains through TerrainWindow. Landscape rebuilds affected mesh blocks and shades every face of a remembered cell. Explorer uses the same palette and window with north up. Docking stores geometry only. Server resources contain meadow.json, meadow-starts.json and spawns.json. The world module reads those files only as test resources when built independently. The local profile protocol supplies its map at login.

JADV-58. The account planner reads Knowledge.routeMap. Unknown cells are provisionally open. Only discovered meadow fixtures and a visible blocking patrol enter the plan. A newly learned obstruction or the start of another segment triggers a check of the next segment. Replan against personal knowledge. Body.advance always verifies the actual sweep in the authoritative world. A second failed step from the same point cancels travel. No waypoint list or hidden reason crosses the socket.

JADV-59. Account field 18 carries a separate google.protobuf.Struct with operation wizard. A live, playing game binding must explicitly enable access. Sessions checks the current database role for every operation under the same lock as revocations. Disable, leave, disconnect and takeover discard mode. The game stream never merges inspection responses. Entity pages omit carried possessions and login names. Full terrain is assembled from independent reads, so movement may continue.

The wizard bit in frame replies controls the menu. The session caches that hint and updates it with role changes. The authority still reads the account for every privileged request. WizardWindow owns all extra data and ignores late replies after closing. The shared socket orders the calls, with one full-load request outstanding at a time.

JADV-60. Under the session lock Party validates a candidate without mutating live state. Possessions commits the position, patrol centre or versioned stock with the audit row in one database transaction. Only then update the live actor, index or item and clear obsolete paths. A teleport allows overlap with players. A new patrol centre must leave all player bodies free. No intervention can move an owned piece. The persisted patrol centre is reapplied on first load.

JADV-61 and A-33. GroundDraft keeps only the last replacement per field in a local overlay. A rectangle is one undo step. Validate the entire stroke before changing history. Offline PartDraft uses the same bounds and brush checks while preserving file-specific object and drag history. GroundBrushes renders the same four previews in each workbench.

JADV-61 and JADV-62. Editions resolves the repeated bridge part into the map, then the future level. The meadow uses a single part. The running instance has independent overrides. A global version orders publications including reversals. Changes to a parent field count for dependent scopes. Under the session lock remove unchanged cells, intersect each affected square with every active player disk and check the proposed placements. Keep the start, current and home NPC positions, ground pieces and refill sites valid. Store one comparison row with author, time and note before publishing. Only live changes invalidate observations. Reversal of one step is a new revision and respects later edits.

JADV-63 and A-34. Use one private-use code unit U+E000 through U+F8FF per server-defined version. A code is unique within this realm. Load definitions in order before applying revisions or reading observations. Edits validate the assigned symbol. Body samples speed before the 20 Hz step. Navigation and Sight consult walkability and transmission independently. Height has no physical effect. A family update only appends a definition.

JADV-64 and A-35. Stage at most one upload per wizard activation. Validate PNG framing, chunk checksums, dimensions and decoding before inserting the exact bytes with evidence. Terrain definitions reference the SHA-256 digest. The resource operation requires the symbol in the latest personal patch or an active wizard. It returns public metadata or matching content without uploader evidence. A cache hit must pass the digest and decoder.

Materials resolves public versions off the FX thread per login. The wizard keeps a separate catalogue. Landscape draws each visible eight-metre block with a padded texture atlas. It samples 32 × 32 texels per custom field, composites alpha over the base colour and shades remembered surfaces. Explorer uses the same base RGB.

JADV-65. The account authority serialises the final checkpoint with game access. After commit invalidate credentials and takeover offers, bar new sockets and logins and request close code 1001. Hand shutdown to Quarkus even when the final HTTP acknowledgement fails.

JADV-57 and JADV-65. To scale personal visibility, query a separate index of stationary inhabitants and a ground index derived from the exact committed stock. Rebuild on snapshot replacement. Include equipment, lights and the patrol independently. Apply full sight tests after radius filtering, including the exit margin. Across pages include at most the 128 closest visible ground pieces, breaking distance ties by ID. The beacon has its own slot. For large levels, cache 128 opacity masks by page and live terrain generation. Direct slot collisions evict the earlier page.

JADV-43 and JADV-66. A committed teleport updates location immediately. Personal observations at the destination become durable at the next successful checkpoint. After abrupt termination re-entry can reveal the destination again. Compare stored pages before re-entry. Active sessions are process-local. Absolute UTC deadlines continue during downtime.

---

[Guide index](README.md) · [![UK](images/uk.png) English](ARCHITECTURE.md) · [![DE](images/de.png) Deutsch](ARCHITECTURE_de.md)
