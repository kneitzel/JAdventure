package org.jadv.client.authoring;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.authoring.QuestFlow;
import de.jadventure.world.content.authoring.WorldDocuments;
import java.awt.Color;
import java.awt.Graphics2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolPaint;
import org.jadv.protocol.message.Game;

import static org.jadv.client.workspace.tools.Tools.Box;

/** Graphical quest authoring. Proposed quest and dialogue documents stay together until preview and apply. */
final class QuestEditorPanel {
    private static final String FIELD="quest-field:", SET="quest-set:", COLLECT="quest-collect:";
    private static final int TEXT=25, LINE=31, FORM=49;

    private enum Page { FLOW, GOALS, DIALOGUES, REWARD, ISSUES }

    private record Address(UUID owner,String pointer,boolean string) {}
    private record Input(Address address,EntryField field) {}

    /** One quest's local changes are independent of the selected project tab. */
    private static final class Draft {
        private final UUID quest;
        private final Map<UUID,ObjectNode> replacements=new LinkedHashMap<>();
        private final Map<UUID,ObjectNode> bases=new LinkedHashMap<>();
        private final Map<String,Input> inputs=new LinkedHashMap<>();
        private final Set<String> collected=new LinkedHashSet<>();
        private QuestFlow.Preview preview;
        private QuestFlow.Step step=QuestFlow.Step.OFFER;
        private Page page=Page.FLOW;
        private String objective,contact,locale;
        private int scroll,rows;
        private boolean checked;

        Draft(UUID quest,QuestFlow.Preview preview) {
            this.quest=quest;
            this.preview=preview;
            locale=preview.defaultLocale();
        }
    }

    private final Map<UUID,Draft> drafts=new LinkedHashMap<>();
    private Draft active;
    private WorldDocuments project;

    void project(WorldDocuments value) {
        if (value==project) return;
        drafts.clear();
        active=null;
        project=value;
    }

    boolean shown(UUID id) { return active!=null && active.quest.equals(id); }

    boolean wheel(int delta) {
        if (active==null) return false;
        active.scroll=Math.clamp(active.scroll-delta*2,0,Math.max(0,active.rows-1));
        return true;
    }

    boolean dirty() { return drafts.values().stream().anyMatch(draft->!draft.replacements.isEmpty()); }

    void reload() { drafts.clear(); active=null; }

    /** Refresh clean previews and their input buffers together after a project revision. */
    void changed(Map<String,EntryField> fields) {
        drafts.values().removeIf(draft->draft.replacements.isEmpty());
        if (active==null || drafts.containsKey(active.quest)) return;
        var previous=active;
        fields.keySet().removeIf(key->key.startsWith(FIELD));
        active=project.quest(previous.quest).map(preview->new Draft(previous.quest,preview)).orElse(null);
        if (active!=null) {
            active.page=previous.page;
            drafts.put(active.quest,active);
        }
    }

    boolean handles(String action) { return action.startsWith("quest-"); }

    void open(UUID id,ProjectEditorWorkspace editor) {
        try {
            var existing=drafts.get(id);
            if (existing==null) {
                var quest=project.quest(id);
                if (quest.isEmpty()) throw new IllegalArgumentException("Eine Questdefinition auswählen.");
                existing=new Draft(id,quest.get());
                drafts.put(id,existing);
            }
            active=existing;
        } catch (IllegalArgumentException failure) {
            editor.report(failure.getMessage());
        }
    }

