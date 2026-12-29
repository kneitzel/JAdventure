package org.jadv.client.combat;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Graphics2D;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.client.social.ChatLines;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolForm;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** One visit's confirmed combat state and local history. Neither page can issue a game command. */
@NoArgsConstructor(access = AccessLevel.PACKAGE)
@Accessors(fluent = true)
final class BattlePanel implements ToolForm {
    /** One row for the tab strip and one for the filter on the log page. */
    private static final int ROW = 26;
    /** Reserve both lower corners for the desk's resize grips. */
    private static final int GRIP = 22;
    /** Maximum number of personal outcomes and observed transitions combined. */
    private static final int LIMIT = 200;
    /** Filter text stays in this tool and never reaches the network. */
    private final EntryField filter = new EntryField(false, 128);
    /** Wrapped status independent of incoming events. */
    private final ChatLines details = new ChatLines();
    /** Wrapped history independent of the status refresh. */
    private final ChatLines transcript = new ChatLines();
    /** Chronological summaries without any target inspection data. */
    private final ArrayDeque<String> history = new ArrayDeque<>();
    /** Last visible pose per continuous personal observation. */
    private final Map<Long, String> poses = new HashMap<>();
    /** Highest personal sequence accepted for this visit, even after its summary expires. */
    private long sequence;
    /** Last complete reply. Reusing the same snapshot cannot restore a revoked target. */
    private Struct reply;
    /** Exact observation for which this reply still authorises details. */
    private Actor grant;
    /** Confirmed personal phase, weapon interval and resources, empty when unavailable. */
    @Getter(AccessLevel.PUBLIC)
    private String status = "";
    /** Current approved NPC summary, empty without a matching personal selection. */
    @Getter(AccessLevel.PUBLIC)
    private String target = "";
    /** Filter used for the last reflow, null after an append. */
    private String applied;
    /** Number of matching entries before line wrapping. */
    private int count;
    /** Whether the history page is open. */
    private boolean reading;
    /** Whether the desk should direct text events to this filter. */
    private boolean editing;
    /** Last drawn body, invalidated on a page change. */
    private Box painted;

    /** Apply a complete private reply and the latest public observations independently.
     * @param state same immutable reply until the next poll, or null on withdrawal
     * @param selected current personal selection, or null
     * @param actors authorised actors of the same visit
     * @return whether the displayed state or history changed
     * @throws IllegalArgumentException on a malformed private response
     */
    boolean update(Struct state, Actor selected, List<Actor> actors) {
        boolean changed = observe(actors);
        boolean fresh = state != reply;
        if (fresh && state != null) {
            for (var event : rows(state, "lines")) {
                long next = Long.parseLong(text(event, "sequence"));
                if (next <= sequence) continue;
                append(text(event, "line"));
                sequence = next;
                changed = true;
            }
        }
        boolean continuing = selected != null && selected.sameObservation(grant);
        boolean visible = state != null && selected != null && selected.reference() > 0
                && selected.attitude() != 0 && (fresh || continuing)
                && Long.toString(selected.reference()).equals(text(state, "reference"))
                && actors.stream().anyMatch(selected::sameObservation);
        var nextTarget = visible ? text(state, "target") : "";
        var nextStatus = state == null ? "" : text(state, "status");
        reply = state;
        grant = visible ? selected : null;
        if (!status.equals(nextStatus) || !target.equals(nextTarget)) {
            boolean keepPosition = !status.isEmpty() && (continuing || target.isEmpty() && nextTarget.isEmpty());
            target = nextTarget;
            status = nextStatus;
            String summary = target.isEmpty() ? status : status + "\n" + target;
            details.replace(summary.lines().toList(), keepPosition);
            changed = true;
        }
        return changed;
    }

    /** Compare confirmed actions only. Losing sight ends pose continuity and never implies a landing.
     * @param actors complete current observations
     * @return whether a public gesture was added
     */
    private boolean observe(List<Actor> actors) {
        boolean changed = false;
        var current = new java.util.HashSet<Long>();
        for (Actor actor : actors) {
            if (actor.reference() <= 0) continue;
            current.add(actor.observation());
            String action = actor.action();
            if (action.equals(poses.put(actor.observation(), action))) continue;
            boolean dragon = Game.ACCOUNT_DRAGON.equals(actor.name());
            String gesture = switch (action) {
                case "attack" -> dragon ? "Angriff · Biss" : "Angriff";
                case "block" -> "Block";
                case "dead" -> "Gefallen";
                case "fly" -> dragon ? "Flug" : "";
                case "land" -> dragon ? "Landung" : "";
                case "fire" -> dragon ? "Feuer · harmlos" : "";
                default -> "";
            };
            if (gesture.isEmpty()) continue;
            append((dragon ? "Drache" : actor.name()) + " · " + gesture);
            changed = true;
        }
        poses.keySet().retainAll(current);
        return changed;
    }

    /** Append a single authorised result or public gesture.
     * @param line plain text without identifiers or coordinates
     */
    private void append(String line) {
        if (history.size() == LIMIT) history.removeFirst();
        history.addLast(line);
        applied = null;
    }

    /** Search the original visit transcript independently of the visible filter.
     * @param part case-sensitive excerpt
     * @return whether any retained line contains the excerpt
     */
    public boolean contains(String part) {
        return history.stream().anyMatch(line -> line.contains(part));
    }

