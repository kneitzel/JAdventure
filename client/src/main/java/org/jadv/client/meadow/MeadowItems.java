package org.jadv.client.meadow;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.inventory.GroundItems;
import org.jadv.client.session.Commands;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.ItemType;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** One local visit. Only a confirmed frame can move a piece between the ground and the two tools. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class MeadowItems {
    /** Order of the four physical attachments, independent of the order of the equipment set. */
    private static final List<String> SLOTS = List.of("chest", "legs", "main", "off");
    /** Distinguish the keyboard cursor from the rest of the rows. */
    private static final Color ACTIVE = new Color(0x235154);
    /** Only the local session can submit these intentions. */
    private final Consumer<Command> send;
    /** Shared labels for the ground and the two private tools. */
    @lombok.Getter(value = AccessLevel.PACKAGE)
    @lombok.experimental.Accessors(fluent = true)
    private final GroundItems ground = new GroundItems();
    /** Private unequipped pieces. */
    private final Sheet inventory = new Sheet("equip", "Anlegen");
    /** Public equipment of this player only. */
    private final Sheet equipment = new Sheet("unequip", "Ablegen");
    /** Personal collectibles in the current local snapshot. */
    private Set<String> flowers=Set.of();
    /** Last confirmed inventory, independent of movement and animation revisions. */
    private Set<String> carried = Set.of();
    /** Last confirmed worn pieces, null until the four slot rows are initialised. */
    private Set<String> worn;
    /** One inventory piece or one equipment slot.
     * @param id permanent instance ID, null for a free slot
     * @param name item name or empty state
     * @param detail slot and local number
     */
    private record Row(String id, String name, String detail) {}

    /** Reconcile the two lists and project loose pieces after the camera update.
     * @param frame translated local release with observation zero reserved for the player
     * @param camera current view
     * @return whether the overlay needs repainting
     * @throws java.util.NoSuchElementException if an unvalidated frame has no local actor
     */
    boolean update(Frame frame, CameraRig camera) {
        var self = frame.actors().stream().filter(actor -> actor.observation() == 0).findFirst().orElseThrow();
        boolean changed = false;
        // A permanent instance cannot change its type during a local visit.
        if (!self.equipped().equals(worn)) {
            worn = self.equipped();
            var slots = new HashMap<String, Row>();
            for (String id : worn.stream().sorted().toList()) {
                var type = Game.ITEM_TYPES.get(frame.types().get(id));
                for (String slot : type.slots()) slots.put(slot, row(id, type, slotName(slot)));
            }
            equipment.update(SLOTS.stream().map(slot ->
                    slots.getOrDefault(slot, new Row(null, "Frei", slotName(slot)))).toList());
            changed = true;
        }
        if (!frame.inventory().equals(carried)) {
            carried = frame.inventory();
            inventory.update(carried.stream().sorted().map(id -> {
                var type = Game.ITEM_TYPES.get(frame.types().get(id));
                return row(id, type, type.slots().isEmpty() ? "Gegenstand" : type.slots().size() == 2 ? "Beide Hände" : slotName(type.slots().getFirst()));
            }).sorted(Comparator.comparingLong(row -> ground.ordinal(row.id()))).toList());
            changed = true;
        }
        flowers=frame.ground().keySet().stream().filter(id->org.jadv.protocol.model.QuestFlower.TYPE.equals(frame.types().get(id)))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return ground.update(frame, camera) || changed;
    }

    /** Resolve the human attachment.
     * @param slot local equipment slot key
     * @return German slot label
     * @throws IllegalArgumentException for an unsupported slot
     */
    private static String slotName(String slot) {
        return switch (slot) {
            case "chest" -> "Brust";
            case "legs" -> "Beine";
            case "main" -> "Haupthand";
            case "off" -> "Nebenhand";
            default -> throw new IllegalArgumentException(slot);
        };
    }

    /** Caption one placement of an owned piece.
     * @param id permanent instance ID
     * @param type released catalogue definition
     * @param slot human-readable attachment
     * @return one interactive row
     */
    private Row row(String id, ItemType type, String slot) {
        return new Row(id, type.name(), ground.number(id) + " · " + slot);
    }

    /** Draw ground labels in absolute design coordinates.
     * @param g drawing context at the top left of the window
     */
    void draw(Graphics2D g) {
        ground.draw(g);
    }

    /** Prefer captions over bodies underneath, in reverse paint order.
     * @param x absolute design column
     * @param y absolute design row
     * @return whether a pickup was requested
     */
    boolean take(int x, int y) {
        String id = ground.hit(x, y);
        if (id == null) return false;
        send.accept(Commands.action(flowers.contains(id)?"gather":"take",id));
        return true;
    }

    /** Look up the independent state of a tool.
     * @param tool active workspace tab
     * @return item sheet or null for unrelated tools
     */
    private Sheet sheet(Tool tool) {
        return tool == Tool.INVENTORY ? inventory : tool == Tool.EQUIPMENT ? equipment : null;
    }

    /** Paint one tool inside its existing clip.
     * @param g drawing context translated below the menu
     * @param tool active tab
     * @param body available area
     */
    void content(Graphics2D g, Tool tool, Box body) {
        var sheet = sheet(tool);
        if (sheet != null) sheet.draw(g, body);
    }

    /** Dispatch a row or a scrolling arrow.
     * @param tool active tab
     * @param body available area
     * @param x design column
     * @param y design row below the menu
     */
    void click(Tool tool, Box body, int x, int y) {
        var sheet = sheet(tool);
        if (sheet != null && body.contains(x, y)) sheet.click(body, x, y);
    }

    /** Scroll independently of the camera.
     * @param tool active tab
     * @param delta row increment, positive downwards
     */
    void scroll(Tool tool, int delta) {
        var sheet = sheet(tool);
        if (sheet != null) sheet.scroll(delta);
    }

    /** Navigate the active sheet only.
     * @param tool active tab
     * @param key SDL key code
     * @return whether the key belongs to the tool
     */
    boolean key(Tool tool, int key) {
        var sheet = sheet(tool);
        if (sheet == null) return false;
        switch (key) {
            case SDLK_UP -> sheet.select(sheet.cursor - 1);
            case SDLK_DOWN -> sheet.select(sheet.cursor + 1);
            case SDLK_RETURN, SDLK_KP_ENTER -> sheet.activate();
            default -> { return false; }
        }
        return true;
    }

    /** Shared tool layout with an independent selection and scrolling position per tab. */
    @RequiredArgsConstructor
    private final class Sheet {
        /** Summary and scrolling arrows. */
        private static final int HEADER = 26;
        /** Two lines remain readable at minimum group width. */
        private static final int ROW = 44;
        /** Wire operation. */
        private final String operation;
        /** Visible intent. */
        private final String action;
        /** Confirmed rows. */
        private List<Row> rows = List.of();
        /** Index of first visible row. */
        private int first;
        /** Active row for Enter. */
        private int cursor;
        /** Maximum rows in the most recent layout. */
        private int capacity = 1;

        /** Retain the selected instance as earlier rows disappear.
         * @param next latest released rows
         */
        void update(List<Row> next) {
            int keep = rows.isEmpty() ? -1 : next.indexOf(rows.get(cursor));
            rows = next;
            select(keep < 0 ? cursor : keep);
        }

        /** Reveal the chosen row without leaving blank space at the end of the list.
         * @param index desired row
         */
        void select(int index) {
            cursor = Math.clamp(index, 0, Math.max(0, rows.size() - 1));
            first = Math.clamp(first, Math.max(0, cursor + 1 - capacity), Math.min(cursor, Math.max(0, rows.size() - capacity)));
        }

        /** Keep the selection inside the newly visible range.
         * @param delta row increment
         */
        void scroll(int delta) {
            first = Math.clamp((long) first + delta, 0, Math.max(0, rows.size() - capacity));
            select(Math.clamp(cursor, first, first + capacity - 1));
        }

        /** Submit exactly one instance ID, even when two slots refer to it. */
        void activate() {
            if (rows.isEmpty()) return;
            var id = rows.get(cursor).id();
            if (id != null) send.accept(Commands.action(operation, id));
        }

        /** Fit complete rows and reserve a footer for a permanent ID on larger sheets.
         * @param body available area
         */
        void layout(Box body) {
            capacity = Math.max(1, (body.height() - HEADER - (body.height() >= 170 ? 46 : 0)) / ROW);
            select(cursor);
        }

        /** Interpret a pointer press in the same layout as the drawing.
         * @param body available area
         * @param x design column
         * @param y design row below the menu
         */
        void click(Box body, int x, int y) {
            layout(body);
            int top = y - body.y();
            if (top < HEADER) {
                int right = body.x() + body.width() - x;
                if (right <= 56) scroll(right > 28 ? -1 : 1);
                return;
            }
            int index = (top - HEADER) / ROW;
            if (index >= capacity || first + index >= rows.size()) return;
            select(first + index);
            activate();
        }

        /** Draw the same row for pointer and keyboard activation.
         * @param g clipped workspace drawing context
         * @param body available area
         */
        void draw(Graphics2D g, Box body) {
            layout(body);
            int left = body.x() + 8;
            int right = body.x() + body.width();
            if (rows.isEmpty()) {
                label(g, "Inventar leer", left, body.y() + 21, 13, CREAM);
                label(g, "Fundstück anklicken", left, body.y() + 44, 12, LIGHT);
                return;
            }
            int end = Math.min(first + capacity, rows.size());
            String range = (first + 1) + "–" + end + " von " + rows.size();
            label(g, range, left, body.y() + 18, 12, LIGHT);
            if (capacity < rows.size()) {
                label(g, "↑", right - 49, body.y() + 19, 16, first == 0 ? LIGHT : GOLD);
                label(g, "↓", right - 21, body.y() + 19, 16, end == rows.size() ? LIGHT : GOLD);
            }
            for (int i = first; i < end; i++) {
                var row = rows.get(i);
                int y = body.y() + HEADER + (i - first) * ROW;
                g.setColor(i == cursor ? ACTIVE : DARK);
                g.fillRoundRect(body.x() + 3, y, body.width() - 6, ROW - 2, 8, 8);
                label(g, row.name(), left, y + 17, 13, CREAM);
                label(g, row.detail(), left, y + 34, 11, LIGHT);
                if (row.id() != null) label(g, action, right - 64, y + 34, 12, GOLD);
            }
            var id = rows.get(cursor).id();
            if (body.height() >= 170 && id != null) {
                int y = body.y() + body.height() - 28;
                g.setColor(LIGHT);
                g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
                int split = Math.min(19, id.length());
                g.drawString(id.substring(0, split), left, y);
                g.drawString(id.substring(split), left + 16, y + 14);
            }
        }
    }
}
