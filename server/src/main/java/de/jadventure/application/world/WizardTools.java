package de.jadventure.application.world;

import com.google.protobuf.ListValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.GroundDrop;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.wizard.WizardRecord;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGroundObject;
import de.jadventure.facade.game.client.protocol.WizardGroundProposal;
import de.jadventure.facade.game.client.protocol.WizardGroundView;
import de.jadventure.model.world.AttributeMap;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static de.jadventure.facade.game.client.protocol.WizardGround.ACTION_FIELD_NUMBER;
import static de.jadventure.facade.game.client.protocol.WizardGround.AREA_FIELD_NUMBER;
import static de.jadventure.facade.game.client.protocol.WizardGround.PROPOSAL_FIELD_NUMBER;
import static de.jadventure.facade.game.client.protocol.WizardGround.REVISION_FIELD_NUMBER;
import static de.jadventure.facade.game.client.protocol.WizardGround.TARGET_FIELD_NUMBER;
import static de.jadventure.facade.game.client.protocol.WizardGround.TEMPLATE_FIELD_NUMBER;
import static de.jadventure.facade.game.client.protocol.WizardGround.X_FIELD_NUMBER;
import static de.jadventure.facade.game.client.protocol.WizardGround.Y_FIELD_NUMBER;

/**
 * Inspect an authorized live area and confirm scoped administrative object changes.
 *
 * <p>An administrative change uses the current operator and visit. A preview is tied to its area and proposed
 * operation. Confirm with the proposal ID and obtain the durable receipt for recovery rather than repeating an
 * operation after an uncertain reply.</p>
 *
 * <p>The ground endpoint deals with loose objects and proposals based on current server state and templates. Offline
 * map definitions are owned by the world-authoring workflows.</p>
 */
@Singleton
public final class WizardTools {
    /** Exclusive confirmation lifetime of an original preview. */
    private static final Duration WINDOW = Duration.ofSeconds(30);
    /** Per-axis extent of an overview request. */
    private static final int CHUNK = 16;
    /** Maximum individually released actor and object rows in a window. */
    private static final int VIEW_LIMIT = 128;
    /** Exact active visits and occupancy checks. */
    private final PlayerVisits visits;
    /** Existing object persistence and atomic audit boundary. */
    private final Persistence persistence;
    /** Registry used to withdraw one ambiguous area load. */
    private final WorldMaps worlds;
    /** Anonymized correction measurements from actual steps. */
    private final CombatService combat;

    /**
     * Connect wizard operations to existing visit, area and persistence authority.
     * @param visits existing authorized visit management
     * @param persistence normal snapshot store
     * @param worlds managed area lookup
     * @param combat authoritative simulation counters and control state
     */
    public WizardTools(PlayerVisits visits, Persistence persistence, WorldMaps worlds, CombatService combat) {
        this.visits = visits;
        this.persistence = persistence;
        this.worlds = worlds;
        this.combat = combat;
    }

    /**
     * Dispatch one operation on an already authenticated peer currently authorized as a wizard.
     * @param visit exact current world scope checked by the account adapter
     * @param operator account ID authorized for the current peer
     * @param fields data-only command
     * @param preview peer-local unconfirmed proposal, when one exists
     * @return checked private response and the next pending preview, if any
     * @throws IOException if a confirmed effect cannot be read or written
     * @throws IllegalArgumentException if the command, peer scope or game state is invalid
     */
    public Reply execute(Visit visit, UUID operator, Struct fields, Draft preview) throws IOException {
        Draft legacyPreview = preview != null && !preview.ground() ? preview : null;
        return persistence.duringArea(visit.location().areaId(), () -> executeInArea(visit, operator, fields, legacyPreview));
    }

    /**
     * Run the restricted native ground object command under its authorized persistence scope.
     * @param visit exact authenticated wizard visit
     * @param operator current authorized account
     * @param input generated desktop command
     * @param preview peer-local unconfirmed proposal, when one exists
     * @return checked private response and the next pending desktop preview
     * @throws IOException if a confirmed effect cannot be read or written
     */
    public GroundReply executeGround(Visit visit, UUID operator, WizardGround input, Draft preview) throws IOException {
        Draft desktopPreview = preview != null && preview.ground() ? preview : null;
        return persistence.duringArea(visit.location().areaId(), () -> executeGroundInArea(visit, operator, input, desktopPreview));
    }

