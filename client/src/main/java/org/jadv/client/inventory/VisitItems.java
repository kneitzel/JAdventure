package org.jadv.client.inventory;

import java.awt.Graphics2D;
import java.util.EnumSet;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jadv.client.career.Outfits;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.session.Commands;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.Point;

/** Connect one release's ground, private tools and historical replies without inferring ownership. */
@Accessors(fluent = true)
public final class VisitItems {
    /** Character tools that consume the private read. */
    private static final EnumSet<Tool> DETAILS = EnumSet.of(Tool.INVENTORY, Tool.EQUIPMENT, Tool.STATS,
            Tool.EFFECTS, Tool.BAGS, Tool.BAG2, Tool.BAG3, Tool.BAG4, Tool.CHARACTER);
    /** Timed owner data uses seconds. Request it only with a relevant panel visible. */
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);
    /** Ordered account connection. */
    private final AccountSession session;
    /** Local feedback and movement marker. */
    private final Actions actions;
    /** Ground labels share instance numbers with both personal tools. */
    @Getter(AccessLevel.PUBLIC)
    private final GroundItems ground = new GroundItems();
    /** Visible rows exist only while this release is current. */
    @Getter(AccessLevel.PUBLIC)
    private final AccountItems tools;
    /** Position, contact and revision at the latest stationary read. */
    private long observed = -1;
    /** Actual release used to draw the controls. */
    private Play displayed;
    /** One notification per newly recovered receipt. */
    private InventoryResult announced;
    /** Persistent character bindings, never storage contents. */
    @Getter(AccessLevel.PUBLIC)
    private final Hotkeys hotkeys;
    /** Trainer controls for the same character. */
    private final Outfits outfits;
    /** All interested tabs on this frame. */
    private EnumSet<Tool> open = EnumSet.noneOf(Tool.class);
    /** Monotonic time of the last attempt to refresh a timed display. */
    private long checked;
    /** Review the saved selection once the trainer acknowledges it. */
    private boolean saving;

    /** Bind callbacks to this visit only.
     * @param session active owner
     * @param actions current action controller
     * @param hero admitted character
     */
    public VisitItems(AccountSession session, Actions actions, Hero hero) {
        this.session = session;
        this.actions = actions;
        tools = new AccountItems(this::send, this::manage, ground::number, this::refresh, actions::message);
        hotkeys = new Hotkeys(session.profile(), hero.id(), this::send, actions::message, ground::number);
        actions.restore(hotkeys);
        outfits = new Outfits(hero, selection -> {
            if (session.outfit(selection)) {
                saving = selection.save();
                actions.message("");
            } else actions.message("Satz nicht gesendet. Freigabe prüfen.");
        }, this::refresh);
    }

    /** Request detail only after pointing at a separate, currently identified loose piece. */
    public void hoverGround(int x,int y) { session.hoverGround(ground.hover(x,y)); }

    /** Identify tools with personal keyboard and pointer controls.
     * @param tool active tab, possibly absent
     * @return whether the body belongs to this visit's personal tools
     */
    public static boolean handles(Tool tool) {
        return DETAILS.contains(tool) || tool == Tool.SHORTCUTS;
    }

    /** Dispatch a key to one active tool.
     * @param tool active tab
     * @param key SDL key code
     * @return whether the key belonged to that tool
     */
    public boolean key(Tool tool, int key) {
        return switch (tool) {
            case CHARACTER -> outfits.key(key);
            case SHORTCUTS -> hotkeys.key(tool, key);
            default -> tools.key(tool, key);
        };
    }

    /** Navigate a visible personal view.
     * @param tool active tab
     * @param direction signed row change
     */
    public void scroll(Tool tool, int direction) {
        switch (tool) {
            case CHARACTER -> outfits.scroll(direction);
            case SHORTCUTS -> hotkeys.scroll(direction);
            default -> tools.scroll(tool, direction);
        }
    }

    /** Activate a painted target in the current body.
     * @param tool active tab
     * @param body area below the title
     * @param x design column
     * @param y design row
     * @param right whether the secondary button was pressed
     */
    public void click(Tool tool, Box body, int x, int y, boolean right) {
        if (tool == Tool.CHARACTER || tool == Tool.SHORTCUTS) tools.cancel();
        switch (tool) {
            case CHARACTER -> { if (!right) outfits.click(body, x, y); }
            case SHORTCUTS -> hotkeys.click(body, x, y, right);
            default -> tools.click(tool, body, x, y, right);
        }
    }

    /** Render one personal tool, allowing the ordinary character sheet underneath.
     * @param g clipped graphics
     * @param tool active tab
     * @param body area below the title
     * @return whether the body is complete
     */
    public boolean content(Graphics2D g, Tool tool, Box body) {
        return switch (tool) {
            case CHARACTER -> outfits.draw(g, body);
            case SHORTCUTS -> {
                hotkeys.draw(g, body);
                yield true;
            }
            default -> tools.content(g, tool, body);
        };
    }

    /** Reconcile labels, owner rows and a historical acknowledgement independently.
     * @param desk current layout
     * @param play complete personal state
     * @param self confirmed player
     * @param camera current projection
     * @param now monotonic display time in nanoseconds
     * @return whether the overlay needs repainting
     */
    public boolean update(Tools desk, Play play, Actor self, CameraRig camera, long now) {
        displayed = play;
        boolean changed = ground.update(play.frame(), camera);
        changed |= ground.comparison(session.groundComparison());
        changed |= hotkeys.update(play);
        var visible = EnumSet.noneOf(Tool.class);
        for (var group : desk.groups()) {
            if (!group.collapsed() && DETAILS.contains(group.active())) visible.add(group.active());
        }
        if (!outfits.open()) visible.remove(Tool.CHARACTER);
        if (!open.equals(visible)) {
            tools.cancel();
            open = visible;
            if (open.isEmpty()) session.forgetItems();
            observed = -1;
            changed = true;
        }
        if (saving && !session.saving()) {
            saving = false;
            observed = -1;
            session.forgetItems();
        }
        boolean timed = open.contains(Tool.EFFECTS) || open.contains(Tool.STATS) || open.contains(Tool.CHARACTER);
        if (self.target() != null) observed = -1;
        else if (!open.isEmpty() && session.uncertain() == null && !session.saving()
                && (observed != session.itemChanges() || timed && now - checked >= SECOND)) {
            observed = session.itemChanges();
            checked = now;
            session.readItems();
        }
        var result = session.receipt();
        if (result != null && !Objects.equals(result, announced)) {
            announced = result;
            actions.message(confirmation(result, play.inventoryRevision()));
        }
        var details = open.isEmpty() ? null : timed ? session.recentItems(now) : session.items();
        changed |= outfits.update(play.inventoryRevision(), open.contains(Tool.CHARACTER) ? details : null);
        return tools.update(open.isEmpty() ? null : play, details) || changed;
    }

    /** Distinguish a recorded result from a current possession.
     * @param receipt correlated historical response
     * @param current confirmed private revision
     * @return safe local feedback independent of the server's free text
     */
    String confirmation(InventoryResult receipt, long current) {
        String operation = switch (receipt.action()) {
            case "take" -> "Aufnahme";
            case "equip" -> "Anlegen";
            case "unequip" -> "Ausziehen";
            case "store" -> "Einlagern";
            case "fetch" -> "Abholen";
            case "drop" -> "Bodenablage";
            case "destroy" -> "Zerstören";
            case "split" -> "Teilen";
            case "merge" -> "Zusammenführen";
            case "move" -> "Verschieben";
            case "lock" -> "Schutzänderung";
            case "gearApply" -> "Satzwechsel";
            default -> "Besitz";
        };
        String suffix = current < receipt.revision() ? " · Abgleich läuft"
                : current > receipt.revision() ? " · Inventar inzwischen geändert" : "";
        String instance = "gearApply".equals(receipt.action()) ? "" : " " + ground.number(receipt.item());
        return operation + instance + " bestätigt" + suffix;
    }

    /** Request private details only from an active owner view. */
    private void refresh() {
        if (session.needsLookup()) {
            if (session.retryReceipt()) actions.message("Beleg wird geprüft …");
        } else if (session.uncertain() != null) actions.message("Erst die Besitzantwort abwarten.");
        else if (!session.readItems()) actions.message("Details noch offen. Im Stand erneut prüfen.");
    }

    /** Retire a confirmation and its source when the release disappears. */
    public void withdraw() {
        displayed = null;
        hotkeys.update(null);
        outfits.update(-1, null);
        tools.update(null, null);
        tools.cancel();
        session.forgetItems();
    }

    /** Admit the exact ground instance under this click, including a non-weapon token.
     * @param x absolute design column
     * @param y absolute design row
     * @return whether the click hit an offer
     */
    public boolean take(int x, int y) {
        String id = ground.hit(x, y);
        if (id == null) return false;
        send(Commands.action("take", id));
        return true;
    }

    /** Recheck a ground or equipment click against the latest release.
     * @param intent single instance command
     */
    private void send(Command intent) {
        var current = session.world();
        if (current == null || displayed == null || !Objects.equals(displayed.inventoryRevision(), current.inventoryRevision())) {
            actions.message("Ansicht geändert. Bitte erneut wählen.");
            return;
        }
        var destination = current.frame().ground().get(intent.item());
        if ("take".equals(intent.op()) && (destination == null
                || !destination.equals(displayed.frame().ground().get(intent.item())))) {
            actions.message("Stück nicht mehr am Ziel.");
            return;
        }
        if ("take".equals(intent.op()) && org.jadv.protocol.model.QuestFlower.TYPE.equals(current.frame().types().get(intent.item()))) {
            String key=intent.item();
            if (!org.jadv.protocol.model.QuestFlower.TYPE.equals(displayed.frame().types().get(key))
                    || !session.play(Commands.action("gather",key))) actions.message("Sammeln nicht bestätigt.");
            return;
        }
        actions.item(intent, displayed, destination);
    }

    /** Pass loss confirmation and the exact revision previously shown by the tool.
     * @param order confirmed instance and a single private precondition
     */
    private void manage(ItemOrder order) {
        if (session.manage(order)) actions.message("");
        else actions.message("Auftrag nicht gesendet. Inventar prüfen.");
    }

    /** Local operations available to the inventory controls. */
    public interface Actions {
        /** @param keys saved bindings for this character */
        void restore(Hotkeys keys);
        /** @param intent item interaction
         * @param displayed confirmed personal release
         * @param point optional ground destination */
        void item(Command intent, Play displayed, Point point);
        /** @param text local input feedback */
        void message(String text);
    }
}
