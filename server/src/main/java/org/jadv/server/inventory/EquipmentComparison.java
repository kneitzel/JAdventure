package org.jadv.server.inventory;

import com.google.protobuf.ListValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.jadv.protocol.extension.Wizard.data;

/** A comparison of an already authorized piece against only the receiving character's equipment. */
public final class EquipmentComparison {
    private EquipmentComparison() {}

    /** Serialize the common display projection without copying any item or template record. */
    static Struct project(Gear.Comparison comparison) {
        var result=data("category",comparison.category(),"baseLevel",comparison.baseLevel(),
                "itemLevel",comparison.itemLevel(),"usableLevel",comparison.usableLevel(),"reason",comparison.reason(),
                "dormant",comparison.dormant(),"preferredSlot",comparison.preferredSlot(),
                "changes",comparison.changes().stream().map(EquipmentComparison::change).toList()).toBuilder();
        if (comparison.improvement()!=null)
            result.putFields("improvement",Value.newBuilder().setNumberValue(comparison.improvement()).build());
        return result.build();
    }

    /** Add optional current-view details, keeping established fields and historical replies independent. */
    public static Struct display(Struct row,Gear.Wearer wearer,ItemInstance item,ItemInstance gem,
                          Collection<ItemInstance> possessions,ItemBudget budget) {
        return wearer==null?row:attach(row,Gear.compare(wearer,item,gem,possessions,budget),wearer,item,possessions);
    }

    /** Mark a finding whose identity and quantity belong to the quest, rather than ordinary equipment. */
    public static Struct quest(Struct row) {
        return attach(row,new Gear.Comparison("QUEST",0,0,0,null,"",false,List.of(),""));
    }

    static Struct attach(Struct row,Gear.Comparison comparison) {
        return attach(row,project(comparison));
    }

    /** Add approved requirement evidence and display labels for the reader's displaced equipment. */
    public static Struct attach(Struct row,Gear.Comparison comparison,Gear.Wearer wearer,ItemInstance item,
                         Collection<ItemInstance> possessions) {
        var fields=project(comparison);
        if (!comparison.category().equals("EQUIPMENT")) return attach(row,fields);
        var requirements=new ArrayList<Struct>();
        requirements.add(data("label","Mindeststufe","current",wearer.level(),"needed",Gear.minimumLevel(item)));
        var state=item.craft();
        if (state!=null && state.upgradeBase()!=null && state.upgradeBase().primary()>0)
            requirements.add(data("label","Hauptattribut","current",wearer.primary(),"needed",state.upgradeBase().primary()));
        var byId=new HashMap<String,ItemInstance>();
        for (var piece:possessions) if (piece.equipped()) byId.put(piece.id(),piece);
        var changes=comparison.changes().stream().map(change->{
            var removed=new ArrayList<Struct>();
            for (String id:change.displaced()) {
                var piece=byId.get(id);
                if (piece==null) continue;
                String label=piece.craft()==null?org.jadv.protocol.message.Game.ACCOUNT_TYPES.get(piece.typeId()).name():piece.craft().name();
                for (String slot:Gear.slots(piece)) removed.add(data("slot",slot,"name",label));
            }
            return change(change).toBuilder().putAllFields(data("removed",removed).getFieldsMap()).build();
        }).toList();
        var builder=fields.toBuilder().putAllFields(data("changes",changes,"requirements",requirements).getFieldsMap());
        if (state!=null && state.maximum()>0)
            builder.putAllFields(data("durability",state.durability(),"maximumDurability",state.maximum()).getFieldsMap());
        if (comparison.dormant() && state!=null && state.additional()!=null) {
            var recipe=state.additional();
            String explanation=recipe.label()+" ruht · Trägerstufe "+wearer.level()+" / "+recipe.wearerLevel()
                    +" · Hauptattribut "+wearer.primary()+" / "+recipe.primary();
            builder.putFields("dormantReason",Value.newBuilder().setStringValue(explanation).build());
        }
        return attach(row,builder.build());
    }

    private static Struct attach(Struct row,Struct comparison) {
        return row.toBuilder().putFields("comparison",Value.newBuilder().setStructValue(comparison).build()).build();
    }

    /** Use only the requesting owner's stock for displaced IDs and before/after totals. */
    public static List<ItemInstance> owned(ItemStock stock,UUID hero) {
        String owner=hero.toString();
        return stock.pieces().values().stream().filter(item->owner.equals(item.owner())).toList();
    }

    /** A socket component has the same owner as its authorized parent. */
    static ItemInstance gem(Collection<ItemInstance> possessions,ItemInstance item) {
        String place="gem:"+item.id();
        return possessions.stream().filter(piece->place.equals(piece.place())).findFirst().orElse(null);
    }

    private static Struct change(Gear.Change change) {
        var displaced=ListValue.newBuilder();
        change.displaced().forEach(id->displaced.addValues(Value.newBuilder().setStringValue(id).build()));
        return data("slot",change.slot()).toBuilder()
                .putFields("displaced",Value.newBuilder().setListValue(displaced).build())
                .putFields("before",effects(change.before())).putFields("after",effects(change.after()))
                .putFields("delta",effects(change.delta())).putFields("repaired",effects(change.repaired()))
                .putFields("potential",effects(change.potential())).build();
    }

    /** Order approved effect keys and retain exact numeric precision for display. */
    private static Value effects(Map<String,BigDecimal> values) {
        var result=Struct.newBuilder();
        values.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(effect->
                result.putFields(effect.getKey(),Value.newBuilder().setStringValue(effect.getValue().toPlainString()).build()));
        return Value.newBuilder().setStructValue(result).build();
    }
}