    void action(String action,ProjectEditorWorkspace editor) {
        if (active==null) return;
        var draft=active;
        try {
            if (action.startsWith(SET)) {
                var input=draft.inputs.get(FIELD+action.substring(SET.length()));
                var value=input.address().string()?Game.JSON.getNodeFactory().textNode(input.field().value()):json(input.field().value());
                stage(draft,input.address(),value);
            } else if (action.startsWith("quest-objective:")) {
                draft.objective=action.substring("quest-objective:".length());
                draft.scroll=0;
            } else if (action.startsWith("quest-dialogue:")) {
                draft.contact=action.substring("quest-dialogue:".length());
                draft.scroll=0;
            } else if (action.startsWith("quest-language:")) {
                draft.locale=action.substring("quest-language:".length());
                draft.scroll=0;
            } else if (action.startsWith(COLLECT)) {
                String key=action.substring(COLLECT.length());
                if (draft.step==QuestFlow.Step.ACTIVE && !draft.collected.add(key)) draft.collected.remove(key);
            } else if (action.startsWith("quest-transition:")) {
                advance(draft,QuestFlow.Step.valueOf(action.substring("quest-transition:".length())),editor);
            } else switch (action) {
                case "quest-source" -> active=null;
                case "quest-flow" -> page(draft,Page.FLOW);
                case "quest-goals" -> page(draft,Page.GOALS);
                case "quest-dialogues" -> page(draft,Page.DIALOGUES);
                case "quest-reward" -> page(draft,Page.REWARD);
                case "quest-issues" -> page(draft,Page.ISSUES);
                case "quest-prev-goal", "quest-next-goal" -> {
                    var goals=source(draft,draft.quest).path("objectives");
                    int next=goalIndex(goals,draft.objective)+(action.equals("quest-prev-goal")?-1:1);
                    if (next>=0 && next<goals.size()) draft.objective=goals.get(next).path("key").asText();
                    draft.scroll=0;
                }
                case "quest-reset-run" -> resetRun(draft);
                case "quest-add-objective" -> addGoal(draft);
                case "quest-remove-objective" -> removeGoal(draft);
                case "quest-preview" -> {
                    fresh(draft);
                    draft.preview=project.previewQuest(draft.quest,draft.replacements);
                    draft.checked=draft.preview.applicable();
                    draft.scroll=0;
                    if (!draft.checked && !draft.preview.problems().isEmpty()) page(draft,Page.ISSUES);
                    editor.report(draft.checked?"Questvorschau geprüft.":"Die Quest hat offene Befunde.");
                }
                case "quest-apply" -> {
                    if (!draft.checked || !draft.preview.applicable())
                        throw new IllegalArgumentException("Zuerst die Questvorschau prüfen.");
                    fresh(draft);
                    draft.checked=false;
                    boolean applied=project.applyQuest(draft.preview);
                    if (applied) {
                        draft.replacements.clear();
                        draft.bases.clear();
                        draft.inputs.clear();
                        draft.preview=project.quest(draft.quest).orElseThrow();
                        resetRun(draft);
                        editor.structuredEdit("Quest und Dialoge als gemeinsamer Entwurf übernommen.");
                    } else editor.report("Die Auswahl enthält keine neuen Änderungen oder wurde inzwischen verändert.");
                }
                case "quest-discard" -> {
                    drafts.remove(draft.quest);
                    active=null;
                    open(draft.quest,editor);
                    editor.report("Lokale Questvorschau verworfen.");
                }
                default -> { }
            }
        } catch (IOException | IllegalArgumentException failure) {
            editor.report(failure.getMessage());
        }
    }

    private void stage(Draft draft,Address address,JsonNode value) throws IOException {
        var old=source(draft,address.owner());
        var before=old.at(address.pointer());
        if (before.equals(value)) return;
        var next=old.deepCopy();
        var pointer=JsonPointer.compile(address.pointer());
        var parent=next.at(pointer.head());
        if (parent instanceof ObjectNode object) object.set(pointer.last().getMatchingProperty(),value);
        else if (parent instanceof com.fasterxml.jackson.databind.node.ArrayNode array
                && pointer.last().getMatchingIndex()>=0 && pointer.last().getMatchingIndex()<array.size())
            array.set(pointer.last().getMatchingIndex(),value);
        else throw new IllegalArgumentException("Feldpfad ist nicht mehr verfügbar.");
        stage(draft,address.owner(),next);
    }

    private void stage(Draft draft,UUID owner,ObjectNode next) throws IOException {
        draft.bases.computeIfAbsent(owner,id->project.document(id).orElseThrow().data());
        var base=draft.bases.get(owner);
        if (next.equals(base)) {
            draft.replacements.remove(owner);
            draft.bases.remove(owner);
        } else draft.replacements.put(owner,next);
        draft.checked=false;
        draft.inputs.clear();
        resetRun(draft);
        draft.preview=project.previewQuest(draft.quest,draft.replacements);
    }

    private void fresh(Draft draft) {
        for (var entry:draft.bases.entrySet()) {
            if (project.document(entry.getKey()).map(definition->definition.data().equals(entry.getValue())).orElse(false))
                continue;
            throw new IllegalArgumentException("Quelldefinition wurde seit dem Entwurf geändert. Bitte lokale Questvorschau prüfen.");
        }
    }

