package de.jadventure.world.level.model;

/** Authored authorization for one field-edge door.
 * @param scope whose passage and view change when the door opens
 * @param key required key type, or the empty string for an unlocked door
 * @param consumes whether the one confirming opening consumes a key */
public record DoorRule(Scope scope,String key,boolean consumes) {
    /** Choose explicitly or apply the map's default. */
    public enum Scope {
        /** Personal on public maps and shared in private instances. */ DEFAULT,
        /** One contributing character. */ PERSONAL,
        /** One public map or one private instance. */ SHARED
    }

    /** Standard unlatched door when the level contains only the placement. */
    public static final DoorRule DEFAULT=new DoorRule(Scope.DEFAULT,"",false);
    /** Common key catalogue entry. */
    public static final String PLAIN="plain-key";
    /** Separate ornate lock and matching catalogue entry. */
    public static final String ORNATE="ornate-key";

    /** Check key use even before any player reaches the door. */
    public DoorRule {
        if (scope==null || key==null || !(key.isEmpty() || PLAIN.equals(key) || ORNATE.equals(key))
                || consumes && key.isEmpty()) throw new IllegalArgumentException("Ungültige Tür- oder Schlüsselregel.");
    }

    /** @param privateRun whether this door belongs to an isolated map run
     * @return true when opening affects all visitors of this route */
    public boolean shared(boolean privateRun) {
        return scope==Scope.SHARED || scope==Scope.DEFAULT && privateRun;
    }
}
