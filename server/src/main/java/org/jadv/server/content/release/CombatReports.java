package org.jadv.server.content.release;

import de.jadventure.world.content.ClassGrowth;
import de.jadventure.world.balance.CombatTrial;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.Gear.Profession;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.character.Classes;
import org.jadv.server.character.Progress;
import org.jadv.server.content.projection.AuthoredStartup;

/** Produces raw repeatable combat measurements using checked, detached authoring content. */
final class CombatReports {
    /** Approved warning-reference pairings are identified independently of localized names. */
    private static final List<Match> REFERENCES=List.of(
            new Match("hare-1-vs-1","HARE",1,1),new Match("hare-2-vs-1","HARE",2,1),
            new Match("rat-1-vs-1","RAT",1,1),new Match("wolf-3-vs-3","WOLF",3,3),
            new Match("wolf-4-vs-3","WOLF",4,3),new Match("alpha-5-vs-5","ALPHA",5,5),
            new Match("alpha-5-vs-1","ALPHA",5,1));
    /** Three published repeat streams, shared by every class for each primary scenario. */
    private static final List<Long> SEEDS=List.of(92L,271L,753173L);
    /** One real elapsed-time allowance across all isolated battles, including their preparation. */
    private static final long MAX_NANOS=TimeUnit.SECONDS.toNanos(60);
    /** Controlled human body using the account-world dimensions and sight settings. */
    private static final Race REFERENCE_BODY=new Race("human","Mensch","",180,43,100,100,"human",true);
    /** Location of the lead enemy in the common reference arena. */
    private static final Point LEAD=new Point(24,24);

    /** Distinguish the approaches and equipment origins represented by each measurement. */
    enum Mode {
        /** Individual of published level and full-budget reference equipment. */ REFERENCE,
        /** Character in the verified ordinary issued starter kit. */ STARTER,
        /** Solo character against a caller with potential allies. */ PACK,
        /** Several actual characters fighting together. */ GROUP
    }

    /** Encounter decision obtained from ordinary live combat. */
    enum Outcome {
        /** The roster defeated all enabled opponents. */ WIN,
        /** The entire roster fell. */ LOSS,
        /** The fixed trial duration elapsed first. */ TIMEOUT
    }

    /** @param profession effective class @param level fixed trained level @param maximum opening health capacity
     * @param minimum lowest health observed at a turn boundary @param remaining last health, all in milli-health units */
    record Life(Profession profession,int level,int maximum,int minimum,int remaining) {}

    /** @param role effective authored enemy role @param level exact generated level tested */
    record Opponent(String role,int level) {}

    /** @param scenario stable case name @param mode controlled equipment and team layout
     * @param party actual fighter observations @param opponents enemy roles and levels in encounter order
     * @param seed reproducible combat stream @param turns counted 50-ms steps @param outcome termination result
     * @param recruited largest number of allies actually notified in one call */
    record Run(String scenario,Mode mode,List<Life> party,List<Opponent> opponents,long seed,int turns,Outcome outcome,
               int recruited) {
        /** Freeze reported row inputs. */
        Run { party=List.copyOf(party); opponents=List.copyOf(opponents); }
    }

    /** @param scenario case without sufficient published data @param mode intended equipment and team layout
     * @param role expected opponent role @param level required opponent level, zero for an edition-wide issue
     * @param reason specific reproducible cause */
    record Missing(String scenario,Mode mode,String role,int level,String reason) {}

    /** @param fingerprint exact checked world projection @param runs stable ordered fight rows @param missing unavailable inputs */
    record Result(String fingerprint,List<Run> runs,List<Missing> missing) {
        /** The asynchronous reader receives an independent, immutable result. */
        Result { runs=List.copyOf(runs); missing=List.copyOf(missing); }
    }

    /** @param scenario stable warning case @param role effective role @param enemy exact enemy level @param fighter character level */
    private record Match(String scenario,String role,int enemy,int fighter) {}

    /** @param kind exact realized encounter behaviour and budget @param level fixed realized level */
    private record Subject(Population.Kind kind,int level) {}

