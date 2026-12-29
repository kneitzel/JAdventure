[![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md) · [Guide index](README.md)

# Operations manual

The local meadow supports one or two players with a JSON save. Run a separate database server for account play. See [evidence](VERIFICATION.md) for the limits of the private source build. Server load and endurance testing is suspended.

The [third-party notices](RIGHTS.md) apply to test packages too. The tested game includes its desktop libraries. Homebrew is unnecessary for running it. Keep game, editor and server local pending separate clearance.

## Contents

1. [Installation](#installation)
2. [Start](#start)
3. [Separate processes](#separate-processes)
4. [Fresh world](#fresh-world)
5. [Health check](#health-check)
6. [Save and recovery](#save-and-recovery)
7. [Troubleshooting](#troubleshooting)
8. [Database profiles](#database-profiles)
9. [Monitoring and restore](#monitoring-and-restore)
10. [Evaluate existing presentation data](#evaluate-existing-presentation-data)
11. [Private world releases](#private-world-releases)
12. [Run the Compose world locally](#run-the-compose-world-locally)

## Installation
<!-- doc: id=install.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-20 -->

**Standalone game.** Extract the archive for your platform and keep the directory intact. On macOS arm64 open **JAdventure.app**. On Windows x64 start **JAdventure.exe**. On Linux x64 run **bin/JAdventure** from the extracted game directory in a graphical session. The included Java starts automatically. The editor remains a separate installation. The regular local save is in `~/.jadventure/meadow`. Set `JADV_SAVE` explicitly to reuse another known local save. The game uses a free loopback port by default. If another program owns a port you requested with `JADV_PORT`, close it or choose another port.

| Platform | Archive | Paired start from an extracted directory in a terminal |
| --- | --- | --- |
| macOS arm64 | `JAdventure-macos-arm64.zip` | `./JAdventure.app/Contents/MacOS/JAdventure --two` |
| Windows x64 | `JAdventure-windows-x64.zip` | `& '.\JAdventure\JAdventure.exe' --two` |
| Linux x64 | `JAdventure-linux-x64.tar.gz` | `./JAdventure/bin/JAdventure --two` |

**Troubleshooting a package.** Verify the OS and architecture before extraction. An incompatible native executable may be rejected before Java starts. Compare the archive and extracted directory via the manifest procedure in [P61](ACCEPTANCE.md#p61-local-operation). With `--check-package --check-output=<new file>` a healthy image writes `PACKAGE_OK` to the result file. The result names a missing or changed library. After an unsuccessful ordinary desktop launch read `~/.jadventure/package-start.txt` for the latest diagnostic. Extract a complete verified archive into a new directory. Keep the saved game outside the image so replacing the image preserves it.

**Windows graphics.** The game needs a driver with an OpenGL 3.2 core profile or newer. If the launcher exits before opening a window, read `%USERPROFILE%/.jadventure/package-start.txt`. A message about the OpenGL profile refers to the driver available in the current Windows session.

**Linux graphics.** Run the launcher from a local X11 or Wayland desktop with OpenGL 3.2 or newer. When SDL cannot open a display, the regular launcher exits with status 4 and records `Keine grafische Sitzung erreichbar` in `~/.jadventure/package-start.txt`. Start again from a graphical session. For X11 check `DISPLAY`, the system X11 libraries and an OpenGL driver with GLX. For native Wayland check the compositor socket, the system Wayland libraries and an OpenGL driver with EGL. A compositor may supply its default socket in `XDG_RUNTIME_DIR`.

**Source checkout.** Follow these steps to build or change the software.

1. On macOS arm64 use a writable checkout, Python 3.11+, JDK 25 and a graphical session with desktop OpenGL for jME. The separate offline editor uses JavaFX. The server requires no display.
2. From the source checkout run the [installer](../scripts/install-temurin). On first use it downloads the pinned macOS arm64 JDK from Eclipse Adoptium and checks SHA-256 and the code signature. It installs under `~/.local/share/jadventure/temurin-25.0.5.1+2` without changing the system JDK. For a separate copy set `JADV_JAVA_HOME` to its `Contents/Home` and skip the installer. Source the selector in every terminal where you run Java directly.

```sh
bash scripts/install-temurin
. .mvn/temurin.sh
./mvnw -version
java -version
jpackage --version
```

Check for Temurin 25.0.5.1+2. Correct or unset `JADV_JAVA_HOME` on mismatch. The [full build](DEVELOPMENT.md#build) needs network access for uncached dependencies. It creates the server, editor image, game image and development class path. Check these paths.

```sh
test -f server/target/quarkus-app/quarkus-run.jar && echo "Server OK"
test -d client/target/lib && echo "Client libraries OK"
test -x editor/target/app/JAdventureEditor.app/Contents/MacOS/JAdventureEditor && echo "Editor OK"
```

If extraction lost executable bits, restore them on trusted source files with `chmod +x mvnw Editor.command scripts/check-editor Spielen.command "Zu zweit.command" Nachschub.command Muehlenweg.command scripts/check-no-brew`. If the application bundle was damaged, rebuild from source. Keep macOS security checks enabled.

## Start
<!-- doc: id=startup.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-07 JADV-20 JADV-33 JADV-34 JADV-35 JADV-36 JADV-44 JADV-88 -->

Build the game and server together from the project root. Repeat after source changes. [Spielen.command](../Spielen.command) calls [start-game.py](../scripts/start-game.py). The launcher builds missing runtime libraries and a missing server when needed. It checks the game libraries on each launch. On mismatch compare the [reviewed inputs](RIGHTS.md) and rebuild from matching sources. Never replace hashes to bypass an error.

Choose one launch at a time. Close all windows from the previous launch before switching. For tests use a [fresh world](#fresh-world) first.

```sh
./mvnw -B -ntp -pl client,server -am clean package
./Spielen.command
./Spielen.command --meadow
./Spielen.command --player=Robin
./Spielen.command --player=Mira
"./Zu zweit.command"
```

**Single launch.** The main menu highlights **Kontoabenteuer** by default and **Drachenwiese** with `--meadow`. Only choosing Robin or Mira requests the local server. With `--player` the chosen character enters the meadow directly after any layout prompt. To [try a local model](DEVELOPMENT.md#edit-a-colour-without-rebuilding), append `--models=/absolute/folder` to a single launch.

**Paired launch.** [Zu zweit.command](../Zu%20zweit.command) passes `--pair=true` and a distinct `--player` per process. The pair flag alone is invalid. Both windows share one server. Only one window can prompt about former layouts. **Welt verlassen** ends that character’s session. The server stays active until the last window of this launch closes.

**Local server.** Start in a clean shell without `JADV_DB_*`, `JADV_ACCOUNT_LEVEL`, `JADV_CONFIG` or other account settings. Leave `JADV_MODE` unset or choose `DEMO`. The launcher prints the save directory and bound address. The server log is temporary. Start the server separately for persistent logs. Defaults are `JADV_SAVE=saves` relative to the project root and `JADV_PORT=8787` on `127.0.0.1`. Use `JADV_PORT=0` to request a free port. [Back up](#save-and-recovery) an existing save before the first launch. For a second independent game change both directory and port.

**Existing server.** Use `--server=ws://127.0.0.1:8787` to [join a running server](#separate-processes). The launcher then starts no server of its own and leaves the existing one running on exit. Give the origin only, without credentials, path or query. Use plain WebSocket only on loopback. A busy port never triggers automatic admission.

**Account play.** Run the [database server](#database-profiles) separately. An explicit address overrides the last account login address. Only successful addresses are kept in `~/.jadventure/servers.txt`. Keep passwords out of arguments and logs. Use `"./Zu zweit.command" --check-start` to check startup alone in disposable profiles. [P18](ACCEPTANCE.md#p18-jme) covers entry and the [health check](#health-check) covers local play.

**Missing character or preview.** Check the server address and account before refreshing the list. After an uncertain change read the list first. Never issue another creation or deletion on suspicion. Character records belong to the server database backup. Local colours and poses are temporary. For “Vorschau nicht verfügbar” verify `python3 scripts/check-rights.py packages` from a matching build and repeat P27. Restore the matching client if necessary.

**Missing clothing.** Remove sample armour first. At the project root run `python3 scripts/check-rights.py inputs`, then `python3 scripts/check-rights.py packages`. For a mismatch restore the reviewed revision with both GLB files and their JSON assignments, rebuild with `./mvnw clean package` and restart. Repeat P6. The try-on needs neither a database restore nor Blender.

**Account dragon stays in flight.** Clear the landing spot first. If the released phase still disagrees with the picture, check the installed client and server revisions together. Verify the hatchling GLB and JSON with the two rights checks above. Run [P32](ACCEPTANCE.md#p32-landing) to check occupancy and [P3](ACCEPTANCE.md#p3-dragon) to check the display. Do not move an actor or edit the save to force landing.

**Model rejected.** Use F6 to read the report again after ten seconds. F7 restores the package during play. Close any layout question first. Use an absolute local path to a trusted directory and direct regular files. Check spelling, permissions and [format limits](DEVELOPMENT.md#models-and-materials). Finish copying before F8. Keep the originals in a separate folder. Server restart and save changes are unnecessary.

**Restore model detail.** With the game closed, back up `~/.jadventure/jme/model-quality.txt`. A single ASCII line contains `HIGH`, `BALANCED` or `SIMPLE`. Move the file aside for **Ausgewogen** or restore the backup before restarting. If the setting could not be saved, check permissions and space as for window preferences. If an individual art level falls back to the package, look for its specific basename in F6. F8 reloads the chosen folder.

**Restore animation quality.** With the game closed, back up and move `~/.jadventure/jme/animation-quality.txt` aside to restore **Ausgewogen** on the next launch. The setting accepts a single line containing `HIGH`, `BALANCED` or `SIMPLE`. Restore the saved file while the game is closed. If writing fails during play, the terminal reports `Animationsqualität konnte nicht gespeichert werden.` and the live selection applies until exit.

**Restore adaptive graphics.** Close the game, back up `~/.jadventure/jme/automatic-graphics.txt` and move it aside to restore the default. One line containing `on` enables adaptation. `off` disables it. The game saves only explicit choices. Effective tiers start from the saved ceilings at the next launch. The diagnostics report CPU time, pose work and GPU time separately. Focus loss, loading and reconnection can suspend sampling. An unknown value requires no profile change.

**Missing account world view.** Check service availability and the selected server. A new baseline hides the old scene while loading. After a connection loss allow up to 30 seconds for recovery. If access is still active, leave via **Welt verlassen** before retrying. For a local graphics error verify the client archive and repeat [P28](ACCEPTANCE.md#p28-world-entry) with a disposable account. Keep the database intact. Avoid replaying an action with an uncertain receipt.

**Missing inventory result.** Wait for reconnection and the private update. At rest open **Inventar → Neu** and check **Gepäck**, **Lager** at the village smith and **Ausrüstung**. If the result is unclear, stop before another transfer. Verify that client and server come from the same build. Keep request and piece IDs, quantities and credentials out of public reports. No new files or database migration.

**Back up display settings.** Close every game process. Back up `~/.jadventure/jme/` before upgrading. If the terminal reports `Anordnung konnte nicht gespeichert werden.` or `Fenstereinstellungen konnten nicht gespeichert werden.`, check write permissions and free space. Move only `window-v1.txt` aside to restart in full screen at 100%. For a tool arrangement try [Standardlayout](USER_GUIDE.md#arrange-tools) first. To roll back, close the game, restore the [matching file](ARCHITECTURE.md#runtime-topology) under the same name and repeat P23. Avoid symbolic links.

**Back up former layouts.** If unsure, select **Behalten** and close both windows. Look directly under `~/.jadventure/` for `layout-game.json`, `layout-game-<UUID>.json` with a complete character UUID and `layout-wizard.json`. Copy any originals you need outside the profile before deciding on [cleanup](USER_GUIDE.md#enter). Restoring deleted files requires your own backup. With the game closed, copy them back under their original names without overwriting existing files. The new view remains independent.

If a file remains, inspect the message and path in the terminal. Choose **Weiter** for additional paths. In a conflict retain any reported file under `.layout-check-…` until you have backed it up. Check ownership, permissions and intervening edits. Keep paths containing identifiers private. The game remains usable. After resolving the issue choose **Jetzt prüfen**. The value `off` in `jme/layout-prompt-v1.txt` suppresses the prompt. Choose **Wieder fragen** to set `on`.

**Editor.** Open [Editor.command](../Editor.command), save the [template](examples/muehlenweg.json) as `welt.json` in the project root and close it. Reopen it with the first command. After closing, try loading the file in the server alone with the second.

```sh
./Editor.command welt.json
java "-Djadv.save=$(mktemp -d)" "-Djadv.world=$PWD/welt.json" -Djadv.level=gesperrt -Dquarkus.http.port=8878 -jar server/target/quarkus-app/quarkus-run.jar

```

For a new level replace `gesperrt` with its ID. Only one editor should write a file at a time. Back up the JSON before overwriting. Restore the earlier file to resume an unchanged game. If saving fails, keep the editor open, check the status message and try a writable local folder. See [editor controls](USER_GUIDE.md#world-editor).

**Updating the part editor.** Stop the server and back up the world and save separately. Run `./mvnw clean verify` to rebuild both applications. Existing schema 1 parts still load. Use matching builds for files with optional `items`. Open a copy in the editor and try it with a fresh save when the resolved level changes.

## Separate processes
<!-- doc: id=separate.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-07 JADV-20 JADV-206 -->

**V2 development server · JADV-206.** From the project root build with `./mvnw -B -ntp -pl game-server-v2 -am package` and run `java -jar game-server-v2/target/quarkus-app/quarkus-run.jar`. Quarkus listens on `127.0.0.1:8790`. Check the startup log and stop with Ctrl+C. `GET /`, `/account` and `/play/Robin` all return 404 at this stage. If the port is occupied, set `-Dquarkus.http.port=0` before `-jar` and read the selected port from the log. This process uses no store or save directory. Launch the existing game as usual for playable worlds. [V2 protocol contract](ARCHITECTURE.md#v2-game-protocol-contract)

For persistent logs and independent clients start the server in terminal A. Wait for `Listening on: http://127.0.0.1:8787`. Keep this terminal available for Ctrl+C. The directory is relative to the process working directory unless an absolute path is given.

```sh
mkdir -p saves
java "-Djadv.save=$PWD/saves" -Dquarkus.http.port=8787 \
  -jar server/target/quarkus-app/quarkus-run.jar 2>&1 | tee -a saves/server.log
```

From the project root connect Robin in terminal B and Mira in terminal C. For a pair of windows run only the third command instead. For a test server substitute its actual bound port in each command.

```sh
./Spielen.command --player=Robin --server=ws://127.0.0.1:8787
./Spielen.command --player=Mira --server=ws://127.0.0.1:8787
"./Zu zweit.command" --server=ws://127.0.0.1:8787
```

Each name can be active only once on the same meadow. A duplicate attempt leaves the first session intact. Leave both sessions before stopping the server in terminal A with Ctrl+C. For a launcher-managed server the last window belonging to that launch stops the server for later guests too.

| Setting | Default | Scope |
| --- | --- | --- |
| `-Dquarkus.http.port` | 8787 | Server |
| `-Djadv.save` | `saves` | Server |
| `-Djadv.seed` | 1937 | Server. Starting value for dragon movement. |
| `-Djadv.spawns` | bundled | Server. Local JSON file replacing all spawn definitions. |

## Fresh world
<!-- doc: id=sandbox.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-08 JADV-14 JADV-17 JADV-25 JADV-27 JADV-28 JADV-29 JADV-30 -->

**With the launcher.** Use a separate profile and save for each test. After the joint build run the following commands individually. Close both windows before the next start. To resume, repeat the first game command with the same `trial`.

```sh
trial=$(mktemp -d)
echo "${trial:?}"
JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" JADV_SAVE="${trial:?}/save" JADV_PORT=0 "./Zu zweit.command"
JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" ./Nachschub.command
JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" ./Muehlenweg.command gesperrt
JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" ./Muehlenweg.command frei
```

[Nachschub.command](../Nachschub.command) defaults to port 8877. [Muehlenweg.command](../Muehlenweg.command) defaults to port 8878 and `gesperrt` when no argument is given. Both examples open two windows and use a new temporary save on every launch. Their own settings replace inherited values for `JADV_SAVE`, `JADV_SPAWNS`, `JADV_WORLD` and `JADV_LEVEL`. Use `JADV_PORT` to override the port. On normal exit the launcher removes the example saves. Layouts stay in the selected user profile. [Play the examples](USER_GUIDE.md#resume)

**With a separate server.** Use a temporary directory per test. In another terminal after the startup message run `trial=$(mktemp -d)` and then `JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" "./Zu zweit.command" --server=ws://127.0.0.1:8877`. For the mill road use port 8878. To finish close both windows and stop the server with Ctrl+C. Reuse the printed path for a restart.

```sh
world=$(mktemp -d)
echo "$world"
java "-Djadv.save=${world:?}" -Dquarkus.http.port=8877 -jar server/target/quarkus-app/quarkus-run.jar
```

**Two shields.** Load the example on a separate server.

```sh
world=$(mktemp -d)
echo "$world"
java "-Djadv.save=${world:?}" "-Djadv.spawns=$PWD/docs/examples/spawns.json" \
  -Dquarkus.http.port=8877 -jar server/target/quarkus-app/quarkus-run.jar
```

With the normal launcher set `JADV_SPAWNS` to the absolute file path and choose a new directory in `JADV_SAVE`. The [western shield](examples/spawns.json) returns after three seconds. The eastern one is a one-time offer. The file replaces the defaults. Use the same definitions on every restart, including recovery. A mismatch stops startup. Keep the configuration with backups. For edits choose a fresh directory. Omitting the option restores the defaults for new games.

**Choose a level.** Compare `gesperrt` and `frei` in fresh directories.

```sh
java "-Djadv.save=$(mktemp -d)" "-Djadv.world=$PWD/docs/examples/muehlenweg.json" -Djadv.level=gesperrt -Dquarkus.http.port=8878 -jar server/target/quarkus-app/quarkus-run.jar

```

With the normal launcher set `JADV_WORLD` and `JADV_LEVEL` together with a fresh `JADV_SAVE` and leave `JADV_SPAWNS` unset. The server takes `-Djadv.world=…` and `-Djadv.level=…` together, without `jadv.spawns`. The latter is for custom meadow sites only. Without either selection the server starts Drachenwiese. A changed resolved definition, including the title or hidden barriers, prevents resume. Restore the original or start in an empty directory.

**Preview a quest phase locally.** Keep `JADV_WORLD`, `JADV_LEVEL` and a fresh `JADV_SAVE` as above. Add `JADV_QUEST_PREVIEW=Robin=blumenweg:sammeln`. Comma-separated entries may prepare both Robin and Mira. A profile with no matching phase cannot see its flower. Restart the preview to reset its progress.

**Prepare the courtyard rehearsal.** [hofanlage.json](examples/hofanlage.json) contains `hof` and `verlies`. Release level `hof` as public map `hof` from `drachenwiese` at 17.5 / 20. Release level `verlies` as private map `hof-verlies` from the public `hof` at 9.5 / 11.5. The stable edge `verliestuer` uses one ornate key, consumed on opening. Create one human and one orc with two different classes. The **Blumenweg** quest gives each participant their own flowers at the same two sites.

## Health check
<!-- doc: id=health.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-07 JADV-08 JADV-11 JADV-14 JADV-17 JADV-20 JADV-25 JADV-27 JADV-28 JADV-29 JADV-30 -->

For a [shared meadow](SPECIFICATION.md#shared-meadow) on a fresh save, check the port in another terminal.

```sh
lsof -nP -iTCP:8877
```

- [ ] Expect one loopback listener on the separately started server. The main menu alone makes no connection. Connect both profiles and check **2 von 2 online**. Have Robin leave the world. Mira stays online. Rejoin as Robin. Close both windows, stop the server with Ctrl+C and confirm the port is free.

**Automated play check.** After the joint build run each variant separately in a graphical session from the project root. Use a clean environment with no `JADV_MODE`, account settings or other `JADV_TEST_*`. Port 0 requests a free port.

```sh
JADV_TEST_PORT=0 scripts/check-play
JADV_TEST_PORT=0 JADV_TEST_RESPAWN=1 scripts/check-play
JADV_TEST_PORT=0 JADV_TEST_LEVEL=gesperrt scripts/check-play
JADV_TEST_PORT=0 JADV_TEST_LEVEL=frei scripts/check-play
```

Expect exit status 0 for each command. On failure check terminal output and repeat the affected steps in a fresh world using [P1 through P9](ACCEPTANCE.md#p1-connection). These functional checks do not measure graphics performance.

## Save and recovery
<!-- doc: id=restore.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-15 JADV-16 JADV-17 JADV-29 -->

`drachenwiese.json` is the committed state. `drachenwiese.lock` is the lock file and can remain after a clean exit. File existence alone does not mean the lock is held. `drachenwiese.tmp` is a pending write. Do not rename it into place or delete the lock to bypass another writer. [SaveStore](../world/src/main/java/de/jadventure/world/adapter/file/SaveStore.java) forces the temporary file to disk and atomically renames it in the same directory. Use a writable local file system supporting file locks and atomic moves.

The initial state is saved immediately. Item changes, replies, timer expiry, departure and shutdown write checkpoints. A crash can lose movement since the last write. Monitor space for growing reply history. Before the first upgrade stop the server and back up the directory. On opening a valid [meadow save](ARCHITECTURE.md#save-format) with default sites for schema 1 or matching sites for schema 2, the server preserves the original as `drachenwiese.schema1.json` or `drachenwiese.schema2.json` before switching to schema 3. A conflicting backup stops conversion. For rollback use the old build and copy that original to `drachenwiese.json` in a fresh directory. Later progress will be absent.

Close the launcher windows or stop the separate server first. Set `src` to the actual save directory. The following preserves the original and boots a copy. Move the backup to durable storage if needed. The recovery directory is temporary.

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
  java "-Djadv.save=$restored" -Dquarkus.http.port=8877 -jar server/target/quarkus-app/quarkus-run.jar
)
```

Compare both profiles, equipment, inventories and remaining ground items. Verify positions allowing for occupied spawns. After a successful check choose a permanent directory for continued use. To upgrade, preserve the old binaries and save together, test new binaries against a copy, then switch. To roll back, stop the new server and select the old package with its matching untouched backup. Progress made since the backup will be absent.

## Troubleshooting
<!-- doc: id=support.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-06 JADV-17 JADV-20 JADV-25 JADV-27 JADV-28 JADV-29 JADV-30 -->

| Symptom | Inspect and recover |
| --- | --- |
| No launch or no 3D | Check both version commands, permissions, GUI session and launcher output. Rebuild incomplete packages. |
| Address in use / world busy | Identify the existing owner with `lsof`. Join it or use another port **and** another directory. |
| Connection refused / profile busy | Check the exact base URI, selected port and running server. Sign out the other session or choose the second name. |
| Local server failed to start | Read the terminal message. Check the save, level and port. Close all windows from that launch and restart with corrected settings. |
| Version mismatch | Rebuild both ends from the same sources. Compare content, map and catalog. Preserve the old save. |
| Missing item | Check the other profile, including when offline. Unequip returns it to that inventory. Compare with a fresh world. |
| Save error / unreadable file | Check space, rights, schema, content and server output. Stop, preserve the directory, recover a compatible copy in a new directory. |

## Database profiles
<!-- doc: id=database.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-39 JADV-40 JADV-41 JADV-43 JADV-46 JADV-48 JADV-70 JADV-71 JADV-72 JADV-138 JADV-139 JADV-140 JADV-141 JADV-142 JADV-143 JADV-144 JADV-145 JADV-146 JADV-154 JADV-155 JADV-156 -->

**Rebuild a private run.** Before releasing a new edition, preserve or map every stage key that a live run could reach, including in an earlier still loaded release. Confirm all necessary consumed-key paths have a stage that opens their door on rebuilding. Include the aliases and shared stage ledger in the same consistent database backup as bindings and travel receipts.

**Map releases.** On a standalone account server, grant wizard access to the intended author. The browser accepts at most 48,000 bytes of offline JSON, with a separate preview and explicit release. Use the existing database backup procedure to capture `game_world.map_release` and `game_world.map_stock` with the ledger. Test a new edition in a fresh local save first. A public activation keeps its loaded version until the server reloads it. A rejected preview or release leaves the active edition unchanged. [World editor and release](USER_GUIDE.md#world-editor)

**JADV-72 · Inventory receipts.** Inspect Inventaraufträge and Speicherrückstand ms. At 32 requests further transfers are refused. A storage interruption blocks login and new transfers. A failed asynchronous checkpoint, a full write queue or lost authority pauses play immediately. A stalled periodic capture also pauses play at 30 seconds of unsaved data. Retry failed captures after one second while retaining dirty pages. Other synchronous storage failures allow up to 30 seconds before pausing. Restore database access and verify that the delay clears after a successful checkpoint. Never issue a new key to resolve an uncertain result. On JA006 stop and verify receipt and character together against a consistent backup. For rollback restore database and binary together.

**Character form migration · JADV-166.** Stop all writers and back up the complete database before upgrading. Existing characters acquire the original human shape, `human-male`. The race catalogue adds Ork with the existing human game values. After restart check the previously selected character and the four choices under **Gestalt**. If the migration fails, restore the previous package and its matching complete backup to a separate database.

**JADV-71 · Item migration.** Before installing on an isolated copy, stop writes and back up the entire database. Schema 13 introduced the item state table. Expect the current schema from the migration preflight and one row from `SELECT version FROM game_world.item_state`. Compare `SELECT id,owner_id,equipped FROM game_world.item_location` against the source UUIDs immediately after import. Only a new schema without a stock row seeds fresh pieces. JA005 means the inventory is inconsistent. Stop, preserve the failed copy and restore the old binary and backup together. Use a distinct, clearly named empty test database for a fresh trial. Do not edit history rows or restore from the obsolete stock row.

**JADV-70 · Property editions.** Stop and back up the entire database before upgrading. At first startup the server imports item names from the packaged catalog. Check `SELECT edition FROM game_world.catalog_head` for exactly one row. On JA003 check the catalog and its property rows on a restored copy. JA004 signals a stale revision. Reload before editing. To roll back, restore the previous database and binary together. Never remove referenced editions.

**Installed service · JADV-41.** After building, start in a clean interactive shell at the project root. Keep the following temporary directory for this trial only. For a permanent installation use a private persistent directory and save the working configuration before changing it. Defaults apply first, then the optional file, then the environment. The example displays 12 from the environment instead of the file value 8 or the default 6. Only the inspection uses 12. All four later invocations see 8. Stop on any error. Keep the terminal private and change the initial password immediately.

```sh
. .mvn/temurin.sh
umask 077
trial=$(mktemp -d) || exit 1
export JADV_CONFIG="$trial/service.conf"
cat > "$JADV_CONFIG" <<EOF
JADV_CONFIG_VERSION=1
JADV_MODE=STANDALONE
JADV_DB_PROFILE=h2
JADV_DB_PATH=$trial/accounts
JADV_DB_POOL_SIZE=8
EOF
jar=server/target/quarkus-app/quarkus-run.jar
JADV_DB_POOL_SIZE=12 java -jar "$jar" --check-config
java -jar "$jar" --migrate &&
java -jar "$jar" --initialize &&
java -jar "$jar" --check-ready &&
java -jar "$jar"
```

For PostgreSQL replace the whole file with the following content. Provide JADV_DB_USER and JADV_DB_PASSWORD through the protected service environment. Use the same commands from the configuration check onward.

```text
JADV_CONFIG_VERSION=1
JADV_MODE=STANDALONE
JADV_DB_PROFILE=postgresql
JADV_DB_URL=jdbc:postgresql://127.0.0.1:5432/jadventure
```

Use `--check-config` for offline validation. Paths, addresses and credentials appear as `***`. Run `--migrate` once per physical target after stopping all writers and verifying the backup. Only the first installation needs `--initialize`. Only the winning terminal receives the one-time password. Check the existing database with `--check-ready` before restarting with no arguments. Stop an H2 server first for exclusive file access. This check covers storage readiness. Confirm both network listeners separately after starting. If an administrator is missing from existing accounts, investigate and restore a verified complete backup with compatible software. Never reset history to force a new account. Clear JADV_CONFIG and service variables before switching to the local launchers.

**JADV-138 · Fixed PostgreSQL zones.** Stop all writers. Back up the shared account database and registry together. Keep the same JADV_ACCOUNT_LEVEL on both nodes. Choose distinct permanent UUIDs and protect the private port from public access. Use one PKCS12 private key per server under its UUID and a shared PKCS12 trust store containing exactly one distinct leaf certificate per UUID under that alias. Include the internal host in the certificate. Supply JADV_INTERNAL_KEY_PASSWORD and JADV_INTERNAL_TRUST_PASSWORD through the protected environment alongside the database credentials. For separate registry credentials set JADV_REGISTRY_USER and JADV_REGISTRY_PASSWORD together with an explicit registry URL. Omitting that URL selects the booking database. This loopback example uses two databases.

```text
JADV_CONFIG_VERSION=1
JADV_MODE=CLUSTER
JADV_ROLES=LOGIN,PLAYERS,REGISTRY,SIMULATION
JADV_PORT=8787
JADV_WEB_PORT=8788
JADV_DB_PROFILE=postgresql
JADV_DB_URL=jdbc:postgresql://127.0.0.1:5432/jadventure
JADV_REGISTRY_URL=jdbc:postgresql://127.0.0.1:5432/registry
JADV_FIXED_ZONES=drachenwiese,730ea72a-89b7-40e6-a33b-115d47e040b7,ws://127.0.0.1:8787,https://127.0.0.1:8790;grenzland,47cb4302-2225-44bc-8ab6-a1c55ce4585a,ws://127.0.0.1:8887,https://127.0.0.1:8890
JADV_SERVER_ID=730ea72a-89b7-40e6-a33b-115d47e040b7
JADV_SERVER_NAME=Drachenwiese
JADV_INTERNAL_KEY=/private/meadow.p12
JADV_INTERNAL_TRUST=/private/peers.p12
```

On the second node use LOGIN,PLAYERS,SIMULATION, ports 8887 and 8888, the second UUID, name Grenzland and its own key. Keep the routes identical. LOGIN opens game access and PLAYERS opens the web listener. Run `--migrate` with the full routes on the REGISTRY node, then `--initialize` on first use. Check both with `--check-ready` and start each without arguments. Verify both listeners and READY in zone_registry.zone. Compare boot, activation, term, revision, reported, players, reserved, heap, cpu, step_ns and behind. A negative CPU value means unavailable. Direct players to the saved level. Only pending trips offer a direct reconnect.

**JADV-154 · Enable a replacement.** Stop waiting hosts and disable automatic restarts first. Drain active instances and stop all processes. Confirm STOPPED on every route, take a coordinated backup and add the same policy on all hosts. This example extends the two fixed endpoints above. Separate further entries with semicolons. Use up to 16 servers and ten routes including the public ones.

```text
JADV_REPLICAS=grenzland,88a73a14-8e51-439a-b4f3-025226327311,ws://127.0.0.1:8987,https://127.0.0.1:8990
JADV_RESIDENTS=drachenwiese/west@auto:drachenwiese,grenzland/east@auto:grenzland
```

The part following `auto:` names the original public assignment. Preserve it for an existing route. To revert remove `auto:` and retain that fixed choice. For example, restore `grenzland/east@auto:grenzland` to `grenzland/east@grenzland`.

Give the replacement the new UUID as JADV_SERVER_ID, port 8987, its own web port, name and private key. Add its leaf certificate to all trust stores. Public candidates require LOGIN and SIMULATION. Each server has one public slot and one additional automatically placed slot without game access. Named extra routes remain distinct instances. Even idle instances retain their slots. If there are more automatic residents than eligible active processes, excess routes may wait indefinitely. Check READY for every required route and reduce the number of extra routes before initial setup if necessary. Assign fixed residents only to fixed public hosts. Omit JADV_REPLICAS to retain fixed public ownership. With all processes stopped run `--migrate` under REGISTRY with the complete configuration. Check zone_registry 3, zone_store 2 and zone_data 1. When upgrading from registry 2, stop all old routes cleanly and compare both physical terms with the directory. A newly moved edition that has never been used may carry term zero. Start and stop that verified copy once with the predecessor before upgrading. Investigate any unexplained rollback against coordinated backups. Run `--check-ready` on each host and start without arguments. While waiting, the process reserves one existing registry pool connection to exclude offline maintenance. Restart the process if that protection is lost. For public placement ensure the advertised game origin is reachable from the host over WebSocket including any configured TLS. The host sends itself a single-use UUID header during the handshake on `/account`, for example `X-JAdventure-Probe: 25efa4dc-568b-4622-9464-0bce1129b2ee`. Configure any proxy to forward the header to the same JVM. It consumes the value before login and closes with code 1000 without a session. No confirmation means no offer for this election. Check the internal hostname and certificate. A waiting process can answer while game admission remains closed.

```sql
SELECT zone, server, boot, activation, phase, term, booking_term, data_term,
       target, revision, reported, renewed, deadline, players, reserved, behind
FROM zone_registry.zone ORDER BY zone;
```

Use the approved address of the current owner only for READY with three equal terms, a valid deadline and a report younger than 15 seconds. Reports and new offers recur every five seconds. renewed identifies the last extension confirmed by both stores. Renew the 30-second right after ten seconds. On uncertainty local execution ends within 25 seconds. Never allocate during registry loss. Stop on loss of the booking store. On loss of db2 alone bar affected instances and check independent ones. For STARTING with only one confirmed marker restore both stores and wait for expiry. Never shorten a deadline or seed replacement data. To revert, stop all candidates and owners as above, specify fixed routes without replacements, migrate and check again.

Choose a free JADV_STATUS_PORT per process or read the assigned port in the log. For example, connect once with `nc 127.0.0.1 8791` for port 8791. ALIVE confirms only a process response. UTC milliseconds and one line per activation follow. WAITING denotes a candidate. UNKNOWN denotes missing observations or samples at least one second old. Collection runs every 100 ms independently of gameplay. Use administrator access for diagnostic details.

```text
ALIVE
1800000000000
SIMULATION=LEASED LOGIN=READY PLAYERS=OFF WORK=IDLE REPORT=CURRENT
```

LEASED indicates local authority and STOPPED its end. OFF means unassigned, CLOSED bars new admission and READY identifies an open role. Recheck seats and permission on entry. IDLE indicates a quiet turn, MOVING a completed gameplay turn, DUE outstanding work and STALLED ten elapsed turns without completion. REPORT=UNKNOWN excludes assignment. Display failure alone never transfers ownership.

**JADV-156 · Schedule maintenance.** Under **Benutzerverwaltung → Verbund, Warnungen und Eingriffe** choose a fresh report and open **Wartung von … aus planen**. Select **Diese Instanz** for a resident. For a primary with residents use **Dieser Server mit Zusatzinstanzen**. For compatible changes another eligible host can take over under the configured placement policy. Select **Gesamter Verbund einschließlich Ersatz** for shared formats, moves and backups. The default lead time is 600 seconds. The range is 1 through 86400. The game reminds players at five minutes and one minute remaining. Shorter periods start with the applicable warning. Polling can delay warnings and deadlines.

Enter a reason, choose **Wartung prüfen**, review the scope and timing and confirm within 60 seconds. Keep the order UUID as `plan`. Refresh after a conflicting start or stale preview. Announcement blocks new allocations and visits within scope. Complete reconnects and reserved arrivals before the deadline. At the deadline wait for receipt checks, return of overdue travellers, encounter termination and final storage. BEENDET marks an older transient operation that ended without confirmation from its activation. Its effect lasts at most until that activation ends. Avoid replaying the order. On FEHLGESCHLAGEN or missing confirmation avoid forcibly terminating the service or clearing the barrier. Restore storage access and wait for automatic retry. Keep uncertain ownership isolated. Require GESICHERT for all affected activations and confirmed process exit or STOPPED for the individual instance.

**Create one complete set.** Take a full set before schema upgrades, moves and incompatible changes and at daily test shutdown. For the first transition to schema 41 stop all writers with the previous version and separately verify an offline copy of every database and its package before migration. From schema 41 use explicit STANDALONE or CLUSTER with REGISTRY throughout. Work at the project root with the matching configuration. Include all assignments and profiles, even an unused db2. A full set requires the same unchanged package and identical gameplay, storage and retention settings on all writers and during backup. Close H2. For PostgreSQL 17 provide trusted pg_dump and pg_restore on PATH, direct database addresses and access to the complete data. Disable external writers, automatic restarts, connection services and other sessions. Check STOPPED for every registry row. Run `SELECT destination,state,observed FROM accounts.shutdown_record WHERE plan=(SELECT plan FROM accounts.maintenance WHERE id=1)` on db1. A simple shutdown without a confirmed plan is insufficient.

Provide JADV_RECOVERY_USER and JADV_RECOVERY_PASSWORD through the protected process environment of an active administrator. Keep them out of JADV_CONFIG. Create a private parent directory first. Use a fresh name outside the server package for each run.

```sh
umask 077
jar=server/target/quarkus-app/quarkus-run.jar
setdir="$HOME/backup/jadv-001"
java -jar "$jar" --backup="$setdir" &&
java -jar "$jar" --verify-set="$setdir"
```

Only after success keep the entire set with manifest, COMPLETE, runtime and every member. Protect credentials, certificates, keys and installation separately. The databases contain personal data and password verifiers. Restrict access and retention accordingly. Checksums detect corruption. Protect provenance and immutability independently. Use only your own trusted archives and programs. Discard interrupted sets and never replace members.

**Verify in isolation.** Keep the originals closed. Use an identical installation and rules in a separate environment. Set `jar` and `setdir` there to the package and read-only set. Replace database addresses, technical credentials and keys with separate values. Reproduce the registered server IDs, policies, game addresses and internal endpoints exactly inside the isolated network. For restore and approval use an active administrator with the password from the saved generation. For H2 select a new absolute file stem. For PostgreSQL use empty dedicated databases with the same layout, collation and encoding. Prevent all connections to the original network. The H2 file stem must also differ from the original path. Block outbound effects and login.

```sh
java -jar "$jar" --verify-set="$setdir" &&
java -jar "$jar" --restore="$setdir"
```

“Isoliert geprüft” still means admission is closed. If a member is missing, the implementation differs or an error occurs, isolate the partial copy and start with fresh targets. Record the set UUID, UTC capture time, duration, age, potential loss interval, unresolved cases and outcome. Check balances, pieces, purchases, loot, buyback, elapsed deadlines, deaths and travel receipts against the record. Require no pending journey, duplicate custody or unresolved delivery. Reconcile external effects between capture and release against external receipts. Never blindly replay effects. Observed times provide no guarantee of maximum downtime or loss.

**Release one environment only.** Permanently exclude old processes and competing copies from production before approval. The tools cannot coordinate separate networks. Set JADV_RECOVERY_REASON to a review note of up to 160 characters without personal data or secrets. As administrator also set JADV_RECOVERY_APPROVAL to the displayed set UUID for the inspected copy.

```sh
java -jar "$jar" --approve="$setdir"
```

After success remove the JADV_RECOVERY_* variables and run `java -jar "$jar" --check-ready` with each regular service profile. In CLUSTER use SIMULATION and, for an automatic public route, LOGIN as well. REGISTRY alone suffices only for the offline command. Start after successful checks. Check fresh logins, ownership terms, positions and receipts. accounts.restore_record records capture, inspection and approval in UTC milliseconds. The difference between approved and captured bounds the possible loss interval through approval. To return to the unchanged source, isolate the copy first and check mappings, authority and all intervening writes. In the original environment with the review note and confirmed order UUID in `plan` run only `java -jar "$jar" --reopen="$plan"`. This also ends partial maintenance. accounts.reopen_record records the decision. Avoid manual table changes. For ordinary process failure with current data use JADV-154.

**JADV-155 · Inspect the deployment.** Stop all writers, take a consistent backup and migrate db1 to the schema required by the deployed package. Schema 41 introduced this deployment procedure. PLAYERS serves the account site. As an active administrator after changing the initial password, open **Benutzerverwaltung → Verbund, Warnungen und Eingriffe**. Wizard rights grant no operational access. Administration grants no world editing rights.

1. Refresh the overview. Compare server, boot, roles, free and reserved capacity and instance keys. After 15 seconds the current state is unknown. Check the local probe and registry separately. Never infer ownership from this screen.
2. Enter a reason without personal data. **Messwerte und Verlauf** shows the last sample and up to 180 entries in 15 minutes. To inspect an earlier sample in full, submit its number from the history and a reason. Expired numbers are rejected. Read measurements by activation. Use the indicated sample size for p95 and p99. Never average percentiles. Wait for another observation if unknown. CPU is a fraction and GC is cumulative milliseconds. Compare step duration, spacing, phases, visibility and routing with output age and pool waits. One slow receiver does not suspend everyone.
3. Check unit, onset and cause under warnings. For db1 inspect save age for five and ten seconds plus outstanding receipts and follow-ups. Enter the warning ID and purpose under warnings. Another live process can detect a missing report and accept acknowledgement. Only a healthy observation records recovery. Search the log by alert and activation. For a missing report look for STORAGE with state=STOP in the local log. The target field identifies the store. CONTENT concerns instance data and BOOKING concerns transactions. LEASE with state=STOP signals loss of local authority. The primary route shuts down the process. A failing additional instance stops independently. A gap alone cannot identify its cause.
4. Review the complete edition under **Laufzeitwerte**. For example, `true,false,35` closes admission, disables temporary captures and sets the alert threshold to 35 ms. The default is `false,false,35`. Record prior values, targets and revision before confirmation. Reload after a conflict. Check pending processes again after restart. Roll back by proposing prior values as a new edition. Change ports, process roles, database profiles and pool sizes at restart.
5. Copy an instance key such as `grenzland@1` from the current report. Pause stops steps and rejects queued input. Resume leaves protection barriers in place. If the reply is lost, check the operation ID. Approval expires after 60 seconds. UNGEKLÄRT can mean that execution succeeded without a confirmed receipt. Inspect the original activation before taking any further action. **Offene Belege erneut prüfen** advances pending proof queries without charging twice. Block an assignment using `grenzland@1/werkstatt`. Mandatory conditions fail closed. Review version and failure before enabling again. Automatic quarantine also advances the control revision. Recheck the blocked assignment and version before requesting a fresh preview.
6. To diagnose, set the second value to true. Select an instance, assignment or an instance followed by /# and a booking ID. Recording stops at five minutes or 10000 decisions, whichever comes first. To finish early, supply the recording ID. Download a causal tree only on demand with its own reason. Gaps identify missing parents or capture boundaries. Revoke diagnostic permission afterwards. Technical diagnostics last 14 days and operation records 90 days. Chat logging is independent and off by default.

**JADV-140 · Store the frontier separately.** In CLUSTER, db1 is the booking database above. To keep the registry there too, omit JADV_REGISTRY_URL and its credentials. For a second PostgreSQL database set these additional values on both nodes. Supply JADV_DB2_USER and JADV_DB2_PASSWORD through the protected environment only. Use separate login roles without administrative privileges. Remove inherited and PUBLIC access to the other database. Allow connection and creation of the required schemas in each role’s own database. Check P136 before admitting players.

```text
JADV_DB2_URL=jdbc:postgresql://127.0.0.1:5432/areas
JADV_DB_POOL_SIZE=6
JADV_POOL_BUDGET=8
JADV_TARGET_DEFAULT=db1
JADV_TARGET_LEVELS=grenzland=db1
JADV_TARGET_INSTANCES=grenzland/public=db2
```

For initial installation the last setting wins over the level and default. Use commas between assignments. Only the public route of each configured level accepts players. For additional simulations set `JADV_RESIDENTS=drachenwiese/west@drachenwiese,grenzland/east@drachenwiese` on both nodes before enrollment. This runs the two named instances on the meadow process, without additional public ports or admission. Use `JADV_TARGET_LEVELS=grenzland=db2` for both frontier routes. Check each separate READY report and positive step_ns. For a failed auxiliary instance check the error log and withhold that instance until storage is restored. Keep registered routes configured. The limit is ten total routes. Inspect effective defaults and origins with `--check-config`. Each distinct additional profile needs two slots. If the registry uses a third profile, raise the ceiling to ten. JADV_POOL_BUDGET defaults to 36 and may not exceed 36. Sum the pools for all nodes using the same store and allow spare connections for checks and maintenance. Enforce server-wide limits in PostgreSQL. Run `--migrate` offline to enrol profiles. Repeating it never reassigns an existing zone. Changing the server address or replacing its credentials does not authorise a different physical deployment.

**Upgrade an existing registry.** Stop all servers and save all participating databases together. Run `--migrate` with the existing nodes and endpoints. Registry version 2 preserves existing instance IDs, db1 assignments, terms and revisions from version 1. It adds a maintenance barrier and permits additional routes. Install the first area edition before marking each route installed. On interruption repeat the same command after checking all physical identities. Verify every installed flag, the writer revisions and the stored release. Run P134–P136 on an isolated copy. For a downgrade stop all writers and restore the coordinated pre-upgrade set with the matching binaries. Reconcile later receipts first.

**Move an existing instance.** Resolve outstanding purchases and pending trips first. Drain and stop every process, disable automatic restarts and check every phase is STOPPED. Keep all databases online. Take coordinated backups of the registry, db1, db2 and the matching content bundle. Compare revisions and physical identities. Use the REGISTRY configuration, set JADV_MOVE_USER and JADV_MOVE_PASSWORD only in the protected command environment for an active game administrator without a pending password change. From the project root use the following example for a frontier still on db1 at revision 1. Set the jar as above.

```sh
java -jar "$jar" --stage-zone=grenzland:1:db2
```

```sql
SELECT zone, instance, target, revision, phase FROM zone_registry.zone;
SELECT instance, revision, target, decision, loads, digest FROM zone_registry.maintenance;
SELECT instance, zone, revision, loads, digest FROM zone_data.area;
```

Run the first two queries in the registry and the third on each store. Check instance, counter and digest agree and the target has revision −2. A negative revision forbids loading. Finish with `java -jar "$jar" --finish-zone=grenzland:1:db2`. Before the MOVE decision cancel with `java -jar "$jar" --cancel-zone=grenzland:1:db2` instead. Both paths publish revision 2. Clear the two administrator variables. Check the maintenance instance is null and only the selected store has the positive revision. After MOVE or CANCEL check mappings, authority and intervening writes. End the original plan with `java -jar "$jar" --reopen="$plan"` as in JADV-156. Run `--check-ready` for both nodes and then start them. Check the next load count and a single booking owner.

After an interrupted command inspect the maintenance row. With no decision and a held barrier, repeat staging or cancel. With MOVE or CANCEL repeat only the matching final command using the original revision. Do not edit the barrier or restore an older source in isolation. After publication on db2 use the entire procedure with `grenzland:2:db1` for a return. If db2 alone fails leave that zone unavailable. With registry and bookings healthy on db1 the meadow can continue. Restore the selected database and check identities, deadlines, receipts and the edition before restarting. Never create an empty replacement.

**JADV-139 · Resolve blocked travel.** Migrate zone_store to version 2 offline on db1. Require zone_registry 3 and zone_data 1. Check both HTTPS routes and the public game addresses. Each crossing costs one copper. Check the source dashboard for open trips and oldest age in seconds. Use a read-only query on db1 to trace a disputed case.

For **Reise unbestätigt**, check the original booking at the source. For **Ankunft unbestätigt**, the client prefills the approved destination. Let the player sign in with the same account after the services are available. Compare the returned zone and the original booking before intervening. A cancellation after approval ends the wait, while debit, arrival or refund are resolved by the original booking. Keep the configured address and revision of both services for troubleshooting without copying account credentials or arrival permits into logs.

If shutdown reports “Zuständigkeit verloren. Handelsbeleg nach Wiederanlauf prüfen.”, keep admission closed and allow all execution grants to expire. Do not clear ownership rows or reissue the purchase. Restart the assigned service and verify the current term. In a client left open, sign in again with the original account at the same endpoint and enter the same character to recover its receipt control. A client restart clears the in-memory key. Use the private owner and request checks below if the key is unavailable.

From schema 38 the allocation query covers carts with shared units or refill capacity. Legacy allocations have no terms. For personal carts without shared units inspect game_world.item_receipt by hero_id and the request_id formed from cart- and the original UUID. For an authorised read on db1 use psql in a private terminal. Set `\set character Hedda` with the actual character name, then begin the following transaction and run the first query. Verify the character and set `\set hero '…'` to its UUID and `\set cart '…'` to the original cart UUID without the cart- prefix. If the key is unavailable use `\set cart ''` to list candidates for that character. Run the remaining statements in that transaction.

```sql
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SELECT id FROM game_world.hero WHERE name = :'character';
SELECT a.request_id, a.shop, d.state, d.at_ms, t.payload = d.payload AS terms_match,
       d.payload = i.payload AS effect_match, r.revision, to_timestamp(r.at_ms / 1000.0) AS booked,
       r.result::jsonb ->> 'message' AS summary,
       r.result::jsonb -> 'amounts' AS quantities,
       r.result::jsonb -> 'owned' AS inventory
FROM game_world.cart_allocation a
LEFT JOIN game_world.cart_terms t USING (hero_id,request_id)
LEFT JOIN game_world.cart_delivery d USING (hero_id,request_id)
LEFT JOIN game_world.cart_received i USING (hero_id,request_id)
LEFT JOIN game_world.item_receipt r
  ON r.hero_id = a.hero_id AND r.request_id = 'cart-' || a.request_id::text
WHERE a.hero_id = :'hero'::uuid
  AND (:'cart' = '' OR a.request_id = NULLIF(:'cart', '')::uuid)
ORDER BY r.revision DESC NULLS FIRST, a.request_id;
SELECT balance, revision FROM game_world.wallet WHERE hero_id = :'hero'::uuid;
SELECT l.id, b.template, COALESCE(m.units, 1) AS units
FROM game_world.item_location l JOIN game_world.binding b ON b.id = l.id
LEFT JOIN game_world.item_lot m ON m.id = l.id
WHERE l.owner_id = :'hero'::uuid ORDER BY l.id;
COMMIT;
```

Match the shop, time, items and balance change against the accepted cart. Allocation alone does not confirm payment. Compare the receipt with the current wallet and piece IDs, accounting for later receipts and journeys. Keep uncertain cases blocked, including missing or ambiguous keys, and investigate without a manual credit. A pending journey survives shutdown of both zones. After restart request a new entry permit before activation.

```sql
SELECT origin, destination, status, arrival, hero, request
FROM zone_store.passage WHERE status = 'PENDING' ORDER BY arrival;
```

Compare the request and hero with game_world.journey and the current location. Keep identifiers private. Never export proof or resume columns. Restore the authorized destination first. From 60 seconds after planned arrival the source checks overdue trips every second in batches of 32. Verify grants, capacity, life and access at the portal and fallback spawn. Without a safe landing leave the case open. A forced password change during transit waits for return. For rollback stop new trips, reconcile each receipt, drain both zones and keep the verified store. Never reactivate by copying data or issuing a blanket refund.

If reports stop, close entry and check both databases and clock synchronization. Never reset term or delete a writer row. For rollback stop both processes, verify expiry at both targets and restore only a matched, verified deployment. Check each assignment and require a new boot with a higher term before admitting players. Never start STANDALONE on an enrolled target.

**Local compatibility.** Without a mode, file or account settings the server starts the local meadow. In database mode it prepares storage and rejects meadow logins. Start an empty store at an interactive terminal. Only there will the initial password for `admin` appear. Do not record the terminal or redirect the first run. Store the password privately until you change it. With no terminal the first run fails before account creation. Subsequent starts do not print credentials or replace a missing administrator in a nonempty store. Keep the port private. From the project root after building, use a private writable directory for embedded H2. In the admin page disconnect players and choose **Speichern und Server beenden**. Wait for save confirmation and process exit before repeating with the same path. JA015 means that the first H2 account table exists without its version. Keep the server stopped, preserve the file and restore a verified backup. For an unused installation start with a new empty path. Never enter a version by hand.

Stop if directory creation or permission tightening fails. Correct the problem before starting the server.

```sh
(
  . .mvn/temurin.sh &&
  umask 077 &&
  mkdir -p "$HOME/.jadventure/db" &&
  chmod 700 "$HOME/.jadventure/db" &&
  JADV_DB_PROFILE=h2 JADV_DB_PATH="$HOME/.jadventure/db/local" \
    java -jar server/target/quarkus-app/quarkus-run.jar
)
```

The file is `local.mv.db`. Supply the base path without a suffix or JDBC options. For PostgreSQL use a dedicated database and a role allowed to create schemas and own the two schemas. Set `JADV_DB_PASSWORD` in the process environment via your secret manager. Keep credentials out of the URL and shell history. This example uses a local instance.

```sh
. .mvn/temurin.sh &&
JADV_DB_PROFILE=postgresql JADV_DB_USER=jadv \
  JADV_DB_URL=jdbc:postgresql://127.0.0.1:5432/jadventure \
  java -jar server/target/quarkus-app/quarkus-run.jar
```

Keep `user`, `password` and `connectTimeout` out of the JDBC URL. Use the separate login settings. The connection timeout is five seconds. Use literal parameter names for TLS options.

Expect `JAdventure DB · Schema` followed by the installed version, then `Listening on:`. The history query should list every version from 1 through that version exactly once. On failure check variable names, path permissions, database reachability and role. SQLState `JA001` signals incompatible history. Never delete version rows to retry. Remove database variables only for the local meadow. Version 4 adds game_world.location. Leave via the game menu before shutdown. A crash may lose movement since the last committed checkpoint. Restore both schemas together. Check schema 41 for chat_record_sent_id on accounts.chat_record(sent,id) before investigating slow audit paging.

For a separate reference server add JADV_ACCOUNT_LEVEL=grenzland to either database command and choose an unused H2 path or an empty PostgreSQL database. The default is drachenwiese. Version 6 records this selection in game_world.realm. Older stores with stock or positions are meadow stores. SQLState JA002 indicates a mismatch. Restore the original selection or choose another database. Never change the row to force a conversion. Restore the pre-upgrade backup before running an older server.

Version 5 adds game_world.stock and game_world.item_action. Run one writer. Back up stock, request keys and characters consistently. On a write error, inspect the database and reload the inventory before retrying. Monitor the growth of the stock snapshot and request table.

Version 7 adds game_world.knowledge for fixed terrain by hero, level and page. Existing characters start without earlier discoveries. Back up these rows with locations. A crash may also lose discoveries since the last checkpoint. After restore, use the same character to check a visited landmark. Deleting the character deletes the pages.

Version 8 adds game_world.intervention and game_world.patrol. Preserve them in the same backup. Inspect recent changes with SELECT at_ms,account_id,operation,subject,old_x,old_y,new_x,new_y,old_type,new_type FROM game_world.intervention ORDER BY at_ms DESC. Timestamps are UTC milliseconds since the epoch. Treat actor references and locations as private. After a lost connection inspect the result before retrying an intervention. Creation can otherwise duplicate an item.

Version 9 adds game_world.revision. Include the whole ordered history with the realm and accounts. SELECT version,author FROM game_world.revision ORDER BY version lists the authors by account ID. Back up the private comparisons in content. Never remove individual rows. A restart reloads the same instance and all four layers.

Version 10 adds game_world.surface. Keep all versions with the revisions and personal observations in the backup. SELECT family,edition,code FROM game_world.surface ORDER BY code lists assigned symbols. Never reuse a number even if current placements no longer reference it.

Version 11 adds game_world.texture. Back up the entire table with terrain types. Audit digest, author, at_ms, origin, rights, width and height in that table. Limit access to the private evidence. Repeated identical bytes retain the first record. Permissions are declarations, so verify them independently before accepting material. Only grant wizard access to trusted authors. Close the client before clearing ~/.jadventure/textures. Missing or damaged entries are fetched again when needed.

A confirmed deletion has no undo. Reload the user list to verify removal. For recovery inspect a consistent backup in isolation first. Restoring an older world affects all accounts and may cause name collisions.

Stop all services before updates and use the JADV-156 set procedure from schema 41. For earlier standalone versions back up the closed H2 file or use `pg_dump -Fc` for the whole PostgreSQL database. Test a copy under another base path or restore with `pg_restore` into an empty database. After a failed migration, restart the previous build with the prior backup. Never point a previous build at newer data. [Storage details](ARCHITECTURE.md#database-storage).

```sql
SELECT version FROM accounts.schema_history ORDER BY version;
```

**Browser access.** On the server host itself, open `http://127.0.0.1:8788/` in database mode and replace the initial password. Before entering any credentials from another machine, configure HTTPS and verify the certificate. Set `JADV_WEB_HOST` and `JADV_WEB_PORT` separately from the game. Non-loopback binding requires `JADV_WEB_KEYSTORE` pointing to a PKCS12 file containing a private key and certificate, with `JADV_WEB_KEYSTORE_PASSWORD` supplied privately. Use a matching certificate and HTTPS. Check the printed address, port and file permissions on startup failure. Restart after changes. Keep this development build private. Before the first JDK HTTP server starts, the game defaults sun.net.httpserver.maxReqTime to 10 (seconds on the pinned Temurin build, verified by AccountWebTest.incompleteForm) and jdk.httpserver.maxConnections to 64 unless already set. Preserve the host and scheme used by the browser. Refresh forms after signing in. The same ten-second default applies to sun.net.httpserver.maxRspTime. Keep both overrides positive. The periodic timer may close slow connections later.

**Benutzerverwaltung.** After changing the initial password, open **Benutzerverwaltung**. Search by login or choose **Alle anzeigen**. **Konto anlegen** issues an initial password once. Hand it over privately. Clear **Aktiv** to block access, select **Admin** for web management and **Magier** for full inspection. Press **Speichern** on that account. At least one active administrator must remain. **Sitzung beenden** disconnects one session. **Passwort zurücksetzen** followed by confirmation invalidates all sessions of that account. Return to the account page before leaving the console. Closing registration affects both channels. Under **Figuren**, check public names and races or **Keine Figuren**. Reload after creation. This view cannot enter the world.

**Wizard permission.** Only grant this flag to people who may know every placement on the server. Clearing the flag and saving immediately disables inspection for that account. Regranting the flag requires a fresh mode activation. Role changes cannot recall data already seen. To block the entire session, clear **Aktiv**.

**Game transport.** The default account base is `ws://127.0.0.1:8787`. Use plain `ws://` only on loopback. Before remote account sign-in, require `wss://` with a trusted certificate matching the server name. For a private TLS test set `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_FILE`, `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_PASSWORD`, `QUARKUS_HTTP_SSL_PORT` and `QUARKUS_HTTP_INSECURE_REQUESTS=disabled`. Use a trusted certificate matching the host and connect with `wss://`. The web port remains separate. Never expose the local meadow externally.

A revoked session disappears from administration. The menu cannot resume it. Preserve all prior user settings, including files in `~/.jadventure/`. Only the [explicit confirmation at startup or during manual review](USER_GUIDE.md#enter) can authorise removing former layouts.

Frequent full frames during a visit indicate missing acknowledgements or reconnects. Compare sequence and base numbers per socket. Do not log message contents. Deploy the account client and server together.

P35 measures short trips with up to 100 connections on loopback. Account preparation runs separately. The result gives no capacity guarantee for sustained activity, large worlds or remote networks. Use only a disposable local instance for these checks.

The H2 file stays open even with no players. Stop the service and wait for it to exit before copying the file or opening it with a different process. Do not append JDBC options to JADV_DB_PATH.

**Connection pool.** In database mode optionally set `export JADV_DB_POOL_SIZE=6` before starting. Allowed values are 2 through 32. Invalid settings prevent startup. Budget this many working connections per server. Standalone operation requires one extra connection to keep the H2 file open or to hold the exclusive PostgreSQL service lock. In standalone operation allow only one service per database at the operating system level. Keep service connection monitoring active. If it fails, terminate the process completely. The database refuses subsequent bookings by a previous process once a successor starts. Automatic failover requires CLUSTER. In Benutzerverwaltung, Pool shows current loans, frei the available open connections, Maximum the configured ceiling and Wartende the queued requests. Counts can change between readings. A saturated pool waits up to two seconds for a slot. Check long transactions and database health before raising the limit. Verify the last result before repeating a failed action. Stop and restart with the new setting. Use `unset JADV_DB_POOL_SIZE` to restore the file setting or the default in its absence.

A fixed zone shares the booking pool for the same URL, user and password. Budget two additional connections per server for a separate registry profile. Manage live sessions and password changes on the serving node. Its session list is local. Roles and group membership span the deployment.

Deploy matching server and client builds together. Use Grenzland only on a trusted test network. Each viewport now uses personal terrain. Keep the legacy profile service separate. Its full-map protocol has no exploration filter.

### Import an authoring edition into H2

Initialize a new local H2 file in a dedicated test directory. Run the administrator setup in an interactive terminal and retain its one-time password securely. Run the commands from the project directory. Before import the world definition, both race starts, their public levels, their small maps and referenced content have to pass validation. Provide a complete package or an authoring directory. For runtime media set `JADV_WORLD_MEDIA_APPROVALS` to the separately reviewed JSON file with paths and digests.

```sh
export JADV_MODE=STANDALONE JADV_DB_PROFILE=h2 JADV_ACCOUNT_LEVEL=jadventure
export JADV_DB_PATH=/tmp/jadv-first-import/world
java -jar server/target/quarkus-app/quarkus-run.jar --migrate
java -jar server/target/quarkus-app/quarkus-run.jar --initialize
java -jar server/target/quarkus-app/quarkus-run.jar --import-world=/tmp/jadv-world-package
java -jar server/target/quarkus-app/quarkus-run.jar --check-world
java -jar server/target/quarkus-app/quarkus-run.jar --check-ready
java -jar server/target/quarkus-app/quarkus-run.jar --export-world=/tmp/jadv-world-restored
```

Create the database and export parent directories first. `--check-world` checks the stored content edition. A repeated identical import confirms the existing edition. After a failure, check and correct the source, then retry. The export recovers the stored file bytes and keeps accounts and saves separate. Use `content/JAdventure` for the supplied trial. After a successful readiness check, start the server with the same variables and no arguments. Humans and orcs start on the two imported flat test levels. Animal placement and travel follow in separate stages.

### Edit local world projects

Build the client with `./mvnw -pl client -am -DskipTests package` and launch `scripts/world-editor`. Open a project folder or its `World.json`. You can create a world or make a separate working copy. To open a checked full export, choose the export and a new working directory. The editor profile keeps the ten most recent projects that are still accessible.

Open several files in the tree. Each tab marks pending edits. Switch tabs to edit definitions together. Undo and redo apply across the project. Check diagnostics before saving. When an external change conflicts with your edits, the editor shows the affected paths. Compare the disk version with your drafts before reloading. The existing world and part editors remain available through [Editor.command](../Editor.command).

Select a definition and open **Felder**. The field shows its effective value and origin. Enter a local JSON value and choose **Übernehmen**. Enter list values in their intended order. Edit translated text by language and check the default language. Choose **Zurücksetzen** to remove a local value and restore inheritance or the default. Search for fields and uses. Select a **Verwendet in** entry to open its source definition.

For **Umbenennen**, supply a complete project path in the same definition kind, such as `NPCs/Settlements/Hare.json`. Review the updated references before saving. **Löschen** refuses a definition that another file uses.

In **Einzelimport**, choose a checked export directory and select a definition by path or UUID. Enter approved checksums for additional media. Review the dependency preview and resolve any conflicts. Confirmation adds the selection to the shared draft. Save to install the definition files and required media. [P199](ACCEPTANCE.md#p199-check-definitions-and-their-uses).

### Edit map layers and read NPC corrections

Open a level tab and choose **Karte**. The eye and lock controls independently govern visibility and editing. Select a creature area, its shape and placement values. The map shows proposed homes. Review diagnostics and apply a valid preview to the draft. The terrain brush edits one cell in its owning chunk. Save as for other project documents.

For an hourly report, enter the authored level with a wizard character. Run `scripts/world-content release ADDRESS LOGIN CHARACTER corrections REPORT.json` in a terminal. Open the report under **Korrekturen** on the map. Hours start at zero and follow the current activation's simulation clock. The report retains the current and previous hour. Cell and hour totals count successful corrections. The level total deduplicates affected NPCs and lists no identities.

### Check and edit quest workflows

In a quest tab choose **Questablauf**. The graph shows the current trial state in the open tab. Accept the offer, mark collection goals complete for the trial and check delivery or abandonment. Edit sources, local dialogue and rewards in **Ziele**, **Gespräche** and **Lohn**. Send an edited field to the local draft with **In Vorschau**.

Check the preview and choose **Übernehmen** only after it passes. One undo action restores the quest and its edited dialogues. **Speichern** writes the approved draft to the project.

### Play the current draft

Select a point on the level map and click **Hier spielen**. Choose the race, vocation, rank and equipment profile. The trial opens the current draft copy with its own local account store and ordinary game window. Close the game window or choose **Spielprobe beenden**. The editor keeps the draft open.

Choose **Modellvorschau** in an NPC or model tab. The preview shows the clips, ground level, collision boundary and contact time. Use **Trefferphase** and frame stepping to inspect a pose. In model definitions, **Zuordnung übernehmen** transfers your clip assignment into the project draft.

### Release world contents on the running account server

Export the active edition while the local H2 service is stopped. Create the complete package edition with `scripts/world-content export` and the export as `--base`. Build the server from the matching client revision and start the service. Sign in with an existing character on a wizard account. The terminal prompts for the password. `publish` opens the preview. Type `freigeben` to confirm. Proposed removals also require `entfernen`.

The bundled starting world pins four animal GLBs to their reviewed paths and digests. Preview rejects missing or altered files. New matching instances use the effective edition. Living instances retain their data. Media from another authored world need separate approval. The client resources arrive in the client archive.

```sh
scripts/world-content release 127.0.0.1:8787 wizard CHARACTER status
scripts/world-content release 127.0.0.1:8787 wizard CHARACTER publish PACKAGE
scripts/world-content release 127.0.0.1:8787 wizard CHARACTER rollback REVISION
```

Substitute the account, character, package path and revision from your world. Use the effective revision number from status as the rollback target. If the base is stale, export the new active edition and review the draft again. Confirmed maps switch at the next safe load. A loaded map continues in its selected edition. The common restart adopts confirmed balancing factors. The [activation check](ACCEPTANCE.md#p168-check-the-activation-plan) uses a disposable H2 store.

Before confirming a factor release, read the equipment impact in the terminal. The preview groups actual pieces by location and changed values by class, and separately counts old pieces without points. Read the block reference and the hunting yield while inspecting the same package. Approved factors wait for a common restart. The supported H2 profile uses one standalone process per world database. The server tests compatibility again at startup against the current holdings. In case of incompatibility, inspect the preview again against the current state. Confirm a rollback using the original revision, then restart into the new rollback revision.

Use `java -jar server/target/quarkus-app/quarkus-run.jar --simulate-world=content/JAdventure` for unchanged authoring sources. It returns a JSON report independently of an account database and play session. In the Wizard channel, `scripts/world-content release 127.0.0.1:8787 wizard CHARACTER preview-fights PACKAGE` displays the report for a proposed package. The `publish` command reads the finished review for a combat-relevant change before confirmation. Wait for the analysis and inspect any warnings. The report remains accessible during a temporary simulation step delay. Confirm once the game is running again. A blocker explains why the active edition remains in place.

### Launch local attempts

Open a terminal in the project directory. The [launcher](../scripts/world-local) uses separate directories for each world and for the test profile. Run it without arguments to resume the last JAdventure attempt. Pass `--new` to create a fresh store. The launcher prints the selected directory. Choose account play in the client and connect to `127.0.0.1:8787` for JAdventure. Use `127.0.0.1:18787` for the isolated test world. Select `--world=drachenwiese`, `--world=grenzland` or `--world=demo` for the existing profiles.

```sh
scripts/world-local
scripts/world-local --new
scripts/world-local --world=grenzland
scripts/world-local --test --new
```

An explicitly prepared attempt contains six empty player accounts, an administrator and a separate account with editing rights. The generated `access.json` stays in the private attempt directory. Stop the server before running the [isolated scenario](ACCEPTANCE.md#p167-check-local-attempts-and-test-mode). A resumed test world uses its existing accounts.

## Monitoring and restore
<!-- doc: id=monitor.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-43 JADV-65 JADV-66 JADV-67 JADV-68 JADV-69 JADV-73 JADV-74 JADV-75 JADV-76 JADV-77 JADV-78 JADV-79 JADV-80 JADV-81 JADV-82 JADV-83 JADV-84 JADV-85 JADV-86 JADV-87 JADV-88 JADV-89 JADV-90 JADV-91 JADV-92 JADV-93 JADV-94 JADV-95 JADV-96 JADV-97 JADV-98 JADV-99 JADV-100 JADV-101 JADV-102 JADV-103 JADV-104 JADV-105 JADV-106 JADV-107 JADV-108 JADV-109 JADV-110 JADV-111 JADV-112 JADV-113 JADV-114 JADV-115 JADV-116 JADV-117 JADV-118 JADV-119 JADV-120 JADV-121 JADV-122 JADV-123 JADV-124 JADV-125 JADV-126 JADV-127 JADV-128 JADV-129 JADV-130 JADV-131 JADV-132 JADV-133 JADV-134 JADV-135 JADV-136 JADV-137 JADV-147 JADV-148 JADV-149 JADV-150 JADV-151 JADV-152 JADV-153 -->

[Actions and conditions](#actions-and-conditions) · [Inventory and effects](#inventory-and-effects) · [Groups and movement](#groups-and-movement) · [Combat and enemies](#combat-and-enemies) · [Revival and rewards](#revival-and-rewards) · [Character development](#character-development) · [Economy and crafting](#economy-and-crafting) · [Reputation and quests](#reputation-and-quests) · [Content authoring](#content-authoring) · [Reference game and checks](#reference-game-and-checks) · [Operating the server](#operating-the-server)

### Actions and conditions

**JADV-73 · Private resync.** On a protocol warning compare account versions before investigating credentials. Use the same character to recover after a gap. A stale connection must be rejected. Check recipient data in isolated tests only. Never log the full private frame or resume token.

**JADV-152 · Check a stopped trip.** In the instance report compare changes in Wegknoten, Prüfungen, Warteschritte, Umplanungen and Suchgrenzen for ordinary account journeys. These count candidates, clearance checks, active waits, attempts after a failed step and exhausted searches. Wege records process timings. Check the active instance and time window before comparing totals. On repeated exhaustion try a nearer waypoint and reproduce with P148. No database or protocol upgrade is required.

**JADV-151 · Check a failed delivery.** The account limit is 4,096 bytes for input and 262,144 for replies. A transport block carries at most 32,768 bytes. Inspect sizes and cancellation counts without recording credentials or payloads. After a disconnect, wait for a fresh authorised view and check any pending receipt by its original identifier. Repeat P147 if allocation rises at unchanged size. The platform-thread counter cannot measure virtual socket workers. Compare pauses and the live request times in P128 separately.

**JADV-150 · Recover a delayed view.** Compare delivered updates, personal rebuilds, queue waits and simulation time in P129. If only one viewer falls behind the 4,096 stored locations, let that connection obtain a fresh baseline. Keep the instance running. A full delivery window allows at most four pending changes and 512 KiB. After two seconds without progress the affected release expires. Check an outstanding receipt by its original key. For repeated losses inspect writer time and connection backlog before restart. No history needs restoring from storage.

**JADV-149 · Switch object transport.** Update all clients and servers together. Protocol 3 now also requires feature 32 before login. No schema change. On a gap check for a filtered response with base zero. Read the original receipt before taking any further action. Rehearse P145 on a disposable database before reopening.

**JADV-148 · Upgrade terrain transport.** Finish sessions and install protocol 3 on both clients and servers. Check P144 before accepting logins. A failed greeting with version 2 or missing feature 16 requires matching installations. An isolated gap requires only a fresh authorised view for that connection. Keep the exploration database intact.

For CLUSTER disable restarts, stop all nodes and back up the registry, db1, db2 and matching content together. In the registry run `SELECT zone, instance, revision, target, phase, protocol FROM zone_registry.zone ORDER BY zone`. Expect STOPPED for every row and a single previous protocol 2. Keep the routes unchanged. On the REGISTRY node run `java -jar "$jar" --migrate`. The same query must now show protocol 3 with identical instances, revisions and targets. Run `java -jar "$jar" --check-ready` on each node. On disagreement keep access closed. For rollback before reopening restore the coordinated backup and the matching prior client and server builds. Never edit the versions by hand.

**JADV-147 · A dark map.** Wait for the next authorised window and return the camera to the character. If both views stay empty after reconnecting, check the selected server, character and instance. Preserve the exploration store. Repeat P143 before reopening a level with inconsistent views. Check `python3 -B scripts/check-accounts.py --frontier` after a full build. If only custom fields stay dark, check the current visit and its permission to read the matching version. Never replace a missing release with editor content.

**After a missing view.** Read the flow lines from [P128](ACCEPTANCE.md#p128-role-playing-load-tests). Compare applied views (applied), gap reports (rebuilds) and scope changes (withdrawals) per driver across reconnects. A gap requires a new filtered baseline. If one profile receives another player’s private data, stop delivery, retain only technical counts and verify both profiles again before resuming.

**JADV-146 · Check sight costs.** Compare Sichtlinien over the same movement and obstacle sequence. The count includes exact object and terrain checks. A low count alone does not establish correct visibility. On a discrepancy keep the affected level closed. Use a rebuilt package with the area shortcut disabled following P142. Compare the affected personal window before admitting players.

**JADV-145 · Check page pressure.** Compare Seiten, Verdrängt and Erzeugt with Bereiche aktiv. Bezüge counts reverse links and Grob counts observations requiring complete invalidation. An empty area may retain pages. A patrol on an adjacent page still moves every 50 ms. Under load omit optional reads ahead. After 40 steps without demand only deadlines remain. Activation retirement is separate. If geometry fails to load, leave admission closed and recover the same version. Never clear personal exploration as a cache repair.

**JADV-144 · Diagnose an extension.** Read the affected level’s Ereignisse line. Check Empfänger, Aufrufe, Spitze, Timer and Über 5 ms (A-116). In a controlled reproduction inspect `events.trace.tree(origin)` in the debugger. Follow parent IDs, step, phase, assignment, implementation version, verdict and nanoseconds. Compare decisions separately from times. Omit player data. Check P140 if an action disappears. A chain stops at depth 16 or 256 successors, a delivery at 256 responses and a dispatcher at 4,096 outstanding alarms.

After three faults or a single callback over 50 ms the assignment loses its alarms. A 500 ms stall fences the activation. Keep it closed. Resolve pending orders by receipt, drain the service, correct the deployed implementation and restart with a compatible release. Keep all versions required by existing bindings. A non-cooperative callback may survive until process exit.

**JADV-74 · Server events.** Inspect Ereignisse, Fehler, Timer and Laufzeit ns in the administration report. Check assignment, exact contract version and category on failure. Restore the last compatible server and assignment configuration, then reload the world. In-process callbacks cannot be forcibly terminated safely. No client message or durable NPC state is generated by dispatch.

**JADV-75 · Visitor conditions.** If an offer is missing, check the selected actor, direction, current time, contract version, typed property definitions and existing draw. A disabled known value differs from an unknown key. Check these on the server. Keep secret conditions and other visitors’ states out of player messages. No database or protocol upgrade is required.

**JADV-76 · Village smith.** If no conversation appears, verify the account meadow, distance, line of sight and that simulation writes are enabled. Reopen an expired offer. Back up the entire database before upgrading. Roll back by restoring that copy with the matching binaries. Do not copy contact rows between characters.

### Inventory and effects

**JADV-77 · Stack quantities.** Before installing, back up the database including bindings. For a quantity discrepancy compare item_lot, item_location and the historical receipt in a restored copy. After a successful merge the incoming UUID can be absent. Do not replay an old action with a fresh key. Restore the entire backup and its binaries for rollback.

**JADV-78 · Bags and sets.** For a rejected set, check character, exact UUIDs, conflicting slots, filled bags and remaining direct places in an isolated copy. An identical item with another UUID does not satisfy a saved reference. Back up the entire database before upgrade and use the matching application when restoring. Never edit a placement on its own.

**JADV-79 · Effective values.** When a bonus appears missing, check its source, activation location, stacking policy and the character’s current maximum. Reload the underlying items. Never write a derived result into permanent growth. Inspect hidden sources only in a verified privileged context. A cycle, incompatible group policy or numeric overflow requires correction of the definition.

**JADV-80 · Timed effects.** For apparent missing pulses check time basis, immunity, source, active instance and original next deadline. During storage pause only real time expires. Restore the cause, never synthesize missed ticks. In this version the timer snapshot is a storage interface. There is no automatic persistent spell list at login.

**JADV-81 · Item variants.** Before updating, back up the entire database. For missing benefits inspect wear, expiry basis, location and binding on a restored copy. Repair restores condition only. Real time uses UTC and active clocks use the loaded session or instance. Do not copy individual rows between releases. Restore the matching binaries and full snapshot together.

**JADV-82 · Ground and storage.** Back up the complete database before migration. Check clock, level key and both deadlines on a recovered copy. A public piece remains unique. Do not recreate it from a spawn or change the deadline when restarting. For missing weight or effects check bank placement first.

**JADV-83 · Personal tools.** If a transfer fails, reopen the tool, check weight, capacity, current contact and the latest receipt before retrying. Local bindings live in shortcuts-UUID.properties under the user’s .jadventure directory. Restore only the affected character file while logged out. A layout reset keeps bindings. No shortcut or local file grants authority. In `~/.jadventure/` only an empty `attack-friendly-<UUID>.enabled` marker disables protection. After a write error the current visit is protected. Check the saved choice on return. Keep other sessions closed while restoring a backup. Inspect conflicts in `.character-*/previous` privately before restoring any file. Writing requires hard links. Check directory access and the file system first.

### Groups and movement

**Private run deadlines.** Publication records the idle timeout, exit deadline and optional time limit in minutes. Blank fields use one hour of idle time and a 15-minute exit window with no time limit. Changes apply to runs opened afterwards. Idle time starts when the last active or reconnect-reserved seat becomes free. These deadlines continue in real time while the service is offline.

**Publish a private map.** Under **Offline-Map freigeben**, choose **Private Durchläufe**. Leaving the seat field blank uses the configured full group size. A positive value applies to newly opened runs. Public and private access use separate stable map keys. The preview shows the access policy and capacity. [MapReleases](../server/src/main/java/org/jadv/server/content/release/MapReleases.java).

**JADV-204 · Check a private authored encounter.** Release the checked `Levels.encounters` reference with the boss placement. An authored `visibility: PRIVATE` level uses a checked own-entry passage and the configured full group size. The active area or run restriction follows the declared scope. A connection can resume the same reserved stay. If a victory is missing, check durable stage receipts and the live attempt separately. [P207](ACCEPTANCE.md#p207-check-boss-attempts-access-and-reset)

**JADV-84 · Adventure groups.** Set JADV_GROUP_SIZE before server start. A value outside 2 through 6 prevents startup. Check session time, current leadership, outstanding offers, explicit exit and old combat reservations if admission fails. A standalone restart clears all groups. In CLUSTER, reconciliation removes members of expired activations. Groups with at least two members on surviving servers remain. Do not restore groups after complete loss of the deployment. Set JADV_GROUP_SIZE identically on all nodes. Before changing it, sign everyone out, stop all writers and wait for their grants to expire. Once all earlier activations are gone the new size may replace the empty roster.

**JADV-85 · Group visibility.** Check the configured distance at startup and the group, connection, identification and active effects when following stops. No durable pin cleanup is required. Never repair missing permissions by copying another visitor’s map.

**JADV-86 · Live chat.** Back up the complete database before migration. Set JADV_CHAT_GROUP, JADV_CHAT_SYSTEM, JADV_CHAT_SAY and JADV_CHAT_WHISPER independently to OFF, META or CONTENT before startup. OFF is the default. JADV_CHAT_CONTENT_DAYS defaults to 7, JADV_CHAT_META_DAYS to 14. Use 1 to 365 days. If any channel uses CONTENT, the text retention period must be at most the metadata period. With only META or OFF the unused text period imposes no such limit. Disclosure precedes input. The first cleanup runs with session expiry, then hourly. After failure retry in one minute. Reads exclude expired content immediately. Turning off new records still allows expiry of prior ones. Leave Fortsetzung blank on the first read. After 100 rows copy the timestamp/UUID pair from Fortsetzung into the form, keep the same range and reason and submit again. Each page records a separate access. A full final page may lead to an empty page. For a live check build with tests and run `python3 -B scripts/check-accounts.py --social` on a desktop with a local display. Expect the controlled failure followed by two successful exits. Check the notice with a disposable account before inviting users. If a conversation appears empty after a reconnect, test a new message. Keep messages, names and credentials out of support logs.

**JADV-87 · Local travel.** Back up all tables before migrating. Preserve JADV_ACCOUNT_LEVEL as the initial deployment. Set JADV_LEVEL_CAPACITY to a positive visitor limit per map. If confirmation is lost, check the last receipt and the current unique location before intervening. The deployment map remains the only target for persistent wizard edits. The other map supports inspection. Active locks prevent admission. A failed checkpoint delays unloading. While a journey is uncertain both levels wait. After immediate readback, retries are limited to one per second. Restore database availability and let the server resolve the receipt before moving characters. After the 30-second reconnect window sign in again. Upgrade client and server together for waiting and resync. No schema change. Load the account and active roster before rotating the credential. A temporary read failure preserves the current offer or resume deadline. Stopping movement and attacks never waits for a revival receipt. A failed career lookup leaves neither a body nor a strength entry. Immediately retry entry.

From the project root, run `./mvnw -DskipTests package` and `python3 -B scripts/check-accounts.py --travel` in a graphical session. The runner creates a temporary H2 store and profile and closes the client after both crossings. Expect `OK: real portal in both directions and private inventory`. On failure keep the current server and local profiles intact. Repeat with the packaged build from the same source revision and check the printed failed step. For a live report record the original and expected levels, time and confirmed visit without copying the player save.

**JADV-134 · Empty levels (A-105).** In the account configuration file set JADV_IDLE_SECONDS=15 and restart the isolated service. Valid values are 1 to 86400 seconds. An environment value takes precedence. Remove the setting in both places and restart to restore 60 seconds. Compare Aktivierungen, Aufenthalte, Inventare, Levelversionen, Bereiche, Timer and Abonnements in the server report before and after the last departure. Check Reise offen and Belege offen before intervention. Restore storage and wait for confirmation. Never force release on a timeout. Compare several identical rounds under P130 before diagnosing retained memory. JADV_EXPLORATION_PAGES sets the clean page limit per visit from 16 to 16384 (default 128, A-106). Erkundungsseiten totals all stays and reserved arrivals. Each visit can exceed the limit until a save succeeds. A cold read currently waits for storage.

**JADV-153 · Diagnose a crowded level.** In the level report read Laststufe, CPU ns and Messungen together. The count excludes steps without a worker CPU clock. Eingangsalter ns describes the oldest waiting input now. Maximum bei Schritt ns is the largest age seen at a cutoff. Compare Schrittdauer with Startverzug. A slow connection uses its own credit. Compare wait and build times for that guest before changing the simulation pool. A large wave can increase view wait even with short build times. Check Startverzug and Pausen as well. Only two projections at a time compete directly for each writer lock.

**JADV-188 · Check repeated NPC corrections.** Open the wizard inspection for the affected level. Compare the location, movement and outcome across the current and previous simulation minute. A high count for one NPC indicates repeated attempts in the same cell. The development report provides the corresponding rows by level without individual NPC identifiers. Use the layout and access rules from that activation when reproducing an unplaceable outcome.

**JADV-176 · Check personal animal loot.** Keep the original piece claim in **Persönliche Abholung** when the bag is full. After a lost reply, look up the original request receipt. A body disappearing later leaves collected items and existing claims intact. Trace a failed delivery using the victory attempt and the current character. Personal amounts are visible only to the corresponding account visit.

**JADV-192 · Check a personal victory receipt.** Use the attempt identifier and affected character. The original decision preserves the recipients at defeat. For an unresolved claim, check the original receipt, the published eligibility rule and the confirmed area at that step.

**JADV-177 · Check a local merchant payment.** After an interrupted confirmation, retrieve the original receipt through **Buchung prüfen**. To obtain another preview, address the specific local merchant again. Suitability belongs to the character who opened the offer.

**JADV-181 · Check dialogue release.** After confirming the release, use an ordinary account to start a new conversation with the affected cook. Its group changes from waiting to effective. Open offers retain their original edition. Use the two visits in [P183](ACCEPTANCE.md#p183-check-cooks-and-quest-runs).

**JADV-178 · Reconcile a quest decision.** Read the original receipt from the journal or conversation. Use the same character and original decision key. Check that the run ended once and that the wallet and experience agree with the confirmed outcome. [P186](ACCEPTANCE.md#p186-check-quest-delivery-and-abandonment)

**JADV-191 · Recover a pinned objective.** Sign in as the same character and open **Ansicht → Angeheftet**. Compare its count with the collected pieces in the journal. The old pin clears on a character switch. [P187](ACCEPTANCE.md#p187-check-private-quest-details-and-pins)

**Rehearse the first playable world.** Start a fresh H2 game with the bundled edition. Repeat the class, continuity and client checks in [P188](ACCEPTANCE.md#p188-rehearse-the-first-playable-world). Run the local native check with `python3 scripts/check-accounts.py --m1-native /tmp/jadv-m1-evidence`.

The load limit covers fresh entries. A booked arrival or refund still checks authority and safety. Check Inventar offen and the age of the oldest write before stopping. Keep the reservation through a lost acknowledgement. Use the same key to check the receipt again. Let pending work drain before reverting. A stock conflict may temporarily refuse another synchronous change. Retry after the first booking settles. Death settlement and replenishment take priority after sustained contention. A cold inventory counter shares the reader limit. It can wait two seconds for admission and eight seconds for its result. Even during a checkpoint pause the server retries outstanding death settlements. Wait for the booking and checkpoint to clear before resuming play.

NORMAL allows speculative terrain reads every 250 ms, REDUCED every 500 ms and ESSENTIAL only required reads. No preloading during catch-up. Three consecutive one-second windows with serial p95 above 35 ms or increasing excess backlog move one grade down. Ten consecutive windows below 25 ms without excess backlog move one grade up. An empty second breaks both streaks. At ESSENTIAL and four due steps new arrivals can see «Gebiet ausgelastet.». Wait for recovery and retry. Existing combat, revocations and booked actions retain priority. The immediate pause at ten due steps still applies. Never clear a pending receipt to reduce the queue.

**JADV-135 · Level scheduling.** Set JADV_SIMULATION_THREADS=2 in the account configuration and restart. Use 1 for the serial comparison and at most 16 (A-107). Ausgesetzt counts deferred turns without time advance. Read Taktabstand, Startverzug, Schrittdauer, Bildwartezeit and Bildaufbau per level. Compare the six phase measurements to the 35 ms work target with 15 ms reserve. Check Eingang, Spitze and Rückstand before increasing capacity. Two catch-up steps at most per 50 ms interval. At ten due steps the affected level pauses and rejects new actions. A timely wake resets the grid. If Beendet remains true, isolate the failed activation, check pending receipts and recover from a consistent state. Do not retry a purchase under another key. The max field covers the lifetime of the series. For 15s it covers the last 15 seconds among the most recent 6000 values.

**JADV-143 · Check unexpected overload.** Compare current strength, remaining equipment time and carried pieces after reconnecting. Exclude bank and buyback. Reproduce with P139 in isolation before correcting a rule. The server rebuilds personal projections on load. There is no separate index to migrate or repair.

**JADV-142 · Check stock after a disconnect.** Stop all writers and back up the deployment before migration 39. Upgrade all writers together. Earlier servers do not maintain stock_version. For rollback restore the complete backup with matching binaries. Never remove individual markers. With admission stopped, check the original receipt and any associated delivery as above. If versions move backwards, stop the service and verify the database identity and backup before restarting.

Compare the private report before and after the same operations. Vollbestand counts all ItemLedger.load calls inside Database.transaction. Handelsbestand measures personal reads. Bestandswiederverwendung counts validated hits. Bestandsabgleich measures recovery of changed holders. Handelsdauer covers worker execution including payment and immediate delivery. Timing rows show counts and milliseconds since startup and for the last 15 seconds. On an idle service two previews should add no full reads. Separate startup from the measurement.

**JADV-141 · Recover a delivery.** Stop writers and back up the entire deployment before migration 38. Keep the matching binaries. In the report check Folgeaufträge for outstanding count, oldest age in milliseconds and Klärung. Ungeklärt means the check failed. Zustellung ausstehend with counts means the queue remains readable. Character deletion must wait for pending deliveries. Check db1 and its writer authority. Stop admitting affected orders if age keeps growing. Use the read-only allocation query above. PENDING with a matching effect awaits acknowledgement. Without an effect, restore the compatible receiver and let the next pass run. DONE requires matching terms and effect. For REVIEW, inconsistent evidence or a missing personal receipt, isolate the order and compare the original evidence in a protected copy. Keep keys, balances, holds and receipts intact. Neither age nor a missing reply permits release. Resume with a compatible receiver after reconciliation. Never run schema 37 binaries against new orders.

For a dispute after confirmed character deletion the name may have been reused. The personal receipt and allocation disappear on deletion. Inspect outstanding commands directly with authorised read-only access on db1, using the original UUIDs. Missing personal evidence without confirmed deletion still requires investigation.

```sql
SELECT d.hero_id, d.request_id, d.state, d.at_ms,
       t.payload = d.payload AS terms_match, i.payload = d.payload AS effect_match
FROM game_world.cart_delivery d
JOIN game_world.cart_terms t USING (hero_id,request_id)
LEFT JOIN game_world.cart_received i USING (hero_id,request_id)
WHERE d.state IN ('PENDING','REVIEW')
ORDER BY d.at_ms, d.hero_id, d.request_id;
```

**JADV-136 · Outstanding writes.** Back up both schemas before migration 37. Read Aufnahme for dispatch wait, Ausleihe for connection acquisition, Sperrzeit for measured locks within SQL, SQL for transaction body including mapping, Commit for completion and Rückmeldung for delivery delay. Do not add overlapping measurements. Compare Ältester with Sicherungsalter. Under normal load allow five seconds for resources and effects, ten for position and exploration. When Sicherung pausiert is true, check for saturation, failed captures and lost authority. Restore storage for a new asynchronous capture. If Schreibrecht verloren is nonzero, isolate the writer and reconcile the active visit before restarting. Versetzung offen indicates a pending teleport audit check. Watch Handel offen and Belegprüfung. An eight-second caller timeout leaves admitted work in place. Restore storage and wait for receipts before retrying an administrative stop. A stop with unresolved work is a failure. Never reopen the previous writer on live data. Quiesce both writers and restore a matching backup with its server version.

**JADV-137 · Changing versions.** Drain connections, reconcile outstanding receipts and switch desktop and server together. Open new sessions with a fresh greeting. For rollback repeat the same steps with the previous pair. Allow 4160 bytes inbound and 256 KiB outbound at the proxy. If a client repeatedly loses its view, check withdrawals, rebuilds, writer delay and retained bytes against A-109. Preserve the receipt keys. Never retry a purchase to test connectivity.

**JADV-88 · Stop confirmation.** In a test account hold W, switch windows and return. Check the position and wait for confirmation before submitting new orders. If the stop is refused, the connection closes. Check the server session and resume before acting. On re-entry check the local protection switch for this character. Back up [tool layouts](#start) separately.

### Combat and enemies

**JADV-89 · Weapon timing.** Check the action phase and last confirmed equipment revision before retrying a switch. Interrupted storage cancels the pending change. No costs accrue for standing still.

**JADV-90 · Ability sources.** Back up the database before migrating. Restore both skill tables together with the hero. An interrupted preparation releases the reservation. When a reply is lost, query the existing receipt with the same request and selection. Check the real-time deadline before interpreting a missing action as failure.

**JADV-91 · Damage components.** When checking a reported value record the server draw sequence and equipment. Inspect the personal calculation separately from the final health change. A full immunity can leave zero. Reproduce invalid inputs on a test map.

**JADV-92 · Simultaneous healing.** Compare offers, credits and shield balances from the same step. An absorption is credited to its caster. Use effective healing for threat. Check both recipients when investigating a transfer.

**JADV-93 · Spell release.** Check the learned source and real cooldown, then movement during preparation, silence and line of effect. A visual impact requires no new message. Keep temporary companions out of saved character state.

**JADV-94 · Combat participation.** Check the route, any active lock and the destination before diagnosing a refused crossing. A fighting character can leave through an ordinary exit. The ten-second wait applies to signing out. A special return after group withdrawal requires the combat status to clear. Lost connections stop voluntary movement. After the 30-second reconnect window a fighting body remains until recovery or death. An authenticated new login may take over. Check the original captain when a seat remains locked.

**JADV-95 · NPC threat.** Inspect active combatants and home position before diagnosing a chase. Anonymous sounds and ordinary passers-by leave no history. The NPC does not keep a lasting player record. Former opponents are not a basis for rewards.

**JADV-96 · Boss attempts.** Set JADV_FRONTIER_BOSS=true before loading the frontier to opt into inclusive combat. By default the encounter remains open. A sealed instance rejects ordinary entry, travel and departure. Use authenticated takeover after the resume interval. A trusted administrator can abort the exact trial through the session service. This internal operation has no web button. Restart discards incomplete attempts.

**JADV-97 · Combat display.** If a target disappears, check visibility before inspecting latency. A pose alone does not confirm damage. Closing both tools suspends these reads unless slot 5 is bound. For a disabled rank check the original source, cooldown and reservation. Never repeat a cast automatically. Use the private combat log to distinguish public gestures from confirmed hits. Local history ends with the play screen. A lost cast reply permits up to five read-only receipt requests per recovery even with both tabs closed. An absent receipt is inconclusive. Check resources and private events before another attempt.

### Revival and rewards

**Milestone claims after an outage.** Restore the complete game-world database. It contains milestone receipts, pending pieces, collection receipts and each character's recorded play time. After restart the beneficiary can redeem an outstanding claim outside the original run. The server does not charge time spent during the outage.

**JADV-98 · Death and recovery.** During a sealed attempt only internal combat rescue is available. If a reply is lost, inspect the current life and retry the same choice. A confirmed ordinary return grants three seconds of protection until offensive action and reduces outgoing damage and healing by 20 % for 60 seconds. Even without an instance lock, wait for the individual combat clock to clear before offering the start point.

**JADV-99 · Contribution and eligibility.** Other eligible groups can qualify for loot through step 19 of the encounter. From step 20 onward they need JADV_OPEN_DRAGON_LOOT=true. This never bypasses instance entry locks. The default is off. The smith returns after 30 seconds, the dragon after 180 seconds if the spawn is clear. An unfinished trial has no restart award. Check the victory receipt before investigating missing payouts. Permanently deleted heroes have no new share. Never recreate their wallets manually. A successful taunt is a hostile contribution and can open the same one-second window as damage. Failed attempts earn nothing.

**JADV-100 · Personal advancement.** Inspect the character and cause before repeating an award. Keep the same table version and input. At a higher cap keep earned ability points and apply only the remaining experience to normal levels. Ability points cannot be spent yet.

**JADV-101 · Quality and opt out.** Maintain positive coverage for every class. A missing gold mage variant blocks the table. Ordinary equipment chances are 20/30/10/4/0.9/0.1 percent with 35 percent for no equipment. The final boss uses 0/0/50/35/14/1 percent. A zero weight cannot receive a bonus.

**JADV-102 · Victory and collection.** After interruption check the original attempt and personal history. Never repeat a draw or manually add a missing notification as a new reward. The window shows the latest 30 decisions and up to 100 pending positions. A full bag preserves the selection. Missing a notice does not justify a manual credit. Compare the receipt and balance before taking action. On an uncertain collection check the current purse and the original receipt. An absent receipt leaves the output uncertain. Do not copy a receipt between character files. Departure clears the local copy. The inventory ledger keeps the committed item movement.

### Character development

**JADV-103 · Choosing a class.** After a lost reply check the roster, class and personal claims before retrying. Do not clear the class record to change a specialisation. Keep the editor permission separate. When a point or path acknowledgement is lost, reopen **Entwicklung** and compare the current value and path before confirming again. A point or path request is sent only once. An unreadable reply cannot confirm it. A failed preview removes its confirmation controls.

**JADV-104 · Warrior combat.** For missing attacks check shield posture, weapon, private target, protected area and cooldown. Watch pauses beyond ten metres. Activate Abfangen within 15 metres. During the next eight seconds protection pauses beyond ten metres. Death and departure clear temporary links. Roll each weapon with its own type and attribute bonuses, then halve only the off-hand contribution once.

**JADV-105 · Mage schools.** For a refused cast check exact rank, school, personal target and mana reservation. A cancelled preparation costs nothing. Separate school locks from immunity. A missing companion can indicate death, expiry or departure.

**JADV-106 · Priest and recall.** An ordinary priest offer restores 30 percent health and stamina and 20 percent mana with 60 seconds of weakness. The priest’s RECALL restores 20 percent of each with 30 seconds of weakness. The separate COMBAT route restores 20 percent health and stamina and 10 percent mana. A failed save, expiry or refusal leaves the team allowance available. Do not retry an accepted return with a different offer. Effective support in an open dragon attempt admits the helper for combat recall. Spectators remain ineligible.

**JADV-107 · Rogue and ammunition.** A dose gives 20 charges for at most 30 minutes. Check the original weapon identity after restart. A failed ammunition write cancels release. Retry with the same request ID for the same action.

**JADV-108 · Paladin and auras.** A bond lasts eight seconds at 30 percent. The vow raises it to 45 percent within that interval. Check competing interception before investigating missing shield use. Blessings last five real minutes across a character checkpoint.

**JADV-109 · Class comparison.** Investigate repeated deviations above ten percent relative to a target. Check health deficits, unavailable spells, action choice and resource gates before considering tuning. Never publish test training or adjust rules automatically.

### Economy and crafting

**JADV-110 · Prices and purse.** 100 copper make one silver and 100 silver one gold. An invalid balance aborts the transaction. Recheck the stored balance before retrying. No schema change.

**JADV-111 · Merchant cart.** Schema 26 adds merchant_stock. Back up the full database before upgrading. One shared sword and five arrows replenish by one per minute up to capacity. The merchant has unlimited funds. Recheck a missing acknowledgement using the same key. Restore the matching backup to roll back. Use the private **Buchung prüfen** control on the original character before authorising another cart. Wait for the booking owner before investigating stock or money changes.

**JADV-112 · Personal buyback.** Schema 27 adds buyback. Back up stock and claims together. A server restart does not extend the 60 real minutes. Check the stable shop and seller before investigating missing offers. For a local merchant, trace the buyback entry using the original receipt together with the stable shop and selling character. Repeat the date boundary in [P184](ACCEPTANCE.md#p184-check-durable-buyback) before changing resale terms.

**JADV-113 · Direct exchange.** Viewing does not refresh the 60-second inactivity deadline. Disconnection, departure or combat clears the live proposal. Reopen Spielertausch to inspect the last receipt after reconnecting. If the client still holds the original approval key, **Tauschbeleg prüfen** queries that agreement directly. Pending means the agreement is still active. Absent gives no paid receipt for that key. Check both personal balances and item IDs where the result cannot be established.

**JADV-114 · Training and gathering.** Schema 28 adds occupation and publishes missing account materials. Back up the entire database before migration. On restart use the persisted book and restart incomplete preparation.

**JADV-115 · Work at the forge.** After a timeout reload the last receipt at the forge. Unconfirmed reservations expire after the two-second preparation and thirty seconds of grace or on departure. A paid receipt releases only the matching pending unit or gathering task, even after a lost commit response. An absent receipt leaves it intact.

In **Ansicht → Werkstatt**, **Abschluss prüfen** reads the original job for the character after automatic reconnection. A refused cancellation leaves the displayed preparation running. After an uncertain response, check the receipt first. The two workshop history lists show recent profession and forge results. These are stored on the account server and survive client replacement.

**JADV-116 · Continuity across ownership changes.** Reconcile balances, shared stock and personal buyback separately. After a lost reply check the original receipt before any new request. Preserve both owners and the affected UUID during investigation.

### Reputation and quests

**JADV-117 · Directed service access.** Schema 29 adds allegiance and reputation. Preserve both in backups. A new approval is required after price or relationship changes. A lost reply can be recovered using the original cause.

**JADV-118 · Personal quest history.** Schema 30 stores story, quest and quest_event together. Include all editions in backups, even after a new publication. Restore the original rather than substituting a later definition.

**JADV-119 · Farmer conversations.** Schema 31 adds answer receipts. Preserve them with the story history. A restart discards transient menus. Reopen the conversation to inspect the current step.

**JADV-120 · Shared discoveries.** Restore event receipts with their runs. Never reconstruct historical recipients from a newly formed group. The second farmer edition adds a clue before the personal decision.

**JADV-121 · Daily deliveries.** Schema 32 indexes deadlines and registers letter and acorn types. Preserve claims, original run identifiers and inventory receipts on restore. Check delivery time before resolving a missed deadline.

**JADV-122 · Local restitution.** Schema 33 stores incident and reparation. Restore their original UTC deadlines. Expiry removes only the temporary restriction. Confirm the remaining reputation before investigating a continued service refusal. Only a witnessed attack consumes the incident for this actor and attempt. Earlier healing or unseen damage cannot prevent identification. A visible challenge counts even without injury. A living witness can identify the attacker after a lethal first hit. Personal reports require identity even when appearance suffices for combat. Retry storage failures. Skip a queued report only once the database confirms its owner is gone.

**JADV-123 · Private journal.** When a command fails inspect contact, deadline, carried origin and balance. Reopen personal chapters before resubmitting. Removing a pin has no effect on a run. History pages contain up to 20 closed chapters. A page change leaves outstanding tasks and receipts intact.

From the project root run `./mvnw -DskipTests package`, then `python3 -B scripts/check-accounts.py --story` in a graphical session. The runner creates two disposable profiles and an H2 server. For a database-only check use `scripts/check-database --stories` with its isolated PostgreSQL installation and the disposable H2 database. For a disputed action check the original receipt under the same character. After a lost connection wait for **Beleg prüfen** instead of resubmitting the old action. Keep location, dialogue and reputation of other characters out of support records.

**JADV-124 · Learning a specialisation.** After a restart inspect learned paths and stored sets independently. A failed trial or missing piece must not remove a learned direction. Start a fresh attempt near the trainer outside combat.

### Content authoring

**JADV-125 · Editing definitions.** Grant the wizard account flag only to intended editors. A password, administrator role or mage character alone cannot load privileged data. Disable the mode to discard a volatile draft. The wizard account must be in the starting area to use **Inhalte**. On a revoked grant the window closes and the server clears the author’s temporary draft.

**JADV-126 · Connected rule forms.** Correct all blocking references before publication. Review balancing separately from structural validation. A valid draft still requires an explicit release. Use **Verbund prüfen** after a connected change and review the field-specific response.

**JADV-127 · Isolated preview and exchange.** Keep the local file private. The source marker indicates a supported format and does not attest to authorship. Review externally received drafts and rights separately. Move existing copies aside before a new export. In the account profile the fixed exchange name is `jme/spielinhalt.json`. Export creates a new file only. A preview uses synthetic UTC milliseconds, a seed and three fictional visitors.

**JADV-128 · Atomic publication and restoration.** Back up release_history with story and quest. After a conflict keep a local copy, reload current data and review again. Revision 0 denotes the built-in scenario. Use **Revision als Entwurf laden**, verify the result and confirm **Aktivieren** for the displayed base. Check the returned revision before making further changes.

### Evaluate existing presentation data
<!-- doc: id=graphics.presentation.review kind=procedure audience=operator -->
<!-- relates: JADV-51 JADV-132 -->

For a separately authorised device comparison, keep a separate capture and device record per machine, actor count, mode and repetition. Use the same initial scene and camera path. After a 30-second warm-up, record three 120-second runs with fixed balanced profiles and three with adaptive graphics using the same ceilings. Use 1920 × 1080 physical pixels, at least 60 Hz actual refresh and a 60 FPS limit. Record alternative display conditions separately. Keep reference states and the later live-server comparison separate.

1. Fill in the [device template](examples/presentation-device-template.json) with the OS, CPU, GPU, RAM, driver, graphics path, version, build, profile ceilings, monitor, actual refresh and VSync. Add the capture tool, presentation clock source, scene revision and repetition number from 1 to 3. Use `fixed-balanced` or `automatic-balanced` as the mode. For `live-server` also provide `server_location`, `server_revision` and `network_conditions`. Set `complete_capture` to `true` only after verifying that all presentation events are present.
2. In the CSV identify each timestamp as physical presentation only when the capture tool establishes that event. Timestamps are integer nanoseconds relative to the scene start after warm-up. Use the columns `timestamp_ns,source,event,focused,visible,uncovered,change`. Keep one `source` per file. `presentation` with `presented` records verified presentation. `render-callback` with `callback` records a render callback. Use `synthetic` for all test data, `missing` for a known gap and `window` for a window observation. The three visibility fields take `yes`, `no` or `unknown`. The `change` field can record an adjustment reason.
3. From the project root evaluate existing data using `python3 -B scripts/presentation_review.py capture.csv --device device.json`. An empty or incomplete interval remains unknown. The evaluation marks unsuitable or incomplete captures. It never bridges focus loss, occlusion or a known gap between presentation events. Each phase uses only complete intervals within 0–40, 40–80 or 80–120 seconds.
4. For each run compare average FPS derived from interval count and elapsed time, minimum and maximum FPS with their intervals, p95, phases below 60 FPS and the share over 33.3 ms. The report counts intervals exactly at 33.3 ms separately. Assign tier changes and anomalies to the phases. Compare fixed and adaptive runs only where device and scene records match. For 10 and 50 actors, 60 FPS and at most 1% long intervals are targets. Use 100 actors for diagnosis.

### Reference game and checks

**JADV-129 · The meadow adventure.** Use default meadow for the route. Enable JADV_OPEN_DRAGON_LOOT only for the open variant and JADV_FRONTIER_BOSS on the frontier for a separate sealed encounter. Keep load fixtures in isolated databases.

**JADV-130 · Audited corrections.** Configure JADV_DIAGNOSTIC_DAYS and JADV_OPERATION_DAYS from 1 to 3650. Hourly cleanup retains the permanent correction. Under Belege und Korrekturen enter character UUID, victory UUID and purpose. Leave approval empty for preview. Repeat with its code to confirm. Investigate blocked ownership manually. Query chat separately with purpose and up to 24 hours in UTC milliseconds. Never enter credentials or chat content in a reason.

**JADV-131 · Controlled shutdown and recovery.** From schema 41 create and check the full set under JADV-156. On failure keep the service isolated and correct the cause. Preserve the matching server, approved resources and original evidence. Restore to a new location, check versions, balances, outstanding items, saved positions and remaining deadlines. Keep a failed migration copy for diagnosis. Never replace the original on startup.

**JADV-132 · Load tests suspended.** Preserve previous results separately. The former graphical driver is unavailable. Use the following parameters only when restoring the scenarios.

Select `--players 10` for normal operation or `--players 50` for increased demand. Both must meet the same server limits. Use `--players 100` for stability and data integrity, including the stress examples below. Record disconnects and check confirmed actions after login even if timings look good. Report the independent foreground measurements against the graphics targets under [P128](ACCEPTANCE.md#p128-role-playing-load-tests).

For the polling reference add `--pull`. Without it, `--rpg-load` uses automatic updates. In this mode read `checks/s` and `observations` as local checks of the available view. A complete observation schedule does not imply twenty deliveries per second. Inspect `flow` for actual requests, applied views, bytes, dispatch and scheduled latency of actions and age since local reconstruction. Both modes sample age before each observation. It can grow while the world stands still. Run `--delay` separately. Delay the final driver by 350 ms and in stream mode also pause its first update callback for 350 ms. Compare readerNs with credits and unacknowledged bytes. Use visibleMoveNs for the two timed inputs before the load window, from submission until the first visible render pulse following the matching confirmation. Keep the desktop measurement separate from the simulated clients.

For a short control run add `--smoke --seconds 30 --delay` to either command. Expect ten participants and reduced coverage on Guest9. Repeat without `--delay`, then with `--stagger`. Use `--seconds 300` for five minutes. These longer probes extend movement, periodic effects, wizard and group queries. The purchase, contest, quest sequence and resume still occur once. Keep the 15 second results separate. If the driver fails, discard the window and restart with a fresh profile. With PostgreSQL 17 tools on PATH run `scripts/check-database --roles` separately. Each login must reach its own database and be denied the other one. This checks database permissions only.

The provisioning role prepares the empty test stores. Game services use one restricted role per database. With split, also require two explicit cross-store refusals under `roles`. Compare starting and ending counters per service using `counter interval seconds`. For throughput per player add both service rates and divide by the total population. Local levels contribute separate candidate counts. The JVM shares a sight ray counter. On teardown inspect `teardown` after disconnection before the servers stop.

**JADV-133 · Complete local rehearsal pending.** Use temporary stores and profiles. Check local play, account play, server, web and offline editor separately.

### Operating the server

**Server operation.** After creating an account or resetting a password, copy the one-time password from the plain text response and reopen administration. The server revokes old access immediately and retries pending checkpoints. Do not repeat a successful reset to retry a checkpoint. Open User administration as an administrator after replacing any initial password. Reload for a snapshot. Verbindungen counts open account WebSockets including login, Spieler counts active figures, Pausiert counts figures waiting for reconnect, Magier counts active wizard modes. Instanzen counts loaded levels with one instance per level. Welt names the deployment level. Bereiche totals resident base pages across loaded levels and counts each continuous map once. Anfragen and byte totals count binary request/reply pairs without transport headers. Heapbytes shows used JVM heap and Limit its maximum. Schritte includes lock wait, expiry, simulation and saving. Abstand measures the interval between starts. Transaktionen includes connection setup and commit or rollback. Fehler includes rejected transactions. Counts and excursions above 50 ms accumulate since startup. Millisecond percentiles cover up to 6000 recent samples per series. Zero with no samples is unknown. In CLUSTER the Instanzen count on the web dashboard covers only the public service. The storage probe in `--check-ready` also covers only its primary assignment. Inspect zone_registry.zone for each additional simulation. Expect a separate activation, a shared boot, SIMULATION only, zero capacity and regular updates. If an auxiliary store fails, look for “Zusatzinstanz angehalten” or “Zusatzinstanz nicht verfügbar”. Other independent routes remain usable. Losing the public store stops all services on that process. For an incomplete stop, check the last report and expiry in every store. Restore the selected database, wait for the leases to expire, restart the assigned process and confirm the new term. Stop cleanly again before moving data.

**Login pressure.** Anmeldungen shows occupied verification slots, Maximum the limit of four and Wartende the estimated queue length. Browser and game share these slots across accounts. Up to 128 attempts can be inside the login service at once, including active checks. A full service refuses new attempts immediately. Queued requests wait up to five seconds for a slot. The browser may show HTTP 503 and the game “Dienst nicht verfügbar.” Wait briefly before retrying. If this keeps happening compare CPU usage, queued sign-ins, pool usage and step times. Increasing the JDBC limit does not raise the password limit.

If a desktop sign-in fails, record the step and the message category only. Check the game listener independently from the browser port. Check the WebSocket address and certificate before investigating pool counters. Keep private names, form values and credentials out of support logs.

For a backup from schema 41 confirm maintenance under JADV-156. The service stops automatically at the deadline. Use Speichern und Server beenden only for a simple manual stop without a maintenance plan. On storage failure check database access, free space and logs and wait for confirmation. Sign in again after restart.

The 15s rows filter the same bounded samples by completion time. Wege covers route planning, including direct routes. Kandidaten counts inputs to personal views, including equipment. Sichtbar counts actors and projected ground objects. Sichtlinien counts actual ray tests including terrain. NPC and Stücke describe the loaded instance. Gesamtbestand counts all pieces in the shared ledger including offline inventories. A value of -1 indicates an unloaded or uncertain snapshot. The report never loads it. Before first entry the store can still be unloaded. Compare interval totals by subtracting two readings. The local load check uses one visible client and simulated peers. Repeat at the intended host size before increasing capacity.

**Restore drill.** From schema 41 follow JADV-156 and P153. The following three steps apply only to a legacy standalone installation with its matching package. Stop the service and wait for exit. Keep the original and a dated backup separate. Restrict access to all copies, including hashes, private exploration, audit records and uploaded content. Record the server build, world ID, schema level and backup time. Work on a private host with loopback listeners and unused ports.

Use a clean shell for the restore drill. Clear inherited service, database, HTTP and PostgreSQL settings including `PGHOSTADDR`, `PGSERVICE` and `PGSERVICEFILE`. Configure only the isolated destination for the test server. Set `QUARKUS_HTTP_HOST` and `JADV_WEB_HOST` to `127.0.0.1` and assign distinct unused ports to `QUARKUS_HTTP_PORT` and `JADV_WEB_PORT`. Verify destination, ports and loopback listeners before signing in. Stop if anything points to the source.

1. For H2, copy the closed .mv.db file to an unused path. Export `JADV_DB_PROFILE=h2` and set JADV_DB_PATH to the new base without its extension. For PostgreSQL confirm both cluster identifiers against the backup record and the intended isolated restore target. Verify hosts and ports. Set SOURCE_DB to the plain database name from the backup record. Confirm the cluster, database and owner before dumping. Stop on any mismatch. Do not pass a connection string. Set `umask 077` before creating the backup. Create a fresh directory accessible only to the operator (mode 700) and change into it. If backup.dump already exists, stop. Run `pg_dump -h "$SOURCE_HOST" -p "$SOURCE_PORT" -U "$SOURCE_USER" -Fc -f backup.dump --dbname="${SOURCE_DB:?}"`. Stop if the dump failed or the new file is empty. Use an isolated application role `RESTORE_USER` without `CREATEDB` or superuser rights. A separate provisioning role `PROVISION_USER` must be allowed to create databases and assign ownership to that role. Only after a successful dump create a fresh database with `createdb -h "$RESTORE_HOST" -p "$RESTORE_PORT" -U "$PROVISION_USER" --owner="$RESTORE_USER" jadv_copy`. Only after creation succeeds run `pg_restore -h "$RESTORE_HOST" -p "$RESTORE_PORT" -U "$RESTORE_USER" --exit-on-error --single-transaction --no-owner --no-acl -d jadv_copy backup.dump`. Stop on any error. The isolated copy uses the target role as owner and omits the original grants. Unset `JADV_DB_PATH`. Set `JADV_DB_PROFILE=postgresql` and `JADV_DB_URL=jdbc:postgresql://<target-host>:<target-port>/jadv_copy`. Set `JADV_DB_USER` to the dedicated application role used as `RESTORE_USER`. Supply its target password as `JADV_DB_PASSWORD` through the secret manager. Before startup connect with these target credentials and verify the database, schema creation privilege and ownership of both `accounts` and `game_world` and their tables. Stop if any check fails.
2. Before starting any game process, compare the recorded build and the copy’s `SELECT version FROM accounts.schema_history ORDER BY version` with the backup record and matching release. Use read-only access. Stop on any mismatch or missing evidence. Startup may run migrations. Start the matching build with the same JADV_ACCOUNT_LEVEL. Check schema history, account access, roles, active character, equipment, known cells and offer times. A new initial password indicates the wrong or an empty store. Stop and recheck paths. Check the system clock before entry. Overdue offers get one new ID on return.
3. Keep the original offline during the check. For a real recovery document the accepted cutoff and switch one server to the verified copy. Keep the prior files until checks pass. To roll back, stop the server first and reselect the preserved store and matching build. Changes after the selected backup need separate reconciliation.

When the store cannot serve a request, the web interface can return HTTP 503. During overload the metrics page may also be unavailable. Verify access from a separate database session. P60 checks the configured two-slot ceiling on both test profiles after each restart.

For a failed desktop group check, inspect the first assertion and each client exit separately. A failure during test shutdown can mask the initial error. Keep raw VM reports local because they can include account details and environment settings. P65 exercises the failure path in a temporary profile. Never use a live account for this check.

### Balancing and private stock reports

Build the local server with `./mvnw -B -ntp -pl server -am -DskipTests package`. From a balancing, item or NPC definition, open **Balancing**. **Kampfbericht → Entwurf simulieren** analyzes a temporary copy of the current draft. The same report is available through `java -jar server/target/quarkus-app/quarkus-run.jar --simulate-world=PROJECT`.

To read the current stock on a standalone account world, export a full package with the current active base. Run `scripts/world-content release ADDRESS LOGIN CHARACTER preview-items PACKAGE FILE` as a wizard from an interactive terminal. Use a new local output file and provide the applicable local media approvals as for the normal release preview. Load the file under **Bestand** in the matching project. The export identifies the active base and package candidate and contains only aggregate locations, classes and the fixed reference. Figures apply at the time the server read the ledger. Repeat the export after a change to the candidate or when current stock is required. [P203](ACCEPTANCE.md#p203-check-balancing-draft-and-real-stock).

## Private world releases
<!-- doc: id=world.release.operator kind=procedure audience=operator -->
<!-- relates: JADV-180 JADV-181 JADV-200 -->

In the game, enter wizard mode and open **Weltfreigaben**. Export the active edition into a new directory. Open it as a working copy in the standalone editor and keep the original export. Back in the wizard panel, enter the working copy as **Paket oder Projekt** and the original as **Basisexport zum Projekt**. For a prepared comparison package, use its folder alone. Select a value for every conflict. Confirm each requested removal. Apply the comparison to prepare the normal release preview. Inspect the active edition, affected groups and dependencies before confirming the release. A rollback first opens the same preview. Any unpublished folder stays local.

The wizard upload accepts up to 4 MiB of JSON with Base64 file contents. The same package, media approval and activation checks apply to offline comparisons.

If permission is revoked or the visit ends, reopen the screen with a current wizard visit before continuing. Use the status details to check the effective revision, an activation boundary and any failure reason. [P204](ACCEPTANCE.md#p204-check-private-wizard-world-releases)

## Run the Compose world locally
<!-- doc: id=world.compose.operator kind=procedure audience=operator -->
<!-- relates: JADV-171 JADV-182 JADV-202 -->

Use a local Docker Engine with Compose, Python 3 and the project's Java version in a Linux or macOS shell. From the project directory run `scripts/world-compose prepare`, then `scripts/world-compose up -d`. Prepare creates a private profile directory with generated database and TLS credentials, a dedicated build context and the operator certificate `web.pem`. The selected world directory is read-only inside the service. Use `--world DIRECTORY` during preparation to select another checked world. Supply any independent media approvals with `--media-approvals FILE`. Local defaults are game port 8787 and HTTPS administration port 8788. Set another pair explicitly during preparation if either is occupied.

Use `scripts/world-compose ps` and `scripts/world-compose logs game` to see the startup state. When migrations have completed, run `scripts/world-compose exec game /opt/jadv/game-entrypoint initialize` in an interactive terminal. Keep the one-time administrator password private. Run `scripts/world-compose exec game /opt/jadv/game-entrypoint import-world`, then `scripts/world-compose exec game /opt/jadv/game-entrypoint check`. Launch the client with `./Spielen.command --server=wss://127.0.0.1:8787 --server-certificate=/absolute/profile/path/web.pem`. Use the public `web.pem` created by the selected profile. The client uses it only for that game origin. Open `https://127.0.0.1:8788` with the same certificate and change the one-time password through the account interface. The inner PostgreSQL port is only available to the Compose backend network.

If the database starts slowly, wait for the database health check. If the first world import refuses a definition or its media, correct the source directory and repeat `import-world` in the same profile. The server waits without admitting players. Once a world is active, use a regular wizard release for subsequent content changes. Repeating the identical initial import preserves the active edition. Keep the volumes when running `up -d --force-recreate`.

For disposable test accounts use `scripts/world-compose --test prepare` and run the same commands with `--test`. Replace `initialize` with `test-accounts`. Read the generated access file only inside that protected test profile. The test game uses ports 18787 and 18788 by default. Keep the normal and test profile in their own volumes. The ordinary service refuses a marked test database.

For a backup, use the [maintenance procedure](#database-profiles) in administration and wait for the confirmed saved shutdown of `game`. Keep `db` running. Record the maintenance plan UUID for reopening the original after verification. Run `scripts/world-compose run --rm --no-deps game recovery backup /var/lib/jadv/backup/SET`. Enter the administrator credentials in the trusted terminal. Keep the complete set with its manifest, runtime and database dump together. The dump contains the active world head, archived content and accounts. Use a separate private profile whose database is empty for restore. Read the exact local image ID with `scripts/world-compose image-id` in the source profile. Set `JADV_COMPOSE_ROOT` to a new private location and use `scripts/world-compose prepare --reuse-image IMAGE_ID` with free local ports. This prepares new database and TLS credentials while reusing the captured runtime bytes. A new build of the same revision can produce different archive bytes and the recovery check will refuse that installation. In this target profile run `scripts/world-compose up -d --wait db` and `scripts/world-compose create --no-build game`. Copy the complete matching set into the new container’s `/var/lib/jadv/backup`, preserving the archived owner. For example, stream the set out of the stopped source container with `docker cp SOURCE:/var/lib/jadv/backup/SET -` and into the separate target with `docker cp -a - TARGET:/var/lib/jadv/backup`. Use the same offline recovery invocation with `verify-set`, `restore` and then `approve`. Review the isolated set and confirm its UUID before approval. After approval, run `scripts/world-compose up -d --no-build` and verify readiness, active edition and the recovered account and items. To reopen the original, use `recovery reopen PLAN_UUID` offline with its recorded maintenance plan before starting it. [P205](ACCEPTANCE.md#p205-check-local-compose-and-postgresql-recovery)


---

[Guide index](README.md) · [![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md)
