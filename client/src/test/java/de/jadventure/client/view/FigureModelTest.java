package de.jadventure.client.view;

import com.jme3.asset.AssetKey;
import com.jme3.asset.AssetLoadException;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.shape.Box;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import de.jadventure.facade.game.client.protocol.VisualEquipment;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify that the desktop figure catalogue preserves cosmetic and ownership distinctions.
 *
 * <p>Construct figures and items using packaged unshaded materials. Check behavior
 * when an optional asset or form is absent, when selected equipment changes,
 * and when a two-handed held appearance is posed. The test only inspects the
 * rendered scene graph and does not start a native window.</p>
 */
@Tag("JADV-232")
@Tag("JADV-232/S")
final class FigureModelTest {
    /** Stable synthetic blade identity and no linked actor identifier. */
    private static final String DAGGER = "00000000-0000-0000-0000-000000000063";
    /** Stable synthetic staff identity on a different physical piece. */
    private static final String STAFF = "00000000-0000-0000-0000-000000000064";
    /** Stable synthetic robe identity. */
    private static final String ROBE = "00000000-0000-0000-0000-000000000065";

    /** Four recognized bodies remain distinguishable in the roster preview and in the world. */
    @Test
    void showsTheSameFourBodiesInPreviewAndSceneAndFallsBackForUnknownForms() {
        var assets = assets();
        var widths = new HashSet<Float>();
        for (String race : List.of("human", "orc")) {
            for (String body : List.of("male", "female")) {
                var portrait = FigureModel.preview(assets, race, body, "");
                var observed = FigureModel.observed(assets, actor(race, body, "").build());
                assertEquals(torsoWidth(portrait), torsoWidth(observed));
                widths.add(torsoWidth(portrait));
                assertEquals("orc".equals(race), portrait.getChild("tusk") != null);
                assertEquals("orc".equals(race), observed.getChild("tusk") != null);
                assertEquals("female".equals(body), portrait.getChild("braid") != null);
                assertEquals("female".equals(body), observed.getChild("braid") != null);
            }
        }
        assertEquals(4, widths.size());
        var fallback = FigureModel.preview(assets, "unknown-race", "broken-body", "unknown-class");
        var baseline = FigureModel.preview(assets, "human", "male");
        assertEquals(torsoWidth(baseline), torsoWidth(fallback));
        assertEquals(paint(baseline, "torso"), paint(fallback, "torso"));
        assertNull(fallback.getChild("braid"));
        assertNull(fallback.getChild("tusk"));
    }

    /** Test one stable class feature for each registered class while equipping and removing a robe. */
    @Test
    void classGeometryPersistsThroughAnExactEquipmentChange() {
        var assets = assets();
        var marks = Map.of("warrior", "warrior-shoulder", "mage", "mage-collar", "priest", "priest-stole",
                "rogue", "rogue-sash", "paladin", "paladin-sun");
        for (var entry : marks.entrySet()) {
            var actor = actor("orc", "female", entry.getKey());
            var bare = FigureModel.observed(assets, actor.build());
            var dressed = FigureModel.observed(assets, actor.addVisualEquipment(gear(ROBE, "MATERIAL", "ROBE", "CHEST")).build());
            var preview = FigureModel.preview(assets, "orc", "female", entry.getKey());
            String mark = entry.getValue();
            assertNotNull(preview.getChild(mark));
            assertNotNull(bare.getChild(mark));
            assertNotNull(dressed.getChild(mark));
            assertEquals(bare.getChild(mark).getLocalTranslation(), dressed.getChild(mark).getLocalTranslation());
            assertEquals(torsoWidth(bare), torsoWidth(dressed));
            assertNotNull(dressed.getChild("braid"));
            assertEquals(ROBE, dressed.getChild("equipment-CHEST").getUserData("piece-id"));
            assertNotNull(dressed.getChild("robe"));
        }
        var anonymous = actor("orc", "female", "warrior").clearReference().setObservation(4)
                .addVisualEquipment(gear(ROBE, "MATERIAL", "ROBE", "CHEST")).build();
        var withheld = FigureModel.observed(assets, anonymous);
        assertNull(withheld.getChild("warrior-shoulder"));
        assertNull(withheld.getChild("robe"));
    }

