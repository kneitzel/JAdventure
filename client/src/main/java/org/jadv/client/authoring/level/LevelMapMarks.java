package org.jadv.client.authoring.level;

import de.jadventure.world.content.authoring.LevelDocuments.Area;
import de.jadventure.world.content.authoring.LevelDocuments.Correction;
import de.jadventure.world.content.authoring.LevelDocuments.Layer;
import de.jadventure.world.content.authoring.LevelDocuments.Marker;
import de.jadventure.world.content.authoring.LevelDocuments.Shape;
import de.jadventure.world.content.authoring.LevelDocuments.Start;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.workspace.tools.ToolPaint;
import org.jadv.protocol.terrain.Point;

/** Marks supplied by the checked level projection and uncommitted authoring gestures. */
final class LevelMapMarks {
    private static final Color BAD=new Color(0xff766d);
    private static final Color HOME=new Color(0xe4facd);
    private static final BasicStroke OUTLINE=new BasicStroke(1.4f);
    private static final BasicStroke PREVIEW=new BasicStroke(2.2f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND,
            2f,new float[]{7f,4f},0f);

    /** @param graphics clipped canvas @param view current viewport @param areas complete projected regions
     * @param visible visible layers @param selected current editable area @param staged prospective checked area */
    void areas(Graphics2D graphics,LevelViewport view,List<Area> areas,Set<Layer> visible,String selected,Area staged) {
        for (var area:areas) {
            if (!visible.contains(area.layer()) || staged!=null && staged.key().equals(area.key())) continue;
            boolean focused=area.key().equals(selected);
            boolean invalid=area.problem()!=null && !area.problem().isBlank();
            shape(graphics,view,area.shape(),area.points(),invalid?BAD:ink(area.layer()),focused,false);
            if (focused && view.units()>.55) homes(graphics,view,area.homes());
        }
        if (staged!=null && visible.contains(staged.layer())) {
            boolean invalid=staged.problem()!=null && !staged.problem().isBlank();
            var colour=invalid?BAD:ToolPaint.GOLD;
            shape(graphics,view,staged.shape(),staged.points(),colour,true,true);
            homes(graphics,view,staged.homes());
            if (invalid && !staged.points().isEmpty()) {
                var centre=view.screen(staged.points().getFirst());
                graphics.setColor(BAD);
                graphics.drawLine(centre.x-6,centre.y-6,centre.x+6,centre.y+6);
                graphics.drawLine(centre.x+6,centre.y-6,centre.x-6,centre.y+6);
            }
        }
    }

    /** @param graphics clipped canvas @param view visible projection @param type tool shape @param points current gesture */
    void outline(Graphics2D graphics,LevelViewport view,Shape type,List<Point> points) {
        shape(graphics,view,type,points,ToolPaint.GOLD,true,true);
        for (var point:points) {
            var corner=view.screen(point);
            graphics.fillOval(corner.x-3,corner.y-3,7,7);
        }
    }

    /** @param graphics clipped canvas @param view coordinate transform @param markers authored markers
     * @param layers active layers @param pending marker being moved @param target staged new position */
    void markers(Graphics2D graphics,LevelViewport view,List<Marker> markers,Set<Layer> layers,Marker pending,Point target) {
        var bounds=view.visible();
        for (var marker:markers) {
            if (marker.layer()==Layer.STARTS || !layers.contains(marker.layer()) || !inside(bounds,marker.point())) continue;
            mark(graphics,view,marker.point(),marker.label(),ink(marker.layer()),marker.layer());
        }
        if (pending!=null && target!=null && layers.contains(pending.layer())) {
            var from=view.screen(pending.point());
            var to=view.screen(target);
            graphics.setColor(ToolPaint.GOLD);
            graphics.setStroke(PREVIEW);
            graphics.drawLine(from.x,from.y,to.x,to.y);
            mark(graphics,view,target,pending.label(),ToolPaint.GOLD,pending.layer());
        }
    }

    /** @param graphics clipped canvas @param view current viewport @param level selected level @param starts project start points */
    void starts(Graphics2D graphics,LevelViewport view,UUID level,List<Start> starts) {
        var visible=view.visible();
        var groups=new LinkedHashMap<Point,List<Start>>();
        for (var start:starts) if (start.level().equals(level) && inside(visible,start.point()))
            groups.computeIfAbsent(start.point(),point->new java.util.ArrayList<>()).add(start);
        groups.forEach((point,group)->mark(graphics,view,point,
                group.size()==1?group.getFirst().vocation():group.size()+" Starts",ink(Layer.STARTS),Layer.STARTS));
    }

