package de.jadventure.world.movement;

import org.jadv.protocol.terrain.Point;

/** Authored settlement boundary in this simulation's metre coordinates. */
public interface SettlementProtection {
    /** @param point authoritative position
     * @return whether the point is in the closed protected region */
    boolean contains(Point point);

    /** @param from initial centre
     * @param to final centre
     * @param radius moving footprint in metres, zero for an attack line
     * @return whether any part of the sweep touches a protected area */
    boolean crosses(Point from,Point to,double radius);
    /** Default for levels without a protected settlement. */
    SettlementProtection NONE = new SettlementProtection() {
        @Override public boolean contains(Point point) { return false; }
        @Override public boolean crosses(Point from, Point to, double radius) { return false; }
    };
}
