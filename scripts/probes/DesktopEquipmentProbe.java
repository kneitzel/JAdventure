package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import de.jadventure.client.view.FigureModel;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.VisualEquipment;
import de.jadventure.facade.game.client.protocol.VisibleActor;

import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Compare client-visible equipment changes from the owner's and observer's visits.
 *
 * <p>Pick up a released ground piece through the account contract and equip its exact
 * identity. Both clients are then checked for what their authorized appearances
 * actually render. This procedure uses the package and headless scene models.</p>
 */
final class DesktopEquipmentProbe {
    /** Disposable fixture-only password. */
    private static final String PASSWORD = "Local-models-P233";
    /** Distinct displayed character whose equipment changes. */
    private static final String WEARER = "Model Crafter";

    /** Static packaged check. */
    private DesktopEquipmentProbe() { }

    /**
     * Exercise pickup, wearable and hand swaps and both actual personal scene projections.
     * @param args isolated server port, fixture directory and mode
     * @throws Exception if a connection, asset or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        try (var source = AccountLink.personal(port); var observer = AccountLink.personal(port)) {
            String wearer = admit(source, "modelwearer63", WEARER, "orc", "female");
            admit(observer, "modelobserver63", "Model Observer", "human", "male");
            var career = source.request(op("play").setPlay(Play.newBuilder().setCareerOrder(CareerOrder.newBuilder()
                    .setOperation(CareerOrder.Operation.CHOOSE).setChoice("mage")))).getPlay().getCareerState();
            require("MAGE".equals(career.getProfession()), "server confirmed the permanent class");

            var unmodeled = frame(source).getItemsList().stream().filter(item -> item.getX() == 1.5 && item.getY() == .5
                    && "MATERIAL".equals(item.getType())).findFirst().orElseThrow();
            require(unmodeled.getModelForm().isEmpty() && FigureModel.piece(assets, unmodeled).getChild("bundle") != null,
                    "the unknown authored model has a basic selectable shape");
            String fallback = receiveThing(source, unmodeled.getId());
            String dagger = take(source, "DAGGER", 1.5, .5);
            String staff = take(source, "STAFF", 2.5, 1.5);
            String robe = take(source, "ROBE", 1.5, 2.5);
            String replacement = take(source, "ROBE", .5, 1.5);
            String cloak = take(source, "CLOAK", .5, 1.5);
            String boots = take(source, "BOOTS", 1.5, 2.5);

            var ownerView = new AccountDesktopView(source, new Node("wearer"), assets, new CameraRig());
            var peerView = new AccountDesktopView(observer, new Node("observer"), assets, new CameraRig());
            ownerView.enableInventory();
            try {
                await("private confirmed inventory and both observing scenes", () -> visibleWearer(ownerView) != null
                        && visibleWearer(peerView) != null && ownerView.inventory().snapshot().carrying() != null, ownerView, peerView);
                require(ownerView.confirmed().carried().contains(fallback)
                                && ownerView.confirmed().items().values().stream().noneMatch(item -> item.getId().equals(unmodeled.getId())),
                        "the rendered fallback can be picked up and its former handle disappears");
                var before = ownerView.inventory().snapshot().carrying();
                equip(ownerView, peerView, dagger, "DAGGER", "MAIN");
                equip(ownerView, peerView, staff, "STAFF", "MAIN", "OFF");
                require(visibleWearer(ownerView).getVisualEquipmentList().stream()
                                .filter(piece -> piece.getId().equals(staff)).count() == 1,
                        "two hands refer to one exact staff");
                equip(ownerView, peerView, dagger, "DAGGER", "MAIN");
                require(ownerView.confirmed().carried().contains(staff), "the same staff returned to the private inventory");

                equip(ownerView, peerView, boots, "BOOTS", "FEET");
                equip(ownerView, peerView, cloak, "CLOAK", "BACK");
                equip(ownerView, peerView, robe, "ROBE", "CHEST");
                equip(ownerView, peerView, replacement, "ROBE", "CHEST");
                equip(ownerView, peerView, robe, "ROBE", "CHEST");
                require(ownerView.confirmed().carried().contains(replacement), "the same spare robe returned to carried inventory");
                require(ownerView.inventory().snapshot().carrying().getGrams().equals(before.getGrams()),
                        "appearance swaps retain the confirmed total carried mass");
                for (var view : new AccountDesktopView[]{ownerView, peerView}) {
                    var actor = visibleWearer(view);
                    require("orc".equals(actor.getRace()) && "female".equals(actor.getBody())
                                    && "MAGE".equalsIgnoreCase(actor.getVocation()),
                            "both releases retain body and permanent class after changes");
                    var model = FigureModel.observed(assets, actor);
                    require(model.getChild("braid") != null && model.getChild("dagger-blade") != null
                                    && model.getChild("robe") != null && model.getChild("travel-cloak") != null
                                    && model.getChild("boot-cuff") != null,
                            "the packaged scene draws the confirmed forms");
                    require(hasPiece(model, dagger) == (view == ownerView) && hasPiece(model, robe) == (view == ownerView),
                            "only the owner's rendered nodes carry exact UUIDs");
                }
                ownerView.stopPolling();
                await("the desktop returns its account worker", ownerView::canReturnLink, ownerView, peerView);
                var roster = expect(source, op("roster"), "ROSTER").getRoster();
                var hero = roster.getHeroesList().stream().filter(row -> row.getId().equals(wearer)).findFirst().orElseThrow();
                require("MAGE".equalsIgnoreCase(hero.getVocation()) && "female".equals(hero.getForm()),
                        "confirmed class and body reach the personal roster preview");
            } finally {
                ownerView.close();
                peerView.close();
            }
        }
        System.out.println("DESKTOP_MODELS_P233_OK profiles=2 hands=exact clothing=exact body=retained fallback=selectable");
    }

    /**
     * Equip one actual item via the desktop's exact inventory and wait for both observers.
     * @param owner active owner controller
     * @param peer independently authorized observer
     * @param id original exact piece UUID
     * @param form approved procedural model key
     * @param slots all occupied positions
     * @throws InterruptedException if waiting is interrupted
     */
    private static void equip(AccountDesktopView owner, AccountDesktopView peer, String id, String form, String... slots)
            throws InterruptedException {
        owner.equip(id);
        await("both accounts receive " + form + " after equip", () -> {
            var state = owner.inventory().snapshot().carrying();
            if (state == null || state.getPiecesList().stream().noneMatch(piece -> piece.getId().equals(id)
                    && piece.getWhere().equals("equipped"))) {
                return false;
            }
            return visibleWearer(owner).getVisualEquipmentList().stream().anyMatch(piece -> piece.getId().equals(id)
                    && visibleAt(piece, form, slots))
                    && visibleWearer(peer).getVisualEquipmentList().stream().anyMatch(piece -> visibleAt(piece, form, slots));
        }, owner, peer);
        require(visibleWearer(peer).getSlotsList().isEmpty()
                        && visibleWearer(peer).getVisualEquipmentList().stream().allMatch(piece -> piece.getId().isEmpty()),
                "public appearance has no private gear UUIDs or slot references");
    }