    /** @param profession configured fighting class @param level actual progression level */
    private record Member(Profession profession,int level) {}

    /** @param scenario stable case name @param mode controlled approach and roster
     * @param enemies exact realized encounter values @param roster ordered fighter inputs @param seeds recorded streams */
    private record Encounter(String scenario,Mode mode,List<Subject> enemies,List<Member> roster,List<Long> seeds) {}

    /** Immutable checked input selected for the whole report. */
    private final AuthoredStartup startup;
    /** Checks elapsed real time independently of the fixed in-game measurements. */
    private final Runnable timeBudget;
    /** Observations accumulated in the defined scenario, class and seed order. */
    private final List<Run> runs=new ArrayList<>();
    /** Declared holes isolated from the successful measurements. */
    private final List<Missing> missing=new ArrayList<>();

    /** @param startup checked world projection from the candidate package @param timeBudget shared entire-report allowance */
    private CombatReports(AuthoredStartup startup,Runnable timeBudget) {
        this.startup=startup;
        this.timeBudget=timeBudget;
    }

    /** Run the entire detached matrix without account, release or persistent inventory work.
     * @param startup checked package projection
     * @return replayable primary, starter, coverage and group measurements
     * @throws CancellationException when interrupted */
    static Result measure(AuthoredStartup startup) { return measure(startup,System::nanoTime); }

    /** @param startup checked package projection @param elapsedNanos monotonic source of elapsed real time
     * @return reproducible complete measurements if the work fits in the shared allowance
     * @throws CancellationException on interruption or after the 60-second allowance */
    static Result measure(AuthoredStartup startup,LongSupplier elapsedNanos) {
        long start=elapsedNanos.getAsLong();
        Runnable budget=()->{
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("Prüfkampf abgebrochen.");
            if (elapsedNanos.getAsLong()-start>=MAX_NANOS)
                throw new CancellationException("Zeitbudget für Prüfkämpfe erschöpft.");
        };
        return new CombatReports(startup,budget).measure();
    }

    /** @return combined encounters and explicit omissions in stable reporting order */
    private Result measure() {
        timeBudget.run();
        var subjects=subjects();
        var measured=new LinkedHashSet<Subject>();
        for (var match:REFERENCES) {
            var subject=subject(subjects,match.role(),match.enemy());
            if (subject==null) {
                missing.add(new Missing(match.scenario(),Mode.REFERENCE,match.role(),match.enemy(),"Veröffentlichte Gegnerstufe fehlt."));
            } else {
                solo(match.scenario(),Mode.REFERENCE,List.of(subject),match.fighter(),SEEDS);
                measured.add(subject);
            }
        }
        authoredCoverage(subjects,measured);
        var hare=subject(subjects,"HARE",1);
        if (hare==null) missing.add(new Missing("starter-hare-1",Mode.STARTER,"HARE",1,"Veröffentlichte Gegnerstufe fehlt."));
        else solo("starter-hare-1",Mode.STARTER,List.of(hare),1,List.of(SEEDS.getFirst()));
        var wolf=subject(subjects,"WOLF",3);
        var alpha=subject(subjects,"ALPHA",5);
        if (alpha==null) missing.add(new Missing("starter-alpha-5-vs-1",Mode.STARTER,"ALPHA",5,
                "Veröffentlichte Gegnerstufe fehlt."));
        else solo("starter-alpha-5-vs-1",Mode.STARTER,List.of(alpha),1,List.of(SEEDS.getFirst()));
        pack("wolf-pack-3","WOLF",3,wolf,wolf);
        pack("alpha-pack-5","ALPHA",5,alpha,wolf);
        if (alpha==null) missing.add(new Missing("group-alpha-5",Mode.GROUP,"ALPHA",5,"Veröffentlichte Gegnerstufe fehlt."));
        else {
            var roster=new ArrayList<Member>();
            for (var profession:Profession.values()) roster.add(new Member(profession,5));
            encounter(new Encounter("group-alpha-5",Mode.GROUP,List.of(alpha),roster,List.of(SEEDS.getFirst())));
        }
        timeBudget.run();
        return new Result(startup.fingerprint(),runs,missing);
    }

