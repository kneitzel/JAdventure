package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.NullRenderer;
import de.jadventure.client.DesktopPreferences.Profile;
import de.jadventure.client.view.PersonalViewState;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.HeldPiece;
import de.jadventure.facade.game.client.protocol.VisibleItem;

import java.nio.file.Path;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static de.jadventure.client.CarryingAccountProbe.action;
import static de.jadventure.client.CarryingAccountProbe.enter;
import static de.jadventure.client.CarryingAccountProbe.receipt;
import static de.jadventure.client.CarryingAccountProbe.require;
import static org.lwjgl.sdl.SDLKeycode.SDLK_ESCAPE;

/**
 * Exercise the real native desktop's text and pointer action paths with two isolated packaged account links.
 *
 * <p>Use an offscreen jME renderer, the production {@link NativeDesktop} controls and the real desktop account worker.
 * Craft terms, both directed consents, the merchant quote and the new landscape are observed through the ordinary
 * authenticated protocol. Each window has its own throwaway local preference path.</p>
 */
final class DesktopTransactionProbe {
    /** Fixed offscreen content size matching the ordinary default native layout. */
    private static final Camera CAMERA = new Camera(960, 600);
    /** Public stock item identity supplied by the isolated checked fixture. */
    private static final String STOCK = "00000000-0000-0000-0000-000000000841";

    /** This fixture has no persistent application state. */
    private DesktopTransactionProbe() { }

