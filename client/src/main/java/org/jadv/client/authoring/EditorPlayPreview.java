package org.jadv.client.authoring;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.io.IOException;
import java.util.UUID;
import org.jadv.client.render.model.AnimalRig;
import org.jadv.client.workspace.tools.ToolPaint;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;

import static org.jadv.client.authoring.ProjectEditorWorkspace.clipped;
import static org.jadv.client.workspace.tools.Tools.Box;

/** Dedicated temporary play form and model turntable. The project workspace keeps its existing tabs and edits. */
final class EditorPlayPreview implements AutoCloseable {
    private enum Mode { NONE, PLAY, MODEL }
    private final LocalPlayPreview run;

    /** @param launcher game entry point for a disposable play session */
    EditorPlayPreview(Class<?> launcher) {
        run = new LocalPlayPreview(launcher);
        last = run.status();
    }
    private Mode mode=Mode.NONE;
    private EditorAnimalPreview animal;
    private UUID selected;
    private Point point;
    private Box viewport;
    private LocalPlayPreview.Status last;
    private String race="human",message="";
    private int vocation;
    private LocalPlayPreview.Gear gear=LocalPlayPreview.Gear.STARTER;

    void renderer(EditorAnimalPreview value) { animal=value; }
    boolean shown(UUID id) { return mode!=Mode.NONE && selected!=null && selected.equals(id); }
    boolean handles(String name) { return name.startsWith("preview-") && !name.equals("preview-rank"); }
    boolean running() { return run.status().running(); }
    LocalPlayPreview.Status status() { return run.status(); }

    void openPlay(UUID level,Point location) {
        mode=Mode.PLAY;
        selected=level;
        point=location;
        message="";
    }

    void openModel(UUID id,ProjectEditorWorkspace workspace) {
        mode=Mode.MODEL;
        selected=id;
        message="";
        reloadModel(workspace);
    }

    void dismiss() { mode=Mode.NONE;viewport=null; }

    /** Enable expensive redraw only while the phase label or a local process can have changed. */
    boolean changed(UUID id) {
        var now=run.status();
        boolean changed=!last.equals(now);
        last=now;
        return changed || shown(id) && mode==Mode.MODEL && animal!=null && animal.playing();
    }

    void frame(boolean shown,int width,int height,int pixelsX,int pixelsY,float tpf) {
        if (animal!=null) animal.frame(shown && mode==Mode.MODEL?viewport:null,width,height,pixelsX,pixelsY,tpf);
    }

    boolean action(String id,ProjectEditorWorkspace workspace) {
        message="";
        try {
            if (id.startsWith("preview-state:")) animal.select(id.substring("preview-state:".length()));
            else if (id.startsWith("preview-previous:")) animal.assign(id.substring("preview-previous:".length()),-1);
            else if (id.startsWith("preview-next:")) animal.assign(id.substring("preview-next:".length()),1);
            else switch (id) {
                case "preview-close" -> dismiss();
                case "preview-race" -> race=race.equals("human")?"orc":"human";
                case "preview-vocation" -> vocation=(vocation+1)%Vocation.HUMAN.size();
                case "preview-gear" -> gear=LocalPlayPreview.Gear.values()[(gear.ordinal()+1)%LocalPlayPreview.Gear.values().length];
                case "preview-start" -> {
                    if (workspace.incompleteDraft()) throw new IOException("Unvollständige Eingaben zuerst korrigieren.");
                    int rank;
                    try { rank=Integer.parseInt(workspace.value("preview-rank").strip()); }
                    catch (NumberFormatException error) { throw new IOException("Eine Stufe von 1 bis 50 eingeben."); }
                    run.start(workspace.documents(),new LocalPlayPreview.Setup(selected,point,race,Vocation.HUMAN.get(vocation),rank,gear),
                            workspace.approvals("approvals"));
                }
                case "preview-stop" -> run.cancel();
                case "preview-model-reload" -> reloadModel(workspace);
                case "preview-play-animation" -> animal.toggle();
                case "preview-speed" -> animal.changeSpeed();
                case "preview-left" -> animal.rotate(-1);
                case "preview-right" -> animal.rotate(1);
                case "preview-closer" -> animal.zoom(1);
                case "preview-farther" -> animal.zoom(-1);
                case "preview-frame-back" -> animal.step(-1);
                case "preview-frame-next" -> animal.step(1);
                case "preview-contact" -> animal.contact();
                case "preview-collision" -> animal.toggleCollisions();
                case "preview-model-apply" -> {
                    if (workspace.incompleteDraft()) throw new IOException("Unvollständige Eingaben zuerst korrigieren.");
                    if (animal.apply(workspace.documents())) {
                        message="Zuordnung als Entwurf übernommen.";
                        return true;
                    }
                }
                default -> { }
            }
        } catch (IllegalArgumentException | IOException error) {
            message=java.util.Objects.toString(error.getMessage(),"Vorschau konnte nicht geöffnet werden.");
        }
        return false;
    }

