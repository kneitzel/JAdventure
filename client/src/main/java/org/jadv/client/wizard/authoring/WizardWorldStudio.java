package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jadv.client.workspace.tools.EntryField;
import org.lwjgl.sdl.SDL_Event;

import static org.jadv.client.wizard.authoring.WizardTerrainCanvas.Exit;
import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_TEXT_INPUT;
import static org.lwjgl.sdl.SDLKeycode.*;

/** The native world authoring handoff, hosted inside the already authorised Magier window. */
public final class WizardWorldStudio {
    enum Tab {
        FILES("Dateien"), COMPARE("Abgleich"), PREVIEW("Freigabe"), STATUS("Status");
        final String label;
        Tab(String label) { this.label=label; }
    }

    private record Control(Rectangle bounds,Runnable click) {}
    private record Decision(List<String> description,String label,Runnable accept) {}

    private static final Color BG=new Color(0x10232b), PANEL=new Color(0x213a43), ACTIVE=new Color(0x365660);
    private static final Color INPUT=new Color(0xe0efea), INVALID=new Color(0xf1ad9b);
    private static final Color TEXT=new Color(0xeff4ee), DIM=new Color(0xa6c0c1), GOLD=new Color(0xffd883), EDGE=new Color(0x49666c);
    private static final int PAD=10;
    private final WizardWorldSession model;
    private final long window;
    private final Map<String,Control> controls=new LinkedHashMap<>();
    private final Map<String,EntryField> fields=new LinkedHashMap<>();
    private final ArrayDeque<Integer> pageBack=new ArrayDeque<>();
    private Tab tab=Tab.FILES;
    private String seenCompare="",seenPreview="",statusRow="";
    private boolean showingDefinitions;
    private int scroll,detailScroll,maxScroll,maxDetails,split,width,height,line,top;
    private EntryField focus;
    private Decision decision;
    private Exit exit=Exit.NONE;

    public WizardWorldStudio(WizardWorldSession model,long window) {
        this.model=model;
        this.window=window;
        for (String id:List.of("export-target","draft-source","base-source","approvals","rollback-revision"))
            fields.put(id,new EntryField(false,4096));
    }

    public void tick() { model.tick(); }
    public long stamp() { return model.stamp(); }
    public Rectangle bounds(String id) { var c=controls.get(id);return c==null?null:new Rectangle(c.bounds); }

