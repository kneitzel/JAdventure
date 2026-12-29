package org.jadv.client.authoring;

import com.fasterxml.jackson.core.type.TypeReference;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.WorldDocuments;
import java.awt.Color;
import java.awt.Graphics2D;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.client.authoring.level.LevelEditorPanel;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolPaint;
import org.jadv.protocol.message.Game;
import org.lwjgl.sdl.SDLKeyboard;

import static org.jadv.client.workspace.tools.Tools.Box;
import static org.jadv.client.workspace.tools.Tools.Dock;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Project windows, document commands and the shared paint and hit rectangles of the standalone editor. */
public final class ProjectEditorWorkspace {
    private static final Color BACKGROUND=new Color(0x0c1b22);
    private static final Color PANEL=new Color(0x122934);
    private static final Color HEADER=new Color(0x1a4049);
    private static final Color EDGE=new Color(0x45646b);
    private static final Color ERROR=new Color(0xffa995);
    private static final int BAR=51, FOOTER=30, ROW=25, TAB=34, GRIP=8;
    private static final long FILE_CHECK=TimeUnit.SECONDS.toNanos(1);

    private enum Start {
        OPEN("Öffnen"), NEW("Neu"), COPY("Kopie"), IMPORT("Aus Paket");
        final String label;
        Start(String label) { this.label=label; }
    }

    private enum Pane {
        PROPERTIES("Eigenschaften"), MESSAGES("Meldungen"), PROBLEMS("Probleme");
        final String label;
        Pane(String label) { this.label=label; }
        String key() { return "dock-"+name().toLowerCase(Locale.ROOT); }
    }

    private enum Prompt { NONE, SWITCH, EXIT, EXTERNAL }

    /** One folder or definition row in the project tree. */
    private record TreeRow(String folder,WorldProject.Definition definition,int depth) {}

    private final DefinitionEditorPanel definitionPanel=new DefinitionEditorPanel();
    private final QuestEditorPanel questPanel=new QuestEditorPanel();
    private BudgetEditorPanel budgetEditor;
    private final EditorPlayPreview preview;
    private final RecentWorldProjects recent;
    private final Path initial;
    private final Runnable exit;
    private final LinkedHashMap<String,Box> controls=new LinkedHashMap<>();
    private final Map<String,EntryField> fields=new LinkedHashMap<>();
    private final Map<UUID,EditorDefinitionText> editors=new LinkedHashMap<>();
    private final Map<UUID,String> rawErrors=new LinkedHashMap<>();
    private final List<UUID> tabs=new ArrayList<>();
    private final List<String> messages=new ArrayList<>();
    private final Set<String> collapsed=new HashSet<>();
    private final Map<Pane,Dock> placements=new EnumMap<>(Pane.class);
    private final Map<Dock,Pane> selectedPanes=new EnumMap<>(Dock.class);
    private WorldDocuments project;
    private WorldDocuments.Validation validation;
    private LevelEditorPanel levelEditor;
    private UUID selected;
    private long window,nextCheck;
    private int width,height,leftSize=258,rightSize=258,bottomSize=155,treeScroll,tabScroll,paneScroll;
    private int pressX,pressY,dragSize;
    private String focused,pressed;
    private boolean redraw=true,chooser=true;
    private Start start=Start.OPEN;
    private Prompt prompt=Prompt.NONE;
    private List<String> external=List.of();
    private List<Path> shownRecent=List.of();
    private String message="";
    private Box treeBox,tabBar,paneBody,definitionBox,questBox;

    /** @param recent separate editor history @param initial optional initial world @param exit close the jME application
     * @param launcher game entry point used for previews */
    public ProjectEditorWorkspace(RecentWorldProjects recent,Path initial,Runnable exit,Class<?> launcher) {
        preview=new EditorPlayPreview(launcher);
        this.recent=recent;
        this.initial=initial;
        this.exit=exit;
        for (String id:List.of("source","destination","name","locale","approvals","filter","preview-rank"))
            fields.put(id,new EntryField(false,4_096));
        fields.get("name").value("Neue Welt");
        fields.get("locale").value("de");
        fields.get("preview-rank").value("1");
        placements.put(Pane.PROPERTIES,Dock.RIGHT);
        placements.put(Pane.MESSAGES,Dock.BOTTOM);
        placements.put(Pane.PROBLEMS,Dock.BOTTOM);
        selectedPanes.put(Dock.RIGHT,Pane.PROPERTIES);
        selectedPanes.put(Dock.BOTTOM,Pane.MESSAGES);
    }

    /** @param window native SDL text-input target */
    public void opened(long window) {
        this.window=window;
        if (initial!=null) {
            fields.get("source").value(initial.toString());
            openProject();
        }
    }

    /** @param width logical window width @param height logical window height */
    public void layout(int width,int height) {
        this.width=width;
        this.height=height;
        pressed=null;
        redraw=true;
    }

    /** @return current logical viewport width */
    public int width() { return width; }
    /** @return current logical viewport height */
    public int height() { return height; }
    /** @return whether the overlay needs painting during this frame */
    public boolean repaint() {
        boolean changed=redraw;
        redraw=false;
        return changed;
    }
    /** @param id painted control @return logical bounds from the current drawing */
    public Box control(String id) { return controls.get(id); }

    /** @param point world position @return the active level panel's rendered point, or null */
    public java.awt.Point levelPoint(org.jadv.protocol.terrain.Point point) {
        var editor=activeLevel();
        return editor==null?null:editor.screen(point);
    }

    /** @return the active level status line, or an empty string */
    public String levelStatus() {
        var editor=activeLevel();
        return editor==null?"":editor.status();
    }

    public String balanceStatus() {
        return budgetEditor==null?"":budgetEditor.status();
    }

