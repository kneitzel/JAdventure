package org.jadv.server.crafting;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.ItemUpgrades;
import de.jadventure.world.inventory.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.quest.Objectives;
import org.jadv.server.simulation.InstanceDirectory;
import org.jadv.server.trade.Exchange;
import org.jadv.server.trade.Market;
import org.jadv.server.trade.Merchandise;

import static org.jadv.protocol.extension.Wizard.*;

/** One verified two-second unit per character. Unfinished work has no durable effects. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class Workshop {
    /** @param key series
     * @param unit one-based number
     * @param recipe operation
     * @param item optional exact target
     * @param revision inventory snapshot
     * @param ids reserved material and tool identities
     * @param due earliest completion
     * @param improvement exact authored preview, or null for original forge tasks */
    public record Work(UUID key,int unit,String recipe,String item,long revision,List<String> ids,long due,Preview improvement) {
        /** Freeze the reservation together with its revision. */
        public Work { ids=List.copyOf(ids); }

        Work(UUID key,int unit,String recipe,String item,long revision,List<String> ids,long due) {
            this(key,unit,recipe,item,revision,ids,due,null);
        }
    }

    /** Exact authored counter for this visit and release. */
    public record Contact(InstanceDirectory.Stay stay,UUID station,long reference,String release,ItemBudget budget,
                   Map<UUID,ItemUpgrades.Recipe> enchantments) {}

    /** A bounded personal proposal keyed by the original work order. */
    public record Preview(UUID key,String recipe,String item,String option,long revision,Contact contact,long until) {
        String intent() { return recipe+"/"+item+"/"+option; }
    }

    private record Improvement(Struct reply,ItemStock stock,boolean permitted) {}

    private record AuthoredResult(Struct reply,Preview preview,Work work) {}

    private final Map<UUID,Preview> previews=new HashMap<>();

    /** One temporary preparation per visitor. */
    private final Map<UUID,Work> active;

    /** @param trades shared inventory and trade authority */
    public Workshop(Trades trades) { this(new HashMap<>(),trades); }
    /** Shared training and inventory. */
    private final Trades trades;

    /** @param hero visitor
     * @return currently producing a unit */
    public boolean busy(UUID hero) { return active.containsKey(hero); }

    /** @param now server time
     * @param present visitor still at this station */
    public void expire(long now,java.util.function.BiPredicate<UUID,Work> present) {
        expirePreviews(now);
        for (var entry:List.copyOf(active.entrySet()))
            if (now>=entry.getValue().due()+30000 || !present.test(entry.getKey(),entry.getValue()))
                cancel(entry.getKey());
    }

    /** @return read-only view of pending production */
    public Map<UUID,Work> getActive() { return java.util.Collections.unmodifiableMap(active); }

    /** @param hero leaving visitor */
    public void cancel(UUID hero) {
        previews.remove(hero);
        var old=active.remove(hero);
        if (old!=null) trades.repo.getEvents().release(old.ids);
    }

    /** @param hero actor at the forge
     * @param input private intent
     * @param now real milliseconds
     * @return private menu or receipt */
    public Struct respond(UUID hero,Struct input,long now) {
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
                var order=new InventoryOrder(hero,"forge-"+key+"-"+unit,"manage",intent,-1);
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
                var ids=old.stock().pieces().values().stream().filter(p->!p.equals(goods.getPieces().get(p.id())))
                        .map(ItemInstance::id).sorted().toList();
                var affected=ids.stream().map(id->{
                    var before=old.stock().pieces().get(id);
                    var after=goods.getPieces().get(id);
                    int left=after==null?0:after.units();
                    String detail=Exchange.label(before)+" · "+before.units()+" → "+left;
                    return before.craft()!=null && after!=null && after.craft()!=null
                            ?detail+" · Haltbarkeit "+before.craft().durability()+" → "+after.craft().durability():detail;
                }).toList();
                var terms="Einheit "+unit+" · "+result+String.join("",affected.stream().map(line->"\n"+line).toList());
                if (mode.equals("preview")) return new Outcome(data("message",terms,"revision",Long.toString(revision)),null);
                if (mode.equals("start")) {
                    if (original!=null || trades.busy(hero) || ids.stream().anyMatch(trades.repo.getEvents()::reserved)
                            || revision!=Long.parseLong(text(input,"revision"))) throw new IllegalArgumentException("Erneut prüfen");
                    return new Outcome(data("message","In Arbeit · "+unit,"running",true),new Work(key,unit,recipe,item,revision,ids,now+2000));
                }
                if (!release || !ids.equals(original.ids)) throw new IllegalArgumentException("Material geändert");
                Trades.save(c,hero,book);
                var evidence=UUID.nameUUIDFromBytes(order.request().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Objectives.apply(c,java.util.Set.of(hero),new Objectives.Event(evidence,Objectives.Kind.ACTION,recipe,1,now));
                trades.repo.getEvents().release(original.ids);
                try {
                    ItemActions.apply(c,old,next,order,now,terms,trades.repo.getEvents(),limits);
                } finally {
                    trades.repo.getEvents().reserve(original.ids);
                }
                return new Outcome(data("message",terms),null);
            });
            if (reply.start()!=null) {
                active.put(hero,reply.start());
                trades.repo.getEvents().reserve(reply.start().ids);
            }
            if (mode.equals("finish") && held!=null && held.key.toString().equals(text(input,"key"))
                    && held.unit==index(input,"unit") && held.recipe.equals(text(input,"recipe"))
                    && held.item.equals(text(input,"item"))) cancel(hero);
            return reply.value();
        } catch (SQLException failure) { throw new IllegalStateException("Herstellung nicht bestätigt",failure); }
        finally { if (mode.equals("finish")) trades.repo.invalidate(); }
    }

    /** Expire unused personal proposals as the simulation advances. */
    public void expirePreviews(long now) { previews.values().removeIf(preview->now>=preview.until()); }

    /** @param hero verified owner @param input correlated client command @param now transaction time
     * @param contact freshly verified authored station @param primary independent wearer primary attribute
     * @return ordinary authored workshop result or private receipt */
    public Struct improve(UUID hero,Struct input,long now,Contact contact,int primary) {
        String mode=text(input,"mode");
        var old=active.get(hero);
        if (old!=null && now>=old.due()+30_000) cancel(hero);
        if (!List.of("menu","preview","start","finish").contains(mode)) throw new IllegalArgumentException("Werkstattauftrag");
        try {
            var answer=trades.db.transaction(c->improve(c,hero,input,now,contact,primary,mode));
            if (mode.equals("preview")) {
                previews.remove(hero);
                if (answer.preview()!=null) previews.put(hero,answer.preview());
            }
            if (answer.work()!=null) {
                previews.remove(hero);
                active.put(hero,answer.work());
                trades.repo.getEvents().reserve(answer.work().ids());
            }
            if (mode.equals("finish")) {
                var held=active.get(hero);
                if (held!=null && held.improvement()!=null && held.key().toString().equals(text(input,"key"))) cancel(hero);
            }
            return answer.reply();
        } catch (SQLException failure) { throw new IllegalStateException("Verbesserung nicht bestätigt",failure); }
        finally { if (mode.equals("finish")) trades.repo.invalidate(); }
    }

    private AuthoredResult improve(Connection c,UUID hero,Struct input,long now,Contact contact,int primary,String mode)
            throws SQLException {
        var old=ItemLedger.load(c);
        var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
        if (mode.equals("menu")) return new AuthoredResult(improvementMenu(hero,goods,contact),null,null);
        if (index(input,"unit")!=1) throw new IllegalArgumentException("Einzeln bestätigen.");
        UUID key=UUID.fromString(text(input,"key"));
        String recipe=text(input,"recipe"),item=uuid(input,"item"),option=improvementOption(input,recipe);
        long revision=ItemActions.revision(c,hero);
        var requested=new Preview(key,recipe,item,option,revision,contact,Math.addExact(now,30_000));
        var order=new InventoryOrder(hero,"forge-"+key+"-1","manage",requested.intent(),-1);
        var prior=ItemActions.find(c,hero,order.request());
        if (prior!=null) return new AuthoredResult(data("state","paid","message",prior.match(order).message(),"running",false),null,null);
        var running=active.get(hero);
        if (!mode.equals("preview")) {
            if (revision!=Long.parseLong(text(input,"revision"))) throw new IllegalArgumentException("Inventar geändert. Neu vorbereiten.");
            if (mode.equals("start") && running!=null && same(requested,running.improvement()))
                return new AuthoredResult(data("state","running","running",true,"message","In Arbeit · 1"),null,null);
            var prepared=mode.equals("start")?previews.get(hero):running==null?null:running.improvement();
            if (!same(requested,prepared) || mode.equals("start") && now>=prepared.until()
                    || mode.equals("finish") && (now<running.due() || now>=running.due()+30_000))
                throw new IllegalArgumentException("Vorschau nicht mehr gültig.");
        }
        var progress=Progress.read(c,hero);
        if (progress==null) throw new IllegalArgumentException("Figur nicht verfügbar.");
        int practice=Trades.read(c,hero).practice().getOrDefault("Verzaubern",0);
        var plan=plan(requested,goods,progress,practice,primary);
        if (mode.equals("preview"))
            return new AuthoredResult(plan.reply(),plan.permitted()?requested:null,null);
        if (!plan.permitted()) throw new IllegalArgumentException("Voraussetzungen nicht erfüllt.");
        var next=plan.stock();
        var limits=trades.repo.limits(next,hero.toString());
        Packing.verify(old.stock(),next,hero.toString(),limits);
        var ids=recipe.equals("applyAddon")?List.of(item):List.of(item,option);
        if (mode.equals("start")) {
            if (running!=null || trades.busy(hero) || ids.stream().anyMatch(trades.repo.getEvents()::reserved))
                throw new IllegalArgumentException("Erneut prüfen.");
            var work=new Work(key,1,recipe,item,revision,ids,Math.addExact(now,2_000),requested);
            return new AuthoredResult(data("state","running","running",true,"message","In Arbeit · 1"),null,work);
        }
        if (!running.ids().equals(ids)) throw new IllegalArgumentException("Werkstück geändert.");
        String message=text(plan.reply(),"message");
        trades.repo.getEvents().release(ids);
        try {
            ItemActions.apply(c,old,next,order,now,message,trades.repo.getEvents(),limits);
        } finally {
            trades.repo.getEvents().reserve(ids);
        }
        return new AuthoredResult(plan.reply().toBuilder().putAllFields(data("state","paid").getFieldsMap()).build(),null,null);
    }

    private static boolean same(Preview request,Preview held) {
        return held!=null && held.key().equals(request.key()) && held.intent().equals(request.intent())
                && held.revision()==request.revision() && held.contact().equals(request.contact());
    }

    private Struct improvementMenu(UUID hero,Merchandise goods,Contact contact) {
        var targets=new ArrayList<Struct>();
        var gems=new ArrayList<Struct>();
        for (var item:goods.getPieces().values()) {
            if (!available(hero,item) || trades.repo.getEvents().reserved(item.id())) continue;
            if (!Craft.inserted(item)) targets.add(data("id",item.id(),"label",Exchange.label(item)));
            if (item.typeId().equals("ring")) gems.add(data("id",item.id(),"label",Exchange.label(item),
                    "socketed",Craft.inserted(item)?item.place().substring(4):""));
        }
        var recipes=contact.enchantments().values().stream().map(recipe->data("id",recipe.id().toString(),"name",recipe.label())).toList();
        return data("message","Verzauberungen und Sockel · 2 m · 2 s","station",contact.station().toString(),
                "targets",targets,"gems",gems,"enchantments",recipes,"busy",active.containsKey(hero));
    }

    private Improvement plan(Preview request,Merchandise goods,Progress.State progress,int practice,int primary) {
        int wearerLevel=progress.level();
        var target=goods.getPieces().get(request.item());
        if (!available(goods.getOwner(),target) || Craft.inserted(target)) throw new IllegalArgumentException("Werkstück fehlt.");
        var state=target.craft();
        var gem=goods.getPieces().values().stream().filter(piece->("gem:"+target.id()).equals(piece.place())).findFirst().orElse(null);
        if (request.recipe().equals("applyAddon")) {
            var recipe=request.contact().enchantments().get(UUID.fromString(request.option()));
            if (recipe==null) throw new IllegalArgumentException("Zusatzrezept hier nicht verfügbar.");
            boolean itemEligible=state.itemLevel()>=recipe.itemLevel();
            boolean enchanterEligible=wearerLevel>=recipe.artisanLevel() && practice>=recipe.training();
            boolean wearerEligible=recipe.activeFor(wearerLevel,primary);
            String itemReason=itemEligible?"":"Itemlevel "+recipe.itemLevel()+" erforderlich.";
            String enchanterReason=enchanterEligible?"":"Handwerkerstufe "+recipe.artisanLevel()+" und Verzaubern "+recipe.training()+" erforderlich.";
            String wearerReason=wearerEligible?"":"Trägerstufe "+recipe.wearerLevel()+" und Hauptattribut "+recipe.primary()+" erforderlich.";
            var prior=state.additional();
            String old=prior==null?"":prior.label();
            boolean permitted=itemEligible && enchanterEligible;
            if (permitted) {
                var upgraded=state.upgrade(recipe,wearerLevel,practice);
                if (upgraded.equals(state)) throw new IllegalArgumentException("Dieser Zusatz ist bereits vorhanden.");
                goods.getPieces().put(target.id(),target.crafted(upgraded));
                state=upgraded;
            }
            var message=old.isEmpty()?"Zusatz: "+recipe.label():"Zusatz ersetzen: "+old+" → "+recipe.label();
            var result=improvement(request,goods.result(),state,gem,wearerLevel,primary,message,old,recipe.label(),
                    itemEligible,enchanterEligible,wearerEligible,itemReason,enchanterReason,wearerReason,permitted);
            var budget=request.contact().budget();
            var slot=state.origin().slot();
            var effects=data("oldEffects",effectRows(budget,prior,slot,progress.job()),
                    "newEffects",effectRows(budget,recipe,slot,progress.job()));
            return new Improvement(result.reply().toBuilder().putAllFields(effects.getFieldsMap()).build(),result.stock(),permitted);
        }
        var stone=goods.getPieces().get(request.option());
        if (!available(goods.getOwner(),stone) || !stone.typeId().equals("ring") || stone.craft().origin().totalBudget().signum()<=0)
            throw new IllegalArgumentException("Bewerteter Edelstein fehlt.");
        boolean remove=request.recipe().equals("removeGem");
        var limits=trades.repo.limits(goods.getBefore(),goods.getOwner().toString());
        var next=Craft.socket(goods.getBefore(),goods.getOwner().toString(),target.id(),stone.id(),remove,true,Custody.Consent.VALUABLE,limits);
        String message=remove?"Edelstein entnehmen: "+stone.craft().name():"Edelstein einsetzen: "+stone.craft().name();
        if (remove && state.extraction()==Craft.Extraction.DESTROY) message+=" · Edelstein wird zerstört.";
        return improvement(request,next,state,remove?null:stone,wearerLevel,primary,message,"","",
                true,true,true,"","","",true);
    }

    /** Show each direct effect under the release used by the actual wearer, including dormant potential. */
    private static List<Struct> effectRows(ItemBudget budget,ItemUpgrades.Recipe recipe,ItemBudget.Slot slot,
                                           Gear.Profession wearer) {
        if (recipe==null) return List.of();
        return budget.effects(recipe.origin(slot),wearer).values().entrySet().stream()
                .map(effect->data("key",effect.getKey(),"amount",effect.getValue().toPlainString())).toList();
    }

    private static Improvement improvement(Preview request,ItemStock stock,Craft.State state,ItemInstance gem,int ownerLevel,
                                          int primary,String message,String oldAddon,String newAddon,boolean itemEligible,
                                          boolean enchanterEligible,boolean wearerEligible,String itemReason,String enchanterReason,
                                          String wearerReason,boolean permitted) {
        return new Improvement(data("state","preview","message",message,"revision",Long.toString(request.revision()),
                "oldAddon",oldAddon,"newAddon",newAddon,"itemEligible",itemEligible,"enchanterEligible",enchanterEligible,
                "wearerEligible",wearerEligible,"itemReason",itemReason,"enchanterReason",enchanterReason,"wearerReason",wearerReason,
                "itemLevel",ItemUpgrades.totalLevel(state,gem),"usableItemLevel",ItemUpgrades.usableLevel(state,gem,ownerLevel,primary)),
                stock,permitted);
    }

    private static boolean available(UUID hero,ItemInstance item) {
        return item!=null && hero.toString().equals(item.owner()) && !item.equipped() && !Custody.stored(item)
                && !Custody.protectedItem(item) && item.craft()!=null && item.craft().origin()!=null && item.craft().itemLevel()!=null;
    }

    private static boolean improvementRecipe(String recipe) { return List.of("applyAddon","insertGem","removeGem").contains(recipe); }

    private static String improvementOption(Struct input,String recipe) {
        if (!improvementRecipe(recipe)) throw new IllegalArgumentException("Unbekanntes Zusatzrezept.");
        return uuid(input,recipe.equals("applyAddon")?"enchantment":"gem");
    }

    private static String uuid(Struct input,String field) {
        String value=text(input,field);
        if (!UUID.fromString(value).toString().equals(value)) throw new IllegalArgumentException("Ungültiger Schlüssel.");
        return value;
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
                    var receipt=CatalogStore.decode(row.getString(1),InventoryReceipt.class);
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
        for (var item:goods.getPieces().values()) if (goods.getOwner().toString().equals(item.owner()) && !item.equipped()
                && !Custody.protectedItem(item) && !Custody.stored(item) && !trades.repo.getEvents().reserved(item.id())) {
            if (Merchandise.material(item)) units.merge(item.typeId(),item.units(),Integer::sum);
            if (item.craft()!=null) {
                if (item.typeId().equals("hammer")) uses+=item.craft().durability();
                targets.add(data("id",item.id(),"label",Exchange.label(item)));
            }
        }
        int ore=units.getOrDefault("ore",0),wood=units.getOrDefault("wood",0),crystal=units.getOrDefault("crystal",0);
        boolean busy=active.containsKey(goods.getOwner()) || trades.busy(goods.getOwner());
        int limit=busy?0:Math.min(Math.min(ore/2,wood),uses);
        int skill=book.practice().getOrDefault("Schmiedekunst",0);
        int maximum=0;
        var copy=new Merchandise(goods.getBefore(),goods.getOwner(),goods.getEdition());
        var practice=new Trades.Book(book.practice(),book.recipes(),book.first());
        for (;maximum<Math.min(100,limit);maximum++) {
            try {
                produce(copy,practice,"white","");
                if (trades.repo.getEvents().getReserved().stream().anyMatch(id->
                        !java.util.Objects.equals(goods.getBefore().pieces().get(id),copy.getPieces().get(id)))) break;
                var next=copy.result();
                Packing.verify(goods.getBefore(),next,goods.getOwner().toString(),trades.repo.limits(next,goods.getOwner().toString()));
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
        if (org.jadv.protocol.message.Game.WORKSHOP.creates(recipe)) {
            boolean green=recipe.equals("green");
            if (!book.recipes().contains("shortsword") || book.practice().getOrDefault("Schmiedekunst",0)<(green?250:100))
                throw new IllegalArgumentException("Rezept oder Ausbildung fehlt");
            var hammer=Trades.tool(goods,"hammer");
            goods.consume("ore",2);
            goods.consume("wood",1);
            if (green) goods.consume("crystal",1);
            goods.getPieces().put(hammer.id(),hammer.crafted(hammer.craft().spend(1,0)));
            var quality=green?Craft.Quality.UNCOMMON:Craft.Quality.COMMON;
            var craft=Craft.create("sword",Gear.Profession.WARRIOR,Map.of(quality,"Kurzschwert"),quality,4,
                    new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null));
            Craft.cycle(60,600,30,Market.OFFERS.stream().noneMatch(o->o.type().equals("wood") && o.maximum()<0));
            goods.add(new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,goods.getOwner().toString(),false).crafted(craft));
            book.advance("Schmiedekunst",30);
            book.first().add("shortsword");
            return "Kurzschwert "+quality.getLabel()+" · ungebunden · 2 Erz, 1 Holz, 1 Hammerpunkt"+(green?", 1 Kristall":"");
        }
        var target=goods.getPieces().get(item);
        if (target==null || !goods.getOwner().toString().equals(target.owner()) || target.equipped() || target.craft()==null
                || Custody.stored(target) || Custody.protectedItem(target) || Craft.inserted(target))
            throw new IllegalArgumentException("Stück prüfen");
        var state=target.craft();
        switch (recipe) {
            case "repair" -> {
                if (state.durability()==state.maximum()) throw new IllegalArgumentException("Unbeschädigt");
                goods.consume("ore",1);
                goods.getPieces().put(item,target.crafted(state.repair()));
                return "Reparatur für 1 Erz";
            }
            case "enchant" -> {
                if (state.origin()!=null || !target.typeId().equals("sword") || book.practice().getOrDefault("Verzaubern",0)<100
                        || !state.enhancements().isEmpty()) throw new IllegalArgumentException("Keine freie Verzauberung");
                goods.consume("crystal",1);
                goods.getPieces().put(item,target.crafted(state.enchant(UUID.randomUUID(),new Craft.Enchantment("Kraft",1,5,0))));
                book.advance("Verzaubern",30);
                return state.quality().getLabel()+" · Kraft +5 für 1 Kristall";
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
    public Struct receipt(UUID hero,Struct input) {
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
                String recipe=text(input,"recipe");
                expected=recipe+"/"+text(input,"item")+(improvementRecipe(recipe)?"/"+improvementOption(input,recipe):"");
            }
            if (result==null || !result.order().action().equals("manage")
                    || (expected!=null ? !expected.equals(result.order().item())
                    : gathering && !result.order().item().startsWith("gather/")))
                return data("state","absent","message","Kein Abschluss gebucht. Auftrag erneut prüfen.");
            if (gathering) {
                trades.settled(hero,key,result.order().item());
            } else {
                var work=active.get(hero);
                if (work!=null && work.key.equals(key) && work.unit==index(input,"unit")
                        && result.order().item().equals(work.improvement()==null?work.recipe+"/"+work.item:work.improvement().intent()))
                    cancel(hero);
            }
            return data("state","paid","message",result.message());
        } catch (SQLException failure) {
            throw new IllegalStateException("Beleg nicht verfügbar",failure);
        }
    }
}
