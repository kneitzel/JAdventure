package org.jadv.client.terrain;

import java.util.LinkedHashMap;
import java.util.Map;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.TriangleMesh;

/** Batches flat-coloured solids into one draw call using a small palette texture. */
final class Facets {
    /** Consecutive palette entries share UV coordinates across the entire mesh. */
    private final Map<Integer, Integer> inks = new LinkedHashMap<>();
    /** JavaFX mesh stores positions independently from palette indices. */
    private final TriangleMesh mesh = new TriangleMesh();

    /**
     * @param image immutable source
     * @param background author RGB
     * @param grey remembered appearance
     */
    private record Tile(javafx.scene.image.Image image,int background,boolean grey) {}
    /** Images share a padded texture atlas with the flat palette. */
    private final Map<Tile,java.util.List<Integer>> tiles=new LinkedHashMap<>();

    /**
     * @param first first vertex of the floor quad
     * @param image decoded texture
     * @param background base RGB
     */
    void texture(int first,javafx.scene.image.Image image,int background) {
        tiles.computeIfAbsent(new Tile(image,background,muted),key->new java.util.ArrayList<>()).add(first);
    }

    /** True for every face of a remembered cell, including props. */
    private boolean muted;

    /** @param memory whether to shade subsequently added triangles */
    void memory(boolean memory) { muted=memory; }

    /** Starts an empty, one-use geometry batch. */
    Facets() {}

    /**
     * Adds one vertex in world space with a positive height above ground.
     * @param x east coordinate
     * @param h height
     * @param z north coordinate
     * @return vertex index
     */
    int vertex(double x, double h, double z) {
        int index = mesh.getPoints().size()/3;
        mesh.getPoints().addAll((float)x, (float)-h, (float)z);
        return index;
    }

    /**
     * Adds a triangle with a single material colour.
     * @param rgb 24-bit colour
     * @param a first vertex index
     * @param b second vertex index
     * @param c third vertex index
     */
    void face(int rgb, int a, int b, int c) {
        int ink = inks.computeIfAbsent(muted?Landscape.grey(rgb):rgb, ignored -> inks.size());
        mesh.getFaces().addAll(a,ink,b,ink,c,ink);
    }

    /**
     * Draws a vertical polygonal frustum or cone.
     * @param rgb surface colour
     * @param x base centre X
     * @param h base altitude
     * @param z base centre Z
     * @param r base radius
     * @param height vertical extent
     * @param top cap radius, zero for a cone
     * @param n number of sides
     */
    void trunk(int rgb, double x, double h, double z, double r, double height, double top, int n) {
        int first = vertex(x,h+height,z);
        int step = top==0 ? 1 : 2;
        for (int i=0; i<n; i++) {
            double a=2*Math.PI*i/n+.19, u=Math.cos(a), v=Math.sin(a);
            vertex(x+r*u, h, z+r*v);
            if (top>0) vertex(x+top*u, h+height, z+top*v);
        }
        for (int i=0;i<n;i++) {
            int p=first+1+i*step, q=first+1+(i+1)%n*step;
            if (top==0) face(rgb,p,q,first);
            else {
                face(rgb,p,q,p+1);
                face(rgb,p+1,q,q+1);
                face(rgb,first,p+1,q+1);
            }
        }
    }

    /**
     * Builds a cut stone or broad tuft with an offset top and uneven silhouette.
     * @param rgb material colour
     * @param x centre X
     * @param h base altitude
     * @param z centre Z
     * @param rx radius in X
     * @param height vertical extent
     * @param rz radius in Z
     * @param sides number of facets around the base
     */
    void lump(int rgb,double x,double h,double z,double rx,double height,double rz,int sides) {
        double spin=x*7.9+z*2.7;
        int cap=vertex(x+rx*.2*Math.cos(spin),h+height,z+rz*.18*Math.sin(spin));
        for (int i=0; i<sides;i++) {
            double a=2*Math.PI*i/sides+spin, u=Math.cos(a)*rx, v=Math.sin(a)*rz;
            double offset=.68+.13*Math.cos(spin+i*5.1);
            vertex(x+u,h,z+v);
            vertex(x+u*offset,h+height*(.73+.13*Math.sin(i*12.7+spin)),z+v*offset);
        }
        for(int i=0;i<sides;i++) {
            int p=cap+1+2*i, q=cap+1+2*((i+1)%sides);
            face(rgb,p,q,p+1);
            face(rgb,p+1,q,q+1);
            face(rgb,cap,p+1,q+1);
        }
    }

    /**
     * Turns the collected positions, flat normals and texture palette into a scene node.
     * @return finished mesh
     */
    MeshView finish() {
        int side=34;
        int width=Math.max(inks.size()*4,tiles.isEmpty()?0:8*side);
        int height=4+((tiles.size()+7)/8)*side;
        var image=new WritableImage(width,height);
        inks.forEach((rgb,i)->{
            mesh.getTexCoords().addAll((i*4+2f)/width,2f/height);
            for (int x=4*i;x<4*i+4;x++) {
                for (int y=0;y<4;y++) image.getPixelWriter().setArgb(x,y,0xff000000|rgb);
            }
        });
        int slot=0;
        for (var entry:tiles.entrySet()) {
            var tile=entry.getKey();
            int i=slot++;
            int x=i%8*side,y=4+i/8*side;
            var source=tile.image.getPixelReader();
            for (int j=0;j<side;j++) for (int k=0;k<side;k++) {
                int u=(int)(Math.clamp(k-1,0,31)*tile.image.getWidth()/32);
                int v=(int)(Math.clamp(j-1,0,31)*tile.image.getHeight()/32);
                int argb=source.getArgb(u,v),alpha=argb>>>24;
                int rgb=0;
                for (int shift=0;shift<=16;shift+=8) {
                    int channel=((argb>>shift&255)*alpha+(tile.background>>shift&255)*(255-alpha))/255;
                    rgb|=channel<<shift;
                }
                image.getPixelWriter().setArgb(x+k,y+j,0xff000000|(tile.grey?Landscape.grey(rgb):rgb));
            }
            int ink=mesh.getTexCoords().size()/2;
            float left=(x+1f)/width,right=(x+33f)/width,top=(y+1f)/height,bottom=(y+33f)/height;
            mesh.getTexCoords().addAll(left,bottom,right,bottom,right,top,left,top);
            for (int first:entry.getValue())
                mesh.getFaces().addAll(first,ink,first+1,ink+1,first+2,ink+2,first,ink,first+2,ink+2,first+3,ink+3);
        }
        mesh.getFaceSmoothingGroups().setAll(new int[mesh.getFaces().size()/6]);
        var material=new PhongMaterial(Color.WHITE);
        material.setDiffuseMap(image);
        var view=new MeshView(mesh);
        view.setMaterial(material);
        view.setCullFace(CullFace.NONE);
        return view;
    }
}
