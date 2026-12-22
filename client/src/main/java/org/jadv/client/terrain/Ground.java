package org.jadv.client.terrain;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Random;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.TriangleMesh;
import org.jadv.protocol.MapData;
import org.jadv.protocol.Obstacle;

import static java.lang.Math.*;

/** Paints the terrain, footpath, shallows and contact shadows onto a single ground plane. */
final class Ground {
    /** Enough surrounding scenery to pan to every corner at the widest zoom. */
    private static final int BORDER=22;
    /** Resolution of the meadow texture in samples per world unit. */
    private static final int SCALE=32;
    /** Image colour model matches the software texture raster. */
    private final BufferedImage pixels;
    /** Overlay painter, already transformed to world coordinates. */
    private final Graphics2D brush;
    /** Seeded surface detail independent of the animated scene. */
    private final Random rng=new Random(731);

    /**
     * Bakes the ground texture and the worn tracks under the plants.
     * @param map server geometry
     */
    Ground(MapData map) {
        int w=(int)ceil((map.width()+2*BORDER)*SCALE);
        int h=(int)ceil((map.height()+2*BORDER)*SCALE);
        pixels=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB_PRE);
        int[] data=((DataBufferInt)pixels.getRaster().getDataBuffer()).getData();
        for (int i=0;i<w;i++) {
            double x=(i+.5)/SCALE-BORDER;
            double path=track(x);
            double span=.98+.12*cos(x*2.3)+.08*sin(x*6.4);
            for (int j=0;j<h;j++) {
                double z=(j+.5)/SCALE-BORDER;
                double edge=min(min(x,z),min(map.width()-x,map.height()-z));
                int base=0x356751;
                if (edge>0) {
                    double grain=rng.nextDouble()-.5;
                    double wave=.45+.16*cos(x*.59+sin(z))+.17*sin(z*.94+x*.38)
                            +.1*sin(x*1.1-z*.62)+.05*cos(z*4.3+x*2.7)+grain*.08;
                    base=blend(0x71a958,0xb7d969,wave);
                    if (map.rows().isEmpty()) {
                        double rim=abs(path-z)-span-grain*.15;
                        int sand=blend(0xca9256,0xf5d591,.88+grain*.14-.35*abs(z-path));
                        base=blend(base,sand,.52-rim*3.1);
                    } else {
                        base=tile(map,x,z,base,grain);
                    }
                    base=blend(0x457e4d,base,.18+edge*.35);
                }
                data[j*w+i]=0xff000000|base;
            }
        }
        brush=pixels.createGraphics();
        brush.scale(SCALE,SCALE);
        brush.translate(BORDER,BORDER);
        brush.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        for (int i=0;i<3350;i++) {
            double x=rng.nextDouble(map.width()), z=rng.nextDouble(map.height());
            char cell=map.cell(x,z);
            if (cell=='~' || cell=='=') continue;
            boolean path=map.rows().isEmpty()?abs(z-track(x))<1.04:cell=='w';
            double r=rng.nextDouble(.03,.16);
            oval(path?0x99572d:0x375c2f,35,x,z,r,r*.44);
            oval(path?0xffefb8:0xffffb1,path?90:50,x,z+.04,r*.85,r*.26);
        }
        for (var o:map.obstacles()) if (o.kind().equals("pond")) pool(o);
    }

    /**
     * Shades connected terrain without drawing seams at part boundaries.
     * @param map assembled terrain
     * @param x horizontal sample
     * @param z depth sample
     * @param grass base shade
     * @param grain signed surface noise
     * @return packed colour
     */
    private static int tile(MapData map,double x,double z,int grass,double grain) {
        char cell=map.cell(x,z);
        if (cell=='g') return grass;
        if (cell=='=') {
            double plank=x*3-floor(x*3);
            double grainLine=sin(99*x+sin(5*z)+2*sin(z*1.6));
            int wood=blend(0x91512d,0xf2bc70,.58+.1*grainLine+.18*grain+.15*sin(floor(x*3)*72));
            return blend(0x583926,wood,min(plank,1-plank)*14);
        }
        int i=(int)x, j=(int)z;
        double rim=1;
        if (i>0 && map.cell(i-1,j)!=cell) rim=min(rim,x-i);
        if (j>0 && map.cell(i,j-1)!=cell) rim=min(rim,z-j);
        if (i+1<map.width() && map.cell(i+1,j)!=cell) rim=min(rim,i+1-x);
        if (j+1<map.height() && map.cell(i,j+1)!=cell) rim=min(rim,j+1-z);
        if (cell=='w') {
            int sand=blend(0xca9256,0xf5d591,.52+grain*.26+rim*.65);
            return blend(grass,sand,rim*6+grain*.36+.19*sin(6*x+4*z));
        }
        double ripples=sin(30*z+2*sin(4*x)+sin(11*x+z));
        int water=blend(0x097aa4,0x56cfbf,.35+.12*ripples+.18*cos(x*3-z)+.08*grain);
        return blend(0xd0f7ce,water,rim*2.7+.13*ripples);
    }

    /**
     * Returns the centreline of the trail.
     * @param x horizontal coordinate
     * @return world Z
     */
    static double track(double x) {
        return 14.74+1.24*cos((x-18)*.36)+.58*sin((x-17)*.72);
    }

    /**
     * Interpolates two packed RGB values.
     * @param a first colour
     * @param b second colour
     * @param t interpolation weight
     * @return blended RGB
     */
    private static int blend(int a,int b,double t) {
        t=clamp(t,0,1);
        int rgb=0;
        for (int shift=0;shift<24;shift+=8) {
            int from=(a>>shift)&255, to=(b>>shift)&255;
            rgb|=((int)(from+t*(to-from)))<<shift;
        }
        return rgb;
    }

    /**
     * Paints a basin with a light fringe, deep centre and fine water ripples.
     * @param pond the solid region
     */
    private void pool(Obstacle pond) {
        double x=pond.x(), z=pond.y(), r=pond.radius();
        for (int i=0;i<20;i++) {
            double edge=r+.16-i*.015;
            oval(0x86734e,36,x,z,edge,edge);
        }
        var paint=new java.awt.RadialGradientPaint((float)x,(float)z,(float)r,
                new float[]{0,.54f,.80f,.94f,1},
                new Color[]{new Color(0x117ca0),new Color(0x11a6b0),new Color(0x3fc5b2),
                        new Color(0x8be4c8),new Color(0xe4f6c2)});
        brush.setPaint(paint);
        brush.fill(new Ellipse2D.Double(x-r,z-r,2*r,2*r));
        for (int i=0;i<120;i++) {
            double a=rng.nextDouble(2*PI), d=r*sqrt(rng.nextDouble())*.94;
            double u=x+cos(a)*d, v=z+sin(a)*d;
            oval(0xe4ffff,rng.nextInt(50,150),u,v,rng.nextDouble(.04,.23),rng.nextDouble(.008,.025));
        }
    }

    /**
     * Adds a projected oval, used for both contact shadows and brush marks.
     * @param rgb fill colour
     * @param alpha opacity in bytes
     * @param x centre X
     * @param z centre Z
     * @param rx X radius
     * @param rz Z radius
     */
    void oval(int rgb,int alpha,double x,double z,double rx,double rz) {
        brush.setColor(new Color((alpha<<24)|rgb,true));
        brush.fill(new Ellipse2D.Double(x-rx,z-rz,2*rx,2*rz));
    }

    /**
     * Releases the painter and puts the finished map on a two-triangle plane.
     * @return the walkable surface and its surround
     */
    MeshView finish() {
        brush.dispose();
        float left=-BORDER, right=pixels.getWidth()/(float)SCALE-BORDER, far=pixels.getHeight()/(float)SCALE-BORDER;
        var mesh=new TriangleMesh();
        mesh.getPoints().addAll(left,0,left, right,0,left, right,0,far, left,0,far);
        mesh.getTexCoords().addAll(0,0, 1,0, 1,1, 0,1);
        mesh.getFaces().addAll(0,0,1,1,2,2,0,0,2,2,3,3);
        var skin=new PhongMaterial();
        skin.setDiffuseColor(javafx.scene.paint.Color.WHITE);
        skin.setDiffuseMap(SwingFXUtils.toFXImage(pixels,null));
        var plane=new MeshView(mesh);
        plane.setMaterial(skin);
        return plane;
    }
}
