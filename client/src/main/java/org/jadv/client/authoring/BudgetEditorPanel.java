package org.jadv.client.authoring;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.AuthoringBalance;
import de.jadventure.world.content.authoring.WorldDocuments;
import de.jadventure.world.inventory.ItemBudget;
import java.awt.Color;
import java.awt.Graphics2D;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolPaint;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.message.Game;

import static org.jadv.client.authoring.ProjectEditorWorkspace.clipped;

/** Structured balancing controls and scoped reports for the current offline draft. */
final class BudgetEditorPanel {
    private static final String STOCK_PATH="balance-stock-path";
    private static final String BLOCK_FACTOR="balance-block-factor";
    private static final String SHARE="balance-share:";
    private static final String LOCK="balance-lock:";
    private static final String SECTION="balance-section:";
    private static final String BLOCK_POINTER="/items/blockPointsPerBudgetUnit";
    private static final BigDecimal FULL=BigDecimal.valueOf(100);
    private static final ItemBudget.Origin REFERENCE=new ItemBudget.Origin(new UUID(0,1),1,ItemBudget.Slot.SHIELD,
            BigDecimal.valueOf(40),Map.of("primaryAttribute",BigDecimal.valueOf(20),"blockChance",BigDecimal.valueOf(20)));

    private final WorldDocuments project;
    private final ItemBudget baseline;
    private final Map<UUID,HashSet<String>> locked=new HashMap<>();
    private UUID selected;
    private int scroll;
    private String section="shares";
    private String status="";
    private Box bounds,track;
    private Integer pointer;
    private String stamp;
    private ContentGraph graph;
    private JsonNode stock;
    private Simulation report;
    private Thread worker;
    private volatile Simulation completed;

    BudgetEditorPanel(WorldDocuments project) throws IOException {
        this.project=project;
        baseline=ContentGraph.check(WorldProject.read(project.root())).itemBudget();
    }

    static boolean supports(WorldProject.Kind kind) {
        return kind==WorldProject.Kind.BALANCING || kind==WorldProject.Kind.ITEMS || kind==WorldProject.Kind.NPCS;
    }

    void open(UUID id,Map<String,EntryField> fields) {
        selected=id;
        scroll=0;
        var definition=project.document(id).orElseThrow();
        section=definition.kind()==WorldProject.Kind.BALANCING?"classes":"shares";
        fields.computeIfAbsent(STOCK_PATH,key->new EntryField(false,4_096));
        fields.computeIfAbsent(BLOCK_FACTOR,key->new EntryField(false,80)).value(
                definition.data().at(BLOCK_POINTER).asText());
        status="";
    }

    boolean shows(UUID id) { return selected!=null && selected.equals(id); }

    void hide() { selected=null; cancelDrag(); }

    void invalidate(Map<String,EntryField> fields) {
        graph=null;
        stamp=null;
        if (selected!=null && fields.containsKey(BLOCK_FACTOR))
            fields.get(BLOCK_FACTOR).value(project.document(selected).map(value->value.data().at(BLOCK_POINTER).asText()).orElse(""));
    }

    void close() {
        if (worker!=null) worker.interrupt();
    }

    String status() { return status; }

    boolean poll() {
        var result=completed;
        if (result==null) return false;
        completed=null;
        worker=null;
        report=result;
        status=result.message;
        return true;
    }

    boolean wheel(int x,int y,int amount) {
        if (bounds==null || !bounds.contains(x,y)) return false;
        scroll=Math.max(0,scroll-3*amount);
        return true;
    }

    boolean press(String control,Box region,int x) {
        if (!control.startsWith(SHARE)) return false;
        track=region;
        motion(x);
        return true;
    }

    boolean motion(int x) {
        if (track==null) return false;
        pointer=Math.max(track.x(),Math.min(track.x()+track.width(),x));
        return true;
    }

    void cancelDrag() { track=null; pointer=null; }

