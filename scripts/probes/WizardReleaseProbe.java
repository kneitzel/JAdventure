package de.jadventure.client;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.LootExchange;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGround.Action;
import de.jadventure.facade.game.client.protocol.WizardGroundObject;
import de.jadventure.facade.game.client.protocol.WizardGroundProposal;
import de.jadventure.facade.game.client.protocol.WizardGroundView;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Check role-gated wizard tools and exact audit receipts through a packaged release.
 *
 * <p>The initial phase tests separate authorized and ordinary accounts and submits
 * the confirmed ground proposal. The restart phase reopens the wizard account,
 * reads the original audit receipt and compares it with the recorded evidence.</p>
 */
final class WizardReleaseProbe {
    /** Temporary operator bootstrap credential for this local probe only. */
    private static final String BOOTSTRAP = "Bootstrap-only-P249";
    /** Locally generated test identities use only this disposable credential. */
    private static final String PASSWORD = "Wizard-probe-only-P249";
    /** Current CSRF token from the product's browser form. */
    private static final Pattern FORM_KEY = Pattern.compile("name=csrf value=([A-Za-z0-9_-]+)");
    /** Existing sword template in the original authoring exercise. */
    private static final String BLADE = "item:practice-blade";
    /** Existing shield template added to the disposable published exercise. */
    private static final String SHIELD = "item:practice-shield";

    /** Prevent instantiation. */
    private WizardReleaseProbe() {
    }

