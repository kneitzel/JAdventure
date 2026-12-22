package org.jadv.client.model;

import javafx.geometry.Point3D;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.transform.Rotate;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static java.lang.Math.*;
import static org.jadv.client.model.Shapes.*;

/** A dressed skeleton with wrist targets bound to the selected weapon grips. */
final class Hero extends Group {
    /** Body proportions and sockets. */
    private final Asset rig;
    /** Upper body, turning about the hips. */
    private final Group body = new Group();
    /** Neck pivot for the gaze. */
    private final Group head = new Group();
    /** Fabric trailing behind the body. */
    private final Group cloak;
    /** Legs and arms are indexed from the sword side. */
    private final Limb[] limbs = new Limb[4];
    /** Equipped blade or null for a free fist. */
    private final Asset blade;
    /** Equipped shield or null for a free off hand. */
    private final Asset guard;
    /** Two separate grip sockets share a single sword. */
    private final boolean heavy;
    /** Root of the blade in body space. */
    private final Group weapon;
    /** Shield origin is its inner handle. */
    private final Group shield;

    /**
     * Assembles a modular outfit and adds the individual pieces to their moving joints.
     * @param rig body definition
     * @param name test character
     * @param equipped model keys for server-confirmed equipment
     */
    Hero(Asset rig, String name, Set<String> equipped) {
        this.rig = rig;
        var clothing = new HashMap<String,Asset>();
        var outfit = rig.outfits().getOrDefault(name,rig.outfits().get("Robin"));
        outfit.forEach((slot,style) -> clothing.put(slot,equipped.contains(slot)
                ? Asset.item(slot) : Asset.load("clothing/" + style + "/" + slot)));
        heavy = equipped.contains("greatsword");
        blade = heavy ? Asset.item("greatsword") : equipped.contains("sword") ? Asset.item("sword") : null;
        guard = !heavy && equipped.contains("shield") ? Asset.item("shield") : null;
        weapon = blade == null ? new Group() : blade.build("held");
        weapon.setId(heavy ? "greatsword" : "sword");
        shield = guard == null ? new Group() : guard.build("held");
        shield.setId("shield");
        cloak = clothing.get("chest").build("cloak");
        getChildren().add(body);
        body.getChildren().addAll(cloak,head,clothing.get("chest").build("torso"));
        if (blade != null) body.getChildren().add(weapon);
        if (guard != null) body.getChildren().add(shield);
        head.getChildren().add(clothing.get("head").build("cap"));
        buildFace();
        for (int i = 0; i < 4; i++) {
            limbs[i] = new Limb(i >= 2,clothing);
            (i < 2 ? getChildren() : body.getChildren()).add(limbs[i]);
        }
    }

    /** Adds eyes and facial features in front of the cap. */
    private void buildFace() {
        head.getChildren().addAll(
                ball(0,-121,-8,27,24,24,rig.colors().get("skin")),
                ball(0,-123,-32,3,2.4,2.3,"#df824b"),
                rod(-4,-114,-31,0,-113,-31,1,"#863c2b"),
                rod(0,-113,-31,4,-114,-31,1,"#863c2b"));
        for (int s : new int[]{-1,1}) {
            head.getChildren().addAll(
                    ball(11*s,-123,-30,3.8,5.8,2.6,rig.colors().get("iris")),
                    ball(11*s-1,-125,-32.3,1.25,1.5,0.8,"#fff9e2"),
                    rod(7*s,-130,-30,16*s,-132,-27,1.8,rig.colors().get("hair")),
                    ball(18*s,-117,-25,4,2.2,2,"#f68e65"));
        }
    }