    /**
     * Dispatch the desktop's bounded camera, preview and confirmation operations.
     * @param visit exact authenticated wizard visit
     * @param operator current authorized account
     * @param input typed command with action-specific fields
     * @param preview existing desktop preview for this connection, or null
     * @return checked private response
     * @throws IOException if the world operation cannot complete
     */
    private GroundReply executeGroundInArea(Visit visit, UUID operator, WizardGround input, Draft preview) throws IOException {
        return switch (input.getAction()) {
            case REGION -> {
                requireGroundFields(input, Set.of(ACTION_FIELD_NUMBER, AREA_FIELD_NUMBER, X_FIELD_NUMBER, Y_FIELD_NUMBER));
                yield groundRegion(visit, input, preview);
            }
            case PREPARE_CREATE, PREPARE_MOVE, PREPARE_CHANGE, PREPARE_REMOVE -> prepareGround(visit, input);
            case CONFIRM, RECEIPT -> {
                requireGroundFields(input, Set.of(ACTION_FIELD_NUMBER, AREA_FIELD_NUMBER, PROPOSAL_FIELD_NUMBER));
                if (!visit.location().areaId().value().equals(input.getArea())) {
                    throw denied();
                }
                UUID proposal = groundId(input.getProposal());
                WizardRecord result = input.getAction() == WizardGround.Action.CONFIRM
                        ? confirm(visit, operator, proposal, preview) : receipt(visit, operator, proposal);
                if (!Boolean.TRUE.equals(result.change().values().get("groundDesktop"))) {
                    throw denied();
                }
                yield new GroundReply("WIZARD_APPLIED", WizardGroundView.newBuilder()
                        .setArea(result.area().value()).setProposal(groundProposal(result.name(), result.change())).build(), null);
            }
            case CANCEL -> {
                requireGroundFields(input, Set.of(ACTION_FIELD_NUMBER));
                visits.requireCurrent(visit);
                yield new GroundReply("WIZARD_CANCELLED", WizardGroundView.getDefaultInstance(), null);
            }
            default -> throw denied();
        };
    }

    /**
     * Execute the authorized wizard operation under its area's current persistence scope.
     * @param visit exact authenticated wizard visit
     * @param operator current authorized account
     * @param fields typed command fields
     * @param preview optional existing proposal
     * @return checked private response
     * @throws IOException if the world operation cannot complete
     */
    private Reply executeInArea(Visit visit, UUID operator, Struct fields, Draft preview) throws IOException {
        String command = word(fields, "action");
        return switch (command) {
            case "inspect", "region" -> {
                requireFields(fields, command.equals("region") ? Set.of("action", "x", "y") : Set.of("action"));
                Cell origin = command.equals("region") ? cell(fields) : new Cell(0, 0);
                yield view(visit, origin, preview);
            }
            case "corrections" -> {
                requireFields(fields, fields.containsFields("page") ? Set.of("action", "page") : Set.of("action"));
                int page = fields.containsFields("page") ? number(fields, "page") : 0;
                var rows = combat.corrections(visit).lines().skip(1L + (long) page * VIEW_LIMIT).limit(VIEW_LIMIT + 1L).toList();
                var payload = Struct.newBuilder().putFields("report", text(NpcMovementCorrections.HEADER + "\n"
                        + String.join("\n", rows.stream().limit(VIEW_LIMIT).toList())));
                if (rows.size() > VIEW_LIMIT) {
                    payload.putFields("nextPage", integer(page + 1));
                }
                yield new Reply("WIZARD_CORRECTIONS", payload.build(), preview);
            }
            case "prepare" -> prepare(visit, fields);
            case "confirm" -> {
                requireFields(fields, Set.of("action", "proposal"));
                yield new Reply("WIZARD_APPLIED",
                        response(confirm(visit, operator, UUID.fromString(word(fields, "proposal")), preview)), null);
            }
            case "receipt" -> {
                requireFields(fields, Set.of("action", "proposal"));
                yield new Reply("WIZARD_APPLIED", response(receipt(visit, operator, UUID.fromString(word(fields, "proposal")))), null);
            }
            case "cancel" -> {
                requireFields(fields, Set.of("action"));
                yield new Reply("WIZARD_CANCELLED", Struct.getDefaultInstance(), null);
            }
            default -> throw denied();
        };
    }

