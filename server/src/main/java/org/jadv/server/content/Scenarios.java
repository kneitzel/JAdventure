package org.jadv.server.content;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Gear;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.model.Vocation;
import de.jadventure.world.inventory.Craft;
import org.jadv.server.quest.Conversations;
import org.jadv.server.quest.Quests;
import org.jadv.server.reward.model.Loot;

import static org.jadv.protocol.extension.Wizard.*;

/** Connected, declarative village scenario. Field names are stable across package versions.
 * @param values merged scenario settings by field name */
public record Scenarios(Map<String,String> values) {
    /** First approved family for each class. */
    public static final Map<String,String> DEFAULTS=Map.ofEntries(
            Map.entry("quest.shared","true"),Map.entry("quest.copper","75"),Map.entry("quest.threshold","1"),
            Map.entry("dialogue.speaker","farmer"),Map.entry("dialogue.letter","smith"),Map.entry("dialogue.help","mill"),
            Map.entry("faction.dorf","2"),Map.entry("trade.special","mana"),Map.entry("trade.price","24"),
            Map.entry("recipe.material","60"),Map.entry("recipe.resale","40"),Map.entry("recipe.recovery","30"),
            Map.entry("skill.family","Feuerball"),Map.entry("skill.class","mage"),Map.entry("encounter.boss","dragon"),
            Map.entry("loot.chances","0,0,500000,350000,140000,10000"),
            Map.entry("class.warrior","sword"),Map.entry("class.mage","wand"),Map.entry("class.priest","staff"),
            Map.entry("class.rogue","dagger"),Map.entry("class.paladin","mace"));

    /** Fully validated copies only. */
    public Scenarios {
        values=Map.copyOf(values);
        if (!values.keySet().equals(DEFAULTS.keySet())) throw new IllegalArgumentException("Paketfelder");
        check(values,"quest.shared",List.of("true","false"));
        range(values,"quest.copper",0,10000);
        range(values,"quest.threshold",1,1);
        check(values,"dialogue.speaker",List.of("farmer"));
        for (String id:List.of("dialogue.letter","dialogue.help"))
            check(values,id,List.of("smith","mill"));
        if (values.get("dialogue.letter").equals(values.get("dialogue.help")))
            throw new IllegalArgumentException("dialogue.help · fehlendes Ende");
        range(values,"faction.dorf",0,3);
        check(values,"trade.special",List.of("mana","poison"));
        int price=range(values,"trade.price",1,10000);
        if (Math.ceilDiv(price*95,100)<12) throw new IllegalArgumentException("trade.price · Gewinn");
        int cost=range(values,"recipe.material",1,100000);
        int resale=range(values,"recipe.resale",0,100000);
        int recovery=range(values,"recipe.recovery",0,100000);
        try { Craft.cycle(cost,resale,recovery,false); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("recipe."+(resale>cost?"resale":"recovery")+" · Gewinn"); }
        check(values,"skill.class",List.of("mage","priest","paladin"));
        var family=Map.of("mage","Feuerball","priest","Grundheilung","paladin","Handauflegen");
        check(values,"skill.family",List.of(family.get(values.get("skill.class"))));
        check(values,"encounter.boss",List.of("dragon"));
        table(values);
    }

    /** @param v field map
     * @param key exact path
     * @param allowed valid dependencies */
    private static void check(Map<String,String> v,String key,List<String> allowed) {
        if (!allowed.contains(v.get(key))) throw new IllegalArgumentException(key+" · erwartet "+allowed);
    }

    /** @param v field map
     * @param key exact path
     * @param min lower bound
     * @param max upper bound
     * @return checked value */
    private static int range(Map<String,String> v,String key,int min,int max) {
        try {
            int value=Integer.parseInt(v.get(key));
            if (value>=min && value<=max) return value;
        } catch (NumberFormatException ignored) { /* Report the field instead of the input. */ }
        throw new IllegalArgumentException(key+" · "+min+" bis "+max);
    }

    /** @param v validated references
     * @return shared combat table with every quality represented */
    public static Loot.Table table(Map<String,String> v) {
        var series=new ArrayList<Loot.Option>();
        for (var role:Vocation.HUMAN) {
            String key="class."+role.key();
            String weapon=v.get(key);
            var template=org.jadv.protocol.message.Game.ACCOUNT_TYPES.get(weapon);
            if (template==null || !List.of("sword","wand","staff","dagger","mace","bow").contains(weapon)
                    || !Gear.permits(Gear.Profession.valueOf(role.family()),weapon))
                throw new IllegalArgumentException(key+" · Ausrüstung für "+role.name());
            series.add(Loot.series(weapon,weapon,template.name()));
        }
        try {
            var weights=Arrays.stream(v.get("loot.chances").split(",",-1)).map(Integer::parseInt).toList();
            return new Loot.Table(weights,series);
        } catch (IllegalArgumentException ex) { throw new IllegalArgumentException("loot.chances · sechs Millionstelwerte"); }
    }

    /** @param edition intended release
     * @return exact quest including both paths */
    public Quests.Definition farm(int edition) {
        var initial=Conversations.farm();
        var phases=new HashMap<>(initial.stages());
        phases.put("farmer",new Quests.Phase("Sprich mit dem Bauern",Map.of(),0,
                Map.of("letter",values.get("dialogue.letter"),"help",values.get("dialogue.help"))));
        return new Quests.Definition(initial.id(),edition,initial.title(),initial.first(),phases,
                Integer.parseInt(values.get("quest.copper")),false);
    }

    /** @param input form submission
     * @return replacement draft */
    public static Scenarios parse(Struct input) {
        var proposed=new HashMap<String,String>();
        for (var row:rows(input,"rules")) if (proposed.put(text(row,"id"),text(row,"value"))!=null)
            throw new IllegalArgumentException("Doppeltes Feld");
        return new Scenarios(proposed);
    }
}
