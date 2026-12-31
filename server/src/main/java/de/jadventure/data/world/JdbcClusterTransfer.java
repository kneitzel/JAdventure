package de.jadventure.data.world;

import de.jadventure.application.cluster.ClusterAccess.Assignment;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.UUID;

/**
 * Seal a saved area's original profile before allowing one explicitly identified receiving profile to own the copy.
 *
 * <p>The ordinary assignment lock serializes both the outbound seal and each inbound decision. The outbound record
 * contains the confirmed area attributes and its owned market stock or private run state. It remains at the source
 * if writing the transfer file fails, and retrying an identical export recovers the same seal. The receiving profile
 * verifies its independent identity, installed world and original contents before publishing a higher inactive revision.
 * Accounts and paid cross-area orders keep their existing shared-profile authority.</p>
 */
final class JdbcClusterTransfer {
    /** Local profile identity, generated independently of the installed world contents. */
    static final String IDENTITY = "cluster-profile-id/world";
    /** Permanently retains which original area lost authority at this source. */
    private static final String OUTBOUND = "area-export/";
    /** Durable receipts for the exact imported transfer. */
    private static final String INBOUND = "area-import/";
    /** Format version of the transfer envelope, independent of stored area attributes. */
    private static final int FORMAT = 1;

    /** Access this operation only through the existing database operator route. */
    private JdbcClusterTransfer() { }

    /**
     * Identify the exact receiver before creating an outbound seal. Existing databases receive their own identity.
     * @param database explicitly selected prepared PostgreSQL profile
     * @return profile ID and the installed world content fingerprint
     * @throws IOException if the world or current profile cannot be identified
     */
    static Profile profile(JdbcAttributeStore database) throws IOException {
        return database.writeTransaction(connection -> {
            String fingerprint = database.metadata(connection, true);
            JdbcClusterDirectory.requirePrepared(connection, database);
            return profile(database, connection, fingerprint);
        });
    }

    /**
     * Recover or commit the exact export seal before a transfer file can be written.
     * @param database source PostgreSQL profile
     * @param area exact saved area to move
     * @param revision operator's expected existing assignment revision
     * @param target intended distinct installed profile and world fingerprint
     * @return original sealed attributes and destination binding
     * @throws IOException if the source cannot be secured, the destination conflicts or a dependency remains attached
     */
    static AttributeMap exportArea(JdbcAttributeStore database, AreaId area, long revision, Profile target) throws IOException {
        return database.writeTransaction(connection -> {
            String fingerprint = database.metadata(connection, true);
            JdbcClusterDirectory.requirePrepared(connection, database);
            var source = profile(database, connection, fingerprint);
            if (source.id().equals(target.id()) || !source.fingerprint().equals(target.fingerprint())) {
                throw new IOException("Area transfer requires a distinct profile with the same installed world");
            }
            String outgoing = outbound(area);
            var sealed = database.readClusterValue(connection, outgoing);
            if (sealed.isPresent()) {
                var original = sealed.orElseThrow();
                if (transferRevision(original) != revision || !original.require("target", String.class).equals(target.id().toString())) {
                    throw new IOException("Area was already sealed for a different transfer");
                }
                return original;
            }
            String key = JdbcClusterDirectory.address(area);
            var assignment = database.readClusterValue(connection, key).map(row -> JdbcClusterDirectory.decode(area, row))
                    .filter(value -> value.revision() == revision && value.activation().isEmpty())
                    .orElseThrow(() -> new IOException("Area transfer requires the confirmed stopped source assignment"));
            ensureDetached(database, connection, area);
            var roots = new ArrayList<AttributeMap>();
            var snapshot = database.transferRoot(connection, area.value().replace(':', '/'));
            if (snapshot.isEmpty() && area.zoneMapId().isEmpty()) {
                throw new IOException("A private area transfer requires its saved instance attributes");
            }
            snapshot.ifPresent(roots::add);
            if (area.zoneMapId().isPresent()) {
                database.transferRoot(connection, "market/" + area.zoneMapId().orElseThrow().substring("map:".length()))
                        .ifPresent(roots::add);
            }
            var fields = new LinkedHashMap<String, Object>(Map.of("format", FORMAT, "transfer", UUID.randomUUID().toString(),
                    "area", area.value(), "source", source.id().toString(), "target", target.id().toString(),
                    "fingerprint", fingerprint, "revision", revision, "roots", roots,
                    "sealedAt", database.decisionTime(connection).toString()));
            if (area.zoneMapId().isEmpty()) {
                savedRun(database, connection, area).ifPresent(run -> fields.put("run", run));
                JdbcRunDirectory.transferablePlacement(database, connection, area)
                        .ifPresent(placement -> fields.put("placement", placement));
            }
            var ticket = new AttributeMap(fields);
            database.writeClusterValue(connection, outgoing, ticket);
            var fenced = new Assignment(area, assignment.node(), Math.incrementExact(assignment.revision()), Optional.empty(), false);
            database.writeClusterValue(connection, key, JdbcClusterDirectory.encode(fenced));
            return ticket;
        });
    }

