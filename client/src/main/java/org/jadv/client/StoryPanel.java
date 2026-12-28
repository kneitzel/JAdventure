package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.client.Tools.Tool;

import static org.jadv.protocol.Wizard.*;

/** Scrollable controls for one view of the current character's story. */
final class StoryPanel extends TradeForm {
    /** Character authority for every dispatched action. */
    private final AccountSession session;
    /** Conversation, journal, factions or pinned objectives. */
    private final Tool tool;
    /** Requests bound to the exact rows currently painted. */
    private final Map<Control, Struct> commands = new HashMap<>();
    /** One local refusal until a new explicit gesture. */
    private String warning = "";

    /** Create a story tool for each independently dockable view.
     * @param session controlling account visit
     * @param tool selected story presentation
     */
    StoryPanel(AccountSession session, Tool tool) {
        this.session = session;
        this.tool = tool;
    }

    /** Test for a story tool without exposing personal data outside account play.
     * @param tool candidate tab or null
     * @return whether the tools share the story controller
     */
    static boolean handles(Tool tool) {
        return tool == Tool.STORY || tool == Tool.JOURNAL || tool == Tool.FACTIONS || tool == Tool.PINS;
    }

    /** Discard all rows and actions when the visit no longer owns them. */
    void withdraw() {
        warning = "";
        commands.clear();
        blur();
        show(List.of());
    }

    /** Rebuild rows from only the current authenticated release.
     * @return whether the renderer needs a repaint
     */
    boolean update() {
        var story = session.story();
        commands.clear();
        if (story == null) return show(List.of());
        var view = new ArrayList<Row>();
        var book = story.book();
        boolean conversation = tool == Tool.STORY;
        String status = conversation ? story.dialogueStatus() : story.journalStatus();
        if (!status.isEmpty() && tool != Tool.PINS) view.add(detail(status));
        if (!warning.isEmpty()) view.add(detail(warning));
        if (tool != Tool.PINS && story.receipt() != null) {
            var lookup = story.receipt();
            String key = lookup.containsFields("key") ? text(lookup, "key") : text(lookup, "id");
            add(view, "Beleg prüfen", "receipt", key, lookup);
        }
        if (conversation) conversation(view, story);
        else if (tool == Tool.PINS && book != null) {
            for (var chapter : rows(book, "chapters"))
                if (story.pinned(text(chapter, "run"))) view.add(detail(text(chapter, "label")));
            if (view.isEmpty()) view.add(detail("Aufgaben im Journal anheften."));
        } else if (tool != Tool.PINS) {
            page(view, "Aktualisieren", book == null ? 0 : index(book, "page"));
            if (book != null) {
                if (tool == Tool.JOURNAL) journal(view, story, book);
                else factions(view, book);
            }
        }
        return show(view);
    }

    /** Keep preview, confirmation and cancellation separate.
     * @param view current rows
     * @param story current visit controller
     */
    private void conversation(List<Row> view, VisitStory story) {
        var offer = story.offer();
        if (offer == null) {
            add(view, "Mit dem Bauern sprechen", "open", "", data("action", "farmer", "mode", "menu"));
            if (story.preparingOffer()) view.add(button("Abbrechen", "dismiss", ""));
            return;
        }
        String key = text(offer, "key");
        view.add(button("Abbrechen", "dismiss", key));
        if ("menu".equals(text(offer, "state"))) {
            for (var row : rows(offer, "rows")) {
                String choice = text(row, "id");
                add(view, text(row, "label"), "preview", key + "/" + choice,
                        data("action", "farmer", "mode", "preview", "id", choice, "key", key));
            }
        } else add(view, "Wahl bestätigen", "confirm", key, data("action", "farmer", "mode", "confirm", "key", key));
    }