    /**
     * Samples one animation at absolute local time.
     * @param action gait or gesture name
     * @param seconds elapsed seconds in this action
     */
    void pose(String action, double seconds) {
        boolean attack = action.equals("attack");
        boolean block = action.equals("block");
        boolean run = action.equals("run");
        boolean moving = run || action.equals("walk");
        double phase = seconds * (run ? 1.65 : moving ? 1.04 : .34) * 2 * PI;
        double swing = moving ? sin(phase) : 0;
        double u = min(1,seconds/1.2);
        double raise = attack ? ease(u,0,.37) : 0;
        double strike = attack ? ease(u,.38,.55) : 0;
        double recover = attack ? ease(u,.62,1) : 0;
        double brace = block ? ease(u,0,.19) - ease(u,.76,1) : 0;
        double wind = raise - strike;
        double follow = strike - recover;
        double stance = raise - recover + brace;
        double turn = -10*swing - 32*wind + 39*follow - (guard == null ? 8 : 24)*brace;
        body.setTranslateY(4*wind + 8*follow + 5*brace + (moving
                ? (run ? 7 : 3.5) * (swing*swing-.5) : 1.6*sin(phase)));
        body.getTransforms().setAll(new Rotate(turn,Rotate.Y_AXIS),
                pitch(run ? 13 : 3+13*follow-5*wind+6*brace,"hip"));
        head.getTransforms().setAll(new Rotate(-turn*.76,Rotate.Y_AXIS),
                pitch((run ? -9 : -3) + 1.8*cos(phase*2),"neck"));
        cloak.getTransforms().setAll(pitch((run ? 34 : 12)+7*sin(phase*2)+6*follow,"cloak"));
        for (int i = 0; i < 2; i++) {
            int side = 2*i - 1;
            double lift = moving ? (run ? 24 : 12) * max(0,side*cos(phase)) : 0;
            double stride = -side * (12*stance+swing*(run ? 27 : 17));
            Point3D hip = body.localToParent(mirror("hip",side));
            Point3D ankle = mirror("ankle",side).add(5*stance*side,-lift,stride);
            limbs[i].place(hip,ankle,new Point3D(.17*side,0,-1),24);
        }
        hands(swing,wind,follow,brace);
    }

    /**
     * Applies the rig's sagittal rotation around one centerline joint.
     * @param angle degrees
     * @param socket pivot identifier
     * @return pitch transform
     */
    private Rotate pitch(double angle, String socket) {
        Point3D p = rig.point(socket);
        return new Rotate(angle,0,p.getY(),p.getZ(),Rotate.X_AXIS);
    }

    /**
     * Reflects a joint to the desired side.
     * @param key joint identifier
     * @param side signed direction
     * @return local target position
     */
    private Point3D mirror(String key, int side) {
        var p = rig.point(key);
        return new Point3D(side*p.getX(),p.getY(),p.getZ());
    }

    /**
     * Solves a punch, slash or two-handed strike, and prioritizes shield, parry and arm guard.
     * @param swing walking arm swing
     * @param wind wind-up weight
     * @param follow follow-through weight
     * @param brace defensive pose weight
     */
    private void hands(double swing,double wind,double follow,double brace) {
        boolean armed = blade != null;
        double parry = guard == null ? brace : 0;
        Point3D right;
        Point3D left;
        if (heavy) {
            setGrip(weapon,rig.point("twoHanded").add(-7*wind+16*follow-8*brace,-23*wind-14*brace,
                            -10*follow-5*brace),
                    13-13*(wind+follow)-9*brace,47+6*swing-49*wind+46*follow-31*brace,
                    -22-26*wind+26*follow+82*brace);
            right = weapon.localToParent(blade.point("main"));
            left = weapon.localToParent(blade.point("off"));
        } else {
            if (armed) {
                setGrip(weapon,rig.point("main").add(20*follow+14*parry,-26*wind-13*follow-5*swing-24*parry,
                                -26*follow+10*wind-14*swing-18*parry),
                        20*wind-22*follow,39+9*swing-49*wind+55*follow-34*parry,
                        -22-26*wind+35*follow+87*parry);
                right = weapon.localToParent(blade.point("main"));
            } else {
                right = mirror("fist",-1).add(7*wind+14*follow+38*parry,
                        -24*wind-39*follow-47*parry-8*swing,13*wind-39*follow-28*parry-17*swing);
            }
            if (guard != null) {
                setGrip(shield,rig.point("off").add(-31*brace,-9*wind-10*swing-23*brace,
                                5*follow-12*wind+10*swing-16*brace),
                        -23+21*brace,-7-12*brace,-5+7*brace);
                left = shield.localToParent(guard.point("off"));
            } else {
                left = mirror("fist",1).add(-10*wind-36*brace,-25*wind-10*follow-38*brace+8*swing,
                        -18*wind-20*brace+17*swing);
            }
        }
        limbs[2].place(mirror("shoulder",-1),right,new Point3D(-1,1,.65),24);
        limbs[3].place(mirror("shoulder",1),left,new Point3D(1,1,.65),24);
    }

