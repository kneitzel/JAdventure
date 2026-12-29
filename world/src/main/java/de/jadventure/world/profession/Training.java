package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server-owned training and temporary combat state. Level and path are supplied by the career ledger. */
public final class Training {
    /** Recover the personal training of a participant in an account simulation.
     * @param participant body returned by combat settlement
     * @return the same training used when selecting the action */
    public static Training of(Body participant) {
        if (participant instanceof TrainedBody actor) return actor.getTraining();
        throw new IllegalArgumentException("Figur ohne Ausbildung");
    }

    /** @param title visible action
     * @param level first available level
     * @param pool resource name
     * @param price whole units
     * @param delay real milliseconds
     * @param scope cooldown shared between variants */
    public record Art(String title,int level,String pool,int price,long delay,String scope) {
        /** @param title unique name
         * @param level minimum level
         * @param pool currency
         * @param price whole cost
         * @param seconds ordinary deadline */
        Art(String title,int level,String pool,int price,int seconds) {
            this(title,level,pool,price,seconds*1000L,title);
        }

        /** @param suffix variant label
         * @param minimum training requirement
         * @param cost price percentage
         * @param time deadline percentage
         * @return mutually exclusive option */
        Art variant(String suffix,int minimum,int cost,int time) {
            return new Art(title+suffix,minimum,pool,Math.ceilDiv(price*cost,100),delay*time/100,scope);
        }
    }

    /** Active fighter. */
    @lombok.Getter
    private final Body owner;
    /** Released profession. */
    String job="";
    /** The shared family definition, absent before class selection. */
    private ClassProfile profile;

    /** @param title exact ability
     * @return configured rank of the current profession or null */
    ClassProfile.Rank rank(String title) { return profile==null?null:profile.rank(title); }

    /** @return released profession */
    public String job() { return job; }
    /** Learned active path. */
    String path="";

    /** @return learned active path */
    public String path() { return path; }
    /** Character level. */
    @lombok.Getter @lombok.Setter
    private int level;
    /** Current base values. */
    List<Integer> stats=List.of(10,10,10,10,10,10);

    /** @return current base values */
    public List<Integer> stats() { return stats; }
    /** Bounded transient technique receipts. */
    private final Map<UUID,String> used=new java.util.LinkedHashMap<>();
    /** Timed effects by name, exclusive step. */
    private final Map<String,Long> active=new java.util.HashMap<>();
    /** @param request session receipt
     * @return recorded technique or null when unseen */
    public String previous(UUID request) { return used.get(request); }

    /** @param name temporary effect
     * @return present, including expired effects awaiting cleanup */
    public boolean tracked(String name) { return active.containsKey(name); }

    /** @param name effect to end */
    public void end(String name) { active.remove(name); }

    /** Discard transient effects on a new life. */
    public void clearEffects() { active.clear(); }

    /** @param visitor receives each effect and its deadline */
    public void effects(java.util.function.BiConsumer<String,Long> visitor) { active.forEach(visitor); }

    /** @param name restored effect
     * @param deadline absolute simulation step */
    public void restore(String name,long deadline) { active.put(name,deadline); }

    /** Immediate activation under the world lock. */
    @lombok.Getter
    private final Warrior warrior;
    /** Mage channel configuration. */
    @lombok.Getter
    private final Mage mage=new Mage(this);
    /** Shared healing and prayer preparation. */
    @lombok.Getter
    private final Prayer prayer=new Prayer(this);
    /** Base healing proficiency. */
    @lombok.Getter @lombok.Setter
    private int healing=15;
    /** Immutable choices for the last observed learning gates. */
    private Choices choices;

    /** A training change invalidates both display order and authorization together. */
    private record Choices(String job,String path,int level,int healing,int fire,List<Art> arts,Map<String,Art> index) {
        /** @param state current character
         * @return all gates match */
        boolean matches(Training state) {
            return level==state.level && healing==state.healing && fire==state.mage.getFire()
                    && job.equals(state.job) && path.equals(state.path);
        }
    }
    /** Personal rogue resources and attack phases. */
    @lombok.Getter
    private final Rogue rogue=new Rogue(this);
    /** Holy actions and blessings. */
    @lombok.Getter
    private final Paladin paladin=new Paladin(this);
    /** Resting since this step. */
    @lombok.Getter @lombok.Setter
    private long resting=-1;
    /** Earliest action step. */
    long ready;

    /** @return earliest action step */
    public long ready() { return ready; }

    /** @param owner controlling actor */
    public Training(Body owner) { this.owner=owner; warrior=new Warrior(this); }

    /**
     * Ends skills tied to an actor before removing that incarnation.
     * @param retired departed player or replaced NPC
     */
    public void forget(Body retired) {
        if (warrior.getWeak()==retired) {
            warrior.setWeak(null);
            active.remove("Schwachstelle erkennen");
        }
        if (rogue.getMarked()==retired) {
            rogue.setMarked(null);
            active.remove("Waldläufermarke");
        }
        if (paladin.getMarked()==retired) {
            paladin.setMarked(null);
            active.remove("Urteilsmarke");
        }
        if (warrior.getCharge()==retired) warrior.setCharge(null);
        if (warrior.getWatched()==retired) warrior.setWatched(null);
        if (warrior.getIntercept()==retired) warrior.setIntercept(null);
        warrior.forget(retired);
        if (paladin.getBridge()==retired) paladin.setBridge(null);
        if (paladin.getBond()==retired) paladin.setBond(null);
    }

