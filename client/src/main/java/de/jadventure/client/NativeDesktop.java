package de.jadventure.client;

import com.jme3.asset.AssetManager;
import com.jme3.font.BitmapFont;
import com.jme3.font.BitmapText;
import com.jme3.material.Material;
import com.jme3.material.RenderState.BlendMode;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.shape.Quad;
import de.jadventure.client.DesktopCombatPresentation.Filter;
import de.jadventure.client.DesktopCombatPresentation.Row;
import de.jadventure.client.DesktopInventoryState.PendingLoss;
import de.jadventure.client.DesktopInventoryState.Selection;
import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.client.DesktopPreferences.Dock;
import de.jadventure.client.DesktopPreferences.Panel;
import de.jadventure.client.DesktopPreferences.Profile;
import de.jadventure.client.DesktopPreferences.Shortcut;
import de.jadventure.client.DesktopPreferences.Tool;
import de.jadventure.client.DesktopSocialState.Channel;
import de.jadventure.client.view.FigureModel;
import de.jadventure.client.view.PersonalViewState.Terrain;
import de.jadventure.facade.game.client.protocol.CareerPreview;
import de.jadventure.facade.game.client.protocol.CareerState;
import de.jadventure.facade.game.client.protocol.CarryingState;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.PersonalEffect;
import de.jadventure.facade.game.client.protocol.HeldPiece;
import de.jadventure.facade.game.client.protocol.Hero;
import de.jadventure.facade.game.client.protocol.CraftExchange;
import de.jadventure.facade.game.client.protocol.LootEntry;
import de.jadventure.facade.game.client.protocol.MarketSelection;
import de.jadventure.facade.game.client.protocol.SwapExchange;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.QuestGuide;
import de.jadventure.facade.game.client.protocol.QuestLine;
import de.jadventure.facade.game.client.protocol.Race;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGround.Action;
import de.jadventure.facade.game.client.protocol.WizardGroundProposal;
import de.jadventure.facade.game.client.protocol.WizardGroundView;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.lwjgl.sdl.SDLKeyboard.SDL_StartTextInput;
import static org.lwjgl.sdl.SDLKeyboard.SDL_StopTextInput;
import static org.lwjgl.sdl.SDLKeycode.SDLK_1;
import static org.lwjgl.sdl.SDLKeycode.SDLK_2;
import static org.lwjgl.sdl.SDLKeycode.SDLK_A;
import static org.lwjgl.sdl.SDLKeycode.SDLK_C;
import static org.lwjgl.sdl.SDLKeycode.SDLK_BACKSPACE;
import static org.lwjgl.sdl.SDLKeycode.SDLK_DOWN;
import static org.lwjgl.sdl.SDLKeycode.SDLK_ESCAPE;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F1;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F2;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F3;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F4;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F5;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F6;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F7;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F8;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F9;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F10;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F11;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F12;
import static org.lwjgl.sdl.SDLKeycode.SDLK_G;
import static org.lwjgl.sdl.SDLKeycode.SDLK_HOME;
import static org.lwjgl.sdl.SDLKeycode.SDLK_LEFT;
import static org.lwjgl.sdl.SDLKeycode.SDLK_RETURN;
import static org.lwjgl.sdl.SDLKeycode.SDLK_R;
import static org.lwjgl.sdl.SDLKeycode.SDLK_RIGHT;
import static org.lwjgl.sdl.SDLKeycode.SDLK_SPACE;
import static org.lwjgl.sdl.SDLKeycode.SDLK_TAB;
import static org.lwjgl.sdl.SDLKeycode.SDLK_UP;

/**
 * Own the native SDL presentations and input routes for the local account desktop.
 *
 * <p>Construct this owner with the viewport, scene root, assets and initial mode.
 * Call {@link #update(float, Camera)} on the render thread. A frame advances the
 * account, computes a {@link DesktopLayout}, and draws or dispatches controls
 * against the resulting geometry. Persistent layout belongs to
 * {@link DesktopPreferences}. The authorized scene and world tools are coordinated
 * by {@link AccountDesktopView}.
 * The sign-in and roster path hands the confirmed visit off to the personal view.
 * Closing the desktop releases its local connections and rendering resources.</p>
 */
final class NativeDesktop implements AutoCloseable {
    /** Window and empty world background. */
    private static final ColorRGBA BACK = new ColorRGBA(.066f, .10f, .105f, 1);
    /** Sheet and panel fill. */
    private static final ColorRGBA PANEL = new ColorRGBA(.108f, .152f, .150f, 1);
    /** Secondary control fill. */
    private static final ColorRGBA CONTROL = new ColorRGBA(.17f, .223f, .218f, 1);
    /** Emphasis and active control fill. */
    private static final ColorRGBA ACCENT = new ColorRGBA(.70f, .72f, .47f, 1);
    /** Primary text. */
    private static final ColorRGBA INK = new ColorRGBA(.91f, .94f, .88f, 1);
    /** Secondary text. */
    private static final ColorRGBA MUTED = new ColorRGBA(.69f, .76f, .72f, 1);
    /** Maximum editable length in UTF-16 code units. */
    private static final int TEXT_LIMIT = 128;
    /** Maximum chat draft length in UTF-16 code units in the account payload. */
    private static final int CHAT_LIMIT = 1_000;
    /** Maximum exact character name length in the account payload. */
    private static final int NAME_LIMIT = 24;
    /** Height of a compact social input or button in design pixels. */
    private static final int SOCIAL_CONTROL = 25;
    /** Smallest group interior that fits two fully labeled invitation buttons. */
    private static final int GROUP_WIDTH = 150;
    /** Smallest chat interior that fits both channel and direct recipient controls. */
    private static final int CHAT_WIDTH = 148;
    /** Number of tool entries that fit above the options navigation row. */
    private static final int VIEW_TOOL_PAGE_SIZE = 12;
    /** Height of each exact piece row, including its location and released grade. */
    private static final int PIECE_ROW_HEIGHT = 37;
    /** Player-facing UTC date for deadlines and original booking times. */
    private static final DateTimeFormatter QUEST_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm 'UTC'", Locale.GERMAN)
            .withZone(ZoneOffset.UTC);

    /** Material owner of the native render app. */
    private final AssetManager assets;
    /** HUD root exclusive to this application. */
    private final Node overlay = new Node("native-desktop");
    /** Existing 3D world camera. */
    private final CameraRig camera;
    /** Authorized 3D scene parent. */
    private final Node worldRoot;
    /** Private minimap renderer with an independently cleared terrain cache. */
    private final PersonalExplorationMap explorationMap;
    /** Dedicated 3D preview viewport layered before the HUD. */
    private final ViewPort previewPort;
    /** Dedicated 3D character node. */
    private final Node previewRoot = new Node("character-preview");
    /** Window handle used only to start and stop SDL's text input. */
    private final long window;
    /** Local presentation-only settings key and tool storage. */
    private final DesktopPreferences preferences;
    /** Exact account protocol workflow. */
    private final DesktopAccount account;
    /** System glyph atlas generated locally in the current process. */
    private final BitmapFont font;
    /** Hit rectangles for the current layout. */
    private final List<Control> controls = new ArrayList<>();
    /** Current visible text input slots. */
    private final List<Field> listedFields = new ArrayList<>();
    /** SDL text input values, never serialized. */
    private final Map<Field, String> values = new EnumMap<>(Field.class);
    /** Drawer position derived from framebuffer and profile. */
    private DesktopLayout layout;
    /** Most recent visually relevant state used to skip unnecessary redraws. */
    private Drawing drawing;
    /** Focused input field or null. */
    private Field field;
    /** Selected tool when its pane has keyboard focus. */
    private Tool focusedTool;
    /** Last selected tab in each independent dock group for this visit. */
    private final Map<Dock, Tool> groupedTabs = new EnumMap<>(Dock.class);
    /** Active modal menu for managing personal tools. */
    private boolean viewMenu;
    /** Independent wizard camera selections and cursor, reset with the authorized overlay. */
    private final WizardGroundSelection wizardSelection = new WizardGroundSelection();
    /** Whether the previous update presented the authorized wizard window. */
    private boolean wizardWasOpen;
    /** Whether the operator requested the detailed view of the current original receipt. */
    private boolean wizardReceiptVisible;
    /** Last horizontal origin used to refresh the independently controlled camera. */
    private int wizardCameraX;
    /** Last vertical origin used to refresh the independently controlled camera. */
    private int wizardCameraY;
    /** Tool whose layout options are shown in the menu. */
    private Tool menuTool = Tool.INVENTAR;
    /** Page of the bounded tool selector. */
    private int viewToolPage;
    /** Row geometry already presented to the player. */
    private final List<PieceRow> pieceRows = new ArrayList<>();
    /** Drop targets already presented to the player. */
    private final List<DestinationHit> destinationHits = new ArrayList<>();
    /** Exact piece captured at mouse press. */
    private PiecePointer piecePointer;
    /** First visible inventory row. */
    private int carryOffset;
    /** First item in a paged view of the currently worn class equipment. */
    private int careerEquipmentOffset;
    /** Highlighted row available for keyboard selection. */
    private int carryCursor;
    /** Exact piece whose keyboard highlight should follow it through a reorder. */
    private String carryCursorPiece = "";
    /** Loss proposal rendered while the separate modal has focus. */
    private PendingLoss renderedLoss;
    /** Whether the player moved keyboard focus to the affirmative loss control. */
    private boolean lossConfirmFocused;
    /** Current destination in the keyboard and click selector. */
    private int destinationCursor;
    /** Current function key displayed by the shortcut editor. */
    private int shortcutSlot = 1;
    /** Current binding candidate displayed by the shortcut editor. */
    private int shortcutPiece;
    /** First rendered private rating. */
    private int ratingsOffset;
    /** First rendered active personal effect. */
    private int effectsOffset;
    /** Temporary pointer placement committed only on release. */
    private ToolDrag toolDrag;
    /** Current tool owner attached to each rendered control. */
    private Tool paintingTool;
    /** Current paint pass belongs to the modal view menu. */
    private boolean paintingMenu;
    /** Render order for overlapping docks, free tools and the modal. */
    private int paintLayer;
    /** Alpha for the current tool's panel and contents. */
    private float paintOpacity = 1;
    /** Account page from the previous render pass. */
    private DesktopAccount.Page previous;
    /** Preview creating a new roster entry, rather than browsing saved figures. */
    private boolean creating;
    /** Preview race selection when creating a figure. */
    private int nextRace;
    /** Preview body-form selection when creating a figure. */
    private int nextForm;
    /** Visually chosen (locally previewed) roster ID. The server confirms it on selection. */
    private String chosen = "";
    /** Race and body of the current preview model. */
    private Appearance previewed;
    /** Visually shown range within a currently large private carried list. */
    private int inventoryOffset;
    /** First visible equipped piece in the current equipment pane. */
    private int equipmentOffset;
    /** First visible offer or member in the confirmed group list. */
    private int groupOffset;
    /** Distance from the latest wrapped delivered chat line. */
    private int chatOffset;
    /** First visible row in each independently scrollable combat tool. */
    private final Map<Tool, Integer> combatOffsets = new EnumMap<>(Tool.class);
    /** Locally selected subset of the current visit's events. */
    private Filter combatFilter = Filter.ALL;
    /** Exact previously drawn target, used to reset its row offset on a replacement. */
    private long combatTargetReference;
    /** First visible row in each independently scrollable quest tool. */
    private final Map<Tool, Integer> questOffsets = new EnumMap<>(Tool.class);
    /** Exact journal run whose details are open, or null outside its detail sheet. */
    private String questDetails;
    /** Whether the original-receipt lookup sheet is open. */
    private boolean questLookup;
    /** Most recent order submitted through this window, available only to its original profile. */
    private QuestReceiptKey recentQuestReceipt;
    /** Most recent original attempted order for each tool and exact authenticated local character. */
    private final Map<TransactionReceiptKey, String> transactionReceipts = new java.util.HashMap<>();
    /** Exact last attempted collection remains private to its local account and character scope. */
    private final Map<Profile, DesktopLoot.Remembered> lootAttempts = new java.util.HashMap<>();
    /** First visible claim in the current bounded server page. */
    private int lootOffset;
    /** Explicit original receipt form, if selected. */
    private boolean transactionLookup;
    /** Scroll position among the current tool's exact authorized rows. */
    private int transactionOffset;
    /** Whether the market list is showing the owner's possible sales. */
    private boolean transactionSales;
    /** Whether the workshop form inspects a gathering site instead of a recipe. */
    private boolean transactionGather;
    /** Original IDs currently selected for the displayed revision of a direct exchange. */
    private final java.util.LinkedHashSet<String> swapSelection = new java.util.LinkedHashSet<>();
    /** Confirmed proposal revision whose local selected items represent the draft. */
    private long swapRevision;

    /** First dialogue choice or detail line in the open quest sheet. */
    private int questSheetOffset;
    /** Last scroll position for the sheet most recently painted. */
    private int questSheetLimit;
    /** Active world scene when this exact granted visit is shown. */
    private AccountDesktopView world;
    /** Whether normal return to the roster is waiting for the outstanding view poll. */
    private boolean leaving;
    /** Latest rendered projection time for the preview. */
    private float spin;
    /** Last local settings write outcome. */
    private String preferencesNotice = "";

    /**
     * Create the render thread's native account controller and attach the preview view.
     * @param assets packaged jME material loader
     * @param gui existing post-render GUI root
     * @param worldRoot gameplay scene root
     * @param render renderer used to layer the isolated 3D preview
     * @param camera existing V1 camera interaction
     * @param window SDL window handle
     * @param port initially selected local endpoint
     * @param file portable preferences path, outside game snapshots
     */
    NativeDesktop(AssetManager assets, Node gui, Node worldRoot, RenderManager render, CameraRig camera,
                  long window, int port, Path file) {
        this(assets, gui, worldRoot, render, camera, window, port, null, file);
    }

    /**
     * Set up native account tools for an ordinary or explicitly protected connection.
     * @param assets licensed application assets
     * @param gui screen overlay
     * @param worldRoot scene root
     * @param render render manager supplying the roster preview
     * @param camera current personal view camera
     * @param window native window handle
     * @param port initially selected local endpoint
     * @param tls fixed private TLS profile, if selected by the launcher
     * @param file portable preference path
     */
    NativeDesktop(AssetManager assets, Node gui, Node worldRoot, RenderManager render, CameraRig camera,
                  long window, int port, TlsAccountEndpoint tls, Path file) {
        this.assets = assets;
        this.camera = camera;
        this.worldRoot = worldRoot;
        explorationMap = new PersonalExplorationMap(assets);
        this.window = window;
        account = new DesktopAccount(port, tls);
        preferences = load(file);
        if (!account.secured()) {
            register(port);
        }
        values.put(Field.ADDRESS, address());
        gui.attachChild(overlay);
        previewPort = render.createMainView("roster-model", new Camera(1, 1));
        FigureModel.illuminate(previewRoot);
        previewPort.attachScene(previewRoot);
        previewPort.setClearFlags(true, true, true);
        previewPort.setBackgroundColor(new ColorRGBA(.15f, .223f, .211f, 1));
        previewPort.setEnabled(false);
        font = DesktopTypeface.create(assets);
    }

    /**
     * Read local preferences, using an in-memory arrangement if the file is invalid or cannot be read.
     * @param file developer-supplied isolated preference path
     * @return loaded or fresh preferences
     */
    private DesktopPreferences load(Path file) {
        try {
            return new DesktopPreferences(file);
        } catch (IOException | IllegalArgumentException badPreferences) {
            preferencesNotice = "Layoutdatei konnte nicht gelesen werden.";
            return new DesktopPreferences();
        }
    }

    /**
     * Save a newly negotiated endpoint or the explicit launcher endpoint.
     * @param port selected local service
     */
    private void register(int port) {
        try {
            preferences.register(port);
        } catch (IOException unavailable) {
            preferencesNotice = "Serverliste konnte nicht gespeichert werden.";
        }
    }

    /**
     * Step the existing personal scene and native account UI.
     * @param seconds frame duration
     * @param projection physical world camera
     */
    void update(float seconds, Camera projection) {
        advanceAccount();
        if (world != null) {
            world.update(System.nanoTime());
            world.animate(seconds);
            adoptOriginalQuestOrder(world.quest().snapshot());
            adoptTransactionOrder(world.transactions().snapshot());
            rememberLootAttempt();
            if (isSocialField(field) && !world.social().snapshot().authorized()) {
                focus(null);
            }
            if (field == Field.QUEST_RECEIPT && !questReceiptAvailable()) {
                focus(null);
            }
            if (world.failed() || (leaving && world.canReturnLink())) {
                boolean lost = world.failed();
                long observedAt = System.nanoTime();
                world.close();
                world = null;
                clearToolInput();
                account.leaveWorld(lost, observedAt);
                leaving = false;
                drawing = null;
            }
        }
        if (layout != null && (projection.getWidth() != layout.width || projection.getHeight() != layout.height)) {
            toolDrag = null;
            cancelInventoryInput();
            drawing = null;
        }
        if (world != null && (wizardOpen() || viewMenu || targetChoiceOpen() || questOpen(world.quest().snapshot()) || transactionOpen() || careerOpen() || lootOpen())) {
            cancelInventoryInput();
        }
        boolean wizardOpen = wizardOpen();
        if (wizardWasOpen && !wizardOpen) {
            clearWizardInput();
        }
        wizardWasOpen = wizardOpen;
        var state = snapshot(projection.getWidth(), projection.getHeight());
        if (!state.equals(drawing)) {
            draw(state);
            drawing = state;
        }
        if (previewPort.isEnabled()) {
            spin = (spin + seconds * .37f) % com.jme3.math.FastMath.TWO_PI;
            FigureModel.spinPreview(previewRoot, spin);
            previewRoot.updateLogicalState(seconds);
            previewRoot.updateGeometricState();
        }
        camera.layout(layout.width, layout.height, world == null
                ? new CameraRig.Viewport(0, 0, layout.width, layout.height) : layout.world);
        camera.apply(projection, layout.width, layout.height);
    }

    /** Consume network results and rotate ownership when a visit changes. */
    private void advanceAccount() {
        int oldPort = account.port();
        try {
            account.update();
        } catch (IOException stopped) {
            return;
        }
        if (oldPort != account.port()) {
            register(account.port());
            values.put(Field.ADDRESS, address());
        }
        if (account.page() != previous) {
            focus(null);
            values.remove(Field.PASSWORD);
            values.remove(Field.REPLACEMENT);
            values.remove(Field.ADMIN_LOGIN);
            chosen = account.roster().getSelected();
            creating = false;
            clearToolInput();
            groupedTabs.clear();
            inventoryOffset = 0;
            equipmentOffset = 0;
            carryOffset = 0;
            carryCursor = 0;
            carryCursorPiece = "";
            destinationCursor = 0;
            shortcutSlot = 1;
            shortcutPiece = 0;
            ratingsOffset = 0;
            effectsOffset = 0;
            groupOffset = 0;
            chatOffset = 0;
            combatOffsets.clear();
            combatFilter = Filter.ALL;
            combatTargetReference = 0;
            questOffsets.clear();
            values.remove(Field.GROUP_NAME);
            values.remove(Field.QUEST_RECEIPT);
            resetTransactionInput();
            previous = account.page();
        }
        if (account.page() == DesktopAccount.Page.WORLD && world == null && !account.busy()) {
            camera.centrePlayer();
            world = new AccountDesktopView(account.worldLink(), worldRoot, assets, camera);
            world.enableSocial();
            world.enableQuest();
            world.enableInventory();
        }
    }

    /**
     * Capture only UI fields that can invalidate its layout or labels.
     * @param width framebuffer width
     * @param height framebuffer height
     * @return complete visible account and HUD state
     */
    private Drawing snapshot(int width, int height) {
        var wizard = world == null ? null : world.wizard();
        if (wizard != null && wizard.open()) {
            return new Drawing(width, height, account.page(), false, "", account.roster(),
                    null, null, CombatState.getDefaultInstance(), List.of(), List.of(), List.of(), false,
                    wizard, true, null, null, null, null, false, null, List.of(), List.of(), Map.of(), world.transactions().snapshot(), 0, null, null);
        }
        var scene = world == null ? null : world.confirmed();
        var own = scene == null ? null : scene.actors().values().stream().filter(VisibleActor::getOwn).findFirst().orElse(null);
        var profile = account.profile();
        var vocation = own == null ? "" : own.getVocation();
        if (own != null && vocation.isEmpty() && profile != null) {
            vocation = account.roster().getHeroesList().stream()
                    .filter(hero -> hero.getId().equals(profile.hero().toString())).map(Hero::getVocation).findFirst().orElse("");
        }
        var target = world == null ? null : world.selected();
        CombatState combat = scene == null ? CombatState.getDefaultInstance() : world.combat();
        String result = account.page() == DesktopAccount.Page.RESUME ? recoveryProgress() : account.notice();
        return new Drawing(width, height, account.page(), account.busy(), result,
                account.roster(), own, target,
                combat,
                DesktopObservations.character(own, vocation),
                world == null || dock(Tool.UMGEBUNG) == Dock.HIDDEN ? List.of() : DesktopObservations.surroundings(scene),
                world == null ? List.of() : world.combatEvents(), world != null && world.targetWithdrawn(),
                null, world != null && world.wizardAvailable(),
                scene == null || dock(Tool.KARTE) == Dock.HIDDEN ? null : scene.terrain(),
                world == null ? null : world.targetChoices(),
                world == null ? null : world.social().snapshot(),
                world == null ? null : world.quest().snapshot(),
                target != null && DesktopQuestState.canTalk(scene, target.getReference()),
                world == null ? null : world.inventory().snapshot(), effectRows(combat, System.currentTimeMillis()),
                world == null ? List.of() : world.combatShortcuts(), world == null ? Map.of() : world.weaponPractice(),
                world == null ? null : world.transactions().snapshot(), transactionClock(),
                world == null ? null : world.career().snapshot(), world == null ? null : world.loot().snapshot());
    }

    /**
     * Draw the account or world tools using exactly the rectangles used for native input.
     * @param state current frame presentation
     */
    private void draw(Drawing state) {
        controls.clear();
        pieceRows.clear();
        destinationHits.clear();
        listedFields.clear();
        overlay.detachAllChildren();
        if (state.terrain() == null) {
            explorationMap.clear();
        }
        paintLayer = 0;
        paintOpacity = 1;
        paintingTool = null;
        paintingMenu = false;
        if (world != null) {
            layout = new DesktopLayout(state.width(), state.height(), this::panelSettings, focusedTool, groupedTabs::get);
            previewPort.setEnabled(false);
            worldTools(state);
        } else {
            layout = new DesktopLayout(state.width(), state.height(), tool -> Dock.HIDDEN);
            accountPane(state);
        }
        if ((isSocialField(field) || field == Field.QUEST_RECEIPT || field == Field.LOOT_RECEIPT || isTransactionField(field)) && !listedFields.contains(field)) {
            focus(null);
        }
    }

    /** {@return canonical label of the selected endpoint} */
    private String address() {
        return account.address();
    }

    /**
     * Draw the active native account page.
     * @param state current account and viewport labels
     */
    private void accountPane(Drawing state) {
        previewPort.setEnabled(false);
        boolean roster = state.page() == DesktopAccount.Page.ROSTER;
        if (roster) {
            roster(state);
        } else {
            paint(new Box(0, 0, layout.width, layout.height), BACK, 0);
            paint(layout.form(232, 60, 496, 492), PANEL, 1);
            text(layout.form(266, 91, 426, 40), state.page() == DesktopAccount.Page.SIGN_IN ? "JAdventure" : heading(state.page()),
                    33, INK);
            text(layout.form(266, 141, 426, 26), "Ausgewählter Server  ·  " + address(), 17, MUTED);
            switch (state.page()) {
                case SIGN_IN -> signIn();
                case PASSWORD -> password();
                case TAKEOVER -> takeover();
                case RESUME -> {
                    text(layout.form(266, 197, 426, 32), "Die Sitzung wird wiederaufgenommen.", 18, INK);
                    text(layout.form(266, 239, 426, 32), state.result(), 17, MUTED);
                    button(layout.form(266, 303, 426, 40), "Abbrechen und neu anmelden", account::reset, false);
                }
                case ADMIN_ROSTER -> adminRoster();
                default -> { }
            }
        }
        text(roster ? layout.form(74, 506, 368, 30) : layout.form(266, 506, 428, 30),
                state.page() == DesktopAccount.Page.RESUME ? "" : state.busy() ? "Warte auf Server" : notice(), 15, ACCENT);
    }

    /**
     * Describe the existing recovery attempt and its original deadline for the active pane.
     * @return localized progress, including the remaining seconds
     */
    private String recoveryProgress() {
        return "Versuch " + Math.max(1, account.recoveryAttempts()) + " · noch " + account.recoverySeconds() + " s"
                + ("RESUME_RETRY".equals(account.notice()) ? " · erneute Verbindung" : "");
    }

    /** Render an administrator's inquiry without offering selection or world entry. */
    private void adminRoster() {
        input(layout.form(266, 181, 274, 41), Field.ADMIN_LOGIN, "Kontoname");
        button(layout.form(548, 181, 144, 41), "Anzeigen", () -> account.inspectRoster(value(Field.ADMIN_LOGIN)), true);
        var heroes = account.adminRoster().getHeroesList();
        for (int index = 0; index < heroes.size(); index++) {
            var hero = heroes.get(index);
            text(layout.form(266, 245 + 27 * index, 426, 24),
                    hero.getName() + " · " + switch (hero.getRace()) {
                        case "human" -> "Mensch";
                        case "orc" -> "Ork";
                        default -> hero.getRace();
                    }, 17, INK);
        }
        if (heroes.isEmpty() && "ADMIN_ROSTER".equals(account.notice())) {
            text(layout.form(266, 245, 426, 24), "Keine Figuren zur Auskunft.", 17, MUTED);
        }
        button(layout.form(266, 449, 426, 36), "Zur eigenen Figurenwahl", account::closeAdminRoster, false);
    }

    /**
     * Draw sign-in and local server registration controls.
     */
    private void signIn() {
        if (!account.secured()) {
            input(layout.form(266, 176, 274, 41), Field.ADDRESS, "Lokale Adresse");
            button(layout.form(548, 176, 144, 41), "Verbinden", () -> account.connect(value(Field.ADDRESS)), false);
            var servers = preferences.servers();
            if (servers.size() > 1) {
                button(layout.form(266, 224, 426, 32), "Registrierten Server wechseln", () -> {
                    int next = (servers.indexOf(account.port()) + 1) % servers.size();
                    account.registered(servers.get(next));
                    values.put(Field.ADDRESS, address());
                }, false);
            }
        }
        input(layout.form(266, 271, 426, 43), Field.LOGIN, "Kontoname");
        input(layout.form(266, 325, 426, 43), Field.PASSWORD, "Passwort");
        button(layout.form(266, 386, 209, 42), "Anmelden", () -> signIn(false), true);
        button(layout.form(483, 386, 209, 42), "Registrieren", () -> signIn(true), false);
    }

    /**
     * Submit credentials and immediately clear the editable secret field.
     * @param registration whether to register
     */
    private void signIn(boolean registration) {
        account.signIn(value(Field.LOGIN), value(Field.PASSWORD), registration);
        values.remove(Field.PASSWORD);
    }

    /** Show the password form and allow cancellation only for an explicitly requested change. */
    private void password() {
        input(layout.form(266, 218, 426, 42), Field.PASSWORD, "Bisheriges Passwort");
        input(layout.form(266, 273, 426, 42), Field.REPLACEMENT, "Neues Passwort");
        button(layout.form(266, 336, 426, 42), "Passwort ändern", this::change, true);
        button(layout.form(266, 388, 426, 42), "Abmelden", account::signOut, false);
        if (account.voluntaryPassword()) {
            button(layout.form(266, 442, 426, 38), "Zur Figurenwahl", account::cancelPasswordChange, false);
        }
    }

    /** Submit a password change through the authorized socket. */
    private void change() {
        account.password(value(Field.PASSWORD), value(Field.REPLACEMENT));
        values.remove(Field.PASSWORD);
        values.remove(Field.REPLACEMENT);
    }

    /** Prompt for deliberate replacement of the prior session associated with this exact offer. */
    private void takeover() {
        text(layout.form(266, 194, 426, 26), "Konto  ·  " + account.login(), 20, INK);
        text(layout.form(266, 240, 426, 24), "Die gerade gemeldete Sitzung wird beendet.", 17, MUTED);
        button(layout.form(266, 296, 426, 42), "Diese Sitzung übernehmen", account::take, true);
        button(layout.form(266, 349, 426, 42), "Abbrechen", account::reset, false);
    }

