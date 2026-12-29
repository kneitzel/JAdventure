package org.jadv.protocol.model;

import java.util.List;

/** Ground-only appearance for an eligible personal quest objective. */
public final class QuestFlower {
    /** The type is never part of the equipment or item-economy catalogue. */
    public static final String TYPE="quest-flower";
    /** Display metadata, used only for the ground view. */
    public static final ItemType DISPLAY=new ItemType(TYPE,"Persönliche Blume",List.of(),TYPE);

    /** Constants only. */
    private QuestFlower() {}
}
