package org.jadv.client.workspace;

import java.awt.Graphics2D;
import java.util.Map;
import org.jadv.client.career.CareerTools;
import org.jadv.client.combat.CombatTools;
import org.jadv.client.quest.RewardsPanel;
import org.jadv.client.quest.StoryPanel;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.social.SocialTools;
import org.jadv.client.trade.CartPanel;
import org.jadv.client.trade.ExchangePanel;
import org.jadv.client.workspace.tools.ScrollableToolForm;
import org.jadv.client.trade.WorkshopPanel;
import org.jadv.client.workspace.PlayerActions;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolForm;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.Vocation;
import org.lwjgl.sdl.SDL_Event;

import static org.jadv.client.workspace.tools.Tools.Tool.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** One keyboard and native input context shared across all text-capable game tools. */
public final class VisitForms {
    /** Group grants and private chat for this character. */
    final SocialTools social;
    /** Actions and event history owned by this visit. */
    @lombok.Getter
    private final CombatTools combat;
    /** Personal attribute advancement and training. */
    @lombok.Getter
    private final CareerTools career;
    /** Personal rewards and offers for the selected character. */
    final RewardsPanel rewards;
    /** Private merchant and player transactions, scoped to this visit. */
    @lombok.Getter
    private final CartPanel cart;
    /** Shared offers and one player's own available items. */
    @lombok.Getter
    private final ExchangePanel exchange;
    /** Personal recipe and gathering controls. */
    @lombok.Getter
    private final WorkshopPanel workshop;
    /** Current account owner of the private story projections. */
    private final AccountSession session;
    /** All four private story views share the same admitted request slot. */
    @lombok.Getter
    private final Map<Tool, StoryPanel> story;
    /** Whether the conversation tab was the active one on the last tick. */
    private boolean conversation;
    /** Forms keyed by the layout tab, independent of dock position. */
    private final Map<Tool, ToolForm> forms;
    /** Native SDL window, zero in editor tests. */
    private final long window;
    /** Current recipient of committed and provisional text. */
    private EntryField editor;
    /** Panel receiving selection or skill drag until release. */
    private Tool selection;

    /** Attach a new set of forms for one character.
     * @param session authenticated owner
     * @param window native handle or zero in tests
     * @param vocation confirmed character class
     */
    public VisitForms(AccountSession session, long window, Vocation vocation) {
        this.window = window;
        this.session = session;
        social = new SocialTools(session);
        combat = new CombatTools(session);
        cart = new CartPanel(session);
        exchange = new ExchangePanel(session);
        workshop = new WorkshopPanel(session);
        rewards = new RewardsPanel(session);
        career = new CareerTools(session, vocation);
        story = Map.of(STORY, new StoryPanel(session, STORY), JOURNAL, new StoryPanel(session, JOURNAL),
                FACTIONS, new StoryPanel(session, FACTIONS), PINS, new StoryPanel(session, PINS));
        var tabs = new java.util.EnumMap<Tool, ToolForm>(Tool.class);
        tabs.putAll(Map.of(CHAT, social.getChat(), GROUP, social.getGroup(), SKILLS, combat.getSkills(), EVENTS, combat.getBattle(),
                MARKET, cart, EXCHANGE, exchange, CAREER, career.getPanel(), LOOT, rewards, WORKSHOP, workshop));
        tabs.putAll(story);
        forms = Map.copyOf(tabs);
    }

    /** Test for a tool whose text shortcuts take priority over world commands.
     * @param tool current tab or null
     * @return whether the focused tab has its own form
     */
    static boolean handles(Tool tool) {
        return SocialTools.handles(tool) || tool == EVENTS || tool == SKILLS || tool == CAREER || tool == LOOT
                || tool == MARKET || tool == EXCHANGE || tool == WORKSHOP || StoryPanel.handles(tool);
    }

    /** Start a group invitation from a personal observation.
     * @param observed personally selected player
     */
    void suggest(Actor observed) {
        blur();
        social.suggest(observed);
        sync();
    }

    /** Refresh each tool and resolve the native focus after any changes of authority.
     * @param desk current layout
     * @param actions current commands
     * @param now monotonic display time in nanoseconds
     * @return whether to repaint
     */
    public boolean update(Desk desk, PlayerActions actions, long now) {
        boolean changed = social.update(desk.getTools(), actions::message, now);
        changed |= career.update(desk.getTools(), actions::message, now);
        changed |= combat.update(desk.getTools(), actions, now);
        changed |= rewards.update(now, desk.active(LOOT), desk.getTools().groups().stream().anyMatch(group -> group.tabs().contains(LOOT)));
        if (desk.active(EXCHANGE)) exchange.poll(now);
        changed |= cart.update();
        changed |= exchange.update();
        changed |= workshop.update(now);
        boolean speaking = desk.active(STORY);
        var currentStory = session.story();
        if (conversation && !speaking && currentStory != null) currentStory.dismiss();
        conversation = speaking;
        session.pollStory(now, desk.active(JOURNAL) || desk.active(FACTIONS) || desk.active(PINS));
        for (var panel : story.values()) changed |= panel.update();
        sync();
        return changed;
    }

