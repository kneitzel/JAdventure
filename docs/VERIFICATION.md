[![UK](images/uk.png) English](VERIFICATION.md) · [![DE](images/de.png) Deutsch](VERIFICATION_de.md) · [Guide index](README.md)

# Evidence by rule

Each row names the assertion to inspect. Use [P1–P11](ACCEPTANCE.md) to reproduce player-visible behaviour and the [build commands](DEVELOPMENT.md#checks) for test reports. “Complete” is confined to the stated local outcome. A broader visual, security or platform claim needs separate evidence.

## Contents

1. [Assessments](#assessments)
2. [Verification by rule](#verification-by-rule)
3. [Limits](#limits)

## Assessments

**SOL-3 · Repository review.** The offline [review tests](../.github/codex/test_review.py) passed. ScopeTest checks repeat pushes, previous summaries, rebases, changed lines and direct calls. WorkflowTest rejects a changed checkpoint before the next write and verifies deletion reports. The [live procedure](ACCEPTANCE.md) also checks the actual PR and its GitHub status. Text matching cannot identify every indirect caller.

### Shared meadow

Use the method name in the linked source. Method names identify the assertion. The last column identifies complementary checks or limits.

| Case | Status | Outcome | Evidence | Scope |
| --- | --- | --- | --- | --- |
| JADV-06/A | Complete | `twoClientsRaceForOneShield` rejects a duplicate Robin while both original peers are present. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P1, local names only |
| JADV-07/A | Complete | `exploreEquipReconnectAndRestart` checks the observer’s empty inventory, shared ground and departure. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P1, P5 |
| JADV-08/A | Complete | `allFivePickupsHaveSafeApproaches` reaches the five pickup areas. | [NavigationTest](../world/src/test/java/de/jadventure/world/NavigationTest.java) | P2, inspect camera separately |
| JADV-09/A | Complete | `exploreEquipReconnectAndRestart` rejects the pond, redirects and compares final coordinates at both peers. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P2, swept paths below |
| JADV-10/A | Complete | `movementHasOneAuthoritativeDestination` measures 0.12 then 0.24 units per step, same target and idle preview. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P2 |
| JADV-11/A | Complete | `allDragonPhasesAndContinuousCollisionSafety` sees four phases and a stationary fire phase. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P3, model tested separately |
| JADV-12/A | Complete | The same method checks swept pair distances over 1,600 steps. `occupiedGoalAndRejoin` covers persistent blockage. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P3, sampled paths |
| JADV-13/A | Complete | `gripsMatchAnimatedHands` checks moving wrists and weapon anchors. `gestures` compares observer actions and equipment. | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) | P5, P6 and [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-14/A | Complete | `twoClientsRaceForOneShield` finds exactly one winner, the loser’s notice and four remaining drops. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P4 |
| JADV-15/A | Complete | `verifyLocations` checks uniqueness across both profiles. `onlyOnePlayerCanClaimTheSameShield` repeats a request. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P4, P5 |
| JADV-16/A | Complete | `equipmentIsAtomicAndSurvivesRestart` checks displacement in both directions. The UI driver releases via off hand. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P5, [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-17/A | Complete | `exploreEquipReconnectAndRestart` starts a second process and compares saved position, ground, shield and backpack. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P7, orderly stop |
| JADV-17/B | Complete | `saveIsExclusiveAndFailsClosed` rejects concurrent writers, checks a failed write preserves inventory and keeps invalid input intact. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | No power-loss test |
| JADV-18/A | Complete | `overrideOneGarment` checks colour, texture, fallback and unchanged parts. `dragonMovesAndLands` checks flight and breath geometry. | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) | P6 |
| JADV-19/A | Complete | `groundAndClothingResourcesFit` checks seven garment groups per set and five normalized ground models. | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) | P5, P6 |
| JADV-20/A | Complete | `twoClientsRaceForOneShield` connects two peers to the packaged server. Inspect `Hub.receive` for the local method call. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P1, manual socket count |
| JADV-25/A | Complete | Two distinct shields swap correctly. Private items stay hidden. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P8 · `timedOfferHasIndependentIdentity` |
| JADV-25/B | Complete | Old ownership, replies and instance IDs persist through upgrade and restart. | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) | `upgradeLegacySave` |
| JADV-26/A | Complete | Loose items survive edits and restart. Failed writes preserve the old state. | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) | P8 · `crudAndRollback`, `snapshotBudget` |
| JADV-27/A | Complete | One offer at the deadline, including after downtime. No replay duplicates. | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) | P8 · `exactDeadlineAndTwoShields`, `catchUpBeforeEntry`, `failedPickupAndRespawn` |
| JADV-28/A | Complete | Two levels share one raster. Parts repeat at translated coordinates. Invalid references fail. | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java) | P9 · `stamps`, `rejectsBrokenWorld` |
| JADV-29/A | Complete | Identity, ownership and refill survive restart independently. A different level cannot overwrite the save. | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java) | P9 · `independentInstances`, `previousSave` |
| JADV-30/A | Complete | The public map omits the barrier. A blocked click fails and Robin reaches the shield by detour. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P9 · `millRoad`, `LevelTest.flagsAreIndependent`, `LevelTest.clearance` |
| JADV-31/A | Complete | Click placement, undo, redo and a new map reach the server loader. | [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) | P10 · `main`, `WorldDraftTest.paint` |
| JADV-32/A | Complete | Starts, hidden barriers and timers survive saving. Sibling starts stay put. | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java) | P10 · `sibling`, `newLevel` |
| JADV-33/A | Complete | Invalid drafts preserve the target bytes. Valid output opens in a zone. | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java) | P10 · `validateEveryLevel`, `newLevel` |
| JADV-34/A | Complete | A stroke, resize and reload preserve the intended cells. | [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) | P11 · `parts`, `strokeAndResize` |
| JADV-35/A | Complete | Each placement has its own items after pickup and restart. Blocked sites fail validation. | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java) | P11 · `placements`, `repeatedSites`, `invalidWorld` |
| JADV-36/A | Complete | Shared edits, copy, cancel and undo preserve independent drafts. | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java) | P11 · `reuseAndCopy`, `parts` |

