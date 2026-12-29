package org.jadv.client.combat;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.client.inventory.Hotkeys;
import org.jadv.client.session.SkillList.Grant;
import org.jadv.client.session.SkillList;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolForm;
import org.jadv.client.workspace.tools.Tools.Box;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** One visit's personal grants. Only the server determines balances and remaining time. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Accessors(fluent = true)
final class SkillPanel implements ToolForm {
    /** Two scrollable lines and the permanent drop target fit the smallest expanded tool. */
    private static final int LINE = 26;
    /** Reserve both bottom corners for resizing. */
    private static final int GRIP = 22;
    /** Background for selected and enabled actions. */
    private static final Color ACTIVE = new Color(0x235154);
    /** Text search, always first in forward traversal. */
    private static final Control FILTER = new Control("filter", "");
    /** Explicit permission to strike additional enemies. */
    private static final Control EXTRA = new Control("extra", "");
    /** Fixed target for both activation and replacement. */
    private static final Control QUICK = new Control("quick", "");
    /** Scroll one line towards the search field. */
    private static final Control UP = new Control("up", "");
    /** Scroll one line towards the last detail. */
    private static final Control DOWN = new Control("down", "");
    /** Forward only an exact, active, ready selection for dispatch by the visit. */
    private final Consumer<String> cast;
    /** Local feedback, also when the shortcut is used outside the tool. */
    private final Consumer<String> message;
    /** Search draft shared with the native text input controller. */
    private final EntryField filter = new EntryField(false, 180);
    /** Last complete owner response, absent after withdrawal. */
    private Struct state;
    /** Active and passive ranks in server order, keyed independently of their captions. */
    private Map<String, Grant> grants = Map.of();
    /** Confirmed preparation, result and resource lines, including reservations and stance. */
    @Getter(AccessLevel.PACKAGE)
    private List<String> details = List.of();
    /** Exact visit-local binding, also retained while unavailable. */
    private String binding = "";
    /** Whether the player explicitly opted into additional hostile targets this visit. */
    @Getter(AccessLevel.PACKAGE)
    private boolean extra;
    /** Current keyboard control, unaffected by changes to price or cooldown. */
    private Control selected;
    /** Pressed rank or shortcut until release, cancellation or loss of the source. */
    private Control held;
    /** Last rendered body for rejecting clicks after a resize. */
    private Box painted;
    /** Input rectangles for the displayed filter and authority only. */
    private final Map<Box, Control> hits = new LinkedHashMap<>();
    /** Committed filter used to paint the current rows. */
    private String query = "";
    /** First visible wrapped line. */
    private int first;
    /** Maximum starting line at the last paint. */
    private int limit;
    /** Scroll the next keyboard selection into view. */
    private boolean reveal;

    /** Stable action independent of row position.
     * @param action local operation or rank
     * @param key exact server selection for a rank, empty for fixed controls
     */
    private record Control(String action, String key) {}

    /** One wrapped row.
     * @param control underlying action, null for information
     * @param text visible part of the caption
     */
    private record Line(Control control, String text) {}

    /** Replace the complete private projection, never merging a partial or ambiguous response.
     * @param next latest owner response, null on loss of authority
     * @return whether the displayed state changed
     */
    boolean update(Struct next) {
        if (java.util.Objects.equals(next, state)) return false;
        SkillList decoded;
        try {
            decoded = SkillList.read(next);
        } catch (IllegalArgumentException malformed) {
            return update(null);
        }
        state = next;
        grants = decoded.grants();
        details = decoded.details();
        hits.clear();
        if (held != null && !active(held == QUICK ? binding : held.key())) cancel();
        if (selected != null && !controls().contains(selected)) blur();
        reveal = selected != null;
        return true;
    }

    /** Check whether the background refresh must continue.
     * @return true even if the exact source is temporarily absent
     */
    boolean bound() { return !binding.isEmpty(); }

    /** Describe the visit shortcut without disclosing a withdrawn source.
     * @return name and remaining time, an unavailable notice, or empty when unbound
     */
    public String shortcut() {
        if (!bound()) return "";
        if (!active(binding)) return "Rang nicht verfügbar";
        var grant = grants.get(binding);
        return grant.name() + grant.delay();
    }

