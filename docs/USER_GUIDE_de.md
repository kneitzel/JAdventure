[![UK](images/uk.png) English](USER_GUIDE.md) · [![DE](images/de.png) Deutsch](USER_GUIDE_de.md) · [Übersicht](README_de.md)

# JAdventure spielen

**Aktuelle Bedienung** · [Einsteigen](#einsteigen), [bewegen](#bewegen), [lokal ausrüsten](#ausrüsten), [weiterspielen](#weiterspielen), [Konto im Spielclient](#konto-im-spielclient), [Werkzeuge anordnen](#werkzeuge-anordnen), [Welteditor](#welteditor), [Bauteileditor](#bauteileditor) und [Benutzerkonto im Browser](#benutzerkonto-im-browser). Weitere Kapitel beschreiben Spielziele für die spätere Abnahme. Werkzeugnamen und Bilder dort stammen aus der früheren Oberfläche.

## Inhalt

1. [Einsteigen](#einsteigen)
2. [Bewegen](#bewegen)
3. [Ausrüsten](#ausrüsten)
4. [Weiterspielen](#weiterspielen)
5. [Welteditor](#welteditor)
6. [Bauteileditor](#bauteileditor)
7. [Benutzerkonto im Browser](#benutzerkonto-im-browser)
8. [Konto im Spielclient](#konto-im-spielclient)
9. [Werkzeuge anordnen](#werkzeuge-anordnen)
10. [Magiermodus](#magiermodus)
11. [Spielinhalte bearbeiten](#spielinhalte-bearbeiten)
12. [Nach dem Neustart](#nach-dem-neustart)

## Einsteigen

Für ein privates Spielpaket zuerst das passende Archiv entpacken und [den eingebauten Starter](OPERATIONS_de.md#installation) öffnen. **Kontoabenteuer** verbindet sich mit einer angegebenen Spieladresse. **Drachenwiese** startet den zugehörigen lokalen Dienst. Der Doppelstart öffnet Robin und Mira im selben Spielstand.

Öffne nach der [Einrichtung](OPERATIONS_de.md#installation) im Quellbaum [Spielen.command](../Spielen.command) oder für zwei Fenster [Zu zweit.command](../Zu%20zweit.command). Klicke einen Eintrag an oder wähle ihn mit Tab, Umschalt+Tab oder den Tasten ↑ und ↓ und bestätige mit Enter.

**Alte Fensteranordnungen löschen?** Bei passenden Dateien zeigt das Spiel ihre Anzahl an. Beim Doppelstart fragt nur ein Fenster. Die Dateien können zur lokalen Wiese und zu mehreren Spielkonten in diesem Benutzerprofil gehören. Das Spiel übernimmt die alten Anordnungen nicht.

- **Behalten** ist vorausgewählt. Bei Unsicherheit wähle **Behalten**. Escape oder Schließen lässt die Dateien und deine bisherige Einstellung unverändert.
- **Alte Layouts löschen** entfernt nach erneuter Prüfung nur unveränderte Dateien aus dieser Auswahl. Spielstände, Figuren, Tastenkürzel und neue Anordnungen bleiben erhalten. [Sicherung und Hilfe bei Fehlern](OPERATIONS_de.md#start).
- **Nicht mehr fragen** ist zunächst aus. Erst zusammen mit **Behalten** oder **Alte Layouts löschen** unterdrückt das Häkchen spätere Fragen. Es erlaubt nie das Löschen weiterer Dateien.

Öffne **Alte Anordnungen** im Hauptmenü oder unter **Oberfläche**. Mit **Jetzt prüfen** entscheidest du neu, auch wenn du die Frage abgeschaltet hast. **Wieder fragen** aktiviert die Nachfrage für spätere Starts. **Zurück** verlässt die Einstellungen.

**Allein.** Wähle **Drachenwiese → Robin** oder **Mira**. Du brauchst kein Konto. Alternativ startest du mit `./Spielen.command --player=Mira` nach einer möglichen Layoutfrage direkt auf der Wiese. `--meadow` markiert nur **Drachenwiese** im Hauptmenü.

**Zu zweit.** Schließe zuerst den Einzelstart und öffne **Zu zweit.command**. Nach der möglichen Nachfrage startet je ein Fenster für Robin und Mira. Warte auf **2 von 2 online**. Klicke ins gewünschte Fenster, bevor du die Tastatur benutzt. Beide können [ihre Werkzeuge getrennt anordnen](#werkzeuge-anordnen). Bei der Meldung **Robin ist bereits angemeldet.** bleibt die erste Sitzung aktiv. Kehre mit **Welt verlassen** zur Profilauswahl zurück und wähle einen freien Namen.

**Mit Konto.** Wähle im Hauptmenü **Kontoabenteuer** und [melde dich an](#konto-im-spielclient). Die folgenden Schritte für Fundstücke und Spielstände gelten für die lokale Wiese.

## Bewegen

**Auf der lokalen Wiese.** Klicke auf freien Boden jenseits des Teichs oder auf die gewünschte Stelle unter **Ansicht → Karte**. Deine Figur sucht einen Weg um das Wasser. Ein weiterer Klick ersetzt das Ziel. Bei **Ziel nicht erreichbar** wähle trockenes Land. Bei **Weg blockiert** warte, bis die andere Figur oder der Drache Platz macht, und klicke erneut.

Zoome mit dem Mausrad über der Wiese. Ziehe mit der rechten Maustaste oder drücke die Pfeiltasten über der Spielfläche, um dich umzusehen. Mit **Zentrieren**, Pos1 oder einem Rechtsklick in die Karte folgt die Kamera wieder deiner Figur.

Nutze die Tasten oder die Leiste unten. In schmalen Fenstern öffne **Aktionen**.

| Taste | Schaltfläche | Ergebnis |
| --- | --- | --- |
| 1 | Gehen | Langsam zum Ziel gehen |
| 2 | Laufen | Auch unterwegs das Tempo erhöhen |
| 3 | Angriff | Faustschlag oder Hieb mit dem angelegten Schwert |
| 4 | Block | Mit Schild, Klinge oder Armen schützen |

Ein Tempowechsel behält das Ziel bei. Im Stand siehst du kurz die Gangart. Angriff und Block unterbrechen den Weg kurz und verursachen keinen Schaden. Beobachte den Jungdrachen beim Gehen, Laufen, Fliegen, Landen und Feuerspeien. Sein Feuer ist harmlos. Auch im Flug versperrt er den Weg unter seinem Körper.

**Im Kontoabenteuer.** Klicke auf freien Boden oder ein Feld in **Ansicht → Karte**. Ein goldener Ring zeigt sofort das Ziel in der Szene und auf der Karte. Bei Ablehnung verschwindet der vorläufige Ring. Erst nach Bestätigung läuft deine Figur los. Ein weiterer Klick lenkt sie um, auch ins Dunkel. Der Server kann dich vor einer Sperre anhalten. Versuche bei **Ziel nicht erreichbar** ein trockenes Feld. Der Ring garantiert keinen Weg.

**Tempo wechseln.** Drücke 1 zum Gehen, 2 zum Laufen oder wähle unten **Sprint**. Bei wenig Platz öffne **Aktionen**. Halte W über freiem Boden, um zum Punkt unter dem Zeiger beim Tastendruck zu gehen. Lass zum Anhalten los. Mit X oder **Stopp** hältst du auch nach einem Klick an.

**Ziel wählen.** Klicke auf eine Markierung, einen Namen oder eine Zeile in **Ansicht → Umgebung**. Eine Nummer unterscheidet Namensvetter. Bei einem gemeinsamen Schild wähle mit ↑, ↓ und Enter. Rechtsklick öffnet die Aktionen. Ein türkiser Ring zeigt deine Auswahl. **Nur Sicht** erlaubt keine Aktion. Tab wechselt zwischen Gegnern, Umschalt+Tab geht zurück. S wählt dich selbst. F merkt das Ziel, Umschalt+F ruft es ab. Bei Sichtverlust verfällt diese Auswahl. Strg+Tab wechselt zu den Bedienelementen. Escape schließt zuerst das Menü und löst dann die Auswahl vor dem Verlassen.

**Bewusst angreifen.** Lass **NPC-Schutz an**, um freundliche NPCs zu schützen. Schaltest du ihn aus, kannst du sie angreifen. Die Figur behält die Wahl auf diesem Gerät. Prüfe den Schalter beim Wiedereintritt. Beim Wiedereinschalten sendet das Spiel auch nach einem Zielwechsel einen Stopp für den laufenden Angriff auf einen freundlichen NPC. Nach einem solchen Angriff kann dabei auch ein späterer Lauf enden. Klicke erneut zum Weitergehen. Ein Doppelklick auf ein einzelnes Ziel oder 3 greift einmal an. Halte die Leertaste für weitere Angriffe. Lass los oder drücke X zum Stoppen. Mit 4 blockst du. Verliert das Fenster den Fokus, enden gehaltene Bewegung und Angriff.

**Jungdrachen beobachten.** Im Kontoabenteuer kannst du unter seinen ausgebreiteten Flügeln hindurchgehen. Ist der Landeplatz besetzt, bleibt er in der Luft. Sobald er die Flügel anlegt, kann er den Weg wieder versperren. Der goldene Funkenstrahl ist harmlos. Rote Fangzähne und **Biss** kündigen einen Angriff an. Ob er trifft, entscheidet der Server. Verschwindet der Drache aus deiner Sicht, verschwinden auch Funken und Warnung.

**Abnahmeziel im Kontoabenteuer.** Die folgenden weiteren Interaktionen stehen noch aus.

**Beobachten im Stehen.** Du kannst stehen bleiben, wenn sich eine Tür öffnet oder eine Figur nähert. Geteilte Beobachtungen verschwinden, sobald die Freigabe endet. Wenn sich die Ansicht beim Aufnehmen neu aufbaut, prüfe zuerst dein Inventar.

**Gehen und Aufnehmen.** Die Markierung zeigt deinen Klick sofort. Deine Figur geht nur so weit, wie der Server bestätigt. Unterscheide gleichnamige Figuren an der Nummer neben dem Namen auf der Karte oder in der **Umgebung**. Nach Sichtverlust musst du sie neu auswählen. Hebt jemand ein Schwert auf, verschwindet es für alle vom Boden. Nur der Eigentümer sieht es im Inventar. Warte nach einem Verbindungsabbruch auf die automatische Belegprüfung. Schau vor einem neuen Versuch im Inventar nach, welche Mengen du jetzt besitzt.

**Auf einem anderen Gerät.** Schwenke zu einem bekannten Ort und warte, bis der fehlende Kartenteil geladen ist. Eine graue Brücke kann sich seit deinem letzten Besuch verändert haben. Geh näher heran, um das zu prüfen. Endet die Gruppensicht, siehst du dort wieder deine eigene frühere Beobachtung, sofern du eine hast.

**Nach dem Ende der Gruppensicht.** Eine Brücke kann grau werden und wieder so aussehen wie bei deinem letzten eigenen Besuch. Geh näher heran, um ihren heutigen Zustand zu sehen. Prüfe nach einer unterbrochenen Aufnahme dein Inventar, bevor du erneut handelst. Der Beleg bestätigt, was damals geschah.

**Um die Ecke schauen.** Du kannst die Wand sehen, während der Boden dahinter dunkel bleibt. An einer Feldkante kann jede Seite den Blick versperren. Ein Fels kann über sein Feld hinausragen. Gehe seitlich, um den Anweg zu prüfen. Geteilte Sicht verschwindet mit der Freigabe. Deine eigene Erkundung bleibt erhalten.

**Sicht.** Beobachte beim Näherkommen die **Umgebung**. Eine **Gestalt** kann sich als Mensch, Ork oder Drache zeigen. Näher erkennst du den Namen und bei einer Spielfigur Körperform und Klassenmerkmal. Das Klassenmerkmal bleibt über ausgerüsteter Rüstung und mit leeren Händen sichtbar. Ein Fund erscheint zunächst als **Gegenstand**. Gehe näher heran, bis du das Stück auswählen kannst. Um den Schild auf der Wiese zu sehen, gehe um die Felsen bis 13 / 9,5. Dort können beide Konten ihn sehen. Nur wer ihn zuerst aufnimmt, behält ihn. Im Grenzland markiert ein fernes **Licht** das Leuchtfeuer. Du kannst es nicht mitnehmen.

**Erkunden.** Klicke in der Spielansicht oder auf der Erkunderkarte auf eine dunkle Stelle. Der Ring zeigt als Vorschau dein Ziel. Deine Figur geht über persönlich bekannten Boden bis zum Erkundungsrand, schaut erneut und setzt den Weg nach Möglichkeit fort. Geliehene Sicht allein verlängert den Weg nicht. Beim Tempowechsel bleibt das Ziel bestehen. Ein neuer Klick ersetzt es.

Im Kontospiel können andere Spieler durch dich hindurchgehen. Landet ein Drache im Weg, wartet deine Figur bis zu fünf aktive Schritte, normalerweise eine Viertelsekunde. Bleibt die Sperre, versucht sie ohne Fortschritt bis zu zwei Umwege. **Weg blockiert** beendet die Reise. Wähle einen anderen Weg. **Ziel nicht erreichbar** lehnt das Ziel nach jetzigem Wissen ab. Bei **Suchgrenze erreicht** war die Suche zu aufwendig. Wähle einen näheren Punkt und versuche es erneut.

**Grenzland.** Im Dorf liegt die Taverne südlich der Straße bei 28 / 10. Folge der Straße nach Osten durch den Wald zur Brücke bei 64 / 15. Hinter dem Fluss öffnet sich die Höhle nördlich der Straße bei 81 / 18. Gehe an der Ruine vorbei nach Osten, bis der Boden beim Drachen rot wird. Deine Position siehst du unter **Charakter**.

Das Tempo kann vom Boden abhängen. Bei 50 Prozent Tempo dauert dieselbe Strecke durch einen Sumpf doppelt so lange. Ein durchsichtiges Feld kann den Weg versperren, ein begehbares die Sicht. Die Erkunderkarte merkt sich die zuletzt gesehene Version.

Die Taverne hat auch einen Westeingang bei 25 / 8. Das Zweihandschwert liegt dort, wenn es verfügbar ist.

## Ausrüsten

1. Klicke auf der lokalen Wiese auf das **Einhandschwert** bei den Felsen oder seine Beschriftung. Deine Figur geht zum Fund. Warte, bis das Schwert im **Inventar** erscheint. Nur du siehst den Inhalt.
2. Klicke im **Inventar** auf die Zeile mit **Anlegen**. Nun sieht die andere Figur das Schwert. Hole den **Schild** bei den Bäumen und lege ihn an. Probiere **4 Block**. Sammle **Brustrüstung** und **Beinrüstung** und lege sie getrennt an.
3. Hole das **Zweihandschwert** hinter dem Teich. Beim Anlegen kehren Einhänder und Schild ins Inventar zurück. Öffne **Ausrüstung** über **›** oder **Ansicht**. Beide Hände zeigen dieselbe Nummer. Klicke in einer der beiden Zeilen auf **Ablegen**. Der Zweihänder kehrt als ein Stück ins Inventar zurück. Beide Rüstungsteile bleiben angelegt.

**Mit der Tastatur.** Halte den Mauszeiger über den Inhalt von **Inventar** oder **Ausrüstung**. Wähle mit ↑ oder ↓ eine Zeile und drücke Enter zum Anlegen oder Ablegen. Mit dem Mausrad oder den Pfeilen im Werkzeug blätterst du durch längere Listen. Ein Klick auf eine belegte Zeile führt die Aktion sofort aus.

**Wettlauf.** Klicken beide in der [gemeinsamen Spielwelt](SPECIFICATION_de.md#gemeinsame-spielwelt) denselben Schild an, bekommt ihn nur eine Figur. Er verschwindet in beiden Ansichten vom Boden. Bei **Bereits aufgenommen** war die andere Figur schneller. Bei **Inventar voll** bleibt der Fund liegen.

## Weiterspielen

Wähle **Welt verlassen** oder drücke Escape bei geschlossenen Menüs. Deine Figur verschwindet für den Mitspieler. Wähle dein Profil erneut, um weiterzuspielen. Escape führt von der Profilauswahl ins Hauptmenü. **Beenden** oder Escape schließt das Fenster. Beim Doppelstart kann die andere Figur weiterspielen, bis auch das zweite Fenster geschlossen wird.

Starte mit demselben Spielstand. Deine Figur kehrt zur gespeicherten Position oder einem freien Platz in der Nähe zurück. Prüfe Inventar und Ausrüstung auch nach einem Verbindungsabbruch. Jeder Standardfund gehört nach der Aufnahme dauerhaft einer Figur, auch wenn sie abgemeldet ist. **Ablegen** legt ihn in ihr Inventar zurück.

**Frische Beispiele.** Beide Beispiele verwenden [eigene temporäre Spielstände](OPERATIONS_de.md#frische-welt). Beim nächsten Start des Beispiels beginnt eine neue Partie.

- **Nachschub.command** bietet zwei Schilde. Nimm den westlichen Schild und drei Sekunden später seinen Ersatz auf. Die Nummer hinter `#` unterscheidet die Stücke während dieses Besuchs. Vergrößere das Werkzeug und markiere eine Zeile mit den Pfeiltasten, um unten die dauerhafte ID zu sehen. Lege zuerst den ersten Schild an, dann den zweiten. Der erste kehrt ins Inventar zurück. Der östliche erscheint nur einmal.
- **Muehlenweg.command** startet mit einer unsichtbaren Sperre. Gehe zur Brücke. Probiere denselben Weg mit `./Muehlenweg.command frei` ohne Sperre. Der Schild erscheint in beiden Varianten fünf Sekunden nach der Aufnahme erneut.

## Welteditor

Öffne JAdventureEditor oder [Editor.command](../Editor.command) ohne Spielstart. Beide öffnen den Mühlenweg als geschützte Vorlage. Lege mit **Speichern unter** eine eigene Welt an. Onlinewelten bleiben unverändert. **Öffnen** lädt eine bestehende Welt. Speichere zuerst eine Kopie, falls du das Original behalten möchtest.

![Editor mit Bauteilpalette, Brücke und aktivem Level](images/world-editor.png)

1. Mit **Neue Karte** Karten-ID, erstes Bauteil, Spalten und Zeilen in **Bauteilen**, Level-ID und Titel angeben. Für IDs Kleinbuchstaben, Zahlen und Bindestriche verwenden. Die drei Startorte in der unter der Karte angezeigten Reihenfolge anklicken. **＋ Neu** im Levelbereich legt ein weiteres Level auf einer vorhandenen Karte an.
2. Links ein Vorschaubild wählen und auf einen oder mehrere Plätze klicken. Die Palette zeigt passende Teile aus dieser Datei. **Raster** schaltet die Linien um. **+** und **−** zoomen. Ein Klick auf die Prozentzahl passt die Karte ein. Geländeänderungen gelten für alle Level derselben Karte.
3. Rechts das aktive Level wählen. Auf einen Namen und dann auf den Zielort klicken. **Fundstelle** setzt ein sammelbares Stück. Typ wählen und für ein einmaliges Angebot die Sekunden leer lassen. Eine positive ganze Zahl aktiviert Nachschub. **Gegenstand** setzt ein festes Objekt. Für eine unsichtbare Sperre **Im Spiel sichtbar** abwählen und **Blockiert den Weg** aktiviert lassen. Der Editor zeigt einen gestrichelten Kreis.
4. **Esc** wechselt zur Auswahl. Eine Marke auf ein anderes Feld ziehen oder über den Stift genaue X/Y-Werte eingeben. Das Kreuz entfernt eine Fundstelle oder ein festes Objekt. Die gebogenen Pfeile nehmen Änderungen zurück oder wiederholen sie.
5. Meldung am unteren Rand prüfen. Ein gesperrter Start oder eine fehlende Platzierung verhindert das Speichern der ganzen Datei. Das genannte Level korrigieren und **Speichern** wählen. Bei der Vorlage fragt der Editor zuerst nach einem neuen Dateinamen. **Speichern unter** wechselt zur gespeicherten Kopie. [Mit der eigenen Welt spielen](OPERATIONS_de.md#start).

**Tür und Schloss einrichten.** In der Kantenpalette **Tür** wählen und eine Feldkante anklicken. Den automatischen, persönlichen oder gemeinsamen Zustand und das Schloss wählen. Automatische Türen öffnen in öffentlichen Maps für eine Figur und in privaten Instanzen für die ganze Gruppe. Das Schloss kann einen einfachen oder verzierten Schlüssel verlangen und ihn beim Öffnen verbrauchen. Per Rechtsklick im Editor die Einstellungen ändern. Im Spiel herangehen und das Türblatt anklicken.

**Persönliche Questfundstelle anlegen.** Unter **Fundstelle** die Option **Persönliche Questfundstelle** wählen und Auftrag, Phase und Sammelziel eintragen. Für den wiederholbaren Beispielauftrag zwei Fundstellen mit `blumenweg`, `sammeln` und `rose` setzen. Auf der freigegebenen Map im Questbuch **Blumenweg annehmen** wählen. Beide Blumen aus der Nähe sammeln und den fertigen Abschnitt im Questbuch abschließen. Jede berechtigte Figur erhält eigene Blumen, die nur den Questfortschritt erhöhen.

**Gemeinsame Etappenziele für eine private Map setzen.** **Etappenziel** wählen und stabile Kennung, Titel und Ereignis eintragen. Für Ankunft Koordinaten angeben, für eine Benutzung die Kennung von Objekt oder Tür, für einen Sieg `dragon`. Wählen, welche Etappen erforderlich sind und welche Türen dadurch beim Wiederaufbau geöffnet werden. Wird eine bereits veröffentlichte Etappe umbenannt, unter **Alte Kennung** die vorherige Kennung angeben. Im Spiel zeigt das Questbuch allen Besuchern desselben Durchlaufs die bestätigten Etappen. Ein erreichbares festes Etappenobjekt über das Questbuch benutzen. Eine Tür direkt anklicken.

**Erprobte Map fürs Kontospiel freigeben.** Im Kontobrowser eines Einzelservers als Magier anmelden und **Map-Freigabe** öffnen. Das gespeicherte JSON einfügen, die Level-ID sowie eine stabile Map-Kennung, das öffentliche Ursprungslevel und erreichbare Eingangskoordinaten eintragen. **Prüfen** wählen und Herkunft, Koordinaten und vorgeschlagene Version vergleichen. **Version freigeben** veröffentlicht die Fassung. **Verwerfen** verwirft die Prüfung. Im Spiel bis auf zwei Meter an den Eingang herangehen und den Übergang benutzen. In einer öffentlichen Map führt der Startpunkt Robin zum veröffentlichten Eingang zurück. Für eine private Map lässt sich zusätzlich ein **Sondereingang** mit Ursprungslevel und Koordinaten einrichten. Beide Einstiege verwenden dieselbe Gruppenbindung. Beim privaten Ausstieg kehrt jede Figur zum bestätigten Ausgangspunkt ihres Aufenthalts zurück. Eine spätere Fassung behält die Map-Kennung und die veröffentlichten Einstiege.

Öffne **Wandbauteile**, wähle ein Modell und klicke an die passende Feldkante. Für eine Ecke klickst du auf den Gitterpunkt. Mit **Drehen** oder **R** änderst du die Ausrichtung um 90 Grad. Eine gerade Wand und eine Ecke sperren die Überquerung an der Feldkante. Ein offener Durchgang ist frei. Mit **Wandbauteil entfernen** und einem Klick auf die Kante löschst du das Bauteil. Die gebogenen Pfeile nehmen die Änderung zurück oder stellen sie wieder her. Beim Speichern gelten die Kanten für alle Level dieser Karte.

Öffne [hofanlage.json](examples/hofanlage.json) im Editor. Unter **Level** wählst du den Gartenhof mit Eingangshalle oder das Verlies mit Schlüsseltür und zwei Questblumen. Verwende [die lokalen Startoptionen](OPERATIONS_de.md#start), um eines der Level mit einem eigenen Spielstand zu öffnen.

## Bauteileditor

[Editor.command](../Editor.command) öffnen. Links unter **Bauteile** mit **＋ Neu** eine Grasfläche in der aktuellen Bauteilgröße anlegen. Über **Bearbeiten …** oder Rechtsklick auf ein Vorschaubild ein bestehendes Teil öffnen.

![Gemalter Übergang mit zwei Fundstücken](images/parts.png)

1. Eine freie ID wie `waldsteg` vergeben. Die ursprüngliche ID ändert beim Übernehmen alle Vorkommen. Eine neue ID erzeugt eine Kopie. Für andere Abmessungen **Größe ändern …** und eine neue ID verwenden. Der Ursprung links unten bleibt erhalten. Überstehendes Gelände wird abgeschnitten. Betroffene Platzierungen vorher versetzen oder entfernen.
2. **Wasser** auswählen und über die Felder ziehen. Mit **Brücke** einen Übergang bauen. **Weg** und **Gras** sind begehbar. Das Feld links unten ist (0,0). Die gebogenen Pfeile nehmen einen Pinselstrich zurück oder wiederholen ihn.
3. Links ein Hindernis oder Fundstück wählen und die gewünschten Felder anklicken. Hindernisse blockieren mit einer Kreisfläche. Ein Fundstück ist zunächst einmalig. Zum Versetzen rechts den Eintrag und dann ein Zielfeld anklicken. Über den Stift genaue X/Y-Werte, Modell und Radius oder Gegenstandstyp und Sekunden bis zum Nachschub einstellen. Das Kreuz entfernt den Eintrag. **Esc** beendet das Werkzeug.
4. **Abbrechen** verwirft die lokalen Änderungen. **Übernehmen** fügt das Teil dem Weltentwurf hinzu. Bei passender Größe ist es als Pinsel aktiv. Auf die gewünschten Kartenplätze klicken. Bei einer anderen Größe über **Neue Karte** das Teil als Anfangsbelegung wählen. Übernommene Platzierungen im Bauteileditor ändern. Für Ergänzungen in nur einem Level die Levelwerkzeuge verwenden.
5. Weltstatus prüfen und **Speichern** wählen. Der Server prüft alle Vorkommen. Ein Hindernis am Rand kann einen benachbarten Start oder Fundort sperren. [Ergebnis prüfen](ACCEPTANCE_de.md#p11-bauteileditor).

Unter **Boden** zusätzlich Erde, Kies, Pflaster, Fels, Schlamm, Uferübergang, Steinplatten und Holzdielen wählen. Diese Flächen sind wie Gras begehbar und werden mit dem Bauteil gespeichert.

## Benutzerkonto im Browser

Beim Datenbankserver die angezeigte Webadresse öffnen. **Neues Konto erstellen** wählen, privaten Benutzernamen und Passwort mit 12 bis 256 Zeichen eingeben und **Registrieren** drücken. Mit **Anmelden** einsteigen. Bei geschlossener Registrierung an den Betreiber wenden. Einmalpasswort vor weiteren Aktionen über **Passwort ändern** ersetzen. Zum Verlassen **Abmelden** wählen. Die lokale Drachenwiese steuerst du im Spielfenster.

## Konto im Spielclient

1. Öffne **Kontoabenteuer**. Prüfe vor dem Passwort die **Serveradresse**. Nutze `ws://127.0.0.1:8787` für einen lokalen Datenbankserver. Für entfernte Server verwende die `wss://`-Adresse des Betreibers mit gültigem Zertifikat. **Letzte** wechselt zwischen bis zu zehn erfolgreichen Adressen. Ein Adresswechsel leert das Passwortfeld.
2. Fülle **Benutzername** und **Passwort** aus. Tab wechselt zwischen Feldern und Schaltflächen. Enter im Feld **Passwort** meldet dich direkt an. Zur Registrierung wähle **Neues Konto erstellen** mit einem Passwort von 12 bis 256 Zeichen. Gib es nach der Bestätigung erneut unter **Passwort** ein und wähle **Anmelden**.
3. Ersetze bei Aufforderung zuerst dein Einmalpasswort. Gib es unter **Aktuelles Passwort** ein, fülle **Neues Passwort** aus und wähle **Passwort ändern**. Enter in **Neues Passwort** sendet die Änderung ebenfalls. So kannst du dein Passwort auch später freiwillig ändern. **Spielfiguren** öffnet deine Liste, **Zum Konto** führt zurück und **Abmelden** beendet die Sitzung.

Bei „Serveradresse prüfen“ Schema, Rechner und optionalen Port (1 bis 65535) prüfen. Pfade und Zugangsdaten weglassen. Bei „Server nicht erreichbar“ mit dem Betreiber Dienst und Zertifikat prüfen. Bei „Anmeldung fehlgeschlagen“ Konto prüfen und Passwort neu eingeben. Ein Fehlversuch ersetzt den letzten funktionierenden Server nicht.

**Bereits angemeldet?** Mit **Abbrechen** bleibt das andere Spiel aktiv. **Sitzung übernehmen** beendet dort die Steuerung. Der Browser bleibt angemeldet. Warte bei Verbindungsverlust bis zu 30 Sekunden auf **Verbindung wiederhergestellt**. Abbruch oder Fristablauf führt zur Anmeldung. Probiere bei einem unterbrochenen Passwortwechsel zuerst das neue Passwort. Der Client wiederholt den Auftrag nicht.

**Figur erstellen.** Wähle **Neue Figur**. Nutze **Gestalt** für die Vorschau als männlicher oder weiblicher **Mensch** oder **Ork**. Wähle deine dauerhafte Klasse und prüfe Startwaffe und Vorräte. Die Klassenwahl nennt das Merkmal der Vorschau, etwa Schulterplatten, Spitzkragen, Stola, Schultermantel oder Sonnenwappen. Beide Rassen haben dieselben Startwerte und nutzen dieselbe Ausrüstung. **Körper** verändert nur die örtliche Vorschau. Gib einen öffentlichen Namen mit einem Buchstaben am Anfang ein. Erlaubt sind bis zu 32 Buchstaben, Ziffern, Binde- oder Unterstriche. **Abbrechen** verwirft die Eingabe. **Figur erstellen** speichert sie dauerhaft. Ist der Name vergeben, korrigiere ihn direkt. Eine andere Großschreibung genügt nicht. Bei vollem Konto verschwindet die Anlage.

**Ansehen oder auswählen.** Mit **Zurückblättern** und **Weiterblättern** siehst du die nächste Figur. Probiere **Farbe**, **Bau**, **Gangart** und **Pose** aus. Das ändert nur die Vorschau und wird beim Wechsel zurückgesetzt. Wähle **Figur auswählen** und warte auf **Ausgewählt**. Öffne nach einer Unterbrechung erneut **Spielfiguren**. Prüfe mit **Liste aktualisieren** den Stand, bevor du etwas erneut änderst.

**Kleidung anprobieren.** Wechsle unter **Spielfiguren** mit **Alle** zwischen **Basis**, **Waldläufer** und **Ritter**. Mit **Teil** wählst du einen Bereich und mit **Stil** ersetzt du nur diesen Bereich. Setze zum Beispiel dem Waldläufer einen Ritterhelm auf. **Gemischt** kennzeichnet die Kombination. **Farbe** färbt die Tunika. Mit Tab erreichst du die Knöpfe und mit ← oder → blätterst du in beide Richtungen.

**Ausrüstungsstufen vergleichen.** In der Figurenvorschau die Ausrüstung bis **Dolch** oder **Robe + Stiefel** durchschalten. Über **Qualität** alle sechs Stufennamen und ihre Modelldetails ausprobieren. Die Wahl ändert die Vorschau. In der Kontowelt zeigen identifizierter Dolch und identifizierte Robe das Detail ihrer bestätigten Stufe. Die Stufenbezeichnung mit Ziffer gilt ebenso für Bodenfund, Inventar und Handel.

**Eigenes Modell ausprobieren.** [Ordner vorbereiten](DEVELOPMENT_de.md#farbe-ohne-neubau-ändern). Im Projektstamm `./Spielen.command --models="$HOME/JAdventure-Models"` starten. **Basis**, keine Rüstung und Farbe **Standard** wählen. F6 zeigt oder schließt den Hinweis, F7 stellt alle Paketmodelle wieder her und F8 liest den Ordner neu. Am Mac bei Bedarf fn halten. Bei Fehlern stehen Modellkennung und Grund in der Zeile mit **Paket**. Die übrigen Modelle funktionieren weiter. Die Wahl gilt nur für diesen Prozess. Beim nächsten Start die Option weglassen.

**Beide Hände prüfen.** Wähle **Ohne Ausrüstung** und blättere bis **Schwert + Schild**, dann zum **Zweihänder**. Probiere **Gangart** und **Pose** aus. Beide Hände folgen jetzt derselben Klinge. Vergleiche **Brustpanzer**, **Beinpanzer** und **Rüstung + Klinge**. Mit **Ohne Ausrüstung** werden verdeckte Kleidungsstücke wieder sichtbar. Die Anprobe gibt dir keine Gegenstände. In der Welt siehst du die vom Server bestätigte Ausrüstung.

**Figur löschen.** Wähle die Figur, drücke **Figur löschen …** und prüfe den angezeigten Namen. **Abbrechen** erhält alles. Ein offener Händlerauftrag verhindert das Löschen. Warte die Klärung ab, wähle die Figur erneut aus und bestätige noch einmal. **Endgültig löschen** entfernt Figur, Position, Inventar und Ausrüstung dauerhaft. Andere können den Namen wieder verwenden. Nach spätestens 60 Sekunden schließt der Dialog. Suche die Figur und fordere das Löschen erneut an. Nach Verbindungsverlust zuerst die Figurenliste prüfen.

**Welt betreten.** Öffne **Spielfiguren**. Steht neben deiner Figur **Vorschau**, wähle zuerst **Figur auswählen**. Bei **Ausgewählt** drücke **Welt betreten**. Hat eine ältere Figur noch keine Klasse, drücke **Klasse wählen**. Prüfe Startwaffe und Vorräte vor **Dauerhaft wählen und eintreten**. **Abbrechen** lässt die Klasse offen. Prüfe bei abgelehntem Eintritt die Auswahl vor dem nächsten Versuch.

**Ansehen und zurückkehren.** Deine Figur steht im goldenen Ring. Schwerter, Schilde und Rüstungen erkennst du am Körper und auf dem Boden. Auch Dolch, Streitkolben, Kurzbogen, Stab und Zauberstab haben eigene Modelle. Die Schlüssel haben zwei Bodenformen. Stiefel, Reisemantel und Robe verändern beim Anlegen den passenden Kleidungsbereich. Andere sichtbare Fundstücke ohne Modell erscheinen bernsteinfarben. Türkis markiert Figuren ohne dargestellten Körper. **Ansicht → Charakter** zeigt Größe, Radius, Sicht und Sichtbarkeit. Mit einem weiteren Klick auf **Charakter** schließt du die Details. **Welt verlassen** oder Escape ohne aktives Ziel, Menü oder Ziehvorgang fordert die Rückkehr zur Liste an. Warte auf die Liste, bevor du die Figur wechselst. Verhindert ein Kampf den Austritt, warte das Ende der Sperre ab.

**Umschauen.** Die Kamera blickt nach Norden. Drehe das Mausrad über der Welt, um zwischen 50 und 150 Prozent zu zoomen. Bei **Folgen** bleibt der goldene Ring in der Mitte der nach dem Andocken verfügbaren Fläche. Ziehe den Boden mit der rechten Maustaste oder schwenke mit den Pfeiltasten um drei Meter. Mit Umschalt sind es 32 Meter. Bei **Frei** zoomst du um den Bodenpunkt unter dem Zeiger, bis die Kamera den Levelrand erreicht. Figur und Laufziel bleiben beim Schwenken an ihrem Ort. Figuren, Jungdrachen und Gegenstände erscheinen bei gleicher Zoomstufe halb so groß. Damit passt mehr Umgebung ins Blickfeld. Die linke und rechte Werkzeugleiste verwenden die eigene UI-Größe.

**Hinter Wänden spielen.** Verdeckt eine Vorderwand deine Figur oder einen nahen begehbaren Bodenpunkt, siehst du die Wand bis zu einem niedrigen Sockel gekürzt. Im Kartenwerkzeug bleibt die ganze Kante eingezeichnet. Eine geschlossene Wand sperrt weiterhin den Durchgang und den Blick auf Figuren dahinter.

**Karte lesen.** Öffne **Ansicht → Karte**. Ziehe ihren Titel zum Andocken an den linken Rand. Der goldene Punkt markiert deine Figur. Außerhalb des Ausschnitts siehst du stattdessen ihre Koordinaten. Mit Rechtsklick in die Karte, Pos1 oder **Zentrieren** folgst du deiner Figur wieder. Die Anordnung bleibt für den nächsten Besuch erhalten.

**Farben verstehen.** Farbige Felder siehst du gerade. Grau zeigt zuletzt bekanntes festes Gelände. Eine erinnerte Brücke kann sich geändert haben. Dunkle Felder sind unbekannt oder nicht verfügbar. Umschauen entdeckt nichts. Melde dich auf einem anderen Gerät am selben Server mit derselben Figur in derselben Instanz an. Warte, bis deine Entdeckungen geladen sind. Vorübergehend geteilte Sicht hinterlässt keine eigene Spur. Eine hellgraue Linie markiert im Kartenwerkzeug die erinnerte Position einer Tür. Aktuelle Darstellung und Türbedienung erscheinen bei erneuter Sicht.

**Verbindung unterbrochen.** Die bisherige Szene verschwindet. Warte, bis deine persönliche Ansicht wieder da ist. Scheitert der Wiederanschluss, melde dich erneut an und prüfe die Auswahl. Du kannst die Welt auch während des Ladens verlassen. Sobald die Szene wieder da ist, kannst du [gehen und Ziele wählen](#bewegen).

**Zwischen festen Servern reisen.** Melde dich im gespeicherten Gebiet an. Melde dich vor dem Serverwechsel im Webbereich ab und verlasse deine Gruppe. Beende einen aktiven Magiermodus und gehe bis auf zwei Meter an 17,5 / 15 heran. Im gewöhnlichen Kampf kannst du den Übergang benutzen. Wähle **Ansicht → Reisen**. Prüfe **Reisepreis · 1 Kupfer** und bestätige mit **Reise bestätigen**. **Abbrechen** in der Preisabfrage führt ohne Belastung zur Ausgangsansicht zurück. Ist das Ziel vor der Buchung voll, gesperrt oder nicht erreichbar, bleibt die Quelle verfügbar. Warte nach der Buchung auf **Reiseziel erreicht** und die Zielansicht, bevor du neue Befehle gibst.

**Nach Verbindungsverlust.** Warte zunächst auf den Wiederanschluss und die Klärung der ursprünglichen Reise. Bei **Ankunft unbestätigt** melde dich mit demselben Konto an der Zieladresse im Anmeldeformular an. Bei **Reise unbestätigt** melde dich erneut an der Quelle an. Für eine noch offene bezahlte Reise kann der Server einen neuen Ankunftsnachweis ausstellen. Prüfe das bestätigte Gebiet und deinen Besitz vor weiteren Aktionen. Ist die Anmeldung nicht verfügbar, warte auf den Betreiber. Eine erneute Buchung könnte eine andere Reise auslösen. Bleibt das Ziel unerreichbar, versuche es nach mindestens 60 Sekunden ab Buchung am Ausgangsserver. Bei sicherer Rückkehr erhältst du den Preis einmal zurück. Bei andauernder Sperre nenne dem Betreiber beide Gebiete und die Zeit. Passwort und Ankunftsnachweis bleiben privat. Seit der letzten Sicherung kann ein Stück des Wegs fehlen. Ein Kampf ohne gesicherten Sieg bringt keine neue Belohnung.

**Gruppen über Gebietsgrenzen.** Lade ein Mitglied auf einem anderen Server mit seinem vollständigen Figurennamen ein. Bei gleichzeitigen Zusagen kann der letzte Platz schon vergeben sein. Lade die Gruppe neu und prüfe die aktuelle Einladung. Lebenswerte anderer Gebiete können kurz fehlen. Sie enthalten keine Position. Gruppennachrichten und Flüstern werden nur live zugestellt. Nach einem Rechteentzug musst du eine erneut freigegebene Magiereinsicht selbst öffnen.

**Wartung angekündigt.** Die Meldung nennt den Termin in UTC. Bei fünf Minuten Restzeit und noch einmal in der letzten Minute erinnert das Spiel daran. Eine begonnene Reise mit dem vorhandenen Nachweis abschließen. Bei Verbindungsverlust vor dem Termin die Sitzung wiederaufnehmen. Bei unklarer Zahlung den Beleg prüfen lassen. Keine zweite Bestellung aufgeben. Die betroffene Instanz nimmt keine neuen Besuche an. Zum Termin endet auch ein offener Kampf. Ohne bestätigten Sieg gibt es keine Belohnung. Nach Freigabe neu anmelden und Standort und Bestand prüfen.

Klicke zum Gehen auf freien Boden. Nach erfolgreichem Wiederanschluss steht dieselbe Figur still.

Auf der Kontowiese kannst du mit anderen Spielern am selben Platz stehen und unter dem fliegenden Drachen durchgehen. Er wartet mit der Landung auf freien Boden. Am Boden versperrt er den Weg. Bei **Weg blockiert** warte, bis er weiterzieht, und klicke erneut.

Dein grüner Ring und dein Name bleiben im Gedränge sichtbar. **+2** bedeutet, dass zwei weitere Spieler bei dir stehen. Klicke den Namen an und wähle eine Figur. Der ausgewählte Name erscheint neben deinem, solange ihr zusammensteht. Unter **Umgebung** siehst du alle in der Nähe. Ein Klick außerhalb schließt die Liste. Auf freier Fläche markiert ein Klick sofort dein Ziel. Deine Figur läuft erst nach Bestätigung durch den Server los.

[Erste Schritte im Dorf](#erste-schritte-im-dorf) · [Figur und Spezialisierungen](#figur-und-spezialisierungen) · [Besitz und Ausrüstung](#besitz-und-ausrüstung) · [Gruppe und Reisen](#gruppe-und-reisen) · [Aktionen und Kampf](#aktionen-und-kampf) · [Tod und Belohnungen](#tod-und-belohnungen) · [Schmied und Handel](#schmied-und-handel) · [Spielinhalte verwalten](#spielinhalte-verwalten) · [Sitzungen und Figurenlöschung](#sitzungen-und-figurenlöschung)

### Erste Schritte im Dorf

**Mit dem Koch sprechen.** Suche den Koch in Erlenbrunn oder Lehmspeer. Ein gelbes Ausrufezeichen zeigt ein Angebot. Wähle mit der rechten Maustaste **Mit dem Koch sprechen**, prüfe die Wahl und bestätige sie im Gespräch. Ein graues Fragezeichen bedeutet, dass der Auftrag läuft. Ein gelbes Fragezeichen zeigt ein erfülltes Ziel. Beim Koch im anderen Ort siehst du denselben Durchlauf mit dem örtlichen Dialog. Im **Journal** kannst du ein Ziel anheften.

**Questgebiet finden.** Hefte das Sammelziel im **Journal** an und öffne **Karte**. Für ein unerforschtes Gebiet zeigt der Kartenrand eine grobe Richtung. Sobald du das Suchgebiet selbst erkundest, markiert eine gelbe Raute bekanntes Gelände. Eine geteilte Karte kann Gelände zeigen, bevor du es selbst gesehen hast. Bis dahin bleibt der Questhinweis grob. Ein persönlich erkannter Lieferant trägt einen gelben Außenring, solange du seinen Fund brauchst. Rot zeigt weiterhin Feindseligkeit und Türkis deine Auswahl. Offene Funde zählen beim Abholen. Mit der benötigten Menge oder nach einem Abbruch verschwinden die Questhinweise.

**Auftrag abgeben oder abbrechen.** Wähle bei zehn Ohren **Abgeben** beim Koch in Erlenbrunn oder Lehmspeer und bestätige im Gespräch. Die Abgabe verbraucht die zehn Ohren und schreibt dir 75 EP und zehn Kupfer gut. Zum Abbruch öffne das **Journal**, wähle **Abbruch prüfen** und bestätige die angezeigte Entscheidung. Ein bestätigter Abbruch löscht die Ohren aus genau diesem Auftrag. Wenn eine Antwort fehlt, wähle **Beleg prüfen**.

**Auftragsfortschritt sehen.** Das **Journal** zeigt bei acht abgeholten Ohren und zwei offenen Funden 8/10. Hole die beiden Funde ab. Das angeheftete Ziel zeigt jetzt 10/10 und erinnert dich an die Rückkehr zu einem Koch. Nach der Abgabe verschwindet es aus **Angeheftet**.

1. Gehe bis auf drei Meter zum Bauern südöstlich vom Start. Wähle unter **Ansicht → Gespräch** zuerst **Mit dem Bauern sprechen**, dann **Finde den Bauern annehmen**. Lies die Vorschau vor **Wahl bestätigen**. **Abbrechen** schließt die unbestätigte Wahl. Zum Fortsetzen das Gespräch erneut öffnen. Endet das Angebot nach einer Änderung, Kontaktverlust oder 30 Sekunden, öffne vor der Bestätigung ein frisches Menü.
2. Öffne das Gespräch erneut und wähle **Mühlenhinweis untersuchen**. Der geteilte Hinweis erreicht lebende verbundene Gruppenmitglieder in derselben Instanz bis zu 30 Meter entfernt, wenn ihr aktuelles Kapitel ihn braucht. Bestätige deinen eigenen Weg. Für den Briefweg hole den Brief unter **Beute und Wiederkehr** ab und wähle in **Ansicht → Journal** beim Schmied westlich vom Start **Brief übergeben**. Für den Mühlenweg wähle **Hilfe holen** im Journal beim Bauern.
3. Blättere im **Journal** mit **Nächste Seite** und **Vorherige Seite**. Laufende Kapitel bleiben auf jeder Seite. Wähle **Ziel anheften** und öffne **Ansicht → Angeheftet**, um das Ziel kompakt zu sehen. Die Anheftung bleibt für dieselbe Figur bei der nächsten Anmeldung erhalten. Pro Figur kannst du bis zu 20 laufende Aufgaben anheften. Wähle deine Belohnung, sobald das Kapitel sie anbietet. Zwischen Kämpfen steht **Heilplatz beim Bauern nutzen** zur Verfügung.

**Wenn eine Antwort fehlt.** Wähle **Beleg prüfen** für dieselbe Gesprächswahl, Abgabe oder Wiedergutmachung. Der Wiederanschluss derselben Figur stellt diese Abfrage wieder bereit. Lies das Ergebnis und lade vor einer neuen Wahl das **Journal** neu. Bei fehlendem oder nicht erreichbarem Beleg zuerst frische Ansicht und eigenen Besitz prüfen.

**Tagesauftrag und Ruf.** Wähle beim Bauern im **Journal** **Tagesauftrag annehmen**. Sammle drei neue Eicheln aus diesem Durchlauf und liefere die mitgeführten vor Mitternacht UTC ab. Du kannst einen Teil abgeben und mit dem Rest zurückkehren. Nach der letzten Abgabe kannst du den Lohn einmal wählen. **Ansicht → Fraktionen** zeigt Ruf, Rang, Dienste und deine eigenen lokalen Fahndungen. Beim Bauern für den gewählten Vorfall **50 Kupfer zahlen** oder **Tagesabschluss einsetzen**. Nach dem Ausgleich bleibt der frühere Rufverlust. Prüfe bei einem Seitenwechsel beide Folgen in der Vorschau.

**Abenteuer fortsetzen.** Nimm nach der ersten Belohnung **Die Drachenwache** im **Journal** an. Öffne beim Schmied die **Werkstatt** und wähle **Grundkurs** und **Anleitung lesen**. Sammle zweimal Erz und einmal Holz. Lade den Bestand, prüfe ein Kurzschwert und wähle **Einheit bestätigen**. Bekämpfe den Drachen mit Helfern, hole den Lohn ab, nimm **Heimkehr** an und kehre zum Bauern zurück.

### Figur und Spezialisierungen

**Startgebiete in JAdventure.** Eine menschliche Figur erscheint am Marktplatz von Erlenbrunn, ein Ork an der Feuerstelle von Lehmspeer. Deine Klasse kann einen eigenen Startpunkt haben. Beim Fortsetzen verwendet das Spiel deinen letzten zulässigen Aufenthaltsort. Wenn vor dem ersten Eintritt ein Bewohner den vorgesehenen Punkt blockiert, versucht der Server den Eintritt kurz erneut und meldet anschließend, falls der Platz noch belegt ist.

**Jagd im Startgebiet.** Hasen und Ratten können früher wiederkehren, wenn mehr Gruppen oder einzelne Figuren in ihrem Gebiet aktiv jagen. Ein kürzlich ausgelöster Angriff oder eine Tötung zählt, solange du noch dort bist. Auftragsannahme und bloße Nähe lassen die Frist unverändert. Wölfe und Alphawölfe haben feste Fristen. Ein neues Tier wartet kurz, bevor es selbst angreift, und kann bei einem Angriff sofort reagieren. Jede Gruppe zählt dabei einmal. Eine vorgezogene Wiederkehr bleibt auch nach dem Wegzug eines Jägers bestehen.

**Ausrüstung verbessern.** Öffne nahe einem örtlichen Händler die **Werkstatt**. Wähle das Stück sowie Zusatz oder Edelstein. Prüfe den alten und neuen Wert und bestätige den Auftrag. Ein ruhender Zusatz erscheint weiterhin am Stück. Der Grundgegenstand bleibt nutzbar, wenn du dessen Voraussetzungen erfüllst. Beim Verkauf einer bewerteten Waffe mit eingesetztem bewertetem Stein bestätigt die Vorschau beide Stücke.

**Weg zwischen den Siedlungen.** Folge dem Weg selbst bis zum Ausgang. Gehen und Klickwege wechseln dort kostenlos das Gebiet. Deine Gruppe und der Chat bleiben verfügbar. Der Zielname erscheint kurz. Ist das Ziel gesperrt, bleibst du im bisherigen Gebiet und erhältst einen Hinweis. Verlasse die Ausgangsfläche und betritt sie erneut, wenn der Weg wieder offen ist.

Wird eine ältere Figur ohne Klasse an einem gesperrten oder vollen Gebiet abgewiesen, kannst du beim nächsten Versuch weiterhin eine Klasse wählen.

Ein Krieger bleibt beim Wechsel der Spezialisierung Krieger. Wechsle zwischen freigeschalteten Richtungen außerhalb des Kampfes. Die Berechtigung zur Bearbeitung von Spielinhalten ist unabhängig von der Klasse Magier.

**Klasse.** Eine Figur ohne Klasse wählt vor dem Betreten einmalig. Öffne **Ansicht → Entwicklung**, um Klasse, Erfahrung, Attribute und freie Punkte zu sehen. Klicke auf Richtung oder Attribut, um die Möglichkeiten durchzugehen. Bei goldenem Rahmen wählt Tab ein Element, die Pfeile wechseln den gewählten Wert oder scrollen und Eingabe löst die gewählte Aktion aus. Bestätige einen Punkt mit **Punkt vergeben**. Der Server prüft dabei den angezeigten Punktestand und die Stufe. Lies den neuen Stand, bevor du den nächsten Punkt vergibst.

**Krieger.** Drücke in Fähigkeiten mit Schild auf Deckung und erneut zum Senken. In Deckung bewegst du dich halb so schnell und setzt normale Angriffe aus. Wähle im Abstand einer Sekunde Offensiv, Defensiv oder Ausgeglichen. Wähle vor Schwerer Schlag einen Gegner und vor Bewachen einen Verbündeten. Weitere feindliche Ziele musst du ausdrücklich freigeben.

**Magier.** Wähle nach einem Gegner unter Fähigkeiten den Feuerballrang. Bleibe bis zur Auslösung stehen. Klicke mit Strg auf sichtbaren Boden für Blinzeln oder Flammenfeld. Beobachte Reservierung, Schulsperre, Barriere und Restdauer des Geists. Der Geist kann folgen, ein freigegebenes Ziel angreifen oder warten.

**Priester.** Wähle dich selbst oder ein sichtbares Mitglied in Reichweite. Prüfe unter Fähigkeiten Leben, Restschutz, ausstehende Erneuerungen und entfernbare Zustände. Bleibe für Grundheilung stehen. Auch bei vollem Leben kostet sie Mana.

**Schurke.** Baue vor dem Abschlussstoß mit Schneller Schnitt Punkte auf. Bei einem Zielwechsel bleiben sie bis zum Kampfende erhalten. Schleichen bietet keine Garantie gegen nahe Wachen. Lege vor dem Zielen Bogen und Pfeile an. Bewegung bricht einen gezielten Schuss ab.

**Paladin.** Bleibe für Handauflegen stehen. Wähle eine Aura erneut zum Ausschalten. Prüfe Empfänger und konkurrierenden Schutz unter Fähigkeiten. Wähle für Schutzbund oder Opfer des Lichts ein anderes lebendes Mitglied. Bei 180 Höchstleben brauchst du vor dem Opfer mindestens 28.

**Ausbildung.** Gehe außerhalb des Kampfes zum Bauern und wähle unter **Entwicklung** eine Richtung. Wähle ab Stufe zehn **Prüfung beginnen**. Lies das Ziel und warte zwischen den Schritten mindestens eine Sekunde. Beginne für den Arkanisten mit **Abwarten** den Übungszauber und wähle danach **Unterbrechen**. Beim Entfernen vom Bauern oder beim Verlust des Aufenthalts verfällt der Zugriff auf den alten Versuch. Beginne bei Bedarf neu. Ausbildung und aktive Richtung werden getrennt angezeigt. Aktiviere eine erlernte Richtung mit **Richtung wechseln**. Wähle und bestätige **Grundklasse**, um die Richtung abzulegen. Prüfe nach erfolgreichem Wechsel **Fähigkeiten**. Ein entfallener Rang lässt sich auf Taste 5 nicht mehr auslösen. Erlernte Ausrüstungssätze verwaltest du in **Charakter → Sätze**.

### Besitz und Ausrüstung

**Ausrüstung vergleichen.** Wähle das Stück in Besitz, Angebot, Rückkauf, Tausch, Lager, Abholung oder der Abgabevorschau. Zeige mit der Maus auf die Beschriftung eines identifizierten Bodenfunds, um ihn vor dem Aufnehmen zu prüfen. Lies Grundstufe, volles und nutzbares Itemlevel. Grünes Plus und rotes Minus vergleichen den nutzbaren Wert mit deiner Ausrüstung. Gleichwertiges bleibt ohne Zeichen. Bei fehlender Nutzbarkeit siehst du den Grund. Ein ruhender Zusatz zeigt seine Bedingungen und sein Potenzial. Die Details nennen verdrängte Plätze und Werte vor und nach dem Wechsel. Bei Verschleiß zeigen sie auch die reparierten Werte. Die Qualität behält ihre eigene Farbe.

**Grundqualität.** Bodenfunde zeigen ihre Stufe, sobald deine Figur sie identifiziert. Im Gepäck und in den Handelsangeboten erkennst du dasselbe Stück an derselben Stufe. Die Reihenfolge ist I · Minderwertig (grau), II · Gewöhnlich (weiß), III · Ungewöhnlich (grün), IV · Selten (blau), V · Episch (silber) und VI · Legendär (gold). Die Ziffer und der Name sind auch ohne die Farbe lesbar. Haltbarkeit und Verbesserungen ändern die Grundstufe nicht.

**Aufnehmen.** Klicke auf das sichtbare Stück oder seine goldene Beschriftung. Die Figur geht zum Fund. Die Nummer hinter `#` unterscheidet die zuletzt sichtbaren Exemplare in dieser Ansicht. Nach einem Wiederanschluss kann sie sich ändern. Erst die bestätigte Übertragung bringt das Stück oder die Menge in dein Inventar. Kommt jemand zuvor, warte auf ein neues Angebot. Nur goldene Beschriftungen bieten eine Aufnahme an. Drehe auf beiden Wiesen über ↕ das Mausrad, wähle die Nummer und klicke auf die Beschriftung.

**Anlegen.** Öffne **Ansicht → Inventar**. Zeige auf das Werkzeug und wähle eine Zeile per Klick, Mausrad oder ↑ und ↓. Wähle **Anlegen** oder drücke Enter. Um das Stück zurückzulegen, öffne **Ausrüstung**, wähle es aus und drücke **Ablegen** oder Enter. Ein Zweihänder bringt verdrängte Waffen und Schilde ins Inventar zurück. Andere sehen die sichtbare Ausrüstung ohne deine privaten Mengen.

**Lagern.** Bleib außerhalb des Kampfs beim Vorratswart oder in älteren Welten beim Dorfschmied stehen. Wähle unter **Gepäck** ein Stück und **Lagern** oder L. Öffne **Lager** mit →. Wähle **Holen** oder Enter. Mit ← kommst du zurück. Das Lager fasst 80 Stücke oder Stapel. Sind Aktionen grau, bleib stehen und wähle **Neu** oder R. Entferne dich vom Ansprechpartner und prüfe, dass die Lagerzeilen verschwinden.

**Ablegen oder zerstören.** Jede Aktion betrifft den ganzen gewählten Stapel. Bei **Boden** oder B hast du 30 Sekunden Vorrang. Dann dürfen andere das Stück aufnehmen. Nach insgesamt 15 Echtzeitminuten verfällt es. **Löschen** oder Entf zerstört es endgültig. Prüfe Name, Nummer, Menge und gegebenenfalls den Hinweis **Wertvoll!**. Erst **Ja** oder J in der sichtbaren Rückfrage bestätigt. Escape, Rechtsklick oder Werkzeugwechsel brechen ab. Schutz, Bindung oder Platzmangel können eine Aktion verhindern.

**Nach einer Unterbrechung.** Warte den ursprünglichen Beleg und den aktuellen Inventarstand ab. Der Beleg kann eine frühere Revision betreffen. Fehlt er, prüfe vor einem neuen Versuch den jetzigen Ort und die Menge. Lehnt der Server die automatische Belegabfrage zweimal ab, wähle im Inventar **Neu** oder drücke R. Das fragt nur den ursprünglichen Beleg erneut ab.

Deine Kontospielfigur hat 40 Plätze im Hauptinventar. Ein Materialstapel braucht einen Platz. Ausrüstung zählt beim Gewicht mit. Bei Kraft 10 wirst du über 30 kg langsamer. Über 37,5 kg entfällt der Sprint, über 45 kg die normale Bewegung. Eine Aufnahme über 45 kg scheitert. Verdrängt ein Stück mehr Ausrüstung, als du unterbringen kannst, bleibt die Ausrüstung unverändert.

Jeder Kraftpunkt erhöht deine normale Traglast ausgehend von 10 kg um 2 kg. Die Grenzen für Sprint und Bewegung liegen bei 125 % und 150 % davon. Läuft ein Kraftbonus aus, gelten die neuen Grenzen beim nächsten Schritt. Lagere schwere Materialien ein, um dich zu entlasten. Stücke im Rückkauf wiegen erst wieder, wenn du sie zurückkaufst.

**Ohne Maus.** Drücke Strg+Tab, bis ein goldener Rahmen das geöffnete Werkzeug umgibt. Mit Strg+Umschalt+Tab gehst du zurück. Esc schließt eine offene Auswahl. Drücke erneut Esc, um den Werkzeugfokus aufzuheben.

**Stück prüfen.** Wähle die Zeile im **Inventar** und dann **Info** oder I. Du siehst die Stufe als Name und Farbe, die Masse und den Ort. Mit S änderst du den Schutz. Entsperre einen geschützten Stapel vor dem Teilen oder Zusammenlegen. Esc führt zurück zur Liste.

**Teilen und zusammenlegen.** Wähle **Teilen** oder T. Stelle die Menge mit + und − oder ↑ und ↓ ein. Pos1 und Ende wählen die kleinste und größte Menge. Mindestens eine Einheit bleibt im ursprünglichen Stapel. Bestätige mit Eingabe. Bei **Bündeln** oder M wählst du mit ← und → ein passendes Ziel. Das Ziel behält seine Kennung. Ziehst du einen Stapel auf einen anderen, öffnet sich die Mengenwahl im Ausgangswerkzeug.

**Tasche füllen.** Lege die Tasche an. Öffne **Ansicht → Taschen** und wechsle mit ← oder → zwischen angelegten Taschen. **Tasche 2**, **Tasche 3** und **Tasche 4** kannst du zusätzlich einzeln öffnen. Wähle **Bewegen** oder V, bestimme das Ziel und bestätige mit Eingabe. Du kannst das Stück auch auf eine offene Tasche oder die angelegte Tasche ziehen. Ziehe es auf den Kopf von **Gepäck**, um es zurückzuholen. In einen Köcher passen nur Pfeile. Eine Tasche fasst acht Einträge. Leere sie vor dem Abnehmen. Taschen passen nicht ineinander. Ändert sich beim Ziehen das Inventar, prüfe vor einem neuen Versuch beide Orte.

**Last prüfen.** Öffne **Werte** für Plätze, Gewicht, aktuelle Grenzen, Kraft und Quellen. **Effekte** zeigt aktive Stapel und verbleibende Sekunden. Im Stand aktualisieren sich beide Werkzeuge gemeinsam. Mit Rad oder ↑ und ↓ erreichst du weitere Zeilen. Fehlen Details, bleib stehen und wähle **Neu** oder R.

**Ausrüstung merken.** Wähle unter **Kurzbefehle** mit ← oder → eine Taste von F1 bis F12 und mit ↑ oder ↓ das Stück. **Stück** oder B bindet dieses Exemplar. **Typ** oder T erlaubt Ersatz desselben Typs. Das erste passende mitgeführte oder angelegte Stück in Kennungsreihenfolge gewinnt. Funktionstaste, Eingabe oder Klick auf die Tastenbezeichnung legen es an oder ab. Mit `--models` gelten für diese Belegungen Strg+F6 bis Strg+F8. Fehlt das Stück oder liegt es im Lager, hole es zurück, belege neu oder wähle **Lösen** oder Entf. Die Wahl gehört der Figur auf diesem Gerät.

**Satz verwalten.** Gehe nach bestandener Spezialisierungsprüfung ab Stufe zehn außerhalb des Kampfes zum Bauern. Öffne **Charakter → Sätze** oder zeige auf das Charakterwerkzeug und drücke O. Wähle die Richtung per Klick oder Pfeiltasten. **Speichern** oder S ersetzt ihren Satz durch die angelegten Stücke. Lege mindestens ein Stück an. **Anlegen** oder Eingabe fordert den gesamten Satz an. Fehlende oder unvereinbare Stücke können den Wechsel verhindern. Wähle nach einer Unterbrechung beim Ausbilder **Neu**. **= aktiv** bedeutet, dass du alle gespeicherten Stücke an ihren gespeicherten Plätzen trägst. Ein zusätzlicher Ring an einem freien Platz ist erlaubt. O führt zur Figur zurück.

### Gruppe und Reisen

**Aus einer Instanz zurückkehren.** Verlässt du deine Gruppe innerhalb ihres Durchlaufs, erscheint unter **Ansicht** die Aktion **Instanz verlassen**. Du kannst zunächst weiterspielen oder zu deinem letzten bestätigten Eintrittsort zurückkehren. Deine Bindung bleibt bestehen, solange der Durchlauf gültig ist. Bei einem regulären Abschluss endet der Durchlauf, wenn die letzten Figuren draußen sind, spätestens am Ende der Ausstiegsfrist. Wer noch drinnen ist, kehrt automatisch zurück. Ohne Verbindung erfolgt die Rückkehr bei der nächsten Anmeldung.

**Private Reisen.** Benutzt ein Gruppenmitglied den Eingang einer privaten Map zuerst, eröffnet es den Durchlauf für die Gruppe. Jedes Mitglied bindet sich bei seinem eigenen bestätigten Eintritt. Allein öffnest du einen Einzeldurchlauf. Hast du für diese Map schon eine Bindung, führt dich jeder zugelassene Eingang zurück in denselben Durchlauf, sofern ein Platz frei ist. Eine andere Map hat ihre eigene Bindung. Außerhalb belegt deine Figur keinen Platz. Bei einer Trennung bleibt ihr Platz für die normale Wiederverbindungsfrist reserviert.

**Werkzeuge öffnen.** Eine neue Kontofigur startet mit **Gruppe** links und **Chat** unter der Welt. Fehlen beide in deiner gespeicherten Anordnung, öffne eines unter **Ansicht**, um Einladungen und Nachrichten zu empfangen. Schließt du die Werkzeuge danach, läuft der Empfang für diesen Besuch weiter. Strg+Tab bewegt den goldenen Rahmen zwischen Werkzeugen. Mit Tab oder Umschalt+Tab wählst du in Gruppe und Chat ein Feld oder eine Schaltfläche. Eingabe löst die Auswahl aus. Esc bricht zuerst eine Komposition ab, verlässt dann das Bedienelement und führt schließlich zur Welt zurück.

**Mit der Gruppe verabreden.** Öffne **Ansicht → Gruppe**. Gib den vollständigen Figurennamen ein oder übernimm ihn per Rechtsklick auf eine erkannte Figur und **Einladen …**. Bestätige im Gruppenwerkzeug mit **Einladen** oder Eingabe im Namensfeld. Die andere Figur kann 60 Sekunden lang annehmen. Wähle ein Mitglied und drücke **Folgen**. Eigene Bewegung oder Verlust der Position beendet das Folgen. Auch nach einem endgültigen Weghindernis oder dem Suchlimit endet der Auftrag. Wähle **Folgen** erneut, wenn der Weg frei ist. Wähle eine Bedeutung und klicke mit gedrückter Umschalttaste ins Feld. Der Hinweis bleibt 15 Sekunden. Die nummerierten Rauten markieren den sichtbaren Jungdrachen. Ein verborgenes Ziel verliert sein Symbol bis zur erneuten Sicht auf denselben Gegner. Nur ein ausdrücklicher Kartografieeffekt macht geteiltes Gelände dauerhaft bekannt. Verschwinden nach einem Fehler Mitgliederliste und Folgestatus, warte vor der nächsten Auswahl auf die Aktualisierung. Jeder verbundene Platz zeigt Leben, gegebenenfalls Mana, Ausdauer, Gebiet, Kampfstatus und öffentliche Effekte. Bei einem positiven Rest unter einem Punkt steht dort `<1`. Die Position kann weiterhin verborgen sein. Bei einer Trennung verschwinden die aktuellen Werte und die Zuordnung bleibt erkennbar. Ein aus dem Kontextmenü übernommener Name verschwindet, sobald die Figur außer Sicht gerät. Einen vollständigen Namen kannst du weiterhin selbst eingeben. Drücke nach einem Fensterwechsel die Umschalttaste erneut, um einen Hinweis zu setzen.

**Beitreten und leiten.** Gib für **Anfragen** den Namen eines Mitglieds an. Mit **Annehmen** belegst du einen freien Platz. Prüfe die neue Liste, falls eine andere Zusage schneller war. Wähle als Leitung vor **Übergeben** oder **Entfernen** das Mitglied. Kehre nach einem Verbindungsabbruch innerhalb von 30 Sekunden zurück oder nutze die anschließende fünfminütige Reservierung. Freiwilliger Austritt gibt den Platz frei.

**Chat.** Öffne **Ansicht → Chat** unabhängig von **Gruppe**. Beachte den Protokollhinweis. Wähle **Gruppe**, **Sagen** für nahe Figuren, die dich erkennen, oder **Flüstern** mit vollständigem Namen. Sende per Eingabetaste. Deine eigene Flüsterzeile bestätigt keine Zustellung. Trage für **Ignorieren** und **Zulassen** den Figurennamen ein. Systemmeldungen bleiben sichtbar. Während der Abwesenheit verpasste Nachrichten kannst du nicht nachladen. Bei voller Warteschlange bleibt der Text im Eingabefeld. Versuche ihn später erneut zu senden. Wechsle am Kanal mit ← oder →. Den Protokollhinweis kannst du oben rechts erneut öffnen. Lies alle Zeilen mit Mausrad oder Bild auf und Bild ab. Sende höchstens 500 Zeichen je Nachricht und fünf Nachrichten in zehn Sekunden. Beim Figurenwechsel verschwinden der lokale Verlauf und alle Entwürfe.

**Lokal reisen.** Gehe auf Drachenwiese oder Grenzland bis auf zwei Meter an 17,5 / 15 heran und wähle **Ansicht → Reisen**. Wenn das Spiel auf offene Aktionen hinweist, warte deren Abschluss ab. Auf demselben Server sind beide Richtungen kostenlos. Warte auf **Reiseziel erreicht** und die neue Karte, bevor du weitergehst. Deine Gruppe behält ihre Plätze, jede Figur reist einzeln, und Folgen endet. Du erhältst deine eigenen Kenntnisse des Zielgebiets. Lehnt der Server den Eintritt ab, behebe die angezeigte Ursache und versuche es erneut. Warte nach Verbindungsverlust auf den Wiederanschluss und prüfe bestätigte Karte und Inventar. Reisen zwischen festen Zonen beschreibt das [Kontospiel](#konto-im-spielclient).

### Aktionen und Kampf

Eine wirksame Provokation kann deiner Gruppe das erste Beuterecht sichern. Wer den Schmied vor Zeugen wirksam provoziert, kann auch ohne Schaden bestraft werden. Ein Zeuge muss dich für eine persönliche Meldung identifizieren können. Beim Doppelschlag zählt der Schadensbereich jeder Waffe. Wer einen Angreifer heilt und danach selbst den Schmied angreift, muss mit der Verfolgung der eigenen Tat rechnen.

Halte die Waffe in der Haupthand instand. Der Streitkolben des Paladins reicht 1,5 Meter weit. Ist er defekt, gelten beim normalen Schlag Reichweite und Schaden der bloßen Hand. Ein stärkerer Heileffekt lässt bei seinem Beginn bereits fällige Heilimpulse bestehen, auch wenn ihre Ausführung noch aussteht. Repariere für den **Doppelschlag** beide Waffen. Bei Pfadwechsel oder unter Stufe 15 erlischt je nach Pfad die **Waldläufermarke**, die **Lichtbrücke** oder das **Schutzgelöbnis**. Wenn der Priester außer Sicht gerät, bleib in der Gruppe und im **Heilkreis** mit freier Linie zur Mitte, um weiter Heilung zu erhalten.

**Ziel und Fokus.** Klicke eine sichtbare Figur oder eine Zeile in **Ansicht → Umgebung** an. Bei Überlagerung mit Pfeiltasten und Eingabe auswählen. Ein Rechtsklick öffnet die Aktionen. In der Welt wechseln Tab und Umschalt+Tab zwischen Gegnern. S wählt dich selbst. Esc löscht die Auswahl. F merkt den Fokus und Umschalt+F ruft ihn ab. Lass **NPC-Schutz an** in der Aktionsleiste aktiv, außer für einen beabsichtigten Angriff auf einen freundlichen NPC. Bei persönlichem Sichtverlust erlischt die Auswahl. Eine geteilte Position allein berechtigt nicht zum Angriff.

Bei persönlich erkannten Siedlungstieren zeigt die Farbe der Stufenzahl den Abstand zu deiner eigenen Stufe. Grau bedeutet mindestens fünf Stufen darunter, Grün zwei bis vier darunter, Gelb höchstens eine Stufe Abstand, Orange zwei oder drei darüber und Rot mindestens vier darüber. Der rote Bodenring zeigt einen feindlichen Gegner. Deine persönliche Auswahl ist türkis.

Ein heimkehrendes Tier bleibt auswählbar. Rückkehrsymbol und Leben zeigen, dass es unterwegs heilt und vor feindlichen Aktionen geschützt ist. Zu Hause verschwindet das Symbol. Das Tier ruht sich kurz aus und wehrt sich bei einem Angriff sofort.

**Zeitgesteuerte Aktionen.** Wähle **Sprint** vor dem Losgehen. 1 geht, 2 läuft. 3 schlägt einmal zu, die gehaltene Leertaste wiederholt den Angriff. Zum Anhalten loslassen oder X drücken. Ein Zielwechsel lenkt den vorbereiteten Schlag nicht um. 4 zeigt eine Blockgeste. Für die erlernte Fähigkeit **Deckung** brauchst du einen Schild. C fordert den Abbruch eines Zaubers oder Sturmangriffs an. Bereits abgerechneter Schaden bleibt bestehen.

**Fähigkeiten.** Öffne **Ansicht → Fähigkeiten**. Prüfe Stand, Maximum und Reservierung. Filtere nach Name, Rang oder Quelle. **Atemholen 1** wandelt nach 400 ms zehn Mana in bis zu zwanzig Ausdauer um. Ein angelegter Ring verleiht den teureren zweiten Rang und einen passiven Bonus. Ziehe einen aktiven Rang für diese Sitzung auf die Fähigkeitsschaltfläche. Fehlende Ränge bleiben gesperrt. Warte zwischen zwei Anwendungen fünf Sekunden. Auf beiden Karten ruht die Regeneration während der Abmeldung. Ziehe den Rang auch während der Abklingzeit auf die Fähigkeitsschaltfläche. Die Schaltfläche zeigt die Restzeit. Ein Klick auf den Rang gibt in dieser Zeit einen Hinweis, ohne die Fähigkeit auszulösen. Fällt die Quelle weg, endet der Versuch ohne neue Belegung. Klicke in den Filter oder wechsle mit Strg+Tab bis zum goldenen Rahmen am Werkzeug und drücke dann Tab. Gib einen Namen ein und drücke erneut Tab für den ersten Treffer. Eingabe löst ihn aus, Umschalt+Eingabe belegt Platz 5. Esc verlässt zuerst das Feld, dann das Werkzeug. Drücke in der Welt 5 für genau die gewählte Quelle. Nach Zielverlust wähle erneut oder drücke S für dich selbst. Strg+Klick setzt ein Bodenziel. Aktiviere **Weitere Gegner treffen** nur für beabsichtigte zusätzliche Ziele. Warte nach Verbindungsverlust auf den Beleg. Eine unbestätigte Anwendung kann erfolgreich gewesen sein. Prüfe vor dem nächsten Versuch die Vorräte.

**Trefferwert.** Der persönliche Trefferwert berücksichtigt die eigene Abwehr des Ziels. Schilde und Umleitung können den tatsächlichen Verlust noch verändern. Kritische Treffer tragen einen Texthinweis. Ein feuerfester Gegner kann weiterhin körperlichen Schaden erleiden.

**Aus einem Kampf fliehen.** Einen gewöhnlichen Ausgang kannst du im Kampf und im Nachlauf benutzen. Eine aktive Bosssperre und der besondere Rückteleport nach Gruppenaustritt haben eigene Kampfregeln. Bei einer abgewiesenen Reise bleibst du im Quellgebiet. Nach einem bestätigten Wechsel bleibt der Gegner zurück und du verlierst den Anspruch aus der noch laufenden Begegnung. Persönliche Wirkungen wie Gift wirken nach der Ankunft weiter. Die Kampfanzeige bleibt nach dem letzten Kampf fünf Sekunden aktiv. Jeder tatsächlich erlittene Folgeschaden startet die Frist neu. Vor der Abmeldung zehn Sekunden ab der letzten Kampfhandlung warten. Bei einem Verbindungsabbruch bleibt die kämpfende Figur in der Welt und der Client versucht die Wiederverbindung.

**Gegenwehr.** Ein getroffener Gegner kann sich nähern und zurückschlagen. Andere NPCs in der Nähe können den Angriff bemerken. Wirksame Heilung und Schilde können Aufmerksamkeit auf dich ziehen. Bei Sichtverlust kann die Verfolgung nach einer Frist enden.

**Bossversuch.** Im gesperrten Grenzland bezieht der erste ausgelöste Angriff alle Anwesenden ein. Gewöhnlicher Zutritt und Austritt warten auf Sieg oder Rücksetzung. Die Wiederverbindung führt in denselben Versuch. Kann niemand mehr kämpfen, sind Rettung und verzögerter Sieg noch fünfzehn Sekunden möglich.

**Kampf.** Öffne **Ansicht → Kampfprotokoll**. Der Reiter **Ereignisse** zeigt Phase, Waffenpause und Vorräte. Wähle einen sichtbaren NPC für Leben und Bedrohung. Im laufenden Bossversuch siehst du auch die Phase. Achte am oberen Rand auf **Biss!**. **Feuer · harmlos** ist ein Anzeigeeffekt. Klicke in den Filter oder wechsle mit Strg+Tab bis zum goldenen Rahmen am Werkzeug und drücke dann Tab. Gib **Trefferwert** für persönliche Ergebnisse ein. Andere Spieler sehen die öffentliche Bewegung. Esc verlässt zuerst das Feld, dann das Protokoll und schließlich das Werkzeug. Erneuter NPC-Schutz unterbricht einen Zauber gegen einen freundlichen NPC auch nach Zielwechsel. Das kann auch einen Folgezauber abbrechen.

### Tod und Belohnungen

**Tierbeute abholen.** In den Startgebieten wird deine gewöhnliche Beute automatisch aufgenommen, wenn im Gepäck Platz ist. Schalte **Automatische Abholung** unter **Ansicht → Beute und Wiederkehr** aus, wenn du selbst auswählen möchtest. Klicke ein erkennbares besiegtes Tier mit der rechten Maustaste an und wähle **Beute ansehen**. Wähle ein Stück einzeln oder **Alles nehmen**. Unter **Persönliche Abholung** bleiben deine offenen Ansprüche abrufbar, auch wenn der Körper verschwunden ist. Du siehst nur deine eigenen Belohnungen.

Mit angenommener Hasenohrenquest kann persönliche Tierbeute zusätzlich einen **Questfund** anzeigen. Ein offener Fund zählt erst bei der Abholung. **Questgegenstände** im **Journal** zeigt den tatsächlich eingesammelten Bestand. Für Ohren brauchst du keinen freien Taschenplatz. Mit dem zehnten aufgenommenen Ohr verschwinden die überzähligen offenen Ohren aus der persönlichen Abholung.

**Etappenbeute abholen.** Öffne die persönliche Beuteabholung. Die angezeigte verbleibende Spielzeit gehört der Figur, die den Anspruch verdient hat. Sie läuft auch auf anderen Maps weiter und pausiert beim Ausloggen, bei der Figurenauswahl und während eines Serverausfalls. Wenn du zwischenzeitlich eine andere Figur spielst, bleibt die Frist der berechtigten Figur erhalten. Du kannst einen offenen Anspruch auch nach dem Ende des Durchlaufs abholen.

**Abnahmeziel.** Diese Schritte sind im aktuellen Spiel noch nicht verfügbar.

Auch nach zehn Sekunden musst du für die Rückkehr zum Start das Kampfende abwarten. Wer als Priester im offenen Drachenkampf wirksam hilft, kann Rückruf ohne eigenen Angriff anbieten.

Tod und Verbindungsabbruch erhalten einen verdienten Anteil. Löschst du die Figur vor der Buchung endgültig, entfällt er. Beim Tagesauftrag zählen eingelagerte Eicheln zu den drei erlaubten Stücken. Hole sie vor der Abgabe aus der Bank.

**Nach dem Tod.** Öffne **Ansicht → Beute und Wiederkehr** und prüfe ein Angebot, bevor du es annimmst oder ablehnst. Verschwindet das Angebot beim Aktualisieren oder lässt es sich nicht prüfen, erfährst du, dass deine Wahl nicht gesendet wurde. Prüfe ein neues Angebot separat. Warte auf Hilfe oder wähle nach zehn Sekunden den Levelstart, wenn keine Kampfsperre die Rückkehr verhindert. Gruppenchat und Einsicht bleiben möglich. Du behältst den Besitz. Getragene Stücke verlieren Haltbarkeit. Falls die Liste nicht geladen werden kann, aktualisiere sie vor der Annahme eines neuen Angebots. Fehlt nach einer Unterbrechung der Sieghinweis, prüfe **Beute und Wiederkehr** und dein Guthaben.

**Beuterecht.** Beute gesperrt kennzeichnet ein bereits anderweitig beanspruchtes Ziel. Hat deine Gruppe bei einem gewöhnlichen Tier in den Startgebieten ein Beuterecht erworben, kannst du auch allein durch Nähe beim Sieg einen Anteil erhalten. Du musst leben, verbunden sein, im selben Gebiet stehen und innerhalb von 30 Metern außerhalb des vollständigen Schutzes bleiben. Es zählt die direkte Entfernung. Bereits wirksame Beteiligung bleibt bei Tod oder Verbindungsabbruch erhalten. Wer freiwillig aus dem Kampf geflohen ist, bleibt für diesen Versuch ausgeschlossen. Beim Boss verdient die Figur ihren Anteil durch wirksame Beteiligung.

**Erfahrung und Waffenübung.** Jeder berechtigte Spieler erhält seinen eigenen EP-Anteil. Er hängt von der Gegnerstufe, der eigenen Stufe und dem höchsten berechtigten Mitglied des Kreises ab. Der Questlohn bleibt fest. Die Fertigkeitenansicht zeigt den bestätigten Übungswert der geführten Waffenart. Wirksame Angriffe können diesen bis zur Lernobergrenze des Gegners erhöhen.

**Beute.** Öffne **Ansicht → Beute und Wiederkehr** für deine Mindestqualität, Geldbörse, Ansprüche und letzten Belohnungen. Keine Ausrüstung lässt Geld und Pflichtstücke unberührt. Eine Änderung gilt für künftige Entscheidungen. Wähle ein Stück oder **Bis zu zehn Stück abholen** für eine Sammelabholung auf einmal. Wiederhole die Abholung, wenn weitere Stücke warten. Bei automatischen Aktualisierungen bleibt der Hinweis erhalten, solange Ansprüche offen sind. Die nächste erfolgreiche Abholung aktualisiert ihn. Eine leere Liste löscht ihn. Prüfe die Liste nach einer Einzelabholung. Aktiviere die automatische Abholung und lasse das Werkzeug angedockt oder als schwebendes Werkzeug geöffnet. Auch ein Hintergrundreiter kann abholen, solange er eingebunden ist und kein anderer Abholauftrag aussteht. Beachte die Frist in UTC und die Warnung am letzten Tag. Mit Tab oder den Pfeiltasten erreichst du die Befehle. Wähle einen Anspruch zur Abholung. Die Filterzeile wechselt die Mindestqualität für künftige Belohnungen. Scrolle für die bisherigen Versuche nach unten. Prüfe nach Antwortverlust den Hinweis und das Inventar vor der nächsten Abholung. Mit **Automatische Abholung aus** schaltest du sie für den laufenden Besuch ein. Nach einer verlorenen oder abgewiesenen Antwort pausiert sie. Laufende persönliche Versuche zeigen deinen Beitrag und das aktuelle Beuterecht.

### Schmied und Handel

**Örtlicher Händler.** Klicke den persönlich erkannten Händler in Erlenbrunn oder Lehmspeer mit der rechten Maustaste an und wähle **Handel öffnen**. Ein grünes Plus zeigt eine Verbesserung. Ein rotes Minus zeigt eine schlechtere nutzbare Ausrüstung. Bei fehlender Nutzbarkeit steht in Rot, welche Voraussetzung fehlt. Die Qualitätsfarbe bleibt am Gegenstand. Prüfe bei einem Kauf für eine andere Figur die Warnung im Warenkorb. Pfeile werden in Bündeln verkauft. Bei unklarer Bestätigung liest **Buchung prüfen** den ursprünglichen Beleg.

**Im Kontospiel verfügbar.** Handel, Spielertausch und Werkstatt findest du unter **Ansicht**.

Fehlt die Antwort, prüfe vor der nächsten Arbeit den Beleg. Ein bestätigter Abschluss gibt das zugehörige Material frei. Ein früherer Beleg lässt die neue Arbeit bestehen.

Nimm ein Angebot vor dem Teilen eines Stapels zurück. Hat sich das Inventar beim Schmieden geändert, bereite das Stück erneut vor. Die Reservierung endet, sobald der Schmied die Änderung erkennt.

Gehe auf der Kontowiese zum **Dorfschmied** und wähle in **Ansicht → Werkstatt** **Dorfschmied ansprechen**. Wähle **Vorstellen**. Du siehst nur die dir angebotenen Gesprächswege. **Besondere Waren** erklärt die Arbeit des Schmieds. Für einen Kauf öffne **Handel**. Wenn die Auswahl nicht mehr gilt, sprich den Schmied erneut an.

**Handeln.** Stelle dich außerhalb des Kampfes zum Dorfschmied. Öffne Handel und lade Angebote. Wähle je Position Menge und Hinzufügen. Kontrolliere über Warenkorb prüfen Materialbedarf und Restguthaben. Erst Verbindlich buchen bestätigt die Bedingungen. Lies bei **Geändert** die neue Vorschau. Bestätige erst danach erneut mit **Verbindlich buchen**. Nach einer fehlgeschlagenen Vorschau vor der Bestätigung ein neues Angebot abrufen. Bei unklarem Ausgang **Buchung prüfen** wählen. Das liest nur den Beleg. Ergebnis prüfen und vor einem weiteren Kauf die Angebote neu laden. Wähle **Entfernen** in einer Warenkorbzeile, um sie zu ändern. Auf schmalen Docks kannst du mit Pfeilen oder Mausrad alle Zeilen lesen. Strg+Tab wechselt zum offenen Werkzeug, Tab durch dessen Bedienelemente.

Wenn du abreist oder der Schmied angegriffen wird, fordere nach dem Kampf eine neue Vorschau an. Prüfe vor einem neuen Kauf den Beleg für eine frühere Zahlung.

Bei „Simulation pausiert.“ warte, bis das Gebiet wieder läuft. Wenn du bei der Reise noch auf das Ergebnis einer Inventaraktion gewartet hast, frage den Beleg erneut ab.

Warte bei einer offenen Handelsbuchung auf die Klärung durch den Server. Geld und Inventar bleiben reserviert. Wähle nach Wiederanschluss **Buchung prüfen**. Läuft der Wiederanschluss ab, lass den Client offen, melde dich mit demselben Konto an derselben Adresse an und tritt mit derselben Figur ein. **Buchung prüfen** liest dann denselben Beleg. Nach Schließen des Clients oder ausdrücklichem Abmelden prüfe Inventar und Guthaben beim Händler. Bleibt der Ausgang unklar, wende dich vor einer neuen Bestellung an den Betreiber.

Verwende Client und Server gemeinsam mit Protokollversion 3. Scheitert die Begrüßung, prüfe beide Installationen vor der Passworteingabe. Nach Eintritt kannst du stehen bleiben und andere beobachten. Bei einer Lücke verschwindet das Bild kurz, bis der Server deine Umgebung neu liefert. War eine Aufnahme unterbrochen, warte auf die Prüfung des ursprünglichen Belegs.

Aktualisiere vor einem Magierteleport die Liste, wenn die Figur abgereist und zurückgekehrt ist. Verwende Client und Server aus demselben Build.

**Vorschau wiederholen.** Jede neue Vorschau ersetzt die vorige. Erscheint „Geändert“, prüfe vor dem Bestätigen noch einmal Menge, Material und Saldo. Ein anderer Käufer kann die letzte Einheit noch erwerben. Erscheint „Buchung unklar“, wähle zuerst **Buchung prüfen**. Wähle nach dem Ergebnis **Angebote laden und leeren**, bevor du erneut auswählst. Bei „Handelsbuchung ausstehend“ siehst du die zuletzt bestätigte Tasche. Bei geändertem Inhalt kann das Bild bis zur Klärung stehen bleiben. Warte so lange mit der Detailabfrage.

**Rückkauf.** Lade Handel bei demselben Händler mit der verkaufenden Figur neu. Wähle die Rückkaufzeile für den gesamten aufgeführten Rest. Prüfe UTC-Frist und ursprüngliche Gegenleistung. In den regulären Bestand übernommene Einheiten kannst du nicht persönlich zurückkaufen.

Bei den örtlichen Händlern läuft die Frist 60 Minuten ab dem bestätigten Verkauf. Nutze dieselbe Figur beim ursprünglichen Händler. Auch nach einem Neustart gilt der tatsächlich gezahlte Erlös. Entferne einen in der Vorschau genannten Edelstein vor dem Verkauf.

**Spielertausch.** Wechselt der Tausch während der Auswahl, wähle das Stück erneut oder bestätige **Ohne Stück anbieten**. Öffnet beide Spielertausch in der Nähe außerhalb des Kampfes. Lade über den vollständigen Figurennamen ein. Wähle Stück und Menge oder lösche die Auswahl, gib Kupfer an und ersetze dein Angebot. Lies beide Seiten vor der Bestätigung. Eine leere Seite bedeutet ein Geschenk. Nach jeder Änderung müssen beide erneut zustimmen. Beim Aktualisieren bleibt die Auswahl erhalten, solange das Stück verfügbar ist. Verschwindet es, wähle selbst ein neues. Schließe Werkstattaufträge ab oder brich sie ab, um reservierte Stücke freizugeben. „Letzter abgeschlossener Tausch“ bezieht sich auf ein früheres Geschäft. Wähle nach Antwortverlust **Tauschbeleg prüfen**. Die Abfrage liest ursprüngliche Vereinbarung und Revision nach Wiederanschluss oder nach erneuter Anmeldung im offenen Client mit demselben Konto, derselben Adresse und derselben Figur. **Tausch abbrechen** gibt eine offene Vereinbarung frei.

Bleibe außerhalb des Kampfes bis auf zwei Meter beim Dorfschmied. Wähle **Werkstatt laden**, **Grundkurs beginnen** und danach **Anleitung lesen**. Lade nach einem bestätigten Schritt die Werkstatt erneut. Sammle Erz, Holz, Kristall oder Kraut. Bei der Schmiede Rezept und gegebenenfalls Zielstück wählen, die Anzahl einstellen und **Einheit vorbereiten** wählen. Prüfe Zutaten, Mengen und Haltbarkeit und wähle **Einheit bestätigen**. Jede weitere Einheit erhält eine eigene Vorschau. **Abbrechen** beendet einen laufenden Auftrag nach Bestätigung. Wird der Abbruch abgelehnt, läuft der Auftrag weiter. Bei unklarem Ausgang **Abschluss prüfen** wählen. Nach Wiederverbindung gilt derselbe Auftrag. Die Werkstatt zeigt gebuchte Berufsschritte und fertige Schmiedeeinheiten getrennt. Reparatur kostet ein Erz. Ein Kristall verzaubert ein Schwert mit fünf Kraft bei gleicher Farbe. Verwertung zerstört Verbesserungen.

### Spielinhalte verwalten

**Abnahmeziel.** Diese Schritte sind im aktuellen Spiel noch nicht verfügbar.

Im Magierfenster Spielinhalte öffnen. Kennung in Kleinbuchstaben, Eigenschaft, Typ und Wert eintragen. Eintrag prüfen und vormerken drücken. Für einen abgeleiteten NPC Kennung ändern, Original als Grundtyp eintragen und INHERIT wählen. Angezeigte Herkunft und Verwendungen prüfen.

**Schmied einstellen.** NPC, Kennung `werkstatt`, Eigenschaft `kraft`, INTEGER, SET, Wert 5 und unter Java-Verhalten `org.jadv.server.Smith@2` wählen. Als Parameter beispielsweise `range=4,grade=1` eingeben. Reichweite 1–10 Meter, Rufstufe 0–3 von neutral bis freundlich III. Ein höherer Mindestwert kann neue Besucher ausschließen. Fehlende Werte kommen vom nächsten passenden Grundtyp, danach gelten 3 und 0. Bei Fehlern das genannte Feld prüfen. Geprüften Entwurf für neue Aktivierungen freigeben. Bestehende Schmiede behalten ihre Version. Der Klassenname allein bezeichnet eine Vorlage der Version 1. Erst die Wahl einer Version am NPC aktiviert die Abweichungen. Bestehende Vorlagen und Gegenstände namens `werkstatt` lassen die eingebaute Version 2 und deren Vorgaben unverändert.

Unter Spielinhalte Regeln und Abhängigkeiten laden. Benannte Felder ändern und Regelpaket prüfen wählen. Eine Meldung wie class.mage benennt die fehlende oder ungeeignete Waffe. Vor dem Fortfahren dieses Feld korrigieren.

Unter Spielinhalte Testfiguren erproben wählen. Lokale Kopie schreiben legt .jadventure/spielinhalt.json im Benutzerverzeichnis an. Lokale Kopie vergleichen und anschließend Vergleich als Entwurf übernehmen wählen. Veröffentlichung ist eine eigene Aktion. Während der Übertragung ist **Lokale Kopie vergleichen** gesperrt. Starte den Vergleich bei einem Fehler erneut.

Unter Spielinhalte den Entwurf prüfen und Geprüften Entwurf für neue Vorgänge aktivieren wählen. Zur Rücknahme die frühere Nummer eingeben, Revision als Entwurf laden, prüfen und erneut aktivieren. Laufende Aufträge behalten ihren Lohn.

### Sitzungen und Figurenlöschung

Bei Fehlern Adresse und Zertifikat prüfen. Bei Versionsfehler zusammenpassenden Client und Server verwenden. Die letzten zehn erfolgreichen Adressen liegen in `~/.jadventure/servers.txt`. Zum Vergessen die Datei bei geschlossener Anwendung entfernen. Dort wird kein Passwort gespeichert.

Bei einer zweiten Spielanmeldung lässt **Abbrechen** das bisherige Fenster aktiv. **Sitzung übernehmen** beendet dessen Zugriff. Bei einer Unterbrechung bis zu 30 Sekunden auf **Verbindung wiederhergestellt** warten. Nach Fristablauf, Übernahme oder administrativer Abmeldung erneut anmelden. Wurde ein Passwortwechsel unterbrochen, zuerst das neue Passwort versuchen. Der Client sendet die Änderung kein zweites Mal.

Melden sich zwei Spielfenster gleichzeitig an, erhält nur eines sofort die Steuerung. Vor der Übernahme prüfen, welches Fenster aktiv ist. Browsersitzungen können geöffnet bleiben. Ändert sich während der Anmeldung das Passwort, das aktuelle Passwort verwenden. Ist der Dienst ausgelastet, vor dem nächsten Versuch kurz warten.

[Figuren verwalten](#konto-im-spielclient)

## Werkzeuge anordnen

Der erste Einzelstart füllt den Bildschirm ohne Rand. Mit Alt+Enter wechselst du in ein Fenster und zurück. Beim Doppelstart erhältst du zwei Fenster. Sie lassen die Einstellungen für den Einzelstart unverändert.

Öffne **Drachenwiese → Robin**. Auf der Wiese zeigen **Charakter** und **Ereignisse** den Namen und die aktuelle Meldung. Über **Karte** bewegst du dich. **Umgebung** zeigt die Figuren. **Inventar** und **Ausrüstung** verwalten deine Fundstücke. Weitere Werkzeuge können leer bleiben.

1. Öffne **Ansicht**. Wähle **Charakter**, **Inventar**, **Ausrüstung**, **Umgebung**, **Ereignisse** mit Systemmeldungen, **Karte**, **Fähigkeiten**, **Journal**, **Taschen**, **Effekte**, **Werte** oder **Kurzbefehle**. Nutze die Maus oder Tab, ↑ und ↓ im Menü und Enter. Wählst du einen mit ✓ markierten Eintrag erneut, schließt sich dieser Reiter.
2. Rechts teilen sich **Inventar** und **Ausrüstung** einen Platz. Mit **›** wechselst du den Reiter. Ziehe den aktiven Titel in die Mitte, um ihn zu lösen. Lasse ihn links, rechts oder unten am Rand los, um ihn anzudocken. Am Titel einer anderen Gruppe wird er zum Reiter. Die Menüleiste bleibt frei.
3. Ziehe den Griff angedockter Gruppen zum Vergrößern zur Mitte der Spielansicht. Bei freien und links angedockten Werkzeugen sitzt der Griff unten rechts, bei rechts angedockten unten links. Unten angedockte Gruppen haben oben mittig den Griff **↕**. **%** wechselt die Deckkraft zwischen 100, 75, 50 und 30 %. Auch durchscheinende Werkzeuge fangen Klicks ab. Mit **−** und **+** klappst du eine Gruppe ein und aus. **×** schließt den aktiven Reiter. **Ansicht** holt ihn zurück.
4. Über **Oberfläche** änderst du mit **UI −** und **UI +** die Größe der Bedienelemente in Schritten von 25 Prozentpunkten zwischen 75 und 200 %. In einem kleinen Fenster begrenzt das Spiel den Maßstab und klappt bei Platzmangel Gruppen vorübergehend ein. Die Kameraeinstellung bleibt gleich. **Standardlayout** stellt die Werkzeuganordnung für dieses Profil wieder her.

**Modellqualität.** Wähle **Oberfläche → Modellqualität**, um zwischen **Hoch**, **Ausgewogen** und **Einfach** zu wechseln. Hoch lässt Details länger sichtbar, wenn eine Figur auf dem Bildschirm kleiner wird. Einfach wechselt früher zur vereinfachten Form. Beim nächsten Start gilt deine Auswahl. Eigene Figur, gewähltes Ziel und Charaktervorschau erscheinen detailreich.

**Animationsqualität.** Wähle **Oberfläche → Animationsqualität**, um zwischen **Hoch**, **Ausgewogen** und **Einfach** zu wechseln. Hoch aktualisiert nahe Posen häufiger. Einfach aktualisiert weiter entfernte Nebenfiguren seltener. Die eigene Figur, das ausgewählte sichtbare Ziel und sichtbare Warnphasen behalten den höchsten Takt. Die Einstellung ist unabhängig von der Modellstufe. Bewegung, Aktionswechsel und Warnzeitpunkt folgen in jedem Profil der bestätigten Welt.

**Grafikautomatik.** Wähle **Oberfläche → Grafikautomatik**, um zwischen automatischer Anpassung und festen Profilen zu wechseln. Die Automatik verwendet Modell- und Animationsqualität als Obergrenzen. Beide beginnen mit **Ausgewogen** und einem Renderziel von 60 FPS. Unter **Ansicht → Grafikdiagnose** siehst du die gewählten und die wirksamen Stufen, Bildintervalle, Ursache und den letzten Wechsel. Bei fehlenden Messwerten steht dort **unbekannt**. Die Diagnose misst keine Bildschirmausgabe. Beim Neustart gelten wieder deine beiden Einstellungen.

Escape schließt zuerst ein Menü oder bricht das Ziehen ab. Sonst kehrst du zur Profilauswahl zurück. Richte **Mira** anders ein und öffne dann **Robin** erneut. Robin behält die eigene Anordnung. Bei Problemen [lokale Einstellungen prüfen](OPERATIONS_de.md#start).

## Magiermodus

Betritt die Welt mit einem Magierkonto und wähle **Oberfläche → Magierkarte** oder drücke **F10**. Das Spiel läuft bei Kartenfokus weiter. Auf einem Bildschirm öffnen sich beide Fenster bei ausreichendem Platz nebeneinander. Mit einer zweiten Anzeige nutzt die Karte dort eine erreichbare Position. Nach einer vorübergehenden Teilung stellt das Schließen der Karte den vorherigen Spielmodus wieder her.

Wähle einen Listeneintrag, um die Karte darauf zu zentrieren und technische Kennung, Koordinaten und gegebenenfalls die verbleibende Nachschubzeit zu sehen. Scrolle für weitere Einträge. **Übersicht** zeigt alle empfangenen Figuren und Objekte einschließlich der für deine Figur verborgenen. Klicke in die Karte oder nutze die Pfeiltasten zum Schwenken. Zoome mit dem Mausrad über der Karte oder mit **+** und **−**. **Bereich** ruft Gelände um die Kartenmitte ab. **Pos1** zentriert die Detailansicht auf die Spielerposition beim Öffnen. **Gesamtsicht** lädt alle Geländebereiche mit Fortschrittsanzeige. **Aktualisieren** ruft die Figuren und Objekte erneut ab. Die persönliche Erkunderkarte behält ihr eigenes Wissen.

Schließe die Karte mit **Schließen**, **Esc**, **F10** oder über die Titelleiste. Fensterposition und Kamera werden je Figur lokal gespeichert. Beim Rechteverlust und beim Verlassen der Welt schließt sich das Fenster und verwirft die Inspektionsdaten.

**Eingriffe.** Wähle in der Objektliste eine Spielfigur, den Drachen, ein Bodenstück oder eine leere Fundstelle und öffne **Eingriffe**. **Stück erzeugen** ist auch ohne Objektauswahl verfügbar. Klicke für Teleport, Versetzen oder Erzeugen auf die Karte. Mit **Bereich** und Zoom wählst du ein Feld genauer. Die Zielmarkierung ist von Quellobjekt und Kamera getrennt. Beim Erzeugen oder Typwechsel blätterst du mit der linken und rechten Hälfte der Typzeile durch den Katalog.

Wähle **Prüfen** und kontrolliere Auftrag, Quellkennung, Ziel und Typ. Mit **Bestätigen** sendest du genau einen Auftrag. Warte auf die Bestätigung oder Ablehnung unter der Karte. Die Objektliste wird vom Server neu eingelesen. Prüfe nach einer fehlenden Bestätigung die neue Liste, bevor du erneut eingreifst. Mit **Eingriffe** kehrst du zur Objektliste zurück, um ein anderes Quellobjekt zu wählen.

**Gelände bearbeiten.** Öffne **Gelände** im Magierfenster. Prüfe Ziel, Verwendungen, Maße und Basisversion. Im Grenzland hat das Brückenbauteil die lokalen Spalten 0–3 und Zeilen 0–2 für beide Übergänge. **Karte** überlagert einzelne Felder. **Künftiges Level** ändert die künftige Definition. **Laufende Instanz** verändert das aktuelle Spiel. Ein Neustart setzt diese Instanz fort.

Wähle einen Pinsel und klicke ein Feld an oder ziehe ein Rechteck. Die gelbe Umrandung zeigt den Entwurf. Schwenke mit den Pfeiltasten und zoome mit dem Mausrad. **Rückgängig**, **Wiederholen** und **Verwerfen** bearbeiten den Entwurf. Beschreibe die Änderung und wähle **Prüfen**. Kontrolliere den Vergleich des Servers und versetze bei Bedarf Betroffene. **Übernehmen** sendet den geprüften Entwurf ausdrücklich zur erneuten Prüfung und Speicherung. Warte auf die Bestätigung mit neuer Versionsnummer. Bei einem Konflikt bleibt der Entwurf erhalten. Du kannst ihn korrigieren oder mit **Neu laden** auf einer frischen Basis arbeiten.

Gib eine **Version** ein und wähle **Vergleichen**. Prüfe Ziel, Urheber, UTC-Zeit, Beschreibung und markierte Felder. Zeige mit der Maus auf ein geändertes Feld, um den vorherigen und den neuen Wert zu lesen. Wähle bei leerem Entwurf auf diesem Ziel **Wiederherstellung vormerken**, gib einen Grund an, prüfe und übernimm ausdrücklich. Eine bestätigte Wiederherstellung erzeugt eine neue Version. Eine spätere Überschneidung oder eine aktuelle Belegung kann die Wiederherstellung verhindern.

Wähle beim Schließen oder Zielwechsel mit ungespeichertem Entwurf **Weiterarbeiten** oder **Verwerfen**. Bei Rechteverlust oder Ende des Aufenthalts verschwinden Entwurf und Verlauf sofort.

**Eigene Geländetypen.** Wähle unter **Gelände** die **Palette**. Gib eine Typkennung wie swamp, Namen, Beschreibung und Grundfarbe wie #526e3b ein. Verwende dieselbe Kennung, um eine weitere unveränderliche Version zu veröffentlichen. Wähle **Begehbar** und **Sichtdurchlässig** unabhängig. Gib das Tempo als Prozentsatz und die dekorative Höhe in Zentimetern ein.

Für ein Bild gib den Pfad zu einem PNG ein, dessen Nutzung, Übertragung und lokale Speicherung du gestatten kannst. Gib seine Herkunft an und bestätige diese Rechte. Zulässig sind 8–256 Pixel je Seite, bis 64 KiB, acht Bit RGB oder RGBA ohne Interlacing oder Zusatzdaten. Wähle **Vorschau** zum Prüfen und Anzeigen von Farbe oder Bild. **Veröffentlichen** sendet die geprüfte Fassung. Sobald der Server die Version bestätigt, kannst du sie in der Liste auswählen.

Wähle die Version und anschließend **Als Pinsel**. Markiere gezielt die gewünschten Felder und verwende im Arbeitsbereich **Prüfen** und **Übernehmen**. **Vorlage** übernimmt die Eigenschaften für eine weitere Version. Bei einer neuen Bildauswahl gib die Herkunft erneut an. Frühere Platzierungen behalten ihre Version. Bei unbestätigten Formulareingaben fragen **Gelände** und **Als Pinsel**, ob du weiterarbeiten oder den Formularentwurf verwerfen möchtest. Eine bestätigte Veröffentlichung wartet auf die Serverantwort. Magiervorschauen bleiben bei geöffneter Palette im Arbeitsspeicher. Das Spiel lädt das Bild bei sichtbaren Feldern und verwendet bei fehlendem Bild die Grundfarbe. Die Erkunderkarte zeigt die Grundfarbe der zugehörigen Version. Eine Platzierung kannst du über den Vergleich im Gelände-Arbeitsbereich wiederherstellen.

### Spielinhalte bearbeiten

Öffne im Startgebiet **Inhalte** in der Magierkarte. Wähle im **Katalog** einen Eintrag oder **Neue Definition** und scrolle rechts durch die Felder. Ein Klick auf eine Auswahlliste wechselt zur nächsten zulässigen Option. **Basis** und **Bezug** öffnen die verknüpfte Definition. Unter der Liste stehen der wirksame Wert und die Verwendungen. Mit **Definition prüfen** speicherst du einen gültigen Eintrag im Entwurf.

Scrolle in **Verbundregeln** durch die verbundenen Quest-, Fraktions-, Klassen-, Begegnungs-, Beute-, Handels- und Rezeptfelder. Sende alle Felder zusammen mit **Verbund prüfen**. Der Server meldet das blockierende Feld. Korrigiere es oder setze das Formular auf die zuletzt geprüften Werte zurück. **Rückgängig** und **Wiederholen** wechseln zwischen geprüften Entwürfen. **Verwerfen** lädt nach Bestätigung die aktive Revision.

Gib unter **Vorschau / Datei** eine künstliche UTC-Zeit in Millisekunden und einen Seed ein. **Vorschau** zeigt Dialog, Preise und Beute für fiktive Besucher. Wiederhole die Vorschau mit demselben Entwurf und denselben Eingaben für dasselbe Ergebnis. **Datei anlegen** schreibt `jme/spielinhalt.json` im Kontoprofil. Verschiebe zuerst eine vorhandene Datei. Lege das geprüfte Datenpaket dort ab, wähle **Datei vergleichen** und prüfe die geänderten Schlüssel. **Als Entwurf übernehmen** ist nach vollständigem Vergleich bei gleicher Basis verfügbar.

Wähle **Aktivieren** und bestätige die angezeigte Basis, um geprüfte Inhalte für neue Vorgänge freizugeben. Bei einem Konflikt kannst du den Entwurf behalten oder exportieren und anhand der aktiven Revision neu prüfen. Für eine Rücknahme gib die Revisionsnummer ein und wähle **Revision als Entwurf laden**. Prüfe und aktiviere den Entwurf, um eine neue Revision zu erhalten. Beim Schließen mit Änderungen kannst du weiterarbeiten oder sie verwerfen. Ein Entzug der Magierfreigabe schließt das Studio und verwirft den Entwurf sofort.

## Nach dem Neustart

**Abnahmeziel.** Diese Schritte sind im aktuellen Spiel noch nicht verfügbar.

Reißt die Verbindung bei Aufnahme oder Ausrüstungswechsel ab, fragt der automatische Wiederanschluss den ursprünglichen Beleg ab. **Bestätigt** zeigt die für die ursprüngliche Aktion gespeicherte Inventarrevision. Dein aktuelles Inventar kann sich inzwischen geändert haben. **Kein Beleg. Inventar prüfen.** bedeutet, dass der Server keinen Beleg mitgeliefert hat. Vor einer weiteren Aktion aktuellen Besitz und Ausrüstung prüfen.

Bei **Speicherung unterbrochen.** oder **Simulation pausiert.** warten, bis der Zugriff wieder funktioniert. Bei fehlender Bestätigung vor weiteren Aktionen den aktuellen Besitz prüfen. Ein erneuter Klick mit neuer Kennung ist ein neuer Auftrag.

Nach einem Serverneustart erneut anmelden und die bisherige Figur wählen. Eine bestätigte Aufnahme bleibt nach einem Absturz des Spielservers erhalten. Erkundung und gewöhnliche Bewegung seit der letzten erfolgreichen Sicherung können fehlen. Bei unerwartet älterem Inventar vor einem erneuten Versuch dem Betreiber Figur und Zeitpunkt mitteilen.

Bei „Dienst nicht verfügbar“ (HTTP 503) kurz warten und erneut anmelden. War eine Änderung im Gang, zuerst den zuletzt gespeicherten Stand prüfen. Wiederholte Fehler dem Betreiber ohne Passwort oder Sitzungsschlüssel melden.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](USER_GUIDE.md) · [![DE](images/de.png) Deutsch](USER_GUIDE_de.md)
