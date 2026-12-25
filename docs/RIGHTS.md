[![UK](images/uk.png) English](RIGHTS.md) · [![DE](images/de.png) Deutsch](RIGHTS_de.md) · [Guide index](README.md)

# Third-party notices and rights review

**Terrain images.** Only use your own material after reviewing all inputs. Record origin, creator and permission for use in the game, transfer to players and local caching. The recorded declaration is evidence of a statement. It cannot establish ownership on its own. Exclude third-party images and uncertain rights. Server operators should retain the original evidence with the content digest. Testing uses generated geometric pixel values in temporary directories only. Package distribution remains a separate decision.

**Private testing. Distribution of the current app and server is on hold.** The Temurin image passed the Homebrew isolation test locally and after an independent rebuild on another Apple Silicon Mac. Linux testing covers the protocol, world and server. Before delivery, verify the final files, notices, corresponding sources, permitted uses and destination. The [MIT terms](../legal/shared/JAdventure-MIT.txt) for JAdventure do not replace third-party terms.

## Acknowledgements

| Use | Components and terms | What to keep |
| --- | --- | --- |
| Source build | Apache Software Foundation, Maven Wrapper 3.2.0 and Maven 3.9.11. The wrapper is included. Maven itself is downloaded. | [Apache 2.0](../legal/shared/Apache-2.0.txt), [wrapper notice](../legal/wrapper/NOTICE.txt), JAR and script headers. The [wrapper change](../legal/wrapper/README.txt) selects Temurin on macOS. |
| Desktop | Oracle and contributors, [Eclipse Temurin](../legal/client/Temurin-NOTICE.txt) 25.0.5.1+2 and OpenJFX 27.0.1.1. GPL v2 with the Classpath Exception where designated. This software is based in part on the work of the Independent JPEG Group. | [Client credits](../legal/client/credits.tsv), [acknowledgements](../legal/client/ACKNOWLEDGEMENTS.txt), [JavaFX license](../legal/client/javafx/LICENSE), accompanying exceptions, third-party notices, runtime legal tree and matching sources. |
| Both processes | FasterXML and contributors, Jackson 2.21.8 with annotations 2.21, Apache 2.0. Embedded parser and number conversion code has additional MIT and Boost notices. | Preserve all original JARs with their META-INF files. |
| Client and server | Protocol Buffers Java 4.35.0, Google Inc., BSD-3-Clause | Preserve [original notice](../legal/shared/Protobuf-LICENSE.txt) and unchanged archives. |
| Docking | NeitzelLib fx 1.0.13, Konrad Neitzel, and SLF4J API 2.0.18, QOS.ch. Both MIT. | Keep the [NeitzelLib notice](../legal/client/NeitzelLib-MIT.txt) and the SLF4J notice in the unchanged archive. |
| Server | Quarkus 3.40.2.1, Qute Core 3.40.2.1 (Apache 2.0), Netty, Vert.x, SmallRye, Jakarta, MicroProfile, JBoss and contributors. See the [server catalogue](../legal/server/credits.tsv) for versions and declared terms, including alternative licenses. | [Acknowledgements](../legal/server/ACKNOWLEDGEMENTS.txt), [changes](../legal/server/changes.txt), [Netty notices](../legal/server/netty/NOTICE.txt), [source access](../legal/server/SOURCES.txt), [CRaC](../legal/server/crac.txt), all original notices and required source access. |
| Connection pool | HikariCP 7.1.0, Brett Wooldridge, [Apache 2.0](../legal/shared/Apache-2.0.txt). | Retain the original JAR, source notices and license. Verify the source archive against [its SHA-256 digest](../legal/server/SOURCES.txt). |
| Database | H2 Group 2.5.252, [MPL 2.0](../legal/server/MPL-2.0.txt). PostgreSQL JDBC 42.7.14 and embedded OnGres code, BSD-2-Clause. | Keep driver notices, [corresponding sources](../legal/server/SOURCES.txt) and source access. PostgreSQL itself runs externally. |
| Build and tests | Maven plugins, Quarkus augmentation and JUnit Jupiter 6.1.3. JUnit uses EPL 2.0. Build dependencies may carry different file-level licenses. | Exclude tool caches, tests and reports from binary deliveries. Review generated content separately. Lombok 1.18.48 from The Project Lombok Authors is a compile-time tool. Retain the original JAR with its LICENSE including MIT and embedded component notices in the build cache. Exclude it from both runtime packages. |