    /**
     * Draw the private roster and appearance catalogue around the live 3D model.
     * @param state matched roster and viewport
     */
    private void roster(Drawing state) {
        paint(layout.form(48, 48, 420, 502), PANEL, 1);
        text(layout.form(77, 75, 366, 37), creating ? "Neue Figur" : "Deine Figuren", 31, INK);
        button(layout.form(74, 449, 168, 36), creating ? "Figurenliste" : "Neue Figur", () -> {
            creating = !creating;
            focus(null);
        }, false);
        button(layout.form(253, 449, 188, 36), "Abmelden", account::signOut, false);
        button(layout.form(74, 406, 168, 34), "Passwort ändern", account::startPasswordChange, false);
        if (account.accountAdmin()) {
            button(layout.form(253, 406, 188, 34), "Kontoverwaltung", account::openAdminRoster, false);
        }
        if (creating) {
            author(state);
        } else {
            heroes(state);
        }
    }

    /**
     * Render and select only the server's own roster entries.
     * @param state confirmed roster
     */
    private void heroes(Drawing state) {
        List<Hero> heroes = state.roster().getHeroesList();
        for (int index = 0; index < Math.min(7, heroes.size()); index++) {
            var hero = heroes.get(index);
            button(layout.form(74, 132 + 39 * index, 368, 33), hero.getName(), () -> {
                chosen = hero.getId();
                account.select(chosen);
            }, hero.getId().equals(chosen));
        }
        if (heroes.isEmpty()) {
            text(layout.form(77, 139, 365, 27), "Lege zuerst eine Figur an.", 18, MUTED);
            return;
        }
        var hero = heroes.stream().filter(value -> value.getId().equals(chosen)).findFirst().orElse(heroes.getFirst());
        String label = state.roster().getRacesList().stream().filter(race -> race.getId().equals(hero.getRace()))
                .map(Race::getLabel).findFirst().orElse(hero.getRace());
        model(new Appearance(hero.getRace(), hero.getForm(), hero.getVocation()), label);
        if (hero.getId().equals(state.roster().getSelected())) {
            button(layout.form(500, 449, 410, 36), "Mit " + hero.getName() + " eintreten", account::enter, true);
        } else {
            button(layout.form(500, 449, 410, 36), hero.getName() + " auswählen", () -> {
                chosen = hero.getId();
                account.select(chosen);
            }, true);
        }
    }

    /**
     * Draw the authoring controls for the server-approved catalogue.
     * @param state current known races and forms
     */
    private void author(Drawing state) {
        var races = state.roster().getRacesList().stream().filter(Race::getPlayable).toList();
        if (races.isEmpty()) {
            return;
        }
        Race race = races.get(Math.floorMod(nextRace, races.size()));
        List<String> forms = race.getFormsCount() == 0 ? List.of("default") : race.getFormsList();
        String form = forms.get(Math.floorMod(nextForm, forms.size()));
        input(layout.form(74, 135, 368, 44), Field.NAME, "Figurname");
        button(layout.form(74, 197, 368, 39), "Rasse  ·  " + race.getLabel(), () -> {
            nextRace = (nextRace + 1) % races.size();
            nextForm = 0;
        }, false);
        button(layout.form(74, 246, 368, 39), "Körperform  ·  " + body(form), () ->
                nextForm = (nextForm + 1) % forms.size(), false);
        button(layout.form(74, 316, 368, 39), "Figur anlegen", () ->
                account.create(value(Field.NAME), race.getId(), form), true);
        model(new Appearance(race.getId(), form, ""), race.getLabel());
    }

    /**
     * Show the rotating three-dimensional appearance in a dedicated view.
     * @param model confirmed or previewed appearance
     * @param label published race display name
     */
    private void model(Appearance model, String label) {
        var box = layout.form(500, 49, 410, 338);
        if (!model.equals(previewed)) {
            previewRoot.detachAllChildren();
            previewRoot.attachChild(FigureModel.preview(assets, model.race(), model.body(), model.vocation()));
            previewed = model;
        }
        Camera view = previewPort.getCamera();
        view.resize(layout.width, layout.height, false);
        view.setViewPort(box.x() / layout.width, (box.x() + box.width()) / layout.width,
                1 - (box.y() + box.height()) / layout.height, 1 - box.y() / layout.height);
        view.setFrustumPerspective(34, box.width() / box.height(), .1f, 20f);
        view.setLocation(new Vector3f(1.0f, .66f, 1.48f));
        view.lookAt(new Vector3f(0, .39f, 0), Vector3f.UNIT_Y);
        previewPort.setEnabled(true);
        text(layout.form(500, 398, 410, 42), label + "  ·  " + body(model.body()), 21, INK);
    }

    /** @return whether the current foreground transaction surface owns native input */
    private boolean transactionOpen() {
        return world != null && world.transactions().snapshot().tool() != null;
    }

    /** @return confirmed whole seconds only while a timed workshop unit is visible */
    private long transactionClock() {
        var work = world == null ? null : world.transactions().snapshot().work();
        return work == null ? 0 : Math.max(0, work.getReadyMs() - System.currentTimeMillis() + 999) / 1000;
    }

    /**
     * Open the exact native workflow using an identified contact or the current confirmed player cell.
     * @param tool selected marketplace, swap, works or journey view
     * @param contact exact visible personally identified actor, or zero when absent
     */
    private void openTransaction(DesktopTransactions.Tool tool, long contact) {
        if (world == null || world.transactions().blocksPlay()) {
            return;
        }
        clearToolInput();
        world.closeTargetChoices();
        resetTransactionInput();
        world.transactions().open(tool, contact);
        drawing = null;
    }

    /** Clear transient transaction controls without losing the owner's original attempted order keys. */
    private void resetTransactionInput() {
        transactionLookup = false;
        transactionOffset = 0;
        transactionSales = false;
        transactionGather = false;
        swapRevision = 0;
        swapSelection.clear();
        values.remove(Field.TX_RECEIPT);
        values.remove(Field.TX_RECIPE);
        values.remove(Field.TX_MONEY);
    }

    /** Dismiss the native transaction surface or first withdraw the authorized workshop reservation. */
    private void closeTransaction() {
        var state = world.transactions().snapshot();
        if (state.detachedTerminal()) {
            finishDetachedTravel();
            return;
        }
        if (state.travelBlocked()) {
            return;
        }
        if (state.work() != null && !state.work().getOrder().isEmpty()) {
            workDecision(state.work(), CraftExchange.Operation.CANCEL);
        } else {
            world.transactions().close();
            resetTransactionInput();
            focus(null);
            drawing = null;
        }
    }

    /**
     * Draw one native modal using the latest private projection and ordinary generated controls.
     * @param state authoritative current tool, preview or receipt
     * @param held confirmed private holdings for selections
     */
    private void transactionPane(DesktopTransactions.Snapshot state,
                                 de.jadventure.facade.game.client.protocol.CarryingState held) {
        paint(layout.form(130, 62, 700, 491), PANEL, 1);
        text(layout.form(157, 83, 480, 35), transactionName(state.tool()), 25, INK);
        if (state.travelBlocked()) {
            text(layout.form(157, 176, 650, 37), "Die Reise läuft. Warte auf den bestätigten Aufenthalt.", 19, INK);
            return;
        }
        if (state.detachedTerminal()) {
            text(layout.form(157, 177, 650, 34), transactionNotice(state.notice()), 19, INK);
            transactionReceipt(state.receipt());
            button(layout.form(157, 465, 195, 38), "Zur Figurenwahl", this::finishDetachedTravel, true);
            return;
        }
        button(layout.form(684, 83, 118, 34), "Schließen", this::closeTransaction, false);
        if (!state.busy()) {
            button(layout.form(550, 83, 124, 34), "Belege", () -> openTransactionReceipts(state.tool()), transactionLookup);
        }
        if (transactionLookup) {
            transactionReceiptInput(state);
        } else if (state.receipt() != null) {
            transactionReceipt(state.receipt());
        } else {
            switch (state.tool()) {
                case MARKET -> marketPane(state, held);
                case SWAP -> swapPane(state, held);
                case CRAFT -> workPane(state, held);
                case TRAVEL -> travelPane(state);
            }
        }
        String notice = state.busy() ? "Warte auf Server …" : transactionNotice(state.notice());
        text(layout.form(156, 513, 642, 28), notice, 15, ACCENT);
    }

    /** Return a paid or refunded original receipt to normal signed-in character selection. */
    private void finishDetachedTravel() {
        if (world == null || !world.transactions().snapshot().detachedTerminal() || !account.returnFromDetachedTravel()) {
            return;
        }
        world.close();
        world = null;
        clearToolInput();
        resetTransactionInput();
        drawing = null;
    }

    /**
     * Render the market's real catalogue and quote the exact selected whole piece.
     * @param state current checked merchant and complete private quote
     * @param held confirmed candidate carried offers for sale
     */
    private void marketPane(DesktopTransactions.Snapshot state, de.jadventure.facade.game.client.protocol.CarryingState held) {
        var quote = state.quote();
        if (quote != null) {
            transactionRows(quote.getPiecesList().stream().map(line -> new TransactionRow(marketLine(line), null, false)).toList(), 173, 6);
            text(layout.form(158, 383, 640, 24), "Zahlen " + quote.getPaid() + " · Erhalten " + quote.getReceived()
                    + " · Guthaben danach " + quote.getBalance(), 16, INK);
            if (!state.busy()) {
                button(layout.form(158, 447, 174, 36), "Bestätigen", () -> world.transactions().confirmMarket(
                        rememberTransaction(state.tool(), UUID.randomUUID().toString())), true);
                button(layout.form(343, 447, 150, 36), "Verwerfen", () -> openTransaction(state.tool(), state.contact()), false);
            }
            return;
        }
        if (state.market() == null) {
            text(layout.form(158, 166, 632, 25), "Wähle einen erreichbaren Händler.", 17, MUTED);
            return;
        }
        button(layout.form(158, 132, 150, 32), "Angebote", () -> { transactionSales = false; transactionOffset = 0; drawing = null; }, !transactionSales);
        button(layout.form(319, 132, 145, 32), "Verkaufen", () -> { transactionSales = true; transactionOffset = 0; drawing = null; }, transactionSales);
        text(layout.form(495, 135, 305, 29), "Guthaben " + state.market().getBalance(), 17, INK);
        var rows = transactionSales ? carried(held).stream().map(piece -> new TransactionRow(piece.getName() + " × " + piece.getUnits() + " · " + shortKey(piece.getId()),
                state.busy() ? null : () -> world.transactions().quote(MarketSelection.Direction.SELL, piece.getId()), false)).toList()
                : state.market().getPiecesList().stream().map(line -> new TransactionRow(marketLine(line), state.busy() ? null
                : () -> world.transactions().quote(line.getSelection().getDirection(), line.getSelection().getPiece()), false)).toList();
        transactionRows(rows, 181, 9);
    }

    /**
     * Describe a shown exact merchant line with its whole-piece payment direction.
     * @param line original checked market row
     * @return localized direction, label, amount and price
     */
    private static String marketLine(de.jadventure.facade.game.client.protocol.MarketLine line) {
        String type = switch (line.getSelection().getDirection()) {
            case BUY -> "Kauf";
            case SELL -> "Verkauf";
            case BUYBACK -> "Rückkauf";
            default -> "Stück";
        };
        return type + " · " + line.getLabel() + " × " + line.getUnits() + " · " + line.getPrice() + " Münzen · " + shortKey(line.getSelection().getPiece());
    }

    /**
     * Show both offered sides with their exact displayed revision before submitting any direction of payment.
     * @param state authoritative private negotiation
     * @param held confirmed current owned pieces that can be offered
     */
    private void swapPane(DesktopTransactions.Snapshot state, de.jadventure.facade.game.client.protocol.CarryingState held) {
        var swap = state.swap();
        if (swap == null) {
            text(layout.form(158, 165, 630, 29), "Kein offener Tausch. Wähle eine erreichbare Figur.", 17, MUTED);
            return;
        }
        if (swapRevision != swap.getRevision()) {
            swapRevision = swap.getRevision();
            swapSelection.clear();
            swap.getGivingList().forEach(piece -> swapSelection.add(piece.getPiece()));
            values.put(Field.TX_MONEY, Long.toString(swap.getMoney()));
        }
        text(layout.form(158, 129, 632, 28), swap.getCounterpart() + " · Angebot " + swap.getRevision(), 18, INK);
        text(layout.form(158, 164, 310, 24), "Du gibst · " + swap.getMoney() + " Münzen · " + consent(swap.getOwnConsent()), 15, INK);
        text(layout.form(486, 164, 308, 24), "Du erhältst · " + swap.getTheirMoney() + " Münzen · " + consent(swap.getTheirConsent()), 15, INK);
        drawSwapTerms(swap.getGivingList(), 158);
        drawSwapTerms(swap.getReceivingList(), 486);
        input(layout.form(568, 303, 222, 42), Field.TX_MONEY, "Deine angebotenen Münzen");
        var rows = carried(held).stream().map(piece -> new TransactionRow(piece.getName() + " × " + piece.getUnits() + " · " + shortKey(piece.getId()), () -> {
            if (!swapSelection.remove(piece.getId()) && swapSelection.size() < 16) {
                swapSelection.add(piece.getId());
            }
            drawing = null;
        }, swapSelection.contains(piece.getId()))).toList();
        transactionRows(rows, 351, 3);
        if (!state.busy()) {
            button(layout.form(158, 459, 179, 36), "Angebot speichern", () -> sendSwap(swap, SwapExchange.Command.OFFER), false);
            if (swap.getOwnTerms() && swap.getTheirTerms() && !swap.getOwnConsent()) {
                button(layout.form(347, 459, 130, 36), "Zustimmen", () -> sendSwap(swap, SwapExchange.Command.CONSENT), true);
            }
            if (swap.getOwnConsent() && swap.getTheirConsent()) {
                button(layout.form(487, 459, 114, 36), "Buchen", () -> sendSwap(swap, SwapExchange.Command.CONFIRM), true);
            }
            button(layout.form(612, 459, 142, 36), "Abbrechen", () -> sendSwap(swap, SwapExchange.Command.CANCEL), false);
        }
    }

    /**
     * Draw checked offered item names and exact quantities on one side of the swap.
     * @param terms exact offered whole pieces
     * @param x modal column
     */
    private void drawSwapTerms(List<de.jadventure.facade.game.client.protocol.SwapItem> terms, int x) {
        int first = Math.clamp(transactionOffset, 0, Math.max(0, terms.size() - 5));
        for (int i = first; i < Math.min(first + 5, terms.size()); i++) {
            var item = terms.get(i);
            text(layout.form(x, 191 + (i - first) * 21, 308, 21), item.getLabel() + " × " + item.getUnits() + " · " + shortKey(item.getPiece()), 14, MUTED);
        }
    }

    /**
     * Format the consent applying to the exact viewed revision.
     * @param accepted whether this side accepted the current terms
     * @return localized short consent label
     */
    private static String consent(boolean accepted) {
        return accepted ? "zugestimmt" : "offen";
    }

    /**
     * Bind the explicit swap button to the visible revision and original payment identity.
     * @param swap exact displayed current proposal
     * @param command player operation selected on that proposal
     */
    private void sendSwap(SwapExchange swap, SwapExchange.Command command) {
        var request = SwapExchange.newBuilder().setCommand(command).setProposal(swap.getProposal()).setRevision(swap.getRevision());
        if (command == SwapExchange.Command.OFFER) {
            String amount = value(Field.TX_MONEY);
            try {
                if (!amount.matches("[0-9]{0,19}")) {
                    focus(Field.TX_MONEY);
                    return;
                }
                request.addAllOffered(swapSelection).setMoney(amount.isEmpty() ? 0 : Long.parseLong(amount));
            } catch (NumberFormatException overflow) {
                focus(Field.TX_MONEY);
                return;
            }
        } else if (command == SwapExchange.Command.CONFIRM) {
            request.setOrder(rememberTransaction(DesktopTransactions.Tool.SWAP, UUID.randomUUID().toString()));
        }
        world.transactions().swap(request);
    }

    /**
     * Present a station's actual terms and keep the exact two-second confirmation separate.
     * @param state current terms and private work reservation
     * @param held original candidate tools in the carried projection
     */
    private void workPane(DesktopTransactions.Snapshot state, de.jadventure.facade.game.client.protocol.CarryingState held) {
        var work = state.work();
        var terms = state.craft();
        if (work != null) {
            text(layout.form(158, 132, 620, 29), "Vorbereitet · " + (terms == null ? "Werkstatt" : terms.getRecipe()), 18, INK);
            workTerms(terms);
            long millis = Math.max(0, work.getReadyMs() - System.currentTimeMillis());
            text(layout.form(158, 390, 630, 27), millis > 0 ? "Bereit in " + (millis + 999) / 1000 + " s" : "Bereit zur Bestätigung", 16, INK);
            if (!state.busy()) {
                if (millis == 0) {
                    button(layout.form(158, 453, 170, 37), "Bestätigen", () -> workDecision(work, CraftExchange.Operation.FINISH), true);
                }
                button(layout.form(341, 453, 148, 37), "Abbrechen", () -> workDecision(work, CraftExchange.Operation.CANCEL), false);
            }
            return;
        }
        button(layout.form(158, 130, 126, 32), "Rezept", () -> { transactionGather = false; drawing = null; }, !transactionGather);
        button(layout.form(292, 130, 133, 32), "Sammelstelle", () -> { transactionGather = true; drawing = null; }, transactionGather);
        input(layout.form(158, 175, 344, 44), Field.TX_RECIPE, transactionGather ? "Sammelstelle" : "Rezeptschlüssel");
        if (!state.busy()) {
            button(layout.form(518, 179, 253, 36), transactionGather ? "Bedingungen prüfen" : "Rezept lernen und prüfen", this::inspectWork, false);
        }
        if (terms == null || terms.getRecipe().isEmpty()) {
            var known = terms == null ? List.<String>of() : terms.getKnownList();
            transactionRows(known.stream().map(recipe -> new TransactionRow(recipe, () -> {
                transactionGather = false;
                values.put(Field.TX_RECIPE, recipe);
                inspectWork();
            }, false)).toList(), 250, 7);
            return;
        }
        workTerms(terms);
        boolean gather = terms.hasSourceRemaining();
        if (!state.busy() && held != null) {
            var tools = carried(held).stream().filter(piece -> piece.getTemplate().equals(terms.getToolTemplate())).toList();
            transactionRows(tools.stream().map(tool -> new TransactionRow((gather ? "Sammeln" : "Schmieden") + " · " + tool.getName(),
                    () -> reserveWork(terms, held.getRevision(), tool.getId()), false)).toList(), 397, 3);
        }
    }

    /**
     * Present server-authored material, tool, skill and work duration.
     * @param terms published checked recipe or source response
     */
    private void workTerms(CraftExchange terms) {
        if (terms == null) {
            return;
        }
        text(layout.form(158, 240, 650, 23), "Werkzeug · " + terms.getToolTemplate().replace("item:", "") + " · Dauer 2 s", 16, INK);
        if (terms.hasSourceRemaining()) {
            text(layout.form(158, 268, 650, 24), "Bestand " + terms.getSourceRemaining() + " · Ertrag "
                    + terms.getMaterialTemplate().replace("item:", ""), 16, INK);
        } else {
            var materials = new java.util.TreeMap<>(terms.getMaterialsMap()).entrySet().stream().toList();
            int first = Math.clamp(transactionOffset, 0, Math.max(0, materials.size() - 6));
            for (int line = 0; line < Math.min(6, materials.size() - first); line++) {
                var entry = materials.get(first + line);
                text(layout.form(158 + 320 * (line % 2), 270 + 24 * (line / 2), 310, 22),
                        entry.getValue() + " × " + entry.getKey().replace("item:", ""), 15, MUTED);
            }
        }
        text(layout.form(158, 339, 650, 24), "Mindestübung " + terms.getMinimumExperience() / 10.0, 15, MUTED);
    }

    /** Ask the reachable original station for its terms using the explicitly supplied key. */
    private void inspectWork() {
        String key = value(Field.TX_RECIPE).strip();
        if (!key.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
            focus(Field.TX_RECIPE);
            return;
        }
        focus(null);
        world.transactions().craft(CraftExchange.newBuilder().setRecipe(key).setOperation(transactionGather
                ? CraftExchange.Operation.SITE : CraftExchange.Operation.LEARN));
    }

    /**
     * Reserve one exact work unit against the displayed recipe terms, tool and ownership revision.
     * @param terms original authored station response
     * @param revision current exact private ownership revision
     * @param tool selected original available workshop tool
     */
    private void reserveWork(CraftExchange terms, long revision, String tool) {
        world.transactions().craft(CraftExchange.newBuilder().setOperation(CraftExchange.Operation.BEGIN)
                .setAction(terms.hasSourceRemaining() ? CraftExchange.Action.GATHER : CraftExchange.Action.FORGE)
                .setRecipe(terms.getRecipe()).setRecipeVersion(terms.getRecipeVersion()).setInventoryRevision(revision)
                .setOrder(UUID.randomUUID().toString()).setTool(tool));
    }

    /**
     * Confirm or cancel the exact separately prepared workshop unit.
     * @param work exact displayed timed reservation
     * @param operation explicit confirm or cancel control
     */
    private void workDecision(CraftExchange work, CraftExchange.Operation operation) {
        if (operation == CraftExchange.Operation.FINISH) {
            rememberTransaction(DesktopTransactions.Tool.CRAFT, work.getOrder());
        }
        world.transactions().craft(CraftExchange.newBuilder().setOperation(operation).setOrder(work.getOrder()));
    }

    /**
     * Show actual available exits and the exact paid or free quote before dispatch.
     * @param state currently visible authoritative routes and quote
     */
    private void travelPane(DesktopTransactions.Snapshot state) {
        var quote = state.travel();
        if (quote == null) {
            var exits = state.exits();
            if (exits == null || exits.getPublicExitsCount() == 0) {
                text(layout.form(158, 168, 634, 31), "Kein Ausgang an diesem Standort.", 17, MUTED);
            } else {
                transactionRows(exits.getPublicExitsList().stream().map(exit -> new TransactionRow(exit.getDestination() + " · "
                        + exit.getEntry(), state.busy() ? null : () -> world.transactions().previewTravel(exit.getRoute()), false)).toList(), 151, 10);
            }
            return;
        }
        String terms = quote.hasLocalPassage() ? quote.getLocalPassage().getDestination() + " · " + quote.getLocalPassage().getEntry()
                : quote.getItem();
        text(layout.form(158, 166, 630, 32), terms, 20, INK);
        text(layout.form(158, 208, 630, 28), "Ankunft · " + (int) quote.getX() + " / " + (int) quote.getY(), 17, INK);
        text(layout.form(158, 245, 630, 28), "Preis · " + quote.getNotice() + " Münzen", 17, INK);
        if (!state.busy()) {
            button(layout.form(158, 430, 180, 39), "Reise bestätigen", () -> {
                String order = world.transactions().depart();
                if (!order.isEmpty()) {
                    rememberTransaction(state.tool(), order);
                }
            }, true);
            button(layout.form(349, 430, 142, 39), "Verwerfen", () -> openTransaction(state.tool(), 0), false);
        }
    }

    /**
     * Open the original receipt lookup and prefill only the selected account's exact last order.
     * @param tool original transaction family
     */
    private void openTransactionReceipts(DesktopTransactions.Tool tool) {
        if (world.transactions().snapshot().work() != null) {
            return;
        }
        world.transactions().receiptForm(tool);
        transactionLookup = true;
        transactionOffset = 0;
        values.put(Field.TX_RECEIPT, transactionReceipts.getOrDefault(new TransactionReceiptKey(account.profile(), tool), ""));
        focus(Field.TX_RECEIPT);
    }

    /**
     * Present the exact lookup input and allow choosing an original result family without touching stock.
     * @param state currently selected receipt family and any original payment
     */
    private void transactionReceiptInput(DesktopTransactions.Snapshot state) {
        int x = 158;
        for (var kind : DesktopTransactions.Tool.values()) {
            button(layout.form(x, 132, 151, 35), transactionName(kind), () -> {
                openTransactionReceipts(kind);
            }, state.tool() == kind);
            x += 159;
        }
        input(layout.form(158, 178, 412, 44), Field.TX_RECEIPT, "Originale Auftrags-ID");
        if (!state.busy()) {
            button(layout.form(583, 183, 199, 35), "Beleg lesen", this::readTransactionReceipt, true);
        }
        if (state.receipt() != null) {
            transactionReceipt(state.receipt());
        }
    }

    /** Ask only for a valid exact already booked identity using the chosen private lookup. */
    private void readTransactionReceipt() {
        String id = value(Field.TX_RECEIPT).strip();
        try {
            if (!UUID.fromString(id).toString().equals(id)) {
                return;
            }
        } catch (IllegalArgumentException invalid) {
            return;
        }
        world.transactions().receipt(world.transactions().snapshot().tool(), id);
        focus(null);
    }

    /**
     * Project only the original payment chosen and authorized by the server, separated from live offers.
     * @param reply matched response of the exact booked or recovered result
     */
    private void transactionReceipt(de.jadventure.facade.game.client.protocol.Account reply) {
        var play = reply.getPlay();
        String order = transactionOrder(reply);
        text(layout.form(158, 249, 630, 25), "Originalbeleg · " + order, 16, INK);
        List<TransactionRow> rows = new ArrayList<>();
        if (play.hasMarket()) {
            var market = play.getMarket();
            rows.add(new TransactionRow("Gezahlt " + market.getPaid() + " · Erhalten " + market.getReceived(), null, false));
            market.getPiecesList().forEach(line -> rows.add(new TransactionRow(marketLine(line), null, false)));
        } else if (play.hasSwap()) {
            var swap = play.getSwap();
            rows.add(new TransactionRow("Gezahlt " + swap.getMoney() + " · Erhalten " + swap.getTheirMoney(), null, false));
            swap.getGivingList().forEach(line -> rows.add(new TransactionRow("Gegeben · " + line.getLabel() + " × " + line.getUnits(), null, false)));
            swap.getReceivingList().forEach(line -> rows.add(new TransactionRow("Erhalten · " + line.getLabel() + " × " + line.getUnits(), null, false)));
        } else if (play.hasCraft()) {
            var craft = play.getCraft();
            rows.add(new TransactionRow("Werkzeug · " + craft.getRemainingUses() + " Einsätze übrig", null, false));
            craft.getResultsList().forEach(piece -> rows.add(new TransactionRow("Erhalten · " + piece, null, false)));
        } else {
            rows.add(new TransactionRow("Aufenthalt · " + play.getNotice() + " · " + (int) play.getX() + " / " + (int) play.getY(), null, false));
            if (play.hasLocalPassage()) {
                rows.add(new TransactionRow("Gezahlt · " + play.getLocalPassage().getFare() + " Münzen", null, false));
            }
        }
        transactionRows(rows, 283, 6);
    }

    /**
     * Save the exact server-assigned original identity for idempotent recovery from a person-specific tool.
     * @param state authoritative private original payment, if already available
     */
    private void adoptTransactionOrder(DesktopTransactions.Snapshot state) {
        if (state.receipt() != null) {
            rememberTransaction(state.tool(), transactionOrder(state.receipt()));
        }
    }

    /**
     * Capture a submitted or recognized receipt key against the selected local account and figure.
     * @param tool current booking family
     * @param order exact original UUID
     * @return unchanged booking identity for the generated command
     */
    private String rememberTransaction(DesktopTransactions.Tool tool, String order) {
        if (account.profile() != null && !order.isEmpty()) {
            transactionReceipts.put(new TransactionReceiptKey(account.profile(), tool), order);
        }
        return order;
    }

    /**
     * Decode the exact original order identity from one matched private workflow reply.
     * @param receipt already authorized original response
     * @return exact original order UUID
     */
    private static String transactionOrder(de.jadventure.facade.game.client.protocol.Account receipt) {
        var play = receipt.getPlay();
        if (play.hasMarket()) {
            return play.getMarket().getOrder();
        }
        if (play.hasSwap()) {
            return play.getSwap().getOrder();
        }
        if (play.hasCraft()) {
            return play.getCraft().getOrder();
        }
        return play.getActionId();
    }

    /**
     * Render a bounded native slice of rows and use the exact same locations for pointer actions.
     * @param rows authorized rows in their original displayed sequence
     * @param firstY vertical origin in logical pixels
     * @param shown number of rows allowed by this modal region
     */
    private void transactionRows(List<TransactionRow> rows, int firstY, int shown) {
        int first = Math.clamp(transactionOffset, 0, Math.max(0, rows.size() - shown));
        for (int i = first; i < Math.min(first + shown, rows.size()); i++) {
            var row = rows.get(i);
            var box = layout.form(158, firstY + (i - first) * 33, 632, 30);
            if (row.action() == null) {
                text(box, row.label(), 15, INK);
            } else {
                button(box, row.label(), row.action(), row.selected());
            }
        }
    }

    /**
     * Limit exchange inputs to presently confirmed normal carried inventory.
     * @param inventory private current carrying snapshot
     * @return owned available exact carried pieces, without bank or equipment rows
     */
    private static List<HeldPiece> carried(de.jadventure.facade.game.client.protocol.CarryingState inventory) {
        return inventory == null ? List.of() : inventory.getPiecesList().stream().filter(item -> "carried".equals(item.getWhere())).toList();
    }