## Verification by rule

### Drachenwiese

| Rule | Implementation | Additional evidence |
| --- | --- | --- |
| JADV-06 | [Hub](../server/src/main/java/org/jadv/server/Hub.java), [Adventure](../client/src/main/java/org/jadv/client/Adventure.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-07 | [Hub](../server/src/main/java/org/jadv/server/Hub.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Link](../client/src/main/java/org/jadv/client/Link.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) |
| JADV-08 | [Field](../client/src/main/java/org/jadv/client/Field.java), [Meadow](../client/src/main/java/org/jadv/client/terrain/Meadow.java), [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java) | [NavigationTest](../world/src/test/java/de/jadventure/world/NavigationTest.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-09 | [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Field](../client/src/main/java/org/jadv/client/Field.java) | [NavigationTest](../world/src/test/java/de/jadventure/world/NavigationTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-10 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Hero](../client/src/main/java/org/jadv/client/model/Hero.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-11 | [Hatchling](../world/src/main/java/de/jadventure/world/Hatchling.java), [Dragon](../client/src/main/java/org/jadv/client/model/Dragon.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) |
| JADV-12 | [Body](../world/src/main/java/de/jadventure/world/Body.java), [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [NavigationTest](../world/src/test/java/de/jadventure/world/NavigationTest.java) |
| JADV-13 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Hero](../client/src/main/java/org/jadv/client/model/Hero.java) | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-14 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Field](../client/src/main/java/org/jadv/client/Field.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) |
| JADV-15 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java), [Controls](../client/src/main/java/org/jadv/client/Controls.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-16 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Controls](../client/src/main/java/org/jadv/client/Controls.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-17 | [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-18 | [Asset](../client/src/main/java/org/jadv/client/model/Asset.java), [Figures](../client/src/main/java/org/jadv/client/model/Figures.java) | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) |
| JADV-19 | [Game](../protocol/src/main/java/org/jadv/protocol/Game.java), [Asset](../client/src/main/java/org/jadv/client/model/Asset.java), [Field](../client/src/main/java/org/jadv/client/Field.java) | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-20 | [Hub](../server/src/main/java/org/jadv/server/Hub.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Link](../client/src/main/java/org/jadv/client/Link.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-25 | [ItemInstance](../world/src/main/java/de/jadventure/world/ItemInstance.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-26 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java) | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) |
| JADV-27 | [ItemSpawn](../world/src/main/java/de/jadventure/world/ItemSpawn.java), [ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java), [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java) | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-28 | [WorldCatalog](../world/src/main/java/de/jadventure/world/WorldCatalog.java), [LevelDefinition](../world/src/main/java/de/jadventure/world/LevelDefinition.java) | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-29 | [LevelInstance](../world/src/main/java/de/jadventure/world/LevelInstance.java), [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-30 | [LevelDefinition](../world/src/main/java/de/jadventure/world/LevelDefinition.java), [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-31 | [Atlas](../client/src/main/java/org/jadv/client/editor/Atlas.java), [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java), [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-32 | [Forms](../client/src/main/java/org/jadv/client/editor/Forms.java), [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java), [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-33 | [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java), [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-34 | [PartEditor](../client/src/main/java/org/jadv/client/editor/PartEditor.java), [PartCanvas](../client/src/main/java/org/jadv/client/editor/PartCanvas.java), [PartDraft](../client/src/main/java/org/jadv/client/editor/PartDraft.java) | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-35 | [WorldCatalog](../world/src/main/java/de/jadventure/world/WorldCatalog.java), [PartDraft](../client/src/main/java/org/jadv/client/editor/PartDraft.java), [PartEditor](../client/src/main/java/org/jadv/client/editor/PartEditor.java) | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-36 | [PartEditor](../client/src/main/java/org/jadv/client/editor/PartEditor.java), [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java), [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |

## Limits

The current full suite has four navigation, six zone, seven item, six level, nine editor, four model and four external network tests. `sweepAndBodyWidthMatter`, `impenetrableBarrier` and `stopOnAccessibleSide` exercise narrow gaps, barriers and a reachable side. The additional JavaFX driver clicks through Robin’s window and records screenshots while Mira runs separately. The network test checks the data delivered to an observer. Neither compares every rendered pixel in both windows. Inspect [the initial scene](images/drachenwiese.png) and [the hand change](images/zweihand.png) manually. Playability under load, other platforms, public access and JADV-21–24 remain untested.

---

[Guide index](README.md) · [![UK](images/uk.png) English](VERIFICATION.md) · [![DE](images/de.png) Deutsch](VERIFICATION_de.md)
