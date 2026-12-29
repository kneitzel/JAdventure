package org.jadv.client.render.model;

/** States in the reviewed human model. */
public enum Clip {
    /** Standing still. */ IDLE,
    /** Slow gait. */ WALK,
    /** Fast gait. */ RUN,
    /** Offensive pose. */ ATTACK,
    /** Defensive pose. */ BLOCK;

    /** Resolve the locale-independent model key.
     * @return key in the model mapping
     */
    public String key() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
