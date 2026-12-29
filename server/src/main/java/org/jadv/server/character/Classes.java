package org.jadv.server.character;

import de.jadventure.world.content.ClassGrowth;
import de.jadventure.world.profession.ClassProfile;
import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear.Profession;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Vocation;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.projection.AuthoredKits;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.port.Transactions;
import org.jadv.server.reward.Rewards;

import static org.jadv.protocol.extension.Wizard.*;

/** Character class identity is independent of every account privilege. */
@lombok.RequiredArgsConstructor
public final class Classes {
    /** @param current active specialisation, empty for general training
     * @param learned independently unlocked paths */
    public record Path(String current,Set<String> learned) {
        /** Persistent independent learning. */
        public Path { learned=Set.copyOf(learned); }
    }

    /** Current database. */
    private final Transactions db;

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
    public static List<ItemInstance> kit(UUID owner,Profession family,long edition) {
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
    public static void assign(Connection c,UUID id,String key,boolean legacy) throws SQLException {
        assign(c,id,key,legacy,null);
    }

    /** @param family selected profession
     * @return the same initial attributes and weapon, defence and spell practice used in character creation */
    public static Progress.State initialProgress(Profession family) {
        return initialProgress(family,null);
    }

    /** @param family selected class @param growth optional released override
     * @return initial progression shared with the combat preview */
    public static Progress.State initialProgress(Profession family,ClassGrowth growth) {
        var profile=growth==null?ClassGrowth.original(family):growth;
        var training=ClassProfile.of(family.name()).practice();
        return new Progress.State(family,1,0,0,0,profile.initial(),training,growth);
    }

    /** @param c character creation or adoption transaction
     * @param id verified hero @param key permanent class
     * @param legacy reserve gifts without displacing prior possessions
     * @param authored starter inventory from the effective edition, absent for legacy kits
     * @throws SQLException on write failure */
    public static void assign(Connection c,UUID id,String key,boolean legacy,AuthoredKits.Kit authored) throws SQLException {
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
        var state=initialProgress(family,authored==null?null:authored.growth());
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
        long edition=CatalogStore.current(c);
        var items=authored==null?kit(id,family,edition):authored.issue(id,edition);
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
    public Progress.State read(UUID id) {
        try { return db.transaction(c->Progress.read(c,id)); }
        catch (SQLException failure) { throw new IllegalStateException("Klasse nicht verfügbar",failure); }
    }

    /** @param world loaded map
     * @param id owner
     * @param state progression after a confirmed change */
    public void apply(de.jadventure.world.simulation.facade.Party world,UUID id,Progress.State state) {
        train(world,id,state,learned(id));
    }

    /** Read the path before installing a new body in the level.
     * @param id verified hero
     * @return learned career for admission or training */
    public Path learned(UUID id) {
        try {
            return db.transaction(c->path(c,id));
        } catch (SQLException failure) { throw new IllegalStateException("Ausbildung fehlt",failure); }
    }

    /** Install the class, learned path and practice together.
     * @param world admitted instance
     * @param id character
     * @param state development
     * @param learned career from the same assignment */
    public static void train(de.jadventure.world.simulation.facade.Party world,UUID id,Progress.State state,Path learned) {
        world.train(id,state.job().name(),state.level(),learned.current(),state.stats());
        world.mastery(id,state.practice());
    }

    /** @param c current transaction
     * @param id verified character
     * @return learned paths
     * @throws SQLException on read failure */
    public static Path path(Connection c,UUID id) throws SQLException {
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
    public static void path(Connection c,UUID id,Path path) throws SQLException {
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
    public Struct respond(UUID id,String vocation,Struct body,boolean fighting) {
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
                            growth.free()-1,list,growth.practice(),growth.growth());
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