    private ObjectNode source(Draft draft,UUID owner) {
        var changed=draft.replacements.get(owner);
        if (changed!=null) return changed;
        return project.document(owner).orElseThrow(()->new IllegalArgumentException("Quelldefinition fehlt.")).data();
    }

    private void addGoal(Draft draft) throws IOException {
        var data=source(draft,draft.quest).deepCopy();
        var entries=data.withArray("objectives");
        String prefix="ziel";
        int serial=entries.size()+1;
        String key=prefix+serial;
        var existing=new LinkedHashSet<String>();
        entries.forEach(entry->existing.add(entry.path("key").asText()));
        while (existing.contains(key)) key=prefix+(++serial);
        // Keep the existing collection policies but require the author to specify a new source and item.
        var goal=Game.JSON.createObjectNode().put("key",key).put("kind","COLLECT_EXCLUSIVE")
                .put("source","").put("item","").put("required",1).put("per","ELIGIBLE_CHARACTER_WITH_ACTIVE_NEED")
                .put("progress","ON_PICKUP").put("purge","PENDING_ON_TARGET_ALL_ON_CANCEL");
        goal.putObject("name").put(draft.preview.defaultLocale(),"Neues Sammelziel");
        goal.putArray("quantities").addObject().put("chanceBp",10_000).put("count",1);
        entries.add(goal);
        draft.objective=key;
        stage(draft,draft.quest,data);
    }

    private void removeGoal(Draft draft) throws IOException {
        var data=source(draft,draft.quest).deepCopy();
        var goals=data.withArray("objectives");
        int selected=goalIndex(goals,draft.objective);
        if (goals.size()>1 && selected>=0) {
            goals.remove(selected);
            draft.objective=null;
            stage(draft,draft.quest,data);
        }
    }

    private static int goalIndex(JsonNode entries,String selected) {
        for (int i=0;i<entries.size();i++) if (entries.get(i).path("key").asText().equals(selected)) return i;
        return entries.isEmpty()?-1:0;
    }

    private static void page(Draft draft,Page page) { draft.page=page; draft.scroll=0; }

    private static void resetRun(Draft draft) { draft.step=QuestFlow.Step.OFFER; draft.collected.clear(); }

    private static void advance(Draft draft,QuestFlow.Step target,ProjectEditorWorkspace editor) {
        if (draft.preview.transitions().stream().noneMatch(edge->edge.from()==draft.step && edge.to()==target)) return;
        if (target==QuestFlow.Step.READY && draft.preview.objectives().stream().anyMatch(goal->!draft.collected.contains(goal.key()))) {
            editor.report("Alle Sammelziele im Probelauf erfüllen.");
            return;
        }
        draft.step=target;
        if (target==QuestFlow.Step.ABANDONED) draft.collected.clear();
        editor.report("Questprobe · "+label(target));
    }

    private static JsonNode json(String text) throws IOException {
        JsonNode node=Game.JSON.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readTree(text);
        if (node==null || node.isMissingNode()) throw new IllegalArgumentException("Gültigen JSON-Wert eingeben.");
        return node;
    }