    /**
     * Complete directed barter, priced commerce, timed workshop work and a paid confirmed move.
     * @param args isolated local account port and optional native pushed observation mode
     * @throws Exception if an ordinary request, rendered input, exact receipt or authorization check fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        boolean pushed = args.length > 1 && "--push".equals(args[1]);
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        try (var first = connection(port, pushed); var second = connection(port, pushed);
             var left = desktop(assets, port, "left"); var right = desktop(assets, port, "right")) {
            var firstId = enter(first, "desktoptrade84", "Rika");
            var secondId = enter(second, "desktoppeer84", "Nero");
            var leftSetup = new InitialView(first);
            var rightSetup = new InitialView(second);
            leftSetup.pickup(.5, 1.5);
            leftSetup.pickup(1.5, 1.5);
            leftSetup.pickup(1.5, .5);
            String shield = leftSetup.pickup(1.5, 2.5);
            String pebble = rightSetup.pickup(2.5, 1.5);
            adopt(left, first, port, firstId);
            adopt(right, second, port, secondId);
            pump(left, () -> has(left, shield));
            pump(right, () -> has(right, pebble));
            swap(left, right, shield, pebble);
            market(left, pebble);
            String produced = workshop(left);
            String journey = travel(left, first, produced);
            foreignReceipt(right, journey);
        }
        System.out.println("DESKTOP_TRANSACTIONS_P275_OK swap=stale-and-booked market=buy-sell-buyback work=cancel-and-forge "
                + "travel=paid-arrival foreign-receipt=denied view=" + (pushed ? "push" : "poll"));
    }

    /**
     * Exercise both genuine native parties and a stale captured final button.
     * @param left first participant's native input owner
     * @param right second participant's native input owner
     * @param shield first offered exact physical piece
     * @param pebble second offered exact physical piece
     * @throws Exception if receipt authority or exact holdings disagree
     */
    private static void swap(NativeDesktop left, NativeDesktop right, String shield, String pebble) throws Exception {
        select(left, "Nero");
        click(left, 600, 25);
        pump(left, () -> state(left).swap() != null);
        click(right, 600, 25);
        pump(right, () -> state(right).swap() != null);
        require(state(left).swap().getCounterpart().equals("Nero") && state(right).swap().getCounterpart().equals("Rika"),
                "both exact personally released counterpart names");
        selectCarried(left, shield, 351);
        click(left, 220, 475);
        pump(left, () -> state(left).swap() != null && state(left).swap().getOwnTerms());
        pump(right, () -> state(right).swap() != null && state(right).swap().getTheirTerms());
        selectCarried(right, pebble, 351);
        click(right, 220, 475);
        pump(right, () -> state(right).swap() != null && state(right).swap().getOwnTerms());
        pump(left, () -> state(left).swap() != null && state(left).swap().getTheirTerms() && !state(left).busy());
        click(left, 408, 475);
        pump(left, () -> state(left).swap() != null && state(left).swap().getOwnConsent());
        pump(right, () -> state(right).swap() != null && state(right).swap().getTheirConsent() && !state(right).busy());
        click(right, 408, 475);
        pump(right, () -> state(right).swap() != null && state(right).swap().getOwnConsent());
        pump(left, () -> state(left).swap() != null && state(left).swap().getTheirConsent() && !state(left).busy());
        long stale = state(left).swap().getRevision();
        click(right, 220, 475);
        pump(right, () -> state(right).swap() != null && state(right).swap().getRevision() > stale);
        require(!state(right).swap().getTheirConsent() && !state(right).swap().getOwnConsent(), "new revision revokes both consents");
        require(left.press(542, 475, true), "old rendered final confirmation was consumed by its exact control");
        pump(left, () -> "SWAP_UNAVAILABLE".equals(state(left).notice()));
        require(has(left, shield) && has(right, pebble), "rejected old confirmation transferred nothing");
        pump(left, () -> state(left).swap() != null && state(left).swap().getRevision() > stale && !state(left).busy());
        click(left, 408, 475);
        pump(left, () -> state(left).swap() != null && state(left).swap().getOwnConsent());
        pump(right, () -> state(right).swap() != null && state(right).swap().getTheirConsent() && !state(right).busy());
        click(right, 408, 475);
        pump(right, () -> state(right).swap() != null && state(right).swap().getOwnConsent());
        pump(left, () -> state(left).swap() != null && state(left).swap().getTheirConsent() && !state(left).busy());
        click(left, 542, 475);
        pump(left, () -> state(left).receipt() != null && state(left).receipt().getPlay().getSwap().getBooked());
        String order = state(left).receipt().getPlay().getSwap().getOrder();
        pump(left, () -> has(left, pebble));
        pump(right, () -> has(right, shield));
        require(!has(left, shield) && !has(right, pebble), "confirmed swap moved both exact original pieces once");
        click(left, 610, 101);
        click(left, 680, 199);
        pump(left, () -> state(left).receipt() != null && state(left).receipt().getPlay().getSwap().getOrder().equals(order));
        click(left, 742, 101);
        click(right, 742, 101);
    }

    /**
     * Use real native catalogue, sale and original buyback controls.
     * @param ui active seller and buyer
     * @param pebble exact acquired whole piece
     * @throws Exception if any native or server condition does not hold
     */
    private static void market(NativeDesktop ui, String pebble) throws Exception {
        openMarket(ui);
        click(ui, 240, 194);
        pump(ui, () -> state(ui).quote() != null);
        require(state(ui).quote().getPaid() == 0 && state(ui).quote().getPieces(0).getSelection().getPiece().equals(STOCK),
                "original exact public purchase and price displayed");
        click(ui, 229, 466);
        pump(ui, () -> has(ui, STOCK) && state(ui).receipt() != null);
        click(ui, 742, 101);
        sell(ui, pebble);
        openMarket(ui);
        int buyback = 0;
        require(state(ui).market().getPieces(buyback).getSelection().getPiece().equals(pebble), "private buyback offers the exact old piece");
        click(ui, 240, 194 + 33 * buyback);
        pump(ui, () -> state(ui).quote() != null);
        require(state(ui).quote().getPaid() == 12, "private repurchase uses original received price");
        click(ui, 229, 466);
        pump(ui, () -> has(ui, pebble) && state(ui).receipt() != null);
        click(ui, 742, 101);
        sell(ui, pebble);
    }

