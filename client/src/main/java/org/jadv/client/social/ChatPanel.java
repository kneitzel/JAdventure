package org.jadv.client.social;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolForm;
import org.jadv.client.workspace.tools.Tools.Box;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** One visit's live chat. The desk owns SDL focus and the session owns delivery. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ChatPanel implements ToolForm {
    /** Server channels and private mute operations in keyboard order. */
    @RequiredArgsConstructor
    private enum Mode {
        /** Current group. */
        GROUP("Gruppe"),
        /** Local speech. */
        SAY("Sagen"),
        /** Direct message. */
        WHISPER("Flüstern"),
        /** Silence a name. */
        IGNORE("Ignorieren"),
        /** Remove a name from the ignore list. */
        ALLOW("Zulassen");

        /** German channel or action name. */
        private final String label;
    }

    /** Keyboard and pointer targets. */
    private enum Part {
        /** Cycle the destination or action. */
        CHANNEL,
        /** Recipient or muted name. */
        NAME,
        /** Current destination's draft. */
        TEXT,
        /** Submit the displayed action. */
        SEND,
        /** Inspect the full server disclosure or return to chat. */
        NOTICE
    }

    /** Width reserved at each bottom corner for either resize grip. */
    private static final int GRIP = 22;
    /** Header and field row height. */
    private static final int ROW = 26;
    /** Submitted once per explicit action. False means the local queue refused the request. */
    private final Predicate<Struct> send;
    /** Local feedback without chat contents. */
    private final Consumer<String> message;
    /** Separate drafts prevent accidentally broadcasting a whisper on a channel change. */
    private final Map<Mode, EntryField> drafts = Map.of(Mode.GROUP, new EntryField(false, 1000),
            Mode.SAY, new EntryField(false, 1000), Mode.WHISPER, new EntryField(false, 1000));
    /** Keep the intended recipient with the whisper draft across mute operations. */
    private final EntryField recipient = new EntryField(false, 64);
    /** Shared name for muting and unmuting. */
    private final EntryField mute = new EntryField(false, 64);
    /** Actual hit boxes in workspace coordinates. */
    private final Map<Part, Box> controls = new EnumMap<>(Part.class);
    /** Messages already released for this visit. */
    private final ChatLines transcript = new ChatLines();
    /** Full logging notice, scrollable independently of incoming chat. */
    private final ChatLines policy = new ChatLines();
    /** Last released messages, for cheap repeated polls. */
    private List<Struct> rows = List.of();
    /** Missing until the first complete social response. */
    private String logging = "";
    /** Whether the last reply includes a current group. */
    private boolean grouped;
    /** Whether the current disclosure has been drawn. */
    private boolean shown;
    /** Reading the disclosure in place of the composer. */
    private boolean reading;
    /** Last painted body, invalidated on a control change. */
    private Box painted;
    /** Current destination, never automatically changed to a broader audience. */
    private Mode mode = Mode.GROUP;
    /** Keyboard selection within this tool, absent on blur. */
    private Part focus;

    /** Use only current availability and disclosure. The owner releases messages separately.
     * @param state complete authorised social response or null during withdrawal
     * @return whether the presentation changed
     */
    boolean update(Struct state) {
        String notice = state == null ? "" : text(state, "logging");
        boolean member = state != null && !rows(state, "members").isEmpty();
        if (grouped == member && logging.equals(notice)) return false;
        grouped = member;
        if (!logging.equals(notice)) {
            blur();
            logging = notice;
            shown = false;
            painted = null;
            policy.replace(List.of(notice), false);
            reading = !notice.isBlank() && !notice.equals("Chatprotokoll aus");
        }
        return true;
    }

    /** Replace the transcript with the current visit's released lines, including repeat messages.
     * @param rows chronological rows with channel, name and body
     * @return whether a new transcript needs painting
     */
    boolean history(List<Struct> rows) {
        if (this.rows.equals(rows)) return false;
        this.rows = List.copyOf(rows);
        transcript.replace(this.rows.stream().map(ChatPanel::caption).toList(), true);
        return true;
    }

    /** Distinguish the system channel from a player with a similar name.
     * @param row live delivery
     * @return labelled plain text
     */
    private static String caption(Struct row) {
        String title = switch (text(row, "channel")) {
            case "SYSTEM" -> "System";
            case "GROUP", "SAY", "WHISPER" -> Mode.valueOf(text(row, "channel")).label + " · " + text(row, "name");
            default -> "Unbekannter Kanal";
        };
        return title + " · " + text(row, "body");
    }

    /** Current SDL editing target.
     * @return selected field or null outside text entry
     */
    @Override
    public EntryField field() {
        return focus == Part.NAME ? name() : focus == Part.TEXT ? drafts.get(mode) : null;
    }

    /** Choose the recipient without carrying changes to the ignore list into a private draft.
     * @return active name field or null for local and group speech
     */
    private EntryField name() {
        return switch (mode) {
            case WHISPER -> recipient;
            case IGNORE, ALLOW -> mute;
            case SAY, GROUP -> null;
        };
    }

    /** Leave the current control while keeping this visit's drafts. */
    @Override
    public void blur() {
        focus = null;
    }

    /** Determine the Tab order without hidden fields.
     * @return active controls in forward order
     */
    private List<Part> order() {
        return switch (mode) {
            case GROUP, SAY -> List.of(Part.CHANNEL, Part.TEXT, Part.SEND, Part.NOTICE);
            case WHISPER -> List.of(Part.CHANNEL, Part.NAME, Part.TEXT, Part.SEND, Part.NOTICE);
            case IGNORE, ALLOW -> List.of(Part.CHANNEL, Part.NAME, Part.SEND, Part.NOTICE);
        };
    }

    /** Rotate through the available actions without submitting.
     * @param step one for forward or minus one for backward
     */
    private void cycle(int step) {
        mode = Mode.values()[Math.floorMod(mode.ordinal() + step, Mode.values().length)];
        painted = null;
        focus = Part.CHANNEL;
    }

    /** Toggle the full disclosure and start at its first line. */
    private void disclosure() {
        reading = !reading;
        painted = null;
        focus = reading ? Part.NOTICE : Part.CHANNEL;
        if (reading) policy.scroll(Integer.MIN_VALUE);
    }

    /** Scroll a wrapped line or page without changing the editing selection.
     * @param direction negative towards older lines, positive towards newer lines
     */
    @Override
    public void scroll(int direction) {
        (reading ? policy : transcript).scroll(direction);
    }

    /** Handle SDL keyboard input before any world actions. Only the desk transfers SDL focus.
     * @param key SDL key code
     * @param modifiers SDL modifier mask
     * @param repeat automatic repeat
     * @return whether the tool consumed the key
     */
    @Override
    public boolean key(int key, int modifiers, boolean repeat) {
        var input = field();
        if (input != null && input.composing()) {
            if (!repeat) input.key(key, modifiers);
            return true;
        }
        if (key == SDLK_TAB && (modifiers & SDL_KMOD_CTRL) != 0) return false;
        if (key == SDLK_ESCAPE && !repeat) {
            if (reading && shown) disclosure();
            else if (focus != null) blur();
            else return false;
            return true;
        }
        if (!shown) return true;
        if ((modifiers & (SDL_KMOD_CTRL | SDL_KMOD_ALT | SDL_KMOD_GUI | SDL_KMOD_MODE)) == 0) {
            boolean shift = (modifiers & SDL_KMOD_SHIFT) != 0;
            switch (key) {
                case SDLK_UP, SDLK_DOWN -> scroll(key == SDLK_UP ? -1 : 1);
                case SDLK_PAGEUP, SDLK_PAGEDOWN -> {
                    int count = (reading ? policy : transcript).page();
                    scroll(key == SDLK_PAGEUP ? -count : count);
                }
                case SDLK_TAB -> {
                    if (repeat) return true;
                    if (reading) disclosure();
                    else {
                        var order = order();
                        int at = focus == null ? (shift ? 0 : -1) : order.indexOf(focus);
                        focus = order.get(Math.floorMod(at + (shift ? -1 : 1), order.size()));
                    }
                }
                case SDLK_RETURN, SDLK_KP_ENTER -> {
                    if (shift || repeat) return true;
                    if (reading || focus == Part.NOTICE) disclosure();
                    else if (focus == null) focus = order().get(1);
                    else if (focus == Part.CHANNEL) cycle(1);
                    else if (focus == Part.NAME && mode == Mode.WHISPER) focus = Part.TEXT;
                    else submit();
                }
                case SDLK_LEFT, SDLK_RIGHT -> {
                    if (input != null) input.key(key, modifiers);
                    else if (focus == Part.CHANNEL && !repeat) cycle(key == SDLK_LEFT ? -1 : 1);
                }
                default -> { if (input != null) input.key(key, modifiers); }
            }
        } else if (input != null && !repeat) input.key(key, modifiers);
        return true;
    }

    /** Validate the relevant fields only, preserving the original draft on local refusal. */
    private void submit() {
        if (mode == Mode.GROUP && !grouped) {
            message.accept("Du bist in keiner Gruppe.");
            return;
        }
        var name = name();
        String target = name == null ? "" : name.value().strip();
        if (name != null && (name.rejected() || target.isBlank())) {
            message.accept("Vollständigen Figurennamen eingeben (bis 64 Zeichen).");
            focus = Part.NAME;
            return;
        }
        var draft = drafts.get(mode);
        if (draft == null) {
            send.test(data("action", mode == Mode.IGNORE ? "ignore" : "unignore", "name", target));
            return;
        }
        String body = draft.value().strip();
        if (draft.rejected() || body.isBlank() || body.codePointCount(0, body.length()) > 500) {
            message.accept("1 bis 500 Zeichen ohne Zeilenumbruch eingeben.");
            focus = Part.TEXT;
            return;
        }
        if (send.test(data("action", "chat", "channel", mode.name(), "name", target, "body", body))) {
            draft.value("");
        }
    }

    /** Select or invoke a control only in the current painted layout.
     * @param body available area below the title
     * @param x pointer column
     * @param y pointer row
     */
    @Override
    public void click(Box body, int x, int y) {
        if (!body.equals(painted) || field() != null && field().composing()) return;
        for (var entry : controls.entrySet()) {
            if (!entry.getValue().contains(x, y)) continue;
            focus = entry.getKey();
            switch (focus) {
                case CHANNEL -> cycle(1);
                case NOTICE -> disclosure();
                case SEND -> submit();
                case NAME, TEXT -> { /* The desk starts selection after transferring focus. */ }
            }
            return;
        }
        blur();
    }

    /** Begin selection once the desk has attached the SDL window.
     * @param body current tool bounds
     * @param x pointer column
     */
    @Override
    public void press(Box body, int x) {
        if (body.equals(painted) && field() != null) {
            Box box = controls.get(focus);
            if (box != null && x >= box.x() && x < box.x() + box.width()) field().press(x - box.x());
        }
    }

    /** Extend the selection beyond the clipped field if needed.
     * @param body current tool bounds
     * @param x pointer column
     */
    @Override
    public void drag(Box body, int x) {
        if (body.equals(painted) && field() != null && controls.containsKey(focus))
            field().drag(x - controls.get(focus).x());
    }

    /** Draw a complete header, transcript and input line even at the minimum tool size.
     * @param g overlay context
     * @param body available area below the title
     */
    @Override
    public void draw(Graphics2D g, Box body) {
        controls.clear();
        painted = null;
        int x = body.x(), y = body.y(), width = body.width();
        if (logging.isBlank() || width < 180 || body.height() < 3 * ROW) {
            shown = false;
            label(g, logging.isBlank() ? "Chat wird geladen …" : "Werkzeug vergrößern", x + 5, y + 17, 12, LIGHT);
            return;
        }
        painted = body;
        shown = true;
        if (reading) {
            button(g, Part.NOTICE, new Box(x + 2, y, width - 4, ROW), "Zum Chat · Esc");
            policy.draw(g, new Box(x + GRIP, y + ROW, width - 2 * GRIP, body.height() - ROW));
            return;
        }
        int channel = width < 250 ? 80 : 102;
        button(g, Part.CHANNEL, new Box(x + 2, y, channel, ROW), mode.label + " ›");
        var notice = new Box(x + channel + 4, y, width - channel - 6, ROW);
        var metrics = g.getFontMetrics(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        String shortForm = logging.equals("Chatprotokoll aus") ? "Protokoll aus" : "Protokoll an ›";
        button(g, Part.NOTICE, notice, metrics.stringWidth(logging) <= notice.width() - 8 ? logging : shortForm);
        int bottom = y + body.height() - ROW;
        int sendWidth = width < 240 ? 36 : 66;
        int available = width - 2 * GRIP - sendWidth - 2;
        boolean whisper = mode == Mode.WHISPER;
        boolean stacked = whisper && width < 340 && body.height() >= 4 * ROW;
        var area = new Box(x + 4, y + ROW, width - 8, body.height() - (stacked ? 3 : 2) * ROW);
        transcript.draw(g, area);
        int start = x + GRIP;
        var name = name();
        if (name != null) {
            int span = whisper && !stacked ? available / 2 - 1 : available;
            edit(g, Part.NAME, name, new Box(start, stacked ? bottom - ROW : bottom, span, ROW),
                    span >= 104 ? "Figurenname" : "Name");
            if (!stacked) start += span + 2;
        }
        var draft = drafts.get(mode);
        if (draft != null) {
            int span = x + GRIP + available - start;
            edit(g, Part.TEXT, draft, new Box(start, bottom, span, ROW), span >= 92 ? "Nachricht" : "Text");
        }
        String action = draft == null ? "OK" : sendWidth < 50 ? "↵" : "Senden";
        if (mode == Mode.GROUP && !grouped) action = sendWidth < 50 ? "—" : "Inaktiv";
        button(g, Part.SEND, new Box(x + width - GRIP - sendWidth, bottom, sendWidth, ROW), action);
    }

    /** Paint one button and retain its exact pointer target.
     * @param g overlay context
     * @param part keyboard target
     * @param box button bounds
     * @param title caption
     */
    private void button(Graphics2D g, Part part, Box box, String title) {
        controls.put(part, box);
        g.setColor(focus == part ? GOLD : new Color(0x235154));
        g.fillRoundRect(box.x(), box.y() + 1, box.width(), ROW - 2, 8, 8);
        label(g, title, box.x() + 4, box.y() + 17, box.width() <= 94 ? 11 : 12, focus == part ? DARK : CREAM);
    }

    /** Paint an editable, horizontally scrolling line with a visible selection and rejection marker.
     * @param g overlay context
     * @param part keyboard target
     * @param input field model
     * @param box field bounds
     * @param placeholder short field label
     */
    private void edit(Graphics2D g, Part part, EntryField input, Box box, String placeholder) {
        controls.put(part, box);
        g.setColor(CREAM);
        g.fillRoundRect(box.x(), box.y() + 1, box.width(), ROW - 2, 8, 8);
        if (focus != part && input.value().isEmpty()) {
            label(g, placeholder, box.x() + 6, box.y() + 17, 11, new Color(0x51746e));
        }
        input.draw(g, box.x(), box.y(), box.width(), ROW);
        if (focus == part || input.rejected()) {
            g.setColor(input.rejected() ? new Color(0xd34c35) : GOLD);
            g.drawRoundRect(box.x(), box.y() + 1, box.width() - 1, ROW - 2, 8, 8);
        }
    }
}
