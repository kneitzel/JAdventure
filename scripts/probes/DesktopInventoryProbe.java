package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.scene.Node;
import de.jadventure.client.DesktopInventoryState.Action;
import de.jadventure.client.DesktopPreferences.Profile;
import de.jadventure.client.DesktopPreferences.Shortcut;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.HeldPiece;
import de.jadventure.facade.game.client.protocol.Play;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static de.jadventure.client.CarryingAccountProbe.action;
import static de.jadventure.client.CarryingAccountProbe.enter;
import static de.jadventure.client.CarryingAccountProbe.receipt;
import static de.jadventure.client.CarryingAccountProbe.require;

/**
 * Exercise the visit-local inventory model over the packaged server's real receipts.
 *
 * <p>Move an exact released piece or pack target through the ordinary desktop
 * actions. An independently authorized visitor provides the comparison across
 * the two personal releases. Use the fixture accounts from the invoking script.</p>
 */
final class DesktopInventoryProbe {
    /** Static packaged check. */
    private DesktopInventoryProbe() { }

    /**
     * Exercise bag moves, revision checks, function key selectors and private values/effects.
     * @param args isolated server port
     * @throws Exception if a connection, action or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        try (var owner = AccountLink.personal(port); var observer = AccountLink.personal(port)) {
            var first = new Profile(port, enter(owner, "carrier61", "Carrier Probe"));
            var second = new Profile(port, enter(observer, "observer61", "Observer Probe"));
            choose(owner, "priest", "PRIEST");
            choose(observer, "warrior", "WARRIOR");
            String bag = take(owner, "BAG", 1.5, 2.5);
            String shield = take(owner, "SHIELD", 2.5, 1.5);
            String replacement = take(owner, "SHIELD", .5, 1.5);

            var preferences = Path.of("desktop.properties");
            var chosen = new DesktopPreferences(preferences);
            chosen.shortcut(first, 1, new Shortcut(shield, false));
            chosen.shortcut(first, 12, new Shortcut("item:uebungsschild", true));
            var saved = new DesktopPreferences(preferences);
            require(saved.shortcut(second, 1) == null && saved.shortcut(second, 12) == null, "profile bindings are private");

            long oldRevision;
            try (var desktop = desktop(owner); var other = desktop(observer)) {
                await("two private desktop inventories", () -> desktop.state().snapshot().carrying() != null
                        && other.state().snapshot().carrying() != null
                        && !desktop.view().combat().getRatingsMap().isEmpty()
                        && !other.view().combat().getRatingsMap().isEmpty(), desktop, other);
                require(!desktop.view().combat().getRatingsMap().equals(other.view().combat().getRatingsMap()),
                        "the two professions produce distinct personal attributes");
                require(piece(other, bag) == null && piece(other, shield) == null && piece(other, replacement) == null,
                        "the other profile sees none of this character's exact pieces");
                var held = piece(desktop, shield);
                require(held.getTemplate().equals("item:uebungsschild") && held.hasUnitGrams() && held.getUnitGrams() == 3_000
                        && !held.hasQualityGrade() && held.getHandEquipAvailable(),
                        "wire carries the captured fields and current equip eligibility without inventing a grade");
                require(desktop.state().snapshot().carrying().getPiecesList().stream()
                        .anyMatch(item -> item.hasQualityGrade() && item.getQualityGrade() == 1),
                        "confirmed starter grade is released as I");

                oldRevision = revision(desktop);
                move(desktop, bag, Action.EQUIP_BAG, "BAG_1");
                await("bag equipped in the exact slot", () -> located(desktop, bag, "equipped")
                        && piece(desktop, bag).getSlotsList().contains("BAG_1"), desktop, other);

                move(desktop, shield, Action.PACK, bag);
                await("exact piece packed into the exact bag", () -> located(desktop, shield, "contained")
                        && piece(desktop, shield).getParent().equals(bag), desktop, other);
                require(piece(other, shield) == null, "bag contents are absent in the other inventory");

                move(desktop, shield, Action.UNPACK, "");
                await("exact piece unpacked", () -> located(desktop, shield, "carried"), desktop, other);
                desktop.state().begin(shield, oldRevision);
                desktop.state().move(Action.PACK, bag);
                require(desktop.state().snapshot().selection() == null && located(desktop, shield, "carried"),
                        "obsolete selection cannot operate on the latest inventory");

                move(desktop, shield, Action.DROP, "");
                require(desktop.state().snapshot().loss() != null && located(desktop, shield, "carried"),
                        "a loss preview does not move the item");
                desktop.state().cancel();
                require(desktop.state().snapshot().loss() == null, "cancel dismisses the unconfirmed drop");
                move(desktop, shield, Action.DESTROY, "");
                require(desktop.state().snapshot().loss() != null, "destroy needs its own explicit confirmation");
                desktop.state().confirmLoss();
                await("exact destruction booked", () -> desktop.state().snapshot().carrying() != null
                        && piece(desktop, shield) == null, desktop, other);

                require(desktop.state().available(saved.shortcut(first, 1)).isEmpty(),
                        "exact F1 remains unavailable instead of substituting another piece");
                desktop.state().invoke(saved.shortcut(first, 1));
                require(located(desktop, replacement, "carried"), "failed exact binding leaves the matching piece alone");
                require(desktop.state().available(saved.shortcut(first, 12)).orElseThrow().getId().equals(replacement),
                        "explicit template F12 can choose the currently owned replacement");
                desktop.state().invoke(saved.shortcut(first, 12));
                await("template binding equips the exact replacement", () -> located(desktop, replacement, "equipped"),
                        desktop, other);
                require(piece(other, replacement) == null, "exact equipped identity is never another account's holding");
                desktop.view().stopPolling();
                await("desktop returns its account worker", desktop.view()::canReturnLink, desktop, other);
                receipt(owner, action("unequip", replacement).setInventoryRevision(oldRevision), "STALE");
                effects(owner, other);
            }
            require(Files.isRegularFile(preferences), "test profile bindings persisted in an isolated file");
        }
        System.out.println("DESKTOP_INVENTORY_P253_OK profiles=2 moves=exact stale=denied keys=exact,type effects=private");
    }

    /**
     * Apply the real priest effect and observe the owner-only expiry on the normal desktop path.
     * @param owner controlling account before reattaching its view
     * @param other simultaneously observing account
     * @throws Exception if the combat operation or assertions fail
     */
    private static void effects(AccountLink owner, Desktop other) throws Exception {
        var order = CombatOrder.newBuilder().setOperation(CombatOrder.Operation.SUBMIT)
                .setOrderId(UUID.randomUUID().toString()).setTechnique("combat-action:restoring-aura");
        var booked = owner.request(op("play").setPlay(Play.newBuilder().setCombatOrder(order))).getPlay().getCombatState();
        require("ACCEPTED".equals(booked.getDecision()), "a confirmed priest can apply its own restoration aura");
        try (var desktop = desktop(owner)) {
            await("owner's actual timed restoration", () -> desktop.view().combat().getEffectsList().stream()
                    .anyMatch(effect -> effect.getKind().equals("RESTORATION") && effect.getSource().equals("SELF")
                            && effect.getExpiresAtMs() > System.currentTimeMillis()), desktop, other);
            require(other.view().combat().getEffectsList().isEmpty(), "effect and its source stay with their recipient");
            await("effect expires from the confirmed frame", () -> desktop.view().combat().getEffectsList().isEmpty(),
                    desktop, other);
        }
    }

