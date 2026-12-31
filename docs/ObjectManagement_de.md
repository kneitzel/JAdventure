[English](ObjectManagement.md) · [Deutsch](ObjectManagement_de.md)

# ObjectManagement · Adressen und verwaltete Objekte

[Dokumentation](README_de.md) · [Spielobjekte](GameObject_de.md)

Die Objektverwaltung hält die aktiven Instanzen eines Servers und die
Adressen, über die sie erreichbar sind. Wer dauerhaft eine Adresse
halten will, verwendet `Id<T>`. Wer sich auf genau die aktuell
geladene Instanz bezieht, verwendet ihre `ManagedObjectReference<T>`.
Die Registrierung der Ladefunktionen, die Validierung und die
Löschzustände sind unter [Spielobjekte](GameObject_de.md)
beschrieben. Der geltende Vertrag steht in der
[Spezifikation](SPECIFICATION_de.md#v2-servergrundlage).

Das [JavaDoc von ObjectManagement](../server/src/main/java/de/jadventure/application/world/ObjectManagement.java)
erklärt, wann eine ID oder ein Handle passt und wie Aliasadressen,
Entladen und erneutes Laden zusammenspielen.

## Zuständigkeiten

| Typ | Zuständigkeit |
| --- | --- |
| `ObjectManagement` | Führt das Verzeichnis der aktiven Objekte eines Serverprozesses. Erstellt typisierte IDs, vermittelt deren Auflösung und leert die gemeinsamen Referenzen beim Entladen. Quarkus stellt die Verwaltung und ihre `Persistence` per Injection bereit. |
| `Id<T>` | Hält eine stabile Adresse, den erwarteten Typ und die zuständige Verwaltung. Löst sich bei Bedarf auf und merkt sich das zuletzt erhaltene Handle. |
| `ManagedObjectReference<T>` | Hält genau eine aktiv geladene Java-Instanz. `reference()` liefert sie als `Optional<T>`. Nach Entladen bleibt dieses Handle leer. |
| `PersistenceId` | Leitet die Adresse eines eigenständig speicherbaren Objekts aus Typ und Fachzustand ab. Legt für ausgewählte Typen fest, dass die Speicheradresse beim Laden exakt passen muss. |
| `Persistence` und `Store` | Lesen und schreiben Snapshots. Die Persistenz stellt aus dem Snapshot eine Instanz wieder her. Der Store liest und schreibt die Attribut-Maps an ihren Speicheradressen. |

[ObjectManagement](../server/src/main/java/de/jadventure/application/world/ObjectManagement.java) ·
[Id](../server/src/main/java/de/jadventure/application/world/Id.java) ·
[ManagedObjectReference](../server/src/main/java/de/jadventure/application/world/ManagedObjectReference.java) ·
[PersistenceId](../server/src/main/java/de/jadventure/application/world/PersistenceId.java)

## Id und PersistenceId

Im Servercode sieht eine verwaltete Adresse beispielsweise wie
`player:pangadil`, `map:ufer` oder `instance:<uuid>` aus. `Id`
prüft die Syntax und normalisiert die ebenfalls akzeptierte
Schreibweise mit Schrägstrich auf den Doppelpunkt. Gleichheit und
Hashcode beziehen sich auf die normalisierte Adresse. Der Typparameter
bestimmt die Typprüfung bei der Auflösung.

Die Adressregeln in `PersistenceId` arbeiten mit der
Speicherschreibweise, etwa `player/pangadil` oder `instance/<uuid>`.
Die erste passende Regel in Deklarationsreihenfolge greift auch für
Unterklassen. Beim Spieler wird beispielsweise der mit
`Locale.ROOT` kleingeschriebene Name verwendet. Eine Instanz
verwendet ihre dauerhaft gespeicherte Instanz-UUID. Für Regeln mit
exakter Bindung, darunter Instanzen und Maps, vergleicht die Persistenz
die gelesene Adresse mit der Adresse des wiederhergestellten Objekts.
Eine Abweichung führt zu einem Ladefehler.

Die Objektverwaltung wandelt die normalisierte Adresse für den Store
in die Speicherschreibweise um. `Persistence.save(object)` bestimmt
die Adresse über `PersistenceId`. Ein neuer eigenständiger
Verwaltungseintrag über `manage(object)` braucht dieselbe Adressregel.
Ein bereits vorhandener Snapshot eines Typs ohne passende Regel
kann beim Laden unter seiner bestehenden Ladeadresse geführt werden.

Eine gespeicherte Beziehung hält die Adresse als Wert fest. Nach
einem Neustart wird daraus bei Bedarf eine neue `Id<T>` erzeugt.
Die gespeicherte Adresse muss auf einen vorhandenen und dauerhaft
auflösbaren Snapshot zeigen. Ein Alias, den nur der aktuelle
Verzeichniseintrag kennt, genügt dafür nicht.

## Laden und Veröffentlichen

1. `management.id("player:pangadil", Player.class)` erstellt eine
   typisierte, zunächst unaufgelöste ID. Ein Aufruf von
   `id.reference()` sieht nur ihr zuletzt erhaltenes Handle.
   Beide Schritte kommen ohne Lesen aus dem Store aus.
2. Der erste Aufruf von `id.get()` bittet die Verwaltung um
   Auflösung. Falls die ID bereits ein gefülltes Handle besitzt,
   liefert sie dessen aktuelle Instanz. Die Verwaltung sucht sonst
   unter der Anfrageadresse und einer eventuell gemerkten
   Quelladresse nach dem gemeinsamen Eintrag.
3. Fehlt ein passender Verzeichniseintrag, lädt `Persistence` den
   Snapshot. Dabei wird der konkrete Typ wiederhergestellt und der
   erwartete Typ geprüft. Eingebettete Objekte werden mit dem
   Snapshot erzeugt. Eine verwaltete Map-Referenz wird über dieselbe
   Objektverwaltung aufgelöst. Beim Laden verwendet die Persistenz die generierte Ladefunktion und gibt nur fachlich
   validierte Instanzen zurück.
4. Die Verwaltung bestimmt aus dem Objekt seine eigene Adresse.
   Falls es bereits unter dieser Adresse aktiv ist, verwendet sie
   das bestehende Handle. Andernfalls erzeugt sie ein Handle für die
   gerade geladene Instanz. Eigene Adresse und Quelladresse verweisen
   dann auf denselben Eintrag. Parallel eintreffende Auflösungen
   teilen dadurch im selben Serverprozess das aktive Objekt.
5. Die ID merkt sich das Handle. `management.load(address, type)`
   führt die Auflösung sofort durch und liefert eine typisierte ID
   mit der eigenen Adresse des Objekts. Der Benutzer einer einfachen
   `Id<T>` kann dagegen weiterhin unter seiner Anfrageadresse
   auflösen.

Ein aktiver Bereich besitzt seine aktuelle unveränderliche
Map-Definition. Wird nur der Map-Eintrag entladen, kann die Verwaltung
bei einem späteren Aufruf dieselbe Definition aus einem noch aktiven
Bereich wiederverwenden. Eine aktualisierte Offline-Map wird mit dem
dafür vorgesehenen Serverneustart übernommen.

Ein fehlender oder fehlerhafter Snapshot führt zu `IOException`.
Bei einer unpassenden Typanforderung kann die Auflösung eine
`ClassCastException` auslösen. Der Fehlschlag veröffentlicht keinen
neuen Eintrag für das angefragte Objekt. Ein späterer Versuch kann
nach einer Korrektur neu auflösen. Der interne Ablauf
`loadOrCreate` verwendet eine Initialisierungsfunktion nur, wenn
der Store den Snapshot als fehlend meldet. Das initialisierte
Objekt muss zur angeforderten Adresse passen. Die Validierung ist
diesem Veröffentlichungsschritt erforderlich.

### Beispiel mit Quelladresse und eigener Adresse

Angenommen, `player/alt` enthält den Snapshot des Spielers Robin.
Die Spielerregel erlaubt eine solche abweichende Ladeadresse.
`management.load("player:alt", Player.class)` lädt den Snapshot
und liefert eine ID für `player:robin`. Beide Adressen teilen das
Handle der aktiven Instanz. Beim Entladen wird dieses Handle
geleert und beide Adressen werden entfernt.

Die ausgegebene ID für `player:robin` versucht beim nächsten
`get()` zuerst den Snapshot unter `player/robin`. Fehlt er, kann
sie über die gemerkte Quelle `player/alt` laden. Enthält diese
Quelle inzwischen einen anderen Spieler, schlägt dieser Rückfall
für die bereits auf Robin aufgelöste ID fehl. Für eine gespeicherte
Beziehung auf `player:robin` wird der Snapshot unter dieser
Adresse benötigt.
[Prüfung der Alias- und Ladefälle](../server/src/test/java/de/jadventure/application/world/ObjectManagementTest.java)

## ManagedObjectReference im Servercode

- **Eine spätere Aktion darf die aktuelle Instanz erneut auflösen.**
  Den fachlichen Verweis als `Id<T>` halten und am Anfang der
  Aktion `get()` aufrufen. Nach Entladen kann dadurch eine neue
  Instanz unter derselben Identität geladen werden.
- **Eine Aktion gilt genau für einen laufenden Aufenthalt.**
  Das beim Beginn erhaltene Handle oder den bestehenden
  `Visit` halten. Beim Zugriff `reference()` im zugehörigen
  synchronisierten Fachablauf prüfen. Ist die Referenz leer,
  endet dieser Vorgang. Ein neuer Aufenthalt benötigt eine
  neue Zulassung.
- **Eine Aktion greift kurzfristig auf das Objekt zu.**
  Die direkte Java-Referenz als lokale Variable innerhalb des
  geprüften Vorgangs halten. Eine langfristig gehaltene direkte
  Referenz kann nach Entladen weiterhin auf das alte Java-Objekt
  zeigen. Seine damalige Zulassung ist damit nicht mehr gesichert.

Das Handle ermöglicht die lose Kopplung durch explizites Leeren.
Es ist eine starke Referenz, solange es gefüllt ist. Ein Rückgabewert
von `reference()` gilt für den Zeitpunkt des Zugriffs. Für
Änderungen an einem Bereich bleiben der bestehende Besuch und
dessen Synchronisierung maßgeblich. Eine geleerte Referenz wird
nie mit einer neuen Instanz befüllt. Dabei ergibt sich
die aktuelle Zulassung aus dem Handle und dem Fachvorgang. Eine
entladene Instanz kann fachlich gültig bleiben und ihren Status
`VALIDATED` behalten. Im Cluster richtet sich die
Schreibberechtigung zusätzlich nach der bestätigten Bereichszuteilung.
[PlayerVisits](../server/src/main/java/de/jadventure/application/world/PlayerVisits.java)

## Entladen und Beenden

`management.unload(address)` findet den aktuellen Eintrag,
leert dessen gemeinsames Handle und entfernt alle zugehörigen
Adressen. Bei Bereichen wird der Vorgang außerdem mit dem
Bereichsmonitor koordiniert. Der Snapshot bleibt lesbar. Das
Entladen löst keine Speicherung aus. Änderungen, die erhalten
bleiben sollen, werden vorher durch den verantwortlichen Dienst
bestätigt.

Der verantwortliche Dienst sperrt eine Instanz,
deren Durchlauf abgelaufen ist, für neue Aktionen. Er bestätigt
den Endmarker des Durchlaufs dauerhaft. Während der Buchung sperrt
das Verzeichnis die Adresse gegen erneutes Laden. Nach der
Bestätigung setzt der Dienst an der geladenen
Instanz `DELETED`. Bestehende Referenzen erkennen den endgültigen
Status. Die Verwaltung leert das genaue Handle, sobald alle laufenden
Rückkehrvorgänge ihre Aufenthalte freigegeben haben. Ein noch vorhandener
Bereichssnapshot kann einen beendeten Durchlauf nicht wieder
öffnen. Dafür prüft der Zulassungsdienst den dauerhaften
Durchlaufzustand auch nach Neustart. Bei dauerhafter Löschung
einer Speicheradresse enthält der Store die entsprechende
Stilllegung.
[Zustände und Fehlerfälle](GameObject_de.md#status-des-objekts) ·
[RunService](../server/src/main/java/de/jadventure/application/world/RunService.java)

## Eingebettete Objekte und Kopien

Ein Gegenstand im Inventar gehört zum Speicher- und Lebenszyklus
seines Besitzers. `Player` wird separat verwaltet und gespeichert.
Sein geordnetes `Inventory` enthält ältere generische Gegenstände.
Identifizierte Stücke liegen im versionierten Besitzstand
`Possessions`, etwa im mitgeführten Inventar, in der Ausrüstung
oder in der Ablage. Beide Strukturen sind Bestandteile des
Spielersnapshots. Die dauerhaft gespeicherte UUID eines
`ItemPiece` bezeichnet das Stück im jeweiligen Besitzvorgang.
Sie begründet keinen eigenen Verzeichniseintrag oder eigenständigen Snapshot.
Bei einem Transfer bestätigen die beteiligten Besitzer die Änderung
mit ihren Snapshots, und die Stück-UUID bleibt erhalten.

Der Code greift auf solche Gegenstände über den aktuellen Zustand
des Besitzers oder eine Fachoperation mit Stück-UUID zu. Die
Verwaltung lädt diesen Zustand mit dem Besitzer. Für einen separat
gespeicherten Gegenstandstyp, etwa eine `ItemTemplate` unter
`item:kiesel`, kann die Verwaltung dagegen eine typisierte ID
auflösen. Eine Kopie über `Persistence.copy` bleibt ein privater
Arbeitsstand mit neu erzeugten eingebetteten Objekten. Für eine
Änderung am aktiven Objekt braucht es weiterhin die zuständige
Fachoperation und deren Bestätigung.
[Inventory](../server/src/main/java/de/jadventure/business/world/player/Inventory.java) ·
[Possessions](../server/src/main/java/de/jadventure/business/world/player/Possessions.java) ·
[ItemTemplate](../server/src/main/java/de/jadventure/business/world/item/ItemTemplate.java)

## Prüfung

P218 prüft verzögertes und gleichzeitiges Laden, gemeinsame Handles,
Alias, Entladen, Wiederladen und fehlerhafte Snapshots. P241 prüft
die Wiederaufnahme und das dauerhafte Ende privater Durchläufe. Die Lebenszyklusprüfung verifiziert, dass eine fehlgeschlagene
Validierung keinen Eintrag veröffentlicht und eine alte Java-Referenz
nach bestätigter Beendigung den endgültigen Status erkennt.
[P218](ACCEPTANCE_de.md#p218-verwaltete-objektreferenzen-prüfen) ·
[P241](ACCEPTANCE_de.md#p241-private-durchläufe-prüfen)

---

[English](ObjectManagement.md) · [Deutsch](ObjectManagement_de.md)
