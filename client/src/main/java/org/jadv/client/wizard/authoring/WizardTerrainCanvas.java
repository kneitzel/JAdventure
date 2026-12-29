package org.jadv.client.wizard.authoring;

import de.jadventure.world.terrain.GroundDraft.Brush;
import de.jadventure.world.terrain.GroundDraft.Target;
import de.jadventure.world.terrain.GroundDraft;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.lwjgl.sdl.SDL_Event;

import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_TEXT_INPUT;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Canvas controls for the online draft, using the shared terrain grammar and SDL text input. */
public final class WizardTerrainCanvas {
    /** Result of leaving an editor control or the entire native window. */
    public enum Exit {
        /** Stay on the terrain workbench. */ NONE,
        /** Return to the ordinary privileged inspection. */ MAP,
        /** Close the whole wizard window. */ WINDOW
    }

    /** One screen target shared by drawing and pointer dispatch.
     * @param bounds logical screen rectangle
     * @param caption visible command title
     * @param active highlight for the chosen brush or layer
     * @param action local decision on activation
     */
    private record Control(Rectangle bounds, String caption, boolean active, Runnable action) {}

    /** Base panel palette. */
    private static final Color BG = new Color(0x16262d);
    /** Ordinary control color. */
    private static final Color BUTTON = new Color(0x263e48);
    /** Highlight selected controls. */
    private static final Color ACTIVE = new Color(0x415e62);
    /** Outline of a local edit. */
    private static final Color DRAFT = new Color(0xffd883);
    /** Outline of a visible stored comparison. */
    private static final Color STORED = new Color(0x62e2d0);

    /** Model bound to this wizard's existing visit. */
    private final TerrainWorkbench model;
    /** SDL handle borrowed for the native text input service. */
    private final long window;
    /** Confirmed entry position for map, level and instance scope defaults. */
    private final Point entry;
    /** Latest laid-out clickable controls. */
    private final List<Control> controls = new ArrayList<>();
    /** User-authored description. */
    private final EntryField reason = new EntryField(false, 160);
    /** Number typed for a history comparison. */
    private final EntryField version = new EntryField(false, 10);
    /** Current native owner of text input, if any. */
    private EntryField field;
    /** Logical local terrain viewport. */
    private Rectangle area = new Rectangle();
    /** Bounds of the description editor. */
    private Rectangle reasonBox = new Rectangle();
    /** Bounds of the history version editor. */
    private Rectangle versionBox = new Rectangle();
    /** Separate terrain camera, in target-local metres. */
    private Point centre;
    /** Target used to initialise the camera for the currently ready layer. */
    private Target positioned;
    /** Last stored comparison brought into view explicitly. */
    private TerrainWorkbench.Comparison shown;
    /** Local camera magnification. */
    private double zoom = 1;
    /** Active brush for the next deliberate stroke. */
    private Brush brush = Brush.GRASS;
    /** Confirmed custom brush currently selected instead of a basic brush. */
    private Surface custom;
    /** Names and colours chosen during this editor release for detached local previews. */
    private final java.util.Map<Character, Surface> materials = new java.util.HashMap<>();
    /** Optional palette authoring page in the same native window. */
    private WizardPaletteCanvas palette;
    /** Hovered local cell, reported without issuing a new request. */
    private Point pointer;
    /** Pending close decision for a dirty draft. */
    private Exit close = Exit.NONE;
    /** Pending return to the terrain while the palette has unconfirmed inputs. */
    private WizardPaletteCanvas.Exit paletteExit = WizardPaletteCanvas.Exit.NONE;
    /** Pending target change that needs an explicit discard. */
    private Target switchTo;
    /** Result selected through a drawn control since the latest pointer dispatch. */
    private Exit result = Exit.NONE;

    /** Reuse one authorised workbench inside the existing native map window.
     * @param model online draft and history
     * @param window native handle, zero in a headless check
     * @param centre starting camera for the running instance
     */
    public WizardTerrainCanvas(TerrainWorkbench model, long window, Point centre) {
        this.model = model;
        this.window = window;
        this.entry = centre;
        this.centre = centre;
    }

