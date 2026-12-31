package de.jadventure.application.world;

import de.jadventure.application.world.PersonalViews.ObservedNpc;
import de.jadventure.application.world.RewardService.Delivery;
import de.jadventure.application.world.PersonalViews.Session;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.craft.CraftRecipe;
import de.jadventure.business.world.item.EquipmentValuation;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.exploration.Exploration;
import de.jadventure.business.world.quest.QuestBook;
import de.jadventure.business.world.quest.VisitorCondition;
import de.jadventure.business.world.quest.QuestCatalog;
import de.jadventure.business.world.quest.QuestDefinition;
import de.jadventure.business.world.quest.QuestRun;
import de.jadventure.business.world.quest.QuestRun.Action;
import de.jadventure.business.world.quest.QuestRun.Receipt;
import de.jadventure.facade.game.client.protocol.FactionStanding;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.QuestChoice;
import de.jadventure.facade.game.client.protocol.QuestDecision;
import de.jadventure.facade.game.client.protocol.QuestExchange;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.QuestGuide;
import de.jadventure.facade.game.client.protocol.QuestLine;
import de.jadventure.facade.game.client.protocol.QuestOffer;
import de.jadventure.facade.game.client.protocol.ViewWire;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Confirm personal assignments, conversations and progress from witnessed world events.
 *
 * <p>Execute a request in the issuer's current {@link PersonalViews} session. Dialogue depends on a currently available
 * contact, and touchpoints opened for the visit are withdrawn when the visit ends. Journal and other personal views are
 * scoped to the current character.</p>
 *
 * <p>Confirmed choices are recorded under the original decision ID. Combat progress uses eligible witnesses supplied by
 * the existing encounter and reward pipeline. {@link RewardService} owns durable victory booking.</p>
 */
@Singleton
public final class QuestService {
    /** Exclusive lifetime of a preview, limited further by the accepted run's own deadline. */
    private static final Duration OFFER_LIFE = Duration.ofSeconds(30);
    /** Terminal chapters returned alongside every active journal entry. */
    private static final int HISTORY_LIMIT = 20;
    /** Bound each faction page independently of the visible active objectives. */
    private static final int FACTION_PAGE_SIZE = 32;
    /** Real observation and visit authority used for dialogue, selection and guide projections. */
    private final PersonalViews views;
    /** Verified shared encounter and cumulative experience booking. */
    private final RewardService rewards;
    /** Confirmed current combat tail for consent checks. */
    private final CombatService combat;
    /** Durable catalogue, private books and terrain memory. */
    private final Persistence persistence;
    /** At most one conversation per canonical owner, all guarded by the reward booking monitor. */
    private final Map<String, Contact> conversations = new ConcurrentHashMap<>();
    /** At most one unconfirmed draft per canonical owner, all guarded by the reward booking monitor. */
    private final Map<String, Offer> offers = new ConcurrentHashMap<>();

    /**
     * Connect dialogue and quest booking to the same authoritative world and reward state.
     * @param views personal observation authority
     * @param rewards shared reward booking service
     * @param combat effective combat state
     * @param persistence standard snapshot loading and commits
     */
    public QuestService(PersonalViews views, RewardService rewards, CombatService combat, Persistence persistence) {
        this.views = views;
        this.rewards = rewards;
        this.combat = combat;
        this.persistence = persistence;
    }

    /**
     * Process one command in the observed character's scope, releasing only personal data.
     * @param session exact negotiated personal view
     * @param request generated quest command
     * @return owner-only play result, with guides only when viewing the journal
     * @throws IllegalStateException if the authorization has ended
     * @throws IllegalArgumentException if the command or its current eligibility is invalid
     * @throws IOException if a required snapshot or confirmed decision cannot be read or written
     */
    public Play execute(Session session, QuestExchange request) throws IOException {
        return execute(session, request, Instant::now);
    }

    /**
     * Discard only contact and preview state belonging to a released visit or connection.
     * @param visit exact formerly authorized visit
     */
    public void withdraw(Visit visit) {
        String key = visit.playerId();
        conversations.computeIfPresent(key, (owner, contact) -> contact.visit() == visit ? null : contact);
        offers.computeIfPresent(key, (owner, offer) -> offer.visit() == visit ? null : offer);
    }