    /**
     * Install the sealed state on its intended profile and leave ordinary initialization to the assigned process.
     * @param database explicitly selected receiving profile
     * @param ticket trusted local transfer file produced by the source operator
     * @param node chosen stable receiving node
     * @return installed transfer revision or the original receipt on retry
     * @throws IOException if the profile or its installed world differs or existing area state would be overwritten
     */
    static Assignment importArea(JdbcAttributeStore database, AttributeMap ticket, String node) throws IOException {
        return database.writeTransaction(connection -> {
            String fingerprint = database.metadata(connection, true);
            JdbcClusterDirectory.requirePrepared(connection, database);
            var profile = profile(database, connection, fingerprint);
            if (ticket.require("format", java.math.BigInteger.class).intValueExact() != FORMAT
                    || !profile.id().equals(UUID.fromString(ticket.require("target", String.class)))
                    || profile.id().equals(UUID.fromString(ticket.require("source", String.class)))
                    || !profile.fingerprint().equals(ticket.require("fingerprint", String.class))) {
                throw new IOException("Area transfer profile or installed world does not match the receiving database");
            }
            var area = new AreaId(ticket.require("area", String.class));
            String receiptKey = INBOUND + UUID.fromString(ticket.require("transfer", String.class));
            var saved = database.readClusterValue(connection, receiptKey);
            if (saved.isPresent()) {
                var receipt = saved.orElseThrow();
                if (!receipt.require("ticket", AttributeMap.class).equals(ticket)
                        || !receipt.require("node", String.class).equals(node)) {
                    throw new IOException("Area transfer conflicts with its original receipt");
                }
                return JdbcClusterDirectory.decode(area, receipt.require("assignment", AttributeMap.class));
            }
            requireWritable(database, connection, area);
            String key = JdbcClusterDirectory.address(area);
            var existing = database.readClusterValue(connection, key).map(row -> JdbcClusterDirectory.decode(area, row));
            if (existing.filter(value -> value.activation().isPresent()).isPresent()) {
                throw new IOException("The destination already has an active assignment for this area");
            }
            ensureDetached(database, connection, area);
            installRoots(database, connection, area, ticket.requireList("roots", AttributeMap.class));
            Optional<AttributeMap> run = component(ticket, "run");
            Optional<AttributeMap> placement = component(ticket, "placement");
            if (area.zoneMapId().isEmpty()) {
                installRun(database, connection, area, run);
                JdbcRunDirectory.installTransferredPlacement(database, connection, area, placement);
            } else if (run.isPresent() || placement.isPresent()) {
                throw new IOException("Public area transfer includes private-run attributes");
            }
            long revision = Math.incrementExact(Math.max(Math.incrementExact(transferRevision(ticket)),
                    existing.map(Assignment::revision).orElse(0L)));
            var installed = new Assignment(area, node, revision, Optional.empty(), false);
            var attributes = JdbcClusterDirectory.encode(installed);
            database.writeClusterValue(connection, key, attributes);
            database.writeClusterValue(connection, receiptKey, new AttributeMap(Map.of("ticket", ticket, "node", node,
                    "assignment", attributes)));
            return installed;
        });
    }

    /**
     * Prevent every ordinary assignment and activation from reusing a sealed outbound source.
     * @param database existing cluster store
     * @param connection current metadata transaction
     * @param area requested authority
     * @throws IOException if the original profile sealed this area for export
     * @throws SQLException if the persisted seal cannot be read
     */
    static void requireWritable(JdbcAttributeStore database, Connection connection, AreaId area) throws IOException, SQLException {
        if (database.readClusterValue(connection, outbound(area)).isPresent()) {
            throw new IOException("Area is sealed for transfer from this profile");
        }
    }

