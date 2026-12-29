package org.jadv.editor.model;

import de.jadventure.world.inventory.ItemSpawn;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;

/** A selected operation on a template. Persistence identifiers never select behavior. */
public sealed interface Brush {
    /** @param draft current template
     * @param point selected cell */
    void apply(PartDraft draft,Point point);

    /** @return whether dragging repeats this action */
    default boolean continuous() { return false; }

    /** Plain selection leaves the template untouched. */
    enum Selection implements Brush {
        /** No placement tool. */ ONLY;
        @Override public void apply(PartDraft draft,Point point) {}
    }

    /** @param symbol persistent terrain code */
    record Ground(char symbol) implements Brush {
        @Override public boolean continuous() { return true; }
        @Override public void apply(PartDraft draft,Point point) { draft.paint(point,symbol); }
    }

    /** @param type catalog identifier */
    record Item(String type) implements Brush {
        @Override public void apply(PartDraft draft,Point point) {
            draft.item(WorldDraft.free(draft.part().items(),"fund-"),new ItemSpawn(type,point,null));
        }
    }

    /** @param kind collision model */
    record Scenery(String kind) implements Brush {
        @Override public void apply(PartDraft draft,Point point) {
            draft.obstacle(-1,new Obstacle(kind,point.x(),point.y(),.45));
        }
    }
}
