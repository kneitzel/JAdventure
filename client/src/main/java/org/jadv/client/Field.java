package org.jadv.client;

import javafx.animation.AnimationTimer;
import javafx.geometry.Point2D;
import javafx.scene.*;
import javafx.scene.control.Label;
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
import org.jadv.protocol.*;
import java.util.*;
import java.util.function.Consumer;
import static java.lang.Math.*;

/** The camera tracks the interpolated local actor, never a speculative position. */
final class Field extends Pane {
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

    /**
     * Binds the world to one admitted session.
     * @param welcome initial content
     * @param send command dispatcher
     */
    Field(Welcome welcome, Consumer<Command> send) {
        this.send=send;
        map=welcome.map();
        player=welcome.player();
        meadow=new Meadow(map);
        var fill=new AmbientLight(Color.web("#63665c"));
        fill.getScope().add(actors);
        ground.getChildren().addAll(meadow,destination,actors,fill);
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
        setOnScroll(event -> zoom(event.getDeltaY()*.002));
        setOnMouseClicked(event -> {
            if (event.getButton()!=MouseButton.PRIMARY) return;
            Point2D local=sceneToLocal(event.getSceneX(),event.getSceneY());
            for (var entry : drops.entrySet()) {
                var drop=entry.getValue();
                if (drop.node.isVisible() && (drop.label.getBoundsInParent().contains(local) ||
                        project(drop.point.x(),drop.point.y(),.48).distance(local) < max(19,unit()*.54))) {
                    send.accept(Link.action("take",entry.getKey()));
                    return;
                }
            }
            Point point=unproject(local.getX(),local.getY());
            send.accept(new Command("move",UUID.randomUUID().toString(),null,point.x(),point.y()));
        });
        clock=new AnimationTimer() {
            /** {@inheritDoc} */
            @Override public void handle(long now) { render(System.nanoTime()); }
        };
        clock.start();
    }

    /** Stops rendering when a session ends. */
    void stop() { clock.stop(); }

    /** Changes the field of view while keeping the local player centered.
     * @param amount logarithmic zoom delta
     */
    void zoom(double amount) { zoom=Math.clamp(zoom*exp(amount),.66,1.9); }

    /** Scales the view to the available space.
     * @return pixels per map unit at the focal plane
     */
    private double unit() { return max(1,min(getWidth()/21,getHeight()/13.8)*zoom); }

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
        puppets.entrySet().removeIf(entry -> {
            if (frame.actors().stream().anyMatch(a->a.name().equals(entry.getKey()))) return false;
            actors.getChildren().remove(entry.getValue().base);
            getChildren().remove(entry.getValue().label);
            return true;
        });
        for (Actor actor : frame.actors()) {
            var puppet=puppets.computeIfAbsent(actor.name(),Puppet::new);
            puppet.accept(actor, frame);
            if (player.equals(actor.name())) {
                Point target=actor.target();
                destination.setVisible(target!=null);
                if (target!=null) {
                    destination.setTranslateX(target.x());
                    destination.setTranslateZ(target.y());
                }
            }
        }
        drops.entrySet().removeIf(entry -> {
            Drop drop = entry.getValue();
            if (drop.point.equals(frame.ground().get(entry.getKey()))) return false;
            actors.getChildren().remove(drop.node);
            getChildren().remove(drop.label);
            return true;
        });
        frame.ground().forEach((id, point) -> drops.computeIfAbsent(id,
                key -> new Drop(key, Game.ITEM_TYPES.get(frame.types().get(key)), point)));
    }

    /** Interpolates between two confirmed poses over a single server tick.
     * @param now monotonic clock in nanoseconds
     */
    private void render(long now) {
        Puppet hero=puppets.get(player);
        if (hero==null || getWidth()<2 || getHeight()<2) return;
        double age=Math.clamp((now-received)/1e9,0,.1);
        double t=min(1,age*20);
        for (var puppet:puppets.values()) puppet.sample(t,age);
        double distance=LENS*getHeight()/unit();
        eye.setTranslateZ(-distance);
        eye.setNearClip(distance*.4);
        eye.setFarClip(distance*1.6);
        cx=hero.base.getTranslateX();
        cy=hero.base.getTranslateZ();
        ground.setTranslateX(-cx);
        ground.setTranslateZ(-cy);
        meadow.animate(now/1e9);
        for (var puppet:puppets.values()) {
            var a=puppet.next;
            double height=puppet.dragon ? ("fly".equals(a.action())?3.5:2.55) : 1.94;
            position(puppet.label,project(puppet.base.getTranslateX(),puppet.base.getTranslateZ(),height));
        }
        for (var drop:drops.values()) {
            if (!drop.node.isVisible()) continue;
            Point p=drop.point;
            boolean close=hypot(cx-p.x(),cy-p.y())<=Game.REACH;
            drop.label.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("near"),close);
            drop.art.setTranslateY(-.1-.065*sin(now/3.5e8+p.x()));
            position(drop.label,project(p.x(),p.y(),1.19));
        }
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
         * @param item visual definition
         * @param point world position
         */
        Drop(String id, ItemType item, Point point) {
            this.point=point;
            label=tag(item.name(),"loot");
            label.setId("take-"+id);
            label.getStyleClass().add("loot-"+item.id());
            art=Figures.item(item.modelId());
            art.getTransforms().add(new Scale(.012,.012,.012));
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
        /** Previous state. */
        Actor last;
        /** Newest state. */
        Actor next;

        /** Adds an actor at its spawn point.
         * @param name display name
         */
        Puppet(String name) {
            dragon="Drache".equals(name);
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
            if (model==null || !next.equipped().equals(actor.equipped())) {
                if (model!=null) base.getChildren().remove(model.node());
                model=dragon?Figures.dragon():Figures.human(actor.name(),Controls.models(frame, actor));
                model.node().getTransforms().addAll(facing,new Scale(.0105,.0105,.0105));
                base.getChildren().add(model.node());
            }
            last=next==null?actor:next;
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
            model.pose(next.action(),next.elapsed()+age);
        }
    }
}