    /** @param now monotonic render time; filesystem checks are independent of frame rate */
    public void tick(long now) {
        if (budgetEditor!=null && budgetEditor.poll()) redraw=true;
        if (preview.changed(selected)) redraw=true;
        if (project!=null && !chooser && now>=nextCheck) {
            nextCheck=now+FILE_CHECK;
            checkFiles();
        }
    }

    /** Reconcile on window focus without replacing a dirty project or invalid source buffer. */
    public void checkFiles() {
        if (project==null || chooser) return;
        try {
            var result=project.refresh(!rawErrors.isEmpty() || questPanel.dirty());
            switch (result.status()) {
                case CONFLICT -> external(result.paths());
                case RELOADED -> {
                    external=List.of();
                    syncEditors();
                    report("Geänderte Projektdateien neu geladen.");
                }
                case UNCHANGED -> { }
            }
        } catch (IOException failure) {
            report(failure.getMessage());
        }
    }

    /** Close a clean editor and ask before discarding an unsaved project. */
    public void requestClose() {
        if (changed()) ask(Prompt.EXIT);
        else finish();
    }

    private void finish() {
        if (budgetEditor!=null) budgetEditor.close();
        exit.run();
    }

    /** Clears native focus and incomplete gestures when the editor window loses focus. */
    public void blur() {
        focus(null,null,0);
        if (levelEditor!=null) levelEditor.blur();
        if (budgetEditor!=null) budgetEditor.cancelDrag();
        pressed=null;
        redraw=true;
    }

    /** @param x pointer column @param y pointer row */
    public void press(int x,int y) {
        pressed=hit(x,y);
        pressX=x;
        pressY=y;
        if (pressed==null) return;
        var level=activeLevel();
        if (level!=null && panelAction(pressed)) {
            focus(null,null,0);
            level.press(pressed,x,y,window);
            redraw=true;
            return;
        }
        if (level!=null) level.blur();
        Box target=controls.get(pressed);
        var budget=activeBudget();
        if (budget!=null && budget.press(pressed,target,x)) {
            focus(null,null,0);
            redraw=true;
            return;
        }
        if (fields.containsKey(pressed) || "document".equals(pressed)) focus(pressed,target,x);
        dragSize=switch (pressed) {
            case "resize-left" -> leftSize;
            case "resize-right" -> rightSize;
            case "resize-bottom" -> bottomSize;
            default -> 0;
        };
        redraw=true;
    }

    /** @param x pointer column @param y pointer row */
    public void motion(int x,int y) {
        var budget=activeBudget();
        if (budget!=null && budget.motion(x)) {
            redraw=true;
            return;
        }
        var level=activeLevel();
        if (level!=null && prompt==Prompt.NONE && (pressed==null || panelAction(pressed))) {
            level.motion(x,y);
            redraw=true;
            return;
        }
        if (pressed==null) return;
        if (fields.containsKey(pressed)) {
            var box=controls.get(pressed);
            if (box!=null) fields.get(pressed).drag(x-box.x());
        } else switch (pressed) {
            case "document" -> {
                var box=controls.get(pressed);
                if (box!=null && activeText()!=null) activeText().pointer(box,x,y,true);
            }
            case "resize-left" -> leftSize=clamp(dragSize+x-pressX,130,Math.max(130,width/2));
            case "resize-right" -> rightSize=clamp(dragSize+pressX-x,130,Math.max(130,width/2));
            case "resize-bottom" -> bottomSize=clamp(dragSize+pressY-y,90,Math.max(90,height/2));
            default -> { }
        }
        redraw=true;
    }

    /** @param x pointer column @param y pointer row */
    public void release(int x,int y) {
        if (pressed==null) return;
        String action=pressed;
        pressed=null;
        var budget=activeBudget();
        if (budget!=null && action.startsWith("balance-share:")) {
            budget.release(action,x,this);
            redraw=true;
            return;
        }
        var level=activeLevel();
        if (level!=null && panelAction(action)) {
            if (level.release(action,action.equals(hit(x,y)),x,y)) syncEditors();
            var jump=level.takeJump();
            if (jump!=null) {
                openTab(jump.level());
                showLevel();
                level.centre(jump.point());
            }
            redraw=true;
            return;
        }
        if (action.startsWith("dock-") && Math.abs(x-pressX)+Math.abs(y-pressY)>=12) {
            if (y>=height*3/4) dock(pane(action),Dock.BOTTOM);
            else if (x<width/3) dock(pane(action),Dock.LEFT);
            else if (x>=width*2/3) dock(pane(action),Dock.RIGHT);
            return;
        }
        if (action.equals(hit(x,y)) && !fields.containsKey(action) && !"document".equals(action)) {
            focus(null,null,0);
            act(action);
        }
        redraw=true;
    }

    /** @param x pointer column @param y pointer row @param delta native wheel amount */
    public void wheel(int x,int y,int delta) {
        if (prompt!=Prompt.NONE || chooser || delta==0) return;
        if (treeBox!=null && treeBox.contains(x,y)) treeScroll=Math.max(0,treeScroll-delta*3);
        else if (tabBar!=null && tabBar.contains(x,y)) tabScroll=clamp(tabScroll-delta,0,Math.max(0,tabs.size()-1));
        else if (paneBody!=null && paneBody.contains(x,y)) paneScroll=Math.max(0,paneScroll-delta*3);
        else if (preview.shown(selected)) { }
        else if (activeLevel()!=null) activeLevel().wheel(x,y,delta);
        else if (questBox!=null && questBox.contains(x,y) && questPanel.wheel(delta)) { }
        else if (activeBudget()!=null && activeBudget().wheel(x,y,delta)) { }
        else if (definitionBox!=null && definitionBox.contains(x,y) && definitionPanel.wheel(delta)) { }
        else if (activeText()!=null) activeText().scroll(-delta*3);
        redraw=true;
    }

