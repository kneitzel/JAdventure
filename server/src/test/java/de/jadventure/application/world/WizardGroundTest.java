package de.jadventure.application.world;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGroundView;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static de.jadventure.facade.game.client.protocol.WizardGround.Action.CANCEL;
import static de.jadventure.facade.game.client.protocol.WizardGround.Action.CONFIRM;
import static de.jadventure.facade.game.client.protocol.WizardGround.Action.PREPARE_CHANGE;
import static de.jadventure.facade.game.client.protocol.WizardGround.Action.PREPARE_CREATE;
import static de.jadventure.facade.game.client.protocol.WizardGround.Action.PREPARE_MOVE;
import static de.jadventure.facade.game.client.protocol.WizardGround.Action.PREPARE_REMOVE;
import static de.jadventure.facade.game.client.protocol.WizardGround.Action.RECEIPT;
import static de.jadventure.facade.game.client.protocol.WizardGround.Action.REGION;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify live administrative ground changes against two saved runs of one map.
 *
 * <p>Check that confirmed changes affect only the targeted instance and produce neither experience nor loot. Stale area
 * observations and protected pieces cannot become authority for a new proposal.</p>
 */
class WizardGroundTest {
    /** Stable address of the synthetic test map. */
    private static final String MAP = "map:wizard-ground";
    /** Large legal stack to exercise exact inspection quantities. */
    private static final ItemTemplate BEADS = new ItemTemplate("wizard-beads", "Beads", ItemTemplate.Kind.MATERIAL,
            "4294967297/4294967297", 1);
    /** Second template with a distinct type and name. */
    private static final ItemTemplate SHIELD = new ItemTemplate("wizard-shield", "Shield", ItemTemplate.Kind.SHIELD, "");
    /** The same authenticated account is used again after reopening. */
    private static final UUID OPERATOR = UUID.fromString("be67a295-575b-49dd-a8b5-c24e3190d954");
    /** Isolated persisted maps, instances and receipts. */
    @TempDir
    Path directory;

