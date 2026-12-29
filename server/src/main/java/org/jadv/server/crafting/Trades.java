package org.jadv.server.crafting;

import com.google.protobuf.Struct;
import org.jadv.protocol.model.WorkshopCatalog.Site;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.ItemInstance;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.port.Transactions;
import org.jadv.server.quest.Objectives;
import org.jadv.server.trade.Market;
import org.jadv.server.trade.Merchandise;

import static org.jadv.protocol.extension.Wizard.*;

/** Character occupations and timed gathering. Completion is serialized by the inventory ledger. */
public final class Trades {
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

    /** @param key request ID
     * @param site gathering definition
     * @param tool exact original piece
     * @param ready earliest commit */
    public record Task(UUID key,Site site,ItemInstance tool,long ready) {}
    /** Reservations exist only during the current connection. */
    private final Map<UUID,Task> tasks=new java.util.concurrent.ConcurrentHashMap<>();

    /** @param hero visitor leaving the session */
    public void cancel(UUID hero) { tasks.remove(hero); }

    /** @param now server time
     * @param eligible current contact in the simulation */
    public void expire(long now,java.util.function.Predicate<UUID> eligible) {
        tasks.entrySet().removeIf(entry->now>=entry.getValue().ready()+30000
                || !eligible.test(entry.getKey()));
    }

    /** @return read-only current state */
    public Map<UUID,Task> getTasks() { return java.util.Collections.unmodifiableMap(tasks); }

    /** @param hero visitor
     * @param key confirmed order
     * @param item receipt entry */
    void settled(UUID hero,UUID key,String item) {
        tasks.computeIfPresent(hero,(id,task)->task.key().equals(key)
                && item.equals("gather/"+task.site().material())?null:task);
    }

    /** @param hero visitor
     * @return currently gathering */
    boolean busy(UUID hero) { return tasks.containsKey(hero); }

    /** Isolated store. */
    final Transactions db;
    /** Current inventory service. */
    final Possessions repo;

    /** @param db server
     * @param repo ledger */
    public Trades(Transactions db,Possessions repo) { this.db=db; this.repo=repo; }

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
        return goods.getPieces().values().stream().filter(p->(prepared==null || prepared.equals(p)) && type.equals(p.typeId()) && goods.getOwner().toString().equals(p.owner())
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
                new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,goods.getOwner()),Craft.Extraction.SMITH,Map.of());
        goods.add(new ItemInstance(UUID.randomUUID().toString(),type,null,null,goods.getOwner().toString(),false).crafted(craft));
    }

    /** @param hero active owner
     * @param input server-authorised action
     * @param now real milliseconds
     * @return private confirmation */
    public Struct respond(UUID hero,Struct input,long now) {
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
                var order=new InventoryOrder(hero,"job-"+key,"manage",op+"/"+type,-1);
                var prior=ItemActions.find(c,hero,order.request());
                if (prior!=null) {
                    var expected=op.equals("start") ? new InventoryOrder(hero,order.request(),"manage","gather/"+type,-1) : order;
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
                        var site=org.jadv.protocol.message.Game.WORKSHOP.sites().stream().filter(s->s.material().equals(type)).findFirst().orElseThrow(IllegalArgumentException::new);
                        var task=tasks.get(hero);
                        if (op.equals("start") && task!=null) {
                            if (task.key.equals(key) && task.site.equals(site)) return new Outcome("Vorbereitet",null);
                            throw new IllegalArgumentException("Zuerst laufende Arbeit beenden");
                        }
                        var tool=tool(goods,site.tool(),op.equals("gather") && task!=null?task.tool:null);
                        if (book.practice.getOrDefault(site.job(),0)<10) throw new IllegalArgumentException("Beruf fehlt");
                        var rule=new Market.Offer("site-"+type,1,10000,false,1);
                        var supply=Market.supply(c,rule,hero,now);
                        if (supply.units()<1) throw new IllegalArgumentException("Fundstelle leer");
                        if (op.equals("start")) {
                            return new Outcome("Vorbereitet",new Task(key,site,tool,now+2000));
                        }
                        if (task==null || !task.key.equals(key) || !task.site.equals(site) || !task.tool.equals(tool)
                                || now<task.ready || now>=task.ready+30000) throw new IllegalArgumentException("Neu vorbereiten");
                        Market.put(c,Market.pool(rule,hero),new Market.Supply(0,now));
                        goods.getPieces().put(tool.id(),tool.crafted(tool.craft().spend(1,0)));
                        goods.give(type,1,"standard");
                        book.advance(site.job(),30);
                        Objectives.apply(c,Set.of(hero),new Objectives.Event(key,Objectives.Kind.GATHER,type,1,now));
                        message="Gewonnen · "+org.jadv.protocol.message.Game.ACCOUNT_TYPES.get(type).name();
                    }
                    default -> throw new IllegalArgumentException("Berufsaktion");
                }
                var next=goods.result();
                save(c,hero,book);
                ItemActions.apply(c,old,next,order,now,message,repo.getEvents(),repo.limits(next,hero.toString()));
                return new Outcome(message,null);
            });
            if (result.start()!=null) tasks.put(hero,result.start());
            if (op.equals("gather"))
                tasks.computeIfPresent(hero,(id,task)->task.key.equals(key) && task.site.material().equals(type)?null:task);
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
