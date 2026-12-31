[English](ASSUMPTIONS.md) · [Deutsch](ASSUMPTIONS_de.md) · [Dokumentation](README_de.md)

# Annahmen

## Festlegungen der Umsetzung

**A-168.** Lokaler Listener auf `127.0.0.1:8790`.
Die Java-Generierung verwendet die Schemaquelle aus `protocol`.
[P212](ACCEPTANCE_de.md#p212-server-und-spielvertrag-prüfen)

**A-171.** Die Dateispeicherung verwendet ein beschreibbares Verzeichnis. Spielernamen sind nach sprachunabhängiger Kleinschreibung eindeutig und entsprechen der Adresssyntax. Ein anderer Name erhält eine andere Adresse. Die bisherige Datei bleibt unter ihrer ursprünglichen Adresse lesbar.
[P215](ACCEPTANCE_de.md#p215-spieler-json-rundlauf-prüfen)

**A-172 · Festlegung der Umsetzung.** Der Server nutzt eine Objektverwaltung.
Beim lokalen Dateispeicher schützt eine gemeinsame Sperre die
Wiederherstellung und Verzeichnisänderungen. Damit bleiben Abfrage, Freigabe
und Entladen auch dann konsistent, wenn Laden eine andere ID ergibt.
Unabhängige Ladevorgänge warten aufeinander. Falls sie parallel laufen
müssen, kann die Verwaltung intern je Adresse koordinieren, ohne die
ID-Schnittstelle zu ändern.
[P218](ACCEPTANCE_de.md#p218-verwaltete-objektreferenzen-prüfen)

**A-173 · Festlegung der Umsetzung.** Die Übungs-Map liegt als
mitgelieferter Attribut-Snapshot vor. Der Speicher verwendet ihn, wenn
keine Datei für ihre Map-ID vorhanden ist. Dadurch ist die erste Prüfung
ohne Editor oder Inhaltsimport möglich. Eine konfigurierte Datei liefert
nach dem Start die aktuelle Definition.
[P219](ACCEPTANCE_de.md#p219-bereichszustand-nach-einer-map-änderung-prüfen)

**A-174 · Festlegung der Umsetzung.** Beim Start des Listeners haben die
Weltdienste keine Aufgabe. CDI erzeugt sie, sobald eine Komponente sie
benötigt. Eine künftige Startaufgabe kann den benötigten Dienst
injizieren. P220 prüft den unabhängigen Start des Listeners und die
Auflösung der Abhängigkeiten.
[P220](ACCEPTANCE_de.md#p220-konstruktor-injection-prüfen)

**A-175 · Festlegung der Umsetzung.** Der Ork-Soldat im Beispiel startet
mit 30 Lebenspunkten. Der Wert macht den getrennten Zustand im Test
sichtbar. Eine Instanz besitzt die von ihr erzeugten NPCs und speichert
deren aktuellen Zustand in ihrem eigenen Snapshot. Eine offline
geänderte Vorlage setzt die Anfangswerte für später erzeugte NPCs.
[P221](ACCEPTANCE_de.md#p221-npc-vorlage-und-getrennte-instanzen-prüfen)

**A-176 · Festlegung der Umsetzung.** Die Beispielwache beginnt in
Zelle `(4, 2)` neben dem Nordtor. Diese Wahl hält die Wache und den
Durchgang für den Test unterscheidbar. Eine andere gültige Startzelle
lässt sich bei gestopptem Server in der Map-Definition eintragen.
Vorhandene Instanzen behalten ihre gespeicherte Zelle.
[P222](ACCEPTANCE_de.md#p222-npc-platzierungen-prüfen)

**A-177 · Festlegung der Umsetzung.** Der Einstieg `start` verwendet
weiterhin die vorhandene Startzelle. Jeder erneute Eintritt beginnt
einen eigenen Aufenthalt. Kann der Server den gespeicherten Standort
nicht verwenden, wählt der Aufrufer nach der Fehlermeldung einen
benannten Einstieg. P223 prüft den Standardeinstieg und die
Wiederherstellung, P225 die zusätzlichen Einträge.
[P223](ACCEPTANCE_de.md#p223-spielereintritt-und-wiederherstellung-prüfen) · [P225](ACCEPTANCE_de.md#p225-gelände-und-bereichstrennung-prüfen)

**A-178 · Festlegung der Umsetzung.** Das erste Verhalten gehört zur
Vorlage des Ork-Soldaten. Die Torwache zählt vom Server gelieferte
Beobachtungen eines geöffneten Tors bis zur konfigurierten Schwelle. Im
Beispiel machen zwei Beobachtungen den getrennten Zustand je Instanz
sichtbar. Ein geänderter Schwellwert lässt sich an neuen NPCs prüfen.
Eine registrierte Implementierung mit demselben Parameter- und
Zustandsvertrag kann die Reaktion neuer und vorhandener Wachen ändern.
P234 prüft beide Wege.
[P234](ACCEPTANCE_de.md#p234-registriertes-npc-verhalten-prüfen)

**A-180 · Festlegung der Umsetzung.** Für kleine Raster sucht der Dienst
die kürzeste Folge benachbarter Zellen in der Reihenfolge `+x`, `+y`,
`-x`, `-y`. Gehen verwendet 500 Millisekunden pro Schritt, Laufen 250.
Der Aufrufer liefert monotone Zeit. Verspätete Aufrufe holen keine
Zwischenschritte nach. Damit sind Reihenfolge und Fortschritt ohne
Hintergrundtakt überprüfbar. Blockiert eine neue Belegung den nächsten
Schritt, kann der Aufrufer ein neues Ziel anfordern. Später lassen sich
Zellwahl und Takt durch eine Geländesuche oder einen Servertakt ersetzen.
Die Umstellung betrifft den Laufzeitdienst und seine Tests. P224 prüft
Wegwahl, Dauer und Sperren.
Das Suchbudget von 16.384 Zellen begrenzt die Arbeit unter den
Laufzeitsperren. Der Aufrufer erhält `SEARCH_LIMIT` und kann ein näher
gelegenes Ziel versuchen.
[P224](ACCEPTANCE_de.md#p224-serverseitige-bewegung-prüfen)

**A-179 · Festlegung der Umsetzung.** Die Vorschau verwendet die vorhandene
prozedurale Miniatur mit einem lokalen synthetischen Rahmen. So bleiben
der generierte Vertrag, Darstellung und Kameraeingabe ohne Konto- oder
Weltspeicher reproduzierbar. Eine servergestützte Ansicht kann bestätigte
Positionen über einen Clientadapter übernehmen. Der Beispielrahmen bleibt
beim Anschluss dieses Adapters für Desktop-Prüfungen verwendbar.
[P229](ACCEPTANCE_de.md#p229-v1-desktop-vorschau-prüfen)

**A-181 · Festlegung der Umsetzung.** Kartenautoren können begehbares
und gesperrtes Gelände zeilenweise beschreiben. Explizites Gelände
hält ausschließlich vorhandene Chunks. Eine fehlende Seite gibt
keine Zelle frei. Bestehende Maps behalten ohne Geländeattribut ihre
implizite Grundfläche. Das unterstützt vorhandene Definitionen und
erlaubt Prüfungen ohne asynchrone Ladevorgänge. Eine spätere
aufrufgesteuerte Bereitstellung müsste Zugriff und Speicherung
ergänzen und dieselbe Sperre für fehlendes Gelände bewahren. Die Schutzprüfung betrachtet das geradlinige Segment zwischen den
Zellmitten. Bereits eine Berührung des Rechteckrandes sperrt eine Aktion.
Eine spätere Geschossprüfung kann weitere Geometrie entlang dieses
Weges berücksichtigen. P225 prüft beide Grenzen und den
unabhängigen Fortschritt zweier Bereiche.
[P225](ACCEPTANCE_de.md#p225-gelände-und-bereichstrennung-prüfen)

**A-182 · Festlegung der Umsetzung.** Der Serveraufrufer gibt die
UTC-Zeit vor und prüft fällige Fundstellen ausdrücklich. Dadurch lassen
sich Pausen und Neustarts ohne Scheduler testen. Beim Entnehmen eines
Stücks wird die Ersatz-UUID reserviert, damit derselbe wartende Snapshot
dieselbe Stück-ID ergibt. Ein Scheduler kann später denselben Dienst mit
der Serveruhr aufrufen.
[P226](ACCEPTANCE_de.md#p226-bodenstücke-und-nachschub-prüfen)

**A-184 · Festlegung der Umsetzung.** Weltordner deklarieren Definitionen
und Medien in `World.json`. Die UUID bleibt bei der Definition, während
sich ihre typisierte Serveradresse ändern kann. Eine gleichartige
Elternvorlage liefert Standardattribute. Ein vollständiger Pakettransfer
besteht aus allen deklarierten Abhängigkeiten einschließlich der
Elternvorlagen. Konflikte verhindern den Import, bevor ein neues
Zielverzeichnis erscheint. Daten und Mediennachweise werden lokal geprüft.
Übernahme und Weitergabe richten sich weiterhin nach dem Rechteentscheid.
[P246](ACCEPTANCE_de.md#p246-offline-weltordner-prüfen)

**A-183 · Festlegung der Umsetzung.** Der Besitzdienst verwendet eine
Datei mit den vollständigen betroffenen Snapshots für einen lokalen
Serverprozess. Der Store schreibt und synchronisiert zuerst eine
temporäre Datei und ersetzt den gemeinsamen Stand atomar. So können
Beleg, Spieler und Boden nach einem Prozessneustart gemeinsam gelesen
werden. Ein späterer Backend-Wechsel braucht dieselbe Versionsprüfung
und atomare Grenze. Die Aufnahme reicht über eine Zellkante. Für neue
Stücke gelten 40 reguläre Plätze, 25.000 Gramm samt Ausrüstung und
80 persönliche Lagerplätze außerhalb der Traglast. Generische
Altinventareinträge zählen als Plätze. Da ihre Snapshots keine
Masse enthalten, tragen sie null Gramm zur Last bei. Die Lageraktion
verwendet den aktuellen Aufenthalt. Abgelegte Stücke können sofort
erneut aufgenommen werden. Zusätzliche Regeln für Taschen,
Lagerkontakte und Schutzfristen können diese Buchung später nutzen.
P227 prüft den atomaren Speicherweg und die festen Grenzen.
[P227](ACCEPTANCE_de.md#p227-besitzbuchung-prüfen)

**A-186 · Umsetzungsentscheidung.** Die Fundwiese nutzt die fest benannten
lokalen Profile Robin und Mira in einem eigenen Snapshot-Verzeichnis.
Der separate Demo-Pfad nutzt die generierten V3-Nachrichten mit
eigenem kleinem Sitzungsvertrag. Beide sehen die ganze Fundwiese.
Konten, Passwörter, allgemeine Sichtregeln und laufender Nachschub
sind in diesem Ablauf ausgesetzt. Die reguläre Nachschub-API bleibt
für andere Serveraufrufer verfügbar.
[P230](ACCEPTANCE_de.md#p230-zwei-lokale-desktopprofile-prüfen)

**A-187 · Umsetzungsentscheidung.** Der Serveraufrufer treibt jeden aktiven
Kampfbereich nach einer gemeinsamen Uhr im 50-ms-Raster. Übungsfiguren
haben 30 Leben und 12 Energie. Faust, Schwert, Zweihänder, Schildblock,
Heilung und Heilkanal sind fest registriert. Der Ork antwortet aus Reichweite
und erhält Bedrohung durch ausgelöste Treffer. Der persönliche Nachlauf
endet fünf Schritte nach der letzten rechtmäßigen schädlichen Auslösung.
Das liefert eine wiederholbare Probe ohne Hintergrundtakt und ermöglicht
später andere Profile. Ein Laufzeitwechsel beendet vorbereitete Aktionen,
Ausrüstungsbindungen, Belege, Blockfristen, Bedrohung, Nachlauf und Angebote.
Spielerressourcen und NPC-Leben folgen dem normalen Attribut-Snapshot.
Eine spätere Wiederaufnahme aktiver Kämpfe benötigt dauerhaft gespeicherte
Uhrgrenzen, Phasenbelege und eine gemeinsame Transaktion für betroffene
Snapshots. [P236](ACCEPTANCE_de.md#p236-kampfschritte-prüfen)

**A-188 · Festlegung der Umsetzung.** Der lokale Kontomodus und die Vorführung mit festen Profilen belegen dieselbe Fundwiese. Der Server aktiviert pro Prozess höchstens einen der beiden Modi. Betreibe den Kontomodus mit einem eigenen privaten Snapshot-Verzeichnis. Konto- und Figurenverwaltung verwenden das bestehende JSON-Speicherverfahren. Die Sitzung zwischen Browser oder Client und Server sowie das Zeitfenster für den Verbindungswechsel gelten pro Serverprozess.
Figurenlöschung mit offenen Händlerzustellungen und die Haltezeit für Figuren im Kampf erfordern zusätzliche Lebenszyklusregeln.
[P231](ACCEPTANCE_de.md#p231-lokale-konten-und-sitzungen-prüfen)

**A-189 · Umsetzungsentscheidung.** Eine persönliche Freigabe verwendet
den aktuell bestätigten Mittelpunkt eines Einmeterfelds. Bei Sehstärke
100 reichen Gelände- und Figurenprüfung bis 30 m. Figuren werden
ab 75 Prozent der Reichweite als Erscheinung und ab 40 Prozent mit
Identität nach innen erkannt. Ausgewählte Ziele und Bodenstücke
verwenden an die Beobachtung gebundene Kennungen. Das Fenster umfasst
96 × 96 Felder. Beide Kartenachsen können bis zu 32.768 Felder
enthalten. Ältere Karten außerhalb dieses Protokollformats erhalten
eine explizite Diagnose für diese Ansicht. Die stabile Erinnerung
liegt getrennt von Besitz und Bereichszustand in
`exploration~<kennung>.json` im konfigurierten Snapshot-Verzeichnis.
Die Desktopkarte nutzt das freigegebene Fenster ohne eigene
Kartenanfragen oder eigenen Cache. Für bekannte Zellen außerhalb dieses
Fensters wäre ein getrennter Lesevertrag erforderlich. P232 prüft die
aktuelle Grenze.
[P232](ACCEPTANCE_de.md#p232-persönliche-sicht-und-neuabgleich-prüfen)

**A-190 · Umsetzungsentscheidung.** Reviere und Reichweiten verwenden kardinale
Rasterdistanzen. Die Nahgrenze beträgt zwei Zellen. Ein registriertes aggressives
Profil darf innerhalb von drei Zellen selbst aktiv werden und nutzt seine
konfigurierte Sicht zur Verfolgung. Rudelhilfe reicht fünf Zellen weit.
Provokation dauert zwei Sekunden. Ruhe nach Rückkehr oder Wiederkehr dauert drei
Sekunden. Verlassen alle Spieler den Bereich, führt der autorisierte
Area-Aufruf die Simulation weiter. Feste Wiederkehr verwendet eine UTC-Frist.
Jagdgebiete fassen die Reviere ihrer gleich benannten Platzierungen zusammen,
und es zählen gültige Angriffe der letzten 20 Simulationssekunden. Der
Aufrufer liefert bereits bestätigte Gruppenzuordnungen. Stufen werden einmal
je Nachfolger-ID aus dem Platzierungsintervall bestimmt. Vollständige V1-Wertebudgets, vertikale Navigation und Teleportkorrektur
brauchen eigene Produktentscheidungen und Nachweise. A-210 beschreibt
die aktuelle synchronisierte Darstellung.
[P235](ACCEPTANCE_de.md#p235-npc-verhalten-und-wiederkehr-prüfen)

**A-210 · Umsetzungsentscheidung.** Die vorhandene 50-ms-Gebietsuhr
verankert Bewegung und bestätigte Kampfdarstellung. Der Desktop
verwendet prozedurale Transformationen und spielt die freigegebene
Pose zwischen Meldungen weiter. Der Phasenstart gilt für das geladene
Gebiet. Vorhandene Snapshots bleiben lesbar und später hinzukommende
Beobachter verwenden dieselbe Uhr. Ein Sichtentzug beendet die
Wiedergabe. Eine eigene Clip-Zeitleiste oder ein gespeicherter
Wiedergabezeitpunkt bräuchte eine Entscheidung zu Daten und Medien.
P233 prüft den Paketclient und die kontrollierten Freigaben.
[P233](ACCEPTANCE_de.md#p233-den-nativen-kontoclient-prüfen)

**A-191 · Umsetzungsentscheidung.** Die Bestätigung eines Siegs verwendet
die UUID des besiegten Exemplars. Der Attributspeicher bucht den
Bereichsstand und die persönlichen Ergebnisse gemeinsam. Ein vorgemerkter
Sieg kann mit dem Bereich gespeichert werden. Die Abholung verwendet die
normale Besitzversion und ihren Auftragsbeleg. Der erste Beutefall nutzt
die registrierte Ork-Tabelle und gewöhnliche Ansprüche mit sieben Tagen
Frist. Die Umgebung liefert kontrollierte Zeit und bei der Probe feste
Würfe. Erhaltene Erfahrung und Ansprüche gehören zur stabilen Figuren-ID.
[P237](ACCEPTANCE_de.md#p237-persönliche-beute-prüfen)

**A-192 · Festlegung der Umsetzung.** Ein öffentlicher Autorenausgang bucht eine kostenlose, ausdrückliche Reise von der Ausgangszelle. Zutritt und Ankunft verwenden das gemeinsame Zellmodell. Ein versioniertes Reisejournal pro Figur verwendet denselben atomaren Snapshot-Batch wie die Spielerposition. Die Zusage gilt für den lokalen Attributspeicher und den Prozessneustart. Die erste bestätigte Sicht wird im lokalen Protokoll durch den ersten Frame-Abruf mit der neuen Besuchsfreigabe belegt. Preise, vorübergehende Werkstattverpflichtungen und gruppengebundene Ausgänge erfordern eigene Regeln.
[P240](ACCEPTANCE_de.md#p240-öffentliche-übergänge-prüfen)

**A-193 · Umsetzungsentscheidung.** Der erste Handelsablauf verwendet
endlichen Bestand bei registrierten NPC-Platzierungen, ganze Stücke
und feste Einheitstarife in kleinsten Währungseinheiten. Wallet, Markt,
Beleg und die einmalig speicherbare Zuordnung von Vorschlag zu Auftrag
sind eigene Attributobjekte. Aktive Angebote und Zustimmungen
bleiben an die laufenden Aufenthalte gebunden. Ein Neustart erhält
bestätigte Buchungen und die absolute Rückkaufsfrist, eröffnet aber
keinen alten Vorschau- oder Tauschvorgang. Der Tausch nutzt denselben
lokalen atomaren Speichervertrag wie Besitzbuchungen.
[P242](ACCEPTANCE_de.md#p242-handel-und-tausch-prüfen)

**A-194 · Festlegung der Umsetzung.** Der Desktop zeichnet Figuren und
Ausrüstung mit eigener prozeduraler Geometrie. Die wählbaren Körperformen
sind männlich und weiblich. Die bisherige Standardform bleibt männlich.
Der Host erzeugt den Textatlas im Arbeitsspeicher. Die Werkzeuganordnung
gilt je Loopback-Server und Figuren-UUID. Der Ausrüstungskatalog verwendet
prozedurale Grundformen und lokale Farben. Gespeicherte Vorlagen-IDs
bestimmen die freigegebene Form. Stiefel, Reisemantel und Robe behalten
die bisherige Materialkategorie. Beim ausdrücklichen Anlegen belegt
jedes Stück einen eigenen Körperplatz und behält seine Werte. So bleiben
alte Inventare verwendbar und separate Mediendateien entfallen.
Damit nutzt die Oberfläche die
vorhandenen persönlichen Daten und Bibliotheken des Pakets. Autorierte
Modelle, Animationsclips und weitere Werkzeuge benötigen weitere
Produktdaten und getrennt geprüfte Medien. Die Paketprobe nutzt die
Konto- und Sichtwege. Die Liveprobe für SDL und GPU steht offen.
[P233](ACCEPTANCE_de.md#p233-den-nativen-kontoclient-prüfen)

**A-196 · Festlegung der Umsetzung.** Gruppen, Einladungen, Positionsfreigaben und Chat leben im lokalen Serverprozess. Ein Client fragt die Gruppenansicht und wartende Meldungen über denselben autorisierten Besuch ab. Angebote laufen nach 60 Sekunden ab. Geöffnete Chat-Eingänge halten höchstens 16 Meldungen. Ignorierte vollständige Namen bleiben als private Einstellung dauerhaft erhalten. Lokale Sprache erfordert die persönliche Identifikation des Sprechers innerhalb der Höchstreichweite von 20 Metern. Im aktuellen Sichtprofil bedeutet dies höchstens zwölf Meter. Gemeinsame Hinweise zeigen eine ausdrücklich freigegebene Zelle derselben Area ohne Geländedaten.

Der Desktop plant Sozialabfragen im Abstand von 250 Millisekunden
auf seinem Konto-Worker. Er hält pro Besuch höchstens 64 bereits
zugestellte Meldungen im Speicher und begrenzt die Warteschlange für
Sozialaufträge. Die bestehenden Anfragen und Antworten reichen so für
aktuelle Angebote und Chatmeldungen. Ein Push-Verfahren oder ein
dauerhafter Chatverlauf würde Änderungen an Protokoll und Lebenszyklus
erfordern. Vorhandene Profile behalten ihre bisherige Anordnung.
Die neuen Vorgaben gelten für neu angelegte oder zurückgesetzte
Profile. P239 prüft den sozialen Ablauf am Desktop.

[P239](ACCEPTANCE_de.md#p239-gruppen-und-chat-prüfen)

**A-195 · Umsetzungsentscheidung.** Der Einstieg nutzt ein je Klasse
registriertes Startpaket. Aktuelle Ausrüstung und Ausbildungswege
erhalten getrennte Attributfelder. Die Ausbildung nutzt je laufendem
Aufenthalt ein getrenntes, befristetes Kursgerät am Ausbilder.
Die Übung bucht keine Weltbeute und keine Erfahrung. Eine neue Figur
beginnt mit null Kupfer. Die Klassenwahl erhält ein bereits bestätigtes
Guthaben einer Bestandsfigur. Die freigegebenen
Vorräte, Grundtechniken und Kurse bilden das Einstiegsprofil. Die
vollständigen Waffenphasen, Klassenaktionen und Gegenstandsplätze
benötigen die jeweiligen Kampf- und Inventarregeln.
[P238](ACCEPTANCE_de.md#p238-klassen-und-ausbildung-prüfen)

**A-198 · Umsetzungsentscheidung.** Eine Questfassung enthält ein festes
Siegesziel, eine Rufbedingung, Lohn und einen privaten Führungspunkt. Der
gespeicherte Durchlauf hält diese vollständige Fassung. Die übliche
Siegesbuchung verbucht wirksame persönliche Beiträge und Questnachweise
gemeinsam. Die bestehende Erfahrungssumme erhält den Questlohn zusammen
mit dem Abschlussbeleg und Ruf. So bleiben Wiederanlauf und Wiederholung
auf derselben Speichergrenze. Inventarlieferungen und
verknüpfte Quests folgen A-200. Änderungen der Gruppenmitgliedschaft
folgen den bestätigten Beitragsregeln. Ein späterer Wechsel des
Zielmodells muss alte eingebettete Fassungen weiter lesen können.

Der Desktop öffnet die drei Questwerkzeuge auf Wunsch und erhält
vorhandene Anordnungen. Er hält die letzte Bestätigungs-ID desselben
Profils als Hilfe zur Belegsuche im Arbeitsspeicher. Nach einem
vollständigen Clientneustart kann die notierte ID erneut eingegeben werden.

[P244](ACCEPTANCE_de.md#p244-persönliche-quests-prüfen)

**A-204 · Festlegung der Umsetzung.** Klassenlose Bestandsfiguren
behalten 25.000 Gramm als normale Tragkraft. Klassenfiguren
verwenden 10.000 Gramm plus 2.000 Gramm je wirksamem Stärkepunkt. Die V1-Traglaststufen
verwenden den bestehenden V2-Takt. Ein Bewegungsauftrag kann warten,
bis Gewicht oder Stärke wieder einen Schritt erlauben. Ein
Lagerkontakt auf der Map dient zunächst auch zum Speichern persönlicher
Ausrüstungssätze. Eine autorisierte Dienstrolle kann den Kontakt
später ohne Änderung vorhandener Inventare oder Ablagen ersetzen.
Ein benannter Satz darf kompatible zusätzliche Ausrüstung behalten.
Die Regeln für Tasche, Tragepack und Köcher verwenden die bestätigten
Stückarten und UUIDs.
Der Desktop speichert zwölf Ausrüstungskurzbefehle je registriertem
lokalem Server und Figur. Ein bestätigtes Stück lässt sich über seine
UUID oder über seine ausgewählte Vorlage binden. Kurzbefehle gelten
für anlegbare getragene Stücke. Verlustaufträge bleiben mit ihrer
Bestätigung im Taschenwerkzeug.
[P253](ACCEPTANCE_de.md#p253-traglast-lager-und-ablageschutz-prüfen)

**A-206 · Umsetzungsentscheidung.** Der lokale Speicher bestätigt Kontoregister, Löschbeleg und dauerhaft gesperrte private Snapshot-Adressen in einer atomaren Datei. Alte Einzeldateien können im Snapshot-Verzeichnis und in Sicherungen physisch erhalten sein. Die Sperrmarke hat beim Lesen und Schreiben Vorrang. Geteilte Handels- und Gebietsbelege behalten ihre ursprüngliche Bedeutung. Sitzungsbereinigung läuft für den exakten Aufenthalt im laufenden Prozess. Ein Prozessneustart erfordert eine neue Anmeldung und verwendet den zuletzt erfolgreich gespeicherten Zustand.
[P255](ACCEPTANCE_de.md#p255-figurenlöschung-und-sitzungsbereinigung-prüfen)

**A-199 · Umsetzungsentscheidung.** Der Werkstattpfad prüft eine offline definierte Station und eine reservierte Einheit. Das lineare Startprofil speichert Stufe, Qualität, Slot, Vorlage, Revision, Budget und Verteilung beim Stück. Verbesserung und Sockel bleiben getrennt. Zurückgewonnene Mengen liegen unter den bestätigten Materialien. Pro Figurname zählt ausschließlich der durch Spieler-ID adressierte Werkstattstand.
[P243](ACCEPTANCE_de.md#p243-handwerk-und-wertebudget-prüfen)

**A-197 · Umsetzungsentscheidung.** Eine private Map bleibt eine einzige
offline gepflegte Definition. Das versionierte `RunBook` speichert
gültige Bindungen, Plätze, Fristen, bestätigte Platzierungsschlüssel und
endgültige Marker getrennt von der geladenen Instanz. Ein weiterhin
besetzter Platz erhält einen fünfsekündlich geprüften, bei Bedarf
verlängerten 30-Sekunden-Zeitrahmen. Trennung setzt die normale
Wiederverbindungsfrist. Diese Aufteilung bewahrt beim Wiederanlauf die
zuletzt bestätigten Daten auch ohne Gruppe. Türen und Helfer gehören zum
Instanz-Snapshot. Die Etappenbuchung nutzt die bestehende persönliche
Beute mit ihrer üblichen Anspruchsfrist. Andere Zielformen,
Beschwörungsketten und eigene Qualitäts- oder Fristmodelle brauchen
zusätzliche Regeln. Ein Wechsel des Speicherformats muss bestehende
Endmarker und Belege erhalten.

[P241](ACCEPTANCE_de.md#p241-private-durchläufe-prüfen)

**A-201 · Umsetzungsentscheidung.** Der Offline-Editor verwendet dieselbe
V2-Attributstruktur wie der Server und legt geprüfte Projektausgaben in einem
getrennten Ordner ab. Die Terminalansicht zeigt die Geländezeichen, IDs und
wirksamen Werte. Eine native Autorenoberfläche bräuchte eigene Bedienung und
Darstellungsprüfung. Ein zeitlich begrenzter Kampfbericht ist ein vergleichbarer
Vertikalschnitt für die fünf V2-Klassen. Er verwendet den gewählten Waffenentwurf
und die tatsächliche Gegnereinstellung. Die Referenzwerte sind ein eigenes
V2-Profil. Änderungen an den Profilformeln müssen die Wiederholbarkeit und die
Lesbarkeit bereits gespeicherter Exemplare neu prüfen.

[P247](ACCEPTANCE_de.md#p247-den-welteditor-und-die-isolierte-spielprobe-prüfen)

**A-208 · Umsetzungsentscheidung.** Einzelserver verwenden eine SQL-Zeile
pro Speicheradresse und eine kurze Transaktion für Mehrfachbuchungen. H2
öffnet eine lokale Datei, PostgreSQL vergibt eine exklusive laufende
Sitzung. Ein begrenzter Agroal-Pool wird beim Serverende geschlossen.
Die Compose-Datei betreibt nur die Datenbank. Das Paket startet auf dem
Host und verwendet dieselbe Loopback-Grenze wie das Dateiprofil.
Autorenmedien bleiben im geprüften Offline-Ordner. Die Sicherung enthält
die bestätigten Attributwurzeln und die Inhaltskennung.
[P250](ACCEPTANCE_de.md#p250-datenbankprofile-und-sicherung-prüfen)

**A-205 · Festlegung der Umsetzung.** Der Kontodienst führt einen
geordneten 50-ms-Takt mit bestätigter Gruppenzuordnung. Die bestätigte
Karrierestufe liefert den Faktor einer klassifizierten Figur. Eine
klassenlose Figur behält den neutralen Faktor. Köcher haben in
Besitzreihenfolge Vorrang vor losen passenden Stapeln. Pfeilkosten und
Originalbeleg gehen in dieselbe versionierte Figurenbuchung. Die
Wiederherstellungsaura hat sechs mögliche Impulse im Abstand von 100 ms
auf der Wanduhr und eine Sekunde persönliche Abklingzeit. Verschiedene
Quellen unterdrücken einander innerhalb derselben Familie nach Stärke,
Startzeit und ursprünglichem Auftrag. Aktive Waffenphasen, Erholung und
vorübergehende Abklingzeiten gehören zur laufenden Serverinstanz.
Der Desktop hält die zwölf letzten Rückmeldungen der aktuellen
persönlichen Sicht. Nach Neuabgleich beginnt die Liste leer.
Die Filter unterscheiden bestätigte Auslösungen von Schaden und Heilung.

Ein zur monotonen Laufzeituhr verankerter Wandzeitpunkt bleibt beim Nachholen erhalten. Geländehöhen sind dünn besetzte Map-Attribute und beginnen bei Null. Bewertete Ausrüstung wirkt über den Attributgraph auf Angriff, Kritchance und physische Abwehr. Dauerhafte Klassenentwicklung bestimmt die ursprünglichen Maxima. Die Referenz für kombinierte Kosten nutzt sechs Einheiten Technikvorrat, drei nichttödliche LP und vierzig Schritte Abklingzeit.

[P254](ACCEPTANCE_de.md#p254-waffenphasen-und-effekte-prüfen)

**A-200 · Umsetzungsentscheidung.** Die Referenzgebiete sind mit eigenen
V2-Attributdefinitionen und eigenen Dialogtexten gebündelt. Die beiden
Siedlungsmärkte starten mit einer endlichen Schildmenge und geprüftem
Fellankauf. Die Questfassung kann einen anderen Empfänger, das ursprünglich
beanspruchte Lieferstück und Voraussetzungen für die Freigabe benennen.
Die bestätigte Questlieferung benutzt denselben atomaren Snapshot wie
Besitz und Lohn. Gespeicherte Siege vor der getrennten Erfassung der
Questzeugen leiten diese aus ihren damaligen Beuteempfängern ab.

[P245](ACCEPTANCE_de.md#p245-referenzwelten-prüfen)

**A-209 · Umsetzungsentscheidung.** Der Verbundmodus verwendet gemeinsam
genutztes PostgreSQL und ausdrücklich zugewiesene Bereiche. Der Betreiber
prüft die Zuordnungsrevision und weist den Bereich gezielt neu zu. Aus einer
fehlenden Prozessmeldung allein entsteht kein neuer Besitzer. Die
Schreibprüfung vergleicht Revisions- und Aktivierungsidentität beim SQL-Commit
und verwendet die PostgreSQL-Sitzung mit dem Schreibrecht. Ein vorbereiteter
Verbundspeicher verlangt den Verbundmodus. Eine bestätigte Verbundreise kostet
ein Kupfer. Die Reservierung gegenüber anderen Reisebuchungen gilt 30 Sekunden.
Die Figur kann vor Ablauf von 60 Sekunden am Ziel eintreten und ab 60 Sekunden
bei Eintritt an der Quelle einmal ihre Abbuchung zurückerhalten. Die Datenbankuhr
entscheidet über beide Fristen. Die Ankunft verwendet ein geprüftes freies Feld
im selben Gebiet. Jede offene Reise muss vor der Sicherung abgeschlossen sein.

[P251](ACCEPTANCE_de.md#p251-mehrserverbetrieb-mit-postgresql-prüfen)

**A-203 · Umsetzungsentscheidung.** Eine explizit konfigurierte
Datei-Freigabe verwendet getrennte Registry- und Snapshot-Verzeichnisse.
Der Server hält die Registry-Sperre, solange er ihre Edition benutzt.
Die Kennung einer Archivfassung bleibt stabil. Jede Auswahl oder Rücknahme
bekommt einen neuen Aktivierungsschlüssel. Die Standort-, Etappen- und
Bestandsprüfung liest aktuelle V2-Spielstände. Der Konverter bildet in
Format 1 einmetrige Karten, einheitliche Geländeparameter und benannte
Punkte höchstens einer öffentlichen Ebene je Karte ab. Andere Quelldateien
und unvereinbare Merkmale werden mit dem betreffenden Pfad gemeldet.
[JADV-241](SPECIFICATION_de.md#v2-servergrundlage) · [P249](ACCEPTANCE_de.md#p249-magierwerkzeuge-und-weltfreigabe-prüfen)

**A-211 · Umsetzungsentscheidung.** V2 verteilt die geprüften V1-Exporte
im Clientpaket und behält die V2-Grundformen als Ersatz. Die Garderobe
verwendet `base`, `ranger` oder `knight` nach Körper und Klasse.
Die Gestaltung kann im Client geändert werden. Spielstände brauchen
dafür keine eigenen Kleidungsfelder. Kartenautoren setzen Bauteile auf
Einmeterzellen und können ein Türblatt an ein bereits definiertes Tor
derselben Zelle binden. Karten speichern Kennungen und Vierteldrehungen.
Ein Wechsel der Modellquelle erfordert einen neuen Clientbau und eine
erneute Rechteprüfung. [P257](ACCEPTANCE_de.md#p257-originalmodelle-und-hofbaukasten-prüfen)

**A-212 · Implementierungsentscheidung.** Die Site hat ein eigenes
Maven-Profil. Der erzeugte Dokumentationsbaum aller Module liegt zur
lokalen Nutzung gemeinsam unter `target/site`. Die Modulseiten verlinken
getrennte API- und Testreferenzen. Alternativ wäre ein separater
HTML-Build möglich. Die Berichte können ohne Änderungen an Java-Quellen
oder Anwendungsartefakten ersetzt werden. P258 prüft die Ausgabe.

**A-213 · Umsetzungsentscheidung.** Der Desktop bietet das optionale
Drahtmerkmal 8 auf derselben Verbindung wie die Kontoaufträge an. Mit
einer ausstehenden Beobachtung pro freigegebener Sicht kann der Worker
Änderungen zusammenfassen und Platz für Auftragsantworten lassen.
Ohne beidseitiges Angebot gilt das bisherige Abfrageprofil.
[P259](ACCEPTANCE_de.md#p259-serverseitig-zugestellte-persönliche-sichten-prüfen)

**A-218 · Implementierungsentscheidung.** Bewegungsszenarien liegen
im lokalen Weltordner-Werkzeug. Beide Fälle nutzen den generierten
Bewegungsauftrag, einen eigenen Speicher im Arbeitsspeicher, einen
festen Zeitursprung und den angegebenen Seed für Laufzeitidentitäten.
So sind bestätigte Zellen wiederholbar und der reguläre Kontodienst
bleibt unabhängig. Eine weitere lokale Bedienung kann die
Ausgabe verwenden, ohne den Bewegungsdienst zu ändern. P264 prüft
beide Fälle.

**A-217 · Festlegung der Umsetzung.** Die Waffenkönnen-Attribute der Spielfigur
speichern gesteigerte Werte und die Kennungen ihrer ursprünglichen Aufträge.
Eine aktive Sitzungsübernahme behält den letzten Stand im Speicher. Beim
Verlassen, Reisen oder bei einer Buchung erfasst der nächste erfolgreich
gespeicherte Spielersnapshot diesen Stand. Nach einem Neustart stellt der
Server das Waffenkönnen aus diesem Snapshot wieder her.
Die private Sicht leitet die verfügbaren Bindungen aus bestätigten Quellen und
Rängen ab. Zwei Schnellplätze gelten für den jeweiligen Aufenthalt. F1 bis
F12 bedienen weiterhin die Ausrüstungsbefehle.
[P263](ACCEPTANCE_de.md#p263-waffenübung-und-ranggebundene-schnellplätze-prüfen)

**A-215 · Umsetzungsentscheidung.** Die 30-Sekunden-Frist des Desktops beginnt
beim ersten lokal erkannten Verbindungsverlust. Nach jedem ausgehandelten
READY gilt dieselbe monotone Frist. Der Server entscheidet unabhängig,
ob die ursprüngliche Freigabe noch wiederaufgenommen werden kann. Der
Desktop wiederholt fehlgeschlagene Verbindungsversuche vor dem Senden des
Tickets sowie eine vom Server ausdrücklich als vorübergehend gemeldete
Störung innerhalb derselben Frist. Nach der ersten ausdrücklichen Ablehnung
folgt ein weiterer Versuch, falls die vorherige Trennung am Server noch
nicht verarbeitet ist. Der Account-Worker erfasst die Zeit der zugeordneten
Antwort. Nach verzögerter Darstellung übernimmt der Desktop auch später
eine fristgerecht eingegangene Antwort. Eine Antwort ab Fristende oder
Antwortverlust führt zurück zur Anmeldung.
[P261](ACCEPTANCE_de.md#p261-konto-und-sitzungswiederaufnahme-am-desktop-prüfen)

**A-216 · Umsetzungsentscheidung.** Definitionsreiter verwenden denselben
geprüften Projektentwurf. Die Budgetverteilung verteilt ganze Punkte in
stabiler Reihenfolge auf entsperrte Achsen. Durch weitere Sperren bestimmt
der Autor, welche Achsen die übrigen Punkte übernehmen. Ein anderer
Verteilalgorithmus könnte Vorschläge austauschen und das geprüfte
Budgetformat und den Export beibehalten. Die Tierprobe startet in einem
eigenen nativen Prozess mit dem gewöhnlichen Clientpaket.
[P262](ACCEPTANCE_de.md#p262-grafische-definitionen-und-balancing-prüfen)

**A-220 · Festlegung der Umsetzung.** Feldkanäle verwenden die beim ersten
Puls bestätigte Zielzelle während des gesamten ursprünglichen Kanals. Die
aktuelle Figuren- und Gebietsfreigabe gilt pro Puls. Figurenauren bleiben
tragbar. Eine persönliche Stabaura bleibt am genauen nutzbaren Stück
gebunden. Bestehende Aurasnapshots sind weiterhin Figurenquellen.
[P266](ACCEPTANCE_de.md#p266-felder-lebensraub-und-auraquellen-prüfen)

**A-221 · Umsetzungsentscheidung.** Eine Sammlung bucht nach zwei
Sekunden an einem geprüften benannten Kontakt eine Einheit. Der Schlüssel
der Sammelstelle bindet ihren Restbestand über Neustarts. Erneuerbare
Quellen würden einen gespeicherten Nachschubtermin brauchen. Eine Serie
bindet höchstens 100 Schmiedeeinheiten an Rezept und Werkzeug der ersten
gültigen Vorbereitung. Jede Zahlung lehrt bis zur eingestellten Grenze
ein Zehntel. Ein älterer Stand oberhalb der Grenze bleibt erhalten.
[P267](ACCEPTANCE_de.md#p267-sammelstellen-und-schmiedeserien-prüfen)

**A-219 · Festlegung der Umsetzung.** Eine Fraktionsbedingung liest den
bestätigten Ruf und den unabhängigen Mitgliedsrang aus Sicht des Kontakts.
Preiskategorien liefern geprüfte absolute Beträge. Ein Wechsel der Kategorie
am selben Markt darf für dieselbe Vorlage keinen Gewinn erzeugen. Ein
geschützter NPC meldet einen erkannten wirksamen Anlass je Begegnung einmal.
Bei einem statischen NPC trennt eine zehnsekündige Ruhezeit zwei Begegnungen. Der bestätigte
Vorfall bleibt auch nach Ablauf oder Ausgleich im Buch des Eigentümers.
[P265](ACCEPTANCE_de.md#p265-fraktionsbedingungen-preise-und-ausgleich-prüfen)

**A-223 · Festlegung der Umsetzung.** Der private Listener bestätigt am
Ziel den bereits durch die bezahlte Abreise gebuchten Platz. Zelle und
Frist gehören zur ursprünglichen Reise. Der wiederholbare Beleg speichert
beide exakten Zuordnungen. Lokale Zertifikate und der PostgreSQL-Nachweis
der ursprünglichen Sitzung prüfen Peer-Identität und Schreibzuständigkeit
getrennt.
[P269](ACCEPTANCE_de.md#p269-authentifizierte-knotensteuerung-prüfen)

**A-222 · Umsetzungsentscheidung.** Drei portable Archive enthalten die
vollständige Temurin-Laufzeit des Herstellers. Die Archive für macOS und
Linux erhalten Ausführungsrechte. Windows verwendet ein ZIP-Archiv mit
Kommando-Starter. Der Bau prüft die festgelegten Originalarchive. Die
Starter finden Java relativ zum entpackten Paket. Der lokale Doppelstart
verwaltet seinen Server, seine Kindfenster und die temporären Profile.
Der Linux-Client verwendet unter SDL ein X11- oder Wayland-Backend.
[P268](ACCEPTANCE_de.md#p268-portable-desktop-pakete-prüfen)

**A-226 · Festlegung der Umsetzung.** Die Quellmap enthält die lokalen
Reisebedingungen. Die Vorschau bindet den bei der Belegungsprüfung gewählten
benannten Einstieg. Fällt dieser aus, fordert die Figur eine neue Vorschau an.
Preis und vorheriger Aufenthalt gehören zum Originalbeleg, den der Server
mit Ziel und Geldbörse speichert. [P272](ACCEPTANCE_de.md#p272-einen-bestätigten-lokalen-übergang-prüfen)

**A-224 · Umsetzungsentscheidung.** Veröffentlichte Kurven interpolieren
zwischen kumulierten Kosten und Wirkung. Die letzte Steigung gilt über die
letzte Stütze hinaus. Für native Verzauberungen gelten je Qualität die
Anzahlen 0, 0, 1, 2, 3 und 4. Native Verzauberungen zusammen und der
nachträgliche Zusatz haben je ein Viertel des ursprünglichen Budgets.
Ein Sockel fasst höchstens ein Fünftel. Das nachträgliche Ergebnis verwendet
die vorhandene Material- und Werkzeugbuchung. Bei einem normalen
Ringwechsel folgt auf den ersten freien Platz der schwächere belegte Platz.
Bestätigter Questlohn bleibt 24 Stunden im persönlichen Beutefach abholbar.
[P270](ACCEPTANCE_de.md#p270-aufwertungen-und-ausrüstungsvergleich-prüfen)

**A-225 · Festlegung der Umsetzung.** Eine passende vorhandene private
Zuordnung hat Vorrang. Sonst entscheiden die bestätigte freie Kapazität
und danach der stabile Knotenname. Start und Gruppenreservierung verwenden
getrennte Fristen. Bei einem Ausfall bleiben PostgreSQL und die bestätigte
Zuständigkeit maßgeblich. Laufende Gruppen- und Verbindungsdaten bleiben
bei ihrem jeweiligen Dienst. Gespeicherte private Bindungen erlauben den
ursprünglichen Mitgliedern den Eintritt in dieselbe neu zugeordnete Instanz.
[P271](ACCEPTANCE_de.md#p271-private-durchläufe-im-verbund-prüfen)

**A-228 · Festlegung der Umsetzung.** Ein ausdrücklich definiertes
`hunt`-Profil verwendet dasselbe Budget wie das registrierte Revierverhalten.
Die Rolle begrenzt die Zahl der Rufhelfer. Größere Rufreichweite, kürzere
Ruhe und stärkere Heilung pro verstrichener Sekunde kosten zusätzliche
Verhaltenspunkte. Der Heimkehrtakt darf das gezogene Tempo nur verlangsamen.
Der gespeicherte NPC besitzt in Ruhe oder während der Heimkehrheilung eine
absolute Frist. Bedrohung und Zielbindung gehören zum aktiven Bereich. Beim
Öffnen wird höchstens eine fällige Heimkehrheilung ausgeführt. Der nächste
Takt beginnt mit der aktuellen Zeit. Frühere Verhaltensreferenzen behalten
ihren bisherigen Takt. Eine neue Regel braucht geänderte Autordaten und eine
neue Platzierung. [P274](ACCEPTANCE_de.md#p274-autorisierte-npc-jagdprofile-prüfen)

**A-227 · Umsetzungsentscheidung.** Private Übungsziele gehören zum
ursprünglichen Aufenthalt. Richtungsfreigaben verwenden die vorhandenen
Konto-, Kampf- und Klassenpfade. Schulsperren, Kombo, Schutz, Abfangen,
Tarnung, Geistimpulse und Rückrufangebote gehören zum laufenden Aufenthalt
und Bereich. Reguläre Speicherungen erhalten die erlernten Richtungen,
aktuelle Vorräte und die vorhandenen dauerhaften Effekte.
[P273](ACCEPTANCE_de.md#p273-richtungsfähigkeiten-und-übungsziele-prüfen)

**A-229 · Umsetzungsentscheidung.** Der Desktop merkt sich die letzte
angeforderte Beleg-ID je lokalem Profil und Vorgang für dieselbe Anwendungssitzung.
Der Server bleibt Eigentümer aller Originalbelege. Der Händler-Dialog
bereitet eine genaue Position pro Bestätigung vor. Der Tausch zeigt beide
Seiten derselben freigegebenen Revision.
[P275](ACCEPTANCE_de.md#p275-handel-werkstatt-und-reisen-im-desktop-prüfen)

**A-231 · Festlegung der Umsetzung.** Das private Profil verwendet den
vorhandenen PostgreSQL-Dienst in Compose und den gepackten Quarkus-Server
auf dem Host. WSS und HTTPS werden geöffnet, sobald die Anwendungsrolle die
geprüfte Weltfassung bestätigt. Der Desktop wählt für die lokale Adresse
ausdrücklich das Server-Endzertifikat. Die automatische Wiederaufnahme
verwendet dieselbe Auswahl.
[P277](ACCEPTANCE_de.md#p277-geschütztes-lokales-postgresql-profil-prüfen)

**A-230 · Festlegung der Umsetzung.** PostgreSQL bestimmt die Wartungszeit.
Der Betreiber öffnet neue Buchungen mit der ursprünglichen Wartungs-ID wieder.
Für den Gebietstransfer muss der gespeicherte Zustand von Figuren und
laufenden Reisen getrennt sein. Konten, Geldbörsen und Auftragsbelege bleiben
in ihrem Datenbankprofil. Eine Verbundsicherung bewahrt diese Daten zusammen.
Der Export versiegelt die gestoppte Quelle vor dem Schreiben der Übergabedatei.
Schlägt das Schreiben fehl, liefert eine exakte Wiederholung die gespeicherte
Übergabe. Ein unabhängiges Zielprofil prüft vor dem Import seine ID und den
identischen veröffentlichten Weltstand.
[P276](ACCEPTANCE_de.md#p276-wartung-und-wiederanlauf-im-verbund-prüfen)

**A-232 · Umsetzungsentscheidung.** Ein konfigurierter Versuch übernimmt
einen Kampfbereich, eine Zutrittsregel und eine Rücksetzung. Die Ruhefrist
verwendet Echtzeit. Sie beginnt, sobald kein lebender Teilnehmer den
Kampf erreicht und keine nutzbare Wiederbelebung besteht. Zugehörige
Beschwörungen tragen nur innerhalb des angegebenen Budgets zur Erfahrung
des ursprünglichen Bosses bei. Die ursprünglichen berechtigten Figuren
teilen sich den Anteil. Alle drei Varianten erhalten unabhängige platzierte
Körper. [P278](ACCEPTANCE_de.md#p278-bossbegegnungen-prüfen)

**A-233 · Festlegung der Umsetzung.** Der angenommene gestufte Durchlauf
enthält seinen unveränderlichen Stand, den genauen Brief und die
Kennungen der Pflichtstücke. Sieg, Materialansprüche und Questfortschritt
werden gemeinsam gebucht. Nur mitgeführte Stücke sind abgabefähig.
Eingelagerte Stücke belegen weiterhin ihre Plätze in der Quote. Ältere
angenommene Fassungen nutzen die bisherige Beutezuordnung.
[P279](ACCEPTANCE_de.md#p279-teilabgaben-und-beide-wiesenkontakte-prüfen)

**A-234 · Umsetzungsentscheidung.** Eine konfigurierte Ausrüstungsquelle
verwendet eine Million gleich wahrscheinliche Marken. Der begrenzte
Verzichtsbonus nutzt nur die privaten Mindestqualitäten im ersten Kreis.
Die Kupferverteilung folgt der ursprünglichen Beitragsreihenfolge. Eine
volle Geldbörse gibt ihren nicht nutzbaren Anteil an andere berechtigte
Geldbörsen weiter. Der Beleg hält die tatsächliche Auszahlung und einen
nicht einbuchbaren Rest fest. Pflichtstücke behalten ihre genaue Identität
als Einzelstücke. Sammelbelege gehören zur Figur und ihrem Auftrag.

[P280](ACCEPTANCE_de.md#p280-gewichtete-persönliche-beute-und-abholung-prüfen)

**A-235 · Umsetzungsentscheidung.** Der Desktop sperrt frühere Aktionsfreigaben
bei einer Klassenänderung, bis ein lesbarer neuer Stand und eine zeitlich
spätere Kampfsicht desselben Aufenthalts vorliegen. Er merkt sich den letzten
Beuteauftrag für die genaue lokale Adresse und Figur dieser Desktopsitzung.
Beim erneuten Öffnen lässt sich derselbe Originalauftrag wieder aufrufen.
[P281](ACCEPTANCE_de.md#p281-desktop-klasse-ausbildung-und-persönliche-beute-prüfen)

---

[English](ASSUMPTIONS.md) · [Deutsch](ASSUMPTIONS_de.md) · [Dokumentation](README_de.md)
