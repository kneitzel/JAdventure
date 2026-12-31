package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.font.BitmapText;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.NullRenderer;
import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.client.DesktopPreferences.Dock;
import de.jadventure.client.DesktopPreferences.Profile;
import de.jadventure.client.DesktopPreferences.Shortcut;
import de.jadventure.client.DesktopPreferences.Tool;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CarryingOrder;
import de.jadventure.facade.game.client.protocol.CarryingState;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.HeldPiece;
import de.jadventure.facade.game.client.protocol.PersonalEffect;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

import static de.jadventure.client.CarryingAccountProbe.action;
import static de.jadventure.client.CarryingAccountProbe.enter;
import static de.jadventure.client.CarryingAccountProbe.inventory;
import static de.jadventure.client.CarryingAccountProbe.receipt;
import static de.jadventure.client.CarryingAccountProbe.require;
import static org.lwjgl.sdl.SDLKeycode.SDLK_ESCAPE;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F1;
import static org.lwjgl.sdl.SDLKeycode.SDLK_RETURN;

/**
 * Exercise the native inventory input route offscreen against two packaged accounts.
 *
 * <p>Drive the same control handlers and row coordinates used by the desktop and
 * wait for confirmed carrying state after each input. A second account provides
 * an independent observation of server-visible effects.</p>
 */
final class DesktopInventoryInputProbe {
    /** Probe process owns its temporary profile and scene. */
    private DesktopInventoryInputProbe() { }

