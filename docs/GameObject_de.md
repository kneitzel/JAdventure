[English](GameObject.md) · [Deutsch](GameObject_de.md)

# GameObject · Persistenz, Status und Validierung

[Dokumentation](README_de.md) · [Objektverwaltung](ObjectManagement_de.md)

Diese Seite beschreibt den
Persistenz- und Lebenszyklusvertrag. Die Anforderungen stehen in der [Spezifikation](SPECIFICATION_de.md#v2-servergrundlage).

Das [JavaDoc von GameObject](../server/src/main/java/de/jadventure/business/world/GameObject.java)
beschreibt für Unterklassen die Verträge bei Konstruktion,
Attributerfassung und Validierung. Das
[JavaDoc von Persistence](../server/src/main/java/de/jadventure/application/world/Persistence.java)
erklärt, wie sich Objekte wiederherstellen und kopieren lassen.

## Persistenter Zustand

Ein Spielobjekt stellt den Zustand, der einen Neustart überdauert, als
`AttributeMap` bereit. Ein Snapshot enthält unter `class` den binären
Java-Namen des konkreten Typs. Die übrigen Schlüssel bezeichnen Werte,
eingebettete Objekte, geordnete Sammlungen oder Adressen separat
gespeicherter Objekte. Für JSON und JDBC gilt derselbe Attributvertrag.
Eine `Instance` speichert beispielsweise die Map-Adresse und den eigenen
Zustand. Ihre NPCs sind eingebettet. Beim Laden wird die aktuell
bereitgestellte Map-Definition über die Adresse aufgelöst.

Flüchtiger Zustand wird bei jeder Konstruktion frisch initialisiert.
Dazu kann ein Zähler für einen laufenden Bosskampf gehören. Das ist bei
jedem Feld nach seiner fachlichen Bedeutung zu entscheiden. Ein
Wiederkehrtermin oder die bereits reservierte Identität des Nachfolgers
eines NPC gehören beispielsweise zum Snapshot. Abgeleiteter Zustand
entsteht beim Laden aus den zugehörigen Werten. So baut `Area` den
Belegungsindex aus den wiederhergestellten NPCs auf.

[AttributeMap](../server/src/main/java/de/jadventure/model/world/AttributeMap.java) ·
[Attributes](../server/src/main/java/de/jadventure/model/world/Attributes.java) ·
[Area](../server/src/main/java/de/jadventure/business/world/area/Area.java) ·
[NpcRespawnWait](../server/src/main/java/de/jadventure/business/world/area/NpcRespawnWait.java)

## Annotationen und Build

Der
Annotation Processor prüft sie beim Kompilieren über alle direkt und
indirekt von `GameObject` erbenden Klassen. Jede Instanzvariable wird
ausgewiesen. Konstanten, statische Felder und synthetische Compilerfelder
liegen außerhalb des Instanzzustands.

| Annotation | Ort und Bedeutung |
| --- | --- |
| `@StoredAttribute("schlüssel")` | Feld oder lesende Methode. Deklariert einen stabilen Speicherschlüssel und dessen Darstellung. Der Typ legt die skalare oder eingebettete Darstellung fest. Typisierte Referenzen und fachliche Projektionen verwenden einen expliziten Adapter. |
| `@RuntimeOnly` | Feld. Der Zustand ist flüchtig und wird frisch initialisiert. Dazu gehören der Lebenszyklusstatus und beispielsweise ein Kontaktzähler für einen laufenden Kampf. |
| `@Derived` | Feld. Der Wert entsteht bei Konstruktion oder Wiederherstellung aus anderem Zustand, etwa ein Belegungsindex aus den geladenen NPCs. Der Snapshot enthält die Eingaben, aus denen sich der Wert ableiten lässt. |
| `@ManualAttributes({"schlüssel", …})` | Feld oder Zustandsträger mit expliziter Abbildung. Ein typisierter Lese- und Schreibadapter übernimmt die genannten Schlüssel, etwa bei der atomaren Momentaufnahme von `Player`. |
| `@RestoreConstructor` | Expliziter Konstruktor. Wählt den Konstruktor, wenn der Ladeweg aus mehreren Signaturen ausgewählt werden muss. `derivedKeys` weist geerbte Werte aus, die der Konstruktor aus seiner eigenen Invariante ableitet. Bei generierten Lombok-Konstruktoren wird die Signatur in der Typkonfiguration eindeutig angegeben. |
| `@FromAttribute("schlüssel")` | Konstruktorparameter. Bindet ihn an einen benannten Schlüssel, wenn seine Zuordnung durch die Felddeklaration allein nicht eindeutig ist. Ein Adapter kann mehrere gespeicherte Werte zu einem Argument zusammenführen. |
| `@RestoreSetter("schlüssel")` | Methode mit einem typisierten Parameter. Erlaubt einen gezielten Schreibzugriff auf mutablen Zustand nach dem Aufruf des Konstruktors. |
| `@RestoreDefault("wert")` | Konstruktorparameter oder gespeichertes Attribut. Deklariert einen konstanten Wert. Die Attributkonvertierung liefert den Zieltyp. Die Deklaration eines optionalen Schlüssels kann den kanonischen Standard beim Schreiben auslassen und ausdrücklich ein `null` aus einem Altformat wie einen fehlenden Schlüssel behandeln. |
| `@RestoreDefaultProvider(Provider.class)` | Konstruktorparameter oder gespeichertes Attribut. Benennt einen statisch typisierten Lieferanten, etwa einen `Supplier<UUID>` mit `UUID::randomUUID`. Der Generator prüft den Rückgabetyp und erzeugt einen direkten Aufruf. |

Ein Feld erhält eine eindeutige Einstufung. Ein Feld, dessen Wert über
eine gespeicherte Zugriffsmethode gelesen wird, zählt zum zugehörigen
Attribut. Ein per `@ManualAttributes` erfasster Zustandsträger kann
mehrere Schlüssel ausweisen. Jeder Schlüssel hat einen Schreiber und
genau einen Ladeweg. Der Build weist fehlende Einstufungen, Konflikte
in der Vererbung, unbekannte Schlüssel in Zuordnungen, mehrdeutige
Konstruktoren und unpassende Typen zurück. `class` ist für die
Typkennung reserviert. Besondere Snapshot-Schlüssel wie
`snapshotVersion` behalten ihren bestehenden Vertrag.

Pro Typ erzeugt der Prozessor typisierten Java-Code für die deklarierten Attribute und die Ladefunktion. `GameObject.attributes()` ruft den generierten Schreiber über die Registrierung auf. Explizite Projektionen laufen im selben Snapshot. `javac` kompiliert diese Funktionen mit dem
Server. Die ebenfalls erzeugte Registrierung ordnet den gespeicherten
Klassennamen seiner Ladefunktion zu. Sie umfasst auch eingebettete
konkrete Typen wie `Inventory`, die `AttributeObject` direkt
implementieren. Für externe oder zusätzliche Untertypen kann der
jeweilige Build passende Einträge beisteuern. `Persistence` verwendet dieselbe Registrierung zum Schreiben inklusive eingebetteter Objekte. Für einen direkten Snapshot mit Erweiterungen kann der Aufrufer `AttributeRegistry.capture` verwenden. Ein fehlender Eintrag
führt zu einem Ladefehler mit dem Klassennamen. Feldzugriffe,
Konvertierungen und Konstruktoraufrufe laufen zur Laufzeit ohne
Reflection und ohne dynamische Bytecode-Erzeugung.

### Konstruktoren für alle Spielobjekte

Der Umstellungsschritt erfasst die Basisklasse und alle direkten und
indirekten Unterklassen einschließlich der in anderen Klassen
deklarierten Spielobjekte. Ziel ist `@RequiredArgsConstructor` für die
Pflichtargumente und bei Bedarf zusätzlich `@AllArgsConstructor`, wenn
auch nicht finale Felder über den Konstruktor gesetzt werden sollen.
Der Ladegenerator benötigt eine eindeutige Signatur und ruft sie direkt
auf. Ein Konstruktor mit derselben Signatur wird nur einmal deklariert.

Die Lombok-Annotationen allein können geerbte Pflichtargumente des
aktuellen `GameObject` nicht an dessen Konstruktor übergeben. Die
generierten Konstruktoren rufen implizit `super()` auf. Wo geerbte
Pflichtwerte, Normalisierung oder fachliche Invarianten einen
expliziten Konstruktor erfordern, verwendet die Fabrik dessen
entsprechende Required-Args- oder All-Args-Signatur. Diese Fälle
bleiben in der Umstellung sichtbar. Die im Konstruktor abgesicherte
Gültigkeit von Name und Stapelgröße gehört auch zum neuen Ladeweg.
Eine generierte Begleitklasse im selben Paket kann paketinterne
Konstruktoren und lesende Methoden verwenden. Muss ein Konstruktor
privat bleiben, kann eine gezielte paketinterne Methode in der
Spielobjektklasse ihn für die Ladefunktion direkt aufrufen.

Ein `final`-Feld erhält seinen Wert im deklarierenden Konstruktor oder
bei seiner Initialisierung. Jeder benötigte Konstruktorparameter wird
vorher aus einem Attribut, einem typisierten Adapter oder einem
deklarierten Default berechnet. Setter sind für abschließend
ergänzbaren mutablen Zustand vorgesehen. Sie dürfen beim Laden keine
Spielereignisse, externen Schreibvorgänge oder Sichtbarkeit auslösen.
Werte mit gemeinsamer Invariante werden zusammen an den Konstruktor
oder an eine gemeinsame Methode übergeben. Ein vorhandener Builder
kann für die gewöhnliche Objekterzeugung weiter genutzt werden.

## Speichern

1. Der Besitzer des Objekts bestimmt den fachlich bestätigten Zustand.
   Für zusammengehörige veränderliche Werte gilt die vorhandene
   Konsistenzgrenze. Ein Bereich erfasst seine Werte unter seinem Monitor.
   `Player` übernimmt zusammengehörigen Aktivitäts- oder Besitzstand aus
   der jeweiligen konsistenten Zustandsrepräsentation.
2. Der Schreiber übernimmt die geerbten und eigenen deklarierten
   Attribute mit ihren bestehenden Schlüsseln und Darstellungen.
   Eingebettete Objekte schreiben ihre eigenen Attribut-Maps. Externe
   Referenzen werden als Adressen geschrieben. Optional ausgelassene
   Defaults folgen der jeweiligen Attributdeklaration.
3. `GameObject.attributes()` liefert den abgelösten Snapshot mit der
   konkreten Typkennung. `Persistence` bestimmt für einen
   eigenständigen Snapshot die Speicheradresse über `PersistenceId`.
   Für Buchungen schreibt `Store` die zusammengehörigen Snapshots
   weiterhin atomar und beachtet die bestehende Versionsprüfung.

## Laden und Kopieren

1. `Persistence` liest den Snapshot an seiner Speicheradresse und
   wählt über `class` und die Registrierung die passende Ladefunktion.
   Der erwartete Typ muss mit dem gespeicherten Typ vereinbar sein.
2. Die Ladefunktion liest und konvertiert alle benötigten Attribute.
   Eingebettete Objekte folgen demselben Ladeweg mit dem vorhandenen
   `Attributes.Resolver`. Adressen separat gespeicherter Objekte werden
   im jeweiligen Ladekontext aufgelöst. Die Ladefunktion berechnet alle
   Defaults für den Konstruktor. Ein fehlender Pflichtwert oder ein
   vorhandener ungültiger Wert führt zu einem Ladefehler.
3. Sie ruft den ausgewählten Konstruktor direkt auf. Anschließend wendet
   sie freigegebene Setter an und baut den deklarierten abgeleiteten
   Zustand auf. Bis zu diesem Punkt bleibt das Objekt privat.
4. `validate()` prüft das vollständige Objekt. `Persistence` prüft
   gegebenenfalls die Bindung an die Speicheradresse. Erst bei
   erfolgreichem Abschluss darf `ObjectManagement` die neue Instanz
   veröffentlichen. Bei einer fehlgeschlagenen Wiederherstellung enthält
   der Ladefehler die Adresse und, soweit verfügbar, den Attributpfad
   oder die fachlichen Gründe. Bereits veröffentlichte Objekte bleiben
   bei einem fehlgeschlagenen Ladevorgang gültig.
5. `Persistence.copy` nutzt dieselbe Registrierung und denselben
   Attributvertrag. Die Kopie und ihre eingebetteten Objekte sind neue
   Java-Instanzen. Die Wurzel braucht weder eine eigene Speicheradresse
   noch einen Eintrag in der Objektverwaltung. Referenzierte Definitionen
   werden wie bisher über den passenden Resolver gebunden.

Vorhandene Snapshots behalten ihre Bedeutung. Fehlt bei `GameObject`
beispielsweise `stackSize`, entspricht das heute dem Einzelobjekt mit
`""`. `"1/1"` wäre eine Änderung dieses Vertrages. Ein ausdrücklich
zugelassenes `null` aus einem Altformat bleibt nach der für diesen
Schlüssel dokumentierten Regel lesbar. Eine dauerhaft gespeicherte ID
wird jedes Mal aus dem Snapshot gelesen. Fehlt sie in einem Altformat,
benötigt der Typ eine definierte Migration mit dauerhafter Identität.
Eine zufällige Laufzeit-ID kann bei jeder Konstruktion neu entstehen.

Dieser eingebettete Snapshot einer ausstehenden NPC-Wiederkehr
zeigt den Unterschied. Der vorgesehene Konstruktor erhält die
Platzierung, den Zeitpunkt und die UUID aus dem Snapshot. Beim
erstmaligen Reservieren darf eine neue UUID entstehen. Jedes
Wiederherstellen derselben Reservierung verwendet exakt die gespeicherte.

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

## Status des Objekts

Der Status beschreibt den Lebenszyklus der konkreten Java-Instanz.
Er bleibt flüchtig. Dauerhafte Löschung oder Beendigung wird über
die dazugehörige Speicheroperation oder den Endmarker des Durchlaufs
bestätigt. Beim erneuten Laden beginnt jede neu konstruierte Instanz
bei `CREATED`. Die fachliche Zulässigkeit des Ladens bleibt abhängig
von den dauerhaften Daten.

| Status | Eintritt und Bedeutung |
| --- | --- |
| `CREATED` | Der Konstruktor war erfolgreich. Ergänzung und Erstvalidierung können noch ausstehen. Das Objekt ist der Verwaltung noch nicht zur aktiven Verwendung übergeben. |
| `VALIDATED` | Der vollständig aufgebaute Zustand ist fachlich gültig. Der zuständige Dienst kann die Instanz veröffentlichen. Gültigkeitserhaltende Fachmethoden können sie weiter verändern. Ein Bearbeitungsvorgang mit vorübergehend ungeprüftem Zustand arbeitet mit einem privaten Kandidaten. |
| `INVALID` | Die fachliche Prüfung des Kandidaten ist fehlgeschlagen. Die Gründe werden zurückgegeben. Ein explizit korrigierter, privater Kandidat kann erneut validiert werden. |
| `DELETION_PENDING` | Der zuständige Dienst hat das Objekt für neue Aktionen gesperrt und die dauerhafte Löschung oder Beendigung läuft. Der Status darf aus einer alten Java-Referenz beobachtet werden. |
| `DELETED` | Die Beendigung oder Löschung ist dauerhaft bestätigt. Dieser Zustand der Instanz ist endgültig. Nach Abschluss laufender Rückkehrvorgänge wird das zugehörige Handle geleert. Eine spätere Validierung kann die Instanz nicht wieder freigeben. |

`validate()` führt nur aus `CREATED`, `INVALID` oder `VALIDATED`
eine fachliche Prüfung durch. Für den Übergang in die Löschung ist der
zuständige Dienst verantwortlich. Bei einem eindeutig unbestätigten
Löschversuch kann er den vorherigen Status unter derselben
Konsistenzgrenze wiederherstellen. Bei einem mehrdeutigen Ergebnis
bleiben weitere Aktionen gesperrt, bis der dauerhafte Zustand geklärt
ist. Statuswechsel und die Prüfung auf zugelassene Aktionen werden
mit der bestehenden Synchronisierung des Besitzers koordiniert.
Das Entladen einer weiterhin existierenden Instanz leert ihr Handle
und erlaubt später das Laden eines neuen Objekts.
[Objektverwaltung](ObjectManagement_de.md#entladen-und-beenden)

## Validierung

Der Konstruktor prüft unmittelbar geltende Invarianten. Dazu gehören
etwa ein nicht leerer Name, eine gültige Stapelgröße oder eine erforderliche
ID. Solche Fehler brechen die Konstruktion ab.

Eine zentrale `final`-Methode `validate()` führt nach vollständiger
Wiederherstellung die fachlichen Prüfungen aus und setzt den Status.
Sie liefert ein `ValidationResult` mit `isValid()` und einer Liste
von Gründen. Jeder Grund kann einen stabilen Fehlercode, einen
Attributpfad und Details tragen. Die Prüfung umfasst etwa, ob ein
gespeichertes Tor in der aktuellen Map existiert. Für ungültige oder
beendete Kandidaten wird der Vorgang abgewiesen. Ein Ergebnis enthält
keine Änderung am dauerhaft gespeicherten Zustand.

Die Fachprüfung einer Basisklasse beschreibt Regeln, die für alle
Untertypen gelten. Unterklassen können weitere Gründe melden. Wenn
zwei Typen unterschiedliche Regeln für dasselbe Feld brauchen,
gehört nur die gemeinsame Regel in die Basisklasse. Typabhängige
Anforderungen werden ausdrücklich als solche modelliert. Dadurch
bleiben Gründe nachvollziehbar und die Veröffentlichung einheitlich.

## Abnahme

- Ein gemeinsamer parametrisierter Test gleicht alle konkreten Typen aus
  der kompilierten Hierarchie mit typisierten Testfällen ab. Jeder
  Testfall erzeugt fachlich gültige Nicht-Standardwerte, prüft erwartete
  Schlüssel und Werte im geschriebenen Snapshot und prüft den geladenen
  Zustand unabhängig vom Schreiber. Geerbte Attribute werden an den
  konkreten Typen mitgeprüft.
- Die Testfälle üben gesetzte optionale Werte, ausgelassene Defaults,
  vorhandene ungültige Werte und flüchtigen Zustand aus. Der Fall für
  einen flüchtigen Kampfwert setzt ihn vor dem Speichern auf einen
  erkennbaren Wert und prüft den frischen Startwert nach dem Laden.
  Eingebettete Objekte werden über ihren Besitzer oder über die
  Kopierfunktion geprüft.
- Die Lebenszyklusprüfung verifiziert, dass ein ungültiges Objekt
  Gründe liefert und unveröffentlicht bleibt, der bestätigte
  Endzustand einer alten Java-Referenz sichtbar bleibt und erneutes
  Validieren eine beendete Instanz gesperrt hält.

Die bestehenden Prüfverfahren P215 bis P218 decken die bisherigen
Speicher-, Kopier-, Builder- und Verwaltungsabläufe ab.
[Abnahme](ACCEPTANCE_de.md#p215-spieler-json-rundlauf-prüfen)

---

[English](GameObject.md) · [Deutsch](GameObject_de.md)