    private void reloadModel(ProjectEditorWorkspace workspace) {
        if (animal==null) return;
        try { animal.open(workspace.documents(),selected,workspace.approvals("approvals")); }
        catch (IOException | RuntimeException error) {
            message=java.util.Objects.toString(error.getMessage(),"Tiermodell kann nicht dargestellt werden.");
        }
    }

    void draw(Graphics2D g,ProjectEditorWorkspace workspace,Box box) {
        viewport=null;
        int left=box.x()+8,width=Math.max(1,box.width()-16);
        int top=box.y()+5;
        int back=Math.min(120,width/2);
        workspace.button(g,"preview-close","Zurück zum Entwurf",new Box(left+width-back,top,back,26),false);
        clipped(g,mode==Mode.PLAY?"Örtliche Spielprobe":"Tiermodell",new Box(left,top,width-back-3,26),ToolPaint.GOLD,15);
        if (mode==Mode.PLAY) play(g,workspace,box,left,width,top+36);
        else model(g,workspace,box,left,width,top+36);
    }

    private void play(Graphics2D g,ProjectEditorWorkspace workspace,Box box,int left,int width,int y) {
        String location=point==null?"Zuerst auf der Levelkarte einen Punkt wählen.":String.format(java.util.Locale.GERMAN,"Startpunkt %.2f / %.2f m",point.x(),point.y());
        clipped(g,location,new Box(left,y,width,25),ToolPaint.CREAM,14);
        String outfit=switch (gear) { case STARTER -> "Startausrüstung";case UNARMED -> "Ohne Waffen";case EMPTY -> "Ohne Ausrüstung"; };
        int half=width/2;
        workspace.button(g,"preview-race","Volk · "+(race.equals("human")?"Mensch":"Ork"),new Box(left,y+28,half-2,27),true);
        workspace.button(g,"preview-vocation","Klasse · "+Vocation.HUMAN.get(vocation).name(),new Box(left+half,y+28,half,27),true);
        workspace.button(g,"preview-gear","Ausrüstung · "+outfit,new Box(left,y+59,half-2,27),true);
        clipped(g,"Stufe",new Box(left+half,y+59,42,27),ToolPaint.CREAM,13);
        workspace.drawFormInput(g,"preview-rank",new Box(left+half+43,y+59,Math.max(1,Math.min(64,half-43)),27));
        if (running()) workspace.button(g,"preview-stop","Spielprobe beenden",new Box(left,y+98,width,29),false);
        else if (point!=null) workspace.button(g,"preview-start","Hier spielen",new Box(left,y+98,width,29),true);
        notice(g,message.isBlank()?last.text():message,new Box(left,y+135,width,Math.max(0,box.y()+box.height()-y-135)),!message.isBlank());
    }

