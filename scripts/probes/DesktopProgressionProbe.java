package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.NullRenderer;
import de.jadventure.client.DesktopPreferences.Profile;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.LootEntry;
import de.jadventure.facade.game.client.protocol.Roster;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static de.jadventure.client.CarryingAccountProbe.require;

/**
 * Drive the compiled native progression tools through the ordinary account worker and render their input geometry offscreen.
 *
 * <p>The disposable server admits an original starter choice and a fresh classless character given fixture experience.
 * Real rendered controls request the class preview, spend a point, finish the announced practice and activate its direction.
 * A second account tries to read the first character's original collection.</p>
 */
final class DesktopProgressionProbe {
    /** Fixed offscreen content size matching the ordinary default native layout. */
    private static final Camera CAMERA = new Camera(960, 600);
    /** Disposable local owner account name. */
    private static final String OWNER = "careerdesk88";
    /** Disposable local account with no claim on the first figure's awards. */
    private static final String OTHER = "careerpeer88";
    /** Password of the wholly synthetic account in the carrying probe's shared setup. */
    private static final String PASSWORD = "Exercise-only-P253";

    /** Probe uses no shared runtime state outside the dedicated child process. */
    private DesktopProgressionProbe() { }

    /**
     * Create temporary accounts or drive the authenticated fixture's desktop after server restart.
     * @param args isolated port followed by {@code seed}, {@code --poll} or {@code --push}
     * @throws Exception if a connection, rendered input, practice or exact confirmed result fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        if ("seed".equals(args[1])) {
            try (var link = AccountLink.personal(port)) {
                UUID owner = CarryingAccountProbe.enter(link, OWNER, "Arin");
                require("LEFT".equals(link.request(Account.newBuilder().setOperation("leave")).getMessage()), "completed initial visit");
                System.out.println("DESKTOP_PROGRESSION_SEED " + owner);
            }
            try (var link = AccountLink.personal(port)) {
                CarryingAccountProbe.enter(link, OTHER, "Tia");
                require("LEFT".equals(link.request(Account.newBuilder().setOperation("leave")).getMessage()), "completed second fixture visit");
            }
            return;
        }
        boolean pushed = "--push".equals(args[1]);
        try (var link = pushed ? AccountLink.desktop(port) : AccountLink.personal(port);
             var otherLink = pushed ? AccountLink.desktop(port) : AccountLink.personal(port);
             var ui = desktop(port, "progression"); var other = desktop(port, "other")) {
            var owner = admit(link, OWNER);
            adopt(ui, link, port, owner);
            pump(ui, () -> world(ui) != null && world(ui).confirmed() != null);
            career(ui);
            System.out.println("DESKTOP_PROGRESSION_P281_CAREER_OK selection=previewed points=versioned arcane=confirmed "
                    + "view=" + (pushed ? "push" : "poll"));
            var otherId = admit(otherLink, OTHER);
            adopt(other, otherLink, port, otherId);
            pump(other, () -> world(other) != null && world(other).confirmed() != null);
            String order = loot(ui, link);
            foreignLoot(other, order);
        }
        System.out.println("DESKTOP_PROGRESSION_P281_LOOT_OK copper=37 experience=4500 batch=10+1 lost=original-order remaining=unchanged other=denied "
                + "view=" + (pushed ? "push" : "poll"));
    }

    /**
     * Use real native class, allocation and course action rectangles with confirmed private payloads.
     * @param ui admitted native desktop for the original character
     * @throws Exception if any class route or checked native action cannot be observed
     */
    private static void career(NativeDesktop ui) throws Exception {
        click(ui, 276, 27);
        click(ui, 586, 86);
        pump(ui, () -> careerState(ui).state() != null);
        require(careerState(ui).state().getProfessionsCount() == 5, "server published class catalogue");
        click(ui, 243, 236);
        pump(ui, () -> careerState(ui).preview() != null);
        var preview = careerState(ui).preview();
        require(preview.getProfession().equals("MAGE") && preview.getEquipmentList().contains("Erster Zauberstab")
                && preview.getDirectionsList().contains("arcane") && careerState(ui).state().getProfession().isEmpty(),
                "real pre-confirmation starter kit and directions are not granted yet");
        click(ui, 488, 441);
        pump(ui, () -> careerState(ui).state() != null && careerState(ui).state().getProfession().equals("MAGE"));
        pump(ui, () -> world(ui).inventory().snapshot().carrying() != null && world(ui).inventory().snapshot().carrying()
                .getPiecesList().stream().anyMatch(piece -> piece.getName().equals("Erster Zauberstab") && piece.getSlotsCount() > 0));
        var before = careerState(ui).state();
        require(before.getLevel() == 10 && before.getFreePoints() == 18, "fixture experience grants level ten and 18 points");
        click(ui, 383, 205);
        require(world(ui).career().blocksAbilities() && world(ui).combatShortcuts().isEmpty(), "old action grants withdrew immediately");
        pump(ui, () -> careerState(ui).state() != null && careerState(ui).state().getVersion() > before.getVersion());
        require(careerState(ui).state().getFreePoints() == 17 && careerState(ui).state().getAttributesOrThrow("CHARISMA")
                == before.getAttributesOrThrow("CHARISMA") + 1, "exactly one captured attribute point spent");
        click(ui, 594, 265);
        pump(ui, () -> careerState(ui).state() != null && careerState(ui).state().hasPractice());
        String exercise = careerState(ui).state().getExercise();
        String first = careerState(ui).state().getPractice().getId();
        click(ui, 739, 101);
        click(ui, 276, 27);
        click(ui, 586, 86);
        pump(ui, () -> careerState(ui).state() != null && careerState(ui).state().hasPractice());
        require(careerState(ui).state().getExercise().equals(exercise) && careerState(ui).state().getPractice().getId().equals(first),
                "reopening the current visit reads the same live challenge and interaction");
        pump(ui, () -> world(ui).combat().getStep() >= careerState(ui).state().getPractice().getDueStep());
        click(ui, 276, 443);
        pump(ui, () -> careerState(ui).state() != null && careerState(ui).state().hasPractice()
                && careerState(ui).state().getPractice().getPhase().equals("CASTING"));
        var cue = careerState(ui).state().getPractice();
        require(careerState(ui).state().getExercise().equals(exercise) && !cue.getId().equals(first),
                "announced cast maps to a new exact interaction of the original course");
        pump(ui, () -> world(ui).combat().getStep() >= cue.getDueStep());
        click(ui, 276, 443);
        pump(ui, () -> careerState(ui).state() != null && careerState(ui).state().getLearnedList().contains("arcane"));
        require(careerState(ui).state().getDirection().isEmpty(), "training remains independent of active direction");
        click(ui, 594, 265);
        pump(ui, () -> careerState(ui).state() != null && careerState(ui).state().getDirection().equals("arcane"));
        pump(ui, () -> !world(ui).career().blocksAbilities());
        click(ui, 739, 101);
    }

