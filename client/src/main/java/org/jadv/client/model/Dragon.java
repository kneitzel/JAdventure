package org.jadv.client.model;

import javafx.scene.Group;
import javafx.geometry.Point3D;
import javafx.scene.transform.Rotate;

import static java.lang.Math.*;
import static org.jadv.client.model.Shapes.*;

/**
 * Articulated hatchling with forward along negative Z and the ground at Y = 0.
 * The first grounded clip after flight blends from the airborne stance into a landing.
 */
final class Dragon extends Group {
    /** Skeleton and locally configurable palette. */
    private final Asset rig;
    /** Blend factor from the final flight pose during touchdown. */
    private double touchdown;
    /** Last sampled animation for detecting a landing. */
    private String previous = "idle";
    /** Breathing and vertical travel are inherited by the entire skeleton. */
    private final Group body = new Group();
    /** Neck pivot with the face and the fire emitter attached. */
    private final Group head;
    /** Pitch of the skull around its base. */
    private final Rotate nod = new Rotate(0, Rotate.X_AXIS);
    /** Turn of the head during walking. */
    private final Rotate look = new Rotate(0, Rotate.Y_AXIS);
    /** Opening angle of the lower jaw. */
    private final Rotate gape = new Rotate(0, Rotate.X_AXIS);
    /** Eyes include their highlights so a blink closes them together. */
    private final Group[] eyes = new Group[2];
    /** Sweep of each shoulder toward the tail. */
    private final Rotate[] sweep = new Rotate[2];
    /** Flapping around the longitudinal axis. */
    private final Rotate[] stroke = new Rotate[2];
    /** Flex at the joint between leading edge and fingers. */
    private final Rotate[] wrist = new Rotate[2];
    /** Axial rotation of each tail joint. */
    private final Rotate[] sway = new Rotate[7];
    /** Vertical bend at each tail joint. */
    private final Rotate[] curl = new Rotate[7];
    /** Articulated forelegs followed by the hind pair. */
    private final Leg[] legs = new Leg[4];
    /** Small tongues of flame, in muzzle space. */
    private final Group[] flames = new Group[18];

    /**
     * Assembles a reusable skeleton from the selected dragon definition.
     * @param rig body, sockets and colors
     */
    Dragon(Asset rig) {
        this.rig = rig;
        head = socket("neck",1);
        getChildren().add(body);
        body.getChildren().addAll(rig.build("body"),head);
        for (int i = 0; i < 4; i++) {
            double z = -7 + i * 18;
            double y = -102 + i * i * 1.6;
            body.getChildren().add(cone(0, y, z, 0, y - 22 + i * 2, z + 12, 9 - i, rig.colors().get("gold")));
        }
        buildFace();
        buildTail();
        for (int i = 0; i < 2; i++) {
            int side = 2 * i - 1;
            buildWing(i, side);
            legs[i] = new Leg(side, false);
            legs[i + 2] = new Leg(side, true);
            body.getChildren().addAll(legs[i].hip, legs[i + 2].hip);
        }

    }

    /**
     * Places a group at a named, optionally reflected joint.
     * @param name socket key
     * @param side signed direction
     * @return the new attachment point
     */
    private Group socket(String name,int side) {
        Point3D p = rig.point(name);
        return group(side*p.getX(),p.getY(),p.getZ());
    }

