[![UK](docs/images/uk.png) English](GLOSSARY.md) · [![DE](docs/images/de.png) Deutsch](GLOSSARY_de.md) · [Übersicht](docs/README_de.md)

# JAdventure · Begriffe

Diese Begriffspaare gelten für das Spiel und seine [Regeln](docs/SPECIFICATION_de.md). Namen im Protokoll behalten ihre Schreibweise. Robin kann beispielsweise den Schild zurück ins Inventar legen, ohne ihn auf die Wiese zu legen.

## Welt und Zeit

| Englisch · Deutsch | Bedeutung in diesem Spiel |
| --- | --- |
| Start menu · Startmenü | Lokale jMonkeyEngine-Auswahl. Öffnet das Kontoformular oder die Profilwahl der Wiese. Die Wahl einer lokalen Figur verbindet mit einem DEMO-Server. |
| Tool group · Werkzeuggruppe | Ein oder mehrere Reiter mit gemeinsamer Lage, Größe und Deckkraft. Angedockte Gruppen begrenzen die Spielansicht. Freie Gruppen liegen darüber. |
| Former window layout · Alte Fensteranordnung | Lokale Datei des früheren Spielclients. Die Entscheidung, sie zu behalten oder zu löschen, gilt im Betriebssystemprofil und kann mehrere Spielkonten betreffen. |
| Display · Anzeige | Reine Anzeigen lassen Klicks zur Welt durch. Die Aktionsknöpfe selbst verbrauchen Klicks. |
| Destination · Laufziel | Ein goldener Ring markiert einen Auftrag. Erst bestätigte Schritte bewegen die Figur. |
| Focus · Fokus | Eine gemerkte persönliche Beobachtung. Bei Sichtverlust verfällt sie auch dann, wenn jemand mit gleichem Namen erscheint. |
| Operating mode · Betriebsart | DEMO verwendet einen lokalen Spielstand. STANDALONE übernimmt alle Kontorollen. CLUSTER weist Rollen ausdrücklich zu. Eine reine Konfigurationsprüfung erlaubt noch keine Aufnahme. |
| Writer term · Besitznummer | Steigende Nummer je dauerhafter Instanz. Ein neuer Prozess mit neuer Aktivierung erhält eine höhere Nummer. Die Datenbank prüft alle drei vor jedem Commit. |
| Pending passage · Offene Reise | Bezahlte Abreise ohne aktive Steuerung. Ein Beleg bleibt bis zur bestätigten Ankunft oder sicheren Rückkehr mit Erstattung offen. |
| Database profile · Datenbankprofil | Speicherauswahl des Servers, getrennt vom Spielprofil. Die Schemahistorie verzeichnet die angewendeten Strukturversionen. |
| Account · Konto | Privater Login und stabile ID. Admin und Magier sind unabhängige Rechte. |
| Wizard · Magier | Eigenes Spielrecht für vollständige Einsicht und direkte Eingriffe im aktuellen Level während des Spiels. Es verleiht keine Verwaltungsrechte. |
| Draft · Entwurf | Private Vorschau in den Koordinaten eines Bauteils, einer Karte, eines künftigen Levels oder einer laufenden Instanz. Die Basisversion bleibt bis zum Übernehmen oder Verwerfen fest. |
| Terrain version · Geländeversion | Unveränderliche Eigenschaften eines Geländetyps. Das Bemalen bindet ein Feld an genau diese Version. |
| Observation window · Beobachtungsfenster | Begrenzter Bereich für den Vergleich der aktuellen Beobachtungen einer Figur mit der vorherigen Freigabe in Weltkoordinaten. |
| Observation key · Beobachtungskennung | Kennung einer ununterbrochenen Erscheinung während eines Besuchs. Mehrere Figuren dürfen denselben Namen tragen. Eine geteilte Erscheinung hat eine Anzeigekennung ohne Auswahlrecht. |
| Observation dependency · Sichtabhängigkeit | Ort, Sichtlinie, Erscheinung oder Freigabe, deren Änderung sich auf einen Beobachter auswirken kann. Die Prüfung allein erteilt kein Zugriffsrecht. |
| Encoded length · Kodierte Länge | Anzahl der Byte in den gewählten Protobuf-Feldern einschließlich eingebetteter Längen. Bei Text zählen die UTF-8-Byte. Die Ausgabe gehört der Nachricht bis zur Übernahme durch den jeweiligen Empfänger oder bis zum Verwerfen. |
| Exploration boundary · Erkundungsrand | Letzter Punkt eines Abschnitts, bis zu dem die ganze Körperfläche auf persönlich bekanntem Boden weiterkommt. Neue Beobachtungen können die Fortsetzung verlängern oder verändern. |
| Load grade · Laststufe | Spielraum für unkritische Arbeit je Aktivierung. Ein langsamer Empfänger verbraucht sein eigenes Ausgabekontingent. Ein verspäteter Vorschlag kann keinen Schritt bestimmen. |
| Inventory claim · Inventarreservierung | Bindung einer Figur und eines Stücks an einen angenommenen Transfer bis zum sicheren Ausgang der ursprünglichen Buchung. |
| Viewport · Kameraausschnitt | Für die Anzeige angeforderter Ausschnitt. Eine Verschiebung deckt keine unbekannten Felder auf. |
| Exploration map · Erkunderkarte | Das Werkzeug **Karte** zeigt dasselbe persönliche Gelände wie die Spielkamera. Nur der Server gibt neue Beobachtungen frei. Am Rand stoppt die Mitte. Fehlende Felder bleiben bis zur passenden Freigabe dunkel. |
| Private recall · Persönliche Nachladung | Gesonderte Anfrage nach den zuletzt beobachteten festen Werten, die auf dem Gerät fehlen. Geliehene Sicht allein erzeugt keine Erinnerung. |
| Account world · Kontowelt | Gemeinsame Spielinstanz nach Anmeldung und Figurenwahl. Die Datenbank speichert den Fortschritt der Figuren getrennt von den lokalen Testprofilen. |
| Part · Bauteil | Wiederverwendbares Rechteck mit Bodenfeldern, festen Hindernissen und optionalen lokalen Fundstücken. Jede Verwendung auf der Karte erzeugt eigene Fundstellen. |
| Chunk · Chunk | Technischer Abschnitt mit bis zu 32 × 32 Quadratmeterfeldern. Randseiten enden an der Levelgrenze. Ein Bauteil kann mehrere Abschnitte überqueren. |
| Offline editor · Offline-Editor | Eigenes Programm für lokale Weltdateien. Onlineziele lassen sich nur über die Magierwerkzeuge ändern. |
| Anchor · Kartenpunkt | Benannte Weltkoordinate. Mehrere Leveleinträge können sie verwenden. Wird eine Marke im Editor versetzt, bleiben andere Verweise an Ort und Stelle. |
| Map · Karte | Zusammengesetztes Gelände mit benannten Punkten für Levelautoren. |
| Level · Level | Karte mit Startpunkten, Fundstellen und festen Objekten. Sichtbarkeit und Blockade sind unabhängig. |
| Zone · Zone | Simulation einer aktiven Instanz auf dem Server. |
| Instance · Instanz | Ein Durchlauf eines Levels mit eigener UUID, Positionen, Exemplaren und Terminen. |
| Activation · Aktivierung | Ein Ladevorgang eines Durchlaufs mit Instanz-ID und Generation. Ein neuer gewöhnlicher Durchlauf der Kontowelt erhält eine neue ID. |
| Stay · Aufenthalt | Ein Besuch einer zugelassenen Figur. Auch die sofortige Rückkehr in dieselbe Aktivierung beginnt einen neuen Besuch. |
| Simulation step · Simulationsschritt | Ein Fortschritt um 50 ms auf dem eigenen Taktraster der Aktivierung. |
| Input cutoff · Eingabegrenze | Der Zeitpunkt, an dem der Schreiber die Eingaben eines Schritts festlegt. Spätere Absichten warten mindestens bis zum nächsten Schritt. |
| Paused activation · Pausierte Aktivierung | Ein Level, das bei zu großem Rückstand keine neuen Aktionen annimmt. Abbruch und Beobachtung bleiben möglich. |
| Placement · Platzierung | Eine Regel für das Erscheinen eines NPCs. Sie bleibt beim Austausch erhalten. Jedes Exemplar hat eine eigene Identität. |
| Profile · Profil | Dauerhafter lokaler Name, Robin oder Mira. Es gibt keine Passwort- oder Kontoprüfung. |
| Session · Sitzung | Eine Verbindung eines lokalen Profils oder eine angemeldete Kontobindung. Eine unterbrochene Spielsitzung eines Kontos lässt sich innerhalb von 30 Sekunden wieder aufnehmen. |
| Checkpoint · Sicherungspunkt | Aufnahme eines Aufenthalts. Nur unveränderte Seiten quittieren. Im Normalbetrieb alle vier Sekunden erfassen. Für Ressourcen gelten fünf Sekunden, für Ort und Erkundung zehn. Beim Austritt und kontrollierten Stopp erneut sichern. Eine Datensicherung ist eine gesonderte Kopie der gesamten Datenbank. |
| View sequence · Ansichtsfolge | Nummer einer gesendeten persönlichen Ansicht innerhalb eines Aufenthalts. Bestätigung bedeutet lückenlose Übernahme bis zu dieser Ansicht. |
| Permission generation · Freigabegeneration | Ein Entzug macht bisherige Ansichten und unvollständige Übertragungen ungültig. Eine neue Freigabe erfordert einen neuen Stand. |
| Connection pool · Verbindungspool | Der Server hält wiederverwendbare JDBC-Verbindungen vor. Eine Transaktion belegt einen Platz exklusiv. Die H2-Verbindung zum Offenhalten der Datei zählt gesondert. |
| Actor · Figur | Sichtbare Person oder sichtbarer Drache. Der Server bestimmt Position, Blickrichtung und Aktion. Das lokale Modell stellt sie dar. |
| Perception · Wahrnehmung | Was eine Figur jetzt erkennen kann. Eine Silhouette zeigt einen anonymen Umriss. Die Erscheinung ergänzt Rasse oder Gegenstandsart. Identität erlaubt den öffentlichen Namen und die Ausrüstung oder die Kennung zum Aufnehmen eines Bodenstücks. |
| Tick · Simulationsschritt | Ein Simulationsintervall von 50 ms bei belegter Zone. Die Bildausgabe ist davon unabhängig. |
| Revision · Revision | Ordnungszahl für Weltänderungen. Sie steigt auch durch Befehle und Sitzungswechsel. |
| Frame · Zustandsbild | Vollständige Ansicht für einen Empfänger und eine Revision. Der Kontoclient setzt sie auch aus Änderungen zusammen. Der Vergleich schließt aktuelle Freigaben und eigenes Inventar ein. Belege beschreiben frühere Buchungen getrennt. |
| Sequence · Folge | Nummer je Aufenthalt. Eine Änderung im Sendebetrieb nennt als Basis die zuletzt ausgegebene Nummer. Im Abrufvergleich gilt die bestätigte Nummer. |
| NPC · Nichtspielerfigur | Servergesteuerte Figur mit getrennten Sperren für näher kommende Spieler und NPCs. |
| Footprint · Grundfläche | Kollisionskreis um die Mitte einer Figur. Der fliegende Drache der Kontowelt schaltet beide Sperren aus. |
| Hatchling · Jungdrache | Selbstständiger Drache der lokalen Wiese oder der Kontopatrouille. Sein goldenes Feuer ist harmlos. Nur ein Angriff im Kontoabenteuer kündigt einen Biss an. |
| Geometry level · Geometriestufe | Eine von zwei gewichteten Oberflächen auf demselben Figurenskelett. Das Profil wählt die Stufe anhand der projizierten Größe. Pose, Griffe und Hinweise bleiben an der Figur. |
| Render interval · Renderintervall | Zeit zwischen zwei abgeschlossenen Render-Rückrufen. Die tatsächliche Bildschirmausgabe ist ein eigener Messwert. |
| Local variant · Lokale Variante | Verträgliche Modellfassung für einen Spielprozess. Sie ändert nur das Aussehen. |
| Landing · Landung | Die ersten acht Schritte am Boden nach dem Flug. In der Kontowelt meldet der Server `land` erst bei freiem Platz. Auf der lokalen Wiese bleibt der Kollisionskreis auch im Flug bestehen. |