    /** Apply committed input only. Never count wrapped fragments as separate events.
     * @return number of matching history entries
     */
    public int matches() {
        if (!filter.value().equals(applied)) {
            applied = filter.value();
            var needle = applied.toLowerCase(Locale.ROOT);
            var results = history.stream().filter(line -> line.toLowerCase(Locale.ROOT).contains(needle)).toList();
            count = results.size();
            transcript.replace(results, true);
        }
        return count;
    }

    /** {@inheritDoc} */
    @Override public EntryField field() { return editing ? filter : null; }

    /** {@inheritDoc} */
    @Override public void blur() { editing = false; }

    /** Switch visible pages without losing the filter or the reading position.
     * @param log whether to show the history
     * @param focus whether to start filtering immediately
     */
    private void page(boolean log, boolean focus) {
        if (reading != log) painted = null;
        reading = log;
        editing = log && focus;
    }

    /** Compute the field from the same bounds for painting and pointer input.
     * @param body available area
     * @return filter bounds on the history page
     */
    private static Box editor(Box body) {
        return new Box(body.x() + GRIP, body.y() + body.height() - ROW, body.width() - 2 * GRIP, ROW);
    }

    /** {@inheritDoc} */
    @Override public void click(Box body, int x, int y) {
        if (!body.equals(painted) || !body.contains(x, y) || filter.composing()) return;
        if (y < body.y() + ROW) page(x >= body.x() + body.width() / 2, false);
        else editing = reading && editor(body).contains(x, y);
    }

    /** {@inheritDoc} */
    @Override public void press(Box body, int x) {
        if (editing && body.equals(painted)) filter.press(x - editor(body).x());
    }

    /** {@inheritDoc} */
    @Override public void drag(Box body, int x) {
        if (editing && body.equals(painted)) filter.drag(x - editor(body).x());
    }

    /** {@inheritDoc} */
    @Override public void scroll(int direction) {
        (reading ? transcript : details).scroll(direction);
    }

    /** {@inheritDoc} */
    @Override public boolean key(int key, int modifiers, boolean repeat) {
        if (editing && filter.composing()) {
            if (!repeat) filter.key(key, modifiers);
            return true;
        }
        if (key == SDLK_TAB && (modifiers & SDL_KMOD_CTRL) != 0) return false;
        if (key == SDLK_ESCAPE) {
            if (repeat) return true;
            if (editing) blur();
            else if (reading) page(false, false);
            else return false;
            return true;
        }
        if ((modifiers & (SDL_KMOD_CTRL | SDL_KMOD_ALT | SDL_KMOD_GUI | SDL_KMOD_MODE)) != 0) {
            if (editing && !repeat) filter.key(key, modifiers);
            return true;
        }
        switch (key) {
            case SDLK_TAB, SDLK_RETURN, SDLK_KP_ENTER -> {
                if (!repeat) page(true, !editing);
            }
            case SDLK_UP, SDLK_DOWN -> scroll(key == SDLK_UP ? -1 : 1);
            case SDLK_PAGEUP, SDLK_PAGEDOWN -> {
                int rows = (reading ? transcript : details).page();
                scroll(key == SDLK_PAGEUP ? -rows : rows);
            }
            case SDLK_LEFT, SDLK_RIGHT -> {
                if (editing) filter.key(key, modifiers);
                else page(key == SDLK_RIGHT, false);
            }
            default -> { if (editing) filter.key(key, modifiers); }
        }
        return true;
    }

    /** {@inheritDoc} */
    @Override public void draw(Graphics2D g, Box body) {
        painted = null;
        int x = body.x(), y = body.y(), width = body.width();
        if (width < 180 || body.height() < 3 * ROW) {
            label(g, "Werkzeug vergrößern", x + 5, y + 17, 12, LIGHT);
            return;
        }
        painted = body;
        int half = width / 2;
        g.setColor(GOLD);
        g.fillRoundRect(reading ? x + half : x, y + 1, half, ROW - 2, 8, 8);
        label(g, "Status", x + 6, y + 17, 12, reading ? CREAM : DARK);
        label(g, "Protokoll · " + matches(), x + half + 4, y + 17, width < 220 ? 11 : 12, reading ? DARK : CREAM);
        if (!reading) {
            var area = new Box(x + GRIP, y + ROW, width - 2 * GRIP, body.height() - ROW);
            if (status.isEmpty()) label(g, "Kein Kampfstatus", area.x(), area.y() + 16, 12, LIGHT);
            else details.draw(g, area);
            return;
        }
        var area = new Box(x + 4, y + ROW, width - 8, body.height() - 2 * ROW);
        if (count == 0) label(g, history.isEmpty() ? "Noch keine Einträge" : "Keine Treffer",
                area.x(), area.y() + 16, 12, LIGHT);
        else transcript.draw(g, area);
        Box box = editor(body);
        g.setColor(CREAM);
        g.fillRoundRect(box.x(), box.y() + 1, box.width(), ROW - 2, 8, 8);
        if (!editing && filter.value().isEmpty())
            label(g, "Filtern · Tab", box.x() + 6, box.y() + 17, 12, DARK);
        filter.draw(g, box.x(), box.y(), box.width(), ROW);
        if (editing || filter.rejected()) {
            g.setColor(filter.rejected() ? new Color(0xd34c35) : GOLD);
            g.drawRoundRect(box.x(), box.y() + 1, box.width() - 1, ROW - 2, 8, 8);
        }
    }
}