    /**
     * Inspect one bounded region of the current area without publishing any privileged knowledge to normal exploration.
     * @param visit exact current wizard visit
     * @param origin lower map corner of this region
     * @param pending current peer-local preview
     * @return private inspect response
     */
    private Reply view(Visit visit, Cell origin, Draft pending) {
        var result = visits.duringCombat(visit, (area, members) -> {
            var rows = regionRows(area, origin);
            var objects = new ArrayList<Value>();
            members.stream().filter(member -> contains(origin, member.location().cell()))
                    .forEach(member -> objects.add(row("player", member.playerId(), member.location().cell(), null)));
            area.npcs().stream().filter(npc -> npc.placement().filter(place -> contains(origin, place.position())).isPresent())
                    .forEach(npc -> objects.add(row("npc", npc.npcId().toString(), npc.placement().orElseThrow().position(),
                            npc.templateId())));
            area.drops().stream().filter(drop -> contains(origin, drop.cell()))
                    .forEach(drop -> objects.add(row("drop", drop.name(), drop.cell(), drop.piece().templateId())));
            area.findSites().stream().filter(site -> contains(origin, site.placement().position())).forEach(site -> {
                String detail = site.refillAt().map(Instant::toString).orElse(site.placement().templateId());
                objects.add(row("site", site.placement().id(), site.placement().position(), detail));
            });
            return Struct.newBuilder().putFields("area", text(visit.location().areaId().value()))
                    .putFields("width", integer(area.map().width())).putFields("height", integer(area.map().height()))
                    .putFields("x", integer(origin.x())).putFields("y", integer(origin.y()))
                    .putFields("rows", Value.newBuilder().setListValue(ListValue.newBuilder()
                            .addAllValues(rows.stream().map(WizardTools::text).toList())).build())
                    .putFields("objects", Value.newBuilder().setListValue(ListValue.newBuilder()
                            .addAllValues(objects.stream().limit(VIEW_LIMIT).toList())).build())
                    .putFields("truncated", Value.newBuilder().setBoolValue(objects.size() > VIEW_LIMIT).build()).build();
        });
        return new Reply("WIZARD_INSPECTION", result, pending);
    }

    /**
     * Read terrain and editable loose objects in the current area's bounded camera rectangle.
     * @param visit current wizard scope
     * @param input camera origin and optional exact area
     * @param preview previous desktop proposal for this connection
     * @return private camera contents for this exact visit
     */
    private GroundReply groundRegion(Visit visit, WizardGround input, Draft preview) {
        Cell origin = groundCell(input);
        return visits.duringCombat(visit, (area, members) -> {
            String areaId = visit.location().areaId().value();
            if (!input.getArea().isEmpty() && !areaId.equals(input.getArea())) {
                throw denied();
            }
            var rows = regionRows(area, origin);
            var objects = area.drops().stream().filter(drop -> drop.owner().isEmpty() && contains(origin, drop.cell()))
                    .sorted(Comparator.comparing(GroundDrop::name)).limit(VIEW_LIMIT + 1L).toList();
            var view = WizardGroundView.newBuilder().setArea(areaId).setRevision(area.snapshotVersion())
                    .setWidth(area.map().width()).setHeight(area.map().height()).setX(origin.x()).setY(origin.y())
                    .addAllRows(rows).setTruncated(objects.size() > VIEW_LIMIT);
            objects.stream().limit(VIEW_LIMIT).map(WizardTools::groundObject).forEach(view::addObjects);
            return new GroundReply("WIZARD_GROUND_REGION", view.build(), preview);
        });
    }

    /**
     * Project an unowned area's embedded loose piece into the desktop's allowed data fields.
     * @param drop exact unowned ground entry already checked by the view
     * @return released address, position, item and its public attributes
     */
    private static WizardGroundObject groundObject(GroundDrop drop) {
        var piece = drop.piece();
        return WizardGroundObject.newBuilder().setId(drop.name()).setX(drop.cell().x()).setY(drop.cell().y())
                .setPieceId(piece.pieceId().toString()).setName(piece.name()).setTemplate(piece.templateId())
                .setKind(piece.kind().name()).setUnits(piece.quantity().toString())
                .setUnitGrams(piece.unitGrams()).build();
    }

    /**
     * Read the bounded terrain-only rows shared by the console and desktop views.
     * @param area current authorized loaded area
     * @param origin lower map corner of this region
     * @return readable terrain symbols, reflecting common gate state
     */
    private static List<String> regionRows(Area area, Cell origin) {
        if (!area.map().contains(origin)) {
            throw denied();
        }
        var rows = new ArrayList<String>();
        for (int y = origin.y(); y < Math.min(area.map().height(), origin.y() + CHUNK); y++) {
            var row = new StringBuilder();
            for (int x = origin.x(); x < Math.min(area.map().width(), origin.x() + CHUNK); x++) {
                var cell = new Cell(x, y);
                int symbol = area.map().terrain().symbol(cell);
                row.appendCodePoint(area.isCellOpen(cell) ? (symbol < 32 ? '.' : symbol) : '#');
            }
            rows.add(row.toString());
        }
        return rows;
    }

