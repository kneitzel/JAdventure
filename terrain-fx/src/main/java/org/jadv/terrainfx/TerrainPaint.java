package org.jadv.terrainfx;

import de.jadventure.world.adapter.file.WorldCatalog.Part;
import java.util.EnumMap;
import java.util.Map;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;
import org.jadv.protocol.terrain.BuildKit;

/** Draws brush previews and the matching ground layer of a map. */
public final class TerrainPaint {
    /** Bundled tiles decoded once on the JavaFX application thread. */
    private static final Map<BuildKit.Ground, Image> TILES = new EnumMap<>(BuildKit.Ground.class);

    /** Drawing functions only. */
    private TerrainPaint() {}

    /** Fills a circle.
     * @param g drawing context
     * @param color CSS colour
     * @param x centre X
     * @param y centre Y
     * @param r radius
     */
    public static void disc(GraphicsContext g,String color,double x,double y,double r) {
        g.setFill(Color.web(color));
        g.fillOval(x-r,y-r,2*r,2*r);
    }

    /** Paints the ground before objects can extend across slot boundaries.
     * @param g drawing context
     * @param part authored ground
     * @param x left edge
     * @param y upper edge
     * @param size cell size
     */
    public static void ground(GraphicsContext g,Part part,double x,double y,double size) {
        int h=part.rows().size();
        for (int j=0;j<h;j++) {
            var row=part.rows().get(j);
            for (int i=0;i<row.length();i++) {
                double a=x+i*size, b=y+(h-j-1)*size;
                int seed=(i*17+j*31+i*j*7)%23;
                char type=row.charAt(i);
                var material = BuildKit.Ground.find(type);
                if (material != null && material.imageResource() != null) {
                    var image = TILES.computeIfAbsent(material, TerrainPaint::image);
                    g.drawImage(image, a, b, size + .4, size + .4);
                    continue;
                }
                String color=switch(type) {
                    case '~' -> seed%2==0?"#328ead":"#348fac";
                    case '=' -> "#ba7443";
                    case 'w' -> "#e2b875";
                    default -> seed%3==0?"#8bbe74":seed%3==1?"#8abb71":"#8cbd72";
                };
                g.setFill(Color.web(color));
                g.fillRect(a,b,size+.4,size+.4);
                if (size<6) continue;
                if (type=='=') {
                    for (int plank=0;plank<3;plank++) {
                        g.setFill(Color.web(plank==1?"#d79655":"#e6ac66"));
                        g.fillRect(a+plank*size/3,b,size/3-1,size-.6);
                    }
                } else if (type=='~') {
                    g.setStroke(Color.web("#88dae0"));
                    g.setLineWidth(1);
                    double u=a+size*(seed%4)*.12, v=b+size*(.32+seed%5*.1);
                    g.strokeLine(u,v,u+size*.33,v);
                    g.strokeLine(u+size*.16,v-3,u+size*.42,v-3);
                } else {
                    double u=a+size*(.2+seed%7*.09), v=b+size*(.22+seed%5*.12);
                    disc(g,type=='w'?"#c99c59":"#689f59",u,v,size*.051);
                    disc(g,type=='w'?"#fbe098":"#badb81",u+size*.12,v-size*.08,size*.049);
                    if (seed==6 && type=='g') disc(g,"#fff2b0",u+size*.16,v+2,size*.065);
                }
            }
        }
    }

    /**
     * @param material checked local palette entry
     * @return bundled tile for the preview
     */
    private static Image image(BuildKit.Ground material) {
        var url = BuildKit.class.getResource("/" + material.imageResource());
        if (url == null) throw new IllegalStateException("Fehlendes Bodenbild: " + material.id());
        return new Image(url.toExternalForm());
    }
}
