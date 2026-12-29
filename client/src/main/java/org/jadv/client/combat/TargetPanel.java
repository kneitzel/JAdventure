package org.jadv.client.combat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.util.List;
import org.jadv.client.combat.TargetMap.Hit;
import org.jadv.client.combat.TargetMap.Row;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Actor;

import static org.jadv.client.combat.Targets.describe;
import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Visits own their target, focus, inspection, safety setting and transient action menu. */
public final class TargetPanel {
    /** Common spacing for clickable rows and popup heading. */
    private static final int LINE = 24;
    /** Personal selection authority. */
    private final Targets targets;
    /** Last displayed release, including surroundings outside the camera. */
    private TargetMap map;
    /** Entries for an overlap, or one actor whose actions are open. */
    private List<Hit> choices = List.of();
    /** A secondary click opens the actions after resolving an overlap. */
    private boolean context;
    /** Absolute column of the initial click. */
    private int anchorX;
    /** Absolute row of the initial click. */
    private int anchorY;
    /** Pointer column to inspect again when a marker moves. */
    private int mouseX = -1;
    /** Pointer row to inspect again when a marker moves. */
    private int mouseY = -1;
    /** Current keyboard choice within the popup. */
    private int cursor;
    /** First visible popup row. */
    private int first;
    /** First visible surroundings row, independent of the popup. */
    private int offset;
    /** Requested context attack pending immediate submission. */
    private Actor strike;
    /** Player chosen for an invitation preview in the same event. */
    private Actor invited;
    /** Defeated personal observation chosen for a private loot read. */
    private Actor corpse;
    /** Personally recognised settlement contact selected for its role. */
    private Actor service;

    /** Begin with no target and friendly protection enabled.
     * @param self admitted player name */
    public TargetPanel(String self) {
        targets = new Targets(self);
    }

    /** Reconcile selections and any open choices with the displayed observations.
     * @param displayed current authorised poses
     * @param rig displayed view
     * @return whether the overlay needs repainting */
    public boolean update(List<Actor> displayed, CameraRig rig) {
        int targetLife=Targets.inspectedLife(targets.target()),focusLife=Targets.inspectedLife(targets.focus()),
                hoverLife=Targets.inspectedLife(targets.hover());
        targets.update(displayed);
        boolean statusChanged=targetLife!=Targets.inspectedLife(targets.target()) || focusLife!=Targets.inspectedLife(targets.focus())
                || hoverLife!=Targets.inspectedLife(targets.hover());
        strike = targets.refresh(strike);
        var next = TargetMap.project(displayed, targets, rig);
        if (next.equals(map)) return statusChanged;
        map = next;
        if (popup()) {
            if (actions() ? !current(choices.getFirst().row()) : !choices.equals(map.choices(anchorX, anchorY))) dismiss();
            else reveal();
        }
        hover(mouseX, mouseY);
        return true;
    }

    /** Validate the original row by both its observation key and its interaction permission.
     * @param row original choice
     * @return true for the same personal observation */
    private boolean current(Row row) {
        Actor actor = targets.actor(row.key());
        return row.selectable() && actor != null && actor.reference() == row.reference()
                && actor.key().equals(row.key()) && actor.attitude()==row.attitude()
                && actor.harmfulTarget()==row.harmful() && actor.returning()==row.returning()
                && actor.lootCorpse()==row.corpse() && actor.serviceRole()==row.service();
    }

    /** Inspect only selectable markers in the playable viewport.
     * @param x absolute column or -1 outside the world
     * @param y absolute row or -1 outside the world
     * @return whether the inspection changed */
    public boolean hover(int x, int y) {
        mouseX = x;
        mouseY = y;
        var before = targets.hover();
        var rows = popup() || map == null ? List.<Hit>of() : map.choices(x, y);
        targets.inspect(rows.isEmpty() ? "" : rows.getFirst().row().key());
        return targets.hover() != before;
    }

