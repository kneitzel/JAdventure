package de.jadventure.world.combat.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per-combatant resource ledger. Amounts in thousandths, regeneration in basis points per second. */
public final class Abilities {
    /** @param amount current amount
     * @param maximum cap
     * @param rest numerator retained across simulation steps
     * @param peaceful regeneration outside combat
     * @param fighting regeneration in combat
     * @param delay milliseconds after spending
     * @param resume earliest regeneration instant */
    public record Pool(int amount,int maximum,long rest,int peaceful,int fighting,int delay,long resume) {
        /** Require valid balances and bounded rates. */
        public Pool {
            if (amount<0 || maximum<amount || maximum<=0 || rest<0 || rest>=200000
                    || Math.min(peaceful,fighting)<0 || Math.max(peaceful,fighting)>10000 || delay<0)
                throw new IllegalArgumentException("Ungültiger Vorrat");
        }

        /** @param now spend or interruption instant
         * @return first regeneration time, saturated at the final clock value */
        private long deadline(long now) { return now>Long.MAX_VALUE-delay?Long.MAX_VALUE:now+delay; }

        /** @param delta change including hostile drains
         * @param now real time
         * @return bounded new balance */
        Pool adjust(int delta,long now) {
            int value=Math.clamp((long)amount+delta,0,maximum);
            return new Pool(value,maximum,value==maximum?0:rest,peaceful,fighting,delay,delta<0?deadline(now):resume);
        }

        /** @param now real time
         * @param combat current combat status
         * @param steps eligible simulation steps
         * @return fixed-point regenerated balance */
        Pool recover(long now,boolean combat,long steps) {
            int rate=combat?fighting:peaceful;
            if (amount==maximum || now<resume || steps<=0 || rate==0) return this;
            long total=rest+(long)maximum*rate*Math.min(200000,steps);
            int next=(int)Math.min(maximum,amount+total/200000);
            return new Pool(next,maximum,next==maximum?0:total%200000,peaceful,fighting,delay,resume);
        }
    }

    /** @param source stable origin
     * @param name ability identifier shared between ranks
     * @param rank exact chosen rank
     * @param passive automatic grant
     * @param costs resource, reagent and charge balances
     * @param scope cooldown key shared across participating sources
     * @param cooldown real milliseconds
     * @param sacrifice allow life to reach zero */
    public record Grant(String source,String name,int rank,boolean passive,Map<String,Integer> costs,
                        String scope,long cooldown,boolean sacrifice) {
        /** Freeze the declared cost list. */
        public Grant {
            costs=Map.copyOf(costs);
            if (source.isBlank() || name.isBlank() || rank<=0 || scope.isBlank() || cooldown<0
                    || costs.values().stream().anyMatch(value->value<=0)) throw new IllegalArgumentException("Ungültiger Rang");
        }

        /** @return exact selection */
        public String key() { return source+"/"+name+"/"+rank; }
    }

    /** @param kind exact blessing
     * @param until exclusive UTC expiry */
    public record Gift(String kind,long until) {}

    /** Active blessings by caster. */
    private final Map<UUID,Gift> gifts=new LinkedHashMap<>();

    /** @param source caster
     * @param gift replaces the previous gift from that caster */
    public void bless(UUID source,Gift gift) { gifts.put(source,gift); }

    /** @param now real time */
    public void expireGifts(long now) { gifts.values().removeIf(gift->gift.until()<=now); }

    /** @return active and pending gifts in application order */
    public java.util.Collection<Gift> gifts() { return java.util.Collections.unmodifiableCollection(gifts.values()); }


    /** @param pools persisted resources
     * @param learned permanent grants
     * @param deadlines real-time cooldowns
     * @param saved time of checkpoint
     * @param safe allow offline recovery
     * @param revival committed life transitions
     * @param gifts blessings by caster */
    public record State(Map<String,Pool> pools,List<Grant> learned,Map<String,Long> deadlines,long saved,boolean safe,Revival.Saved revival,Map<UUID,Gift> gifts) {
        /** Snapshot independently of transient sources. */
        public State {
            pools=Map.copyOf(pools);
            learned=List.copyOf(learned);
            deadlines=Map.copyOf(deadlines);
            gifts=gifts==null?Map.of():Map.copyOf(gifts);
        }
    }

    /** @param request unique cast
     * @param grant immutable source and rank
     * @param release earliest release step */
    public record Cast(UUID request,Grant grant,long release) {}

