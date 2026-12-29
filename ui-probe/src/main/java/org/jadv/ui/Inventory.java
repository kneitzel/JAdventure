package org.jadv.ui;

import com.jme3.asset.AssetManager;
import com.jme3.font.BitmapFont;
import com.jme3.font.BitmapText;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.shape.Quad;
import com.simsilica.lemur.Panel;
import de.lessvoid.nifty.layout.Box;

/** A draggable title and two slots in logical UI units, measured from the top left. */
final class Inventory {
    /** Visible inventory title shared with the focus indicator. */
    static final String TITLE_LABEL = "Inventar";
    /** Missed all inventory surfaces. */
    private static final int OUTSIDE = -2;
    /** Hit the draggable title. */
    private static final int TITLE = -1;
    /** Shared graphical parent. */
    private final Node root = new Node("inventory");
    /** Candidate layout, represented by a real panel or a layout box. */
    private final Panel panel;
    /** Nifty placement when testing that candidate. */
    private final Box box;
    /** Visual feedback on the current focus. */
    private final BitmapText[] labels = new BitmapText[2];
    /** Screen width in logical units. */
    private int width;
    /** Screen height in logical units. */
    private int height;
    /** Grab offset or null when no title is captured. */
    private Vector3f grab;
    /** Position before the title was grabbed. */
    private Vector3f origin;
    /** Current slot, numbered from zero. */
    int selection;
    /** Slot confirmed with Enter or drop. */
    int confirmed = -1;
    /** Source slot for item dragging. */
    int source = -1;

    /** Attach a tool with two numbered slots.
     * @param scene parent in logical units
     * @param assets materials
     * @param font private glyphs
     * @param lemur use Lemur's panel
     */
    Inventory(Node scene, AssetManager assets, BitmapFont font, boolean lemur) {
        scene.attachChild(root);
        if (lemur) {
            box = null;
            panel = new Panel(96, 48, ColorRGBA.Blue);
            panel.setSize(new Vector3f(96, 48, 1));
            root.attachChild(panel);
        } else {
            panel = null;
            box = new Box(0, 0, 96, 48);
            tile(assets, 0, 0, box.getWidth(), box.getHeight(), ColorRGBA.Blue);
        }
        var title = new BitmapText(font);
        title.setSize(12);
        title.setText(TITLE_LABEL);
        title.setLocalTranslation(6, -6, 4);
        root.attachChild(title);
        for (int i = 0; i < labels.length; i++) {
            tile(assets, 48 * i, 24, 48, 24, ColorRGBA.Green);
            var label = new BitmapText(font);
            label.setSize(16);
            label.setText(Integer.toString(i + 1));
            label.setLocalTranslation(18 + i * 48, -28, 4);
            labels[i] = label;
            root.attachChild(label);
        }
        choose(0);
    }

    /** Draw a solid surface with an unambiguous framebuffer colour.
     * @param assets materials
     * @param x left offset
     * @param y top offset
     * @param w width
     * @param h height
     * @param color surface colour
     */
    private void tile(AssetManager assets, int x, int y, int w, int h, ColorRGBA color) {
        var shape = new Geometry("tile", new Quad(w, h));
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", color);
        shape.setMaterial(material);
        shape.setLocalTranslation(x, -y - h, y == 0 ? 0 : 2);
        root.attachChild(shape);
    }

    /** Anchor at the right edge after a resize.
     * @param w new width
     * @param h new height
     */
    void resize(int w, int h) {
        cancel();
        width = w;
        height = h;
        position(w - 100, 24);
    }

    /** Move while retaining all of the tool.
     * @param x preferred left
     * @param y preferred top
     */
    private void position(int x, int y) {
        int left = Math.clamp(x, 0, width - 96);
        int top = Math.clamp(y, 0, height - 48);
        if (box != null) {
            box.setX(left);
            box.setY(top);
        }
        root.setLocalTranslation(left, -top, 10);
    }

    /** Select a slot and update both display colours.
     * @param slot zero-based index
     */
    private void choose(int slot) {
        selection = slot;
        for (int i = 0; i < labels.length; i++) {
            labels[i].setColor(i == slot ? ColorRGBA.Black : ColorRGBA.White);
        }
    }

    /** Move between the two displayed slots. */
    void switchSlot() {
        choose((selection + 1) % labels.length);
    }

    /** Accept the highlighted slot. */
    void confirm() {
        confirmed = selection;
    }

    /** Resolve the placement from the active adapter.
     * @return current left edge */
    int left() {
        return box == null ? (int) root.getLocalTranslation().x : box.getX();
    }

    /** Locate the pointer in the layout.
     * @param x pointer from left
     * @param y pointer from top
     * @return -2 outside, -1 title or the zero-based slot
     */
    private int hit(int x, int y) {
        x -= left();
        y -= box == null ? -(int) root.getLocalTranslation().y : box.getY();
        int w = box == null ? (int) panel.getSize().x : box.getWidth();
        int h = box == null ? (int) panel.getSize().y : box.getHeight();
        return x < 0 || y < 0 || x >= w || y >= h ? OUTSIDE : y < h / 2 ? TITLE : x / (w / labels.length);
    }

    /** Grab the title or select an item.
     * @param x logical pointer x
     * @param y logical pointer y
     * @return whether the tool owns this press
     */
    boolean press(int x, int y) {
        int target = hit(x, y);
        if (target == TITLE) {
            grab = new Vector3f(x, y, 0);
            origin = root.getLocalTranslation().clone();
        } else if (target >= 0) {
            source = target;
            choose(target);
        }
        return target != OUTSIDE;
    }

    /** Preview a possible new title position.
     * @param x logical pointer x
     * @param y logical pointer y
     */
    void move(int x, int y) {
        if (grab != null) {
            position((int) (origin.x + x - grab.x), (int) (-origin.y + y - grab.y));
        }
    }

    /** Commit a title move or a valid item drop.
     * @param x logical pointer x
     * @param y logical pointer y
     */
    void release(int x, int y) {
        int target = hit(x, y);
        if (source >= 0 && target >= 0 && source != target) {
            confirmed = target;
        }
        grab = null;
        source = -1;
    }

    /** Restore the last committed placement and forget any item capture. */
    void cancel() {
        if (grab != null) {
            position((int) origin.x, -(int) origin.y);
        }
        grab = null;
        source = -1;
    }
}
