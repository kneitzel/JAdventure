package de.jadventure.client.view;

import com.google.protobuf.ByteString;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.ActorInspection;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.TerrainDelta;
import de.jadventure.facade.game.client.protocol.SceneDecoration;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisualEquipment;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static de.jadventure.client.view.PersonalViewState.Outcome.APPLIED;
import static de.jadventure.client.view.PersonalViewState.Outcome.IGNORED;
import static de.jadventure.client.view.PersonalViewState.Outcome.REBUILD;
import static de.jadventure.client.view.PersonalViewState.Outcome.WITHDRAWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify reconstruction and authority loss for the server's personal frame format.
 *
 * <p>Consume binary fixtures and generated deltas with malformed, missing or stale
 * bases. Rebuild must clear a view that can no longer be reconstructed. Released
 * actor details, equipment timing and decoration may not survive a withdrawal.</p>
 */
class PersonalViewStateTest {
    /** First test account's visit key. */
    private static final long WEST = 7;

    /**
     * Draw current terrain and separate personal memory, withdraw on a lost update and request a new baseline.
     * @throws Exception if a generated fixture cannot be read or decoded
     */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-227/C")
    void recoversFromMissingDeltaWithoutKeepingWithdrawnPrivateData() throws Exception {
        var client = new PersonalViewState();
        client.enter(WEST, 1);
        String wire = System.getProperty("jadventure.view.fixture");
        if (wire != null) {
            assertPackagedFrames(client, Path.of(wire));
        } else {
            assertSyntheticFrames(client);
        }
    }

    /**
     * Malformed terrain and actual transport withdrawal must clear the state without partial replacement.
     */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-227/E")
    void rejectsMalformedTerrainAndOverlappingOrStaleScope() {
        var client = new PersonalViewState();
        client.enter(WEST, 1);
        assertEquals(APPLIED, client.apply(baseline(WEST, 1)));
        var delta = TerrainDelta.newBuilder().setOrigin(0).setViewport(0).setEyeX(1.5).setEyeY(.5).setStrength(100)
                .setOwn(ViewWire.symbols(Map.of(0, (int) '.', 32, (int) '#')));
        var broken = Transport.newBuilder().setVisit(WEST).setRelease(1)
                .setUpdate(account(Play.newBuilder().setSequence(2).setBase(1).setTerrain(delta).build())).build();
        assertEquals(REBUILD, client.apply(broken));
        assertTrue(client.scene().isEmpty());
        assertEquals(0, client.frameRequest(3).getRequest().getPlay().getBase());
        assertEquals(APPLIED, client.apply(baseline(WEST, 3)));
        var stale = broken.toBuilder().setRelease(2).setWithdraw(0).build();
        assertEquals(IGNORED, client.apply(stale));
        assertTrue(client.scene().isPresent());
        assertEquals(WITHDRAWN, client.apply(stale.toBuilder().setRelease(1).build()));
        assertTrue(client.scene().isEmpty());
    }

    /** The replacement terrain layer drops revoked art and rejects artwork on a merely remembered cell. */
    @Test
    @Tag("JADV-249")
    void withdrawsDecorationsAndRejectsRememberedPlacements() {
        var client = new PersonalViewState();
        client.enter(WEST, 1);
        var source = baseline(WEST, 1);
        var play = source.getUpdate().getPlay().toBuilder();
        var decoration = SceneDecoration.newBuilder().setArtwork("door").setCell(1).build();
        var paint = play.getTerrain().toBuilder().addDecorations(decoration);
        assertEquals(APPLIED, client.apply(source.toBuilder().setUpdate(account(play.setTerrain(paint).build())).build()));
        assertEquals(List.of(decoration), client.scene().orElseThrow().terrain().decorations());

        var hide = TerrainDelta.newBuilder().setOrigin(0).setViewport(0).setEyeX(.5).setEyeY(.5).setStrength(100)
                .setHide(com.google.protobuf.ByteString.copyFrom(new byte[] {2}));
        var delta = Play.newBuilder().setSequence(2).setBase(1).setTerrain(hide);
        assertEquals(APPLIED, client.apply(source.toBuilder().setUpdate(account(delta.build())).build()));
        assertTrue(client.scene().orElseThrow().terrain().decorations().isEmpty());

        var invalid = delta.setSequence(3).setBase(2).setTerrain(hide.clearHide().addDecorations(decoration)).build();
        assertEquals(REBUILD, client.apply(source.toBuilder().setUpdate(account(invalid)).build()));
    }

