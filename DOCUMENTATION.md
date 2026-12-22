# Documentation requirements

Apply this checklist to every change. The person or agent making the change owns the updates, even when no documentation plugin is available. A passing link check cannot confirm an assumption.

## Scope and language

- Write the project README, glossary and every Markdown guide under `docs/` in English and German. Keep the two agent instructions, [AGENTS.md](AGENTS.md) and this file, in English only, without language switches.
- Include current product knowledge, examples and reproducible checks. Keep planning records, historical reviews and issue tracking outside the project. Do not reference them by number, path or link from product pages.
- Use only relative links, images and anchors within the project. A reader must be able to follow them in an isolated copy. Show service addresses as literal code when needed for operation.

## Before editing

1. Read the [index](docs/README.md), applicable rules, [terms](GLOSSARY.md), architectural decisions, assumptions and existing checks. Write down who needs what, the starting state, the action, the observable result and one failure case.
2. Keep product rules (`JADV-nn`), assumptions (`A-nn`) and test cases distinct. Keep existing identifiers stable. Use a new ID for a new promise. Identify affected consumers, resources, stored data, examples and tests before implementation.
3. Add AI or developer choices to [assumptions](docs/ASSUMPTIONS.md). State origin, status, reason, effect, alternative, reversal cost and a check or question. Only an explicit decision can change an assumption to agreed. Keep proposals outside the current contract.

## Update with the change

| When this changes | Required contents |
| --- | --- |
| Rules and vocabulary | Glossary in both languages, actor, invariant, normal and boundary cases, ownership, timing, competing actions, error and recovery. Update the specification and evidence together. |
| Topology, messages or storage | Processes, modules, authority, call sequence, transport, direction, types, units, optional fields, versioning, failure, trust boundaries, compatibility, migration and example payload. |
| Code, map, model or animation | Developer guide with paths, entry points, schema, coordinates, units, references, defaults, construction, reload or rebuild, a working edit, visible result, rollback and a regression check. Identify hard-coded couplings. |
| UI, build or operation | Player steps, screenshots if useful, prerequisites, installation, exact commands and working directory, defaults, logs, health checks, data location, backup, restore, update, rollback and troubleshooting. |
| Any change | Add an actionable [review path](docs/ACCEPTANCE.md) with scope, rule IDs, assumptions, steps, pass criteria, evidence and limits. Keep the review steps reproducible using only files in this project. |

## Rights and acknowledgements

Apply the [review procedure](docs/RIGHTS.md) and update both language editions and packaged acknowledgements with any changed rights, inputs or outputs. Keep original legal texts byte-exact. Their mandatory identifiers and original addresses are part of the text. Keep research links and historical evidence separate from the standalone guides.

## Completion checklist

- [ ] English `NAME.md` and German `NAME_de.md` have equivalent headings, instructions, values, links, samples and warnings. Keep identical command syntax and German UI labels. Use relative links to the selected language. At top and bottom link both editions with `docs/images/uk.png` and `docs/images/de.png` and readable labels. Include new pages in the index.
- [ ] Maintain one continuous manual per role. Preserve English section markers and rule links in the configured handbook sources. Translate headings for German readers. Never duplicate machine identifiers across source books. Update `docs/handbooks/` if changing the structure.
- [ ] From the root run `python3 scripts/check-docs.py` with Python 3.11 or later. Compare both editions manually, open the links, execute relevant examples in an isolated world, inspect actual assertions, record version, environment, commands, results, skips and residual risks. A fresh reader must be able to repeat the check without this conversation.
- [ ] If the map or item catalog changes, refresh the [welcome example](docs/examples/welcome.json) from a matching test server. Capture a matching [solo frame](docs/examples/frame.json) with all item locations accounted for. Use only disposable test profiles. Check numeric examples in the text, including positions and version fields. The checker compares the map and catalog, but cannot infer intent or verify prose.
- [ ] In the handoff list the changed chapters, standards and specification findings, and remaining checks. For each unaffected area say why it remains correct. Keep earlier evidence available and date any replacement. Do not treat generated coverage or agent output as user approval.
