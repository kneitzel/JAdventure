[English](ARCHITECTURE.md) · [Deutsch](ARCHITECTURE_de.md) · [Guide index](README.md)

# Architecture

## Modules and data flow

The [`protocol`](../protocol/pom.xml) module owns the schema and generates Java
types under `de.jadventure.facade.game.client.protocol`. The
[`server`](../server/pom.xml) and [`client`](../client/pom.xml) consume the compiled protocol jar.
Transport messages belong to the application boundary.
The default HTTP listener returns 404 for requests to game routes.
The opt-in local Find Meadow connects the desktop client through the generated
contract to a worker using the existing shared zone, visit and possession services.
[JADV-224](SPECIFICATION.md#v2-server-foundation)
[JADV-206](SPECIFICATION.md#v2-server-foundation)

The desktop preview opens a local jMonkeyEngine process. A generated
protocol update supplies the camera's position and world bounds. The
procedural scene draws through jME, while the SDL event route translates
local controls into camera actions. The preview uses no live session
and does not share server domain objects.
[JADV-218](SPECIFICATION.md#v2-server-foundation)

The bootstrap connects the persistence port to the configured attribute store. Domain objects create attribute maps. On load the ID selects the file and the class name in the map selects the attribute constructor. Snapshots in the configured directory are trusted local inputs.
An in-memory copy takes the attribute map from the source object and reuses the same constructor resolution for the root and its embedded objects.
[JADV-209 and JADV-210](SPECIFICATION.md#v2-server-foundation) · [Implementation](DEVELOPMENT.md)

Quarkus uses constructor injection for `WorldMaps`, the
[object manager](../server/src/main/java/de/jadventure/application/world/ObjectManagement.java)
and `Persistence`. Each is a singleton. The store producer selects the file or database profile and supplies its checked settings. The listener starts
independently. Quarkus can omit the world services from builds that have
no CDI consumer for them.

The manager serializes directory changes and
restoration. It exposes a shared handle only after restoration succeeds.
Unloading clears that handle before removing its directory addresses.
[JADV-212](SPECIFICATION.md#v2-server-foundation)

The `model.world` package contains only the generic attribute infrastructure.
Port gameplay from V1 into `business` classes, with a `GameObject` subclass
and a generated restoration binding for every stored concrete type.
[Map](../server/src/main/java/de/jadventure/business/world/area/Map.java),
Zone and Instance use this same storage path.
[WorldMaps](../server/src/main/java/de/jadventure/application/world/WorldMaps.java)
opens areas through the object manager. When restoring a saved area,
the constructor resolves its map ID through `Attributes.reference` before
applying the saved gate state. Map files are changed offline and the
restarted server uses the one current definition per ID.
[JADV-213](SPECIFICATION.md#v2-server-foundation)

An [NPC template](../server/src/main/java/de/jadventure/business/world/npc/NpcTemplate.java)
is a separately stored game object. An area creates and owns its
[NPCs](../server/src/main/java/de/jadventure/business/world/npc/Npc.java).
The area snapshot embeds each NPC's identity, template ID and current
state. The template supplies initial values when creating an NPC.
[JADV-214](SPECIFICATION.md#v2-server-foundation)

A map definition holds NPC placements with a key, starting cell and
template ID. WorldMaps resolves templates through the object manager
when opening a new area. The snapshot also saves the placement key
and current cell of placed NPCs. Restoring an area uses its saved
NPC list and checks placement keys and saved cells against the current map.
[JADV-215](SPECIFICATION.md#v2-server-foundation)

The injected [PlayerVisits](../server/src/main/java/de/jadventure/application/world/PlayerVisits.java)
service owns admission and membership. Admission resolves the typed area
address, validates the requested cell against the current map and gate
state, records the location on the player, and replaces the previous visit
for that player ID. The service guards its registry while admitting or
removing a player. The object manager's shared area handle invalidates
visits when the area unloads. A newly resolved handle starts a new visit.

The player snapshot carries the optional area address and coordinates.
Loading it constructs a player with that value. Restoring a visit is a
separate server operation. It can reopen the shared zone by map ID or
reload an instance by its own ID if its snapshot is available. Participant
lists and visit tokens are runtime data scoped to one server.
[JADV-216](SPECIFICATION.md#v2-server-foundation)

NPC behavior code lives behind the
[`NpcBehavior`](../server/src/main/java/de/jadventure/business/world/npc/behavior/NpcBehavior.java)
interface. The server registers compiled implementations by typed IDs in
[`NpcBehaviorRegistry`](../server/src/main/java/de/jadventure/business/world/npc/behavior/NpcBehaviorRegistry.java).
The template can supply a reference with parameters. A new NPC captures
that reference and initializes its own progress. Its `Attributes`
constructor validates the saved reference, parameters and state against
the registered contract. The observed gate state reaches the behavior
only through an explicit call with the registry supplied by server code. A snapshot holds data and
uses the same object persistence path as other NPC state.
[JADV-217](SPECIFICATION.md#v2-server-foundation)

The visit service owns at most one movement order per visit. An area
monitor protects routing, gate state and NPC occupancy. The shared visit
registry briefly protects token validation, player occupancy and location
publication. Operations take the area monitor before the registry. Occupied cells come from other living active players
with the same area ID and the cells of living grounded NPCs in that area.
Entry and restoration can share a cell with an existing participant. [Grid routing](../server/src/main/java/de/jadventure/business/world/player/GridMovement.java)
uses domain coordinates. Each confirmed position becomes a `PlayerLocation`
saved through the player's attributes. Route and timing are runtime data.
[JADV-219](SPECIFICATION.md#v2-server-foundation)

When loading a managed area, persistence resolves the map ID through the
object manager. New and restored areas of the same map share immutable
[terrain](../server/src/main/java/de/jadventure/business/world/area/Terrain.java).
Map resolution and new area publication take the same directory monitor.
An unloaded map handle stays cleared. A later map lookup reuses the
definition while an active area still uses it. The area snapshot holds
its map ID and runtime state. A terrain lookup reads local data from the
map definition.

The object manager releases its directory monitor before waiting for
the area to unload. Under the area monitor it rechecks the directory
entry before clearing the handle. Movement takes neither the object
directory monitor nor a storage read. A new admission can replace an
earlier visit while it searches for a route. The service revalidates the
token before publishing a route and before confirming each step.
[JADV-220](SPECIFICATION.md#v2-server-foundation)

New areas open item templates by ID and create their own find sites.
Each [site](../server/src/main/java/de/jadventure/business/world/area/FindSite.java)
holds an [item piece](../server/src/main/java/de/jadventure/business/world/item/ItemPiece.java)
or an absolute refill deadline and reserved UUID. The area restores site
configuration from the current map. It detaches the exact piece under
its monitor and returns it to server code for any subsequent ownership
operation. The
[refill service](../server/src/main/java/de/jadventure/application/world/WorldMaps.java)
resolves due templates before locking the area for publication. It checks
the area's original managed handle before publishing replacements.
[JADV-221](SPECIFICATION.md#v2-server-foundation)

The [offline authoring tool](../server/src/main/java/de/jadventure/application/world/authoring/WorldFolderCli.java)
keeps authoring identities and provenance in a manifest alongside ordinary
V2 attribute documents. It resolves template inheritance to effective
attributes and starts a test instance through the same persistence and
world services as the server. Its isolated store has no bundled fallback.
Package mutations prepare a complete directory beside their destination
and publish it by one atomic move. They never alter live world data.
[JADV-223](SPECIFICATION.md#v2-server-foundation)

The [possession service](../server/src/main/java/de/jadventure/application/world/PossessionService.java)
locks the current visit token and then its area. Admission and departure
for the same player wait for that token. The visit registry briefly
verifies the identity. The following I/O holds neither the shared
visit registry nor the object directory. Independent areas can move
players while this booking writes.

The service creates a detached area snapshot using the current map and
a full player snapshot containing ownership and the receipt. The
[JSON store](../server/src/main/java/de/jadventure/data/world/JsonAttributeStore.java)
atomically replaces `.possessions.json` on the same local filesystem.
The store checks `snapshotVersion` when writing. Loads prefer the
committed image for enrolled addresses, and older individual files remain
readable. An ordinary save of an enrolled address updates the same image
and rejects a stale version. Adopting a saved ownership version first
checks the concrete player class and matching base attributes, including
the original inventory and its order. Location, combat resources and possession
fields are outside this comparison. The player name is lowercased with
`Locale.ROOT` just as it is for the storage key. The booking keeps the
saved display name. The visible revision in `possessions` increases
on a successful ownership change. Receipt-only decisions advance the
snapshot version and keep the current ownership revision.
[JADV-222](SPECIFICATION.md#v2-server-foundation)

The injectable [CombatService](../server/src/main/java/de/jadventure/application/world/CombatService.java) binds server-side actions to typed
keys from [CombatActions](../server/src/main/java/de/jadventure/business/world/combat/CombatActions.java), the confirmed weapon or shield UUID and
the target identity in the active area. NPC targets use their placed actor's
saved UUID. Player targets and pending actions bind the exact current visit.
The effect line checks every touched cell and gate and applies the protection
segment to harmful actions.

A combat step holds the area and then the visit registry to keep movement,
validation, release decisions and publication together in memory. It acquires
no visit monitor and performs no file or directory operation. Equipment
bookings retain the visit, area and short registry lock order. Each combat
step publishes the aggregated effects per target. [CombatVitals](../server/src/main/java/de/jadventure/business/world/combat/CombatVitals.java)
and NPC health use existing attribute constructors and the normal snapshot
path. The player writes position and combat resources from one immutable
publication. Revival replaces that value at the checked start. The server
uses the authoritative player from the current visit for ordinary saves.
The file adapter applies the existing possession version check to a detached
player snapshot, with no separate version for a combat-only save. Active
phases and their clocks belong to the server process. [JADV-225](SPECIFICATION.md#v2-server-foundation)

[Area](../server/src/main/java/de/jadventure/business/world/area/Area.java) owns placed NPCs of a zone or instance and checks terrain,
gates and confirmed occupancy. [NpcHabitat](../server/src/main/java/de/jadventure/business/world/area/NpcHabitat.java) defines patrol and
replacement around each authored home in the current map. Each actor saves
its level, position and movement phase in attributes. A blocked activation is saved
as a waiting NPC with its same UUID and no ground occupancy. The [registry](../server/src/main/java/de/jadventure/business/world/npc/behavior/NpcBehaviorRegistry.java)
resolves typed behavior keys and parameters to registered rules that choose
an intent from confirmed observations. The [encounter service](../server/src/main/java/de/jadventure/application/world/NpcEncounters.java)
then checks traversal, target selection and protection in the live area.
An authored [hunt profile](../server/src/main/java/de/jadventure/business/world/npc/behavior/NpcHuntProfile.java)
uses the checked shares of the placed NPC's level. Each saved NPC owns its
current rest or return-regeneration deadline as `huntTiming`. The snapshot
loads that absolute deadline with the captured behavior reference and stats.

[CombatService](../server/src/main/java/de/jadventure/application/world/CombatService.java) settles player effects before the NPC phase. The
immutable area-step response records effective contributions and living-to-dead
transitions. Downstream consumers can process the report after releasing the
area and visit registry monitors. Area advancement resolves required templates
before those locks. `NpcRespawnWait` stores fixed-clock deadlines and reserved
successor IDs. Hunting respawn waits, threat and opponent bindings belong to the
exact loaded simulation. [JADV-228](SPECIFICATION.md#v2-server-foundation)

## Account, connection and game visit

The browser route and generated WebSocket use the same account service and order changes on one worker. Password checks run in a bounded pool. The account register stores the character UUID independently of the login and display name. A visit opens the player snapshot at `player/hero-<UUID>`. Confirmed receipts remain in the existing possession service. Takeover or resumption invalidates the previous connection’s command and delivery authority. The new connection receives its own generation and uses the current character visit. Browser sign-in, takeover offers and resume credentials live in the running server process.
The account worker separates game authority from pending cleanup. The old socket loses its release before the final save. Combat checks the last confirmed attack or effect on the exact visit. The local store confirms the roster, deletion receipt and retirement markers in the same `.possessions.json` image.

[JADV-226](SPECIFICATION.md#v2-server-foundation) · [P255](ACCEPTANCE.md#p255-check-character-deletion-and-session-cleanup)

## Personal observation

The authorized visit connects the confirmed position to one recipient's
release. The client draws terrain, figures and ground objects from that
release. Exploration uses its own attribute snapshot per character and
area. A projection includes neither another player's exploration nor
the persistent identities of hidden objects.
[JADV-227](SPECIFICATION.md#v2-server-foundation)

## Transitions and visit replacement

`TravelService` owns the personal travel history. `PlayerVisits` checks source and target areas under their monitors in zone address order. The shared combat and visit model resolves due source steps before departure. Movement and travel in the local account profile use the same relative monotonic clock in 50 ms steps. The global visit registry is available while storage writes. One batch stores the player version with its target location and the matching travel journal version. The server and connection publish a new visit authorization after that write. If readback cannot prove the result after a lost acknowledgment, the server fences the old visit without saving the source. A repeated order reads its original receipt.
[JADV-230](SPECIFICATION.md#v2-server-foundation)

## Trade transactions

The trade authority binds a visit to a registered merchant or the
exact visit of a second character. Wallet, stock, receipt, proposal
binding and possession are distinct attribute roots. Confirmation
commits all affected snapshots atomically before live holdings are
published. The binding resolves the original order after an interrupted
response. Recovery refreshes each current admission independently.
[JADV-231](SPECIFICATION.md#v2-server-foundation)

### Shared sources and workshop payments

A [gathering site](../server/src/main/java/de/jadventure/business/world/craft/GatheringSite.java)
is an offline definition. The source's remaining units belong to its own
versioned attributes. [CraftService](../server/src/main/java/de/jadventure/application/world/CraftService.java)
checks the current visit and serializes contact work under its area
authority. The persistence batch commits the remainder, exact wear,
material, capped training and receipt together. Its version checks
reject a stale shared decision.

The private [CraftBook](../server/src/main/java/de/jadventure/business/world/craft/CraftBook.java)
binds a forge series to its first valid preparation. It advances the
ordinal only on payment. Receipt lookup uses the original order UUID
and can reconcile live inventory after a lost reply. Legacy standalone
orders use the same path with no series coordinates.
[P267](ACCEPTANCE.md#p267-check-shared-gathering-and-forge-series)

## Native account desktop

The native account flow and the personal-view worker borrow the same
account link in turn. The server owns visits, roster choices, activated
actors, motion and possessions. A generated personal release supplies the
observations to [FigureModel](../client/src/main/java/de/jadventure/client/view/FigureModel.java).
Model selection and the local gesture are presentation operations.
The [appearance projection](../server/src/main/java/de/jadventure/application/world/EquipmentAppearance.java)
maps exact saved pieces to approved visual forms and base grades. The owner
receives the original equipment UUIDs. Other identified players receive
the same shapes and slots without private IDs. Floor appearances retain
their visit-scoped pickup handles. The renderer composes material, shape,
class and pose from the release. The ordinary item snapshot keeps the
piece's established identity and attributes.
The server projects the actor phase with its area-step start and elapsed
time along with the confirmed position and heading. A later subscriber
receives the current phase of the same actor. A species grant can display
dragon motion. An outline carries only its permitted representation.
The desktop keeps the playback timeline with the observation and can
replace its geometry during playback. An authorization-tier change can
replace the observation key. The new grant then supplies its own phase
and elapsed time. Losing the grant drops that
timeline and any selection or warning bound to it. A confirmed bite
takes precedence over harmless standfire when combat releases the bite.
The player camera and docked map consume the current personal release.
Camera navigation changes the viewport locally. The server continues to
confirm the figure's route and newly observed terrain. An overlapping
selection contains only current released references. The client offers
an explicit action against the chosen reference, which the server checks
against the exact visit and current visibility. The
[desktop preferences](../client/src/main/java/de/jadventure/client/DesktopPreferences.java)
hold loopback endpoints and tool arrangements keyed by server and
character UUID, independently from account and world snapshots.
[JADV-232](SPECIFICATION.md#v2-server-foundation)

## Groups and private delivery

The social service binds each participant to a current character visit and orders admission, roles and seat reservations. Combat callers can capture the immutable mapping from active players to groups before simulation. A visit transfer keeps the group seat and renews authority for positions, following and live messages. Group hints and chat use their own account protocol reply. Personal terrain memory continues to come from the personal view service. Private name mutes use an attribute snapshot at `ignore/<character-id>`.

The [desktop visit](../client/src/main/java/de/jadventure/client/AccountDesktopView.java)
uses its existing account worker for social refreshes and explicit actions.
The response carries the current member and offer lists and the newly
delivered messages of the exact authorized visit. The client replaces
the group projection, appends the messages to a bounded in-memory log
and binds each offer action to the confirmed UUID. A failed refresh
removes the group projection and pending action authority. The ending
visit discards the conversation and draft. A new desktop visit starts
from a fresh social response.

[JADV-234](SPECIFICATION.md#v2-server-foundation)

## Personal quest bookings

[QuestService](../server/src/main/java/de/jadventure/application/world/QuestService.java)
checks the personal observation, exact visit and active area before taking
the shared [RewardService](../server/src/main/java/de/jadventure/application/world/RewardService.java)
booking monitor. An NPC contact includes the reference and the current
movement generation. Acceptance and turn-in recheck that contact in the
same lock order. Journal abandonment binds the exact visit and run.

The combat simulation records the time of the original event. The victory
batch writes the area, loot receipt and affected private books together.
The turn-in batch writes the personal book with its receipt and faction
standing and the shared RewardBook with the additional experience. Older
encounter receipts without event time remain readable for loot. They
cannot prove an objective accepted later.

`Play.quest` uses field 37. The private `JOURNAL` response carries
`QuestGuide` through field 29. Supplier references belong to the last
personal view. After reconnecting, the client obtains new references from
its current observation.

The [desktop quest controller](../client/src/main/java/de/jadventure/client/DesktopQuestState.java)
keeps quest requests on the ordered account worker. The reply must
match the exact visit and release. A journal read supplies the confirmed
task rows, faction page, guide cells and supplier references. Map markers
intersect released exact cells with the current personal window. World
rings intersect supplier references with the currently identified living
NPCs. A lost view or failed read invalidates the affected desktop
controls. Receipt lookup uses the original order without a live contact.

[P244](ACCEPTANCE.md#p244-check-personal-quests)

## Carrying and private storage

Inventory, equipped containers and their contents, private storage,
named sets and order history are one immutable
[Possessions](../server/src/main/java/de/jadventure/business/world/player/Possessions.java)
snapshot. Named sets reference existing pieces by UUID. The stateless
[carrying policy](../server/src/main/java/de/jadventure/business/world/player/CarryingRules.java)
evaluates the confirmed inventory, and each movement step uses its
current result. The authenticated inventory projection releases
private storage only at an authorized contact. A voluntary drop moves
the exact same piece to a staged area snapshot with saved deadlines.
Expiry publishes an area change only after the versioned store commit.
The desktop consumes confirmed carrying and combat views from its
account visit. It submits one exact piece and revision for each
carrying change and binds loss confirmation to that same proposal.
Equipment shortcuts use local character preferences and resolve
against the current private carried pieces.
[JADV-244](SPECIFICATION.md#v2-server-foundation)

## Private runs and atomic stages

[RunService](../server/src/main/java/de/jadventure/application/world/RunService.java)
considers the personal binding before confirmed group membership.
[PlayerVisits](../server/src/main/java/de/jadventure/application/world/PlayerVisits.java)
holds the original visit and two areas in the same order used for public
travel. One transaction writes the new position, original receipt and
seat binding. The first entry also writes the instance snapshot. Group
and observation authority change only after confirmation. The authorized
return uses the character’s last confirmed entrance position.

The private-booking lock follows the area and reward locks.
[RewardService](../server/src/main/java/de/jadventure/application/world/RewardService.java)
uses the original NPC placement to write the area, confirmed stage and
original loot claims in the same batch. The stable placement key also
survives a changed display name. A legacy reset replaces only the boss
body. A personal door changes
sight and movement only for its owner. Consuming a key atomically writes
the inventory change and the opening. When both the write acknowledgment
and confirmation read fail, the whole old area handle and its attached
views are withdrawn. A fresh admission reloads the durable state for all
participants. An unsuccessful private restoration releases its provisional
seat before the public fallback takes over.

[P241](ACCEPTANCE.md#p241-check-private-runs)

### Authored boss encounters

[BossEncounters](../server/src/main/java/de/jadventure/application/world/BossEncounters.java)
stages the exact attempt and instance under the private booking lock. The
instance stores changed gates and summoned NPCs. The run stores captured
access and reset rules, original bodies and absolute deadlines as attributes.
A proven rejected first booking retains the original hit time on the same
load for the next private phase.
[CombatService](../server/src/main/java/de/jadventure/application/world/CombatService.java)
invalidates pending effects for each reset body after confirmed publication.
A recreated body gets a fresh UUID. An independent authored NPC retains
its fight. If an ambiguous write cannot be read back, the exact old area
handle and its visits lose authority. [RunLedger](../server/src/main/java/de/jadventure/application/world/RunLedger.java)
uses the original attempt to restore its gate and distribute at most its
captured encounter experience budget in the atomic victory.

[P278](ACCEPTANCE.md#p278-check-boss-encounters)

### Authoring and isolated play

The [world editor](../server/src/main/java/de/jadventure/application/world/authoring/WorldEditor.java)
keeps up to 16 previous checked states. A draft advances only when the
shared world catalog accepts its attributes and references. A draft can
contain `quest-catalog:world`, maps and templates. Saving uses the same
atomic folder publication as exporting. Definition edits retain their UUIDs.

The [graphical workbench](../server/src/main/java/de/jadventure/application/world/authoring/GraphicalWorldEditor.java)
renders a top-down cell grid through the JDK desktop toolkit. Its canvas
projects the checked map. [MapDraft](../server/src/main/java/de/jadventure/application/world/authoring/MapDraft.java)
converts exact cells and stock appearance keys to the existing attributes,
checks the layer locks and sends a single world edit to the same draft
history as the catalogue tools. Terrain strokes update the owning chunks
and graphical exports use the common new-directory publication path.
[P260](ACCEPTANCE.md#p260-check-the-graphical-world-editor)

The definition tree and tabs share that same history. They display the
local attribute document next to the catalogue's resolved values and
identify the definition supplying each value. Tabs use stable UUIDs
through rename and undo. Before export, the graphical workbench
compares the original source and the imports contributing to the current
revision with their checked versions. Undo and redo restore the import
versions together with the catalogue. It reports an external conflict
and keeps the local draft open.

The optional NPC allocation belongs to its template. Spawn preparation
validates every level of the placement and each actor saves the effective
values of its drawn level. Existing actors restore those saved values.
A candidate comparison uses the same equal-level reference for both editions.
Controlled rolls, time and actors belong to a separate in-memory trial.
Interactive play starts the regular server package on IPv4 loopback with
validated definitions inside a fresh temporary directory. Its account entry
uses the map and named start selected by the author.
[JADV-239](SPECIFICATION.md#v2-server-foundation) · [P247](ACCEPTANCE.md#p247-check-the-world-editor-and-isolated-play)

## Single-server attribute storage

[JdbcAttributeStore](../server/src/main/java/de/jadventure/data/world/JdbcAttributeStore.java)
implements the established Store addresses, version checks and tombstones.
One metadata row orders writes to the same world and provides a consistent
backup image. The database adapter uses the file adapter's attribute JSON
encoding and decoding.
[WorldInstallation](../server/src/main/java/de/jadventure/application/world/authoring/WorldInstallation.java)
provides validated, resolved definitions for the initial import.
The world fingerprint and its definitions are committed together.

[P250](ACCEPTANCE.md#p250-check-database-profiles-and-backups)

## Confirmed weapon phases and persistent effects

The server takes the same 50 ms step through the active areas and captures
confirmed groups before resolving a step. Movement uses that same clock.
[CombatService](../server/src/main/java/de/jadventure/application/world/CombatService.java)
owns phase scheduling, interruption and effective effects. The generated
account command uses the selected personally identified actor reference.
A known order keeps its original decision when the actor leaves sight.
Observers get their own resources and release stream.

The desktop consumes pending phases and resurrection readiness from the
confirmed owner projection. Its bounded event list distinguishes control
replies from actual releases and clears on loss of the visit grant.
The personal actor projection supplies attack guidance only with an
identified opponent. The boss marker joins a persisted active private
attempt with the exact visible boss exemplar.

Due projectile writers lock the exact shooter visits in canonical order,
then the area. The registry protects the in-memory validation and
publication sections. The shared store receives the staged player snapshots
between those sections. Bystander departure remains independent. A durable
charge embeds the exact stack and optional quiver IDs in an item receipt.

[CombatEffects](../server/src/main/java/de/jadventure/business/world/combat/CombatEffects.java)
captures independent source and deadline cursors in the player's attributes.
An ordinary character save or a confirmed journey persists the timeline with
the rest of the activity snapshot. The current phase consumes only effects due
at its own deadline. Historical healing applies before the next live damage
phase. An [NPC defense](../server/src/main/java/de/jadventure/business/world/combat/NpcDefense.java)
copies the authored starting budget to each NPC and stores its remainder with
that actor.

The clock samples confirmed membership epochs once. Each active area advances its own ordered cursor using the original wall deadline and group input. Failure to load one area leaves other areas eligible. The delayed area retries its preceding step before accepting a new attack or journey.

[JADV-245](SPECIFICATION.md#v2-server-foundation)

## Reference world and personal bookings

The zones open bundled attribute definitions and run in the shared area
simulation. `RewardEligibility` keeps effective quest witnesses and the
original loot circles independently. `RewardService` commits victory
evidence with rewards. `QuestService` confirms an authored delivery with
the exact owner’s piece from a matching victory. The atomic snapshot writes
the quest, ownership and experience together. `TownTrade` translates a
personally observed merchant reference to an internal placement.
`TradeService` still owns pricing, stock and booking.

[P245](ACCEPTANCE.md#p245-check-the-reference-worlds)

## Assigned PostgreSQL areas

[ClusterAccess](../server/src/main/java/de/jadventure/application/cluster/ClusterAccess.java)
scopes gameplay to one confirmed activation of a zone or instance. The
PostgreSQL adapter records a node, epoch and process UUID with each assignment.
Startup claims the configured assignments together and restores their authored
maps and saved state before admitting accounts. An administrative reassignment
publishes a higher epoch and revokes the old process. The SQL adapter reads the
exact authorization under the same metadata row lock as the versioned write.
Activation, writes and release of assignments use the PostgreSQL session
that holds the runtime write authority. The server checks the area on entry
and before releasing a personal view. An operator can reassign an area
at its expected revision when the previous process loses its session.

Transport leases and reconnect tickets belong to their node. The account's
stored authorization state lets each node reject earlier sessions after a
password change. Before advancing play, the server periodically compares its
leases with the shared register. A changed authorization stops the old
transport's controls and starts cleanup of its exact visit. The account
and its characters are shared.

A cross-node departure adds a versioned `GameObject` journey to the same
batch as the player location, original travel journal and wallet debit.
PostgreSQL supplies the decision time on both nodes and rechecks it in
settlement. The original source and reserved destination remain in the
journey attributes. The terminal snapshot also records the actual position
after the area checks the original cell or selects a free substitute in the
same area. A source refund commits once with that terminal snapshot and the
wallet. The same saved market and item ownership versions control a merchant
booking after reassignment.

The optional [private control listener](../server/src/main/java/de/jadventure/facade/cluster/NodeControlServer.java)
uses separate generated envelopes over mutual TLS. The checked
certificate URI supplies the stable peer name. Status reports carry an
incarnation and bounded area readiness. An acknowledgment references an
existing paid journey only. The destination checks both exact assignment
fences and PostgreSQL runtime sessions under the metadata write lock
before creating its original acknowledgment. TLS input files remain
outside the database and application messages.
[P269](ACCEPTANCE.md#p269-check-authenticated-node-control)

[ClusterRuns](../server/src/main/java/de/jadventure/application/cluster/ClusterRuns.java)
uses the same PostgreSQL assignments. An opted-in node advertises private-run
capacity only after its fixed public assignments and TLS listener are ready.
The allocator serializes proposed starts and group holds under the metadata
lock. A bounded local worker loads the saved instance through `WorldMaps`
before the reserved revision becomes active. A same-node replacement
invalidates the previous managed reference before loading the saved state.
Stage, door, binding and map
identity remain ordinary `Instance` and `RunBook` attributes. A personal
handoff commits character, travel journal, run index and consumed seat under
the original source and destination fences. The next account visit starts
on the current destination. Transport tickets remain local to each node.
[P271](ACCEPTANCE.md#p271-check-clustered-private-runs)

[JADV-243](SPECIFICATION.md#v2-server-foundation)

### Maintenance and profile transfer

[JdbcClusterMaintenance](../server/src/main/java/de/jadventure/data/world/JdbcClusterMaintenance.java)
records the maintenance cutoff against the PostgreSQL clock. Booking commits
check it under the same metadata row lock as assignment and ownership.
Merchant sales, swaps and restitution use the store’s commerce
commit boundary. Arrival, refund and receipt lookup use the existing journal and settlement
rules. Status checks sessions holding runtime locks and distinguishes pending
journeys from active and obsolete assignments.

[JdbcClusterTransfer](../server/src/main/java/de/jadventure/data/world/JdbcClusterTransfer.java)
seals the original assignment and its attribute snapshot in one transaction.
The destination validates the two distinct profile IDs, the authored world
fingerprint and the area scope before copying attributes and creating its
assignment. The destination revision exceeds both local and source revisions.
The source retirement marker rejects subsequent assignment and startup. Transfer
and maintenance records use a separate operator-controlled metadata namespace.
[P276](ACCEPTANCE.md#p276-check-cluster-maintenance-and-recovery)

## Offline publication and wizard tools

[WorldPublication](../server/src/main/java/de/jadventure/application/world/authoring/WorldPublication.java)
validates the selected edition against the live snapshot format. The
operator reconciles the base, active and prospective content offline.
Checked world files remain under the immutable archive identity. An atomically
replaced pointer selects one edition. The file adapter joins its definitions
with separate saved world state. Merchants keep committed stock and buyback
rights. The current edition supplies their location and tariffs. The server
holds the common registry file lock for the lifetime of the selected edition.

[WizardTools](../server/src/main/java/de/jadventure/application/world/WizardTools.java)
checks the active visit under the visit and area locks. The WebSocket keeps
one short-lived proposal. Confirmation checks the current role, visit,
area revision and target again. The mutation and original receipt are part
of the same atomic batch. If both the batch and its immediate confirmation
are uncertain, the server withdraws access to the stale area. The correction
export contains region cells, time buckets and counts.

The native account desktop sends generated `WizardGround` requests and
receives `WizardGroundView` on the existing authenticated connection.
The privileged scene is a separate tile view of the current area. The
projection contains terrain and unowned loose pieces with their released
attributes. A prepared operation binds the inspected area revision and
the exact selected piece to the proposal. Creation resolves an existing
template and assigns a new piece identity. Movement and template changes
retain the identity. Administrative removal shares the ground mutation
and receipt path. The current area snapshot owns the result and the
offline edition continues to supply the map definitions.
[JADV-241](SPECIFICATION.md#v2-server-foundation) · [P249](ACCEPTANCE.md#p249-check-wizard-tools-and-world-publication)

---

[English](ARCHITECTURE.md) · [Deutsch](ARCHITECTURE_de.md) · [Guide index](README.md)
