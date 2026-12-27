package org.jadv.client.terrain;

import java.util.HashMap;
import java.util.Map;
import javafx.geometry.Point3D;
import javafx.scene.AmbientLight;
import javafx.scene.DirectionalLight;
import javafx.scene.Group;
import javafx.scene.paint.Color;
import javafx.scene.shape.MeshView;
import org.jadv.protocol.Patch;

/** Renders just the eight-metre mesh blocks intersecting the camera footprint. */
public final class Landscape extends Group {
    /** One small drawing batch. */
    private static final int BLOCK=8;
    /** Batch columns per personal window, independent of global map dimensions. */
    private static final int COLUMNS=Patch.SIDE/BLOCK;
    /** Base colours resolved only for observed cells. */
    private final Map<Character,Integer> custom=new HashMap<>();
    /** Textures with the author colour behind transparent pixels. */
    private final Map<Character,javafx.scene.image.Image> images=new HashMap<>();

    /**
     * @param type observed version
     * @param bytes optional checked PNG
     */
    public void material(org.jadv.protocol.Surface type,byte[] bytes) {
        custom.put(type.symbol(),Integer.parseInt(type.colour().substring(1),16));
        if (bytes.length>0) images.put(type.symbol(),new javafx.scene.image.Image(new java.io.ByteArrayInputStream(bytes)));
        else images.remove(type.symbol());
        if (patch!=null && patch.cells().indexOf(type.symbol())>=0) {
            batches.replaceAll((key,mesh)->{
                int left=patch.left()+key%COLUMNS*BLOCK,top=patch.top()+key/COLUMNS*BLOCK;
                for (int y=top;y<top+BLOCK;y++) {
                    int start=(y-patch.top())*Patch.SIDE+left-patch.left();
                    if (patch.cells().substring(start,start+BLOCK).indexOf(type.symbol())>=0) return build(left,top);
                }
                return mesh;
            });
            ground.getChildren().setAll(batches.values());
        }
    }

    /** @return how many observed symbols have a texture */
    public int textured() { return images.size(); }

    /**
     * @param cell terrain symbol
     * @return current RGB
     */
    public int baseColour(char cell) { return custom.getOrDefault(cell,colour(cell)); }

    /** Terrain independent of moving actors. */
    private final Group ground=new Group();
    /** Visible batches keyed by map row and column. */
    private final Map<Integer,MeshView> batches=new HashMap<>();
    /** Current local window. */
    private Patch patch;
    /** Last range of visible block coordinates. */
    private int x0=-1,x1=-1,y0=-1,y1=-1;

    /** Two fixed light sources cover the cropped region. */
    public Landscape() {
        var sun=new DirectionalLight(Color.web("#af9b80"));
        sun.setDirection(new Point3D(.58,1,-.38));
        getChildren().addAll(ground,new AmbientLight(Color.web("#828a91")),sun);
    }

    /** Release the visit's materials and geometry on close. */
    public void dispose() {
        accept(null);
        images.clear();
        custom.clear();
    }

    /** Replace the displayed terrain and invalidate obsolete geometry.
     * @param next replacement terrain, or null to clear a full snapshot */
    public void accept(Patch next) {
        if (java.util.Objects.equals(next,patch)) return;
        if (next==null || patch==null || patch.left()!=next.left() || patch.top()!=next.top()) batches.clear();
        else batches.keySet().removeIf(k -> changed(next,patch.left()+k%COLUMNS*BLOCK,patch.top()+k/COLUMNS*BLOCK));
        patch=next;
        ground.getChildren().setAll(batches.values());
        x0=-1;
    }

    /**
     * @param next replacement with identical origin
     * @param x first column in the batch
     * @param y first row in the batch
     * @return whether the batch needs a new mesh
     */
    private boolean changed(Patch next,int x,int y) {
        for (int j=0;j<BLOCK;j++) for (int i=0;i<BLOCK;i++) {
            int k=(y+j-next.top())*Patch.SIDE+x+i-next.left();
            if (patch.cells().charAt(k)!=next.cells().charAt(k) || patch.remembered(k)!=next.remembered(k)) return true;
        }
        return false;
    }

    /**
     * @param rgb original colour
     * @return muted terrain under a light grey veil
     */
    public static int grey(int rgb) {
        int r=rgb>>16,g=rgb>>8&255,b=rgb&255;
        int tone=(r+2*g+b)/4+120;
        return ((r+tone)/3<<16) | ((g+tone)/3<<8) | (b+tone)/3;
    }

