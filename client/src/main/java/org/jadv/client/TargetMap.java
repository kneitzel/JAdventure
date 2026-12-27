package org.jadv.client;

import org.jadv.client.Tools.Box;
import org.jadv.protocol.Actor;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.FontRenderContext;
import java.util.ArrayList;
import java.util.List;

import static org.jadv.client.DeskView.*;

/**
 * Presentation and hit geometry from one release. Pose time never invalidates an unchanged label.
 * @param world absolute viewport
 * @param rows full surroundings, including forwarded sightings
 * @param groups visible markers grouped only for captioning and hit testing
 */
record TargetMap(Box world, List<Row> rows, List<Group> groups) {
    /** Height of the name above the local model in metres. */
    private static final double SELF_HEIGHT = 1.9;
    /** Height of the current personal scene token in metres. */
    private static final double TOKEN_HEIGHT = 1.06;
    /** Group nearby figures without moving their individual markers. */
    private static final double OVERLAP = .72;
    /** Logical font matching DeskView at the nameplate size. */
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);
    /** Measure in design units at all pixel densities. */
    private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);
    /** Translucent backing for ordinary nameplates. */
    private static final Color PLATE = new Color(8, 38, 44, 205);

    /**
     * A displayed row independently of its current pose.
     * @param key observation key, or own name
     * @param reference selection authority, zero for self and informational rows
     * @param self whether this is the current player
     * @param name public caption with local prefix for namesakes
     * @param attitude released relationship to the player
     */
    record Row(String key, long reference, boolean self, String name, int attitude) {
        /** Determine which rows can participate in selection.
         * @return true for self or a personal interaction reference */
        boolean selectable() { return self || reference > 0; }

        /** Include the relationship in choices and identify information-only entries.
         * @return current list caption */
        String text() {
            if (self) return "Ich · " + name;
            if (!selectable()) return "Nur Sicht · " + name;
            return name + Targets.relationship(attitude);
        }
    }

    /**
     * Keep the original grouping with each choice. A split can invalidate an open choice
     * even if the pointer still covers both individual markers.
     * @param row selectable appearance
     * @param leader observation key of the representative
     */
    record Hit(Row row, String leader) {}

    /**
     * A shared nameplate and all individual hit bounds belonging to it.
     * @param caption visible name with number of additional members
     * @param plate nameplate bounds
     * @param bodies projected bounds of every member
     * @param members all rows belonging to the caption
     */
    record Group(String caption, Box plate, List<Box> bodies, List<Row> members) {
        /** Check both the shared label and individual markers.
         * @param x design column
         * @param y design row
         * @return whether the group is under the pointer */
        boolean contains(int x, int y) {
            if (plate.contains(x, y)) return true;
            for (Box body : bodies) if (body.contains(x, y)) return true;
            return false;
        }
    }

    /** Collect the markers whose centres are close to one representative. */
    @lombok.RequiredArgsConstructor
    private static final class Cluster {
        /** Original centre for the grouping test. */
        final Actor leader;
        /** Individual marker bounds, including the representative. */
        final List<Box> bodies = new ArrayList<>();
        /** Corresponding rows, including informational members. */
        final List<Row> members = new ArrayList<>();

        /** A released attack warning must also survive grouping with the controlled actor. */
        boolean bite;
        /** Harmless demonstration fire remains distinct from the bite. */
        boolean fire;

        /** Place the common label above the highest member.
         * @return completed presentation group */
        Group finish() {
            var first = members.getFirst();
            String caption = first.name() + (members.size() > 1 ? "  +" + (members.size() - 1) : "");
            if (bite) caption += " · Biss";
            else if (fire) caption += " · Feuer (harmlos)";
            int width = (int) Math.ceil(FONT.getStringBounds(caption, METRICS).getWidth()) + 16;
            Box b = bodies.getFirst();
            int top = b.y();
            for (Box body : bodies) top = Math.min(top, body.y());
            Box plate = new Box(b.x() + (b.width() - width) / 2, top - 23, width, 20);
            return new Group(caption, plate, bodies, members);
        }
    }

    /** Project only figures near the viewport. Keep every appearance in the surroundings.
     * @param actors authorised display poses in server order
     * @param targets updated personal selections
     * @param rig displayed view
     * @return coherent labels and hit areas */
    static TargetMap project(List<Actor> actors, Targets targets, CameraRig rig) {
        Box world = rig.box();
        var rows = new ArrayList<Row>(actors.size());
        var clusters = new ArrayList<Cluster>();
        for (Actor actor : actors) {
            rows.add(new Row(actor.key(), actor.reference(), actor.observation() == 0,
                    targets.label(actor), actor.attitude()));
        }
        // Self leads a nearby cluster even if it is not the first server row.
        for (boolean self : new boolean[]{true, false}) {
            for (int i = 0; i < actors.size(); i++) {
                Row row = rows.get(i);
                if (row.self() != self) continue;
                Actor actor = actors.get(i);
                boolean dragon = Dragon.visible(actor);
                double lift = dragon ? Dragon.elevation(actor) : 0;
                double radius = dragon ? .76 : Human.visible(actor) ? .36 : .25;
                double height = dragon ? 1.6 : Human.visible(actor) ? SELF_HEIGHT : TOKEN_HEIGHT;
                var foot = rig.screen(actor.x(), actor.y(), lift);
                var top = rig.screen(actor.x() + radius, actor.y(), lift + height);
                int r = Math.max(9, (int) Math.ceil(top.x() - foot.x()));
                int x = (int) Math.round(foot.x());
                int y = (int) Math.round(foot.y());
                int head = (int) Math.round(top.y());
                if (x + r < world.x() || x - r >= world.x() + world.width()
                        || y + r < world.y() || head >= world.y() + world.height()) continue;
                Cluster group = cluster(clusters, actor);
                group.bodies.add(new Box(x - r, head, r * 2 + 1, y - head + r / 2 + 1));
                group.members.add(row);
                group.bite |= dragon && Dragon.biting(actor);
                group.fire |= dragon && actor.action().equals("fire");
            }
        }
        return new TargetMap(world, rows, clusters.stream().map(Cluster::finish).toList());
    }

    /** Apply the presentation threshold to the representative, never to a chain of neighbours.
     * @param clusters groups already on screen
     * @param actor next displayed member
     * @return receiving group */
    private static Cluster cluster(List<Cluster> clusters, Actor actor) {
        for (var group : clusters) {
            double dx = actor.x() - group.leader.x();
            double dy = actor.y() - group.leader.y();
            if (dx * dx + dy * dy < OVERLAP * OVERLAP) return group;
        }
        var group = new Cluster(actor);
        clusters.add(group);
        return group;
    }

    /** Find every selectable actor beneath a pointer, including accidentally overlapping captions.
     * @param x absolute design column
     * @param y absolute design row
     * @return candidates in presentation order */
    List<Hit> choices(int x, int y) {
        if (!world.contains(x, y)) return List.of();
        var choices = new ArrayList<Hit>();
        for (Group group : groups) if (group.contains(x, y)) {
            String leader = group.members().getFirst().key();
            for (Row row : group.members()) if (row.selectable()) choices.add(new Hit(row, leader));
        }
        return choices;
    }

    /** Draw labels in the clipped world, keeping self and selected groups distinct.
     * @param g absolute design graphics
     * @param selected current observation key */
    void draw(Graphics2D g, String selected) {
        for (Group group : groups.reversed()) {
            Box b = group.plate();
            boolean active = group.members().stream().anyMatch(row -> row.key().equals(selected));
            boolean self = group.members().getFirst().self();
            g.setColor(active ? GOLD : PLATE);
            g.fillRoundRect(b.x(), b.y(), b.width(), b.height(), 9, 9);
            label(g, group.caption(), b.x() + 8, b.y() + 14, 12, active ? DARK : self ? GOLD : CREAM);
        }
    }
}
