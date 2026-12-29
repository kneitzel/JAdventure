[![UK](images/uk.png) English](ACCEPTANCE.md) · [![DE](images/de.png) Deutsch](ACCEPTANCE_de.md) · [Guide index](README.md)

# Test the shared world

**27 December 2026.** Start with P18 and P21–P23. Use the current verification record for which actions have passed on the desktop. Continue checking server, web, editor and isolated probes independently. Server load and endurance runs remain suspended. Foreground graphics measurements require separate approval under P128.

## Preparation

Use [isolated worlds](OPERATIONS.md#fresh-world). Start P1–P3 in world A, P4 in B, P5–P7 in C. Stop each world before using the same port again. Keep C for the restart. [Automated evidence](VERIFICATION.md) names the matching methods. The manual server example uses port 8877. The automated checks below select a free port. Unless specified otherwise, keep both profiles connected during each observation.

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
18. [P18 jME](#p18-jme)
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
154. [P154 Check private entry and occupancy](#p154-check-private-entry-and-occupancy)
155. [P155 Check instance ending and return](#p155-check-instance-ending-and-return)
156. [P156 Check milestones and reconstruction](#p156-check-milestones-and-reconstruction)
157. [P157 Check loot claims and personal play time](#p157-check-loot-claims-and-personal-play-time)
158. [P158 Check personal quest sites](#p158-check-personal-quest-sites)
159. [P159 Check courtyard wall edges and keys](#p159-check-courtyard-wall-edges-and-keys)
160. [P160 Check four bodies and five class features](#p160-check-four-bodies-and-five-class-features)
161. [P161 Check equipment models and item grades](#p161-check-equipment-models-and-item-grades)
162. [P162 Rehearse the combined courtyard scenario](#p162-rehearse-the-combined-courtyard-scenario)
163. [P163 Read and save an authoring directory](#p163-read-and-save-an-authoring-directory)
164. [P164 Check inheritance and references](#p164-check-inheritance-and-references)
165. [P165 Check and compare content packages](#p165-check-and-compare-content-packages)
166. [P166 Initialize and read H2 world contents](#p166-initialize-and-read-h2-world-contents)
167. [P167 Check local attempts and test mode](#p167-check-local-attempts-and-test-mode)
168. [P168 Check the activation plan](#p168-check-the-activation-plan)
169. [P169 Check large authoring maps](#p169-check-large-authoring-maps)
170. [P170 Check both settlement themes](#p170-check-both-settlement-themes)
171. [P171 Check character starts and resumption](#p171-check-character-starts-and-resumption)
172. [P172 Check settlement protection and safe routes](#p172-check-settlement-protection-and-safe-routes)
173. [P173 Check crossings and arrival grace](#p173-check-crossings-and-arrival-grace)
174. [P174 Check inhabitants and respawn](#p174-check-inhabitants-and-respawn)
175. [P175 Check animal models in play](#p175-check-animal-models-in-play)
176. [P176 Check personal target selection](#p176-check-personal-target-selection)
177. [P177 Check starter gear and ordinary attacks](#p177-check-starter-gear-and-ordinary-attacks)
178. [P178 Check retaliation and pack assistance](#p178-check-retaliation-and-pack-assistance)
179. [P179 Check NPC return and movement correction](#p179-check-npc-return-and-movement-correction)
180. [P180 Check flight and continued effects](#p180-check-flight-and-continued-effects)
181. [P181 Check personal animal loot](#p181-check-personal-animal-loot)
182. [P182 Check local merchants](#p182-check-local-merchants)
183. [P183 Check cooks and quest runs](#p183-check-cooks-and-quest-runs)
184. [P184 Check durable buyback](#p184-check-durable-buyback)
185. [P185 Collect quest finds and clear surplus](#p185-collect-quest-finds-and-clear-surplus)
186. [P186 Check quest delivery and abandonment](#p186-check-quest-delivery-and-abandonment)
187. [P187 Check private quest details and pins](#p187-check-private-quest-details-and-pins)
188. [P188 Rehearse the first playable world](#p188-rehearse-the-first-playable-world)
189. [P189 Check personal group rights at defeat](#p189-check-personal-group-rights-at-defeat)
190. [P190 Check private group quests and hunting demand](#p190-check-private-group-quests-and-hunting-demand)
191. [P191 Check personal experience and weapon practice](#p191-check-personal-experience-and-weapon-practice)
192. [P192 Check allocated equipment budgets](#p192-check-allocated-equipment-budgets)
193. [P193 Check enchantments and sockets](#p193-check-enchantments-and-sockets)
194. [P194 Check opponent budgets and loot value](#p194-check-opponent-budgets-and-loot-value)
195. [P195 Check personal equipment comparisons](#p195-check-personal-equipment-comparisons)
196. [P196 Check revaluation of stored equipment](#p196-check-revaluation-of-stored-equipment)
197. [P197 Check combat simulation and release](#p197-check-combat-simulation-and-release)
198. [P198 Check the offline world editor and existing tools](#p198-check-the-offline-world-editor-and-existing-tools)
199. [P199 Check definitions and their uses](#p199-check-definitions-and-their-uses)
200. [P200 Check map layers and placement](#p200-check-map-layers-and-placement)
201. [P201 Check the quest workflow and local dialogue](#p201-check-the-quest-workflow-and-local-dialogue)
202. [P202 Check play previews and animal models](#p202-check-play-previews-and-animal-models)
203. [P203 Check balancing draft and real stock](#p203-check-balancing-draft-and-real-stock)
204. [P204 Check private wizard world releases](#p204-check-private-wizard-world-releases)
205. [P205 Check local Compose and PostgreSQL recovery](#p205-check-local-compose-and-postgresql-recovery)
206. [P206 Check both databases and the M2 world](#p206-check-both-databases-and-the-m2-world)
207. [P207 Check boss attempts, access and reset](#p207-check-boss-attempts-access-and-reset)
208. [P208 Check summons and full recreation](#p208-check-summons-and-full-recreation)
209. [P209 Check personal quest guidance](#p209-check-personal-quest-guidance)
210. [P210 Check package boundaries](#p210-check-package-boundaries)
211. [P211 Check class data](#p211-check-class-data)

### P1 Connection

**A-147.** After a joint build run the [local game checks](DEVELOPMENT.md#checks). Require PLAY_OK for solo-Robin, solo-Mira, meadow, restart and race. Repeat with respawn and both mill road levels. Compare the two windows. The pair shares a world, each profile has its own tools. Verify one legacy layout question with P23.

- [ ] **JADV-06, 07, 20 · A-01, 02, 08.** Start both profiles. See each other and “2 von 2 online”. Check `lsof -nP -iTCP:8877` per [health check](OPERATIONS.md#health-check). Open a third client using [separate processes](OPERATIONS.md#separate-processes) on the same address and choose Robin. Expect rejection with both original sessions intact. Close the third window. Use a new temporary home for the third client too. Supply `--server` with the running demo address.

### P2 Travel

**Account game.** Click the map at 20 / 15. Switch to 2, redirect to 17 / 17 and press X. Check that the ring changes before the first step and that no hidden path appears. Repeat with a dark cell. Compare H2 with `python3 -B scripts/check-accounts.py --visits`.

- [ ] **JADV-08–10 · A-03.** Click past the rocks, switch to **Laufen** en route and change direction. Both windows should agree on the endpoint. Click in the middle of the pond. Expect “Ziel nicht erreichbar” and no entry into the water.

**Pose profiles · A-155.** Run `./mvnw -B -ntp -pl client -am -Dtest=AnimationQualityTest,MotionTest,DragonTest,ModelQualityTest,DeskTest -Dsurefire.failIfNoSpecifiedTests=false test`. In AnimationQualityTest require 60, 30 and 15 intervals per artificial second. Compare positions and action changes frame by frame across profiles. For six frames with a stationary player and one moving actor, compare five, four and three evaluated poses. Pan away and back. Expect zero samples while the actor is outside the frustum and the current phase on return. Repeat with a fully culled scene node. Withdraw the observation and reuse the name with a new number. Check flight, fire, bite and landing in Einfach and verify that a model switch preserves the grip and phase. Check mouse and keyboard selection in DeskTest.animationQuality. The probe does not measure graphics performance.

### P3 Dragon

**Model · A-145.** Run the [hatchling checks](DEVELOPMENT.md#animations) and `./mvnw -pl client -am -Dtest=DragonTest,ZoneTest,PatrolTest,ProjectionTest -Dsurefire.failIfNoSpecifiedTests=false package`. On macOS run the P27 graphics command with `DragonCheck` instead of `HumanPreviewCheck`. Expect `DRAGON_OK` and `mismatch=0` in both returning views. Check `shaderSkinning` on each visible sample. False means software skinning. Compare both views for walk, run, flight, landing and fire. Hiding must leave zero visible pixels. Re-entry at 1.5 s must restore the same sparks. Compare the separate local meadow exercise below.

- [ ] **JADV-11, 12 · A-03, 04.** Observe at least one full cycle, about 22 seconds with the zone occupied. Cross its path with both actors, including during flight. Expect a detour, wait or cancellation. Fire causes no damage. Visual wing overlap is allowed. Use [ZoneTest](../world/src/test/java/de/jadventure/world/simulation/facade/ZoneTest.java) for exact separation between ticks.

### P4 Competing pickup

- [ ] **JADV-14–16 · A-05, 06.** In B send both actors to the shield before either arrives. Exactly one profile gets it. Both see four ground items. The loser sees “Bereits aufgenommen” if the request reached the server. If the drop was already gone before the second click, repeat in a fresh B. [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) covers repeated IDs and attempts to equip another player’s item.

### P5 Gear and reconnect

- [ ] **JADV-07, 13–19 · A-05–07.** In fresh C use Robin for all pickups and Mira as observer. Follow each row. Count unique pieces, not occupied slots. Mira’s private inventory stays empty.

| Robin’s action | Ground | Inventory | Equipped |
| --- | ---: | ---: | ---: |
| Enter the world | 5 | 0 | 0 |
| Collect all five without equipping | 0 | 5 | 0 |
| Equip both armour parts, sword and shield | 0 | 1 | 4 |
| Equip the greatsword and check the same number in both hand rows of **Ausrüstung** | 0 | 2 | 3 |
| Unequip via **Nebenhand** | 0 | 3 | 2 |
| Sign out and re-enter | 0 | 3 | 2 |

- [ ] When Robin signs out the actor disappears for Mira. Rejoining restores possessions with no pending journey.

### P6 Appearance

**Geometry levels · A-152.** Run `python3 -B jme-probe/detail.py` from the project root. Compare both triangle totals and material counts with the [export steps](DEVELOPMENT.md#animations). Confirm unchanged joint order, inverse bind matrices, anchors, sampled clips and colours. ModelQualityTest.independentFallback uses a local full model and a mismatched simpler file. It checks the fallback for the simple stage while retaining the local full one. ModelQualityTest.matchingAppearance checks that a valid local simple mesh also retains the full colour and texture, including UVs for the simpler geometry. A texture assigned to the simpler export triggers fallback for that export.

**Private variant · A-146.** Follow the [colour experiment](DEVELOPMENT.md#edit-a-colour-without-rebuilding). Start another client without the option and compare the previews. Only the first tunic changes. Put a damaged copy of hatchling.glb in the chosen folder. F8 must report hatchling, Paket and the reason while wardrobe stays local. During the walking preview, switch to the unchanged ranger tunic. F7 and F8 must leave its colour and stride unchanged. In play click open ground after each reload and check that the server confirms the move. Check the inventory with ModelsTest.inventory in P55. Remove the test files and reset. Run P55 below.

**JADV-13, 16, 18, 19, 25, 78 · A-144.** From the project root run the [export checks](DEVELOPMENT.md#animations) and `./mvnw -pl client -am -Dtest=WardrobeTest,GripTest,CharacterPickerTest -Dsurefire.failIfNoSpecifiedTests=false test`. Compare the five loose handles with the equipped versions. The switch to a greatsword must remove both previous hand pieces. The other actor keeps its shield. Require the two moving grips within 0.00001 m during each clip. In P27 try all three suits, change only **Teil → Kopf** with **Stil**, then dye the tunic. Expect unchanged sleeves and no change of ownership. P4, P5 and P74 check the server separately. Compare the following combinations in two windows.

- [ ] **JADV-13, 18, 19 · A-04, 07.** Attack and block with empty hands, shield, sword, sword plus shield and greatsword. Observe the hands in both windows. The dragon keeps its routine.

- [ ] **Separate GLB probe · A-129.** Run the [animation test](DEVELOPMENT.md#animations). Expect `NATIVE_ERROR` for absent SDL, then `MODEL_ERROR` for GLB version 99. The third start must show a green strip bending right and resize from 480 × 360 to 600 × 400 window units. The scanline centres must separate by at least another 10% of the framebuffer width at both sizes. Require `PROBE_OK`, `PROBE_CLOSED` and exit zero. Record video driver, renderer, actual pixel sizes and shader skinning. For `DISPLAY_ERROR`, verify the display and OpenGL support. This test leaves P21 and the game checks above separate.
- [ ] **Human · A-132.** Run the [export check](DEVELOPMENT.md#animations) again after re-export. Require passing positive and negative model tests. In `jme-probe/target` compare `rover-6.png`, `rover-56.png` and `rover-83.png`. Expect two differently coloured tunics and movement only on the left, then only on the right. At least 1% of all pixels must change per step and none on the held side. Record `shaderSkinning` for both sides (`false` means software) and require `HUMAN_OK`.

### P7 Restart

- [ ] **JADV-17 · A-05.** In C equip both armour pieces and the shield, leave the main hand empty. Close both windows. Wait for shutdown. Restart C with the exact same directory. Expect 0 ground items, 2 carried swords and 3 worn pieces. Check the previous position or nearest free point. For an independent copy follow [recovery](OPERATIONS.md#save-and-recovery).

### P8 Respawn

- [ ] **JADV-25–27 · A-06, A-09, A-10.** Start the [two-shield example](OPERATIONS.md#fresh-world) with an empty directory. Collect the western shield twice, waiting three seconds. Compare the two inventory rows and their IDs. Equip each in turn. The other returns to inventory. Mira sees one equipped shield and no private inventory. The eastern offer stays empty once taken.
- [ ] Use [ItemTest](../world/src/test/java/de/jadventure/world/inventory/ItemTest.java) for loose-item CRUD, failed writes, migration and restart.

### P9 Mill road

- [ ] **JADV-28–30 · A-11, A-12.** Check [LevelTest](../world/src/test/java/de/jadventure/world/movement/LevelTest.java). In `gesperrt` require a detour to the bridge at (15, 12.5) and the shield after five seconds. In `frei` require direct passage on the same path.

### P10 World editor

- [ ] **JADV-31–33 · A-13, A-14.** Open [Editor.command](../Editor.command). Replace the lower left forest with grass, undo and redo. Switch levels. Both show the changed map. In `gesperrt` move Robin by one field. The start in `frei` stays in place. Add a timed site and an invisible solid object.
- [ ] Place a start inside the barrier. Saving must fail and leave the previous file intact. Move it onto dry ground. Save a copy, reopen it and [start the game](OPERATIONS.md#start) with this copy. Check the start, item and invisible detour. In **Neue Karte** set all three starts and confirm that the previous map remains available via the level selector.
- [ ] After a full build, run both checks below. [EditorCheck](../editor/src/test/java/org/jadv/editor/EditorCheck.java) runs the packaged launcher in a temporary app copy. Require the template title, two placements loaded by the world module and a second start with world.json. Check native file dialogs manually.

```sh
./mvnw -pl editor -am test -Dgroups=JADV-31,JADV-32,JADV-33
scripts/check-editor
```

### P11 Part editor

- [ ] **JADV-34–36 · A-15, A-16.** Open [Editor.command](../Editor.command). Choose **＋ Neu** under **Bauteile**, name a 5 × 5 part `waldsteg` and paint a stream across grass. Undo and redo the stroke. Put a path and a bridge across the stream. Add a pine, a one-time sword and a shield with a twelve-second delay.
- [ ] Move the shield into the water. Confirm the warning and move it back onto the path. Apply and place the part twice, clear of the starts. Save a copy and reopen it. Check the two swords and shields. Change the part under its own ID, undo once and check both uses. Repeat under a new ID and verify the original stays intact. Cancel another change.
- [ ] Run both checks after building. [PartDraftTest](../editor/src/test/java/org/jadv/editor/model/PartDraftTest.java) checks pickup, independent restocking across a restart and preservation of the file when a neighbouring part blocks a site.

```sh
./mvnw -pl editor -am test -Dgroups=JADV-34,JADV-35,JADV-36
scripts/check-editor
```

### P12 Database

JADV-38, JADV-41, A-104. After packaging run `scripts/check-database --service` with PostgreSQL 17 tools on PATH. Require success on H2 and PostgreSQL. Inspect ServerSettingsTest and the command probe. Expect 12 from the environment, no creation by inspection, identical H2 bytes after readiness, one terminal password across competing PostgreSQL processes, refusal of missing roles and no silent migration, listener or password on a failed service start. P13 covers the mandatory change. Cluster admission is outside this check.

JADV-41, JADV-43, A-17. Run the [two-profile check](DEVELOPMENT.md#schema-migrations) with disposable data. Expect all DatabaseIT cases to pass without skips. Check each schema version once and the committed test row after restart, no rows from the failed write, and identical meadow bytes. A future version and a closed PostgreSQL port must prevent startup. [Repeat the operator steps](OPERATIONS.md#database-profiles). Verify the protocol login with the test account. Check the two columns sent and id in that order after restarting at schema 41. Reject URL overrides of credentials and connectTimeout. Check that the empty-cluster test also detects a PostgreSQL large object.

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

### P18 jME

**Current · JADV-44, A-133.** In a graphical session build the [game](DEVELOPMENT.md#build) and run `./Spielen.command --check-start` then `"./Zu zweit.command" --check-start`. Require `START_OK`, then `START_CLOSED` per process and exit zero. Reject `--player=Falk` before opening a window. Repeat in the [isolated P21 profile](#p21-docking) without the check flag, use [both paths](USER_GUIDE.md#enter) by keyboard and mouse, return with Escape, then close each window independently. The menu and `--check-start` require no server. When playing, choose **Welt verlassen**. Only the test server and temporary save from P21 may be used for the meadow.

**Account form · JADV-37, JADV-38, JADV-42, A-137.** Expect `ACCOUNT_INPUT_OK` in the single default window. Run the [H2 session check](DEVELOPMENT.md#checks). Expect a first password change, two registrations, invalid address and password feedback, logout and three returning accounts after server restart. Verify the last server and absence of credentials in the address file.

### P19 Sessions

JADV-39, JADV-40, JADV-42, A-19. Run P18 with `--sessions` for real socket loss, a 32-second interruption, two competing offers and independent HTTP access. For the manual checks use two game windows and a separate browser. Cut the stream once briefly and once for over 30 seconds. Expect recovery after the short interruption and a new login after expiry. Manually check the progress message during recovery and the outcome in the active view. On success check the account status or the in-game notification, depending on the restored session. Cancel takeover and confirm on a second attempt. Only the second window should stay active. End that session in Chromium, verify a wizard receives HTTP 403 for administration, disable registration and suspend the active user. Expect both new clients to refuse registration and login. Check the exact time boundary separately in P14. Keep eleven takeover offers pending and check that a twelfth is refused. Cancel one and verify the original session still works.

### P20 H2 PostgreSQL

JADV-37 to JADV-43, A-17 to A-19. Use the combined check at the end of the development guide. Confirm P12–P19 on fresh stores. The default Maven run skips the external database case, so check the dedicated run separately. Expect three returning accounts without a second bootstrap, no new access after suspension, unchanged JSON bytes and two playable meadow windows with Homebrew access denied. This covers account data and transport. Figure ownership and discovery are outside this check.

### P21 Docking

For P21–23 create a separate directory from the project root and stay in the same shell. Selecting Robin or Mira alone does not isolate your settings. Repeat the second line for each single launch. For paired starts replace only the command after the variable assignment with `"./Zu zweit.command"`.

```sh
layout_home=$(mktemp -d /tmp/jadv-layout.XXXXXXXX)
JADV_SAVE="${layout_home:?}/save" JADV_PORT=0 JAVA_TOOL_OPTIONS="-Duser.home=${layout_home:?}" ./Spielen.command --meadow
```

JADV-44, A-134. After P18 run `scripts/check-layout` in a fresh test profile. Require exit zero. Also [arrange the tools](USER_GUIDE.md#arrange-tools) manually. Expect borderless full screen on the first single start. Press Alt+Enter, narrow the window and widen it again. As Robin dock inventory on the left, right and bottom in turn. The play area shrinks and the top bar stays accessible. Floating inventory overlays the area. Test 75% through 200% under **Oberfläche**. Camera settings and target stay fixed. Check pointer hits at high pixel density too.

### P22 Tools

JADV-44, JADV-45, JADV-83, JADV-88, A-134. After P21 open every **Ansicht** entry. Empty areas explain missing data. Group inventory and equipment, cycle tabs, detach, resize, collapse and expand. Run `./mvnw -pl client -am -Dtest=DeskTest,ToolsTest -Dsurefire.failIfNoSpecifiedTests=false test`. At 30% opacity `priority` checks interception by a floating tool and pass-through at indicators. A visible gameplay response is pending. Cancel a drag with Escape, focus loss or Alt+Enter. Its placement stays intact. With a menu open Escape closes just the menu. Continue with P79 and P84 for pending in-world actions.

### P23 Layout

JADV-44, JADV-88, A-135. Use Robin and Mira as separate test profiles. Close different tabs, group the others, return to the menu and restart. Verify grouping and visibility per profile. After a paired launch recover the previous single window. After closing the test window run `truncate -s 0 "${layout_home:?}/.jadventure/jme/tools-Robin.bin"` to empty only Robin’s [layout file](OPERATIONS.md#start). Expect defaults only there. Test **Standardlayout**. The P22 test `ToolsTest.profiles` covers two synthetic characters with two views each. Check account character selection separately with P25–P27.

**Former layouts · JADV-44, JADV-83, JADV-88, A-136.** Only test removal on file systems with a Unix link count. Run the [file and dialog checks](DEVELOPMENT.md#docking). Use only this synthetic profile for manual testing, starting at the project root.

```sh
prompt_home=$(mktemp -d /tmp/jadv-prompt.XXXXXXXX) &&
mkdir "${prompt_home:?}/.jadventure" &&
printf '{}\n' > "${prompt_home:?}/.jadventure/layout-game.json" &&
printf '{}\n' > "${prompt_home:?}/.jadventure/layout-game-bad.json" &&
JADV_SAVE="${prompt_home:?}/save" JADV_PORT=0 JAVA_TOOL_OPTIONS="-Duser.home=${prompt_home:?}" "./Zu zweit.command"
```

1. Exactly one window asks about one file. Check that the message covers multiple accounts and the meadow without character identifiers. **Behalten** has focus. Check **Nicht mehr fragen** and cancel with Escape. Close both windows. Repeat only the last command and expect the same question with the box empty.
2. Try **Behalten** with the box checked. On restart the prompt stays hidden. **Alte Anordnungen → Jetzt prüfen** still shows it. Cancel and open **Alte Anordnungen → Wieder fragen**. Close both windows and start again. Both test files must remain.
3. Repeat with a fresh synthetic profile for each combination of keep or remove and the box checked or unchecked. Only explicit removal may delete `layout-game.json`. Keep `layout-game-bad.json` intact. In a separate run replace the valid test file while the question is open. It must remain. Check the reported path. At least one further menu action must work.

### P24 Displays

JADV-44, JADV-45, A-134, A-135. Device check pending. On two physical displays keep ordinary tools inside the game window. Move the wizard map to display two. Disconnect it and check both windows remain reachable immediately and after restart. Record scaling and arrangement.

### P25 Characters

The [separate model preview](#p6-appearance) checks colour and pose independently of the account database. See P27 for the game.

JADV-43, JADV-46, JADV-47, A-22. Run `scripts/check-database` as in P12. On both stores upgrade a populated account database. Race two case variants across owners and two inserts at four characters. Exactly one succeeds in each pair. Reject unknown races, a sixth slot and foreign access. Reopen and compare UUID, name, race and owner.

### P26 Character protocol

JADV-37, JADV-40, JADV-42, JADV-46, JADV-47. Run P12. Compare the binary creation request with the reference bytes. Reject duplicate fields and access before password change. Create Asta, select, try a stale and a foreign ID, take over and resume. Check the same UUID on the replacement connection, no private login in the list and no write on the old connection.

### P27 Character picker

JADV-39, JADV-42, JADV-46–48, A-138. Follow the [development checks](DEVELOPMENT.md#checks) for `--characters`. Check the corrected name, five different classes for Robin, a conflict for Mira, the private lists after restart and the administrator rows over HTTP. Check the confirmed UUID after takeover and short reconnection. Expect no visit. Browser permissions and PostgreSQL are separate checks.

On macOS run the following from the built project with a graphical session. Expect changed frames and `PREVIEW_OK`. Then sign into a disposable game account, open **Spielfiguren → Neue Figur** and change all eight preview options. Change class, cancel and expect no new character. Create two, select one and browse to the other. Expect the initial blue tunic, neutral build and idle pose. Return to the first and check **Ausgewählt**.

```sh
bash -c '. .mvn/temurin.sh; classes="$PWD/client/target"; profile="$(mktemp -d "$classes/preview.XXXXXX")" && cd "$profile" && java -XstartOnFirstThread --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true -Dorg.lwjgl.system.allocator=system -Duser.home="$profile" -Djadventure.check.home="$profile" -Djava.io.tmpdir="$profile" -Dorg.lwjgl.system.SharedLibraryExtractPath="$profile" -cp "$classes/test-classes:$classes/client-0.1-SNAPSHOT.jar:$classes/lib/*" org.jadv.client.HumanPreviewCheck'
```

For the browser use a separate temporary database server. Set the initial administrator password and register Robin and Mira. In the game create Falk5 under Robin and Luna1 under Mira. Sign out of both accounts. Open **Benutzerverwaltung** as admin and check both names and races against the respective owners. Give Robin wizard rights only. In a separate browser profile sign in as Robin and open `/admin` on the same origin. Expect HTTP 403. Stop the test server afterwards.

### P28 World entry

AccountSessionTest.worldControls checks Escape and an explicit click on **Welt verlassen**. In refusedDeparture remove a guard before denying the departure. The first resumed frame must already exclude the guard. Reject an admission or departure reply without the associated change of visit in missingVisitBoundary.

A-139. Run `--visits` and the graphics check from [Development](DEVELOPMENT.md#checks). Expect `PERSONAL_SCENE_OK`. With an isolated test account select the character in P27 and choose **Welt betreten**. Open **Ansicht → Charakter**. Verify the name and class, height 180 cm, radius 43 cm, vision 100 and visibility 100%. Press Escape, verify the selected character, enter again and use **Welt verlassen**. SessionsTest.admissionFailure and rejectedLegacyEntry must leave the character available for retry.

JADV-40, JADV-43, JADV-47, JADV-48, A-23. Run P12 and P27. Two sockets move independently from the same spawn. Verify saved, obstructed and unknown-level returns in DatabaseIT.locations. SessionsTest.checkpoint reads before and at ten seconds, after loss, resume and logout. Confirm one stationary actor after transfer and no old control. The desktop must display vision 100 and return to selection.

### P29 Ownership

JADV-43, JADV-48, A-24. Run P12 and P27. DatabaseIT forces a foreign-key failure after the stock write. Expect identical stock including deadlines. Race two sockets for the same sword. Exactly one inventory contains it. Test replay after unequipping and replace the sword with a two-handed weapon. Compare the observer projection and the exact stock after restart. Check refill at the deadline. The desktop test clicks the sword and finds the main hand occupied after restart.

### P30 Deletion

In the P27 test account choose **Figur löschen …** and check the complete name. Escape keeps the character. Reopen, check the name and choose **Endgültig löschen**. Refresh the list. Only this entry may disappear.

JADV-40, JADV-43, JADV-46, JADV-48, A-25. Run P12 and P27. Cancel the deletion of Abschied, verify two entries, confirm and expect just Luna1 after restart. Check the web list. SessionsTest expires a confirmation. DatabaseIT rejects stale IDs, a wrong name and a foreign owner. After forced rollback compare ownership, location and deadlines. After confirmation expect the other character unchanged, a free name and a new UUID.

### P31 Account world

JADV-39, JADV-40, JADV-43, JADV-45–48, A-22 to A-25. Run the combined checks on a fresh checkout. Verify P25–P30 on both stores, including the upgrade. In each desktop run register two accounts, fill five slots, try a collision, confirm the preview and collect a sword. After restart expect the same occupied hand, the correct names per account in Chromium and no deleted character. Repeat P20–P23 and record the actual number of displays separately for P24.

### P32 Landing

JADV-49, JADV-48. Run PatrolTest with the world tests. Cross a segment under all four flag combinations. Terrain always stops travel. Activate a blocker mid-route and verify no step through it. Occupy the landing spot at tick 181 and clear it for 182. Expect flight through 181, landing from 182 through 189 and walking from 190 without displacement. With no obstruction check landing at 0.2 s for the delayed observer in ProjectionTest.landing. Rejoin a vacant world past a refill deadline and count one new offer. Run ContributionTest.provokedFlight and freeReturn with PatrolTest.occupiedByGuard. During pursuit and return, keep the flight clock until the space below is clear of players and residents. A waiting guard also delays landing. With a player underneath, expect flight through encounter reset at tick 486. Clear the spot and expect landing at 487.

### P33 Sequence gaps

For the current game run the following regression. Compare the recipient after a gap, a competing identity and a rollback with the permitted replacement. Check withdrawal under pressure in PeerTest and compare the reconstruction with a fresh personal search in ProjectionTest. Inspect CharacterPickerTest.withdrawal for hidden details.

```sh
./mvnw -B -ntp -pl client,server -am -Dtest=AccountSessionTest,CharacterPickerTest,RecoveryTest,UpdatesTest,PeerTest,ProjectionTest,WireTest -Dsurefire.failIfNoSpecifiedTests=false test
```

JADV-40, JADV-48, JADV-51. Run UpdatesTest and P12. Compare a compact update to the original snapshot, including elapsed animation time. Discard a wire response using poll and confirm that the next regular response starts from zero with the same inventory. Observe another client join and leave. Verify a fresh baseline on takeover and resume and refusal of the previous controller. In RecoveryTest cancel a pending connection before opening and during greeting. Both must close and fail the pre-resume check. In UpdatesTest reject an older full revision until the visit is cleared. Keep the old window across re-entry. Reject the image until the next visible frame. Check the original request number after repair and reject an unsolicited receipt in a manual poll.

### P34 Group selection

**Single window.** Run `./mvnw -pl client -am -Dtest=AccountSessionTest,TargetsTest,MotionTest,FacetsTest -Dsurefire.failIfNoSpecifiedTests=false test`. In groundInput compare two requested destinations with the unchanged camera. In splitGroup expect a closed list. Use FacetsTest.distantMarker for a distant ring in darkness and rejectedMarker for a refusal before a gait reply. Reduce the world height by docking below and check the rejection stays visible. Use S and F to check both labels in the game. Check two real windows separately.

JADV-50, JADV-51, A-26. Run P65. In SocialCheck.overlap Falk and Luna select each other from the shared nameplate. Choose the invitation preview from the context menu. After live chat leave one list open and submit two projected destinations in one render callback. Check the immediate marker and unchanged camera for each. Expect 20 / 15 as the final position and the open choices to close as the players separate. Use staleContext for a withdrawn observation.

### P35 Shared meadow

**Game check pending.** JADV-40, JADV-41, JADV-43, JADV-48–51. In embeddedLifetime expect a zero write delay and only the committed row after reopening. Expect 10, 50 and 100 participants to share one start and reach separate points and return. With 98 test characters still present, two desktop windows each select the other from 100 names. After separation both click the same shield. Only one inventory may contain it. After 61 seconds without players expect exactly one new shield, stable on the next poll. Record preparation and travel times separately. Check the returning observer, dragon, smith and farmer at the start. At the shield, both villagers are out of sight. Check the replacement ID twice there.

### P36 Reference grid

JADV-52, JADV-54, A-27. Run FrontierTest and SpatialIndexTest with the module tests. The empty layout loads one page at the village, a second at x=32. Compare the house with the first placement. Check the river, both bridge edges, forest trail and destinations. Visit 256 more pages and return. At most 128 are resident. Check 100 queries against a full scan of 10,000 seeded positions, including separate boundary and removal cases.

### P37 Reference travel

JADV-41, JADV-43, JADV-52, JADV-54, A-28. Run TravelTest and P12. Walk into the buildings, along the forest path, across the bridge, to the cave and ruin, then reach dragon territory and x=4095. Check every position against the index. Close the bridge after planning and observe a stop on the west bank. DatabaseIT checks a level mismatch, an older meadow store and return data after leaving.

### P38 Free camera

JADV-51–53, A-29, A-142. Run PatchTest. Check both zoom limits and round-trip projection. Pan to the far corner and return with the button. Confirm the same position, less than one whole window drawn, one bounded initial window, no terrain on an unchanged poll, a fresh copy after a lost response and the same destination during remote viewing.

After the full package build run `python3 -B scripts/check-accounts.py --frontier`. Compare CameraRigTest, AccountSessionTest.worldControls and CameraCheck. In an isolated account game dock **Ansicht → Karte** on the left. At 48° check 50%, 100% and 150%. The gold ring stays centred between docks. Use Shift+Right to cross a page. Zoom over a visible landmark in **Frei**. It stays under the pointer unless the centre reaches an edge. A wheel event on a tool leaves zoom unchanged. Choose **Zentrieren**, drag with the right button, then right-click the map. Confirm follow mode and the same destination.

A-151. CameraRigTest.worldMagnification measures 50, 100 and 150 percent in a normal and narrow viewport. At the same window size each projected axis spans half the former distance. DeskTest.sideDockSize checks that the left and right docks remain 280 logical units wide and the menu 42 units high at 1200 × 684. Inspect a player, hatchling and ground items in the game. Resize, click a visible ground point and check the destination ring.

### P39 Village to dragon

**Game check pending.** JADV-51–54. Run P35–P38. Expect the same nine arrivals in both logs, including the house on the chunk boundary and both river banks. Confirm the last point after restart. TravelTest separately invalidates the crossing after assigning the destination. Keep the group and single shield winner checks on both maps. Check the original two profiles, layout and no-Homebrew launch.

### P40 Sight lines

JADV-55 and JADV-56. Run SightTest. At strength 100 check the human at 10, 18.75, 25 and 26 m and a millimetre either side. Expect identity, appearance, silhouette and continued visibility only on exit at the last boundary. Check the coin, dagger, sword, camouflage, dragon and beacon. A wall blocks even at 1 m. Water blocks only travel. Compare the two observers and the distance sample. Also check SightTest.edgeRays. For rays along a grid edge inspect both in-bounds sides. An inspected opaque destination remains visible.

### P41 Separate observers

JADV-51, JADV-55 and JADV-56. Use PerceptionTest with strengths 50 and 100 at the same origin. Check the hidden sword UUID, dragon and light, a wall in the same step, name removal, suppressed destinations and a new baseline during retreat. In DatabaseIT compare the public sword model with the private key, then verify both after an equipment change. Run the two desktop profiles and let both approach the shield.

### P42 Personal terrain

JADV-43 and JADV-57. Run P12, KnowledgeTest, SessionsTest, PatchTest and CameraCheck. Confirm the wall hides the test symbol and that the bridge stays in memory across a fresh observer until rediscovery. Check empty pages for another character, first checkpoint at 10 s, persistence after leaving and cascade on deletion. Repeat storage checks with temporary PostgreSQL.

### P43 Explore from a second profile

JADV-57, JADV-58, JADV-63, JADV-148, A-141, A-142. Check SurfaceReleaseTest.overload and AccountSessionTest.definitionBudget. One definition and three commands fill the queue. Retry an explicit overload only once. Run FacetsTest and the P28 graphics check on a 65 × 33 test level and a 96 × 48 display respectively. Compare released, remembered and unknown pixels. Replace a field without moving the observer. Check late definitions, height markers and full withdrawal. Run P38 from a new home and inspect the road at 17 / 15 after moving to 70.5 / 15.5. Expect a private grey road after recall. In the window check **Ansicht → Karte**, the gold marker and the restored dock after re-entry.

**Game check pending.** JADV-57 and JADV-58. Run the package inspection and P39. Check **Ansicht → Karte**, the marker, dark unknown area and grey cave at 81 / 19 from the dragon district. Sample a rendered pixel, check the restored tool and repeat with a fresh user home. Only the two local profiles continue to receive a complete meadow at entry.

### P44 Travel into darkness

JADV-58. Run TravelTest, P39 and P43. Click the unknown room at 14 / 20 in the docked map and expect arrival at the cell centre. Follow the remaining eight destinations using the game view. Compare the paired wall test, remembered crossing, actual obstruction and long journey to the far edge. Also check KnowledgeTest.grassFixture and KnowledgeTest.nearFace. Recheck routes when a cell showing a fixed obstacle becomes known, even on grass.

### P45 Crossing after reconnect

JADV-43, JADV-51 and JADV-55–58. Run P35–P44 on fresh builds. Use DatabaseIT.oldCrossing to change the bridge between observations. Compare the first baseline and a resumed session before visiting the bank. Verify the persisted correction. Run the journey on H2 and PostgreSQL, inspect the fresh profile and confirm the application content check.

### P46 Wizard access

JADV-39 and JADV-59. Run WizardTest.access for the admin, ordinary account and wizard. Expect 256 regions and 16,777,216 cells with no change to the personal viewport. Revoke and reinstate the role, disconnect and resume. Each time require explicit activation. In DatabaseIT inspect an empty sword site, remaining seconds and the three loose pieces after the pickup race.

### P47 Direct interventions

JADV-43, JADV-60 and A-32. Run WizardTest.access for role checks and WizardAuditTest with both storage profiles for the focused intervention and audit checks. Reject wizard commands for ordinary and admin accounts and after revocation. Verify invalid teleport, new patrol centre, type change, removal, manual refill, protected inventory and exactly seven successful audit entries. The storage integration's DatabaseIT.interventions additionally exercises an interrupted move and forced rollback.

In the wizard window select a player, the dragon, a loose piece and a vacant site. Use **Bereich** when choosing precise destinations. Prepare each of the seven interventions and check the proposal. Require an explicit second action before submission. Try a position outside the instance, select an item that vanishes before confirmation and revoke the wizard role with a reply outstanding. Check that the normal view keeps only its authorised data and that the wizard list refreshes after each receipt. Compare the confirmed changes with the seven audit rows. AccountSessionTest.wizardWrites covers the graphical creation proposal and the correlated commands through a loopback connection. WizardInterventionTest exercises the target and position guards.

### P48 Wizard window

JADV-44, JADV-59, JADV-137, JADV-147 and A-156. Enter Drachenwiese on a disposable account without wizard rights. Check **Oberfläche** and F10. Grant the role from administration and open the map without signing in again. With one display, check the split and restore the previous game mode after closing. Move and zoom the 2D camera while the normal world remains in motion. Check that the server reports one game session.

Select the dragon by technical key and inspect a hidden object and a vacant site's remaining seconds. Click to centre away from the character, choose **Bereich** and inspect the resulting terrain. Choose **Gesamtsicht** and require 256 of 256 regions in Drachenwiese. Compare the personal map before and after the visit. Close and reopen with the same character and with another character. Check that each gets its own camera and placement. Leave the world and sign out. Revoke the grant while a request is outstanding and verify immediate window withdrawal, a hidden menu after the replacement frame and fresh data after a later explicit reopen. Use [P47](#p47-direct-interventions) for the intervention cases.

On an unlocked desktop, run `python3 scripts/check-accounts.py --wizard-window` after packaging the client and server. The disposable H2 scenario checks the window pixels, focus, continued main scene rendering, temporary mode change, one game connection, grant, closure, reopen, late window events and revocation. A physical display change remains part of [P24](#p24-displays).

- [ ] **Separate window test · JADV-44, JADV-59, A-130.** Run the [two-window probe](DEVELOPMENT.md#wizard-commands). With the map focused for 36 frames, the green strip must move right by over 10% of the game width. The bright map tile moves left one column. Both windows move and resize to 450 × 340 and 360 × 260 respectively. The game must respond after the map closes. Reopening must reset the map camera and ignore late events. Require `WINDOWS_OK moves=2 pans=2 rejected=2 held=0`, `WINDOWS_CLOSED` and exit zero. The test injects F13 and close requests into SDL. Keep the two-display check in P24 separate.

### P49 Wizard regression

JADV-39, JADV-43, JADV-59 and JADV-60. Repeat P45 to P48 from a clean build on both database profiles. Confirm that admin status alone grants no access. Check the original fog after wizard mode and again after reconnect. Compare seven successful operations with their audit entries.

### P50 Draft isolation

JADV-61 and A-33. Use the local file test to save and reopen the two scenarios. Check four brush previews, drag, undo and redo. Compare a 4 × 3 part used at 62 / 14 and 62 / 94 with an independent instance edit. Discard and verify the neighbour, history, bounds and fixed base.

### P51 Atomic edits

JADV-43, JADV-54, JADV-57, JADV-61 and JADV-62. Run EditorTest, FrontierTest, WizardTest and DatabaseIT. Move the second player onto the edge after preflight. Reject both cells. Move back, commit, compare the views. Check stale versus unrelated changes, NPC, item and site constraints, failed storage, layers, restart and checked reversal.

### P52 Online editing

JADV-57, JADV-61 and JADV-62. On a fresh Grenzland database open **Gelände** in the wizard window. Check the bridge part's two uses and its 4 × 3 local area. Select **Laufende Instanz**, pan to 64 / 15 and paint water. Undo, redo and check the draft and confirm that the world still shows the bridge. Add a description, apply version 1 and compare its stored author, time and previous and new values. Stage a restoration, check and apply version 2. Confirm the original bridge and a successful journey after leaving wizard mode.

Try a disjoint edit from the previous base, an overlapping edit and a player moving onto a field after preflight. Check the two requests for history versions in quick succession. Only the newest valid selection takes effect. Close a modified draft and choose **Weiterarbeiten**, then close and choose **Verwerfen**. Repeat while revoking the role at the prompt. The draft and comparison disappear without publication. TerrainWorkbenchTest and AccountSessionTest.wizardTerrain verify the client model. EditorTest covers the durable H2 comparison and live scope constraints. The native P48 driver also exercises the close prompt and authority loss.

### P53 Editor regression

JADV-57, JADV-61 and JADV-62. Repeat P49–P52, scripts/check-editor and the database checks. Compare a 4 × 3 crossing in two sessions, reject occupancy, move the visitor, commit, restart, return and reverse. Check the original and a later instance against two placements of the bridge part.

### P54 Terrain versions

JADV-62, JADV-63 and A-34. Run SurfaceTest, WizardTest and TerrainMaterialsTest. Use the existing DatabaseIT reload check for persistence across a restart. Expect 4 m on grass and 2 m on the swamp after one second. Test independent travel and visibility, bad inputs, separate placements, stale and renewed observations, privilege and two versions after restart.

### P55 Texture checks

**Private model · JADV-18, A-146.** From the project root run `./mvnw -o -B -ntp -pl client -am "-Dtest=HumanPreviewTest,ModelsTest,LocalGlbTest,ModelPaintTest,AccountSessionTest#privateModels" -Dsurefire.failIfNoSpecifiedTests=false test` after the first build. Expect independent catalogues and a move as the first command after reset. Check rejection of broken textures, paths, external references, oversized files and rig or anchor mismatches. The server terrain checks below are separate.

JADV-64 and A-35. Generate a private RGB pattern. Reject wrong size, damaged or oversized data, missing permission and uploads after revocation. Check the stored bytes, no access before observation and successful access afterwards. Expect one download over two cache opens and another after corruption. Supply an image with the wrong digest. Expect the base colour and a working connection. A transport failure must still trigger recovery. Refuse one image request explicitly due to overload. Expect one retry only if the original grant still holds. Open a privileged preview and check that the ordinary profile cache stays empty. Repeat an identical tile 64 times. Check one shared material for the same image and base colour and separate materials for different base colours.

### P56 Terrain palette

JADV-62, JADV-63 and JADV-64. Open **Gelände → Palette**. Preview a solid colour and an original PNG. Edit a field before previewing. Use both the return button and **Als Pinsel** to check that **Weiterarbeiten** preserves the form and **Verwerfen** leaves the separate placement draft intact. Submit once without author attribution and require rejection. Add the origin and image rights, preview, publish and use the confirmed version as a brush. Apply only the marked fields and compare the ordinary game, base-colour map and verified PNG cache. Publish a second version with the same ID. Paint one separate use, compare the first and second placements and restore only the new one. Check a nearby and a distant observer, then let the latter approach and verify the image becomes available.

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

For the standalone image also check JADV-20, JADV-37, JADV-44 and JADV-133. Build the matching target as described in [Build](DEVELOPMENT.md#build). Extract the archive into a fresh path with spaces. Before opening it, compare the actual inventory and archive hash with `python3 -B scripts/package-game.py --verify-image <extracted image> --report <JSON inventory> --archive <archive>`. Use Python on the test machine for the comparison. Run the native launcher itself from the extracted directory with no external Java, Python, Maven, Blender or source checkout available to the process.

Run the launcher with `--check-package --check-output=<new result file>`. Require exit 0 and `PACKAGE_OK` for the expected target. In a separate graphical run use `--check-start` to require `ACCOUNT_INPUT_OK`, `START_OK` and `START_CLOSED`. For the local Wiese run `--two --check-start`. Require one `PACKAGE_DEMO_READY` and two each of `PACKAGE_MEADOW_OK`, `START_OK` and `START_CLOSED`. Add a separate, new `--check-output` filename on each run and wait for exit before reading it. These probes isolate player files, local saves and native extraction. Check normal desktop launch, account play against an independently started server, game assets and leaving in P129.

On Apple Silicon, open the extracted app in Finder. On a HiDPI display switch to windowed mode with Option+Return. Open the account form, focus the username and paste a synthetic accented name from the system clipboard. Verify the text in the window and exit through the menu. Start the same app again from Finder and verify the restored window mode. With an isolated account server, check the second wizard window and orderly closure using the bundled runtime and game JARs.

Copy the extracted image into a disposable directory and remove a single approved native JAR. Require a nonzero result and a named missing library from `--check-package`. Declare a different target in the disposable copy and require the expected target mismatch. The list and the native application also detect mismatched host architecture when their code can execute. A wrong binary may be refused directly by the OS. Record target, artifact hash, native libraries and checks with the result.

On Windows compare the archive hash and the extracted paths, types and bytes. Use the actual x64 EXE to check launchability. Read the named diagnostic report as UTF-8, including messages from the game process. The mode bits in the ZIP and JSON record the build host's file attributes. Windows extraction may assign different file attributes. On macOS and Linux also require the extracted file modes to match the inventory.

**Linux missing display.** From an unrelated working directory run the extracted `bin/JAdventure` in a disposable profile with no X11 or Wayland session. Expect exit 4 and `Keine grafische Sitzung erreichbar` in `~/.jadventure/package-start.txt`. Repeat with `--check-start --check-output=<new file>` and require the same message in the result. Run the normal launcher with an active X11 or Wayland endpoint to check window creation. On a Wayland desktop repeat with an unusable `DISPLAY` and the compositor’s default socket, without `SDL_VIDEO_DRIVER` or `WAYLAND_DISPLAY`. The window must open. Record Xvfb separately from a native desktop. JADV-133, A-159.

### P62 Connection pool

JADV-41, JADV-43, JADV-65, JADV-67, A-17 and A-37. Run the database checks on H2 and PostgreSQL. Reuse an idle session. Hold two transactions at once and verify distinct IDs. A third borrower must time out, then a later query must succeed. Reject invalid limits. Verify rollback, isolation reset and file release. In the admin page check the working limit after restart. Fail connection close after a confirmed write. Expect the committed result.

### P63 Concurrent login

JADV-37, JADV-40, JADV-42, JADV-65, JADV-68 and A-38. Run LoginTest. Hold four sign-ins before password comparison and verify that the game advances with no connection held. Check overflow, timeout, interruption, fresh roles, password changes, reset, disable and stop. On both stores run the packaged login check. With twelve browser and twelve game requests for one account, expect twelve browser sessions, one game owner and eleven offers. Check two completed server updates while the four checks are blocked. Start polling another player at login release. Require at least two frames and advancing ticks even when the logins finish before the next tick.

### P64 Login errors

JADV-37, JADV-42 and JADV-69. Run P18 and AccountViewTest in disposable profiles. Expect two address warnings and one connection failure. Each must clear the password and finish without writing the history. Check P18 with the correct server and an incorrect password.

### P65 Group failure

JADV-50. With a local desktop and a complete build run `python3 -B scripts/check-accounts.py --social`. The first H2 store has only one visitor. Require `WINDOW_FAILURE group size`, `WINDOW_CLOSED` and exit 1 without a native crash. With a fresh store check two normal exits, P34, P80, P81 and P82. Messages and credentials must stay out of diagnostics.

### P66 Property editions

JADV-70, A-40. From the project root put PostgreSQL 17 tools on PATH and run `scripts/check-database` as in P12. Inspect CatalogTest and both DatabaseIT profiles. Two swords start at 12. After a rename and restart expect 75 on one, suppression then reset to 12 on the other and 22 on a new sword. Reject a cycle, conflicting packages, an unknown type and stale writes. This checks internal server calls only.

### P67 Item migration

JADV-71, A-41. Run `scripts/check-database` as in P12. On H2 and PostgreSQL MigrationProbe copies the legacy stock and adds two shields at the same spot. Reject the final header write after piece inserts. Expect unchanged source bytes, zero partial locations and a successful retry. Move one shield after renaming it. After restart expect two distinct UUIDs, revisions 2 and 0, stock version 43 and rejection of an older writer. This uses synthetic data.

### P68 Inventory receipts

A-148. From the project root with the project JDK and PostgreSQL tools run `scripts/check-database --belongings`. Require BelongingsTest passed on h2 and postgresql. ActionProbe checks concurrent pickup and restart. In BelongingsTest.privateRecovery check store, fetch, drop and destroy at revisions 1–4, lock and unlock at 5 and 6, move, split and two merges through 11. Save the worn set, unequip at 12 and recover the lost application at 13. Apply the same set again at 14 and check the legacy operation at 15. Reject a conflicting key or stale proposal. No other character may receive these receipts.

JADV-72, A-42. Run `scripts/check-database` as in P12. On H2 and PostgreSQL race two copies of one pickup. Expect one application. Equip the piece, restart and repeat the pickup. Compare the original UUID, time, flags and revision 1 while the live revision remains 2. Reject a different target and stale revision. SessionsTest holds 32 callers, rejects the next and verifies full capacity recovery. On disposable H2 reject checkpoints, compare 29999 and 30000 ms and restore writes. Recheck P67 after the next schema change.

### P69 Private resync

A-140. Use the P33 command. In busyLookup keep the view active while the first lookup fails and check one delayed read. In interruptedLookup deny a lookup during a withdrawal. After a new authorised view expect a read with the same key. In earlyEmptyReceipt delay the booking through the first empty reply during pickup and equipment change. Expect the original receipt and no duplicate write. In busyLookup refuse the second read too. After a manual retry expect only a receipt request with the original key.

For the account session use P28 and P33. AccountSessionTest.recoveredInventory must preserve the newer inventory revision while correlating the earlier receipt. Verify the actual equipment after a disconnect in ClientStateCheck. Run AccountSessionTest.itemAdmission, privateItems, managedItems, inventoryRefusals and recoveredManagement. A tick alone must allow a read. A changed position must revoke the earlier storage view. Recover the original key without repeating the write. A receipt ahead of the visible revision must trigger a separate read.

**Game check pending.** JADV-73, A-43. From the project root run the clean verify build, `scripts/check-database` as in P12. In UpdatesTest drop one update, reject forged receipts and read older frames. In DatabaseIT verify a current full inventory, the original pickup receipt after equipping, no receipt for the other player and rejection after takeover. SlowProbe leaves a socket unread after a version error while another character receives advancing ticks. In the app check the sword before and after restart with separate profiles. The controlled gap runs at protocol level. In UpdatesTest accept direct take, equip and unequip receipts. Change one of key, operation or item and expect rejection. Drop the receipt on a replacement frame and expect the original result. Reject an inconsistent second result.

### P70 Server events

JADV-74, A-44. From the root run `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am -Dtest=GameEventsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Expect independent farmers, one private timer, no delivery after retirement, rejection of unknown classes and bad parameters, deterministic interruption, bounded fanout and fault isolation. Verify that a separate H2 reader sees the receipt in the callback and that veto and replay cause no reaction. Use the injected clock for the runtime limit. Reject 257 reactions before copying and reject an alarm without a subscription.

### P71 Visitor conditions

JADV-75, A-45. Run `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am -Dtest=ConditionsTest,GameEventsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Expect one offer for Mira, three for Robin at 99 ms and no discount at 100 ms. The fixed draw remains 7. Check all seven grades, invalid negation, cycles, nested groups, integer precision and suppressed values. No hidden reason should reach an offer. This checks the server decision independently of the desktop.

### P72 Village smith

JADV-76, A-46. Run scripts/check-database --roleplay. Compare concurrent visitors before and after the first introduction. Check rejection on timeout, walking away, foreign ticket, changed relation and respawn. Introduce the character in one desktop profile. After restart expect a returning greeting for that character and an independent initial greeting for the second.

For the local native account client run `python3 -B scripts/check-accounts.py --workshop` after building. At the same smith both windows initially offer **Vorstellen**. After introduction only the first character sees **Besondere Waren**. The second keeps its own choices.

### P73 Stack quantities

JADV-77, A-47. Run clean verify and the two isolated database profiles from P12. PackingTest checks 17 plus 10, 40 slots, overflows, split and merge, and a one gram change either side of every threshold. PackingProbe restores after transfer, checks a retired receipt and races two recipients. Expect one successful action and 21 potions weighing 5,250 g in total. UpdatesTest rejects foreign quantities. Also check PerceptionTest.strengthChange. Apply changes in effective carrying capacity before the next movement step, even with unchanged possessions.

### P74 Bags and sets

JADV-78, A-48. Run scripts/check-database --roleplay and clean verify as in P12. GearTest exercises four positions, an arrow-only quiver, forbidden nesting, the weight reduction, two rings and cyclic requirements. A two-handed weapon replaces both hand items only with enough space. EquipmentProbe saves a preset, loads it in a separate transaction, fills the fourth bag, reloads the committed contents and rejects a different owner or missing UUID. Expect RolePlayTest to report both profiles. In BelongingsTest.outfits an additional ring keeps both sets active at revision 16. Removing the saved bag at 17 clears both matches. Applying the first set restores both at 18 and keeps the ring.

### P75 Effective values

JADV-79, A-49. Run scripts/check-database --roleplay GearTest,PackingTest,AttributesTest,ConditionsTest,GameEventsTest,TravelTest,SessionsTest. Compare both actors with a charm inside a bag and a sword in hand. Expect 25, still 25 after splitting seven arrows, then 20 without the sword. Verify typed values, cache invalidation, private sources, rounding and cycle rejection. Reload the ring from each database and verify a single 32 kg limit.

### P76 Timed effects

JADV-80, A-50. Run scripts/check-database --roleplay EffectsTest,GameEventsTest,AttributesTest,KnowledgeTest,SightTest,TravelTest,SessionsTest. Verify two seven-point pulses per second after refresh through the exact final deadline. Suspend, remove and restore effects. In EffectsTest.overlap save and reload again before dispatch. Expect one expiry notice. In clockOverflow verify all clocks retain their previous values. Confirm a 300 pulse batch splits into 256 and 44. On both stores two stationary figures observe an aura for one step. The second step removes the remote figure but leaves previously observed terrain. Apply blindness and verify that the nearby smith cannot be addressed. In EffectsTest.backlog advance two sets of 256 periodic effects past expiry. All 256 continuous bonuses must still fit and pending pulses must continue to drain. Advance 300 intervals, activate a stronger source and drain without advancing time. Expect 256 then 44, followed by three stronger and two weaker pulses. With 605 intervals, add a stronger continuous bonus after interval 600 for three intervals. Expect 256, 256 and 90 pulses. Also check EffectsTest.delayedResume, EffectsTest.delayedSuspension, GameEventsTest.tiedAlarms. Keep eligibility at the due instant across suspension and restoration. Break ties between otherwise identical alarms in scheduling order. In EffectsTest.stackedDebt check 256 pulses, then 44 old and 212 doubled pulses, then 88 doubled and one tripled after restoration.

### P77 Item variants

JADV-81, A-51. Run scripts/check-database --roleplay CraftTest,GearTest,PackingTest,AttributesTest,ItemTest,EffectsTest,GameEventsTest,TravelTest,SessionsTest. Verify six wand grades for a mage. Reject a sword for that class and a missing variant. Attach strength +5 to a common sword, bind on equip, break and repair it. Release the pool, reopen the database and compare the entire item. Expect 40 kg, 30 kg and 40 kg capacity respectively. Attempt socket removal with and without a smith. Reject a strength overflow even when a temporary penalty masks it. Repeat gem extraction at two different backpack limits.

### P78 Ground and storage

A-148, JADV-25–27, JADV-72–73, JADV-82, JADV-137 and JADV-149. After the package build use `python3 -B scripts/check-accounts.py --visits`. ClientStateCheck.custody deposits five loaves, retrieves them, drops them and disconnects before consuming the answer. Require the original receipt, no quantity for the witness, a denied claim, the same five after pickup and no stale or unconfirmed destruction. In contest require exactly one shield owner. On two disposable P28 accounts follow [Belongings](USER_GUIDE.md#belongings-and-equipment). Select a piece, try B and cancel before trying J. Check the same place and quantity. Repeat with a spare unprotected stack, verify the warning before confirming removal, and close both visits. AccountItemsTest covers both warning levels. AccountSessionTest.inventoryControls checks focus loss, Escape over the world and a click on ore. In stalePiece reject an offer moved before the click and an outdated equipment change. In lostStorage discard a pending storage reply along with the denied access. MeadowItemsTest.appearance excludes visual aliases from pickup. In crowded, cycle through twelve pieces in the same position.

JADV-82, A-52. Run scripts/check-database --roleplay CustodyTest,GearTest,PackingTest,ItemTest,CraftTest,AttributesTest. Deposit a ring and verify zero carried mass and 30 kg capacity. Withdraw, drop, unload and enter again before release. Try owner and guest at 29999 and 30000 ms and pickup at 899999 and 900000 ms. Reject an unsafe terrain change and protected destruction. Race two writers, reopen and count the UUID.

### P79 Personal tools

JADV-83, A-53, A-149. Check layout restoration with P22 and P23. Run `scripts/check-database --roleplay GearTest,PackingTest,EffectsTest,CustodyTest,AttributesTest,ItemTest`. Build both programs, run P68 and P78. In ClientStateCheck.rearrange lock, unlock, split five loaves into three and two and reunite them with the same destination UUID. Check the observer never learns either private quantity. In AccountSessionTest.keyboardInventory discard focus, use Ctrl+Tab to reach inventory, then T and Enter. Expect a single split for one unit at revision 9.

Use [Belongings and equipment](USER_GUIDE.md#belongings-and-equipment) on two disposable profiles. Check **Info**, split a starter stack and merge it again. Pick up the sword, equip with Enter and remove by button. Bind the sword in **Kurzbefehle**, equip with F1 and leave F12 pointing at an unavailable item. Re-enter. Verify the key, protection choice, layout, missing reference and separation from the other character. In **Werte** compare places, load, strength and sources.

Run AccountItemsTest for the second-slot quiver, simultaneous bags, compact controls and rejection after a revision change during dragging. Use AccountSessionTest.timedDetails for a timed effect, a delayed update and a changed strength without a new revision. For learned paths run OutfitsTest, AccountSessionTest.trainer and BelongingsTest.privateRecovery. Missing equipment, a full bag, loss of contact or a changed revision must leave the piece in place. Check ring and capacity limits in P74–P76. Inspect no raw effect cause or foreign quantity.

### P80 Adventure groups

JADV-84, A-54. Run ./mvnw -pl server -am -Dtest=GroupsTest,SessionsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test. Compete for seat six. Change leadership while seat three is locked. Release the successor’s combat first and check the seat stays locked. Verify 29999, 30000, 329999 and 330000 ms, takeover, voluntary departure, refusal, simultaneous memberships, expired offers and a fresh authority. Inspect TacticsTest.permissions and SessionsTest.gate. Check public vitals across levels with no coordinates and an offline seat without live details. Repeat P65. Verify both visible member lists and the explicit confirmation of the invitation. In GroupPanelTest verify the public values in narrow tools.

### P81 Group visibility

JADV-85, A-55. Run ./mvnw -pl server -am -Dtest=TacticsTest,GroupsTest,EffectsTest,TravelTest,FrontierTest,SessionsTest -Dsurefire.failIfNoSpecifiedTests=false test. Give a stationary viewer temporary sight, revoke it, then repeat with mapping. Inspect unknown terrain, anonymous state, the lost route, replacement of the hostile, and the 15 and 60 second boundaries. Use two profiles to confirm admission, a shared pin and following in the game. Run P65. Expect Falk’s pin and active following for Luna. Exercise socialWithdrawal and socialRepair with a late reply. Check invitePreview, lostShift and incompletePin in AccountSessionTest. No stale address, accidental pin or partially decoded marker may survive. Also check firstInvite, seatDuringRefresh and queuedInvite. With both tools initially closed keep the preview until a reply. Hide the controls during handover. Losing a preview must not discard the following chat.

### P82 Live chat

JADV-86, A-56. Run scripts/check-database --roleplay ChatTest,TacticsTest,GroupsTest,SessionsTest. Compare 20 m and 20.01 m, partial names, ignore, a departed member, a disconnected recipient and a sixth attempt. Check content and metadata expiry, purpose and access evidence. Confirm two profiles exchange live messages in the docked chat. Cursor input must leave the camera unchanged. Read 101 records at one timestamp in two pages without overlap. A refused tenth submission keeps its draft. On failed group refresh, seats and following must disappear. The next valid reply must restore the seat. Run P65 and the A-150 development test. In chatQueueFull check the next explicit send after draining the queue. In chatFocus confirm Grüße once and in socialCharacter reject a late message after switching characters. Run pollDuringComposition and socialQueue. Deliver a read between tick and display. Finish Grüße once and check that later successes never hide the first refusal.

### P83 Local travel

JADV-87, A-57. Run `./mvnw -DskipTests package` and `python3 -B scripts/check-accounts.py --travel` from the project root in a graphical session. Use **Ansicht → Reisen** outside the portal, then on both sides at 17.5 / 15. Expect refusal at the first attempt, a fresh view at each confirmed arrival and the original private inventory in both directions. The runner uses one disposable native window and H2. Repeat a crossing with two characters in the same group to verify retained seats and stopped following in the rendered group tool. Check personal knowledge at the destination with P44 and P45 before and after reconnect.

Run `scripts/check-database --roleplay GroupsTest,ChatTest,TacticsTest,TravelTest,SessionsTest,WizardTest`. Use its controlled cases for blocked entry, combat, rollback after a tentative debit, and retry with the same key. Verify six remaining units from ten, a single location, retained exploration and group, isolated local speech, a new NPC after 60000 ms and the same receipt after pool restart. Restore an unknown saved location, a secondary location without a receipt and the confirmed arrival after reopening the pool. `SessionsTest.lostJourney` checks `resync`, a waiting peer, takeover, cleanup, confirmed arrival, return and an earlier receipt that leaves the return intact.

Run `./mvnw -pl client -am '-Dtest=AccountSessionTest#pendingGroupDeparture+localJourney' -Dsurefire.failIfNoSpecifiedTests=false test`. Hold a group action and check that departure and travel wait. On a confirmed change of visit, the older source frame cannot restore its actor or influence the destination baseline. During a queued journey, send a movement input and require no dispatch. With the full wizard workflow, try opening wizard mode during the transition and check the same outcome.

### P84 Target and focus

**JADV-88 · A-143.** Repeat P34. Hold W and change windows. Repeat while holding Space against an enemy. In groundInput and heldAttack expect one stop even under pressure. Verify that staleContext cannot attack and restoreProtection stops a friendly attack after selecting yourself. Repeat with protectWindup after a move and with compactFocus at 280 × 120. Text composition on a physical device remains separate. Repeat with HotkeysTest.protection and conflicts. The original owner keeps an explicit choice after restart. A missing, exchanged or ambiguous file must not disable protection.

Check preview focus and dragging in P22. JADV-88, A-58. Run chatFocus with synthetic SDL events. Check the physical input method separately. Run clean verify. Select overlapping figures with arrow keys, Enter and pointer. Move a detached tool, restore it, test a damaged layout and switch profiles. Enter text while the game is active. Pin a hostile observation, break sight and reintroduce the same label. Neither an old reference nor a forwarded sighting may start an attack. Verify friendly protection before and after explicit opt-out.

**Separate input probe · A-131.** For JADV-37, JADV-83, JADV-86 and JADV-88 run the [input comparison](DEVELOPMENT.md#checks). Require `FIELDS_OK`, `INVENTORY_OK`, `UI_OK`, `UI_CLOSED` for both candidates and exit zero. With the disposable desktop option require `SDL_CLIPBOARD_OK` as well. A dragged inventory title must receive clicks above a covered name field. The game checks P18, P79, P82 and P84 remain separate.

1. Choose a German layout on a test device. Run `python3 ui-probe/check.py --manual Lemur`, then repeat with `--manual Nifty` (Windows `python`). Use invented data only. The first three rows are labelled Name, Kennwort and Chat. The active row has a highlighted outline and the title names it. The probe font covers German letters, digits and common punctuation.
2. Enter `äöüß@é` using AltGr+Q for @ (Option+L on German Mac) and the acute dead key then e. Select all with Ctrl+A or Command+A and check the visible selection background. Cut the selection with Ctrl+X or Command+X. Check that the field is empty and paste the text back. Select all again, copy with Ctrl+C or Command+C and tab to the password. Type `w12`, delete the last character and expect two stars. Select both stars and try Copy and Cut. Both stars remain, and the saved name is still available for paste. Shift+Tab returns to the name. Type `!` and check that it appears after the name. Tab twice, paste with Ctrl+V or Command+V and check the original name from the saved copy. Only the test buffer is used.
3. In chat, try an input method that provides a preview for é. Cancel one composition, commit the next. Check for one insertion. Type w and press Enter. Require one submission and zero movement starts in the title. Record unavailable composition separately.
4. Tab to inventory. Use Right then Enter to confirm slot 2. Drag the blue title and cancel with Escape. Drag a green slot to the other, switch focus away and back before releasing. The confirmed slot must stay unchanged. Repeat without interruption from 2 to 1 and expect slot 1. Enlarge the window. Repeat on the relocated slots. A click on empty space followed by w must now start movement. Close the window and record OS, layout and pass or failure per case without entering or saving personal data.

### P85 Weapon timing

JADV-89, A-59. Run scripts/check-database --roleplay ActionsTest,CraftTest,PerceptionTest,PatrolTest,NavigationTest,GearTest and the client reactor tests. Observe one point spent after four full sprint steps. Test a fleeing target, a wall, elevation, coincident bodies, both sides of the cone, one replaced queue entry and an unchanged interval. Fail storage at step 20 and retry the switch once on each database. Compare an intact mace with a broken one, an off-hand dagger and a replacement sword. Check identity, 1.5 m reach and the unarmed fallback. Run `python3 -B scripts/check-accounts.py --weapons` on a desktop. Leave dagger range during windup. Expect no hit, 100 energy and unchanged items. Check the switch phase, two returned daggers, equipped bow and one confirmed revision.

### P86 Ability sources

JADV-90, A-60. Run scripts/check-database --roleplay AbilitiesTest,ActionsTest,PerceptionTest,SessionsTest. Withdraw a rank-four source while preparing, keep learned rank two and test a shared cooldown across restart. Drain reserved mana, check the life floor and preserve the last fraction through save. At 150 life capacity regain six points after four eligible seconds. Repeat a completed request after pool restart. Check 110 of 120 mana in SkillProbe and SkillPanelTest. Run P93 with the class-specific pools. Interrupt a fireball by moving, returning the reserved ten mana. Expect 162 of 172 after Atemholen 1 and 123 of 138 after a separate priest heal. The packaged build must repeat this profile check. Run refreshedDrag and withdrawal in SkillPanelTest. After refreshing the cooldown accept the old drag source. After withdrawing the grant reject it.

### P87 Damage components

JADV-91, A-61. Run DamageTest, ActionsTest, PerceptionTest, AbilitiesTest and PatrolTest. Check the 2500, 2083 and 2917 basis point intervals. With 100 slash and 20 immune fire, a 40 percent plus 20 block leaves 40. Confirm 50 from the secondary weapon, a single critical result, deduplication and checked overflow. Use seed 23 for the eighth-step release in the account world.

### P88 Simultaneous healing

JADV-92, A-62. Run SettlementTest with DamageTest, ActionsTest, AbilitiesTest, PerceptionTest and PatrolTest. Starting at ten, apply twenty damage with thirty healing to finish at twenty. Redirect thirty of one hundred to a guard protected for twenty. Verify ten lost by the guard despite armour. Test reciprocal links, shield exhaustion, excess healing, ties, capped drain, reflection, simultaneous deaths and one rescue. Also check SettlementTest.deadProtector. Rank only living protectors before transferring damage.

### P89 Spell release

JADV-93, A-63. Run SpellsTest, SettlementTest, DamageTest, ActionsTest, AbilitiesTest, PerceptionTest and PatrolTest. With thirteen mana pay six twice. Interrupt during preparation and cross a school lock boundary. Test an intervening body, individual area permissions, unique chain targets, owner attribution and removal of a summoned spirit from another observer.

### P90 Combat participation

JADV-94, A-64. Run scripts/check-database --roleplay CombatTest,GroupsTest,SettlementTest,PerceptionTest,SpellsTest,SessionsTest and P93. End concurrent links separately. Enter again during recovery. Check both endpoints of the protected road, new allies after area selection, stance at steps 19 and 20 and a reserved seat across delegation. Try a trip at windup and compare status at steps 199 and 200. Check GroupsTest.retainedLeader and seatStillBound for leadership transfer, return and a second departure.

### P91 NPC threat

JADV-95, A-65. Run ThreatTest, CombatTest, PerceptionTest, SpellsTest, SettlementTest, PatrolTest and NavigationTest. Share 200 effective healing among five informed NPCs and expect 20 threat each. Test exact melee and ranged boundaries, renewed and simultaneous taunts, a cyclic alarm, unseen source, pursuit end and the actual counterattack at step 17. Also check PerceptionTest.lastHitAtHome, WarriorTest.dualStrikeAndRespawn. Heal a returning patrol only after settlement if alive and disengaged. Clear temporary effects, wards, links and casts before the smith returns. Compare a large threat value at the exact threshold and one unit above it.

### P92 Boss attempts

JADV-96, A-66. Run EncounterTest, CombatTest, PerceptionTest, SpellsTest, SettlementTest and SessionsTest#boss. Cross three gates at once and confirm actions one and three only. Revive during grace and then exhaust the new 300 steps. Kill both sides together. Reject late entry. Resume, expire the credential and take over the same trial. Reject stale and unprivileged aborts, then admit another visitor after verified abort. Also check EncounterTest.deadlineVictory, PerceptionTest.lastHitAtHome. Publish dragon rewards and schedule respawn only on confirmed victory. A missing target cannot start a smith attempt.

### P93 Combat display

**Switch during motion.** Run ModelQualityTest.phase. Keep the same attack, block, flight, fire or bite preparation frame while changing profile. Confirm the same node, pose, two-hand grip, item, warning and confirmed time. The selected opponent must regain full detail independently of the other body.

**Dragon cues · A-145.** In P3 compare the harmless sparks with two red fangs during attack and no jet. DragonTest.overlap checks the Biss caption. ProjectionTest.hiddenFire closes a door during fire and verifies that the old key is withdrawn. On return compare the new key and elapsed time. The full combat panel exercise follows separately.

JADV-97, A-67. On a local desktop with a complete build run `python3 -B scripts/check-accounts.py --combat`. The disposable H2 instance starts two real game windows. Check P86, protection, the smith’s threat, a block and one strike. Immediately select self. The prior details must disappear. Wait for flight, landing and recovery. Filter by Trefferwert. Expect one result for the attacker, none for the observer, then regular departure. Check stale references and boss phase in PerceptionTest. Check repeated polls in BattlePanelTest.personalResults. Exercise duplicate, descending and malformed numbers in AccountSessionTest.combatValidation. Repeat on the packaged game once available. With a second fireball, select yourself and restore protection. Verify the reservation falls to zero without a hit. In recoveredSkill drop a cast reply, check the exact receipt and reject a different selection.

### P94 Death and recovery

JADV-98, A-68. Run the packaged offline check in P64. Queue a choice during a refresh. A replacement offer or a failed refresh must produce a notice and no submission. An unchanged offer must receive exactly one submission. Run scripts/check-database --roleplay EncounterTest,SettlementTest,PerceptionTest,PriestTest. Race two combat offers, replay the winner and reject it after a second death. Release the pool, log in and check half life, location and two wear charges. Confirm delayed poison victory, simultaneous healing, deadline and weakness. PriestTest.departedDuringRecovery. After a delayed confirmation, a departed body must stay out of the spatial index. The group recall is spent. SettlementTest.choices excludes the start point after ten seconds when only the combat clock is still active. In AccountSessionTest.revivalChoice choose before the next response. The replacement offer must stay untouched. Repeat with the same UUID and observe one sent choice.

### P95 Contribution and eligibility

JADV-99, A-69. Run scripts/check-database --roleplay PerceptionTest,GroupsTest,EncounterTest,SettlementTest. Test steps 19 and 20, a dead healer, repeated membership, expulsion, spectator, flight and explicit world boss. Kill the dragon after resetting a prior attack. Reject a receipt for the old attempt. Delete one of five contributors before booking. Keep the fallen and offline participants. Book 101 copper for four recipients, reopen and replay without a second payout. Start two transactions on the same victory together. Compare both receipts and verify the wallet after restart. Also run `./mvnw -pl world -am -Dtest=ContributionTest -Dsurefire.failIfNoSpecifiedTests=false test`. Expect one hostile credit per successful taunt for both classes and one report after prior healing.

### P96 Personal advancement

JADV-100, A-70. Run scripts/check-database --roleplay AbilitiesTest,AttributesTest. Confirm 36 each from 100 for five heroes. Cross 49 levels, add 12750, replay earlier causes and reject a conflicting amount. Expect two points and 2750 remaining. Raise the cap and apply 2250. Verify level 51, two points and zero rest.

### P97 Quality and opt out

JADV-101, A-71. Run LootTest, CraftTest and GearTest. Verify 1040 gold marks for six eligible heroes with five gold filters and one silver filter. Only the last receives 9900 silver marks. Check all thirty class and grade pairs, insufficient budget, rejected options and random stream position.

### P98 Victory and collection

JADV-102, A-72. Run P64. With claims still listed, a background read must preserve the reminder and a successful collection reporting no continuation must clear it. An empty list always clears it. With 102 claims, collect the last by uppercase UUID, then collect all once. Expect 91 remaining and a continuation notice. Run scripts/check-database --roleplay LootTest,PerceptionTest,SettlementTest and the packaged account check. Halt separate test processes before and after commit. Replay the decision after reopening both databases. Distribute 101 to four, one absent and one dead. Check forty occupied spaces, foreign collection, duplicates, expiry, private minimum and the credited character’s own notice. Check that group chat reveals no personal reward. If a contributor falls in the packaged group test, retain the claims, accept the return to the level start and check weakness before collecting. Also run P80. SessionsTest.deliverAgain loses a successful commit response and fails the first notification. Expect one payment, one completed delivery and an empty pending queue. In AccountSessionTest.rewardReceipt lose a collection reply. Expect the same request and selector in one read after reconnect. RewardsProbe checks a fresh repository view, a foreign character, changed selector and unchanged inventory revision on replay. Run `python3 -B scripts/check-accounts.py --rewards` after a full local build. Two windows enter a disposed H2 scenario with a saved death and personal reward. The returned recipient collects once and the observer receives no claim. The scripted death and return leave no real save files.

### P99 Choosing a class

P27 exercises all five classes at creation. The local career check below covers training and progression. Repeat the class route in the packaged game.

JADV-103, A-73, A-153. Run scripts/check-database --roleplay GearTest,SessionsTest and the packaged account test. Create five classes, compare balances and four level gains. Roll back after reserving gifts and retry twice. Verify the same owner, identifier, name and item. Use a trained level-ten fixture for combat lock, change, return and duplicate allocation. Reject missing and unknown classes. Deny entry to a mage and interrupt training separately. A later choice of paladin must succeed. For the jME class tool run `python3 -B scripts/check-accounts.py --career` after a complete local build. Compare the five personal skill lists and resource pools. Allocate one attribute on the level-15 mage and reenter with the confirmed balance. Check that the mage cannot enable the editor. In AccountSessionTest.careerGrantRefresh reject a failed preview and a skill from a pre-switch response.

### P100 Warrior combat

**Further packaged checks pending.** JADV-104, A-74. Run WarriorTest with the combat and settlement tests. Compare each milestone immediately before and at the threshold. Pay 11 out of 22 for 50 out of 100. Try re-raising early, changing stance, duplicate actions, invalid references, a burst over a second boundary and a dragon strike with both guards active. Also check WarriorTest.dualStrikeAndRespawn. Doppelschlag requires distinct usable weapons in both hands. WarriorTest.dualStrikeAndRespawn checks the sword range 18–26 followed by dagger range 6–10. Activate Abfangen at twelve metres, then approach within ten. Check only the redirected hit and measure off-hand damage separately. In CareerCheck spend 15 stamina on Schwerer Schlag while using the warrior's starting weapon.

### P101 Mage schools

**Further packaged checks pending.** JADV-105, A-75. Run MageTest and SpellsTest. Check 17 paid fireballs without regeneration, rejected next cast, independent frost after a fire lock, continuing burns, channel refund, wall rejection, fixed field, barrier and one companion through path change. Move during preparation in two separate profiles. In CareerCheck refuse a fireball without a valid target. After the Arkanist trial activate the path and check Arkane Welle after reentry.

### P102 Priest and recall

**Further packaged checks pending.** JADV-106, A-76. Verify six pulses for 48, refresh by two priests, surplus healing, unused protection, removal without consuming a beneficial effect, concurrent recall, decline, failure before commit and reset under a sealed boss. Also check PriestTest.lostAcknowledgement, PerceptionTest.fixedCircle. Use the fixed centre for each healing circle pulse and check current group membership. Resolve uncertain acceptance by reading the saved offer identifier before another recall. In PriestTest.openRecall compare the healer and a bystander in an open encounter. In CareerCheck confirm the priest heal spends 15 mana.

### P103 Rogue and ammunition

**Further packaged checks pending.** JADV-107, A-77. Run RogueTest and RolePlayTest on both database profiles. Check two guards, overlap, switching at five, blocked release, last arrow, one charge per contact and restart. In the game, refuse a premature finisher. Also check RogueTest.unlearnMark. Clear Waldläufermarke and its target when the path changes or the level drops from 15 to 14. In CareerCheck refuse a finisher without combo points and reduce an equipped bow's ammunition from 40 to 39.

### P104 Paladin and auras

**Further packaged checks pending.** JADV-108, A-78. Run PaladinTest and SettlementTest. Compare 15 and 15.01 metres, two sources, 32 healing, 27 and 28 life, immunity and all three paths. In the game, cast Handauflegen after integration. Lose level 15 or change paths and verify that Lichtbrücke and Schutzgelöbnis end. After Weihe expires or the caster dies, verify that the ground position is gone. In CareerCheck toggle the Paladin aura on and off and check the personal resource reply.

### P105 Class comparison

JADV-109, A-79. Run BalanceTest twice. Compare 320 BAL rows on levels 1, 10, 25 and 50 with equipment, healer loss, range and bow variants. Confirm a single transfer before absorption and three targets within a cone. Check level 50 medians for warrior damage with equipment, rogue damage with a bow, remaining life after healer loss and redirected damage at range. Check all five additional cost columns and compare same-step charges and gains with AbilitiesTest.physicalPools.

### P106 Prices and purse

JADV-110, A-80. Run scripts/check-database --economy PricesTest,ConditionsTest with PostgreSQL tools available. Verify 123456 as 12, 34, 56, a 52 percent residual at 40 of 100, split invariance, conflicting categories and the preserved long maximum after restart.

### P107 Merchant cart

JADV-111, A-81. Run scripts/check-database --economy. Race two counters for one sword, change the discount, exhaust the personal quota, restart and test just before and at refill. Try a full inventory and missing ore. Both app profiles must confirm their own bread once. Check receipt before and after confirmation in MarketProbe.run. Expect absent and then the original booking. Repeat with packaged clients before closing the package evidence. On a desktop run `python3 -B scripts/check-accounts.py --trade`. Require refusal of an unaffordable preview, then one free personal loaf per visitor. Exercise recoveredCart and ScrollableToolFormTest.changedQuote for repricing, disconnect and exact read-only recovery. In AccountSessionTest.freshTradeReceipt let the reconnect window expire after sending a cart confirmation and a first exchange signature. Sign in again on the same endpoint, then enter the original character. Require deliberate read-only requests with the original key, and the original revision for the exchange. Repeat while changing only the account, endpoint or character and reject both lookups.

### P108 Personal buyback

JADV-112, A-82. Run scripts/check-database --economy. After restart buy back the named enchanted sword and the personal arrow remainder one millisecond before expiry. Reject the dagger exactly at expiry. Verify another character, wrong counter, replay and two shared plus three personal arrows. Attempt 51 new claims and verify that the previous list survives. The same desktop check sells the loose sword, displays the UTC deadline, buys back the original piece and checks that the original balance returns.

### P109 Direct exchange

JADV-113, A-83. Run P12, scripts/check-database --economy PricesTest,PackingTest. Exchange items with both backpacks full. Edit after signing, retry the obsolete signature and verify balances. Cancel a reservation, expire another and gift half a stack. Confirm a sword transfer from two application profiles. Reject an internal split of a reserved item. Check the revision again after a failed transfer. Repeat with packaged clients before closing the package evidence. Exercise exchangeRevision and ScrollableToolFormTest.keyboard with an older signature and a foreign receipt key. Have Luna alone sign revision two. Falk changes the offer. Confirm the loss of consent in revision three. Leave, re-enter and send the same sword with two signatures on a new agreement. exchangeFirstSigner, exchangeAfterImmediateResume and expiredBuyback cover receipt identity, immediate reconnection and leases. Confirm ownership in both windows.

### P110 Training and gathering

JADV-114, A-84. Run scripts/check-database --economy. Teach the same recipe twice. Race two trained miners and verify one ore, one tool point, two tenths for the winner, a retained duplicate manual and no extra progress after reopening. Retry the start after completion. Check that no new work appears and another material is rejected. Try another key or site during a job, then complete the original job.

In the native workshop check cancel the first gather, then gather the same material under a fresh order. Re-enter and verify the learned recipe and the confirmed gathering result in the character’s own history.

### P111 Work at the forge

JADV-115, A-85. Run scripts/check-database --economy. Verify two white swords from six ore and three wood with two tool points. Replay the second receipt during the third preparation, abort, enchant and craft green separately. After losing a completion reply, look up the same unit and compare the receipt and remaining materials. Use the workshop check in P72 for native cancellation. In AccountSessionTest.workshopReceipt inject a cancellation refusal and then a mismatched reply. Expect a running timer first, then a stopped timer with a receipt lookup. Keep the reservation for early or unrelated requests. Change inventory and finish the original order to free its materials. WorkshopProbe.read must retain reservations after a foreign key or earlier unit and release them for a matching cancel. EconomyTest.paidWork interrupts both H2 commit replies. Read the paid receipts, start the next job immediately and verify that an older query preserves it.

AccountSessionTest.workshopReceipt rejects a different unit and keeps the original query after a mismatched reply. The native workshop check also rejects a preview without enough ingredients.

### P112 Continuity across ownership changes

JADV-116, A-86. Run scripts/check-database --economy. Change terms between signatures, buy discounted materials after a second approval, race two sales and check the original after repurchase. Verify one ore after salvage and replay on both profiles.

### P113 Directed service access

JADV-117, A-87. Run scripts/check-database --economy. Check both sides of each boundary. Join at 490, add 20, leave and expect grades +2, +3 and +2. Repeat a cause, reject conflicting membership, change the offer and reopen the database.

### P114 Personal quest history

JADV-118, A-88. Run scripts/check-database --stories. Race two acceptances, publish a second edition, reopen and choose different exits with two characters of one account. Reject stale answers and cycles. Abandon a repeat and verify the first proof.

### P115 Farmer conversations

JADV-119, A-89. Run `scripts/check-database --stories` and P80. Confirm two different replies, invalidate a preview, read a prior receipt and switch allegiance. `SessionsTest.changedOffer` must reject the obsolete definition with an unchanged label, allow a new preview and replay its successful result. Run `python3 -B scripts/check-accounts.py --story` after a build with test classes in a graphical session. Look for independent acceptance under **Ansicht → Gespräch** in two windows, shared clue and distinct branches. Run `./mvnw -pl client -am '-Dtest=AccountSessionTest#storyContact+journalRevision+journalCharacterChange' -Dsurefire.failIfNoSpecifiedTests=false test`. Cancel a delayed preview, carry an offer away and back between display ticks and reject a mismatched receipt without repeating the approval.

### P116 Shared discoveries

JADV-120, A-90. Run scripts/check-database --stories. Share a clue at twelve metres, separate the recipients and repeat after restart. Check a helper after step twenty and three escort outcomes.

### P117 Daily deliveries

JADV-121, A-91. Run scripts/check-database --stories. Hand over two acorns, repeat and deliver the third at 23:59:59 UTC. Repeat after midnight. Try a second delivery exactly at midnight, fill all slots, decline loot and race two reward choices. Store all three acorns. Reject gathering and delivery. Simulate an older surplus, complete the quest and check the three banked pieces lose quest protection. Remove only the quest guard. A personal lock must survive.

### P118 Local restitution

JADV-122, A-92. Run scripts/check-database --stories. Repeat an identified attack with two witnesses, reject an unidentified event, settle one incident with a daily deed, then race payment against expiry on a second case. In ContributionTest.witnessedChallenge and witnessedFatalHit verify a single report for a taunt followed by damage and a report from the farmer on a lethal first hit. In ContributionTest.appearanceOnly approach until one witness recognises the attacker. In SessionsTest.deletedOffender interrupt a report, delete its owner and verify delivery of the next one.

### P119 Private journal

JADV-123, A-93. Run `scripts/check-database --stories`. Group two visitors, share a clue and choose different exits. Inspect both journals and verify the field allowlist, including the absence of another character’s warrant. With more than 20 closed chapters use **Nächste Seite** and **Vorherige Seite**. Closed chapter identities differ, current objectives stay visible and daily eligibility stays the same. In the native `--story` probe check chapter selection, partial daily delivery, one reward and return. With `journalRevision` reject a stale delivery revision, clear pins on return and inspect the exact receipt without replaying the delivery.

### P120 Learning a specialisation

**Further packaged checks pending.** JADV-124, A-94, A-153. Run scripts/check-database --stories. Try early entry, all fifteen solo trials and an attempt with a fallen partner. Switch and restore a set. Compare possessions, experience and points. Repeat class tests up to level fifty. Try Unterbrechen twice first. Only Abwarten followed by Unterbrechen completes the Arkanist drill. In the jME check teach Arkanist by Abwarten followed by Unterbrechen. Verify that learning preserves the base path until explicit activation. Bind Arkane Welle to key 5 after reentry, then switch to Grundklasse and disable that exact binding. In AccountSessionTest.careerPractice reject an old turn and a reply after view loss.

### P121 Editing definitions

**Game check pending.** JADV-125, A-95. Run StudioTest and WizardTest. Create an item and a derived NPC. Test malformed values, missing code, inactive mode and privilege withdrawal.

In the wizard window open **Inhalte → Katalog**. Use **Definition prüfen**, follow **Basis** and **Bezug**, and check effective value and uses. Undo and redo a checked declaration. On macOS arm64, `scripts/check-accounts.py --wizard-window` also exercises native catalogue editing and discard in the existing wizard window on a disposable H2 profile.

### P122 Connected rule forms

**Game check pending.** JADV-126, A-96. Run StudioTest. Remove the mage weapon, correct it and inspect every class and quality. Try an invalid successor, impossible threshold, incomplete chance row and profitable recipe.

On **Verbundregeln**, scroll to edit fields off screen. Recheck the whole form and confirm that refusal preserves the last checked draft.

### P123 Isolated preview and exchange

**Game check pending.** JADV-127, A-97. Run StudioTest. Repeat two imports at the same instant and seed. Reject unknown origins, account fields, executable additions and trailing data. Compare a local file before adopting it. In the desktop check from P82 start two comparisons in succession. Only one sends blocks. After closing, a delayed callback sends none. After a successful comparison remove the local package and retry. Adoption must remain unavailable until the next successful comparison.

In **Vorschau / Datei** compare the package at `jme/spielinhalt.json`. Repeat the preview at 4000 UTC milliseconds and seed 19. Compare a different base and verify that **Als Entwurf übernehmen** stays disabled. StudioWorkbenchTest checks comparison and file controls headlessly.

### P124 Atomic publication and restoration

**Game check pending.** JADV-128, A-98. Run scripts/check-database --stories StudioTest,WizardTest,EditorTest,PricesTest. Merge two authors, reject conflict and revocation, then restore 0 as 3. Check occupied bridge separately.

Check that **Aktivieren** requires a separate confirmation showing the base and **Revision als Entwurf laden** does not change the active revision. Revoke a grant while the studio has an open draft and confirm that reopening is a fresh session.

### P125 The meadow adventure

JADV-129, A-99. Run scripts/check-database --stories PerceptionTest,SessionsTest#boss,EncounterTest. Complete the two choices, gather and forge, check victory credit, repeat the same receipt and return after a change of allegiance. Try both contacts separately. Only the smith takes the letter. Only the farmer offers help. Neither action works away from both.

In AdventureProbe check that an early victory leaves the second visitor at the forge. Forge with that visitor, win again, settle the return and reject another acceptance for both characters.

With the local Temurin JDK selected, use `python3 -B scripts/check-accounts.py --adventure` for one ordinary native character. Start without a finished quest or gathered material. Collect the offered letter, deliver it to the smith, settle the village quest, gather the materials and approve one short sword. Follow the dragon objective through the actual fight. Return to the farmer after the battle reports a peaceful status and confirm the 125-copper reward. Change allegiance, report your return and confirm the 30-copper reward. Check both closed chapters after signing in again. The existing `--story` case continues to verify private branch choices in two windows.

### P126 Audited corrections

JADV-130, A-100. Run scripts/check-database --stories AccountWebTest,ChatTest,GroupsTest. Reject wizard access, an expired preview and a changed wallet at equal balance. Confirm once, purge and replay. Collect a claim before a second confirmation.

### P127 Controlled shutdown and recovery

JADV-131, A-101. Run scripts/check-database --stories AccountWebTest, scripts/check-database --roleplay AbilitiesTest, python3 -B scripts/check-accounts.py --recovery and scripts/check-database --recovery. Check failed activation, transaction boundaries, controlled stop and a single replacement after expiry. Reject an unknown phase, a linked H2 file, a foreign PostgreSQL cluster and an existing pgdata schema before writes.

Check both cells (300,15) and (400,15) independently. Expect both unknown after forced exit and both known after controlled stop and restore. In RewardsCrash require no claim before commit. After commit match stored identities, contents and deadlines to the replayed receipt and collect both pieces.

### P128 Role playing load tests

**Short functional graphics reference check · A-158.** From the project root run `./mvnw -B -ntp -pl client -am -Dtest=GraphicsReferenceTest -Dsurefire.failIfNoSpecifiedTests=false test` and `python3 -B scripts/test-presentation-review.py`. The Java test jumps to selected releases and checks all three actor counts, weapons, flight, fire, landing, camera movement, and separate grouping and visibility cases. The Python test covers FPS, p95, missing presentation data, occlusion, focus loss and exactly 33.3 ms. Run `python3 -B scripts/presentation_review.py docs/examples/presentation-synthetic.csv`. Expect one interval exactly at the boundary and one above it. The report is synthetic and excluded from hardware comparison.

**Short functional adaptive graphics check · A-157.** From the project root run `./mvnw -B -ntp -pl client,server -am -Dtest=AdaptiveGraphicsTest,GpuFramesTest -Dsurefire.failIfNoSpecifiedTests=false package`. Synthetic times check a single hitch, two slow seconds, three seconds of observation, ten seconds with reserve and excluded phases. CPU and GPU pressure lower only the corresponding tier. No tier changes without evidence. Then run `scripts/check-graphics` on a local display. Two disposable launches exercise defaults, the toggle, diagnostic dock, UI scale and restart. The short check exercises the controls. Foreground measurements require separate approval.

**Short functional geometry check · A-152.** Run `./mvnw -B -ntp -pl client -am -Dtest=ModelQualityTest -Dsurefire.failIfNoSpecifiedTests=false package`, then `scripts/check-model-quality` on a local display. Expect six frames and `DETAIL_OK` for each of the hardware and forced software paths. Verify `shader=true/true` for hardware and `shader=false/false` for software. Silhouettes remain visible at ordinary viewing size and restoring full reproduces the full image. ModelQualityTest.cameraFlight follows the same 150% → 50% → 150% camera route for all profiles with a 2600 × 1940 framebuffer. Check each body’s mesh changes in the expected order, including short reversals inside both hysteresis bands. ModelQualityTest.thresholds checks the precise pixel boundaries independently. The functional check leaves foreground measurements to the separately authorised procedure.

With `--exercise` require Guest6 and Guest7 to appear disconnected to their partner without either coordinate during each interruption. Confirm both coordinates and the receipts again after return. Read the transitions under `partyVisibility`. For each overload wave compare the four refusal times, `capacity` on the entry path, queue peaks and progress before and after the wave. Require `wave` to show a confirmed move sent after the last refusal. Check fresh admission only at the end. Use `--allocations` to test separate allocation attribution as described in the development guide.

Run the default comparison twice per database. Add `--combat` for the additional melee test. For 30 seconds and five minutes run all four profiles in the operations guide once aligned and once with `--stagger`. Report the full schedule for each layout. Quiet connections require recorded visibility checks. For `move` also compare `visibleInputs`. After five seconds of warm-up test one hour on each standalone store and one hour across services. Assess eight hours separately on the most demanding tested layout. Guest8 travels every 60 seconds. Guest5 reconnects every 300 seconds. Each half hour expect one more purchase and two matching receipts on reconnect. During overload reject all four extra entry attempts. Exclude duplicate ownership after recovery.

Read `duration` per level for all completions including count over 50 ms and maximum. Each `pulse` includes heap and cumulative JVM allocations in bytes and pending work. The `gc` summary covers the entire JVM lifetime. Read `window` for samples without focus, minimized, hidden or under 60 FPS. A showing window can be obscured. At high data rates compare the payload breakdown under `view` per connection. At 85 percent heap repeat the load and check growth following GC pauses. Never extrapolate interrupted runs.

Run LoadCheckTest.reasons and pollResult. Expect five skipped slots for a 250 ms pause and no success for an error packet carrying a frame. Follow the [operator controls](OPERATIONS.md#reference-game-and-checks). Compare the same player count and duration. Check a view row for every guest including Guest0, a new full frame on Guest5 and `avoided = reference - candidates`. Each simulated device must report matching planned totals, two latency distributions and no unexpected errors.

**Server acceptance under JADV-65 and JADV-132, A-102.** Evaluate 10 and 50 players separately on one server for each database. Compare both against every timing limit in JADV-132. Report action latency from schedule and dispatch for each driver, sample count and missed slots. Keep local observations separate. A 100-player stress run supplies diagnostic timings only. At all three tiers fail on unexpected disconnects, unbounded backlog, missing recovery, permission leaks or lost or duplicated confirmed actions. Exclude planned disconnects and explicit capacity refusals from unexpected failures. Investigate the traffic and heap thresholds at every tier. Keep cluster results separate.

**JADV-51 · separate approval required.** Compare fixed balanced settings with automatic adjustment on identical hardware at 1920 × 1080 and 60 Hz or more. Record actual presentation intervals, scene, GPU, drivers, focus and refresh rate. For 10 and 50 visible figures prefer 60 FPS on average and at most 1% of intervals over 33.3 ms. Use 100 for diagnosis. Report deviations and correct avoidable work where simple. A number alone cannot block acceptance. Lost focus invalidates the run.

For an authorised comparison, use the [device template](examples/presentation-device-template.json) and [existing presentation record procedure](OPERATIONS.md#evaluate-existing-presentation-data). The template contains no measured device data. Traces with render-callback timestamps, missing events or unknown occlusion stay outside the comparison.

Test slow reading and pool exhaustion in DatabaseIT and simultaneous logins with --logins. Also run SessionsTest.gate. Hold a frame at the output handoff and require independent simulation progress before release. Run LoadCheckTest.cadence for an overrun, an exact slot and clock wrap. Require the next future slot in every case. For counter rates use the reported monotonic interval between the two metrics responses. Validate the selected character after resume and include equipped pieces in the ownership check. simulatedWinners counts only the simulated devices competing for the sword. Guest0 is the visible desktop participant. Reject a task completed after the common deadline even when its result is ready at collection.

Run LoadCheckTest.coverage, reduced and stalled. LoadCheckTest.visibleClock checks that 200 ms of extra work at each of 300 readings do not accumulate across the window. Expect REDUCED with any missing or late slot and observe interruption after the worker starts. SessionsTest.fragments accepts 262144 bytes across fragments and aborts on byte 262145.

### P129 Complete local rehearsal

JADV-133, A-103. Build the game and run the relevant functional tests for the client and protocol. Use `python3 -B scripts/check-rights.py packages` for the installed game, editor and server inventories. Use P18 for the menu. Performance and endurance measurements have their own acceptance in P128.

First verify the exact extracted game package through [P61](#p61-local-operation). From that image, use the normal launcher for account play against the chosen server and for the paired local meadow. Open the account and local world, inspect the GLB model in the game and close both local windows. Record platform and physical display coverage separately.

On isolated H2 profiles, run `scripts/check-accounts.py` separately with `--adventure`, `--story`, `--workshop`, `--travel`, `--visits` and `--wizard-window`. Require the continuous farmer-to-return route, distinct private branches, workshop receipts, both travel directions, visit resumption after restart and wizard revocation with an open draft. Use P125 for the scoped server checks on H2 and PostgreSQL. Record device and platform gaps with P21 and P24 separately.

### P130 Instance lifecycle

JADV-134, JADV-87, A-57, A-105. From the project root run `./mvnw clean verify`. Repeat `scripts/check-database --roleplay InstanceDirectoryTest,CharacterTest,SessionsTest` and `scripts/check-database --economy CatalogTest` on disposable local databases. Inspect simultaneous admission, rejected initialization, held retirement, a new stay and the 59999 to 60000 ms transition. JourneyProbe must return to zero activations, inventories and pending deliveries on twelve cycles. Compare heap samples at 4, 8 and 12 under similar load. These are allocation observations, not a retained-heap measurement. For A-106 compare KnowledgeTest and JourneyProbe. After eviction read the exact same cells and preserve pending changes. Require zero timers, subscriptions and pages at rest. In AttributesTest expect strength 14, 18 and 11 before switching, after switching and at expiration. During a teleport interrupt a cold page read. The new location must already be indexed exactly once before the retry. On repeated failure the storage exception must remain the direct cause so the session can suspend writes. With storage available, teleport across the bridge and back in one tick. EditorTest must still remember the observed crossing after restart.

Check the weapon change, refused save and respawn in CharacterTest and WarriorTest. An old reference must fail. Confirm that a paid order survives a stale offer and that buyback restores the original edition after restart. Check the local save under P7. This covers one process.

### P131 Independent turns

JADV-135, A-107. Run `scripts/check-database --roleplay LevelLoopTest,ServerSettingsTest,SessionsTest,GameEventsTest,LoadViewsTest` on disposable profiles. Hold the visitor’s receipt read while another character in the same level and a third on the other level each move and advance. After travelling away and back reject the old response, then compare the item, key, revision and ownership to the original receipt. Disconnect while movement is queued, then resume. Check rejection of movement, following, casting and dialogue during suspension. Verify a deferred turn, a frame under persistent lag and cancellation with a simulated two-connection budget. With the controlled clock check four overdue steps, ten overdue steps, repeated wakes, a full mailbox, input on both sides of the cutoff and a retired activation. Check two independent workers and cancellation with four held reads. Compare per-level spacing and processing separately from frame wait. Repeat P128 with the same offered traffic. LoadViewsTest.duration must retain a 52 ms lifetime maximum and a 1 ms maximum in the last 15 seconds after 6001 samples. Require n waits, n builds and n−1 intervals per guest with n frames. Reject incomplete and inconsistent totals with `python3 -B scripts/test-isolation.py`. In SimulationProbe advance the controlled grid by 50 ms only after each move or crossing is queued. Retain the real timeouts and measure real scheduling separately with P128.

### P132 Payments and checkpoints

JADV-136, A-108. Run `scripts/check-database --economy EconomyTest,WriteQueueTest,KnowledgeTest,SessionsTest` on disposable profiles. Force a failed receipt insert, a lost commit response and a failed lookup. Check the buyer after logout, shutdown and restart. Reject a changed payload. Hold one buyer while a peer moves. Check a full queue including pending delivery. Occupy both connections and check progress, timeout and fresh capture after release. At one cutoff offer a crossing, teleport and move. Repeat with an invalid crossing. Reject an obsolete teleport selection after return and verify a lost audit reply. For a minute of simulated movement, compare fifteen checkpoints with actual storage. Deliver older saves after a teleport, departure and return. Check changed and newly discovered pages. Keep accounts readable during a failed checkpoint. Verify login refusal and automatic recovery. Repeat P128 and inspect write timings.

### P133 Automatic game updates

Use the P28 functional check for the current client. The idle witness receives changes without a new request. Only the owner sees the private piece ID. Check the original operation and item after reconnection. Keep performance runs suspended.

For a visit change see [P83](#p83-local-travel). `AccountSessionTest.localJourney` releases the new visit and sends a late frame from the source. Only the fresh destination frame is applied.

JADV-137, A-109. Run WireTest, PeerTest, MotionTest and DatabaseIT with both stores. Reject unsupported greetings and partial, oversized or out-of-order data. Omit a base. Fill four credits, stall a region and revoke inspection before the next block. Require a filtered baseline. Repeat during a large personal view with a rebuild before finish. Confirm the new base and check the next change. Keep control available at the first rejection and complete a stop between three competing transfers. With three regions and a group reply in progress, rebuild the view without starting a fifth transfer. Keep the whisper and remove stale positions. StreamProbe overlaps three commands on one socket. Leave a group with one pending whisper and keep the editor active. Leave a second player idle and check a pickup without a poll or disclosure of private inventory. Drop the reply and recover exactly one item by receipt after resume. Repeat P128 with and without `--pull` in separate runs. Add `--delay` and inspect queue sizes, bytes and display age.

### P134 Fixed zones

JADV-138, A-110. Run `scripts/check-database --zones`. Start two zones and compete for one of them. Reject a late report, roll back a write that outlives its grant and keep the term lock through the transaction. Retry a reservation directly and over HTTPS. Reject the wrong certificate, changed payload, version and term. Observe the registry outage and recovery, then stop both simulations on booking loss.

### P135 Paid crossing

JADV-139, A-111. Run `scripts/check-database --zones`. Follow one item and five copper through a round trip. Reject a wrong price, stale permit, wrong journey and wrong process. Disconnect before booking, in transit and after activation. Restart the destination. Expect three copper after two journeys. Expire the next permit, reissue and stop the target. Check one refund after 60 seconds. Block the source and verify the open count. Race a safe return with target activation and accept exactly one result. Check a locked target and a missing public socket while internal reservations still work. No debit or loss of control is allowed. Check a stale move and checkpoint and a private map cell on the round trip. Run `scripts/check-database --economy`. In EconomyTest hold a purchase at commit and try to depart. Wait for its receipt before retrying.

Run `./mvnw -pl client -am '-Dtest=AccountSessionTest#cancelFare+paidJourney+loginAfterPaidJourney+cancelPaidArrival' -Dsurefire.failIfNoSpecifiedTests=false test`. Compare the displayed price and no charge request on cancellation. Check source feedback for a full or locked destination. Confirm the original price and journey, then require a fresh connection with one permit at the destination. After cancelling a pending arrival, require the same approved destination for the next login. A fresh login to the source during a pending booking can receive a new permit and finish the original trip. Test the complete form and recovery at both fixed-zone desktop endpoints separately from the isolated socket and store probes.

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

Run `python3 -B scripts/check-accounts.py --counter` against the disposable H2 store. Let the two new accounts buy ore and race for the sword. Ignore the responses. Restart the server, reconnect with the two original keys and verify one sword, one remaining ore and balances of 970 and 1970 copper. Buy, sell and redeem the potion. Check the original ID and 950 copper.

### P139 Check a loadout

JADV-143, A-115. Run PackingTest.personal and AttributesTest.clocks. Compare each proposal with a full scan, including the 188 g stack inside the pack. In CharacterTest.merchant switch from sword and shield to the two-handed weapon, then submit the stale proposal. Expect 8,020 g and three ordinary places. Run PerceptionTest.strengthChange and OwnerCostTest.expired. Lower base strength or reach 100 ms of play. The next step must stop without a stock change. In EquipmentProbe.deadline advance UTC from 99 to 100 ms while processing the inputs. Start with 49 kg, pick up a second sword and require movement at 50.5 kg in the first step and a stop in the second. Re-enter immediately and check the instance clock already reads 100 ms. The local NPC shield’s bonus must end at 100 ms of simulated time.

Run OwnerCostTest.moving. For 100 walkers with eight pieces each and 9,200 ground pieces expect 4,520 g and strength 11 each. Count 100 limit evaluations on step one, none on steps two through five and 100 after the ground replacement. Follow the counting procedure in Development. Run the role-playing and economy tests on both stores. Compare after deposit, reload, purchase, failed crossing, departure and return. Check the absent owner has no carried pieces in the old level.

### P140 Exercise the village smith

JADV-144, A-116. Run BehaviorTest and GameEventsTest. Compare versions 1 and 2, wrong keys and lost visits. Match the decisions after serial and parallel preparation. In split expect 127 and 126 terminal events plus two alarms and one transfer. Reject level 17 and alarm 4,097. In stuck let the child process ignore interruption and require another activation to answer.

Run RolePlayTest on both disposable stores. In SmithProbe compare two menus, confirm one order, hold another and attack. Expect one receipt and one help call. The original sword and shield remain until the next intention phase. In TriggersTest refuse a change with two slots and retry phase one. Verify the narrow wire and the guard across the chunk boundary. Recheck EffectsTest.fivePulses, SettlementTest.reactions, P137 for crash recovery and P139 for carried bonuses.

### P141 Check a rectangular level

JADV-145, A-117. Run `./mvnw -pl server -am -Dtest=PatchTest,ChunkMapTest,RegionsTest,SpatialIndexTest,KnowledgeTest,FrontierTest -Dsurefire.failIfNoSpecifiedTests=false test`. Expect one valid cell at 64 / 32 on the last page of the 65 × 33 layout. A delayed page blocks the crossing. The glass mask marks movement and projectile barriers while admitting sight. Check both directions at trigger boundaries and resume a sprint after eviction without charging for the pause. Check the hidden dragon at 75 m and the light at 150 m. Compare the three bucket sizes with identical seeds. Expect no duplicate hits, no private holdings on the ground and no remaining observer links after departure. Repeat P36 and P38 after integration.

### P142 Compare visibility

JADV-146, A-118. Run `./mvnw -pl server -am -Dtest=VisibilityTest,SightTest,KnowledgeTest,RegionsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Compare the indexed observations with single rays at seed 168. Check both sides of grid edges, corner neighbours, zero range and the last valid field. A rock at 32.5 / 5.5 with a radius of 0.5 m leaves the near face visible from the west. At 0.75 m it covers the approach. A hidden or remembered field between two visible symbols cannot prove a clear line. Repeat after restoring a door, losing a group grant and changing levels. Compare windows and saved pages. On an open 64 × 64 map expect zero precise terrain rays. Record setup time, observation time, memory and precise rays on open and dense maps, including strength 1000 on a large open level.

For the optional paired measurement run `./mvnw -pl world -am -Dtest=VisibilityProbe -DargLine=-Xmx512m -Dsurefire.failIfNoSpecifiedTests=false test`. Read the P142 rows after warm-up round −1. Each pair alternates area proofs and the precise reference at identical positions. Compare initial observation and median and 95th percentile movement observations in nanoseconds. Allocation counts bytes on this thread during the observations, or −1 if unavailable. The open and dense maps have 128 × 128 cells and 100 steps. The 640 × 640 open level uses strength 1000 and three steps. Require identical visible sets and saved pages. Dense terrain may save no rays.

To revert the default, replace `this(original,true)` with `this(original,false)` in `Editions(Terrain original)`. Rebuild both world and server. Repeat both commands. The comparison and measurement explicitly exercise the optimized mode even after the change. For the default mode expect identical observations with individual rays on open terrain.

### P143 Pan locally

JADV-147, A-119, A-142. Run `./mvnw -pl server,client -am -Dtest=PersonalMapTest,UpdatesTest,WireTest,KnowledgeTest,TacticsTest,RecoveryTest -Dsurefire.failIfNoSpecifiedTests=false test`. Shift the origin while moving one cell. The old edge must turn grey without a hide message. Correct one covered cell without opening its neighbour. Remove a group grant while stationary. Check the original private value and the 64-page bound. After packaging run `scripts/check-map`. The test JVM sums object sizes once per identity, including shared constants reachable from the local map. It omits static fields, textures and UI objects. Compare the before and after columns within one JVM. Repeat 100 visits with 16 disjoint remembered windows per visit. Measure the reachable map before and after clear. Expect no resident pages after each clear.

P38 and P43 cover pan, centring, filtering and personal recall. The full cave route and wizard withdrawal in the graphical game remain pending. After packaging run P38 with isolated profiles. Compare the projected camera window and exploration map pixels in the same jME event. Expect a dark far corner, the grey cave on return and no retained terrain after leaving. Repeat with a fresh profile and withdraw wizard access. Check corrections and strength with synthetic personal inputs separately from the mixed network windows.

### P144 Compare terrain

JADV-148, A-120. Run `./mvnw -pl server,client -am -Dtest=TerrainDeltaTest,UpdatesTest,WireTest,KnowledgeTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Move the eye from 63.5 to 64.5 at y 31.5 with strength 10. Expect seven new values and no hidden-edge list. Compare encoded terrain with the full reference. Close one bridge out of sight and change a visible one. Verify the old grey value, targeted corrections, withdrawal without movement, a missing packet and an empty replacement. Reject version 2, repeated fields and oversized masks. Check the narrowest 32,768 m rectangle and a personal change between polls. Run `scripts/check-database --zones` for the offline upgrade and rejection of an active or inconsistent deployment. Switch between two disjoint regions. Replace a bridge while it is hidden. Expect zero data until a personal observation, then a targeted update or invalidation. After 257 replacements without delivery expect a filtered baseline.

**Game check pending.** After packaging repeat P38 and P53. In the game, verify zero cell values on a pan into the unexplored corner and back. After login on another connection, compare the entry parameters and remembered cave. Check denial after leaving the instance.

### P145 Follow objects

**A-143.** In MotionTest check shortTeleport for an immediate correction and redirectAndStop for a stationary endpoint after one second. In TargetsTest replace a name with a new observation. Both selection and focus must clear.

JADV-149, A-121. Run `./mvnw -pl server,client -am -Dtest=UpdatesTest,WireTest,PerceptionTest,MotionTest,TargetsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. In movement check the two guards at ticks 1, 4 and 6. Only the tick advances at 4. The turn and the correction at 6 must both replace the same guard. Check a new appearance after departure and a fresh selection after detail loss. Compare the two changed rows in pieces to 120 original rows.

In fire verify that the gesture reaches 0.6 seconds without another actor row. Check the original JSON example, 128 drops plus one light and 256 owned pieces including equipment. After integration, check a new account for distinct list entries, dialogue, group addressing and the non-interactive replacement.

Run P33 and P34 and both database profiles in P12. Race two characters for one sword. Inspect the winner’s receipt after losing the response. Confirm the same historical result after equipping. Only the owner sees the piece ID once it leaves the ground. In pickupAndSplit expect the receipt to retain 20 units after a split into 13 and 7. Verify that a stale reply cannot restore the offer.

### P146 Check stationary observers

JADV-150, A-122. Run `./mvnw -pl server,client -am -Dtest=ProjectionTest,UpdatesTest,WireTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test`. Compare the two simulations in ProjectionTest.crowd and door. Verify each permitted figure, piece and field. In endpoints check a rejected edit before a successful move. In overrun keep one observer current while the second misses 4,097 locations. Only the second needs a new baseline.

Check UpdatesTest.proof and reordered, WireTest.ledger and TacticsTest.permissions for suppression, motion, credit and group withdrawal. After packaging run `scripts/check-map stream` and compare the last column over 100 visits. Repeat P129 with the same clock, duration, number of accounts and database layout. Count reuses alongside searches. Investigate any missing request independently.

### P147 Verify encoding

**Game check pending.** JADV-151, A-123. From the project root run `./mvnw -pl server -am -Dtest=EncodingTest,AccountPacketTest,WireTest,PeerTest -Dsurefire.failIfNoSpecifiedTests=false test`. Require all four previous byte sequences, exact reconstruction, 32 independent outputs and rejection of malformed and oversized inputs. Check the maximum 4,096 actors and 512 pieces separately. Run DatabaseIT.protocol on the packaged server with `scripts/check-database`. Check the sequence of the last map replacement. Require a positive value during the visit and zero after takeover, close and logout.

Run `scripts/check-encoding` and `scripts/check-map transfer`. Compare identical payload lengths and successful counts on the same machine. Require lower allocation per view for actors, pieces and terrain before adopting a replacement. Review collector pauses, time and rate separately. The transfer test must release every reservation and retain equal receiver state after cancellation and delivery across 100 cycles. This measures buffers, not a whole process.

### P148 Check walking routes

**A-143.** Run `scripts/check-routes` and the visits check in P2. In ExplorationTest.release compare cancelling a technique with stopping both pursuit and attack. Check a blocked landing with PatrolTest.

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

### P154 Check private entry and occupancy

Planned acceptance for JADV-157. Start two groups and one ungrouped character on the same map in an isolated account world. Two members of one group enter concurrently. They must get the same run. The other group and the solo character each get a different run. An unbound member is bound only on their own entry. A bound character changes groups and tries another entrance and a new version of the same map. Their target remains the existing run. They may enter an independent map key, even if it shares the terrain.

Fill the default full-group capacity and try a map with a smaller limit. Free a place by leaving. A newly invited, unbound member enters. The previously bound character is refused if the instance is full. Check a disconnect before and after the regular reconnect deadline. Before the deadline the place remains occupied. The reconnecting character uses their own reservation even when the run is full. The separate group-seat grace period does not hold a place after the game-session period expires. Afterwards it is free and the binding remains.

Run `scripts/check-database --instances` for the automated checks on both database profiles. These cover binding across releases and reloads, refusal of a second seat during concurrent admission, and the actual reconnection flow. [PrivateRunsTest](../server/src/test/java/org/jadv/server/travel/PrivateRunsTest.java).

### P155 Check instance ending and return

Planned acceptance for JADV-158. Two characters enter from different locations, including a special teleport. One leaves the party, stays inside initially and then takes the offered exit. They arrive at their own entry location. They can return to the same run without a new invitation. Re-enter through a different entrance and check that a later exit teleport uses the location of that confirmed entry. Disband the group. Previously bound characters keep playing and can re-enter. An additional character stays outside. A solo run does not receive the group option.

Both characters step outside. Verify the retained run before the hour expires and its end afterwards. Set a different idle period and let it expire during a server outage. Disconnect the last character and configure an idle period shorter than the reconnect period. The reserved place defers the start of the idle period. Preserve elapsed deadlines across restart. Force the server to stop with the last visitor still connected and restart after both the reconnect and idle periods elapse. The run must end even though disconnect handling did not run. After success, refuse a new visitor and permit a bound visitor to return if space is available. That entry must not move the shared deadline. Check early termination when empty and automatic exit after 15 minutes and with a different period. Failure and an explicitly set time limit end the run immediately by default. Repeat with an outage during the exit period and during a time limit. Remaining bindings are released on termination. A character disconnected at the end returns to their own entry location on their next login, even if their place reservation had already expired.

Repeat the automated scenario with `scripts/check-database --lifecycle`. It uses a controlled clock, disposable local H2 and PostgreSQL stores, and the actual transport transition. [RunLifetimeTest](../server/src/test/java/org/jadv/server/travel/RunLifetimeTest.java) · [PeerTest](../server/src/test/java/org/jadv/server/adapter/socket/PeerTest.java).

### P156 Check milestones and reconstruction

Planned acceptance for JADV-159 and JADV-160. Define a map in the offline editor with a location milestone, a lever and a guard. Define the resulting state for each. Robin completes a stage while Mira is outside. On later entry she must see the same progress. Create a transient change without a recorded milestone. After reconstruction the changes derived from milestones are present. The transient probe is not required for reconstruction.
Release a map change, unload the run and reload it. Then repeat with a complete restart while the run is open. The latest released map appears with the same instance ID, bindings and prior confirmed milestones. In a further version replace a milestone still used by a run without mapping it. Release remains blocked. Add the mapping, release and rebuild the same run with the corresponding milestone. Allow an already-loaded older version to confirm a still-reachable milestone after the next version is released. Unload the instance and reconstruct it after two successive releases that rename a milestone. Only then achieve the last configured required milestone in play. It must start the shared exit period once. A later unbound group member remains outside.

### P157 Check loot claims and personal play time

Planned acceptance for JADV-161. Defeat a guard together. One character makes an effective contribution and disconnects before victory. Another group member does not participate. Exactly one claim with the expected loot must be recorded for the eligible character. Stop the server after milestone confirmation but before collection and restart from the same store. Interrupt before and after the actual durable booking boundary. Atomic booking must roll back or preserve the milestone and claims together. If the design has a recoverable intermediate stage, interrupt there as well. Recovery must make each eligible claim available exactly once. Check collection after a lost reply and reconstruction after milestone renaming. There must be exactly one grant.

After the claim is earned, accrue two actual minutes of personal play time under a controlled clock. Resume the clock from stored state after a forced stop. After an outage, time logged out, time in character selection and play with another character must each leave 13 minutes. Spend the remaining time on another map with the eligible character. Verify the deadline and expiry. Redeem a still-valid claim through personal collection after the instance ends.

Run the automated evidence with `scripts/check-database --milestone-loot`. The checks cover transaction interruption and restart, independent play time, delayed visit writers, collection after the run ends and retrieval of the same receipt. [MilestoneLootTest](../server/src/test/java/org/jadv/server/reward/MilestoneLootTest.java).

Also run `./mvnw -pl server -am -Dtest=MilestonesTest -Dsurefire.failIfNoSpecifiedTests=false test` from the project root. The combined victory test forces a failure after the item reservation. The milestone, claim, quest event, experience and copper all roll back. After confirmation, replay yields one set of rewards. [MilestonesTest](../server/src/test/java/org/jadv/server/travel/MilestonesTest.java)

### P158 Check personal quest sites

Planned acceptance for JADV-162. Place a personal flower with quest, required phase and progress action in the offline editor. Try the site in the offline test world with a local test character and prepared phases. Then bring two eligible characters and a character lacking the phase to the site in the account game. Only the two eligible characters have a collectible find. Robin picks it and receives progress once. Mira can still see her own flower. Their inventories stay unchanged.

Repeat Robin's collection with the same request after a lost response and with another click. After a new login the same site must not grant further progress. Reject a stale interaction after a phase change. When a repeatable quest starts a fresh run, the same site must be usable again. Reject a still pending click from the old quest run even if the phase is the same.

### P159 Check courtyard wall edges and keys

For the material check, paint all nine surface types in a part, save it and reopen it. Compare the surfaces in the local game. In the world editor, open **Wandbauteile** and check the straight wall, corner, open passage, doorframe, door, banner, torch holder and niche in the catalogue.

For the edge check, use **Wandbauteile** to set two walls along one row of floor tiles, rotate the north-facing corner and add an open exit. Save and reopen the map. Check that the wall lines align with the grid and the floor between them remains open. [FieldEdgeTest](../world/src/test/java/de/jadventure/world/movement/FieldEdgeTest.java) checks movement and sight on both sides, the corner endpoint and the boundary at column 32. [MapReleaseTest](../server/src/test/java/org/jadv/server/content/release/MapReleaseTest.java) releases an authored map, enters it with an account and checks personally visible edges.

**Check the camera cutaway.** [WallSceneTest](../client/src/test/java/org/jadv/client/render/scene/WallSceneTest.java) checks separate mesh bounds, an open door leaf and the original target coordinates. After packaging, run the P27 graphics command with [WallSceneCheck](../client/src/test/java/org/jadv/client/WallSceneCheck.java) for the native display. The check resizes the window, switches to the free camera and saves three images in the test profile.

**Check the courtyard locally.** Open [hofanlage.json](examples/hofanlage.json) in the offline editor and save a copy. `scripts/check-editor` also checks the door rule and both personal sites. After packaging, run `JADV_TEST_LEVEL=hof JADV_TEST_PORT=0 scripts/check-play`. Walk from the garden into the hall. Then run `JADV_TEST_LEVEL=verlies JADV_TEST_PORT=0 scripts/check-play`. Pick up the key, click the door and gather the first personal flower after crossing.

Planned acceptance for JADV-163 through JADV-165. Build a courtyard offline with a garden, entrance hall and two connected rooms from the agreed kit, save it and play locally. Check every surface category and wall decoration. Explicitly release the draft and open it in the account game. Walk down a narrow corridor with walls on cell edges. A front wall is cut away when it obscures the player. The area around the character and nearby permitted click targets remain visible. Movement and sight still respect closed edges.

Test a personal and a shared door with two characters on an open map. Then test the shared default in a private group instance and its independent state in a second instance. Open a lock with a reusable key and a lock with a consumable key. A mismatched key, refused attempt or replay of a confirmed action must not consume an extra piece.

Observe a door and move out of sight. Check for its light grey position line in the map. The live edge disappears. Re-enter as the same character and check that the mark is still present. A different instance or a withdrawn window leaves visibility to a new personal observation. [CourtyardTest](../server/src/test/java/org/jadv/server/travel/CourtyardTest.java) and [TerrainDeltaTest](../protocol/src/test/java/org/jadv/protocol/codec/TerrainDeltaTest.java) check this sequence.

### P160 Check four bodies and five class features

For JADV-166, select and create each body form in the 3D preview, then recognise it after a new login and from the view of a second authorised visitor. Load an older character without a new choice and compare their existing appearance. Compare available classes, equipment slots, attributes, reach and collision with the same class and equipment.

From the project root run `python3 -B jme-probe/detail.py`. Expect two levels with 85 material regions for each body, matching joints, hand anchors and linear clips. Temporarily put a damaged `orc-female.glb` in a new directory and start with `--models` pointing there. Selecting that form still shows the packaged female orc. F6 identifies the packaged fallback. Remove the test directory after exiting.

For JADV-167, compare stepped shoulder plates, pointed collar, split stole, diagonal mantle and sun crest at the default world zoom with the same chest and leg armour and empty hands. Exercise all twenty form-and-class combinations. Check a standing pose and a walk while moving between **Hoch** and **Einfach**. In the account world use an unselected second character to exercise a detail change. Walk outside identity distance and check that its class ornament disappears while the species is still recognisable. `ClassMarksTest` uses the real packaged GLBs and validates their independent materials, attachment motion and detail changes. `PerceptionTest.forms` checks the class field through reconstructed releases.

### P161 Check equipment models and item grades

For JADV-168, place all ten types via the wizard tools in a disposable account world. Identify each piece on the ground. The iron loop key and the sculpted brass key are separate finds. Pick up and equip the clothes at the feet, back and chest. On the four body forms compare their shapes while standing, walking and switching detail. Equip two daggers and then a shortbow or staff. Check both palms as the character moves, and check that putting the weapon away clears both hands. Repeat with the previous sword, shield and greatsword and the two armour regions. Also compare with a known type lacking a model to check the ground placeholder. From the project root use `python3 -B jme-probe/equipment.py` and `./mvnw -pl client -am -Dtest=EquipmentExpansionTest,WardrobeTest -Dsurefire.failIfNoSpecifiedTests=false test`.

Compare one piece of each of the six base grades as an identified ground find, in the inventory and in trade. Name, Roman numeral and grade colour must match. A test without colour perception must distinguish the grades by name and numeral. Compare 3D quality details on one weapon and one garment. The base shape must still identify the item type.

To run the automated base grade checks, run `./mvnw -pl client,server -am -Dtest=ItemGradeTest,UpdatesTest,MeadowItemsTest,ScrollableToolFormTest -Dsurefire.failIfNoSpecifiedTests=false test` in the project. This covers released views of persisted items, grade withdrawal when the ground row is replaced, and client paint colours. This acceptance case still includes the combined check in the packaged client.

For JADV-170, try each of the six **Qualität** choices with **Dolch** and **Robe + Stiefel** in the character preview. Compare wraps and inlays on the dagger and stitched shapes on the robe. At default world zoom, compare confirmed pieces on the ground and equipped by an identified player. Keep one item unmarked in the comparison to verify its base shape. Check that the selected labels match `ItemGrade` and remain independent of model detail. `GradeDetailsTest` removes the optional grade mesh and checks that the dagger and robe remain visible.

### P162 Rehearse the combined courtyard scenario

**Native account windows.** With the local client and server packages, run `python3 -B scripts/check-accounts.py --courtyard`. The [window check](../client/src/test/java/org/jadv/client/CourtyardCheck.java) publishes the original fixture in a disposable H2 store. Two ordinary account windows use different entrances on the same courtyard, see the two body forms and classes, and pass the same door after one character uses the original key. Both see the confirmed milestone. Each collects their own flower through the scene and sees one of two flowers in their journal. Only the recipient sees the outstanding milestone claim.

**Private courtyard in account play.** [CourtyardTest](../server/src/test/java/org/jadv/server/travel/CourtyardTest.java) releases both editor-ready levels on a fresh database. Two groups enter different instances. Two characters with different bodies and classes see each other. One character collects the key and opens the locked door for their group. Check that the other group remains separate and each participant has a separate reference for the same flower position.

Planned integrated acceptance for JADV-157 through JADV-170. Visit the released courtyard tested in the offline editor with an ordinary jMonkeyEngine client. Two groups use separate runs of its dungeon. One group goes through a locked door with two visible body and class variants and earns a personal loot claim at an early milestone. Leave the claim outstanding. Tie a necessary passage with a consumed key to the milestone state. While the run remains valid, release a compatible map version, rebuild it after an outage, and check the passage, milestones and personal flowers. Then reach the last required milestone and end the run. The characters return to two different entry locations. Redeem the same claim confirmed before the outage exactly once outside the ended instance and check its grade label. Run the local meadow and existing public account levels separately as regression cases. Record the database, package, graphics path, revision and verification scope with the evidence.

### P163 Read and save an authoring directory

Check JADV-179, JADV-180, JADV-183 and JADV-204 from the project directory. The test creates temporary JSON files without a database, player accounts or models.

```sh
./mvnw -B -ntp -pl world -am -Dtest=WorldProjectTest -Dsurefire.failIfNoSpecifiedTests=false test
```

[WorldProjectTest](../world/src/test/java/de/jadventure/world/content/WorldProjectTest.java) must report duplicate UUIDs across paths and invalid values with their field, recognize a rename by UUID, resolve references by kind and produce identical bytes on a repeated save. This check covers the authoring files. Running worlds use their own formats.

### P164 Check inheritance and references

<!-- manual: JADV-179/B JADV-180/B -->

Run the supplied project commands in the [developer guide](DEVELOPMENT.md#world-definition-files). For `walkable`, `show` must identify `Terrain/Path.json`. The output from `uses` must include `World.json balance`. In a copy, set `balance` to `balancing:Missing`. The checker must report `World.json balance`, exit with status 1 and preserve the copy.

### P165 Check and compare content packages

<!-- manual: JADV-180/C JADV-181/A -->

The test constructs its inputs in temporary directories. Check that the partial package includes only the selected definition, its dependencies and explicitly approved runtime media. Change a single valid value in exported JSON while retaining the manifest. The package must be refused. Change separate fields in two drafts and then the same field. The first preview contains both changes. The second reports three values for the conflict. Check that a partial package omission preserves the existing definition. Confirm a removal from a full package preview. It must report competing edits or a reference that still requires the definition.

```sh
./mvnw -B -ntp -pl world -am -Dtest=ContentExchangeTest -Dsurefire.failIfNoSpecifiedTests=false test
```

### P166 Initialize and read H2 world contents

<!-- manual: JADV-171/A -->

Run the tests from a fresh local checkout. They create H2 files under temporary directories. Check an empty store and a store with an administrator, concurrent first imports, rollback after insertion and repeated import. Run the [operator commands](OPERATIONS.md#import-an-authoring-edition-into-h2) using the same data. The export can initialize another database with identical JSON files. A human and an orc account session each receive the imported map size and starting position. The projected frame contains the player character.

```sh
./mvnw -B -ntp -pl server -am -Dtest=WorldContentStoreTest -Dsurefire.failIfNoSpecifiedTests=false test
```

### P167 Check local attempts and test mode

<!-- manual: JADV-182/A JADV-203/A -->

Select an empty private directory for `JADV_LOCAL_ROOT`. Start JAdventure, stop it and resume the same attempt. Check that `--new` uses another path. Repeat the world selection for Drachenwiese, Grenzland and Demo. Then run `scripts/world-local --test --new`, stop the process and set `TEST_ATTEMPT` to the printed test path. Both runs with the [movement scenario](examples/local-test.json) use the same timeline and produce identical movement data without leaving another character. Without the explicit test setting the command fails before reading the scenario.

```sh
export JADV_MODE=STANDALONE JADV_DB_PROFILE=h2 JADV_ACCOUNT_LEVEL=jadventure
export JADV_LOCAL_TEST=1 JADV_DB_PATH="$TEST_ATTEMPT/world"
java -jar server/target/quarkus-app/quarkus-run.jar --run-local-test=docs/examples/local-test.json
java -jar server/target/quarkus-app/quarkus-run.jar --run-local-test=docs/examples/local-test.json
env -u JADV_LOCAL_TEST java -jar server/target/quarkus-app/quarkus-run.jar --run-local-test=docs/examples/local-test.json
```

### P168 Check the activation plan

<!-- manual: JADV-181/B -->

Export the stored edition as a base. Export a changed draft with that base selected by `--base`. Run the account server with `--plan-world=PATH`. Its output lists definition UUIDs and shared activation boundaries. An independent item can take effect immediately. The new cook, dialogue and quest share the level boundary. Balancing factors wait for a restart. Missing placement or stale base prevents a preview. Then run `WorldReleasesTest` and `WorldContentStoreTest`. Competing wizards confirm at most one preview. Revoked authority and a stale base prevent confirmation. Loading an unrelated level leaves the group waiting. After the affected level retires and is entered again, it can use the changed map. The balancing factor remains old until restart. An incompatible change records its cause and retains the last active edition. Compare a historical active edition as a rollback and confirm it with a new revision.

### P169 Check large authoring maps

<!-- manual: JADV-180/D JADV-183/B -->

The check imports a map with sixteen chunks. Verify traversable perimeter cells, refusal of a missing page and two separate levels sharing the same terrain. Normal movement across a chunk edge retains the visit. A named start point can carry a heading. Export and import preserve every definition. Changing one chunk retains the same stored file data for its unchanged neighbour.

```sh
./mvnw -B -ntp -pl server -am -Dtest=AuthoredChunksTest -Dsurefire.failIfNoSpecifiedTests=false test
```

### P170 Check both settlement themes

<!-- manual: JADV-174/A JADV-183/C -->

Initialize a new H2 world from `content/JAdventure`. Enter Alderwell and Clayspear using ordinary accounts and compare their normal game views. Identify the timber house and well, and the hut, fire and palisade. Check each definition for six buildings and six reserved services. Compare movement and sight on the same ground type. Two players and a restart must give the same visible colour at the same place. Check the explicitly overridden square tile. In a disposable draft, reference a missing model and a file without media approval and verify the refusal.

### P171 Check character starts and resumption

<!-- manual: JADV-172/A JADV-172/B JADV-172/C -->

Run `AuthoredBirthsTest` and `HeroStartsTest`. Enter and return with both body forms of every class and race. Select two characters at the same point by their separate references. Change the orc start and restart the world before the first orc journey. The existing character keeps the first assignment and a new character uses the changed start. Check the bounded NPC wait, refusal of unsuitable static terrain and resumption at an authorized fallback.

### P172 Check settlement protection and safe routes

<!-- manual: JADV-184/A JADV-184/B JADV-184/C -->

Try attacking across the boundary from each side. Both attacks fail. A pursuing enemy gives up the protected target. An existing poison keeps ticking. Move a hostile NPC towards the boundary and verify that its footprint stays outside.

Record an authorized visit to Clayspear by a human character, cause their death and recover at Clayspear's revival point. In a disposable draft remove the revival point or place a proactive opponent too close to an arrival. Verify that the server diagnoses the affected position and only admits insufficient clearance for an explicitly excepted passage. Run `SettlementRoadTest` to check geometry and clearance along both outgoing roads.

### P173 Check crossings and arrival grace

<!-- manual: JADV-185/A JADV-185/B JADV-186/A -->

Take the continuous road between Alderwell and Clayspear in both directions. Walk one way and run the other. The destination appears with its name and named heading. Login, teleport and following never trigger a crossing. Group and chat remain available in the new visit. Lock the target and check that the traveller stays in the source with a notice. Reopen the target, leave the trigger and enter it again. Disconnect before the destination view arrives, restart and verify the single confirmed location.

`AuthoredTravelTest` and `JourneyMotionTest` check a free receipt, view confirmation, the bounded arrival window, early cancellation by attacking or actively supporting combat and the 30-second limit on a second grace grant. The turn settles effects before travel. Arrival grace allows existing periodic effects to continue.

### P174 Check inhabitants and respawn

<!-- manual: JADV-173/A JADV-173/B JADV-181/F JADV-189/A JADV-189/B JADV-189/C JADV-189/D -->

Enter Alderwell and Clayspear with a fresh database. Each level has one merchant, one cook, four other protected residents, 15 hares, 6 rats, 5 wolves and 2 alpha wolves. Neither level has a reference dragon. Use a controlled seed to verify level draws, home locations, spacing and clear body footprints. Defeat or move an individual and check that the other inhabitants retain their state. Return before and after the idle-retirement deadline and repeat after restarting. Newly created NPCs have fresh incarnation identifiers.

Rename an NPC definition in a checked package. The next matching spawn uses the new name. Existing living bodies keep their identifier, level and original name. Check that a respawn needs a free placement.

With the standard profile, defeat a hare, a wolf and an alpha on a controlled clock. At 299.95 seconds the ordinary base wait has not expired. At 300 seconds a free hare or wolf slot refills. A blocked home stays occupied and the replacement waits for the next free step. At second 120, add four new active solo hunters to one previous hunter. Only the hare can return early. A fixed wolf remains at 300 seconds and an alpha at 600 seconds. Group the hunters to verify one unit per active group. Once a deadline advances, leave the ground and recheck that the earlier deadline is retained. Switch off demand on the hare placement and repeat.

Use [SpawnDemandTest](../world/src/test/java/de/jadventure/world/encounter/SpawnDemandTest.java) to repeat the timings, area membership and current group identity in the simulation. Select the fresh animal during its three seconds of quiet, then release an attack to verify immediate retaliation. Use [AuthoredPopulationTest](../server/src/test/java/org/jadv/server/content/projection/AuthoredPopulationTest.java) to restart a real account world while a timer is pending and verify the fresh population. The later multi-group field run uses independent ordinary accounts.

### P175 Check animal models in play

<!-- manual: JADV-174/B JADV-174/C JADV-174/D -->

Personally recognize an animal of each species in the starting areas. Appearance and selection stay attached to the individual. At gameplay camera height distinguish hare, rat, wolf and the larger alpha by shape, size and movement. Play idle, walk, run, attack, hit, death and the final pose. Facing must align with the mesh. The animation stays at ground level, with the hare's bound as the exception. Check a hit during the attack. The server decides when attacks resolve and what damage they do.

Damage an animal model in the client archive of a disposable profile. A recognized animal uses a fallback. Check that the session sends no resource upload. In the authoring tree, remove or alter a referenced GLB. Export or release must fail. An older edition with no model reference remains readable.

For a repeatable native check run [AnimalVisitProofTest](../server/src/test/java/org/jadv/server/session/facade/AnimalVisitProofTest.java) with `-Djadventure.animal.proof=FOLDER`. Use the native invocation from P27 with [AnimalSceneCheck](../client/src/test/java/org/jadv/client/AnimalSceneCheck.java). Pass the frame folder, a new output folder and `standard`. Use separate temporary profiles for `corrupt` and `missing`. For `missing`, remove only the hare GLB from a copy of the client JAR.

### P176 Check personal target selection

<!-- manual: JADV-174/E JADV-174/F JADV-173/C -->

Personally see and select two hares and a character called Hare one at a time. When the bodies overlap, select the intended observation in the chooser. A visible hostile wolf keeps its red ring independently of personal selection. Conceal an animal and verify that the limited view withholds species, level and an executable targeted action.

Check level differences of −5, −4, −2, −1, +1, +2, +3 and +4. Expect grey through −5, green from −4 to −2, yellow from −1 to +1, orange from +2 to +3 and red from +4. A defeated body shows collapse and its final pose. Its old target reference expires. Check selection and the new reference after withdrawal and reappearance.

[AnimalSelectionTest](../server/src/test/java/org/jadv/server/session/facade/AnimalSelectionTest.java) supplies the three actual namesakes to [AnimalSelectionCheck](../client/src/test/java/org/jadv/client/AnimalSelectionCheck.java). The calibrated view adds a hostile wolf and selects each hare in turn. Check that one turquoise ring appears each time and the red ring stays at the same place.

### P177 Check starter gear and ordinary attacks

<!-- manual: JADV-187/A JADV-187/B JADV-193/A JADV-194/A JADV-194/B JADV-199/B -->

Create one character of each class using the reviewed world. Check the level 1 stock and equipment. Every character starts with zero copper, five loaves and their class potions. Check bound grey gear at item level 1, both robes, and the rogue's two daggers, bow and 40 arrows. Trade must refuse the starter gear and supplies.

Use staff and wand with an empty mana pool and compare their released damage types. Try an unarmed strike with an empty weapon loadout. Cancel a bow windup and check the stack. Expect one spent arrow at confirmed release. Fire the last arrow, try again, stop repetition and switch between two independently released targets. Check the target reference of the strike in progress and the next confirmed attack. Compare the exact equipment budget with the slot factors in the reviewed profile.

Repeat the flow in a fresh H2 store with [AuthoredStartKitTest](../server/src/test/java/org/jadv/server/account/AuthoredStartKitTest.java) and [AuthoredStartCombatTest](../server/src/test/java/org/jadv/server/account/AuthoredStartCombatTest.java). Select a different balancing definition and verify the restart boundary with [WorldActivationTest](../server/src/test/java/org/jadv/server/content/release/WorldActivationTest.java).

### P178 Check retaliation and pack assistance

<!-- manual: JADV-175/A JADV-175/B JADV-193/B JADV-197/A -->

Observe a bounding hare and a solitary rat in the released hunting area. Select each and stop an attack before release. Both animals stay passive. Trigger a valid miss. The affected animal pursues the attacker into melee range. A separate animal keeps its own target.

Approach a wolf, then an alpha, outside settlement protection. The first attacker can add at most one or two eligible helpers respectively within five metres. Place a further wolf outside the caller's radius and near a helper. As the traveller enters the settlement, pursuit of that character ends.

Use attacker and defender levels of 5 and 3 in both directions with identical base damage. Expect 110 and 90 percent before defence. With the same armour, verify that the server applies the level factor once.

[AuthoredAnimalCombatTest](../server/src/test/java/org/jadv/server/session/facade/AuthoredAnimalCombatTest.java) uses two ordinary accounts and controlled rolls. Two arrows released in one turn must both be confirmed. [ResidentCombatTest](../world/src/test/java/de/jadventure/world/movement/ResidentCombatTest.java) checks the level factor with a fixed block value and armour.

### P179 Check NPC return and movement correction

<!-- manual: JADV-188/A JADV-188/B JADV-188/C -->

Engage an animal with 10 of 100 life, poison it and slow it. Remove the last valid opponent while the home remains several metres away. Check that the effects end immediately and life reaches 35 after 20 steps on open ground. Select the returning NPC and verify the recovery indicator and rising life. Try damage, a new control effect and a pack call while the animal returns. Check that no reward is credited. At home verify full resources, absence of the return indicator and three seconds without an unsolicited attack. A valid attack during that rest provokes immediate retaliation.

Block an active route for 19 steps, then take one more step. Check that a correction is visible only after the twentieth obstructed attempt. Repeat with a viable detour, a temporarily frozen actor, a mandatory waypoint, missing terrain, a closed doorway and a boundary. A free lawful neighbour is allowed when the exact goal is occupied. Inspect the same personally recognized actor before and after the correction. Its identity, selection and animation can continue while its position changes immediately.

Open wizard inspection. Check correction and failed placement counts by metre cell, movement and minute. Repeat an outcome for one NPC and check that its row counts both attempts and one affected NPC. Check a regular player's view for the personal recovery indicator without the wizard totals. In the developer report read the same outcomes under the active level.

Run the free path and obstructed lane in isolated H2 worlds. The separate world tests cover the occupied home, detour, terrain loading, closed access and boundaries. The client test checks a correction shorter than the ordinary interpolation distance. [AuthoredReturnTest](../server/src/test/java/org/jadv/server/session/facade/AuthoredReturnTest.java), [ResidentCombatTest](../world/src/test/java/de/jadventure/world/movement/ResidentCombatTest.java), [FieldEdgeTest](../world/src/test/java/de/jadventure/world/movement/FieldEdgeTest.java), [MotionTest](../client/src/test/java/org/jadv/client/exploration/MotionTest.java)

### P180 Check flight and continued effects

<!-- manual: JADV-190/A JADV-190/B JADV-190/C JADV-190/D -->

Draw an alpha wolf onto the path to the settlement exit. Attempt a crossing with the destination locked. The source visit and active opposition remain and there is no receipt. Open the destination and enter again. The wolf stays in the source, stops pursuing the traveller and abandons the fight when there are no other opponents. A personally poisoned traveller loses life in the protected destination and receives five more seconds of combat recovery. Align a lethal bite to the crossing step and check the recorded death in the source and absence of a journey receipt.

Use the ordinary exit from an unsealed private encounter during a fight. Leaving the group offers a separate return that requires combat to end. In the configured boss fixture, try the ordinary exit before and after the first released attack. The active lock denies the later request. Verify that a committed hit that wins the encounter in the crossing step settles its claim first. Let an applied poison on a remaining opponent pulse independently of its departed caster and verify that it expires when the opponent actually starts home recovery.

Use the paid receipt probe to follow a portable effect from booking to the exact destination visit. Simulate an interrupted arrival, claim the destination again and check that the first successful checkpoint clears its recovery link. A stale checkpoint and a repeated request cannot erase the current recovery link or duplicate the effect. [AuthoredTravelTest](../server/src/test/java/org/jadv/server/session/facade/AuthoredTravelTest.java), [PrivateRunsTest](../server/src/test/java/org/jadv/server/travel/PrivateRunsTest.java), [FlightTest](../world/src/test/java/de/jadventure/world/combat/FlightTest.java), [JourneyAftermathTest](../server/src/test/java/org/jadv/server/travel/JourneyAftermathTest.java)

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

### P181 Check personal animal loot

<!-- manual: JADV-102/C JADV-176/A JADV-176/B JADV-176/C JADV-176/D JADV-193/C JADV-197/B -->

Hunt a hare with an ordinary character in an isolated authored-world visit. Check the boundaries at 33 percent for hare fur and 1 percent for grey armour. The same victory can produce both. Check the boundaries between grey, white and green armour for the relevant animals and the corresponding item for each of the five classes. A hare leaves the wallet and ore count unchanged.

Confirm automatic collection with enough room. Fill the bag and repeat the victory. Select the defeated animal and open **Beute ansehen**. Take a single item or choose **Alles nehmen**. Once the body has disappeared, open **Persönliche Abholung** and verify that it retains the original pieces.

Interrupt the replies after the victory and after collection. Restart the isolated H2 world. Repeat the booking and retrieve the collection receipt with its original key. Compare XP, piece identities and messages. An uninvolved character must not see the recipient’s values, even in the same group.

The target overlay accepts a direct click on a defeated marker for loot and clears it when a new body replaces that observation. [TargetsTest](../client/src/test/java/org/jadv/client/combat/TargetsTest.java)

[AuthoredLootH2Test](../server/src/test/java/org/jadv/server/content/projection/AuthoredLootH2Test.java) · [OrdinaryVictoryTest](../world/src/test/java/de/jadventure/world/combat/model/OrdinaryVictoryTest.java) · [AccountSessionTest](../client/src/test/java/org/jadv/client/session/facade/AccountSessionTest.java)


### P182 Check local merchants

<!-- manual: JADV-177/A JADV-177/B JADV-196/A -->

Visit both settlements using ordinary accounts. Choose **Handel öffnen** at each recognized merchant. Buy an improvement usable from level 2 for at most ten copper for each class. Compare the same item as another class or level. Confirm a tradeable but unsuitable purchase after the warning. Sell a hare fur for exactly one copper. Check that the merchant refuses starter equipment, a run-bound item and one arrow from a bought bundle. Lose a confirmed purchase reply and read the original receipt. Concurrent or stale confirmation changes the purse and custody at most once.

[AuthoredMarketTest](../server/src/test/java/org/jadv/server/content/projection/AuthoredMarketTest.java) · [AccountSessionTest](../client/src/test/java/org/jadv/client/session/facade/AccountSessionTest.java)


### P183 Check cooks and quest runs

<!-- manual: JADV-178/A JADV-178/B JADV-191/A JADV-191/B JADV-191/C JADV-181/D -->

Open a conversation with the recognized cook in Alderwell. Decline the offer and reopen it. Choose acceptance. Confirm the same preview twice and retrieve its original receipt after reconnecting. Travel to Clayspear by the road and check the same run with the second cook. An old contact is refused after retirement. Check the second cook’s local lines at the achieved objective and after confirmed delivery in P186. Check offer, ongoing and ready markers in the appropriate character’s personal view.

Confirm a new dialogue edition on the isolated account server. It waits until a matching conversation opens. An existing valid menu retains its edition. Repeated acceptance leaves one run. In a separate test task, trigger the typed progress event. The objective becomes ready with unchanged inventory. Repeat the existing delivery test with ordinary inventory rules.

[AuthoredCookH2Test](../server/src/test/java/org/jadv/server/quest/AuthoredCookH2Test.java) · [StoryTest](../server/src/test/java/org/jadv/server/quest/StoryTest.java) · [AccountSessionTest](../client/src/test/java/org/jadv/client/session/facade/AccountSessionTest.java)


### P184 Check durable buyback

<!-- manual: JADV-177/C JADV-177/D JADV-199/C -->

Sell a partial stack with an ordinary character in Alderwell. Check the remainder, original sale receipt, proceeds and the exact split lot. Try another merchant and a different character. Check the warning when attempting to sell an item with a removable stone. Release a revised price profile, restart the isolated H2 world and open the original merchant. At minute 59 the same lot costs exactly the initial payment. Repeat the confirmation and check a single return of the lot. At the 60-minute cutoff another remaining claim has expired.

[AuthoredMarketTest](../server/src/test/java/org/jadv/server/content/projection/AuthoredMarketTest.java)


### P185 Collect quest finds and clear surplus

<!-- manual: JADV-176/E JADV-178/C JADV-178/D JADV-191/D JADV-191/E -->

Defeat a hare before accepting the task. There is no ear find. Accept from the cook and check each side of the 75 percent quantity threshold. Check a full ordinary bag and pending ears with eight ears already collected. Another eligible victory can still reserve a new find. The **Questgegenstände** section of the journal displays only collected pieces.

With nine ears collected, race collection of two separate two-ear claims. Exactly one ear counts and takes the objective to ten. Search for any remaining pending pieces for that exact goal, including outside the first 100 rows. Check claims for different goals, runs and heroes and the ordinary fur claim. Also exercise carried weight, trade, bank and the ground through ordinary tools.

[AuthoredLootH2Test](../server/src/test/java/org/jadv/server/content/projection/AuthoredLootH2Test.java) · [AccountSessionTest](../client/src/test/java/org/jadv/client/session/facade/AccountSessionTest.java)

### P186 Check quest delivery and abandonment

<!-- manual: JADV-178/E JADV-178/F JADV-191/F -->

With an ordinary character, abandon the exact task from the journal at five and again at ten collected ears. Check that the run loses its collected pieces and pending finds together. Accept again and verify zero ears. Replay a previous collection and compare unrelated holdings.

Take ten collected ears along the public road to the other settlement’s cook and confirm delivery. Check one award of 75 XP and ten copper and the completed run at both cooks. Race an abandonment against delivery and retrieve the original receipt after losing the reply. Verify one terminal result and its matching holdings and balance.

[AuthoredCookH2Test](../server/src/test/java/org/jadv/server/quest/AuthoredCookH2Test.java) · [AccountSessionTest](../client/src/test/java/org/jadv/client/session/facade/AccountSessionTest.java)

### P187 Check private quest details and pins

<!-- manual: JADV-123/C JADV-191/G JADV-191/H JADV-191/I JADV-191/J -->

Open the conversation at the personally recognized cook. Check the yellow offer mark, the grey active mark and the yellow ready mark. With eight ears collected and two pending, check the giver, description, objective and reward in the journal. Actual progress stays at 8/10. Pin the task and open **Ansicht → Angeheftet**. Sign in again as the same character. The pin appears on each journal page.

Collect the final two ears. The compact objective shows 10/10 and directs you back to a cook. Delivery takes priority. Confirm abandonment or delivery separately from its preview. After delivery the marker and pin disappear. Use a second character on the same account to check that the task, find notice, progress, pin and receipts stay private. Expect the new character’s own offer at the recognized cook.

Check the 20 active pins and the available slot after a task expires.

[AuthoredCookH2Test](../server/src/test/java/org/jadv/server/quest/AuthoredCookH2Test.java) · [AccountSessionTest](../client/src/test/java/org/jadv/client/session/facade/AccountSessionTest.java) · [TargetsTest](../client/src/test/java/org/jadv/client/combat/TargetsTest.java) · [QuestBookPinTest](../server/src/test/java/org/jadv/server/quest/QuestBookPinTest.java)

### P188 Rehearse the first playable world

<!-- manual: JADV-172/D JADV-173/D JADV-174/G JADV-177/E JADV-178/G -->

Import the checked full bundle into an empty H2 database. Through ordinary account admission, check the two races, five classes and two body forms per race. Compare the location, heading and body form in the transmitted frame. [AuthoredBirthsTest](../server/src/test/java/org/jadv/server/account/AuthoredBirthsTest.java)

Start one character for each race and class with bound starter equipment and zero copper. Defeat ten full-health level-one hares, collect one ear from each and check the empty ordinary drop. Deliver after earning 50 XP and collecting ten ears. For at least one character from each settlement, follow the confirmed road to the other cook. Delivery brings the lifetime total to 125 XP, level two and ten copper. Buy a suitable upgrade for at most ten copper and equip it. [M1ProgressionTest](../server/src/test/java/org/jadv/server/simulation/M1ProgressionTest.java)

In a separate run collect five ears. Follow the road, let the character die in an ordinary fight in the visited settlement and revive there. Sell an eligible piece and keep its personal receipt. Reopen the same H2 file for a new server visit. Check the saved location, 5/10, new NPC incarnations and buyback rights at the original merchant. [AuthoredLootH2Test](../server/src/test/java/org/jadv/server/content/projection/AuthoredLootH2Test.java)

Start the native client with the account service on loopback. Compare both settlements, rendered animals and threat rings. Open the personal journal, pin a task and check the local merchant’s offers. Use a disposable client profile for this check. [M1NativeCheck](../client/src/test/java/org/jadv/client/M1NativeCheck.java)

### P189 Check personal group rights at defeat

<!-- manual: JADV-192/A JADV-192/B JADV-192/C JADV-192/D -->

Defeat an ordinary animal with the first effective hit from one of five group members. Use a published loot table that grants proximity rights. Check five distinct private rolls and the same five experience recipients. Read the resulting claims on separate sessions. A living connected group member exactly 30 metres away behind a wall qualifies. Compare a position across the boundary and one in full protection at the cook.

Let one effective participant die before the victory and let another disconnect. Verify the earned shares. A successful voluntary escape excludes the character even after a quick return. Capture membership at defeat and admit someone to the team afterwards. Compare the original receipts and the sealed recipient set.

Have a second group contribute effectively within the admission window. Keep a third uninvolved group nearby. Check the two eligible groups, the third group and a character switching circles. Replay the original victory. The receipt includes each qualifying character once.

Change the active loot table’s eligibility and check a previously spawned animal at the next defeat. Change the profile radius. Verify that it waits for restart and that the running game uses the active radius for the victory.

[AuthoredLootH2Test](../server/src/test/java/org/jadv/server/content/projection/AuthoredLootH2Test.java) · [ParticipationBoundaryTest](../world/src/test/java/de/jadventure/world/combat/model/ParticipationBoundaryTest.java) · [GroupProximityTest](../world/src/test/java/de/jadventure/world/combat/model/GroupProximityTest.java) · [AuthoredGroupReleaseTest](../server/src/test/java/org/jadv/server/content/release/AuthoredGroupReleaseTest.java)

### P190 Check private group quests and hunting demand

<!-- manual: JADV-176/F JADV-178/H JADV-189/E JADV-192/E -->

Form a group in one area using five ordinary accounts. Give the characters different collected ear totals before their shared victory. Set the five drops to 2, 1, 1, 2 and 1. Check seven ears, five personal claims and collection up to each character’s limit of ten. Decline ordinary loot and collect the required quest find. Abandon one run and reach the objective on other connections. Reconnect and reopen the database to compare the original collection receipt and the number of draws.

Have all five group members attack in the hare territory. They count as one hunting unit. A sixth character accepts the task and the base wait remains 300 seconds. Have the character abandon the quest and attack independently. The existing wait drops to 150 seconds. Check departure and expiry of the recent activity window. The shortened wait stays in effect. Check for one new identity on the next free step at the deadline.

Start the packaged account service on loopback with separate WebSocket connections and ordinary accounts. Compare personal reward notices, find identifiers and journal states for the same victory on each connection. A nearby character outside the group receives no share.

[AuthoredLootH2Test](../server/src/test/java/org/jadv/server/content/projection/AuthoredLootH2Test.java) · [GroupHuntCheck](../client/src/test/java/org/jadv/client/GroupHuntCheck.java)

### P191 Check personal experience and weapon practice

<!-- manual: JADV-100/B JADV-177/F JADV-193/D JADV-193/E JADV-193/F -->

Settle 25 base XP for a level-five opponent with two entitled characters at levels three and seven. Check 18 and 12 XP. Compare gaps of five, six and fifteen to the highest level in the same circle. A character awarded zero XP still counts in the shared divisor. Replay settlement and check the original personal receipt.

Have all five starting classes defeat eight full-health level-one hares as a group and collect the ears. Each character earns two XP per victory and 75 XP plus ten copper at delivery. At 91 total XP, check level one, an approved purchase for level two and the equip refusal. Characters present through proximity earn XP and keep their original weapon practice.

Use a sword, dagger and mace with the corresponding starting skills of 15. Check a tenth after effective use. Repeat on level-one and level-two hares up to 17 and 19. Check a dodge, no life loss, a fresh sign-in and an already higher skill value. The skills tool shows the confirmed value of the currently held weapon family.

[AuthoredExperienceTest](../server/src/test/java/org/jadv/server/account/AuthoredExperienceTest.java) · [AuthoredGroupProgressTest](../server/src/test/java/org/jadv/server/quest/AuthoredGroupProgressTest.java) · [AuthoredPracticeH2Test](../server/src/test/java/org/jadv/server/simulation/AuthoredPracticeH2Test.java)

### P192 Check allocated equipment budgets

<!-- manual: JADV-70/B JADV-177/G JADV-187/C JADV-194/C JADV-194/D JADV-194/E -->

Value two pairs of trousers at item level 20 with equal eligibility and different grades. Both have 160 budget points. Use the reference health calculation to check the effect of constitution and confirm the induced change consumes no separate budget. Calculate a minimum level from direct values. Check an understated level, an unknown effect and a missing effect price. Exercise linear, interpolated, relative and registered costs independently.

At item level 200, compare the total budget of a two-handed weapon and two one-handed pieces. Check their equal base price at comparable rates. Buy valued trousers, equip them as a mage and trade them to a priest. On equipping, swap the primary and secondary attributes and preserve the fixed constitution contribution. Reopen H2 to check the original identifier, template binding and allocation. Check release rejection with a missing valuation or price.

Start a character with a released weapon. Compare its item level, identity and stored points with the starter kit. Use its ordinary attack as in P177.

[ItemBudgetTest](../world/src/test/java/de/jadventure/world/inventory/ItemBudgetTest.java) · [AuthoredItemBudgetH2Test](../server/src/test/java/org/jadv/server/content/release/AuthoredItemBudgetH2Test.java) · [AuthoredKitsTest](../server/src/test/java/org/jadv/server/content/projection/AuthoredKitsTest.java)

### P193 Check enchantments and sockets

<!-- manual: JADV-195/A JADV-195/B JADV-195/C -->

Check both creation limits and the number of intrinsic enchantments for all six grades. Allocate points to an attribute bonus and a lowered level requirement. Attempt to equip a piece whose primary attribute requirement would be met only by its own effect. It remains ineligible.

Open **Werkstatt** near a personally identified merchant with released recipes. Select an addition and check the item, the artisan and the wearer separately. A failed item or artisan check prevents confirmation. Select a different addition for the same item. Compare the old and new effects and explicitly confirm replacement. A wearer below the new addition’s level keeps the base item and its original requirements. The additional effect stays dormant until the condition is satisfied.

Insert a valued gem and compare the base, current and usable levels. An addition and gem can raise the level past the creation range. Apply a temporary coating to the same dagger. Compare the unchanged permanent valuation. With the new valued item unequipped, confirm sale together with its valued gem after the warning. Reopen H2 and buy back both identifiers under the original receipt.

[ItemUpgradesTest](../world/src/test/java/de/jadventure/world/inventory/ItemUpgradesTest.java) · [AuthoredItemImprovementH2Test](../server/src/test/java/org/jadv/server/character/AuthoredItemImprovementH2Test.java)

### P194 Check opponent budgets and loot value

<!-- manual: JADV-175/C JADV-176/G JADV-197/C JADV-197/D JADV-197/E -->

Check the matching reference values for every released opponent level. Increase movement and offset it elsewhere in the allocation. Exercise underpowered and overpowered combinations, direct absolute values, unpriced abilities and excess pack assistance. Spawn opponents across all five levels and check effective combat values, reach and protected areas. An alternative legal hare profile can spawn an opponent with 130 life.

Calculate the Alderwell hare value for all five classes. A 33 percent chance of a one-copper pelt and a one percent chance of three-copper armor produce 0.36 copper. Include guaranteed counts and preference bonuses when suitable alternatives exist. Exclusive hare ears add zero ordinary value. Lower the individual ceiling below three copper and check that the rare armor blocks release despite the small expected value.

Open the authorized server preview for a relevant package. A hare slot at 300 seconds gives 4.32 copper per hour and at 60 seconds gives 21.6. A fixed wait produces equal figures. A source without a scheduled return has no hourly estimate. Verify the preview’s authorization on a separate connection.

[NpcBudgetTest](../world/src/test/java/de/jadventure/world/encounter/NpcBudgetTest.java) · [AuthoredNpcBudgetTest](../server/src/test/java/org/jadv/server/content/projection/AuthoredNpcBudgetTest.java) · [AuthoredLootValueTest](../server/src/test/java/org/jadv/server/reward/AuthoredLootValueTest.java) · [WorldReleaseChannelTest](../server/src/test/java/org/jadv/server/wizard/WorldReleaseChannelTest.java)

### P195 Check personal equipment comparisons

<!-- manual: JADV-196/B JADV-196/C -->

Compare rings 2 and 5 against 3 and test a vacant ring slot. Check item level 200 against 200 in equal hands. A one-handed 201 beats a two-handed 200. Expand the gold creation range to 201 for the authored example and check that the default range rejects it. A two-handed 200 beats 210 and 170 but falls short of a sole 210. Verify each displaced piece and slot. Compare an intact, worn or repaired piece and an addition whose wearer requirement is unmet. Read the actual and potential values, independent eligibility and the original grade.

For a mage and a warrior, wear the same usable level and inspect it in inventory, at a merchant, in a personal buyback, in a secured trade, at the storekeeper, in personal loot, in the cook’s delivery preview, and over an identified ground label. The same usable level has no sign. Test the sword’s class restriction, the repaired values, and the concealed or out-of-range ground and bank views. Confirm the delivery and recover its original receipt. Collect the original item reward.

[EquipmentComparisonTest](../world/src/test/java/de/jadventure/world/inventory/EquipmentComparisonTest.java) · [AuthoredEquipmentComparisonH2Test](../server/src/test/java/org/jadv/server/inventory/AuthoredEquipmentComparisonH2Test.java)

### P196 Check revaluation of stored equipment

<!-- manual: JADV-199/A JADV-199/D JADV-199/E -->

In a prepared H2 inventory keep equivalent awarded items in equipment, storage, pending collection and a personal merchant buyback. Keep the original receipts and a piece with its exact socket attachment. Preview a package changing block chance from 0.25 to 0.30 per point and introducing a later template. Read the actual anonymous counts by store and class, including the separately marked legacy cases. Compare 20 points at five percentage points while the release waits and six after restarting. Collect and buy back the original pieces and compare all load routes. Confirm the earlier factors as a new release, restart and verify five again.

Remove a priced effect and then add an awaiting piece carrying that allocation after confirmation. The new start declines the incompatible release and preserves the active fingerprint. Verify the prior payouts, prices, receipt links and exact sockets independently of the valuation.

Check that explicit H2 and PostgreSQL standalone profiles admit the authored realm. An authored cluster configuration is refused. Rehearse the PostgreSQL writer and a verified restart in [P205](#p205-check-local-compose-and-postgresql-recovery).

[AuthoredItemRevaluationTest](../server/src/test/java/org/jadv/server/session/facade/AuthoredItemRevaluationTest.java) · [ServerSettingsTest](../server/src/test/java/org/jadv/server/config/ServerSettingsTest.java)


### P197 Check combat simulation and release

<!-- manual: JADV-198/A JADV-198/B JADV-198/C JADV-198/D -->

Build the server and simulate the unchanged authoring directory twice. Compare both JSON reports. For every class exercise hare levels 1 and 2 against level 1, rat 1 against level 1, wolves 3 and 4 against level 3, and alpha 5 against levels 5 and 1. The reference runs use seeds 92, 271 and 753173. Check the actual starter kits against hare 1 and alpha 5, direct pack calls by a wolf and alpha, and a joint attack by all classes. Read wins, losses, timeouts, duration, lowest life and remaining life. Check 0.36 copper per hare defeat, 4.32 copper per hour at normal respawn and 21.6 at minimum wait.

Open a combat-relevant preview on an authorized account. Check that it waits for the report and that the current base and owning visit control the report. Confirm an otherwise valid edition that produces warnings. Remove the reach cost in a separate package and set the allowed offense combination too low in another. Both packages fail early and preserve the active edition. Another account cannot read the report.

Use the controlled monotonic clock to check that the 60-second compute allowance also covers preparation. An interrupted simulation reports a blocking reason.

[AuthoredCombatSimulationTest](../server/src/test/java/org/jadv/server/content/release/AuthoredCombatSimulationTest.java) · [WorldReleaseChannelTest](../server/src/test/java/org/jadv/server/wizard/WorldReleaseChannelTest.java) · [CombatReportsTest](../server/src/test/java/org/jadv/server/content/release/CombatReportsTest.java)

### P198 Check the offline world editor and existing tools

<!-- manual: JADV-200/A JADV-200/B JADV-200/C JADV-200/D -->

Start the world editor in its separate profile. Create a world, open it through World.json, make a copy in a new directory and open a full export as a working project. Restart the editor and reopen the same project from recent entries. Check the original sources after copying and opening the export.

Open several definitions in tabs and edit two together. Switch tabs, dock a panel and resize it. Undo an edit and redo it. Save and reopen the documents. Next change a file outside the editor while an unsaved draft is open. The editor reports the affected file and preserves the local edits. Close with a further unsaved draft using the native window control and the application quit command. Cancel both prompts and save the same draft.

Run P10 and P11 through the existing JavaFX tools. Check the bundled examples including Mühlenweg and Hofanlage. Compare the verified workflows in the development guide.

[WorldDocumentsTest](../world/src/test/java/de/jadventure/world/content/authoring/WorldDocumentsTest.java) · [ProjectEditorCheck](../client/src/test/java/org/jadv/client/ProjectEditorCheck.java) · [EditorCheck](../editor/src/test/java/org/jadv/editor/EditorCheck.java) · [RecentWorldProjectsTest](../client/src/test/java/org/jadv/client/authoring/RecentWorldProjectsTest.java)

### P199 Check definitions and their uses

<!-- manual: JADV-179/C JADV-180/E JADV-200/E -->

Open a working copy of `content/JAdventure`. Set the wolf as the alpha's parent. In **Felder**, set the number of helpers to two and apply it. Check the effective value and the alpha file as its origin. After **Zurücksetzen**, the value is one from the wolf file. Edit a list and check a missing translation for the default language.

Open both starting levels and the soup quest from the hare's uses. Try to delete the hare and check the diagnostic. Rename it in the same definition kind. Save and reopen the project. Compare the retained UUID and updated typed references, including a level fragment in a separate case.

Use disposable copies to introduce a wrong field type, an inheritance cycle and a missing reference. Compare the locations in the editor diagnostics with the command-line content check. Then open **Einzelimport**, select the alpha from a checked export and review its dependencies before confirming import into an empty test world. After saving, the destination's World.json and the source files remain intact.

[WorldEditorDefinitionsFlowTest](../world/src/test/java/de/jadventure/world/content/cli/WorldEditorDefinitionsFlowTest.java) · [DocumentMutationsTest](../world/src/test/java/de/jadventure/world/content/authoring/DocumentMutationsTest.java) · [WorldEditorDefinitionsCheck](../client/src/test/java/org/jadv/client/WorldEditorDefinitionsCheck.java)

### P200 Check map layers and placement

<!-- manual: JADV-188/D JADV-200/F -->

Open both starting levels in **Karte** in the authoring project. Toggle the visibility and lock of a layer independently. Check fixed services, decoration, collision, walkability, aggression, pursuit, protection and triggers. Follow both passages and check all ten resolved class starts. Remove a return route in a working copy and check the warning at the affected passage.

Edit the hare area using a circle, a rectangle and a polygon. Check 15 proposed homes at the configured minimum separation. Draw an invalid area and read the cause. Paint one ground cell, save and compare the bytes in the other chunks.

Export the hourly report from an authorised visit to the authored world. Load it under **Korrekturen** on the map. Check totals for each cell and simulation hour and the distinct NPC count for the level. Check the real movement correction and the hour boundary test.

[WorldEditorLevelCheck](../client/src/test/java/org/jadv/client/WorldEditorLevelCheck.java) · [LevelTerrainRasterTest](../client/src/test/java/org/jadv/client/authoring/level/LevelTerrainRasterTest.java) · [NpcCorrectionsTest](../world/src/test/java/de/jadventure/world/encounter/NpcCorrectionsTest.java) · [WorldReleaseChannelTest](../server/src/test/java/org/jadv/server/wizard/WorldReleaseChannelTest.java)

### P201 Check the quest workflow and local dialogue

<!-- manual: JADV-178/I JADV-191/K JADV-200/G -->

Open the soup quest in a working copy and choose **Questablauf**. Start the trial, accept the offer, check that delivery stays blocked before collection and complete the quest once the goal is satisfied. Restart the trial and abandon an accepted quest.

Edit the offer text for both cooks and the reward. Check diagnostics and blocked application for a wrong source, unreachable area and missing recipient. Correct the draft, apply its preview, save and reopen the quest and both dialogue files.

Add a second collection objective in an isolated H2 world. Finish the ear objective while wolf teeth remain as personal finds. Check that the cleanup clears only surplus pending ears, that delivery requires both objectives and that the ordinary starting world keeps its original quest.

[WorldEditorQuestCheck](../client/src/test/java/org/jadv/client/WorldEditorQuestCheck.java) · [QuestEditorH2Test](../server/src/test/java/org/jadv/server/quest/QuestEditorH2Test.java) · [QuestFlowTest](../world/src/test/java/de/jadventure/world/content/authoring/QuestFlowTest.java)

### P202 Check play previews and animal models

<!-- manual: JADV-201/E JADV-201/F -->

Change a starting level in a working copy and leave it unsaved. Select a walkable point on the map and open **Hier spielen**. Select race, vocation, rank and equipment. The regular client joins its own local server. Close the preview and verify that the source file still has the same bytes and that the draft survives until an explicit save.

Check the seven clip states for an original animal. Change speed, rotate and zoom. Compare the attack at contact and at individual frames with the ground and collision boundary visible. Choose another clip in a model definition and apply it as a draft. Select a model without a GLB and then a blocked start point. Check the two diagnostics.

[PreviewCharacterTest](../server/src/test/java/org/jadv/server/preview/PreviewCharacterTest.java) · [WorldEditorPreviewCheck](../client/src/test/java/org/jadv/client/WorldEditorPreviewCheck.java)

### P203 Check balancing draft and real stock

<!-- manual: JADV-201/A JADV-201/B JADV-201/C JADV-201/D -->

Open the hare in a working copy of the bundled world. In **Balancing**, lock damage at 20%. Change health from 30% to 31%. Save and confirm that the shares total 100% and damage is 20%. Try 95% health while damage is locked. The editor reports that these values cannot total 100%. Offer an invalid authored NPC distribution to the release preview and verify that it cannot be accepted.

In the balancing profile, change the block factor from 0.25 to 0.30. Compare five classes and the reference with 20 fixed block points and 20 primary-attribute points. Block chance changes from 5 to 6 percentage points. The mage's primary attribute is intellect and the priest's is wisdom. Start with **Bestand** before importing a report and confirm that counts are unavailable.

On a private test world with existing equipment, use the authorised wizard's `preview-items` command to export the prepared full package's anonymous stock counts. Check the base and candidate, all seven places, all five classes and the reference. Load the file into the matching draft. Change a definition and observe that the earlier figures are unavailable. Confirm the peer denial and that exporting the preview leaves the active edition unchanged.

Run **Entwurf simulieren** with the edited working copy. Compare the NPC budget, legal and generated item levels, base XP, expected loot value and warnings with the reports from the same directory through `--simulate-world`. Confirm that the simulation itself leaves the original authoring files intact.

[WorldEditorBalanceCheck](../client/src/test/java/org/jadv/client/WorldEditorBalanceCheck.java) · [AuthoringBalanceTest](../world/src/test/java/de/jadventure/world/content/authoring/AuthoringBalanceTest.java) · [AuthoringNpcBudgetReportTest](../server/src/test/java/org/jadv/server/content/release/AuthoringNpcBudgetReportTest.java) · [AuthoredItemRevaluationTest](../server/src/test/java/org/jadv/server/session/facade/AuthoredItemRevaluationTest.java)

### P204 Check private wizard world releases

<!-- manual: JADV-180/F JADV-181/G JADV-181/H JADV-200/H -->

Start a private authored world and join it with a wizard. Use **Weltfreigaben** to export the active edition into a new local folder. Open the export in the offline editor as a working copy. Edit the German soup quest title and description and save the working copy. Keep the original export for **Basisexport zum Projekt**. Have another wizard release a different German title and a changed English title. The local save leaves the server edition and game state unchanged.

Compare the local folder with the server. Read the base, current and incoming values. Try to continue with the conflict unresolved. Select the local title and inspect the new release preview and its dependencies. Check that the active revision changes only after confirmation and that the independent English change survives. Review active definitions and the reason and dependencies for waiting and failed groups in an isolated release fixture.

Propose a rollback to the original revision, then confirm it. The restored definition receives a new revision. Deliver the soup quest accepted earlier. The original text, collection target and one payment of 75 XP and 10 copper are preserved. Revoke the wizard role while a preview is open. The privileged view closes and delayed responses cannot restore it. An ordinary account cannot open this view.

[ReleaseComparisonTest](../server/src/test/java/org/jadv/server/content/release/ReleaseComparisonTest.java) · [AuthoredCookH2Test](../server/src/test/java/org/jadv/server/quest/AuthoredCookH2Test.java) · [WizardWorldWindowCheck](../client/src/test/java/org/jadv/client/WizardWorldWindowCheck.java)

### P205 Check local Compose and PostgreSQL recovery

<!-- manual: JADV-171/C JADV-182/B JADV-202/A JADV-202/B JADV-202/C -->

Prepare a new normal profile. Start Compose with an empty database. Delay the database and verify that the game WebSocket upgrade and the administration TLS handshake fail until the corresponding services start. Once migration completes, invoke `initialize` without a terminal and record the refusal. Run it in a real terminal and use the generated password through HTTPS. Confirm that detached logs and the image omit the passwords.

Offer a deliberately invalid initial world. Verify refusal and closed game access. Correct the same directory and retry. Compare normalized H2 and PostgreSQL exports of the same bundled world. Read the PostgreSQL profile role and check that it has no superuser authority. A normal profile has only the correctly bootstrapped administration account before any player registration. Compare it with a separate explicitly prepared test profile.

In a private world collect exactly five ears and sell a fur to create an open personal buyback. Record the world fingerprint and selected character/item relationships. Replace both containers while keeping their volumes. Sign in again and check five ears, original buyback terms and renewed NPC incarnations. Recover a verified backup into a separate empty PostgreSQL database. Check the same world fingerprint and game state and complete the original buyback exactly once.

[AuthoredPostgresTest](../server/src/test/java/org/jadv/server/account/AuthoredPostgresTest.java) · [check-compose-local](../scripts/check-compose-local.py) · [AuthoredPostgresContinuityTest](../server/src/test/java/org/jadv/server/adapter/jdbc/AuthoredPostgresContinuityTest.java)

### P206 Check both databases and the M2 world

<!-- manual: JADV-174/H JADV-178/J JADV-192/F JADV-199/F JADV-202/D JADV-202/E -->

Start H2 and local Compose PostgreSQL from the same checked world. The comparison uses the active world fingerprint. It compares personal ledger outcomes through their ownership and request relationships, since test profiles generate their own identifiers.

Use `wss://127.0.0.1:PORT` and `--server-certificate=/absolute/profile/path/web.pem` for Compose. Confirm ordinary account negotiation and entry. Check rejection with plaintext, an unrelated profile certificate and a mismatched server name.

Run `python3 -B scripts/check-m2-stores.py --out PRIVATE_DIRECTORY`. In each database run all ten race and class paths. Verify ten level-one hare victories and ten collected ears, 125 total XP at level two and ten copper after delivery. Buy and equip a suitable improvement. Check ordinary delivery in both directions. Compare the released content and confirmed progression before comparing tactical timing measurements. Observed case maxima ranged from 7.30 to 19.90 seconds and 13 to 45 percent of health lost. They exceeded the level-one hare warning thresholds.

Run `python3 -B scripts/check-group-matrix.py --out SEPARATE_PRIVATE_DIRECTORY`. Use six real account WebSockets in each backend. Verify five personal rewards and a nearby unrelated control account. Interrupt a contributor before the final attack, confirm its missing connection as an ordinary group member, then collect its own result after reconnection. Repeat with a disconnected member relying only on proximity. Compare per-character fund, XP and receipt relationships. Record natural draw quantities separately.

Edit a local world copy and compare the candidate as a wizard. Confirm the valid factor change and see the restart boundary wait. Reopen the common server and inspect the same older stored allocations after activation. Refuse an obsolete or invalid candidate while keeping the effective head. Prepare the historical factors as a rollback and confirm it separately. After restart check the new revision, older item identities, sockets and confirmed sales, and the block reference of five, six and five percentage points for the same twenty points. Repeat the persistence and receipt cases with both backends.

Run `python3 -B scripts/check-m2-native.py --out NEW_PRIVATE_DIRECTORY` on a desktop using the packaged client. Inspect Alderwell and Clayspear at first entry and after reopening. Check the cook, the restored personal quest pin, merchant offers, equipment comparison and red danger rings. Four ordinary authorized observations per backend are under `ordinary-frame-packets`. The 45 calibrated captures per backend in `calibrated-animal-poses` show all seven states for each of the four animals plus contact timing, interruption and heading. The world fingerprints must agree. Verify the files with `shasum -c evidence.sha256` in the output directory. In `client/target`, verify `client-runtime.sha256` from that directory against the packaged client and its runtime files. The PostgreSQL report also records the exact local Compose image ID.

The 126 standard simulations include 91 balancing warnings. All fifteen reference starts against alpha level five and the five runs with issued starting equipment won. Retain these combat results in the report.

Compare the reports with P188 through P205, including the recorded combat balance warnings and earlier editor compatibility checks. Keep incomplete product coverage separately identified. This local acceptance does not publish an application package.



### P207 Check boss attempts, access and reset

<!-- manual: JADV-190/E JADV-204/B JADV-204/C JADV-204/D -->

Join a fresh test world with two characters in the same group and an independent character. Walk through the own-entry exit into the authored private level. Ordinary routes are available before a confirmed attack. Exercise open access, a bounded area and a whole-run lock.

A whole-run lock affects the entrances of that run. Resume a disconnected character in the same stay and admit the independent group to a separate run. Under an area lock, the ordinary exit outside the area remains usable. A personal return after leaving the group requires the fight and the applicable lock to end.

Remove the ability to fight from the participants in the boss room. A living character cut off at the entrance cannot sustain the attempt. Confirm a reachable authorized internal rescue. When poison is lethal at the end of the rescue window, settle the victory. Rehearse a failed attempt separately. Access opens, no boss reward is issued and preparation is visible.

On reset, compare a body returning home, the same bodies restored to their original state and new bodies at the configured placements. Reopen one store with a confirmed stage and one incomplete attempt. The previously confirmed stage survives. The interrupted fight supplies no victory booking.

Enter two nested private authored levels from a public level and then return to the first. After both runs expire, resume at the confirmed public origin with all three original travel receipts.

[AuthoredTravelTest](../server/src/test/java/org/jadv/server/session/facade/AuthoredTravelTest.java) · [BossEncounterTest](../world/src/test/java/de/jadventure/world/encounter/BossEncounterTest.java) · [MilestonesTest](../server/src/test/java/org/jadv/server/travel/MilestonesTest.java)

### P208 Check summons and full recreation

<!-- manual: JADV-197/F JADV-204/E JADV-204/F JADV-204/G -->

Release an encounter with two direct summons and three descendants, configured placements, timers, an obstacle and a pulsing area. Each descendant appears only after its parent spawns.

Abort an attempt with `RECREATE`. Check all five removed helpers, the cleared path and the stopped pulses. Replay an old attack and a previously scheduled timer. Compare the new body and attempt with the original placement and level. The existing ordinary wolf follows its own rules.

Defeat a summon repeatedly. `NONE` produces no personal receipt. Under `BUDGETED`, its effective contribution counts only in the confirmed boss receipt. Check the original approved reward, older receipts, consumed resources and confirmed stages.

[AuthoredTravelTest](../server/src/test/java/org/jadv/server/session/facade/AuthoredTravelTest.java) · [EncounterSummonsTest](../world/src/test/java/de/jadventure/world/encounter/EncounterSummonsTest.java) · [AuthoredEncountersTest](../server/src/test/java/org/jadv/server/content/projection/AuthoredEncountersTest.java) · [MilestonesTest](../server/src/test/java/org/jadv/server/travel/MilestonesTest.java)

### P209 Check personal quest guidance

<!-- manual: JADV-205/A JADV-205/B JADV-205/C JADV-205/D JADV-205/E JADV-205/F JADV-205/G -->

Use a fresh authored settlement and two ordinary characters. Accept a collection task and choose **Ziel anheften** in **Journal**. Open **Karte** before personally seeing the target area. Verify a broad direction in the map margin. A direction has no map point or distance. Let only the second character explore the area. Its discovery must remain private. Explore the area with the first character and verify a yellow diamond for remembered ground.

Approach a personally recognised supplier with unmet need. The outside yellow ring can appear together with the red enemy ring and the turquoise selection ring. A visible namesake, a silhouette and a defeated body have no yellow ring. This also applies to a personally identified summon from the same blueprint. A pending find leaves the yellow ring and map guide active. Collect the last required unit and verify that both disappear for that character. For the second character, abandon an active task. Pin another eligible task and verify that the map then follows its target area.

From the project root run `./mvnw -pl server,client -am -Dtest=QuestGuidanceWireTest,AuthoredQuestGuidanceTest,AnimalSelectionTest,SummonedQuestSupplierTest -Dsurefire.failIfNoSpecifiedTests=false -Djadventure.selection.proof=PRIVATE_FRAME_DIRECTORY package`. Then use the native invocation from [P27](#p27-character-picker) with `org.jadv.client.AnimalSelectionCheck PRIVATE_FRAME_DIRECTORY NEW_OUTPUT_DIRECTORY`. The check uses the ordinary H2 actor observations and a calibrated hostile model for the combined rings. Expect `QUEST_GUIDANCE_NATIVE_OK` and inspect the four `quest-*.png` files.

Also run `./scripts/check-database --quest-guidance` with an installed PostgreSQL 17.12. Check an older terrain page after migration, explicitly shared terrain after a checkpoint, and personally seen terrain after a cold reopen. A terrain page requires evidence of direct sight to support a quest position.

[AuthoredQuestGuidanceTest](../server/src/test/java/org/jadv/server/content/projection/AuthoredQuestGuidanceTest.java) · [QuestGuidanceWireTest](../protocol/src/test/java/org/jadv/protocol/codec/QuestGuidanceWireTest.java) · [AnimalSelectionCheck](../client/src/test/java/org/jadv/client/AnimalSelectionCheck.java)

### P210 Check package boundaries

From the project root run `python3 scripts/check-packages.py` followed by `./mvnw -B -ntp clean package`. With the project JDK on PATH also run `python3 scripts/check-packages.py --bytecode`. Expect zero packages in cycles for protocol, world, client, editor and terrain rendering. No additional direction may enter a cycle on the server. In a disposable copy move a world rule to a mismatched directory. The check must identify its path. Discard the copy and check the unchanged sources again. `BehaviorTest.registration` checks old version keys, rejected class names and binding to the correct factory.

### P211 Check class data

Run P210. Use ClassProfileTest together with the individual class tests to check unlock order, cost and deadlines. Changing paths or proficiency must revoke locked choices. ClassGrowthTest compares every level with the original table. AuthoredKitsTest must retain a valid change in the released kit and reject invalid point totals. PartDraftTest covers selection, dragging terrain, items and obstacles.

### P212 Check the V2 server and contract

From the project root run `./mvnw -B -ntp -pl protocol,client-v2,game-server-v2 -am clean package`. Require the existing protocol tests to pass. Check for both `de.jadventure` reactor entries at `2.0.0-SNAPSHOT`, a successful `protoc` run and a passing [GeneratedContractTest](../game-server-v2/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java). The test reads and reproduces the v3 account frame with explicit empty `Play` and checks that absent `Play` remains distinct. Run `./mvnw -B -ntp -pl protocol clean test` to check the existing codec independently.

Run the [new Quarkus process](OPERATIONS.md#separate-processes). Require loopback startup and HTTP 404 from `/`, `/account` and `/play/Robin`. Stop the same process and check that its listener closes. No live V2 client connection is available in this milestone. [JADV-206](SPECIFICATION.md#v2-server-foundation)

Open the V2 pages from the [guide index](README.md). Check that the [client status](v2/client.md), [protocol reference](v2/protocol.md) and [server generation guide](v2/server.md) are available in both languages. From the project root run `python3 scripts/check-docs.py` and require both editions and all local links to pass.

---

[Guide index](README.md) · [![UK](images/uk.png) English](ACCEPTANCE.md) · [![DE](images/de.png) Deutsch](ACCEPTANCE_de.md)
