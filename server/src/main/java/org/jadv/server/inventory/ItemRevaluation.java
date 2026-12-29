package org.jadv.server.inventory;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemUpgrades;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import org.jadv.protocol.message.Game;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.trade.Buyback;

import static org.jadv.protocol.extension.Wizard.data;

/** Read-only compatibility check and aggregate preview for existing individual equipment. */
public final class ItemRevaluation {
    /** Fixed allocation used in the operator's reference example. */
    private static final BigDecimal REFERENCE=BigDecimal.valueOf(20);
    /** Batch size for database cursors that support streaming. */
    private static final int FETCH=256;

    /** Location assigned by the durable source, independent of the piece's former place. */
    private enum Place {
        /** On an owner's equipment. */ WORN,
        /** In an owner's bank. */ STORAGE,
        /** In a carried inventory. */ CARRIED,
        /** In a socket held in the main ledger. */ SOCKET,
        /** On the ground. */ GROUND,
        /** Within the open personal claim window. */ CLAIM,
        /** Within the private buyback window. */ BUYBACK
    }

    /** Number of distinct equipment pieces in each durable location. */
    private static final class Counts {
        /** Number of existing equipment pieces with a published allocation. */
        long rated;
        /** Number of existing equipment pieces without saved allocation. */
        long missing;
        /** Number with a changed effect for at least one class or an allowed future price change. */
        long changed;
    }

    /** Holds only aggregate counters for this single read, never owner or piece identities. */
    private final EnumMap<Place,Counts> places=new EnumMap<>(Place.class);
    /** Number of pieces with changed direct effects per class, independent of current equip eligibility. */
    private final EnumMap<Gear.Profession,Long> classes=new EnumMap<>(Gear.Profession.class);
    /** Profile effective at the time of this read. */
    private final ItemBudget before;
    /** Proposed profile for the common start. */
    private final ItemBudget after;

    /** @param before prior profile @param after proposed profile */
    private ItemRevaluation(ItemBudget before,ItemBudget after) {
        this.before=before;
        this.after=after;
        for (var place:Place.values()) places.put(place,new Counts());
        for (var profession:Gear.Profession.values()) classes.put(profession,0L);
    }

    /** Read the current storage rows and check their compatibility before a profile can take effect.
     * @param connection authoritative world transaction
     * @param before effective valuation, null for a legacy world
     * @param after proposed valuation, null for a legacy world
     * @return bounded anonymous counts and a reproducible reference, empty for an unchanged valuation
     * @throws SQLException if a durable source cannot be read
     * @throws IllegalArgumentException if the new profile cannot value an existing allocation */
    public static List<Struct> inspect(Connection connection,ItemBudget before,ItemBudget after) throws SQLException {
        if (before==null ? after==null : !before.revalues(after)) return List.of();
        var result=new ItemRevaluation(before,after);
        result.read(connection,System.currentTimeMillis());
        return result.rows();
    }

    /** Read all three sources in a single statement snapshot so a concurrent transfer is counted once.
     * @param connection current transaction @param now real expiry clock
     * @throws SQLException if one of the durable sources cannot be read */
    private void read(Connection connection,long now) throws SQLException {
        try (var sql=connection.prepareStatement("""
                SELECT CASE WHEN l.equipped THEN 'WORN' WHEN l.owner_id IS NULL THEN 'GROUND'
                            WHEN p.place_key='bank' THEN 'STORAGE' WHEN p.place_key LIKE 'gem:%' THEN 'SOCKET'
                            ELSE 'CARRIED' END,b.template,c.attributes
                FROM game_world.item_location l JOIN game_world.binding b ON b.id=l.id
                LEFT JOIN game_world.item_craft c ON c.id=l.id LEFT JOIN game_world.item_place p ON p.id=l.id
                UNION ALL
                SELECT 'CLAIM',NULL,pending.body FROM game_world.claim pending
                LEFT JOIN game_world.milestone_claim earned ON earned.piece=pending.piece
                LEFT JOIN game_world.milestone_play clock ON clock.hero_id=earned.hero_id
                WHERE (earned.piece IS NULL AND (pending.expires=0 OR pending.expires>?))
                    OR (earned.piece IS NOT NULL AND earned.play_until>clock.elapsed_ms)
                UNION ALL
                SELECT 'BUYBACK',NULL,content FROM game_world.buyback WHERE until_ms>?
                """)) {
            sql.setFetchSize(FETCH);
            sql.setLong(1,now);
            sql.setLong(2,now);
            try (var rows=sql.executeQuery()) {
                while (rows.next()) {
                    var place=Place.valueOf(rows.getString(1));
                    var body=rows.getString(3);
                    switch (place) {
                        case CLAIM -> {
                            var piece=CatalogStore.decode(body,ItemInstance.class);
                            add(place,piece.typeId(),piece.craft());
                        }
                        case BUYBACK -> escrow(CatalogStore.decode(body,Buyback.Entry.class));
                        default -> add(place,rows.getString(2),body==null?null:CatalogStore.decode(body,Craft.State.class));
                    }
                }
            }
        }
    }