    /** Keep popup clicks away from terrain, including an outside click to dismiss.
     * @param x absolute column
     * @param y absolute row
     * @param secondary whether to open actions
     * @return false only when the world can handle the click */
    public boolean click(int x, int y, boolean secondary) {
        if (popup()) {
            Box b = bounds();
            if (!b.contains(x, y)) dismiss();
            else if (!secondary && y >= b.y() + LINE) activate(first + (y - b.y()) / LINE - 1);
            return true;
        }
        var rows = map == null ? List.<Hit>of() : map.choices(x, y);
        if (rows.isEmpty()) return false;
        open(rows, x, y, secondary);
        return true;
    }

    /** Select a single observation directly or prompt for a choice.
     * @param rows candidates under the pointer
     * @param x absolute popup anchor column
     * @param y absolute popup anchor row
     * @param secondary show actions after selection */
    private void open(List<Hit> rows, int x, int y, boolean secondary) {
        dismiss();
        if (rows.size() == 1) {
            Row row = rows.getFirst().row();
            if (!current(row)) return;
            targets.select(row.key());
            if (!secondary) return;
        }
        targets.inspect("");
        anchorX = x;
        anchorY = y;
        context = secondary;
        choices = rows;
    }

    /** Dispatch a confirmed menu entry, validating it before each stage.
     * @param index absolute menu row */
    private void activate(int index) {
        if (actions()) {
            Row row = choices.getFirst().row();
            if (current(row) && row.key().equals(selected())) {
                if (index == 0) targets.pin();
                else if (canLoot()) corpse=target();
                else if (canUseService()) service=target();
                else if (canInvite()) invited = target();
                else if (attack() != 0) strike = target();
            }
            dismiss();
        } else {
            open(List.of(choices.get(index)), anchorX, anchorY, context);
        }
    }

    /** Handle selection shortcuts or navigate the frontmost menu.
     * @param key SDL key code
     * @param shift reverse cycling or recall focus
     * @return whether the key belongs to selection */
    public boolean key(int key, boolean shift) {
        if (popup()) {
            switch (key) {
                case SDLK_ESCAPE -> dismiss();
                case SDLK_UP -> scroll(-1);
                case SDLK_DOWN -> scroll(1);
                case SDLK_RETURN, SDLK_KP_ENTER -> activate(cursor);
                default -> { }
            }
            return true;
        }
        switch (key) {
            case SDLK_TAB -> targets.cycle(shift);
            case SDLK_S -> targets.selectSelf();
            case SDLK_F -> {
                if (shift) targets.recall();
                else targets.pin();
            }
            case SDLK_ESCAPE -> {
                if (target() == null) return false;
                targets.select("");
            }
            default -> { return false; }
        }
        return true;
    }

    /** Check input priority before dispatching world gestures.
     * @return whether a choice or action menu has input priority */
    public boolean popup() { return !choices.isEmpty(); }

    /** Distinguish the action page from an overlap list.
     * @return whether the menu is for a single resolved observation */
    private boolean actions() { return choices.size() == 1; }

    /** Close both kinds of popup without changing selection. */
    public void dismiss() {
        choices = List.of();
        first = cursor = 0;
    }

    /** Identify the marker to highlight.
     * @return current observation key or empty */
    public String selected() { return targets.key(); }

    /** Resolve the current selection before sending an action.
     * @return latest personal selection, or null */
    public Actor target() { return targets.target(); }

    /** Check whether this selection permits a directed strike.
     * @return permitted attack reference or zero */
    public long attack() { return targets.attack(); }

    /** Consume one directed action, never forwarding it to a replacement.
     * @return permitted reference, or zero without a matching selection */
    public long requestedAttack() {
        Actor request = strike;
        strike = null;
        return request == target() ? attack() : 0;
    }

    /** Read the current safety setting.
     * @return whether friendly NPCs are protected */
    public boolean protect() { return targets.protect; }

    /** Change protection only for this player. */
    public void toggleProtection() {
        targets.protect = !targets.protect;
        if (actions()) reveal();
    }

