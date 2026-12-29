package org.jadv.server.quest;

import de.jadventure.world.level.model.PersonalSite;
import de.jadventure.world.simulation.facade.Party;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.QuestFlower;
import org.jadv.protocol.sync.Updates;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.port.Transactions;
import org.jadv.server.travel.PrivateRuns;
import org.jadv.server.travel.RunLifetime;

/** Personal eligibility and evidence for authored sites, outside the item ledger. */
public final class QuestSites {
    /** @param reference selection scoped to one quest run
     * @param site validated authored position and requirements */
    record Offer(UUID reference,PersonalSite site) {}

    /** @param edition current immutable map release
     * @param refresh next private eligibility check
     * @param offers eligible offers, before personal visibility filtering */
    public record View(MapReleases.Edition edition,long refresh,List<Offer> offers) {}

    /** Repeatable example available in maps that place its personal roses. */
    public static final String FLOWER_WALK="blumenweg";

    /** @param connection migration transaction
     * @throws SQLException on conflicting fixture history */
    public static void initialize(Connection connection) throws SQLException {
        if (Quests.find(connection,FLOWER_WALK,0)==null)
            Quests.publish(connection,new Quests.Definition(FLOWER_WALK,1,"Blumenweg","sammeln",
                    Map.of("sammeln",new Quests.Phase("Zwei Rosen sammeln",Map.of("GATHER:rose",2),1,Map.of())),0,true));
    }

    /** @param edition current released map
     * @return true when the map author uses the repeatable example */
    public static boolean flowerWalk(MapReleases.Edition edition) {
        return edition!=null && edition.definition().personalSites().values().stream()
                .anyMatch(site->FLOWER_WALK.equals(site.requirement().quest()));
    }

    /** @param c active quest transaction
     * @param hero verified character
     * @param mode explicitly selected journal action
     * @param key original acceptance request or finished run
     * @throws SQLException on unconfirmed progress */
    public static void journal(Connection c,UUID hero,String mode,UUID key) throws SQLException {
        if (mode.equals("accept-flower-walk")) {
            Quests.accept(c,hero,FLOWER_WALK,key,Conditions.Status.PASSED,0);
        } else if (mode.equals("finish-flower-walk")) {
            var run=Quests.lockOpen(c,hero,FLOWER_WALK);
            if (run!=null && run.id().equals(key)) Quests.save(c,run.end(Quests.Status.DONE));
            else if (!Quests.history(c,hero).stream().anyMatch(old->old.id().equals(key)
                    && FLOWER_WALK.equals(old.definition().id()) && old.status()==Quests.Status.DONE))
                throw new IllegalArgumentException("Blumenweg nicht mehr aktuell.");
        } else throw new IllegalArgumentException("Unbekannte Questaktion.");
    }

    /** Stateless operations on existing quest state. */
    private QuestSites() {}

    /** @param connection release transaction
     * @param edition authored level
     * @throws SQLException on unavailable quest definitions */
    public static void validate(Connection connection,MapReleases.Edition edition) throws SQLException {
        for (var site:edition.definition().personalSites().values()) {
            var rule=site.requirement();
            var story=Quests.find(connection,rule.quest(),0);
            if (story==null || !matches(story.stages().get(rule.phase()),rule.action()))
                throw new IllegalArgumentException("Unbekannter Auftrag, Phase oder Sammelziel für persönliche Fundstelle.");
        }
    }

    /** @param phase current or authored objective
     * @param action gather evidence target
     * @return true if the objective recognises this evidence */
    private static boolean matches(Quests.Phase phase,String action) {
        String task="GATHER:"+action;
        return phase!=null && phase.tasks().keySet().stream().anyMatch(key->key.equals(task) || key.startsWith(task+"#"));
    }

    /** @param connection active transaction
     * @param run personal quest run
     * @param reference site-specific cause
     * @return whether the site already contributed in this run
     * @throws SQLException on unavailable evidence */
    private static boolean credited(Connection connection,UUID run,UUID reference) throws SQLException {
        try (var sql=connection.prepareStatement("SELECT 1 FROM game_world.quest_event WHERE run_id=? AND cause=?")) {
            sql.setObject(1,run);
            sql.setObject(2,reference);
            try (var rows=sql.executeQuery()) { return rows.next(); }
        }
    }

