[![UK](images/uk.png) English](USER_GUIDE.md) · [![DE](images/de.png) Deutsch](USER_GUIDE_de.md) · [Übersicht](README_de.md)

# JAdventure spielen

Probiere eine Runde mit zwei Fenstern. Die Bezeichnungen entsprechen der deutschen Spieloberfläche. [Installation](OPERATIONS_de.md#installation) · [Abnahmecheckliste](ACCEPTANCE_de.md)

## Inhalt

1. [Einsteigen](#einsteigen)
2. [Bewegen](#bewegen)
3. [Ausrüsten](#ausrüsten)
4. [Weiterspielen](#weiterspielen)
5. [Welteditor](#welteditor)
6. [Bauteileditor](#bauteileditor)

## Einsteigen

Öffne [Zu zweit.command](../Zu%20zweit.command). Robin trägt Grün, Mira Pflaumenrot. Prüfe den Namen rechts oben und den hellen Ring unter deiner Figur. Überlappende Fenster auseinanderziehen. „2 von 2 online“ bedeutet, dass beide Profile anwesend sind. Für ein Fenster [Spielen.command](../Spielen.command) öffnen, freien Namen wählen und **Welt betreten** anklicken. Die lokale Adresse beibehalten.

## Bewegen

Klicke hinter den Felsen auf freie Fläche. Deine Figur sucht einen Weg zur Markierung. Ein neuer Klick lenkt sie um. Wasser ist gesperrt. „Ziel nicht erreichbar“ bedeutet ein ungültiges Ziel. Blockieren Drache oder Mitspieler eine Engstelle, warte auf einen Umweg oder wähle ein anderes Ziel. Mit Mausrad oder **− / +** herauszoomen, um entfernte Stücke zu finden.

| Taste | Schaltfläche | Ergebnis |
| --- | --- | --- |
| 1 | Gehen | Langsam zum Ziel gehen |
| 2 | Laufen | Auch unterwegs das Tempo erhöhen |
| 3 | Angriff | Faustschlag oder Hieb mit dem angelegten Schwert |
| 4 | Blocken | Mit Schild, Klinge oder Armen schützen |

Ohne Ziel erscheint eine kurze Gangvorschau. Gesten pausieren den Weg kurz und verursachen keinen Schaden. Auch der fliegende Drache belegt die Fläche unter seinem Körper. Das Feuer ist harmlos.

**Mühlenweg.** [Muehlenweg.command](../Muehlenweg.command) öffnet für beide Spieler eine frische Partie. Der Leveltitel nennt die Variante. Gehe nach rechts. Falls du auf dem leeren Weg ein Ziel nicht erreichst, klicke weiter hinten auf den Weg. Robin umgeht die Sperre. Überquere die Holzbrücke zum Schild. [Beide Varianten vergleichen](ACCEPTANCE_de.md#p9-mühlenweg).

## Ausrüsten

1. Klicke neben den Felsen auf das **Einhandschwert** oder seine Beschriftung. Warte, bis es im **Inventar** erscheint. Wähle **Anlegen**. Nun sieht der Mitspieler das Schwert.
2. Hole den **Schild** bei den Bäumen und lege ihn an. Probiere **Blocken**. Sammle **Brustrüstung** und **Beinrüstung** und lege sie getrennt an.
3. Hole das **Zweihandschwert** hinter dem Teich. Lege es an. Einhänder und Schild kehren ins private Inventar zurück. Wähle **Ablegen** bei einer Hand, um den Zweihänder einmal zurückzulegen. Beide Rüstungsteile bleiben angelegt.

![Ein Schwert in beiden Plätzen und zwei Stücke im Inventar](images/zweihand.png)

## Weiterspielen

Jeden Standardfund gibt es einmal. **Ablegen** gibt es dem Eigentümer zurück. Ein abgemeldeter Mitspieler kann es weiterhin besitzen. **Abmelden** führt zur Profilauswahl. Schließe beide Fenster, um den gemeinsamen Start zu beenden. Derselbe Spielstand stellt beim nächsten Start Besitz und Positionen wieder her. Für eine Wiederholung nutze eine [frische Welt](OPERATIONS_de.md#frische-welt).

**Zwei gleiche Schilde.** Auf einem Server mit Nachschub erscheint am ursprünglichen Ort ein neues Stück, auch wenn du das erste noch besitzt. Scrolle im Inventar zur gewünschten Zeile. Nummern unterscheiden deine Exemplare und können sich bei Neuzugängen ändern. Halte den Mauszeiger über den Namen, um die feste ID zu sehen. Beim Anlegen des zweiten Schilds wandert der erste ins Inventar. Bei „Inventar voll“ bleibt der Fund am Boden.

## Welteditor

[Editor.command](../Editor.command) startet mit einer Kopie des Mühlenwegs. **Öffnen** lädt eine bestehende Welt. Speichere zuerst eine Kopie, falls du das Original behalten möchtest.

![Editor mit Bauteilpalette, Brücke und aktivem Level](images/world-editor.png)

1. Mit **Neue Karte** Karten-ID, erstes Bauteil, Spalten und Zeilen in **Bauteilen**, Level-ID und Titel angeben. Für IDs Kleinbuchstaben, Zahlen und Bindestriche verwenden. Die drei Startorte in der unter der Karte angezeigten Reihenfolge anklicken. **＋ Neu** im Levelbereich legt ein weiteres Level auf einer vorhandenen Karte an.
2. Links ein Vorschaubild wählen und auf einen oder mehrere Plätze klicken. Die Palette zeigt passende Teile aus dieser Datei. **Raster** schaltet die Linien um. **+** und **−** zoomen. Ein Klick auf die Prozentzahl passt die Karte ein. Geländeänderungen gelten für alle Level derselben Karte.
3. Rechts das aktive Level wählen. Auf einen Namen und dann auf den Zielort klicken. **Fundstelle** setzt ein sammelbares Stück. Typ wählen und für ein einmaliges Angebot die Sekunden leer lassen. Eine positive ganze Zahl aktiviert Nachschub. **Gegenstand** setzt ein festes Objekt. Für eine unsichtbare Sperre **Im Spiel sichtbar** abwählen und **Blockiert den Weg** aktiviert lassen. Der Editor zeigt einen gestrichelten Kreis.
4. **Esc** wechselt zur Auswahl. Eine Marke auf ein anderes Feld ziehen oder über den Stift genaue X/Y-Werte eingeben. Das Kreuz entfernt eine Fundstelle oder ein festes Objekt. Die gebogenen Pfeile nehmen Änderungen zurück oder wiederholen sie.
5. Meldung am unteren Rand prüfen. Ein gesperrter Start oder eine fehlende Platzierung verhindert das Speichern der ganzen Datei. Das genannte Level korrigieren und **Speichern** wählen. Bei der Vorlage fragt der Editor zuerst nach einem neuen Dateinamen. **Speichern unter** wechselt zur gespeicherten Kopie. [Mit der eigenen Welt spielen](OPERATIONS_de.md#start).

## Bauteileditor

[Editor.command](../Editor.command) öffnen. Links unter **Bauteile** mit **＋ Neu** eine Grasfläche in der aktuellen Bauteilgröße anlegen. Über **Bearbeiten …** oder Rechtsklick auf ein Vorschaubild ein bestehendes Teil öffnen.

![Gemalter Übergang mit zwei Fundstücken](images/parts.png)

1. Eine freie ID wie `waldsteg` vergeben. Die ursprüngliche ID ändert beim Übernehmen alle Vorkommen. Eine neue ID erzeugt eine Kopie. Für andere Abmessungen **Größe ändern …** und eine neue ID verwenden. Der Ursprung links unten bleibt erhalten. Überstehendes Gelände wird abgeschnitten. Betroffene Platzierungen vorher versetzen oder entfernen.
2. **Wasser** auswählen und über die Felder ziehen. Mit **Brücke** einen Übergang bauen. **Weg** und **Gras** sind begehbar. Das Feld links unten ist (0,0). Die gebogenen Pfeile nehmen einen Pinselstrich zurück oder wiederholen ihn.
3. Links ein Hindernis oder Fundstück wählen und die gewünschten Felder anklicken. Hindernisse blockieren mit einer Kreisfläche. Ein Fundstück ist zunächst einmalig. Zum Versetzen rechts den Eintrag und dann ein Zielfeld anklicken. Über den Stift genaue X/Y-Werte, Modell und Radius oder Gegenstandstyp und Sekunden bis zum Nachschub einstellen. Das Kreuz entfernt den Eintrag. **Esc** beendet das Werkzeug.
4. **Abbrechen** verwirft die lokalen Änderungen. **Übernehmen** fügt das Teil dem Weltentwurf hinzu. Bei passender Größe ist es als Pinsel aktiv. Auf die gewünschten Kartenplätze klicken. Bei einer anderen Größe über **Neue Karte** das Teil als Anfangsbelegung wählen. Übernommene Platzierungen im Bauteileditor ändern. Für Ergänzungen in nur einem Level die Levelwerkzeuge verwenden.
5. Weltstatus prüfen und **Speichern** wählen. Der Server prüft alle Vorkommen. Ein Hindernis am Rand kann einen benachbarten Start oder Fundort sperren. [Ergebnis prüfen](ACCEPTANCE_de.md#p11-bauteileditor).

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](USER_GUIDE.md) · [![DE](images/de.png) Deutsch](USER_GUIDE_de.md)