    /** Release pointer capture and all personal controls before the next projection. */
    void withdraw() {
        blur();
        social.withdraw();
        combat.withdraw();
        career.withdraw();
        rewards.clear();
        cart.withdraw();
        exchange.withdraw();
        workshop.withdraw();
        story.values().forEach(StoryPanel::withdraw);
    }

    /** Revoke any previous field before activating the next one. */
    private void sync() {
        EntryField next = null;
        for (var form : forms.values()) {
            if (form.field() != null) {
                next = form.field();
                break;
            }
        }
        if (next == editor) return;
        if (editor != null) editor.focus(window, false);
        editor = next;
        if (editor != null) editor.focus(window, true);
    }

    /** End text focus, including an unfinished composition and pointer capture. */
    public void blur() {
        forms.values().forEach(ToolForm::blur);
        combat.cancel();
        selection = null;
        sync();
    }

    /** Check whether application-wide shortcuts must wait.
     * @return whether text currently owns the keyboard
     */
    public boolean editing() { return editor != null; }

    /** Dispatch a committed or provisional SDL event only to the active editor.
     * @param event native text event
     */
    void input(SDL_Event event) {
        if (editor == null) return;
        if (event.type() == SDL_EVENT_TEXT_INPUT) editor.text(event.text().textString());
        else editor.editing(event.edit().textString());
    }

    /** Dispatch keyboard input inside the focused panel.
     * @param tool focused tab
     * @param key native key code
     * @param mods native modifiers
     * @param repeat native repeat
     * @return false to navigate away from this tool
     */
    boolean key(Tool tool, int key, int mods, boolean repeat) {
        boolean composing = editor != null && editor.composing();
        if (!composing && key == SDLK_TAB && (mods & SDL_KMOD_CTRL) != 0) {
            blur();
            return false;
        }
        if (suspended(tool) && editor == null) return true;
        boolean consumed = forms.get(tool).key(key, mods, repeat);
        sync();
        if (!consumed && !editing() && key == SDLK_ESCAPE) {
            blur();
            return false;
        }
        return true;
    }

    /** Check whether the painted form can acquire focus.
     * @param tool focused tab under the pointer
     * @return whether its controls are temporarily hidden during response handover
     */
    boolean suspended(Tool tool) { return tool == GROUP && social.isReplacing(); }

    /** Select a row or place a caret using the same geometry that was painted.
     * @param tool clicked tab
     * @param body area below the title
     * @param x design column
     * @param y design row
     */
    void click(Tool tool, Box body, int x, int y) {
        selection = null;
        forms.forEach((tab, form) -> {
            if (tab != tool) form.blur();
        });
        if (tool == SKILLS) combat.press();
        forms.get(tool).click(body, x, y);
        sync();
        if (editing() || tool == SKILLS || forms.get(tool) instanceof ScrollableToolForm) selection = tool;
        if (editing()) {
            forms.get(tool).press(body, x);
        }
    }

    /** Consume a selection drag even when it leaves the tool.
     * @param desk current layout
     * @param x design column
     * @return whether this motion belongs to the text selection
     */
    boolean drag(Desk desk, int x) {
        if (selection == null) return false;
        if (!desk.active(selection)) {
            blur();
            return true;
        }
        var body = desk.group(selection).body();
        forms.get(selection).drag(body, x);
        return true;
    }

    /** Finish a pointer selection only over its original skill panel.
     * @param desk current workspace
     * @param over frontmost body or null
     * @param x design column
     * @param y design row
     * @return whether the press originated in a form
     */
    boolean release(Desk desk, Tool over, int x, int y) {
        var original = selection;
        selection = null;
        if (original == SKILLS) {
            if (over == SKILLS && desk.active(SKILLS)) combat.release(desk.group(SKILLS).body(), x, y);
            else combat.cancel();
        } else if (original != null && forms.get(original) instanceof ScrollableToolForm form) {
            form.release(over == original && desk.active(original) ? desk.group(original).body() : null, x, y);
        }
        return original != null;
    }

    /** Scroll a visible list without moving the camera.
     * @param tool tool under the pointer
     * @param direction signed line change
     */
    void scroll(Tool tool, int direction) {
        forms.get(tool).scroll(direction);
        sync();
    }

    /** Draw a tool within the existing clip.
     * @param g clipped drawing surface
     * @param tool visible form tab
     * @param body area below title
     */
    void draw(Graphics2D g, Tool tool, Box body) {
        if (suspended(tool)) return;
        forms.get(tool).draw(g, body);
    }

}