    /** Frame failure and incomplete visibility revocation both withdraw the complete grant. */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-227/I")
    void recoversFromCorrelatedFrameErrorAndTerrainRevocationWithoutActorRemoval() {
        var client = new PersonalViewState();
        client.enter(WEST, 1);
        assertEquals(APPLIED, client.apply(baseline(WEST, 1)));
        var error = Transport.newBuilder().setVisit(WEST).setRelease(1).setResponse(
                Account.newBuilder().setOperation("error").setVersion(ViewWire.VERSION).setMessage("INVALID_REQUEST")).build();
        assertEquals(IGNORED, client.apply(error));
        assertTrue(client.scene().isPresent());
        assertEquals(REBUILD, client.applyFrameReply(error));
        assertTrue(client.scene().isEmpty());
        assertEquals(0, client.frameRequest(9).getRequest().getPlay().getBase());
        assertEquals(APPLIED, client.apply(baseline(WEST, 2)));

        var hide = TerrainDelta.newBuilder().setOrigin(0).setViewport(0).setEyeX(1.5).setEyeY(.5).setStrength(100)
                .setHide(ByteString.copyFrom(new byte[]{1}));
        var unmatched = Play.newBuilder().setSequence(3).setBase(2).setTerrain(hide).build();
        assertEquals(REBUILD, client.apply(error.toBuilder().setUpdate(account(unmatched)).build()));
        assertTrue(client.scene().isEmpty());
        assertEquals(0, client.frameRequest(10).getRequest().getPlay().getBase());

        var complete = baseline(WEST, 4);
        var withItem = complete.getUpdate().getPlay().toBuilder().addItems(VisibleItem.newBuilder()
                .setId("view-test").setType("SHIELD").setX(.5).setY(.5)).build();
        assertEquals(APPLIED, client.apply(complete.toBuilder().setUpdate(account(withItem)).build()));
        var danglingItem = unmatched.toBuilder().setSequence(5).setBase(4).addRemoved("actor:3").build();
        assertEquals(REBUILD, client.apply(error.toBuilder().setUpdate(account(danglingItem)).build()));
        assertTrue(client.scene().isEmpty());
    }