    /**
     * Match an authorized form and its current confirmed slot assignment.
     * @param piece one visual row
     * @param form expected approved form
     * @param slots exact slots selected by the original booking
     * @return whether the row has precisely these slots
     */
    private static boolean visibleAt(VisualEquipment piece, String form, String[] slots) {
        return piece.getModelForm().equals(form) && piece.getSlotsCount() == slots.length
                && piece.getSlotsList().containsAll(java.util.List.of(slots));
    }

    /**
     * Check whether one procedural hierarchy retains an authorized owner identity.
     * @param model original visible object or its child
     * @param id original item UUID
     * @return whether the actor's current tree labels that owner identity
     */
    private static boolean hasPiece(Spatial model, String id) {
        return id.equals(model.getUserData("piece-id")) || model instanceof Node node
                && node.getChildren().stream().anyMatch(child -> hasPiece(child, id));
    }

    /**
     * Read the personally identified appearance from the current desktop scene.
     * @param view current desktop controller
     * @return confirmed wearer or null while not released
     */
    private static VisibleActor visibleWearer(AccountDesktopView view) {
        var scene = view.confirmed();
        return scene == null ? null : scene.actors().values().stream()
                .filter(row -> row.getReference() > 0 && WEARER.equals(row.getName())).findFirst().orElse(null);
    }