    void release(String control,int x,ProjectEditorWorkspace ui) {
        try {
            motion(x);
            int steps=track==null?0:track.width();
            if (steps==0) return;
            var target=BigDecimal.valueOf((long)(pointer-track.x())*100).divide(BigDecimal.valueOf(steps),0,RoundingMode.HALF_UP);
            var proposed=AuthoringBalance.redistribute(shares(),locks(),control.substring(SHARE.length()),target);
            var data=Game.JSON.createObjectNode();
            proposed.forEach(data::put);
            if (project.field(selected,"/allocationPercent",data)) ui.structuredEdit("Verteilung aktualisiert · 100 %.");
            status="Verteilung · 100 %.";
        } catch (IOException | IllegalArgumentException invalid) {
            status=invalid.getMessage();
        } finally { cancelDrag(); }
    }

    void action(String id,ProjectEditorWorkspace ui,Map<String,EntryField> fields) {
        try {
            if (id.startsWith(LOCK)) {
                String key=id.substring(LOCK.length());
                if (!locks().add(key)) locks().remove(key);
            } else if (id.startsWith(SECTION)) {
                section=id.substring(SECTION.length());
                scroll=0;
                status="";
            } else switch (id) {
                case "balance-stock-load" -> {
                    var path=Path.of(fields.get(STOCK_PATH).value().strip());
                    stock=AuthoringBalance.readStock(path,world(),stamp());
                    status=stock.path("rows").isEmpty()?"Server meldet keine Bewertungsänderung.":"Bestandszahlen zur Entwurfsfassung gelesen.";
                }
                case "balance-factor-apply" -> {
                    var value=new BigDecimal(fields.get(BLOCK_FACTOR).value().strip().replace(',','.'));
                    if (value.signum()<=0 || value.scale()>16) throw new IllegalArgumentException("Positiven Blockfaktor eingeben.");
                    if (project.field(selected,BLOCK_POINTER,Game.JSON.getNodeFactory().numberNode(value)))
                        ui.structuredEdit("Blockfaktor aktualisiert.");
                    status="Blockfaktor aktualisiert.";
                }
                case "balance-run" -> run();
                default -> { }
            }
        } catch (IOException | IllegalArgumentException invalid) { status=invalid.getMessage(); }
    }

    private HashSet<String> locks() { return locked.computeIfAbsent(selected,key->new HashSet<>()); }

    private ContentGraph graph() throws IOException {
        if (graph==null) graph=ContentGraph.check(WorldProject.fromDefinitions(project.definitions()));
        return graph;
    }

    private String stamp() throws IOException {
        if (stamp==null) stamp=AuthoringBalance.projectStamp(project.definitions());
        return stamp;
    }

    private UUID world() {
        return project.definitions().stream().filter(entry->entry.kind()==WorldProject.Kind.WORLD).findFirst().orElseThrow().id();
    }

    private Map<String,BigDecimal> shares() throws IOException {
        var effective=graph().effective(selected);
        return AuthoringBalance.percentages(effective==null?null:effective.values().get("allocationPercent"));
    }

    private void run() throws IOException {
        if (worker!=null) return;
        var jar=Path.of(System.getProperty("jadventure.editor.balanceServer","server/target/quarkus-app/quarkus-run.jar")).toAbsolutePath();
        if (!Files.isRegularFile(jar)) throw new IOException("Lokalen Server für Kampfproben paketieren.");
        var validation=project.validate();
        if (!validation.valid()) throw new IOException("Entwurf vor der Kampfprobe prüfen: "
                +(validation.structural().isEmpty()?validation.references():validation.structural()).getFirst());
        String current=stamp();
        report=null;
        status="Kampfprobe läuft …";
        worker=Thread.startVirtualThread(()->completed=simulate(jar,current));
    }