    /**
     * Exercise wizard authority and one committed effect or read the original account receipt after restart.
     * @param args port, test-only receipt file, and initial or restart phase
     * @throws Exception if a real account operation or expectation fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path evidence = Path.of(args[1]);
        if (args[2].equals("restart")) {
            try (var wizard = AccountLink.personal(port)) {
                enter(wizard, false);
                var saved = Struct.parseFrom(Files.readAllBytes(evidence));
                String order = saved.getFieldsOrThrow("proposal").getStringValue();
                require(saved.equals(wizard(wizard, arguments("receipt", "proposal", order), "WIZARD_APPLIED").getSpecial()),
                        "exact original audit after package restart");
                require(hasPiece(wizard, saved.getFieldsOrThrow("target").getStringValue()), "same original loose item after restart");
                restoreDesktopGround(wizard, evidence);
                expect(wizard, op("logout"), "SIGNED_OUT");
            }
            System.out.println("WIZARD_P249_RESTART_OK audit=original ground=original");
            return;
        }
        var browser = new Browser(port);
        require(browser.post(Map.of("action", "login", "login", "admin", "password", BOOTSTRAP)).contains("SIGNED_IN"), "bootstrap admin");
        require(browser.post(Map.of("action", "change", "password", BOOTSTRAP, "replacement", PASSWORD)).contains("PASSWORD_CHANGED"), "changed admin password");
        require(browser.post(Map.of("action", "login", "login", "admin", "password", PASSWORD)).contains("SIGNED_IN"), "active admin browser");
        try (var ordinary = AccountLink.personal(port)) {
            enter(ordinary, true);
            require(!wizard(ordinary, arguments("inspect"), "WIZARD_UNAVAILABLE").hasSpecial(), "ordinary visitors receive no privileged fields");
            require(!ground(ordinary, WizardGround.newBuilder().setAction(Action.REGION), "WIZARD_UNAVAILABLE").hasWizardGroundView(),
                    "ordinary visitors receive no typed privileged projection");
            expect(ordinary, op("logout"), "SIGNED_OUT");
        }
        flags(browser, true);
        String piece;
        String hidden;
        try (var wizard = AccountLink.personal(port)) {
            enter(wizard, false);
            exerciseDesktopGround(wizard, evidence);
            var inspection = wizard(wizard, arguments("inspect"), "WIZARD_INSPECTION").getSpecial();
            require(inspection.getFieldsOrThrow("area").getStringValue().equals("zone:river-yard"), "configured active release loaded");
            var prepare = arguments("prepare", "kind", "CREATE_ITEM", "template", "item:practice-blade");
            prepare.putFields("x", number(5)).putFields("y", number(0));
            var draft = wizard(wizard, prepare, "WIZARD_CONFIRM_REQUIRED").getSpecial();
            String proposal = draft.getFieldsOrThrow("proposal").getStringValue();
            require(draft.getFieldsOrThrow("target").getStringValue().equals(proposal)
                    && draft.getFieldsOrThrow("template").getStringValue().equals("item:practice-blade")
                    && draft.getFieldsOrThrow("x").getNumberValue() == 5 && draft.getFieldsOrThrow("y").getNumberValue() == 0,
                    "preview shows the exact piece, template and destination before approval");
            require(!hasPiece(wizard, proposal), "prepared effect is not visible before approval");
            var receipt = wizard(wizard, arguments("confirm", "proposal", proposal), "WIZARD_APPLIED").getSpecial();
            piece = receipt.getFieldsOrThrow("target").getStringValue();
            require(hasPiece(wizard, piece), "exact committed piece visible in the privileged inspection");
            require(!expect(wizard, op("frame").setPlay(Play.newBuilder().setBase(0)), "").getPlay()
                    .getInventoryList().contains(piece), "world intervention creates no personal inventory item");
            Files.write(evidence, receipt.toByteArray());
            var removal = wizard(wizard, arguments("prepare", "kind", "REMOVE_ITEM", "target", piece), "WIZARD_CONFIRM_REQUIRED").getSpecial();
            expect(wizard, op("leave"), "LEFT");
            expect(wizard, op("enter"), "ENTERED");
            wizard(wizard, arguments("confirm", "proposal", removal.getFieldsOrThrow("proposal").getStringValue()), "WIZARD_UNAVAILABLE");
            require(hasPiece(wizard, piece), "ending the original visit discarded its pending change");
            hidden = preview(wizard, edit(groundRegion(wizard), Action.PREPARE_REMOVE).setTarget(piece)).getId();
            flags(browser, false);
            long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
            while (wizard.available() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            require(!wizard.available(), "role change immediately cuts off the prior privileged connection");
        }
        try (var revoked = AccountLink.personal(port)) {
            enter(revoked, false);
            ground(revoked, WizardGround.newBuilder().setAction(Action.CONFIRM).setArea("zone:river-yard")
                    .setProposal(hidden), "WIZARD_UNAVAILABLE");
            wizard(revoked, arguments("receipt", "proposal", piece), "WIZARD_UNAVAILABLE");
            require(!ground(revoked, WizardGround.newBuilder().setAction(Action.REGION), "WIZARD_UNAVAILABLE").hasWizardGroundView(),
                    "a fresh account visit with revoked wizard role receives no ground projection");
            expect(revoked, op("logout"), "SIGNED_OUT");
        }
        flags(browser, true);
        try (var restored = AccountLink.personal(port)) {
            enter(restored, false);
            ground(restored, WizardGround.newBuilder().setAction(Action.CONFIRM).setArea("zone:river-yard")
                    .setProposal(hidden), "WIZARD_UNAVAILABLE");
            require(hasPiece(restored, piece), "revoking the role fenced the unconfirmed typed removal even after role restoration");
            var report = wizard(restored, arguments("corrections"), "WIZARD_CORRECTIONS").getSpecial().getFieldsOrThrow("report").getStringValue();
            require(report.startsWith("hour,minute,x,y,movement") && !report.contains(piece), "aggregate export without an object identity");
            expect(restored, op("logout"), "SIGNED_OUT");
        }
        System.out.println("WIZARD_P249_OK role=checked leave=fenced audit=committed inspection=separate");
    }

    /**
     * Exercise the same typed operations the Desktop wizard uses in one published area.
     * @param link current wizard visit
     * @param evidence base path for private disposable receipt evidence
     * @throws Exception if a wire operation, assertion or evidence write fails
     */
    private static void exerciseDesktopGround(AccountLink link, Path evidence) throws Exception {
        var empty = groundRegion(link);
        require(empty.getArea().equals("zone:river-yard") && empty.getWidth() == 7 && empty.getHeight() == 4
                && empty.getRowsCount() == 4 && empty.getObjectsCount() == 0,
                "typed tile camera excludes the present NPCs and fixed find site");
        ground(link, edit(empty, Action.PREPARE_CREATE).setTemplate("item:no-such-template").setX(5).setY(0),
                "WIZARD_UNAVAILABLE");
        ground(link, edit(empty, Action.PREPARE_CREATE).setTemplate(BLADE).setX(4).setY(3), "WIZARD_UNAVAILABLE");
        ground(link, edit(empty, Action.PREPARE_CREATE).setArea("zone:other").setTemplate(BLADE).setX(5).setY(0),
                "WIZARD_UNAVAILABLE");
        ground(link, WizardGround.newBuilder().setAction(Action.REGION).setTemplate(BLADE), "WIZARD_UNAVAILABLE");
        require(groundRegion(link).equals(empty), "rejected template, blocked cell and foreign area leave the view unchanged");

        var created = preview(link, edit(empty, Action.PREPARE_CREATE).setTemplate(BLADE).setX(5).setY(0));
        require(created.getAction() == Action.PREPARE_CREATE && created.getId().equals(created.getTarget())
                && created.getTemplate().equals(BLADE) && created.hasX() && created.hasY()
                && created.getX() == 5 && created.getY() == 0, "creation proposal names the exact template, reserved identity and position");
        require(groundRegion(link).equals(empty), "preview has no effect on the published area");
        commit(link, empty, created);
        var withBlade = groundRegion(link);
        var blade = piece(withBlade, created.getTarget());
        require(withBlade.getRevision() > empty.getRevision() && blade.getPieceId().equals(blade.getId())
                && blade.getTemplate().equals(BLADE) && blade.getName().equals("Practice Blade")
                && blade.getKind().equals("SWORD") && blade.getUnits().equals("1")
                && blade.getUnitGrams() > 0 && blade.getX() == 5 && blade.getY() == 0, "typed view names the exact embedded piece and its released data");
        ground(link, edit(empty, Action.PREPARE_MOVE).setTarget(blade.getId()).setX(6).setY(0), "WIZARD_UNAVAILABLE");
        var cancelled = preview(link, edit(withBlade, Action.PREPARE_MOVE).setTarget(blade.getId()).setX(6).setY(0));
        ground(link, WizardGround.newBuilder().setAction(Action.CANCEL), "WIZARD_CANCELLED");
        ground(link, order(withBlade, Action.CONFIRM, cancelled.getId()), "WIZARD_UNAVAILABLE");
        require(groundRegion(link).equals(withBlade), "a stale revision and a cancelled move do not affect the original piece");

        var move = preview(link, edit(withBlade, Action.PREPARE_MOVE).setTarget(blade.getId()).setX(6).setY(0));
        commit(link, withBlade, move);
        var moved = groundRegion(link);
        require(piece(moved, blade.getId()).getX() == 6, "movement retains the exact ground identity");
        var change = preview(link, edit(moved, Action.PREPARE_CHANGE).setTarget(blade.getId()).setTemplate(SHIELD));
        var changed = commit(link, moved, change);
        var withShield = groundRegion(link);
        var shield = piece(withShield, blade.getId());
        require(shield.getPieceId().equals(blade.getPieceId()) && shield.getX() == 6 && shield.getY() == 0
                && shield.getTemplate().equals(SHIELD) && shield.getKind().equals("SHIELD"),
                "changing a template retains the original piece identity and confirmed location");
        Files.write(evidence.resolveSibling("ground-change.bin"), changed.toByteArray());

        var temporary = preview(link, edit(withShield, Action.PREPARE_CREATE).setTemplate(BLADE).setX(4).setY(0));
        commit(link, withShield, temporary);
        var beforeRemoval = groundRegion(link);
        long experience = experience(link);
        var claims = claims(link);
        var remove = preview(link, edit(beforeRemoval, Action.PREPARE_REMOVE).setTarget(temporary.getTarget()));
        require(piece(groundRegion(link), temporary.getTarget()).getX() == 4, "removal preview retains the existing item");
        var removed = commit(link, beforeRemoval, remove);
        var afterRemoval = groundRegion(link);
        require(afterRemoval.getObjectsList().equals(List.of(shield)), "administrative removal only removes the target ground object");
        require(experience(link) == experience && claims(link).equals(claims), "administrative removal gives no experience or loot claims");
        Files.write(evidence.resolveSibling("ground-removal.bin"), removed.toByteArray());
        System.out.println("WIZARD_GROUND_P249_OK create=exact move=exact change=exact remove=without-reward");
    }

