package org.jadv.client.trade;

import org.jadv.client.workspace.tools.ScrollableToolForm;
import java.util.ArrayList;
import java.util.List;
import static org.jadv.protocol.message.Game.WORKSHOP;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.session.VisitWorkshop;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Actor;

import static org.jadv.protocol.extension.Wizard.*;

/** Shows private smith offers, recipes, ingredient estimates and one explicit approval per unit. */
@RequiredArgsConstructor(access = AccessLevel.PUBLIC)
public final class WorkshopPanel extends ScrollableToolForm {
    /** Only the account visit may perform work. */
    private final AccountSession session;
    /** Local draft selection, independent of server preview. */
    private String recipe="white";
    /** One exact owned item, when required by the draft. */
    private String target="";
    /** Exact selected recipe edition or gem from a checked merchant menu. */
    private String option="";
    /** Client-side requested number of independently confirmed units. */
    private int units=1;

    /** Refresh the rows when feedback, approved data or the countdown changes.
     * @param now current monotonic time
     * @return whether the workspace needs repainting */
    public boolean update(long now) {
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
            if (preview.containsFields("itemLevel")) {
                next.add(detail("Itemlevel "+index(preview,"itemLevel")+" · Nutzbar "+index(preview,"usableItemLevel")));
                for (String field:List.of("itemReason","enchanterReason","wearerReason")) {
                    if (preview.containsFields(field) && !text(preview,field).isEmpty()) next.add(detail(text(preview,field)));
                }
                for (String field:List.of("oldEffects","newEffects")) {
                    if (!preview.containsFields(field)) continue;
                    var values=rows(preview,field).stream().map(row->effect(text(row,"key"))+" +"+text(row,"amount")).toList();
                    if (!values.isEmpty()) next.add(detail((field.equals("oldEffects")?"Bisher · ":"Vorschau · ")
                            +String.join(" · ",values)));
                }
            }
            boolean eligible=(!preview.containsFields("itemEligible") || VisitWorkshop.flag(preview,"itemEligible"))
                    && (!preview.containsFields("enchanterEligible") || VisitWorkshop.flag(preview,"enchanterEligible"));
            if (eligible) next.add(button("Einheit bestätigen","approve",text(preview,"key")+"/"+index(preview,"unit")));
            next.add(button("Vorschau verwerfen","discard",""));
            return show(next);
        }
        var view=session.world();
        if (view==null) return show(next);
        if (AccountConnection.smith(view)!=null) next.add(button("Dorfschmied ansprechen","talk-menu",""));
        if (work.dialogue()!=null) {
            next.add(detail(text(work.dialogue(),"message")));
            for (var offer:rows(work.dialogue(),"offers")) {
                next.add(button(text(offer,"label"),"talk",text(work.dialogue(),"ticket")+"/"+text(offer,"action")));
            }
        }
        if (AccountConnection.smith(view)!=null) next.add(button("Werkstatt laden","menu",""));
        for (var actor:view.frame().actors()) {
            if (actor.serviceRole()!=Actor.ServiceRole.MERCHANT || actor.reference()<=0) continue;
            String reference=Long.toString(actor.reference());
            if (VisitWorkshop.merchant(view,reference)!=null)
                next.add(button("Werkstatt bei "+actor.name(),"merchant",reference));
        }
        var menu=work.menu();
        if (menu==null) return show(next);
        next.add(detail(text(menu,"message")));
        String station=text(menu,"station");
        if (VisitWorkshop.flag(menu,"busy")) return show(next);
        if (menu.containsFields("enchantments")) {
            authored(next,menu,station);
            return show(next);
        }
        if (!VisitWorkshop.flag(menu,"trained")) {
            next.add(button("Grundkurs beginnen","train",station));
            history(next,menu);
            return show(next);
        }
        if (!VisitWorkshop.flag(menu,"studied")) next.add(button("Anleitung lesen","study",station));
        for (var material:WORKSHOP.sites()) next.add(button(material.label()+" sammeln","gather",station+"/"+material.material()));
        for (var option:WORKSHOP.recipes()) {
            if (newPiece(option.key()) && !VisitWorkshop.flag(menu,"studied")) continue;
            next.add(button(option.label()+(recipe.equals(option.key())?" · ausgewählt":""),"recipe",option.key()));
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

    /** @param key registered equipment stat @return visible label in a confirmed effect comparison */
    private static String effect(String key) {
        return switch (key) {
            case "strength" -> "Kraft";
            case "dexterity" -> "Geschicklichkeit";
            case "constitution" -> "Konstitution";
            case "intellect" -> "Intelligenz";
            case "wisdom" -> "Weisheit";
            case "charisma" -> "Charisma";
            case "damagePerSecond" -> "Schaden pro Sekunde";
            case "armor" -> "Rüstung";
            case "health" -> "Leben";
            case "regeneration" -> "Regeneration";
            case "criticalChance" -> "Kritische Trefferchance";
            case "blockChance" -> "Blockchance";
            case "cooldownReduction" -> "Abklingzeitverkürzung";
            case "ability" -> "Fähigkeitswert";
            default -> "Wirkung";
        };
    }

    /** @param next private visible rows @param menu approved merchant workshop @param station original service ID */
    private void authored(List<Row> next,com.google.protobuf.Struct menu,String station) {
        next.add(button("Zusatz verzaubern","recipe","applyAddon"));
        next.add(button("Edelstein einsetzen","recipe","insertGem"));
        next.add(button("Edelstein entnehmen","recipe","removeGem"));
        if (!VisitWorkshop.AUTHORED.contains(recipe)) return;
        var targets=rows(menu,"targets");
        for (var item:targets) {
            String id=text(item,"id");
            next.add(button(text(item,"label")+(id.equals(target)?" · ausgewählt":""),"target",id));
        }
        boolean enchant=recipe.equals("applyAddon");
        var options=rows(menu,enchant?"enchantments":"gems");
        for (var row:options) {
            String id=text(row,"id");
            next.add(button(text(row,enchant?"name":"label")+(id.equals(option)?" · ausgewählt":""),"option",id));
        }
        if (targets.stream().anyMatch(row->target.equals(text(row,"id")))
                && options.stream().anyMatch(row->option.equals(text(row,"id"))))
            next.add(button("Vorschau prüfen","authored-preview",station));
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
    @Override protected void activate(Control control) {
        String key=control.key();
        switch (control.action()) {
            case "recipe" -> { recipe=key; target=""; option=""; }
            case "target" -> target=key;
            case "option" -> option=key;
            case "merchant" -> { target=option=""; recipe="applyAddon"; session.workshop(data("mode","menu","reference",key)); }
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
            case "authored-preview" -> session.workshop(data("action","workshop","mode","preview","station",key,
                    "recipe",recipe,"item",target,recipe.equals("applyAddon")?"enchantment":"gem",option,"total",1));
            default -> session.workshop(data("mode",control.action()));
        }
    }

    /** Remove all private controls when the visit is withdrawn. */
    public void withdraw() {
        blur();
        show(List.of());
        target="";
        option="";
        units=1;
    }

    /** Check whether this recipe creates a piece without a target.
     * @param recipe stable operation
     * @return whether it is one of the new-sword recipes */
    private static boolean newPiece(String recipe) { return WORKSHOP.creates(recipe); }
}
