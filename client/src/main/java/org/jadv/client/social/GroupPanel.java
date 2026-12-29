package org.jadv.client.social;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolForm;
import org.jadv.client.workspace.tools.Tools.Box;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Group controls for a single visit. Only the server can change membership and disclose positions. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Accessors(fluent = true)
final class GroupPanel implements ToolForm {
    /** Two content lines and navigation fit in the smallest expanded tool. */
    private static final int LINE = 26;
    /** Left edge shared by drawing, press and drag. */
    private static final int INSET = 6;
    /** Focused control background. */
    private static final Color ACTIVE = new Color(0x235154);
    /** The only editable row. */
    private static final Button NAME = new Button("name", "Figurenname");
    /** Default action of the name field. */
    private static final Button INVITE = new Button("invite", "Einladen");
    /** Return here after addressing a seat. */
    private static final Button FOLLOW = new Button("follow", "Folgen");
    /** Navigation independent of the current selection. */
    private static final Button UP = new Button("up", "↑");
    /** Navigation towards the end of the list. */
    private static final Button DOWN = new Button("down", "↓");
    /** One ordered channel for this visit's social actions. */
    private final Predicate<Struct> send;
    /** Local feedback and notification of new offers, even while the tool is hidden. */
    private final Consumer<String> message;
    /** Full name typed by the player or supplied by a current member row. */
    private final EntryField name = new EntryField(false, 128);
    /** Provenance of an unchanged address taken from the roster. */
    private Button seat;
    /** Meaning of the next Shift-click in the world. */
    @Getter(AccessLevel.PACKAGE)
    private String pin = "Treffen";
    /** Current logical rows without message history or other social fields. */
    private List<Row> content = unavailable();
    /** Other online seats mapped to their current position grant, keyed like the server's full names. */
    private Map<String, Boolean> targets = Map.of();
    /** Traversal order for the current release, independent of wrapping. */
    private List<Button> actions = List.of(NAME);
    /** Keyboard selection by action and identity, never by list position. */
    private Button selected;
    /** Painted controls withdrawn on release or scroll changes. */
    private final List<Hit> hits = new ArrayList<>();
    /** Body of the current hit map. */
    private Box painted;
    /** First visible wrapped line. */
    private int first;
    /** Last possible top line at the last paint. */
    private int limit;
    /** Move to the selected control on its next paint. */
    private boolean reveal;

    /** One stable control. An offer key distinguishes even identical labels.
     * @param action server verb or local operation
     * @param label visible caption
     * @param argument seat name, offer key or signal label
     */
    private record Button(String action, String label, String argument) {
        /** Create an operation with no fixed argument.
         * @param action operation name
         * @param label visible caption
         */
        Button(String action, String label) {
            this(action, label, "");
        }
    }

    /** One status line or a set of side-by-side controls.
     * @param text status or wrapped caption for a single control
     * @param buttons empty for a status
     */
    private record Row(String text, List<Button> buttons) {
        /** Construct a control row.
         * @param buttons one or more controls
         */
        Row(Button... buttons) {
            this(buttons.length == 1 ? buttons[0].label() : "", List.of(buttons));
        }

        /** Construct a public detail.
         * @param text status line
         */
        Row(String text) {
            this(text, List.of());
        }
    }

    /** Last painted clickable area.
     * @param box absolute workspace rectangle
     * @param button associated action
     */
    private record Hit(Box box, Button button) {}

    /** Keep the local draft accessible across lost releases.
     * @return rows without server-derived controls
     */
    private static List<Row> unavailable() {
        return List.of(new Row(NAME), new Row("Gruppe nicht verfügbar"));
    }

    /** Replace the entire group projection, including transient grants and invitation identities.
     * @param state complete personal social result, null on lost authority or failed refresh
     * @return whether the visible projection changed
     */
    boolean update(Struct state) {
        List<Row> next;
        var online = new HashMap<String, Boolean>();
        try {
            next = state == null ? unavailable() : project(state, online);
        } catch (IllegalArgumentException malformed) {
            online.clear();
            next = unavailable();
        }
        if (next.equals(content) && online.equals(targets)) return false;
        targets = Map.copyOf(online);
        content = next;
        hits.clear();
        var previous = actions;
        actions = content.stream().flatMap(row -> row.buttons().stream()).toList();
        if (seat != null && !actions.contains(seat)) {
            if (name.value().equals(seat.argument())) name.value("");
            seat = null;
        }
        if (selected != null && !actions.contains(selected)) blur();
        reveal = selected != null;
        for (int i = 1; i < content.size(); i++) {
            for (var button : content.get(i).buttons()) {
                if (button.action().equals("accept") && !previous.contains(button))
                    message.accept(content.get(i - 1).text() + " · Ansicht → Gruppe");
            }
        }
        return true;
    }