    /**
     * Offer and sell the exact possessed piece, after showing its original terms.
     * @param ui owner and active native market viewer
     * @param piece exact carry UUID to sell
     * @throws Exception if the sale or inventory rewrite is invalid
     */
    private static void sell(NativeDesktop ui, String piece) throws Exception {
        openMarket(ui);
        click(ui, 380, 148);
        selectCarried(ui, piece, 181);
        pump(ui, () -> state(ui).quote() != null);
        require(state(ui).quote().getReceived() == 12, "sale displays proceeds");
        click(ui, 229, 466);
        pump(ui, () -> state(ui).receipt() != null && !has(ui, piece));
        click(ui, 742, 101);
    }

    /** Open and await the normal market selected from the current personally visible actor. */
    private static void openMarket(NativeDesktop ui) throws Exception {
        select(ui, "Krämer");
        click(ui, 599, 25);
        pump(ui, () -> state(ui).market() != null);
    }

    /** Cancel one checked reservation and then pay for a separate real native forge operation. */
    private static String workshop(NativeDesktop ui) throws Exception {
        click(ui, 687, 25);
        pump(ui, () -> state(ui).craft() != null);
        click(ui, 300, 193);
        ui.input("schwertprobe");
        ui.update(.016f, CAMERA);
        click(ui, 660, 192);
        pump(ui, () -> state(ui).craft() != null && state(ui).craft().getRecipe().equals("schwertprobe"));
        require(state(ui).craft().getMaterialsOrThrow("item:roheisen") == 3, "published workshop terms reached the use pane");
        click(ui, 260, 410);
        pump(ui, () -> state(ui).work() != null);
        String reserved = state(ui).work().getOrder();
        click(ui, 412, 470);
        pump(ui, () -> state(ui).work() == null && !state(ui).busy());
        click(ui, 262, 410);
        pump(ui, () -> state(ui).work() != null);
        require(!reserved.equals(state(ui).work().getOrder()), "cancel kept the next unit independent");
        pump(ui, () -> state(ui).work().getReadyMs() <= System.currentTimeMillis());
        ui.update(.016f, CAMERA);
        click(ui, 242, 471);
        pump(ui, () -> state(ui).receipt() != null && state(ui).receipt().getPlay().hasCraft());
        var result = state(ui).receipt().getPlay().getCraft();
        require(result.getRemainingUses() == 11, "only one authorized payment wore the original tool");
        String product = result.getResults(0);
        pump(ui, () -> has(ui, product));
        click(ui, 742, 101);
        return product;
    }

    /** Confirm a priced journey and wait for the real destination visit and preserved ownership. */
    private static String travel(NativeDesktop ui, AccountLink link, String product) throws Exception {
        click(ui, 762, 25);
        pump(ui, () -> state(ui).exits() != null && state(ui).exits().getPublicExitsCount() == 1);
        click(ui, 260, 165);
        pump(ui, () -> state(ui).travel() != null);
        var terms = state(ui).travel().getLocalPassage();
        require(terms.getFare() == 4 && terms.getDestination().equals("zone:paid-yard"), "real displayed journey price and known destination");
        long origin = link.visit();
        click(ui, 235, 449);
        require(state(ui).travelBlocked() && ui.key(SDLK_ESCAPE, false) && !ui.allowsCameraDrag(), "pending departure consumes gameplay and leave input");
        pump(ui, () -> state(ui).receipt() != null && "TRAVEL_CONFIRMED".equals(state(ui).receipt().getMessage()));
        pump(ui, () -> world(ui).confirmed() != null && world(ui).confirmed().terrain().eyeX() == 5.5 && has(ui, product));
        require(link.visit() != origin && !state(ui).travelBlocked(), "only exact confirmed arrival restored the new scene and input");
        return state(ui).receipt().getPlay().getActionId();
    }

