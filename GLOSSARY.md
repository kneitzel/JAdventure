[![UK](docs/images/uk.png) English](GLOSSARY.md) · [![DE](docs/images/de.png) Deutsch](GLOSSARY_de.md) · [Guide index](docs/README.md)

# JAdventure · Glossary

Use the paired names for gameplay and the [rules](docs/SPECIFICATION.md). Wire names keep their original spelling. For example, Robin can put the shield back in the inventory without returning it to the meadow.

## World and time

| English · Deutsch | Meaning in this game |
| --- | --- |
| Part · Bauteil | Reusable rectangle with ground cells, solid scenery and optional local item sites. Each map occurrence creates its own sites. |
| Anchor · Kartenpunkt | Named world coordinate. Multiple level entries can refer to it. Moving a marker in the editor keeps other references in place. |
| Map · Karte | Assembled terrain and named points for level authors. |
| Level · Level | A map with actor starts, item sites and fixed objects. Visibility and collision are independent. |
| Zone · Zone | Server simulation of one active instance. |
| Instance · Instanz | One playthrough of a level with a persistent UUID, positions, items and deadlines. |
| Profile · Profil | Persistent local name, Robin or Mira. There is no password or account verification. |
| Session · Sitzung | Temporary connection controlling one profile. A reconnect creates a new session. |
| Actor · Figur | Visible human or dragon. The server owns position, facing and action. The local model draws them. |
| Tick · Simulationsschritt | One 50 ms simulation interval while occupied. A rendering frame is independent. |
| Revision · Revision | Ordering value for world updates. Commands and session changes can also advance it. |
| Frame · Zustandsbild | Full, recipient-specific network message for one revision. A save persists only selected data. |
| Footprint · Grundfläche | Collision disc around an actor’s centre. Flight height and wings have no effect on it. |

## Ownership and appearance

| English · Deutsch | Meaning |
| --- | --- |
| Item type · Gegenstandstyp | A named definition with slots and a model, shared by any number of copies. |
| Item instance · Exemplar | A single piece with a permanent UUID. Its owner and location may change. |
| Spawn · Fundstelle | Named offer with a type, point and optional pickup delay. |
| Respawn · Nachschub | A new piece at a vacated site after its delay. The original stays with its owner. |
| Item · Gegenstand | One identifiable object in exactly one place. A ground item is available to both players. |
| Inventory · Inventar | Owned items currently carried but unequipped. Only the owner sees them. |
| Equipment · Ausrüstung | Worn or held items visible to others. A slot is one attachment location. One greatsword occupies two slots. |
| Take / equip / unequip · Aufnehmen / Anlegen / Ablegen | Ground → inventory → equipment → inventory. There is no drop or trade operation. |
| Rig / socket · Skelett / Ansatzpunkt | Joint structure and a named local position where geometry or a grip is attached. Clothing layers are independent of weapon slots. |
| Request ID · Vorgangs-ID | Client-generated key for one intent. The server remembers completed item results per profile. |

## Planned vocabulary

A **transfer** moves control between instances. A **dungeon** can have private instances per person or group. A **reset** ends a run, while unloading should preserve it. A **wizard** is a player allowed to submit content subject to permissions and review. None of these roles or operations is active in version 0.1. See [future scope](docs/ARCHITECTURE.md#future-scope).

---

[Guide index](docs/README.md) · [![UK](docs/images/uk.png) English](GLOSSARY.md) · [![DE](docs/images/de.png) Deutsch](GLOSSARY_de.md)