    /** Each known released ground form draws its characteristic geometry. */
    @Test
    void rendersTheTenGroundFormsAndRetainsTheGenericBaseForBadMetadata() {
        var assets = assets();
        var cases = List.of(
                new Form("SWORD", "DAGGER", "dagger-blade"), new Form("SWORD", "MACE", "mace-head"),
                new Form("TWO_HANDED", "SHORTBOW", "bow-string"), new Form("TWO_HANDED", "STAFF", "staff-tip"),
                new Form("SWORD", "WAND", "wand-bead"), new Form("MATERIAL", "PLAIN_KEY", "plain-key-bow"),
                new Form("MATERIAL", "ORNATE_KEY", "ornate-key-bow"), new Form("MATERIAL", "BOOTS", "boot-cuff"),
                new Form("MATERIAL", "CLOAK", "travel-cloak"), new Form("MATERIAL", "ROBE", "robe"));
        for (var item : cases) {
            var rendered = FigureModel.piece(assets, ground(item.kind(), item.form(), 0));
            assertNotNull(rendered.getChild(item.part()), item.form());
            assertNull(rendered.getChild("bundle"), item.form());
        }
        var unknown = FigureModel.piece(assets, ground("MATERIAL", "missing-asset", 6));
        assertNotNull(unknown.getChild("bundle"));
        assertNull(unknown.getChild("quality-detail"));
        var wrongKind = FigureModel.piece(assets, ground("SWORD", "ROBE", 6));
        assertNotNull(wrongKind.getChild("blade"));
        assertNull(wrongKind.getChild("robe"));
        assertNull(wrongKind.getChild("quality-detail"));
        assertNotNull(FigureModel.piece(assets, "SHIELD").getChild("shield"));
    }

    /** Check one handed and paired grip attachment across all body variants and two independent poses. */
    @Test
    void bindsTwoHandedEquipmentToBothPalmsAndRetainsTheOwnerPieceThroughAnimation() {
        var assets = assets();
        for (String race : List.of("human", "orc")) {
            for (String body : List.of("male", "female")) {
                var actor = actor(race, body, "ROGUE");
                var main = FigureModel.observed(assets, actor.addVisualEquipment(gear(DAGGER, "SWORD", "DAGGER", "MAIN")).build());
                var matching = main.getChild("right-arm").getName();
                var equipped = main.getChild("equipment-MAIN");
                assertEquals(DAGGER, equipped.getUserData("piece-id"));
                assertEquals(matching, equipped.getParent().getName());
                var pairAppearance = actor.clearVisualEquipment().addVisualEquipment(gear(STAFF, "TWO_HANDED", "STAFF", "MAIN", "OFF")).build();
                var pair = FigureModel.observed(assets, pairAppearance);
                assertEquals(torsoWidth(main), torsoWidth(pair));
                assertNull(pair.getChild("equipment-OFF"));
                assertNull(pair.getChild("equipment-MAIN"));
                assertEquals(STAFF, pair.getChild("equipment-MAIN-OFF").getUserData("piece-id"));
                assertGrip(pair);
                FigureModel.animate(pair, "WALK", .31f, .53f);
                assertGrip(pair);
                assertEquals(STAFF, pair.getChild("equipment-MAIN-OFF").getUserData("piece-id"));
                assertNotNull(pair.getChild("rogue-sash"));
                var off = actor.clearVisualEquipment().addVisualEquipment(gear(DAGGER, "OFF_HAND_BLADE", "DAGGER", "OFF"))
                        .setOwn(false).build();
                var observed = FigureModel.observed(assets, off).getChild("equipment-OFF");
                assertEquals("left-arm", observed.getParent().getName());
                assertNull(observed.getUserData("piece-id"));
            }
        }
    }

    /** Both visible spans connect the bow limbs to the actual other palm during animation. */
    @Test
    void joinsTheShortBowStringToBothTiesAndTheSupportingPalm() {
        var assets = assets();
        for (String race : List.of("human", "orc")) {
            for (String body : List.of("male", "female")) {
                var equipped = FigureModel.observed(assets, actor(race, body, "ROGUE")
                        .addVisualEquipment(gear(STAFF, "TWO_HANDED", "SHORTBOW", "MAIN", "OFF")).build());
                assertBowContact(equipped);
                FigureModel.animate(equipped, "RUN", .53f, .35f);
                assertBowContact(equipped);
                assertEquals(STAFF, equipped.getChild("equipment-MAIN-OFF").getUserData("piece-id"));
            }
        }
    }

    /** Distinguish worn chest, back and foot geometry through the exact named body frames. */
    @Test
    void equipsThreeClothingKindsOnTheirActualBodyAttachments() {
        var assets = assets();
        var dressed = FigureModel.observed(assets, actor("human", "female", "PRIEST")
                .addVisualEquipment(gear(ROBE, "MATERIAL", "ROBE", "CHEST"))
                .addVisualEquipment(gear(DAGGER, "MATERIAL", "CLOAK", "BACK"))
                .addVisualEquipment(gear(STAFF, "MATERIAL", "BOOTS", "FEET")).build());
        var front = dressed.getChild("equipment-CHEST");
        var back = dressed.getChild("equipment-BACK");
        assertTrue(front.getLocalTranslation().z > 0);
        assertTrue(back.getLocalTranslation().z < 0);
        assertEquals(ROBE, front.getUserData("piece-id"));
        assertEquals(DAGGER, back.getUserData("piece-id"));
        assertNotNull(((Node) front).getChild("robe"));
        assertNotNull(((Node) back).getChild("travel-cloak"));
        for (String name : List.of("left-leg", "right-leg")) {
            var leg = (Node) dressed.getChild(name);
            var footwear = (Node) leg.getChild("equipment-FEET");
            assertTrue(footwear.getLocalTranslation().y < 0);
            assertNotNull(footwear.getChild("boot-cuff"));
            assertEquals("right-leg".equals(name) ? STAFF : null, footwear.getUserData("piece-id"));
        }
    }