    public void paint(Graphics2D g,int width,int height,int percent) {
        trackStage();
        this.width=width;
        this.height=height;
        line=Math.clamp(Math.round(15*percent/100f)+10,21,34);
        split=Math.max(160,width*39/100);
        top=PAD+3*line;
        maxScroll=maxDetails=0;
        controls.clear();
        g.setColor(BG);
        g.fillRect(0,0,width,height);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,line-8));
        bar(g,PAD,List.of("world-map","world-files","world-compare","world-preview","world-status","world-close"),
                List.of("Magierkarte",Tab.FILES.label,Tab.COMPARE.label,Tab.PREVIEW.label,Tab.STATUS.label,"Schließen"),
                List.of(()->depart(Exit.MAP),()->select(Tab.FILES),()->select(Tab.COMPARE),()->select(Tab.PREVIEW),
                        ()->select(Tab.STATUS),()->depart(Exit.WINDOW)),tab.ordinal()+1);
        label(g,"Weltfreigaben"+(model.revision().isEmpty()?"":" · Aktive Revision "+model.revision()),PAD,PAD+2*line,width-2*PAD,GOLD);
        switch (tab) {
            case FILES -> files(g);
            case COMPARE -> comparison(g);
            case PREVIEW -> preview(g);
            case STATUS -> status(g);
        }
        label(g,model.notice(),PAD,height-line/2,width-2*PAD,TEXT);
        if (decision!=null) prompt(g);
    }

    private void trackStage() {
        var compare=model.comparison();
        var preview=model.preview();
        if (compare!=null && !seenCompare.equals(compare.key())) {
            seenCompare=compare.key();
            select(Tab.COMPARE);
        }
        if (preview!=null && !seenPreview.equals(preview.key())) {
            seenPreview=preview.key();
            select(Tab.PREVIEW);
        }
    }

    private void select(Tab page) {
        if (tab!=page) {
            tab=page;
            resetPage();
        }
    }

    private void resetPage() { pageBack.clear();scroll=0;detailScroll=0; }

    private void files(Graphics2D g) {
        int y=top;
        label(g,"Aktive Ausgangsfassung als Vollpaket exportieren",PAD,y,width-2*PAD,TEXT);
        field(g,"export-target","Neuer Zielordner",y+=line);
        button(g,"export", "Basis exportieren",new Rectangle(PAD,y+=line+6,Math.min(width-2*PAD,190),line),
                model.busy()?null:this::export,false);
        y+=2*line;
        label(g,"Gespeicherten Entwurf vergleichen",PAD,y,width-2*PAD,TEXT);
        field(g,"draft-source","Paket oder Projekt",y+=line);
        field(g,"base-source","Basisexport zum Projekt",y+=line+4);
        field(g,"approvals","Medienfreigaben",y+=line+4);
        label(g,"Für ein fertiges Vergleichspaket bleibt der Basisexport leer.",PAD,y+=2*line,width-2*PAD,DIM);
        button(g,"compare-start","Entwurf vergleichen",new Rectangle(PAD,y+=line,Math.min(width-2*PAD,190),line),
                model.busy()?null:this::load,false);
    }

    private void export() {
        try { model.export(requiredPath("export-target")); }
        catch (IllegalArgumentException invalid) { model.message(invalid.getMessage()); }
    }

    private void load() {
        try { model.read(requiredPath("draft-source"),optionalPath("base-source"),optionalPath("approvals")); }
        catch (IllegalArgumentException invalid) { model.message(invalid.getMessage()); }
    }

    private Path requiredPath(String id) {
        var result=optionalPath(id);
        if (result==null) throw new IllegalArgumentException("Einen lokalen Pfad eingeben.");
        return result;
    }

    private Path optionalPath(String id) {
        String text=fields.get(id).value().strip();
        return text.isEmpty()?null:Path.of(text).toAbsolutePath().normalize();
    }

    private void comparison(Graphics2D g) {
        var modelView=model.comparison();
        if (modelView==null) {
            label(g,"Unter Dateien einen gespeicherten Entwurf zum Vergleich wählen.",PAD,top,width-2*PAD,DIM);
            return;
        }
        label(g,"Dateibasis "+shortHash(modelView.base())+" · Aktive Fassung "+shortHash(modelView.active()),PAD,top,width-2*PAD,DIM);
        var sections=WizardWorldSession.Section.values();
        bar(g,top+6,List.of("compare-changes","compare-conflicts","compare-removals","compare-problems"),
                List.of("Änderungen "+modelView.changes(),"Konflikte "+modelView.conflicts(),
                        "Entfernungen "+modelView.removals(),"Prüfprobleme "+modelView.problems()),
                List.of(()->comparison(sections[0]),()->comparison(sections[1]),()->comparison(sections[2]),()->comparison(sections[3])),
                model.section().ordinal());
        boolean ready=!model.busy() && model.choicesOutstanding()==0;
        bar(g,top+line+9,List.of("compare-discard","compare-apply"),
                List.of("Verwerfen","Freigabe vorbereiten · "+model.removalCount()+" Entfernungen"),
                java.util.Arrays.asList((Runnable)this::discard,ready?this::apply:null),-1);
        int y=top+2*line+14;
        var current=model.comparePage();
        int content=pages(g,y,current,model.busy(),offset->model.compare(model.section(),offset));
        boolean conflicts=model.section()==WizardWorldSession.Section.CONFLICTS;
        boolean removals=model.section()==WizardWorldSession.Section.REMOVALS;
        int rowWidth=conflicts?split-PAD:width-2*PAD;
        paintRows(g,current,content,rowWidth,row->{
            if (conflicts) selectConflict(string(row,"id"));
            else if (removals) model.remove(string(row,"id"));
        },row->{
            String mark=conflicts?(string(row,"choice").isEmpty()?"Offen · ":"Gewählt · "):
                    removals?(model.removed(string(row,"id"))?"☑ ":"☐ "):"";
            return mark+summary(row);
        },conflicts||removals);
        if (conflicts) conflict(g,current,content);
    }

    private void comparison(WizardWorldSession.Section section) {
        if (model.busy()) return;
        resetPage();
        model.compare(section,0);
    }

    private void selectConflict(String id) { detailScroll=0;model.selectConflict(id); }

    private void conflict(Graphics2D g,WizardWorldSession.Page page,int y) {
        var row=page.rows().stream().filter(entry->string(entry,"id").equals(model.selectedConflict())).findFirst().orElse(null);
        if (row==null) return;
        int x=split+PAD,w=width-x-PAD;
        label(g,string(row,"path"),x,y+line,w,GOLD);
        label(g,string(row,"field"),x,y+=2*line,w,TEXT);
        String id=string(row,"id");
        String[] sides={"base","current","incoming"};
        int i=0;
        for (String side:sides) {
            int yy=y+10+i++*2*line;
            String title=sideLabel(side);
            int half=w/2;
            button(g,"value-"+side,title+" öffnen",new Rectangle(x,yy,half-2,line),
                    model.busy()?null:()->{ detailScroll=0;model.value(id,side); },false);
            button(g,"choose-"+side,title+" wählen",new Rectangle(x+half,yy,half,line),
                    model.busy()?null:()->model.choice(id,side),side.equals(string(row,"choice")));
            String abbreviated=truth(row,side+"Present")?string(row,side):"Feld fehlt";
            label(g,abbreviated,x+3,yy+2*line-7,w-6,DIM);
        }
        var value=model.value();
        if (value==null || !id.equals(value.id())) return;
        int detailTop=y+7*line;
        label(g,sideLabel(value.side())+" · genauer Wert",x,detailTop,w,GOLD);
        fixedText(g,value.value(),x,detailTop+line,w);
    }

    private static String sideLabel(String side) {
        return switch (side) { case "base" -> "Basis";case "current" -> "Server";default -> "Offline"; };
    }

    private void apply() {
        if (model.removalCount()==0) model.apply();
        else decision=new Decision(List.of("Diese ausdrücklich ausgewählten Definitionen im Entwurf entfernen?",
                model.removalCount()+" Entfernungen werden für die folgende Vorschau geprüft."),"Entwurf prüfen",model::apply);
    }

    private void discard() {
        if (!model.busy()) decision=new Decision(List.of("Diesen Serverentwurf und seine Entscheidungen verwerfen?"),"Verwerfen",()->{
            model.discard();select(Tab.FILES);
        });
    }

    private void preview(Graphics2D g) {
        var current=model.preview();
        if (current==null) {
            label(g,"Einen abgeglichenen Entwurf oder eine historische Fassung zur Vorschau öffnen.",PAD,top,width-2*PAD,DIM);
            return;
        }
        label(g,"Basis "+shortHash(current.base())+" · Kandidat "+shortHash(current.fingerprint())
                +" · "+current.removals()+" Entfernungen",PAD,top,width-2*PAD,DIM);
        var details=WizardWorldSession.Detail.values();
        var detail=model.detail();
        bar(g,top+6,List.of("preview-changes","preview-dependencies","preview-fights","preview-yields","preview-items"),
                List.of(details[0].label,details[1].label,details[2].label,details[3].label,details[4].label),
                List.of(()->preview(details[0]),()->preview(details[1]),()->preview(details[2]),()->preview(details[3]),()->preview(details[4])),
                detail.ordinal());
        bar(g,top+line+9,List.of("preview-discard","preview-refresh","preview-confirm"),
                List.of("Verwerfen","Vorschau neu abfragen","Freigabe bestätigen"),java.util.Arrays.asList(
                (Runnable)this::discard,()->preview(detail),model.canConfirm()&&!model.busy()?this::confirm:null),-1);
        String fight=switch (current.fightState()) {
            case "READY" -> "Kampfbericht geprüft";
            case "PENDING" -> "Kampfprüfung läuft";
            case "FAILED" -> "Kampfprüfung sperrt die Freigabe";
            default -> "Freigabeprüfung abgeschlossen";
        };
        label(g,fight+(current.fightMessage().isBlank()?"":" · "+current.fightMessage()),PAD,top+3*line+9,width-2*PAD,
                current.ready()?DIM:GOLD);
        int y=pages(g,top+3*line+12,model.previewPage(),model.busy(),offset->model.preview(detail,offset));
        paintRows(g,model.previewPage(),y,width-2*PAD,row->{},WizardWorldStudio::summary,false);
    }

    private void preview(WizardWorldSession.Detail detail) {
        if (model.busy()) return;
        resetPage();
        model.preview(detail,0);
    }

    private void confirm() {
        var checked=model.preview();
        if (checked==null || !model.canConfirm() || model.busy()) return;
        String remove=checked.removals()==0?"Diese Fassung zur Aktivierung freigeben?":
                "Diese Fassung einschließlich "+checked.removals()+" Entfernungen freigeben?";
        decision=new Decision(List.of(remove,"Basis "+checked.base(),"Kandidat "+checked.fingerprint()),"Verbindlich freigeben",
                ()->model.confirm(checked.key(),checked.base(),checked.removals()>0));
    }

    private void status(Graphics2D g) {
        int y=top;
        bar(g,y,List.of("status-refresh","status-groups","status-active"),List.of("Status neu laden","Freigabegruppen","Aktive Definitionen"),
                List.of(()->statusMode(showingDefinitions),()->statusMode(false),()->definitions(new WizardWorldSession.Group("0",0))),
                showingDefinitions?2:1);
        field(g,"rollback-revision","Wirksame Revision",y+=line+5);
        button(g,"rollback", "Rücknahme vorbereiten",new Rectangle(PAD,y+=line+5,Math.min(width-2*PAD,215),line),
                model.busy() || model.active().isEmpty()?null:this::rollback,false);
        y+=line+4;
        var page=showingDefinitions?model.definitions():model.history();
        String dependencyDefinition=model.dependencyDefinition();
        int start=pages(g,y,page,model.busy(),offset->{
            if (!showingDefinitions) model.history(offset);
            else if (!dependencyDefinition.isEmpty()) model.definitionDependencies(dependencyDefinition,offset);
            else model.definitions(model.group(),offset);
        });
        if (showingDefinitions && !dependencyDefinition.isEmpty()) {
            button(g,"status-definition-back","Zurück zu den Definitionen",new Rectangle(PAD,start,width-2*PAD,line),
                    model.busy()?null:()->definitions(model.group()),false);
            paintRows(g,page,start+line+4,width-2*PAD,row->{},row->(truth(row,"pending")?"Wartend · ":"")+string(row,"path"),false);
            return;
        }
        paintRows(g,page,start,split-PAD,row->{
            statusRow=string(row,showingDefinitions?"id":"release");
            if (!showingDefinitions) {
                statusRow+="/"+numeric(row,"group");
                String revision=string(row,"effectiveRevision");
                if (!revision.isEmpty()) fields.get("rollback-revision").value(revision);
            }
            detailScroll=0;
        },WizardWorldStudio::summary,true);
        var selected=page.rows().stream().filter(row->(showingDefinitions?string(row,"id"):
                string(row,"release")+"/"+numeric(row,"group")).equals(statusRow)).findFirst().orElse(null);
        if (selected==null && !page.rows().isEmpty()) selected=page.rows().getFirst();
        if (selected==null) return;
        int x=split+PAD,w=width-x-PAD;
        if (showingDefinitions) {
            label(g,string(selected,"path"),x,start+line,w,GOLD);
            label(g,string(selected,"status")+" · "+string(selected,"point"),x,start+2*line,w,TEXT);
            String reason=string(selected,"reason");
            var dependencies=selected.containsFields("dependencies")?rows(selected,"dependencies"):List.<Struct>of();
            var contents=new StringBuilder(reason);
            int detailTop=start+3*line;
            if (!dependencies.isEmpty()) contents.append("\nAbhängigkeiten\n");
            dependencies.forEach(row->contents.append(truth(row,"pending")?"Wartend · ":"").append(string(row,"path")).append('\n'));
            if (numeric(selected,"dependencyTotal")>dependencies.size()) {
                var id=string(selected,"id");
                button(g,"status-more-dependencies","Alle Abhängigkeiten öffnen",new Rectangle(x,detailTop,w,line),model.busy()?null:()->{
                    resetPage();model.definitionDependencies(id,0);
                },false);
                detailTop+=line;
            }
            fixedText(g,contents.toString(),x,detailTop,w);
        } else {
            var group=new WizardWorldSession.Group(string(selected,"release"),numeric(selected,"group"));
            label(g,"Freigabe "+group.release()+" · Gruppe "+group.group(),x,start+line,w,GOLD);
            label(g,string(selected,"status")+" · "+string(selected,"point"),x,start+2*line,w,TEXT);
            String reason=string(selected,"reason"),effective=string(selected,"effectiveRevision");
            if (!effective.isEmpty()) label(g,"Wirksame Revision "+effective,x,start+3*line,w,DIM);
            button(g,"status-group-definitions","Definitionen dieser Gruppe",new Rectangle(x,start+3*line+6,w,line),
                    model.busy()?null:()->definitions(group),false);
            fixedText(g,reason,x,start+5*line,w);
        }
    }

    private void statusMode(boolean definitions) {
        if (model.busy()) return;
        showingDefinitions=definitions;
        resetPage();
        statusRow="";
        if (showingDefinitions) model.definitions(model.group(),0);
        else model.history(0);
    }

    private void definitions(WizardWorldSession.Group group) {
        if (model.busy()) return;
        showingDefinitions=true;
        resetPage();
        statusRow="";
        model.definitions(group,0);
    }

    private void rollback() {
        String revision=fields.get("rollback-revision").value().strip();
        if (revision.isEmpty()) { model.message("Die wirksame historische Revision eingeben.");return; }
        model.rollback(revision);
    }

    private int pages(Graphics2D g,int y,WizardWorldSession.Page page,boolean disabled,java.util.function.IntConsumer load) {
        int next=page.nextOffset();
        bar(g,y,List.of("page-back","page-next"),List.of("Vorige Seite","Nächste Seite"),
                java.util.Arrays.asList(!disabled && !pageBack.isEmpty()?()->{ scroll=0;detailScroll=0;load.accept(pageBack.pop()); }:null,
                        disabled || next<0?null:()->{ pageBack.push(page.offset());scroll=0;detailScroll=0;load.accept(next); }),-1);
        return y+line+5;
    }

    private void paintRows(Graphics2D g,WizardWorldSession.Page page,int y,int width,
                           java.util.function.Consumer<Struct> select,java.util.function.Function<Struct,String> caption,boolean actionable) {
        int visible=Math.max(0,(height-y-line-8)/line);
        maxScroll=Math.max(0,page.rows().size()-visible);
        scroll=Math.clamp(scroll,0,maxScroll);
        if (page.rows().isEmpty()) label(g,"Keine Einträge auf dieser Seite.",PAD,y+line,width,DIM);
        for (int i=scroll;i<Math.min(page.rows().size(),scroll+visible);i++) {
            var row=page.rows().get(i);
            int pos=y+(i-scroll)*line;
            boolean chosen=tab==Tab.COMPARE && model.section()==WizardWorldSession.Section.CONFLICTS
                    && string(row,"id").equals(model.selectedConflict());
            button(g,"row:"+i,caption.apply(row),new Rectangle(PAD,pos,width,line-2),actionable?()->select.accept(row):null,chosen);
        }
    }

    private void fixedText(Graphics2D g,String value,int x,int y,int width) {
        if (width<20 || value.isEmpty() || y>=height-line) return;
        int step=Math.max(15,width/Math.max(1,g.getFontMetrics().charWidth('M')));
        int visible=Math.max(1,(height-y-line)/line);
        int maximum=lineCount(value,step);
        maxDetails=Math.max(0,maximum-visible);
        detailScroll=Math.clamp(detailScroll,0,maxDetails);
        int offset=0,row=0;
        while (offset<value.length() && row<detailScroll+visible) {
            int end=boundedLine(value,offset,step);
            if (row>=detailScroll) label(g,value.substring(offset,end),x,y+(row-detailScroll+1)*line,width,TEXT);
            if (end<value.length() && value.charAt(end)=='\n') end++;
            offset=end;
            row++;
        }
    }

    private static int lineCount(String text,int width) {
        int count=1,start=0;
        for (int i=0;i<text.length();i++) if (text.charAt(i)=='\n') {
            count+=Math.max(1,Math.ceilDiv(i-start,width));
            start=i+1;
        }
        return count+Math.max(0,Math.ceilDiv(text.length()-start,width)-1);
    }

    private static int boundedLine(String text,int start,int width) {
        int end=Math.min(text.length(),start+width);
        for (int i=start;i<end;i++) if (text.charAt(i)=='\n') return i;
        return end;
    }

    private static String summary(Struct row) {
        var text=new java.util.StringJoiner(" · ");
        for (String key:List.of("status","severity","release","kind","path","field","dependencyPath","scenario","classes","opponents",
                "reason","message","point","change","name","operation","minSeconds","medianSeconds","maxSeconds","winPercent","warnings","before","after")) {
            var value=row.getFieldsMap().get(key);
            if (value==null) continue;
            String label=switch (value.getKindCase()) {
                case STRING_VALUE -> value.getStringValue();
                case NUMBER_VALUE -> Double.toString(value.getNumberValue());
                default -> "";
            };
            if (!label.isBlank()) text.add(label);
        }
        return text.length()==0?string(row,"id"):text.toString();
    }

    private void field(Graphics2D g,String id,String name,int y) {
        int labelWidth=Math.min(210,width/3);
        label(g,name,PAD,y+line-7,labelWidth-2,TEXT);
        var bounds=new Rectangle(PAD+labelWidth,y,width-2*PAD-labelWidth,line);
        var field=fields.get(id);
        g.setColor(field.rejected()?INVALID:INPUT);
        g.fillRoundRect(bounds.x,bounds.y,bounds.width,bounds.height,4,4);
        field.draw(g,bounds.x,bounds.y,bounds.width,bounds.height);
        controls.put(id,new Control(bounds,()->{ focus=field;focus.focus(window,true); }));
    }

    private void bar(Graphics2D graphics,int y,List<String> ids,List<String> captions,List<Runnable> actions,int selected) {
        int space=width-2*PAD;
        for (int i=0;i<ids.size();i++) {
            int a=space*i/ids.size(),b=space*(i+1)/ids.size();
            button(graphics,ids.get(i),captions.get(i),new Rectangle(PAD+a,y,b-a-3,line),actions.get(i),selected==i);
        }
    }

    private void button(Graphics2D g,String id,String title,Rectangle bounds,Runnable click,boolean selected) {
        if (bounds.width<=0 || bounds.height<=0) return;
        g.setColor(selected?ACTIVE:PANEL);
        g.fillRoundRect(bounds.x,bounds.y,bounds.width,bounds.height,4,4);
        g.setColor(selected?GOLD:EDGE);
        g.drawRoundRect(bounds.x,bounds.y,bounds.width-1,bounds.height-1,4,4);
        label(g,title,bounds.x+6,bounds.y+line-7,bounds.width-12,selected?GOLD:click==null?DIM:TEXT);
        if (click!=null) controls.put(id,new Control(bounds,click));
    }

    private static void label(Graphics2D g,String value,int x,int baseline,int width,Color color) {
        if (value==null || value.isBlank() || width<3) return;
        var copy=(Graphics2D)g.create();
        try {
            copy.clipRect(x,baseline-copy.getFontMetrics().getAscent(),width,copy.getFontMetrics().getHeight()+1);
            copy.setColor(color);
            copy.drawString(value,x,baseline);
        } finally { copy.dispose(); }
    }

    private static String string(Struct value,String key) {
        var field=value.getFieldsMap().get(key);
        return field==null?"":field.getStringValue();
    }
    private static int numeric(Struct value,String key) { return value.containsFields(key)?index(value,key):0; }
    private static boolean truth(Struct value,String key) { return value.containsFields(key) && WizardWorldExchange.flag(value,key); }
    private static String shortHash(String hash) { return hash.substring(0,Math.min(hash.length(),14)); }

    private void prompt(Graphics2D g) {
        var panel=decision;
        controls.clear();
        g.setColor(new Color(0x99091218,true));
        g.fillRect(0,0,width,height);
        int wide=Math.min(width-2*PAD,700),left=(width-wide)/2,h=(panel.description.size()+3)*line;
        int y=(height-h)/2;
        g.setColor(PANEL);
        g.fillRoundRect(left,y,wide,h,8,8);
        for (var text:panel.description) label(g,text,left+12,y+=line,wide-24,GOLD);
        button(g,"decision-cancel","Abbrechen",new Rectangle(left+12,y+line,wide/2-18,line),()->decision=null,false);
        button(g,"decision-accept",panel.label,new Rectangle(left+wide/2,y+line,wide/2-12,line),()->{
            decision=null;
            panel.accept.run();
        },true);
    }

    public Exit click(int x,int y) {
        if (focus!=null && focus.composing()) return exit;
        blur();
        for (var candidate:controls.values()) if (candidate.bounds.contains(x,y)) {
            candidate.click.run();
            if (focus!=null) focus.press(x-candidate.bounds.x);
            break;
        }
        return exit;
    }

    public void wheel(int direction,int x) {
        if (decision!=null) return;
        if (x>=split && (tab==Tab.STATUS || tab==Tab.COMPARE && model.section()==WizardWorldSession.Section.CONFLICTS))
            detailScroll=Math.clamp(detailScroll-direction*3,0,maxDetails);
        else scroll=Math.clamp(scroll-direction*3,0,maxScroll);
    }

    public boolean key(int key,int modifiers) {
        if (decision!=null && key==SDLK_ESCAPE) { decision=null;return true; }
        if (focus!=null && (key!=SDLK_ESCAPE && key!=SDLK_F10 || focus.composing())) {
            focus.key(key,modifiers);
            return true;
        }
        return key!=SDLK_ESCAPE && key!=SDLK_F10;
    }

    public void text(SDL_Event event) {
        if (focus==null) return;
        if (event.type()==SDL_EVENT_TEXT_INPUT) focus.text(event.text().textString());
        else focus.editing(event.edit().textString());
    }

    void blur() {
        if (focus!=null) focus.focus(window,false);
        focus=null;
    }

    public void unfocus() { blur();decision=null; }

    private void depart(Exit target) {
        if (model.confirming()) { model.message("Die bestätigte Freigabe wird noch gebucht.");return; }
        if (model.dirty()) decision=new Decision(List.of("Serverentwurf und offene Übertragung verwerfen und Weltfreigaben verlassen?"),
                "Verlassen",()->exit=target);
        else exit=target;
    }

    public Exit closeRequest() { depart(Exit.WINDOW);return exit; }

    public void dispose() {
        unfocus();
        controls.clear();
        fields.values().forEach(field->field.value(""));
        fields.clear();
        model.close();
    }
}
