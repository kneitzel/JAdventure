package org.jadv.server.content.release;

import com.google.protobuf.Struct;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentMerge;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.inventory.ItemRevaluation;

/** Transactional, auditable confirmation and boundary-based activation of authored world contents. */
public final class WorldReleases {
    /** Keeps numeric JSON values in the same representation as package definitions. */
    private static final com.fasterxml.jackson.databind.ObjectMapper HISTORY = org.jadv.protocol.message.Game.JSON.copy()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    /** Initial status of a confirmed group. */
    private static final String WAITING = "WAITING";
    /** A group whose exact data have become effective. */
    private static final String ACTIVE = "ACTIVE";
    /** A terminal failure; an explicit new preview is required to proceed. */
    private static final String FAILED = "FAILED";

    /**
     * @param base exact fingerprint that was compared
     * @param candidate checked proposed edition
     * @param plan dependent changes and effective boundaries
     * @param itemImpact anonymous valuation summary of the observed durable stock
     * @param combatChanged whether the report must be reviewed before interactive confirmation
     */
    public record Preview(String base, ContentPackage.Snapshot candidate,WorldActivation.Plan plan,List<Struct> itemImpact,
                   boolean combatChanged) {}

    /**
     * @param release immutable confirmed edition number
     * @param status state of this change group
     * @param point required runtime boundary
     * @param reason detail retained across restarts
     * @param fingerprint confirmed package fingerprint
     * @param effectiveRevision historical active revision published by the group, or null before activation
     * @param group immutable group number within the release
     */
    public record State(long release,String status,String point,String reason,String fingerprint,Long effectiveRevision,int group) {}

    /** @param id stable definition @param path display path @param pending whether its proposed data still differ from the head */
    public record Dependency(UUID id,String path,boolean pending) {}

    /** @param id stable definition @param path published path or historical path if removed @param status group status
     * @param point activation boundary @param reason retained diagnostic @param removed whether release removes this
     * @param dependencies checked typed dependencies */
    public record DefinitionState(UUID id,String path,String status,String point,String reason,boolean removed,
                           List<Dependency> dependencies) {}

    /**
     * @param group group being assessed by a boundary consumer
     * @param current edition before the boundary
     * @param next edition that would become active
     */
    record Change(WorldActivation.Group group, ContentPackage.Snapshot current, ContentPackage.Snapshot next) {}

    /**
     * @param revision archived candidate revision
     * @param ordinal stable order in the confirmed plan
     * @param author author whose rights are locked at activation
     * @param group decoded change group
     */
    private record Pending(long revision, int ordinal, UUID author, WorldActivation.Group group) {}

    /** Only static transaction operations. */
    private WorldReleases() {}

    /**
     * Calculates a validated plan against the exact active base.
     * @param connection caller transaction
     * @param offered package submitted for preview
     * @return checked proposal bound to current active content
     * @throws SQLException on stale or incompatible content
     */
    public static Preview preview(Connection connection, ContentPackage.Snapshot offered) throws SQLException {
        return preview(connection,WorldContentStore.load(connection),offered);
    }

    /**
     * @param connection caller transaction
     * @param current verified active edition selected in the same transaction
     * @param offered supplied snapshot whose archive needs independent verification
     * @return ordinary checked preview bound to this exact head
     * @throws SQLException if bytes, activation stages or world rules are invalid
     */
    private static Preview preview(Connection connection,ContentPackage.Snapshot current,
                                   ContentPackage.Snapshot offered) throws SQLException {
        try {
            var candidate = ContentPackage.restore(offered.files());
            if (!candidate.edition().fingerprint().equals(offered.edition().fingerprint())) {
                throw new IOException("Paketinhalt stimmt nicht mit der Vorschau überein.");
            }
            return checkedPreview(connection,current,candidate);
        } catch (IOException problem) {
            throw new SQLException(problem.getMessage(),WorldContentStore.INVALID,problem);
        }
    }

