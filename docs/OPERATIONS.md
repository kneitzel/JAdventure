[![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md) · [Guide index](README.md)

# Operations manual

Run commands in the JAdventure directory with `pom.xml` and `Spielen.command`. On a trusted Mac choose the local meadow with two test profiles or the database server with private accounts. The default launcher starts the former. Keep the port private. Neither a profile name nor a blocked browser Origin is authentication.

The [third-party notices](RIGHTS.md) apply to test packages too. The tested app includes its desktop libraries. Homebrew is unnecessary for running it. Keep both app and server local pending separate clearance.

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

In terminal B, open one or both clients. Replace `--player=Robin` with `--meadow` for manual profile selection. Without either option the account form opens. An extra window cannot control an occupied name. After work, close the clients, then interrupt the server in terminal A. Look for `server stopped`.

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
- [ ] Open **Charakter** in both windows. Expect “2 von 2 online”, different profile names and a moving dragon. On a fresh world there are five drops. Walk near the pond and observe the other window.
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

## Database profiles
<!-- doc: id=database.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-39 JADV-40 JADV-41 JADV-43 JADV-46 JADV-48 JADV-70 JADV-71 JADV-72 -->

**JADV-72 · Inventory receipts.** Inspect Inventaraufträge and Speicherrückstand ms. At 32 requests further transfers are refused. On a failed checkpoint the server blocks login and new transfers, coalesces positions and exploration, and pauses after 30 seconds. Restore database access and verify that the delay clears after a successful checkpoint. Never issue a new key to resolve an uncertain result. On JA006 stop and verify receipt and character together against a consistent backup. For rollback restore database and binary together.

**JADV-71 · Item migration.** Before installing on an isolated copy, stop writes and back up the entire database. Schema 13 introduced the item state table. Expect final schema 36 and one row from `SELECT version FROM game_world.item_state`. Compare `SELECT id,owner_id,equipped FROM game_world.item_location` against the source UUIDs immediately after import. Only a new schema without a stock row seeds fresh pieces. JA005 means the inventory is inconsistent. Stop, preserve the failed copy and restore the old binary and backup together. Use a distinct, clearly named empty test database for a fresh trial. Do not edit history rows or restore from the obsolete stock row.

**JADV-70 · Property editions.** Stop and back up the entire database before upgrading. At first startup the server imports item names from the packaged catalog. Check `SELECT edition FROM game_world.catalog_head` for exactly one row. On JA003 check the catalog and its property rows on a restored copy. JA004 signals a stale revision. Reload before editing. To roll back, restore the previous database and binary together. Never remove referenced editions.

Without any `JADV_DB_*` environment variables the server starts the local meadow. In database mode it prepares storage and rejects meadow logins. Start an empty store at an interactive terminal. Only there will the initial password for `admin` appear. Do not record the terminal or redirect the first run. Store the password privately until you change it. With no terminal the first run fails before account creation. Subsequent starts do not print credentials or replace a missing administrator in a nonempty store. Keep the port private. From the project root after building, use a private writable directory for embedded H2. In the admin page disconnect players and choose **Speichern und Server beenden**. Wait for save confirmation and process exit before repeating with the same path. JA015 means that the first H2 account table exists without its version. Keep the server stopped, preserve the file and restore a verified backup. For an unused installation start with a new empty path. Never enter a version by hand.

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

Expect `JAdventure DB · Schema 36` then `Listening on:`. The history query should return versions 1 through 36 exactly once each. On failure check variable names, path permissions, database reachability and role. SQLState `JA001` signals incompatible history. Never delete version rows to retry. Remove database variables only for the local meadow. Version 4 adds game_world.location. Leave via the game menu before shutdown. A crash may lose movement since the last ten-second checkpoint. Restore both schemas together. Check schema 36 for chat_record_sent_id on accounts.chat_record(sent,id) before investigating slow audit paging.

For a separate reference server add JADV_ACCOUNT_LEVEL=grenzland to either database command and choose an unused H2 path or an empty PostgreSQL database. The default is drachenwiese. Version 6 records this selection in game_world.realm. Older stores with stock or positions are meadow stores. SQLState JA002 indicates a mismatch. Restore the original selection or choose another database. Never change the row to force a conversion. Restore the pre-upgrade backup before running an older server.

Version 5 adds game_world.stock and game_world.item_action. Run one writer. Back up stock, request keys and characters consistently. On a write error, inspect the database and reload the inventory before retrying. Monitor the growth of the stock snapshot and request table.

Version 7 adds game_world.knowledge for fixed terrain by hero, level and page. Existing characters start without earlier discoveries. Back up these rows with locations. A crash may also lose discoveries since the last checkpoint. After restore, use the same character to check a visited landmark. Deleting the character deletes the pages.

Version 8 adds game_world.intervention and game_world.patrol. Preserve them in the same backup. Inspect recent changes with SELECT at_ms,account_id,operation,subject,old_x,old_y,new_x,new_y,old_type,new_type FROM game_world.intervention ORDER BY at_ms DESC. Timestamps are UTC milliseconds since the epoch. Treat actor references and locations as private. After a lost connection inspect the result before retrying an intervention. Creation can otherwise duplicate an item.

Version 9 adds game_world.revision. Include the whole ordered history with the realm and accounts. SELECT version,author FROM game_world.revision ORDER BY version lists the authors by account ID. Back up the private comparisons in content. Never remove individual rows. A restart reloads the same instance and all four layers.

Version 10 adds game_world.surface. Keep all versions with the revisions and personal observations in the backup. SELECT family,edition,code FROM game_world.surface ORDER BY code lists assigned symbols. Never reuse a number even if current placements no longer reference it.

Version 11 adds game_world.texture. Back up the entire table with terrain types. Audit digest, author, at_ms, origin, rights, width and height in that table. Limit access to the private evidence. Repeated identical bytes retain the first record. Permissions are declarations, so verify them independently before accepting material. Only grant wizard access to trusted authors. Close the client before clearing ~/.jadventure/textures. Missing or damaged entries are fetched again when needed.

A confirmed deletion has no undo. Reload the user list to verify removal. For recovery inspect a consistent backup in isolation first. Restoring an older world affects all accounts and may cause name collisions.

Stop the server before updates. Back up the closed H2 file or use `pg_dump -Fc` for the whole PostgreSQL database. Test a copy under another base path or restore with `pg_restore` into an empty database. After a failed migration, restart the previous build with the prior backup. Never point a previous build at newer data. [Storage details](ARCHITECTURE.md#database-storage).

```sql
SELECT version FROM accounts.schema_history ORDER BY version;
```

**Browser access.** On the server host itself, open `http://127.0.0.1:8788/` in database mode and replace the initial password. Before entering any credentials from another machine, configure HTTPS and verify the certificate. Set `JADV_WEB_HOST` and `JADV_WEB_PORT` separately from the game. Non-loopback binding requires `JADV_WEB_KEYSTORE` pointing to a PKCS12 file containing a private key and certificate, with `JADV_WEB_KEYSTORE_PASSWORD` supplied privately. Use a matching certificate and HTTPS. Check the printed address, port and file permissions on startup failure. Restart after changes. Keep this development build private. Before the first JDK HTTP server starts, the game defaults sun.net.httpserver.maxReqTime to 10 (seconds on the pinned Temurin build, verified by AccountWebTest.incompleteForm) and jdk.httpserver.maxConnections to 64 unless already set. Preserve the host and scheme used by the browser. Refresh forms after signing in. The same ten-second default applies to sun.net.httpserver.maxRspTime. Keep both overrides positive. The periodic timer may close slow connections later.

**Benutzerverwaltung.** After changing the initial password, open **Benutzerverwaltung**. Search by login or choose **Alle anzeigen**. **Konto anlegen** issues an initial password once. Hand it over privately. Clear **Aktiv** to block access, select **Admin** for web management and **Magier** for full inspection. Press **Speichern** on that account. At least one active administrator must remain. **Sitzung beenden** disconnects one session. **Passwort zurücksetzen** followed by confirmation invalidates all sessions of that account. Return to the account page before leaving the console. Closing registration affects both channels. Under **Figuren**, check public names and races or **Keine Figuren**. Reload after creation. This view cannot enter the world.

**Wizard permission.** Only grant this flag to people who may know every placement on the server. Clearing the flag and saving immediately disables inspection for that account. Regranting the flag requires a fresh mode activation. Role changes cannot recall data already seen. To block the entire session, clear **Aktiv**.

**Game transport.** The default account base is `ws://127.0.0.1:8787`. Use plain `ws://` only on loopback. Before remote account sign-in, require `wss://` with a trusted certificate matching the server name. For a private TLS test set `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_FILE`, `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_PASSWORD`, `QUARKUS_HTTP_SSL_PORT` and `QUARKUS_HTTP_INSECURE_REQUESTS=disabled`. Use a trusted certificate matching the host and connect with `wss://`. The web port remains separate. Never expose the local meadow externally.

A terminated game session disappears from the panel immediately. An idle client normally shows the sign-in form after its next check. During a network outage control ends on server detection. The 30-second server deadline may precede the local timeout. After a server restart, sign in again.

The first client build downloads NeitzelLib fx from the Gitea registry configured in the client POM. Keep the two docking dependencies with the app. A missing SLF4J provider warning means the library has no logging backend. Test actual window movement separately.

The local layout is `~/.jadventure/layout-game.json`. Standalone games of one OS user share it. Account games use layout-game-UUID.json per character. The last regular close wins. Back it up with all clients closed. Move it aside to start fresh or restore a matching backup. A malformed file triggers the default view. If saving fails, check directory permissions, free space and atomic rename support. The independent wizard layout uses `layout-wizard.json` in the same directory. The same recovery steps apply.

For a missing tool, first try **Ansicht → Standardlayout**. After a monitor change verify window reachability with [P24](ACCEPTANCE.md#p24-displays). The server has no copy of local window positions.

Frequent full frames during a visit indicate missing acknowledgements or reconnects. Compare sequence and base numbers per socket. Do not log message contents. Deploy the account client and server together.

P35 measures short trips with up to 100 connections on loopback. Account preparation runs separately. The result gives no capacity guarantee for sustained activity, large worlds or remote networks. Use only a disposable local instance for these checks.

The H2 file stays open even with no players. Stop the service and wait for it to exit before copying the file or opening it with a different process. Do not append JDBC options to JADV_DB_PATH.

**Connection pool.** In database mode optionally set `export JADV_DB_POOL_SIZE=6` before starting. Allowed values are 2 through 32. Invalid settings prevent startup. Budget this many working connections per server, plus one for the H2 file. In Benutzerverwaltung, Pool shows current loans, frei the available open connections, Maximum the configured ceiling and Wartende the queued requests. Counts can change between readings. A saturated pool waits up to two seconds for a slot. Check long transactions and database health before raising the limit. Verify the last result before repeating a failed action. Stop and restart with the new setting. Use `unset JADV_DB_POOL_SIZE` to restore the default or before starting the local meadow.

Deploy matching server and client builds together. Use Grenzland only on a trusted test network. Each viewport now uses personal terrain. Keep the legacy profile service separate. Its full-map protocol has no exploration filter.

## Monitoring and restore
<!-- doc: id=monitor.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: JADV-43 JADV-65 JADV-66 JADV-67 JADV-68 JADV-69 JADV-73 JADV-74 JADV-75 JADV-76 JADV-77 JADV-78 JADV-79 JADV-80 JADV-81 JADV-82 JADV-83 JADV-84 JADV-85 JADV-86 JADV-87 JADV-88 JADV-89 JADV-90 JADV-91 JADV-92 JADV-93 JADV-94 JADV-95 JADV-96 JADV-97 JADV-98 JADV-99 JADV-100 JADV-101 JADV-102 JADV-103 JADV-104 JADV-105 JADV-106 JADV-107 JADV-108 JADV-109 JADV-110 JADV-111 JADV-112 JADV-113 JADV-114 JADV-115 JADV-116 JADV-117 JADV-118 JADV-119 JADV-120 JADV-121 JADV-122 JADV-123 JADV-124 JADV-125 JADV-126 JADV-127 JADV-128 JADV-129 JADV-130 JADV-131 JADV-132 JADV-133 -->

[Actions and conditions](#actions-and-conditions) · [Inventory and effects](#inventory-and-effects) · [Groups and movement](#groups-and-movement) · [Combat and enemies](#combat-and-enemies) · [Revival and rewards](#revival-and-rewards) · [Character development](#character-development) · [Economy and crafting](#economy-and-crafting) · [Reputation and quests](#reputation-and-quests) · [Content authoring](#content-authoring) · [Reference game and checks](#reference-game-and-checks) · [Operating the server](#operating-the-server)

### Actions and conditions

**JADV-73 · Private resync.** On a protocol warning compare account versions before investigating credentials. Use the same character to recover after a gap. A stale connection must be rejected. Check recipient data in isolated tests only. Never log the full private frame or resume token.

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

**JADV-83 · Personal tools.** If a transfer fails, reopen the tool, check weight, capacity, current contact and the latest receipt before retrying. Local bindings live in shortcuts-UUID.properties under the user’s .jadventure directory. Restore only the affected character file while logged out. A layout reset keeps bindings. No shortcut or local file grants authority.

### Groups and movement

**JADV-84 · Adventure groups.** Set JADV_GROUP_SIZE before server start. A value outside 2 through 6 prevents startup. Check session time, current leadership, outstanding offers, explicit exit and old combat reservations if admission fails. A restart loses all groups. No database recovery is needed for them.

**JADV-85 · Group visibility.** Check the configured distance at startup and the group, connection, identification and active effects when following stops. No durable pin cleanup is required. Never repair missing permissions by copying another visitor’s map.

**JADV-86 · Live chat.** Back up the complete database before migration. Set JADV_CHAT_GROUP, JADV_CHAT_SYSTEM, JADV_CHAT_SAY and JADV_CHAT_WHISPER independently to OFF, META or CONTENT before startup. OFF is the default. JADV_CHAT_CONTENT_DAYS defaults to 7, JADV_CHAT_META_DAYS to 14. Use 1 to 365 days. If any channel uses CONTENT, the text retention period must be at most the metadata period. With only META or OFF the unused text period imposes no such limit. Disclosure precedes input. The first cleanup runs with session expiry, then hourly. After failure retry in one minute. Reads exclude expired content immediately. Turning off new records still allows expiry of prior ones. Leave Fortsetzung blank on the first read. After 100 rows copy the timestamp/UUID pair from Fortsetzung into the form, keep the same range and reason and submit again. Each page records a separate access. A full final page may lead to an empty page.

**JADV-87 · Local travel.** Back up all tables before migrating. Preserve JADV_ACCOUNT_LEVEL as the initial deployment. Set JADV_LEVEL_CAPACITY to a positive visitor limit per map. If confirmation is lost, check the last receipt and the current unique location before intervening. The deployment map remains the only target for persistent wizard edits. The other map supports inspection. Active locks prevent admission. A failed checkpoint delays unloading. While a journey is uncertain both levels wait. After immediate readback, retries are limited to one per second. Restore database availability and let the server resolve the receipt before moving characters. After the 30-second reconnect window sign in again. Upgrade client and server together for waiting and resync. No schema change. Load the account and active roster before rotating the credential. A temporary read failure preserves the current offer or resume deadline. Stopping movement and attacks never waits for a revival receipt. A failed career lookup leaves neither a body nor a strength entry. Immediately retry entry.

**JADV-88 · Target and focus.** Close the client before moving layout-game-UUID.json out of the profile folder. Removing attack-friendly-UUID.enabled restores friendly protection on next login. A missing file is safe. Check permissions if settings fail to persist.

### Combat and enemies

**JADV-89 · Weapon timing.** Check the action phase and last confirmed equipment revision before retrying a switch. Interrupted storage cancels the pending change. No costs accrue for standing still.

**JADV-90 · Ability sources.** Back up the database before migrating. Restore both skill tables together with the hero. An interrupted preparation releases the reservation. When a reply is lost, query the existing receipt with the same request and selection. Check the real-time deadline before interpreting a missing action as failure.

**JADV-91 · Damage components.** When checking a reported value record the server draw sequence and equipment. Inspect the personal calculation separately from the final health change. A full immunity can leave zero. Reproduce invalid inputs on a test map.

**JADV-92 · Simultaneous healing.** Compare offers, credits and shield balances from the same step. An absorption is credited to its caster. Use effective healing for threat. Check both recipients when investigating a transfer.

**JADV-93 · Spell release.** Check the learned source and real cooldown, then movement during preparation, silence and line of effect. A visual impact requires no new message. Keep temporary companions out of saved character state.

**JADV-94 · Combat participation.** Check the last hostile action before diagnosing a denied departure. A normal departure in combat requires ten quiet seconds. Lost connections stop voluntary movement. After the 30-second reconnect window a fighting body remains until recovery or death. An authenticated new login may take over. Check the original captain when a seat remains locked.

**JADV-95 · NPC threat.** Inspect active combatants and home position before diagnosing a chase. Anonymous sounds and ordinary passers-by leave no history. The NPC does not keep a lasting player record. Former opponents are not a basis for rewards.

**JADV-96 · Boss attempts.** Set JADV_FRONTIER_BOSS=true before loading the frontier to opt into inclusive combat. By default the encounter remains open. A sealed instance rejects ordinary entry, travel and departure. Use authenticated takeover after the resume interval. A trusted administrator can abort the exact trial through the session service. This internal operation has no web button. Restart discards incomplete attempts.

**JADV-97 · Combat display.** If a target disappears, check visibility before inspecting latency. A pose alone does not confirm damage. Closing both tools suspends queries when detached. Local history ends with the play screen.

### Revival and rewards

**JADV-98 · Death and recovery.** During a sealed attempt only internal combat rescue is available. If a reply is lost, inspect the current life and retry the same choice. A confirmed ordinary return grants three seconds of protection until offensive action and reduces outgoing damage and healing by 20 % for 60 seconds. Even without an instance lock, wait for the individual combat clock to clear before offering the start point.

**JADV-99 · Contribution and eligibility.** Other eligible groups can qualify for loot through step 19 of the encounter. From step 20 onward they need JADV_OPEN_DRAGON_LOOT=true. This never bypasses instance entry locks. The default is off. The smith returns after 30 seconds, the dragon after 180 seconds if the spawn is clear. An unfinished trial has no restart award. Check the victory receipt before investigating missing payouts. Permanently deleted heroes have no new share. Never recreate their wallets manually. A successful taunt is a hostile contribution and can open the same one-second window as damage. Failed attempts earn nothing.

**JADV-100 · Personal advancement.** Inspect the character and cause before repeating an award. Keep the same table version and input. At a higher cap keep earned ability points and apply only the remaining experience to normal levels. Ability points cannot be spent yet.

**JADV-101 · Quality and opt out.** Maintain positive coverage for every class. A missing gold mage variant blocks the table. Ordinary equipment chances are 20/30/10/4/0.9/0.1 percent with 35 percent for no equipment. The final boss uses 0/0/50/35/14/1 percent. A zero weight cannot receive a bonus.

**JADV-102 · Victory and collection.** After interruption check the original attempt and personal history. Never repeat a draw or manually add a missing notification as a new reward. The window shows the latest 30 decisions and up to 100 pending positions. A full bag preserves the selection. Missing a notice does not justify a manual credit. Compare the receipt and balance before taking action.

### Character development

**JADV-103 · Choosing a class.** After a lost reply check the roster, class and personal claims before retrying. Do not clear the class record to change a specialisation. Keep the editor permission separate.

**JADV-104 · Warrior combat.** For missing attacks check shield posture, weapon, private target, protected area and cooldown. Watch pauses beyond ten metres. Activate Abfangen within 15 metres. During the next eight seconds protection pauses beyond ten metres. Death and departure clear temporary links. Roll each weapon with its own type and attribute bonuses, then halve only the off-hand contribution once.

**JADV-105 · Mage schools.** For a refused cast check exact rank, school, personal target and mana reservation. A cancelled preparation costs nothing. Separate school locks from immunity. A missing companion can indicate death, expiry or departure.

**JADV-106 · Priest and recall.** An ordinary priest offer restores 30 percent health and stamina and 20 percent mana with 60 seconds of weakness. The priest’s RECALL restores 20 percent of each with 30 seconds of weakness. The separate COMBAT route restores 20 percent health and stamina and 10 percent mana. A failed save, expiry or refusal leaves the team allowance available. Do not retry an accepted return with a different offer. Effective support in an open dragon attempt admits the helper for combat recall. Spectators remain ineligible.

**JADV-107 · Rogue and ammunition.** A dose gives 20 charges for at most 30 minutes. Check the original weapon identity after restart. A failed ammunition write cancels release. Retry with the same request ID for the same action.

**JADV-108 · Paladin and auras.** A bond lasts eight seconds at 30 percent. The vow raises it to 45 percent within that interval. Check competing interception before investigating missing shield use. Blessings last five real minutes across a character checkpoint.

**JADV-109 · Class comparison.** Investigate repeated deviations above ten percent relative to a target. Check health deficits, unavailable spells, action choice and resource gates before considering tuning. Never publish test training or adjust rules automatically.

### Economy and crafting

**JADV-110 · Prices and purse.** 100 copper make one silver and 100 silver one gold. An invalid balance aborts the transaction. Recheck the stored balance before retrying. No schema change.

**JADV-111 · Merchant cart.** Schema 26 adds merchant_stock. Back up the full database before upgrading. One shared sword and five arrows replenish by one per minute up to capacity. The merchant has unlimited funds. Recheck a missing acknowledgement using the same key. Restore the matching backup to roll back.

**JADV-112 · Personal buyback.** Schema 27 adds buyback. Back up stock and claims together. A server restart does not extend the 60 real minutes. Check the stable shop and seller before investigating missing offers.

**JADV-113 · Direct exchange.** Viewing does not refresh the 60-second inactivity deadline. Disconnection, departure or combat clears the live proposal. Reopen Spielertausch to inspect the last receipt after reconnecting.

**JADV-114 · Training and gathering.** Schema 28 adds occupation and publishes missing account materials. Back up the entire database before migration. On restart use the persisted book and restart incomplete preparation.

**JADV-115 · Work at the forge.** After a timeout reload the last receipt at the forge. Unconfirmed reservations expire after the two-second preparation and thirty seconds of grace or on departure. A paid receipt releases only the matching pending unit or gathering task, even after a lost commit response. An absent receipt leaves it intact.

**JADV-116 · Continuity across ownership changes.** Reconcile balances, shared stock and personal buyback separately. After a lost reply check the original receipt before any new request. Preserve both owners and the affected UUID during investigation.

### Reputation and quests

**JADV-117 · Directed service access.** Schema 29 adds allegiance and reputation. Preserve both in backups. A new approval is required after price or relationship changes. A lost reply can be recovered using the original cause.

**JADV-118 · Personal quest history.** Schema 30 stores story, quest and quest_event together. Include all editions in backups, even after a new publication. Restore the original rather than substituting a later definition.

**JADV-119 · Farmer conversations.** Schema 31 adds answer receipts. Preserve them with the story history. A restart discards transient menus. Reopen the conversation to inspect the current step.

**JADV-120 · Shared discoveries.** Restore event receipts with their runs. Never reconstruct historical recipients from a newly formed group. The second farmer edition adds a clue before the personal decision.

**JADV-121 · Daily deliveries.** Schema 32 indexes deadlines and registers letter and acorn types. Preserve claims, original run identifiers and inventory receipts on restore. Check delivery time before resolving a missed deadline.

**JADV-122 · Local restitution.** Schema 33 stores incident and reparation. Restore their original UTC deadlines. Expiry removes only the temporary restriction. Confirm the remaining reputation before investigating a continued service refusal. Only a witnessed attack consumes the incident for this actor and attempt. Earlier healing or unseen damage cannot prevent identification. A visible challenge counts even without injury. A living witness can identify the attacker after a lethal first hit. Personal reports require identity even when appearance suffices for combat. Retry storage failures. Skip a queued report only once the database confirms its owner is gone.

**JADV-123 · Private journal.** When a command fails inspect contact, deadline, carried origin and balance. Reopen personal chapters before resubmitting. Removing a pin has no effect on a run. History pages contain up to 20 closed chapters. A page change leaves outstanding tasks and receipts intact.

**JADV-124 · Learning a specialisation.** After a restart inspect learned paths and stored sets independently. A failed trial or missing piece must not remove a learned direction. Start a fresh attempt near the trainer outside combat.

### Content authoring

**JADV-125 · Editing definitions.** Grant the wizard account flag only to intended editors. A password, administrator role or mage character alone cannot load privileged data. Disable the mode to discard a volatile draft.

**JADV-126 · Connected rule forms.** Correct all blocking references before publication. Review balancing separately from structural validation. A valid draft still requires an explicit release.

**JADV-127 · Isolated preview and exchange.** Keep the local file private. The source marker indicates a supported format and does not attest to authorship. Review externally received drafts and rights separately. Move existing copies aside before a new export.

**JADV-128 · Atomic publication and restoration.** Back up release_history with story and quest. After a conflict keep a local copy, reload current data and review again. Revision 0 denotes the built-in scenario.

### Reference game and checks

**JADV-129 · The meadow adventure.** Use default meadow for the route. Enable JADV_OPEN_DRAGON_LOOT only for the open variant and JADV_FRONTIER_BOSS on the frontier for a separate sealed encounter. Keep load fixtures in isolated databases.

**JADV-130 · Audited corrections.** Configure JADV_DIAGNOSTIC_DAYS and JADV_OPERATION_DAYS from 1 to 3650. Hourly cleanup retains the permanent correction. Under Belege und Korrekturen enter character UUID, victory UUID and purpose. Leave approval empty for preview. Repeat with its code to confirm. Investigate blocked ownership manually. Query chat separately with purpose and up to 24 hours in UTC milliseconds. Never enter credentials or chat content in a reason.

**JADV-131 · Controlled shutdown and recovery.** Stop through administration. On failure keep service isolated, investigate and repeat before copying closed H2 files or dumping PostgreSQL. Preserve the matching server, approved resources and original evidence. Restore to a new location, check versions, balances, outstanding items, saved positions and remaining deadlines. Keep a failed migration copy for diagnosis. Never replace the original on startup.

**JADV-132 · Role playing load tests.** After packaging, run python3 -B scripts/check-accounts.py --rpg-load and scripts/check-database --rpg-load separately in a visible desktop session. Leave the client visible. Initial setup, credential checks and shutdown are outside the 15 second window. Do not mix the test copy with real player data. Check every driver line. Even a reconnect can cost a slot. With `workload=REDUCED`, compare actual `polls/s` and `reducedDevices` before interpreting latencies. Only `FULL` delivers 20 Hz on every simulated connection. Measure the visible client separately.

**JADV-133 · Complete local rehearsal.** Use isolated test directories, loopback listeners and a new database for each walkthrough. Keep the two-display trial, platform validation and publication decisions separate. Measure capacity on the intended hardware before choosing an operating limit. Start scripts/check-play in a shell without JADV_DB_* or JADV_ACCOUNT_LEVEL. Exit 2 protects account data. For PostgreSQL use scripts/check-database to create a fresh cluster. Do not reuse credentials from a failed run. If the runner reports an unconfirmed exit, restrict access to the retained temporary profile. On an unconfirmed exit look for the preserved profile path on standard error. Confirm all test processes have stopped before removing only that disposable directory. Allow each process launched by the layout test 60 seconds under external supervision and close both terminal descriptors even when launch fails.

### Operating the server

**Server operation.** After creating an account or resetting a password, copy the one-time password from the plain text response and reopen administration. The server revokes old access immediately and retries pending checkpoints. Do not repeat a successful reset to retry a checkpoint. Open User administration as an administrator after replacing any initial password. Reload for a snapshot. Verbindungen counts open account WebSockets including login, Spieler counts active figures, Pausiert counts figures waiting for reconnect, Magier counts active wizard modes. Instanzen counts loaded levels with one instance per level. Welt names the deployment level. Bereiche totals resident base pages across loaded levels and counts each continuous map once. Anfragen and byte totals count binary request/reply pairs without transport headers. Heapbytes shows used JVM heap and Limit its maximum. Schritte includes lock wait, expiry, simulation and saving. Abstand measures the interval between starts. Transaktionen includes connection setup and commit or rollback. Fehler includes rejected transactions. Counts and excursions above 50 ms accumulate since startup. Millisecond percentiles cover up to 6000 recent samples per series. Zero with no samples is unknown.

**Login pressure.** Anmeldungen shows occupied verification slots, Maximum the limit of four and Wartende the estimated queue length. Browser and game share these slots across accounts. Up to 128 attempts can be inside the login service at once, including active checks. A full service refuses new attempts immediately. Queued requests wait up to five seconds for a slot. The browser may show HTTP 503 and the game “Dienst nicht verfügbar.” Wait briefly before retrying. If this keeps happening compare CPU usage, queued sign-ins, pool usage and step times. Increasing the JDBC limit does not raise the password limit.

If a desktop sign-in fails, record the step and the message category only. Check the game listener independently from the browser port. Check the WebSocket address and certificate before investigating pool counters. Keep private names, form values and credentials out of support logs.

To shut down, announce maintenance, select Alle Spieler trennen and press Speichern und Server beenden. Wait for save confirmation and process exit before copying data. If saving fails, verify database access, free space and logs, then retry. Clients need a new login after restart.

The 15s rows filter the same bounded samples by completion time. Wege covers route planning, including direct routes. Kandidaten counts inputs to personal views, including equipment. Sichtbar counts actors and projected ground objects. Sichtlinien counts actual ray tests including terrain. NPC and Stücke describe the loaded instance. Before first entry the store can still be unloaded. Compare interval totals by subtracting two readings. The local load check uses one visible client and simulated peers. Repeat at the intended host size before increasing capacity.

**Restore drill.** Stop the service and wait for exit. Keep the original and a dated backup separate. Restrict access to all copies, including hashes, private exploration, audit records and uploaded content. Record the server build, world ID, schema level and backup time. Work on a private host with loopback listeners and unused ports.

Use a clean shell for the restore drill. Clear inherited service, database, HTTP and PostgreSQL settings including `PGHOSTADDR`, `PGSERVICE` and `PGSERVICEFILE`. Configure only the isolated destination for the test server. Set `QUARKUS_HTTP_HOST` and `JADV_WEB_HOST` to `127.0.0.1` and assign distinct unused ports to `QUARKUS_HTTP_PORT` and `JADV_WEB_PORT`. Verify destination, ports and loopback listeners before signing in. Stop if anything points to the source.

1. For H2, copy the closed .mv.db file to an unused path. Export `JADV_DB_PROFILE=h2` and set JADV_DB_PATH to the new base without its extension. For PostgreSQL confirm both cluster identifiers against the backup record and the intended isolated restore target. Verify hosts and ports. Set SOURCE_DB to the plain database name from the backup record. Confirm the cluster, database and owner before dumping. Stop on any mismatch. Do not pass a connection string. Set `umask 077` before creating the backup. Create a fresh directory accessible only to the operator (mode 700) and change into it. If backup.dump already exists, stop. Run `pg_dump -h "$SOURCE_HOST" -p "$SOURCE_PORT" -U "$SOURCE_USER" -Fc -f backup.dump --dbname="${SOURCE_DB:?}"`. Stop if the dump failed or the new file is empty. Use an isolated application role `RESTORE_USER` without `CREATEDB` or superuser rights. A separate provisioning role `PROVISION_USER` must be allowed to create databases and assign ownership to that role. Only after a successful dump create a fresh database with `createdb -h "$RESTORE_HOST" -p "$RESTORE_PORT" -U "$PROVISION_USER" --owner="$RESTORE_USER" jadv_copy`. Only after creation succeeds run `pg_restore -h "$RESTORE_HOST" -p "$RESTORE_PORT" -U "$RESTORE_USER" --exit-on-error --single-transaction --no-owner --no-acl -d jadv_copy backup.dump`. Stop on any error. The isolated copy uses the target role as owner and omits the original grants. Unset `JADV_DB_PATH`. Set `JADV_DB_PROFILE=postgresql` and `JADV_DB_URL=jdbc:postgresql://<target-host>:<target-port>/jadv_copy`. Set `JADV_DB_USER` to the dedicated application role used as `RESTORE_USER`. Supply its target password as `JADV_DB_PASSWORD` through the secret manager. Before startup connect with these target credentials and verify the database, schema creation privilege and ownership of both `accounts` and `game_world` and their tables. Stop if any check fails.
2. Before starting any game process, compare the recorded build and the copy’s `SELECT version FROM accounts.schema_history ORDER BY version` with the backup record and matching release. Use read-only access. Stop on any mismatch or missing evidence. Startup may run migrations. Start the matching build with the same JADV_ACCOUNT_LEVEL. Check schema history, account access, roles, active character, equipment, known cells and offer times. A new initial password indicates the wrong or an empty store. Stop and recheck paths. Check the system clock before entry. Overdue offers get one new ID on return.
3. Keep the original offline during the check. For a real recovery document the accepted cutoff and switch one server to the verified copy. Keep the prior files until checks pass. To roll back, stop the server first and reselect the preserved store and matching build. Changes after the selected backup need separate reconciliation.

When the store cannot serve a request, the web interface can return HTTP 503. During overload the metrics page may also be unavailable. Verify access from a separate database session. P60 checks the configured two-slot ceiling on both test profiles after each restart.

For a failed desktop group check, inspect the first assertion and each client exit separately. A failure during test shutdown can mask the initial error. Keep raw VM reports local because they can include account details and environment settings. P65 exercises the failure path in a temporary profile. Never use a live account for this check.

---

[Guide index](README.md) · [![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md)
