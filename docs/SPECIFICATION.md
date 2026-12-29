[English](SPECIFICATION.md) · [Deutsch](SPECIFICATION_de.md) · [Guide index](README.md)

# Specification

## Architecture decisions

| Boundary | Decision | Consequence |
| --- | --- | --- |
| Protocol and server | Keep the schema in `protocol` and generate Java messages in `server`. | Both use the same schema with versioned field numbers and Java types generated at build time. |
| Domain objects and storage | The persistence workflow restores objects from attribute maps for both file loads and in-memory copies. The bootstrap provides the store port for file operations. | Domain classes create attribute maps and the JSON adapter reads and writes addressed files. |

## Functional specification

### V2 server foundation

Developers build the Quarkus server from a local schema and start its HTTP listener. Server code can save and reload a player with inventory as JSON or copy the player directly in memory using the injectable persistence service.

| Rule | Starting state and action | Expected result |
| --- | --- | --- |
| JADV-206 | Build the project and start the server. | The project `de.jadventure:jadventure-v2` builds the modules `protocol` and `server` at `2.0.0-SNAPSHOT`. The server generates Java types from `protocol/src/main/resources/account.proto`. The schema retains its package, field numbers and wire version 3. The server provides a local HTTP listener. |
| JADV-209 | Save and reload a V2 game object in the isolated file example. | Retain its name and optional `count/maxCount` stack size. Players also retain their embedded ordered inventory. Saving a root object derives its snapshot ID from the first matching type rule and its state. `Player` and its subclasses use `player/` followed by the lowercased name. Saving a root object without a matching ID rule is rejected. Each map records its full Java class name in `class`. The load ID selects the snapshot and the saved class name selects the public attribute constructor of a compatible game object on the JVM application classpath. An unknown or incompatible class or invalid stack prevents restoration. The Quarkus server injects the configured file store into persistence. |
| JADV-210 | Copy an existing V2 game object in memory. | The copy retains the concrete class and state represented in its attribute map. The root and each embedded object are constructed anew, preserving collection order. A copy needs neither a snapshot ID nor access to the store. A map that cannot be restored causes `IllegalArgumentException`. |

[Development](DEVELOPMENT.md) ·
[Acceptance](ACCEPTANCE.md)

---

[English](SPECIFICATION.md) · [Deutsch](SPECIFICATION_de.md) · [Guide index](README.md)