    /**
     * @param connection caller transaction
     * @param current verified active edition selected in the same transaction
     * @param candidate package already checked byte for byte by ContentPackage
     * @return ordinary checked preview bound to this exact head
     * @throws SQLException if an activation stage or its world rules are invalid
     */
    public static Preview checkedPreview(Connection connection,ContentPackage.Snapshot current,
                                  ContentPackage.Snapshot candidate) throws SQLException {
        String fingerprint = current.edition().fingerprint();
        try {
            if (!fingerprint.equals(candidate.edition().baseFingerprint())) {
                throw new SQLException("Die Ausgangsfassung ist nicht mehr aktiv.", WorldContentStore.CONFLICT);
            }
            if (candidate.edition().mode() != ContentPackage.Mode.FULL) {
                throw new IOException("Eine Freigabe benötigt eine vollständige Fassung.");
            }
            var before = project(current);
            var proposed = project(candidate);
            var plan = WorldActivation.plan(before, proposed);
            var original=before;
            AuthoredStartup projected=null;
            validateVersions(current, candidate);
            if (plan.groups().isEmpty()) throw new IOException("Keine Inhaltsänderungen.");
            for (var group : plan.groups()) {
                before = WorldActivation.apply(before, proposed, group);
                projected=AuthoredStartup.check(before);
                checkBirths(connection,projected);
                ContentPackage.compose(before,fingerprint,current,candidate);
            }
            List<Struct> impact=List.of();
            if (plan.groups().stream().anyMatch(group->group.point()==WorldActivation.Point.RESTART)) {
                impact=ItemRevaluation.inspect(connection,AuthoredStartup.check(original).itemBudget(),projected.itemBudget());
            }
            return new Preview(fingerprint,candidate,plan,impact,ReleaseFightCheck.changed(original,proposed));
        } catch (IOException | IllegalArgumentException problem) {
            throw new SQLException(problem.getMessage(), WorldContentStore.INVALID, problem);
        }
    }

    /** @param connection current comparison transaction @param baseline original exported package
     * @param current active package when reviewed @param incoming submitted package @param merge fully checked decisions
     * @return ordinary release preview based on the checked head
     * @throws SQLException on version conflicts or incompatible merged content */
    public static Preview comparison(Connection connection,ContentPackage.Snapshot baseline,ContentPackage.Snapshot current,
                              ContentPackage.Snapshot incoming,ContentMerge.Plan merge) throws SQLException {
        if (!merge.ready()) throw new SQLException("Vergleich hat offene Befunde.",WorldContentStore.CONFLICT);
        var fingerprint=current.edition().fingerprint();
        if (!WorldContentStore.activeFingerprint(connection).equals(fingerprint))
            throw new SQLException("Die Ausgangsfassung ist nicht mehr aktiv.",WorldContentStore.CONFLICT);
        try {
            var active=project(current);
            var revised=new ArrayList<WorldProject.Definition>();
            for (var candidate:merge.definitions()) {
                var old=active.definition(candidate.id()).orElse(null);
                if (old!=null && sameContent(old,candidate)) revised.add(old);
                else {
                    long previous=lastDefinition(connection,current.edition().world(),candidate.id());
                    if (old!=null) previous=Math.max(previous,old.revision());
                    long next=Math.max(candidate.revision(),Math.incrementExact(previous));
                    revised.add(version(candidate,next));
                }
            }
            var media=new HashMap<String,String>();
            merge.media().forEach(asset->media.put(asset.path(),asset.sha256()));
            var candidate=ContentPackage.compose(WorldProject.fromDefinitions(revised),fingerprint,media,
                    current,incoming,baseline);
            return checkedPreview(connection,current,candidate);
        } catch (IOException | ArithmeticException invalid) {
            throw new SQLException(invalid.getMessage(),WorldContentStore.INVALID,invalid);
        }
    }

