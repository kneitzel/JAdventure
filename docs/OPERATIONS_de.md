[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Dokumentation](README_de.md)

# Betrieb

## Inhalt

1. [Server lokal starten](#server-lokal-starten)
2. [Snapshot-Verzeichnis](#snapshot-verzeichnis)
3. [Desktop-Vorschau öffnen](#desktop-vorschau-öffnen)
4. [Offline-Weltwerkzeug ausführen](#offline-weltwerkzeug-ausführen)
5. [Einen Weltentwurf im Terminal bearbeiten](#einen-weltentwurf-im-terminal-bearbeiten)
6. [Mit zwei Profilen auf der Fundwiese spielen](#mit-zwei-profilen-auf-der-fundwiese-spielen)
7. [Lokale Konten nutzen](#lokale-konten-nutzen)
8. [Persönliche Sicht im Kontofenster öffnen](#persönliche-sicht-im-kontofenster-öffnen)
9. [Gruppen und Chat nutzen](#gruppen-und-chat-nutzen)
10. [Persönliche Quests auf dem lokalen Server prüfen](#persönliche-quests-auf-dem-lokalen-server-prüfen)
11. [Taschen, persönliches Lager und Ablagen verwalten](#taschen-persönliches-lager-und-ablagen-verwalten)
12. [Private Durchläufe lokal prüfen](#private-durchläufe-lokal-prüfen)
13. [Einzelserver mit Datenbank betreiben](#einzelserver-mit-datenbank-betreiben)
14. [Bestätigten Kampf verwenden](#bestätigten-kampf-verwenden)
15. [Referenzwelten lokal prüfen](#referenzwelten-lokal-prüfen)
16. [Verbundmodus auf PostgreSQL betreiben](#verbundmodus-auf-postgresql-betreiben)
17. [Weltstand veröffentlichen und Magierwerkzeuge nutzen](#weltstand-veröffentlichen-und-magierwerkzeuge-nutzen)
18. [Originalmodelle im Spiel prüfen](#originalmodelle-im-spiel-prüfen)

## Server lokal starten

JDK 25 verwenden. Auf macOS arm64 wählt der Wrapper das konfigurierte
Temurin 25.0.5.1+2. Im Projektverzeichnis ausführen.

```sh
./mvnw -B -ntp clean package
java -jar server/target/quarkus-app/quarkus-run.jar
```

Den Listener unter `127.0.0.1:8790` mit `curl -i http://127.0.0.1:8790/`
prüfen. HTTP 404 zeigt an, dass der Listener läuft. Bei belegtem Port den
Java-Aufruf mit `-Dquarkus.http.port=8791` vor `-jar` starten. Mit
Strg+C den eigenen Prozess beenden.

## Snapshot-Verzeichnis

Für lokale Dateizugriffe beim Java-Start
`-Djadventure.v2.persistence.directory=/pfad/zu/snapshots` vor `-jar`
setzen und das beschreibbare Verzeichnis vorab anlegen. Den Ordner zum
Sichern beim gestoppten Server kopieren. Für Tests ein leeres
temporäres Verzeichnis verwenden.

Besitzbuchungen verwenden zusätzlich die Datei `.possessions.json`. Darin liegen nach einer Handelsbuchung auch die bestätigten Wallet-, Markt- und Belegdaten sowie die Zuordnung zum ursprünglichen Auftrag.
Ein Snapshot-Verzeichnis immer als Ganzes sichern und wiederherstellen,
einschließlich dieser versteckten Datei. Den Server vor dem Kopieren
anhalten. Ein lokaler Serverprozess verwendet das Verzeichnis auf
einem Dateisystem, das atomare Dateiersetzung unterstützt. Einen
Schreibfehler über den ursprünglichen Auftrag mit derselben UUID
prüfen oder wiederholen. Einen bereits bestätigten Stand über den
ursprünglichen Beleg abgleichen. Die Prüfung deckt den Prozessneustart
ab. Wiederherstellung nach Strom- oder Hostausfall erfordert eigene Tests.
[P227](ACCEPTANCE_de.md#p227-besitzbuchung-prüfen)

## Desktop-Vorschau öffnen

Das konfigurierte JDK 25 in einer angemeldeten grafischen Sitzung auf
macOS arm64 verwenden. Im Projektverzeichnis den Client und die gemeinsame
Protokollbibliothek bauen und anschließend das Spielfenster öffnen.

```sh
./mvnw -B -ntp -pl client -am clean package
scripts/client-preview
```

Mit dem Mausrad zoomen, zum Verschieben die rechte Maustaste gedrückt
halten und ziehen, mit Pos1 die Ansicht wieder auf den Ausgangspunkt
zentrieren und mit Esc das Fenster schließen. Das Skript prüft die
Archive und verwendet ein temporäres Verzeichnis für das Profil und die
extrahierten nativen Bibliotheken. Konto- und Spielstanddateien fallen
hier nicht an. Wenn der Grafikkontext fehlschlägt, denselben Befehl in
einem Desktop-Terminal ausführen und seine Ausgabe prüfen.
[P229](ACCEPTANCE_de.md#p229-v1-desktop-vorschau-prüfen)

## Offline-Weltwerkzeug ausführen

Den Server im Projektverzeichnis mit JDK 25 paketieren. Auf einem
POSIX-System verwendet das Skript `scripts/world-folder` auf macOS
arm64 das konfigurierte Temurin. Auf anderen Systemen verwendet es ein
ausführbares `JAVA_HOME/bin/java` oder `java` aus `PATH`. Dort JDK 25
bereitstellen. Das Skript ruft das Werkzeug aus dem Serverpaket auf, ohne
den Listener zu starten.

```sh
./mvnw -B -ntp -pl server -am package
scripts/world-folder validate server/src/test/resources/world-folder
```

Für Schreibbefehle ein unbenutztes Verzeichnis außerhalb der Eingabewelten
wählen. Das Dateisystem seines Elternverzeichnisses muss atomares
Ersetzen von Verzeichnissen unterstützen. Bei einem Fehler nennt das
Werkzeug Pfad, ungültigen Bezug oder Größengrenze. Die Eingabewelten als
Sicherung behalten und die Ausgabekopie vor ihrer Übernahme vergleichen.
[P246](ACCEPTANCE_de.md#p246-offline-weltordner-prüfen)

## Einen Weltentwurf im Terminal bearbeiten

Baue aus dem Projektstamm zuerst das Server- und Clientpaket. Verwende dann
im Terminal zum Beispiel `scripts/world-folder edit server/src/test/resources/editor-world`.
`list`, `show ID` und `view map:river-yard 0 0` zeigen Definitionen, lokale und
wirksame Attribute, Gelände und Platzierungen. `apply server/src/test/resources/editor-changes.json`
übernimmt die geprüften Beispieländerungen. `undo` und `redo` bewegen den
Entwurf durch gespeicherte Bearbeitungsschritte. Ein abgelehnter Schritt
lässt die letzte gültige Fassung zur weiteren Bearbeitung geöffnet.
`save /path/to/candidate` schreibt einen neuen Ordner außerhalb der Eingaben.
`quit` beendet die Sitzung. Öffne den gespeicherten Ordner oder seine
`World.json` anschließend erneut. `world-folder new NEW_WORLD map:KEY WIDTH HEIGHT`
legt einen leeren Kartenentwurf an.

```sh
scripts/world-folder balance server/src/test/resources/editor-world /path/to/candidate
scripts/world-folder fight /path/to/candidate map:river-yard lookout fox 5 770 1 item:practice-blade
scripts/world-folder preview /path/to/candidate map:river-yard lookout 8793
```

Öffne anschließend `scripts/client-account 8793`. Für das native Fenster
starte `JADV_DESKTOP_PREFERENCES=/path/to/preview/desktop.properties scripts/client-account 8793 --personal`
mit dem in der Probe genannten temporären Verzeichnis. Schließe das Fenster
vor dem Probeprozess. Registriere eine Testfigur und tritt bei `lookout` ein. Die auf dem Terminal genannte Adminpasswortdatei gehört
zum separaten Probeprozess. Beende ihn mit Ctrl+C. Ein belegter Port oder
versperrter Einstieg wird gemeldet. Wähle dafür einen freien Port oder
korrigiere den Einstieg im Entwurf. Der Prozess räumt seinen temporären
Stand beim regulären Beenden auf. Inhalte werden weiterhin gesondert offline
freigegeben. [P247](ACCEPTANCE_de.md#p247-den-welteditor-und-die-isolierte-spielprobe-prüfen)

## Mit zwei Profilen auf der Fundwiese spielen

JDK 25 und eine angemeldete grafische Sitzung unter macOS arm64 verwenden.
Zum ersten Start ein leeres, beschreibbares Verzeichnis für die Fundwiese
anlegen. Nach dem Paketieren den Server in einem Terminal starten.

```sh
./mvnw -B -ntp clean package
meadow=$(mktemp -d)
java -Djadventure.v2.meadow.enabled=true -Djadventure.v2.persistence.directory="$meadow" \
  -jar server/target/quarkus-app/quarkus-run.jar
```

Robin und Mira in jeweils einem weiteren Terminal öffnen.

```sh
scripts/client-preview --meadow Robin 8790
scripts/client-preview --meadow Mira 8790
```

Robin ist türkis, Mira magenta. Orange Markierungen zeigen Schilde auf
dem Boden oder am Arm. Auf freie Felder links klicken, um dorthin zu
gehen. Auf ein Bodenstück links klicken, um es aus der eigenen Zelle
oder über eine Zellkante aufzunehmen. Mit E den ersten getragenen Schild
ausrüsten. Mausrad, rechte Maustaste mit Ziehen und Pos1 steuern die
Kamera. Der Fenstertitel meldet Profil und Auftragsstatus. Mit Esc den
bestätigten Aufenthalt beenden. Nach dem Serverstopp beim nächsten
Start erneut denselben Snapshot-Pfad setzen, um die Partie fortzusetzen.

[P230](ACCEPTANCE_de.md#p230-zwei-lokale-desktopprofile-prüfen)


## Lokale Konten nutzen

Erstelle ein privates Snapshot-Verzeichnis mit Modus `0700` und eine reguläre Datei mit Modus `0600` für das erste Admin-Passwort. Schreibe 12 bis 128 Zeichen als einzelne Zeile hinein. Starte den gebauten Server mit diesen zusätzlichen Eigenschaften.

```sh
java -Djadventure.v2.accounts.enabled=true \
  -Djadventure.v2.accounts.bootstrap-file=/private/jadv/initial-password \
  -Djadventure.v2.persistence.directory=/private/jadv/snapshots \
  -jar server/target/quarkus-app/quarkus-run.jar
```

Öffne `http://127.0.0.1:8790/account`, melde dich als `admin` an und ändere das erste Passwort. Sobald der Server das Kontoregister angelegt hat, kannst du die Initialdatei entfernen und den nächsten Start ohne diese Dateieigenschaft konfigurieren. Verwende den Browser für die Kontoverwaltung und `scripts/client-account 8790` für die Spielverbindung. Sicherungen des privaten Verzeichnisses umfassen Konten, Figuren und Besitzbelege. Betreibe diesen HTTP-Modus unmittelbar auf IPv4-Loopback mit deaktiviertem Vorführmodus.

Für die Beispielreise öffne die Spielverbindung, wähle deine Figur und betrete die Fundwiese. Navigiere mit `move` zu Zelle `5,1`. Gib nach bestätigter Bewegung `travel` und dann `zone:fundwiese/zum-uebungsplatz` ein. Bewahre die angezeigte UUID bei einem Antwortverlust auf. Nach Wiederverbindung liefert `travel-receipt` den ursprünglichen Beleg. Sichere das Reisejournal zusammen mit der restlichen Snapshot-Ablage. Wenn ein Zieltor nach einem Neustart geschlossen ist, kann der Server die Figur auf einer geprüften freien Zelle derselben Zone aufnehmen. Der Beleg zeigt weiterhin die ursprünglich bestätigte Ankunft.

Verlasse im Einzelserverbetrieb mit der Figur zuerst die Welt. Wähle im Browser „Löschen vormerken“ und danach „Endgültig löschen“ für dieselbe Figur. Die Konsole zeigt nach `delete-preview` die Auftrags-UUID an. Gib bei `delete-confirm` dieselbe Figuren-UUID und die angezeigte Auftrags-UUID an. Für eine erneute Abfrage nach unterbrochener Bestätigung verwende dieselben IDs. Die Sicherung muss `.possessions.json` umfassen. Diese Datei enthält auch die dauerhaft wirksamen Löschmarken und Belege.

[P240](ACCEPTANCE_de.md#p240-öffentliche-übergänge-prüfen) · [P231](ACCEPTANCE_de.md#p231-lokale-konten-und-sitzungen-prüfen) · [P255](ACCEPTANCE_de.md#p255-figurenlöschung-und-sitzungsbereinigung-prüfen)

## Persönliche Sicht im Kontofenster öffnen

Starte den lokalen Kontomodus wie oben beschrieben. Öffne anschließend
in einer grafischen macOS-arm64-Sitzung ein Terminal.

```sh
scripts/client-account 8790 --personal
```

Melde dich im nativen Fenster an. **Verbinden** prüft einen lokalen Port,
`localhost:PORT` oder `127.0.0.1:PORT`. Bei Adress-, Verbindungs- und
Anmeldefehlern bleibt der registrierte Server ausgewählt.
**Registrierten Server wechseln** blättert durch registrierte Server.

Wähle eine Figur, betrachte ihre drehende 3D-Vorschau und wähle
**Mit … eintreten**. **Neue Figur** zeigt männliche und weibliche Formen
für Mensch und Ork. Bei bestehender Verbindung bestätigst du das konkrete
Angebot über **Diese Sitzung übernehmen**. Nach Verbindungsverlust kannst
du **Sitzung wiederaufnehmen** innerhalb der Serverfrist von 30 Sekunden
wählen.

Klicke auf eine identifizierte Figur, um sie auszuwählen. Ein Klick
oder ein Rechtsklick ohne Ziehen auf überlagerte Figuren öffnet die
Auswahl. Klicke auf eine Zeile oder wähle sie mit den Pfeiltasten und
Eingabe. Zeilennummern unterscheiden gleichnamige Figuren. Der
Zielring markiert die hervorgehobene Figur. Escape schließt die Auswahl.
Tab wechselt zwischen aktuell
identifizierten Zielen. Mit A oder **Annähern** näherst du dich dem
gewählten Ziel. Klicke auf freien Boden zum Gehen oder auf ein sichtbares
Stück zum Aufnehmen. G spielt eine lokale Kampfgeste ab.

Öffne **Karte** über **Ansicht**. Die Karte hebt die bestätigte Figur
hervor. Aktuell beobachtete Felder sind farbig, erinnerte Felder grau
und unbekannte oder verdrängte Felder dunkel. Ein Klick auf ein bekanntes
Feld setzt den Kamerablick dorthin. Rechtsziehen im Spielfeld schwenkt
den Blick. Pos1 oder **Zur Figur** nimmt den Folgemodus wieder auf.
Das Mausrad zoomt von 50 bis 150 Prozent im Folgemodus um die Figur
und in freier Ansicht um den Bodenpunkt am Zeiger. Kamerabedienung
erhält den bestätigten Laufweg und die Erkundung der Figur. Nach einem
Sichtverlust stellt die nächste gefilterte Basis die Karte wieder her.
Wähle ein Ziel anschließend erneut.

Eingaben in Werkzeugen bleiben dort. Außerhalb der Auswahl schließt
Escape zuerst **Ansicht**, löst dann den Werkzeugfokus oder öffnet die
Figurenwahl. **Zur Figurenwahl** kehrt direkt zurück. Die
Schließen-Schaltfläche beendet die Verbindung.

Öffne **Ansicht**, um Werkzeuge einzeln zu öffnen, zu fokussieren oder
zu schließen. **Charakter** zeigt die eigene bestätigte Figur,
**Umgebung** deren aktuell sichtbare Objekte und **Ereignisse** die
letzten Rückmeldungen des aktuellen Besuchs. Diese Werkzeuge und
**Ausrüstung** und **Karte** sind zunächst ausgeblendet. Setze den
Fokus für **Inventar**, **Ziel**, **Status** und **Ausrüstung** über
**Ansicht**. Scrolle für weitere getragene Stücke in **Inventar**.
**Anlegen** schickt einen Ausrüstungsauftrag. **Ausrüstung** zeigt die
bestätigten Plätze und die Kurzkennungen der angelegten Stücke. Lege
Stiefel, Reisemantel oder Robe über **Inventar** oder **Taschen** an.
Der Server belegt **Füße**, **Rücken** oder **Brust**. Beim Austausch
kehrt das vorherige Kleidungsstück ins Inventar zurück.

Figurenwahl und Spielfeld zeigen die bestätigte Körperform von Mensch
oder Ork und das dauerhafte Klassenmerkmal. Dolch und Robe zeigen
Qualitätsdetails, wenn die persönliche Sicht sie freigibt. Ohne
verwendbares Modelldetail hat ein sichtbarer Fund weiterhin seine
Grundform und lässt sich wie gewohnt aufnehmen.

Wähle **Links**, **Rechts** oder **Unten** zum Andocken. Wähle **Frei**
und ziehe den Titel, um das Werkzeug über dem Spielfeld abzulegen.
Über **Ansicht** änderst du Größe oder Deckkraft, klappst ein Werkzeug
ein oder gruppierst Werkzeuge an derselben Seite. Wähle einen Reiter,
um das Werkzeug einer Gruppe zu wechseln. Angedockte Werkzeuge
verkleinern die Kamerafläche. Frei platzierte Werkzeuge erhalten sie
und fangen auch bei geringer Deckkraft Zeigereingaben in ihrer eigenen
Fläche ab. Wird das Fenster kleiner, bleiben ihre Titel erreichbar.

**Zurücksetzen** stellt die Anordnung des ausgewählten Servers und
der Figur wieder her. Sichere `$HOME/.config/jadventure-v2/desktop.properties`
bei geschlossenen Clients, um alle Anordnungen zu behalten. Mit
`JADV_DESKTOP_PREFERENCES` wählst du eine separate Datei. Fenster
derselben Datei führen Profiländerungen unter der benachbarten
`.lock`-Datei zusammen. Zugangsdaten bleiben im Arbeitsspeicher. Sichere
`exploration~*.json` bei gestopptem Server, um die Erkundung zu behalten.

[P233](ACCEPTANCE_de.md#p233-den-nativen-kontoclient-prüfen) · [P232](ACCEPTANCE_de.md#p232-persönliche-sicht-und-neuabgleich-prüfen)

## Gruppen und Chat nutzen

Im [persönlichen Kontofenster](#persönliche-sicht-im-kontofenster-öffnen)
steht **Gruppe** bei neuen Profilen links und der kompakte **Chat**
unten. Bestehende Profile behalten ihre Anordnung. Über **Ansicht**
kannst du beide Werkzeuge einzeln öffnen, verschieben und schließen.

Gib in **Gruppe** einen vollständigen Figurennamen ein und wähle
**Einladen**. Die eingeladene Figur kann das aktuelle Angebot
**Annehmen** oder **Ablehnen**. Wähle **Verlassen**, um aus deiner
Gruppe auszutreten. Bei Entzug oder fehlgeschlagener Aktualisierung
verschwinden alte Angebote und Gruppenaktionen bis zur nächsten
freigegebenen Ansicht.

Wähle im **Chat** den Kanal **Lokal**, **Gruppe** oder **Direkt**.
Gib bei **Direkt** in **Empfänger** den vollständigen Figurennamen ein.
Schreibe in **Nachricht** und drücke die Eingabetaste oder wähle
**Senden**. Tab wechselt zwischen sichtbaren Textfeldern. Escape
verlässt das Textfeld ohne zu senden. Während der Texteingabe bleiben
Spielkürzel inaktiv. Scrolle für frühere Meldungen desselben Besuchs.
Der Desktop zeigt Zeichen außerhalb seines Schriftatlas als Punkte an.
Beim Versand bleibt der eingegebene Text erhalten.

Wähle **Ignorieren** für den genauen Namen in **Empfänger**.
**Erlauben** hebt die gespeicherte Sperre auf. Vergrößere den Chat
über **Ansicht**, wenn die Breite dafür nicht ausreicht. Der Server berücksichtigt
die Ignorierliste bei der Zustellung. Die eigene Nachricht im Chat
bestätigt die Annahme durch den Server. Ein Empfänger, der die Figur
ignoriert, erhält keine Kopie. Ist die Warteschlange voll oder lehnt
der Server die Eingabe ab, lies die Rückmeldung und sende den
erhaltenen Entwurf bei Bedarf erneut. Nach erneutem Eintritt oder
Wiederaufnahme ist die Unterhaltung leer. Die Ignorierliste wirkt weiter.

Wähle für den Ablauf am Terminal `social` in der Kontokonsole. Mit `invite` und einem vollständigen Figurennamen erzeugst du ein Angebot. Die eingeladene Figur liest es mit `read` und bestätigt die angezeigte UUID mit `accept`. Gib die Position mit `share` frei, damit ein Mitglied mit `follow` folgen kann. `unshare` widerruft den Hinweis und die Bewegung. `chat` öffnet die Kanalauswahl und den Nachrichtentext. Wähle `read` zum Abruf neu eingegangener Meldungen. `retry` wiederholt einen im Client verbliebenen Entwurf. Sichere das Snapshot-Verzeichnis, um die Ignorierliste der Figur zu behalten.

[P239](ACCEPTANCE_de.md#p239-gruppen-und-chat-prüfen)

## Persönliche Quests auf dem lokalen Server prüfen

Wähle im [persönlichen Kontofenster](#persönliche-sicht-im-kontofenster-öffnen)
eine persönlich identifizierte Nichtspielerfigur und klicke in
ihrer Nähe auf **Sprechen**. Wähle eine Antwort für die Vorschau.
Prüfe Aufgabe oder Abgabe, Frist und Folgen vor **Bestätigen**.
**Verwerfen** beendet einen unbestätigten Vorschlag. Wähle nach
einem Lesefehler oder Kontaktwechsel die aktuelle Figur erneut.

Öffne **Journal**, **Aufgaben** und **Fraktionen** einzeln über
**Ansicht**. Das **Journal** zeigt bestätigten Fortschritt und
Fristen. **Anheften** und **Lösen** gelten für den ausgewählten
Durchlauf. Prüfe vor dem **Abbruch** die Vorschau. **Aufgaben**
zeigt nach der Anmeldung deine angehefteten Ziele und grobe
Hinweise als Text. In **Fraktionen** kannst du durch den
bekannten Ruf blättern.

Gibt der Server eine genaue, im persönlichen Kartenausschnitt
bekannte Zelle frei, markiert **Karte** sie mit einer Raute. Ein
eigener goldener Ring kennzeichnet persönlich identifizierte
Lieferanten für unerfüllte Ziele. Bei Entzug des Hinweises oder der
Sicht verschwinden die Markierungen. Geht eine Bestätigung verloren,
behalte ihre Auftrags-UUID. Öffne **Beleg suchen**, trage sie unter
**Belegkennung** ein und wähle **Beleg lesen**. Nach Wiederverbindung
kann dieselbe Figur den Originalbeleg lesen.

Starte die separate Prüfprobe aus dem Projektordner. Sie verwendet einen
freien Loopback-Port und ein eigenes Snapshot-Verzeichnis.

```sh
./mvnw -o -B -ntp clean package
scripts/check-quest-account
scripts/check-quest-account --desktop
```

Erwarte `QUEST_ACCOUNT_P244_OK` und `QUEST_ACCOUNT_RESTART_OK`. Sichere
Quests, Fraktionsruf und Erfahrung mit dem vollständigen Snapshot-Ordner
bei gestopptem Server. Dazu gehört `.possessions.json`. Der Server verwendet den gebündelten
Questkatalog. Ein vorhandener `quest-catalog~world.json` kann ihn
bei gestopptem Server für einen Durchlauf ersetzen. Der Prüfablauf installiert seine
synthetischen Definitionen ausschließlich im temporären Verzeichnis.

[P244](ACCEPTANCE_de.md#p244-persönliche-quests-prüfen)

## Taschen, persönliches Lager und Ablagen verwalten

Öffne im [persönlichen Kontofenster](#persönliche-sicht-im-kontofenster-öffnen)
**Taschen**, **Werte**, **Effekte** oder **Kurzbefehle** einzeln über
**Ansicht**. Mit **Weiter** erreichst du die nächste Werkzeuggruppe.
Die vier Werkzeuge öffnen zuerst frei verschiebbar. **Taschen** zeigt
den bestätigten Bestand, die angelegten
Behälter und die aktuelle Traglast. Eine freigegebene Qualität hat
einen Namen, eine Farbe und eine römische Ziffer. **Werte** zeigt
eigene Ressourcen und effektive Attribute. **Effekte** zeigt eigene
aktuelle Effekte, Restdauer und freigegebene Quellen.

Wähle in **Taschen** eine genaue Stückzeile oder ziehe das Stück mit
gedrückter linker Maustaste zum Ziel. Fokussiere für die Tastatur
**Taschen** und wähle Stück und Ziel mit Pfeiltasten, Tab und Eingabe.
Beide Wege verwenden die Revision vom Beginn der Auswahl. Ändert sie
sich, wähle das aktuelle Stück erneut. **Ablegen** und **Zerstören**
verlangen eine gesonderte Bestätigung.

Wähle in **Kurzbefehle** eine Taste von F1 bis F12 und ein Stück.
**Stück** hinterlegt die genaue UUID. **Typ** erlaubt ausdrücklich
das Anlegen eines passenden eigenen Stücks, das aktuell angelegt werden
kann. **Lösen** entfernt die Bindung. Jede Figur hat
je Server eine eigene gespeicherte Belegung. Ein verlorenes Einzelstück
bleibt als unverfügbar sichtbar. Während der Texteingabe lösen
Funktionstasten keinen Kurzbefehl aus.

Starte bei laufendem lokalen Kontomodus die Konsole mit
`scripts/client-account 8790`. Melde dich an, wähle deine Figur und
betritt das Spiel. `inventory` zeigt die bestätigte Inventarversion,
Gewicht, Lagerzugang, Stück-UUIDs, Tascheninhalte und Ausrüstungssätze.
Gib die angezeigte Version beim Ändern an. Hat eine andere Buchung die
Version geändert, rufe erneut `inventory` auf.

Verwende `equipBag` mit der UUID einer mitgeführten Tasche und einem
Platz von `BAG_1` bis `BAG_4`. Gib beim Ein- und Auspacken mit
`pack` und `unpack` Stück-UUID und angelegte Taschen-UUID an. Leere
die Tasche vor `unequipBag`. Ein Köcher nimmt Munition auf. Ein
Tragepack reduziert die Masse seiner einzelnen Inhalte. Mit `store`
und `retrieve` verwendest du das persönliche Lager außerhalb des
Kampfes höchstens ein Feld vom offenen Lagerkontakt entfernt. Auf der
Fundwiese gibt es am Start einen Kontakt.

An einem erreichbaren Lagerkontakt speichert `gearSave` die aktuell
angelegten Stücke unter einem Namen. `gearApply` wechselt außerhalb
des Kampfes zu diesem Satz. Fehlende Stücke oder unvereinbare Plätze
verhindern den Wechsel. `inventory` markiert passende Sätze als
angelegt.

Wähle `drop` oder `destroy` und bestätige den möglichen Verlust mit
`ja`. `receipt` liest über die ursprüngliche Auftrags-UUID die
bestätigte Entscheidung. Eine freiwillige Ablage ist 30 Sekunden lang
nur für den Eigentümer, dann bis 15 Minuten nach der Ablage öffentlich
verfügbar. Beide Fristen überdauern einen Neustart. Abgelaufene Stücke
verschwinden sofort aus der Sicht und werden im aktiven Bereich
dauerhaft entfernt. Sichere bei gestopptem Server das ganze private
Snapshot-Verzeichnis, um Inventare und Bodenfristen zu erhalten.

[P253](ACCEPTANCE_de.md#p253-traglast-lager-und-ablageschutz-prüfen)

## Private Durchläufe lokal prüfen


Starte die Prüfprobe für den Einzelserver aus dem Projektordner. Sie verwendet
einen freien Loopback-Port, eigene Testkonten und einen temporären Weltordner.

```sh
./mvnw -o -B -ntp clean package
scripts/check-private-run-account
```

Erwarte `RUN_ACCOUNT_P241_OK` und `RUN_ACCOUNT_RESTART_OK`. Sichere den
gesamten Snapshot-Ordner mit angehaltenem Server, einschließlich
`.possessions.json`. Diese Datei enthält bestätigte Bindungen, letzte
öffentliche Rückkehrorte, Endmarker und atomare Etappenbuchungen. Ein
vorhandener Instanz-Snapshot erlaubt allein keinen Wiedereintritt.
Ein abgelaufener Lauf gibt den Zugang frei. Bei der nächsten autorisierten
Weltaktion oder Wiederanmeldung erhält die Figur den eigenen Rückkehrort.

[P241](ACCEPTANCE_de.md#p241-private-durchläufe-prüfen)

## Einzelserver mit Datenbank betreiben

Wähle `h2` mit einem absoluten lokalen Datenbankpfad oder `postgresql`
mit einer Adresse der Form `127.0.0.1:55432/jadventure`. Lege das
Datenbankkennwort in einer getrennten Datei ab. Setze `JADV_DB_ENGINE`,
`JADV_DB_LOCATION`, `JADV_DB_USER` und `JADV_DB_PASSWORD_FILE`.
Für einen isolierten Versuch setze zusätzlich `JADV_DB_TEMPORARY=true`
und verwende einen neuen Pfad oder eine eigene PostgreSQL-Datenbank.

```sh
scripts/world-database migrate
scripts/world-database import /absolute/path/to/world
scripts/world-database diagnose
```

Die Diagnose prüft die Inhaltskennung lesend. Für den Kontostart verwende
dieselben Werte in `JADVENTURE_V2_PERSISTENCE_BACKEND` und den Variablen
`JADVENTURE_V2_PERSISTENCE_DATABASE_LOCATION`,
`JADVENTURE_V2_PERSISTENCE_DATABASE_USER`,
`JADVENTURE_V2_PERSISTENCE_DATABASE_PASSWORD_FILE` und optional
`JADVENTURE_V2_PERSISTENCE_DATABASE_TEMPORARY`. Setze
`JADVENTURE_V2_ACCOUNTS_ENABLED=true` und für die erste Einrichtung
`JADVENTURE_V2_ACCOUNTS_BOOTSTRAP_FILE` auf die private Admin-Datei.
Starte das gepackte Server-JAR wie üblich. Fehlt eine passende Datenbank
oder der installierte Weltstand, endet der Start mit einem Fehler.

Für PostgreSQL in Compose setze zusätzlich `JADV_COMPOSE_OWNER_FILE`
auf die getrennte PostgreSQL-Verwaltungsdatei. `docker compose up -d --wait`
startet die Datenbank auf `127.0.0.1:55432`. Der Server läuft auf dem Host
und greift mit der Rolle `jadventure` auf sie zu. `docker compose down`
lässt das persistente Volume bestehen. Der Probelauf aus P250 verwendet
ein eigenes kurzlebiges Volume.

Für eine Sicherung verwende `scripts/world-database backup /pfad/stand.json`.
Behalte den zugehörigen geprüften Weltordner. Stelle in einer getrennten,
leeren und bereits migrierten Datenbank mit `scripts/world-database restore /pfad/stand.json`
wieder her. `diagnose` zeigt die wiederhergestellte Inhaltskennung.

[P250](ACCEPTANCE_de.md#p250-datenbankprofile-und-sicherung-prüfen)

## Bestätigten Kampf verwenden

Wähle mit Tab einen sichtbaren Gegner. **Ziel** zeigt die normale
Angriffsaktion, ihre Reichweite und den Schutz für diesen identifizierten
Gegner. Wähle nach einem Entzug ein neues Ziel. Der laufende private
Bossversuch erscheint am sichtbaren Boss. Die Leertaste meldet einen
normalen Angriff an. F meldet den Folgeangriff an oder ersetzt den
wartenden Auftrag. C beantragt den Abbruch des jüngsten bestätigten
offenen Auftrags, einschließlich eines wartenden Folgeangriffs.

**Status** zeigt eigene Lebenspunkte und den Klassenressourcenvorrat.
Bestätigte Phasen erscheinen zusammen mit den zugehörigen Warnungen bis
zum Ende der Phase. Wähle **Wiederkehren** oder R, wenn der Server
das genaue Angebot freigibt. **Effekte** zeigt die persönlichen
Effekte in einem separaten Werkzeug.

Öffne **Ereignisse** über **Ansicht** für die letzten Rückmeldungen
aus deinem Aufenthalt. Die Filterpfeile wählen Auslösungen, Abbrüche,
Treffer, Heilungen oder Fehlschläge. Ein Treffer erscheint nach
Serverbestätigung. Scrolle mit dem Mausrad oder mit Auf und Ab im
fokussierten Werkzeug. G spielt eine lokale Geste ab.

Gehe auf der Drachenwiese in Sichtweite des Drachen. Er kann gehen,
laufen, fliegen, landen und im Stand harmlos Feuer speien. Wer während
eines Flugs hinzukommt, sieht den bereits laufenden Flug. Ein bestätigter
Biss kann die Feuerpose unterbrechen. Hinter einem Hindernis oder
außerhalb der Sichtweite verschwinden Drachenpose, Warnung und Zielwahl.
Die lokale Geste ändert den Kampfzustand des Servers nicht.

Ein angelegter Bogen verwendet zuerst einen passenden Stapel im Köcher,
danach passende lose Pfeile. Der Pfeil wird bei Auslösung gebucht. Die
regulären Inventarabläufe behalten die Identitäten angelegter Stücke bei.

[P254](ACCEPTANCE_de.md#p254-waffenphasen-und-effekte-prüfen)

## Referenzwelten lokal prüfen

Starte das Paket wie bei den lokalen Konten beschrieben. Auf der Fundwiese
liegt der Ausgang `zur-drachenwiese`. Von dort gelangst du nach Grenzland
und dann nach Erlenbrunn oder Lehmspeer. Die Prüfroutine startet mit einem
leeren lokalen Snapshot-Verzeichnis und holt sämtliche Weltdefinitionen
aus dem Paket. Nach dem Neustart benutzt sie dasselbe Verzeichnis.

```sh
./mvnw -o -B -ntp clean package
scripts/check-reference-world
```

Mit `scripts/client-account 8790 --personal-console` öffnest du die lokale Konsole.
`frame` gibt die beobachteten Figurenreferenzen aus. Wähle `play` und
gib einen erzeugten Protobuf-Befehl in einer Zeile ein. Ersetze die
Beispielreferenz durch die aus der aktuellen eigenen Sicht.

```text
action: "quest" quest { command: TALK speaker: 123 }
loot { command: LIST }
market { command: BROWSE merchant: 123 }
```

[P245](ACCEPTANCE_de.md#p245-referenzwelten-prüfen)

## Verbundmodus auf PostgreSQL betreiben

Importiere zuerst einen geprüften Weltordner in die ausdrücklich gewählte
PostgreSQL-Datenbank. Die Datenbankbefehle lesen die Zugangsdaten aus der
für P250 eingerichteten lokalen Passwortdatei. Weise vorhandene Zonen oder
gespeicherte Instanzen einer stabilen Knotenkennung zu. Der Wert `0`
bezeichnet eine bisher fehlende Zuordnung. Prüfe bei jeder weiteren
Änderung die zuletzt bestätigte Revision.

```sh
scripts/world-database cluster-prepare
scripts/world-database cluster-assign zone:west-bank west 0
scripts/world-database cluster-status zone:west-bank
```

Starte jeden Prozess mit `jadventure.v2.server.mode=cluster`,
`jadventure.v2.cluster.node` und der kommaseparierten
`jadventure.v2.cluster.areas` sowie dem bestehenden PostgreSQL-Profil.
Der erste zugewiesene öffentliche Bereich dient als Start für neue Figuren.
Private Solo- und Gruppendurchläufe sowie die Figurenlöschung verwenden den
Einzelserverbetrieb. Im Verbund lässt sich eine Instanz über ihre bereits
gespeicherte ID zuweisen.

Verliert ein Prozess seine PostgreSQL-Schreibsitzung, kann seine bisherige
Aktivierung im Zuordnungsregister stehen bleiben. Lies die aktuelle Revision
mit `cluster-status`. Rufe `cluster-assign` mit Gebiet-ID, gewähltem Knoten
und dieser Revision auf. Starte den gewählten Prozess mit der festen
Konfiguration für das Gebiet. Er lädt den bestätigten Stand und nimmt
Buchungen an, sobald `cluster-status` den Eintrag `ACTIVE` meldet.
Die übrigen Knoten bedienen ihre Gebiete weiterhin.

Für eine bezahlte Reise bestätigt der Spieler die Vorschau über ein Kupfer
und behält die Auftrags-UUID. Melde dich am Ziel mit demselben Konto an
und betritt die Welt mit derselben Figur. Wiederaufnahmeticket und
Verbindungsübernahme gelten am jeweiligen Knoten. Eine Passwortänderung
widerruft ältere Kontositzungen im ganzen Verbund. Am Ziel tritt die Figur
am vorgesehenen oder einem geprüften freien Feld desselben Gebiets ein.
Nach Abschluss zeigt `travel-receipt` die gebuchte Auftrags-ID und die
tatsächlich bestätigte Position.

Solange die Reise offen ist, bleibt das vorgesehene Zielfeld 30 Sekunden
für andere Reisebuchungen gesperrt. Das Ziel kann die Ankunft bis vor Ablauf
von 60 Sekunden ab Buchung bestätigen. Ab 60 Sekunden meldet sich der
Kontoinhaber am aktuell zuständigen Quellknoten an und tritt mit derselben
Figur ein. Der Eintritt bestätigt einmal die Erstattung des ursprünglichen
Kupfers. Ist der ursprüngliche Quellplatz belegt, kann die Figur ein geprüftes
freies Feld im Quellgebiet beziehen. Beide Fristen folgen der PostgreSQL-Uhr.

Kläre offene Reisen und stoppe anschließend alle Aktivierungen für die
Sicherung. Eine offene Reise blockiert `cluster-backup` auch nach Ablauf
ihrer Frist. Bitte den Kontoinhaber vor der Sicherung um den Eintritt am
zuständigen Knoten. Danach schreibt `cluster-backup` die Welt,
Zuordnungen und Originalbelege. `cluster-restore` verlangt eine getrennte
leere migrierte PostgreSQL-Datenbank.

[P251](ACCEPTANCE_de.md#p251-mehrserverbetrieb-mit-postgresql-prüfen)

## Weltstand veröffentlichen und Magierwerkzeuge nutzen

Verwenden Sie getrennte vorhandene Verzeichnisse für `REGISTRY` und
`SNAPSHOTS`. Vergleichen Sie die gesicherte Ausgangsfassung mit der
wirksamen Welt und dem neuen Kandidaten. Bei einem Feldkonflikt entscheiden
Sie über die betreffende Änderung im Entwurf und prüfen erneut.

```sh
scripts/world-folder reconcile BASE ACTIVE CANDIDATE MERGED
scripts/world-folder status REGISTRY
scripts/world-folder install REGISTRY SNAPSHOTS MERGED ACTIVATION
```

Stoppen Sie den Server vor `install` oder `rollback`. Ersetzen Sie
`ACTIVATION` durch den Schlüssel aus `status`. Vor der ersten Freigabe
lautet er `none`. `install` liefert die neue Aktivierung und die Kennung
der gesicherten Fassung. Konfigurieren Sie den Serverstart mit
`-Djadventure.v2.world.registry=REGISTRY` und
`-Djadventure.v2.persistence.directory=SNAPSHOTS`. Rücknahme wählt eine
frühere Archivkennung nach erneuter Prüfung der derzeitigen Spielstände.

```sh
scripts/world-folder rollback REGISTRY SNAPSHOTS ARCHIVED_RELEASE ACTIVATION
scripts/world-folder import-v1 SELECTED_V1_AUTHOR_FOLDER NEW_V2_CANDIDATE
```

Der Import erwartet einen gewählten Autorenordner im Format 1. Er liefert
einmetrige Karten mit einheitlichem Gelände und benannten öffentlichen
Einstiegen für die weitere V2-Prüfung. Bei einer inkompatiblen Quelle
meldet das Werkzeug die Datei oder Referenz und lässt die Quelle unverändert.
Überprüfen Sie die Rechte des konkreten Materials separat vor der Weitergabe.

Eine Kontoverwaltung kann die aktive Magierrolle in `/account` vergeben.
Starte den nativen Client mit `scripts/client-account PORT --personal`,
betritt den Bereich mit einer eigenen Figur und öffne **Magier**.
Verschiebe die private Kachelansicht zum gewünschten Ausschnitt des
aktuellen Bereichs. Wähle eine Kachel als Zielposition oder ein loses
Bodenobjekt, um dessen eingebettetes Stück, Vorlage und Menge anzusehen.
Trage unter **Vorlage** eine vorhandene Gegenstandsvorlage ein,
im Flusshof-Beispiel etwa `item:practice-blade`.

Wähle **Erstellen** für die Position, **Verschieben** für das Stück und
die Zielposition, **Vorlage ändern** für das Stück und die neue Vorlage
oder **Löschen** für das Stück. Prüfe den konkreten Eingriff und den
betroffenen Bereich vor **Bestätigen** oder **Verwerfen**. Der Server
speichert bestätigte Änderungen in diesem Bereich. Administratives
Löschen vergibt keine Beute und keine Erfahrungspunkte. Notiere die
ursprüngliche Kennung, um das Ergebnis nach einem Neustart im selben
Bereich unter **Beleg-ID** abzurufen. Besuchsende oder Rollenentzug
schließt die privilegierte Ansicht. Map-Änderungen werden über die
obigen Offline-Befehle freigegeben.

Im Terminal-Client öffnet `wizard` die Befehle `inspect`, `region`
und `corrections`. `prepare` zeigt die konkrete Änderung, `confirm UUID`
bestätigt sie innerhalb von 30 Sekunden, und `receipt UUID` liest ihren
Originalbeleg. Unterstützt sind Versetzen der eigenen Figur und von
ruhenden NPCs, lose Bodenstücke sowie Auffüllen einer wartenden Fundstelle.
`cancel` verwirft die Vorschau. Ein Ende des Aufenthalts oder der Entzug
der Rolle sperrt den privilegierten Zugriff.
[JADV-241](SPECIFICATION_de.md#v2-servergrundlage) · [P249](ACCEPTANCE_de.md#p249-magierwerkzeuge-und-weltfreigabe-prüfen)

## Originalmodelle im Spiel prüfen

Öffne im Kontoclient die Drachenwiese und gehe zur Mühle.
Die **Ratte am Mühlenrad** ist an ihrem langen Schwanz und kleinen
Ohren zu erkennen. Über die Fundwiese erreichst du den Übungsplatz
mit den Hofbauteilen und dem Nordtor. Brust- und Beinkleidung lassen
sich unter **Ausrüstung** den Plätzen **Brust** und **Beine** zuordnen.
Ist ein Modell beschädigt, prüfe das vollständige Clientpaket mit
[P257](ACCEPTANCE_de.md#p257-originalmodelle-und-hofbaukasten-prüfen).

---

[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Dokumentation](README_de.md)