    /** Select only fields explicitly released for the group.
     * @param state personal social reply
     * @param online destination for names and position grants of other online members
     * @return current controls, seats and signals
     * @throws IllegalArgumentException for malformed public fields
     */
    private static List<Row> project(Struct state, Map<String, Boolean> online) {
        var result = new ArrayList<Row>();
        var members = rows(state, "members");
        String self = text(state, "self");
        result.add(new Row(NAME));
        result.add(members.isEmpty() ? new Row(INVITE, new Button("request", "Anfragen")) : new Row(INVITE));
        for (var offer : rows(state, "offers")) {
            String key = text(offer, "key");
            result.add(new Row(text(offer, "kind") + " · " + text(offer, "name")));
            result.add(new Row(new Button("accept", "Annehmen", key), new Button("decline", "Ablehnen", key)));
        }
        if (members.isEmpty()) {
            result.add(new Row("Keine Gruppe"));
        } else {
            String following = text(state, "following");
            if (!following.isEmpty()) result.add(new Row(following));
            result.add(new Row(FOLLOW, new Button("stop", "Anhalten")));
            boolean leader = false;
            for (var member : members) {
                String who = text(member, "name");
                String role = text(member, "role");
                if (self.equals(who) && role.equals("Leitung")) leader = true;
                if (!self.equals(who) && text(member, "state").equals("Online"))
                    online.put(nameKey(who), member.containsFields("x") && member.containsFields("y"));
                result.add(new Row(new Button("seat", index(member, "seat") + " · " + who, who)));
                result.add(new Row(role + " · " + text(member, "race") + " · " + text(member, "state")));
                for (String line : details(member)) result.add(new Row(line));
            }
            if (leader) {
                result.add(new Row("Leitung"));
                result.add(new Row(new Button("delegate", "Übergeben"), new Button("remove", "Entfernen")));
                result.add(new Row(new Button("restrict", "Nur Leitung lädt ein")));
                result.add(new Row(new Button("open", "Alle laden ein")));
                result.add(new Row(new Button("dissolve", "Gruppe auflösen")));
            }
            result.add(new Row("Umschalt + Klick ins Feld"));
            result.add(new Row(new Button("pin", "Treffen", "Treffen"), new Button("pin", "Gefahr", "Gefahr"),
                    new Button("pin", "Hier", "Hier")));
            for (var signal : rows(state, "pins")) {
                result.add(new Row(text(signal, "name") + " · " + text(signal, "label") + " · " + position(signal)));
            }
            if (state.containsFields("symbol")) {
                String symbol = text(state, "symbol");
                result.add(new Row(symbol.isEmpty() ? "Jungdrache" : "Jungdrache · ◆ " + symbol));
                result.add(new Row(new Button("symbol", "◆ 1", "1"), new Button("symbol", "◆ 2", "2"),
                        new Button("symbol", "◆ 3", "3")));
            }
            result.add(new Row(new Button("leave", "Austreten")));
        }
        result.add(new Row("Einladungen"));
        result.add(new Row(new Button("suppress", "Sperren"), new Button("allow", "Zulassen")));
        return List.copyOf(result);
    }

    /** Format only live, explicitly public details. No position follows from membership alone.
     * @param member confirmed seat
     * @return optional location, status, public resources and effects
     * @throws IllegalArgumentException for incomplete live fields
     */
    static List<String> details(Struct member) {
        if (!text(member, "state").equals("Online")) return List.of();
        var lines = new ArrayList<String>();
        if (member.containsFields("x") && member.containsFields("y")) lines.add(position(member));
        if (member.containsFields("vitals")) {
            String area = text(member, "area");
            lines.add(text(member, "combat") + (area.isEmpty() ? "" : " · " + area));
            for (var vital : rows(member, "vitals")) {
                int current = index(vital, "current");
                String amount = current > 0 && current < 1000 ? "<1" : Integer.toString(current / 1000);
                lines.add(text(vital, "name") + " " + amount + " / " + index(vital, "max") / 1000);
            }
            String effects = text(member, "effects");
            if (!effects.isEmpty()) lines.add(effects);
        }
        return lines;
    }

    /** Format an explicit position grant or pin.
     * @param point server row with both coordinates
     * @return position in world units
     * @throws IllegalArgumentException for invalid coordinates
     */
    private static String position(Struct point) {
        return String.format(Locale.GERMAN, "%.1f / %.1f", number(point, "x"), number(point, "y"));
    }

