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

    /** Maximum number of closed chapters per screen. */
    static final int PAGE=20;

    /** @param c read transaction
     * @param hero authenticated character
     * @param now authoritative instant
     * @param page zero-based history page, independent of active tasks
     * @return personal chapters without graph, world coordinates, witness names or group metadata
     * @throws SQLException on read failure */
    static Struct read(Connection c,UUID hero,long now,int page) throws SQLException {
        if (page<0) throw new IllegalArgumentException("Ungültige Seite");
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
        boolean daily=!Quests.completed(c,hero,Delivery.DAILY,Delivery.midnight(now));
        var entries=new ArrayList<Quests.Run>();
        try (var query=c.prepareStatement("""
                SELECT content FROM game_world.quest WHERE hero_id=?
                AND (status='READY' OR (status='ACTIVE' AND (deadline=0 OR deadline>?)))
                ORDER BY story FETCH FIRST ? ROWS ONLY
                """)) {
            query.setObject(1,hero);
            query.setLong(2,now);
            query.setInt(3,PAGE);
            try (var rows=query.executeQuery()) {
                while (rows.next()) entries.add(CatalogStore.decode(rows.getString(1),Quests.Run.class));
            }
        }
        boolean more;
        try (var query=c.prepareStatement("""
                SELECT content FROM game_world.quest WHERE hero_id=?
                AND (status NOT IN ('ACTIVE','READY') OR (status='ACTIVE' AND deadline<>0 AND deadline<=?))
                ORDER BY deadline DESC,id
                OFFSET ? ROWS FETCH NEXT ? ROWS ONLY
                """)) {
            query.setObject(1,hero);
            query.setLong(2,now);
            query.setLong(3,(long)page*PAGE);
            query.setInt(4,PAGE+1);
            try (var rows=query.executeQuery()) {
                int count=0;
                while (count<PAGE && rows.next()) {
                    entries.add(CatalogStore.decode(rows.getString(1),Quests.Run.class));
                    count++;
                }
                more=count==PAGE && rows.next();
            }
        }
        for (var run:entries) {
            var def=run.definition();
            boolean expired=run.status()==Quests.Status.ACTIVE && run.deadline()!=0 && now>=run.deadline();
            boolean current=!expired && run.status()==Quests.Status.ACTIVE;
            boolean ready=run.status()==Quests.Status.READY;
            if (def.id().equals(Delivery.DAILY) && (current || ready)) daily=false;
            boolean village=java.util.Set.of(Conversations.FARM,Delivery.DAILY,Adventure.WATCH,Adventure.HOME).contains(def.id());
            String status=expired?"Abgelaufen":switch (run.status()) {
                case READY -> village?"Lohn wählen":"Abschluss möglich";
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
                default -> run.current().tasks().entrySet().stream().filter(task->task.getKey().startsWith("GATHER:"))
                        .sorted(java.util.Map.Entry.comparingByKey())
                        .map(task->task.getKey().substring("GATHER:".length())+" · "+run.count(task.getKey())+"/"+task.getValue())
                        .collect(java.util.stream.Collectors.joining("\n"));
            };
            if (hint.isEmpty() && village)
                hint="Beim Bauern Gespräch öffnen.";
            String label=def.title()+" · "+status+"\n"+run.current().title()+(hint.isEmpty()?"":"\n"+hint)
                    +(run.deadline()==0?"":"\nLieferfrist "+Instant.ofEpochMilli(run.deadline()))
                    +(ready && village?"\n"+def.copper()+" Kupfer oder ein Heiltrank":"");
            String phase=ready ? village?"reward":QuestSites.FLOWER_WALK.equals(def.id())?"flower-ready":"ready"
                    : current?run.phase():"closed";
            chapters.add(data("run",run.id().toString(),"story",def.id(),"label",label,
                    "phase",phase,"coins",def.copper(),
                    "revision",Long.toString(run.revision())));
        }
        if (next.isEmpty()) return data("chapters",chapters,"page",page,"more",more,"daily",daily?"yes":"no","factions",factions.toString(),"warrants",actions);
        return data("chapters",chapters,"page",page,"more",more,"next",next,"title",Adventure.story(next).title(),"daily",daily?"yes":"no","factions",factions.toString(),"warrants",actions);
    }
}