    /**
     * Drop an actually booked reply before it reaches the desktop and use the exact same original request to resolve it.
     * @param ui native desktop for the original authorized claimant
     * @param link exact account authority used by the native view and the controlled lost-response boundary
     * @return original receipt ID tested on the other profile
     * @throws Exception if a response, exact original piece or UI outcome is incorrect
     */
    private static String loot(NativeDesktop ui, AccountLink link) throws Exception {
        openLoot(ui);
        var initial = lootState(ui).list();
        require(initial.getEntriesCount() == 11 && initial.getExperience() == 4_500 && initial.getCopperBalance() == 37,
                "only the owner can see the eleven exact reward pieces and confirmed copper and experience");
        click(ui, 421, 177);
        pump(ui, () -> world(ui).canReturnLink());
        require(lootState(ui).firstBatch(), "ten-claim collection is visible as a separate proposal");
        require(ui.press(629, 332, true), "rendered collect button consumed exact proposal");
        var attempted = lootState(ui).attempt();
        require(attempted != null && attempted.claims().isEmpty(), "rendered confirmation staged an exact batch order");
        Account delayed = link.request(world(ui).loot().next());
        var original = delayed.getPlay().getLoot().getBatch();
        require("APPLIED".equals(original.getStatus()) && original.getClaimedCount() == 10 && original.getMore(),
                "server booked exactly ten of eleven actual pieces, and recorded an original remainder");
        var remaining = initial.getEntriesList().stream().filter(entry -> !original.getClaimedList().contains(entry.getId())).toList();
        require(remaining.size() == 1, "ten exact originally visible claims were booked once");
        var oldVisit = world(ui);
        link.close();
        pump(ui, () -> world(ui) != null && world(ui) != oldVisit && world(ui).confirmed() != null);
        openLoot(ui);
        require(lootState(ui).unresolved() && lootState(ui).receipt() == null && attempted.equals(lootState(ui).attempt()),
                "the actual recovered account retains the exact unconfirmed original order");
        click(ui, 648, 334);
        pump(ui, () -> lootState(ui).receipt() != null && !lootState(ui).busy());
        require(original.equals(lootState(ui).receipt()) && !lootState(ui).unresolved(), "retry returned the exact original receipt");
        require(lootState(ui).list().getEntriesList().equals(remaining) && lootState(ui).more(),
                "partial collection preserves the remaining claim and its confirmed hint");
        click(ui, 603, 235);
        pump(ui, () -> "LOOT_ORIGINAL_RECEIPT".equals(lootState(ui).notice()));
        require(original.equals(lootState(ui).receipt()), "authorized read-only lookup returns the same exact original");
        click(ui, 594, 99);
        pump(ui, () -> !lootState(ui).busy());
        require(lootState(ui).list().getEntriesList().equals(remaining) && lootState(ui).more()
                        && original.equals(lootState(ui).receipt()),
                "unchanged scan preserves the remaining claim, hint and original receipt");
        click(ui, 294, 211);
        click(ui, 638, 332);
        pump(ui, () -> lootState(ui).receipt() != null && !lootState(ui).busy() && lootState(ui).list().getEntriesCount() == 0);
        List<String> expected = remaining.stream().map(LootEntry::getId).toList();
        require(!lootState(ui).receipt().getOrder().equals(original.getOrder())
                && lootState(ui).receipt().getClaimedList().equals(expected) && !lootState(ui).more(),
                "separate new collection replaces the old receipt and its remainder");
        return original.getOrder();
    }

