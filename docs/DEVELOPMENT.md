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

## Build
<!-- doc: id=package.implementation kind=implementation audience=developer -->
<!-- relates: JADV-06 JADV-20 -->

Use the [installation instructions](OPERATIONS.md#installation) for the JDK and path checks. Import the root Maven project in the IDE with Eclipse Temurin 25.0.5.1+2 as both project and Maven JDK. The [toolchain selector](../.mvn/temurin.sh) is shared by the macOS wrapper, Finder launcher and play test. An IDE using its own Maven invocation needs the same JDK selection. Let Maven resolve the JavaFX modules. The wrapper selects Maven. Shared versions live in the parent POM. Close any clients started from this build first.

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
| [client](../client/pom.xml) · `org.jadv.client` | [Launcher](../client/src/main/java/org/jadv/client/Launcher.java) → [Adventure](../client/src/main/java/org/jadv/client/Adventure.java) for login and frame validation. [Link](../client/src/main/java/org/jadv/client/Link.java) handles WebSockets. [Controls](../client/src/main/java/org/jadv/client/Controls.java) builds buttons, portraits and inventory. [Field](../client/src/main/java/org/jadv/client/Field.java) owns the camera, picking and scene. [CSS](../client/src/main/resources/game.css) styles the overlay. |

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

**Default meadow.** [meadow.json](../protocol/src/main/resources/meadow.json) uses a continuous 36 × 26 plane with empty `rows` for procedural grass. Its pond is a circle.

```json
{"kind":"pond","x":22.7,"y":10.3,"radius":3.0}
```

| Field | Contract and coupling |
| --- | --- |
| `width`, `height` | Positive dimensions. A body of radius r must keep its centre inside [r, width−r] × [r, height−r]. Large dimensions increase navigation and texture memory. |
| `obstacles[]` | Each circle blocks motion. `pond`, `pine`, `stump` and `marker` have special renderers. `rock` and unknown kinds use the outcrop. Add decoration in [Meadow](../client/src/main/java/org/jadv/client/terrain/Meadow.java) only if it should have no collision. |
| [meadow-starts.json](../world/src/main/resources/meadow-starts.json) | Separate points for `Robin`, `Mira` and `Drache`. Keep them clear and apart. [Hatchling](../world/src/main/java/de/jadventure/world/Hatchling.java) uses wider margins on the original meadow. |

**Exercise.** In a copy change only `meadow-shield.position.x` in [spawns.json](../protocol/src/main/resources/spawns.json) from 9.3 to 10.3. Keep `y=10`. Rebuild both ends, select a [fresh world](OPERATIONS.md#fresh-world), zoom out and collect the shield. The shield should move one unit right. The tree and collision circle stay fixed. Restore 9.3 and rebuild. For a permanent incompatible layout choose a new `Game.CONTENT` and a migration or new save. Existing saves store positions, so moving a rock over a stored position can reject the save. A changed start also requires a fresh save.

A* searches eight neighbours on a 0.5 grid and simplifies bends with clear straight segments. Each step checks the swept disc, including relative movement against other bodies. A blocked player replans at six-tick intervals and stops on the seventh consecutive failure. A successful step resets the counter. Pickup checks distance ≤1.6 and a zero-width line against static obstacles. Moving bodies can block the approach but do not hide an item. The highlighted label checks distance only.

## Terrain and camera
<!-- doc: id=terrain.implementation kind=implementation audience=developer -->
<!-- relates: JADV-08 JADV-09 JADV-12 -->

World (x,y) becomes JavaFX (X,0,Z) with X=x and Z=y. Model height points toward negative JavaFX Y. A larger map y appears higher on the screen. `Field.project` and `unproject` share pitch 48°, lens factor 6 and the current zoom (0.66–1.9). Ground clicks intersect height zero. Loot labels and a projected radius around each object receive priority. Change both functions together and repeat the pond round trip in [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java).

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

For another copy, add a named entry to [spawns.json](../protocol/src/main/resources/spawns.json) or supply a [separate file](OPERATIONS.md#fresh-world). Each site needs an existing `typeId` and a free `position` with numeric x and y. Omit `respawnSeconds` for one-time loot or set 1–2147483647 whole seconds. Changes require a new save. Rebuild for bundled changes. Adding a new type also requires a catalog key, rule, model, slot and icon checks in `Hero`, `Figures` and `Controls`, and updated content version and tests.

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

---

[Guide index](README.md) · [![UK](images/uk.png) English](DEVELOPMENT.md) · [![DE](images/de.png) Deutsch](DEVELOPMENT_de.md)
