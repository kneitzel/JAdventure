[![UK](docs/images/uk.png) English](README.md) · [![DE](docs/images/de.png) Deutsch](README_de.md) · [Übersicht](docs/README_de.md)

# JAdventure · Drachenwiese

**Privater Bau · 27. Dezember 2026.** Spiele ohne Konto als **Robin** oder **Mira**. Wähle **Drachenwiese**, gehe um den Teich und [rüste deine Figur aus](docs/USER_GUIDE_de.md#ausrüsten). Zu zweit seht ihr denselben Schild. Wer ihn zuerst aufnimmt, behält ihn. Jede Figur hat ihr eigenes Inventar und ihre eigene [Werkzeuganordnung](docs/USER_GUIDE_de.md#werkzeuge-anordnen).

Über **Kontoabenteuer** kannst du dich [anmelden und Figuren verwalten](docs/USER_GUIDE_de.md#konto-im-spielclient), Kleidung ausprobieren und die Welt betreten. [Bewege dich und wähle Ziele](docs/USER_GUIDE_de.md#bewegen). Achte beim Jungdrachen auf die Bisswarnung. Öffne [dein Inventar](docs/USER_GUIDE_de.md#besitz-und-ausrüstung), um Stücke anzulegen, zu lagern oder auf den Boden zu legen. Teile Stapel und fülle Taschen. Unter **Ansicht** kannst du Tasten belegen und aktive Effekte prüfen. [Bedienung](docs/USER_GUIDE_de.md#einsteigen) · [Prüfwege](docs/ACCEPTANCE_de.md#p18-jme) · [Nachweise und Grenzen](docs/VERIFICATION_de.md#grenzen)

## Eigenständiges Spiel starten

Wenn du ein privates Spielarchiv für deine Plattform hast, entpacke es und öffne das enthaltene Programm. Du kannst im Kontoabenteuer spielen oder die lokale Wiese zu zweit starten. [Installation und Start](docs/OPERATIONS_de.md#installation)

## Start auf macOS

Verwende einen grafischen Desktop mit OpenGL, JDK 25 und Python ab 3.11. Folge der [Installation](docs/OPERATIONS_de.md#installation) für das gewählte Temurin. Im Projektstamm ausführen. Der erste Bau braucht Netzzugang.

```sh
./mvnw -B -ntp -pl client,server -am clean package
./Spielen.command
```

**Gemeinsam spielen.** Schließe zuerst den Einzelstart. Öffne [Zu zweit.command](Zu%20zweit.command) für beide Profile auf einer lokalen Wiese. **Welt verlassen** führt zur Profilauswahl. Schließe beide Fenster, um den Server zu beenden. Der Spielstand bleibt standardmäßig in `saves/`. [Startoptionen und Sicherung](docs/OPERATIONS_de.md#start)

**Frische Beispiele.** [Nachschub.command](Nachschub.command) und [Muehlenweg.command](Muehlenweg.command) starten je zwei Fenster mit einem [temporären Spielstand](docs/OPERATIONS_de.md#frische-welt).

**Eigenes Modell.** Mit `--models` in einem Fenster [eine Tunika ausprobieren](docs/DEVELOPMENT_de.md#farbe-ohne-neubau-ändern). F7 stellt die Paketfassung wieder her.

**Alte Fensteranordnungen.** Bei der ersten Nachfrage ist **Behalten** ausgewählt. [Entscheidung und spätere Nachfrage](docs/USER_GUIDE_de.md#einsteigen) gelten für dieses Benutzerprofil.

**Weltprojekte.** Erstelle oder öffne eine Autorenwelt mit dem eigenständigen Welteditor. [Autorenprojekte bearbeiten](docs/OPERATIONS_de.md#lokale-autorenprojekte-bearbeiten)

**Getrennte Programme.** Öffne [Editor.command](Editor.command), um [lokale Welten zu bearbeiten](docs/USER_GUIDE_de.md#welteditor). Für den Browser [Kontoserver separat starten](docs/OPERATIONS_de.md#datenbankprofile) und das erste Passwort auf `http://127.0.0.1:8788/` ändern.

[Wegweiser](docs/README_de.md) · [Bau und Prüfungen](docs/DEVELOPMENT_de.md#bauen) · [Rechte und Hinweise](docs/RIGHTS_de.md)

---

[Übersicht](docs/README_de.md) · [![UK](docs/images/uk.png) English](README.md) · [![DE](docs/images/de.png) Deutsch](README_de.md)