    /** Test availability independently of the cooldown, including during a drag.
     * @param key exact grant
     * @return whether this release grants the active ability
     */
    private boolean active(String key) {
        var grant = grants.get(key);
        return grant != null && !grant.passive();
    }

    /** Activate the visit shortcut from the world or the panel.
     * @return whether the exact selection was forwarded
     */
    boolean quick() { return activate(binding); }

    /** Validate a click or keyboard request against the latest release.
     * @param key exact selection
     * @return whether the cast callback was invoked
     */
    private boolean activate(String key) {
        var grant = grants.get(key);
        if (key.isEmpty()) message.accept("Aktiven Rang auf die 5 ziehen.");
        else if (grant == null) message.accept("Rang nicht verfügbar.");
        else if (grant.passive()) message.accept("Passive Fähigkeit wirkt automatisch.");
        else if (grant.seconds() > 0) message.accept("Noch nicht bereit · " + grant.seconds() + " s. Belegen ist möglich.");
        else {
            cast.accept(key);
            return true;
        }
        return false;
    }

    /** Replace the shortcut only if this exact grant is still active.
     * @param key original grant identity
     */
    private void bind(String key) {
        if (!active(key)) {
            message.accept("Nur aktive Ränge lassen sich belegen.");
            return;
        }
        binding = key;
        message.accept("Taste 5 · " + shortcut());
    }

    /** Build the traversal order from the committed search, including passive details.
     * @return visible controls in keyboard order
     */
    private List<Control> controls() {
        var result = new ArrayList<Control>();
        result.add(FILTER);
        String term = filter.value().strip().toLowerCase(Locale.ROOT);
        grants.forEach((key, grant) -> {
            if ((grant.name() + " " + key).toLowerCase(Locale.ROOT).contains(term))
                result.add(new Control("rank", key));
        });
        if (state != null) result.add(EXTRA);
        result.add(QUICK);
        return result;
    }

    /** @return search editor while focused, otherwise null */
    @Override
    public EntryField field() { return selected == FILTER ? filter : null; }

    /** End an unfinished click or drag without changing the shortcut. */
    void cancel() { held = null; }

    /** Relinquish keyboard focus and pointer capture while retaining the search. */
    @Override
    public void blur() {
        cancel();
        selected = null;
        reveal = false;
    }

    /** Place the caret after the SDL owner has focused the field.
     * @param body current body
     * @param x absolute pointer column
     */
    @Override
    public void press(Box body, int x) {
        if (field() != null && body.equals(painted)) filter.press(x - body.x() - 3);
    }

    /** Extend the filter selection.
     * @param body current body
     * @param x absolute pointer column
     */
    @Override
    public void drag(Box body, int x) {
        if (field() != null && body.equals(painted)) filter.drag(x - body.x() - 3);
    }

    /** Resolve a control against the actual painted rows.
     * @param x absolute column
     * @param y absolute row
     * @return matching control or null for a detail or stale search
     */
    private Control hit(int x, int y) {
        if (!query.equals(filter.value())) return null;
        for (var entry : hits.entrySet()) if (entry.getKey().contains(x, y)) return entry.getValue();
        return null;
    }

    /** Capture active ranks on press so a drag never casts on its way to the shortcut.
     * @param body current tool body
     * @param x absolute column
     * @param y absolute row
     */
    @Override
    public void click(Box body, int x, int y) {
        cancel();
        if (!body.equals(painted) || filter.composing()) return;
        var action = hit(x, y);
        if (action == UP || action == DOWN) {
            scroll(action == UP ? -1 : 1);
            return;
        }
        selected = action;
        if (action == EXTRA) extra = !extra;
        else if (action == QUICK && !active(binding)) quick();
        else if (action == QUICK || action != null && active(action.key())) held = action;
    }

