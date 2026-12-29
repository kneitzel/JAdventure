package org.jadv.server.quest;

import com.google.protobuf.Struct;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.port.Transactions;
import org.jadv.server.reward.Rewards;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.text;

/** Terminal changes to an authored personal quest, with exact and replayable outcomes. */
public final class QuestConclusion {
    /** Time to confirm the same run after previewing the consequences. */
    private static final long PREVIEW_MILLIS=30_000;
    /** Original outcome text, stored together with the closed run's revision. */
    private static final String ABANDONED="Auftrag aufgegeben. Die Queststücke und offenen Funde wurden entfernt.";

    /** Transactional operations only. */
    private QuestConclusion() {}

    /** @param run the exact open attempt @param ticket opaque approval key @param until expiry time */
    public record Preview(UUID run,UUID ticket,long until) {}

    /** @param preview the still pending confirmation, if present @param body approved personal response */
    public record Reply(Preview preview,Struct body) {}

    /** @param run completed quest @param growth committed class state */
    record Completion(Quests.Run run,Progress.State growth) {}

    /** @param revision closed attempt revision @param message original durable text */
    private record Abandonment(long revision,String message) {
        /** @param run archived attempt @param ticket original confirmation @return immutable personal abandonment response */
        Struct answer(UUID run,UUID ticket) {
            return data("state","done","key",ticket.toString(),"run",run.toString(),"runRevision",Long.toString(revision),
                    "status","ABANDONED","message",message);
        }
    }

    /** @param db game database @param hero authenticated actor @param prior current pending journal action
     * @param input private preview, confirmation or original receipt @param now transaction time
     * @return bound preview or original durable outcome */
    public static Reply abandon(Transactions db,UUID hero,Preview prior,Struct input,long now) {
        String mode=text(input,"mode");
        UUID run=UUID.fromString(text(input,"run"));
        UUID key=mode.equals("preview")?UUID.randomUUID():UUID.fromString(text(input,"key"));
        try {
            return db.transaction(c->switch(mode) {
                case "preview" -> {
                    var original=authored(Quests.open(c,hero,run));
                    var preview=new Preview(run,key,now+PREVIEW_MILLIS);
                    yield new Reply(preview,data("state","preview","key",key.toString(),"run",run.toString(),
                            "runRevision",Long.toString(original.revision()),"status",original.status().name(),
                            "message","Auftrag aufgeben? Die Queststücke und offenen Funde dieses Durchlaufs gehen verloren.",
                            "validFor",PREVIEW_MILLIS));
                }
                case "confirm" -> {
                    ItemActions.lock(c,hero);
                    var existing=receipt(c,hero,run,key);
                    if (existing!=null) yield new Reply(clear(prior,key),existing.answer(run,key));
                    if (prior==null || !prior.ticket.equals(key) || !prior.run.equals(run) || now>=prior.until)
                        throw new IllegalArgumentException("Vorschau abgelaufen.");
                    var original=authored(Quests.lockOpen(c,hero,run));
                    QuestLoot.clear(c,original);
                    var ended=Quests.save(c,original.end(Quests.Status.ABANDONED));
                    try (var insert=c.prepareStatement("INSERT INTO game_world.quest_abandon VALUES(?,?,?,?,?)")) {
                        insert.setObject(1,hero);
                        insert.setObject(2,key);
                        insert.setObject(3,run);
                        insert.setLong(4,ended.revision());
                        insert.setString(5,ABANDONED);
                        insert.executeUpdate();
                    }
                    yield new Reply(null,new Abandonment(ended.revision(),ABANDONED).answer(run,key));
                }
                case "receipt" -> {
                    var existing=receipt(c,hero,run,key);
                    yield existing==null?new Reply(prior,data("state","absent","key",key.toString(),"run",run.toString(),
                            "message","Keine Abbruchbestätigung.")):new Reply(clear(prior,key),existing.answer(run,key));
                }
                default -> throw new IllegalArgumentException("Ungültiger Auftragsabschluss.");
            });
        } catch (SQLException failure) { throw new IllegalStateException("Auftragsabbruch nicht bestätigt.",failure); }
    }

    /** @param c interaction transaction holding ledger and character @param hero authenticated visitor
     * @param offered original run revision bound to the local delivery preview @return durable completion and class state
     * @throws SQLException on conflicting holdings or storage failure */
    static Completion deliver(Connection c,UUID hero,Quests.Run offered) throws SQLException {
        var run=authored(Quests.lockOpen(c,hero,offered.id()));
        if (run.revision()!=offered.revision() || run.status()!=Quests.Status.READY || !run.achieved())
            throw new IllegalArgumentException("Durchlauf geändert.");
        var quest=run.definition().authored();
        QuestLoot.consume(c,run);
        if (!quest.items().isEmpty()) {
            long edition=CatalogStore.current(c);
            for (var reward:quest.items()) for (var item:reward.pieces(hero,edition))
                Rewards.reserve(c,hero,new Rewards.Claim(item,0));
        }
        var complete=Quests.save(c,run.end(Quests.Status.DONE));
        var growth=Progress.award(c,hero,run.id(),new Progress.Grant(quest.xp(),Progress.DEFAULT,"",0)).state();
        Rewards.money(c,hero,quest.copper());
        return new Completion(complete,growth);
    }

    /** @param run open character attempt, if present @return verified authored run */
    private static Quests.Run authored(Quests.Run run) {
        if (run==null || run.definition().authored()==null) throw new IllegalArgumentException("Durchlauf geändert.");
        return run;
    }

    /** @param c read transaction @param hero current character @param run original attempt @param key original ticket
     * @return original outcome or null when absent @throws SQLException on unavailable storage */
    private static Abandonment receipt(Connection c,UUID hero,UUID run,UUID key) throws SQLException {
        try (var query=c.prepareStatement("SELECT revision,message FROM game_world.quest_abandon WHERE hero_id=? AND run_id=? AND ticket=?")) {
            query.setObject(1,hero);
            query.setObject(2,run);
            query.setObject(3,key);
            try (var row=query.executeQuery()) { return row.next()?new Abandonment(row.getLong(1),row.getString(2)):null; }
        }
    }

    /** @param prior session's next action @param key resolved original ticket @return pending unrelated approval */
    private static Preview clear(Preview prior,UUID key) { return prior!=null && prior.ticket.equals(key)?null:prior; }
}