    /**
     * Exercise the default menu, exact mouse and keyboard gestures, and focused input precedence.
     * @param args isolated local account port
     * @throws Exception if a connection, rendered control or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        var projection = new Camera(960, 600);
        var path = Path.of("inventory-desktop.properties");
        try (var link = AccountLink.personal(port);
             var observer = AccountLink.personal(port);
             var ui = new NativeDesktop(assets, new Node("gui"), new Node("scene"),
                     new RenderManager(new NullRenderer()), new CameraRig(), 0, port, path)) {
            var profile = new Profile(port, enter(link, "nativeinventory61", "Native Tasche"));
            var other = new Profile(port, enter(observer, "nativeobserver61", "Native Beobachtung"));
            var frame = link.request(Account.newBuilder().setOperation("frame")).getPlay();
            var bag = frame.getItemsList().stream().filter(item -> item.getType().equals("BAG")).findFirst().orElseThrow();
            var shield = frame.getItemsList().stream().filter(item -> item.getX() == 2.5 && item.getY() == 1.5)
                    .findFirst().orElseThrow();
            String bagId = receipt(link, action("pickup", bag.getId()), "APPLIED").getItem();
            String shieldId = receipt(link, action("pickup", shield.getId()), "APPLIED").getItem();
            receipt(link, action("equipBag", bagId).setInventoryRevision(inventory(link).getRevision())
                    .setCarryingOrder(CarryingOrder.newBuilder().setSlot("BAG_1")), "APPLIED");
            var preferences = (DesktopPreferences) read(ui, "preferences");
            preferences.shortcut(profile, 1, new Shortcut(shieldId, false));
            require(preferences.shortcut(other, 1) == null, "isolated shortcut on second profile");
            var account = (DesktopAccount) read(ui, "account");
            write(account, "link", link);
            write(account, "page", DesktopAccount.Page.WORLD);
            write(account, "profile", profile);
            pump(ui, projection, () -> location(ui, shieldId).equals("carried"));
            openThroughView(ui, projection, Tool.TASCHEN);
            require(preferences.panel(profile, Tool.TASCHEN).dock() == Dock.FLOATING,
                    "fresh profile opens the regular dock through Ansicht");
            var source = row(ui, shieldId);
            var target = row(ui, bagId);
            long pressedRevision = carrying(ui).getRevision();
            require(ui.press(x(source), y(source), true), "own row consumes pointer press");
            var captured = model(ui).snapshot().selection();
            require(captured.piece().equals(shieldId) && captured.revision() == pressedRevision,
                    "pointer captured exact ID and revision");
            require(ui.dragTool(x(target), y(target)), "motion remains captured");
            require(ui.releaseTool(x(target), y(target)), "release stays in tool");
            pump(ui, projection, () -> location(ui, shieldId).equals("contained"));
            require(carrying(ui).getPiecesList().stream().anyMatch(piece ->
                    shieldId.equals(piece.getId()) && bagId.equals(piece.getParent())), "mouse moved exact piece into exact bag");
            require(inventory(observer).getPiecesList().stream().map(HeldPiece::getId)
                    .noneMatch(id -> id.equals(shieldId) || id.equals(bagId)), "second account never receives owner inventory");
            require(ui.key(SDLK_RETURN, false), "keyboard captures visible highlighted piece");
            require(model(ui).snapshot().selection().piece().equals(shieldId), "keyboard selects the same exact piece");
            ui.update(.016f, projection);
            require(ui.key(SDLK_RETURN, false), "keyboard consumes unpack destination");
            pump(ui, projection, () -> location(ui, shieldId).equals("carried"));
            require(carrying(ui).getRevision() > pressedRevision, "two different mutations updated inventory");

            pump(ui, projection, () -> ((AccountDesktopView) read(ui, "world")).social().snapshot().authorized());
            var chat = ((DesktopLayout) read(ui, "layout")).tools.get(Tool.CHAT);
            require(ui.press(chat.x() + 180, chat.y() + chat.height() - 18, true)
                    && "CHAT_BODY".equals(String.valueOf(read(ui, "field"))), "focus chat through its visible input");
            require(ui.key(SDLK_F1, false), "focused chat consumes F1");
            require(!model(ui).snapshot().busy() && location(ui, shieldId).equals("carried"),
                    "focused chat did not dispatch an exact equip binding");
            require(ui.key(SDLK_ESCAPE, false) && read(ui, "field") == null, "Escape closes the text focus");
            require(ui.key(SDLK_F1, false), "gameplay function key consumed");
            pump(ui, projection, () -> location(ui, shieldId).equals("equipped"));
            var old = row(ui, shieldId);
            require(ui.press(x(old), y(old), true), "captured a fresh drag before newer revision");
            long invalidatingRevision = carrying(ui).getRevision() + 1;
            model(ui).observe(invalidatingRevision);
            require(ui.releaseTool(x(target), y(target)), "stale release stays captured");
            var state = model(ui).snapshot();
            require(!state.busy() && state.selection() == null && state.notice().contains("STALE"),
                    "stale pointer has explicit refusal and no order");
            require(NativeDesktop.effectRows(CombatState.newBuilder()
                    .addEffects(PersonalEffect.newBuilder().setKind("RESTORATION").setExpiresAtMs(2000).setSource("SELF"))
                    .addEffects(PersonalEffect.newBuilder().setKind("RESOURCE").setExpiresAtMs(1000).setSource("foreign"))
                    .build(), 1000).equals(List.of("Regeneration · 1 s · Eigene Figur")), "expired effects and foreign sources withheld");
        }
        System.out.println("INVENTORY_NATIVE_INPUT_OK mouse=pack keyboard=unpack revision=exact stale=declined text=guarded profiles=isolated");
    }

    /**
     * Open a tool through the second page of the actual default view menu.
     * @param ui offscreen native desktop
     * @param projection fixed default framebuffer
     * @param tool exact tool to open
     */
    private static void openThroughView(NativeDesktop ui, Camera projection, Tool tool) {
        require(ui.press(271, 24, true), "Ansicht opens");
        ui.update(.016f, projection);
        Box next = ((DesktopLayout) read(ui, "layout")).form(340, 451, 88, 25);
        require(ui.press(x(next), y(next), true), "Weiter opens second tool page");
        ui.update(.016f, projection);
        Box open = ((DesktopLayout) read(ui, "layout")).form(318, 113 + 28 * (tool.ordinal() - 12), 110, 25);
        require(ui.press(x(open), y(open), true), "open listed tool " + tool);
        ui.update(.016f, projection);
        Box close = ((DesktopLayout) read(ui, "layout")).form(663, 72, 131, 30);
        require(ui.press(x(close), y(close), true), "close Ansicht");
        ui.update(.016f, projection);
    }