    void draw(Graphics2D graphics,ProjectEditorWorkspace editor,Box region,Map<String,EntryField> fields) {
        var draft=active;
        var g=(Graphics2D)graphics.create();
        try {
            g.clipRect(region.x(),region.y(),region.width(),region.height());
            int x=region.x()+8,y=region.y()+5,w=Math.min(980,region.width()-16),bottom=region.y()+region.height()-5;
            var tabs=List.of(Map.entry("quest-source","JSON"),Map.entry("quest-flow","Ablauf"),
                    Map.entry("quest-goals","Ziele"),Map.entry("quest-dialogues","Gespräche"),
                    Map.entry("quest-reward","Lohn"),Map.entry("quest-preview","Vorschau"),
                    Map.entry("quest-apply","Übernehmen"));
            int slot=0;
            for (var entry:tabs) {
                int left=x+slot*w/tabs.size(),right=x+(++slot)*w/tabs.size();
                if (entry.getKey().equals("quest-apply") && !draft.checked) {
                    line(g,"Übernehmen",left,y,right-left,ToolPaint.LIGHT);
                } else editor.button(g,entry.getKey(),entry.getValue(),new Box(left,y,right-left-3,TEXT),false);
            }
            line(g,draft.preview.title(),x,y+34,w,ToolPaint.GOLD);
            var problems=draft.preview.problems();
            if (!problems.isEmpty()) {
                var first=problems.getFirst();
                editor.button(g,"quest-issues",first.pointer()+" · "+first.message()+(problems.size()>1?" · +"+(problems.size()-1):""),
                        new Box(x,y+58,w,TEXT),draft.page==Page.ISSUES);
            }
            y+=problems.isEmpty()?62:85;
            editor.button(g,"quest-discard","Vorschau verwerfen",new Box(x,y,150,TEXT),false);
            y+=36;
            fields.keySet().removeIf(id->id.startsWith(FIELD) && !draft.inputs.containsKey(id));
            switch (draft.page) {
                case FLOW -> drawFlow(g,editor,draft,x,y,w,bottom);
                case GOALS -> drawGoals(g,editor,draft,x,y,w,bottom,fields);
                case DIALOGUES -> drawDialogues(g,editor,draft,x,y,w,bottom,fields);
                case REWARD -> drawReward(g,editor,draft,x,y,w,bottom,fields);
                case ISSUES -> drawRows(g,editor,draft,draft.preview.problems().stream().map(problem->
                        Map.entry("",project.document(problem.owner()).map(definition->definition.path()+" ").orElse("")
                                +problem.pointer()+" · "+problem.message())).toList(),x,y,w,bottom);
            }
        } finally { g.dispose(); }
    }

    private void drawFlow(Graphics2D g,ProjectEditorWorkspace editor,Draft draft,int x,int y,int w,int bottom) {
        int col=Math.max(1,w/4);
        int height=TEXT+3, gap=Math.min(28,col/4);
        var stages=List.of(QuestFlow.Step.OFFER,QuestFlow.Step.ACTIVE,QuestFlow.Step.READY,QuestFlow.Step.DONE);
        var nodes=new LinkedHashMap<QuestFlow.Step,Box>();
        for (int i=0;i<stages.size();i++) {
            nodes.put(stages.get(i),new Box(x+i*col,y,col-gap,height));
        }
        nodes.put(QuestFlow.Step.ABANDONED,new Box(x+col,y+height+23,col*2-gap,height));
        for (var edge:draft.preview.transitions()) {
            var from=nodes.get(edge.from());
            var to=nodes.get(edge.to());
            if (edge.from()==edge.to()) continue;
            if (from.y()==to.y() && from.x()<to.x()) {
                arrow(g,from.x()+from.width(),from.y()+height/2,to.x(),to.y()+height/2);
            } else if (from.y()<to.y()) {
                int middle=from.x()+from.width()/2;
                arrow(g,middle,from.y()+height,middle,to.y());
            } else if (from.y()>to.y()) {
                int destination=to.x()+to.width()/2;
                int turn=from.y()+height/2;
                g.setColor(ToolPaint.GOLD);
                g.drawLine(from.x(),turn,destination,turn);
                arrow(g,destination,turn,destination,to.y()+height);
            } else {
                int start=from.x()+from.width()/2;
                int end=to.x()+to.width()/2;
                g.setColor(ToolPaint.GOLD);
                g.drawLine(start,from.y(),start,from.y()-10);
                g.drawLine(start,from.y()-10,end,from.y()-10);
                arrow(g,end,from.y()-10,end,to.y());
            }
        }
        nodes.forEach((stage,box)->node(g,stage,draft.step,box));
        y+=height*2+30;
        editor.button(g,"quest-reset-run","Probe neu starten",new Box(x,y,146,TEXT),false);
        y+=38;
        var rows=new ArrayList<Map.Entry<String,String>>();
        if (draft.step==QuestFlow.Step.ACTIVE) for (var goal:draft.preview.objectives())
            rows.add(Map.entry(COLLECT+goal.key(),(draft.collected.contains(goal.key())?"✓  ":"○  ")
                    +goal.label()+" · "+goal.required()));
        for (var edge:draft.preview.transitions()) if (edge.from()==draft.step)
            rows.add(Map.entry("quest-transition:"+edge.to().name(),edge.action()+" → "+label(edge.to())));
        if (draft.step==QuestFlow.Step.DONE) {
            var reward=draft.preview.reward();
            rows.add(Map.entry("",reward.xp()+" EP · "+reward.copper()+" Kupfer · "+reward.items().size()+" Gegenstandsarten"));
        }
        drawRows(g,editor,draft,rows,x,y,w,bottom);
    }

