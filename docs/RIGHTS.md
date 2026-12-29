[![UK](images/uk.png) English](RIGHTS.md) · [![DE](images/de.png) Deutsch](RIGHTS_de.md) · [Guide index](README.md)

# Third-party notices and rights review

**Terrain images.** Only use your own material after reviewing all inputs. Record origin, creator and permission for use in the game, transfer to players and local caching. The recorded declaration is evidence of a statement. It cannot establish ownership on its own. Exclude third-party images and uncertain rights. Server operators should retain the original evidence with the content digest. Testing uses generated geometric pixel values in temporary directories only. Package distribution remains a separate decision.

**Private tests only. Distribution remains blocked.** Review exact files, notices, corresponding sources, use and destination independently. The [MIT terms](../legal/shared/JAdventure-MIT.txt) apply to project work.

## Acknowledgements

| Use | Components and terms | What to keep |
| --- | --- | --- |
| Source build | Apache Software Foundation, Maven Wrapper 3.2.0 and Maven 3.9.11. The wrapper is included. Maven itself is downloaded. | [Apache 2.0](../legal/shared/Apache-2.0.txt), [wrapper notice](../legal/wrapper/NOTICE.txt), JAR and script headers. The [wrapper change](../legal/wrapper/README.txt) selects Temurin on macOS. |
| Private Compose service | Docker Official Images for PostgreSQL 17.12 Bookworm and Eclipse Temurin 25.0.5.1+2 are pinned by OCI digest for local build and testing. PostgreSQL uses the PostgreSQL License. Its container packaging uses MIT. Temurin and the underlying distribution retain each component’s notices. | Retain the original notices and Java legal directory in the local image. Review platform manifests, dependencies and corresponding source instructions separately for any delivery. [Pinned PostgreSQL image](../compose.yaml) · [Pinned Temurin image and local build](../scripts/compose-local/Dockerfile) |
| Private GLB test | jMonkeyEngine Team 3.10.0-stable and LWJGL 3.4.3 (BSD-3-Clause), jMonkeyEngine native-directories and native-common 0.1.5 (MIT), Sam Lantinga and contributors, SDL 3.4.14 (zlib), Google Gson 2.14.0 (Apache 2.0). | [Reviewed runtime archives](../jme-probe/runtime.sha256) for private tests only. Preserve original notices and licences. Recheck embedded components before any distribution. The synthetic strip is original work. The probe has its own inventory. The private game package uses the separately pinned inputs below. |
| Private input comparison | Same graphics stack as the GLB test. Simsilica LLC, Paul Speed and contributors, Lemur 1.16.0 (BSD-3-Clause). Guava Authors 33.7.2-jre (Apache 2.0) and SLF4J API 2.0.18 (MIT). Nifty GUI and default controls 1.4.3 by void256, Martin Karing and contributors (BSD-2-Clause), including Bushe Enterprises event code (Apache 2.0). | [Reviewed archives](../ui-probe/runtime.sha256). Preserve original copyright, notices, licences, conditions and disclaimers. No endorsements. Original glyphs. No external fonts or styles, game packages or distribution. |
| Human and equipment | The private game archive contains the GLB and JSON pairs for [clothing](../models/human/wardrobe.json) and [pieces](../models/human/gear.json). Verify all four hashes in source and archive. [Rover](../models/human/rover.json) is a separate rig test. All geometry, colours, weights and motions are original. No external textures. | Blender Foundation and contributors, Blender 5.3.1 (GPLv3) with glTF export as a local tool only. No Blender software or extensions are distributed.  [Simpler clothing](../models/human/wardrobe-simple.json) adds the derived GLB and its assignment from the same original Blender source. Their hashes are checked as well. |
| Playable body forms | JAdventure’s [original wardrobe](../models/human/wardrobe.blend) and [original derivation](../scripts/export-body-form.py) produce the [female human](../models/human/human-female.blend), [male orc](../models/human/orc-male.blend) and [female orc](../models/human/orc-female.blend), each with full and simplified GLBs and mappings. The retained original rig and materials use the project’s MIT terms. The derivation adds original shapes and colours using the same materials. | Same local Blender and glTF tooling. Keep the three editable sources and derivation outside the game archive. Check the twelve packaged model and mapping hashes. |
| Class markers | The [original Blender source](../models/human/class-marks.blend) and [original script](../scripts/export-class-marks.py) create five independently authored shapes and solid materials under the project MIT terms. | Keep the editable source out of the game archive. Check the [mapping](../models/human/class-marks.json) and GLB digests. The same local Blender and glTF tools are used. |
| Equipment expansion | The [rigid Blender source](../models/human/gear-expansion.blend) and [weighted Blender source](../models/human/wearables.blend) use original geometry, materials and the shared JAdventure rig. Both come from the [original authoring script](../scripts/export-equipment-expansion.py). No linked media. | Keep editable sources outside the archive. Check both GLBs and [rigid](../models/human/gear-expansion.json) and [weighted](../models/human/wearables.json) assignments by hash. Blender remains a local tool. |
| Quality detail trial | The [original Blender source](../models/human/quality-details.blend) and [authoring script](../scripts/export-quality-details.py) produce original solid reliefs for the project’s dagger and robe under the JAdventure MIT terms. | Keep the editable source outside the archive. Check the [mapping](../models/human/quality-details.json) and GLB digests. Blender is a local tool. |
| Hatchling | Original geometry, weights, materials, animation and [mapping](../models/dragon/hatchling.json). Check both hatchling.glb and hatchling.json by hash before and after packaging. | Same local Blender tool. Keep the editable [source](../models/dragon/hatchling.blend) outside the game archive. No linked media.  The [simpler hatchling](../models/dragon/hatchling-simple.json) is derived from the same original Blender source. Check these two hashes as well. |
| Settlement animals | Four original Blender files with geometry, skeletons, weights, colours and movements under MIT. The [generator](../scripts/export-settlement-animals.py) starts each animal in an empty scene. | Blender 5.3.1 runs the local export. The [approval catalog](../legal/animals/approved-animal-models.properties) binds four GLBs and four mappings to exact digests. The editable files in `Assets/Sources/Animals` stay in the authoring tree. |
| Courtyard kit | Eight original floor images and eight wall, door and ornament pieces. Codex created the patterns and geometry on 27 December 2026 for JAdventure under MIT. The [editable generator](../models/build-kit/generate.py) contains the source. No external references, images or fonts. | Compare the [hashes](../legal/shared/build-kit.sha256) in the source tree and the shared protocol archive. Blender 5.3.1 is a local export tool. |
| Starting areas | Codex created the [Alderwell](../content/JAdventure/Levels/Humans/StartingVillage.json) and [Clayspear](../content/JAdventure/Levels/Orcs/StartingVillage.json) and [Java geometry and ground details](../client/src/main/java/org/jadv/client/render/scene/PersonalScene.java) for JAdventure on 28 December 2026 under MIT. The well, timber house, fire, palisade, hut, tree and rock models are original. | Keep the authoring definitions and implementation. The art uses the existing renderer. The new models require no media files. |
| Local variants | Only use original or cleared input in the selected directory. Tests use changes to the game models and original pixel patterns. | Local files stay outside game archives and server transfers. Check permission for each new source separately. |
| Editor | Oracle and contributors, [Eclipse Temurin](../legal/client/Temurin-NOTICE.txt) 25.0.5.1+2 and OpenJFX 27.0.1.1. GPL v2 with the Classpath Exception where designated. This software is based in part on the work of the Independent JPEG Group. | [Editor credits](../legal/editor/credits.tsv), [acknowledgements](../legal/editor/ACKNOWLEDGEMENTS.txt), [JavaFX license](../legal/client/javafx/LICENSE), accompanying exceptions, third-party notices, runtime legal tree and matching sources. |
| All three runtimes | FasterXML and contributors, Jackson 2.21.8 with annotations 2.21, Apache 2.0. Embedded parser and number conversion code has additional MIT and Boost notices. | Preserve all original JARs with their META-INF files. |
| All three runtimes | Protocol Buffers Java 4.35.0, Google Inc., BSD-3-Clause | Preserve [original notice](../legal/shared/Protobuf-LICENSE.txt) and unchanged archives. |
| Game menu | Graphics stack of the GLB probe. Local JDK 25 logical font. Original scene. No bundled font. | Preserve original notices, terms and disclaimers. See [runtime inputs](../legal/client/credits.tsv) and [acknowledgements](../legal/client/ACKNOWLEDGEMENTS.txt). |
| Server | Quarkus 3.40.2.1, Qute Core 3.40.2.1 (Apache 2.0), Netty, Vert.x, SmallRye, Jakarta, MicroProfile, JBoss and contributors. See the [server catalogue](../legal/server/credits.tsv) for versions and declared terms, including alternative licenses. | [Acknowledgements](../legal/server/ACKNOWLEDGEMENTS.txt), [changes](../legal/server/changes.txt), [Netty notices](../legal/server/netty/NOTICE.txt), [source access](../legal/server/SOURCES.txt), [CRaC](../legal/server/crac.txt), all original notices and required source access. |
| Connection pool | HikariCP 7.1.0, Brett Wooldridge, [Apache 2.0](../legal/shared/Apache-2.0.txt). | Retain the original JAR, source notices and license. Verify the source archive against [its SHA-256 digest](../legal/server/SOURCES.txt). |
| Database | H2 Group 2.5.252, [MPL 2.0](../legal/server/MPL-2.0.txt). PostgreSQL JDBC 42.7.14 and embedded OnGres code, BSD-2-Clause. | Keep driver notices, [corresponding sources](../legal/server/SOURCES.txt) and source access. PostgreSQL itself runs externally. |
| Build and tests | Maven plugins, Quarkus augmentation and JUnit Jupiter 6.1.3. JUnit uses EPL 2.0. Build dependencies may carry different file-level licenses. | Exclude tool caches, tests and reports from binary deliveries. Review generated content separately. Lombok 1.18.48 from The Project Lombok Authors is a compile-time tool. Retain the original JAR with its LICENSE including MIT and embedded component notices in the build cache. Exclude it from all three runtimes. |