    /** @param value SDL text @param commit true after the input method accepts the text */
    public void text(String value,boolean commit) {
        if (prompt!=Prompt.NONE) return;
        if (activeLevel()!=null && activeLevel().editing()) {
            activeLevel().text(value,commit);
            redraw=true;
            return;
        }
        var field=fields.get(focused);
        if (field!=null) {
            if (commit) {
                field.text(value);
                if ("filter".equals(focused)) treeScroll=0;
                definitionPanel.inputChanged(focused);
            } else field.editing(value);
        } else if ("document".equals(focused) && activeText()!=null) {
            if (commit) {
                if (activeText().insert(value)) edit();
            } else activeText().editing(value);
        }
        redraw=true;
    }

    /** @param key SDL key code @param modifiers SDL modifier bits @param repeat operating system repeat */
    public void key(int key,int modifiers,boolean repeat) {
        var level=activeLevel();
        boolean historyShortcut=EditorDefinitionText.shortcut(modifiers) && (key==SDLK_S || key==SDLK_Z || key==SDLK_Y);
        if (level!=null && prompt==Prompt.NONE && !historyShortcut && (focused==null || level.editing())) {
            level.key(key,modifiers,repeat);
            redraw=true;
            return;
        }
        if (key==SDLK_ESCAPE) {
            if (prompt!=Prompt.NONE) { prompt=Prompt.NONE;controls.clear(); }
            else if (chooser && project!=null) { chooser=false;controls.clear(); }
            blur();
            return;
        }
        if (prompt!=Prompt.NONE) return;
        var field=fields.get(focused);
        if (chooser && key==SDLK_TAB && !repeat && (field==null || !field.composing())) {
            var inputFields=controls.keySet().stream().filter(fields::containsKey).toList();
            if (!inputFields.isEmpty()) {
                int current=focused==null?-1:inputFields.indexOf(focused);
                int next=(modifiers&SDL_KMOD_SHIFT)==0?current+1:(current<0?inputFields.size()-1:current-1);
                var name=inputFields.get(Math.floorMod(next,inputFields.size()));
                var box=controls.get(name);
                focus(name,box,box.x()+box.width());
                redraw=true;
            }
            return;
        }
        if (chooser && !repeat && (key==SDLK_RETURN || key==SDLK_KP_ENTER)
                && (field==null || !field.composing())) {
            submit();
            return;
        }
        var text=activeText();
        if (!chooser && !repeat && EditorDefinitionText.shortcut(modifiers) && (text==null || !text.composing())
                && (key==SDLK_S || key==SDLK_Z || key==SDLK_Y)) {
            if (key==SDLK_S) save();
            else history(key==SDLK_Y || (modifiers&SDL_KMOD_SHIFT)!=0);
            return;
        }
        if (field!=null) {
            var before=field.value();
            field.key(key,modifiers);
            if ("filter".equals(focused)) treeScroll=0;
            if (!before.equals(field.value())) definitionPanel.inputChanged(focused);
        } else if ("document".equals(focused) && text!=null && text.key(key,modifiers)) edit();
        redraw=true;
    }

    private void focus(String id,Box box,int x) {
        if (!Objects.equals(focused,id)) {
            var before=fields.get(focused);
            if (before!=null) before.focus(window,false);
            else if ("document".equals(focused)) {
                if (activeText()!=null) activeText().editing("");
                SDLKeyboard.SDL_StopTextInput(window);
            }
            focused=id;
            var after=fields.get(id);
            if (after!=null) after.focus(window,true);
            else if ("document".equals(id)) SDLKeyboard.SDL_StartTextInput(window);
        }
        var after=fields.get(id);
        if (after!=null && box!=null) after.press(x-box.x());
        else if ("document".equals(id) && box!=null && activeText()!=null)
            activeText().pointer(box,x,pressY,false);
    }

    private void act(String id) {
        if (id.startsWith("start-") && !id.equals("start-apply")) {
            start=Start.valueOf(id.substring(6).toUpperCase(Locale.ROOT));
            message="";
            controls.clear();
        } else if (id.startsWith("recent:")) {
            int index=Integer.parseInt(id.substring(7));
            if (index<shownRecent.size()) {
                start=Start.OPEN;
                fields.get("source").value(shownRecent.get(index).toString());
                submit();
            }
        } else if (id.startsWith("node:") || id.startsWith("tab:")) {
            openTab(uuid(id));
        } else if (id.startsWith("folder:")) {
            String folder=id.substring(7);
            if (!collapsed.add(folder)) collapsed.remove(folder);
        } else if ("level-play".equals(id)) {
            var level=activeLevel();
            if (level!=null) preview.openPlay(selected,level.playPoint());
        } else if ("model-preview".equals(id)) {
            if (incompleteDraft()) report("Unvollständige Eingaben zuerst korrigieren.");
            else {
                if (budgetEditor!=null) budgetEditor.hide();
                preview.openModel(selected,this);
            }
        } else if (preview.handles(id)) {
            if (preview.action(id,this)) syncEditors();
        } else if ("quest-editor".equals(id)) {
            questPanel.open(selected,this);
        } else if (questPanel.handles(id)) {
            questPanel.action(id,this);
        } else if (id.startsWith("balance-") && !id.equals("balance-view") && !id.equals("balance-source")) {
            var budget=activeBudget();
            if (budget!=null && rawErrors.isEmpty()) budget.action(id,this,fields);
            else report("JSON vor der Bewertungsprobe vervollständigen.");
        } else if (definitionPanel.action(id)) {
            definitionPanel.act(id,this,project,selected,fields);
        } else if (id.startsWith("close:")) {
            closeTab(uuid(id));
        } else if (id.startsWith("dock-")) {
            var pane=pane(id);
            selectedPanes.put(placements.get(pane),pane);
            paneScroll=0;
        } else switch (id) {
            case "start-apply" -> submit();
            case "projects" -> {
                chooser=true;
                start=Start.OPEN;
                fields.get("source").value(project.root().resolve("World.json").toString());
                controls.clear();
                message="";
            }
            case "resume" -> { chooser=false;controls.clear(); }
            case "level-map" -> { preview.dismiss();showLevel(); }
            case "level-source" -> { preview.dismiss();levelEditor.source(); }
            case "balance-view" -> { preview.dismiss();showBudget(); }
            case "balance-source" -> budgetEditor.hide();
            case "save" -> save();
            case "undo" -> history(false);
            case "redo" -> history(true);
            case "show-conflict" -> ask(Prompt.EXTERNAL);
            case "confirm-switch" -> { prompt=Prompt.NONE;openProject(); }
            case "confirm-exit" -> finish();
            case "conflict-reload" -> reload();
            case "conflict-keep", "cancel-prompt" -> { prompt=Prompt.NONE;controls.clear(); }
            default -> { }
        }
    }