    /** @param run verified personal quest run
     * @param site exact selected site
     * @param now server time
     * @return true for an active matching run with an unfinished task */
    private static boolean eligible(Quests.Run run,PersonalSite site,long now) {
        if (run.status()!=Quests.Status.ACTIVE || !run.phase().equals(site.requirement().phase())
                || run.deadline()!=0 && run.deadline()<=now) return false;
        String task="GATHER:"+site.requirement().action();
        return run.current().tasks().entrySet().stream().anyMatch(entry->
                (entry.getKey().equals(task) || entry.getKey().startsWith(task+"#"))
                        && run.count(entry.getKey())<entry.getValue());
    }

    /** @param db world database
     * @param edition active map release
     * @param hero viewer
     * @param now server time
     * @param prior binding-local cache after its previous poll
     * @return current eligibility, valid at most until the next short overlay refresh */
    public static View view(Transactions db,MapReleases.Edition edition,UUID hero,long now,View prior) {
        if (prior!=null && prior.edition()==edition && now<prior.refresh()) return prior;
        try {
            return db.transaction(connection->{
                long refresh=now+500;
                var offers=new ArrayList<Offer>();
                var runs=new HashMap<String,Quests.Run>();
                for (var entry:edition.definition().personalSites().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                    var site=entry.getValue();
                    String quest=site.requirement().quest();
                    if (!runs.containsKey(quest)) runs.put(quest,Quests.open(connection,hero,quest));
                    var run=runs.get(quest);
                    if (run==null || !eligible(run,site,now)) continue;
                    if (run.deadline()!=0) refresh=Math.min(refresh,run.deadline());
                    var reference=PersonalSite.reference(edition.map(),entry.getKey(),run.id());
                    if (!credited(connection,run.id(),reference)) offers.add(new Offer(reference,site));
                }
                return new View(edition,refresh,List.copyOf(offers));
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Persönliche Fundstellen nicht bestätigt.",failure);
        }
    }

    /** @param observation a full base observation, including optional borrowed world views
     * @param party current simulation
     * @param hero verified viewer
     * @param offers personally eligible definitions for this map
     * @return a release that never shares another player's collectible or modifies their stock */
    public static Updates.Observation project(Updates.Observation observation,Party party,UUID hero,List<Offer> offers) {
        var frame=observation.data();
        var floor=new LinkedHashMap<>(frame.ground());
        var types=new LinkedHashMap<>(frame.types());
        for (var offer:offers) {
            if (floor.size()>=128 || types.size()>=512) break;
            if (!party.questSiteVisible(hero,offer.site.position())) continue;
            String key=offer.reference.toString();
            floor.put(key,offer.site.position());
            types.put(key,QuestFlower.TYPE);
        }
        if (floor.size()==frame.ground().size()) return observation;
        var filtered=new Frame(frame.revision(),frame.actors(),floor,types,frame.inventory(),frame.gait(),frame.notice(),
                frame.replyId(),frame.amounts(),frame.groundGrades());
        return new Updates.Observation(filtered,observation.mark(),false,observation.expired());
    }

    /** Recheck the exact run, site, task, physical reach and idempotent evidence inside one transaction.
     * @param db world database
     * @param edition active map release
     * @param privateRun private instance identity, or null on public maps
     * @param hero verified collector
     * @param reference selected offer from the personal frame
     * @param party current simulation under its command boundary
     * @param now server time */
    public static void collect(Transactions db,MapReleases.Edition edition,UUID privateRun,UUID hero,UUID reference,Party party,long now) {
        try {
            db.transaction(connection->{
                if (privateRun!=null) {
                    PrivateRuns.lock(connection);
                    if (RunLifetime.expired(connection,privateRun,now))
                        throw new IllegalArgumentException("Instanz beendet.");
                }
                for (var entry:edition.definition().personalSites().entrySet()) {
                    var site=entry.getValue();
                    var rule=site.requirement();
                    var shown=Quests.open(connection,hero,rule.quest());
                    if (shown==null || !reference.equals(PersonalSite.reference(edition.map(),entry.getKey(),shown.id()))) continue;
                    var run=Quests.lockOpen(connection,hero,rule.quest());
                    if (run==null || !run.id().equals(shown.id())) break;
                    if (credited(connection,run.id(),reference)) return null;
                    if (!eligible(run,site,now) || !party.questSiteReachable(hero,site.position())) break;
                    var event=new Objectives.Event(reference,Objectives.Kind.GATHER,rule.action(),1,now);
                    Objectives.advance(connection,run,event);
                    if (!credited(connection,run.id(),reference)) throw new IllegalStateException("Questfortschritt nicht bestätigt.");
                    return null;
                }
                throw new IllegalArgumentException("Persönliche Fundstelle nicht verfügbar. Näher herangehen oder Quest prüfen.");
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Questfortschritt nicht bestätigt.",failure);
        }
    }
}
