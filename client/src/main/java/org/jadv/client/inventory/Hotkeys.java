package org.jadv.client.inventory;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jadv.client.inventory.ShortcutProfile.Binding;
import org.jadv.client.session.Commands;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.ItemOrder;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Local character preferences. An F key only resolves against the latest private release. */
public final class Hotkeys {
    /** Three lines fit the smallest expanded tool. */
    private static final int LINE = 26;
    /** Submit a fresh equipment intent through the visit's ordinary checks. */
    private final Consumer<Command> send;
    /** Display local outcomes separately from server acknowledgements. */
    private final Consumer<String> message;
    /** Short labels shared with the other personal tools. */
    private final Function<String, String> number;
    /** Persistent references and attack preference for this visit's selected character. */
    private final ShortcutProfile profile;
    /** Avoid repeated projection on camera-only frames. */
    private Play release;
    /** Private equipment candidates, sorted by permanent identity. */
    private List<Choice> choices = List.of();
    /** Currently inspected key, starting at F1. */
    private int slot = 1;
    /** Candidate for the next deliberate assignment. */
    private int cursor;
    /** Only controls painted for the current selection are clickable. */
    private final Map<Box, Integer> controls = new HashMap<>();
    /** Last painted body, invalidated on resize by the click test. */
    private Box painted;

    /** An equippable item in the personal view.
     * @param id canonical private identity
     * @param type released catalogue key
     * @param worn true when activating means unequip
     */
    private record Choice(String id, String type, boolean worn) {}

    /** Use independent local labels for a standalone tool.
     * @param directory local .jadventure directory
     * @param hero selected character
     * @param send ordinary equipment route
     * @param message local feedback
     */
    Hotkeys(Path directory, UUID hero, Consumer<Command> send, Consumer<String> message) {
        this(directory, hero, send, message, new GroundItems()::number);
    }

    /** Connect a character’s preferences to the current equipment controls.
     * @param directory local .jadventure directory
     * @param hero selected character
     * @param send ordinary equipment route
     * @param message local feedback
     * @param number current visit's short item labels
     */
    Hotkeys(Path directory, UUID hero, Consumer<Command> send, Consumer<String> message, Function<String, String> number) {
        this.send = send;
        this.message = message;
        this.number = number;
        profile = new ShortcutProfile(directory, hero, message);
    }

    /** Read the effective safety choice.
     * @return whether friendly NPCs are currently protected for this character */
    public boolean protectedNpcs() { return profile.protectedNpcs(); }

    /** Apply this character's protection choice.
     * @param enabled whether friendly NPCs are protected
     * @return whether the requested state was stored
     */
    public boolean protection(boolean enabled) { return profile.protection(enabled); }

    /** Forget old hit targets on a change and retain only the same selected instance.
     * @param play current reconstructed personal release, null on withdrawal
     * @return whether the choices or their clickable revision changed
     */
    boolean update(Play play) {
        if (play == release) return false;
        var frame = play == null ? null : play.frame();
        var self = frame == null ? null : frame.actors().stream().filter(a -> a.observation() == 0).findFirst().orElse(null);
        if (self == null || play.inventoryRevision() == null) {
            release = null;
            choices = List.of();
            controls.clear();
            cursor = 0;
            return true;
        }
        boolean changed = release == null || !Objects.equals(release.inventoryRevision(), play.inventoryRevision());
        if (changed) controls.clear();
        release = play;
        var next = Stream.concat(frame.inventory().stream(), self.equipped().stream())
                .filter(ItemOrder::canonical)
                .filter(id -> !frame.ground().containsKey(id) && frame.inventory().contains(id) != self.equipped().contains(id))
                .filter(id -> {
                    var type = Game.ACCOUNT_TYPES.get(frame.types().get(id));
                    return type != null && !type.slots().isEmpty();
                })
                .sorted().map(id -> new Choice(id, frame.types().get(id), self.equipped().contains(id))).toList();
        if (!choices.equals(next)) {
            controls.clear();
            String previous = choices.isEmpty() ? "" : choices.get(cursor).id();
            choices = next;
            cursor = 0;
            for (int i = 0; i < next.size(); i++) if (next.get(i).id().equals(previous)) cursor = i;
            return true;
        }
        return changed;
    }

    /** Match a single identity or the first stable eligible piece for an explicit type binding.
     * @param reference local binding
     * @return current owned piece or null if no longer available
     */
    private Choice resolve(Binding reference) {
        for (var item : choices) {
            if (reference.target().equals(reference.byType() ? item.type() : item.id())) return item;
        }
        return null;
    }

    /** Activate one bound F key without granting any new authority.
     * @param key SDL key code after focus, modifier and repeat checks
     * @return whether a personal binding consumed this key
     */
    public boolean key(int key) {
        if (key < SDLK_F1 || key > SDLK_F12 || release == null) return false;
        String code = "F" + (key - SDLK_F1 + 1);
        var ref = profile.binding(code);
        if (ref == null) return false;
        var item = resolve(ref);
        if (item == null) {
            message.accept(code + (ref.byType() ? " · Kein passendes Stück dabei." : " · Gebundenes Stück nicht mehr dabei."));
        } else {
            send.accept(Commands.action(item.worn() ? "unequip" : "equip", item.id()));
        }
        return true;
    }

    /** Announce an assignment only after it has been stored.
     * @param reference individual piece, type or null to unbind
     */
    private void bind(Binding reference) {
        String code = "F" + slot;
        if (profile.bind(code, reference)) {
            message.accept(code + (reference == null ? " · Belegung gelöst." : " · " + description(code)));
        }
    }