    /**
     * Route the SDL keys only into the active transaction form or explicit dismissal.
     * @param key SDL key symbol
     * @param repeat whether a held key generated the event
     */
    private void transactionKey(int key, boolean repeat) {
        var state = world.transactions().snapshot();
        if (state.detachedTerminal()) {
            if ((key == SDLK_ESCAPE || key == SDLK_RETURN) && !repeat) {
                finishDetachedTravel();
            }
            return;
        }
        if (state.travelBlocked()) {
            return;
        }
        if (key == SDLK_ESCAPE && !repeat) {
            closeTransaction();
        } else if (key == SDLK_BACKSPACE) {
            eraseField();
        } else if (key == SDLK_RETURN && !repeat && transactionLookup) {
            readTransactionReceipt();
        } else if (key == SDLK_RETURN && !repeat && field == Field.TX_RECIPE) {
            inspectWork();
        } else if (key == SDLK_UP || key == SDLK_DOWN) {
            transactionOffset = Math.max(0, transactionOffset + (key == SDLK_UP ? -1 : 1));
            drawing = null;
        }
    }

    /**
     * Identify the text fields that own transaction input.
     * @param chosen current focused editable field, or null
     * @return whether the transaction owns this input
     */
    private static boolean isTransactionField(Field chosen) {
        return chosen == Field.TX_MONEY || chosen == Field.TX_RECEIPT || chosen == Field.TX_RECIPE;
    }

    /**
     * Localize the requested native workflow title.
     * @param tool exact private transaction family
     * @return short visible tool label
     */
    private static String transactionName(DesktopTransactions.Tool tool) {
        return switch (tool) {
            case MARKET -> "Handel";
            case SWAP -> "Tausch";
            case CRAFT -> "Werkstatt";
            case TRAVEL -> "Reise";
        };
    }

    /**
     * Localize checked server outcomes without using raw foreign work or order data.
     * @param status last matched order or contact status
     * @return safe readable native result
     */
    private static String transactionNotice(String status) {
        return switch (status) {
            case "" -> "";
            case "TRAVEL_QUOTED" -> "Reise geprüft.";
            case "TRAVEL_CONFIRMED" -> "Ankunft bestätigt.";
            case "TRAVEL_REFUNDED" -> "Reisepreis erstattet.";
            case "CLOCK_PENDING" -> "Noch nicht bereit. Versuche es erneut.";
            case "WORK_TOO_EARLY" -> "Das Werkstück ist noch nicht bereit.";
            case "CONTACT_CHANGED" -> "Der Kontakt oder Standort hat sich geändert.";
            case "RECEIPT_UNAVAILABLE" -> "Kein verfügbarer Originalbeleg.";
            default -> "Vorgang zurzeit nicht verfügbar.";
        };
    }

    /**
     * Current participant-local identity for a retained read-only receipt key.
     * @param profile exact selected endpoint and figure
     * @param tool confirmed original payment family
     */
    private record TransactionReceiptKey(Profile profile, DesktopTransactions.Tool tool) { }

    /**
     * One shown transaction row with an optional explicit action.
     * @param label visible source-owned label
     * @param action checked local intent or null for a read-only result
     * @param selected whether an offered piece belongs to the current local draft
     */
    private record TransactionRow(String label, Runnable action, boolean selected) { }

    /** {@return whether the class tool currently owns native input} */
    private boolean careerOpen() {
        return world != null && world.career().snapshot().open();
    }

    /** Read this visit's class with no retained preview from an earlier sheet. */
    private void openCareer() {
        if (world == null || world.confirmed() == null) {
            return;
        }
        clearToolInput();
        careerEquipmentOffset = 0;
        world.career().open();
        drawing = null;
    }

    /** Close the idle class sheet and release its native input. */
    private void closeCareer() {
        world.career().close();
        drawing = null;
    }

    /**
     * Render server-owned progression, an unbooked class proposal or the exact current exercise.
     * @param state authoritative current class tool state
     * @param held confirmed private equipment, when available
     * @param step own current combat step used to present the issued cue interval
     * @param available whether the current own scene was personally confirmed
     */
    private void careerPane(DesktopCareer.Snapshot state, CarryingState held, long step, boolean available) {
        paint(layout.form(130, 62, 700, 491), PANEL, 1);
        text(layout.form(157, 83, 380, 35), "Klasse und Ausbildung", 25, INK);
        if (!state.busy()) {
            button(layout.form(546, 83, 128, 34), "Neu laden", world.career()::refresh, false);
            button(layout.form(684, 83, 118, 34), "Schließen", this::closeCareer, false);
        }
        if (!available) {
            text(layout.form(157, 177, 645, 35), "Warte auf den bestätigten Aufenthalt.", 17, MUTED);
            return;
        }
        var career = state.state();
        if (career != null && career.getProfession().isEmpty()) {
            careerChoices(career, state.preview(), state.busy());
        } else if (career != null) {
            careerProgress(career, held, step, state.busy());
        }
        text(layout.form(157, 513, 642, 28), state.busy() ? "Warte auf Bestätigung …" : careerNotice(state.notice()), 15, ACCENT);
    }

    /**
     * Choose from the server's published classes and confirm an explicitly read starter kit.
     * @param status private selectable classes
     * @param preview server's exact proposed class, or null until one has been read
     * @param busy whether inputs are suspended for the current exchange
     */
    private void careerChoices(CareerState status, CareerPreview preview, boolean busy) {
        text(layout.form(157, 132, 625, 27), "Wähle die dauerhafte Klasse deiner Figur.", 17, MUTED);
        var professions = status.getProfessionsList();
        for (int index = 0; index < professions.size(); index++) {
            String profession = professions.get(index);
            var box = layout.form(157, 174 + index * 43, 182, 38);
            if (busy) {
                text(box, careerLabel(profession), 16, MUTED);
            } else {
                button(box, careerLabel(profession), () -> world.career().preview(profession),
                        preview != null && preview.getProfession().equals(profession));
            }
        }
        if (preview != null) {
            text(layout.form(378, 174, 413, 27), careerLabel(preview.getProfession()), 18, INK);
            text(layout.form(378, 204, 413, 24), "Startausrüstung", 16, INK);
            labels(preview.getEquipmentList(), 378, 230, 413);
            text(layout.form(378, 370, 413, 24), "Richtungen: " + preview.getDirectionsList().stream()
                    .map(NativeDesktop::careerLabel).collect(java.util.stream.Collectors.joining(" · ")), 15, MUTED);
            if (!busy) {
                button(layout.form(378, 422, 234, 40), "Klasse bestätigen", () -> world.career().choose(preview), true);
            }
        }
    }

    /**
     * Present the current level and original points, equipped pieces, directions and exact exercise cue.
     * @param state latest confirmed owner status and its training version
     * @param held latest usable owner carrying projection
     * @param step current applied combat step
     * @param busy whether any training control awaits a new response
     */
    private void careerProgress(CareerState state, CarryingState held, long step, boolean busy) {
        text(layout.form(157, 130, 645, 29), careerLabel(state.getProfession()) + " · Stufe " + state.getLevel()
                + " · " + state.getExperience() + " EP · " + state.getFreePoints() + " freie Punkte", 18, INK);
        text(layout.form(157, 165, 300, 24), "Attribute", 17, INK);
        var attributes = state.getAttributesMap().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList();
        for (int index = 0; index < attributes.size(); index++) {
            var attribute = attributes.get(index);
            int y = 193 + index * 30;
            text(layout.form(157, y, 246, 26), ratingLabel(attribute.getKey()) + "  " + attribute.getValue(), 16, MUTED);
            if (!busy && state.getFreePoints() > 0) {
                button(layout.form(354, y, 66, 27), "+ 1", () -> world.career().allocate(attribute.getKey(), state), false);
            }
        }
        text(layout.form(461, 165, 340, 23), "Aktive Richtung: "
                + (state.getDirection().isEmpty() ? "Keine" : careerLabel(state.getDirection())), 16, INK);
        for (int index = 0; index < state.getDirectionsCount(); index++) {
            String direction = state.getDirections(index);
            boolean active = direction.equals(state.getDirection());
            boolean learned = state.getLearnedList().contains(direction);
            var box = layout.form(461, 193 + index * 30, 340, 27);
            String label = (active ? "Aktiv · " : learned ? "Aktivieren · " : "Üben · ") + careerLabel(direction);
            if (busy || active) {
                text(box, label, 15, active ? INK : MUTED);
            } else {
                button(box, label, () -> world.career().direction(direction, state), false);
            }
        }
        if (state.hasPractice()) {
            var cue = state.getPractice();
            text(layout.form(157, 390, 645, 27), careerCue(cue.getLabel(), cue.getPhase()), 16, INK);
            boolean started = Long.compareUnsigned(step, cue.getDueStep()) >= 0;
            boolean inTime = cue.getUntilStep() == 0 || Long.compareUnsigned(step, cue.getUntilStep()) < 0;
            if (started && inTime && !busy) {
                button(layout.form(157, 426, 264, 38), careerLabel(state.getNextPractice()), () -> world.career().practice(state), true);
            } else if (!busy) {
                text(layout.form(157, 426, 264, 38), inTime ? "Warte auf die Übung" : "Zeitfenster beendet", 16, MUTED);
            }
        }
        careerEquipment(held);
    }

    /**
     * Draw the character's actually equipped pieces, with pagination for a full outfit.
     * @param held private versioned carrying projection, or null before confirmation
     */
    private void careerEquipment(CarryingState held) {
        text(layout.form(461, 299, 340, 23), "Angelegte Ausrüstung", 17, INK);
        var items = held == null ? List.<String>of("Warte auf bestätigte Ausrüstung") : held.getPiecesList().stream()
                .filter(piece -> piece.getSlotsCount() > 0).map(HeldPiece::getName).toList();
        if (items.isEmpty()) {
            items = List.of("Keine Ausrüstung angelegt");
        }
        int first = Math.clamp(careerEquipmentOffset, 0, Math.max(items.size() - 6, 0));
        labels(items.subList(first, Math.min(first + 6, items.size())), 461, 326, 340);
        if (items.size() > 6) {
            if (first > 0) {
                button(layout.form(461, 473, 105, 28), "Zurück", () -> pageCareerEquipment(first - 6), false);
            }
            if (first + 6 < items.size()) {
                button(layout.form(573, 473, 105, 28), "Weiter", () -> pageCareerEquipment(first + 6), false);
            }
        }
    }

    /**
     * Move the equipment slice without making another account request.
     * @param offset first visible row in the current equipment
     */
    private void pageCareerEquipment(int offset) {
        careerEquipmentOffset = offset;
        drawing = null;
    }

    /**
     * Draw a project-owned list of short readable labels inside the given form column.
     * @param rows verified display text in its ordinary order
     * @param x form left coordinate
     * @param y first form row coordinate
     * @param width available width in form units
     */
    private void labels(List<String> rows, int x, int y, int width) {
        for (int index = 0; index < rows.size(); index++) {
            text(layout.form(x, y + index * 23, width, 23), rows.get(index), 15, MUTED);
        }
    }

    /**
     * Translate known class and exercise display keys without imposing action or session rules.
     * @param key registered owner-visible career name
     * @return ordinary German label, or the registered value for a newer key
     */
    private static String careerLabel(String key) {
        return switch (key) {
            case "WARRIOR" -> "Krieger";
            case "MAGE" -> "Magier";
            case "PRIEST" -> "Priester";
            case "ROGUE" -> "Schurke";
            case "PALADIN" -> "Paladin";
            case "defender" -> "Verteidiger";
            case "berserker" -> "Berserker";
            case "arms" -> "Waffenmeister";
            case "fire" -> "Feuer";
            case "frost" -> "Frost";
            case "arcane" -> "Arkan";
            case "renewal" -> "Erneuerung";
            case "protection" -> "Schutz";
            case "devotion" -> "Hingabe";
            case "assassin" -> "Assassine";
            case "duelist" -> "Duellant";
            case "ranger" -> "Waldläufer";
            case "guardian" -> "Wächter";
            case "light" -> "Licht";
            case "vindicator" -> "Rächer";
            case "BIND" -> "Ziel binden";
            case "BLOCK" -> "Angriff abwehren";
            case "STRIKE" -> "Übungsangriff ausführen";
            case "AIM" -> "Anvisieren";
            case "FOCUS" -> "Fokus bestätigen";
            case "WAIT" -> "Auf Signal warten";
            case "INTERRUPT" -> "Zauber unterbrechen";
            case "AID" -> "Ziel unterstützen";
            default -> key;
        };
    }

    /**
     * Describe the exact target and current observed phase of the owner's practice cue.
     * @param label server-issued course and target display key
     * @param phase current issued practice phase
     * @return a readable target and phase using the registered label as fallback
     */
    private static String careerCue(String label, String phase) {
        String[] parts = label.split("/", 2);
        if (parts.length != 2) {
            return label;
        }
        String target = switch (parts[1]) {
            case "first-guard" -> "Erstes Schutzziel";
            case "second-guard" -> "Zweites Schutzziel";
            case "guard" -> "Schutzziel";
            case "patient" -> "Heilziel";
            case "opponent" -> "Übungsgegner";
            case "focus" -> "Fokusziel";
            case "caster" -> "Übungszauberer";
            default -> parts[1];
        };
        String status = switch (phase) {
            case "CASTING" -> "Zauber angekündigt";
            case "INCOMING_STRIKE" -> "Angriff angekündigt";
            case "NEEDS_HEALING" -> "Heilung erforderlich";
            default -> "Bereit";
        };
        return careerLabel(parts[0]) + " · " + target + " · " + status;
    }

    /**
     * Translate an authorized result or a local unreadable response for the current class tool.
     * @param reason generated progression result or local read failure
     * @return German account message for confirmed, rejected or missing results
     */
    private static String careerNotice(String reason) {
        return switch (reason) {
            case "" -> "";
            case "CAREER_PREVIEW" -> "Vorschau der Startausrüstung";
            case "CAREER_CONFIRMED" -> "Ausbildung bestätigt";
            case "CAREER_VERSION" -> "Stufe oder Punktestand hat sich geändert. Lade die Klasse neu.";
            case "CAREER_COMBAT" -> "Im Kampf ist keine Ausbildung möglich.";
            case "CAREER_TRAINER_REQUIRED" -> "Diese Ausbildung benötigt einen erreichbaren Trainer.";
            case "CAREER_COURSE_UNAVAILABLE" -> "Die Prüfung ist für diese Figur derzeit nicht verfügbar.";
            case "CAREER_PRACTICE_EARLY" -> "Die Übung ist noch nicht bereit. Lade den aktuellen Schritt neu.";
            case "CAREER_PRACTICE_TARGET", "CAREER_PRACTICE_PHASE_ENDED", "CAREER_EXERCISE_EXPIRED" -> "Der Übungsschritt ist nicht mehr verfügbar.";
            case "CAREER_UNREADABLE" -> "Die Klasse ist nicht lesbar. Lade den bestätigten Stand neu.";
            default -> "Ausbildung abgelehnt: " + reason;
        };
    }

    /** {@return whether the personal loot sheet currently owns native input} */
    private boolean lootOpen() {
        return world != null && world.loot().snapshot().open();
    }

    /** Read only the current character's claims and restore that profile's most recent attempt. */
    private void openLoot() {
        if (world == null || world.confirmed() == null) {
            return;
        }
        clearToolInput();
        lootOffset = 0;
        var remembered = lootAttempts.get(account.profile());
        values.remove(Field.LOOT_RECEIPT);
        if (remembered != null) {
            values.put(Field.LOOT_RECEIPT, remembered.attempt().order());
        }
        world.loot().open(remembered);
        drawing = null;
    }

    /** Dismiss the idle loot sheet and its original-receipt input. */
    private void closeLoot() {
        world.loot().close();
        focus(null);
        drawing = null;
    }

    /**
     * Render personally released claims and the separate action or original-receipt state.
     * @param state authoritative current loot page and confirmation
     * @param available whether the current own scene was personally confirmed
     */
    private void lootPane(DesktopLoot.Snapshot state, boolean available) {
        paint(layout.form(130, 62, 700, 491), PANEL, 1);
        text(layout.form(157, 83, 380, 35), "Persönliche Beute", 25, INK);
        if (!state.busy()) {
            button(layout.form(546, 83, 128, 34), "Neu laden", () -> turnLootPage(0), false);
            button(layout.form(684, 83, 118, 34), "Schließen", this::closeLoot, false);
        }
        if (!available) {
            text(layout.form(157, 177, 645, 35), "Warte auf den bestätigten Aufenthalt.", 17, MUTED);
            return;
        }
        lootClaims(state);
        lootResult(state);
        text(layout.form(157, 513, 642, 28), state.busy() ? "Warte auf Bestätigung …" : lootNotice(state.notice()), 15, ACCENT);
    }

    /**
     * Show only the current page of released claims and its bounded scroll and navigation controls.
     * @param state active private loot sheet
     */
    private void lootClaims(DesktopLoot.Snapshot state) {
        var list = state.list();
        if (list == null) {
            return;
        }
        text(layout.form(157, 137, 352, 24), "Kupfer " + list.getCopperBalance() + " · Erfahrung " + list.getExperience(), 16, INK);
        text(layout.form(157, 166, 178, 26), "Offene Ansprüche", 17, INK);
        if (!state.busy() && !state.unresolved() && list.getEntriesCount() > 0) {
            button(layout.form(353, 165, 144, 26), "Sammelvorschau", world.loot()::selectBatch, state.firstBatch());
        }
        var entries = list.getEntriesList();
        if (entries.isEmpty()) {
            text(layout.form(157, 180, 341, 31), "Keine offenen Ansprüche", 16, MUTED);
        }
        int first = Math.clamp(lootOffset, 0, Math.max(entries.size() - 7, 0));
        lootOffset = first;
        if (first > 0) {
            button(layout.form(506, 197, 22, 31), "▲", () -> scrollLoot(-1), false);
        }
        for (int index = first; index < Math.min(entries.size(), first + 7); index++) {
            var entry = entries.get(index);
            var box = layout.form(157, 197 + (index - first) * 34, 340, 31);
            var label = entry.getLabel() + " × " + entry.getUnits() + " · " + lootQuality(entry);
            if (state.busy() || state.unresolved()) {
                text(box, label, 15, MUTED);
            } else {
                button(box, label, () -> world.loot().select(entry), entry.equals(state.selection()));
            }
        }
        if (first + 7 < entries.size()) {
            button(layout.form(157, 436, 142, 25), "▼ Nach unten", () -> scrollLoot(1), false);
        }
        if (!state.busy()) {
            if (list.getPage() > 0) {
                button(layout.form(157, 472, 125, 29), "Vorherige Seite", () -> turnLootPage(list.getPage() - 1), false);
            }
            if (list.hasNextPage()) {
                button(layout.form(294, 472, 125, 29), "Nächste Seite", () -> turnLootPage(list.getNextPage()), false);
            }
        }
    }

    /**
     * Render the explicit current claim, same-order recovery, or most recently confirmed original result.
     * @param state current owned attempt and retrospective receipt
     */
    private void lootResult(DesktopLoot.Snapshot state) {
        text(layout.form(528, 138, 272, 26), "Originalbeleg", 18, INK);
        if (!state.busy()) {
            input(layout.form(528, 170, 272, 39), Field.LOOT_RECEIPT, "Originale Auftrags-ID");
            button(layout.form(528, 219, 152, 34), "Beleg abrufen", this::lookupLoot, false);
        }
        if (state.firstBatch()) {
            text(layout.form(528, 278, 273, 25), "Vorschau · Bis zu zehn Ansprüche", 15, INK);
            if (!state.busy()) {
                button(layout.form(528, 316, 219, 36), "Bis zu 10 abholen", () -> confirmLoot(null, true), true);
            }
        } else if (state.selection() != null) {
            var selected = state.selection();
            text(layout.form(528, 278, 273, 25), "Vorschau · " + selected.getLabel() + " × " + selected.getUnits(), 15, INK);
            if (!state.busy()) {
                button(layout.form(528, 316, 219, 36), "Anspruch abholen", () -> confirmLoot(selected, false), true);
            }
        } else if (state.unresolved() && state.attempt() != null) {
            text(layout.form(528, 278, 273, 25), "Ausstehend · " + shortKey(state.attempt().order()), 15, INK);
            if (!state.busy()) {
                button(layout.form(528, 316, 252, 36), "Denselben Auftrag wiederholen", world.loot()::retry, false);
            }
        } else if (state.receipt() != null && !"LOOT_RECEIPT_MISSING".equals(state.notice())
                && !"LOOT_REJECTED".equals(state.notice())) {
            var receipt = state.receipt();
            text(layout.form(528, 278, 273, 25), "Bestätigter Auftrag · " + shortKey(receipt.getOrder()), 15, INK);
            text(layout.form(528, 311, 273, 24), "Abgeholte Stücke: " + receipt.getClaimedCount(), 15, MUTED);
            if (receipt.getClaimedCount() == 1) {
                text(layout.form(528, 341, 273, 24), "Originalstück · " + shortKey(receipt.getClaimed(0)), 15, MUTED);
            }
        }
        if (state.more()) {
            text(layout.form(528, 400, 273, 25), "Weitere Ansprüche sind offen.", 16, ACCENT);
        }
    }

    /**
     * Display the authenticated claim quality or its durable quest requirement.
     * @param entry exact current owner claim
     * @return ordinary German registered quality label
     */
    private static String lootQuality(LootEntry entry) {
        if (entry.getRequired()) {
            return "Pflichtanspruch";
        }
        return switch (entry.getQuality()) {
            case "GREY" -> "Grau";
            case "WHITE" -> "Weiß";
            case "GREEN" -> "Grün";
            case "BLUE" -> "Blau";
            case "SILVER" -> "Silber";
            case "GOLD" -> "Gold";
            default -> "Material";
        };
    }

    /**
     * Confirm a displayed exact claim or bounded collection and remember its order under the exact profile.
     * @param selected original privately released claim attached to the rendered button
     * @param batch whether the displayed confirmation described the first eligible batch
     */
    private void confirmLoot(LootEntry selected, boolean batch) {
        var attempt = world.loot().confirm(selected, batch);
        if (attempt != null) {
            rememberLootAttempt();
            values.put(Field.LOOT_RECEIPT, attempt.order());
        }
        focus(null);
        drawing = null;
    }

    /** Remember the current attempt and whether it is still pending under the exact local profile. */
    private void rememberLootAttempt() {
        var remembered = world.loot().remembered();
        var profile = account.profile();
        if (remembered != null && profile != null) {
            lootAttempts.put(profile, remembered);
        }
    }

    /** Send an owner-only lookup for the exact text of the current original order. */
    private void lookupLoot() {
        world.loot().lookup(value(Field.LOOT_RECEIPT).strip());
        focus(null);
        drawing = null;
    }

    /**
     * Read a new server page and start at its first visible entry.
     * @param page server-issued page index
     */
    private void turnLootPage(int page) {
        lootOffset = 0;
        world.loot().page(page);
        drawing = null;
    }

    /**
     * Scroll the bounded current page without changing claim or receipt authority.
     * @param amount signed number of rows to move
     */
    private void scrollLoot(int amount) {
        lootOffset = Math.max(0, lootOffset + amount);
        drawing = null;
    }

    /**
     * Translate separate observed claim outcomes without treating a missing receipt as confirmed.
     * @param reason owner-visible status key
     * @return ordinary German result for the current tool
     */
    private static String lootNotice(String reason) {
        return switch (reason) {
            case "LOOT_PREVIEW" -> "Prüfe den bestätigten Anspruch vor der Abholung.";
            case "LOOT_PENDING" -> "Abholung gesendet. Die Bestätigung steht noch aus.";
            case "LOOT_UNCONFIRMED" -> "Abholung unbestätigt. Prüfe den Originalbeleg oder wiederhole denselben Auftrag.";
            case "LOOT_CONFIRMED" -> "Abholung bestätigt.";
            case "LOOT_ORIGINAL_RECEIPT" -> "Originalbeleg abgerufen. Die Abholung wurde bestätigt.";
            case "LOOT_REJECTED" -> "Dieser Abholauftrag wurde abgelehnt.";
            case "LOOT_FULL" -> "Abholung abgelehnt. Die Taschen sind voll.";
            case "LOOT_RECEIPT_MISSING" -> "Kein Originalbeleg für diesen Auftrag verfügbar.";
            case "LOOT_UNREADABLE" -> "Die persönlichen Ansprüche sind derzeit nicht lesbar.";
            default -> "";
        };
    }

    /**
     * Render the account HUD and profile-bounded panels.
     * @param state confirmed pieces, selected and own figures and transport status
     */
    private void worldTools(Drawing state) {
        float s = layout.scale;
        paint(new Box(0, 0, layout.width, layout.toolbar), BACK, 0);
        String session = "RESUMED".equals(state.result()) ? "Sitzung wiederaufgenommen." : preferencesNotice;
        text(new Box(18 * s, (session.isEmpty() ? 14 : 6) * s, 194 * s, 30 * s),
                state.own() == null ? "JAdventure" : state.own().getName(), 23, INK);
        if (!session.isEmpty()) {
            text(new Box(18 * s, 32 * s, 194 * s, 18 * s), session, 13, ACCENT);
        }
        button(new Box(224 * s, 9 * s, 108 * s, 35 * s), "Ansicht", this::showViewMenu, viewMenu);
        if (!world.transactions().blocksPlay()) {
            button(new Box(layout.width - 158 * s, 9 * s, 142 * s, 35 * s), "Zur Figurenwahl", this::leave, false);
        }
        if (state.wizardAvailable()) {
            button(new Box(344 * s, 9 * s, 108 * s, 35 * s), "Magier", this::openWizard, state.wizard() != null);
        }
        if (state.talkAvailable() && state.quest().authorized()) {
            long speaker = state.target().getReference();
            button(new Box(462 * s, 9 * s, 94 * s, 35 * s), "Sprechen", () -> talkQuest(speaker), false);
        }
        if (!world.transactions().blocksPlay()) {
            boolean merchant = DesktopTransactions.canMarket(state.own(), state.target());
            long target = state.target() == null || state.target().getOwn()
                    || !merchant && !"player".equals(state.target().getForm()) ? 0 : state.target().getReference();
            button(new Box(562 * s, 9 * s, 80 * s, 35 * s), merchant ? "Handel" : "Tausch",
                    () -> openTransaction(merchant ? DesktopTransactions.Tool.MARKET : DesktopTransactions.Tool.SWAP, target), false);
            button(new Box(645 * s, 9 * s, 94 * s, 35 * s), "Werkstatt",
                    () -> openTransaction(DesktopTransactions.Tool.CRAFT, 0), false);
            button(new Box(741 * s, 9 * s, 60 * s, 35 * s), "Reise",
                    () -> openTransaction(DesktopTransactions.Tool.TRAVEL, 0), false);
        }
        if (state.wizard() != null) {
            paintLayer = 16;
            paintingMenu = true;
            wizardPane(state.wizard());
            paintingMenu = false;
            return;
        }
        layout.tools.forEach((tool, box) -> {
            paintLayer += 16;
            paintingTool = tool;
            paintOpacity = panelSettings(tool).opacity() / 100f;
            panel(tool, box, state);
        });
        paintLayer += 16;
        paintingTool = null;
        paintOpacity = 1;
        var loss = state.inventory().loss();
        if (loss != renderedLoss) {
            renderedLoss = loss;
            lossConfirmFocused = false;
        }
        if (transactionOpen()) {
            paintingMenu = true;
            transactionPane(state.transactions(), state.inventory().carrying());
            paintingMenu = false;
        } else if (state.loot() != null && state.loot().open()) {
            paintingMenu = true;
            lootPane(state.loot(), state.own() != null);
            paintingMenu = false;
        } else if (state.career() != null && state.career().open()) {
            paintingMenu = true;
            careerPane(state.career(), state.inventory().carrying(), state.combat().getStep(), state.own() != null);
            paintingMenu = false;
        } else if (loss != null) {
            paintingMenu = true;
            lossPane(state.inventory());
            paintingMenu = false;
        } else if (viewMenu) {
            paintingMenu = true;
            viewOptions();
            paintingMenu = false;
        } else if (questOpen(state.quest())) {
            paintingMenu = true;
            questSheet(state.quest());
            paintingMenu = false;
        } else if (state.targetChoice() != null && state.targetChoice().open()) {
            paintingMenu = true;
            targetChoicePane(state.targetChoice());
            paintingMenu = false;
        }
    }

