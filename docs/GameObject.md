[English](GameObject.md) · [Deutsch](GameObject_de.md)

# GameObject · Persistence, status and validation

[Documentation](README.md) · [Object management](ObjectManagement.md)

This page describes the persistence and lifecycle contract. The requirements
are in the [specification](SPECIFICATION.md#v2-server-foundation).

For subclass authors, the [GameObject JavaDoc](../server/src/main/java/de/jadventure/business/world/GameObject.java)
describes the construction, snapshot and validation hooks. The
[Persistence JavaDoc](../server/src/main/java/de/jadventure/application/world/Persistence.java)
explains how to restore or copy an object.

## Persistent state

A game object exposes the state that survives a restart as an
`AttributeMap`. The `class` key holds the concrete type's binary Java
name. Other keys represent values, embedded objects, ordered collections
or addresses of separately stored objects. JSON and JDBC share the
attribute contract. An `Instance` stores its map address and its own
state, including embedded NPCs. Restoration resolves the currently
available map definition from that address.

Each construction initializes transient state afresh. A counter for a
running boss fight may be transient. The field's gameplay meaning
determines this. A respawn deadline or the reserved NPC replacement
identity belongs in the snapshot. Derived state is rebuilt during
restore. For example, `Area` creates the occupancy index from its
restored NPCs.

[AttributeMap](../server/src/main/java/de/jadventure/model/world/AttributeMap.java) ·
[Attributes](../server/src/main/java/de/jadventure/model/world/Attributes.java) ·
[Area](../server/src/main/java/de/jadventure/business/world/area/Area.java) ·
[NpcRespawnWait](../server/src/main/java/de/jadventure/business/world/area/NpcRespawnWait.java)

## Annotations and build

The annotation processor checks the contract at compile time for all
direct and indirect `GameObject` subclasses. Every instance field is
classified. Constants, static fields and synthetic compiler fields
are outside instance state.

| Annotation | Placement and meaning |
| --- | --- |
| `@StoredAttribute("key")` | Field or reader method. Declares a stable key and its representation. The value type determines the scalar or embedded representation. Typed references and domain projections use an explicit adapter. |
| `@RuntimeOnly` | Field. Transient state is initialized afresh. Examples include lifecycle status and a contact counter for an ongoing fight. |
| `@Derived` | Field. The value follows from other state during construction or restoration, such as the occupancy index of restored NPCs. The snapshot contains the inputs for the derived value. |
| `@ManualAttributes({"key", …})` | Field or state holder requiring explicit mapping. A typed reader and writer own those keys, for example when capturing an atomic `Player` snapshot. |
| `@RestoreConstructor` | Explicit constructor. Selects the constructor when restoration has several candidate signatures. `derivedKeys` records inherited values supplied by the constructor's own invariant. The type configuration specifies the exact signature of a Lombok-generated constructor. |
| `@FromAttribute("key")` | Constructor parameter. Binds it to a named key when the field declaration alone leaves the mapping ambiguous. An adapter may combine multiple saved values into one argument. |
| `@RestoreSetter("key")` | Method with one typed parameter. Allows an explicit assignment to mutable state after construction. |
| `@RestoreDefault("value")` | Constructor parameter or saved attribute. Declares a constant value. Attribute conversion provides the target type. An optional key can omit its canonical default when written and explicitly treat a legacy `null` as a missing key. |
| `@RestoreDefaultProvider(Provider.class)` | Constructor parameter or saved attribute. Names a statically typed supplier, such as a `Supplier<UUID>` using `UUID::randomUUID`. Generated code calls the provider directly and javac checks its return type. |

Each field has a single classification. A field accessed through a
stored reader belongs to the corresponding attribute. A manual state
holder can declare multiple keys. Each key has a writer and a unique
restoration destination. The build rejects unclassified fields,
inheritance conflicts, unknown keys, ambiguous constructors and
incompatible types. The reserved `class` key identifies the type.
Special keys such as `snapshotVersion` keep their existing contract.

The processor emits typed Java code for each type's declared attributes and restoration function. `GameObject.attributes()` invokes the generated writer through the registry. Explicit projections are written in the same snapshot. `javac` compiles the generated functions with the
server. A generated registry maps saved class names to restoration
functions. It includes embedded types such as `Inventory`, which
implements `AttributeObject` directly. Additional types can supply
bindings through their build. `Persistence` uses that same registry when writing, including embedded objects. A caller taking a direct snapshot with extensions can use `AttributeRegistry.capture`. An absent binding reports the saved class
name in the load error. Field access, conversion and construction run
without reflection or runtime bytecode generation.

### Constructors for every game object

The transition includes the base class and every direct or indirect
subclass, including nested types. Use `@RequiredArgsConstructor` for
required arguments, with `@AllArgsConstructor` if mutable fields are
also set during construction and the signatures fit the type. The
generator selects an unambiguous signature and calls it directly.
A given constructor signature is declared once.

Lombok's generated constructors invoke `super()`. Game objects with
required inherited arguments, normalization or domain invariants use
the corresponding explicit constructor. Name and stack validation
remain part of construction. A generated companion in the same
package can use package-private constructors and accessors. A small
package-private method inside the game object can invoke a private
constructor directly when private visibility must be retained.

A `final` field gets its value from its declaring constructor or its
initializer. Each constructor argument comes from an attribute, a typed
adapter or a declared default. Setters may restore mutable state before
publication and must avoid gameplay side effects and external writes.
Values with a shared invariant are passed to one constructor or method.
Existing builders can still support ordinary object creation.

## Saving

1. The owner selects the confirmed domain state. The existing consistency
   boundary applies to related mutable values. An area captures state
   under its monitor. `Player` reads related activity or ownership from
   its corresponding consistent state representation.
2. The writer emits inherited and declared attributes with their existing
   keys and encodings. Embedded objects write their own maps. External
   references are written as addresses. Declared omission rules govern
   optional defaults.
3. `GameObject.attributes()` returns the detached snapshot with its
   concrete type. `Persistence` derives a standalone snapshot address
   through `PersistenceId`. For bookings, `Store` still writes related
   snapshots atomically with the existing version check.

## Loading and copying

1. `Persistence` reads the addressed snapshot and selects a registered
   restoration function by `class`. The saved type must be compatible
   with the requested type.
2. The function converts the required values. Embedded objects follow
   the same restoration path using the current `Attributes.Resolver`.
   References resolve in the current loading context. The function
   computes constructor defaults. Missing required values or invalid
   supplied values cause a load error.
3. The function directly calls the constructor, applies approved setters
   and builds declared derived state. The candidate stays private.
4. `validate()` checks the complete object. `Persistence` checks the
   address contract when applicable. `ObjectManagement` publishes
   only after both succeed. A restore failure describes the address and
   any available attribute path or validation reasons. Existing
   published instances remain available.
5. `Persistence.copy` uses the same registry and attribute contract.
   The copy and its embedded objects are new Java instances. The root
   needs neither a standalone address nor a directory entry. The
   appropriate resolver binds referenced definitions.

Existing snapshots retain their meaning. A missing `stackSize` remains
the individual-object default `""`. Changing it to `"1/1"` would change
that contract. A documented legacy `null` retains its existing meaning
for that key. Stored IDs are restored from the snapshot. A legacy format
without a required durable ID needs a migration that establishes a
stable identity. Each construction can generate a fresh runtime ID.

This embedded snapshot represents a scheduled NPC replacement. The
restoration constructor receives the placement, deadline and reserved
UUID. The initial reservation may generate a new UUID. Every reload of
that reservation retains the saved UUID.

```json
{
  "name": "nordtorwache",
  "dueAt": "2026-12-30T10:00:00Z",
  "successor": "06c2f986-867b-49da-b890-16219d88e086",
  "class": "de.jadventure.business.world.area.NpcRespawnWait"
}
```

[Persistence](../server/src/main/java/de/jadventure/application/world/Persistence.java) ·
[Store](../server/src/main/java/de/jadventure/application/world/Store.java)

## Object status

Status belongs to the concrete Java instance and is transient. A durable
storage operation or run end marker confirms permanent deletion or
termination. Every new instance starts in `CREATED` after construction.
Durable records determine whether a snapshot remains eligible for use.

| Status | Transition and meaning |
| --- | --- |
| `CREATED` | Construction succeeded. Restoration and first validation may still be pending. The object has yet to enter active management. |
| `VALIDATED` | The complete state is valid. Its owner can publish it. Domain operations may preserve validity while updating it. Edits that can temporarily invalidate state use a private candidate. |
| `INVALID` | The candidate failed validation. Diagnostics are returned. An explicitly repaired private candidate may be validated again. |
| `DELETION_PENDING` | The owner has blocked new actions and is confirming durable deletion or termination. Existing Java references can observe this state. |
| `DELETED` | Durable deletion or termination is confirmed. This is terminal. The handle is cleared after outstanding returns release their visits. Validation cannot reopen the instance. |

`validate()` runs domain checks in `CREATED`, `INVALID` and `VALIDATED`.
The owning service coordinates deletion. After a confirmed failed write
it can restore the prior status. An uncertain result keeps new actions
blocked until the durable state is known. The owner coordinates status
and access checks with existing synchronization. Ordinary unloading
clears the handle and permits a later load of a new instance.
[Object management](ObjectManagement.md#unloading-and-termination)

## Validation

The constructor establishes immediately required invariants, such as
a nonblank name, a valid stack size or a required identity. An invalid
argument aborts construction.

The final `validate()` method checks the complete restored state and
updates the status. It returns a `ValidationResult` with `isValid()`
and structured reasons. A reason can carry a stable code, attribute
path and details. One check verifies that a saved gate exists in the
current map. The process rejects invalid or ended candidates. Validation
itself leaves the durable snapshot unchanged.

A base class defines rules shared by all subtypes. Subtypes can report
additional reasons. If two types need different rules for the same
field, the base retains their common rule and each type supplies its own
requirements. This keeps validation results and publication predictable.

## Acceptance

- A common parameterized check compares all concrete compiled types
  with typed fixtures. Each fixture supplies valid non-default values,
  checks the expected keys and values in the snapshot and verifies the
  restored state independently of the writer. Concrete types exercise
  inherited fields.
- Fixtures exercise supplied optional values, omitted defaults, invalid
  supplied values and transient state. A transient combat value starts
  with a recognizable value before saving and returns to its initial
  state after loading. Owner snapshots or copying exercise embedded types.
- Lifecycle checks confirm that invalid objects report reasons and stay
  unpublished, an old Java reference observes the confirmed end, and
  validation cannot reopen an ended instance.

Existing procedures P215 through P218 cover storage, copying, builders
and management.
[Acceptance](ACCEPTANCE.md#p215-check-the-player-json-round-trip)

---

[English](GameObject.md) · [Deutsch](GameObject_de.md)