    /** Never expose boss or tactical state through an anonymous appearance or a non-NPC actor. */
    @Test
    @Tag("JADV-227")
    void grantsTacticalDetailsOnlyToAnIdentifiedNpc() {
        var client = new PersonalViewState();
        client.enter(WEST, 1);
        var boss = VisibleActor.newBuilder().setReference(33).setForm("npc").setName("Boss")
                .setX(1.5).setY(.5).setBossAttemptActive(true)
                .setInspection(ActorInspection.newBuilder().setAttackDecision("RANGE").setAttackRange(1)).build();
        var initial = baseline(WEST, 1);
        var allowed = initial.getUpdate().getPlay().toBuilder().addActors(boss).build();
        assertEquals(APPLIED, client.apply(initial.toBuilder().setUpdate(account(allowed)).build()));
        assertTrue(client.scene().orElseThrow().actors().get(33L).getBossAttemptActive());
        assertEquals("RANGE", client.scene().orElseThrow().actors().get(33L).getInspection().getAttackDecision());

        var anonymous = boss.toBuilder().clearReference().setObservation(34).clearName().clearInspection().build();
        var malformed = Play.newBuilder().setSequence(2).setBase(1).addRemoved("actor:33").addActors(anonymous).build();
        assertEquals(REBUILD, client.apply(initial.toBuilder().setUpdate(account(malformed)).build()));
        assertTrue(client.scene().isEmpty());
        var nonNpc = boss.toBuilder().setForm("player").clearBossAttemptActive().build();
        var refreshed = allowed.toBuilder().setSequence(3).setActors(1, nonNpc).build();
        assertEquals(REBUILD, client.apply(initial.toBuilder().setUpdate(account(refreshed)).build()));
        assertTrue(client.scene().isEmpty());
        var protectedOnly = ActorInspection.newBuilder().setAttackProtected(true);
        var falsePlayer = nonNpc.toBuilder().setInspection(protectedOnly).build();
        var anonymousNpc = anonymous.toBuilder().clearBossAttemptActive().setInspection(protectedOnly).build();
        var protectedPlayer = allowed.toBuilder().setSequence(4).setActors(1, falsePlayer).build();
        assertEquals(REBUILD, client.apply(initial.toBuilder().setUpdate(account(protectedPlayer)).build()));
        var protectedNpc = allowed.toBuilder().setSequence(5).setActors(1, anonymousNpc).build();
        assertEquals(REBUILD, client.apply(initial.toBuilder().setUpdate(account(protectedNpc)).build()));
    }

    /** A recognized floor alias survives malformed cosmetic detail. Equipment UUIDs remain private. */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-227/O")
    void acceptsFallbackFloorAndFencesForeignEquipmentIdentity() {
        var client = new PersonalViewState();
        client.enter(WEST, 1);
        var initial = baseline(WEST, 1);
        String identity = "154a97c4-107b-4827-8b84-e938d37e8a43";
        var equipment = VisualEquipment.newBuilder().setKind("MATERIAL").setModelForm("ROBE").addSlots("CHEST");
        var other = VisibleActor.newBuilder().setReference(33).setForm("player").setName("Visitor")
                .setVocation("MAGE").setX(1.5).setY(.5).addVisualEquipment(equipment).build();
        var floor = VisibleItem.newBuilder().setId("view-fallback").setType("MATERIAL")
                .setModelForm("unknown-definition").setGroundGrade(12).setX(.5).setY(.5).build();
        var allowed = initial.getUpdate().getPlay().toBuilder().addActors(other).addItems(floor).build();
        assertEquals(APPLIED, client.apply(initial.toBuilder().setUpdate(account(allowed)).build()));
        assertEquals(floor, client.scene().orElseThrow().items().get("view-fallback"));
        assertEquals("", client.scene().orElseThrow().actors().get(33L).getVisualEquipment(0).getId());

        var leaked = other.toBuilder().setVisualEquipment(0, equipment.setId(identity)).build();
        var rejected = Play.newBuilder().setSequence(2).setBase(1).addActors(leaked).build();
        assertEquals(REBUILD, client.apply(initial.toBuilder().setUpdate(account(rejected)).build()));
        assertTrue(client.scene().isEmpty());

        var anonymous = other.toBuilder().clearReference().setObservation(34).clearName().setForm("outline").build();
        var invalid = allowed.toBuilder().setSequence(3).setActors(1, anonymous).build();
        assertEquals(REBUILD, client.apply(initial.toBuilder().setUpdate(account(invalid)).build()));
    }

