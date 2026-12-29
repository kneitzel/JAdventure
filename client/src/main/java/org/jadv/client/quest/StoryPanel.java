package org.jadv.client.quest;

import com.google.protobuf.Struct;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.client.inventory.ItemComparisonView;
import org.jadv.client.session.VisitStory;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.ScrollableToolForm;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.protocol.model.ItemGrade;

import static org.jadv.protocol.extension.Wizard.*;

/** Scrollable controls for one view of the current character's story. */
public final class StoryPanel extends ScrollableToolForm {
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
    public StoryPanel(AccountSession session, Tool tool) {
        this.session = session;
        this.tool = tool;
    }

    /** Test for a story tool without exposing personal data outside account play.
     * @param tool candidate tab or null
     * @return whether the tools share the story controller
     */
    public static boolean handles(Tool tool) {
        return tool == Tool.STORY || tool == Tool.JOURNAL || tool == Tool.FACTIONS || tool == Tool.PINS;
    }

    /** Discard all rows and actions when the visit no longer owns them. */
    public void withdraw() {
        warning = "";
        commands.clear();
        blur();
        show(List.of());
    }

    /** Rebuild rows from only the current authenticated release.
     * @return whether the renderer needs a repaint
     */
    public boolean update() {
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
                if (story.pinned(chapter)) view.add(detail(text(chapter, chapter.containsFields("pinLabel") ? "pinLabel" : "label")));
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
            var menu=story.conversationMenu();
            add(view,"cook".equals(text(menu,"action"))?"Mit dem Koch sprechen":"Mit dem Bauern sprechen","open","",menu);
            if (story.preparingOffer()) view.add(button("Abbrechen", "dismiss", ""));
            return;
        }
        String key = text(offer, "key");
        if (offer.containsFields("greeting")) view.add(detail(text(offer,"greeting")));
        view.add(button("Gespräch schließen", "dismiss", key));
        if ("menu".equals(text(offer, "state"))) {
            for (var row : rows(offer, "rows")) {
                String choice = text(row, "id");
                add(view, text(row, "label"), "preview", key + "/" + choice,
                        story.offerCommand("preview",key,choice));
            }
        } else {
            if (offer.containsFields("rewardItems")) for (var reward:rows(offer,"rewardItems")) {
                var quality=reward.getFieldsOrDefault("quality",com.google.protobuf.Value.getDefaultInstance());
                var grade=quality.hasNumberValue()?ItemGrade.listed((int)quality.getNumberValue()):null;
                view.add(detail("Belohnung · "+index(reward,"count")+" × "+text(reward,"label"),grade));
                var comparison=ItemComparisonView.read(reward);
                if (comparison!=null) {
                    view.add(notice(comparison.summary().label(),comparison.summary().ink()));
                    comparison.details().forEach(line->view.add(notice(line.label(),line.ink())));
                }
            }
            add(view,"Wahl bestätigen","confirm",key,story.offerCommand("confirm",key,null));
        }
    }

    /** Present current chapters and bounded page controls.
     * @param view current rows
     * @param story current pin state
     * @param book validated page
     */
    private void journal(List<Row> view, VisitStory story, Struct book) {
        var abandonment=story.abandonment();
        if (abandonment!=null) {
            String run=text(abandonment,"run"), key=text(abandonment,"key");
            view.add(detail(text(abandonment,"message")));
            view.add(button("Auftrag behalten","dismiss-abort",run));
            add(view,"Abbruch bestätigen","confirm-abort",key,data("action","quest","mode","confirm","run",run,"key",key));
        }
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
        if (book.containsFields("questItems")) {
            var items=rows(book,"questItems");
            if (!items.isEmpty()) view.add(detail("Questgegenstände"));
            for (var item:items) view.add(detail(text(item,"name")+" · "+index(item,"units")+" / "+index(item,"required")));
        }
        for (var chapter : rows(book, "chapters")) {
            String run = text(chapter, "run"), phase = text(chapter, "phase"), id = text(chapter, "story");
            view.add(detail(text(chapter, "label")));
            if (phase.equals("closed")) continue;
            if (abandonment==null && chapter.getFieldsOrDefault("abandon",com.google.protobuf.Value.getDefaultInstance()).getBoolValue())
                add(view,"Abbruch prüfen","preview-abort",run,data("action","quest","mode","preview","run",run));
            if (phase.equals("flower-ready") && book.containsFields("flowerWalk"))
                add(view,"Blumenweg abschließen","finish-flower-walk",run,
                        data("action","journal","page",page,"mode","finish-flower-walk","key",run));
            boolean pinned = story.pinned(chapter);
            String caption = pinned ? "Anheftung lösen" : "Ziel anheften";
            if (chapter.containsFields("pinned")) add(view, caption, "pin", run,
                    data("action", "journal", "mode", "pin", "page", page, "key", run, "pinned", !pinned));
            else view.add(button(caption, "pin", run));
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
    @Override public void activate(Control control) {
        var story = session.story();
        if (story == null) return;
        warning = "";
        if (control.action().equals("dismiss")) story.dismiss();
        else if (control.action().equals("dismiss-abort")) story.dismissAbort();
        else if (control.action().equals("pin") && !commands.containsKey(control)) story.pin(control.key());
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
