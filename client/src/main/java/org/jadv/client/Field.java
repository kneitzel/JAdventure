package org.jadv.client;

import javafx.animation.AnimationTimer;
import javafx.geometry.Point2D;
import javafx.scene.*;
import javafx.scene.control.Label;
import javafx.scene.control.Button;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.transform.Rotate;
import javafx.scene.transform.Scale;
import org.jadv.client.model.Figures;
import org.jadv.client.terrain.Meadow;
import org.jadv.client.terrain.Landscape;
import org.jadv.protocol.*;
import java.util.*;
import java.util.function.Consumer;
import static java.lang.Math.*;

/** The camera tracks the interpolated local actor, never a speculative position. */
final class Field extends Pane {
    /** Local gesture for an intentional group pin. */
    Consumer<Point> pin;
    /** Personal local ground selection for techniques. */
    Point groundAim;
    /** Select a visible player for the group panel. */
    Consumer<String> address;
    /** Current group rendezvous. */
    private Point rendezvous;
    /** Screen label allocated only on first message. */
    private Label flag;
    /** Current enemy priority. */
    private String priority="";

    /** @param point optional rendezvous
     * @param text short controlled label
     * @param rank priority of the currently visible enemy */
    void signal(Point point,String text,String rank) {
        rendezvous=point;
        if (point!=null && flag==null) {
            flag=tag("","gold");
            flag.setId("groupPin");
        }
        if (flag!=null) {
            flag.setText("◆ "+text);
            flag.setVisible(point!=null);
        }
        if (!rank.equals(priority)) {
            priority=rank;
            labels();
        }
    }

    /** Open the same menu as the nearby list. */
    Runnable speak=()->{};
    /** Camera pitch above the horizontal plane. */
    private static final double PITCH = 48;
    /** Sine of the pitch. */
    private static final double SIN = sin(toRadians(PITCH));
    /** Cosine of the pitch. */
    private static final double COS = cos(toRadians(PITCH));
    /** Lens distance divided by vertical view span. */
    private static final double LENS = 6;
    /** Authoritative dimensions and object locations. */
    private final MapData map;
    /** Terrain model. */
    private final Meadow meadow;
    /** Visible portion of the large map. */
    private final Landscape landscape;
    /** Private to this field and its single login, character and instance. */
    private final PersonalMap chart=new PersonalMap();
    /** Confirmed follow position. Rendering interpolation never changes knowledge. */
    private Point position;
    /** Notify the docked or floating chart synchronously, including camera-only changes. */
    Consumer<Point> projection=point->{};
    /** Detached centre or null to follow. */
    private Point camera;
    /** World position held under the right mouse button. */
    private Point anchor;
    /** Live camera status for the toolbar. */
    private final javafx.beans.property.ReadOnlyStringWrapper cameraText=new javafx.beans.property.ReadOnlyStringWrapper("100 %");
    /** Controlled profile. */
    private final String player;
    /** Network sender. */
    private final Consumer<Command> send;
    /** World in unprojected map coordinates. */
    private final Group ground = new Group();
    /** Movable objects receive separate fill lighting. */
    private final Group actors = new Group();
    /** Projected 3D surface. */
    private final SubScene surface;
    /** Fixed camera, centered on the tracking transform. */
    private final PerspectiveCamera eye = new PerspectiveCamera(true);
    /** Destination highlight. */
    private final MeshView destination = disc(.32,"#ffdc62",true);
    /** Small figures that are currently visible. */
    private final Map<String,Puppet> puppets = new HashMap<>();
    /** Objects on the ground, indexed independently of their 3D appearance. */
    private final Map<String,Drop> drops = new LinkedHashMap<>();
    /** Visible representative for each observation key. */
    private final Map<String,String> groups=new LinkedHashMap<>();
    /** Scrollable picker, attached only while needed. */
    private final ScrollPane picker=new ScrollPane();
    /** Candidates at the time the picker opened. */
    private List<Hit> choices=List.of();
    /** Chosen actor, cleared when that actor leaves. */
    final Targets targets;
    /** Released facts only. */
    final Label targetStatus=new Label();
    /** Short-lived context menu. */
    private final javafx.scene.control.ContextMenu context=new javafx.scene.control.ContextMenu();
    /** Observation required to keep the menu open. */
    private Actor contextActor;
    /** Own figure double click. */
    Runnable character=()->{};
    /** Current directed attack. */
    Runnable attack=()->{};
    /** Last pickup answered by the server during this view, irrespective of success. */
    Command submittedPickup;
    /** Most recent move awaiting confirmation. */
    private String pending="";
    /** Timeout for an unacknowledged marker. */
    private long expires;
    /** Render clock. */
    private final AnimationTimer clock;
    /** Camera focus X. */
    private double cx;
    /** Camera focus depth. */
    private double cy;
    /** Zoom multiplier. */
    private double zoom=1;
    /** Timestamp of the latest authoritative update. */
    private long received;
    /** Time of the previous accepted projection in simulation steps. */
    private long confirmedTick=-1;
    /** Confirmed movement interval capped at two simulation steps. */
    private double interval=.05;
    /** On baseline replacement never interpolate from a previous permission. */
    private boolean snap;

