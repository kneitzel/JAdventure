package de.jadventure.world;

import de.jadventure.world.Training.Art;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stance changes, shield windows and anger budget of one fighter. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Warrior {
    /** Training and its owner. */
    final Training school;
    /** Current stance. */
    String stance="Ausgeglichen";
    /** Next legal change step. */
    long change;
    /** Raised shield. */
    boolean guard;
    /** Next activation that can earn a fresh perfect block. */
    long next;
    /** Exclusive perfect end. */
    long perfect;
    /** One second of incoming rage, sliding with the simulation. */
    final Map<Long,Integer> recent=new java.util.LinkedHashMap<>();
    /** Ongoing watch. */
    Body watched;
    /** Temporary interception. */
    Body intercept;
    /** Forced approach. */
    Body charge;
    /** Target of the armour opening. */
    Body weak;
    /** Exclusive expiry of charge. */
    long arrival;
    /** Contributions that must be removed before the next simultaneous resolution. */
    final List<Settlement.Link> links=new ArrayList<>();
    /** Recipients of this warrior's contributions. */
    final List<Body> recipients=new ArrayList<>();
    /** Current battle cry. */
    String cry="";
    /** Allies present at invocation. */
    List<Body> allies=List.of();
    /** Remaining healing pulses. */
    int pulses;
    /** Next healing tick. */
    long pulse;

    /** Withdraw protection links when the corresponding techniques become unavailable. */
    void clearProtection() {
        watched=intercept=null;
        for (var body:recipients) body.links.removeIf(link->link.protector()==school.owner && links.contains(link));
        recipients.clear();
        links.clear();
    }

    /** Discard transient effects on death or path replacement. */
    void clear() {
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
    boolean trained(String name,int minimum) { return school.level>=minimum && school.path.equals(name); }

    /** @param name technique
     * @param level first level
     * @param cost signed cost, negative indicates stamina
     * @param seconds cooldown
     * @return action template */
    private static Art art(String name,int level,int cost,int seconds) {
        return new Art(name,level,cost<0?"Ausdauer":"Wut",Math.abs(cost),seconds);
    }

    /** @return permitted displacement factor for knockback */
    double push() { return trained("Verteidiger",25)?.5:1; }

    /** @return validated switch duration */
    int switchSteps() { return trained("Waffenmeister",25)?15:20; }

    /** @return relative core technique deadline */
    int deadline() { return school.level>=45?95:100; }

    /** @return shield wall duration in seconds */
    int wallSeconds() { return school.level>=50?8:6; }

    /** @return frenzy duration in seconds */
    int frenzySeconds() { return school.level>=50?10:8; }

    /** @return precision critical chance */
    int precision() { return school.level>=50?2000:1500; }

    /** Initial curriculum. */
    private static final List<Art> BASIC=List.of(
            art("Deckung",1,0,0),art("Schwerer Schlag",1,-15,3),
            art("Offensiv",1,0,0),art("Defensiv",1,0,0),art("Ausgeglichen",1,0,0),
            art("Kampfschrei",2,-10,30),art("Wuchtschlag",3,20,4),art("Provokation",4,0,8),
            art("Sturmangriff",5,-20,15),art("Schildstoß",6,-15,12),art("Rundumschlag",7,25,8),
            art("Gegenangriff",8,10,3),art("Entwaffnen",9,20,30),art("Schlachtruf",10,10,0),
            art("Verteidigungsruf",10,10,0),art("Durchhalteruf",10,10,0),art("Kniesehnenhieb",12,-15,10),
            art("Abfangen",15,20,30),art("Bewachen",15,0,0),art("Hinrichten",20,35,8),
            art("Unbeugsamkeit",25,20,90),art("Letztes Aufgebot",30,20,90),art("Zweite Luft",10,25,90),
            art("Weiter Hieb",10,15,5),art("Speerstoß",15,15,5),art("Bodenerschütterung",20,25,15));

    /** @return distinct available actions including the warrior-specific milestones */
    List<Art> arts() {
        var list=new ArrayList<>(BASIC);
        switch (school.path) {
            case "Verteidiger" -> list.addAll(List.of(art("Schildwall",15,20,60),art("Herausforderungsruf",20,30,60),
                    art("Unüberwindbar",40,30,120)));
            case "Waffenmeister" -> list.addAll(List.of(art("Präzisionsschlag",15,20,8),art("Rüstungsspalter",20,20,12),
                    art("Meisterparade",30,-15,12),art("Klingenwirbel",35,30,15),art("Schwachstelle erkennen",40,20,60)));
            case "Berserker" -> list.addAll(List.of(art("Raserei",15,25,45),art("Doppelschlag",20,20,6),
                    art("Schmerz ignorieren",25,20,60),art("Verwüstung",30,30,10),art("Unaufhaltsam",35,15,45),
                    art("Kampfrausch",40,30,120)));
            default -> { }
        }
        // The profession replaces common training at levels 20 through 40.
        list.removeIf(a->a.level()>school.level);
        list.replaceAll(a->Set.of("Schildwall","Präzisionsschlag","Raserei").contains(a.title())?
                a.variant("",15,100,deadline()):a);
        return list;
    }

    /** @param tick authoritative step
     * @param raised next shield state */
    void guard(long tick,boolean raised) {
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
    long block(long tick,long prevented,long now) {
        if (!guard || prevented<=0) return 0;
        boolean timed=tick<perfect;
        long raw=2+Math.ceilDiv(prevented,5L*Damage.ONE);
        int cost=Math.toIntExact(Math.ceilDiv(raw*(timed?50:100)*(trained("Verteidiger",10)?85:100),10000))*1000;
        var book=school.owner.book;
        int taken=Math.min(cost,book.available("Ausdauer"));
        if (taken==0) return 0;
        book.charge("Ausdauer",taken,now);
        if (timed || trained("Verteidiger",35)) school.begin("Konter",tick,40);
        return prevented*taken/cost;
    }

    /** @param amount milli-rage
     * @param tick simulation step
     * @param incoming cap hostile grants over a rolling second */
    void gain(int amount,long tick,boolean incoming) {
        var book=school.owner.book;
        if (!school.job.equals("WARRIOR") || !school.owner.alive() || amount<=0) return;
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
    void taken(long tick,long points,int percent) {
        if (points>0) gain(Math.toIntExact(Math.min(25000,points*50*percent/school.owner.book.maximum("Leben"))),tick,true);
    }

    /** @param tick simulation step
     * @return direct harm taken in basis points */
    int incoming(long tick) {
        int base=stance.equals("Defensiv")?9000:stance.equals("Offensiv")?10500:10000;
        int mitigation=school.has("Unüberwindbar",tick)?30:school.has("Schildwall",tick) || school.has("Zuflucht des Lichts",tick)?60:
                school.has("Schmerz ignorieren",tick)?75:100;
        return base*mitigation/100*(school.has("Verwüstung",tick)?110:100)/100*(school.has("Raserei",tick)?105:100)/100;
    }

    /** @param tick simulation step
     * @param target original recipient
     * @return weapon damage multiplier */
    int offence(long tick,Body target) {
        int result=stance.equals("Offensiv")?11000:stance.equals("Defensiv")?9000:10000;
        if (trained("Waffenmeister",10)) result=result*110/100;
        if (trained("Berserker",10)) {
            var book=school.owner.book;
            long life=book.amount("Leben")*4L,cap=book.maximum("Leben");
            result=result*(life<=cap?110:life<=2*cap?106:life<=3*cap?103:100)/100;
        }
        if (school.has("Kampfrausch",tick)) result=result*125/100;
        if (target==weak && school.has("Schwachstelle erkennen",tick)) result=result*115/100;
        return result;
    }

    /** @return threat multiplier in basis points */
    int threat() {
        int base=stance.equals("Defensiv")?20000:stance.equals("Offensiv")?8000:10000;
        return trained("Verteidiger",10)?base*125/100:base;
    }
}
