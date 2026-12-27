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
130. [P130 Instance lifecycle](#p130-instance-lifecycle)
131. [P131 Independent turns](#p131-independent-turns)
132. [P132 Payments and checkpoints](#p132-payments-and-checkpoints)
133. [P133 Automatic game updates](#p133-automatic-game-updates)
134. [P134 Fixed zones](#p134-fixed-zones)
135. [P135 Paid crossing](#p135-paid-crossing)
136. [P136 Instance stores](#p136-instance-stores)
137. [P137 Durable orders](#p137-durable-orders)
138. [P138 Repeat a purchase](#p138-repeat-a-purchase)
139. [P139 Check a loadout](#p139-check-a-loadout)
140. [P140 Exercise the village smith](#p140-exercise-the-village-smith)
141. [P141 Check a rectangular level](#p141-check-a-rectangular-level)
142. [P142 Compare visibility](#p142-compare-visibility)
143. [P143 Pan locally](#p143-pan-locally)
144. [P144 Compare terrain](#p144-compare-terrain)
145. [P145 Follow objects](#p145-follow-objects)
146. [P146 Check stationary observers](#p146-check-stationary-observers)
147. [P147 Verify encoding](#p147-verify-encoding)
148. [P148 Check walking routes](#p148-check-walking-routes)
149. [P149 Compare local scheduling](#p149-compare-local-scheduling)
150. [P150 Compare two personal views](#p150-compare-two-personal-views)
151. [P151 Test allocation and recovery](#p151-test-allocation-and-recovery)
152. [P152 Check operational changes](#p152-check-operational-changes)
153. [P153 Maintenance and restore](#p153-maintenance-and-restore)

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

JADV-38, JADV-41, A-104. After packaging run `scripts/check-database --service` with PostgreSQL 17 tools on PATH. Require success on H2 and PostgreSQL. Inspect ServerSettingsTest and the command probe. Expect 12 from the environment, no creation by inspection, identical H2 bytes after readiness, one terminal password across competing PostgreSQL processes, refusal of missing roles and no silent migration, listener or password on a failed service start. P13 covers the mandatory change. Cluster admission is outside this check.

JADV-41, JADV-43, A-17. Run the [two-profile check](DEVELOPMENT.md#schema-migrations) with disposable data. Expect seven DatabaseIT cases, none skipped. Check each schema version once and the committed test row after restart, no rows from the failed write, and identical meadow bytes. A future version and a closed PostgreSQL port must prevent startup. [Repeat the operator steps](OPERATIONS.md#database-profiles). Verify the protocol login with the test account. Check the two columns sent and id in that order after restarting at schema 41. Reject URL overrides of credentials and connectTimeout. Check that the empty-cluster test also detects a PostgreSQL large object.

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

JADV-65 and A-36. Run the load driver with the same database setting throughout. First run `./mvnw -pl world -am test` and check PatrolTest.groundFrame for 128 nearer pieces out of 129 across two pages. Then run the driver with 10, 50 and 100 participants. Compare open connections and active players, two wizards, 1000 NPCs and 10000 pieces in the shared ledger. Each absent paladin owns eight pieces. Expect 9280, 9600 and 10000 local pieces on Grenzland respectively. Verify one owner, one resume and denied escalation. Report processing costs, timing gaps, queries, traffic, memory and rendering separately. Compare against exhaustive search.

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

JADV-102, A-72. Run P64. With claims still listed, a background read must preserve the reminder and a successful collection reporting no continuation must clear it. An empty list always clears it. With 102 claims, collect the last by uppercase UUID, then collect all once. Expect 91 remaining and a continuation notice. Run scripts/check-database --roleplay LootTest,PerceptionTest,SettlementTest and the packaged account check. Halt separate test processes before and after commit. Replay the decision after reopening both databases. Distribute 101 to four, one absent and one dead. Check forty occupied spaces, foreign collection, duplicates, expiry, private minimum and both chat summaries. If a contributor falls in the packaged group test, retain the claims, accept the return to the level start and check weakness before collecting. Also run P80. SessionsTest.deliverAgain loses a successful commit response and fails the first notification. Expect one payment, one completed delivery and an empty pending queue.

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

With `--exercise` require Guest6 and Guest7 to appear disconnected to their partner without either coordinate during each interruption. Confirm both coordinates and the receipts again after return. Read the transitions under `partyVisibility`. For each overload wave compare the four refusal times, `capacity` on the entry path, queue peaks and progress before and after the wave. Require `wave` to show a confirmed move sent after the last refusal. Check fresh admission only at the end. Use `--allocations` to test separate allocation attribution as described in the development guide.

Run the default comparison twice per database. Add `--combat` for the additional melee test. For 30 seconds and five minutes run all four profiles in the operations guide once aligned and once with `--stagger`. Report the full schedule for each layout. Quiet connections require recorded visibility checks. For `move` also compare `visibleInputs`. After five seconds of warm-up test one hour on each standalone store and one hour across services. Assess eight hours separately on the most demanding tested layout. Guest8 travels every 60 seconds. Guest5 reconnects every 300 seconds. Each half hour expect one more purchase and two matching receipts on reconnect. During overload reject all four extra entry attempts. Exclude duplicate ownership after recovery.

Read `duration` per level for all completions including count over 50 ms and maximum. Each `pulse` includes heap and cumulative JVM allocations in bytes and pending work. The `gc` summary covers the entire JVM lifetime. Read `window` for samples without focus, minimized, hidden or under 60 FPS. A showing window can be obscured. At high data rates compare the payload breakdown under `view` per connection. At 85 percent heap repeat the load and check growth following GC pauses. Never extrapolate interrupted runs.

Run LoadCheckTest.reasons and pollResult. Expect five skipped slots for a 250 ms pause and no success for an error packet carrying a frame. Follow the [operator controls](OPERATIONS.md#reference-game-and-checks). Compare the same player count and duration. Check a view row for every guest including Guest0, a new full frame on Guest5 and `avoided = reference - candidates`. Each simulated device must report matching planned totals, two latency distributions and no unexpected errors.

**Server acceptance under JADV-65 and JADV-132, A-102.** Evaluate 10 and 50 players separately on one server for each database. Compare both against every timing limit in JADV-132. Report action latency from schedule and dispatch for each driver, sample count and missed slots. Keep local observations separate. A 100-player stress run supplies diagnostic timings only. At all three tiers fail on unexpected disconnects, unbounded backlog, missing recovery, permission leaks or lost or duplicated confirmed actions. Exclude planned disconnects and explicit capacity refusals from unexpected failures. Investigate the traffic and heap thresholds at every tier. Keep cluster results separate.

**Client acceptance under JADV-51.** Before the separate run specify the client hardware, operating system, JavaFX version, resolution, refresh rate, scene and duration. Keep the game window focused, visible and unobstructed. Record mean, minimum, maximum and intervals below 60 FPS. Compare with the 60 FPS target. If focus or visibility is lost, mark the foreground result inconclusive. An animation callback count alone cannot establish how many frames reached the monitor. Frame rates collected alongside server load are diagnostic only.

Test slow reading and pool exhaustion in DatabaseIT and simultaneous logins with --logins. Also run SessionsTest.gate. Hold a frame at the output handoff and require independent simulation progress before release. Run LoadCheckTest.cadence for an overrun, an exact slot and clock wrap. Require the next future slot in every case. For counter rates use the reported monotonic interval between the two metrics responses. Validate the selected character after resume and include equipped pieces in the ownership check. simulatedWinners counts only the simulated devices competing for the sword. Guest0 is the visible desktop participant. Reject a task completed after the common deadline even when its result is ready at collection.

Run LoadCheckTest.coverage, reduced and stalled. LoadCheckTest.visibleClock checks that 200 ms of extra work at each of 300 readings do not accumulate across the window. Expect REDUCED with any missing or late slot and observe interruption after the worker starts. SessionsTest.fragments accepts 262144 bytes across fragments and aborts on byte 262145.

### P129 Complete local rehearsal

JADV-133, A-103. Start with `./mvnw clean verify` and run `scripts/check-database` for the isolated PostgreSQL integration test. Run the latter again with each of `--roleplay`, `--economy` and `--stories`. Check the packaged notices with `python3 scripts/check-rights.py packages`. Use a visible desktop and the browser setup described in the development guide. Run `python3 -B scripts/test-isolation.py` and P12. Require exit 2 before demo startup with account settings. Check bounded gates and forced termination, missing or wrong cluster ID and rejection of a reused database. A terminal failure alone permits cleanup. A nested failure with a live child must preserve the directory. Interrupt the first child and check the next one is stopped. In the packaged login error check, confirm that a departed recipient clears and an unconfirmed journal no longer offers the previous actions. Check for zero Lombok archives in the app and server. Run `scripts/check-layout` and `python3 -B scripts/test-isolation.py`. Check four bounded launches, terminal cleanup on launch failure and profile preservation on an unconfirmed exit.

Run `python3 -B scripts/check-accounts.py` separately with `--classes`, `--frontier --wizard --studio`, `--exchange` and `--sessions`. Repeat the two-client choice with `scripts/check-database --exchange`. Verify the two private branches, the shared forge objective, denied editor access after revocation and individual rewards after combat. Run `scripts/check-play` once without a level override and once each with `JADV_TEST_LEVEL=gesperrt` and `JADV_TEST_LEVEL=frei`. Check P105 and P125 through P128 for balance, the rest of the story, operations, recovery and load. Record which steps ran in the desktop app and which used controlled events.

### P130 Instance lifecycle

JADV-134, JADV-87, A-57, A-105. From the project root run `./mvnw clean verify`. Repeat `scripts/check-database --roleplay InstanceDirectoryTest,CharacterTest,SessionsTest` and `scripts/check-database --economy CatalogTest` on disposable local databases. Inspect simultaneous admission, rejected initialization, held retirement, a new stay and the 59999 to 60000 ms transition. JourneyProbe must return to zero activations, inventories and pending deliveries on twelve cycles. Compare heap samples at 4, 8 and 12 under similar load. These are allocation observations, not a retained-heap measurement. For A-106 compare KnowledgeTest and JourneyProbe. After eviction read the exact same cells and preserve pending changes. Require zero timers, subscriptions and pages at rest. In AttributesTest expect strength 14, 18 and 11 before switching, after switching and at expiration. During a teleport interrupt a cold page read. The new location must already be indexed exactly once before the retry. On repeated failure the storage exception must remain the direct cause so the session can suspend writes. With storage available, teleport across the bridge and back in one tick. EditorTest must still remember the observed crossing after restart.

Check the weapon change, refused save and respawn in CharacterTest and WarriorTest. An old reference must fail. Confirm that a paid order survives a stale offer and that buyback restores the original edition after restart. Check the local save under P7. This covers one process.

### P131 Independent turns

JADV-135, A-107. Run `scripts/check-database --roleplay LevelLoopTest,ServerSettingsTest,SessionsTest,GameEventsTest,LoadViewsTest` on disposable profiles. Hold the visitor’s receipt read while another character in the same level and a third on the other level each move and advance. After travelling away and back reject the old response, then compare the item, key, revision and ownership to the original receipt. Disconnect while movement is queued, then resume. Check rejection of movement, following, casting and dialogue during suspension. Verify a deferred turn, a frame under persistent lag and cancellation with a simulated two-connection budget. With the controlled clock check four overdue steps, ten overdue steps, repeated wakes, a full mailbox, input on both sides of the cutoff and a retired activation. Check two independent workers and cancellation with four held reads. Compare per-level spacing and processing separately from frame wait. Repeat P128 with the same offered traffic. LoadViewsTest.duration must retain a 52 ms lifetime maximum and a 1 ms maximum in the last 15 seconds after 6001 samples. Require n waits, n builds and n−1 intervals per guest with n frames. Reject incomplete and inconsistent totals with `python3 -B scripts/test-isolation.py`. In SimulationProbe advance the controlled grid by 50 ms only after each move or crossing is queued. Retain the real timeouts and measure real scheduling separately with P128.

### P132 Payments and checkpoints

JADV-136, A-108. Run `scripts/check-database --economy EconomyTest,WriteQueueTest,KnowledgeTest,SessionsTest` on disposable profiles. Force a failed receipt insert, a lost commit response and a failed lookup. Check the buyer after logout, shutdown and restart. Reject a changed payload. Hold one buyer while a peer moves. Check a full queue including pending delivery. Occupy both connections and check progress, timeout and fresh capture after release. At one cutoff offer a crossing, teleport and move. Repeat with an invalid crossing. Reject an obsolete teleport selection after return and verify a lost audit reply. For a minute of simulated movement, compare fifteen checkpoints with actual storage. Deliver older saves after a teleport, departure and return. Check changed and newly discovered pages. Keep accounts readable during a failed checkpoint. Verify login refusal and automatic recovery. Repeat P128 and inspect write timings.

### P133 Automatic game updates

JADV-137, A-109. Run WireTest, PeerTest, MotionTest and DatabaseIT with both stores. Reject unsupported greetings and partial, oversized or out-of-order data. Omit a base. Fill four credits, stall a region and revoke inspection before the next block. Require a filtered baseline. Repeat during a large personal view with a rebuild before finish. Confirm the new base and check the next change. Keep control available at the first rejection and complete a stop between three competing transfers. With three regions and a group reply in progress, rebuild the view without starting a fifth transfer. Keep the whisper and remove stale positions. StreamProbe overlaps three commands on one socket. Leave a group with one pending whisper and keep the editor active. Leave a second player idle and check a pickup without a poll or disclosure of private inventory. Drop the reply and recover exactly one item by receipt after resume. Repeat P128 with and without `--pull` in separate runs. Add `--delay` and inspect queue sizes, bytes and display age.

### P134 Fixed zones

JADV-138, A-110. Run `scripts/check-database --zones`. Start two zones and compete for one of them. Reject a late report, roll back a write that outlives its grant and keep the term lock through the transaction. Retry a reservation directly and over HTTPS. Reject the wrong certificate, changed payload, version and term. Observe the registry outage and recovery, then stop both simulations on booking loss.

### P135 Paid crossing

JADV-139, A-111. Run `scripts/check-database --zones`. Follow one item and five copper through a round trip. Reject a wrong price, stale permit, wrong journey and wrong process. Disconnect before booking, in transit and after activation. Restart the destination. Expect three copper after two journeys. Expire the next permit, reissue and stop the target. Check one refund after 60 seconds. Block the source and verify the open count. Race a safe return with target activation and accept exactly one result. Check a locked target and a missing public socket while internal reservations still work. No debit or loss of control is allowed. Check a stale move and checkpoint and a private map cell on the round trip. Run `scripts/check-database --economy`. In EconomyTest hold a purchase at commit and try to depart. Wait for its receipt before retrying.

Run `scripts/check-database --economy` on H2 and PostgreSQL. Disconnect the buyer during receipt recovery. Wait a simulated minute before settlement. Require the original stay to persist. After settlement release the inventory, wait 59,999 ms, then one more millisecond. Require a new activation on re-entry and reject the previous stay. Hold a second buyer at commit while the first is waiting for receipt recovery. Revoke execution and require shutdown to wait for the remaining write. Neither a retry nor publication to the old owner is permitted.

Run both `scripts/check-database --zones` and `scripts/check-database --targets`. Start with 55 copper and an extra unbound sword. While buying ore for 30 copper, hold the commit, deny travel, log out and stop. Require the stop to wait. Pay 20 for a potion during the next stop and lose the database acknowledgement. Require a failed stop, no early restart and both receipts with five copper left after expiry. Drop the sword on the frontier. Restart the frontier, resend the original request and compare the receipt, position, previous owner and both deadlines. The returning traveller cannot see that sword in the meadow. Stop both processes during the return trip. Require a single pending passage, no controller and three copper left. Repeat the final placement check after the competing settlement. Retrieve each receipt twice through the new connection. Check the starting kit and exact lot IDs, quantities and owner for both purchases after entry and travel.

### P136 Instance stores

JADV-140, A-112. From the project root run `scripts/check-database --targets` with PostgreSQL tools on PATH. Use only its fresh cluster. Verify two database names and two restricted roles. Require both own logins and reject both cross logins. Check instance, level and fallback selection, stable identity after changing defaults, concurrent opening, budget refusal, no retargeting and delayed pool closure. Read two meadow instances and the frontier through one process. Check three independent step reports in one JVM and four in two JVMs. Only public instances accept players. Compete for the last sword across both JVMs. Require one debit, one owner matching the confirmed buyer and an identical receipt after replay. Stop db2 with the public reply held back. The subsequent departure must fail with no new journey or debit. Verify an intervening ownership term, a future writer revision and an unresolved crossing all prevent a move. Compare edition, count, checksum, wallets, item locations and journey receipts before and after the reverse copy.

Repeat P135 with the frontier on db2. Reject a normal user, a running deployment, a stale revision and a damaged copy. During maintenance no node may start. Check the original after cancellation and the new counter after the reverse copy. Disable db2 only. Require a live meadow view, successful meadow restart and failed frontier restart. Count one active authority per instance at most. Keep `scripts/check-database --zones` for the separate registry failure. P62 covers ordinary H2 and PostgreSQL. All databases in this test share one machine.

### P137 Durable orders

JADV-141, A-113. Run `scripts/check-database --economy` then `scripts/check-database --targets` with PostgreSQL tools on PATH. Use only a disposable cluster. In EconomyTest check the same split sale on both stores. Of four arrows sold, two replenish stock and only two remain in the private lot. Drop the receiver reply. Repeat the command, change its body and inspect the oldest disputed order. Require one credit, one refill, blocked new offers during the dispute and an empty queue after restoring the original evidence in the fixture.

Keep reserved ore out of a sword purchase. Exhaust a local offer and unload the activation before re-entry. Require fresh local supply. Block deletion with a pending order, then allow it after settlement. Deliver the same command after deletion and check that stock stays unchanged.

On PostgreSQL stop a child immediately before and after each commit. Inspect the personal receipt, credit, owner, pending order and blocked capacity from a different process. Advance the clock ten minutes. The unpaid unit must stay unavailable. Recover the paid orders and verify one sword per payment. Repeat the race for the last sword across both zones in P136.

### P138 Repeat a purchase

JADV-142, A-114. Run P137 and inspect MarketProbe.views on both profiles. After loading once, preview twice across a change to someone else’s stock. Expect one owner read and one hit. Refuse the first key. Pay once and replay the second. Expect the same receipt and no further full read. Move a shield to the buyer and change its name independently. Require new proposals both times. Lose the commit reply. After restarting check revision two, 960 copper and identical IDs.

In PersistenceProbe hold the read of stock_version after a lost reply. Another player must still move. In StockProbe require JA005 for duplicate equipment slots and reject a name override on a stack. Keep history at 39 and test missing stock_version and a marker above the global version. Require failure of startup and readiness. Restore schema 38 with two temporary drops and migrate again. Remove one and keep the other level’s object unchanged. After a failed readback compare the last bag and revision with the pending frame. Reject a detailed inventory read. Prefer pause and outage notices. Withhold the frame when another refresh changes the bag. After a negative receipt include any concurrent stock change.

On macOS build the application and run `python3 -B scripts/check-accounts.py --market` and `scripts/check-database --market`. Let the two new accounts buy ore and race for the sword. Ignore the responses. Reconnect and verify one sword, one remaining ore and balances of 970 and 1970 copper. Buy, sell and redeem the potion. Check the original ID and 950 copper.

### P139 Check a loadout

JADV-143, A-115. Run PackingTest.personal and AttributesTest.clocks. Compare each proposal with a full scan, including the 188 g stack inside the pack. In CharacterTest.merchant switch from sword and shield to the two-handed weapon, then submit the stale proposal. Expect 8,020 g and three ordinary places. Run PerceptionTest.strengthChange and OwnerCostTest.expired. Lower base strength or reach 100 ms of play. The next step must stop without a stock change. In EquipmentProbe.deadline advance UTC from 99 to 100 ms while processing the inputs. Start with 49 kg, pick up a second sword and require movement at 50.5 kg in the first step and a stop in the second. Re-enter immediately and check the instance clock already reads 100 ms. The local NPC shield’s bonus must end at 100 ms of simulated time.

Run OwnerCostTest.moving. For 100 walkers with eight pieces each and 9,200 ground pieces expect 4,520 g and strength 11 each. Count 100 limit evaluations on step one, none on steps two through five and 100 after the ground replacement. Follow the counting procedure in Development. Run the role-playing and economy tests on both stores. Compare after deposit, reload, purchase, failed crossing, departure and return. Check the absent owner has no carried pieces in the old level.

### P140 Exercise the village smith

JADV-144, A-116. Run BehaviorTest and GameEventsTest. Compare versions 1 and 2, wrong keys and lost visits. Match the decisions after serial and parallel preparation. In split expect 127 and 126 terminal events plus two alarms and one transfer. Reject level 17 and alarm 4,097. In stuck let the child process ignore interruption and require another activation to answer.

Run RolePlayTest on both disposable stores. In SmithProbe compare two menus, confirm one order, hold another and attack. Expect one receipt and one help call. The original sword and shield remain until the next intention phase. In TriggersTest refuse a change with two slots and retry phase one. Verify the narrow wire and the guard across the chunk boundary. Recheck EffectsTest.fivePulses, SettlementTest.reactions, P137 for crash recovery and P139 for carried bonuses.

### P141 Check a rectangular level

JADV-145, A-117. Run `./mvnw -pl server -am -Dtest=PatchTest,ChunkMapTest,RegionsTest,SpatialIndexTest,KnowledgeTest,FrontierTest -Dsurefire.failIfNoSpecifiedTests=false test`. Expect one valid cell at 64 / 32 on the last page of the 65 × 33 layout. A delayed page blocks the crossing. The glass mask marks movement and projectile barriers while admitting sight. Check both directions at trigger boundaries and resume a sprint after eviction without charging for the pause. Check the hidden dragon at 75 m and the light at 150 m. Compare the three bucket sizes with identical seeds. Expect no duplicate hits, no private holdings on the ground and no remaining observer links after departure. Repeat P36 and P38 on the packaged client.

### P142 Compare visibility

JADV-146, A-118. Run `./mvnw -pl server -am -Dtest=VisibilityTest,SightTest,KnowledgeTest,RegionsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Compare the indexed observations with single rays at seed 168. Check both sides of grid edges, corner neighbours, zero range and the last valid field. A rock at 32.5 / 5.5 with a radius of 0.5 m leaves the near face visible from the west. At 0.75 m it covers the approach. A hidden or remembered field between two visible symbols cannot prove a clear line. Repeat after restoring a door, losing a group grant and changing levels. Compare windows and saved pages. On an open 64 × 64 map expect zero precise terrain rays. Record setup time, observation time, memory and precise rays on open and dense maps, including strength 1000 on a large open level.

For the optional paired measurement run `./mvnw -pl world -am -Dtest=VisibilityProbe -DargLine=-Xmx512m -Dsurefire.failIfNoSpecifiedTests=false test`. Read the P142 rows after warm-up round −1. Each pair alternates area proofs and the precise reference at identical positions. Compare initial observation and median and 95th percentile movement observations in nanoseconds. Allocation counts bytes on this thread during the observations, or −1 if unavailable. The open and dense maps have 128 × 128 cells and 100 steps. The 640 × 640 open level uses strength 1000 and three steps. Require identical visible sets and saved pages. Dense terrain may save no rays.

To revert the default, replace `this(original,true)` with `this(original,false)` in `Editions(Terrain original)`. Rebuild both world and server. Repeat both commands. The comparison and measurement explicitly exercise the optimized mode even after the change. For the default mode expect identical observations with individual rays on open terrain.

### P143 Pan locally

JADV-147, A-119. Run `./mvnw -pl server,client -am -Dtest=PersonalMapTest,UpdatesTest,WireTest,KnowledgeTest,TacticsTest,RecoveryTest -Dsurefire.failIfNoSpecifiedTests=false test`. Shift the origin while moving one cell. The old edge must turn grey without a hide message. Correct one covered cell without opening its neighbour. Remove a group grant while stationary. Check the original private value and the 64-page bound. After packaging run `scripts/check-map`. The test JVM sums object sizes once per identity, including shared constants reachable from the local map. It omits static fields, textures and UI objects. Compare the before and after columns within one JVM. Repeat 100 visits with 16 disjoint remembered windows per visit. Measure the reachable map before and after clear. Expect no resident pages after each clear.

After packaging run P38 and `python3 -B scripts/check-accounts.py --frontier --wizard` with isolated profiles. Compare the projected camera window and exploration map pixels in the same JavaFX event. Expect a dark far corner, the grey cave on return and no retained terrain after leaving. Repeat with a fresh profile and withdraw wizard access. Check corrections and strength with synthetic personal inputs separately from the mixed network windows.

### P144 Compare terrain

JADV-148, A-120. Run `./mvnw -pl server,client -am -Dtest=TerrainDeltaTest,UpdatesTest,WireTest,KnowledgeTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Move the eye from 63.5 to 64.5 at y 31.5 with strength 10. Expect seven new values and no hidden-edge list. Compare encoded terrain with the full reference. Close one bridge out of sight and change a visible one. Verify the old grey value, targeted corrections, withdrawal without movement, a missing packet and an empty replacement. Reject version 2, repeated fields and oversized masks. Check the narrowest 32,768 m rectangle and a personal change between polls. Run `scripts/check-database --zones` for the offline upgrade and rejection of an active or inconsistent deployment. Switch between two disjoint regions. Replace a bridge while it is hidden. Expect zero data until a personal observation, then a targeted update or invalidation. After 257 replacements without delivery expect a filtered baseline.

After packaging repeat P38 and P53. Use `python3 -B scripts/check-accounts.py --frontier --wizard` to verify zero cell values on a pan into the unexplored corner and back. After login on another connection, compare the entry parameters and remembered cave. Check denial after leaving the instance.

### P145 Follow objects

JADV-149, A-121. Run `./mvnw -pl server,client -am -Dtest=UpdatesTest,WireTest,PerceptionTest,MotionTest,TargetsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. In movement check the two guards at ticks 1, 4 and 6. Only the tick advances at 4. The turn and the correction at 6 must both replace the same guard. Check a new appearance after departure and a fresh selection after detail loss. Compare the two changed rows in pieces to 120 original rows.

In fire verify that the gesture reaches 0.6 seconds without another actor row. Check the original JSON example, 128 drops plus one light and 256 owned pieces including equipment. Use AccountCheck.namesakes on a new account for distinct list entries, dialogue, group addressing and the non-interactive replacement.

Run P33 and P34 and both database profiles in P12. Race two characters for one sword. Inspect the winner’s receipt after losing the response. Confirm the same historical result after equipping. Only the owner sees the piece ID once it leaves the ground. In pickupAndSplit expect the receipt to retain 20 units after a split into 13 and 7. Verify that a stale reply cannot restore the offer.

### P146 Check stationary observers

JADV-150, A-122. Run `./mvnw -pl server,client -am -Dtest=ProjectionTest,UpdatesTest,WireTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Compare the two simulations in ProjectionTest.crowd and door. Verify each permitted figure, piece and field. In endpoints check a rejected edit before a successful move. In overrun keep one observer current while the second misses 4,097 locations. Only the second needs a new baseline.

Check UpdatesTest.proof and reordered, WireTest.ledger and TacticsTest.permissions for suppression, motion, credit and group withdrawal. After packaging run `scripts/check-map stream` and compare the last column over 100 visits. Repeat P129 with the same clock, duration, number of accounts and database layout. Count reuses alongside searches. Investigate any missing request independently.

### P147 Verify encoding

JADV-151, A-123. From the project root run `./mvnw -pl server -am -Dtest=EncodingTest,AccountPacketTest,WireTest,PeerTest -Dsurefire.failIfNoSpecifiedTests=false test`. Require all four previous byte sequences, exact reconstruction, 32 independent outputs and rejection of malformed and oversized inputs. Check the maximum 4,096 actors and 512 pieces separately. Run DatabaseIT.protocol on the packaged server with `scripts/check-database`. Check the sequence of the last map replacement. Require a positive value during the visit and zero after takeover, close and logout. With the packaged client run `python3 -B scripts/check-accounts.py` and repeat with `--frontier` for pickup, restart and re-entry. Run the ten-player comparison from P128 with `python3 -B scripts/check-accounts.py --rpg-load --smoke --seconds 30`.

Run `scripts/check-encoding` and `scripts/check-map transfer`. Compare identical payload lengths and successful counts on the same machine. Require lower allocation per view for actors, pieces and terrain before adopting a replacement. Review collector pauses, time and rate separately. The transfer test must release every reservation and retain equal receiver state after cancellation and delivery across 100 cycles. This measures buffers, not a whole process.

### P148 Check walking routes

JADV-09, 49, 54, 57, 58, 60, 85, 152 and A-124. From the project root run `./mvnw -pl server -am -Dtest=RouteTest,ExplorationTest,RegionsTest,TravelTest,PatrolTest,NavigationTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Compare the first section for both crossings. A shared bridge must disappear without extending personal knowledge. Check the small and large opening, temporary hold, free passage on release, failed detours, player overlap, teleport, changed radius, budget and invalid target separately.

Move the leader behind the dragon. After two failed detours, twelve further projections and ticks must not restart the search. Check the detour on open ground and switch a deferred walk to an attack, then cancel the attack.

After packaging run `scripts/check-routes`. Require safe segments, the local detour around the lake and no arrival across the wall. Repeat P44. The ring must disclose only the selected destination. A nearer click replaces the interrupted order.

### P149 Compare local scheduling

JADV-51, 65, 67, 72, 132, 135, 136, 145, 152, 153 and A-125. From the project root run `./mvnw -pl server -am -Dtest=TurnBudgetTest,RogueTest,LevelLoopTest,PreparationTest,DrawsTest,LootTest,CadenceTest,PulseTest,ConflictTest,SessionsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Repeat P131 and P132. Require command progress through a held reply, two grades of throttling and recovery, rejection of the old door state and identical decisions after reversed completion. Verify that even the separate 100 ms experiment denies crossing bodies and cancels a spell when its target leaves. Hold 20 consecutive bookings. Expect a protected interval and no duplicate ammunition or poison cost. In the burst check release the first view once the worker queues for the writer lock. Require the step after two views and all 21 distinct results.

Run `scripts/check-database --zones` to test entry into a locked cluster level. Both the full stock read count and the cached private revision must remain unchanged.

Repeat the economy and roleplay checks with `scripts/check-database --economy` and `scripts/check-database --roleplay`. Check the 12 pickup races, twelve PulseTrial rows and movement across x=32. While the pickup commit waits, another visitor on each level must receive the matching movement acknowledgement and actually move. After a lost reply check both the original receipt and the independent equipment change.

After the full package checks run `scripts/check-preparation 2` and `scripts/check-database --turns`. Expect 216 measurement rows for preparation, 60 TurnTrial rows and no mismatch, with 12 personal replies per participant and replay. The full database suite also checks the movement boundary and prints IOTrial for the packaged handshake. Measure again with simultaneous and staggered clients as described in development. Compare actual work and each participant before interpreting time differences. These experiments do not establish multiplayer capacity.

### P150 Compare two personal views

JADV-51, 57, 59, 85, 87, 137, 147–151 and A-119 to A-123. For the controlled comparisons in steps 2 and 3 run `./mvnw -pl world -am -Dtest=ReleaseTest,UpdatesTest,WireTest -Dsurefire.failIfNoSpecifiedTests=false test`. For the account checks use P46 and P48 and run `scripts/check-database` for both storage profiles. DatabaseIT.textures checks the old resource request before the new window. StreamProbe checks receipt recovery on the packaged server.

1. Use two disposable profiles and separate inventory windows. Observe the same sword. Let one player take and equip it. Only that player may see the receipt and the private piece identifier after pickup. The other player can see the weapon when close enough.
2. Run ReleaseTest.bridges. Change both bridges. Each observer sees one change. Grant sight without cartography. Withdraw it without moving. Check that the first player sees the previous grey bridge again until approaching it.
3. Run ReleaseTest.missingPickup and UpdatesTest.visits. Discard a pickup reply, recover it, cross a page boundary and pan away. Reject a receipt for a different request and a replacement with an older revision. Check that two empty test destinations inherit no personal data. On the packaged server travel with the recovered sword. The transfer baseline must clear. The first filtered view still includes the sword. Deliver the old reply again and require an unchanged destination view.
4. Revoke wizard access in the running session. Check that the inspector closes and a normal camera cannot fetch the same hidden resources. On any unexpected disclosure stop delivery and reconnect with matching builds and a new filtered baseline.

### P151 Test allocation and recovery

JADV-154, JADV-138 to 140, A-110 and A-126. Work from the project root on POSIX with the project JDK and PostgreSQL tools from P12. Use only the temporary test credentials.

1. Run `./mvnw -pl server -am -Dtest=VitalSignsTest,OffersTest,PlacementTest -Dsurefire.failIfNoSpecifiedTests=false test`. The local probe responds during a blocked turn. The other activation progresses. Distinguish an idle turn, pending work and a stale observation. A large backlog outweighs a lower player count.
2. Run `scripts/check-database --zones` and `scripts/check-database --targets` separately. Reject a stale write. Distinguish a registry outage from loss of the booking store. Check the independent instance after moving data and losing db2 alone.
3. Run `scripts/check-database --takeover`. Expect one public start per route and one automatic resident slot per host. A late start fails. After a crash during revival find one paid purchase, one confirmed victory and its claims. No reward comes from the interrupted booking.
4. In the same run expect no replacement after 16 seconds of process suspension or one-sided connection loss. Reject the old term at both stores after replacement. Finish the paid journey with a fresh destination pass. On another interruption between stores observe the booking term ahead of the content term. Only after both new confirmations can the new owner respond. Compare the reported last renewal, duration, pending journeys, backlog and lost observed movement with the last safe position. All databases share one host. This test makes no claim of automatic database failover.

5. In the same takeover test interrupt db2 and then db1. Check the target at `Stopped`, the higher ownership term at `Recovered` and the time to the actual game response at `Restored`. The player remains at the crossing for both storage probes. The paid trip must neither charge twice nor stay open. Require `Fenced` evidence of two refused writes and two refused renewals per old term.

### P152 Check operational changes

JADV-155, JADV-39, JADV-65, JADV-74, JADV-84 through 86 and A-127. Use disposable data.

1. Run `./mvnw -pl server -am -Dtest=OperationsTest,AccountWebTest,BehaviorTest,TurnBudgetTest,SessionsTest,GroupsTest -Dsurefire.failIfNoSpecifiedTests=false test`. After 181 samples retain 180. Acknowledgement does not clear a warning. Stop at five minutes or 10000 decisions. Check the alarm, payment and parent reference.
2. Run `scripts/check-database --operations` with PostgreSQL. Send two invitations from A. Only the first acceptance gets the last seat. On B receive the message and public vitals without coordinates. Revoke and restore wizard permission from A. The old inspection stays closed.
3. In the same run submit two changes against the same edition. Only one wins. Wait for both acknowledgements. Pause and resume the instance on B, recheck outstanding work and repeat confirmation. Expect a single effect. Finish the capture explicitly and refuse download without a reason. Confirm the former settings as a new edition. Discard the first confirmation response for the receipt check. The replay must leave the revision unchanged. Verify admission closes and reopens when a write fails and storage recovers.
4. Run `scripts/check-database --targets` and check both additional instances without public admission. Check group admission before travel and stale invitations after departure. When db2 fails look for STORAGE, db2 and CONTENT together in the local log.
5. Run `scripts/check-database` to check repeated migration in DatabaseIT on H2 and PostgreSQL. Existing settings and group state must keep their revisions.

### P153 Maintenance and restore

JADV-156, JADV-43, JADV-65–66, JADV-72, JADV-130–132, JADV-138–141, JADV-154–155 and A-128. Work from the project root using test data.

1. `./mvnw -pl server -am -Dtest=MaintenanceTest,OperationsTest,LevelLoopTest -Dsurefire.failIfNoSpecifiedTests=false test` checks deadlines, combat, reconnection, stop retries and return during a tick pause (`terminalPause`). Expect FEHLGESCHLAGEN after the injected failure and GESICHERT after correction. A lost purchase reply reduces 5000 to exactly 4970.
2. With PostgreSQL 17 on PATH run `scripts/check-database --archive`. Check completion and UTC times for FILE, SERVICE, RESIDENT, SHARED and SPLIT. In RESIDENT three running activations on two databases must share a boot ID. Require a fresh shared ID after release. In SERVICE terminate the lock connection during a blocked startup check and require startup to fail. Terminate it again during service and reject access through the old pool after a fresh start. A resident may retire on its own. During host maintenance the other zone stays available. After a common stop an older db2, missing application, wrong checksum, changed mapping and wrong approval ID block their respective steps.
3. In SHARED fill both slots at the origin after a paid departure and pause the origin. Age the pending passage by 60 seconds in the test. Expect exactly one refund and five coins again at shutdown. In SPLIT change receipt time and travel destination separately before backup and require rejection. In the same run exclude admission before approval and reuse of the old travel proof. After release expect two loot claims, three buyback entries, one victory and one paid purchase. In SHARED and SPLIT four coins remain after one journey. The test excludes actual external settlement. Record that operational review separately. Check P151 with current data independently.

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
