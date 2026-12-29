package org.jadv.client;

import java.nio.file.Files;
import java.util.Objects;
import org.jadv.client.session.Commands;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.ScrollableToolForm;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;

/** JADV-110–113, JADV-136, JADV-142. Drive both commerce tools through their rendered controls. */
public final class TradeCheck extends AccountWindowCheck {
    /** Launch the normal account menu in an isolated profile.
     * @param args loopback endpoint, shared test directory and role
     * @throws IllegalArgumentException without an isolated profile or with an invalid endpoint or role
     */
    private TradeCheck(String[] args) { super(args); }

    /** Test two windows with separate disposable accounts.
     * @param args loopback endpoint, shared test directory and role
     * @throws IllegalArgumentException without an isolated profile or with an invalid endpoint or role
     */
    public static void main(String[] args) { new TradeCheck(args).startWindow(); }

    /** Buy personal bread, follow the exact sword through sale and buyback, then compare both visitors.
     * @throws Exception on native input, synchronisation or world failure
     */
    @Override void scenario() throws Exception {
        enter("warrior");
        String sword = leader ? collect() : "";
        arrive(leader ? new Point(15.5, 16.3) : new Point(16.5, 16.3));
        arrange(Tool.MARKET);
        buyBread();
        if (leader) {
            roundTrip(sword);
            Files.writeString(folder.resolve("trade-piece"), sword);
        }
        await("buyback complete", s -> Files.isRegularFile(folder.resolve("trade-piece")));
        String exact = Files.readString(folder.resolve("trade-piece"));
        arrange(Tool.EXCHANGE);
        String peer = leader ? "Luna" : "Falk";
        await("visible exchange peer", s -> s.world() != null && s.world().frame().actors().stream()
                .anyMatch(actor -> actor.observation() != 0 && actor.reference() > 0 && actor.name().equals(peer)));
        if (leader) offer(exact);
        else accept(exact);
        run(AccountSession::leave);
        await("departure", s -> s.page() == AccountSession.Page.ROSTER);
    }

    /** Pick up an actual shared sword by its released ID.
     * @return the exact transferable instance
     * @throws Exception on a missing instance, rejected pickup or render failure
     */
    private String collect() throws Exception {
        String id = rendered(() -> {
            Frame frame = app.getAccount().getSession().world().frame();
            return frame.ground().keySet().stream().filter(key -> "sword".equals(frame.types().get(key)))
                    .findFirst().orElseThrow(() -> new AssertionError("ground sword"));
        });
        var location = rendered(() -> app.getAccount().getSession().world().frame().ground().get(id));
        arrive(location);
        run(s -> {
            var play = s.world();
            if (!s.item(Commands.action("take", id), play)) throw new AssertionError("pickup");
        });
        await("own sword", s -> s.world() != null && s.world().frame().inventory().contains(id));
        return id;
    }

    /** Walk using the ordinary visit move command and wait until the stop is acknowledged.
     * @param position destination in world metres
     * @throws Exception on missing release or rendering failure
     */
    private void arrive(Point position) throws Exception {
        run(s -> desk().visit().move(position, false));
        await("arrival", s -> s.world() != null && s.world().frame().actors().stream().anyMatch(a -> a.observation() == 0
                && a.target() == null && Math.hypot(a.x() - position.x(), a.y() - position.y()) < .06));
    }

    /** Show one tool in the real renderer and remove obscuring docks from the test window.
     * @param tool selected commerce tab
     * @throws Exception on native focus or rendering failure
     */
    private void arrange(Tool tool) throws Exception {
        open(tool);
        run(s -> {
            var desk = desk();
            for (var tab : Tool.values()) if (tab != tool) desk.getTools().hide(tab);
            desk.getTools().dock(tool, Tools.Dock.RIGHT);
            desk.releaseChanged();
        });
        open(tool);
    }

