package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Craft;
import de.jadventure.world.Custody;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.Party;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.jadv.protocol.Wizard.*;

/** Character occupations and timed gathering. Completion is serialized by the inventory ledger. */
final class Trades {
    /** Independent of combat class and level lifetime. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.occupation (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE, content TEXT NOT NULL)
            """);
    /** @param practice tenths by skill
     * @param recipes permanent keys
     * @param first confirmed first completions */
    record Book(Map<String,Integer> practice,Set<String> recipes,Set<String> first) {
        /** Private transaction copy. */
        Book {
            practice=new HashMap<>(practice);
            recipes=new HashSet<>(recipes);
            first=new HashSet<>(first);
        }

        /** @param skill trained discipline
         * @param limit highest teachable whole value */
        void advance(String skill,int limit) {
            int value=practice.getOrDefault(skill,0);
            if (value<=0 || limit<1 || limit>100) throw new IllegalArgumentException("Ausbildung fehlt");
            int cap=limit*10;
            if (value<cap) practice.put(skill,Math.min(cap,value+(value>=cap-100?1:2)));
        }
    }

    /** @param job occupational skill
     * @param tool held working implement
     * @param material output */
    record Site(String job,String tool,String material) {}
    /** Shared facilities at the meadow smith. */
    static final List<Site> SITES=List.of(new Site("Bergbau","pick","ore"),new Site("Holzgewinnung","hatchet","wood"),
            new Site("Kräuterkunde","sickle","herb"),new Site("Bergbau","pick","crystal"));
    /** @param key request ID
     * @param site gathering definition
     * @param tool exact original piece
     * @param ready earliest commit */
    record Task(UUID key,Site site,ItemInstance tool,long ready) {}
    /** Reservations exist only during the current connection. */
    final Map<UUID,Task> tasks=new java.util.concurrent.ConcurrentHashMap<>();
    /** Isolated store. */
    final Database db;
    /** Current inventory service. */
    final Possessions repo;

    /** @param db server
     * @param repo ledger */
    Trades(Database db,Possessions repo) { this.db=db; this.repo=repo; }

    /** @param c inside ledger lock
     * @param hero verified owner
     * @return transaction state
     * @throws SQLException on conflicting data */
    static Book read(Connection c,UUID hero) throws SQLException {
        try (var sql=c.prepareStatement("SELECT content FROM game_world.occupation WHERE hero_id=?")) {
            sql.setObject(1,hero);
            try (var row=sql.executeQuery()) {
                return row.next()?CatalogStore.decode(row.getString(1),Book.class):new Book(Map.of(),Set.of(),Set.of());
            }
        }
    }

    /** @param c inventory transaction
     * @param hero verified owner
     * @param book current results
     * @throws SQLException on write failure */
    static void save(Connection c,UUID hero,Book book) throws SQLException {
        try (var clear=c.prepareStatement("DELETE FROM game_world.occupation WHERE hero_id=?");
             var add=c.prepareStatement("INSERT INTO game_world.occupation VALUES(?,?)")) {
            clear.setObject(1,hero);
            clear.executeUpdate();
            add.setObject(1,hero);
            add.setString(2,CatalogStore.encode(book));
            add.executeUpdate();
        }
    }

    /** @param goods verified stock
     * @param type tool category
     * @return first usable instance in stable order */
    static ItemInstance tool(Merchandise goods,String type) {
        return tool(goods,type,null);
    }

    /** Select a tool or revalidate a specific prepared piece.
     * @param goods verified stock
     * @param type tool category
     * @param prepared exact tool reserved at start, or null when choosing a tool
     * @return eligible tool, preserving the original identity on completion */
    private static ItemInstance tool(Merchandise goods,String type,ItemInstance prepared) {
        return goods.pieces.values().stream().filter(p->(prepared==null || prepared.equals(p)) && type.equals(p.typeId()) && goods.owner.toString().equals(p.owner())
                && !Custody.stored(p) && !Custody.protectedItem(p) && !p.equipped() && p.craft()!=null
                && p.craft().durability()>0).min(java.util.Comparator.comparing(ItemInstance::id))
                .orElseThrow(()->new IllegalArgumentException("Werkzeug fehlt oder beschädigt"));
    }