    /**
     * Verify the second native profile sees no first-owner claims and cannot resolve the same original order.
     * @param ui native desktop for the independent second character
     * @param order first claimant's already confirmed original order
     * @throws InterruptedException if waiting for the real account response is interrupted
     */
    private static void foreignLoot(NativeDesktop ui, String order) throws InterruptedException {
        openLoot(ui);
        require(lootState(ui).list().getEntriesCount() == 0 && lootState(ui).list().getExperience() == 0
                && lootState(ui).list().getCopperBalance() != 37, "foreign profile receives no owner-only details");
        click(ui, 625, 192);
        ui.input(order);
        ui.update(.016f, CAMERA);
        click(ui, 601, 233);
        pump(ui, () -> "LOOT_RECEIPT_MISSING".equals(lootState(ui).notice()));
        require(lootState(ui).receipt() == null, "foreign profile cannot read the original receipt");
    }

    /**
     * Open the separate actual personal loot tool from the native view menu.
     * @param ui confirmed account desktop to operate
     * @throws InterruptedException if waiting for the real account response is interrupted
     */
    private static void openLoot(NativeDesktop ui) throws InterruptedException {
        click(ui, 276, 27);
        click(ui, 450, 86);
        pump(ui, () -> lootState(ui).list() != null);
    }

    /**
     * Admit a previously registered fixture through its ordinary login and roster.
     * @param link new authorized link
     * @param login selected disposable owner
     * @return exact character and authentic recovery ticket of the current admission
     * @throws Exception if authentication, selection or admission fails
     */
    private static Admission admit(AccountLink link, String login) throws Exception {
        var session = link.request(Account.newBuilder().setOperation("login").setLogin(login).setPassword(PASSWORD));
        require("SIGNED_IN".equals(session.getMessage()), "temporary account admitted");
        String id = session.getRoster().getHeroes(0).getId();
        require("CHARACTER_SELECTED".equals(link.request(Account.newBuilder().setOperation("select")
                .setRoster(Roster.newBuilder().setSelected(id))).getMessage()), "current exact character selected");
        var entered = link.request(Account.newBuilder().setOperation("enter"));
        require("ENTERED".equals(entered.getMessage()), "current exact character entered");
        String token = entered.getToken().isEmpty() ? session.getToken() : entered.getToken();
        require(!token.isEmpty(), "server issued the ordinary recovery ticket");
        return new Admission(UUID.fromString(id), token);
    }

