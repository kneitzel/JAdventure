# JAdventure V2

Before **every change**, including resources, tests, configuration and documentation, apply the [documentation requirements](DOCUMENTATION.md). Read the [current specification](docs/SPECIFICATION.md), [glossary](GLOSSARY.md), [acceptance checks](docs/ACCEPTANCE.md) and [verification matrix](docs/VERIFICATION.md). Identify the affected rule IDs and assumptions before editing. In the Java Workspace, use `jadventure-v2` effort paths for this checkout's ADRs, tickets and research.

## Porting gameplay from V1

Implement every gameplay object as a `GameObject` subclass. Persisted
gameplay objects declare their fields with the [snapshot annotations](docs/GameObject.md).
The build registers a typed restoration function which directly invokes the selected
constructor. Explicit adapters preserve existing snapshot representations and domain
rules. Keep runtime-only state out of snapshots. Use the V2 domain
names `Map`, `Zone` and `Instance`. Keep `model.world` exclusively for
generic attribute infrastructure. Gameplay classes and their value types
belong in business packages. Resolve links by typed object ID through the
generic attributes interface.

Keep gameplay behavior in separate implementations and reference it by
stable, typed IDs. The server resolves those IDs through registered
implementations. Persist the reference, its parameters and any gameplay
state needed to resume it.

Use the V1 client as the starting point for the V2 client. Generate Java
protocol types at build time from the schema in `protocol` and use those
types on both sides. Keep domain objects behind the application boundary.

Store one definition per map ID. Operators change map definitions offline
and start the server with the updated files. Zones and instances store
their map IDs and their own state. The map ID resolves to the definition
available on the current server start. V1 map catalogs and revision
selection do not belong in this lifecycle. See the [architecture](docs/ARCHITECTURE.md).

## Required checks

When writing or changing Java, apply the `javadoc` skill and update English
Javadoc in the same change. Explain the type's responsibility, usage and
observable guarantees. Keep shared rules at the responsible type and link
to it from related types. Follow the [Maven site build](docs/DEVELOPMENT.md#generate-the-local-maven-site)
to verify the rendered documentation.

Apply the [third-party rights review](docs/RIGHTS.md) before use, again to the full change including untracked files, and before each delivery. This includes indirect and native components, tools, images, fonts, data, services, documentation, generated outputs and code. Check the original terms for the actual use. Preserve notices and corresponding source access. Exclude unresolved uses and report the evidence and restrictions even without a commit. Never copy a decision from another product. Install and verify the local hooks. Never automate a human finding, bypass the review or treat an inventory as approval.

Keep the README, glossary and all Markdown under `docs/` in English and German. Maintain only `AGENTS.md` and `DOCUMENTATION.md` in English alone. Keep the project self-contained. All documentation links and image references must resolve to files inside this project.

Run `python3 scripts/check-docs.py` from the project root and the relevant [product checks](docs/DEVELOPMENT.md#checks). Keep user saves separate from test runs. Report unchanged areas, skipped checks and remaining risks in the handoff.