    /**
     * Show an authorized overlap list or the explicit action for its resolved secondary target.
     * @param state current validated choices
     */
    private void targetChoicePane(DesktopTargetChoice.View state) {
        paint(targetChoiceBox(), BACK, 1);
        text(layout.form(260, 121, 370, 30), state.action() == null ? "Ziel auswählen" : "Zielaktion", 22, INK);
        button(layout.form(596, 116, 108, 34), "Schließen", world::closeTargetChoices, false);
        if (state.action() != null) {
            var actor = state.action();
            text(layout.form(260, 165, 425, 32), state.label(actor), 19, INK);
            long reference = actor.getReference();
            button(layout.form(260, 212, 204, 38), "Annähern", () -> world.approachFromChoice(reference), false);
            if (DesktopCombatPresentation.canAttack(actor)) {
                button(layout.form(478, 212, 204, 38), "Angreifen", () -> {
                    world.attack(reference, false);
                    world.closeTargetChoices();
                }, true);
            }
            var rows = DesktopCombatPresentation.target(actor, false);
            for (int i = 1; i < rows.size(); i++) {
                var row = rows.get(i);
                text(layout.form(260, 260 + (i - 1) * 22, 425, 21), row.text(), 15, row.warning() ? ACCENT : MUTED);
            }
            return;
        }
        var choices = state.choices();
        int highlighted = Math.max(0, choices.stream().map(VisibleActor::getReference).toList().indexOf(state.highlighted()));
        final int pageSize = 6;
        int start = highlighted / pageSize * pageSize;
        for (int i = start; i < Math.min(start + pageSize, choices.size()); i++) {
            var actor = choices.get(i);
            button(layout.form(260, 160 + (i - start) * 41, 444, 36), state.label(actor),
                    () -> world.selectTargetChoice(actor.getReference()), actor.getReference() == state.highlighted());
        }
        text(layout.form(260, 413, 356, 22), "Pfeiltasten · Enter · Escape", 13, MUTED);
        if (start > 0) {
            button(layout.form(612, 407, 40, 31), "<", () -> world.moveTargetChoice(start - pageSize - highlighted), false);
        }
        if (start + pageSize < choices.size()) {
            button(layout.form(664, 407, 40, 31), ">", () -> world.moveTargetChoice(start + pageSize - highlighted), false);
        }
    }

    /**
     * Open the exact selected NPC's conversation without changing the camera.
     * @param speaker current identifying reference from the displayed scene
     */
    private void talkQuest(long speaker) {
        focus(null);
        questSheetOffset = 0;
        world.talkQuest(speaker);
    }

    /**
     * Identify the quest sheet that currently owns native input.
     * @param state current quest snapshot, or null outside a visit
     * @return whether the journal detail, dialogue or receipt sheet is open
     */
    private boolean questOpen(DesktopQuestState.Snapshot state) {
        return state != null && (questLookup || questDetails != null || state.engaged() || state.offer() != null);
    }

    /** {@return the shared paint and input rectangle of the active quest sheet} */
    private Box questSheetBox() {
        return layout.form(192, 68, 576, 464);
    }

    /**
     * Draw exactly one quest detail, conversation, offer or original receipt.
     * @param state current private quest projection
     */
    private void questSheet(DesktopQuestState.Snapshot state) {
        questSheetLimit = 0;
        paint(questSheetBox(), BACK, 1);
        String title = questLookup ? "Questbeleg" : state.offer() != null ? "Questvorschau"
                : questDetails != null ? "Aufgabe" : "Gespräch · " + state.speakerName();
        text(layout.form(217, 87, 390, 35), title, 23, INK);
        button(layout.form(623, 84, 121, 34), "Schließen", this::closeQuestSheet, false);
        text(layout.form(217, 485, 510, 26), questNotice(state.notice()), 14, ACCENT);
        if (questLookup) {
            questReceipt(state);
        } else if (!state.authorized()) {
            text(layout.form(217, 140, 510, 25), "Aufgaben werden abgeglichen.", 16, MUTED);
        } else if (state.offer() != null) {
            questOffer(state);
        } else if (questDetails != null) {
            questRun(state);
        } else {
            questOptions(state);
        }
        questSheetOffset = Math.min(questSheetOffset, questSheetLimit);
    }

    /**
     * List only the choices released for this identified conversation.
     * @param state current private conversation and offers
     */
    private void questOptions(DesktopQuestState.Snapshot state) {
        var choices = state.options();
        if (choices.isEmpty()) {
            text(layout.form(217, 143, 510, 26), state.busy() ? "Warte auf Antwort." : "Keine Gesprächsangebote.", 16, MUTED);
            return;
        }
        questSheetLimit = Math.max(0, choices.size() - 6);
        int first = Math.clamp(questSheetOffset, 0, questSheetLimit);
        for (int i = first; i < Math.min(first + 6, choices.size()); i++) {
            var choice = choices.get(i);
            button(layout.form(217, 140 + (i - first) * 47, 510, 38), questChoice(choice.getChoice()) + " · " + choice.getTitle(),
                    () -> {
                        world.quest().preview(choice);
                        questSheetOffset = 0;
                    }, false);
        }
        if (choices.size() > 6) {
            text(layout.form(217, 430, 290, 23), "Weitere Angebote mit Mausrad oder Pfeiltasten", 14, MUTED);
        }
    }

    /**
     * Present the exact authorized consequences and request a separate confirmation.
     * @param state current private offer
     */
    private void questOffer(DesktopQuestState.Snapshot state) {
        var offer = state.offer();
        text(layout.form(217, 135, 515, 30),
                questChoice(offer.getOption().getChoice()) + " · " + offer.getOption().getTitle(), 19, INK);
        String proposal = offer.getText();
        if (!offer.getStageItem().isEmpty()) {
            proposal += " · " + offer.getStageItem() + " (" + offer.getStagePiece() + ")";
        }
        questParagraph(layout.form(217, 173, 515, 102), proposal);
        text(layout.form(217, 289, 510, 23), "Erfahrung · " + offer.getExperience(), 16, INK);
        if (!offer.getFaction().isEmpty()) {
            String rank = offer.hasMembershipRankAfter() ? " · Rang " + offer.getMembershipRankAfter() : "";
            text(layout.form(217, 317, 510, 23),
                    "Ruf danach · " + offer.getFaction() + "  " + offer.getReputationAfter() + rank, 16, INK);
        }
        text(layout.form(217, 345, 510, 23), "Angebot gültig bis · " + questDate(offer.getUntilMs()), 15, MUTED);
        if (!state.busy()) {
            button(layout.form(217, 402, 169, 40), "Bestätigen", () -> confirmQuest(offer.getId()), true);
        }
        button(layout.form(404, 402, 169, 40), "Verwerfen", this::closeQuestSheet, false);
    }

    /**
     * Remember the exact order allocated by the explicit confirmation of the displayed offer.
     * @param offer exact current preview token
     */
    private void confirmQuest(String offer) {
        String before = world.quest().snapshot().receiptOrder();
        world.quest().confirm(offer);
        String order = world.quest().snapshot().receiptOrder();
        if (!order.isEmpty() && !order.equals(before)) {
            recentQuestReceipt = new QuestReceiptKey(account.profile(), order);
            questLookup = true;
            questDetails = null;
            values.put(Field.QUEST_RECEIPT, order);
            questSheetOffset = 0;
            drawing = null;
        }
    }

    /**
     * Show the current journal line and only operations available for its exact active run.
     * @param state current confirmed private journal
     */
    private void questRun(DesktopQuestState.Snapshot state) {
        var line = state.journal().stream().filter(entry -> entry.getRun().equals(questDetails)).findFirst().orElse(null);
        if (line == null) {
            text(layout.form(217, 140, 510, 26), "Diese Aufgabe ist nicht mehr verfügbar.", 16, MUTED);
            return;
        }
        text(layout.form(217, 135, 515, 30), line.getTitle(), 20, INK);
        questParagraph(layout.form(217, 173, 515, 102), line.getGoal());
        text(layout.form(217, 289, 510, 23), questProgress(line), 16, INK);
        text(layout.form(217, 317, 510, 23), "Frist · " + questDate(line.getDeadlineMs()), 15, MUTED);
        text(layout.form(217, 345, 510, 23), "Erfahrung · " + line.getExperience(), 15, MUTED);
        if (!state.busy() && ("ACTIVE".equals(line.getPhase()) || "READY".equals(line.getPhase()))) {
            button(layout.form(217, 402, 169, 40), line.getPinned() ? "Lösen" : "Anheften",
                    () -> world.quest().pin(line.getRun(), !line.getPinned()), true);
            button(layout.form(404, 402, 169, 40), "Abbruch prüfen", () -> {
                world.quest().abandon(line.getRun());
                questSheetOffset = 0;
            }, false);
        }
    }

    /**
     * Draw a read-only receipt lookup and display the exact original for that order.
     * @param state current private receipt and status
     */
    private void questReceipt(DesktopQuestState.Snapshot state) {
        if (questReceiptAvailable()) {
            input(layout.form(217, 140, 510, 43), Field.QUEST_RECEIPT, "Belegkennung");
            if (!state.busy()) {
                button(layout.form(217, 196, 160, 35), "Beleg lesen", this::readQuestReceipt, true);
            }
        } else {
            text(layout.form(217, 140, 510, 25), "Persönliche Sicht wird abgeglichen.", 15, MUTED);
        }
        var decision = state.decision();
        if (decision != null && decision.getOrder().equals(value(Field.QUEST_RECEIPT).strip())) {
            text(layout.form(217, 249, 510, 25), "Originalbeleg · " + questChoice(decision.getChoice()), 18, INK);
            text(layout.form(217, 285, 510, 22), "Gebucht · " + questDate(decision.getAtMs()), 15, MUTED);
            text(layout.form(217, 312, 510, 22), "Aufgabenlauf · " + decision.getRun(), 15, MUTED);
            text(layout.form(217, 339, 510, 22), "Erfahrung · " + decision.getExperience(), 16, INK);
            String rank = decision.hasMembershipRankAfter() ? " · Rang " + decision.getMembershipRankAfter() : "";
            text(layout.form(217, 366, 510, 22), "Ruf danach · " + decision.getReputationAfter() + rank, 16, INK);
            if (!decision.getStagePiece().isEmpty()) {
                text(layout.form(217, 393, 510, 22), "Originalstück · " + decision.getStagePiece(), 15, MUTED);
            }
        }
    }

    /** {@return whether the exact visit still has a personal view for an independent receipt lookup} */
    private boolean questReceiptAvailable() {
        return world != null && !leaving && !world.failed() && world.confirmed() != null;
    }

    /**
     * Show the original order when the server recognizes an already booked offer.
     * @param state matched private receipt, if one has arrived
     */
    private void adoptOriginalQuestOrder(DesktopQuestState.Snapshot state) {
        var decision = state.decision();
        if (questLookup && decision != null && recentQuestReceipt != null
                && recentQuestReceipt.profile().equals(account.profile())
                && recentQuestReceipt.order().equals(value(Field.QUEST_RECEIPT))
                && !decision.getOrder().equals(recentQuestReceipt.order())) {
            recentQuestReceipt = new QuestReceiptKey(account.profile(), decision.getOrder());
            values.put(Field.QUEST_RECEIPT, decision.getOrder());
            drawing = null;
        }
    }

    /**
     * Open the owner-only receipt lookup and prefill the last attempt only for the same profile.
     */
    private void openQuestReceipt() {
        focus(null);
        questDetails = null;
        questLookup = true;
        if (recentQuestReceipt != null && recentQuestReceipt.profile().equals(account.profile())) {
            values.put(Field.QUEST_RECEIPT, recentQuestReceipt.order());
        }
        drawing = null;
    }

    /** Submit a read-only search for the key entered in the original-receipt field. */
    private void readQuestReceipt() {
        if (!questReceiptAvailable()) {
            return;
        }
        String entered = value(Field.QUEST_RECEIPT).strip();
        try {
            String order = UUID.fromString(entered).toString();
            if (order.equalsIgnoreCase(entered)) {
                entered = order;
            }
        } catch (IllegalArgumentException notUuid) {
            // The quest controller reports an invalid lookup without sending it.
        }
        values.put(Field.QUEST_RECEIPT, entered);
        world.quest().receipt(entered);
        focus(null);
    }

    /** Dismiss the quest sheet and invalidate any local unconfirmed offer and contact. */
    private void closeQuestSheet() {
        questLookup = false;
        questDetails = null;
        questSheetOffset = 0;
        if (field == Field.QUEST_RECEIPT) {
            focus(null);
        }
        world.quest().closeConversation();
        drawing = null;
    }

    /**
     * Write the visible section of a potentially longer quest text without losing wrapped words.
     * @param box available modal text area
     * @param message authorized offer or goal description
     */
    private void questParagraph(Box box, String message) {
        float s = layout.scale;
        var rows = new ArrayList<String>();
        String remaining = fontText(message.replaceAll("\\p{javaWhitespace}+", " ")).strip();
        while (!remaining.isEmpty()) {
            int amount = fitText(remaining, 15, box.width(), false);
            int split = amount < remaining.length() ? remaining.lastIndexOf(' ', amount) : amount;
            if (split <= 0) {
                split = Math.max(1, amount);
            }
            rows.add(remaining.substring(0, split));
            remaining = remaining.substring(split).stripLeading();
        }
        int capacity = (int) (box.height() / (21 * s));
        questSheetLimit = Math.max(0, rows.size() - capacity);
        int first = Math.clamp(questSheetOffset, 0, questSheetLimit);
        for (int i = first; i < Math.min(first + capacity, rows.size()); i++) {
            text(new Box(box.x(), box.y() + (i - first) * 21 * s, box.width(), 21 * s), rows.get(i), 15, MUTED);
        }
        if (rows.size() > capacity) {
            text(new Box(box.x(), box.y() + box.height(), box.width(), 15 * s), "Text mit Mausrad oder Pfeiltasten scrollen", 12, MUTED);
        }
    }

    /**
     * Translate the choice shown in an authorized option, offer or receipt.
     * @param choice exact action from the quest reply
     * @return local readable name
     */
    private static String questChoice(Choice choice) {
        return switch (choice) {
            case ACCEPT -> "Annehmen";
            case COMPLETE -> "Abschließen";
            case DELIVER -> "Teil abgeben";
            case ABANDON -> "Abbrechen";
            default -> "Entscheidung";
        };
    }

    /** {@return modal rectangle used for both paint and outside-click dismissal} */
    private Box targetChoiceBox() {
        return layout.form(236, 104, 489, 348);
    }

    /** Open the wizard camera at the area window containing the confirmed player position. */
    private void openWizard() {
        var scene = world.confirmed();
        int x = scene == null ? 0 : (int) scene.terrain().eyeX();
        int y = scene == null ? 0 : (int) scene.terrain().eyeY();
        clearToolInput();
        clearWizardInput();
        wizardCameraX = x / WizardGroundSelection.SPAN * WizardGroundSelection.SPAN;
        wizardCameraY = y / WizardGroundSelection.SPAN * WizardGroundSelection.SPAN;
        world.openWizard(wizardCameraX, wizardCameraY);
    }

    /** Close the wizard window and discard its input, leaving the player camera as it was. */
    private void closeWizard() {
        world.closeWizard();
        clearWizardInput();
    }

    /** Clear transient input and exact object references from the wizard window. */
    private void clearWizardInput() {
        if (field == Field.WIZARD_TEMPLATE || field == Field.WIZARD_RECEIPT) {
            focus(null);
        }
        values.remove(Field.WIZARD_TEMPLATE);
        values.remove(Field.WIZARD_RECEIPT);
        wizardReceiptVisible = false;
        wizardCameraX = 0;
        wizardCameraY = 0;
        wizardSelection.adopt(null);
        drawing = null;
    }

    /** {@return whether the wizard modal captures the current world input} */
    private boolean wizardOpen() {
        return world != null && world.wizard().open();
    }

    /**
     * Draw the private wizard camera and the current operation controls.
     * @param state current authorized window contents
     */
    private void wizardPane(WizardDesktopState.Snapshot state) {
        paint(layout.form(30, 59, 900, 516), BACK, 1);
        text(layout.form(52, 72, 450, 30), "Magier · Bodenobjekte", 23, INK);
        button(layout.form(774, 67, 134, 34), "Schließen", this::closeWizard, false);
        var region = state.region();
        wizardSelection.adopt(region);
        if (!state.busy() && state.receipt() == null) {
            wizardReceiptVisible = false;
        }
        text(layout.form(427, 108, 465, 24), wizardStatus(state), 15, ACCENT);
        if (region != null) {
            wizardCameraX = region.getX();
            wizardCameraY = region.getY();
            text(layout.form(52, 109, 360, 24), "Bereich " + region.getArea(), 15, MUTED);
            wizardMap(region);
            if (!state.busy() && wizardReceiptVisible && state.receipt() != null) {
                wizardReceiptDetails(state.receipt());
            } else if (!state.busy() && state.preview() == null) {
                wizardNavigation(region);
                wizardTools();
            } else if (state.preview() != null) {
                wizardPreview(region.getArea(), state.preview(), state.busy());
            }
        } else if (!state.busy()) {
            button(layout.form(51, 145, 169, 35), "Bereich laden", () ->
                    world.wizardRequest(WizardGround.newBuilder().setAction(Action.REGION)
                            .setX(wizardCameraX).setY(wizardCameraY).build()), false);
        }
        if (state.receipt() != null && !state.busy() && !wizardReceiptVisible && state.preview() == null) {
            text(layout.form(427, 542, 310, 22), "Beleg " + state.receipt().getId(), 13, MUTED);
            button(layout.form(752, 534, 141, 30), "Beleg anzeigen", () -> wizardReceiptVisible = true, false);
        }
    }

    /**
     * Present the confirmed ground-tool status as a concise native message.
     * @param state current authorized content and matched reply status
     * @return visible status
     */
    private static String wizardStatus(WizardDesktopState.Snapshot state) {
        if (state.busy()) {
            return "Serverantwort wird erwartet.";
        }
        return switch (state.status()) {
            case "WIZARD_GROUND_REGION" -> "Karte zur Orientierung · Bodenobjekte auswählen";
            case "WIZARD_CONFIRM_REQUIRED" -> "Vorschau · Änderung ausdrücklich bestätigen";
            case "WIZARD_APPLIED" -> "Originalbeleg bestätigt";
            case "WIZARD_CANCELLED" -> "Vorschau verworfen";
            case "WIZARD_UNAVAILABLE" -> "Auftrag abgewiesen. Bereich neu laden und Auswahl prüfen.";
            case "WIZARD_UNCERTAIN" -> "Ausgang unklar. Originalbeleg prüfen.";
            default -> "Bodenobjekte im aktuellen Bereich";
        };
    }

    /** {@return physical square occupied by the wizard camera} */
    private Box wizardGrid() {
        return layout.form(52, 142, 352, 352);
    }

    /**
     * Paint the released region and its ground-object positions with no editable map controls.
     * @param region read-only camera region supplied by the wizard service
     */
    private void wizardMap(WizardGroundView region) {
        Box grid = wizardGrid();
        paint(grid, PANEL, 1);
        float side = grid.width() / WizardGroundSelection.SPAN;
        float tile = side * .94f;
        for (int row = 0; row < Math.min(region.getRowsCount(), WizardGroundSelection.SPAN); row++) {
            int[] columns = region.getRows(row).codePoints().limit(WizardGroundSelection.SPAN).toArray();
            for (int column = 0; column < columns.length; column++) {
                int symbol = columns[column];
                var cell = new Box(grid.x() + column * side, grid.y() + row * side, tile, tile);
                paint(cell, symbol == '#' ? CONTROL : BACK, 2);
                if (symbol != '#' && symbol != '.' && symbol != ' ') {
                    text(new Box(cell.x() + side / 4, cell.y() + side / 7, tile, tile),
                            Character.toString(symbol), 12, MUTED);
                }
            }
        }
        for (var object : region.getObjectsList()) {
            wizardMarker(grid, region, object.getX(), object.getY(), side / 2, INK);
        }
        var destination = wizardSelection.destination();
        if (destination != null) {
            wizardMarker(grid, region, destination.x(), destination.y(), side / 3, ACCENT);
        }
        text(layout.form(52, 505, 352, 22), destination == null
                ? "Ausschnitt " + region.getX() + " / " + region.getY() + " · Karte anklicken"
                : "Ziel " + destination.x() + " / " + destination.y(), 15, MUTED);
    }

    /**
     * Draw a marker only inside the released camera grid.
     * @param grid read-only camera rectangle
     * @param region released region with absolute origin
     * @param x absolute east coordinate
     * @param y absolute north coordinate
     * @param size marker side in pixels
     * @param color marker fill
     */
    private void wizardMarker(Box grid, WizardGroundView region, int x, int y, float size, ColorRGBA color) {
        int column = x - region.getX();
        int row = y - region.getY();
        if (column < 0 || column >= WizardGroundSelection.SPAN || row < 0 || row >= WizardGroundSelection.SPAN) {
            return;
        }
        float side = grid.width() / WizardGroundSelection.SPAN;
        float offset = (side - size) / 2;
        paint(new Box(grid.x() + column * side + offset, grid.y() + row * side + offset, size, size), color, 4);
    }

    /**
     * Draw bounded camera navigation independent of the player's camera.
     * @param region current region, used to disable empty navigation actions
     */
    private void wizardNavigation(WizardGroundView region) {
        if (region.getX() > 0) {
            button(layout.form(52, 533, 45, 28), "<", () -> wizardPan(-1, 0), false);
        }
        if (region.getX() + WizardGroundSelection.SPAN < region.getWidth()) {
            button(layout.form(101, 533, 45, 28), ">", () -> wizardPan(1, 0), false);
        }
        if (region.getY() > 0) {
            button(layout.form(150, 533, 45, 28), "^", () -> wizardPan(0, -1), false);
        }
        if (region.getY() + WizardGroundSelection.SPAN < region.getHeight()) {
            button(layout.form(199, 533, 45, 28), "v", () -> wizardPan(0, 1), false);
        }
        button(layout.form(253, 533, 150, 28), "Neu laden", () -> wizardPan(0, 0), false);
    }

    /**
     * Request a different wizard camera window.
     * @param east signed horizontal window step
     * @param north signed vertical window step
     */
    private void wizardPan(int east, int north) {
        if (!world.wizard().busy() && world.wizard().preview() == null && world.wizard().region() != null
                && !wizardReceiptVisible) {
            focus(null);
            world.wizardRequest(wizardSelection.pan(east, north));
        }
    }

    /** Draw the selectable ground objects, embedded piece details and explicit operation controls. */
    private void wizardTools() {
        var rows = wizardSelection.visibleObjects();
        if (rows.isEmpty()) {
            text(layout.form(427, 145, 465, 25), "Keine losen Bodenobjekte in diesem Ausschnitt", 16, MUTED);
        }
        for (int i = 0; i < rows.size(); i++) {
            var item = rows.get(i);
            button(layout.form(427, 138 + i * 30, 464, 28),
                    item.getName() + " · " + item.getX() + " / " + item.getY() + " · " + shortKey(item.getId()), () -> {
                        wizardSelection.select(item);
                        world.wizardSelect(item);
                        if (value(Field.WIZARD_TEMPLATE).isBlank()) {
                            values.put(Field.WIZARD_TEMPLATE, item.getTemplate());
                        }
                        focus(null);
                    }, item.equals(wizardSelection.object()));
        }
        if (wizardSelection.page() > 0) {
            button(layout.form(427, 264, 89, 29), "Zurück", () -> wizardSelection.page(-1), false);
        }
        if (wizardSelection.page() < wizardSelection.lastPage()) {
            button(layout.form(522, 264, 89, 29), "Weiter", () -> wizardSelection.page(1), false);
        }
        if (world.wizard().region().getTruncated()) {
            text(layout.form(620, 270, 271, 24), "Ausschnitt begrenzt", 14, MUTED);
        }
        wizardObjectDetails();
        input(layout.form(427, 370, 464, 42), Field.WIZARD_TEMPLATE, "Vorlage (item:...)");
        wizardAction(Action.PREPARE_CREATE, "Erstellen", 427, 422, 99);
        wizardAction(Action.PREPARE_MOVE, "Verschieben", 532, 422, 105);
        wizardAction(Action.PREPARE_CHANGE, "Vorlage ändern", 643, 422, 134);
        wizardAction(Action.PREPARE_REMOVE, "Löschen", 783, 422, 108);
        input(layout.form(427, 484, 317, 42), Field.WIZARD_RECEIPT, "Beleg-ID");
        button(layout.form(752, 486, 141, 37), "Beleg lesen", this::wizardReceipt, false);
    }

    /** Inspect precisely the selected ground record and its embedded piece. */
    private void wizardObjectDetails() {
        var object = wizardSelection.object();
        if (object == null) {
            text(layout.form(427, 306, 465, 24), "Bodenobjekt aus der Liste wählen", 16, MUTED);
            return;
        }
        text(layout.form(427, 298, 465, 22), "Bodenobjekt " + object.getId(), 13, INK);
        text(layout.form(427, 320, 465, 22), "Enthaltenes Stück " + object.getPieceId(), 13, INK);
        text(layout.form(427, 342, 465, 22), object.getTemplate() + " · " + object.getKind()
                + " · " + object.getUnits() + " × " + object.getUnitGrams() + " g", 13, MUTED);
    }

    /**
     * Draw a preview action when its required local inputs are present.
     * @param action typed ground mutation
     * @param title button label
     * @param x logical column
     * @param y logical row
     * @param width logical width
     */
    private void wizardAction(Action action, String title, int x, int y, int width) {
        var request = wizardSelection.prepare(action, value(Field.WIZARD_TEMPLATE));
        if (request != null) {
            button(layout.form(x, y, width, 34), title, () -> {
                focus(null);
                world.wizardRequest(request);
            }, false);
        }
    }

    /**
     * Present a server-issued draft and require an explicit action for its exact identity.
     * @param area current authorized area identity
     * @param proposal authoritative draft already validated by the server
     * @param busy whether another request is in flight
     */
    private void wizardPreview(String area, WizardGroundProposal proposal, boolean busy) {
        wizardEffect(proposal);
        text(layout.form(427, 285, 465, 22), "Vorschau " + proposal.getId(), 13, MUTED);
        text(layout.form(427, 308, 465, 20), "Gültig bis " + proposal.getUntil(), 13, MUTED);
        if (!busy) {
            button(layout.form(427, 333, 159, 36), "Bestätigen", () -> world.wizardRequest(WizardGround.newBuilder()
                    .setAction(Action.CONFIRM).setArea(area).setProposal(proposal.getId()).build()), true);
            button(layout.form(593, 333, 137, 36), "Verwerfen", () -> world.wizardRequest(WizardGround.newBuilder()
                    .setAction(Action.CANCEL).build()), false);
        }
    }

    /**
     * Show the recorded effect and identity of a durable receipt.
     * @param receipt committed original returned from the current area's store
     */
    private void wizardReceiptDetails(WizardGroundProposal receipt) {
        wizardEffect(receipt);
        text(layout.form(427, 285, 465, 22), "Originalbeleg " + receipt.getId(), 13, MUTED);
        button(layout.form(427, 333, 169, 36), "Zu Bodenobjekten", () -> wizardReceiptVisible = false, false);
    }

    /**
     * Display only the exact affected object, template and destination released by the server.
     * @param effect authoritative preview or original result
     */
    private void wizardEffect(WizardGroundProposal effect) {
        String verb = switch (effect.getAction()) {
            case PREPARE_CREATE -> "Bodenobjekt erstellen";
            case PREPARE_MOVE -> "Bodenobjekt verschieben";
            case PREPARE_CHANGE -> "Vorlage ändern";
            case PREPARE_REMOVE -> "Bodenobjekt administrativ löschen";
            default -> "Vorgeschlagener Eingriff";
        };
        text(layout.form(427, 150, 465, 34), verb, 20, INK);
        text(layout.form(427, 193, 465, 26), "Objekt " + effect.getTarget(), 14, INK);
        if (!effect.getTemplate().isEmpty()) {
            text(layout.form(427, 222, 465, 24), "Vorlage " + effect.getTemplate(), 14, MUTED);
        }
        if (effect.hasX() && effect.hasY()) {
            text(layout.form(427, 252, 465, 24), "Ziel " + effect.getX() + " / " + effect.getY(), 14, MUTED);
        }
    }

    /** Request the original receipt for the active area and the explicitly entered ID. */
    private void wizardReceipt() {
        String receipt = value(Field.WIZARD_RECEIPT).strip();
        if (!receipt.isEmpty()) {
            wizardReceiptVisible = true;
            focus(null);
            world.wizardRequest(WizardGround.newBuilder().setAction(Action.RECEIPT)
                    .setArea(world.wizard().region().getArea()).setProposal(receipt).build());
        }
    }

