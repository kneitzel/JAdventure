package org.jadv.ui;

import com.jme3.app.Application;
import com.jme3.font.BitmapFont;
import com.jme3.font.BitmapText;
import com.jme3.math.Vector3f;
import com.jme3.scene.Spatial;
import com.simsilica.lemur.GuiGlobals;
import com.simsilica.lemur.PasswordField;
import com.simsilica.lemur.TextField;
import de.lessvoid.nifty.Clipboard;
import de.lessvoid.nifty.controls.textfield.TextFieldLogic;
import de.lessvoid.nifty.controls.textfield.format.FormatPassword;

import static org.lwjgl.sdl.SDLClipboard.SDL_GetClipboardText;
import static org.lwjgl.sdl.SDLClipboard.SDL_SetClipboardText;

/** The subset of single-line editing compared by both candidates. */
interface Field {
    /** Width in logical units. */
    int WIDTH = 136;
    /** Height in logical units. */
    int HEIGHT = 20;

    /** Read the formatted display.
     * @return only the value visible to the player */
    String display();

    /** Read the raw model.
     * @return committed data, never include this in diagnostics */
    String value();

    /** Access the visible field.
     * @return the scene object */
    Spatial view();

    /** Replace a selection or insert at the caret.
     * @param text committed input
     */
    void insert(String text);

    /** Select the whole field. */
    void select();

    /** Observe the selection used by the candidate adapter.
     * @return whether the field has a nonempty selection
     */
    boolean selected();

    /** Drop the selection without editing the field. */
    void clearSelection();

    /** Copy the selection to the test buffer. */
    void copy();

    /** Insert from the test buffer. */
    void paste();

    /** Delete the selection or previous character. */
    void erase();

    /** Use only local storage unless explicitly testing a disposable runner. */
    final class Buffer implements Clipboard {
        /** Current test payload. */
        private String contents = "";

        /** Only automatic tests on an explicitly enabled, disposable CI desktop use SDL. */
        private final boolean desktop;

        /** Start empty and never access a personal clipboard.
         * @param manual interactive run
         */
        Buffer(boolean manual) {
            desktop = !manual && "true".equals(System.getenv("GITHUB_ACTIONS"))
                    && "disposable".equals(System.getenv("JADV_TEST_CLIPBOARD"));
        }

        /** Store copied text. On disposable CI desktops also overwrite the system clipboard.
         * @param data text from the test field
         * @throws AssertionError on a failed SDL write
         */
        @Override
        public void put(String data) {
            if (desktop && !SDL_SetClipboardText(data)) {
                throw new AssertionError("SDL clipboard write");
            }
            contents = data;
        }

        /** Verify the SDL round trip only after writing our own nonempty test data.
         * @return the copied text or an empty string before copying
         * @throws AssertionError if the SDL clipboard no longer matches the test data
         */
        @Override
        public String get() {
            if (desktop && !contents.isEmpty()) {
                String actual = SDL_GetClipboardText();
                if (!contents.equals(actual)) {
                    throw new AssertionError("SDL clipboard round trip");
                }
                System.out.println("SDL_CLIPBOARD_OK");
                return actual;
            }
            return contents;
        }
    }

    /** Provide local glyphs and prevent any live keyboard or mouse bindings. */
    final class Styles extends GuiGlobals {
        /** Set up just the style registry.
         * @param app active renderer
         */
        Styles(Application app) {
            super(app);
        }

        /** Disable Lemur input listeners even with a visible window.
         * @param app active renderer
         * @return always true
         */
        @Override
        protected boolean isHeadless(Application app) {
            return true;
        }

        /** Ignore the requested file and construct only the test glyphs.
         * @param path ignored font name
         * @return newly generated sample font
         */
        @Override
        public BitmapFont loadFont(String path) {
            return SampleFont.create(getAssetManager());
        }
    }

    /** Lemur has no separate selection anchor in DefaultDocumentModel. */
    final class Lemur implements Field {
        /** Actual widget with either an ordinary or a filtered document. */
        private final TextField widget;
        /** Copy buffer shared by the test fields. */
        private final Buffer buffer;
        /** Adapter-owned select-all state. */
        private boolean selected;

        /** Create the widget and set its logical dimensions.
         * @param buffer shared test buffer
         * @param secret use the password widget
         */
        Lemur(Buffer buffer, boolean secret) {
            this.buffer = buffer;
            widget = secret ? new PasswordField("") : new TextField("");
            widget.setFontSize(16);
            widget.setPreferredSize(new Vector3f(WIDTH, HEIGHT, 1));
            widget.setBackground(null);
        }

        @Override
        public Spatial view() {
            return widget;
        }

        @Override
        public String display() {
            return widget instanceof PasswordField password ? password.getDisplayText() : value();
        }

        @Override
        public String value() {
            return widget.getText();
        }

        @Override
        public void insert(String text) {
            if (selected) {
                erase();
            }
            widget.getDocumentModel().insert(text);
        }

        @Override
        public void select() {
            selected = true;
        }

        @Override
        public boolean selected() {
            return selected && !value().isEmpty();
        }

        @Override
        public void clearSelection() {
            selected = false;
        }

        @Override
        public void copy() {
            if (selected) {
                buffer.put(display());
            }
        }

        @Override
        public void paste() {
            insert(buffer.get());
        }

        @Override
        public void erase() {
            if (selected) {
                widget.setText("");
                selected = false;
            } else {
                widget.getDocumentModel().backspace();
            }
        }
    }

    /** Nifty's editing logic and display filter, drawn directly by jME. */
    final class Nifty implements Field {
        /** Native selection and buffer operations. */
        private final TextFieldLogic logic;
        /** Receives only the formatted value. */
        private final BitmapText label;

        /** Bind the model to the same test glyphs as Lemur.
         * @param font private test glyphs
         * @param buffer shared test buffer
         * @param secret use the password format
         */
        Nifty(BitmapFont font, Buffer buffer, boolean secret) {
            label = new BitmapText(font);
            label.setSize(16);
            logic = new TextFieldLogic(buffer, ignored -> label.setText(display()));
            if (secret) {
                logic.setFormat(new FormatPassword());
            }
        }

        @Override
        public Spatial view() {
            return label;
        }

        @Override
        public String display() {
            return logic.getDisplayedText().toString();
        }

        @Override
        public String value() {
            return logic.getRealText().toString();
        }

        @Override
        public void insert(String text) {
            logic.insert(text);
        }

        @Override
        public void select() {
            logic.selectAll();
        }

        @Override
        public boolean selected() {
            return logic.hasSelection() && logic.getSelectionLength() > 0;
        }

        @Override
        public void clearSelection() {
            logic.resetSelection();
        }

        @Override
        public void copy() {
            logic.copy();
        }

        @Override
        public void paste() {
            logic.put();
        }

        @Override
        public void erase() {
            logic.backspace();
        }
    }
}
