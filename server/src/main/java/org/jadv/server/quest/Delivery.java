package org.jadv.server.quest;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.reward.Rewards;
import org.jadv.server.social.Factions;
import org.jadv.server.social.Justice;
import org.jadv.server.trade.Merchandise;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.quest.Quests.*;

/** Delivery, final choice and material receipt share one database transaction. */
public final class Delivery {
    /** First daily assignment. */
    static final String DAILY="eicheln";
    /** One UTC day. */
    public static final long DAY=86400000;
    /** No state outside the ledger. */
    private Delivery() {}

    /** Find the next UTC midnight for a daily attempt.
     * @param at event instant
     * @return exclusive UTC deadline */
    static long midnight(long at) { return Math.multiplyExact(Math.addExact(Math.floorDiv(at,DAY),1),DAY); }

    /** Bind a protected item to its owner and quest attempt.
     * @param type mandatory material
     * @param run personal origin
     * @param edition current material release
     * @return new piece */
    static ItemInstance piece(String type,Run run,long edition) {
        return new ItemInstance(UUID.randomUUID().toString(),type,null,null,run.hero().toString(),false,
                new Packing.Lot(edition,1,"run/"+run.id())).guarded(new Custody.Guard(false,true,false,null));
    }

    /** Reserve the letter for personal collection.
     * @param c decision transaction
     * @param chosen confirmed story
     * @throws SQLException on conflicting identity */
    static void letter(Connection c,Run chosen) throws SQLException {
        Rewards.reserve(c,chosen.hero(),new Rewards.Claim(piece("letter",chosen,CatalogStore.current(c)),0));
    }

    /** Check the speaker required for this particular village action.
     * @param story requested definition
     * @param mode requested action
     * @param farmer whether the farmer is available
     * @param smith whether the smith is available
     * @return whether the specific action has a reachable contact */
    public static boolean contact(String story,String mode,boolean farmer,boolean smith) {
        if (story.equals(Conversations.FARM)) return switch (mode) {
            case "deliver" -> smith;
            case "help" -> farmer;
            case "coins","potion" -> farmer || smith;
            default -> false;
        };
        return farmer && Set.of(DAILY,Adventure.WATCH,Adventure.HOME).contains(story);
    }

    /** Settle a request once and return the recorded response on replay.
     * @param service server
     * @param hero verified owner
     * @param request private command
     * @param now effective time
     * @return original or new receipt */
    public static Struct respond(Accounts service,UUID hero,Struct request,long now) {
        String mode=text(request,"mode");
        String story=text(request,"story");
        UUID key=UUID.fromString(text(request,"key"));
        String expected=text(request,"run");
        String revision=request.containsFields("revision")?text(request,"revision"):"";
        var order=order(hero,key,story,mode,expected,revision);
        try {
            return service.getTalks().getDb().transaction(c->{
                var old=ItemLedger.load(c);
                var prior=ItemActions.find(c,hero,order.request());
                if (prior!=null) return outcome(key,prior.match(order).message());
                var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
                var run=open(c,hero,story);
                String message;
                if (mode.equals("adventure")) message=Adventure.take(c,hero,story,key);
                else if (mode.equals("daily") && story.equals(DAILY)) {
                    if (run!=null && run.status()==Status.ACTIVE && now>=run.deadline()) expire(c,run,goods);
                    long end=midnight(now);
                    if (completed(c,hero,DAILY,end)) throw new IllegalArgumentException("Heute erledigt");
                    if (find(c,DAILY,0)==null) publish(c,new Definition(DAILY,1,"Eicheln für die Pflanzung","acorns",
                            Map.of("acorns",new Phase("Drei neue Eicheln abgeben",Map.of("DELIVER:acorn",3),1,Map.of())),20,true));
                    accept(c,hero,story,key,Conditions.Status.PASSED,end);
                    message="Tagesauftrag angenommen";
                } else {
                    if (run==null || !run.id().toString().equals(expected)
                            || !revision.isEmpty() && !Long.toString(run.revision()).equals(revision))
                        throw new IllegalArgumentException("Durchlauf geändert");
                    // JADV-121 fixes entitlement at delivery. A later choice cannot expire it.
                    if (run.status()==Status.READY) {
                        message=complete(c,run,mode,now);
                        release(run,goods);
                    }
                    else if (run.deadline()>0 && now>=run.deadline()) {
                        expire(c,run,goods);
                        message="Frist abgelaufen, nichts verbraucht";
                    } else message=advance(c,goods,run,mode,key,now);
                }
                var next=goods.result();
                ItemActions.apply(c,old,next,order,now,message,service.getPossessions().getEvents(),service.getPossessions().limits(next,hero.toString()));
                return outcome(key,message);
            });
        } catch (SQLException failure) { throw new IllegalStateException("Abgabe nicht bestätigt",failure); }
        finally { service.getPossessions().invalidate(); }
    }

    /** Read a delivery receipt by its original action and run without changing either.
     * @param service selected database
     * @param hero authenticated visitor
     * @param request original delivery fields
     * @return verified original booking or absence
     * @throws IllegalArgumentException if the original command identity differs
     * @throws IllegalStateException on a failed lookup
     */
    public static Struct receipt(Accounts service,UUID hero,Struct request) {
        var key=UUID.fromString(text(request,"key"));
        var order=order(hero,key,text(request,"story"),text(request,"mode"),text(request,"run"),
                request.containsFields("revision")?text(request,"revision"):"");
        try {
            return service.transactions().transaction(c->{
                var prior=ItemActions.find(c,hero,order.request());
                return prior==null?data("state","absent","key",key.toString(),"message","Kein Aufgabenbeleg.")
                        :outcome(key,prior.match(order).message());
            });
        } catch (SQLException failure) { throw new IllegalStateException("Aufgabenbeleg nicht verfügbar",failure); }
    }

