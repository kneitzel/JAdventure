package de.jadventure.facade.meadow;

import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.PlayerVisits;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.world.PossessionService;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Zone;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.EquipmentSlot;
import de.jadventure.facade.game.client.protocol.InventoryResult;
import de.jadventure.facade.game.client.protocol.MeadowProtocol;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.TerrainDelta;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Run the opt-in Fundwiese demonstration for the two local profiles.
 *
 * <p>The demo worker admits each profile through its own saved state and a managed visit. Commands and outgoing frames
 * use that profile's personal observation. On leave, the worker records the exact profile snapshot before releasing its
 * visit.</p>
 *
 * <p>{@link MeadowSocket} owns transport and calls this adapter on its single demo worker.</p>
 */
@Singleton
final class MeadowGame {
    /** Zone reserved for the two local profiles. */
    private static final String ZONE = "zone:fundwiese";
    /** Current visits in entry order. */
    private final java.util.Map<String, Participant> active = new LinkedHashMap<>();
    /** Shared map and zone resolution. */
    private final WorldMaps maps;
    /** Visit lifecycle and movement. */
    private final PlayerVisits visits;
    /** Durable possession decisions. */
    private final PossessionService possession;
    /** Attribute-based persistence of both profiles and the zone. */
    private final Persistence persistence;
    /** Number of the latest published state. */
    private long revision;
    /** Shared loaded zone, opened on the first successful entrance. */
    private Zone zone;

    /**
     * Wire the same world services as other local server callers.
     * @param maps world map resolver
     * @param visits current player visits
     * @param possession ownership service
     * @param persistence file snapshots
     */
    MeadowGame(WorldMaps maps, PlayerVisits visits, PossessionService possession, Persistence persistence) {
        this.maps = maps;
        this.visits = visits;
        this.possession = possession;
        this.persistence = persistence;
    }

    /**
     * Admit a known inactive profile on Fundwiese through the ordinary visit service.
     * @param profile exact profile label
     * @return public result for the connecting client
     * @throws IOException if a real snapshot cannot be read or saved
     */
    String enter(String profile) throws IOException {
        if (!MeadowProtocol.PROFILES.contains(profile)) {
            return "UNKNOWN_PROFILE";
        }
        if (active.containsKey(profile)) {
            return "PROFILE_ACTIVE";
        }
        if (zone == null) {
            Zone loaded = maps.openZone("map:fundwiese");
            persistence.save(loaded);
            zone = loaded;
        }
        Player player;
        try {
            player = persistence.load("player/" + profile.toLowerCase(Locale.ROOT));
        } catch (NoSuchFileException absent) {
            player = Player.builder().name(profile).inventory(new Inventory(List.of())).build();
        }
        if (!profile.equalsIgnoreCase(player.name()) || player.location().filter(location -> !ZONE.equals(
                location.areaId().value())).isPresent()) {
            throw new IOException("Demo snapshot belongs to another profile or area");
        }
        Visit visit = player.location().isPresent() ? visits.restore(player)
                : visits.enter(player, new AreaId(ZONE), "Mira".equals(profile) ? "mira" : "start");
        try {
            persistence.save(player);
            active.put(profile, new Participant(player, visit));
            revision++;
        } catch (IOException | RuntimeException failure) {
            visits.leave(visit);
            throw failure;
        }
        return "ENTERED";
    }

    /**
     * Stop a visit and persist its last accepted position even on disconnect.
     * @param profile connected profile
     * @throws IOException if saving the latest position fails
     */
    void leave(String profile) throws IOException {
        Participant participant = active.remove(profile);
        if (participant != null) {
            visits.leave(participant.visit());
            revision++;
            persistence.save(participant.player());
        }
    }

    /**
     * Advance confirmed positions and report changes worth broadcasting.
     * @param now monotonic time
     * @return whether the shared projection changed
     */
    boolean advance(long now) {
        boolean changed = false;
        for (Participant participant : active.values()) {
            Visit visit = participant.visit();
            var before = visit.location();
            changed |= !before.equals(visits.advance(visit, now));
        }
        if (changed) {
            revision++;
        }
        return changed;
    }