    private void submit() {
        focus(null,null,0);
        if (changed()) ask(Prompt.SWITCH);
        else openProject();
    }

    private void openProject() {
        try {
            var next=switch (start) {
                case OPEN -> WorldDocuments.open(path("source"));
                case NEW -> WorldDocuments.create(path("destination"),value("name"),value("locale"));
                case COPY -> WorldDocuments.open(path("source")).copyTo(path("destination"));
                case IMPORT -> WorldDocuments.fromPackage(path("source"),path("destination"),approvals());
            };
            if (budgetEditor!=null) budgetEditor.close();
            project=next;
            preview.dismiss();
            levelEditor=null;
            questPanel.project(project);
            budgetEditor=null;
            chooser=false;
            prompt=Prompt.NONE;
            tabs.clear();
            editors.clear();
            rawErrors.clear();
            external=List.of();
            selected=null;
            treeScroll=tabScroll=paneScroll=0;
            fields.get("filter").value("");
            controls.clear();
            messages.clear();
            collapsed.clear();
            project.definitions().stream().filter(d->d.kind()==WorldProject.Kind.WORLD).findFirst()
                    .ifPresent(definition->openTab(definition.id()));
            validate();
            report("Projekt geöffnet.");
            try { recent.opened(project.root().resolve("World.json")); }
            catch (IOException unavailable) { report("Projekt geöffnet · Projektverlauf konnte nicht gespeichert werden."); }
        } catch (IOException | IllegalArgumentException failure) {
            report(failure.getMessage());
        }
        redraw=true;
    }

    private Map<String,String> approvals() throws IOException { return approvals("approvals"); }

    Map<String,String> approvals(String field) throws IOException {
        if (value(field).isBlank()) return Map.of();
        Map<String,String> result=Game.JSON.readValue(Files.readString(path(field)),new TypeReference<>() {});
        if (result==null) throw new IOException("Eine JSON-Freigabeliste angeben.");
        return result;
    }

    private Path path(String field) {
        String text=value(field);
        if (text.isBlank()) throw new IllegalArgumentException("Einen Projekt-, Paket- oder Zielpfad angeben.");
        return Path.of(text);
    }

    void openTab(UUID id) {
        if (!editors.containsKey(id)) {
            var source=project.text(id);
            if (source.isEmpty()) return;
            editors.put(id,new EditorDefinitionText(source.get()));
        }
        if (!tabs.contains(id)) tabs.add(id);
        selected=id;
        refreshVisibleLevel();
        int index=tabs.indexOf(id);
        if (index<tabScroll || index>=tabScroll+tabsPerView()) tabScroll=Math.max(0,index-tabsPerView()+1);
        redraw=true;
    }

    private void closeTab(UUID id) {
        int index=tabs.indexOf(id);
        if (index<0) return;
        tabs.remove(index);
        if (id.equals(selected)) selected=tabs.isEmpty()?null:tabs.get(Math.min(index,tabs.size()-1));
        refreshVisibleLevel();
        tabScroll=Math.min(tabScroll,Math.max(0,tabs.size()-1));
    }

    private EditorDefinitionText activeText() { return editors.get(selected); }

    private BudgetEditorPanel activeBudget() {
        return !chooser && budgetEditor!=null && budgetEditor.shows(selected)?budgetEditor:null;
    }

    private boolean selectableBudget() {
        return selected!=null && project.document(selected).map(value->BudgetEditorPanel.supports(value.kind())).orElse(false);
    }

    private void showBudget() {
        if (!selectableBudget()) return;
        if (!rawErrors.isEmpty()) {
            report("JSON vor der Bewertungsprobe vervollständigen.");
            return;
        }
        try {
            if (budgetEditor==null) budgetEditor=new BudgetEditorPanel(project);
            budgetEditor.open(selected,fields);
            controls.clear();
            redraw=true;
        } catch (IOException failure) {
            report(failure.getMessage());
        }
    }

    private LevelEditorPanel activeLevel() {
        return !chooser && levelEditor!=null && levelEditor.shown(selected)?levelEditor:null;
    }

    private void refreshVisibleLevel() {
        var editor=activeLevel();
        if (editor!=null) editor.refreshIfNeeded();
    }

    private void levelProjectChanged() {
        if (levelEditor==null) return;
        levelEditor.invalidate();
        refreshVisibleLevel();
    }

    private static boolean panelAction(String id) {
        return id.startsWith("level-") && !List.of("level-source","level-map","level-play").contains(id);
    }

