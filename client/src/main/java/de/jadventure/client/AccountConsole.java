package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CarryingOrder;
import de.jadventure.facade.game.client.protocol.CarryingState;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.SocialWire;
import com.google.protobuf.Struct;
import com.google.protobuf.TextFormat;

import java.io.Console;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Run the interactive account client against a local V2 account endpoint.
 *
 * <p>Start from {@link #main(String[])} in a terminal with an interactive console. This client
 * prompts for credentials, shows generated account replies, and holds only the connection
 * and pending interaction state. The server confirms actions such as a staged deletion
 * or a chat send. Use {@link AccountLink} directly for a non-interactive caller.</p>
 */
public final class AccountConsole {
    /** This tool has no instance state. */
    private AccountConsole() { }

    /**
     * Open the local account connection and read commands from an interactive terminal.
     * @param args loopback server port and optional explicit personal window mode
     * @throws IOException if the local connection cannot communicate
     * @throws InterruptedException if waiting for a server reply was interrupted
     */
    public static void main(String[] args) throws IOException, InterruptedException {
        Console terminal = System.console();
        boolean personal = args.length == 2 && "--personal".equals(args[1]);
        if (terminal == null || args.length != 1 && !personal) {
            throw new IllegalArgumentException("Start from an interactive terminal with the local account port");
        }
        int port = Integer.parseInt(args[0]);
        Session session = new Session(connect(port, personal));
        try {
            interact(terminal, session, port, personal);
        } finally {
            session.link.close();
        }
    }

    /**
     * Dispatch the small human-operated account and world menu.
     * @param terminal interactive console
     * @param session current connection and transient resume token
     * @param port local account port
     * @param personal whether to preserve the personal view capability on reconnect
     * @throws IOException if a local connection cannot be reopened
     * @throws InterruptedException if waiting was interrupted
     */
    private static void interact(Console terminal, Session session, int port, boolean personal)
            throws IOException, InterruptedException {
        for (;;) {
            String action = terminal.readLine("register login change roster create select delete-preview delete-confirm take enter frame move pickup equip inventory "
                    + "equipBag unequipBag pack unpack gearSave gearApply store retrieve split merge drop destroy receipt "
                    + "career travel travel-preview travel-confirm travel-receipt social wizard play leave logout quit%s > ", personal ? " window" : "");
            if (action == null || "quit".equals(action)) {
                return;
            }
            if (personal && "window".equals(action)) {
                if (session.link.visit() > 0) {
                    PreviewClient.openPersonal(session.link);
                } else {
                    terminal.printf("Zuerst eine Figur betreten.%n");
                }
                continue;
            }
            Account.Builder command;
            try {
                command = switch (action) {
                    case "social" -> socialCommand(terminal, session);
                    case "wizard" -> wizardCommand(terminal);
                    default -> make(terminal, action);
                };
            } catch (IllegalArgumentException invalid) {
                terminal.printf("Ungültige Eingabe.%n");
                continue;
            }
            if (command == null) {
                continue;
            }
            try {
                if ("take".equals(action)) {
                    command.setReplacement(session.offer);
                }
                if ("travel-confirm".equals(action) && command.getPlay().getActionId().equals(session.passageOrder)
                        && !session.passageQuote.isEmpty()) {
                    command.setPlay(command.getPlay().toBuilder().setPassageQuote(session.passageQuote));
                }
                Account reply = session.link.request(command);
                if (session.chatDraft != null && (!session.chatDraft.current(session.link)
                        || command == session.chatDraft.command() && reply.hasSpecial())) {
                    session.chatDraft = null;
                }
                show(terminal, session, reply);
                if ("play".equals(action) && reply.hasPlay()) {
                    terminal.printf("%s%n", TextFormat.shortDebugString(reply.getPlay()));
                }
            } catch (IOException lost) {
                session.offer = "";
                session.chatDraft = null;
                session.passageOrder = "";
                session.passageQuote = "";
                terminal.printf("Verbindung unterbrochen.%n");
                session.link.close();
                session.link = connect(port, personal);
                if (!session.ticket.isEmpty()) {
                    Account result = session.link.request(Account.newBuilder().setOperation("resume").setToken(session.ticket));
                    show(terminal, session, result);
                }
            }
        }
    }

    /**
     * Open the explicitly selected compatible negotiation without falling back after a connection loss.
     * @param port local account port
     * @param personal whether the personal view is required
     * @return freshly negotiated connection
     * @throws IOException if connection or negotiation fails
     * @throws InterruptedException if waiting was interrupted
     */
    private static AccountLink connect(int port, boolean personal) throws IOException, InterruptedException {
        return personal ? AccountLink.personal(port) : new AccountLink(port);
    }

    /**
     * Read a social action and retain a failed chat draft for explicit retry.
     * @param terminal interactive console
     * @param session current connection and transient draft
     * @return command builder or null when the operator cancels
     */
    private static Account.Builder socialCommand(Console terminal, Session session) {
        String action = terminal.readLine("read invite request accept decline leave delegate remove dissolve restrict open "
                + "share unshare follow stop chat ignore unignore suppress allow retry > ");
        if (action == null) {
            return null;
        }
        if ("retry".equals(action)) {
            if (session.chatDraft == null || !session.chatDraft.current(session.link)) {
                session.chatDraft = null;
                return null;
            }
            return session.chatDraft.command();
        }
        var intent = SocialWire.text(Struct.newBuilder(), "action", action);
        switch (action) {
            case "invite", "request", "delegate", "remove", "follow", "ignore", "unignore" -> {
                String target = terminal.readLine("Vollständiger Figurenname > ");
                if (target == null) {
                    return null;
                }
                SocialWire.text(intent, "name", target);
            }
            case "accept", "decline" -> {
                String offer = terminal.readLine("Angebots-UUID > ");
                if (offer == null) {
                    return null;
                }
                SocialWire.text(intent, "offer", offer);
            }
            case "chat" -> {
                String channel = terminal.readLine("GROUP SAY WHISPER > ");
                if (channel == null) {
                    return null;
                }
                SocialWire.text(intent, "channel", channel);
                if ("WHISPER".equals(channel)) {
                    String target = terminal.readLine("Vollständiger Figurenname > ");
                    if (target == null) {
                        return null;
                    }
                    SocialWire.text(intent, "name", target);
                }
                String body = terminal.readLine("Nachricht > ");
                if (body == null) {
                    return null;
                }
                SocialWire.text(intent, "body", body);
                var command = Account.newBuilder().setOperation(SocialWire.OPERATION).setSpecial(intent);
                session.chatDraft = new ChatDraft(session.link, session.link.visit(), session.link.release(), command);
                return command;
            }
            default -> { }
        }
        return Account.newBuilder().setOperation(SocialWire.OPERATION).setSpecial(intent);
    }

    /**
     * Read a wizard request with an explicit target and independently entered confirmation identity.
     * @param terminal current account console
     * @return data-only wizard command or null when the operator closes the prompt
     * @throws IllegalArgumentException if the command has the wrong number of operands
     */
    private static Account.Builder wizardCommand(Console terminal) {
        terminal.printf("inspect | region X Y | corrections [PAGE] | prepare TYPE ... | confirm UUID | receipt UUID | cancel%n");
        terminal.printf("TYPE: TELEPORT X Y, RELOCATE_NPC UUID X Y, CREATE_ITEM ITEM X Y, MOVE_ITEM UUID X Y,%n");
        terminal.printf("      CHANGE_ITEM UUID ITEM, REMOVE_ITEM UUID, REFILL SITE%n");
        String input = terminal.readLine("Magier > ");
        if (input == null || input.isBlank()) {
            return null;
        }
        String[] parts = input.strip().split("\\s+");
        var fields = SocialWire.text(Struct.newBuilder(), "action", parts[0]);
        List<String> arguments = switch (parts[0]) {
            case "inspect", "cancel" -> List.of();
            case "corrections" -> parts.length == 1 ? List.of() : List.of("page");
            case "region" -> List.of("x", "y");
            case "confirm", "receipt" -> List.of("proposal");
            case "prepare" -> switch (parts.length > 1 ? parts[1] : "") {
                case "TELEPORT" -> List.of("kind", "x", "y");
                case "RELOCATE_NPC", "MOVE_ITEM" -> List.of("kind", "target", "x", "y");
                case "CREATE_ITEM" -> List.of("kind", "template", "x", "y");
                case "CHANGE_ITEM" -> List.of("kind", "target", "template");
                case "REMOVE_ITEM", "REFILL" -> List.of("kind", "target");
                default -> throw new IllegalArgumentException("Unknown intervention");
            };
            default -> throw new IllegalArgumentException("Unknown wizard command");
        };
        if (parts.length != arguments.size() + 1) {
            throw new IllegalArgumentException("Incorrect wizard argument count");
        }
        for (int index = 0; index < arguments.size(); index++) {
            String key = arguments.get(index);
            String value = parts[index + 1];
            switch (key) {
                case "x", "y", "page" -> fields.putFields(key, com.google.protobuf.Value.newBuilder()
                        .setNumberValue(Integer.parseInt(value)).build());
                default -> SocialWire.text(fields, key, value);
            }
        }
        return Account.newBuilder().setOperation("wizard").setSpecial(fields);
    }

    /**
     * Build a command, reading credentials from the terminal without echoing them.
     * @param terminal interactive console
     * @param action user-selected command
     * @return command builder or null for unknown commands
     */
    private static Account.Builder make(Console terminal, String action) {
        var request = Account.newBuilder().setOperation(action);
        return switch (action) {
            case "register", "login" -> request.setLogin(terminal.readLine("Login > "))
                    .setPassword(password(terminal, "Passwort > "));
            case "change" -> request.setPassword(password(terminal, "Bisheriges Passwort > "))
                    .setReplacement(password(terminal, "Neues Passwort > "));
            case "create" -> request.setRoster(Roster.newBuilder().setName(terminal.readLine("Figurname > "))
                    .setRace(terminal.readLine("Rasse (human/orc) > ")));
            case "select" -> request.setRoster(Roster.newBuilder().setSelected(terminal.readLine("Figur-UUID > ")));
            case "delete-preview", "delete-confirm" -> deletion(terminal, request, "delete-confirm".equals(action));
            case "move" -> request.setOperation("play").setPlay(Play.newBuilder().setAction("move")
                    .setX(Double.parseDouble(terminal.readLine("X > "))).setY(Double.parseDouble(terminal.readLine("Y > "))));
            case "pickup", "equip" -> item(terminal, request, action);
            case "inventory" -> request.setOperation("play").setPlay(Play.newBuilder().setAction("inventory"));
            case "equipBag", "unequipBag", "pack", "unpack", "gearSave", "gearApply",
                    "store", "retrieve", "split", "merge", "drop", "destroy" -> carrying(terminal, request, action);
            case "play" -> typedPlay(terminal, request);
            case "career" -> career(terminal, request);
            case "travel", "travel-preview", "travel-confirm" -> {
                String entry = terminal.readLine("Quellzone/Übergang > ");
                UUID order = "travel-confirm".equals(action)
                        ? UUID.fromString(terminal.readLine("Reise-UUID aus der Vorschau > ")) : UUID.randomUUID();
                terminal.printf("Reise-UUID %s%n", order);
                yield request.setOperation("play").setPlay(Play.newBuilder()
                        .setAction("travel-preview".equals(action) ? action : "travel")
                        .setActionId(order.toString()).setItem(entry));
            }
            case "travel-receipt" -> request.setOperation("play").setPlay(Play.newBuilder().setAction("travel-receipt")
                    .setActionId(terminal.readLine("Reise-UUID > ")));
            case "receipt" -> request.setOperation("frame")
                    .setPlay(Play.newBuilder().setReceiptQuery(terminal.readLine("Auftrags-UUID > ")));
            case "roster", "take", "enter", "frame", "leave", "logout" -> request;
            default -> null;
        };
    }

    /**
     * Submit one generated Play command from the local console.
     * @param terminal interactive local console
     * @param request account command currently being built
     * @return request with the parsed intent, or null when the operator cancels or supplies invalid syntax
     */
    private static Account.Builder typedPlay(Console terminal, Account.Builder request) {
        String line = terminal.readLine("Play (Protobuf-Text, keine Kontodaten) > ");
        if (line == null || line.isBlank()) {
            return null;
        }
        var play = Play.newBuilder();
        try {
            TextFormat.getParser().merge(line, play);
            return request.setPlay(play);
        } catch (TextFormat.ParseException invalid) {
            terminal.printf("Ungültige Play-Eingabe.%n");
            return null;
        }
    }

    /**
     * Read a private class or exercise intention using the generated order type.
     * @param terminal interactive local console
     * @param request authorized account request builder
     * @return class request or null when the user cancels or enters an unknown operation
     */
    private static Account.Builder career(Console terminal, Account.Builder request) {
        String selection = terminal.readLine("status choose allocate specialize start_exercise practice > ");
        if (selection == null) {
            return null;
        }
        try {
            var operation = CareerOrder.Operation.valueOf(selection.toUpperCase(Locale.ROOT));
            if (operation == CareerOrder.Operation.UNRECOGNIZED) {
                return null;
            }
            var order = CareerOrder.newBuilder().setOperation(operation);
            if (operation != CareerOrder.Operation.STATUS) {
                String choice = terminal.readLine("Klasse, Attribut, Richtung oder Übungsschritt > ");
                if (choice == null) {
                    return null;
                }
                order.setChoice(choice);
            }
            if (operation == CareerOrder.Operation.ALLOCATE || operation == CareerOrder.Operation.SPECIALIZE) {
                order.setExpectedVersion(Long.parseLong(terminal.readLine("Angezeigte Version > ")));
            } else if (operation == CareerOrder.Operation.PRACTICE) {
                String exercise = terminal.readLine("Übungs-UUID > ");
                if (exercise == null) {
                    return null;
                }
                String objective = terminal.readLine("Angezeigter Übungsschritt (UUID) > ");
                if (objective == null) {
                    return null;
                }
                order.setExercise(exercise).setPracticeObjective(objective);
            }
            return request.setOperation("play").setPlay(Play.newBuilder().setCareerOrder(order));
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    /**
     * Read a world action with a visible durable order ID.
     * @param terminal interactive console
     * @param request generated request builder
     * @param action possession action
     * @return complete action
     */
    private static Account.Builder item(Console terminal, Account.Builder request, String action) {
        UUID id = UUID.randomUUID();
        terminal.printf("Auftrags-UUID %s%n", id);
        return request.setOperation("play").setPlay(Play.newBuilder().setAction(action)
                .setActionId(id.toString()).setItem(terminal.readLine("Stückkennung > ")));
    }

    /**
     * Require an explicit figure ID and, on confirmation, its separately shown order ID.
     * @param terminal interactive local console
     * @param request request with the deletion operation already selected
     * @param confirm whether to ask for the order ID
     * @return complete request or null when the operator cancels
     */
    private static Account.Builder deletion(Console terminal, Account.Builder request, boolean confirm) {
        String hero = terminal.readLine("Figur-UUID > ");
        if (hero == null) {
            return null;
        }
        request.setRoster(Roster.newBuilder().setSelected(hero));
        if (confirm) {
            String order = terminal.readLine("Löschauftrag-UUID > ");
            if (order == null) {
                return null;
            }
            request.setReplacement(order);
        }
        return request;
    }

    /**
     * Hide password input and clear the mutable terminal buffer after constructing the generated request.
     * @param terminal interactive console
     * @param description local prompt
     * @return transient password field
     */
    private static String password(Console terminal, String description) {
        char[] chars = terminal.readPassword("%s", description);
        if (chars == null) {
            return "";
        }
        try {
            return new String(chars);
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    /**
     * Display only server outcomes and safe projections.
     * @param terminal interactive console
     * @param session connection and sole in-memory resume credential
     * @param reply matched generated response
     */
    private static void show(Console terminal, Session session, Account reply) {
        if (!reply.getToken().isEmpty()) {
            session.ticket = reply.getToken();
        } else if ("SIGNED_OUT".equals(reply.getMessage()) || "RESUME_UNAVAILABLE".equals(reply.getMessage())) {
            session.ticket = "";
        }
        if ("login".equals(reply.getOperation()) || "take".equals(reply.getOperation())) {
            session.offer = reply.getReplacement();
        }
        if ("SIGNED_OUT".equals(reply.getMessage()) || "SIGNED_IN".equals(reply.getMessage())) {
            session.chatDraft = null;
        }
        if (reply.hasSpecial() && SocialWire.OPERATION.equals(reply.getOperation())) {
            showSocial(terminal, reply.getSpecial());
        }
        if (reply.hasSpecial() && "wizard".equals(reply.getOperation())) {
            var wizard = reply.getSpecial();
            if (wizard.containsFields("report")) {
                terminal.printf("%s%n", wizard.getFieldsOrThrow("report").getStringValue());
                if (wizard.containsFields("nextPage")) {
                    terminal.printf("Nächste Seite: %.0f%n", wizard.getFieldsOrThrow("nextPage").getNumberValue());
                }
            } else {
                terminal.printf("%s%n", wizard);
            }
        }
        terminal.printf("%s%n", reply.getMessage());
        if ("DELETION_CONFIRM_REQUIRED".equals(reply.getMessage())) {
            terminal.printf("Löschauftrag-UUID für die gewählte Figur: %s%n", reply.getReplacement());
        }
        if (reply.hasRoster()) {
            reply.getRoster().getHeroesList().forEach(hero -> terminal.printf("%s · %s · %s%n",
                    hero.getId(), hero.getName(), hero.getRace()));
        }
        if (reply.hasPlay()) {
            var play = reply.getPlay();
            if (play.hasCarryingState()) {
                showCarrying(terminal, play.getCarryingState());
            }
            if (play.hasCareerState()) {
                var state = play.getCareerState();
                if (state.getProfession().isEmpty()) {
                    terminal.printf("Klassenwahl verfügbar: WARRIOR, MAGE, PRIEST, ROGUE, PALADIN%n");
                } else {
                    terminal.printf("%s · Stufe %d · %s %d/%d · %d freie Punkte · Version %d%n",
                            state.getProfession(), state.getLevel(), state.getResource(), state.getResourceAmount(),
                            state.getResourceLimit(), state.getFreePoints(), state.getVersion());
                    terminal.printf("%s · erlernt %s · aktiv %s%n", state.getAttributesMap(),
                            state.getLearnedList(), state.getDirection());
                    if (!state.getExercise().isEmpty()) {
                        terminal.printf("Übung %s · %s%n", state.getExercise(), state.getNextPractice());
                        if (state.hasPractice()) {
                            var cue = state.getPractice();
                            terminal.printf("%s · %s · frühestens bei Takt %d · %s%n",
                                    cue.getLabel(), cue.getPhase(), cue.getDueStep(), cue.getId());
                        }
                    }
                }
            }
            if (play.hasLocalPassage()) {
                var journey = play.getLocalPassage();
                if (journey.hasQuote()) {
                    session.passageOrder = play.getActionId();
                    session.passageQuote = journey.getQuote();
                } else if (session.passageOrder.equals(play.getActionId())) {
                    session.passageOrder = "";
                    session.passageQuote = "";
                }
                terminal.printf("%s · %s · %s @ %.0f %.0f · %d Kupfer%s%n", play.getActionId(), journey.getDestination(),
                        journey.getEntry(), play.getX(), play.getY(), journey.getFare(), journey.getAlternative() ? " · Ausweichziel" : "");
            } else if ("TRAVEL_QUOTED".equals(reply.getMessage())) {
                terminal.printf("%s · %s · %s Kupfer%n", play.getActionId(), play.getItem(), play.getNotice());
            } else if (play.getAction().equals("travel")) {
                terminal.printf("%s · %s @ %.0f %.0f%n", play.getActionId(), play.getNotice(), play.getX(), play.getY());
            }
            play.getActorsList().forEach(actor -> terminal.printf("%s @ %.1f %.1f · %d%n",
                    actor.getName(), actor.getX(), actor.getY(), actor.getReference()));
            play.getItemsList().forEach(item -> terminal.printf("%s · %s @ %.1f %.1f%n",
                    item.getId(), item.getType(), item.getX(), item.getY()));
            play.getInventoryList().forEach(id -> terminal.printf("Inventar %s%n", id));
            if (play.hasReceipt()) {
                terminal.printf("%s %s%n", play.getReceipt().getRequest(), play.getReceipt().getMessage());
            }
        }
    }

    /**
     * Display only the most recent group state and newly authorized messages.
     * @param terminal interactive console
     * @param social generated private social response
     */
    private static void showSocial(Console terminal, Struct social) {
        social.getFieldsOrDefault("members", com.google.protobuf.Value.getDefaultInstance()).getListValue()
                .getValuesList().forEach(value -> {
                    var row = value.getStructValue().getFieldsMap();
                    terminal.printf("%s%s · %s", row.get("name").getStringValue(),
                            row.get("leader").getBoolValue() ? " (Leitung)" : "",
                            row.get("connected").getBoolValue() ? row.get("area").getStringValue() : "getrennt");
                    if (row.containsKey("x")) {
                        terminal.printf(" @ %.0f %.0f", row.get("x").getNumberValue(), row.get("y").getNumberValue());
                    }
                    terminal.printf("%n");
                });
        social.getFieldsOrDefault("offers", com.google.protobuf.Value.getDefaultInstance()).getListValue()
                .getValuesList().forEach(value -> {
                    var row = value.getStructValue().getFieldsMap();
                    terminal.printf("%s %s · %s%n", row.get("request").getBoolValue() ? "Anfrage" : "Einladung",
                            row.get("id").getStringValue(), row.get("sender").getStringValue());
                });
        social.getFieldsOrDefault("messages", com.google.protobuf.Value.getDefaultInstance()).getListValue()
                .getValuesList().forEach(value -> {
                    var row = value.getStructValue().getFieldsMap();
                    terminal.printf("%s %s · %s%n", row.get("channel").getStringValue(),
                            row.get("sender").getStringValue(), row.get("body").getStringValue());
                });
        String following = SocialWire.text(social, "following", 24);
        if (!following.isEmpty()) {
            terminal.printf("Folgen · %s%n", following);
        }
    }

    /**
     * Read one advanced inventory operation with its confirmed base and optional acceptance of loss.
     * @param terminal local interactive console
     * @param request generated outer command
     * @param action user-selected inventory action
     * @return complete action, or null when the user declines confirmation
     */
    private static Account.Builder carrying(Console terminal, Account.Builder request, String action) {
        var parameters = CarryingOrder.newBuilder();
        var play = Play.newBuilder().setAction(action);
        if ("gearSave".equals(action) || "gearApply".equals(action)) {
            parameters.setOutfit(terminal.readLine("Name des Ausrüstungssatzes > "));
        } else {
            play.setItem(terminal.readLine("Stück-UUID > "));
        }
        switch (action) {
            case "equipBag" -> parameters.setSlot(terminal.readLine("Platz BAG_1 bis BAG_4 > "));
            case "pack", "unpack" -> parameters.setTarget(terminal.readLine("Taschen-UUID > "));
            case "merge" -> parameters.setTarget(terminal.readLine("Zielstapel-UUID > "));
            case "split" -> parameters.setAmount(Integer.parseInt(terminal.readLine("Abgetrennte Menge > ")));
            case "drop", "destroy" -> {
                if (!"ja".equalsIgnoreCase(terminal.readLine("Verlust ausdrücklich bestätigen (ja) > "))) {
                    return null;
                }
                parameters.setAcceptLoss(true);
            }
            default -> { }
        }
        String base = terminal.readLine("Bestätigte Inventarversion > ");
        long revision = Long.parseLong(base);
        var order = UUID.randomUUID();
        terminal.printf("Auftrags-UUID %s%n", order);
        return request.setOperation("play").setPlay(play.setActionId(order.toString()).setInventoryRevision(revision)
                .setCarryingOrder(parameters));
    }

    /**
     * Show the current private inventory and access granted by the account server.
     * @param terminal owner-facing console
     * @param state present authorized possession projection
     */
    private static void showCarrying(Console terminal, CarryingState state) {
        terminal.printf("Inventarstand %s · %s g / %s g · %s · Lager %s%n", state.getRevision(), state.getGrams(),
                state.getCapacityGrams(), state.getLoad(), state.getStorageOpen() ? "offen" : "geschlossen");
        state.getPiecesList().forEach(piece -> terminal.printf("%s · %s × %s · %s %s%s%n",
                piece.getId(), piece.getUnits(), piece.getName(), piece.getWhere(),
                String.join(" ", piece.getSlotsList()), piece.getParent()));
        state.getOutfitsList().forEach(set -> terminal.printf("Satz %s%s%n", set.getName(),
                set.getActive() ? " · angelegt" : ""));
    }

    /** Active console connection and its nonpersisted recovery ticket. */
    private static final class Session {
        /** Current local connection. */
        private AccountLink link;
        /** In-memory authorization for one recovery. */
        private String ticket = "";
        /** In-memory identifier for the exact offer shown to the user. */
        private String offer = "";
        /** Original local route order whose most recent price and arrival were shown. */
        private String passageOrder = "";
        /** Exact preview identity required when confirming the shown local route. */
        private String passageQuote = "";
        /** Chat draft limited to the exact original visit and connection release. */
        private ChatDraft chatDraft;

        /**
         * Start with the newly negotiated connection.
         * @param link first local connection
         */
        private Session(AccountLink link) {
            this.link = link;
        }
    }

    /**
     * One failed chat intention which may only be retried on its original confirmed release.
     * @param link connection that held the original visit
     * @param visit exact authorized visit number
     * @param release exact wire release within the visit
     * @param command unsent or explicitly rejected command
     */
    record ChatDraft(AccountLink link, long visit, long release, Account.Builder command) {
        /**
         * Check whether retrying can still use the original character authority.
         * @param current active client connection
         * @return whether the original positive scope is still current
         */
        boolean current(AccountLink current) {
            return current == link && visit > 0 && current.visit() == visit && current.release() == release;
        }
    }
}