    /** Accept a species pose and an identified player's overlay, and reject malformed or withdrawn timing details. */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-232/U")
    void grantsConfirmedTimingOnlyAtItsAuthorizedDetail() {
        var client = new PersonalViewState();
        client.enter(WEST, 1);
        var source = baseline(WEST, 1);
        var dragon = VisibleActor.newBuilder().setForm("npc").setAnimal("dragon").setObservation(27)
                .setX(1.5).setY(.5).setAnimation("LANDING").setAnimationStartStep(20)
                .setElapsed(.10).setAnimationDuration(.20).build();
        var block = ActorGesture.newBuilder().setKind(ActorGesture.Kind.BLOCK).setStartStep(21)
                .setElapsed(.05).setDuration(.20).build();
        var player = VisibleActor.newBuilder().setForm("player").setName("West").setReference(3)
                .setX(.5).setY(.5).setAnimation("WALK").setAnimationStartStep(19).setElapsed(.15)
                .setGesture(block).build();
        var view = source.getUpdate().getPlay().toBuilder().setActors(0, player).addActors(dragon).setTick(22);
        assertEquals(APPLIED, client.apply(source.toBuilder().setUpdate(account(view.build())).build()));
        var confirmed = client.scene().orElseThrow();
        assertEquals(22, confirmed.tick());
        assertEquals(dragon, confirmed.actors().get(27L));
        assertEquals(block, confirmed.actors().get(3L).getGesture());

        var outline = dragon.toBuilder().setForm("outline").clearAnimal().build();
        assertEquals(REBUILD, client.apply(source.toBuilder().setUpdate(account(view.setSequence(2).setActors(1, outline)
                .build())).build()));
        assertTrue(client.scene().isEmpty());
        var anonymous = player.toBuilder().clearReference().setObservation(28).clearName().clearAnimation()
                .clearAnimationStartStep().clearElapsed().build();
        assertEquals(REBUILD, client.apply(source.toBuilder().setUpdate(account(view.setSequence(3).setActors(1, dragon)
                .setActors(0, anonymous).build())).build()));
        var malformed = dragon.toBuilder().setElapsed(Double.NaN).build();
        assertEquals(REBUILD, client.apply(source.toBuilder().setUpdate(account(view.setSequence(4).setActors(0, player)
                .setActors(1, malformed).build())).build()));
        assertEquals(REBUILD, client.apply(source.toBuilder().setUpdate(account(view.setSequence(5).setActors(1, dragon)
                .setActors(0, player.toBuilder().setGesture(block.toBuilder().setDuration(-1))).build())).build()));
    }

    /** Keep supplier geometry distinct and revoke it when the journal or the current actor grant changes. */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-236")
    void marksOnlyTheExactLivingQuestSupplierInTheCurrentScene() {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        var rootNode = new Node("test-quest-view");
        var renderer = new PersonalViewScene(rootNode, assets);
        var world = (Node) rootNode.getChild("personal-view");
        var rings = (Node) world.getChild("personal-quest-suppliers");
        var terrain = new PersonalViewState.Terrain(0, ViewWire.pair(5, 5), 1.5, 1.5,
                Map.of(0, (int) '.'), Map.of(0, (int) '.'));
        var player = VisibleActor.newBuilder().setReference(3).setOwn(true).setForm("player")
                .setName("Owner").setX(1.5).setY(1.5).build();
        var living = VisibleActor.newBuilder().setReference(41).setForm("npc")
                .setAnimation("IDLE").setName("Supplier").setX(2.5).setY(1.5).build();
        var outline = living.toBuilder().clearReference().setObservation(42).setForm("outline").clearName().build();
        var corpse = living.toBuilder().setReference(43).setCorpseAnimal("hare").setAnimation("DEFEATED").build();
        var down = living.toBuilder().setReference(44).setInspection(ActorInspection.newBuilder().setLifePercent(0)).build();
        var other = player.toBuilder().setOwn(false).setReference(45).setName("Other Player").build();
        var scene = new PersonalViewState.Scene(terrain, Map.of(3L, player, 41L, living, 42L, outline, 43L, corpse,
                44L, down, 45L, other), Map.of(), List.of(), 0);

        renderer.render(Optional.of(scene));
        renderer.select(living);
        renderer.markQuestSuppliers(Set.of(3L, 41L, 42L, 43L, 44L, 45L, 90L));
        assertEquals(1, rings.getQuantity());
        assertEquals(new Vector3f(2.5f, .052f, -1.5f), rings.getChild(0).getLocalTranslation());
        assertNotNull(world.getChild("selection"));
        assertNotNull(world.getChild("own-figure"));

        var moved = living.toBuilder().setY(2.5).build();
        renderer.render(Optional.of(new PersonalViewState.Scene(terrain, Map.of(3L, player, 41L, moved),
                Map.of(), List.of(), 0)));
        assertEquals(new Vector3f(2.5f, .052f, -2.5f), rings.getChild(0).getLocalTranslation());
        renderer.render(Optional.of(new PersonalViewState.Scene(terrain, Map.of(3L, player, 42L, outline),
                Map.of(), List.of(), 0)));
        assertEquals(0, rings.getQuantity());
        renderer.render(Optional.of(scene));
        renderer.markQuestSuppliers(Set.of());
        assertEquals(0, rings.getQuantity());
        assertNull(world.getChild("selection"));

        renderer.markQuestSuppliers(Set.of(41L));
        assertEquals(1, rings.getQuantity());
        renderer.render(Optional.empty());
        renderer.render(Optional.of(scene));
        assertEquals(0, rings.getQuantity());
    }

