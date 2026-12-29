package org.jadv.server.quest;

import com.google.protobuf.Struct;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.Releases;
import org.jadv.server.content.projection.AuthoredDialogue;
import org.jadv.server.social.Factions;
import org.jadv.server.social.Justice;

import static org.jadv.protocol.extension.Wizard.*;

/** Only current public objective text and personal proof leave the server. */
public final class QuestBook {
    /** Stateless projection. */
    private QuestBook() {}

    /** Maximum active chapters, pins and closed entries per page. */
    static final int PAGE=20;

    /** @param run personal chapter @param pinned persistent setting, false for historical entries */
    private record Entry(Quests.Run run,boolean pinned) {}

    /** @param detailed full journal text @param compact pin summary of the same snapshot */
    private record Labels(String detailed,String compact) {}

    /** @param c journal transaction @param hero authenticated actor @param id exact personal run
     * @param pinned explicit desired setting @param now transaction time
     * @throws SQLException on write failure @throws IllegalArgumentException without an eligible run or pin space */
    public static void pin(Connection c,UUID hero,UUID id,boolean pinned,long now) throws SQLException {
        Quests.lockOwner(c,hero);
        var run=Quests.lockOpen(c,hero,id);
        if (run==null || run.status()==Quests.Status.ACTIVE && run.deadline()!=0 && run.deadline()<=now)
            throw new IllegalArgumentException("Durchlauf nicht anheftbar.");
        if (pinned) try (var count=c.prepareStatement("""
                SELECT COUNT(*) FROM game_world.quest WHERE hero_id=? AND id<>? AND pinned
                AND (status='READY' OR (status='ACTIVE' AND (deadline=0 OR deadline>?)))
                """)) {
            count.setObject(1,hero);
            count.setObject(2,id);
            count.setLong(3,now);
            try (var row=count.executeQuery()) {
                row.next();
                if (row.getInt(1)>=PAGE) throw new IllegalArgumentException("Höchstens "+PAGE+" Aufgaben können angeheftet werden.");
            }
        }
        try (var set=c.prepareStatement("UPDATE game_world.quest SET pinned=? WHERE id=? AND hero_id=? AND pinned<>?")) {
            set.setBoolean(1,pinned);
            set.setObject(2,id);
            set.setObject(3,hero);
            set.setBoolean(4,pinned);
            set.executeUpdate();
        }
    }

    /** @param c current view transaction @param run personal quest @param status visible lifecycle
     * @param current whether the attempt is open @param ready whether all objectives are fulfilled
     * @param questItems caller's private quest-area entries @param published checked names for legacy run editions, if available
     * @return both personal views without coordinates or another figure's state
     * @throws SQLException on unavailable personal holdings */
    private static Labels authoredLabels(Connection c,Quests.Run run,String status,boolean current,boolean ready,
                                         List<Struct> questItems,AuthoredDialogue.Projection published) throws SQLException {
        var authored=run.definition().authored();
        var label=new StringBuilder(authored.title()).append(" · ").append(status);
        var compact=new StringBuilder(authored.title());
        String givers=givers(authored,published);
        if (!givers.isBlank()) label.append('\n').append("Auftraggeber: ").append(givers);
        String description=authored.descriptionOrOffer();
        if (!description.isBlank()) label.append('\n').append(description);
        for (var goal:authored.objectives()) {
            boolean held=(current || ready) && goal.kind()==AuthoredDialogue.ObjectiveKind.EXCLUSIVE;
            int progress=held?QuestLoot.units(c,run.id(),goal.key()):run.count(goal.evidence());
            String line=goal.label()+" · "+progress+"/"+goal.required();
            label.append('\n').append(line);
            compact.append('\n').append(line);
            if (!held) continue;
            long pending=current?QuestLoot.pending(c,run.id(),goal.key()):0;
            if (pending>0) label.append(" · ").append(pending).append(" offen");
            if (progress>0) questItems.add(data("run",run.id().toString(),"objective",goal.key(),"name",goal.itemName(),
                    "units",progress,"required",goal.required()));
        }
        if (ready) {
            label.append("\nBei einem Koch zurückmelden.");
            compact.append("\nBei einem Koch zurückmelden.");
        }
        label.append('\n').append(authored.xp()).append(" EP · ").append(authored.copper()).append(" Kupfer");
        for (var reward:authored.items()) if (reward.name()!=null)
            label.append(" · ").append(reward.count()).append(" × ").append(reward.name());
        return new Labels(label.toString(),compact.toString());
    }