    /** @param graphics clipped canvas @param view coordinate transform @param buckets checked corrections
     * @param selectedHour the selected reporting hour */
    void heat(Graphics2D graphics,LevelViewport view,List<Correction> buckets,long selectedHour) {
        var bounds=view.visible();
        for (var bucket:buckets) {
            if (bucket.hour()!=selectedHour || bucket.x()<bounds.left() || bucket.x()>=bounds.right()
                    || bucket.y()<bounds.bottom() || bucket.y()>=bounds.top()) continue;
            var point=view.screen(new Point(bucket.x()+.5,bucket.y()+.5));
            int radius=(int)Math.clamp(Math.log1p(bucket.count())*5+5,7,24);
            int opacity=(int)Math.clamp(Math.log1p(bucket.count())*17+75,80,200);
            graphics.setColor(new Color(249,114,64,opacity));
            graphics.fillOval(point.x-radius,point.y-radius,radius*2,radius*2);
            ToolPaint.label(graphics,bucket.count()+" / "+bucket.actors(),point.x+radius+2,point.y+4,11,ToolPaint.CREAM);
        }
    }

    /** @param graphics clipped canvas @param view current viewport @param from first stroke cell @param to same or next cell */
    void cell(Graphics2D graphics,LevelViewport view,Point from,Point to) {
        var cell=view.rectangle(from.x(),from.y(),to.x()+1,to.y()+1);
        graphics.setColor(ToolPaint.GOLD);
        graphics.setStroke(OUTLINE);
        graphics.draw(cell);
    }

    private void mark(Graphics2D g,LevelViewport view,Point world,String name,Color colour,Layer layer) {
        var position=view.screen(world);
        g.setColor(colour);
        g.setStroke(OUTLINE);
        if (layer==Layer.STARTS || layer==Layer.REVIVAL) {
            var diamond=new java.awt.Polygon(new int[]{position.x,position.x+6,position.x,position.x-6},
                    new int[]{position.y-6,position.y,position.y+6,position.y},4);
            g.fillPolygon(diamond);
        } else if (layer==Layer.PASSAGES || layer==Layer.TRIGGERS || layer==Layer.COLLISION) {
            g.drawRect(position.x-5,position.y-5,10,10);
        } else g.fillOval(position.x-4,position.y-4,8,8);
        if (view.units()>=2.3 || layer==Layer.STARTS || layer==Layer.REVIVAL) {
            g.setColor(new Color(11,24,32,214));
            g.fillRoundRect(position.x+8,position.y-12,Math.min(190,name.length()*7+7),15,4,4);
            ToolPaint.label(g,name,position.x+11,position.y,11,colour);
        }
    }

    private void shape(Graphics2D g,LevelViewport view,Shape type,List<Point> points,Color colour,
                       boolean selected,boolean draft) {
        if (points.size()<2) return;
        java.awt.Shape outline=switch (type) {
            case CIRCLE -> {
                var centre=view.screen(points.getFirst());
                var edge=points.get(1);
                double radius=Math.hypot(edge.x()-points.getFirst().x(),edge.y()-points.getFirst().y())*view.units();
                yield new Ellipse2D.Double(centre.x-radius,centre.y-radius,2*radius,2*radius);
            }
            case RECTANGLE -> {
                var a=points.getFirst();
                var b=points.get(1);
                yield view.rectangle(Math.min(a.x(),b.x()),Math.min(a.y(),b.y()),Math.max(a.x(),b.x()),Math.max(a.y(),b.y()));
            }
            case POLYGON -> {
                var polygon=new Path2D.Double();
                var first=view.screen(points.getFirst());
                polygon.moveTo(first.x,first.y);
                for (int i=1;i<points.size();i++) {
                    var next=view.screen(points.get(i));
                    polygon.lineTo(next.x,next.y);
                }
                if (points.size()>2) polygon.closePath();
                yield polygon;
            }
        };
        if (selected || !draft) {
            g.setColor(new Color(colour.getRed(),colour.getGreen(),colour.getBlue(),selected?37:16));
            g.fill(outline);
        }
        g.setStroke(draft?PREVIEW:OUTLINE);
        g.setColor(colour);
        g.draw(outline);
    }

    private void homes(Graphics2D g,LevelViewport view,List<Point> homes) {
        g.setColor(HOME);
        for (var home:homes) {
            var point=view.screen(home);
            g.fillOval(point.x-3,point.y-3,7,7);
        }
    }

    /** @param bounds visible cell bounds @param point authored position @return whether the point is visible */
    static boolean inside(LevelViewport.Bounds bounds,Point point) {
        return point.x()>=bounds.left() && point.x()<bounds.right() && point.y()>=bounds.bottom() && point.y()<bounds.top();
    }

    private static Color ink(Layer layer) {
        return switch (layer) {
            case STARTS -> new Color(0xffd17a);
            case REVIVAL,MERCHANTS -> new Color(0xc9f08b);
            case PROTECTION,NAVIGATION,PASSAGES -> new Color(0x64ded1);
            case TRIGGERS,AGGRESSION,PURSUIT -> new Color(0xff9473);
            case QUESTS -> new Color(0xfcaddd);
            case BUILDINGS,COLLISION -> new Color(0xe5a099);
            case DECORATION -> new Color(0xb7e6a1);
            default -> new Color(0xa3d8f6);
        };
    }
}