    /**
     * Sample the authoritative clock only once the admission and booking can actually be checked.
     * @param session exact negotiated personal view
     * @param request generated quest command
     * @param clock server wall clock
     * @return owner-only play result
     * @throws IllegalStateException if the authorization has ended
     * @throws IllegalArgumentException if the command or its current eligibility is invalid
     * @throws IOException if a required snapshot or confirmed decision cannot be read or written
     */
    Play execute(Session session, QuestExchange request, Supplier<Instant> clock) throws IOException {
        validate(request);
        return views.duringNpcObservation(session, (visit, area, observed) -> rewards.duringQuestBooking(() -> {
            var context = new Context(session, visit, area, observed, clock.get());
            return process(context, request);
        }));
    }

    /**
     * Dispatch exact-shaped requests so response fields and unrelated command fields cannot grant authority.
     * @param request generated quest command
     * @throws IllegalArgumentException if the command or its inputs are unknown
     */
    private static void validate(QuestExchange request) {
        Set<Integer> allowed = switch (request.getCommand()) {
            case JOURNAL -> request.hasFactionPage() ? Set.of(1, 14) : Set.of(1);
            case CLOSE -> Set.of(1);
            case TALK -> Set.of(1, 3);
            case PREVIEW -> switch (request.getChoice()) {
                case ACCEPT -> Set.of(1, 2, 3, 4);
                case ABANDON -> Set.of(1, 2, 5);
                case COMPLETE, DELIVER -> Set.of(1, 2, 3, 5);
                default -> Set.of();
            };
            case CONFIRM -> Set.of(1, 6, 7);
            case RECEIPT -> Set.of(1, 7);
            case PIN, UNPIN -> Set.of(1, 5);
            default -> Set.of();
        };
        if (allowed.isEmpty() || request.getAllFields().size() != allowed.size()
                || request.getAllFields().keySet().stream().anyMatch(field -> !allowed.contains(field.getNumber()))) {
            throw unavailable();
        }
    }

    /**
     * Perform a request with contact, area and shared booking locked together.
     * @param context exact observing character, scope and clock
     * @param request validated complete command
     * @return private reply
     * @throws IOException when the relevant book or authored definition is unreadable
     */
    private Play process(Context context, QuestExchange request) throws IOException {
        String owner = context.visit().playerId();
        if (request.getCommand() == QuestExchange.Command.CLOSE) {
            contactsClose(context);
            return reply(QuestExchange.newBuilder());
        }
        QuestBook book = persistence.questBook(owner);
        return switch (request.getCommand()) {
            case JOURNAL -> journal(context, book, request.getFactionPage());
            case TALK -> talk(context, book, request.getSpeaker());
            case PREVIEW -> preview(context, book, request);
            case CONFIRM -> confirm(context, book, uuid(request.getOfferId()), uuid(request.getOrder()));
            case RECEIPT -> recoverDecision(context, book,
                    book.receipt(uuid(request.getOrder())).orElseThrow(QuestService::unavailable));
            case PIN, UNPIN -> {
                var next = book.pin(uuid(request.getRun()), request.getCommand() == QuestExchange.Command.PIN, context.now());
                if (next != book) {
                    persistence.commitQuest(next, null);
                }
                yield journal(context, next, 0);
            }
            default -> throw unavailable();
        };
    }

    /**
     * Open the exact current contact and expose only choices presently available from that NPC.
     * @param context recipient observation
     * @param book character state
     * @param reference issued speaker reference
     * @return bounded dialogue choices
     * @throws IOException if the current authored revisions cannot be read
     */
    private Play talk(Context context, QuestBook book, long reference) throws IOException {
        requireAvailable(context);
        Contact contact = contact(context, reference);
        var response = QuestExchange.newBuilder();
        for (QuestRun run : book.runs()) {
            var definition = run.definition();
            if (!run.active(context.now()) || !allowsContact(context, book, definition.terms())) {
                continue;
            }
            if (run.ready() && definition.acceptsTurnIn(contact.speaker().template())
                    && (definition.delivery().isEmpty() || definition.deliveryPlan() != null
                        || rewards.questDelivery(context.visit(), run, context.now()).isPresent())) {
                response.addOptions(choice(Action.COMPLETE, definition, run));
            } else if (deliveryContact(run, contact) && rewards.questDelivery(context.visit(), run, context.now()).isPresent()) {
                response.addOptions(choice(Action.DELIVER, definition, run));
            }
        }
        int offered = 0;
        for (QuestDefinition definition : definitions()) {
            if (definition.speaker().equals(contact.speaker().template()) && available(context, book, definition)) {
                response.addOptions(choice(Action.ACCEPT, definition, null));
                if (++offered == QuestBook.OPEN_LIMIT) {
                    break;
                }
            }
        }
        contactsClose(context);
        conversations.put(context.visit().playerId(), contact);
        return reply(response);
    }

