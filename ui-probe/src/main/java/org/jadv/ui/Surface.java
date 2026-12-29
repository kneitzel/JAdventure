package org.jadv.ui;

import com.jme3.asset.AssetManager;
import com.jme3.font.BitmapText;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.shape.Quad;
import org.lwjgl.sdl.SDL_Event;
import com.jme3.system.lwjgl.LwjglWindow;

import static org.lwjgl.sdl.SDLKeyboard.*;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLVideo.SDL_GetWindowFlags;
import static org.lwjgl.sdl.SDLVideo.SDL_WINDOW_INPUT_FOCUS;

/** Route input from one window, using SDL text for content and keys for commands. */
final class Surface {
    /** First field in tab order. */
    static final int NAME = 0;
    /** Masked field, excluded from copy and cut. */
    static final int PASSWORD = 1;
    /** Submission field. */
    static final int CHAT = 2;
    /** Last tab stop. */
    static final int TOOL = 3;
    /** World focus requires a deliberate click outside the controls. */
    static final int WORLD = 4;
    /** Start of the field column. */
    static final int LEFT = 10;
    /** Labels shared by the controls and the window's focus indicator. */
    private static final String[] OWNER_LABELS = {"Name", "Kennwort", "Chat", Inventory.TITLE_LABEL, "Welt"};
    /** Unfocused field outline. */
    private static final ColorRGBA OUTLINE = ColorRGBA.fromRGBA255(101, 118, 138, 255);
    /** Outline of the current text field while its window owns focus. */
    private static final ColorRGBA FOCUS = ColorRGBA.fromRGBA255(84, 212, 239, 255);
    /** Backing colour under unselected field text. */
    private static final ColorRGBA FIELD = ColorRGBA.fromRGBA255(36, 51, 71, 255);
    /** Backing colour under the active candidate's select-all range. */
    private static final ColorRGBA SELECTION = ColorRGBA.fromRGBA255(34, 91, 153, 255);
    /** Bound SDL window. */
    private final LwjglWindow window;
    /** Interactive mode accepts local test typing only on request. */
    private final boolean manual;
    /** Test-only storage. */
    final Field.Buffer buffer;
    /** Name, password, chat. */
    final Field[] fields = new Field[CHAT + 1];
    /** Outline material for each field. */
    private final Material[] outlines = new Material[fields.length];
    /** Interior material for each field. */
    private final Material[] interiors = new Material[fields.length];
    /** Provisional text remains separate until the IME commits. */
    final BitmapText composition;
    /** Tool and its interaction state. */
    final Inventory inventory;
    /** Owner of the next key, three means inventory, four means world. */
    int owner;
    /** Native focus in manual mode and simulated focus during replay. */
    private boolean focused;
    /** Number of received test events. */
    int received;
    /** Number of chat submissions. */
    int submitted;
    /** Captured synthetic message. */
    String message;
    /** Number of movement starts in the world. */
    int movements;
    /** Movement currently held. */
    boolean moving;
    /** Pointer presses reaching the world. */
    int clicks;

    /** Assemble a single synthetic application.
     * @param parent scaled logical coordinate system
     * @param assets materials
     * @param lemur whether to use Lemur
     * @param window native test window
     * @param manual accept physical test input
     */
    Surface(Node parent, AssetManager assets, boolean lemur, LwjglWindow window, boolean manual) {
        this.window = window;
        this.manual = manual;
        focused = !manual || (SDL_GetWindowFlags(window.getWindowHandle()) & SDL_WINDOW_INPUT_FOCUS) != 0;
        buffer = new Field.Buffer(manual);
        var font = SampleFont.create(assets);
        for (int i = 0; i < fields.length; i++) {
            var label = new BitmapText(font);
            label.setSize(9);
            label.setText(OWNER_LABELS[i]);
            label.setLocalTranslation(LEFT, -top(i) + 10, 1);
            parent.attachChild(label);
            var outline = rectangle(assets, Field.WIDTH, Field.HEIGHT, OUTLINE);
            outline.setLocalTranslation(LEFT, -top(i) - Field.HEIGHT, 0);
            parent.attachChild(outline);
            outlines[i] = outline.getMaterial();
            var interior = rectangle(assets, Field.WIDTH - 2, Field.HEIGHT - 2, FIELD);
            interior.setLocalTranslation(LEFT + 1, -top(i) - Field.HEIGHT + 1, .5f);
            parent.attachChild(interior);
            interiors[i] = interior.getMaterial();
            fields[i] = lemur ? new Field.Lemur(buffer, i == PASSWORD) : new Field.Nifty(font, buffer, i == PASSWORD);
            fields[i].view().setLocalTranslation(LEFT + 2, -top(i) - 2, 1);
            parent.attachChild(fields[i].view());
        }
        composition = new BitmapText(font);
        composition.setSize(16);
        composition.setLocalTranslation(10, -112, 1);
        parent.attachChild(composition);
        inventory = new Inventory(parent, assets, font, lemur);
        focus(NAME);
        updateFields();
    }

    /** @return visible label of the current input owner */
    String ownerLabel() {
        return OWNER_LABELS[owner];
    }

    /** Draw a backing surface with one material so input feedback can change its colour.
     * @param assets jME materials
     * @param width logical width
     * @param height logical height
     * @param color initial backing colour
     * @return drawable rectangle
     */
    private static Geometry rectangle(AssetManager assets, int width, int height, ColorRGBA color) {
        var shape = new Geometry("field", new Quad(width, height));
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", color);
        shape.setMaterial(material);
        return shape;
    }