    /** Current life, separate from ordinary recovery. */
    @lombok.Getter
    private Revival life=new Revival(null);

    /** @return transition and offer state */
    public Revival life() { return life; }

    /** Current balances. */
    private final Map<String,Pool> pools=new LinkedHashMap<>();
    /** Current learned ranks. */
    private final Map<String,Grant> learned=new LinkedHashMap<>();
    /** Current temporary sources. */
    private final Map<String,Grant> loans=new LinkedHashMap<>();
    /** @param scope shared action
     * @param until end of an already paid channel deadline */
    public void deadline(String scope,long until) { deadlines.merge(scope,until,Math::max); }

    /** @param scope shared ability deadline @param now ledger clock @return whether its cooldown ended */
    public boolean ready(String scope,long now) { return deadlines.getOrDefault(scope,0L)<=now; }

    /** Private ephemeral spell definition while casting. */
    @lombok.Getter @lombok.Setter
    private Grant technique;
    /** UTC gates. */
    private final Map<String,Long> deadlines=new LinkedHashMap<>();
    /** Temporary resource bindings by effect. */
    private final Map<String,Integer> bound=new LinkedHashMap<>();
    /** Outstanding reservation. */
    private Cast cast;

    /** @param constitution permanent constitution
     * @param intelligence permanent intelligence
     * @param wisdom permanent wisdom
     * @param strength permanent strength */
    public Abilities(int constitution,int intelligence,int wisdom,int strength) {
        resource("Leben",50+10*constitution,100,0,5000);
        resource("Mana",20+8*intelligence+2*wisdom,200,50,2000);
        resource("Ausdauer",50+5*constitution+2*strength,1000,500,1000);
    }

    /** @return primary class resource */
    public String primary() {
        return pools.containsKey("Wut")?"Wut":pools.containsKey("Energie")?"Energie":"Mana";
    }

    /** @param warrior true for rage, false for energy */
    public void physical(boolean warrior) {
        pools.remove("Mana");
        bound.clear();
        learned.values().removeIf(g->g.costs.containsKey("Mana"));
        if (warrior) {
            pools.remove("Energie");
            pools.remove("Kombopunkte");
        } else pools.remove("Wut");
        if (warrior) pools.putIfAbsent("Wut",new Pool(0,100000,0,0,0,0,0));
        else {
            pools.putIfAbsent("Energie",new Pool(100000,100000,0,1000,1000,0,0));
            pools.putIfAbsent("Kombopunkte",new Pool(0,5000,0,0,0,0,0));
        }
        if (cast!=null && (!cast.grant.equals(find(cast.grant.key())) || !funded(cast.grant))) cancel();
    }

    /** @param scope shared technique timer
     * @param key currency
     * @param cost thousandths
     * @param cooldown real milliseconds
     * @param now server clock
     * @throws IllegalArgumentException for negative cooldowns or rejected charges
     * @throws ArithmeticException if the deadline overflows */
    public void spend(String scope,String key,int cost,long cooldown,long now) {
        if (cooldown<0) throw new IllegalArgumentException("Negative Abklingzeit");
        long deadline=Math.addExact(now,cooldown);
        checkSpend(scope,key,cost,now);
        if (cost!=0) charge(key,cost,now);
        if (cooldown>0) deadlines.put(scope,deadline);
    }

    /** @param scope shared timer
     * @param key currency
     * @param cost thousandths
     * @param now transaction instant */
    public void checkSpend(String scope,String key,int cost,long now) {
        if (deadlines.getOrDefault(scope,0L)>now || cost<0 || !pools.containsKey(key) || cost>available(key))
            throw new IllegalArgumentException("Technik noch nicht bereit oder Vorrat fehlt");
    }

    /** @param key pool identifier
     * @param max whole units
     * @param normal peaceful rate
     * @param combat combat rate
     * @param delay delay in milliseconds */
    public void resource(String key,int max,int normal,int combat,int delay) {
        int amount=Math.multiplyExact(max,1000);
        if (pools.putIfAbsent(key,new Pool(amount,amount,0,normal,combat,delay,0))!=null)
            throw new IllegalArgumentException("Doppelter Vorrat");
    }

