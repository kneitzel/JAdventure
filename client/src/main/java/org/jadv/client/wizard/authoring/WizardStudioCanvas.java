package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jadv.client.render.model.Clip;
import org.jadv.client.workspace.tools.EntryField;
import org.lwjgl.sdl.SDL_Event;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.text;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_TEXT_INPUT;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Native forms for a privileged content draft in the existing wizard window. */
public final class WizardStudioCanvas {
    /** Content sections and their corresponding screens. */
    @lombok.RequiredArgsConstructor
    private enum Page {
        /** Definitions with resolved inheritance and links. */ CATALOGUE("Katalog"),
        /** Interdependent scenario fields. */ RULES("Verbundregeln"),
        /** Controlled preview and local data exchange. */ EXCHANGE("Vorschau / Datei");

        /** Visible section title. */
        final String label;
    }

    /** One native field or button with the same paint and hit bounds.
     * @param area logical bounds
     * @param action pointer activation
     */
    private record Control(Rectangle area, Runnable action) {}

    /** Caption and confirmation for a consequential step.
     * @param title decision text
     * @param accept explicit action
     */
    private record Decision(String title, Runnable accept) {}

    /** Fields of one catalogue declaration in scan order. */
    private static final List<String> FIELDS = List.of("id", "kind", "base", "field", "operation", "type",
            "value", "implementation", "parameter", "reference");
    /** Initial form for a new independent scalar. */
    private static final Struct EMPTY = data("id", "", "kind", "ITEM", "base", "", "field", "power",
            "operation", "SET", "type", "INTEGER", "value", "0", "implementation", "", "parameter", "", "reference", "");
    /** Supported declaration choices, with implementations coming from the server. */
    private static final Map<String,List<String>> OPTIONS = Map.of(
            "kind", List.of("ITEM", "NPC", "PROPERTY", "EFFECT", "BEHAVIOUR", "RELATION"),
            "operation", List.of("SET", "INHERIT", "DISABLE"),
            "type", List.of("INTEGER", "FLOAT", "STRING", "BOOLEAN"));
    /** Dark wizard panel. */
    private static final Color PANEL = new Color(0x16262d);
    /** Text and local form captions. */
    private static final Color TEXT = new Color(0xe4ebe5);
    /** Editable background for the shared SDL text field. */
    private static final Color INPUT = new Color(0xe0efea);

    /** One author and server-bound draft, owned and advanced by the visit. */
    private final StudioWorkbench model;
    /** Native window borrowed when an input field gains focus. */
    private final long window;
    /** Native fields with edits keyed by data property. */
    private final Map<String,EntryField> fields = new LinkedHashMap<>();
    /** The last confirmed or locally reset value for each field. */
    private final Map<String,String> values = new LinkedHashMap<>();
    /** Inputs and controls painted in the last frame. */
    private final List<Control> controls = new ArrayList<>();
    /** Clock field in synthetic epoch milliseconds. */
    private final EntryField time = new EntryField(false, 20);
    /** Seed field for the deterministic random stream. */
    private final EntryField seed = new EntryField(false, 20);
    /** Requested historical revision to restore as a draft. */
    private final EntryField revision = new EntryField(false, 10);
    /** Active single-line editor, if any. */
    private EntryField focus;
    /** Which part of the content studio is visible. */
    private Page page = Page.CATALOGUE;
    /** Index of first visible field, rule or wrapped line. */
    private int scroll;
    /** Index of first visible catalogue record. */
    private int catalogue;
    /** Number of scrollable rows past the last full screen. */
    private int last;
    /** Horizontal split between the catalogue list and its detail. */
    private int split;
    /** Pixel height of each row. */
    private int line;
    /** Current width of the window in logical units. */
    private int width;
    /** Current height of the window in logical units. */
    private int height;
    /** Last applied draft generation. */
    private long shown = -1;
    /** Current catalogue record, or the default new form. */
    private Struct selected = EMPTY;
    /** Prompt for an explicit discard, publication or historical restore. */
    private Decision decision;
    /** Destination chosen by the author when this view is dismissed. */
    private WizardTerrainCanvas.Exit exit = WizardTerrainCanvas.Exit.NONE;

