# JAdventure V2

Before **every change**, including resources, tests, configuration and documentation, apply the [documentation requirements](DOCUMENTATION.md). Read the [current specification](docs/SPECIFICATION.md), [glossary](GLOSSARY.md), [acceptance checks](docs/ACCEPTANCE.md) and [verification matrix](docs/VERIFICATION.md). Identify the affected rule IDs and assumptions before editing. In the Java Workspace, use `jadventure-v2` effort paths for this checkout's ADRs, tickets and research.

Apply the [third-party rights review](docs/RIGHTS.md) before use, again to the full change including untracked files, and before each delivery. This includes indirect and native components, tools, images, fonts, data, services, documentation, generated outputs and code. Check the original terms for the actual use. Preserve notices and corresponding source access. Exclude unresolved uses and report the evidence and restrictions even without a commit. Never copy a decision from another product. Install and verify the local hooks. Never automate a human finding, bypass the review or treat an inventory as approval.

Keep the README, glossary and all Markdown under `docs/` in English and German. Maintain only `AGENTS.md` and `DOCUMENTATION.md` in English alone. Keep the project self-contained. All documentation links and image references must resolve to files inside this project.

Run `python3 scripts/check-docs.py` from the project root and the relevant [product checks](docs/DEVELOPMENT.md#checks). Keep user saves separate from test runs. Report unchanged areas, skipped checks and remaining risks in the handoff.
