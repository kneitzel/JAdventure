package org.jadv.client.authoring;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.WorldDocuments;
import de.jadventure.world.content.exchange.ContentPackage;
import java.awt.Graphics2D;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolPaint;
import org.jadv.protocol.message.Game;

import static org.jadv.client.workspace.tools.Tools.Box;

/** Schema form, reference navigation and checked single-definition import in the standalone editor. */
final class DefinitionEditorPanel {
    private static final String FIELD="field:", APPLY="field-apply:", RESET="field-reset:", USE="use:";
    private static final int FIELD_HEIGHT=75, ROW=29;

    private enum Page { FIELDS, RENAME, DELETE, ADD, IMPORT }

    private final Map<String,EntryField> inputs=new LinkedHashMap<>();
    private Page page=Page.FIELDS;
    private WorldDocuments loadedProject;
    private UUID selected;
    private WorldDocuments.ImportPreview preview;
    private ContentPackage.Snapshot snapshot;
    private boolean form;
    private int scroll,visibleRows;

    boolean form() { return form; }
    boolean action(String id) { return owns(id) || id.startsWith(APPLY) || id.startsWith(RESET) || id.startsWith(USE); }
    boolean owns(String id) { return id.startsWith("definition-") || id.startsWith("import-"); }
    boolean wheel(int delta) {
        if (!form) return false;
        scroll=Math.clamp(scroll-delta*2,0,Math.max(0,visibleRows-1));
        return true;
    }

    void select(WorldDocuments project,UUID id,Map<String,EntryField> workspaceFields) {
        if (project==loadedProject && java.util.Objects.equals(id,selected)) return;
        if (project!=loadedProject) form=false;
        loadedProject=project;
        selected=id;
        clearFields(workspaceFields);
        page=Page.FIELDS;
        scroll=0;
        preview=null;
        snapshot=null;
    }

    void changed(Map<String,EntryField> workspaceFields) {
        var ids=inputs.keySet().stream().filter(key->key.startsWith(FIELD)).toList();
        ids.forEach(key->{ inputs.remove(key); workspaceFields.remove(key); });
    }

    void inputChanged(String field) {
        if ("definition-filter".equals(field)) scroll=0;
        if ("import-source".equals(field) || "import-approvals".equals(field)) {
            snapshot=null;
            preview=null;
            scroll=0;
        } else if ("import-selection".equals(field)) {
            preview=null;
            scroll=0;
        }
    }

    private void clearFields(Map<String,EntryField> workspaceFields) {
        inputs.keySet().forEach(workspaceFields::remove);
        inputs.clear();
    }