    private boolean selectableLevel() {
        return selected!=null && project.document(selected).map(definition->definition.kind()==WorldProject.Kind.LEVELS).orElse(false);
    }

    private void showLevel() {
        if (!selectableLevel()) return;
        if (rawErrors.containsKey(selected)) {
            report("JSON der Leveldatei zuerst vervollständigen.");
            return;
        }
        if (levelEditor==null) levelEditor=new LevelEditorPanel(project);
        levelEditor.open(selected);
        controls.clear();
        redraw=true;
    }

    private void edit() {
        try {
            if (project.editText(selected,activeText().value())) {
                levelProjectChanged();
                validate();
            }
            rawErrors.remove(selected);
        } catch (IOException | IllegalArgumentException failure) {
            rawErrors.put(selected,Objects.toString(failure.getMessage(),"Ungültiges JSON."));
        }
        redraw=true;
    }

    private void history(boolean redo) {
        if (!redo && rawErrors.containsKey(selected)) {
            rawErrors.remove(selected);
            project.text(selected).ifPresent(activeText()::reset);
            report("Unvollständige Texteingabe zurückgenommen.");
            return;
        }
        if (redo?project.redo():project.undo()) {
            syncEditors();
            report(redo?"Änderung wiederholt.":"Änderung rückgängig gemacht.");
        }
    }

    private void save() {
        if (!rawErrors.isEmpty()) {
            var path=project.document(rawErrors.keySet().iterator().next()).map(WorldProject.Definition::path).orElse("");
            report("JSON vervollständigen · "+path);
            return;
        }
        try {
            project.save();
            syncEditors();
            report("Projekt gespeichert.");
        } catch (WorldDocuments.Conflict conflict) {
            external(conflict.paths());
            ask(Prompt.EXTERNAL);
        } catch (IOException failure) {
            report(failure.getMessage());
        }
    }

    private void reload() {
        try {
            project.reload();
            questPanel.reload();
            rawErrors.clear();
            external=List.of();
            prompt=Prompt.NONE;
            controls.clear();
            syncEditors();
            report("Dateien vom Datenträger geladen.");
        } catch (IOException failure) {
            report(failure.getMessage());
        }
    }

    private void syncEditors() {
        questPanel.changed(fields);
        editors.keySet().removeIf(id->project.document(id).isEmpty() && !rawErrors.containsKey(id));
        tabs.removeIf(id->!editors.containsKey(id));
        if (!tabs.contains(selected)) selected=tabs.isEmpty()?null:tabs.getFirst();
        for (var entry:editors.entrySet()) if (!rawErrors.containsKey(entry.getKey()))
            project.text(entry.getKey()).ifPresent(entry.getValue()::reset);
        definitionPanel.changed(fields);
        levelProjectChanged();
        validate();
    }

    private void external(List<String> paths) {
        if (external.equals(paths)) return;
        external=List.copyOf(paths);
        report("Externe Änderung · Entwurf bleibt geöffnet.");
        ask(Prompt.EXTERNAL);
    }

    private void validate() {
        validation=project.validate();
        if (budgetEditor!=null) budgetEditor.invalidate(fields);
        redraw=true;
    }
    private boolean changed() { return project!=null && (project.dirty() || !rawErrors.isEmpty() || questPanel.dirty()); }
    String value(String id) { return fields.get(id).value(); }

    WorldDocuments documents() { return project; }
    boolean incompleteDraft() { return !rawErrors.isEmpty() || questPanel.dirty(); }
    public void previewRenderer(EditorAnimalPreview value) { preview.renderer(value); }
    public void previewFrame(int pixelsX,int pixelsY,float tpf) {
        preview.frame(!chooser && prompt==Prompt.NONE && preview.shown(selected),width,height,pixelsX,pixelsY,tpf);
    }
    public void closePreview() { preview.close(); }
    public LocalPlayPreview.Status previewStatus() { return preview.status(); }
    private void ask(Prompt next) { blur();prompt=next;controls.clear(); }
    boolean rawProblem(UUID id) { return rawErrors.containsKey(id); }

    void structuredEdit(String message) {
        syncEditors();
        report(message);
    }

    void report(String text) {
        message=Objects.toString(text,"Projektdateien prüfen.");
        if (messages.isEmpty() || !messages.getLast().equals(message)) {
            if (messages.size()==30) messages.removeFirst();
            messages.add(message);
        }
        redraw=true;
    }

    private void dock(Pane pane,Dock target) {
        Dock previous=placements.put(pane,target);
        if (previous!=target && selectedPanes.get(previous)==pane) selectedPanes.remove(previous);
        selectedPanes.put(target,pane);
        paneScroll=0;
        redraw=true;
    }

    private static Pane pane(String action) { return Pane.valueOf(action.substring(5).toUpperCase(Locale.ROOT)); }
    private static UUID uuid(String action) { return UUID.fromString(action.substring(action.indexOf(':')+1)); }
    private String hit(int x,int y) {
        for (var entry:controls.sequencedEntrySet().reversed()) if (entry.getValue().contains(x,y)) return entry.getKey();
        return null;
    }

    /** @param graphics drawing context for the current logical window */
    public void draw(Graphics2D graphics) {
        controls.clear();
        fill(graphics,new Box(0,0,width,height),BACKGROUND);
        if (chooser) drawChooser(graphics);
        else drawEditor(graphics);
        if (prompt!=Prompt.NONE) drawPrompt(graphics);
    }