    /** @param state durable values
     * @param now real time at login */
    public Abilities(State state,long now) {
        life=new Revival(state.revival);
        state.gifts.forEach((key,g)->{ if (g.until>now) gifts.put(key,g); });
        state.learned.forEach(this::learn);
        if (state.pools.get("Leben").amount==0 && life.saved().death()==null) {
            life.fall(now-10000);
            life.confirmed();
        }
        state.deadlines.forEach((key,end)->{ if (end>now) deadlines.put(key,end); });
        state.pools.forEach((key,p)->pools.put(key,state.safe && state.pools.get("Leben").amount>0 && life.saved().death()==null?
                p.recover(now,false,(now-Math.max(state.saved,p.resume))/50):p));
        if (pools.containsKey("Kombopunkte")) adjust("Kombopunkte",-5000,now);
        if (pools.containsKey("Wut")) adjust("Wut",-(int)Math.min(100000,Math.max(0,now-state.saved)*5),now);
    }

    /** @param now checkpoint time
     * @param safe explicitly safe logout
     * @return durable subset */
    public State save(long now,boolean safe) {
        return new State(pools,List.copyOf(learned.values()),deadlines,now,safe,life.saved(),gifts);
    }

    /** @param grant learned rank */
    public void learn(Grant grant) { learned.put(grant.key(),grant); }

    /** @param grants rebuilt from the current equipment and effects */
    public void borrow(List<Grant> grants) {
        loans.clear();
        for (var grant:grants) loans.put(grant.key(),grant);
        if (cast!=null && !cast.grant.equals(find(cast.grant.key()))) cancel();
    }

    /** @return live sources in stable order */
    public List<Grant> grants() {
        var all=new ArrayList<>(learned.values());
        all.addAll(loans.values());
        all.sort(Comparator.comparing(Grant::name).thenComparingInt(Grant::rank).thenComparing(Grant::source));
        return List.copyOf(all);
    }

    /** @param key exact grant
     * @return current definition or null */
    public Grant find(String key) {
        if (technique!=null && technique.key().equals(key)) return technique;
        return learned.getOrDefault(key,loans.get(key));
    }

    /** @param key resource
     * @return maximum in thousandths */
    public int maximum(String key) { return pools.get(key).maximum; }

    /** Restore the ordinary resources of the same creature at its confirmed home.
     * @param now current resource ledger time
     */
    public void restoreAtHome(long now) {
        cancel();
        deadlines.clear();
        gifts.clear();
        for (String key:List.of("Leben","Mana","Ausdauer")) {
            if (pools.containsKey(key)) adjust(key,maximum(key)-amount(key),now);
        }
    }

    /** @param key permanent pool
     * @param units new maximum in whole points
     * @param combat retain absolute amount, otherwise preserve proportion rounding down */
    public void maximum(String key,int units,boolean combat) {
        var p=pools.get(key);
        int limit=Math.multiplyExact(units,1000);
        if (p.maximum==limit) return;
        int next=combat?Math.min(limit,p.amount):(int)((long)limit*p.amount/p.maximum);
        if (key.equals("Leben") && p.amount>0) next=Math.max(1,next);
        pools.put(key,new Pool(next,limit,0,p.peaceful,p.fighting,p.delay,p.resume));
    }

    /** @param key resource affected by a simultaneous expense and recovery
     * @param now real time */
    public void delay(String key,long now) {
        var p=pools.get(key);
        pools.put(key,new Pool(p.amount,p.maximum,p.rest,p.peaceful,p.fighting,p.delay,p.deadline(now)));
    }

    /** @param key resource name
     * @return current balance */
    public int amount(String key) { return pools.get(key).amount; }

    /** @param key resource
     * @return free balance for optional spending */
    public int available(String key) {
        return (int)Math.max(0,balance(key)-(cast==null?0:cast.grant.costs.getOrDefault(key,0)));
    }

    /** @param key pool name
     * @return signed balance after bindings and before cast costs */
    private long balance(String key) {
        return amount(key)-(key.equals("Mana")?bound.values().stream().mapToLong(Integer::longValue).sum():0L);
    }

    /** @param effect unique ongoing effect
     * @param amount reserved mana, zero to release */
    public void bind(String effect,int amount) {
        if (amount==0) { bound.remove(effect); return; }
        long other=bound.values().stream().mapToLong(Integer::longValue).sum()-bound.getOrDefault(effect,0);
        long reserved=cast==null?0:cast.grant.costs.getOrDefault("Mana",0);
        if (!pools.containsKey("Mana") || amount<0 || amount+other+reserved>amount("Mana"))
            throw new IllegalArgumentException("Mana gebunden");
        bound.put(effect,amount);
    }

