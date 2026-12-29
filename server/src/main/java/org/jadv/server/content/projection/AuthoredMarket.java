package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemUpgrades;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.facade.Party;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.server.trade.business.Prices;

/** Checked settlement counters, physical offer prototypes and ordinary prices. */
public final class AuthoredMarket {
    private static final Set<String> FIXED_STOCK=Set.of("dagger","sword","mace","wand","staff","bow","greatsword","shield",
            "arrow","bread","potion","mana");
    private static final Set<String> SUPPLIES=Set.of("arrow","bread","potion","mana");
    private static final long DEFAULT_BUYBACK=3_600_000;
    private static final BigDecimal SETTLEMENT_DISCOUNT=new BigDecimal("0.95");

    /** @param type runtime catalogue identity
     * @param level optional authored equipment level, zero for materials or supplies
     * @param name display name when the piece has an authored equipment state */
    private record Product(String type,int level,String name) {
        static Product of(ItemInstance piece) {
            if (piece.craft()==null) return new Product(piece.typeId(),0,"");
            return new Product(piece.typeId(),Gear.itemLevel(piece),piece.craft().name());
        }
    }

    /** @param id stable offer key within its merchant
     * @param type runtime product kind
     * @param name released author label
     * @param level positive equipment level, or zero for supplies
     * @param units quantity per priced bundle
     * @param price exact ordinary undiscounted price in copper
     * @param quality physical quality used when issuing equipment
     * @param origin validated permanent distribution, absent for legacy definitions
     * @param binding first ownership restriction event
     * @param upgradeBase original requirements, sockets and intrinsic enchantments */
    public record ProductOffer(String id,String type,String name,int level,int units,BigDecimal price,Craft.Quality quality,
                        ItemBudget.Origin origin,Craft.Trigger binding,ItemUpgrades.Base upgradeBase) {
        /** @return lowest offered price, using the best reachable reputation discount */
        long minimumAsk() { return price(true); }

        /** @param discounted whether the buyer currently earns the settlement discount @return price per bundle */
        public long price(boolean discounted) {
            var amount=discounted?price.multiply(SETTLEMENT_DISCOUNT):price;
            return amount.setScale(0,RoundingMode.CEILING).longValueExact();
        }

        /** @param visitor recipient
         * @param edition current inventory catalogue
         * @return detached example used by both the comparison and actual booked goods */
        public ItemInstance piece(UUID visitor,long edition) {
            if (level==0) return new ItemInstance(UUID.randomUUID().toString(),type,null,null,visitor.toString(),false,
                    new Packing.Lot(edition,units,"standard"));
            var craft=new Craft.State(name,quality,level,0,100,100,-1,Craft.Clock.REAL,0,
                    new Craft.Binding(binding,Craft.Target.CHARACTER,binding==Craft.Trigger.ACQUIRE?visitor:null),
                    null,Map.of(),null,level,origin);
            if (upgradeBase!=null) craft=craft.withUpgradeBase(upgradeBase);
            return new ItemInstance(UUID.randomUUID().toString(),type,null,null,visitor.toString(),false).crafted(craft);
        }
    }

    /** @param key stable counter independent of incarnation, file path and current pricing
     * @param offers finite catalogue of unlimited offers
     * @param buybackMillis personal escrow duration
     * @param resale released reference bids for ordinary material or equipment
     * @param enchantments additional recipes available at this vendor
     * @param budget immutable release profile for comparisons */
    public record Merchant(String key,List<ProductOffer> offers,long buybackMillis,Map<Product,Long> resale,
                    Map<UUID,ItemUpgrades.Recipe> enchantments,ItemBudget budget) {
        /** @param item owned candidate settled from the current ledger @return individual bid or -1 on refusal */
        public long bid(ItemInstance item) {
            if (item.typeId().equals("arrow")) return -1;
            long base=resale.getOrDefault(Product.of(item),1L);
            var craft=item.craft();
            if (craft==null) return base;
            return Prices.STANDARD.unit(new Prices.Quote(Prices.Side.BUY,base,craft.durability(),craft.maximum(),List.of(),1,Long.MAX_VALUE));
        }
    }

