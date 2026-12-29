[![UK](images/uk.png) English](README.md) · [![DE](images/de.png) Deutsch](README_de.md) · [Guide index](README.md)

# JAdventure · Reading paths

**Available today** · Play alone or together on the local meadow, collect items and change equipment. Account play includes sign-in, character management with 3D preview, movement, map, selection, equipment display and the hatchling. Manage stacks, bags and equipment in the inventory. Check personal attributes and effects, bind shortcuts and visit the trainer for sets. Offline editors, browser, server and independent probes have separate instructions. Server load and endurance runs are suspended. Foreground graphics measurements require separate approval.

[Try a private model](DEVELOPMENT.md#edit-a-colour-without-rebuilding) or [troubleshoot a rejected file](OPERATIONS.md).

| Task | Start here | Cross-check |
| --- | --- | --- |
| Develop JAdventure V2 | [Client](v2/client.md) · [Protocol](v2/protocol.md) · [Server](v2/server.md) | [P212 V2 server and contract](ACCEPTANCE.md#p212-check-the-v2-server-and-contract) |
| Try both starts | [Controls](USER_GUIDE.md#enter) | [P18 jME](ACCEPTANCE.md#p18-jme) |
| Look for a shield together | [Equip locally](USER_GUIDE.md#equip) | [P4 Competing pickup](ACCEPTANCE.md#p4-competing-pickup) |
| Continue a game | [Resume](USER_GUIDE.md#resume) | [Back up the save](OPERATIONS.md#save-and-recovery) |
| Try the two shields and mill road | [Fresh world](OPERATIONS.md#fresh-world) | [P8 Respawn](ACCEPTANCE.md#p8-respawn) · [P9 Mill road](ACCEPTANCE.md#p9-mill-road) |
| Sign in to the game | [Desktop account](USER_GUIDE.md#desktop-account) | [P19 Sessions](ACCEPTANCE.md#p19-sessions) |
| Play the first village quest | [First steps in the village](USER_GUIDE.md#first-steps-in-the-village) | [P115 Farmer conversations](ACCEPTANCE.md#p115-farmer-conversations) · [P125 The meadow adventure](ACCEPTANCE.md#p125-the-meadow-adventure) |
| Target · Choose a class | [Character and specializations](USER_GUIDE.md#character-and-specializations) | [P99 Choosing a class](ACCEPTANCE.md#p99-choosing-a-class) |
| Target · Edit and publish content | [Manage game content](USER_GUIDE.md#manage-game-content) | [P124 Atomic publication and restoration](ACCEPTANCE.md#p124-atomic-publication-and-restoration) |
| Review corrections and restore | [Reference game and checks](OPERATIONS.md#reference-game-and-checks) | [P127 Controlled shutdown and recovery](ACCEPTANCE.md#p127-controlled-shutdown-and-recovery) |
| Target · Repeat the role-playing load series | [Reference game and checks](DEVELOPMENT.md#reference-game-and-checks) | [P128 Role playing load tests](ACCEPTANCE.md#p128-role-playing-load-tests) |
| Target · Verify the complete installation | [Reference game and checks](ARCHITECTURE.md#reference-game-and-checks) | [P129 Complete local rehearsal](ACCEPTANCE.md#p129-complete-local-rehearsal) |
| Operate a private server | [Monitoring and restore](OPERATIONS.md#monitoring-and-restore) | [P61 Local operation](ACCEPTANCE.md#p61-local-operation) |
| Target · Compare load windows | [Operational tests](DEVELOPMENT.md#operational-tests) | [P59 Combined load](ACCEPTANCE.md#p59-combined-load) |
| Target · Edit an instance or create a terrain type | [Wizard mode](USER_GUIDE.md#wizard-mode) | [P56 Terrain palette](ACCEPTANCE.md#p56-terrain-palette) |
| Arrange tools | [Tools](USER_GUIDE.md#arrange-tools) | [P21 Docking](ACCEPTANCE.md#p21-docking) |
| Pick up, store or drop items | [Belongings](USER_GUIDE.md#belongings-and-equipment) | [P78 Ground and storage](ACCEPTANCE.md#p78-ground-and-storage) |
| Review former layouts | [Startup choice](USER_GUIDE.md#enter) | [P23 Layout](ACCEPTANCE.md#p23-layout) |
| Verify both account stores | [Database profiles](OPERATIONS.md#database-profiles) | [P20 H2 PostgreSQL](ACCEPTANCE.md#p20-h2-postgresql) |
| Create and return to a character | [Desktop account](USER_GUIDE.md#desktop-account) | [P28 World entry](ACCEPTANCE.md#p28-world-entry) |
| Cross to another level | [Group and travel](USER_GUIDE.md#group-and-travel) | [P83 Local travel](ACCEPTANCE.md#p83-local-travel) · [P135 Paid crossing](ACCEPTANCE.md#p135-paid-crossing) |
| Sign in on the web | [Browser account](USER_GUIDE.md#browser-account) | [P15 Browser](ACCEPTANCE.md#p15-browser) |
| Prepare database storage | [Database profiles](OPERATIONS.md#database-profiles) | [P12 Database](ACCEPTANCE.md#p12-database) |
| Review rights before delivery | [Third-party notices](RIGHTS.md) | [Inputs](../legal/inputs.sha256) |
| Test the shared game | [Checks P1–P11](ACCEPTANCE.md) | [Assertions and limits](VERIFICATION.md) |
| Build a map and place a barrier | [Edit the map](DEVELOPMENT.md#edit-the-map) | [Two levels](examples/muehlenweg.json) |
| Edit maps and levels visually | [World editor](USER_GUIDE.md#world-editor) | [Launch the editor](../Editor.command) |
| Play a private courtyard | [Group and travel](USER_GUIDE.md#group-and-travel) | [Combined courtyard check P162](ACCEPTANCE.md#p162-rehearse-the-combined-courtyard-scenario) |
| Open an authoring project and edit several files | [Standalone world editor](OPERATIONS.md#edit-local-world-projects) | [Offline acceptance](ACCEPTANCE.md#p198-check-the-offline-world-editor-and-existing-tools) |
| Edit a quest workflow and its local dialogue | [Check and edit quest workflows](OPERATIONS.md#check-and-edit-quest-workflows) | [P201](ACCEPTANCE.md#p201-check-the-quest-workflow-and-local-dialogue) |
| Inspect effective fields, follow uses and import a definition | [Definition editing](OPERATIONS.md#edit-local-world-projects) | [P199](ACCEPTANCE.md#p199-check-definitions-and-their-uses) |
| Edit and check world definitions | [World definition files](DEVELOPMENT.md#world-definition-files) | [Inheritance check P164](ACCEPTANCE.md#p164-check-inheritance-and-references) |
| Paint a reusable part | [Part editor](USER_GUIDE.md#part-editor) | [Two occurrences](ACCEPTANCE.md#p11-part-editor) |
| Separate intent from assumptions | [Decisions](ASSUMPTIONS.md) | [Terms in both languages](../GLOSSARY.md) |
| Understand the shared world | [Specification](SPECIFICATION.md) | [Architecture and wire protocol](ARCHITECTURE.md) |
| Play or reproduce a report | [Player guide](USER_GUIDE.md) | [Fresh world](OPERATIONS.md#fresh-world) |
| Install, check or recover a server | [Operations manual](OPERATIONS.md) | [Save format](ARCHITECTURE.md#save-format) |
| Change gameplay or graphics | [Developer guide](DEVELOPMENT.md) | [Animations](DEVELOPMENT.md#animations) · [Tests](DEVELOPMENT.md#checks) |

The protocol and storage contracts have their own reference because both the server operator and the client developer depend on them. Use the same rule IDs in both editions. The language switch leads to the same document. [Back to the project](../README.md).

---

[Guide index](README.md) · [![UK](images/uk.png) English](README.md) · [![DE](images/de.png) Deutsch](README_de.md)
