package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Craft;
import de.jadventure.world.Custody;
import de.jadventure.world.Gear;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.Packing;
import de.jadventure.world.Party;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.jadv.protocol.Wizard.*;

/** One verified two-second unit per character. Unfinished work has no durable effects. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Workshop {
    /** @param key series
     * @param unit one-based number
     * @param recipe operation
     * @param item optional exact target
     * @param revision inventory snapshot
     * @param ids reserved material and tool identities
     * @param due earliest completion */
    record Work(UUID key,int unit,String recipe,String item,long revision,List<String> ids,long due) {}

    /** One temporary preparation per visitor. */
    final Map<UUID,Work> active=new HashMap<>();
    /** Shared training and inventory. */
    private final Trades trades;

    /** @param material cost for repeatable purchases
     * @param result highest resale
     * @param recovered usable salvage value
     * @param scarce requires a limited input */
    static void cycle(long material,long result,long recovered,boolean scarce) {
        if (material<0 || result<0 || recovered<0 || !scarce && (result>material || recovered>=material))
            throw new IllegalArgumentException("Unbegrenzter Gewinn");
    }

    /** @param hero leaving visitor */
    void cancel(UUID hero) {
        var old=active.remove(hero);
        if (old!=null) trades.repo.events.reserved.removeAll(old.ids);
    }

    /** @param hero actor at the forge
     * @param input private intent
     * @param now real milliseconds
     * @return private menu or receipt */
    Struct respond(UUID hero,Struct input,long now) {
        String mode=text(input,"mode");
        var held=active.get(hero);
        if (held!=null && now>=held.due+30000) cancel(hero);
        trades.expire(hero,now);
        if (mode.equals("cancel")) {
            var current=active.get(hero);
            if (current==null || !current.key.toString().equals(text(input,"key")) || current.unit!=index(input,"unit"))
                return data("message","Auftrag nicht mehr aktiv");
            cancel(hero);
            return data("message","Abgebrochen");
        }
        try {
            /** Publish only after a successful transaction.
             * @param value private response
             * @param start work to register, if any */
            record Outcome(Struct value,Work start) {}
            Outcome reply=trades.db.transaction(c->{
                var old=ItemLedger.load(c);
                var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
                var book=Trades.read(c,hero);
                if (mode.equals("menu")) {
                    var forgeHistory=history(c,hero,"forge-%");
                    var jobHistory=history(c,hero,"job-%");
                    return new Outcome(menu(goods,book,forgeHistory,jobHistory),null);
                }
                var key=UUID.fromString(text(input,"key"));
                int unit=index(input,"unit");
                if (unit<1 || unit>100) throw new IllegalArgumentException("Seriennummer");
                var recipe=text(input,"recipe");
                String item=text(input,"item");
                var intent=recipe+"/"+item;
                var order=new Party.Order(hero,"forge-"+key+"-"+unit,"manage",intent,-1);
                var prior=ItemActions.find(c,hero,order.request());
                if (prior!=null) {
                    var message=prior.match(order).message();
                    return new Outcome(mode.equals("start")?data("message",message,"running",false):data("message",message),null);
                }
                if (unit>1) {
                    var previous=ItemActions.find(c,hero,"forge-"+key+"-"+(unit-1));
                    if (previous==null || !previous.order().action().equals("manage") || !previous.order().item().equals(intent)) throw new IllegalArgumentException("Serienlücke");
                }
                boolean release=mode.equals("finish");
                long revision=ItemActions.revision(c,hero);
                var original=active.get(hero);
                if (mode.equals("start") && original!=null && key.equals(original.key) && original.unit==unit
                        && recipe.equals(original.recipe) && item.equals(original.item) && revision==original.revision
                        && revision==Long.parseLong(text(input,"revision")))
                    return new Outcome(data("message","In Arbeit · "+unit,"running",true),null);
                if (release) {
                    if (original==null || !key.equals(original.key) || original.unit!=unit
                            || !recipe.equals(original.recipe) || !item.equals(original.item))
                        throw new IllegalArgumentException("Auftrag veraltet");
                    if (revision!=original.revision) {
                        cancel(hero);
                        throw new IllegalArgumentException("Inventar geändert. Auftrag neu vorbereiten.");
                    }
                    if (now<original.due || now>=original.due+30000) throw new IllegalArgumentException("Auftrag veraltet");
                }
                String result=produce(goods,book,recipe,item);
                var next=goods.result();
                var limits=trades.repo.limits(next,hero.toString());
                Packing.verify(old.stock(),next,hero.toString(),limits);
                var ids=old.stock().pieces().values().stream().filter(p->!p.equals(goods.pieces.get(p.id())))
                        .map(ItemInstance::id).sorted().toList();
                var affected=ids.stream().map(id->{
                    var before=old.stock().pieces().get(id);
                    var after=goods.pieces.get(id);
                    int left=after==null?0:after.units();
                    String detail=Exchange.label(before)+" · "+before.units()+" → "+left;
                    return before.craft()!=null && after!=null && after.craft()!=null
                            ?detail+" · Haltbarkeit "+before.craft().durability()+" → "+after.craft().durability():detail;
                }).toList();
                var terms="Einheit "+unit+" · "+result+String.join("",affected.stream().map(line->"\n"+line).toList());
                if (mode.equals("preview")) return new Outcome(data("message",terms,"revision",Long.toString(revision)),null);
                if (mode.equals("start")) {
                    if (original!=null || trades.tasks.containsKey(hero) || ids.stream().anyMatch(trades.repo.events.reserved::contains)
                            || revision!=Long.parseLong(text(input,"revision"))) throw new IllegalArgumentException("Erneut prüfen");
                    return new Outcome(data("message","In Arbeit · "+unit,"running",true),new Work(key,unit,recipe,item,revision,ids,now+2000));
                }
                if (!release || !ids.equals(original.ids)) throw new IllegalArgumentException("Material geändert");
                Trades.save(c,hero,book);
                var evidence=UUID.nameUUIDFromBytes(order.request().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Objectives.apply(c,java.util.Set.of(hero),new Objectives.Event(evidence,Objectives.Kind.ACTION,recipe,1,now));
                trades.repo.events.reserved.removeAll(original.ids);
                try {
                    ItemActions.apply(c,old,next,order,now,terms,trades.repo.events,limits);
                } finally {
                    trades.repo.events.reserved.addAll(original.ids);
                }
                return new Outcome(data("message",terms),null);
            });
            if (reply.start()!=null) {
                active.put(hero,reply.start());
                trades.repo.events.reserved.addAll(reply.start().ids);
            }
            if (mode.equals("finish") && held!=null && held.key.toString().equals(text(input,"key"))
                    && held.unit==index(input,"unit") && held.recipe.equals(text(input,"recipe"))
                    && held.item.equals(text(input,"item"))) cancel(hero);
            return reply.value();
        } catch (SQLException failure) { throw new IllegalStateException("Herstellung nicht bestätigt",failure); }
        finally { if (mode.equals("finish")) trades.repo.invalidate(); }
    }

    /** Read only this character's confirmed history for one kind of work.
     * @param connection personal snapshot transaction
     * @param hero verified owner
     * @param family server-defined order namespace
     * @return recent results, newest first
     * @throws SQLException on storage failure
     */
    private static List<String> history(Connection connection,UUID hero,String family) throws SQLException {
        var history=new ArrayList<String>();
        try (var sql=connection.prepareStatement("""
                SELECT result FROM game_world.item_receipt WHERE hero_id=? AND request_id LIKE ?
                ORDER BY revision DESC FETCH FIRST 10 ROWS ONLY
                """)) {
            sql.setObject(1,hero);
            sql.setString(2,family);
            try (var row=sql.executeQuery()) {
                while (row.next()) {
                    var receipt=CatalogStore.decode(row.getString(1),Party.Receipt.class);
                    if (receipt.order().action().equals("manage")) history.add(receipt.message());
                }
            }
        }
        return List.copyOf(history);
    }

    /** @param goods working inventory
     * @param book character practice
     * @param forgeHistory confirmed forge units
     * @param jobHistory confirmed profession results
     * @return ingredient counts and exact eligible targets */
    private Struct menu(Merchandise goods,Trades.Book book,List<String> forgeHistory,List<String> jobHistory) {
        var targets=new ArrayList<Struct>();
        var units=new HashMap<String,Integer>();
        int uses=0;
        for (var item:goods.pieces.values()) if (goods.owner.toString().equals(item.owner()) && !item.equipped()
                && !Custody.protectedItem(item) && !Custody.stored(item) && !trades.repo.events.reserved.contains(item.id())) {
            if (Merchandise.material(item)) units.merge(item.typeId(),item.units(),Integer::sum);
            if (item.craft()!=null) {
                if (item.typeId().equals("hammer")) uses+=item.craft().durability();
                targets.add(data("id",item.id(),"label",Exchange.label(item)));
            }
        }
        int ore=units.getOrDefault("ore",0),wood=units.getOrDefault("wood",0),crystal=units.getOrDefault("crystal",0);
        boolean busy=active.containsKey(goods.owner) || trades.tasks.containsKey(goods.owner);
        int limit=busy?0:Math.min(Math.min(ore/2,wood),uses);
        int skill=book.practice().getOrDefault("Schmiedekunst",0);
        int maximum=0;
        var copy=new Merchandise(goods.before,goods.owner,goods.edition);
        var practice=new Trades.Book(book.practice(),book.recipes(),book.first());
        for (;maximum<Math.min(100,limit);maximum++) {
            try {
                produce(copy,practice,"white","");
                if (trades.repo.events.reserved.stream().anyMatch(id->
                        !java.util.Objects.equals(goods.before.pieces().get(id),copy.pieces.get(id)))) break;
                var next=copy.result();
                Packing.verify(goods.before,next,goods.owner.toString(),trades.repo.limits(next,goods.owner.toString()));
            } catch (IllegalArgumentException unavailable) { break; }
        }
        String label="Schmiede · 2 m · 2 s · Schmiedekunst "+skill/10+" ("+skill%10+"/10) · Lernlimit 30"
                +"\nKurzschwert "+(book.recipes().contains("shortsword")?"gelernt":"Anleitung lesen")
                +" · Weiß ab 10, Grün ab 25 mit 1 Kristall · frei"
                +"\nJe 2 Erz, 1 Holz, 1 Hammerpunkt · verfügbar "+ore+", "+wood+", "+uses+" · Kristalle "+crystal
                +"\nHerstellbar in Weiß "+maximum+(busy?" · Auftrag läuft":"");
        return data("message",label,"targets",targets,"trained",!book.practice().isEmpty(),
                "studied",book.recipes().contains("shortsword"),"busy",busy,
                "forgeHistory",forgeHistory.stream().map(line->data("line",line)).toList(),
                "jobHistory",jobHistory.stream().map(line->data("line",line)).toList(),
                "forgeLast",forgeHistory.isEmpty()?"":forgeHistory.getFirst(),
                "jobLast",jobHistory.isEmpty()?"":jobHistory.getFirst());
    }

    /** @param goods detached state
     * @param book detached practice
     * @param recipe action
     * @param item selected exact gear
     * @return visible result */
    private String produce(Merchandise goods,Trades.Book book,String recipe,String item) {
        if (recipe.equals("white") || recipe.equals("green")) {
            boolean green=recipe.equals("green");
            if (!book.recipes().contains("shortsword") || book.practice().getOrDefault("Schmiedekunst",0)<(green?250:100))
                throw new IllegalArgumentException("Rezept oder Ausbildung fehlt");
            var hammer=Trades.tool(goods,"hammer");
            goods.consume("ore",2);
            goods.consume("wood",1);
            if (green) goods.consume("crystal",1);
            goods.pieces.put(hammer.id(),hammer.crafted(hammer.craft().spend(1,0)));
            var quality=green?Craft.Quality.UNCOMMON:Craft.Quality.COMMON;
            var craft=Craft.create("sword",Gear.Profession.WARRIOR,Map.of(quality,"Kurzschwert"),quality,4,
                    new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null));
            cycle(60,600,30,Market.OFFERS.stream().noneMatch(o->o.type().equals("wood") && o.maximum()<0));
            goods.add(new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,goods.owner.toString(),false).crafted(craft));
            book.advance("Schmiedekunst",30);
            book.first().add("shortsword");
            return "Kurzschwert "+quality.label+" · ungebunden · 2 Erz, 1 Holz, 1 Hammerpunkt"+(green?", 1 Kristall":"");
        }
        var target=goods.pieces.get(item);
        if (target==null || !goods.owner.toString().equals(target.owner()) || target.equipped() || target.craft()==null
                || Custody.stored(target) || Custody.protectedItem(target) || Craft.inserted(target))
            throw new IllegalArgumentException("Stück prüfen");
        var state=target.craft();
        switch (recipe) {
            case "repair" -> {
                if (state.durability()==state.maximum()) throw new IllegalArgumentException("Unbeschädigt");
                goods.consume("ore",1);
                goods.pieces.put(item,target.crafted(state.repair()));
                return "Reparatur für 1 Erz";
            }
            case "enchant" -> {
                if (!target.typeId().equals("sword") || book.practice().getOrDefault("Verzaubern",0)<100
                        || !state.enhancements().isEmpty()) throw new IllegalArgumentException("Keine freie Verzauberung");
                goods.consume("crystal",1);
                goods.pieces.put(item,target.crafted(state.enchant(UUID.randomUUID(),new Craft.Enchantment("Kraft",1,5,0))));
                book.advance("Verzaubern",30);
                return state.quality().label+" · Kraft +5 für 1 Kristall";
            }
            case "salvage" -> {
                if (!goods.transferable(target) || !target.typeId().equals("sword") || !state.name().equals("Kurzschwert"))
                    throw new IllegalArgumentException("Nicht verwertbar");
                goods.remove(item,1);
                goods.give("ore",1,"standard");
                return "Schwert und Verbesserungen verbrauchen für 1 Erz";
            }
            default -> throw new IllegalArgumentException("Unbekanntes Rezept");
        }
    }

    /** @param hero verified character
     * @param input completion query after an uncertain reply
     * @return existing receipt or absence, clearing only work proven complete */
    Struct receipt(UUID hero,Struct input) {
        var key=UUID.fromString(text(input,"key"));
        String request=switch (text(input,"action")) {
            case "workshop" -> {
                int unit=index(input,"unit");
                if (unit<1 || unit>100) throw new IllegalArgumentException("Seriennummer");
                yield "forge-"+key+"-"+unit;
            }
            case "occupation" -> "job-"+key;
            default -> throw new IllegalArgumentException("Auftrag");
        };
        try {
            var result=trades.db.transaction(c->ItemActions.find(c,hero,request));
            boolean gathering=request.startsWith("job-");
            String expected=null;
            if (gathering && input.containsFields("purpose")) {
                String purpose=text(input,"purpose");
                if (!List.of("train","study","gather").contains(purpose))
                    throw new IllegalArgumentException("Unzulässige Belegart");
                expected=purpose+"/"+text(input,"type");
            } else if (!gathering && input.containsFields("recipe")) {
                expected=text(input,"recipe")+"/"+text(input,"item");
            }
            if (result==null || !result.order().action().equals("manage")
                    || (expected!=null ? !expected.equals(result.order().item())
                    : gathering && !result.order().item().startsWith("gather/")))
                return data("state","absent","message","Kein Abschluss gebucht. Auftrag erneut prüfen.");
            if (gathering) {
                trades.tasks.computeIfPresent(hero,(id,task)->task.key().equals(key)
                        && result.order().item().equals("gather/"+task.site().material())?null:task);
            } else {
                var work=active.get(hero);
                if (work!=null && work.key.equals(key) && work.unit==index(input,"unit")
                        && result.order().item().equals(work.recipe+"/"+work.item)) cancel(hero);
            }
            return data("state","paid","message",result.message());
        } catch (SQLException failure) {
            throw new IllegalStateException("Beleg nicht verfügbar",failure);
        }
    }
}
