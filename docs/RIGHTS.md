[English](RIGHTS.md) · [Deutsch](RIGHTS_de.md) · [Guide index](README.md)

# Rights and notices

| Input | Origin and handling |
| --- | --- |
| Application and schema | JAdventure, MIT. The original licence is retained. [MIT](../legal/shared/JAdventure-MIT.txt) |
| Maven Wrapper | Apache Software Foundation, Wrapper 3.2.0 and Maven 3.9.11. Original notices and the documented local Temurin selection are retained. [NOTICE](../legal/wrapper/NOTICE.txt) · [Apache 2.0](../legal/shared/Apache-2.0.txt) |
| Protobuf | Google and contributors. Protobuf and protoc 4.35.0 use BSD-3-Clause, and the Ascopes Protobuf Maven Plugin 5.1.11 uses Apache 2.0. The compiler and plugin stay in the build toolchain. [Protobuf](../legal/shared/Protobuf-LICENSE.txt) |
| Server runtime | Quarkus 3.40.2.1, Jackson 2.21.8 and catalogued transitive components. Original archives retain notices and terms. Review access to required sources separately for each delivery. [Inventar](../legal/server/credits.tsv) · [Sources](../legal/server/SOURCES.txt) |
| Desktop preview | MIT V1 client source and original procedural geometry. The local macOS arm64 runtime uses jMonkeyEngine 3.10.0-stable, LWJGL 3.4.3 and SDL 3.4.14. The preview has its own catalogue, provenance and notices. [Catalogue](../legal/client/credits.tsv) · [Notices](../legal/client/NOTICE.txt) |
| Offline world folder | The synthetic fixture uses original V2 definition and media files. A manifest records the supplied origin, licence and offline scope. SHA-256 binds the recorded evidence to the exact media bytes. Reuse and delivery require separate review of the actual rights. [Example manifest](../server/src/test/resources/world-folder/World.json) |
| Offline graphical editor | Original V2 source and the synthetic Lantern Yard definition. The JDK supplies the desktop toolkit. The palette uses the already reviewed stock client artwork keys. [Example manifest](../server/src/test/resources/graphical-world/World.json) |
| Graphical definition, class and phase comparison | Original V2 source and a synthetic inheritance fixture reuse the JDK, checked starter gear and the already reviewed original artwork in the client package. No assets or dependencies were added. [Editor fixture](../server/src/test/resources/editor-world/World.json) |
| Local Find Meadow | Original V2 figures, shield geometry, checks, and map entry. The existing V1-derived SDL and camera route remains in use. WebSockets use the JDK on the client and existing Vert.x on the server. |
| Personal sight | Original V2 source for sight, terrain memory, coloured ground markers and synthetic chunk checks. Reuses the existing generated contract and reviewed jME and server packages. |
| Carrying and storage | Original V2 rules, typed wire extension, tests and a synthetic bag and contact used by the package probe. Existing generated Java and reviewed runtime libraries are reused. |
| Trade | Original V2 source for wallets, stock and atomic swaps. The synthetic merchant fixture and test prices contain no transferred V1 stock or media. |
| Gathering and serial forge | Original V2 source, an authored raw-iron contact and synthetic workshop test inputs. Reuses the existing generated contract and reviewed runtime libraries. [Example](../server/src/main/resources/gathering-sites/erzader.json) |
| Private runs | Original V2 rules, synthetic characters, definitions and protocol extension. V1 is a functional reference. Existing reviewed product archives and notices are reused. |
| Native account desktop | Original V2 UI, articulated geometry and checks. The host JDK rasterizes its logical font in memory. The package uses the same reviewed engine, SDL and generated-protocol dependencies. [Notices](../legal/client/NOTICE.txt) |
| Equipment models | Original V2 procedural shapes, class details and material colours, approved appearance keys and three original unplaced item templates. The renderer uses the existing jME unshaded material. The package check uses synthetic map placements. [Model sources](../client/src/main/java/de/jadventure/client/view/EquipmentModel.java) |
| Confirmed actor phases | Original V2 phase projection, procedural geometry and synthetic checks. Reuses the existing generated Protobuf contract and the catalogued jMonkeyEngine desktop runtime. |
| Personal quests | Original V2 definitions, rules, dialogue text and synthetic package probe. The generated protocol and reviewed archives are reused. V1 was used as a functional reference. |
| Offline world editor and play probe | Original V2 source and synthetic definitions under the project license. The preview uses the existing server package and ordinary account connection. V1 served as a functional reference. [Example](../server/src/test/resources/editor-world/World.json) |
| Database profiles | Original H2 2.5.252, Agroal 3.2.1 and pgJDBC 42.7.15 archives. Docker Compose retrieves the optional PostgreSQL image separately. [Sources and notices](../legal/server/database/SOURCES.txt) |
| Reference worlds | Original V2 maps, character and item templates, dialogue, merchant and forge definitions, and probe sources. V1 served as the functional reference. The packages use the existing reviewed components. |
| Cluster operation | Original V2 assignment, booked transfer and isolated PostgreSQL probe sources. Reuses the already catalogued SQL components. |
| Wizard tools and world publication | Original V2 tools, account probe and synthetic format-1 authoring fixtures. Existing runtime libraries are reused. The selected operator input requires a rights decision before any distribution. [Fixture](../server/src/test/resources/legacy-world-49/World.json) |
| Equipment upgrades and comparison | Original V2 rules, synthetic valuation profiles, workshop items, accounts and receipts reuse the existing runtime dependencies and generated account protocol. |
| Build and tests | Lombok 1.18.48 (MIT with embedded notices) and JUnit Jupiter 6.1.3 (EPL 2.0) remain outside the application runtimes. The Apache Maven Dependency Plugin 3.11.0 (Apache 2.0) assembles the client archives at build time. Its original license and notice remain in the plugin archive. |
| Documentation site | The Apache Maven Site, Javadoc, Project Info Reports and AntRun plugins are local Apache 2.0 build tools. Their original notices stay with the plugin archives. The site uses the Maven Fluido skin and the project JDK's Javadoc generator. The HTML stays in the local build output. |
| Attribute generation | Original build-only processor using javac. Test snapshots come from original synthetic test worlds. Server packages omit the processor. |
| Original V1 models | Original V1 GLBs, mappings, scenery shapes, courtyard images, grip and breath source from `38a026e29f50a65b88bcd2a4b268e963427af10c` under MIT. Blender was an upstream authoring tool. The V2 client package check compares each resource with its [checksum inventory](../legal/client/original-models.sha256). [MIT](../legal/shared/JAdventure-MIT.txt) · [Notices](../legal/client/NOTICE.txt) |
| Native transaction tools | Original V2 desktop and server code, generated account messages and synthetic account and world data. The tools and checks reuse the catalogued runtime components. |
| Weighted personal loot | Original V2 author data, Java code and synthetic checks with the existing server and client components. The locally generated account contract adds private loot preference and batch results. No media or external libraries were added. |

## Local review

Review the complete change including new files before use and delivery. Record the source, scope and rights finding. Local Git checks bind the manual finding to the reviewed tree. The checksums alone grant no approval.

```sh
python3 scripts/check-rights.py install
python3 scripts/check-rights.py doctor
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
python3 scripts/check-rights.py client
```

For a future delivery, review original notices, corresponding sources and the exact package files. The inventory requires a separate decision for project `JAdventure-v2`.

## Portable desktop images

The three images contain the original Eclipse Temurin 25.0.5.1+2 JRE with
its `runtime/legal` directory and `runtime/release`. The
[desktop notices](../legal/desktop/NOTICE.txt) and
[platform origins](../legal/desktop/sources.tsv) record the exact
Adoptium JREs, corresponding OpenJDK source archive and unchanged LWJGL
natives. The existing server, shared protocol and client notices accompany
the image. The separate `runtime-*.sha256` lists describe each original
JRE. `FILES.sha256` describes the exact unpacked image. This record
covers local and authorized private checks. A delivery decision must
review the exact image and fulfil its corresponding source terms.

---

[English](RIGHTS.md) · [Deutsch](RIGHTS_de.md) · [Guide index](README.md)