    /** Handle controls only in the active shortcut tool.
     * @param tool tool under the pointer
     * @param key SDL key code
     * @return whether the tool handled this key
     */
    boolean key(Tool tool, int key) {
        if (tool != Tool.SHORTCUTS || release == null) return false;
        switch (key) {
            case SDLK_LEFT, SDLK_RIGHT -> slot = 1 + Math.floorMod(slot - 1 + (key == SDLK_LEFT ? -1 : 1), 12);
            case SDLK_UP, SDLK_DOWN -> scroll(key == SDLK_UP ? -1 : 1);
            case SDLK_RETURN, SDLK_KP_ENTER -> {
                if (!key(SDLK_F1 + slot - 1)) message.accept("F" + slot + " ist frei.");
            }
            case SDLK_DELETE -> {
                if (profile.binding("F" + slot) != null) bind(null);
            }
            case SDLK_B, SDLK_T -> {
                if (!choices.isEmpty()) {
                    var item = choices.get(cursor);
                    bind(key == SDLK_T ? new Binding(item.type(), true) : new Binding(item.id(), false));
                }
            }
            default -> { return false; }
        }
        controls.clear();
        return true;
    }

    /** Step through available equipment.
     * @param direction positive down, negative up
     */
    void scroll(int direction) {
        if (!choices.isEmpty()) cursor = Math.floorMod(cursor + Integer.signum(direction), choices.size());
        controls.clear();
    }

    /** Consume at most one enabled control from the current paint.
     * @param body shortcut tool body
     * @param x design column
     * @param y design row below the menu
     * @param right whether this was a secondary click
     */
    void click(Box body, int x, int y, boolean right) {
        if (right || !body.equals(painted) || !body.contains(x, y)) return;
        for (var entry : controls.entrySet()) {
            if (entry.getKey().contains(x, y)) {
                key(Tool.SHORTCUTS, entry.getValue());
                return;
            }
        }
    }

    /** Format a piece using the same stable label as inventory and equipment.
     * @param item released choice
     * @return private label
     */
    private String caption(Choice item) {
        return number.apply(item.id()) + " " + Game.ACCOUNT_TYPES.get(item.type()).name();
    }

    /** Distinguish exact links from type references, including after a loss.
     * @param code function key name
     * @return current state without disclosing stale item details
     */
    private String description(String code) {
        var ref = profile.binding(code);
        if (ref == null) return "frei";
        var item = resolve(ref);
        String kind = ref.byType() ? "Typ" : "Stück";
        return kind + (item == null ? " fehlt" : " " + caption(item));
    }

    /** Draw a key, a candidate and the three assignment actions even at minimum size.
     * @param g clipped workspace graphics
     * @param body shortcut tool bounds
     */
    void draw(Graphics2D g, Box body) {
        painted = body;
        controls.clear();
        if (release == null || !profile.available() || body.width() < Tools.MIN_WIDTH - 4 || body.height() < 3 * LINE) {
            String hint = release == null ? "Keine Freigabe" : !profile.available() ? "Profildatei prüfen" : "Werkzeug vergrößern";
            label(g, hint, body.x() + 6, body.y() + 17, 12, LIGHT);
            return;
        }
        String code = "F" + slot;
        int width = body.width();
        cell(g, 0, 0, LINE, "←", SDLK_LEFT);
        cell(g, LINE, 0, width - 2 * LINE, code + " · " + description(code), SDLK_RETURN);
        cell(g, width - LINE, 0, LINE, "→", SDLK_RIGHT);
        var item = choices.isEmpty() ? null : choices.get(cursor);
        cell(g, 0, 1, LINE, "↑", SDLK_UP);
        String piece = item == null ? "Keine Ausrüstung" : caption(item) + (item.worn() ? " · an" : " · Tasche");
        cell(g, LINE, 1, width - 2 * LINE, piece, 0);
        cell(g, width - LINE, 1, LINE, "↓", SDLK_DOWN);
        int part = (width - 40) / 3;
        cell(g, 20, 2, part, "Stück", item == null ? 0 : SDLK_B);
        cell(g, 20 + part, 2, part, "Typ", item == null ? 0 : SDLK_T);
        cell(g, 20 + 2 * part, 2, part, "Lösen", profile.binding(code) != null ? SDLK_DELETE : 0);
        if (body.height() >= 4 * LINE) cell(g, 0, 3, width, "B Stück · T Typ · Entf lösen", 0);
        if (body.height() >= 5 * LINE) cell(g, 0, 4, width, "Eingabe · Ausführen", 0);
    }

    /** Draw and register one control, truncating only the tail on narrow tools.
     * @param g workspace graphics
     * @param left relative horizontal offset
     * @param row zero-based line
     * @param width available design width
     * @param text visible caption
     * @param key SDL action or zero for plain text
     */
    private void cell(Graphics2D g, int left, int row, int width, String text, int key) {
        var box = new Box(painted.x() + left, painted.y() + row * LINE, width, LINE);
        if (key != 0) {
            controls.put(box, key);
            g.setColor(DARK);
            g.fillRoundRect(box.x() + 1, box.y() + 1, width - 2, LINE - 2, 7, 7);
        }
        var metrics = g.getFontMetrics(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        text = fit(metrics, text, width - 4);
        label(g, text, box.x() + (width - metrics.stringWidth(text)) / 2, box.y() + 17, 12, key == 0 ? LIGHT : GOLD);
    }

    /** Fit the title without splitting a supplementary Unicode character.
     * @param metrics workspace caption metrics
     * @param text complete title
     * @param width available design width
     * @return original or shortened title
     */
    public static String fit(FontMetrics metrics, String text, int width) {
        int end = text.length();
        while (metrics.stringWidth(text) > width) {
            if (end == 0) return "";
            end = text.offsetByCodePoints(end, -1);
            text = text.substring(0, end) + "…";
        }
        return text;
    }
}