    /** Models the domed skull, swept horns, cheek fins, eyes and hinged muzzle. */
    private void buildFace() {
        head.getTransforms().addAll(look, nod);
        head.getChildren().addAll(
                ball(0, -4, 0, 48, 40, 43, rig.colors().get("upper")),
                ball(0, -11, -7, 45, 35, 38, "#20beac"),
                ball(0, 10, -38, 31, 15, 23, "#64dfc1"),
                ball(0, 17, -37, 30, 8, 22, rig.colors().get("bone")),
                ball(0, 20, -37, 29, 6, 21, rig.colors().get("ink")),
                cone(0, -36, 7, 0, -58, 24, 11, rig.colors().get("gold")),
                mesh(rig.colors().get("gold"), new double[]{0,-36,-34, -8,-29,-39, 0,-20,-44, 8,-29,-39},
                        0,1,2, 0,2,3));
        Group jaw = socket("jaw",1);
        jaw.getChildren().addAll(
                ball(0, 6, -16, 28, 9, 22, rig.colors().get("bone")),
                ball(0, 2, -17, 26, 5, 20, "#922f49"),
                ball(0, 0, -23, 18, 4, 13, "#ff7666"));
        jaw.getTransforms().add(gape);
        head.getChildren().add(jaw);
        for (int i = 0; i < 2; i++) {
            int s = 2 * i - 1;
            Group eye = group(s * 26, -6, -32,
                    ball(0, 0, 0, 15, 18, 9, rig.colors().get("lower")),
                    ball(0, 1, -2, 14, 16, 9, rig.colors().get("bone")),
                    ball(-s, 1, -5, 12, 15, 8, "#ffac21"),
                    ball(-s * 2, 0, -7, 9, 13, 8, rig.colors().get("ink")),
                    ball(-s * 2 - 3, -6, -14, 3.9, 4.1, 2, "#ffffff"),
                    ball(-s * 2 + 3, 5, -14, 1.9, 1.9, 1.6, "#a2ebff"));
            eye.getTransforms().add(new Rotate(-s * 32, Rotate.Y_AXIS));
            eyes[i] = eye;
            head.getChildren().addAll(eye,
                    ball(s * 12, 5, -58, 4.2, 3.1, 2.5, rig.colors().get("lower")),
                    cone(s * 19, 20, -52, s * 18, 29, -51, 3.7, rig.colors().get("bone")),
                    ball(s * 27, -32, 5, 14, 12, 15, rig.colors().get("lower")),
                    rod(s * 27, -33, 6, s * 34, -47, 14, 10, "#e29c3e"),
                    cone(s * 34, -47, 14, s * 40, -66, 39, 10, rig.colors().get("bone")),
                    mesh("#f58b36", new double[]{s*35,-20,3, s*69,-31,30, s*54,-7,21,
                            s*66,0,27, s*37,11,6}, 0,1,2, 0,2,4, 2,3,4),
                    rod(s*36,-19,3, s*68,-31,30, 3, rig.colors().get("lower")),
                    cone(s*37,9,3, s*67,-1,28, 6, rig.colors().get("rim")),
                    ball(s*40, 9,-21, 5,4,5, rig.colors().get("rim")),
                    ball(s*43, 4,-13, 3,3,3, rig.colors().get("rim")),
                    ball(s*42, 12,-12, 2,2,2, rig.colors().get("gold")));
        }
        for (int i = 0; i < flames.length; i++) {
            boolean ember = i % 3 == 2;
            String shell = i % 2 == 0 ? "#ff6124" : "#ff9d12";
            flames[i] = ember ? group(0,0,0, ball(0,0,0, 3,4,7, "#ffdf63"))
                    : group(0,0,0, ball(0,0,0, 13,12,22, shell),
                            cone(0,0,0, 0,-9,-41, 12, shell),
                            ball(0,-5,-4, 11,9,18, "#ffdc31"),
                            cone(0,-6,-7, 0,-12,-30, 9, "#fff599"));
            head.getChildren().add(flames[i]);
        }
    }

