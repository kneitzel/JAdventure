package org.jadv.client.quest;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.inventory.ItemComparisonView;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolForm;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.model.ItemGrade;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Personal offers, purse and claim history of one character. */
@RequiredArgsConstructor(access = AccessLevel.PUBLIC)
public final class RewardsPanel implements ToolForm {
    /** Compact row with room for each list caption and selection frame. */
    private static final int ROW = 24;
    /** Reserve the bottom right corner for the workspace resizing handle. */
    private static final int INSET = 20;
    /** Ordered filter labels. Revisions apply only to future rolls. */
    private static final List<String> FILTERS = List.of("Alle Stufen", "Ab Weiß", "Ab Grün",
            "Ab Blau", "Ab Silber", "Nur Gold", "Keine Ausrüstung");
    /** Session owns admission and receipt reconciliation. */
    private final AccountSession session;
    /** Rendered choices and their exact immutable targets. */
    private List<Line> lines = List.of();
    /** Font shared by shaping and drawing all rows. */
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 13);
    /** Prepared wrapping for the last measured immutable row list and width. */
    private List<Fragment> fragments = List.of();
    /** Source rows used in the most recent wrap. */
    private List<Line> wrapped;
    /** Width available when the last text was wrapped. */
    private int columns;
    /** View awaiting its paint callback, or null until valid. */
    private Box painted;
    /** Current line focused by keyboard or -1 without a focused row. */
    private int focused = -1;
    /** Top row currently readable in the viewport. */
    private int first;
    /** Visible full rows in the most recent frame. */
    private int page = 1;
    /** Last server release already transcribed into rows. */
    private Struct last;
    /** State of the most recently displayed player. */
    private boolean fallen;
    /** Last visible result of a command. */
    private String notice = "";
    /** Last visible state of the automatic collection switch. */
    private boolean automatic;
    /** Last visible instruction about more ready claims. */
    private boolean more;
    /** Reference of the claim whose comparison is expanded on this page. */
    private String compared="";

    /** One rendered line.
     * @param caption visible description
     * @param intent exact action or null for a read-only label
     * @param ink independent quality or comparison colour */
    private record Line(String caption,Struct intent,Color ink) {
        Line(String caption,Struct intent) { this(caption,intent,null); }
    }

    /** One visible, individually clickable part of a logical row.
     * @param index source row
     * @param caption text fitted to the visible width
     */
    private record Fragment(int index, String caption) { }

    /** Erase the entire personal page when visibility or visit is withdrawn. */
    public void clear() {
        last = null;
        lines = List.of();
        first = 0;
        notice = "";
        compared="";
        more = fallen = false;
        blur();
    }

    /** Regenerate the page only when the release or feedback changes.
     * @param now monotonic render time
     * @param visible whether the tab is visible
     * @param attached whether the tab is open
     * @return whether the workspace needs repainting
     */
    public boolean update(long now, boolean visible, boolean attached) {
        var rewards = session.rewards(now, visible, attached);
        if (!visible || rewards == null) {
            boolean changed = !lines.isEmpty();
            clear();
            return changed;
        }
        var body = rewards.view();
        if (body == last && fallen == rewards.fallen() && notice.equals(rewards.notice()) && more == rewards.more()
                && automatic == rewards.automatic() && !lines.isEmpty()) return false;
        Line former = focused < 0 || focused >= lines.size() ? null : lines.get(focused);
        if (fallen != rewards.fallen() || body == null) first = 0;
        last = body;
        fallen = rewards.fallen();
        notice = rewards.notice();
        more = rewards.more();
        automatic = rewards.automatic();
        var next = new ArrayList<Line>();
        if (body == null) {
            next.add(new Line("Warte auf persönliche Angebote …", null));
        } else if (fallen) {
            life(body, next);
        } else {
            loot(body,next,automatic,rewards.corpseName(),compared);
        }
        if (!notice.isEmpty()) next.addFirst(new Line(notice, null));
        if (more && !fallen) next.addFirst(new Line("Weitere Beute wartet. Erneut abholen.", null));
        lines = List.copyOf(next);
        int target = former == null ? -1 : lines.indexOf(former);
        if (target >= 0) focus(target);
        else focused = -1;
        painted = null;
        return true;
    }

    /** Add separately bound choices for each approved offer.
     * @param body latest private battle status
     * @param target accumulated display lines
     */
    private static void life(Struct body, List<Line> target) {
        target.add(new Line(text(body, "status"), null));
        var offers = rows(body, "offers");
        if (offers.isEmpty()) target.add(new Line("Kein Angebot zur Wiederkehr.", null));
        for (var offer : offers) {
            String id = text(offer, "key");
            target.add(new Line(text(offer, "label"), null));
            target.add(new Line("Annehmen", data("action", "revive", "choice", id, "reference", "")));
            if (offer.getFieldsOrThrow("declinable").getBoolValue())
                target.add(new Line("Ablehnen", data("action", "decline", "choice", id, "reference", "")));
        }
    }

    /** Show confirmed purse, progression and private claims, followed by previous attempts.
     * @param body latest reward reply
     * @param target accumulated display lines
     * @param automatic current automatic collection setting
     * @param corpse personally observed name for the current scoped view, or empty
     * @param compared claim for which details were requested on this page */
    private static void loot(Struct body,List<Line> target,boolean automatic,String corpse,String compared) {
        String attempt=body.containsFields("attempt")?text(body,"attempt"):"";
        if (!corpse.isEmpty()) {
            target.add(new Line("Beute am Körper · "+corpse,null));
            target.add(new Line("Persönliche Abholung",data("action","lootGlobal")));
        }
        target.add(new Line(text(body, "balance") + " Kupfer", null));
        if (!text(body, "level").isBlank()) target.add(new Line(text(body, "level"), null));
        int filter = index(body, "minimum");
        target.add(new Line("Beutefilter · " + FILTERS.get(filter),
                data("action", "filter", "minimum", (filter + 1) % FILTERS.size())));
        var active = rows(body, "active");
        if (!active.isEmpty()) target.add(new Line("Eigene laufende Versuche", null));
        for (var trial : active) {
            String share = trial.getFieldsOrThrow("eligible").getBoolValue() ? "beuteberechtigt" : "kein Beuterecht";
            target.add(new Line(text(trial, "key").substring(0, 8) + " · " + text(trial, "enemy")
                    + " · Beitrag geleistet · " + share, null));
        }
        var items = rows(body, "items");
        if (items.isEmpty()) target.add(new Line("Keine Beute zur Abholung.", null));
        else target.add(new Line(attempt.isEmpty()?"Bis zu zehn Stück abholen":"Alles nehmen",collection("all",attempt)));
        target.add(new Line(automatic ? "Automatische Abholung an" : "Automatische Abholung aus",
                data("action", "automatic")));
        for (var item : items) {
            boolean quest=item.getFieldsOrDefault("quest",com.google.protobuf.Value.getDefaultInstance()).getBoolValue();
            String key=text(item,"key");
            var grade=item.containsFields("grade")?ItemGrade.listed(index(item,"grade")):null;
            target.add(new Line((quest?"Questfund · ":"")+text(item,"name"),collection(key,attempt),
                    grade==null?null:Color.decode(grade.colour())));
            var comparison=ItemComparisonView.read(item);
            if (comparison==null || quest) continue;
            var summary=comparison.summary();
            target.add(new Line(summary.label(),null,summary.ink()));
            if (!comparison.details().isEmpty()) {
                target.add(new Line(key.equals(compared)?"Vergleich schließen":"Wechsel im Detail",data("action","itemComparison","item",key)));
                if (key.equals(compared))
                    comparison.details().forEach(line->target.add(new Line(line.label(),null,line.ink())));
            }
        }
        var history = rows(body, "history");
        if (!history.isEmpty()) target.add(new Line("Letzte Versuche", null));
        for (var entry : history) {
            target.add(new Line(text(entry, "attempt").substring(0, 8) + " · " + text(entry, "line"), null));
        }
    }

    /** @param item exact current claim or all claims shown in this view
     * @param attempt optional corpse attempt confirmed by the server
     * @return local collection intent retaining the scope of the painted row */
    private static Struct collection(String item,String attempt) {
        return attempt.isEmpty()?data("action","collect","item",item)
                :data("action","collect","item",item,"attempt",attempt);
    }

    /** @return null because the panel uses named commands and has no editor */
    @Override public EntryField field() { return null; }

    /** Clear keyboard selection and require another paint before dispatch. */
    @Override public void blur() { focused = -1; painted = null; }

    /** No text field owns the pointer.
     * @param body current panel
     * @param x pointer column
     */
    @Override public void press(Box body, int x) { }

    /** No text field holds a selection.
     * @param body current panel
     * @param x pointer column
     */
    @Override public void drag(Box body, int x) { }

    /** Dispatch a recently painted choice if it is still within the active viewport.
     * @param body current panel bounds
     * @param x pointer column
     * @param y pointer row
     */
    @Override public void click(Box body, int x, int y) {
        if (!Objects.equals(painted, body) || x < body.x() || x >= body.x() + body.width() - 12) return;
        int offset = y - body.y() - 4;
        int row = first + offset / ROW;
        if (offset >= 0 && offset / ROW < page && row < fragments.size()) activate(fragments.get(row).index());
    }

    /** Move by lines and clamp to a real page.
     * @param direction signed line delta
     */
    @Override public void scroll(int direction) {
        first = Math.clamp((long) first + direction, 0, Math.max(0, fragments.size() - page));
        focused = -1;
        painted = null;
    }

    /** Move keyboard focus without altering the underlying offer or filter.
     * @param key SDL key code
     * @param modifiers keyboard modifiers
     * @param repeat whether the event is an automatic repeat
     * @return whether the panel consumed the event
     */
    @Override public boolean key(int key, int modifiers, boolean repeat) {
        return switch (key) {
            case SDLK_TAB, SDLK_UP, SDLK_DOWN -> {
                int step = key == SDLK_UP || (modifiers & SDL_KMOD_SHIFT) != 0 ? -1 : 1;
                navigate(step);
                yield true;
            }
            case SDLK_PAGEUP, SDLK_PAGEDOWN -> {
                scroll(key == SDLK_PAGEUP ? -page : page);
                yield true;
            }
            case SDLK_RETURN, SDLK_KP_ENTER, SDLK_SPACE -> {
                if (!repeat && painted != null) activate(focused);
                yield true;
            }
            default -> false;
        };
    }

    /** Walk through actionable rows and keep the selected control visible.
     * @param direction one for forward or minus one for backwards
     */
    private void navigate(int direction) {
        if (lines.isEmpty()) return;
        int origin = focused < 0 && direction < 0 ? 0 : focused;
        for (int step = 1; step <= lines.size(); step++) {
            int index = Math.floorMod(origin + step * direction, lines.size());
            if (lines.get(index).intent() != null) {
                focus(index);
                return;
            }
        }
    }

    /** Keep a focused choice within the viewport.
     * @param index row index
     */
    private void focus(int index) {
        focused = index;
        for (int i = 0; i < fragments.size(); i++) {
            if (fragments.get(i).index() == index) {
                first = Math.clamp(first, Math.max(0, i - page + 1), i);
                break;
            }
        }
    }

    /** Submit one exact, newly identified action. A repeated click waits for the next paint.
     * @param index selected display row
     */
    private void activate(int index) {
        if (index < 0 || index >= lines.size()) return;
        var intent = lines.get(index).intent();
        if (intent == null) return;
        focus(index);
        if ("itemComparison".equals(text(intent,"action"))) {
            String key=text(intent,"item");
            compared=key.equals(compared)?"":key;
            last=null;
            painted=null;
            return;
        }
        if ("collect".equals(text(intent, "action"))) {
            intent = intent.toBuilder().putAllFields(data("request", UUID.randomUUID().toString()).getFieldsMap()).build();
        }
        session.chooseReward(intent);
        painted = null;
    }

    /** Wrap long offers and claim dates without erasing any of the text.
     * @param g drawing context used for the real font metrics
     * @param width available design columns
     */
    private void wrap(Graphics2D g, int width) {
        if (lines == wrapped && width == columns) return;
        wrapped = lines;
        columns = width;
        var next = new ArrayList<Fragment>();
        for (int i = 0; i < lines.size(); i++) {
            var caption = lines.get(i).caption();
            if (caption.isBlank()) continue;
            var text = new AttributedString(caption);
            text.addAttribute(TextAttribute.FONT, FONT);
            var measure = new LineBreakMeasurer(text.getIterator(), g.getFontRenderContext());
            while (measure.getPosition() < caption.length()) {
                int start = measure.getPosition();
                measure.nextLayout(width);
                next.add(new Fragment(i, caption.substring(start, measure.getPosition())));
            }
        }
        fragments = List.copyOf(next);
    }

    /** Render the rows for the current tool geometry and expose exactly the same hit regions.
     * @param g clipped workspace graphics
     * @param body panel below the title
     */
    @Override public void draw(Graphics2D g, Box body) {
        painted = body;
        page = Math.max(0, (body.height() - INSET - 4) / ROW);
        if (page == 0) return;
        wrap(g, Math.max(1, body.width() - 24));
        first = Math.min(first, Math.max(0, fragments.size() - page));
        if (focused >= 0) focus(focused);
        for (int i = first; i < Math.min(fragments.size(), first + page); i++) {
            var fragment = fragments.get(i);
            var line = lines.get(fragment.index());
            int y = body.y() + 4 + ROW * (i - first);
            if (line.intent() != null) {
                g.setColor(fragment.index() == focused ? new Color(0x415345) : new Color(0x183a40));
                g.fillRect(body.x() + 2, y + 1, body.width() - 14, ROW - 2);
            }
            g.setFont(FONT);
            g.setColor(line.ink()!=null?line.ink():line.intent()==null?CREAM:GOLD);
            g.drawString(fragment.caption(), body.x() + 8, y + 16);
        }
        if (first > 0) label(g, "↑", body.x() + body.width() - 14, body.y() + 15, 12, GOLD);
        if (first + page < fragments.size()) label(g, "↓", body.x() + body.width() - 14, body.y() + body.height() - INSET, 12, GOLD);
    }
}