    private void drawChooser(Graphics2D g) {
        int pad=clamp(width/14,24,90);
        int content=Math.max(160,width-2*pad);
        label(g,"JAdventure · Welteditor",pad,53,24,ToolPaint.CREAM);
        int x=pad;
        for (var option:Start.values()) {
            button(g,"start-"+option.name().toLowerCase(Locale.ROOT),option.label,new Box(x,77,105,34),start==option);
            x+=113;
        }
        if (project!=null) button(g,"resume","Zum Projekt",new Box(Math.max(x,width-pad-132),77,132,34),false);
        int y=137;
        if (start!=Start.NEW) {
            field(g,"source",start==Start.IMPORT?"Ordner des Vollpakets":"World.json oder Projektordner",pad,y,content);
            y+=70;
        }
        if (start!=Start.OPEN) {
            field(g,"destination","Neuer Projektordner",pad,y,content);
            y+=70;
        }
        if (start==Start.NEW) {
            int nameWidth=Math.max(100,content-129);
            field(g,"name","Name der Welt",pad,y,nameWidth);
            field(g,"locale","Standardsprache",pad+nameWidth+12,y,117);
            y+=70;
        }
        if (start==Start.IMPORT) {
            field(g,"approvals","Freigabeliste für zusätzliche Medien (optional)",pad,y,content);
            y+=70;
        }
        button(g,"start-apply",start.label,new Box(pad,y,129,36),true);
        if (!message.isBlank()) clipped(g,message,new Box(pad,y+43,content,30),ToolPaint.CREAM,14);
        y+=93;
        shownRecent=recent.entries();
        if (!shownRecent.isEmpty() && y+62<height) {
            label(g,"Zuletzt geöffnet",pad,y,16,ToolPaint.LIGHT);
            y+=12;
            for (int i=0;i<shownRecent.size() && y+30<height-10;i++,y+=33)
                button(g,"recent:"+i,shownRecent.get(i).toString(),new Box(pad,y,content,29),false);
        }
    }

    private void field(Graphics2D g,String id,String name,int x,int y,int w) {
        label(g,name,x,y+15,13,ToolPaint.LIGHT);
        var box=new Box(x,y+21,w,32);
        controls.put(id,box);
        fields.get(id).draw(g,box.x(),box.y(),box.width(),box.height());
    }

    private void drawEditor(Graphics2D g) {
        fill(g,new Box(0,0,width,BAR),PANEL);
        button(g,"projects","Projekte",new Box(10,9,92,32),false);
        button(g,"save","Speichern",new Box(109,9,100,32),changed());
        button(g,"undo","Rückgängig",new Box(216,9,101,32),false);
        button(g,"redo","Wiederholen",new Box(324,9,105,32),false);
        clipped(g,project.root().getFileName().toString()+(changed()?"  ·  Ungespeichert":""),
                new Box(446,9,Math.max(0,width-458),32),changed()?ToolPaint.GOLD:ToolPaint.CREAM,16);
        int body=Math.max(1,height-BAR-FOOTER);
        int left=clamp(leftSize,1,Math.max(1,width/3));
        var rightPanes=panes(Dock.RIGHT);
        var bottomPanes=panes(Dock.BOTTOM);
        int right=rightPanes.isEmpty()?0:clamp(rightSize,1,Math.max(1,width/3));
        int bottom=bottomPanes.isEmpty()?0:clamp(bottomSize,1,Math.max(1,body/2));
        int centerX=left+GRIP,centerWidth=Math.max(1,width-centerX-right-(right>0?GRIP:0));
        int mainHeight=Math.max(1,body-bottom-(bottom>0?GRIP:0));
        var leftPanes=panes(Dock.LEFT);
        int treeHeight=leftPanes.isEmpty()?body:Math.max(1,body*3/5);
        drawTree(g,new Box(0,BAR,left,treeHeight));
        if (!leftPanes.isEmpty()) drawPane(g,Dock.LEFT,leftPanes,new Box(0,BAR+treeHeight,left,body-treeHeight));
        grip(g,"resize-left",new Box(left,BAR,GRIP,body));
        drawDocuments(g,new Box(centerX,BAR,centerWidth,mainHeight));
        if (right>0) {
            grip(g,"resize-right",new Box(width-right-GRIP,BAR,GRIP,mainHeight));
            drawPane(g,Dock.RIGHT,rightPanes,new Box(width-right,BAR,right,mainHeight));
        }
        if (bottom>0) {
            grip(g,"resize-bottom",new Box(centerX,BAR+mainHeight,width-centerX,GRIP));
            drawPane(g,Dock.BOTTOM,bottomPanes,new Box(centerX,BAR+mainHeight+GRIP,width-centerX,bottom));
        }
        var footer=new Box(0,height-FOOTER,width,FOOTER);
        fill(g,footer,PANEL);
        clipped(g,message.isBlank()?project.root().toString():message,
                new Box(10,footer.y(),Math.max(0,width-(external.isEmpty()?20:156)),FOOTER),ToolPaint.LIGHT,13);
        if (!external.isEmpty()) button(g,"show-conflict","Konflikt ansehen",new Box(width-143,footer.y()+3,134,24),true);
    }

