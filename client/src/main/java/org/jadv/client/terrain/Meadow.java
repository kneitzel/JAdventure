package org.jadv.client.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import javafx.geometry.Point3D;
import javafx.scene.AmbientLight;
import javafx.scene.DirectionalLight;
import javafx.scene.Group;
import javafx.scene.paint.Color;
import javafx.scene.shape.MeshView;
import org.jadv.protocol.MapData;
import org.jadv.protocol.Obstacle;

import static java.lang.Math.*;

/** The meadow is rooted at the origin. Positive map Y points towards positive JavaFX Z. */
public final class Meadow extends Group {
    /** Each shimmer is one small independent surface over the water. */
    private final List<MeshView> shimmers=new ArrayList<>();

    /**
     * Generates a repeatable scene from one immutable snapshot of the server layout.
     * @param map obstacle geometry and boundaries
     */
    public Meadow(MapData map) {
        var builder=new Builder(map);
        builder.populate(map,shimmers);
        var sun=new DirectionalLight(Color.web("#9c907b"));
        sun.setDirection(new Point3D(.58,1,-.38));
        var sky=new DirectionalLight(Color.web("#405879"));
        sky.setDirection(new Point3D(-.6,.18,.72));
        getChildren().addAll(builder.ground.finish(),builder.solids.finish(),
                new AmbientLight(Color.web("#797e86")),sun,sky);
        getChildren().addAll(shimmers);
    }

    /**
     * Animates light reflecting on the pond.
     * @param seconds absolute time in seconds
     */
    public void animate(double seconds) {
        for (int i=0;i<shimmers.size();i++) {
            double phase=seconds*(1.9+i*.12)+i*3.51;
            double size=.18+.82*pow(.5+.5*sin(phase),3);
            var view=shimmers.get(i);
            view.setScaleX(size);
            view.setScaleZ(size);
            view.setTranslateX(.09*cos(phase));
        }
    }

    /** Temporary construction state that can be discarded after the mesh is uploaded. */
    private static final class Builder {
        /** The grass, dirt and shadow material. */
        private final Ground ground;
        /** All solid detail in the clearing and the surrounding forest. */
        private final Facets solids=new Facets();
        /** Constant seed to give all clients the same ground cover. */
        private final Random rng=new Random(70352);

        /**
         * Paints the terrain underneath the geometry.
         * @param map server layout
         */
        Builder(MapData map) {
            ground=new Ground(map);
        }

        /**
         * Lays out the forest, the blocking objects and scattered wildflowers.
         * @param map server layout
         * @param glints destination for animated highlights
         */
        void populate(MapData map,List<MeshView> glints) {
            forest(map.width(),map.height());
            for (Obstacle o : map.obstacles()) {
                double x=o.x(), z=o.y(), r=o.radius();
                switch (o.kind()) {
                    case "pond" -> shore(x,z,r,glints);
                    case "stump" -> stump(x,z,r);
                    case "marker" -> marker(x,z,r);
                    case "pine" -> pine(x,z,r);
                    default -> outcrop(x,z,r);
                }
            }
            for (int i=0;i<385;i++) {
                double x=rng.nextDouble(map.width()), z=rng.nextDouble(map.height());
                if (map.rows().isEmpty()?abs(z-Ground.track(x))<1.2:map.cell(x,z)!='g') continue;
                if (map.obstacles().stream().anyMatch(o->hypot(x-o.x(),z-o.y())<o.radius()+.46))
                    continue;
                var colour=switch(i%4) {
                    case 0 -> 0xffc333;
                    case 1 -> 0xfff9d0;
                    case 2 -> 0xff8279;
                    default -> 0x9c87f9;
                };
                int cluster=i%5==1?5:1;
                for (int j=0;j<cluster;j++) {
                    double cx=x+.37*sin(j*6.92), cz=z+.35*cos(j*2.15);
                    grass(cx,cz,rng.nextDouble(.10,.29));
                    if (cluster>1 && j%2==0) flower(cx,cz,colour);
                }
            }
        }

