package de.jadventure.business.world.trade;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent finite stock and private buyback grants for one registered merchant placement.
 *
 * <p>The address identifies the merchant's exact registered placement and area. Its rates,
 * finite stock and buyback entries supply the inputs to a validated cart. Stage the next
 * stock revision with {@link #next(List, List)}, then commit it with the other affected
 * trade snapshots. Buyback entries retain the original piece and its expiry for the owner.</p>
 */
@Getter
@Accessors(fluent = true)
public final class Market extends GameObject {
    /** Exact zone or instance offering this stock. */
    @ManualAttributes("area")
    private final AreaId area;
    /** Authored NPC placement serving this market. */
    @StoredAttribute("placement")
    private final String placement;
    /** Fixed tariffs by canonical item template. */
    @ManualAttributes("rates")
    private final Map<String, Rate> rates;
    /** Optional directed entry, exclusion and category rules for the current visitor. */
    @ManualAttributes("visitorRules")
    private final Optional<TradeRules> visitorRules;
    /** Individual public pieces, shared by all eligible buyers. */
    @ManualAttributes("stock")
    private final List<ItemPiece> stock;
    /** Individual pieces held for their respective sellers. */
    @ManualAttributes("buybacks")
    private final List<Buyback> buybacks;
    /** Confirmed stock version used in cart preconditions and the atomic store. */
    @ManualAttributes("snapshotVersion")
    private final long version;

    /**
     * Register a market and its initial finite stock.
     * @param name stable market ID
     * @param area area containing the merchant
     * @param placement authored merchant placement ID
     * @param rates tariff rules
     * @param stock initial pieces
     * @throws IllegalArgumentException if the identity, version or stock is invalid
     * @throws IllegalStateException if the tariffs contain duplicate templates
     */
    public Market(String name, AreaId area, String placement, List<Rate> rates, List<ItemPiece> stock) {
        this(name, area, placement, rates, stock, Optional.empty());
    }

    /**
     * Register a market with an optional directed rule set for its ordinary prices.
     * @param name stable market ID
     * @param area area containing the merchant
     * @param placement authored merchant placement ID
     * @param rates baseline tariff rules
     * @param stock initial pieces
     * @param visitorRules optional conditions and category prices for this merchant
     */
    public Market(String name, AreaId area, String placement, List<Rate> rates, List<ItemPiece> stock,
                  Optional<TradeRules> visitorRules) {
        this(name, area, placement, rates, stock, List.of(), visitorRules, 0);
    }

    /**
     * Restore a market, including unsold stock and private unexpired or expired grants.
     * @param attributes snapshot from the normal persistence adapter
     * @param placement saved placement value
     * @throws IllegalArgumentException if the saved market attributes or stock are invalid
     * @throws IllegalStateException if the saved tariffs contain duplicate templates
     * @throws ArithmeticException if a saved amount or version is out of range
     * @throws DateTimeParseException if a buyback deadline is invalid
     */
    @RestoreConstructor
    Market(Attributes attributes, String placement) {
        this(attributes.require("name", String.class), new AreaId(attributes.require("area", String.class)),
                placement, attributes.map().requireList("rates",
                AttributeMap.class).stream().map(Rate::read).toList(), attributes.objects("stock",
                ItemPiece.class), attributes.map().requireList("buybacks", AttributeMap.class).stream()
                .map(row -> Buyback.read(attributes, row)).toList(), readRules(attributes), attributes.map().snapshotVersion());
    }

    /**
     * Validate persisted or staged market values before publication.
     * @param name stable market ID
     * @param area owning area
     * @param placement configured NPC placement
     * @param rates unique tariffs
     * @param stock ordinary pieces
     * @param buybacks private pieces
     * @param visitorRules optional directed entry and tariff rules
     * @param version store version
     */
    private Market(String name, AreaId area, String placement, List<Rate> rates, List<ItemPiece> stock,
                   List<Buyback> buybacks, Optional<TradeRules> visitorRules, long version) {
        super(name);
        if (!name.matches("[a-z0-9][a-z0-9_-]*") || !placement.matches("[a-z0-9][a-z0-9_-]*") || version < 0) {
            throw new IllegalArgumentException("Invalid market identity or version");
        }
        this.area = Objects.requireNonNull(area);
        this.placement = placement;
        this.rates = rates.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(Rate::template, rate -> rate));
        this.visitorRules = Objects.requireNonNull(visitorRules, "visitor rules");
        this.visitorRules.ifPresent(rules -> rules.validate(this.rates));
        this.stock = List.copyOf(stock);
        this.buybacks = List.copyOf(buybacks);
        this.version = version;
        Set<UUID> identities = new HashSet<>();
        if (stock.stream().anyMatch(piece -> piece.starter() != null || !identities.add(piece.pieceId())
                || !this.rates.containsKey(piece.templateId()))
                || buybacks.stream().anyMatch(row -> row.piece().starter() != null || !identities.add(row.piece().pieceId()))) {
            throw new IllegalArgumentException("Invalid or duplicate market piece");
        }
    }

    /**
     * Restore directed pricing, preserving merchant behavior for older snapshots.
     * @param attributes saved market fields
     * @return the authored rules if present
     */
    private static Optional<TradeRules> readRules(Attributes attributes) {
        return attributes.map().values().containsKey("visitorRules")
                ? Optional.of(TradeRules.read(attributes.require("visitorRules", AttributeMap.class)))
                : Optional.empty();
    }

    /** @return address of this stock and its configured placement */
    public String id() {
        return "market/" + name();
    }

    /**
     * Stage this market after one complete cart.
     * @param nextStock resulting public stock
     * @param nextBuybacks resulting private buyback grants
     * @return detached market snapshot at the next version
     * @throws IllegalArgumentException if staged stock or buyback pieces are invalid
     * @throws ArithmeticException if the market version overflows
     */
    public Market next(List<ItemPiece> nextStock, List<Buyback> nextBuybacks) {
        return new Market(name(), area, placement, List.copyOf(rates.values()), nextStock, nextBuybacks, visitorRules,
                Math.incrementExact(version));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("area", area.value());
        attributes.put("rates", rates.values().stream().sorted(java.util.Comparator.comparing(Rate::template))
                .map(Rate::attributes).toList());
        visitorRules.ifPresent(rules -> attributes.put("visitorRules", rules.attributes()));
        attributes.put("stock", stock.stream().map(ItemPiece::attributes).toList());
        attributes.put("buybacks", buybacks.stream().map(Buyback::attributes).toList());
        if (version > 0) {
            attributes.put(AttributeMap.SNAPSHOT_VERSION, version);
        }
    }

    /**
     * Per-unit tariff for a specific template. Zero is a valid free price and minus one disables a direction.
     * @param template canonical template key
     * @param buying amount the customer pays per unit, or minus one if the shop withholds the piece
     * @param selling amount the customer receives per unit, or minus one if the shop refuses this item
     */
    public record Rate(String template, long buying, long selling) {
        /** Check pricing and exclude profitable buying and selling loops at the same market. */
        public Rate {
            ItemTemplate.requireId(template);
            if (buying < -1 || selling < -1 || buying >= 0 && selling > buying) {
                throw new IllegalArgumentException("Invalid or inverted market tariff");
            }
        }

        /**
         * Decode an exact tariff.
         * @param row saved tariff attributes
         * @return validated pricing rule
         */
        static Rate read(AttributeMap row) {
            return new Rate(row.require("template", String.class), row.require("buying", BigInteger.class).longValueExact(),
                    row.require("selling", BigInteger.class).longValueExact());
        }

        /** @return persistence attributes of this rate */
        AttributeMap attributes() {
            return new AttributeMap(Map.of("template", template, "buying", buying, "selling", selling));
        }
    }

    /**
     * Exact piece and initial proceeds privately reserved for its seller.
     * @param owner canonical player address
     * @param piece original sold piece
     * @param price exactly what the seller received
     * @param until first instant at which this grant can no longer be used
     */
    public record Buyback(String owner, ItemPiece piece, long price, Instant until) {
        /** Validate the saved commitment. */
        public Buyback {
            if (owner.isBlank() || price < 0 || piece == null || until == null) {
                throw new IllegalArgumentException("Invalid private buyback grant");
            }
        }

        /**
         * Restore the exact piece under the normal embedded attribute resolver.
         * @param attributes owning market restoration context
         * @param row embedded grant
         * @return restored grant
         */
        private static Buyback read(Attributes attributes, AttributeMap row) {
            return new Buyback(row.require("owner", String.class),
                    attributes.resolver().restore(row.require("piece", AttributeMap.class), ItemPiece.class),
                    row.require("price", BigInteger.class).longValueExact(), Instant.parse(row.require("until", String.class)));
        }

        /** @return durable attributes of this private grant */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("owner", owner, "piece", piece.attributes(), "price", price, "until", until.toString()));
        }
    }
}
