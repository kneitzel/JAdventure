package org.jadv.server;

import com.google.protobuf.Struct;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import static org.jadv.protocol.Wizard.*;

/** Only current public objective text and personal proof leave the server. */
final class QuestBook {
    /** Stateless projection. */
    private QuestBook() {}

    /** @param c read transaction
     * @param hero authenticated character
     * @param now authoritative instant
     * @return personal chapters without graph, world coordinates, witness names or group metadata
     * @throws SQLException on read failure */
    static Struct read(Connection c,UUID hero,long now) throws SQLException {
        var chapters=new ArrayList<Struct>();
        var actions=new ArrayList<Struct>();
        var factions=new StringBuilder("Rufgrenzen · −500 / −100 / +100 / +500");
        var state=Factions.read(c,hero);
        for (String id:new java.util.TreeSet<>(state.entries().keySet())) {
            var s=state.get(id);
            factions.append("\n").append(id).append(" · Ruf ").append(s.points()).append(" · ")
                    .append(s.rank()==null?"ohne Rang":s.rank()).append(" · Stufe ").append(state.resolve(id,0).ordinal()-3);
        }
        var active=Justice.active(c,hero,now);
        int grade=state.resolve("dorf",0).ordinal()-3;
        factions.append("\nDorfschmied · ").append(!active.isEmpty() || grade<0?"gesperrt":
                grade>=3?"Handel, besondere Waren und 5 % Rabatt":grade>=Integer.parseInt(Releases.get(c,-1).scenario().values().get("faction.dorf"))?"Handel und besondere Waren":"Handel");
        for (var entry:active) {
            factions.append("\nFahndung bis ").append(Instant.ofEpochMilli(entry.until()))
                    .append(" · Beim Bauern für 50 Kupfer oder einen seither erledigten Tagesauftrag beenden. Rufverlust bleibt.");
            actions.add(data("id",entry.id().toString(),"label",Instant.ofEpochMilli(entry.until()).toString()));
        }
        String next=Adventure.offer(c,hero);
        boolean daily=true;
        for (var run:Quests.history(c,hero)) {
            var def=run.definition();
            if (!java.util.Set.of(Delivery.DAILY,Conversations.FARM,Adventure.WATCH,Adventure.HOME).contains(def.id())) continue;
            boolean expired=run.status()==Quests.Status.ACTIVE && run.deadline()!=0 && now>=run.deadline();
            boolean current=!expired && run.status()==Quests.Status.ACTIVE;
            boolean ready=run.status()==Quests.Status.READY;
            if (def.id().equals(Delivery.DAILY) && (current || ready || run.status()==Quests.Status.DONE
                    && run.deadline()==Delivery.midnight(now))) daily=false;
            String status=expired?"Abgelaufen":switch (run.status()) {
                case READY -> "Lohn wählen";
                case ACTIVE -> "Aktiv";
                case ABANDONED -> "Aufgegeben";
                case DONE -> "Erledigt";
                case FAILED -> "Gescheitert";
            };
            String hint=switch (run.phase()) {
                case "smith" -> "Brief des Bauern aus der persönlichen Abholung zum Schmied bringen.";
                case "mill" -> "Am Mühlenweg beim Bauern Hilfe holen.";
                case "forge" -> "Beim Schmied westlich vom Start den Grundkurs und die Anleitung nutzen. Zwei Erz und ein Holz sammeln. Weißes oder grünes Kurzschwert selbst herstellen.";
                case "dragon" -> "Nördlich des Dorfes gemeinsam kämpfen. Danach beim Bauern zurückmelden.";
                case "return" -> "Den Bauern südöstlich vom Start aufsuchen.";
                case "acorns" -> "Nur frische Eicheln vom Bauern dieses Durchlaufs · "+run.count("DELIVER:acorn")+"/3";
                default -> "Beim Bauern Gespräch öffnen.";
            };
            String label=def.title()+" · "+status+"\n"+run.current().title()+"\n"+hint
                    +(run.deadline()==0?"":"\nLieferfrist "+Instant.ofEpochMilli(run.deadline()))
                    +(ready?"\n"+def.copper()+" Kupfer oder ein Heiltrank":"");
            chapters.add(data("run",run.id().toString(),"story",def.id(),"label",label,
                    "phase",ready?"reward":current?run.phase():"closed","coins",def.copper()));
        }
        if (next.isEmpty()) return data("chapters",chapters,"daily",daily?"yes":"no","factions",factions.toString(),"warrants",actions);
        return data("chapters",chapters,"next",next,"title",Adventure.story(next).title(),"daily",daily?"yes":"no","factions",factions.toString(),"warrants",actions);
    }
}