        /**
         * Plants concentric rows of dark trees beyond the limits of the clearing.
         * @param width playable east-west extent
         * @param depth playable north-south extent
         */
        private void forest(double width,double depth) {
            for (double z=-17;z<depth+17;z+=2.35) {
                for (double x=-17;x<width+17;x+=2.35) {
                    double px=x+rng.nextDouble(-.61,.61), pz=z+rng.nextDouble(-.61,.61);
                    if (px>-1.6 && px<width+1.6 && pz>-4.6 && pz<depth+1.6) continue;
                    pine(px,pz,rng.nextDouble(1.05,1.87));
                }
            }
            for (int side=0;side<4;side++) {
                for (double t=0;t<(side<2?width:depth);t+=rng.nextDouble(.47,.95)) {
                    double gap=rng.nextDouble(.35,.68);
                    double x=side<2?t:side==2?-gap:width+gap;
                    double z=side>=2?t:side==0?-gap:depth+gap;
                    double r=rng.nextDouble(.42,.81);
                    shadow(x,z,r);
                    solids.lump(rng.nextBoolean()?0x3f8963:0x4f9855,x,0,z,r,.95*r,r,6);
                    if (r>.67) {
                        solids.lump(0x7fbb55,x+.12,.49*r,z,r*.55,.76*r,r*.54,7);
                        solids.lump(0x5ca857,x-.26,.27*r,z-.12,r*.56,.65*r,r*.5,7);
                    }
                }
            }
        }

        /**
         * Paints an offset pool of contact shade.
         * @param x centre X
         * @param z centre Z
         * @param r extent
         */
        private void shadow(double x,double z,double r) {
            ground.oval(0x123d35,52,x+.22*r,z-.16*r,1.12*r,.97*r);
            ground.oval(0x173b2a,65,x+.11*r,z-.09*r,.86*r,.77*r);
        }

        /**
         * Forms a tall spruce from three tapered needle canopies.
         * @param x centre X
         * @param z centre Z
         * @param r footprint radius
         */
        private void pine(double x,double z,double r) {
            shadow(x,z,r);
            ground.oval(0x123734,52,x+.79*r,z-.52*r,r*1.1,r*.78);
            boolean blue=rng.nextBoolean();
            double h=r*rng.nextDouble(2.99,3.7);
            solids.trunk(0x864e32,x,0,z,.17*r,h*.55,.11*r,6);
            solids.trunk(blue?0x1e6753:0x2e7441,x,h*.13,z,r,h*.41,0,9);
            solids.trunk(blue?0x248869:0x409552,x,h*.32,z,.86*r,h*.42,0,9);
            solids.trunk(blue?0x3caa75:0x78b943,x,h*.53,z,.68*r,h*.47,0,8);
        }

        /**
         * Adds a low piece of weathered granite, moss and scree.
         * @param x centre X
         * @param z centre Z
         * @param r blocking radius
         */
        private void outcrop(double x,double z,double r) {
            shadow(x,z,r);
            solids.lump(0x85969a,x-.12*r,0,z+.07*r,r*.87,1.14*r,.85*r,7);
            solids.lump(0xb7bbb0,x+.53*r,0,z-.21*r,.51*r,.58*r,.61*r,6);
            solids.lump(0x677a80,x-.53*r,0,z-.51*r,.36*r,.37*r,.38*r,6);
            for (int i=0;i<12;i++) {
                double a=i*2.4, u=x+.93*r*cos(a), v=z+.93*r*sin(a), d=rng.nextDouble(.07,.22)*r;
                if (i%2==0) solids.lump(0x9ba6a2,u,0,v,d,.82*d,d,5);
                else grass(u,v,.34*r);
            }
            mushrooms(x+.32*r,z-.91*r);
        }

        /**
         * Models split bark, growth rings, root flares and a mushroom family.
         * @param x centre X
         * @param z centre Z
         * @param r root radius
         */
        private void stump(double x,double z,double r) {
            shadow(x,z,r);
            solids.trunk(0x744333,x,0,z,.89*r,.85,.66*r,10);
            for(int i=0;i<7;i++) {
                double u=x+.67*r*cos(i*.9), v=z+.67*r*sin(i*.9);
                solids.lump(0x965837,u,0,v,r*.32,.55,r*.32,5);
            }
            for (int i=0;i<5;i++) {
                double cap=(.60-.114*i)*r;
                solids.trunk(i%2==0?0xf9c773:0xd09352,x,.85+.011*i,z,cap,.012,cap,12);
            }
            mushrooms(x-.43,z-.48);
        }

        /**
         * Adds two sculpted fly agarics.
         * @param x centre X
         * @param z centre Z
         */
        private void mushrooms(double x,double z) {
            for (int i=0;i<2;i++) {
                double h=.19+.12*i, cx=x+i*.27;
                solids.trunk(0xffecc8,cx,0,z,.055,h,.04,5);
                solids.trunk(0xe65328,cx,h*.72,z,h*.60,h*.43,h*.19,7);
                solids.trunk(0xffecd4,cx,h*1.15,z,.039,.017,.024,5);
            }
        }