    /**
     * Confirms exactly one checked candidate without making its groups effective.
     * @param connection caller transaction
     * @param author authenticated wizard identifier
     * @param offered private preview acknowledged by that author
     * @return immutable release identifier
     * @throws SQLException on conflicts or failed storage
     * @throws SecurityException if permission was withdrawn
     */
    public static long confirm(Connection connection, UUID author, Preview offered) throws SQLException {
        lockRealm(connection);
        requireAuthor(connection, author);
        var current=WorldContentStore.load(connection);
        var checked = preview(connection,current,offered.candidate);
        if (!checked.base.equals(offered.base) || !checked.plan.equals(offered.plan)) {
            throw new SQLException("Die Vorschau ist nicht mehr aktuell.", WorldContentStore.CONFLICT);
        }
        try (var sql = connection.prepareStatement("SELECT 1 FROM game_world.world_release_group WHERE status=?")) {
            sql.setString(1, WAITING);
            try (var rows = sql.executeQuery()) {
                if (rows.next()) throw new SQLException("Eine Freigabe wartet bereits auf Aktivierung.", WorldContentStore.CONFLICT);
            }
        }
        long revision = nextRevision(connection);
        try {
            var snapshot = ContentPackage.compose(revision(project(checked.candidate), revision),
                    checked.base, checked.candidate);
            retainVersions(connection,current.edition());
            retainVersions(connection, snapshot.edition());
            WorldContentStore.archive(connection, snapshot);
            try (var sql = connection.prepareStatement("""
                    INSERT INTO game_world.world_release (revision,world_id,author,base_fingerprint) VALUES (?,?,?,?)
                    """)) {
                sql.setLong(1, revision);
                sql.setObject(2, snapshot.edition().world());
                sql.setObject(3, author);
                sql.setString(4, checked.base);
                sql.executeUpdate();
            }
            saveGroups(connection, revision, checked.plan);
            return revision;
        } catch (IOException invalid) {
            throw new SQLException(invalid.getMessage(), WorldContentStore.INVALID, invalid);
        }
    }

    /**
     * Proposes old contents with new revision envelopes wherever definitions changed.
     * @param connection caller transaction
     * @param revision historical edition selected by the author
     * @return a normal preview requiring fresh confirmation
     * @throws SQLException if history is missing or the reissued content is incompatible
     */
    public static Preview rollback(Connection connection, long revision) throws SQLException {
        return rollback(connection,WorldContentStore.load(connection),revision);
    }

    /**
     * @param connection caller transaction
     * @param current verified head selected in this transaction
     * @param revision historical edition selected by the author
     * @return a checked preview that reissues the former contents
     * @throws SQLException if the archive or candidate fails validation
     */
    public static Preview rollback(Connection connection,ContentPackage.Snapshot current,long revision) throws SQLException {
        try (var sql = connection.prepareStatement("SELECT 1 FROM game_world.world_release WHERE revision=?")) {
            sql.setLong(1,revision);
            try (var rows = sql.executeQuery()) {
                if (rows.next()) throw new SQLException("Nur bereits wirksame Fassungen können zurückgenommen werden.",
                        WorldContentStore.CONFLICT);
            }
        }
        var history = WorldContentStore.historical(connection, revision);
        long number = nextRevision(connection);
        try {
            var active = project(current);
            var restored = new ArrayList<WorldProject.Definition>();
            for (var original : history.edition().definitions()) {
                var old = active.definition(original.id()).orElse(null);
                if (old != null && sameContent(old, original) && original.kind() != WorldProject.Kind.WORLD) {
                    restored.add(old);
                } else {
                    long previous = Math.max(original.revision(), old == null ? 0 : old.revision());
                    previous = Math.max(previous, lastDefinition(connection, history.edition().world(), original.id()));
                    long next = Math.max(number, Math.incrementExact(previous));
                    restored.add(version(original, next));
                }
            }
            var candidate = ContentPackage.compose(WorldProject.fromDefinitions(restored),
                    current.edition().fingerprint(), history);
            return checkedPreview(connection,current,candidate);
        } catch (IOException | ArithmeticException problem) {
            throw new SQLException(problem.getMessage(), WorldContentStore.INVALID, problem);
        }
    }