    /** Attach a content view without starting another connection.
     * @param model online content workbench
     * @param window current SDL surface, zero in a headless check
     */
    public WizardStudioCanvas(StudioWorkbench model, long window) {
        this.model = model;
        this.window = window;
        time.value("4000");
        seed.value("19");
    }

    /** Present the current form or one explicit decision at logical SDL scale.
     * @param g output canvas
     * @param width available logical width
     * @param height available logical height
     * @param percent window UI preference
     */
    public void paint(Graphics2D g, int width, int height, int percent) {
        if (shown != model.getDraftStamp() && model.getDraft() != null) {
            var id = fields.get("id");
            selected = find(id == null ? text(selected, "id") : id.value());
            load();
            shown = model.getDraftStamp();
        }
        this.width = width;
        this.height = height;
        line = Math.clamp(Math.round(15 * percent / 100f) + 10, 21, 33);
        g.setColor(PANEL);
        g.fillRect(0, 0, width, height);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, Math.min(line - 7, 17)));
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        controls.clear();
        var draft = model.getDraft();
        boolean ready = draft != null && !model.busy();
        bar(g, 0, List.of("Magierkarte", "Katalog", "Verbundregeln", "Vorschau / Datei", "Schließen"),
                List.of(() -> depart(WizardTerrainCanvas.Exit.MAP), () -> choose(Page.CATALOGUE),
                        () -> choose(Page.RULES), () -> choose(Page.EXCHANGE),
                        () -> depart(WizardTerrainCanvas.Exit.WINDOW)));
        label(g, draft == null ? "Inhaltsstudio" : "Inhaltsstudio · " + page.label + " · Basis " + draft.base()
                + (draft.dirty() || edited() ? " · Entwurf geändert" : ""), 9, 2 * line, width - 18);
        if (draft != null) {
            bar(g, 2 * line + 4, List.of("Rückgängig", "Wiederholen", "Verwerfen", "Aktivieren"),
                    java.util.Arrays.asList(ready && draft.undo() && !edited() ? () -> operation("undo") : null,
                            ready && draft.redo() && !edited() ? () -> operation("redo") : null,
                            ready ? this::discard : null, ready && draft.dirty() && !edited() ? this::publish : null));
            switch (page) {
                case CATALOGUE -> catalogue(g, draft, ready);
                case RULES -> rules(g, ready);
                case EXCHANGE -> exchange(g, ready);
            }
        }
        label(g, model.getNotice(), 9, height - 7, width - 18);
        if (decision != null) prompt(g);
    }

    /** Render selectable references and actual editable definition fields.
     * @param g canvas
     * @param draft received catalogue
     * @param ready whether the server can accept a new request
     */
    private void catalogue(Graphics2D g, StudioWorkbench.Draft draft, boolean ready) {
        int first = 5 * line + 7;
        split = width / 3;
        int available = visible(first);
        var entries = draft.entries();
        catalogue = Math.clamp(catalogue, 0, Math.max(0, entries.size() - available));
        for (int i = catalogue; i < Math.min(catalogue + available, entries.size()); i++) {
            var entry = entries.get(i);
            button(g, new Rectangle(8, first + (i - catalogue) * line, split - 13, line - 2),
                    text(entry, "kind") + " · " + text(entry, "id"), !edited(), () -> select(entry));
        }
        button(g, new Rectangle(8, 3 * line + 7, split - 13, line - 2), "Neue Definition", !edited(), () -> select(EMPTY));
        button(g, new Rectangle(split, 3 * line + 7, (width - split - 9) / 2, line - 2),
                "Definition prüfen", ready, this::put);
        button(g, new Rectangle((width + split) / 2, 3 * line + 7, (width - split - 18) / 2, line - 2),
                "Formular zurücksetzen", edited(), this::load);
        var reference = text(selected, "reference");
        var base = text(selected, "base");
        button(g, new Rectangle(8, 4 * line + 7, split / 2 - 9, line - 2),
                "Basis", !base.isEmpty() && !edited(), () -> select(find(base)));
        button(g, new Rectangle(split / 2 + 3, 4 * line + 7, split / 2 - 8, line - 2),
                "Bezug", !reference.isEmpty() && !edited(), () -> select(find(reference)));
        last = Math.max(0, FIELDS.size() - available);
        scroll = Math.clamp(scroll, 0, last);
        for (int i = scroll; i < Math.min(scroll + available, FIELDS.size()); i++) {
            String key = FIELDS.get(i);
            int y = first + (i - scroll) * line;
            label(g, key, split + 3, y + line - 5, 114);
            int left = split + 121;
            var bounds = new Rectangle(left, y, width - left - 8, line - 2);
            var options = choices(key);
            var field = fields.get(key);
            if (options.isEmpty()) input(g, bounds, field, ready);
            else button(g, bounds, field.value().isEmpty() ? "Keine Funktion ▸" : field.value() + " ▸", ready,
                    () -> field.value(options.get((options.indexOf(field.value()) + 1) % options.size())));
        }
        String detail = selected == EMPTY ? "Basis, Bezug und Typ werden zusammen geprüft." : text(selected, "label");
        label(g, detail, 9, height - line - 7, width - 18);
    }

    /** Render the connected rule form and submit the full replacement as one check.
     * @param g canvas
     * @param ready whether the server can accept a new request
     */
    private void rules(Graphics2D g, boolean ready) {
        int first = 5 * line + 7;
        int available = visible(first);
        int half = (width - 16) / 2;
        button(g, new Rectangle(8, 3 * line + 7, half - 2, line - 2), "Verbund prüfen", ready, this::checkRules);
        button(g, new Rectangle(8 + half, 3 * line + 7, half, line - 2), "Formular zurücksetzen", edited(), this::load);
        label(g, "Quest → Dialog → Fraktion → Angebot   ·   Klasse → Fähigkeit → Boss → Beute   ·   Rezept → Materialien",
                9, 5 * line, width - 18);
        last = Math.max(0, fields.size() - available);
        scroll = Math.clamp(scroll, 0, last);
        int i = 0;
        for (var entry : fields.entrySet()) {
            int row = i++ - scroll;
            if (row < 0 || row >= available) continue;
            int y = first + row * line;
            label(g, entry.getKey(), 12, y + line - 5, half - 12);
            input(g, new Rectangle(8 + half, y, half, line - 2), entry.getValue(), ready);
        }
    }

    /** Render synthetic controls and the private local file comparison.
     * @param g canvas
     * @param ready whether the server can accept a new request
     */
    private void exchange(Graphics2D g, boolean ready) {
        int part = (width - 16) / 5;
        int y = 3 * line + 8;
        label(g, "UTC in ms", 9, y + line - 5, part - 6);
        input(g, new Rectangle(8 + part, y, part - 2, line - 2), time, ready);
        label(g, "Seed", 11 + 2 * part, y + line - 5, part - 6);
        input(g, new Rectangle(8 + 3 * part, y, part - 2, line - 2), seed, ready);
        button(g, new Rectangle(8 + 4 * part, y, part, line - 2), "Vorschau", ready, this::preview);
        y += line;
        var actions = java.util.Arrays.<Runnable>asList(ready ? () -> operation("export") : null,
                ready ? model::compare : null, ready && model.isAdoptable() ? model::adopt : null);
        bar(g, y - 4, List.of("Datei anlegen", "Datei vergleichen", "Als Entwurf übernehmen"), actions);
        y += line;
        label(g, "Revision", 9, y + line - 5, part - 4);
        input(g, new Rectangle(8 + part, y, part - 2, line - 2), revision, ready);
        button(g, new Rectangle(8 + 2 * part, y, 3 * part, line - 2), "Revision als Entwurf laden", ready, this::restore);
        label(g, "Datei im Profil · jme/" + model.getFile().getFileName(), 9, y + 2 * line - 5, width - 18);
        int first = y + 2 * line;
        var lines = wrap(g, model.getSummary(), width - 22);
        int available = visible(first);
        last = Math.max(0, lines.size() - available);
        scroll = Math.clamp(scroll, 0, last);
        for (int i = scroll; i < Math.min(scroll + available, lines.size()); i++) {
            label(g, lines.get(i), 9, first + (i - scroll + 1) * line - 5, width - 18);
        }
    }

    /** Lay out the active decision as the only clickable plane.
     * @param g canvas
     */
    private void prompt(Graphics2D g) {
        controls.clear();
        g.setColor(new Color(0x263e48));
        g.fillRoundRect(12, height / 2 - line, width - 24, 3 * line + 10, 8, 8);
        label(g, decision.title, 20, height / 2, width - 40);
        bar(g, height / 2 + 5, List.of("Weiterarbeiten", "Bestätigen"), List.of(() -> decision = null, () -> {
            var accept = decision.accept;
            decision = null;
            accept.run();
        }));
    }

    /** Select a tab without dropping a local edit.
     * @param next requested section
     */
    private void choose(Page next) {
        if (page == next || edited()) return;
        page = next;
        load();
    }

    /** Populate from the checked state after changing the selected row or section.
     * @param entry checked declaration
     */
    private void select(Struct entry) {
        selected = entry;
        load();
    }

    /** Refresh local fields together while preserving exactly the selected definition. */
    private void load() {
        blur();
        fields.clear();
        values.clear();
        scroll = 0;
        if (model.getDraft() == null) return;
        switch (page) {
            case CATALOGUE -> FIELDS.forEach(key -> field(key, text(selected, key)));
            case RULES -> model.getDraft().rules().forEach(rule -> field(text(rule, "id"), text(rule, "value")));
            case EXCHANGE -> { }
        }
    }

    /** Create and initialize one bounded SDL field.
     * @param key exact server property
     * @param value last checked content
     */
    private void field(String key, String value) {
        var entry = new EntryField(false, 256);
        entry.value(value);
        fields.put(key, entry);
        values.put(key, value);
    }

    /** Test for a local edit worth preserving or checking.
     * @return whether the current form differs from reviewed values
     */
    private boolean edited() {
        return fields.entrySet().stream().anyMatch(e -> e.getValue().rejected()
                || !e.getValue().value().equals(values.get(e.getKey())));
    }

    /** Catalogue choices are finite, and runtime behaviour comes from approved server contracts.
     * @param key currently drawn declaration field
     * @return options to cycle, empty for an editable field
     */
    private List<String> choices(String key) {
        if (!key.equals("implementation")) return OPTIONS.getOrDefault(key, List.of());
        var choices = new ArrayList<String>();
        choices.add("");
        model.getDraft().contracts().forEach(contract -> choices.add(text(contract, "key")));
        return choices;
    }

    /** Find a checked declaration by its stable key.
     * @param id server-assigned declaration key
     * @return validated existing declaration or new form
     */
    private Struct find(String id) {
        return model.getDraft().entries().stream().filter(entry -> text(entry, "id").equals(id))
                .findFirst().orElse(EMPTY);
    }

    /** Submit typed declaration fields for server validation. */
    private void put() {
        if (!canSubmit()) return;
        var request = new ArrayList<Object>(List.of("mode", "put"));
        fields.forEach((key, field) -> {
            request.add(key);
            request.add(field.value());
        });
        model.send(data(request.toArray()));
    }

    /** Submit every visible and scrolled connected rule as one complete candidate. */
    private void checkRules() {
        if (!canSubmit()) return;
        model.send(data("mode", "rules", "rules", fields.entrySet().stream()
                .map(e -> data("id", e.getKey(), "value", e.getValue().value())).toList()));
    }

    /** Check whether the complete local form can be submitted without loss.
     * @return whether composition and previous rejection are clear
     */
    private boolean canSubmit() {
        return fields.values().stream().noneMatch(entry -> entry.composing() || entry.rejected());
    }

    /** Send a privileged operation needing no form.
     * @param mode approved command
     */
    private void operation(String mode) { model.send(data("mode", mode)); }

    /** Ask before discarding both local input and the server draft. */
    private void discard() {
        decision = new Decision("Entwurf und ungesendete Felder verwerfen?", () -> {
            load();
            operation("reload");
        });
    }

    /** Confirm exact displayed base and request server-side activation. */
    private void publish() {
        int base = model.getDraft().base();
        decision = new Decision("Geprüften Entwurf auf Basis " + base + " aktivieren?",
                () -> model.send(data("mode", "publish", "base", base)));
    }

    /** Preview only controlled inputs with synthetic visitors. */
    private void preview() {
        if (!time.rejected() && !seed.rejected()) {
            model.send(data("mode", "preview", "time", time.value(), "seed", seed.value()));
        }
    }

    /** Ask before replacing the draft with one historical revision. */
    private void restore() {
        String target = revision.value();
        if (revision.rejected() || !target.matches("[0-9]{1,10}")) return;
        decision = new Decision("Revision " + target + " als Entwurf laden?",
                () -> model.send(data("mode", "restore", "revision", target)));
    }

    /** Respond to a request to return or dismiss the entire window.
     * @param target requested destination
     */
    private void depart(WizardTerrainCanvas.Exit target) {
        if (model.activating()) return;
        if (edited() || model.getDraft() != null && model.getDraft().dirty()) {
            decision = new Decision("Inhaltsentwurf verwerfen und Studio verlassen?", () -> exit = target);
        } else exit = target;
    }

    /** Give the enclosing wizard window the close result.
     * @return whether to stay, return to its map or close the whole surface
     */
    public WizardTerrainCanvas.Exit closeRequest() {
        depart(WizardTerrainCanvas.Exit.WINDOW);
        return exit;
    }

    /** Activate the most recently painted logical target.
     * @param x pointer column
     * @param y pointer row
     * @return accepted destination, if any
     */
    public WizardTerrainCanvas.Exit click(int x, int y) {
        if (focus != null && focus.composing()) return exit;
        blur();
        controls.stream().filter(control -> control.area.contains(x, y)).findFirst()
                .ifPresent(control -> control.action.run());
        return exit;
    }

    /** Change visible fields without changing the current selection or request.
     * @param direction positive toward earlier fields
     * @param x pointer column distinguishing the catalogue from the form
     */
    public void wheel(int direction, int x) {
        if (decision != null) return;
        if (page == Page.CATALOGUE && x < split) catalogue = Math.max(0, catalogue - direction * 3);
        else scroll = Math.clamp(scroll - direction * 3, 0, last);
    }

    /** Handle native text keys before the map's key bindings.
     * @param key SDL key code
     * @param modifiers SDL modifier flags
     * @return whether the studio consumed the key
     */
    public boolean key(int key, int modifiers) {
        if (decision != null && key == SDLK_ESCAPE) {
            decision = null;
            return true;
        }
        if (focus != null && (key != SDLK_F10 && key != SDLK_ESCAPE || focus.composing())) {
            focus.key(key, modifiers);
            return true;
        }
        return key != SDLK_F10 && key != SDLK_ESCAPE;
    }

    /** Deliver editing composition and committed characters only to the active editor.
     * @param event borrowed SDL input
     */
    public void inputText(SDL_Event event) {
        if (focus == null) return;
        if (event.type() == SDL_EVENT_TEXT_INPUT) focus.text(event.text().textString());
        else focus.editing(event.edit().textString());
    }

    /** Clear native input ownership when a different window receives focus. */
    public void blur() {
        if (focus != null) focus.focus(window, false);
        focus = null;
    }

    /** Drop all confidential scalar and comparison presentation state before closing. */
    public void dispose() {
        blur();
        fields.clear();
        values.clear();
        controls.clear();
        selected = EMPTY;
        decision = null;
        time.value("");
        seed.value("");
        revision.value("");
    }

    /** Number of rows remaining above the two fixed feedback lines.
     * @param first starting row position
     * @return visible row count
     */
    private int visible(int first) { return Math.max(1, (height - 2 * line - first) / line); }

    /** Draw a strip of equal-width commands.
     * @param g output canvas
     * @param y strip top
     * @param captions visible labels
     * @param actions same-order commands, null disables a command
     */
    private void bar(Graphics2D g, int y, List<String> captions, List<Runnable> actions) {
        int step = (width - 16) / captions.size();
        for (int i = 0; i < captions.size(); i++) {
            var action = actions.get(i);
            button(g, new Rectangle(8 + i * step, y + 4, step - 3, line - 2), captions.get(i), action != null, action);
        }
    }

    /** Draw and register a command.
     * @param g output canvas
     * @param bounds logical rectangle
     * @param caption label
     * @param enabled whether the operation is possible
     * @param action pointer activation
     */
    private void button(Graphics2D g, Rectangle bounds, String caption, boolean enabled, Runnable action) {
        g.setColor(enabled ? new Color(0x36505b) : new Color(0x22343c));
        g.fillRoundRect(bounds.x, bounds.y, bounds.width, bounds.height, 5, 5);
        label(g, caption, bounds.x + 5, bounds.y + line - 7, bounds.width - 9);
        if (enabled) controls.add(new Control(bounds, action));
    }

    /** Place a shared SDL input field and establish its focus on click.
     * @param g output canvas
     * @param bounds logical rectangle
     * @param field field data and editing state
     * @param ready whether editing can begin now
     */
    private void input(Graphics2D g, Rectangle bounds, EntryField field, boolean ready) {
        g.setColor(field.rejected() ? new Color(0xf1ad9b) : INPUT);
        g.fillRoundRect(bounds.x, bounds.y, bounds.width, bounds.height, 5, 5);
        field.draw(g, bounds.x, bounds.y, bounds.width, bounds.height);
        if (ready) controls.add(new Control(bounds, () -> {
            focus = field;
            field.focus(window, true);
            field.key(SDLK_END, 0);
        }));
    }

    /** Clip a short label to its native column.
     * @param g output canvas
     * @param value label text
     * @param x left coordinate
     * @param y baseline
     * @param width available space
     */
    private static void label(Graphics2D g, String value, int x, int y, int width) {
        var clipped = (Graphics2D) g.create();
        try {
            clipped.clipRect(x, y - g.getFontMetrics().getAscent(), width, g.getFontMetrics().getHeight());
            clipped.setColor(TEXT);
            clipped.drawString(value, x, y);
        } finally {
            clipped.dispose();
        }
    }

    /** Wrap an entire server summary, preserving the row structure of synthetic observations.
     * @param g canvas for native font measurements
     * @param text complete received summary
     * @param width line width
     * @return rows to display and scroll
     */
    private static List<String> wrap(Graphics2D g, String text, int width) {
        var lines = new ArrayList<String>();
        for (String paragraph : text.split("\\R")) {
            var row = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                if (!row.isEmpty() && g.getFontMetrics().stringWidth(row + " " + word) > width) {
                    lines.add(row.toString());
                    row.setLength(0);
                }
                if (!row.isEmpty()) row.append(' ');
                row.append(word);
            }
            lines.add(row.toString());
        }
        return lines;
    }
}
