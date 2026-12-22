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
        int ink = inks.computeIfAbsent(rgb, ignored -> inks.size());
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
        int width=inks.size()*4;
        var image=new WritableImage(width,4);
        inks.forEach((rgb,i)->{
            mesh.getTexCoords().addAll((i*4+2f)/width,.5f);
            for (int x=4*i;x<4*i+4;x++) {
                for (int y=0;y<4;y++) image.getPixelWriter().setArgb(x,y,0xff000000|rgb);
            }
        });
        mesh.getFaceSmoothingGroups().setAll(new int[mesh.getFaces().size()/6]);
        var material=new PhongMaterial(Color.WHITE);
        material.setDiffuseMap(image);
        var view=new MeshView(mesh);
        view.setMaterial(material);
        view.setCullFace(CullFace.NONE);
        return view;
    }
}