    /**
     * Exercise create, move, change and administrative removal across process-style reopenings.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/F")
    void persistsOnlyTheExactInstancesGroundChangesWithoutLootOrExperience() throws IOException {
        var realm = new Realm(directory);
        seed(realm);
        Instance first = realm.worlds.createInstance(MAP);
        Instance second = realm.worlds.createInstance(MAP);
        var sentinel = new ItemPiece(SHIELD);
        second.dropPiece(new Map.Cell(2, 1), sentinel);
        realm.persistence.save(first);
        realm.persistence.save(second);
        Path mapFile = directory.resolve("map~wizard-ground.json");
        byte[] mapBefore = Files.readAllBytes(mapFile);
        byte[] secondBefore = Files.readAllBytes(directory.resolve("instance~" + second.instanceId() + ".json"));
        Visit firstVisit = realm.visit("Erin", first);
        Visit secondVisit = realm.visit("Oren", second);
        var firstView = region(realm, firstVisit);
        var secondView = region(realm, secondVisit);
        assertTrue(firstView.getObjectsList().isEmpty());
        assertEquals(sentinel.pieceId().toString(), secondView.getObjects(0).getId());
        assertEquals('#', firstView.getRows(4).charAt(4));

        var create = request(PREPARE_CREATE, firstView).setTemplate(BEADS.id()).setX(2).setY(2).build();
        var created = change(realm, firstVisit, create).getProposal();
        assertNotEquals(sentinel.pieceId().toString(), created.getTarget());
        firstView = region(realm, firstVisit);
        var piece = firstView.getObjects(0);
        assertEquals(created.getTarget(), piece.getId());
        assertEquals(piece.getId(), piece.getPieceId());
        assertEquals("4294967297", piece.getUnits());
        assertEquals(BEADS.id(), piece.getTemplate());

        var move = request(PREPARE_MOVE, firstView).setTarget(piece.getId()).setX(3).setY(2).build();
        change(realm, firstVisit, move);
        firstView = region(realm, firstVisit);
        var change = request(PREPARE_CHANGE, firstView).setTarget(piece.getId()).setTemplate(SHIELD.id()).build();
        var changed = change(realm, firstVisit, change);

        var reopened = new Realm(directory);
        Instance restored = reopened.persistence.load("instance/" + first.instanceId());
        Visit restoredVisit = reopened.visit("Erin", restored);
        var restoredView = region(reopened, restoredVisit);
        var persisted = restoredView.getObjects(0);
        assertEquals(piece.getId(), persisted.getId());
        assertEquals(3, persisted.getX());
        assertEquals(2, persisted.getY());
        assertEquals(SHIELD.id(), persisted.getTemplate());
        assertEquals(changed, receipt(reopened, restoredVisit, changed));

        var beforeInbox = reopened.rewards.inbox(restoredVisit, Instant.now());
        var remove = request(PREPARE_REMOVE, restoredView).setTarget(piece.getId()).build();
        var removed = change(reopened, restoredVisit, remove);
        assertTrue(region(reopened, restoredVisit).getObjectsList().isEmpty());
        assertEquals(beforeInbox, reopened.rewards.inbox(restoredVisit, Instant.now()));
        assertEquals(0, beforeInbox.experience());
        assertTrue(beforeInbox.openClaims().isEmpty());

        var finalRealm = new Realm(directory);
        Instance finalArea = finalRealm.persistence.load("instance/" + first.instanceId());
        Visit finalVisit = finalRealm.visit("Erin", finalArea);
        assertTrue(region(finalRealm, finalVisit).getObjectsList().isEmpty());
        assertEquals(removed, receipt(finalRealm, finalVisit, removed));
        assertEquals(beforeInbox, finalRealm.rewards.inbox(finalVisit, Instant.now()));
        assertEquals(secondView, region(realm, secondVisit));
        assertArrayEquals(secondBefore, Files.readAllBytes(directory.resolve("instance~" + second.instanceId() + ".json")));
        assertArrayEquals(mapBefore, Files.readAllBytes(mapFile));
    }

    /**
     * Reject stale cameras, foreign areas, owned pieces and previews prepared through another operation.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/F")
    void fencesStaleAreaAndRouteWitnessesAndKeepsProtectedPiecesPrivate() throws IOException {
        var realm = new Realm(directory);
        seed(realm);
        Instance first = realm.worlds.createInstance(MAP);
        Instance second = realm.worlds.createInstance(MAP);
        var protectedPiece = new ItemPiece(SHIELD);
        first.dropPiece(new Map.Cell(2, 1), protectedPiece, "player:oren", Instant.now());
        Visit home = realm.visit("Erin", first);
        Visit away = realm.visit("Oren", second);
        var view = region(realm, home);
        assertTrue(view.getObjectsList().isEmpty());
        var protectedRemoval = request(PREPARE_REMOVE, view).setTarget(protectedPiece.pieceId().toString()).build();
        assertThrows(IllegalArgumentException.class, () -> realm.wizard.executeGround(home, OPERATOR, protectedRemoval, null));
        var create = request(PREPARE_CREATE, view).setTemplate(BEADS.id()).setX(2).setY(2).build();
        assertThrows(IllegalArgumentException.class, () -> realm.wizard.executeGround(away, OPERATOR, create, null));

        var preview = realm.wizard.executeGround(home, OPERATOR, create, null);
        String id = preview.content().getProposal().getId();
        var legacyConfirm = Struct.newBuilder().putFields("action", string("confirm")).putFields("proposal", string(id)).build();
        assertThrows(IllegalArgumentException.class, () -> realm.wizard.execute(home, OPERATOR, legacyConfirm, preview.draft()));
        var confirm = request(CONFIRM, view).clearRevision().setProposal(id).build();
        var exited = realm.wizard.executeGround(home, OPERATOR, WizardGround.newBuilder().setAction(CANCEL).build(), preview.draft());
        assertEquals("WIZARD_CANCELLED", exited.status());
        assertThrows(IllegalArgumentException.class, () -> realm.wizard.executeGround(home, OPERATOR, confirm, exited.draft()));
        var committed = change(realm, home, create);
        assertThrows(IllegalArgumentException.class, () -> realm.wizard.executeGround(home, OPERATOR, create, null));
        var foreignReceipt = WizardGround.newBuilder().setAction(RECEIPT).setArea(view.getArea())
                .setProposal(committed.getProposal().getId()).build();
        assertThrows(IllegalArgumentException.class,
                () -> realm.wizard.executeGround(home, UUID.randomUUID(), foreignReceipt, null));
        assertTrue(first.drops().stream().anyMatch(drop -> drop.piece().pieceId().equals(protectedPiece.pieceId())));
        assertTrue(realm.visits.leave(home));
        assertThrows(IllegalStateException.class, () -> region(realm, home));
    }

    /**
     * Write a map with a blocking gate and two ordinary templates.
     * @param realm isolated server fixture
     * @throws IOException if writing test input fails
     */
    private static void seed(Realm realm) throws IOException {
        realm.persistence.save(new Map("wizard-ground", 6, 6, new Map.Cell(1, 1),
                java.util.Map.of("gate", new Map.Cell(4, 4))));
        realm.persistence.save(BEADS);
        realm.persistence.save(SHIELD);
    }