    /**
     * Smooth one interval of a wind-up, release or recovery.
     * @param u cycle fraction
     * @param start interval start
     * @param end interval end
     * @return eased progress, clamped to the unit interval
     */
    private static double ease(double u, double start, double end) {
        double f = max(0,min(1,(u-start)/(end-start)));
        return f*f*(3-2*f);
    }

    /**
     * Position a weapon at its handle before solving for the wrists.
     * @param node weapon assembly
     * @param grip hand location
     * @param yaw bearing in degrees
     * @param pitch forward angle in degrees
     * @param roll lateral tilt in degrees
     */
    private static void setGrip(Group node, Point3D grip, double yaw, double pitch, double roll) {
        node.setTranslateX(grip.getX());
        node.setTranslateY(grip.getY());
        node.setTranslateZ(grip.getZ());
        node.getTransforms().setAll(new Rotate(yaw,Rotate.Y_AXIS),
                new Rotate(pitch,Rotate.X_AXIS),new Rotate(roll,Rotate.Z_AXIS));
    }

    /** A cylindrical segment oriented between two points in its parent's coordinates. */
    private static final class Link extends Group {
        /** Rescale only the primitive, before applying the parent rotation. */
        private final Group tube;

        /**
         * Prepare a segment with the nominal bone length of 24 model units.
         * @param garment articulated piece
         */
        Link(Group garment) {
            tube = garment;
            getChildren().add(tube);
        }

        /**
         * Fit the segment between joints.
         * @param a start
         * @param b end
         */
        void span(Point3D a,Point3D b) {
            Point3D v = b.subtract(a);
            Point3D m = a.midpoint(b);
            tube.getTransforms().setAll(new javafx.scene.transform.Scale(1,v.magnitude()/24,1));
            setTranslateX(m.getX());
            setTranslateY(m.getY());
            setTranslateZ(m.getZ());
            Point3D axis = Rotate.Y_AXIS.crossProduct(v);
            getTransforms().setAll(new Rotate(Rotate.Y_AXIS.angle(v),
                    axis.magnitude() < 1e-8 ? Rotate.X_AXIS : axis));
        }
    }

    /** A two-segment limb posed from its root and a grip or planted foot. */
    private static final class Limb extends Group {
        /** Upper sleeve or trousers. */
        private final Link upper;
        /** Gauntlet or greave. */
        private final Link lower;
        /** Shoulder plate or hip joint. */
        private final Group root;
        /** Elbow or knee. */
        private final Group hinge;
        /** Glove or boot. */
        private final Group tip;

        /**
         * Select clothing and joint sizes.
         * @param arm true for an arm, false for a leg
         * @param clothing independent garments indexed by slot
         */
        Limb(boolean arm, Map<String,Asset> clothing) {
            var fabric = clothing.get(arm ? "arms" : "legs");
            upper = new Link(fabric.build(arm ? "sleeve" : "thigh"));
            lower = new Link(fabric.build(arm ? "bracer" : "shin"));
            root = arm ? clothing.get("shoulders").build("shoulder") : new Group();
            hinge = fabric.build(arm ? "elbow" : "knee");
            tip = arm ? clothing.get("hands").build("glove") : clothing.get("shoes").build("shoe");
            getChildren().addAll(upper,lower,root,hinge,tip);
        }

        /**
         * Solve the joint on the circle equidistant from both endpoints.
         * @param a root joint
         * @param b hand or foot
         * @param pole preferred bend direction
         * @param length nominal length of either bone
         */
        void place(Point3D a,Point3D b,Point3D pole,double length) {
            Point3D direction = b.subtract(a).normalize();
            Point3D normal = pole.subtract(direction.multiply(pole.dotProduct(direction))).normalize();
            double radius = sqrt(max(0,length*length-a.distance(b)*a.distance(b)/4));
            Point3D joint = a.midpoint(b).add(normal.multiply(radius));
            upper.span(a,joint);
            lower.span(joint,b);
            move(root,a);
            move(hinge,joint);
            move(tip,b);
        }

        /**
         * Position one joint.
         * @param node joint assembly
         * @param point local target
         */
        private static void move(Node node,Point3D point) {
            node.setTranslateX(point.getX());
            node.setTranslateY(point.getY());
            node.setTranslateZ(point.getZ());
        }
    }
}
