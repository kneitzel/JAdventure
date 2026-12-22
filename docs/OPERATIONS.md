[![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md) · [Guide index](README.md)

# Operations manual

Run commands in the JAdventure directory with `pom.xml` and `Spielen.command`. One trusted Mac hosts a headless server and up to two local windows. Keep the port private. Neither a profile name nor a blocked browser Origin is authentication.

The [third-party notices](RIGHTS.md) apply to test packages too. The tested app includes its desktop libraries. Homebrew is unnecessary for running it. Keep both app and server local pending separate clearance.

## Contents

1. [Installation](#installation)
2. [Start](#start)
3. [Separate processes](#separate-processes)
4. [Fresh world](#fresh-world)
5. [Health check](#health-check)
6. [Save and recovery](#save-and-recovery)
7. [Troubleshooting](#troubleshooting)

## Installation
<!-- doc: id=install.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-20 -->

1. Unpack into a writable folder outside any existing installation. Keep hidden `.mvn/` and the whole server directory. Tested baseline is macOS 27.2.1 arm64, Eclipse Temurin 25.0.5.1+2, JavaFX 27.0.1.1 and Quarkus 3.40.2.1. Use a graphical session with JavaFX 3D support for the client. The server requires no display.
2. From the source checkout run the [installer](../scripts/install-temurin). On first use it downloads the pinned macOS arm64 JDK from Eclipse Adoptium and checks SHA-256 and the code signature. It installs under `~/.local/share/jadventure/temurin-25.0.5.1+2` without changing the system JDK. For a separate copy set `JADV_JAVA_HOME` to its `Contents/Home` and skip the installer. Source the selector in every terminal where you run Java directly.

```sh
bash scripts/install-temurin
. .mvn/temurin.sh
./mvnw -version
java -version
jpackage --version
```

Expect Eclipse Adoptium in the Maven output, Temurin 25.0.5.1+2 in the Java output and version 25.0.5.1 for jpackage. If a custom selection fails, check `JADV_JAVA_HOME` or unset it. To revert the local installation move only the dedicated JDK directory aside and open a fresh terminal. For the **built package**, check both paths below. The application includes its JavaFX runtime. The server launcher still needs the installed JDK. For **source only**, run the [build](DEVELOPMENT.md#build) first. Maven downloads dependencies during the first online build. No separate database, Maven installation or JavaFX SDK is required.

```sh
test -f server/target/quarkus-app/quarkus-run.jar && echo "Server OK"
test -x client/target/app/JAdventure.app/Contents/MacOS/JAdventure && echo "Client OK"
```

If extraction lost executable bits, restore them on trusted source files with `chmod +x mvnw Spielen.command "Zu zweit.command" scripts/check-play scripts/check-no-brew`. If the application bundle was damaged, rebuild from source. Keep macOS security checks enabled.

## Start
<!-- doc: id=startup.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-07 JADV-20 JADV-33 JADV-34 JADV-35 JADV-36 -->

Open [Spielen.command](../Spielen.command) for profile selection or [Zu zweit.command](../Zu%20zweit.command) for automatic Robin and Mira login. Equivalent terminal command below. Choose only one launcher per world.

```sh
./Spielen.command --two
```

The launcher changes to its own directory, builds missing artifacts or replaces an image with a missing or outdated Temurin notice, starts the server and waits up to about 15 seconds for `Listening on:`. Keep the terminal open. The server log is a temporary `jadventure.*` file in the system temp directory. The launcher prints and deletes that log on exit. Signing out leaves the client open. Close all windows launched together to stop the server. Separately opened clients do not extend the launcher’s lifetime.

**Editor.** Open [Editor.command](../Editor.command) after installation. It launches the desktop app in `--editor` mode with the [mill road template](examples/muehlenweg.json). It builds a missing editor image. Rebuild explicitly after a source update. No live server is required for editing. Choose **Speichern unter** and keep trusted worlds separate from saves. For example, save `welt.json` in the project directory and keep the level key `gesperrt`. The first command reopens it. After closing the editor, use the second for a test game with a fresh save.

```sh
./Editor.command welt.json
JADV_WORLD="$PWD/welt.json" JADV_LEVEL=gesperrt JADV_PORT=8878 \
  JADV_SAVE="$(mktemp -d)" ./Spielen.command --two
```

For a new level replace `gesperrt` with its ID. Only one editor should write a file at a time. Back up the JSON before overwriting. Restore the earlier file to resume an unchanged game. If saving fails, keep the editor open, check the status message and try a writable local folder. See [editor controls](USER_GUIDE.md#world-editor).

**Updating the part editor.** Stop the server and back up the world and save separately. Run `./mvnw clean verify` to rebuild both applications. Existing schema 1 parts still load. Use matching builds for files with optional `items`. Open a copy in the editor and try it with a fresh save when the resolved level changes.

## Separate processes
<!-- doc: id=separate.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-07 JADV-20 -->

For persistent logs and independent clients start the server in terminal A. Wait for `Listening on: http://127.0.0.1:8787`. Keep this terminal available for Ctrl+C. The directory is relative to the process working directory unless an absolute path is given.

```sh
mkdir -p saves
java "-Djadv.save=$PWD/saves" -Dquarkus.http.port=8787 \
  -jar server/target/quarkus-app/quarkus-run.jar 2>&1 | tee -a saves/server.log
```

In terminal B, open one or both clients. Omit `--player` for manual selection. An extra window cannot control an occupied name. After work, close the clients, then interrupt the server in terminal A. Look for `server stopped`.

```sh
open -n client/target/app/JAdventure.app --args --server=ws://127.0.0.1:8787 --player=Robin
open -n client/target/app/JAdventure.app --args --server=ws://127.0.0.1:8787 --player=Mira
```

| Setting | Default | Scope |
| --- | --- | --- |
| `JADV_PORT` / `-Dquarkus.http.port` | 8787 | Launcher / server. Update the client URL when starting separately. |
| `JADV_SAVE` / `-Djadv.save` | `saves` | Launcher / server. Use one directory per world. |
| `-Djadv.seed` | 1937 | Server. Starting value for dragon movement. |
| `-Djadv.spawns` | bundled | Server. Local JSON file replacing all spawn definitions. |
| `-Djadv.models` | — | Client JVM. [Local art override](DEVELOPMENT.md#edit-a-colour-without-rebuilding). |
| `JADV_TEST_PORT` | 18787 | Only [check-play](../scripts/check-play). |

## Fresh world
<!-- doc: id=sandbox.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-08 JADV-14 JADV-17 JADV-25 JADV-27 JADV-28 JADV-29 JADV-30 -->

Run this for each isolated test. Keep the printed directory if you intend to resume. After stopping, reuse the same command line starting with `JADV_SAVE` in the same shell to resume. Create another directory for a reset. Do not remove your normal save.

```sh
world=$(mktemp -d)
echo "$world"
JADV_SAVE="$world" JADV_PORT=8877 ./Spielen.command --two
```

**Try two shields.** After the build, open [Nachschub.command](../Nachschub.command) to start both clients in a new temporary world. For a manual start run the following from the project root. Keep the path. Connect Robin and Mira to port 8877 as in [separate processes](#separate-processes).

```sh
world=$(mktemp -d)
echo "$world"
java "-Djadv.save=$world" "-Djadv.spawns=$PWD/docs/examples/spawns.json" \
  -Dquarkus.http.port=8877 -jar server/target/quarkus-app/quarkus-run.jar
```

The [western shield](examples/spawns.json) returns after three seconds. The eastern one is a one-time offer. The file replaces the defaults. Use the same definitions on every restart, including recovery. A mismatch stops startup. Keep the configuration with backups. For edits choose a fresh directory. Omitting the option restores the defaults for new games.

**Choose a level.** [Muehlenweg.command](../Muehlenweg.command) opens a fresh temporary directory on each run. For a persistent game, build once and run the following in the project root. Keep the world file with the save. To compare `frei`, stop the first server and change both the level and the directory. Copying an existing save also copies its identity.

```sh
JADV_WORLD="$PWD/docs/examples/muehlenweg.json" JADV_LEVEL=gesperrt \
  JADV_PORT=8878 JADV_SAVE="$PWD/saves/mill-1" ./Spielen.command --two
```

The server takes `-Djadv.world=…` and `-Djadv.level=…` together, without `jadv.spawns`. The latter is for custom meadow sites only. Without either selection the server starts Drachenwiese. A changed resolved definition, including the title or hidden barriers, prevents resume. Restore the original or start in an empty directory.

## Health check
<!-- doc: id=health.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-07 JADV-08 JADV-11 JADV-14 JADV-17 JADV-20 -->

While both test windows are open, run this in another terminal. Use 8787 for normal operation. There is no dedicated health endpoint. A listener alone does not demonstrate a working simulation.

```sh
lsof -nP -iTCP:8877
```

- [ ] One loopback listener and two connected pairs. Four `ESTABLISHED` rows are normal because both ends are local.
- [ ] Both windows show “2 von 2 online”, different profile names and a moving dragon. On a fresh world there are five drops. Walk near the pond and observe the other window.
- [ ] Collect the shield, equip it, close the windows and restart with the same directory. It must still be equipped and absent from the ground. After shutdown the listener must be gone. For the full checks use [P1–P11](ACCEPTANCE.md).

## Save and recovery
<!-- doc: id=restore.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-15 JADV-16 JADV-17 JADV-29 -->

`drachenwiese.json` is the committed state. `drachenwiese.lock` is the lock file and can remain after a clean exit. File existence alone does not mean the lock is held. `drachenwiese.tmp` is a pending write. Do not rename it into place or delete the lock to bypass another writer. [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java) forces the temporary file to disk and atomically renames it in the same directory. Use a writable local file system supporting file locks and atomic moves.

The initial state is saved immediately. Item changes, replies, timer expiry, departure and shutdown write checkpoints. A crash can lose movement since the last write. Monitor space for growing reply history. Before the first upgrade stop the server and back up the directory. On opening a valid [meadow save](ARCHITECTURE.md#save-format) with default sites for schema 1 or matching sites for schema 2, the server preserves the original as `drachenwiese.schema1.json` or `drachenwiese.schema2.json` before switching to schema 3. A conflicting backup stops conversion. For rollback use the old build and copy that original to `drachenwiese.json` in a fresh directory. Later progress will be absent.

Stop the server first. Set `src` to the actual save directory. The following preserves the original and boots a copy. Move the backup to durable storage if needed. The recovery directory is temporary.

```sh
(
  set -eu
  src="$PWD/saves"
  test -s "$src/drachenwiese.json"
  mkdir -p "$HOME/JAdventure-Backups"
  backup=$(mktemp -d "$HOME/JAdventure-Backups/world-XXXXXX")
  restored=$(mktemp -d)
  cp "$src/drachenwiese.json" "$backup/"
  cp "$backup/drachenwiese.json" "$restored/"
  cmp "$src/drachenwiese.json" "$restored/drachenwiese.json"
  echo "$backup"
  echo "$restored"
  JADV_SAVE="$restored" JADV_PORT=8877 ./Spielen.command --two
)
```

Compare both profiles, equipment, inventories and remaining ground items. Verify positions allowing for occupied spawns. After a successful check choose a permanent directory for continued use. To upgrade, preserve the old binaries and save together, test new binaries against a copy, then switch. To roll back, stop the new server and select the old package with its matching untouched backup. Progress made since the backup will be absent.

## Troubleshooting
<!-- doc: id=support.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-17 JADV-20 -->

| Symptom | Inspect and recover |
| --- | --- |
| No launch or no 3D | Check both version commands, permissions, GUI session and launcher output. Rebuild incomplete packages. |
| Address in use / world busy | Identify the existing owner with `lsof`. Join it or use another port **and** another directory. |
| Connection refused / profile busy | Check the exact base URI, selected port and running server. Sign out the other session or choose the second name. |
| Version mismatch | Rebuild both ends from the same sources. Compare content, map and catalog. Preserve the old save. |
| Missing item | Check the other profile, including when offline. Unequip returns it to that inventory. Compare with a fresh world. |
| Save error / unreadable file | Check space, rights, schema, content and server output. Stop, preserve the directory, recover a compatible copy in a new directory. |

---

[Guide index](README.md) · [![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md)
