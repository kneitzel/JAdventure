package org.jadv.client.inventory;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.inventory.ItemTransfer.Action;
import org.jadv.client.inventory.OwnedItems.Piece;
import org.jadv.client.session.Commands;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.ItemOrder;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.jadv.client.workspace.tools.Tools.Tool.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Private item controls of one visit. Only a new release changes ownership. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class AccountItems {
    /** Row height in workspace units. Three rows fit beside the smallest tool's resize grip. */
    private static final int LINE = 26;
    /** Selected item or active tab. */
    private static final Color ACTIVE = new Color(0x235154);
    /** Direct equipment channel. */
    private final Consumer<Command> send;
    /** Conditional owner operations. */
    private final Consumer<ItemOrder> manage;
    /** Stable local label shared with ground items. */
    private final Function<String, String> number;
    /** Explicit request for privileges and storage at the current location. */
    private final Runnable refresh;
    /** Visible local refusals, independent of any receipt. */
    private final Consumer<String> message;
    /** All carried items including contents of bags. */
    private final Sheet inventory = new Sheet();
    /** Storage shares the inventory window. */
    private final Sheet storage = new Sheet();
    /** Equipment may be visible alongside either inventory tab. */
    private final Sheet equipment = new Sheet();
    /** Contents of a single attached bag. */
    private final Sheet bags = new Sheet();
    /** Slot-specific views can be docked next to the switchable bag. */
    private final List<Sheet> pinned = List.of(new Sheet(), new Sheet(), new Sheet());
    /** Load and strength sources. */
    private final Sheet stats = new Sheet();
    /** Active effects and confirmed remaining times. */
    private final Sheet effects = new Sheet();
    /** List showing details or a transfer instead of its rows. */
    private Sheet detailsPage;
    /** Choice bound to the current source, cleared when its release changes. */
    private ItemTransfer transfer;
    /** Transfer interrupted by an update. A queued Enter must never equip a replacement. */
    private Sheet interrupted;
    /** Pressed instance and original revision. */
    private Drag drag;
    /** Skip repeated projection of the same immutable release during camera motion. */
    private Play release;
    /** Optional private supplement last considered with that release. */
    private Struct supplement;
    /** Current owner release. */
    private OwnedItems owned = OwnedItems.EMPTY;
    /** Active inventory tab. */
    private Sheet tab = inventory;
    /** Requested loss, never sent until its own confirmation screen has been painted. */
    private String pending;
    /** Confirmation belongs to the last painted prompt only. */
    private boolean shown;

    /** Withdraw buttons and consent on a change of private data, including loss of contact.
     * @param play current confirmed play or null during withdrawal
     * @param details optional detailed owner view from this visit
     * @return whether the tools need repainting
     */
    boolean update(Play play, Struct details) {
        if (play == release && details == supplement) return false;
        var next = OwnedItems.read(play, details);
        release = play;
        supplement = play == null ? null : details;
        if (next.equals(owned)) return false;
        boolean rowsChanged = next.version() != owned.version() || !next.inventory().equals(owned.inventory())
                || !next.storage().equals(owned.storage()) || !next.equipment().equals(owned.equipment())
                || !next.bank().equals(owned.bank());
        owned = next;
        if (rowsChanged) {
            // Keep the starting revision until release, even if the piece has since vanished.
            if (transfer != null && next != OwnedItems.EMPTY) {
                interrupted = detailsPage;
                message.accept("Inventar geändert. Auswahl abgebrochen.");
            }
            dismiss();
            inventory.update(next.inventory());
            storage.update(next.storage());
            equipment.update(next.equipment());
            chooseBag(0);
            for (int i = 0; i < pinned.size(); i++) pinned.get(i).showBag("Tasche " + (i + 2));
        }
        stats.facts(next.stats());
        effects.facts(next.effects());
        if (next == OwnedItems.EMPTY) {
            tab = inventory;
            interrupted = null;
            drag = null;
        }
        return true;
    }

    /** Forget an outstanding question on a focus, tool or selection change.
     * @return whether the cancellation consumed a question
     */
    public boolean cancel() {
        boolean pressed = drag != null;
        drag = null;
        interrupted = null;
        return dismiss() || pressed;
    }

    /** Withdraw prompts on a new release without rebinding a held pointer.
     * @return whether a prompt was displayed
     */
    private boolean dismiss() {
        boolean asking = pending != null || detailsPage != null;
        if (detailsPage != null) detailsPage.controls.clear();
        detailsPage = null;
        transfer = null;
        if (pending != null) inventory.controls.clear();
        pending = null;
        shown = false;
        return asking;
    }

    /** Look up an item's current list by its enclosing tool.
     * @param tool active tool or null outside the workspace
     * @return current list or null for other tools
     */
    private Sheet sheet(Tool tool) {
        return switch (tool) {
            case INVENTORY -> tab;
            case EQUIPMENT -> equipment;
            case BAGS -> bags;
            case BAG2 -> pinned.get(0);
            case BAG3 -> pinned.get(1);
            case BAG4 -> pinned.get(2);
            case STATS -> stats;
            case EFFECTS -> effects;
            case null, default -> null;
        };
    }

    /** Use only controls drawn for the current tool, selection and revision.
     * @param tool active tool
     * @param body available area
     * @param x design column
     * @param y design row below the menu
     * @param right whether to cancel instead of activating
     */
    void click(Tool tool, Box body, int x, int y, boolean right) {
        var list = sheet(tool);
        interrupted = null;
        drag = null;
        if (list != inventory && pending != null || detailsPage != null && detailsPage != list) dismiss();
        if (!right && list != null && body.equals(list.body) && body.contains(x, y)) {
            for (var button : list.controls) {
                if (button.box().contains(x, y)) {
                    list.controls.clear();
                    button.action().run();
                    if (button.piece() != null && list != storage) {
                        drag = new Drag(tool, button.piece().id(), owned.version(), x, y);
                    }
                    return;
                }
            }
        }
        cancel();
    }

    /** Keep only identity and version across a change to the displayed rows.
     * @param tool origin tool
     * @param id pressed instance
     * @param version inventory revision at press time
     * @param x starting column
     * @param y starting row
     */
    private record Drag(Tool tool, String id, long version, int x, int y) {}

    /** Use the exact source and a currently painted destination, never the replacement at an old index.
     * @param tool destination or null outside the personal tools
     * @param body corresponding area or null
     * @param x workspace column
     * @param y workspace row
     * @return whether the press belonged to a movable row
     */
    public boolean release(Tool tool, Box body, int x, int y) {
        var held = drag;
        drag = null;
        if (held == null) return false;
        if (held.x() == x && held.y() == y) return true;
        var origin = sheet(held.tool());
        var source = origin.current();
        var destination = sheet(tool);
        if (held.version() != owned.version() || source == null || !source.id().equals(held.id())) {
            message.accept("Inventar geändert. Ziehen abgebrochen.");
        } else if (destination == null || body == null || !body.equals(destination.body) || !body.contains(x, y)
                || destination == storage || destination == stats || destination == effects) {
            message.accept("Kein gültiges Ziel. Ziehen abgebrochen.");
        } else {
            var target = destination.drops.stream().filter(c -> c.box().contains(x, y))
                    .map(Control::piece).findFirst().orElse(null);
            if (target != null && target.id().equals(source.id())) return true;
            if (target != null && source.matches(target)) {
                begin(origin, Action.MERGE, target.id());
            } else if (destination.slot != null || destination == equipment && target != null
                    && !target.bag().isEmpty()) {
                var bag = destination.slot != null ? destination.container() : target;
                if (bag == null) message.accept("Erst eine Tasche anlegen.");
                else begin(origin, Action.MOVE, bag.id());
            } else if (destination == equipment && origin != equipment) {
                if (source.wearable()) activate(origin, SDLK_RETURN);
                else message.accept("Stück nicht anlegbar.");
            } else if (destination == inventory && origin == equipment) {
                activate(origin, SDLK_RETURN);
            } else if (destination == inventory && target == null) {
                begin(origin, Action.MOVE, "");
            } else message.accept("Unpassendes Ziel. Gepäck oder Tasche wählen.");
        }
        return true;
    }

    /** Restore the current attached slot, or cycle from there.
     * @param direction signed step, zero to keep the current bag if available
     */
    private void chooseBag(int direction) {
        var attached = owned.bags();
        int index = Math.max(0, attached.indexOf(bags.container()));
        bags.showBag(attached.isEmpty() ? "" : attached.get(Math.floorMod(index + direction, attached.size())).bag());
    }

    /** Move the selection, including in the smallest single-row layout.
     * @param tool active tool
     * @param direction positive down, negative up
     */
    void scroll(Tool tool, int direction) {
        var list = sheet(tool);
        if (list == detailsPage && transfer != null) {
            transfer.change(-Integer.signum(direction));
            list.controls.clear();
            return;
        }
        if (list!=null && list==detailsPage) {
            list.comparisonLine+=Integer.signum(direction);
            return;
        }
        cancel();
        if (list != null) list.select(list.cursor + Integer.signum(direction));
    }

    /** Operate only the active list. Enter never means consent.
     * @param tool active tool
     * @param key SDL key code, without native repeats for actions
     * @return whether the tool consumed the key
     */
    boolean key(Tool tool, int key) {
        var list = sheet(tool);
        if (list == null || owned.version() < 0) return false;
        boolean stale = list == interrupted;
        interrupted = null;
        if (stale && (key == SDLK_RETURN || key == SDLK_KP_ENTER)) return true;
        drag = null;
        if (detailsPage != null && detailsPage != list) dismiss();
        if (transfer != null) return choose(key);
        if (pending != null) {
            var action = pending;
            boolean confirmed = shown && list == inventory && key == SDLK_J;
            cancel();
            if (confirmed) {
                var piece = inventory.current();
                manage.accept(new ItemOrder(Commands.action(action, piece.id()), owned.version(), piece.warning()));
            }
            return true;
        }
        if (list == stats || list == effects) {
            if (key == SDLK_R) refresh.run();
            else if (key == SDLK_UP || key == SDLK_DOWN) scroll(tool, key == SDLK_UP ? -1 : 1);
            else return false;
            return true;
        }
        if (detailsPage != null && (key == SDLK_ESCAPE || key == SDLK_I || key == SDLK_RETURN || key == SDLK_KP_ENTER)) {
            dismiss();
            return true;
        }
        switch (key) {
            case SDLK_I -> {
                if (list.current() != null) {
                    detailsPage = list;
                    list.comparisonLine=0;
                    list.controls.clear();
                }
            }
            case SDLK_V -> begin(list, Action.MOVE, null);
            case SDLK_T -> begin(list, Action.SPLIT, null);
            case SDLK_M -> begin(list, Action.MERGE, null);
            case SDLK_S -> {
                var piece = list.current();
                if (list == storage) message.accept("Erst aus dem Lager holen.");
                else if (piece == null || piece.locked() == null) message.accept("Schutz mit Neu abfragen.");
                else {
                    dismiss();
                    manage.accept(new ItemOrder(Commands.action("lock", piece.id()), owned.version(), "NONE"));
                }
            }
            case SDLK_UP, SDLK_DOWN -> scroll(tool, key == SDLK_UP ? -1 : 1);
            case SDLK_LEFT, SDLK_RIGHT -> {
                dismiss();
                if (tool == BAGS) {
                    chooseBag(key == SDLK_LEFT ? -1 : 1);
                    return true;
                }
                if (tool != INVENTORY) return false;
                tab = key == SDLK_LEFT ? inventory : storage;
                tab.controls.clear();
                if (tab == storage) refresh.run();
            }
            case SDLK_R -> refresh.run();
            case SDLK_RETURN, SDLK_KP_ENTER, SDLK_L, SDLK_B, SDLK_DELETE -> {
                dismiss();
                activate(list, key);
            }
            default -> { return false; }
        }
        return true;
    }

    /** Select a destination by keyboard or by a drop. Only a whole-piece move needs no quantity choice.
     * @param list origin list
     * @param action transfer verb
     * @param target dropped destination, null for keyboard or button selection
     */
    private void begin(Sheet list, Action action, String target) {
        if (list.current() == null) return;
        var choice = new ItemTransfer(owned, list.current(), action, number);
        if (!choice.unavailable().isEmpty()) message.accept(choice.unavailable());
        else if (target != null && !choice.select(target)) message.accept("Ziel nicht verfügbar.");
        else if (target != null && action == Action.MOVE) choice.submit(owned.version(), manage, message);
        else {
            detailsPage = list;
            transfer = choice;
            list.controls.clear();
        }
    }

    /** Adjust only a pending transfer, leaving the server in charge of all eligibility checks.
     * @param key keyboard or corresponding button
     * @return whether the choice consumed the key
     */
    private boolean choose(int key) {
        detailsPage.controls.clear();
        switch (key) {
            case SDLK_LEFT, SDLK_RIGHT -> transfer.cycle(key == SDLK_LEFT ? -1 : 1);
            case SDLK_UP, SDLK_DOWN -> transfer.change(key == SDLK_UP ? 1 : -1);
            case SDLK_HOME, SDLK_END -> transfer.change(key == SDLK_HOME ? -transfer.limit : transfer.limit);
            case SDLK_ESCAPE -> dismiss();
            case SDLK_RETURN, SDLK_KP_ENTER -> {
                var order = transfer;
                dismiss();
                order.submit(owned.version(), manage, message);
            }
            default -> { return false; }
        }
        return true;
    }

    /** Route actions by the piece's confirmed location and rights.
     * @param list current list
     * @param key keyboard or equivalent button action
     */
    private void activate(Sheet list, int key) {
        var piece = list.current();
        if (piece == null) return;
        if (key == SDLK_RETURN || key == SDLK_KP_ENTER) {
            if (list == storage) manage.accept(new ItemOrder(Commands.action("fetch", piece.id()), owned.version(), "NONE"));
            else if (list == equipment || piece.wearable()) {
                send.accept(Commands.action(list == equipment ? "unequip" : "equip", piece.id()));
            }
        } else if (list == inventory) {
            if (key == SDLK_L) {
                if (owned.access()) manage.accept(new ItemOrder(Commands.action("store", piece.id()), owned.version(), "NONE"));
            } else if (!piece.warning().isEmpty()) {
                pending = key == SDLK_B ? "drop" : "destroy";
                list.controls.clear();
            }
        }
    }

    /** Draw navigation, actions and whole pieces in the tool's existing clip.
     * @param g workspace context
     * @param tool active tool
     * @param body available area below its title
     * @return true for the personal item tools while released
     */
    boolean content(Graphics2D g, Tool tool, Box body) {
        var list = sheet(tool);
        if (list == null || owned.version() < 0) return false;
        list.body = body;
        list.controls.clear();
        list.drops.clear();
        if (body.height() < 3 * LINE || body.width() < Tools.MIN_WIDTH - 4) {
            if (list == inventory || list == detailsPage) cancel();
            label(g, "Werkzeug vergrößern", body.x() + 5, body.y() + 17, 12, LIGHT);
        } else if (pending != null && list == inventory) {
            question(g, body);
        } else if (list == detailsPage) {
            if (transfer == null) list.info(g, tool);
            else list.choice(g, tool);
        } else if (list == stats || list == effects) {
            list.readout(g, tool);
        } else {
            list.draw(g, tool);
        }
        return true;
    }

    /** Keep number and quantity before a potentially long name.
     * @param piece selected or visible item
     * @return instance label and stack size
     */
    private String caption(Piece piece) {
        return number.apply(piece.id()) + "   " + piece.units() + "× " + piece.name();
    }

    /** Display consent below the original action row so a double click cannot confirm it.
     * @param g workspace graphics
     * @param body inventory area
     */
    private void question(Graphics2D g, Box body) {
        var piece = inventory.current();
        String warning = piece.warning().equals("VALUABLE") ? "Wertvoll! " : "";
        String question = pending.equals("drop") ? "Auf den Boden?" : "Jetzt zerstören?";
        text(g, body, 0, warning + question, GOLD);
        text(g, body, LINE, caption(piece), CREAM);
        int half = body.width() / 2;
        inventory.button(g, INVENTORY, 20, 2 * LINE, half - 20, "Nein · Esc", SDLK_ESCAPE, LIGHT);
        inventory.button(g, INVENTORY, half, 2 * LINE, half - 20, "Ja · J", SDLK_J, GOLD);
        shown = true;
    }

    /** Centre a short label, truncating only the tail on narrow tools.
     * @param g workspace graphics
     * @param box available columns and origin
     * @param offset row offset from the top
     * @param value visible label
     * @param ink foreground colour
     */
    private static void text(Graphics2D g, Box box, int offset, String value, Color ink) {
        int size = box.width() < 64 ? 10 : 12;
        var metrics = g.getFontMetrics(new Font(Font.SANS_SERIF, Font.BOLD, size));
        int length = value.length();
        while (length > 0 && metrics.stringWidth(value) > box.width() - 3) {
            length = value.offsetByCodePoints(length, -1);
            value = value.substring(0, length) + "…";
        }
        label(g, value, box.x() + (box.width() - metrics.stringWidth(value)) / 2, box.y() + offset + 17, size, ink);
    }

    /** A painted target. Disabled actions have no target.
     * @param box hit area in workspace coordinates
     * @param action dispatch through the same checks as a key
     * @param piece item row or null for a button
     */
    private record Control(Box box, Runnable action, Piece piece) {}

    /** One scrollable list with its last painted targets. */
    @lombok.NoArgsConstructor(access = AccessLevel.PRIVATE)
    private final class Sheet {
        /** Numbered slot for bag views, blank if no bag is attached and null on other tools. */
        private String slot;
        /** Current private rows. */
        private List<Piece> rows = List.of();
        /** Hit regions belonging to these rows. */
        private final List<Control> controls = new ArrayList<>();
        /** Painted rows remain available as drop targets after a press changes the selection. */
        private final List<Control> drops = new ArrayList<>();
        /** Optional list of values, independent of item identity. */
        private List<String> facts = List.of();
        /** Display lines after wrapping to the last painted width. */
        private List<String> lines = List.of();
        /** Width used to keep a long source and its contribution readable. */
        private int lineWidth;
        /** Body used for the last paint. */
        private Box body;
        /** Index of the selected piece. */
        private int cursor;
        /** Index of the first displayed row. */
        private int first;
        /** First visible line of the selected piece's comparison. */
        private int comparisonLine;

        /** Resolve the active bag from the matching read only.
         * @return container or null when none is attached
         */
        Piece container() {
            return owned.bags().stream().filter(p -> p.bag().equals(slot)).findFirst().orElse(null);
        }

        /** Replace the contents of a single, independently dockable slot.
         * @param position confirmed slot name or blank if no bag is attached
         */
        void showBag(String position) {
            slot = position;
            update(container() == null ? List.of() : owned.contents(position));
        }

        /** Preserve the selected instance as other pieces appear or disappear.
         * @param next latest private rows
         */
        void update(List<Piece> next) {
            var before = current();
            rows = next;
            drops.clear();
            if (before != null) {
                for (int i = 0; i < next.size(); i++) {
                    if (next.get(i).id().equals(before.id())) {
                        select(i);
                        return;
                    }
                }
            }
            select(cursor);
        }

        /** Read the whole selected piece.
         * @return current selection or null on an empty sheet
         */
        Piece current() { return rows.isEmpty() ? null : rows.get(cursor); }

        /** Invalidate clicks from a different selection.
         * @param index desired row, clamped to the available range
         */
        void select(int index) {
            cursor = Math.clamp(index, 0, Math.max(0, Math.max(rows.size(), lines.size()) - 1));
            controls.clear();
        }

        /** Forget obsolete capture targets and clamp the first visible line on a new read.
         * @param next approved source or effect lines
         */
        void facts(List<String> next) {
            if (facts.equals(next)) return;
            facts = next;
            lines = List.of();
            lineWidth = 0;
            controls.clear();
            if (next.isEmpty()) cursor = 0;
        }

        /** Preserve the final modifier and remaining time even for a long label in a narrow dock.
         * @param g context with the current font metrics
         */
        private void wrap(Graphics2D g) {
            if (lineWidth == body.width()) return;
            lineWidth = body.width();
            var metrics = g.getFontMetrics(new Font(Font.SANS_SERIF, Font.BOLD, 12));
            var wrapped = new ArrayList<String>();
            for (var fact : facts) {
                int start = 0;
                int end = 0;
                while (end < fact.length()) {
                    int next = fact.offsetByCodePoints(end, 1);
                    if (end > start && metrics.stringWidth(fact.substring(start, next)) > lineWidth - 8) {
                        int space = fact.lastIndexOf(' ', end);
                        int cut = space > start ? space : end;
                        wrapped.add(fact.substring(start, cut));
                        start = space > start ? cut + 1 : end;
                    }
                    end = next;
                }
                if (start < end) wrapped.add(fact.substring(start));
            }
            lines = wrapped;
        }

        /** Present server-released fields only. Narrow panels can reach every line by wheel or arrow.
         * @param g workspace context
         * @param tool values or effects
         */
        void readout(Graphics2D g, Tool tool) {
            wrap(g);
            int width = body.width();
            int count = body.height() / LINE - 1;
            int last = Math.max(0, lines.size() - count);
            cursor = Math.min(cursor, last);
            String title = this == stats ? "Last und Kraft" : "Restzeit";
            text(g, new Box(body.x(), body.y(), width - 96, LINE), 0, title, GOLD);
            button(g, tool, width - 96, 0, 44, "Neu", SDLK_R, LIGHT);
            button(g, tool, width - 52, 0, 26, "↑", SDLK_UP, cursor > 0 ? GOLD : null);
            button(g, tool, width - 26, 0, 26, "↓", SDLK_DOWN, cursor < last ? GOLD : null);
            if (lines.isEmpty()) {
                text(g, body, LINE, this == effects && !owned.bank().isEmpty()
                        ? "Keine aktiven Effekte" : "Details mit Neu abfragen", CREAM);
            }
            for (int i = cursor; i < Math.min(lines.size(), cursor + count); i++) {
                String line = lines.get(i);
                text(g, body, LINE * (1 + i - cursor), line, line.equals("Quellen") ? GOLD : CREAM);
            }
        }

        /** Put grade and mass first, including on the smallest body.
         * @param g workspace context
         * @param tool containing tool
         */
        void info(Graphics2D g, Tool tool) {
            var piece = current();
            int width = body.width();
            String grade = piece.grade().isEmpty() ? "Details mit Neu" : piece.grade();
            String mass = piece.mass() < 0 ? "" : " · " + piece.mass() + " g";
            text(g, body, 0, grade + mass, piece.colour());
            boolean carried = this == inventory || slot != null;
            boolean stack = carried && piece.stack() && !piece.protectedItem();
            String lock = Boolean.TRUE.equals(piece.locked()) ? "Entsperren" : "Schützen";
            button(g, tool, 0, LINE, 57, lock, SDLK_S, this == storage || piece.locked() == null ? null : GOLD);
            button(g, tool, 57, LINE, 39, "Teilen", SDLK_T, stack && piece.units() > 1 ? GOLD : null);
            button(g, tool, 96, LINE, width - 146, "Bewegen", SDLK_V, carried && !piece.container() ? GOLD : null);
            button(g, tool, width - 50, LINE, 50, "Bündeln", SDLK_M, stack ? GOLD : null);
            String place = piece.bag().isEmpty() ? piece.place() : piece.bag();
            text(g, new Box(body.x() + 18, body.y(), width - 91, LINE), 2 * LINE,
                    number.apply(piece.id()) + " · " + place, LIGHT);
            button(g, tool, width - 73, 2 * LINE, 53, "Zurück", SDLK_ESCAPE, LIGHT);
            var comparison=piece.comparison();
            if (comparison!=null) {
                var lines=new ArrayList<ItemComparisonView.Text>();
                lines.add(comparison.summary());
                lines.addAll(comparison.details());
                int height=Math.max(0,body.height()/LINE-3);
                comparisonLine=Math.clamp(comparisonLine,0,Math.max(0,lines.size()-height));
                for (int line=0;line<height && comparisonLine+line<lines.size();line++) {
                    var entry=lines.get(comparisonLine+line);
                    text(g,body,(3+line)*LINE,entry.label(),entry.ink()==null?CREAM:entry.ink());
                }
            } else if (body.height()>=4*LINE) text(g,body,3*LINE,caption(piece),CREAM);
        }

        /** Combine destination and amount selection without requiring more than three rows.
         * @param g workspace context
         * @param tool containing tool
         */
        void choice(Graphics2D g, Tool tool) {
            int width = body.width();
            var middle = new Box(body.x() + 26, body.y(), width - 52, LINE);
            boolean split = transfer.action == Action.SPLIT;
            boolean move = transfer.action == Action.MOVE;
            String title = transfer.action.label;
            text(g, middle, 0, transfer.label(), CREAM);
            if (!split) {
                button(g, tool, 0, 0, 26, "←", SDLK_LEFT, GOLD);
                button(g, tool, width - 26, 0, 26, "→", SDLK_RIGHT, GOLD);
            }
            String from = number.apply(transfer.source.id()) + " · ";
            if (move || !transfer.refusal().isEmpty()) text(g, body, LINE, from + (transfer.refusal().isEmpty() ? "Ganzes Stück" : transfer.refusal()), LIGHT);
            else {
                text(g, middle, LINE, from + transfer.units() + " / " + transfer.source.units(), LIGHT);
                button(g, tool, 0, LINE, 26, "−", SDLK_DOWN, transfer.units() > 1 ? GOLD : null);
                button(g, tool, width - 26, LINE, 26, "+", SDLK_UP, transfer.units() < transfer.limit ? GOLD : null);
            }
            int half = width / 2;
            button(g, tool, 20, 2 * LINE, half - 20, "Zurück", SDLK_ESCAPE, LIGHT);
            button(g, tool, half, 2 * LINE, half - 20, title, SDLK_RETURN, transfer.refusal().isEmpty() ? GOLD : null);
        }

        /** Draw navigation and a direct route to details, leaving the second row for actions.
         * @param g workspace graphics
         * @param tool containing tool
         */
        private void navigation(Graphics2D g, Tool tool) {
            int width = body.width();
            if (tool == INVENTORY) {
                button(g, tool, 0, 0, 49, "Gepäck", SDLK_LEFT, this == inventory ? GOLD : LIGHT);
                button(g, tool, 49, 0, width - 156, "Lager", SDLK_RIGHT, this == storage ? GOLD : LIGHT);
            } else if (tool == BAGS) {
                var ink = owned.bags().size() > 1 ? GOLD : null;
                button(g, tool, 0, 0, 25, "←", SDLK_LEFT, ink);
                text(g, new Box(body.x() + 25, body.y(), width - 132, LINE), 0, slot.isEmpty() ? "Taschen" : slot, LIGHT);
                button(g, tool, width - 107, 0, 25, "→", SDLK_RIGHT, ink);
            } else {
                String heading = slot == null ? "Angelegt · " + rows.size() : slot;
                text(g, new Box(body.x(), body.y(), width - 107, LINE), 0, heading, LIGHT);
            }
            if (tool != BAGS) button(g, tool, width - 107, 0, 25, "Neu", SDLK_R, LIGHT);
            button(g, tool, width - 82, 0, 30, "Info", SDLK_I, rows.isEmpty() ? null : GOLD);
            button(g, tool, width - 52, 0, 26, "↑", SDLK_UP, cursor > 0 ? GOLD : null);
            button(g, tool, width - 26, 0, 26, "↓", SDLK_DOWN, cursor + 1 < rows.size() ? GOLD : null);
        }

        /** Draw one line of current choices and the active slice of private pieces.
         * @param g workspace graphics
         * @param tool containing tool
         */
        void draw(Graphics2D g, Tool tool) {
            int width = body.width();
            boolean footer = body.height() >= 4 * LINE;
            int count = body.height() / LINE - (footer ? 3 : 2);
            int available = Math.max(0, rows.size() - count);
            first = Math.clamp(first, Math.max(0, cursor + 1 - count), Math.min(cursor, available));
            navigation(g, tool);
            var piece = current();
            if (slot != null) {
                var bag = container();
                if (bag == null) {
                    String empty = this == bags ? "Keine Tasche angelegt" : slot + " nicht belegt";
                    text(g, body, LINE, owned.bank().isEmpty() ? "Details im Stand laden" : empty, CREAM);
                    button(g, tool, 20, 2 * LINE, width - 40, "Neu", SDLK_R, LIGHT);
                    return;
                }
                text(g, new Box(body.x(), body.y(), width - 52, LINE), LINE, rows.size() + "/8 · " + bag.name(), bag.colour());
                button(g, tool, width - 52, LINE, 52, "Anlegen", SDLK_RETURN, piece != null && piece.wearable() ? GOLD : null);
                if (piece == null) {
                    text(g, body, 2 * LINE, bag.type().equals("quiver") ? "Leer · nur Pfeile" : "Leer · hier ablegen", LIGHT);
                    return;
                }
            } else if (piece == null) {
                String empty = this == equipment ? "Nichts angelegt" : this == inventory ? "Inventar leer"
                        : owned.access() ? "Lager leer" : owned.bank().isEmpty() ? "Lager mit Neu abfragen" : owned.bank();
                text(g, body, LINE, empty, CREAM);
                return;
            } else if (this == inventory) {
                int part = width / 4;
                button(g, tool, 0, LINE, part, "Anlegen", SDLK_RETURN, piece.wearable() ? GOLD : null);
                button(g, tool, part, LINE, part, "Lagern", SDLK_L, owned.access() ? GOLD : null);
                Color risk = piece.warning().isEmpty() ? null : CREAM;
                button(g, tool, part * 2, LINE, part, "Boden", SDLK_B, risk);
                button(g, tool, part * 3, LINE, width - part * 3, "Löschen", SDLK_DELETE, risk);
            } else {
                button(g, tool, 0, LINE, width, this == storage ? "Holen" : "Ablegen", SDLK_RETURN, GOLD);
            }
            if (footer) {
                var summary = new Box(body.x() + 20, body.y() + body.height() - LINE, width - 40, LINE);
                String status = (cursor + 1) + " / " + rows.size();
                if (piece.protectedItem()) status += " · Geschützt";
                else if (piece.mass() >= 0) status = piece.grade() + " · " + piece.mass() + " g";
                else if (owned.bank().isEmpty()) status += " · Details mit Neu";
                var comparison=piece.comparison();
                if (comparison!=null && !piece.protectedItem()) {
                    var entry=comparison.summary();
                    text(g,summary,0,entry.label(),entry.ink()==null?CREAM:entry.ink());
                } else text(g, summary, 0, status, piece.colour());
            }
            for (int i = first; i < Math.min(rows.size(), first + count); i++) {
                int row = i;
                int offset = (2 + i - first) * LINE;
                int inset = offset + LINE > body.height() - 20 ? 20 : 2;
                var area = new Box(body.x() + inset, body.y() + offset, width - 2 * inset, LINE);
                var entry = rows.get(i);
                String badge = entry.bag().isEmpty() ? "" : entry.bag() + " · ";
                paint(g, area, badge + caption(entry) + (entry.protectedItem() ? " · Geschützt" : ""),
                        entry.colour(), i == cursor);
                var control = new Control(area, () -> select(row), entry);
                controls.add(control);
                drops.add(control);
            }
        }

        /** Link an enabled control to its keyboard action.
         * @param g workspace graphics
         * @param tool enclosing tool
         * @param x relative column
         * @param y relative row
         * @param width available columns
         * @param label visible text
         * @param code matching key
         * @param ink foreground or null when disabled
         */
        void button(Graphics2D g, Tool tool, int x, int y, int width, String label, int code, Color ink) {
            var box = new Box(body.x() + x, body.y() + y, width, LINE);
            boolean selected = transfer == null && (code == SDLK_LEFT && this == inventory || code == SDLK_RIGHT && this == storage);
            paint(g, box, label, ink == null ? Color.GRAY : ink, selected);
            if (ink != null) controls.add(new Control(box, () -> key(tool, code), null));
        }

        /** Draw a complete clickable line inside its bounds.
         * @param g workspace graphics
         * @param box target bounds
         * @param label visible caption
         * @param ink foreground
         * @param selected whether to highlight the background
         */
        private void paint(Graphics2D g, Box box, String label, Color ink, boolean selected) {
            g.setColor(selected ? ACTIVE : DARK);
            g.fillRoundRect(box.x() + 1, box.y() + 1, box.width() - 2, LINE - 2, 7, 7);
            text(g, box, 0, label, ink);
        }
    }
}