The private game image uses 16 common external archives and exactly three native LWJGL archives for the host. A separately built Java runtime uses [Temurin 25.0.5.1+2](../legal/game-image/temurin.sha256). The local DEMO service carries the checked Quarkus dependency tree. Verify the [standalone package notices](../legal/game-image/ACKNOWLEDGEMENTS.txt), extracted inventory, Java module licences and image manifest. The archived game omits the unused jME Lucida Console and default bitmap fonts, virtual joystick media and five fallback icons. The remaining jME entries and notices match the pinned original. Java draws through system fonts. The builder excludes unapproved ANGLE and shader compiler files. Record actual Windows native library names and corresponding sources from the package review before delivery. Sign-off for an editor image grants no permission for the separate game image.

The server uses 105 external JARs. HTTP compression is disabled and Brotli4j is excluded. Review the native codec before enabling it. Include the original sources in `sources/libraries/` and the mapping in `sources/libraries.tsv`. Use the [EPL 2.0 option](../legal/server/EPL-2.0-and-alternative.txt) for the applicable Jakarta and Parsson portions and the [32 listed Vert.x files](../legal/server/vertx-epl.tsv). Use Apache 2.0 for Vert.x where expressly offered. Keep all original notices.

Retain all four OnGres archives with the [server sources](../legal/server/SOURCES.txt). Review actual runtime archives, native components and source access again before delivery. Previous desktop package inventories cannot establish this.