    /**
     * Tries the eligible groups for a confirmed runtime boundary.
     * @param connection caller transaction
     * @param point boundary signalled by the simulation
     * @return the active package after all applicable writes
     * @throws SQLException if database work cannot commit
     */
    public static ContentPackage.Snapshot advance(Connection connection, WorldActivation.Point point) throws SQLException {
        return advance(connection, point, change -> true);
    }

    /**
     * Checks spatial ownership and applies each eligible group as a new immutable active edition.
     * @param connection caller transaction
     * @param point boundary signalled by the simulation
     * @param eligible runtime validation and route-specific safety predicate
     * @return last compatible edition
     * @throws SQLException on a storage failure, allowing the entire transaction to roll back
     */
    static ContentPackage.Snapshot advance(Connection connection, WorldActivation.Point point,
                                            Predicate<Change> eligible) throws SQLException {
        lockRealm(connection);
        return activate(connection,waiting(connection,point),eligible);
    }

    /** @param connection caller transaction @param dependencies checked root IDs of the newly opened dialogue
     * @param eligible runtime whole-projection safety check
     * @return resulting snapshot, or null when no waiting group addresses this contact
     * @throws SQLException on a failed confirmation */
    static ContentPackage.Snapshot advanceDialogue(Connection connection,Set<UUID> dependencies,Predicate<Change> eligible)
            throws SQLException {
        lockRealm(connection);
        var matches=waiting(connection,WorldActivation.Point.NEXT_DIALOGUE).stream()
                .filter(pending->!java.util.Collections.disjoint(dependencies,pending.group.definitions())).toList();
        return matches.isEmpty()?null:activate(connection,matches,eligible);
    }

    /** @param connection owning transaction @param pendingGroups eligible queued work
     * @param eligible runtime projection guard @return selected snapshot after processing the eligible groups
     * @throws SQLException on storage failure */
    private static ContentPackage.Snapshot activate(Connection connection,List<Pending> pendingGroups,Predicate<Change> eligible)
            throws SQLException {
        var current = WorldContentStore.load(connection);
        for (var pending : pendingGroups) {
            try {
                requireAuthor(connection, pending.author);
                var offered = WorldContentStore.historical(connection, pending.revision);
                var mixed = WorldActivation.apply(project(current), project(offered), pending.group);
                var next = ContentPackage.compose(revision(mixed, nextRevision(connection)),
                        current.edition().fingerprint(), current, offered);
                if (!eligible.test(new Change(pending.group, current, next))) continue;
                var projected=AuthoredActivation.projection(next);
                checkBirths(connection,projected);
                if (pending.group.point()==WorldActivation.Point.RESTART) {
                    ItemRevaluation.inspect(connection,AuthoredActivation.projection(current).itemBudget(),projected.itemBudget());
                }
                WorldContentStore.archive(connection, next);
                WorldContentStore.select(connection, next);
                status(connection, pending, ACTIVE, "Aktive Weltfassung " + revision(next), revision(next));
                current = next;
            } catch (IOException | IllegalArgumentException | UncheckedIOException | SecurityException invalid) {
                fail(connection, pending, invalid.getMessage());
                break;
            }
        }
        return current;
    }

