package org.jadv.client.authoring;

import com.jme3.anim.tween.action.ClipAction;
import com.jme3.asset.AssetManager;
import com.jme3.asset.ModelKey;
import com.jme3.light.DirectionalLight;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.shape.Box;
import com.jme3.scene.shape.Torus;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.WorldDocuments;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jadv.client.render.asset.LocalGlb;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.model.AnimalRig;
import org.jadv.client.render.model.Artwork;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Game;

/** A separately lit, scoped viewport using the same animal rig and approved files as gameplay. */
public final class EditorAnimalPreview implements AutoCloseable {
    enum Speed { QUARTER(.25,"¼×"), HALF(.5,"½×"), NORMAL(1,"1×"), DOUBLE(2,"2×");
        final double multiplier;
        final String label;
        Speed(double multiplier,String label) { this.multiplier=multiplier;this.label=label; }
    }

    private final AssetManager assets;
    private final RenderManager renderer;
    private final Node stage=new Node("Tiermodellvorschau");
    private final Node guides=new Node("Boden und Kollisionsgrenze");
    private final Map<String,String> assigned=new LinkedHashMap<>();
    private ViewPort viewport;
    private AnimalRig animal;
    private Geometry contact;
    private UUID model;
    private String path="",state="idle",shown="";
    private List<String> clips=List.of();
    private double phase;
    private float rotation=140,zoom=1;
    private boolean playing,collisions=true;
    private Speed speed=Speed.NORMAL;

    public EditorAnimalPreview(AssetManager assets,RenderManager renderer) {
        this.assets=assets;
        this.renderer=renderer;
        Human.illuminate(stage);
        stage.addLight(new DirectionalLight(new Vector3f(-.5f,-1,-1).normalizeLocal(),ColorRGBA.White));
        stage.attachChild(guides);
    }

    /** Read actual effective NPC/Model fields and the exact approved GLB bytes in the open draft. */
    void open(WorldDocuments documents,UUID definition,Map<String,String> approvals) throws IOException {
        clear();
        var project=WorldProject.fromDefinitions(documents.definitions());
        var graph=ContentGraph.check(project);
        var entry=project.definition(definition).orElseThrow(()->new IOException("Modelldefinition fehlt."));
        var data=graph.effective(entry.id()).values();
        if (entry.kind()==WorldProject.Kind.NPCS) {
            String ref=data.path("model").asText();
            if (ref.isBlank()) throw new IOException("Dem NPC ist kein Modell zugeordnet.");
            path=ref;
            if (!ref.startsWith("Assets/")) entry=project.resolve(WorldProject.Kind.MODELS,ref).definition();
        }
        if (entry.kind()==WorldProject.Kind.MODELS) {
            model=entry.id();
            data=graph.effective(entry.id()).values();
            path=data.path("file").asText();
        }
        if (!path.toLowerCase(Locale.ROOT).endsWith(".glb")) throw new IOException("Für die Tiervorschau eine geprüfte GLB wählen.");
        var bytes=documents.previewAsset(path,LocalGlb.LIMIT,data.path("origin").path("sha256").asText(),approvals);
        var visual=assets.loadAssetFromStream(new ModelKey(path),new ByteArrayInputStream(bytes));
        AnimalRig checked=AnimalRig.controls(path,visual);
        var available=new ArrayList<String>();
        for (String name:checked.clock().getAnimClipsNames()) {
            if (checked.clock().action(name) instanceof ClipAction action && action.getLength()>0) {
                action.setTransitionLength(0);
                available.add(name);
            }
        }
        clips=available.stream().sorted().toList();
        if (clips.isEmpty()) throw new IOException("Keine verwendbare Tierbewegung im Modell.");
        var art=standard(path);
        if (art!=null) {
            var defaults=art.mapping().path("clips");
            for (String key:AnimalRig.STATES) assigned.put(key,defaults.path(key).asText());
        }
        var mapping=data.path("animations");
        for (String key:AnimalRig.STATES) if (mapping.has(key)) assigned.put(key,mapping.path(key).asText());
        animal=checked;
        animal.clock().setGlobalSpeed(0);
        stage.attachChild(animal.model());
        configureGuides((float)Game.PLAYER_RADIUS);
        pose();
    }

    private static Artwork standard(String path) {
        for (var entry:Artwork.values()) if (entry.animal() && path.equals("Assets/Animals/"+entry.getId()+".glb")) return entry;
        return null;
    }

    private void configureGuides(float radius) {
        guides.detachAllChildren();
        guides.attachChild(geometry("Boden y = 0",new Box(Math.max(radius*1.6f,1.5f),.015f,1.65f),0x445740,0,-.015f,0));
        var ring=geometry("Kollisionsgrenze",new Torus(16,54,.012f,radius),0x55d1cc,0,.012f,0);
        ring.rotate(FastMath.HALF_PI,0,0);
        guides.attachChild(ring);
        contact=geometry("Trefferpunkt",new Box(.045f,.035f,.055f),0xff8a59,0,.036f,-radius);
        guides.attachChild(contact);
    }

    private Geometry geometry(String label,com.jme3.scene.Mesh mesh,int rgb,float x,float y,float z) {
        var geometry=new Geometry(label,mesh);
        var material=new Material(assets,"Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color",ColorRGBA.fromRGBA255(rgb>>16,rgb>>8&255,rgb&255,255));
        geometry.setMaterial(material);
        geometry.setLocalTranslation(x,y,z);
        return geometry;
    }

