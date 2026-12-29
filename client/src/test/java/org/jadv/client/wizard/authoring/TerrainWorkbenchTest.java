package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import de.jadventure.world.terrain.GroundDraft.Target;
import de.jadventure.world.terrain.GroundDraft;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Qualitative tests of one workbench's scope, immutable preview, publication and ephemeral close. */
@Tag("JADV-61") @Tag("JADV-62")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class TerrainWorkbenchTest {
    /** Fixed fictional author used in comparisons. */
    private static final UUID AUTHOR = UUID.fromString("00000000-0000-0000-0000-000000000034");

    /** A local stroke and its check stay detached until a matching durable response.
     * Then stage a restoration as a fresh draft and require another check.
     */
    @Test void checkedApplicationAndRestore() {
        var wire = new Wire();
        var model = wire.model;
        wire.scope(0, Target.INSTANCE);
        model.paint(2, 3, 2, 1, '~');
        assertTrue(model.dirty());
        model.undo(false);
        assertFalse(model.dirty());
        model.undo(true);
        model.apply("Brücke");
        assertTrue(wire.awaiting.isEmpty());
        model.check("Brücke");
        var check = wire.next("editCheck");
        assertEquals(2, GroundDraft.unpack(text(check.body, "packed")).size());
        assertEquals(0, index(check.body, "base"));
        assertEquals(Target.INSTANCE.name(), text(check.body, "target"));
        wire.reply(check, comparison("editCheck", 1, Target.INSTANCE, "Brücke"));
        assertNull(model.getComparison());
        assertNotNull(model.getPreview());
        assertEquals(0, model.getDraft().getBase());

        model.reason("Andere Beschreibung");
        model.apply("Andere Beschreibung");
        assertFalse(model.applying());
        model.check("Brücke");
        wire.reply(wire.next("editCheck"), comparison("editCheck", 1, Target.INSTANCE, "Brücke"));
        model.apply("Brücke");
        model.apply("Brücke");
        var publish = wire.next("editApply");
        assertNull(model.getComparison());
        assertTrue(model.applying());
        wire.reply(publish, comparison("editApply", 2, Target.INSTANCE, "Brücke"));
        assertFalse(model.dirty());
        assertEquals(2, model.getComparison().version());
        wire.scope(2, Target.INSTANCE);
        assertEquals(2, model.getDraft().getBase());
        model.proposeRestore();
        assertEquals(2, model.getRestore());
        model.check("Wiederherstellung");
        var restoreCheck = wire.next("editCheck");
        assertEquals(2, index(restoreCheck.body, "restore"));
        assertEquals("", text(restoreCheck.body, "packed"));
        wire.reply(restoreCheck, comparison("editCheck", 3, Target.INSTANCE, "Wiederherstellung"));
        model.apply("Wiederherstellung");
        wire.reply(wire.next("editApply"), comparison("editApply", 3, Target.INSTANCE, "Wiederherstellung"));
        assertEquals(3, model.getComparison().version());
    }

    /** Keep a correct comparison despite an invalid newer input, but prefer a valid newer request.
     * Withdraw the editor and drop a response still in flight.
     */
    @Test void comparisonAndWithdrawal() {
        var wire = new Wire();
        var model = wire.model;
        wire.scope(4, Target.INSTANCE);
        model.compare(1);
        var earlier = wire.next("editHistory");
        model.compare(9);
        wire.reply(earlier, comparison("editHistory", 1, Target.PART, "Erste Version"));
        assertEquals(1, model.getComparison().version());
        model.compare(2);
        var superseded = wire.next("editHistory");
        model.compare(3);
        wire.reply(superseded, comparison("editHistory", 2, Target.LEVEL, "Zweite Version"));
        assertEquals(1, model.getComparison().version());
        var recent = wire.next("editHistory");
        wire.reply(recent, comparison("editHistory", 3, Target.MAP, "Dritte Version"));
        assertEquals(Target.MAP, model.getComparison().target());
        model.paint(2, 3, 1, 1, '~');
        model.compare(4);
        var pending = wire.next("editHistory");
        model.close();
        wire.reply(pending, comparison("editHistory", 4, Target.INSTANCE, "Alte Antwort"));
        assertNull(model.getDraft());
        assertNull(model.getComparison());
        assertTrue(model.getTerrain().isEmpty());
        assertFalse(model.dirty());
        assertTrue(wire.awaiting.isEmpty());
    }

    /** Keep the draft after conflict and allow correction or switching once it is discarded. */
    @Test void conflictAndScope() {
        var wire = new Wire();
        var model = wire.model;
        wire.scope(1, Target.INSTANCE);
        model.paint(2, 3, 1, 1, '~');
        model.check("Weg");
        var checked = wire.next("editCheck");
        wire.error(checked, "Konflikt bei 2/3 seit Version 1");
        assertEquals("Konflikt bei 2/3 seit Version 1", model.getNotice());
        assertEquals(List.of(new GroundDraft.Cell(2, 3, '~')), model.getDraft().cells());
        model.undo(false);
        model.paint(4, 3, 1, 1, '=');
        assertEquals(List.of(new GroundDraft.Cell(4, 3, '=')), model.getDraft().cells());
        model.discard();
        model.select(Target.PART);
        var old = wire.next("editScope");
        model.select(Target.MAP);
        wire.reply(old, data("action", "editScope", "target", "PART", "version", 1,
                "width", 4, "height", 3, "uses", "Umgeschaltetes Ziel"));
        assertNull(model.getDraft());
        wire.scope(2, Target.MAP);
        assertEquals(Target.MAP, model.getDraft().getScope().target());
        for (var target : List.of(Target.PART, Target.LEVEL)) {
            model.select(target);
            wire.scope(2, target);
            assertEquals(target, model.getDraft().getScope().target());
            assertEquals(2, model.getDraft().getBase());
        }
    }

    /** A painted editor displays a real continue-or-discard decision without writing. */
    @Test void closePrompt() {
        var wire = new Wire();
        wire.scope(0, Target.INSTANCE);
        var view = new WizardTerrainCanvas(wire.model, 0, new Point(15, 15));
        var frame = new BufferedImage(600, 440, BufferedImage.TYPE_INT_RGB);
        var graphics = frame.createGraphics();
        try {
            view.paint(graphics, 600, 440, 100);
            view.stroke(162, 162, 172, 172);
            assertTrue(wire.model.dirty());
            assertEquals(WizardTerrainCanvas.Exit.NONE, view.leave(WizardTerrainCanvas.Exit.WINDOW));
            view.paint(graphics, 600, 440, 100);
            assertEquals(WizardTerrainCanvas.Exit.NONE, view.click(198, 228));
            assertTrue(wire.model.dirty());
            assertEquals(WizardTerrainCanvas.Exit.NONE, view.leave(WizardTerrainCanvas.Exit.WINDOW));
            view.paint(graphics, 600, 440, 100);
            assertEquals(WizardTerrainCanvas.Exit.WINDOW, view.click(386, 228));
            assertFalse(wire.model.dirty());
            assertTrue(wire.awaiting.isEmpty());
        } finally {
            graphics.dispose();
        }
    }

    /** Build the normal comparison shape with a known one-field replacement.
     * @param action expected server command
     * @param version reported global version
     * @param target comparison scope
     * @param reason authored description
     * @return detached server sample
     */
    private static Struct comparison(String action, int version, Target target, String reason) {
        return data("action", action, "version", version, "target", target.name(), "description", reason,
                "author", AUTHOR.toString(), "time", 1_000, "cells", List.of(data("x", 2, "y", 3, "before", "g", "value", "~")));
    }

    /** One request handed to the test wire and the only future that can answer it.
     * @param body request to inspect
     * @param reply matching future
     */
    private record Pending(Struct body, CompletableFuture<AccountPacket> reply) {}

    /** Control ordering, failures and late replies without opening a graphical session. */
    private static final class Wire {
        /** Actual workbench used by the tests. */
        final TerrainWorkbench model;
        /** Observable requests, one future each. */
        final ArrayDeque<Pending> awaiting = new ArrayDeque<>();

        /** Build the workbench with a detached loopback completion. */
        Wire() {
            model = new TerrainWorkbench(body -> {
                var reply = new CompletableFuture<AccountPacket>();
                awaiting.addLast(new Pending(body, reply));
                return reply;
            });
        }

        /** Obtain the next outgoing request.
         * @param action expected wire verb
         * @return pending matching request
         */
        Pending next(String action) {
            model.tick();
            var pending = awaiting.removeFirst();
            assertEquals(action, text(pending.body, "action"));
            return pending;
        }

        /** Respond with dimensions and authoritative version for exactly the selected layer.
         * @param base current global version
         * @param target selected layer
         */
        void scope(int base, Target target) {
            var pending = next("editScope");
            assertEquals(target.name(), text(pending.body, "target"));
            reply(pending, data("action", "editScope", "target", target.name(), "version", base,
                    "width", 32, "height", 25, "uses", "Wegwerfkartenausschnitt"));
        }

        /** Write a scoped response and run one model update.
         * @param pending original request
         * @param body detached response
         */
        void reply(Pending pending, Struct body) {
            pending.reply.complete(AccountPacket.command(1, "wizard", "", "", "", "").special(body));
            model.tick();
        }

        /** Reject a request and let the view settle without changing the draft.
         * @param pending original request
         * @param message specific command refusal
         */
        void error(Pending pending, String message) {
            pending.reply.complete(new AccountPacket(1, AccountPacket.VERSION, "error", "", "", "", "", message,
                    false, false, false, Roster.EMPTY, null, null));
            model.tick();
        }
    }
}