    /**
     * Replay deterministic server-produced frames with one original frame deliberately omitted.
     * @param client observation consumer
     * @param root isolated fixture directory
     * @throws IOException if a real generated server frame cannot be parsed
     */
    private void assertPackagedFrames(PersonalViewState client, Path root) throws IOException {
        var east = new PersonalViewState();
        east.enter(12, 1);
        assertEquals(APPLIED, client.apply(read(root, "west-baseline")));
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        var rootNode = new Node("test-view-root");
        var renderer = new PersonalViewScene(rootNode, assets);
        renderer.render(client.scene());
        var sceneNode = (Node) rootNode.getChild("personal-view");
        var ground = (Node) sceneNode.getChild("personal-terrain");
        var actors = (Node) sceneNode.getChild("personal-objects");
        assertEquals(1, ground.getQuantity());
        assertEquals(1, actors.getQuantity());
        assertNotNull(sceneNode.getChild("own-figure"));
        assertEquals(APPLIED, east.apply(read(root, "east-baseline")));
        assertTrue(client.scene().orElseThrow().items().isEmpty());
        assertEquals(1, east.scene().orElseThrow().items().size());
        assertEquals(IGNORED, client.apply(read(root, "east-baseline")));
        assertEquals(1, client.frameRequest(8).getRequest().getPlay().getBase());
        assertEquals(APPLIED, client.apply(read(root, "west-step")));
        assertEquals(32.5, client.scene().orElseThrow().terrain().eyeX());
        assertEquals(REBUILD, client.apply(read(root, "west-gap")));
        assertTrue(client.scene().isEmpty());
        renderer.render(client.scene());
        assertEquals(0, ground.getQuantity());
        assertEquals(0, actors.getQuantity());
        assertNull(sceneNode.getChild("own-figure"));
        assertTrue(renderer.targets(32.5, 3.5).isEmpty());
        assertEquals(9, client.frameRequest(9).getRequest().getRequest());
        assertEquals(0, client.frameRequest(9).getRequest().getPlay().getBase());
        assertEquals(IGNORED, client.apply(read(root, "west-lost")));
        assertEquals(APPLIED, client.apply(read(root, "west-rebuild")));
        assertEquals(IGNORED, client.apply(read(root, "west-baseline")));
        var scene = client.scene().orElseThrow();
        renderer.render(client.scene());
        assertEquals(1, ground.getQuantity());
        assertEquals(1, actors.getQuantity());
        var own = scene.actors().values().stream().filter(VisibleActor::getOwn).findFirst().orElseThrow();
        assertEquals("West", own.getName());
        assertEquals(32.5, own.getX());
        assertEquals(3.5, own.getY());
        assertTrue(renderer.targets(32.5, 3.5).isEmpty());
        assertTrue(renderer.targets(39.5, 3.5).isEmpty());
        int eastSide = ViewWire.pair(37, 3);
        assertFalse(scene.terrain().visible().containsKey(eastSide));
        assertEquals((int) '.', scene.terrain().remembered().get(eastSide));
        assertTrue(scene.actors().values().stream().noneMatch(actor -> "East".equals(actor.getName())));
        assertTrue(scene.items().isEmpty());

        var noGap = new PersonalViewState();
        noGap.enter(WEST, 1);
        assertEquals(APPLIED, noGap.apply(read(root, "west-baseline")));
        assertEquals(APPLIED, noGap.apply(read(root, "west-step")));
        assertEquals(APPLIED, noGap.apply(read(root, "west-lost")));
        assertEquals(1, noGap.scene().orElseThrow().items().size());
        renderer.render(noGap.scene());
        assertEquals(List.of("East"), renderer.targets(39.5, 3.5).stream().map(VisibleActor::getName).toList());
        assertEquals(APPLIED, noGap.apply(read(root, "west-gap")));
        renderer.render(noGap.scene());
        assertTrue(renderer.targets(39.5, 3.5).isEmpty());
        assertEquals(scene, noGap.scene().orElseThrow());
    }