    /** Present current chapters and bounded page controls.
     * @param view current rows
     * @param story current pin state
     * @param book validated page
     */
    private void journal(List<Row> view, VisitStory story, Struct book) {
        add(view, "Heilplatz beim Bauern nutzen", "heal", "", data("action", "healer"));
        if (book.containsFields("next")) add(view, text(book, "title") + " annehmen", "adventure",
                text(book, "next"), delivery(text(book, "next"), "adventure", ""));
        if (text(book, "daily").equals("yes")) add(view, "Tagesauftrag annehmen", "daily", "eicheln", delivery("eicheln", "daily", ""));
        int page = index(book, "page");
        if (book.getFieldsOrDefault("flowerWalk",com.google.protobuf.Value.getDefaultInstance()).getBoolValue())
            add(view,"Blumenweg annehmen","accept-flower-walk","blumenweg",data("action","journal","page",page,
                    "mode","accept-flower-walk"));
        if (book.containsFields("milestones")) for (var stage:rows(book,"milestones")) {
            boolean done=stage.getFieldsOrThrow("done").getBoolValue();
            view.add(detail((done?"Erreicht · ":"Etappenziel · ")+text(stage,"title")));
            String object=text(stage,"use");
            if (!object.isEmpty()) add(view,"Etappenobjekt benutzen","stage-use",text(stage,"id"),
                    data("action","journal","page",page,"mode","stage-use","key",object));
        }
        if (page > 0) page(view, "Vorherige Seite", page - 1);
        if (page < Integer.MAX_VALUE && book.getFieldsOrThrow("more").getBoolValue()) page(view, "Nächste Seite", page + 1);
        for (var chapter : rows(book, "chapters")) {
            String run = text(chapter, "run"), phase = text(chapter, "phase"), id = text(chapter, "story");
            view.add(detail(text(chapter, "label")));
            if (phase.equals("closed")) continue;
            if (phase.equals("flower-ready") && book.containsFields("flowerWalk"))
                add(view,"Blumenweg abschließen","finish-flower-walk",run,
                        data("action","journal","page",page,"mode","finish-flower-walk","key",run));
            view.add(button(story.pinned(run) ? "Anheftung lösen" : "Ziel anheften", "pin", run));
            if (!chapter.containsFields("revision")) continue;
            String revision = text(chapter, "revision");
            for (String mode : VisitStory.deliveryModes(phase).stream().sorted().toList()) {
                String title = switch (mode) {
                    case "gather" -> "Eichel sammeln";
                    case "deliver" -> phase.equals("smith") ? "Brief übergeben" : "Passende Eicheln abgeben";
                    case "help" -> "Hilfe holen";
                    case "return" -> "Heimkehr melden";
                    case "coins" -> index(chapter, "coins") + " Kupfer wählen";
                    case "potion" -> "Heiltrank wählen";
                    default -> throw new IllegalStateException("Unbekannte Aufgabe");
                };
                var order = delivery(id, mode, run).toBuilder()
                        .putAllFields(data("revision", revision).getFieldsMap()).build();
                add(view, title, mode, run + "/" + revision, order);
            }
        }
    }

    /** Show public standing scales and remedies applicable to this character.
     * @param view current rows
     * @param book approved personal reputation projection
     */
    private void factions(List<Row> view, Struct book) {
        view.add(detail(text(book, "factions")));
        for (var warrant : rows(book, "warrants")) {
            String id = text(warrant, "id"), label = text(warrant, "label");
            add(view, "50 Kupfer zahlen · " + label, "coins", id, data("action", "mediate", "mode", "coins", "id", id));
            add(view, "Tagesabschluss einsetzen · " + label, "deed", id, data("action", "mediate", "mode", "deed", "id", id));
        }
    }

    /** Build the proposed delivery without assigning a reusable approval key before selection.
     * @param story selected public story
     * @param mode explicitly chosen action
     * @param run original run or empty on acceptance
     * @return eligible journal command
     */
    private static Struct delivery(String story, String mode, String run) {
        return data("action", "delivery", "mode", mode, "run", run, "story", story);
    }

    /** Add one navigation control for an exact private page.
     * @param view current rows
     * @param caption readable page control
     * @param page zero-based page
     */
    private void page(List<Row> view, String caption, int page) {
        add(view, caption, caption.equals("Aktualisieren") ? "refresh" : "page", Integer.toString(page),
                data("action", "journal", "page", page));
    }

    /** Bind a painted action to its immutable request.
     * @param view current rows
     * @param caption button text
     * @param action visible operation
     * @param key exact selected row identity
     * @param order eligible request
     */
    private void add(List<Row> view, String caption, String action, String key, Struct order) {
        var row = button(caption, action, key);
        view.add(row);
        commands.put(row.control(), order);
    }

    /** Activate only the current exact row on a complete pointer or keyboard gesture.
     * @param control previously painted control
     */
    @Override void activate(Control control) {
        var story = session.story();
        if (story == null) return;
        warning = "";
        if (control.action().equals("dismiss")) story.dismiss();
        else if (control.action().equals("pin")) story.pin(control.key());
        else {
            var order = commands.get(control);
            if (order != null) {
                if (text(order,"action").equals("delivery") || control.action().equals("accept-flower-walk")) order = order.toBuilder().putAllFields(
                        data("key", UUID.randomUUID().toString()).getFieldsMap()).build();
                if (!session.story(order)) warning = "Auftrag nicht bereit. Ansicht und Kontakt prüfen.";
            }
        }
        update();
    }
}
