package org.jadv.server.travel;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.level.model.DoorRule;
import de.jadventure.world.simulation.facade.Party;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.server.account.Accounts;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.trade.Merchandise;

/** Confirm a scoped opening and any consumed key as one authoritative operation. */
public final class DoorService {
    /** Shared openings use a special subject distinct from any generated hero. */
    private static final UUID SHARED=new UUID(0,0);
    /** Persistent account authority. */
    private final Accounts accounts;

    /** @param accounts current world ownership and item ledger */
    public DoorService(Accounts accounts) { this.accounts=accounts; }

    /** @param key storage scope, stable for a public map and unique for a private activation
     * @param edition current author-approved map version
     * @param run optional stable private run ID for durable milestones */
    public record Room(String key,MapReleases.Edition edition,UUID run) {
        /** @param id stable door key
         * @return configured rule for this map, with the correct default available */
        DoorRule rule(String id) { return edition.definition().doors().getOrDefault(id,DoorRule.DEFAULT); }

        /** @param id stable door key
         * @return original closed edge, or null if retired by the author */
        FieldEdge edge(String id) {
            return edition.definition().map().edges().stream().filter(edge->edge.id().equals(id)
                    && BuildKit.Piece.DOOR.id().equals(edge.piece()) && (edge.blocksMovement() || edge.blocksSight()))
                    .findFirst().orElse(null);
        }
    }

    /** @param edition loaded authored definition
     * @param run stable private run, or null for a public map
     * @return room scope or null for a map without doors */
    public static Room room(MapReleases.Edition edition,UUID run) {
        if (edition==null || edition.definition().map().edges().stream().noneMatch(edge->
                BuildKit.Piece.DOOR.id().equals(edge.piece()) && (edge.blocksMovement() || edge.blocksSight()))) return null;
        return new Room(run==null?"public/"+edition.map():"private/"+run+"/"+UUID.randomUUID(),edition,run);
    }

    /** Discard ordinary openings left behind by a previous standalone process. */
    public void recover() {
        clear("DELETE FROM game_world.door_opening WHERE room LIKE ?","private/%");
    }

    /** @param room retired activation, if it had authored doors */
    public void retire(Room room) {
        if (room!=null && room.run!=null) clear("DELETE FROM game_world.door_opening WHERE room=?",room.key);
    }

    /** @param sql fixed operation for ordinary activation-private state
     * @param room exact activation or the startup-only private scope pattern */
    private void clear(String sql,String room) {
        try {
            accounts.transactions().transaction(c->{
                try (var delete=c.prepareStatement(sql)) {
                    delete.setString(1,room);
                    delete.executeUpdate();
                }
                return null;
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Alter Türzustand nicht freigegeben.",failure);
        }
    }

    /** @param connection migration or readiness transaction
     * @throws SQLException when a required column is missing */
    public static void verify(Connection connection) throws SQLException {
        try (var sql=connection.createStatement()) {
            sql.executeQuery("SELECT room,owner_id,door FROM game_world.door_opening WHERE 1=0").close();
        }
    }

    /** @param connection active transaction
     * @param room exact loaded authority
     * @param owner shared sentinel or verified hero
     * @return already-opened edges for this scope
     * @throws SQLException on unavailable storage */
    private static List<String> load(Connection connection,Room room,UUID owner) throws SQLException {
        try (var query=connection.prepareStatement("SELECT door FROM game_world.door_opening WHERE room=? AND owner_id=?")) {
            query.setString(1,room.key);
            query.setObject(2,owner);
            try (var rows=query.executeQuery()) {
                var result=new ArrayList<String>();
                while (rows.next()) result.add(rows.getString(1));
                return List.copyOf(result);
            }
        }
    }

    /** Restore only openings belonging to the current definition and scope.
     * @param room current activation, null if no door is configured
     * @param party current map simulation
     * @param hero verified viewer or null for shared openings */
    public void restore(Room room,Party party,UUID hero) {
        if (room==null) return;
        try {
            var known=accounts.transactions().transaction(c->load(c,room,hero==null?SHARED:hero));
            for (String id:known)
                if (room.edge(id)!=null && room.rule(id).shared(room.run!=null)==(hero==null)) party.doorOpened(hero,id,hero==null);
        } catch (SQLException failure) {
            throw new IllegalStateException("Türzustand nicht bestätigt.",failure);
        }
    }

    /** @param room exact instance in which the user sees the door
     * @param party local authority with the actor attached
     * @param hero verified visitor
     * @param request original client command identifier
     * @param id door placement from the viewer's current patch
     * @param now transaction time */
    void open(Room room,Party party,UUID hero,UUID request,String id,long now) {
        open(room,party,hero,request,id,now,null,null);
    }

    /** @param room exact loaded activation
     * @param party local authority with an attached visitor
     * @param hero verified visitor
     * @param request original client action
     * @param id stable active door
     * @param now transaction time
     * @param milestones optional stage workflow for this door
     * @param state current milestone authority */
    public void open(Room room,Party party,UUID hero,UUID request,String id,long now,Milestones milestones,Milestones.State state) {
        var edge=room==null?null:room.edge(id);
        if (edge==null || !party.doorReachable(hero,edge)) throw new IllegalArgumentException("Tür nicht erreichbar.");
        if (party.doorIsOpen(hero,id)) {
            party.doorConfirmed(hero,request.toString());
            return;
        }
        var rule=room.rule(id);
        boolean shared=rule.shared(room.run!=null);
        UUID owner=shared?SHARED:hero;
        java.util.Set<String> confirmed;
        try {
            confirmed=accounts.transactions().transaction(c->{
                PrivateRuns.lock(c);
                if (room.run!=null) {
                    var lifetime=RunLifetime.state(c,room.run,now);
                    if (lifetime.deadline()!=null && lifetime.deadline()<=now)
                        throw new IllegalArgumentException("Instanz beendet.");
                }
                if (load(c,room,owner).contains(id)) return milestones==null?null:milestones.door(c,state,hero,id,now);
                if (!rule.key().isEmpty()) {
                    var old=ItemLedger.load(c);
                    var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
                    var key=old.stock().loadout(hero.toString()).carried().stream()
                            .filter(piece->rule.key().equals(piece.typeId()) && !piece.equipped()
                                    && !de.jadventure.world.inventory.Craft.inserted(piece) && (!rule.consumes() || goods.transferable(piece)))
                            .map(de.jadventure.world.inventory.ItemInstance::id).sorted().findFirst()
                            .orElseThrow(()->new IllegalArgumentException("Passender Schlüssel fehlt."));
                    if (rule.consumes()) {
                        goods.remove(key,1);
                        var next=goods.result();
                        var order=new InventoryOrder(hero,"door-"+request,"manage",room.key+"/"+id,-1);
                        ItemActions.apply(c,old,next,order,now,"Tür geöffnet",accounts.getPossessions().getEvents(),
                                accounts.getPossessions().limits(next,hero.toString()));
                    }
                }
                try (var insert=c.prepareStatement("INSERT INTO game_world.door_opening (room,owner_id,door) VALUES (?,?,?)")) {
                    insert.setString(1,room.key);
                    insert.setObject(2,owner);
                    insert.setString(3,id);
                    insert.executeUpdate();
                }
                return milestones==null?null:milestones.door(c,state,hero,id,now);
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Türöffnung nicht bestätigt. Dieselbe Tür erneut wählen.",failure);
        } finally {
            if (rule.consumes()) accounts.getPossessions().invalidate();
        }
        party.doorOpened(hero,id,shared);
        if (milestones!=null) milestones.apply(state,party,confirmed);
        party.doorConfirmed(hero,request.toString());
    }
}
