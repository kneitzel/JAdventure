package org.jadv.client;

import java.util.List;
import java.util.UUID;
import org.jadv.client.workspace.tools.Tools;

import static org.jadv.client.workspace.tools.Tools.Dock.*;
import static org.jadv.client.workspace.tools.Tools.Tool.*;

/** Cross-process recovery of synthetic character, wizard and meadow arrangements. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class LayoutCheck {
    /** Prepare or verify isolated layouts.
     * @param args write or read
     * @throws IllegalStateException for an unisolated launch or inconsistent layouts
     */
    public static void main(String[] args) {
        if (!System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalStateException("Testprofil fehlt");
        }
        var a = new UUID(0, 1);
        var b = new UUID(0, 2);
        var profiles = List.of(Tools.local("Robin"), Tools.local("Mira"), Tools.character(a, false),
                Tools.character(b, false), Tools.character(a, true));
        var selected = List.of(CHARACTER, STATS, BAGS, SKILLS, MAP);
        var positions = List.of(LEFT, RIGHT, BOTTOM, LEFT, BOTTOM);
        for (int i = 0; i < profiles.size(); i++) {
            var tools = profiles.get(i);
            var active = selected.get(i);
            var dock = positions.get(i);
            if ("write".equals(args[0])) {
                tools.reset();
                tools.dock(active, dock);
                tools.opacity(active, 50);
                tools.hide(INVENTORY);
                if (!tools.save()) throw new IllegalStateException("Speichern");
            } else if (tools.groups().stream().noneMatch(g -> g.active() == active && g.dock() == dock
                    && g.opacity() == 50) || tools.groups().stream().anyMatch(g -> g.tabs().contains(INVENTORY))) {
                throw new IllegalStateException("Anordnung verloren");
            }
        }
        System.out.println("write".equals(args[0]) ? "LAYOUT_SAVED" : "LAYOUT_RESTORED");
    }
}