    /** Every confirmed tier changes the details while the base mesh and physical metadata hold steady. */
    @Test
    void onlyReleasedGradesChangeTheDaggerAndRobeDetails() {
        var assets = assets();
        for (var form : List.of(new Form("SWORD", "DAGGER", "dagger-blade"), new Form("MATERIAL", "ROBE", "robe"))) {
            var base = FigureModel.piece(assets, ground(form.kind(), form.form(), 0));
            assertNull(base.getChild("quality-detail"));
            var originalPaint = paint(base, form.part()).clone();
            var colors = new HashSet<ColorRGBA>();
            for (int grade = 1; grade <= 6; grade++) {
                var confirmed = ground(form.kind(), form.form(), grade);
                var changed = FigureModel.piece(assets, confirmed);
                var detail = (Node) changed.getChild("quality-detail");
                assertEquals(grade, detail.getQuantity());
                colors.add(paint(detail, detail.getChild(0).getName()));
                assertEquals(originalPaint, paint(changed, form.part()));
                assertEquals(base.getChild(form.part()).getLocalScale(), changed.getChild(form.part()).getLocalScale());
                assertEquals(base.getChild(form.part()).getLocalTranslation(), changed.getChild(form.part()).getLocalTranslation());
                assertEquals("view-probe", confirmed.getId());
                assertEquals(grade, confirmed.getGroundGrade());
            }
            assertEquals(6, colors.size());
            assertNull(FigureModel.piece(assets, ground(form.kind(), form.form(), 7)).getChild("quality-detail"));
            assertNotNull(FigureModel.piece(assets, ground(form.kind(), form.form(), 7)).getChild(form.part()));
        }
    }

    /** A broken optional material load leaves the complete base and discards all partial details. */
    @Test
    void keepsTheBaseMeshWhenAnOptionalDetailCannotBeLoaded() {
        var assets = new FailingDetailAssets();
        var simple = FigureModel.piece(assets, ground("SWORD", "DAGGER", 0));
        int baseReads = assets.reads;
        assets.failAfter = assets.reads + baseReads + 1;
        var fallback = FigureModel.piece(assets, ground("SWORD", "DAGGER", 5));
        assertEquals(assets.failAfter + 1, assets.reads);
        assertNotNull(fallback.getChild("dagger-blade"));
        assertEquals(simple.getChild("dagger-blade").getLocalTranslation(),
                fallback.getChild("dagger-blade").getLocalTranslation());
        assertNull(fallback.getChild("quality-detail"));
        assertNull(fallback.getChild("grip-wrap"));
    }

    /** A local recolor touches just the selected spatial material. */
    @Test
    void applyingOneMaterialChangeDoesNotMutateOtherGeometryOrAReleasedPiece() {
        var assets = assets();
        var confirmed = actor("orc", "female", "MAGE")
                .addVisualEquipment(gear(DAGGER, "SWORD", "DAGGER", "MAIN").setGrade(4)).build();
        var original = FigureModel.observed(assets, confirmed);
        var local = FigureModel.observed(assets, confirmed);
        var sharedBefore = paint(original, "torso").clone();
        var bladeBefore = paint(local, "dagger-blade").clone();
        paint(local, "torso").set(.7f, .3f, .45f, 1);
        assertEquals(sharedBefore, paint(original, "torso"));
        assertNotEquals(sharedBefore, paint(local, "torso"));
        assertEquals(bladeBefore, paint(local, "dagger-blade"));
        assertEquals(DAGGER, local.getChild("equipment-MAIN").getUserData("piece-id"));
        assertEquals(DAGGER, confirmed.getVisualEquipment(0).getId());
        assertEquals(4, confirmed.getVisualEquipment(0).getGrade());
        assertEquals(torsoWidth(original), torsoWidth(local));
    }

    /**
     * Compare the gear node and second grip to the world transforms of both palms.
     * @param figure individually identified actor with a paired item
     */
    private static void assertGrip(Node figure) {
        figure.updateGeometricState();
        var main = (Node) figure.getChild("right-arm");
        var off = (Node) figure.getChild("left-arm");
        var gear = (Node) figure.getChild("equipment-MAIN-OFF");
        Vector3f mainPalm = main.getChild("hand").getWorldTranslation();
        Vector3f otherPalm = off.getChild("hand").getWorldTranslation();
        assertEquals(0, mainPalm.distance(gear.getWorldTranslation()), .0001);
        assertEquals(0, otherPalm.distance(gear.getChild("support-grip").getWorldTranslation()), .0001);
    }

