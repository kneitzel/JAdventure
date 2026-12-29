[![UK](docs/images/uk.png) English](GLOSSARY.md) · [![DE](docs/images/de.png) Deutsch](GLOSSARY_de.md) · [Guide index](docs/README.md)

# JAdventure · Glossary

Use the paired names for gameplay and the [rules](docs/SPECIFICATION.md). Wire names keep their original spelling. For example, Robin can put the shield back in the inventory without returning it to the meadow.

## World and time

| English · Deutsch | Meaning in this game |
| --- | --- |
| Start menu · Startmenü | Local jMonkeyEngine selection. Opens the account form or the meadow profile chooser. Choosing a local player connects to a DEMO server. |
| Tool group · Werkzeuggruppe | One or more tabs sharing position, size and opacity. Docked groups reduce the play area. Floating groups overlay it. |
| Former window layout · Alte Fensteranordnung | Local file of the former game client. The choice to keep or remove it applies within the OS user profile and may affect several game accounts. |
| Display · Anzeige | Read-only labels let clicks reach the world. The action buttons themselves consume clicks. |
| Destination · Laufziel | A gold ring marks an intention. Only confirmed steps move the character. |
| Focus · Fokus | A pinned personal observation. Losing it also clears the pin, even if a namesake appears. |
| Operating mode · Betriebsart | DEMO uses a local save. STANDALONE runs all account roles. CLUSTER assigns roles explicitly. Checking the settings alone cannot admit a server. |
| Writer term · Besitznummer | Increasing number for a stable instance. A new process and activation receive a higher term. The database checks all three before each commit. |
| Pending passage · Offene Reise | Paid departure with no active controller. One receipt remains open until confirmed arrival or a safe, refunded return. |
| Database profile · Datenbankprofil | Server storage selection, separate from a playable profile. Schema history records the applied structure versions. |
| Account · Konto | A private login and stable ID. Admin and wizard are independent permissions. |
| Wizard · Magier | A separate game permission for full inspection and direct interventions in the current level while playing. It grants no administration rights. |
| Draft · Entwurf | A private preview in the coordinates of a part, map, future level or running instance. Its base revision is fixed until applied or discarded. |
| Terrain version · Geländeversion | One immutable set of properties for a terrain family. Painting a field binds it to this exact version. |
| Observation window · Beobachtungsfenster | Bounded region for comparing a character’s current observations with the previous release in world coordinates. |
| Observation key · Beobachtungskennung | A handle for one continuous appearance in a visit. Two characters can have the same label. A shared appearance has a display key without selection rights. |
| Observation dependency · Sichtabhängigkeit | A location, line of sight, appearance or authorisation that can change what one observer sees. Checking it never grants access by itself. |
| Encoded length · Kodierte Länge | Number of bytes in the selected protobuf fields including nested lengths. Count bytes in UTF-8 rather than characters. A message owns its output until the current recipient takes it or the sender discards it. |
| Exploration boundary · Erkundungsrand | Last point of a planned section where the entire footprint can still move on personally remembered ground. New observations can extend or change the next section. |
| Load grade · Laststufe | Per-activation allowance for optional work. A delayed recipient consumes its own output credit. A late proposal has no authority over a turn. |
| Inventory claim · Inventarreservierung | A character and piece held for one admitted transfer until the original transaction has a definite outcome. |
| Viewport · Kameraausschnitt | Area requested for display. Moving it cannot reveal unknown cells. |
| Exploration map · Erkunderkarte | The **Karte** tool shows the same personal terrain as the game camera. Only the server releases new observations. At the edge the centre stops. Missing cells stay dark until the matching release arrives. |
| Private recall · Persönliche Nachladung | Separate request for the last observed fixed values missing from a device. A borrowed view alone creates no memory. |
| Account world · Kontowelt | Shared game instance entered through sign-in and character selection. Its database holds character progress separately from the local test profiles. |
| Part · Bauteil | Reusable rectangle with ground cells, solid scenery and optional local item sites. Each map occurrence creates its own sites. |
| Chunk · Chunk | A technical page of up to 32 × 32 square-metre cells. Edge pages stop at the level boundary. One part may cross multiple pages. |
| Offline editor · Offline-Editor | Separate application for local world files. Only wizard tools can change an online target. |
| Anchor · Kartenpunkt | Named world coordinate. Multiple level entries can refer to it. Moving a marker in the editor keeps other references in place. |
| Map · Karte | Assembled terrain and named points for level authors. |
| Level · Level | A map with actor starts, item sites and fixed objects. Visibility and collision are independent. |
| Zone · Zone | Server simulation of one active instance. |
| Instance · Instanz | One playthrough of a level with its own UUID, positions, items and deadlines. |
| Activation · Aktivierung | One loading of a playthrough, identified by its instance ID and generation. A fresh ordinary account run receives a new ID. |
| Stay · Aufenthalt | One visit by an admitted character. Even an immediate return to the same activation begins a new visit. |
| Simulation step · Simulationsschritt | A 50 ms advance on the activation’s own timeline. |
| Input cutoff · Eingabegrenze | The instant the writer closes a step’s input batch. Later intentions wait at least until the next step. |
| Paused activation · Pausierte Aktivierung | A level that rejects new actions after excessive backlog. Cancellation and observation remain available. |
| Placement · Platzierung | A spawn rule that survives replacement of its NPC. Each occupant has a separate identity. |
| Profile · Profil | Persistent local name, Robin or Mira. There is no password or account verification. |
| Session · Sitzung | A local profile connection or an authenticated account binding. A disconnected account player can resume within 30 seconds. |
| Checkpoint · Sicherungspunkt | Snapshot of one visit. Acknowledge only unchanged pages. Capture every four seconds under normal load, allowing five seconds for resources and ten for position and exploration. Save again on departure and controlled stop. A backup is a separate copy of the complete database. |
| View sequence · Ansichtsfolge | Number of an issued personal view within a visit. Acknowledging a sequence confirms application through that view. |
| Permission generation · Freigabegeneration | A withdrawal invalidates prior views and partial transfers. New access needs a fresh projection. |
| Connection pool · Verbindungspool | A server-owned set of reusable JDBC connections. One transaction borrows one slot exclusively. The H2 connection keeping the file open is counted separately. |
| Actor · Figur | Visible person or dragon. The server owns position, facing and action. The local model draws them. |
| Perception · Wahrnehmung | What one character can recognise now. A silhouette is an anonymous shape. Appearance adds species or item type. Identity permits the public name and equipment or the interaction key of a loose object. |
| Tick · Simulationsschritt | One 50 ms simulation interval while occupied. A rendering frame is independent. |
| Revision · Revision | Ordering value for world updates. Commands and session changes can also advance it. |
| Frame · Zustandsbild | Complete view for one recipient and revision. The account client also reconstructs it from changes. The comparison includes current permissions and private inventory. Receipts describe earlier transactions separately. |
| Sequence · Folge | Number within a visit. A stream change names the last issued sequence. The pull comparison uses the confirmed sequence. |
| NPC · Nichtspielerfigur | Server-controlled actor with separate blocking flags for approaching players and NPCs. |
| Footprint · Grundfläche | Collision disc around the centre of an actor. A flying account dragon disables both blocking flags. |
| Hatchling · Jungdrache | Autonomous dragon on the local meadow or on account patrol. Its golden fire is harmless. Only an account attack warns of a bite. |
| Geometry level · Geometriestufe | One of two weighted surfaces on the same actor skeleton. Profiles choose a level by projected size. Poses, grips and cues stay with the actor. |
| Render interval · Renderintervall | Time between two completed render callbacks. Monitor presentation is a separate measurement. |
| Local variant · Lokale Variante | A compatible model for one game process. It changes appearance only. |
| Landing · Landung | The first eight grounded ticks after flight. The server reports `land` only once the site is clear in the account world. The local meadow keeps the collision circle even in flight. |