    /**
     * Builds a bent leading edge and a fan of double-sided membrane panels.
     * Each trailing edge dips inward between two rigid fingers.
     * @param index wing index
     * @param s mirrored horizontal direction
     */
    private void buildWing(int index, int s) {
        Group fan = socket("wrist",s);
        Group wing = socket("wing",s);
        wing.getChildren().addAll(
                rod(0,0,0, 24*s,-26,14, 7, rig.colors().get("lower")),
                rod(24*s,-26,14, 62*s,-41,4, 5.5, rig.colors().get("upper")),
                ball(24*s,-26,14, 7,7,7, rig.colors().get("rim")),
                ball(62*s,-41,4, 8,8,8, rig.colors().get("lower")),
                cone(62*s,-41,4, 69*s,-56,-2, 5, rig.colors().get("bone")), fan);
        sweep[index] = new Rotate(0, Rotate.Y_AXIS);
        stroke[index] = new Rotate(0, Rotate.Z_AXIS);
        wrist[index] = new Rotate(0, Rotate.Z_AXIS);
        wing.getTransforms().addAll(sweep[index], stroke[index]);
        fan.getTransforms().add(wrist[index]);
        double[][] fingers = {{94,-24,8}, {81,22,44}, {47,46,74}, {3,61,83}, {-42,54,50}};
        for (int i = 0; i < fingers.length; i++) {
            double[] a = fingers[i];
            fan.getChildren().add(cone(0,0,0, s*a[0],a[1],a[2], i == 0 ? 6 : 4, rig.colors().get("lower")));
            if (i == 0) {
                continue;
            }
            double[] b = fingers[i-1];
            double x = s * (a[0]+b[0]) * .36;
            double y = (a[1]+b[1]) * .36 - 3;
            double z = (a[2]+b[2]) * .36;
            fan.getChildren().addAll(
                    mesh(rig.colors().get("membrane"), new double[]{0,0,0, s*b[0],b[1],b[2], x,y,z}, 0,1,2),
                    mesh(rig.colors().get("lining"), new double[]{0,0,0, x,y,z, s*a[0],a[1],a[2]}, 0,1,2));
        }
        body.getChildren().add(wing);
    }

    /** Chains short tapered segments so the tail sways with a phase delay. */
    private void buildTail() {
        Group parent = body;
        for (int i = 0; i < sway.length; i++) {
            double r = 19 - 2.3 * i;
            Group part = i == 0 ? socket("tail",1) : group(0,0,18);
            part.getChildren().addAll(
                    ball(0,0,0, r,r,r, rig.colors().get("upper")),
                    rod(0,0,0, 0,0,18, r-2, rig.colors().get("upper")),
                    cone(0,-r+2,0, 0,-r-12+i,10, r*.4, rig.colors().get("gold")));
            sway[i] = new Rotate(0, Rotate.Y_AXIS);
            curl[i] = new Rotate(0, Rotate.X_AXIS);
            part.getTransforms().addAll(sway[i], curl[i]);
            parent.getChildren().add(part);
            parent = part;
        }
        parent.getChildren().addAll(
                mesh(rig.colors().get("gold"), new double[]{0,0,10, -14,0,34, 0,-7,30, 14,0,34, 0,0,49,
                        0,6,30}, 0,1,2, 0,2,3, 1,4,2, 2,4,3, 0,5,1, 0,3,5, 1,5,4, 5,3,4),
                cone(0,0,16, 0,-11,32, 5, rig.colors().get("lower")));
    }

    /**
     * Samples the current action including the idle motion between breaths.
     * @param action server-provided clip name
     * @param seconds absolute time in the selected clip
     */
    void pose(String action, double seconds) {
        boolean flying = action.equals("fly");
        boolean run = action.equals("run");
        boolean moving = action.equals("walk") || run;
        if (!action.equals(previous)) {
            touchdown = previous.equals("fly") ? 1 : 0;
            previous = action;
        }
        double airborne = flying ? min(1,seconds/.4) : touchdown * max(0,1-seconds/.4);
        double beat = seconds * 2 * PI * (flying ? 1.35 : run ? 1.8 : .94);
        double cycle = min(3,seconds);
        double breath = action.equals("fire") ? min(1, max(0, min((cycle-.52)*4, (2.43-cycle)*4))) : 0;
        double lift = airborne*(65-10*cos(beat)) + (moving ? (run ? 7 : 3)*abs(sin(beat)) : 0);
        body.setTranslateY(-lift);
        nod.setAngle(action.equals("fire") ? -7 * sin(cycle * PI) * (1-breath) + 2*breath
                : (flying ? 4 : 0) + 3 * cos(beat * (flying ? 1 : 2)));
        look.setAngle(moving ? 6 * sin(beat) : 0);
        gape.setAngle(2 + 39 * breath);
        for (int i = 0; i < 2; i++) {
            int s = i * 2 - 1;
            eyes[i].setScaleY(.08 + .92 * min(1, abs(seconds % 3.7 - 2.75) * 12));
            sweep[i].setAngle(-s * (flying ? 5 : 54 - 22*breath));
            stroke[i].setAngle(s * (flying ? 7 + 34*sin(beat) : -4 + 3*sin(beat) - 9*breath));
            wrist[i].setAngle(s * (flying ? 18 * sin(beat - 1.2) : 18 + 4*cos(beat)));
        }
        for (int i = 0; i < legs.length; i++) {
            legs[i].step(run ? 23 : moving ? 16 : 0,beat + (i == 1 || i == 2 ? PI : 0),lift,airborne);
        }
        for (int i = 0; i < sway.length; i++) {
            sway[i].setAngle(6 + 8*sin(beat*.5 - i*.48));
            curl[i].setAngle((i == 0 ? -17 : 6) + 4*cos(beat - i*.6));
        }
        breathe(cycle, breath);
    }

