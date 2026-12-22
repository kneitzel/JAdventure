[![UK](images/uk.png) English](USER_GUIDE.md) · [![DE](images/de.png) Deutsch](USER_GUIDE_de.md) · [Guide index](README.md)

# Playing JAdventure

Try one round with two windows. The German labels below match the application. [Installation](OPERATIONS.md#installation) · [Review checklist](ACCEPTANCE.md)

## Contents

1. [Enter](#enter)
2. [Move](#move)
3. [Equip](#equip)
4. [Resume](#resume)
5. [World editor](#world-editor)
6. [Part editor](#part-editor)

## Enter
<!-- doc: id=arrival.task kind=task audience=user -->
<!-- relates: JADV-06 JADV-07 JADV-20 -->

Open [Zu zweit.command](../Zu%20zweit.command). Robin wears green and Mira wears plum. Check the name at the top right and the bright ring under the actor you control. If the windows overlap, move them apart. “2 von 2 online” means both profiles are present. For one player use [Spielen.command](../Spielen.command), choose an available name and click **Welt betreten**. Leave the local address as supplied.

## Move
<!-- doc: id=travel.task kind=task audience=user -->
<!-- relates: JADV-08 JADV-09 JADV-10 JADV-11 JADV-12 JADV-13 JADV-28 JADV-30 -->

Click open ground behind the rocks. Your actor finds a path to the marker. Click again to redirect. Water is impassable. “Ziel nicht erreichbar” means the destination is invalid. If the dragon or player blocks a narrow gap, wait for a detour or click somewhere else. Use the wheel or **− / +** to zoom out and locate distant items.

| Key | Button | Result |
| --- | --- | --- |
| 1 | Gehen | Walk to the target |
| 2 | Laufen | Run, including partway through a walk |
| 3 | Angriff | Punch or swing the equipped sword |
| 4 | Blocken | Defend with shield, blade or arms |

With no target you see a short gait preview. Gestures pause travel briefly and do no damage. Even a flying dragon occupies the space below its body. The fire is harmless.

**Mill road.** Run [Muehlenweg.command](../Muehlenweg.command) to start both players in a fresh game. The level title shows the variant. Head right. If the empty road refuses a destination, click farther along it to go around the barrier. Cross on the wooden bridge to collect the shield. [Compare both variants](ACCEPTANCE.md#p9-mill-road).

## Equip
<!-- doc: id=gear.task kind=task audience=user -->
<!-- relates: JADV-14 JADV-15 JADV-16 JADV-18 JADV-19 JADV-25 JADV-27 -->

1. Click **Einhandschwert** near the rocks or its label. Wait for it to appear under **Inventar**. Choose **Anlegen**. The second player can now see the sword.
2. Collect **Schild** by the trees and equip it. Try **Blocken**. Collect and equip **Brustrüstung** and **Beinrüstung** independently.
3. Pick up **Zweihandschwert** beyond the pond. Equip it. The short sword and shield return to your private inventory. Select **Ablegen** on either hand to put the greatsword away once. Both armour pieces stay on.

![One sword in both slots and two items in the backpack](images/zweihand.png)

## Resume
<!-- doc: id=resume.task kind=task audience=user -->
<!-- relates: JADV-06 JADV-07 JADV-14 JADV-15 JADV-17 JADV-29 -->

Each default offer appears once. **Ablegen** returns it to its owner. Another player may own it even when offline. **Abmelden** returns to profile selection. Close both windows to end a joint launch. Starting again with the same save restores possessions and positions. For a repeatable round use a [fresh world](OPERATIONS.md#fresh-world).

**Two identical shields.** A server may offer replacements. A new copy appears at the original point even if you still own the first. Scroll in the inventory and choose the desired row. Numbers distinguish copies you own and can change when a copy is added. Hover over the name for its permanent ID. Equipping the second shield returns the first to your backpack. At “Inventar voll” the item stays on the ground.

## World editor
<!-- doc: id=editor.task kind=task audience=user -->
<!-- relates: JADV-28 JADV-30 JADV-31 JADV-32 JADV-33 -->

Open [Editor.command](../Editor.command) to start with a copy of the mill road. **Öffnen** loads an existing world. Save a copy first if you want to keep the original.

![Editor showing the part palette, the bridge and active level](images/world-editor.png)

1. Select **Neue Karte** to enter a map ID, initial part, columns and rows in **parts**, a level ID and a title. Use lowercase letters, digits and hyphens for the IDs. Click the three starting locations in the order shown below the map. **＋ Neu** in the level panel adds another level to an existing map.
2. Select a thumbnail and click one or more slots. The palette shows compatible parts from this file. **Raster** toggles the grid. Zoom with **+** and **−**. Click the percentage to fit. Changes to terrain affect every level on the same map.
3. Choose the active level on the right. Click a name and then a destination. **Fundstelle** places a collectible. Choose its type and leave seconds empty for a single offer or give a positive whole number. **Gegenstand** places a fixed object. Clear **Im Spiel sichtbar** and keep **Blockiert den Weg** checked for an invisible barrier. The editor outlines it with a dashed circle.
4. **Esc** returns to selection. Drag a marker to another cell or click the pencil to edit precise X/Y values. The cross removes a site or fixed object. Use the curved arrows to undo or redo.
5. Check the message below the workspace. A blocked start or missing placement prevents saving the whole document. Correct the indicated level and choose **Speichern**. The first save of the template asks for a new filename. **Speichern unter** switches to the saved copy. [Start a game with your world](OPERATIONS.md#start).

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

---

[Guide index](README.md) · [![UK](images/uk.png) English](USER_GUIDE.md) · [![DE](images/de.png) Deutsch](USER_GUIDE_de.md)