    /**
     * Check both committed effects and original typed receipts on a new server process.
     * @param link newly entered wizard visit
     * @param evidence base path of the original receipt files
     * @throws Exception if the restored world or either response differs
     */
    private static void restoreDesktopGround(AccountLink link, Path evidence) throws Exception {
        var changed = WizardGroundProposal.parseFrom(Files.readAllBytes(evidence.resolveSibling("ground-change.bin")));
        var removed = WizardGroundProposal.parseFrom(Files.readAllBytes(evidence.resolveSibling("ground-removal.bin")));
        var area = groundRegion(link);
        var shield = piece(area, changed.getTarget());
        require(shield.getPieceId().equals(changed.getTarget()) && shield.getX() == 6 && shield.getY() == 0
                && shield.getTemplate().equals(SHIELD), "same moved and transformed piece after restart");
        require(area.getObjectsList().stream().noneMatch(drop -> drop.getId().equals(removed.getTarget())),
                "administratively removed piece stays absent after restart");
        require(changed.equals(ground(link, order(area, Action.RECEIPT, changed.getId()), "WIZARD_APPLIED")
                .getWizardGroundView().getProposal()), "original change receipt after restart");
        require(removed.equals(ground(link, order(area, Action.RECEIPT, removed.getId()), "WIZARD_APPLIED")
                .getWizardGroundView().getProposal()), "original removal receipt after restart");
        System.out.println("WIZARD_GROUND_P249_RESTART_OK receipts=original ground=restored");
    }