## Besitz und Darstellung

| Englisch · Deutsch | Bedeutung |
| --- | --- |
| Item type · Gegenstandstyp | Benannte Definition mit Plätzen und Modell, gemeinsam für alle Exemplare des Typs. |
| Item instance · Exemplar | Einzelnes Stück mit dauerhafter UUID. Besitzer und Ort können sich ändern. |
| Spawn · Fundstelle | Benanntes Angebot mit Typ, Ort und optionaler Frist ab der Entnahme. |
| Respawn · Nachschub | Neues Exemplar am frei gewordenen Ort nach Ablauf der Frist. Das erste bleibt bei seinem Besitzer. |
| Item · Gegenstand | Ein bestimmtes Exemplar an genau einem Ort. Ein sichtbares Stück kann noch geschützt sein. Bei zwei Ansprüchen erhält es nur der Gewinner. |
| Inventory · Inventar | Mitgeführte, gerade nicht angelegte Gegenstände. Nur der Eigentümer sieht sie. |
| Loadout · Mitgeführter Bestand | Inventar und Ausrüstung einschließlich Tascheninhalt und eingesetzter Stücke. Lager und Rückkaufansprüche bleiben getrennt. |
| Equipment · Ausrüstung | Für andere sichtbare angelegte oder gehaltene Gegenstände. Ein Ausrüstungsplatz ist eine Belegungsstelle. Ein Zweihänder belegt zwei Plätze. |
| Garment · Kleidungsstück | Ein sichtbarer Bereich des Menschenmodells. Ein Vorschaustil hat weder eine Inventarkennung noch eine Kampfwirkung. Rüstung bedeckt Brust oder Beine. |
| Take / equip / unequip · Aufnehmen / Anlegen / Ablegen | Boden → Inventar → Ausrüstung → Inventar. Auf der lokalen Wiese fehlen Fallenlassen und Handel. In Kontowelten sind Ablage und Handel eigene Aktionen. |
| Rig / socket · Skelett / Ansatzpunkt | Gelenkstruktur und benannte lokale Position, an der Geometrie oder Griff sitzt. Kleidungsbereiche sind von Waffenplätzen unabhängig. |
| Request ID · Vorgangs-ID | Schlüssel des Clients für eine Absicht. Der Kontoserver merkt sich erfolgreiche Übertragungen je Figur. Nach Abbruch denselben Schlüssel abfragen. Ein Beleg beschreibt ein früheres Ergebnis und kann den heutigen Besitz nicht ersetzen. |
| Tool · Werkzeug | Lokaler Bereich zum Gruppieren, Teilen, Herausziehen oder Ausblenden. Schließen erhält den Spielzustand. |
| Character · Spielfigur | Dauerhafte öffentliche Identität mit eindeutigem Namen und einem Eigentümer. Die Rasse bestimmt Grundwerte und verfügbare Körperformen. Der private Anmeldename dient nie als Figurenkennung. |
| Reference path · Referenzweg | Geordnete Szenarien in Kontoclient, Webverwaltung, Inhaltseditor und ursprünglicher lokaler Demo. |
| Load series · Lastreihe | Folge wiederholbarer Spielerzahlen in unabhängigen Kopien einer künstlichen Grenzlanddatenbank. |
| Recovery set · Wiederherstellungssatz | Datenbanksicherung, zugehörige freigegebene Ressourcen, Software und genehmigte Implementierungsversionen für eine getrennte Wiederherstellung. |
| Load window · Lastfenster | Messzeit zwischen Start nach dem Aufwärmen und der Schlussprobe. Der Treiber behält das volle Soll. Ein Gast kann dieselbe aktuelle Ansicht mehrfach prüfen, ohne dass der Server erneut Daten sendet. Nach Fehlern nur mit einem frischen Testbestand wiederholen. |
| Action latency · Antwortzeit einer Aktion | Zeit bis zur Spielantwort beim Treiber. Ab Solltermin zählt auch die Verzögerung vor dem Aufruf. Ab Versand beginnt die Messung direkt vor dem Aufruf. Beide Messungen sind von der Darstellung in jME unabhängig. |
| Counterentry · Gegenbuchung | Neue Belastung mit Bezug zur bestätigten Kupfergutschrift und ihrer Begründung. |
| Dragon watch · Drachenwache | Persönlicher Auftrag nach der Bauerngeschichte zur Herstellung eines Kurzschwerts und Mithilfe beim Drachensieg. |
| Release history · Versionsverlauf | Unveränderliche Fassungen geprüfter Szenariodaten mit Autor, Zeitpunkt und zugehöriger Auftragsversion. |
| Content package · Inhaltspaket | Lokale versionierte Datendatei mit freigegebenen Definitionen, Szenarioparametern und deren Herkunft. |
| World definition · Weltdefinition | Eine JSON-Datei unter einer Inhaltsart mit bleibender UUID und versionierten Feldern. Ein lesbarer Verweis benennt Art und relativen Pfad. |
| Scenario · Szenario | Gemeinsam geprüfte Dorfregeln für Geschichte, Dienste, Ausbildung und Bossbeute. |
| Catalogue draft · Katalogentwurf | Eine private typisierte Arbeitskopie einer aktiven berechtigten Sitzung. |
| Solo trial · Einzelprüfung | Eine servergeführte Übung zum Erlernen einer Richtung ohne Verbrauch von Ausrüstung oder Kampfvergütung. |
| Pinned objective · Angeheftete Aufgabe | Ausgewählte Aufgabe in einem kompakten Fenster der aktuellen Figurensitzung. |
| Warrant · Fahndung | Zeitweilige Einschränkung für einen persönlichen Vorfall, getrennt vom dauerhaften Ruf. |
| Delivery deadline · Lieferfrist | Ausschließliche Zeitgrenze für die wirksame Übergabe der geforderten Stücke. |
| Task credit · Aufgabennachweis | Dauerhafte Anrechnung eines bestätigten Ereignisses in einem bestimmten Questdurchlauf. |
| Dialogue offer · Gesprächsangebot | Kurzzeitige Auswahl für genau einen Besucher, ein Exemplar und einen Queststand. |
| Quest run · Questdurchlauf | Eine Annahme durch eine bestimmte Figur mit fester Version und eigenen Antworten. |
| Quest guide · Questhinweis | Grobe Richtung zu einem unerforschten angehefteten Questgebiet oder feste Kartenmarkierung auf persönlich bekanntem Gelände. |
| Pinned objective · Angeheftetes Ziel | Persönliche Kurzansicht eines laufenden Kapitels im aktuellen Aufenthalt. Die Anheftung ändert den Durchlauf nicht. |
| Reputation · Ruf | Persönlicher Wert von −1000 bis +1000 unabhängig vom Mitgliedsrang. |
| Economic circuit · Wirtschaftskreislauf | Ein Stück von der Herstellung über Weitergabe, Lagerung und Rückkauf bis zur Zerstörung. |
| Production unit · Werkstatteinheit | Eine bestätigte Rezeptausführung einer Serie mit Serienkennung und laufender Nummer. |
| Occupation · Beruf | Dauerhafte Fertigkeiten und gelernte Rezeptkennungen unabhängig von der Kampfausbildung. |
| Trade approval · Tauschzustimmung | Zustimmung einer Figur zur genau angezeigten Revision eines beidseitigen Angebots. |
| Buyback · Rückkauf | Ein reserviertes Original ausschließlich für die verkaufende Figur bei einer dauerhaften Händlerzuordnung. |
| Cart · Warenkorb | Vorgeschlagener Austausch konkreter Exemplare, Mengen, Materialien und Beträge für einen Besucher am gewählten Schalter. |
| Exchange revision · Tauschrevision | Gemeinsame ganzzahlige Version beider Seiten einer Vereinbarung. Ein geändertes Angebot löscht beide Zustimmungen. Die ursprüngliche UUID bezeichnet ihren persönlichen Beleg. |
| Allocation · Zuteilung | Gemeinsame Ware und Auffüllplätze für genau eine Figur und einen bestimmten Warenkorb. Der Beleg weist die Buchung nach. |
| Follow-up · Folgeauftrag | Dauerhafter Auftrag aus der Zahlungsbuchung. Der Händler sichert Wirkung und Erledigung gemeinsam. |
| Unit price · Einzelpreis | Bestätigter Kupferbetrag je Einheit einschließlich Zustand und zulässiger Faktoren. |
| Matched trial · Paarvergleich | Wiederholbarer Gruppenlauf mit identischem Zeitplan und geänderter Spezialisierung genau eines Mitglieds. |
| Bond · Schutzbund | Zeitlich begrenzte Übernahme eines Schadensanteils eines anderen Mitglieds vor den Schilden beider Empfänger. |
| Coating · Giftauftrag | Zeitlich begrenzter Vorrat auf einer bestimmten Klinge, den schädigende Treffer verbrauchen. |
| Recall allowance · Rückrufkontingent | Eine erfolgreiche Kampfrückkehr je Gruppe und Bossversuch, unabhängig von der Anzahl abgegebener Angebote. |
| School lock · Schulsperre | Unterbrechung eines laufenden Zaubers und vorübergehende Sperre weiterer Zauber seiner Schule. Die Schadensart bleibt eine eigene Eigenschaft. |
| Perfect block · Perfekter Block | Die ersten sechs Simulationsschritte nach bewusstem Heben des Schildes bei abgelaufener Sekundensperre. |
| Body form · Körperform | Dauerhaft gewähltes Aussehen einer spielbaren Rasse. Bei der Figurenanlage wählt **Gestalt** eine männliche oder weibliche Form. Die Körperform verwendet die Spielwerte der Rasse und die gemeinsame Ausrüstung. |
| Character class · Charakterklasse | Dauerhafte Ausbildung einer Figur. Eine identifizierte Figur zeigt ihr Klassenmerkmal in beiden Geometriestufen. Eine Spezialisierung ist eine unabhängig erlernte und wechselbare Richtung innerhalb dieser Klasse. |
| Class preview · Klassenvorschau | Persönliche Ansicht der gewählten Richtung und des Attributs sowie von aktiver Richtung, Stufe und freien Punkten. Die Vorschau schaltet keine Fähigkeit frei. Wechsel und Punktevergabe brauchen eine eigene Bestätigung. |
| Collection claim · Abholanspruch | Beim Sieg einer Figur zugeordnetes Stück, das bis zur Abholung für Inventaraktionen gesperrt bleibt. |
| Personal quality roll · Persönlicher Qualitätswurf | Private Wahl der niedrigsten gewünschten Ausrüstungsstufe innerhalb eines berechtigten Kreises. |
| Ability credit · Fähigkeitspunkt | Guthaben einer einzelnen Figur an der Stufengrenze, getrennt von freien Attributen und Übung. |
| Reward circle · Beutekreis | Eine zugelassene Gruppenkennung oder einzelne Figur im Versuch gegen einen Gegner. |
| Death transition · Todesübergang | Endgültiger Nullstand mit einer gemeinsamen Todeskennung für alle konkurrierenden Angebote. |
| Combat log · Kampfprotokoll | Eigene Ergebnisse und öffentliche Gesten, die diese Figur beobachten konnte. |
| Encounter attempt · Begegnungsversuch | Eine Laufzeitkennung für die aktive Begegnung, ihre Phasenentscheidungen und die beteiligten Figuren. |
| Threat list · Kampfliste | Aktuelle Gegner und ihre Bedrohung für einen NPC, beim Ende der Verfolgung gelöscht. |
| Pack assistance · Rudelhilfe | Begrenzter Ruf eines gewöhnlichen Wolfs an geeignete nahe Tiere. Ein gerufener Helfer führt seine eigene Kampfliste und gibt den Ruf in diesem Kampf nicht weiter. |
| Home recovery · Heimkehrschutz | Geschützte Rückkehr nach Verlust des letzten gültigen Gegners. Sie endet am Heimatpunkt mit vollem Leben. |
| Movement correction · Positionskorrektur | Vom Server bestätigtes Versetzen an einen erreichbaren Ort nach wiederholt gescheiterter Bewegung. Exemplar und aktuelle Tätigkeit bleiben erhalten. |
| Combat link · Kampfbeteiligung | Eine aktive Gegnerbeziehung innerhalb eines gegebenenfalls länger andauernden Kampfstatus. |
| Spell pulse · Zauberschritt | Eine Anwendung eines Kanals, deren Kosten unmittelbar vor der Wirkung bezahlt werden. |
| Effective healing · Wirksame Heilung | Heilung, die nach gleichzeitigem Schaden fehlendes Leben auffüllt. Überheilung bleibt getrennt. |
| Damage component · Schadensanteil | Typbezogener Teil eines Treffers mit gemeinsamer Reaktion und gemeinsamem kritischem Ergebnis. |
| Ability grant · Fähigkeitsquelle | Eine konkrete Möglichkeit, eine Fähigkeit mit bestimmtem Rang, eigenen Kosten und festgelegtem Geltungsbereich der Abklingzeit einzusetzen. |
| Weapon interval · Waffenintervall | Mindestabstand zweier Angriffsbeginnzeiten, auch nach Unterbrechung und Waffenwechsel. |
| Target focus · Fokusziel | Separat gemerkte Beobachtung, die mit dem Ende der persönlichen Sicht verfällt. |
| Local journey · Lokale Reise | Ausdrücklicher Ortswechsel der Figur mit einer bestätigten Ankunft und ursprünglichem Beleg auf demselben Server. Bei einer unbestätigten Reise hält der Server beide Seiten bis zum Abgleich mit dem ursprünglichen Beleg frei. |
| Live chat · Livechat | Persönliche Zustellung an verbundene Empfänger. Optionale Betriebsnachweise bleiben vom Spielerkanal getrennt. Die lokale Liste enthält bis zu 100 Nachrichten des laufenden Besuchs. |
| Group signal · Gruppensignal | Zeitlich begrenzter Gruppenhinweis oder Prioritätssymbol. Beide gewähren keine Sicht. |
| Adventure group · Abenteuergruppe | Vorübergehender Zusammenschluss auf dem Server mit einer Leitung und festem nummeriertem Platz je Mitglied. Der Gruppenstatus fasst freigegebene Werte für Mitglieder zusammen. Er erteilt keine Gelände- oder Positionsfreigabe. |
| Personal shortcut · Persönlicher Schnellzugriff | Lokaler Verweis der Figur auf ein bestimmtes Ausrüstungsstück oder ein geeignetes Stück eines Typs. Fehlende Einzelstücke bleiben sichtbar unverfügbar. F1 bis F12 je Figur separat belegen. |
| Quick slot · Schnellplatz | Taste 5 belegt für einen Besuch einen aktiven Rang aus einer bestimmten Quelle. Ihr Entzug sperrt die Nutzung. F1 bis F12 bleiben getrennte Gegenstandsbindungen. |
| Voluntary drop · Freiwillige Ablage | Persönlicher Gegenstand mit befristetem Aufnahmevorrang und eigenem Ablauf unabhängig von Erzeugungspunkten. |
| Item quality · Gegenstandsstufe | Erzeugte Grundqualität. Unabhängige Verbesserungen gehören zum selben Exemplar und ändern dessen Stufe nie. |
| Item level · Itemlevel | Dauerhafte ganzzahlige Wertigkeit eines Ausrüstungsstücks. Das Budget ergibt sich aus Itemlevel, Punkten je Stufe und dem Faktor des Ausrüstungsplatzes. |
| Suppression · Unterdrückung | Die Anwendung bleibt bestehen und ihre Dauer verstreicht ohne wirksamen Beitrag. Bei einer Aussetzung fehlt eine Voraussetzung. |
| Effective value · Wirksamer Wert | Abgeleitete Eigenschaft eines Spielers oder NPCs. Maßgeblich sind die tatsächlichen Ursachen einschließlich der Lage mitgeführter Gegenstände. |
| Preset · Ausrüstungssatz | Persönliche geordnete Liste von Exemplar-UUIDs und bevorzugten Ausrüstungsplätzen. Fehlende Stücke verhindern das Anlegen. Beim Ausbilder trägt er den Namen einer erlernten Spezialisierung. |
| Material stack · Mengenstapel | Eine UUID an einem Ort mit einer positiven Anzahl austauschbarer Einheiten derselben Version. Individuelle Ausrüstung zählt immer als eine Einheit. |
| Smith contact · Schmiedekontakt | Persönliche Vorstellung beim Schmied auf der Wiese. Nur der Besucher sieht die Angebote. |
| Forge unit · Schmiedeeinheit | Ein einzeln bestätigter Teil eines Serienauftrags. Ein Beleg identifiziert Serie und Einheit. Berufsschritte werden getrennt geführt. |
| Directed relationship · Gerichtete Beziehung | Einstellung einer Figur zu einer bestimmten anderen Figur. Die Gegenrichtung ist unabhängig. |
| Behavior assignment · Verhaltenszuordnung | Ein Figurenexemplar, eine Zuordnungskennung und ein eigener Implementierungszustand. |
| Inventory revision · Inventarrevision | Zähler gebuchter Besitzaktionen einer Figur. Die separate Verbindungssequenz kennzeichnet eine Ansicht. |
| Stock version · Bestandsversion | Die globale Version ordnet Stückänderungen. Eine Bestandsmarke nennt die letzte globale Version für einen Eigentümer, den dauerhaften Boden oder die Ablagen eines Levels. Die Inventarrevision zählt separat die Belege der Figur. |
| Receipt · Beleg | Ursprüngliches gebuchtes Ergebnis einer Figur und Auftragskennung. Der Besitz kann inzwischen anders aussehen. |
| Item location · Gegenstandsort | Pro lebender UUID genau eine Bodenposition oder ein Eigentümer mit Ausrüstungskennzeichen. |
| Binding · Versionsbindung | Ein Exemplar behält seine Vorlage und Version samt geerbten Werten. Ohne Überschreibung gilt wieder die Vorgabe. |
| Instance store · Instanzspeicher | Benannte PostgreSQL-Datenbank für Fassung und Ladezähler eines Durchlaufs. Die Registry hält Datenbankkennung und Zuordnungsrevision fest. Der Speicher bleibt bei einem Serverwechsel gleich. |
| Offline move · Offline-Umzug | Bei gestoppten Spielprozessen wechselt ein Administrator den Speicher einer bestehenden Instanz. Die dauerhafte Startsperre bleibt bis zum geprüften Wechsel oder Abbruch bestehen. |
| Placement offer · Platzierungsangebot | Ein Prozess meldet für eine freigegebene Route seine aktuelle Reserve. Erst die bestätigte Startreservierung belegt den Platz. Eine Eintrittsreservierung betrifft dagegen eine Figur. |
| Fence marker · Übernahmestand | Letzte im Register bestätigte Besitznummer je Schreibziel. Erst wenn beide Ziele dieselbe neue Nummer bestätigen und das Gebiet geladen ist, kann der neue Besitzer starten. |
| Control revision · Steuerungsrevision | Änderungsstand einer laufenden Aktivierung für bestätigte Eingriffe und automatische Quarantänen. Die Sollfassung für den ganzen Verbund hat einen eigenen Zähler. |
| Diagnostic recording · Diagnoseaufzeichnung | Befristete Auswahl von Entscheidungen und Ursachen für eine Instanz. Ein Export enthält weder Nutzdaten noch Anmeldeinformationen. |
| Maintenance plan · Wartungsplan | Vom Administrator bestätigter Bereich und Termin. Der Plan bleibt bis zur gesonderten Freigabe wirksam. Jede betroffene Aktivierung bestätigt die Sicherung einzeln. |
| Recovery set · Sicherungssatz | Gemeinsame Offline-Kopie der Speicher und des Serverpakets samt Manifest und Abschlussmarke. Jede Generation hat eine eigene UUID. |