    /**
     * Apply one allowed intent for the connected visit.
     * @param profile connected profile
     * @param play command
     * @param request per-connection request number
     * @return decision and, for possession mutations, an authoritative receipt
     * @throws IOException if a possession change could not be saved
     */
    Account play(String profile, Play play, long request) throws IOException {
        Visit visit = active.get(profile).visit();
        var answer = account(request, "play");
        if ("move".equals(play.getAction())) {
            double x = play.getX();
            double y = play.getY();
            if (!(x >= 0 && x < zone.map().width() && y >= 0 && y < zone.map().height())) {
                return answer.setMessage("INVALID_TARGET").build();
            }
            return answer.setMessage(visits.requestMove(visit, new Cell((int) x, (int) y), Gait.WALK,
                    System.nanoTime()).name()).build();
        }
        Action action = switch (play.getAction()) {
            case "pickup" -> Action.PICKUP;
            case "equip" -> Action.EQUIP;
            default -> null;
        };
        if (action == null) {
            return answer.setMessage("UNKNOWN_ACTION").build();
        }
        UUID id;
        UUID piece;
        try {
            id = UUID.fromString(play.getActionId());
            piece = UUID.fromString(play.getItem());
        } catch (IllegalArgumentException invalid) {
            return answer.setMessage("INVALID_ID").build();
        }
        PossessionReceipt receipt = possession.submit(visit, new PossessionReceipt.Order(id, action, piece),
                Instant.now());
        revision++;
        return answer.setPlay(Play.newBuilder().setReceipt(InventoryResult.newBuilder()
                .setRequest(id.toString()).setAction(play.getAction()).setItem(piece.toString())
                .setRevision(receipt.revision()).setAtMs(receipt.decidedAt().toEpochMilli())
                .setMessage(receipt.result().name()))).build();
    }

    /**
     * Project full confirmed state for one participant. Only owners receive carried and equipped piece IDs.
     * @param profile connected profile
     * @return current frame for that profile
     */
    Account frame(String profile) {
        var map = zone.map();
        var own = active.get(profile).player().ownership();
        var frame = Play.newBuilder().setSequence(revision).setInventoryRevision(own.possessions().revision())
                .setInventoryChanged(true).setItemsChanged(true)
                .setTerrain(TerrainDelta.newBuilder().setExtent((map.width() - 1) | (map.height() - 1) << 15));
        for (var entry : active.entrySet()) {
            Participant participant = entry.getValue();
            var cell = participant.visit().location().cell();
            String name = entry.getKey();
            var actor = VisibleActor.newBuilder().setName(name).setReference(MeadowProtocol.PROFILES.indexOf(name) + 1L)
                    .setX(cell.x() + .5).setY(cell.y() + .5);
            participant.player().ownership().possessions().hands().forEach((hand, item) -> {
                actor.addSlots(EquipmentSlot.newBuilder().setSlot(hand.name())
                        .setItem(name.equals(profile) ? item.pieceId().toString() : item.kind().name()));
                actor.addEquipment(item.kind().name());
            });
            frame.addActors(actor);
        }
        own.possessions().carried().forEach(item -> {
            frame.addInventory(item.pieceId().toString());
            frame.addItems(VisibleItem.newBuilder().setId(item.pieceId().toString()).setType(item.kind().name()));
        });
        zone.findSites().forEach(site -> site.piece().ifPresent(
                item -> frame.addItems(ground(site.placement().position(), item))));
        zone.visibleDrops(active.get(profile).visit().playerId(), Instant.now()).forEach(drop -> frame.addItems(ground(drop.cell(), drop.piece())));
        return account(0, "frame").setPlay(frame).build();
    }

    /**
     * Encode one confirmed floor item.
     * @param cell ground position
     * @param piece identified item
     * @return public projection of the floor item
     */
    private VisibleItem ground(Cell cell, ItemPiece piece) {
        return VisibleItem.newBuilder().setId(piece.pieceId().toString()).setType(piece.kind().name())
                .setX(cell.x() + .5).setY(cell.y() + .5).build();
    }

    /**
     * Common reply header for the demo dialect.
     * @param request request number or zero for updates
     * @param operation response discriminator
     * @return versioned envelope builder
     */
    static Account.Builder account(long request, String operation) {
        return Account.newBuilder().setVersion(MeadowProtocol.VERSION).setRequest(request).setOperation(operation);
    }
    /**
     * Player snapshot and its currently admitted visit.
     * @param player live player
     * @param visit active visit on Fundwiese
     */
    private record Participant(Player player, Visit visit) { }
}