    /** Match the account server's social lookup, including canonical equivalents.
     * @param value complete display name or manual input
     * @return lookup key for local eligibility checks only
     */
    private static String nameKey(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT).toUpperCase(Locale.ROOT);
    }

    /** Address a personally identified player without sending.
     * @param who released name
     */
    void suggest(String who) {
        seat = null;
        name.value(who);
        select(NAME);
    }

    /** Identify a context preview before treating further edits as a free address.
     * @param original player name supplied by the context menu
     * @return whether the same unedited preview remains selected
     */
    boolean preview(String original) { return seat == null && name.value().equals(original); }

    /** Withdraw only an unchanged preview, leaving any manual address intact.
     * @param original player name supplied by the context menu
     */
    void retire(String original) {
        if (preview(original)) name.value("");
    }

    /** Return the editor for SDL focus coordination.
     * @return selected name field or null
     */
    @Override
    public EntryField field() {
        return NAME.equals(selected) ? name : null;
    }

    /** Release keyboard navigation, retaining the committed draft. */
    @Override
    public void blur() {
        selected = null;
        reveal = false;
    }

    /** Select by identity and keep that control in view.
     * @param choice current control
     */
    private void select(Button choice) {
        selected = choice;
        reveal = true;
    }

    /** Place the caret after the owner has activated SDL text input.
     * @param body current tool body
     * @param x absolute pointer column
     */
    @Override
    public void press(Box body, int x) {
        if (field() != null) name.press(x - body.x() - INSET);
    }

    /** Extend the current selection, including beyond a clipped field edge.
     * @param body current tool body
     * @param x absolute pointer column
     */
    @Override
    public void drag(Box body, int x) {
        if (field() != null) name.drag(x - body.x() - INSET);
    }

    /** Activate only controls painted for this release and geometry.
     * @param body current tool body
     * @param x absolute pointer column
     * @param y absolute pointer row
     */
    @Override
    public void click(Box body, int x, int y) {
        if (!body.equals(painted) || !body.contains(x, y) || field() != null && name.composing()) return;
        for (var hit : hits) {
            if (!hit.box().contains(x, y)) continue;
            var button = hit.button();
            if (button == UP || button == DOWN) scroll(button == UP ? -1 : 1);
            else {
                select(button);
                if (button == NAME) press(body, x);
                else activate(button);
            }
            return;
        }
        blur();
    }

    /** Read every wrapped detail, even on a two-line viewport.
     * @param direction positive down, negative up
     */
    @Override
    public void scroll(int direction) {
        int next = Math.clamp(first + Integer.signum(direction), 0, limit);
        if (next == first) return;
        first = next;
        blur();
        hits.clear();
    }

    /** Navigate controls, keeping text composition and clipboard operations inside the editor.
     * @param key SDL key code
     * @param modifiers SDL modifier bits
     * @param repeat whether this is an automatic repeat
     * @return whether the tool consumed the event
     */
    @Override
    public boolean key(int key, int modifiers, boolean repeat) {
        if (repeat && (key == SDLK_RETURN || key == SDLK_KP_ENTER || key == SDLK_ESCAPE || key == SDLK_TAB
                || key == SDLK_SPACE)) return true;
        if (field() != null && name.composing()) {
            name.key(key, modifiers);
        } else if (key == SDLK_ESCAPE) {
            if (selected == null) return false;
            blur();
        } else if (key == SDLK_TAB) {
            boolean reverse = (modifiers & SDL_KMOD_SHIFT) != 0;
            int current = selected == null ? (reverse ? 0 : -1) : actions.indexOf(selected);
            select(actions.get(Math.floorMod(current + (reverse ? -1 : 1), actions.size())));
        } else if (key == SDLK_RETURN || key == SDLK_KP_ENTER || key == SDLK_SPACE && field() == null) {
            if (selected == null) select(NAME);
            else activate(selected == NAME ? INVITE : selected);
        } else if (field() != null) {
            name.key(key, modifiers);
        } else if (key == SDLK_UP || key == SDLK_DOWN) {
            scroll(key == SDLK_UP ? -1 : 1);
        } else return false;
        return true;
    }

    /** Resolve the current address at submission, and bind a decision to its original offer.
     * @param button selected control
     */
    private void activate(Button button) {
        if (!actions.contains(button)) {
            message.accept("Gruppe nicht verfügbar.");
            return;
        }
        Struct command;
        String action = button.action();
        switch (action) {
            case "seat" -> {
                seat = button;
                name.value(button.argument());
                select(FOLLOW);
                return;
            }
            case "pin" -> {
                pin = button.argument();
                return;
            }
            case "invite", "request", "follow", "delegate", "remove" -> {
                if (name.rejected() || name.value().isBlank()) {
                    message.accept("Vollständigen Figurennamen eingeben.");
                    select(NAME);
                    return;
                }
                if (!action.equals("invite") && !action.equals("request")) {
                    var position = targets.get(nameKey(name.value()));
                    if (position == null) {
                        message.accept("Anderes verbundenes Gruppenmitglied wählen.");
                        return;
                    }
                    if (action.equals("follow") && !position) {
                        message.accept("Position nicht freigegeben.");
                        return;
                    }
                }
                command = data("action", action, "name", name.value());
            }
            case "accept", "decline" -> command = data("action", action, "key", button.argument());
            case "symbol" -> command = data("action", action, "label", button.argument());
            default -> command = data("action", action);
        }
        if (!send.test(command)) message.accept("Gruppe beschäftigt.");
    }

    /** Wrap long names, positions and effect descriptions without clipping the last word.
     * @param metrics current design font
     * @param width available caption width
     * @return physical lines retaining the identity of each logical control
     */
    private List<Row> lines(FontMetrics metrics, int width) {
        var lines = new ArrayList<Row>();
        for (var row : content) {
            String rest = row.text();
            while (metrics.stringWidth(rest) > width && rest.codePointCount(0, rest.length()) > 1) {
                int end = rest.offsetByCodePoints(0, 1);
                while (end < rest.length()) {
                    int next = rest.offsetByCodePoints(end, 1);
                    if (metrics.stringWidth(rest.substring(0, next)) > width) break;
                    end = next;
                }
                int space = rest.lastIndexOf(' ', end);
                int cut = space > 0 ? space : end;
                lines.add(new Row(rest.substring(0, cut), row.buttons()));
                rest = rest.substring(cut).stripLeading();
            }
            lines.add(new Row(rest, row.buttons()));
        }
        return lines;
    }

    /** Paint public lines and accessible controls in the current workspace coordinates.
     * @param g workspace context
     * @param body available area below the title
     */
    @Override
    public void draw(Graphics2D g, Box body) {
        hits.clear();
        boolean resized = !body.equals(painted);
        painted = body;
        int count = body.height() / LINE - 1;
        if (count < 1 || body.width() < 80) return;
        var metrics = g.getFontMetrics(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        var lines = lines(metrics, body.width() - 2 * INSET - 4);
        limit = Math.max(0, lines.size() - count);
        first = Math.min(first, limit);
        if ((reveal || resized) && selected != null) {
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).buttons().contains(selected)) {
                    first = Math.clamp(first, Math.max(0, i - count + 1), i);
                    break;
                }
            }
        }
        reveal = false;
        int x = body.x() + INSET;
        int width = body.width() - 2 * INSET;
        for (int i = first; i < Math.min(first + count, lines.size()); i++) {
            var row = lines.get(i);
            int y = body.y() + LINE * (i - first);
            if (row.buttons().isEmpty()) label(g, row.text(), x, y + 17, 12, LIGHT);
            int columns = row.buttons().size();
            for (int j = 0; j < columns; j++) {
                var button = row.buttons().get(j);
                var box = new Box(x + width * j / columns, y, width / columns, LINE);
                paint(g, box, button, columns == 1 ? row.text() : button.label());
            }
        }
        int bottom = body.y() + count * LINE;
        if (first > 0) paint(g, new Box(body.x() + 20, bottom, 30, LINE), UP, UP.label());
        if (first < limit) paint(g, new Box(body.x() + body.width() - 50, bottom, 30, LINE), DOWN, DOWN.label());
        String page = (first + 1) + " / " + lines.size();
        label(g, page, body.x() + (body.width() - metrics.stringWidth(page)) / 2, bottom + 17, 12, LIGHT);
    }

    /** Draw and register one control, sharing the editor's exact hit box.
     * @param g workspace context
     * @param box absolute control bounds
     * @param button interaction identity
     * @param caption visible caption or wrapped part of a name
     */
    private void paint(Graphics2D g, Box box, Button button, String caption) {
        hits.add(new Hit(box, button));
        boolean chosen = button.equals(selected);
        boolean marker = button.action().equals("pin") && button.argument().equals(pin);
        g.setColor(button == NAME ? CREAM : chosen || marker ? ACTIVE : DARK);
        g.fillRoundRect(box.x() + 1, box.y() + 1, box.width() - 2, LINE - 2, 7, 7);
        if (chosen || button == NAME && name.rejected()) {
            g.setColor(button == NAME && name.rejected() ? Color.RED : GOLD);
            g.drawRoundRect(box.x(), box.y(), box.width() - 1, LINE - 1, 7, 7);
        }
        if (button == NAME) {
            name.draw(g, box.x(), box.y(), box.width(), LINE);
            if (!chosen && name.value().isEmpty()) label(g, caption, box.x() + 10, box.y() + 17, 12, DARK);
        } else {
            int size = box.width() < 64 ? 10 : 12;
            var metrics = g.getFontMetrics(new Font(Font.SANS_SERIF, Font.BOLD, size));
            int left = box.x() + (box.width() - metrics.stringWidth(caption)) / 2;
            label(g, caption, left, box.y() + 17, size, marker ? CREAM : GOLD);
        }
    }
}
