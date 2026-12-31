[English](DEVELOPMENT.md) · [Deutsch](DEVELOPMENT_de.md) · [Guide index](README.md)

# Development

## Contents

1. [Build and protocol generation](#build-and-protocol-generation)
2. [Save a player and inventory as JSON](#save-a-player-and-inventory-as-json)
3. [Copy a game object in memory](#copy-a-game-object-in-memory)
4. [Build a game object or player](#build-a-game-object-or-player)
5. [Reference a stored game object](#reference-a-stored-game-object)
6. [Open a zone or instance](#open-a-zone-or-instance)
7. [Create NPCs from a template](#create-npcs-from-a-template)
8. [Define NPC placements in a map](#define-npc-placements-in-a-map)
9. [Admit a player to an area](#admit-a-player-to-an-area)
10. [Configure a registered NPC behavior](#configure-a-registered-npc-behavior)
11. [Move a player on the server](#move-a-player-on-the-server)
12. [Assemble portable desktop images](#assemble-portable-desktop-images)
13. [Desktop client boundary](#desktop-client-boundary)
14. [Define terrain, entries and protection zones](#define-terrain-entries-and-protection-zones)
15. [Place and refill ground pieces](#place-and-refill-ground-pieces)
16. [Commit a possession order](#commit-a-possession-order)
17. [Maintain an offline world folder](#maintain-an-offline-world-folder)
18. [Connect the local Find Meadow](#connect-the-local-find-meadow)
19. [Simulate combat steps](#simulate-combat-steps)
20. [Connect local accounts and sessions](#connect-local-accounts-and-sessions)
21. [Configure NPC habitats and respawn](#configure-npc-habitats-and-respawn)
22. [Synchronize personal sight](#synchronize-personal-sight)
23. [Confirm personal victories](#confirm-personal-victories)
24. [Define public zone transitions](#define-public-zone-transitions)
25. [Commit merchant carts and direct swaps](#commit-merchant-carts-and-direct-swaps)
26. [Maintain the native account desktop](#maintain-the-native-account-desktop)
27. [Connect groups and private chat](#connect-groups-and-private-chat)
28. [Connect careers and training](#connect-careers-and-training)
29. [Connect personal quests](#connect-personal-quests)
30. [Configure custody and carrying limits](#configure-custody-and-carrying-limits)
31. [Connect workshops and equipment valuation](#connect-workshops-and-equipment-valuation)
32. [Configure private instances](#configure-private-instances)
33. [Edit and balance a world draft](#edit-and-balance-a-world-draft)
34. [Connect weapon phases and effects](#connect-weapon-phases-and-effects)
35. [Maintain the reference worlds](#maintain-the-reference-worlds)
36. [Verify separately assigned nodes](#verify-separately-assigned-nodes)
37. [Work with the private node protocol](#work-with-the-private-node-protocol)
38. [Connect wizard commands and world publication](#connect-wizard-commands-and-world-publication)
39. [Measure personal view load](#measure-personal-view-load)
40. [Checks](#checks)
41. [Maintain original models and courtyard artwork](#maintain-original-models-and-courtyard-artwork)

## Build and protocol generation
<!-- doc: id=v2.build kind=implementation audience=developer -->
<!-- relates: JADV-206 -->

From the project root run
`./mvnw -B -ntp clean package`.
[`account.proto`](../protocol/src/main/resources/account.proto)
defines the account and game messages. Maven runs `protoc` in the `protocol`
module and writes Java sources to `protocol/target/generated-sources/protobuf`.
The generated classes are in the `de.jadventure.facade.game.client.protocol`
Java package. The server and desktop client use the same Maven dependency,
`de.jadventure:protocol:2.0.0-SNAPSHOT`. The library also brings in the
Protobuf runtime. The Protobuf package `org.jadv.protocol` and wire version 3
are independent of the Java package and Maven version.

The [binary reference tests](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java)
read samples encoded by V1's `AccountPacket` and `Wire`. They cover the
presence of an empty `Play`, `enter` with the selected hero and vocation,
`move` with its base sequence and coordinates, and `take` with an explicit
inventory revision of zero and a separate possession receipt. V1 and
generated writers can emit fields in a different order. The empty
`Play` example also verifies byte-for-byte equality. These are checks of
the messages. The default local HTTP listener has no game endpoints.
The Find Meadow demo route requires explicit activation.

The generated messages provide encoding, parsing and field presence.
When porting client or server behavior, keep V1's session checks such as
greeting negotiation, size and duplicate-field checks, visit and release
authorization, and fragmentation and transfer handling at the transport
boundary. Keep V1's terrain mask and recall interpretation, delta
application, inventory receipt validation and `Struct` operation rules
in the corresponding adapters or application logic. Apply authorization
and game rules before passing commands to the domain.
[JADV-206](SPECIFICATION.md#v2-server-foundation)

On GitHub, [Build and verify](../.github/workflows/build.yml) runs the Maven
reactor on macOS ARM64 for pull requests and pushes to `main`. It validates
both documentation editions, the tracked rights inputs and the packaged
server and client notices. It selects the pinned Temurin build before Maven.
The separate [Sol review](../.github/workflows/codex-review.yml) reviews pull
requests using the existing repository workflow.

### Generate the local Maven site

From the repository root, select the project JDK and request the documentation profile.

```sh
. .mvn/temurin.sh
./mvnw -B -ntp -Pdocumentation test-compile site
```

Open `target/site/index.html`. The start page links to each module's JavaDoc
and project information. The protocol reference includes the generated
message types. The server reference expands Lombok in a temporary source tree
so the API includes its builders. The server and client also have a separate
test reference. The documentation run compiles the necessary sources and
stops at test compilation.

Update the English JavaDoc next to the Java changes. Explain how to use the type,
record its guarantees where they are enforced and link to that type from callers.
Keep examples aligned with the actual entry points and tests.
[P258](ACCEPTANCE.md#p258-check-the-local-maven-site)

## Save a player and inventory as JSON
<!-- doc: id=v2.persistence kind=implementation audience=developer -->
<!-- relates: JADV-209 -->

The [player](../server/src/main/java/de/jadventure/business/world/player/Player.java)
inherits `name` and optional `stackSize` from
[GameObject](../server/src/main/java/de/jadventure/business/world/GameObject.java).
A stack uses `count/maxCount` with a positive maximum. The
[inventory](../server/src/main/java/de/jadventure/business/world/player/Inventory.java)
holds ordered game objects and stores their maps in `elements`.
Each [attribute map](../server/src/main/java/de/jadventure/model/world/AttributeMap.java)
records the concrete Java class name in `class`.

The [persistence workflow](../server/src/main/java/de/jadventure/application/world/Persistence.java)
selects the generated restoration function for the stored class name.
The concrete type must be compatible with the expected type. The function
reads the [`Attributes`](../server/src/main/java/de/jadventure/model/world/Attributes.java),
calls the selected constructor directly and validates the complete
object. The inventory and its entries use the same registry. A renamed
class needs a binding for the previous name.

Use `Persistence` as a constructor parameter in a CDI bean. Its own
constructor takes the `Store` from the
[producer](../server/src/main/java/de/jadventure/bootstrap/PersistenceBeans.java).
Set `jadventure.v2.persistence.directory` to an existing writable
directory to use the file adapter. Without the setting the HTTP listener
starts and a file operation reports the missing directory. To check a
change to the wiring, run [P220](ACCEPTANCE.md#p220-check-constructor-injection).

`persistence.save(player)` derives the snapshot ID from the player.
The [`PersistenceId` enum](../server/src/main/java/de/jadventure/application/world/PersistenceId.java)
associates classes with ID functions. The first matching entry applies to
the class and its subclasses. `Player` and its subclasses use `player/`
and the name lowercased with `Locale.ROOT`. When no entry matches, saving
raises `IllegalArgumentException` with `Object cannot be saved`.
Embedded inventory objects use their attribute maps and need no ID rule.

`GameObject pangadil = persistence.load("player/pangadil")` loads that
address. The saved class still selects the concrete type. Java checks
assignments to a narrower type. Player snapshots no longer include a
separate `id` field. An `id` field in an older snapshot is ignored, and
the existing file remains available through its stored address.

The [JSON file adapter](../server/src/main/java/de/jadventure/data/world/JsonAttributeStore.java)
maps lowercase `type/name[#number]` IDs to files in the chosen directory.
For example, `player/pangadil` maps to `player~pangadil.json`. Saves replace
the addressed file atomically on a supported file system.
The [example test](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java)
stores a player holding a potion with `stackSize` of `3/20` and loads the
player by the derived ID. An inventory subtype is restored from its full
class name. To try another stack size, change the
value in the example and its assertions, run
[P215](ACCEPTANCE.md#p215-check-the-player-json-round-trip), then restore
the original values. The test uses a temporary directory without starting the server.


## Copy a game object in memory
<!-- doc: id=v2.copy kind=implementation audience=developer -->
<!-- relates: JADV-210 -->

Use `Player copy = persistence.copy(player)` to copy the player's current
state. The persistence workflow reads the object's attribute map and calls
the same attribute constructors as a file load. It consults neither the
snapshot ID rules nor the file store. Each embedded object in the map is
constructed anew. Include fields in the map and restore them in the
attribute constructor when adding state that needs to survive a copy.
An invalid map or a class without the required public constructor results
in `IllegalArgumentException`.

Run [P216](ACCEPTANCE.md#p216-check-an-in-memory-copy) to check a player
with a stack and an infused potion. To exercise a different effect, edit
the potion's effect and the matching assertion in the example test, run
P216, then restore both values.
[JADV-210](SPECIFICATION.md#v2-server-foundation)

## Build a game object or player
<!-- doc: id=v2.builders kind=implementation audience=developer -->
<!-- relates: JADV-211 -->

```java
GameObject potion = GameObject.builder().name("Trank").stackSize("3/20").build();
Player player = Player.builder().name("Pangadil").inventory(new Inventory(List.of(potion))).build();
```

Lombok `@SuperBuilder` exposes inherited fields in the player builder.
Annotate a subclass with `@SuperBuilder` to add its own builder fields.
Omitting `stackSize` creates an individual object. The builder checks the
same name, stack and inventory constraints as direct construction. File
loads and in-memory copies use the registered restoration function.
[JADV-211](SPECIFICATION.md#v2-server-foundation) · [P217](ACCEPTANCE.md#p217-check-the-game-object-builders)

## Reference a stored game object
<!-- doc: id=v2.managed-objects kind=implementation audience=developer -->
<!-- relates: JADV-212 -->

Inject [ObjectManagement](../server/src/main/java/de/jadventure/application/world/ObjectManagement.java)
into server code. Use `Id<Player> link = management.id("player:pangadil", Player.class)`
to keep a link without reading the file. Call `link.get()` when an operation
needs the player. Keep the ID between operations to let the manager release
the object. In attributes, store the address string from `link.id()`. After
reading it, recreate the link through the manager. The ID also accepts
the previous spelling `player/pangadil` and uses the existing snapshot files.

`management.load(address, Player.class)` loads immediately and returns an
ID based on the loaded object. While it is active, both the requested and
derived addresses use the same reference. A resolved ID can remember the
original snapshot address for reload when the file under its own ID is
missing. To persist a link that can be resolved after a restart, use an
address that has a snapshot, or first save the object under its own ID.
Loading and unloading do not write files.

`management.unload(link.id())` empties the shared handle and removes its
addresses. The next `get()` can read the stored state again. File and
restoration errors propagate as `IOException`. An incompatible requested
type raises `ClassCastException`. A later call can retry after the cause
is fixed. [JADV-212](SPECIFICATION.md#v2-server-foundation) · [P218](ACCEPTANCE.md#p218-check-managed-object-references)

The [attribute contract](GameObject.md) describes generated restoration,
defaults and validation. The [object management guide](ObjectManagement.md)
details handle resolution and lifecycle.

## Open a zone or instance
<!-- doc: id=v2.maps kind=implementation audience=developer -->
<!-- relates: JADV-213 -->

Inject [WorldMaps](../server/src/main/java/de/jadventure/application/world/WorldMaps.java).
The exercise map has a 6 × 4 grid, a start at `(1, 1)` and the
`nordtor` gate at `(4, 3)`, using zero-based columns and rows. Open
the shared zone with `worldMaps.openZone("map:uebungsplatz")` or create a
new run with `worldMaps.createInstance("map:uebungsplatz")`. Use
`instance.setGateOpen("nordtor", true)` to change the state of that run.
Areas can run without a snapshot directory. With a configured directory,
`persistence.save(instance)` writes the state explicitly.

`Map` is a `GameObject` too. `persistence.save(map)` writes its attributes
to `map~uebungsplatz.json` in the snapshot directory. If this file is
absent, the store reads the [bundled exercise map](../server/src/main/resources/maps/uebungsplatz.json)
with the same attribute decoder. To try a new gate position, stop the
server, copy the bundled file into the configured snapshot directory as
`map~uebungsplatz.json`, change the coordinates of `nordtor` and restart.
Keep the gate ID so saved areas can still apply its state. To undo the
edit, restore the previous file while the server is stopped and restart.

```json
{
  "class": "de.jadventure.business.world.area.Instance",
  "name": "uebungsplatz",
  "map": "map:uebungsplatz",
  "openGates": ["nordtor"],
  "instanceId": "fba06f6c-871c-42d2-8b5a-598ad7065894"
}
```

Use the object manager to unload and reload the saved run under
`instance:<uuid>`. Reopening `zone:uebungsplatz` through WorldMaps reuses
the active zone or restores its saved state. New and restored areas use
the current map definition after a restart. Older snapshots still supply
their map ID and gate state. The old
`mapRevision` field has no effect and is omitted on save.
[JADV-213](SPECIFICATION.md#v2-server-foundation) · [P219](ACCEPTANCE.md#p219-check-area-state-after-a-map-change)

## Create NPCs from a template
<!-- doc: id=v2.npc-templates kind=implementation audience=developer -->
<!-- relates: JADV-214 -->

The [bundled orc soldier](../server/src/main/resources/npcs/ork-soldat.json)
is a regular `NpcTemplate` snapshot. With a configured snapshot directory,
use `persistence.save(template)` to write `npc~ork-soldat.json`. The store
uses the bundled attributes when no file exists for that ID. A local
template can use a different display name while keeping the same key.

```java
Instance first = worldMaps.createInstance("map:uebungsplatz");
Instance second = worldMaps.createInstance("map:uebungsplatz");
Npc firstOrc = first.npcs().getFirst();
Npc secondOrc = second.npcs().getFirst();
firstOrc.setHealth(12);
```

Both orcs start with the template's maximum health of 30. After the last
line only the first orc has 12 health. Saving an instance embeds its NPC
attributes alongside its other state. To change the example template,
stop the server, edit `maxHealth` in the local snapshot and restart.
New NPCs use that maximum. Saved NPCs retain their own values. Restore
the previous snapshot while stopped to undo the definition change.
[JADV-214](SPECIFICATION.md#v2-server-foundation) · [P221](ACCEPTANCE.md#p221-check-npc-templates-and-instance-isolation)

## Define NPC placements in a map
<!-- doc: id=v2.npc-placements kind=implementation audience=developer -->
<!-- relates: JADV-215 -->

[The exercise map](../server/src/main/resources/maps/uebungsplatz.json)
places a guard at the north gate. Each `npcPlacements` entry supplies a
unique `id`, a `position` with `x` and `y` inside the map, and a
`template` ID. `WorldMaps.createInstance` creates these NPCs automatically.
Saved instances keep their NPCs. Offline edits must keep referenced
placement keys and saved cells valid. Moving a starting cell only
affects new instances.
[JADV-215](SPECIFICATION.md#v2-server-foundation) · [P222](ACCEPTANCE.md#p222-check-npc-placements)

## Admit a player to an area

<!-- doc: id=v2.player-visits kind=implementation audience=developer -->
<!-- relates: JADV-216 -->

Inject `PlayerVisits` into server code. With a snapshot directory and a
player named `Erin`, use the exercise map's `start` entry as follows.

```java
AreaId zone = new AreaId("zone:uebungsplatz");
PlayerVisits.Visit visit = playerVisits.enter(player, zone, "start");
persistence.save(player);
playerVisits.leave(visit);
Player restored = persistence.load("player/erin");
PlayerVisits.Visit current = playerVisits.restore(restored);
```

```json
{"location": {"area": "zone:uebungsplatz", "x": 1, "y": 1}}
```

The example above is the location portion of the player snapshot with
the bundled map. Coordinates are zero-based, with `x` as column and `y`
as row. `Player` reads the optional `location` through `Attributes`. An
older snapshot leaves the location empty. `AreaId` accepts canonical
`zone:<map-key>` and `instance:<uuid>` addresses. Use the same `enter`
call with an instance ID to enter a particular run. A saved instance must
be available on restore if its runtime object has been unloaded. An
unsaved run that has been unloaded is unavailable. Permanent completion
of a saved run belongs to the instance lifecycle.

The `start` entry uses the map's `start` cell. An unknown entry, a
closed gate, absent or blocked terrain or a cell outside the map prevents entry. When
`restore` fails, the caller can use `enter` with a known destination. An
accepted entry replaces the earlier visit. Keep the returned token on the
server for `requireCurrent` and `leave`. To check an offline change, stop
the server, edit `start` in the local map snapshot within its bounds and
restart. A fresh entry uses the new cell. A restored visit uses its saved
cell when it is still usable. Restore the previous file while stopped to
roll back the change.
[JADV-216](SPECIFICATION.md#v2-server-foundation) · [P223](ACCEPTANCE.md#p223-check-player-entry-and-restoration)

## Configure a registered NPC behavior

<!-- doc: id=v2.npc-behavior kind=implementation audience=developer -->
<!-- relates: JADV-217 -->

The [orc soldier template](../server/src/main/resources/npcs/ork-soldat.json)
selects the gate watch by its `npc-behavior:` ID. The optional `behavior`
attribute in the template contains the ID and parameters. The parameter
`checksBeforeAlert` is a positive 32-bit integer measured in observations.

```json
{"behavior": {"id": "npc-behavior:gate-watch", "parameters": {"checksBeforeAlert": 2}}}
```

```java
Instance run = worldMaps.createInstance("map:uebungsplatz");
Npc guard = run.npcs().getFirst();
run.setGateOpen("nordtor", true);
NpcBehaviorRegistry behaviors = NpcBehaviorRegistry.builtIns();
guard.observeGate(behaviors, run.isGateOpen("nordtor"));
```

```json
{
  "behavior": {
    "reference": {"id": "npc-behavior:gate-watch", "parameters": {"checksBeforeAlert": 2}},
    "state": {"openChecks": 1}
  }
}
```

The template excerpt, server call and resulting NPC snapshot excerpt
show one open observation. `openChecks` starts at zero, reaches the
configured threshold after consecutive open observations, and returns to
zero after a closed observation. The caller supplies the gate state.
Loading a snapshot validates the data and preserves the saved count.
An absent `behavior` in an older template or NPC snapshot stays absent.

To try a different threshold, stop the server with a configured snapshot
directory and change `checksBeforeAlert` in a saved `npc~ork-soldat.json`.
Restart and create a fresh instance of the exercise map. Existing saved
NPCs retain the threshold and count captured in their own snapshot.
Replace the prior template file while stopped to undo the definition
change. To exchange executable behavior, register a compiled implementation
under the same ID in `NpcBehaviorRegistry` and rebuild. Keep the existing
parameter and state contract for compatibility with saved guards.
[JADV-217](SPECIFICATION.md#v2-server-foundation) · [P234](ACCEPTANCE.md#p234-check-registered-npc-behavior)

## Move a player on the server

<!-- doc: id=v2.player-movement kind=implementation audience=developer -->
<!-- relates: JADV-219 -->

Use the current `PlayerVisits` token and a monotonic time reading in
nanoseconds. Cells are `Map.Cell` and gaits are `GridMovement.Gait`.
From the bundled exercise map's entry at `(1, 1)`, this requests a step
to `(2, 1)`. The caller drives steps with `advance`.

```java
long start = System.nanoTime();
if (playerVisits.requestMove(visit, new Cell(2, 1), Gait.WALK, start) == PlayerVisits.MoveResult.ACCEPTED) {
    PlayerLocation confirmed = playerVisits.advance(visit, System.nanoTime());
}
```

To observe the position in this example, call `advance` on the first
due tick at least 500 milliseconds after the request. Before that it
returns `(1, 1)`. Use `playerVisits.stop(visit)` to stop. Set a new
destination or gait by calling `requestMove` again. `UNREACHABLE` leaves
the player in place. `SEARCH_LIMIT` reports that the search exhausted
its budget of 16,384 visited cells. In both cases the caller can request
a different target.

To check the map dependency, put a copy of the bundled exercise map in
a local snapshot directory while the server is stopped. Move `nordtor`
to `(2, 1)` and start the server. With the gate closed in the zone,
`requestMove` rejects that destination. Restore the earlier map file
offline and run P224 to check the original behavior.
[JADV-219](SPECIFICATION.md#v2-server-foundation) · [P224](ACCEPTANCE.md#p224-check-server-side-movement)

## Assemble portable desktop images
<!-- doc: id=v2.portable-image-build kind=implementation audience=developer -->
<!-- relates: JADV-224 JADV-232 JADV-242 -->

Build the ordinary Maven packages first. `scripts/build-desktop-image`
combines the verified client and server packages, the platform's pinned
LWJGL archives and the unmodified upstream Temurin JRE. The builder works
on any development platform with Python 3.12 or later and accepts a local
`--cache` of the pinned inputs. The build outputs an archive and its
SHA-256 sidecar. The archive includes `FILES.sha256`, the provenance sheet
and all original notices. `--verify IMAGE` checks the unpacked package
against the required archives, original notices and the complete reviewed
JRE file list independently of `FILES.sha256`. The exact Temurin source
archive is listed for every target in the
[desktop provenance](../legal/desktop/sources.tsv).

[DesktopLaunch](../client/src/main/java/de/jadventure/client/DesktopLaunch.java)
starts each child with the bundled runtime. Only the macOS window needs
the macOS first-thread flag. `PreviewClient` checks X11 or Wayland before
starting the Linux event loop. [P268](ACCEPTANCE.md#p268-check-portable-desktop-images)

## Desktop client boundary
<!-- doc: id=v2.client-boundary kind=implementation audience=developer -->
<!-- relates: JADV-218 -->

The [client module](../client/pom.xml) builds the V1-derived window and
displays a local sample. The runtime package is under `client/target/app`.

| Group | Reuse and adapter boundary |
| --- | --- |
| Entry and window | [PreviewClient](../client/src/main/java/de/jadventure/client/PreviewClient.java) uses the jME start and SDL event path from V1 `Launcher`. V1's account flow, window profiles and packaged service launcher have separate dependencies. |
| Scene and rendering | [MeadowScene](../client/src/main/java/de/jadventure/client/MeadowScene.java) keeps the V1 procedural miniature. V1 personal and wall renderers need filtered terrain, actors, items and reviewed model inputs. |
| Camera and input | [CameraRig](../client/src/main/java/de/jadventure/client/CameraRig.java) uses V1 projection, pan and zoom. The preview adapts the camera portions of V1 `DeskInput`. Local position and viewport values take the place of V1 actor, terrain patch and tool types. |
| Workspace, wizard and authoring | Docked tools, inventory, wizard and authoring views need confirmed actions, session permissions and profile handling at their adapters. |
| World and transport | [PreviewFrame](../client/src/main/java/de/jadventure/client/PreviewFrame.java) uses generated `Transport`, `VisibleActor` and `TerrainDelta`. The local actor position is in metres east and north. The extent packs width-minus-one in the low 15 bits and height-minus-one above it. The V1 world module and session codecs stay outside the preview. A live adapter needs authorization, negotiation and view reconstruction. |

Change the synthetic actor's starting coordinates and matching terrain
eye position in `PreviewFrame.example`, rebuild, and rerun the tests. The
projection test's expected centre must follow the changed position. Undo
the fixture change and rebuild to restore the original centre. The native
probe sends a right-button drag during startup. The position must change
before the first frame update. The SDL wheel event that follows checks
the camera frustum on the rendered window.
[P229](ACCEPTANCE.md#p229-check-the-v1-desktop-preview)

## Define terrain, entries and protection zones

<!-- doc: id=v2.map-terrain kind=implementation audience=developer -->
<!-- relates: JADV-220 -->

With the server stopped, save a map definition such as `map/ufer`
in the local snapshot directory. This complete example creates a map
with a 32×1 chunk and a 1×1 chunk.

```json
{
  "class": "de.jadventure.business.world.area.Map",
  "name": "ufer",
  "width": 33,
  "height": 1,
  "start": {"x": 31, "y": 0},
  "gates": {},
  "terrain": [
    {"x": 0, "y": 0, "rows": ["................................"]},
    {"x": 1, "y": 0, "rows": ["."]}
  ],
  "entries": {"east": {"x": 32, "y": 0}},
  "protectionZones": [{"x": 31, "y": 0, "width": 1, "height": 1}]
}
```

Map axes count cells from zero. The `x` and `y` values inside
`terrain` are zero-based chunk indices. A dot means walkable and
`#` means blocked terrain. Each chunk has exactly the rows and columns
that fit inside the map. Definitions without `terrain` retain their
implicit floor. An explicit empty list makes every cell unavailable.
The `entries` keys may contain lowercase letters, digits, underscores
and hyphens. The first character must be a lowercase letter or digit.
The name `start` is reserved for the default entry.

After startup, call `PlayerVisits.enter(player, new
AreaId("zone:ufer"), "start")` and walk from `(31, 0)` to `(32, 0)`.
The same zone also offers the entry named `east`. `Map.isProtected`
identifies `(31, 0)` as protected. `Map.allowsHarm` requires walkable
endpoints and checks the straight segment between their cell centers.
Touching a rectangle, including its boundary, blocks the action. To check a missing chunk,
remove chunk `(1, 0)` offline and restart. Admission at `east` and
movement there fail. Restore the chunk offline, restart and run P225.
[JADV-220](SPECIFICATION.md#v2-server-foundation) · [P225](ACCEPTANCE.md#p225-check-terrain-and-area-isolation)

## Place and refill ground pieces
<!-- doc: id=v2.ground-items kind=implementation audience=developer -->
<!-- relates: JADV-221 -->

The [Find Meadow](../server/src/main/resources/maps/fundwiese.json) places
two shields and a stack of three pebbles. The map entries specify a local
ID, zero-based cell, template address and refill delay in seconds. The
[shield](../server/src/main/resources/items/uebungsschild.json) and
[pebbles](../server/src/main/resources/items/flusskiesel.json) are
separately saved item templates. Changing a template affects future pieces.

```java
var zone = worldMaps.openZone("map:fundwiese");
var piece = zone.findSites().getFirst().piece().orElseThrow();
var now = Instant.parse("2026-01-01T10:00:00Z");
var handle = objects.load("zone:fundwiese", Area.class).reference().orElseThrow();
var removed = worldMaps.takeGroundPiece(handle, piece.pieceId(), now).orElseThrow();
persistence.save(zone);
worldMaps.refillGroundItems(new AreaId("zone:fundwiese"), now.plusSeconds(30));
persistence.save(zone);
```

Server code supplies the time and drives the refill call, including after
a restart. A refill checks the active or restored area by its ID. It
resolves templates for due sites before publishing replacement pieces.
An unloaded area handle cannot remove a piece. The caller saves the area when the new state should be durable. Removal
returns the piece with its original identity and attributes. An inventory
transaction must still confirm the ownership change.

The site's snapshot saves its placement ID in `name` and embeds the item
or stores `refillAt` as a UTC instant with `replacementId`. The item has
no location field. An area with no saved sites keeps an empty list. Change
a position or delay in a local map definition while the server is stopped,
then restart. Existing sites take the current location and future delay
from the map. A pending deadline and an existing piece's own attributes
stay in the snapshot. Removing an ID still used by a saved site prevents
restoration. To roll back, restore the previous map file while stopped.
[P226](ACCEPTANCE.md#p226-check-ground-pieces-and-refill)

## Commit a possession order

<!-- doc: id=v2.possession-booking kind=implementation audience=developer -->
<!-- relates: JADV-222 -->

Call the injected `PossessionService` with a current `PlayerVisits.Visit`.
The Find Meadow has a reachable shield by the entry. Obtain `shieldId`
from `Area.findSites()` and supply the server's UTC time as `now`.
Reuse the same order UUID and parameters after losing a response.

```java
var pickup = new Order(orderId, Action.PICKUP, shieldId);
var receipt = possessionService.submit(visit, pickup, now);
if (receipt.result() == Result.APPLIED) {
    possessionService.submit(visit, new Order(equipId, Action.EQUIP, shieldId), now);
}
```

`Order`, `Action` and `Result` belong to `PossessionReceipt`.
`Player.inventory()` combines old inventory entries and newly carried
pieces. Already identified legacy pieces move into bookable ownership
with their UUIDs. Generic legacy entries occupy ordinary inventory
slots. Their old attributes have no mass field and count as zero grams.
`player.ownership().possessions().hands()` returns explicit hand
slots with piece IDs. A two-hander shows the same ID in both hands.
`SPLIT` requires a positive amount and `MERGE` an existing compatible
target stack. `STORE` and `RETRIEVE` move items between carried inventory
and personal storage. `DROP` places a piece at the confirmed player
location. A later successful pickup uses the same UUID.

Optional `unitGrams` in the item template sets the positive unit mass
for new pieces. The defaults are 100 for material, 1,500 for a sword,
3,000 for a shield and 4,000 for a two-hander. To check overloading, set
a mass above 37,500 grams on an isolated template while the server is
stopped. New pieces will be too heavy to pick up. Restore the earlier
template offline and rerun P227. Saved pieces keep their original mass.
Use the booking service to handle ground and player state together.
[JADV-222](SPECIFICATION.md#v2-server-foundation) · [P227](ACCEPTANCE.md#p227-check-possession-booking)

## Maintain an offline world folder
<!-- doc: id=v2.offline-world kind=implementation audience=developer -->
<!-- relates: JADV-223 -->

The [sample manifest](../server/src/test/resources/world-folder/World.json)
declares format `1`, a world `uuid`, `definitions` and `media`. Each
definition declares an `id`, a stable `uuid`, its `origin`, `license`
and a list of required media names. Its typed address selects the file in
`definitions/`. For example `npc:wache` uses `definitions/npc~wache.json`.
The file is a V2 attribute map with the corresponding concrete `class`.
Its own `name` for maps or `key` for templates must match the address.
Each local media file under `media/` declares its filename, SHA-256,
origin, licence and `scope: offline`. The loader limits media to 16 MiB
per file and 64 MiB per package, including merged packages. It checks
these bounds while reading the bytes.

The [catalog](../server/src/main/java/de/jadventure/application/world/authoring/WorldCatalog.java)
resolves `extends` only between item templates or between NPC templates.
The child's own attributes take precedence over the complete parent
defaults. For example, edit `maxHealth` in the
[parent guard](../server/src/test/resources/world-folder/definitions/npc~wache.json)
in a local copy. Validate it and open `map:uferprobe`. The descendant
guard receives the new health, while its own name is retained. Restore the
previous parent file to roll back. Cycles report the chain of addresses.
The server validates explicit chunk data, typed placement references and
the behavior ID and parameters through the normal constructors.

`rename` updates addresses, typed placement references and parent links
and prints each change. The definition retains its UUID. `compare`
matches definitions by UUID and shows changed attribute and manifest
fields. Media values are compared by filename and recorded evidence.
`export` copies the whole checked dependency set. `import` merges two
complete packages and retains the receiving world's UUID. Conflicting
definition IDs, UUIDs or media stop the operation. All write commands
publish a validated package to a new directory outside all input worlds.
The tool checks the real directories even when paths use symbolic links.
The tool prepares the complete package beside the destination. On Windows,
publishers coordinate through `.jadventure-world.lock` in the parent directory.
The OS lock is released after publication. The tool verifies that the output
name is free and then moves the staged tree there atomically. On POSIX, the
atomic move replaces the tool's own empty destination reservation. Failures
clean up the unpublished staging tree and any unused reservation. Review the
content rights and provenance separately before any reuse or distribution.
The graphical editor's [grid adapter](../server/src/main/java/de/jadventure/application/world/authoring/MapDraft.java)
edits ordinary map attributes. Change the catalogue in
[SceneArtwork](../protocol/src/main/java/de/jadventure/facade/game/client/protocol/SceneArtwork.java)
when adding an appearance supported by the regular client. The
[graphical editor check](ACCEPTANCE.md#p260-check-the-graphical-world-editor)
covers validated placement edits, chunk coordinates, export and client release.

[P246](ACCEPTANCE.md#p246-check-the-offline-world-folder)

[DefinitionDraft](../server/src/main/java/de/jadventure/application/world/authoring/DefinitionDraft.java)
uses checked catalogue inheritance to display each field's origin. Its
tabs follow manifest UUIDs. A reset removes the local first-level key;
a rename delegates typed reference updates to the catalogue. The workbench
checks the opened and imported catalogues again before offline export.
[WorldBalance](../server/src/main/java/de/jadventure/application/world/authoring/WorldBalance.java)
restores ordinary class gear and compares the resolved combat rule with
accepted releases in a fresh store. The optional final class argument of
`world-folder fight` runs the same single-class report as the workbench.
[AnimalAuthorPreview](../client/src/main/java/de/jadventure/client/view/AnimalAuthorPreview.java)
samples the same original rigs as the ordinary client at a chosen phase
fraction. The server's detached NPC supplies the collision flag.
[P262](ACCEPTANCE.md#p262-check-graphical-definitions-and-balancing)

## Connect the local Find Meadow
<!-- doc: id=v2.local-meadow kind=implementation audience=developer -->
<!-- relates: JADV-224 -->

The server registers `/local/meadow` on explicit opt-in and accepts
WebSockets from IPv4 loopback with a matching Host and no browser
Origin header. Each binary message holds one generated `Transport`.
The demo greeting uses version 3 and zero feature flags. A session uses
`enter`, `play` with `move`, `pickup` or `equip`, and `leave`. Entry assigns
visit and release 1. Each connection has its own request counter.

One worker calls `PlayerVisits` and `PossessionService` away from the HTTP
event loop. A shared admission gate stops accepting socket callbacks on
shutdown. The worker drains accepted work and saves remaining visits.
A failed save produces no `LEFT` confirmation. Message length, pending
commands and pending sends are bounded per connection. The inventory
revision identifies confirmed possessions. The worker confirms due
steps and sends full frames when visits
and game state change. Ground entries have coordinates. Private carried
entries include a type without coordinates. The other player gets the
visible kind of equipped gear. The client adopts network events on the
jME owner thread, draws the confirmed figure and shield markers and
reuses the existing SDL input and camera.

[P230](ACCEPTANCE.md#p230-check-two-local-desktop-profiles)

## Simulate combat steps
<!-- doc: id=v2.combat kind=implementation audience=developer -->
<!-- relates: JADV-225 -->

The server caller starts an area's clock with `CombatService.advance(visit, 0)`
and supplies each consecutive step. A newly or again occupied area starts
at the current world step. A continuing area can catch up one step at a time.
New orders and revival require the area to reach the current world step.
Earlier accepted orders retain their exact targets during catch-up. Later
visits receive their own phases and movement only at the current world step.
Their occupied cells still block movement. `inCombat(visit)` reads the
personal deadline even in a zone whose combat clock has yet to start. Step 1 is 50,000,000
nanoseconds. Movement requests use the same time base. `submit(visit, order)`
binds an order UUID, a `CombatActionId` and either a `NpcTarget` or
`PlayerTarget` identifier. The `Receipt` reports admission. The list of
`Release` values reports release or cancellation at a subsequent step.
Only the original active visit can cancel the exact earlier order with
`cancel(visit, orderId)`. A repeat of the same cancellation preserves any
other pending action.

For an example, follow the confirmed sword and step 17 in
[CombatServiceTest](../server/src/test/java/de/jadventure/application/world/CombatServiceTest.java). To try a change, lower two-handed reach from two
cells to one in [CombatActions](../server/src/main/java/de/jadventure/business/world/combat/CombatActions.java). The gate case reports `RANGE` from
two cells away. Restore the value and run [P236](ACCEPTANCE.md#p236-check-combat-steps). A [Player](../server/src/main/java/de/jadventure/business/world/player/Player.java) loaded
without `combatVitals` starts at full resources. Ordinary save calls capture
confirmed state. Channel actions, combat receipts and revival offers apply
to the running process.

[JADV-225](SPECIFICATION.md#v2-server-foundation) · [P236](ACCEPTANCE.md#p236-check-combat-steps)

The combat turn derives eligible weapon use from actual health loss after defense
and health allocation. It combines opponents by weapon family and uses the highest
eligible level for each family in the original release. [WeaponPractice](../server/src/main/java/de/jadventure/business/world/combat/WeaponPractice.java)
owns the tenth-rank arithmetic and sparse attributes with original order UUIDs.
Player snapshots reuse this state during departure, travel, career and item booking.
The generated private combat view exposes ranks and exact primary ability sources.
The desktop uses authorized frames to maintain shortcuts. A correlated reply
can update feedback independently. [P263](ACCEPTANCE.md#p263-check-weapon-practice-and-ranked-shortcuts)


## Connect local accounts and sessions
<!-- doc: id=v2.account-access kind=implementation audience=developer -->
<!-- relates: JADV-226 -->

`AccountWire` negotiates the local v3 profile with correlation and authority generations before credentials are sent. `AccountLink` tracks request ID, visit and generation. Browser forms and WebSocket requests use the same account service on the account worker. `AccountWorld` opens a real `PlayerVisits.Visit` from the selected character UUID and validates that visit on gameplay orders and receipt lookup. Responses contain status codes and authorized game data.

`Account.account_admin` advertises the current account role on its own
playable roster. Outside the world, `admin-roster` accepts the target
login and returns `Account.admin_roster`. `LocalAccounts` rechecks the
exact authorization generation and role while reading the register.
The typed result contains only name and race.

`delete-preview` and `delete-confirm` use `Roster.selected` for the character UUID and `Account.replacement` for the accepted order UUID. Browser forms keep their own offer. `LocalAccounts` publishes the new register after atomic storage. `Store.saveAll` can retire exact addresses together with the updated snapshots. A retired legacy save cannot load after restart. `AccountSocket` retries cleanup per character. `CombatService` releases the visit after the quiet period.

[JADV-226](SPECIFICATION.md#v2-server-foundation) · [P231](ACCEPTANCE.md#p231-check-local-accounts-and-sessions) · [P255](ACCEPTANCE.md#p255-check-character-deletion-and-session-cleanup)

## Configure NPC habitats and respawn
<!-- doc: id=v2.npc-habitat kind=implementation audience=developer -->
<!-- relates: JADV-228 -->

An NPC template can use `npc-behavior:patrol-guard`, `npc-behavior:prey`,
`npc-behavior:pack`, `npc-behavior:alpha` or `npc-behavior:dragon`.
`sight` measures visibility in grid cells. `interval` measures combat steps
between movements. Existing gate-watch parameters keep their meaning.
The entry in `npcPlacements` supplies the home, patrol, territory and
replacement policy.

```json
{
  "id": "watch",
  "position": {"x": 2, "y": 2},
  "template": "npc:guard",
  "habitat": {
    "patrol": [{"x": 3, "y": 2}, {"x": 4, "y": 2}],
    "territoryRadius": 6,
    "minimumLevel": 2,
    "maximumLevel": 4,
    "respawn": {"kind": "FIXED", "seconds": 30}
  }
}
```

For a budgeted guard, prey, pack member or alpha, add an optional
`behavior.parameters.hunt` object. Use this example with the reference
allocation and the registered alpha role.

```json
{"helpers":1,"callRadius":3,"returnSteps":15,"restSeconds":4,"regenSeconds":2,"regenPercent":40}
```

A live encounter recruits at most `helpers` eligible pack members once.
The rule caps the setting at zero for guards and prey, one for pack
members and two for alphas. The optional `callRadius` ranges from 1 to 8
cells and requires an authorized helper. The default radius is 5.
`returnSteps` ranges from 0 to 100 and applies as a minimum interval over
the NPC's normal movement interval. `restSeconds` and `regenSeconds`
range from 1 to 30. Defaults are 3 and 1. `regenPercent` ranges from 0
to 50 and defaults to 25. Zero disables healing during the return.
The destination still has to be walkable and unoccupied before the NPC can
regain full health and rest. Only the original NPC stores its `huntTiming`
when the area is saved. The timer never carries a target into the next
load. Compare the budget and run the [P274 check](ACCEPTANCE.md#p274-check-authored-npc-hunt-profiles)
before publishing. Restore the earlier profile in the offline draft to
revert it for NPCs created from that draft.

For hunting clocks, set `kind` to `HUNT` and supply `minimumSeconds` and
`huntArea`. Placements with the same hunting region ID share observed
hunting units in the same loaded area. Omitting `habitat` keeps the legacy
stationary placement with no automatic return. Saved areas load their
recorded NPC lists. A zone with an older empty list stays empty on load.

To see a boundary, keep the gate closed in the [guard test](../server/src/test/java/de/jadventure/application/world/NpcWorldTest.java) and
compare its confirmed cell. Restore the fixture and run [P235](ACCEPTANCE.md#p235-check-npc-behavior-and-respawn). For an empty
area call `CombatService.advance(areaId, step, now, groups)` with confirmed
group IDs and the same simulation clock as the other areas. The call checks
wall-clock deadlines and returns effective contribution data once world locks
are released. [JADV-228](SPECIFICATION.md#v2-server-foundation)

## Synchronize personal sight
<!-- doc: id=v2.personal-view kind=implementation audience=developer -->
<!-- relates: JADV-227 -->

`PersonalViews.open(visit)` binds a view to an already authorized visit.
The caller holds the `Session` handle inside the connection that owns
that visit. `frame(session, base, rebuild)` confirms sight and exploration.
`walk` and `approach` check released walkable ground. `groundTarget`
resolves a previously released floor reference only while still visible.
Pickup remains a possession booking.

`TerrainSight` checks the entire line from the center of the confirmed
cell. Closed gates, opaque ground and missing chunks stop the ray.
The opaque destination tile itself can remain visible. Use `~` in a
terrain row for a transparent obstacle. It blocks movement and allows
sight. `Exploration` stores the last personally observed fixed terrain
symbols in its own `GameObject` with the character and area identity.
Only personally seen changes refresh those symbols. Actors, ground pieces
and current gate states never enter this snapshot.

The generated `Transport` carries visit and release. Account operation
`frame` supplies `Play.sequence` and `Play.base`. A zero base replaces
the scene. A delta without terrain retains the confirmed window.
`TerrainDelta` uses absolute world coordinates with 15 bits per axis
and a 96 × 96-cell window. `own` and `recalled` are ordered little-endian
pairs of 16-bit window index and symbol. `hide` withdraws visibility
through a bit mask. Object withdrawals use `actor:<key>` or `item:<key>`.
Changing the window yields a fresh filtered baseline.

`PersonalViewState` consumes only the matching visit and release. A gap
clears the scene and asks for base 0. `PersonalViewScene` draws observed
fields in colour and personal memory in grey. The docked map projects the
same confirmed terrain and observer position. It displays the current
96 × 96-cell release rather than requesting additional terrain. The map
position and click geometry share the released world origin. Camera
controls update `CameraRig` locally using the effective viewport after
docking. The terrain projection and remembered cells remain tied to
confirmed player movement.

A hit in the world gathers the current identified figures at that cell.
The choice keeps the exact authorized references and sorts its entries
for display. Choosing a row changes the local target. A later action
revalidates the reference through `AccountDesktopView` and the existing
generated play request. A baseline gap, withdrawal or visit change clears
the map, open choices and obsolete targets.

The account greeting requires features 16 and 32 together. The native
desktop also offers optional feature 8 before login. When the server
offers feature 8 in its greeting, the server sends one `Transport.update`
at a time for the exact visit and release. The account pulse combines
world changes while the renderer holds that credit. The render thread
applies a matching delta and the account worker sends `Transport.applied`
with its sequence. A gap clears the scene and sends `Transport.rebuild`
for the discarded sequence. In either case the next observation is
constructed under the same sight rules as a poll. View feedback carries
no command request number. The separate response queue delivers action
replies and original receipts while the observer still owes a confirmation.
Clients with the earlier profile continue to poll one frame at a time. A new visit or account takeover assigns a new release and starts the sequence again. Public character labels come from the verified account roster. Storage identities stay on the server. After an uncertain possession response, the owner can query the original receipt by order UUID.

A personal pickup commits its opaque release alias alongside the
possession receipt. The exact retry returns that receipt after
restart. A different alias cannot reuse the same order. Rejected
private pickup receipts release no piece UUID. Carried inventory and
the receiver's own equipped slot identities follow confirmed ownership.
Other observers receive only visible equipment categories.

An error replying to an outstanding frame poll withdraws the view until
base 0 is applied. Play errors apply to the command. After terrain
withdrawal, remaining actors and ground pieces must still occupy
currently visible cells.

[P232](ACCEPTANCE.md#p232-check-personal-sight-and-resynchronization)

## Confirm personal victories
<!-- doc: id=v2.rewards kind=implementation audience=developer -->
<!-- relates: JADV-229 -->

`CombatService` records effective contributions in the active area. The
transition from alive to dead captures the defeated UUID and beneficiaries
in `NpcDefeat`. An area snapshot carries this pending result until booking.
The combat effect phase performs no store operation for rewards. After
it releases the visit registry, the authoritative area step settles all
pending victories on the same load, including an empty reopened area. A
failed write leaves the pending result available to the next valid step.
`RewardService.confirm` provides a personal result through a current visit.
The booking
commits the area without the pending victory and the new `RewardBook`
through `Store.saveAll`. A retry looks up the original confirmation first.
The saved area state can reconcile a lost commit response. `inbox` exposes
only the authorized character's own claims and experience. `collect`
commits the original claimed item UUID, inventory and possession receipt
with claim consumption. A resumed character can replay the original
receipt using the same order ID.

The exercise table uses independent material and equipment rolls and
exclusive equipment quality alternatives. Class-specific inventory,
group management, mandatory quest items and released author reward tables
have separate integration points.

[JADV-229](SPECIFICATION.md#v2-server-foundation) · [P237](ACCEPTANCE.md#p237-check-personal-loot)

### Author a private reward policy

An NPC template may embed `loot` with `copper`, `openDragon`, `partyRadius`,
`sources` and optional `required`. A source declares exact chance marks for
`GREY`, `WHITE`, `GREEN`, `BLUE`, `SILVER`, `GOLD` and `empty` totaling
1,000,000. Publish even zero values. Give each positive grade an authored
choice for every class. A choice has `grade`, the reusable rated item
`template`, `professions` and a relative `weight`. An empty profession list
allows all classes. Each chosen template must bear the same original grade.
A required entry contains one `quest` and its matching delivery `template`.
The original active quest and matching confirmed source authorize that
indivisible claim. The separate `rewardMaterials` list remains guaranteed.

The ordinary hostile window admits further circles through step 19. Set
`openDragon` only on a dragon to admit later circles. A positive
`partyRadius` enables direct proximity through terrain for living members
of an already eligible ordinary group. The server stores the original
class and only gives the first circle access to the private waiver budget.

Send `LootExchange.SET_PREFERENCE` under `Play.loot` with minimum quality
0 through 6. Six declines optional equipment. Send `CLAIM_BATCH` with an
original order UUID and up to ten selected IDs. An empty selection uses
the oldest available claims. Read an original decision with
`BATCH_RECEIPT` and the same UUID. Failed attempts with no transfer leave
no batch receipt. The batch order namespace belongs to the authenticated
character and loot command. `LIST` gives the owner their recorded
experience, copper balance, preference and remaining-claims hint.

[P280](ACCEPTANCE.md#p280-check-weighted-personal-loot-and-collection)

## Define public zone transitions
<!-- doc: id=v2.travel kind=implementation audience=developer -->
<!-- relates: JADV-230 -->

Add a `transitions` array to the map snapshot. Each definition holds `name`, a zero-based `source` cell, a typed `destination` and the target `entry` name. Author target cells in the destination map’s `entries` object. The offline catalog validates each link and updates matching zone addresses when a map is renamed. The sample maps use `zone:fundwiese/zum-uebungsplatz` and `zone:uebungsplatz/zur-fundwiese`.

The generated account contract uses `Play.action = travel`, a UUID in `action_id` and `item = zone:<source>/<exit>`. Private lookup uses `travel-receipt` with that UUID. `TRAVEL_CONFIRMED` carries the source exit, target zone ID in `notice` and integer arrival coordinates in `x` and `y`. Historical responses keep the current visit generation.

[P240](ACCEPTANCE.md#p240-check-public-zone-travel)

Set `passage` inside an authored transition for a local fare or access gate.
Set `price` in minor units, `groupRequired` for a current group and `capacity`
for the maximum number of current visits in the destination. Use zero capacity
for ordinary per-cell checks. `alternatives` lists checked named entries in
order. `condition`, when present, reads the visitor's confirmed faction and
membership facts. Use `travel-preview`, then `travel-confirm` with the original
order UUID in the account terminal. `travel-receipt` reads the stored result.
[P272](ACCEPTANCE.md#p272-check-a-quoted-local-passage)

## Commit merchant carts and direct swaps
<!-- doc: id=v2.trade kind=implementation audience=developer -->
<!-- relates: JADV-231 -->

`TradeService.browse` and `preview` take a current `Visit`, a
registered market address and the UUID of its living merchant.
`confirm` takes the issued quote ID and a separate order UUID. A quote
binds the visit, merchant, stock, player and wallet versions for 30
seconds. The server checks conditions again at the same contact. The
server supplies the clock reading and controls admission.

A `Market` stores fixed per-unit prices, finite identified public
stock and private buyback grants. A zero price is free and a sell value
of minus one excludes the item. Each tariff uses integer smallest currency
units. A stack costs its exact quantity multiplied by the applicable rate. A cart contains at most 16 whole items or stacks. Buyback
preserves the original proceeds and UUID. Trading transfers a complete
stack. Dynamic stock replenishment, prices derived from value budgets
and merchant dialogue have separate product paths.

`openSwap`, `offer`, `consent` and `confirmSwap` implement direct trade.
Both participants see the same revision, offered item details and
currency per side. An amended offer clears both consents. Reservations
use current visits and end on cancellation or after two minutes.
Ordinary possession actions cannot change reserved pieces. The commit
includes two checked player snapshots, wallets, one receipt and its
write-once proposal binding at `trade-commit/<proposal-uuid>`. Cart
confirmation writes the same kind of binding. A retry of the exact
confirmed proposal and revision returns the participant’s result from
the original order. A fresh retry ID leaves the original receipt key
intact. Recovery checks each active admission independently and
applies the latest durable ownership before releasing any pending
reservations. The server API provides these entry points independently of the wire
operations.

A `Wallet` is a separate `GameObject` addressed as `wallet/<character-key>`.
It stores a nonnegative `long` `balance` and its own snapshot version.
An absent wallet has zero units. Use `withBalance` with the checked
final balance to stage exactly one next version.
`Persistence.commitTrade` writes it with other staged player and domain
snapshots through `Store.saveAll`. Pass each live player, staged
ownership and previously saved display name in a `TradePlayer`. The
wallet key uses the canonical character key, including any numeric
`#` suffix. Loot payments or travel fees can use
that contract in the same commit before publishing their effects.
Location and other attributes remain in the normal player snapshot.

[P242](ACCEPTANCE.md#p242-check-merchants-and-swaps)

A merchant may include `visitorRules` with its faction and an ordered array
of exclusions or price categories. Each category supplies a priority,
condition and optional absolute rates for specific templates. The condition
reads the visitor’s confirmed standing, membership and rank. The market
validates equal-priority overlap and opposite-direction tariff limits when
loaded. For a quest use `minimumRank` and `membership` in its terms.

A protected NPC template uses `factionProtection` with `faction`,
`standingLoss` and `restitution`. The copied rule applies to the actual
placed witness. Its combat phase queues only an identified effective event.
`QuestBook` owns the durable incident and original receipt. The generated
market contract lists the owner’s local incidents and prepares a separate
explicit payment. The book and wallet commit in the same versioned batch.
[P265](ACCEPTANCE.md#p265-check-faction-conditions-prices-and-restitution)

## Maintain the native account desktop
<!-- doc: id=v2.native-desktop kind=implementation audience=developer -->
<!-- relates: JADV-232 -->

The desktop reuses the V1-derived jME application and SDL event stream.
[DesktopAccount](../client/src/main/java/de/jadventure/client/DesktopAccount.java)
owns the single outstanding login, roster or recovery request. It hands
the link to the world view after admission and receives it back when the
last poll finishes. The desktop records the original deadline before scene
cleanup. After `AccountLink` completes READY, the recovery worker checks the
same deadline again before sending its only permitted operation, `resume`.
The worker timestamps the matching reply. The renderer can adopt an
on-time reply after a long render frame. A late, lost or cancelled recovery
returns ownership to the sign-in pane.
[PersonalViewState](../client/src/main/java/de/jadventure/client/view/PersonalViewState.java)
withdraws released models and selection on a gap or revoked visit.

The [generated schema](../protocol/src/main/resources/account.proto)
adds optional race, body, exact owner and own combat lock fields. The
race catalogue advertises the body choices. Older defaults and unknown
body details use the original male presentation. An identified player can
receive race, body, permanent vocation and visual equipment. Anonymous
outlines omit identified actor details. Exact equipment UUIDs and the
confirmed owner resources remain private. Visual rows contain a base
category, a model form, its slots and the available grade. The floor
message keeps its opaque handle and may add form and base grade.
The [personal projection](../server/src/main/java/de/jadventure/application/world/PersonalViews.java)
releases the current `VisibleActor.animation` with its optional
`animation_start_step` at field 31, elapsed seconds at field 6 and
optional `animation_duration` in seconds at field 32. The start uses
the area's server clock in 50 ms steps. Take the actor's current
position in metres and the heading in radians from the same observation.
Use the elapsed time
to initialize playback in a fresh scene. A client can render between
confirmed observations. A changed model or equipment updates the
meshes while the current observation keeps its phase. An omitted
start field is valid in an older frame and provides an unanchored pose.

The `Play.tick` field carries the latest confirmed area step even
when a frame omits an unchanged actor. Within wire version 3, field 33
adds the optional `ActorGesture` for identified players. It carries an
`ATTACK` or `BLOCK` kind and its own start step, elapsed seconds and
duration. Its upper-body transform can run over a confirmed gait.
The gesture contains no target reference or result. Older clients
ignore the additional fields.

An observer seeing a landing sample at step 23 receives the following
phase fields in the actor message.

```json
{"animation":"LANDING","animationStartStep":"21","elapsed":0.1,"animationDuration":0.2}
```

The registered dragon behavior uses `Npc.Motion` for ground motion,
flight, landing and harmless fire. Combat can release a bite pose
through the same observation. The scene uses the server phase to
choose limb, wing, height and jaw transforms.

For a visual change, adjust the wing amplitude in `FigureModel.poseDragon`
and rebuild. Flight and landing share a flap cycle of sixteen 50 ms
steps. Keep that cycle and the confirmed start field when changing
the amplitude. Compare both observers with [P233](ACCEPTANCE.md#p233-check-the-native-account-desktop)
and restore the previous amplitude to roll back the edit.

Edit [FigureModel](../client/src/main/java/de/jadventure/client/view/FigureModel.java)
to change the procedural presentation. Change a torso's width, rebuild
and compare both body forms in the turntable and the authorized world.
Undo that edit to recover the earlier look. No texture regeneration or
snapshot change is needed. The world uses metres. SDL and the dock layout
use framebuffer pixels from the top left. The local gesture only poses
the model. Equip, pickup, movement and approach use existing server
operations.

Edit [EquipmentModel](../client/src/main/java/de/jadventure/client/view/EquipmentModel.java)
to adjust one of the original equipment shapes or its palette. Timber,
steel, leather, brass, canvas and cloth are tints on the packaged
unshaded material. The dagger and robe use separate bounded grade
decoration. An unavailable decoration leaves the base geometry usable.
For a material check change the robe tint, rebuild and compare its
shape, body slot and piece identity with the earlier build. Restore
the colour in the Java source to reverse the change.

`item:starter-boots` uses `FEET`, `item:travel-cloak` uses `BACK` and
`item:starter-robe` uses `CHEST`. These individual pieces use the
existing `MATERIAL` category in snapshots. Keys have ground shapes.
The normal equip, unequip and outfit bookings use the existing exact
UUID and revision. Clothing uses presentation slots and preserves
weapon and rating behavior. [P233](ACCEPTANCE.md#p233-check-the-native-account-desktop)

[NativeDesktop](../client/src/main/java/de/jadventure/client/NativeDesktop.java)
uses [DesktopLayout](../client/src/main/java/de/jadventure/client/DesktopLayout.java)
for drawing and hit testing. Docked areas reserve camera space. A
floating tool then intercepts pointer input within the remaining camera
viewport. The figure and surroundings panels read the current authorized
frame. Visit feedback is local and stays with the current visit.

[DesktopPreferences](../client/src/main/java/de/jadventure/client/DesktopPreferences.java)
keys the layout by loopback port and character UUID. It records floating
positions relative to the available space and retains older dock-only
preferences. Changes take the settings file's sidecar lock, read the
latest profiles and atomically replace the file. Reset changes only the
active profile. To check a layout change, use an isolated preferences
file, group two tools at one dock and move a third over the world.
Resize and restart the window, then compare the camera and pointer
rectangles. Reset the profile to return to the original arrangement.

[P233](ACCEPTANCE.md#p233-check-the-native-account-desktop)

## Connect groups and private chat
<!-- doc: id=v2.social kind=implementation audience=developer -->
<!-- relates: JADV-232 JADV-234 -->

Use operation `social` with a `special` object in the generated `Account` contract. The `action` field selects commands such as `read`, `invite`, `accept`, `share`, `follow` or `chat`. `name` identifies a complete character name, and `offer` identifies an exact offer UUID. A `chat` request uses channel `GROUP`, `SAY` or `WHISPER` and sends text in `body`. Responses carry current member, offer and message rows. The client treats social replies separately from personal terrain and inventory frames.

In the desktop client, [AccountDesktopView](../client/src/main/java/de/jadventure/client/AccountDesktopView.java)
uses the serial account worker to interleave social updates with world
frames. `DesktopSocialState` holds the current member and offer
projection, pending social action, feedback, draft and delivered chat
lines. Let the server decide the audience. A response containing the
sender's own line confirms acceptance while delivery to each recipient
depends on the server's checks. When an action is refused, preserve its
draft and keep newer edits. When a social refresh fails, withdraw the
old group controls and reject stale offer actions.

The `GRUPPE` and `CHAT` entries in [DesktopPreferences](../client/src/main/java/de/jadventure/client/DesktopPreferences.java)
provide independent tool layouts. Use [NativeDesktop](../client/src/main/java/de/jadventure/client/NativeDesktop.java)
for text fields and focus. To check a change to the client controls,
exercise an offer and a direct message in the two-account P239 probe.
Then enter text that contains game shortcut letters with the native
chat field focused. It should edit the draft and preserve the world
state. Reset only the test profile to restore its default arrangement.

`SocialService.activeGroups` supplies an immutable mapping from confirmed active characters to groups. A simulation caller captures it before taking area and combat locks. Pass a confirmed visit change to `AccountWorld.transferSocial` to end the previous route and queued messages while preserving eligible membership.

[P239](ACCEPTANCE.md#p239-check-groups-and-chat)

## Connect careers and training
<!-- doc: id=v2.career kind=implementation audience=developer -->
<!-- relates: JADV-233 -->

`CareerService` handles profession selection, experience and
training on the current visit. The first selection records the
bound starter pieces, resource pool and `Career` in one player
snapshot. `CombatActions` checks the typed ability and confirmed
gear. `CareerOrder` and `CareerState` use the shared generated
contract for private data. The server evaluates practice in
a separate trainer exercise state.

[P238](ACCEPTANCE.md#p238-check-careers-and-training)

A trainer response uses the exact private `PracticeCue.id` and the original
challenge. The cue carries a separate stable exercise target, a phase and
ordered timing. `TrainingCourse` builds the isolated targets while
`CareerService` confirms the current visit and saved progression. A new
interaction identity prevents a delayed response to a repeated action from
confirming a later step.

`DirectionTechniques` names the active direction's registered grants.
`CombatActions` owns equipment requirements. `CombatService` checks the
current actor, group, targets and resources before the release. The
source spends life and energy in the same combat phase. Live area effects
carry exact source and target visit keys.

`DesktopTransactions` owns native staged display and binds queued
requests to their originating dialog generation. `AccountDesktopView`
sends all commands on the one ordered account worker. A departure
withdraws the old scene and interactive view authority. The matching
arrival envelope binds the new scene and tools. The original view does not
consume the new visit’s pushed frames. A settled receipt with no attached
visit stops status polling and offers an explicit return to the authenticated
roster. The window retains the original order key across transport recovery for owner-only retrieval.

`TownTrade` resolves the counterparty through an issued personal player
reference. `TradeService` owns the shared offer revision and atomic
ownership transfer. `TravelService` supplies the currently reachable
exits. Its existing quote and booking authority retain fees, permissions,
arrival and the original receipt.

[P275](ACCEPTANCE.md#p275-check-desktop-trade-work-and-travel)

### Native class and personal loot

`DesktopCareer` reduces the authorized `CareerOrder` replies and exact
`PracticeCue`. Class equipment previews read the same `StarterKits` definitions
as the confirmed choice. A versioned point or direction change suspends
previously available combat shortcuts. `AccountDesktopView` accepts a newer
personally applied combat step beyond the career reply's world step before
re-enabling them. The career order and the latest authorized combat step are
kept separate from the reproducible class and point result.

`DesktopLoot` sends `LootExchange` owner collections and read-only
`BATCH_RECEIPT` queries through the same account worker. The tool retains the
attempt ID and its exact selection under the local profile for recovery. The
private `LIST` carries the confirmed wallet, cumulative experience and the
server's rest hint. A `LootBatchResult` matches the original order before it
can settle the pending display. Both tools withdraw their private view when
the visit changes.
[P281](ACCEPTANCE.md#p281-check-desktop-class-training-and-personal-loot)


## Connect personal quests
<!-- doc: id=v2.personal-quests kind=implementation audience=developer -->
<!-- relates: JADV-227 JADV-232 JADV-236 -->


On a stopped server, save the current `QuestCatalog` at
`quest-catalog/world` as `quest-catalog~world.json`. A
[QuestDefinition](../server/src/main/java/de/jadventure/business/world/quest/QuestDefinition.java)
contains `speaker`, `objective`, `text`, `terms` and a positive `version`.
Use `npc:<key>` for the giver and eligible victory source.
`objective.area` binds an exact `zone:` or `instance:` address.
`east` and `north` are cell coordinates in that area's map. Increase
`version` when changing rules or text. To roll back, restore the original
catalogue with the server stopped. Accepted runs keep using their
embedded revisions. The [package probe](../scripts/check-quest-account)
shows every JSON field in an original example.

Send only the matching `QuestExchange` command with `operation=play`
and `action=quest`. `TALK` takes a released speaker reference and returns
available choices. To `PREVIEW`, `ACCEPT` takes that reference and a quest
key, `COMPLETE` takes the reference and run, and `ABANDON` takes the run.
`CONFIRM` takes the offer ID and stable order UUID. Retain the order ID
when a reply is lost. `RECEIPT` looks up the original order. `JOURNAL`,
`PIN`, `UNPIN` and `CLOSE` operate only on the confirmed personal scope.
`QUEST_UNAVAILABLE` calls for a refreshed view and a new preview. After
a storage error, retry the original order or read its receipt.

In the desktop, [AccountDesktopView](../client/src/main/java/de/jadventure/client/AccountDesktopView.java)
orders quest calls with the other account exchanges. The
[DesktopQuestState](../client/src/main/java/de/jadventure/client/DesktopQuestState.java)
keeps the active contact, preview, original receipt and current journal
projection. Keep controls bound to exact offer, run and speaker IDs.
Clear visual grants when their data or personal frame is withdrawn.
`PersonalExplorationMap` draws only explicit known cells, and
`PersonalViewScene` draws the independent ring for a matching confirmed
supplier. Run `scripts/check-quest-account --desktop` to exercise the
same controller and geometry on two isolated accounts.

[P244](ACCEPTANCE.md#p244-check-personal-quests)

## Configure custody and carrying limits
<!-- doc: id=v2.carrying kind=implementation audience=developer -->
<!-- relates: JADV-222 JADV-244 -->

[Possessions](../server/src/main/java/de/jadventure/business/world/player/Possessions.java)
contains general inventory, hands, equipped bags, their contents,
private storage, named equipment sets and durable receipts. The
complete candidate enforces 40 general places, 80 storage places and
256 personal entries. Existing over-limit snapshots can retain or
reduce an excess. Weight includes gear and equipped containers.
The pack accounts for each content at one quarter of its mass,
rounded up in grams. Storage contributes no carried weight.

[CarryingRules](../server/src/main/java/de/jadventure/business/world/player/CarryingRules.java)
determines mobility from current capacity and carried grams. Between
100% and 125% a step takes five quarters of its usual duration.
Over 125% a run becomes a heavily slowed walk. Over 150% normal
movement and added weight are blocked. Movement recomputes the band
before the next step from the current character and inventory state.
Career strength supplies that capacity. During a trade, even an indirect
movement or merge must leave each reserved carried piece unchanged.

Add an optional `storageContacts` object to a map's attributes, keyed
by stable name, with walkable `x` and `y` cells. The Find Meadow
contains one at its start. Change this definition offline, restart and
verify the previous position loses contact while its new adjacent cell
allows storage. Move the contact back to restore the previous access.
Bags use template kinds `BAG`, `PACK` or `QUIVER`, with up to eight
items each. `AMMUNITION` fits a quiver. A container in a general slot
can only be filled after equipping it.

The generated `Play.carrying_order` contains equipment arguments and
explicit loss confirmation. `inventory_revision` binds the decision
to one confirmed baseline. The read-only `inventory` action returns
`Play.carrying_state` to the authorized owner. Ordinary pickup uses
the established request and optional opaque alias. Incoming stacks
fill compatible general stacks in saved order before allocating a
place to the remainder. A fully absorbed pickup lists the first
recipient stack in its receipt.

The desktop carrying controller captures the exact piece UUID and
confirmed revision when selection starts. Pointer and keyboard
confirmation use the same controller. The account worker serializes
carrying requests with the other visit operations. A changed
inventory revision or lost visit clears a prepared action. A loss
order requires separate confirmation. Local profile settings store
exact UUIDs or explicit template IDs for equipment shortcuts. Template
resolution uses the current owned carrying projection.

The generated `HeldPiece` adds optional template, quality and unit
mass data. The server samples hand equip eligibility with the same
carrying limits and trade reservations used when booking an order.
The owner-only `CombatState` provides effective ratings
and active effects with their expiry. A source attributed to the
own character may be shown. An external source stays unspecified.

A voluntary drop stores owner, public time and expiry through
[GroundDrop](../server/src/main/java/de/jadventure/business/world/area/GroundDrop.java).
Legacy existing placements without these attributes remain public.
The active account path removes expired entries in a versioned area
transaction. Owner and public projections check the same deadlines
before issuing or resolving a ground alias.

[P253](ACCEPTANCE.md#p253-check-carrying-storage-and-ground-protection)

## Connect workshops and equipment valuation
<!-- doc: id=v2.craft kind=implementation audience=developer -->
<!-- relates: JADV-237 -->

Store approved recipes as `CraftRecipe`. The station is a named map entry. `CraftService` orders one unit, checks confirmed holdings and rejects a stale preview. `EquipmentValue` keeps the original fixed allocation on the piece. `CraftExchange` returns private results on the existing account connection.

[P243](ACCEPTANCE.md#p243-check-crafting-and-equipment-valuation)

Author a `gathering-site:KEY` definition with a named contact in a public
zone, a durable tool, an output material and the initial number of
available units. [The bundled example](../server/src/main/resources/gathering-sites/erzader.json)
uses six units of raw iron. The ordinary world loader validates the contact,
tool and material in an offline package. At runtime the source remainder
uses `gathering-stock/KEY` and the private work book retains its
original receipt. Use a new source key to author a separately stocked site.

In `CraftExchange`, `SITE` releases the authored terms at the contact.
`BEGIN` with `GATHER` addresses the source using `recipe`. Serial
`FORGE` additionally sends `series`, `series_unit` and `series_count`
together on begin, finish and cancel. Check the original order by
`RECEIPT` after a lost response. The optional definition attributes
`minimumExperience` and `trainingLimit` express whole tenths. Legacy
recipes default to 0 and 300. Gathering defaults to 0 and 200.
[P267](ACCEPTANCE.md#p267-check-shared-gathering-and-forge-series)

Publish `equipment-profile:world` to bind a valuation at server start.
`pointsPerLevel` and optional `slotFactors` define the base production
budget. `factors` contains effective units per point. `curves` holds
increasing `cost` and `value` pairs starting at 0/0. For a curve, interpolate
between the surrounding costs and use the final slope above the last knot.
Each of the six career attributes, `PRIMARY`, `SECONDARY` and `BLOCK` needs
exactly one conversion. Editions without a profile use the original linear
values.

`CraftRecipe` can supply `nativeBonuses`, `wearer` and `upgrade`.
`ItemTemplate.initialRating` provides the original rating for an individual
find or loot piece. A quest can name a `rewardRecipe` to offer exact private
equipment from its turn-in. The workshop, equipment comparisons and live
combat share the current profile.

`UPGRADE_PREVIEW` returns the proposed values and a 30-second
`upgrade_preview`. Include the exact original selection again on `BEGIN`.
`COMPARE` selects the usual authorized source using `comparison_source`.
Merchant stock and repurchase use `identified_contact`. Direct swaps use
`source_order` and `source_version`. A quest reward uses its exact private
`source_order`. `piece` carries the observed alias for a ground find.
The reply contains original allocation, active and potential properties,
and each legal set of equipment slots with its projected changes.
[P270](ACCEPTANCE.md#p270-check-equipment-upgrades-and-comparison)

## Configure private instances
<!-- doc: id=v2.private-runs kind=implementation audience=developer -->
<!-- relates: JADV-235 -->


On a stopped server, save `run-catalog~world.json` in the snapshot
directory. It holds a `RunCatalog` attribute object with `RunDefinition`
entries. The name is the durable private map key without its prefix.
Use a public `source` zone, the `entrance` source cell and an existing
named `entry` in the private destination. `limits` store seat capacity
and clock lengths in seconds. Door rules use gate IDs and optionally a
carried `item:` template. Stages identify actual NPC placements. An
optional stage opening requires a shared gate. Keep the placement and map
keys stable when changing labels. The [package probe](../scripts/check-private-run-account)
contains a full example. Roll back by restoring the earlier offline
definitions with the server stopped.

Send `Play.run` through `operation=play` on the personal account channel.
`ENTER` takes the map key and a stable order UUID. `RETURN` takes a new
order UUID. Replay that UUID if the response is lost. `OPEN_DOOR` takes
the exact nearby gate. `START_ATTEMPT` explicitly opens a legacy boss
attempt. A stage with `encounter` waits for a confirmed hostile action. `RESET_ATTEMPT` needs the prior confirmed attempt UUID.
`STATUS` returns the caller’s door state, confirmed stages and capacity.
Before processing a world action after expiry, the server returns the
character to its original location. `RUN_ENDED` carries the replacement
authority.


The serial account tick starts expired returns. It withdraws the old view
once when the return is blocked and retries the affected journey. The client
applies the confirmed new authorization from the generated return update.

[P241](ACCEPTANCE.md#p241-check-private-runs)

### Configure a boss encounter

Add an optional `encounter` object to the existing boss stage. Use
`OPEN` for standard admission or `INSTANCE` to suspend new bindings
during the attempt. For `LOCAL`, select one shared map gate and bounds
that contain the boss and each summons home. The origin is included and
the outer edge is excluded. Reset after a quiet interval of 1 through
120 seconds with `RETURN`, `RESET` or `RECREATE`. `RETURN` returns the
original boss. `RESET` keeps previously spawned owned bodies dormant
for the next attempt. `RECREATE` creates a new boss UUID. Provide at
most 12 summon slots in parent-first order. Each uses a walkable free
home and a known NPC template at the boss’s level. Keep the summon
homes and authored find sites off the chosen encounter gate. A dropped
piece delays the closing until the gate cell is clear. A child waits for
its parent’s confirmed appearance and its own configured duration.
The individual experience allowances must fit the total `rewardBudget`.
With the default zero no summon adds experience.

```json
{
  "access": "LOCAL",
  "gate": "shared",
  "bounds": {"x": 2, "y": 0, "width": 6, "height": 5},
  "reset": "RECREATE",
  "quietSeconds": 2,
  "rewardBudget": 7,
  "summons": [
    {"id": "first", "template": "npc:trail-helper", "home": {"x": 4, "y": 0},
     "afterSeconds": 0, "experience": 7},
    {"id": "second", "template": "npc:trail-helper", "home": {"x": 5, "y": 0},
     "parent": "first", "afterSeconds": 2}
  ]
}
```

[P278](ACCEPTANCE.md#p278-check-boss-encounters)

## Edit and balance a world draft
<!-- doc: id=v2.world-editor kind=implementation audience=developer -->
<!-- relates: JADV-239 -->

The [editor fixture](../server/src/test/resources/editor-world/World.json)
contains original V2 source data. Try one complete authoring step with
[editor-changes.json](../server/src/test/resources/editor-changes.json).
Each entry in `changes` holds an `id`, a JSON Pointer in `path` and a
`value` for assignment. Omitting `value` removes the target. For a list use
zero-based indices and `-` to append. `add FILE` introduces a definition
with a unique `id`, `uuid`, `origin`, `license`, `media` and an `attributes`
object. `remove ID` validates the remaining references. The fixed
`quest-catalog:world` contains V2 assignment definitions with text, speaker,
objective, version and payout. Increment the positive `version` when
changing a published quest. Speakers and suppliers refer to NPC templates.
The goal zone requires a matching placement and a walkable guide point.

[NpcBalance](../server/src/main/java/de/jadventure/business/world/npc/NpcBalance.java)
checks the percentages `health`, `damage`, `attackSpeed`, `armor`,
`resistance`, `movement`, `dodge`, `reach` and `behavior`. They total 100.
Each axis allows half to one-and-a-half of its reference share. Behavior
costs two points plus `ceil(sight / 3)`, two for starting fights by proximity,
one for pack membership and two per recruit. Flight and gate-only behavior
fall outside the costed ordinary opponent profile. An effective balanced
template combines its percentages with a costed registered behavior.
Free absolute values such as `maxHealth` or a behavior `interval` make the
percentage profile invalid. Its movement allocation determines the cadence.
The editor and paired candidate comparison require a budget for new or
effectively changed templates, new placement bindings and changed level
intervals. Unchanged legacy definitions remain readable.

The comparison reports reference and effective values at every placed
level. Attack and movement periods use 50 ms server steps. Offense, defense
and engagement reach each allow a factor of 1.65. Their product allows 1.85.
Combat reads the captured actor values for damage, cadence, reach, motion
and defense. The combat trial uses ordinary spawn selection, controlled
rolls and time, and limits each class trial to 600 steps. It reports
wins, defeats, timeouts, health loss, confirmed experience and the number of
loot claims. Warriors, mages and rogues request their registered attacks with
valid equipment and enough resources. Priests and paladins use their own
healing technique after confirmed health loss. The probe falls back to the
ordinary attack when the specialized action cannot be performed. It counts
actual releases and reports the remaining class resource. The same inputs
yield the same report. Interactive client
play uses the running server's clock. [P247](ACCEPTANCE.md#p247-check-the-world-editor-and-isolated-play)

## Connect weapon phases and effects
<!-- doc: id=v2.weapon-phases kind=implementation audience=developer -->
<!-- relates: JADV-245 -->

Generated `CombatOrder` and `CombatState` occupy `Play` fields 42 and 44.
Use the normal personal account scope for status, submission, cancellation
and a confirmed revival offer. An order binds the selected target, original
hand items and, for bows, the selected stack and optional quiver.

The private state includes `pending_actions`, phase deadlines in server
steps and `revival_ready`. Actor inspection carries ordinary attack
guidance on the identified opponent's personal reference. The active
boss flag is published only on the matching identified actor while the
attempt is active. The desktop preserves the exact order or offer for
controls and rebuilds feedback after a new scene baseline. A release
event comes from the effective outcome stream. Animation time is local.

Use the
server overload of `CombatService.advance` with the exact admitted area,
ordered step, due wall clock and confirmed group snapshot.
`AmmunitionBooking` checks the concrete owner, full ownership version and original
receipt together with the staged resources after an ambiguous write. The area
retains the detached due phase and its inputs in memory. The scheduler retries
only the readback and independent areas keep advancing. Pending shooters retain
their visits and the account replies `CLOCK_PENDING` to new controls. An exact
committed batch releases once. A verified unchanged batch rejects the release.
The persistent receipt survives a server restart. Phase recovery described here
applies within the running server process.

The registered profiles distinguish swords, two-handed weapons, a second
blade, a wand, a staff, a mace, a dagger, a bow and empty hands. A wand and
staff use different mana-free standard attacks. A second blade makes a
separate half-strength close attack and adds one unit to the release cost
when in reach. `weapon_used` contains only categories that cause actual
health loss. An ineffective release can still consume its ammo.
Only ordinary approved item receipts may alter the same ownership revision.

The NPC template's optional `defense` is a typed `NpcDefense` object.
Write armor and magical resistance as basis points. Use a distinct local
placement name with diversion. The area checks presence, reach, line and
protection. Shield units are consumed in acceptance order. Reflection is
based on allocated wounds. Net damage and healing share one death decision.

Timed effects store absolute instants and advance in deadline order. The
last scheduled instant is inclusive. Refresh keeps the original source and
any earlier pending cursor. A stronger aura suppresses by family only while
active at that instant. An ended stronger aura leaves later pulses to the
remaining weaker source. Healing that predates the current phase does not
grant a new live encounter credit.

An authored map may define sparse `elevations` entries with `x`, `y` and signed `z`. Unspecified cells use zero. An ordinary melee effect allows one elevation unit and longer effects use their registered vertical reach. The traced ground line uses an eye height of one unit above each endpoint. Raised terrain, walls and closed gates participate in that check.

Confirmed craft values enter `CombatRatings` using eligible bonuses from `EquipmentValuation`. One permanent career graph provides the checked class maxima. `RECKLESS_STRIKE` shows two-part payment. It spends six technique units and three health units on release, leaves at least one health point before incoming effects and waits forty steps before reopening. Natural class recovery adds one unit each idle second, within the confirmed limit.

[P254](ACCEPTANCE.md#p254-check-weapon-phases-and-effects)


The combat turn captures the first field release cell in the scheduled phase.
The battlefield rechecks the original target and the current center-to-recipient
segments. The turn credits effective damage before requesting drain healing
and settles that healing together with reflection and other simultaneous
changes. [CombatEffects](../server/src/main/java/de/jadventure/business/world/combat/CombatEffects.java)
owns portable actor and exact equipment sources, refresh and absolute pulse
cursors. Each current authorized recipient gets a private source projection.
A source slot is a display ordinal. The projection omits foreign identities
and original order UUIDs.
[P266](ACCEPTANCE.md#p266-check-fields-life-drain-and-aura-sources)


## Maintain the reference worlds
<!-- doc: id=v2.reference-worlds kind=implementation audience=developer -->
<!-- relates: JADV-238 -->

The bundled definitions live under `server/src/main/resources`. Maps
use the existing transitions, NPC placements and find sites. An NPC
template can name up to 32 distinct guaranteed `rewardMaterials` using
`item:` references. The offline world tool checks their material type and
updates these references during a rename.

`quest-catalogs/world.json` contains the original assignments. Alongside
`speaker`, a quest revision accepts `recipient`, `delivery`,
`requiredQuest` and `requiredItem`. `requiredProfession` requires a confirmed career.
`requiredRecipe` checks the same piece ID against the character’s
personal forge receipt. A `delivery` is the single
personally awarded and collected item from a qualifying victory during
this run. A later eligible victory can supply the item after the progress
count is full.
The preview binds its UUID. Confirmation rechecks possession and
availability of that exact piece and commits its consumption, receipt
and payout. Combat records effective quest witnesses independently of
the original loot recipients.

On the generated account contract, `Play.loot` lists and collects private
claims. `Play.market` accepts `BROWSE`, `PREVIEW`, `CONFIRM` and
`RECEIPT`. Browse and preview require currently authorized personal
contact. Confirmation uses the preview identifier and stable order UUID.
Keep the UUID when you need the original receipt again. Market definitions
live under `markets`. Confirmed transactions use the normal snapshot store.

[P245](ACCEPTANCE.md#p245-check-the-reference-worlds)

## Verify separately assigned nodes
<!-- doc: id=v2.cluster kind=implementation audience=developer -->
<!-- relates: JADV-243 -->

Use the existing generated account exchange. `travel-preview` binds `area/exit`
and the original `action_id` to the current visit for 30 seconds. Send `travel`
with those same inputs to confirm it. A confirmed cross-node departure releases
the source visit. Sign into the assigned destination and enter with the same
character. `travel-receipt` also works while that character is selected on an
authenticated connection with no active visit. A terminal receipt retains the
same order ID and original charge. Its `x` and `y` report the actual admitted
cell, including a checked substitute in the same area. At the PostgreSQL
60-second cutoff, enter at the current source node to confirm a refund.

[P251](ACCEPTANCE.md#p251-check-cluster-operation-with-postgresql) starts two
packaged server processes and generated clients on loopback. It checks
arrival and both nodes after an account password change. Independent JDBC
sessions exercise the market checkout, refund after the real PostgreSQL
deadline and loss of the owning session before activation publishes readiness.
Each run creates a private PostgreSQL cluster and separate restore database.

## Work with the private node protocol
<!-- doc: id=v2.private-node-protocol kind=implementation audience=developer -->
<!-- relates: JADV-226 JADV-242 JADV-243 -->

The shared Protobuf schema generates separate `NodeControlRequest` and
`NodeControlReply` types. The private JSSE connection carries one
length-prefixed exchange after reciprocal certificate and peer checks.
The account envelope and its credentials are absent. The status route
reports only a bounded view of the local activation.

[ClusterAccess](../server/src/main/java/de/jadventure/application/cluster/ClusterAccess.java)
is the authority port. The JDBC adapter keeps a PostgreSQL backend
witness on each activation and rechecks both original runtime locks
under the same metadata transaction as an acknowledgment. It derives
the original reserved cell and deadline from the paid journey. The
listener can confirm the place, while account admission and the original
travel debit remain in their normal gameplay paths.
[P269](ACCEPTANCE.md#p269-check-authenticated-node-control)


### Check private placement and group entry

P271 sends ordinary generated `RunExchange.ENTER` requests with a stable
order UUID. A transfer response contains the chosen instance and
`target_node`. Both parts of a handoff use the existing account route.
The dispatcher checks the exact source area before booking, and the
JDBC adapter checks the ready destination again inside the metadata
transaction. `RunBook` remains the domain authority for the remembered
map, stages, deadlines and personal return point.

The packaged proof tests simultaneous requests, higher available capacity,
a single group hold, separate used and expired seats, actual stage progress,
loss of the original backend and entry into the same saved instance after
operator reassignment.
An intentionally failed warmup and a stale local assignment
leave a second start and an independent run expiry available.
[P271](ACCEPTANCE.md#p271-check-clustered-private-runs)

### Verify maintenance, backup and recovery

Run `scripts/check-cluster-maintenance` with PostgreSQL tools on `PATH`.
The probe builds on the packaged account and private-node workflows. It uses
its own database profiles, identities and synthetic players. It checks
concurrent buyers against a single stock row, keeps a paid departure pending
across process stop and reassignment and reconnects using the original orders.
The restore uses a separate empty profile. The transfer fixture compares the
source, the successful destination and a profile with another authored world.
[P276](ACCEPTANCE.md#p276-check-cluster-maintenance-and-recovery)

## Connect wizard commands and world publication
<!-- doc: id=v2.wizard-release kind=implementation audience=developer -->
<!-- relates: JADV-241 -->

Wizard requests use the compiled account operation `wizard` with
`special.action`. The account entry checks the current role on every
request. A confirmation binds the exact visit and previously inspected
area revision. Query a successful intervention again with its original
proposal identity.

The native panel uses `wizard-ground` with the generated
[`WizardGround` and `WizardGroundView` messages](../protocol/src/main/resources/account.proto).
`REGION` selects a bounded tile window in the current visit. A
`PREPARE_*` request carries the exact area and its confirmed revision,
with the relevant object, existing template or destination. `CONFIRM`
and `RECEIPT` use the original proposal UUID.
[`WizardTools`](../server/src/main/java/de/jadventure/application/world/WizardTools.java)
validates the target again and commits the detached area snapshot with
the receipt. Keep the private projection separate from personal play
frames. A removal must stay on the ground-mutation path so that it does
not trigger combat or rewards.

A movement failure counts only when the NPC has a due move and a still
valid destination with no currently usable route. Normal progress, arrival
within range and retargeting clear the current streak. Exhausted path budgets
do not count. The 20th actual failure checks for a legal correction cell
under habitat, line-of-sight, door, reach and protection rules. The CSV
reports hour, minute, region cell, movement and count for two world hours.

Offline verification uses complete attribute maps and the normal restoration
constructors. A saved active private run retains its stage and placement
identities, run state and door bindings. A staged archive becomes active
when the operator atomically replaces the activation pointer.
[JADV-241](SPECIFICATION.md#v2-server-foundation) · [P249](ACCEPTANCE.md#p249-check-wizard-tools-and-world-publication)

## Measure personal view load
<!-- doc: id=v2.personal-view-load kind=implementation audience=developer -->
<!-- relates: JADV-227 -->

[`check-personal-view-load`](../scripts/check-personal-view-load) builds a long,
explicit terrain fixture in a temporary snapshot directory. It uses the
normal packaged account WebSocket, two authorized `AccountLink` clients and
the JSON store. The fixed route advances in personally confirmed sections.
The other profile moves concurrently and verifies the visit and release on
its own replies. A subprocess timeout detects a failed run.

`PersonalViews` exposes two disabled-by-default local JDK Flight Recorder
measures. `de.jadventure.ExplorationWrite` times the successful persistence
call from serialization through final confirmation. `de.jadventure.PersonalViewSizes`
records the recipient's remembered cell and currently actionable actor counts
and the process-wide retained actor-key count. The latter covers keys from
older visits. These are entry counts. They do not estimate Java heap bytes.
The events hold no names, account IDs, scene positions or key values. The probe
enables the two events only in the temporary server and discards its recording
with the fixture. The reported byte counts come from the separate saved JSON
files. All summary times are scoped to this machine, JVM and fixture.

[P252](ACCEPTANCE.md#p252-measure-personal-view-load)

## Checks
<!-- doc: id=v2.checks kind=implementation audience=developer -->
<!-- relates: JADV-206 JADV-209 JADV-210 JADV-211 JADV-212 JADV-213 JADV-214 JADV-215 JADV-216 JADV-217 JADV-218 JADV-219 JADV-220 JADV-221 JADV-222 JADV-223 JADV-224 JADV-225 JADV-226 JADV-227 JADV-228 JADV-229 JADV-230 JADV-231 JADV-232 JADV-233 JADV-234 JADV-236 JADV-238 -->

```sh
python3 scripts/check-docs.py
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
```

[Acceptance steps](ACCEPTANCE.md)

## Maintain original models and courtyard artwork
<!-- doc: id=v2.original-models kind=implementation audience=developer -->
<!-- relates: JADV-249 JADV-227 JADV-228 JADV-232 JADV-245 -->

The [original renderer](../client/src/main/java/de/jadventure/client/view/OriginalModels.java)
loads reviewed GLBs from `client/src/main/resources/original`. The
roster and world use the same body exports. The personal scene clock
drives gait, combat overlays and animal clips. The pose has no damage
effect. Animal hit, death and held death poses follow confirmed
simulation steps. A corpse has no target reference. An NPC template's
`species` selects its model. A saved Mill Rat without the field still
resolves through its existing template key.

A map entry in `decorations` can use
`{"x":4,"y":3,"artwork":"door","turns":2,"gate":"nordtor"}`.
`x` increases east and `y` increases north in one-metre cells.
`turns` accepts zero to three quarter turns. A `door` entry can
reference a `gate` in the same cell. `earth`, `gravel`, `paving`,
`rock`, `mud`, `shore`, `flagstones` and `planks` select the
original floor images. The [catalogue](../protocol/src/main/java/de/jadventure/facade/game/client/protocol/SceneArtwork.java)
also lists eight GLB pieces and seven settlement shapes.
Change the rotation of the door and frame together in the exercise
yard definition. Restart with the validated map and inspect the door in
personal sight. Restore the earlier map file to revert the edit.
A change to reviewed client resources requires a fresh client build
and the [P257 check](ACCEPTANCE.md#p257-check-original-models-and-courtyard-kit).

---

[English](DEVELOPMENT.md) · [Deutsch](DEVELOPMENT_de.md) · [Guide index](README.md)
