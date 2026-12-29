[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Guide index](README.md)

# Acceptance

## P212 Check the server and contract

```sh
./mvnw -B -ntp clean package
```

The Maven reactor lists `jadventure-v2`, `protocol` and `server`.
The build runs `protoc` successfully. The
[GeneratedContractTest](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java)
checks the existing binary frame and distinguishes an empty Play message from an absent message.
Start the local listener, confirm HTTP 404 on `/`, `/account` and `/play/Robin`
 and then stop the process.
[Operations](OPERATIONS.md) · [JADV-206](SPECIFICATION.md#v2-server-foundation)

## P215 Check the player JSON round trip

From the project root run `./mvnw -B -ntp -pl server -am -Dtest=PersistenceTest test`.
Expect ten passing [tests](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java), including the two copy checks in P216.
Saving `Pangadil` derives `player/pangadil`. Loading that address as a
`GameObject` restores a concrete player and the potion's `3/20` stack. The
inventory includes a subtype discovered by its class name. A `SuperPlayer`
uses the same address rule and reloads as `SuperPlayer`. A save without an
ID rule raises `Object cannot be saved` and writes no file. An older player
snapshot with an `id` field and a standalone `item/schwert` snapshot remain
readable. The tests also check a missing ID, a mismatched assignment,
incompatible or missing classes, an invalid stack and attempted file access
without a configured directory.

Run the packaged server as in P212, first with default settings and then
with `-Djadventure.v2.persistence.directory` set to a temporary directory.
Expect startup with the injected store in both cases.
[JADV-209](SPECIFICATION.md#v2-server-foundation) · [A-171](ASSUMPTIONS.md#implementation-choices)

## P216 Check an in-memory copy

```sh
./mvnw -B -ntp -pl server -am -Dtest=PersistenceTest -Dgroups=JADV-210 test
```

Run from the project root and expect two passing tests. The copy has the
same attribute map as the player. The player, inventory, stack and infused
potion are each newly constructed. Inventory order, stack size and
the potion's effect are retained. The test uses an unconfigured file
adapter. Copying an object whose class does not meet the public restoration
contract raises `IllegalArgumentException`.
[JADV-210](SPECIFICATION.md#v2-server-foundation)

---

[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Guide index](README.md)
