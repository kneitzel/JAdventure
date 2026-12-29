package org.jadv.server.quest;

import com.google.protobuf.Struct;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.projection.AuthoredDialogue;
import org.jadv.server.content.release.WorldReleases;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.port.Transactions;
import org.jadv.server.simulation.InstanceDirectory;

import static org.jadv.protocol.extension.Wizard.*;

/** Personal dialogue offers, confirmations and indications at authored cooks. */
public final class CookDialogue {
    /** Offer lifetime and fallback refresh for a private visual hint. */
    private static final long MENU_MILLIS=30_000, HINT_MILLIS=500;
    /** Requests are coordinated by the owning session and the database. */
    private CookDialogue() {}

    /** Personal indication independent of the menu's transport phase. */
    public enum Status {
        /** Available for this character. */ OFFER,
        /** In progress. */ ACTIVE,
        /** All current goals reached. */ READY,
        /** Completed once. */ DONE
    }

    /** @param stay owning local visit @param site exact live authorized placement
     * @param incarnation exact recognized body */
    public record Contact(InstanceDirectory.Stay stay,AuthoredDialogue.Site site,UUID incarnation) {}

    /** @param contact revalidated cook @param ticket personal expiring opaque key @param until expiration
     * @param stage pinned displayed quest and dialogue @param selected previewed choice or empty */
    public record Menu(Contact contact,UUID ticket,long until,Stage stage,String selected) {}

    /** @param menu next dialogue state or null @param body filtered response @param growth committed class state after delivery */
    public record Reply(Menu menu,Struct body,Progress.State growth) {
        /** @param menu next dialogue state or null @param body filtered response without a new delivery */
        Reply(Menu menu,Struct body) { this(menu,body,null); }
    }

    /** @param definition frozen story @param texts current location's pinned wording
     * @param status personal progress @param run current or completed run, or null before acceptance */
    public record Stage(Quests.Definition definition,AuthoredDialogue.Texts texts,Status status,Quests.Run run) {
        /** @return current stage's visible line */
        String message() {
            return switch(status) {
                case OFFER -> texts.line("offer");
                case ACTIVE -> texts.line("active");
                case READY -> texts.line("ready")+" "+texts.line("deliver");
                case DONE -> texts.line("done");
            };
        }
        /** @param ticket response identity @param message exact line @return immutable personal reply */
        Answer answer(UUID ticket,String message) {
            return new Answer(ticket,message,texts.line("greeting"),status,definition.id(),definition.authored().revision(),
                    texts.revision(),run==null?null:run.id(),run==null?0:run.revision());
        }
    }

    /** @param key confirmed choice ticket @param message original response @param greeting original local greeting
     * @param status original personal state @param quest stable authored UUID @param questRevision authored revision
     * @param dialogueRevision exact version of the local speech @param run accepted attempt, if present
     * @param runRevision confirmed revision, or zero without a run */
    record Answer(UUID key,String message,String greeting,Status status,String quest,long questRevision,long dialogueRevision,
                  UUID run,long runRevision) {
        /** @param state transport phase @return exact private visible fields */
        Struct body(String state) {
            return data("state",state,"key",key.toString(),"message",message,"greeting",greeting,"status",status.name(),
                    "quest",quest,"questRevision",Long.toString(questRevision),"dialogueRevision",Long.toString(dialogueRevision),
                    "run",run==null?"":run.toString(),"runRevision",run==null?"":Long.toString(runRevision));
        }
    }

    /** @param projection released dialogue object owning the scope @param level current zone
     * @param refresh exclusive freshness boundary @param states personal marker states by stable placement */
    public record Hints(AuthoredDialogue.Projection projection,String level,long refresh,Map<String,Status> states) {
        /** Freeze this observer's filtered states. */
        public Hints { states=Map.copyOf(states); }
    }

