package org.jadv.client.workspace.tools;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.jadv.client.window.ProfileFile;

import static org.jadv.client.workspace.tools.Tools.*;

/** Small versioned preference file. No credentials, world contents or legacy readers. */
final class ToolStore {
    /** ASCII JTL1. */
    private static final int MAGIC = 0x4A544C31;
    /** Maximum admitted layout size before parsing. */
    private static final int MAX_BYTES = 4096;
    /** Destination, scoped to this view of the current identity. */
    private final Path file;

    /** Resolve a key supplied by a validated local or character factory.
     * @param key local name or view and canonical UUID
     * @throws IllegalArgumentException for an unsafe key
     */
    ToolStore(String key) {
        if (!key.matches("[A-Za-z0-9-]+")) throw new IllegalArgumentException("Ungültiges Profil");
        file = Path.of(System.getProperty("user.home"), ".jadventure", "jme", "tools-" + key + ".bin");
    }

    /** Parse only a bounded input, applying nothing on any error.
     * @return entire valid arrangement or an empty list for the default
     */
    List<Panel> read() {
        try {
            byte[] data = ProfileFile.read(file, MAX_BYTES);
            if (data.length == 0) return List.of();
            var in = new DataInputStream(new ByteArrayInputStream(data));
            if (in.readInt() != MAGIC) return List.of();
            int count = in.readUnsignedByte();
            if (count > Tool.values().length) return List.of();
            var result = new ArrayList<Panel>();
            var used = EnumSet.noneOf(Tool.class);
            var docks = EnumSet.noneOf(Dock.class);
            for (int i = 0; i < count; i++) {
                Panel panel = readPanel(in, used);
                if (panel.dock != Dock.FREE && !docks.add(panel.dock)) return List.of();
                result.add(panel);
            }
            return in.read() == -1 ? result : List.of();
        } catch (IOException | IllegalArgumentException | UnsupportedOperationException ignored) {
            return List.of();
        }
    }

    /** Read one panel and enforce tab and geometry invariants before accepting it.
     * @param in bounded input
     * @param used tabs assigned so far
     * @return valid group including hidden members
     * @throws IOException on invalid or incomplete data
     * @throws IllegalArgumentException on unknown names
     */
    private static Panel readPanel(DataInputStream in, EnumSet<Tool> used) throws IOException {
        Dock dock = Dock.valueOf(in.readUTF());
        var bounds = new Box(in.readInt(), in.readInt(), in.readInt(), in.readInt());
        int opacity = in.readUnsignedByte();
        boolean collapsed = flag(in);
        var panel = new Panel(Tool.valueOf(in.readUTF()));
        panel.tabs.clear();
        int count = in.readUnsignedByte();
        if (count < 1 || count > Tool.values().length || opacity < 30 || opacity > 100
                || bounds.width() < MIN_WIDTH || bounds.width() > LIMIT || bounds.height() < MIN_HEIGHT
                || bounds.height() > LIMIT || bounds.x() < 0 || bounds.x() > LIMIT
                || bounds.y() < 0 || bounds.y() > LIMIT) throw new IOException("Ungültige Werkzeuggruppe");
        for (int i = 0; i < count; i++) {
            Tool tab = Tool.valueOf(in.readUTF());
            if (!used.add(tab)) throw new IOException("Doppelter Reiter");
            panel.tabs.add(tab);
            if (!flag(in)) panel.hidden.add(tab);
        }
        if (!panel.tabs.contains(panel.active) || (panel.visible() && panel.hidden.contains(panel.active))) {
            throw new IOException("Ungültige Auswahl");
        }
        panel.dock = dock;
        panel.preferred = bounds;
        panel.opacity = opacity;
        panel.collapsed = collapsed;
        return panel;
    }

    /** Reject unknown flag values.
     * @param in bounded input
     * @return decoded boolean
     * @throws IOException on malformed data
     */
    private static boolean flag(DataInputStream in) throws IOException {
        int value = in.readUnsignedByte();
        if (value > 1) throw new IOException("Ungültige Markierung");
        return value == 1;
    }

    /** Write a complete sibling before atomically replacing the current layout.
     * @param panels preferred arrangement
     * @return false on failure, leaving the previous layout untouched
     */
    boolean write(List<Panel> panels) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(bytes)) {
                out.writeInt(MAGIC);
                out.writeByte(panels.size());
                for (Panel panel : panels) {
                    out.writeUTF(panel.dock.name());
                    Box box = panel.preferred;
                    out.writeInt(box.x());
                    out.writeInt(box.y());
                    out.writeInt(box.width());
                    out.writeInt(box.height());
                    out.writeByte(panel.opacity);
                    out.writeBoolean(panel.collapsed);
                    out.writeUTF(panel.active.name());
                    out.writeByte(panel.tabs.size());
                    for (Tool tab : panel.tabs) {
                        out.writeUTF(tab.name());
                        out.writeBoolean(!panel.hidden.contains(tab));
                    }
                }
            }
            ProfileFile.write(file, bytes.toByteArray());
            return true;
        } catch (IOException | UnsupportedOperationException ignored) {
            return false;
        }
    }
}
