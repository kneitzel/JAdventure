[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Guide index](README.md)

# Acceptance

## P212 Check the server and contract

```sh
./mvnw -B -ntp clean package
```

The Maven reactor lists `jadventure-v2`, `protocol`, `persistence-processor`, `server` and `client`.
The build runs `protoc` in `protocol`. Check that generated sources
are under `protocol/target/generated-sources/protobuf` and that
`protocol/target/protocol-2.0.0-SNAPSHOT.jar` contains both
`account.proto` and the generated `Transport.class`. The server consumes
that artifact. The
[GeneratedContractTest](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java)
passes six checks. It covers empty versus absent `Play`, entry, movement,
an inventory precondition of zero, the possession receipt and a confirmed
actor phase with a separate gesture and a present start at step zero.
Start the local listener, confirm HTTP 404 on `/`, `/account` and `/play/Robin`
 and then stop the process.
[Operations](OPERATIONS.md) · [JADV-206](SPECIFICATION.md#v2-server-foundation)

## P215 Check the player JSON round trip

From the project root run `./mvnw -B -ntp -pl server -am -Dtest=PersistenceTest -Dsurefire.failIfNoSpecifiedTests=false test`.
Expect eleven passing [tests](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java), including the two copy checks in P216.
Saving `Pangadil` derives `player/pangadil`. Loading that address as a
`GameObject` restores a concrete player and the potion's `3/20` stack. The
inventory includes an explicitly registered subtype selected by its saved class name. A `SuperPlayer`
uses the same address rule and reloads as `SuperPlayer`. A save without an
ID rule raises `Object cannot be saved` and writes no file. An older player
snapshot with an `id` field and a standalone `item/schwert` snapshot remain
readable. The tests also check a missing ID, a mismatched assignment,
incompatible or missing classes, an invalid stack and attempted file access
without a configured directory.

Use [P220](#p220-check-constructor-injection) to check the CDI wiring.
[JADV-209](SPECIFICATION.md#v2-server-foundation) · [A-171](ASSUMPTIONS.md#implementation-choices)

## P216 Check an in-memory copy

```sh
./mvnw -B -ntp -pl server -am -Dtest=PersistenceTest -Dgroups=JADV-210 test
```

Run from the project root and expect two passing tests. The copy has the
same attribute map as the player. The player, inventory, stack and infused
potion are each newly constructed. Inventory order, stack size and
the potion's effect are retained. The test uses an unconfigured file
adapter. Copying an object whose class does not meet the public restoration
contract raises `IllegalArgumentException`.
[JADV-210](SPECIFICATION.md#v2-server-foundation)

## P217 Check the game object builders

```sh
./mvnw -B -ntp -pl server -am -Dtest=GameObjectBuilderTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Expect three passing tests. The builder creates an individual item with no
stack size, a player with an inventory, and a player subtype with its own
field. Invalid builder values fail construction. P215 and P216 still verify
the paths that use the registered restoration functions.
[JADV-211](SPECIFICATION.md#v2-server-foundation)

## P218 Check managed object references

```sh
./mvnw -B -ntp -pl server -am -Dtest=ObjectManagementTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Run from the project root and expect four passing tests. Independent IDs
share one first load. The requested and derived addresses share a handle,
which is cleared when either address is unloaded. A retained ID can reload
its snapshot. A reused source may never change the identity of a resolved
ID. Load failures and type mismatches leave no active entry for the failed
load. The checks use a temporary directory.

Use [P220](#p220-check-constructor-injection) to check the CDI wiring.
[JADV-212](SPECIFICATION.md#v2-server-foundation) · [A-172](ASSUMPTIONS.md#implementation-choices)

## P219 Check area state after a map change

```sh
./mvnw -B -ntp -pl server -am -Dtest=WorldMapsTest test
```

Run from the project root and expect four passing tests. Two zone requests
share a single area. Opening the gate in one of two instances leaves it
closed in both the second instance and the zone. Save the map and instance
as attributes. The test replaces the map file offline and starts a fresh
object manager. The restored instance retains its ID and open gate and
uses the updated gate position. Its next snapshot omits the former
`mapRevision` field. A separate test checks saved zone state.
Missing maps, unknown gates and mismatched snapshot addresses are rejected.
The bundled map is available with file storage disabled.

Use [P220](#p220-check-constructor-injection) to check the CDI wiring.
[JADV-213](SPECIFICATION.md#v2-server-foundation) · [A-173](ASSUMPTIONS.md#implementation-choices)

## P220 Check constructor injection

Start the standard package as in P212, first without persistence settings
and then with `-Djadventure.v2.persistence.directory` pointing to an empty
temporary directory. The listener must respond in both runs. The directory
must remain empty.

In a disposable copy, keep `WorldMaps` as a CDI root for the build and
inspect the generated beans with the project's JDK.

```sh
./mvnw -B -ntp clean package -Dquarkus.arc.unremovable-types=de.jadventure.application.world.WorldMaps
jar tf server/target/quarkus-app/quarkus/generated-bytecode.jar | grep -E '(WorldMaps|ObjectManagement|Persistence|PersistenceBeans).*_Bean\.class'
```

Expect class beans for the three services and a producer bean for
`fileStore`. This checks the build-time CDI graph. P215, P218 and P219
check the behavior of the individual services.

To exercise the graph at runtime, add a temporary `@Singleton` bean to
the copy. Inject `WorldMaps`, `ObjectManagement` and `Persistence` through
its constructor. In a method observing `StartupEvent`, call
`worldMaps.openZone("map:uebungsplatz")` and check that
`management.id("zone:uebungsplatz", Zone.class).get()` returns the same
zone with `nordtor` closed. Rebuild and repeat both starts. Saving the
zone with `persistence.save(zone)` must fail with `NoSuchFileException`
without a directory. With a directory, open the gate, save the zone and
check that `persistence.load("zone/uebungsplatz")` restores the open gate.
[JADV-209, JADV-212 and JADV-213](SPECIFICATION.md#v2-server-foundation) · [A-174](ASSUMPTIONS.md#implementation-choices)

## P221 Check NPC templates and instance isolation

```sh
./mvnw -B -ntp -pl server -am -Dtest=NpcSpawningTest test
```

Run from the project root and expect three passing tests. Save the bundled
template and reload it from the temporary directory. Two instances each
spawn one orc soldier, with different NPC IDs and 30 starting health.
Setting the first orc's health to 12 leaves the second at 30. A saved
instance restores its NPC with its original identity and health after a
template update. New NPCs use the updated maximum. Invalid health,
duplicate NPC IDs and the empty NPC list in an older instance snapshot
are also checked.
[JADV-214](SPECIFICATION.md#v2-server-foundation) · [A-175](ASSUMPTIONS.md#implementation-choices)

## P222 Check NPC placements

```sh
./mvnw -B -ntp -pl server -am -Dtest=NpcPlacementTest test
```

Run from the project root and expect three passing tests. They check
that two instances have one independent guard each, that restoring a
snapshot keeps its NPCs, and that older snapshots without placements
remain readable. Duplicate keys, cells outside the map, and missing
or wrongly typed templates are rejected. Moving a starting cell affects
new instances. Removing a referenced placement key prevents restoration.
[JADV-215](SPECIFICATION.md#v2-server-foundation) · [A-176](ASSUMPTIONS.md#implementation-choices)

## P223 Check player entry and restoration

```sh
./mvnw -B -ntp -pl server -am -Dtest=PlayerVisitsTest test
./mvnw -B -ntp clean package -Dquarkus.arc.unremovable-types=de.jadventure.application.world.PlayerVisits
jar tf server/target/quarkus-app/quarkus/generated-bytecode.jar | grep -E '(PlayerVisits|WorldMaps|ObjectManagement|Persistence|PersistenceBeans).*_Bean\.class'
```

Run the commands from the project root using JDK 25. Expect six passing
focused tests and generated CDI beans for the visit service and its world
dependencies. The tests use temporary snapshots and verify admission to
a zone and two separate instances, replacement and departure, restoration
after an offline map update, old snapshots, and rejection of an unloaded
unsaved instance or unusable coordinates. They also verify that reloading
an instance under the same ID leaves its earlier visit invalid.
[JADV-216](SPECIFICATION.md#v2-server-foundation) · [A-177](ASSUMPTIONS.md#implementation-choices)

## P234 Check registered NPC behavior

```sh
./mvnw -B -ntp -pl server -am -Dtest=NpcBehaviorTest test
```

Run from the project root using JDK 25. Expect five passing tests.
Two instances of the exercise map create guards that resolve the same
registered implementation. Observing the open gate advances just one
NPC's state. Saving the instance preserves the behavior ID, parameters
and state. Older snapshots still load. The tests reject unknown IDs,
other types and invalid parameters or state, then exercise a compatible
replacement implementation under the same registered ID.
[JADV-217](SPECIFICATION.md#v2-server-foundation) · [A-178](ASSUMPTIONS.md#implementation-choices)

## P224 Check server-side movement

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=PlayerMovementTest test
./mvnw -o -B -ntp clean package
```

Run from the project root using JDK 25. The offline run requires cached
Maven artifacts. Seven movement checks use temporary snapshots and explicit
monotonic times. They check the same sequence of cells around a closed gate
in two instances. Walking and running confirm one step at 500 and 250
milliseconds respectively. Redirecting, an unreachable replacement request
and stopping cancel the previous route. A gate that closes after planning
leaves the player before the gate. If two players step into the same cell
at once, one succeeds while the player in another instance can reach the
same coordinate. The north gate guard blocks its cell in the instances
where it is present, even when placed after routing. Stale visit tokens fail.
After restoration a new visit starts at the confirmed cell. A pending
route ends on server restart. A separate test checks the search limit
and a successful nearby route after reaching it.

This setup covers small server grids. Client controls, terrain collision
and NPC movement are outside the scope of the check.
[JADV-219](SPECIFICATION.md#v2-server-foundation) · [A-180](ASSUMPTIONS.md#implementation-choices)

## P226 Check ground pieces and refill

Run from the project root using JDK 25.

```sh
./mvnw -B -ntp -pl server -am -Dtest=GroundItemsTest -Dgroups=JADV-221 test
```

Expect seven passing tests. Open the Find Meadow as a shared zone and two
independent instances and compare their piece IDs. The test removes the
same piece concurrently, saves a site while it is waiting, and checks
one replacement at the deadline. Restarting again from that same saved
waiting state gives the same replacement ID. The tests also read older
snapshots, check an offline placement edit, and reject incompatible
placements, duplicate piece IDs and stacked shields. A cleared area handle cannot remove a restored piece. A blocked terrain cell rejects the placement. Each run uses a
temporary snapshot directory and a fixed clock input.
[JADV-221](SPECIFICATION.md#v2-server-foundation) · [A-182](ASSUMPTIONS.md#implementation-choices)

## P229 Check the V1 desktop preview

Run in a logged-in macOS arm64 desktop session with JDK 25.

```sh
./mvnw -B -ntp -pl client -am clean package
scripts/client-preview --check
```

Expect two headless tests and a `CLIENT_WINDOW_OK` line with `zoom=110`
from the window. The tests verify generated actor and terrain values,
camera bounds and projection. The window check verifies the package and
opens the jME scene. A right-button drag queued at startup must move the
camera before the first frame update. A later SDL wheel event must narrow the camera frustum before
the probe closes the window. All run files are temporary.
For interactive controls run `scripts/client-preview` and follow the
[desktop operation](OPERATIONS.md#open-the-desktop-preview).
[JADV-218](SPECIFICATION.md#v2-server-foundation) · [A-179](ASSUMPTIONS.md#implementation-choices)

## P225 Check terrain and area isolation

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=TerrainAreasTest test
./mvnw -o -B -ntp clean package
```

Run from the project root using JDK 25. The offline run requires cached
Maven artifacts. Seven cases use temporary snapshots and controlled step
times. The test map measures 35×34 cells. It contains one full and three
partial chunks. One player enters at `start` and other players use named
entries. The original visit remains active across both chunk boundaries.
Blocked and missing cells, targets outside the map and malformed chunk
data are rejected. Older map attributes remain readable. The protection
check permits a harmful action wholly outside the settlement and rejects
inside endpoints, crossings in both directions and touching a corner.

Two instances share the same immutable edge chunk after the first is
restored and retain separate gate state. A newly opened instance uses the
same chunk after the map handle has been unloaded. The old handle stays
cleared. The concurrency check blocks a real movement request on instance A and in the meantime confirms a move
in instance B. A waiting step from the earlier visit fails after
replacement. An old unload request does not evict an area reloaded in
the meantime.

P225 covers server terrain and protection lookups. Combat execution, NPC
pursuit, network transfer and client rendering of terrain are beyond this
check.
[JADV-220](SPECIFICATION.md#v2-server-foundation) · [A-181](ASSUMPTIONS.md#implementation-choices)

## P227 Check possession booking

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=PossessionServiceTest test
./mvnw -o -B -ntp clean package
```

Run from the project root using JDK 25. The offline run requires cached
Maven artifacts. Twelve cases use disposable JSON snapshots. Two competing
players obtain one shield between them. The winner equips it and receives
the original pickup receipt after restart. An injected pre-commit write
failure preserves the ground location, its UUID and player inventory.
The same order can succeed after restart. The tests cover stale visits,
reach, sword, shield and two-hander, stacks, weight, storage and drops.
A stale ordinary save fails. A blocked store write delays re-entry for
the same player while movement for another player in an independent
instance continues. An identified item in a legacy inventory remains
bookable with its existing UUID and appears once in its original order
after saving. A player without a registered restoration function cannot
confirm a booking. A full generic legacy inventory leaves the piece on
the ground. A player with different base attributes cannot adopt an
existing ownership version on re-entry or restart.

The check uses a local file store with simulated write failure and a
server process restart.
[JADV-222](SPECIFICATION.md#v2-server-foundation) · [A-183](ASSUMPTIONS.md#implementation-choices)

## P246 Check the offline world folder

From the project root using JDK 25 run the targeted tests and the local tool.

```sh
./mvnw -B -ntp -pl server -am -Dtest=WorldFolderTest -Dgroups=JADV-223 test
./mvnw -B -ntp -pl server -am package
sample=server/src/test/resources/world-folder
work=$(mktemp -d)
scripts/world-folder validate "$sample"
scripts/world-folder open "$sample" map:uferprobe
scripts/world-folder export "$sample" "$work/exported"
scripts/world-folder compare "$sample" "$work/exported"
scripts/world-folder rename "$sample" npc:wache npc:dorfwache "$work/renamed"
scripts/world-folder import "$sample" "$work/exported" "$work/imported"
```

Expect nine passing tests in the JADV-223 group and ten for the complete
class. The packaged tool validates four definitions and
one media file, opens a 4×3 test instance with two NPCs and one find site,
and reports that the original and its export match. Rename keeps the UUID
and reports the placement and parent references it updates. Tests verify
real inherited state, targeted diagnostics, byte-identical exported
media, and conflict rejection with no partial output. Output directories
inside either input are rejected, including symbolic-link aliases. An existing
empty destination remains untouched. Two publishers targeting the same unused
name produce one complete world folder. On Windows run the same JUnit tests
with `mvnw.cmd`. Oversized media files and packages fail
before publication. The temporary directory holds the successful output copies
for inspection.
[JADV-223](SPECIFICATION.md#v2-server-foundation) · [A-184](ASSUMPTIONS.md#implementation-choices)

## P230 Check two local desktop profiles

Run this in an unlocked macOS arm64 desktop session with JDK 25.

```sh
./mvnw -B -ntp clean package
scripts/check-local-meadow
```

The check uses a free IPv4 loopback port and an isolated temporary
snapshot directory. It verifies default opt-out and starts two actual
jME windows. The script dispatches input through SDL and observes the
confirmed positions, one ownership transfer, attached shield geometry
and admission after a fresh server process. A duplicate Robin connection
must be rejected. The check also sends SIGTERM while visits are active
and restores a position reached after the previous restart. A full
desktop run reports `MEADOW_WINDOWS_OK`.

`scripts/check-local-meadow --wire-only` runs the same packaged server
scenario with two generated binary WebSocket clients. It reports
`MEADOW_WIRE_OK` and checks projections without jME or SDL.

```sh
./mvnw -B -ntp -pl server -am -Dtest=MeadowGameTest -Dgroups=JADV-224 test
```

[JADV-224](SPECIFICATION.md#v2-server-foundation) · [A-186](ASSUMPTIONS.md#implementation-choices)

## P236 Check combat steps

Run from the project directory with JDK 25.

```sh
./mvnw -B -ntp -pl server -am -Dtest=CombatServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
```

The check walks to the exercise map's placed orc with a confirmed sword.
Acceptance spends nothing. Step 17 spends two energy and reduces the
selected orc from 30 to 18 health. A retry returns the original receipt.
Range, another instance, a protected segment, a wall and a gate closed
before release all reject the strike without charging energy.

Another sword of the same kind or a replacement visit interrupts an accepted
strike. The original visit can also cancel the exact order before a hit or between channel pulses. Retrying the cancellation leaves energy and other orders intact. A shield block and simultaneous healing keep a character alive through
the NPC counterattack. The block expires on its exact step. Channel pulses
pay separately, and lack of energy or movement stops further pulses. A dead
player receives a unique offer that works at the free start after the personal
tail. An occupied start leaves the offer available. An explicit snapshot
restores player resources and the orc's identity and health after restart.
A possession booking writes the current health and energy into the player snapshot. Dead players can replay confirmed receipts. A new change receives a rejection.

The clock check resumes an abandoned area at world step 100. A continuing
area can catch up step by step while the world clock stays current and new
visits avoid historical steps. A channeler who dies receives one cancellation
for the remaining pulses. The range check also uses a large implicit legacy map.
A previously accepted healing order retains its exact target while catching
up. The personal lock is available in a new zone before its combat clock
starts and expires with the shared world step.

The check drives the server with a fixed clock and a temporary JSON store.
Network delivery and the client workflow have their own acceptance paths.
[JADV-225](SPECIFICATION.md#v2-server-foundation) · [A-187](ASSUMPTIONS.md#implementation-choices)

## P231 Check local accounts and sessions

Build and check the packaged application locally with JDK 25.

```sh
./mvnw -B -ntp clean package
scripts/check-local-accounts
```

The probe uses separate browser cookie jars, two packaged client connections and a temporary snapshot directory. It checks default configuration, protocol version, registration, password change, roles, suspension and character selection. Confirmed takeover fences the old connection. A missing or stale takeover offer leaves the previous connection active. A temporary snapshot read failure during the recovery window preserves the exact offer and selected character for retry. After connection loss, resumption retrieves the original possession receipt for the active authorized character. The restart restores the account, character and receipt. The probe reports `ACCOUNT_WIRE_OK` and `ACCOUNT_RESTART_OK`.

The packaged probe checks that the browser and generated client reject an unchanged replacement and keep the mandatory change in force. `AccountBrowserTest` verifies that the server completes an atomic write after the browser times out and discards a queued request whose deadline has expired.

[JADV-226](SPECIFICATION.md#v2-server-foundation) · [A-188](ASSUMPTIONS.md#implementation-choices)

## P235 Check NPC behavior and respawn

Run in the project directory with JDK 25.

```sh
./mvnw -B -ntp -pl server -am -Dtest=NpcWorldTest -Dsurefire.failIfNoSpecifiedTests=false test
```

A zone opens a registered guard and a separate instance keeps its own
actor at home. The zone guard patrols, follows a reachable player and
waits when a gate blocks its return. Once the gate opens, it goes home
and refills health. A second gate conceals an opponent, and settlement
protection prevents an attack. Two new actors wait at a closed and then occupied home. Only one of them activates when the home becomes free.
A dragon switches between harmless ground
fire, patrol, flight and landing. A player directly below it defers landing.

A lethal hit reports the exact NPC UUID, template, level and effective
damage in the immutable step result. A fixed wait keeps its deadline
and reserved successor in the area snapshot and recreates the same successor
when reloaded again. A hunting party counts as one unit. Two solo hunters
can shorten the wait. The shortened deadline survives an empty interval and
starts afresh after unload. The replacement waits for a free home.

Prey responds to a released attack. Effective healing contributes threat
for the involved NPC. The stationary gate guard also reports effective healing. Near and far thresholds govern target switching,
and repeated provocation refreshes its duration. A pack actor recruits
one eligible helper without a second call from that helper.
Occupied contact squares still allow a reachable legal strike cell. A
saved guard without respawn continues its patrol after its creation
template is removed.

[JADV-228](SPECIFICATION.md#v2-server-foundation) · [A-190](ASSUMPTIONS.md#implementation-choices)

## P232 Check personal sight and resynchronization

```sh
./mvnw -o -B -ntp clean package
scripts/check-personal-view
scripts/check-personal-view-account
```

Run from the project root using JDK 25. This check works without a
graphical session. It builds five real chunks for two observers.
A confirmed step crosses from column 31 to column 32. A closed gate
conceals the ground behind it. A transparent obstacle blocks routes
while allowing sight. The check also exercises the far end of a
130-column map, stale visits and private restoration after restart.

The server writes generated binary `Transport` frames in a temporary
directory. The client deliberately omits a delta, withdraws terrain,
figures and selections, then applies the filtered baseline.
Applying every delta and rebuilding the view lead to the same scene.
Recall contains no concealed actors or ground pieces. The check
reports `PERSONAL_VIEW_OK private=2 chunk=32 rebuild=filtered`.

The same automated run applies both observations to the map and checks
the different terrain grants on either side of the gate. A known map
cell sets the local camera anchor. The confirmed chunk crossing updates
the observer's position without moving the free camera. The other
observer's memory stays intact. The closed gate withdraws the target
reference. A gap clears the map before the filtered rebuild, which
recovers east-side terrain as memory. Separate client tests check map
colours, both zoom limits and anchors after a resize, and an exact
choice between two identically named actors.

The second run uses the packaged server with two actual account connections. It checks the feature pair in the greeting, rejects guest reads and foreign target references, and recovers a filtered baseline after a missing wire reply. Personal receipts remain private. Confirmed takeover revokes the old release even when the domain visit survives. The check reports `PERSONAL_ACCOUNT_OK feature=paired downgrade=rejected private=2 resync=wire`. Native window interaction is covered by the separate desktop acceptance.

The account probe restarts the server with the same snapshots. The
original pickup and alias return the exact receipt. A foreign alias
cannot replay it, and denied pickup receipts expose no piece UUID.
A swap between two shields of the same kind replaces the private slot
ID and carried inventory. A frame error and a malformed sight
withdrawal each require base 0. The restart reports
`PERSONAL_REPLAY_RESTART_OK exact=1 foreign=denied`.

A native acceptance run used two accounts on macOS arm64 with a
temporary server fixture. The fixture closed a gate while one figure
was selected from the other window. The selection disappeared on the
existing connection. An invalid base sent by the test driver cleared
the world and **Karte** until the filtered baseline arrived. The
restored view showed the observer, currently granted objects and
personal terrain memory. The P232 commands above reproduce the server
and client assertions for these transitions. Use
[P233](#p233-check-the-native-account-desktop) to open the two native
account windows for a live comparison.

[JADV-227 and JADV-232](SPECIFICATION.md#v2-server-foundation) · [A-189](ASSUMPTIONS.md#implementation-choices)

## P237 Check personal loot

```sh
./mvnw -B -ntp -pl server -am -Dtest=RewardServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
```

The check defeats the placed orc in the normal combat step with two
eligible characters. Each receives personal experience, a different
material claim and the quality selected by the original equipment roll.
The check compares credited hits with actual health lost. A spectator
receives no claims.

The tests reopen the attribute store and confirm a saved pending defeat.
They exercise two simultaneous confirmations, a write failure and a lost
response after commit. Original claims and piece UUIDs remain unchanged.
A foreign, expired or collected claim delivers no piece. Full inventory
leaves the owner's own claim open. Further cases check the circle cutoff,
effective provocation, a new attempt after returning home, and automatic
settlement in an empty, reopened area.
[JADV-229](SPECIFICATION.md#v2-server-foundation) · [A-191](ASSUMPTIONS.md#implementation-choices)

## P240 Check public zone travel

Build and check from the project directory with JDK 25.

```sh
./mvnw -B -ntp clean package
scripts/check-local-accounts
```

The server cases in `TravelServiceTest` use the attribute store, an arrival in a second terrain chunk, a gate, an occupied entry and a rejected batch. It also injects a lost acknowledgment after commit and a simultaneous read outage. A due lethal counter prevents travel. A surviving character can flee after the counter. The test also checks the grace deadline and an ordinary guard’s target selection. It checks the last due walking step without an arena, the return home before new aggro and continued combat with an existing opponent. The packaged probe walks to an exit, loses the committed response and resumes at the destination with the original receipt. A fresh process restores the destination and receipt. The server tests also restart after arrival on a target gate opened only in memory. They check a free cell in the same zone and the original gate receipt. Success markers are `TRAVEL_WIRE_OK` and `TRAVEL_RESTART_OK`.

[JADV-230](SPECIFICATION.md#v2-server-foundation) · [A-192](ASSUMPTIONS.md#implementation-choices)

## P242 Check merchants and swaps

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=TradeServiceTest -Dgroups=JADV-231 test
./mvnw -o -B -ntp clean package
```

The six checks open actual area visits and a placed merchant with
an isolated file store. They check reach, a closed line of sight, an
expired quote and two quotes for the last stock piece. Sale and
buyback preserve the original UUID and proceeds. The deadline
survives restart. Other participants cannot see or use the right.

The swap reserves an offered piece against dropping it and invalidates
earlier consents when terms change. The check injects a failure before
atomic commit and a lost receipt afterward. Both wallets and
inventories remain unchanged or move together. Only the participants
can read their own results. Both participants retry a money-only swap
with fresh order IDs, including after restart. They receive the original
receipt without debiting either wallet again. A continuing visit recovers
the traded item after the other participant leaves and returns. A cart
with a `#2` wallet preserves the stored spelling of the character name
and leaves the unsuffixed character’s balance intact. The checks also
exercise full inventory,
overflow, cancellation and expiration. Splitting a stack does not
create profit from the merchant tariff. This acceptance runs through
the server entry point and needs no desktop client.

[JADV-231](SPECIFICATION.md#v2-server-foundation) · [A-193](ASSUMPTIONS.md#implementation-choices)

## P233 Check the native account desktop

```sh
./mvnw -o -B -ntp clean package
scripts/check-personal-view-account --desktop
scripts/check-personal-view-account --models
scripts/check-personal-view-account --phases
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
python3 scripts/check-rights.py client
```

Run from the root with JDK 25. The package check starts the local account
server and uses a disposable snapshot directory. It verifies endpoint
retention on invalid address, network and login failure. It creates a
female orc, enters it, observes an exact takeover before confirming it,
resumes the visit and requests private equipment through the same worker
used by the desktop. It confirms the equipped shield geometry, withdrawal
of the picked-up piece and unchanged combat after a local gesture.
The check reports `DESKTOP_ACCOUNT_P233_OK`.

The models mode uses two real accounts and the packaged renderer. It
picks up an item using its opaque floor handle and equips its original
piece. It switches dagger and staff, replaces a robe twice, and checks
the feet, back and chest slots. Both accounts see the confirmed body
and equipment silhouettes. Only the owner receives the exact item IDs.
An unknown floor model uses the base shape and remains available to
pick up. Expect `DESKTOP_MODELS_P233_OK`.

The phases mode admits two accounts at different times into an
isolated world. Compare the confirmed motion, phase start and elapsed
time visible to both observers. Check walking, running, flight,
landing and standfire, and confirm that the latter leaves combat
resources and events untouched. A confirmed bite takes priority
during its phase. At a change in display detail keep the current
phase progress, then move out of sight and check that the earlier
actor, warning and target are gone. Expect `DESKTOP_PHASES_P233_OK`.
The packaged probe runs without visible native windows.
[A-210](ASSUMPTIONS.md#implementation-choices)

<!-- manual: JADV-219 JADV-228 JADV-232 JADV-245 -->

The [geometry tests](../client/src/test/java/de/jadventure/client/view/FigureModelTest.java)
compare the four body choices and five class features, all ten new
item forms, both hand contacts, clothing attachments and six quality
details. A simulated load failure preserves the base mesh. The tests
run without visible windows.

The [combat package check](#p254-check-weapon-phases-and-effects)
drives the desktop controller with two independent account views. In the
live desktop check, open **Status**, **Ereignisse** and **Ziel**.
Compare the active phase and its disappearance on confirmed cancellation.
Switch the event filter, lose sight of the target and verify the guidance
clears. Compare the active boss marker between separate views.

CPU tests examine the body forms, a flying dragon, equipment, the host
font atlas and input rectangles at two framebuffer sizes. Two character
profiles reload independently. Open an older layout file and verify that
the new equipment tool starts hidden and can be saved separately. The
slot labels follow confirmed personal slots and clear when the personal
frame is missing. Check floating and docked rectangles and grouped
panel selection at two sizes. An overlapping floating panel takes
pointer input without shrinking the camera. Verify that resetting a
profile keeps another profile’s settings. The native window remains a
live check.

For live acceptance, start the personal account window as in
[Operations](OPERATIONS.md#open-the-personal-account-window) on an
unlocked macOS arm64 desktop. Use two accounts with the same isolated
preferences file. Position both windows visibly apart and check that
two pointer hits reach different controls in the respective focused
windows. Compare both races and forms in the 3D preview. Verify an
address or login error preserves the selected endpoint. Keep the first
window active while the concrete takeover offer is visible in the
second window. Confirm the offer and check that the first scene clears.
After a controlled interruption check the automatic recovery countdown
within the original 30 seconds. On success, compare the authorized figure
and its confirmed position. [P261](#p261-check-desktop-account-session-recovery)
covers the automatic flow. Earlier P233 window evidence used a manual
recovery button.
Equip a visible find. Open **Ausrüstung** and check the confirmed hand
slot while **Inventar** lists carried pieces. Focus **Ausrüstung** from
**Ansicht** and verify that movement and targeting stay stopped for panel input.
Open **Karte** from **Ansicht**. Click a coloured or grey field and
compare the camera and figure positions. Click a dark field and expect no
change. Right-drag on the playing surface, zoom with the pointer away from
the centre, then use **Zur Figur**. Dock the map on another side and
resize the window. The map marker and follow anchor still match the
confirmed figure position. The automated P232 gate fixture checks
target withdrawal. The client choice test covers overlapping targets
with the same name.
Check the displayed combat state while the server simulates combat.
Open **Charakter**, **Umgebung** and **Ereignisse** separately. Leave the
visit and check that its feedback clears. Group two tools on one side
and switch their tabs. Float a third tool, drag its title and change
its opacity, size and collapsed state. Try clicking or scrolling
through the translucent panel and check that the world receives no
input. Hold Escape with **Ansicht** open and check that the menu closes
and key repetition keeps the figure in the world. Interrupt a title
drag by moving focus to the other window. Start a right-button camera
drag and leave the visit while holding the button. Further pointer motion
must stop panning. Resize and restart, compare both layouts, then reset
one profile and verify the other. Record the observed SDL, GPU and
focus results before completing live acceptance.

[JADV-232](SPECIFICATION.md#v2-server-foundation) · [A-194](ASSUMPTIONS.md#implementation-choices)

## P239 Check groups and chat

Build and check from the project directory with JDK 25.

```sh
./mvnw -B -ntp clean package
scripts/check-local-accounts --social
scripts/check-local-accounts --desktop-social
```

The server tests in `SocialServiceTest` use actual visits, a gate that blocks sight and a separate area. Concurrent acceptances compete for the last seat. The test checks succession, admission policy, revoked position consent, personal exploration, message recipients and the rate window. The packaged probe uses three authorized connections. It verifies the private group projection, outsider isolation, resumption without old messages and mute restoration after restart. Success markers are `SOCIAL_WIRE_OK` and `SOCIAL_RESTART_OK`.

The desktop account probe starts two local test accounts and uses the
packaged desktop visit code without a graphical session. It checks all
three chat channels, exact invitation acceptance and decline, and
withdrawal of another offer. A refused local queue entry and a server rejection after
leaving a group preserve their drafts. A sender receives its own line
while a recipient that configured a mute receives no copy. Re-entry
and resumption start with an empty conversation. After a server restart, the mute
persists and chat stays empty. The probe reports
`DESKTOP_SOCIAL_P239_OK offers=exact chat=scoped draft=retained visit=reset`
and `DESKTOP_SOCIAL_P239_RESTART_OK mute=persisted chat=empty`.

For the separate live check, open two [personal account windows](OPERATIONS.md#open-the-personal-account-window)
on an unlocked macOS arm64 desktop. Enter the Find Meadow as two
different characters. With a fresh profile, check **Gruppe** on the
left and **Chat** at the bottom. Open and close each tool independently
using **Ansicht**. Send an invitation and accept it in the other window.
Switch between **Lokal**, **Gruppe** and **Direkt** and check only the
intended deliveries. Focus **Nachricht** and type characters bound
to world shortcuts, including Space. Verify that only the draft changes.
Use Tab to focus another text field and Escape to leave the field
without sending. Leave and re-enter with one character and check that
its old conversation and draft are gone. Restart with the same
preferences and verify the saved arrangements.

[JADV-232 and JADV-234](SPECIFICATION.md#v2-server-foundation) · [A-196](ASSUMPTIONS.md#implementation-choices)

## P238 Check careers and training

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=CareerServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -o -B -ntp package
scripts/check-local-accounts
```

The focused run uses the same reference opponent for all five careers.
It checks the starter kit, paid cost, effect and rejection of an
action from another class. Other cases check confirmed experience,
independent training and switching direction. The packaged probe
reports `CAREER_WIRE_OK` after a server restart. The confirmed
class and its original possessions remain available.

[JADV-233](SPECIFICATION.md#v2-server-foundation) · [A-195](ASSUMPTIONS.md#implementation-choices)

## P244 Check personal quests

```sh
./mvnw -o -B -ntp clean package
scripts/check-quest-account
scripts/check-quest-account --desktop
python3 scripts/check-rights.py inputs
```

[QuestServiceTest](../server/src/test/java/de/jadventure/application/world/QuestServiceTest.java)
uses a controlled clock to check a real confirmed combat victory, the
personal supplier reference, separate terrain exploration, exclusive
deadlines, changed contact, an obsolete revision and confirmed abandonment.
After a lost successful turn-in reply, experience, reputation, progress
and the original receipt survive a server restart. The other character
cannot retrieve that receipt.

The package probe launches the generated local account endpoint with an
original synthetic world folder. It expects `QUEST_ACCOUNT_P244_OK` and,
after restart, `QUEST_ACCOUNT_RESTART_OK`. It checks two separate profiles,
preview and acceptance, safe retry, a coarse guide for another area, the
original acceptance receipt and the saved pin. Guest and narrow account
connections have no access to the private journal.

The desktop mode drives two profiles through the same contact in one
zone. Each accepts and turns in its own assignment after an actual
qualifying victory. The harness compares the two confirmed journals,
checks that only the owner's known exact cell creates a map diamond,
and examines the separate supplier rings. Moving away withdraws a
preview and the server denies its stale confirmation. Signing in again
restores the pin. After restart the desktop retrieves the owner's exact
receipt and denies the same lookup for the other profile.
Expect `DESKTOP_QUEST_P244_OK` and `DESKTOP_QUEST_P244_RESTART_OK`.
This mode checks the desktop controller and geometry offscreen.

For a live window, use [the personal account desktop](OPERATIONS.md#open-the-personal-account-window)
and the local reference world. Select a personally identified NPC
beside your figure, choose **Sprechen** and select an available
quest. Compare the preview and original receipt, and open **Journal**,
**Aufgaben** and **Fraktionen** independently. Check the map and supplier
ring before and after the assignment is completed or abandoned.

[JADV-227, JADV-232 and JADV-236](SPECIFICATION.md#v2-server-foundation) · [A-198](ASSUMPTIONS.md#implementation-choices)

## P253 Check carrying, storage and ground protection

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=CarryingTest,PossessionServiceTest,CareerServiceTest,TradeServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -o -B -ntp clean package
scripts/check-carrying-account
scripts/check-carrying-account --desktop
scripts/check-carrying-account --desktop-input
```

Run from the root with JDK 25. The controlled server tests fill a stack
with no free slot and preserve the original target and remainder.
They change carrying strength during an existing movement route
without replacing its inventory. Confirm that a quiver rejects the
wrong contents, a filled bag stays equipped, and a stale or incomplete
outfit cannot publish a partial change. Compare equipment and bag
contents after restart. Check that the open contact rejects storage
during actual combat and when the player walks away.

The same suite verifies owner-only access through the first 30 seconds
and public access at that boundary, loss confirmation and expiry
exactly at 15 minutes. A failed expiry write retains the stored
ground state for retry. Reading the exact saved snapshot recovers a lost
commit acknowledgement. The expired piece is already absent from
authorized projections. Reload the successful retry and confirm the
piece is gone permanently. Gate changes leave active finds reachable.

The combined run checks starter intake against the chosen class's capacity.
Bags and outfits survive class selection and a real trade. A reservation
prevents indirect changes to the offered piece through an outfit. Reserving
one of two identical shields also removes it from the eligible hand
candidates at the same inventory revision.

The packaged probe starts a private disposable account server and
exercises the generated inventory query and normal possession actions.
It retires a private shield into a confirmed bag, stores and retrieves
it at the authored contact and verifies another observer cannot see a
new protected drop. Expect `CARRYING_ACCOUNT_P253_OK`.

The desktop mode drives two own visits through the packaged account worker.
It packs and unpacks the same shield, rejects a stale revision and tests
explicit loss confirmation. F1 remains unavailable after destruction of its
bound piece. An explicitly configured template key equips another currently
carried shield. The second profile sees its own values, gear and local keys.
A confirmed priest effect is visible to its owner until expiry. Expect
`DESKTOP_INVENTORY_P253_OK`.

The input probe opens **Taschen** through **Ansicht** at the default
960 × 600 size, packs by pointer and unpacks by keyboard. An old
drag is refused. F1 equips the bound piece after text focus clears.
The second connected account never receives the private pieces.
The desktop input handlers run without a screen window. Expect
`INVENTORY_NATIVE_INPUT_OK`.

For the [native account window](OPERATIONS.md#open-the-personal-account-window),
open **Taschen** with a bag equipped. Drag a carried item to the bag and
unpack it with the keyboard. Try again after a confirmed inventory change.
Check the stale feedback and the separate confirmation for potential loss.
Assign an exact item and a template in **Kurzbefehle**. Use both keys
on the playing surface and with a focused chat field.

[JADV-222, JADV-232, JADV-244 and JADV-245](SPECIFICATION.md#v2-server-foundation) · [A-204](ASSUMPTIONS.md#implementation-choices)

## P255 Check character deletion and session cleanup

```sh
./mvnw -o -B -ntp -pl server -am '-Dtest=CharacterDeletionTest,CombatServiceTest#holdsAndRetriesOnlyTheExactCombatVisit+retainsAnUnacknowledgedPossessionBookingWhenTheVisitLeaves' -Dgroups=JADV-246 test
./mvnw -o -B -ntp clean package
scripts/check-local-accounts --deletion
```

The tests use isolated attribute storage. The integration probe starts the packaged server twice and uses real browser forms and generated account connections. A temporarily blocked file path prevents the departure save after connection loss. When the path becomes writable, the same character resumes at the last confirmed position that had yet to be saved. Sign-out invalidates the previous resume token and takeover offer. The probe also checks incorrect confirmation, wrong-owner receipt access, replay, name reuse and browser confirmation. Administrator password reset fences the exact old game access even while its final save is still blocked.

The JUnit check produces a real combat hit with a controlled clock. The visit remains bound until the tenth quiet second. A write failure at that point retains the exact visit for retry. Saving the final position preserves a confirmed possession booking whose response was lost. The atomic deletion check injects failures before commit and after a lost response and checks that old files stay hidden. Success markers are `DELETION_WIRE_OK`, `DELETION_REVOKE_OK` and `DELETION_RESTART_OK`.

[JADV-246](SPECIFICATION.md#v2-server-foundation)

## P243 Check crafting and equipment valuation

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=CraftServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -o -B -ntp clean package
scripts/check-craft-account
```

The packaged probe picks up approved inputs, checks the authored station, confirms one unit after two seconds and compares its white sword. The exact receipt and piece ID survive process restart. Server tests cover lost contact, cancellation, trade, upgrades and one-time salvage.

[JADV-237](SPECIFICATION.md#v2-server-foundation) · [A-199](ASSUMPTIONS.md#implementation-choices)

## P241 Check private runs

```sh
./mvnw -o -B -ntp clean package
scripts/check-private-run-account
python3 scripts/check-rights.py inputs
```

[RunServiceTest](../server/src/test/java/de/jadventure/application/world/RunServiceTest.java)
checks two groups, precedence of the original personal binding, seat
release and expiry, normal unload, and return after a permanently ended
run even when its instance snapshot still exists. It checks personal and
shared doors, one-time key consumption after a lost reply, independent
helpers, an effectively started boss attempt and reset of the exact boss.
A joint stage booking preserves both original personal claims and the
shared door after a lost reply and restart. The final milestone starts
one fixed exit window for the entire run.
When a key booking succeeds but both its reply and the immediate read
fail, a second visitor loses the old scope. Reload and retry use the
confirmed opening and one consumed unit. A new offline map that leaves
every private arrival blocked releases the provisional private seat.

The package exercise uses four authenticated characters in two groups
on an isolated loopback endpoint. It expects `RUN_ACCOUNT_P241_OK` and,
after restart, `RUN_ACCOUNT_RESTART_OK`. It checks exact visit replacement,
separate group runs, door and attempt state, and re-entry to the old runs
without restored group membership.

At expiry the server starts the public return without a further client
request. While every checked public arrival cell is occupied, the server
withdraws private sight and stops private movement. It confirms the return
with a new visit authorization when a checked cell frees. The package probe
reports `RUN_ACCOUNT_EXPIRY_OK`. An independent visit remains available.
If the instance snapshot cannot be read, the failed restoration releases
its own provisional seat.


[JADV-235](SPECIFICATION.md#v2-server-foundation) · [A-197](ASSUMPTIONS.md#implementation-choices)

## P282 Probe generated private geometry on JSON

Run from the project root using JDK 25.

```sh
./mvnw -B -ntp -pl server -am \
  '-Dtest=RunServiceTest#generatedGeometryUsesExactActivationAndKeepsConfirmedReceipts' \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

The test assembles a small fortress from synthetic masks and uses the ordinary
movement, gate and reward services with a disposable JSON snapshot directory.
Check independent same-seed areas, conflicting placement and path cases,
write failures, and lost acknowledgments. A fresh JVM explicitly applies the
experimental termination decision before returning the character. It checks the
saved reward and runs the normal offline install and rollback commands.
An ordinary saved instance with a missing map must still be rejected.

Optionally pass `-Djadventure.probe.preview=/absolute/path/to/new-folder` to
export the tested map into a separate disposable world folder. After a normal
package build, open its protected start in the existing desktop client.

```sh
scripts/world-folder preview /absolute/path/to/new-folder map:fortress-probe arrive 8791
scripts/client-account 8791 --personal
```

The export is a renderer comparison with the generated terrain. Production
generator definitions, automatic termination on process loss, and cancellation
of a pending generation need their own integration evidence.

## P247 Check the world editor and isolated play

Build from the project root with `./mvnw -B -ntp clean package`. Run
`scripts/check-world-editor` on a POSIX host with the project JDK. The
probe edits several definitions as one step, uses undo and redo and
reopens the complete candidate. Replacing a balanced template with an
unchecked absolute value for health must be rejected. The comparison shows
equal-level references for levels 2 and 3. Two runs from identical inputs
must produce byte-identical reports with the actual released technique of
each of the five classes.

The probe starts the normal server package twice on a free IPv4 loopback
port and connects the generated client. In each process the freshly created
figure enters at the named start, reads the edited dialogue and confirms
the quest. Expect `EDITOR_P247_OK`, `EDITOR_ACCOUNT_P247_OK` twice and
`EDITOR_ISOLATION_P247_OK`. The probe checks that temporary state has been
removed and that the source, candidate and independent snapshot sentinel
keep their original SHA-256 values. P233 covers native window presentation.

[JADV-239](SPECIFICATION.md#v2-server-foundation) · [A-201](ASSUMPTIONS.md#implementation-choices)

## P250 Check database profiles and backups

```sh
./mvnw -o -B -ntp clean package
scripts/check-database-account
scripts/check-database-account --postgres-local
scripts/check-database-account --compose
```

The packaged probe creates a separate store for each profile. It imports the
same verified content twice, opens a real account WebSocket, and checks the
account and travel receipt after restart and again after restoring to an empty
target. The local PostgreSQL test needs `initdb`, `pg_ctl` and `createdb`.
The Compose test uses a dedicated project, loopback port and volume.

`JdbcAttributeStoreTest` writes the first row of a deliberately interrupted
batch and verifies complete rollback. It also checks permanent retirement,
repeated migration and rejection of an incompatible profile.

[JADV-242](SPECIFICATION.md#v2-server-foundation)

## P254 Check weapon phases and effects

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=CombatRulesTest,CombatServiceTest,CombatEffectsTest,AmmunitionBookingTest,AccountWorldClockTest,CareerServiceTest,NpcWorldTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -o -B -ntp clean package
scripts/check-combat-account
scripts/check-combat-account --desktop
scripts/check-private-run-account
```

The packaged probe checks the actual private target grant, sword hit, release
deadline and retry. The rogue's standard account inventory confirms the
original bow and a decrease from 40 to 39 arrows in the original stack. The
older account dialect receives a scoped refusal. The success marker is
`COMBAT_ACCOUNT_OK`.

The desktop mode drives two personally admitted views with different
sight. It verifies an active attack, exact cancellation before damage,
one effective hit, a private event stream, the loss of the selected
actor and an unchanged server state after gesture and model playback.
Expect `DESKTOP_COMBAT_P254_OK`. The private-run package check exercises
the boss marker before starting, during a live attempt, after reset and
in a separate run. Expect `RUN_ACCOUNT_P241_OK`.

Controlled server cases check shield, armor, redirection, reflection,
effective healing and the two original hands. Projectile storage tests
exercise an unavailable exact source, a failed write and a lost acknowledgment.
After a lost acknowledgment and two failed reads, a separate area advances
while the original phase and shooter remain bound. The original timestamp,
round, payment and damage are confirmed once when storage answers. A failed
write is rejected after the unchanged version is readable. The tests reopen
the original receipt. The aura test travels to a second zone and advances
the original due times in two fresh processes. The ward and character
snapshots use the ordinary attribute store. The fixed NPC respawn check
retains a neutral classless opponent rating across the original level range.

The additional controlled cases check exact elevation and ridge occlusion, a crafted value on an actual hit, resource maxima through a level advance, and simultaneous nonlethal health and technique costs. They also check idempotent refund-free refusal on a depleted pool, cooldown and idle regeneration. A failed replacement template leaves an unrelated area free to advance and the delayed area replays its original steps.

[JADV-225, JADV-227, JADV-232 and JADV-245](SPECIFICATION.md#v2-server-foundation) · [A-205](ASSUMPTIONS.md#implementation-choices)

## P245 Check the reference worlds

```sh
./mvnw -o -B -ntp clean package
scripts/check-reference-world
./mvnw -o -B -ntp -pl server -am '-Dtest=QuestServiceTest#recordsLateEffectiveCombatForTheQuestWithoutChangingLoot' test
python3 scripts/check-rights.py inputs
```

The package probe uses an empty snapshot directory, two real connections
to the local account endpoint, and only bundled world definitions.
Check the farmer, mill rat, grain delivery, training, smith workflow,
equipment and dragon assignment. In the settlements, check independent
contacts, personal hare evidence, original item delivery, and sale and
purchase from actual merchant stock. Restart and check positions,
owner-scoped receipts and remaining possessions. The package markers are
`REFERENCE_WORLD_FIRST_OK` and `REFERENCE_WORLD_RESTART_OK`.

The focused JVM run joins an effective solo helper after the loot window.
Both saved personal quest books receive the matching victory proof.
The original circle retains the original award. A later qualifying hunt gives the helper their
own ears. Turn-in consumes that exact item. Restart preserves the original
victory evidence and completion receipt.

[JADV-238](SPECIFICATION.md#v2-server-foundation) · [A-200](ASSUMPTIONS.md#implementation-choices)

## P251 Check cluster operation with PostgreSQL

```sh
./mvnw -o -B -ntp clean package
scripts/check-cluster-account
```

The probe starts two packaged account processes on an isolated local
PostgreSQL instance. A concurrent activation on the same assignment is
rejected. When the source stops abruptly, the original paid order settles
at the destination with one debit. An occupied intended cell leads to a
checked free cell in the same area. The terminal receipt reports that cell
and the original order. Repeating the receipt query preserves the result.
A password change closes the earlier personal connection on the other node.
The old transport had an accepted movement order. An independent observer
sees its figure leave without a further command from the old player. The
connection that changed the password can still read its account.

A separate travel service check waits for the real database deadline even
with a skewed application clock. The occupied source cell leads to a checked
free cell in the same source area and one refund. A controlled interruption
breaks the owning PostgreSQL session during initialization. The old activation
cannot publish readiness. An assigned replacement can activate. A new market
activation reads the original checkout and rejects a late SQL write from the
old activation. The independently assigned area remains available. The backup
exercise settles travel, stops the cluster and reads the original receipts from
a separate empty database.

[JADV-243](SPECIFICATION.md#v2-server-foundation) · [A-209](ASSUMPTIONS.md#implementation-choices)

## P249 Check wizard tools and world publication

```sh
./mvnw -B -ntp clean package
scripts/check-world-release
```

The packaged command reconciles three world editions, rejects a stale
activation and a map with a gate outside its bounds. It restores the
original archive with a new activation token.
It imports a separate V1 authoring fixture with the original world and map
identities. A missing terrain reference leaves the output absent. Expect
`RELEASE_P249_OK` and `IMPORT_P249_OK`.

The ordinary account client enters the published world. Browser administration
grants and revokes the wizard role. A proposal changes the area only after
explicit confirmation. Departure and role revocation invalidate open proposals.
The privileged role can inspect the area and read aggregate correction data.
Starting the same server package again restores the committed ground piece
and the identical audit receipt. Expect `WIZARD_P249_OK` and
`WIZARD_P249_RESTART_OK`. The offline command refuses activation while the
server has the registry open.

The same package probe exercises the native panel's generated
`wizard-ground` route. Check that the ordinary visitor receives no
privileged data, that the published tiles show only loose unowned
objects, and that rejected positions, stale revisions and discarded
proposals leave the area unchanged. The wizard creates a piece from an
existing template, moves it and changes its template while retaining
the piece identity. Administrative removal leaves loot and experience
unchanged. After a server restart, the moved and changed piece and
both original receipts return. The removed piece remains absent.
The published map files retain their original bytes. Expect
`WIZARD_GROUND_P249_OK` and `WIZARD_GROUND_P249_RESTART_OK`.

For native acceptance, start the [personal account window](OPERATIONS.md#open-the-personal-account-window)
with a wizard and an ordinary account. Open **Magier**, move the tile
view, choose a tile and inspect a loose piece. Compare the ordinary
player camera before and after the operation. Prepare and cancel a
change, then prepare, confirm and reopen the same receipt. Revoke the
wizard role and verify that the window closes. Repeat in two instances
that share a map and verify separate object state. Record these native
observations separately from the package probe.

Focused tests cover an exact field conflict, a public player position
without a zone snapshot, private and public arrival recovery using saved
gates and safe alternatives, a saved private stage, and a rollback made
incompatible by later area state. Both standalone and atomically updated
market stock survive a tariff change. A controlled
NPC test counts 20 failed due steps before a legal correction, verifies
that a closed gate prevents correction and checks that the export omits
NPC identities.

[JADV-241](SPECIFICATION.md#v2-server-foundation) · [A-203](ASSUMPTIONS.md#implementation-choices)

## P252 Measure personal view load

```sh
./mvnw -o -B -ntp clean package
scripts/check-personal-view-load
```

The probe launches the packaged account server in a disposable local JSON
world. Two real generated-contract clients connect without native windows.
The scout confirms a 183-cell running route along the middle of twelve
explicit 32 × 32 chunks and re-enters three times. The independent observer
confirms shorter routes and requests its own full frames throughout the load.

The probe verifies confirmed moves, authorized frames, resumed location and two
separate exploration files. It reports remembered cells, covered chunks and
bytes per profile, exploration persistence time, simultaneous and retained
actor-reference counts, observer response time and gaps, and server CPU time.
The CPU measurement includes JVM startup and shutdown. Millisecond percentiles
and maxima describe this run. The two-profile result does not cover higher
concurrency, other backends or the native scene. The test timeouts diagnose
missing progress. They do not define a supported performance threshold.

`PERSONAL_VIEW_LOAD_OK` marks a successful run. Use [P232](#p232-check-personal-sight-and-resynchronization)
for packet-loss and private reference behavior. For measurement details see the
[developer guide](DEVELOPMENT.md#measure-personal-view-load).


## P256 Check game object persistence and lifecycle

This procedure covers JADV-247 and JADV-248. It uses synthetic legacy
snapshots and isolated store directories.

```sh
./mvnw -o -B -ntp -pl server -am test
python3 scripts/check-docs.py
```

The reactor generates restoration functions. The persistence contract
compares compiled types and declared keys against independent fixtures.
It checks values after restoration and writing again. Lifecycle checks
expect a structured rejection without a published entry, durable
termination after a lost reply and handle release after return. This
procedure exercises the local JVM server. Desktop and cluster package
probes cover their respective environments.

## P257 Check original models and courtyard kit

Check JADV-249 with [A-211](ASSUMPTIONS.md#implementation-choices)
from the project root using Temurin 25.

```sh
./mvnw -o -B -ntp clean package
python3 scripts/check-rights.py client
```

The packaged client tests load the original GLBs and check the animal
clips, body forms, original armor, eight ground images, eight pieces
and seven settlement shapes. The server check uses the bundled Mill
Rat template and expects species `rat`. Its target is withdrawn when
it becomes a corpse. The courtyard check expects the leaf, confirmed
door state and released floor images. The rights check compares source
and packaged bytes against their recorded checksums.

<!-- manual: JADV-249 -->

The native inspection complements the package checks. With a test
account, visit Dragon Meadow and the exercise yard, observe the rat at
the mill, inspect the original armor in use and open the north gate
through ordinary play. Expect recognizable artwork, a leaf that reflects
the confirmed gate state and withdrawal when the gate leaves sight.

## P258 Check the local Maven site

From a checkout with the project JDK run
`./mvnw -B -ntp -Pdocumentation test-compile site`. Open the generated
`target/site/index.html` and follow each module link. Expect four API
indexes, a test reference for the server and client, and Maven project
information. Open `GameObject` and its builder in the server reference and
`Greeting` in the protocol reference. Search for `ObjectManagement` and
follow a link to it from `ManagedObjectReference`.

The profile builds a local documentation tree. The Maven execution log
shows compilation and documentation reports. Use the normal build command
when you need an application package.
[JADV-250](SPECIFICATION.md#v2-server-foundation)

## P259 Check server-delivered personal views

From the checkout root with the project JDK, build the packages and
run the isolated two-account probe.

```sh
./mvnw -o -B -ntp clean package
scripts/check-pushed-personal-view
```

Check JADV-206, JADV-226 and JADV-227 with A-213. Both peers negotiate
before signing in. The stationary view receives the other character's
movement without any view request. Its closed-gate fixture conceals the
actor behind the obstacle. A delayed confirmation limits observations
while a pickup returns its original correlated receipt. The probe
discards a raised gap, requests a filtered baseline and ignores another
scope. A reconnect using the earlier feature pair polls a frame.
The probe also releases held view credit and sends a movement command on
the same connection. It counts observations before the correlated
movement response and checks for at most two.

Expect `PERSONAL_PUSH_OK peers=2 passive=move+closed-gate-filter credit=bounded receipt=exact rebuild=filtered legacy=poll`.
Expect `PERSONAL_PUSH_READY_CREDIT_OK views_before_move_reply=N limit=2` with
`N` between zero and two.
For a native check open two isolated desktop profiles using
[P233](#p233-check-the-native-account-desktop). Keep one figure still
and move the other through its field of view. Check that the still
desktop updates without input and stops targeting the mover when the
closed gate obscures it. Inject one invalid observation base in the
isolated test driver. Check that the old scene, map and target clear
and that the new baseline respects the closed gate. Interrupt the
moving figure's connection as in [P261](#p261-check-desktop-account-session-recovery).
Its window shows the recovery countdown and returns to the same figure
and cell under a new visit. The other window keeps its visit and its own
private inventory.

## P260 Check the graphical world editor

Build the server and client packages with the standard Maven package command.
Run `scripts/check-world-editor` and expect `EDITOR_GRID_P260_OK` and
`EDITOR_GRID_ISOLATION_P260_OK`. The real account client transport checks the
exported porch entry, two placed wall occurrences, the changed position and
quarter turn of the second, and the painted collision boundary. Movement onto
the painted obstacle is rejected. Movement onto the cell with a cosmetic wall
is accepted. The probe checks that the original folder, exported copy and
fixture active data keep their file contents.

<!-- manual: JADV-239 -->

For the window check, open the original sample in the
[operations chapter](OPERATIONS.md#edit-a-world-draft-graphically).
On `map:lantern-yard`, place `straight-wall` at (29, 3) and (33, 3).
Select the second placement, rotate it once and move it to (32, 3). Remove
and undo its removal. Drag the opaque brush from (31, 5) through (32, 5).
Check both edited tiles, the cross-chunk line and the orientation of the
selected piece. Hide and show Collision. Lock Buildings and attempt
another wall placement. The rejection names the field and the locked
layer. Undo and redo the terrain change. Export and open the new copy.
Select `porch`, start a preview and enter with the ordinary desktop
client. Verify the two wall shapes, their turns and the blocked boundary.
[JADV-239](SPECIFICATION.md#v2-server-foundation)

## P264 Repeat a local movement scenario

From the checkout root, build the server package with the project JDK.
Run the offline tool with the same character and seed twice.

```sh
./mvnw -o -B -ntp -pl server -am package
scripts/world-folder movement
scripts/world-folder movement detour Mira 42
scripts/world-folder movement closing-gate Mira 42
```

Check JADV-219 with A-218. Both runs begin at the named `start` entry.
The detour refuses the closed gate as a target, reaches the far cell on
foot and confirms one running step before stopping. Closing a gate on
an active route stops the character before the gate. Reopening it leaves
the character in place until the next movement order. Compare the traces
for equality when repeating a scenario. An unknown case fails before
creating its private world. The ordinary account service provides the
regular movement commands and the offline tool controls the scenario.

## P263 Check weapon practice and ranked shortcuts

Run the targeted checks on JDK 25.

```sh
./mvnw -o -B -ntp -Dtest=CombatServiceTest,DesktopCombatStateTest -Dsurefire.failIfNoSpecifiedTests=false test
```

With a saved character and an equipped sword, check that its rank starts
at 15.0 and that a confirmed effective sword hit takes it to 15.1. The fist
rank stays at 15.0. A fully defended hit, authored boss and isolated probe
do not train. Check that the originally booked increase is returned after
restarting with the same snapshots. A stale rank or a same-rank
specialization switch must invalidate the old shortcut.

<!-- manual: JADV-232 -->

For a separate native check, use a regular client as described in
[P233](#p233-check-the-native-account-desktop). Open **Status** and **Werte**.
Bind the confirmed weapon with **1 belegen**, select an eligible target and
press 1. Confirm the rank increase and the return of **1 belegen**. Bind the
new rank and change the equipped piece. Verify that pressing 1 has no effect
until the new source is bound. For the class shortcut repeat with **2 belegen**
and a confirmed change of specialization.

[JADV-232, JADV-233, JADV-245](SPECIFICATION.md#v2-server-foundation)

## P261 Check desktop account session recovery

Build the packages with the standard Maven package command and run the
isolated account and desktop probes.

```sh
scripts/check-local-accounts --desktop-session
scripts/check-personal-view-account --desktop
```

Expect `DESKTOP_SESSION_P261_OK offers=11 admin=name+race foreign-admission=denied`
and `DESKTOP_RECOVERY_P261_OK automatic=true cancel=sign-in ready-deadline=original reply-deadline=worker`.
The account probe keeps all eleven offers open simultaneously, rejects the
next offer, confirms one exact offer and checks the original possession
receipt after a lost reply and a process restart. The two signed-in accounts
exercise ordinary and administrative access. The desktop probe verifies the
endpoint errors, registration, voluntary password change, sign-out and
cancellation. At the original deadline, it lets a real transport finish
READY. A separate link can still redeem the ticket, proving the expired
client sent no resume request.
The deadline probe also delays the rendering step. It adopts a reply the
worker matched before expiry and rejects a reply matched at the cutoff.

<!-- manual: JADV-232 -->

In the [native account window](OPERATIONS.md#open-the-personal-account-window),
sign in on an isolated local server and enter the world. Interrupt only
that world connection. While the server still offers the original lease,
check the attempt and remaining seconds, then the restored figure and
“Sitzung wiederaufgenommen”. Repeat with an exact takeover from a second
client, and check that the first window briefly shows recovery, then the
failure and an enabled sign-in for the same endpoint. During an ongoing
recovery use **Abbrechen und neu anmelden** to return to sign-in immediately.
Check JADV-226, JADV-232 and JADV-246 with A-215.

## P262 Check graphical definitions and balancing

From the checkout root, build both packages with the project JDK. Run the
automated check and the ordinary account transport probe.

```sh
./mvnw -o -B -ntp package
scripts/check-world-editor
```

The definition tests verify inherited origin and reset, typed rename and
undo, a source conflict with no export, exact budget locks, and collision
for hit and corpse phases. Expect
`EDITOR_DEFINITION_ACCOUNT_P262_OK combat-action:warrior-strike` and
`EDITOR_DEFINITION_ISOLATION_P262_OK`. The chosen class, starter kit and
confirmed technique agree with a repeated seeded trial of the checked copy
and with the release confirmed by a separate ordinary account server.
The account server runs on its ordinary clock. It owns disposable accounts
and saves. The source and exported copy keep their bytes.
[JADV-239](SPECIFICATION.md#v2-server-foundation) · [A-216](ASSUMPTIONS.md#implementation-choices)

<!-- manual: JADV-239 -->

In a logged-in macOS arm64 desktop session, open the editor exercise.

```sh
scripts/world-folder graphical server/src/test/resources/editor-world
```

Open **Definitions and balancing…**, then **item:custom-blade** and
**item:practice-blade**. Reset the custom **name** and inspect the
effective name and its parent origin. Rename the parent, undo and redo
while keeping both tabs open. Select **npc:fox**, add the **species**
value `"wolf"`, then open **Balance and preview…**. Lock **behavior**
and **attackSpeed**, change **health** from 20 to 21, and apply the checked
100-point allocation. Lock the other available axes and try another
health value. Inspect the bounds diagnosis. Reload the checked allocation.
With **lookout**, class **WARRIOR**, **class-starter**, level 1 and seed
770, run the isolated trial. In the native animal window choose **HIT**
at 50% and inspect the ground line, occupied cell boundary and hit
marker. Use **DEAD** for an unoccupied cell, and try **FLYING** to see
the wolf's phase rejection. Export to an unused directory, open that copy
and verify the candidate through the ordinary account preview.
[JADV-239](SPECIFICATION.md#v2-server-foundation)

## P266 Check fields, life drain and aura sources

Run the targeted checks from the project root using JDK 25.

```sh
./mvnw -o -B -ntp -Dtest=CombatEffectsTest,CombatServiceTest,CareerServiceTest,AttributeContractTest,NativeDesktopTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Release a frost field at its initial target. Move that target out of the
center, open the gate and verify the next pulse still reaches the original
ground, including through the newly open line. The protected NPC keeps all
health. Closing the line to the original target or moving it under settlement
protection stops later pulses. When an aura and healing field pulse together,
the field reports only its own healing. Canceling or replacing its original
visit leaves the unpaid pulses unapplied. A shielded and reflecting target diverts part
of a drain spell to its protector. Check original health loss, absorption,
effective healing and the caster’s survival in the same step. Then travel
and restore two sources from the same caster and remove just the original
staff source before the next portable aura pulse.

[CareerServiceTest](../server/src/test/java/de/jadventure/application/world/CareerServiceTest.java)
checks the private wire projection, and
[NativeDesktopTest](../client/src/test/java/de/jadventure/client/NativeDesktopTest.java)
checks separate presentation and expiry of the source rows.

[JADV-225, JADV-227, JADV-245](SPECIFICATION.md#v2-server-foundation)

## P267 Check shared gathering and forge series

Build both packages with the project JDK from the checkout root and run
the isolated workshop probe.

```sh
./mvnw -o -B -ntp package
scripts/check-craft-account --series
```

[CraftServiceTest](../server/src/test/java/de/jadventure/application/world/CraftServiceTest.java)
races two visitors against one final source unit, loses the winner’s
commit response, and verifies that the private receipt, exact wear,
material and learning survive a restart. Separate checks reject lost
contact, a reserved tool and reduced capacity. Forge tests exercise
early requests, an incorrect cancellation and a valid retry, the retained
minimum training and teaching cap, and fresh material for each paid unit.

The packaged account check uses the generated contract over IPv4 loopback
with disposable snapshots. Expect `CRAFT_SERIES_P267_OK` and
`CRAFT_SERIES_RESTART_P267_OK`. The exhausted source and both original
receipts survive the process restart. The tested path is the packaged
account protocol.
[JADV-237](SPECIFICATION.md#v2-server-foundation) · [A-221](ASSUMPTIONS.md#implementation-choices)

## P265 Check faction conditions, prices and restitution

Run the focused checks from the V2 project root with the documented JDK.

```sh
./mvnw -o -B -ntp -Dtest=TradeServiceTest,QuestServiceTest,FactionReportsTest,AttributeContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Check JADV-231 and JADV-236 with A-219. One market has an ordinary charge,
a free member category and an exclusion that takes precedence at a higher
membership rank. Changing the owner's facts invalidates an existing cart.
A conflicting tied category cannot load. A withheld item and an unrepresentable
cart total produce separate failures. Two characters see different dialogue
choices and changing the eligible member's rank invalidates her old offer.

Two effective strikes against the same protected NPC produce one recognized
incident for the attacker. The other visitor sees no report. Book restitution
for one of two incidents. A lost acknowledgement and a restart preserve the
original order and debit. The owner's other incident and permanent standing
loss remain. Check private report and receipt operations through the generated
market messages. A payment closes only its exact original warrant.

Run `scripts/check-reference-world` from the freshly built package. The
confirmed Erlenbrunn turn-in grants membership rank one through the normal
account workflow, and the same character buys the exact shield at the
member price. The saved original quest receipt survives restart.

## P269 Check authenticated node control

Package the normal reactor with JDK 25 and run the disposable
PostgreSQL probe. The workstation supplies PostgreSQL and the selected
JDK keytool.

```sh
./mvnw -o -B -ntp package
scripts/check-node-control
```

Expect `NODE_CONTROL_P269_BOOKING_OK valid-peers same-receipt unlisted-denied lost-original-session`
and `NODE_CONTROL_P269_OK mutual-tls original-reservation fenced-source independent-play`.
Two packaged account processes open separate private listeners. The probe
checks both stable identities and area revisions. An unlisted certificate
and a stale request leave the database without an acknowledgment. The
authorized original and two repetitions return the same receipt and place.
The probe terminates only the source’s original PostgreSQL session. Its
private port reports the original scope as unavailable. The destination
rejects the old scope and permits independent account play and the
previously paid arrival. The probe also checks that disposable database,
bootstrap and store passphrases are absent from both server logs.

[JADV-226, JADV-242, JADV-243](SPECIFICATION.md#v2-server-foundation)

## P268 Check portable desktop images

Build the regular Maven packages, then use the image builder for each target.

```sh
./mvnw -o -B -ntp clean package
scripts/build-desktop-image --target macos-arm64
scripts/build-desktop-image --target linux-x64
scripts/build-desktop-image --target windows-x64
```

Compare the archive SHA-256 with its sidecar. Unpack each image on its
own platform into a path containing spaces. Run
`scripts/build-desktop-image --verify IMAGE` from the checkout and expect
`DESKTOP_IMAGE_OK` with the platform and runtime. Run
`python3 scripts/probes/DesktopImageCheck.py IMAGE` and expect
`P268_IMAGE_COMPLETENESS_OK omitted=7`. The probe removes required files
on a disposable copy, recalculates the image manifest and checks that
verification still refuses each omission. In the unpacked image,
run `jadventure --version` or `jadventure.cmd --version` with a search
path without Java. The printed runtime path belongs to the image.

<!-- manual: JADV-224 JADV-232 -->

Start `--meadow` from the image to open both disposable profiles. Check
two windows and close them separately. Run `scripts/check-local-meadow
--image IMAGE` from the checkout to repeat P230 with the image's launchers,
Java and server. The Windows probe records its separate limit for
signal-based shutdown recovery. Start `--account PORT PROFILE` against an
isolated account server and apply the relevant [P232](#p232-check-personal-sight-and-resynchronization)
and [P233](#p233-check-the-native-account-desktop) steps. `--check` drives
the SDL and OpenGL preview as a separate desktop check.

For Linux, clear `DISPLAY`, `WAYLAND_DISPLAY` and `SDL_VIDEODRIVER` before
starting `--check`. Expect exit status `2` and a diagnostic naming X11 or
Wayland. Repeat with a reachable display. Record the platform and graphics
backend for each run. Report a graphical runner gap with the attempted
step and its diagnostic. The private Windows Server 2022 runner used
Microsoft Hyper-V Video and failed to provide OpenGL 3.2 core. The two
Windows windows and account rendering require a capable graphical machine.
The Windows package and bundled runtime were verified on that runner.
Check JADV-224, JADV-232 and JADV-242 with A-222.

## P272 Check a quoted local passage

Build the regular packages with JDK 25. Run the existing free route and the
isolated paid variant through the normal generated account connection.

```sh
./mvnw -o -B -ntp clean package
scripts/check-local-accounts --travel
scripts/check-local-accounts --paid-travel
```

Expect `LOCAL_PASSAGE_P272_OK fare=4 original-receipt=retained response-loss=recovered`
and `LOCAL_PASSAGE_RESTART_P272_OK original-fare=4 original-arrival=confirmed`.
The paid variant seeds a disposable wallet, walks to the exit and confirms
the exact quote. The client closes its connection before consuming the reply.
Read the original fare and arrival after resuming and after restarting the server.

[TravelServiceTest](../server/src/test/java/de/jadventure/application/world/TravelServiceTest.java)
checks the required group and faction rank, the alternate named entry, superseded preview identities and the capacity of a fresh area load. It also checks the expired quote, the exact
original debit and the store acknowledgment lost after a successful batch.
The established free and cross-node scenarios remain in P240 and P251.

## P270 Check equipment upgrades and comparison

```sh
. ./.mvn/temurin.sh
./mvnw -o -B -ntp package
scripts/check-craft-account --equipment
```

The packaged account probe reports `EQUIPMENT_P270_OK` and
`EQUIPMENT_RESTART_P270_OK`. It forges an original, checks dormant native
and stone effects, fits two identified stones in turn and requires a fresh
replacement preview. After restarting with an offline factor and cost
curve it reads the same piece, gem, quality, allocated points and payment.

`WorldPublicationTest` rejects a missing cost during publication.
`CraftServiceTest` compares empty and occupied ring slots and exact one- and
two-hand replacements. `TradeServiceTest` checks private buyback at the
original price, preserving both exact pieces. The faction checks also deny
comparison for active warrants or excluded stock. `QuestServiceTest` proves
one original turn-in with both rank and equipment, including replay after
a lost reply and server restart.

[JADV-237](SPECIFICATION.md#v2-server-foundation) · [A-224](ASSUMPTIONS.md#implementation-choices)

## P271 Check clustered private runs

Run the dedicated probe from a packaged checkout.

```sh
scripts/check-cluster-runs
```

The probe uses two packaged account nodes, a disposable PostgreSQL cluster
and temporary mutual TLS identities. The east node has four available
instance places and the west node one. Two account connections send entry
for the same group. The pending result keeps the old visit. Both requests
choose the same east instance and share one group hold. Two places are
consumed and the third expires on the PostgreSQL clock. An unrelated profile
cannot enter the same instance.

The probe completes an authored stage through ordinary combat and observes
the shared gate open. Reassignment on the same living node invalidates
the still-connected old visit. A new visit restores the stage and gate.
The probe then ends that owning backend, rejects further
commands from that visit and confirms that the public source area still
answers. The operator reassigns the saved instance to the west node. The
original character reconnects there and retains the stage, gate and instance
ID. Expect `CLUSTER_RUN_P271_BOOKING_OK` and `CLUSTER_RUN_P271_OK`.
A separate fixture pauses its destination process, reserves two independent
starts and makes only the first saved instance unreadable. The second
start still becomes ready. After reassignment with the original process
still running, another loaded run confirms its own terminal marker on
time. Expect `CLUSTER_RUN_P271_ISOLATION_OK`.
Check JADV-213, JADV-234, JADV-235 and JADV-243 with A-225.

## P274 Check authored NPC hunt profiles

Build and run the packaged author tools from the project root.

```sh
./mvnw -o -B -ntp clean package
scripts/world-folder validate server/src/test/resources/npc-hunt-world
scripts/world-folder balance server/src/test/resources/npc-hunt-world server/src/test/resources/npc-hunt-world
scripts/world-folder fight server/src/test/resources/npc-hunt-world map:hunt-yard watch leader 4 23 1 bare WARRIOR
```

The balance report presents the same-level reference and effective values for
levels 2 through 6, with a behavior cost of 9 for the configured wolf.
Run the combat trial twice and compare the reports byte for byte. It uses the
normal registered behavior and combat service with a seeded placement draw.
In a disposable copy of the fixture, set `helpers` to `3` for the alpha.
Validation rejects `behavior.parameters.hunt.helpers`. Set `callRadius`
to `8` in the same copy with the original helper count. The behavior
allocation rejects the additional cost if it exceeds the budget. A `balance.health`
value of `90`, or an integer too large for the allowed range, identifies
`balance.health` before the complete budget is added.

`NpcWorldTest` checks the same application simulation using two instances.
A visible lawful opponent can draw a bounded call. Terrain and protection
exclude the other targets. The returning NPC waits for the checked cadence
and a free home. Reopening the saved area preserves the same actor UUID,
level, captured values and healing deadline before and at expiry. A second
reopen preserves and expires the same rest deadline. The other instance
keeps its own health, level and progress.

[JADV-228, JADV-239, JADV-245](SPECIFICATION.md#v2-server-foundation) · [A-228](ASSUMPTIONS.md#implementation-choices)

## P273 Check directional combat and trainer targets

<!-- doc: id=v2.directional-combat-check kind=procedure audience=tester -->
<!-- relates: JADV-225 JADV-233 JADV-239 JADV-245 -->

[JADV-225, JADV-233, JADV-239 and JADV-245](SPECIFICATION.md#v2-server-foundation)

Build from the project root and run the focused trainer and combat tests.

```sh
./mvnw -o -B -ntp -pl server -am   -Dtest=CareerServiceTest,CombatServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
```

The trainer cases complete all fifteen courses using separate private targets,
reject replaced interactions, early responses and an expired arcane cast.
Two different defender targets precede ten one-second protection steps. The
tests compare the confirmed possessions, experience and resources before and
after training. A different direction can only be activated after it is
learned. The private generated cue carries the exact response and target
identities with the original phase and interval.

Confirm that different mage schools can release independently, that replacing
one of two original weapons during preparation cancels the double strike, and
that each observer loses or keeps a concealed opponent according to their
distance. Group healing rereads membership for subsequent pulses. Sacrifice
leaves one health point at the permitted minimum. Recall consumes the original
eligible death offer once and revives at the checked cell.

Run `scripts/check-world-editor` against the fresh package. Expect
`EDITOR_P247_OK` for all five professions against the same placed opponent,
level, equipment and deterministic random input. The report includes the mean
and range of survival, duration, damage, protection and paid resources.

## P275 Check desktop trade, work and travel

```sh
. ./.mvn/temurin.sh
./mvnw -o -B -ntp package
scripts/check-desktop-transactions
scripts/check-desktop-transactions --push
```

The probe operates two independent native input controllers against the
real packaged account server using an offscreen renderer. It rejects a
stale mutually consented swap, confirms a new revision and checks both
exact possessions. It also executes merchant purchase, sale and buyback,
cancels one workshop reservation, forges another and makes a paid trip
to the actual new visit. The other figure cannot read the original journey.
`DesktopTransactionsTest` also checks the pending input lock and revocation
when the contact disappears. It also checks terminal arrival and refund
without an attached visit. Two separate Cocoa windows accepted synthetic
SDL input and rendered the checked market quote and workshop terms on the GPU.

`DESKTOP_TRANSACTIONS_P275_OK`

## P277 Check the protected local PostgreSQL profile

<!-- doc: id=v2.local-tls-check kind=procedure audience=tester -->
<!-- relates: JADV-226 JADV-232 JADV-242 -->

Build the local package. Use a running Docker Compose environment and run:

```sh
./mvnw -o -B -ntp clean package
scripts/check-local-tls
```

The disposable Compose project must keep both ports closed when the
database role is rejected or the world folder fails validation. Correct the
input and start the same project. Verify the HTTPS administration form
uses secure cookies and rejects a plain origin. The packaged Java client
must open the trusted WSS address and reject both a mismatched host and an
unselected server certificate before transmitting credentials. The packaged
runtime keeps the plain endpoint closed when the caller provides high-priority
external Quarkus configuration or a local configuration directory. Expect
`LOCAL_TLS_P277_CONFIGURATION_OK`.

Keep the same database volume while recreating its container. Confirm the
character, original acquisition receipt and exactly preserved arrival.
Restore to a separate empty database and confirm the same world fingerprint,
possession and journey. A changed snapshot with the same world fingerprint
must fail before the listener starts. Expect `LOCAL_TLS_P277_ADMIN_HTTPS_OK`, two
`LOCAL_TLS_P277_REJECTED` lines and `LOCAL_TLS_P277_OK`.

Check JADV-226, JADV-232 and JADV-242 with A-231.

## P276 Check cluster maintenance and recovery

From the built project, run `scripts/check-cluster-maintenance` with the
PostgreSQL client and server binaries on `PATH`. The script starts two
packaged nodes and private account clients using its own temporary database,
TLS identities and test accounts.

The account clients compete for a single merchant stock piece, retain the
winning receipt and leave a paid trip pending. They observe announcement
and cutoff. They attempt a fresh named paid departure, merchant sale and
restitution payment and recover the earlier merchant and restitution
receipts while booking is closed. A backup fails while runtime sessions or the unsettled journey
remain. After reassigning the destination and stopping and restarting both
nodes, the original travel order settles and the original buyer keeps the
same piece and balance. The follow-up order takes effect once. An empty
database restore preserves those receipts, the world fingerprint and
character ownership.

The probe exports a stopped detached area containing a saved open gate.
A mismatched content fingerprint leaves the source available for a
correct transfer. The intended target receives a higher assignment revision
and sees the open gate through the ordinary account path. The sealed source
cannot be reassigned or started. Repeating the import returns its original
receipt without changing the live target revision.

Expect the phase markers `CLUSTER_MAINTENANCE_P276_RESTORE_OK` and
`CLUSTER_MAINTENANCE_P276_OK`. Check JADV-230, JADV-231, JADV-242 and
JADV-243 with A-230.

## P278 Check boss encounters

Run the private-run scenarios and saved attribute fixture from the project root.

```sh
./mvnw -o -B -ntp -pl server -am   -Dtest=RunServiceTest,AttributeContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```

A staff attack opens each of the open, local and instance-wide variants
after its confirmed hit. The instance-wide lock rejects a new participant
and keeps the original character eligible to reconnect. The local variant
closes only its own gate and waits if a loose piece occupies its cell.
Two summon slots confirm their distinct UUIDs,
parent-relative appearance and identity across restart. At the saved quiet
deadline with a living visitor outside the battle footprint verify return of the original boss, reuse of previously summoned
bodies in a fresh attempt, or replacement of the precise boss body. The
independent authored helper remains present in all three cases. A valid
combat recall at the body holds off a reset even when the ordinary start
is outside the battle. Revoking the group makes the recall unusable and
the quiet deadline starts again.

For a packaged local account check, build with `./mvnw -o -B -ntp clean package`
and run `scripts/check-private-run-account boss`. The real attack closes the
shared gate and both summons appear in order. The restarted server restores
the same attempt and independent bodies. Expect `BOSS_ACCOUNT_P278_STARTED`,
`BOSS_ACCOUNT_P278_RESTORED` and `BOSS_ACCOUNT_P278_OK`.

Reject the first attempt write before commit. The next phase retains the
original hit time and confirms the same hit without dealing further damage.

A summon’s own defeat issues no victory award. A lost answer to the
original boss victory followed by restart returns the first receipt,
the confirmed stage and the exact bounded bonus once.

[JADV-228, JADV-229, JADV-235](SPECIFICATION.md#v2-server-foundation) · [A-232](ASSUMPTIONS.md#implementation-choices)

## P279 Check staged delivery and the two meadow contacts

<!-- doc: id=v2.staged-delivery-check kind=procedure audience=tester -->
<!-- relates: JADV-227 JADV-236 JADV-238 -->

Build the local package with `./mvnw -o -B -ntp clean package` and run
`scripts/check-reference-world`. Start two accounts in the shared meadow.
Give each account its own original letter, record both at the smith and win
the qualifying mill encounter. Claim each original piece. Let the first
character deliver and collect the village payout at the smith and the
second at the farmer. Verify neither can read the other's receipt. Restart
the process, enter with each original account and compare the two payout
receipts and their original contacts. Expect `REFERENCE_DELIVERY_P279_OK`
and `REFERENCE_WORLD_RESTART_OK`.

In `QuestServiceTest`, exercise the two-piece quota with the first piece
stored, a late effective witness with zero ordinary loot, the exclusive
deadline, and a pre-existing accepted edition. Check JADV-227, JADV-236
and JADV-238 with A-233.

## P280 Check weighted personal loot and collection

```sh
./mvnw -o -B -ntp -pl server -am   -Dtest=NpcLootTest,RewardServiceTest,AttributeContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Check explicit zero and empty quality weights and rejection of an
incomplete table. One selected grade yields only a compatible weighted
variant. A personal floor can decline optional equipment and only the
first eligible circle receives the bounded waiver. The ordinary admission
window ends after relative step 19. The open dragon case permits a later
effective hostile circle. An explicitly eligible nearby group member can
earn a share and a retired account character is excluded before payment.

A late quest-only fighter earns the exact permanent original and can
complete the accepted quest with it. An ordinary claim expires after
seven days. Lost victory and collection answers preserve exact pieces
and their copper and experience after restarting. The first collection
delivers ten pieces and retains its follow-up hint. The next successful
collection clears it when exhausted. A foreign receipt remains
unavailable. The full-wallet scenario still confirms both participants'
experience and puts eligible copper into the other wallet.

[JADV-229, JADV-236](SPECIFICATION.md#v2-server-foundation) · [A-234](ASSUMPTIONS.md#implementation-choices)

## P281 Check desktop class, training and personal loot

<!-- doc: id=v2.desktop-progression-check kind=procedure audience=tester -->
<!-- relates: JADV-229 JADV-232 JADV-233 -->

From the built project root run the same native tools using the checked
packaged server with both observation profiles.

```sh
. ./.mvn/temurin.sh
./mvnw -o -B -ntp package
scripts/check-desktop-progression
scripts/check-desktop-progression --push
```

The fixture gives an original classless figure enough experience for level
ten. The offscreen native client opens **Klasse** through **Ansicht** and reads
the mage starter wand and study paths before confirming. Verify the exact
personal equipped wand, level ten, one spent point and the announced arcane
cast before its authorized interruption. Training and activation are separate.
Look for `DESKTOP_PROGRESSION_P281_CAREER_OK`.

`DesktopCareerTest` verifies an obsolete point version and an unreadable
response withdraw the older proposal and action grants. The grants return
after readable status and a newer personal combat frame.

The second part opens **Beute** on the owner and an independent figure.
Check the eleven prebooked original claims, 37 copper and 4,500 experience.
The scripted native collection checks the first ten claims, withholds the
already booked reply before it reaches the desktop model, interrupts its
connection and repeats the same order after automatic recovery. The original receipt contains the same ten IDs and its rest
hint. The next list retains the hint while the last claim is still open.
Collect that exact claim with a new order and confirm the hint clears. The other
profile sees neither the original claims nor the receipt. Expect
`DESKTOP_PROGRESSION_P281_LOOT_OK`. `DesktopLootTest` checks missing receipts,
pending retries and the ordered replacement of the confirmed rest hint.

---

[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Guide index](README.md)