    private void model(Graphics2D g,ProjectEditorWorkspace workspace,Box box,int left,int width,int y) {
        if (animal==null || !animal.ready()) {
            workspace.button(g,"preview-model-reload","Modell neu laden",new Box(left,y,width,26),false);
            notice(g,message,new Box(left,y+33,width,Math.max(0,box.y()+box.height()-y-33)),true);
            return;
        }
        int side=Math.clamp(width/2,115,290),viewWidth=width-side-4;
        if (viewWidth>40) {
            int lastRow=Math.max(25,box.y()+box.height()-y-82);
            viewport=new Box(left,y,viewWidth,lastRow);
            var composite=g.getComposite();
            g.setComposite(AlphaComposite.Clear);
            g.fillRect(viewport.x(),viewport.y(),viewport.width(),viewport.height());
            g.setComposite(composite);
        }
        int x=left+width-side;
        int item=25;
        for (int i=0;i<AnimalRig.STATES.size();i++) {
            String key=AnimalRig.STATES.get(i),clip=animal.activeClip(key);
            int row=y+i*item;
            workspace.button(g,"preview-state:"+key,label(key)+(clip.isBlank()?"":" · "+clip),
                    new Box(x,row,side-49,23),key.equals(animal.current()));
            workspace.button(g,"preview-previous:"+key,"‹",new Box(x+side-47,row,22,23),false);
            workspace.button(g,"preview-next:"+key,"›",new Box(x+side-23,row,22,23),false);
        }
        if (animal.hasDocument()) workspace.button(g,"preview-model-apply","Zuordnung übernehmen",
                new Box(x,y+7*item+4,side,25),false);
        if (viewport!=null) {
            int low=viewport.y()+viewport.height()+2;
            tools(g,workspace,left,low,viewWidth);
        }
        String note=message.isBlank()?animal.problem():message;
        if (note.isBlank() && !animal.hasDocument()) note="Clips können in einer Models-Definition gespeichert werden.";
        if (!note.isBlank()) notice(g,note,new Box(x,y+8*item+7,side,Math.max(0,box.y()+box.height()-y-8*item-7)),!animal.problem().isBlank());
    }

    private void tools(Graphics2D g,ProjectEditorWorkspace workspace,int x,int y,int width) {
        String[][] controls={{"left","↶"},{"right","↷"},{"farther","−"},{"closer","+"},
                {"play-animation",animal.playing()?"Pause":"Play"},{"speed",animal.speed().label},
                {"frame-back","‹"},{"frame-next","›"},{"contact","Treffer"},{"collision","Kollision"}};
        for (int i=0;i<controls.length;i++) {
            int col=i%5;
            int start=x+col*width/5,end=x+(col+1)*width/5;
            workspace.button(g,"preview-"+controls[i][0],controls[i][1],new Box(start,y+i/5*24,Math.max(1,end-start-1),23),
                    i==9 && animal.collisions());
        }
        String phase=String.format(java.util.Locale.GERMAN,"Phase %.1f %% · Treffer 56,25 %% · Boden 0 m",animal.phase()*100);
        clipped(g,phase,new Box(x,y+49,width,22),ToolPaint.CREAM,12);
    }

    private static String label(String key) {
        return switch (key) {
            case "idle" -> "Ruhe";
            case "walk" -> "Gehen";
            case "run" -> "Rennen";
            case "attack" -> "Angriff";
            case "hit" -> "Getroffen";
            case "death" -> "Sterben";
            case "dead" -> "Tot";
            default -> key;
        };
    }

    private static void notice(Graphics2D g,String text,Box box,boolean problem) {
        if (text.isBlank() || box.height()<20) return;
        int x=box.x(),y=box.y(),width=box.width(),limit=box.y()+box.height();
        var line=new StringBuilder();
        g.setFont(new java.awt.Font("SansSerif",java.awt.Font.PLAIN,13));
        var metrics=g.getFontMetrics();
        var colour=problem?new java.awt.Color(0xffa995):ToolPaint.CREAM;
        for (String word:text.split("\\s+")) {
            if (!line.isEmpty() && metrics.stringWidth(line+" "+word)>width-8) {
                clipped(g,line.toString(),new Box(x,y,width,20),colour,13);
                y+=20;
                line.setLength(0);
                if (y+20>limit) return;
            }
            if (!line.isEmpty()) line.append(' ');
            line.append(word);
        }
        if (!line.isEmpty()) clipped(g,line.toString(),new Box(x,y,width,20),colour,13);
    }

    @Override public void close() {
        run.close();
        if (animal!=null) animal.close();
    }
}