    void act(String id,ProjectEditorWorkspace ui,WorldDocuments project,UUID document,
             Map<String,EntryField> workspaceFields) {
        try {
            if (id.startsWith(USE)) {
                ui.openTab(UUID.fromString(id.substring(USE.length())));
                return;
            }
            if (id.startsWith(APPLY) || id.startsWith(RESET)) {
                boolean reset=id.startsWith(RESET);
                String pointer=id.substring((reset?RESET:APPLY).length());
                if (ui.rawProblem(document)) throw new IllegalArgumentException("Zuerst den ungültigen JSON-Entwurf korrigieren.");
                if (reset ? project.reset(document,pointer) : project.field(document,pointer,json(text(FIELD+pointer)))) {
                    changed(workspaceFields);
                    ui.structuredEdit("Definition bearbeitet.");
                } else ui.report(reset?"Das Feld hat keinen lokalen Wert.":"Der Feldwert ist unverändert oder für dieses Feld unzulässig.");
                return;
            }
            switch (id) {
                case "definition-form" -> { form=true; page=Page.FIELDS; scroll=0; }
                case "definition-source" -> form=false;
                case "definition-fields" -> { page=Page.FIELDS; scroll=0; }
                case "definition-rename" -> {
                    page=Page.RENAME;
                    input(ui,workspaceFields,"definition-path",project.document(document).orElseThrow().path()).value(
                            project.document(document).orElseThrow().path());
                }
                case "definition-delete" -> page=Page.DELETE;
                case "definition-add" -> page=Page.ADD;
                case "definition-import" -> {
                    page=Page.IMPORT;
                    preview=null;
                    snapshot=null;
                    scroll=0;
                }
                case "definition-confirm" -> {
                    if (ui.rawProblem(document)) throw new IllegalArgumentException("Zuerst den ungültigen JSON-Entwurf korrigieren.");
                    if (page==Page.RENAME) {
                        if (!project.rename(document,text("definition-path").strip())) {
                            ui.report("Name wurde beibehalten.");
                            return;
                        }
                        ui.structuredEdit("Definition umbenannt. Verweise wurden aktualisiert.");
                    } else if (page==Page.DELETE) {
                        if (!project.delete(document)) {
                            ui.report("Definition kann nicht gelöscht werden. Bitte ihre Verwendungen prüfen.");
                            return;
                        }
                        ui.structuredEdit("Definition gelöscht.");
                    } else if (page==Page.ADD) {
                        WorldProject.Kind kind=WorldProject.Kind.valueOf(text("definition-kind").strip().toUpperCase(Locale.ROOT));
                        var data=json(text("definition-new-fields"));
                        if (!(data instanceof com.fasterxml.jackson.databind.node.ObjectNode object))
                            throw new IllegalArgumentException("Die Startfelder als JSON-Objekt eingeben.");
                        UUID created=project.add(kind,text("definition-new-path").strip(),object);
                        ui.structuredEdit("Definition angelegt.");
                        ui.openTab(created);
                    }
                    page=Page.FIELDS;
                    scroll=0;
                }
                case "import-load" -> {
                    preview=null;
                    snapshot=ContentPackage.snapshot(Path.of(text("import-source")),ui.approvals("import-approvals"));
                    scroll=0;
                }
                case "import-preview" -> {
                    if (snapshot==null) snapshot=ContentPackage.snapshot(Path.of(text("import-source")),ui.approvals("import-approvals"));
                    preview=project.previewImport(snapshot,selection(),ui.approvals("import-approvals"));
                    scroll=0;
                }
                case "import-apply" -> {
                    if (preview==null || !preview.applicable() || !project.applyImport(preview))
                        throw new IllegalArgumentException("Zuerst eine anwendbare Einzelimport-Vorschau prüfen.");
                    UUID imported=preview.selected();
                    ui.structuredEdit("Auswahl und Abhängigkeiten importiert.");
                    ui.openTab(imported);
                    page=Page.FIELDS;
                    scroll=0;
                }
                default -> {
                    if (id.startsWith("import-entry:") && preview==null) {
                        input(ui,workspaceFields,"import-selection","").value(id.substring("import-entry:".length()));
                    }
                }
            }
        } catch (IOException | IllegalArgumentException failure) {
            ui.report(failure.getMessage());
        }
    }

    private UUID selection() {
        String choice=text("import-selection").strip();
        return snapshot.edition().definitions().stream().filter(definition->definition.id().toString().equals(choice)
                || definition.path().equals(choice))
                .map(WorldProject.Definition::id).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Eine Definition aus dem Paket auswählen."));
    }

    private static JsonNode json(String text) throws IOException {
        JsonNode value=Game.JSON.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readTree(text);
        if (value==null || value.isMissingNode()) throw new IllegalArgumentException("Einen gültigen JSON-Wert eingeben.");
        return value;
    }

    private String text(String id) {
        var input=inputs.get(id);
        return input==null?"":input.value();
    }

    private EntryField input(ProjectEditorWorkspace ui,Map<String,EntryField> workspaceFields,String id,String initial) {
        return inputs.computeIfAbsent(id,key->{
            var input=new EntryField(false,key.startsWith(FIELD) || key.equals("definition-new-fields")?65_536:4_096);
            input.value(initial);
            workspaceFields.put(key,input);
            return input;
        });
    }

