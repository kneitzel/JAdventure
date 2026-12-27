package org.jadv.client;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Label;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import org.jadv.client.terrain.Landscape;
import org.jadv.protocol.Patch;
import org.jadv.protocol.Point;

/** Docked personal map. Uses only the current authorised viewport and local position. */
final class Explorer extends VBox {
    /** Physical width in JavaFX logical pixels. */
    private static final int SIZE=240;
    /** One pixel per disclosed cell, scaled without smoothing. */
    private WritableImage image;
    /** Canvas for terrain and player marker. */
    private final Canvas map=new Canvas(SIZE,SIZE);
    /** Coordinates stay visible when the camera is far from the player. */
    private final Label coordinates=new Label();
    /** Shared camera and destination entry point. */
    private final Field field;
    /** Last rendered window. */
    private Patch painted;
    /** Position on the last rendered frame. */
    private Point position;

    /** @param field owning game view */
    Explorer(Field field) {
        super(9);
        this.field=field;
        field.projection=this::update;
        setId("explorer");
        map.setId("exploration");
        setPadding(new Insets(12));
        setAlignment(Pos.TOP_CENTER);
        var key=new Label("Hell   Sicht     Grau   Erinnerung\nDunkel   Unbekannt");
        key.setWrapText(true);
        var hint=new Label("Klick zum Gehen · Rechtsklick zum Zentrieren");
        hint.setWrapText(true);
        getChildren().addAll(coordinates,map,key,hint);
        map.setOnMouseClicked(event->{
            if (painted==null) return;
            if (event.getButton()==MouseButton.SECONDARY) field.follow();
            else if (event.getButton()==MouseButton.PRIMARY) {
                int col=(int)(event.getX()*Patch.SIDE/SIZE);
                int row=Patch.SIDE-1-(int)(event.getY()*Patch.SIDE/SIZE);
                if (col>=0 && col<Patch.SIDE && row>=0 && row<Patch.SIDE
                        && painted.left()+col<painted.width() && painted.top()+row<painted.height())
                    field.move(new Point(painted.left()+col+.5,painted.top()+row+.5));
            }
        });
    }

    /** Revoke the old map even if this tool is floating or not selected. */
    private void conceal() {
        image=null;
        painted=null;
        position=null;
        map.getGraphicsContext2D().clearRect(0,0,SIZE,SIZE);
        coordinates.setText("");
    }

    /** Refresh a previously unresolved material without waiting for another movement.
     * @param symbol newly available colour */
    void material(char symbol) {
        if (painted!=null && painted.cells().indexOf(symbol)>=0) {
            painted=null;
            update(position);
        }
    }

    /** Synchronise the chart with the shared camera projection.
     * @param point latest confirmed position or null on withdrawal */
    private void update(Point point) {
        var next=field.window();
        if (next==null || point==null) {
            if (painted!=null) conceal();
            return;
        }
        if (next==painted && point.equals(position)) return;
        if (painted!=next) {
            if (image==null) image=new WritableImage(Patch.SIDE,Patch.SIDE);
            for (int i=0;i<next.cells().length();i++) {
                int rgb=field.baseColour(next.cells().charAt(i));
                if (next.remembered(i)) rgb=Landscape.grey(rgb);
                image.getPixelWriter().setArgb(i%Patch.SIDE,Patch.SIDE-1-i/Patch.SIDE,0xff000000|rgb);
            }
            painted=next;
        }
        position=point;
        var g=map.getGraphicsContext2D();
        g.setImageSmoothing(false);
        g.drawImage(image,0,0,SIZE,SIZE);
        double x=(point.x()-painted.left())*SIZE/Patch.SIDE;
        double y=SIZE-(point.y()-painted.top())*SIZE/Patch.SIDE;
        var caption=String.format(java.util.Locale.GERMANY,"Du  %.1f / %.1f",point.x(),point.y());
        if (x>=0 && y>=0 && x<SIZE && y<SIZE) {
            g.setFill(Color.BLACK);
            g.fillOval(x-5,y-5,10,10);
            g.setFill(Color.web("#f5ff90"));
            g.fillOval(x-3,y-3,6,6);
        } else caption+=" · außerhalb";
        coordinates.setText(caption);
    }
}
