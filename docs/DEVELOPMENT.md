[English](DEVELOPMENT.md) · [Deutsch](DEVELOPMENT_de.md) · [Guide index](README.md)

# Development

## Contents

1. [Build and protocol generation](#build-and-protocol-generation)
2. [Save a player and inventory as JSON](#save-a-player-and-inventory-as-json)
3. [Copy a game object in memory](#copy-a-game-object-in-memory)
4. [Checks](#checks)

## Build and protocol generation
<!-- doc: id=v2.build kind=implementation audience=developer -->
<!-- relates: JADV-206 -->

From the project root run
`./mvnw -B -ntp clean package`.
[`account.proto`](../protocol/src/main/resources/account.proto)
defines the account and game messages. The Maven plugin runs
`protoc` in the `server` module.
The Java output is written to
`server/target/generated-sources/protobuf`.
The Protobuf package `org.jadv.protocol`
is preserved. Changes to the wire contract require matching versions at the sender and receiver. Wire version 3 is independent of the Maven version.
[JADV-206](SPECIFICATION.md#v2-server-foundation)

## Save a player and inventory as JSON
<!-- doc: id=v2.persistence kind=implementation audience=developer -->
<!-- relates: JADV-209 -->

The [player](../server/src/main/java/de/jadventure/business/world/player/Player.java)
inherits `name` and optional `stackSize` from
[GameObject](../server/src/main/java/de/jadventure/business/world/GameObject.java).
A stack uses `count/maxCount` with a positive maximum. The
[inventory](../server/src/main/java/de/jadventure/business/world/player/Inventory.java)
holds ordered game objects and stores their maps in `elements`.
Each [attribute map](../server/src/main/java/de/jadventure/model/world/AttributeMap.java)
records the concrete Java class name in `class`.

The [persistence workflow](../server/src/main/java/de/jadventure/application/world/Persistence.java)
resolves the recorded name on the JVM application classpath. The concrete
class must match the expected type and have a public constructor with one
[`Attributes`](../server/src/main/java/de/jadventure/model/world/Attributes.java)
argument. The constructor reads its own fields. `Player` calls
`super(attributes)` for the shared fields. The same resolution applies to
the inventory and its elements. A renamed Java class needs a mapping for
its previous saved name.

The [Quarkus bootstrap](../server/src/main/java/de/jadventure/bootstrap/PersistenceBeans.java)
injects the file store into the persistence bean at startup. Server code
can inject `Persistence`. Set `jadventure.v2.persistence.directory` to an
existing writable directory to use the file adapter. Without the setting
the HTTP listener starts and a file operation reports the missing directory.

`persistence.save(player)` derives the snapshot ID from the player.
The [`PersistenceId` enum](../server/src/main/java/de/jadventure/application/world/PersistenceId.java)
associates classes with ID functions. The first matching entry applies to
the class and its subclasses. `Player` and its subclasses use `player/`
and the name lowercased with `Locale.ROOT`. When no entry matches, saving
raises `IllegalArgumentException` with `Object cannot be saved`.
Embedded inventory objects use their attribute maps and need no ID rule.

`GameObject pangadil = persistence.load("player/pangadil")` loads that
address. The saved class still selects the concrete type. Java checks
assignments to a narrower type. Player snapshots no longer include a
separate `id` field. An `id` field in an older snapshot is ignored, and
the existing file remains available through its stored address.

The [JSON file adapter](../server/src/main/java/de/jadventure/data/world/JsonAttributeStore.java)
maps lowercase `type/name[#number]` IDs to files in the chosen directory.
For example, `player/pangadil` maps to `player~pangadil.json`. Saves replace
the addressed file atomically on a supported file system.
The [example test](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java)
stores a player holding a potion with `stackSize` of `3/20` and loads the
player by the derived ID. An inventory subtype is restored from its full
class name. To try another stack size, change the
value in the example and its assertions, run
[P215](ACCEPTANCE.md#p215-check-the-player-json-round-trip), then restore
the original values. The test uses a temporary directory without starting the server.


## Copy a game object in memory
<!-- doc: id=v2.copy kind=implementation audience=developer -->
<!-- relates: JADV-210 -->

Use `Player copy = persistence.copy(player)` to copy the player's current
state. The persistence workflow reads the object's attribute map and calls
the same attribute constructors as a file load. It consults neither the
snapshot ID rules nor the file store. Each embedded object in the map is
constructed anew. Include fields in the map and restore them in the
attribute constructor when adding state that needs to survive a copy.
An invalid map or a class without the required public constructor results
in `IllegalArgumentException`.

Run [P216](ACCEPTANCE.md#p216-check-an-in-memory-copy) to check a player
with a stack and an infused potion. To exercise a different effect, edit
the potion's effect and the matching assertion in the example test, run
P216, then restore both values.
[JADV-210](SPECIFICATION.md#v2-server-foundation)

## Checks
<!-- doc: id=v2.checks kind=implementation audience=developer -->
<!-- relates: JADV-206 JADV-209 JADV-210 -->

```sh
python3 scripts/check-docs.py
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
```

[Acceptance steps](ACCEPTANCE.md)

---

[English](DEVELOPMENT.md) · [Deutsch](DEVELOPMENT_de.md) · [Guide index](README.md)