    /**
     * Access the visit state for fixture assertions.
     * @param ui active desktop
     * @return its private inventory controller, or null before entry
     */
    private static DesktopInventoryState model(NativeDesktop ui) {
        var world = (AccountDesktopView) read(ui, "world");
        return world == null ? null : world.inventory();
    }

    /**
     * Read the carrying view for a fixture assertion.
     * @param ui active desktop
     * @return confirmed carrying projection if present
     */
    private static CarryingState carrying(NativeDesktop ui) {
        return model(ui) == null ? null : model(ui).snapshot().carrying();
    }

    /**
     * Find the location of one exact authorized row.
     * @param ui active desktop
     * @param id exact private piece
     * @return confirmed location or an empty string while unavailable
     */
    private static String location(NativeDesktop ui, String id) {
        var state = carrying(ui);
        return state == null ? "" : state.getPiecesList().stream().filter(piece -> piece.getId().equals(id))
                .map(HeldPiece::getWhere).findFirst().orElse("");
    }

    /**
     * Use the real rendered hit rectangle instead of duplicating row layout.
     * @param ui active desktop
     * @param id exact private piece
     * @return visible pointer bounds
     */
    private static Box row(NativeDesktop ui, String id) {
        for (Object row : (List<?>) read(ui, "pieceRows")) {
            if (read(row, "piece").equals(id)) {
                return (Box) read(row, "box");
            }
        }
        var lines = ((Node) read(ui, "overlay")).getChildren().stream().filter(BitmapText.class::isInstance)
                .map(BitmapText.class::cast).map(BitmapText::getText).toList();
        throw new AssertionError("Missing drawn row " + id + " " + lines);
    }

    /**
     * Target the horizontal midpoint of a rendered control.
     * @param box rendered rectangle
     * @return horizontal midpoint
     */
    private static float x(Box box) {
        return box.x() + box.width() / 2;
    }

    /**
     * Target the vertical midpoint of a rendered control.
     * @param box rendered rectangle
     * @return vertical midpoint
     */
    private static float y(Box box) {
        return box.y() + box.height() / 2;
    }

    /**
     * Pump the real desktop renderer and account worker until confirmation.
     * @param ui active desktop
     * @param projection framebuffer camera
     * @param done state expected from the desktop or server
     * @throws InterruptedException if waiting is interrupted
     */
    private static void pump(NativeDesktop ui, Camera projection, BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + 6_000_000_000L;
        do {
            ui.update(.016f, projection);
            if (done.getAsBoolean()) {
                return;
            }
            Thread.sleep(12);
        } while (System.nanoTime() < end);
        throw new AssertionError("Native inventory update timed out: "
                + (model(ui) == null ? "no world" : model(ui).snapshot()));
    }

    /**
     * Read test fixture state without exposing private implementation fields in the product API.
     * @param object existing desktop or controller
     * @param key exact fixture field
     * @return its current value
     */
    private static Object read(Object object, String key) {
        try {
            return field(object.getClass(), key).get(object);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
    }

    /**
     * Attach a genuine admitted account without requiring credential entry in the offscreen fixture.
     * @param object desktop account controller
     * @param key exact fixture field
     * @param value already admitted account state
     * @throws ReflectiveOperationException if the fixture no longer matches the adapter
     */
    private static void write(Object object, String key, Object value) throws ReflectiveOperationException {
        field(object.getClass(), key).set(object, value);
    }

    /**
     * Resolve one private field used by the local probe.
     * @param owner class under test
     * @param key field name
     * @return isolated fixture access
     * @throws ReflectiveOperationException if the fixture no longer matches the adapter
     */
    private static Field field(Class<?> owner, String key) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(key);
        field.setAccessible(true);
        return field;
    }

}
