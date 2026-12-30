[English](ASSUMPTIONS.md) · [Deutsch](ASSUMPTIONS_de.md) · [Guide index](README.md)

# Assumptions

## Implementation choices

**A-168.** Use a local listener on `127.0.0.1:8790`.
Java generation uses the schema from `protocol`.
[P212](ACCEPTANCE.md#p212-check-the-server-and-contract)

**A-171.** The file store uses a writable directory. Player names are unique after locale-independent lowercasing and fit the address syntax. A different name yields a different address. The previous file remains available at its original address.
[P215](ACCEPTANCE.md#p215-check-the-player-json-round-trip)

**A-172 · Implementation choice.** The server uses one object manager.
For local file storage, a single lock protects restoration and directory
changes. This keeps lookup, publication and unload consistent even when a
load discovers another ID. Independent cache misses wait for each other.
Per-address coordination can replace the lock without changing the ID
interface when independent loads need to run in parallel.
[P218](ACCEPTANCE.md#p218-check-managed-object-references)

**A-173 · Implementation choice.** The exercise map is a bundled
attribute snapshot. The store uses it when no file exists for its map ID.
This keeps the first test free of an editor or content import workflow.
A configured file supplies the current definition after startup.
[P219](ACCEPTANCE.md#p219-check-area-state-after-a-map-change)

**A-174 · Implementation choice.** World services have no work to perform
at listener startup. CDI creates them when a consumer needs them. A future
startup task can inject the service it needs. P220 checks that the listener
starts independently and the dependency graph resolves.
[P220](ACCEPTANCE.md#p220-check-constructor-injection)

**A-175 · Implementation choice.** The example orc soldier starts at
30 health. The example uses that value to make independent state visible
in the test. An instance owns its spawned NPCs and saves their current
state together with its own snapshot. An offline template edit sets
the initial values for later spawns.
[P221](ACCEPTANCE.md#p221-check-npc-templates-and-instance-isolation)

**A-176 · Implementation choice.** The example guard starts at cell
`(4, 2)` next to the north gate. This keeps the guard and passage distinct
for the test. Edit the map definition while the server is stopped to choose
a different valid starting cell. Existing instances keep their saved cell.
[P222](ACCEPTANCE.md#p222-check-npc-placements)

**A-177 · Implementation choice.** The entry `start` still uses the
existing starting cell. Re-entry starts a new visit. If a saved location
cannot be used, the caller chooses a named entry after receiving the
error. P223 checks the default entry and restoration, and P225 checks
additional named entries.
[P223](ACCEPTANCE.md#p223-check-player-entry-and-restoration) · [P225](ACCEPTANCE.md#p225-check-terrain-and-area-isolation)

**A-178 · Implementation choice.** Associate the first behavior with the
orc soldier template. The gate watch counts server-supplied observations
of an open gate up to the configured threshold. The example uses two
observations to make separate state visible in each instance. Change the
threshold in the template to check new NPCs or register an implementation
with the same parameter and state contract to change the response of both
new and existing guards. P234 checks each path.
[P234](ACCEPTANCE.md#p234-check-registered-npc-behavior)

**A-180 · Implementation choice.** For small grids the service chooses
the shortest sequence of neighboring cells in the order `+x`, `+y`,
`-x`, `-y`. Walking uses 500 milliseconds per step and running uses
250. The caller supplies monotonic time. Late calls do not catch up on
missed steps. This makes step order and progress testable without a
background tick. If a change blocks the next cell, the caller can
request a new route. A future terrain search or server tick can replace
cell selection and timing by changing the runtime service and tests.
P224 checks route choice, timing and obstacles.
A budget of 16,384 visited cells bounds the work under the world locks.
The caller receives `SEARCH_LIMIT` and can try a nearer target.
[P224](ACCEPTANCE.md#p224-check-server-side-movement)

**A-179 · Implementation choice.** The preview uses the existing
procedural miniature with a local synthetic frame. This makes the
generated contract, rendering and camera input repeatable without a
local account or world store. A server-backed view can feed confirmed
positions through a client adapter. The preview fixture remains usable
for desktop checks when the live adapter is introduced.
[P229](ACCEPTANCE.md#p229-check-the-v1-desktop-preview)

**A-181 · Implementation choice.** Authors can express walkable and
blocked terrain with rows of cells. Explicit terrain holds available
chunks and grants no cells for missing chunks. Existing maps retain
their implicit floor when the terrain attribute is absent. This keeps
old definitions usable and lets the server read terrain without
waiting for I/O. A future on-demand load would need changes to the
lookup and storage path while keeping missing terrain closed. The protection check uses a straight segment between cell centers
and treats a touch of the rectangle boundary as blocked. A future
projectile system can check further geometry along that path. P225 checks both boundaries and independent progress
in two areas.
[P225](ACCEPTANCE.md#p225-check-terrain-and-area-isolation)

**A-182 · Implementation choice.** A server caller supplies UTC time and
explicitly checks due find sites. This makes pauses and restarts testable
without a scheduler. Removing a piece reserves the replacement UUID so
replaying the same waiting snapshot yields the same piece identity.
A scheduler can later call the same service with the server clock.
[P226](ACCEPTANCE.md#p226-check-ground-pieces-and-refill)

**A-184 · Implementation choice.** World folders declare definitions and
media in `World.json`. A UUID stays with each definition while the
typed server address can change. One same-kind parent supplies template
defaults. Full-package transfer keeps that parent and all other declared
dependencies. Conflicting imports fail before a separate destination
can appear. Data and media evidence are checked locally. A rights decision
still governs reuse and delivery.
[P246](ACCEPTANCE.md#p246-check-the-offline-world-folder)

**A-183 · Implementation choice.** The possession service uses one file
holding complete affected snapshots for one local server process. The
store writes and forces a temporary file before atomically replacing
the committed image. Receipts, players and ground can thus be read
together after a process restart. A future adapter must preserve the
version check and atomic boundary. Pickup reaches across one cell edge.
New pieces use 40 carried slots and a 25,000 gram limit including
equipment. Personal storage holds 80 slots outside the carried weight.
Generic legacy entries occupy regular slots and contribute zero grams
because their snapshots have no mass field.
Storage uses the current visit. Dropped pieces are immediately available
for pickup. Later rules for bags, storage contacts and protection delays
can use this booking path. P227 checks the atomic storage path and fixed
limits.
[P227](ACCEPTANCE.md#p227-check-possession-booking)

**A-186 · Implementation choice.** The Find Meadow uses the fixed
local profiles Robin and Mira with a dedicated snapshot directory.
Its dedicated route uses the generated v3 messages with a narrow
own session contract. Both players see the whole meadow.
Accounts, passwords, general sight rules and ongoing replenishment
are outside this flow. Other server callers can use the regular
refill API.
[P230](ACCEPTANCE.md#p230-check-two-local-desktop-profiles)

**A-187 · Implementation choice.** The server caller advances each active
combat area on a shared 50 ms clock. Exercise characters start with 30
health and 12 energy. The server registers fist, sword, two-handed weapon,
shield block, healing and channel healing. The orc replies within range
and receives threat from released hits. The personal tail ends five
steps after the last lawful harmful release. This makes the exercise
repeatable without a background tick and allows profiles to evolve.
A process restart ends pending actions, equipment bindings, receipts,
block deadlines, threat, tails and offers. Player resources and NPC health
use the regular attribute snapshot. Resuming active combat after restart
would require durable clock boundaries, phase receipts and a single
transaction for the affected snapshots. [P236](ACCEPTANCE.md#p236-check-combat-steps)

**A-188 · Implementation choice.** The local account mode and the fixed-profile demonstration use the same Find Meadow. The server enables at most one mode per process. Run account mode with a dedicated private snapshot directory. Account and character management use the existing JSON store. Browser and client sessions and the connection transfer window apply within one server process.
Character deletion with pending merchant deliveries and holding a disconnected character in combat require additional lifecycle rules.
[P231](ACCEPTANCE.md#p231-check-local-accounts-and-sessions)

**A-189 · Implementation choice.** Personal sight uses the confirmed
centre of a one-metre cell. At strength 100 the terrain and actor checks
reach 30 metres. Actor appearance and identification start inside
75 and 40 percent of that range respectively. Selectable targets and
ground pieces use keys scoped to the current observation. The window
covers 96 × 96 cells. The map can use up to 32,768 cells on each axis.
Older maps outside these wire coordinates produce an explicit view
diagnostic. Durable memory stays independent of possession and area
state in `exploration~<key>.json` within the configured snapshot directory.
The desktop map reuses the released window so it needs no separate map
requests or cache. Showing known cells beyond that window would require
a separately scoped read contract. P232 checks the current boundary.
[P232](ACCEPTANCE.md#p232-check-personal-sight-and-resynchronization)

**A-190 · Implementation choice.** Habitats and reach use cardinal grid distance.
The near threshold covers two cells. An aggressive registered profile may engage
within three cells and uses its configured sight to pursue. Pack assistance
reaches five cells. Provocation lasts two seconds. A returned or replaced
actor rests for three seconds. The authorized area call drives simulation
when nobody is visiting. Fixed respawn uses a UTC deadline. Hunting regions
combine the territories of placements with the same region ID and count lawful
attacks within the preceding 20 simulation seconds. The caller supplies already
confirmed group membership. Each successor UUID determines one level from the
authored interval. Full V1 stat budgets, vertical navigation and teleport
correction require their own product decisions and evidence. A-210 covers the
current synchronized display.
[P235](ACCEPTANCE.md#p235-check-npc-behavior-and-respawn)

**A-210 · Implementation choice.** The server's existing 50 ms area clock
anchors motion and confirmed combat presentation. The desktop uses
procedural transforms and advances the current released pose between
samples. The phase start is transient to the loaded area. This keeps
existing snapshots readable and gives a late observer a common clock
with other observers. Playback ends on withdrawal. A separate clip
timeline or saved playback cursor would require a storage and asset
decision. P233 checks the packaged desktop and controlled grants.
[P233](ACCEPTANCE.md#p233-check-the-native-account-desktop)

**A-191 · Implementation choice.** Victory confirmation uses the defeated
exemplar's UUID. The attribute store books the area state and personal
results together. An outstanding victory can be saved with the area.
Collection uses the usual possession version and order receipt. The first
reward case uses the registered orc table and ordinary seven-day claims.
The fixture supplies controlled time and rolls. Confirmed experience and
claims belong to the stable character ID.
[P237](ACCEPTANCE.md#p237-check-personal-loot)

**A-192 · Implementation choice.** An authored public exit books a free, explicit journey from its source cell. Entry and arrival use the common cell model. A versioned journal per character uses the same atomic snapshot batch as the player position. The guarantee covers the local attribute store and process restart. The local protocol confirms the first target view through the first frame request under the new visit authorization. Prices, outstanding workshop obligations and group-controlled exits require their own rules.
[P240](ACCEPTANCE.md#p240-check-public-zone-travel)

**A-193 · Implementation choice.** The first trade workflow uses
finite stock at registered NPC placements, whole pieces and fixed
per-unit prices in the smallest currency unit. Wallet, market, receipt and
the write-once proposal-to-order binding are separate attribute objects.
Live quotes and consents belong to
current visits. Restart restores confirmed bookings and absolute
buyback deadlines and starts fresh previews and negotiations. The
swap uses the same local atomic store contract as possession bookings.
[P242](ACCEPTANCE.md#p242-check-merchants-and-swaps)

**A-194 · Implementation choice.** The desktop uses original procedural
body and gear geometry. The two forms are male and female. The legacy
default keeps the male presentation. The host generates its text atlas
in memory. Tool arrangements use the loopback endpoint and a character UUID.
The equipment catalogue uses procedural base shapes and local colours.
Saved template IDs choose the approved form. The older material
category remains valid for boots, cloak and robe. Each occupies its
own body slot when explicitly equipped and keeps its captured values.
This keeps old inventories and avoids separate media files.
This supports the current private data and keeps the packaged
dependencies stable. Authored models, animation clips and expanded tools
need further product data and separately reviewed assets. The packaged
probe verifies the account and projection paths. SDL and GPU presentation
still require a live check. [P233](ACCEPTANCE.md#p233-check-the-native-account-desktop)

**A-196 · Implementation choice.** Groups, offers, position sharing and chat live within one local server process. The client polls group state and pending messages under the same visit authority. Offers expire after 60 seconds. A live mailbox holds up to 16 messages. Muted complete names persist as private preferences. Local speech requires personal identification of the speaker within the maximum speech range of 20 metres. The present sight profile identifies a speaker within twelve metres. Group hints contain an explicitly released cell in the same area without terrain data.

The desktop schedules social reads 250 milliseconds apart on its
account worker. It keeps up to 64 previously delivered lines in memory
for one visit and bounds the social action queue. This lets the client
display current offers and chat using the existing request and reply.
A push or durable chat history would require changes to the protocol
and lifecycle. Existing profiles preserve their prior arrangements.
The new defaults apply to fresh or reset profiles. P239 checks the
desktop social lifecycle.

[P239](ACCEPTANCE.md#p239-check-groups-and-chat)

**A-195 · Implementation choice.** The starter profile registers a kit
for each profession. Confirmed gear and training directions use
separate attributes. Each exact active visit owns a time-bounded
course at the trainer. Practice grants no loot or experience.
A new character's default wallet balance is zero. Class selection
preserves any balance already booked for an existing character.
The approved supplies, basic techniques and courses form the
starter profile. Full weapon phases, class actions and equipment
slots require their respective combat and inventory rules.
[P238](ACCEPTANCE.md#p238-check-careers-and-training)

**A-198 · Implementation choice.** A quest revision defines one witnessed
victory objective, a standing condition, rewards and a private guide point.
The saved run embeds that revision. Ordinary victory booking confirms
effective personal contributions and quest proof together. The existing
cumulative experience ledger receives quest experience in the same batch
as the closing receipt and reputation. Recovery and retries use that
storage boundary. Inventory delivery and linked quests follow A-200.
Group membership changes follow the confirmed contribution rules. A replacement objective model
will need to preserve reads of older embedded revisions.

The desktop opens the three quest tools on demand to preserve existing
workspace arrangements. It keeps the last confirmation order for the
same profile in memory as a shortcut to receipt lookup. For recovery
after a full client restart, the recorded order can be entered again.

[P244](ACCEPTANCE.md#p244-check-personal-quests)

**A-204 · Implementation choice.** Established classless characters
retain a normal capacity reference of 25,000 grams. Classified
characters use 10,000 grams plus 2,000 grams per confirmed strength point. The carrying policy
uses V1 load ratios with the existing V2 step clock. The ordinary
movement request can wait for mass or strength to return to a viable
band. A storage contact in the map serves as the initial site for
saving personal equipment sets. It can later be replaced by an
authorized service role without changing saved inventories or ground
drops. A named set may retain compatible extra gear. The initial pack,
bag and quiver policies apply to existing item kinds and exact pieces.
The desktop stores twelve equipment shortcuts per registered local
server and character. A confirmed piece can be bound by UUID or by
its selected template. A shortcut applies only to equipable carried
pieces. Loss actions remain in the carrying tool with confirmation.
[P253](ACCEPTANCE.md#p253-check-carrying-storage-and-ground-protection)

**A-206 · Implementation choice.** The local store confirms the account register, deletion receipt and permanently retired private snapshot addresses in one atomic image. Legacy files can remain physically present in the snapshot directory and in backups. A retirement marker takes precedence for reads and writes. Shared trade and area evidence retains its original meaning. Session cleanup tracks the exact visit in the running process. A server restart requires a new sign-in and uses the last successfully saved state.
[P255](ACCEPTANCE.md#p255-check-character-deletion-and-session-cleanup)

**A-199 · Implementation choice.** The workshop checks an offline station and one reserved unit. The linear starter profile captures the base level, quality, slot, template, revision, budget and allocation on the piece. Improvement and socket bonuses are independent. Salvage yields remain below the approved input quantities. The authenticated character ID addresses the private workshop book.
[P243](ACCEPTANCE.md#p243-check-crafting-and-equipment-valuation)

**A-197 · Implementation choice.** A private map has one current offline
definition. The versioned `RunBook` stores personal bindings, seats,
deadlines, confirmed placement keys and terminal markers independently
of the loaded instance. An occupied seat is checked every five seconds
and its 30-second lease is renewed when due. Disconnect records the
ordinary reconnect window. Recovery preserves the last confirmed state
even without a live group. Doors and independent helpers belong to the
instance snapshot. Stage booking uses the existing personal loot rules
and ordinary claim deadline. Other objective forms, summon chains and
specialized quality or expiry models require separate rules. A storage
change must preserve the terminal markers and original receipts.

[P241](ACCEPTANCE.md#p241-check-private-runs)

**A-201 · Implementation choice.** The offline editor uses the server's
V2 attribute format and publishes a checked project to a separate folder.
The terminal view shows terrain symbols, identities and effective values.
A native authoring frontend would have its own interaction and display checks.
The bounded combat report compares the current five V2 classes with the chosen
weapon draft and actual opponent settings. The references use an original
V2 profile. Any change to its formulas must recheck repeatability and continued
loading of previously saved individuals.

[P247](ACCEPTANCE.md#p247-check-the-world-editor-and-isolated-play)

**A-208 · Implementation choice.** Single-server SQL storage uses one row per
address and one transaction for a multi-root booking. H2 opens a local file.
PostgreSQL grants an exclusive active server session. A bounded Agroal pool
closes at shutdown. Compose runs the database. The application package runs
on the host and uses the same loopback boundary as the file profile.
Authoring media stays in the checked offline folder. Backups contain the
confirmed attribute roots and world fingerprint.
[P250](ACCEPTANCE.md#p250-check-database-profiles-and-backups)

**A-205 · Implementation choice.** The account service advances one
ordered 50 ms clock with active group snapshots. A classified attacker uses
the confirmed career level and an unclassified actor uses the neutral
factor. Quivers precede loose matching stacks in confirmed inventory order.
Projectile costs and the original receipt use the existing versioned
player batch. The current restoration aura uses wall time, six 100 ms pulse
opportunities and a one-second personal activation cooldown. Separate
sources suppress by effect family, strength, start and original order.
The saved cursor includes its original provenance. Live weapon phases,
recovery and temporary cooldowns are scoped to the current process.
The desktop keeps the twelve latest feedback entries in the active
personal view. It starts a rebuilt view with an empty list. The event
filters distinguish confirmed releases from their damage or healing.

A wall timestamp is anchored to the process monotonic clock for ordered retries. Ground height is authored sparsely in map units and defaults to zero. Rated equipment affects attack, critical chance and physical mitigation through an effective attribute graph. Permanent class growth supplies the original maxima. The combined-cost reference uses six technique units, three nonlethal health units and a forty-step cooldown.

[P254](ACCEPTANCE.md#p254-check-weapon-phases-and-effects)

**A-200 · Implementation choice.** The reference areas ship with original
V2 attribute definitions and original dialogue. Both settlement markets
start with finite shield stock and an authorized pelt tariff. An authored
quest revision can name a different recipient, the originally collected
delivery item and prerequisites for the next offer. Confirmed quest
delivery uses the same atomic snapshot boundary as ownership and payout.
Saved victories from before separate quest witnesses use their original
loot recipients as the recorded witnesses.

[P245](ACCEPTANCE.md#p245-check-the-reference-worlds)

**A-209 · Implementation choice.** Cluster mode uses shared PostgreSQL
and explicitly assigned areas. The operator checks an assignment revision
and names its replacement. A missing process report alone never creates
a new owner. Writes compare the exact epoch and activation inside the SQL
commit and use the owning PostgreSQL session. A prepared cluster database
requires cluster mode. A confirmed cluster journey costs one copper.
The destination reservation for competing journeys lasts 30 seconds. The
character can enter at the destination before 60 seconds and recover the
debit once by entering at the source from 60 seconds onward. The database
clock decides both windows. The arrival uses checked terrain and occupancy in the same area. Each pending trip must be settled before backup.

[P251](ACCEPTANCE.md#p251-check-cluster-operation-with-postgresql)

**A-203 · Implementation choice.** A configured file-backed publication
uses separate registry and snapshot directories. The server holds the
registry lock while using its edition. Each archived release retains its
identity. Every selection receives a new activation token, including rollback.
The compatibility check reads existing V2 saves for positions, stages and
stock. The format-1 converter supports one-metre maps, uniform terrain and
named arrival points in at most one public level per map. An unsupported
source file or feature is identified by its path.
[JADV-241](SPECIFICATION.md#v2-server-foundation) · [P249](ACCEPTANCE.md#p249-check-wizard-tools-and-world-publication)

**A-211 · Implementation choice.** V2 packages the reviewed V1 exports
and retains the V2 base geometries as a fallback. The renderer selects
the `base`, `ranger` or `knight` wardrobe by body and class. The
client can change that choice without adding wardrobe fields to saves.
Map authors place pieces on one-metre cells and can bind a door leaf
to an existing gate in the same cell. Maps store keys and quarter
turns. Changing model provenance requires a fresh client build and
rights review. [P257](ACCEPTANCE.md#p257-check-original-models-and-courtyard-kit)

**A-212 · Implementation choice.** The site is an opt-in Maven profile.
Keep the generated reactor documentation in one `target/site` directory
for local browsing. Module pages link to separate API and test references.
The alternative is a standalone HTML pipeline. The reports can be replaced
without changing Java sources or product binaries. P258 checks the output.

**A-213 · Implementation choice.** The desktop offers optional wire feature
8 on the same connection as its account commands. Keeping one observation
unconfirmed per admitted view lets the worker coalesce changes and leave
room for command replies. The earlier polled profile is the fallback
when either peer omits the feature. [P259](ACCEPTANCE.md#p259-check-server-delivered-personal-views)

**A-218 · Implementation choice.** Keep movement rehearsals in the local
world-folder tool. Both supplied cases use a generated move payload,
their own memory store, a fixed origin for scripted ticks and the
specified random seed for runtime identities. This makes the confirmed
cell trace repeatable and keeps the ordinary account endpoint independent.
The trace can later be exposed through another local authoring control
without changing the movement service. P264 checks both cases.

**A-217 · Implementation choice.** The player’s sparse practice attributes keep
only increased family values and the original order IDs that increased them.
An active replacement visit retains the latest in-memory practice. A departure,
travel or booking captures it in the next successfully saved player snapshot.
On restart the server restores the practice from that saved snapshot.
The private view derives available bindings from exact confirmed sources and ranks.
The two desktop shortcuts belong to the current visit. Their keys are separate
from the F1 through F12 equipment commands.
[P263](ACCEPTANCE.md#p263-check-weapon-practice-and-ranked-shortcuts)

**A-215 · Implementation choice.** Derive the desktop’s 30-second budget
from the first locally observed connection loss. Check the same monotonic
deadline after each negotiated READY. The server independently decides
whether the original lease is still recoverable. Retry transport failures
before a ticket is sent and retry the exact server response for a temporary
recovery failure, within the original time limit. After the first explicit
denial, allow one more attempt for a disconnect notification still in
flight. The account worker timestamps the matching reply. A renderer
that was paused can adopt a timely reply after the deadline. A reply
received at or after the cutoff returns the desktop to sign-in. If a sent
ticket’s reply is lost, return to sign-in. [P261](ACCEPTANCE.md#p261-check-desktop-account-session-recovery)

**A-216 · Implementation choice.** Definition tabs reuse the single checked
project draft. Point changes distribute whole points in stable axis order
among unlocked axes. The author can lock additional axes to choose which
ones absorb the remainder. Another allocator would change suggestions but
could retain the checked budget format and export. The animal inspector
runs as a separate native process using the ordinary client package.
[P262](ACCEPTANCE.md#p262-check-graphical-definitions-and-balancing)

**A-220 · Implementation choice.** Field channels take the first confirmed
target cell as their center and keep it for the original channel. Ordinary
roster and area authority determine targets on each pulse. Actor auras remain
portable. A personal staff aura remains active while the exact usable piece
is equipped. Existing aura snapshots continue to represent actor effects.
[P266](ACCEPTANCE.md#p266-check-fields-life-drain-and-aura-sources)

**A-221 · Implementation choice.** A gathering source spends one unit
after two seconds at a checked named contact. Source keys own their
remaining stock across server restarts. A design with renewable sources
would additionally persist a refill schedule. A series binds at most
100 forge units to the first checked recipe and tool. Each paid unit
teaches one tenth up to the configured cap. Old training above the cap
retains its confirmed value. [P267](ACCEPTANCE.md#p267-check-shared-gathering-and-forge-series)

**A-219 · Implementation choice.** A faction condition reads confirmed standing
and independent membership rank in the direction from the contact to the visitor.
Price categories supply checked absolute tariffs. The same template cannot gain
currency by moving between categories on one market. A protected resident reports
an identified effective offence once per encounter. For a resident without field behavior, a ten-second quiet period separates successive incidents. The owner book keeps confirmed reports even after
the local warrant expires or is settled. [P265](ACCEPTANCE.md#p265-check-faction-conditions-prices-and-restitution)

**A-223 · Implementation choice.** The private listener represents a
destination’s acknowledgment of the place already booked by the existing
paid departure. The original journey fixes the cell and deadline. The
acknowledgment records both assignment scopes and is idempotent. Local
certificate configuration and a verified PostgreSQL backend witness
supply independent peer and write checks.
[P269](ACCEPTANCE.md#p269-check-authenticated-node-control)

**A-222 · Implementation choice.** Ship three portable archives with the
complete upstream Temurin JRE. The macOS and Linux archives preserve
executable permissions. Windows uses a ZIP file with a command launcher.
The build verifies the pinned upstream archives. The launchers locate Java
relative to the unpacked image. The local meadow launcher owns its server,
child windows and disposable profiles. Linux uses an SDL X11 or Wayland
video backend for the graphical client.
[P268](ACCEPTANCE.md#p268-check-portable-desktop-images)

**A-226 · Implementation choice.** The source map owns local departure terms.
The preview freezes the named arrival picked by the required occupancy checks.
If that choice becomes unavailable the traveler requests another preview.
The fare and prior visit are part of the one owner-only receipt written with
the destination and the wallet. [P272](ACCEPTANCE.md#p272-check-a-quoted-local-passage)

**A-224 · Implementation choice.** Published curves interpolate cumulative
points to effective values using the final slope above the last knot.
Native enchantments by quality allow counts of 0, 0, 1, 2, 3 and 4.
Production enchantments together and a separate aftermarket addition each
have one quarter of the captured budget. A socket holds up to one fifth.
The original material and tool booking covers fitting. Ordinary ring equip
selects the first free position or the weaker occupied position. Confirmed
quest equipment remains claimable for 24 hours in the owner’s inbox.
[P270](ACCEPTANCE.md#p270-check-equipment-upgrades-and-comparison)

**A-225 · Implementation choice.** Prefer an already compatible private
placement. Otherwise compare the confirmed remaining instance capacity,
then the stable node name. Use distinct expiry for the initial load and
the original group hold. PostgreSQL authority and the published assignment
remain decisive after a failed process. Live group and transport records
stay local to their original service. Saved private bindings permit the
original members to enter the same reassigned instance.
[P271](ACCEPTANCE.md#p271-check-clustered-private-runs)

**A-228 · Implementation choice.** An explicitly authored `hunt` profile
uses the same budget as its registered field rule. Role caps bound recruitment.
A longer call radius, shorter rest and stronger healing per elapsed second
consume additional behavior points. Return cadence can only slow the captured
movement allowance. The saved actor owns one absolute deadline during rest or
return healing. Threat and target bindings live in the active area. Reopening
an area applies at most one due return heal and schedules the next interval
from the current time. Earlier behavior references use their existing cadence.
Changing the policy requires new authored values and a fresh placement.
[P274](ACCEPTANCE.md#p274-check-authored-npc-hunt-profiles)

**A-227 · Implementation choice.** Trainer targets are private apparatus state
owned by the original visit. Directional grants use existing account, combat and
career roots. School locks, combo, wards, redirects, concealment, spirit
releases and recall offers belong to the live visit and current area. Ordinary
snapshots retain the learned directions, current resources and existing
persistent effect contracts. [P273](ACCEPTANCE.md#p273-check-directional-combat-and-trainer-targets)

**A-229 · Implementation choice.** The desktop remembers the last attempted
receipt ID for each local profile and workflow during its application session.
The server owns every original receipt. Each merchant confirmation previews
one exact line. Direct barter presents both sides of one authorized revision.
[P275](ACCEPTANCE.md#p275-check-desktop-trade-work-and-travel)

**A-231 · Implementation choice.** The private profile runs the established
Compose PostgreSQL service and the existing packaged Quarkus server on
the host. The server opens WSS and HTTPS after the application role
confirms the checked world edition. The desktop explicitly selects the
server leaf certificate for this loopback address, and automatic
connection recovery retains that same trust scope.
[P277](ACCEPTANCE.md#p277-check-the-protected-local-postgresql-profile)

**A-230 · Implementation decision.** PostgreSQL supplies the maintenance
clock. The operator can reopen bookings using the original window ID.
Area transfer requires detached snapshots. Accounts, wallets and order
receipts stay in their database profile. Use a whole cluster backup to
preserve those records together. Area export seals the stopped source
before writing the handoff file. If writing the file fails, an exact
retry retrieves the saved envelope. An independent receiving profile
confirms its own ID and the same authored fingerprint before import.
[P276](ACCEPTANCE.md#p276-check-cluster-maintenance-and-recovery)

**A-232 · Implementation choice.** A configured attempt captures one
battle footprint, one access policy and one reset policy. The quiet window
uses wall time and requires no reachable living participant or usable
recovery. Owned summons affect only the original boss’s experience, within
the explicitly authored allowance. Shares divide among the original
eligible characters. The three reset modes preserve independent authored
inhabitants. [P278](ACCEPTANCE.md#p278-check-boss-encounters)

**A-233 · Implementation choice.** Each accepted staged run contains the
frozen terms, its exact issued letter and the mandatory claim IDs.
The original defeat commits the claim and journal together. Carried
pieces can be delivered, while stored pieces still occupy the allocation.
The existing ordinary material path supports older accepted definitions.
[P279](ACCEPTANCE.md#p279-check-staged-delivery-and-the-two-meadow-contacts)

**A-234 · Implementation choice.** Each authored equipment source uses
one million equally likely marks. The bounded waiver applies only among
the original first circle's private floors. Copper is divided in original
contribution order. A full wallet can pass its unused share to other
eligible wallets. The receipt records what could be paid and any uncredited
remainder. Required quest pieces retain their exact single-unit identity.
Ordinary batch receipt lookup is scoped to the owner and the batch order.

[P280](ACCEPTANCE.md#p280-check-weighted-personal-loot-and-collection)

**A-235 · Implementation choice.** The desktop suspends older action grants on a
career mutation and waits for a new readable status plus a strictly later
combat projection from the same authorized visit. It remembers the last loot
order for the exact local endpoint and figure during the desktop session.
Reopening the tool makes the same original order available again.
[P281](ACCEPTANCE.md#p281-check-desktop-class-training-and-personal-loot)

---

[English](ASSUMPTIONS.md) · [Deutsch](ASSUMPTIONS_de.md) · [Guide index](README.md)