    /**
     * Create an independent native account desktop with offscreen rendering and no live personal preferences.
     * @param port private account port
     * @param name temporary profile file stem
     * @return real desktop with its foreground display replaced by the offscreen renderer
     */
    private static NativeDesktop desktop(int port, String name) {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        return new NativeDesktop(assets, new Node("gui"), new Node("scene"), new RenderManager(new NullRenderer()),
                new CameraRig(), 0, port, Path.of(name + ".properties"));
    }

    /**
     * Hand an already authenticated connection to the ordinary desktop view without speeding up its worker.
     * @param ui desktop whose account will receive this real admission
     * @param link currently authenticated account link
     * @param port exact selected local endpoint
     * @param admission exact selected character and issued transient resume ticket
     * @throws ReflectiveOperationException if probe setup no longer matches the account fields
     */
    private static void adopt(NativeDesktop ui, AccountLink link, int port, Admission admission) throws ReflectiveOperationException {
        var account = (DesktopAccount) read(ui, "account");
        write(account, "link", link);
        write(account, "page", DesktopAccount.Page.WORLD);
        write(account, "profile", new Profile(port, admission.hero()));
        write(account, "resume", admission.token());
    }

    /**
     * Exact authenticated startup state captured from the ordinary login and enter responses.
     * @param hero selected exact character
     * @param token current authenticated recovery ticket
     */
    private record Admission(UUID hero, String token) { }

    /**
     * Consume the actual topmost control hit by a pointer press and redraw any changed input surface.
     * @param ui desktop that owns this display
     * @param x physical pixel coordinate from the left
     * @param y physical pixel coordinate from the top
     */
    private static void click(NativeDesktop ui, float x, float y) {
        require(ui.press(x, y, true), "native click not consumed at " + x + "," + y);
        ui.update(.016f, CAMERA);
    }

    /**
     * Advance normal native rendering until the authentic account worker's verified result is visible.
     * @param ui desktop drawing this workflow
     * @param done observable completion condition
     * @throws InterruptedException if waiting for the ordinary render loop is interrupted
     */
    private static void pump(NativeDesktop ui, BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + 8_000_000_000L;
        do {
            ui.update(.016f, CAMERA);
            if (done.getAsBoolean()) {
                return;
            }
            Thread.sleep(6);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Timed out waiting for the native progression: "
                + (world(ui) == null ? ((DesktopAccount) read(ui, "account")).notice() : careerState(ui)));
    }

    /**
     * Read the regular desktop's current account world owner.
     * @param ui active native window
     * @return exact world of the offscreen native window
     */
    private static AccountDesktopView world(NativeDesktop ui) {
        return (AccountDesktopView) read(ui, "world");
    }

    /**
     * Query the state used by actual native drawing and input decisions.
     * @param ui active native window
     * @return class tool state of the current personally confirmed view
     */
    private static DesktopCareer.Snapshot careerState(NativeDesktop ui) {
        return world(ui).career().snapshot();
    }

    /**
     * Query the authorized loot state used by the actual native account drawing.
     * @param ui active native window
     * @return loot tool state of the current personally confirmed view
     */
    private static DesktopLoot.Snapshot lootState(NativeDesktop ui) {
        return world(ui).loot().snapshot();
    }

    /**
     * Retrieve one native input fixture field without modifying application state.
     * @param owner probe target
     * @param name declared field name
     * @return current field value from authentic client state
     */
    private static Object read(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException mismatch) {
            throw new IllegalStateException("Native progression probe fixture no longer matches " + name, mismatch);
        }
    }

    /**
     * Install a valid link or session setting in the ordinary startup state of the offscreen probe.
     * @param owner desktop account object
     * @param name declared startup field
     * @param value authenticated profile, link or page
     * @throws ReflectiveOperationException if this fixture no longer matches the current native account
     */
    private static void write(Object owner, String name, Object value) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }
}