    /** Locate the field for rendering and hit tests.
     * @param field field index
     * @return upper edge in logical units
     */
    static int top(int field) {
        return 12 + 32 * field;
    }

    /** Release all held operations on a focus change.
     * @param next keyboard owner
     * @throws AssertionError if SDL rejects the change of text input state
     */
    private void focus(int next) {
        inventory.cancel();
        moving = false;
        composition.setText("");
        if (owner < fields.length && (owner != next || !focused)) {
            fields[owner].clearSelection();
        }
        owner = next;
        long handle = window.getWindowHandle();
        boolean needText = focused && owner < fields.length;
        if (SDL_TextInputActive(handle) != needText) {
            if (!(needText ? SDL_StartTextInput(handle) : SDL_StopTextInput(handle))) {
                throw new AssertionError("SDL text state");
            }
        }
    }

    /** Paint focus and the candidate's select-all state independently from glyph rendering. */
    private void updateFields() {
        for (int i = 0; i < fields.length; i++) {
            boolean active = focused && owner == i;
            outlines[i].setColor("Color", active ? FOCUS : OUTLINE);
            interiors[i].setColor("Color", active && fields[i].selected() ? SELECTION : FIELD);
        }
    }

    /** Handle one event from jME's SDL listener. Ignore physical input during replay.
     * @param event raw SDL union valid during this call only
     */
    void accept(SDL_Event event) {
        if ((!manual && event.common().timestamp() != Events.TEST) || event.window().windowID() != window.getWindowId()) {
            return;
        }
        received++;
        int type = event.type();
        if (type == SDL_EVENT_WINDOW_FOCUS_LOST || type == SDL_EVENT_WINDOW_FOCUS_GAINED) {
            focused = type == SDL_EVENT_WINDOW_FOCUS_GAINED;
            focus(owner);
        } else if (focused) {
            switch (type) {
                case SDL_EVENT_TEXT_INPUT -> {
                    if (owner < fields.length) {
                        composition.setText("");
                        fields[owner].insert(event.text().textString());
                    }
                }
                case SDL_EVENT_TEXT_EDITING -> {
                    if (owner < fields.length) {
                        String text = event.edit().textString();
                        composition.setText(owner == PASSWORD ? "*".repeat(text.length()) : text);
                    }
                }
                case SDL_EVENT_KEY_DOWN -> key(event.key().key(), event.key().mod(), event.key().repeat());
                case SDL_EVENT_KEY_UP -> {
                    if (event.key().key() == SDLK_W) {
                        moving = false;
                    }
                }
                case SDL_EVENT_MOUSE_MOTION -> inventory.move((int) event.motion().x() / 2, (int) event.motion().y() / 2);
                case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP ->
                        pointer(type, (int) event.button().x() / 2, (int) event.button().y() / 2);
                default -> { }
            }
        }
        updateFields();
    }

    /** Apply keyboard commands before considering world movement.
     * @param code SDL key
     * @param mods SDL modifiers
     * @param repeat ongoing auto-repeat
     * @throws AssertionError if SDL rejects composition cancellation or a focus change
     */
    private void key(int code, int mods, boolean repeat) {
        if (repeat || (!composition.getText().isEmpty() && code != SDLK_ESCAPE)) {
            return;
        }
        if (code == SDLK_ESCAPE) {
            if (!composition.getText().isEmpty() && !SDL_ClearComposition(window.getWindowHandle())) {
                throw new AssertionError("SDL composition cancellation");
            }
            focus(owner);
        } else if (code == SDLK_TAB) {
            focus(Math.floorMod(owner + ((mods & SDL_KMOD_SHIFT) == 0 ? 1 : -1), TOOL + 1));
        } else if (owner < fields.length) {
            Field field = fields[owner];
            if ((mods & (SDL_KMOD_CTRL | SDL_KMOD_GUI)) != 0 && (mods & SDL_KMOD_ALT) == 0) {
                switch (code) {
                    case SDLK_A -> field.select();
                    case SDLK_C, SDLK_X -> {
                        if (owner != PASSWORD && (code == SDLK_C || field.selected())) {
                            field.copy();
                            if (code == SDLK_X) {
                                field.erase();
                            }
                        }
                    }
                    case SDLK_V -> field.paste();
                    default -> { }
                }
            } else if (code == SDLK_BACKSPACE) {
                field.erase();
            } else if (code == SDLK_RETURN && owner == CHAT && composition.getText().isEmpty() && !field.value().isEmpty()) {
                message = field.value();
                submitted++;
                field.select();
                field.erase();
            }
        } else if (owner == TOOL) {
            if (code == SDLK_RIGHT || code == SDLK_LEFT) {
                inventory.switchSlot();
            } else if (code == SDLK_RETURN) {
                inventory.confirm();
            }
        } else if (code == SDLK_W) {
            movements++;
            moving = true;
        }
    }

    /** Give the tool priority over the world.
     * @param type button event
     * @param x logical horizontal offset
     * @param y logical vertical offset
     */
    private void pointer(int type, int x, int y) {
        if (!composition.getText().isEmpty()) {
            return;
        }
        if (type == SDL_EVENT_MOUSE_BUTTON_UP) {
            inventory.release(x, y);
            return;
        }
        focus(TOOL);
        if (inventory.press(x, y)) {
            return;
        }
        for (int i = 0; i < fields.length; i++) {
            int top = top(i);
            if (x >= LEFT && x < LEFT + Field.WIDTH && y >= top && y < top + Field.HEIGHT) {
                focus(i);
                return;
            }
        }
        focus(WORLD);
        clicks++;
    }
}
