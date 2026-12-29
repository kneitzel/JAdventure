package org.jadv.client.render.asset;

import com.jme3.asset.AssetManager;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.awt.Color;
import java.awt.Font;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jadv.client.menu.Overlay;

/** Non-persistent model status for a window started with an explicit artwork folder. */
public final class ModelNotice {
    /** Logical panel width. */
    private static final int WIDTH = 580;
    /** One small GUI texture, never part of a shared view. */
    private final Overlay overlay;
    /** Current logical panel height, according to the number of messages. */
    private int height;
    /** Horizontal extent within the window. */
    private float left;
    /** Uniform conversion from panel to window units. */
    private float scale;
    /** Hide the transient panel after the reading interval. */
    private long opened;
    /** Whether the user has not dismissed the latest report. */
    private boolean visible;

    /** Attach the report above the existing UI.
     * @param assets local material loader
     * @param gui window GUI layer
     */
    public ModelNotice(AssetManager assets, Node gui) {
        overlay = new Overlay(assets);
        gui.attachChild(overlay.getPanel());
        hide();
    }

    /** Display each selected model with its own result.
     * @param rows verified model IDs and local diagnostics
     */
    public void display(List<String> rows) {
        height = 80 + rows.size() * 24;
        overlay.draw(WIDTH, height, g -> {
            g.setColor(new Color(9, 35, 40, 249));
            g.fillRoundRect(2, 2, WIDTH - 4, height - 4, 20, 20);
            g.setColor(new Color(0xffcd79));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 17));
            g.drawString("Lokale Modelle", 19, 28);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
            g.setColor(new Color(0xfff6df));
            int y = 52;
            for (String line : rows) {
                g.drawString(line, 19, y);
                y += 24;
            }
            g.setColor(new Color(0x9fe5dc));
            g.drawString("F6   Hinweis schließen        F7   Paket        F8   Ordner neu laden", 19, height - 16);
        });
        opened = System.nanoTime();
        visible = true;
    }

    /** Dismiss or recall the latest message.
     * @param rows latest catalogue diagnostics
     */
    public void toggle(List<String> rows) {
        if (visible) hide();
        else display(rows);
    }

    /** Suppress the panel without disturbing any game or account controls. */
    private void hide() {
        overlay.getPanel().setCullHint(Spatial.CullHint.Always);
        visible = false;
    }

    /** Protect controls behind the notice. Clicking the notice dismisses it.
     * @param x pointer column
     * @param y pointer row from the top
     * @return true for a consumed press
     */
    public boolean dismiss(float x, float y) {
        if (!visible || overlay.getPanel().getCullHint() == Spatial.CullHint.Always
                || x < left || x >= left + WIDTH * scale || y < 0 || y >= height * scale) return false;
        hide();
        return true;
    }

    /** Adapt the temporary panel to display scaling and hide it during the layout dialog.
     * @param width logical window width
     * @param height logical window height
     * @param pixelsX framebuffer width
     * @param pixelsY framebuffer height
     * @param modal layout question owns the window
     */
    public void place(int width, int height, int pixelsX, int pixelsY, boolean modal) {
        if (!visible) return;
        if (modal) {
            opened = System.nanoTime();
            overlay.getPanel().setCullHint(Spatial.CullHint.Always);
            return;
        }
        if (System.nanoTime() - opened >= TimeUnit.SECONDS.toNanos(10)) {
            hide();
            return;
        }
        scale = Math.min(Math.clamp(height / 750f, 0.9f, 1.6f),
                Math.min((float) width / WIDTH, (float) height / this.height));
        left = (width - WIDTH * scale) / 2;
        float w = WIDTH * scale * pixelsX / width;
        float h = this.height * scale * pixelsY / height;
        overlay.getPanel().setLocalScale(w, h, 1);
        overlay.getPanel().setLocalTranslation((pixelsX - w) / 2, pixelsY - h, 1);
        overlay.getPanel().setCullHint(Spatial.CullHint.Inherit);
    }
}
