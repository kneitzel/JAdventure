[![UK](docs/images/uk.png) English](README.md) · [![DE](docs/images/de.png) Deutsch](README_de.md) · [Guide index](docs/README.md)

# JAdventure · Drachenwiese

**Your first adventure.** Choose a permanent class, meet the farmer and take a personal route through the shared meadow. [Village walkthrough](docs/USER_GUIDE.md#first-steps-in-the-village) · [Verification and limits](docs/VERIFICATION.md#limits) · [Local rehearsal](docs/ACCEPTANCE.md#p129-complete-local-rehearsal)

In account games the server controls visibility, remembers exploration and supports shared starts. With the wizard role, open [wizard mode](docs/USER_GUIDE.md#wizard-mode) for the online editor, terrain versions and [image requirements](docs/RIGHTS.md).

In the meadow, use **Ansicht** to [arrange the tool windows](docs/USER_GUIDE.md#arrange-tools). The screenshots below show the earlier fixed panel.

For a private test, [start the account server](docs/OPERATIONS.md#database-profiles) in a terminal and change the initial password at `http://127.0.0.1:8788/`. [Combined check](docs/ACCEPTANCE.md#p31-account-world).

For server administration see [monitoring and restore](docs/OPERATIONS.md#monitoring-and-restore), the [local limits](docs/VERIFICATION.md#limits) and the [combined check](docs/ACCEPTANCE.md#p61-local-operation).

Open the app directly for [account login](docs/USER_GUIDE.md#desktop-account). Use `Spielen.command` for the local meadow.

Operators can also [prepare database storage](docs/OPERATIONS.md#database-profiles). Choose **Spielfiguren → Neue Figur**, then select **Welt betreten**. Your character, position and equipment belong to that server. The two local test profiles use separate files.

**Local meadow.** Two players, five shared items and a dragon that can block your path even in flight. One local Java server decides who owns the shield. Each JavaFX window draws its own 3D view.

**Testing the game?** Start with the [game and account checks](docs/ACCEPTANCE.md). For the two-handed sword, jump to [P5](docs/ACCEPTANCE.md#p5-gear-and-reconnect) and compare the two windows. [Decisions and assumptions](docs/ASSUMPTIONS.md) distinguish agreed rules from implementation choices.

![Robin and Mira with the five items and the dragon](docs/images/drachenwiese.png)

**Build your own world.** Open [Editor.command](Editor.command) after setup. Choose a tile on the left, paint the map and set the start points on the right. [Edit and save a level](docs/USER_GUIDE.md#world-editor).

**Design a part.** Under **Bauteile**, click **＋ Neu**. Paint a stream, bridge it and place a collectible on the bank. [Part editor](docs/USER_GUIDE.md#part-editor).

**Try the mill road.** After building, open [Muehlenweg.command](Muehlenweg.command). Walk east along the path and watch Robin detour around an invisible barrier. Close both windows and run `./Muehlenweg.command frei` to walk straight through on the [same map](docs/examples/muehlenweg.json).

**Try respawn.** After setup open [Nachschub.command](Nachschub.command). Both windows join a fresh temporary world on port 8877. Collect the western shield twice, three seconds apart. The eastern one appears once. [Compare both copies](docs/ACCEPTANCE.md#p8-respawn).

## Start on macOS

Use a graphical session with 3D support and Eclipse Temurin 25.0.5.1+2 for Apple Silicon. For first-time setup run `bash scripts/install-temurin` from the project directory. See [installation](docs/OPERATIONS.md#installation). In Finder open [Zu zweit.command](Zu%20zweit.command) for both players or [Spielen.command](Spielen.command) to choose one. The first source build needs network access. The game UI is German. The two test profiles have no password. Keep the server on this Mac.

Click the ground to move, then click an item and select **Anlegen** to equip it. Keep the terminal open. Close both game windows to stop the server. Progress lives in `saves/`. For a repeatable test use a [separate save](docs/OPERATIONS.md#fresh-world).

[Play](docs/USER_GUIDE.md) · [Install and operate](docs/OPERATIONS.md) · [Understand the rules](docs/SPECIFICATION.md) · [Change a map or model](docs/DEVELOPMENT.md)

[Third-party notices and rights review](docs/RIGHTS.md)

---

[Guide index](docs/README.md) · [![UK](docs/images/uk.png) English](README.md) · [![DE](docs/images/de.png) Deutsch](README_de.md)
