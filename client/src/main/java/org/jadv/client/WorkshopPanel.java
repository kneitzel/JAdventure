package org.jadv.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import static org.jadv.protocol.Wizard.*;

/** Shows private smith offers, recipes, ingredient estimates and one explicit approval per unit. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class WorkshopPanel extends TradeForm {
    /** Labelled recipe and target choices in the normal work order. */
    private static final List<Map.Entry<String,String>> RECIPES=List.of(Map.entry("white","Weißes Kurzschwert"),
            Map.entry("green","Grünes Kurzschwert"),Map.entry("enchant","Verzaubern"),
            Map.entry("repair","Reparieren"),Map.entry("salvage","Verwerten"));
    /** Separate material choices in the normal gathering order. */
    private static final List<Map.Entry<String,String>> MATERIALS=List.of(Map.entry("ore","Erz"),
            Map.entry("wood","Holz"),Map.entry("crystal","Kristall"),Map.entry("herb","Kraut"));
    /** Only the account visit may perform work. */
    private final AccountSession session;
    /** Local draft selection, independent of server preview. */
    private String recipe="white";
    /** One exact owned item, when required by the draft. */
    private String target="";
    /** Client-side requested number of independently confirmed units. */
    private int units=1;

    /** Refresh the rows when feedback, approved data or the countdown changes.
     * @param now current monotonic time
     * @return whether the workspace needs repainting */
    boolean update(long now) {
        var work=session.workshop();
        if (work==null) return show(List.of());
        var next=new ArrayList<Row>();
        next.add(detail(work.status()));
        if (work.busy()) return show(next);
        if (work.receipt()!=null) {
            next.add(button("Abschluss prüfen","receipt",""));
            return show(next);
        }
        if (work.working()) {
            next.add(detail("Auftrag läuft · "+work.seconds(now)+" s"));
            next.add(button("Abbrechen","cancel",""));
            return show(next);
        }
        var preview=work.preview();
        if (preview!=null) {
            next.add(detail(text(preview,"message")));
            next.add(button("Einheit bestätigen","approve",text(preview,"key")+"/"+index(preview,"unit")));
            next.add(button("Vorschau verwerfen","discard",""));
            return show(next);
        }
        next.add(button("Dorfschmied ansprechen","talk-menu",""));
        if (work.dialogue()!=null) {
            next.add(detail(text(work.dialogue(),"message")));
            for (var offer:rows(work.dialogue(),"offers")) {
                next.add(button(text(offer,"label"),"talk",text(work.dialogue(),"ticket")+"/"+text(offer,"action")));
            }
        }
        next.add(button("Werkstatt laden","menu",""));
        var menu=work.menu();
        if (menu==null) return show(next);
        next.add(detail(text(menu,"message")));
        String station=text(menu,"station");
        if (VisitWorkshop.flag(menu,"busy")) return show(next);
        if (!VisitWorkshop.flag(menu,"trained")) {
            next.add(button("Grundkurs beginnen","train",station));
            history(next,menu);
            return show(next);
        }
        if (!VisitWorkshop.flag(menu,"studied")) next.add(button("Anleitung lesen","study",station));
        for (var material:MATERIALS) next.add(button(material.getValue()+" sammeln","gather",station+"/"+material.getKey()));
        for (var option:RECIPES) {
            if (newPiece(option.getKey()) && !VisitWorkshop.flag(menu,"studied")) continue;
            next.add(button(option.getValue()+(recipe.equals(option.getKey())?" · ausgewählt":""),"recipe",option.getKey()));
        }
        if (newPiece(recipe)) {
            if (units>1) next.add(button("− Eine Einheit","units","-1"));
            next.add(detail("Einheiten · "+units));
            if (units<100) next.add(button("+ Eine Einheit","units","1"));
            if (VisitWorkshop.flag(menu,"studied")) next.add(button("Einheit vorbereiten","preview",station));
        } else {
            for (var item:rows(menu,"targets")) {
                String id=text(item,"id");
                next.add(button(text(item,"label")+(id.equals(target)?" · ausgewählt":""),"target",id));
            }
            if (rows(menu,"targets").stream().anyMatch(row -> target.equals(text(row,"id"))))
                next.add(button("Einheit vorbereiten","preview",station));
        }
        history(next,menu);
        return show(next);
    }

    /** Append verified job and forge results with separate captions.
     * @param target current rows
     * @param menu approved private snapshot */
    private static void history(List<Row> target,com.google.protobuf.Struct menu) {
        for (String field:List.of("jobHistory","forgeHistory")) {
            var entries=rows(menu,field);
            if (entries.isEmpty()) continue;
            target.add(detail(field.equals("jobHistory")?"Letzte Berufsschritte":"Letzte Schmiedeeinheiten"));
            for (var entry:entries) target.add(detail(text(entry,"line")));
        }
    }

    /** Dispatch a still visible tool command with its original opaque key.
     * @param control exact selected button */
    @Override void activate(Control control) {
        String key=control.key();
        switch (control.action()) {
            case "recipe" -> { recipe=key; target=""; }
            case "target" -> target=key;
            case "units" -> units=Math.clamp(units+Integer.parseInt(key),1,100);
            case "talk" -> {
                var choice=key.split("/",2);
                session.workshop(data("mode","talk-choice","ticket",choice[0],"action",choice[1]));
            }
            case "approve" -> {
                var order=key.split("/",2);
                session.workshop(data("action","workshop","mode","start","key",order[0],"unit",Integer.parseInt(order[1])));
            }
            case "train", "study" -> session.workshop(data("action","occupation","mode",control.action(),"station",key,
                    "type",control.action().equals("train")?"":"shortsword"));
            case "gather" -> {
                var choice=key.split("/",2);
                session.workshop(data("action","occupation","mode","start","station",choice[0],"type",choice[1]));
            }
            case "preview" -> session.workshop(data("action","workshop","mode","preview","station",key,
                    "recipe",recipe,"item",newPiece(recipe)?"":target,"total",newPiece(recipe)?units:1));
            default -> session.workshop(data("mode",control.action()));
        }
    }

    /** Remove all private controls when the visit is withdrawn. */
    void withdraw() {
        blur();
        show(List.of());
        target="";
        units=1;
    }

    /** Check whether this recipe creates a piece without a target.
     * @param recipe stable operation
     * @return whether it is one of the new-sword recipes */
    private static boolean newPiece(String recipe) { return recipe.equals("white") || recipe.equals("green"); }
}