    /** Bind an item-ledger receipt to the exact quest action.
     * @param hero authenticated visitor
     * @param key original order identity
     * @param story story identifier
     * @param mode original operation
     * @param run chosen run or empty on acceptance
     * @param revision exact offered run revision, or empty for a legacy request or acceptance
     * @return order matching only this action
     */
    private static InventoryOrder order(UUID hero,UUID key,String story,String mode,String run,String revision) {
        return new InventoryOrder(hero,"delivery-"+key,"manage",story+"/"+mode+"/"+run
                +(revision.isEmpty()?"":"/"+revision),-1);
    }

    /** @param key echo of the original request
     * @param message historical result
     * @return confirmed response */
    private static Struct outcome(UUID key,String message) {
        return data("state","done","key",key.toString(),"message",message);
    }

    /** Fail the expired attempt and remove its quest protection.
     * @param c active transaction
     * @param run expired attempt
     * @param goods retained pieces become disposable
     * @throws SQLException on write failure */
    private static void expire(Connection c,Run run,Merchandise goods) throws SQLException {
        save(c,run.end(Status.FAILED));
        release(run,goods);
    }

    /** Release obsolete quest guards without removing independent locks.
     * @param run finished attempt
     * @param goods release even surplus banked pieces from older attempts */
    private static void release(Run run,Merchandise goods) {
        if (!run.definition().id().equals(DAILY)) return;
        goods.getPieces().replaceAll((id,item)->{
            var guard=item.guard();
            if (guard==null || !guard.quest() || !run.hero().toString().equals(item.owner())
                    || !item.typeId().equals("acorn") || item.lot()==null
                    || !item.lot().properties().equals("run/"+run.id())) return item;
            return item.guarded(guard.locked() || guard.trading()
                    ?new Custody.Guard(guard.locked(),false,guard.trading(),guard.floor()):null);
        });
    }

    /** Apply collection, visits or a handover to the active quest.
     * @param c owning transaction
     * @param goods inventory proposal
     * @param run original objective
     * @param mode verified interaction
     * @param key cause
     * @param now delivery instant
     * @return receipt
     * @throws SQLException on persistence failure */
    private static String advance(Connection c,Merchandise goods,Run run,String mode,UUID key,long now) throws SQLException {
        var hero=run.hero();
        boolean daily=run.definition().id().equals(DAILY);
        String type=daily?"acorn":"letter";
        var owned=goods.getPieces().values().stream().filter(p->hero.toString().equals(p.owner())
                && p.typeId().equals(type) && p.lot()!=null
                && p.lot().properties().equals("run/"+run.id())).sorted(java.util.Comparator.comparing(ItemInstance::id)).toList();
        if (daily && mode.equals("gather")) {
            if (owned.stream().mapToInt(ItemInstance::units).sum()+run.count("DELIVER:acorn")>=3)
                throw new IllegalArgumentException("Genug Eicheln");
            goods.add(piece(type,run,goods.getEdition()));
            return "Eichel dieses Durchlaufs gefunden";
        }
        if (mode.equals("return") && run.phase().equals("return")) {
            Objectives.apply(c,Set.of(hero),new Objectives.Event(key,Objectives.Kind.VISIT,"return",1,now));
            return "Rückkehr bestätigt";
        }
        if (mode.equals("help") && run.phase().equals("mill")) {
            Objectives.apply(c,Set.of(hero),new Objectives.Event(key,Objectives.Kind.VISIT,"help",1,now));
            return "Hilfe geholt";
        }
        var carried=owned.stream().filter(p->!Custody.stored(p)).toList();
        if (!mode.equals("deliver") || carried.isEmpty() || !run.current().tasks().containsKey("DELIVER:"+type)
                && !(run.definition().edition()<3 && type.equals("letter") && run.current().tasks().containsKey("letter")))
            throw new IllegalArgumentException("Passendes Stück fehlt");
        int units=0;
        for (var item:carried) {
            goods.getPieces().remove(item.id());
            units+=item.units();
        }
        Objectives.apply(c,Set.of(hero),new Objectives.Event(key,Objectives.Kind.DELIVER,type,units,now));
        return "Abgegeben · "+units;
    }

    /** Issue the selected reward in the transaction that finishes the quest.
     * @param c settlement transaction
     * @param run earned entitlement
     * @param mode selected award
     * @param now server time
     * @return receipt
     * @throws SQLException on booking failure */
    private static String complete(Connection c,Run run,String mode,long now) throws SQLException {
        if (!Set.of("coins","potion").contains(mode)) throw new IllegalArgumentException("Lohn wählen");
        var hero=run.hero();
        save(c,run.end(Status.DONE));
        var growth=Progress.read(c,hero);
        if (growth!=null) {
            long xp=run.definition().id().equals(DAILY)?25L*growth.level():100;
            Progress.award(c,hero,run.id(),new Progress.Grant(xp,Progress.DEFAULT,"",0));
        }
        if (mode.equals("coins")) Rewards.money(c,hero,run.definition().copper());
        else {
            var gift=new ItemInstance(UUID.randomUUID().toString(),"potion",null,null,hero.toString(),false,
                    new Packing.Lot(CatalogStore.current(c),1,"standard"));
            Rewards.reserve(c,hero,new Rewards.Claim(gift,0));
        }
        if (run.definition().id().equals(DAILY)) Justice.earn(c,run.id(),now);
        Factions.apply(c,hero,run.id(),new Factions.Action("quest",Map.of("dorf",run.definition().id().equals(DAILY)?20:75),"",""),now);
        return "Abgeschlossen · "+(mode.equals("coins")?run.definition().copper()+" Kupfer":"Heiltrank in Abholung");
    }
}