    /** Personal identity excludes self, NPC labels, anonymous silhouettes and borrowed observations.
     * @return whether the current menu can address a player by name
     */
    private boolean canInvite() {
        var actor = target();
        return actor!=null && actor.attitude()==0 && actor.reference()>0 && actor.animal()==null
                && actor.inspection()==null && !actor.returning() && !actor.name().contains(" · ");
    }

    /** Consume one invitation preview without sending an order.
     * @return personal observation or null after a selection change
     */
    public Actor invitation() {
        var request = invited;
        invited = null;
        return request != null && request == target() && canInvite() ? request : null;
    }

    /** @return whether the selection supplies a personal corpse observation */
    private boolean canLoot() { return target()!=null && target().lootCorpse(); }

    /** @return exact requested corpse or null after that selection changes */
    public Actor loot() {
        var request=corpse;
        corpse=null;
        return request==target() && canLoot()?request:null;
    }

    /** @return whether the selected actor carries a personal settlement role */
    private boolean canUseService() { return target()!=null && target().serviceRole()!=null; }

    /** @return selected contact or null after an observation change */
    public Actor service() {
        var request=service;
        service=null;
        return request==target() && canUseService()?request:null;
    }

    /** @return the current primary role action */
    private String primary() {
        if (canLoot()) return "Beute ansehen";
        if (canUseService()) return target().serviceRole()==Actor.ServiceRole.COOK?"Mit dem Koch sprechen":"Handel öffnen";
        if (canInvite()) return "Einladen …";
        return attack()!=0?"Angreifen":"";
    }

    /** Measure the visible choices, hiding unavailable attacks.
     * @return number of current menu entries */
    private int count() { return actions() ? (primary().isEmpty()?1:2) : choices.size(); }

    /** Limit a popup to the playable area at all zoom and layout settings.
     * @return absolute popup bounds including heading */
    private Box bounds() {
        Box world = map.world();
        int width = Math.min(256, world.width());
        int height = Math.min(Math.min(count(), 8) + 1, world.height() / LINE) * LINE;
        return new Box(Math.clamp(anchorX, world.x(), world.x() + world.width() - width),
                Math.clamp(anchorY, world.y(), world.y() + world.height() - height), width, height);
    }

    /** Keep the keyboard choice visible through resize and protection changes. */
    private void reveal() {
        int lines = Math.max(1, bounds().height() / LINE - 1);
        cursor = Math.min(cursor, count() - 1);
        first = Math.clamp(first, Math.max(0, cursor + 1 - lines), Math.min(cursor, count() - lines));
    }

    /** Scroll the popup before the surrounding list.
     * @param rows positive downwards */
    public void scroll(int rows) {
        if (popup()) {
            cursor = Math.floorMod(cursor + rows, count());
            reveal();
        } else if (map != null) {
            offset = Math.clamp(offset + rows, 0, Math.max(0, map.rows().size() - 1));
        }
    }

    /** Paint the frontmost menu over tools using the same bounds as hit testing.
     * @param g absolute design graphics */
    public void drawPopup(Graphics2D g) {
        if (!popup()) return;
        Box b = bounds();
        var clip = g.getClip();
        g.clipRect(b.x(), b.y(), b.width(), b.height());
        g.setColor(DARK);
        g.fillRect(b.x(), b.y(), b.width(), b.height());
        String heading = actions() ? targets.label(target()) : "Figur wählen   " + (cursor + 1) + " / " + count();
        label(g, heading, b.x() + 8, b.y() + 17, 13, GOLD);
        for (int i = first; i < first + b.height() / LINE - 1; i++) {
            Row row=actions()?null:choices.get(i).row();
            String text=row!=null?row.text():i==0?"Als Fokus":primary();
            paintRow(g,b,i+1-first,text,i==cursor,CREAM,row);
        }
        g.setClip(clip);
    }