    private Simulation simulate(Path jar,String expected) {
        Path home=null;
        Process process=null;
        try {
            home=Files.createTempDirectory("jadv-balance-");
            var snapshot=project.copyTo(home.resolve("project"));
            if (!expected.equals(AuthoringBalance.projectStamp(snapshot.definitions())))
                return new Simulation(expected,null,"Entwurf wurde geändert. Kampfprobe erneut starten.");
            var output=home.resolve("report.json");
            var diagnosis=home.resolve("diagnostics.txt");
            var java=Path.of(System.getProperty("java.home"),"bin","java");
            process=new ProcessBuilder(java.toString(),"-jar",jar.toString(),"--simulate-world="+snapshot.root())
                    .directory(home.toFile()).redirectOutput(output.toFile()).redirectError(diagnosis.toFile()).start();
            if (!process.waitFor(90,TimeUnit.SECONDS)) return new Simulation(expected,null,"Kampfprobe hat die Zeitgrenze erreicht.");
            if (!Files.exists(output) || Files.size(output)>8_000_000) throw new IOException("Kampfbericht fehlt oder ist zu groß.");
            var result=Game.JSON.readTree(output.toFile());
            if (result==null || !result.path("rows").isArray() || !List.of("READY","FAILED").contains(result.path("state").asText())) {
                String message=Files.size(diagnosis)>0 && Files.size(diagnosis)<32_768
                        ?Files.readString(diagnosis).lines().findFirst().orElse(""):"";
                throw new IOException(message.isBlank()?"Kampfbericht konnte nicht gelesen werden.":message);
            }
            return new Simulation(expected,result,result.path("message").asText());
        } catch (IOException | IllegalArgumentException failure) {
            return new Simulation(expected,null,failure.getMessage());
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return new Simulation(expected,null,"Kampfprobe beendet.");
        } finally {
            if (process!=null && process.isAlive()) process.destroyForcibly();
            if (home!=null) try (var files=Files.walk(home)) {
                for (var entry:files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(entry);
            } catch (IOException ignored) { }
        }
    }

    void draw(Graphics2D g,ProjectEditorWorkspace ui,Box box) {
        bounds=box;
        var oldClip=g.getClip();
        g.clipRect(box.x(),box.y(),box.width(),box.height());
        int x=box.x()+8,y=box.y()+4,w=Math.max(1,box.width()-16);
        int width=Math.max(1,w/4);
        for (var entry:List.of("shares","classes","stock","combat")) {
            String label=switch (entry) {
                case "shares" -> "Anteile";
                case "classes" -> "Klassenwerte";
                case "stock" -> "Bestand";
                default -> "Kampfbericht";
            };
            ui.button(g,SECTION+entry,label,new Box(x,y,width-2,27),entry.equals(section));
            x+=width;
        }
        x=box.x()+8;
        y+=31;
        clipped(g,status,new Box(x,y,w,24),ToolPaint.GOLD,12);
        y+=26;
        Box body=new Box(x,y,w,Math.max(1,box.y()+box.height()-y));
        try {
            switch (section) {
                case "shares" -> drawShares(g,ui,body);
                case "classes" -> drawClasses(g,ui,body);
                case "stock" -> drawStock(g,ui,body);
                case "combat" -> drawCombat(g,ui,body);
                default -> { }
            }
        } catch (IOException | IllegalArgumentException invalid) {
            clipped(g,invalid.getMessage(),new Box(x,y,w,24),ToolPaint.GOLD,13);
        }
        g.setClip(oldClip);
    }

    private void drawShares(Graphics2D g,ProjectEditorWorkspace ui,Box box) throws IOException {
        var shares=shares();
        var rows=new ArrayList<>(shares.entrySet());
        clipped(g,rows.isEmpty()?"Keine Prozentverteilung in dieser Definition."
                :"Verteilt: "+plain(AuthoringBalance.sum(shares.values()))+" % · Gesperrte Werte bleiben fest.",
                new Box(box.x(),box.y(),box.width(),26),ToolPaint.LIGHT,13);
        int y=box.y()+29,x=box.x(),visible=Math.max(0,(box.height()-29)/33);
        scroll=Math.min(scroll,Math.max(0,rows.size()-visible));
        for (int i=scroll;i<Math.min(rows.size(),scroll+visible);i++) {
            var entry=rows.get(i);
            String key=entry.getKey();
            int left=Math.min(152,box.width()/3),right=Math.min(100,box.width()/4);
            var bar=new Box(x+left,y,Math.max(1,box.width()-left-right-4),27);
            boolean fixed=locks().contains(key);
            var color=fixed?ToolPaint.LIGHT:ToolPaint.GOLD;
            clipped(g,key,new Box(x,y,left,27),ToolPaint.CREAM,13);
            ui.button(g,SHARE+key,plain(entry.getValue())+" %",bar,false);
            var pos=track!=null && track.equals(bar)?pointer:Math.max(bar.x(),
                    Math.min(bar.x()+bar.width(),bar.x()+entry.getValue().multiply(BigDecimal.valueOf(bar.width())).movePointLeft(2).intValue()));
            g.setColor(new Color(0x375364));
            g.fillRect(bar.x()+1,y+22,Math.max(0,bar.width()-2),3);
            g.setColor(color);
            g.fillRect(bar.x()+1,y+22,Math.max(0,pos-bar.x()-1),3);
            ui.button(g,LOCK+key,fixed?"Gesperrt":"Sperren",new Box(x+box.width()-right,y,right,27),fixed);
            y+=33;
        }
    }

    private void drawClasses(Graphics2D g,ProjectEditorWorkspace ui,Box box) throws IOException {
        var definition=project.document(selected).orElseThrow();
        boolean profile=definition.kind()==WorldProject.Kind.BALANCING;
        int offset=profile?34:0;
        if (profile) {
            int label=Math.min(190,box.width()/3);
            clipped(g,"Blockchance pro Punkt",new Box(box.x(),box.y(),label,28),ToolPaint.CREAM,13);
            input(g,ui,box,label,BLOCK_FACTOR,"balance-factor-apply","Setzen");
        }
        var active=graph();
        var appraisal=active.itemAppraisal(selected);
        var lines=new ArrayList<String>();
        lines.add(appraisal==null?"Referenz: je 20 feste Punkte für Blockchance und Hauptattribut."
                :"Itemlevel "+appraisal.level()+" · "+plain(appraisal.origin().totalBudget())+" Punkte · feste Verteilung");
        var origin=appraisal==null?REFERENCE:appraisal.origin();
        for (var effect:AuthoringBalance.effects(baseline,active.itemBudget(),origin)) {
            lines.add(effect.profession().name()+" · bisher "+effects(effect.before()));
            lines.add("       Entwurf · "+effects(effect.after()));
        }
        rows(g,below(box,offset),lines);
    }

    private void drawStock(Graphics2D g,ProjectEditorWorkspace ui,Box box) throws IOException {
        input(g,ui,box,0,STOCK_PATH,"balance-stock-load","Bestand laden");
        var lines=new ArrayList<String>();
        if (stock==null || !stamp().equals(stock.path("project").asText()))
            lines.add("Bestandsdatei aus der privaten Wizard-Vorschau für diesen Entwurf einlesen.");
        else {
            lines.add("Server-Ausgangsfassung · "+stock.path("base").asText());
            for (var row:stock.path("rows")) lines.add(switch (row.path("kind").asText()) {
                case "stock" -> row.path("place").asText()+" · bewertet "+value(row,"rated")
                        +" · ohne Punktdaten "+value(row,"missing")+" · verändert "+value(row,"changed");
                case "class" -> row.path("class").asText()+" · veränderte Effekte an "+value(row,"changed")+" Stücken";
                default -> "Blockchance · "+value(row,"points")+" Punkte · "+value(row,"before")+" → "+value(row,"after");
            });
            if (stock.path("rows").isEmpty()) lines.add("Der Server meldet keine Bewertungsänderung.");
        }
        rows(g,below(box,34),lines);
    }

    private void drawCombat(Graphics2D g,ProjectEditorWorkspace ui,Box box) throws IOException {
        ui.button(g,"balance-run",worker!=null?"Kampfprobe läuft …":"Entwurf simulieren",
                new Box(box.x(),box.y(),Math.min(190,box.width()),28),worker!=null);
        var lines=new ArrayList<String>();
        if (report==null || !stamp().equals(report.stamp) || report.data==null) {
            if (worker==null) lines.add("Kampfprobe und Beutebericht für diese Entwurfsfassung ausführen.");
        } else {
            var reportRows=report.data.path("rows");
            boolean npc=project.document(selected).orElseThrow().kind()==WorldProject.Kind.NPCS;
            var locations=new HashSet<String>();
            var opponents=new HashSet<String>();
            for (var row:reportRows) if (row.path("kind").asText().equals("npc-budget")
                    && (!npc || selected.toString().equals(row.path("blueprint").asText()))) {
                locations.add(value(row,"level")+"\n"+value(row,"placement"));
                opponents.add(value(row,"role")+" "+value(row,"npcLevel"));
                lines.add(value(row,"level")+" · "+value(row,"placement")+" · Stufe "+value(row,"npcLevel")
                        +" · "+value(row,"experience")+" EP");
                lines.add("       Budget "+value(row,"strength")+" · verteilt "+value(row,"assignedPercent")+" % · Verhalten "
                        +value(row,"behaviorPoints")+" · Angriff "+value(row,"offence")+" · Abwehr "+value(row,"defence"));
                lines.add("       Itemlevel bis "+value(row,"maxItemLevel")+" · Funde "+value(row,"minLootItemLevel")
                        +"–"+value(row,"maxLootItemLevel")+" · Kampfdruck "+value(row,"engagement"));
            }
            var cases=new HashSet<String>();
            for (var row:reportRows) {
                if (row.path("kind").asText().equals("case") && (!npc || containsOpponent(row,opponents)))
                    cases.add(row.path("scenario").asText());
            }
            for (var row:reportRows) {
                switch (row.path("kind").asText()) {
                    case "summary" -> lines.add(value(row,"runs")+" Läufe · "+value(row,"warnings")+" Hinweise");
                    case "finding" -> {
                        String scenario=row.path("scenario").asText();
                        if (!npc || scenario.isEmpty() || cases.contains(scenario))
                            lines.add(value(row,"severity")+" · "+value(row,"message"));
                    }
                    case "yield" -> {
                        if (!npc || locations.contains(value(row,"level")+"\n"+value(row,"placement")))
                            lines.add(value(row,"placement")+" · "+value(row,"class")+" · Kupfer je Sieg "
                                    +value(row,"expected")+" (bis "+value(row,"ceiling")+") · je Stunde "
                                    +value(row,"baseCopperPerHour")+"/"+value(row,"minCopperPerHour"));
                    }
                    case "case" -> {
                        if (!npc || containsOpponent(row,opponents))
                            lines.add(value(row,"scenario")+" · "+value(row,"classes")+" · "
                                    +value(row,"wins")+"/"+value(row,"runs")+" Siege · "+value(row,"medianSeconds")+" s");
                    }
                    default -> { }
                }
            }
        }
        rows(g,below(box,33),lines);
    }

    private static boolean containsOpponent(JsonNode row,HashSet<String> opponents) {
        for (String enemy:row.path("opponents").asText().split(", ")) if (opponents.contains(enemy)) return true;
        return false;
    }

    private static void input(Graphics2D g,ProjectEditorWorkspace ui,Box area,int left,String id,String submit,String label) {
        int button=Math.min(126,area.width()/3);
        var field=new Box(area.x()+left,area.y(),Math.max(1,area.width()-left-button-4),28);
        g.setColor(new Color(0xdae7e8));
        g.fillRect(field.x(),field.y(),field.width(),field.height());
        ui.drawFormInput(g,id,field);
        ui.button(g,submit,label,new Box(area.x()+area.width()-button,area.y(),button,28),false);
    }

    private void rows(Graphics2D g,Box box,List<String> lines) {
        int visible=Math.max(0,box.height()/22);
        scroll=Math.min(scroll,Math.max(0,lines.size()-visible));
        for (int i=scroll;i<Math.min(lines.size(),scroll+visible);i++)
            clipped(g,lines.get(i),new Box(box.x(),box.y()+(i-scroll)*22,box.width(),21),ToolPaint.CREAM,13);
    }

    private static Box below(Box box,int offset) {
        return new Box(box.x(),box.y()+offset,box.width(),Math.max(1,box.height()-offset));
    }

    private static String value(JsonNode row,String field) {
        var value=row.path(field);
        if (value.isNumber()) return plain(value.decimalValue());
        return value.asText().isEmpty()?"—":value.asText();
    }

    private static String effects(Map<String,BigDecimal> values) {
        return values==null?"keine Bewertung":values.entrySet().stream()
                .map(entry->entry.getKey()+" "+plain(entry.getValue())).collect(Collectors.joining(", "));
    }

    private static String plain(BigDecimal number) { return number.stripTrailingZeros().toPlainString(); }
    private record Simulation(String stamp,JsonNode data,String message) {}
}