    /**
     * Show permanent consequences before confirming any acceptance, withdrawal or payout.
     * @param context recipient observation
     * @param book exact personal state
     * @param request exact specified choice
     * @return preview with exclusive deadline and original effects
     * @throws IOException if the current definition cannot be read
     */
    private Play preview(Context context, QuestBook book, QuestExchange request) throws IOException {
        Action action = Action.valueOf(request.getChoice().name());
        Contact contact = null;
        if (action != Action.ABANDON) {
            requireAvailable(context);
            contact = contact(context, request.getSpeaker());
            if (!contact.equals(conversations.get(context.visit().playerId()))) {
                throw unavailable();
            }
        }
        QuestDefinition definition;
        QuestRun run = null;
        Delivery delivery = null;
        ItemPiece letter = null;
        if (action == Action.ACCEPT) {
            definition = definition(request.getQuest());
            requireSpeaker(contact, definition.speaker());
            if (!available(context, book, definition)) {
                throw unavailable();
            }
            var plan = definition.deliveryPlan();
            if (plan != null && !plan.letter().isEmpty()) {
                letter = ItemPiece.questOriginal(persistence.load(plan.letter().replace(':', '/')));
            }
        } else {
            run = book.run(uuid(request.getRun())).filter(candidate -> candidate.active(context.now()))
                    .orElseThrow(QuestService::unavailable);
            definition = run.definition();
            if (action == Action.COMPLETE) {
                if (!definition.acceptsTurnIn(contact.speaker().template())) {
                    throw unavailable();
                }
                requireCompletion(context, book, run);
                if (!definition.delivery().isEmpty() && definition.deliveryPlan() == null) {
                    delivery = rewards.questDelivery(context.visit(), run, context.now()).orElseThrow(QuestService::unavailable);
                }
            } else if (action == Action.DELIVER) {
                if (!deliveryContact(run, contact) || !allowsContact(context, book, definition.terms())) {
                    throw unavailable();
                }
                delivery = rewards.questDelivery(context.visit(), run, context.now()).orElseThrow(QuestService::unavailable);
            }
        }
        Instant until = context.now().plus(OFFER_LIFE);
        if (run != null && run.deadline().isBefore(until)) {
            until = run.deadline();
        }
        UUID id = UUID.randomUUID();
        int reputation = reputationAfter(book, definition, action, context.now());
        var offer = new Offer(id, context.session(), context.visit(), contact, action, definition,
                run == null ? UUID.randomUUID() : run.id(), until, reputation, delivery == null ? null : delivery.piece(),
                contact == null ? null : book.facts(definition.terms().faction()),
                action == Action.COMPLETE ? equipmentReward(definition) : null, letter);
        offers.values().removeIf(previous -> !context.now().isBefore(previous.until()));
        offers.put(context.visit().playerId(), offer);
        var proposed = QuestOffer.newBuilder().setId(id.toString())
                .setOption(choice(action, definition, run)).setRevision(definition.version()).setText(definition.text().offer())
                .setUntilMs(until.toEpochMilli()).setExperience(experience(definition, action))
                .setFaction(definition.terms().faction()).setReputationAfter(reputation);
        membershipAfter(definition, action).ifPresent(proposed::setMembershipRankAfter);
        if (offer.reward() != null) {
            proposed.setRewardPiece(offer.reward().pieceId().toString());
        }
        if (letter != null) {
            proposed.setStagePiece(letter.pieceId().toString()).setStageItem(letter.name());
        } else if (delivery != null) {
            proposed.setStagePiece(delivery.piece().toString()).setStageItem(delivery.name());
        }
        return reply(QuestExchange.newBuilder().setOffer(proposed));
    }

    /**
     * Match the contact to the still-pending original paper or the current material quota.
     * @param run owned accepted revision and its confirmed stage
     * @param contact exact currently observed NPC and location
     * @return whether that original contact can accept the current intermediate stage
     */
    private static boolean deliveryContact(QuestRun run, Contact contact) {
        var plan = run.definition().deliveryPlan();
        return contact != null && plan != null && (run.letterPending()
                ? plan.letterGuide().supplier().equals(contact.speaker().template())
                        && plan.letterGuide().area().equals(contact.visit().location().areaId())
                : run.materialDelivered() < plan.required() && run.definition().acceptsTurnIn(contact.speaker().template()));
    }

