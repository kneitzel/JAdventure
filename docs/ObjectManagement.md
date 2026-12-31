[English](ObjectManagement.md) · [Deutsch](ObjectManagement_de.md)

# ObjectManagement · Addresses and managed objects

[Documentation](README.md) · [Game objects](GameObject.md)

The object directory holds the active instances of one server and
their lookup addresses. An `Id<T>` holds a durable address. A
`ManagedObjectReference<T>` identifies the exact currently loaded
instance. The [game object guide](GameObject.md) describes the
restoration registry, validation and deletion states. The current
contract is in the [specification](SPECIFICATION.md#v2-server-foundation).

The [ObjectManagement JavaDoc](../server/src/main/java/de/jadventure/application/world/ObjectManagement.java)
explains when to keep an ID or a handle and how aliases, unloading and
reloading interact.

## Responsibilities

| Type | Responsibility |
| --- | --- |
| `ObjectManagement` | Owns active objects in one server process. Creates typed IDs, resolves them and clears shared references during unloading. Quarkus injects the directory and its `Persistence`. |
| `Id<T>` | Holds a stable address, expected type and owning directory. Resolves on demand and remembers its latest handle. |
| `ManagedObjectReference<T>` | Holds one exact loaded Java object. `reference()` provides an `Optional<T>`. The handle stays empty after unload. |
| `PersistenceId` | Derives a standalone snapshot address from the object type and state. Selected rules require an exact address match on load. |
| `Persistence` and `Store` | Read and write snapshots. Persistence reconstructs an object. The store reads and writes addressed attribute maps. |

[ObjectManagement](../server/src/main/java/de/jadventure/application/world/ObjectManagement.java) ·
[Id](../server/src/main/java/de/jadventure/application/world/Id.java) ·
[ManagedObjectReference](../server/src/main/java/de/jadventure/application/world/ManagedObjectReference.java) ·
[PersistenceId](../server/src/main/java/de/jadventure/application/world/PersistenceId.java)

## Id and PersistenceId

Managed addresses include `player:pangadil`, `map:ufer` and
`instance:<uuid>`. `Id` validates the syntax and normalizes accepted
slash-delimited addresses to the colon form. Equality and hashing use
the normalized address. The type parameter determines the runtime
type check during resolution.

`PersistenceId` uses the stored form, such as `player/pangadil` or
`instance/<uuid>`. The first matching rule in declaration order also
applies to subclasses. A player uses the name lowercased with
`Locale.ROOT`. An instance uses its stored UUID. With an exact rule,
including instances and maps, persistence checks the input address
against the reconstructed object. A mismatch fails restoration.

The object directory converts a normalized address to the stored
form for a store lookup. `Persistence.save(object)` derives the address
from `PersistenceId`. `manage(object)` also needs an address rule for a
new standalone entry. An existing snapshot of a type without a rule
can remain addressable under its original lookup address.

A persisted relationship stores the address as a value. The server
can construct an `Id<T>` from it after a restart. The address must
resolve to an existing durable snapshot. A runtime alias lasts only
as long as its directory entry.

## Loading and publication

1. `management.id("player:pangadil", Player.class)` creates an
   unresolved typed ID. `id.reference()` inspects its last handle.
   Both operations avoid reading the store.
2. The first `id.get()` resolves the ID. A filled handle returns its
   current object immediately. Otherwise the directory checks the
   requested address and any remembered source address.
3. If an entry is absent, `Persistence` loads and restores the
   concrete type and checks the requested type. Embedded objects
   restore with the snapshot. Managed map references resolve through
   the same directory. The generated restoration function returns only
   domain-valid instances.
4. The directory derives the object's own address. It reuses any active
   handle for that address or creates a handle for the restored
   instance. The object's address and the source address point to one
   entry. Concurrent callers share the active object in one server.
5. The ID remembers the resolved handle. `management.load(address, type)`
   resolves immediately and returns an ID with the object's own
   address. A plain `Id<T>` can continue resolving its original lookup
   address.

An active area owns its current immutable map definition. When only
the map entry is unloaded, a subsequent load can reuse the definition
from a still-active area. A server restart installs an updated offline map.

A missing or invalid snapshot raises `IOException`. An incompatible
caller type can raise `ClassCastException`. A failure publishes no
new entry for the requested object. A later call can retry. The
internal `loadOrCreate` path uses an initializer only when a snapshot
is missing. The new object must match the requested address and
pass validation before publication.

### Example with a source and an object address

Suppose `player/alt` holds Robin's snapshot. The player rule allows
a different lookup address. `management.load("player:alt", Player.class)`
returns a typed ID for `player:robin`. Both addresses share the same
active handle. Unloading clears that handle and removes both addresses.

The returned `player:robin` ID first tries `player/robin` on its next
`get()`. If absent, it can try its remembered source `player/alt`.
The previously resolved Robin ID fails if that source now contains
a different player. A stored relationship to `player:robin` needs a
snapshot at that address.
[Alias and load checks](../server/src/test/java/de/jadventure/application/world/ObjectManagementTest.java)

## ManagedObjectReference in server code

- **An action can resolve the current instance on a later call.**
  Hold an `Id<T>` and call `get()` when the action begins. After an
  unload it may resolve a fresh instance with the same identity.
- **An action belongs to one exact active visit.**
  Hold the handle obtained at entry or the existing `Visit`. Check
  `reference()` inside the synchronized domain operation. An empty
  handle ends that operation. A new visit requires new admission.
- **An action accesses the object briefly.**
  Hold the direct Java reference locally within the checked operation.
  A retained direct reference can still point to the old Java object
  after unloading. Its earlier authority may have expired.

Explicit clearing gives the handle its loose coupling. A filled handle
holds a strong reference. A value from `reference()` describes that
instant. Area writes still need a current visit and its synchronization.
An emptied handle stays empty. The handle and the domain operation
determine active authority. An unloaded object may retain its
`VALIDATED` status. Cluster writes also need confirmed area authority.
[PlayerVisits](../server/src/main/java/de/jadventure/application/world/PlayerVisits.java)

## Unloading and termination

`management.unload(address)` finds the active entry, clears its shared
handle and removes its addresses. For areas it coordinates with the
area monitor. The snapshot remains readable. Unloading does not save
changes. The owning service confirms any changes that must survive
before unloading.

The owning service blocks new actions in an expired run. It confirms
the end marker durably. The directory blocks fresh loads at that
address while the write is outstanding. After confirmation the
service sets `DELETED` on the loaded instance.
Existing references observe the terminal status. The directory clears
the exact handle after outstanding returns release their visits.
A retained area snapshot cannot reopen a finished run. Admission checks
the durable run state after restart as well. A permanently deleted
address is retired in the store.
[States and failures](GameObject.md#object-status) ·
[RunService](../server/src/main/java/de/jadventure/application/world/RunService.java)

## Embedded objects and copies

An inventory item belongs to the storage and lifecycle of its owner.
The `Player` is managed and saved independently. Its ordered
`Inventory` retains generic legacy items. Identified pieces are part
of versioned `Possessions`, including carried items, equipped items
and storage. Both are embedded in the player snapshot. An
`ItemPiece` UUID identifies the piece for a possession booking.
It has no separate directory entry or standalone snapshot. A
transfer confirms the relevant owners' snapshots and keeps the UUID.

Code accesses an item through the current owner state or a domain
operation with the piece UUID. The owner restores the embedded state.
A separately saved item definition, such as an `ItemTemplate` at
`item:kiesel`, can be resolved through a typed ID. A copy made by
`Persistence.copy` is private and has new embedded object instances.
Changing active state requires the owning domain operation and its
confirmation.
[Inventory](../server/src/main/java/de/jadventure/business/world/player/Inventory.java) ·
[Possessions](../server/src/main/java/de/jadventure/business/world/player/Possessions.java) ·
[ItemTemplate](../server/src/main/java/de/jadventure/business/world/item/ItemTemplate.java)

## Verification

P218 checks lazy and concurrent loading, shared handles, aliases,
unloading, reloading and snapshot failures. P241 checks rejoining
and terminal private runs. Lifecycle verification checks that a failed
validation publishes no entry and an existing Java reference observes
the confirmed end.
[P218](ACCEPTANCE.md#p218-check-managed-object-references) ·
[P241](ACCEPTANCE.md#p241-check-private-runs)

---

[English](ObjectManagement.md) · [Deutsch](ObjectManagement_de.md)