    /**
     * Prepare one exact change only after verifying its present target and destination.
     * @param visit current wizard scope
     * @param input typed command fields
     * @return pending immutable peer-local authority and its private preview
     * @throws IOException if needed state cannot be restored
     */
    private Reply prepare(Visit visit, Struct input) throws IOException {
        Kind kind = Kind.valueOf(word(input, "kind"));
        requireFields(input, kind.fields);
        String target = input.containsFields("target") ? word(input, "target") : "";
        Cell position = input.containsFields("x") ? cell(input) : null;
        String template = input.containsFields("template") ? word(input, "template") : "";
        var prepared = prepareChange(visit, kind, target, position, template, null);
        Draft draft = prepared.draft();
        return new Reply("WIZARD_CONFIRM_REQUIRED", effect(prepared.effect())
                .putFields("proposal", text(draft.id().toString())).putFields("area", text(draft.area().value()))
                .putFields("until", text(draft.until().toString())).build(), draft);
    }

    /**
     * Prepare one native operation using the exact inspected area and its expected revision.
     * @param visit current wizard scope
     * @param input typed ground command
     * @return bounded preview and its durable-order identity
     * @throws IOException if needed state cannot be restored
     */
    private GroundReply prepareGround(Visit visit, WizardGround input) throws IOException {
        Kind kind = switch (input.getAction()) {
            case PREPARE_CREATE -> Kind.CREATE_ITEM;
            case PREPARE_MOVE -> Kind.MOVE_ITEM;
            case PREPARE_CHANGE -> Kind.CHANGE_ITEM;
            case PREPARE_REMOVE -> Kind.REMOVE_ITEM;
            default -> throw denied();
        };
        switch (kind) {
            case CREATE_ITEM -> requireGroundFields(input, Set.of(ACTION_FIELD_NUMBER, AREA_FIELD_NUMBER,
                    REVISION_FIELD_NUMBER, TEMPLATE_FIELD_NUMBER, X_FIELD_NUMBER, Y_FIELD_NUMBER));
            case MOVE_ITEM -> requireGroundFields(input, Set.of(ACTION_FIELD_NUMBER, AREA_FIELD_NUMBER,
                    REVISION_FIELD_NUMBER, TARGET_FIELD_NUMBER, X_FIELD_NUMBER, Y_FIELD_NUMBER));
            case CHANGE_ITEM -> requireGroundFields(input, Set.of(ACTION_FIELD_NUMBER, AREA_FIELD_NUMBER,
                    REVISION_FIELD_NUMBER, TARGET_FIELD_NUMBER, TEMPLATE_FIELD_NUMBER));
            case REMOVE_ITEM -> requireGroundFields(input, Set.of(ACTION_FIELD_NUMBER, AREA_FIELD_NUMBER,
                    REVISION_FIELD_NUMBER, TARGET_FIELD_NUMBER));
            default -> throw denied();
        }
        boolean placed = kind == Kind.CREATE_ITEM || kind == Kind.MOVE_ITEM;
        boolean templated = kind == Kind.CREATE_ITEM || kind == Kind.CHANGE_ITEM;
        if (!input.hasRevision() || input.getArea().isEmpty() || placed && (!input.hasX() || !input.hasY())
                || templated && input.getTemplate().isEmpty() || kind != Kind.CREATE_ITEM && input.getTarget().isEmpty()) {
            throw denied();
        }
        Cell position = placed ? groundCell(input) : null;
        String target = kind == Kind.CREATE_ITEM ? "" : groundId(input.getTarget()).toString();
        if (input.getTemplate().length() > 100) {
            throw denied();
        }
        var prepared = prepareChange(visit, kind, target, position, input.getTemplate(), input);
        Draft draft = prepared.draft();
        var proposal = groundProposal(draft.id().toString(), prepared.effect()).toBuilder().setUntil(draft.until().toString());
        return new GroundReply("WIZARD_CONFIRM_REQUIRED", WizardGroundView.newBuilder()
                .setArea(draft.area().value()).setRevision(draft.version()).setProposal(proposal).build(), draft);
    }

