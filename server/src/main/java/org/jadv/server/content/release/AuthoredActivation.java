package org.jadv.server.content.release;

import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.content.projection.AuthoredDialogue;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.port.Transactions;

/** Checks whether a release group can become active within the current world lifecycle. */
public final class AuthoredActivation {
    /** Level keys derived from the durable authored identity. */
    private static final String PREFIX = "authored-";

    /** Static helpers only. */
    private AuthoredActivation() {}

    /**
     * @param database caller's retained world database
     * @param point actual lifecycle event
     * @param route stable key of the level about to load, or null outside level loading
     * @param loaded keys of already loaded levels
     * @return runtime projection of the durable active edition
     * @throws SQLException if the activation transaction cannot be confirmed
     */
    public static AuthoredStartup advance(Transactions database, WorldActivation.Point point, String route, List<String> loaded)
            throws SQLException {
        return advance(database, point, route, loaded, null);
    }

    /**
     * @param database caller's retained world database
     * @param point actual lifecycle event
     * @param route stable key of the level about to load, or null outside level loading
     * @param loaded keys of already loaded levels
     * @param previous current runtime projection, if already available
     * @return runtime projection with unchanged map layouts retained
     * @throws SQLException if the activation transaction cannot be confirmed
     */
    static AuthoredStartup advance(Transactions database, WorldActivation.Point point, String route, List<String> loaded,
                                   AuthoredStartup previous) throws SQLException {
        return advance(database,point,route,loaded,previous,Set.of());
    }

    /** @param database caller's retained world database
     * @param point actual lifecycle event
     * @param route stable destination at the event
     * @param loaded keys with pinned terrain readers
     * @param previous current runtime projection
     * @param spawning blueprint identities due at this spawn boundary
     * @return runtime projection with new effective groups
     * @throws SQLException on unavailable storage */
    public static AuthoredStartup advance(Transactions database,WorldActivation.Point point,String route,List<String> loaded,
                                   AuthoredStartup previous,Set<UUID> spawning) throws SQLException {
        return database.transaction(connection -> {
            var active = WorldReleases.advance(connection,point,change->eligible(change,point,route,loaded,spawning));
            return projection(active, previous);
        });
    }

    /** @param database caller's retained world database @param dialogue verified newly opened stop
     * @param loaded keys with already pinned terrain @param previous current runtime projection
     * @return active dialogue edition without changing loaded geometry @throws SQLException on a failed activation */
    public static AuthoredStartup advanceDialogue(Transactions database,AuthoredDialogue.Stop dialogue,List<String> loaded,
                                           AuthoredStartup previous) throws SQLException {
        return database.transaction(connection->{
            var active=WorldReleases.advanceDialogue(connection,dialogue.dependencies(),change->{
                var next=projection(change.next(),previous);
                return next.dialogues().stop(dialogue.site().level(),dialogue.site().placement())!=null
                        && preservesLoadedTerrain(change,loaded,next);
            });
            return active==null?previous:projection(active,previous);
        });
    }

    /**
     * @param change prospective group and active and resulting snapshots
     * @param point actual lifecycle event
     * @param route stable key of the level about to load, or null outside level loading
     * @param loaded keys of levels still serving the previous edition
     * @param spawning blueprint identities due at this spawn boundary
     * @return whether the group's dependencies permit its transition at this boundary
     * @throws UncheckedIOException if the prospective snapshot cannot be projected
     */
    private static boolean eligible(WorldReleases.Change change,WorldActivation.Point point,String route,List<String> loaded,
                                    Set<UUID> spawning) {
        if (route==null) return preservesLoadedTerrain(change,loaded,projection(change.next()));

        // Releasing an unrelated level would not be a new load for the changed content.
        var oldGraph = graph(change.current());
        var newGraph = graph(change.next());
        var definitions = change.group().definitions();
        if (!affected(route, definitions, oldGraph, newGraph)) return false;
        if (point==WorldActivation.Point.NEXT_SPAWN && !spawning.isEmpty()
                && spawning.stream().noneMatch(id->affected(id,definitions,oldGraph,newGraph))) return false;
        var next = projection(change.next());
        if (next.level(route)==null) return false;
        if (point==WorldActivation.Point.NEXT_SPAWN) return preservesLoadedTerrain(change,loaded,next);
        return loaded.stream().noneMatch(key -> affected(key,definitions,oldGraph,newGraph));
    }

    /** @param change prospective activation
     * @param loaded keys with a pinned terrain reader
     * @param next resulting projection
     * @return whether the event can adopt the new edition without replacing loaded geometry */
    private static boolean preservesLoadedTerrain(WorldReleases.Change change,List<String> loaded,AuthoredStartup next) {
        if (loaded.isEmpty()) return true;
        var current=projection(change.current());
        return loaded.stream().allMatch(key->{
            var before=current.level(key);
            var after=next.level(key);
            return before==null || after==null || before.sameTerrain(after);
        });
    }

    /**
     * @param snapshot candidate or active edition already checked as a data package
     * @return its runtime projection
     * @throws UncheckedIOException if the live world cannot be built
     */
    public static AuthoredStartup projection(ContentPackage.Snapshot snapshot) {
        return projection(snapshot, null);
    }

    /**
     * @param snapshot candidate or active edition already checked as a data package
     * @param previous projection that can share immutable map layouts
     * @return runtime projection with previously loaded pages for unchanged maps
     * @throws UncheckedIOException if the live world cannot be built
     */
    private static AuthoredStartup projection(ContentPackage.Snapshot snapshot, AuthoredStartup previous) {
        try {
            return AuthoredStartup.load(snapshot, previous);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * @param snapshot complete checked edition
     * @return references rooted in its definitions
     * @throws UncheckedIOException if the definitions cannot be read
     */
    private static ContentGraph graph(ContentPackage.Snapshot snapshot) {
        try {
            return ContentGraph.check(WorldProject.fromDefinitions(snapshot.edition().definitions()));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * @param key stable level key
     * @param changes identities contributed by the release group
     * @param before active dependencies
     * @param after prospective dependencies
     * @return whether either dependency graph connects this level to the changed definitions
     */
    private static boolean affected(String key, Set<UUID> changes, ContentGraph before, ContentGraph after) {
        if (!key.startsWith(PREFIX)) return false;
        return affected(UUID.fromString(key.substring(PREFIX.length())),changes,before,after);
    }

    /** @param root level or blueprint definition
     * @param changes identities contributed by the release group
     * @param before active dependency graph
     * @param after prospective dependency graph
     * @return whether the root depends on one of the changed identities */
    private static boolean affected(UUID root,Set<UUID> changes,ContentGraph before,ContentGraph after) {
        var pending = new ArrayDeque<UUID>();
        var seen = new HashSet<UUID>();
        pending.add(root);
        while (!pending.isEmpty()) {
            UUID id = pending.removeFirst();
            if (changes.contains(id)) return true;
            if (seen.add(id)) {
                pending.addAll(before.directDependencies(id));
                pending.addAll(after.directDependencies(id));
            }
        }
        return false;
    }
}
