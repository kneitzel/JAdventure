package org.jadv.server.content.release;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject.Kind;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jadv.protocol.message.Game;
import org.jadv.server.content.projection.AuthoredStartup;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.text;

/** Runs isolated combat reports outside the game lease and describes their evidence for the checked edition. */
public final class ReleaseFightCheck implements AutoCloseable {
    private static final String PENDING="PENDING";
    private static final String READY="READY";
    private static final String SKIPPED="SKIPPED";
    private static final String FAILED="FAILED";

    /** One worker keeps large previews from competing with ordinary simulation turns. */
    private static final ThreadPoolExecutor WORKER=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4),work->Thread.ofPlatform().daemon().name("jadventure-combat-preview").unstarted(work));

    static {
        WORKER.allowCoreThreadTimeOut(true);
    }

    /** @param state preview status @param rows authorized report rows in page order @param message status explanation */
    public record View(String state,List<Struct> rows,String message) {
        public View { rows=List.copyOf(rows); }
    }

    /** Phase 7 targets are warnings. Published value and combination limits are checked separately. */
    private static final Map<Target,Range> TARGETS=Map.of(
            new Target("HARE",1,1),new Range(3,6,0,10),
            new Target("HARE",2,1),new Range(5,10,5,20),
            new Target("RAT",1,1),new Range(4,8,5,15),
            new Target("WOLF",3,3),new Range(10,20,20,40),
            new Target("WOLF",4,3),new Range(15,25,30,55),
            new Target("ALPHA",5,5),new Range(20,35,35,65));

    private record Target(String role,int opponent,int character) {}
    private record Range(int minSeconds,int maxSeconds,int minLoss,int maxLoss) {}

    private ContentPackage.Snapshot candidate;
    private FutureTask<View> work;
    private View current;
    private boolean closed;

    private ReleaseFightCheck(ContentPackage.Snapshot candidate) {
        this.candidate=candidate;
        current=candidate==null?new View(SKIPPED,List.of(),"Die Freigabe ändert keine Kampfeingaben.")
                :new View(PENDING,List.of(),"Kampfbericht wird berechnet.");
    }

    /** @param preview immutable validated proposal @param force explicitly requested read-only report
     * @return the visit-owned report handle */
    public static ReleaseFightCheck start(WorldReleases.Preview preview,boolean force) {
        var result=new ReleaseFightCheck(preview.combatChanged() || force?preview.candidate():null);
        result.schedule();
        return result;
    }

    /** @return current report without running a simulation on the caller's thread */
    public synchronized View view() {
        if (closed) return new View(FAILED,List.of(),"Die Kampfvorschau wurde verworfen.");
        schedule();
        if (work!=null && work.isDone()) {
            try {
                current=work.get();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return new View(PENDING,List.of(),"Kampfbericht wird abgerufen.");
            } catch (ExecutionException unavailable) {
                current=new View(FAILED,List.of(),"Die Kampfsimulation konnte nicht abgeschlossen werden.");
                org.jboss.logging.Logger.getLogger(ReleaseFightCheck.class)
                        .warn("Die Kampfsimulation konnte nicht abgeschlossen werden.",unavailable.getCause());
            }
            work=null;
        }
        return current;
    }

    /** Retry scheduling until the bounded queue accepts the immutable proposal. */
    private void schedule() {
        if (candidate==null) return;
        var snapshot=candidate;
        var task=new FutureTask<>(()->{
            var startup=AuthoredStartup.load(snapshot);
            return measure(startup,snapshot.edition().fingerprint());
        });
        try {
            WORKER.execute(task);
            work=task;
            candidate=null;
            current=new View(PENDING,List.of(),"Kampfbericht wird berechnet.");
        } catch (RejectedExecutionException full) {
            current=new View(PENDING,List.of(),"Die Kampfvorschau wartet auf einen freien Rechenplatz.");
        }
    }

    @Override public synchronized void close() {
        closed=true;
        candidate=null;
        if (work!=null) {
            work.cancel(true);
            WORKER.remove(work);
            work=null;
        }
    }

    /** @param before active authoring project @param after validated proposal
     * @return whether gameplay inputs represented in the combat report have changed
     * @throws IOException if a project has unusable effective definitions */
    static boolean changed(WorldProject before,WorldProject after) throws IOException {
        return !inputs(before).equals(inputs(after));
    }

    private static ObjectNode inputs(WorldProject project) throws IOException {
        var graph=ContentGraph.check(project);
        var result=Game.JSON.createObjectNode();
        for (var definition:project.definitions()) {
            var fields=graph.effective(definition.id()).values();
            var combat=switch (definition.kind()) {
                case WORLD -> balance(project,graph,fields);
                case CLASSES -> fields(fields,"vocation","primary","secondary","start","growth");
                case NPCS -> fields(fields,"role","behavior","aggro","radius","roam","chase","range","protected",
                        "helpers","callRadius","relay","allocationPercent","directValues","footprint","loot");
                case LEVELS -> fields(fields,"areas","safeAreas");
                case SKILLS -> omit(fields,"format","id","revision","name","description","icon");
                case LOOT_TABLES -> omit(fields,"format","id","revision","name","description");
                default -> Game.JSON.createObjectNode();
            };
            if (!combat.isEmpty()) result.set(definition.id().toString(),combat);
            if (definition.kind()==Kind.CLASSES) {
                var kit=fields.path("start");
                for (String location:List.of("gear","carriedGear"))
                    for (var gear:kit.path(location)) kitItem(project,graph,result,gear.asText());
                for (var supply:kit.path("supplies")) kitItem(project,graph,result,supply.path("item").asText());
                if (kit.has("ammo")) kitItem(project,graph,result,kit.path("ammo").path("item").asText());
            }
        }
        return result;
    }

    private static ObjectNode balance(WorldProject project,ContentGraph graph,JsonNode root) {
        var link=root.path("balance");
        if (!link.isTextual()) return Game.JSON.createObjectNode();
        var definition=project.resolve(Kind.BALANCING,link.asText()).definition();
        var effective=graph.effective(definition.id()).values();
        var result=fields(effective,"combat","npcCombat","npcLevels","items","experience","weaponPractice","returnHome","spawn");
        if (result.get("items") instanceof ObjectNode item) result.set("items",omit(item,"pricePerPoint"));
        return result;
    }

    private static void kitItem(WorldProject project,ContentGraph graph,ObjectNode result,String reference) {
        var definition=project.resolve(Kind.ITEMS,reference).definition();
        var combat=omit(graph.effective(definition.id()).values(),"format","id","revision","name","description","model","sellCopper");
        result.set(definition.id().toString(),combat);
    }

    private static ObjectNode fields(ObjectNode source,String... keys) {
        var result=Game.JSON.createObjectNode();
        for (String key:keys) if (source.has(key)) result.set(key,source.get(key));
        return result;
    }

    private static ObjectNode omit(ObjectNode source,String... keys) {
        var result=source.deepCopy();
        result.remove(List.of(keys));
        return result;
    }

    /** @param directory checked authoring input @return local reproducible report with no writes to game storage
     * @throws IOException on invalid input */
    public static View offline(Path directory) throws IOException {
        var project=WorldProject.read(directory);
        var startup=AuthoredStartup.check(project);
        var inputs=project.definitions().stream().sorted(java.util.Comparator.comparing(WorldProject.Definition::path)).toList();
        var result=measure(startup,ContentPackage.checksum(Game.JSON.writeValueAsBytes(inputs)));
        var rows=new ArrayList<>(result.rows());
        rows.addAll(startup.loot().npcBudgets(startup.huntingLevels()));
        return new View(result.state(),rows,result.message());
    }

    /** @param view finished report @return stable JSON suitable for a local analysis tool */
    public static String json(View view) throws IOException {
        var result=Game.JSON.createObjectNode().put("state",view.state()).put("message",view.message());
        var rows=result.putArray("rows");
        for (var row:view.rows()) rows.add(json(row));
        return Game.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result);
    }

    private static ObjectNode json(Struct row) {
        var plain=Game.JSON.createObjectNode();
        row.getFieldsMap().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry->plain.set(entry.getKey(),json(entry.getValue())));
        return plain;
    }

    private static JsonNode json(Value value) {
        var nodes=Game.JSON.getNodeFactory();
        return switch (value.getKindCase()) {
            case STRING_VALUE -> nodes.textNode(value.getStringValue());
            case NUMBER_VALUE -> nodes.numberNode(value.getNumberValue());
            case BOOL_VALUE -> nodes.booleanNode(value.getBoolValue());
            case STRUCT_VALUE -> json(value.getStructValue());
            case LIST_VALUE -> {
                var list=nodes.arrayNode();
                for (var member:value.getListValue().getValuesList()) list.add(json(member));
                yield list;
            }
            default -> nodes.nullNode();
        };
    }

    private static View measure(AuthoredStartup startup,String fingerprint) {
        CombatReports.Result result;
        try {
            result=CombatReports.measure(startup);
        } catch (CancellationException stopped) {
            return new View(FAILED,List.of(finding("ERROR","",stopped.getMessage())),
                    "Kampfsimulation vor dem Abschluss beendet.");
        }
        var cases=new LinkedHashMap<Trial,List<CombatReports.Run>>();
        for (var run:result.runs()) cases.computeIfAbsent(Trial.of(run),key->new ArrayList<>()).add(run);
        var findings=new ArrayList<Struct>();
        var report=new ArrayList<Struct>();
        var solo=new LinkedHashMap<Match,List<Metrics>>();
        for (var entry:cases.entrySet()) {
            var key=entry.getKey();
            var runs=entry.getValue();
            var metrics=Metrics.of(runs);
            report.add(key.row(metrics));
            var first=runs.getFirst();
            if (first.party().size()==1) {
                solo.computeIfAbsent(new Match(key.scenario,key.mode,key.opponents),match->new ArrayList<>()).add(metrics);
                var opponent=first.opponents().getFirst();
                var target=new Target(opponent.role(),opponent.level(),first.party().getFirst().level());
                var range=TARGETS.get(target);
                if (range!=null) checkRange(key,metrics,range,findings);
                if (target.equals(new Target("ALPHA",5,1)) && metrics.winRate()>=0.5)
                    findings.add(finding("WARN",key.scenario,key.classes+" · Stufe 1 gewinnt "+metrics.wins
                            +" von "+metrics.runs+" Läufen gegen Alpha 5."));
            }
            if (metrics.timeouts>0) findings.add(finding("WARN",key.scenario,
                    key.classes+" · "+metrics.timeouts+" Lauf/Läufe erreichten die Zeitgrenze."));
        }
        solo.forEach((match,metrics)->checkClasses(match,metrics,findings));
        for (var missing:result.missing()) findings.add(finding("ERROR",missing.scenario(),missing.reason()));
        if (cases.isEmpty() && findings.isEmpty())
            findings.add(finding("ERROR","","Für diese Fassung fehlen auswertbare Kampfproben."));

        long warnings=findings.stream().filter(row->"WARN".equals(text(row,"severity"))).count();
        boolean failed=findings.stream().anyMatch(row->"ERROR".equals(text(row,"severity")));
        var rows=new ArrayList<Struct>();
        rows.add(data("kind","summary","fingerprint",fingerprint,"runs",result.runs().size(),"stepMillis",50,
                "warnings",warnings,"message",failed?"Kampfbelege fehlen.":"Kampfdaten aus kontrollierten Spielschritten."));
        rows.addAll(findings);
        rows.addAll(report);
        for (var row:startup.loot().huntingYields(startup.huntingLevels())) {
            rows.add(row.toBuilder().putAllFields(data("kind","yield").getFieldsMap()).build());
        }
        return new View(failed?FAILED:READY,rows,failed?"Kampfbericht enthält blockierende Befunde."
                :warnings==0?"Kampfbericht ist geprüft.":"Kampfbericht enthält Warnungen zur Prüfung.");
    }

    private record Match(String scenario,String mode,String opponents) {}

    private record Trial(String scenario,String mode,String classes,String opponents) {
        private static Trial of(CombatReports.Run run) {
            String classes=run.party().stream().map(life->life.profession().name()+" "+life.level())
                    .collect(Collectors.joining(", "));
            String opponents=run.opponents().stream().map(enemy->enemy.role()+" "+enemy.level())
                    .collect(Collectors.joining(", "));
            return new Trial(run.scenario(),run.mode().name(),classes,opponents);
        }

        private Struct row(Metrics value) {
            return data("kind","case","scenario",scenario,"mode",mode,"classes",classes,"opponents",opponents,
                    "seeds",value.seeds,"runs",value.runs,"wins",value.wins,"losses",value.losses,"timeouts",value.timeouts,
                    "winPercent",decimal(value.winRate()*100),
                    "medianSeconds",decimal(value.median),"minSeconds",decimal(value.min),"maxSeconds",decimal(value.max),
                    "minLifeLossPercent",decimal(value.minLoss),"maxLifeLossPercent",decimal(value.maxLoss),
                    "remainingLife",value.remaining,"recruited",value.recruited);
        }
    }

    private record Metrics(int runs,int wins,int losses,int timeouts,double median,double min,double max,
                           double minLoss,double maxLoss,String remaining,String seeds,int recruited) {
        private static Metrics of(List<CombatReports.Run> runs) {
            var turns=runs.stream().mapToInt(CombatReports.Run::turns).sorted().toArray();
            int half=turns.length/2;
            double median=(turns[half]+turns[(turns.length-1)/2])*0.025;
            var life=runs.stream().flatMap(run->run.party().stream()).toList();
            double minLoss=life.stream().mapToDouble(ReleaseFightCheck::lifeLoss).min().orElse(0);
            double maxLoss=life.stream().mapToDouble(ReleaseFightCheck::lifeLoss).max().orElse(0);
            var remaining=life.stream().mapToInt(CombatReports.Life::remaining).summaryStatistics();
            int wins=(int)runs.stream().filter(run->run.outcome()==CombatReports.Outcome.WIN).count();
            int losses=(int)runs.stream().filter(run->run.outcome()==CombatReports.Outcome.LOSS).count();
            String seeds=runs.stream().map(run->Long.toString(run.seed())).collect(Collectors.joining(", "));
            int recruited=runs.stream().mapToInt(CombatReports.Run::recruited).max().orElse(0);
            return new Metrics(runs.size(),wins,losses,runs.size()-wins-losses,median,turns[0]*0.05,
                    turns[turns.length-1]*0.05,minLoss,maxLoss,lifePoints(remaining.getMin())+"–"+lifePoints(remaining.getMax()),
                    seeds,recruited);
        }

        private double winRate() { return (double)wins/runs; }
    }

    private static double lifeLoss(CombatReports.Life life) {
        return 100.0*(life.maximum()-life.minimum())/life.maximum();
    }

    private static String lifePoints(int milli) { return BigDecimal.valueOf(milli,3).stripTrailingZeros().toPlainString(); }

    private static void checkRange(Trial key,Metrics value,Range range,List<Struct> findings) {
        if (value.wins<value.runs)
            findings.add(finding("WARN",key.scenario,key.classes+" · "+value.wins+" von "+value.runs
                    +" Läufen gewonnen."));
        if (value.median<range.minSeconds || value.median>range.maxSeconds)
            findings.add(finding("WARN",key.scenario,key.classes+" · Median "+decimal(value.median)
                    +" s bei einem Zielbereich von "+range.minSeconds+"–"+range.maxSeconds+" s."));
        if (value.minLoss<range.minLoss || value.maxLoss>range.maxLoss)
            findings.add(finding("WARN",key.scenario,key.classes+" · Lebensverlust "+decimal(value.minLoss)+"–"
                    +decimal(value.maxLoss)+" % bei einem Zielbereich von "+range.minLoss+"–"+range.maxLoss+" %."));
    }

    private static void checkClasses(Match key,List<Metrics> values,List<Struct> findings) {
        var seconds=values.stream().mapToDouble(Metrics::median).summaryStatistics();
        var life=values.stream().mapToDouble(Metrics::maxLoss).summaryStatistics();
        var victories=values.stream().mapToDouble(Metrics::winRate).summaryStatistics();
        if (values.size()>1 && (seconds.getMax()-seconds.getMin()>=5 || life.getMax()-life.getMin()>=15
                || victories.getMax()>victories.getMin()))
            findings.add(finding("WARN",key.scenario,key.mode+" · "+key.opponents+" · Unterschiede zwischen Klassen."
                    +" Median "+decimal(seconds.getMin())+"–"+decimal(seconds.getMax())+" s, größter Lebensverlust "
                    +decimal(life.getMin())+"–"+decimal(life.getMax())+" %, Siege "
                    +decimal(victories.getMin()*100)+"–"+decimal(victories.getMax()*100)+" %."));
    }

    private static Struct finding(String severity,String scenario,String message) {
        return data("kind","finding","severity",severity,"scenario",scenario,"message",message);
    }

    private static String decimal(double number) {
        return BigDecimal.valueOf(number).setScale(2,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