    private void drawGoals(Graphics2D g,ProjectEditorWorkspace editor,Draft draft,int x,int y,int w,int bottom,
                           Map<String,EntryField> fields) {
        var goals=source(draft,draft.quest).path("objectives");
        editor.button(g,"quest-add-objective","Sammelziel +",new Box(x,y,123,TEXT),false);
        if (goals.size()>1) editor.button(g,"quest-remove-objective","Ziel entfernen",new Box(x+130,y,128,TEXT),false);
        int choice=goalIndex(goals,draft.objective);
        if (choice>0) editor.button(g,"quest-prev-goal","‹",new Box(x+267,y,30,TEXT),false);
        if (choice>=0 && choice<goals.size()-1) editor.button(g,"quest-next-goal","›",new Box(x+302,y,30,TEXT),false);
        y+=LINE;
        int half=Math.max(1,w/Math.min(4,Math.max(1,goals.size())));
        for (int i=0;i<Math.min(goals.size(),4);i++) {
            int index=choice>=4?Math.max(0,choice-3)+i:i;
            if (index>=goals.size()) break;
            String key=goals.get(index).path("key").asText();
            editor.button(g,"quest-objective:"+key,key,new Box(x+i*half,y,half-4,TEXT),index==choice);
        }
        y+=LINE+4;
        if (choice<0) return;
        String prefix="/objectives/"+choice;
        var editable=List.of(
                Map.entry("Kennung",prefix+"/key"),Map.entry("Name ("+draft.preview.defaultLocale()+")",prefix+"/name/"+draft.preview.defaultLocale()),
                Map.entry("Quelle",prefix+"/source"),Map.entry("Gegenstand",prefix+"/item"),Map.entry("Benötigte Anzahl",prefix+"/required"),
                Map.entry("Mengen und Wahrscheinlichkeiten (BP)",prefix+"/quantities"),
                Map.entry("Persönlicher Anspruch",prefix+"/per"),Map.entry("Fortschritt",prefix+"/progress"),Map.entry("Bereinigung",prefix+"/purge"),
                Map.entry("Annahme und Abgabeorte", "/offerAndReturn"));
        drawInputs(g,editor,draft,fields,draft.quest,editable,Set.of(prefix+"/required",prefix+"/quantities","/offerAndReturn"),x,y,w,bottom);
    }

    private void drawDialogues(Graphics2D g,ProjectEditorWorkspace editor,Draft draft,int x,int y,int w,int bottom,
                               Map<String,EntryField> fields) {
        var contacts=draft.preview.contacts();
        var found=contacts.stream().filter(contact->contact.dialogue()!=null)
                .filter(contact->contact.dialogue().toString().equals(draft.contact)).findFirst()
                .orElseGet(()->contacts.stream().filter(contact->contact.dialogue()!=null).findFirst().orElse(null));
        if (found==null) return;
        var buttons=new ArrayList<Map.Entry<String,String>>();
        for (var contact:contacts) if (contact.dialogue()!=null)
            buttons.add(Map.entry("quest-dialogue:"+contact.dialogue(),contact.levelPath()+" #"+contact.placement()));
        int per=Math.max(1,w/buttons.size());
        for (int i=0;i<buttons.size();i++) {
            var button=buttons.get(i);
            editor.button(g,button.getKey(),button.getValue(),new Box(x+i*per,y,per-4,TEXT),
                    button.getKey().endsWith(found.dialogue().toString()));
        }
        y+=LINE;
        var languages=new LinkedHashSet<>(found.texts().keySet());
        languages.add(draft.preview.defaultLocale());
        int offset=0;
        for (String locale:languages) {
            editor.button(g,"quest-language:"+locale,locale,new Box(x+offset,y,49,TEXT),locale.equals(draft.locale));
            offset+=53;
        }
        y+=LINE+4;
        var texts=List.of("greeting","offer","accepted","declined","active","ready","deliver","done");
        String base="/texts/"+draft.locale+"/";
        var entries=texts.stream().map(text->Map.entry(speech(text),base+text)).toList();
        drawInputs(g,editor,draft,fields,found.dialogue(),entries,Set.of(),x,y,w,bottom);
    }