    /**
     * Start a versioned item gesture and choose its exact destination using the shared UI controller.
     * @param desktop current personally admitted controller
     * @param id original owned source
     * @param action exact requested mutation
     * @param target original chosen destination, empty when unnecessary
     */
    private static void move(Desktop desktop, String id, Action action, String target) {
        desktop.state().begin(id, revision(desktop));
        require(desktop.state().snapshot().selection() != null, "confirmed source can be selected");
        desktop.state().move(action, target);
    }

    /**
     * Acquire one reachable exact fixture piece through the ordinary view alias.
     * @param link personally admitted account
     * @param kind authorized fixture type
     * @param x confirmed cell centre
     * @param y confirmed cell centre
     * @return original owned inventory UUID
     * @throws Exception if pickup is rejected
     */
    private static String take(AccountLink link, String kind, double x, double y) throws Exception {
        var play = link.request(op("frame").setPlay(Play.newBuilder().setBase(0))).getPlay();
        var item = play.getItemsList().stream().filter(row -> row.getType().equals(kind)
                && row.getX() == x && row.getY() == y).findFirst().orElseThrow();
        return receipt(link, action("pickup", item.getId()), "APPLIED").getItem();
    }

    /**
     * Confirm a real class choice and its published start equipment.
     * @param link personally admitted account
     * @param key registered choice
     * @param profession expected personal projection
     * @throws Exception if starting equipment cannot be confirmed
     */
    private static void choose(AccountLink link, String key, String profession) throws Exception {
        var response = link.request(op("play").setPlay(Play.newBuilder().setCareerOrder(CareerOrder.newBuilder()
                .setOperation(CareerOrder.Operation.CHOOSE).setChoice(key))));
        require(profession.equals(response.getPlay().getCareerState().getProfession()), "confirmed " + key + " kit");
    }