    /**
     * Sends flame tongues and sparks down diverging paths, fading by scale.
     * @param cycle time in the current three-second breathing cycle
     * @param breath opening of the jaw from zero to one
     */
    private void breathe(double cycle, double breath) {
        var muzzle = rig.point("fire");
        for (int i = 0; i < flames.length; i++) {
            Group f = flames[i];
            double p = (cycle*1.65 + i / (double) flames.length) % 1;
            f.setVisible(breath > 0 && p < (cycle-.52)*1.65);
            if (!f.isVisible()) {
                continue;
            }
            double spread = (i % 3 == 2 ? 48 : 18) * p;
            double size = (.45 + 1.3*sin(PI*p)) * min(1, (1-p)*6) * breath;
            f.setTranslateX(muzzle.getX() + spread * sin(2.4*i + p*6));
            f.setTranslateY(muzzle.getY() + spread*cos(2.4*i + p*4) - 22*p*p);
            f.setTranslateZ(muzzle.getZ() - 195*p);
            f.setScaleX(size);
            f.setScaleY(size);
            f.setScaleZ(size);
        }
    }

    /** Two-link leg with a counter-rotated paw and a diagonal walking gait. */
    private final class Leg {
        /** Base of the leg in torso coordinates. */
        private final Group hip;
        /** Upper leg swing. */
        private final Rotate thigh = new Rotate(0, Rotate.X_AXIS);
        /** Bend relative to the upper leg. */
        private final Rotate knee = new Rotate(0, Rotate.X_AXIS);
        /** Keeps the sole level in stance. */
        private final Rotate ankle = new Rotate(0, Rotate.X_AXIS);
        /** Signed bend direction for the two pairs. */
        private final int bend;

        /**
         * Creates a leg with three claws.
         * @param side left or right multiplier
         * @param hind whether the limb is attached to the haunch
         */
        Leg(int side, boolean hind) {
            bend = hind ? -1 : 1;
            Group paw = group(0,28,0, ball(0,0,-5, 13,8,16, rig.colors().get("lower")));
            for (int i = -1; i <= 1; i++) {
                paw.getChildren().add(cone(i*6,2,-14, i*7,6,-25+abs(i)*3, 3.6, rig.colors().get("bone")));
            }
            Group shin = group(0,28,0, rod(0,0,0, 0,25,0, 8, rig.colors().get("upper")),
                    ball(0,1,0, 11,11,11, rig.colors().get("upper")), paw);
            hip = socket(hind ? "hind" : "front",side);
            hip.getChildren().addAll(
                    ball(0,9,0, hind ? 18 : 13, 25, hind ? 21 : 14, rig.colors().get("upper")), shin);
            hip.getTransforms().add(thigh);
            shin.getTransforms().add(knee);
            paw.getTransforms().add(ankle);
        }

        /**
         * Solves the two equal-length leg segments for a desired paw position.
         * @param stride length of the step
         * @param phase leg-local phase in radians
         * @param lift amount of body rise to compensate
         * @param airborne blend from ground contact to folded legs
         */
        void step(double stride, double phase, double lift, double airborne) {
            double z = airborne*36 + (1-airborne)*stride*cos(phase);
            double y = airborne*19 + (1-airborne)*(52 + min(lift,4) - stride*.81*max(0,sin(phase)));
            double angle = toDegrees(atan2(z, y));
            double half = bend * toDegrees(acos(min(1, hypot(y, z) / 56)));
            thigh.setAngle(angle + half);
            knee.setAngle(-2 * half);
            ankle.setAngle(half - angle + 52*airborne);
        }
    }
}
