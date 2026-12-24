package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Abilities;
import de.jadventure.world.Abilities.Grant;
import de.jadventure.world.Party;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Game;

import static org.jadv.protocol.Wizard.*;

/** Character-private learned ranks, resource checkpoints and durable execution receipts. */
final class Skills {
    /** Definitions are server-owned. Lending never writes a learned rank. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.skill_state (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              body TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.skill_use (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              request_id UUID NOT NULL, selection VARCHAR(180) NOT NULL,
              PRIMARY KEY(hero_id,request_id))
            """);

    /** Deployment ledger. */
    private final Database db;

    /** @param db server database */
    Skills(Database db) { this.db=db; }

    /** @param hero verified character
     * @param now clock
     * @return permanent resources and learned ranks */
    Abilities load(UUID hero,long now) {
        try {
            return db.transaction(c->{
                try (var sql=c.prepareStatement("SELECT body FROM game_world.skill_state WHERE hero_id=?")) {
                    sql.setObject(1,hero);
                    try (var row=sql.executeQuery()) {
                        if (row.next()) {
                            try { return new Abilities(Game.JSON.readValue(row.getString(1),Abilities.State.class),now); }
                            catch (java.io.IOException error) { throw new SQLException("Fähigkeiten ungültig",error); }
                        }
                    }
                }
                var abilities=new Abilities(10,10,10,10);
                abilities.learn(breath("Erlernt",1));
                return abilities;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Fähigkeiten nicht verfügbar",failure); }
    }

    /** @param source learned or item source
     * @param rank granted rank
     * @return demonstration ability converting mana to stamina */
    private static Grant breath(String source,int rank) {
        return new Grant(source,"Atemholen",rank,false,Map.of("Mana",10_000*rank),"Atemholen",5000,false);
    }

    /** @param c current transaction
     * @param id verified hero
     * @param state permanent balances
     * @throws SQLException on write failure */
    static void write(Connection c,UUID id,Abilities.State state) throws SQLException {
        String body;
        try { body=Game.JSON.writeValueAsString(state); }
        catch (java.io.IOException failure) { throw new SQLException(failure); }
        try (var sql=c.prepareStatement("UPDATE game_world.skill_state SET body=? WHERE hero_id=?")) {
            sql.setString(1,body);
            sql.setObject(2,id);
            if (sql.executeUpdate()==1) return;
        }
        try (var sql=c.prepareStatement("INSERT INTO game_world.skill_state VALUES(?,?)")) {
            sql.setObject(1,id);
            sql.setString(2,body);
            sql.executeUpdate();
        }
    }

    /** @param states character checkpoints under the session monitor */
    void checkpoint(Map<UUID,Abilities.State> states) {
        if (states.isEmpty()) return;
        try {
            db.transaction(c->{
                for (var entry:states.entrySet()) write(c,entry.getKey(),entry.getValue());
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Vorräte nicht gespeichert",failure); }
    }

    /** @param id verified hero
     * @param request original intention
     * @param selection exact rank and source
     * @return whether the same intention already committed */
    boolean prior(UUID id,UUID request,String selection) {
        try {
            return db.transaction(c->{
                try (var sql=c.prepareStatement("SELECT selection FROM game_world.skill_use WHERE hero_id=? AND request_id=?")) {
                    sql.setObject(1,id);
                    sql.setObject(2,request);
                    try (var row=sql.executeQuery()) {
                        if (!row.next()) return false;
                        if (!row.getString(1).equals(selection)) throw new IllegalArgumentException("Abweichende Fähigkeit");
                        return true;
                    }
                }
            });
        } catch (SQLException failure) { throw new IllegalStateException("Beleg fehlt",failure); }
    }

    /** @param party current map
     * @param id owning character */
    private void refresh(Party party,UUID id) {
        var grants=new ArrayList<Grant>();
        for (var item:party.inventoryState(id).pieces().values()) {
            if (party.abilities(id).primary().equals("Mana") && item.equipped() && id.toString().equals(item.owner()) && item.typeId().equals("ring")) {
                grants.add(breath(item.id(),2));
                grants.add(new Grant(item.id(),"Ruhiger Atem",1,true,Map.of(),"Ruhe",0,false));
            }
        }
        party.abilities(id).borrow(grants);
    }

    /** @param world loaded map
     * @param id controlling hero
     * @param now UTC milliseconds
     * @param durable storage available
     * @param combat current combat status */
    void step(Party world,UUID id,long now,boolean durable,boolean combat) {
        var book=world.abilities(id);
        book.step(now,combat,world.recovery(id),world.manaRecovery(id));
        var cast=book.pending();
        if (cast==null || !cast.grant().name().equals("Atemholen")) return;
        if (!durable) { book.cancel(); return; }
        refresh(world,id);
        if (book.pending()==null || cast.release()>world.step()) return;
        var before=book.save(now,false);
        var grant=book.release(world.step(),now);
        if (grant==null) return;
        int passive=book.grants().stream().anyMatch(g->g.passive() && g.name().equals("Ruhiger Atem"))?5000:0;
        book.adjust("Ausdauer",20000*grant.rank()+passive,now);
        try {
            db.transaction(c->{
                try (var sql=c.prepareStatement("INSERT INTO game_world.skill_use VALUES(?,?,?)")) {
                    sql.setObject(1,id);
                    sql.setObject(2,cast.request());
                    sql.setString(3,grant.key());
                    sql.executeUpdate();
                }
                write(c,id,book.save(now,false));
                return null;
            });
        } catch (SQLException failure) {
            world.abilities(id,new Abilities(before,now));
            if (prior(id,cast.request(),grant.key())) world.abilities(id,load(id,now));
            else throw new IllegalStateException("Fähigkeit nicht bestätigt",failure);
        }
    }

    /** @param world loaded map
     * @param id authenticated owner
     * @param input selection or read
     * @param now UTC milliseconds
     * @return filtered ranks, costs and balances */
    Struct respond(Party world,UUID id,Struct input,long now) {
        refresh(world,id);
        var book=world.abilities(id);
        String message="";
        if (text(input,"action").equals("cast")) {
            UUID request=UUID.fromString(text(input,"request"));
            String selected=text(input,"selection");
            if (selected.startsWith("Technik/")) {
                message=world.technique(id,request,selected.substring(8),text(input,"target"),text(input,"ally"),
                        input.containsFields("extra") && input.getFieldsOrThrow("extra").getBoolValue(),
                        input.containsFields("x")?new org.jadv.protocol.Point(number(input,"x"),number(input,"y")):null);
            } else if (prior(id,request,selected)) message="Bereits ausgeführt";
            else {
                if (book.grants().stream().noneMatch(g->g.key().equals(selected)))
                    throw new IllegalArgumentException("Unbekannte Quelle");
                book.prepare(request,selected,now,world.step()+8);
            }
        }
        var state=book.save(now,false);
        var resources=new ArrayList<String>();
        for (var key:List.of("Leben",book.primary(),"Ausdauer","Kombopunkte")) {
            var p=state.pools().get(key);
            if (p==null) continue;
            resources.add(key+" "+p.amount()/1000+" / "+p.maximum()/1000+" · reserviert "+(p.amount()-book.available(key))/1000);
        }
        var choices=new ArrayList<Struct>();
        for (var g:book.grants()) {
            long left=Math.max(0,state.deadlines().getOrDefault(g.scope(),0L)-now);
            String label=g.name()+" "+g.rank()+" · "+(g.source().equals("Erlernt")?"Erlernt":"Ring");
            String cost=g.passive()?"Passiv · +5 Ausdauer beim Atemholen":g.costs().getOrDefault("Mana",0)/1000+" Mana";
            choices.add(data("selection",g.key(),"name",label,"cost",cost,"wait",left,"passive",g.passive()));
        }
        for (var art:world.training(id)) {
            long left=Math.max(0,state.deadlines().getOrDefault(art.scope(),0L)-now);
            choices.add(data("selection","Technik/"+art.name(),"name",art.name(),"cost",art.cost(),"wait",left,"passive",false));
        }
        resources.add(world.posture(id));
        return data("skills",choices,"resources",String.join("\n",resources),"message",message,
                "preparing",book.pending()==null?"":book.pending().grant().name());
    }
}