    private void drawTree(Graphics2D g,Box box) {
        fill(g,box,PANEL);
        label(g,"Projekt",12,box.y()+20,15,ToolPaint.GOLD);
        var search=new Box(8,box.y()+30,Math.max(1,box.width()-16),30);
        controls.put("filter",search);
        fields.get("filter").draw(g,search.x(),search.y(),search.width(),search.height());
        if (value("filter").isEmpty() && !"filter".equals(focused)) clipped(g,"Dateien filtern",search,ToolPaint.LIGHT,13);
        treeBox=new Box(4,box.y()+69,Math.max(1,box.width()-8),Math.max(1,box.height()-72));
        var query=value("filter").strip().toLowerCase(Locale.ROOT);
        var nodes=treeRows(query);
        int visible=Math.max(1,treeBox.height()/ROW);
        treeScroll=clamp(treeScroll,0,Math.max(0,nodes.size()-visible));
        for (int i=treeScroll;i<Math.min(nodes.size(),treeScroll+visible);i++) {
            var entry=nodes.get(i);
            int indent=Math.min(treeBox.width()/3,12*entry.depth());
            var row=new Box(treeBox.x()+indent,treeBox.y()+(i-treeScroll)*ROW,treeBox.width()-indent,ROW-2);
            var definition=entry.definition();
            if (definition==null) {
                String folder=entry.folder();
                if (query.isEmpty()) {
                    String sign=collapsed.contains(folder)?"▸":"▾";
                    button(g,"folder:"+folder,sign+"  "+Path.of(folder).getFileName(),row,false);
                } else clipped(g,Path.of(folder).getFileName().toString(),row,ToolPaint.LIGHT,13);
            } else button(g,"node:"+definition.id(),Path.of(definition.path()).getFileName().toString(),row,
                    definition.id().equals(selected));
        }
    }

    private List<TreeRow> treeRows(String query) {
        var entries=project.definitions().stream().filter(d->d.path().toLowerCase(Locale.ROOT).contains(query))
                .sorted(java.util.Comparator.comparing((WorldProject.Definition d)->d.kind()!=WorldProject.Kind.WORLD)
                        .thenComparing(WorldProject.Definition::path)).toList();
        var nodes=new ArrayList<TreeRow>();
        var folders=new HashSet<String>();
        for (var entry:entries) {
            var segments=entry.path().split("/");
            String directory="";
            boolean expanded=true;
            for (int i=0;i<segments.length-1;i++) {
                directory=directory.isEmpty()?segments[i]:directory+"/"+segments[i];
                if (folders.add(directory)) nodes.add(new TreeRow(directory,null,i));
                if (query.isEmpty() && collapsed.contains(directory)) {
                    expanded=false;
                    break;
                }
            }
            if (expanded) nodes.add(new TreeRow(null,entry,segments.length-1));
        }
        return nodes;
    }

    private void drawDocuments(Graphics2D g,Box box) {
        fill(g,box,new Color(0x101f28));
        var level=activeLevel();
        boolean levelAvailable=selectableLevel();
        var budget=activeBudget();
        boolean budgetAvailable=selectableBudget();
        boolean modelAvailable=selected!=null && project.document(selected)
                .map(definition->definition.kind()==WorldProject.Kind.MODELS || definition.kind()==WorldProject.Kind.NPCS).orElse(false);
        int tools=(levelAvailable?1:0)+(budgetAvailable?1:0)+(modelAvailable?1:0);
        int tabWidthAvailable=Math.max(1,box.width()-103*tools);
        tabBar=new Box(box.x(),box.y(),tabWidthAvailable,TAB);
        fill(g,new Box(box.x(),box.y(),box.width(),TAB),PANEL);
        if (levelAvailable) button(g,level==null?"level-map":"level-source",level==null?"Levelkarte":"Quelldatei",
                new Box(box.x()+tabWidthAvailable,box.y()+2,101,30),level!=null);
        if (budgetAvailable) button(g,budget==null?"balance-view":"balance-source",budget==null?"Balancing":"Quelldatei",
                new Box(box.x()+tabWidthAvailable,box.y()+2,101,30),budget!=null);
        if (modelAvailable) button(g,"model-preview","Modellvorschau",
                new Box(box.x()+tabWidthAvailable+(budgetAvailable?103:0),box.y()+2,101,30),preview.shown(selected));
        int visible=Math.min(tabsPerView(),tabs.size()-tabScroll);
        if (visible>0) {
            int tabWidth=Math.min(175,Math.max(1,tabWidthAvailable/visible));
            for (int i=0;i<visible;i++) {
                var id=tabs.get(i+tabScroll);
                var name=project.document(id).map(WorldProject.Definition::path).orElse(id.toString());
                int next=box.x()+i*tabWidth;
                button(g,"tab:"+id,Path.of(name).getFileName().toString(),new Box(next,box.y()+2,tabWidth-2,30),id.equals(selected));
                button(g,"close:"+id,"×",new Box(next+tabWidth-24,box.y()+5,20,24),false);
            }
        }
        questBox=null;
        definitionBox=null;
        if (preview.shown(selected)) {
            preview.draw(g,this,new Box(box.x(),box.y()+TAB,box.width(),Math.max(1,box.height()-TAB)));
            return;
        }
        if (level!=null) {
            level.draw(g,new Box(box.x(),box.y()+TAB,box.width(),Math.max(1,box.height()-TAB)),controls);
            return;
        }
        if (budget!=null) {
            budget.draw(g,this,new Box(box.x(),box.y()+TAB,box.width(),Math.max(1,box.height()-TAB)));
            return;
        }
        if (questPanel.shown(selected)) {
            questBox=new Box(box.x(),box.y()+TAB,box.width(),Math.max(1,box.height()-TAB));
            questPanel.draw(g,this,questBox,fields);
            return;
        }
        if (activeText()==null) clipped(g,"Datei aus dem Projektbaum öffnen",new Box(box.x()+12,box.y()+TAB+8,box.width()-24,36),ToolPaint.LIGHT,15);
        else {
            definitionBox=new Box(box.x(),box.y()+TAB,box.width(),Math.max(1,box.height()-TAB));
            definitionPanel.draw(g,this,project,selected,definitionBox,fields);
            if (!definitionPanel.form()) {
                if (project.document(selected).map(definition->definition.kind()==WorldProject.Kind.QUESTS).orElse(false))
                    button(g,"quest-editor","Questablauf",new Box(box.x()+96,box.y()+TAB+4,116,27),false);
                var source=new Box(box.x(),box.y()+TAB+33,box.width(),Math.max(1,box.height()-TAB-33));
                controls.put("document",source);
                activeText().draw(g,source,"document".equals(focused));
            }
        }
    }