    /** Check that the ordinary native original-receipt entry cannot disclose the other figure's paid journey. */
    private static void foreignReceipt(NativeDesktop ui, String order) throws Exception {
        click(ui, 764, 25);
        pump(ui, () -> !state(ui).busy());
        click(ui, 606, 101);
        ui.input(order);
        ui.update(.016f, CAMERA);
        click(ui, 677, 199);
        pump(ui, () -> "RECEIPT_UNAVAILABLE".equals(state(ui).notice()));
        require(state(ui).receipt() == null, "foreign original receipt remains private");
    }

    /** @return an independent offscreen native desktop using the real renderer and account path */
    private static NativeDesktop desktop(DesktopAssetManager assets, int port, String name) {
        return new NativeDesktop(assets, new Node("gui"), new Node("scene"), new RenderManager(new NullRenderer()),
                new CameraRig(), 0, port, Path.of(name + ".properties"));
    }

    /** Transfer the already authenticated probe account to its normal own admitted desktop page. */
    private static void adopt(NativeDesktop ui, AccountLink link, int port, UUID hero) throws Exception {
        Object account = read(ui, "account");
        write(account, "link", link);
        write(account, "page", DesktopAccount.Page.WORLD);
        write(account, "profile", new Profile(port, hero));
    }

    /**
     * Open the exact regular desktop or compatibility observation dialect before bootstrapping its window.
     * @param port local authorized account test port
     * @param pushed whether to exercise the preferred pushed observation profile
     * @return linked personal account with the requested observation dialect
     * @throws Exception if the ordinary negotiation or expected capability fails
     */
    private static AccountLink connection(int port, boolean pushed) throws Exception {
        var link = pushed ? AccountLink.desktop(port) : AccountLink.personal(port);
        require(link.pushed() == pushed, "requested personal observation dialect was not active");
        return link;
    }

    /** Prepare disposable inventory without consuming the initial frame destined for the new native window. */
    private static final class InitialView {
        /** Already authorized account used to seed exact default possessions. */
        private final AccountLink link;
        /** A temporary reducer used only while seeding through the pushed profile. */
        private final PersonalViewState reducer = new PersonalViewState();
        /** Exact currently delivered observation requested as a fresh baseline for the next controller. */
        private long sequence;

        /**
         * Track the current admitted scope before initializing the real native tool.
         * @param link fixture character's current authorized personal connection
         */
        private InitialView(AccountLink link) {
            this.link = link;
            reducer.enter(link.visit(), link.release());
        }

        /**
         * Take one whole piece identified at the exact authored current fixture cell.
         * @param x published metric east coordinate
         * @param y published metric north coordinate
         * @return durable exact owned UUID returned by the normal pickup receipt
         * @throws Exception if the current personal release or pickup fails
         */
        private String pickup(double x, double y) throws Exception {
            var piece = link.pushed() ? pushedFind(x, y)
                    : link.request(Account.newBuilder().setOperation("frame")).getPlay().getItemsList().stream()
                    .filter(row -> row.getX() == x && row.getY() == y).findFirst().orElseThrow();
            String result = receipt(link, action("pickup", piece.getId()), "APPLIED").getItem();
            if (link.pushed()) {
                // The native consumer starts independently; the temporary read requests its fresh filtered baseline.
                link.personalFeedback(link.visit(), link.release(), sequence, true);
            }
            return result;
        }

