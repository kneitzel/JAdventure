[English](GLOSSARY.md) · [Deutsch](GLOSSARY_de.md) · [Dokumentation](docs/README_de.md)

# Glossar

| Begriff | Bedeutung |
| --- | --- |
| Attribut-Map | Rekursive Schlüssel-Wert-Darstellung eines Objekts mit konkretem Java-Klassennamen in `class`. |
| Snapshot | Speicherbarer Zustand eines Spielobjekts und der darin eingebetteten Objekte. |
| Snapshot-ID | Adresse beim Speichern und Laden eines einzelnen Snapshots, beispielsweise `player/pangadil`. |
| Objekt-ID | Stabile Adresse eines Spielobjekts, beispielsweise `player:pangadil`. Die ID kann das Objekt bei Bedarf auflösen. |
| Verwaltete Objektreferenz | Gemeinsamer Verweis, der ein geladenes Spielobjekt bis zum Entladen durch die Objektverwaltung hält. |
| Lebenszyklusstatus | Flüchtiger Zustand genau einer Java-Instanz vom Aufbau bis zur bestätigten Löschung oder Beendigung. |
| Validierungsergebnis | Strukturierte Gründe, die erklären, ob ein vollständig aufgebautes Spielobjekt verwendet werden darf. |
| Map | Definition einer Gegend mit Geometrie und benannten Platzierungen. Ihre Datei wird offline bearbeitet und gilt nach dem Serverneustart. |
| Gelände-Chunk | Unveränderliche Seite von bis zu 32×32 Zellen. Randseiten werden auf die verbleibende Fläche der Map gekürzt. |
| Einstieg | Benannte Zelle für den Eintritt in eine Zone oder Instanz. `start` bezeichnet den bisherigen Standardeinstieg. |
| Schutzzone | Rechteck der Map, das neue schädliche Aktionen sperrt, wenn das Segment zwischen den Zellmitten das Rechteck berührt oder durchquert. |
| Zone | Öffentlicher Bereich, den Spieler auf demselben Server teilen. Pro Map gibt es höchstens eine aktive Zone. |
| Instanz | Eigenständiger Durchlauf einer Map mit eigener Identität und eigenem Zustand. |
| Bereichs-ID | Typisierte Adresse einer Zone oder Instanz, zum Beispiel `zone:uebungsplatz`. |
| Spielerstandort | Zuletzt akzeptierte Bereichs-ID und nullbasierte Rasterzelle im Spieler-Snapshot. |
| Spieleraufenthalt | Serverseitiger Eintritt in einen Bereich. Jeder aktive Aufenthalt hat einen eigenen Bezug. |
| Bewegungsauftrag | Serverseitiger Weg zu einer Zielzelle mit Gangart. Jeder fällige Schritt muss bestätigt werden. |
| Gangart | Geschwindigkeit für einzelne Rasterschritte. Gehen dauert 500 Millisekunden pro Zelle, Laufen 250 Millisekunden. |
| Bestätigte Figurenphase | Aktuelle, vom Server bestätigte Bewegung oder Aktion in der persönlichen Freigabe. Die abgelaufene Zeit gehört zur Phase und bleibt auch beim Modellwechsel erhalten. |
| NPC-Vorlage | Wiederverwendbare Definition mit einem stabilen Schlüssel und Anfangswerten für Nichtspielerfiguren. |
| NPC-Platzierung | Fester Schlüssel, Startzelle und Vorlagen-ID eines NPCs in der Map-Definition. |
| NPC | Aus einer Vorlage erzeugte Nichtspielerfigur mit eigener Identität und eigenem Zustand in einer Instanz. |
| NPC-Verhaltensreferenz | Typisierte Kennung und Parameter zur Auswahl einer registrierten Serverimplementierung für einen NPC. |
| NPC-Verhaltenszustand | Fortschritt des registrierten Verhaltens, den ein einzelner NPC hält und speichert. |
| Gegenstandsvorlage | Gespeicherte Definition von Anfangsname, Kategorie und optionaler Stapelgröße eines Gegenstands. |
| Stück | Einzelnes Spielobjekt mit einer UUID, die beim Wechsel seines Orts erhalten bleibt. |
| Besitzbuchung | Serverseitig bestätigter Auftrag, der Boden, Inventar oder Ausrüstung konsistent ändert. |
| Auftragsbeleg | Gespeicherte Entscheidung mit Auftrags-UUID, Parametern, Ergebnis, bestätigter Revision und Serverzeit. |
| Fundstelle | Ort eines Bereichs, der auf eine Map-Platzierung verweist. Er hält ein Stück oder die absolute Nachschubfrist mit reservierter Ersatz-ID. |
| Sammelstelle | Definierter Kontakt in einer öffentlichen Zone. Eine bestätigte Sammlung verbraucht eine Einheit des versionierten gemeinsamen Bestands und gewährt eine Materialeinheit. |
| Schmiedeserie | Begrenzter Plan mit genau einer Rezeptfassung und einem Werkzeug. Jede Ordnungsnummer hat ihre eigene Reservierung, Zahlung und ihren Originalbeleg. |
| Weltordner | Offline-Sammlung von V2-Definitionen, ihren stabilen Identitäten und Medien mit in `World.json` hinterlegten Nachweisen. |
| Definitions-UUID | Identität bei der Inhaltsbearbeitung, die bei einer neuen typisierten Serveradresse erhalten bleibt. |
| Spielvertrag | Protobuf-Nachrichtenschema, aus dem Maven die Java-Typen für den Server erzeugt. |
| Kampfschritt | Serverseitiger Zeitschritt von 50 Millisekunden. Bewegung wird vor den fälligen Wirkungen bestätigt. |
| Kampfnachlauf | Persönliche Frist nach einer rechtmäßigen schädlichen Auslösung. Nach ihrem Ende ist die Wiederbelebung am Start möglich. |
| Wiederbelebungsangebot | Einmalig nutzbare Kennung für die Rückkehr einer toten Figur. |
| Kontositzung | Authentifizierte Browser- oder Spielverbindung mit Zugriff auf das Konto und seine Figuren. Ein Spielbefehl erfordert einen zusätzlichen aktuellen Besuch. |
| Übernahmeangebot | Befristete Kennung, die eine neue Verbindung an die genau angebotene Ablösung einer älteren Verbindung bindet. |
| Wiederaufnahme | Bindet die bisher gewählte Figur nach einem Verbindungsverlust innerhalb des Zeitfensters erneut an eine berechtigte Verbindung. |
| NPC-Revier | Heimat, Patrouillenpunkte und Reichweite der Verfolgung einer NPC-Platzierung. |
| NPC-Wiederkehr | Ein neues Exemplar, das eine besiegte Platzierung nach Ablauf der Frist an der freien Heimat übernimmt. |
| Jagdprofil | Optionale budgetierte Reviereinstellungen für einen platzierten Gegner. Der NPC speichert seine eigene aktuelle Ruhe- oder Heimkehrheilfrist. |
| Jagdeinheit | Ein kürzlich angreifender aktiver Einzelspieler oder die Gruppe solcher Spieler im selben Jagdgebiet. |
| Beobachtungsfreigabe | Persönlicher Umfang freigegebener Gelände-, Figuren- und Bodendaten für den aktuellen Aufenthalt. |
| Kartenerinnerung | Zuletzt persönlich beobachtetes festes Gelände, gespeichert je Figur und Zone oder Instanz. |
| Wallet | Bestätigtes Guthaben einer Figur in kleinsten Währungseinheiten mit eigener Snapshot-Version. |
| Rückkaufsrecht | Befristeter Anspruch der verkaufenden Figur auf das ursprüngliche Stück zum ursprünglichen Erlös. |