    /** @param merchant checked effective shop
     * @param service exact living incarnation
     * @param reference original personal observation reference
     * @param wearer detached class and level for personal equipment comparisons */
    public record Visit(Merchant merchant,Party.ServiceContact service,long reference,Gear.Wearer wearer) {}

    /** @param level stable runtime area @param placement stable authored service key */
    private record Location(String level,String placement) {}

    /** @param merchants checked shops keyed by concrete authored location */
    public record Projection(Map<Location,Merchant> merchants) {
        public Merchant merchant(String level,String placement) { return merchants.get(new Location(level,placement)); }
    }

    /** Check every merchant-linked definition and permit the established market when there is no authored vendor.
     * @param project checked world definitions
     * @param graph effective values and inherited ordered lists
     * @param locale default author language
     * @param problems activation diagnostics
     * @return immutable shop projection */
    static Projection read(WorldProject project,ContentGraph graph,String locale,Set<String> problems) {
        var resale=new HashMap<Product,Long>();
        for (var definition:project.definitions()) if (definition.kind()==WorldProject.Kind.ITEMS) {
            var fields=graph.effective(definition.id()).values();
            if (!fields.path("sellCopper").canConvertToLong() || !fields.path("tradable").asBoolean(true)) continue;
            String type=fields.path("type").asText();
            if (!Game.ACCOUNT_TYPES.containsKey(type)) continue;
            int level=Game.ACCOUNT_TYPES.get(type).slots().isEmpty()?0:marketLevel(fields,graph.itemAppraisal(definition.id()));
            String name=level==0?"":fields.path("name").path(locale).asText();
            resale.merge(new Product(type,level,name),fields.path("sellCopper").longValue(),Math::min);
        }
        var bids=Map.copyOf(resale);
        var shops=new HashMap<Location,Merchant>();
        for (var level:project.definitions()) if (level.kind()==WorldProject.Kind.LEVELS) {
            for (var placement:graph.effective(level.id()).values().path("services")) {
                if (!placement.has("vendor")) continue;
                String key=placement.path("key").asText();
                try {
                    var vendor=project.resolve(WorldProject.Kind.VENDORS,placement.path("vendor").asText()).definition();
                    if (vendor==null) throw new IllegalArgumentException("Händlerdefinition fehlt.");
                    var values=graph.effective(vendor.id()).values();
                    if (!"TRADABLE".equals(values.path("buy").asText())) continue;
                    var npc=graph.placement(level.id(),key).orElseThrow(()->new IllegalArgumentException("Händlerplatz fehlt.")).values();
                    if (!"MERCHANT".equals(npc.path("role").asText())) throw new IllegalArgumentException("Händlerrolle fehlt.");
                    if (!values.path("unlimited").asBoolean()) throw new IllegalArgumentException("Unbegrenzter Vorrat fehlt.");
                    var offers=new ArrayList<ProductOffer>();
                    var keys=new java.util.HashSet<String>();
                    for (var order:values.path("orders")) {
                        var offer=offer(project,graph,order,locale);
                        if (!keys.add(offer.id)) throw new IllegalArgumentException("Doppeltes Angebot.");
                        if (!offer.type.equals("arrow") && offer.binding()!=Craft.Trigger.ACQUIRE) {
                            var product=new Product(offer.type,offer.level,offer.level==0?"":offer.name);
                            Prices.validate(List.of(Math.multiplyExact(bids.getOrDefault(product,1L),offer.units)),List.of(offer.minimumAsk()));
                        }
                        offers.add(offer);
                    }
                    if (offers.isEmpty()) throw new IllegalArgumentException("Keine Waren für den Händler.");
                    long window=values.has("buybackSeconds")?values.path("buybackSeconds").decimalValue()
                            .movePointRight(3).longValueExact():DEFAULT_BUYBACK;
                    if (window<=0) throw new IllegalArgumentException("Rückkauffrist fehlt.");
                    var enchantments=new LinkedHashMap<UUID,ItemUpgrades.Recipe>();
                    for (var link:values.path("enchantments")) {
                        var resolved=project.resolve(WorldProject.Kind.ENCHANTMENTS,link.textValue()).definition();
                        var recipe=resolved==null?null:graph.itemUpgrade(resolved.id());
                        if (recipe==null || enchantments.putIfAbsent(recipe.id(),recipe)!=null)
                            throw new IllegalArgumentException("Zusatzrezept fehlt oder ist doppelt: "+link.asText());
                    }
                    String identity="merchant/"+UUID.nameUUIDFromBytes((level.id()+"/"+key).getBytes(StandardCharsets.UTF_8));
                    shops.put(new Location("authored-"+level.id(),key),new Merchant(identity,List.copyOf(offers),window,bids,java.util.Collections.unmodifiableMap(enchantments),
                            graph.itemBudget()));
                } catch (IllegalArgumentException | ArithmeticException invalid) {
                    problems.add(level.path()+" services."+key+".vendor: "+invalid.getMessage());
                }
            }
        }
        return new Projection(Map.copyOf(shops));
    }