        /**
         * Read and acknowledge only current personally identified finds on the native profile.
         * @param x requested visible fixture column
         * @param y requested visible fixture row
         * @return exact released item alias
         * @throws Exception if the approved observation cannot be obtained before timeout
         */
        private VisibleItem pushedFind(double x, double y) throws Exception {
            long until = System.nanoTime() + 4_000_000_000L;
            do {
                var envelope = link.takePersonalView(link.visit(), link.release());
                if (envelope != null) {
                    var result = reducer.apply(envelope);
                    sequence = envelope.getUpdate().getPlay().getSequence();
                    if (result == PersonalViewState.Outcome.APPLIED) {
                        var piece = reducer.scene().orElseThrow().items().values().stream()
                                .filter(row -> row.getX() == x && row.getY() == y).findFirst();
                        if (piece.isPresent()) {
                            return piece.orElseThrow();
                        }
                    }
                    link.personalFeedback(link.visit(), link.release(), sequence, result == PersonalViewState.Outcome.REBUILD);
                }
                Thread.sleep(6);
            } while (System.nanoTime() < until);
            throw new AssertionError("No personally visible pushed fixture at " + x + "," + y);
        }
    }

    /** Select one presented exact authorized actor using the same scope as a normal native scene hit. */
    private static void select(NativeDesktop ui, String label) throws Exception {
        pump(ui, () -> world(ui).confirmed().actors().values().stream().anyMatch(actor -> actor.getName().equals(label)));
        var actor = world(ui).confirmed().actors().values().stream().filter(row -> row.getName().equals(label)).findFirst().orElseThrow();
        var select = AccountDesktopView.class.getDeclaredMethod("select", long.class);
        select.setAccessible(true);
        select.invoke(world(ui), actor.getReference());
        ui.update(.016f, CAMERA);
    }

    /** Click the currently displayed carried row that owns the exact fixture identity. */
    private static void selectCarried(NativeDesktop ui, String id, int start) throws Exception {
        var held = world(ui).inventory().snapshot().carrying();
        var ids = held.getPiecesList().stream().filter(piece -> piece.getWhere().equals("carried")).map(HeldPiece::getId).toList();
        int index = ids.indexOf(id);
        require(index >= 0, "missing carried fixture " + id);
        if (start == 351 && index > 2) {
            for (int i = 0; i < index - 2; i++) ui.wheel(250, start, -1);
            ui.update(.016f, CAMERA);
            index = 2;
        }
        click(ui, 260, start + index * 33 + 12);
    }

    /** Use the actual topmost native input rectangle and then draw the resulting controls. */
    private static void click(NativeDesktop ui, float x, float y) {
        require(ui.press(x, y, true), "native click not consumed at " + x + "," + y);
        ui.update(.016f, CAMERA);
    }

    /** Drive the ordinary render loop and its single network worker until an authorized observation appears. */
    private static void pump(NativeDesktop ui, BooleanSupplier done) throws InterruptedException {
        long until = System.nanoTime() + 8_000_000_000L;
        do {
            ui.update(.016f, CAMERA);
            if (done.getAsBoolean()) {
                return;
            }
            Thread.sleep(6);
        } while (System.nanoTime() < until);
        throw new AssertionError("Timed out waiting for the native workflow " + state(ui));
    }

    /** @return whether the exact original piece is presently in the window owner's private holdings */
    private static boolean has(NativeDesktop ui, String id) {
        var world = world(ui);
        var held = world == null ? null : world.inventory().snapshot().carrying();
        return held != null && held.getPiecesList().stream().anyMatch(piece -> piece.getId().equals(id));
    }

    /** @return exact active visit owner of this offscreen native window */
    private static AccountDesktopView world(NativeDesktop ui) {
        return (AccountDesktopView) read(ui, "world");
    }

    /** @return actual private transaction model used when drawing this native window */
    private static DesktopTransactions.Snapshot state(NativeDesktop ui) {
        return world(ui).transactions().snapshot();
    }

    /** Retrieve one native input fixture field without modifying application state. */
    private static Object read(Object object, String name) {
        try {
            var field = object.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(object);
        } catch (ReflectiveOperationException unavailable) {
            throw new AssertionError(name, unavailable);
        }
    }

    /** Supply an existing authenticated connection to the probe's native application entry point. */
    private static void write(Object object, String name, Object value) throws Exception {
        var field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(object, value);
    }
}