In each catalogue, the last column identifies the reviewed archive by SHA-256. A vertical bar separates declarations from the POM. Check file headers and actual alternatives before choosing terms. JavaFX entries identify the inputs to the linked runtime. Other entries identify unchanged library JARs. The client contains notices in `Contents/app/legal/` and `Contents/runtime/Contents/Home/legal/`. The server JAR under `quarkus-app/app/` carries the supplements in `META-INF/jadventure/`.

The desktop editor also contains the project's own `world` module. The package check compares it byte for byte with the server module. Review the rights to each imported world separately before sharing it.

The server uses 105 external JARs. HTTP compression is disabled and Brotli4j is excluded. Review the native codec before enabling it. Include the original sources in `sources/libraries/` and the mapping in `sources/libraries.tsv`. Use the [EPL 2.0 option](../legal/server/EPL-2.0-and-alternative.txt) for the applicable Jakarta and Parsson portions and the [32 listed Vert.x files](../legal/server/vertx-epl.tsv). Use Apache 2.0 for Vert.x where expressly offered. Keep all original notices.

For the current library supplement, compare all 105 server entries and all 10 desktop entries. Excluding four linked JavaFX inputs, five desktop archives are also on the server. Include the 106 distinct source sets with matching hashes, including NeitzelLib fx at tag v1.0.13. Also include the four OnGres archives listed with hashes in [server sources](../legal/server/SOURCES.txt). The driver source alone omits these classes. Verify 110 library source archives in total, comprising 106 primary archives and four supplements. Check the runtime, native JavaFX inputs and complete project sources separately. A verified source list does not authorise delivery.

## Every change

1. Before use, list new and changed inputs, including indirect libraries, generated code, native binaries, icons, fonts, models, textures, audio, maps, datasets, translations, documentation and services. Distinguish references, private inputs, caching, network calls, export and redistribution.
2. Record source, author or rights holder, revision, date, exact terms, changes, intended recipients, evidence and obligations. Check compatibility, required notices, sources and build scripts, trademarks, database rights, privacy and provider terms separately. Public access or AI assistance alone cannot establish permission. Exclude unresolved uses and track a decision.
3. Rebuild in isolation. Compare resolved files including plugins and classifiers with upstream originals. Inspect the final diff and untracked files. Update both guides, the affected catalogues, original notices and any applicable website credits. For an original-only change record what was checked. Renew the [input checksums](../legal/inputs.sha256) only after inspecting each difference. Each line contains a SHA-256 digest, two spaces and a relative path.
4. Run these checks from the project root using Python 3.11 or later and Git. Build the [packages](DEVELOPMENT.md#build) first. Use a trusted checkout. Install hooks once per clone and again after hook changes.

```sh
python3 scripts/check-rights.py install
python3 scripts/check-rights.py doctor
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
python3 scripts/test-rights.py
scripts/check-no-brew
```

The [checker](../scripts/check-rights.py) expects the reviewed macOS arm64 layout. A new platform needs its own review. The package check compares archives, transformations and notices. The [macOS check](../scripts/check-macos.py) compares the packaged module notices, launcher, icon, native sections and JavaFX libraries with the selected inputs. The [isolated test](../scripts/check-no-brew) needs a GUI and the macOS development tools. It moves a copy, starts both players with a test save and blocks reads under both Homebrew prefixes. Expect two OK messages. Supply a separate app path and server directory as arguments to test a received copy. Do not copy checksums from a new build to silence a mismatch.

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

**Metal on macOS.** OpenJFX 27.0.1.1 supplies `jfxshaders.metallib` in the platform-specific `javafx-graphics` JAR. JavaFX can still use Metal. Building, running and packaging JAdventure and checking the package require no shader rebuild or Metal compiler.

Check the JAR against the [client catalogue](../legal/client/credits.tsv) and run `python3 scripts/check-rights.py packages` from the project root after building. The macOS check compares the embedded library byte for byte with the JAR entry. Stop on any mismatch. Review the origin, version, digests, corresponding sources, licences and notices again when changing the graphics dependency or platform. Verify the source access and permissions for each actual delivery.

---

[Guide index](README.md) · [![UK](images/uk.png) English](RIGHTS.md) · [![DE](images/de.png) Deutsch](RIGHTS_de.md)