    /**
     * Query the immutable visit snapshot for the exact ID.
     * @param desktop current personal desktop
     * @param id original owned piece
     * @return recorded piece or null if no longer released
     */
    private static HeldPiece piece(Desktop desktop, String id) {
        var carrying = desktop.state().snapshot().carrying();
        return carrying == null ? null : carrying.getPiecesList().stream()
                .filter(row -> row.getId().equals(id)).findFirst().orElse(null);
    }

    /**
     * Check a confirmed location without assuming the item is still present.
     * @param desktop current personal desktop
     * @param id original owned piece
     * @param location expected authorized location
     * @return whether the model has confirmed the location
     */
    private static boolean located(Desktop desktop, String id, String location) {
        var held = piece(desktop, id);
        return held != null && held.getWhere().equals(location);
    }

    /**
     * Read the current exact private inventory version.
     * @param desktop current personal desktop
     * @return confirmed revision
     */
    private static long revision(Desktop desktop) {
        return desktop.state().snapshot().carrying().getRevision();
    }

    /**
     * Attach the same real visit controller used by the native desktop without opening a window.
     * @param link personally admitted account link
     * @return independent desktop
     */
    private static Desktop desktop(AccountLink link) {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        var view = new AccountDesktopView(link, new Node("inventory-probe"), assets, new CameraRig());
        view.enableInventory();
        return new Desktop(view);
    }

    /**
     * Pump the normal asynchronous desktop workers until a confirmed result.
     * @param detail expected condition shown on failure
     * @param condition awaited state
     * @param windows independent active controllers
     * @throws InterruptedException if waiting is interrupted
     */
    private static void await(String detail, BooleanSupplier condition, Desktop... windows) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            for (var window : windows) {
                window.view().update(System.nanoTime());
                require(!window.view().failed(), "desktop lost authority while waiting for " + detail);
            }
            Thread.sleep(15);
        }
        require(condition.getAsBoolean(), detail);
    }

    /**
     * Build an ordinary generated account request.
     * @param operation existing exact route
     * @return mutable request builder
     */
    private static Account.Builder op(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * One independent observation and its associated private inventory state.
     * @param view current desktop visit
     */
    private record Desktop(AccountDesktopView view) implements AutoCloseable {
        /** {@return mutable controller of the current render owner} */
        DesktopInventoryState state() {
            return view.inventory();
        }

        /** {@inheritDoc} */
        @Override
        public void close() {
            view.close();
        }
    }
}