    /** @param entry exact detached equipment and its enclosed socket piece */
    private void escrow(Buyback.Entry entry) {
        var piece=entry.piece();
        add(Place.BUYBACK,piece.typeId(),piece.craft());
        for (var attachment:entry.attachments()) {
            var child=attachment.piece();
            add(Place.SOCKET,child.typeId(),child.craft());
        }
    }

    /** @param place durable source of this exact piece @param type canonical trade type
     * @param state this individual's saved craft record, with its own permanent addition
     * @throws IllegalArgumentException if the proposed profile cannot evaluate the fixed points */
    private void add(Place place,String type,Craft.State state) {
        if (state==null) {
            var template=Game.ACCOUNT_TYPES.get(type);
            if (template==null || template.slots().isEmpty()) return;
        }
        var counts=places.get(place);
        if (state==null || state.origin()==null) {
            counts.missing++;
            return;
        }
        counts.rated++;
        try {
            if (after==null) throw new IllegalArgumentException("Bewertungsprofil fehlt.");
            boolean changed=!price(before,type,state).equals(price(after,type,state));
            for (var profession:Gear.Profession.values()) {
                var proposed=ItemUpgrades.values(after,state,null,profession,true);
                var old=ItemUpgrades.values(before,state,null,profession,true);
                if (!proposed.equals(old)) {
                    changed=true;
                    classes.merge(profession,1L,Long::sum);
                }
            }
            if (changed) counts.changed++;
        } catch (IllegalArgumentException incompatible) {
            throw new IllegalArgumentException("Vorhandene Punktverteilung im Bereich "+place
                    +" ist mit den Bewertungsfaktoren nicht auswertbar.",incompatible);
        }
    }

    /** @param profile one valuation @param type canonical trade type @param state the individual's stored craft
     * @return prospective budget value of the individual and its permanent addition
     *         independently of a socket component and of any original payment */
    private static Optional<BigDecimal> price(ItemBudget profile,String type,Craft.State state) {
        return profile==null?Optional.empty():profile.price(type,ItemUpgrades.totalBudget(state,null))
                .map(BigDecimal::stripTrailingZeros);
    }

    /** @return aggregate rows with no inventory, owner, claim, receipt or item identifiers */
    private List<Struct> rows() {
        var rows=new ArrayList<Struct>();
        for (var entry:places.entrySet()) {
            var counts=entry.getValue();
            rows.add(data("kind","stock","place",entry.getKey().name(),"rated",Long.toString(counts.rated),
                    "missing",Long.toString(counts.missing),"changed",Long.toString(counts.changed)));
        }
        for (var entry:classes.entrySet()) rows.add(data("kind","class","class",entry.getKey().name(),
                "changed",Long.toString(entry.getValue())));
        rows.add(data("kind","reference","effect","blockChance","points",REFERENCE.toPlainString(),
                "before",block(before),"after",block(after)));
        return List.copyOf(rows);
    }

    /** @param profile valuation being described @return rated percentage points, or empty when unavailable */
    private static String block(ItemBudget profile) {
        return profile==null?"":profile.reference("blockChance",REFERENCE).map(BigDecimal::stripTrailingZeros)
                .map(BigDecimal::toPlainString).orElse("");
    }
}