    /** Recheck the original source even after a refresh between press and release.
     * @param body current visible body or null if released elsewhere
     * @param x absolute column
     * @param y absolute row
     */
    void release(Box body, int x, int y) {
        var source = held;
        cancel();
        if (source == null || body == null || !body.equals(painted)) return;
        if (slot(body).contains(x, y)) {
            if (source == QUICK) quick();
            else bind(source.key());
        } else if (source.equals(hit(x, y))) activate(source.key());
    }

    /** Scroll by a single wrapped line.
     * @param direction positive down, negative up
     */
    @Override
    public void scroll(int direction) {
        int next = Math.clamp(first + Integer.signum(direction), 0, limit);
        if (first == next) return;
        blur();
        first = next;
        hits.clear();
    }

    /** Navigate the filtered controls and defer provisional input to the editor.
     * @param key SDL key code
     * @param modifiers SDL modifier bits
     * @param repeat whether this is an automatic repeat
     * @return whether the tool handled the event
     */
    @Override
    public boolean key(int key, int modifiers, boolean repeat) {
        boolean enter = key == SDLK_RETURN || key == SDLK_KP_ENTER;
        boolean shift = (modifiers & SDL_KMOD_SHIFT) != 0;
        if (repeat && (enter || key == SDLK_TAB || key == SDLK_ESCAPE || key == SDLK_SPACE)) return true;
        if (field() != null && filter.composing()) filter.key(key, modifiers);
        else if (key == SDLK_ESCAPE) {
            if (selected == null && held == null) return false;
            blur();
        } else if (key == SDLK_TAB) {
            cancel();
            var actions = controls();
            int current = selected == null && shift ? 0 : actions.indexOf(selected);
            selected = actions.get(Math.floorMod(current + (shift ? -1 : 1), actions.size()));
            reveal = true;
        } else if (field() != null) filter.key(key, modifiers);
        else if (enter || key == SDLK_SPACE) {
            cancel();
            if (selected == null) {
                selected = FILTER;
                reveal = true;
            } else if (selected == QUICK) quick();
            else if (selected == EXTRA) extra = !extra;
            else if (enter && shift) bind(selected.key());
            else activate(selected.key());
        } else if (key == SDLK_UP || key == SDLK_DOWN) scroll(key == SDLK_UP ? -1 : 1);
        else return false;
        return true;
    }

    /** Wrap both ordinary text and unbroken names while preserving each row's identity.
     * @param lines destination for physical rows
     * @param metrics workspace caption metrics
     * @param width available caption width
     * @param control associated control, null for information
     * @param text full caption
     */
    private static void wrap(List<Line> lines, FontMetrics metrics, int width, Control control, String text) {
        while (metrics.stringWidth(text) > width) {
            int end = text.offsetByCodePoints(0, 1);
            while (end < text.length()) {
                int next = text.offsetByCodePoints(end, 1);
                if (metrics.stringWidth(text.substring(0, next)) > width) break;
                end = next;
            }
            int space = text.lastIndexOf(' ', end);
            int cut = space > 0 ? space : end;
            lines.add(new Line(control, text.substring(0, cut)));
            text = text.substring(cut).stripLeading();
        }
        lines.add(new Line(control, text));
    }

    /** Lay out the visible grant list and all owner details without truncating costs or balances.
     * @param metrics caption metrics
     * @param width available caption width
     * @return scrollable lines
     */
    private List<Line> lines(FontMetrics metrics, int width) {
        var lines = new ArrayList<Line>();
        lines.add(new Line(FILTER, "Name, Rang, Quelle"));
        if (state == null) {
            wrap(lines, metrics, width, null, "Fähigkeiten nicht verfügbar");
            return lines;
        }
        for (var control : controls()) {
            var grant = grants.get(control.key());
            if (grant == null) continue;
            wrap(lines, metrics, width, control, grant.name());
            wrap(lines, metrics, width, control, grant.cost() + grant.delay());
        }
        if (lines.size() == 1) lines.add(new Line(null, grants.isEmpty() ? "Keine Fähigkeiten" : "Keine Treffer"));
        wrap(lines, metrics, width, EXTRA, (extra ? "✓ " : "□ ") + "Weitere Gegner treffen");
        for (var detail : details) wrap(lines, metrics, width, null, detail);
        wrap(lines, metrics, width, null, "Umschalt + Enter · Taste 5 belegen");
        return lines;
    }

