package org.jadv.client;

import java.awt.Font;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.Command;
import org.jadv.protocol.Frame;
import org.jadv.protocol.Point;

import static org.jadv.client.DeskView.*;

/** Feedback for the latest local command. Never advances a position or awards an item. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class MeadowFeedback {
    /** Newest action since the last matching response. */
    private Command pending;
    /** Bound waiting even when two simultaneous actions share one snapshot. */
    private long waitUntil;
    /** Latest travel request can outlive a separate gait change. */
    private Command route;
    /** Reply already visible when travel started. Never attach it to the new route. */
    private String previousReply;
    /** Latest distinct response to display alongside an outstanding pickup. */
    private boolean showReply;
    /** Requested goal until a confirmed target or refusal arrives. */
    private Point preview;
    /** Do not retain an unacknowledged ring on a stalled connection. */
    private long deadline;

    /** Record only commands actually queued by the socket.
     * @param action fresh intention
     * @param frame personal frame used for the click
     * @param now monotonic time
     */
    void sent(Command action, Frame frame, long now) {
        pending = action;
        waitUntil = now + TimeUnit.SECONDS.toNanos(2);
        if ("move".equals(action.op()) || "take".equals(action.op())) {
            route = action;
            previousReply = frame.replyId();
            showReply = false;
            preview = "move".equals(action.op()) ? new Point(action.x(), action.y()) : frame.ground().get(action.item());
            deadline = waitUntil;
        }
    }

    /** Retire an earlier intent only on the matching response or a confirmed destination.
     * @param frame current authoritative snapshot
     * @param target player's confirmed destination
     * @param now monotonic time
     * @return click preview or confirmed goal
     */
    Point update(Frame frame, Point target, long now) {
        if (pending != null && (pending.requestId().equals(frame.replyId()) || now - waitUntil >= 0)) pending = null;
        if (route != null) {
            showReply = !frame.replyId().equals(previousReply) && !frame.notice().isEmpty();
            if (route.requestId().equals(frame.replyId()) || preview == null
                    || preview.equals(target) || now - deadline >= 0) {
                preview = null;
                if (pending == route) pending = null;
                if (route.requestId().equals(frame.replyId()) || target == null || route.op().equals("move")) {
                    route = null;
                }
            }
        }
        return preview != null ? preview : target;
    }

    /** Prefer the current action to the previous reply until confirmation.
     * @param latest server response with online count
     * @return text for the active view
     */
    String message(String latest) {
        if (pending == null) {
            if (route == null) return latest;
            return (showReply ? latest + " · " : "") + "Aufnahme unterwegs …";
        }
        return switch (pending.op()) {
            case "take" -> "Aufnahme angefragt …";
            case "move" -> "Ziel angefragt …";
            case "walk", "run" -> "Tempo angefragt …";
            case "attack", "block" -> "Geste angefragt …";
            default -> "Ausrüstung angefragt …";
        };
    }

    /** Fit text to narrow tools without losing the rejection behind a status prefix.
     * @param g clipped design graphics
     * @param text local message
     * @param width available line width
     * @return one or more measured lines
     */
    static List<String> lines(Graphics2D g, String text, int width) {
        var metrics = g.getFontMetrics(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        var result = new ArrayList<String>();
        while (metrics.stringWidth(text) > width && text.length() > 1) {
            int end = text.length();
            while (end > 1 && metrics.stringWidth(text.substring(0, end)) > width) end--;
            int space = text.lastIndexOf(' ', end);
            int split = space > 0 ? space : end;
            result.add(text.substring(0, split));
            text = text.substring(split).stripLeading();
        }
        result.add(text);
        return result;
    }

    /** Reserve a strip for accessible offers even at minimum viewport height.
     * @param world playable area
     * @return first permitted status row relative to the viewport
     */
    static int statusTop(Tools.Box world) {
        return Math.max(world.height() >= 180 ? 64 : 22, world.height() - 139);
    }

    /** Draw a bottom-aligned report above the strip or in the centre while connecting.
     * @param g workspace graphics
     * @param world visible game rectangle
     * @param status complete user-facing report
     * @param active whether the command strip is present
     */
    static void report(Graphics2D g, Tools.Box world, String status, boolean active) {
        int width = Math.min(world.width() - 16, 608);
        var lines = lines(g, status, width - 24);
        int height = lines.size() * 17 + 14;
        int x = world.x() + 8;
        int top = active ? Math.max(statusTop(world), world.height() - 40 - height) : Math.max(0, (world.height() - height) / 2);
        int available = active ? world.height() - 40 - top : world.height();
        var copy = (Graphics2D) g.create();
        try {
            copy.translate(x, world.y() + top);
            copy.scale(1, Math.min(1, available / (double) height));
            copy.setColor(DARK);
            copy.fillRoundRect(0, 0, width, height, 12, 12);
            int y = 20;
            for (String line : lines) {
                label(copy, line, 12, y, 13, CREAM);
                y += 17;
            }
        } finally {
            copy.dispose();
        }
    }
}