    private static ProductOffer offer(WorldProject project,ContentGraph graph,JsonNode order,String locale) {
        boolean budget=switch (order.path("pricing").asText()) {
            case "FIXED" -> false;
            case "BUDGET" -> true;
            default -> throw new IllegalArgumentException("Unbekannte Preisregel.");
        };
        var item=project.resolve(WorldProject.Kind.ITEMS,order.path("item").asText()).definition();
        if (item==null) throw new IllegalArgumentException("Handelsgegenstand fehlt.");
        var fields=graph.effective(item.id()).values();
        String type=fields.path("type").asText();
        String name=fields.path("name").path(locale).asText();
        var appraisal=graph.itemAppraisal(item.id());
        var upgradeBase=graph.itemUpgradeBase(item.id());
        int level=SUPPLIES.contains(type)?0:marketLevel(fields,appraisal);
        int units=order.has("units")?order.path("units").asInt():1;
        if (name.isBlank() || name.length()>128 || units<1)
            throw new IllegalArgumentException("Nicht unterstütztes Angebot: "+item.path());
        String id="offer/"+item.id();
        if (budget) return budgetOffer(id,type,name,level,units,graph.itemBudget(),appraisal,upgradeBase,fields,order);
        var copper=order.path("copper");
        if (!FIXED_STOCK.contains(type) || units>Packing.stackLimit(type) || !copper.isIntegralNumber()
                || !copper.canConvertToLong() || copper.longValue()<1
                || !SUPPLIES.contains(type) && (units!=1 || level<1 || level>10 || !"GRAY".equals(fields.path("quality").asText())))
            throw new IllegalArgumentException("Nicht unterstütztes Angebot: "+item.path());
        return new ProductOffer(id,type,name,level,units,copper.decimalValue(),Craft.Quality.POOR,
                appraisal==null?null:appraisal.origin(),Craft.Trigger.EQUIP,upgradeBase);
    }

    /** Fixed merchant templates already accept schema-valid whole numbers written as decimals. */
    private static int marketLevel(JsonNode fields,ItemBudget.Appraisal appraisal) {
        if (appraisal!=null) return appraisal.level();
        var level=fields.path("itemLevel");
        return level.isNumber() && level.canConvertToExactIntegral() && level.canConvertToInt()?level.intValue():0;
    }

    /** Check the modeled price before the offer can reach a buyer or a receipt. */
    private static ProductOffer budgetOffer(String id,String type,String name,int level,int units,ItemBudget budget,
                                            ItemBudget.Appraisal appraisal,ItemUpgrades.Base upgradeBase,JsonNode fields,JsonNode order) {
        var registered=Game.ACCOUNT_TYPES.get(type);
        if (appraisal==null || appraisal.origin()==null || budget==null || registered==null || registered.slots().isEmpty()
                || Packing.stackable(type) || level<1 || units!=1 || order.has("copper"))
            throw new IllegalArgumentException("BUDGET benötigt bewertete Ausrüstung ohne Festpreis.");
        var price=budget.price(type,appraisal.origin())
                .orElseThrow(()->new IllegalArgumentException("Budgetpreis fehlt: "+type));
        var quality=AuthoredStartup.itemQuality(fields.path("quality").asText());
        var binding=Craft.Trigger.EQUIP;
        if (fields.has("tradable")) binding=fields.get("tradable").booleanValue()?Craft.Trigger.NEVER:Craft.Trigger.ACQUIRE;
        var offer=new ProductOffer(id,type,name,level,units,price,quality,appraisal.origin(),binding,upgradeBase);
        offer.price(false);
        return offer;
    }
}
