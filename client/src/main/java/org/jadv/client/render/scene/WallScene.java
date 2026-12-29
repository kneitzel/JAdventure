package org.jadv.client.render.scene;

import com.jme3.asset.AssetManager;
import com.jme3.bounding.BoundingBox;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Ray;
import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.jadv.client.exploration.CameraRig;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

/** Draws only current released field edges and cuts their foreground geometry without changing the map. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class WallScene {
    /** Raised boundary strip retained after the upper part of an obscuring wall is removed. */
    private static final float SILL = .18f;
    /** Original model's hinge point along its local X edge. */
    private static final float HINGE = .43f;
    /** Allow rotation, displayed height and attachments around the ground viewport. */
    private static final double MARGIN = 3.5;
    /** Original asset loader. */
    private final AssetManager assets;
    /** Scene layer for only the current projection. */
    private final Node root = new Node("Wandbauteile");
    /** Reusable original full and cut geometries, independent of permissions. */
    private final Map<BuildKit.Piece, Model> prototypes = new EnumMap<>(BuildKit.Piece.class);
    /** Bounded viewport instances, discarded when not granted or no longer in view. */
    private final Map<String, Placement> placements = new HashMap<>();

    /**
     * @param full complete original model
     * @param shortForm lower portion of the same model
     */
    private record Model(Spatial full, Spatial shortForm) {}

    /**
     * @param edge current authorised state of the placement
     * @param model mount and rotation in scene coordinates
     * @param full normal model
     * @param shortForm truncated appearance of the same model
     * @param bounds original submesh limits in world coordinates
     */
    private record Placement(FieldEdge edge, Node model, Spatial full, Spatial shortForm, List<BoundingBox> bounds) {
        /**
         * @param cut whether to show the lower portion only
         */
        void show(boolean cut) {
            var next = cut ? shortForm : full;
            if (next.getParent() == null) {
                model.detachAllChildren();
                model.attachChild(next);
            }
        }

        /**
         * @param rays samples of the protected floor and character
         * @param player currently displayed character
         * @return whether the model has a front face covering a visible sample
         */
        boolean obscures(List<Ray> rays,Point player) {
            var centre = edge.centre();
            if (Math.abs(centre.x()-player.x())>2.5 || Math.abs(centre.y()-player.y())>5) return false;
            for (var bound : bounds) for (var ray : rays) if (bound.intersects(ray)) return true;
            return false;
        }
    }

    /**
     * @param stage active world root
     * @param patch current authorised terrain window
     * @param rig actual world camera and viewport
     * @param player currently displayed location of the controlled character
     * @param surfaces approved terrain definitions for the visit
     */
    void show(Node stage, Patch patch, CameraRig rig, Point player, Map<Character, Surface> surfaces) {
        if (patch == null || patch.edges().isEmpty()) {
            clear();
            return;
        }
        var box = rig.box();
        var southWest = rig.ground(box.x(),box.y()+box.height());
        var northEast = rig.ground(box.x()+box.width(),box.y());
        var drawn = new HashSet<String>();
        for (var edge : patch.edges()) {
            var centre = edge.centre();
            if (centre.x() < southWest.x()-MARGIN || centre.x() > northEast.x()+MARGIN
                    || centre.y() < southWest.y()-MARGIN || centre.y() > northEast.y()+MARGIN) continue;
            drawn.add(edge.id());
            place(edge);
        }
        placements.entrySet().removeIf(entry -> {
            if (drawn.contains(entry.getKey())) return false;
            entry.getValue().model().removeFromParent();
            return true;
        });
        if (placements.isEmpty()) {
            root.removeFromParent();
            return;
        }
        if (root.getParent() == null) stage.attachChild(root);

        var rays = protectedRays(patch,rig,player,surfaces);
        var cut = new HashSet<String>();
        var segments = new HashSet<FieldEdge.Segment>();
        for (var placement : placements.values()) {
            var kind = BuildKit.Piece.find(placement.edge().piece());
            if ((FieldEdge.structural(kind) || kind==BuildKit.Piece.PASSAGE)
                    && placement.obscures(rays,player)) {
                cut.add(placement.edge().id());
                segments.addAll(placement.edge().segments());
            }
        }
        placements.values().forEach(piece -> piece.show(cut.contains(piece.edge().id())
                || !FieldEdge.structural(BuildKit.Piece.find(piece.edge().piece()))
                && piece.edge().segments().stream().anyMatch(segments::contains)));
    }

    /**
     * @param edge visible placement to add or replace
     */
    private void place(FieldEdge edge) {
        var previous = placements.get(edge.id());
        if (previous != null && previous.edge().equals(edge)) return;
        if (previous != null) previous.model().removeFromParent();
        var piece = BuildKit.Piece.find(edge.piece());
        var data = prototypes.computeIfAbsent(piece, this::load);
        var full = leaf(data.full(), edge, "Voll");
        var shortForm = leaf(data.shortForm(), edge, "Gekürzt");
        var mount = new Node("wall:" + edge.id());
        var centre = edge.centre();
        mount.setLocalTranslation((float)centre.x(),0,(float)-centre.y());
        mount.setLocalRotation(new Quaternion().fromAngleAxis(edge.turns()*FastMath.HALF_PI,Vector3f.UNIT_Y));
        if (edge.corner()) mount.setLocalScale(2,1,2);
        mount.attachChild(full);
        mount.updateGeometricState();
        var bounds = new ArrayList<BoundingBox>();
        full.depthFirstTraversal(part -> {
            if (part instanceof Geometry && part.getWorldBound() instanceof BoundingBox box) {
                bounds.add(new BoundingBox(box.getCenter(),box.getXExtent(),box.getYExtent(),box.getZExtent()));
            }
        });
        root.attachChild(mount);
        placements.put(edge.id(),new Placement(edge,mount,full,shortForm,List.copyOf(bounds)));
    }

    /**
     * @param prototype unmodified original model or cutaway variant
     * @param edge current placement, including the permitted open state of a door
     * @param name displayed geometry variant
     * @return independently mounted view of the original piece
     */
    private static Spatial leaf(Spatial prototype, FieldEdge edge, String name) {
        var model = prototype.clone();
        if (!edge.piece().equals(BuildKit.Piece.DOOR.id()) || edge.blocksMovement() || edge.blocksSight()) {
            model.setName(name);
            return model;
        }
        var wrapper = new Node(name);
        var hinge = new Node("Scharnier");
        hinge.setLocalTranslation(-HINGE,0,0);
        hinge.setLocalRotation(new Quaternion().fromAngleAxis(FastMath.HALF_PI,Vector3f.UNIT_Y));
        model.move(HINGE,0,0);
        hinge.attachChild(model);
        wrapper.attachChild(hinge);
        return wrapper;
    }

    /**
     * @param piece stable original kit model
     * @return full model and a generated base which keeps its original material
     */
    private Model load(BuildKit.Piece piece) {
        var full = assets.loadModel(piece.modelResource());
        var shortForm = full.clone();
        shortForm.updateGeometricState();
        var upper = new ArrayList<Geometry>();
        shortForm.depthFirstTraversal(part -> {
            if (!(part instanceof Geometry geometry) || !(geometry.getWorldBound() instanceof BoundingBox box)) return;
            if (box.getCenter().y - box.getYExtent() >= SILL) upper.add(geometry);
            else if (box.getCenter().y + box.getYExtent() > SILL) cutVertices(geometry);
        });
        upper.forEach(WallScene::prune);
        if (shortForm instanceof Node group && group.getQuantity()==0) return new Model(full,new Node());
        return new Model(full,shortForm);
    }

    /**
     * Remove an upper piece and any groups left without geometry, whose bounds may still
     * describe their former contents in the engine's scene graph.
     * @param part removed spatial
     */
    private static void prune(Spatial part) {
        var parent = part.getParent();
        part.removeFromParent();
        while (parent!=null && parent.getQuantity()==0 && parent.getParent()!=null) {
            var next = parent.getParent();
            parent.removeFromParent();
            parent = next;
        }
    }

    /**
     * Keep the original material, texture coordinates and mesh structure. Capped
     * vertices use a separate buffer so a cutaway never changes the full model.
     * @param geometry one static submesh crossing the cut plane
     */
    private static void cutVertices(Geometry geometry) {
        var original = geometry.getMesh();
        var input = original.getFloatBuffer(VertexBuffer.Type.Position);
        var positions = BufferUtils.createFloatBuffer(input.capacity());
        var local = new Vector3f();
        var world = new Vector3f();
        for (int i=0; i<input.capacity(); i+=3) {
            local.set(input.get(i), input.get(i+1), input.get(i+2));
            geometry.localToWorld(local,world);
            if (world.y > SILL) {
                world.y = SILL;
                geometry.worldToLocal(world,local);
            }
            positions.put(local.x).put(local.y).put(local.z);
        }
        var mesh = original.clone();
        mesh.clearBuffer(VertexBuffer.Type.Position);
        mesh.setBuffer(VertexBuffer.Type.Position,3,positions.flip());
        mesh.updateBound();
        geometry.setMesh(mesh);
    }

    /**
     * @param patch current release
     * @param rig current camera
     * @param player interpolated position shown in the world
     * @param surfaces approved terrain definitions
     * @return rays from the character and nearby directly reachable, observed floor toward the camera
     */
    private static List<Ray> protectedRays(Patch patch, CameraRig rig, Point player, Map<Character, Surface> surfaces) {
        var rays = new ArrayList<Ray>();
        for (double offset : new double[]{-.22,0,.22}) {
            rig.towardCamera(player.x()+offset,player.y(),.23,rays);
            rig.towardCamera(player.x()+offset,player.y(),1.1,rays);
        }
        var terrain = patch.released(surfaces);
        int column = (int)player.x(), row = (int)player.y();
        for (int y=row-1; y<=row+1; y++) for (int x=column-1; x<=column+1; x++) {
            if (!patch.live(x,y) || terrain.cell(x,y)=='?' || terrain.solid(x,y)) continue;
            var target = new Point(x+.5,y+.5);
            if (Math.hypot(target.x()-player.x(),target.y()-player.y())<=1.35
                    && !terrain.edgeBarrier(player,target,Game.PLAYER_RADIUS,false)) {
                rig.towardCamera(target.x(),target.y(),.015,rays);
            }
        }
        return rays;
    }

    /** Withdraw every current placement without retaining identifiers from an earlier view. */
    void clear() {
        if (placements.isEmpty()) return;
        placements.clear();
        root.detachAllChildren();
        root.removeFromParent();
    }
}