| Öffentlicher Übergang | Benannter Ausgang einer Map mit Quellzelle, ausdrücklicher Zielzone und geprüftem Zieleinstieg. |
| Reisebeleg | Gespeicherte Bestätigung des Auftrags mit ursprünglicher Ankunft. Die Abfrage ändert den aktuellen Besuch nicht. |
| Körperform | Kosmetische Form innerhalb einer spielbaren Rasse. Sie bleibt an der eigenen Figur gespeichert und wird bei Identifikation freigegeben. |
| Desktop-Profil | Lokale Werkzeuganordnung für einen Loopback-Server und eine bestätigte Figur. |

| Gruppenplatz | Laufender oder befristet reservierter Mitgliedsplatz im Einzelserver. |
| Gruppenangebot | Befristete Einladung oder Aufnahmeanfrage mit UUID. Bei der Antwort prüft der Server die Freigabe und den verfügbaren Platz. |
| Positionsfreigabe | Widerrufbare Freigabe einer aktuellen Zelle an Mitglieder im selben Bereich. |
| Ignorierliste | Private dauerhaft gespeicherte Namenssperren einer Figur. |
| Questdurchlauf | Persönliche Annahme einer festgehaltenen Questfassung mit Frist und eigenen Nachweisen. |
| Fraktionsruf | Bestätigter persönlicher Wert einer bekannten Fraktion zwischen −1000 und +1000. |
| Questführung | Privater Hinweis einer angehefteten Aufgabe. Genaue Zielzellen stammen aus eigener Erkundung. |
| Angelegte Tasche | Ein bestimmtes Taschenstück auf einem von vier angelegten Plätzen, mit geprüftem Inhalt. |
| Lagerkontakt | Ein definiertes Feld für den Zugriff auf das persönliche Lager außerhalb des Kampfes. |
| Geschützte Ablage | Ein freiwillig abgelegtes Stück mit einer Eigentümerfrist und absoluter Lebenszeit. |
| Privater Durchlauf | Eigene laufende Instanz mit dauerhafter Figurenbindung und absoluter Echtzeitfrist. |
| Instanzplatz | Aktiver Aufenthalt oder reserviertes Wiederverbindungsrecht für eine gebundene Figur. |
| Etappenziel | Ein dauerhafter Siegesbeleg einer festgelegten NPC-Platzierung im genauen Durchlauf. |
| Autorenentwurf | Vollständiger lokal geprüfter Satz an V2-Definitionen mit gemeinsamer Rücknahme und eigener Ausgabemöglichkeit. |
| Gegnerbudget | Geprüfte Prozentverteilung und Kosten für registriertes Verhalten relativ zur Referenz derselben Gegnerstufe. |
| Aktivierungsschlüssel | Einmalig vergebene Kennung der aktuellen Auswahl, auch bei der Rücknahme einer Archivfassung. |
| Magierbeleg | Ursprüngliche Bestätigung eines ausdrücklich freigegebenen Bereichseingriffs, gemeinsam mit seiner Wirkung gebucht. |


---

[English](GLOSSARY.md) · [Deutsch](GLOSSARY_de.md) · [Dokumentation](docs/README_de.md)
