[![UK](images/uk.png) English](SPECIFICATION.md) · [![DE](images/de.png) Deutsch](SPECIFICATION_de.md) · [Guide index](README.md)

# JAdventure · Local game specification

Version `0.1-SNAPSHOT`. Robin and Mira enter the same meadow. If Robin reaches the shield first, it disappears from the ground in both views. Mira can see Robin carry it only once Robin equips it. Use the [glossary](../GLOSSARY.md), [assumptions](ASSUMPTIONS.md) and [acceptance steps](ACCEPTANCE.md) with these rules.

## Contents

1. [Architecture decisions](#architecture-decisions)
2. [Functional specification](#functional-specification)
3. [Session and travel](#session-and-travel)
4. [Gestures and dragon](#gestures-and-dragon)
5. [Equipment transitions](#equipment-transitions)
6. [Visual contract and limits](#visual-contract-and-limits)

## Architecture decisions

**SOL-3 · Repository review.** On the first review check the proposed changes since the merge base. For later reviews use the last published Sol summary on that PR. The summary must identify the reviewed commit. Treat nearby code and direct calls only as context. Findings require a change by the PR, including in sections also changed on the target branch. A missing recorded revision or a moving comparison point stops publication. This assumes only the trusted workflow publishes matching bot summaries. See [review procedures](../.github/codex/README.md) and [checks](VERIFICATION.md).

| Decision | Reason | Consequence |
| --- | --- | --- |
| Direct WebSockets | Two sessions in one process need no relay. | The hub invokes the zone directly. See [flow and boundaries](ARCHITECTURE.md). |
| Server controls 2D movement | Collision depends on footprints. | Camera, 3D joints, lighting and fire remain local. |
| Single shared save | Pickup changes two locations at once. | One exclusive writer atomically replaces the whole state. |
| Separate terrain, level and instance | Reuse a layout across scenarios and playthroughs. | Persist the resolved level in each run. Only visible scenery crosses the network. |
| Local editor mode | Reuse the authoring format and server validation. | Authors edit a world file offline. The server reads it on its next start. |
| Local part coordinates | Reusing a path must preserve its scenery and produce separate items. | Expand sites by slot when building the map. One level instance owns its items and timers. |

## Functional specification

### Shared meadow

Two players explore one instance and keep their possessions across sessions. The default world has two empty inventories, no worn items and five shared drops. Custom spawns let both players collect identical pieces. A timer replenishes just its own location. On the mill path, a hidden obstacle can force a detour on a familiar map. Each rule has a [corresponding check](VERIFICATION.md#verification-by-rule). Authors can paint reusable parts, compose maps and populate levels graphically.

| ID | Starting condition and action | Observable result |
| --- | --- | --- |
| JADV-06 | Connect Robin and Mira, then try a second Robin. | Both distinct names enter. The duplicate is refused. |
| JADV-07 | One player picks up an item and leaves. | Ground changes for both. Only the owner sees the inventory. The actor disappears on exit. |
| JADV-08 | Explore the meadow and pond. | Five reachable drops, impassable water and a camera following the local player. |
| JADV-09 | Click behind a rock and redirect en route. | The new route replaces the old one. Every segment respects obstacles. |
| JADV-10 | Switch gait during travel or while idle. | Speed and pose change without losing the destination. With no target only a preview plays. |
| JADV-11 | Observe the dragon. | Both see the same server phases of walking, running, flying and harmless fire while stationary. |
| JADV-12 | Cross another actor’s path. | Discs stay separate even during flight. A persistent blockage ends the order. |
| JADV-13 | Attack or block with different equipment. | Both see an equipment-specific gesture. Movement can resume. Nobody takes damage. |
| JADV-14 | Both players try to take one shield. | Arrival and reach decide ownership. Exactly one successful claim is possible. |
| JADV-15 | Carry, equip, unequip or repeat an item request. | Every ID occupies one location. Unequipping returns the item to its owner’s inventory. |
| JADV-16 | Equip the greatsword while holding sword and shield. | Both return to inventory together. Releasing either hand frees both. |
| JADV-17 | Reconnect or restart the server cleanly. | Ownership, equipment and safe position persist. The five default drops remain one-time finds. |
| JADV-18 | Replace one chest colour or texture and rebuild the figure. | Other parts and IDs are unchanged. Human and dragon use separate rigs. |
| JADV-19 | Compare a loose and equipped item. | The same ID resolves to the corresponding art. The save excludes 3D models. |
| JADV-20 | Use two clients without extra services. | One connection per client, direct Java calls from hub to zone. |
| JADV-25 | Take two shields of the same type and equip each in turn. | Each has its own ID and one location. The displaced one returns to inventory. |
| JADV-26 | Create, find, move and delete a loose item on the server. | Changes survive restart. Owned items and invalid locations are protected. |
| JADV-27 | Take an item from a timed spawn. | Once due, exactly one new copy appears there, including after downtime. Old commands only address the original. |
| JADV-28 | Build a map from reusable parts and select a level. | Each occurrence contributes its local terrain and obstacles. Different levels can share the same map. |
| JADV-29 | Open the same level with two save directories and reopen one. | Each run has a distinct ID, positions, loot and timers. Reopening restores its ID and progress. Incompatible definitions are refused. |
| JADV-30 | Click on or beyond an invisible solid object. | No model, label or target is sent. The server rejects blocked destinations, detours when possible and prevents pickup through the object. |
| JADV-31 | Select a part in the editor and click a map slot. | The preview and every level on this map use the selected part. Authors can start a new map and undo edits. |
| JADV-32 | Place and adjust starts, fixed objects and item sites in a level. | Coordinates and settings apply to that level. Hidden barriers remain identifiable in the editor. |
| JADV-33 | Save a world, reopen it and load it on the server. | Both use the same schema and validation. Invalid edits leave the prior file intact. |
| JADV-34 | Create a part and paint individual cells. | Grass, path, water and bridge keep their orientation in the palette, map and game. |
| JADV-35 | Place, move, edit or remove a local item or obstacle. | Each occurrence contributes translated solid scenery and independent item sites with optional refill. Blocked sites are rejected. |
| JADV-36 | Edit a used part or save it under a new ID. | The original ID updates all occurrences. A copy leaves them intact. Cancel discards local edits. Applying a part is one undoable world edit. |

A map combines rectangular parts, local scenery and named points. A level assigns starts, item sites and fixed objects to those points. Fixed objects cannot be collected. Visibility determines what clients draw. Collision independently controls travel, landing, pickup lines, spawn points and item placement. Water blocks movement, a bridge is walkable. One server runs one instance. A new directory starts a new instance. See [the level example](examples/muehlenweg.json).

## Session and travel

The server runs without a display and logs the address. Each client chooses its address and profile, shows connection errors and permits retry. On entry the client checks the protocol and catalog and receives the public map. Both clients receive positions, facing, visible equipment, actions, targets and remaining items. Only the controlling connection gets its inventory, gait and latest reply. On departure outstanding orders vanish. The other player can continue. See [protocol](ARCHITECTURE.md#connection-lifecycle).

A click replaces the current order, including a pending pickup. The camera follows the local actor, supports zoom and marks the destination. Map edges, water and obstacle circles block movement. Grass, trails, shadows and dropped items do not. Walking covers up to 2.4 units/s, running 4.8. The chosen gait persists within the session. Arrival restores idle. Invalid terrain yields “Ziel nicht erreichbar”. A moving obstruction triggers a new path or a bounded wait ending in “Weg blockiert”.

The server checks the entire segment, including diagonals. Human radius is 0.43 and dragon radius 0.76. Two people need centre distance ≥0.86 and a human and dragon ≥1.19 even in flight. Wings, gear and particles do not change this. An occupied saved point can move the rejoining actor to a nearby free position.

## Gestures and dragon

An attack uses a fist, one-handed swing or two-handed blow. A shield alone leaves the attacking fist free. Blocking prioritises shield, then blade, then arms. A gesture pauses travel for 24 ticks. A new gesture restarts that clock. A later destination replaces the old one. No hit, resource, health, threat or loot system runs. The dragon independently chooses unobstructed directions. It cycles through walk, run, fly, walk and three seconds of stationary fire. Each travel phase lasts 52–93 ticks. It never follows a player as a combat target.

## Equipment transitions

A click on a drop or label initiates both approach and claim. Within 1.6 units with a clear line through terrain the first successful claimant receives it. An already claimed item returns “Bereits aufgenommen”. Equipping requires ownership and a carried item. Unequipping requires worn status. The server commits all displaced items in one change. No automatic restoration of earlier sets, no dropping to the ground.

Each piece has a server-generated UUID. A timed site becomes vacant when pickup commits. At or after its UTC deadline the server creates one new piece, even after long downtime. A failed write leaves the offer or pending timer unchanged. The server alone can create, relocate or retire a loose piece. Moving it leaves the next spawn point unchanged. Deleting it retires the offer. Owned pieces are protected.

For full network messages the server reserves 128 sites and free drops combined, plus up to 256 owned pieces per profile including equipment. A rejected pickup leaves the piece on the ground. The following table describes default offers.

| Item · Type ID | Start (x, y) | Slots | Appearance |
| --- | --- | --- | --- |
| Brustrüstung · `chest` | 12.4, 16.7 | `chest` | Chest plate by stump |
| Beinrüstung · `legs` | 21.3, 18.6 | `legs` | Greaves near marker |
| Einhandschwert · `sword` | 14.4, 14.6 | `main` | Short blade by rocks |
| Schild · `shield` | 9.3, 10 | `off` | Shield near trees |
| Zweihandschwert · `greatsword` | 25.9, 8 | `main`, `off` | Long blade beyond pond |

| Before → action | After | Returned once |
| --- | --- | --- |
| Sword and shield → equip greatsword | Both hands occupied by one item | Sword and shield |
| Greatsword → equip shield | Main hand free | Greatsword |
| Greatsword → equip sword | Off hand free | Greatsword |
| Greatsword → unequip either slot | Both hands free | Greatsword |
| Both armour parts → remove chest plate | Base top and leg armour | Chest plate |

All instance IDs must occur exactly once across ground, both inventories and both equipment sets. Count distinct IDs, including offline owners. Replaying a completed item request returns its recorded response without applying it again. [Storage](ARCHITECTURE.md#save-format) preserves ownership and position together. Reconnecting never replays old movement.

## Visual contract and limits

Shoes, legs, chest, shoulders, arms, gloves and head can vary independently. Gloves and weapon grips differ. Chest and leg armour replace only their own parts. Each item has separate game and art definitions. A missing texture retains the base colour. Only local trusted resources are loaded. The dragon cannot wear human equipment. [Editing guide](DEVELOPMENT.md#models-and-materials) · [Planned JADV-21 to JADV-24](ARCHITECTURE.md#future-scope).

---

[Guide index](README.md) · [![UK](images/uk.png) English](SPECIFICATION.md) · [![DE](images/de.png) Deutsch](SPECIFICATION_de.md)
