[![UK](images/uk.png) English](DEVELOPMENT.md) · [![DE](images/de.png) Deutsch](DEVELOPMENT_de.md) · [Guide index](README.md)

# Developer guide

Start in the directory containing the root [POM](../pom.xml). Use a copy for content experiments. The examples below change one variable at a time and identify what should remain unchanged. [Protocol and save contracts](ARCHITECTURE.md) are shared with operators.

Complete the [rights review](RIGHTS.md) before making changes. After building, run `python3 scripts/check-rights.py packages` to check both packages for changed dependencies and missing notices.

## Contents

1. [Build](#build)
2. [Project map](#project-map)
3. [Data flow](#data-flow)
4. [Edit the map](#edit-the-map)
5. [Terrain and camera](#terrain-and-camera)
6. [Models and materials](#models-and-materials)
7. [Edit a colour without rebuilding](#edit-a-colour-without-rebuilding)
8. [Item definitions](#item-definitions)
9. [Animations](#animations)
10. [Checks](#checks)
11. [Schema migrations](#schema-migrations)
12. [Docking](#docking)
13. [Characters](#characters)
14. [Shared simulation](#shared-simulation)
15. [Sight and exploration](#sight-and-exploration)
16. [Wizard commands](#wizard-commands)
17. [Editor and terrain](#editor-and-terrain)
18. [Operational tests](#operational-tests)
19. [Independent verification](#independent-verification)

## Build
<!-- doc: id=package.implementation kind=implementation audience=developer -->
<!-- relates: JADV-06 JADV-20 -->

Use the [installation instructions](OPERATIONS.md#installation) for the JDK and path checks. Import the root Maven project in the IDE with Eclipse Temurin 25.0.5.1+2 as both project and Maven JDK. The [toolchain selector](../.mvn/temurin.sh) is shared by the macOS wrapper, Finder launcher and play test. An IDE using its own Maven invocation needs the same JDK selection. Let Maven resolve the JavaFX modules. The wrapper selects Maven. Shared versions live in the parent POM. Close any clients started from this build first. Enable Maven annotation processing. The parent pins Lombok 1.18.48 for mechanical constructors with package access or private enum access. Import the Maven model again after a version change. Check the original license, rebuild both packages and repeat the rights checks. Restore the previous POMs and matching sources together to roll back.

```sh
./mvnw -B -ntp -Dquarkus.analytics.disabled=true clean verify
```

`package` produces the server directory and the application image. `verify` also runs the external server tests. Offline `-o` works only with cached dependencies. `clean` removes module targets, including earlier GUI evidence. Preserve any needed screenshots before rebuilding. The Finder launchers check for missing artifacts and an outdated Temurin notice. They do not detect edited sources. After deleting or renaming notices, rebuild with `clean verify`. The package check also detects stale files.

## Project map
<!-- doc: id=modules.implementation kind=implementation audience=developer -->
<!-- relates: JADV-06 JADV-07 JADV-18 JADV-19 JADV-20 -->

| Module | Key files and edit boundary |
| --- | --- |
| [protocol](../protocol/pom.xml) · `org.jadv.protocol` | [Game](../protocol/src/main/java/org/jadv/protocol/Game.java) loads the default map and catalog once per class loader. [Command](../protocol/src/main/java/org/jadv/protocol/Command.java), [Message](../protocol/src/main/java/org/jadv/protocol/Message.java), [Welcome](../protocol/src/main/java/org/jadv/protocol/Welcome.java), [Frame](../protocol/src/main/java/org/jadv/protocol/Frame.java) and [Actor](../protocol/src/main/java/org/jadv/protocol/Actor.java) are wire types. [Point](../protocol/src/main/java/org/jadv/protocol/Point.java), [Obstacle](../protocol/src/main/java/org/jadv/protocol/Obstacle.java), [MapData](../protocol/src/main/java/org/jadv/protocol/MapData.java) and [ItemType](../protocol/src/main/java/org/jadv/protocol/ItemType.java) are data records. Both processes must agree. |
| [world](../world/pom.xml) · `de.jadventure.world` | The concrete rule engine depends on protocol. [Zone](../world/src/main/java/de/jadventure/world/Zone.java) owns transient player orders and item changes. [Body](../world/src/main/java/de/jadventure/world/Body.java) moves. [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java) finds and validates paths. [Hatchling](../world/src/main/java/de/jadventure/world/Hatchling.java) chooses dragon actions. [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java) commits durable data. No UI or socket dependency. |
| [server](../server/pom.xml) · `org.jadv.server` | Quarkus starts [Hub](../server/src/main/java/org/jadv/server/Hub.java), owns connection callbacks and packages a fast JAR. Change [configuration](../server/src/main/resources/application.properties) for network defaults. No JavaFX runtime required. |
| [client](../client/pom.xml) · `org.jadv.client` | [Launcher](../client/src/main/java/org/jadv/client/Launcher.java) → [Adventure](../client/src/main/java/org/jadv/client/Adventure.java) for meadow profiles and frame validation. [Link](../client/src/main/java/org/jadv/client/Link.java) handles WebSockets. [Controls](../client/src/main/java/org/jadv/client/Controls.java) builds buttons, portraits and inventory. [Field](../client/src/main/java/org/jadv/client/Field.java) owns the camera, picking and scene. [CSS](../client/src/main/resources/game.css) styles the overlay. |

Within each module use `src/main/java` for code, `src/main/resources` for bundled data and `src/test/java` for tests. The client POM separates `image-input` from `fx-modules` and invokes `jpackage`. Edit resources in source directories. Anything under `target` is disposable. The `org.jadv` namespace suggests a reusable engine, but [Game](../protocol/src/main/java/org/jadv/protocol/Game.java) still bundles the default meadow and the client knows specific model keys.

## Data flow
<!-- doc: id=network.implementation kind=implementation audience=developer -->
<!-- relates: JADV-07 JADV-09 JADV-10 JADV-11 JADV-12 JADV-14 JADV-15 JADV-16 JADV-17 JADV-20 JADV-25 JADV-26 JADV-27 JADV-28 JADV-29 JADV-30 JADV-31 JADV-32 JADV-33 JADV-34 JADV-35 JADV-36 -->

For a misplaced click put breakpoints at `Field.unproject`, `Hub.receive`, `Zone.startTravel`, `Player.step` and `Field.update`. Compare the same `requestId`, `target` and the next `revision`. The actor’s centre and the requested target may differ during travel. A pickup ends in reach. See [click to ownership](ARCHITECTURE.md#from-click-to-ownership).

[Link](../client/src/main/java/org/jadv/client/Link.java) requests one more message after the JavaFX application thread processes a complete packet via `Platform.runLater`. `Field.update` retains two poses per actor. `AnimationTimer` samples the previous and current positions over 50 ms, interpolates the shortest turn and adds at most 0.1 s to the confirmed action clock. It never simulates speculative travel. `Controls.Sheet` refreshes contents on changes to worn or carried sets. If adding a command, update the UI, the allowlist and input checks in Hub, Zone command handling, the protocol examples and both peer tests.

## Edit the map
<!-- doc: id=map.implementation kind=implementation audience=developer -->
<!-- relates: JADV-08 JADV-09 JADV-11 JADV-12 JADV-14 JADV-19 JADV-25 JADV-26 JADV-27 JADV-28 JADV-29 JADV-30 JADV-31 JADV-32 JADV-33 JADV-34 JADV-35 JADV-36 -->

**Graphical editor.** [Launcher](../client/src/main/java/org/jadv/client/Launcher.java) selects [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) when given `--editor`. [Atlas](../client/src/main/java/org/jadv/client/editor/Atlas.java) draws the palette and map from the same parts. It inverts Y and snaps to cell centres. [Forms](../client/src/main/java/org/jadv/client/editor/Forms.java) collects exact coordinates and settings. [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java) retains up to 60 previous sources. A moved pin gets a separate anchor when its old anchor is shared or authored. Reserve `_editor_` for automatically managed anchors. Unused user anchors survive. Undo or reopen the original to revert. [Try P10](ACCEPTANCE.md#p10-world-editor).

**Create a part.** [PartEditor](../client/src/main/java/org/jadv/client/editor/PartEditor.java) edits a separate [PartDraft](../client/src/main/java/org/jadv/client/editor/PartDraft.java). [PartCanvas](../client/src/main/java/org/jadv/client/editor/PartCanvas.java) maps mouse drags to cells. A stroke is one local undo step. Apply once to update every use or choose a fresh ID for a copy. Try the following value under `parts` on a map of 3 × 2 parts (three cells wide, two high per part).

```json
{"rows":["gww","g~g"],"obstacles":[{"kind":"pine","x":0.5,"y":1.5,"radius":0.4}],
 "items":{"box":{"typeId":"shield","position":{"x":2.5,"y":0.5},"respawnSeconds":12}}}
```

The first row is the bottom row. Coordinates are local. Omit `items` for empty parts and `respawnSeconds` for a single pickup. In the second column of the bottom strip, `part/1/0/box` lies at (5.5, 0.5). Keep generated keys free in level `spawns`. All sources together allow up to 128 sites per level. [Try P11](ACCEPTANCE.md#p11-part-editor).

**Build a level.** Copy [muehlenweg.json](examples/muehlenweg.json) and keep `schema` at 1. [WorldCatalog](../world/src/main/java/de/jadventure/world/WorldCatalog.java) assembles each map once at startup. Try swapping a `wald` with a `lichtung` in the first strip. Restart with a [new save](OPERATIONS.md#fresh-world). Both levels should show the same changed forest.

1. Supply `rows` and `obstacles` for every entry in `parts`. Each symbol covers one world unit. Use `g` for grass, `w` for path, `~` for impassable water and `=` for bridge. Obstacle centres are local to the part. Use an empty list for clear terrain.
2. In `maps` fill each `layout` row with the same number of part keys. All parts on one map share dimensions. Rows start at y=0 and increase upwards on screen. The cell at column 2, row 1 starts at (2,1) and has centre (2.5,1.5). Limits are 64 × 64 cells and 256 circles including fixed objects. Name global coordinates under `anchors`.
3. In `levels` reference the map by `map` and supply a `title`. Map and level IDs use `[a-z0-9-]{1,48}`. Assign an anchor to each actor in `starts`. Their footprints must be clear of each other and solid terrain. Each `spawns` entry takes `at`, `typeId` and optionally `respawnSeconds`. Use empty objects for unused collections.
4. For each fixed entry in `objects` specify `at`, `radius`, `visible` and `blocksMovement`. A visible object also needs `kind`. [LevelDefinition](../world/src/main/java/de/jadventure/world/LevelDefinition.java) includes only visible circles in `publicMap()` and only solid ones in `collisionMap()`. The base obstacles occur in both. A decorative marker may be visible and passable. To check a hidden barrier, run [P9](ACCEPTANCE.md#p9-mill-road).

**Default meadow.** [meadow.json](../server/src/main/resources/meadow.json) uses a continuous 36 × 26 plane with empty `rows` for procedural grass. Its pond is a circle.

```json
{"kind":"pond","x":22.7,"y":10.3,"radius":3.0}
```

| Field | Contract and coupling |
| --- | --- |
| `width`, `height` | Positive dimensions. A body of radius r must keep its centre inside [r, width−r] × [r, height−r]. Large dimensions increase navigation and texture memory. |
| `obstacles[]` | Each circle blocks motion. `pond`, `pine`, `stump` and `marker` have special renderers. `rock` and unknown kinds use the outcrop. Add decoration in [Meadow](../client/src/main/java/org/jadv/client/terrain/Meadow.java) only if it should have no collision. |
| [meadow-starts.json](../server/src/main/resources/meadow-starts.json) | Separate points for `Robin`, `Mira` and `Drache`. Keep them clear and apart. [Hatchling](../world/src/main/java/de/jadventure/world/Hatchling.java) uses wider margins on the original meadow. |

**Exercise.** In a copy change only `meadow-shield.position.x` in [spawns.json](../server/src/main/resources/spawns.json) from 9.3 to 10.3. Keep `y=10`. Rebuild both ends, select a [fresh world](OPERATIONS.md#fresh-world), zoom out and collect the shield. The shield should move one unit right. The tree and collision circle stay fixed. Restore 9.3 and rebuild. For a permanent incompatible layout choose a new `Game.CONTENT` and a migration or new save. Existing saves store positions, so moving a rock over a stored position can reject the save. A changed start also requires a fresh save.

A* searches eight neighbours on a 0.5 grid and simplifies bends with clear straight segments. Each step checks the swept disc, including relative movement against other bodies. A blocked player replans at six-tick intervals and stops on the seventh consecutive failure. A successful step resets the counter. Pickup checks distance ≤1.6 and a zero-width line against static obstacles. Moving bodies can block the approach but do not hide an item. The highlighted label checks distance only.

## Terrain and camera
<!-- doc: id=terrain.implementation kind=implementation audience=developer -->
<!-- relates: JADV-08 JADV-09 JADV-12 JADV-53 -->

World (x,y) becomes JavaFX (X,0,Z) with X=x and Z=y. Model height points toward negative JavaFX Y. A larger map y appears higher on the screen. `Field.project` and `unproject` share pitch 48°, lens factor 6 and the current zoom (0.5–1.5). Ground clicks intersect height zero. Include projected labels in the hit list. Change both functions together and repeat the pond round trip in [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java).

For JADV-53, [Landscape](../client/src/main/java/org/jadv/client/terrain/Landscape.java) draws the reference terrain. Only build batches intersecting the projected screen with a small height margin. Pan past x=96 and check that prior batches disappear. In `Landscape.java`, temporarily change the base colour `0x8e552b` in the local variable `wood` in `build(int left, int top)`. Rebuild and repackage the client, inspect the bridge planks at x=64, y=15, then restore the original value and rebuild the package. Run python3 scripts/check-accounts.py --frontier and the normal meadow check.

[Ground](../client/src/main/java/org/jadv/client/terrain/Ground.java) generates a colour texture at 32 pixels per unit plus a border of 22 units on each side. `track(x)` defines the meadow trail. [Meadow](../client/src/main/java/org/jadv/client/terrain/Meadow.java) places trees, obstacles and seeded vegetation, then animates highlights. [Facets](../client/src/main/java/org/jadv/client/terrain/Facets.java) batches vertices and coloured faces into a mesh. To change only the trail, edit `Ground.track`, rebuild the client and compare seed-identical views. No server path cost is attached to the trail. Move the pond through map data so shoreline and blocking area stay aligned.

## Models and materials
<!-- doc: id=art.implementation kind=implementation audience=developer -->
<!-- relates: JADV-08 JADV-13 JADV-18 JADV-19 -->

All art paths below start at `client/src/main/resources/models/`. [Asset](../client/src/main/java/org/jadv/client/model/Asset.java) loads a local override first and falls back to the packaged file if absent. A malformed override does not fall back. [human.json](../client/src/main/resources/models/rigs/human.json) maps profiles to seven clothing styles. Robin starts with `ranger`, Mira with `base`. Each style, including `knight`, has seven files under `clothing/<style>/`. [Hero](../client/src/main/java/org/jadv/client/model/Hero.java) expects these exact group names, even if a group is empty.

| File | `groups` | Attached to |
| --- | --- | --- |
| [shoes](../client/src/main/resources/models/clothing/ranger/shoes.json) | `shoe` | Foot |
| [legs](../client/src/main/resources/models/clothing/ranger/legs.json) | `thigh`, `knee`, `shin` | Upper leg, knee, lower leg |
| [chest](../client/src/main/resources/models/clothing/ranger/chest.json) | `torso`, `cloak` | Torso and cape |
| [shoulders](../client/src/main/resources/models/clothing/ranger/shoulders.json) | `shoulder` | Shoulder |
| [arms](../client/src/main/resources/models/clothing/ranger/arms.json) | `sleeve`, `elbow`, `bracer` | Upper arm, elbow, forearm |
| [hands](../client/src/main/resources/models/clothing/ranger/hands.json) | `glove` | Wrist, separate from weapon grip |
| [head](../client/src/main/resources/models/clothing/ranger/head.json) | `cap` | Head |

`groups` maps a joint name to an array of solids. `paint` looks up a key in `colors` and otherwise uses the supplied colour directly. Only the literal key `primary` receives the optional `texture`. Prefer a local PNG relative to the model root. Use letters, digits, underscore, hyphen, period and slash. Absolute paths and `..` are rejected. An absent or unreadable image leaves the colour. Models face −Z and use local coordinates relative to their parent. The actor scale in [Field](../client/src/main/java/org/jadv/client/Field.java) is 0.0105. Loose items are normalized by [Figures](../client/src/main/java/org/jadv/client/model/Figures.java) to height 76 and scaled by 0.012.

| `shape` | `points` in [Shapes](../client/src/main/java/org/jadv/client/model/Shapes.java) |
| --- | --- |
| `ball` | Centre x,y,z and three radii rx,ry,rz |
| `box` | Centre x,y,z and full width, height, depth |
| `rod`, `cone` | x1,y1,z1, x2,y2,z2, radius. The first point is the base of a cone. Use distinct endpoints. |
| `mesh` | Flat x,y,z triples. `triangles` holds groups of three zero-based vertex indices. Faces are double-sided. |

For a small gold buckle append this solid inside `groups.torso` in a local copy of `ranger/chest.json`. Precede it with a comma after the last solid. A more negative Z places it further in front. Keep the existing `cloak` group.

```json
{"shape":"box","paint":"#f8be50","points":[0,-64,-21,10,7,3]}
```

## Edit a colour without rebuilding
<!-- doc: id=dye.implementation kind=implementation audience=developer -->
<!-- relates: JADV-18 JADV-19 -->

After a full build, run a [separate server](OPERATIONS.md#separate-processes). Keep Robin free. In a second terminal at the project root run the following. Choose Robin and remove the chest plate if equipped.

```sh
art=$(mktemp -d)
mkdir -p "$art/clothing/ranger"
cp client/src/main/resources/models/clothing/ranger/chest.json "$art/clothing/ranger/"
sed -i '' 's/#20874c/#3768c0/' "$art/clothing/ranger/chest.json"
echo "$art"
java "-Djadv.models=$art" --module-path client/target/fx-modules \
  --add-modules javafx.controls,javafx.swing --enable-native-access=javafx.graphics \
  -cp 'client/target/classes:client/target/image-input/*' org.jadv.client.Launcher
```

Robin’s tunic should be blue only in this process. Boots, hat, equipment IDs and Mira’s outfit stay unchanged. Set `"texture":"cloth.png"` in that file and place your own image at `$art/cloth.png`. Sign out and re-enter to rebuild the scene. The texture does not transfer to the second client. Restart without `-Djadv.models` to restore bundled art. Copy a tested change to the matching source file and rebuild to distribute it.

**Compare the result.** The screenshot combines the colour exercise with the shield move. Look at Robin’s chest in the portrait and the shield at the lower left. Compare with the [unchanged world](images/drachenwiese.png). An independently moving dragon may be elsewhere.

![Robin with blue tunic and the shield one unit farther right](images/edit-example.png)

## Item definitions
<!-- doc: id=items.implementation kind=implementation audience=developer -->
<!-- relates: JADV-14 JADV-15 JADV-16 JADV-19 JADV-25 JADV-26 JADV-27 JADV-28 JADV-29 JADV-30 JADV-31 JADV-32 JADV-33 JADV-34 JADV-35 JADV-36 -->

Each type key in [types.json](../protocol/src/main/resources/types.json) selects a [rule file](../protocol/src/main/resources/items/greatsword.json). Its `id` must equal the key. `name` is display text. `slots` controls conflicts. `modelId` resolves a [client model](../client/src/main/resources/models/items/greatsword.json). This example is the complete rule.

```json
{"id":"greatsword","name":"Zweihandschwert","slots":["main","off"],"modelId":"greatsword"}
```

Armor models use `garment` to point to `clothing/knight/chest` or `clothing/knight/legs` without extension. Hand models supply `groups.held` and `anchors.main` or `anchors.off`. The greatsword has both at (0,−7,0) and (0,8,0). Adjust the grip relative to the handle and check both hands throughout a swing. Compare [the slot transitions](SPECIFICATION.md#equipment-transitions).

For another copy, add a named entry to [spawns.json](../server/src/main/resources/spawns.json) or supply a [separate file](OPERATIONS.md#fresh-world). Each site needs an existing `typeId` and a free `position` with numeric x and y. Omit `respawnSeconds` for one-time loot or set 1–2147483647 whole seconds. Changes require a new save. Rebuild for bundled changes. Adding a new type also requires a catalog key, rule, model, slot and icon checks in `Hero`, `Figures` and `Controls`, and updated content version and tests.

**Server API.** Call [Zone](../world/src/main/java/de/jadventure/world/Zone.java) from the same serialized context as commands and ticks. `createItem("shield", new Point(17.5, 15))` returns the persisted [instance](../world/src/main/java/de/jadventure/world/ItemInstance.java). Use `findItem(id)` for an optional result or `items()` for an immutable snapshot. `moveItem(id, point)` keeps its ID. `deleteItem(id)` retires the piece. Both reject absent or owned pieces. These are trusted server calls. Players only request gameplay actions.

[ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java) validates the complete replacement before the atomic write. No change is published on write failure. Clock injection in the four-argument constructor supports deterministic tests. [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) exercises migration, failures and time boundaries. Use [P8](ACCEPTANCE.md#p8-respawn) for the UI.

## Animations
<!-- doc: id=movement.implementation kind=implementation audience=developer -->
<!-- relates: JADV-10 JADV-11 JADV-12 JADV-13 JADV-18 -->

`Body.animate` chooses the action and start tick. `Body.view` derives elapsed seconds from the tick difference divided by 20. `Figures.pose` checks `motions` in the rig and falls back to `idle`. The listed names select Java functions. They contain no keyframes. Equipment changes rebuild the model and resample the current clock.

**Human.** `Hero.pose` uses 1.04 walking and 1.65 running cycles per second. Opposed leg targets drive knee bending. `Limb.place` solves two segments from shoulder or hip to wrist or ankle, using a pole direction to choose the bend. `hands` places the weapon first, then transforms its grip anchors back into the parent coordinates. One sword therefore drives both wrists. To change only the run cadence, vary 1.65 and watch for foot sliding at unchanged speed. Restore it after comparison.

**Attack and block.** For a 1.2 s gesture, `u=min(1,seconds/1.2)`. The attack winds up over 0–0.37, strikes at 0.38–0.55 and recovers at 0.62–1. Block rises by 0.19 and releases from 0.76. These are fractions of the action. Keep `Zone.Player.show` and this divisor in sync when changing duration.

**Dragon.** [dragon.json](../client/src/main/resources/models/rigs/dragon.json) defines the body, palette and sockets. [Dragon](../client/src/main/java/org/jadv/client/model/Dragon.java) builds head, jaw, wings, four legs and seven tail joints. `pose` blends takeoff and landing over 0.4 s, beats wings at 1.35 Hz in flight and offsets wrist and tail angles in time. During a three-second `fire` action the jaw opens and 18 flame elements travel from `anchors.fire` between about 0.52 and 2.43 seconds. Move that anchor to fix the origin of the plume. Change `breathe` to alter spread. Neither needs a collision change.

## Checks
<!-- doc: id=test.implementation kind=implementation audience=developer -->
<!-- relates: JADV-06 JADV-07 JADV-08 JADV-09 JADV-10 JADV-11 JADV-12 JADV-13 JADV-14 JADV-15 JADV-16 JADV-17 JADV-18 JADV-19 JADV-20 JADV-25 JADV-26 JADV-27 JADV-28 JADV-29 JADV-30 JADV-31 JADV-32 JADV-33 JADV-34 JADV-35 JADV-36 -->

Run from the root. The first command narrows a pathfinding issue to the world module. The second runs the full build. The last opens two windows in a graphical macOS session using a separate save and port.

```sh
./mvnw -pl world -am test
./mvnw -B -ntp -Dquarkus.analytics.disabled=true clean verify
JADV_TEST_PORT=21787 scripts/check-play
```

Inspect `world/target/surefire-reports`, `client/target/surefire-reports` and `server/target/failsafe-reports`. The UI driver outputs screenshots, log files and a disposable save under `client/target/play-*`. A missing build, port collision or unsupported 3D session is a failed prerequisite. See [specific assertions](VERIFICATION.md) and [manual checks](ACCEPTANCE.md).

**Checking the documentation.** Run `python3 scripts/check-docs.py` from the project root with Python 3.11 or later. This offline check compares the two editions, checks local links and rule IDs, and compares the sample messages with game data. Review the meaning of both translations manually.

## Schema migrations
<!-- doc: id=database.implementation kind=implementation audience=developer -->
<!-- relates: JADV-41 JADV-43 JADV-70 JADV-71 JADV-72 -->

Before starting the first JDK HTTP listener, AccountWeb defaults maxReqTime and maxRspTime under sun.net.httpserver to ten seconds each. Keep both JVM overrides positive. The interval timer may close a slow connection later. Check schema 36 for chat_record_sent_id on accounts.chat_record(sent,id) before investigating slow audit paging.

**JADV-72 · Inventory receipts.** Use Party.command with expected revision 0 for a first inventory change. An older client omits the precondition internally represented by -1. Repeat the same order after a second action. Expect the first receipt and the current inventory. A different target with the same key fails. On an uncertain write Possessions reloads before retry. In Migrations finish the data import before recording its version. The next H2 DDL may commit earlier statements. Rebuild and repeat P68 and P67 before adjusting transaction order. [ItemActions](../server/src/main/java/org/jadv/server/ItemActions.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Migrations](../server/src/main/java/org/jadv/server/Migrations.java).

**JADV-71 · Item migration.** To change the fresh-world delay, adjust the 60-second argument in ItemLedger.initialize and rebuild. Run P67 on a disposable database. After pickup expect a vacancy deadline with the new interval. Existing sites retain their stored delay. Revert the edit and start a separate empty test profile to restore defaults. The old JSON source stays intact. A failed transfer cannot advance the in-memory guard. Never advance the guard before commit. [ItemLedger](../server/src/main/java/org/jadv/server/ItemLedger.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Migrations](../server/src/main/java/org/jadv/server/Migrations.java).

**JADV-70 · Property editions.** In CatalogTest.swords change the label only, keep core.item.damage stable and publish with CatalogStore.publish inside Database.transaction. Names use three lower-case components separated by dots. The default fixes STRING, INTEGER (signed 64-bit), FLOAT (finite double) or BOOLEAN. Numeric bounds include both endpoints. Example override `{"values":{"core.item.damage":{"type":"INTEGER","text":"0"}},"disabled":[]}`. Resolution uses the property default, parent, compatible packs, local template and finally the individual patch. Conflicting packs invalidate the release. A null value with disable set suppresses the key. Clear both to reset. Defaults are server-only, read-only and permanent. Use P66 after rebuilding. Restore earlier content by publishing a compatible new edition. [Catalog](../server/src/main/java/org/jadv/server/Catalog.java), [CatalogStore](../server/src/main/java/org/jadv/server/CatalogStore.java), [Migrations](../server/src/main/java/org/jadv/server/Migrations.java).

Append an ordered SQL group to [Migrations](../server/src/main/java/org/jadv/server/Migrations.java). Keep existing positions stable. Rebuild and test fresh creation and upgrade on copies. For data writes use `Database.transaction` and one connection across all statements. Do not commit or close it inside the callback. Test both engines with [check-database](../scripts/check-database). It creates a temporary cluster on loopback with a private socket and stops it on exit. Requires PostgreSQL tools on PATH. Regular verify skips PostgreSQL without the fixture.

```sh
PATH="$(brew --prefix postgresql@17)/bin:$PATH" scripts/check-database
```

[Accounts](../server/src/main/java/org/jadv/server/Accounts.java) protects the last active administrator. The terminal sink in the database tests captures only disposable credentials. Never log a password or a verifier.

[Sessions](../server/src/main/java/org/jadv/server/Sessions.java) distinguishes web and game credentials. Use the session ID for administration, never the secret. Test stop and release separately with an injected clock.

Change [account.html](../server/src/main/resources/account.html) and [style.css](../server/src/main/resources/style.css) together with the form handlers in [AccountWeb](../server/src/main/java/org/jadv/server/AccountWeb.java). Keep HTML escaping enabled. Rebuild, run P15 and restore both resources together to revert.

The admin view joins safe account and session projections by account ID. Check each privileged command in Sessions. Hiding buttons alone cannot protect a direct POST.

Update [AccountPacket](../protocol/src/main/java/org/jadv/protocol/AccountPacket.java) alongside the schema. The coded streams use the official Java runtime without generated classes. Rebuild both ends. Test handshake bytes with `./mvnw -pl protocol test` and run the database check for the packaged server.

[Launcher](../client/src/main/java/org/jadv/client/Launcher.java) selects [Login](../client/src/main/java/org/jadv/client/Login.java) by default. Keep network calls off the FX thread. After packaging, run the disposable app-image check from the project root. Only the copy includes the UI test driver.

```sh
. .mvn/temurin.sh
python3 scripts/check-accounts.py
```

Make the locally installed Playwright module available to Node via its normal module lookup or NODE_PATH and use the matching Chromium. From the project root after packaging with Temurin active, run the following. The [driver](../scripts/check-accounts.py) coordinates two test windows, a temporary TCP relay and the [browser](../scripts/check-sessions.cjs). Keep the test running through the full timeout. To exercise faster detection temporarily halve the two-second pulse in Login, repeat P19 and restore the original delay.

```sh
python3 scripts/check-accounts.py --sessions
```

Before running the combined check, complete the [manual rights and licensing review](RIGHTS.md) for all inputs and tools, including transitive dependencies and native tools. The package inventory at the end checks the build against the reviewed inputs. It grants no approval.

For the combined check run the commands below from the project root using the same browser prerequisites. Put PostgreSQL 17 tools on PATH. The database script creates and removes a new local cluster each time. The first call runs database integration tests. The `--accounts` option runs both account screens against a separate fresh cluster. Never supply production credentials.

```sh
. .mvn/temurin.sh
./mvnw -B -ntp -Dquarkus.analytics.disabled=true clean verify
scripts/check-database
python3 scripts/check-accounts.py --sessions
python3 scripts/check-accounts.py --crowd
scripts/check-database --accounts
python3 scripts/check-accounts.py --frontier
python3 scripts/check-client-content.py
scripts/check-database --frontier
scripts/check-layout
scripts/check-no-brew
python3 scripts/check-docs.py
python3 scripts/check-rights.py packages
```

## Docking
<!-- doc: id=dock.implementation kind=implementation audience=developer -->
<!-- relates: JADV-44 JADV-45 -->

[GameWorkspace](../client/src/main/java/org/jadv/client/GameWorkspace.java) uses NeitzelLib fx 1.0.13 on the client classpath. Attach only after mounting the pane in the stage scene. The placement rule reserves the centre and the layout declares no top area. To change the initial panel width, edit the 300 logical pixels in edge, rebuild the client, run P21 and revert the width. The packaged JVM enables native access for JavaFX graphics and classpath mouse state observation. Do not add untrusted plugins. Only docking and SLF4J API are required from the added archives. Review dependencies before using other library features.

Controls.Sheet updates live controls from Frame. New panes need a stable tool key, a title and an edge in PlayScreen. Use the existing ownership commands. Exercise tool movement in P22 before changing layout defaults.

The two-window check adds [PeerCheck](../client/src/test/java/org/jadv/client/PeerCheck.java) only to a temporary copy. It calls the packaged launcher with Mira, waits for the driver and leaves through the game menu. Check both exit codes and both logs. An exception on shutdown, unexpected disconnection or a missing peer acknowledgement fails the check. Forced termination is reserved for cleanup after failure.

[ToolLayout](../client/src/main/java/org/jadv/client/ToolLayout.java) uses a separate mapper with explicit variants and the public rectangle constructor. Keep the four root areas stable. Files over 128 KiB fall back to defaults. Run `scripts/check-layout` after packaging. The test substitutes off-screen coordinates and tests the live recovery handler. Repeat manually with a second display for physical acceptance.

After changes to the game window, run P20 through P23 from this checkout, then use [P24](ACCEPTANCE.md#p24-displays) to check native dragging and screen events. The isolated play test uses a disposable home and never needs a saved user layout.

## Characters
<!-- doc: id=characters.implementation kind=implementation audience=developer -->
<!-- relates: JADV-40 JADV-42 JADV-43 JADV-46 JADV-47 JADV-48 -->

[Heroes](../server/src/main/java/org/jadv/server/Heroes.java) binds each query to the authenticated owner. [Hero](../protocol/src/main/java/org/jadv/protocol/Hero.java) and [Race](../protocol/src/main/java/org/jadv/protocol/Race.java) expose only public fields. Change base values with a new migration. Use an isolated copy, verify the catalogue with P25 and restore the old backup when reverting.

Keep [Roster](../protocol/src/main/java/org/jadv/protocol/Roster.java) and the schema in sync. After extending the message, compare both directions with the independent binary fixture in P26. On an uncertain write, read the roster before another attempt.

The creation form in Login renders the existing human model through Controls.portrait. Register a renderer before allowing another model in the picker. AccountWeb loads names and race labels in one authorised query for the Qute panel. Run P27 after changing the template or form.

The local and account clients share [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java). Login discards queued intentions on loss. [Party](../world/src/main/java/de/jadventure/world/Party.java) uses Body and Navigation. Sessions serialises entry, movement and [Positions](../server/src/main/java/org/jadv/server/Positions.java) checkpoints. To change the shared start, adjust the point in Party and compare fresh and returning UUIDs with P28. Revert the change and use a clean test store.

[Possessions](../server/src/main/java/org/jadv/server/Possessions.java) persists one checked [ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java) in separate binding and location rows with JSON placement metadata. Change the initial delay only on a fresh isolated database and rerun P29 with matching deadlines. Keep a single writer. Reload the previous backup for rollback.

On a fresh database exercise the Login confirmation form with P30. Keep the pending ID on the game binding only. Use Possessions.delete for both the owner predicate and stock update. Never reuse the previous UUID when a name is taken again.

## Shared simulation
<!-- doc: id=simulation.implementation kind=implementation audience=developer -->
<!-- relates: JADV-49 JADV-50 JADV-51 JADV-52 JADV-53 JADV-54 JADV-73 JADV-74 JADV-75 JADV-76 JADV-77 JADV-78 JADV-79 JADV-80 JADV-81 JADV-82 JADV-83 JADV-84 JADV-85 JADV-86 JADV-87 JADV-88 JADV-89 JADV-90 JADV-91 JADV-92 JADV-93 JADV-94 JADV-95 JADV-96 JADV-97 JADV-98 JADV-99 JADV-100 JADV-101 JADV-102 JADV-103 JADV-104 JADV-105 JADV-106 JADV-107 JADV-108 JADV-109 JADV-110 JADV-111 JADV-112 JADV-113 JADV-114 JADV-115 JADV-116 JADV-117 JADV-118 JADV-119 JADV-120 JADV-121 JADV-122 JADV-123 JADV-124 JADV-125 JADV-126 JADV-127 JADV-128 JADV-129 JADV-130 JADV-131 JADV-132 JADV-133 -->

[Actions and conditions](#actions-and-conditions) · [Inventory and effects](#inventory-and-effects) · [Groups and movement](#groups-and-movement) · [Combat and enemies](#combat-and-enemies) · [Revival and rewards](#revival-and-rewards) · [Character development](#character-development) · [Economy and crafting](#economy-and-crafting) · [Reputation and quests](#reputation-and-quests) · [Content authoring](#content-authoring) · [Reference game and checks](#reference-game-and-checks) · [Simulation details](#simulation-details)

### Actions and conditions

**JADV-73 · Private resync.** Use `connection.receipt("contest")` after a lost reply. Read play().result() for the historical notice and play().frame() for the fresh view. Drop a poll and acknowledge the prior sequence. The server returns a complete filtered base 0. Keep transport writes outside simulation locks. Test new field numbers in [account.proto](../protocol/src/main/resources/account.proto) and both codec directions. Rebuild both ends. To revert optional fields deploy the previous compatible client and server after checking database compatibility. [Play](../protocol/src/main/java/org/jadv/protocol/Play.java), [InventoryResult](../protocol/src/main/java/org/jadv/protocol/InventoryResult.java), [Updates](../protocol/src/main/java/org/jadv/protocol/Updates.java), [AccountConnection](../protocol/src/main/java/org/jadv/protocol/AccountConnection.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Login](../client/src/main/java/org/jadv/client/Login.java), [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java). From the checkout root run `./mvnw -pl client -am test`. In UpdatesTest compare a lower full revision before and after Updates.clear(). In RecoveryTest cancel Login.Recovery both before and after opening. After packaging run `python3 -B scripts/check-accounts.py --login-errors` on a desktop. AccountCheck runs ClientStateCheck with synthetic replies for group, chat, ability, workshop and comparison controls.

**JADV-74 · Server events.** Implement GameEvents.Behavior, register the class with a fresh factory, its immutable scalar parameters and allowed event types. Use GameEventsTest.placements as the level fixture. Change the second crop from Hafer to Roggen and its expectation. Rebuild and run P70. Only the second listener changes. Revert the edit and rebuild. The pure Attempt check runs before storage. Committed follows successful commit and can trigger a local Named event. A duplicate receipt produces no event. Use trusted server code only. Callbacks return proposals and have no database or network access through the context. [GameEvents](../server/src/main/java/org/jadv/server/GameEvents.java), [ItemActions](../server/src/main/java/org/jadv/server/ItemActions.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java).

**JADV-75 · Visitor conditions.** Use a pure Condition in a Leaf. Combine with Group and name reusable expressions through Reference. Draw reads an existing result without rolling. Smith offers conversation at neutral, special goods at the second friendly grade and a discount at the third. Add a prerequisite to discount in Smith and repeat P71. Only a passing visitor sees that offer. Revert the prerequisite and rebuild to restore the previous policy. Preview returns public labels and approved hints only. Recreate the context and use permits immediately before acting. [Conditions](../server/src/main/java/org/jadv/server/Conditions.java), [Smith](../server/src/main/java/org/jadv/server/Smith.java).

**JADV-76 · Village smith.** Keep offer codes stable. A new menu replaces the old token. Only the server selects the visitor. Bind the callback to the active desktop generation and discard late replies. To change contact storage, append a migration, run both profile tests and rebuild the client and server. [Dialogue](../server/src/main/java/org/jadv/server/Dialogue.java), [Smith](../server/src/main/java/org/jadv/server/Smith.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [AccountSocket](../server/src/main/java/org/jadv/server/AccountSocket.java), [AccountConnection](../protocol/src/main/java/org/jadv/protocol/AccountConnection.java), [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java), [Field](../client/src/main/java/org/jadv/client/Field.java), [Login](../client/src/main/java/org/jadv/client/Login.java).

### Inventory and effects

**JADV-77 · Stack quantities.** Use Packing.transfer with identical owners for a split, distinct owners for handover. Packing.merge selects a target explicitly. Use the resulting immutable stock as a single transaction proposal. Initial maxima and unit masses are potion 20 × 250 g, arrow 200 × 20 g and ore 100 × 500 g. A sword weighs 1,500 g, a shield 3,000 g, a greatsword 3,500 g, chest gear 6,000 g and leg gear 4,000 g. Keep the local five-item scenario separate. Review edition compatibility before changing a rule. [ItemInstance](../world/src/main/java/de/jadventure/world/ItemInstance.java), [ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java), [Packing](../world/src/main/java/de/jadventure/world/Packing.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [ItemActions](../server/src/main/java/org/jadv/server/ItemActions.java), [ItemLedger](../server/src/main/java/org/jadv/server/ItemLedger.java), [InventoryResult](../protocol/src/main/java/org/jadv/protocol/InventoryResult.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java).

**JADV-78 · Bags and sets.** Use scripts/check-database --roleplay to run the inventory scenarios against temporary H2 and PostgreSQL stores. Gear.move changes the parent and Gear.open verifies the caller. Gear.equip evaluates a complete set. Reserve explicit choices, minimize distinct displaced items in stable order, reject removal of filled bags, then validate the resulting slots and weight. For prerequisites start with independent strength. Only pieces enabled without their own bonus contribute to the next pass. Gear.active returns the usable subset after a loss. Supply class and training checks with Requirement.allowed. Gear.permits covers the initial armour and weapon categories. In combat only hand and ammunition slots can change. Preview and recheck saved selections before committing. [Gear](../world/src/main/java/de/jadventure/world/Gear.java), [Packing](../world/src/main/java/de/jadventure/world/Packing.java), [ItemInstance](../world/src/main/java/de/jadventure/world/ItemInstance.java), [ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [ItemLedger](../server/src/main/java/org/jadv/server/ItemLedger.java), [Equipment](../server/src/main/java/org/jadv/server/Equipment.java).

**JADV-79 · Effective values.** Use inventory to reconstruct effects from carried, direct, bag, worn or hand locations. Group equal material lots before UNIQUE, STRONGEST, STACK, LIMITED or PER_UNIT selection. Replace the source set instead of applying changes repeatedly. Party and ItemActions evaluate the resulting inventory for capacity. Use resize for changed maxima. 80 of 100 becomes 80 of 150 during combat and 120 of 150 otherwise. Catch overflow at the action boundary before committing any changes. [Attributes](../server/src/main/java/org/jadv/server/Attributes.java), [Gear](../world/src/main/java/de/jadventure/world/Gear.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [ItemActions](../server/src/main/java/org/jadv/server/ItemActions.java).

**JADV-80 · Timed effects.** Party updates the server clocks before movement. Possessions emits Pulse and Ended through GameEvents. Consume the signed amount once in the recipient system. Update source-dependent auras with the spatial index and a server predicate. A vision change invalidates both item observations and visible terrain at rest. Blindness suppresses recognition even inside two metres. Newly supported materials use a conservative optical fallback. Rebuild both services and run the clock and visibility checks before changing timing. [Effects](../server/src/main/java/org/jadv/server/Effects.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Perception](../world/src/main/java/de/jadventure/world/Perception.java), [Sight](../world/src/main/java/de/jadventure/world/Sight.java), [Knowledge](../world/src/main/java/de/jadventure/world/Knowledge.java), [GameEvents](../server/src/main/java/org/jadv/server/GameEvents.java). Keep the original start when refreshing. Effects compares each overdue pulse with the competing source’s start on the same clock. Pulses already due belong to the earlier interval. When a winner departs, retain its overlapping time spans until the queued weaker pulses have passed them. In Effects.advance record blocked intervals before spending the 256-pulse budget. Drop intervals as soon as the cursor passes them. For movement, cache weight by stock revision. Worlds.LocalStore supplies stableStrength only when no equipped timer can change the bonus. Effects.StackWindow tracks outstanding cutoffs. In EffectsTest.stackedDebt the first 44 delayed pulses still count once. Change the batch boundary only with matching clock and restoration checks.

**JADV-81 · Item variants.** Call Craft.create with explicit variants before attaching the resulting state to an individual piece. Use spend for wear and charges, repair for condition and enchant for a specific upgrade UUID. Determine acquisition, first equipment and use separately from character or account binding. Validate both participants before a transfer. For socket operations use Craft.socket with verified authority. Validate the entire proposal again before commit. No unit inside a stack can carry an individual craft state. [Craft](../world/src/main/java/de/jadventure/world/Craft.java), [Gear](../world/src/main/java/de/jadventure/world/Gear.java), [ItemInstance](../world/src/main/java/de/jadventure/world/ItemInstance.java), [Packing](../world/src/main/java/de/jadventure/world/Packing.java), [ItemLedger](../server/src/main/java/org/jadv/server/ItemLedger.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Attributes](../server/src/main/java/org/jadv/server/Attributes.java).

**JADV-82 · Ground and storage.** Use Party.drop to choose a legal position and Custody.warning before an irreversible action. Reject locked, reserved and quest pieces. Binding prevents public transfer. For bank moves pass verified contact, combat state and capacity. Commit the entire placement proposal against the observed revision and refresh on conflict. Reconcile overdue drops on level load and while running. [Custody](../world/src/main/java/de/jadventure/world/Custody.java), [ItemInstance](../world/src/main/java/de/jadventure/world/ItemInstance.java), [ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Packing](../world/src/main/java/de/jadventure/world/Packing.java), [ItemLedger](../server/src/main/java/org/jadv/server/ItemLedger.java), [ItemActions](../server/src/main/java/org/jadv/server/ItemActions.java), [Attributes](../server/src/main/java/org/jadv/server/Attributes.java).

**JADV-83 · Personal tools.** Register all four independent bags, the combined browser, attributes, effects and shortcut bar before layout restoration. Route requests through the connection serializer on a virtual thread. Reject late results after a session change. Poll at most once per second while idle, asking only for effect information when full data is unnecessary. The first equipment bar supports individual pieces and types. Resolve missing and stale references again against current rows. Use the same movement operation for button and drag. [Belongings](../server/src/main/java/org/jadv/server/Belongings.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Packing](../world/src/main/java/de/jadventure/world/Packing.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [AccountSocket](../server/src/main/java/org/jadv/server/AccountSocket.java), [AccountConnection](../protocol/src/main/java/org/jadv/protocol/AccountConnection.java), [PossessionTools](../client/src/main/java/org/jadv/client/PossessionTools.java), [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java), [Login](../client/src/main/java/org/jadv/client/Login.java).

### Groups and movement

**JADV-84 · Adventure groups.** Use Groups under the session monitor. Only authenticated character IDs may act. Group identity and numbered seat are distinct from admission order and display order. Signal combat identity per actor through combat and end it after recovery. Keep reward history independently. No positions, exploration or chat history are part of membership. Session takeover preserves the same character. [Groups](../server/src/main/java/org/jadv/server/Groups.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java). Tactics.status reads the active instance without loading levels. Extend the public list there and in GroupTools.details together. Test disconnected, distant and physical characters. Login.channel binds tool replies to the active screen generation.

**JADV-85 · Group visibility.** Use the private social extension for membership and group signals. Validate the sender through Sessions. Treat group.position, group.sight and group.map as separate positive effect categories. Call replaceDragon on a life change. Refresh routes before the outgoing view as well as before movement. Only a new request can restart tracking. The client places the pin using the current projection and updates the dragon caption only for the identified actor. [Tactics](../server/src/main/java/org/jadv/server/Tactics.java), [Groups](../server/src/main/java/org/jadv/server/Groups.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Knowledge](../world/src/main/java/de/jadventure/world/Knowledge.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [AccountSocket](../server/src/main/java/org/jadv/server/AccountSocket.java), [AccountConnection](../protocol/src/main/java/org/jadv/protocol/AccountConnection.java), [GroupTools](../client/src/main/java/org/jadv/client/GroupTools.java), [Field](../client/src/main/java/org/jadv/client/Field.java), [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java), [Login](../client/src/main/java/org/jadv/client/Login.java).

**JADV-86 · Live chat.** Send plain text in social and attach pending lines only to private responses. Command senders cannot set their own identities. Check muting on dispatch and delivery. A session must receive the operator notice before the input is enabled. Keep text fields ahead of movement shortcuts. The server service chatRecords requires an administrator browser session, a reason and a time window up to 24 hours. Return at most 100 records per call and write access evidence atomically. [Chat](../server/src/main/java/org/jadv/server/Chat.java), [ChatAudit](../server/src/main/java/org/jadv/server/ChatAudit.java), [Groups](../server/src/main/java/org/jadv/server/Groups.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Accounts](../server/src/main/java/org/jadv/server/Accounts.java), [Migrations](../server/src/main/java/org/jadv/server/Migrations.java), [ChatPane](../client/src/main/java/org/jadv/client/ChatPane.java), [GroupTools](../client/src/main/java/org/jadv/client/GroupTools.java).

**JADV-87 · Local travel.** Use journey on the account roster channel with a UUID request key, expected source and selected hero. Verify proximity, encounter lock, capacity, combat status and safe spawn. Save personal source exploration before transfer. Preflight entry under the session monitor and remove provisional presence on failure. In schema 21 lock the hero, update the unique location, debit game_world.wallet if required and insert game_world.journey in one transaction. Reconcile from the original receipt before repeating. Rebuild view and camera from the returned roster. Group communication spans levels while proximity and tactics remain local. [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Journeys](../server/src/main/java/org/jadv/server/Journeys.java), [Groups](../server/src/main/java/org/jadv/server/Groups.java), [Positions](../server/src/main/java/org/jadv/server/Positions.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Tactics](../server/src/main/java/org/jadv/server/Tactics.java), [Chat](../server/src/main/java/org/jadv/server/Chat.java), [AccountSocket](../server/src/main/java/org/jadv/server/AccountSocket.java), [AccountConnection](../protocol/src/main/java/org/jadv/protocol/AccountConnection.java), [Login](../client/src/main/java/org/jadv/client/Login.java), [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java), [ChatPane](../client/src/main/java/org/jadv/client/ChatPane.java), [GroupTools](../client/src/main/java/org/jadv/client/GroupTools.java). Worlds.resolveTransfer controls retries. Sessions.cancelActivities releases local preparations. LostReply delegates real H2 commits before injecting failures. Run SessionsTest.lostJourney to check the socket, second actor, takeover, retry window and return journey.

**JADV-88 · Target and focus.** VisibleActor fields 10 and 11 carry the observer reference and signed attitude. Preserve both when advancing a delta. Send a decimal reference in the item field of an attack. Bind the overlap picker, party rows, context and action bar to the same personal view. Resolve a menu choice once more at activation. Keep wizard and standalone geometry separate. [Actor](../protocol/src/main/java/org/jadv/protocol/Actor.java), [Play](../protocol/src/main/java/org/jadv/protocol/Play.java), [Updates](../protocol/src/main/java/org/jadv/protocol/Updates.java), [Perception](../world/src/main/java/de/jadventure/world/Perception.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Targets](../client/src/main/java/org/jadv/client/Targets.java), [Field](../client/src/main/java/org/jadv/client/Field.java), [GroupTools](../client/src/main/java/org/jadv/client/GroupTools.java), [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java), [GameWorkspace](../client/src/main/java/org/jadv/client/GameWorkspace.java), [ToolLayout](../client/src/main/java/org/jadv/client/ToolLayout.java), [Login](../client/src/main/java/org/jadv/client/Login.java).

### Combat and enemies

**JADV-89 · Weapon timing.** Use server ticks for bounded approach, windup, release, recovery and a 20-tick equipment switch. Never change a prepared target through a new selection. Retain the interval after cancellation. Revalidate the inventory revision before applying the switch. Charge 250 thousandths per full sprint step, scaling the final step to actual motion and falling back to running at exhaustion. [Actions](../world/src/main/java/de/jadventure/world/Actions.java), [Body](../world/src/main/java/de/jadventure/world/Body.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Patrol](../world/src/main/java/de/jadventure/world/Patrol.java), [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java). Party resolves the usable main hand before Actions.melee binds the instance. The mace uses sword timing and Damage supplies 17–25 base blunt damage.

**JADV-90 · Ability sources.** Use thousandths and carry the regeneration numerator across 20 Hz steps. Delay life, mana and stamina recovery by five, two and one seconds respectively. Spend life down to one point unless sacrifice is explicit. Checkpoint the permanent subset. Store the exact selection and request in game_world.skill_use with game_world.skill_state at release. Retry with the same key. Real-time gates belong to the declared scope. The ring grants a second rank and a passive bonus of five stamina. [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Skills](../server/src/main/java/org/jadv/server/Skills.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [SkillTools](../client/src/main/java/org/jadv/client/SkillTools.java), [Login](../client/src/main/java/org/jadv/client/Login.java).

**JADV-91 · Damage components.** Damage keeps four decimal places through reduction. Use checked multiplication and addition. Reject invalid bounds. Only round the remaining total for display. Pass a server-owned generator and a pure incoming modifier. The human fist now uses a 24-step interval. The sword uses 36. The service retains typed diagnostic values and reports the calculated hit value privately. [Damage](../world/src/main/java/de/jadventure/world/Damage.java), [Body](../world/src/main/java/de/jadventure/world/Body.java), [Party](../world/src/main/java/de/jadventure/world/Party.java).

**JADV-92 · Simultaneous healing.** Settlement receives fixed amounts from Damage and exposes credited effects for the current tick. Use the largest remainders for proportional healing and break ties in original order. Preserve a negative intermediate balance until applying healing. Apply the result to the personal resource pool, cancel pending actions on death and retain the regeneration delay after concurrent healing. [Settlement](../world/src/main/java/de/jadventure/world/Settlement.java), [Body](../world/src/main/java/de/jadventure/world/Body.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Party](../world/src/main/java/de/jadventure/world/Party.java).

**JADV-93 · Spell release.** Use fireball, beam, circle, chain or summon with an authorised rank. A beam pays per application. Anchored circles retain their centre. Chains exclude already used recipients and choose the nearest eligible body in stable order. Resolve every recipient through the typed damage pipeline. Reserve sustained mana separately. Releasing a binding increases availability without generating mana. [Spells](../world/src/main/java/de/jadventure/world/Spells.java), [Body](../world/src/main/java/de/jadventure/world/Body.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Skills](../server/src/main/java/org/jadv/server/Skills.java).

**JADV-94 · Combat participation.** Publish membership to Groups under the session monitor and retain the same identifier until recovery finishes. Do not duplicate attacks when changing stance. Delay weapon changes and reject travel while fighting. Keep the desktop game attached until leave is confirmed. Expired credentials cannot resume a disconnected participant still in combat. Use authenticated takeover. [Combat](../world/src/main/java/de/jadventure/world/Combat.java), [Body](../world/src/main/java/de/jadventure/world/Body.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Settlement](../world/src/main/java/de/jadventure/world/Settlement.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Groups](../server/src/main/java/org/jadv/server/Groups.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Login](../client/src/main/java/org/jadv/client/Login.java).

**JADV-95 · NPC threat.** Only schedule active responders. Use personal sight and current permissions. Keep stable insertion order for ties after the existing target and distance. A valid taunt raises threat to the current maximum and the last accepted one forces selection for its full duration. Use the ordinary timeline for approach and bite or unarmed response. Drop lost contacts after one hundred steps. Clear on departure or explicit relocation. [Threat](../world/src/main/java/de/jadventure/world/Threat.java), [Npc](../world/src/main/java/de/jadventure/world/Npc.java), [Patrol](../world/src/main/java/de/jadventure/world/Patrol.java), [Party](../world/src/main/java/de/jadventure/world/Party.java).

**JADV-96 · Boss attempts.** Use descending 75, 50 and 25 percent gates. On a large crossing execute every mandatory gate and the final one. Never replay a completed gate after healing. The current example increases armour. Pass the exact attempt to the administrator operation. Do not persist a runtime lock or infer a win after restart. [Encounter](../world/src/main/java/de/jadventure/world/Encounter.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Combat](../world/src/main/java/de/jadventure/world/Combat.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java). Run Party.finishDefeated after resolveEncounter. Settle queued damage and update threat before healing a patrol at home. In PerceptionTest.lastHitAtHome give it one health point and queue a hit for two. Expect exactly one victory.

**JADV-97 · Combat display.** Use the account session for status and the current personal reference for target health and own threat. Never derive damage from animation elapsed time. Discard seen sequence numbers. The local mode keeps independent gestures. [Actions](../world/src/main/java/de/jadventure/world/Actions.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [FightTools](../client/src/main/java/org/jadv/client/FightTools.java), [PlayScreen](../client/src/main/java/org/jadv/client/PlayScreen.java), [Login](../client/src/main/java/org/jadv/client/Login.java).

### Revival and rewards

**JADV-98 · Death and recovery.** Preserve the unique death in the resource snapshot. Restore life, mana and stamina in percent as 50/50/50 at the point, 100/100/100 at a temple, 30/20/30 for simple spells, 60/40/60 for improved spells and 20/10/20 in combat. Offer creation belongs to trusted issuers. Serialize answers through Sessions. [Revival](../world/src/main/java/de/jadventure/world/Revival.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Settlement](../world/src/main/java/de/jadventure/world/Settlement.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [FightTools](../client/src/main/java/org/jadv/client/FightTools.java). Party.settleCombat retains the ordering of settlement, death and encounter resolution. Recalls owns the shared charge and offer lifetime. Check PriestTest.departedDuringRecovery before changing either boundary.

**JADV-99 · Contribution and eligibility.** Only positive amounts count. Keep first and last steps per participant and effective totals by type. Expose only the observer’s lock. Confirm delivery by attempt key. A reset discards participation. A new life invalidates earlier observations. [Participation](../world/src/main/java/de/jadventure/world/Participation.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Groups](../server/src/main/java/org/jadv/server/Groups.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java). Rewards.book reserves the attempt inside the transaction. On a duplicate it rolls back to the savepoint and reads the committed receipt. Otherwise it locks existing heroes in UUID order before crediting objectives and splitting the pool. Concurrent settlement of the same attempt yields one receipt and one payout.

**JADV-100 · Personal advancement.** For opponent minus character level at −10 or below, −9, −5, −2, 3 and 6 apply 0, 25, 60, 100, 120 and 150 percent from the corresponding boundary. Grant three class increases and two free points per level. Keep the absolute resource amount in combat and the proportion rounded down otherwise. Ten effective practice events form one skill unit within the training limit. [Progress](../server/src/main/java/org/jadv/server/Progress.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Migrations](../server/src/main/java/org/jadv/server/Migrations.java).

**JADV-101 · Quality and opt out.** Validate every reachable class and tier pair. Draw the quality once per source. Only then select a weighted usable variant without checking current training. Return the resulting item without any private settings. [Loot](../server/src/main/java/org/jadv/server/Loot.java), [Craft](../world/src/main/java/de/jadventure/world/Craft.java), [Gear](../world/src/main/java/de/jadventure/world/Gear.java).

**JADV-102 · Victory and collection.** Read the original victory before any random draw. Use the confirmed membership circle and final private minimum. Collection checks owner, expiry and capacity and commits the inventory revision with claim removal. Only the server can create claims. [Rewards](../server/src/main/java/org/jadv/server/Rewards.java), [Loot](../server/src/main/java/org/jadv/server/Loot.java), [Progress](../server/src/main/java/org/jadv/server/Progress.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Possessions](../server/src/main/java/org/jadv/server/Possessions.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Chat](../server/src/main/java/org/jadv/server/Chat.java), [LootTools](../client/src/main/java/org/jadv/client/LootTools.java). SessionsTest.deliverAgain injects a lost commit reply before a separate delivery failure. The wallet must receive 101 copper exactly once.

### Character development

**JADV-103 · Choosing a class.** Each profile starts with sixty points. The cycle of four level gains grants three fixed and two free points each. Confirm one point against the previewed remaining balance and level. Recompute strength and pool limits. Warriors start at zero rage, rogues at full energy with zero combo points. The other classes use mana. Switch only to learned paths while alive and out of combat. [Vocation](../protocol/src/main/java/org/jadv/protocol/Vocation.java), [Roster](../protocol/src/main/java/org/jadv/protocol/Roster.java), [Heroes](../server/src/main/java/org/jadv/server/Heroes.java), [Classes](../server/src/main/java/org/jadv/server/Classes.java), [Progress](../server/src/main/java/org/jadv/server/Progress.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Skills](../server/src/main/java/org/jadv/server/Skills.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Login](../client/src/main/java/org/jadv/client/Login.java), [ClassTools](../client/src/main/java/org/jadv/client/ClassTools.java). For an existing hero, confirm admission and training before making the choice permanent.

**JADV-104 · Warrior combat.** Block costs two plus prevented points divided by five rounded up. Halve perfect cost and apply the defender discount before final rounding. A partial payment buys the same fraction of protection. The three specialised curricula replace shared variants at levels 20 through 40. Apply a five percent shorter core timer from 45 and the capstone from 50. Roster changes restore the learned direction from the career ledger. [Warrior](../world/src/main/java/de/jadventure/world/Warrior.java), [Training](../world/src/main/java/de/jadventure/world/Training.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Body](../world/src/main/java/de/jadventure/world/Body.java), [Actions](../world/src/main/java/de/jadventure/world/Actions.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Classes](../server/src/main/java/org/jadv/server/Classes.java), [Skills](../server/src/main/java/org/jadv/server/Skills.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [SkillTools](../client/src/main/java/org/jadv/client/SkillTools.java).

**JADV-105 · Mage schools.** An exact temporary grant carries the reservation. Interrupt preparation on movement. Charge each channel pulse separately. Keep released burning by source through specialisation changes. Recheck the swept body for blink and keep the field centre fixed. Training variants share the original recovery. [Mage](../world/src/main/java/de/jadventure/world/Mage.java), [Training](../world/src/main/java/de/jadventure/world/Training.java), [Spells](../world/src/main/java/de/jadventure/world/Spells.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Classes](../server/src/main/java/org/jadv/server/Classes.java), [Skills](../server/src/main/java/org/jadv/server/Skills.java), [Field](../client/src/main/java/org/jadv/client/Field.java), [SkillTools](../client/src/main/java/org/jadv/client/SkillTools.java).

**JADV-106 · Priest and recall.** Pay renewal once and schedule six one-second pulses of five plus one fifth wisdom. Reapplication by the same caster preserves the next due step. Keep the strongest remaining protection in its group, with earliest expiry first on ties. Credit only effective healing and actual shield use. Soul transfer uses the original actual loss. Disease precedes poison and curse precedes harmful magic in cleansing. [Priest](../world/src/main/java/de/jadventure/world/Priest.java), [Training](../world/src/main/java/de/jadventure/world/Training.java), [Spells](../world/src/main/java/de/jadventure/world/Spells.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Effects](../server/src/main/java/org/jadv/server/Effects.java), [Settlement](../world/src/main/java/de/jadventure/world/Settlement.java), [Revival](../world/src/main/java/de/jadventure/world/Revival.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java). In PriestTest.lostAcknowledgement fail the write response after recording the accepted offer, then fail its first lookup. The competing offer must stay blocked. Restore read access and retry without a second write.

**JADV-107 · Rogue and ammunition.** Keep up to five points on the attacker through target changes. Reserve the entire balance for a finisher and release it on cancellation. Derive the rear arc from the defender, excluding overlap. [Rogue](../world/src/main/java/de/jadventure/world/Rogue.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Training](../world/src/main/java/de/jadventure/world/Training.java), [Craft](../world/src/main/java/de/jadventure/world/Craft.java), [Gear](../world/src/main/java/de/jadventure/world/Gear.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Settlement](../world/src/main/java/de/jadventure/world/Settlement.java), [Skills](../server/src/main/java/org/jadv/server/Skills.java).

**JADV-108 · Paladin and auras.** Restrict aura sources to live local members in unobstructed range. Reuse prayer reservations and shield costs without the warrior’s perfect block. Keep base sacrifice strictly nonlethal and separate from damage. [Paladin](../world/src/main/java/de/jadventure/world/Paladin.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Priest](../world/src/main/java/de/jadventure/world/Priest.java), [Abilities](../world/src/main/java/de/jadventure/world/Abilities.java), [Training](../world/src/main/java/de/jadventure/world/Training.java), [Warrior](../world/src/main/java/de/jadventure/world/Warrior.java), [Settlement](../world/src/main/java/de/jadventure/world/Settlement.java), [Damage](../world/src/main/java/de/jadventure/world/Damage.java), [Skills](../server/src/main/java/org/jadv/server/Skills.java).

**JADV-109 · Class comparison.** Run BalanceTest with seeds 71, 88 and 105, resetting the random sequence at each step. Each BAL row gives level, scenario, path index or minus one, class index and median/range pairs for damage, healing, absorption, transfer, consumption, live steps, remaining health, opening damage, excess healing and threat. Consumption counts paid primary costs. Five further pairs show paid stamina, mana, rage, energy and combo points in that order. Gains in the same step do not offset a charge. Damage uses ten thousand units per point, resources one thousand. Class indices follow Vocation.HUMAN. [Party](../world/src/main/java/de/jadventure/world/Party.java), [Training](../world/src/main/java/de/jadventure/world/Training.java), [Damage](../world/src/main/java/de/jadventure/world/Damage.java), [Settlement](../world/src/main/java/de/jadventure/world/Settlement.java).

### Economy and crafting

**JADV-110 · Prices and purse.** In Prices use a ratio of arbitrary precision through the last basis point factor. Apply 20 percent plus 80 percent times remaining durability. The merchant rounds bids down and asks up. Preserve zero and minus one. Check the highest bid against the lowest ask of shared stock. [Prices](../server/src/main/java/org/jadv/server/Prices.java), [Conditions](../server/src/main/java/org/jadv/server/Conditions.java), [Smith](../server/src/main/java/org/jadv/server/Smith.java), [Rewards](../server/src/main/java/org/jadv/server/Rewards.java).

**JADV-111 · Merchant cart.** Adjust OFFERS in Market to change supply limits. The sample sword consumes one ore plus copper. New goods cannot pay material costs in the same cart. Test a reduced limit in both database profiles before replacing the list. [Market](../server/src/main/java/org/jadv/server/Market.java), [Merchandise](../server/src/main/java/org/jadv/server/Merchandise.java), [Accounts](../server/src/main/java/org/jadv/server/Accounts.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Dialogue](../server/src/main/java/org/jadv/server/Dialogue.java), [Prices](../server/src/main/java/org/jadv/server/Prices.java), [MarketTools](../client/src/main/java/org/jadv/client/MarketTools.java).

**JADV-112 · Personal buyback.** Buyback locks through the inventory transaction. Preserve the stable counter across incarnations. Require exact material edition and amount for barter. At most 50 entries per character and merchant, warning before displacement. [Buyback](../server/src/main/java/org/jadv/server/Buyback.java), [Market](../server/src/main/java/org/jadv/server/Market.java), [Merchandise](../server/src/main/java/org/jadv/server/Merchandise.java), [ItemLedger](../server/src/main/java/org/jadv/server/ItemLedger.java). Reject a single batch exceeding 50 new entries before eviction.

**JADV-113 · Direct exchange.** Require both participants in the same instance within two metres. Remove both offers before checking final capacity. Preserve whole UUIDs, allocate new split IDs and apply acquisition binding. Commit both inventory receipts with money under the ledger lock. [Exchange](../server/src/main/java/org/jadv/server/Exchange.java), [ItemActions](../server/src/main/java/org/jadv/server/ItemActions.java), [GameEvents](../server/src/main/java/org/jadv/server/GameEvents.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [TradeTools](../client/src/main/java/org/jadv/client/TradeTools.java). A stack offered for trade cannot be split even by its owner. After uncertain transfers reload inventory revisions.

**JADV-114 · Training and gathering.** Add sites to SITES with a defined material and tool. Use tenths up to the recipe limit, two per success and one in the last ten skill levels. Release after two seconds and discard unfinished work on departure. [Trades](../server/src/main/java/org/jadv/server/Trades.java), [Market](../server/src/main/java/org/jadv/server/Market.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Merchandise](../server/src/main/java/org/jadv/server/Merchandise.java), [Game](../protocol/src/main/java/org/jadv/protocol/Game.java), [Packing](../world/src/main/java/de/jadventure/world/Packing.java). Repeating the same start after gathering returns the original result.

**JADV-115 · Work at the forge.** Reject protected or bound raw materials. Keep the original gear identity for repair or enchantment. Check unrestricted purchases against resale and salvage. The sword requires limited gathering and recovers only one ore. [Workshop](../server/src/main/java/org/jadv/server/Workshop.java), [Trades](../server/src/main/java/org/jadv/server/Trades.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [WorkshopTools](../client/src/main/java/org/jadv/client/WorkshopTools.java). Release materials when a matching finish detects an obsolete inventory revision. BookingChecks.jobRequest copies the unit for workshop only. Check both late and matching requests in WorkshopProbe.

**JADV-116 · Continuity across ownership changes.** Track two ore and one wood from extraction, nine hammer points remaining, 25 copper for the transfer, one ore for repair and one ore recovered. Reopen storage and retry the final operation. [Market](../server/src/main/java/org/jadv/server/Market.java), [Exchange](../server/src/main/java/org/jadv/server/Exchange.java), [Workshop](../server/src/main/java/org/jadv/server/Workshop.java), [Trades](../server/src/main/java/org/jadv/server/Trades.java), [Custody](../world/src/main/java/de/jadventure/world/Custody.java), [Buyback](../server/src/main/java/org/jadv/server/Buyback.java).

### Reputation and quests

**JADV-117 · Directed service access.** Use explicit invitation, promotion, resignation and direct consequences. Rank thresholds start at 200, 400 and 600. Check exclusions both ways. Limit help to 60 positive points per UTC day. Until the first faction entry the existing personal introduction remains effective. [Factions](../server/src/main/java/org/jadv/server/Factions.java), [Dialogue](../server/src/main/java/org/jadv/server/Dialogue.java), [Smith](../server/src/main/java/org/jadv/server/Smith.java), [Market](../server/src/main/java/org/jadv/server/Market.java), [Prices](../server/src/main/java/org/jadv/server/Prices.java).

**JADV-118 · Personal quest history.** Validate all branches, connectivity and thresholds before publication. Use a threshold of one for any task, the count for all tasks or the requested minimum. Bind successors to stable answer keys. Only passed conditions allow acceptance. [Quests](../server/src/main/java/org/jadv/server/Quests.java), [Migrations](../server/src/main/java/org/jadv/server/Migrations.java), [Conditions](../server/src/main/java/org/jadv/server/Conditions.java).

**JADV-119 · Farmer conversations.** Attach the speaker to the meadow spatial index. Check visibility and reach before issuing a key. On confirmation compare the exact response set, standing and run. Provide only approved choices without hidden conditions. [Conversations](../server/src/main/java/org/jadv/server/Conversations.java), [Quests](../server/src/main/java/org/jadv/server/Quests.java), [Factions](../server/src/main/java/org/jadv/server/Factions.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [StoryTools](../client/src/main/java/org/jadv/client/StoryTools.java). Use SessionsTest.changedOffer to replace the edition after preview. A rollback must leave no active run.

**JADV-120 · Shared discoveries.** Use VISIT, GATHER, ESCORT, ACTION and VICTORY with verified target keys. A suffix after the hash sign distinguishes independent matching tasks. Require the living companion in the destination area for the same escort attempt. [Objectives](../server/src/main/java/org/jadv/server/Objectives.java), [Quests](../server/src/main/java/org/jadv/server/Quests.java), [Conversations](../server/src/main/java/org/jadv/server/Conversations.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Rewards](../server/src/main/java/org/jadv/server/Rewards.java), [Trades](../server/src/main/java/org/jadv/server/Trades.java), [Workshop](../server/src/main/java/org/jadv/server/Workshop.java).

**JADV-121 · Daily deliveries.** Accept only protected run-specific material. Collect each acorn individually and deliver all carried eligible pieces. Keep earlier partial payments on failure and release protection on retained expired acorns. Use coins or a potion as exclusive alternatives. [Delivery](../server/src/main/java/org/jadv/server/Delivery.java), [Objectives](../server/src/main/java/org/jadv/server/Objectives.java), [Quests](../server/src/main/java/org/jadv/server/Quests.java), [Conversations](../server/src/main/java/org/jadv/server/Conversations.java), [Rewards](../server/src/main/java/org/jadv/server/Rewards.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java). Delivery.advance counts carried and stored pieces of this run plus prior deliveries. Delivery.release unlocks surplus on completion and expiry. Preserve independent personal and trade locks.

**JADV-122 · Local restitution.** Reject reports without identification, permission violations or effective action. The service checks its own visitor. Lock the selected incident, consume at most one payment or earned completion and leave all other incidents intact. [Justice](../server/src/main/java/org/jadv/server/Justice.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Dialogue](../server/src/main/java/org/jadv/server/Dialogue.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Participation](../world/src/main/java/de/jadventure/world/Participation.java), [Delivery](../server/src/main/java/org/jadv/server/Delivery.java).

**JADV-123 · Private journal.** Project chapters with run, story, label, phase and coins. Never serialize the graph, witnesses, filters or a party member's decision. Renew the view after successful commands. [QuestBook](../server/src/main/java/org/jadv/server/QuestBook.java), [JournalTools](../client/src/main/java/org/jadv/client/JournalTools.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Conversations](../server/src/main/java/org/jadv/server/Conversations.java), [Delivery](../server/src/main/java/org/jadv/server/Delivery.java).

**JADV-124 · Learning a specialisation.** Add a solo scenario for each path. Preserve shared technique deadlines on change. In regular play record at most one effective fire or healing use per step, capped at twice the character level plus ten up to 100. Ten points raise the skill by one. Recheck exact equipment identities on restore. [Academy](../server/src/main/java/org/jadv/server/Academy.java), [Classes](../server/src/main/java/org/jadv/server/Classes.java), [Equipment](../server/src/main/java/org/jadv/server/Equipment.java), [Training](../world/src/main/java/de/jadventure/world/Training.java), [Party](../world/src/main/java/de/jadventure/world/Party.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [ClassTools](../client/src/main/java/org/jadv/client/ClassTools.java).

### Content authoring

**JADV-125 · Editing definitions.** Use SET for a local value, INHERIT for a compatible parent and DISABLE for an explicit suppression. The deployed Smith contract defaults to three metres. Validation reports the offending field. Use the reverse reference list before editing a base. [Studio](../server/src/main/java/org/jadv/server/Studio.java), [Catalog](../server/src/main/java/org/jadv/server/Catalog.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [StudioTools](../client/src/main/java/org/jadv/client/StudioTools.java), [WizardWindow](../client/src/main/java/org/jadv/client/WizardWindow.java).

**JADV-126 · Connected rule forms.** Extend the approved field map and form together. Use field identifiers in validation failures. Keep the prior draft intact after a failure. The first recipe fields express costs for an unrestricted materials check. Actual limited gathering is independent. [Scenarios](../server/src/main/java/org/jadv/server/Scenarios.java), [Studio](../server/src/main/java/org/jadv/server/Studio.java), [StudioTools](../client/src/main/java/org/jadv/client/StudioTools.java), [Loot](../server/src/main/java/org/jadv/server/Loot.java), [Quests](../server/src/main/java/org/jadv/server/Quests.java), [Workshop](../server/src/main/java/org/jadv/server/Workshop.java).

**JADV-127 · Isolated preview and exchange.** Version JAdventure.local/1 uses only named data contracts. Restrict string values to catalogue keys. Resolve synthetic prices and roll the configured loot table with a local random stream. Do not retain the author in an export. [Sandbox](../server/src/main/java/org/jadv/server/Sandbox.java), [Scenarios](../server/src/main/java/org/jadv/server/Scenarios.java), [Studio](../server/src/main/java/org/jadv/server/Studio.java), [StudioTools](../client/src/main/java/org/jadv/client/StudioTools.java).

**JADV-128 · Atomic publication and restoration.** Use the active package for new orders and the smith offer. Freeze rewards and dialogue targets per story. Recipes and class contracts serve as validation inputs. Custom entries remain catalogue data until explicitly consumed. [Releases](../server/src/main/java/org/jadv/server/Releases.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Market](../server/src/main/java/org/jadv/server/Market.java), [Conversations](../server/src/main/java/org/jadv/server/Conversations.java), [Rewards](../server/src/main/java/org/jadv/server/Rewards.java), [StudioTools](../client/src/main/java/org/jadv/client/StudioTools.java).

### Reference game and checks

**JADV-129 · The meadow adventure.** Keep farmer, healer and trainer services at the village meeting point. Check range and remaining combat ties on the server. Use the action from the workshop transaction and the victory from settlement. Do not count inventory possession. [Adventure](../server/src/main/java/org/jadv/server/Adventure.java), [Delivery](../server/src/main/java/org/jadv/server/Delivery.java), [QuestBook](../server/src/main/java/org/jadv/server/QuestBook.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Workshop](../server/src/main/java/org/jadv/server/Workshop.java), [JournalTools](../client/src/main/java/org/jadv/client/JournalTools.java). Sessions supplies the server’s contact checks to Delivery.contact. The village reward remains available at either contact.

**JADV-130 · Audited corrections.** Lock the account and wallet. Insert one permanent correction per character and attempt with the original amount, time and reason. A spent claim blocks automatic reversal. No claim, experience or historical receipt is modified. [Evidence](../server/src/main/java/org/jadv/server/Evidence.java), [Rewards](../server/src/main/java/org/jadv/server/Rewards.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [AccountWeb](../server/src/main/java/org/jadv/server/AccountWeb.java), [ChatAudit](../server/src/main/java/org/jadv/server/ChatAudit.java).

**JADV-131 · Controlled shutdown and recovery.** In isolated profiles terminate children directly before and after the reward commit. Restore a pending claim with its exact identity and a 75 copper story alongside the new 92 copper release. Retain real deadlines. Revive removed dead players on entry. [Database](../server/src/main/java/org/jadv/server/Database.java), [Releases](../server/src/main/java/org/jadv/server/Releases.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java).

**JADV-132 · Role playing load tests.** Warm up all sockets, then race for one item, resume a session and check both authorized editors and a denied request. Pace group updates, personal quest progress and a purchase. Replay each confirmation. Reject one stale preview deliberately. [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [GameEvents](../server/src/main/java/org/jadv/server/GameEvents.java), [Sessions](../server/src/main/java/org/jadv/server/Sessions.java). For load and recovery probes the launcher reads the disposable cluster identifier over the local PostgreSQL socket. Compare JADV_TEST_PG_CLUSTER on the actual connection before initialization and require an empty game schema on first use. Both `LoadSeed` and `scripts/test_processes.py` reject existing objects in the public schema, including functions and types. In `LoadCheck` count one ordinary frame or play request per occupied slot. Exclude warm-up and additional actions. Check that `planned` equals `missed` plus `completed` plus `late`. Divide only `completed` by 15. Late replies remain in latency statistics.

**JADV-133 · Complete local rehearsal.** Run a clean reactor build with both integration profiles. scripts/check-docs.py checks each role-playing rule against evidence, a test link, an assumption, a numbered acceptance case and the three technical chapters. Keep player tasks in the user guide and actual checks in the verification matrix. [Sessions](../server/src/main/java/org/jadv/server/Sessions.java), [Worlds](../server/src/main/java/org/jadv/server/Worlds.java), [Releases](../server/src/main/java/org/jadv/server/Releases.java), [Evidence](../server/src/main/java/org/jadv/server/Evidence.java). Run `python3 -B scripts/test-isolation.py` from the root. ProbeTasks and LoadTasks share a deadline across each group. test_processes.stop_all escalates after a timeout and checks each remaining child. In test_processes.stop_all preserve the earlier ShutdownError when a later terminal close also fails.

### Simulation details

For JADV-49 configure the route in Patrol. Pass all candidate neighbours to Npc.change and retry a refused transition on the next step. Keep Game.ACCOUNT_DRAGON outside the character name alphabet. The original Zone still uses Hatchling. Run P32 after changes.

For JADV-51 keep one Updates instance per connection. Call send with frame or play for automatic merging. For wire tests poll with an explicit base. Run UpdatesTest and P33. Keep input processing serial and wait at least 50 ms after each regular reply in the desktop loop. Sessions checks the level of the projection again. Only active wizard inspection bypasses sight.

Field builds the display groups from the latest complete projection, preferring the local player. Resolve multiple hits against group membership and item IDs. Drop stale choices and create models only for the representatives. Test P34 after changing selection, the input queue or interpolation.

P35 uses [CrowdCheck](../client/src/test/java/org/jadv/client/CrowdCheck.java) with a disposable loopback database. Allow several minutes for creating real logins, round trips and a 61-second idle interval. Read the six wave lines as elapsed wall time and received replies, including the deliberate delay after each poll. Keep these separate from server tick time. The desktop pair checks the shield even without the crowd option.

Use the embeddedLifetime check in DatabaseIT to verify the H2 write delay and rollback across release and reopen. Keep the extra connection inside the server lifecycle so maintenance and migration checks can release the file independently.

The reference layout in [Frontier](../server/src/main/java/org/jadv/server/Frontier.java) uses metres from the south-west corner. Coordinates range from zero inclusive to 4096 exclusive. Read rows from south to north. Symbols g, w, p, =, h, t, c, r and d mean grass, road, trail, bridge, house, tavern, cave, ruin and dragon ground. Water (~), walls (#) and trees (f) block travel. For a test move the third HOUSE from x=30 to 31 and shift the matching samples in FrontierTest by one. Rebuild and check the entrance at 33 / 18, then restore both files. Use P36 when changing the cache or index.

JADV-54. In Navigation.sparseRoute compare the weighted estimate with the known travel distance. Each half-metre or longer edge must pass canMove. Keep SEARCH_LIMIT on total insertions even if an entry replaces a costlier path. In TravelTest change the closed column from 64 to 65, update the corresponding expected bank, verify the stop and restore both values. Run P37 and the small-map tests.

P39 clicks nine reference destinations from the packaged application and records the lower window column and rendered cell count on arrival. Use a fresh server and application image in the same checkout. The driver creates a temporary Camera character. Check for arrival at 120.5 / 15.5 after the restart. Other account profiles exercise the shield race independently.

## Sight and exploration
<!-- doc: id=visibility.implementation kind=implementation audience=developer -->
<!-- relates: JADV-55 JADV-56 JADV-57 JADV-58 -->

P40. Run ./mvnw -pl world -am -Dtest=SightTest -Dsurefire.failIfNoSpecifiedTests=false test. The sample alternates two loops over 100,000 points with seed 548. After ten warm-up passes, compare the next twenty passes and inspect both counts. On macOS arm64 with Temurin 25 the run took 9.81 ms for rounding to mm and integer comparison and 2.51 ms for direct squared distances. Each counted 25,447 hits per pass. Use the direct comparison to avoid rounding near cutoffs. The times exclude line checks, rendering and networking.

For a new loose item add optical dimensions in Perception.ITEMS. Check three distances and block its sight line after a baseline. Inspect the decoded stream and the state reconstructed by Updates. Never use public aliases in ownership transactions. The shield race approaches the item south of the rocks before reading the interaction ID.

P42. Run KnowledgeTest with a crossing at 64 / 15. Replace it with water while observing from the village. Export changes before saved(), recreate Knowledge and check the remembered bit and the original crossing. Move to the bank and expect water. Use CameraCheck to inspect a remote response. At 4095 / 4095 a new character must receive 9216 placeholders even after requesting a new baseline.

Always use clean package when moving resources between modules. Stale target directories may otherwise keep the old files. Run python3 scripts/check-client-content.py after building. It checks every application JAR for the three names, exact payload copies and the reference generator, plus the resource names outside archives. Inspect newly added resources and generators separately. Only the server package should contain the three JSON files.

P44. Compare the first 80 steps of TravelTest.unknown in open terrain and behind a hidden wall. The two actors, destinations and personal responses must agree. Keep the two worlds identical except for column 60. In forgottenCrossing load a recorded page after closing the bridge. Only the observer at the river can replace its remembered surface.

P45. DatabaseIT.oldCrossing writes observations of a four-row crossing to a disposable H2 database. The regular reference server starts with the three-row crossing. At 24.5 / 15.5 verify remembered wood at 64 / 13 even after reconnect. From 61.5 / 15.5 verify current water and inspect the saved page after logout. No editor or special runtime switch is needed.

## Wizard commands
<!-- doc: id=wizard.implementation kind=implementation audience=developer -->
<!-- relates: JADV-59 JADV-60 -->

Use AccountConnection.wizard with Wizard.data. Send action enable to obtain level, width and height. For inspect start at offset 0 and advance by the number of returned rows until total. Up to 256 rows carry kind, key, label, x, y and seconds. A negative duration means no running timer. For region supply integral x and y as the lower corner. Read width × height cells in increasing y order with a maximum edge of 256. Send disable on close. Reject error replies and clear caches before reconnecting.

Run python3 scripts/check-accounts.py --frontier --wizard with the local browser setup. Keep the packaged app and test classes fixed until the driver exits. Verify the grant and revocation on the same connection. Never pass a region response to Field or Explorer.

Use action teleport for a player, relocate for the dragon or moveItem for a loose piece. Send its key with finite x and y. To create a piece send createItem with type, x and y. changeItem needs key and type. removeItem takes the piece key, refill the vacant site key. Check the returned key before refreshing the overview. DatabaseIT.interventions uses an invalid account reference at the audit step to verify rollback of the earlier stock update.

P49. With local PostgreSQL and the test browser available, run scripts/check-database and scripts/check-database --frontier separately. The second command includes live wizard grant and revocation. Check all seven audit rows in DatabaseIT.interventions. Verify the account identifier, time and operation after reconstructing the session.

## Editor and terrain
<!-- doc: id=live-terrain.implementation kind=implementation audience=developer -->
<!-- relates: JADV-61 JADV-62 JADV-63 JADV-64 -->

P50. Run GroundDraftTest together with PartDraftTest and WorldDraftTest, then scripts/check-editor. Use local part coordinates for repeated placements. A draft never writes to the live raster or the file. Only a separate apply step may publish it.

P51. For wizard action editScope request target PART, MAP, LEVEL or INSTANCE. Read width, height, uses and version. A region accepts the same target. Send editCheck or editApply with target, base, description of 1–160 characters, restore set to zero and cells containing x, y and a single value each. To reverse a version send its number as restore with an empty list. Use editHistory with version for before and value, author UUID and UTC milliseconds. A collision or stale field rejects the whole batch. EditorTest.bridge checks both banks and the personal window. The western opening at 25 / 8 keeps the existing greatsword site valid. The wall at 24 / 9 screens it from the arrival road.

P52. MapTools uses packed instead of cells on requests. Each field consists of two zero-based nonnegative 16-bit coordinates followed by a UTF-16 code unit, big-endian. Encode the sequence in Base64. EditorTest.bounded checks 256 fields against the 4096-byte request limit. History returns structured comparisons. Discard out-of-date replies when switching targets. Run the P48 driver for the full interaction.

P53. EditorTest.crossingAfterRestart replaces all twelve fields after moving the visitor off the crossing. Inspect the personal patch from the same account after rebuilding the authority. GroundDraftTest.newRun freezes the level definition with Editions.newInstance. This API prepares independent terrain. The account server still hosts one persistent instance per database.

P54. Send define only as an active wizard. Fields are id matching [a-z][a-z0-9_-]{0,31}, name up to 64 and description up to 256 characters, colour as #RRGGBB, texture as an empty string or approved digest, boolean walkable, speed, light and height as integers per A-34. The server assigns symbol and version. Request palette from offset 0 in pages of 64. Use the symbol only in that realm. SurfaceTest compares two 20-step runs at a base speed of four metres per second.

P55. Send upload in 2048-byte fragments with offset and Base64 bytes. Start at offset zero. Finish with digest, origin of 5–240 characters and rights equal to own-game-transfer-cache. On interruption restart the transfer. Request resource using symbol and action definition or image. Keep the 4096-byte request limit. Validate filenames by digest only. Use TextureCacheTest and DatabaseIT.textures on disposable profiles.

P56. Run python3 scripts/check-accounts.py --frontier --wizard. AccountCheck.surfaces creates its own 48 × 48 pattern in the disposable profile. Check the tagged PNG digest and file content, assigned version, personal patch and restored road. The standard test never uses files from the real home directory.

P57. The wizard scenario continues after reversal by adding a second version without an image. Apply versions 1 and 2 at 83 / 15 and 84 / 15. After browser revocation use an ordinary session, including a new profile after restart. Each profile must contain only one material image.

## Operational tests
<!-- doc: id=service.implementation kind=implementation audience=developer -->
<!-- relates: JADV-43 JADV-65 JADV-66 JADV-67 JADV-68 JADV-69 JADV-50 -->

P58. Run AccountWebTest and python3 scripts/check-accounts.py --stop with packaged client and server. The test uses a disposable H2 directory. Keep POST /admin/stop behind the form token, fresh administrator check and confirm=stop. Never log the body.

P59. After packaging on macOS, run python3 -B scripts/check-accounts.py --load. Use the same JDK and leave the visible window open. The driver seeds a fresh H2 database and takes six offline copies. Only test deployment copies receive 999 stationary guards. The baseline substitutes two exhaustive candidate lookups. Each variant keeps the same sight rules and opacity masks. Setup and five seconds of stationary warmup precede each fifteen-second window. Measure active render callbacks in one-second buckets, excluding empty scenes. Payload rates are differences of server counters divided by player count and nominal duration. They include wizard traffic. Latency uses ordinary frame and command replies at the protocol clients.

P60. After packaging, run python3 -B scripts/check-accounts.py --recovery for H2 and scripts/check-database --recovery for PostgreSQL 17 with the matching dump and restore tools on PATH. The runner kills only its own disposable game server. Keep the second copy offline until the original 60-second deadline expires. Inspect killed, stopped, restored and refilled assertions separately.

P61. Use the same revision for the [load series](../scripts/load_series.py), [recovery driver](../scripts/recovery_check.py) and [account scenarios](../scripts/check-accounts.py). Compare server counters at the beginning and end of each run. Include the separate PostgreSQL result when reporting Maven skips. Keep the two-display check and redistribution review independent.

P62. Run scripts/check-database. DatabaseIT invokes [PoolProbe](../server/src/test/java/org/jadv/server/PoolProbe.java) on both drivers. Compare the database session IDs, rollback, restored isolation, a full two-slot pool and reopening. The direct and pooled timings use the same SELECT 1 and 80 commits after eight warmups. H2 stays open for both. Vary only the pool size for capacity checks. Keep migration and offline access separate.

P63. Run LoginTest with the server tests. After packaging on macOS, run `python3 -B scripts/check-accounts.py --logins` for H2 and `scripts/check-database --logins` for a disposable PostgreSQL cluster. [LoginProbe](../server/src/test/java/org/jadv/server/LoginProbe.java) prepares twelve sockets and twelve independent HTTP forms before releasing all requests together. A second account polls game frames with 50 ms between responses and the next request. Compare the longest round trip, ticks observed and total time through the last poll. Use the same hardware, pool size of two and password cost. These measurements include client scheduling and polling delay. Keep the two store runs separate.

P64. After packaging, run `python3 -B scripts/check-accounts.py --login-errors`. A temporary profile tries a malformed address, a port above 65535 and a reserved loopback port without a listener. AccountCheck evaluates the enabled form and expected state together. A rejection during sign-in must end the wait with a fixed category. Check credentials, remembered addresses and takeover separately with P19 and P20.

P65. On macOS after packaging run `python3 -B scripts/check-accounts.py --group-failure`. A single client opens the 3D world and waits for a deliberately absent peer. The child must fail on group size, stop JavaFX, then exit with status 1. The script must succeed. It rejects a native report, a different failure or a missing shutdown marker. Compare P34 with both clients. AccountCheck, PlayCheck, PeerCheck and EditorCheck use the same error shutdown path. Exercise ordinary closure with scripts/check-play and scripts/check-editor.

## Independent verification
<!-- doc: id=verification.implementation kind=implementation audience=developer -->
<!-- relates: JADV-44 JADV-65 JADV-132 JADV-133 -->

Build a reviewed source snapshot without developer caches. On an Apple Silicon Mac, select the required Temurin with `bash scripts/install-temurin`, source `.mvn/temurin.sh` and run `./mvnw -B -ntp -Dquarkus.analytics.disabled=true clean verify`. Check the image with `python3 scripts/check-macos.py` and `bash scripts/check-no-brew`. Use a fresh profile and synthetic accounts. On Linux with JDK 25 run `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am clean verify`. Run `bash scripts/check-database` separately on the development Mac for disposable PostgreSQL. Record skipped tests, tool versions and the tested revision. A second physical display needs a separate check. Verify that both role-playing fixture edits match exactly once. Check role changes by reloading the saved account. Use bounded task groups, request deadlines and a confirmed child exit before removing temporary databases.

---

[Guide index](README.md) · [![UK](images/uk.png) English](DEVELOPMENT.md) · [![DE](images/de.png) Deutsch](DEVELOPMENT_de.md)