    /** @param name ability
     * @param tick current step
     * @return active before the exclusive end */
    public boolean has(String name,long tick) { return active.getOrDefault(name,0L)>tick; }

    /** @param name technique
     * @param tick current step
     * @param steps duration */
    public void begin(String name,long tick,int steps) { active.put(name,tick+steps); }

    /** @param job released profession
     * @param level current level
     * @param path trained path
     * @param stats base attributes */
    public void load(String job,int level,String path,List<Integer> stats) {
        var selected=job.isEmpty()?null:ClassProfile.of(job);
        if (level<10) path="";
        if (this.job.equals("WARRIOR") && level<this.level) {
            for (var art:arts()) if (art.level()>level && active.remove(art.title())!=null
                    && art.title().equals("Letztes Aufgebot"))
                owner.getBook().maximum("Leben",50+10*stats.get(2),true);
            if (level<40) warrior.setWeak(null);
            if (level<15) warrior.clearProtection();
            if (level<10) {
                active.remove("Ruf");
                warrior.setPulses(0);
            }
            if (level<5) warrior.setCharge(null);
        }
        if (!this.job.equals(job)) {
            active.remove("Weihe");
            paladin.setGround(null);
        }
        if (!this.path.equals(path) || !this.job.equals(job)) {
            active.remove("Konzentrationsübung");
            active.remove("Schildwall");
            active.remove("Raserei");
            active.remove("Kampfrausch");
            warrior.clear();
            paladin.setMarked(null);
        }
        if (level<15 || !this.path.equals(path) || !this.job.equals(job)) {
            paladin.setBridge(null);
            active.remove("Lichtbrücke");
            active.remove("Schutzgelöbnis");
            rogue.setMarked(null);
            active.remove("Waldläufermarke");
        }
        profile=selected;
        this.job=job;
        this.level=level;
        this.path=path;
        this.stats=List.copyOf(stats);
    }

    /** @param core level fifteen ability
     * @return unlocked variants with common deadlines */
    List<Art> variants(Art core) {
        if (path.isEmpty() || level<15) return List.of();
        var result=new ArrayList<Art>();
        int rate=level>=45?95:100;
        var base=core.variant("",15,100,rate);
        result.add(base);
        if (level>=20) result.add(base.variant(" · sparsam",20,80,120));
        if (level>=30) result.add(new Art("Erholung",30,"Ausdauer",0,60));
        if (level>=35) result.add(base.variant(" · schnell",35,120,85));
        if (level>=40) result.add(new Art("Konzentrationsübung",40,"Ausdauer",0,120));
        return result;
    }

    /** @return currently learned active choices */
    public List<Art> arts() {
        return choices().arts;
    }

    /** @param title requested technique
     * @return the same choice offered to the player */
    public Art requireArt(String title) {
        var choice=choices().index.get(title);
        if (choice==null) throw new IllegalArgumentException("Nicht gelernt");
        return choice;
    }

    /** @return current list and index, recomputed only when the gates change */
    private Choices choices() {
        if (choices==null || !choices.matches(this)) {
            var learned=profile==null?List.<Art>of():profile.learned(this);
            var index=new java.util.HashMap<String,Art>();
            for (var art:learned) if (index.put(art.title,art)!=null) throw new IllegalStateException(art.title);
            choices=new Choices(job,path,level,healing,mage.getFire(),learned,Map.copyOf(index));
        }
        return choices;
    }

    /** @param art authorised action
     * @param tick current tick
     * @return resource and fixed-point price for a prepared technique */
    Map<String,Integer> reservation(Art art,long tick) {
        int amount=cost(art,tick)*1000;
        return amount==0?Map.of():Map.of(art.pool(),amount);
    }

    /** @param art authorised action
     * @param tick current tick
     * @return whole units rounded up */
    public int cost(Art art,long tick) {
        return art.level>=15 && has("Konzentrationsübung",tick) && core(art)?
                Math.ceilDiv(art.price,2):art.price;
    }

    /** @param art authorised action
     * @return level fifteen technique or one of its variants */
    boolean core(Art art) { return core(art.scope); }

    /** @param scope shared payment key including discounted and faster variants
     * @return whether the key belongs to the selected specialisation */
    public boolean core(String scope) {
        return level>=15 && profile!=null && profile.core(path,scope);
    }

    /** @param art validated action
     * @param key session receipt
     * @param tick current step
     * @param now real time */
    public void pay(Art art,UUID key,long tick,long now) {
        checkPayment(art,tick,now);
        owner.getBook().spend(art.scope,art.pool,cost(art,tick)*1000,art.delay,now);
        if (core(art)) active.remove("Konzentrationsübung");
        ready=tick+1;
        remember(key,art.title);
    }

    /** Check before a synchronous inventory commit under the same world lock.
     * @param art chosen technique
     * @param tick current step
     * @param now transaction instant */
    public void checkPayment(Art art,long tick,long now) {
        if (tick<ready || owner.getBook().pending()!=null || owner.getSpells().active() || !owner.alive())
            throw new IllegalArgumentException("Technik gesperrt");
        owner.getBook().checkSpend(art.scope,art.pool,cost(art,tick)*1000,now);
    }

    /** @param key invocation identifier
     * @param name exact offered choice */
    public void remember(UUID key,String name) {
        if (used.size()>=256) used.remove(used.keySet().iterator().next());
        used.put(key,name);
    }
}