    /** @param db world database @param hero verified dialogue owner @param prior in-flight original menu
     * @param contact current exact interaction permission, absent for receipts
     * @param offered currently published stop for opening only @param input private request @param now wall time
     * @return unchanged receipt or verified result */
    public static Reply respond(Transactions db,UUID hero,Menu prior,Contact contact,AuthoredDialogue.Stop offered,Struct input,long now) {
        String mode=text(input,"mode");
        UUID key=mode.equals("menu")?UUID.randomUUID():UUID.fromString(text(input,"key"));
        try {
            return db.transaction(c->{
                if (mode.equals("confirm")) {
                    if (prior!=null && prior.ticket.equals(key) && prior.selected.equals("deliver")) ItemActions.lock(c,hero);
                    else Quests.lockOwner(c,hero);
                }
                if (mode.equals("receipt") || mode.equals("confirm")) {
                    var existing=receipt(c,hero,key);
                    if (existing!=null) {
                        var growth=existing.status()==Status.DONE?Progress.read(c,hero):null;
                        return new Reply(prior==null || prior.ticket.equals(key)?null:prior,existing.body("done"),growth);
                    }
                    if (mode.equals("receipt")) return new Reply(prior,data("state","absent","key",key.toString(),
                            "message","Keine Gesprächsbestätigung."));
                }
                if (contact==null) throw new IllegalArgumentException("Koch nicht erreichbar.");
                if (mode.equals("menu")) {
                    if (offered==null || !contact.site.equals(offered.site())) throw new IllegalArgumentException("Kochdialog nicht verfügbar.");
                    var stage=stage(c,hero,offered);
                    var menu=new Menu(contact,key,now+MENU_MILLIS,stage,"");
                    var choices=switch(stage.status) {
                        case OFFER -> List.of(data("id","accept","label","Annehmen"),data("id","decline","label","Ablehnen"));
                        case READY -> List.of(data("id","deliver","label","Abgeben"));
                        case ACTIVE,DONE -> List.<Struct>of();
                    };
                    return new Reply(menu,stage.answer(key,stage.message()).body("menu").toBuilder()
                            .putAllFields(data("validFor",MENU_MILLIS,"rows",choices).getFieldsMap()).build());
                }
                if (prior==null || !prior.ticket.equals(key) || !prior.contact.equals(contact) || now>=prior.until)
                    throw new IllegalArgumentException("Gespräch abgelaufen.");
                var stage=prior.stage;
                if (stage.status==Status.OFFER && !available(c,hero,stage.definition))
                    throw new IllegalArgumentException("Gespräch abgelaufen.");
                if (stage.status==Status.READY) {
                    var current=Quests.open(c,hero,stage.run.id());
                    if (current==null || current.status()!=Quests.Status.READY || current.revision()!=stage.run.revision())
                        throw new IllegalArgumentException("Durchlauf geändert.");
                }
                if (mode.equals("preview")) {
                    String id=text(input,"id");
                    String line=choice(stage.status,id);
                    UUID ticket=UUID.randomUUID();
                    var menu=new Menu(contact,ticket,prior.until,stage,id);
                    return new Reply(menu,stage.answer(ticket,stage.texts.line(line)).body("preview").toBuilder()
                            .putAllFields(data("validFor",prior.until-now,"id",id,"replaces",key.toString()).getFieldsMap()).build());
                }
                if (!mode.equals("confirm") || prior.selected.isEmpty()) throw new IllegalArgumentException("Bestätigung fehlt.");
                String line=choice(stage.status,prior.selected);
                if (prior.selected.equals("deliver")) {
                    var delivery=QuestConclusion.deliver(c,hero,stage.run);
                    var completed=new Stage(stage.definition,stage.texts,Status.DONE,delivery.run());
                    var quest=stage.definition.authored();
                    String message=stage.texts.line("done")+" · "+quest.xp()+" EP · "+quest.copper()+" Kupfer";
                    var answer=completed.answer(key,message);
                    persist(c,hero,answer);
                    return new Reply(null,answer.body("done"),delivery.growth());
                }
                var run=prior.selected.equals("accept")?Quests.acceptOffered(c,hero,stage.definition,key):null;
                var result=new Stage(stage.definition,stage.texts,run==null?Status.OFFER:Status.valueOf(run.status().name()),run);
                var answer=result.answer(key,stage.texts.line(line));
                persist(c,hero,answer);
                return new Reply(null,answer.body("done"));
            });
        } catch (SQLException failure) { throw new IllegalStateException("Kochgespräch nicht bestätigt.",failure); }
    }

    /** @param status stage captured in the current menu @param id selected row
     * @return pinned text key for an action admitted by that stage */
    private static String choice(Status status,String id) {
        if (status==Status.READY && id.equals("deliver")) return "deliver";
        if (status==Status.OFFER && id.equals("accept")) return "accepted";
        if (status==Status.OFFER && id.equals("decline")) return "declined";
        throw new IllegalArgumentException("Antwort fehlt.");
    }

    /** @param c action transaction @param hero exact actor @param answer immutable contact response
     * @throws SQLException on write failure */
    private static void persist(Connection c,UUID hero,Answer answer) throws SQLException {
        try (var insert=c.prepareStatement("INSERT INTO game_world.cook_answer VALUES(?,?,?)")) {
            insert.setObject(1,hero);
            insert.setObject(2,answer.key());
            insert.setString(3,CatalogStore.encode(answer));
            insert.executeUpdate();
        }
    }