    /** Draw a full-width list entry.
     * @param g clipped graphics
     * @param box containing list
     * @param line visible line number
     * @param text row caption
     * @param active highlight the selected row
     * @param ink ordinary caption colour
     * @param row an actor row or null for a generic action */
    private static void paintRow(Graphics2D g,Box box,int line,String text,boolean active,Color ink,Row row) {
        int y=box.y()+LINE*line;
        boolean level=row!=null && row.level()>0;
        if (active) {
            g.setColor(GOLD);
            if (level) g.drawRect(box.x(),y,box.width()-1,LINE-1);
            else g.fillRect(box.x(),y,box.width(),LINE);
        }
        int x=box.x()+8;
        label(g,text,x,y+17,13,active && !level?DARK:ink);
        if (level) label(g,row.levelText(),x+g.getFontMetrics().stringWidth(text)+8,y+17,13,
                row.levelInk()==null?LIGHT:row.levelInk());
    }

    /** Compute the visible page, reserving a heading for the range and scroll hint.
     * @param body available tool contents
     * @return number of entries on this page */
    private int page(Box body) {
        int size = map.rows().size();
        int lines = Math.max(0, body.height() / LINE - 1);
        offset = Math.min(offset, Math.max(0, size - lines));
        return Math.min(lines, size);
    }

    /** Keep every released actor accessible, including actors off camera.
     * @param g clipped tool graphics
     * @param body available tool contents */
    public void surroundings(Graphics2D g, Box body) {
        if (map == null || map.rows().isEmpty()) {
            label(g, "Keine Figuren in Sicht", body.x() + 8, body.y() + 17, 13, LIGHT);
            return;
        }
        int lines = page(body);
        String heading = (offset + 1) + "–" + (offset + lines) + " / " + map.rows().size();
        if (map.rows().size() > lines) heading += "   ·   Mausrad";
        label(g, heading, body.x() + 8, body.y() + 17, 12, LIGHT);
        for (int i = 0; i < lines; i++) {
            Row row = map.rows().get(offset + i);
            paintRow(g,body,i+1,row.text(),selected().equals(row.key()),row.selectable()?CREAM:LIGHT,row);
        }
    }

    /** Select or inspect a surroundings row by its released identity.
     * @param x design column
     * @param y row below the top menu
     * @param body available tool contents
     * @param secondary show actions after selection */
    public void row(int x, int y, Box body, boolean secondary) {
        if (map == null || !body.contains(x, y)) return;
        int line = (y - body.y()) / LINE - 1;
        if (line < 0 || line >= page(body)) return;
        Row row = map.rows().get(offset + line);
        open(List.of(new Hit(row, row.key())), x, y + Tools.BAR, secondary);
    }

    /** Draw figure labels without combat targeting on the local meadow.
     * @param g context clipped to the playable area in window coordinates
     */
    public void captions(Graphics2D g) {
        if (map != null) map.draw(g, selected());
    }

    /** Paint markers and noninteractive status inside the world, below floating tools.
     * @param g absolute design graphics */
    public void draw(Graphics2D g) {
        if (map == null) return;
        Box w = map.world();
        var clip = g.getClip();
        g.clipRect(w.x(), w.y(), w.width(), w.height());
        captions(g);
        int width = Math.min(276, w.width() - 16);
        int x = w.x() + w.width() - width - 8;
        if (w.height() < 224) {
            g.clipRect(x, w.y(), width, 36);
            g.setColor(DARK);
            g.fillRoundRect(x, w.y(), width, 36, 8, 8);
            label(g, "Ziel   " + describe(target()), x + 7, w.y() + 14, 12, CREAM);
            if (targets.focus() != null) {
                label(g, "Fokus   " + describe(targets.focus()), x + 7, w.y() + 30, 12, GOLD);
            }
            g.setClip(clip);
            return;
        }
        int y = w.y() + 6 + (w.width() < 600 ? 38 : 0);
        badge(g, x, y, width, "Ziel   " + describe(target()));
        if (targets.focus() != null) {
            y += 36;
            badge(g, x, y, width, "Fokus   " + describe(targets.focus()));
        }
        if (targets.hover() != null && targets.hover() != target()) {
            badge(g, x, y + 36, width, "Zeiger   " + describe(targets.hover()));
        }
        g.setClip(clip);
    }
}
