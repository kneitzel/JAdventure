package org.jadv.client;

import org.jadv.protocol.BuildKit;
import org.jadv.protocol.Patch;

/** Select an observed closed door by the same camera projection that draws its leaf. */
final class DoorClicks {
    /** Stateless projection only. */
    private DoorClicks() {}

    /** @param patch current live terrain only
     * @param camera regular or free camera
     * @param x design column
     * @param y design row
     * @return the closest closed leaf under the cursor, or null */
    static String hit(Patch patch,CameraRig camera,double x,double y) {
        double best=16;
        String result=null;
        for (var edge:patch.edges()) {
            if (!BuildKit.Piece.DOOR.id().equals(edge.piece()) || !edge.blocksMovement() && !edge.blocksSight()) continue;
            var centre=edge.centre();
            var screen=camera.screen(centre.x(),centre.y(),.64);
            double distance=Math.hypot(x-screen.x(),y-screen.y());
            if (distance<best) {
                best=distance;
                result=edge.id();
            }
        }
        return result;
    }
}