## Begriffe für den Ausbau

Ein **Transfer** wechselt die Instanz einer Figur. Ein **Dungeon** kann private Instanzen pro Figur oder Gruppe haben. Ein **Reset** beendet einen Durchlauf. Nach dem Entladen kann der Durchlauf fortsetzbar bleiben. JADV-139 unterstützt Transfers zwischen festen Zonen. Siehe [geplanter Ausbau](docs/SPECIFICATION_de.md#geplanter-ausbau-von-figuren-und-spielwelt).

| Begriff | Bedeutung |
| --- | --- |
| Map key · Map-Kennung | Stabile Identität, die Eingänge und Versionen einer Map verbindet. |
| Instance binding · Instanzbindung | Zuordnung einer Figur zu einem konkreten Durchlauf einer Map. |
| Milestone · Etappenziel | Bestätigter gemeinsamer Erfolg, der einen Teil des Zustands eines Durchlaufs bestimmt. |
| Return location · Rückkehrort | Ort außerhalb der Instanz, von dem die Figur eingetreten ist und zu dem sie beim Hinausteleport zurückkehrt. |
| Personal site · Persönliche Fundstelle | Ort mit einem sammelbaren Fund, den jede berechtigte Figur unabhängig nutzen kann. |

---

[Übersicht](docs/README_de.md) · [![UK](docs/images/uk.png) English](GLOSSARY.md) · [![DE](docs/images/de.png) Deutsch](GLOSSARY_de.md)
