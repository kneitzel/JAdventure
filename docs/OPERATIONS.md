[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Guide index](README.md)

# Operations

## Contents

1. [Start the server locally](#start-the-server-locally)
2. [Snapshot directory](#snapshot-directory)
3. [Open the desktop preview](#open-the-desktop-preview)
4. [Run the offline world tool](#run-the-offline-world-tool)
5. [Edit a world draft in the terminal](#edit-a-world-draft-in-the-terminal)
6. [Edit a world draft graphically](#edit-a-world-draft-graphically)
7. [Play the Find Meadow with two profiles](#play-the-find-meadow-with-two-profiles)
8. [Start an unpacked desktop image](#start-an-unpacked-desktop-image)
9. [Use local accounts](#use-local-accounts)
10. [Open the personal account window](#open-the-personal-account-window)
11. [Use groups and chat](#use-groups-and-chat)
12. [Check personal quests on the local server](#check-personal-quests-on-the-local-server)
13. [Manage bags, personal storage and ground drops](#manage-bags-personal-storage-and-ground-drops)
14. [Check private runs locally](#check-private-runs-locally)
15. [Operate a single server with a database](#operate-a-single-server-with-a-database)
16. [Open class, training and personal loot](#open-class-training-and-personal-loot)
17. [Use confirmed combat](#use-confirmed-combat)
18. [Check the reference worlds locally](#check-the-reference-worlds-locally)
19. [Operate the cluster mode on PostgreSQL](#operate-the-cluster-mode-on-postgresql)
20. [Publish a world and use wizard tools](#publish-a-world-and-use-wizard-tools)
21. [Inspect the original models in play](#inspect-the-original-models-in-play)

## Start the server locally
<!-- doc: id=v2.start kind=troubleshooting audience=operator -->
<!-- relates: JADV-206 -->

Use JDK 25. On macOS arm64 the wrapper selects the configured Temurin
25.0.5.1+2. Run from the project root.

```sh
./mvnw -B -ntp clean package
java -jar server/target/quarkus-app/quarkus-run.jar
```

Check the listener on `127.0.0.1:8790` with `curl -i http://127.0.0.1:8790/`.
HTTP 404 indicates that the listener is running. If the port is occupied,
start Java with `-Dquarkus.http.port=8791` before `-jar`. Press Ctrl+C to
stop your process.

## Snapshot directory
<!-- doc: id=v2.snapshots kind=troubleshooting audience=operator -->
<!-- relates: JADV-209 -->

For local file operations create a writable directory and pass
`-Djadventure.v2.persistence.directory=/path/to/snapshots` before `-jar`.
To back up snapshots, copy the directory with the server stopped. Use an
empty temporary directory for tests.

Possession bookings also use `.possessions.json`. Confirmed wallet, market, receipt and proposal binding updates share that atomic file after a trade. Back up and restore
the complete snapshot directory, including this hidden file. Stop the
server before copying it. One local server process uses the directory on
a filesystem that supports atomic replacement. Reissue an original order
with the same UUID to check or retry after a failed write. Use its receipt
to reconcile the outcome of an earlier successful booking. The checks
cover process restart. Recovery after host or power failure requires
separate validation.
[P227](ACCEPTANCE.md#p227-check-possession-booking)

## Open the desktop preview
<!-- doc: id=v2.desktop-preview kind=troubleshooting audience=operator -->
<!-- relates: JADV-218 -->

Use the configured JDK 25 in a logged-in macOS arm64 desktop session.
From the project root build the client and the shared contract, then open
the game window.

```sh
./mvnw -B -ntp -pl client -am clean package
scripts/client-preview
```

Turn the wheel to zoom, hold the right mouse button and drag to pan, and
press Home to follow the preview position again. Press Escape to close
the window. The script checks the packaged archives and uses a temporary
directory for the profile and extracted native libraries. There are no
account or save files to back up. If the graphics context fails, open
the same command from a logged-in desktop terminal and inspect its output.
[P229](ACCEPTANCE.md#p229-check-the-v1-desktop-preview)

## Run the offline world tool
<!-- doc: id=v2.world-folder-tool kind=troubleshooting audience=operator -->
<!-- relates: JADV-223 -->

Package the server from the project root using JDK 25. On a POSIX host
the `scripts/world-folder` wrapper uses the configured Temurin on macOS
arm64. On other hosts it uses an executable `JAVA_HOME/bin/java` or
`java` from `PATH`. Provide JDK 25 there. The wrapper starts the authoring
tool from the packaged server without starting the listener.

```sh
./mvnw -B -ntp -pl server -am package
scripts/world-folder validate server/src/test/resources/world-folder
```

For write commands, choose an unused directory outside the input worlds.
Its parent filesystem must support atomic directory replacement. The
tool reports the path, invalid reference or size limit when a command
fails. Keep the input worlds for backup and compare before adopting an
output copy.
[P246](ACCEPTANCE.md#p246-check-the-offline-world-folder)

## Edit a world draft in the terminal
<!-- doc: id=v2.use-world-editor kind=troubleshooting audience=operator -->
<!-- relates: JADV-239 -->

Build the server and client packages from the project root. Then run
`scripts/world-folder edit server/src/test/resources/editor-world` in a terminal.
Use `list`, `show ID` and `view map:river-yard 0 0` to see definitions, local
and effective attributes, terrain and placements. Use
`apply server/src/test/resources/editor-changes.json` to add the checked example
edits. `undo` and `redo` move between checked states. If a change fails the
editor keeps the previous valid draft open. `save /path/to/candidate` writes
a new folder outside the inputs. `quit` ends the session. Reopen the saved
folder or its `World.json`. `world-folder new NEW_WORLD map:KEY WIDTH HEIGHT`
creates a blank map draft.

```sh
scripts/world-folder balance server/src/test/resources/editor-world /path/to/candidate
scripts/world-folder fight /path/to/candidate map:river-yard lookout fox 5 770 1 item:practice-blade
scripts/world-folder preview /path/to/candidate map:river-yard lookout 8793
```

Open `scripts/client-account 8793`. For the native window run
`JADV_DESKTOP_PREFERENCES=/path/to/preview/desktop.properties scripts/client-account 8793 --personal`
with the temporary directory printed by the preview. Close the window before
ending the preview process. Register a test figure and enter at `lookout`. The admin
password file shown in the terminal belongs to the separate preview process.
Stop the preview with Ctrl+C. If the port is occupied or the entry is
blocked, choose a free port or correct the draft entry. Normal shutdown
removes the temporary state. World activation follows the separate offline
release procedure. [P247](ACCEPTANCE.md#p247-check-the-world-editor-and-isolated-play)

## Edit a world draft graphically
<!-- doc: id=v2.graphical-world-editor kind=troubleshooting audience=operator -->
<!-- relates: JADV-239 -->

Run the packaged server's offline tool from the project root in a desktop session.

```sh
scripts/world-folder graphical server/src/test/resources/graphical-world
```

Open a world directory or its `World.json` with **Open world…**. Select the
map and a stock piece. With **Place stock piece**, click an exact grid cell.
Use **Select cell** and the placement list to select the occurrence. Rotate
or remove it, or use **Move selected piece** and click its destination.
**Paint terrain** changes an inclusive rectangle from one corner to the
other in a single checked stroke. Chunk borders and the status line
identify the exact coordinates.

**Show** controls visibility of each layer and **Lock** protects it during
direct grid editing. A terrain brush affects movement rules and therefore
requires both Terrain and Collision to be unlocked. Stock pieces affect
appearance. The collision overlay distinguishes blocked ground, unavailable chunks and
closed gates for a fresh preview. **Apply definition edits…** accepts the same edit
document as the terminal tool for definitions other than maps. **Import
checked world…**, **Undo** and **Redo** use the shared project history.
Rejected edits keep the previous checked world available.

Choose **Export copy…** and supply a new directory outside the inputs.
Open that copy to verify its saved grid. To play the last opened or
exported copy, select an entry and a free port, then choose **Start saved
preview**. Follow the terminal setup details and open the ordinary client as for the terminal
preview. You can also run `scripts/world-folder preview` on the exported
copy. **Stop preview** removes its temporary state. World activation
uses the separate offline publication procedure.
[P260](ACCEPTANCE.md#p260-check-the-graphical-world-editor)

Run `scripts/world-folder movement` to list the two deterministic movement rehearsals. Repeat a named case with the same character and seed to compare its confirmed cell trace. The tool starts a fresh isolated world each time. [P264](ACCEPTANCE.md#p264-repeat-a-local-movement-scenario)

Choose **Definitions and balancing…** to browse the world by definition
type. Open a template in a tab and select **Open linked definition** on
an inherited field or its **extends** row to open the parent in another
tab. The inspector shows local and effective JSON, the owning address,
and its origin. **Reset local value** restores the inherited value
when the resulting definition is valid. **Rename…** refreshes its typed
references within one undo step. The quest catalogue's **definitions**
field holds authorable quest and dialogue data.

Open an NPC's **Balance and preview…**. Lock the axes to hold, change a
whole-point value within its limits, then choose **Apply checked
allocation**. Limits and registered behavior costs are checked before
the draft changes. **Reload checked allocation** discards a pending
proposal. Select an encounter, entry, class, gear, level and seed for
**Run isolated trial**. The report lists the equipment-resolved
technique and actual released actions. The stock choice **class-starter**
loads the real class kit. Use **Open native animal preview** with the
packaged client to inspect a selected animation percentage, its ground
line, one-cell collision outline and the impact marker in **HIT**.
A missing mapping identifies the species and phase.

If the opened world or an import used by the current draft changes externally, **Export copy…**
reports the source and rejects the export. The current checked draft,
undo and redo remain available. Undoing an import removes its version
requirement. Its directory stays protected from export. Restore a required source before retrying,
or use the terminal reconciliation workflow to combine editions.
[P262](ACCEPTANCE.md#p262-check-graphical-definitions-and-balancing)

## Play the Find Meadow with two profiles
<!-- doc: id=v2.local-meadow-operations kind=troubleshooting audience=operator -->
<!-- relates: JADV-224 -->

Use JDK 25 and a logged-in macOS arm64 desktop session. Create an empty
writable snapshot directory for the first run. Build the client and
server packages, then start the server in a terminal.

```sh
./mvnw -B -ntp clean package
meadow=$(mktemp -d)
java -Djadventure.v2.meadow.enabled=true -Djadventure.v2.persistence.directory="$meadow" \
  -jar server/target/quarkus-app/quarkus-run.jar
```

Open Robin and Mira in separate terminals.

```sh
scripts/client-preview --meadow Robin 8790
scripts/client-preview --meadow Mira 8790
```

Robin is cyan and Mira is magenta. Orange markers indicate shields
on the ground or on an arm. Left-click open ground to walk there.
Left-click a piece to pick it up from the current cell or across one
cell edge. Press E to equip the first carried shield. The mouse wheel,
right-button drag and Home control the camera. The title shows the
profile and command outcome. Press Escape to leave the confirmed
visit. Stop the server and use the same snapshot directory to resume.

[P230](ACCEPTANCE.md#p230-check-two-local-desktop-profiles)


## Start an unpacked desktop image
<!-- doc: id=v2.portable-desktop kind=troubleshooting audience=operator -->
<!-- relates: JADV-224 JADV-232 JADV-242 -->

Unpack the archive for macOS arm64, Linux x64 or Windows x64. Keep the
starter, `app`, `runtime` and `server` together. From the extracted folder,
run `./jadventure --account 8790` on macOS or Linux, or
`jadventure.cmd --account 8790` on Windows. The launcher uses the bundled
Java and connects to the separately enabled local account server.
A profile path after the port selects a disposable settings file for a test.

Run `./jadventure --meadow` or `jadventure.cmd --meadow` to open a temporary
loopback server and two local figures. Closing both windows releases the
server and temporary game state. For a graphical Linux launch, run inside
a reachable X11 or Wayland session. [P268](ACCEPTANCE.md#p268-check-portable-desktop-images)

## Use local accounts
<!-- doc: id=v2.account-operations kind=troubleshooting audience=operator -->
<!-- relates: JADV-226 -->

Create a private snapshot directory with mode `0700` and a regular file with mode `0600` for the first admin password. Put 12 to 128 characters on one line. Start the packaged server with these additional properties.

```sh
java -Djadventure.v2.accounts.enabled=true \
  -Djadventure.v2.accounts.bootstrap-file=/private/jadv/initial-password \
  -Djadventure.v2.persistence.directory=/private/jadv/snapshots \
  -jar server/target/quarkus-app/quarkus-run.jar
```

Open `http://127.0.0.1:8790/account`, sign in as `admin` and change the initial password. Once the server creates the account register, you can delete the bootstrap file and omit its property on the next start. Use the browser to manage accounts and `scripts/client-account 8790` for the play connection. Backups of the private directory include accounts, characters and possession receipts. Run this HTTP mode directly on IPv4 loopback with the demo mode disabled.

For the example journey, connect to the game, choose your character and enter the Find Meadow. Use `move` to reach cell `5,1`. Once the move is confirmed, enter `travel` and then `zone:fundwiese/zum-uebungsplatz`. Keep the displayed UUID if you lose the response. After reconnecting, `travel-receipt` returns the original receipt. Back up the travel journal with the rest of the snapshot directory. If a target gate is closed after restart, the server can admit the character at a checked free cell in the same zone. The receipt still shows the original arrival.

On a single server, leave the game as that character. In the browser, choose to propose deletion and then confirm the same character. In the console, `delete-preview` displays the order UUID. Enter that UUID and the same character UUID at `delete-confirm`. Use those same IDs to recover the outcome after an interrupted confirmation. Include `.possessions.json` in backups. It holds the permanent retirement markers and deletion receipts.

[P240](ACCEPTANCE.md#p240-check-public-zone-travel) · [P231](ACCEPTANCE.md#p231-check-local-accounts-and-sessions) · [P255](ACCEPTANCE.md#p255-check-character-deletion-and-session-cleanup)

### Check shared gathering and forge series

At a reachable public contact, **SITE** returns the definition revision,
required tool, material and remaining shared units. For the bundled
example, use `erzader` beside **schmiede** in `zone:uebungsplatz`.
A **GATHER** order uses that definition’s current version, the carried
tool's exact ID and the current inventory revision. Competing figures
can prepare against the last unit. The first valid payment receives it.

A series begins with an exact recipe, selected tool, a new series UUID
and its first ordinal. Every later ordinal needs a new order and the
current inventory revision. Finish at or after the returned ready time.
An early request leaves the reservation available. A cancellation must
match the same order, series, ordinal and total. After cancellation,
prepare that ordinal again with a new order. After a lost reply, look up
the original order before preparing any further work. Consult the current
recipe after a changed revision or an unmet training requirement.
[P267](ACCEPTANCE.md#p267-check-shared-gathering-and-forge-series)

## Open the personal account window
<!-- doc: id=v2.personal-account-window kind=troubleshooting audience=operator -->
<!-- relates: JADV-227 JADV-232 -->

Start the local account mode as described above, then open a terminal in a
graphical macOS arm64 session.

```sh
scripts/client-account 8790 --personal
```

Sign in in the native window. **Verbinden** verifies a local port or an
address of the form `localhost:PORT` or `127.0.0.1:PORT`. Address,
connection and login errors keep the registered server selected.
**Registrierten Server wechseln** cycles previously registered servers.

Choose a figure, inspect its rotating 3D preview, then select **Mit …
eintreten**. **Neue Figur** shows male and female human and orc forms.
Use **Registrieren** to create a local account if registration is open.
Use **Passwort ändern** or **Abmelden** from the owned roster. The
administrator’s **Kontoverwaltung** opens a separate inquiry by account
name. It shows the character names and races available for that account.

When another connection is active, confirm **Diese Sitzung übernehmen**
on the offer shown for the account. After a lost world connection, the
desktop shows the current recovery attempt and remaining seconds. On
success, it reopens the same figure. **Abbrechen und neu anmelden** ends
a pending recovery. A terminal failure also returns to the selected
server’s sign-in. Use the original order’s receipt lookup when a confirmed
play action’s response was lost.

Click an identified figure to select it. A click on overlapping figures,
or a stationary right click on them, opens a choice. Click a row or use
the arrow keys and Enter. Row numbers distinguish actors with the same label. The target ring marks the highlighted figure. Escape dismisses
the choice. Tab cycles
currently identified targets. Press A or use **Annähern** to approach
the selected figure. Click open ground to walk or a visible piece to
pick it up. G plays a local combat gesture.

Open **Karte** from **Ansicht**. The map highlights the confirmed figure
and shows currently observed fields in colour, remembered fields in
grey and unknown or evicted fields in dark tones. Click a known field
to move the camera to it, or use right drag in the world to pan. Home
or **Zur Figur** follows your figure again. The wheel zooms from 50 to
150 percent around the figure while following and around the ground point
under the pointer in free view. Camera navigation preserves the figure's
confirmed route and exploration. After a lost view, the next filtered
baseline restores the map. Selecting a target again requires fresh input.

Panel input stays in the panel. Outside the choice, Escape first closes
**Ansicht**, then clears a focused tool or returns to the roster.
**Zur Figurenwahl** returns directly. The window close control ends
the desktop connection.

Open **Ansicht**
to open, focus or close individual tools. **Charakter** shows your
confirmed figure, **Umgebung** the objects currently visible to it, and
**Ereignisse** recent feedback from the current visit. These tools and
**Ausrüstung** and **Karte** start hidden. Use **Ansicht** to focus
**Inventar**, **Ziel**, **Status** and **Ausrüstung**.
Scroll within **Inventar** for more carried pieces. **Anlegen** sends
an equipment request. **Ausrüstung** shows the confirmed slots and
shortened identifiers of equipped pieces. Put on boots, the travel cloak
or the robe through **Inventar** or **Taschen**. The server assigns
**Füße**, **Rücken** or **Brust**. Replacing an equipped garment
returns its original piece to the carried inventory.

The roster and world show the confirmed human or orc body form and
permanent class feature. The dagger and robe show base quality details
when the personal view releases them. With no usable model detail, a
visible find still has its base shape and can be picked up as usual.

Choose **Links**, **Rechts** or **Unten** to dock a tool, or **Frei**
and drag its title to place it over the game. Use **Ansicht** to change
size or opacity, collapse a tool or group tools on the same side.
Select a tab to switch tools in a group. Docked tools reduce the camera
viewport. Floating tools preserve it and take pointer input inside
their rectangles, even when translucent. The client keeps their titles
reachable when the window becomes smaller.

**Zurücksetzen** restores the layout of the selected server and
figure. Back up `$HOME/.config/jadventure-v2/desktop.properties` with
all clients closed to retain all layouts. Set `JADV_DESKTOP_PREFERENCES`
for an isolated preferences file. Windows using the same file merge
profile changes under its neighbouring `.lock` file. Account secrets
stay in memory. Back up `exploration~*.json` with the server stopped to
retain exploration.

After entering, a stationary desktop receives the server's personal
view changes. Losing the current basis clears the view until the server
sends the next filtered baseline. Earlier account profiles continue to
request their views.

[P233](ACCEPTANCE.md#p233-check-the-native-account-desktop) · [P232](ACCEPTANCE.md#p232-check-personal-sight-and-resynchronization) · [P259](ACCEPTANCE.md#p259-check-server-delivered-personal-views)

## Use groups and chat
<!-- doc: id=v2.social-operations kind=troubleshooting audience=operator -->
<!-- relates: JADV-232 JADV-234 -->

In the [personal account window](#open-the-personal-account-window),
new profiles place **Gruppe** on the left and compact **Chat** at the
bottom. Existing profiles keep their layout. Use **Ansicht** to open,
move or close either tool.

In **Gruppe**, enter a complete character name and choose **Einladen**.
The invited character can use **Annehmen** or **Ablehnen** on the
current offer. Choose **Verlassen** to leave your group. If the group
view loses its authorization or fails to refresh, the old offers and
group actions disappear until a new authorized view arrives.

In **Chat**, choose **Lokal**, **Gruppe** or **Direkt**. For **Direkt**,
fill **Empfänger** with the complete character name. Enter text in
**Nachricht**, then press Enter or select **Senden**. Use Tab to move
between visible text fields and Escape to leave the field without
sending. Game shortcuts stay inactive while you type. Scroll the
messages to read earlier lines from this visit. The desktop displays
characters outside its font atlas as dots. Sending preserves the
entered text.

Use **Ignorieren** for the exact name in **Empfänger**, or **Erlauben**
to lift the stored mute. Widen the chat with **Ansicht** if these
controls need more room. The server applies the ignore list when
choosing recipients. Seeing your own message confirms the server
accepted it. A recipient who has muted your character receives no
copy. If the send queue is full or the server rejects the input, read the feedback and use the
retained draft for a deliberate new send. After re-entry or resumption,
chat starts with an empty conversation. The private ignore list
continues to apply.

Choose `social` in the account console for the terminal workflow. Use `invite` followed by a complete character name to create an offer. The recipient uses `read` to see the offer and `accept` with its displayed UUID. Release your position with `share` so a member can use `follow`. Use `unshare` to revoke the hint and route. `chat` prompts for a channel and message. Use `read` to check newly delivered lines. `retry` resubmits a draft still held by the client. Back up the snapshot directory to retain the character's ignore list.

[P239](ACCEPTANCE.md#p239-check-groups-and-chat)

## Check personal quests on the local server
<!-- doc: id=v2.quest-operations kind=troubleshooting audience=operator -->
<!-- relates: JADV-227 JADV-232 JADV-236 -->

In the [personal account window](#open-the-personal-account-window),
select a personally identified NPC and choose **Sprechen** when next
to the figure. Select a reply to request its preview. Check the
assignment or turn-in, deadline and effects before choosing
**Bestätigen**. **Verwerfen** ends an unconfirmed proposal. After a
failed read or a change of contact, select the current NPC again.

Open **Journal**, **Aufgaben** and **Fraktionen** separately from
**Ansicht**. **Journal** shows confirmed progress and deadlines.
Use **Anheften** and **Lösen** for the selected run. Check the preview
before confirming **Abbruch**. **Aufgaben** shows your pinned runs
after sign-in and lists any coarse guides as text. **Fraktionen**
shows known standing and lets you page through the results.

When the server releases an exact location that is known within
your personal map window, **Karte** marks that cell with a diamond.
A separate gold ring marks personally identified suppliers for
unfinished objectives. A withdrawn view or hint clears the markers.
For a lost confirmation, keep its order UUID, open **Beleg suchen**
and enter it under **Belegkennung**. **Beleg lesen** recovers the
original decision for the same character after reconnecting.

Membership rank and faction standing can change the options that a contact offers. The Erlenbrunn delivery confirms membership rank one for the visiting character and makes the shield’s member price available.
After a change, reopen the conversation or cart and review the current price.
A local warrant can deny ordinary trading and dialogue with the issuing faction.
The private market contract supports looking up the exact warrant and requesting
a restitution preview from a reachable merchant of that faction. Payment ends
the selected warrant. The original payment can be read by its order UUID.
[P265](ACCEPTANCE.md#p265-check-faction-conditions-prices-and-restitution)

Run the separate probe from the project directory. It uses a free loopback
port and its own snapshot directory.

```sh
./mvnw -o -B -ntp clean package
scripts/check-quest-account
scripts/check-quest-account --desktop
```

Expect `QUEST_ACCOUNT_P244_OK` and `QUEST_ACCOUNT_RESTART_OK`. Back up quests,
reputation and experience by copying the full snapshot directory with the
server stopped. Include `.possessions.json`. The server uses the bundled
quest catalogue. An existing `quest-catalog~world.json` can override it
at server startup. The probe installs its original synthetic
definitions only in its temporary directory.

[P244](ACCEPTANCE.md#p244-check-personal-quests)

## Manage bags, personal storage and ground drops
<!-- doc: id=v2.carrying-operations kind=troubleshooting audience=operator -->
<!-- relates: JADV-222 JADV-232 JADV-244 JADV-245 -->

In the [personal account window](#open-the-personal-account-window),
open **Taschen**, **Werte**, **Effekte** or **Kurzbefehle** individually
from **Ansicht**. Choose **Weiter** to reach the next group of tools.
These four tools first open as movable panels. **Taschen** shows the confirmed holdings, equipped
containers and current load. A released quality has a name, colour and
Roman numeral. **Werte** shows personal resources and effective
attributes. **Effekte** shows current personal effects, remaining time
and any released source.

Select an exact row in **Taschen** or hold the primary pointer button
and drag the piece to the intended destination. To use the keyboard,
focus **Taschen** and select the piece and destination with the arrow
keys, Tab and Enter. Both routes use the revision from the start of
the selection. If it changes, select the current piece again.
**Ablegen** and **Zerstören** require a separate confirmation.

In **Kurzbefehle**, select a key from F1 through F12 and a piece.
**Stück** binds the exact UUID. **Typ** explicitly allows another
matching owned piece that is currently eligible for equip.
**Lösen** clears a binding. Each character has its own saved table for
the selected server. Exact entries whose pieces have left the
inventory remain visible as unavailable. Function keys are reserved
for the focused input while typing.

With local account mode running, open the account console with
`scripts/client-account 8790`. Sign in, select your character and
enter. The `inventory` command shows the confirmed inventory revision,
carried mass, storage access, piece UUIDs, container contents and saved
outfits. Use the displayed revision when making a change. If another
order changes it first, run `inventory` again.

Use `equipBag` with a carried bag UUID and a slot from `BAG_1` through
`BAG_4`. Enter the exact piece and equipped container UUIDs for `pack`
and `unpack`. Empty a bag before using `unequipBag`. A quiver holds
ammunition. A pack reduces the mass of its individual contents. Moving
items to and from personal storage uses `store` and `retrieve` within
one cell of an open storage contact and outside combat. Find Meadow
has a contact at its starting point.

At an accessible contact, `gearSave` remembers the currently equipped
pieces under a name. `gearApply` switches to that set outside combat.
Missing pieces or incompatible slots prevent the switch. `inventory`
indicates which saved sets match the current equipment.

Choose `drop` or `destroy` and enter `ja` to confirm prospective
loss. The same submitted action ID recalls the original decision
through `receipt`. A voluntary drop is available only to its owner
for 30 seconds, then publicly until 15 minutes after the original
drop. Both deadlines survive restart. The server withdraws expired
pieces immediately at their deadline and purges them durably when the
area is active. Back up the entire private snapshot directory while
the server is stopped to preserve inventories and ground deadlines.

[P253](ACCEPTANCE.md#p253-check-carrying-storage-and-ground-protection)

### Trade, work and travel

Choose a visible merchant and open **Handel**. Select stock, a buyback
or one carried piece under **Verkaufen**. Check the exact piece and price
before confirming. Select another visible player and open **Tausch** to
start a direct swap. The other player can open **Tausch** to see it.
Choose pieces and coins and save your terms. Both participants consent
to the same revision before either books. Updating terms clears both consents.

Open **Werkstatt** at its contact and enter the named recipe or gathering
site. Check the materials, tool and required practice. Select the exact
original tool and confirm after its timer. **Abbrechen** withdraws the
unpaid work. Under **Reise**, select a released exit at your confirmed
position and inspect the arrival cell and fare. The playing surface and
character selection wait while the confirmed journey is ongoing. If the
final receipt arrives without an attached visit, the tool shows the exact
original and offers **Zur Figurenwahl** on the authenticated account.

Use **Belege** to select a workflow and look up its original payment by
order ID. The window remembers the last ID for the same figure and tool.

### Compare and upgrade equipment

The account console takes generated workshop messages under `play`.
`craft { operation: COMPARE piece: "<piece ID>" }` compares an owned
piece. For other offers, include the source and exact identity from its
current authorized list. Check each ring position and the slots affected
by a swap. Dormant effects show their required level and attribute.

Request `UPGRADE_PREVIEW` when fitting a stone or replacing an addition.
Send the identical selection and `upgrade_preview` with `BEGIN`. Replacing
a fitted stone returns the previous original to your inventory. A buyback
keeps the weapon and its fitted stone together. Private quest equipment
appears among loot claims after you confirm the turn-in. Change published
valuation offline and start a fresh process to activate it.


## Check private runs locally
<!-- doc: id=v2.run-operations kind=troubleshooting audience=operator -->
<!-- relates: JADV-235 -->


Run the single-server probe from the project directory. It uses a free
loopback port, disposable accounts and a temporary world directory.

```sh
./mvnw -o -B -ntp clean package
scripts/check-private-run-account
```

Expect `RUN_ACCOUNT_P241_OK` and `RUN_ACCOUNT_RESTART_OK`. Back up the full
snapshot directory with the server stopped, including `.possessions.json`.
It holds confirmed bindings, last public return points, terminal markers
and atomic stage bookings. An instance snapshot alone cannot authorize
re-entry. When a run expires, its binding no longer grants admission.
The next authorized world action or sign-in returns the character to its
own public entrance.

[P241](ACCEPTANCE.md#p241-check-private-runs)

## Operate a single server with a database
<!-- doc: id=v2.database-operations kind=procedure audience=operator -->
<!-- relates: JADV-242 -->

Choose `h2` with an absolute local database path or `postgresql` with an
address such as `127.0.0.1:55432/jadventure`. Put the database password in a
separate file. Set `JADV_DB_ENGINE`, `JADV_DB_LOCATION`, `JADV_DB_USER` and
`JADV_DB_PASSWORD_FILE`. For an isolated trial, set `JADV_DB_TEMPORARY=true`
and use a new path or a separate PostgreSQL database.

```sh
scripts/world-database migrate
scripts/world-database import /absolute/path/to/world
scripts/world-database diagnose
```

Diagnosis reads the installed world identity. For account startup use the
same values in `JADVENTURE_V2_PERSISTENCE_BACKEND` and
`JADVENTURE_V2_PERSISTENCE_DATABASE_LOCATION`,
`JADVENTURE_V2_PERSISTENCE_DATABASE_USER`,
`JADVENTURE_V2_PERSISTENCE_DATABASE_PASSWORD_FILE`, and optionally
`JADVENTURE_V2_PERSISTENCE_DATABASE_TEMPORARY`. Set
`JADVENTURE_V2_ACCOUNTS_ENABLED=true` and point
`JADVENTURE_V2_ACCOUNTS_BOOTSTRAP_FILE` at the private administrator file
for initial setup. Start the server JAR as usual. Startup fails when its
explicit database or installed world is unavailable.

For PostgreSQL in Compose, also set `JADV_COMPOSE_OWNER_FILE` to the
separate database administrator password file. `docker compose up -d --wait`
starts the database on `127.0.0.1:55432`. The host server connects with the
`jadventure` role. `docker compose down` preserves the usual data volume.
The P250 package probe uses its own temporary volume.

Run `scripts/world-database backup /path/snapshot.json` and retain the
corresponding verified world folder. In a separate, empty migrated database
run `scripts/world-database restore /path/snapshot.json` to restore. Run
`diagnose` to read the restored world identity.

[P250](ACCEPTANCE.md#p250-check-database-profiles-and-backups)

### Start the protected local account profile

Use `scripts/local-play` after building the server package. Set
`JADV_LOCAL_WORLD` to the checked world folder, `JADV_LOCAL_CERTIFICATE`
to the local X.509 server leaf PEM and `JADV_LOCAL_KEY` to its separate
private PEM key. Keep the key, `JADV_DB_PASSWORD_FILE`, the separate
`JADV_COMPOSE_OWNER_FILE` and any initial
`JADVENTURE_V2_ACCOUNTS_BOOTSTRAP_FILE` outside the project and world folder.

The launcher starts the Compose database, migrates with the application
role and compares the installed world identity before starting the secure
listener. The default TLS port is 8791. Set `JADV_LOCAL_TLS_PORT` to change
it. Open `https://127.0.0.1:8791/account` for administration with the selected
certificate trusted. The desktop starts with `jadventure --account-tls
127.0.0.1 8791 path/to/server.pem`. Choose a certificate whose subject
alternative name matches that address. The desktop uses its own certificate
selection without changing the general trust store.

Stop the host process before recreating the database container. Keep its
volume. For recovery, migrate and restore a separate empty PostgreSQL
database, set `JADV_DB_LOCATION` to its local address and start
`scripts/local-play --restored-from /path/to/original-backup.json` with the same checked world.
It checks the restored snapshot against the complete original evidence before listening.
[P277](ACCEPTANCE.md#p277-check-the-protected-local-postgresql-profile)

## Open class, training and personal loot

<!-- doc: id=v2.desktop-progression kind=procedure audience=operator -->
<!-- relates: JADV-229 JADV-232 JADV-233 -->

In the current character's world view, open **Klasse** through **Ansicht**.
Select a class to preview its starter kit and directions. **Klasse bestätigen**
chooses that class permanently. After class selection the tool shows the
confirmed level, free points, equipped pieces and active direction.
At a reachable trainer, select **+ 1** next to one attribute or select a
direction. A timed exercise announces the current target and phase. Use the
issued action when it becomes available. Training records a learned direction.
**Aktivieren** uses a separate confirmed order. After the tool rejects an
outdated proposal, **Neu laden** restores the latest available state.

Open **Beute** through **Ansicht**. The personal list shows confirmed claims,
copper and experience. Select a released claim and choose **Anspruch abholen**,
or use **Sammelvorschau** and then **Bis zu 10 abholen** for a bounded
collection. If claims remain, the confirmed hint stays while the list still
contains outstanding claims. **Originalbeleg** reads the original order. If
the collection has no confirmation, check its receipt or use **Denselben
Auftrag wiederholen**. The original receipt belongs to the current figure.
[P281](ACCEPTANCE.md#p281-check-desktop-class-training-and-personal-loot)

## Use confirmed combat
<!-- doc: id=v2.combat-operation kind=procedure audience=operator -->
<!-- relates: JADV-225 JADV-227 JADV-232 JADV-245 -->

In the personal account window, choose a visible opponent with Tab.
**Ziel** shows the ordinary attack, reach and protection for that
identified opponent. Select a new opponent if the old reference is
withdrawn. An active private boss attempt appears on its visible boss.
Space submits an ordinary attack. F queues or replaces the next weapon
attack. C requests cancellation of the latest confirmed pending action,
including a queued follow-up.

**Status** shows your health and class resource pool. It lists confirmed
phases and their warnings until the phase ends. Use **Wiederkehren** or
R when the server confirms the exact revival offer is available.
**Effekte** displays the current personal effects separately.

Open **Ereignisse** through **Ansicht** to read the recent results from
your own visit. Use the filter arrows to see releases, cancellations,
hits, healing or failures. A hit appears after the server confirms it.
Scroll through these tools with the mouse wheel or Up and Down while
the tool is focused.
Press G to play a local gesture.

On the Dragon Meadow, move within sight of the dragon to watch it
walk, run, fly, land and breathe harmless fire while standing. A second
observer entering during flight sees the flight already under way.
A confirmed bite can interrupt the fire pose. Move behind an obstruction
or beyond sight to withdraw the dragon's pose, warning and selected target.
The local gesture still leaves the server's combat state untouched.

An equipped bow uses a compatible quiver stack first, then an ordinary
carried compatible stack. The server consumes a round when the scheduled
shot releases. Ordinary equipment and inventory operations retain the exact
piece identities.

Open **Werte** to see your confirmed weapon ranks. A successful ordinary
weapon release against an eligible opponent can improve its family by a tenth.
Open **Status** to see the available weapon and primary class actions with
their current source and rank. Choose **1 belegen** or **2 belegen**, then
use the corresponding number key or **nutzen**. Select a current target for a
hostile ability. A restorative ability can default to your own character.
If the rank or required source changes, choose **belegen** again when the new
source appears. The current character’s rank survives saving and returning.
[P263](ACCEPTANCE.md#p263-check-weapon-practice-and-ranked-shortcuts)

A mage can submit `combat-action:frost-field` against an identified enemy
or `combat-action:life-drain` for direct damage with a simultaneous heal.
A priest can submit `combat-action:healing-field` around an identified living
figure or the priest’s own cell and `combat-action:staff-restoration` on
themselves with a usable equipped staff. Use a generated `combat_order`
with `operation: SUBMIT`, an original UUID in `order_id`, the action key
in `technique` and the current personal target reference for an identified
recipient. To use yourself, omit the target on a lawful self action.

A released field remains centered on the original cell while its pulses
check current recipients. **Effekte** shows each authorized source. A source
marked **Unterdrückt** awaits the end or withdrawal of the stronger source.
Taking off the supplying staff withdraws its source. Use **Ereignisse** to
see the actual damage and healing the server confirmed.
[P266](ACCEPTANCE.md#p266-check-fields-life-drain-and-aura-sources)

[P254](ACCEPTANCE.md#p254-check-weapon-phases-and-effects)

## Check the reference worlds locally
<!-- doc: id=v2.reference-worlds-operations kind=procedure audience=operator -->
<!-- relates: JADV-238 -->

Start the package as described for local accounts. Take
`zur-drachenwiese` on the Find Meadow. Continue through the Borderlands
toward Erlenbrunn or Lehmspeer. The probe opens an empty local snapshot
directory and loads every world definition from the package. It reconnects
to a new listener using the same snapshot directory.

```sh
./mvnw -o -B -ntp clean package
scripts/check-reference-world
```

Open the local console with `scripts/client-account 8790 --personal-console`.
`frame` prints currently observed actor references. Select `play` and
enter a generated Protobuf command on one line. Replace the sample
reference with the one from your current personal view.

```text
action: "quest" quest { command: TALK speaker: 123 }
loot { command: LIST }
market { command: BROWSE merchant: 123 }
```

[P245](ACCEPTANCE.md#p245-check-the-reference-worlds)

## Operate the cluster mode on PostgreSQL
<!-- doc: id=v2.cluster-operations kind=troubleshooting audience=operator -->
<!-- relates: JADV-243 -->

First import a checked world folder into the explicitly selected
PostgreSQL database. The commands read the password file configured for
P250. Assign existing zones or saved instances to stable node names.
Revision `0` means the area has no assignment. Read the last confirmed
revision before changing an existing assignment. `INITIALIZING` reserves
the route exclusively during loading. New bookings can use it at `ACTIVE`.

```sh
scripts/world-database cluster-prepare
scripts/world-database cluster-assign zone:west-bank west 0
scripts/world-database cluster-status zone:west-bank
```

Start each process with `jadventure.v2.server.mode=cluster`,
`jadventure.v2.cluster.node` and the comma-separated
`jadventure.v2.cluster.areas` alongside the existing PostgreSQL profile.
The first assigned public area admits new characters. Character deletion
uses the single-server profile. In the cluster, existing saved instances
can be assigned by ID, and enabled nodes can accept dynamic private starts.

If a process loses its PostgreSQL write session, its previous activation
can still appear in the assignment register. Read the current revision
with `cluster-status`. Run `cluster-assign` with the area ID, the chosen
node and that revision. Start the chosen process with the area's fixed
configuration. It loads the confirmed state and accepts bookings when
`cluster-status` reports `ACTIVE`. Other nodes keep serving their areas.

For a paid trip, the player confirms the one-copper quote and keeps the
order UUID. Sign in with the same account at the destination and enter
with the same character. A reconnect ticket or connection takeover works
on its issuing node. A password change invalidates earlier account
sessions across the cluster. The destination admits the character at the
intended cell or a checked free cell in the same area. `travel-receipt`
shows the booked order and the actual confirmed position after settlement.

While the trip is pending, the first 30 seconds reserve the intended cell
against other journeys. The destination can still confirm arrival before
60 seconds from the booking. From 60 seconds onward, the account holder
signs in at the node currently assigned to the source area and enters with
the same character. Entry confirms the original one-copper refund once.
A checked free cell in the source area can be used if the original is occupied.
Both deadlines use the PostgreSQL clock.

Settle open journeys before stopping all activations for backup. A pending
journey still blocks `cluster-backup` after its deadline. Contact the account
holder to complete entry on the appropriate node before taking the backup.
In the account console use `travel-preview` to see the price and the order UUID.
Use `travel-confirm` with that UUID and the same route. After admission, use
`travel-receipt` with the original order.

After settlement, `cluster-backup` writes the world, assignments and original
receipts. `cluster-restore` requires a separate empty migrated PostgreSQL database.

[P251](ACCEPTANCE.md#p251-check-cluster-operation-with-postgresql)

### Configure the private node listener

Use a distinct private IP and port on each participating cluster node. Set
`JADVENTURE_V2_CLUSTER_CONTROL_CONFIG` to a local properties file such as
the following example for the node `west`.

```properties
bind=127.0.0.1
port=9790
peers=east
keyStore=west.p12
keyPasswordFile=west-pass
trustStore=trusted-peers.p12
trustPasswordFile=trust-pass
```

Relative paths use the directory of the properties file. Restrict its key
and passphrase files to the runtime user. The PKCS12 key store contains one
private key and its certificate chain. Each node leaf has exactly one node
URI SAN such as `urn:jadventure:node:west`, the IP SAN of the host used by
its peers and both TLS server and client authentication usages. The trust
store contains the issuing CA or explicitly trusted peer certificates. The
private listener also checks the authenticated URI against `peers`.

Connect the participating nodes to the same PostgreSQL database using the
same dedicated, non-superuser login role, for example `jadventure`. Set
`JADVENTURE_V2_PERSISTENCE_DATABASE_USER` to that role on each node. PostgreSQL then
lets the destination read the source backend start time and check the
original session lock with the existing database permissions. With
separate login roles, an invisible original session is treated as stale.

Choose the same stable identity in `JADVENTURE_V2_CLUSTER_NODE` and the
local certificate. Restrict the control port to the configured peers on the
private network. The public account listener keeps its existing settings.

Query the remote node from a configured peer.

```sh
scripts/node-control /path/to/east.properties 127.0.0.1 9790 west status zone:west-bank
```

Compare version, node, activation, readiness and area revision. Without the
area argument, the command returns a bounded node summary. For a known paid
journey, use the following shape with its original order and the latest
independently verified source and destination scopes.

```text
scripts/node-control WEST_CONFIG EAST_IP EAST_PORT east reserve ORDER SOURCE_AREA SOURCE_REV SOURCE_ACTIVATION DEST_AREA DEST_REV DEST_ACTIVATION
```

A successful retry returns the original acknowledgment with the original
cell and deadline. It does not update the deadline. A stale report is a
diagnostic only. After an interrupted database session, use the existing
operator assignment command with the current stored revision before
activating the node again.

For certificate rotation, make the new CA or peer certificate trusted on
the other endpoint before replacing the local key store. Preserve the node
URI and endpoint IP SAN. Stop and restart the node to load the prepared
files. Check status and the current database assignment before removing
the retired trust entry. A failed handshake indicates an address, certificate,
trust or peer-list mismatch. A stale assignment after authentication is
reported independently. Rotate local file passphrases through the same
controlled restart. Keep all passphrases out of the protocol and command line.
[P269](ACCEPTANCE.md#p269-check-authenticated-node-control)


### Allow private group runs in the cluster

On each participating node, configure the [private node listener](#configure-the-private-node-listener).
Set `JADVENTURE_V2_CLUSTER_RUN_CAPACITY` to its maximum open private instances.
A zero or omitted capacity keeps the feature disabled on that node. Set
`JADVENTURE_V2_CLUSTER_RUN_STARTS` to its separate pending start limit and
`JADVENTURE_V2_CLUSTER_RUN_GROUPS` to the groups that may still hold unused
places. These default to one and four respectively. The pending start limit
must not exceed the instance capacity.

At the authorized public entrance, send the private run entry with a stable
order ID. `RUN_STARTING` identifies the pending instance and target node
while keeping the source visit. Repeat the same order. `RUN_DEPARTED`
confirms withdrawal of the source visit. Sign into the indicated node and
enter with the original selected character. For a return, follow the node
indicated for the stored public entrance.

After loss of an owning PostgreSQL session, inspect the exact instance ID
with `cluster-status`. Assign the saved instance to an opted-in node using
`cluster-assign` and the current revision. Wait for `ACTIVE` before joining
with the original account. Reuse the normal node-local account takeover if
an older connection on that destination still owns its login lease.
[P271](ACCEPTANCE.md#p271-check-clustered-private-runs)

### Announce maintenance and take a recoverable backup

Run the following operator commands with the same database configuration as
`cluster-prepare`. Supply a future RFC 3339 instant with an explicit UTC
offset, or use `now` for an immediate window.

```sh
scripts/world-database cluster-maintenance-announce 2030-01-02T18:00:00Z
scripts/world-database cluster-maintenance-status
```

Save the reported maintenance ID. Connected players receive system messages
at announcement and cutoff. The private node status reports the same window.
After cutoff, new travel, sales, swaps, restitution payments and private
entries cannot commit. Original receipts remain available. Let original
journeys arrive or be refunded and stop all nodes.
Status prints `STOP_INCOMPLETE` while any PostgreSQL runtime session, active
assignment, obsolete assignment or unsettled journey needs attention. Inspect
and settle original orders using their original IDs. If needed, restart the
assigned nodes with the cutoff still in effect to complete those orders.

Use `scripts/world-database cluster-backup backup.json` after status reports
`STOPPED`. Restore with `scripts/world-database cluster-restore backup.json` against
an empty PostgreSQL database. Before opening the restored project to players,
confirm the world fingerprint, original travel and trade receipts, resulting
stock and character ownership. Run
`scripts/world-database cluster-maintenance-clear MAINTENANCE_ID` in the selected
profile to reopen bookings. The command checks the exact active window ID.

### Move a stopped area to a separate profile

Prepare the destination cluster with the same verified world folder. On that
profile, run `scripts/world-database cluster-transfer-profile` and record its ID and
fingerprint. Stop the source area, let any journeys settle and move all saved
characters out of it through the ordinary game. Obtain its current revision
from `cluster-status`.

```sh
scripts/world-database cluster-area-export zone:vault-bank SOURCE_REVISION TARGET_ID FINGERPRINT area.json
scripts/world-database cluster-area-import area.json TARGET_NODE
```

Run export against the source and import against the destination. Protect the
handoff file as an operator backup. Initiate import only into the identified
profile with matching world contents. Treat export as the cutover. It seals
the source assignment immediately and keeps the original attribute snapshot
readable. If file writing or delivery is interrupted, export the same
original revision and target identity to a fresh path. A repeated import
returns its original assignment receipt. Start the new assignment at the
destination and confirm the preserved area state before permitting entry.
[P276](ACCEPTANCE.md#p276-check-cluster-maintenance-and-recovery)

## Publish a world and use wizard tools
<!-- doc: id=v2.world-release kind=procedure audience=operator -->
<!-- relates: JADV-241 -->

Use separate existing directories for `REGISTRY` and `SNAPSHOTS`. Compare
the saved baseline, current edition and proposed candidate. If the command
reports a conflicting field, decide the intended value in the world draft
and run the comparison again.

```sh
scripts/world-folder reconcile BASE ACTIVE CANDIDATE MERGED
scripts/world-folder status REGISTRY
scripts/world-folder install REGISTRY SNAPSHOTS MERGED ACTIVATION
```

Stop the server before `install` or `rollback`. Take `ACTIVATION` from
`status`. Use `none` on first publication. `install` returns the new
activation and the identity of the archived edition. Start the server with
`-Djadventure.v2.world.registry=REGISTRY` and
`-Djadventure.v2.persistence.directory=SNAPSHOTS`. Rollback selects a previous
archive after checking it against current saves.

```sh
scripts/world-folder rollback REGISTRY SNAPSHOTS ARCHIVED_RELEASE ACTIVATION
scripts/world-folder import-v1 SELECTED_V1_AUTHOR_FOLDER NEW_V2_CANDIDATE
```

The V1 converter accepts selected format-1 authoring folders. Its output
contains one-metre maps with uniform terrain and named public entry points.
An incompatible file or unresolved reference is reported by its source
path. Review rights for the exact authored material before distribution.

An account operator can grant the wizard role in `/account`. Start the
native client with `scripts/client-account PORT --personal`, enter with
your own character, and open **Magier**. Move the private tile view to the
desired part of the current area. Click a tile to target a position or
select a loose object to inspect its embedded piece, template and quantity.
Enter an existing item template address, such as `item:practice-blade`
in the river-yard exercise, in **Vorlage**.

Use **Erstellen** for the selected position, **Verschieben** for the
selected piece and destination, **Vorlage ändern** for the selected piece
and template, or **Löschen** for the selected piece. Review the exact
proposal and its affected area before choosing **Bestätigen** or
**Verwerfen**. The server stores confirmed changes in that area.
Administrative removal awards no loot or experience. Note the original
receipt ID to look up the result in **Beleg-ID** after a restart in the
same area. Leaving the visit or losing the role closes the privileged
view. Publish map edits with the offline commands above.

In the terminal account client, `wizard` opens `inspect`, `region`
and `corrections`. `prepare` displays a
specific change, `confirm UUID` accepts it within 30 seconds, and
`receipt UUID` reads the original result. Supported interventions include
moving your character or an idle NPC, editing loose ground pieces and
refilling a waiting find site. `cancel` discards the proposal. Ending the
visit or revoking the role ends privileged access.
[JADV-241](SPECIFICATION.md#v2-server-foundation) · [P249](ACCEPTANCE.md#p249-check-wizard-tools-and-world-publication)

## Inspect the original models in play
<!-- doc: id=v2.original-models-play kind=procedure audience=operator -->
<!-- relates: JADV-249 -->

Open the Dragon Meadow in the account client and go to the mill.
Identify the **Ratte am Mühlenrad** from its long tail and small ears.
The Find Meadow leads to the exercise yard with the courtyard pieces
and north gate. **Ausrüstung** shows the **Brust** and **Beine** slots
for chest and leg garments. For damaged resources check the full
client package with [P257](ACCEPTANCE.md#p257-check-original-models-and-courtyard-kit).

---

[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Guide index](README.md)
