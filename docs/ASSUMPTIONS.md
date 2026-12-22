[![UK](images/uk.png) English](ASSUMPTIONS.md) · [![DE](images/de.png) Deutsch](ASSUMPTIONS_de.md) · [Guide index](README.md)

# What was decided and what was assumed

The first two sections distinguish the owner’s decisions from the agent’s choices. The date of the initial prototype decisions is 22 December 2026. A successful test demonstrates current behaviour. It cannot turn a technical default into a permanent requirement.

## Confirmed scope

| Origin | Binding choice | Check |
| --- | --- | --- |
| Explicit replies | Two clients in one world on one server. Click a destination and calculate the path. Equipping the greatsword returns both sword and shield. | P1, P2, P5 |
| Accepted proposals | One shared copy of each item, automatic approach and pickup, persistent ownership and positions, players also block one another. Hand conflicts displace the whole item. | P3–P7 |
| Original request | Java, JavaFX, direct zone connection, local method calls, separate editable graphics, five items, harmless combat gestures and dragon collision in flight. | JADV-06–20 |
| Item expansion | Independent types, instances and sites, server-side CRUD and respawn. | JADV-25–27 |
| World | Separate maps, levels and instances. Assemble maps from parts and support invisible barriers. | JADV-28–30 |
| World editor | Pick and place parts visually. Set fixed objects, item sites and actor starts per level. | JADV-31–33 |
| Part editor | Create parts, paint individual cells and place items and obstacles. | JADV-34–36 |

## Implementation choices

The following AI choices are in use. Each row says why, what would change and how to review it. They remain open to revision. The impact estimate describes affected components, independent of effort in days.

| ID | Choice and rationale | Effect, alternative and check |
| --- | --- | --- |
| A-01 | Two fixed names and loopback WS simplify local setup. | Anyone on this Mac can use a free profile. Public service needs identity, authorisation and TLS throughout. Check P1. |
| A-02 | Quarkus WebSockets Next, JSON and full snapshots at 20 Hz simplify debugging and reconnects. | Bandwidth scales with visible actors and recipients. Measure before introducing deltas, sequence recovery or another codec on both ends. See P1 and P2. |
| A-03 | A half-unit grid, circular bodies and 1.6 pickup range keep movement inexpensive. | Corridors may look wider than their usable width. Changing reach or body size needs paths, labels and map tests together. See P2–P4. |
| A-04 | Seed 1937 and a fixed sequence make dragon tests repeatable. A gesture lasts 1.2 s. | Variety is limited. Change phase policy on the server and timing curves on the client together. Compare P3 and P6. |
| A-05 | One JSON snapshot with an exclusive writer avoids a database. All completed item replies are retained for retries. | The file grows and each change rewrites it. Bound retention only with a replay policy. Multi-host ownership needs a different store. Check P4 and P7. |
| A-06 | UUIDs replace the former shared type and instance key. Sites use names so duplicate types remain distinct. | Changing keys again requires another save and protocol migration. Check P4 and P8. |
| A-07 | Local JSON geometry plus Java motion code keeps the 3D client small. | Dye changes affect only that installation. Shared appearances require versioned distribution. A new motion needs code. Check P6 on two clients. |
| A-08 | The first test host is an Apple Silicon Mac. Maven and launchers select Temurin 25.0.5.1+2 to avoid linking the app to Homebrew. | Windows and Linux require separate packaging and graphical tests. Run the [installation check](OPERATIONS.md#installation) before claiming support. |
| A-09 | Count wall time including downtime. Bind the server configuration to the save to avoid accidentally resetting offers. | Active time only or edits to existing sites would need a timer migration. Check P8 and restart. |
| A-10 | Reserve space in full messages for 128 sites and free drops combined and 256 owned pieces per profile. | These are transport limits. Larger worlds need different framing or paging. Check `snapshotBudget`. |
| A-11 | Use one trusted JSON catalog, equal part dimensions per map and a single level per server. | Irregular layouts need another format. Test both variants in P9. |
| A-12 | Bind the complete resolved level to the save. Fixed objects cannot be picked up. | Changes require a fresh directory or migration. Test restart and collision in P9. |
| A-13 | Offline JavaFX mode shares validation with the server. Marker clicks snap to cell centres, properties allow exact coordinates. | Live editing would need a separate migration policy. Check P10 with an independent file. |
| A-14 | Keep up to 60 edits in memory and require a valid complete world on save. | Partial drafts cannot survive exit. A separate draft format would need its own recovery checks. Try a blocked start in P10. |
| A-15 | Keep fixed part obstacles visible and solid. Expand collectibles into independent sites so repeated parts support refill. | Use level objects for hidden barriers or decoration. Sharing a refill timer would change the save contract. Check P11. |
| A-16 | Keep dimensions stable for an existing key. Apply the whole edit as one undo step. | A different size requires a new key and a matching layout. Test copying and cancellation in P11. |

The package split is another provisional choice. Shared client, server and protocol classes use `org.jadv`. The specific world uses `de.jadventure.world`. Neither domain name configures a network endpoint. Before extracting an engine, move the meadow-specific catalog out of the shared module and review hard-coded IDs in the renderer. See [project map](DEVELOPMENT.md#project-map).

## Open decisions

Before exposing the server, decide who owns an account and who may resume it. Before distributing zones, choose ownership recovery and failure semantics. Before loading wizard code, specify the isolation boundary and resource budgets. No automatic authorisation follows from the [architecture proposal](ARCHITECTURE.md#future-scope).

---

[Guide index](README.md) · [![UK](images/uk.png) English](ASSUMPTIONS.md) · [![DE](images/de.png) Deutsch](ASSUMPTIONS_de.md)