    /**
     * Check the same loss semantics in a normal client-module build without staging server artifacts.
     * @param client observation consumer
     */
    private void assertSyntheticFrames(PersonalViewState client) {
        assertEquals(APPLIED, client.apply(baseline(WEST, 1)));
        assertEquals(1, client.frameRequest(2).getRequest().getPlay().getBase());
        assertEquals(IGNORED, client.apply(baseline(12, 99)));
        var gap = Transport.newBuilder().setVisit(WEST).setRelease(1).setUpdate(account(
                Play.newBuilder().setSequence(3).setBase(2).build())).build();
        assertEquals(REBUILD, client.apply(gap));
        assertTrue(client.scene().isEmpty());
        assertEquals(0, client.frameRequest(4).getRequest().getPlay().getBase());
        assertEquals(IGNORED, client.apply(baseline(WEST, 2)));
        assertEquals(APPLIED, client.apply(baseline(WEST, 4)));
        assertEquals(4, client.frameRequest(5).getRequest().getPlay().getBase());
    }

    /**
     * Parse one actual generated transport.
     * @param root isolated fixture directory
     * @param name frame filename stem
     * @return decoded transport
     * @throws IOException if a generated frame cannot be read
     */
    private Transport read(Path root, String name) throws IOException {
        return Transport.parseFrom(Files.readAllBytes(root.resolve(name + ".bin")));
    }

    /**
     * Construct a complete, small generated baseline for unit checks.
     * @param visit admission scope
     * @param sequence account view sequence
     * @return complete allowed frame
     */
    private Transport baseline(long visit, long sequence) {
        var terrain = TerrainDelta.newBuilder().setExtent(ViewWire.pair(3, 3)).setOrigin(0).setViewport(0)
                .setEyeX(.5).setEyeY(.5).setStrength(100)
                .setOwn(ViewWire.symbols(Map.of(0, (int) '.', 1, (int) '#')))
                .setRecalled(ViewWire.symbols(Map.of(96, (int) '~')));
        var frame = Play.newBuilder().setSequence(sequence).setTerrain(terrain)
                .addActors(VisibleActor.newBuilder().setReference(3).setName("West").setX(.5).setY(.5)).build();
        return Transport.newBuilder().setVisit(visit).setRelease(1).setUpdate(account(frame)).build();
    }

    /**
     * Wrap one complete local view payload.
     * @param play generated view fields
     * @return account update
     */
    private Account account(Play play) {
        return Account.newBuilder().setVersion(ViewWire.VERSION).setOperation(ViewWire.OPERATION).setPlay(play).build();
    }
}
