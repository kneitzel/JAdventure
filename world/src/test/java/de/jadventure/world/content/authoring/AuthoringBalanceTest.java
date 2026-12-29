package de.jadventure.world.content.authoring;

import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.junit.jupiter.api.Assertions.*;

class AuthoringBalanceTest {
    @Test
    void keepsLocksAndExactTotalsIncludingZeroWeightAndImpossibleEdits() {
        var original=new LinkedHashMap<String,BigDecimal>();
        original.put("health",new BigDecimal("30"));
        original.put("damage",new BigDecimal("20.125"));
        original.put("speed",new BigDecimal("40"));
        original.put("behavior",new BigDecimal("9.875"));
        original.put("unused",BigDecimal.ZERO);
        var next=AuthoringBalance.redistribute(original,Set.of("damage"),"health",new BigDecimal("31.01"));
        assertEquals(0,AuthoringBalance.sum(next.values()).compareTo(BigDecimal.valueOf(100)));
        assertSame(original.get("damage"),next.get("damage"));
        assertEquals(BigDecimal.ZERO,next.get("unused"));
        assertEquals(new BigDecimal("30"),original.get("health"));
        assertThrows(IllegalArgumentException.class,()->AuthoringBalance.redistribute(original,Set.of("damage"),"health",new BigDecimal("90")));
        assertThrows(IllegalArgumentException.class,()->AuthoringBalance.redistribute(original,Set.of("health"),"health",BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class,()->AuthoringBalance.redistribute(original,
                Set.of("damage","speed","behavior","unused"),"health",BigDecimal.ONE));
        var zero=AuthoringBalance.redistribute(new LinkedHashMap<>(Map.of("a",BigDecimal.valueOf(100),
                "b",BigDecimal.ZERO,"c",BigDecimal.ZERO)),Set.of(),"a",BigDecimal.valueOf(51));
        assertEquals(new BigDecimal("24.5"),zero.get("b"));
        assertEquals(zero.get("b"),zero.get("c"));
    }

    @Test
    void usesRealClassMappingsAndBindsTheStockArtifactToTheSameDraft(@TempDir Path temp) throws Exception {
        Path source=Path.of("../content/JAdventure");
        var project=WorldProject.read(source);
        var documents=WorldDocuments.open(source).copyTo(temp.resolve("world"));
        var budget=documents.definitions().stream().filter(entry->entry.kind()==WorldProject.Kind.BALANCING).findFirst().orElseThrow();
        assertTrue(documents.field(budget.id(),"/items/blockPointsPerBudgetUnit",WorldProject.JSON.getNodeFactory().numberNode(new BigDecimal(".30"))));
        var current=ContentGraph.check(WorldProject.fromDefinitions(documents.definitions()));
        var baseline=ContentGraph.check(project);
        var fixed=new ItemBudget.Origin(UUID.randomUUID(),1,ItemBudget.Slot.SHIELD,BigDecimal.valueOf(40),
                Map.of("primaryAttribute",BigDecimal.valueOf(20),"blockChance",BigDecimal.valueOf(20)));
        var classes=AuthoringBalance.effects(baseline.itemBudget(),current.itemBudget(),fixed);
        assertEquals(Set.of(Gear.Profession.values()),classes.stream().map(AuthoringBalance.Effects::profession).collect(java.util.stream.Collectors.toSet()));
        for (var entry:classes) {
            assertEquals(0,entry.before().get("blockChance").compareTo(BigDecimal.valueOf(5)));
            assertEquals(0,entry.after().get("blockChance").compareTo(BigDecimal.valueOf(6)));
        }
        var mage=classes.stream().filter(entry->entry.profession()==Gear.Profession.MAGE).findFirst().orElseThrow();
        var priest=classes.stream().filter(entry->entry.profession()==Gear.Profession.PRIEST).findFirst().orElseThrow();
        assertEquals(0,mage.after().get("intellect").compareTo(BigDecimal.TEN));
        assertEquals(0,priest.after().get("wisdom").compareTo(BigDecimal.TEN));

        String stamp=AuthoringBalance.projectStamp(documents.definitions());
        assertNotEquals(stamp,AuthoringBalance.projectStamp(project.definitions()));
        documents.save();
        assertEquals(stamp,AuthoringBalance.projectStamp(documents.definitions()));
        String base="a".repeat(64);
        Path output=temp.resolve("export");
        ContentPackage.export(documents.root(),output,base,Set.of(),Map.of());
        var candidate=ContentPackage.snapshot(output,Map.of());
        assertEquals(stamp,AuthoringBalance.projectStamp(candidate));
        var world=candidate.edition().world();
        var rows=new ArrayList<com.google.protobuf.Struct>();
        for (String place:List.of("WORN","STORAGE","CARRIED","SOCKET","GROUND","CLAIM","BUYBACK"))
            rows.add(data("kind","stock","place",place,"rated","2","missing","1","changed","1","private","excluded"));
        for (var profession:Gear.Profession.values()) rows.add(data("kind","class","class",profession.name(),"changed","1"));
        rows.add(data("kind","reference","effect","blockChance","points","20","before","5","after","6"));
        Path report=temp.resolve("stock.json");
        var exported=AuthoringBalance.stock(world,stamp,base,candidate.edition().fingerprint(),rows);
        Files.write(report,WorldProject.JSON.writeValueAsBytes(exported));
        var result=AuthoringBalance.readStock(report,world,stamp);
        assertEquals(exported,result);
        assertEquals(13,result.path("rows").size());
        assertFalse(result.toString().contains("private"));
        assertThrows(java.io.IOException.class,()->AuthoringBalance.readStock(report,UUID.randomUUID(),stamp));
        assertThrows(java.io.IOException.class,()->AuthoringBalance.readStock(report,world,"f".repeat(64)));
        assertThrows(java.io.IOException.class,()->AuthoringBalance.stock(world,stamp,base,candidate.edition().fingerprint(),rows.subList(1,13)));
        assertTrue(AuthoringBalance.stock(world,stamp,base,candidate.edition().fingerprint(),List.of()).path("rows").isEmpty());
    }
}
