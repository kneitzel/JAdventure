[![UK](images/uk.png) English](SPECIFICATION.md) · [![DE](images/de.png) Deutsch](SPECIFICATION_de.md) · [Guide index](README.md)

# JAdventure · Local game specification

Version `0.1-SNAPSHOT`. Robin and Mira enter the same meadow. If Robin reaches the shield first, it disappears from the ground in both views. Mira can see Robin carry it only once Robin equips it. Use the [glossary](../GLOSSARY.md), [assumptions](ASSUMPTIONS.md) and [acceptance steps](ACCEPTANCE.md) with these rules.

**Scope.** The private account world uses the account access and workspace rules below. A game login controls one character. Local profile limits, collision between players, legacy wire messages and the JSON save format apply to the separate meadow launchers. Both modes use the same item types, models and equipment slots.

## Contents

1. [Architecture decisions](#architecture-decisions)
2. [Functional specification](#functional-specification)
3. [Session and travel](#session-and-travel)
4. [Gestures and dragon](#gestures-and-dragon)
5. [Equipment transitions](#equipment-transitions)
6. [Visual contract and limits](#visual-contract-and-limits)

## Architecture decisions

| Decision | Reason | Consequence |
| --- | --- | --- |
| Direct WebSockets | Two sessions in one process need no relay. | The hub invokes the zone directly. See [flow and boundaries](ARCHITECTURE.md). |
| macOS graphics | OpenJFX supplies compiled Metal shaders for the JavaFX client. | Package the original library unchanged. Build and verification require no Metal compiler. Check the [packaged bytes](RIGHTS.md#private-package-verification) against the reviewed graphics JAR. |
| Server controls 2D movement | Collision depends on footprints. | Camera, 3D joints, lighting and fire remain local. |
| Single shared save | Pickup changes two locations at once. | One exclusive writer atomically replaces the whole state. |
| Separate terrain, level and instance | Reuse a layout across scenarios and playthroughs. | Persist the resolved level in each run. Only visible scenery crosses the network. |
| Local editor mode | Reuse the authoring format and server validation. | Authors edit a world file offline. The server reads it on its next start. |
| Local part coordinates | Reusing a path must preserve its scenery and produce separate items. | Expand sites by slot when building the map. One level instance owns its items and timers. |
| Shared account service | Web and game clients must see the same policies and revocations. | Separate ports and credentials, one process, one JDBC authority. The local meadow runs independently. |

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

### Account access

The first operator starts a dedicated database and replaces the temporary administrator password. Players can then create accounts in JavaFX or the browser and sign in from either. An administrator can close registration and end access from the web panel. Players select a character to enter the account world. The server validates the property catalog before accepting connections. To play Robin and Mira, start the meadow separately. No meadow profile is imported.

| ID | Starting condition and action | Observable result |
| --- | --- | --- |
| JADV-37 | Use JavaFX or the browser to register, sign in, change your password and sign out. JavaFX remembers server addresses only. | Persistent UUID, unique login and salted verifier. |
| JADV-38 | Start with no accounts. | Exactly one active admin without wizard access. Initial password shown once at the terminal, change required before use. Protect the last active administrator. |
| JADV-39 | An authorised caller sets active, admin or wizard status. | Only web administrators manage users, sessions, resets and registration. Flags are independent. Disabled accounts cannot sign in. Bind form tokens to the signed-in browser session and reject foreign origins. |
| JADV-40 | Two game connections compete or one disconnects. | Confirmed takeover revokes the old session. Stop immediately on loss, allow 30 seconds to resume and release immediately on logout. Web sessions are independent. The client offers takeover and tries to resume after a network interruption without replaying password changes. |
| JADV-41 | An operator starts H2 or PostgreSQL on a dedicated empty database and restarts. | Account and world schemas apply each migration once. Existing account data and JSON files survive. Invalid settings, unknown versions and connection failure stop startup without fallback. |
| JADV-42 | A game client opens the account WebSocket. | Negotiate the binary Protobuf version before account access. Enforce ordering and unique requests. Validate takeover and resume. Access the catalogue, own roster, creation and selection only after mandatory password replacement. Selection survives takeover and resume. |
| JADV-43 | A database operation writes multiple rows and fails before commit. | The entire transaction rolls back. Committed changes survive restart. The account service leaves local profiles and meadow saves untouched. Character creation commits before acknowledgement. Commit pickup, equipment and refill deadlines together before acknowledgement. Commit direct wizard actions and their audit records immediately. Save active positions and changes to personal exploration together every ten seconds and on departure. |
| JADV-46 | An eligible player creates or reads a character. | The account limit defaults to five and can range from one to 25. Names are unique across the world ignoring case. UUID, owner, name and race are fixed. Only the owner can select a character. Preview the playable race in 3D before creation. Owner confirmation outside play deletes the character, position and possessions atomically, releases the name and preserves refill deadlines. |
| JADV-47 | Read the server race catalogue. | Only Mensch is playable. Height 180 cm, radius 43 cm, vision 100, visibility 100 percent, model human. Reject unavailable races. |
| JADV-48 | A player enters or an administrator reviews an account. | Only administrators can associate another account with its list of characters. The panel shows names and races or an empty state. It grants no game control. New characters share a start without blocking each other. Return to the last valid position, otherwise the nearest free point, finally the start. Each piece has exactly one location or owner. Other players see equipped pieces only. |
| JADV-49 | An NPC moves or changes blocking in the account world. | Each NPC independently blocks players and NPCs. Players can overlap. A grounded dragon blocks both groups, a flying one neither. Wait before enabling a blocked overlap. Never displace an actor. Terrain remains binding. Refill deadlines use real time even when nobody plays. |
| JADV-50 | Select overlapping targets. | Keep the local character highlighted. Group overlapping actors without moving them. Offer a choice on multiple hits and retain all visible names in the surroundings panel. Remove obsolete choices. |
| JADV-51 | Synchronise the game view. | Simulate at 20 Hz and poll movement at most 20 times per second. After entry send changes relative to the last confirmed state. Recover gaps with a fresh recipient view. Omit unchanged inventories and terrain. Mark clicks immediately and interpolate only confirmed movement, aiming at 60 fps. |
| JADV-52 | Load large terrain. | The reference world spans 4,096 × 4,096 one-metre cells. Use continuous coordinates, load 32 × 32 chunks on demand independently of reusable parts and index positions spatially. Preserve the small meadow format. |
| JADV-53 | Inspect terrain independently of travel. | Follow the local character by default, allow free camera movement and recentring, and support zoom from 50 to 150 percent. Camera operations never move an actor or change its destination. |
| JADV-54 | Explore the reference terrain. | Include a village with houses and a tavern, forest, river, bridge, cave, ruin, dragon territory and hidden paths. Bound local and long-distance planning. Reconsider a blocked route or stop with feedback. |
| JADV-55 | Determine visibility on the server. | At vision 100, check terrain within 30 m in every direction and use a 2 m near range. Compute individual reach from strength, size and visibility. Objects can be visible beyond explored terrain without revealing it. |
| JADV-56 | Determine what can be recognised. | Check the complete sight line independently of walkability. Full cover takes effect immediately. Show outline, appearance and identity with visible equipment at 100, 75 and 40 percent of reach. Allow a small exit margin. Refresh regular perception at 10 Hz and critical changes within the same simulation step. |
| JADV-57 | Remember explored terrain per character and instance. | Send no detail for unknown terrain. Keep the last observed fixed terrain and eligible fixtures across sessions and devices. Show memory in grey, current vision clearly and the unknown in darkness. Exclude current door states, loose items, actors and refill sites. Never share discoveries implicitly. |
| JADV-58 | Explore with personal knowledge. | A dockable map shows the character and the terrain they know. Explore unknown destinations in steps. Plan long journeys from known information and reconsider or stop upon discovering a change. Never disclose hidden barriers through previews or messages. |
| JADV-59 | Inspect an instance as a wizard. | Require the active wizard flag for each privileged request. Keep the playing character in the ordinary world. Use a separate window, layout and camera with overview, arbitrary positions, all actors, ground items, hidden objects, technical IDs and remaining refill times. Support on-demand and full loading. Clear special data on exit or loss of access. Never copy it to normal exploration. |
| JADV-60 | Intervene as an active wizard. | Validate teleporting a player, moving an NPC, creating, editing, relocating and removing a ground piece and refilling a site. Never modify possessions. Persist time, acting account and change atomically with the effect before acknowledgement. |
| JADV-61 | Edit a local file or an online target. | Share editor controls and validation. Separate part, map, future level and running instance. Show uses, capture the base revision, preview, undo, redo, discard and validate before explicit application. Merge disjoint edits and flag conflicts. |
| JADV-62 | Apply or restore a revision. | Recheck every changed field under the simulation lock. Reject intersecting players and invalid NPC, item or respawn positions. Commit the entire change with version, author, time, description and comparison. Restore through the same checks. Reveal changes only within current visibility. |
| JADV-63 | Define terrain and paint selected uses. | Bind ID, name, description, RGB, optional approved texture, walkability, speed, visibility and height to an immutable version. Preview before applying. Preserve older placements and observations. No partial opacity or height effects. |
| JADV-64 | Use a new terrain image. | Require origin and usage permission. Validate PNG format, dimensions, size and decoding. Bind the exact bytes to a persistent version. Deliver only permitted content when needed and verify the local cache before reuse. |
| JADV-65 | Operate the multiplayer server. | Target 100 active players. Exercise 1000 NPCs, 10000 items and parallel wizards on the large map. Show player, connection, load, region, instance and database metrics to administrators. Allow a controlled stop that bars new entries and saves state. |
| JADV-66 | Recover after a stop or fault. | Verify ownership, exploration checkpoints and absolute refill deadlines after forced exit, controlled stop and isolated restore on both database profiles. Exercise disconnects, malformed messages and permission withdrawal without disrupting other players. |
| JADV-67 | Serve concurrent database requests. | Pool JDBC connections for H2 and PostgreSQL while the account service runs. Bound borrowing and wait time, isolate commits and rollbacks, keep H2 open between requests and release the pool after the final save or on failed startup. |
| JADV-68 | Sign in concurrently in the browser or game. | Check passwords in bounded parallel work outside the session lock and without holding a JDBC connection. Before granting access revalidate the credential, account state, server state and exclusive game control. |
| JADV-69 | Sign in with a mistyped or unreachable server address. | Distinguish invalid addresses from failed connections and rejected credentials. Return to the form without changing the remembered server on failure. |
| JADV-70 | Publish property definitions on the account server. | Bind each instance to one immutable edition including ancestors and packages. Resolve typed values by stable key. Distinguish an override from suppression and reset. Reject conflicts, cycles and invalid values before activation. Restart preserves bindings. Count cached ancestors towards the limit of 64 levels. |
| JADV-71 | Upgrade an account inventory and restart. | Preserve individual UUID, owner, position, equipment, version binding and revision. Import once, commit transfers and deadlines before acknowledgement and refuse inconsistent data. Never erase an old stock on failure. |
| JADV-72 | Submit a character inventory action and retry after losing the reply. | Commit the result, item UUID, parameters, revision and time with the transfer. Return the original receipt on replay. Reject conflicting reuse, stale writes and excess work. Reconcile uncertain outcomes before continuing. Serialize outstanding item requests and report a full client queue. |
| JADV-73 | Recover a missing inventory update on the account connection. | Negotiate the protocol before entry. Keep optional extensions compatible, validate the private revision, fetch a filtered full view on a gap and retrieve a bounded private receipt without repeating the action. Reject stale sessions. A receipt lookup must survive a forced full refresh without resending the command. |
| JADV-74 | Bind trusted server behavior to NPCs in an account world. | Resolve approved Java classes by exact name and version. Validate parameters, isolate each assignment and dispatch only subscribed events. A timer targets its owner. Reject conflicts and bound causal chains. Publish success only after commit. |
| JADV-75 | Evaluate conditional actions separately for each visitor. | Use seven directed relationship grades and pure, bounded conditions with PASSED, FAILED and ERROR. A negated error remains an error. Reuse fixed draws in preview and execution. Only reveal permitted explanations and check again before acting. |
| JADV-76 | Speak to the village smith in the account meadow. | Offer personal actions in sight and reach. Recheck the active character, range, relationship and NPC instance on execution. Confirm only after the personal change commits. Preserve progress across replacement and restart. |
| JADV-77 | Count stacks as entries and weigh all carried units in grams. | Allow 40 ordinary slots and 256 total entries. Fill equal stacks first. Preserve the source remainder and the merge target. Check the complete result before committing. Slow movement above capacity, disable sprint above 125% and block normal movement or further loading above 150%. Keep existing possessions on strength loss. |
| JADV-78 | Fit four independent bags, special containers and equipment sets atomically. | Only attached bags accept contents. Reject cycles, mismatched contents, removal while filled, missing pieces and circular bonuses. Resolve whole slot combinations before moving anything. Save named sets by character and exact instance. |
| JADV-79 | Derive effective properties from attributable sources for characters and NPCs. | Apply development, additions, pooled basis points, factors, priority overrides, bounds and final rounding in that order. Recompute affected dependents. Reject cycles and overflow. Protect hidden sources. Preserve absolute resources in combat and their share outside it. |
| JADV-80 | Advance timed effects and dependent auras on the server. | Schedule from the first whole interval through an inclusive final tick. Preserve the next deadline on refresh. Bound catch-up. Separate clocks, source dependence, suppression, immunity, death and zone changes. Revoke sight even at rest. On catch-up, resume weaker pulses after the last suppressing tick. Deliver expiry on restoration. |
| JADV-81 | Keep six ordered item qualities separate from later enhancements. | Generate only allowed class and tier variants. Preserve identity, binding, sockets, charges, expiration and durability. At zero durability disable benefits until repaired. Enchanting a common sword leaves it common. |
| JADV-82 | Keep voluntary drops, personal storage and destruction consistent. | Preserve one identity at one place. Protect the drop for 30 seconds, then allow public pickup and expire after 15 real minutes. Reject occupied terrain edits. Allow 80 personal bank entries outside combat at a verified contact. Exclude stored pieces from carrying effects and mass. Require confirmation and respect locks. |
| JADV-83 | Dock individual bags, inventory, effects, attributes and shortcuts. Show grade as colour and name, mass, remaining time and released sources. | Mouse and keyboard move pieces. Recover the layout, explain failed moves and lost links. Only the authenticated character receives the permitted details. |
| JADV-84 | Keep adventure groups in memory with six slots by default. Validate requests, invitations, membership and authority at acceptance. | One winner for the last slot. After 30 seconds disconnected retain the slot for five further minutes. Explicit exit ends membership. Transfer leadership by seniority. Preserve combat locks independently. Restart clears groups. |
| JADV-85 | Follow a connected group member only while their current position is permitted. Project terrain, observations, pins and enemy symbols per recipient. | Loss of access cancels movement. Shared vision is transient unless a mapping effect permits learning. A marker reveals no terrain. An enemy symbol survives temporary loss of visibility only on that instance. |
| JADV-86 | Provide independent group and chat docks. Send group and system messages, speech up to 20 metres with permitted perception and direct messages by full name. | No history after reconnection. Respect ignoring, input focus, five messages per ten seconds and 500 characters. Content logging is off unless explicitly configured and disclosed. |
| JADV-87 | One active instance per local level, with explicit journeys, verified access and safe arrival. Persist one side and at most one debit per request, including a durable receipt. | Reject locked, busy or inaccessible destinations. Rebuild idle levels after 60 seconds. Keep group membership, personal exploration and confirmed inventory independent. Require a travel receipt for a secondary saved level. Recover unknown or unconfirmed locations at the deployment spawn. |
| JADV-88 | Provide visible target and focus selection, safe actions and a separate layout per character. | Keyboard and pointer resolve overlaps. Text entry and focus loss release held commands. Hidden targets clear immediately. Protect friendly NPCs and restore the correct windows after login. |
| JADV-89 | Resolve combat phases at 20 Hz after motion, facing the selected body, checking distance, vertical separation and line of effect again. | Spend one stamina per four full sprint steps. Admit one replaceable follow-up. Stop on lost sight. Keep the weapon interval across swaps. Local gestures remain available. |
| JADV-90 | Use a distinct source and rank for every active or passive ability. Reserve combined costs before release. | Reject stale or duplicate requests without partial costs. Restore earned ranks and real-time deadlines, retain fractional regeneration and enforce life costs. Show personal ranks and resources. Check deadlines and available reserves before payment. Limit regeneration factors to 0–100000 basis points. |
| JADV-91 | Calculate one reaction and critical result per attack and target. Apply typed modifiers before redirect or absorption. | Cap passive defence at 75 percent, halve secondary weapon damage and check immunity, block, armour, resistance and overflow in order. |
| JADV-92 | Settle damage and healing once per step. Attribute only actual health loss and effective healing. | Redirect after mitigation, spend eligible shields once and bound reflection and drain. Resolve simultaneous deaths and separate overhealing. |
| JADV-93 | Resolve each spell at release against its original approved targets. Charge each channel pulse separately. | Recheck every recipient and each hop. Interrupt before payment when moving, silenced or short of mana. Summons credit their owner. Visual impact never changes the result. |
| JADV-94 | Keep individual combat links and a single recovery window across simultaneous fights. Recheck both endpoints for every harmful effect. | Prevent prohibited travel, hostile area effects on new allies and premature seat release. Delay weapon and stance changes without granting another attack. |
| JADV-95 | Keep threat only during an active NPC fight. Select perceived reachable targets and alert neighbours without disclosing unseen positions. | Share effective healing threat. Apply 110 and 130 percent switches. Keep full duration on renewed provocation and stop pursuit at a fixed boundary. |
| JADV-96 | Start one attempt at the first valid released attack. Apply participant rules and optional admission locks. | Retain active attempts across reconnection. Cross each mandatory phase once. Check victory before reset. Never infer victory from a restart. |
| JADV-97 | Display authorised combat phases, resources, threat and events in the account client. Keep local gestures available. | Two clients see only their own approved details. Clear hidden targets, bound the filterable history and never resolve an attack through animation. |
| JADV-98 | Resolve death once after simultaneous healing. Keep the nonblocking body until a valid offer or permitted return. Preserve personal participation. | One offer wins. Combat locks exclude external return. Restore a removed dead hero at the valid local return point on login. |
| JADV-99 | Track effective contributions per attempt. Admit additional circles through step 19 after the first hostile contribution. Only JADV_OPEN_DRAGON_LOOT=true permits later hostile circles for the dragon. Require an effective contribution and overlapping membership for group rights. | Keep earned rights through death, removal and disconnection. Exclude spectators, voluntary flight and duplicate membership. Start a fresh ledger on reset. |
| JADV-100 | Award experience once per hero and cause, applying a single group share across all eligible participants before personal factors. | Carry excess across levels, grant three automatic and two free increases per level, retain unspent ability points at cap and across cap changes. |
| JADV-101 | Roll a quality once per source and hero, then a weighted class-compatible variant. Limit voluntary bonuses to the first entitled circle. | Preserve zero probabilities and empty mass. Reject incomplete tables. Never publish another character’s filter or reroll rejected tiers. |
| JADV-102 | Commit victory, copper, experience, generated items and personal claims before notices. | Exact remainder distribution, private filtering, seven-day ordinary collection, permanent mandatory items and repeatable recovery without duplication. |
| JADV-103 | Select one permanent human class at creation or once for an existing hero. Apply the class template and starting items atomically. | Each human starts with sixty attribute points. Class choice never changes account permissions. Preview and switch learned paths out of combat only. |
| JADV-104 | Bind warrior actions to the trained path, weapon, approved target and live balances. | Cap incoming rage at 25 per second. Prorate block by paid stamina. Stance changes never renew perfect defence or stack redirection. |
| JADV-105 | Make fire, frost and arcane actions available only to eligible mages. Bind ranks, deadlines and one elemental spirit to their owner. | Recheck the original target and route. Seventeen basic fireballs leave two mana out of 172. A school lock remains local to the school. A spirit earns no independent loot. |
| JADV-106 | Tie priest actions to a legal recipient and credit only effective healing and spent wards. | Six renewal pulses give 48 at starting wisdom. Charge each valid recall offer separately but spend the shared encounter allowance only on confirmed acceptance. |
| JADV-107 | Keep rogue energy and combination points on the actor. Resolve stealth for each observer. | Clear points after combat, death or departure. Charge each released projectile exactly once even on defence. No back attack from the same position or information about unseen observers. |
| JADV-108 | Combine physical and holy parts under one defence. Share one active aura with living party members within 15 metres and line of effect. | Apply only one redirection before absorption. Start with 32 healing. Sacrifice pays 15 percent of maximum health and must leave at least one hit point. |
| JADV-109 | Compare all five classes using matched opponents, equipment, levels and random streams. | Report duration, survival, protection, consumption and damage with dispersion. Flag repeated deviations over ten percent. Test access must never unlock live training. |
| JADV-110 | Use checked nonnegative long balances in minor currency units. Choose the highest priority eligible category, rejecting ties with incompatible prices and honouring exclusions. | Preserve explicit free and unavailable items. Round each positive unit in favour of the merchant. Reject profitable cycles on the same stock. Clamp rounded units before conversion. Check the total for overflow. |
| JADV-111 | Preview a private cart and revalidate the visitor, conditions, prices, capacity, materials and stock on confirmation. | One transaction and receipt per confirmed request. Competing buyers cannot both receive the last unit. Apply timed replenishment lazily and preserve personal limits. |
| JADV-112 | Keep a sold individual piece and exact consideration for the selling character at the original merchant for 60 real minutes. | Refill identical finite standard stock first. Never allocate a unit twice. Refuse another character or expired right. Preserve the original identity through restart. |
| JADV-113 | Allow a private direct exchange only by mutual approval of the same revision between two nearby visible living characters outside combat. | Reserve offered pieces, invalidate approvals on edits, release on exit or inactivity and commit both final inventories and balances exactly once. |
| JADV-114 | Keep learned occupations, recipe identities and tenths on the character. Check station, access and tool during preparation and release. | Commit the last shared deposit unit once with yield and tool wear. Duplicate learning and failed actions consume nothing. Respect recipe caps on restart. |
| JADV-115 | Prepare one unit at a time for two seconds near a forge. Confirm exact materials, output variant, bindings and wear before each operation. | Stop without loss on interruption. Replaying a unit never duplicates output or practice. Preserve white quality on enchantment and reject unbounded profit cycles. A premature finish preserves the order. Release reservations after commit. |
| JADV-116 | Trace the same crafted sword through trade, storage, sale, repurchase and salvage. | Verify quantities, binding, wear and balances after each transition and restart. Revised terms invalidate earlier approvals and only one competing sale can succeed. |
| JADV-117 | Keep rank separate from reputation. Resolve directed attitudes for each visitor using explicit priorities, reputation, membership and personal conditions. | Record each cause once. Clamp reputation at ±1000 and repeatable help to 60 positive points per UTC day. Recheck access and price before booking. |
| JADV-118 | Pin each accepted quest to an immutable definition. Allow one open run per character and quest. Keep independent task counts, branches and permanent proof. | Reject unreachable or cyclic definitions. Publication changes only future acceptances. Repeating or abandoning never erases earlier successes. |
| JADV-119 | Bind dialogue to character, visible speaker, version, current step and short-lived offer. Preview lasting consequences. | Revalidate proximity, life, combat, conditions and membership. Only the visitor can confirm a choice or exchange memberships atomically. |
| JADV-120 | Evaluate only matching active objectives in the original event snapshot. Keep personal proof across group changes. | Shared clues use connected participants within 30 metres in the same instance. Late effective contributors can meet a victory goal without gaining loot. Retries never count towards a later phase. |
| JADV-121 | Bind mandatory pieces and partial deliveries to their run. Use the actual delivery instant with an exclusive deadline. | Preserve timely progress across midnight. Book exactly one reward choice even on retry and keep required pieces available independently of loot preferences. |
| JADV-122 | Record one personal incident per verified offence, protected target and encounter. Only identified effective acts count. | End a specific local warrant after fifteen minutes or confirmed restitution. Other incidents and permanent reputation loss remain. |
| JADV-123 | Offer personal quest history, pinned objectives, discovered factions, time limits and local remedies in dockable tools. | Return only the selected character’s approved hints, evidence and choices. Never send hidden locations, witnesses, another character’s answers or loot preference. |
| JADV-124 | Offer three independent solo training trials for each permanent class from level ten. Preserve learned paths, equipment choices, resources and shared cooldowns when switching outside combat. | Never require a technique taught by its own trial. Practice cannot award ordinary loot, experience, permanent training props or spend ability points. |
| JADV-125 | Provide a privileged catalogue draft within the separate editor. Resolve inherited typed fields, effects, references and approved Java behaviours with defaults. | Reject invalid values, unknown implementations and unauthorized or inactive sessions. Drafts never change live definitions automatically. |
| JADV-126 | Validate connected class, skill, encounter, loot, faction, quest, dialogue, trade and recipe definitions in the privileged editor. | Identify the failing field and dependency. Reject incomplete class or quality coverage, missing exits, cycles, impossible thresholds and unbounded profit. |
| JADV-127 | Compare and import versioned data-only drafts with approved provenance. Preview synthetic visitors using a controlled clock and random seed. | Repeating a preview reproduces dialogue, prices and loot without player data, executable code, external resources or live writes. |
| JADV-128 | Publish a validated set at its checked base revision in one transaction. Merge independent edits and require renewed review on conflict. | Rollback creates a new revision. Active quests retain their reward. Terrain and live positions require separate checks. |
| JADV-129 | Connect the meadow farmer, mill, trainer, workshop and dragon. Keep both choices personal in the shared level. | A confirmed forge and effective victory lead to a follow-up. Normal, open and sealed attempts remain independent. Mediation remains available after standing changes. |
| JADV-130 | Separate operational records, diagnostic retention and permanent economic receipts. Require an administrator and a stated purpose for access. | Operators preview the exact reversal, verify ownership and revision before confirmation and retain proof against duplicate payment. |
| JADV-131 | Restore the database and matching content into an isolated environment. Verify required versions before activation and confirm pending outcomes on restart. | Shut down after settlement or visible failure. Keep previously committed rights and restart timers without silent resets or duplicate items. |
| JADV-132 | Measure role-playing traffic with 10, 50 and 100 players, two editors, 1000 NPCs and 10000 pieces on the frontier. | Report simulation, network, storage, timer and visible frame distributions separately. Check pressure and receipt recovery. |
| JADV-133 | Exercise the full reference path in a fresh installation. Connect each feature to the product rules, tests and standalone handbooks. | Cover two clients, all five classes, administration, the editor, both databases and local demos. Record untested devices and platforms separately. |

A-28. At startup bind an empty account store to drachenwiese by default or grenzland on explicit selection. Older world data belongs to drachenwiese. Reject a mismatching binding before service. For a blocked return use the nearest valid local candidate, then the common start.

### Game workspace

Enter the local meadow to arrange your tools around the game. The map stays visible when you move a panel.

| ID | Starting condition and action | Observable result |
| --- | --- | --- |
| JADV-44 | Open the game, move a tool or leave the session. | The menu stays above a fixed game centre. NeitzelLib fx supports the left, right and bottom edges and floating windows. Leaving closes all game tools. Layout and visibility persist locally per window type. Unreachable windows must return to an available display. Reset restores the default layout. |
| JADV-45 | Show or hide a tool using the view menu. | Character, inventory, equipment, surroundings and events with system messages are independent tools. Empty areas indicate missing data. Closing a tool preserves game data. |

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

JADV-65 and A-36. Account worlds send only the personal projection. Allow 10000 combined offers and loose pieces, reserving at most 128 per 32 × 32 page including vacancies. Keep the 256-piece ownership limit.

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
