[![UK](../images/uk.png) English](protocol.md) · [![DE](../images/de.png) Deutsch](protocol_de.md) · [Guide index](../README.md)

# JAdventure V2 protocol

## Scope and versions

The existing account protocol is the baseline for V2 type generation. Its binary WebSocket route is `/account` in database mode. The local demo uses a separate JSON text WebSocket at `/play/{name}`. Both routes currently run in the existing server. The V2 server starts a local HTTP listener and the V2 client currently consists of its Maven POM. [Server](server.md) · [Client](client.md) · [Demo connection lifecycle](../ARCHITECTURE.md#connection-lifecycle)

`de.jadventure:client` and `de.jadventure:game-server` each start at `2.0.0-SNAPSHOT`. Client and server patch versions can advance independently within a major/minor line. Any client patch in that line must work with any server patch in the same line. Changes to message boundaries, direction or field meaning require a new major/minor line. Once the V2 connection exists, check mixed patch versions in both directions before releasing a patch. The integer on the account wire is currently `3` and is managed independently of Maven versions. [JADV-206](../SPECIFICATION.md#v2-server-foundation)

## Binary framing and negotiation

[account.proto](../../protocol/src/main/resources/account.proto) defines the proto3 messages in `org.jadv.protocol`. One complete binary WebSocket message contains one `Transport` with exactly one `content` member. WebSocket fragments are assembled before decoding. `Account` is carried inside `request`, `response` or `update`, or assembled from transfer blocks. Transport fields 1–18 are reserved. Fields 19 and 20 are the connection-local visit and its permission generation (`release`). A new visit advances the visit number and starts its release at 1. A withdrawal within a visit advances the release. [Wire codec](../../protocol/src/main/java/org/jadv/protocol/codec/Wire.java)

Use the native WebSocket route without an `Origin` header. Plaintext is limited to loopback. Start with `hello` at visit and release zero, before sending credentials. The greeting's `major` must be 3. Required feature bits are `1` (correlation), `2` (transfers), `4` (permission generations), `16` (sparse terrain) and `32` (object changes). Bit `8` selects push when negotiated. An incompatible greeting prevents entry. The server acknowledges the selected mode and reports registration availability in `ready`. [Server peer](../../server/src/main/java/org/jadv/server/adapter/socket/Peer.java) · [Message exchange](../ARCHITECTURE.md#message-exchange)

| Transport member | Direction | Meaning |
| --- | --- | --- |
| `hello` (21), `ready` (22) | Client → server, server → client | Credential-free greeting and agreement. |
| `request` (23), `response` (24) | Client → server, server → client | Reserve account request number 1 for negotiation. Send strictly increasing numbers from 2. Replies echo the number. |
| `update` (25) | Server → client | Unsolicited private projection with account request number 0. |
| `applied` (26), `rebuild` (27) | Client → server | Cumulatively confirm applied push sequences or request a fresh base after losing the current one. |
| `withdraw` (28) | Server → client | Invalidate scope. Values are 0 new visit, 1 view, 2 session, 3 editor, 4 group, 5 editor and group, 6 automatic relocation with a separate roster response. |
| `ping` (29), `pong` (30) | Either peer | Liveness challenge and matching echoed value. |
| `start` (31), `block` (32), `finish` (33) | Server → client | Declare, assemble and complete a larger account response or update. |

## Account and play messages

`Account` holds the correlation number (1), wire version (2), operation (3), login, password, replacement and token (4–7), feedback and flags (8–11), and the operation payloads `Roster` (16), `Play` (17) and `special` (18). `special` is a protobuf `Struct` whose keys and permitted values depend on the operation, for example `dialogue`, `resource` or `wizard`. The server validates each operation in the current session. Keep credentials and session tokens out of logs. [Account codec](../../protocol/src/main/java/org/jadv/protocol/codec/AccountPacket.java) · [Account operation dispatch](../../server/src/main/java/org/jadv/server/adapter/socket/AccountSocket.java)

1. After negotiation, send `register` if enabled or `login` with credentials. Login can establish an account session, offer a takeover or return a travel destination. Confirm an offered takeover with account operation `take`. Apply a required password change before entering the game.
2. Use `roster`, `create` and `select` for the account's characters. The roster carries character and race lists, the selected character UUID and an optional capacity (field 8, default 5 when absent). Send `enter` with the selected UUID. The server binds control to the character on the connection.
3. Send `frame` to request a view or `play` to submit an intention. Use the nested `Play.action` for game actions, including `take` to pick up an item. Use `leave` to return to selection and `logout` to close the session.
4. After disconnect, negotiate on a new socket and use `resume` with the token held in memory. An active visit rotates the token. Clear session state on expiry. Recover a lost inventory result by request key before retrying a write. [Session and receipt details](../ARCHITECTURE.md#message-exchange)

| Play fields | Interpretation |
| --- | --- |
| 1–5, 19–20 | Intention, action ID, item and target coordinates, plus optional camera coordinates. Coordinates are doubles in metres. |
| 6–9, 13–14, 18 | World revision, gait, notice and reply ID, view sequence and base, and simulation tick. The existing account game advances at 20 Hz. |
| 10–12, 15–17, 27 | Actor and item projections, private carried IDs, removed actors, change flags and retired items. A replacement item row updates its location by ID. A retired item is removed from all locations. Only the recipient's authorized view is sent. Actor headings use degrees and animation elapsed time uses seconds. |
| 22–24 | Optional expected or current private inventory revision, optional receipt query on a frame request, and the historical inventory result on a reply. The receipt is separate from the current view and records its time in UTC milliseconds. |
| 25–26 | Terrain delta on output, optional terrain recall on a frame request. Terrain uses packed coordinates, row-major symbol streams and masks for a 96 × 96 window. |
| 28–29 | Server grant for voluntary return and the complete personal quest guidance list, limited to 20 entries. |

Field 21 of `Play` is reserved. The [schema](../../protocol/src/main/resources/account.proto) lists nested messages and their stable field numbers. The [Play codec](../../protocol/src/main/java/org/jadv/protocol/codec/Play.java) checks direction, presence, value ranges and structural limits. Preserve the presence of optional values where a default has a different meaning. Actor projections can expose an anonymous appearance with a separate observation number. Equipment keys for other actors are visual only.

## View recovery and message limits

In pull mode, return the last applied `Play.sequence` as `Play.base`. On entry, or if the base is zero or mismatched, the next ordinary frame provides a full view with base zero. In push mode, a delta names its preceding issued sequence. Confirm the highest applied sequence with `applied`, and use `rebuild` when the required base is missing. A fresh base replaces the local projection. Apply changes together only within the current visit and release, and discard obsolete state affected by a withdrawal. The view sequence, account request number and durable action ID serve different purposes. [View reconstruction](../../protocol/src/main/java/org/jadv/protocol/sync/Updates.java) · [JADV-137 and JADV-151](../ARCHITECTURE.md#message-exchange)

A request may contain up to 4,096 bytes of `Account` and up to 4,160 bytes including its `Transport`. A full binary WebSocket message is bounded at 256 KiB. An inline account response or update carries at most 32 KiB of payload. A larger response uses `start` with its exact size (32,769–262,144 bytes), ordered zero-based `block` messages (up to 32 KiB each) and `finish`. The transfer ID matches the request number, or zero for an update. Publish only after complete assembly and validation in the current scope. Discard unfinished data on failure. [Transfer receiver](../../protocol/src/main/java/org/jadv/protocol/connection/Transfers.java)

The existing receiver rejects malformed encodings, duplicate known singular fields, invalid directions and stale request numbers. It skips valid unknown optional fields where the codec permits them. The generated Java parsers supply the message structure. An adapter must enforce transport limits, sequencing, direction, authorization and the stricter application parsing rules. [Wire tests](../../protocol/src/test/java/org/jadv/protocol/codec/WireTest.java)

## Reference payload

The fixture serializes the inner `Account` with request 1, version 3, operation `frame` and a present, empty `Play`. The last byte gives field 17 a zero-length payload. Omitting `Play` removes both its field tag and length. Request 1 in this fixture illustrates serialization and is reserved during the live exchange.

```text
080110031a056672616d658a0100
```

[Generated contract test](../../game-server-v2/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java) · [P212](../ACCEPTANCE.md#p212-check-the-v2-server-and-contract)

---

[Guide index](../README.md) · [![UK](../images/uk.png) English](protocol.md) · [![DE](../images/de.png) Deutsch](protocol_de.md)
