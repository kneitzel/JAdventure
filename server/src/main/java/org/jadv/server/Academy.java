package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Gear;
import de.jadventure.world.Party;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.Vocation;
import static org.jadv.protocol.Wizard.*;

/** Isolated, turn-based solo drills. Props, opponents and the practice partner never enter the world ledger. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Academy {
    /** @param title public objective
     * @param actions permitted practice moves */
    record Lesson(String title,List<String> actions) {
        /** @param title public objective
         * @param moves choices */
        Lesson(String title,String... moves) { this(title,List.of(moves)); }
    }

    /** Practice moves are local controls, independent of the techniques awarded. */
    static final Map<String,Lesson> LESSONS=Map.ofEntries(
            Map.entry("Verteidiger",new Lesson("Zwei Gegner binden und den Partner 10 s schützen","Binden","Schützen")),
            Map.entry("Waffenmeister",new Lesson("Mit beiden Waffen treffen und parieren","Schwert","Axt","Parieren")),
            Map.entry("Berserker",new Lesson("Drei Angreifer im selben Kampf besiegen","Angreifen")),
            Map.entry("Feuermagier",new Lesson("Drei Schritte im Flammenfeld erzielen","Feld legen","Halten")),
            Map.entry("Frostmagier",new Lesson("Fünf Sekunden außer Reichweite halten","Zurückweichen")),
            Map.entry("Arkanist",new Lesson("Übungszauber unterbrechen","Abwarten","Unterbrechen")),
            Map.entry("Heiler",new Lesson("40 fehlende Lebenspunkte heilen","Heilen")),
            Map.entry("Bewahrer",new Lesson("20 Schaden absorbieren","Schirmen")),
            Map.entry("Schattenpriester",new Lesson("Vier Schritte des Schattenmals erzielen","Mal setzen","Halten")),
            Map.entry("Assassine",new Lesson("Unerkannt im Rücken eröffnen","Schleichen","Umgehen","Eröffnen")),
            Map.entry("Duellant",new Lesson("Unterbrechen und Abschlussstoß ausführen","Unterbrechen","Abschlussstoß")),
            Map.entry("Waldläufer",new Lesson("Gebundenes Ziel treffen","Falle legen","Schießen")),
            Map.entry("Beschützer",new Lesson("30 Schaden übernehmen","Abfangen")),
            Map.entry("Richter",new Lesson("Urteil und heiligen Hieb treffen","Urteil","Heiliger Hieb")),
            Map.entry("Lichtbringer",new Lesson("Partner vor dem nächsten Treffer heilen","Heilen")));

    /** One drill, using only training props. */
    static final class Trial {
        /** Target path. */
        final String path;
        /** Stale step protection. */
        final UUID id=UUID.randomUUID();
        /** Earliest next advance. */
        long next;
        /** Local attempt deadline. */
        final long until;
        /** Effective steps. */
        int turns;
        /** Only a deliberate wait starts the practice cast. */
        boolean casting;
        /** Completed seconds of active protection after binding both attackers. */
        int protectedSeconds;
        /** Local partner life. */
        int partner=60;
        /** Cumulative objective amount. */
        int score;
        /** Training target health. */
        int enemy=20;
        /** Successful preparation and weapon hits. */
        final Set<String> flags=new HashSet<>();

        /** @param path authorized curriculum
         * @param now real start */
        Trial(String path,long now) { this.path=path; next=now+1000; until=now+180000; }

        /** @param action one published move
         * @param now current instant
         * @return all requirements met in this attempt */
        boolean step(String action,long now) {
            if (!LESSONS.get(path).actions.contains(action) || now<next || now>=until || partner<=0)
                throw new IllegalArgumentException("Übungsschritt");
            next=now+1000;
            turns++;
            return switch (path) {
                case "Verteidiger" -> {
                    if (action.equals("Binden")) score=Math.min(2,score+1);
                    partner-=8*(2-score);
                    if (score==2 && action.equals("Schützen")) protectedSeconds++;
                    yield partner>0 && protectedSeconds>=10;
                }
                case "Waffenmeister","Richter" -> { flags.add(action); yield flags.containsAll(LESSONS.get(path).actions); }
                case "Berserker" -> {
                    enemy-=10;
                    if (enemy<=0) { enemy=20; score++; }
                    yield score==3;
                }
                case "Feuermagier","Schattenpriester" -> {
                    if (action.equals("Halten") && flags.contains("gesetzt")) score++;
                    else if (!action.equals("Halten")) { flags.add("gesetzt"); score=0; }
                    yield score>=(path.equals("Feuermagier")?3:4);
                }
                case "Frostmagier" -> ++score>=5;
                case "Arkanist" -> {
                    boolean interrupted=casting && action.equals("Unterbrechen");
                    casting=action.equals("Abwarten");
                    yield interrupted;
                }
                case "Heiler","Lichtbringer" -> {
                    int healed=Math.min(20,100-partner);
                    partner+=healed;
                    score+=healed;
                    if (path.equals("Lichtbringer")) partner-=65;
                    yield path.equals("Heiler")?score>=40:partner>0 && healed>0;
                }
                case "Bewahrer","Beschützer" -> {
                    score+=10;
                    yield score>=(path.equals("Bewahrer")?20:30);
                }
                case "Assassine","Duellant","Waldläufer" -> {
                    var order=LESSONS.get(path).actions;
                    score=order.get(score).equals(action)?score+1:0;
                    yield score==order.size();
                }
                default -> throw new IllegalArgumentException("Ausbildung fehlt");
            };
        }
    }

    /** Session-owned trials. */
    final Map<UUID,Trial> trials=new HashMap<>();
    /** Shared inventory and training store. */
    private final Accounts accounts;
    /** @param hero visitor
     * @param vocation fixed class
     * @param request accepted practice move
     * @param now UTC milliseconds
     * @return progress and eligible local moves */
    Struct respond(UUID hero,String vocation,Struct request,long now) {
        var path=text(request,"path");
        var mode=text(request,"action");
        if (!Vocation.require(vocation).paths().contains(path)) throw new IllegalArgumentException("Ausbildung");
        try {
            return accounts.talks.db.transaction(c->{
                var growth=Progress.read(c,hero);
                if (growth.level()<10 || !growth.job().name().equals(Vocation.require(vocation).family()))
                    throw new IllegalArgumentException("Stufe 10 erforderlich");
                var learned=Classes.path(c,hero);
                if (mode.equals("gearSave") || mode.equals("gearApply")) {
                    if (!learned.learned().contains(path)) throw new IllegalArgumentException("Prüfung fehlt");
                    var old=ItemLedger.load(c);
                    if (mode.equals("gearSave")) {
                        var worn=old.stock().pieces().values().stream().filter(p->hero.toString().equals(p.owner()) && p.equipped())
                                .map(p->new Gear.Selection(p.id(),p.place()==null?"":p.place())).toList();
                        Equipment.save(c,hero,path,new Equipment.Preset(worn),old.stock());
                    } else {
                        var preset=Equipment.load(c,hero,path);
                        var limits=accounts.possessions.limits(old.stock(),hero.toString());
                        var next=Gear.equip(old.stock(),hero.toString(),preset.choices(),limits,Map.of(),false);
                        ItemActions.apply(c,old,next,new Party.Order(hero,"outfit-"+UUID.fromString(text(request,"key")),
                                "manage",path,-1),now,"Satz angelegt",accounts.possessions.events,limits);
                    }
                    return data("message",mode.equals("gearSave")?"Satz gespeichert":"Satz angelegt");
                }
                if (learned.learned().contains(path)) return data("message","Bereits erlernt");
                var attempt=trials.get(hero);
                if (mode.equals("trial")) {
                    attempt=new Trial(path,now);
                    trials.put(hero,attempt);
                } else {
                    if (!mode.equals("exercise") || attempt==null || !attempt.path.equals(path)
                            || !attempt.id.toString().equals(text(request,"key")) || attempt.turns!=index(request,"turn"))
                        throw new IllegalArgumentException("Übung veraltet");
                    if (attempt.step(text(request,"move"),now)) {
                        var paths=new HashSet<>(learned.learned());
                        paths.add(path);
                        Classes.path(c,hero,new Classes.Path(learned.current(),paths));
                        trials.remove(hero);
                        return data("message",path+" erlernt");
                    }
                    if (attempt.partner<=0) {
                        trials.remove(hero);
                        return data("message","Partner gefallen. Neu beginnen.");
                    }
                }
                var lesson=LESSONS.get(path);
                return data("message",lesson.title()+" · Schritt "+attempt.turns+" · Wert "+attempt.score+
                        " · Partner "+attempt.partner+(attempt.casting?" · Zauber läuft":""),
                        "key",attempt.id.toString(),"turn",attempt.turns,
                        "moves",lesson.actions.stream().map(m->data("title",m)).toList());
            });
        } catch (SQLException failure) {
            trials.remove(hero);
            throw new IllegalStateException("Übung nicht gespeichert",failure);
        } finally { if (mode.equals("gearApply")) accounts.possessions.invalidate(); }
    }
}
