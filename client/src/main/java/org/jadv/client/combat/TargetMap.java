package org.jadv.client.combat;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.FontRenderContext;
import java.util.ArrayList;
import java.util.List;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.model.AnimalRig;
import org.jadv.client.render.model.Dragon;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.message.Actor;

import static org.jadv.client.workspace.tools.ToolPaint.*;

/**
 * Presentation and hit geometry from one release. Pose time never invalidates an unchanged label.
 * @param world absolute viewport
 * @param rows full surroundings, including forwarded sightings
 * @param groups visible markers grouped only for captioning and hit testing
 */
public record TargetMap(Box world, List<Row> rows, List<Group> groups) {
    /** Height of the name above the local model in metres. */
    private static final double SELF_HEIGHT = 1.9;
    /** Height of the current personal scene token in metres. */
    private static final double TOKEN_HEIGHT = 1.06;
    /** Group nearby figures without moving their individual markers. */
    private static final double OVERLAP = .72;
    /** Logical font matching the desktop at the nameplate size. */
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);
    /** Measure in design units at all pixel densities. */
    private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);
    /** Translucent backing for ordinary nameplates. */
    private static final Color PLATE = new Color(8, 38, 44, 205);
    /** Logical line height in a single or stacked nameplate. */
    private static final int PLATE_LINE=20;
    /** Width reserved next to the name of an individually returning figure. */
    private static final int RETURN_BADGE=14;
    /** Relative difficulty colors, from far below to far above the player's level. */
    private static final Color GRAY=new Color(0xa9bbc0), GREEN=new Color(0x82e0a1), YELLOW=new Color(0xffda73),
            ORANGE=new Color(0xffa66d), RED=new Color(0xff8383);

    /**
     * A displayed row independently of its current pose.
     * @param key observation key, or own name
     * @param reference selection authority, zero for self and informational rows
     * @param self whether this is the current player
     * @param name public caption with local prefix for namesakes
     * @param attitude released relationship to the player
     * @param harmful whether a hostile action is authorised
     * @param level approved level or zero when absent
     * @param levelInk color relative to this player, optional when their level is unavailable
     * @param returning whether the personal status permits the protected return badge
     * @param corpse whether the released defeated body permits a personal loot read
     * @param service personally released settlement role
     * @param quest personal conversation marker
     */
    public record Row(String key,long reference,boolean self,String name,int attitude,boolean harmful,int level,Color levelInk,
               boolean returning,boolean corpse,Actor.ServiceRole service,Actor.QuestHint quest) {
        /** Determine which rows can participate in selection.
         * @return true for self or a personal interaction reference */
        boolean selectable() { return self || reference > 0 || corpse; }

        /** Include the relationship in choices and identify information-only entries.
         * @return current list caption */
        String text() {
            if (self) return "Ich · " + name;
            if (corpse) return "Besiegt · "+name;
            if (!selectable()) return "Nur Sicht · "+name;
            return name+(returning?" · Heimkehr":"")+Targets.relationship(attitude);
        }

        /** @return compact level label for a personal identity grant */
        String levelText() { return level==0?"":"St. "+level; }
    }

    /** @param row resolved observation @param caption display name with optional cluster cue */
    record NameLine(Row row,String caption) {
        /** @return width of both adjacent labels in design units */
        int width() {
            return textWidth(caption)+(row.level()==0?0:8+textWidth(row.levelText()))
                    +(row.returning() || row.quest()!=null?RETURN_BADGE:0);
        }
    }

    /**
     * Keep the original grouping with each choice. A split can invalidate an open choice
     * even if the pointer still covers both individual markers.
     * @param row selectable appearance
     * @param leader observation key of the representative
     */
    public record Hit(Row row, String leader) {}

    /**
     * A shared nameplate and all individual hit bounds belonging to it.
     * @param plate nameplate bounds
     * @param bodies projected bounds of every member
     * @param members all rows belonging to the caption
     * @param lines separate observations in an inspected group, or the ordinary aggregate
     */
    public record Group(Box plate,List<Box> bodies,List<Row> members,List<NameLine> lines) {
        /** @return first visible line, including the shared encounter warning if present */
        public String caption() { return lines.getFirst().caption(); }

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

        /** Place distinct identified inhabitants and an optional ordinary aggregate above the group.
         * @return completed presentation group
         */
        Group finish() {
            var names=new ArrayList<NameLine>();
            if (members.stream().anyMatch(row->row.level()>0 || row.returning() || row.quest()!=null)) {
                for (var row:members) names.add(new NameLine(row,row.name()));
            } else {
                var leader=members.getFirst();
                String count=members.size()>1?"  +"+(members.size()-1):"";
                names.add(new NameLine(leader,leader.name()+count));
            }
            if (bite || fire) {
                var first=names.getFirst();
                names.set(0,new NameLine(first.row(),first.caption()+(bite?" · Biss":" · Feuer (harmlos)")));
            }
            int width=names.stream().mapToInt(NameLine::width).max().orElseThrow()+16;
            Box b=bodies.getFirst();
            int top=bodies.stream().mapToInt(Box::y).min().orElseThrow();
            int height=names.size()*PLATE_LINE;
            Box plate=new Box(b.x()+(b.width()-width)/2,top-height-3,width,height);
            return new Group(plate,List.copyOf(bodies),List.copyOf(members),List.copyOf(names));
        }
    }

    /** @param text rendered nameplate text @return rounded design width */
    private static int textWidth(String text) {
        return (int)Math.ceil(FONT.getStringBounds(text,METRICS).getWidth());
    }

    /** @param ownLevel personally confirmed player level
     * @param subjectLevel personally identified inhabitant level
     * @return color for this signed difficulty difference
     */
    static Color levelColor(int ownLevel,int subjectLevel) {
        long difference=(long)subjectLevel-ownLevel;
        if (difference<=-5) return GRAY;
        if (difference<=-2) return GREEN;
        if (difference<=1) return YELLOW;
        return difference<=3?ORANGE:RED;
    }

    /** Project only figures near the viewport. Keep every appearance in the surroundings.
     * @param actors authorised display poses in server order
     * @param targets updated personal selections
     * @param rig displayed view
     * @return coherent labels and hit areas */
    public static TargetMap project(List<Actor> actors, Targets targets, CameraRig rig) {
        Box world = rig.box();
        var rows = new ArrayList<Row>(actors.size());
        var clusters = new ArrayList<Cluster>();
        int ownLevel=actors.stream().filter(actor->actor.observation()==0 && actor.inspection()!=null)
                .mapToInt(actor->actor.inspection().level()).findFirst().orElse(0);
        for (Actor actor : actors) {
            boolean self=actor.observation()==0;
            int level=self || actor.inspection()==null?0:actor.inspection().level();
            rows.add(new Row(actor.key(),actor.reference(),self,targets.label(actor),actor.attitude(),actor.harmfulTarget(),
                    level,level==0 || ownLevel==0?null:levelColor(ownLevel,level),actor.returning(),actor.lootCorpse(),
                    actor.serviceRole(),actor.questHint()));
        }
        // Self leads a nearby cluster even if it is not the first server row.
        for (boolean self : new boolean[]{true, false}) {
            for (int i = 0; i < actors.size(); i++) {
                Row row = rows.get(i);
                if (row.self() != self) continue;
                Actor actor = actors.get(i);
                boolean dragon = Dragon.visible(actor);
                double lift = dragon ? Dragon.elevation(actor) : 0;
                var animal=actor.animal();
                double radius = animal!=null ? AnimalRig.pickRadius(animal) : dragon ? .76 : Human.visible(actor) ? .36 : .25;
                double height = animal!=null ? AnimalRig.height(actor) : dragon ? 1.6 : Human.visible(actor) ? SELF_HEIGHT : TOKEN_HEIGHT;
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
    public List<Hit> choices(int x, int y) {
        if (!world.contains(x, y)) return List.of();
        var choices = new ArrayList<Hit>();
        for (Group group:groups) if (group.contains(x,y)) {
            String leader=group.members().getFirst().key();
            Box plate=group.plate();
            if (group.lines().size()>1 && plate.contains(x,y)) {
                Row row=group.lines().get((y-plate.y())/PLATE_LINE).row();
                if (row.selectable()) choices.add(new Hit(row,leader));
            } else {
                for (Row row:group.members()) if (row.selectable()) choices.add(new Hit(row,leader));
            }
        }
        return choices;
    }

    /** Draw personal rows and clustered labels without turning neighboring animals into the selection.
     * @param g absolute design graphics
     * @param selected current observation key
     */
    public void draw(Graphics2D g,String selected) {
        for (Group group:groups.reversed()) {
            Box plate=group.plate();
            g.setColor(PLATE);
            g.fillRoundRect(plate.x(),plate.y(),plate.width(),plate.height(),9,9);
            boolean aggregateSelected=group.lines().size()==1
                    && group.members().stream().anyMatch(row->row.key().equals(selected));
            int y=plate.y();
            for (var line:group.lines()) {
                var row=line.row();
                boolean active=aggregateSelected || row.key().equals(selected);
                boolean filled=active && row.level()==0 && row.quest()==null;
                if (active) {
                    g.setColor(GOLD);
                    if (filled) g.fillRoundRect(plate.x(),y,plate.width(),PLATE_LINE,9,9);
                    else g.drawRoundRect(plate.x(),y,plate.width()-1,PLATE_LINE-1,9,9);
                }
                int x=plate.x()+8;
                if (row.returning()) {
                    returnBadge(g,x,y+5,filled?DARK:CREAM);
                    x+=RETURN_BADGE;
                } else if (row.quest()!=null) {
                    label(g,row.quest()==Actor.QuestHint.OFFER?"!":"?",x,y+14,14,
                            row.quest()==Actor.QuestHint.ACTIVE?GRAY:YELLOW);
                    x+=RETURN_BADGE;
                }
                label(g,line.caption(),x,y+14,12,filled?DARK:row.self()?GOLD:CREAM);
                if (row.level()!=0) label(g,row.levelText(),x+textWidth(line.caption())+8,y+14,12,
                        row.levelInk()==null?LIGHT:row.levelInk());
                y+=PLATE_LINE;
            }
        }
    }

    /** @param g viewport graphics @param x badge left edge @param y badge top edge @param ink foreground */
    private static void returnBadge(Graphics2D g,int x,int y,Color ink) {
        g.setColor(ink);
        g.fillPolygon(new int[]{x,x+9,x+9,x+4,x},new int[]{y,y,y+6,y+11,y+6},5);
    }
}
