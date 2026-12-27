package org.jadv.client;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.protocol.AccountConnection;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.ItemOrder;
import org.jadv.protocol.Play;

import static org.jadv.protocol.Wizard.*;

/** One visit, one preparation and an exact read-only continuation after an uncertain booking. */
@Accessors(fluent = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VisitWorkshop {
    /** Delay measured from the confirmed preparation, independently of server time. */
    private static final long WORK_TIME = TimeUnit.MILLISECONDS.toNanos(2100);
    /** Maximum lifetime of the displayed dialogue grant. */
    private static final long DIALOGUE_TIME = TimeUnit.SECONDS.toNanos(30);
    /** Operations recognised by the existing forge. */
    static final Set<String> RECIPES = Set.of("white", "green", "enchant", "repair", "salvage");
    /** Gather sites offered by the workshop. */
    static final Set<String> SITES = Set.of("ore", "wood", "crystal", "herb");
    /** Connection for this exact admission. */
    private final AccountConnection connection;
    /** Original visit number. */
    private final long stay;
    /** Latest authorised workshop inventory and training status. */
    @Getter(AccessLevel.PACKAGE)
    private Struct menu;
    /** Latest authorised conditional conversation. */
    @Getter(AccessLevel.PACKAGE)
    private Struct dialogue;
    /** Exact quoted terms. */
    @Getter(AccessLevel.PACKAGE)
    private Struct preview;
    /** Original quoted request with the returned stock revision. */
    private Struct proposed;
    /** Confirmed running preparation. */
    private Struct running;
    /** One transmitted command and its result. */
    private CompletableFuture<AccountPacket> pending;
    /** Original in-flight request. */
    private Struct command;
    /** Read-only continuation, separate from a running order. */
    @Getter(AccessLevel.PACKAGE)
    private Struct receipt;
    /** Recent player-visible outcome. */
    @Getter(AccessLevel.PACKAGE)
    private String status = "Beim Dorfschmied Dienste laden.";
    /** End of the current preparation on the display clock. */
    private long due;
    /** Pause instant for a requested cancellation. */
    private long pausedAt;
    /** A task may remain reserved after an inconclusive receipt. Require a deliberate cancellation. */
    private boolean halted;
    /** Release counter bound to the displayed choices. */
    private long contact = -1;
    /** Monotonic time at which the last dialogue grant was requested. */
    private long asked;
    /** Selected total of the current recipe series. */
    private int total = 1;
    /** Next unit to quote only after the previous unit was confirmed. */
    private Struct nextUnit;

    /** Publish the current personal release alongside the exact transport generation.
     * @param play approved world
     * @param generation permission generation
     * @param changes contact and inventory counter
     * @param now monotonic display time
     */
    record View(Play play, long generation, long changes, long now) { }

    /** @return whether a request occupies the shared stream */
    boolean busy() { return pending != null; }

    /** @return whether leave or travel should wait for work or an open receipt */
    boolean mutating() {
        return running != null || receipt != null || nextUnit != null
                || command != null && !Set.of("menu", "talk-menu").contains(text(command, "mode"));
    }

    /** @return whether a confirmed preparation can still be cancelled */
    boolean working() { return running != null; }

    /** @param now monotonic display time
     * @return remaining whole seconds for the current preparation */
    long seconds(long now) {
        return running == null || halted ? 0 : Math.clamp((due - now + 999_999_999L) / 1_000_000_000L,0,2);
    }

    /** Clear stale visual choices and keep an exact recovery key if a mutation may have committed. */
    void withdraw() {
        menu = dialogue = preview = proposed = nextUnit = null;
        halted = running != null;
        contact = -1;
        if (receipt == null) status = halted ? "Vorbereitung unterbrochen. Auftrag abbrechen." : "Dienste erneut laden.";
    }

    /** Restore a pending lookup only for this character.
     * @param original read-only correlated lookup */
    void recover(Struct original) {
        receipt = original;
        if (receipt != null) status = "Ausgang unbestätigt. Abschluss prüfen.";
    }

    /** Report a denied selection without changing the last confirmed work.
     * @param explanation player feedback
     * @return false */
    private boolean refuse(String explanation) {
        status = explanation;
        return false;
    }

    /** Open an exact server-backed action visible in the selected personal tool.
     * @param intent local choice
     * @param view current approved release
     * @return whether the action was sent */
    boolean choose(Struct intent, View view) {
        String mode = text(intent, "mode");
        if (busy()) return refuse("Bestätigung ausstehend.");
        if (mode.equals("receipt"))
            return receipt != null && send(receipt, view);
        if (mode.equals("cancel"))
            return running != null && send(BookingChecks.jobRequest(running, "cancel"), view);
        if (running != null || receipt != null) return refuse("Zuerst laufende Arbeit oder Beleg klären.");
        if (AccountConnection.smith(view.play()) == null) return refuse("Zum Dorfschmied gehen.");
        if (mode.equals("talk-menu"))
            return send(data("action", "menu", "mode", mode), view);
        if (mode.equals("menu"))
            return send(data("action", "workshop", "mode", mode), view);
        if (contact != view.changes()) return refuse("Dienste erneut laden.");
        if (mode.equals("talk-choice")) {
            if (dialogue == null || view.now() - asked >= DIALOGUE_TIME
                    || !text(dialogue,"ticket").equals(text(intent,"ticket"))
                    || rows(dialogue,"offers").stream().noneMatch(row -> text(row,"action").equals(text(intent,"action"))))
                return refuse("Angebot abgelaufen. Erneut ansprechen.");
            return send(intent, view);
        }
        if (mode.equals("discard")) {
            preview = proposed = nextUnit = null;
            status = "Vorschau verworfen.";
            return true;
        }
        if (mode.equals("start") && text(intent,"action").equals("workshop"))
            return proposed != null && text(proposed,"key").equals(text(intent,"key"))
                    && index(proposed,"unit") == index(intent,"unit") && send(phase(proposed, "start"),view);
        if (menu == null || flag(menu,"busy")) return refuse("Werkstatt neu laden oder offene Arbeit klären.");
        if (!text(menu,"station").equals(text(intent,"station"))) return refuse("Werkstattangebot abgelaufen.");
        String key = UUID.randomUUID().toString();
        if (mode.equals("preview")) {
            String recipe = text(intent,"recipe"), item = text(intent,"item");
            if (!RECIPES.contains(recipe) || (!Set.of("white","green").contains(recipe)
                    && rows(menu,"targets").stream().noneMatch(row -> text(row,"id").equals(item)))) return false;
            total = index(intent,"total");
            if (total < 1 || total > 100 || !item.isEmpty() && total != 1) return false;
            return send(data("action","workshop","mode","preview","recipe",recipe,"item",item,"key",key,
                    "unit",1,"revision","","station",text(menu,"station")),view);
        }
        String material = text(intent,"type");
        boolean allowed = switch (mode) {
            case "train" -> !flag(menu,"trained") && material.isEmpty();
            case "study" -> flag(menu,"trained") && !flag(menu,"studied") && material.equals("shortsword");
            case "start" -> flag(menu,"trained") && SITES.contains(material);
            default -> false;
        };
        return allowed && send(data("action","occupation","mode",mode,"key",key,"type",material,
                "station",text(menu,"station")),view);
    }

    /** Advance a confirmed timer and the sequential preview without repeating a mutation.
     * @param view current approved release
     * @param room whether a shared slot is available */
    void advance(View view, boolean room) {
        if (view.changes() != contact) {
            menu = dialogue = preview = proposed = null;
            if (running != null && !halted && receipt == null && room && !busy()) {
                send(BookingChecks.jobRequest(running,"cancel"),view);
                return;
            }
        }
        if (!room || busy() || receipt != null) return;
        if (running != null && !halted && view.now() - due >= 0) {
            send(phase(running,text(running,"action").equals("workshop")?"finish":"gather"),view);
        } else if (running == null && nextUnit != null) {
            var next = nextUnit;
            nextUnit = null;
            if (AccountConnection.smith(view.play()) != null) send(next, view);
        }
    }

    /** Transmit in the same visit and keep only the original receipt address for uncertain writes.
     * @param request exact command
     * @param view approved release
     * @return whether the transport accepted it */
    private boolean send(Struct request, View view) {
        String mode = text(request,"mode");
        try {
            var result = mode.startsWith("talk-")
                    ?connection.dialogue(request,stay,view.generation(),view.changes(),view.play().inventoryRevision())
                    :connection.belongings(request,stay,view.generation(),view.changes(),view.play().inventoryRevision());
            if (result == null) return refuse("Ansicht geändert. Erneut prüfen.");
            pending = result;
            command = request;
            contact = view.changes();
            if (mode.startsWith("talk-")) asked = view.now();
            if (Set.of("finish","gather","train","study").contains(mode)) receipt = lookup(request,mode);
            if (mode.equals("cancel") && running != null) {
                pausedAt=view.now();
                receipt=lookup(running,text(running,"action").equals("workshop")?"finish":"gather");
            }
            status = "Bestätigung ausstehend …";
            return true;
        } catch (IOException unavailable) {
            connection.close();
            return false;
        }
    }

    /** Prepare only the exact completion lookup.
     * @param original owned work
     * @param purpose original completed operation
     * @return a key and original scope without a mutation */
    private static Struct lookup(Struct original,String purpose) {
        var query = BookingChecks.completion(original).toBuilder();
        var identity = text(original,"action").equals("workshop")
                ?data("recipe",text(original,"recipe"),"item",text(original,"item"))
                :data("purpose",purpose,"type",text(original,"type"));
        return query.putAllFields(identity.getFieldsMap()).build();
    }

    /** Advance or repeat a preparation phase without changing its identity.
     * @param original owned order
     * @param mode next phase name
     * @return exact request */
    private static Struct phase(Struct original,String mode) {
        return original.toBuilder().putAllFields(data("mode",mode).getFieldsMap()).build();
    }

    /** Apply an ordered result once.
     * @param view current display or null after withdrawal
     * @return false when the account session ended */
    boolean tick(View view) {
        if (!busy() || !pending.isDone()) return true;
        var result=pending;
        var original=command;
        pending=null;
        command=null;
        try {
            var answer=result.join();
            if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
            if ("error".equals(answer.operation())) {
                denied(original,answer.message(),view==null?System.nanoTime():view.now());
                return true;
            }
            if (view == null) {
                withdraw();
                return true;
            }
            accept(original,answer,view);
        } catch (CompletionException | IllegalArgumentException lost) {
            withdraw();
            status=receipt==null?"Antwort unbestätigt. Dienste erneut laden.":"Ausgang unbestätigt. Abschluss prüfen.";
        }
        return true;
    }

    /** Re-enable an exact running task after a definite cancellation refusal.
     * @param original denied request
     * @param message server message
     * @param now monotonic receipt time */
    private void denied(Struct original,String message,long now) {
        String mode=text(original,"mode");
        if (mode.equals("cancel") && running != null) {
            receipt=null;
            due+=now-pausedAt;
            status=halted?"Abbruch abgelehnt. Auftrag erneut prüfen.":"Abbruch abgelehnt. Auftrag läuft weiter.";
            return;
        }
        if (mode.equals("finish") || mode.equals("gather")) running=null;
        if (Set.of("start","preview").contains(mode)) preview=proposed=null;
        if (mode.startsWith("talk-")) dialogue=null;
        if (message==null || message.isBlank()) status="Anfrage abgelehnt.";
        else status=message;
    }

    /** Decode only the expected private channel and exact operation before changing the view.
     * @param original previously transmitted command
     * @param answer correlated reply
     * @param view latest display
     * @throws IllegalArgumentException for malformed or mismatched responses */
    private void accept(Struct original,AccountPacket answer,View view) {
        var body=answer.special();
        String mode=text(original,"mode");
        if (!(mode.startsWith("talk-")?"dialogue":"belongings").equals(answer.operation()) || body==null)
            throw new IllegalArgumentException("Unpassende Werkstattantwort");
        if (mode.startsWith("talk-")) {
            if (!ItemOrder.canonical(text(body,"ticket"))) throw new IllegalArgumentException("Ungültiges Angebot");
            for (var row:rows(body,"offers")) { text(row,"action"); text(row,"label"); }
            dialogue=view.changes()==contact?body:null;
            status=text(body,"message");
            return;
        }
        for (String field:List.of("action","mode","key","unit","recipe","item","type","purpose")) {
            if (original.containsFields(field) && !original.getFieldsOrThrow(field).equals(body.getFieldsMap().get(field)))
                throw new IllegalArgumentException("Unpassender Auftragsbeleg");
        }
        status=text(body,"message");
        switch (mode) {
            case "menu" -> {
                if (!ItemOrder.canonical(text(body,"station"))) throw new IllegalArgumentException("Werkstatt fehlt");
                for (String flag:List.of("trained","studied","busy")) flag(body,flag);
                for (var row:rows(body,"targets")) {
                    if (!ItemOrder.canonical(text(row,"id"))) throw new IllegalArgumentException("Ungültiges Zielstück");
                    text(row,"label");
                }
                for (String history:List.of("jobHistory","forgeHistory"))
                    for (var entry:rows(body,history)) text(entry,"line");
                menu=view.changes()==contact?body:null;
            }
            case "preview" -> {
                String revision=text(body,"revision");
                if (!revision.matches("0|[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Ungültiger Bestand");
                if (view.changes()==contact) {
                    preview=body;
                    proposed=original.toBuilder().putAllFields(data("revision",revision).getFieldsMap()).build();
                }
            }
            case "start" -> {
                preview=proposed=null;
                if (flag(body,"running")) {
                    running=original;
                    halted=false;
                    due=view.now()+WORK_TIME;
                }
            }
            case "finish" -> {
                running=receipt=menu=null;
                int unit=index(original,"unit");
                if (unit<total) nextUnit=phase(original,"preview").toBuilder()
                        .putAllFields(data("unit",unit+1,"revision","").getFieldsMap()).build();
            }
            case "receipt" -> {
                String outcome=text(body,"state");
                if (!Set.of("paid","absent").contains(outcome)) throw new IllegalArgumentException("Ungültiger Beleg");
                receipt=menu=null;
                if (outcome.equals("paid")) running=null;
                else if (running!=null) {
                    halted=true;
                    status="Kein Abschluss gebucht. Unterbrochenen Auftrag abbrechen.";
                }
            }
            case "gather", "train", "study", "cancel" -> running=receipt=menu=null;
            default -> throw new IllegalArgumentException("Unbekannte Werkstattantwort");
        }
    }

    /** Read a required boolean without coercion.
     * @param body approved release
     * @param name field
     * @return exact flag
     * @throws IllegalArgumentException on an absent or mistyped field */
    static boolean flag(Struct body,String name) {
        var value=body.getFieldsMap().get(name);
        if (value==null || !value.hasBoolValue()) throw new IllegalArgumentException("Werkstattstatus fehlt");
        return value.getBoolValue();
    }
}