## Ownership and appearance

| English · Deutsch | Meaning |
| --- | --- |
| Item type · Gegenstandstyp | A named definition with slots and a model, shared by any number of copies. |
| Item instance · Exemplar | A single piece with a permanent UUID. Its owner and location may change. |
| Spawn · Fundstelle | Named offer with a type, point and optional pickup delay. |
| Respawn · Nachschub | A new piece at a vacated site after its delay. The original stays with its owner. |
| Item · Gegenstand | A particular instance in exactly one place. A visible offer can still be protected. When two players claim it, only the winner receives it. |
| Inventory · Inventar | Owned items currently carried but unequipped. Only the owner sees them. |
| Loadout · Mitgeführter Bestand | Inventory plus equipment, including bag and socket contents. Stored pieces and buyback claims stay separate. |
| Equipment · Ausrüstung | Worn or held items visible to others. A slot is one attachment location. One greatsword occupies two slots. |
| Garment · Kleidungsstück | One visual region of a human model. A preview style has no inventory ID or combat effect. Body armour covers the chest or leg region. |
| Take / equip / unequip · Aufnehmen / Anlegen / Ablegen | Ground → inventory → equipment → inventory. The local meadow has no drop or trade operation. In account worlds, dropping an item and trading it are separate actions. |
| Rig / socket · Skelett / Ansatzpunkt | Joint structure and a named local position where geometry or a grip is attached. Clothing layers are independent of weapon slots. |
| Request ID · Vorgangs-ID | Client key for one intent. The account server records successful transfers per character. Read that key after a disconnect. A receipt describes an earlier result and cannot replace current ownership. |
| Tool · Werkzeug | Local panel that can be grouped, split, detached or hidden. Closing it retains game state. |
| Character · Spielfigur | Permanent public identity with a unique name and one owner. A race defines base attributes and available body forms. The private login never serves as a character key. |
| Reference path · Referenzweg | An ordered set of scenarios across the account client, web administration, content editor and original local demo. |
| Load series · Lastreihe | A sequence of repeatable player counts in independent copies of one synthetic frontier database. |
| Recovery set · Wiederherstellungssatz | A database backup, matching published resources, software and approved implementation versions for a separate restore. |
| Load window · Lastfenster | Measurement after warm-up until the final sample. The driver retains the full target. A guest may inspect the same current view repeatedly without receiving new data. Repeat a failed window only with a fresh test store. |
| Action latency · Antwortzeit einer Aktion | Elapsed time until the driver obtains the game response. The scheduled measurement includes the delay before the call. The dispatch measurement starts immediately before the call. Both end before any jME rendering. |
| Counterentry · Gegenbuchung | A new ledger debit linked to a confirmed coin award and its justification. |
| Dragon watch · Drachenwache | A personal assignment to make a shortsword and help defeat the dragon after the farmer story. |
| Release history · Versionsverlauf | Immutable snapshots of approved scenario data with author, time and linked story edition. |
| Content package · Inhaltspaket | A local versioned data file containing only approved definitions, scenario parameters and their origin. |
| World definition · Weltdefinition | A JSON file in a content kind with a stable UUID and versioned fields. A readable reference names the kind and relative path. |
| Scenario · Szenario | A set of mutually validated village rules for a story, services, practice and boss rewards. |
| Catalogue draft · Katalogentwurf | A private typed working copy held by one active privileged session. |
| Solo trial · Einzelprüfung | A server-controlled practice encounter that teaches one path without consuming equipment or changing ordinary combat rewards. |
| Pinned objective · Angeheftete Aufgabe | A selected objective mirrored in a compact dock during this character session. |
| Warrant · Fahndung | Temporary restriction tied to one personal incident and distinct from permanent reputation. |
| Delivery deadline · Lieferfrist | Exclusive instant by which the required pieces must have been handed over. |
| Task credit · Aufgabennachweis | Durable credit for one verified event in a particular quest run. |
| Dialogue offer · Gesprächsangebot | A short-lived selection scoped to one visitor, incarnation and story revision. |
| Quest run · Questdurchlauf | One acceptance by a specific character using a frozen edition and independent answers. |
| Quest guide · Questhinweis | A broad direction for an unexplored pinned quest area or a fixed map mark on personally known ground. |
| Pinned objective · Angeheftetes Ziel | Compact personal view of an active chapter during the current visit. Pinning leaves the saved run intact. |
| Reputation · Ruf | Personal score from −1000 to +1000 independent of membership rank. |
| Economic circuit · Wirtschaftskreislauf | A single piece followed from production through transfer, storage and recovery to destruction. |
| Production unit · Werkstatteinheit | One confirmed recipe execution in a series, identified by series UUID and ordinal. |
| Occupation · Beruf | Permanent skills and learned recipe keys independent of the current combat path. |
| Trade approval · Tauschzustimmung | One character’s approval of the exact visible revision of a bilateral proposal. |
| Buyback · Rückkauf | One reserved original owned exclusively by the selling character at a permanent merchant assignment. |
| Cart · Warenkorb | A proposed exchange of specific pieces, quantities, material and money for one visitor at a known counter. |
| Exchange revision · Tauschrevision | The shared integer version of both sides of one agreement. Editing either side clears both signatures. The original agreement UUID identifies its private receipt. |
| Allocation · Zuteilung | Shared units and refill slots reserved for one character and an exact cart. The receipt proves settlement. |
| Follow-up · Folgeauftrag | Durable command saved with payment. The counter records its effect and completion together. |
| Unit price · Einzelpreis | The confirmed copper amount per unit, including condition and eligible multipliers. |
| Matched trial · Paarvergleich | A reproducible party run in which only one member changes specialisation under identical scheduled conditions. |
| Bond · Schutzbund | A temporary share of another group member’s incoming damage taken before either recipient uses shields. |
| Coating · Giftauftrag | A timed supply of charges on one particular blade, spent by damaging contacts. |
| Recall allowance · Rückrufkontingent | One successful combat recall per team and boss attempt, independent of the number of submitted offers. |
| School lock · Schulsperre | Interruption of an active spell and temporary exclusion of further casts in its school. Damage type remains a separate property. |
| Perfect block · Perfekter Block | First six simulation steps after deliberately raising a shield when the one-second window lock has expired. |
| Body form · Körperform | Permanent choice of a playable race’s appearance. The **Gestalt** control in character creation chooses a male or female form. The body form uses the race’s game values and the shared equipment. |
| Character class · Charakterklasse | Permanent training family of one character. An identified character displays its recognised class ornament with either geometry level. A specialisation is an independently learned, reversible choice within that family. |
| Class preview · Klassenvorschau | Personal view of the proposed path and attribute, the active path, class level and free points. A preview grants no new skill. Switching or allocating requires a separate confirmation. |
| Collection claim · Abholanspruch | A reserved item assigned to one character at victory, unavailable to inventory actions until successfully collected. |
| Personal quality roll · Persönlicher Qualitätswurf | A private choice of the lowest desired equipment grade in one eligible circle. |
| Ability credit · Fähigkeitspunkt | Post-cap credit for one character, separate from free attributes and skill practice. |
| Reward circle · Beutekreis | An admitted group identity or solo hero within one enemy attempt. |
| Death transition · Todesübergang | A settled zero balance with one death identity shared by every competing offer. |
| Combat log · Kampfprotokoll | Personal results and public gestures observed by this character. |
| Encounter attempt · Begegnungsversuch | One runtime identity for the active encounter, its phase decisions and participating bodies. |
| Threat list · Kampfliste | Current opponents and their threat for one NPC, cleared when pursuit ends. |
| Pack assistance · Rudelhilfe | A limited call from an ordinary wolf to eligible nearby animals. A called helper keeps its own threat list and does not relay the call in that fight. |
| Home recovery · Heimkehrschutz | The protected return after an NPC loses its last valid opponent. It ends at home with full life. |
| Movement correction · Positionskorrektur | A server-authorized change to a reachable position after repeated failed movement attempts. It preserves the actor and its current activity. |
| Combat link · Kampfbeteiligung | One active opponent relationship within a possibly longer combat status. |
| Spell pulse · Zauberschritt | One application of a channel, funded immediately before its effect. |
| Effective healing · Wirksame Heilung | Healing that fills missing health after simultaneous damage, excluding overhealing. |
| Damage component · Schadensanteil | Typed contribution to one hit, sharing its reaction and critical result. |
| Ability grant · Fähigkeitsquelle | One specific way of using an ability at a given rank with its own costs and a declared cooldown scope. |
| Weapon interval · Waffenintervall | Minimum separation between starts, retained across interruptions and weapon changes. |
| Target focus · Fokusziel | Separately pinned observation that expires when its personal visibility ends. |
| Local journey · Lokale Reise | An explicit character transition with one confirmed arrival and its original receipt on the same server. An unconfirmed journey reserves both sides while the server checks the original receipt. |
| Live chat · Livechat | Private delivery to connected recipients. Optional operator records are isolated from the player channel. The local list holds up to 100 messages from the current visit. |
| Group signal · Gruppensignal | Time-limited group pin or priority symbol. Neither confers sight. |
| Adventure group · Abenteuergruppe | Temporary server association with one leader and a stable numbered seat for each member. Group status is a public summary for members. It grants no terrain or coordinates. |
| Personal shortcut · Persönlicher Schnellzugriff | A local character reference to an exact equipment piece or an eligible piece of a type. Missing exact references stay unresolved. Bind F1 to F12 separately for each character. |
| Quick slot · Schnellplatz | Key 5 selects one active rank from its exact source during a single visit. Source loss disables use. F1 to F12 remain separate item bindings. |
| Voluntary drop · Freiwillige Ablage | Individual property placed on the ground with a temporary pickup priority and a deadline independent of spawns. |
| Item quality · Gegenstandsstufe | Generated base grade. Independent enhancements belong to the same piece and never change that grade. |
| Item level · Itemlevel | Permanent integer value of an equipment piece. Its budget follows from item level, points per level and the equipment slot factor. |
| Suppression · Unterdrückung | An application remains present and ages while its contribution is inactive. A suspended application is missing a prerequisite. |
| Effective value · Wirksamer Wert | A derived property of a player or NPC. Rebuild it from the underlying causes, including the actual placement of carried items. |
| Preset · Ausrüstungssatz | An ordered personal list of instance UUIDs and preferred equipment slots. Missing pieces invalidate its application. At the trainer its name is a learned specialisation. |
| Material stack · Mengenstapel | One located UUID with a positive count of interchangeable units of one edition. Individual equipment always counts as one unit. |
| Smith contact · Schmiedekontakt | Personal introduction to the meadow smith. Only the visitor sees the offers. |
| Forge unit · Schmiedeeinheit | One separately approved part of a series. A receipt identifies the series and unit. Profession results are recorded separately. |
| Directed relationship · Gerichtete Beziehung | One character’s attitude to a specific other character. The reverse direction is independent. |
| Behavior assignment · Verhaltenszuordnung | One actor instance, one assignment key and its own implementation state. |
| Inventory revision · Inventarrevision | A character’s committed inventory counter. The separate socket sequence identifies a projection. |
| Stock version · Bestandsversion | The global version orders writes to pieces. A holder marker is the latest global version that affected one owner, permanent ground or the voluntary drops of a level. The inventory revision separately counts the character’s receipts. |
| Receipt · Beleg | Original committed result for a character and request key. It may describe earlier ownership. |
| Item location · Gegenstandsort | Exactly one ground position or one owner with an equipment flag per live UUID. |
| Binding · Versionsbindung | An instance keeps its template and edition, including inherited values. A missing override restores the default. |
| Instance store · Instanzspeicher | A named PostgreSQL database for the edition and load count of a playthrough. The directory pins its physical deployment and placement revision. A server change does not change the store. |
| Offline move · Offline-Umzug | With every game process stopped, an administrator changes storage for an existing instance. The durable startup barrier remains until the checked switch or cancellation. |
| Placement offer · Platzierungsangebot | A host advertises spare capacity for an approved route. Only a confirmed start reserves its slot. A separate seat reservation is for a character. |
| Fence marker · Übernahmestand | Latest owner number recorded in the directory for each write target. Both stores must confirm the new number and the level must load before the owner can start. |
| Control revision · Steuerungsrevision | Revision of a live activation covering confirmed interventions and automatic quarantines. The deployment has a separate revision for desired settings. |
| Diagnostic recording · Diagnoseaufzeichnung | A temporary selection of decisions and causes in one instance. Exports omit payloads and credentials. |
| Maintenance plan · Wartungsplan | Scope and deadline confirmed by an administrator. The plan stays in effect until explicit release. Each affected activation acknowledges its own checkpoint. |
| Recovery set · Sicherungssatz | Offline copy of all stores and the server package with a manifest and a completion marker. Each generation has a unique UUID. |

## Planned vocabulary

A **transfer** moves control between instances. A **dungeon** can have private instances per character or group. A **reset** ends a run. Unloading can leave the run resumable. JADV-139 supports transfers between fixed zones. See the [planned expansion](docs/SPECIFICATION.md#planned-character-and-world-expansion).

| Term | Meaning |
| --- | --- |
| Map key · Map-Kennung | Stable identity shared by the entrances and versions of a map. |
| Instance binding · Instanzbindung | One character’s assignment to a particular run of a map. |
| Milestone · Etappenziel | Confirmed, shared achievement that determines a part of the state of a run. |
| Return location · Rückkehrort | Place outside the instance from which the character entered and to which the character returns on exit teleport. |
| Personal site · Persönliche Fundstelle | A place with a collectible find that each eligible character can use independently. |

---

[Guide index](docs/README.md) · [![UK](docs/images/uk.png) English](GLOSSARY.md) · [![DE](docs/images/de.png) Deutsch](GLOSSARY_de.md)