    /** Clear interactive references while resynchronising. */
    void withdraw() {
        targets.update(List.of());
        context.hide();
        dismiss();
        mark(null);
        confirmedTick=-1;
        pending="";
        terrain(null);
        submittedPickup=null;
    }

    /** Choose the interpolation window from two confirmed steps.
     * @param tick authoritative simulation time
     * @param baseline complete replacement or new visit */
    void confirmed(long tick,boolean baseline) {
        snap=baseline || confirmedTick<0 || tick<=confirmedTick || tick-confirmedTick>2;
        interval=Motion.interval(tick-confirmedTick);
        confirmedTick=tick;
    }

    /** Small account level uses the same bounded protocol as the frontier. */
    private final boolean small;
    /** Only the legacy meadow identifies its dragon by display name. */
    private final boolean legacy;

    /**
     * Binds the world to one admitted session.
     * @param welcome initial content
     * @param legacy local two-profile world
     * @param send command dispatcher
     */
    Field(Welcome welcome, Consumer<Command> send,boolean legacy) {
        this.legacy=legacy;
        small=!legacy && welcome.levelId().equals("drachenwiese");
        this.send=send;
        map=welcome.map();
        player=welcome.player();
        targets=new Targets(player);
        setFocusTraversable(!legacy);
        setOnMouseMoved(event -> {
            targets.inspect(hits(sceneToLocal(event.getSceneX(),event.getSceneY())).stream()
                    .filter(hit -> !hit.item()).map(Hit::key).findFirst().orElse(""));
            targetStatus.setText(targets.status());
        });
        setOnMouseExited(event -> { targets.inspect(""); targetStatus.setText(targets.status()); });
        picker.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED,event -> {
            if (choices.isEmpty()) return;
            var rows=((VBox)picker.getContent()).getChildren();
            int i=Math.max(0,rows.indexOf(getScene().getFocusOwner()));
            switch (event.getCode()) {
                case UP,DOWN -> {
                    int next=Math.floorMod(i+(event.getCode()==javafx.scene.input.KeyCode.UP?-1:1),rows.size());
                    rows.get(next).requestFocus();
                    picker.setVvalue((double)next/Math.max(1,rows.size()-1));
                }
                case ENTER -> ((Button)rows.get(i)).fire();
                case ESCAPE -> dismiss();
                default -> { return; }
            }
            event.consume();
        });
        addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED,event -> {
            if (!choices.isEmpty() || legacy) return;
            switch (event.getCode()) {
                case TAB -> targets.cycle(event.isShiftDown());
                case F -> { if (event.isShiftDown()) targets.recall(); else targets.pin(); }
                case S -> targets.select(player);
                case ESCAPE -> targets.select("");
                default -> { return; }
            }
            labels();
            event.consume();
        });
        meadow=map==null?null:new Meadow(map);
        landscape=map==null?new Landscape():null;
        var fill=new AmbientLight(Color.web("#63665c"));
        fill.getScope().add(actors);
        ground.getChildren().addAll(meadow==null?landscape:meadow,destination,actors,fill);
        destination.setVisible(false);
        var pitched = new Group(ground);
        pitched.getTransforms().add(new Rotate(PITCH,Rotate.X_AXIS));
        surface = new SubScene(pitched,1,1,true,SceneAntialiasing.BALANCED);
        surface.setFill(Color.web("#536846"));
        surface.setManaged(false);
        surface.widthProperty().bind(widthProperty());
        surface.heightProperty().bind(heightProperty());
        eye.setFieldOfView(toDegrees(2*atan(.5/LENS)));
        surface.setCamera(eye);
        getChildren().add(surface);
        setId("field");
        picker.setId("targetChoices");
        picker.setManaged(false);
        picker.setFitToWidth(true);
        picker.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_CLICKED,javafx.event.Event::consume);
        destination.setId("destination");
        setOnScroll(event -> {
            if (!choices.isEmpty()) return;
            zoom(event.getDeltaY()*.002);
        });
        setOnMousePressed(event -> {
            if (event.getButton()==MouseButton.SECONDARY) {
                var point=sceneToLocal(event.getSceneX(),event.getSceneY());
                anchor=unproject(point.getX(),point.getY());
                dismiss();
            }
        });
        setOnMouseDragged(event -> {
            if (!event.isSecondaryButtonDown() || anchor==null) return;
            var point=sceneToLocal(event.getSceneX(),event.getSceneY());
            var current=unproject(point.getX(),point.getY());
            pan(anchor.x()-current.x(),anchor.y()-current.y());
        });
        setOnMouseReleased(event -> anchor=null);
        setOnMouseClicked(event -> {
            if (event.getButton()==MouseButton.SECONDARY && event.isStillSincePress()) {
                var targets=hits(sceneToLocal(event.getSceneX(),event.getSceneY())).stream().filter(hit->!hit.item()).toList();
                double x=event.getScreenX(),y=event.getScreenY();
                if (targets.size()>1) choose(targets,sceneToLocal(event.getSceneX(),event.getSceneY()),hit->menu(hit,x,y));
                else if (targets.size()==1) menu(targets.getFirst(),x,y);
                return;
            }
            if (event.getButton()!=MouseButton.PRIMARY) return;
            if (!legacy) requestFocus();
            Point2D local=sceneToLocal(event.getSceneX(),event.getSceneY());
            if (event.isControlDown() && !legacy) {
                groundAim=unproject(local.getX(),local.getY());
                targetStatus.setText("Bodenziel "+Math.round(groundAim.x())+" / "+Math.round(groundAim.y()));
                return;
            }
            if (pin!=null && event.isShiftDown()) {
                pin.accept(unproject(local.getX(),local.getY()));
                return;
            }
            if (getChildren().contains(picker)) {
                dismiss();
                return;
            }
            var options=hits(local);
            if (options.size()>1 && !legacy) {
                choose(options,local,this::select);
                return;
            }
            if (!options.isEmpty()) {
                select(options.getFirst());
                if (event.getClickCount()==2 && !options.getFirst().item()) activate();
                return;
            }
            move(unproject(local.getX(),local.getY()));
        });
        clock=new AnimationTimer() {
            /** {@inheritDoc} */
            @Override public void handle(long now) { render(System.nanoTime()); }
        };
        clock.start();
    }

    /** Run the double-click action using the current personal selection. */
    void activate() {
        var chosen=targets.selected();
        if (chosen.isEmpty()) return;
        if (player.equals(chosen)) character.run();
        else if (targets.attack()!=0) attack.run();
        else if (Game.SMITH.equals(chosen)) speak.run();
        else if (address!=null) address.accept(chosen);
    }

    /** @param hit original choice, checked again against the current frame
     * @param x screen column
     * @param y screen row */
    private void menu(Hit hit,double x,double y) {
        select(hit);
        if (!valid(hit)) return;
        contextActor=targets.refresh(hit.actor());
        if (contextActor==null) return;
        if (address!=null) address.accept(contextActor.name());
        context.getItems().clear();
        option("Als Fokus",hit,()->{ targets.pin(); labels(); });
        if (Game.SMITH.equals(contextActor.name())) option("Sprechen",hit,speak);
        if (player.equals(hit.key())) option("Charakter",hit,character);
        if (contextActor.attitude()!=0) option("Angreifen",hit,attack);
        context.show(this,x,y);
    }

    /** @param text menu caption
     * @param hit required observation
     * @param action revalidated action */
    private void option(String text,Hit hit,Runnable action) {
        var item=new javafx.scene.control.MenuItem(text);
        item.setOnAction(event->{ if (valid(hit)) { select(hit); action.run(); } });
        context.getItems().add(item);
    }

    /**
     * @param projection displayed drop instance or null for actors
     * @param actor selected observation or null for items
     * @param key observation key or instance UUID
     * @param item whether to collect the target
     * @param group current representative or empty for a drop
     */
    private record Hit(String key,boolean item,String group,Actor actor,Drop projection) {}

    /**
     * @param local clicked position on the play surface
     * @return all items and displayed figures under the pointer
     */
    private List<Hit> hits(Point2D local) {
        var result=new ArrayList<Hit>();
        drops.forEach((id,drop) -> {
            if (!id.startsWith("view-") && drop.node.isVisible() && (drop.label.getBoundsInParent().contains(local) ||
                    project(drop.point.x(),drop.point.y(),.48).distance(local)<max(19,unit()*.54))) {
                result.add(new Hit(id,true,"",null,drop));
            }
        });
        if (!legacy) groups.forEach((key,leader) -> {
            var puppet=puppets.get(leader);
            if (!puppet.base.isVisible()) return;
            var centre=project(puppet.base.getTranslateX(),puppet.base.getTranslateZ(),.85);
            if (puppet.label.getBoundsInParent().contains(local) || centre.distance(local)<max(12,unit()*.55)) {
                if (targets.actor(key)!=null) result.add(new Hit(key,false,leader,targets.actor(key),null));
            }
        });
        return result;
    }

    /** Remove all references to the previous selection menu. */
    private void dismiss() {
        getChildren().remove(picker);
        picker.setContent(null);
        choices=List.of();
    }

    /**
     * @param candidates current hit set
     * @param point click position
     * @param action revalidates the choice before acting
     */
    private void choose(List<Hit> candidates,Point2D point,java.util.function.Consumer<Hit> action) {
        choices=List.copyOf(candidates);
        var buttons=new VBox(2);
        for (var hit : choices) {
            var button=new Button(hit.item() ? "Aufnehmen · "+drops.get(hit.key()).label.getText()
                    : targets.label(hit.actor())+(player.equals(hit.key())?" (ich)":""));
            button.setMaxWidth(Double.MAX_VALUE);
            button.setOnAction(event -> action.accept(hit));
            buttons.getChildren().add(button);
        }
        picker.setContent(buttons);
        double width=min(getWidth(),265), height=min(getHeight(),min(290,choices.size()*46+6));
        picker.resizeRelocate(min(point.getX(),getWidth()-width),min(point.getY(),getHeight()-height),width,height);
        picker.setVvalue(0);
        getChildren().add(picker);
        buttons.getChildren().getFirst().requestFocus();
    }

    /**
     * @param hit old choice
     * @return whether the same instance or group is still present
     */
    private boolean valid(Hit hit) {
        return hit.item() ? drops.get(hit.key())==hit.projection() : targets.refresh(hit.actor())!=null && hit.group().equals(groups.get(hit.key()));
    }

    /** @param hit chosen current target */
    private void select(Hit hit) {
        dismiss();
        if (!valid(hit)) return;
        if (hit.item()) {
            pending="";
            send.accept(Link.action("take",hit.key()));
        } else {
            targets.select(hit.key());
            requestFocus();
            labels();
        }
    }

    /** @param target visible destination or null */
    private void mark(Point target) {
        destination.setVisible(target!=null);
        if (target!=null) {
            destination.setTranslateX(target.x());
            destination.setTranslateZ(target.y());
        }
    }

    /**
     * @param frame currently allowed names and their unchanged world positions
     * @return leaders ordered with the local player first
     */
    private Map<String,Actor> group(Frame frame) {
        var leaders=new LinkedHashMap<String,Actor>();
        groups.clear();
        frame.actors().stream().filter(a -> a.name().equals(player)).findFirst()
                .ifPresent(a -> leaders.put(player,a));
        for (var actor : frame.actors()) {
            String key=actor.key();
            String leader=key;
            if (!legacy && !actor.name().equals(Game.ACCOUNT_DRAGON)) {
                for (var other : leaders.values()) {
                    if (other.name().startsWith("Drache · ")) continue;
                    if (hypot(other.x()-actor.x(),other.y()-actor.y())<.72) {
                        leader=other.key();
                        break;
                    }
                }
            }
            groups.put(key,leader);
            if (leader.equals(key)) leaders.put(key,actor);
        }
        return leaders;
    }

    /** Display the number of hidden members and the current selection on the leader. */
    private void labels() {
        targetStatus.setText(targets.status());
        String selected=targets.key();
        var counts=new HashMap<String,Integer>();
        groups.values().forEach(key -> counts.merge(key,1,Integer::sum));
        puppets.forEach((key,puppet) -> {
            int extra=counts.get(key)-1;
            String label=puppet.dragon?"Jungdrache":targets.label(puppet.next);
            if (puppet.next.name().equals(Game.ACCOUNT_DRAGON) && !priority.isBlank()) label+=" ◆ "+priority;
            if (extra>0) label+="  +"+extra;
            if (key.equals(groups.get(selected))) label+=key.equals(selected)?"  ✓":"  ·  "+targets.label(targets.actor(selected));
            puppet.label.setText(label);
        });
    }

    /** @param point intended destination from either map */
    void move(Point point) {
        var command=new Command("move",UUID.randomUUID().toString(),null,point.x(),point.y());
        if (!legacy) {
            pending=command.requestId();
            sentMove=System.nanoTime();
            confirmedMove=renderedMove=0;
            expires=System.nanoTime()+2_000_000_000L;
            mark(point);
        }
        send.accept(command);
    }

    /** Stops rendering when a session ends. */
    void stop() {
        context.hide();
        dismiss();
        targets.update(List.of());
        clock.stop();
        terrain(null);
        if (landscape!=null) landscape.dispose();
    }

    /** Select a personal observation and refresh its visible marker.
     * @param name observation key or unique group label, resolved against personal observations only */
    void selectMember(String name) {
        targets.select(name);
        labels();
    }

    /** @return centre requested on the next account frame, null to follow */
    Point camera() { return camera; }

    /** @return current display percentage and mode */
    javafx.beans.property.ReadOnlyStringProperty status() { return cameraText.getReadOnlyProperty(); }

    /** Refresh the display independently of input acknowledgements. */
    private void describe() {
        cameraText.set((camera==null?"":"Frei · ")+Math.round(zoom*100)+" %");
    }

    /** @param patch replacement from the current socket */
    void terrain(Patch patch) {
        if (landscape==null) return;
        chart.replace(patch);
        if (patch==null) position=null;
        reframe();
    }

    /** Project both displays from one local window, without blocking on the next reply. */
    private void reframe() {
        if (landscape==null) return;
        landscape.accept(chart.window(camera==null?position:camera));
        projection.accept(position);
    }

    /**
     * @param type observed version
     * @param bytes optional image
     */
    void material(org.jadv.protocol.Surface type,byte[] bytes) { landscape.material(type,bytes); }

    /**
     * @param cell observed symbol
     * @return public base colour
     */
    int baseColour(char cell) { return landscape.baseColour(cell); }

    /** @return number of observed textured versions */
    int textured() { return landscape.textured(); }

    /** @return currently rendered cell count for the streaming terrain */
    int drawn() { return landscape==null?0:landscape.drawn(); }

    /** Read the same window that supplies the exploration tool.
     * @return current local projection, absent on a legacy map */
    Patch window() { return landscape==null?null:landscape.current(); }

    /** @return current magnification */
    double magnification() { return zoom; }

    /** Return the camera to the controlled player. */
    void follow() {
        dismiss();
        camera=null;
        reframe();
        describe();
    }

    /**
     * @param dx eastward offset
     * @param dy northward offset
     */
    void pan(double dx,double dy) {
        dismiss();
        var terrain=window();
        int width=terrain==null?Patch.SIZE:terrain.width();
        int height=terrain==null?Patch.SIZE:terrain.height();
        cx=Math.clamp(cx+dx,0,small?35:map==null?width-1:map.width()-1);
        cy=Math.clamp(cy+dy,0,small?25:map==null?height-1:map.height()-1);
        camera=new Point(cx,cy);
        reframe();
        describe();
    }

    /** Changes the field of view without changing world coordinates.
     * @param amount logarithmic zoom delta
     */
    void zoom(double amount) {
        dismiss();
        zoom=Math.clamp(zoom*exp(amount),.5,1.5);
        describe();
    }

    /** Scales the view to the available space.
     * @return pixels per map unit at the focal plane
     */
    private double unit() {
        double base=min(getWidth()/21,getHeight()/13.8);
        if (landscape!=null) base=max(base,max(getWidth()/34,getHeight()/24));
        return max(1,base*zoom);
    }

    /** Converts map coordinates to pixels in this pane.
     * @param x map X
     * @param y map depth
     * @param height above ground
     * @return projected point
     */
    Point2D project(double x,double y,double height) {
        double dy=y-cy, depth=dy*COS-height*SIN;
        double scale=unit()/(1+depth*unit()/(LENS*max(1,getHeight())));
        return new Point2D(getWidth()*.5+(x-cx)*scale,getHeight()*.5-(dy*SIN+height*COS)*scale);
    }

    /** Intersects the camera ray with the ground plane.
     * @param x local horizontal pixel
     * @param y local vertical pixel
     * @return map target for server validation
     */
    Point unproject(double x,double y) {
        double v=(y-getHeight()*.5)/unit();
        double distance=LENS*getHeight()/unit();
        double dz=-v/(SIN+v*COS/distance);
        return new Point(cx+(x-getWidth()*.5)/unit()*(1+dz*COS/distance),cy+dz);
    }

    /** Updates the complete view, including departures.
     * @param frame private server snapshot
     */
    void update(Frame frame) {
        received=System.nanoTime();
        var leaders=group(frame);
        targets.update(frame.actors());
        if (context.isShowing() && targets.refresh(contextActor)==null) context.hide();
        puppets.entrySet().removeIf(entry -> {
            if (leaders.containsKey(entry.getKey())) return false;
            actors.getChildren().remove(entry.getValue().base);
            getChildren().remove(entry.getValue().label);
            return true;
        });
        for (Actor actor : leaders.values()) {
            var puppet=puppets.computeIfAbsent(actor.key(),ignored->new Puppet(actor.name()));
            puppet.accept(actor,frame);
            if (player.equals(actor.name())) {
                position=new Point(actor.x(),actor.y());
                reframe();
                if (!pending.isEmpty() && pending.equals(frame.replyId())) confirmedMove=sentMove;
                if (pending.equals(frame.replyId()) || received>=expires) pending="";
                if (pending.isEmpty()) mark(actor.target());
            }
        }
        labels();
        drops.entrySet().removeIf(entry -> {
            Drop drop = entry.getValue();
            if (drop.point.equals(frame.ground().get(entry.getKey()))
                    && drop.type.equals(frame.types().get(entry.getKey()))) return false;
            actors.getChildren().remove(drop.node);
            getChildren().remove(drop.label);
            return true;
        });
        frame.ground().forEach((id, point) -> drops.computeIfAbsent(id,
                key -> new Drop(key, frame.types().get(key), point)));
        if (choices.stream().anyMatch(hit -> !valid(hit))) dismiss();
        else if (!choices.isEmpty()) picker.toFront();
    }

    /** Interpolates between two confirmed poses over the measured step interval.
     * @param now monotonic clock in nanoseconds
     */
    private void render(long now) {
        Puppet hero=puppets.get(player);
        if (hero==null || getWidth()<2 || getHeight()<2) return;
        rendered++;
        if (confirmedMove!=0 && isVisible()) {
            renderedMove=System.nanoTime()-confirmedMove;
            confirmedMove=0;
        }
        if (!pending.isEmpty() && now>=expires) {
            pending="";
            mark(hero.next.target());
        }
        double age=Math.max(0,(now-received)/1e9);
        double t=Motion.fraction(age,interval);
        for (var puppet:puppets.values()) puppet.sample(t,age);
        double distance=LENS*getHeight()/unit();
        eye.setTranslateZ(-distance);
        eye.setNearClip(distance*.4);
        eye.setFarClip(distance*1.6);
        if (camera==null) {
            cx=hero.base.getTranslateX();
            cy=hero.base.getTranslateZ();
        }
        ground.setTranslateX(-cx);
        ground.setTranslateZ(-cy);
        if (meadow!=null) meadow.animate(now/1e9);
        var north=unproject(getWidth(),0);
        var south=unproject(0,getHeight());
        if (rendezvous!=null) {
            flag.setVisible(inView(rendezvous.x(),rendezvous.y(),north,south));
            position(flag,project(rendezvous.x(),rendezvous.y(),.3));
        }
        if (landscape!=null) landscape.show(2*cx-north.x(),north.x(),south.y(),north.y());
        for (var puppet:puppets.values()) {
            var a=puppet.next;
            boolean visible=inView(a.x(),a.y(),north,south);
            puppet.label.setVisible(visible);
            puppet.base.setVisible(visible);
            if (!visible) continue;
            double height=puppet.dragon ? ("fly".equals(a.action())?3.5:2.55) : 1.94;
            position(puppet.label,project(puppet.base.getTranslateX(),puppet.base.getTranslateZ(),height));
        }
        for (var drop:drops.values()) {
            Point p=drop.point;
            boolean visible=inView(p.x(),p.y(),north,south);
            drop.node.setVisible(visible);
            drop.label.setVisible(visible);
            if (!visible) continue;
            boolean close=hypot(hero.next.x()-p.x(),hero.next.y()-p.y())<=Game.REACH;
            drop.label.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("near"),close);
            drop.art.setTranslateY(-.1-.065*sin(now/3.5e8+p.x()));
            position(drop.label,project(p.x(),p.y(),1.19));
        }
    }

    /**
     * @param x actor column
     * @param y actor depth
     * @param north far right corner
     * @param south near left corner
     * @return whether the model may intersect the screen
     */
    private boolean inView(double x,double y,Point north,Point south) {
        return abs(x-cx)<=north.x()-cx+3 && y>=south.y()-4 && y<=north.y()+3;
    }

    /** Creates an overlay anchored in the world.
     * @param text German display name
     * @param style visual role
     * @return label floating over the map
     */
    private Label tag(String text,String style) {
        var label=new Label(text);
        label.setManaged(false);
        label.setMouseTransparent(true);
        label.getStyleClass().add(style);
        getChildren().add(label);
        return label;
    }

    /** Aligns the label above its anchor.
     * @param label overlay
     * @param point projected location
     */
    private static void position(Label label,Point2D point) {
        label.autosize();
        label.relocate(round(point.getX()-label.getWidth()/2),round(point.getY()-label.getHeight()));
    }

    /** Creates a ground-plane marker.
     * @param radius ground radius
     * @param color web paint
     * @param ring whether hollow
     * @return flat marker
     */
    private static MeshView disc(double radius,String color,boolean ring) {
        var mesh=new TriangleMesh();
        mesh.getTexCoords().addAll(0,0);
        int n=36;
        for (int i=0;i<n;i++) {
            double a=2*PI*i/n;
            for (double r:new double[]{radius,ring?radius-.055:0})
                mesh.getPoints().addAll((float)(r*cos(a)),0,(float)(r*sin(a)));
        }
        for (int i=0;i<n;i++) {
            int a=2*i,b=2*((i+1)%n);
            mesh.getFaces().addAll(a,0,b,0,a+1,0);
            if (ring) mesh.getFaces().addAll(a+1,0,b,0,b+1,0);
        }
        var shape=new MeshView(mesh);
        shape.setCullFace(CullFace.NONE);
        shape.setMaterial(new PhongMaterial(Color.web(color)));
        shape.setTranslateY(ring?-.052:-.032);
        return shape;
    }

    /** Model and pickup target for one item. */
    private final class Drop {
        /** Projected appearance, including anonymous outlines. */
        final String type;
        /** Parent on the ground. */
        final Group node=new Group();
        /** Floating geometry. */
        final Group art;
        /** Item location. */
        final Point point;
        /** Clickable name. */
        final Label label;

        /** Loads the corresponding miniature.
         * @param id instance key
         * @param type visual definition key
         * @param point world position
         */
        Drop(String id, String type, Point point) {
            this.type=type;
            ItemType item=Game.ACCOUNT_TYPES.get(type);
            this.point=point;
            boolean light=type.equals("light");
            label=tag(item!=null?item.name():light?"Licht":"Gegenstand","loot");
            label.setId("take-"+id);
            if (!id.startsWith("view-")) label.getStyleClass().add("loot-"+type);
            if (item!=null && Game.ITEM_TYPES.containsKey(item.id())) {
                art=Figures.item(item.modelId());
                art.getTransforms().add(new Scale(.012,.012,.012));
            } else {
                var orb=new javafx.scene.shape.Sphere(light?.28:.18);
                orb.setMaterial(new PhongMaterial(Color.web(light?"#ffdb68":"#717987")));
                art=new Group(orb);
            }
            node.getChildren().addAll(disc(.46,"#47352380",false),disc(.46,"#ffdc76",true),art);
            node.setTranslateX(point.x());
            node.setTranslateZ(point.y());
            actors.getChildren().add(node);
        }
    }

    /** Animated presentation of one server actor. */
    private final class Puppet {
        /** Label above the head. */
        final Label label;
        /** Includes a shadow and tracking ring. */
        final Group base=new Group();
        /** Rotation independent of asymmetric model bounds. */
        final Rotate facing=new Rotate(0,Rotate.Y_AXIS);
        /** Whether this is the autonomous creature. */
        final boolean dragon;
        /** Current equipment model. */
        Figures model;
        /** Public model keys including changes of type under a retained piece ID. */
        private java.util.Set<String> equipment=java.util.Set.of();
        /** Previous state. */
        Actor last;
        /** Newest state. */
        Actor next;

        /** Adds an actor at its spawn point.
         * @param name display name
         */
        Puppet(String name) {
            dragon=legacy ? "Drache".equals(name) : name.startsWith("Drache · ");
            label=tag(dragon?"Jungdrache":name,player.equals(name)?"hero":"actor");
            base.getChildren().add(disc(dragon?.76:.43,"#1b281d72",false));
            if (player.equals(name)) base.getChildren().add(disc(.54,"#eaffba",true));
            actors.getChildren().add(base);
        }

        /** Rebuilds only when equipment changes.
         * @param actor confirmed state
         * @param frame item identities for this view
         */
        void accept(Actor actor, Frame frame) {
            var models=actor.equipped().isEmpty()?java.util.Set.<String>of():Controls.models(frame,actor);
            if (!legacy && actor.name().startsWith("Gestalt · ")) {
                if (next==null) {
                    var shape=new javafx.scene.shape.Sphere(.4);
                    shape.setScaleY(2);
                    shape.setTranslateY(-.8);
                    shape.setMaterial(new PhongMaterial(Color.web("#454855")));
                    base.getChildren().add(shape);
                }
            } else if (model==null || !equipment.equals(models)) {
                equipment=models;
                if (model!=null) base.getChildren().remove(model.node());
                model=dragon?Figures.dragon():Figures.human(actor.name(),models);
                model.node().getTransforms().addAll(facing,new Scale(.0105,.0105,.0105));
                base.getChildren().add(model.node());
            }
            last=next==null || snap || !legacy && Motion.jump(next,actor)?actor:next;
            next=actor;
        }

        /** Sets ground position, orientation and animation.
         * @param t interpolation fraction
         * @param age time since last packet
         */
        void sample(double t,double age) {
            base.setTranslateX(last.x()+(next.x()-last.x())*t);
            base.setTranslateZ(last.y()+(next.y()-last.y())*t);
            facing.setAngle(-last.heading()-IEEEremainder(next.heading()-last.heading(),360)*t);
            if (model!=null) {
                model.node().setRotationAxis(javafx.scene.transform.Rotate.X_AXIS);
                model.node().setRotate(next.action().equals("dead")?90:0);
                model.pose(next.action(),legacy?next.elapsed()+age:Motion.phase(last,next,t));
            }
        }
    }

    /** Start of the last submitted movement and that of the acknowledged movement awaiting a pulse. */
    private long sentMove,confirmedMove;
    /** Input-to-render latency in nanoseconds, zero until confirmation reaches a visible pulse. */
    @lombok.Getter(value=lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
    private long renderedMove;

    /** Number of active render pulses for this field. */
    private long rendered;

    /** @return pulses with a live hero and non-empty viewport */
    long rendered() { return rendered; }

    /** Measure time since the field last displayed an update.
     * @return nanoseconds since the most recently displayed update, negative while unavailable */
    long age() { return isVisible() && received!=0?System.nanoTime()-received:-1; }
}