    /**
     * Obtain the authorized camera view at map origin for one current visit.
     * @param realm isolated server fixture
     * @param visit current authorized visit
     * @return bounded projection
     * @throws IOException if the current area cannot be read
     */
    private static WizardGroundView region(Realm realm, Visit visit) throws IOException {
        return realm.wizard.executeGround(visit, OPERATOR, WizardGround.newBuilder().setAction(REGION).build(), null).content();
    }

    /**
     * Prepare an action against its exact previously observed area revision.
     * @param action checked desktop action
     * @param view current camera projection
     * @return request builder
     */
    private static WizardGround.Builder request(WizardGround.Action action, WizardGroundView view) {
        return WizardGround.newBuilder().setAction(action).setArea(view.getArea()).setRevision(view.getRevision());
    }

    /**
     * Prepare and explicitly confirm one ground change.
     * @param realm isolated server fixture
     * @param visit current authorized visit
     * @param action checked witnessed operation
     * @return confirmed original receipt
     * @throws IOException if the effect cannot be committed
     */
    private static WizardGroundView change(Realm realm, Visit visit, WizardGround action) throws IOException {
        var pending = realm.wizard.executeGround(visit, OPERATOR, action, null);
        assertEquals("WIZARD_CONFIRM_REQUIRED", pending.status());
        var confirm = WizardGround.newBuilder().setAction(CONFIRM).setArea(action.getArea())
                .setProposal(pending.content().getProposal().getId()).build();
        var applied = realm.wizard.executeGround(visit, OPERATOR, confirm, pending.draft());
        assertEquals("WIZARD_APPLIED", applied.status());
        return applied.content();
    }

    /**
     * Read the original receipt through the typed route after a restart.
     * @param realm reopened server fixture
     * @param visit current authorized visit
     * @param expected original receipt scope and identity
     * @return persisted original receipt
     * @throws IOException if receipt cannot be read
     */
    private static WizardGroundView receipt(Realm realm, Visit visit, WizardGroundView expected) throws IOException {
        var request = WizardGround.newBuilder().setAction(RECEIPT).setArea(expected.getArea())
                .setProposal(expected.getProposal().getId()).build();
        return realm.wizard.executeGround(visit, OPERATOR, request, null).content();
    }

    /**
     * Encode one field of a legacy command for the channel separation check.
     * @param value exact field value
     * @return protobuf string
     */
    private static Value string(String value) {
        return Value.newBuilder().setStringValue(value).build();
    }

    /** Disposable server assembly that can be reopened over the same store. */
    private static final class Realm {
        /** Authoritative local store. */
        private final Persistence persistence;
        /** Independent live areas. */
        private final WorldMaps worlds;
        /** Current controlled visits. */
        private final PlayerVisits visits;
        /** Real reward bookings and private inbox. */
        private final RewardService rewards;
        /** Typed and legacy wizard operation entry point. */
        private final WizardTools wizard;

        /**
         * Start a fresh set of services for a persisted directory.
         * @param directory exact local store path
         */
        private Realm(Path directory) {
            persistence = new Persistence(new JsonAttributeStore(directory));
            var objects = new ObjectManagement(persistence);
            worlds = new WorldMaps(objects);
            visits = new PlayerVisits(objects, worlds);
            rewards = new RewardService(visits, persistence, new PossessionService(visits, persistence));
            wizard = new WizardTools(visits, persistence, worlds, new CombatService(visits, rewards));
        }

        /**
         * Admit a named character into an exact managed instance.
         * @param name test character display name
         * @param instance selected area identity
         * @return current authorized visit
         * @throws IOException if admission cannot resolve its area
         */
        private Visit visit(String name, Instance instance) throws IOException {
            return visits.enter(new Player(name, new Inventory(List.of())), new AreaId("instance:" + instance.instanceId()), "start");
        }
    }
}