    /** Draw the modal tool list and settings for the selected tool. */
    private void viewOptions() {
        paint(layout.form(151, 63, 658, 476), BACK, 1);
        text(layout.form(170, 76, 254, 24), "Ansicht", 20, INK);
        button(layout.form(388, 72, 128, 30), "Beute", this::openLoot, false);
        button(layout.form(525, 72, 128, 30), "Klasse", this::openCareer, false);
        button(layout.form(663, 72, 131, 30), "Schließen", this::closeViewMenu, false);
        Tool[] tools = Tool.values();
        int start = viewToolPage * VIEW_TOOL_PAGE_SIZE;
        for (int i = start; i < Math.min(start + VIEW_TOOL_PAGE_SIZE, tools.length); i++) {
            Tool tool = tools[i];
            int y = 113 + 28 * (i - start);
            boolean visible = dock(tool) != Dock.HIDDEN;
            socialButton(layout.form(170, y, 142, 25), label(tool), () -> menuTool = tool, tool == menuTool);
            socialButton(layout.form(318, y, 110, 25), visible ? "Schließen" : "Öffnen", () -> {
                changeTool(tool, Panel::toggleVisibility);
                if (dock(tool) != Dock.HIDDEN) {
                    focusTool(tool);
                } else if (focusedTool == tool) {
                    focusedTool = null;
                }
            }, visible);
        }
        int lastPage = (tools.length - 1) / VIEW_TOOL_PAGE_SIZE;
        if (viewToolPage > 0) {
            socialButton(layout.form(170, 451, 88, 25), "< Zurück", () -> changeViewPage(-1), false);
        }
        text(layout.form(266, 455, 56, 20), (viewToolPage + 1) + "/" + (lastPage + 1), 13, MUTED);
        if (viewToolPage < lastPage) {
            socialButton(layout.form(340, 451, 88, 25), "Weiter >", () -> changeViewPage(1), false);
        }
        panelOptions(panelSettings(menuTool));
        button(layout.form(170, 485, 258, 35), "Zurücksetzen", this::resetLayout, false);
    }

    /**
     * Change the visible page without moving keyboard focus or choosing a tool.
     * @param delta signed page change
     */
    private void changeViewPage(int delta) {
        viewToolPage = Math.clamp(viewToolPage + delta, 0, (Tool.values().length - 1) / VIEW_TOOL_PAGE_SIZE);
        drawing = null;
    }

    /**
     * Draw fixed settings controls for the selected tool.
     * @param options current arrangement of the selected tool
     */
    private void panelOptions(Panel options) {
        text(layout.form(451, 113, 320, 27), label(menuTool), 18, INK);
        button(layout.form(451, 151, 151, 34), "Fokus", () -> {
            if (dock(menuTool) == Dock.HIDDEN) {
                changeTool(menuTool, Panel::toggleVisibility);
            }
            focusTool(menuTool);
            closeViewMenu();
        }, false);
        dockOption(Dock.LEFT, "Links", 451, 201);
        dockOption(Dock.RIGHT, "Rechts", 616, 201);
        dockOption(Dock.BOTTOM, "Unten", 451, 242);
        dockOption(Dock.FLOATING, "Frei", 616, 242);
        button(layout.form(451, 301, 151, 34), "Größe " + options.size() + " %", () ->
                changeTool(menuTool, panel -> panel.withSize(nextSize(panel.size()))), false);
        button(layout.form(616, 301, 151, 34), "Deckkraft " + options.opacity() + " %", () ->
                changeTool(menuTool, panel -> panel.withOpacity(nextOpacity(panel.opacity()))), false);
        button(layout.form(451, 344, 151, 34), options.collapsed() ? "Ausklappen" : "Einklappen", () ->
                changeTool(menuTool, panel -> panel.withCollapsed(!panel.collapsed())), options.collapsed());
        Dock placement = options.dock() == Dock.HIDDEN ? options.previousDock() : options.dock();
        if (placement != Dock.FLOATING) {
            button(layout.form(616, 344, 151, 34), options.grouped() ? "Gruppe lösen" : "Gruppieren", () -> {
                changeTool(menuTool, panel -> panel.withGrouped(!panel.grouped()));
                if (dock(menuTool) != Dock.HIDDEN) {
                    focusTool(menuTool);
                }
            }, options.grouped());
        }
        if (options.dock() == Dock.FLOATING) {
            text(layout.form(451, 396, 316, 24), "Zum Verschieben Titelleiste ziehen.", 14, MUTED);
        }
    }

    /**
     * Draw one explicit dock choice for the selected tool.
     * @param dock chosen position
     * @param title visible action label
     * @param x logical form column
     * @param y logical form row
     */
    private void dockOption(Dock dock, String title, int x, int y) {
        button(layout.form(x, y, 151, 34), title, () -> {
            changeTool(menuTool, panel -> panel.withDock(dock));
            focusTool(menuTool);
        }, dock(menuTool) == dock);
    }

    /**
     * Cycle supported panel sizes.
     * @param size current scale as percent
     * @return next size
     */
    private static int nextSize(int size) {
        return size < 100 ? 100 : size < 125 ? 125 : 80;
    }

    /**
     * Cycle supported opacity values.
     * @param opacity current opacity as percent
     * @return next opacity
     */
    private static int nextOpacity(int opacity) {
        return opacity < 65 ? 65 : opacity < 100 ? 100 : 35;
    }

    /**
     * Draw one tool and its confirmed contents in its current dock.
     * @param tool panel type
     * @param box available physical rectangle
     * @param state latest authorized presentation
     */
    private void panel(Tool tool, Box box, Drawing state) {
        float s = layout.scale;
        paint(box, PANEL, 1);
        panelHeader(tool, box);
        if (panelSettings(tool).collapsed() || box.height() < 73 * s) {
            return;
        }
        switch (tool) {
            case INVENTAR -> legacyInventory(box, state.inventory(), "carried");
            case AUSRUESTUNG -> legacyInventory(box, state.inventory(), "equipped");
            case TASCHEN -> bags(box, state.inventory());
            case KURZBEFEHLE -> shortcuts(box, state.inventory());
            case WERTE -> privateRows(tool, box, ratingRows(state.combat(), state.practice()), ratingsOffset, "Keine bestätigten Werte");
            case EFFEKTE -> privateRows(tool, box, state.effects(), effectsOffset, "Keine aktiven Effekte");
            case CHARAKTER -> panelRows(box, state.character(), "Keine bestätigte Figur");
            case UMGEBUNG -> panelRows(box, state.surroundings(), "Keine freigegebenen Beobachtungen");
            case EREIGNISSE -> combatEvents(box, state.events());
            case KARTE -> personalMap(box, state.terrain(), state.quest().guides());
            case GRUPPE -> groupPane(box, state.social());
            case CHAT -> chatPane(box, state.social());
            case JOURNAL, AUFGABEN, FRAKTIONEN -> questTool(tool, box, state.quest());
            case ZIEL -> combatTarget(box, state.target(), state.targetWithdrawn());
            case STATUS -> combatStatus(box, state.combat(), state.own(), state.shortcuts());
        }
    }

    /**
     * Show currently confirmed own resources and phases with one exact actionable control.
     * @param panel containing status tool
     * @param state current visit's private combat snapshot
     * @param own current actor confirmed as the account owner's character
     * @param shortcuts current owner-only ranked ability controls
     */
    private void combatStatus(Box panel, CombatState state, VisibleActor own, List<DesktopCombatState.Shortcut> shortcuts) {
        var body = socialInterior(panel, Tool.STATUS);
        var rows = new ArrayList<>(DesktopCombatPresentation.status(state));
        if (!rows.isEmpty() && own != null && state.getHealth() > 0) {
            rows.add(new Row(DesktopCombatPresentation.phase(own), false));
            String gesture = DesktopCombatPresentation.gesture(own);
            if (!gesture.isEmpty()) {
                rows.add(new Row(gesture, false));
            }
        }
        var footer = combatFooter(body, layout.scale);
        boolean action = false;
        if (footer != null) {
            if (DesktopCombatState.revivalAvailable(state)) {
                String offer = state.getRevivalOffer();
                socialButton(footer, "Wiederkehren", () -> world.revive(offer), true);
                action = true;
            } else if (state.getHealth() > 0) {
                String order = DesktopCombatState.latestPending(state);
                if (!order.isEmpty()) {
                    socialButton(footer, "Abbrechen", () -> world.cancelAttack(order), true);
                    action = true;
                }
            }
        }
        shortcuts.stream().map(DesktopCombatPresentation::shortcut).forEach(rows::add);
        Box rowArea = action ? above(body, footer) : body;
        Box shortcutFooter = shortcuts.isEmpty() ? null : combatFooter(rowArea, layout.scale);
        if (shortcutFooter != null && shortcutFooter.width() >= shortcuts.size() * 85 * layout.scale) {
            combatShortcuts(shortcutFooter, shortcuts);
            rowArea = above(rowArea, shortcutFooter);
        }
        combatRows(Tool.STATUS, rowArea, rows, "Keine bestätigten Ressourcen");
    }

    /**
     * Offer binding or immediate use of each exact confirmed ability.
     * @param footer area reserved below the combat status rows
     * @param shortcuts current owner-only candidates or active bindings
     */
    private void combatShortcuts(Box footer, List<DesktopCombatState.Shortcut> shortcuts) {
        float gap = 4 * layout.scale;
        float width = (footer.width() - gap * (shortcuts.size() - 1)) / shortcuts.size();
        for (int index = 0; index < shortcuts.size(); index++) {
            var shortcut = shortcuts.get(index);
            var button = new Box(footer.x() + index * (width + gap), footer.y(), width, footer.height());
            if (shortcut.bound()) {
                socialButton(button, shortcut.key() + " nutzen",
                        () -> world.useCombatShortcut(shortcut.key(), shortcut.ability()), true);
            } else {
                socialButton(button, shortcut.key() + " belegen", () -> {
                    world.bindCombatShortcut(shortcut);
                    drawing = null;
                }, false);
            }
        }
    }

    /**
     * Show only the current identifying target's hints and exact available actions.
     * @param panel containing target tool
     * @param actor currently selected, personally identified actor, or null
     * @param withdrawn whether the previous target lost its personally identifying reference
     */
    private void combatTarget(Box panel, VisibleActor actor, boolean withdrawn) {
        long target = DesktopCombatPresentation.identified(actor) ? actor.getReference() : 0;
        if (target != combatTargetReference) {
            combatTargetReference = target;
            combatOffsets.remove(Tool.ZIEL);
        }
        var body = socialInterior(panel, Tool.ZIEL);
        var footer = combatFooter(body, layout.scale);
        boolean action = target != 0 && footer != null;
        if (action) {
            if (DesktopCombatPresentation.canAttack(actor) && footer.width() >= 156 * layout.scale) {
                float gap = 4 * layout.scale;
                float half = (footer.width() - gap) / 2;
                socialButton(new Box(footer.x(), footer.y(), half, footer.height()), "Annähern", () -> world.approach(target), false);
                socialButton(new Box(footer.x() + half + gap, footer.y(), half, footer.height()), "Angreifen",
                        () -> world.attack(target, false), true);
            } else {
                socialButton(footer, "Annähern", () -> world.approach(target), false);
            }
        }
        combatRows(Tool.ZIEL, action ? above(body, footer) : body,
                DesktopCombatPresentation.target(actor, withdrawn), "Kein Ziel gewählt");
    }

    /**
     * Draw the local category selector and scrollable bounded confirmed feedback.
     * @param panel containing event tool
     * @param events latest events released to the current visit only
     */
    private void combatEvents(Box panel, List<DesktopCombatState.Event> events) {
        var body = socialInterior(panel, Tool.EREIGNISSE);
        float s = layout.scale;
        if (body.width() < 86 * s || body.height() < 44 * s) {
            combatRows(Tool.EREIGNISSE, body, List.of(), "Mehr Platz für die Ereignisse");
            return;
        }
        float arrow = 24 * s;
        socialButton(new Box(body.x(), body.y(), arrow, 24 * s), "<", () -> changeCombatFilter(-1), false);
        socialButton(new Box(body.x() + body.width() - arrow, body.y(), arrow, 24 * s), ">", () -> changeCombatFilter(1), false);
        text(new Box(body.x() + arrow + 4 * s, body.y() + 4 * s, body.width() - 2 * arrow - 8 * s, 19 * s),
                combatFilter.label(), 13, INK);
        var log = new Box(body.x(), body.y() + 26 * s, body.width(), body.height() - 26 * s);
        combatRows(Tool.EREIGNISSE, log, DesktopCombatPresentation.events(events, combatFilter), "Keine bestätigten Ereignisse");
    }

    /**
     * Draw only complete rows from the current visible slice of one combat tool.
     * @param tool exact owning pane
     * @param body available row area inside the pane
     * @param rows authorized rows for the current tool and selection
     * @param empty placeholder used when the current projection has no rows
     */
    private void combatRows(Tool tool, Box body, List<Row> rows, String empty) {
        float height = 18 * layout.scale;
        int count = Math.max(0, (int) (body.height() / height));
        var shown = rows.isEmpty() ? List.of(new Row(empty, false)) : rows;
        int offset = Math.clamp(combatOffsets.getOrDefault(tool, 0), 0, Math.max(0, shown.size() - count));
        combatOffsets.put(tool, offset);
        for (int i = 0; i < Math.min(count, shown.size() - offset); i++) {
            var row = shown.get(i + offset);
            text(new Box(body.x(), body.y() + i * height, body.width(), height), row.text(), 14, row.warning() ? ACCENT : MUTED);
        }
    }

    /**
     * Reserve a combat action only where it and a preceding text row fit inside the panel body.
     * @param body width and height remaining under the panel header
     * @param scale logical to physical pixel scale
     * @return bounded footer area or null when the user needs to expand the dock
     */
    static Box combatFooter(Box body, float scale) {
        if (body.width() < 86 * scale || body.height() < 43 * scale) {
            return null;
        }
        float height = 25 * scale;
        return new Box(body.x(), body.y() + body.height() - height, body.width(), height);
    }

    /**
     * Trim a panel body so text remains above a bottom action control.
     * @param body current row and control area
     * @param footer confirmed control rectangle
     * @return row area alongside the control
     */
    private static Box above(Box body, Box footer) {
        return new Box(body.x(), body.y(), body.width(), footer.y() - body.y());
    }

    /**
     * Cycle the local event category and start at its newest row.
     * @param delta relative category movement
     */
    private void changeCombatFilter(int delta) {
        combatFilter = combatFilter.move(delta);
        combatOffsets.remove(Tool.EREIGNISSE);
        drawing = null;
    }

    /**
     * Scroll one combat tool without affecting the world camera or other panes.
     * @param tool active combat pane
     * @param delta movement within the current confirmed rows
     */
    private void scrollCombat(Tool tool, int delta) {
        combatOffsets.compute(tool, (ignored, offset) -> offset == null ? Math.max(0, delta) : Math.max(0, offset + delta));
        drawing = null;
    }

    /**
     * Paint one of the independently dockable quest tools with controls contained in its own bounds.
     * @param tool journal, pinned tasks or factions
     * @param panel containing dock or floating rectangle
     * @param state current private quest projection
     */
    private void questTool(Tool tool, Box panel, DesktopQuestState.Snapshot state) {
        float s = layout.scale;
        var body = socialInterior(panel, tool);
        if (body.width() < 150 * s || body.height() < 75 * s) {
            panelRows(panel, List.of(), "Mehr Platz für " + label(tool));
        } else if (!state.authorized()) {
            float messageY = body.y();
            if (tool == Tool.JOURNAL && questReceiptAvailable()) {
                questReceiptSearch(body);
                messageY += 30 * s;
            }
            text(new Box(body.x(), messageY, body.width(), 23 * s),
                    state.notice().isEmpty() ? "Aufgaben werden abgeglichen." : questNotice(state.notice()), 13, MUTED);
        } else if (tool == Tool.FRAKTIONEN) {
            questFactions(body, state);
        } else {
            questList(body, tool, state);
        }
    }

    /**
     * List confirmed journal or pinned runs. Clicking an exact row opens that run's details.
     * @param body available content rectangle
     * @param tool active quest tool
     * @param state current private journal and guidance
     */
    private void questList(Box body, Tool tool, DesktopQuestState.Snapshot state) {
        float s = layout.scale;
        boolean pinned = tool == Tool.AUFGABEN;
        var entries = pinned ? state.journal().stream().filter(QuestLine::getPinned).toList() : state.journal();
        float top = body.y();
        float bottom = body.y() + body.height();
        if (!pinned) {
            questReceiptSearch(body);
            top += 30 * s;
        }
        String feedback = questNotice(state.notice());
        if (!feedback.isEmpty() && !"QUEST_TALK".equals(state.notice()) && !"QUEST_PREVIEW".equals(state.notice())) {
            bottom -= 17 * s;
            text(new Box(body.x(), bottom, body.width(), 17 * s), feedback, 12, ACCENT);
        }
        if (entries.isEmpty()) {
            if (top + 18 * s <= bottom) {
                text(new Box(body.x(), top, body.width(), 18 * s),
                        pinned ? "Keine angehefteten Aufgaben" : "Noch keine Aufgaben", 13, MUTED);
            }
            return;
        }
        boolean inlineDeadline = pinned && bottom - top >= 73 * s;
        float rowHeight = (pinned ? inlineDeadline ? 73 : 58 : 43) * s;
        int rows = (int) Math.max(0, (bottom - top) / rowHeight);
        if (rows == 0) {
            if (top + 18 * s <= bottom) {
                text(new Box(body.x(), top, body.width(), 18 * s), "Mehr Platz für die Aufgabenliste", 13, MUTED);
            }
            return;
        }
        int first = Math.clamp(questOffsets.getOrDefault(tool, 0), 0, Math.max(0, entries.size() - rows));
        for (int i = first; i < Math.min(first + rows, entries.size()); i++) {
            var entry = entries.get(i);
            float y = top + (i - first) * rowHeight;
            socialButton(new Box(body.x(), y, body.width(), 24 * s), entry.getTitle(), () -> openQuestRun(entry.getRun()), false);
            text(new Box(body.x(), y + 25 * s, body.width(), 16 * s), questProgress(entry), 13, MUTED);
            if (pinned) {
                float hintY = y + 41 * s;
                if (inlineDeadline) {
                    text(new Box(body.x(), hintY, body.width(), 16 * s), questDate(entry.getDeadlineMs()), 12, MUTED);
                    hintY += 16 * s;
                }
                if (entries.size() == state.guides().size()) {
                    text(new Box(body.x(), hintY, body.width(), 16 * s), questGuide(state.guides().get(i)), 12, ACCENT);
                }
            }
        }
    }

    /**
     * Draw the same receipt entry point independently of the journal's most recent result.
     * @param body available journal rectangle
     */
    private void questReceiptSearch(Box body) {
        socialButton(new Box(body.x(), body.y(), body.width(), 25 * layout.scale),
                "Beleg suchen", this::openQuestReceipt, false);
    }

    /**
     * Open the exact selected run rather than binding controls to a journal index.
     * @param run originally rendered personal run UUID
     */
    private void openQuestRun(String run) {
        questDetails = run;
        questLookup = false;
        questSheetOffset = 0;
        focus(null);
    }

    /**
     * Show faction standing from exactly the confirmed server page.
     * @param body available content area
     * @param state current faction rows and paging information
     */
    private void questFactions(Box body, DesktopQuestState.Snapshot state) {
        float s = layout.scale;
        float bottom = body.y() + body.height();
        boolean paging = state.factionPage() > 0 || state.nextFactionPage() != null;
        if (paging) {
            float y = bottom - 25 * s;
            float width = (body.width() - 6 * s) / 2;
            if (state.factionPage() > 0) {
                int previousPage = state.factionPage() - 1;
                socialButton(new Box(body.x(), y, width, 25 * s), "Zurück", () -> changeFactionPage(previousPage), false);
            }
            if (state.nextFactionPage() != null) {
                int nextPage = state.nextFactionPage();
                socialButton(new Box(body.x() + width + 6 * s, y, width, 25 * s), "Weiter", () -> changeFactionPage(nextPage), false);
            }
            bottom -= 29 * s;
        }
        var factions = state.factions();
        if (factions.isEmpty()) {
            text(new Box(body.x(), body.y(), body.width(), 18 * s), "Keine Fraktionen bekannt", 13, MUTED);
            return;
        }
        int rows = Math.max(1, (int) ((bottom - body.y()) / (21 * s)));
        int first = Math.clamp(questOffsets.getOrDefault(Tool.FRAKTIONEN, 0), 0, Math.max(0, factions.size() - rows));
        for (int i = first; i < Math.min(first + rows, factions.size()); i++) {
            var faction = factions.get(i);
            float y = body.y() + (i - first) * 21 * s;
            String name = faction.getFaction();
            if (faction.getMembershipRank() > 0) {
                name += " · Rang " + faction.getMembershipRank();
            }
            text(new Box(body.x(), y, body.width() - 61 * s, 21 * s), name, 13, INK);
            text(new Box(body.x() + body.width() - 58 * s, y, 58 * s, 21 * s),
                    Integer.toString(faction.getReputation()), 13, ACCENT);
        }
    }

    /**
     * Ask for the exact faction page and return the viewport to the first row.
     * @param page zero-based authorized page number
     */
    private void changeFactionPage(int page) {
        questOffsets.remove(Tool.FRAKTIONEN);
        world.quest().factionPage(page);
    }

    /**
     * Describe a personally released hint without promising an exact location for a coarse hint.
     * @param guide one server-provided guidance form
     * @return player-facing hint without raw coordinate text
     */
    private static String questGuide(QuestGuide guide) {
        if (guide.hasExploredCell()) {
            return "Persönlich bekannter Zielpunkt";
        }
        return switch (guide.getDirection()) {
            case 1 -> "Richtung Norden";
            case 2 -> "Richtung Nordosten";
            case 3 -> "Richtung Osten";
            case 4 -> "Richtung Südosten";
            case 5 -> "Richtung Süden";
            case 6 -> "Richtung Südwesten";
            case 7 -> "Richtung Westen";
            case 8 -> "Richtung Nordwesten";
            case 9 -> "Ziel in diesem Gebiet";
            case 10 -> "Ziel in einem anderen Gebiet";
            default -> "";
        };
    }

    /**
     * Summarize the confirmed current phase and count from a private quest line.
     * @param line exact personal assignment record
     * @return local readable progress
     */
    private static String questProgress(QuestLine line) {
        String phase = switch (line.getPhase()) {
            case "ACTIVE" -> "Offen";
            case "READY" -> "Abgabebereit";
            case "COMPLETED" -> "Abgeschlossen";
            case "ABANDONED" -> "Abgebrochen";
            case "EXPIRED" -> "Abgelaufen";
            default -> "Aufgabe";
        };
        String progress = phase + " · " + line.getProgress() + "/" + line.getRequired();
        if (line.getDeliveriesRequired() == 0) {
            return progress;
        }
        String letter = line.getLetterPending() ? " · Brief ausstehend" : "";
        return progress + " · Abgaben " + line.getDelivered() + "/" + line.getDeliveriesRequired() + letter;
    }

    /**
     * Label a positive server timestamp consistently across the offer, journal and receipt.
     * @param milliseconds released UTC instant in milliseconds
     * @return displayed UTC time or unknown marker
     */
    private static String questDate(long milliseconds) {
        return milliseconds > 0 ? QUEST_TIME.format(Instant.ofEpochMilli(milliseconds)) : "";
    }

    /**
     * Translate known personal quest feedback.
     * @param code bounded controller status
     * @return player-readable message or empty text
     */
    private static String questNotice(String code) {
        return switch (code) {
            case "QUEST_UNAVAILABLE" -> "Die Questaktion ist nicht verfügbar.";
            case "QUEST_BUSY" -> "Warte auf die laufende Questaktion.";
            case "QUEST_CONTACT_LOST" -> "Gesprächspartner nicht mehr erreichbar.";
            case "QUEST_OFFER_EXPIRED" -> "Das Angebot ist abgelaufen.";
            case "QUEST_CONFIRMED" -> "Entscheidung bestätigt.";
            case "QUEST_RECEIPT" -> "Originalbeleg geladen.";
            case "QUEST_PINS_SAVED" -> "Anheftung bestätigt.";
            case "QUEST_RECEIPT_REQUIRED" -> "Gültige Belegkennung eingeben.";
            default -> "";
        };
    }

    /**
     * Show confirmed membership and exact incoming offers independently of the chat.
     * @param panel containing dock or floating rectangle
     * @param state current social projection
     */
    private void groupPane(Box panel, DesktopSocialState.Snapshot state) {
        float s = layout.scale;
        var body = socialInterior(panel, Tool.GRUPPE);
        var offers = state.offers();
        var people = state.members();
        boolean stacked = !people.isEmpty() && body.width() < 203 * s;
        float invitationOffset = stacked ? (SOCIAL_CONTROL + 4) * s : 0;
        if (!state.authorized() || body.width() < GROUP_WIDTH * s || body.height() < 65 * s + invitationOffset) {
            panelRows(panel, List.of(), state.authorized() ? "Mehr Platz für die Gruppe"
                    : socialLoading(state.groupNotice(), "Gruppe wird abgeglichen"));
            return;
        }
        float end = body.y() + body.height();
        float composer = end - SOCIAL_CONTROL * s;
        float invitationY = composer - invitationOffset;
        float status = invitationY - 17 * s;
        int count = offers.size() + people.size();
        int start = Math.clamp(groupOffset, 0, Math.max(0, count - 1));
        float y = body.y();
        for (int i = start; i < count; i++) {
            boolean offer = i < offers.size();
            float rowHeight = (offer ? 43 : 20) * s;
            if (y + rowHeight > status) {
                break;
            }
            if (offer) {
                groupOffer(new Box(body.x(), y, body.width(), rowHeight), offers.get(i));
            } else {
                text(new Box(body.x(), y, body.width(), rowHeight), memberLabel(people.get(i - offers.size())), 13, INK);
            }
            y += rowHeight;
        }
        if (count == 0) {
            text(new Box(body.x(), y, body.width(), 16 * s), "Keine Gruppe", 13, MUTED);
        } else if (y == body.y()) {
            text(new Box(body.x(), y, body.width(), 16 * s), "Mehr Platz für die Zeile", 13, MUTED);
        }
        text(new Box(body.x(), status, body.width(), 16 * s), socialNotice(state.groupNotice()), 12, ACCENT);
        float right = body.x() + body.width();
        if (!people.isEmpty()) {
            var leave = new Box(right - 82 * s, composer, 82 * s, SOCIAL_CONTROL * s);
            socialButton(leave, "Verlassen", () -> world.social().leave(), false);
            if (!stacked) {
                right -= 86 * s;
            }
        }
        float nameWidth = right - body.x() - 69 * s;
        socialInput(new Box(body.x(), invitationY, nameWidth, SOCIAL_CONTROL * s), Field.GROUP_NAME,
                nameWidth >= 86 * s ? "Figurenname" : "Name");
        socialButton(new Box(right - 65 * s, invitationY, 65 * s, SOCIAL_CONTROL * s),
                "Einladen", this::invite, false);
    }

    /**
     * Attach both decisions to the as-rendered invitation identifier.
     * @param row fitting panel rectangle
     * @param offer exact released invitation or admission request
     */
    private void groupOffer(Box row, DesktopSocialState.Offer offer) {
        float s = layout.scale;
        text(new Box(row.x(), row.y(), row.width(), 16 * s),
                (offer.request() ? "Anfrage von " : "Einladung von ") + offer.sender(), 13, INK);
        float half = (row.width() - 4 * s) / 2;
        socialButton(new Box(row.x(), row.y() + 16 * s, half, SOCIAL_CONTROL * s),
                "Annehmen", () -> world.social().accept(offer.id()), true);
        socialButton(new Box(row.x() + half + 4 * s, row.y() + 16 * s, half, SOCIAL_CONTROL * s),
                "Ablehnen", () -> world.social().decline(offer.id()), false);
    }

    /**
     * Format live member facts only when the server confirms the member is connected.
     * @param member confirmed group row
     * @return bounded group caption
     */
    private static String memberLabel(DesktopSocialState.Member member) {
        String name = member.name() + (member.leader() ? " · Leitung" : "");
        if (!member.connected()) {
            return name + " · getrennt";
        }
        return name + (member.combat() ? " · Kampf" : "") + " · " + member.health() + "/" + member.maxHealth();
    }

    /** Queue an explicit invitation for the complete locally entered name. */
    private void invite() {
        world.social().invite(value(Field.GROUP_NAME));
    }