    /**
     * Resolve an original reward only through its still-authorized personal turn-in preview.
     * @param visit exact authenticated character
     * @param session exact current personal observation and visit
     * @param order current quest preview identity
     * @param piece selected exact reward offered in that preview
     * @param now authoritative time when rechecking the contact and expiry
     * @return offered original equipment, with ownership untouched
     * @throws IOException if current observation or conditions cannot be loaded
     * @throws IllegalArgumentException if the private offer or its current contact has been invalidated
     */
    public ItemPiece comparisonReward(Visit visit, Session session, UUID order, UUID piece, Instant now) throws IOException {
        if (session == null || !session.belongsTo(visit)) {
            throw unavailable();
        }
        return views.duringNpcObservation(session, (current, area, observed) -> {
            var offer = offers.get(current.playerId());
            if (offer == null || offer.session() != session || offer.visit() != visit || !offer.id().equals(order)
                    || !now.isBefore(offer.until()) || offer.reward() == null || !offer.reward().pieceId().equals(piece)) {
                throw unavailable();
            }
            var context = new Context(session, current, area, observed, now);
            var book = persistence.questBook(current.playerId());
            requireCurrentOffer(context, book, offer);
            currentDelivery(context, book, offer);
            return offer.reward();
        });
    }

    /**
     * Allocate the unique potential quest reward from the same publication and rating authority as forging.
     * @param definition selected accepted quest terms
     * @return exact detached reward or null if the author granted no equipment
     * @throws IOException if the referenced published recipe or template cannot be loaded
     */
    private ItemPiece equipmentReward(QuestDefinition definition) throws IOException {
        if (definition.rewardRecipe().isEmpty()) {
            return null;
        }
        CraftRecipe recipe = persistence.load("recipe/" + definition.rewardRecipe());
        ItemTemplate template = persistence.load(recipe.output().replace(':', '/'));
        return new ItemPiece(template).withValue(EquipmentValuation.rate(template, recipe.revision(), recipe.slot(), recipe.quality(),
                recipe.level(), recipe.weights(), persistence.equipmentProfile()).produced(recipe.nativeBonuses(), recipe.wearer()));
    }

    /**
     * Confirm exactly one preview, or replay the original private receipt after a lost response.
     * @param context recipient observation
     * @param book exact personal state
     * @param offerId original preview identity
     * @param order the caller's idempotence identity
     * @return original or newly committed personal decision
     * @throws IOException if a required snapshot or atomic booking cannot be completed
     */
    private Play confirm(Context context, QuestBook book, UUID offerId, UUID order) throws IOException {
        var previous = book.receipt(order).or(() -> book.bookedOffer(offerId));
        if (previous.isPresent()) {
            var original = previous.orElseThrow();
            if (!original.offer().equals(offerId)) {
                throw unavailable();
            }
            return recoverDecision(context, book, original);
        }
        String owner = context.visit().playerId();
        Offer offer = offers.get(owner);
        if (offer == null || !offer.id().equals(offerId) || offer.session() != context.session()
                || offer.visit() != context.visit() || !context.now().isBefore(offer.until())) {
            throw unavailable();
        }
        requireCurrentOffer(context, book, offer);
        var definition = offer.definition();
        UUID staged = offer.letter() == null && offer.action() == Action.DELIVER ? offer.delivery()
                : offer.letter() == null ? null : offer.letter().pieceId();
        String recipient = definition.deliveryPlan() != null && offer.action() == Action.COMPLETE
                ? offer.contact().speaker().template() : "";
        var receipt = new Receipt(order, offerId, offer.run(), offer.action(), context.now(),
                experience(definition, offer.action()), offer.reputation(),
                offer.reputation() - book.standing(definition.terms().faction()), membershipAfter(definition, offer.action()),
                Optional.ofNullable(staged), recipient);
        switch (offer.action()) {
            case ACCEPT -> {
                var accepted = book.accept(definition, receipt);
                if (offer.letter() == null) {
                    persistence.commitQuest(accepted, null);
                } else {
                    rewards.issueQuestLetter(accepted, context.visit(), offer.letter());
                }
            }
            case DELIVER -> rewards.commitQuestDelivery(book.deliver(receipt), context.visit(),
                    currentDelivery(context, book, offer), null);
            case COMPLETE -> rewards.completeQuestReward(book.close(receipt), context.visit(), receipt.order(), receipt.experience(),
                    currentDelivery(context, book, offer), offer.reward(), receipt.at());
            case ABANDON -> persistence.commitQuest(book.close(receipt), null);
        }
        offers.remove(owner);
        return withQuestEquipment(decision(receipt), owner, receipt);
    }

