package org.jadv.client.social;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.FontRenderContext;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.client.workspace.tools.Tools.Box;

import static org.jadv.client.workspace.tools.ToolPaint.*;

/** Scrollable plain text shared by the chat transcript and the operator's disclosure. */
@NoArgsConstructor(access = AccessLevel.PUBLIC)
@Accessors(fluent = true)
public final class ChatLines {
    /** Font used to measure and draw each paragraph. */
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 13);
    /** Distance between baselines in workspace units. */
    private static final int LINE = 18;
    /** Original lines for reflow on resizing. */
    private List<String> paragraphs = List.of();
    /** Shaped display lines at the current width. */
    private final List<TextLayout> lines = new ArrayList<>();
    /** Pixel density and rendering settings used for shaping. */
    private FontRenderContext context;
    /** Last measured width in design units. */
    private int width;
    /** Follow the latest messages while the reader is on the last page. */
    private boolean live;
    /** Top line including any manual scroll. */
    private int first;
    /** Number of whole visible lines for page navigation. */
    @Getter(AccessLevel.PUBLIC)
    private int page = 1;

    /** Drop all previous layouts, preserving the reading position for a live transcript.
     * @param text new complete source
     * @param live whether new rows normally follow the bottom of the view
     */
    public void replace(List<String> text, boolean live) {
        this.live = live;
        if (!live) first = 0;
        else if (first == last()) first = Integer.MAX_VALUE;
        paragraphs = text;
        lines.clear();
        context = null;
    }

    /** Determine the furthest reachable top line.
     * @return offset of the last full page or zero
     */
    private int last() {
        return Math.max(0, lines.size() - page);
    }

    /** Move by wrapped lines and stop at either end.
     * @param delta signed number of lines
     */
    public void scroll(int delta) {
        first = Math.clamp((long) Math.min(first, last()) + delta, 0, last());
    }

    /** Reflow paragraphs including unbroken names and text at the actual display scale.
     * @param metrics current graphics settings
     * @param span width after reserving the scroll indicator
     */
    private void wrap(FontRenderContext metrics, int span) {
        if (metrics.equals(context) && width == span) return;
        width = span;
        context = metrics;
        lines.clear();
        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) continue;
            var text = new AttributedString(paragraph);
            text.addAttribute(TextAttribute.FONT, FONT);
            var breaks = new LineBreakMeasurer(text.getIterator(), context);
            while (breaks.getPosition() < paragraph.length()) lines.add(breaks.nextLayout(width));
        }
    }

    /** Draw whole lines and indicate whether scrolling exposes more text.
     * @param g overlay context
     * @param area content rectangle without header or composer
     */
    public void draw(Graphics2D g, Box area) {
        boolean following = live && !lines.isEmpty() && first == last();
        wrap(g.getFontRenderContext(), area.width() - 8);
        page = Math.max(1, area.height() / LINE);
        first = following ? last() : Math.min(first, last());
        if (lines.isEmpty()) {
            label(g, "Keine Nachrichten", area.x(), area.y() + 16, 12, LIGHT);
            return;
        }
        var clip = g.getClip();
        g.clipRect(area.x(), area.y(), area.width(), area.height());
        g.setColor(CREAM);
        for (int i = first; i < Math.min(first + page, lines.size()); i++) {
            lines.get(i).draw(g, area.x(), area.y() + 14 + (i - first) * LINE);
        }
        if (last() > 0) {
            int thumb = Math.max(5, area.height() * page / lines.size());
            int top = (area.height() - thumb) * first / last();
            g.setColor(GOLD);
            g.fillRect(area.x() + area.width() - 4, area.y() + top, 3, thumb);
        }
        g.setClip(clip);
    }
}