    /**
     * Request the initial authorized camera window.
     * @param link current wizard visit
     * @return bounded typed region
     * @throws Exception if the actual request is refused
     */
    private static WizardGroundView groundRegion(AccountLink link) throws Exception {
        return ground(link, WizardGround.newBuilder().setAction(Action.REGION).setX(0).setY(0), "WIZARD_GROUND_REGION")
                .getWizardGroundView();
    }

    /**
     * Look up the exact stated object in one typed projection.
     * @param area current camera window
     * @param id server-authored piece identity
     * @return matching ground entry
     */
    private static WizardGroundObject piece(WizardGroundView area, String id) {
        return area.getObjectsList().stream().filter(drop -> drop.getId().equals(id)).findFirst().orElseThrow();
    }

    /**
     * Bind preparation to the observed area and revision.
     * @param area original accepted camera window
     * @param action typed preparation action
     * @return generated preparation builder
     */
    private static WizardGround.Builder edit(WizardGroundView area, Action action) {
        return WizardGround.newBuilder().setAction(action).setArea(area.getArea()).setRevision(area.getRevision());
    }

    /**
     * Address the proposal in its original area.
     * @param area original area
     * @param action confirmation or receipt query
     * @param proposal exact proposal UUID from the server
     * @return generated order builder
     */
    private static WizardGround.Builder order(WizardGroundView area, Action action, String proposal) {
        return WizardGround.newBuilder().setAction(action).setArea(area.getArea()).setProposal(proposal);
    }

    /**
     * Obtain an explicit pending proposal.
     * @param link current wizard visit
     * @param request authorized operation intent
     * @return server-authored proposal
     * @throws Exception if validation or the wire exchange fails
     */
    private static WizardGroundProposal preview(AccountLink link, WizardGround.Builder request) throws Exception {
        var proposal = ground(link, request, "WIZARD_CONFIRM_REQUIRED").getWizardGroundView().getProposal();
        require(!proposal.getId().isEmpty() && !proposal.getUntil().isEmpty(), "preview has a server-issued identity and expiry");
        return proposal;
    }