    /** @param key resource
     * @param delta signed change, including hostile loss
     * @param now real time */
    public void adjust(String key,int delta,long now) {
        pools.put(key,pools.get(key).adjust(delta,now));
        if (cast!=null && !funded(cast.grant)) cancel();
    }

    /** @param now UTC milliseconds
     * @param combat current combat status */
    public void step(long now,boolean combat) {
        step(now,combat,10000);
    }

    /** @param now UTC milliseconds
     * @param combat current combat status
     * @param stamina basis points of ordinary recovery */
    public void step(long now,boolean combat,int stamina) {
        step(now,combat,stamina,10000);
    }

    /** @param now real milliseconds
     * @param combat effective state
     * @param stamina stamina multiplier
     * @param mana mana multiplier */
    public void step(long now,boolean combat,int stamina,int mana) {
        if (Math.min(stamina,mana)<0 || Math.max(stamina,mana)>100000)
            throw new IllegalArgumentException("Regeneration außerhalb 0–1000 %");
        if (amount("Leben")>0) pools.replaceAll((key,p)->{
            int rate=key.equals("Ausdauer")?stamina:key.equals("Mana")?mana:10000;
            if (rate==10000 || p.amount==p.maximum || now<p.resume) return p.recover(now,combat,1);
            long total=p.rest+(long)p.maximum*(combat?p.fighting:p.peaceful)*rate/10000;
            int value=(int)Math.min(p.maximum,p.amount+total/200000);
            return new Pool(value,p.maximum,value==p.maximum?0:total%200000,p.peaceful,p.fighting,p.delay,p.resume);
        });
        if (pools.containsKey("Wut") && (!combat || amount("Leben")==0))
            adjust("Wut",amount("Leben")==0?-amount("Wut"):-250,now);
        if (pools.containsKey("Kombopunkte") && (!combat || amount("Leben")==0)) adjust("Kombopunkte",-5000,now);
        deadlines.values().removeIf(t->t<=now);
    }

    /** @param grant selected source
     * @return sufficient resources after compulsory life reserve */
    private boolean funded(Grant grant) {
        return grant.costs.entrySet().stream().allMatch(e->pools.containsKey(e.getKey())
                && balance(e.getKey())
                -e.getValue()>=(e.getKey().equals("Leben") && !grant.sacrifice?1000:0));
    }

    /** @param request original intention
     * @param key exact selection
     * @param now UTC milliseconds
     * @param release earliest step */
    public void prepare(UUID request,String key,long now,long release) {
        if (cast!=null && cast.request.equals(request) && cast.grant.key().equals(key)) return;
        var grant=find(key);
        if (grant==null || grant.passive || cast!=null || deadlines.getOrDefault(grant.scope,0L)>now || !funded(grant))
            throw new IllegalArgumentException("Quelle, Vorrat oder Abklingzeit prüfen");
        cast=new Cast(request,grant,release);
    }

    /** @return current reservation or null */
    public Cast pending() { return cast; }

    /** Release the whole reservation. */
    public void cancel() { cast=null; }

    /** @param tick simulation step
     * @param now UTC milliseconds
     * @return released grant or null if awaiting or interrupted */
    public Grant release(long tick,long now) {
        if (cast==null || cast.release>tick) return null;
        var grant=cast.grant;
        long deadline=Math.addExact(now,grant.cooldown);
        cancel();
        if (!grant.equals(find(grant.key())) || deadlines.getOrDefault(grant.scope,0L)>now || !funded(grant)) return null;
        grant.costs.forEach((key,value)->charge(key,value,now));
        deadlines.put(grant.scope,deadline);
        return grant;
    }

    /** Committed costs by pool over this runtime ledger's lifetime, independent of regeneration. */
    private final Map<String,Long> charges=new LinkedHashMap<>();

    /** @param key resource name
     * @return cumulative paid cost in thousandths */
    public long charged(String key) { return charges.getOrDefault(key,0L); }

    /** @param key resource name
     * @param cost validated cost in thousandths
     * @param now ledger clock */
    public void charge(String key,int cost,long now) {
        if (cost<0 || cost>amount(key)) throw new IllegalArgumentException("Kosten");
        adjust(key,-cost,now);
        charges.merge(key,(long)cost,Long::sum);
    }
}
