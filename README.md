[![UK](docs/images/uk.png) English](README.md) · [![DE](docs/images/de.png) Deutsch](README_de.md) · [Guide index](docs/README.md)

# JAdventure · Drachenwiese

**Private build · 27 December 2026.** Play as **Robin** or **Mira** without an account. Choose **Drachenwiese**, walk around the pond and [equip your character](docs/USER_GUIDE.md#equip). In a shared game you both see the same shield. The first to pick it up keeps it. Each character has a private inventory and a separate [tool layout](docs/USER_GUIDE.md#arrange-tools).

Choose **Kontoabenteuer** to [sign in and manage characters](docs/USER_GUIDE.md#desktop-account), try on clothes and enter the world. [Move and select targets](docs/USER_GUIDE.md#move). Watch for the dragon’s bite warning. Open [your inventory](docs/USER_GUIDE.md#belongings-and-equipment) to equip, store or drop pieces, split stacks and pack bags. Bind equipment to a key and check active effects under **Ansicht**. [Controls](docs/USER_GUIDE.md#enter) · [Acceptance steps](docs/ACCEPTANCE.md#p18-jme) · [Evidence and limits](docs/VERIFICATION.md#limits)

## Start a standalone build

If you have a private game archive for your platform, extract it and start the included application. The same game supports account play and a paired local meadow. [Install and start](docs/OPERATIONS.md#installation)

## Start on macOS

Use a graphical desktop with OpenGL, JDK 25 and Python 3.11 or later. Follow [installation](docs/OPERATIONS.md#installation) for the selected Temurin and run from the project root. The first build needs network access.

```sh
./mvnw -B -ntp -pl client,server -am clean package
./Spielen.command
```

**Play together.** Close the single launch first. Open [Zu zweit.command](Zu%20zweit.command) for both profiles on one local meadow. **Welt verlassen** returns to profile selection. Close both windows to stop the server. Your game stays in `saves/` by default. [Launch options and backup](docs/OPERATIONS.md#start)

**Fresh examples.** [Nachschub.command](Nachschub.command) and [Muehlenweg.command](Muehlenweg.command) each start two windows with a [temporary save](docs/OPERATIONS.md#fresh-world).

**Own model.** [Try a tunic](docs/DEVELOPMENT.md#edit-a-colour-without-rebuilding) in one window with `--models`. F7 restores the packaged artwork.

**Former window layouts.** The prompt defaults to **Behalten**. [Your choice and future prompts](docs/USER_GUIDE.md#enter) apply to this OS user profile.

**World projects.** Create or open an authoring project in the standalone world editor. [Edit local world projects](docs/OPERATIONS.md#edit-local-world-projects)

**Separate programs.** Open [Editor.command](Editor.command) to [edit local worlds](docs/USER_GUIDE.md#world-editor). For the browser, [start the account server](docs/OPERATIONS.md#database-profiles) separately and change the initial password at `http://127.0.0.1:8788/`.

[Guides](docs/README.md) · [Build and checks](docs/DEVELOPMENT.md#build) · [Rights and notices](docs/RIGHTS.md)

---

[Guide index](docs/README.md) · [![UK](docs/images/uk.png) English](README.md) · [![DE](docs/images/de.png) Deutsch](README_de.md)