    /**
     * Claim one exact identified floor alias in the ordinary possession route.
     * @param link personally admitted socket
     * @param form authorized model key
     * @param x confirmed object cell centre
     * @param y confirmed object cell centre
     * @return exact private UUID
     * @throws Exception if the frame or booking fails
     */
    private static String take(AccountLink link, String form, double x, double y) throws Exception {
        var piece = frame(link).getItemsList().stream().filter(row -> row.getModelForm().equals(form)
                && row.getX() == x && row.getY() == y).findFirst().orElseThrow();
        return receiveThing(link, piece.getId());
    }

    /**
     * Convert the current view alias into an owned UUID using the confirmed pickup receipt.
     * @param link personally admitted socket
     * @param alias opaque current floor handle
     * @return server-confirmed piece identity
     * @throws Exception if the pickup fails
     */
    private static String receiveThing(AccountLink link, String alias) throws Exception {
        var receipt = link.request(op("play").setPlay(Play.newBuilder().setAction("pickup")
                .setActionId(UUID.randomUUID().toString()).setItem(alias))).getPlay().getReceipt();
        require("APPLIED".equals(receipt.getMessage()) && alias.startsWith("view-"), "pickup uses an opaque floor handle");
        require(UUID.fromString(receipt.getItem()).toString().equals(receipt.getItem()), "pickup owns the original exact piece");
        return receipt.getItem();
    }

    /**
     * Read one current authorized complete view.
     * @param link personally admitted socket
     * @return current confirmed personal frame
     * @throws Exception if the frame fails
     */
    private static Play frame(AccountLink link) throws Exception {
        return link.request(op("frame").setPlay(Play.newBuilder().setBase(0))).getPlay();
    }

    /**
     * Admit a disposable character through the ordinary account roster.
     * @param link isolated socket
     * @param login test account
     * @param name displayed wearer or observer
     * @param race confirmed race
     * @param form confirmed body model
     * @return original character UUID
     * @throws Exception if an account operation fails
     */
    private static String admit(AccountLink link, String login, String name, String race, String form) throws Exception {
        expect(link, op("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        expect(link, op("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        var created = expect(link, op("create").setRoster(Roster.newBuilder().setName(name).setRace(race).setForm(form)),
                "CHARACTER_CREATED");
        String identity = created.getRoster().getHeroes(0).getId();
        expect(link, op("select").setRoster(Roster.newBuilder().setSelected(identity)), "CHARACTER_SELECTED");
        expect(link, op("enter"), "ENTERED");
        return identity;
    }

    /**
     * Pump the real desktop workers until the described projection is confirmed.
     * @param label named condition for failure output
     * @param ready condition depending on a confirmed reply
     * @param views active desktop controllers
     * @throws InterruptedException if waiting is interrupted
     */
    private static void await(String label, BooleanSupplier ready, AccountDesktopView... views) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (!ready.getAsBoolean() && System.nanoTime() < end) {
            for (var view : views) {
                view.update(System.nanoTime());
                require(!view.failed(), "lost visit while waiting for " + label);
            }
            Thread.sleep(12);
        }
        require(ready.getAsBoolean(), label);
    }

    /**
     * Verify the matching generated account reply.
     * @param link active account
     * @param request issued operation
     * @param status expected outcome
     * @return matching reply
     * @throws Exception if the connection or assertion fails
     */
    private static Account expect(AccountLink link, Account.Builder request, String status) throws Exception {
        var reply = link.request(request);
        require(status.equals(reply.getMessage()), request.getOperation() + " returned " + reply.getMessage());
        return reply;
    }

    /**
     * Prepare one generated account command.
     * @param name ordinary account route
     * @return request builder
     */
    private static Account.Builder op(String name) {
        return Account.newBuilder().setOperation(name);
    }

    /**
     * Require an actual packaged result.
     * @param expected observed condition
     * @param cause readable failure
     */
    private static void require(boolean expected, String cause) {
        if (!expected) {
            throw new AssertionError(cause);
        }
    }
}