    /** Keep the shortcut accessible even when scrolling or dragging across refreshes.
     * @param body current tool body
     * @return fixed shortcut and drop target
     */
    private static Box slot(Box body) {
        return new Box(body.x() + GRIP, body.y() + body.height() - LINE, body.width() - 2 * GRIP, LINE);
    }

    /** Render personal grants and retain only the visible hit rectangles.
     * @param g clipped workspace context
     * @param body available area below the title
     */
    @Override
    public void draw(Graphics2D g, Box body) {
        hits.clear();
        if (!body.equals(painted)) {
            cancel();
            reveal = true;
        }
        painted = body;
        int count = body.height() / LINE - 1;
        if (count < 2 || body.width() < 180) {
            label(g, "Werkzeug vergrößern", body.x() + 4, body.y() + 17, 12, LIGHT);
            return;
        }
        if (!query.equals(filter.value())) {
            query = filter.value();
            first = 0;
        }
        int width = body.width() - LINE - 6;
        var metrics = g.getFontMetrics(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        var lines = lines(metrics, width - 10);
        limit = Math.max(0, lines.size() - count);
        first = Math.min(first, limit);
        if (reveal && selected != null) {
            for (int i = 0; i < lines.size(); i++) {
                if (!selected.equals(lines.get(i).control())) continue;
                int end = i;
                while (end + 1 < lines.size() && selected.equals(lines.get(end + 1).control())) end++;
                first = Math.clamp(first, Math.max(0, Math.min(i, end - count + 1)), i);
                break;
            }
        }
        reveal = false;
        for (int i = first; i < Math.min(first + count, lines.size()); i++) {
            var row = lines.get(i);
            var box = new Box(body.x() + 3, body.y() + (i - first) * LINE, width, LINE);
            paint(g, box, row.control(), row.text());
        }
        int right = body.x() + body.width() - LINE;
        if (first > 0) paint(g, new Box(right, body.y(), LINE, LINE), UP, " ↑");
        if (first < limit) paint(g, new Box(right, body.y() + (count - 1) * LINE, LINE, LINE), DOWN, " ↓");
        var slot = slot(body);
        String wait = active(binding) ? grants.get(binding).delay() : "";
        String title = !bound() ? "Rang hier ablegen" : active(binding) ? grants.get(binding).name() : shortcut();
        paint(g, slot, QUICK, Hotkeys.fit(metrics, "5 · " + title, slot.width() - 10 - metrics.stringWidth(wait)) + wait);
    }

    /** Paint one row with the same geometry used for interaction.
     * @param g workspace context
     * @param box absolute row bounds
     * @param action associated control or null
     * @param caption visible text
     */
    private void paint(Graphics2D g, Box box, Control action, String caption) {
        boolean chosen = action != null && action.equals(selected);
        if (action != null) {
            hits.put(box, action);
            g.setColor(action == FILTER ? CREAM : chosen || action == EXTRA && extra ? ACTIVE : DARK);
            g.fillRoundRect(box.x(), box.y() + 1, box.width(), LINE - 2, 7, 7);
            if (chosen || action == FILTER && filter.rejected() || action == QUICK && held != null && held != QUICK) {
                g.setColor(action == FILTER && filter.rejected() ? Color.RED : GOLD);
                g.drawRoundRect(box.x(), box.y() + 1, box.width() - 1, LINE - 2, 7, 7);
            }
        }
        if (action == FILTER) {
            filter.draw(g, box.x(), box.y(), box.width(), LINE);
            if (!chosen && filter.value().isEmpty()) label(g, caption, box.x() + 8, box.y() + 17, 12, DARK);
        } else {
            boolean passive = action != null && !action.key().isEmpty() && !active(action.key());
            label(g, caption, box.x() + 5, box.y() + 17, 12, action == null || passive ? LIGHT : GOLD);
        }
    }
}
