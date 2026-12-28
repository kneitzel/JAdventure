package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Abilities;
import de.jadventure.world.Craft;
import de.jadventure.world.Gear.Profession;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.Game;
import org.jadv.protocol.Vocation;

import static org.jadv.protocol.Wizard.*;

/** Character class identity is independent of every account privilege. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Classes {
    /** Identity is a release key, separate from the training family. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.career (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              vocation VARCHAR(64) NOT NULL, edition INTEGER NOT NULL,
              chosen VARCHAR(64) NOT NULL, learned TEXT NOT NULL)
            """);
    /** @param current active specialisation, empty for general training
     * @param learned independently unlocked paths */
    record Path(String current,Set<String> learned) {
        /** Persistent independent learning. */
        Path { learned=Set.copyOf(learned); }
    }

    /** Current database. */
    private final Database db;

    /** @param owner controlling character
     * @param type released piece
     * @param place optional alternate hand
     * @param worn equipped from creation
     * @return bound initial gear */
    private static ItemInstance gear(UUID owner,String type,String place,boolean worn) {
        var state=new Craft.State(Game.ACCOUNT_TYPES.get(type).name(),Craft.Quality.POOR,1,0,100,100,-1,
                Craft.Clock.REAL,0,new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,owner),
                Craft.Extraction.FREE,Map.of());
        return new ItemInstance(UUID.randomUUID().toString(),type,null,null,owner.toString(),worn,null,place,state);
    }

    /** @param owner beneficiary
     * @param family training category
     * @param edition current property definitions
     * @return complete starting possessions */
    static List<ItemInstance> kit(UUID owner,Profession family,long edition) {
        var result=new ArrayList<ItemInstance>();
        for (String type:List.of("chest","legs","boots")) result.add(gear(owner,type,null,true));
        switch (family) {
            case WARRIOR, PALADIN -> {
                result.add(gear(owner,family==Profession.WARRIOR?"sword":"mace",null,true));
                result.add(gear(owner,"shield",null,true));
            }
            case MAGE -> result.add(gear(owner,"wand",null,true));
            case PRIEST -> result.add(gear(owner,"staff",null,true));
            case ROGUE -> {
                result.add(gear(owner,"dagger","main",true));
                result.add(gear(owner,"dagger","off",true));
                result.add(gear(owner,"bow",null,false));
            }
        }
        int mana=switch (family) { case WARRIOR,ROGUE->0; case PALADIN->2; default->3; };
        Map.of("bread",5,"potion",mana==0?3:4-mana,"mana",mana,"arrow",family==Profession.ROGUE?40:0,"poison",family==Profession.ROGUE?1:0)
                .forEach((type,units)->{
                    if (units>0) result.add(new ItemInstance(UUID.randomUUID().toString(),type,null,null,owner.toString(),false,
                            new Packing.Lot(edition,units,"start")));
                });
        return result;
    }

    /** @param c character creation or adoption transaction
     * @param id verified hero
     * @param key permanent class
     * @param legacy reserve gifts without displacing prior possessions
     * @throws SQLException on write failure */
    static void assign(Connection c,UUID id,String key,boolean legacy) throws SQLException {
        var definition=Vocation.require(key);
        try (var old=c.prepareStatement("SELECT vocation FROM game_world.career WHERE hero_id=?")) {
            old.setObject(1,id);
            try (var row=old.executeQuery()) {
                if (row.next()) {
                    if (!key.equals(row.getString(1))) throw new IllegalArgumentException("Klasse dauerhaft festgelegt");
                    return;
                }
            }
        }
        var family=Profession.valueOf(definition.family());
        var state=Progress.initial(family);
        var training=new HashMap<String,Integer>();
        var levels=switch (family) {
            case WARRIOR -> List.of("Dolch,Stab,Bogen,Armbrust,Waffenlos,Ausweichen","Zweihandtechnik,Äxte,Hämmer und Streitkolben,Stangenwaffen,Parade,Leichte Rüstung,Schwere Rüstung","Schwerter,Einhandtechnik,Schildkampf");
            case MAGE -> List.of("Stab,Dolch,Ausweichen,Leichte Rüstung","Feuer,Frost,Arkan,Zauberstab");
            case PRIEST -> List.of("Zauberstab,Hämmer und Streitkolben,Leichte Rüstung,Ausweichen","Schutzmagie,Heilig,Schatten,Stab","Heilkunst");
            case ROGUE -> List.of("","Einhandtechnik,Zwei Waffen,Bogen,Leichte Rüstung,Schleichen","Dolch,Ausweichen");
            case PALADIN -> List.of("","Schwerter,Einhandtechnik,Schildkampf,Leichte Rüstung,Schwere Rüstung,Heilig,Heilkunst","Hämmer und Streitkolben");
        };
        for (int i=0;i<levels.size();i++) for (var skill:levels.get(i).split(","))
            if (!skill.isEmpty()) training.put(skill,(i+1)*50);
        state=new Progress.State(family,1,0,0,0,state.stats(),training);
        if (legacy) try (var sql=c.prepareStatement("SELECT body FROM game_world.reward WHERE hero_id=? ORDER BY at_ms")) {
            sql.setObject(1,id);
            try (var rows=sql.executeQuery()) {
                while (rows.next()) state=state.advance(CatalogStore.decode(rows.getString(1),Rewards.Share.class).xp(),Progress.DEFAULT);
            }
        }
        Progress.store(c,id,state);
        try (var insert=c.prepareStatement("INSERT INTO game_world.career VALUES(?,?,?,?,?)")) {
            insert.setObject(1,id);
            insert.setString(2,key);
            insert.setInt(3,definition.version());
            insert.setString(4,"");
            insert.setString(5,CatalogStore.encode(new Path("",Set.of())));
            insert.executeUpdate();
        }
        var items=kit(id,family,CatalogStore.current(c));
        if (legacy) {
            for (var item:items) Rewards.reserve(c,id,new Rewards.Claim(item.placed(false,null),0));
        } else {
            var previous=ItemLedger.load(c);
            var all=new HashMap<>(previous.stock().pieces());
            for (var item:items) all.put(item.id(),item);
            ItemLedger.update(c,previous,new ItemStock(previous.stock().spawns(),all,previous.stock().vacant()));
        }
    }

    /** @param id verified hero
     * @return permanent development or absent for legacy storage probes */
    Progress.State read(UUID id) {
        try { return db.transaction(c->Progress.read(c,id)); }
        catch (SQLException failure) { throw new IllegalStateException("Klasse nicht verfügbar",failure); }
    }

    /** @param world loaded map
     * @param id owner
     * @param state progression after a confirmed change */
    void apply(de.jadventure.world.Party world,UUID id,Progress.State state) {
        train(world,id,state,learned(id));
    }

    /** Read the path before installing a new body in the level.
     * @param id verified hero
     * @return learned career for admission or training */
    Path learned(UUID id) {
        try {
            return db.transaction(c->path(c,id));
        } catch (SQLException failure) { throw new IllegalStateException("Ausbildung fehlt",failure); }
    }

    /** Install the class, learned path and practice together.
     * @param world admitted instance
     * @param id character
     * @param state development
     * @param learned career from the same assignment */
    static void train(de.jadventure.world.Party world,UUID id,Progress.State state,Path learned) {
        world.train(id,state.job().name(),state.level(),learned.current(),state.stats());
        world.mastery(id,state.practice());
    }

    /** @param c current transaction
     * @param id verified character
     * @return learned paths
     * @throws SQLException on read failure */
    static Path path(Connection c,UUID id) throws SQLException {
        try (var sql=c.prepareStatement("SELECT learned FROM game_world.career WHERE hero_id=?")) {
            sql.setObject(1,id);
            try (var row=sql.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Klasse fehlt");
                return CatalogStore.decode(row.getString(1),Path.class);
            }
        }
    }

    /** @param c current transaction
     * @param id owning character
     * @param path confirmed independent training
     * @throws SQLException on write failure */
    static void path(Connection c,UUID id,Path path) throws SQLException {
        try (var sql=c.prepareStatement("UPDATE game_world.career SET chosen=?,learned=? WHERE hero_id=?")) {
            sql.setString(1,path.current);
            sql.setString(2,CatalogStore.encode(path));
            sql.setObject(3,id);
            if (sql.executeUpdate()!=1) throw new IllegalArgumentException("Klasse fehlt");
        }
    }

    /** @param id verified hero
     * @param vocation fixed class
     * @param body read, preview or switch
     * @param fighting combat lock
     * @return personal profile and eligible choices */
    Struct respond(UUID id,String vocation,Struct body,boolean fighting) {
        var def=Vocation.require(vocation);
        try {
            return db.transaction(c->{
                var growth=Progress.read(c,id);
                var state=path(c,id);
                String selected=text(body,"action").equals("allocate")?"":text(body,"path");
                if (!selected.isEmpty() && !def.paths().contains(selected)) throw new IllegalArgumentException("Unbekannte Richtung");
                boolean ready=selected.isEmpty() || growth.level()>=10 && state.learned.contains(selected);
                if (text(body,"action").equals("specialise")) {
                    if (fighting || !ready) throw new IllegalArgumentException("Wechsel gesperrt");
                    state=new Path(selected,state.learned);
                    path(c,id,state);
                }
                var list=new ArrayList<>(growth.stats());
                int slot=body.containsFields("attribute")?index(body,"attribute"):0;
                if (slot>=list.size()) throw new IllegalArgumentException("Unbekanntes Attribut");
                boolean spend=!fighting && growth.free()>0;
                var before=list.get(slot);
                var hint=" +1 → "+(before+1);
                if (text(body,"action").equals("allocate")) {
                    if (!spend || index(body,"remaining")!=growth.free() || index(body,"atLevel")!=growth.level())
                        throw new IllegalArgumentException("Verteilung erneut prüfen");
                    list.set(slot,before+1);
                    growth=new Progress.State(growth.job(),growth.level(),growth.rest(),growth.points(),
                            growth.free()-1,list,growth.practice());
                    Progress.store(c,id,growth);
                    hint=" → "+list.get(slot)+" bestätigt";
                    spend=false;
                }
                return data("name",def.name(),"level",growth.level(),"current",state.current,
                        "remaining",growth.free(),"canSpend",spend?1:0,"change",hint,
                        "info","Kraft "+list.get(0)+" · Geschicklichkeit "+list.get(1)+" · Konstitution "+list.get(2)
                                +" · Intelligenz "+list.get(3)+" · Weisheit "+list.get(4)+" · Charisma "+list.get(5)
                                +" · freie Punkte "+growth.free()+" · Erfahrung "+growth.rest()+" / "+growth.level()*100
                                +" · Fähigkeitspunkte "+growth.points(),
                        "preview",(selected.isEmpty()?"Grundklasse":selected)+" · Ausrüstung bleibt angelegt · "+
                                (fighting?"Im Kampf gesperrt":ready?"Wechsel möglich":"Ab Stufe 10 mit Ausbildung"),
                        "lesson",selected.isEmpty()?"":Academy.LESSONS.get(selected).title(),
                        "learned",state.learned.contains(selected)?1:0,"ready",!fighting && ready?1:0,
                        "training",!fighting && growth.level()>=10?1:0);
            });
        } catch (SQLException failure) { throw new IllegalStateException("Ausbildung nicht verfügbar",failure); }
    }
}