    private void drawReward(Graphics2D g,ProjectEditorWorkspace editor,Draft draft,int x,int y,int w,int bottom,
                            Map<String,EntryField> fields) {
        List<Map.Entry<String,String>> reward=List.of(Map.entry("Erfahrungspunkte","/reward/xp"),
                Map.entry("Kupfer","/reward/copper"),Map.entry("Gegenstandsbelohnungen","/reward/items"));
        drawInputs(g,editor,draft,fields,draft.quest,reward,Set.of("/reward/xp","/reward/copper","/reward/items"),x,y,w,bottom);
    }

    private void drawInputs(Graphics2D g,ProjectEditorWorkspace editor,Draft draft,Map<String,EntryField> fields,UUID owner,
                            List<Map.Entry<String,String>> rows,Set<String> json,int x,int y,int w,int bottom) {
        draft.rows=rows.size();
        var data=source(draft,owner);
        for (int i=draft.scroll;i<rows.size() && y+FORM<=bottom;i++,y+=FORM) {
            var row=rows.get(i);
            String pointer=row.getValue();
            String key=owner+pointer;
            boolean text=!json.contains(pointer);
            var id=FIELD+key;
            var value=data.at(pointer);
            var input=draft.inputs.computeIfAbsent(id,ignored->{
                var field=new EntryField(false,65_536);
                field.value(value.isMissingNode()?pointer.equals("/reward/items")?"[]":"":text?value.asText():value.toString());
                return new Input(new Address(owner,pointer,text),field);
            });
            fields.put(id,input.field());
            line(g,row.getKey(),x,y,w,ToolPaint.CREAM);
            editor.drawFormInput(g,id,new Box(x,y+21,w-107,TEXT));
            editor.button(g,SET+key,"In Vorschau",new Box(x+w-102,y+21,102,TEXT),false);
        }
    }

    private static void drawRows(Graphics2D g,ProjectEditorWorkspace editor,Draft draft,List<Map.Entry<String,String>> rows,
                                 int x,int y,int w,int bottom) {
        draft.rows=rows.size();
        for (int i=draft.scroll;i<rows.size() && y+LINE<=bottom;i++,y+=LINE) {
            var row=rows.get(i);
            if (row.getKey().isEmpty()) line(g,row.getValue(),x,y,w,ToolPaint.CREAM);
            else editor.button(g,row.getKey(),row.getValue(),new Box(x,y,w,TEXT),false);
        }
    }

    private static void node(Graphics2D g,QuestFlow.Step step,QuestFlow.Step current,Box box) {
        g.setColor(step==current?new Color(0x285660):new Color(0x1a303e));
        g.fillRect(box.x(),box.y(),box.width(),box.height());
        g.setColor(step==current?ToolPaint.GOLD:new Color(0x45646b));
        g.drawRect(box.x(),box.y(),box.width()-1,box.height()-1);
        ProjectEditorWorkspace.clipped(g,label(step),box,step==current?ToolPaint.GOLD:ToolPaint.CREAM,13);
    }

    private static void arrow(Graphics2D g,int fromX,int fromY,int toX,int toY) {
        g.setColor(ToolPaint.GOLD);
        g.drawLine(fromX,fromY,toX,toY);
        if (fromY==toY) {
            int stem=fromX<toX?toX-5:toX+5;
            g.drawLine(stem,toY-4,toX,toY);
            g.drawLine(stem,toY+4,toX,toY);
        } else {
            int stem=fromY<toY?toY-5:toY+5;
            g.drawLine(toX-4,stem,toX,toY);
            g.drawLine(toX+4,stem,toX,toY);
        }
    }

    private static String label(QuestFlow.Step step) {
        return switch (step) {
            case OFFER -> "Angebot";
            case ACTIVE -> "Angenommen";
            case READY -> "Bereit zur Abgabe";
            case DONE -> "Abgeschlossen";
            case ABANDONED -> "Abgebrochen";
        };
    }

    private static String speech(String field) {
        return switch (field) {
            case "greeting" -> "Begrüßung";
            case "offer" -> "Angebot";
            case "accepted" -> "Annahme";
            case "declined" -> "Ablehnung";
            case "active" -> "Laufendes Ziel";
            case "ready" -> "Entgegennahme";
            case "deliver" -> "Abgabe";
            default -> "Abschluss";
        };
    }

    private static void line(Graphics2D g,String value,int x,int y,int w,Color color) {
        ProjectEditorWorkspace.clipped(g,Objects.toString(value,""),new Box(x,y,w,TEXT),color,13);
    }
}