    /**
     * Show the current visit's delivered chat and independent composer.
     * @param panel containing dock or floating rectangle
     * @param state current authorized messages and local composer
     */
    private void chatPane(Box panel, DesktopSocialState.Snapshot state) {
        float s = layout.scale;
        var body = socialInterior(panel, Tool.CHAT);
        if (!state.authorized() || body.width() < CHAT_WIDTH * s || body.height() < 75 * s) {
            String notice = "CHAT_SEND_UNCERTAIN".equals(state.chatNotice()) ? state.chatNotice() : state.groupNotice();
            panelRows(panel, List.of(), state.authorized() ? "Mehr Platz für den Chat"
                    : socialLoading(notice, "Chat wird abgeglichen"));
            return;
        }
        float control = (body.height() < 85 * s ? 22 : SOCIAL_CONTROL) * s;
        chatModes(body, state, control);
        float composer = body.y() + body.height() - control;
        float notice = composer - 13 * s;
        float logTop = body.y() + control + 2 * s;
        String feedback = socialNotice(state.chatNotice());
        float logBottom = feedback.isEmpty() ? composer : notice;
        chatLog(new Box(body.x(), logTop, body.width(), Math.max(0, logBottom - logTop)), state.messages());
        if (!feedback.isEmpty()) {
            text(new Box(body.x(), notice, body.width(), 13 * s), feedback, 12, ACCENT);
        }
        socialInput(new Box(body.x(), composer, body.width() - 66 * s, control),
                Field.CHAT_BODY, "Nachricht");
        socialButton(new Box(body.x() + body.width() - 62 * s, composer, 62 * s, control),
                "Senden", () -> world.social().send(), true);
    }

    /**
     * Choose a channel and, in direct mode, edit the exact recipient and mute rule.
     * @param body available chat interior
     * @param state current composer selection
     * @param height control height in physical pixels
     */
    private void chatModes(Box body, DesktopSocialState.Snapshot state, float height) {
        float s = layout.scale;
        float x = body.x();
        float right = x + body.width();
        if (body.width() >= 410 * s) {
            for (Channel channel : List.of(Channel.LOCAL, Channel.GROUP, Channel.DIRECT)) {
                socialButton(new Box(x, body.y(), 62 * s, height), channelLabel(channel),
                        () -> chooseChannel(channel), state.channel() == channel);
                x += 66 * s;
            }
        } else {
            Channel next = switch (state.channel()) {
                case LOCAL -> Channel.GROUP;
                case GROUP -> Channel.DIRECT;
                default -> Channel.LOCAL;
            };
            socialButton(new Box(x, body.y(), 70 * s, height), channelLabel(state.channel()) + " >",
                    () -> chooseChannel(next), true);
            x += 74 * s;
        }
        if (state.channel() == Channel.DIRECT) {
            float muteWidth = 75 * s;
            float nameWidth = right - x - muteWidth - 4 * s;
            if (nameWidth >= 48 * s) {
                socialInput(new Box(x, body.y(), nameWidth, height), Field.CHAT_RECIPIENT,
                        nameWidth >= 82 * s ? "Empfänger" : "An");
                String recipient = state.recipient();
                boolean muted = state.ignored().contains(recipient.toLowerCase(Locale.ROOT));
                socialButton(new Box(right - muteWidth, body.y(), muteWidth, height), muted ? "Erlauben" : "Ignorieren",
                        () -> changeIgnored(recipient, muted), muted);
            } else if (right - x > 30 * s) {
                socialInput(new Box(x, body.y(), right - x, height), Field.CHAT_RECIPIENT, "Empfänger");
            }
        }
    }

    /**
     * Switch the composer locally, dropping keyboard focus for a field that is disappearing.
     * @param channel selected outbound channel
     */
    private void chooseChannel(Channel channel) {
        if (field == Field.CHAT_RECIPIENT && channel != Channel.DIRECT) {
            focus(null);
        }
        world.social().channel(channel);
    }

    /**
     * Explicitly change the ignore preference for the displayed recipient.
     * @param recipient exact complete name
     * @param muted whether the latest projection confirms an existing rule
     */
    private void changeIgnored(String recipient, boolean muted) {
        if (muted) {
            world.social().unmute(recipient);
        } else {
            world.social().mute(recipient);
        }
    }

    /**
     * Return a consistently inset social body beneath a tool title or grouped tabs.
     * @param panel current outer tool rectangle
     * @param tool active social tool
     * @return remaining panel space for controls and rows
     */
    private Box socialInterior(Box panel, Tool tool) {
        float s = layout.scale;
        float top = (layout.group(tool).isEmpty() ? 36 : 50) * s;
        return new Box(panel.x() + 8 * s, panel.y() + top, panel.width() - 16 * s, panel.height() - top - 4 * s);
    }

    /**
     * Render recent authorized chat from the end of the wrapped log.
     * @param log visible scroll rectangle
     * @param messages confirmed messages in delivery order
     */
    private void chatLog(Box log, List<DesktopSocialState.Message> messages) {
        float line = 16 * layout.scale;
        int count = (int) (log.height() / line);
        if (count == 0) {
            return;
        }
        var rows = chatLines(messages, log.width());
        int end = Math.max(0, rows.size() - Math.max(0, Math.min(chatOffset, rows.size() - 1)));
        int start = Math.max(0, end - count);
        for (int i = start; i < end; i++) {
            text(new Box(log.x(), log.y() + (i - start) * line, log.width(), line), rows.get(i), 13, INK);
        }
    }

    /**
     * Wrap rendered content without dropping any overlong word from the scrollable log.
     * @param messages confirmed chat messages in delivery order
     * @param width available physical width
     * @return wrapped rows in delivery order
     */
    private List<String> chatLines(List<DesktopSocialState.Message> messages, float width) {
        var lines = new ArrayList<String>();
        if (width <= 0) {
            return lines;
        }
        for (var message : messages) {
            String remaining = fontText(chatLine(message));
            while (!remaining.isEmpty()) {
                int length = fitText(remaining, 13, width, false);
                if (length == remaining.length()) {
                    lines.add(remaining);
                    break;
                }
                int split = remaining.lastIndexOf(' ', length);
                if (split <= 0) {
                    split = Math.max(1, length);
                }
                lines.add(remaining.substring(0, split));
                remaining = remaining.substring(split).stripLeading();
            }
        }
        return lines;
    }

    /**
     * Describe a delivered message or a service-owned group notice.
     * @param message exact authorized live delivery
     * @return log label and body
     */
    private static String chatLine(DesktopSocialState.Message message) {
        if (message.channel() == Channel.SYSTEM) {
            String notice = switch (message.body()) {
                case "GROUP_UPDATED" -> "Gruppe aktualisiert.";
                case "GROUP_LEFT" -> "Gruppe verlassen.";
                default -> message.body();
            };
            return "System · " + notice;
        }
        return channelLabel(message.channel()) + " · " + message.sender() + ": " + message.body();
    }

    /**
     * Name a transmitted or delivered channel.
     * @param channel authorized or locally selected channel
     * @return short visible label
     */
    private static String channelLabel(Channel channel) {
        return switch (channel) {
            case LOCAL -> "Lokal";
            case GROUP -> "Gruppe";
            case DIRECT -> "Direkt";
            case SYSTEM -> "System";
        };
    }

    /**
     * Present the matched result of the last explicit action or failed refresh.
     * @param code bounded social controller outcome
     * @return translated visible result
     */
    private static String socialNotice(String code) {
        return switch (code) {
            case "SOCIAL_QUEUE_FULL" -> "Warteschlange voll. Erneut versuchen.";
            case "SOCIAL_UNAVAILABLE" -> "Sozialdaten nicht verfügbar.";
            case "SOCIAL_DENIED" -> "Server hat die Aktion abgelehnt.";
            case "OFFER_UNAVAILABLE" -> "Angebot ist nicht mehr verfügbar.";
            case "CHAT_SUBMITTED" -> "Server hat die Nachricht angenommen.";
            case "CHAT_RATE_LIMIT" -> "Zu viele Nachrichten. Kurz warten.";
            case "CHAT_SEND_UNCERTAIN" -> "Versand unklar. Erneutes Senden kann doppelt zustellen.";
            case "CHAT_EMPTY" -> "Nachricht eingeben.";
            case "CHAT_NAME_REQUIRED" -> "Vollständigen Figurennamen eingeben.";
            case "CHAT_WAITING", "GROUP_WAITING" -> "Warte auf Bestätigung.";
            case "GROUP_ACCEPTED" -> "Angebot angenommen.";
            case "GROUP_DECLINED" -> "Angebot abgelehnt.";
            case "GROUP_LEFT" -> "Gruppe verlassen.";
            case "GROUP_INVITED" -> "Einladung gesendet.";
            case "CHAT_MUTED" -> "Figur wird ignoriert.";
            case "CHAT_UNMUTED" -> "Figur ist wieder erlaubt.";
            default -> "";
        };
    }

    /**
     * Prefer a concrete refresh failure over the ordinary loading label.
     * @param code current private feedback
     * @param loading initial refresh label
     * @return text suitable while the projection is unavailable
     */
    private static String socialLoading(String code, String loading) {
        String notice = socialNotice(code);
        return notice.isEmpty() ? loading : notice;
    }

    /**
     * Paint a compact social field and preserve the visible end of a long draft.
     * @param box available field rectangle
     * @param id field key
     * @param hint label shown for an empty field
     */
    private void socialInput(Box box, Field id, String hint) {
        float s = layout.scale;
        boolean active = field == id;
        paint(box, active ? ACCENT : CONTROL, 2);
        String contents = fontText(value(id));
        float width = box.width() - 12 * s;
        String rendered = contents.isEmpty() && !active ? hint : contents;
        if (active) {
            var withCaret = rendered + "|";
            int visible = fitText(withCaret, 13, width, true);
            rendered = withCaret.substring(withCaret.length() - visible);
        }
        text(new Box(box.x() + 6 * s, box.y() + 4 * s, width, box.height()), rendered, 13,
                active ? BACK : contents.isEmpty() ? MUTED : INK);
        listedFields.add(id);
        controls.add(new Control(box, () -> focus(id), paintingTool, paintingMenu));
    }

    /**
     * Paint a compact button whose label and hit area fit a social row.
     * @param box exact rectangle used for input
     * @param label visible caption
     * @param action exact local or server-backed control
     * @param accent whether to highlight the button
     */
    private void socialButton(Box box, String label, Runnable action, boolean accent) {
        float s = layout.scale;
        paint(box, accent ? ACCENT : CONTROL, 2);
        text(new Box(box.x() + 4 * s, box.y() + 4 * s, box.width() - 8 * s, box.height()),
                label, 13, accent ? BACK : INK);
        controls.add(new Control(box, action, paintingTool, paintingMenu));
    }

