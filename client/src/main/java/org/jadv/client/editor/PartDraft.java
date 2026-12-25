package org.jadv.client.editor;

import de.jadventure.world.ItemSpawn;
import de.jadventure.world.GroundDraft;
import de.jadventure.world.WorldCatalog.Part;
import org.jadv.protocol.Obstacle;
import org.jadv.protocol.Point;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;

/** Local, discardable edit session. One brush stroke corresponds to one history step. */
final class PartDraft {
    /** Current immutable snapshot. */
    Part part;
    /** Earlier local states. */
    final Deque<Part> undo=new ArrayDeque<>();
    /** More recent states after undo. */
    final Deque<Part> redo=new ArrayDeque<>();
    /** Last cell of an unfinished stroke. */
    private Point previous;
    /** Whether the current stroke already has a history entry. */
    private boolean recorded;

    /** Opens the part without changing the enclosing world.
     * @param part original or blank part
     */
    PartDraft(Part part) { this.part=part; }

    /** Creates grass of a given size.
     * @param width number of columns
     * @param height number of rows
     * @return empty template
     */
    static Part blank(int width,int height) {
        size(width,height);
        return new Part(Collections.nCopies(height,"g".repeat(width)),List.of());
    }

    /** Checks sizes before allocating any cells.
     * @param width number of columns
     * @param height number of rows
     */
    private static void size(int width,int height) {
        if (width<1 || height<1 || width>64 || height>64)
            throw new IllegalArgumentException("Je Richtung sind 1 bis 64 Felder möglich.");
    }

    /** Horizontal extent.
     * @return columns
     */
    int width() { return part.rows().getFirst().length(); }

    /** Vertical extent.
     * @return rows
     */
    int height() { return part.rows().size(); }

    /** Replaces the snapshot only after the operation has succeeded.
     * @param next replacement
     */
    private void update(Part next) {
        if (next.equals(part)) return;
        if (!recorded) {
            undo.push(part);
            if (undo.size()>60) undo.removeLast();
            redo.clear();
        }
        part=next;
    }

    /** Restores one local step.
     * @param forward true for redo
     */
    void history(boolean forward) {
        endStroke();
        var source=forward?redo:undo;
        if (source.isEmpty()) return;
        (forward?undo:redo).push(part);
        part=source.pop();
    }

    /** Resizes from the bottom left, refusing to crop placements.
     * @param width new columns
     * @param height new rows
     */
    void resize(int width,int height) {
        endStroke();
        size(width,height);
        if (part.obstacles().stream().anyMatch(o -> o.x()>=width || o.y()>=height)
                || part.items().values().stream().anyMatch(s -> s.position().x()>=width || s.position().y()>=height))
            throw new IllegalArgumentException("Erst die überstehenden Einträge versetzen oder entfernen.");
        var rows=new ArrayList<String>();
        for (int y=0;y<height;y++) {
            String row=y<height()?part.rows().get(y):"";
            rows.add((row+"g".repeat(width)).substring(0,width));
        }
        update(new Part(rows,part.obstacles(),part.items()));
    }

    /** Fills all intermediate cells even when mouse motion events are coalesced.
     * @param to current cell centre
     * @param terrain active terrain character
     */
    void paint(Point to,char terrain) {
        var from=previous==null ? to : previous;
        int dx=(int)(to.x()-from.x()), dy=(int)(to.y()-from.y());
        int steps=Math.max(1,Math.max(Math.abs(dx),Math.abs(dy)));
        var scope=new GroundDraft.Scope(GroundDraft.Target.PART,width(),height(),"Datei");
        var rows=new ArrayList<>(part.rows());
        for (int i=0;i<=steps;i++) {
            int x=(int)(from.x()+i*dx/(double)steps);
            int y=(int)(from.y()+i*dy/(double)steps);
            GroundDraft.rectangle(scope,x,y,1,1,terrain);
            var row=new StringBuilder(rows.get(y));
            row.setCharAt(x,terrain);
            rows.set(y,row.toString());
        }
        var before=part;
        update(new Part(rows,part.obstacles(),part.items()));
        recorded |= part!=before;
        previous=to;
    }

    /** Ends a stroke before any unrelated edit. */
    void endStroke() { previous=null; recorded=false; }

    /** Adds, replaces or removes a solid circle.
     * @param index existing index, negative for insertion
     * @param obstacle new value or null for deletion
     */
    void obstacle(int index,Obstacle obstacle) {
        endStroke();
        var list=new ArrayList<>(part.obstacles());
        if (index<0) list.add(obstacle);
        else if (obstacle==null) list.remove(index);
        else list.set(index,obstacle);
        update(new Part(part.rows(),list,part.items()));
    }

    /** Adds, replaces or removes a collectible site.
     * @param id stable local name
     * @param site new value or null for deletion
     */
    void item(String id,ItemSpawn site) {
        endStroke();
        var items=new LinkedHashMap<>(part.items());
        if (site==null) items.remove(id);
        else items.put(id,site);
        update(new Part(part.rows(),part.obstacles(),items));
    }
}
