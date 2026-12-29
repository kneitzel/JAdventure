package org.jadv.client.menu;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import org.jadv.client.window.LayoutPrompt;

import static org.lwjgl.sdl.SDLKeycode.*;

/** Modal layout settings with a fixed design transform for drawing and hit testing. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PUBLIC)
public final class PromptView {
    /** Design width. */
    private static final int WIDTH = 600;
    /** Design height. */
    private static final int HEIGHT = 392;
    /** First button top. */
    private static final int TOP = 192;
    /** Distance between consecutive buttons. */
    private static final int STEP = 54;
    /** Background and selected text. */
    private static final Color INK = new Color(0x08262c);
    /** Default action and title. */
    private static final Color GOLD = new Color(0xffcd79);
    /** Only active during an explicit question or settings interaction. */
    @lombok.Getter
    private final LayoutPrompt prompt;
    /** Last press, rejected after a focus change or resize. */
    private int pressed = -1;
    /** Placement in logical window units. */
    private float left;
    /** Top in logical window units. */
    private float top;
    /** Design to logical conversion. */
    private float scale;
    /** Whether labels or focus need a repaint. */
    boolean dirty = true;

    /** @return whether labels or focus need a repaint */
    public boolean dirty() { return dirty; }

    /** Position the modal in the middle of the window, including on narrow displays.
     * @param overlay shared control texture
     * @param w logical width
     * @param h logical height
     * @param guiWidth GUI width
     * @param guiHeight GUI height
     */
    public void resize(Overlay overlay, int w, int h, int guiWidth, int guiHeight) {
        layout(w, h);
        overlay.getPanel().setLocalScale(WIDTH * scale * guiWidth / w, HEIGHT * scale * guiHeight / h, 1);
        overlay.getPanel().setLocalTranslation(left * guiWidth / w, top * guiHeight / h, 0);
    }

    /** Compute the shared modal hit boundaries. Invalidate any press made before a resize.
     * @param w logical width
     * @param h logical height
     */
    public void layout(int w, int h) {
        cancel();
        scale = Math.max(.01f, Math.min(1.35f, Math.min((w - 20f) / WIDTH, (h - 20f) / HEIGHT)));
        left = (w - WIDTH * scale) / 2;
        top = (h - HEIGHT * scale) / 2;
        dirty = true;
    }

    /** Consume all keys, including Escape, before the underlying menu.
     * @param key SDL key code
     * @param modifiers SDL modifier mask
     */
    public void key(int key, int modifiers) {
        cancel();
        if (dirty && key != SDLK_ESCAPE) return;
        boolean shift = (modifiers & SDL_KMOD_SHIFT) != 0;
        if ((modifiers & (SDL_KMOD_CTRL | SDL_KMOD_ALT | SDL_KMOD_GUI)) != 0) return;
        if (shift && key != SDLK_TAB) return;
        switch (key) {
            case SDLK_ESCAPE -> prompt.dismiss();
            case SDLK_TAB -> prompt.move(shift ? -1 : 1);
            case SDLK_DOWN -> prompt.move(1);
            case SDLK_UP -> prompt.move(-1);
            case SDLK_RETURN, SDLK_KP_ENTER, SDLK_SPACE -> prompt.choose(prompt.getSelection());
            default -> { }
        }
        dirty = true;
    }

    /** Accept only an uninterrupted left click on a single action.
     * @param x window column
     * @param y window row
     * @param down whether this is a press
     */
    public void pointer(float x, float y, boolean down) {
        if (dirty) return;
        float column = (x - left) / scale;
        float offset = (y - top) / scale - TOP;
        int target = column >= 32 && column < WIDTH - 32 && offset >= 0 && offset % STEP < 44
                ? (int) (offset / STEP) : -1;
        if (down) pressed = target;
        else {
            if (target >= 0 && pressed == target) {
                prompt.choose(target);
                dirty = true;
            }
            cancel();
        }
    }

    /** Forget an unfinished click without changing the pending decision. */
    public void cancel() {
        pressed = -1;
    }

    /** Paint the prompt, keeping the destructive action visually distinct.
     * @param g drawing context
     */
    public void draw(Graphics2D g) {
        dirty = false;
        g.setColor(INK);
        g.fillRoundRect(0, 0, WIDTH, HEIGHT, 26, 26);
        g.setColor(GOLD);
        g.drawRoundRect(1, 1, WIDTH - 2, HEIGHT - 2, 26, 26);
        g.setFont(new Font(Font.SERIF, Font.BOLD, 26));
        g.drawString(prompt.getTitle(), 32, 46);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 16));
        g.setColor(Color.WHITE);
        int y = 80;
        for (String line : prompt.getLines()) {
            while (line.length() > 2 && g.getFontMetrics().stringWidth(line) > WIDTH - 64) {
                line = "…" + line.substring(2);
            }
            g.drawString(line, 32, y);
            y += 25;
        }
        for (int i = 0; i < prompt.getCommands().size(); i++) {
            boolean active = i == prompt.getSelection();
            var command = prompt.getCommands().get(i);
            String label = command.getLabel();
            if (command == LayoutPrompt.Command.MUTE) label = (prompt.isMuted() ? "[x]   " : "[  ]   ") + label;
            y = TOP + i * STEP;
            Color accent = command == LayoutPrompt.Command.REMOVE ? new Color(0xffaa90) : GOLD;
            g.setColor(active ? accent : new Color(0x153b40));
            g.fillRoundRect(32, y, WIDTH - 64, 44, 12, 12);
            g.setColor(active ? INK : accent);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g.drawString(label, 48, y + 28);
        }
        g.setColor(new Color(0xc3d9d4));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        g.drawString("Tab   Auswahl         Enter   Bestätigen         Esc   Abbrechen", 32, 370);
    }

    /** Upload only a changed page.
     * @param overlay shared menu texture
     */
    public void display(Overlay overlay) {
        if (dirty) overlay.draw(WIDTH, HEIGHT, this::draw);
    }
}