    /** @param quest verifiably bound quest @param published authorized fallback names for older runs, if available
     * @return only the names of the originally associated quest givers */
    private static String givers(AuthoredDialogue.Quest quest,AuthoredDialogue.Projection published) {
        var known=new java.util.TreeSet<String>();
        quest.dialogues().forEach((site,text)->{
            var giver=text.giver();
            if (giver==null && published!=null) giver=published.giver(site,text);
            if (giver!=null) known.add(giver.label());
        });
        return known.isEmpty() && !quest.dialogues().isEmpty()?"Koch":String.join(" · ",known);
    }

    /** @param c read transaction
     * @param hero authenticated character
     * @param now authoritative instant
     * @param page zero-based history page, independent of active tasks
     * @return personal chapters without graph, world coordinates, witness names or group metadata
     * @throws SQLException on read failure */
    static Struct read(Connection c,UUID hero,long now,int page) throws SQLException { return read(c,hero,now,page,null); }

    /** @param c read transaction @param hero authenticated character @param now authoritative instant
     * @param page zero-based history page @param published currently released dialogue names for an older run, if present
     * @return private journal and pin projection @throws SQLException on read failure */
    public static Struct read(Connection c,UUID hero,long now,int page,AuthoredDialogue.Projection published) throws SQLException {
        if (page<0) throw new IllegalArgumentException("Ungültige Seite");
        var chapters=new ArrayList<Struct>();
        var questItems=new ArrayList<Struct>();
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
        var entries=new ArrayList<Entry>();
        try (var query=c.prepareStatement("""
                SELECT content,pinned FROM game_world.quest WHERE hero_id=?
                AND (status='READY' OR (status='ACTIVE' AND (deadline=0 OR deadline>?)))
                ORDER BY pinned DESC,story,id FETCH FIRST ? ROWS ONLY
                """)) {
            query.setObject(1,hero);
            query.setLong(2,now);
            query.setInt(3,PAGE);
            try (var rows=query.executeQuery()) {
                while (rows.next()) entries.add(new Entry(CatalogStore.decode(rows.getString(1),Quests.Run.class),rows.getBoolean(2)));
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
                    entries.add(new Entry(CatalogStore.decode(rows.getString(1),Quests.Run.class),false));
                    count++;
                }
                more=count==PAGE && rows.next();
            }
        }
        for (var entry:entries) {
            var run=entry.run();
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
            String pinLabel=def.title()+"\n"+(hint.isEmpty()?run.current().title():hint);
            if (def.authored()!=null) {
                var labels=authoredLabels(c,run,status,current,ready,questItems,published);
                label=labels.detailed();
                pinLabel=labels.compact();
            }
            String phase=ready ? village?"reward":QuestSites.FLOWER_WALK.equals(def.id())?"flower-ready":"ready"
                    : current?run.phase():"closed";
            var chapter=data("run",run.id().toString(),"story",def.id(),"label",label,
                    "phase",phase,"coins",def.copper(),"revision",Long.toString(run.revision()));
            if (current || ready) {
                var open=chapter.toBuilder().putAllFields(data("pinned",entry.pinned(),"pinLabel",pinLabel).getFieldsMap());
                if (def.authored()!=null) open.putAllFields(data("abandon",true).getFieldsMap());
                chapter=open.build();
            }
            chapters.add(chapter);
        }
        var reply=data("chapters",chapters,"page",page,"more",more,"daily",daily?"yes":"no","factions",factions.toString(),"warrants",actions).toBuilder();
        if (!next.isEmpty()) reply.putAllFields(data("next",next,"title",Adventure.story(next).title()).getFieldsMap());
        if (!questItems.isEmpty()) reply.putAllFields(data("questItems",questItems).getFieldsMap());
        return reply.build();
    }
}
