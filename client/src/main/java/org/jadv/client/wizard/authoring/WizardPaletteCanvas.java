package org.jadv.client.wizard.authoring;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import org.jadv.client.render.terrain.GroundTextures;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.protocol.terrain.Surface;
import org.lwjgl.sdl.SDL_Event;

import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_TEXT_INPUT;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Palette author controls inside the existing terrain window. Local paths and provenance stay in this form. */
final class WizardPaletteCanvas {
    /** Visible deliberate choices to leave the palette. */
    enum Exit {
        /** Remain in the current palette. */ NONE,
        /** Return to the draft with its original brush. */ BACK,
        /** Return to the draft with the selected confirmed version. */ BRUSH
    }

    /** Text input field and bounds enforced before entering a palette request. */
    @lombok.RequiredArgsConstructor
    private enum Field {
        /** Stable material family. */ ID("Kennung", 32, ""),
        /** Display name. */ NAME("Name", 64, ""),
        /** Author description. */ DESCRIPTION("Beschreibung", 256, ""),
        /** Six-digit RGB value. */ COLOUR("Grundfarbe", 7, "#526e3b"),
        /** Movement speed percentage. */ SPEED("Tempo %", 3, "100"),
        /** Decorative relief. */ HEIGHT("Höhe cm", 5, "0"),
        /** User-selected file name, never sent. */ PATH("PNG-Dateipfad", 2048, ""),
        /** User declaration for a new upload. */ ORIGIN("Herkunft", 240, "");

        /** Visible input label. */
        final String caption;
        /** Maximum local input length. */
        final int limit;
        /** Initial authoring value. */
        final String initial;
    }

    /** One logical clickable command.
     * @param bounds logical hit rectangle
     * @param label visible title
     * @param chosen selected control state
     * @param action user action
     */
    private record Button(Rectangle bounds, String label, boolean chosen, Runnable action) {}

    /** Dark editor panel background. */
    private static final Color BG = new Color(0x16262d);
    /** Ordinary control color. */
    private static final Color BUTTON = new Color(0x263e48);
    /** Highlight for a selected option. */
    private static final Color CHOSEN = new Color(0x415e62);

    /** Currently authorised palette state. */
    final TerrainPalette model;
    /** SDL handle borrowed for text editing. */
    private final long window;
    /** Original author inputs. */
    private final EnumMap<Field, EntryField> inputs = new EnumMap<>(Field.class);
    /** Current logical input hit rectangles. */
    private final EnumMap<Field, Rectangle> fields = new EnumMap<>(Field.class);
    /** Visible semantic buttons. */
    private final List<Button> buttons = new ArrayList<>();
    /** Currently focused native input field. */
    private EntryField field;
    /** Whether the author has explicitly accepted image use and transfer rights. */
    private boolean rights;
    /** New version's walkability. */
    private boolean walkable = true;
    /** New version's complete visibility flag. */
    private boolean transparent = true;
    /** Active result of the most recent control click. */
    private Exit exit = Exit.NONE;
    /** Local feedback for malformed number inputs before model admission. */
    private String formNotice = "";
    /** A catalogue click can inspect a confirmed version while preserving an author preview. */
    private boolean showSelected;
    /** First visible palette list row. */
    private int offset;
    /** Logical bounds of the confirmed version list. */
    private Rectangle list = new Rectangle();
    /** Logical height of one control row. */
    private int line = 23;

    /** Prepare a fresh palette form without opening a new native window.
     * @param model current authorised palette
     * @param window existing SDL handle or zero in a headless check
     */
    WizardPaletteCanvas(TerrainPalette model, long window) {
        this.model = model;
        this.window = window;
        for (var input : Field.values()) {
            var value = new EntryField(false, input.limit);
            value.value(input.initial);
            inputs.put(input, value);
        }
    }