    /** @return distinct realized combat definitions and every level permitted by placements in the reviewed edition */
    private List<Subject> subjects() {
        var result=new LinkedHashSet<Subject>();
        for (var area:startup.huntingLevels()) for (var placement:area.population()) {
            if (placement.kind().protectedBody()) continue;
            for (var level:placement.levels()) result.add(new Subject(placement.kind(),level.level()));
        }
        return List.copyOf(result);
    }

    /** @param subjects ordered actual NPC projections @param role canonical role @param level requested stage
     * @return the first exact published match, or null when the formation is unavailable */
    private static Subject subject(List<Subject> subjects,String role,int level) {
        return subjects.stream().filter(candidate->candidate.level()==level && candidate.kind().role().equals(role))
                .findFirst().orElse(null);
    }

    /** @param subjects all ordered realized values @param already primary cases that already exercise this exact configuration */
    private void authoredCoverage(List<Subject> subjects,LinkedHashSet<Subject> already) {
        var variants=new LinkedHashMap<String,Integer>();
        for (var subject:subjects) {
            var key="coverage/"+subject.kind().blueprint()+"/"+subject.level();
            int variant=variants.merge(key,1,Integer::sum);
            if (already.contains(subject)) continue;
            int level=Math.min(subject.level(),Progress.DEFAULT.cap());
            solo(key+"/"+variant,Mode.REFERENCE,List.of(subject),level,List.of(SEEDS.getFirst()));
        }
    }

    /** @param scenario stable case name @param mode measured equipment and encounter
     * @param enemies released opponent selection @param level actual character level @param seeds trial streams */
    private void solo(String scenario,Mode mode,List<Subject> enemies,int level,List<Long> seeds) {
        for (var profession:Profession.values()) encounter(new Encounter(scenario,mode,enemies,
                List.of(new Member(profession,level)),seeds));
    }

    /** @param scenario stable named pack @param role expected caller role @param level lead and character level
     * @param lead published ordinary caller @param helper available published wolf */
    private void pack(String scenario,String role,int level,Subject lead,Subject helper) {
        if (lead==null || helper==null) {
            missing.add(new Missing(scenario,Mode.PACK,role,level,"Veröffentlichter Rudelführer oder Wolf fehlt."));
            return;
        }
        // Supply exactly one more available ally than the nominal reference call, to expose an accidental extra call.
        int candidates=role.equals("ALPHA")?3:2;
        var enemies=new ArrayList<Subject>();
        enemies.add(lead);
        for (int i=0;i<candidates;i++) enemies.add(helper);
        solo(scenario,Mode.PACK,enemies,level,List.of(SEEDS.getFirst()));
    }

    /** @param encounter exact tactical selection and seeds to execute */
    private void encounter(Encounter encounter) {
        timeBudget.run();
        var lead=encounter.enemies().getFirst();
        try {
            var foes=slots(encounter);
            var actors=fighters(encounter);
            var opponents=encounter.enemies().stream().map(enemy->new Opponent(role(enemy),enemy.level())).toList();
            for (long seed:encounter.seeds()) {
                var result=CombatTrial.run(new CombatTrial.Scenario(actors,foes,startup.itemBudget(),startup.combatLevels(),
                        startup.weaponPractice(),startup.homeRecovery(),encounter.mode()==Mode.PACK,seed,CombatTrial.MAX_TURNS),
                        timeBudget);
                var lives=new ArrayList<Life>();
                for (int i=0;i<encounter.roster().size();i++) {
                    var member=encounter.roster().get(i);
                    var life=result.life().get(i);
                    lives.add(new Life(member.profession(),member.level(),life.maximum(),life.minimum(),life.remaining()));
                }
                runs.add(new Run(encounter.scenario(),encounter.mode(),lives,opponents,seed,result.turns(),
                        Outcome.valueOf(result.outcome().name()),result.recruited()));
            }
        } catch (IllegalArgumentException unavailable) {
            missing.add(new Missing(encounter.scenario(),encounter.mode(),role(lead),lead.level(),unavailable.getMessage()));
        }
    }

