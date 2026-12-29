package org.jadv.client.workspace.tools;

import java.awt.Graphics2D;
import org.jadv.client.workspace.tools.Tools.Box;

/** Shared dispatch contract for text-capable forms in an account visit. */
public interface ToolForm {
    /** Return the editor for SDL focus coordination.
     * @return selected text field or null
     */
    EntryField field();

    /** Release keyboard navigation, retaining the committed draft. */
    void blur();

    /** Place the caret after the owner has activated SDL text input.
     * @param body current tool body
     * @param x absolute pointer column
     */
    void press(Box body, int x);

    /** Extend the current selection, including beyond a clipped field edge.
     * @param body current tool body
     * @param x absolute pointer column
     */
    void drag(Box body, int x);

    /** Activate only controls painted for this release and geometry.
     * @param body current tool body
     * @param x absolute pointer column
     * @param y absolute pointer row
     */
    void click(Box body, int x, int y);

    /** Read every wrapped detail, even on a two-line viewport.
     * @param direction positive down, negative up
     */
    void scroll(int direction);

    /** Navigate controls, keeping text composition and clipboard operations inside the editor.
     * @param key SDL key code
     * @param modifiers SDL modifier bits
     * @param repeat whether this is an automatic repeat
     * @return whether the tool consumed the event
     */
    boolean key(int key, int modifiers, boolean repeat);

    /** Paint public lines and accessible controls in the current workspace coordinates.
     * @param g workspace context
     * @param body available area below the title
     */
    void draw(Graphics2D g, Box body);
}