    /** @param goods target possessions
     * @param type template
     * @param name display
     * @param uses remaining useful actions */
    static void issue(Merchandise goods,String type,String name,int uses) {
        var craft=new Craft.State(name,Craft.Quality.COMMON,1,0,uses,uses,-1,Craft.Clock.REAL,0,
                new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,goods.owner),Craft.Extraction.SMITH,Map.of());
        goods.add(new ItemInstance(UUID.randomUUID().toString(),type,null,null,goods.owner.toString(),false).crafted(craft));
    }

    /** @param hero active owner
     * @param input server-authorised action
     * @param now real milliseconds
     * @return private confirmation */
    Struct respond(UUID hero,Struct input,long now) {
        expire(hero,now);
        if (text(input,"mode").equals("cancel")) {
            var key=UUID.fromString(text(input,"key"));
            tasks.computeIfPresent(hero,(id,task)->task.key.equals(key)?null:task);
            return data("message","Abgebrochen");
        }
        try {
            var op=text(input,"mode");
            var key=UUID.fromString(text(input,"key"));
            String type=text(input,"type");
            /** Publish only after a successful transaction.
             * @param value private response
             * @param start work to register, if any */
            record Outcome(String value,Task start) {}
            Outcome result=db.transaction(c->{
                var old=ItemLedger.load(c);
                var book=read(c,hero);
                var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
                var order=new Party.Order(hero,"job-"+key,"manage",op+"/"+type,-1);
                var prior=ItemActions.find(c,hero,order.request());
                if (prior!=null) {
                    var expected=op.equals("start") ? new Party.Order(hero,order.request(),"manage","gather/"+type,-1) : order;
                    return new Outcome(prior.match(expected).message(),null);
                }
                String message;
                switch (op) {
                    case "train" -> {
                        if (!book.practice.isEmpty()) throw new IllegalArgumentException("Bereits ausgebildet");
                        for (String job:List.of("Bergbau","Holzgewinnung","Kräuterkunde","Schmiedekunst",
                                "Holzverarbeitung","Alchemie","Kochen","Verzaubern")) book.practice.put(job,100);
                        issue(goods,"pick","Spitzhacke",20);
                        issue(goods,"hatchet","Holzfälleraxt",15);
                        issue(goods,"sickle","Sichel",15);
                        issue(goods,"hammer","Schmiedehammer",10);
                        goods.give("manual",1,"standard");
                        message="Grundausbildung und Werkzeuge erhalten";
                    }
                    case "study" -> {
                        if (!type.equals("shortsword") || book.practice.getOrDefault("Schmiedekunst",0)<100
                                || !book.recipes.add(type)) throw new IllegalArgumentException("Anleitung nicht nötig");
                        goods.consume("manual",1);
                        message="Kurzschwert gelernt";
                    }
                    case "start","gather" -> {
                        var site=SITES.stream().filter(s->s.material.equals(type)).findFirst().orElseThrow(IllegalArgumentException::new);
                        var task=tasks.get(hero);
                        if (op.equals("start") && task!=null) {
                            if (task.key.equals(key) && task.site.equals(site)) return new Outcome("Vorbereitet",null);
                            throw new IllegalArgumentException("Zuerst laufende Arbeit beenden");
                        }
                        var tool=tool(goods,site.tool,op.equals("gather") && task!=null?task.tool:null);
                        if (book.practice.getOrDefault(site.job,0)<10) throw new IllegalArgumentException("Beruf fehlt");
                        var rule=new Market.Offer("site-"+type,1,10000,false,1);
                        var supply=Market.supply(c,rule,hero,now);
                        if (supply.units()<1) throw new IllegalArgumentException("Fundstelle leer");
                        if (op.equals("start")) {
                            return new Outcome("Vorbereitet",new Task(key,site,tool,now+2000));
                        }
                        if (task==null || !task.key.equals(key) || !task.site.equals(site) || !task.tool.equals(tool)
                                || now<task.ready || now>=task.ready+30000) throw new IllegalArgumentException("Neu vorbereiten");
                        Market.put(c,Market.pool(rule,hero),new Market.Supply(0,now));
                        goods.pieces.put(tool.id(),tool.crafted(tool.craft().spend(1,0)));
                        goods.give(type,1,"standard");
                        book.advance(site.job,30);
                        Objectives.apply(c,Set.of(hero),new Objectives.Event(key,Objectives.Kind.GATHER,type,1,now));
                        message="Gewonnen · "+org.jadv.protocol.Game.ACCOUNT_TYPES.get(type).name();
                    }
                    default -> throw new IllegalArgumentException("Berufsaktion");
                }
                var next=goods.result();
                save(c,hero,book);
                ItemActions.apply(c,old,next,order,now,message,repo.events,repo.limits(next,hero.toString()));
                return new Outcome(message,null);
            });
            if (result.start()!=null) tasks.put(hero,result.start());
            if (op.equals("gather"))
                tasks.computeIfPresent(hero,(id,task)->task.key.equals(key) && task.site.material.equals(type)?null:task);
            return data("message",result.value(),"running",op.equals("start") && "Vorbereitet".equals(result.value()));
        } catch (SQLException failure) { throw new IllegalStateException("Ausbildung nicht bestätigt",failure); }
        finally { repo.invalidate(); }
    }

    /** @param hero working character
     * @param now transaction instant */
    void expire(UUID hero,long now) {
        tasks.computeIfPresent(hero,(id,task)->now>=task.ready+30000?null:task);
    }
}
