[![UK](images/uk.png) English](USER_GUIDE.md) · [![DE](images/de.png) Deutsch](USER_GUIDE_de.md) · [Guide index](README.md)

# Playing JAdventure

**Current controls** · [Enter](#enter), [move](#move), [equip locally](#equip), [resume](#resume), [desktop account](#desktop-account), [arrange tools](#arrange-tools), [world editor](#world-editor), [part editor](#part-editor) and [browser account](#browser-account). Other chapters describe expected gameplay for later acceptance. Names of tools and screenshots there refer to the former interface.

## Contents

1. [Enter](#enter)
2. [Move](#move)
3. [Equip](#equip)
4. [Resume](#resume)
5. [World editor](#world-editor)
6. [Part editor](#part-editor)
7. [Browser account](#browser-account)
8. [Desktop account](#desktop-account)
9. [Arrange tools](#arrange-tools)
10. [Wizard mode](#wizard-mode)
11. [Edit game content](#edit-game-content)
12. [After restart](#after-restart)

## Enter
<!-- doc: id=arrival.task kind=task audience=user -->
<!-- relates: JADV-06 JADV-07 JADV-20 JADV-44 -->

To play a private standalone build, extract the archive for your platform and open [the included launcher](OPERATIONS.md#installation). **Kontoabenteuer** connects to a supplied game address. **Drachenwiese** starts its own local service. The paired launcher command opens Robin and Mira in the same save.

From a source checkout after [setup](OPERATIONS.md#installation), open [Spielen.command](../Spielen.command) or [Zu zweit.command](../Zu%20zweit.command) for two windows. Click a choice or use Tab, Shift+Tab or the Up and Down keys and press Enter.

**Alte Fensteranordnungen löschen?** If the game finds matching files, it shows their count. A paired launch asks in one window only. The files may belong to the local meadow and several game accounts in this OS user profile. The game does not import former layouts.

- **Behalten** is selected by default. If unsure, choose **Behalten** to keep the files. Escape or closing the window leaves the files and your existing preference unchanged.
- **Alte Layouts löschen** rechecks this selection and removes only unchanged files. Saved games, characters, shortcuts and new layouts stay intact. [Backups and troubleshooting](OPERATIONS.md#start).
- **Nicht mehr fragen** starts unchecked. Only an explicit choice of **Behalten** or **Alte Layouts löschen** with this box checked suppresses future prompts. It never authorises removal of later files.

Open **Alte Anordnungen** in the main menu or under **Oberfläche**. Choose **Jetzt prüfen** to review files even when prompts are disabled. **Wieder fragen** enables prompts on later launches. **Zurück** leaves settings.

**Solo.** Choose **Drachenwiese → Robin** or **Mira**. You need no account. Alternatively, `./Spielen.command --player=Mira` enters the meadow directly after any layout prompt. `--meadow` only highlights **Drachenwiese** on the main menu.

**Together.** Close the single launch first and open **Zu zweit.command**. After any prompt, Robin and Mira each enter in their own window. Wait for **2 von 2 online**. Click in the window you want to control before using the keyboard. Both players can [arrange their tools independently](#arrange-tools). If you see **Robin ist bereits angemeldet.**, the first window keeps playing. Choose **Welt verlassen** to return to profile selection and pick a free name.

**With an account.** Choose **Kontoabenteuer** on the main menu and [sign in](#desktop-account). The item and save instructions below apply to the local meadow.

## Move
<!-- doc: id=travel.task kind=task audience=user -->
<!-- relates: JADV-08 JADV-09 JADV-10 JADV-11 JADV-12 JADV-13 JADV-49 JADV-50 JADV-51 JADV-88 JADV-28 JADV-30 JADV-147 JADV-148 JADV-149 JADV-150 JADV-152 -->

**On the local meadow.** Click open ground beyond the pond or choose a spot in **Ansicht → Karte**. Your character looks for a way around the water. Another click replaces the destination. For **Ziel nicht erreichbar** choose dry land. For **Weg blockiert** wait for the other player or dragon to move aside and click again.

Zoom with the wheel over the meadow. Drag with the right mouse button or use the arrow keys over the scene to look around. Choose **Zentrieren**, press Home or right-click inside the map to follow your character again.

Use the keys or the bar at the bottom. In narrow windows open **Aktionen**.

| Key | Button | Result |
| --- | --- | --- |
| 1 | Gehen | Walk to the target |
| 2 | Laufen | Run, including partway through a walk |
| 3 | Angriff | Punch or swing the equipped sword |
| 4 | Block | Defend with shield, blade or arms |

Changing pace keeps the destination. At rest you see a short gait preview. Attacking and blocking pause travel briefly and do no damage. Watch the hatchling walk, run, fly, land and breathe harmless fire. Even in flight it blocks the way beneath its body.

**In your account game.** Click open ground or a cell in **Ansicht → Karte**. A gold ring marks the destination immediately in the scene and on the map. A rejected click loses its ring. Your character moves only after confirmation. Click again to redirect, including into darkness. The server may stop you at a barrier. If you see **Ziel nicht erreichbar**, try dry land. A ring alone promises no route.

**Change pace.** Press 1 to walk, 2 to run or choose **Sprint** below. Use **Aktionen** in a narrow view. Hold W over open ground to move toward the point under the pointer when you pressed the key. Release to stop. X or **Stopp** also stops travel after a click.

**Choose a target.** Click a marker, a name or a row in **Ansicht → Umgebung**. A number distinguishes namesakes. On a shared label use ↑, ↓ and Enter. Right-click for actions. A turquoise ring indicates your selection. **Nur Sicht** gives no permission to act. Tab cycles enemies, Shift+Tab goes back, S selects yourself, F pins and Shift+F recalls. Losing sight clears that observation. Use Ctrl+Tab for the controls. Escape dismisses the menu, then clears a selection before leaving.

**Attack deliberately.** Leave **NPC-Schutz an** to protect friendly NPCs. Turning it off permits attacks. This character remembers the choice on this device. Check the switch when you return. Restoring protection also sends a stop for an ongoing friendly attack, even after a target change. After attacking a friendly NPC this can also stop a later walk. Click again to resume. Double-click a single target or press 3 for one attack. Hold Space to repeat. Release the key or press X to stop. Press 4 to block. Losing window focus ends a held move or attack.

**Watch the hatchling.** In the account meadow you can walk under its open wings. If the landing spot is occupied it stays aloft. As soon as the wings start folding it can block your path again. The golden jet of sparks is harmless. Red fangs and **Biss** announce a bite attempt. Only the server knows whether it hits. When the dragon goes out of sight its sparks and warning disappear with it.

**Account play acceptance target.** The following additional interactions are still pending.

**Watching from a fixed position.** You can stand still while a door opens or a character approaches. Shared observations disappear when permission ends. If your view refreshes during a pickup, check your inventory before trying again.

**Walking and picking up items.** The marker shows your click immediately. Your character moves only as far as the server confirms. When figures share a name, use the number beside the name on the map or in **Umgebung**. Select again after losing sight. When someone picks up a sword it disappears from the ground for everyone. Only the owner sees it in the inventory. After reconnecting wait for the automatic receipt check. Check the current quantities in your inventory before trying again.

**On another device.** Pan to a familiar place and wait for the missing part of the map to load. A grey bridge may have changed since your last visit. Approach it to check. When shared sight ends, you see your own earlier observation again if you have one.

**After a shared view ends.** A bridge can turn grey and look as it did on your own last visit. Walk towards it to see its current condition. After an interrupted pickup, check your inventory before acting again. The receipt confirms what happened at the time.

**Looking around a corner.** A wall face can be visible while the floor behind it stays dark. Along a grid edge either side can block your view. A rock can protrude past its own field. Move sideways to check the approach. Shared views disappear when permission ends. Your own exploration remains.

**Visibility.** Watch **Umgebung** while approaching. A **Gestalt** can reveal a human, orc or dragon. Closer up you can recognise the name, body form and class marker of a player character. The class marker stays visible over equipped armour and with both hands empty. An item first appears as **Gegenstand**. Walk closer until you can select the piece. To see the shield in the meadow go around the rocks to 13 / 9.5. Both accounts can see it there. Only the winner of the pickup keeps it. In Grenzland a distant **Licht** marks the beacon. It cannot be picked up.

**Explore.** Click a dark spot in the game view or exploration map. The ring previews your destination. Your character follows personally known ground up to the exploration boundary, looks again and continues if possible. A borrowed view alone never extends this route. Change speed to keep the goal or click again to replace it.

In an account game other players can pass through you. When a dragon lands in your way you can wait up to five active steps, normally a quarter of a second. If it stays, your character tries up to two detours without progress. **Weg blockiert** ends the trip. Choose another route. **Ziel nicht erreichbar** rejects the destination under your current knowledge. **Suchgrenze erreicht** means the search hit its work limit. Choose a nearer point and try again.

**Grenzland.** From the village, the tavern is south of the road at 28 / 10. Follow the road east through the forest to the bridge at 64 / 15. Beyond the river the cave opens north of the road at 81 / 18. Continue east past the ruins until the grass turns red near the dragon. Check your current position under **Charakter**.

Movement speed can vary by surface. At 50 percent speed the same journey through a swamp takes twice as long. A transparent field can block movement and a walkable field can block sight. Your exploration map remembers the version you last saw.

The tavern also has a west entrance at 25 / 8. The greatsword lies in that doorway when available.

## Equip
<!-- doc: id=gear.task kind=task audience=user -->
<!-- relates: JADV-14 JADV-15 JADV-16 JADV-18 JADV-19 JADV-25 JADV-27 -->

1. On the local meadow click the **Einhandschwert** by the rocks or its label. Your character approaches it. Wait until it appears in **Inventar**. Only you can see the contents.
2. Click the **Anlegen** row in **Inventar**. The other player can now see the sword. Collect **Schild** by the trees and equip it. Try **4 Block**. Collect **Brustrüstung** and **Beinrüstung** and equip them separately.
3. Collect **Zweihandschwert** beyond the pond. Equipping it returns the short sword and shield to your inventory. Open **Ausrüstung** via **›** or **Ansicht**. Both hands show the same number. Click **Ablegen** in either row. One greatsword returns to your inventory and both armour pieces stay on.

**Keyboard.** Keep the pointer over the contents of **Inventar** or **Ausrüstung**. Select a row with ↑ or ↓ and press Enter to equip or unequip. Scroll longer lists with the wheel or the arrows in the tool. Clicking an occupied row acts immediately.

**Race.** If both players in the [shared meadow](SPECIFICATION.md#shared-meadow) click the same shield, only one receives it. It disappears from the ground in both views. **Bereits aufgenommen** means the other player got there first. **Inventar voll** leaves the piece on the ground.

## Resume
<!-- doc: id=resume.task kind=task audience=user -->
<!-- relates: JADV-06 JADV-07 JADV-14 JADV-15 JADV-17 JADV-29 -->

Choose **Welt verlassen** or press Escape with the menus closed. Your character disappears for the other player. Select your profile again to resume. Escape takes you from the profile list to the main menu. **Beenden** or Escape closes the window. In a paired launch the other player can keep playing until the second window closes.

Restart with the same save. You return to your saved position or a free spot nearby. Check inventory and equipment after a lost connection too. Each default pickup stays with its owner even while offline. **Ablegen** returns it to that player’s inventory.

**Fresh examples.** Both examples use [separate temporary saves](OPERATIONS.md#fresh-world). Launching the example again starts a new round.

- **Nachschub.command** offers two shields. Collect the western shield and its replacement three seconds later. The number after `#` distinguishes pieces during this visit. Enlarge the tool and highlight a row with the arrow keys to see its permanent ID at the bottom. Equip the first shield, then the second. The first returns to inventory. The eastern one appears only once.
- **Muehlenweg.command** starts with an invisible barrier. Head to the bridge. Try the same route with `./Muehlenweg.command frei` to remove the barrier. In both versions the shield returns five seconds after pickup.

## World editor
<!-- doc: id=editor.task kind=task audience=user -->
<!-- relates: JADV-28 JADV-30 JADV-31 JADV-32 JADV-33 -->

Open JAdventureEditor or [Editor.command](../Editor.command) without starting the game. Both start with a protected mill road template. Use **Speichern unter** to create your own world. This leaves online worlds unchanged. **Öffnen** loads an existing world. Save a copy first if you want to keep the original.

![Editor showing the part palette, the bridge and active level](images/world-editor.png)

1. Select **Neue Karte** to enter a map ID, initial part, columns and rows in **parts**, a level ID and a title. Use lowercase letters, digits and hyphens for the IDs. Click the three starting locations in the order shown below the map. **＋ Neu** in the level panel adds another level to an existing map.
2. Select a thumbnail and click one or more slots. The palette shows compatible parts from this file. **Raster** toggles the grid. Zoom with **+** and **−**. Click the percentage to fit. Changes to terrain affect every level on the same map.
3. Choose the active level on the right. Click a name and then a destination. **Fundstelle** places a collectible. Choose its type and leave seconds empty for a single offer or give a positive whole number. **Gegenstand** places a fixed object. Clear **Im Spiel sichtbar** and keep **Blockiert den Weg** checked for an invisible barrier. The editor outlines it with a dashed circle.
4. **Esc** returns to selection. Drag a marker to another cell or click the pencil to edit precise X/Y values. The cross removes a site or fixed object. Use the curved arrows to undo or redo.
5. Check the message below the workspace. A blocked start or missing placement prevents saving the whole document. Correct the indicated level and choose **Speichern**. The first save of the template asks for a new filename. **Speichern unter** switches to the saved copy. [Start a game with your world](OPERATIONS.md#start).

**Set up a door.** Choose **Tür** in the edge palette and click a cell edge. Select automatic, personal or shared state and the lock type. Automatic doors open for one character on a public map and for the entire party in a private run. An author may require an ordinary or ornate key and may choose to consume it. Right-click a door in the editor to change its settings. In the game, approach and click the leaf.

**Make a personal quest site.** In **Fundstelle**, select **Persönliche Questfundstelle** and enter its quest, phase and gather target. For a repeatable example, place two sites with `blumenweg`, `sammeln` and `rose`. In the released map, choose **Blumenweg annehmen** in the quest journal. Collect both flowers from nearby and close the completed chapter in the journal. Eligible characters get their own flowers and the collection advances only the quest.

**Set up shared stages for a private map.** Choose **Etappenziel** and set a stable key, title and trigger. Enter coordinates for an arrival, an authored object or door key for use, or `dragon` for a victory. Select which stages are required and which doors the stage restores. Use **Alte Kennung** if renaming a stage that was already released. In the game, the quest journal shows the same confirmed stages to every member of that run. Use the journal action for a reachable fixed stage object or click a door directly.

**Release a tested map into account play.** On a standalone account server, sign in to the account site as a wizard and open **Map-Freigabe**. Paste the saved JSON, enter its level ID, then choose a stable map key, the public origin level and reachable entrance coordinates. Click **Prüfen** and verify the displayed source, coordinates and proposed version. **Version freigeben** publishes it. **Verwerfen** abandons the preview. In the game, go within two metres of the entrance and use the transition action. On a public map the Robin start leads back to the published entrance. For a private map you can also set **Sondereingang** with its own origin and coordinates. Both routes use the same group binding. A private exit returns each character to their own confirmed departure point. A later release retains the map key and the published entrances.

Open **Wandbauteile**, choose a model, and click the desired cell edge. For a corner, click the grid vertex. Use **Drehen** or **R** to turn the model by 90 degrees. A straight wall and a corner prevent crossing their cell edges. An open passage allows crossing. Choose **Wandbauteil entfernen** and click an edge to remove the piece. Use the curved arrows to undo or redo edits. Saving applies the edges to every level that uses the map.

Open [hofanlage.json](examples/hofanlage.json) in the editor. Under **Level**, choose the garden courtyard with its entrance hall or the dungeon with a locked door and two quest flowers. Use [the local launch options](OPERATIONS.md#start) to open either level with its own save.

## Part editor
<!-- doc: id=parts.task kind=task audience=user -->
<!-- relates: JADV-28 JADV-31 JADV-34 JADV-35 JADV-36 -->

Open [Editor.command](../Editor.command). In **Bauteile** on the left choose **＋ Neu** for grass at the current slot size, or **Bearbeiten …** for an existing part. A secondary click on a thumbnail also opens it.

![A painted crossing with two collectibles](images/parts.png)

1. Give the part a free ID such as `waldsteg`. Applying under the original ID changes every occurrence. A new ID makes a copy. For different dimensions choose **Größe ändern …** and use a new ID. Resizing keeps the bottom left origin and crops excess terrain. Move or remove outlying placements first.
2. Select **Wasser** and drag across cells. Use **Brücke** to make a crossing. **Weg** and **Gras** are passable. The lower left cell is (0,0). Undo or redo a stroke with the curved arrows.
3. Choose an obstacle or collectible on the left, then click each desired cell. Obstacles are solid circles. A collectible starts as a one-time offer. Select a row on the right and click a destination to move it. Use the pencil for exact X/Y, model and radius or item type and seconds until refill. The cross deletes the entry. **Esc** clears the tool.
4. **Abbrechen** discards local changes. **Übernehmen** adds the part to the world draft. If the size matches, click slots on the map to stamp the active brush. Otherwise choose **Neue Karte** and use the new part as its initial fill. Return to the part editor to adjust inherited placements. Use the level tools for additional placements in just one level.
5. Check the world status and choose **Speichern**. The server validates all occurrences. An obstacle near a border may block a neighbouring start or site. [Test the result](ACCEPTANCE.md#p11-part-editor).

Under **Boden**, choose earth, gravel, paving, rock, mud, a shore transition, flagstones or planks. These surfaces are walkable like grass and are saved with the part.

## Browser account
<!-- doc: id=account.task kind=task audience=user -->
<!-- relates: JADV-37 JADV-38 JADV-68 -->

With a database server, open the printed Web address. Choose **Neues Konto erstellen**, enter a private login and a password of 12 to 256 characters, then **Registrieren**. Sign in with **Anmelden**. If registration is closed, contact the operator. Replace a temporary password under **Passwort ändern** before any other task. Use **Abmelden** when leaving. The browser does not control the meadow.

## Desktop account
<!-- doc: id=login.task kind=task audience=user -->
<!-- relates: JADV-37 JADV-38 JADV-40 JADV-42 JADV-46 JADV-47 JADV-48 JADV-49 JADV-50 JADV-51 JADV-52 JADV-53 JADV-54 JADV-55 JADV-56 JADV-57 JADV-58 JADV-68 JADV-69 JADV-76 JADV-77 JADV-78 JADV-79 JADV-80 JADV-81 JADV-82 JADV-83 JADV-85 JADV-86 JADV-87 JADV-88 JADV-89 JADV-90 JADV-91 JADV-94 JADV-95 JADV-96 JADV-97 JADV-98 JADV-99 JADV-102 JADV-103 JADV-104 JADV-105 JADV-106 JADV-107 JADV-108 JADV-111 JADV-112 JADV-113 JADV-115 JADV-119 JADV-123 JADV-124 JADV-125 JADV-126 JADV-127 JADV-128 JADV-129 JADV-134 JADV-135 JADV-136 JADV-137 JADV-138 JADV-139 JADV-142 JADV-143 JADV-144 JADV-145 JADV-146 JADV-154 JADV-155 JADV-156 -->

1. Start **Kontoabenteuer**. Check **Serveradresse** before entering a password. Use `ws://127.0.0.1:8787` for a local database server. For remote play use the operator’s `wss://` address with a valid certificate. **Letzte** cycles through up to ten successful addresses. Changing the address clears the password.
2. Fill in **Benutzername** and **Passwort**. Tab moves between fields and buttons. Enter in **Passwort** signs in immediately. To register, choose **Neues Konto erstellen** with a password of 12 to 256 characters. After confirmation re-enter it in **Passwort** and choose **Anmelden**.
3. If prompted, replace your one-time password first. Enter it under **Aktuelles Passwort**, fill in **Neues Passwort** and choose **Passwort ändern**. Enter in **Neues Passwort** submits the change too. Use the same controls later for a voluntary change. Select **Spielfiguren** for your own list, **Zum Konto** to return and **Abmelden** to sign out.

For “Serveradresse prüfen”, check the scheme, host and optional port (1–65535). Leave off paths and credentials. For “Server nicht erreichbar”, check the service and certificate with the operator. For “Anmeldung fehlgeschlagen”, check the account and re-enter your password. A failed attempt does not replace your last working server.

**Already signed in?** Choose **Abbrechen** to keep the other game active. **Sitzung übernehmen** ends control there. The browser stays signed in. If the connection drops, wait up to 30 seconds for **Verbindung wiederhergestellt**. Cancelling or expiry returns to sign-in. If a password change was interrupted, try the new password first. The client never repeats the request.

**Create a character.** Choose **Neue Figur**. Use **Gestalt** to preview a male or female **Mensch** or **Ork**. Choose your permanent class and review the starting weapon and resources. The class control names the previewed shoulder plates, pointed collar, stole, diagonal mantle or sun crest. Both races have the same starting values and use the same equipment. The existing **Körper** preview control only changes the local preview. Enter a public name beginning with a letter, up to 32 letters, digits, hyphens or underscores. **Abbrechen** discards your input. **Figur erstellen** saves it permanently. If the name is taken, correct it in place. Case differences do not count. At the slot limit, creation disappears.

**Inspect or select.** Use **Zurückblättern** and **Weiterblättern** to inspect another character. Try **Farbe**, **Bau**, **Gangart** and **Pose**. They only affect this preview and reset on a switch. Use **Figur auswählen** and wait for **Ausgewählt**. After an interruption check **Spielfiguren** again. Use **Liste aktualisieren** before repeating a change.

**Try an outfit.** In **Spielfiguren** choose **Alle** to switch between **Basis**, **Waldläufer** and **Ritter**. Use **Teil** to select a region and **Stil** to replace only that region. For example, put a knight’s helmet on a ranger. **Gemischt** identifies a combination. **Farbe** dyes the tunic. Tab to a control and use ← or → to go in either direction.

**Compare equipment grades.** In the character preview cycle equipment to **Dolch** or **Robe + Stiefel**. Use **Qualität** to try all six grade names and their model details. This changes the preview. In the account world the dagger and robe display the detail of their confirmed grade when identified, with the same numbered label used for the ground item, inventory and trade.

**Try your own model.** [Prepare the folder](DEVELOPMENT.md#edit-a-colour-without-rebuilding). From the project root start `./Spielen.command --models="$HOME/JAdventure-Models"`. Choose **Basis**, no armour and **Standard** colour. F6 shows or hides the report, F7 restores all packaged models and F8 reads the folder again. On a Mac hold fn if needed. If a file fails, read the model ID and reason after **Paket**. The other models still work. Only this process uses your choice. Start without the option to leave it behind.

**Check both hands.** Choose **Ohne Ausrüstung** and cycle to **Schwert + Schild**, then **Zweihänder**. Try **Gangart** and **Pose**. Both hands now follow one sword. Try **Brustpanzer**, **Beinpanzer** and **Rüstung + Klinge**. Switch back to **Ohne Ausrüstung** to see covered garments. None of these samples gives you a piece. The world displays the server’s confirmed equipment.

**Delete a character.** Select the character, choose **Figur löschen …** and check the displayed name. **Abbrechen** keeps everything. An outstanding merchant delivery blocks deletion. Wait for the receipt to be resolved, then select and confirm again. **Endgültig löschen** permanently removes the character, position, inventory and equipment. Someone else can reuse the name. After at most 60 seconds the dialog closes. Find the character and request deletion again. After connection loss, check the list before another attempt.

**Enter the world.** Open **Spielfiguren**. If your character is marked **Vorschau**, first choose **Figur auswählen**. At **Ausgewählt**, choose **Welt betreten**. For an older character without a class choose **Klasse wählen**. Check the starting weapon and resources before **Dauerhaft wählen und eintreten**. **Abbrechen** keeps the class open. If admission fails, check your selection before retrying.

**Inspect and return.** Your character stands inside a gold ring. The sword, shield and armour models appear on the body and on the ground. Daggers, a mace, a shortbow, a staff and a wand also have their own models. Keys have two ground shapes. Boots, the travel coat and the robe change the matching garment when equipped. Other visible objects without a model use amber markers. Turquoise markers stand for figures without a displayed body. **Ansicht → Charakter** shows your height, radius, vision and visibility. To close the details, select **Charakter** again. **Welt verlassen** or Escape without an active target, menu or gesture requests a return to the list. Wait for the list before choosing another character. If a fight prevents departure, wait for the restriction to end.

**Look around.** The camera looks north. Turn the mouse wheel over the world to zoom from 50 to 150 percent. In **Folgen** the gold ring stays in the centre of the area left by docked tools. Drag the ground with the right mouse button or use the arrow keys to pan three metres. Hold Shift to pan 32 metres. In **Frei** zoom about the ground under the pointer until the camera reaches the level edge. Panning leaves your character and destination in place. Characters, hatchlings and items appear at half the former size at the same camera zoom so more terrain fits in view. The side docks use the separate interface scale.

**Play behind walls.** When a front wall hides your character or a nearby walkable ground point, the view trims it to a low base. The map tool still draws the complete edge. A closed wall still stops movement and hides characters behind it.

**Read the map.** Choose **Ansicht → Karte**. Drag its title to the left edge to dock it. The gold dot locates you. If it leaves the map, read your coordinates instead. Right-click inside the map, press Home or choose **Zentrieren** to follow again. Your layout returns on the next visit.

**Read the colours.** Colour is current. Grey shows the last known fixed terrain. A remembered bridge may have changed. Dark fields are unknown or unavailable. Looking around discovers nothing. After switching devices, sign in to the same server with the same character and instance. Give the map time to load your own discoveries. Temporary shared views leave no personal trail. A light grey line in the map tool marks a remembered door position. Its current appearance and controls return when you see it again.

**Connection lost.** The previous scene disappears. Wait for the personal view to return. If recovery fails, sign in again and check your selection. You can also leave during loading. [Move and select targets](#move) once the scene returns.

**Between fixed servers.** Sign in at your saved level. Sign out of the web panel and leave your group before changing servers. Close wizard mode if active and walk within two metres of 17.5 / 15. The crossing can be used during an ordinary fight. Choose **Ansicht → Reisen**. Check **Reisepreis · 1 Kupfer** and choose **Reise bestätigen** to approve the fare. In this fare prompt, **Abbrechen** returns you to the source view with no charge. The source remains available if the destination is full, locked or unreachable before booking. After booking, wait for **Reiseziel erreicht** and the destination view before issuing new commands.

**After a lost connection.** Give the client time to reconnect and verify the original trip. If the client reports **Ankunft unbestätigt**, sign in with the same account at the destination address shown in the entry form. If it reports **Reise unbestätigt**, sign in again at the source. When a paid trip is still pending, the server can issue a fresh arrival permit. Check the confirmed level and your belongings before further actions. Wait for the operator if sign-in is unavailable. Repeating the booking could start a different trip. If the destination remains unreachable, try the source at least 60 seconds after booking. A safe return refunds the fare once. For a persistent issue give the operator both zones and the time. Keep your password and arrival permit private. Movement since the last checkpoint can be lost. An interrupted fight with no recorded victory grants no new reward.

**Groups across zones.** Invite a player on another server using the full character name. Another acceptance may take the last seat. Refresh the group and check the current offer. Vitals from another zone may briefly disappear. They contain no position. Group chat and whispers are live only. If wizard access was revoked and granted again, open a fresh inspection.

**Scheduled maintenance.** The notice gives the deadline in UTC. The game reminds you at five minutes and again in the last minute. Finish a reserved journey with the existing proof. If disconnected, resume before the deadline. Ask for a receipt check if payment is unclear. Avoid placing another order. The affected instance refuses new visits. An unfinished fight ends at the deadline. A reward requires a confirmed victory. After release sign in again and check your location and inventory.

Click open ground to move. After a successful reconnect the same character stands still.

On the account meadow, you can share a spot with other players and walk under the flying dragon. It waits to land until the ground is clear. On the ground it blocks your route. If you see **Weg blockiert**, wait for it to leave and click again.

Your green ring and name remain visible in a crowd. **+2** means two more players share your spot. Click the label and choose a name. The chosen name appears beside yours while you share the same spot. Use **Umgebung** to see everyone nearby. Click outside the list to close it. Click open ground to mark a destination immediately. Your character waits for server confirmation before moving.

[First steps in the village](#first-steps-in-the-village) · [Character and specializations](#character-and-specializations) · [Belongings and equipment](#belongings-and-equipment) · [Group and travel](#group-and-travel) · [Actions and combat](#actions-and-combat) · [Death and rewards](#death-and-rewards) · [Smith and trading](#smith-and-trading) · [Manage game content](#manage-game-content) · [Sessions and character deletion](#sessions-and-character-deletion)

### First steps in the village

**Talk to the cook.** Look for the cook in Alderwell or Clayspear. A yellow exclamation mark identifies an offer. Right-click and choose **Mit dem Koch sprechen**, review the choice and confirm it in the conversation. A grey question mark shows a task in progress. A yellow question mark shows an achieved objective. The cook in the other settlement sees the same run and uses local dialogue. Pin a task from the **Journal**.

**Find a quest area.** Pin the collection objective in **Journal** and open **Karte**. For an unexplored area the map margin gives a broad direction. When you personally explore the search area, a yellow diamond marks known ground. A shared map may show terrain before you see it yourself. The quest keeps its broad direction until then. A personally identified supplier has a yellow outer ring while you still need its find. Red still marks hostility and turquoise marks your selection. Pending finds count when you collect them. Once you have the required amount or abandon the task, its quest hints disappear.

**Deliver or abandon the task.** With ten ears, choose **Abgeben** at the cook in Alderwell or Clayspear and confirm in the conversation. Delivery consumes the ten ears and credits 75 XP and ten copper. To abandon the task, open the **Journal**, choose **Abbruch prüfen** and confirm the displayed decision. Confirmed abandonment clears the ears from that run. If a reply is interrupted, choose **Beleg prüfen**.

**Track the quest.** With eight ears collected and two finds pending, **Journal** shows 8/10. Collect both finds. The pinned objective then shows 10/10 and reminds you to return to a cook. It disappears from **Angeheftet** after delivery.

1. Stand within three metres of the farmer southeast of the start. In **Ansicht → Gespräch**, choose **Mit dem Bauern sprechen**, then **Finde den Bauern annehmen**. Read the preview before **Wahl bestätigen**. **Abbrechen** closes an unconfirmed choice. Reopen the conversation to start again. If an update, lost contact or the 30-second limit ends the offer, open a fresh menu before approving.
2. Reopen the conversation and choose **Mühlenhinweis untersuchen**. A shared clue reaches living, connected group members in the same instance within 30 metres if their current chapter requires it. Confirm your own route. For the letter, collect it in **Beute und Wiederkehr** and choose **Brief übergeben** in **Ansicht → Journal** near the smith west of the start. For the mill route, choose **Hilfe holen** in the journal near the farmer.
3. Browse **Nächste Seite** and **Vorherige Seite** in **Journal**. Current chapters stay on every page. Select **Ziel anheften** and open **Ansicht → Angeheftet** for the compact objective. The pin is available when you sign in again as the same character. You can pin up to 20 active tasks per character. Select a reward when the chapter offers a choice. **Heilplatz beim Bauern nutzen** is available between fights.

**If a reply is missing.** Use **Beleg prüfen** to look up that conversation choice, delivery or restitution. A reconnect of the same character restores this lookup. Read the result and reload **Journal** before making any new choice. An unavailable or missing result needs a fresh view and a check of your possessions before you act.

**Daily tasks and reputation.** Near the farmer choose **Tagesauftrag annehmen** in **Journal**. Gather three new acorns of that run and deliver the ones you carry before midnight UTC. You can hand over some and return with the rest. The reward becomes available after the final delivery and can be claimed once. **Ansicht → Fraktionen** shows reputation, rank, services and your own local warrants. Near the farmer, choose **50 Kupfer zahlen** or **Tagesabschluss einsetzen** for the selected warrant. A settled warrant leaves the earlier reputation effect in place. Review both consequences in the preview when changing sides.

**Continue the adventure.** After claiming the first quest reward, accept **Die Drachenwache** in **Journal**. At the smith open **Werkstatt** and choose **Grundkurs** and **Anleitung lesen**. Gather two ore and one wood. Load the available stock, preview one shortsword and choose **Einheit bestätigen**. Fight the dragon with help, take the reward, accept **Heimkehr** and return to the farmer.

### Character and specializations

**Starting areas in JAdventure.** A human begins on the square in Alderwell and an orc at the fire in Clayspear. Your class may have its own starting point. When you resume, the game uses your last authorized location. If a resident occupies the entrance on your first visit, the server retries briefly and tells you if the point is still occupied.

**Hunting in the starting areas.** Hares and rats can return sooner when more groups or solo characters are actively hunting in their area. A recently released attack or kill counts while you are still on that ground. Taking a quest or standing nearby leaves the schedule unchanged. Wolves and alphas return on fixed timers. A new animal waits briefly before initiating combat and can respond immediately if attacked. Each group counts once. An earlier return stays scheduled after a hunter moves away.

**Improve equipment.** Open **Werkstatt** near an appropriate merchant. Choose the item and its addition or gem. Review the existing and new values and confirm. A dormant addition stays visible on the item. The base remains usable when its prerequisites are met. The sale preview identifies both pieces when you sell a valued weapon with a valued gem.

**Road between the settlements.** Take the road to the exit yourself. Walking and click paths trigger a free crossing. Your group and chat remain available and the destination name appears briefly. If the destination is closed, you stay in the current area and see a notice. Leave the exit area and enter it again once the road reopens.

If a closed or full area turns away an older character without a class, you can still choose a class on your next attempt.

A warrior remains a warrior when switching specialization. Leave combat before changing between unlocked paths. The wizard permission for editing content is separate from the mage class.

**Class.** A character without a class chooses once before entering. Open **Ansicht → Entwicklung** to inspect your class, experience, attributes and free points. Click the path or attribute to step through the choices. With a gold frame around the tool, Tab selects a control, the arrow keys change the selected value or scroll, and Enter activates the focused choice. Use **Punkt vergeben** to confirm one point. The server checks the displayed point balance and level when you confirm. Read the resulting balance before giving out another point.

**Warrior.** In Fähigkeiten use Deckung with a shield and press again to lower it. Deckung halves your movement speed and suspends normal attacks. Choose Offensiv, Defensiv or Ausgeglichen once per second. Select an enemy before Schwerer Schlag or an ally before Bewachen. Additional hostile targets require explicit opt-in.

**Mage.** In Fähigkeiten choose a fireball rank after selecting an enemy. Stand still until release. Control-click on visible ground for Blinzeln or Flammenfeld. Watch the reservation, school restrictions, barrier and spirit timer. The spirit can follow, attack an approved target or wait.

**Priest.** Select yourself or a visible member in range. Under Fähigkeiten check health, remaining protection, pending renewals and removable conditions. Stand still while preparing Grundheilung. A full target still costs mana.

**Rogue.** Build points with Schneller Schnitt before Abschlussstoß. Changing targets keeps the points until combat ends. Sneaking offers no guarantee against nearby guards. Equip a bow and arrows before aiming. Movement cancels an aimed shot.

**Paladin.** Stand still for Handauflegen. Choose an aura again to disable it. Check the recipients and competing protection under Fähigkeiten. Select a different living member for Schutzbund or Opfer des Lichts. With 180 maximum health, keep at least 28 before sacrifice.

**Training.** Outside combat, stand near the farmer and select a path under **Entwicklung**. From level ten choose **Prüfung beginnen**. Read the goal and allow at least one second between moves. For Arkanist start the practice spell with **Abwarten**, then use **Unterbrechen**. Leaving the trainer or losing the visit ends access to the old attempt. Begin again when necessary. Your training and your active path are shown separately. Use **Richtung wechseln** to activate a learned direction. Select **Grundklasse** and confirm to deactivate it. After a successful change, check **Fähigkeiten**. A rank that is gone can no longer be used on key 5. Manage learned equipment sets in **Charakter → Sätze**.

### Belongings and equipment

**Compare equipment.** Select the item in your belongings, shop, buyback, trade, storage, collection or quest delivery preview. Hover over the label of an identified ground find to inspect it before taking it. Read the base, full and usable item levels. The green plus and red minus compare its usable value against your current equipment. Equality has no sign. An unusable piece shows the reason, and a dormant effect shows its conditions and potential. Details list displaced slots and compare values before and after the change. Worn pieces can show repaired values. The grade keeps its own colour.

**Base grade.** Ground finds show their grade once your character identifies them. The same piece has the same grade in your inventory and in trade offers. The order is I · Minderwertig (grey), II · Gewöhnlich (white), III · Ungewöhnlich (green), IV · Selten (blue), V · Episch (silver) and VI · Legendär (gold). You can distinguish the grades by numeral and name alone. Durability and improvements leave the base grade unchanged.

**Pick up.** Click a visible piece or its gold label. Your character approaches it. The number after `#` distinguishes recent instances in this view. It can change after a reconnect. Only a confirmed transfer puts the piece or its quantity in your inventory. If another player gets there first, wait for a new offer. Only gold labels offer pickup. In either meadow, turn the wheel over ↕ to select a piece by number, then click the label.

**Equip.** Open **Ansicht → Inventar**. Point at the tool and select a row by click, wheel or ↑ and ↓. Choose **Anlegen** or press Enter. To put the piece back, open **Ausrüstung**, select it and choose **Ablegen** or Enter. A two-handed weapon returns displaced weapons and shields to the inventory. Other players see visible equipment without your private quantities.

**Store.** Stand near the village smith outside combat. In **Gepäck**, select a piece and choose **Lagern** or L. Open **Lager** with →. Choose **Holen** or Enter. Return with ←. The store holds 80 pieces or stacks. If actions are grey, stop and choose **Neu** or R. Leave the smith and check that the stored rows disappear.

**Drop or destroy.** Every action applies to the whole selected stack. **Boden** or B gives you 30 seconds of priority. Others may then take the piece. It expires after 15 real minutes in total. **Löschen** or Delete permanently destroys it. Check the name, number, quantity and any **Wertvoll!** warning. Only **Ja** or J in the visible question confirms. Escape, a right click or changing tools cancels. Protection, binding or insufficient space can prevent an action.

**After an interruption.** Wait for the original receipt and the current inventory. The receipt may describe an earlier revision. If no receipt is available, check the current location and quantity before trying again. If the automatic receipt check is refused twice, choose **Neu** or press R in the inventory. This requests the original receipt again without repeating the action.

Your account character has 40 main inventory places. Each material stack uses one place. Equipment also contributes to weight. At strength 10, movement slows above 30 kg, sprint stops above 37.5 kg and normal movement stops above 45 kg. A pickup that would exceed 45 kg fails. If the displaced pieces would exceed your inventory space, the equip action fails and your existing equipment stays unchanged.

Each point of strength raises your normal load by 2 kg from a base of 10 kg. The sprint and movement limits rise with it to 125% and 150%. If a strength bonus expires, the new limits apply on your next step. Put heavy materials into storage to lighten your load. Items awaiting buyback weigh nothing until you reclaim them.

**Without a mouse.** Press Ctrl+Tab until a gold frame surrounds the open tool. Ctrl+Shift+Tab goes back. Use Esc to close an open selection and again to release the tool focus.

**Inspect a piece.** Select the row in **Inventar** and choose **Info** or I. Read the quality by name and colour, the mass and the location. Use S to change protection. Unlock a protected stack before dividing or merging it. Esc returns to the list.

**Split and merge.** Choose **Teilen** or T. Set the quantity with + and − or ↑ and ↓. Home and End select the minimum and maximum. Leave at least one unit in the original stack. Press Enter to confirm. For **Bündeln** or M, use ← and → to choose a compatible target. The target keeps its identity. Dragging one stack onto another opens the quantity choice in the source tool.

**Pack a bag.** Equip the bag. Open **Ansicht → Taschen** and use ← or → to choose a worn bag. You can also open **Tasche 2**, **Tasche 3** and **Tasche 4** independently. Choose **Bewegen** or V, select a destination and confirm with Enter. Alternatively drag a piece onto an open bag or the equipped bag row. Drop it on the **Gepäck** header to move it back. A quiver holds arrows only. A bag holds eight entries. Empty it before removing it. Bags cannot go inside other bags. If the inventory changes during a drag, check both locations before trying again.

**Check your load.** Open **Werte** to see places, weight, current limits, strength and its sources. **Effekte** shows active stacks and remaining seconds. At rest these tools refresh together. Use the wheel or ↑ and ↓ to see further lines. When details disappear, stop and choose **Neu** or R.

**Remember equipment.** Under **Kurzbefehle**, choose F1–F12 with ← or → and the item with ↑ or ↓. **Stück** or B binds this copy. **Typ** or T allows a replacement of the same type. The first matching carried or worn piece in identifier order wins. Use the function key, Enter or the key label to equip or remove it. With `--models` use Ctrl+F6 through Ctrl+F8 for these bindings. If the piece is lost or stored, recover it, rebind or choose **Lösen** or Delete. The choice belongs to the character on this device.

**Manage a set.** Visit the farmer out of combat after passing a specialisation trial at level ten or higher. Open **Charakter → Sätze** or point at the character tool and press O. Click the path or use the arrow keys to select it. **Speichern** or S replaces its set with the pieces you wear. Wear at least one piece. **Anlegen** or Enter requests the whole set. Missing or incompatible pieces can prevent the switch. After an interruption use **Neu** at the trainer. **= aktiv** means you wear every saved piece in its saved slot. You may also wear an extra ring in a free slot. O returns to the character.

### Group and travel

**Return from an instance.** Leaving your group while inside its run makes **Instanz verlassen** available under **Ansicht**. You can keep playing or return to your last confirmed entry point. Your binding remains while the run is valid. After success, the run ends when the last characters leave or when the exit deadline expires. Characters still inside return automatically. If you are disconnected, the return happens when you next sign in.

**Private travel.** The first group member to use an entrance to a private map opens the run for the group. Each member becomes bound on their own confirmed entry. Entering alone opens a solo run. If you already have a binding for the map, any authorized entrance takes you back to that run when a seat is available. Another map has its own binding. A character outside the run takes up no seat. A disconnected character keeps their seat for the regular reconnection window.

**Open the tools.** A new account character starts with **Gruppe** at the left and **Chat** below the world. If your saved layout hides both, open either one in **Ansicht** to receive invitations and messages. Closing the tools afterwards keeps delivery active for this visit. Ctrl+Tab moves the gold frame between tools. Tab or Shift+Tab selects a field or button within the group or chat. Use Enter to activate it. Esc cancels composition, leaves the current control and then returns to the world, one step at a time.

**Meet the group.** Choose **Ansicht → Gruppe**. Enter the full character name or right-click an identified player and choose **Einladen …** to fill it in. Confirm in the group tool with **Einladen** or Enter in the name field. Accept within 60 seconds. Select a member and choose **Folgen**. You stop following if you move your own character or lose access to the other member’s position. A blocked route or an exhausted search also ends the order. Choose **Folgen** again when the way clears. Choose a meaning and Shift-click the field for a 15-second pin. Use the numbered diamonds to mark the visible young dragon. A hidden target loses the symbol until you see that same enemy again. Only an explicit mapping effect makes shared terrain permanent. If the member list and follow status disappear after an error, wait for the next update before choosing a member again. Each connected seat shows life, mana where available, stamina, area, combat state and public effects. A positive balance below one appears as `<1`. The current position can still be hidden. A disconnected seat retains its identity but clears the live values. A name copied from the context menu disappears when you lose sight of that player. You may still type a full name. After switching windows, press Shift again to set a marker.

**Join and lead.** Use **Anfragen** with a member’s name to ask to join. **Annehmen** fills a free seat. Check the latest list if another player accepted first. As leader select a member before **Übergeben** or **Entfernen**. On a connection loss return within 30 seconds or use the five-minute reservation that follows. Leaving voluntarily releases your seat.

**Chat.** Open **Ansicht → Chat** independently of **Gruppe**. Read the logging notice. Choose **Gruppe**, **Sagen** for nearby listeners who recognize you, or **Flüstern** with a full name. Press Enter to send. Your own whisper line does not confirm delivery. For **Ignorieren** and **Zulassen**, fill in the character name. System notices remain visible. Messages missed while offline cannot be retrieved. If the queue is full your text stays in the input field. Try sending again later. Use ← or → on the channel selector. You can reopen the logging notice at the top right. Use the wheel or Page Up and Page Down to read all lines. Send up to 500 characters per message and five messages in ten seconds. Changing characters clears the local conversation and all drafts.

**Travel locally.** On the meadow or frontier, approach 17.5 / 15 within two metres and choose **Ansicht → Reisen**. Finish open actions first if the game asks you to wait. Both directions are free on one server. Wait for **Reiseziel erreicht** and the new map before moving. Your group keeps its seats, each figure crosses separately and following ends. You receive your own knowledge of the destination. If the server refuses entry, correct the reason shown and try again. After connection loss, wait for reconnect and check the confirmed map and inventory. For fixed zones see [Desktop account](#desktop-account).

### Actions and combat

A successful taunt can secure the first claim for your group. Provoking the smith in view of a witness can incur a penalty without doing damage. A witness must identify you to report you personally. With Doppelschlag each weapon uses its own damage range. Healing an attacker does not excuse a later attack on the smith.

Keep your main weapon in repair. A paladin’s mace reaches 1.5 metres. When it breaks, a normal swing uses unarmed reach and damage. A stronger healing effect preserves pulses already due when it starts, including those still waiting to be applied. For **Doppelschlag**, repair both weapons. Changing your path or dropping below level 15 removes **Waldläufermarke**, **Lichtbrücke** or **Schutzgelöbnis** for the affected class. When the priest moves out of sight, stay in the group and inside the **Heilkreis** with a clear path to its centre to keep receiving healing.

**Target and focus.** Click a visible figure or a row in **Ansicht → Umgebung**. Choose an overlapping figure with the arrow keys and Enter. Right-click for actions. In the world, Tab and Shift+Tab cycle enemies, S selects your character, Escape clears the target. F sets focus and Shift+F recalls it. Keep **NPC-Schutz an** unless you intend to attack a friendly NPC. You can toggle protection in the action bar. Losing personal sight clears the selection. A shared position alone gives no attack permission.

For recognized settlement animals, the level number is coloured by the difference from your own level. Grey means at least five levels below, green two to four below, yellow within one level, orange two or three above and red at least four above. A red ground ring shows a hostile opponent. Turquoise shows your own selection.

A returning creature stays selectable. Its recovery indicator and life show that it is healing on the way home and protected against hostile actions. At home the indicator disappears. It rests briefly and responds immediately if attacked.

**Timed actions.** Choose **Sprint** before moving. Use 1 to walk and 2 to run. Use 3 for a single strike or hold Space to repeat. Release Space or press X to stop. Changing targets keeps the original strike directed at the original figure. 4 shows a blocking gesture. The trained ability **Deckung** requires a shield. C requests cancellation of a spell or charge. Already resolved damage stands.

**Abilities.** Open **Ansicht → Fähigkeiten**. Check current, maximum and reserved amounts. Filter by name, rank or source. Click **Atemholen 1** to spend ten mana for up to twenty stamina after 400 ms. A worn ring adds a more expensive second rank and a passive bonus. Drag an active rank to the ability button for this session. Missing ranks stay unavailable. Wait five seconds between uses. Both maps pause regeneration while signed out. You can drag a rank onto the shortcut button during cooldown. The button shows the remaining time. Clicking the rank during that time gives feedback without casting. Removing the source cancels the link in progress. Click the filter or use Ctrl+Tab until the tool has a gold frame, then press Tab. Type a name and press Tab again for the first match. Press Enter to use it or Shift+Enter to assign slot 5. Escape leaves the control, then the tool. Press 5 in the world to use the exact bound source. After losing a target, choose another or use S for yourself. Ctrl+click sets a ground aim. Enable **Weitere Gegner treffen** only for intentional additional targets. After a disconnect, wait for the receipt. An unconfirmed action may have succeeded. Check balances before using it again.

**Hit value.** The private hit value reflects the target’s own defence. Shields and redirection can still change the final loss. A critical hit has a text marker. A fireproof opponent can still take physical damage.

**Flee a fight.** You can use an ordinary exit during combat and recovery. An active boss lock and the special return after leaving a group have their own combat restrictions. A refused crossing keeps you in the source area. Once you cross, the opponent stays behind and you lose eligibility for the unfinished encounter. Personal effects such as poison continue after arrival. The combat indicator remains for five seconds after leaving the last fight and each harmful pulse restarts it. To sign out, wait ten seconds after the last combat action. A lost connection leaves your character in the world while fighting, and the client tries to reconnect.

**Enemy responses.** A struck enemy may close in and fight back. Other nearby NPCs can notice the attack. Effective healing and shielding can draw attention. Breaking sight can end pursuit after a delay.

**Boss attempt.** On a sealed frontier the first released attack involves everyone present. Ordinary entry and exit wait for victory or reset. Reconnecting keeps your character in the same attempt. If nobody can fight, a rescue or delayed victory is still possible for fifteen seconds.

**Combat.** Open **Ansicht → Kampfprotokoll**. The **Ereignisse** tab shows phase, weapon recovery and resources. Select a visible NPC to check life and threat. An active boss attempt also shows its phase. Watch the top edge for **Biss!**. **Feuer · harmlos** is a display effect. Click the filter or use Ctrl+Tab until the tool has a gold frame, then press Tab. Enter **Trefferwert** to list personal results. Other players see the public gesture. Escape leaves the field, then the log and finally the tool. Restoring NPC protection interrupts a directed friendly spell even after switching targets. This can also interrupt a subsequent spell.

### Death and rewards

**Collect animal loot.** In the starting areas, your ordinary loot is collected automatically when your bags have room. Switch off **Automatische Abholung** in **Ansicht → Beute und Wiederkehr** if you prefer choosing each claim. Right-click a defeated animal you can identify and choose **Beute ansehen**. Take a single item or choose **Alles nehmen**. **Persönliche Abholung** shows the claims that are still open, even after the body disappears. You can only see your own rewards.

During the accepted hare-ear task, your animal loot can also show a **Questfund**. A pending find counts once collected. **Questgegenstände** in the **Journal** shows the pieces you have actually picked up. Ears use no bag space. The tenth ear clears the outstanding surplus from your personal collection.

**Collect milestone loot.** Open personal loot collection. The displayed time remaining belongs to the character who earned the claim. It runs on other maps and pauses while logged out, choosing a character, or during a server outage. Playing a different character leaves the beneficiary's timer paused. You can collect an outstanding claim after the run ends.

**Acceptance target.** These steps are unavailable in the current game.

After ten seconds you still need to leave combat before returning to the start. In an open dragon fight a priest who effectively helps can offer Rückruf without first attacking.

Death and disconnection preserve an earned share. Permanently deleting the character before settlement forfeits it. For the daily quest, stored acorns count towards the three allowed. Withdraw them before handing them in.

**After death.** Open **Ansicht → Beute und Wiederkehr** and read, accept or decline an offer. If the offer disappears or cannot be checked during a refresh, a message confirms that your choice was not sent. Review any new offer separately. Wait for help or choose the local start after ten seconds if no applicable combat lock prevents the return. Group chat and inspection remain available. Your belongings stay with you. Worn items lose durability. If the list fails to load, refresh before accepting a new offer. If a victory notice is missing after an interruption, check **Beute und Wiederkehr** and your balance.

**Loot rights.** **Beute gesperrt** marks a target claimed by another circle. When your group earns loot rights against an ordinary animal in the starting areas, nearby living connected members can earn a share. Stay in the same area within 30 metres of the defeated animal and outside full protection. The direct distance counts. Effective participation remains valid through death or disconnection. Voluntary flight excludes the character for that attempt. A boss share requires effective participation.

**Experience and weapon practice.** Each eligible player has a personal XP share based on the opponent’s level, their own level and the highest eligible character in their circle. The quest reward stays fixed. The skills tool shows the confirmed practice value for the held weapon family. Effective attacks can increase its value up to the opponent’s learning ceiling.

**Beute.** Open **Ansicht → Beute und Wiederkehr** for your minimum grade, purse, claims and last rewards. Choose Keine Ausrüstung to decline equipment only. A change affects future decisions. Select one item or choose **Bis zu zehn Stück abholen** to collect in batches. Repeat if more remain. Automatic refreshes preserve the reminder while claims remain. The next successful collection updates it. An empty list clears it. Check the list after collecting a single item. Enable automatic collection and keep the tool open, docked or floating. It can run in a background tab while attached to a scene and no other collection request is pending. Check the deadline in UTC. The final day carries a warning. Use Tab or the arrow keys to reach a command. Choose a claim to collect it. Choose the filter row to cycle the minimum quality for future awards. Scroll to the bottom for your past attempts. After a lost reply check the notice and inventory before another collection. Toggle **Automatische Abholung aus** to enable it for the current visit. A lost or refused response pauses automatic collection. Personal active attempts show your recorded contribution and current eligibility.

### Smith and trading

**Local merchant.** Right-click the personally identified merchant in Alderwell or Clayspear and choose **Handel öffnen**. A green plus shows an improvement. A red minus shows a usable downgrade. A red explanation identifies any missing requirement. The item retains its own quality colour. Review the cart warning when shopping for a different character. Arrows are sold in bundles. If confirmation is interrupted, **Buchung prüfen** reads the original receipt.

**Available in account play.** Open the merchant cart, direct exchange and workshop under **Ansicht**.

If the reply is lost, check the receipt before starting more work. A confirmed completion releases the matching materials. An earlier receipt leaves your new work alone.

Withdraw an offer before splitting a stack. If the inventory changed during forging, prepare the unit again. The old reservation ends when the smith detects that change.

Approach the **Dorfschmied** in the account meadow. In **Ansicht → Werkstatt** choose **Dorfschmied ansprechen**, then **Vorstellen**. You see the conversation options available to your character. **Besondere Waren** explains the smith’s work. Open **Handel** to buy. If a conversation option has expired, speak to the smith again.

**Trading.** Stand near the village smith outside combat. Open Handel and load offers. Select each line, set Menge and choose Hinzufügen. Check Warenkorb prüfen for material costs and the final balance. Only Verbindlich buchen confirms the terms. If the offer changes, review the replacement quote and select **Verbindlich buchen** again. After a failed preview, load a fresh quote before confirming. If the outcome is unclear, choose **Buchung prüfen**. This only checks your receipt. Check the result and reload offers before starting another purchase. Select **Entfernen** on a cart line to change it. On a narrow dock use the arrows or scroll to read every line. Ctrl+Tab focuses an open tool and Tab moves through its controls.

If you leave or the smith is attacked, request a fresh preview after combat. Check the receipt for a previous payment before starting a new purchase.

When you see “Simulation pausiert.”, wait for the level to resume before acting again. After a journey, request the receipt again if you were still waiting for an inventory result.

Wait for the server to resolve a pending purchase. Your money and inventory stay reserved. Choose **Buchung prüfen** after reconnecting. If reconnect expires, leave the client open, sign in at the same address with the same account and enter the original character. **Buchung prüfen** then reads the same receipt. After closing the client or explicitly signing out, check inventory and balance at the counter. If the result is unclear, contact the operator before placing another order.

Use client and server with protocol version 3 together. If the greeting fails, check both installations before entering your password. After entry you can stand still and watch others move. A gap can briefly hide the view while the server sends your current surroundings again. If a pickup was interrupted, let the client check the original receipt before acting again.

Before a wizard teleport, refresh the list if the player left and returned. Use client and server from the same build.

**Repeat a preview.** Each new preview replaces the previous one. If you see Geändert, read the quantities, materials and balance again before confirming. Another buyer can still take the last unit. If you see Buchung unklar, select **Buchung prüfen** first. After the result choose **Angebote laden und leeren** before selecting again. While Handelsbuchung ausstehend is shown, your last bag remains visible. If the contents change, the view may pause until settlement. Wait before opening inventory details.

**Buyback.** Reload Handel at the same merchant with the selling character. Select the buyback line for the full listed remainder. Check the UTC expiry and original payment. Units added to ordinary stock are unavailable for personal return.

At the local merchants, the deadline is 60 minutes from the confirmed sale. Return with the same character to the original merchant. The actual proceeds still determine the price after a restart. If the preview identifies a removable stone, remove it before selling.

**Direct trade.** If the exchange changes during selection, select the piece again or explicitly choose **Ohne Stück anbieten**. Both players open Spielertausch nearby outside combat. Invite by full character name. Select an item and amount or clear the item, enter copper and replace your offer. Read both sides before confirming. An empty side means a gift. After any change both players must approve again. Refresh keeps your selected item if still available. If it disappears, choose another explicitly. Finish or cancel workshop orders to release reserved items. A message headed Letzter abgeschlossener Tausch describes a previous transaction. Use **Tauschbeleg prüfen** after a lost reply. It reads the original agreement and revision after reconnecting or after fresh sign-in at the same address with the same account and character in the open client. Use **Tausch abbrechen** to release an open agreement.

Stay outside combat within two metres of the village smith. Choose **Werkstatt laden**, **Grundkurs beginnen**, then **Anleitung lesen**. Reload the workshop after a confirmed step. Gather ore, wood, crystal or herbs. For the forge, select a recipe, any required target piece and the number of units. Choose **Einheit vorbereiten**. Read the materials, quantities and condition, then choose **Einheit bestätigen**. Approve a separate preview for each unit. Choose **Abbrechen** and wait for confirmation when interrupting work. If the cancellation is refused, work continues. On an uncertain result choose **Abschluss prüfen**. The original task remains selected after reconnection. The workshop lists confirmed profession results and finished forge units separately. Repair costs one ore. One crystal adds five strength to a sword at the same quality. Salvage destroys enhancements.

### Manage game content

**Acceptance target.** These steps are unavailable in the current game.

In the wizard window open Spielinhalte. Enter a lowercase identifier, property, type and value. Press Eintrag prüfen und vormerken. To derive another NPC change its identifier, use the original as Grundtyp and choose INHERIT. Inspect the displayed origin and uses.

**Configure the smith.** Choose NPC, identifier `werkstatt`, field `kraft`, INTEGER, SET, value 5 and Java-Verhalten `org.jadv.server.Smith@2`. For example, enter `range=4,grade=1`. Range is 1–10 metres, grade is 0–3 from neutral to friendly III. A stricter grade can exclude new visitors. Omitted values come from the closest compatible parent, then defaults 3 and 0. Check the named field on error. Publish the checked draft for new activations. Existing smiths keep their version. A bare Smith class refers to a version 1 template. Only a versioned choice on this NPC activates its overrides. Existing templates and items called `werkstatt` leave the built-in version 2 and its defaults unchanged.

In Spielinhalte load Regeln und Abhängigkeiten. Edit the named fields and select Regelpaket prüfen. A message such as class.mage identifies the missing or incompatible weapon. Correct the field before proceeding.

In Spielinhalte choose Testfiguren erproben. For a local copy use Lokale Kopie schreiben. The file is .jadventure/spielinhalt.json in your home directory. Choose Lokale Kopie vergleichen before selecting Vergleich als Entwurf übernehmen. Publication is a separate action. During upload **Lokale Kopie vergleichen** is disabled. After a failure start the comparison again.

In Spielinhalte check the draft and select Geprüften Entwurf für neue Vorgänge aktivieren. To restore an earlier revision, enter its number, load it as a draft, check it and activate again. Existing quest rewards stay unchanged.

### Sessions and character deletion

Check the address and certificate on failure. Use a matching client and server for a version error. The last ten successful addresses are kept in `~/.jadventure/servers.txt`. Remove the file while the application is closed to forget them. No password is stored there.

When you sign in to the game a second time with the same account, choose **Abbrechen** to keep playing in the previous window or **Sitzung übernehmen** to end that session. After a disconnect, wait up to 30 seconds for **Verbindung wiederhergestellt**. After expiry, takeover or administrative logout, sign in again. If a password change was interrupted, try the new password first. The client never resends the change.

If two game windows sign in together, only one receives control directly. Check which window is active before accepting a takeover. Browser sessions can stay open. If a password changes while you sign in, retry with the current password. If the service is busy, wait a moment before retrying.

[Manage characters](#desktop-account)

## Arrange tools
<!-- doc: id=dock.task kind=task audience=user -->
<!-- relates: JADV-44 JADV-45 JADV-83 JADV-88 -->

Your first single launch fills the screen without a border. Press Alt+Enter to switch to a resizable window and back. A paired launch opens two windows and preserves the single-window settings.

Open **Drachenwiese → Robin**. On the meadow **Charakter** and **Ereignisse** show the name and current message. Use **Karte** to move. **Umgebung** lists actors. **Inventar** and **Ausrüstung** manage your finds. Other tools may be empty.

1. Open **Ansicht**. Choose **Charakter**, **Inventar**, **Ausrüstung**, **Umgebung**, **Ereignisse** with system messages, **Karte**, **Fähigkeiten**, **Journal**, **Taschen**, **Effekte**, **Werte** or **Kurzbefehle**. Use the pointer or Tab, ↑ and ↓ in the menu and Enter. Selecting an entry marked ✓ again closes that tab.
2. **Inventar** and **Ausrüstung** share the right side. Use **›** to cycle tabs. Drag the active title into the centre to detach it. Release it near the left, right or bottom edge to dock. Drop it on another title to join that group. The menu bar stays clear.
3. Use the lower right grip for floating or left-docked groups, the lower left grip for right-docked groups and the top centre **↕** grip for bottom groups. Drag inward to enlarge a dock. **%** cycles through 100%, 75%, 50% and 30% opacity. Translucent tools still intercept clicks. Use **−** and **+** to collapse and expand the group. **×** closes the current tab. Reopen it under **Ansicht**.
4. Under **Oberfläche**, use **UI −** and **UI +** to scale the controls in steps of 25 percentage points between 75% and 200%. Small windows limit the effective scale and temporarily collapse groups when space runs out. Camera settings stay the same. **Standardlayout** restores the tool arrangement for this profile.

**Model detail.** Choose **Oberfläche → Modellqualität** to cycle **Hoch**, **Ausgewogen** and **Einfach**. Hoch keeps details longer as the figure shrinks on screen. Einfach shows the simpler shape earlier. The choice carries to the next start. Your figure, the selected opponent and the character preview use full detail.

**Animation quality.** Choose **Oberfläche → Animationsqualität** to cycle **Hoch**, **Ausgewogen** and **Einfach**. Hoch updates nearby poses more often. Einfach samples distant background figures less often. Your character, the selected visible target and visible warning phases keep the highest cadence. The setting is independent of model detail. Travel, action changes and warning timing follow the confirmed world in every profile.

**Adaptive graphics.** Choose **Oberfläche → Grafikautomatik** to switch between adaptive and fixed profiles. Automation treats your model and animation choices as ceilings. Both default to **Ausgewogen** with a 60 FPS render target. Under **Ansicht → Grafikdiagnose**, see the selected and effective profiles, render intervals, likely cause and last adjustment. Missing evidence reads **unbekannt**. The diagnosis does not measure monitor presentation. Your two preferences apply again when you restart.

Escape first closes a menu or cancels a drag. Otherwise you return to profile selection. Arrange **Mira** differently, then open **Robin** again. Robin’s layout is preserved. If needed, [check local settings](OPERATIONS.md#start).

## Wizard mode
<!-- doc: id=wizard.task kind=task audience=user -->
<!-- relates: JADV-59 JADV-60 JADV-61 JADV-62 JADV-63 JADV-64 -->

Enter the world with a wizard account and choose **Oberfläche → Magierkarte** or press **F10**. The game continues while the map has focus. With one display, the windows open side by side where space permits. With a second display, the map uses a reachable position there. Closing the map restores the earlier game mode after a temporary split.

Select an entity row to centre the map and see the technical identifier, coordinates and any remaining refill time. Scroll the list to reach further entries. **Übersicht** shows all received actors and objects, including ones hidden from your character. Click the map or use the arrow keys to move its camera. Scroll the map or use **+** and **−** to zoom. **Bereich** reads terrain around the centre and **Home** centres a detailed view on the character's entry position. **Gesamtsicht** explicitly loads every terrain region and shows a running count. **Aktualisieren** requests fresh actor and object rows. Your personal exploration map retains its own knowledge.

Close the map with **Schließen**, **Esc**, **F10**, or the title-bar close control. The local window position and camera are saved per character. Loss of access or leaving the world closes the map and clears the inspection.

**Interventions.** Select the player, dragon, ground piece or vacant site in the entity list and open **Eingriffe**. You can choose **Stück erzeugen** without selecting an entity. For a teleport, relocation or creation, click the map to set the destination. Use **Bereich** and zoom in to select a cell precisely. The destination marker remains separate from the source and camera. For creation or a type change, use either side of the type row to cycle through the catalogue.

Choose **Prüfen** and check the operation, source identifier, destination and type. Choose **Bestätigen** to send it once. Wait for the confirmation or refusal beneath the map. The entity list refreshes from the server. After an unconfirmed reply, check the fresh list before proposing another change. To select a different source, use **Eingriffe** to return to the entity list.

**Editing terrain.** Open **Gelände** in the wizard window. Check the target, its uses, dimensions and base version. In Grenzland the bridge part uses local columns 0–3 and rows 0–2 at both crossings. **Karte** overlays individual fields. **Künftiges Level** changes the future definition. **Laufende Instanz** changes current play. A restart continues this instance.

Choose a brush, then click one field or drag a rectangle. Its yellow outline is your draft. Use the arrow keys to pan and the mouse wheel to zoom. **Rückgängig**, **Wiederholen** and **Verwerfen** affect the draft. Enter a description and choose **Prüfen**. Check the server comparison and move occupants away if needed. **Übernehmen** explicitly submits the checked draft for validation and storage. Wait for the confirmation with its new version. A conflict preserves the draft so you can correct it or use **Neu laden** and work from a fresh base.

Enter a **Version** and select **Vergleichen**. Check the scope, author, UTC time, reason and highlighted fields. Hover over a changed field to see its before and after values. For an empty draft on that scope, choose **Wiederherstellung vormerken**, enter a reason, then check and explicitly apply it. A confirmed restoration creates a new version. An overlapping later change or a current occupant can prevent restoration.

On closing or switching away from a modified draft, choose **Weiterarbeiten** or **Verwerfen**. Loss of access or leaving the visit clears the draft and history immediately.

**Custom terrain.** In **Gelände**, choose **Palette**. Enter a type ID such as swamp, name, description and base colour such as #526e3b. Keep the ID to publish another immutable version. Choose **Begehbar** and **Sichtdurchlässig** independently. Enter stride speed as a percentage and decorative height in centimetres.

For a texture, enter the path of a PNG whose use, transfer and local storage you can authorise. Enter its origin and confirm those rights. PNGs allow 8–256 pixels per side, up to 64 KiB, eight-bit RGB or RGBA without interlacing or extra metadata. Choose **Vorschau** to validate and preview the colour or image. Choose **Veröffentlichen** to submit that exact preview. The version can be selected once the server confirms it.

Select a version in the list and choose **Als Pinsel**. Paint only the intended fields and use **Prüfen** and **Übernehmen** in the terrain workbench. **Vorlage** copies the selected properties to the form for another version. Add new image evidence if you select a file. Earlier placements keep their own versions. If you have unfinished form edits, returning to the terrain or choosing **Als Pinsel** asks whether to keep working or discard the form. A confirmed publication waits for the server response. Privileged previews are held in memory while the palette is open. The game loads the image while the field is visible and shows the base colour when the image is unavailable. The exploration map uses the corresponding version’s base colour. Use the terrain comparison to restore a placement.

### Edit game content
<!-- doc: id=studio.content.task kind=task audience=user -->
<!-- relates: JADV-125 JADV-126 JADV-127 JADV-128 -->

In the starting area, open **Inhalte** from the wizard map. **Katalog** lists definitions. Choose a row or **Neue Definition** and scroll the right-hand form for all fields. Click a choice to cycle its allowed values. **Basis** and **Bezug** open a linked definition. Check the effective field and uses below the list. Choose **Definition prüfen** to keep a valid edit in your draft.

In **Verbundregeln**, scroll through the linked quest, faction, class, encounter, loot, trade and recipe fields. Submit the whole form with **Verbund prüfen**. The server reports the blocking field. Correct it or reset the form to the previous checked values. **Rückgängig** and **Wiederholen** move through checked entries and rules. **Verwerfen** reloads the active revision after confirmation.

Under **Vorschau / Datei**, give a synthetic UTC instant in milliseconds and a seed. **Vorschau** shows sample dialogue, prices and loot for fictional visitors. Run it again with the same draft and inputs to reproduce the result. **Datei anlegen** writes `jme/spielinhalt.json` in your account profile. Move any existing file aside first. With a reviewed data package at that path, choose **Datei vergleichen** and inspect the changed keys. **Als Entwurf übernehmen** is available after a complete comparison at your draft's base revision.

Use **Aktivieren** and confirm the displayed base to release validated content for future activity. If the server detects a conflict, keep or export the draft and review it against the current revision. To restore an earlier revision, enter its number and choose **Revision als Entwurf laden**. Inspect and activate it to obtain a new revision. Closing with unsaved changes asks whether to keep working or discard them. Losing the wizard grant closes the studio and discards its draft immediately.

## After restart
<!-- doc: id=restart.task kind=task audience=user -->
<!-- relates: JADV-43 JADV-66 JADV-72 JADV-73 -->

**Acceptance target.** These steps are unavailable in the current game.

If a connection drops during pickup or equipment changes, automatic resume asks for the original receipt. **Bestätigt** shows the inventory revision recorded for that original action. Your current inventory may have changed. **Kein Beleg. Inventar prüfen.** means the server supplied no receipt. Check the current inventory and equipment before acting.

If you see **Speicherung unterbrochen.** or **Simulation pausiert.**, wait for the connection to recover. When a confirmation is missing, check your current inventory before acting again. A repeated action with a new key is a new request.

After a server restart, log in again and select your existing character. A confirmed pickup survives a game server crash. Exploration and normal movement since the last successful save can be missing. If you see an unexpected older inventory, tell the operator which character and time were affected before repeating the action.

If the web page reports “Dienst nicht verfügbar” (HTTP 503), wait a moment before signing in again. If a change was in progress, check the last saved state first. Repeated failures should be reported to the operator without sending a password or session key.

---

[Guide index](README.md) · [![UK](images/uk.png) English](USER_GUIDE.md) · [![DE](images/de.png) Deutsch](USER_GUIDE_de.md)
