[![UK](images/uk.png) English](ASSUMPTIONS.md) · [![DE](images/de.png) Deutsch](ASSUMPTIONS_de.md) · [Guide index](README.md)

# What was decided and what was assumed

The first two sections distinguish the owner’s decisions from the agent’s choices. The date of the initial prototype decisions is 22 December 2026. A successful test demonstrates current behaviour. It cannot turn a technical default into a permanent requirement.

## Confirmed scope

| Origin | Binding choice | Check |
| --- | --- | --- |
| Explicit replies | Two clients in one world on one server. Click a destination and calculate the path. Equipping the greatsword returns both sword and shield. | P1, P2, P5 |
| Owner decision, 23 December 2026 | Use the Metal library shipped with OpenJFX on macOS. No independent shader rebuild is required. | A-08 and [package verification](RIGHTS.md#private-package-verification) |
| Accepted proposals | One shared copy of each item, automatic approach and pickup, persistent ownership and positions, players also block one another. Hand conflicts displace the whole item. | P3–P7 |
| Original request | Java, JavaFX, direct zone connection, local method calls, separate editable graphics, five items, harmless combat gestures and dragon collision in flight. | JADV-06–20 |
| Item expansion | Independent types, instances and sites, server-side CRUD and respawn. | JADV-25–27 |
| World | Separate maps, levels and instances. Assemble maps from parts and support invisible barriers. | JADV-28–30 |
| World editor | Pick and place parts visually. Set fixed objects, item sites and actor starts per level. | JADV-31–33 |
| Part editor | Create parts, paint individual cells and place items and obstacles. | JADV-34–36 |

## Implementation choices

The following AI choices are in use. Each row says why, what would change and how to review it. They remain open to revision. The impact estimate describes affected components, independent of effort in days.

| ID | Choice and rationale | Effect, alternative and check |
| --- | --- | --- |
| A-01 | Two fixed names and loopback WS simplify local setup. | Anyone on this Mac can use a free profile. Public service needs identity, authorisation and TLS throughout. Check P1. |
| A-02 | Quarkus WebSockets Next, JSON and full snapshots at 20 Hz simplify debugging and reconnects. | Bandwidth scales with visible actors and recipients. Measure before introducing deltas, sequence recovery or another codec on both ends. See P1 and P2. |
| A-03 | A half-unit grid, circular bodies and 1.6 pickup range keep movement inexpensive. | Corridors may look wider than their usable width. Changing reach or body size needs paths, labels and map tests together. See P2–P4. |
| A-04 | Seed 1937 and a fixed sequence make dragon tests repeatable. A gesture lasts 1.2 s. | Variety is limited. Change phase policy on the server and timing curves on the client together. Compare P3 and P6. |
| A-05 | One JSON snapshot with an exclusive writer avoids a database. All completed item replies are retained for retries. | The file grows and each change rewrites it. Bound retention only with a replay policy. Multi-host ownership needs a different store. Check P4 and P7. |
| A-06 | UUIDs replace the former shared type and instance key. Sites use names so duplicate types remain distinct. | Changing keys again requires another save and protocol migration. Check P4 and P8. |
| A-07 | Local JSON geometry plus Java motion code keeps the 3D client small. | Dye changes affect only that installation. Shared appearances require versioned distribution. A new motion needs code. Check P6 on two clients. |
| A-08 | The first test host is an Apple Silicon Mac. Maven and launchers select Temurin 25.0.5.1+2 to avoid linking the app to Homebrew. | Windows and Linux require separate packaging and graphical tests. Run the [installation check](OPERATIONS.md#installation) before claiming support. |
| A-09 | Count wall time including downtime. Bind the server configuration to the save to avoid accidentally resetting offers. | Active time only or edits to existing sites would need a timer migration. Check P8 and restart. |
| A-10 | Reserve space in full messages for 128 sites and free drops combined and 256 owned pieces per profile. | These are transport limits. Larger worlds need different framing or paging. Check `snapshotBudget`. |
| A-11 | Use one trusted JSON catalog, equal part dimensions per map and a single level per server. | Irregular layouts need another format. Test both variants in P9. |
| A-12 | Bind the complete resolved level to the save. Fixed objects cannot be picked up. | Changes require a fresh directory or migration. Test restart and collision in P9. |
| A-13 | Offline JavaFX mode shares validation with the server. Marker clicks snap to cell centres, properties allow exact coordinates. | Live editing would need a separate migration policy. Check P10 with an independent file. |
| A-14 | Keep up to 60 edits in memory and require a valid complete world on save. | Partial drafts cannot survive exit. A separate draft format would need its own recovery checks. Try a blocked start in P10. |
| A-15 | Keep fixed part obstacles visible and solid. Expand collectibles into independent sites so repeated parts support refill. | Use level objects for hidden barriers or decoration. Sharing a refill timer would change the save contract. Check P11. |
| A-16 | Keep dimensions stable for an existing key. Apply the whole edit as one undo step. | A different size requires a new key and a matching layout. Test copying and cancellation in P11. |
| A-17 | Explicit database mode keeps JSON startup separate. Use direct JDBC during migrations and offline checks, and pooled connections in the live account service. | Keep schema history intact if changing migration tools. Check P12 and P62. |
| A-18 | Implementation choice. Case-sensitive names with 1–128 letters, digits or ._- and passwords of 12–256 characters avoid an extra identity provider. | Adjust validation and check existing logins before changing name comparison. See P13. |
| A-19 | Implementation choice. Two-second idle checks and reconnect delay keep one request in flight without a push channel. | Measure database reads before scaling. Push requires a new transport dispatcher. Check P19 when changing the timer. |
| A-20 | Implementation choice. Keep the latest 100 notices per local session. Start with the right column open to leave room for the map. | Change the limit or default visibility locally. A persistent history would require storage and deletion rules. Check P22. |
| A-21 | Implementation choice. Keep separate local demo and wizard layouts per OS user. Save on normal close. | A crash loses recent edits. The online game uses a layout per character UUID. Check P23. A reachable 96 × 24 strip on a single screen leaves space to grab the title bar. Use the full width for narrower tools. |
| A-22 | Implementation choice. Strip outer whitespace, normalise to NFC and accept 1–32 letters, digits, underscores or hyphens, starting with a letter. Case comparison uses root lowercase followed by uppercase. | A different equivalence rule needs a collision check and key migration. P25 tests mixed case and sharp S. |
| A-23 | Implementation choice. Use the existing meadow geometry and its Robin start at (17.5, 15) for the account world. Nearest means the closest valid half-metre navigation point. No other local profile data is used. | Keeps the saved coordinates reproducible. Another map needs its own key and migration. P28 checks all three return paths. |
| A-24 | Implementation choice. Account meadow offers refill after 60 seconds so the next player can obtain the same type. The original profiles retain their own definitions. | Stored with each stock. Adjust new sites in Possessions and migrate existing worlds deliberately. P29 checks both sides of the deadline. |
| A-25 | Implementation choice. A deletion confirmation expires after 60 seconds to limit stale dialogs. | A longer timeout requires adjusting the server and boundary test together. P30 tests expiry and cancellation. |
| A-26 | Presentation choice. Combine player centres less than 0.72 m from their representative on the account meadow. Restore the confirmed destination after two seconds without a reply. | Adjust in Field. Repeat P34. The grouping threshold never affects collision or reach. |
| A-27 | Implementation choice. Keep 128 most recently used chunks per reference instance. Two bytes per cell give a maximum of 256 KiB for the resident cell arrays alone. | Change the limit in Frontier.create and repeat P36, including eviction and re-entry. |
| A-28 | Implementation choice. Each account database has one primary level. Search at most 8,192 path candidates and at most 32 half-metre steps per axis around a blocked return point. | Use a separate database for a different primary level. Connected levels share the database under JADV-87. Review Navigation and repeat P37 before changing the budgets. |
| A-29 | Implementation choice. Buffer one 96 × 96 window aligned at 16 m intervals with a border for zoom and draw 8 × 8 batches. | Keep camera coverage, Patch and Frontier.window consistent. P38 covers edge, gap and zoom. |
| A-30 | The first 2 m guarantee identity in clear sight. Only the outer threshold has a 4% exit margin. A wall, forest cell, rock or pine gives total cover. Water remains transparent. | Recheck P40 when changing dimensions or threshold policy. |
| A-31 | Optical presets in mm and percent. Sword 1000/55, greatsword 1600/100, breastplate 780/100, legs 980/95, shield 1100/100, dragon 12000/125 and beacon 2000/570 at 160.5 / 15.5 in Grenzland. | Keep these distinct from collision radii. Check P41 on change. |
| A-32 | Only standalone ground pieces can change type. Moving an offer preserves its original refill site. Removing the offer leaves that site empty until explicitly refilled. A relocated dragon starts a patrol at the new centre. | Recheck P47 before changing these policies. |
| A-33 | A remote edit covers up to 256 distinct cells with 60 undo steps. Positions are local to the selected target. | Keep working memory and requests bounded. Review with P50. |
| A-34 | Up to 6400 immutable terrain versions per world, speed 10–200 percent, transmission 0 or 100 percent, height 0–10000 cm as metadata. Sample speed at the centre at the start of each step. | Check P54 before changing timing, limits or optics. |
| A-35 | Static PNG, 8–256 pixels on each side, up to 64 KiB, eight-bit RGB or RGBA without interlacing or extra chunks. Only uploader-created content with source and permission for gameplay, transfer and local storage. | Run P55 on change. |
| A-36 | To bound traffic, account worlds allow 10000 sites and loose pieces combined, at most 128 per 32 × 32 page. Count vacant sites as reserved. Keep A-10 for legacy full snapshots and the private inventory limit. | Larger densities would require paging the item stream in server and client. Check density, snapshotBudget and P59. |
| A-37 | Implementation choice. HikariCP with one idle connection as a target and six working connections maximum by default. Allow 2–32 and wait up to two seconds when full. | Keeps local resource use small and bounds contention. Tune the limit without migration, changing the wait requires rebuilding the server. Check P62. |
| A-38 | Implementation choice. Admit at most 128 sign-in attempts to the service, four in parallel. Allow up to five seconds to obtain a slot. | Bound password work independently of database capacity. Recheck latency and CPU usage on the target machine before changing these limits. |
| A-39 | Implementation choice. Reject empty explicit ports and values outside 1–65535 before opening the game socket. | An omitted port still selects the scheme default. Check the boundary with P64 before changing validation or diagnostics. |
| A-40 | Implementation choice. Store one immutable graph per edition with separate property rows. | This trades storage for consistent inheritance. A switch to per-node history would require migrating all references. Check both versions in P66. |
| A-41 | Implementation choice. Retain the old stock as a read-only import source. | This needs extra disk space. Dropping the source would require a verified backup and a new migration. Exercise rollback in P67. |
| A-42 | Implementation choice. Admit at most 32 concurrent inventory requests and retry failed checkpoints once per second. | This bounds waiting work and keeps only the latest positions and exploration. Repeat the P68 pressure tests after changing either the limit or the retry interval. See P68. |
| A-43 | Implementation choice. Retain the latest 256 submitted preconditions per connection. | This bounds memory. Older repeats should query by key. To change the limit check reconnect and character switches with P69. |
| A-44 | Implementation choice. Disable an assignment after three faults or one callback over 50 ms. Limit the world to 4096 queued timers. | Trusted code can delay the calling step. Separate process isolation would require a new contract. Test duration and fault handling with P70. |
| A-45 | Implementation choice. Bound a rule to 16 nesting levels and 256 visited nodes. On equal priority the first active attitude wins. | This preserves a deterministic answer. Raising either limit changes evaluation costs. Check the boundary with P71. |
| A-46 | Implementation choice. The stationary smith at (15.5, 15) accepts visitors within three metres. An introduction grants friendly grade II for this conversation service. | This demonstrates personal offers before trade. Check the 30 second timeout and thresholds with P72. |
| A-47 | Initial strength 10. Normal load is 10,000 g plus 2,000 g per point. Above capacity use 80% speed. Above 125% walk at 1 m/s. Above 150% stop. | Integer grams allow exact threshold tests. Preserve property if capacity drops. Check replacements with P73. |
| A-48 | Four bag positions, eight entries per bag. Quivers accept arrows. The light pack charges a quarter of the content mass, rounded up per entry. | The first containers exercise both filters and weight changes. Test any new kind against nested, foreign and filled bags with P74. |
| A-49 | The sample ring grants one strength point while in inventory, including an attached bag. Duplicate rings do not stack. | An independent passive source demonstrates live carrying limits without changing existing weapon definitions. Recheck changes with P75. |
| A-50 | Limit each target to 256 concurrent applications and 256 periodic actions per step. | Long active intervals retain pending pulses. Inactive periods never produce a burst of missed healing. Test budgets and clocks with P76. Reserve up to 512 periodic sources to drain two full cohorts without dropping pending pulses or occupying continuous bonus slots. |
| A-51 | Reference generation uses a physical rating of one to six times the base, innate strength starting at green, durability 100 and a smith-only extraction socket. | These initial balance values can change independently of the six stable identifiers. Check each release with P77. |
| A-52 | Personal storage starts at 80 places. Any piece carrying individual craft data requires the stronger loss confirmation. | This conservative threshold also protects enhanced common gear. Verify with P78. |
| A-53 | The first account toolbar uses F1 through F12 for equipment. The village smith provides storage access in conversation range. | This provides an accessible start before further actions, skills and merchants arrive. Check with P79. |
| A-54 | JADV_GROUP_SIZE allows two to six members. Six is the default. Invitation suppression lasts for this world visit. | The initial group size does not define later raid sizes. Check with P80. |
| A-55 | JADV_FOLLOW_DISTANCE defaults to two metres and allows one to ten. One rendezvous per group, three priorities for the meadow dragon. | Bounds keep the first controls usable. Verify with P81. |
| A-56 | Pending delivery holds 32 messages for up to ten seconds. The client keeps up to 100 lines for this visit. A character can mute 100 names for the current process. | These limits bound memory per visitor. Check with P82. |
| A-57 | The two initial maps share the crossing at 17.5 / 15 with a two metre radius. Travel is free. Default capacity is 1000 per map. | Paid journeys are tested separately before the first fare is enabled. Check with P83. |
| A-58 | Protect friendly NPCs initially. Keep settings local to one hero. Treat a shared sighting as information only. | Selecting a stale name must never be enough for a new action. See P84. |
| A-59 | Start with eight ticks of windup and sixteen of recovery for a sword. One interval is 36 ticks. Allow one replacement in the final six ticks. | At 20 Hz the gap remains independent of animation. See P85. The mace shares the sword timing as a starting balance choice. Adjust Actions.melee and P85 together if play tests call for a different pace. |
| A-60 | For human base attributes of ten, begin with 150 life, 120 mana and 120 stamina. The two outdoor maps are wilderness. | No automatic offline recovery in wilderness. See P86. |
| A-61 | Use basis points, a 75 percent passive cap, 50 percent offhand damage, 5 percent critical chance and a 150 percent critical multiplier. | One control draw prevents stacked reactions. See P87. |
| A-62 | Apply one strongest transfer. Earlier activation wins ties. Prioritise shields by priority, specialisation and expiry, then by insertion order. | Results must be reproducible when multiple effects compete. See P88. |
| A-63 | Five chain targets at most, eight metres per hop and 80 percent remaining power. One temporary spirit per caster. | Separate the decision at release from the animation. See P89. |
| A-64 | Protect the closed one-metre radius around the crossing at (17.5, 15). Disable player versus player combat by default. Allow five seconds of inactivity and five seconds of recovery. | Keep the same lock identity across overlapping links. See P90. |
| A-65 | Use 110 percent to switch to a melee attacker and 130 percent for another attacker. Limit pursuit to 60 metres from home. | The original placement prevents moving the pursuit boundary. See P91. |
| A-66 | Keep normal maps open. Optionally seal the frontier. Wait 300 steps after the last capable participant falls. | The rescue interval permits delayed victory and recovery. See P92. |
| A-67 | Poll attached tools at most five times per second with one outstanding request. Keep 64 personal results and 200 local observations. | Small histories limit work and replay after short gaps. See P93. |
| A-68 | Wait ten seconds for the local start, allow 60 seconds per offer, and round 5 % wear up per equipped durable piece. | One local point per current map keeps removal predictable. See P94. |
| A-69 | Admit circles in the half-open interval of twenty steps. The first eligible membership determines the bonus circle. | This preserves a solo claim without duplicating awards on regrouping. See P95. |
| A-70 | Use table 1 with cap 50, current level times 100 per level and 5000 per further ability point. | A separate bank keeps earned credit through later cap changes. See P96. |
| A-71 | Use millionths for the six grades. The standard table reserves 35 % empty, the boss table starts at green. | The resolution represents the agreed small bonuses exactly in the reference example. See P97. |
| A-72 | Use 101 copper and 100 base experience in the demonstration. Add one permanent ore claim independently of the equipment filter. | Remainders and guaranteed awards are observable in the shared encounter. See P98. |
| A-73 | Use five human classes in edition one and unlock paths from level ten with training. Keep existing gear when assigning a class later. | Existing characters need room for their gifts even with a full backpack. See P99. |
| A-74 | Use half protection for the ordinary wooden shield, full frontal protection in the perfect window and whole stamina costs. | A fixed shield makes partial payment observable. See P100. |
| A-75 | Use the caster's legal position as the first summon point. Use Control and a primary click to choose the next ground point. | The companion can overlap its owner. The server validates the chosen ground point independently. See P101. |
| A-76 | Permit combat recall in the sample boss encounter. Apply priest recovery terms separately from generic revival offers. | A locked encounter may prohibit recall explicitly. See P102. |
| A-77 | Give new rogues one poison dose alongside the starting arrows. Keep automatic quiver refill optional. | Players can try coating without buying material. See P103. |
| A-78 | Apply the strongest aura once per type. Treat switching off as immediate without clearing the five-second gate. | This preserves ordinary regeneration delays while crossing the boundary. See P104. |
| A-79 | Use three seeds per scenario and a fixed one-minute window. Leave unavailable level-one combinations out. | Paired comparison separates training from changes in equipment and strategy. See P105. |
| A-80 | Round per unit and multiply the checked result by quantity. Use only copper as the active currency. | Splitting a stack cannot improve a price. See P106. |
| A-81 | Keep one 30-second proposal per visitor. Give one free nontransferable bread per character and share arrows and swords across counters. | This exercises both limits without creating a source of unlimited income. See P107. |
| A-82 | Only the sale may split a stack between finite stock and a private claim. Redeem the private remainder as a whole. Remove expired rows on the next market access. | The claim ends exactly at the deadline even between cleanups. See P108. |
| A-83 | Reserve the whole selected instance, including any unoffered remainder, until confirmation, edit or cancellation. | This prevents stack changes during confirmation. See P109. |
| A-84 | Start the meadow course at ten per skill. Supply four tools and one sword manual once. Use one shared unit per site every ten seconds. | A small shared supply makes concurrent access observable. See P110. |
| A-85 | Require explicit approval for each of up to 100 units. Use two ore, one wood and one hammer point for a white sword, plus a crystal for green at skill 25. | Separate approvals limit loss on interruptions. See P111. |
| A-86 | Use two characters and two independent counters. Simulate a single point of wear between storage and repair. | Independent approvals for the same original expose duplicate sales. See P112. |
| A-87 | Use five contributions from −2 to +2 with breaks after −500, −100, 99 and 499. Apply one extra grade for membership. The village smith offers mana at +2 and five percent off at +3. | The smith rate is specific to the village. General price examples retain their own factors. See P113. |
| A-88 | Allow one open run for a story per character. Each repeat gets a new identity. Resolve permanent completion from any successful run. | Permanent proof survives subsequent abandonment and publication. See P114. |
| A-89 | Use three metres and thirty seconds for conversation. Confirm the selected outcome in a second step. | Personal choices may have lasting consequences. See P115. |
| A-90 | Share a mill clue within thirty metres among connected living group members in the same instance. Require an effective contribution for victory. | An awarded objective must survive later group changes. See P116. |
| A-91 | Use midnight UTC for three fresh acorns. Deliver the farmer letter and guaranteed item rewards through permanent personal collection. | Receipt arrival can lag behind a confirmed delivery. See P117. |
| A-92 | Protect the village smith. Charge 100 reputation once for an identified offence. Allow payment of 50 copper or one qualifying daily completion through the neutral farmer. | A neutral contact keeps the remedy available when trade is blocked. See P118. |
| A-93 | Keep the journal, tracked objectives and factions in independent docks. Refresh explicitly. Show UTC deadlines and origin restrictions only to the owner. | Approved hints can be shown without tracking hidden actors. See P119. |
| A-94 | Use a one-second minimum per turn and a three-minute timeout. Teach three independent paths per class. Equipment changes require a separate request. | Training must be possible with starting equipment. See P120. |
| A-95 | Start with one named property per entry, up to 100 entries and an approved smith behaviour with an optional range of one to ten metres. | A bounded contract keeps arbitrary application code outside the editor. See P121. |
| A-96 | Begin with the branching farmer quest, one special offer, a recipe cost check and one weapon series per class. Enter six chances in millionths from grey through gold. | An entire family covers each permitted quality without duplicating templates. See P122. |
| A-97 | Use three synthetic visitors, supplied UTC milliseconds and a fixed seed. Limit input to 96000 bytes. Accept built-in references only. | Controlled input permits repetition without economic side effects. See P123. |
| A-98 | Keep approved revisions and bound runs. Pin boss loot when a level loads. Require separate actions for terrain and positions. | Live actions require fresh collision checks. See P124. |
| A-99 | Award 100 experience per completed village story and 25 times level per daily task. Use the village healer outside combat. | Daily progression remains possible above the local enemy level. See P125. |
| A-100 | Retain diagnostic codes for 14 days and structured access records for 90 by default. Keep replay protection separate. | Cleanup must not renew an entitlement. See P126. |
| A-101 | Fail startup on inconsistent active definitions. Do not retain open transactions or unconfirmed attempts across a restart. | A private run must keep its agreed reward. See P127. |
| A-102 | Use 5 seconds to warm up after admission, 15 seconds per sample and a 2 GiB server heap. Measure the foreground client separately. | Distinguish time spent on a step from elapsed time between steps. See P128. Use a monotonic 50 ms grid. Skip missed slots so a late reply does not trigger a catch-up burst. |
| A-103 | Use separate, disposable accounts and copies per scenario. The reference platform is macOS arm64 with a single display. | The local rehearsal establishes functional evidence for that environment. See P129. |

The package split is another provisional choice. Shared client, server and protocol classes use `org.jadv`. The specific world uses `de.jadventure.world`. Neither domain name configures a network endpoint. Before extracting an engine, move the meadow-specific catalog out of the shared module and review hard-coded IDs in the renderer. See [project map](DEVELOPMENT.md#project-map).

## Open decisions

Before exposing the server, decide who owns an account and who may resume it. Before distributing zones, choose ownership recovery and failure semantics. Before loading wizard code, specify the isolation boundary and resource budgets. No automatic authorisation follows from the [architecture proposal](ARCHITECTURE.md#future-scope).

---

[Guide index](README.md) · [![UK](images/uk.png) English](ASSUMPTIONS.md) · [![DE](images/de.png) Deutsch](ASSUMPTIONS_de.md)
