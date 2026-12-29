package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Settlement;
import de.jadventure.world.combat.model.Damage;
import java.util.List;
import java.util.Map;

/** Stance changes, shield windows and anger budget of one fighter. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class Warrior {
    /** Training and its owner. */
    final Training school;
    /** Current stance. */
    @lombok.Getter @lombok.Setter
    private String stance="Ausgeglichen";
    /** Next legal change step. */
    @lombok.Getter @lombok.Setter
    private long change;
    /** Raised shield. */
    boolean guard;

    /** @return raised shield */
    public boolean guard() { return guard; }
    /** Next activation that can earn a fresh perfect block. */
    long next;
    /** Exclusive perfect end. */
    long perfect;

    /** @return exclusive perfect end */
    public long perfect() { return perfect; }
    /** One second of incoming rage, sliding with the simulation. */
    final Map<Long,Integer> recent=new java.util.LinkedHashMap<>();
    /** Ongoing watch. */
    @lombok.Getter @lombok.Setter
    private Body watched;
    /** Temporary interception. */
    @lombok.Getter @lombok.Setter
    private Body intercept;
    /** Forced approach. */
    @lombok.Getter @lombok.Setter
    private Body charge;
    /** Target of the armour opening. */
    @lombok.Getter @lombok.Setter
    private Body weak;
    /** Exclusive expiry of charge. */
    @lombok.Getter @lombok.Setter
    private long arrival;
    /** One active protection per recipient, detached together at the end of the turn. */
    private final java.util.Map<Body,Settlement.Link> protections=new java.util.IdentityHashMap<>();

    /** @param recipient confirmed friendly body
     * @param share redirection in basis points
     * @param tick current simulation step */
    public void protect(Body recipient,int share,long tick) {
        var link=new Settlement.Link(school.getOwner(),share,tick);
        if (protections.putIfAbsent(recipient,link)!=null) throw new IllegalStateException("Bereits geschützt");
        recipient.protect(link);
    }

    /** @param recipient friendly body
     * @return link already included in this turn */
    public boolean protects(Body recipient) { return protections.containsKey(recipient); }

    /** @param former retiring body */
    void forget(Body former) {
        var link=protections.remove(former);
        if (link!=null) former.withdraw(link);
    }

    /** Remove this turn's links, leaving the selected beneficiaries intact. */
    public void withdraw() {
        protections.forEach(Body::withdraw);
        protections.clear();
    }

    /** Current battle cry. */
    @lombok.Getter @lombok.Setter
    private String cry="";
    /** Allies present at invocation. */
    @lombok.Getter @lombok.Setter
    private List<Body> allies=List.of();
    /** Remaining healing pulses. */
    @lombok.Getter @lombok.Setter
    private int pulses;
    /** Next healing tick. */
    @lombok.Getter @lombok.Setter
    private long pulse;

    /** Withdraw protection links when the corresponding techniques become unavailable. */
    void clearProtection() {
        watched=intercept=null;
        withdraw();
    }

    /** Discard transient effects on death or path replacement. */
    public void clear() {
        clearProtection();
        guard=false;
        perfect=0;
        charge=weak=null;
        cry="";
        allies=List.of();
        pulses=0;
    }

    /** @param name requested path
     * @param minimum training gate
     * @return entitlement */
    public boolean trained(String name,int minimum) { return school.getLevel()>=minimum && school.path.equals(name); }

    /** @return permitted displacement factor for knockback */
    double push() { return trained("Verteidiger",25)?.5:1; }

    /** @return validated switch duration */
    public int switchSteps() { return trained("Waffenmeister",25)?15:20; }

    /** @return shield wall duration in seconds */
    public int wallSeconds() { return school.getLevel()>=50?8:6; }

    /** @return frenzy duration in seconds */
    public int frenzySeconds() { return school.getLevel()>=50?10:8; }

    /** @return precision critical chance */
    public int precision() { return school.getLevel()>=50?2000:1500; }

    /** @param tick authoritative step
     * @param raised next shield state */
    public void guard(long tick,boolean raised) {
        if (raised && !guard && tick>=next && school.job.equals("WARRIOR")) {
            next=tick+20;
            perfect=tick+6;
        }
        if (!raised) perfect=0;
        guard=raised;
    }

    /** @param tick current step
     * @param prevented potential blocked damage in fixed units
     * @param now real milliseconds
     * @return actual blocked damage */
    public long block(long tick,long prevented,long now) {
        if (!guard || prevented<=0) return 0;
        boolean timed=tick<perfect;
        long raw=2+Math.ceilDiv(prevented,5L*Damage.ONE);
        int cost=Math.toIntExact(Math.ceilDiv(raw*(timed?50:100)*(trained("Verteidiger",10)?85:100),10000))*1000;
        var book=school.getOwner().getBook();
        int taken=Math.min(cost,book.available("Ausdauer"));
        if (taken==0) return 0;
        book.charge("Ausdauer",taken,now);
        if (timed || trained("Verteidiger",35)) school.begin("Konter",tick,40);
        return prevented*taken/cost;
    }

    /** @param amount milli-rage
     * @param tick simulation step
     * @param incoming cap hostile grants over a rolling second */
    public void gain(int amount,long tick,boolean incoming) {
        var book=school.getOwner().getBook();
        if (!school.job.equals("WARRIOR") || !school.getOwner().alive() || amount<=0) return;
        int add=amount;
        if (stance.equals(incoming?"Defensiv":"Offensiv")) add=add*120/100;
        if (trained("Berserker",10)) add=add*120/100;
        if (incoming) {
            recent.keySet().removeIf(t->t<=tick-20);
            add=Math.min(add,25000-recent.values().stream().mapToInt(Integer::intValue).sum());
            recent.merge(tick,add,Integer::sum);
        }
        book.adjust("Wut",add,0);
    }

    /** @param tick current step
     * @param points damage before scaling in fixed units
     * @param percent credited proportion */
    public void taken(long tick,long points,int percent) {
        if (points>0) gain(Math.toIntExact(Math.min(25000,points*50*percent/school.getOwner().getBook().maximum("Leben"))),tick,true);
    }

    /** @param tick simulation step
     * @return direct harm taken in basis points */
    public int incoming(long tick) {
        int base=stance.equals("Defensiv")?9000:stance.equals("Offensiv")?10500:10000;
        int mitigation=school.has("Unüberwindbar",tick)?30:school.has("Schildwall",tick) || school.has("Zuflucht des Lichts",tick)?60:
                school.has("Schmerz ignorieren",tick)?75:100;
        return base*mitigation/100*(school.has("Verwüstung",tick)?110:100)/100*(school.has("Raserei",tick)?105:100)/100;
    }

    /** @param tick simulation step
     * @param target original recipient
     * @return weapon damage multiplier */
    public int offence(long tick,Body target) {
        int result=stance.equals("Offensiv")?11000:stance.equals("Defensiv")?9000:10000;
        if (trained("Waffenmeister",10)) result=result*110/100;
        if (trained("Berserker",10)) {
            var book=school.getOwner().getBook();
            long life=book.amount("Leben")*4L,cap=book.maximum("Leben");
            result=result*(life<=cap?110:life<=2*cap?106:life<=3*cap?103:100)/100;
        }
        if (school.has("Kampfrausch",tick)) result=result*125/100;
        if (target==weak && school.has("Schwachstelle erkennen",tick)) result=result*115/100;
        return result;
    }

    /** @return threat multiplier in basis points */
    public int threat() {
        int base=stance.equals("Defensiv")?20000:stance.equals("Offensiv")?8000:10000;
        return trained("Verteidiger",10)?base*125/100:base;
    }
}