    /**
     * Confirm a particular proposal and verify the resulting receipt identity.
     * @param link current wizard visit
     * @param area original observed area
     * @param proposal previously issued operation preview
     * @return confirmed original receipt
     * @throws Exception if validation or the wire exchange fails
     */
    private static WizardGroundProposal commit(AccountLink link, WizardGroundView area, WizardGroundProposal proposal) throws Exception {
        var reply = ground(link, order(area, Action.CONFIRM, proposal.getId()), "WIZARD_APPLIED").getWizardGroundView();
        var receipt = reply.getProposal();
        require(reply.getArea().equals(area.getArea()) && receipt.getId().equals(proposal.getId())
                && receipt.getAction() == proposal.getAction() && receipt.getTarget().equals(proposal.getTarget())
                && receipt.getUntil().isEmpty(), "confirmation returns a receipt for the exact proposal");
        return receipt;
    }

    /**
     * Read experience through the selected character's regular career request.
     * @param link current selected character visit
     * @return confirmed earned experience
     * @throws Exception if the wire exchange fails
     */
    private static long experience(AccountLink link) throws Exception {
        var play = expect(link, op("play").setPlay(Play.newBuilder().setCareerOrder(CareerOrder.getDefaultInstance())), "").getPlay();
        require(play.hasCareerState(), "career response includes confirmed character experience");
        return play.getCareerState().getExperience();
    }

    /**
     * Read loot claims through the selected character's regular reward request.
     * @param link current selected character visit
     * @return generated private loot response
     * @throws Exception if the wire exchange fails
     */
    private static LootExchange claims(AccountLink link) throws Exception {
        var play = expect(link, op("play").setPlay(Play.newBuilder().setLoot(
                LootExchange.newBuilder().setCommand(LootExchange.Command.LIST))), "").getPlay();
        require(play.hasLoot(), "reward response includes the character's current claims");
        return play.getLoot();
    }

    /**
     * Match an actual generated Desktop wizard command on the regular account route.
     * @param link exact probe connection
     * @param command generated typed request
     * @param status expected safe result
     * @return matched response
     * @throws Exception if a wire exchange or assertion fails
     */
    private static Account ground(AccountLink link, WizardGround.Builder command, String status) throws Exception {
        return expect(link, op("wizard-ground").setWizardGround(command), status);
    }

    /**
     * Use the real admin form to independently grant or revoke the wizard role.
     * @param browser authenticated administrative browser session
     * @param enabled requested wizard flag
     * @throws Exception if the real form cannot confirm the privilege change
     */
    private static void flags(Browser browser, boolean enabled) throws Exception {
        Map<String, String> fields = enabled ? Map.of("action", "flags", "login", "guide", "active", "on", "wizard", "on")
                : Map.of("action", "flags", "login", "guide", "active", "on");
        require(browser.post(fields).contains("UPDATED"), "independent role update");
    }

    /**
     * Enter the regular selected account figure without a privileged login shortcut.
     * @param link new exact client connection
     * @param fresh whether the account and figure must first be created
     * @throws Exception if a status differs from the ordinary result
     */
    private static void enter(AccountLink link, boolean fresh) throws Exception {
        if (fresh) {
            expect(link, op("register").setLogin("guide").setPassword(PASSWORD), "REGISTERED");
        }
        var roster = expect(link, op("login").setLogin("guide").setPassword(PASSWORD), "SIGNED_IN").getRoster();
        if (fresh) {
            roster = expect(link, op("create").setRoster(Roster.newBuilder().setName("Guide").setRace("human")), "CHARACTER_CREATED").getRoster();
        }
        expect(link, op("select").setRoster(Roster.newBuilder().setSelected(roster.getHeroes(0).getId())), "CHARACTER_SELECTED");
        expect(link, op("enter"), "ENTERED");
    }

