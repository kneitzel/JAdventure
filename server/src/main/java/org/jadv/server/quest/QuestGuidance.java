package org.jadv.server.quest;

import de.jadventure.world.perception.Knowledge;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.QuestGuide.Direction;
import org.jadv.protocol.codec.QuestGuide;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.port.Transactions;

/** Resolves collection needs from the same sealed runs as quest loot. Only projected hints leave the server. */
public final class QuestGuidance {
    private static final long REFRESH_MILLIS=1_000;
    /** Direction comparisons use coarse areas on both sides, independent of current NPC positions. */
    private static final int SECTOR=16;
    public static final Needs EMPTY=new Needs(Set.of(),List.of());

    private QuestGuidance() {}

    /** @param suppliers exact eligible definitions for this recipient
     * @param pinned eligible source definitions from the recipient's active pinned runs */
    public record Needs(Set<UUID> suppliers,List<UUID> pinned) {
        public Needs {
            suppliers=Set.copyOf(suppliers);
            pinned=List.copyOf(pinned);
        }
    }

    /** @param needs verified snapshot at the last ledger read @param refresh expiry of this snapshot */
    public record Cached(Needs needs,long refresh) {}

    /** Cancellation, collection and pin changes invalidate this binding after the corresponding transaction.
     * @param database authoritative account store @param hero verified owner @param now ledger clock
     * @param cached last snapshot for this exact binding, if present @return current or safely empty guidance */
    public static Cached read(Transactions database,UUID hero,long now,Cached cached) {
        if (cached!=null && now<cached.refresh) return cached;
        try {
            return database.transaction(c->{
                var suppliers=new HashSet<UUID>();
                var pinned=new LinkedHashSet<UUID>();
                long refresh=now+REFRESH_MILLIS;
                try (var query=c.prepareStatement("""
                        SELECT content,pinned,deadline FROM game_world.quest
                        WHERE hero_id=? AND status='ACTIVE' AND (deadline=0 OR deadline>?)
                        ORDER BY story,id
                        """)) {
                    query.setObject(1,hero);
                    query.setLong(2,now);
                    try (var rows=query.executeQuery()) {
                        while (rows.next()) {
                            var run=CatalogStore.decode(rows.getString(1),Quests.Run.class);
                            var authored=run.definition().authored();
                            if (authored==null) continue;
                            long deadline=rows.getLong(3);
                            if (deadline!=0) refresh=Math.min(refresh,deadline);
                            for (var goal:authored.objectives()) if (QuestLoot.needs(run,goal)) {
                                suppliers.add(goal.source());
                                if (rows.getBoolean(2)) pinned.add(goal.source());
                            }
                        }
                    }
                }
                return new Cached(new Needs(suppliers,List.copyOf(pinned)),refresh);
            });
        } catch (SQLException unavailable) {
            return new Cached(EMPTY,now+REFRESH_MILLIS);
        }
    }

    /** @param world current public topology @param local level edition pinned in this actual visit
     * @param player verified current position @param knowledge this character's own memory in this level
     * @param pinned eligible needs from the pinned personal quests @return bounded full personal map overlay */
    public static List<QuestGuide> map(AuthoredStartup world,AuthoredStartup.Level local,Point player,Knowledge knowledge,List<UUID> pinned) {
        if (local==null || pinned.isEmpty()) return List.of();
        var published=world.level(local.key());
        var localGrounds=(published==null?local:published).questGrounds();
        var guides=new LinkedHashSet<QuestGuide>();
        for (var source:pinned) {
            var grounds=localGrounds.stream().filter(ground->source.equals(ground.source())).toList();
            if (grounds.isEmpty()) {
                var next=exitToward(world,local,source);
                if (next!=null) guides.add(new QuestGuide(direction(player,next,true),null));
            }
            for (var ground:grounds) {
                var area=ground.area();
                var centre=area.bounds().centre();
                var marker=knowledge.knownIn(area);
                guides.add(marker==null?new QuestGuide(direction(player,centre,false),null):new QuestGuide(null,marker));
                if (guides.size()>=QuestGuide.LIMIT) return List.copyOf(guides);
            }
            if (guides.size()>=QuestGuide.LIMIT) break;
        }
        return List.copyOf(guides);
    }

    /** Compare quantized zones rather than an angle to a precise hidden point. */
    private static Direction direction(Point from,Point toward,boolean onward) {
        int east=Integer.compare((int)toward.x()/SECTOR,(int)from.x()/SECTOR);
        int north=Integer.compare((int)toward.y()/SECTOR,(int)from.y()/SECTOR);
        if (north>0) return east>0?Direction.NORTH_EAST:east<0?Direction.NORTH_WEST:Direction.NORTH;
        if (north<0) return east>0?Direction.SOUTH_EAST:east<0?Direction.SOUTH_WEST:Direction.SOUTH;
        return east>0?Direction.EAST:east<0?Direction.WEST:onward?Direction.ONWARD:Direction.NEARBY;
    }

    /** Find a valid public passage towards a remote area. Its centre is used only for a coarse direction. */
    private static Point exitToward(AuthoredStartup world,AuthoredStartup.Level local,UUID source) {
        record Hop(String target,Point first) {}
        var seen=new HashSet<String>();
        var queue=new ArrayDeque<Hop>();
        seen.add(local.key());
        for (var exit:local.exits()) queue.add(new Hop(exit.passage().target(),exit.trigger().bounds().centre()));
        while (!queue.isEmpty()) {
            var hop=queue.removeFirst();
            if (!seen.add(hop.target())) continue;
            var level=world.level(hop.target());
            if (level==null) continue;
            if (level.questGrounds().stream().anyMatch(ground->source.equals(ground.source()))) return hop.first();
            for (var exit:level.exits()) queue.add(new Hop(exit.passage().target(),hop.first()));
        }
        return null;
    }
}