    /**
     * Keep inspection and confirmation on the same live facts, actor and exact authored choice.
     * @param context current personal observation and clock
     * @param book current confirmed facts and runs
     * @param offer exact original private preview
     * @throws IOException if a confirmed input required by the preview cannot be read
     * @throws IllegalArgumentException if the authorization, displayed facts, or assignment has changed
     */
    private void requireCurrentOffer(Context context, QuestBook book, Offer offer) throws IOException {
        if (offer.contact() != null) {
            requireAvailable(context);
            if (!offer.contact().equals(contact(context, offer.contact().speaker().reference()))) {
                throw unavailable();
            }
        }
        var definition = offer.definition();
        if (offer.contact() != null && !offer.facts().equals(book.facts(definition.terms().faction()))) {
            throw unavailable();
        }
        if (offer.action() == Action.COMPLETE) {
            var run = book.run(offer.run()).filter(candidate -> candidate.active(context.now()))
                    .orElseThrow(QuestService::unavailable);
            requireCompletion(context, book, run);
        } else if (offer.action() == Action.DELIVER) {
            var run = book.run(offer.run()).filter(candidate -> candidate.active(context.now()))
                    .orElseThrow(QuestService::unavailable);
            if (!deliveryContact(run, offer.contact()) || !allowsContact(context, book, definition.terms())) {
                throw unavailable();
            }
        }
        if (offer.action() == Action.ACCEPT && (!definition.attributes().equals(definition(definition.name()).attributes())
                || !available(context, book, definition))) {
            throw unavailable();
        }
        if (offer.reputation() != reputationAfter(book, definition, offer.action(), context.now())) {
            throw unavailable();
        }
    }

    /**
     * Recheck the exact originally offered deliverable for both comparison and confirmation.
     * @param context currently authorized quest participant and time
     * @param book matching original private quest ledger
     * @param offer checked offer linked to the exact original run
     * @return the checked delivery if the assignment needs it, or null
     * @throws IOException if a confirmed claim or its owner cannot be read
     * @throws IllegalArgumentException if the chosen original is no longer available
     */
    private Delivery currentDelivery(Context context, QuestBook book, Offer offer) throws IOException {
        if (offer.delivery() == null) {
            return null;
        }
        QuestRun run = book.run(offer.run()).orElseThrow(QuestService::unavailable);
        return rewards.questDelivery(context.visit(), run, context.now(), offer.delivery()).orElseThrow(QuestService::unavailable);
    }

    /**
     * Reproject active assignments, recent history and guide hints for their exact owner.
     * @param context current personal observation and clock
     * @param book confirmed personal book
     * @param factionPage zero-based index of bounded published factions
     * @return private play payload
     * @throws IOException if required personal terrain memory cannot be read
     */
    private Play journal(Context context, QuestBook book, int factionPage) throws IOException {
        var response = QuestExchange.newBuilder();
        var result = Play.newBuilder();
        var active = book.runs().stream().filter(run -> run.active(context.now())).toList();
        var suppliers = new java.util.HashSet<String>();
        for (QuestRun run : active) {
            boolean pinned = book.pins().contains(run.id());
            response.addJournal(line(run, context.now(), pinned));
            var stage = guidance(context, run, suppliers);
            if (pinned) {
                result.addQuestGuides(stage == null ? QuestGuide.newBuilder().setDirection(9).build() : guide(context, stage));
            }
        }
        book.runs().reversed().stream().filter(run -> !run.active(context.now())).limit(HISTORY_LIMIT)
                .map(run -> line(run, context.now(), false)).forEach(response::addJournal);
        var factionRows = book.factions().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .skip(Integer.toUnsignedLong(factionPage) * FACTION_PAGE_SIZE).limit(FACTION_PAGE_SIZE + 1L).toList();
        factionRows.stream().limit(FACTION_PAGE_SIZE).forEach(entry -> response.addFactions(
                FactionStanding.newBuilder().setFaction(entry.getKey()).setReputation(entry.getValue())
                        .setMembershipRank(book.facts(entry.getKey()).rank())));
        if (factionRows.size() > FACTION_PAGE_SIZE) {
            response.setNextFactionPage(factionPage + 1);
        }
        context.observed().stream().filter(npc -> !npc.summoned() && suppliers.contains(npc.template())).map(ObservedNpc::reference).sorted()
                .forEach(response::addSuppliers);
        return result.setQuest(response).build();
    }