    /**
     * Look up a loose item in the privileged region instead of relying on the ordinary visibility view.
     * @param link current wizard connection
     * @param piece expected original technical identity
     * @return whether the exact object appears in this active area
     * @throws Exception if the real inspection is refused
     */
    private static boolean hasPiece(AccountLink link, String piece) throws Exception {
        return wizard(link, arguments("inspect"), "WIZARD_INSPECTION").getSpecial().getFieldsOrThrow("objects").getListValue()
                .getValuesList().stream().anyMatch(row -> row.getStructValue().getFieldsOrThrow("id").getStringValue().equals(piece));
    }

    /**
     * Build a wizard command with only the inputs for the selected operation.
     * @param command exact operation selector
     * @param pairs alternating field names and string values
     * @return data-only request builder
     */
    private static Struct.Builder arguments(String command, String... pairs) {
        var request = Struct.newBuilder().putFields("action", Value.newBuilder().setStringValue(command).build());
        for (int i = 0; i < pairs.length; i += 2) {
            request.putFields(pairs[i], Value.newBuilder().setStringValue(pairs[i + 1]).build());
        }
        return request;
    }

    /**
     * Encode one integer cell coordinate for the generated data-only probe.
     * @param number confirmed test axis
     * @return protobuf field value
     */
    private static Value number(int number) {
        return Value.newBuilder().setNumberValue(number).build();
    }

    /**
     * Match an actual wizard response on the regular account route.
     * @param link exact probe connection
     * @param command generated data-only input
     * @param status expected safe result
     * @return response matched to this request
     * @throws Exception if a wire exchange or assertion fails
     */
    private static Account wizard(AccountLink link, Struct.Builder command, String status) throws Exception {
        return expect(link, op("wizard").setSpecial(command), status);
    }

    /**
     * Construct one generated account envelope.
     * @param operation current account command selector
     * @return exact request builder
     */
    private static Account.Builder op(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * Assert the real correlated result on an account connection.
     * @param link current negotiated socket
     * @param command generated input
     * @param status expected bounded response
     * @return original response
     * @throws IOException if execution loses the connection
     * @throws InterruptedException if waiting is interrupted
     */
    private static Account expect(AccountLink link, Account.Builder command, String status) throws IOException, InterruptedException {
        Account result = link.request(command);
        require(status.equals(result.getMessage()), "expected " + status + ", received " + result.getMessage());
        return result;
    }

    /**
     * Fail the probe without printing credentials or received private data.
     * @param condition exact expectation
     * @param label readable check description
     */
    private static void require(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }

    /** Scoped existing account admin workflow over local HTTP. */
    private static final class Browser {
        /** Expected local origin and exact account URL. */
        private final String origin;
        /** Existing browser account endpoint. */
        private final URI uri;
        /** Own session cookies for the exact administrative account. */
        private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .proxy(HttpClient.Builder.NO_PROXY).cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(4)).build();

        /**
         * Start a local browser session confined to this packaged test server.
         * @param port private bound loopback port
         */
        private Browser(int port) {
            origin = "http://127.0.0.1:" + port;
            uri = URI.create(origin + "/account");
        }

        /**
         * Submit a real scoped administrative form using a fresh CSRF token.
         * @param fields ordinary account administration form fields
         * @return HTML result carrying the safe status
         * @throws Exception if the local form cannot be reached
         */
        private String post(Map<String, String> fields) throws Exception {
            var get = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).GET().build();
            var match = FORM_KEY.matcher(http.send(get, HttpResponse.BodyHandlers.ofString()).body());
            require(match.find(), "browser form token");
            String body = fields.entrySet().stream().map(entry -> entry.getKey() + "="
                            + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                    .collect(Collectors.joining("&", "csrf=" + match.group(1) + "&", ""));
            var post = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).header("Origin", origin)
                    .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            return http.send(post, HttpResponse.BodyHandlers.ofString()).body();
        }
    }
}