    /**
     * @param cell observed terrain symbol
     * @return RGB colour shared by both game views
     */
    public static int colour(char cell) {
        return switch (cell) {
                case '~' -> 0x287a91;
                case '=' -> 0xbb8652;
                case 'w' -> 0xc3a36a;
                case 'p' -> 0x82934c;
                case 'h','t' -> 0xad7442;
                case 'f' -> 0x385d35;
                case 'c','#' -> 0x625e61;
                case 'r' -> 0x928775;
                case 'd' -> 0x994e34;
                case 'g' -> 0x709445;
                case 'm','s' -> 0x836043;
                default -> 0x10191b;
            };
    }

    /** @return most recent bounded projection */
    public Patch current() { return patch; }

    /** @return cell count in drawn blocks, including the outer partial blocks */
    public int drawn() { return batches.size()*BLOCK*BLOCK; }

    /**
     * @param left first potentially visible column
     * @param right last potentially visible column
     * @param south southern ground intersection
     * @param north northern ground intersection
     */
    public void show(double left,double right,double south,double north) {
        if (patch==null) return;
        int a=Math.max(0,(int)Math.floor(left)-patch.left())/BLOCK;
        int b=Math.min(Patch.SIDE-1,(int)Math.ceil(right)-patch.left())/BLOCK;
        int c=Math.max(0,(int)Math.floor(south)-3-patch.top())/BLOCK;
        int d=Math.min(Patch.SIDE-1,(int)Math.ceil(north)-patch.top())/BLOCK;
        if (a==x0 && b==x1 && c==y0 && d==y1) return;
        x0=a; x1=b; y0=c; y1=d;
        batches.keySet().removeIf(k -> k%COLUMNS<a || k%COLUMNS>b || k/COLUMNS<c || k/COLUMNS>d);
        for (int y=c;y<=d;y++) for (int x=a;x<=b;x++) {
            int key=y*COLUMNS+x;
            if (!batches.containsKey(key)) batches.put(key,build(patch.left()+x*BLOCK,patch.top()+y*BLOCK));
        }
        ground.getChildren().setAll(batches.values());
    }

    /**
     * @param left first column
     * @param top first row
     * @return one draw call for floor, trees and stonework
     */
    private MeshView build(int left,int top) {
        var mesh=new Facets();
        for (int y=top;y<top+BLOCK;y++) for (int x=left;x<left+BLOCK;x++) {
            char cell=patch.cells().charAt((y-patch.top())*Patch.SIDE+x-patch.left());
            int variation=Math.floorMod(x*1013+y*733+x*y*31,5);
            mesh.memory(patch.remembered((y-patch.top())*Patch.SIDE+x-patch.left()));
            int colour=baseColour(cell)+(cell=='?' || custom.containsKey(cell)?0:variation*0x020202);
            int first=mesh.vertex(x,0,y);
            mesh.vertex(x+1,0,y);
            mesh.vertex(x+1,0,y+1);
            mesh.vertex(x,0,y+1);
            var texture=images.get(cell);
            if (texture!=null) mesh.texture(first,texture,colour);
            else {
                mesh.face(colour,first,first+1,first+2);
                mesh.face(colour,first,first+2,first+3);
            }
            if (cell=='f') {
                mesh.trunk(0x653f29,x+.5,0,y+.5,.12,.95,.1,6);
                mesh.trunk(0x164c37,x+.5,.5,y+.5,.63,1.4,.08,7);
                mesh.trunk(0x317144,x+.5,1.15,y+.5,.49,1.2+variation*.08,0,7);
            } else if (cell=='s' || cell=='m') {
                mesh.trunk(0x825833,x+.5,0,y+.5,.43,cell=='s'?.45:1.2,.36,7);
            } else if (cell=='#') {
                mesh.trunk(0x726760,x+.5,0,y+.5,.65,1.1,.56,8);
                mesh.trunk(0xaa9b80,x+.5,1.1,y+.5,.62,.18,.59,8);
            } else if (cell=='=' || cell=='h' || cell=='t') {
                for (int i=0;i<4;i++) {
                    double u=x+i*.25;
                    int corner=mesh.vertex(u,.015,y);
                    mesh.vertex(u+.23,.015,y);
                    mesh.vertex(u+.23,.015,y+1);
                    mesh.vertex(u,.015,y+1);
                    int wood=0x8e552b+((i+variation)%3)*0x100c05;
                    mesh.face(wood,corner,corner+1,corner+2);
                    mesh.face(wood,corner,corner+2,corner+3);
                }
            }
        }
        return mesh.finish();
    }
}