    /**
     * Project only the current personal need. An allocated but uncollected claim does not satisfy the delivery.
     * @param context current personal visit and authoritative time
     * @param run exact private assignment and confirmed stage history
     * @param suppliers output template set for this owner's personally observable markers
     * @return current authored guide point, or null when only contact information is authored
     * @throws IOException if a saved carried piece or claim cannot be verified
     */
    private QuestDefinition.Objective guidance(Context context, QuestRun run, Set<String> suppliers) throws IOException {
        var definition = run.definition();
        var plan = definition.deliveryPlan();
        if (run.letterPending()) {
            var letter = plan.letterGuide();
            if (letter.area().equals(context.area())) {
                suppliers.add(letter.supplier());
            }
            return letter;
        }
        var objective = definition.objective();
        boolean needSource = run.needsProof() || run.needsMaterial()
                || plan != null && rewards.hasOpenQuestMaterial(context.visit(), run, context.now());
        if (needSource && objective.area().equals(context.area())) {
            suppliers.add(objective.supplier());
        }
        if (plan != null && (run.ready() || run.materialDelivered() < plan.required()
                && rewards.questDelivery(context.visit(), run, context.now()).isPresent())) {
            suppliers.add(definition.recipient());
            suppliers.addAll(plan.recipients());
            return plan.letterGuide();
        }
        return needSource || plan == null ? objective : plan.letterGuide();
    }

    /**
     * Release a location only when it is a fixed cell already remembered by this exact figure.
     * @param context current owner and area
     * @param objective authored destination with an otherwise secret cell
     * @return same-area or onward hint, or the owner's personally known cell
     * @throws IOException if a present terrain snapshot is unreadable
     */
    private QuestGuide guide(Context context, QuestDefinition.Objective objective) throws IOException {
        if (!objective.area().equals(context.area())) {
            return QuestGuide.newBuilder().setDirection(10).build();
        }
        int cell = ViewWire.pair(objective.east(), objective.north());
        try {
            Exploration exploration = persistence.load(Exploration.id(context.visit().playerId(), context.area()));
            if (!exploration.belongsTo(context.visit().playerId(), context.area())) {
                throw new IOException("Unmatched personal terrain memory");
            }
            if (exploration.cells().containsKey(cell)) {
                return QuestGuide.newBuilder().setExploredCell(cell).build();
            }
        } catch (NoSuchFileException unexplored) {
            // No memory can grant a more precise location.
        }
        return QuestGuide.newBuilder().setDirection(9).build();
    }

    /**
     * End only the conversation and draft issued in the exact current session.
     * @param context admitted recipient
     */
    private void contactsClose(Context context) {
        var key = context.visit().playerId();
        conversations.computeIfPresent(key, (owner, contact) -> contact.session() == context.session() ? null : contact);
        offers.computeIfPresent(key, (owner, offer) -> offer.session() == context.session() ? null : offer);
    }

    /**
     * Resolve a live nearby speaker through the previously issued private reference.
     * @param context exact recipient observation
     * @param reference speaker chosen by the authorizing client
     * @return current contact binding
     */
    private static Contact contact(Context context, long reference) {
        var speaker = context.observed().stream().filter(npc -> npc.reference() == reference && npc.reachable() && !npc.summoned())
                .findFirst().orElseThrow(QuestService::unavailable);
        return new Contact(context.session(), context.visit(), speaker, context.visit().movementVersion());
    }

    /**
     * Require that the actor is alive and no effective personal combat lock remains.
     * @param context exact admitted character
     */
    private void requireAvailable(Context context) {
        if (!context.visit().player().combatVitals().alive() || combat.inCombat(context.visit())) {
            throw unavailable();
        }
    }

    /**
     * Compare the witnessed actor against the authored speaker template.
     * @param contact guarded current speaker
     * @param template exact authored role for this action
     */
    private static void requireSpeaker(Contact contact, String template) {
        if (!template.equals(contact.speaker().template())) {
            throw unavailable();
        }
    }

    /**
     * Check completion's proof count and current faction requirement.
     * @param context current contact's jurisdiction and authoritative time
     * @param book private confirmed state
     * @param run exact active assignment
     */
    private static void requireCompletion(Context context, QuestBook book, QuestRun run) {
        if (!run.ready() || !allowsContact(context, book, run.definition().terms())) {
            throw unavailable();
        }
    }

    /**
     * Require both the offered membership rule and absence of an outstanding local warrant.
     * @param context exact contact area and decision time
     * @param book character whose facts are used by the contact
     * @param terms exact authored faction terms
     * @return whether the current contact can offer or accept this choice
     */
    private static boolean allowsContact(Context context, QuestBook book, QuestDefinition.Terms terms) {
        return book.access(terms) == VisitorCondition.Outcome.PASSED
                && !book.hasLocalWarrant(context.area(), terms.faction(), context.now());
    }