    /** Draw author controls, version list and checked preview in one existing native window.
     * @param g output graphics in logical units
     * @param width screen width
     * @param height screen height
     * @param percent window interface preference
     */
    void paint(Graphics2D g, int width, int height, int percent) {
        line = Math.clamp(Math.min((height - 93) / 10, 12 * percent / 100 + 11), 18, 30);
        int size = Math.round(Math.min(line - 5f, width / 42f));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, size));
        g.setColor(BG);
        g.fillRect(0, 0, width, height);
        buttons.clear();
        fields.clear();
        int step = (width - 16) / 5;
        button(8, 8, step, "Gelände", false, () -> exit = Exit.BACK);
        button(8 + step, 8, step, "Vorschau", false, () -> submit(false));
        button(8 + 2 * step, 8, step, "Veröffentlichen", false, () -> submit(true));
        button(8 + 3 * step, 8, step, "Als Pinsel", false, () -> {
            if (model.getSelected() != null) exit = Exit.BRUSH;
        });
        button(8 + 4 * step, 8, step, "Vorlage", false, this::template);
        int top = line + 12;
        int left = width * 3 / 5 - 8;
        int labelWidth = Math.min(110, left / 3);
        for (var input : Field.values()) {
            int y = top + input.ordinal() * line;
            label(g, input.caption, 9, y + line - 5, labelWidth - 2);
            var area = new Rectangle(9 + labelWidth, y, left - labelWidth - 9, line - 2);
            fields.put(input, area);
            g.setColor(new Color(0xe4ebe5));
            g.fillRoundRect(area.x, area.y, area.width, area.height, 4, 4);
            inputs.get(input).draw(g, area.x, area.y, area.width, area.height);
        }
        int checks = top + Field.values().length * line;
        int half = left / 2;
        button(7, checks, half, "Begehbar", walkable, () -> { walkable = !walkable; changed(); });
        button(7 + half, checks, half, "Sichtdurchlässig", transparent, () -> { transparent = !transparent; changed(); });
        button(7, checks + line, left, "Eigene Rechte für Spiel, Übertragung und Cache", rights,
                () -> { rights = !rights; changed(); });
        list = new Rectangle(left + 15, top, width - left - 23, checks + 2 * line - top);
        versions(g);
        preview(g, height, checks + 2 * line + 5, width);
        for (var button : buttons) {
            var area = button.bounds;
            g.setColor(button.chosen ? CHOSEN : BUTTON);
            g.fillRoundRect(area.x, area.y, area.width, area.height, 5, 5);
            label(g, button.label, area.x + 5, area.y + area.height - 5, area.width - 10);
        }
        label(g, formNotice.isEmpty() ? model.getNotice() : formNotice, 8, height - 6, width - 16);
    }

    /** Dispatch a confirmed click without allowing author changes while a publication waits.
     * @param x screen column
     * @param y screen row
     * @return whether the user chose to leave or use a published brush
     */
    Exit click(int x, int y) {
        exit = Exit.NONE;
        if (model.publishing()) return exit;
        for (var spot : fields.entrySet()) {
            if (!spot.getValue().contains(x, y)) continue;
            var entry = inputs.get(spot.getKey());
            if (field != entry) {
                blur();
                field = entry;
                field.focus(window, true);
            }
            field.press(x - spot.getValue().x);
            return exit;
        }
        blur();
        if (list.contains(x, y)) {
            int index = offset + (y - list.y) / line;
            var entries = model.entries();
            if (index < entries.size()) {
                showSelected = true;
                formNotice = "";
                model.select(entries.get(index));
            }
            return exit;
        }
        for (var button : buttons) {
            if (button.bounds.contains(x, y)) {
                button.action.run();
                break;
            }
        }
        return exit;
    }

    /** Deliver keyboard editing without passing events to the world or terrain camera.
     * @param key SDL key code
     * @param modifiers keyboard modifiers
     * @return whether to suppress the outer wizard shortcuts
     */
    boolean key(int key, int modifiers) {
        if (field == null) return key != SDLK_ESCAPE && key != SDLK_F10;
        if (key == SDLK_RETURN || key == SDLK_KP_ENTER || key == SDLK_TAB || key == SDLK_ESCAPE) {
            if (!field.composing() || key == SDLK_ESCAPE) blur();
        } else {
            String before = field.value();
            field.key(key, modifiers);
            if (!before.equals(field.value())) changed();
        }
        return true;
    }

    /** Deliver a native text event only to the active field.
     * @param event SDL commit or provisional composition
     */
    void text(SDL_Event event) {
        if (field == null || model.publishing()) return;
        if (event.type() == SDL_EVENT_TEXT_INPUT) {
            field.text(event.text().textString());
            changed();
        } else field.editing(event.edit().textString());
    }

    /** Release the SDL text service without saving local input. */
    void blur() {
        if (field != null) {
            field.focus(window, false);
            field = null;
        }
    }

    /** Scroll only the confirmed version list in palette mode.
     * @param direction positive values show earlier entries
     */
    void wheel(int direction) {
        offset = Math.clamp(offset - direction * 3, 0, Math.max(0, model.entries().size() - list.height / line));
    }

    /** Assemble a new form snapshot and either preview it or submit that exact checked preview.
     * @param publish whether to explicitly publish instead of preparing a preview
     */
    private void submit(boolean publish) {
        try {
            var form = new TerrainPalette.Form(value(Field.ID), value(Field.NAME), value(Field.DESCRIPTION),
                    value(Field.COLOUR), walkable, Integer.parseInt(value(Field.SPEED)), transparent ? 100 : 0,
                    Integer.parseInt(value(Field.HEIGHT)), value(Field.PATH), value(Field.ORIGIN), rights);
            if (publish) model.publish(form);
            else {
                showSelected = false;
                model.preview(form);
            }
            formNotice = "";
        } catch (NumberFormatException invalid) {
            formNotice = "Tempo und Höhe als ganze Zahl eingeben.";
        }
    }

    /** Copy one published description to begin a later version, without implicit image provenance. */
    private void template() {
        var type = model.getSelected();
        if (type == null) return;
        inputs.get(Field.ID).value(type.id());
        inputs.get(Field.NAME).value(type.name());
        inputs.get(Field.DESCRIPTION).value(type.description());
        inputs.get(Field.COLOUR).value(type.colour());
        inputs.get(Field.SPEED).value(Integer.toString(type.speed()));
        inputs.get(Field.HEIGHT).value(Integer.toString(type.height()));
        inputs.get(Field.PATH).value("");
        inputs.get(Field.ORIGIN).value("");
        walkable = type.walkable();
        transparent = type.light() == 100;
        rights = false;
        changed();
    }

    /** Retire the previous checked preview when its author input changes. */
    private void changed() {
        formNotice = "";
        model.edited();
    }

    /** @param input requested field
     * @return committed text, without incidental surrounding whitespace
     */
    private String value(Field input) { return inputs.get(input).value().strip(); }

    /** Draw the version list separately from any unconfirmed preview.
     * @param g output graphics
     */
    private void versions(Graphics2D g) {
        var entries = model.entries();
        int rows = list.height / line;
        offset = Math.clamp(offset, 0, Math.max(0, entries.size() - rows));
        g.setColor(new Color(TerrainTile.DARK));
        g.fill(list);
        for (int i = 0; i < Math.min(rows, entries.size() - offset); i++) {
            var surface = entries.get(offset + i);
            int y = list.y + i * line;
            if (surface.equals(model.getSelected())) {
                g.setColor(CHOSEN);
                g.fillRect(list.x, y, list.width, line);
            }
            g.setColor(Color.decode(surface.colour()));
            g.fillRect(list.x + 4, y + 4, 11, line - 8);
            label(g, surface.id() + " v" + surface.version(), list.x + 21, y + line - 5, list.width - 24);
        }
    }

    /** Paint the local or confirmed sample with identical opaque compositing to the game.
     * @param g output graphics
     * @param height native window height
     * @param y top of the preview
     * @param width native window width
     */
    private void preview(Graphics2D g, int height, int y, int width) {
        var preview = showSelected ? null : model.getPreview();
        Surface surface = preview == null ? model.getSelected() : preview.surface();
        var image = preview == null ? model.getSelectedImage() : preview.image();
        if (surface == null) return;
        int edge = Math.min(86, height - y - line);
        if (edge < 14) return;
        if (image == null) {
            g.setColor(Color.decode(surface.colour()));
            g.fillRect(9, y, edge, edge);
        } else g.drawImage(GroundTextures.composite(image, Integer.parseInt(surface.colour().substring(1), 16)),
                9, y, edge, edge, null);
        String title = preview == null ? surface.name() + " · v" + surface.version() : surface.name() + " · Vorschau";
        label(g, title, 17 + edge, y + line - 5, width - edge - 25);
        if (edge >= line * 2) label(g, surface.description(), 17 + edge, y + 2 * line - 5, width - edge - 25);
    }

    /** Register a logical button shared by drawing and input.
     * @param x left coordinate
     * @param y top coordinate
     * @param width available button width
     * @param label title
     * @param chosen selected state
     * @param action input callback
     */
    private void button(int x, int y, int width, String label, boolean chosen, Runnable action) {
        buttons.add(new Button(new Rectangle(x + 2, y + 1, width - 4, line - 2), label, chosen, action));
    }

    /** Draw a label within its own field rather than over adjacent controls.
     * @param destination output graphics
     * @param caption visible text
     * @param x left coordinate
     * @param baseline text baseline
     * @param width maximum available width
     */
    private static void label(Graphics2D destination, String caption, int x, int baseline, int width) {
        var g = (Graphics2D) destination.create();
        try {
            g.clipRect(x, baseline - g.getFont().getSize() - 3, width, g.getFont().getSize() + 6);
            g.setColor(Color.WHITE);
            g.drawString(caption, x, baseline);
        } finally {
            g.dispose();
        }
    }
}
