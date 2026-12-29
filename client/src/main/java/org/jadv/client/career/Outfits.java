package org.jadv.client.career;

import com.google.protobuf.Struct;
import java.awt.Graphics2D;
import java.util.List;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.session.OutfitSelection;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Vocation;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Trainer choices in the character tool. A saved name always belongs to a learned specialisation. */
@RequiredArgsConstructor(access = AccessLevel.PUBLIC)
public final class Outfits {
    /** Class of the admitted character. */
    private final Hero hero;
    /** Send an explicit selection. */
    private final Consumer<OutfitSelection> send;
    /** Recheck contact and compare current equipment. */
    private final Runnable refresh;
    /** Show trainer controls instead of the character description. */
    @lombok.Getter(AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private boolean open;
    /** Latest authorised set names for this class. */
    private List<String> choices = List.of();
    /** Paths matching the currently equipped pieces. */
    private List<String> matching = List.of();
    /** Revision of the offered outfit. */
    private long revision = -1;
    /** Path selected by the owner. */
    private int index;
    /** Last painted body, cleared when a selection changes. */
    private Box painted;

    /** Drop an old trainer offer on any change of contact or revision.
     * @param version owner's revision
     * @param details matching private read, null during withdrawal
     * @return whether the character display changed
     */
    public boolean update(long version, Struct details) {
        var allowed = OutfitSelection.offers(details);
        var next = allowed.isEmpty() ? List.<String>of()
                : Vocation.require(hero.vocation()).paths().stream().filter(allowed::contains).sorted().toList();
        var equal = OutfitSelection.names(details, "saved");
        if (revision == version && choices.equals(next) && matching.equals(equal)) return false;
        if (!choices.equals(next)) index = 0;
        choices = next;
        matching = equal;
        revision = version;
        painted = null;
        return true;
    }

    /** Browse offers without applying one.
     * @param direction positive for the next path
     */
    public void scroll(int direction) {
        if (open && !choices.isEmpty()) {
            index = Math.floorMod(index + Integer.signum(direction), choices.size());
            painted = null;
        }
    }

    /** Handle a key only over the character tool.
     * @param key SDL key code
     * @return whether a character control took the key
     */
    public boolean key(int key) {
        if (key == SDLK_O || open && key == SDLK_ESCAPE) {
            open = !open;
            painted = null;
            return true;
        }
        if (!open) return false;
        switch (key) {
            case SDLK_LEFT, SDLK_UP -> scroll(-1);
            case SDLK_RIGHT, SDLK_DOWN -> scroll(1);
            case SDLK_R -> refresh.run();
            case SDLK_S, SDLK_RETURN, SDLK_KP_ENTER -> {
                if (painted != null && !choices.isEmpty()) {
                    painted = null;
                    send.accept(new OutfitSelection(choices.get(index), revision, key == SDLK_S));
                }
            }
            default -> { return false; }
        }
        return true;
    }

    /** Use only painted controls of the current selection.
     * @param body available character body
     * @param x design column
     * @param y design row
     */
    public void click(Box body, int x, int y) {
        if (!body.equals(painted) || !body.contains(x, y)) return;
        int row = (y - body.y()) / 24;
        if (row == 0 && x >= body.x() + body.width() - 72) key(SDLK_O);
        else if (open && row == 0) key(SDLK_R);
        else if (open && row == 1) scroll(1);
        else if (open && row == 2 && x < body.x() + body.width() - 22)
            key(x < body.x() + body.width() / 2 ? SDLK_S : SDLK_RETURN);
    }

    /** Paint the compact trainer tab or leave room for the character information.
     * @param g clipped workspace
     * @param body character tool body
     * @return true when the regular character description is replaced
     */
    public boolean draw(Graphics2D g, Box body) {
        painted = body;
        int x = body.x() + 6;
        int y = body.y() + 17;
        label(g, open ? "Figur O" : "Sätze O", body.x() + body.width() - 64, y, 13, GOLD);
        if (!open) return false;
        label(g, "Neu R", x, y, 13, GOLD);
        if (choices.isEmpty()) {
            label(g, "Beim Bauern ab Stufe 10", x, y + 24, 12, LIGHT);
            label(g, "Prüfung bestehen", x, y + 48, 12, LIGHT);
        } else {
            var name = choices.get(index);
            label(g, "↕ " + name + (matching.contains(name) ? "  = aktiv" : ""), x, y + 24, 12, CREAM);
            label(g, "Speichern S", x, y + 48, 12, GOLD);
            label(g, "Anlegen ↵", x + body.width() / 2, y + 48, 12, GOLD);
        }
        return true;
    }
}