    /**
     * Verify the original personal predecessor and the required confirmed item in addition to the basic terms.
     * @param context authorized owner and decision time
     * @param book private confirmed histories
     * @param definition checked authoring revision
     * @return whether the character can accept the assignment now
     * @throws IOException if a required inventory cannot be read
     */
    private boolean available(Context context, QuestBook book, QuestDefinition definition) throws IOException {
        return allowsContact(context, book, definition.terms()) && book.available(definition, context.now()) && (definition.requiredQuest().isEmpty()
                || book.runs().stream().anyMatch(run -> run.definition().name().equals(definition.requiredQuest())
                        && run.phase(context.now()) == QuestRun.Phase.COMPLETED))
                && rewards.meetsQuestRequirements(context.visit(), definition.requiredItem(), definition.requiredRecipe(),
                        definition.requiredProfession());
    }

    /**
     * Find the current exact authored key for accepting a new assignment.
     * @param key stable quest key sent by the client
     * @return current published revision
     * @throws IOException if the catalogue cannot be restored
     */
    private QuestDefinition definition(String key) throws IOException {
        return definitions().stream().filter(definition -> definition.name().equals(key)).findFirst()
                .orElseThrow(QuestService::unavailable);
    }

    /**
     * Read current authored definitions from the approved snapshot.
     * @return published definitions, empty when none are configured
     * @throws IOException if a present catalogue cannot be restored
     */
    private List<QuestDefinition> definitions() throws IOException {
        try {
            QuestCatalog catalog = persistence.load(QuestCatalog.ADDRESS);
            return catalog.definitions();
        } catch (NoSuchFileException unconfigured) {
            return List.of();
        }
    }

    /**
     * Calculate the exact shown faction consequence from confirmed standings.
     * @param book confirmed personal state
     * @param definition pinned or current authored terms
     * @param action choice under review
     * @param now authoritative decision time
     * @return proposed resulting standing
     */
    private static int reputationAfter(QuestBook book, QuestDefinition definition, Action action, Instant now) {
        return action == Action.COMPLETE ? book.reputationAfter(definition, now) : book.standing(definition.terms().faction());
    }

    /**
     * Calculate the exact proposed personal experience.
     * @param definition pinned or current authored terms
     * @param action choice under review
     * @return payout for a completed run or zero for other decisions
     */
    private static long experience(QuestDefinition definition, Action action) {
        return action == Action.COMPLETE ? definition.terms().experience() : 0;
    }

    /**
     * Emit one authorized choice without revealing internal actor or destination identities.
     * @param action available choice kind
     * @param definition approved title and key
     * @param run exact existing run or null for a new one
     * @return protocol choice
     */
    private static QuestChoice choice(Action action, QuestDefinition definition, QuestRun run) {
        var option = QuestChoice.newBuilder().setChoice(Choice.valueOf(action.name())).setQuest(definition.name())
                .setTitle(definition.text().title());
        return run == null ? option.build() : option.setRun(run.name()).build();
    }

    /**
     * Emit one authorized chapter without disclosing a source or destination identity.
     * @param run accepted personal chapter
     * @param now authoritative time
     * @param pinned whether its guide is currently selected
     * @return individual private journal line
     */
    private static QuestLine line(QuestRun run, Instant now, boolean pinned) {
        var definition = run.definition();
        var line = QuestLine.newBuilder().setRun(run.name()).setQuest(definition.name()).setTitle(definition.text().title())
                .setGoal(definition.text().goal()).setPhase(run.phase(now).name()).setProgress(run.proofs().size())
                .setRequired(definition.objective().required()).setDeadlineMs(run.deadline().toEpochMilli()).setPinned(pinned)
                .setExperience(definition.terms().experience());
        if (definition.deliveryPlan() != null) {
            line.setDelivered(run.materialDelivered()).setDeliveriesRequired(definition.deliveryPlan().required())
                    .setLetterPending(run.letterPending());
        }
        return line.build();
    }

    /**
     * Recover both the authorized original result and its already committed equipment consequences.
     * @param context currently authorized owner
     * @param book private confirmed state
     * @param receipt original recorded outcome
     * @return private historical result
     * @throws IOException if involved durable ownership cannot be restored
     */
    private Play recoverDecision(Context context, QuestBook book, Receipt receipt) throws IOException {
        if (receipt.piece().isPresent() || receipt.action() == Action.COMPLETE && book.run(receipt.run())
                .filter(run -> !run.definition().delivery().isEmpty() && run.definition().deliveryPlan() == null).isPresent()) {
            rewards.refreshQuestDelivery(context.visit());
        }
        return withQuestEquipment(decision(receipt), context.visit().playerId(), receipt);
    }