    /**
     * Search the measured glyph widths of an already normalized string.
     * @param text local atlas-compatible text
     * @param size logical font size
     * @param width available physical width
     * @param tail whether to keep the end instead of the beginning
     * @return number of glyphs that will fit
     */
    private int fitText(String text, int size, float width, boolean tail) {
        float factor = size * layout.scale / font.getPreferredSize();
        int low = 0;
        int high = text.length();
        while (low < high) {
            int middle = (low + high + 1) / 2;
            String segment = tail ? text.substring(text.length() - middle) : text.substring(0, middle);
            if (font.getLineWidth(segment) * factor <= width) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    /**
     * Place the exploration view in the owned tool using only received personal terrain.
     * @param panel containing dock or floating rectangle
     * @param terrain current personal view or null before a baseline
     * @param guides confirmed private quest hints
     */
    private void personalMap(Box panel, Terrain terrain, List<QuestGuide> guides) {
        float s = layout.scale;
        var interior = mapInterior(panel);
        if (terrain == null) {
            panelRows(panel, List.of(), "Keine bestätigte Sicht");
        } else if (interior == null) {
            panelRows(panel, List.of(), "Mehr Platz für die Karte");
        } else {
            paint(interior, BACK, 2);
            overlay.attachChild(explorationMap.draw(terrain, interior, layout.height, paintLayer + 3, paintOpacity, guides));
            text(new Box(panel.x() + 13 * s, panel.y() + 41 * s, panel.width() - 26 * s, 18 * s),
                    "Sicht · Erinnerung", 13, MUTED);
            button(new Box(interior.x(), panel.y() + panel.height() - 42 * s, interior.width(), 33 * s),
                    "Zur Figur", camera::centrePlayer, false);
        }
    }

    /**
     * Compute the same input and paint rectangle for the map itself.
     * @param panel outer tool bounds
     * @return inner map rectangle or null when the dock is too compact
     */
    private Box mapInterior(Box panel) {
        float s = layout.scale;
        float width = panel.width() - 26 * s;
        float height = panel.height() - 104 * s;
        return width < 24 * s || height < 24 * s ? null : new Box(panel.x() + 13 * s, panel.y() + 58 * s, width, height);
    }

    /**
     * Recenter only the local camera to a confirmed known map cell.
     * @param panel current outer bounds of the map tool
     * @param x physical pointer column
     * @param y physical pointer row
     */
    private void selectMapCell(Box panel, float x, float y) {
        var scene = world.confirmed();
        var interior = mapInterior(panel);
        if (scene != null && interior != null && !panelSettings(Tool.KARTE).collapsed()) {
            var point = PersonalExplorationMap.knownGround(scene.terrain(), interior, x, y);
            if (point != null) {
                camera.lookAt(point.x(), point.y());
            }
        }
    }

    /**
     * Draw either the title of a single tool or the selectable tabs of its dock group.
     * @param tool displayed panel
     * @param box containing dock rectangle
     */
    private void panelHeader(Tool tool, Box box) {
        float s = layout.scale;
        if (layout.group(tool).isEmpty()) {
            text(new Box(box.x() + 13 * s, box.y() + 6 * s, box.width() - 26 * s, 26 * s), label(tool), 18,
                    tool == focusedTool ? ACCENT : INK);
            return;
        }
        var group = layout.group(tool);
        float span = box.width() / group.size();
        for (int i = 0; i < group.size(); i++) {
            Tool tab = group.get(i);
            float margin = Math.min(2 * s, span / 6);
            var tabBox = new Box(box.x() + span * i + margin, box.y() + 2 * s, span - 2 * margin, 28 * s);
            paint(tabBox, tab == tool ? ACCENT : CONTROL, 2);
            boolean narrow = tabBox.width() < 22 * s;
            float padding = Math.min((narrow ? 1 : 3) * s, tabBox.width() / 4);
            text(new Box(tabBox.x() + padding, tabBox.y() + 5 * s, tabBox.width() - 2 * padding, 21 * s),
                    tabCaption(tab, tabBox.width() / s), narrow ? 11 : 13, tab == tool ? BACK : INK);
            controls.add(new Control(tabBox, () -> focusTool(tab), paintingTool, paintingMenu));
        }
        panelLine(new Box(box.x() + 13 * s, box.y() + 33 * s, box.width() - 26 * s, 16 * s),
                box.y() + box.height(), label(tool), 13, INK);
    }

    /**
     * Preserve a distinct caption even in a densely grouped dock.
     * @param tool labeled tab
     * @param width available logical tab width
     * @return the full title or its compact initial
     */
    static String tabCaption(Tool tool, float width) {
        String title = label(tool);
        if (width >= 93) {
            return title;
        }
        return switch (tool) {
            case CHAT -> "H";
            case AUFGABEN -> "P";
            case EFFEKTE -> "X";
            case KURZBEFEHLE -> "Q";
            default -> title.substring(0, 1);
        };
    }

    /**
     * Draw a bounded list of authorized labels.
     * @param box containing tool rectangle
     * @param rows authorized visible labels
     * @param empty explanation for a tool without data
     */
    private void panelRows(Box box, List<String> rows, String empty) {
        float s = layout.scale;
        float y = box.y() + 49 * s;
        for (String row : rows.isEmpty() ? List.of(empty) : rows) {
            if (y + 22 * s > box.y() + box.height()) {
                break;
            }
            text(new Box(box.x() + 13 * s, y, box.width() - 26 * s, 22 * s), row, 15, MUTED);
            y += 23 * s;
        }
    }

    /**
     * Draw an optional line only when its whole row fits before the next action or the dock edge.
     * @param box proposed text row
     * @param bottom lower limit for this row
     * @param label visible text
     * @param size logical text size
     * @param color text color
     */
    private void panelLine(Box box, float bottom, String label, int size, ColorRGBA color) {
        if (box.y() + box.height() <= bottom) {
            text(box, label, size, color);
        }
    }

    /**
     * Draw the existing inventory and equipment shortcuts from confirmed private rows.
     * @param panel containing tool
     * @param state current inventory projection and server receipt
     * @param place carried or equipped location served by the legacy tool
     */
    private void legacyInventory(Box panel, DesktopInventoryState.Snapshot state, String place) {
        boolean carried = "carried".equals(place);
        Box body = socialInterior(panel, carried ? Tool.INVENTAR : Tool.AUSRUESTUNG);
        float s = layout.scale;
        var carrying = state.carrying();
        if (carrying == null) {
            text(body, inventoryNotice(state.notice(), "Kein bestätigter Bestand"), 14, MUTED);
            return;
        }
        var pieces = piecesAt(carrying, place);
        String empty = carried ? "Keine Stücke im Inventar" : "Keine Ausrüstung angelegt";
        text(new Box(body.x(), body.y(), body.width(), 20 * s), inventoryNotice(state.notice(),
                pieces.isEmpty() ? empty : (carried ? "Getragen · " : "Angelegt · ") + pieces.size()), 14, MUTED);
        int pageSize = Math.max(0, (int) ((body.height() / s - 24) / PIECE_ROW_HEIGHT));
        int offset = carried ? inventoryOffset : equipmentOffset;
        int first = Math.clamp(offset, 0, Math.max(0, pieces.size() - pageSize));
        for (int i = first; i < Math.min(first + pageSize, pieces.size()); i++) {
            var piece = pieces.get(i);
            Box row = new Box(body.x(), body.y() + (24 + (i - first) * PIECE_ROW_HEIGHT) * s,
                    body.width(), (PIECE_ROW_HEIGHT - 1) * s);
            var equip = DesktopInventoryState.Action.EQUIP;
            boolean applicable = carried && world.inventory().canMove(piece, equip, "");
            if (applicable) {
                paint(row, CONTROL, 1);
                long revision = carrying.getRevision();
                controls.add(new Control(row, () -> {
                    var model = world.inventory();
                    if (model.begin(piece.getId(), revision)) {
                        model.move(equip, "");
                    }
                }, paintingTool, paintingMenu));
            }
            String location = applicable ? "Anlegen" : where(carrying, piece);
            pieceLabel(row, piece, carried ? location : shortKey(piece.getId()) + " · " + location, INK);
        }
    }

    /**
     * Return exact rows of one confirmed inventory location.
     * @param carrying current private carrying projection, or null until confirmed
     * @param place requested item location
     * @return matching own items
     */
    private static List<HeldPiece> piecesAt(CarryingState carrying, String place) {
        return carrying == null ? List.of() : carrying.getPiecesList().stream()
                .filter(row -> place.equals(row.getWhere())).toList();
    }

    /**
     * Format the authorized equipment slots from the current personal frame.
     * @param actor active character, or null when the view is missing
     * @return labels for the confirmed own slots
     */
    static List<String> equipmentRows(VisibleActor actor) {
        if (actor == null || !actor.getOwn()) {
            return List.of();
        }
        return actor.getSlotsList().stream()
                .map(slot -> slotLabel(slot.getSlot()) + "  ·  " + shortKey(slot.getItem()))
                .toList();
    }

    /**
     * Draw the current carrying projection and destinations shared by both input paths.
     * @param panel containing tool
     * @param state current private projection and interaction
     */
    private void bags(Box panel, DesktopInventoryState.Snapshot state) {
        Box body = socialInterior(panel, Tool.TASCHEN);
        float s = layout.scale;
        int header = 20;
        int footer = 31;
        boolean compact = body.height() < 133 * s;
        if (!compact) {
            footer += 20;
        }
        if (resizeInventoryPanel(body, header + PIECE_ROW_HEIGHT + footer, 116)) {
            return;
        }
        var carrying = state.carrying();
        if (carrying == null) {
            text(body, inventoryNotice(state.notice(), "Kein bestätigter Bestand"), 14, MUTED);
            return;
        }
        Box summary = new Box(body.x(), body.y(), body.width(), header * s);
        String weight = carrying.getGrams() + "/" + carrying.getCapacityGrams() + " g · " + load(carrying.getLoad());
        text(summary, compact ? inventoryNotice(state.notice(), weight) : weight, 13, MUTED);
        var pieces = carrying.getPiecesList();
        int pageSize = (int) ((body.height() / s - footer - header) / PIECE_ROW_HEIGHT);
        trackHighlightedPiece(pieces, pageSize);
        carryOffset = Math.clamp(carryOffset, 0, Math.max(0, pieces.size() - pageSize));
        var selection = state.selection();
        for (int i = carryOffset; i < Math.min(carryOffset + pageSize, pieces.size()); i++) {
            var piece = pieces.get(i);
            Box row = new Box(body.x(), body.y() + (header + (i - carryOffset) * PIECE_ROW_HEIGHT) * s,
                    body.width(), (PIECE_ROW_HEIGHT - 1) * s);
            boolean selected = selection == null ? focusedTool == Tool.TASCHEN && i == carryCursor
                    : selection.piece().equals(piece.getId());
            paint(row, selected ? ACCENT : CONTROL, 1);
            pieceLabel(row, piece, shortKey(piece.getId()) + " · " + where(carrying, piece), selected ? BACK : INK);
            pieceRows.add(new PieceRow(row, piece.getId(), carrying.getRevision(), i));
            if (equippedBag(piece)) {
                destinationHits.add(new DestinationHit(row, bagDestination(piece)));
            }
        }
        if (pieces.isEmpty()) {
            text(new Box(body.x(), body.y() + header * s, body.width(), 20 * s), "Keine eigenen Stücke", 13, MUTED);
        }
        bagActions(body, state, compact);
    }

    /**
     * Preserve keyboard focus on the same piece when its confirmed placement changes row order.
     * @param pieces current ordered private rows
     * @param pageSize number of rows visible
     */
    private void trackHighlightedPiece(List<HeldPiece> pieces, int pageSize) {
        carryCursor = Math.clamp(carryCursor, 0, Math.max(0, pieces.size() - 1));
        for (int i = 0; i < pieces.size(); i++) {
            if (carryCursorPiece.equals(pieces.get(i).getId())) {
                if (i != carryCursor) {
                    carryCursor = i;
                    carryOffset = Math.clamp(carryOffset, Math.max(0, i - pageSize + 1), i);
                }
                return;
            }
        }
        carryCursorPiece = pieces.isEmpty() ? "" : pieces.get(carryCursor).getId();
    }

    /**
     * Present current eligible destinations on a single bounded selector.
     * @param body available bag-tool rectangle
     * @param state exact current inventory selection
     * @param compact whether only one footer line fits the dock
     */
    private void bagActions(Box body, DesktopInventoryState.Snapshot state, boolean compact) {
        var destinations = destinations(state);
        float s = layout.scale;
        float y = body.y() + body.height() - 28 * s;
        String fallback = state.busy() ? "Bestandsauftrag läuft"
                : state.selection() == null ? "Reihe wählen oder ziehen"
                : destinations.isEmpty() ? "Kein verfügbares Ziel" : "Tab: Ziel · Enter: Anwenden";
        if (!compact || destinations.isEmpty()) {
            text(new Box(body.x(), compact ? y : y - 20 * s, body.width(), 20 * s),
                    inventoryNotice(state.notice(), fallback), 13, MUTED);
        }
        if (!destinations.isEmpty()) {
            destinationCursor = Math.clamp(destinationCursor, 0, destinations.size() - 1);
            var active = destinations.get(destinationCursor);
            float arrow = 24 * s;
            var apply = new Box(body.x() + arrow + 2 * s, y, body.width() - 2 * arrow - 4 * s, 25 * s);
            var expected = state.selection();
            socialButton(new Box(body.x(), y, arrow, 25 * s), "<", () -> changeDestination(-1), false);
            socialButton(apply, active.label(), () -> moveSelected(expected, active), true);
            socialButton(new Box(body.x() + body.width() - arrow, y, arrow, 25 * s), ">", () -> changeDestination(1), false);
            destinationHits.add(new DestinationHit(apply, active));
        }
    }

    /**
     * Offer only targets confirmed by the same model that will submit the action.
     * @param state private carrying state with an exact selected row
     * @return ordered destinations for mouse and keyboard
     */
    private List<Destination> destinations(DesktopInventoryState.Snapshot state) {
        if (state.selection() == null || state.carrying() == null || state.loss() != null) {
            return List.of();
        }
        var result = new ArrayList<Destination>();
        for (var bag : state.carrying().getPiecesList()) {
            if (equippedBag(bag) && world.inventory().canMove(DesktopInventoryState.Action.PACK, bag.getId())) {
                result.add(bagDestination(bag));
            }
        }
        for (var action : DesktopInventoryState.Action.values()) {
            if (action == DesktopInventoryState.Action.EQUIP_BAG) {
                for (int slot = 1; slot <= 4; slot++) {
                    String target = "BAG_" + slot;
                    if (world.inventory().canMove(action, target)) {
                        result.add(new Destination(action, target, "Taschenplatz " + slot));
                    }
                }
            } else if (action != DesktopInventoryState.Action.PACK && world.inventory().canMove(action, "")) {
                result.add(new Destination(action, "", actionLabel(action)));
            }
        }
        return result;
    }

    /**
     * Give same-named bags a distinct visible destination using their actual equipment slot.
     * @param bag current equipped bag
     * @return destination for that exact bag
     */
    private static Destination bagDestination(HeldPiece bag) {
        String slot = bag.getSlotsList().stream().filter(key -> key.startsWith("BAG_")).findFirst().orElse("");
        return new Destination(DesktopInventoryState.Action.PACK, bag.getId(), slotLabel(slot) + " · " + bag.getName());
    }

    /**
     * Identify an already rendered equipped container row.
     * @param piece own piece from the carrying projection
     * @return whether the client can offer it as a bag target
     */
    private static boolean equippedBag(HeldPiece piece) {
        return "equipped".equals(piece.getWhere()) && piece.getSlotsList().stream().anyMatch(slot -> slot.startsWith("BAG_"));
    }

    /**
     * Map an inventory action to its native destination or action name.
     * @param action exact inventory action
     * @return displayed action name
     */
    private static String actionLabel(DesktopInventoryState.Action action) {
        return switch (action) {
            case PACK -> "Einpacken";
            case UNPACK -> "Ins Inventar";
            case EQUIP -> "Anlegen";
            case UNEQUIP, UNEQUIP_BAG -> "Ins Inventar";
            case EQUIP_BAG -> "Taschenplatz";
            case DROP -> "Auf Boden ablegen";
            case DESTROY -> "Zerstören";
            case STORE -> "Ins Lager";
            case RETRIEVE -> "Aus Lager holen";
        };
    }

    /**
     * Render and explicitly confirm only the exact proposed loss.
     * @param state current proposal and private projection it references
     */
    private void lossPane(DesktopInventoryState.Snapshot state) {
        var loss = state.loss();
        var piece = state.carrying().getPiecesList().stream().filter(row -> row.getId().equals(loss.piece()))
                .findFirst().orElseThrow();
        paint(layout.form(260, 145, 440, 202), BACK, 1);
        text(layout.form(279, 164, 402, 25), actionLabel(loss.action()), 20, INK);
        text(layout.form(279, 207, 402, 24), shortKey(piece.getId()) + " · " + piece.getUnits() + " × " + piece.getName(), 16, MUTED);
        text(layout.form(279, 238, 402, 24), "Verlust dieses Stücks bestätigen?", 15, MUTED);
        button(layout.form(279, 285, 140, 38), "Abbrechen", this::cancelInventoryInput, !lossConfirmFocused);
        button(layout.form(487, 285, 194, 38), "Verlust bestätigen",
                () -> world.inventory().confirmLoss(loss), lossConfirmFocused);
    }

    /** {@return whether the exact loss confirmation currently owns all input} */
    private boolean inventoryLossOpen() {
        return world != null && world.inventory().snapshot().loss() != null;
    }

    /** Discard a captured row or unsubmitted destination when input ownership changes. */
    private void cancelInventoryInput() {
        piecePointer = null;
        renderedLoss = null;
        lossConfirmFocused = false;
        if (world != null) {
            world.inventory().cancel();
        }
    }

    /**
     * Capture only a row drawn under the pointer with the revision rendered for that row.
     * @param x pointer horizontal coordinate
     * @param y pointer vertical coordinate
     * @return whether a rendered row consumed the press
     */
    private boolean pressPiece(float x, float y) {
        for (var row : pieceRows) {
            if (row.box().contains(x, y)) {
                if (selectPiece(row)) {
                    piecePointer = new PiecePointer(new Selection(row.piece(), row.revision()), x, y, false);
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Select a row by the exact key and revision used when drawing it.
     * @param row rendered exact row
     * @return whether it is still available for an interaction
     */
    private boolean selectPiece(PieceRow row) {
        carryCursor = row.index();
        carryCursorPiece = row.piece();
        destinationCursor = 0;
        drawing = null;
        return world.inventory().begin(row.piece(), row.revision());
    }

    /**
     * Release a captured row only on a visible destination from the same tool.
     * @param pointer exact initial selection and drag threshold state
     * @param x release horizontal coordinate
     * @param y release vertical coordinate
     */
    private void releasePiece(PiecePointer pointer, float x, float y) {
        if (!pointer.moved() || world == null || layout.toolAt(x, y) != Tool.TASCHEN) {
            return;
        }
        for (var hit : destinationHits) {
            if (hit.box().contains(x, y)) {
                moveSelected(pointer.selection(), hit.destination());
                return;
            }
        }
    }

    /**
     * Apply the rendered destination to the same exact selection through the shared inventory model.
     * @param expected selection reported by the rendering or pointer press
     * @param destination rendered destination
     */
    private void moveSelected(Selection expected, Destination destination) {
        if (expected != null && expected.equals(world.inventory().snapshot().selection())) {
            world.inventory().move(destination.action(), destination.target());
            drawing = null;
        }
    }

    /**
     * Move the proposed keyboard or button destination through current eligible options.
     * @param delta signed change
     */
    private void changeDestination(int delta) {
        var destinations = destinations(world.inventory().snapshot());
        if (!destinations.isEmpty()) {
            destinationCursor = Math.floorMod(destinationCursor + delta, destinations.size());
            drawing = null;
        }
    }

    /**
     * Keep keyboard input in the explicit loss confirmation, initially focused on cancellation.
     * @param key native SDL key
     * @param repeat whether the event is an auto-repeat
     */
    private void lossKey(int key, boolean repeat) {
        if (repeat || renderedLoss == null) {
            return;
        }
        switch (key) {
            case SDLK_LEFT -> lossConfirmFocused = false;
            case SDLK_RIGHT -> lossConfirmFocused = true;
            case SDLK_TAB -> lossConfirmFocused = !lossConfirmFocused;
            case SDLK_RETURN -> {
                if (lossConfirmFocused) {
                    world.inventory().confirmLoss(renderedLoss);
                } else {
                    cancelInventoryInput();
                }
            }
            case SDLK_ESCAPE -> cancelInventoryInput();
            default -> { }
        }
        drawing = null;
    }

    /**
     * Move through rendered rows and apply a named destination with the keyboard.
     * @param key native SDL key
     * @param repeat whether the event is an auto-repeat
     */
    private void bagKey(int key, boolean repeat) {
        if (drawing == null || drawing.inventory().carrying() == null || pieceRows.isEmpty()) {
            return;
        }
        var state = drawing.inventory();
        if (state.selection() != null) {
            switch (key) {
                case SDLK_LEFT -> changeDestination(-1);
                case SDLK_RIGHT, SDLK_TAB -> changeDestination(1);
                case SDLK_RETURN -> {
                    var choices = destinations(state);
                    if (!repeat && destinationCursor < choices.size()) {
                        moveSelected(state.selection(), choices.get(destinationCursor));
                    }
                }
                default -> { }
            }
        } else if (key == SDLK_UP || key == SDLK_DOWN) {
            var rows = state.carrying().getPiecesList();
            carryCursor = Math.clamp(carryCursor + (key == SDLK_UP ? -1 : 1), 0, rows.size() - 1);
            carryCursorPiece = rows.get(carryCursor).getId();
            carryOffset = Math.clamp(carryOffset, Math.max(0, carryCursor - pieceRows.size() + 1), carryCursor);
            drawing = null;
        } else if (key == SDLK_RETURN && !repeat) {
            pieceRows.stream().filter(row -> row.index() == carryCursor).findFirst().ifPresent(this::selectPiece);
        }
    }

    /**
     * Draw the key and own candidate selected in the profile editor.
     * @param panel containing tool
     * @param state current own inventory details
     */
    private void shortcuts(Box panel, DesktopInventoryState.Snapshot state) {
        Box body = socialInterior(panel, Tool.KURZBEFEHLE);
        float s = layout.scale;
        boolean compact = body.height() < 151 * s;
        if (resizeInventoryPanel(body, compact ? 88 : 151, 130)) {
            return;
        }
        int key = shortcutSlot;
        Shortcut binding = preferences.shortcut(account.profile(), key);
        var current = world.inventory().available(binding).orElse(null);
        float arrow = 24 * s;
        float inner = body.width() - 2 * arrow - 4 * s;
        socialButton(new Box(body.x(), body.y(), arrow, 24 * s), "<", () -> changeShortcutKey(-1), false);
        socialButton(new Box(body.x() + body.width() - arrow, body.y(), arrow, 24 * s), ">", () -> changeShortcutKey(1), false);
        text(new Box(body.x() + arrow + 4 * s, body.y() + 4 * s, inner, 19 * s),
                "F" + key + (binding == null ? " · Frei" : binding.byTemplate() ? " · Typ" : " · Stück"), 14, INK);
        text(new Box(body.x(), body.y() + (compact ? 24 : 29) * s, body.width(), 20 * s), shortcutStatus(state, binding, current), 13, MUTED);
        var candidates = state.carrying() == null ? List.<HeldPiece>of() : state.carrying().getPiecesList().stream()
                .filter(HeldPiece::getHandEquipAvailable)
                .filter(row -> world.inventory().canMove(row, DesktopInventoryState.Action.EQUIP, "")).toList();
        if (candidates.isEmpty()) {
            text(new Box(body.x(), body.y() + (compact ? 44 : 55) * s, body.width(), 20 * s), "Keine anlegbare Ausrüstung", 13, MUTED);
            if (binding != null) {
                socialButton(new Box(body.x(), body.y() + (compact ? 63 : 84) * s, body.width(), 25 * s), "Lösen",
                        () -> saveShortcut(key, null, null, 0), false);
            }
            return;
        }
        shortcutPiece = Math.clamp(shortcutPiece, 0, candidates.size() - 1);
        var piece = candidates.get(shortcutPiece);
        long revision = state.carrying().getRevision();
        float y = body.y() + (compact ? 41 : 54) * s;
        socialButton(new Box(body.x(), y, arrow, 24 * s), "<",
                () -> shortcutPiece = Math.floorMod(shortcutPiece - 1, candidates.size()), false);
        socialButton(new Box(body.x() + body.width() - arrow, y, arrow, 24 * s), ">",
                () -> shortcutPiece = Math.floorMod(shortcutPiece + 1, candidates.size()), false);
        var candidate = new Box(body.x() + arrow + 2 * s, y, inner, 34 * s);
        if (compact) {
            text(new Box(candidate.x(), y + 4 * s, inner, 19 * s),
                    shortKey(piece.getId()) + " · " + piece.getName(), 13, INK);
        } else {
            pieceLabel(candidate, piece, shortKey(piece.getId()), INK);
        }
        float width = (body.width() - 8 * s) / 3;
        y += (compact ? 22 : 42) * s;
        socialButton(new Box(body.x(), y, width, 25 * s), "Stück",
                () -> saveShortcut(key, new Shortcut(piece.getId(), false), piece, revision), true);
        if (!piece.getTemplate().isBlank()) {
            socialButton(new Box(body.x() + width + 4 * s, y, width, 25 * s), "Typ",
                    () -> saveShortcut(key, new Shortcut(piece.getTemplate(), true), piece, revision), false);
        }
        if (binding != null) {
            socialButton(new Box(body.x() + 2 * (width + 4 * s), y, width, 25 * s), "Lösen",
                    () -> saveShortcut(key, null, null, 0), false);
        }
        if (!compact) {
            text(new Box(body.x(), body.y() + 127 * s, body.width(), 20 * s), inventoryNotice(state.notice(), ""), 13, MUTED);
        }
    }

    /**
     * Keep empty or compressed docks navigable without drawing controls over neighboring tools.
     * @param body available tool region
     * @param height required logical height
     * @param width required logical width
     * @return whether the user needs a larger tool rectangle
     */
    private boolean resizeInventoryPanel(Box body, int height, int width) {
        if (body.height() >= height * layout.scale && body.width() >= width * layout.scale) {
            return false;
        }
        if (body.height() >= 17 * layout.scale) {
            text(body, "Ansicht: größer / frei", 13, MUTED);
        }
        return true;
    }

    /**
     * Display availability from the private inventory without exposing an unavailable former owner's labels.
     * @param state current private carrying projection
     * @param binding saved profile setting
     * @param available carried match that can be equipped
     * @return label for the selected key
     */
    private static String shortcutStatus(DesktopInventoryState.Snapshot state, Shortcut binding, HeldPiece available) {
        if (binding == null) {
            return "Keine Bindung";
        }
        if (state.carrying() == null) {
            return "Kein bestätigter Bestand";
        }
        if (available != null) {
            return available.getName() + " · " + shortKey(available.getId());
        }
        boolean owned = state.carrying().getPiecesList().stream().anyMatch(row ->
                binding.reference().equals(binding.byTemplate() ? row.getTemplate() : row.getId()));
        return owned ? "Derzeit nicht anlegbar" : "Nicht mehr verfügbar";
    }

    /**
     * Browse one of the twelve keys without invoking it.
     * @param delta signed key change
     */
    private void changeShortcutKey(int delta) {
        shortcutSlot = 1 + Math.floorMod(shortcutSlot - 1 + delta, DesktopPreferences.SHORTCUT_COUNT);
    }

    /**
     * Store the binding only while the exact displayed candidate still belongs to this projection.
     * @param key displayed shortcut slot
     * @param binding explicit exact-piece or type preference, or null to remove it
     * @param piece displayed exact candidate to validate, or null when removing
     * @param revision displayed inventory revision
     */
    private void saveShortcut(int key, Shortcut binding, HeldPiece piece, long revision) {
        var inventory = world.inventory();
        var carrying = inventory.snapshot().carrying();
        if (piece != null && (carrying == null || carrying.getRevision() != revision || !piece.getHandEquipAvailable()
                || !inventory.canMove(piece, DesktopInventoryState.Action.EQUIP, ""))) {
            preferencesNotice = "Stück nicht mehr verfügbar";
            return;
        }
        try {
            preferences.shortcut(account.profile(), key, binding);
            preferencesNotice = "";
        } catch (IOException unavailable) {
            preferencesNotice = "Kurzbefehl konnte nicht gespeichert werden";
        }
    }

    /**
     * Render a decorated name using only the actual grade and weight sent for this piece.
     * @param row box containing the label
     * @param piece confirmed own piece
     * @param location exact placement or identifying suffix
     * @param foreground contrasting ordinary text color
     */
    private void pieceLabel(Box row, HeldPiece piece, String location, ColorRGBA foreground) {
        float s = layout.scale;
        var grade = piece.hasQualityGrade() ? PieceGrade.at(piece.getQualityGrade()) : null;
        String name = piece.getName() + " ×" + piece.getUnits();
        String weight = piece.hasUnitGrams() ? " · " + piece.getUnitGrams() + " g/Stk." : "";
        float x = row.x() + 4 * s;
        float y = row.y() + 2 * s;
        float width = row.width() - 8 * s;
        text(new Box(x, y, width, 18 * s), name + weight, 14, foreground);
        y += 17 * s;
        if (grade != null) {
            String title = grade.roman + " " + grade.label;
            float badge = Math.min(width, 10 * s + font.getLineWidth(title) * 12 * s / font.getPreferredSize());
            paint(new Box(x, y - s, badge, 15 * s), BACK, 1);
            text(new Box(x + 2 * s, y, badge - 4 * s, 15 * s), title, 12, grade.color);
            x += badge + 4 * s;
            width -= badge + 4 * s;
        }
        text(new Box(x, y, width, 15 * s), location, 12, foreground);
    }

    /**
     * Explain the exact visible placement of a piece, including the container relationship.
     * @param state confirmed carrying state
     * @param piece currently visible piece
     * @return German location text
     */
    private static String where(CarryingState state, HeldPiece piece) {
        return switch (piece.getWhere()) {
            case "contained" -> state.getPiecesList().stream().filter(bag -> bag.getId().equals(piece.getParent()))
                    .flatMap(bag -> bag.getSlotsList().stream()).map(NativeDesktop::slotLabel)
                    .findFirst().orElse("Tasche");
            case "equipped" -> piece.getSlotsList().stream().map(NativeDesktop::slotLabel)
                    .collect(java.util.stream.Collectors.joining(" + "));
            case "stored" -> "Lager";
            default -> "Inventar";
        };
    }

    /**
     * Describe confirmed hand, apparel and bag slots.
     * @param slot actual reported slot
     * @return human-readable slot
     */
    private static String slotLabel(String slot) {
        return switch (slot) {
            case "MAIN" -> "Haupthand";
            case "OFF" -> "Nebenhand";
            case "FEET" -> "Füße";
            case "BACK" -> "Rücken";
            case "CHEST" -> "Brust";
            case "LEGS" -> "Beine";
            case "BAG_1", "BAG_2", "BAG_3", "BAG_4" -> "Tasche " + slot.substring(4);
            default -> slot;
        };
    }

    /**
     * Describe the server's current carrying threshold.
     * @param state confirmed load category
     * @return short German status
     */
    private static String load(String state) {
        return switch (state) {
            case "NORMAL" -> "Normal";
            case "SLOW" -> "Verlangsamt";
            case "HEAVY" -> "Schwer";
            case "IMMOBILE" -> "Bewegungsunfähig";
            default -> state;
        };
    }

    /**
     * Translate a local refusal or matching receipt for the player.
     * @param status stable inventory notice key
     * @param fallback ordinary instruction when no notice is present
     * @return German status or instruction
     */
    private static String inventoryNotice(String status, String fallback) {
        return switch (status) {
            case "INVENTORY_STALE" -> "Bestand geändert. Stück neu wählen.";
            case "INVENTORY_PIECE_UNAVAILABLE" -> "Stück nicht mehr verfügbar";
            case "INVENTORY_UNAVAILABLE" -> "Bestand nicht verfügbar";
            case "INVENTORY_BUSY" -> "Bestandsauftrag läuft";
            case "INVENTORY_INVALID_DESTINATION" -> "Ziel nicht verfügbar";
            case "INVENTORY_CONFIRM_LOSS" -> "Verlustbestätigung erforderlich";
            case "INVENTORY_APPLIED" -> "Bestand geändert";
            case "INVENTORY_REJECTED" -> "Auftrag abgelehnt";
            case "INVENTORY_SHORTCUT_UNAVAILABLE" -> "Kurzbefehl nicht verfügbar";
            default -> fallback;
        };
    }

    /**
     * Build the current confirmed private combat values.
     * @param state combat projection released to this character
     * @param practice weapon ranks from the latest authorized frame
     * @return compact, deterministically ordered labels
     */
    private static List<String> ratingRows(CombatState state, Map<String, Integer> practice) {
        var rows = new ArrayList<String>();
        if (state.getHealthLimit() > 0) {
            rows.add("Leben · " + state.getHealth() + "/" + state.getHealthLimit());
        }
        if (!state.getResource().isBlank() && state.getCapacity() > 0) {
            rows.add(state.getResource() + " · " + state.getAvailable() + "/" + state.getCapacity());
        }
        state.getRatingsMap().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> rows.add(ratingLabel(entry.getKey()) + " · " + entry.getValue()));
        practice.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> rows.add(DesktopCombatPresentation.weapon(entry.getKey()) + " · "
                        + DesktopCombatPresentation.rank(entry.getValue())));
        return rows;
    }

    /**
     * Format the active effects at the display boundary so timers expire even between network frames.
     * @param state current private combat response
     * @param now wall time in milliseconds
     * @return authorized source rows and remaining time, identifying locally suppressed effects
     */
    static List<String> effectRows(CombatState state, long now) {
        return state.getEffectsList().stream().filter(effect -> effect.getExpiresAtMs() > now).map(effect -> {
            String name = switch (effect.getKind()) {
                case "RESTORATION" -> "Regeneration";
                case "RESOURCE" -> "Ressourcen";
                default -> effect.getKind();
            };
            long remaining = 1 + (effect.getExpiresAtMs() - now - 1) / 1000;
            String source = effect.getSourceKind() == PersonalEffect.SourceKind.EQUIPMENT ? " · Ausrüstung"
                    : "SELF".equals(effect.getSource()) ? " · Eigene Figur" : "";
            String slot = effect.getSourceSlot() > 0 ? " " + effect.getSourceSlot() : "";
            return name + slot + " · " + remaining + " s" + source
                    + (effect.getSuppressed() ? " · Unterdrückt" : "");
        }).toList();
    }

    /**
     * Describe a released combat rating.
     * @param key released rating identifier
     * @return German rating label
     */
    private static String ratingLabel(String key) {
        return switch (key) {
            case "STRENGTH" -> "Stärke";
            case "DEXTERITY" -> "Geschicklichkeit";
            case "CONSTITUTION" -> "Konstitution";
            case "INTELLIGENCE" -> "Intelligenz";
            case "WISDOM" -> "Weisheit";
            case "CHARISMA" -> "Charisma";
            default -> key;
        };
    }

    /**
     * Use a viewport-aware slice so every released personal value or effect remains accessible.
     * @param tool exact tool
     * @param panel containing panel
     * @param rows authorized rows
     * @param offset selected reading offset
     * @param empty placeholder when there are no rows
     */
    private void privateRows(Tool tool, Box panel, List<String> rows, int offset, String empty) {
        var body = socialInterior(panel, tool);
        float s = layout.scale;
        int count = Math.max(0, (int) (body.height() / (22 * s)));
        int first = Math.clamp(offset, 0, Math.max(0, rows.size() - count));
        if (tool == Tool.WERTE) {
            ratingsOffset = first;
        } else {
            effectsOffset = first;
        }
        var visible = rows.isEmpty() ? List.of(empty) : rows.subList(first, Math.min(first + count, rows.size()));
        for (int i = 0; i < Math.min(count, visible.size()); i++) {
            text(new Box(body.x(), body.y() + i * 22 * s, body.width(), 21 * s), visible.get(i), 14, MUTED);
        }
    }

    /** Wait for the last authorized view request before returning to the character list. */
    private void leave() {
        if (world != null && !world.transactions().blocksPlay()) {
            clearToolInput();
            leaving = true;
            world.stopPolling();
        }
    }

    /** Open the modal view settings without a pending pointer gesture. */
    private void showViewMenu() {
        toolDrag = null;
        cancelInventoryInput();
        focus(null);
        viewMenu = true;
        drawing = null;
    }

    /** Dismiss the modal while keeping the selected tool's focus. */
    private void closeViewMenu() {
        viewMenu = false;
        drawing = null;
    }

    /** Cancel gestures and discard the current tool and menu focus. */
    private void clearToolInput() {
        toolDrag = null;
        cancelInventoryInput();
        focusedTool = null;
        if (isSocialField(field) || field == Field.QUEST_RECEIPT || field == Field.LOOT_RECEIPT) {
            focus(null);
        }
        if (world != null) {
            world.closeTargetChoices();
            if (questOpen(world.quest().snapshot())) {
                closeQuestSheet();
            }
        }
        questDetails = null;
        questLookup = false;
        questSheetOffset = 0;
        closeViewMenu();
    }

    /**
     * Focus a tool and activate its tab in its current dock group.
     * @param tool visible panel to receive input
     */
    private void focusTool(Tool tool) {
        if (focusedTool == Tool.TASCHEN && tool != Tool.TASCHEN) {
            cancelInventoryInput();
        }
        if (isSocialField(field) && tool != focusedTool) {
            focus(null);
        }
        focusedTool = tool;
        if (panelSettings(tool).grouped()) {
            groupedTabs.put(dock(tool), tool);
        }
        drawing = null;
    }

    /**
     * Persist one local tool preference atomically.
     * @param tool exact tool being configured
     * @param change operation on the latest saved panel
     */
    private void changeTool(Tool tool, UnaryOperator<Panel> change) {
        try {
            preferences.change(account.profile(), tool, change);
            preferencesNotice = "";
        } catch (IOException unavailable) {
            preferencesNotice = "Anordnung nicht gespeichert";
        }
        drawing = null;
    }

    /** Restore the current character's defaults without changing other profiles. */
    private void resetLayout() {
        try {
            preferences.reset(account.profile());
            preferencesNotice = "";
            groupedTabs.clear();
            focusedTool = null;
        } catch (IOException unavailable) {
            preferencesNotice = "Anordnung nicht gespeichert";
        }
        drawing = null;
    }

    /**
     * Resolve the profile-specific arrangement or temporary pointer placement.
     * @param tool tool to arrange
     * @return current personal panel settings
     */
    private Panel panelSettings(Tool tool) {
        return toolDrag != null && toolDrag.tool() == tool
                ? toolDrag.preview() : preferences.panel(account.profile(), tool);
    }

    /**
     * Resolve the current dock of a tool.
     * @param tool panel to resolve
     * @return current personal dock
     */
    private Dock dock(Tool tool) {
        return panelSettings(tool).dock();
    }

    /**
     * Route the SDL mouse press through controls before permitting world interaction.
     * @param x physical display x
     * @param y physical display y
     * @param left whether this is the primary interaction button
     * @return whether the dock or active modal consumed the press
     */
    boolean press(float x, float y, boolean left) {
        if (layout == null || toolDrag != null || piecePointer != null || leaving || world != null && drawing == null) {
            return true;
        }
        boolean wizardModal = wizardOpen();
        boolean choiceModal = targetChoiceOpen();
        boolean questModal = world != null && questOpen(world.quest().snapshot());
        boolean lossModal = inventoryLossOpen();
        boolean transactionModal = transactionOpen();
        boolean careerModal = careerOpen();
        boolean lootModal = lootOpen();
        boolean modal = viewMenu || wizardModal || choiceModal || questModal || lossModal || transactionModal || careerModal || lootModal;
        Tool hit = world != null && !modal ? layout.toolAt(x, y) : null;
        if (left && pressControl(x, y, hit, modal)) {
            return true;
        }
        if (transactionModal || lossModal || careerModal || lootModal) {
            return true;
        }
        if (wizardModal) {
            var wizard = world.wizard();
            if (left && wizard.region() != null && !wizard.busy() && wizard.preview() == null && !wizardReceiptVisible) {
                wizardSelection.aim(wizardGrid(), x, y);
                focus(null);
            }
            return true;
        }
        if (questModal) {
            if (left && !questSheetBox().contains(x, y)) {
                closeQuestSheet();
            }
            return true;
        }
        if (choiceModal) {
            if (left && !targetChoiceBox().contains(x, y)) {
                world.closeTargetChoices();
                drawing = null;
            }
            return true;
        }
        if (viewMenu) {
            if (left && !layout.form(151, 63, 658, 476).contains(x, y)) {
                closeViewMenu();
            }
            return true;
        }
        if (world == null) {
            focus(null);
            return true;
        }
        drawing = null;
        if (hit != null) {
            focusTool(hit);
            if (left && hit == Tool.TASCHEN && pressPiece(x, y)) {
                return true;
            }
            if (left && isSocialField(field)) {
                focus(null);
            }
            Box panel = layout.tools.get(hit);
            if (left && dock(hit) == Dock.FLOATING && y < panel.y() + layout.headerHeight) {
                toolDrag = new ToolDrag(hit, x - panel.x(), y - panel.y(), panelSettings(hit));
            } else if (left && hit == Tool.KARTE) {
                selectMapCell(panel, x, y);
            }
            return true;
        }
        cancelInventoryInput();
        focusedTool = null;
        if (isSocialField(field)) {
            focus(null);
            return true;
        }
        if (!layout.hitsWorld(x, y)) {
            return true;
        }
        if (left) {
            world.click(x, y);
            return true;
        }
        return !allowsCameraDrag();
    }

    /**
     * Open action choices for a secondary tap in the world, separate from a camera drag.
     * @param x physical horizontal coordinate
     * @param y physical vertical coordinate
     */
    void secondaryTap(float x, float y) {
        if (layout != null && allowsCameraDrag() && layout.hitsWorld(x, y)) {
            world.chooseOverlapActions(x, y);
            drawing = null;
        }
    }

    /** {@return whether the exact target chooser currently owns desktop input} */
    private boolean targetChoiceOpen() {
        return world != null && world.targetChoices().open();
    }

    /**
     * Dispatch the matching control only in the topmost tool or active modal.
     * @param x physical horizontal coordinate
     * @param y physical vertical coordinate
     * @param hit topmost visible tool or null outside tools
     * @param modal whether a modal window owns all input
     * @return whether a control consumed the press
     */
    private boolean pressControl(float x, float y, Tool hit, boolean modal) {
        for (var control : controls.reversed()) {
            if (control.menu() == modal && Objects.equals(control.tool(), hit) && control.box().contains(x, y)) {
                if (!account.busy() || account.page() == DesktopAccount.Page.RESUME) {
                    if (hit != null) {
                        focusTool(hit);
                    }
                    control.action().run();
                }
                drawing = null;
                return true;
            }
        }
        return false;
    }

    /**
     * Move the drag preview while capturing the pointer.
     * @param x physical horizontal coordinate
     * @param y physical vertical coordinate
     * @return whether a floating tool captured the pointer
     */
    boolean dragTool(float x, float y) {
        if (piecePointer != null) {
            var pointer = piecePointer;
            if (!pointer.moved() && Math.hypot(x - pointer.x(), y - pointer.y()) >= 4 * layout.scale) {
                piecePointer = new PiecePointer(pointer.selection(), pointer.x(), pointer.y(), true);
            }
            return true;
        }
        if (toolDrag == null) {
            return false;
        }
        var drag = toolDrag;
        Panel position = layout.floatingPosition(drag.preview(), x - drag.offsetX(), y - drag.offsetY());
        toolDrag = new ToolDrag(drag.tool(), drag.offsetX(), drag.offsetY(), position);
        drawing = null;
        return true;
    }

    /**
     * Commit a completed floating drag to the character's arrangement.
     * @param x physical horizontal coordinate on release
     * @param y physical vertical coordinate on release
     * @return whether the drag consumed the release
     */
    boolean releaseTool(float x, float y) {
        if (piecePointer != null) {
            dragTool(x, y);
            var pointer = piecePointer;
            piecePointer = null;
            releasePiece(pointer, x, y);
            return true;
        }
        if (!dragTool(x, y)) {
            return false;
        }
        var drag = toolDrag;
        toolDrag = null;
        changeTool(drag.tool(), panel -> panel.dock() == Dock.FLOATING
                ? panel.withPosition(drag.preview().x(), drag.preview().y()) : panel);
        return true;
    }

    /**
     * Scroll the current inventory pane or defer to the camera when over the playing surface.
     * @param x physical display x
     * @param y physical display y
     * @param delta native wheel motion
     * @return whether a panel or modal consumed the wheel
     */
    boolean wheel(float x, float y, double delta) {
        if (lootOpen()) {
            scrollLoot(-(int) Math.signum(delta));
            return true;
        }
        if (careerOpen()) {
            return true;
        }
        if (transactionOpen()) {
            transactionOffset = Math.max(0, transactionOffset - (int) Math.signum(delta));
            drawing = null;
            return true;
        }
        if (world != null && questOpen(world.quest().snapshot())) {
            if (layout != null && questSheetBox().contains(x, y)) {
                scrollQuestSheet(-(int) Math.signum(delta));
            }
            return true;
        }
        if (viewMenu && delta != 0) {
            changeViewPage(-(int) Math.signum(delta));
            return true;
        }
        if (layout == null || world == null || world.confirmed() == null || leaving || viewMenu
                || toolDrag != null || wizardOpen() || targetChoiceOpen() || inventoryLossOpen()) {
            return true;
        }
        Tool hit = layout.toolAt(x, y);
        if (delta != 0 && (hit == Tool.STATUS || hit == Tool.ZIEL || hit == Tool.EREIGNISSE)) {
            scrollCombat(hit, -(int) Math.signum(delta));
        } else if (delta != 0 && (hit == Tool.TASCHEN || hit == Tool.WERTE || hit == Tool.EFFEKTE)) {
            int amount = -(int) Math.signum(delta);
            switch (hit) {
                case TASCHEN -> carryOffset = Math.max(0, carryOffset + amount);
                case WERTE -> ratingsOffset = Math.max(0, ratingsOffset + amount);
                case EFFEKTE -> effectsOffset = Math.max(0, effectsOffset + amount);
                default -> { }
            }
            drawing = null;
        } else if ((hit == Tool.INVENTAR || hit == Tool.AUSRUESTUNG) && delta != 0) {
            var state = world.inventory().snapshot().carrying();
            int step = -(int) Math.signum(delta);
            if (hit == Tool.INVENTAR) {
                inventoryOffset = Math.clamp(inventoryOffset + step, 0, piecesAt(state, "carried").size());
            } else {
                equipmentOffset = Math.clamp(equipmentOffset + step, 0, piecesAt(state, "equipped").size());
            }
            drawing = null;
        } else if (hit == Tool.CHAT && delta != 0) {
            var body = socialInterior(layout.tools.get(hit), hit);
            if (body.width() >= CHAT_WIDTH * layout.scale && body.height() >= 75 * layout.scale) {
                int maximum = chatLines(world.social().snapshot().messages(), body.width()).size();
                chatOffset = Math.clamp(chatOffset + (int) Math.signum(delta), 0, Math.max(0, maximum - 1));
                drawing = null;
            }
        } else if (hit == Tool.GRUPPE && delta != 0) {
            var group = world.social().snapshot();
            int maximum = group.offers().size() + group.members().size();
            groupOffset = Math.clamp(groupOffset - (int) Math.signum(delta), 0, Math.max(0, maximum - 1));
            drawing = null;
        } else if (delta != 0 && (hit == Tool.JOURNAL || hit == Tool.AUFGABEN || hit == Tool.FRAKTIONEN)) {
            var quest = world.quest().snapshot();
            int amount = switch (hit) {
                case JOURNAL -> quest.journal().size();
                case AUFGABEN -> (int) quest.journal().stream().filter(QuestLine::getPinned).count();
                case FRAKTIONEN -> quest.factions().size();
                default -> 0;
            };
            int offset = questOffsets.getOrDefault(hit, 0);
            questOffsets.put(hit, Math.clamp(offset - (int) Math.signum(delta), 0, Math.max(0, amount - 1)));
            drawing = null;
        }
        return isSocialField(field) || !layout.hitsWorld(x, y);
    }

    /** {@return whether a world camera drag may continue in the current mode} */
    boolean allowsCameraDrag() {
        return world != null && world.confirmed() != null && !leaving && !viewMenu && toolDrag == null
                && focusedTool == null && !isSocialField(field) && !wizardOpen() && !targetChoiceOpen()
                && !questOpen(world.quest().snapshot()) && !inventoryLossOpen() && !transactionOpen() && !careerOpen() && !lootOpen() && piecePointer == null;
    }

    /**
     * Use SDL key events for the focused UI, then established world bindings.
     * @param key native SDL key
     * @param repeat whether the event is an auto-repeat
     * @return whether the key belongs to a tool or native account flow
     */
    boolean key(int key, boolean repeat) {
        if (lootOpen()) {
            if (key == SDLK_ESCAPE && !repeat) {
                closeLoot();
            } else if (field == Field.LOOT_RECEIPT && key == SDLK_BACKSPACE) {
                eraseField();
            } else if (field == Field.LOOT_RECEIPT && key == SDLK_RETURN && !repeat) {
                lookupLoot();
            }
            return true;
        }
        if (careerOpen()) {
            if (key == SDLK_ESCAPE && !repeat) {
                closeCareer();
            }
            return true;
        }
        if (transactionOpen()) {
            transactionKey(key, repeat);
            return true;
        }
        if (inventoryLossOpen()) {
            lossKey(key, repeat);
            return true;
        }
        if (wizardOpen()) {
            wizardKey(key, repeat);
            return true;
        }
        if (world != null && questOpen(world.quest().snapshot())) {
            questKey(key, repeat);
            return true;
        }
        if (targetChoiceOpen()) {
            targetChoiceKey(key, repeat);
            return true;
        }
        if (world != null) {
            if (isSocialField(field)) {
                socialKey(key, repeat);
                return true;
            }
            if (key == SDLK_ESCAPE) {
                if (!repeat) {
                    if (piecePointer != null || world.inventory().snapshot().selection() != null) {
                        cancelInventoryInput();
                        drawing = null;
                    } else if (viewMenu || toolDrag != null) {
                        toolDrag = null;
                        closeViewMenu();
                    } else if (focusedTool != null) {
                        focusedTool = null;
                        drawing = null;
                    } else {
                        leave();
                    }
                }
                return true;
            }
            if (viewMenu || toolDrag != null || piecePointer != null || field != null) {
                if (viewMenu && (key == SDLK_LEFT || key == SDLK_RIGHT)) {
                    changeViewPage(key == SDLK_RIGHT ? 1 : -1);
                }
                return true;
            }
            if (key == SDLK_HOME && focusedTool == Tool.KARTE) {
                camera.centrePlayer();
                return true;
            }
            int shortcut = shortcutNumber(key);
            if (shortcut != 0) {
                if (!repeat && !leaving) {
                    world.inventory().invoke(preferences.shortcut(account.profile(), shortcut));
                    drawing = null;
                }
                return true;
            }
            if (key == SDLK_1 || key == SDLK_2) {
                if (!repeat && !leaving && (focusedTool == null || focusedTool == Tool.STATUS)) {
                    world.useCombatShortcut(key == SDLK_1 ? 1 : 2, null);
                }
                return true;
            }
            if (focusedTool == Tool.TASCHEN && !leaving) {
                bagKey(key, repeat);
                return true;
            }
            if (!leaving && (focusedTool == Tool.STATUS || focusedTool == Tool.ZIEL || focusedTool == Tool.EREIGNISSE)) {
                if (key == SDLK_UP || key == SDLK_DOWN) {
                    scrollCombat(focusedTool, key == SDLK_UP ? -1 : 1);
                } else if (focusedTool == Tool.EREIGNISSE && (key == SDLK_LEFT || key == SDLK_RIGHT)) {
                    changeCombatFilter(key == SDLK_LEFT ? -1 : 1);
                }
                return true;
            }
            if (focusedTool != null || leaving) {
                return true;
            }
            if (key == SDLK_TAB && !repeat) {
                world.cycleTarget();
                return true;
            }
            if ((key == SDLK_SPACE || key == SDLK_F) && !repeat) {
                world.attack(key == SDLK_F);
                return true;
            }
            if (key == SDLK_C && !repeat) {
                world.cancelAttack();
                return true;
            }
            if (key == SDLK_R && !repeat) {
                world.revive();
                return true;
            }
            if (key == SDLK_A && !repeat) {
                world.approach();
                return true;
            }
            if (key == SDLK_G && !repeat) {
                world.gesture();
                return true;
            }
            return false;
        }
        if (key == SDLK_TAB && !repeat && !listedFields.isEmpty()) {
            focus(listedFields.get((listedFields.indexOf(field) + 1) % listedFields.size()));
        } else if (key == SDLK_BACKSPACE && !account.busy()) {
            eraseField();
        } else if (key == SDLK_RETURN && !repeat && !account.busy()) {
            enter();
        } else if (key == SDLK_ESCAPE && !repeat) {
            if (account.page() == DesktopAccount.Page.TAKEOVER || account.page() == DesktopAccount.Page.RESUME) {
                account.reset();
            }
            focus(null);
        }
        drawing = null;
        return true;
    }

    /**
     * Keep text navigation and explicit submission in the current social tool.
     * @param key native SDL key
     * @param repeat whether a held key generated the event
     */
    private void socialKey(int key, boolean repeat) {
        if (key == SDLK_ESCAPE && !repeat) {
            focus(null);
        } else if (key == SDLK_BACKSPACE) {
            eraseField();
        } else if (key == SDLK_TAB && !repeat && focusedTool == Tool.CHAT && listedFields.contains(Field.CHAT_RECIPIENT)) {
            focus(field == Field.CHAT_BODY ? Field.CHAT_RECIPIENT : Field.CHAT_BODY);
        } else if (key == SDLK_RETURN && !repeat) {
            switch (field) {
                case CHAT_BODY -> world.social().send();
                case CHAT_RECIPIENT -> focus(Field.CHAT_BODY);
                case GROUP_NAME -> invite();
                default -> { }
            }
        }
    }

    /**
     * Capture every key inside the quest sheet. Enter reads a focused receipt field only.
     * @param key native SDL key
     * @param repeat whether a held key generated the event
     */
    private void questKey(int key, boolean repeat) {
        if (key == SDLK_ESCAPE && !repeat) {
            if (field == Field.QUEST_RECEIPT) {
                focus(null);
            } else {
                closeQuestSheet();
            }
        } else if (field == Field.QUEST_RECEIPT && key == SDLK_BACKSPACE) {
            eraseField();
        } else if (field == Field.QUEST_RECEIPT && key == SDLK_RETURN && !repeat) {
            readQuestReceipt();
        } else if (field != Field.QUEST_RECEIPT && (key == SDLK_UP || key == SDLK_DOWN)) {
            scrollQuestSheet(key == SDLK_UP ? -1 : 1);
        }
    }

    /**
     * Advance only within the visible quest sheet's content.
     * @param lines signed change to the first visible choice or text line
     */
    private void scrollQuestSheet(int lines) {
        questSheetOffset = Math.clamp(questSheetOffset + lines, 0, questSheetLimit);
        drawing = null;
    }

    /**
     * Detect an actively edited world tool field rather than an account or wizard input.
     * @param field focused field, or null when inactive
     * @return whether the focused text belongs to a social tool
     */
    private static boolean isSocialField(Field field) {
        return field == Field.CHAT_BODY || field == Field.CHAT_RECIPIENT || field == Field.GROUP_NAME;
    }

    /**
     * Route chooser keys without opening any world action from a stale row.
     * @param key SDL key symbol
     * @param repeat whether a held key generated the event
     */
    private void targetChoiceKey(int key, boolean repeat) {
        if (key == SDLK_ESCAPE && !repeat) {
            world.closeTargetChoices();
        } else if (key == SDLK_UP || key == SDLK_DOWN) {
            world.moveTargetChoice(key == SDLK_UP ? -1 : 1);
        } else if (key == SDLK_RETURN && !repeat) {
            long highlighted = world.targetChoices().highlighted();
            if (highlighted > 0) {
                world.selectTargetChoice(highlighted);
            }
        }
        drawing = null;
    }

    /**
     * Handle wizard input without falling through to world or roster controls.
     * @param key SDL key symbol
     * @param repeat whether the event is an auto-repeat
     */
    private void wizardKey(int key, boolean repeat) {
        if (key == SDLK_ESCAPE && !repeat) {
            closeWizard();
        } else if (key == SDLK_TAB && !repeat && !listedFields.isEmpty()) {
            focus(listedFields.get((listedFields.indexOf(field) + 1) % listedFields.size()));
        } else if (key == SDLK_BACKSPACE) {
            eraseField();
        } else if (field == null && !repeat) {
            switch (key) {
                case SDLK_LEFT -> wizardPan(-1, 0);
                case SDLK_RIGHT -> wizardPan(1, 0);
                case SDLK_UP -> wizardPan(0, -1);
                case SDLK_DOWN -> wizardPan(0, 1);
                default -> { }
            }
        }
    }

    /** Delete one character in the active native text field. */
    private void eraseField() {
        if (field != null && !value(field).isEmpty()) {
            String text = value(field);
            writeField(field, text.substring(0, text.offsetByCodePoints(text.length(), -1)));
            drawing = null;
        }
    }

    /**
     * Identify the profiled function key registered by the native SDL input path.
     * @param key native SDL key
     * @return one-based shortcut number, or zero for another key
     */
    static int shortcutNumber(int key) {
        return switch (key) {
            case SDLK_F1 -> 1;
            case SDLK_F2 -> 2;
            case SDLK_F3 -> 3;
            case SDLK_F4 -> 4;
            case SDLK_F5 -> 5;
            case SDLK_F6 -> 6;
            case SDLK_F7 -> 7;
            case SDLK_F8 -> 8;
            case SDLK_F9 -> 9;
            case SDLK_F10 -> 10;
            case SDLK_F11 -> 11;
            case SDLK_F12 -> 12;
            default -> 0;
        };
    }

    /** Use Return for the current field's explicit primary action. */
    private void enter() {
        if (account.page() == DesktopAccount.Page.SIGN_IN) {
            if (field == Field.ADDRESS) {
                account.connect(value(Field.ADDRESS));
            } else {
                signIn(false);
            }
        } else if (account.page() == DesktopAccount.Page.PASSWORD) {
            change();
        } else if (account.page() == DesktopAccount.Page.ADMIN_ROSTER) {
            account.inspectRoster(value(Field.ADMIN_LOGIN));
        }
    }

    /**
     * Receive only SDL's committed text for the focused field.
     * @param committed normalized native code points
     */
    void input(String committed) {
        if (field != null && !account.busy()) {
            var text = new StringBuilder(value(field));
            int length = switch (field) {
                case CHAT_BODY -> CHAT_LIMIT;
                case CHAT_RECIPIENT, GROUP_NAME -> NAME_LIMIT;
                case QUEST_RECEIPT, TX_RECEIPT, LOOT_RECEIPT -> 36;
                case TX_MONEY -> 19;
                default -> TEXT_LIMIT;
            };
            committed.codePoints().filter(code -> !Character.isISOControl(code)).limit(length)
                    .takeWhile(code -> text.length() + Character.charCount(code) <= length).forEach(text::appendCodePoint);
            writeField(field, text.toString());
            drawing = null;
        }
    }

    /** Clear sensitive input and cancel current native text focus on window deactivation. */
    void blur() {
        values.remove(Field.PASSWORD);
        values.remove(Field.REPLACEMENT);
        clearToolInput();
        focus(null);
    }

    /**
     * Apply the current text focus, notifying SDL when a screen window is present.
     * @param next new input field or null for a common control
     */
    private void focus(Field next) {
        if (window != 0 && field != next) {
            if (next == null) {
                SDL_StopTextInput(window);
            } else if (field == null) {
                SDL_StartTextInput(window);
            }
        }
        field = next;
        drawing = null;
    }

    /**
     * Draw a focused or idle text field with hidden password contents.
     * Keep all characters of a loot order visible in the compact receipt field.
     * @param box bounds shared with hit testing
     * @param id field key
     * @param hint accessible visible field label
     */
    private void input(Box box, Field id, String hint) {
        paint(box, field == id ? ACCENT : CONTROL, 1);
        float s = layout.scale;
        String raw = value(id);
        String content = id == Field.PASSWORD || id == Field.REPLACEMENT ? "*".repeat(raw.codePointCount(0, raw.length())) : raw;
        text(new Box(box.x() + 10 * s, box.y() + 2 * s, box.width() - 20 * s, 18 * s),
                hint, 11, field == id ? BACK : MUTED);
        text(new Box(box.x() + 10 * s, box.y() + 18 * s, box.width() - 20 * s, 22 * s),
                field == id ? content + "|" : content, id == Field.LOOT_RECEIPT ? 11 : 16, field == id ? BACK : INK);
        listedFields.add(id);
        controls.add(new Control(box, () -> focus(id), paintingTool, paintingMenu));
    }

    /**
     * Draw a button and retain its exact half-open SDL hit box.
     * @param box framebuffer coordinates
     * @param label visible button name
     * @param action explicit selected action
     * @param accent whether to emphasize the control
     */
    private void button(Box box, String label, Runnable action, boolean accent) {
        paint(box, accent ? ACCENT : CONTROL, 2);
        float s = layout.scale;
        text(new Box(box.x() + 10 * s, box.y() + 7 * s, box.width() - 19 * s, box.height()),
                label, 15, accent ? BACK : INK);
        controls.add(new Control(box, action, paintingTool, paintingMenu));
    }

    /**
     * Paint the current rectangle at its tool's opacity and render layer.
     * @param box framebuffer coordinates
     * @param color unshaded panel fill
     * @param depth stacking order beneath labels
     */
    private void paint(Box box, ColorRGBA color, int depth) {
        var geometry = new Geometry("panel", new Quad(box.width(), box.height()));
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", opacity(color));
        material.getAdditionalRenderState().setDepthTest(false);
        material.getAdditionalRenderState().setDepthWrite(false);
        if (paintOpacity < 1) {
            material.getAdditionalRenderState().setBlendMode(BlendMode.Alpha);
        }
        geometry.setMaterial(material);
        geometry.setLocalTranslation(box.x(), layout.height - box.y() - box.height(), paintLayer + depth);
        overlay.attachChild(geometry);
    }

    /**
     * Add bounded text using the same local font render for all values.
     * @param box bounds in framebuffer space
     * @param string actual visible text
     * @param size logical font size
     * @param color selected foreground color
     */
    private void text(Box box, String string, int size, ColorRGBA color) {
        var label = new BitmapText(font);
        String safe = fontText(string);
        float fontSize = size * layout.scale;
        if (box.width() <= 0 || fontSize <= 0) {
            return;
        }
        while (!safe.isEmpty() && font.getLineWidth(safe) * fontSize / font.getPreferredSize() > box.width()) {
            safe = safe.substring(0, safe.length() - 1);
        }
        label.setText(safe);
        label.setSize(fontSize);
        label.setColor(opacity(color));
        label.setLocalTranslation(box.x(), layout.height - box.y(), paintLayer + 9);
        overlay.attachChild(label);
    }

    /**
     * Substitute characters beyond the locally generated glyph atlas for display only.
     * @param text original text, retained unchanged by its state owner
     * @return text that can be drawn by the existing desktop font
     */
    private static String fontText(String text) {
        return text.replaceAll("[^\\x20-\\x7E\\xA0-\\xFF]", ".");
    }

    /**
     * Apply the current tool's opacity without mutating its shared colors.
     * @param color common opaque UI color
     * @return color for this paint pass
     */
    private ColorRGBA opacity(ColorRGBA color) {
        return paintOpacity == 1 ? color : new ColorRGBA(color.r, color.g, color.b, color.a * paintOpacity);
    }

    /**
     * Read a transient field without exposing it through diagnostics.
     * @param id requested field
     * @return current field text
     */
    private String value(Field id) {
        return switch (id) {
            case CHAT_BODY -> world.social().snapshot().draft();
            case CHAT_RECIPIENT -> world.social().snapshot().recipient();
            default -> values.getOrDefault(id, "");
        };
    }

    /**
     * Keep chat text in the visit-scoped model and account fields in their existing owner.
     * @param id field key
     * @param text complete edited content
     */
    private void writeField(Field id, String text) {
        switch (id) {
            case CHAT_BODY -> world.social().draft(text);
            case CHAT_RECIPIENT -> world.social().recipient(text);
            case ADMIN_LOGIN -> {
                account.clearAdminRoster();
                values.put(id, text);
            }
            default -> values.put(id, text);
        }
    }

    /** {@return the user-facing account status, independent of stored secrets} */
    private String notice() {
        return switch (account.notice()) {
            case "" -> preferencesNotice;
            case "BAD_ADDRESS" -> "Adresse ungültig. Der ausgewählte Server bleibt aktiv.";
            case "UNAVAILABLE" -> "Der Server ist nicht erreichbar.";
            case "CONNECTED" -> "Verbindung bestätigt.";
            case "SIGNED_OUT" -> "Abgemeldet.";
            case "REGISTERED" -> "Konto registriert. Jetzt anmelden.";
            case "REGISTRATION_REJECTED" -> "Die Registrierung wurde abgelehnt.";
            case "PASSWORD_CHANGED" -> "Passwort geändert.";
            case "PASSWORD_UNCHANGED" -> "Wähle ein anderes Passwort.";
            case "PASSWORD_LENGTH" -> "Das Passwort hat eine ungültige Länge.";
            case "ACCOUNT_REQUIRED" -> "Die Anmeldung ist nicht mehr gültig.";
            case "ADMIN_REQUIRED" -> "Die Verwaltung ist für dieses Konto gesperrt.";
            case "INVALID_LOGIN" -> "Der Kontoname hat ein ungültiges Format.";
            case "ADMIN_ROSTER" -> "";
            case "RESUME_EXPIRED" -> "Die Frist zur Wiederaufnahme ist abgelaufen.";
            case "RESUME_FAILED" -> "Die Wiederaufnahme wurde unterbrochen. Bitte neu anmelden.";
            case "RESUME_UNAVAILABLE" -> "Die Sitzung kann nicht wiederaufgenommen werden.";
            case "RESUMED" -> "Sitzung wiederaufgenommen.";
            case "TRAVEL_SETTLED" -> "Reise abgeschlossen. Die Figurenwahl ist wieder verfügbar.";
            case "OFFER_UNAVAILABLE" -> "Diese Sitzungsübernahme ist abgelaufen.";
            case "SIGN_IN_FAILED", "LOGIN_REJECTED", "CREDENTIALS_REJECTED", "AUTHENTICATION_FAILED" ->
                    "Anmeldung fehlgeschlagen.";
            case "CHARACTER_REJECTED" -> "Die Figur konnte nicht angelegt werden.";
            case "SIGNED_IN", "TAKEOVER_OFFER", "CHARACTER_SELECTED", "ENTERED", "LEFT", "TAKEN_OVER" -> "";
            default -> account.notice();
        };
    }

    /**
     * Label the current native account page.
     * @param page current account page
     * @return heading displayed for this page
     */
    private static String heading(DesktopAccount.Page page) {
        return switch (page) {
            case PASSWORD -> "Passwort ändern";
            case TAKEOVER -> "Sitzung übernehmen";
            case RESUME -> "Verbindung verloren";
            case ADMIN_ROSTER -> "Kontoverwaltung";
            default -> "JAdventure";
        };
    }

    /**
     * Format the private identifier tightly inside a tool dock.
     * @param value authorized piece key
     * @return visible beginning of the key
     */
    private static String shortKey(String value) {
        return value.substring(0, Math.min(8, value.length()));
    }

    /**
     * Name a native panel.
     * @param tool requested panel
     * @return visible label
     */
    private static String label(Tool tool) {
        return switch (tool) {
            case INVENTAR -> "Inventar";
            case AUSRUESTUNG -> "Ausrüstung";
            case ZIEL -> "Ziel";
            case STATUS -> "Status";
            case CHARAKTER -> "Charakter";
            case UMGEBUNG -> "Umgebung";
            case EREIGNISSE -> "Ereignisse";
            case KARTE -> "Karte";
            case GRUPPE -> "Gruppe";
            case CHAT -> "Chat";
            case JOURNAL -> "Journal";
            case AUFGABEN -> "Aufgaben";
            case FRAKTIONEN -> "Fraktionen";
            case TASCHEN -> "Taschen";
            case WERTE -> "Werte";
            case EFFEKTE -> "Effekte";
            case KURZBEFEHLE -> "Kurzbefehle";
        };
    }

    /**
     * Describe the selected cosmetic form published by the server.
     * @param form body-form catalogue key
     * @return human-readable body form
     */
    private static String body(String form) {
        return "female".equals(form) ? "Weiblich" : "Männlich";
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        if (world != null) {
            world.close();
        }
        blur();
        account.close();
    }

    /** The editable account and visit inputs accepted by SDL. */
    private enum Field {
        /** Server address or local port. */
        ADDRESS,
        /** Account login. */
        LOGIN,
        /** Selected account name for the read-only administrator's roster inquiry. */
        ADMIN_LOGIN,
        /** Current credential. */
        PASSWORD,
        /** Replacement credential. */
        REPLACEMENT,
        /** New character name. */
        NAME,
        /** Existing template address supplied for an administrative edit. */
        WIZARD_TEMPLATE,
        /** ID of a committed wizard operation. */
        WIZARD_RECEIPT,
        /** Exact character name for a group invitation. */
        GROUP_NAME,
        /** Exact recipient for a direct message or ignore rule. */
        CHAT_RECIPIENT,
        /** Visit-scoped message draft. */
        CHAT_BODY,
        /** Exact historical quest order used only for a receipt read. */
        QUEST_RECEIPT,
        /** Authored recipe or gathering contact key. */
        TX_RECIPE,
        /** Exact attempted transaction UUID for read-only lookup. */
        TX_RECEIPT,
        /** Original personal loot order entered for a read-only owner receipt lookup. */
        LOOT_RECEIPT,
        /** Whole coin amount explicitly offered from a private wallet. */
        TX_MONEY
    }

    /**
     * SDL hit rectangle and exact selected control action.
     * @param box screen-space hit test
     * @param action native foreground operation
     * @param tool owning tool, or null for a top-level control
     * @param menu whether this control belongs to the modal view menu
     */
    private record Control(Box box, Runnable action, Tool tool, boolean menu) { }

    /**
     * One uncommitted floating-panel pointer gesture.
     * @param tool panel being moved
     * @param offsetX pointer offset from the panel's left edge
     * @param offsetY pointer offset from the panel's top edge
     * @param preview temporary placement
     */
    private record ToolDrag(Tool tool, float offsetX, float offsetY, Panel preview) { }

    /**
     * The exact cosmetic preview for the roster or creation form.
     * @param race catalogue race key
     * @param body catalogue body form
     * @param vocation confirmed permanent class, or empty before selection
     */
    private record Appearance(String race, String body, String vocation) { }

    /**
     * Reminder of the latest quest booking attempted in this window.
     * @param profile exact local server and character
     * @param order exact UUID sent for confirmation
     */
    private record QuestReceiptKey(Profile profile, String order) { }

    /**
     * Inventory row with the exact identity and revision used when it was drawn.
     * @param box input bounds
     * @param piece exact piece ID
     * @param revision rendered inventory revision
     * @param index location in the displayed inventory ordering
     */
    private record PieceRow(Box box, String piece, long revision, int index) { }

    /**
     * Captured pointer press on the exact inventory revision.
     * @param selection exact initial identity
     * @param x initial horizontal coordinate
     * @param y initial vertical coordinate
     * @param moved whether the press exceeded the threshold for a drag
     */
    private record PiecePointer(Selection selection, float x, float y, boolean moved) { }

    /**
     * Confirmed inventory destination.
     * @param action requested operation
     * @param target exact container or slot when present
     * @param label visible destination name
     */
    private record Destination(DesktopInventoryState.Action action, String target, String label) { }

    /**
     * Visible target of a pointer release.
     * @param box input bounds
     * @param destination location or action
     */
    private record DestinationHit(Box box, Destination destination) { }

    /** Colors and redundant labels for the six server grades. */
    private enum PieceGrade {
        /** Worn starter equipment. */
        GREY("I", "Abgenutzt", new ColorRGBA(.73f, .73f, .73f, 1)),
        /** Basic crafted equipment. */
        WHITE("II", "Einfach", ColorRGBA.White),
        /** Uncommon equipment. */
        GREEN("III", "Ungewöhnlich", new ColorRGBA(.62f, .88f, .54f, 1)),
        /** Rare equipment. */
        BLUE("IV", "Selten", new ColorRGBA(.53f, .76f, .98f, 1)),
        /** High-grade equipment. */
        SILVER("V", "Hochwertig", new ColorRGBA(.78f, .84f, .91f, 1)),
        /** Exceptional equipment. */
        GOLD("VI", "Außergewöhnlich", new ColorRGBA(.97f, .80f, .43f, 1));

        /** Visible numerical grade. */
        private final String roman;
        /** Visible grade name. */
        private final String label;
        /** Complementary grade color for a dark badge. */
        private final ColorRGBA color;

        /**
         * Pair the released grade with its accessible presentation.
         * @param roman numerical grade in Roman script
         * @param label German quality name
         * @param color complementary badge color for a dark background
         */
        PieceGrade(String roman, String label, ColorRGBA color) {
            this.roman = roman;
            this.label = label;
            this.color = color;
        }

        /**
         * Interpret explicit wire numbers independently of enum order.
         * @param grade confirmed grade from the private inventory projection
         * @return presentation of a known grade, or null until one is released
         */
        static PieceGrade at(int grade) {
            return switch (grade) {
                case 1 -> GREY;
                case 2 -> WHITE;
                case 3 -> GREEN;
                case 4 -> BLUE;
                case 5 -> SILVER;
                case 6 -> GOLD;
                default -> null;
            };
        }
    }

    /**
     * Render-relevant portion of network and screen state.
     * @param width framebuffer width
     * @param height framebuffer height
     * @param page native account page
     * @param busy text or buttons are waiting for network
     * @param result latest matched protocol status
     * @param roster most recent private roster
     * @param own authorized self
     * @param target selected visible actor
     * @param combat current private combat response
     * @param character authorized own character labels
     * @param surroundings labels from the current personal view
     * @param events confirmed feedback for the current visit
     * @param targetWithdrawn whether a previously selected identifying reference was removed
     * @param wizard current wizard modal or null when closed
     * @param wizardAvailable whether the current visit may open the wizard tool
     * @param terrain confirmed terrain for the open personal map
     * @param targetChoice independently rendered target list or action
     * @param social confirmed group state, received chat and pending local composer
     * @param quest private confirmed task and conversation state
     * @param talkAvailable whether the selected NPC can currently be approached in dialogue
     * @param inventory private inventory, selected row and outstanding confirmation
     * @param effects still active personal effects with remaining time
     * @param shortcuts ranked, privately confirmed action rows for this visit
     * @param practice privately confirmed ranks of the ordinary weapon families
     * @param transactions exact current transaction tool projection
     * @param transactionClock wall-clock seconds only while a workshop timer is displayed
     * @param career private class preview and progression for the current visit
     * @param loot personally released claims, original result and current selection
     */
    private record Drawing(int width, int height, DesktopAccount.Page page, boolean busy, String result,
                           de.jadventure.facade.game.client.protocol.Roster roster,
                           VisibleActor own, VisibleActor target, CombatState combat,
                           List<String> character, List<String> surroundings, List<DesktopCombatState.Event> events, boolean targetWithdrawn,
                           WizardDesktopState.Snapshot wizard, boolean wizardAvailable, Terrain terrain,
                           DesktopTargetChoice.View targetChoice, DesktopSocialState.Snapshot social,
                           DesktopQuestState.Snapshot quest, boolean talkAvailable, DesktopInventoryState.Snapshot inventory,
                           List<String> effects, List<DesktopCombatState.Shortcut> shortcuts, Map<String, Integer> practice,
                           DesktopTransactions.Snapshot transactions, long transactionClock, DesktopCareer.Snapshot career,
                           DesktopLoot.Snapshot loot) { }
}
