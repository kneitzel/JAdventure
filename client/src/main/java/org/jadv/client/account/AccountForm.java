package org.jadv.client.account;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.util.List;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.EntryField;

/** Ordered keyboard targets share their bounds with the account overlay and pointer. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public enum AccountForm {
    /** Server origin. */
    SERVER("Serveradresse", 134, 354),
    /** Cycle through validated addresses. */
    RECENT("Letzte", 134, 84),
    /** Private account identifier. */
    NAME("Benutzername", 212, 448),
    /** Initial or current secret. */
    PASSWORD("Passwort", 290, 448),
    /** Open an existing account. */
    SIGN_IN("Anmelden", 358, 448),
    /** Explicit registration only. */
    REGISTER("Neues Konto erstellen", 412, 448),
    /** Return to the game menu. */
    HOME("Zurück", 466, 448),
    /** Request a fresh list. */
    HEROES("Spielfiguren", 134, 448),
    /** Confirm existing secret. */
    CURRENT("Aktuelles Passwort", 232, 448),
    /** Desired replacement. */
    NEXT("Neues Passwort   ·   12 bis 256 Zeichen", 310, 448),
    /** Submit one change. */
    CHANGE("Passwort ändern", 378, 448),
    /** End the current session. */
    LOGOUT("Abmelden", 432, 448),
    /** Decline the offer or abort an attempt. */
    CANCEL("Abbrechen", 326, 448),
    /** Approve the fare shown for the original trip. */
    TRAVEL("Reise bestätigen", 392, 448),
    /** Agree to replacing an active connection. */
    TAKEOVER("Sitzung übernehmen", 380, 448),
    /** Browse the preceding character. */
    PREVIOUS("‹    Zurückblättern", 210, 218),
    /** Browse the next character. */
    FORWARD("Weiterblättern    ›", 210, 218),
    /** Confirm this identity at the server without entering the world. */
    CHOOSE("Figur auswählen", 264, 448),
    /** Enter the world with the confirmed selection. */
    JOIN("Welt betreten", 264, 448),
    /** Inspect permanent training before admission. */
    TRAIN("Klasse wählen", 264, 448),
    /** Confirm class adoption together with admission. */
    ADOPT("Dauerhaft wählen und eintreten", 426, 448),
    /** Request a deletion challenge. */
    REMOVE("Figur löschen …", 318, 448),
    /** Start a draft. */
    NEW("Neue Figur", 372, 448),
    /** Reload the authorised list. */
    REFRESH("Liste aktualisieren", 426, 448),
    /** Return from the authorised list. */
    BACK("Zum Konto", 480, 448),
    /** Editable creation name. */
    PUBLIC_NAME("Öffentlicher Name   ·   1 bis 32 Zeichen", 181, 448),
    /** Cycle through the classes. */
    CLASS("Klasse", 242, 448),
    /** Cycle through the playable appearances on the creation screen. */
    FORM("Gestalt", 286, 448),
    /** Commit the permanent appearance and class. */
    CREATE("Figur erstellen", 426, 448),
    /** Discard draft. */
    DISCARD("Abbrechen", 480, 448),
    /** Withdraw a deletion request. */
    KEEP("Abbrechen", 317, 448),
    /** Confirm deletion of the exact displayed character. */
    DELETE("Endgültig löschen", 376, 448),
    /** Select a single clothing region. */
    REGION("Bereich", 415, 185),
    /** Change only the selected region. */
    STYLE("Stil", 415, 185),
    /** Try a complete set. */
    SUIT("Anzug", 465, 185),
    /** Try a hand or armour combination. */
    GEAR("Ausrüstung", 465, 185),
    /** Change preview colour. */
    COLOR("Farbe", 515, 185),
    /** Change preview build. */
    BODY("Körper", 515, 185),
    /** Change preview gait. */
    GAIT("Gangart", 565, 185),
    /** Change preview action. */
    POSE("Pose", 565, 185),
    /** Compare confirmed base-grade labels and preview ornaments for the two probe items. */
    QUALITY("Qualität", 613, 380);

    /** Design width including the gradient. */
    public static final int WIDTH = 730;
    /** Shared vertical extent. */
    public static final int HEIGHT = 660;
    /** Caption. */
    final String label;
    /** Top in design units. */
    @lombok.Getter
    private final int top;
    /** Hit area width. */
    private final int width;
    /** Highlight on dark backgrounds. */
    static final Color GOLD = new Color(0xffcd79);
    /** Idle text. */
    static final Color CREAM = new Color(0xfff6df);
    /** Button background. */
    private static final Color INK = new Color(0x102e32);

    /** Visible controls, title and return action change as a unit.
     * @param title local heading
     * @param escape action to perform on Escape
     * @param controls targets in keyboard order
     */
    public record Screen(String title, AccountForm escape, List<AccountForm> controls) {}

    /** Create the ordered controls for one server state.
     * @param page current session
     * @param mandatory password replacement required
     * @param recent whether any address has been remembered
     * @return visible controls in keyboard order
     * @throws IllegalArgumentException for a roster or world, handled by {@link CharacterPicker#screen()}
     *     and {@link VisitPanel}
     */
    static Screen screen(AccountSession.Page page, boolean mandatory, boolean recent) {
        return switch (page) {
            case ENTRY -> new Screen("Kontoabenteuer", HOME,
                    recent ? List.of(SERVER, NAME, PASSWORD, SIGN_IN, REGISTER, HOME, RECENT)
                            : List.of(SERVER, NAME, PASSWORD, SIGN_IN, REGISTER, HOME));
            case ACCOUNT -> mandatory
                    ? new Screen("Passwort erforderlich", LOGOUT, List.of(CURRENT, NEXT, CHANGE, LOGOUT))
                    : new Screen("Mein Konto", LOGOUT, List.of(HEROES, CURRENT, NEXT, CHANGE, LOGOUT));
            case WORLD -> throw new IllegalArgumentException("Aufenthalt fehlt");
            case FARE -> new Screen("Reise bestätigen", CANCEL, List.of(CANCEL, TRAVEL));
            case OFFER -> new Screen("Bereits angemeldet", CANCEL, List.of(CANCEL, TAKEOVER));
            case BUSY -> new Screen("Bitte warten", CANCEL, List.of(CANCEL));
            case RECOVERING -> new Screen("Wiederanschluss", CANCEL, List.of(CANCEL));
            case ROSTER -> throw new IllegalArgumentException("Figurenliste fehlt");
        };
    }

    /** Locate the horizontal origin.
     * @return start column */
    int left() {
        return switch (this) {
            case RECENT -> 424;
            case FORWARD -> 290;
            case COLOR, GAIT, REGION, SUIT, QUALITY -> 574;
            case BODY, POSE, STYLE, GEAR -> 769;
            default -> 60;
        };
    }

    /** Test one control, excluding gaps.
     * @param x design column
     * @param y design row
     * @param history show the history button
     * @return whether the point hits this control
     */
    boolean hit(int x, int y, boolean history) {
        return x >= left() && x < left() + span(history) && y >= top && y < top + 40;
    }

    /** Fit the history button beside the server field.
     * @param history show the history button
     * @return visible width
     */
    private int span(boolean history) {
        return this == SERVER && !history ? 448 : width;
    }

    /** Paint one field or action.
     * @param g overlay context
     * @param field optional editor
     * @param caption current field title or action label
     * @param focused current keyboard target
     * @param history show the additional history button beside the server
     */
    void draw(Graphics2D g, EntryField field, String caption, boolean focused, boolean history) {
        int x = left();
        int w = span(history);
        if (field != null) {
            String title = this == PASSWORD ? "Passwort   ·   ab 12 Zeichen bei Registrierung" : label;
            text(g, title, x, top - 9, 16, CREAM);
        }
        g.setColor(field != null ? CREAM : focused ? GOLD : INK);
        g.fillRoundRect(x, top, w, 40, 12, 12);
        g.setStroke(new BasicStroke(focused ? 3f : 1f));
        g.setColor(focused ? GOLD : new Color(0x85aca2));
        g.drawRoundRect(x, top, w, 40, 12, 12);
        if (field == null) {
            text(g, caption, x + 14, top + 27, width < 200 ? 16 : 18, focused ? INK : CREAM);
        } else {
            field.draw(g, x, top, w, 40);
        }
    }

    /** Paint headings, helpful context and the response. No raw network text is expected.
     * @param g drawing context
     * @param title heading of the active form
     * @param session current server state
     * @param message sanitised status
     */
    static void background(Graphics2D g, String title, AccountSession session, String message) {
        g.setPaint(new GradientPaint(500, 0, new Color(6, 32, 38, 244), WIDTH, 0, new Color(6, 32, 38, 0)));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        text(g, "J A D V E N T U R E     /     K O N T O", 60, 42, 14, GOLD);
        g.setFont(new Font(Font.SERIF, Font.BOLD, 36));
        g.setColor(CREAM);
        g.drawString(title, 58, 88);
        switch (session.page()) {
            case OFFER -> {
                text(g, "Dein Konto ist in einem anderen Fenster aktiv.", 60, 185, 18, CREAM);
                text(g, "Die Übernahme beendet dort die Steuerung.", 60, 218, 18, GOLD);
            }
            case ACCOUNT -> {
                if (session.mandatory()) text(g, "Ersetze zuerst dein Einmalpasswort.", 60, 156, 18, GOLD);
            }
            default -> { }
        }
        message(g, message, 548, 448);
        text(g, "Tab   Weiter       Enter   Bestätigen       Esc   Zurück", 60, 628, 14, CREAM);
    }

    /** Fit the complete name on the current panel.
     * @param g drawing context
     * @param name public character name
     * @param y baseline
     * @param width maximum display width
     */
    static void heading(Graphics2D g, String name, int y, int width) {
        var line = (Graphics2D) g.create();
        try {
            line.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 24));
            line.setColor(CREAM);
            line.translate(60, y);
            line.scale(Math.min(1, (double) width / Math.max(1, line.getFontMetrics().stringWidth(name))), 1);
            line.drawString(name, 0, 0);
        } finally {
            line.dispose();
        }
    }

    /** Wrap local feedback in the available status area.
     * @param g drawing context
     * @param message sanitised feedback
     * @param y first baseline
     * @param width available line length
     */
    static void message(Graphics2D g, String message, int y, int width) {
        String line = "";
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 16));
        for (String word : message.split(" ")) {
            if (g.getFontMetrics().stringWidth(line + word) > width) {
                text(g, line, 60, y, 16, GOLD);
                y += 21;
                line = "";
            }
            line += word + " ";
        }
        text(g, line, 60, y, 16, GOLD);
    }

    /** Paint a caption.
     * @param g drawing context
     * @param caption display text
     * @param x left edge
     * @param y baseline
     * @param size font height
     * @param color ink
     */
    static void text(Graphics2D g, String caption, int x, int y, int size, Color color) {
        g.setFont(new Font(Font.SANS_SERIF, size >= 18 ? Font.BOLD : Font.PLAIN, size));
        g.setColor(color);
        g.drawString(caption, x, y);
    }
}