    /**
     * Share candidate staging without weakening the native camera's area and revision checks.
     * @param visit current wizard scope
     * @param kind requested intervention
     * @param target original object identity, or empty for a new object
     * @param position destination, if required for the intervention
     * @param template reusable definition, if requested
     * @param expected desktop request containing its witnessed area and revision, or null for console commands
     * @return exact prepared snapshot effect and its peer-local confirmation
     * @throws IOException if needed state cannot be restored
     */
    private Prepared prepareChange(Visit visit, Kind kind, String target, Cell position, String template, WizardGround expected)
            throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            if (expected != null && (!location.areaId().value().equals(expected.getArea())
                    || area.snapshotVersion() != expected.getRevision())) {
                throw denied();
            }
            UUID id = UUID.randomUUID();
            var draft = new Draft(id, visit, location.areaId(), expected != null, kind, target, position, template, area.snapshotVersion(),
                    before(visit, area, kind, target), Instant.now().plus(WINDOW));
            Staged staged = stage(visit, player, area, draft, Instant.now());
            return new Prepared(draft, staged.effect());
        });
    }

    /**
     * Revalidate one exact proposal, commit its change with the audit record, then publish the confirmed state.
     * @param visit exact current scope
     * @param operator verified account ID
     * @param proposal originally shown identity
     * @param draft pending on this same connection
     * @return original committed audit response
     * @throws IOException if neither durable publication nor its recovery can be confirmed
     */
    private WizardRecord confirm(Visit visit, UUID operator, UUID proposal, Draft draft) throws IOException {
        if (draft == null || draft.visit() != visit || !draft.id().equals(proposal) || !Instant.now().isBefore(draft.until())) {
            throw denied();
        }
        return visits.duringVisit(visit, (player, live, location) -> {
            if (!location.areaId().equals(draft.area()) || live.snapshotVersion() != draft.version()
                    || !draft.before().equals(before(visit, live, draft.kind(), draft.target()))) {
                throw denied();
            }
            Staged staged = stage(visit, player, live, draft, Instant.now());
            Instant now = Instant.now();
            if (!now.isBefore(draft.until())) {
                throw denied();
            }
            var audit = new WizardRecord(draft.id(), operator, location.areaId(), now, staged.effect());
            try {
                persistence.commitWizard(staged.object(), audit);
            } catch (IOException uncertain) {
                recover(visit, live, operator, draft, audit, uncertain);
            }
            switch (draft.kind()) {
                case TELEPORT -> {
                    var confirmed = (Player) staged.object();
                    visits.publishWizardPosition(visit, draft.position(), confirmed.ownership());
                    combat.stopControls(visit);
                }
                case RELOCATE_NPC -> live.publishNpcPosition((Area) staged.object(), UUID.fromString(draft.target()));
                default -> live.publishGround((Area) staged.object());
            }
            return audit;
        });
    }

    /**
     * Confirm a lost storage acknowledgement by the original batch audit, or withdraw the affected live state.
     * @param visit controlling visit, used to fence uncertain player-only mutations
     * @param live affected managed area for an area mutation
     * @param owner authorized account
     * @param draft attempted update
     * @param audit exact prepared confirmation
     * @param uncertain original failed write acknowledgement
     * @throws IOException if an ordinary failure or an ambiguous write remains
     */
    private void recover(Visit visit, Area live, UUID owner, Draft draft, WizardRecord audit, IOException uncertain) throws IOException {
        WizardRecord saved;
        try {
            saved = receipt(visit, owner, draft.id());
        } catch (NoSuchFileException noCommit) {
            throw uncertain;
        } catch (IOException | RuntimeException unreadable) {
            if (draft.kind() == Kind.TELEPORT) {
                visits.withdrawUnconfirmedCareer(visit);
            } else {
                worlds.withdrawWizardLoad(live);
            }
            var failure = new TravelService.UncertainCommit(uncertain);
            failure.addSuppressed(unreadable);
            throw failure;
        }
        if (!saved.attributes().equals(audit.attributes())) {
            throw uncertain;
        }
    }

    /**
     * Read an original receipt for the active account and area only.
     * @param visit exact current wizard admission
     * @param account verified active operator
     * @param order requested original proposal
     * @return persisted outcome scoped to the original operator and area
     * @throws IOException if the requested receipt cannot be read
     */
    private WizardRecord receipt(Visit visit, UUID account, UUID order) throws IOException {
        visits.requireCurrent(visit);
        WizardRecord record = persistence.load("wizard-record/" + order);
        if (!record.account().equals(account) || !record.area().equals(visit.location().areaId())) {
            throw denied();
        }
        return record;
    }

    /**
     * Produce a detached candidate and the exact effect record before any live mutation.
     * @param visit wizard's authorized current visit
     * @param player live controlling figure
     * @param live current area under its monitor
     * @param draft server-captured and still-valid request
     * @param now authoritative decision time used for visibility and refill checks
     * @return staged gameplay root and deterministic audit attributes
     * @throws IOException if a required template or saved actor cannot be read
     */
    private Staged stage(Visit visit, Player player, Area live, Draft draft, Instant now) throws IOException {
        String target = switch (draft.kind()) {
            case TELEPORT -> visit.playerId();
            case CREATE_ITEM -> draft.id().toString();
            default -> draft.target();
        };
        var details = new java.util.LinkedHashMap<String, Object>(Map.of("kind", draft.kind().name(), "before", draft.before(),
                "target", target));
        if (draft.ground()) {
            details.put("groundDesktop", true);
        }
        if (draft.position() != null) {
            if (!visits.wizardCell(visit, live, draft.position(), draft.kind() == Kind.TELEPORT)) {
                throw denied();
            }
            details.put("position", draft.position().attributes());
        }
        if (!draft.template().isEmpty()) {
            details.put("template", draft.template());
        }
        if (draft.kind() == Kind.TELEPORT) {
            if (!player.combatVitals().alive()) {
                throw denied();
            }
            var saved = persistence.committedPlayer(player);
            var candidate = persistence.copy(player);
            candidate.recordLocation(new PlayerLocation(visit.location().areaId(), draft.position()));
            candidate.publishOwnership(new Player.Ownership(Math.incrementExact(saved.ownership().snapshotVersion()), saved.ownership().possessions()));
            return new Staged(candidate, new AttributeMap(details));
        }
        Area candidate = persistence.copyArea(live);
        switch (draft.kind()) {
            case CREATE_ITEM -> candidate.dropPiece(draft.position(), new ItemPiece(template(draft.template()), draft.id()));
            case REMOVE_ITEM -> candidate.removePublicDrop(UUID.fromString(draft.target()));
            case MOVE_ITEM -> {
                var drop = candidate.removePublicDrop(UUID.fromString(draft.target()));
                candidate.dropPiece(draft.position(), drop.piece());
            }
            case CHANGE_ITEM -> {
                UUID piece = UUID.fromString(draft.target());
                var drop = candidate.removePublicDrop(piece);
                candidate.dropPiece(drop.cell(), new ItemPiece(template(draft.template()), piece));
            }
            case REFILL -> {
                var site = candidate.findSites().stream().filter(spot -> spot.placement().id().equals(draft.target()))
                        .findFirst().orElseThrow(WizardTools::denied);
                var due = site.refillAt().orElseThrow(WizardTools::denied);
                if (!candidate.isCellOpen(site.placement().position())) {
                    throw denied();
                }
                var item = candidate.refillGroundSite(draft.target(), template(site.placement().templateId()), due.isAfter(now) ? due : now)
                        .orElseThrow(WizardTools::denied);
                details.put("piece", item.pieceId().toString());
                details.put("position", site.placement().position().attributes());
                details.put("template", item.templateId());
            }
            case RELOCATE_NPC -> {
                var npc = npc(candidate, draft.target());
                var location = npc.placement().orElseThrow(WizardTools::denied);
                var old = location.position();
                var home = candidate.npcPlacement(location.id());
                if (!npc.vulnerable() || npc.motion() != Npc.Motion.IDLE
                        || !home.habitat().contains(home.position(), draft.position()) || !candidate.map().allowsHarm(old, draft.position())
                        || !candidate.clearLine(old, draft.position())) {
                    throw denied();
                }
                npc.confirmMotion(draft.position(), Npc.Motion.IDLE, npc.waypoint());
            }
            default -> throw denied();
        }
        candidate.stageGroundVersion();
        return new Staged(candidate, new AttributeMap(details));
    }

    /**
     * Capture the original exact target state checked again during confirmation.
     * @param visit acting scope and original position
     * @param area current authorized state
     * @param kind requested intervention
     * @param target original object identity or site key
     * @return exact detached original attributes, or empty for a new object
     */
    private static AttributeMap before(Visit visit, Area area, Kind kind, String target) {
        return switch (kind) {
            case TELEPORT -> visit.location().attributes();
            case RELOCATE_NPC -> npc(area, target).attributes();
            case MOVE_ITEM, CHANGE_ITEM, REMOVE_ITEM -> area.drops().stream()
                    .filter(drop -> drop.name().equals(target) && drop.owner().isEmpty()).findFirst()
                    .map(GroundDrop::attributes).orElseThrow(WizardTools::denied);
            case REFILL -> area.findSites().stream().filter(site -> site.placement().id().equals(target))
                    .flatMap(site -> site.refillAt().stream()).findFirst()
                    .map(at -> new AttributeMap(Map.of("refillAt", at.toString()))).orElseThrow(WizardTools::denied);
            case CREATE_ITEM -> new AttributeMap(Map.of());
        };
    }

    /**
     * Find the exact current NPC for an authorized relocation.
     * @param area selected current load or its staged copy
     * @param id server-issued NPC UUID
     * @return exact NPC when it exists in the same area
     */
    private static Npc npc(Area area, String id) {
        return area.npcs().stream().filter(actor -> actor.npcId().toString().equals(id)).findFirst().orElseThrow(WizardTools::denied);
    }

    /**
     * Resolve an authored item template without accepting a constructor name or arbitrary payload.
     * @param address canonical typed item template ID
     * @return existing checked public item template
     * @throws IOException if that definition cannot be loaded
     */
    private ItemTemplate template(String address) throws IOException {
        return persistence.load(ItemTemplate.requireId(address).replace(':', '/'));
    }

    /**
     * Project original receipt fields for a currently authorized wizard.
     * @param audit already durable result
     * @return data-only response details
     */
    private static Struct response(WizardRecord audit) {
        return effect(audit.change()).putFields("proposal", text(audit.name())).putFields("area", text(audit.area().value()))
                .putFields("at", text(audit.at().toString())).build();
    }

    /**
     * Describe the exact staged or committed ground change without releasing raw attributes.
     * @param id peer proposal and durable receipt identity
     * @param change staged or durable authorized effect
     * @return checked desktop proposal or receipt
     */
    private static WizardGroundProposal groundProposal(String id, AttributeMap change) {
        var action = switch (Kind.valueOf(change.require("kind", String.class))) {
            case CREATE_ITEM -> WizardGround.Action.PREPARE_CREATE;
            case MOVE_ITEM -> WizardGround.Action.PREPARE_MOVE;
            case CHANGE_ITEM -> WizardGround.Action.PREPARE_CHANGE;
            case REMOVE_ITEM -> WizardGround.Action.PREPARE_REMOVE;
            default -> throw denied();
        };
        var result = WizardGroundProposal.newBuilder().setId(id).setAction(action)
                .setTarget(change.require("target", String.class));
        AttributeMap before = change.require("before", AttributeMap.class);
        Object position = change.values().getOrDefault("position", before.values().get("cell"));
        if (position instanceof AttributeMap coordinates) {
            Cell cell = Cell.read(coordinates);
            result.setX(cell.x()).setY(cell.y());
        }
        if (change.values().get("template") instanceof String template) {
            result.setTemplate(template);
        } else if (before.values().get("piece") instanceof AttributeMap piece) {
            result.setTemplate(piece.require("template", String.class));
        }
        return result.build();
    }

    /**
     * Show the operator the exact target and the optional destination and template before and after committing.
     * @param change checked staged or durable effect
     * @return data-only fields common to the preview and original confirmation
     */
    private static Struct.Builder effect(AttributeMap change) {
        var display = Struct.newBuilder().putFields("target", text(change.require("target", String.class)))
                .putFields("kind", text(change.require("kind", String.class)));
        if (change.values().get("position") instanceof AttributeMap position) {
            Cell cell = Cell.read(position);
            display.putFields("x", integer(cell.x())).putFields("y", integer(cell.y()));
        }
        for (String field : List.of("template", "piece")) {
            if (change.values().get(field) instanceof String value) {
                display.putFields(field, text(value));
            }
        }
        return display;
    }

    /**
     * Build one bounded private inspect row.
     * @param kind projection type
     * @param id technical identity available only to the wizard
     * @param position confirmed area cell
     * @param detail optional type or absolute refill deadline
     * @return typed data-only inspect row
     */
    private static Value row(String kind, String id, Cell position, String detail) {
        var fields = Struct.newBuilder().putFields("kind", text(kind)).putFields("id", text(id))
                .putFields("x", integer(position.x())).putFields("y", integer(position.y()));
        if (detail != null) {
            fields.putFields("detail", text(detail));
        }
        return Value.newBuilder().setStructValue(fields).build();
    }

    /**
     * Check whether this point belongs to the requested half-open wizard region.
     * @param origin region's lower corner
     * @param point confirmed object location
     * @return region membership
     */
    private static boolean contains(Cell origin, Cell point) {
        return point.x() >= origin.x() && point.y() >= origin.y() && point.x() < origin.x() + CHUNK && point.y() < origin.y() + CHUNK;
    }

    /**
     * Require exactly the declared keys for this command.
     * @param input received data-only fields
     * @param keys exact allowed and required fields
     * @throws IllegalArgumentException if the shape differs from the command contract
     */
    private static void requireFields(Struct input, Set<String> keys) {
        if (!input.getFieldsMap().keySet().equals(keys)) {
            throw denied();
        }
    }

    /**
     * Check that a native operation uses only the exact fields assigned to its action.
     * @param input generated desktop command
     * @param allowed field numbers accepted by the selected action
     */
    private static void requireGroundFields(WizardGround input, Set<Integer> allowed) {
        if (!input.getUnknownFields().asMap().isEmpty()
                || input.getAllFields().keySet().stream().anyMatch(field -> !allowed.contains(field.getNumber()))) {
            throw denied();
        }
    }

    /**
     * Decode the generated unsigned coordinate values within the existing wizard position range.
     * @param input generated desktop command
     * @return checked cell
     */
    private static Cell groundCell(WizardGround input) {
        int x = input.getX();
        int y = input.getY();
        if (x < 0 || y < 0 || x >= 32768 || y >= 32768) {
            throw denied();
        }
        return new Cell(x, y);
    }

    /**
     * Decode the exact canonical identity shown by the server.
     * @param input target or proposal identifier
     * @return canonical UUID
     */
    private static UUID groundId(String input) {
        UUID id = UUID.fromString(input);
        if (!id.toString().equals(input)) {
            throw denied();
        }
        return id;
    }

    /**
     * Read a bounded string field expected by the wizard command.
     * @param input received wizard request
     * @param key exact declared field
     * @return non-empty string
     * @throws IllegalArgumentException if it is missing, untyped or outside the limit
     */
    private static String word(Struct input, String key) {
        Value value = input.getFieldsOrDefault(key, Value.getDefaultInstance());
        String word = value.getStringValue();
        if (word.isBlank() || word.length() > 100) {
            throw denied();
        }
        return word;
    }

    /**
     * Read one current-area cell from checked integral game coordinates.
     * @param input data-only request
     * @return exact requested grid point
     * @throws IllegalArgumentException if either coordinate is missing or not an available-sized integer
     */
    private static Cell cell(Struct input) {
        return new Cell(number(input, "x"), number(input, "y"));
    }

    /**
     * Read a finite cell axis supplied as an actual number.
     * @param input current wizard command
     * @param key selected field
     * @return checked axis value
     * @throws IllegalArgumentException if the axis has an invalid shape
     */
    private static int number(Struct input, String key) {
        Value value = input.getFieldsOrDefault(key, Value.getDefaultInstance());
        double axis = value.getNumberValue();
        if (value.getKindCase() != Value.KindCase.NUMBER_VALUE || !(axis >= 0 && axis < 32768 && axis == Math.rint(axis))) {
            throw denied();
        }
        return (int) axis;
    }

    /**
     * Encode one protocol string value.
     * @param value exact released string
     * @return data-only protobuf value
     */
    private static Value text(String value) {
        return Value.newBuilder().setStringValue(value).build();
    }

    /**
     * Encode one exact small coordinate or extent.
     * @param value integer field
     * @return data-only protobuf value
     */
    private static Value integer(int value) {
        return Value.newBuilder().setNumberValue(value).build();
    }

    /** @return indistinguishable rejection for unconfirmed wizard actions */
    private static IllegalArgumentException denied() {
        return new IllegalArgumentException("WIZARD_UNAVAILABLE");
    }

    /** Checked interventions and the exact preview request shapes. */
    public enum Kind {
        /** Move the current wizard, leaving personal inventory intact. */
        TELEPORT("x", "y"),
        /** Relocate one exact idle lawful NPC. */
        RELOCATE_NPC("x", "y", "target"),
        /** Create a new unowned loose piece. */
        CREATE_ITEM("x", "y", "template"),
        /** Relocate an existing unowned loose piece. */
        MOVE_ITEM("x", "y", "target"),
        /** Replace the template of an existing unowned loose piece and retain its ID. */
        CHANGE_ITEM("target", "template"),
        /** Remove one exact unowned loose piece. */
        REMOVE_ITEM("target"),
        /** Refill a particular waiting find site. */
        REFILL("target");

        /** Complete allowed request fields for the action. */
        private final Set<String> fields;

        /**
         * Include the common command fields alongside the exact action arguments.
         * @param arguments required intervention-specific arguments
         */
        Kind(String... arguments) {
            var keys = new java.util.HashSet<>(Set.of("action", "kind"));
            keys.addAll(List.of(arguments));
            fields = Set.copyOf(keys);
        }
    }

    /**
     * One pending preview held only by its original connection.
     * @param id exact confirmed proposal identity
     * @param visit original world authority
     * @param area exact loaded area's identity
     * @param ground whether this proposal came from the desktop ground operation
     * @param kind requested operation
     * @param target exact original object or placement ID
     * @param position requested destination or null
     * @param template reusable definition or empty
     * @param version observed area storage revision
     * @param before exact original state of the selected target
     * @param until exclusive expiry
     */
    public record Draft(UUID id, Visit visit, AreaId area, boolean ground, Kind kind, String target, Cell position, String template, long version,
                        AttributeMap before, Instant until) { }

    /**
     * Private result for the adapter and the exact next peer-local pending preview.
     * @param status stable wireless operation result
     * @param content private response payload
     * @param draft optional next pending state, or null once closed
     */
    public record Reply(String status, Struct content, Draft draft) { }

    /**
     * Native ground window result and its exact next peer-local pending preview.
     * @param status stable operation result
     * @param content checked native payload
     * @param draft optional next pending state, or null once closed
     */
    public record GroundReply(String status, WizardGroundView content, Draft draft) { }

    /**
     * Exact confirmation authority and the effect staged for its preview.
     * @param draft prepared scope and original observations
     * @param effect captured change including the before state
     */
    private record Prepared(Draft draft, AttributeMap effect) { }

    /**
     * Detached gameplay root and original exact effect for the same atomic batch.
     * @param object staged game object
     * @param effect captured change including the before state
     */
    private record Staged(GameObject object, AttributeMap effect) { }
}