    /** Use the current body and actual SDL input conversion after paging to one control.
     * @param tool active trade tab
     * @param action visible button verb
     * @param key exact selected row or proposal
     * @throws Exception on a missing rendered control or an input failure
     */
    private void click(Tool tool, String action, String key) throws Exception {
        run(s -> {
            for (int i = 0; i < 128; i++) panel(tool).scroll(-1);
            desk().redraw();
        });
        for (int i = 0; i < 128; i++) {
            boolean sent = rendered(() -> {
                Box bounds = panel(tool).bounds(action, key);
                if (bounds == null) {
                    panel(tool).scroll(1);
                    desk().redraw();
                    return false;
                }
                var settings = app.getContext().getSettings();
                float x = (bounds.x() + bounds.width() * .5f) * settings.getWindowWidth() / desk().width();
                float y = (Desk.BAR + bounds.y() + bounds.height() * .5f) * settings.getWindowHeight()
                        / (desk().height() + Desk.BAR);
                pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, x, y);
                pointer(SDL_EVENT_MOUSE_BUTTON_UP, x, y);
                return true;
            });
            if (sent) return;
        }
        throw new AssertionError("unavailable control " + action);
    }

    /** Return the rendered form connected to the active visit.
     * @param tool trade tab
     * @return live cart or exchange form
     */
    private ScrollableToolForm panel(Tool tool) {
        return tool == Tool.MARKET ? desk().visit().forms().getCart() : desk().visit().forms().getExchange();
    }

    /** Send a borrowed mouse event on the render thread.
     * @param type SDL press or release
     * @param x logical window column
     * @param y logical window row
     */
    private void pointer(int type, float x, float y) {
        try (var event = org.lwjgl.sdl.SDL_Event.calloc()) {
            event.type(type).button().button((byte) SDL_BUTTON_LEFT).clicks((byte) 1).x(x).y(y);
            app.getAccount().workspace(event);
        }
    }

    /** Count the visitor's personally released units of a type.
     * @param play current world release
     * @param type catalog template
     * @return number of units carried
     */
    private static int units(Play play, String type) {
        var frame = play.frame();
        return frame.inventory().stream().filter(id -> type.equals(frame.types().get(id)))
                .mapToInt(id -> frame.amounts().getOrDefault(id, 1)).sum();
    }

    /** Refuse an unaffordable preview, then book one free personal loaf at the displayed price.
     * @throws Exception on incorrect price, balance, item count or render failure
     */
    private void buyBread() throws Exception {
        int initial = rendered(() -> units(app.getAccount().getSession().world(), "bread"));
        click(Tool.MARKET, "menu", "");
        await("menu loaded", s -> s.merchant() != null && text(s.merchant(), "message").contains("Kupfer"));
        click(Tool.MARKET, "select", "potion");
        click(Tool.MARKET, "add", "potion");
        click(Tool.MARKET, "preview", "");
        await("insufficient funds", s -> s.marketStatus().equals("Zu wenig Kupfer") && s.cartQuote() == null);
        click(Tool.MARKET, "remove", "potion");
        preview("bread", "0 Kupfer");
        pay();
        await("one loaf", s -> s.world() != null && units(s.world(), "bread") == initial + 1);
    }

    /** Sale and buyback must preserve the exact sword and restore the old balance.
     * @param sword original sword ID
     * @throws Exception on a missing quote, wrong price, wrong identity or native failure
     */
    private void roundTrip(String sword) throws Exception {
        click(Tool.MARKET, "menu", "");
        await("seller menu", s -> s.merchant() != null);
        String balance = rendered(() -> text(app.getAccount().getSession().merchant(), "message"));
        preview(sword, sword.substring(0, 8));
        pay();
        await("sword sold", s -> s.world() != null && !s.world().frame().inventory().contains(sword));
        click(Tool.MARKET, "menu", "");
        await("personal buyback", s -> s.merchant() != null && rows(s.merchant(), "offers").stream()
                .anyMatch(row -> ("back/" + sword).equals(text(row, "id")) && text(row, "label").contains(" · bis ")));
        preview("back/" + sword, sword.substring(0, 8));
        pay();
        await("original sword", s -> s.world() != null && s.world().frame().inventory().contains(sword));
        click(Tool.MARKET, "menu", "");
        await("balanced receipt", s -> s.merchant() != null && balance.equals(text(s.merchant(), "message"))
                && rows(s.merchant(), "offers").stream().noneMatch(row -> ("back/" + sword).equals(text(row, "id"))));
    }

    /** Quote an exact selected row with its expected identity or price visible.
     * @param id offer key
     * @param expected fragment of the priced terms
     * @throws Exception on missing terms or render failure
     */
    private void preview(String id, String expected) throws Exception {
        click(Tool.MARKET, "select", id);
        click(Tool.MARKET, "add", id);
        click(Tool.MARKET, "preview", "");
        await("priced selection", s -> s.cartQuote() != null && text(s.cartQuote(), "message").contains(expected));
    }

    /** Press the actual confirmation bound to the exact priced terms.
     * @throws Exception on missing command, booking or projection
     */
    private void pay() throws Exception {
        var id = rendered(() -> text(app.getAccount().getSession().cartQuote(), "key"));
        click(Tool.MARKET, "confirm", id);
        await("payment", s -> s.marketStatus().startsWith("Gebucht · ") && !s.tradeReceipts().present());
    }

    /** Invite the other visitor, verify revision loss, then send the sword in a new agreement.
     * @param sword exact transferable piece
     * @throws Exception on missing peer, incomplete cancellation or render failure
     */
    private void offer(String sword) throws Exception {
        await("exchange partner ready", s -> Files.exists(folder.resolve("trade-listening")));
        invite();
        propose(sword, 1);
        await("peer signature", s -> Files.exists(folder.resolve("trade-signed")));
        propose("", 2);
        await("peer departure", s -> Files.exists(folder.resolve("trade-returned")) && s.exchange() != null
                && text(s.exchange(), "key").isEmpty());
        invite();
        propose(sword, 1);
        await("new peer signature", s -> Files.exists(folder.resolve("trade-final")));
        click(Tool.EXCHANGE, "sign", version(2));
        await("transfer sender", s -> s.exchangeStatus().contains("Tausch gebucht") && s.world() != null
                && !s.world().frame().inventory().contains(sword));
    }

    /** Confirm revision two, observe its withdrawal, leave, then join the eventual exchange.
     * @param sword purchased sword UUID expected in the personal bag
     * @throws Exception on stale consent, readmission or render failure
     */
    private void accept(String sword) throws Exception {
        Files.createFile(folder.resolve("trade-listening"));
        var first = version(2);
        click(Tool.EXCHANGE, "sign", first);
        await("signed revision", s -> signed(s, 2));
        Files.createFile(folder.resolve("trade-signed"));
        await("revision cleared", s -> s.exchange() != null && index(s.exchange(), "revision") == 3 && !signed(s, 3));
        run(AccountSession::leave);
        await("left exchange", s -> s.page() == AccountSession.Page.ROSTER);
        run(s -> s.join(""));
        await("returned to exchange", s -> s.world() != null && desk().camera() != null);
        arrange(Tool.EXCHANGE);
        Files.createFile(folder.resolve("trade-returned"));
        String second = version(2);
        if (Objects.equals(second, first)) throw new AssertionError("old agreement");
        click(Tool.EXCHANGE, "sign", second);
        await("new signature", s -> signed(s, 2));
        Files.createFile(folder.resolve("trade-final"));
        await("transfer recipient", s -> s.world() != null && s.world().frame().inventory().contains(sword)
                && s.exchange() != null && text(s.exchange(), "key").isEmpty()
                && text(s.exchange(), "message").contains("Tausch gebucht"));
    }

    /** Enter the other character's full name through the active SDL editor.
     * @throws Exception on invalid form or render failure
     */
    private void invite() throws Exception {
        click(Tool.EXCHANGE, "name", "");
        event(SDL_EVENT_KEY_DOWN, e -> e.key().key(org.lwjgl.sdl.SDLKeycode.SDLK_A)
                .mod((short) org.lwjgl.sdl.SDLKeycode.SDL_KMOD_CTRL).down(true));
        type("Luna");
        click(Tool.EXCHANGE, "invite", "");
        version(1);
    }

    /** Change the agreed terms exactly once in the current revision.
     * @param id own selected piece or empty for a deliberate gift side
     * @param revision currently displayed revision
     * @throws Exception on concurrent change, rejected mutation or render failure
     */
    private void propose(String id, int revision) throws Exception {
        String key = version(revision);
        if (id.isEmpty()) click(Tool.EXCHANGE, "empty", key);
        else click(Tool.EXCHANGE, "item", key + "/" + id);
        click(Tool.EXCHANGE, "edit", key);
        version(revision + 1);
    }

    /** Wait for an exact exchange revision whose terms can be inspected.
     * @param revision expected common revision
     * @return displayed agreement identity and revision
     * @throws Exception on an incomplete or missing view
     */
    private String version(int revision) throws Exception {
        String step = switch (revision) {
            case 1 -> "exchange invitation";
            case 2 -> "exchange prepared offer";
            case 3 -> "exchange edited offer";
            default -> "exchange revision";
        };
        await(step, s -> s.exchange() != null && index(s.exchange(), "revision") == revision);
        return rendered(() -> {
            var view = app.getAccount().getSession().exchange();
            return text(view, "key") + "/" + index(view, "revision");
        });
    }

    /** Check whether this exact revision has the local player's signature.
     * @param session visit owner
     * @param revision expected revision
     * @return whether the server acknowledges their approval
     */
    private static boolean signed(AccountSession session, int revision) {
        var view = session.exchange();
        return view != null && index(view, "revision") == revision && view.getFieldsOrThrow("signed").getBoolValue();
    }
}