    /**
     * Read private placements that have permanently lost authority in this profile.
     * @param database existing cluster store
     * @param connection current database transaction
     * @return original outbound area identities to omit from local allocation and warm-up
     * @throws IOException if the outbound snapshots cannot be read
     * @throws SQLException if access fails
     */
    static Set<AreaId> sealedAreas(JdbcAttributeStore database, Connection connection) throws IOException, SQLException {
        return database.clusterValues(connection, OUTBOUND).stream().map(row -> new AreaId(row.require("area", String.class)))
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Protect the transfer ledger and profile identity from ordinary game transactions.
     * @param address staged root
     * @return whether the root belongs exclusively to the cluster operator
     */
    static boolean controlRoot(String address) {
        return address.equals(IDENTITY) || address.startsWith(OUTBOUND) || address.startsWith(INBOUND);
    }

    /** @return an independent local identity for a newly prepared or restored profile */
    static AttributeMap independentIdentity() {
        return new AttributeMap(Map.of("id", UUID.randomUUID().toString()));
    }

    /** Obtain the local identity while already holding the metadata lock. */
    private static Profile profile(JdbcAttributeStore database, Connection connection, String fingerprint)
            throws IOException, SQLException {
        if (fingerprint == null) {
            throw new IOException("Area transfer requires an installed world");
        }
        var identity = database.readClusterValue(connection, IDENTITY);
        if (identity.isEmpty()) {
            var fresh = independentIdentity();
            database.writeClusterValue(connection, IDENTITY, fresh);
            return new Profile(UUID.fromString(fresh.require("id", String.class)), fingerprint);
        }
        return new Profile(UUID.fromString(identity.orElseThrow().require("id", String.class)), fingerprint);
    }

    /** Reject a detached transfer when existing account location or unsettled travel still names this area. */
    private static void ensureDetached(JdbcAttributeStore database, Connection connection, AreaId area)
            throws IOException, SQLException {
        String id = area.value();
        boolean players = database.clusterValues(connection, "player/").stream()
                .filter(row -> row.values().containsKey("location")).anyMatch(row -> id.equals(areaOf(row, "location")));
        boolean travel = database.clusterValues(connection, "cluster-journey/").stream()
                .filter(row -> row.require("state", String.class).equals("PENDING"))
                .anyMatch(row -> id.equals(areaOf(row, "source")) || id.equals(areaOf(row, "arrival")));
        if (players || travel) {
            throw new IOException("Evacuate saved characters and resolve paid journeys before moving the area between profiles");
        }
    }

    /** Resolve the area address from an existing location attribute. */
    private static String areaOf(AttributeMap root, String field) {
        return de.jadventure.business.world.player.PlayerLocation.read(root.require(field, AttributeMap.class)).areaId().value();
    }

    /** Install only the original area and, for a public zone, its exact local merchant stock. */
    private static void installRoots(JdbcAttributeStore database, Connection connection, AreaId area, List<AttributeMap> roots)
            throws SQLException, IOException {
        String areaRoot = area.value().replace(':', '/');
        String market = area.zoneMapId().map(key -> "market/" + key.substring("map:".length())).orElse("");
        var distinct = new java.util.HashSet<String>();
        for (var root : roots) {
            String address = root.require("address", String.class);
            if ((!areaRoot.equals(address) && !market.equals(address)) || !distinct.add(address)) {
                throw new IOException("Area transfer includes an unrelated or repeated snapshot root");
            }
            database.installTransferRoot(connection, root);
        }
        if (!distinct.contains(areaRoot) && (area.zoneMapId().isEmpty() || database.transferRoot(connection, areaRoot).isPresent())) {
            throw new IOException("Area transfer does not contain the destination's complete area state");
        }
        if (!market.isEmpty() && !distinct.contains(market) && database.transferRoot(connection, market).isPresent()) {
            throw new IOException("Destination contains a different confirmed merchant state");
        }
    }

    /** Find only the realm-specific private index entry, leaving all unrelated accounts and runs at the source. */
    private static Optional<AttributeMap> savedRun(JdbcAttributeStore database, Connection connection, AreaId area)
            throws SQLException, IOException {
        if (area.zoneMapId().isPresent()) {
            return Optional.empty();
        }
        String instance = area.value().substring("instance:".length());
        return database.readClusterValue(connection, RunBook.ADDRESS).flatMap(book -> book.requireList("runs", AttributeMap.class)
                .stream().filter(run -> run.require("name", String.class).equals(instance)).findFirst());
    }

    /** Merge only one intact private-run index entry and retain the current unrelated index state. */
    private static void installRun(JdbcAttributeStore database, Connection connection, AreaId area, Optional<AttributeMap> run)
            throws SQLException, IOException {
        var existing = savedRun(database, connection, area);
        if (existing.isPresent()) {
            if (!existing.equals(run)) {
                throw new IOException("The destination already has different saved private-run state");
            }
            return;
        }
        if (run.isPresent()) {
            var snapshot = run.orElseThrow();
            if (area.zoneMapId().isPresent() || !area.value().equals("instance:" + snapshot.require("name", String.class))) {
                throw new IOException("Area transfer includes an unrelated private-run record");
            }
            var prior = database.readClusterValue(connection, RunBook.ADDRESS).orElseGet(() -> new RunBook().attributes());
            var runs = new ArrayList<>(prior.requireList("runs", AttributeMap.class));
            runs.add(snapshot);
            var fields = new LinkedHashMap<>(prior.values());
            fields.put("runs", runs);
            fields.put(AttributeMap.SNAPSHOT_VERSION, Math.incrementExact(prior.snapshotVersion()));
            database.saveRunSnapshots(connection, Map.of(RunBook.ADDRESS, new AttributeMap(fields)));
        }
    }

    /** Read an optional private component without accepting a value of another kind. */
    private static Optional<AttributeMap> component(AttributeMap transfer, String name) {
        return Optional.ofNullable(transfer.values().get(name)).map(AttributeMap.class::cast);
    }

    /** @return exact administrative revision on which the source seal was authorized */
    private static long transferRevision(AttributeMap ticket) {
        return ticket.require("revision", java.math.BigInteger.class).longValueExact();
    }

    /** @return reserved address of the original source seal for an area */
    private static String outbound(AreaId area) {
        return OUTBOUND + area.value().replace(':', '-');
    }

    /**
     * Binding supplied by the receiver and retained in the original transfer.
     * @param id independently generated PostgreSQL profile identity
     * @param fingerprint exact installed authored world identity
     */
    record Profile(UUID id, String fingerprint) { }
}