    /** @param c current transaction @param hero authenticated actor @param ticket original response identity
     * @return confirmed original answer, if any @throws SQLException on storage failure */
    private static Answer receipt(Connection c,UUID hero,UUID ticket) throws SQLException {
        try (var sql=c.prepareStatement("SELECT content FROM game_world.cook_answer WHERE hero_id=? AND ticket=?")) {
            sql.setObject(1,hero);
            sql.setObject(2,ticket);
            try (var row=sql.executeQuery()) { return row.next()?CatalogStore.decode(row.getString(1),Answer.class):null; }
        }
    }

    /** @param c current transaction @param hero authenticated proprietor @param offered pinned offer
     * @return whether the figure can still commit an acceptance choice @throws SQLException on storage failure */
    private static boolean available(Connection c,UUID hero,Quests.Definition offered) throws SQLException {
        return Quests.open(c,hero,offered.id())==null && (offered.repeat() || !Quests.completed(c,hero,offered.id()));
    }

    /** @param c current transaction @param hero personal observer @param offered currently active local stop
     * @return exact active or offered personal stage @throws SQLException on storage failure */
    private static Stage stage(Connection c,UUID hero,AuthoredDialogue.Stop offered) throws SQLException {
        String story=offered.quest().id().toString();
        var run=Quests.open(c,hero,story);
        if (run==null && offered.quest().once()) run=Quests.completedRun(c,hero,story);
        if (run==null) return new Stage(publish(c,offered.quest()),offered.text(),Status.OFFER,null);
        var definition=run.definition();
        var authored=definition.authored();
        var local=authored==null?null:authored.dialogues().get(offered.site().key());
        if (local==null) throw new IllegalArgumentException("Dieser Koch ist für den ursprünglichen Auftrag nicht vorgesehen.");
        return new Stage(definition,local,Status.valueOf(run.status().name()),run);
    }

    /** @param c current transaction @param quest validated complete dialogue pair
     * @return exact durable story version @throws SQLException on storage failure */
    private static Quests.Definition publish(Connection c,AuthoredDialogue.Quest quest) throws SQLException {
        String key=quest.id().toString();
        var latest=Quests.find(c,key,0);
        if (latest!=null && quest.equals(latest.authored())) return latest;
        WorldReleases.lockRealm(c);
        latest=Quests.find(c,key,0);
        if (latest!=null && quest.equals(latest.authored())) return latest;
        var offered=Quests.definition(quest,latest==null?1:Math.incrementExact(latest.edition()));
        Quests.publish(c,offered);
        return offered;
    }

    /** @param db owning database @param projection active dialogue publication @param level observed zone
     * @param hero private character @param now clock @param prior existing cache, or null after a verified change
     * @return personally relevant statuses without text or hidden coordinates */
    public static Hints hints(Transactions db,AuthoredDialogue.Projection projection,String level,UUID hero,long now,Hints prior) {
        if (prior!=null && prior.projection==projection && prior.level.equals(level) && now<prior.refresh) return prior;
        var stops=projection.stops(level);
        if (stops.isEmpty()) return new Hints(projection,level,now+HINT_MILLIS,Map.of());
        var ids=stops.stream().map(stop->stop.quest().id().toString()).distinct().toList();
        try {
            return db.transaction(c->{
                var current=new HashMap<String,Status>();
                var params=String.join(",",java.util.Collections.nCopies(ids.size(),"?"));
                try (var query=c.prepareStatement("""
                        SELECT story,status FROM game_world.quest WHERE hero_id=? AND story IN (%s)
                        AND status IN ('ACTIVE','READY','DONE')
                        """.formatted(params))) {
                    query.setObject(1,hero);
                    for (int i=0;i<ids.size();i++) query.setString(i+2,ids.get(i));
                    try (var rows=query.executeQuery()) {
                        while (rows.next()) current.merge(rows.getString(1),Status.valueOf(rows.getString(2)),
                                (existing,next)->hintPriority(next)>hintPriority(existing)?next:existing);
                    }
                }
                var result=new LinkedHashMap<String,Status>();
                for (var stop:stops) {
                    var status=current.getOrDefault(stop.quest().id().toString(),Status.OFFER);
                    if (status==Status.DONE && !stop.quest().once()) status=Status.OFFER;
                    if (status!=Status.DONE) result.put(stop.site().placement(),status);
                }
                return new Hints(projection,level,now+HINT_MILLIS,result);
            });
        } catch (SQLException unavailable) {
            Map<String,Status> known=prior!=null && prior.projection==projection && prior.level.equals(level)?prior.states:Map.of();
            return new Hints(projection,level,now+HINT_MILLIS,known);
        }
    }

    /** @param status possible personal state @return priority when an older history coexists with a new run */
    private static int hintPriority(Status status) {
        return switch(status) { case OFFER -> 0; case DONE -> 1; case ACTIVE -> 2; case READY -> 3; };
    }
}