    /** @param subject resolved ordinary enemy
     * @return role, or stable fallback for a blueprint without a registered animal role */
    private static String role(Subject subject) {
        return subject.kind().role().isEmpty()?"NPC":subject.kind().role();
    }

    /** @param encounter selected fighters and relative engagement layout
     * @return independent character configurations that create fresh resources for each stream */
    private List<CombatTrial.Fighter> fighters(Encounter encounter) {
        double radius=encounter.enemies().getFirst().kind().footprint();
        double startDistance=encounter.mode()==Mode.PACK
                ?Math.min(11,Math.max(radius+1.3,encounter.enemies().getFirst().kind().aggroRange()-.35))
                :Math.max(1.2,radius+.63);
        var result=new ArrayList<CombatTrial.Fighter>();
        for (int i=0;i<encounter.roster().size();i++) {
            var member=encounter.roster().get(i);
            var vocation=Vocation.HUMAN.stream().filter(candidate->candidate.family().equals(member.profession().name()))
                    .findFirst().orElseThrow();
            var kit=startup.kit(vocation.key());
            if (kit==null || encounter.mode()!=Mode.STARTER && startup.itemBudget()==null) {
                throw new IllegalArgumentException("Bewertete Prüfausrüstung fehlt für "+member.profession()+".");
            }
            var id=new UUID(36,i+1L);
            var ids=java.util.stream.LongStream.iterate(1,value->value+1).iterator();
            long ownerPart=i+1L;
            Supplier<UUID> itemIds=()->new UUID(ownerPart,ids.nextLong());
            var stock=encounter.mode()==Mode.STARTER?kit.issue(id,1,itemIds):kit.reference(id,member.level(),startup.itemBudget(),itemIds);
            var state=progress(member,kit.growth());
            Point position=new Point(LEAD.x()-startDistance,LEAD.y()+(i-(encounter.roster().size()-1)/2.0)*1.10);
            var hero=new Hero(id,member.profession().name(),REFERENCE_BODY.id(),vocation.key());
            result.add(new CombatTrial.Fighter(hero,REFERENCE_BODY,position,90,member.level(),state.stats(),state.practice(),stock,
                    ()->resources(state)));
        }
        return List.copyOf(result);
    }

    /** @param member actual class and reference level @param growth effective class profile @return ordinary progress and initial weapon mastery */
    private static Progress.State progress(Member member,ClassGrowth growth) {
        var base=Classes.initialProgress(member.profession(),growth);
        long level=member.level();
        long experience=Progress.DEFAULT.unit()*level*(level-1)/2;
        return base.advance(experience,Progress.DEFAULT);
    }

    /** @param state same progression used for admission @return fresh class resource balances */
    private static Abilities resources(Progress.State state) {
        var numbers=state.stats();
        var book=new Abilities(numbers.get(2),numbers.get(3),numbers.get(4),numbers.getFirst());
        state.resize(book,false);
        return book;
    }

    /** @param encounter measured registered opponent values and tactical placement order
     * @return exact prepared opponents without gameplay respawns during this single fight */
    private static List<Population.Slot> slots(Encounter encounter) {
        var result=new ArrayList<Population.Slot>();
        var lead=encounter.enemies().getFirst();
        double call=lead.kind().callRadius();
        for (int i=0;i<encounter.enemies().size();i++) {
            var opponent=encounter.enemies().get(i);
            double separation=Math.max(lead.kind().footprint()+opponent.kind().footprint()+.1,call*.72);
            double across=(i-2)*Math.max(lead.kind().footprint()+opponent.kind().footprint()+.1,call*.45);
            Point point=i==0?LEAD:new Point(LEAD.x()+separation,LEAD.y()+across);
            result.add(new Population.Slot("opponent-"+i,0,opponent.kind(),point,270.0,0,
                    List.of(new Population.LevelWeight(opponent.level(),1)),0,0,false,null,null));
        }
        return List.copyOf(result);
    }
}
