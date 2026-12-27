package org.jadv.client;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jadv.client.Tools.Box;
import org.jadv.protocol.Vocation;

import static org.jadv.client.DeskView.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Personal development tool. A click and keyboard activation share the last painted release. */
@Accessors(fluent = true)
final class CareerPanel implements ToolForm {
    /** Design units per line. */
    private static final int LINE = 24;
    /** Type used to measure both informational and interactive text. */
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);

    /** Actions and local selector controls. */
    enum Action {
        /** Browse published paths. */ PATH,
        /** Browse six attributes. */ ATTRIBUTE,
        /** Commit a previewed class path. */ SWITCH,
        /** Commit one previewed point. */ POINT,
        /** Request a new practice attempt. */ BEGIN,
        /** Perform exactly one training step. */ MOVE,
        /** Move up one displayed line. */ UP,
        /** Move down one displayed line. */ DOWN
    }

    /** One immutable action linked to the releases visible at selection.
     * @param action visible command
     * @param view current class preview for network actions
     * @param practice current exercise result for a move
     * @param move exact practice move, otherwise empty
     */
    record Command(Action action, CareerView view, CareerView.Practice practice, String move) {}

    /** One caption or interactive row before wrapping.
     * @param text complete visible caption
     * @param command activated action or null for information
     */
    private record Row(String text, Command command) {}
    /** One measured line of a caption.
     * @param layout measured text and paint direction
     * @param command same action for each line of a wrapped control
     */
    private record Line(TextLayout layout, Command command) {}
    /** One painted click target.
     * @param box absolute design bounds
     * @param command action painted in this box
     */
    private record Hit(Box box, Command command) {}

    /** Shared path names, prefixed with the base class. */
    private final List<String> paths;
    /** Permanent class label. */
    private final String name;
    /** Submit a command selected from the current release. */
    private final Consumer<Command> send;
    /** Current path and attribute choice. */
    @Getter(AccessLevel.PACKAGE)
    private CareerView.Selection choice = CareerView.Selection.BASE;
    /** Current validated preview, or null until available. */
    private CareerView view;
    /** Bound trainer choices, or null away from practice. */
    private CareerView.Practice practice;
    /** Whether the trainer is nearby and personally released. */
    private boolean nearby;
    /** Whether a change owns the request slot. */
    private boolean changing;
    /** Current explicit feedback while the preview is unavailable. */
    private String notice = "";
    /** First visible wrapped line. */
    private int first;
    /** Maximum scroll offset after reflow. */
    private int limit;
    /** Last painted area, so a resize never redirects an old click. */
    private Box painted;
    /** Keyboard-selected control. */
    private Command focus;
    /** Bring the selected control into view on the next draw. */
    private boolean reveal;
    /** Stable order for keyboard traversal after painting. */
    private List<Command> controls = List.of();
    /** Visible pointer targets for the last painted state. */
    private final List<Hit> hits = new ArrayList<>();

    /** Start with the base class preview and first attribute.
     * @param vocation fixed character class
     * @param send command consumer
     */
    CareerPanel(Vocation vocation, Consumer<Command> send) {
        this.send = send;
        paths = java.util.stream.Stream.concat(java.util.stream.Stream.of(""), vocation.paths().stream()).toList();
        name = vocation.name();
    }

    /** Refresh owned controls. Do not retain obsolete clickable geometry.
     * @param preview current authority for this exact choice, or null
     * @param attempt latest training result, or null
     * @param trainer whether practice is locally available
     * @param mutation whether a write is in flight
     * @param status last local explanation of the release
     * @return whether the overlay must repaint
     */
    boolean update(CareerView preview, CareerView.Practice attempt, boolean trainer, boolean mutation, String status) {
        if (Objects.equals(preview, view) && Objects.equals(attempt, practice) && trainer == nearby
                && mutation == changing && notice.equals(status)) return false;
        view = preview;
        practice = attempt;
        nearby = trainer;
        changing = mutation;
        notice = status;
        invalidate();
        return true;
    }

    /** Flush pointer targets immediately when release or geometry changes. */
    private void invalidate() {
        painted = null;
        controls = List.of();
        hits.clear();
    }

    /** No text entry is required to choose attributes or practice moves.
     * @return always null
     */
    @Override public EntryField field() { return null; }

    /** Release keyboard focus. */
    @Override public void blur() { focus = null; reveal = false; }

    /** This tool has no text caret.
     * @param body available area
     * @param x pointer column
     */
    @Override public void press(Box body, int x) { }

    /** This tool has no selection drag.
     * @param body available area
     * @param x pointer column
     */
    @Override public void drag(Box body, int x) { }

    /** Use the approved action painted under the pointer.
     * @param body current body
     * @param x design column
     * @param y design row
     */
    @Override public void click(Box body, int x, int y) {
        if (!body.equals(painted)) return;
        for (var hit : hits) {
            if (!hit.box().contains(x, y)) continue;
            var command = hit.command();
            if (controls.contains(command)) focus = command;
            activate(command, 1);
            return;
        }
    }

    /** Change the viewport without selecting a hidden action.
     * @param direction positive down, negative up
     */
    @Override public void scroll(int direction) {
        first = Math.clamp((long) first + direction, 0, limit);
        reveal = false;
        invalidate();
    }

    /** Move between controls or activate the chosen one. Key repeat never sends an action.
     * @param key SDL key code
     * @param modifiers SDL modifier bits
     * @param repeat automatic repeat
     * @return whether a key was consumed
     */
    @Override public boolean key(int key, int modifiers, boolean repeat) {
        switch (key) {
            case SDLK_TAB -> {
                if (!controls.isEmpty()) {
                    int step = (modifiers & SDL_KMOD_SHIFT) == 0 ? 1 : -1;
                    int index = controls.indexOf(focus);
                    focus = controls.get(index < 0 && step < 0 ? controls.size() - 1
                            : Math.floorMod(index + step, controls.size()));
                    reveal = true;
                }
            }
            case SDLK_UP, SDLK_DOWN -> scroll(key == SDLK_UP ? -1 : 1);
            case SDLK_RETURN, SDLK_KP_ENTER, SDLK_LEFT, SDLK_RIGHT -> {
                if (!repeat && focus != null && hits.stream().anyMatch(hit -> focus.equals(hit.command()))) {
                    if (key == SDLK_RETURN || key == SDLK_KP_ENTER
                            || focus.action() == Action.PATH || focus.action() == Action.ATTRIBUTE)
                        activate(focus, key == SDLK_LEFT ? -1 : 1);
                }
            }
            default -> { return false; }
        }
        return true;
    }

    /** Advance a local selector, scroll, or send an immutable command.
     * @param command visible control
     * @param step one step forward or backward through local choices
     */
    private void activate(Command command, int step) {
        switch (command.action()) {
            case UP -> scroll(-1);
            case DOWN -> scroll(1);
            case PATH, ATTRIBUTE -> {
                var path = choice.path();
                int attribute = choice.attribute();
                if (command.action() == Action.PATH)
                    path = paths.get(Math.floorMod(paths.indexOf(path) + step, paths.size()));
                else attribute = Math.floorMod(attribute + step, CareerView.ATTRIBUTES.size());
                choice = new CareerView.Selection(path, attribute);
                view = null;
                practice = null;
                invalidate();
                reveal = true;
            }
            default -> send.accept(command);
        }
    }

    /** Display the base path under its player-facing name.
     * @param path published class path or empty
     * @return label for the base or specialisation
     */
    private static String path(String path) { return path.isEmpty() ? "Grundklasse" : path; }

    /** Build the available rows in reading and navigation order.
     * @return controls and confirmed details
     */
    private List<Row> rows() {
        var rows = new ArrayList<Row>();
        rows.add(new Row(name + (view == null ? "" : " · Stufe " + view.level() + " · " + path(view.current())), null));
        rows.add(new Row("Richtung · " + path(choice.path()), selector(Action.PATH)));
        rows.add(new Row("Attribut · " + CareerView.ATTRIBUTES.get(choice.attribute()), selector(Action.ATTRIBUTE)));
        if (changing) {
            rows.add(new Row("Bestätigung ausstehend", null));
            return rows;
        }
        if (!notice.isEmpty()) rows.add(new Row(notice, null));
        if (view == null) {
            if (notice.isEmpty()) rows.add(new Row("Vorschau wird geprüft", null));
            return rows;
        }
        rows.add(new Row(view.preview(), null));
        if (view.ready() && !choice.path().equals(view.current()))
            rows.add(new Row("Richtung wechseln", new Command(Action.SWITCH, view, null, "")));
        if (view.canSpend())
            rows.add(new Row("Punkt vergeben " + view.change(), new Command(Action.POINT, view, null, "")));
        if (!choice.path().isEmpty()) appendTraining(rows);
        rows.add(new Row(view.info(), null));
        return rows;
    }

    /** Keep local selectors disabled while a change is in flight.
     * @param action path or attribute selector or scroll button
     * @return its command, or null while changing a profile
     */
    private Command selector(Action action) {
        return changing ? null : new Command(action, null, null, "");
    }

    /** Append the curriculum, eligible training choices and current step.
     * @param rows output list for the visible tool
     */
    private void appendTraining(List<Row> rows) {
        rows.add(new Row(view.lesson(), null));
        if (view.learned()) {
            rows.add(new Row("Prüfung bestanden", null));
        } else if (!view.training() || !nearby) {
            rows.add(new Row(view.level() < 10 ? "Ausbildung ab Stufe 10" : "Beim Bauern außerhalb des Kampfes üben", null));
        } else if (practice == null || practice.moves().isEmpty()) {
            rows.add(new Row("Prüfung beginnen", new Command(Action.BEGIN, view, null, "")));
        } else {
            rows.add(new Row(practice.message(), null));
            for (var move : practice.moves()) rows.add(new Row(move, new Command(Action.MOVE, view, practice, move)));
        }
    }

    /** Render whole wrapped rows and retain their exact hit bounds.
     * @param g clipped workspace
     * @param body area below the title
     */
    @Override public void draw(Graphics2D g, Box body) {
        painted = body;
        hits.clear();
        int page = body.height() / LINE;
        if (page == 0 || body.width() < 120) {
            controls = List.of();
            return;
        }
        var rows = rows();
        controls = rows.stream().map(Row::command).filter(Objects::nonNull).toList();
        if (focus != null && !controls.contains(focus)) focus = null;
        int span = body.width() - LINE - 4;
        var lines = wrap(g, rows, span - 10);
        limit = Math.max(0, lines.size() - page);
        first = Math.min(first, limit);
        if (reveal && focus != null) {
            for (int i = 0; i < lines.size(); i++) {
                if (!focus.equals(lines.get(i).command())) continue;
                first = Math.clamp(first, Math.max(0, i - page + 1), i);
                break;
            }
        }
        reveal = false;
        for (int i = first; i < Math.min(first + page, lines.size()); i++) {
            var line = lines.get(i);
            var box = new Box(body.x() + 2, body.y() + (i - first) * LINE, span, LINE);
            paint(g, box, line.command());
            g.setColor(line.command() == null ? LIGHT : GOLD);
            line.layout().draw(g, box.x() + 5, box.y() + 17);
        }
        int right = body.x() + body.width() - LINE - 2;
        if (first > 0) arrow(g, new Box(right, body.y(), LINE, LINE), Action.UP, "↑");
        if (first < limit) arrow(g, new Box(right, body.y() + (page - 1) * LINE, LINE, LINE), Action.DOWN, "↓");
    }

    /** Reflow at the actual font metrics, including long unbroken labels.
     * @param g drawing context
     * @param rows captions and their actions
     * @param width available line width
     * @return measured lines with stable control keys
     */
    private static List<Line> wrap(Graphics2D g, List<Row> rows, int width) {
        var lines = new ArrayList<Line>();
        for (var row : rows) {
            for (var paragraph : row.text().lines().filter(line -> !line.isBlank()).toList()) {
                var styled = new AttributedString(paragraph);
                styled.addAttribute(TextAttribute.FONT, FONT);
                var breaks = new LineBreakMeasurer(styled.getIterator(), g.getFontRenderContext());
                while (breaks.getPosition() < paragraph.length())
                    lines.add(new Line(breaks.nextLayout(width), row.command()));
            }
        }
        return lines;
    }

    /** Draw a clickable scroll arrow.
     * @param g drawing context
     * @param box hit rectangle
     * @param action scroll direction
     * @param label visible arrow
     */
    private void arrow(Graphics2D g, Box box, Action action, String label) {
        paint(g, box, new Command(action, null, null, ""));
        label(g, label, box.x() + 7, box.y() + 17, 12, GOLD);
    }

    /** Record and draw one clickable area, including its focus outline.
     * @param g drawing context
     * @param box hit rectangle
     * @param command action or null for information
     */
    private void paint(Graphics2D g, Box box, Command command) {
        if (command == null) return;
        hits.add(new Hit(box, command));
        g.setColor(DARK);
        g.fillRoundRect(box.x(), box.y() + 1, box.width(), LINE - 2, 6, 6);
        if (command.equals(focus)) {
            g.setColor(GOLD);
            g.drawRoundRect(box.x(), box.y() + 1, box.width() - 1, LINE - 2, 6, 6);
        }
    }
}
