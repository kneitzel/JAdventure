package org.jadv.client.inventory;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.extension.Wizard.data;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the shared client presentation of authoritative comparisons. */
final class ItemComparisonViewTest {
    @Test @Tag("JADV-196") void keepsDormantPotentialSeparateFromTheUsableJudgement() {
        var change=data("slot","main").toBuilder()
                .putFields("before",effect("10")).putFields("after",effect("10"))
                .putFields("delta",effect("0")).putFields("repaired",effect("12"))
                .putFields("potential",effect("15")).build();
        var comparison=data("category","EQUIPMENT","baseLevel",20,"itemLevel",21,"usableLevel",20,
                "dormant",true,"dormantReason","Zusatz ruht.","reason","","improvement",0,"changes",List.of(change));
        var row=data("label","Klinge").toBuilder().putFields("comparison",Value.newBuilder().setStructValue(comparison).build()).build();
        var view=ItemComparisonView.read(row);
        assertEquals("Itemlevel 21 · nutzbar 20",view.summary().label());
        assertNull(view.summary().ink());
        assertTrue(view.details().contains(new ItemComparisonView.Text("Zusatz ruht.",ItemComparisonView.WARNING)));
        assertTrue(view.details().stream().anyMatch(line->line.label().equals("Kraft · 10 → 10 · repariert 12 · Potenzial 15")));
        assertNull(ItemComparisonView.read(data("label","Unbewertete Ware")));
    }

    private static Value effect(String amount) {
        Struct field=data("strength",amount);
        return Value.newBuilder().setStructValue(field).build();
    }
}
