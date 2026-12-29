package org.jadv.client.inventory;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.number;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;

/** Pure presentation of an optional, already authorized item comparison. */
public record ItemComparisonView(Text summary,List<Text> details) {
    static final Color BETTER=new Color(0x82e0a1), WARNING=new Color(0xff8383);
    private static final Map<String,String> EFFECTS=Map.ofEntries(
            Map.entry("strength","Kraft"),Map.entry("dexterity","Geschicklichkeit"),Map.entry("constitution","Konstitution"),
            Map.entry("intellect","Intelligenz"),Map.entry("wisdom","Weisheit"),Map.entry("charisma","Charisma"),
            Map.entry("damagePerSecond","Schaden pro Sekunde"),Map.entry("armor","Rüstung"),Map.entry("life","Leben"),
            Map.entry("regeneration","Regeneration"),Map.entry("crit","Kritische Treffer"),Map.entry("criticalChance","Kritische Treffer"),
            Map.entry("block","Blockchance"),Map.entry("blockChance","Blockchance"),Map.entry("cooldown","Abklingzeit"),
            Map.entry("cooldownReduction","Abklingzeit"),Map.entry("socket","Sockel"),
            Map.entry("ability","Fähigkeit"),Map.entry("requirementReduction","Erleichterte Anforderung"));
    private static final Map<String,String> SLOTS=Map.ofEntries(
            Map.entry("main","Haupthand"),Map.entry("off","Nebenhand"),Map.entry("left","Linker Ring"),
            Map.entry("right","Rechter Ring"),Map.entry("legs","Beine"),Map.entry("chest","Brust"),
            Map.entry("head","Kopf"),Map.entry("feet","Stiefel"),Map.entry("boots","Stiefel"),Map.entry("back","Rücken"),
            Map.entry("ammo","Munition"),Map.entry("bag1","Tasche 1"),Map.entry("bag2","Tasche 2"),
            Map.entry("bag3","Tasche 3"),Map.entry("bag4","Tasche 4"));

    /** Colour is for the judgement only. Existing quality presentation stays separate. */
    public record Text(String label,Color ink) {}

    public static ItemComparisonView read(Struct row) {
        var value=row.getFieldsMap().get("comparison");
        if (value==null || !value.hasStructValue()) return null;
        try {
            return decode(value.getStructValue());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static ItemComparisonView decode(Struct fields) {
        String category=text(fields,"category");
        String reason=text(fields,"reason");
        if (!category.equals("EQUIPMENT")) {
            String label=switch (category) {
                case "QUEST" -> "Queststück";
                case "CONSUMABLE" -> reason.isEmpty()?"Verwendbar":reason;
                default -> "";
            };
            return label.isEmpty()?null:new ItemComparisonView(new Text(label,reason.isEmpty()?null:WARNING),List.of());
        }
        int base=index(fields,"baseLevel");
        int total=index(fields,"itemLevel");
        int usable=index(fields,"usableLevel");
        int sign=sign(fields);
        String levels="Itemlevel "+total+(total==usable?"":" · nutzbar "+usable);
        String prefix=sign>0?"+  ":sign<0?"−  ":"";
        Color colour=sign>0?BETTER:sign<0 || !reason.isEmpty()?WARNING:null;
        var summary=new Text(prefix+levels+(reason.isEmpty()?"":" · "+reason),colour);
        var details=new ArrayList<Text>();
        if (base!=total) details.add(new Text("Grundstufe "+base+" · Volles Potenzial "+total,null));
        if (fields.containsFields("durability") && fields.containsFields("maximumDurability")) {
            int current=index(fields,"durability"),maximum=index(fields,"maximumDurability");
            String repair=current<maximum?" · repariert "+maximum+" / "+maximum:"";
            details.add(new Text("Haltbarkeit "+current+" / "+maximum+repair,current<maximum?WARNING:null));
        }
        if (fields.getFieldsOrDefault("dormant",Value.getDefaultInstance()).getBoolValue()) {
            String dormant=fields.containsFields("dormantReason")?text(fields,"dormantReason"):"Zusatz ruht für diese Figur.";
            details.add(new Text(dormant,WARNING));
        }
        if (fields.containsFields("requirements")) for (var requirement:rows(fields,"requirements")) {
            int current=index(requirement,"current"),needed=index(requirement,"needed");
            details.add(new Text(text(requirement,"label")+" · "+current+" / "+needed,current>=needed?BETTER:WARNING));
        }
        for (var change:rows(fields,"changes")) describe(change,details);
        return new ItemComparisonView(summary,List.copyOf(details));
    }

    private static int sign(Struct fields) {
        if (!fields.containsFields("improvement")) return 0;
        double sign=number(fields,"improvement");
        if (sign!=-1 && sign!=0 && sign!=1) throw new IllegalArgumentException("Vergleichszeichen");
        return (int)sign;
    }

    private static void describe(Struct change,List<Text> target) {
        String key=text(change,"slot");
        String label=SLOTS.getOrDefault(key,key.equals("main+off") || key.equals("both")?"Beide Hände":"Ausrüstungsplatz");
        var removed=change.getFieldsOrDefault("displaced",Value.getDefaultInstance()).getListValue();
        target.add(new Text(label+(removed.getValuesCount()==0?"":" · ersetzt "+removed.getValuesCount()+" Stück"),null));
        if (change.containsFields("removed")) for (var entry:rows(change,"removed")) {
            String slot=text(entry,"slot");
            target.add(new Text(SLOTS.getOrDefault(slot,"Ausrüstungsplatz")+" · "+text(entry,"name"),null));
        }
        var before=change.getFieldsOrThrow("before").getStructValue().getFieldsMap();
        var after=change.getFieldsOrThrow("after").getStructValue().getFieldsMap();
        var delta=change.getFieldsOrThrow("delta").getStructValue().getFieldsMap();
        var repaired=change.getFieldsOrThrow("repaired").getStructValue().getFieldsMap();
        var potential=change.getFieldsOrDefault("potential",Value.getDefaultInstance()).getStructValue().getFieldsMap();
        var keys=new TreeSet<>(before.keySet());
        keys.addAll(after.keySet());
        keys.addAll(delta.keySet());
        keys.addAll(repaired.keySet());
        keys.addAll(potential.keySet());
        for (var effect:keys) {
            BigDecimal old=amount(before,effect),next=amount(after,effect),diff=amount(delta,effect);
            String repairedValue=repaired.containsKey(effect) && amount(repaired,effect).compareTo(next)!=0
                    ?" · repariert "+format(amount(repaired,effect)):"";
            String potentialValue=potential.containsKey(effect) && amount(potential,effect).compareTo(next)!=0
                    ?" · Potenzial "+format(amount(potential,effect)):"";
            String difference=diff.signum()==0?"":" ("+(diff.signum()>0?"+":"")+format(diff)+")";
            String effectLabel=EFFECTS.getOrDefault(effect,"Wirkung");
            target.add(new Text(effectLabel+" · "+format(old)+" → "+format(next)+difference+repairedValue+potentialValue,
                    diff.signum()>0?BETTER:diff.signum()<0?WARNING:null));
        }
    }

    private static BigDecimal amount(Map<String,Value> values,String key) {
        var value=values.get(key);
        return value==null?BigDecimal.ZERO:new BigDecimal(value.getStringValue());
    }

    private static String format(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
}
