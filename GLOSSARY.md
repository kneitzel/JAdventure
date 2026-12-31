[English](GLOSSARY.md) · [Deutsch](GLOSSARY_de.md) · [Guide index](docs/README.md)

# Glossary

| Term | Meaning |
| --- | --- |
| Attribute map | Recursive key-value representation of an object with its concrete Java class name in `class`. |
| Snapshot | Persistable state of a game object and its embedded objects. |
| Snapshot ID | Address used to save and load a standalone snapshot, for example `player/pangadil`. |
| Object ID | Stable address of a game object, for example `player:pangadil`. The ID can resolve the object on demand. |
| Managed object reference | Shared link that holds a loaded game object until the object manager unloads it. |
| Lifecycle status | Transient state of one exact Java instance from construction through confirmed deletion or termination. |
| Validation result | Structured reasons establishing whether a fully initialized game object may be used. |
| Map | Definition of an area with geometry and named placements. Its file is edited offline and takes effect after a server restart. |
| Terrain chunk | Immutable page of up to 32×32 cells. Edge pages end at the map boundary. |
| Entry | Named cell for admission to a zone or instance. `start` names the existing default entry. |
| Protection zone | Map rectangle that blocks new harmful actions whose cell-center segment touches or enters it. |
| Zone | Public area shared by players on the same server. Each map has at most one active zone. |
| Instance | Independent run of a map with its own identity and state. |
| Area ID | Typed address of a zone or instance, for example `zone:uebungsplatz`. |
| Player location | Last accepted area ID and zero-based grid cell recorded in a player snapshot. |
| Player visit | Server-side admission to an area. Each active visit has its own token. |
| Movement request | Server-side route to a destination cell with a gait. Each due step requires confirmation. |
| Gait | Speed for individual grid steps. Walking takes 500 milliseconds per cell, running 250 milliseconds. |
| Confirmed actor phase | Current server-confirmed motion or action released to an observer. The elapsed time belongs to that phase even if its model changes. |
| NPC template | Reusable definition with a stable key and initial values for non-player characters. |
| NPC placement | Stable key, starting cell and NPC template ID in a map definition. |
| NPC | Non-player character created from a template, with its own identity and state in an instance. |
| NPC behavior reference | Typed key and parameters that select a registered server implementation for an NPC. |
| NPC behavior state | Progress of the registered behavior owned and saved by one NPC. |
| Item template | Saved definition of an item's initial name, category and optional stack size. |
| Item piece | Individual game object identified by a UUID. The same piece can move between locations. |
| Possession booking | Confirmed server operation that consistently changes ground, inventory or equipment. |
| Order receipt | Saved decision containing the order UUID, parameters, result, confirmed revision and server time. |
| Find site | An area-owned location connected to a map placement. It holds a piece or an absolute refill deadline and reserved replacement ID. |
| Gathering site | Authored contact in a public zone. Paid gathering consumes one unit of its versioned shared remainder and rewards one material unit. |
| Forge series | Bounded plan tied to one recipe revision and one exact tool. Each ordinal has its own reservation, payment and original receipt. |
| World folder | Offline collection of V2 definition files, their stable identities and any media with evidence declared in `World.json`. |
| Definition UUID | Authoring identity retained when a definition receives a new typed server address. |
| Game contract | Protobuf message schema Maven uses to generate Java types for the server. |
| Combat step | Server time step of 50 milliseconds. Movement is confirmed before resolving due effects. |
| Combat tail | Personal lock after a lawful harmful release. Revival at the start is available after it expires. |
| Revival offer | Single-use identity for the return of a dead character. |
| Account session | Authenticated browser or game connection with access to the account and its characters. Gameplay also requires a current visit. |
| Takeover offer | Expiring identifier that binds a replacement connection to the exact proposed handoff. |
| Resumption | Rebinds the previously selected character to an authorized connection after connection loss within the allowed window. |
| NPC habitat | The home, patrol waypoints and permitted pursuit distance of an NPC placement. |
| NPC respawn | A new actor occupying a defeated placement at its vacant home once the deadline is due. |
| Hunt profile | Optional budgeted field behavior settings for a placed opponent. The actor stores its own current rest or return-healing deadline. |
| Hunting unit | A recently attacking solo player or the group of such players in one hunt region. |
| Observation release | Personal grant of terrain, actor and floor information for the currently authorized visit. |
| Exploration memory | Last personally observed fixed terrain, stored per character and zone or instance. |
| Wallet | Confirmed character balance in smallest currency units with its own snapshot version. |
| Buyback right | Temporary claim allowing the original seller to recover the exact piece for the original proceeds. |

| Public transition | Named map exit with a source cell, explicit target zone and checked named arrival entry. |
| Travel receipt | Durable confirmation of the original order and arrival. Querying it preserves the current visit. |
| Body form | Cosmetic form chosen within a playable race. It is recorded with the owned character and released at identifying detail. |
| Desktop profile | Tool arrangement saved locally for a loopback server and one confirmed character. |

| Group seat | Active or temporarily reserved membership in the local server. |
| Group offer | An expiring invitation or admission request identified by a UUID. The server checks authorization and seat availability when it is answered. |
| Position sharing | Revocable release of a current cell to group members in the same area. |
| Ignore list | Private durable name mutes owned by a character. |
| Quest run | Personal acceptance of a pinned quest revision with its own deadline and proof. |
| Faction reputation | Confirmed personal standing of a known faction between −1000 and +1000. |
| Quest guidance | A private hint for a pinned assignment. Exact destination cells come from personal exploration. |
| Equipped container | An exact bag piece in one of four worn slots, with its own checked contents. |
| Storage contact | An authored cell that provides access to the authorized character’s private storage outside combat. |
| Protected drop | A voluntarily discarded piece with an owner-only period and an absolute lifetime. |
| Private run | An independent instance with durable character binding and an absolute wall-clock deadline. |
| Instance seat | An active visit or reserved reconnect right for a bound character. |
| Stage objective | A durable victory at a designated authored NPC placement in the exact run. |
| Author draft | Complete checked set of local V2 definitions with shared undo and separate publication. |
| Opponent budget | Checked percentages and registered behavior costs relative to the reference for that opponent level. |
| Activation token | Fresh identity for each selection of a world edition, including the rollback of an archived release. |
| Wizard receipt | Original confirmation of an explicitly authorized area intervention, saved together with its effect. |


---

[English](GLOSSARY.md) · [Deutsch](GLOSSARY_de.md) · [Guide index](docs/README.md)