    void draw(Graphics2D g,ProjectEditorWorkspace ui,WorldDocuments project,UUID document,Box box,
              Map<String,EntryField> workspaceFields) {
        select(project,document,workspaceFields);
        int x=box.x()+8,y=box.y()+4,w=box.width()-16;
        if (!form) {
            ui.button(g,"definition-form","Felder",new Box(x,y,82,27),false);
            return;
        }
        var buttons=List.of(Map.entry("definition-source","JSON"),Map.entry("definition-fields","Felder"),
                Map.entry("definition-rename","Umbenennen"),Map.entry("definition-delete","Löschen"),
                Map.entry("definition-add","Anlegen"),Map.entry("definition-import","Einzelimport"));
        int button=0;
        for (var entry:buttons) {
            int left=x+button*w/buttons.size(),right=x+(++button)*w/buttons.size();
            ui.button(g,entry.getKey(),entry.getValue(),new Box(left,y,right-left-3,27),false);
        }
        int bottom=box.y()+box.height();
        y+=34;
        switch (page) {
            case FIELDS -> drawFields(g,ui,project,document,x,y,w,bottom,workspaceFields);
            case RENAME -> {
                drawInput(g,ui,workspaceFields,"definition-path","Projektpfad",text("definition-path"),x,y,w);
                ui.button(g,"definition-confirm","Umbenennen",new Box(x,y+54,145,27),false);
            }
            case DELETE -> {
                var definition=project.document(document).orElseThrow();
                line(g,"Definition und ihre Projektdatei löschen?",x,y,w);
                line(g,definition.path(),x,y+ROW,w);
                ui.button(g,"definition-confirm","Löschen bestätigen",new Box(x,y+2*ROW,185,27),false);
            }
            case ADD -> {
                drawInput(g,ui,workspaceFields,"definition-kind","Definitionsart (z. B. NPCS)", "NPCS",x,y,w);
                drawInput(g,ui,workspaceFields,"definition-new-path","Projektpfad", "",x,y+49,w);
                drawInput(g,ui,workspaceFields,"definition-new-fields","Startfelder als JSON", "{}",x,y+98,w);
                ui.button(g,"definition-confirm","Anlegen",new Box(x,y+151,145,27),false);
            }
            case IMPORT -> drawImport(g,ui,x,y,w,bottom,workspaceFields);
        }
    }

    private void drawFields(Graphics2D g,ProjectEditorWorkspace ui,WorldDocuments project,UUID document,
                            int x,int y,int w,int bottom,Map<String,EntryField> workspaceFields) {
        drawInput(g,ui,workspaceFields,"definition-filter","Feld oder Verwendung suchen","",x,y,w);
        y+=51;
        String query=text("definition-filter").strip().toLowerCase(Locale.ROOT);
        try {
            var fields=project.fields(document).stream().filter(field->(field.pointer()+" "+field.name())
                    .toLowerCase(Locale.ROOT).contains(query)).toList();
            var uses=new LinkedHashMap<UUID,WorldDocuments.Use>();
            project.uses(document).stream().filter(use->(use.path()+" "+use.field()).toLowerCase(Locale.ROOT).contains(query))
                    .forEach(use->uses.putIfAbsent(use.owner(),use));
            var usages=List.copyOf(uses.values());
            visibleRows=fields.size()+usages.size();
            for (int i=scroll;i<visibleRows;i++) {
                if (i<fields.size()) {
                    if (y+FIELD_HEIGHT>bottom) break;
                    drawField(g,ui,workspaceFields,fields.get(i),x,y,w);
                    y+=FIELD_HEIGHT;
                } else {
                    if (y+ROW>bottom) break;
                    var use=usages.get(i-fields.size());
                    ui.button(g,USE+use.owner(),"Verwendet in "+use.path()+" · "+use.field(),new Box(x,y,w,26),false);
                    y+=ROW;
                }
            }
        } catch (IllegalArgumentException failure) {
            line(g,failure.getMessage(),x,y,w);
        }
    }