    /**
     * Reads release history without opening uploaded files.
     * @param connection caller transaction
     * @return confirmed groups from newest to oldest
     * @throws SQLException on unavailable storage
     */
    public static List<State> status(Connection connection) throws SQLException {
        var result = new ArrayList<State>();
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("""
                     SELECT g.release,g.status,g.point,g.reason,e.fingerprint,g.effective_revision,g.ordinal
                     FROM game_world.world_release_group g JOIN game_world.world_release r ON r.revision=g.release
                     JOIN game_world.world_content_edition e ON e.world_id=r.world_id AND e.revision=r.revision
                     ORDER BY g.release DESC,g.ordinal
                     FETCH FIRST 4096 ROWS ONLY
                     """)) {
            while (rows.next()) result.add(new State(rows.getLong(1), rows.getString(2),
                    rows.getString(3), rows.getString(4), rows.getString(5), rows.getObject(6,Long.class),rows.getInt(7)));
        }
        return List.copyOf(result);
    }

    /** @param connection current transaction @param active checked head @param release selected release, or 0 for active
     * @param ordinal exact group under the selected release @return checked definition and dependency rows
     * @throws SQLException on missing history or changed storage */
    public static List<DefinitionState> statusDefinitions(Connection connection,ContentPackage.Snapshot active,long release,int ordinal)
            throws SQLException {
        try {
            if (release==0) {
                if (ordinal!=0) throw new IllegalArgumentException("Unbekannte Freigabegruppe.");
                var project=project(active);
                var graph=ContentGraph.check(project);
                return project.definitions().stream().map(definition->new DefinitionState(definition.id(),definition.path(),
                        ACTIVE,"","",false,dependencies(project,graph,project,definition.id())))
                        .sorted(Comparator.comparing(DefinitionState::path)).toList();
            }
            try (var sql=connection.prepareStatement("""
                    SELECT g.status,g.point,g.reason,g.definitions,r.base_fingerprint
                    FROM game_world.world_release_group g JOIN game_world.world_release r ON r.revision=g.release
                    JOIN game_world.world_content_head h ON h.world_id=r.world_id
                    WHERE h.id=1 AND g.release=? AND g.ordinal=?
                    """)) {
                sql.setLong(1,release);
                sql.setInt(2,ordinal);
                try (var rows=sql.executeQuery()) {
                    if (!rows.next()) throw new IllegalArgumentException("Unbekannte Freigabegruppe.");
                    var live=project(active);
                    var candidate=project(WorldContentStore.historical(connection,release));
                    var ancestor=project(WorldContentStore.activeHistory(connection,rows.getString(5)));
                    var before=ContentGraph.check(ancestor);
                    var after=ContentGraph.check(candidate);
                    String state=rows.getString(1),point=rows.getString(2),reason=rows.getString(3);
                    var result=new ArrayList<DefinitionState>();
                    for (String id:rows.getString(4).split(",")) {
                        UUID identity=UUID.fromString(id);
                        var definition=candidate.definition(identity).orElse(null);
                        boolean removed=definition==null;
                        if (removed) definition=ancestor.definition(identity).orElse(null);
                        if (definition==null) throw new IOException("Unvollständige Definition in der Freigabegruppe.");
                        result.add(new DefinitionState(identity,definition.path(),state,point,reason,removed,
                                removed?dependencies(ancestor,before,live,identity):dependencies(candidate,after,live,identity)));
                    }
                    return result.stream().sorted(Comparator.comparing(DefinitionState::path)).toList();
                }
            }
        } catch (IOException invalid) {
            throw new SQLException(invalid.getMessage(),WorldContentStore.INVALID,invalid);
        }
    }

    /** @param project checked candidate @param graph resolved references @param active actual effective definitions
     * @param source definition using the links @return stable direct dependency rows for the current edition */
    public static List<Dependency> dependencies(WorldProject project,ContentGraph graph,WorldProject active,UUID source) {
        return graph.directDependencies(source).stream().map(id->project.definition(id).orElseThrow())
                .map(target->new Dependency(target.id(),target.path(),active.definition(target.id())
                        .filter(old->sameContent(old,target)).isEmpty()))
                .sorted(Comparator.comparing(Dependency::path).thenComparing(Dependency::id)).toList();
    }

    /**
     * Retains a terminal cause on all remaining groups of a failed release.
     * @param connection caller transaction
     * @param pending failed group
     * @param reason validation or authorization failure
     * @throws SQLException on failed storage
     */
    private static void fail(Connection connection, Pending pending, String reason) throws SQLException {
        status(connection, pending, FAILED, reason == null ? "Inkompatible Weltfassung." : reason, null);
        try (var sql = connection.prepareStatement("""
                UPDATE game_world.world_release_group SET status=?,reason=? WHERE release=? AND status=?
                """)) {
            sql.setString(1, FAILED);
            sql.setString(2, "Freigabe nach Fehler angehalten. Erneute Vorschau erforderlich.");
            sql.setLong(3, pending.revision);
            sql.setString(4, WAITING);
            sql.executeUpdate();
        }
    }

    /**
     * @param connection caller transaction
     * @param pending group selected for activation
     * @param state new state
     * @param reason detail available in the authoring view
     * @param effective revision selected by the group, if any
     * @throws SQLException if the group could not be updated
     */
    private static void status(Connection connection, Pending pending, String state, String reason, Long effective)
            throws SQLException {
        try (var sql = connection.prepareStatement("""
                UPDATE game_world.world_release_group SET status=?,reason=?,effective_revision=?
                  WHERE release=? AND ordinal=? AND status=?
                """)) {
            sql.setString(1, state);
            sql.setString(2, reason.length() > 1024 ? reason.substring(0, 1024) : reason);
            sql.setObject(3, effective, java.sql.Types.BIGINT);
            sql.setLong(4, pending.revision);
            sql.setInt(5, pending.ordinal);
            sql.setString(6, WAITING);
            if (sql.executeUpdate()!=1) throw new SQLException("Freigabegruppe wurde geändert.", WorldContentStore.CONFLICT);
        }
    }

    /**
     * @param connection caller transaction
     * @param point eligible boundary, or restart for every outstanding group
     * @return ordered changes still waiting for activation
     * @throws SQLException if the stored plan cannot be read
     */
    private static List<Pending> waiting(Connection connection, WorldActivation.Point point) throws SQLException {
        var result = new ArrayList<Pending>();
        try (var sql = connection.prepareStatement("""
                SELECT g.release,g.ordinal,r.author,g.point,g.definitions
                FROM game_world.world_release_group g JOIN game_world.world_release r ON r.revision=g.release
                WHERE g.status=? AND (? OR g.point=?) ORDER BY g.release,g.ordinal
                """)) {
            sql.setString(1, WAITING);
            sql.setBoolean(2, point == WorldActivation.Point.RESTART);
            sql.setString(3, point.name());
            try (var rows = sql.executeQuery()) {
                while (rows.next()) {
                    var identifiers = new TreeSet<UUID>();
                    for (String id : rows.getString(5).split(",")) identifiers.add(UUID.fromString(id));
                    var group = new WorldActivation.Group(WorldActivation.Point.valueOf(rows.getString(4)), identifiers);
                    result.add(new Pending(rows.getLong(1), rows.getInt(2), rows.getObject(3, UUID.class), group));
                }
            }
        }
        return List.copyOf(result);
    }

    /**
     * @param connection caller transaction
     * @param release archived candidate identifier
     * @param plan validated plan with disjoint groups
     * @throws SQLException if the plan cannot be persisted
     */
    private static void saveGroups(Connection connection, long release, WorldActivation.Plan plan) throws SQLException {
        try (var sql = connection.prepareStatement("""
                INSERT INTO game_world.world_release_group (release,ordinal,point,definitions,status,reason)
                VALUES (?,?,?,?,?,?)
                """)) {
            int index=0;
            for (var group : plan.groups()) {
                sql.setLong(1, release);
                sql.setInt(2, index++);
                sql.setString(3, group.point().name());
                sql.setString(4, String.join(",", group.definitions().stream().sorted().map(UUID::toString).toList()));
                sql.setString(5, WAITING);
                sql.setString(6, "Wartet auf eine sichere Aktivierungsgrenze: " + group.point());
                sql.addBatch();
            }
            sql.executeBatch();
        }
    }

    /**
     * @param connection caller transaction
     * @throws SQLException if writer ownership cannot be acquired
     */
    public static void lockRealm(Connection connection) throws SQLException {
        if (connection.getAutoCommit()) throw new SQLException("Weltfreigaben benötigen eine Transaktion.");
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT id FROM game_world.realm WHERE id=1 FOR UPDATE")) {
            if (!rows.next()) throw new SQLException("Die Welt wurde nicht eingerichtet.", WorldContentStore.MISSING);
        }
    }

    /**
     * Keeps a stored public birth level admitted and an unentered figure's exact point usable.
     * @param connection current transaction
     * @param projected proposed active authoring definition
     * @throws SQLException if saved assignments cannot be read
     * @throws IllegalArgumentException if the change would invalidate an admission
     */
    private static void checkBirths(Connection connection,AuthoredStartup projected) throws SQLException {
        try (var sql=connection.createStatement();
             var rows=sql.executeQuery("""
                     SELECT DISTINCT birth.level_id,birth.x,birth.y,race.radius_cm,
                            checkpoint.hero_id IS NULL AS unentered
                     FROM game_world.hero_start birth
                     JOIN game_world.hero hero ON hero.id=birth.hero_id
                     JOIN game_world.race race ON race.id=hero.race_id
                     LEFT JOIN game_world.location checkpoint ON checkpoint.hero_id=birth.hero_id
                     """)) {
            var terrain=new java.util.HashMap<String,org.jadv.protocol.terrain.Terrain>();
            while (rows.next()) {
                var key=rows.getString(1);
                var level=projected.level(key);
                if (level==null) throw new IllegalArgumentException("Ein gespeicherter Figurenstart benötigt das Gebiet "+key+".");
                if (rows.getBoolean(5) && !de.jadventure.world.movement.Navigation.supportsPlacement(
                        terrain.computeIfAbsent(key,unused->level.newTerrain()),
                        new org.jadv.protocol.terrain.Point(rows.getDouble(2),rows.getDouble(3)),rows.getInt(4)/100.0))
                    throw new IllegalArgumentException("Ein gespeicherter Figurenstart ist nicht begehbar in "+key+".");
            }
        }
    }

    /**
     * @param connection caller transaction
     * @param author account whose release rights must still apply
     * @throws SQLException on unavailable storage
     * @throws SecurityException if authority was withdrawn
     */
    private static void requireAuthor(Connection connection, UUID author) throws SQLException {
        try (var sql = connection.prepareStatement("""
                SELECT id FROM accounts.account WHERE id=? AND active AND wizard AND NOT must_change_password FOR UPDATE
                """)) {
            sql.setObject(1, author);
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) throw new SecurityException("Magierzugriff entzogen.");
            }
        }
    }

    /**
     * Records immutable content per definition identity and revision, independently of its path.
     * @param connection realm-locked confirmation transaction
     * @param edition current or proposed contents
     * @throws SQLException if an existing definition revision describes other contents
     */
    private static void retainVersions(Connection connection, ContentPackage.Edition edition) throws SQLException {
        try (var read = connection.prepareStatement("""
                SELECT contents FROM game_world.world_definition_version WHERE world_id=? AND definition_id=? AND revision=?
                """);
             var add = connection.prepareStatement("""
                INSERT INTO game_world.world_definition_version (world_id,definition_id,revision,contents) VALUES (?,?,?,?)
                """)) {
            for (var definition : edition.definitions()) {
                if (definition.kind() == WorldProject.Kind.WORLD) continue;
                read.setObject(1,edition.world());
                read.setObject(2,definition.id());
                read.setLong(3,definition.revision());
                try (var rows = read.executeQuery()) {
                    if (rows.next()) {
                        var stored = HISTORY.readTree(rows.getString(1));
                        if (!definition.data().equals(stored)) {
                            throw new SQLException(definition.path()+": Die historische Definitionsrevision ist unveränderlich.",
                                    WorldContentStore.CONFLICT);
                        }
                        continue;
                    }
                }
                add.setObject(1,edition.world());
                add.setObject(2,definition.id());
                add.setLong(3,definition.revision());
                add.setString(4,HISTORY.writeValueAsString(definition.data()));
                add.executeUpdate();
            }
        } catch (IOException invalid) {
            throw new SQLException("Historische Definitionsrevision konnte nicht gelesen werden.", WorldContentStore.INVALID, invalid);
        }
    }

    /**
     * @param connection caller transaction
     * @param world world identity
     * @param definition stable definition identity
     * @return greatest retained version of that definition, or zero
     * @throws SQLException if history is unavailable
     */
    private static long lastDefinition(Connection connection, UUID world, UUID definition) throws SQLException {
        try (var sql = connection.prepareStatement("""
                SELECT COALESCE(MAX(revision),0) FROM game_world.world_definition_version WHERE world_id=? AND definition_id=?
                """)) {
            sql.setObject(1,world);
            sql.setObject(2,definition);
            try (var rows = sql.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0;
            }
        }
    }

    /**
     * @param connection locked realm transaction
     * @return unused revision larger than every archived edition
     * @throws SQLException if storage is unavailable or revision space is exhausted
     */
    private static long nextRevision(Connection connection) throws SQLException {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT COALESCE(MAX(revision),0) FROM game_world.world_content_edition")) {
            if (!rows.next() || rows.getLong(1)==Long.MAX_VALUE) throw new SQLException("Weltrevisionen erschöpft.");
            return rows.getLong(1)+1;
        }
    }

    /**
     * @param current active package
     * @param candidate proposed package
     * @throws IOException if a revision is reused for different content
     */
    private static void validateVersions(ContentPackage.Snapshot current, ContentPackage.Snapshot candidate) throws IOException {
        var retained = new HashMap<UUID,WorldProject.Definition>();
        current.edition().definitions().forEach(definition -> retained.put(definition.id(),definition));
        var removals = new TreeSet<>(retained.keySet());
        candidate.edition().definitions().forEach(definition -> removals.remove(definition.id()));
        var compared = ContentMerge.compare(current.edition(), current.edition(), candidate.edition(), removals);
        if (!compared.ready()) throw new IOException("Ungültige Fassungen: " + compared.problems() + compared.conflicts());
        for (var asset : current.edition().media()) {
            for (var offered : candidate.edition().media()) {
                if (asset.path().equals(offered.path()) && !asset.sha256().equals(offered.sha256())) {
                    throw new IOException(offered.path() + ": geänderte Medien benötigen einen neuen Pfad.");
                }
            }
        }
    }

    /**
     * @param left previous definition
     * @param right historical definition
     * @return whether identity, path and authored contents agree regardless of revision
     */
    private static boolean sameContent(WorldProject.Definition left, WorldProject.Definition right) {
        var before = left.data();
        var after = right.data();
        before.remove("revision");
        after.remove("revision");
        return left.kind()==right.kind() && left.path().equals(right.path()) && before.equals(after);
    }

    /**
     * @param project checked catalogue
     * @param revision new world edition number
     * @return definitions with the newly numbered world header
     * @throws IOException if the catalogue cannot be reconstructed
     */
    private static WorldProject revision(WorldProject project, long revision) throws IOException {
        return WorldProject.fromDefinitions(project.definitions().stream()
                .map(definition -> definition.kind()==WorldProject.Kind.WORLD ? version(definition,revision) : definition)
                .toList());
    }

    /**
     * @param definition existing definition
     * @param revision new revision envelope
     * @return a copy with the new revision
     */
    private static WorldProject.Definition version(WorldProject.Definition definition, long revision) {
        return new WorldProject.Definition(definition.kind(),definition.id(),revision,definition.path(),
                definition.data().put("revision",revision));
    }

    /**
     * @param snapshot verified package
     * @return contents as an authoring catalogue
     * @throws IOException if reconstruction fails
     */
    private static WorldProject project(ContentPackage.Snapshot snapshot) throws IOException {
        return WorldProject.fromDefinitions(snapshot.edition().definitions());
    }

    /**
     * @param snapshot checked full package
     * @return immutable world revision
     */
    private static long revision(ContentPackage.Snapshot snapshot) {
        return snapshot.edition().definitions().getFirst().revision();
    }
}