    /** Paint the terrain workbench and whichever decision or fields currently own input.
     * @param g output graphics in logical units
     * @param width native logical width
     * @param height native logical height
     * @param percent window interface preference
     */
    public void paint(Graphics2D g, int width, int height, int percent) {
        int line = Math.clamp(Math.round(15 * percent / 100f) + 10, 20, 32);
        float size = Math.min(line - 7f, width / 40f);
        controls.clear();
        g.setColor(BG);
        g.fillRect(0, 0, width, height);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, Math.round(size)));
        if (palette != null) {
            palette.paint(g, width, height, percent);
            if (asking()) prompt(g, width, height, line);
            return;
        }
        int step = (width - 16) / 5;
        add(8, 8, step, line, "Magierkarte", false, () -> result = leave(Exit.MAP));
        add(8 + step, 8, step, line, "Rückgängig", false, () -> model.undo(false));
        add(8 + 2 * step, 8, step, line, "Wiederholen", false, () -> model.undo(true));
        add(8 + 3 * step, 8, step, line, "Verwerfen", false, model::discard);
        add(8 + 4 * step, 8, step, line, "Palette", false, this::openPalette);
        for (var target : Target.values()) {
            add(8 + target.ordinal() * step, 8 + line, step, line, label(target), model.getTarget() == target,
                    () -> select(target));
        }
        add(8 + 4 * step, 8 + line, step, line, "Neu laden", false, () -> select(model.getTarget()));
        var draft = model.getDraft();
        String scope = draft == null ? (model.getNotice().isEmpty() ? "Bearbeitungsziel wird geladen …" : "Bearbeitungsziel wählen")
                : draft.getScope().uses();
        text(g, scope, 9, 3 * line + 2, width - 18);

        int side = Math.clamp(width / 3, 172, 350);
        area = new Rectangle(8, 3 * line + 8, width - side - 21, height - 7 * line - 8);
        if (draft != null) {
            if (positioned != model.getTarget()) {
                home(draft);
                positioned = model.getTarget();
            }
            var stored = model.getComparison();
            if (stored != null && stored != shown && stored.target() == model.getTarget()) {
                shown = stored;
                var first = stored.changes().getFirst();
                if (!area.contains(x(first.x()), y(first.y()))) centre = new Point(first.x() + .5, first.y() + .5);
            }
            bound();
            map(g, draft);
        }
        sidebar(g, width - side - 8, side, line);
        footer(g, width, height, line);
        drawControls(g);
        if (asking()) prompt(g, width, height, line);
    }

    /** Route a click to a modal decision, one field, a tool or a painted field.
     * @param x screen column
     * @param y screen row
     * @return departure confirmed by the selected control
     */
    public Exit click(int x, int y) {
        result = Exit.NONE;
        if (!asking() && palette != null) {
            var choice = palette.click(x, y);
            if (choice != WizardPaletteCanvas.Exit.NONE) {
                if (palette.model.dirty()) paletteExit = choice;
                else finishPalette(choice);
            }
            return result;
        }
        if (!asking() && !model.applying()) {
            if (reasonBox.contains(x, y)) {
                focus(reason);
                reason.press(x - reasonBox.x);
                return result;
            }
            if (versionBox.contains(x, y)) {
                focus(version);
                version.press(x - versionBox.x);
                return result;
            }
        }
        blur();
        for (var control : List.copyOf(controls)) {
            if (!control.bounds.contains(x, y)) continue;
            control.action.run();
            return result;
        }
        if (!asking()) stroke(x, y, x, y);
        return result;
    }

    /** Paint an inclusive rectangle from a single pointer gesture.
     * @param x1 starting screen column
     * @param y1 starting screen row
     * @param x2 final screen column
     * @param y2 final screen row
     */
    public void stroke(int x1, int y1, int x2, int y2) {
        if (palette != null || asking() || model.getDraft() == null || !area.contains(x1, y1) || !area.contains(x2, y2)) return;
        blur();
        var start = cell(x1, y1);
        var end = cell(x2, y2);
        model.paint((int) Math.min(start.x(), end.x()), (int) Math.min(start.y(), end.y()),
                (int) Math.abs(end.x() - start.x()) + 1, (int) Math.abs(end.y() - start.y()) + 1,
                custom == null ? brush.getSymbol() : custom.symbol());
    }

    /** Route keyboard navigation or edit an active native input field.
     * @param key SDL key code
     * @param modifiers SDL modifier flags
     * @return true when the key belongs to the terrain workbench
     */
    public boolean key(int key, int modifiers) {
        if (key == SDLK_ESCAPE && asking()) {
            cancelPrompt();
            return true;
        }
        if (!asking() && palette != null) return palette.key(key, modifiers);
        if (key == SDLK_ESCAPE && field != null) {
            blur();
            return true;
        }
        if (key == SDLK_ESCAPE || key == SDLK_F10) return false;
        if (asking()) return true;
        if (field != null) {
            if (key == SDLK_RETURN || key == SDLK_KP_ENTER || key == SDLK_TAB) {
                if (field.composing()) return true;
                blur();
            } else field.key(key, modifiers);
            model.reason(reason.value());
            return true;
        }
        double step = 18 / zoom;
        switch (key) {
            case SDLK_LEFT -> pan(-step, 0);
            case SDLK_RIGHT -> pan(step, 0);
            case SDLK_UP -> pan(0, step);
            case SDLK_DOWN -> pan(0, -step);
            case SDLK_PLUS, SDLK_KP_PLUS -> zoom(1);
            case SDLK_MINUS, SDLK_KP_MINUS -> zoom(-1);
            case SDLK_HOME -> {
                var draft = model.getDraft();
                if (draft != null) {
                    home(draft);
                    bound();
                }
            }
            default -> { }
        }
        return true;
    }

    /** Receive only text events routed to this focused window.
     * @param event SDL commit or preedit
     */
    public void text(SDL_Event event) {
        if (palette != null && !asking()) {
            palette.text(event);
            return;
        }
        if (field == null || model.applying() || asking()) return;
        if (event.type() == SDL_EVENT_TEXT_INPUT) field.text(event.text().textString());
        else field.editing(event.edit().textString());
        model.reason(reason.value());
    }

    /** Release keyboard focus and provisional characters when ownership changes. */
    public void blur() {
        if (palette != null) palette.blur();
        if (field != null) {
            field.focus(window, false);
            field = null;
        }
    }

    /** Track a hovered field for precise coordinates and comparison values.
     * @param x screen column
     * @param y screen row
     */
    public void motion(int x, int y) {
        if (palette != null) return;
        pointer = area.contains(x, y) && model.getDraft() != null ? cell(x, y) : null;
    }

    /** Zoom the workbench independently of the main game and inspection cameras.
     * @param direction positive values zoom in
     */
    public void zoom(int direction) {
        if (palette != null && !asking()) {
            palette.wheel(direction);
            return;
        }
        if (!asking()) zoom = Math.clamp(zoom * Math.pow(1.25, direction), .35, 8);
    }

    /** Ask before losing a draft, or allow immediate departure for a clean editor.
     * @param exit whether this would leave the view or the entire window
     * @return immediate exit or an in-window prompt awaiting its decision
     */
    public Exit leave(Exit exit) {
        blur();
        if (asking()) return Exit.NONE;
        if (!dirty() && !applying()) return exit;
        close = exit;
        return Exit.NONE;
    }

    /** Open material authoring without abandoning the currently staged terrain draft. */
    private void openPalette() {
        var editor = model.openPalette();
        if (editor != null) palette = new WizardPaletteCanvas(editor, window);
    }

    /** Return to the terrain, carrying only a confirmed brush when requested.
     * @param choice requested exit from the palette
     */
    private void finishPalette(WizardPaletteCanvas.Exit choice) {
        if (choice == WizardPaletteCanvas.Exit.BRUSH) {
            custom = palette.model.getSelected();
            if (custom != null) materials.put(custom.symbol(), custom);
        }
        hidePalette();
    }

    /** Discard only the palette, leaving a separate placement draft intact. */
    private void hidePalette() {
        if (palette == null) return;
        palette.blur();
        palette = null;
        model.leavePalette();
    }

    /** @return whether the draft or current author preview would be lost */
    private boolean dirty() { return model.dirty() || palette != null && palette.model.dirty(); }

    /** @return whether a terrain or palette publication is still settling */
    private boolean applying() { return model.applying() || palette != null && palette.model.publishing(); }

    /** Transfer the native text service between the two author input fields.
     * @param next field owning the keyboard
     */
    private void focus(EntryField next) {
        if (field == next) return;
        blur();
        field = next;
        field.focus(window, true);
    }

    /** Route a target choice through local discard protection.
     * @param target requested layer
     */
    private void select(Target target) {
        if (model.dirty() || model.applying()) switchTo = target;
        else model.select(target);
    }

    /** @return whether the local draft decision owns all editor input */
    private boolean asking() {
        return close != Exit.NONE || switchTo != null || paletteExit != WizardPaletteCanvas.Exit.NONE;
    }

    /** Keep the active editor inputs and drop only the outstanding exit choice. */
    private void cancelPrompt() {
        close = Exit.NONE;
        switchTo = null;
        paletteExit = WizardPaletteCanvas.Exit.NONE;
    }

    /** Apply only the dismissal the author confirmed. */
    private void confirmPrompt() {
        if (paletteExit != WizardPaletteCanvas.Exit.NONE) finishPalette(paletteExit);
        else {
            hidePalette();
            model.discard();
            if (switchTo != null) model.select(switchTo);
            result = close;
        }
        cancelPrompt();
    }

    /** Lay out the above-map brush, reason and history controls.
     * @param g output graphics
     * @param x sidebar left
     * @param width sidebar width
     * @param preferred preferred row size
     */
    private void sidebar(Graphics2D g, int x, int width, int preferred) {
        int line = Math.max(18, Math.min(preferred, area.height / 8));
        int half = width / 2;
        int top = area.y;
        for (var choice : Brush.values()) {
            add(x + choice.ordinal() % 2 * half, top + choice.ordinal() / 2 * line, half, line,
                    choice.getLabel(), brush == choice && custom == null, () -> {
                        brush = choice;
                        custom = null;
                    });
        }
        text(g, "Beschreibung", x + 3, top + 3 * line - 5, width - 6);
        reasonBox = new Rectangle(x + 2, top + 3 * line, width - 4, line);
        entry(g, reasonBox, reason);
        add(x, top + 4 * line, half, line, "Prüfen", false, () -> model.check(reason.value()));
        add(x + half, top + 4 * line, half, line, "Übernehmen", false, () -> model.apply(reason.value()));
        text(g, "Version", x + 3, top + 6 * line - 5, width - 6);
        versionBox = new Rectangle(x + 2, top + 6 * line, half - 4, line);
        entry(g, versionBox, version);
        add(x + half, top + 6 * line, half, line, "Vergleichen", false, this::compare);
        add(x, top + 7 * line, width, line, "Wiederherstellung vormerken", false, model::proposeRestore);
    }

    /** Parse one positive version; a malformed value does not retire a previous request. */
    private void compare() {
        int number;
        try {
            number = Integer.parseInt(version.value().strip());
        } catch (NumberFormatException invalid) {
            number = 0;
        }
        model.compare(number);
    }

    /** Render the independent terrain projection, local stroke and stored differences.
     * @param destination output graphics
     * @param draft current authorised scope and local edits
     */
    private void map(Graphics2D destination, GroundDraft draft) {
        var g = (Graphics2D) destination.create();
        try {
            g.clip(area);
            g.setColor(new Color(TerrainTile.DARK));
            g.fill(area);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            for (var entry : model.getTerrain().entrySet()) {
                var tile = entry.getKey();
                var image = entry.getValue();
                int left = x(tile.x());
                int top = y(tile.y() + image.getHeight());
                g.drawImage(image, left, top, x(tile.x() + image.getWidth()) - left, y(tile.y()) - top, null);
            }
            var stored = shownComparison();
            if (stored != null && stored.target() == model.getTarget()) {
                for (var change : stored.changes()) outline(g, change.x(), change.y(), STORED);
            }
            for (var field : draft.cells()) {
                var colour = materials.get(field.value());
                g.setColor(colour == null ? new Color(TerrainTile.builtInColour(field.value())) : Color.decode(colour.colour()));
                g.fillRect(x(field.x()), y(field.y() + 1), Math.max(1, x(field.x() + 1) - x(field.x())),
                        Math.max(1, y(field.y()) - y(field.y() + 1)));
                outline(g, field.x(), field.y(), DRAFT);
            }
        } finally {
            g.dispose();
        }
    }

    /** @return active validation comparison or the last stored revision */
    private TerrainWorkbench.Comparison shownComparison() {
        return model.getPreview() == null ? model.getComparison() : model.getPreview();
    }

    /** Show local and durable state without merging either into personal map information.
     * @param g output graphics
     * @param width available screen width
     * @param height available screen height
     * @param line height of one label
     */
    private void footer(Graphics2D g, int width, int height, int line) {
        var draft = model.getDraft();
        if (draft != null) {
            String state = draft.getScope().width() + " × " + draft.getScope().height() + " · Basis " + draft.getBase()
                    + " · Version " + model.getLatest() + " · " + draft.cells().size() + " Felder";
            if (pointer != null) state += " · " + (int) pointer.x() + "/" + (int) pointer.y();
            if (model.getRestore() > 0) state += " · Wiederherstellung " + model.getRestore();
            if (custom != null) state += " · " + custom.id() + " v" + custom.version();
            text(g, state, 9, height - 3 * line - 4, width - 18);
        }
        var comparison = shownComparison();
        if (comparison != null) {
            String title = model.getPreview() == comparison ? "Vorschau" : "Version " + comparison.version();
            text(g, title + " · " + label(comparison.target()) + " · " + comparison.reason(), 9, height - 2 * line - 4, width - 18);
            if (model.getPreview() != comparison) {
                text(g, Instant.ofEpochMilli(comparison.time()) + " · " + comparison.author(), 9, height - line - 4, width - 18);
            }
            if (pointer != null && comparison.target() == model.getTarget()) {
                comparison.changes().stream().filter(c -> c.x() == (int) pointer.x() && c.y() == (int) pointer.y())
                        .findFirst().ifPresent(c -> text(g, c.before() + " → " + c.after(), width - 70,
                                height - 3 * line - 4, 60));
            }
        }
        text(g, model.getNotice(), 9, height - 6, width - 18);
    }

    /** Present the explicit continue-or-discard choice above the temporary draft.
     * @param g output graphics
     * @param width surface width
     * @param height surface height
     * @param line preferred row height
     */
    private void prompt(Graphics2D g, int width, int height, int line) {
        controls.clear();
        g.setColor(new Color(0, 0, 0, 166));
        g.fillRect(0, 0, width, height);
        int w = Math.min(410, width - 32);
        int x = (width - w) / 2;
        int y = (height - 4 * line) / 2;
        g.setColor(BG);
        g.fillRoundRect(x, y, w, 4 * line, 9, 9);
        String title = applying() ? "Die bestätigte Übernahme läuft."
                : dirty() ? "Änderungen an diesem Entwurf behalten?" : "Bearbeitung beenden?";
        text(g, title,
                x + 9, y + line, w - 18);
        add(x + 8, y + 2 * line, w / 2 - 8, line, "Weiterarbeiten", true, this::cancelPrompt);
        if (!applying()) add(x + w / 2, y + 2 * line, w / 2 - 8, line, dirty() ? "Verwerfen" : "Beenden", false,
                this::confirmPrompt);
        drawControls(g);
    }

    /** Register a logical action rectangle.
     * @param x left coordinate
     * @param y top coordinate
     * @param w width
     * @param h height
     * @param caption button text
     * @param selected highlight state
     * @param action activation callback
     */
    private void add(int x, int y, int w, int h, String caption, boolean selected, Runnable action) {
        controls.add(new Control(new Rectangle(x + 2, y + 1, w - 4, h - 2), caption, selected, action));
    }

    /** Render the exact hit rectangles.
     * @param g output graphics
     */
    private void drawControls(Graphics2D g) {
        for (var control : controls) {
            var box = control.bounds;
            g.setColor(control.active ? ACTIVE : BUTTON);
            g.fillRoundRect(box.x, box.y, box.width, box.height, 5, 5);
            text(g, control.caption, box.x + 5, box.y + box.height - 5, box.width - 10);
        }
    }

    /** Draw one visible native text input field.
     * @param g output graphics
     * @param box field bounds
     * @param editor associated single-line editor
     */
    private static void entry(Graphics2D g, Rectangle box, EntryField editor) {
        g.setColor(new Color(0xe4ebe5));
        g.fillRoundRect(box.x, box.y, box.width, box.height, 4, 4);
        editor.draw(g, box.x, box.y, box.width, box.height);
    }

    /** Keep commands, status and untrusted text within their own label width.
     * @param destination graphics context
     * @param value label contents
     * @param x first column
     * @param baseline text baseline
     * @param width clip width
     */
    private static void text(Graphics2D destination, String value, int x, int baseline, int width) {
        var g = (Graphics2D) destination.create();
        try {
            g.clipRect(x, baseline - g.getFont().getSize() - 3, width, g.getFont().getSize() + 7);
            g.setColor(Color.WHITE);
            g.drawString(value, x, baseline);
        } finally {
            g.dispose();
        }
    }

    /** Move to a new viewport location and let the next update request terrain.
     * @param dx eastward offset
     * @param dy northward offset
     */
    private void pan(double dx, double dy) {
        centre = new Point(centre.x() + dx, centre.y() + dy);
        bound();
    }

    /** Keep the working camera within the selected target. */
    private void bound() {
        var draft = model.getDraft();
        if (draft == null) return;
        centre = new Point(Math.clamp(centre.x(), 0, draft.getScope().width() - 0.5),
                Math.clamp(centre.y(), 0, draft.getScope().height() - 0.5));
        model.look((int) centre.x(), (int) centre.y());
    }

    /** Reset the online editing viewport within the intended coordinate space.
     * @param draft current target and bounds
     */
    private void home(GroundDraft draft) {
        centre = draft.getScope().target() == Target.PART ? new Point(draft.getScope().width() * .5, draft.getScope().height() * .5) : entry;
        zoom = 1;
    }

    /** @return screen scale in logical units per terrain cell */
    private double unit() { return 7 * zoom; }

    /** @param world target column
     * @return logical screen column
     */
    private int x(double world) { return (int) Math.round(area.getCenterX() + (world - centre.x()) * unit()); }

    /** @param world target row
     * @return logical screen row, increasing southward
     */
    private int y(double world) { return (int) Math.round(area.getCenterY() - (world - centre.y()) * unit()); }

    /** Invert the drawing projection for pointer-to-cell mapping.
     * @param x screen column
     * @param y screen row
     * @return integral terrain cell, which may fall outside the selected layer
     */
    private Point cell(int x, int y) {
        return new Point(Math.floor(centre.x() + (x - area.getCenterX()) / unit()),
                Math.floor(centre.y() - (y - area.getCenterY()) / unit()));
    }

    /** Mark a cell without painting the terrain beneath it.
     * @param g clipped map graphics
     * @param column terrain column
     * @param row terrain row
     * @param colour outline colour
     */
    private void outline(Graphics2D g, int column, int row, Color colour) {
        g.setColor(colour);
        g.drawRect(x(column), y(row + 1), Math.max(1, x(column + 1) - x(column) - 1),
                Math.max(1, y(row) - y(row + 1) - 1));
    }

    /** @param target distinct scope
     * @return visible German title used in both controls and comparisons
     */
    private static String label(Target target) {
        return switch (target) {
            case PART -> "Bauteil";
            case MAP -> "Karte";
            case LEVEL -> "Künftiges Level";
            case INSTANCE -> "Laufende Instanz";
        };
    }
}