    private void drawField(Graphics2D g,ProjectEditorWorkspace ui,Map<String,EntryField> workspaceFields,
                           WorldDocuments.Field field,int x,int y,int w) {
        String type=field.localized()?"Übersetzungen":field.schema().path("type").asText("JSON");
        line(g,field.pointer()+" · "+type+(field.required()?" · Pflicht":""),x,y,w);
        var effective=field.effective();
        line(g,"Effektiv "+(present(effective)?effective.toString():"∅")+" · "+java.util.Objects.toString(field.origin(),"kein Wert"),x,y+20,w);
        var authored=field.authored();
        var value=present(authored)?authored:effective;
        String id=FIELD+field.pointer();
        input(ui,workspaceFields,id,present(value)?value.toString():"");
        int buttons=Math.min(192,w/2),apply=buttons/2;
        ui.drawFormInput(g,id,new Box(x,y+43,w-buttons-5,25));
        ui.button(g,APPLY+field.pointer(),"Übernehmen",new Box(x+w-buttons,y+43,apply-3,25),false);
        ui.button(g,RESET+field.pointer(),"Zurücksetzen",new Box(x+w-buttons+apply,y+43,buttons-apply,25),false);
    }

    private void drawImport(Graphics2D g,ProjectEditorWorkspace ui,int x,int y,int w,int bottom,
                            Map<String,EntryField> workspaceFields) {
        drawInput(g,ui,workspaceFields,"import-source","Geprüftes Exportverzeichnis","",x,y,w);
        drawInput(g,ui,workspaceFields,"import-approvals","Freigabeliste für Medien (optional)","",x,y+48,w);
        drawInput(g,ui,workspaceFields,"import-selection","Projektpfad oder UUID der Auswahl","",x,y+96,w);
        int col=w/3;
        ui.button(g,"import-load","Paket öffnen",new Box(x,y+146,col-4,25),false);
        ui.button(g,"import-preview","Vorschau",new Box(x+col,y+146,col-4,25),false);
        if (preview!=null && preview.applicable())
            ui.button(g,"import-apply","Importieren",new Box(x+2*col,y+146,w-2*col,25),false);
        y+=177;
        var rows=new ArrayList<Map.Entry<String,String>>();
        if (preview!=null) {
            for (String problem:preview.problems()) rows.add(Map.entry("",problem));
            for (var entry:preview.entries()) rows.add(Map.entry("import-entry:"+entry.id(),
                    (entry.reusable()?"Vorhanden  ":"Import  ")+entry.path()));
            for (String medium:preview.media()) rows.add(Map.entry("","Geprüftes Medium  "+medium));
        } else if (snapshot!=null) {
            for (var entry:snapshot.edition().definitions()) if (entry.kind()!=WorldProject.Kind.WORLD)
                rows.add(Map.entry("import-entry:"+entry.id(),entry.path()));
        }
        visibleRows=rows.size();
        for (int i=scroll;i<rows.size() && y+ROW<=bottom;i++,y+=ROW) {
            var row=rows.get(i);
            if (row.getKey().isEmpty()) line(g,row.getValue(),x,y,w);
            else ui.button(g,row.getKey(),row.getValue(),new Box(x,y,w,26),false);
        }
    }

    private void drawInput(Graphics2D g,ProjectEditorWorkspace ui,Map<String,EntryField> workspaceFields,
                           String id,String label,String initial,int x,int y,int w) {
        line(g,label,x,y,w);
        input(ui,workspaceFields,id,initial);
        ui.drawFormInput(g,id,new Box(x,y+21,w,25));
    }

    private static boolean present(JsonNode node) { return node!=null && !node.isMissingNode(); }

    private static void line(Graphics2D g,String text,int x,int y,int w) {
        ProjectEditorWorkspace.clipped(g,text,new Box(x,y,w,22),ToolPaint.CREAM,13);
    }
}