    private int tabsPerView() {
        return Math.max(1,(tabBar==null?Math.max(1,width-500):tabBar.width())/104);
    }

    private List<Pane> panes(Dock dock) {
        return List.of(Pane.values()).stream().filter(pane->placements.get(pane)==dock).toList();
    }

    private void drawPane(Graphics2D g,Dock dock,List<Pane> panes,Box box) {
        fill(g,box,PANEL);
        Pane active=selectedPanes.getOrDefault(dock,panes.getFirst());
        int w=Math.max(1,Math.min(126,box.width()/panes.size()));
        for (int i=0;i<panes.size();i++) {
            Pane pane=panes.get(i);
            button(g,pane.key(),pane.label,new Box(box.x()+i*w,box.y()+1,w-2,28),active==pane);
        }
        List<String> lines=switch (active) {
            case MESSAGES -> messages.reversed();
            case PROBLEMS -> problems();
            case PROPERTIES -> selected==null?List.of():project.document(selected).map(d->List.of(d.path(),
                    "Art  "+d.kind(),"Fassung  "+d.revision(),"UUID  "+d.id())).orElse(List.of());
        };
        var content=new Box(box.x()+6,box.y()+35,Math.max(1,box.width()-12),Math.max(1,box.height()-38));
        if (dock==Dock.BOTTOM) paneBody=content;
        int count=Math.max(1,content.height()/ROW);
        int start=dock==Dock.BOTTOM?clamp(paneScroll,0,Math.max(0,lines.size()-count)):0;
        for (int i=start;i<Math.min(lines.size(),start+count);i++)
            clipped(g,lines.get(i),new Box(content.x(),content.y()+(i-start)*ROW,content.width(),ROW),
                    active==Pane.PROBLEMS && !lines.get(i).equals("Keine Probleme")?ERROR:ToolPaint.CREAM,13);
    }

    private List<String> problems() {
        var result=new ArrayList<String>();
        rawErrors.forEach((id,issue)->result.add(project.document(id).map(WorldProject.Definition::path).orElse("")+" · "+issue));
        if (validation!=null) {
            result.addAll(validation.structural());
            result.addAll(validation.references());
        }
        return result.isEmpty()?List.of("Keine Probleme"):result;
    }

    private void drawPrompt(Graphics2D g) {
        controls.clear();
        fill(g,new Box(0,0,width,height),new Color(4,12,16,194));
        int w=Math.max(1,Math.min(590,width-40));
        int x=(width-w)/2,y=height/4;
        fill(g,new Box(x,y,w,212),PANEL);
        String title=switch (prompt) {
            case EXTERNAL -> "Projektdateien extern geändert";
            case EXIT -> "Welteditor schließen?";
            case SWITCH -> "Projekt wechseln?";
            default -> "";
        };
        label(g,title,x+16,y+34,20,ToolPaint.GOLD);
        if (prompt==Prompt.EXTERNAL) {
            label(g,"Neu laden verwirft den ungespeicherten Entwurf.",x+16,y+62,14,ToolPaint.CREAM);
            for (int i=0;i<Math.min(3,external.size());i++)
                clipped(g,external.get(i),new Box(x+16,y+73+i*19,w-32,19),ToolPaint.LIGHT,13);
            button(g,"conflict-keep","Entwurf behalten",new Box(x+16,y+150,151,35),true);
            button(g,"conflict-reload","Dateien neu laden",new Box(x+176,y+150,171,35),false);
        } else {
            label(g,"Ungespeicherte Änderungen gehen dabei verloren.",x+16,y+63,14,ToolPaint.CREAM);
            button(g,"cancel-prompt","Abbrechen",new Box(x+16,y+136,122,35),true);
            button(g,prompt==Prompt.EXIT?"confirm-exit":"confirm-switch","Entwurf verwerfen",new Box(x+149,y+136,171,35),false);
        }
    }

    void drawFormInput(Graphics2D g,String id,Box box) {
        if (box.width()<=0 || box.height()<=0) return;
        controls.put(id,box);
        fields.get(id).draw(g,box.x(),box.y(),box.width(),box.height());
    }

    private void grip(Graphics2D g,String id,Box box) {
        controls.put(id,box);
        fill(g,box,EDGE);
    }

    void button(Graphics2D g,String id,String title,Box box,boolean selected) {
        if (box.width()<=0 || box.height()<=0) return;
        controls.put(id,box);
        fill(g,box,selected?HEADER:PANEL);
        g.setColor(selected?ToolPaint.GOLD:EDGE);
        g.drawRect(box.x(),box.y(),box.width()-1,box.height()-1);
        clipped(g,title,box,selected?ToolPaint.GOLD:ToolPaint.CREAM,13);
    }

    static void clipped(Graphics2D g,String value,Box box,Color color,int size) {
        if (box.width()<=0 || box.height()<=0) return;
        var previous=g.getClip();
        g.clipRect(box.x(),box.y(),box.width(),box.height());
        label(g,value,box.x()+8,box.y()+(box.height()+size)/2-2,size,color);
        g.setClip(previous);
    }

    private static void label(Graphics2D g,String text,int x,int baseline,int size,Color color) {
        ToolPaint.label(g,text,x,baseline,size,color);
    }

    private static void fill(Graphics2D g,Box box,Color color) {
        g.setColor(color);
        g.fillRect(box.x(),box.y(),box.width(),box.height());
    }

    private static int clamp(int value,int lo,int hi) { return Math.min(Math.max(value,lo),hi); }
}
