# JAdventure V2 developer documentation

| Module | Responsibility | Reference |
| --- | --- | --- |
| [Protocol](protocol/index.html) | The account schema and types shared by the client and server. | [Java API](protocol/apidocs/index.html) |
| [Persistence processor](persistence-processor/index.html) | Attribute annotations, compile-time validation and generation of snapshot codecs. | [Java API](persistence-processor/apidocs/index.html) |
| [Server](server/index.html) | The authoritative world, game rules, storage and account endpoints. | [Java API](server/apidocs/index.html) · [Test JavaDoc](server/testapidocs/index.html) |
| [Desktop client](client/index.html) | Account connection, desktop views, input and rendering. | [Java API](client/apidocs/index.html) · [Test JavaDoc](client/testapidocs/index.html) |

Use the module pages for Maven coordinates and dependency scope. Start
with the protocol for network messages, the server for game rules and
the client for presentation. The development and operations handbooks
live under `docs/` in the source checkout.

Site theme assets retain their [original license](notices/FLUIDO-LICENSE.txt)
and [notices](notices/FLUIDO-NOTICE.txt).