        /**
         * Builds a trail marker with a turquoise inlaid diamond facing the player.
         * @param x centre X
         * @param z centre Z
         * @param r footing radius
         */
        private void marker(double x,double z,double r) {
            shadow(x,z,r);
            solids.trunk(0x675e55,x,0,z,r,.23,r*.92,8);
            solids.trunk(0x938e7b,x,.23,z,r*.82,1.1,r*.63,8);
            solids.trunk(0xe6a953,x,1.22,z,r*.79,.09,r*.79,8);
            solids.trunk(0x696b65,x,1.31,z,r*.84,.24,r*.32,8);
            solids.lump(0x78edcb,x,1.55,z,.15,.25,.15,6);
            int a=solids.vertex(x,.48,z-r*.79);
            int b=solids.vertex(x+.19,.82,z-r*.81);
            int c=solids.vertex(x,1.15,z-r*.78);
            int d=solids.vertex(x-.19,.82,z-r*.81);
            solids.face(0x79fbd1,a,b,c);
            solids.face(0x2cb6b2,a,c,d);
        }

        /**
         * Adds reeds, water lilies, shore stones and gleams.
         * @param x pond X
         * @param z pond Z
         * @param r pond radius
         * @param glints animated highlights
         */
        private void shore(double x,double z,double r,List<MeshView> glints) {
            for(int i=0;i<64;i++) {
                double a=2*PI*i/64, u=x+r*cos(a), v=z+r*sin(a);
                if (sin(3*a+.7)>.49) {
                    double d=rng.nextDouble(.12,.34);
                    solids.lump(i%2==0?0xbcc0ac:0x829c8c,u,0,v,d,d*.7,d*.84,6);
                } else if (cos(4*a)>.23) {
                    for(int j=0;j<3;j++) {
                        double cx=u+rng.nextDouble(-.19,.19), cz=v+rng.nextDouble(-.14,.14);
                        double h=rng.nextDouble(.34,.61);
                        grass(cx,cz,h);
                        if (j==1) {
                            solids.trunk(0x8ca034,cx,0,cz,.023,h,.018,4);
                            solids.trunk(0x984d27,cx,h,cz,.047,.18,.04,5);
                        }
                    }
                }
            }
            for(int i=0;i<11;i++) {
                double a=i*.19+(i>4?1.83:0);
                double d=r*rng.nextDouble(.59,.83);
                double u=x+d*cos(a),v=z+d*sin(a);
                solids.trunk(0x3e9f64,u,.018+i*.002,v,.24,.014,.236,9);
                if (i%3==0) flower(u,v,0xff93ad);
            }
            for(int i=0;i<12;i++) {
                double a=i*2.4,d=r*sqrt(i+.61)/4;
                double u=x+d*cos(a),v=z+d*sin(a);
                var light=new Facets();
                for(int j=0;j<2;j++) {
                    double w=j==0?.23:.023, l=j==0?.021:.116;
                    int p=light.vertex(u-w,.04,v), q=light.vertex(u,.04,v-l);
                    int s=light.vertex(u+w,.04,v), t=light.vertex(u,.04,v+l);
                    light.face(0xe6fffb,p,q,s);
                    light.face(0xe6fffb,p,s,t);
                }
                glints.add(light.finish());
            }
        }

        /**
         * Adds a clump of tapered grass blades.
         * @param x centre X
         * @param z centre Z
         * @param h tuft height
         */
        private void grass(double x,double z,double h) {
            ground.oval(0x204724,54,x,z,h*.7,h*.52);
            for (int i=-1;i<=1;i++) {
                double u=x+i*h*.26;
                int a=solids.vertex(u-h*.19,0,z);
                int b=solids.vertex(u+h*.19,0,z+.04);
                int c=solids.vertex(u+i*h*.32,h*(1-abs(i)*.27),z+.11);
                solids.face(i==0?0x649336:0x80b73b,a,b,c);
            }
        }

        /**
         * Plants one five-petal blossom.
         * @param x centre X
         * @param z centre Z
         * @param rgb petal colour
         */
        private void flower(double x,double z,int rgb) {
            solids.trunk(0x40823d,x,0,z,.019,.19,.012,4);
            for(int i=0;i<5;i++) {
                double a=i*2*PI/5;
                int u=solids.vertex(x,.17,z);
                int v=solids.vertex(x+.109*cos(a-.48),.236,z+.109*sin(a-.48));
                int w=solids.vertex(x+.109*cos(a+.48),.236,z+.109*sin(a+.48));
                solids.face(rgb,u,v,w);
            }
            solids.trunk(0xffcf44,x,.165,z,.045,.066,.037,5);
        }
    }
}