    /**
     * Compare the actual rendered string endpoints with the bow ties and both released grip contacts.
     * @param figure currently posed bow wielder
     */
    private static void assertBowContact(Node figure) {
        figure.updateGeometricState();
        var bow = (Node) figure.getChild("equipment-MAIN-OFF");
        var main = (Node) figure.getChild("right-arm");
        var off = (Node) figure.getChild("left-arm");
        assertEquals(0, main.getChild("hand").getWorldTranslation().distance(bow.getChild("bow-grip").getWorldTranslation()), .0001);
        Vector3f draw = off.getChild("hand").getWorldTranslation();
        for (String name : List.of("lower", "upper")) {
            var strand = bow.getChild("bow-span-" + name);
            Vector3f tie = bow.getChild("bow-tie-" + name).getWorldTranslation();
            assertEquals(0, strand.localToWorld(new Vector3f(0, -.5f, 0), null).distance(tie), .0001);
            assertEquals(0, strand.localToWorld(new Vector3f(0, .5f, 0), null).distance(draw), .0001);
        }
        assertNull(bow.getChild("support-grip"));
    }

    /**
     * Read the half-width of the humanoid torso in model coordinates.
     * @param figure preview or scene humanoid
     * @return half-width of the released body form
     */
    private static float torsoWidth(Node figure) {
        return ((Box) ((Geometry) figure.getChild("torso")).getMesh()).getXExtent();
    }

    /**
     * Obtain the actual runtime material value for a named visible part.
     * @param root geometry container
     * @param part named renderable
     * @return current unshaded color
     */
    private static ColorRGBA paint(Node root, String part) {
        var geometry = (Geometry) root.getChild(part);
        return (ColorRGBA) geometry.getMaterial().getParam("Color").getValue();
    }

    /**
     * Construct one personally identified actor with a chosen owner appearance.
     * @param race released race
     * @param body released body variant
     * @param vocation released class
     * @return editable generated fixture
     */
    private static VisibleActor.Builder actor(String race, String body, String vocation) {
        return VisibleActor.newBuilder().setReference(63).setName("Probe").setForm("player").setOwn(true)
                .setX(2.5).setY(4.5).setHeading(.8).setRace(race).setBody(body).setVocation(vocation);
    }

    /**
     * Construct one exact projected equipment piece and its asserted attachments.
     * @param id owner-only exact piece identity
     * @param kind authorized base category
     * @param form approved cosmetic detail family
     * @param slots authorized attachment positions
     * @return editable generated appearance
     */
    private static VisualEquipment.Builder gear(String id, String kind, String form, String... slots) {
        return VisualEquipment.newBuilder().setId(id).setKind(kind).setModelForm(form).addAllSlots(List.of(slots));
    }

    /**
     * Construct the current personally released loose item data.
     * @param kind authorized base category
     * @param form approved cosmetic detail or invalid test selector
     * @param grade confirmed grade or zero when absent
     * @return immutable generated appearance
     */
    private static VisibleItem ground(String kind, String form, int grade) {
        var item = VisibleItem.newBuilder().setId("view-probe").setType(kind).setModelForm(form);
        return grade == 0 ? item.build() : item.setGroundGrade(grade).build();
    }

    /** {@return an isolated asset manager using only current runtime classpath materials} */
    private static DesktopAssetManager assets() {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        return assets;
    }

    /** Model material fixture which succeeds for the whole base then fails during decoration. */
    private static final class FailingDetailAssets extends DesktopAssetManager {
        /** Material reads observed since creation. */
        private int reads;
        /** Successful reads allowed before returning a simulated corrupt material. */
        private int failAfter = Integer.MAX_VALUE;

        /** Register the same loaders used by the normal scene fixture. */
        private FailingDetailAssets() {
            super(false);
            registerLocator("/", ClasspathLocator.class);
            registerLoader(J3MLoader.class, "j3md");
        }

        /** {@inheritDoc} */
        @Override
        public <T> T loadAsset(AssetKey<T> key) {
            if ("Common/MatDefs/Misc/Unshaded.j3md".equals(key.getName()) && ++reads > failAfter) {
                throw new AssetLoadException("Synthetic unreadable decoration material");
            }
            return super.loadAsset(key);
        }
    }

    /**
     * One named catalogue entry and its distinctive geometry.
     * @param kind confirmed base category
     * @param form released cosmetic family
     * @param part distinctive child name of the family
     */
    private record Form(String kind, String form, String part) { }
}