## Every change

1. Before use, list new and changed inputs, including indirect libraries, generated code, native binaries, icons, fonts, models, textures, audio, maps, datasets, translations, documentation and services. Distinguish references, private inputs, caching, network calls, export and redistribution.
2. Record source, author or rights holder, revision, date, exact terms, changes, intended recipients, evidence and obligations. Check compatibility, required notices, sources and build scripts, trademarks, database rights, privacy and provider terms separately. Public access or AI assistance alone cannot establish permission. Exclude unresolved uses and track a decision.
3. Rebuild in isolation. Compare resolved files including plugins and classifiers with upstream originals. Inspect the final diff and untracked files. Update both guides, the affected catalogues, original notices and any applicable website credits. For an original-only change record what was checked. Renew the [input checksums](../legal/inputs.sha256) only after inspecting each difference. Each line contains a SHA-256 digest, two spaces and a relative path.
4. Run these checks from the project root using Python 3.11 or later and Git. Build the [packages](DEVELOPMENT.md#build) first. Use a trusted checkout. Install hooks once per clone and again after hook changes.

```sh
python3 scripts/check-rights.py install
python3 scripts/check-rights.py doctor
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py runtime
python3 scripts/check-rights.py packages
python3 scripts/test-rights.py
scripts/check-no-brew
```

The [checker](../scripts/check-rights.py) checks game archives separately. The [macOS check](../scripts/check-macos.py) and [Homebrew isolation](../scripts/check-no-brew) concern only the editor image on macOS arm64. Use a graphical session with the macOS development tools. Never bypass a mismatch.

## Commits and delivery

Inspect `git diff --cached` and run `.git/hooks/pre-commit`. Use the printed record command only after a manual review, with a specific finding and durable evidence reference. Repeat the check. Findings in `.git/jadventure-rights/` bind the tree and parents. Pre-push checks intermediate commits too. For imported history inspect each diff and run `python3 scripts/check-rights.py review COMMIT` with its full ID. Never automate a finding. Hooks are local and do not establish authorship.

Before delivery isolate the exact output, including notices and corresponding source bundles. Exclude saves, secrets and private files. Inspect archives recursively. Run the following with the actual directory and destination. Keep the decision outside the directory.

```sh
python3 scripts/check-rights.py inventory DIRECTORY
python3 scripts/check-rights.py check DIRECTORY DESTINATION DECISION.json
```

The decision requires `project` set to `JAdventure`, explicit `approved` set to true, a matching `destination`, the complete reviewed inventory in `files`, an empty `open` list and written `owner`, `date`, `version`, `rights`, `notices` and `sources` evidence. Missing evidence, changed bytes or a failed check block delivery. Verify identity and authorization separately. This local comparison cannot authenticate the decision. Recheck the delivered bytes. Publication requires explicit authorization.

## Private package verification

For a private rebuild retain the exact Temurin archive, its metadata and SBOM, the corresponding OpenJDK sources, Temurin build scripts and OpenJFX source tree. Check every original digest before extraction. Verify the JDK bundle signature and compare its Home directory with JAVA_HOME. A match for the Java sources does not establish a native rebuild.

For a private rebuild, match the application sources and legal files to the build. Map each server and client dependency to its binary digest and source archive. Check the unpacked paths, modes, hashes and application signature. Keep local accounts, caches and saved games outside the package.

Rebuild from the extracted sources in a new directory without target folders. Record the toolchain and dependency cache. Compare third-party files byte for byte. For generated JARs also compare every entry by path and digest. Exercise the received application and server with a fresh profile and confirm that a missing delivery decision blocks transfer.

Inspect nested source archives without executing their contents. Review embedded tools, test archives, certificates, fonts and sample media separately. Record unreadable files and unresolved attribution. A successful inventory cannot grant redistribution rights.

**Metal on macOS.** OpenJFX 27.0.1.1 supplies `jfxshaders.metallib` in the platform-specific `javafx-graphics` JAR. JavaFX can still use Metal. Building, running and packaging JAdventureEditor and checking the package require no shader rebuild or Metal compiler.

Check the JAR against the [editor catalogue](../legal/editor/credits.tsv) and run `python3 scripts/check-rights.py packages` from the project root after building. The macOS check compares the embedded library byte for byte with the JAR entry. Stop on any mismatch. Review the origin, version, digests, corresponding sources, licences and notices again when changing the graphics dependency or platform. Verify the source access and permissions for each actual delivery.

---

[Guide index](README.md) · [![UK](images/uk.png) English](RIGHTS.md) · [![DE](images/de.png) Deutsch](RIGHTS_de.md)
