package org.jadv.client.workspace.tools;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.model.ItemGrade;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Scrollable private tool controls. A repaint and its hit boxes describe the same controls. */
public abstract class ScrollableToolForm implements ToolForm {
    /** One complete row fits even under the smallest tool title. */
    private static final int LINE = 26;
    /** Left and right margin in layout units. */
    private static final int INSET = 6;
    /** Font used to wrap labels. */
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);
    /** Active navigation background. */
    private static final Color SELECTED = new Color(0x235154);
    /** Logical rows including wrapped terms and exact approval buttons. */
    private List<Row> content = List.of();
    /** Traversal order for actionable rows. */
    private List<Control> controls = List.of();
    /** Focused input or action. */
    private Control selected;
    /** Button captured at press time, invalidated on a new set of visible rows. */
    private Hit held;
    /** Visible hit regions in the current layout. */
    private final List<Hit> hits = new ArrayList<>();
    /** Body for which hit regions were painted. */
    private Box painted;
    /** First visible wrapped line. */
    private int first;
    /** Last first line allowed by the viewport. */
    private int limit;
    /** Bring a new keyboard selection into view. */
    private boolean reveal;

    /** One published keyboard and mouse control.
     * @param action field or intent name
     * @param key exact selected row or order identity
     * @param value active text editor or null for buttons
     */
    public record Control(String action, String key, EntryField value) {}

    /** Caption and optional corresponding control.
     * @param text visible text
     * @param control exact control or null for details
     * @param grade optional released item grade
     * @param ink optional status colour for an independent detail
     */
    public record Row(String text,Control control,ItemGrade grade,Color ink) {
        /** @param text visible text @param control exact action @param grade optional item grade */
        Row(String text,Control control,ItemGrade grade) { this(text,control,grade,null); }
    }

    /** A painted action or navigation arrow.
     * @param box absolute hit area
     * @param control visible action or null for scroll
     * @param scroll signed navigation step if this is an arrow
     */
    private record Hit(Box box, Control control, int scroll) {}

    /** Construct a read-only text row.
     * @param text player-visible detail
     * @return plain row
     */
    public static Row detail(String text) { return detail(text, null); }

    /**
     * @param text player-visible detail
     * @param grade optional item grade
     * @return passive row in the released grade colour
     */
    public static Row detail(String text, ItemGrade grade) { return new Row(text, null, grade); }

    /** @param text personal status @param ink status colour @return passive row independent of item grade */
    public static Row notice(String text,Color ink) { return new Row(text,null,null,ink); }

    /** Construct a button associated with an exact server or local key.
     * @param text caption
     * @param action dispatch verb
     * @param key opaque identity or empty
     * @return button row
     */
    public static Row button(String text, String action, String key) {
        return button(text, action, key, null);
    }

    /**
     * @param text caption
     * @param action dispatch verb
     * @param key opaque identity
     * @param grade optional item grade
     * @return selectable row in the released grade colour
     */
    protected static Row button(String text, String action, String key, ItemGrade grade) {
        return new Row(text, new Control(action, key, null), grade);
    }

    /** Construct a labeled editing control.
     * @param text caption for the field
     * @param action editor name
     * @param entry retained draft field
     * @return editable row, with its label in a separate line
     */
    protected static Row editor(String text, String action, EntryField entry) {
        return new Row(text, new Control(action, "", entry), null);
    }

    /** Install a whole state. Old hit regions cannot invoke actions while it is being replaced.
     * @param rows current controls, details and editor placements
     * @return whether the panel needs repainting
     */
    public final boolean show(List<Row> rows) {
        if (content.equals(rows)) return false;
        held = null;
        content = List.copyOf(rows);
        controls = content.stream().map(Row::control).filter(java.util.Objects::nonNull).toList();
        if (selected != null && !controls.contains(selected)) blur();
        hits.clear();
        return true;
    }

    /** Activate one current button.
     * @param control identity published alongside its label
     */
    protected abstract void activate(Control control);

    /** {@inheritDoc} */
    @Override public final EntryField field() { return selected == null ? null : selected.value(); }

    /** {@inheritDoc} */
    @Override public final void blur() {
        selected = null;
        reveal = false;
        held = null;
    }

    /** {@inheritDoc} */
    @Override public final void press(Box body, int x) {
        if (field() != null) field().press(x - body.x() - INSET);
    }

    /** {@inheritDoc} */
    @Override public final void drag(Box body, int x) {
        if (field() != null) field().drag(x - body.x() - INSET);
    }

    /** {@inheritDoc} */
    @Override public final void click(Box body, int x, int y) {
        held = null;
        if (!body.equals(painted) || !body.contains(x, y) || field() != null && field().composing()) return;
        for (var hit : hits) {
            if (!hit.box().contains(x, y)) continue;
            if (hit.scroll() != 0) scroll(hit.scroll());
            else {
                select(hit.control());
                if (field() == null) held = hit;
            }
            return;
        }
        blur();
    }

    /** Activate only the control captured in the same position before release.
     * @param body current tool body, null if pointer left this tool
     * @param x design column
     * @param y design row
     */
    public final void release(Box body, int x, int y) {
        var original = held;
        held = null;
        if (original != null && body != null && body.equals(painted) && original.box().contains(x, y)
                && hits.contains(original)) activate(original.control());
    }

    /** Select a control and reveal it on the next draw.
     * @param control selected action or input
     */
    private void select(Control control) {
        selected = control;
        reveal = true;
    }

    /** {@inheritDoc} */
    @Override public final void scroll(int direction) {
        int position = Math.clamp(first + Integer.signum(direction), 0, limit);
        if (position == first) return;
        first = position;
        blur();
        hits.clear();
    }

    /** {@inheritDoc} */
    @Override public final boolean key(int key, int modifiers, boolean repeat) {
        if (field() != null && field().composing()) {
            field().key(key, modifiers);
            return true;
        }
        if (key == SDLK_ESCAPE) {
            if (selected == null) return false;
            if (!repeat) blur();
            return true;
        }
        if (key == SDLK_TAB) {
            if (!repeat && !controls.isEmpty()) {
                int step = (modifiers & SDL_KMOD_SHIFT) == 0 ? 1 : -1;
                int i = selected == null ? (step < 0 ? 0 : -1) : controls.indexOf(selected);
                select(controls.get(Math.floorMod(i + step, controls.size())));
            }
            return true;
        }
        if (field() != null) {
            field().key(key, modifiers);
            return true;
        }
        if (key == SDLK_RETURN || key == SDLK_KP_ENTER || key == SDLK_SPACE) {
            if (!repeat && selected != null) activate(selected);
            return true;
        }
        if (key != SDLK_UP && key != SDLK_DOWN) return false;
        scroll(key == SDLK_UP ? -1 : 1);
        return true;
    }

    /** {@inheritDoc} */
    @Override public final void draw(Graphics2D g, Box body) {
        hits.clear();
        boolean resized = !body.equals(painted);
        if (resized) held = null;
        painted = body;
        int count = body.height() / LINE - 1;
        if (count < 1 || body.width() < 80) return;
        var metrics = g.getFontMetrics(FONT);
        int width = body.width() - 2 * INSET;
        var lines = lines(metrics, width - 16);
        limit = Math.max(0, lines.size() - count);
        first = Math.min(first, limit);
        if ((resized || reveal) && selected != null) {
            for (int i = 0; i < lines.size(); i++) {
                if (!selected.equals(lines.get(i).control())) continue;
                first = Math.clamp(first, Math.max(0, i - count + 1), i);
                break;
            }
        }
        reveal = false;
        for (int i = first; i < Math.min(first + count, lines.size()); i++) {
            var box = new Box(body.x() + INSET, body.y() + (i - first) * LINE, width, LINE);
            paint(g, box, lines.get(i));
        }
        int y = body.y() + count * LINE;
        if (first > 0) arrow(g, new Box(body.x() + INSET, y, 34, LINE), -1);
        if (first < limit) arrow(g, new Box(body.x() + body.width() - INSET - 34, y, 34, LINE), 1);
    }

    /** Measure text, preserving exact control identities and all significant digits.
     * @param metrics current design font metrics
     * @param width available text width
     * @return visible lines and associated hit targets
     */
    private List<Row> lines(FontMetrics metrics, int width) {
        var lines = new ArrayList<Row>();
        for (var row : content) {
            var control = row.control();
            if (control != null && control.value() != null) {
                wrap(lines,row.text(),detail(row.text()),metrics,width);
                lines.add(new Row("", control, null));
            } else {
                for (String line : row.text().split("\n", -1)) wrap(lines,line,row,metrics,width);
            }
        }
        return lines;
    }

    /** Wrap at a word boundary where possible, retaining long item IDs without losing characters.
     * @param result destination rows
     * @param text visible paragraph
     * @param original shared action and style for each wrapped line
     * @param metrics current design font metrics
     * @param width available text width
     */
    private static void wrap(List<Row> result,String text,Row original,FontMetrics metrics,int width) {
        String rest = text;
        var breaks = BreakIterator.getCharacterInstance(Locale.GERMAN);
        while (metrics.stringWidth(rest) > width && rest.length() > 1) {
            breaks.setText(rest);
            int end = breaks.following(0);
            for (int next = breaks.next(); next != BreakIterator.DONE
                    && metrics.stringWidth(rest.substring(0, next)) <= width; next = breaks.next()) end = next;
            if (end == rest.length()) break;
            int word = rest.lastIndexOf(' ', end);
            int boundary = word > 0 ? word : end;
            result.add(new Row(rest.substring(0,boundary),original.control(),original.grade(),original.ink()));
            rest = rest.substring(boundary).stripLeading();
        }
        result.add(new Row(rest,original.control(),original.grade(),original.ink()));
    }

    /** Draw one whole control or passive line and register its hit region.
     * @param g drawing context
     * @param box row bounds
     * @param row current display line
     */
    private void paint(Graphics2D g, Box box, Row row) {
        var control = row.control();
        Color colour = row.ink()!=null?row.ink():row.grade()==null?null:new Color(row.grade().rgb());
        if (control == null) {
            label(g, row.text(), box.x() + 6, box.y() + 17, 12, colour == null ? LIGHT : colour);
            return;
        }
        hits.add(new Hit(box, control, 0));
        boolean focused = control.equals(selected);
        g.setColor(control.value() != null ? CREAM : focused && colour == null ? SELECTED : DARK);
        g.fillRoundRect(box.x() + 1, box.y() + 1, box.width() - 2, LINE - 2, 6, 6);
        if (focused) {
            g.setColor(control.value() != null && control.value().rejected() ? Color.RED : GOLD);
            g.drawRoundRect(box.x(), box.y(), box.width() - 1, LINE - 1, 6, 6);
        }
        if (control.value() == null) label(g, row.text(), box.x() + 6, box.y() + 17, 12, colour == null ? GOLD : colour);
        else control.value().draw(g, box.x(), box.y(), box.width(), LINE);
    }

    /** Paint one paging arrow with the same bounds used for input.
     * @param g drawing context
     * @param box arrow bounds
     * @param step signed scroll direction
     */
    private void arrow(Graphics2D g, Box box, int step) {
        hits.add(new Hit(box, null, step));
        g.setColor(DARK);
        g.fillRoundRect(box.x(), box.y(), box.width(), LINE - 2, 6, 6);
        label(g, step < 0 ? "↑" : "↓", box.x() + 12, box.y() + 17, 12, GOLD);
    }

    /** Locate a rendered commerce control, returning no position for clipped rows.
     * @param action interaction verb
     * @param key corresponding wire identity
     * @return first visible painted bounds or null
     */
    public final Box bounds(String action, String key) {
        for (var hit : hits) {
            var control = hit.control();
            if (control != null && control.action().equals(action) && control.key().equals(key)) return hit.box();
        }
        return null;
    }
}