    /**
     * Attach the durable exact equipment claim to an authorized original completion receipt.
     * @param decision original outcome projection
     * @param owner authenticated owner of the recorded completion
     * @param receipt original recorded quest decision
     * @return private original receipt, including its claim if applicable
     * @throws IOException if the original equipment award cannot be recovered
     */
    private Play withQuestEquipment(Play decision, String owner, Receipt receipt) throws IOException {
        if (receipt.action() != Action.COMPLETE) {
            return decision;
        }
        var award = rewards.questItem(owner, receipt.order());
        if (award.isEmpty()) {
            return decision;
        }
        var quest = decision.getQuest().toBuilder();
        return decision.toBuilder().setQuest(quest.setDecision(quest.getDecision().toBuilder()
                .setRewardPiece(award.orElseThrow().toString()))).build();
    }

    /**
     * Emit the immutable original effects, without unrelated journal data or the reply-time clock.
     * @param receipt original recorded booking
     * @return private quest receipt
     */
    private static Play decision(Receipt receipt) {
        var original = QuestDecision.newBuilder().setOrder(receipt.order().toString())
                .setOffer(receipt.offer().toString()).setRun(receipt.run().toString())
                .setChoice(Choice.valueOf(receipt.action().name())).setAtMs(receipt.at().toEpochMilli())
                .setExperience(receipt.experience()).setReputationAfter(receipt.reputation());
        receipt.membershipRank().ifPresent(original::setMembershipRankAfter);
        receipt.piece().ifPresent(piece -> original.setStagePiece(piece.toString()));
        if (!receipt.recipient().isEmpty()) {
            original.setRecipient(receipt.recipient());
        }
        return reply(QuestExchange.newBuilder().setDecision(original));
    }

    /**
     * Read the rank effect of the exact accepted revision for both preview and confirmation.
     * @param definition fixed quest revision for the selected run
     * @param action exact choice being proposed or confirmed
     * @return the explicit resulting membership rank when this choice changes it
     */
    private static OptionalInt membershipAfter(QuestDefinition definition, Action action) {
        return action == Action.COMPLETE ? definition.terms().awardedRank() : OptionalInt.empty();
    }

    /**
     * Attach one quest result to the existing play response.
     * @param response authorized quest output
     * @return private play response
     */
    private static Play reply(QuestExchange.Builder response) {
        return Play.newBuilder().setQuest(response).build();
    }

    /**
     * Parse an exact stable canonical UUID from the command.
     * @param value supplied token
     * @return validated UUID
     * @throws IllegalArgumentException if the token is not canonical
     */
    private static UUID uuid(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) {
            throw unavailable();
        }
        return id;
    }

    /** @return an intentionally uniform rejection for unavailable or foreign authority */
    private static IllegalArgumentException unavailable() {
        return new IllegalArgumentException("QUEST_UNAVAILABLE");
    }

    /**
     * Authority and time scoped to one current operation.
     * @param session exact personal view
     * @param visit current authorized character
     * @param area current managed area
     * @param observed personally identified live residents
     * @param now authoritative operation timestamp
     */
    private record Context(Session session, Visit visit, AreaId area, List<ObservedNpc> observed, Instant now) { }

    /**
     * Runtime binding invalidated by a new admission, changed identification or effective movement.
     * @param session exact observation that authorized the speaker
     * @param visit exact admitted character
     * @param speaker current referenced NPC and its contact version
     * @param movement version of the caller's confirmed cell movements
     */
    private record Contact(Session session, Visit visit, ObservedNpc speaker, long movement) { }

    /**
     * Exact private preview whose effects must still be true when confirmed.
     * @param id token shown to the caller
     * @param session authorized view
     * @param visit exact admitted character
     * @param contact original speaker contact or null for journal abandonment
     * @param action original proposed choice
     * @param definition current revision or pinned accepted assignment
     * @param run reserved or existing assignment ID
     * @param until exclusive deadline
     * @param reputation exact proposed faction outcome
     * @param delivery exact carried original personal claim where required
     * @param facts standing and membership facts observed at preview, absent for abandonment
     * @param reward immutable exact detached equipment preview for confirmed turn-in where authored
     * @param letter exact paper to issue with acceptance, when authorized
     */
    private record Offer(UUID id, Session session, Visit visit, Contact contact, Action action, QuestDefinition definition,
                         UUID run, Instant until, int reputation, UUID delivery, VisitorCondition.Facts facts,
                         ItemPiece reward, ItemPiece letter) { }
}
