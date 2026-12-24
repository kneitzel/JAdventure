[![UK](docs/images/uk.png) English](README.md) · [![DE](docs/images/de.png) Deutsch](README_de.md) · [Übersicht](docs/README_de.md)

# JAdventure · Drachenwiese

**Dein erstes Abenteuer.** Wähle eine feste Klasse, triff den Bauern und entscheide dich für deinen Weg durch die gemeinsame Wiese. [Dorfweg](docs/USER_GUIDE_de.md#erste-schritte-im-dorf) · [Nachweise und Grenzen](docs/VERIFICATION_de.md#grenzen) · [Lokale Gesamtabnahme](docs/ACCEPTANCE_de.md#p129-lokale-gesamtabnahme)

Im Kontospiel bestimmt der Server die Sicht, merkt sich Erkundungen und erlaubt gemeinsame Starts. Öffne mit Magierrecht den [Magiermodus](docs/USER_GUIDE_de.md#magiermodus) für den Online-Editor, Geländeversionen und die [Bildvorgaben](docs/RIGHTS_de.md).

In der Wiese lassen sich über **Ansicht** die [Werkzeugfenster anordnen](docs/USER_GUIDE_de.md#werkzeuge-anordnen). Die bisherigen Bilder zeigen die ältere feste Leiste.

Für einen privaten Test den [Kontoserver](docs/OPERATIONS_de.md#datenbankprofile) im Terminal starten und auf `http://127.0.0.1:8788/` das Einmalpasswort ändern. [Gesamtabnahme](docs/ACCEPTANCE_de.md#p31-kontowelt).

Für den Serverbetrieb siehe [Überwachung und Wiederherstellung](docs/OPERATIONS_de.md#überwachung-und-wiederherstellung), [lokale Grenzen](docs/VERIFICATION_de.md#grenzen) und [Gesamtabnahme](docs/ACCEPTANCE_de.md#p61-lokaler-betrieb).

App direkt für die [Kontoanmeldung](docs/USER_GUIDE_de.md#konto-im-spielclient) öffnen. Für die lokale Wiese `Spielen.command` verwenden.

Betreiber können [Datenbankspeicher vorbereiten](docs/OPERATIONS_de.md#datenbankprofile). Wähle **Spielfiguren → Neue Figur**, danach **Welt betreten**. Figur, Position und Ausrüstung gehören zu diesem Server. Die beiden lokalen Testprofile nutzen getrennte Dateien.

**Lokale Wiese.** Zwei Spieler, fünf gemeinsame Fundstücke und ein Drache, der dir sogar im Flug den Weg versperrt. Ein lokaler Java-Server entscheidet, wem der Schild gehört. Jedes JavaFX-Fenster zeichnet seine eigene 3D-Ansicht.

**Du möchtest das Spiel prüfen?** Beginne mit den [Spiel- und Kontoprüfungen](docs/ACCEPTANCE_de.md). Für den Zweihänder springe direkt zu [P5](docs/ACCEPTANCE_de.md#p5-ausrüstung-und-wiedereintritt) und vergleiche die beiden Fenster. Die [Entscheidungen und Annahmen](docs/ASSUMPTIONS_de.md) trennen vereinbarte Regeln von technischen Festlegungen.

![Robin und Mira mit den fünf Fundstücken und dem Drachen](docs/images/drachenwiese.png)

**Eine eigene Welt bauen.** Nach der Einrichtung [Editor.command](Editor.command) öffnen. Links Bauteile wählen, auf die Karte setzen und rechts die Starts zuweisen. [Level gestalten und speichern](docs/USER_GUIDE_de.md#welteditor).

**Eigene Bauteile gestalten.** Unter **Bauteile** auf **＋ Neu** klicken. Einen Bach malen, eine Brücke einsetzen und am Ufer ein Fundstück ablegen. [Bauteileditor](docs/USER_GUIDE_de.md#bauteileditor).

**Mühlenweg ausprobieren.** Nach dem Bau [Muehlenweg.command](Muehlenweg.command) öffnen. Rechts auf den Weg zur Brücke klicken. Robin umgeht eine unsichtbare Sperre. Beide Fenster schließen und mit `./Muehlenweg.command frei` auf [derselben Karte](docs/examples/muehlenweg.json) geradeaus gehen.

**Nachschub ausprobieren.** Nach der Einrichtung [Nachschub.command](Nachschub.command) öffnen. Beide Fenster verwenden eine frische temporäre Welt auf Port 8877. Den westlichen Schild zweimal im Abstand von drei Sekunden holen. Der östliche bleibt einmalig. [Beide Exemplare vergleichen](docs/ACCEPTANCE_de.md#p8-respawn).

## Start auf dem Mac

Du brauchst eine grafische Sitzung mit 3D-Unterstützung und Eclipse Temurin 25.0.5.1+2 für Apple Silicon. Führe für die Ersteinrichtung im Projektverzeichnis `bash scripts/install-temurin` aus. Siehe [Installation](docs/OPERATIONS_de.md#installation). Öffne im Finder [Zu zweit.command](Zu%20zweit.command) für beide Spieler oder [Spielen.command](Spielen.command) zur Profilauswahl. Der erste Bau aus den Quellen benötigt Internetzugang. Die Spieloberfläche ist deutsch. Die Testprofile haben kein Passwort. Betreibe den Server nur auf diesem Mac.

Klicke zum Gehen auf den Boden, dann auf ein Fundstück und zum Ausrüsten auf **Anlegen**. Lass das Terminal offen. Schließe beide Spielfenster, um den Server zu beenden. Dein Fortschritt liegt in `saves/`. Verwende zum Nachspielen einen [separaten Spielstand](docs/OPERATIONS_de.md#frische-welt).

[Spielen](docs/USER_GUIDE_de.md) · [Installieren und betreiben](docs/OPERATIONS_de.md) · [Spielregeln verstehen](docs/SPECIFICATION_de.md) · [Karte oder Modell ändern](docs/DEVELOPMENT_de.md)

[Lizenzhinweise und Rechteprüfung](docs/RIGHTS_de.md)

---

[Übersicht](docs/README_de.md) · [![UK](docs/images/uk.png) English](README.md) · [![DE](docs/images/de.png) Deutsch](README_de.md)
