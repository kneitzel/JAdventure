[![UK](images/uk.png) English](ACCEPTANCE.md) · [![DE](images/de.png) Deutsch](ACCEPTANCE_de.md) · [Guide index](README.md)

# Test the shared world

Use two game windows to check that both players see the same world, each item has one owner or ground location, and progress survives a restart. Use the boxes to record your own observations.

## Preparation

Use [isolated worlds](OPERATIONS.md#fresh-world). Start P1–P3 in world A, P4 in B, P5–P7 in C. Stop each world before using the same port again. Keep C for the restart. [Automated evidence](VERIFICATION.md) names the matching methods. The shell checks use port 8877. Unless specified otherwise, keep both profiles connected during each observation.

## Test cases

1. [P1 Connection](#p1-connection)
2. [P2 Travel](#p2-travel)
3. [P3 Dragon](#p3-dragon)
4. [P4 Competing pickup](#p4-competing-pickup)
5. [P5 Gear and reconnect](#p5-gear-and-reconnect)
6. [P6 Appearance](#p6-appearance)
7. [P7 Restart](#p7-restart)
8. [P8 Respawn](#p8-respawn)
9. [P9 Mill road](#p9-mill-road)
10. [P10 World editor](#p10-world-editor)
11. [P11 Part editor](#p11-part-editor)

### P1 Connection

- [ ] **JADV-06, 07, 20 · A-01, 02, 08.** Start both profiles. See each other and “2 von 2 online”. Check `lsof -nP -iTCP:8877` per [health check](OPERATIONS.md#health-check). Open a third client using [separate processes](OPERATIONS.md#separate-processes) on the same address and choose Robin. Expect rejection with both original sessions intact. Close the third window.

### P2 Travel

- [ ] **JADV-08–10 · A-03.** Click past the rocks, switch to **Laufen** en route and change direction. Both windows should agree on the endpoint. Click in the middle of the pond. Expect “Ziel nicht erreichbar” and no entry into the water.

### P3 Dragon

- [ ] **JADV-11, 12 · A-03, 04.** Observe at least one full cycle, about 22 seconds with the zone occupied. Cross its path with both actors, including during flight. Expect a detour, wait or cancellation. Fire causes no damage. Visual wing overlap is allowed. Use [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) for exact separation between ticks.

### P4 Competing pickup

- [ ] **JADV-14–16 · A-05, 06.** In B send both actors to the shield before either arrives. Exactly one profile gets it. Both see four ground items. The loser sees “Bereits aufgenommen” if the request reached the server. If the drop was already gone before the second click, repeat in a fresh B. [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) covers repeated IDs and attempts to equip another player’s item.

### P5 Gear and reconnect

- [ ] **JADV-07, 13–19 · A-05–07.** In fresh C use Robin for all pickups and Mira as observer. Follow each row. Count unique pieces, not occupied slots. Mira’s private inventory stays empty.

| Robin’s action | Ground | Inventory | Equipped |
| --- | ---: | ---: | ---: |
| Enter the world | 5 | 0 | 0 |
| Collect all five without equipping | 0 | 5 | 0 |
| Equip both armour parts, sword and shield | 0 | 1 | 4 |
| Equip the greatsword | 0 | 2 | 3 |
| Unequip via **Nebenhand** | 0 | 3 | 2 |
| Sign out and re-enter | 0 | 3 | 2 |

- [ ] Compare [the two-handed view](images/zweihand.png). Both slots show one sword. When Robin signs out the actor disappears for Mira. Rejoining restores possessions with no pending journey.

### P6 Appearance

- [ ] **JADV-13, 18, 19 · A-04, 07.** Attack and block with empty hands, shield, sword, sword plus shield and greatsword. Observe the hands in both windows. The dragon keeps its routine. For the [colour experiment](DEVELOPMENT.md#edit-a-colour-without-rebuilding), free Robin first, keep the same save and use the matching port. Only the modified installation should show the blue top when armour is off.

### P7 Restart

- [ ] **JADV-17 · A-05.** In C equip both armour pieces and the shield, leave the main hand empty. Close both windows. Wait for shutdown. Restart C with the exact same directory. Expect 0 ground items, 2 carried swords and 3 worn pieces. Check the previous position or nearest free point. For an independent copy follow [recovery](OPERATIONS.md#save-and-recovery).

### P8 Respawn

- [ ] **JADV-25–27 · A-06, A-09, A-10.** Start the [two-shield example](OPERATIONS.md#fresh-world) with an empty directory. Collect the western shield twice, waiting three seconds. Compare the two inventory rows and their IDs. Equip each in turn. The other returns to inventory. Mira sees one equipped shield and no private inventory. The eastern offer stays empty once taken.
- [ ] Use [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) for loose-item CRUD, failed writes, migration and restart. For the automated two-window check after building, run this from the project root.

```sh
JADV_TEST_PORT=21786 JADV_TEST_RESPAWN=1 scripts/check-play
```

### P9 Mill road

- [ ] **JADV-28–30 · A-11, A-12.** Open [Muehlenweg.command](../Muehlenweg.command) on port 8878. Zoom out. Click the middle of the trail between Robin and the sign at (12.5, 12.5). Expect “Ziel nicht erreichbar” with no visible obstacle. Click just before the bridge at (15, 12.5). Watch the detour in both windows. Take the shield across the river. Expect another after five seconds.
- [ ] Close both windows, run `./Muehlenweg.command frei` and repeat. Robin can stop at the middle and walk straight ahead. Check independent saves and resumption with [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java). Run both graphical checks after building.

```sh
JADV_TEST_PORT=21785 JADV_TEST_LEVEL=gesperrt scripts/check-play
JADV_TEST_PORT=21784 JADV_TEST_LEVEL=frei scripts/check-play
```

### P10 World editor

- [ ] **JADV-31–33 · A-13, A-14.** Open [Editor.command](../Editor.command). Replace the lower left forest with grass, undo and redo. Switch levels. Both show the changed map. In `gesperrt` move Robin by one field. The start in `frei` stays in place. Add a timed site and an invisible solid object.
- [ ] Place a start inside the barrier. Saving must fail and leave the previous file intact. Move it onto dry ground. Save a copy, reopen it and [start the game](OPERATIONS.md#start) with this copy. Check the start, item and invisible detour. In **Neue Karte** set all three starts and confirm that the previous map remains available via the level selector.
- [ ] After a full build, run both checks below. [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) works on a temporary copy. Check native file dialogs manually.

```sh
./mvnw -pl client -am test -Dgroups=JADV-31,JADV-32,JADV-33
scripts/check-editor
```

### P11 Part editor

- [ ] **JADV-34–36 · A-15, A-16.** Open [Editor.command](../Editor.command). Choose **＋ Neu** under **Bauteile**, name a 5 × 5 part `waldsteg` and paint a stream across grass. Undo and redo the stroke. Put a path and a bridge across the stream. Add a pine, a one-time sword and a shield with a twelve-second delay.
- [ ] Move the shield into the water. Confirm the warning and move it back onto the path. Apply and place the part twice, clear of the starts. Save a copy and reopen it. Check the two swords and shields. Change the part under its own ID, undo once and check both uses. Repeat under a new ID and verify the original stays intact. Cancel another change.
- [ ] Run both checks after building. [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java) checks pickup, independent restocking across a restart and preservation of the file when a neighbouring part blocks a site.

```sh
./mvnw -pl client -am test -Dgroups=JADV-34,JADV-35,JADV-36
scripts/check-editor
```

## Contributor check for automated review

This repository check is separate from the gameplay rules and assumptions. In Actions run Sol PR review on the default branch with blank inputs. Expect a successful model check. Open a PR, verify a review on the exact head, push a correction and verify that the previous status cannot satisfy the new commit. Resolve accepted findings manually. Record the SHA, review and any skipped checks. A failed review must block merge once enforced. See the [workflow instructions](../.github/codex/README.md). Never include saves, private data or unapproved third-party material in a patch. This check grants no source, package or release approval.

Check [Build and verify](../.github/workflows/build.yml) on each PR into `main`. On Linux verify both guides, the input checksums and the rights checker tests. On macOS ARM64 verify the Maven build, unit and server integration tests, packaged dependencies and notices. Expect **CI Quality Gate** to pass only when both jobs succeed. Update the branch if `main` advances. A new push replaces the previous PR run. No game packages are published. The GUI checks above remain separate.

SOL-1. From the project root run `python3 -IB .github/codex/test_review.py`. Check a PR larger than 500,000 bytes including a file with no GitHub patch. On the first review compare the file count from `git diff --shortstat BASE...HEAD` with the count in the final review. Substitute the two commit IDs. Check the head ID and compare the part count with the preparation log and the completed parts. Look for individual findings in the earlier review groups. When GitHub rejects inline positions, check the review text for file and line. An incomplete part, a changed commit or a failed publication must prevent success.

SOL-3. Publish a first review, then change a single method. Check the previous summary SHA and the head against `git diff PREVIOUS HEAD`. Only new edits may receive findings. Nearby lines and direct call examples provide context. Retry without changing the head and expect zero parts. Interrupt a review and push a second change. Both unreviewed changes must be covered together. Rebase onto a target change in an unrelated file and check that it stays out. Check deletion reports against the previous SHA. Reject a changed checkpoint before publication.

SOL-2. Run the same offline tests. Simulate 220 candidates and one rejected mutation at position 52. Expect 219 closures and a failed job. Retry only `resolve` on the same head. Expect one closure and 219 skips without a model call. Check the log for reasons. A reply, a current position or a foreign author prevents closure. A changed head stops further writes. With an approved live run, compare the published count with the job log and verify remaining conversations on the PR. At 6,001 candidates verify that retrying offset 6,000 checks only the last ID. Missing outputs or excess payload must fail before any resolution. Excess payload must also prevent partial publication. Simulate a rate limit with several slices. The active job must wait through the cooldown before failing and releasing its slot. A single slice stops immediately.

## Record your review

Use one row per check. Mark it passed, failed or not run. An open question belongs with the assumption or rule it affects.

| Test case | Version, host, date | Initial state and action | Expected / observed | Evidence and verdict |
| --- | --- | --- | --- | --- |
| | | | | |

---

[Guide index](README.md) · [![UK](images/uk.png) English](ACCEPTANCE.md) · [![DE](images/de.png) Deutsch](ACCEPTANCE_de.md)