    boolean ready() { return animal!=null; }
    String current() { return state; }
    double phase() { return phase; }
    String activeClip(String key) { return assigned.getOrDefault(key,""); }
    String path() { return path; }
    boolean playing() { return playing; }
    Speed speed() { return speed; }
    boolean collisions() { return collisions; }
    boolean hasDocument() { return model!=null; }

    String problem() {
        if (!ready()) return "";
        var missing=AnimalRig.STATES.stream().filter(key->!clips.contains(activeClip(key))).toList();
        return missing.isEmpty()?"":"Fehlende oder ungültige Zuordnungen: "+String.join(", ",missing);
    }

    void select(String key) {
        if (ready() && AnimalRig.STATES.contains(key)) {
            state=key;
            phase="dead".equals(key)?1:0;
            playing=false;
            pose();
        }
    }

    void assign(String key,int step) {
        if (!ready() || !AnimalRig.STATES.contains(key)) return;
        int index=clips.indexOf(activeClip(key));
        assigned.put(key,clips.get(index<0?0:Math.floorMod(index+step,clips.size())));
        select(key);
    }

    boolean apply(WorldDocuments documents) throws IOException {
        if (model==null) throw new IOException("Zum Speichern eine Models-Definition mit diesem GLB öffnen.");
        if (!problem().isBlank()) throw new IOException(problem());
        var definition=documents.document(model).orElseThrow(()->new IOException("Modelldefinition fehlt."));
        var data=definition.data();
        var mapping=data.path("animations").isObject()?data.withObject("animations"):Game.JSON.createObjectNode();
        assigned.forEach(mapping::put);
        data.set("animations",mapping);
        return documents.edit(model,data);
    }

    void changeSpeed() { speed=Speed.values()[(speed.ordinal()+1)%Speed.values().length]; }
    void toggle() { if (ready()) playing=!playing; }
    void toggleCollisions() { collisions=!collisions; }
    void rotate(int direction) { rotation=Math.floorMod(Math.round(rotation)+15*direction,360); }
    void zoom(int direction) { zoom=Math.clamp(zoom+.15f*direction,.45f,3.8f); }
    void step(int direction) {
        playing=false;
        phase=Math.clamp((Math.round(phase*16)+direction)/16.0,0,1);
        pose();
    }
    void contact() { state="attack";phase=AnimalRig.CONTACT;playing=false;pose(); }

    private void pose() {
        if (animal==null) return;
        var name=activeClip(state);
        if (!clips.contains(name)) name=clips.getFirst();
        var action=animal.clock().action(name);
        if (!name.equals(shown)) {
            shown=name;
            animal.clock().setCurrentAction(name);
        }
        animal.clock().setTime(Math.clamp(phase*action.getLength(),0,Math.nextDown(action.getLength())));
        boolean atContact=state.equals("attack") && Math.abs(phase-AnimalRig.CONTACT)<.032;
        contact.setCullHint(atContact && collisions?com.jme3.scene.Spatial.CullHint.Inherit:com.jme3.scene.Spatial.CullHint.Always);
    }

    void frame(Tools.Box box,int width,int height,int pixelsX,int pixelsY,float tpf) {
        if (animal==null || box==null || box.width()<2 || box.height()<2 || width<1 || height<1) {
            hide();
            return;
        }
        if (viewport==null) {
            var camera=new Camera(pixelsX,pixelsY);
            camera.setParallelProjection(true);
            viewport=renderer.createMainView("Tiermodellvorschau",camera);
            viewport.setClearFlags(true,true,false);
            viewport.setBackgroundColor(ColorRGBA.fromRGBA255(22,39,47,255));
            viewport.attachScene(stage);
        }
        var camera=viewport.getCamera();
        camera.resize(pixelsX,pixelsY,false);
        camera.setViewPort(box.x()/(float)width,(box.x()+box.width())/(float)width,
                1-(box.y()+box.height())/(float)height,1-box.y()/(float)height);
        float vertical=1.28f/zoom,horizontal=vertical*box.width()/box.height();
        camera.setFrustum(.05f,25,-horizontal,horizontal,vertical,-vertical);
        camera.setLocation(new Vector3f(2.4f,1.75f,4.7f));
        camera.lookAt(new Vector3f(0,.44f,0),Vector3f.UNIT_Y);
        var facing=new com.jme3.math.Quaternion().fromAngleAxis(rotation*FastMath.DEG_TO_RAD,Vector3f.UNIT_Y);
        animal.model().setLocalRotation(facing);
        guides.setLocalRotation(facing);
        guides.getChild("Kollisionsgrenze").setCullHint(collisions?com.jme3.scene.Spatial.CullHint.Inherit:com.jme3.scene.Spatial.CullHint.Always);
        if (playing && !state.equals("dead")) {
            String name=activeClip(state);
            if (clips.contains(name)) {
                phase=(phase+Math.min(tpf,.1f)*speed.multiplier/animal.clock().action(name).getLength())%1;
            }
        }
        pose();
        stage.updateLogicalState(0);
        stage.updateGeometricState();
        viewport.setEnabled(true);
    }

    void hide() { if (viewport!=null) viewport.setEnabled(false); }

    private void clear() {
        hide();
        if (animal!=null) animal.model().removeFromParent();
        animal=null;
        model=null;
        path="";
        state="idle";
        shown="";
        phase=0;
        playing=false;
        assigned.clear();
        clips=List.of();
    }

    @Override public void close() {
        clear();
        if (viewport!=null) {
            renderer.removeMainView(viewport);
            viewport=null;
        }
    }
}
