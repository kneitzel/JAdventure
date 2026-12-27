package de.jadventure.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server-owned training and temporary combat state. Level and path are supplied by the career ledger. */
final class Training {
    /** @param title visible action
     * @param level first available level
     * @param pool resource name
     * @param price whole units
     * @param delay real milliseconds
     * @param scope cooldown shared between variants */
    record Art(String title,int level,String pool,int price,long delay,String scope) {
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
    final Body owner;
    /** Released profession. */
    String job="";
    /** Learned active path. */
    String path="";
    /** Character level. */
    int level;
    /** Current base values. */
    List<Integer> stats=List.of(10,10,10,10,10,10);
    /** Bounded transient technique receipts. */
    final Map<UUID,String> used=new java.util.LinkedHashMap<>();
    /** Timed effects by name, exclusive step. */
    final Map<String,Long> active=new java.util.HashMap<>();
    /** Immediate activation under the world lock. */
    final Warrior warrior;
    /** Mage channel configuration. */
    final Mage mage=new Mage(this);
    /** Priest prayers. */
    final Priest priest=new Priest(this);
    /** Personal rogue resources and attack phases. */
    final Rogue rogue=new Rogue(this);
    /** Holy actions and blessings. */
    final Paladin paladin=new Paladin(this);
    /** Resting since this step. */
    long resting=-1;
    /** Earliest action step. */
    long ready;

    /** @param owner controlling actor */
    Training(Body owner) { this.owner=owner; warrior=new Warrior(this); }

    /**
     * Ends skills tied to an actor before removing that incarnation.
     * @param retired departed player or replaced NPC
     */
    void forget(Body retired) {
        if (warrior.weak==retired) {
            warrior.weak=null;
            active.remove("Schwachstelle erkennen");
        }
        if (rogue.marked==retired) {
            rogue.marked=null;
            active.remove("Waldläufermarke");
        }
        if (paladin.marked==retired) {
            paladin.marked=null;
            active.remove("Urteilsmarke");
        }
        if (warrior.charge==retired) warrior.charge=null;
        if (warrior.watched==retired) warrior.watched=null;
        if (warrior.intercept==retired) warrior.intercept=null;
        warrior.recipients.remove(retired);
        if (paladin.bridge==retired) paladin.bridge=null;
        if (paladin.bond==retired) paladin.bond=null;
    }

    /** @param name ability
     * @param tick current step
     * @return active before the exclusive end */
    boolean has(String name,long tick) { return active.getOrDefault(name,0L)>tick; }

    /** @param name technique
     * @param tick current step
     * @param steps duration */
    void begin(String name,long tick,int steps) { active.put(name,tick+steps); }

    /** @param job released profession
     * @param level current level
     * @param path trained path
     * @param stats base attributes */
    void load(String job,int level,String path,List<Integer> stats) {
        if (level<10) path="";
        if (this.job.equals("WARRIOR") && level<this.level) {
            for (var art:warrior.arts()) if (art.level()>level && active.remove(art.title())!=null
                    && art.title().equals("Letztes Aufgebot"))
                owner.book.maximum("Leben",50+10*stats.get(2),true);
            if (level<40) warrior.weak=null;
            if (level<15) warrior.clearProtection();
            if (level<10) {
                active.remove("Ruf");
                warrior.pulses=0;
            }
            if (level<5) warrior.charge=null;
        }
        if (!this.job.equals(job)) {
            active.remove("Weihe");
            paladin.ground=null;
        }
        if (!this.path.equals(path) || !this.job.equals(job)) {
            active.remove("Konzentrationsübung");
            active.remove("Schildwall");
            active.remove("Raserei");
            active.remove("Kampfrausch");
            warrior.clear();
            paladin.marked=null;
        }
        if (level<15 || !this.path.equals(path) || !this.job.equals(job)) {
            paladin.bridge=null;
            active.remove("Lichtbrücke");
            active.remove("Schutzgelöbnis");
            rogue.marked=null;
            active.remove("Waldläufermarke");
        }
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
    List<Art> arts() {
        return switch (job) {
            case "WARRIOR" -> warrior.arts();
            case "MAGE" -> mage.arts();
            case "PRIEST" -> priest.arts();
            case "ROGUE" -> rogue.arts();
            case "PALADIN" -> paladin.arts();
            default -> List.of();
        };
    }

    /** @param art authorised action
     * @param tick current tick
     * @return whole units rounded up */
    int cost(Art art,long tick) {
        return art.level>=15 && has("Konzentrationsübung",tick) && core(art)?
                Math.ceilDiv(art.price,2):art.price;
    }

    /** @param art authorised action
     * @return level fifteen technique or one of its variants */
    boolean core(Art art) { return core(art.scope); }

    /** @param scope shared payment key including discounted and faster variants
     * @return whether the key belongs to the selected specialisation */
    boolean core(String scope) {
        return level>=15 && scope.equals(switch (path) {
            case "Assassine" -> "Giftklinge";
            case "Duellant" -> "Riposte";
            case "Waldläufer" -> "Waldläufermarke";
            case "Feuermagier" -> "Flammenstoß";
            case "Frostmagier" -> "Eislanze";
            case "Arkanist" -> "Arkane Welle";
            case "Heiler" -> "Heilwelle";
            case "Bewahrer" -> "Zuflucht";
            case "Schattenpriester" -> "Seelenband";
            case "Beschützer" -> "Schutzgelöbnis";
            case "Lichtbringer" -> "Lichtbrücke";
            default -> "";
        });
    }

    /** @param art validated action
     * @param key session receipt
     * @param tick current step
     * @param now real time */
    void pay(Art art,UUID key,long tick,long now) {
        checkPayment(art,tick,now);
        owner.book.spend(art.scope,art.pool,cost(art,tick)*1000,art.delay,now);
        if (core(art)) active.remove("Konzentrationsübung");
        ready=tick+1;
        remember(key,art.title);
    }

    /** Check before a synchronous inventory commit under the same world lock.
     * @param art chosen technique
     * @param tick current step
     * @param now transaction instant */
    void checkPayment(Art art,long tick,long now) {
        if (tick<ready || owner.book.pending()!=null || owner.spells.active() || !owner.alive())
            throw new IllegalArgumentException("Technik gesperrt");
        owner.book.checkSpend(art.scope,art.pool,cost(art,tick)*1000,now);
    }

    /** @param key invocation identifier
     * @param name exact offered choice */
    void remember(UUID key,String name) {
        if (used.size()>=256) used.remove(used.keySet().iterator().next());
        used.put(key,name);
    }
}
