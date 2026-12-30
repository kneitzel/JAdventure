[English](ARCHITECTURE.md) · [Deutsch](ARCHITECTURE_de.md) · [Dokumentation](README_de.md)

# Architektur

## Module und Datenfluss

Das Modul [`protocol`](../protocol/pom.xml) enthält das Schema und erzeugt die
Java-Typen unter `de.jadventure.facade.game.client.protocol`. Der
[`server`](../server/pom.xml) und [`client`](../client/pom.xml) binden das kompilierte
Protokoll-JAR ein. Transportnachrichten gehören an die Schnittstelle der Anwendung.
Der Quarkus-HTTP-Listener meldet in der Standardkonfiguration für Spielanfragen 404.
Die ausdrücklich aktivierte lokale Fundwiese verbindet den Desktop-Client über
den generierten Vertrag mit einem Worker, der dieselbe gemeinsame Zone und
dieselben Aufenthalts- und Besitzdienste wie der übrige Server verwendet.
[JADV-224](SPECIFICATION_de.md#v2-servergrundlage)
[JADV-206](SPECIFICATION_de.md#v2-servergrundlage)

Die Desktop-Vorschau startet einen lokalen jMonkeyEngine-Prozess. Eine
generierte Protokollnachricht liefert Position und Weltgrenzen für die
Kamera. jME rendert die prozedurale Szene, während die SDL-Ereignisroute
die lokale Eingabe in Kameraaktionen übersetzt. Die Vorschau verwendet
weder eine laufende Sitzung noch Fachobjekte des Servers.
[JADV-218](SPECIFICATION_de.md#v2-servergrundlage)

Der Bootstrap verbindet den Speicher-Port mit dem JSON-Dateiadapter. Die Fachobjekte erstellen Attribut-Maps. Beim Laden wählt die ID die Datei und der Klassenname in der Map den Attributkonstruktor. Snapshots im konfigurierten Verzeichnis sind lokale, vertrauenswürdige Eingaben.
Beim Kopieren im Speicher kommt die Attribut-Map vom Ausgangsobjekt. Für die Kopie und ihre eingebetteten Objekte gilt dieselbe Konstruktorauflösung.
[JADV-209 und JADV-210](SPECIFICATION_de.md#v2-servergrundlage) · [Implementierung](DEVELOPMENT_de.md)

Quarkus verwendet Konstruktor-Injection für `WorldMaps`, die
[Objektverwaltung](../server/src/main/java/de/jadventure/application/world/ObjectManagement.java)
und `Persistence`. Jeder Dienst ist ein Singleton. Der Store-Producer
wählt den JSON-Adapter und übergibt das optionale Verzeichnis. Der
Listener startet unabhängig davon. Quarkus kann die Weltdienste beim
Bauen weglassen, wenn keine CDI-Komponente sie verwendet.

Die Objektverwaltung führt Verzeichnisänderungen und Wiederherstellungen nacheinander aus.
Erst nach erfolgreicher Wiederherstellung gibt sie die gemeinsame Referenz frei.
Beim Entladen leert sie die Referenz und entfernt dann ihre Verzeichnisadressen.
[JADV-212](SPECIFICATION_de.md#v2-servergrundlage)

Das Paket `model.world` enthält ausschließlich die generische
Attribut-Infrastruktur. Spielfunktionen aus V1 kommen in `business`-Klassen.
Jedes separat gespeicherte Fachobjekt erbt von `GameObject` und besitzt
eine vom Build registrierte Ladefunktion.
[Map](../server/src/main/java/de/jadventure/business/world/area/Map.java),
Zone und Instance nutzen denselben Speicherweg.
[WorldMaps](../server/src/main/java/de/jadventure/application/world/WorldMaps.java)
öffnet Bereiche über die Objektverwaltung. Der Konstruktor eines
gespeicherten Bereichs löst dessen Map-ID über `Attributes.reference` auf
und übernimmt anschließend den Torzustand. Map-Dateien werden offline
geändert. Nach dem Neustart verwendet der Server genau die aktuelle
Definition je ID.
[JADV-213](SPECIFICATION_de.md#v2-servergrundlage)

Eine [NPC-Vorlage](../server/src/main/java/de/jadventure/business/world/npc/NpcTemplate.java)
ist ein separat gespeichertes Spielobjekt. Eine Instanz erzeugt und
besitzt ihre [NPCs](../server/src/main/java/de/jadventure/business/world/npc/Npc.java).
Der Bereichs-Snapshot enthält für jeden NPC seine Identität, die
Vorlagen-ID und den aktuellen Zustand. Die Vorlage liefert die
Anfangswerte bei der Erzeugung eines NPCs.
[JADV-214](SPECIFICATION_de.md#v2-servergrundlage)

Eine Map-Definition hält die NPC-Platzierungen mit Schlüssel, Startzelle
und Vorlagen-ID. WorldMaps löst die Vorlagen beim Öffnen einer neuen
Instanz über die Objektverwaltung auf. Ein Instanz-Snapshot speichert für
platzierte NPCs auch den Platzierungsschlüssel und die aktuelle Zelle.
Beim Laden prüft die Instanz, dass die Platzierungs-IDs vorhanden und
die gespeicherten Zellen gültig sind.
[JADV-215](SPECIFICATION_de.md#v2-servergrundlage)

Der injizierte Dienst [PlayerVisits](../server/src/main/java/de/jadventure/application/world/PlayerVisits.java)
verwaltet Eintritt und Teilnehmer. Beim Eintritt löst er die typisierte
Bereichs-ID auf, prüft die angeforderte Zelle gegen die aktuelle Map und
den Torzustand, erfasst den Standort beim Spieler und ersetzt den
bisherigen Aufenthalt dieser Spieler-ID. Der Dienst schützt seine
Verwaltung bei Eintritt und Austritt. Beim Entladen des Bereichs macht
die gemeinsame Objektreferenz dessen Aufenthalte ungültig. Eine neu
aufgelöste Referenz beginnt einen neuen Aufenthalt.

Der Spieler-Snapshot enthält die optionale Bereichs-ID und die
Koordinaten. Beim Laden entsteht ein Spieler mit diesem Wert. Der Server
stellt den Aufenthalt in einem separaten Schritt wieder her. Er kann die
Zone anhand der Map-ID öffnen oder eine Instanz unter ihrer eigenen ID
laden, falls ihr Snapshot verfügbar ist. Teilnehmerlisten und
Aufenthaltsbezüge gelten zur Laufzeit auf einem einzelnen Server.
[JADV-216](SPECIFICATION_de.md#v2-servergrundlage)

NPC-Verhalten liegt hinter der Schnittstelle
[`NpcBehavior`](../server/src/main/java/de/jadventure/business/world/npc/behavior/NpcBehavior.java).
Der Server registriert kompilierte Implementierungen nach typisierter
Kennung in
[`NpcBehaviorRegistry`](../server/src/main/java/de/jadventure/business/world/npc/behavior/NpcBehaviorRegistry.java).
Die Vorlage kann eine Referenz mit Parametern liefern. Ein neuer NPC
übernimmt sie und initialisiert seinen eigenen Fortschritt. Der
`Attributes`-Konstruktor prüft gespeicherte Referenz, Parameter und
Zustand gegen den registrierten Vertrag. Das Verhalten erhält den
beobachteten Torzustand über einen ausdrücklichen Aufruf mit der vom
Servercode bereitgestellten Registry.
Der Snapshot enthält Daten und nutzt denselben Speicherweg wie der
übrige NPC-Zustand.
[JADV-217](SPECIFICATION_de.md#v2-servergrundlage)

Der Aufenthaltsdienst verwaltet zu jedem Aufenthalt höchstens einen
Bewegungsauftrag. Der Bereichsmonitor schützt Wegsuche, Torzustand und
NPC-Belegung. Das gemeinsame Aufenthaltsregister schützt kurz die
Prüfung des Bezugs, die Spielerbelegung und die Aktualisierung der
Position. Die Sperrreihenfolge ist Bereich vor Aufenthaltsregister. Belegt sind Zellen anderer aktiver Spieler mit
derselben Bereichs-ID sowie die gespeicherten Zellen platzierter NPCs
dieser Instanz. Eintritt und Wiederherstellung können eine bereits belegte
Spielerzelle verwenden. Der [Rasterweg](../server/src/main/java/de/jadventure/business/world/player/GridMovement.java)
verwendet Fachkoordinaten. Der Dienst übernimmt jeden bestätigten Standort
in `PlayerLocation`, das weiterhin über die Spielerattribute gespeichert
wird. Auftrag und Zeit bleiben Laufzeitdaten.
[JADV-219](SPECIFICATION_de.md#v2-servergrundlage)

Beim Laden eines verwalteten Bereichs löst die Persistenz die Map-ID
über die Objektverwaltung auf. Neue und wiederhergestellte Bereiche
derselben Map teilen damit das unveränderliche
[Terrain](../server/src/main/java/de/jadventure/business/world/area/Terrain.java).
Das Auflösen der Map und Veröffentlichen des neuen Bereichs erfolgen
unter demselben Verzeichnismonitor. Ein entladener Map-Handle bleibt
leer. Solange ein aktiver Bereich die Definition verwendet, übernimmt
die Objektverwaltung diese Definition beim erneuten Auflösen.
Der Bereichs-Snapshot enthält Map-ID und Laufzeitzustand. Die
Geländeabfrage liest lokale Daten aus der Map-Definition.

Vor dem Entladen erfasst die Objektverwaltung den Eintrag und gibt
ihre Sperre frei. Unter dem Bereichsmonitor prüft sie den Eintrag
erneut, bevor sie dessen Referenz leert. Beim Bewegen muss der Server
weder eine Map laden noch auf die Objektverwaltung warten. Ein Wechsel
auf einen anderen Aufenthalt kann während einer Wegsuche erfolgen.
Vor der Übernahme eines Weges und vor der Bestätigung jedes Schritts
prüft der Aufenthaltsdienst die Identität erneut.
[JADV-220](SPECIFICATION_de.md#v2-servergrundlage)

Neue Bereiche laden Gegenstandsvorlagen über ihre IDs und erzeugen eigene
Fundstellen. Jede [Fundstelle](../server/src/main/java/de/jadventure/business/world/area/FindSite.java)
hält ein [Stück](../server/src/main/java/de/jadventure/business/world/item/ItemPiece.java)
oder eine absolute Nachschubfrist mit reservierter UUID. Der Bereich
bezieht die Einstellungen der Fundstelle beim Wiederherstellen aus der
aktuellen Map. Er entnimmt das Stück mit der passenden ID unter seiner
Sperre und gibt es für einen anschließenden Besitzvorgang an den Servercode.
Der [Nachschubdienst](../server/src/main/java/de/jadventure/application/world/WorldMaps.java)
löst fällige Vorlagen vor der Bereichssperre auf. Vor dem Einsetzen der
Ersatzstücke prüft er den ursprünglichen verwalteten Bereichsbezug.
[JADV-221](SPECIFICATION_de.md#v2-servergrundlage)

Das [Offline-Werkzeug](../server/src/main/java/de/jadventure/application/world/authoring/WorldFolderCli.java)
hält Autorenidentitäten und Herkunft in einem Manifest neben gewöhnlichen
V2-Attributdokumenten. Es löst geerbte Vorlagenattribute auf und startet
eine Testinstanz über dieselben Persistenz- und Weltdienste wie der Server.
Sein isolierter Speicher greift nicht auf mitgelieferte Definitionen
zurück. Schreibvorgänge stellen ein vollständiges Verzeichnis neben dem
Ziel zusammen und veröffentlichen es ohne Zwischenschritte durch
atomares Verschieben. Laufende Weltdaten bleiben unberührt.
[JADV-223](SPECIFICATION_de.md#v2-servergrundlage)

Der [Besitzdienst](../server/src/main/java/de/jadventure/application/world/PossessionService.java)
nimmt den aktuellen Aufenthalt und sperrt zuerst dessen Bezug, dann
den Bereich. Eintritt und Austritt desselben Spielers warten auf
diesen Bezug. Der Aufenthaltsdienst prüft die Identität kurz in der
Registry. Beim anschließenden Ein- und Ausgabeschritt bleiben das
gemeinsame Aufenthaltsregister und die Objektverwaltung frei. Bewegung
in unabhängigen Bereichen kann währenddessen fortschreiten.

Der Dienst erzeugt einen getrennten Area-Snapshot mit aktueller Map
sowie einen vollständigen Spieler-Snapshot mit Besitz und Beleg.
Der [JSON-Store](../server/src/main/java/de/jadventure/data/world/JsonAttributeStore.java)
ersetzt `.possessions.json` atomar im lokalen Dateisystem. Der Store prüft
`snapshotVersion` beim Schreiben. Das Laden bevorzugt den darin gebuchten
Stand für jede betroffene Adresse. Ältere Einzeldateien bleiben lesbar.
Auch gewöhnliches Speichern einer gebuchten Adresse schreibt in diesen
Stand und weist veraltete Versionen ab. Die Übernahme bestätigt
vorher die gespeicherte Spielklasse und die unveränderten Basisattribute,
einschließlich Altinventar und dessen Reihenfolge. Standort und
Besitzversion und Kampfressourcen sind von diesem Vergleich ausgenommen. Der Name wird beim
Vergleich wie beim Spieler-Speicherschlüssel mit `Locale.ROOT`
kleingeschrieben. Die Buchung behält den gespeicherten Anzeigenamen bei.
Die in `possessions` sichtbare
Revision erhöht sich bei einer erfolgreichen Besitzänderung. Ein Beleg
ohne Besitzänderung erhöht nur die Snapshot-Version.
[JADV-222](SPECIFICATION_de.md#v2-servergrundlage)

Der injizierbare [CombatService](../server/src/main/java/de/jadventure/application/world/CombatService.java) bindet serverseitige Aktionen an
typisierte Kennungen aus [CombatActions](../server/src/main/java/de/jadventure/business/world/combat/CombatActions.java), die bestätigte Waffen-
oder Schild-UUID und die Zielidentität im aktiven Bereich. NPC-Ziele verwenden
die gespeicherte UUID der Platzierungsausführung. Spielerziele und vorbereitete
Aktionen binden den genauen aktuellen Aufenthalt. Die Wirkungslinie prüft alle
berührten Zellen und Tore sowie für Schaden das Schutzsegment.

Ein Kampfschritt hält den Bereich und danach das Aufenthaltsregister für die
gemeinsame Bewegung, Prüfung, Phasenentscheidung und Veröffentlichung im
Speicher. Der Aufruf nimmt keinen Aufenthaltsmonitor und führt keine Datei- oder
Objektverzeichnisoperation aus. Ausrüstungsbuchungen behalten ihre Reihenfolge
Aufenthalt, Bereich und kurz Register. Die Veröffentlichung eines Kampfschritts
verwendet die aggregierten Effekte je Ziel. [CombatVitals](../server/src/main/java/de/jadventure/business/world/combat/CombatVitals.java) und NPC-
Lebenspunkte nutzen die vorhandenen Attributkonstruktoren und die normale
Speicherung. Der Spieler schreibt Standort und Kampfressourcen aus einem
gemeinsam veröffentlichten unveränderlichen Wert. Die Wiederbelebung setzt
diesen Wert am geprüften Start. Zum gewöhnlichen Speichern verwendet der
Server den bestätigten Spieler des aktuellen Aufenthalts. Eine alte losgelöste
Instanz eines Players mit gleicher Besitzversion erhält im Dateispeicher
keinen zusätzlichen Versionsschutz für reine Kampfänderungen. Aktive Phasen
und ihre Uhren gehören zum Serverlauf. [JADV-225](SPECIFICATION_de.md#v2-servergrundlage)

[Area](../server/src/main/java/de/jadventure/business/world/area/Area.java) besitzt die platzierten NPCs einer Zone oder Instanz und prüft
Terrain, Tore und bestätigte Belegung. [NpcHabitat](../server/src/main/java/de/jadventure/business/world/area/NpcHabitat.java) gibt Heimat,
Patrouille und Wiederkehr aus der aktuellen Map vor. Das Exemplar speichert
Stufe, Position und Bewegungsphase als Attribute. Ein blockierter Start bleibt
als wartender NPC mit derselben UUID ohne Bodensperren gespeichert. Die [Registry](../server/src/main/java/de/jadventure/business/world/npc/behavior/NpcBehaviorRegistry.java)
übersetzt typisierte Verhaltenskennungen und bekannte Parameter in registrierte
Regeln. Diese wählen Absichten aus bestätigten Beobachtungen. Die
[Begegnungslogik](../server/src/main/java/de/jadventure/application/world/NpcEncounters.java) prüft anschließend Bewegung, Gegnerwahl und
Schutz am laufenden Bereich. Ein definiertes [Jagdprofil](../server/src/main/java/de/jadventure/business/world/npc/behavior/NpcHuntProfile.java)
verwendet das geprüfte Budget der gezogenen Stufe. Jeder gespeicherte NPC
besitzt seine aktuelle Ruhe- oder Heimkehrheilfrist als `huntTiming`. Der
Snapshot lädt diese absolute Frist mit Verhaltensreferenz und Werten.

Der [CombatService](../server/src/main/java/de/jadventure/application/world/CombatService.java) berechnet zuerst die Spielereffekte und führt
anschließend den NPC-Schritt aus. In der Auftragsantwort für den Server
stehen unveränderliche wirksame Beiträge und lebend-zu-tot-Übergänge. Ein
nachgelagerter Verbraucher braucht die Bereichs- und Registermonitore für
seine eigene Speicherung nicht zu halten. Der Area-Aufruf löst die benötigten
Vorlagen vor diesen Monitoren auf. Gespeichert werden feste Fristen und
Nachfolger-IDs über `NpcRespawnWait`. Jagd-Wiederkehrfristen, Bedrohung und
Gegnerbindungen gehören zur exakten aktuellen Simulationsladung. [JADV-228](SPECIFICATION_de.md#v2-servergrundlage)

## Konto, Verbindung und Spielbesuch

Die Browserroute und der generierte WebSocket verwenden denselben Kontodienst und ordnen Änderungen auf einem gemeinsamen Worker. Passwortprüfungen laufen in einem begrenzten Pool. Das Kontoregister speichert die Figuren-UUID unabhängig von Login und Anzeigename. Der Besuch öffnet einen Spielersnapshot mit dem Schlüssel `player/hero-<UUID>`. Bestätigte Besitzbelege liegen beim vorhandenen Besitzdienst. Bei Übernahme oder Wiederaufnahme verliert die vorherige Verbindung ihre Schreib- und Empfangsfreigabe. Die neue Verbindung erhält eine eigene Freigabe und verwendet den aktuellen Figurenbesuch. Browseranmeldung, Übernahmeangebot und Wiederaufnahme leben im laufenden Serverprozess.
Der Konto-Worker hält Spielberechtigung und ausstehende Bereinigung getrennt. Der alte Socket verliert seine Freigabe vor jeder Sicherung. Der Kampf prüft den letzten bestätigten Kampfzeitpunkt am exakten Aufenthalt. Der lokale Store bestätigt Register, Löschbeleg und Sperrmarken im selben `.possessions.json`-Stand.

[JADV-226](SPECIFICATION_de.md#v2-servergrundlage) · [P255](ACCEPTANCE_de.md#p255-figurenlöschung-und-sitzungsbereinigung-prüfen)

## Persönliche Beobachtung

Der autorisierte Aufenthalt verbindet die Quelle der bestätigten Position
mit der persönlichen Freigabe. Der Client übernimmt Gelände, Figuren und
Bodenstücke ausschließlich aus dieser Freigabe. Erkundung ist eine eigene
Attributdatei je Figur und Bereich. Eine neue Projektion enthält weder
den Zustand fremder Erkundung noch die echten IDs verdeckter Objekte.
[JADV-227](SPECIFICATION_de.md#v2-servergrundlage)

## Übergänge und Besuchswechsel

`TravelService` verwaltet die persönliche Reisehistorie. `PlayerVisits` prüft Quell- und Zielbereich unter ihren nach Zonenadresse geordneten Monitoren. Unter dem gemeinsamen Kampf- und Besuchsmodell werden fällige Quellschritte vor der Abreise abgeschlossen. Die Movement- und Reisebefehle des lokalen Kontoprofils verwenden dieselbe relative monotone Uhr in 50-ms-Schritten. Während der Dateispeicherung bleibt das globale Besuchsregister frei. Ein Batch speichert die neue Spielerversion mit dem Zielstandort und die passende Version des Reisejournals. Erst danach ersetzen Server und Verbindung die alte Besuchsfreigabe. Kann der Server das Ergebnis bei fehlender Speicherbestätigung nicht durch erneutes Lesen von Beleg und Spielerstand nachweisen, sperrt er den alten Besuch ohne Quellspeicherung. Die Wiederholung eines Auftrags liest den ursprünglichen Beleg.
[JADV-230](SPECIFICATION_de.md#v2-servergrundlage)

## Handelsbuchungen

Die Handelsautorität bindet den Besuch an einen registrierten
Händler oder den exakten Aufenthalt einer zweiten Figur. Wallet,
Händlerbestand, Beleg, Vorschlagszuordnung und Besitzstand sind
eigenständige Attributdaten. Die Bestätigung schreibt alle betroffenen
Snapshots atomar. Danach wird der Laufzeitbesitz veröffentlicht. Die
Zuordnung liefert bei einer unterbrochenen Antwort den ursprünglichen
Auftrag. Der Abgleich aktualisiert jeden laufenden Aufenthalt einzeln.
[JADV-231](SPECIFICATION_de.md#v2-servergrundlage)

### Gemeinsame Quellen und Werkstattbuchungen

Eine [Sammelstelle](../server/src/main/java/de/jadventure/business/world/craft/GatheringSite.java)
ist eine Offline-Definition. Ihr Restbestand hat eigene versionierte
Attribute. [CraftService](../server/src/main/java/de/jadventure/application/world/CraftService.java)
prüft den aktuellen Besuch und reiht die Arbeit am Kontakt in den
Bereich ein. Der Speicher bucht Restbestand, Verschleiß, Material,
begrenzten Lernzuwachs und Beleg zusammen. Die Versionsprüfung sperrt
Werke auf veralteter gemeinsamer Basis.

Das persönliche [CraftBook](../server/src/main/java/de/jadventure/business/world/craft/CraftBook.java)
bindet die Schmiedeserie an ihre erste gültige Vorbereitung. Erst die
Buchung rückt ihre Ordnungsnummer weiter. Der Originalauftrag findet
seinen Beleg und gleicht nach Antwortverlust den Live-Besitz ab.
Bisherige Einzelaufträge nutzen denselben Weg ohne Serienangaben.
[P267](ACCEPTANCE_de.md#p267-sammelstellen-und-schmiedeserien-prüfen)

## Nativer Kontoclient

Kontofluss und Sichtabfrage nutzen dieselbe Kontoverbindung nacheinander.
Besuche, Figurenwahl, aktivierte NPCs, Bewegungsphasen und Besitz liegen
beim Server. Seine generierte persönliche Freigabe meldet Beobachtungen
an [FigureModel](../client/src/main/java/de/jadventure/client/view/FigureModel.java).
Modellwahl und lokale Geste gehören zur Darstellung.
Der Server liefert die Figurenphase mit Startschritt und abgelaufener
Zeit zusammen mit bestätigter Position und Blickrichtung. Wer später
hinzukommt, erhält die aktuelle Phase derselben Figur. Eine Freigabe
der Tierart kann die Drachenbewegung zeigen. Ein Umriss zeigt nur
seine freigegebene Darstellung. Der Desktop hält die Wiedergabe an
der Beobachtung und kann ihre Geometrie währenddessen austauschen.
Bei einem Wechsel der Freigabestufe kann die Beobachtungskennung
wechseln. Die neue Freigabe liefert Phase und abgelaufene Zeit erneut.
Verliert er die Freigabe, entfallen Wiedergabe, Auswahl und daran
gebundene Warnungen. Ein bestätigter Biss hat bei Kampfauslösung
Vorrang vor harmlosem Standfeuer.
Die [Darstellungsprojektion](../server/src/main/java/de/jadventure/application/world/EquipmentAppearance.java)
ordnet den genau gespeicherten Stücken freigegebene Formen und
Grundstufen zu. Der Eigentümer erhält die ursprünglichen Stück-UUIDs.
Andere Beobachter erhalten bei identifizierter Figur dieselben Formen
und Plätze ohne private IDs. Bodenmodelle behalten ihre zum Aufenthalt
gehörenden Aufnahmealiase. Der Renderer setzt Material, Form,
Klassenmerkmal und Pose aus der Freigabe zusammen. Der normale
Gegenstandssnapshot hält Identität und Attribute des Stücks fest.
Kamera und
andockbare Karte verwenden die aktuelle persönliche Freigabe. Die
Kamerabedienung verändert den Sichtausschnitt lokal. Laufweg und neu
beobachtetes Gelände bestätigt weiterhin der Server. Eine
Überlagerungsauswahl enthält nur aktuell freigegebene Referenzen. Der
Client bietet eine ausdrückliche Aktion gegen das gewählte Ziel an.
Der Server prüft dabei den genauen Besuch und die aktuelle Sicht. Die
[Desktop-Einstellungen](../client/src/main/java/de/jadventure/client/DesktopPreferences.java)
enthalten Loopback-Server und Werkzeuganordnungen je Server und
Figuren-UUID, unabhängig von Konto- und Welt-Snapshots.
[JADV-232](SPECIFICATION_de.md#v2-servergrundlage)

## Gruppen und private Zustellung

Der autoritative Sozialdienst bindet jeden Teilnehmer an die aktive Figuren-Visit. Er ordnet Aufnahme, Rollen und Platzreservierungen. Kampfschritte können die unveränderliche Zuordnung aktiver Teilnehmer zu Gruppen vor der Simulation übernehmen. Ein Bereichswechsel erhält den Gruppenplatz und ersetzt die Freigabe für Position, Folgen und aktuelle Meldungen. Nachrichten und Gruppenhinweise werden über eine getrennte Antwort des Konto-Protokolls ausgegeben. Die kartografische Sicht wird ausschließlich über den persönlichen Sichtdienst gepflegt. Private Namenssperren liegen als Attribut-Snapshot unter `ignore/<figuren-id>`.

Der [Desktopbesuch](../client/src/main/java/de/jadventure/client/AccountDesktopView.java)
nutzt seinen bestehenden Konto-Worker für Aktualisierungen und
ausdrückliche Sozialaufträge. Die Antwort enthält die aktuellen
Mitglieds- und Angebotslisten sowie die neu zugestellten Meldungen des
genau freigegebenen Besuchs. Der Client ersetzt die Gruppenansicht,
ergänzt den begrenzten Chatverlauf im Speicher und bindet Aktionen an
die bestätigte Angebots-UUID. Eine fehlgeschlagene Aktualisierung räumt
die Gruppenansicht und widerruft offene Aktionen. Das Besuchsende
verwirft Unterhaltung und Entwurf. Ein neuer Desktopbesuch beginnt mit
einer neuen Sozialantwort.

[JADV-234](SPECIFICATION_de.md#v2-servergrundlage)

## Persönliche Questbuchungen

[QuestService](../server/src/main/java/de/jadventure/application/world/QuestService.java)
liest die persönliche Beobachtung, prüft den genauen Aufenthalt und den
aktiven Bereich und gelangt dann in die gemeinsame Buchungssperre des
[RewardService](../server/src/main/java/de/jadventure/application/world/RewardService.java).
Der NPC-Kontakt enthält Referenz und Bewegungsgeneration. Annahme und
Abgabe prüfen den Kontakt unter derselben Sperrfolge erneut. Die Aufgabe
im Journal bindet denselben Aufenthalt und den genauen Durchlauf.

Die auslösende Kampfsimulation hält den ursprünglichen Ereigniszeitpunkt
fest. Der Sieges-Batch schreibt den Bereich, den Beutebeleg und die
betroffenen privaten Bücher gemeinsam. Der Abgabe-Batch schreibt das
persönliche Buch mit Beleg und Ruf und das globale RewardBook mit der
zusätzlichen Erfahrung. Alte Begegnungsbelege ohne Ereigniszeit bleiben
als Beutebelege lesbar. Ein neu bestätigter Auftrag lässt sich durch sie
nicht nachträglich erfüllen.

`Play.quest` verwendet Feld 37. Die private Antwort auf `JOURNAL` enthält
`QuestGuide` über Feld 29. Referenzen auf Lieferanten gehören zur letzten
persönlichen Sicht. Bei erneuter Anmeldung bezieht der Client sie aus
der eigenen aktuellen Beobachtung.

Der [Questcontroller des Desktops](../client/src/main/java/de/jadventure/client/DesktopQuestState.java)
verwendet den geordneten Kontokanal. Die Antwort muss zum genauen
Aufenthalt und zu seiner Freigabe passen. Die Journalabfrage liefert
bestätigte Aufgabenzeilen, die Rufseite, Wegweiser und Lieferantenreferenzen.
Die Karte markiert freigegebene genaue Zellen im aktuellen persönlichen
Ausschnitt. Der Questring erscheint bei aktuell identifizierten,
lebenden NPCs mit freigegebener Lieferantenreferenz. Sichtverlust oder
eine fehlgeschlagene Abfrage entziehen die betroffenen Bedienaktionen.
Die Belegsuche verwendet den ursprünglichen Auftrag auch ohne Gespräch.

[P244](ACCEPTANCE_de.md#p244-persönliche-quests-prüfen)

## Traglast und persönliches Lager

Inventar, angelegte Taschen und Inhalte, Lager, Ausrüstungssätze und
Auftragsbelege liegen in einem unveränderlichen
[Possessions](../server/src/main/java/de/jadventure/business/world/player/Possessions.java)-Snapshot.
Sätze verweisen auf bestehende Stücke per UUID. Die zustandsfreie
[Traglastregel](../server/src/main/java/de/jadventure/business/world/player/CarryingRules.java)
wertet den bestätigten Besitz vor jedem Bewegungsschritt aus. Die
autorisierte Inventaransicht gibt private Lagerstücke nur am berechtigten
Kontakt frei. Eine freiwillige Ablage verschiebt dasselbe Stück in den
vorbereiteten Bereichs-Snapshot mit gespeicherten Terminen. Der Ablauf
veröffentlicht die Änderung erst nach der versionierten Speicherung.
Der Desktop liest bestätigte Bestands- und Kampfansichten aus dem
eigenen Aufenthalt. Eine Bestandsänderung sendet ein genaues Stück
mit der erfassten Revision. Die Verlustbestätigung ist an diesen
Vorschlag gebunden. Ausrüstungskurzbefehle kommen aus dem lokalen
Figurenprofil und verwenden den aktuellen eigenen Tragebestand.
[JADV-244](SPECIFICATION_de.md#v2-servergrundlage)

## Private Durchläufe und atomare Etappen

[RunService](../server/src/main/java/de/jadventure/application/world/RunService.java)
liest die persönliche Bindung vor der bestätigten Gruppenzugehörigkeit.
[PlayerVisits](../server/src/main/java/de/jadventure/application/world/PlayerVisits.java)
hält alten Aufenthalt und beide Bereiche in der gleichen Reihenfolge wie
bei öffentlichen Reisen stabil. Die Buchung sichert neue Position,
Originalbeleg und Sitzbindung in einem Batch. Der erste Eintritt schreibt
auch den Instanz-Snapshot. Gruppen- und Beobachtungsfreigabe wechseln
erst nach der bestätigten Buchung. Die autorisierte Rückkehr verwendet
die letzte persönliche Eintrittsposition.

Die Etappensperre folgt nach der Bereichs- und Belohnungssperre. Der
[RewardService](../server/src/main/java/de/jadventure/application/world/RewardService.java)
bindet den Sieg an die ursprüngliche NPC-Platzierung und schreibt den
Bereich, den Etappenmarker und die ursprünglichen Beuteansprüche gemeinsam.
Der nachgewiesene Platzierungsschlüssel bleibt bei späterer Änderung des
Namens stabil. Die Rücksetzung einer Etappe ohne Begegnungsregeln ersetzt
nur den Bosskörper. Persönliche Türen ändern Sicht und
Bewegung nur für die berechtigte Figur. Ein Schlüsselverbrauch schreibt
Tür- und Inventarzustand gemeinsam. Wenn Schreibantwort und Nachlesen
scheitern, zieht der Server den alten Bereich mitsamt seinen angehängten
Sichten zurück. Der nächste Eintritt lädt für alle den dauerhaft
bestätigten Zustand. Eine fehlgeschlagene private Wiederaufnahme gibt
ihren reservierten Platz vor der öffentlichen Rückkehr frei.

[P241](ACCEPTANCE_de.md#p241-private-durchläufe-prüfen)

### Konfigurierte Bossbegegnungen

[BossEncounters](../server/src/main/java/de/jadventure/application/world/BossEncounters.java)
bereitet unter der Sperre für private Buchungen den genauen Versuch und
die zugehörige Instanz vor. Die Instanz speichert geänderte Türen und
beschworene NPCs. Der Durchlauf speichert die übernommenen Zutritts- und
Rücksetzregeln, Originalkörper und absolute Fristen als Attribute. Nach
einer nachweislich abgewiesenen ersten Buchung behält dieselbe
Bereichsladung den Zeitpunkt des ersten Treffers für die nächste Phase.
[CombatService](../server/src/main/java/de/jadventure/application/world/CombatService.java)
verwirft nach der Bestätigung ausstehende Wirkungen für jeden betroffenen
Körper. Ein neu erzeugter Körper erhält eine frische UUID. Ein unabhängiger
platzierter NPC behält seinen Kampf. Kann ein unklarer Schreibvorgang
nicht nachgelesen werden, verlieren die alte Bereichsreferenz und ihre
Besuche die Freigabe. [RunLedger](../server/src/main/java/de/jadventure/application/world/RunLedger.java)
stellt die Tür aus dem ursprünglichen Versuch wieder her und verteilt
dessen begrenzte Erfahrung in der atomaren Siegbuchung.

[P278](ACCEPTANCE_de.md#p278-bossbegegnungen-prüfen)

### Redaktion und isolierte Spielprobe

Der [Welteditor](../server/src/main/java/de/jadventure/application/world/authoring/WorldEditor.java)
hält bis zu 16 frühere geprüfte Zustände. Ein neuer Zustand entsteht nur,
wenn der gemeinsame Weltkatalog alle Attribut- und Referenzprüfungen besteht.
Ein Entwurf darf den Dialogkatalog `quest-catalog:world`, Karten und Vorlagen
enthalten. `save` verwendet dieselbe atomare Ordnerausgabe wie `export`.
Beim Ändern einer Definition bleibt ihre UUID erhalten.

Die [grafische Werkfläche](../server/src/main/java/de/jadventure/application/world/authoring/GraphicalWorldEditor.java)
zeigt die geprüfte Karte mit dem Desktop-Werkzeugkasten des JDK als Raster
von oben. [MapDraft](../server/src/main/java/de/jadventure/application/world/authoring/MapDraft.java)
wandelt Rasterzellen und Katalogschlüssel in die bestehenden Attribute um,
prüft die Ebenensperren und übergibt einen gebündelten Entwurfsschritt an
denselben Verlauf wie die Katalogwerkzeuge. Ein Geländepinsel aktualisiert
die zuständigen Chunks. Der grafische Export verwendet die gemeinsame
Ausgabe in ein neues Verzeichnis.
[P260](ACCEPTANCE_de.md#p260-den-grafischen-welteditor-prüfen)

Projektbaum und Definitionsreiter teilen diesen Verlauf. Sie zeigen lokale
Attribute neben den aufgelösten Katalogwerten und nennen für jedes Feld
die Herkunftsdefinition. Die Reiter folgen auch bei Umbenennen und
Rücknahme der stabilen UUID. Vor dem Export vergleicht der grafische
Editor die ursprüngliche Quelle und die zum aktuellen Stand gehörenden
Importe mit den geprüften Fassungen. Rücknahme und Wiederholung stellen
den Katalog samt Importfassungen wieder her. Ein externer Konflikt wird
gemeldet und der lokale Entwurf bleibt geöffnet.

Die optionale NPC-Budgetverteilung gehört zur Vorlage. Beim Spawn validiert
die Anwendung jede Stufe der Platzierung und das Exemplar schreibt die Werte
seiner gezogenen Stufe. Geladene Exemplare erhalten den bestätigten Zustand aus
ihrem Snapshot. Der Vergleich benutzt bei beiden Fassungen die Referenz derselben
Stufe. Vorgegebene Würfe, Kampfzeit und Besetzung kommen aus einem getrennten
In-Memory-Lauf. Die interaktive Spielprobe startet das normale Serverpaket auf
IPv4-Loopback mit geprüften Definitionen im eigenen temporären Verzeichnis.
Sein Account-Einstieg verwendet Karte und benannten Start aus dem Aufruf.
[JADV-239](SPECIFICATION_de.md#v2-servergrundlage) · [P247](ACCEPTANCE_de.md#p247-den-welteditor-und-die-isolierte-spielprobe-prüfen)

## Attributspeicher für Einzelserver

[JdbcAttributeStore](../server/src/main/java/de/jadventure/data/world/JdbcAttributeStore.java)
übernimmt die üblichen Store-Adressen, Versionsregeln und Löschmarker.
Ein einzelner Metadatensatz ordnet Schreibvorgänge derselben Welt und
ein konsistentes Sicherungsabbild. Die Datenbankadaption ruft dieselbe
JSON-Kodierung und Dekodierung wie der Dateispeicher auf.
[WorldInstallation](../server/src/main/java/de/jadventure/application/world/authoring/WorldInstallation.java)
liefert geprüfte, aufgelöste Definitionen für das einmalige Importieren.
Weltkennung und Definitionen werden in derselben Transaktion geschrieben.

[P250](ACCEPTANCE_de.md#p250-datenbankprofile-und-sicherung-prüfen)

## Bestätigte Waffenphasen und gespeicherte Effekte

Der Kontodienst führt denselben 50-ms-Schritt in aktiven Bereichen aus
und erfasst die bestätigten Gruppen vor der Phase. Auch Bewegung folgt
dieser Uhr. [CombatService](../server/src/main/java/de/jadventure/application/world/CombatService.java)
entscheidet Vorbereitung, Abbruch und Wirkung. Der generierte
Kontoauftrag nutzt die persönlich identifizierte Zielreferenz. Ein bekannter
Auftrag behält seine ursprüngliche Antwort nach Sichtverlust. Jeder
Empfänger erhält seine eigenen Ressourcen und Wirkungsergebnisse.

Der Desktop liest aus der bestätigten Eigentümeransicht die laufenden
Phasen und die Freigabe zur Wiederkehr. Seine begrenzte Ereignisliste
unterscheidet Auftragsantworten und tatsächliche Auslösungen und leert
sich beim Entzug des Aufenthalts. Persönliche Figurenansichten stellen
Angriffshinweise nur für identifizierte Gegner bereit. Die Bossmarkierung
verbindet den gespeicherten laufenden Versuch mit dem genauen sichtbaren
Boss-Exemplar.

Bei Munitionsbuchungen bleiben die beteiligten Schützen in kanonischer
Reihenfolge und anschließend der Bereich gesperrt. Die Registrierung wird
für Validierung und Veröffentlichung gehalten. Dazwischen übernimmt
der gemeinsame Speicher den vorbereiteten Versionswechsel. Unbeteiligte
Besuche können den Bereich verlassen. Der bestätigte Besitzbeleg enthält
exakten Stapel und gegebenenfalls Köcher.

[CombatEffects](../server/src/main/java/de/jadventure/business/world/combat/CombatEffects.java)
hält Quelle und nächste Fälligkeit in den Figurenattributen. Ein regulärer
Spielstand oder bestätigter Übergang schreibt die Zeitfolge gemeinsam mit
dem übrigen Zustand. Rückständige Heilung wird vor der nächsten aktuellen
Schadensphase verarbeitet. Die [NPC-Abwehr](../server/src/main/java/de/jadventure/business/world/combat/NpcDefense.java)
übernimmt für jeden NPC einen eigenen Schildvorrat und speichert dessen Rest.

Der Takt erfasst bestätigte Gruppen-Epochen jeweils einmal. Jeder aktive Bereich führt einen eigenen geordneten Cursor und nutzt ursprünglichen Wandtermin und Gruppeneingang. Ein Ladefehler hält den betroffenen Bereich an. Er holt seinen vorigen Schritt nach, bevor er einen neuen Angriff oder Übergang annimmt.

[JADV-245](SPECIFICATION_de.md#v2-servergrundlage)

## Referenzwelt und persönliche Buchungen

Die Zonen öffnen gebündelte Attributdefinitionen und laufen in der
gemeinsamen Gebietssimulation. `RewardEligibility` hält wirksame
Questzeugen und die früh gebildeten Beutekreise getrennt. `RewardService`
bucht die Siegesbelege gemeinsam mit der Beute. `QuestService` bestätigt
eine aufgegebene Lieferung mit genau dem eigenen Stück aus einem passenden
Siegesbeleg. Der atomare Snapshot schreibt Quest, Besitz und Erfahrung.
`TownTrade` übersetzt eine persönlich beobachtete Händlerreferenz in die
serverinterne Platzierung. Preise, Vorrat und Buchung bleiben bei
`TradeService`.

[P245](ACCEPTANCE_de.md#p245-referenzwelten-prüfen)

## Zugeordnete PostgreSQL-Gebiete

[ClusterAccess](../server/src/main/java/de/jadventure/application/cluster/ClusterAccess.java)
bindet Spieloperationen an eine bestätigte Aktivierung einer Zone oder Instanz.
Der PostgreSQL-Adapter speichert Knoten, Revision und Prozess-UUID je Zuordnung.
Beim Start beansprucht der Prozess die konfigurierten Zuordnungen zusammen und
lädt Karten und gespeicherte Zustände vor dem Konto-Zutritt. Die administrative
Neuzuordnung erhöht die Revision und entzieht dem alten Prozess die Zuständigkeit.
Der SQL-Adapter prüft die genaue Berechtigung unter derselben Metadatensperre
wie die versionierte Speicherung. Aktivierung, Speichervorgänge und Freigabe
der Zuordnung verwenden die PostgreSQL-Sitzung, die das Schreibrecht hält.
Der Server prüft das Gebiet beim Zutritt und vor der Veröffentlichung
persönlicher Sicht. Verliert der alte Prozess seine Sitzung, kann der
Betreiber das Gebiet mit seiner erwarteten Revision neu zuordnen.

Verbindungsberechtigungen und Wiederaufnahmetickets gehören zu ihrem Knoten.
Der dauerhaft gespeicherte Berechtigungsstand des Kontos erlaubt jedem Knoten,
frühere Sitzungen nach einer Passwortänderung abzuweisen. Vor der Spielfortschreibung
gleicht der Server seine Berechtigungen regelmäßig mit dem gemeinsamen Register
ab. Eine geänderte Berechtigung stoppt die alte Steuerung und leitet das Ende
des exakten Besuchs ein. Konto und Figuren stehen an den Knoten gemeinsam zur Verfügung.

Eine knotenübergreifende Abreise speichert den versionierten `GameObject`-Reisebeleg
zusammen mit Spielerposition, ursprünglichem Reisejournal und Abbuchung.
PostgreSQL liefert die Entscheidungszeit für beide Knoten und prüft sie beim
Abschluss erneut. Ursprüngliches Quellfeld und reserviertes Zielfeld bleiben in
den Reiseattributen erhalten. Der Abschluss schreibt zusätzlich die tatsächliche
Position, nachdem das Gebiet das ursprüngliche Feld geprüft oder ein freies
Ersatzfeld im selben Gebiet gefunden hat. Die Quellerstattung erfolgt einmal
zusammen mit diesem Abschluss und dem Wallet. Der gespeicherte Marktbestand
und die bestätigten Besitzversionen steuern eine Händlerbuchung auch nach
der Neuzuordnung.

Der optionale [private Steuerlistener](../server/src/main/java/de/jadventure/facade/cluster/NodeControlServer.java)
verwendet eigene generierte Nachrichten über gegenseitiges TLS. Der
geprüfte Zertifikats-URI enthält den stabilen Peer-Namen. Eine begrenzte
Statusantwort überträgt Aktivierung und Bereitschaft der zugeordneten
Gebiete. Die Bestätigung bezieht sich auf eine bereits bezahlte Reise.
Der Zielknoten prüft beide exakten Zuordnungen und PostgreSQL-Sitzungen
unter der Metadatensperre. Lokale TLS-Eingabedateien bleiben außerhalb
von Datenbank und Protokoll.
[P269](ACCEPTANCE_de.md#p269-authentifizierte-knotensteuerung-prüfen)

[ClusterRuns](../server/src/main/java/de/jadventure/application/cluster/ClusterRuns.java)
verwendet dieselben PostgreSQL-Zuordnungen. Ein freigeschalteter Knoten
meldet Kapazität für private Durchläufe erst nach seinen festen öffentlichen
Zuordnungen und dem TLS-Listener. Starts und Gruppenreservierungen nutzen
die Metadatensperre. Ein lokaler Worker lädt die gespeicherte Instanz über
`WorldMaps`, bevor ihre reservierte Revision aktiv wird. Auch auf demselben
Knoten wird vor dem erneuten Laden die ManagedObjectReference des vorigen
Standes ungültig. Etappen, Tore,
Bindungen und Map-ID bleiben Attribute von `Instance` und `RunBook`. Eine
persönliche Übergabe bucht Figur, Reisebeleg, Laufindex und Platz unter den
ursprünglichen Zuständigkeiten von Quelle und Ziel gemeinsam. Der nächste
Kontobesuch beginnt auf dem aktuellen Zielknoten. Verbindungstickets
bleiben beim ausstellenden Knoten.
[P271](ACCEPTANCE_de.md#p271-private-durchläufe-im-verbund-prüfen)

[JADV-243](SPECIFICATION_de.md#v2-servergrundlage)

### Wartung und Profiltransfer

[JdbcClusterMaintenance](../server/src/main/java/de/jadventure/data/world/JdbcClusterMaintenance.java)
speichert den Wartungsbeginn anhand der PostgreSQL-Uhr. Dieselbe
Metadatensperre schützt Buchungen, Zuordnungen und Besitzprüfung.
Handel, Tausch und Ausgleich verwenden den gemeinsamen Commit für
Handelsbuchungen. Ankunft, Erstattung und Belegabfrage verwenden weiterhin die bestehenden
Journale und Abschlussregeln. Der Status prüft Knotensitzungen mit
Laufzeitsperre und unterscheidet offene Reisen sowie aktive und veraltete
Zuordnungen.

[JdbcClusterTransfer](../server/src/main/java/de/jadventure/data/world/JdbcClusterTransfer.java)
versiegelt Quellzuordnung und Attributzustand in einer Transaktion. Das Ziel
prüft beide verschiedenen Profil-IDs, die Inhaltskennung und den Gebietsumfang,
bevor es die Attribute kopiert und seine Zuordnung speichert. Die Zielrevision
übersteigt die lokale und die Quellrevision. Die Markierung an der Quelle
sperrt spätere Zuordnungen und Starts. Transfer- und Wartungsdaten liegen in
einem eigenen Metadatenbereich für Betreiber.
[P276](ACCEPTANCE_de.md#p276-wartung-und-wiederanlauf-im-verbund-prüfen)

## Offline-Freigabe und Magierwerkzeuge

[WorldPublication](../server/src/main/java/de/jadventure/application/world/authoring/WorldPublication.java)
prüft den Kandidaten gegen gespeicherten Spielzustand und lässt den Betreiber
eine vollständige Edition auswählen. Der Abgleich der drei Fassungen geschieht
vor der Freigabe. Geprüfte Weltdateien stehen unter einer Archivkennung.
Ein atomar ersetzter Zeiger wählt genau eine wirksame Fassung. Der
Dateiadapter verbindet ihre Definitionen mit dem getrennten Spielzustand.
Händler behalten die bereits gebuchten Bestände und Rückkaufsrechte.
Die aktuelle Edition liefert Händlerplatz und Tarife. Der Server hält die
gemeinsame Registry-Dateisperre beim Zugriff auf die wirksame Edition.

[WizardTools](../server/src/main/java/de/jadventure/application/world/WizardTools.java)
arbeitet unter der Sperre des konkreten Aufenthalts und des Bereichs.
Die WebSocket-Verbindung verwahrt je eine kurzlebige Vorschau. Die
Bestätigung prüft Rolle, Aufenthalt, Bereichsrevision und Ziel erneut.
Ein atomarer Speicherauftrag bucht Wirkung und Originalbeleg gemeinsam.
Der Server verwirft den veralteten Bereichszugriff, wenn die Buchung und
deren direkte Bestätigung ungewiss bleiben. Der Korrekturexport verwendet
Regionszellen, Minuten und Zähler.

Der native Kontoclient sendet generierte `WizardGround`-Anfragen und
empfängt `WizardGroundView` über die bestehende autorisierte Verbindung.
Die privilegierte Ansicht zeigt den aktuellen Bereich in einer eigenen
Kachelansicht. Die Projektion enthält Gelände und lose, unbesessene
Bodenstücke mit ihren freigegebenen Attributen. Eine vorbereitete
Operation bindet die gelesene Bereichsrevision und das genaue
ausgewählte Stück an den Vorschlag. Beim Erzeugen wird eine vorhandene
Vorlage aufgelöst und eine neue Stückidentität vergeben. Versetzen und
Vorlagenwechsel erhalten die Identität. Administratives Löschen
verwendet denselben Weg für Bodenobjekt-Änderung und Beleg. Der Snapshot
des aktuellen Bereichs trägt das Ergebnis und die Offline-Edition
liefert weiterhin die Map-Definitionen.
[JADV-241](SPECIFICATION_de.md#v2-servergrundlage) · [P249](ACCEPTANCE_de.md#p249-magierwerkzeuge-und-weltfreigabe-prüfen)

---

[English](ARCHITECTURE.md) · [Deutsch](ARCHITECTURE_de.md) · [Dokumentation](README_de.md)
