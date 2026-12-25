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
12. [P12 Database](#p12-database)
13. [P13 Accounts](#p13-accounts)
14. [P14 Sessions](#p14-sessions)
15. [P15 Browser](#p15-browser)
16. [P16 Administration](#p16-administration)
17. [P17 Protobuf](#p17-protobuf)
18. [P18 JavaFX](#p18-javafx)
19. [P19 Sessions](#p19-sessions)
20. [P20 H2 PostgreSQL](#p20-h2-postgresql)
21. [P21 Docking](#p21-docking)
22. [P22 Tools](#p22-tools)
23. [P23 Layout](#p23-layout)
24. [P24 Displays](#p24-displays)
25. [P25 Characters](#p25-characters)
26. [P26 Character protocol](#p26-character-protocol)
27. [P27 Character picker](#p27-character-picker)
28. [P28 World entry](#p28-world-entry)
29. [P29 Ownership](#p29-ownership)
30. [P30 Deletion](#p30-deletion)
31. [P31 Account world](#p31-account-world)
32. [P32 Landing](#p32-landing)
33. [P33 Sequence gaps](#p33-sequence-gaps)
34. [P34 Group selection](#p34-group-selection)
35. [P35 Shared meadow](#p35-shared-meadow)
36. [P36 Reference grid](#p36-reference-grid)
37. [P37 Reference travel](#p37-reference-travel)
38. [P38 Free camera](#p38-free-camera)
39. [P39 Village to dragon](#p39-village-to-dragon)
40. [P40 Sight lines](#p40-sight-lines)
41. [P41 Separate observers](#p41-separate-observers)
42. [P42 Personal terrain](#p42-personal-terrain)
43. [P43 Explore from a second profile](#p43-explore-from-a-second-profile)
44. [P44 Travel into darkness](#p44-travel-into-darkness)
45. [P45 Crossing after reconnect](#p45-crossing-after-reconnect)
46. [P46 Wizard access](#p46-wizard-access)
47. [P47 Direct interventions](#p47-direct-interventions)
48. [P48 Wizard window](#p48-wizard-window)
49. [P49 Wizard regression](#p49-wizard-regression)
50. [P50 Draft isolation](#p50-draft-isolation)
51. [P51 Atomic edits](#p51-atomic-edits)
52. [P52 Online editing](#p52-online-editing)
53. [P53 Editor regression](#p53-editor-regression)
54. [P54 Terrain versions](#p54-terrain-versions)
55. [P55 Texture checks](#p55-texture-checks)
56. [P56 Terrain palette](#p56-terrain-palette)
57. [P57 Material regression](#p57-material-regression)
58. [P58 Controlled stop](#p58-controlled-stop)
59. [P59 Combined load](#p59-combined-load)
60. [P60 Recovery](#p60-recovery)
61. [P61 Local operation](#p61-local-operation)
62. [P62 Connection pool](#p62-connection-pool)
63. [P63 Concurrent login](#p63-concurrent-login)
64. [P64 Login errors](#p64-login-errors)
65. [P65 Group failure](#p65-group-failure)
66. [P66 Property editions](#p66-property-editions)
67. [P67 Item migration](#p67-item-migration)
68. [P68 Inventory receipts](#p68-inventory-receipts)
69. [P69 Private resync](#p69-private-resync)
70. [P70 Server events](#p70-server-events)
71. [P71 Visitor conditions](#p71-visitor-conditions)
72. [P72 Village smith](#p72-village-smith)
73. [P73 Stack quantities](#p73-stack-quantities)
74. [P74 Bags and sets](#p74-bags-and-sets)
75. [P75 Effective values](#p75-effective-values)
76. [P76 Timed effects](#p76-timed-effects)
77. [P77 Item variants](#p77-item-variants)
78. [P78 Ground and storage](#p78-ground-and-storage)
79. [P79 Personal tools](#p79-personal-tools)
80. [P80 Adventure groups](#p80-adventure-groups)
81. [P81 Group visibility](#p81-group-visibility)
82. [P82 Live chat](#p82-live-chat)
83. [P83 Local travel](#p83-local-travel)
84. [P84 Target and focus](#p84-target-and-focus)
85. [P85 Weapon timing](#p85-weapon-timing)
86. [P86 Ability sources](#p86-ability-sources)
87. [P87 Damage components](#p87-damage-components)
88. [P88 Simultaneous healing](#p88-simultaneous-healing)
89. [P89 Spell release](#p89-spell-release)
90. [P90 Combat participation](#p90-combat-participation)
91. [P91 NPC threat](#p91-npc-threat)
92. [P92 Boss attempts](#p92-boss-attempts)
93. [P93 Combat display](#p93-combat-display)
94. [P94 Death and recovery](#p94-death-and-recovery)
95. [P95 Contribution and eligibility](#p95-contribution-and-eligibility)
96. [P96 Personal advancement](#p96-personal-advancement)
97. [P97 Quality and opt out](#p97-quality-and-opt-out)
98. [P98 Victory and collection](#p98-victory-and-collection)
99. [P99 Choosing a class](#p99-choosing-a-class)
100. [P100 Warrior combat](#p100-warrior-combat)
101. [P101 Mage schools](#p101-mage-schools)
102. [P102 Priest and recall](#p102-priest-and-recall)
103. [P103 Rogue and ammunition](#p103-rogue-and-ammunition)
104. [P104 Paladin and auras](#p104-paladin-and-auras)
105. [P105 Class comparison](#p105-class-comparison)
106. [P106 Prices and purse](#p106-prices-and-purse)
107. [P107 Merchant cart](#p107-merchant-cart)
108. [P108 Personal buyback](#p108-personal-buyback)
109. [P109 Direct exchange](#p109-direct-exchange)
110. [P110 Training and gathering](#p110-training-and-gathering)
111. [P111 Work at the forge](#p111-work-at-the-forge)
112. [P112 Continuity across ownership changes](#p112-continuity-across-ownership-changes)
113. [P113 Directed service access](#p113-directed-service-access)
114. [P114 Personal quest history](#p114-personal-quest-history)
115. [P115 Farmer conversations](#p115-farmer-conversations)
116. [P116 Shared discoveries](#p116-shared-discoveries)
117. [P117 Daily deliveries](#p117-daily-deliveries)
118. [P118 Local restitution](#p118-local-restitution)
119. [P119 Private journal](#p119-private-journal)
120. [P120 Learning a specialisation](#p120-learning-a-specialisation)
121. [P121 Editing definitions](#p121-editing-definitions)
122. [P122 Connected rule forms](#p122-connected-rule-forms)
123. [P123 Isolated preview and exchange](#p123-isolated-preview-and-exchange)
124. [P124 Atomic publication and restoration](#p124-atomic-publication-and-restoration)
125. [P125 The meadow adventure](#p125-the-meadow-adventure)
126. [P126 Audited corrections](#p126-audited-corrections)
127. [P127 Controlled shutdown and recovery](#p127-controlled-shutdown-and-recovery)
128. [P128 Role playing load tests](#p128-role-playing-load-tests)
129. [P129 Complete local rehearsal](#p129-complete-local-rehearsal)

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

### P12 Database

JADV-41, JADV-43, A-17. Run the [two-profile check](DEVELOPMENT.md#schema-migrations) with disposable data. Expect seven DatabaseIT cases, none skipped. Check each schema version once and the committed test row after restart, no rows from the failed write, and identical meadow bytes. A future version and a closed PostgreSQL port must prevent startup. [Repeat the operator steps](OPERATIONS.md#database-profiles). Verify the protocol login with the test account. Check the two columns sent and id in that order after restarting at schema 36. Reject URL overrides of credentials and connectTimeout. Check that the empty-cluster test also detects a PostgreSQL large object.

### P13 Accounts

JADV-37–39, A-18. Run P12. The two simultaneous creators must produce one admin and one terminal output. Check that the old password fails after replacement, the new one survives a restart and two concurrent demotions leave an active administrator. Repeat the first launch manually in a terminal and check that no password appears on restart.

### P14 Sessions

JADV-40. Run `./mvnw -pl server -am test`. In SessionsTest expect a single winning takeover, resume at 29,999 ms, release at 30,000 ms and immediate revocation on logout or suspension. Callbacks stand in for characters. Run SessionsTest.admissionFailure, handoffFailure and mandatoryTakeover. Reject one career or roster read, then retry with the original session. Verify a single actor and the mandatory password form. In SessionsTest.handoffDeadline, fail each read after 29 seconds and reject a retry at 30 seconds. In PriestTest.lostAcknowledgement, stop a second player before recovery and check the position afterwards.

### P15 Browser

JADV-37–39. Use a fresh browser profile over loopback and repeat with a temporary HTTPS certificate. Change the initial admin password, sign out, register, sign in, change password and sign in again. Expect rejection without a form token or on closed registration. Check that the JDK response deadline is positive before testing oversized forms.

### P16 Administration

JADV-38 and JADV-39. Use two browser sessions. Test all four flag combinations. Only an administrator past the initial password change may manage users. Find a second user, end a session, block, enable and reset. Verify denial at the second browser and protect the final active administrator. Force a checkpoint failure on reset. Expect one text response with the usable replacement password and immediate revocation of the previous session.

### P17 Protobuf

JADV-42. Run P12. Connect two clients, reject commands before hello, take control, verify the old binding is invalid, disconnect, resume and reject token replay. Check WSS separately with a trusted test certificate.

### P18 JavaFX

JADV-37, JADV-38, JADV-42. Run the desktop account check. Expect a first password change, two registrations, invalid address and password feedback, logout and three returning accounts after server restart. Verify the last server and absence of credentials in the address file.

### P19 Sessions

JADV-39, JADV-40, JADV-42, A-19. Run the extended desktop check. Cut the stream once briefly and once for over 30 seconds. Expect recovery after the short interruption and a new login after expiry. Manually check the progress message during recovery and the outcome in the active view. On success check the account status or the in-game notification, depending on the restored session. Cancel takeover and confirm on a second attempt. Only the second window should stay active. End that session in Chromium, verify a wizard receives HTTP 403 for administration, disable registration and suspend the active user. Expect both new clients to refuse registration and login. Check the exact time boundary separately in P14. Keep eleven takeover offers pending and check that a twelfth is refused. Cancel one and verify the original session still works.

### P20 H2 PostgreSQL

JADV-37 to JADV-43, A-17 to A-19. Use the combined check at the end of the development guide. Confirm P12–P19 on fresh stores. The default Maven run skips the external database case, so check the dedicated run separately. Expect three returning accounts without a second bootstrap, no new access after suspension, unchanged JSON bytes and two playable meadow windows with Homebrew access denied. This covers account data and transport. Figure ownership and discovery are outside this check.

### P21 Docking

JADV-44. Run `scripts/check-play` after packaging. Check the game menu and all three permitted edges. Reject floating the map, docking above it or placing a tool in its centre. Leave and rejoin to verify a new manager can attach. Check that the map rejects each edge. At the end of the game assertions the first player signals the second before either process exits. Both must return to profile selection and hide their windows. Compare monotonic times in robin.log and mira.log. The runner requests thread dumps from surviving clients at timeout. Repeat with JADV_TEST_NO_SIGNAL=1 and expect failure and port release. Keep this single-screen probe separate from P24.

Require a successful command exit and `OK: second client closed normally`. Inspect `mira.log` and `robin.log` in the printed directory if either client fails.

### P22 Tools

JADV-44, JADV-45, A-20. Run P21. Open surroundings and events, verify Mira is present, float the inventory, group it with gear, split the group, close and reopen inventory, then reset. Confirm all five pickups and gear actions still succeed. Check the latest message after a blocked move.

### P23 Layout

JADV-44, A-21. Run `scripts/check-layout` on macOS. Expect four successful launches. A closed tab stays hidden, a grouped tool returns, off-screen inventory comes back, the live handler rescues it again, reset restores defaults and malformed JSON is ignored. The wizard file must remain absent. A physical monitor change is a separate device check. LayoutCheck must reject a title strip visible by only a few pixels. Change the layout before resetting it from the menu.

### P24 Displays

JADV-44, JADV-45, A-20, A-21. Run P20–P23 first. For the device check use an extended desktop with two independent displays, a fresh OS test profile and the packaged meadow client.

1. Leave the game on the main display. Drag the inventory tab onto the second display and release. Split equipment on the right, show surroundings on the left and group events with another tool below. Confirm the top and the map refuse docking.
2. Close and reopen inventory, move it back to display two, close normally and restart with both displays. Check position, order and visibility. Equip an item from the floating panel.
3. Disconnect the second display during play. The title bar must be reachable on the remaining desktop. Repeat the restart with the second display absent. Reset the layout and rejoin. Record version, scaling, display arrangement and the results for each transition. Do not count off-screen injection alone as a device pass.

### P25 Characters

JADV-43, JADV-46, JADV-47, A-22. Run `scripts/check-database` as in P12. On both stores upgrade a populated account database. Race two case variants across owners and two inserts at four characters. Exactly one succeeds in each pair. Reject unknown races, a sixth slot and foreign access. Reopen and compare UUID, name, race and owner.

### P26 Character protocol

JADV-37, JADV-40, JADV-42, JADV-46, JADV-47. Run P12. Compare the binary creation request with the reference bytes. Reject duplicate fields and access before password change. Create Asta, select, try a stale and a foreign ID, take over and resume. Check the same UUID on the replacement connection, no private login in the list and no write on the old connection.

### P27 Character picker

JADV-39, JADV-46, JADV-47, JADV-48. With the P20 setup run `python3 scripts/check-accounts.py --sessions` and `scripts/check-database --accounts`. Check preview, cancellation, invalid input, five characters for Robin, the name collision for Mira and both lists after restart. P25 tests the server limit. Chromium must show Falk5 and Luna1 on the correct administrator rows. Expect 403 for a wizard without administrator rights.

### P28 World entry

JADV-40, JADV-43, JADV-47, JADV-48, A-23. Run P12 and P27. Two sockets move independently from the same spawn. Verify saved, obstructed and unknown-level returns in DatabaseIT.locations. SessionsTest.checkpoint reads before and at ten seconds, after loss, resume and logout. Confirm one stationary actor after transfer and no old control. The desktop must display vision 100 and return to selection.

### P29 Ownership

JADV-43, JADV-48, A-24. Run P12 and P27. DatabaseIT forces a foreign-key failure after the stock write. Expect identical stock including deadlines. Race two sockets for the same sword. Exactly one inventory contains it. Test replay after unequipping and replace the sword with a two-handed weapon. Compare the observer projection and the exact stock after restart. Check refill at the deadline. The desktop test clicks the sword and finds the main hand occupied after restart.

### P30 Deletion

JADV-40, JADV-43, JADV-46, JADV-48, A-25. Run P12 and P27. Cancel the deletion of Abschied, verify two entries, confirm and expect just Luna1 after restart. Check the web list. SessionsTest expires a confirmation. DatabaseIT rejects stale IDs, a wrong name and a foreign owner. After forced rollback compare ownership, location and deadlines. After confirmation expect the other character unchanged, a free name and a new UUID.

### P31 Account world

JADV-39, JADV-40, JADV-43, JADV-45–48, A-22 to A-25. Run the combined checks on a fresh checkout. Verify P25–P30 on both stores, including the upgrade. In each desktop run register two accounts, fill five slots, try a collision, confirm the preview and collect a sword. After restart expect the same occupied hand, the correct names per account in Chromium and no deleted character. Repeat P20–P23 and record the actual number of displays separately for P24.

### P32 Landing

JADV-49, JADV-48. Run PatrolTest with the world tests. Cross a segment under all four flag combinations. Terrain always stops travel. Activate a blocker mid-route and verify no step through it. Occupy the landing spot at tick 181 and clear it for 182. Expect flight then walking without displacement. Rejoin a vacant world past a refill deadline and count one new offer.

### P33 Sequence gaps

JADV-40, JADV-48, JADV-51. Run UpdatesTest and P12. Compare a compact update to the original snapshot, including elapsed animation time. Discard a wire response using poll and confirm that the next regular response starts from zero with the same inventory. Observe another client join and leave. Verify a fresh baseline on takeover and resume and refusal of the previous controller. In RecoveryTest cancel a pending connection before opening and during greeting. Both must close and fail the pre-resume check. In UpdatesTest reject an older full revision until the visit is cleared. Keep the old window across re-entry. Reject the image until the next visible frame. Check the original request number after repair and reject an unsolicited receipt in a manual poll.

### P34 Group selection

JADV-50, JADV-51, A-26. Run python3 -B scripts/check-accounts.py after packaging. Falk2 and Luna1 enter from separate profiles. Both select the other from the shared label. Leave one list open. Click two destinations in the same JavaFX callback and compare the marker with the unchanged starting position. Expect the final position at 20 / 15 and the old list to close when both names separate. Right-click the overlap, choose a figure and check its actions. A departed figure must offer none.

### P35 Shared meadow

JADV-40, JADV-41, JADV-43, JADV-48–51. In embeddedLifetime expect a zero write delay and only the committed row after reopening. Run P31–P34, then python3 scripts/check-accounts.py --crowd. Expect 10, 50 and 100 participants to share one start and reach separate points and return. With 98 test characters still present, two desktop windows each select the other from 100 names. After separation both click the same shield. Only one inventory may contain it. After 61 seconds without players expect exactly one new shield, stable on the next poll. Record preparation and travel times separately. Check the returning observer, dragon, smith and farmer at the start. At the shield, both villagers are out of sight. Check the replacement ID twice there.

### P36 Reference grid

JADV-52, JADV-54, A-27. Run FrontierTest and SpatialIndexTest with the module tests. The empty layout loads one page at the village, a second at x=32. Compare the house with the first placement. Check the river, both bridge edges, forest trail and destinations. Visit 256 more pages and return. At most 128 are resident. Check 100 queries against a full scan of 10,000 seeded positions, including separate boundary and removal cases.

### P37 Reference travel

JADV-41, JADV-43, JADV-52, JADV-54, A-28. Run TravelTest and P12. Walk into the buildings, along the forest path, across the bridge, to the cave and ruin, then reach dragon territory and x=4095. Check every position against the index. Close the bridge after planning and observe a stop on the west bank. DatabaseIT checks a level mismatch, an older meadow store and return data after leaving.

### P38 Free camera

JADV-51–53, A-29. Run PatchTest and python3 scripts/check-accounts.py with and without --frontier. Check both zoom limits and round-trip projection. Pan to the far corner and return with the button. Confirm the same position, less than one whole window drawn, one bounded initial window, no terrain on an unchanged poll, a fresh copy after a lost response and the same destination during remote viewing.

### P39 Village to dragon

JADV-51–54. Run P35–P38. Use python3 scripts/check-accounts.py --frontier for H2 and scripts/check-database --frontier for temporary PostgreSQL. Expect the same nine arrivals in both logs, including the house on the chunk boundary and both river banks. Confirm the last point after restart. TravelTest separately invalidates the crossing after assigning the destination. Keep the group and single shield winner checks on both maps. Run python3 scripts/check-accounts.py --sessions on the meadow for the smith fight and rewards. Check the original two profiles, layout and no-Homebrew launch.

### P40 Sight lines

JADV-55 and JADV-56. Run SightTest. At strength 100 check the human at 10, 18.75, 25 and 26 m and a millimetre either side. Expect identity, appearance, silhouette and continued visibility only on exit at the last boundary. Check the coin, dagger, sword, camouflage, dragon and beacon. A wall blocks even at 1 m. Water blocks only travel. Compare the two observers and the distance sample. Also check SightTest.edgeRays. For rays along a grid edge inspect both in-bounds sides. An inspected opaque destination remains visible.

### P41 Separate observers

JADV-51, JADV-55 and JADV-56. Use PerceptionTest with strengths 50 and 100 at the same origin. Check the hidden sword UUID, dragon and light, a wall in the same step, name removal, suppressed destinations and a new baseline during retreat. In DatabaseIT compare the public sword model with the private key, then verify both after an equipment change. Run the two desktop profiles and let both approach the shield.

### P42 Personal terrain

JADV-43 and JADV-57. Run P12, KnowledgeTest, SessionsTest, PatchTest and CameraCheck. Confirm the wall hides the test symbol and that the bridge stays in memory across a fresh observer until rediscovery. Check empty pages for another character, first checkpoint at 10 s, persistence after leaving and cascade on deletion. Repeat storage checks with temporary PostgreSQL.

### P43 Explore from a second profile

JADV-57 and JADV-58. Run the package inspection and P39. Check **Ansicht → Erkunderkarte**, the marker, dark unknown area and grey cave at 81 / 19 from the dragon district. AccountCheck samples a rendered canvas pixel, checks the restored tool and repeats with a fresh user home. Run check-layout and check-play. Only the two local profiles continue to receive a complete meadow at entry.

### P44 Travel into darkness

JADV-58. Run TravelTest, P39 and P43. Click the unknown room at 14 / 20 in the docked map and expect arrival at the cell centre. Follow the remaining eight destinations using the game view. Compare the paired wall test, remembered crossing, actual obstruction and long journey to the far edge. Also check KnowledgeTest.grassFixture and KnowledgeTest.nearFace. Recheck routes when a cell showing a fixed obstacle becomes known, even on grass.

### P45 Crossing after reconnect

JADV-43, JADV-51 and JADV-55–58. Run P35–P44 on fresh builds. Use DatabaseIT.oldCrossing to change the bridge between observations. Compare the first baseline and a resumed session before visiting the bank. Verify the persisted correction. Run the journey on H2 and PostgreSQL, inspect the fresh profile and confirm the application content check.

### P46 Wizard access

JADV-39 and JADV-59. Run WizardTest.access for the admin, ordinary account and wizard. Expect 256 regions and 16,777,216 cells with no change to the personal viewport. Revoke and reinstate the role, disconnect and resume. Each time require explicit activation. In DatabaseIT inspect an empty sword site, remaining seconds and the three loose pieces after the pickup race.

### P47 Direct interventions

JADV-43, JADV-60 and A-32. Run WizardTest and DatabaseIT with both storage profiles. Reject all seven commands for ordinary and admin accounts and after revocation. Verify interrupted travel, invalid teleport, new patrol centre, type change, removal, manual refill, protected inventory, rollback and exactly seven successful audit entries.

### P48 Wizard window

JADV-59 and JADV-60. Run the wizard scenario with the packaged application. Expect no menu entry before the grant, a successful search for dragon and 256 of 256 regions. Reject negative X, create and remove a sword, close and reopen. Revoke in the browser. Check the empty list, hidden menu, saved wizard layout and unchanged personal patch.

### P49 Wizard regression

JADV-39, JADV-43, JADV-59 and JADV-60. Repeat P45 to P48 from a clean build on both database profiles. Confirm that admin status alone grants no access. Check the original fog after wizard mode and again after reconnect. Compare seven successful operations with their audit entries.

### P50 Draft isolation

JADV-61 and A-33. Use the local file test to save and reopen the two scenarios. Check four brush previews, drag, undo and redo. Compare a 4 × 3 part used at 62 / 14 and 62 / 94 with an independent instance edit. Discard and verify the neighbour, history, bounds and fixed base.

### P51 Atomic edits

JADV-43, JADV-54, JADV-57, JADV-61 and JADV-62. Run EditorTest, FrontierTest, WizardTest and DatabaseIT. Move the second player onto the edge after preflight. Reject both cells. Move back, commit, compare the views. Check stale versus unrelated changes, NPC, item and site constraints, failed storage, layers, restart and checked reversal.

### P52 Online editing

JADV-57, JADV-61 and JADV-62. On a fresh database repeat P48. Paint water at 64 / 15 in the live instance. Undo, redo, check, apply version 1 and compare it. Verify the change from bridge to water. Reverse as version 2. Confirm the original personal patch and a successful journey after leaving wizard mode.

### P53 Editor regression

JADV-57, JADV-61 and JADV-62. Repeat P49–P52, scripts/check-editor and the database checks. Compare a 4 × 3 crossing in two sessions, reject occupancy, move the visitor, commit, restart, return and reverse. Check the original and a later instance against two placements of the bridge part.

### P54 Terrain versions

JADV-62, JADV-63 and A-34. Run SurfaceTest, WizardTest and DatabaseIT. Expect 4 m on grass and 2 m on the swamp after one second. Test independent travel and visibility, bad inputs, separate placements, stale and renewed observations, privilege and two versions after restart.

### P55 Texture checks

JADV-64 and A-35. Generate a private RGB pattern. Reject wrong size, damaged or oversized data, missing permission and uploads after revocation. Check the stored bytes, no access before observation and successful access afterwards. Expect one download over two cache opens and another after corruption. Supply an image with the wrong digest. Expect the base colour and a working connection. A transport failure must still trigger recovery. Repeat an identical tile 64 times. Check that the atlas reuses one slot and separates different backgrounds and shading.

### P56 Terrain palette

JADV-62, JADV-63 and JADV-64. After P52 preview a solid colour and an image. Reject missing permission, publish the declared pattern at 50 percent speed, paint 20 / 15 and compare the ordinary window, base colour and cached PNG. Reverse to the road.

### P57 Material regression

JADV-62, JADV-63 and JADV-64. Repeat P53–P56 with both profiles. Require two different remembered symbols near the cave, a single verified image per profile and successful rendering after a fresh login without the wizard role. Recheck local file editing.

### P58 Controlled stop

JADV-65. Check socket, player, step and byte totals. Reject a wizard without administrator rights, an unchanged initial password and missing confirmation. Confirm the stop, check disconnect and barred entry. Restart on the same store and sign in again.

### P59 Combined load

JADV-65 and A-36. Run the load driver with the same database setting throughout. First run `./mvnw -pl world -am test` and check PatrolTest.groundFrame for 128 nearer pieces out of 129 across two pages. Then run the driver with 10, 50 and 100 participants. Compare open connections and active players, two wizards, 1000 NPCs and 10000 pieces on Grenzland. Verify one owner, one resume and denied escalation. Report processing costs, timing gaps, queries, traffic, memory and rendering separately. Compare against exhaustive search.

### P60 Recovery

JADV-43 and JADV-66. Force exit after a confirmed pickup and teleport. Check the exact piece, deadline, committed position and earlier exploration before login. Reject a malformed packet and a revoked wizard command while another user moves. Stop through the admin page and verify new exploration. Restore separately on H2 and PostgreSQL. Re-enter after expiry with one new offer and the original piece still owned.

### P61 Local operation

JADV-43, JADV-65 and JADV-66, A-36. Use a clean verify build and the separate PostgreSQL run. Check P23 locally and keep P24 separate until two real displays are available. Repeat P31, P35, P39, P45, P49, P53 and P57 on the affected profiles. Compare P58 counters against P59 devices and verify P60 with a separate restored database. Report response times, missed budgets, recovery and remaining equipment checks individually. Recheck package contents and distribution limits.

### P62 Connection pool

JADV-41, JADV-43, JADV-65, JADV-67, A-17 and A-37. Run the database checks on H2 and PostgreSQL. Reuse an idle session. Hold two transactions at once and verify distinct IDs. A third borrower must time out, then a later query must succeed. Reject invalid limits. Verify rollback, isolation reset and file release. In the admin page check the working limit after restart. Fail connection close after a confirmed write. Expect the committed result.

### P63 Concurrent login

JADV-37, JADV-40, JADV-42, JADV-65, JADV-68 and A-38. Run LoginTest. Hold four sign-ins before password comparison and verify that the game advances with no connection held. Check overflow, timeout, interruption, fresh roles, password changes, reset, disable and stop. On both stores run the packaged login check. With twelve browser and twelve game requests for one account, expect twelve browser sessions, one game owner and eleven offers. Check two completed server updates while the four checks are blocked. Start polling another player at login release. Require at least two frames and advancing ticks even when the logins finish before the next tick.

### P64 Login errors

JADV-37, JADV-42 and JADV-69. Run the login error check in a new profile. Expect two address warnings and one connection failure. Each must clear the password and finish without writing the history. Check P18 with the correct server and an incorrect password.

### P65 Group failure

JADV-50. Withhold the second player as described in the development guide. Require the exact group assertion, a completed JavaFX shutdown and a failing child exit without a native crash. Repeat P34 with both players and require normal exits from both. Run `python3 -B scripts/check-accounts.py --group-failure` for the missing peer case.

### P66 Property editions

JADV-70, A-40. From the project root put PostgreSQL 17 tools on PATH and run `scripts/check-database` as in P12. Inspect CatalogTest and both DatabaseIT profiles. Two swords start at 12. After a rename and restart expect 75 on one, suppression then reset to 12 on the other and 22 on a new sword. Reject a cycle, conflicting packages, an unknown type and stale writes. This checks internal server calls only.

### P67 Item migration

JADV-71, A-41. Run `scripts/check-database` as in P12. On H2 and PostgreSQL MigrationProbe copies the legacy stock and adds two shields at the same spot. Reject the final header write after piece inserts. Expect unchanged source bytes, zero partial locations and a successful retry. Move one shield after renaming it. After restart expect two distinct UUIDs, revisions 2 and 0, stock version 43 and rejection of an older writer. This uses synthetic data.

### P68 Inventory receipts

JADV-72, A-42. Run `scripts/check-database` as in P12. On H2 and PostgreSQL race two copies of one pickup. Expect one application. Equip the piece, restart and repeat the pickup. Compare the original UUID, time, flags and revision 1 while the live revision remains 2. Reject a different target and stale revision. SessionsTest holds 32 callers, rejects the next and verifies full capacity recovery. On disposable H2 reject checkpoints, compare 29999 and 30000 ms and restore writes. Recheck P67 after the next schema change.

### P69 Private resync

JADV-73, A-43. From the project root run the clean verify build, `scripts/check-database` as in P12 and `python3 -B scripts/check-accounts.py` in the packaged environment. In UpdatesTest drop one update, reject forged receipts and read older frames. In DatabaseIT verify a current full inventory, the original pickup receipt after equipping, no receipt for the other player and rejection after takeover. SlowProbe leaves a socket unread after a version error while another character receives advancing ticks. In the app check the sword before and after restart with separate profiles. The controlled gap runs at protocol level. In UpdatesTest accept direct take, equip and unequip receipts. Change one of key, operation or item and expect rejection. Drop the receipt on a replacement frame and expect the original result. Reject an inconsistent second result.

### P70 Server events

JADV-74, A-44. From the root run `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am -Dtest=GameEventsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Expect independent farmers, one private timer, no delivery after retirement, rejection of unknown classes and bad parameters, deterministic interruption, bounded fanout and fault isolation. Verify that a separate H2 reader sees the receipt in the callback and that veto and replay cause no reaction. Use the injected clock for the runtime limit. Reject 257 reactions before copying and reject an alarm without a subscription.

### P71 Visitor conditions

JADV-75, A-45. Run `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am -Dtest=ConditionsTest,GameEventsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Expect one offer for Mira, three for Robin at 99 ms and no discount at 100 ms. The fixed draw remains 7. Check all seven grades, invalid negation, cycles, nested groups, integer precision and suppressed values. No hidden reason should reach an offer. This checks the server decision independently of the desktop.

### P72 Village smith

JADV-76, A-46. Run clean verify, scripts/check-database as in P12, and python3 -B scripts/check-accounts.py with the resulting application. Compare concurrent visitors before and after the first introduction. Check rejection on timeout, walking away, foreign ticket, changed relation and respawn. Introduce the character in one desktop profile. After restart expect a returning greeting for that character and an independent initial greeting for the second.

### P73 Stack quantities

JADV-77, A-47. Run clean verify and the two isolated database profiles from P12. PackingTest checks 17 plus 10, 40 slots, overflows, split and merge, and a one gram change either side of every threshold. PackingProbe restores after transfer, checks a retired receipt and races two recipients. Expect one successful action and 21 potions weighing 5,250 g in total. UpdatesTest rejects foreign quantities. Also check PerceptionTest.strengthChange. Apply changes in effective carrying capacity before the next movement step, even with unchanged possessions.

### P74 Bags and sets

JADV-78, A-48. Run scripts/check-database --roleplay and clean verify as in P12. GearTest exercises four positions, an arrow-only quiver, forbidden nesting, the weight reduction, two rings and cyclic requirements. A two-handed weapon replaces both hand items only with enough space. EquipmentProbe saves a preset, loads it in a separate transaction, fills the fourth bag, reloads the committed contents and rejects a different owner or missing UUID. Expect RolePlayTest to report both profiles.

### P75 Effective values

JADV-79, A-49. Run scripts/check-database --roleplay GearTest,PackingTest,AttributesTest,ConditionsTest,GameEventsTest,TravelTest,SessionsTest. Compare both actors with a charm inside a bag and a sword in hand. Expect 25, still 25 after splitting seven arrows, then 20 without the sword. Verify typed values, cache invalidation, private sources, rounding and cycle rejection. Reload the ring from each database and verify a single 32 kg limit.

### P76 Timed effects

JADV-80, A-50. Run scripts/check-database --roleplay EffectsTest,GameEventsTest,AttributesTest,KnowledgeTest,SightTest,TravelTest,SessionsTest. Verify two seven-point pulses per second after refresh through the exact final deadline. Suspend, remove and restore effects. In EffectsTest.overlap save and reload again before dispatch. Expect one expiry notice. In clockOverflow verify all clocks retain their previous values. Confirm a 300 pulse batch splits into 256 and 44. On both stores two stationary figures observe an aura for one step. The second step removes the remote figure but leaves previously observed terrain. Apply blindness and verify that the nearby smith cannot be addressed. In EffectsTest.backlog advance two sets of 256 periodic effects past expiry. All 256 continuous bonuses must still fit and pending pulses must continue to drain. Advance 300 intervals, activate a stronger source and drain without advancing time. Expect 256 then 44, followed by three stronger and two weaker pulses. With 605 intervals, add a stronger continuous bonus after interval 600 for three intervals. Expect 256, 256 and 90 pulses. Also check EffectsTest.delayedResume, EffectsTest.delayedSuspension, GameEventsTest.tiedAlarms. Keep eligibility at the due instant across suspension and restoration. Break ties between otherwise identical alarms in scheduling order. In EffectsTest.stackedDebt check 256 pulses, then 44 old and 212 doubled pulses, then 88 doubled and one tripled after restoration.

### P77 Item variants

JADV-81, A-51. Run scripts/check-database --roleplay CraftTest,GearTest,PackingTest,AttributesTest,ItemTest,EffectsTest,GameEventsTest,TravelTest,SessionsTest. Verify six wand grades for a mage. Reject a sword for that class and a missing variant. Attach strength +5 to a common sword, bind on equip, break and repair it. Release the pool, reopen the database and compare the entire item. Expect 40 kg, 30 kg and 40 kg capacity respectively. Attempt socket removal with and without a smith. Reject a strength overflow even when a temporary penalty masks it. Repeat gem extraction at two different backpack limits.

### P78 Ground and storage

JADV-82, A-52. Run scripts/check-database --roleplay CustodyTest,GearTest,PackingTest,ItemTest,CraftTest,AttributesTest. Deposit a ring and verify zero carried mass and 30 kg capacity. Withdraw, drop, unload and enter again before release. Try owner and guest at 29999 and 30000 ms and pickup at 899999 and 900000 ms. Reject an unsafe terrain change and protected destruction. Race two writers, reopen and count the UUID.

### P79 Personal tools

JADV-83, A-53. Run scripts/check-database --roleplay GearTest,PackingTest,EffectsTest,CustodyTest,AttributesTest,ItemTest and package the client and server. Run python3 -B scripts/check-accounts.py. Verify two private profiles, common sword, Enter selection, button unequip, F1 equip, restored layout and unavailable F12 link. Inspect a quiver in slot two, a timed effect and a ring. Refuse a full backpack, a stale revision and a different character. Expect a single receipt for replay and no raw cause or private lot. Change the inventory while dragging. Dropping must leave the item in place.

### P80 Adventure groups

JADV-84, A-54. Run ./mvnw -pl server -am -Dtest=GroupsTest,SessionsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test. Compete for seat six. Change leadership while seat three is locked. Release the successor’s combat first and check the seat stays locked. Verify 29999, 30000, 329999 and 330000 ms, takeover, voluntary departure, refusal, simultaneous memberships, expired offers and a fresh authority. Inspect TacticsTest.permissions and SessionsTest.gate. Check public vitals across levels with no coordinates and an offline seat without live details. Run `python3 -B scripts/check-accounts.py --login-errors` after packaging to check the seat and the value below one.

### P81 Group visibility

JADV-85, A-55. Run ./mvnw -pl server -am -Dtest=TacticsTest,GroupsTest,EffectsTest,TravelTest,FrontierTest,SessionsTest -Dsurefire.failIfNoSpecifiedTests=false test. Give a stationary viewer temporary sight, revoke it, then repeat with mapping. Inspect unknown terrain, anonymous state, the lost route, replacement of the hostile, and the 15 and 60 second boundaries. Package and run python3 -B scripts/check-accounts.py. Use two profiles to confirm admission, a shared pin and following in the game.

### P82 Live chat

JADV-86, A-56. Run scripts/check-database --roleplay ChatTest,TacticsTest,GroupsTest,SessionsTest. Compare 20 m and 20.01 m, partial names, ignore, a departed member, a disconnected recipient and a sixth attempt. Check content and metadata expiry, purpose and access evidence. Package both applications and run python3 -B scripts/check-accounts.py. Confirm two profiles exchange live messages in the docked chat. Cursor input must leave the camera unchanged. Read 101 records at one timestamp in two pages without overlap. Run `python3 -B scripts/check-accounts.py --login-errors` after packaging. In ClientStateCheck a refused tenth submission keeps its draft. On failed group refresh, seats and following must disappear. The next valid reply must restore the seat.

### P83 Local travel

JADV-87, A-57. Run scripts/check-database --roleplay GroupsTest,ChatTest,TacticsTest,TravelTest,SessionsTest,WizardTest and python3 -B scripts/check-accounts.py after packaging. Try closed and combat-blocked crossings and an unfunded trip. Roll back after a tentative debit. Retry a paid trip with the same key. Verify six remaining units from ten, a single location, retained exploration and group, isolated speech, a new NPC after 60000 ms and the same receipt after pool restart. Complete both directions in the application. Restore an unknown location, a secondary location without a receipt and a confirmed arrival after reopening the pool. Only the confirmed visitor returns to the secondary level. SessionsTest.lostJourney commits to H2 and injects response and read failures. Check resync, a waiting peer, takeover, cleanup, confirmed arrival and return. Replaying the outward receipt must preserve the return. Check that the leave action is disabled with an explanation during travel and available after the response. During a queued journey keep clicking and try wizard mode. Check that the crossing completes without a new action reaching the destination.

### P84 Target and focus

JADV-88, A-58. Run clean verify, scripts/check-layout and python3 -B scripts/check-accounts.py with the built image. Select overlapping figures with arrow keys, Enter and pointer. Move a detached tool, restore it, test a damaged layout and switch profiles. Enter text while the game is active. Pin a hostile observation, break sight and reintroduce the same label. Neither an old reference nor a forwarded sighting may start an attack. Verify friendly protection before and after explicit opt-out.

### P85 Weapon timing

JADV-89, A-59. Run scripts/check-database --roleplay ActionsTest,CraftTest,PerceptionTest,PatrolTest,NavigationTest,GearTest and the client reactor tests. Observe one point spent after four full sprint steps. Test a fleeing target, a wall, elevation, coincident bodies, both sides of the cone, one replaced queue entry and an unchanged interval. Fail storage at step 20 and retry the switch once on each database. Compare an intact mace with a broken one, an off-hand dagger and a replacement sword. Check identity, 1.5 m reach and the unarmed fallback.

### P86 Ability sources

JADV-90, A-60. Run scripts/check-database --roleplay AbilitiesTest,ActionsTest,PerceptionTest,SessionsTest. Withdraw a rank-four source while preparing, keep learned rank two and test a shared cooldown across restart. Drain reserved mana, check the life floor and preserve the last fraction through save. At 150 life capacity regain six points after four eligible seconds. Repeat a completed request after pool restart. Open the personal ability window in the packaged account test and check 110 of 120 mana after one activation. Run the desktop check in P82. After refreshing the cooldown accept the old drag source. After withdrawing the grant reject it.

### P87 Damage components

JADV-91, A-61. Run DamageTest, ActionsTest, PerceptionTest, AbilitiesTest and PatrolTest. Check the 2500, 2083 and 2917 basis point intervals. With 100 slash and 20 immune fire, a 40 percent plus 20 block leaves 40. Confirm 50 from the secondary weapon, a single critical result, deduplication and checked overflow. Use seed 23 for the eighth-step release in the account world.

### P88 Simultaneous healing

JADV-92, A-62. Run SettlementTest with DamageTest, ActionsTest, AbilitiesTest, PerceptionTest and PatrolTest. Starting at ten, apply twenty damage with thirty healing to finish at twenty. Redirect thirty of one hundred to a guard protected for twenty. Verify ten lost by the guard despite armour. Test reciprocal links, shield exhaustion, excess healing, ties, capped drain, reflection, simultaneous deaths and one rescue. Also check SettlementTest.deadProtector. Rank only living protectors before transferring damage.

### P89 Spell release

JADV-93, A-63. Run SpellsTest, SettlementTest, DamageTest, ActionsTest, AbilitiesTest, PerceptionTest and PatrolTest. With thirteen mana pay six twice. Interrupt during preparation and cross a school lock boundary. Test an intervening body, individual area permissions, unique chain targets, owner attribution and removal of a summoned spirit from another observer.

### P90 Combat participation

JADV-94, A-64. Run scripts/check-database --roleplay CombatTest,GroupsTest,SettlementTest,PerceptionTest,SpellsTest,SessionsTest and the account app test. End concurrent links separately. Enter again during recovery. Check both endpoints of the protected road, new allies after area selection, stance at steps 19 and 20 and a reserved seat across delegation. Try a trip at windup and compare status at steps 199 and 200. Check GroupsTest.retainedLeader and seatStillBound for leadership transfer, return and a second departure.

### P91 NPC threat

JADV-95, A-65. Run ThreatTest, CombatTest, PerceptionTest, SpellsTest, SettlementTest, PatrolTest and NavigationTest. Share 200 effective healing among five informed NPCs and expect 20 threat each. Test exact melee and ranged boundaries, renewed and simultaneous taunts, a cyclic alarm, unseen source, pursuit end and the actual counterattack at step 17. Also check PerceptionTest.lastHitAtHome, WarriorTest.dualStrikeAndRespawn. Heal a returning patrol only after settlement if alive and disengaged. Clear temporary effects, wards, links and casts before the smith returns. Compare a large threat value at the exact threshold and one unit above it.

### P92 Boss attempts

JADV-96, A-66. Run EncounterTest, CombatTest, PerceptionTest, SpellsTest, SettlementTest and SessionsTest#boss. Cross three gates at once and confirm actions one and three only. Revive during grace and then exhaust the new 300 steps. Kill both sides together. Reject late entry. Resume, expire the credential and take over the same trial. Reject stale and unprivileged aborts, then admit another visitor after verified abort. Also check EncounterTest.deadlineVictory, PerceptionTest.lastHitAtHome. Publish dragon rewards and schedule respawn only on confirmed victory. A missing target cannot start a smith attempt.

### P93 Combat display

JADV-97, A-67. Run the packaged account check with two profiles. Observe the block and the single attack, select the attacker immediately, check the cleared target text, wait for flight and landing. Filter for Trefferwert. Expect one result for the attacker and none for the observer. Check stale references in PerceptionTest. Also check PerceptionTest. Use the viewer’s current actor reference for both selection and response.

### P94 Death and recovery

JADV-98, A-68. Run the packaged offline check in P64. Queue a choice during a refresh. A replacement offer or a failed refresh must produce a notice and no submission. An unchanged offer must receive exactly one submission. Run scripts/check-database --roleplay EncounterTest,SettlementTest,PerceptionTest,PriestTest. Race two combat offers, replay the winner and reject it after a second death. Release the pool, log in and check half life, location and two wear charges. Confirm delayed poison victory, simultaneous healing, deadline and weakness. PriestTest.departedDuringRecovery. After a delayed confirmation, a departed body must stay out of the spatial index. The group recall is spent. SettlementTest.choices excludes the start point after ten seconds when only the combat clock is still active.

### P95 Contribution and eligibility

JADV-99, A-69. Run scripts/check-database --roleplay PerceptionTest,GroupsTest,EncounterTest,SettlementTest. Test steps 19 and 20, a dead healer, repeated membership, expulsion, spectator, flight and explicit world boss. Kill the dragon after resetting a prior attack. Reject a receipt for the old attempt. Delete one of five contributors before booking. Keep the fallen and offline participants. Book 101 copper for four recipients, reopen and replay without a second payout. Start two transactions on the same victory together. Compare both receipts and verify the wallet after restart. Also run `./mvnw -pl world -am -Dtest=ContributionTest -Dsurefire.failIfNoSpecifiedTests=false test`. Expect one hostile credit per successful taunt for both classes and one report after prior healing.

### P96 Personal advancement

JADV-100, A-70. Run scripts/check-database --roleplay AbilitiesTest,AttributesTest. Confirm 36 each from 100 for five heroes. Cross 49 levels, add 12750, replay earlier causes and reject a conflicting amount. Expect two points and 2750 remaining. Raise the cap and apply 2250. Verify level 51, two points and zero rest.

### P97 Quality and opt out

JADV-101, A-71. Run LootTest, CraftTest and GearTest. Verify 1040 gold marks for six eligible heroes with five gold filters and one silver filter. Only the last receives 9900 silver marks. Check all thirty class and grade pairs, insufficient budget, rejected options and random stream position.

### P98 Victory and collection

JADV-102, A-72. Run P64. With claims still listed, a background read must preserve the reminder and a successful collection reporting no continuation must clear it. An empty list always clears it. With 102 claims, collect the last by uppercase UUID, then collect all once. Expect 91 remaining and a continuation notice. Run scripts/check-database --roleplay LootTest,PerceptionTest,SettlementTest and the packaged account check. Halt separate test processes before and after commit. Replay the decision after reopening both databases. Distribute 101 to four, one absent and one dead. Check forty occupied spaces, foreign collection, duplicates, expiry, private minimum and both chat summaries. Also run P80. SessionsTest.deliverAgain loses a successful commit response and fails the first notification. Expect one payment, one completed delivery and an empty pending queue.

### P99 Choosing a class

JADV-103, A-73. Run scripts/check-database --roleplay GearTest,SessionsTest and the packaged account test. Create five classes, compare balances and four level gains. Roll back after reserving gifts and retry twice. Verify the same owner, identifier, name and item. Use a trained level-ten fixture for combat lock, change, return and duplicate allocation. Reject missing and unknown classes. Deny entry to a mage and interrupt training separately. A later choice of paladin must succeed.

### P100 Warrior combat

JADV-104, A-74. Run WarriorTest with the combat and settlement tests and python3 -B scripts/check-accounts.py --classes after packaging. Compare each milestone immediately before and at the threshold. Pay 11 out of 22 for 50 out of 100. Try re-raising early, changing stance, duplicate actions, invalid references, a burst over a second boundary and a dragon strike with both guards active. Also check WarriorTest.dualStrikeAndRespawn. Doppelschlag requires distinct usable weapons in both hands. WarriorTest.dualStrikeAndRespawn checks the sword range 18–26 followed by dagger range 6–10. Activate Abfangen at twelve metres, then approach within ten. Check only the redirected hit and measure off-hand damage separately.

### P101 Mage schools

JADV-105, A-75. Run MageTest and SpellsTest and the packaged python3 -B scripts/check-accounts.py --classes scenario. Check 17 paid fireballs without regeneration, rejected next cast, independent frost after a fire lock, continuing burns, channel refund, wall rejection, fixed field, barrier and one companion through path change. Move during preparation in two separate profiles.

### P102 Priest and recall

JADV-106, A-76. Run PriestTest, SettlementTest and EffectsTest, then python3 -B scripts/check-accounts.py --classes in the packaged client. Verify six pulses for 48, refresh by two priests, surplus healing, unused protection, removal without consuming a beneficial effect, concurrent recall, decline, failure before commit and reset under a sealed boss. Also check PriestTest.lostAcknowledgement, PerceptionTest.fixedCircle. Use the fixed centre for each healing circle pulse and check current group membership. Resolve uncertain acceptance by reading the saved offer identifier before another recall. In PriestTest.openRecall compare the healer and a bystander in an open encounter.

### P103 Rogue and ammunition

JADV-107, A-77. Run RogueTest and RolePlayTest on both database profiles. Check two guards, overlap, switching at five, blocked release, last arrow, one charge per contact and restart. Use python3 -B scripts/check-accounts.py --classes to refuse a premature finisher. Also check RogueTest.unlearnMark. Clear Waldläufermarke and its target when the path changes or the level drops from 15 to 14.

### P104 Paladin and auras

JADV-108, A-78. Run PaladinTest and SettlementTest. Compare 15 and 15.01 metres, two sources, 32 healing, 27 and 28 life, immunity and all three paths. Use python3 -B scripts/check-accounts.py --classes to cast Handauflegen in the packaged client. Lose level 15 or change paths and verify that Lichtbrücke and Schutzgelöbnis end. After Weihe expires or the caster dies, verify that the ground position is gone.

### P105 Class comparison

JADV-109, A-79. Run BalanceTest twice. Compare 320 BAL rows on levels 1, 10, 25 and 50 with equipment, healer loss, range and bow variants. Confirm a single transfer before absorption and three targets within a cone. Check level 50 medians for warrior damage with equipment, rogue damage with a bow, remaining life after healer loss and redirected damage at range. Check all five additional cost columns and compare same-step charges and gains with AbilitiesTest.physicalPools.

### P106 Prices and purse

JADV-110, A-80. Run scripts/check-database --economy PricesTest,ConditionsTest with PostgreSQL tools available. Verify 123456 as 12, 34, 56, a 52 percent residual at 40 of 100, split invariance, conflicting categories and the preserved long maximum after restart.

### P107 Merchant cart

JADV-111, A-81. Run scripts/check-database --economy and python3 -B scripts/check-accounts.py --market after packaging. Race two counters for one sword, change the discount, exhaust the personal quota, restart and test just before and at refill. Try a full inventory and missing ore. Both app profiles must confirm their own bread once. Check receipt before and after confirmation in MarketProbe.run. Expect absent and then the original booking.

### P108 Personal buyback

JADV-112, A-82. Run scripts/check-database --economy. After restart buy back the named enchanted sword and the personal arrow remainder one millisecond before expiry. Reject the dagger exactly at expiry. Verify another character, wrong counter, replay and two shared plus three personal arrows. Attempt 51 new claims and verify that the previous list survives.

### P109 Direct exchange

JADV-113, A-83. Run P12, scripts/check-database --economy PricesTest,PackingTest and python3 -B scripts/check-accounts.py --exchange. Exchange items with both backpacks full. Edit after signing, retry the obsolete signature and verify balances. Cancel a reservation, expire another and gift half a stack. Confirm a sword transfer from two application profiles. Reject an internal split of a reserved item. Check the revision again after a failed transfer.

### P110 Training and gathering

JADV-114, A-84. Run scripts/check-database --economy. Teach the same recipe twice. Race two trained miners and verify one ore, one tool point, two tenths for the winner, a retained duplicate manual and no extra progress after reopening. Retry the start after completion. Check that no new work appears and another material is rejected. Try another key or site during a job, then complete the original job.

### P111 Work at the forge

JADV-115, A-85. Run scripts/check-database --economy and python3 -B scripts/check-accounts.py --market. Verify two white swords from six ore and three wood with two tool points. Replay the second receipt during the third preparation, abort, enchant and craft green separately. After losing a completion reply, look up the same unit and compare the receipt and remaining materials. Use the desktop check in P82. Reject cancellation once and lose the next reply. Expect a running timer first, then a stopped timer with a receipt lookup. Keep the reservation for early or unrelated requests. Change inventory and finish the original order to free its materials. WorkshopProbe.read must retain reservations after a foreign key or earlier unit and release them for a matching cancel. Check RecoveryTest.cancellation in the full build. EconomyTest.paidWork interrupts both H2 commit replies. Read the paid receipts, start the next job immediately and verify that an older query preserves it.

### P112 Continuity across ownership changes

JADV-116, A-86. Run scripts/check-database --economy. Change terms between signatures, buy discounted materials after a second approval, race two sales and check the original after repurchase. Verify one ore after salvage and replay on both profiles.

### P113 Directed service access

JADV-117, A-87. Run scripts/check-database --economy. Check both sides of each boundary. Join at 490, add 20, leave and expect grades +2, +3 and +2. Repeat a cause, reject conflicting membership, change the offer and reopen the database.

### P114 Personal quest history

JADV-118, A-88. Run scripts/check-database --stories. Race two acceptances, publish a second edition, reopen and choose different exits with two characters of one account. Reject stale answers and cycles. Abandon a repeat and verify the first proof.

### P115 Farmer conversations

JADV-119, A-89. Run scripts/check-database --stories and python3 -B scripts/check-accounts.py --market. Confirm two different replies, invalidate a preview, replay a receipt and switch allegiance. Check two clients for independent acceptance. Also run P80. SessionsTest.changedOffer must reject the old confirmation, allow a new preview and replay its successful receipt.

### P116 Shared discoveries

JADV-120, A-90. Run scripts/check-database --stories. Share a clue at twelve metres, separate the recipients and repeat after restart. Check a helper after step twenty and three escort outcomes.

### P117 Daily deliveries

JADV-121, A-91. Run scripts/check-database --stories. Hand over two acorns, repeat and deliver the third at 23:59:59 UTC. Repeat after midnight. Try a second delivery exactly at midnight, fill all slots, decline loot and race two reward choices. Store all three acorns. Reject gathering and delivery. Simulate an older surplus, complete the quest and check the three banked pieces lose quest protection. Remove only the quest guard. A personal lock must survive.

### P118 Local restitution

JADV-122, A-92. Run scripts/check-database --stories. Repeat an identified attack with two witnesses, reject an unidentified event, settle one incident with a daily deed, then race payment against expiry on a second case. In ContributionTest.witnessedChallenge and witnessedFatalHit verify a single report for a taunt followed by damage and a report from the farmer on a lethal first hit. In ContributionTest.appearanceOnly approach until one witness recognises the attacker. In SessionsTest.deletedOffender interrupt a report, delete its owner and verify delivery of the next one.

### P119 Private journal

JADV-123, A-93. Run scripts/check-database --stories and python3 -B scripts/check-accounts.py --exchange. Group two visitors, share a clue and choose different exits. Inspect both journals and verify the field allowlist, including the absence of another character's warrant. With more than 20 closed chapters use Nächste Seite and Vorherige Seite. Check that the closed chapter IDs differ, current objectives stay visible and daily eligibility is unchanged.

### P120 Learning a specialisation

JADV-124, A-94. Run scripts/check-database --stories and python3 -B scripts/check-accounts.py --classes. Try early entry, all fifteen solo trials and an attempt with a fallen partner. Switch and restore a set. Compare possessions, experience and points. Repeat class tests up to level fifty. Try Unterbrechen twice first. Only Abwarten followed by Unterbrechen completes the Arkanist drill.

### P121 Editing definitions

JADV-125, A-95. Run StudioTest and WizardTest plus python3 -B scripts/check-accounts.py --frontier --wizard --studio. Create an item and a derived NPC. Test malformed values, missing code, inactive mode and privilege withdrawal.

### P122 Connected rule forms

JADV-126, A-96. Run StudioTest and python3 -B scripts/check-accounts.py --frontier --wizard --studio. Remove the mage weapon, correct it and inspect every class and quality. Try an invalid successor, impossible threshold, incomplete chance row and profitable recipe.

### P123 Isolated preview and exchange

JADV-127, A-97. Run StudioTest and python3 -B scripts/check-accounts.py --frontier --wizard --studio. Repeat two imports at the same instant and seed. Reject unknown origins, account fields, executable additions and trailing data. Compare a local file before adopting it. In the desktop check from P82 start two comparisons in succession. Only one sends blocks. After closing, a delayed callback sends none. After a successful comparison remove the local package and retry. Adoption must remain unavailable until the next successful comparison.

### P124 Atomic publication and restoration

JADV-128, A-98. Run scripts/check-database --stories StudioTest,WizardTest,EditorTest,PricesTest. Merge two authors, reject conflict and revocation, then restore 0 as 3. Check occupied bridge separately. Publish via python3 -B scripts/check-accounts.py --frontier --wizard --studio.

### P125 The meadow adventure

JADV-129, A-99. Run scripts/check-database --stories PerceptionTest,SessionsTest#boss,EncounterTest and python3 -B scripts/check-accounts.py --exchange. Complete the two choices, gather and forge, check victory credit, repeat the same receipt and return after a change of allegiance. Try both contacts separately. Only the smith takes the letter. Only the farmer offers help. Neither action works away from both.

In AdventureProbe check that an early victory leaves the second visitor at the forge. Forge with that visitor, win again, settle the return and reject another acceptance for both characters.

### P126 Audited corrections

JADV-130, A-100. Run scripts/check-database --stories AccountWebTest,ChatTest,GroupsTest. Reject wizard access, an expired preview and a changed wallet at equal balance. Confirm once, purge and replay. Collect a claim before a second confirmation.

### P127 Controlled shutdown and recovery

JADV-131, A-101. Run scripts/check-database --stories AccountWebTest, scripts/check-database --roleplay AbilitiesTest, python3 -B scripts/check-accounts.py --recovery and scripts/check-database --recovery. Check failed activation, transaction boundaries, controlled stop and a single replacement after expiry. Reject an unknown phase, a linked H2 file, a foreign PostgreSQL cluster and an existing pgdata schema before writes.

Check both cells (300,15) and (400,15) independently. Expect both unknown after forced exit and both known after controlled stop and restore. In RewardsCrash require no claim before commit. After commit match stored identities, contents and deadlines to the replayed receipt and collect both pieces.

### P128 Role playing load tests

JADV-132, A-102. Measure 10, 50 and 100 participants. Compare with 19 steps per second, step p95/p99 of 50/100 ms, reply p95/p99 of 150/500 ms, database p95/p99 of 100/500 ms, 128 KiB/s per player, 85 percent heap and 60 FPS. Test slow reading and pool exhaustion in DatabaseIT and simultaneous logins with --logins. Also run SessionsTest.gate. Hold a frame at the output handoff and require independent simulation progress before release. Run LoadCheckTest.cadence for an overrun, an exact slot and clock wrap. Require the next future slot in every case. For counter rates use the reported monotonic interval between the two metrics responses. Validate the selected character after resume and include equipped pieces in the ownership check. simulatedWinners counts only the simulated devices competing for the sword. Guest0 is the visible desktop participant. Reject a task completed after the common deadline even when its result is ready at collection.

Run LoadCheckTest.coverage and stalled. Expect REDUCED with any missing or late slot and observe interruption after the worker starts. SessionsTest.fragments accepts 262144 bytes across fragments and aborts on byte 262145.

### P129 Complete local rehearsal

JADV-133, A-103. Start with `./mvnw clean verify` and run `scripts/check-database` for the isolated PostgreSQL integration test. Run the latter again with each of `--roleplay`, `--economy` and `--stories`. Check the packaged notices with `python3 scripts/check-rights.py packages`. Use a visible desktop and the browser setup described in the development guide. Run `python3 -B scripts/test-isolation.py` and P12. Require exit 2 before demo startup with account settings. Check bounded gates and forced termination, missing or wrong cluster ID and rejection of a reused database. A terminal failure alone permits cleanup. A nested failure with a live child must preserve the directory. Interrupt the first child and check the next one is stopped. In the packaged login error check, confirm that a departed recipient clears and an unconfirmed journal no longer offers the previous actions. Check for zero Lombok archives in the app and server. Run `scripts/check-layout` and `python3 -B scripts/test-isolation.py`. Check four bounded launches, terminal cleanup on launch failure and profile preservation on an unconfirmed exit.

Run `python3 -B scripts/check-accounts.py` separately with `--classes`, `--frontier --wizard --studio`, `--exchange` and `--sessions`. Repeat the two-client choice with `scripts/check-database --exchange`. Verify the two private branches, the shared forge objective, denied editor access after revocation and individual rewards after combat. Run `scripts/check-play` once without a level override and once each with `JADV_TEST_LEVEL=gesperrt` and `JADV_TEST_LEVEL=frei`. Check P105 and P125 through P128 for balance, the rest of the story, operations, recovery and load. Record which steps ran in the desktop app and which used controlled events.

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
