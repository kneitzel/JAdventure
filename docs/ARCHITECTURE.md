[English](ARCHITECTURE.md) · [Deutsch](ARCHITECTURE_de.md) · [Guide index](README.md)

# Architecture

## Modules and data flow

The [`protocol`](../protocol/pom.xml) module owns the schema.
The [`server`](../server/pom.xml) module consumes the schema at build time and generates Java types under `de.jadventure.facade.game.client.protocol`.
The HTTP listener currently returns 404 for requests to game routes.
[JADV-206](SPECIFICATION.md#v2-server-foundation)

The bootstrap connects the persistence port to the JSON file adapter. Domain objects create attribute maps. On load the ID selects the file and the class name in the map selects the attribute constructor. Snapshots in the configured directory are trusted local inputs.
An in-memory copy takes the attribute map from the source object and reuses the same constructor resolution for the root and its embedded objects.
[JADV-209 and JADV-210](SPECIFICATION.md#v2-server-foundation) · [Implementation](DEVELOPMENT.md)

---

[English](ARCHITECTURE.md) · [Deutsch](ARCHITECTURE_de.md) · [Guide index](README.md)
