package de.jadventure.application.world;

import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Possessions;

import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Stage the approved starter holdings for a newly confirmed class.
 *
 * <p>Load the class-specific gear and provisions through ordinary item templates, create independent pieces and bind
 * the starter equipment to the character. Preserve existing possessions and fill the initial hands only if they were
 * empty. {@link CareerService} owns the class choice and decides whether to commit this candidate.</p>
 */
final class StarterKits {
    /** Bundled starter armor is retained as bound pieces until the character equips the available slots. */
    private static final List<Gear> ARMOR = List.of(new Gear("starter-legs", false, 2), new Gear("starter-boots", false, 1));

    /** The registry has no runtime state. */
    private StarterKits() {
    }

    /**
     * Stage the complete confirmed starter set without displacing prior equipment.
     * @param persistence normal approved template loader
     * @param existing previously confirmed possessions
     * @param profession selected allowed class
     * @param owner canonical character address for starter equipment binding
     * @return staged new holdings with all original identities intact
     * @throws IOException if a starter template is unavailable
     * @throws IllegalArgumentException if the approved set cannot fit the character's inventory
     */
    static Possessions grant(Persistence persistence, Possessions existing, Profession profession, String owner)
            throws IOException {
        boolean initialHands = existing.hands().isEmpty();
        var next = existing;
        for (Gear definition : gear(profession)) {
            ItemTemplate template = persistence.load("item/" + definition.template());
            var piece = ItemPiece.starter(template, owner, definition.budget());
            next = next.receive(piece);
            if (initialHands && definition.initialHand()) {
                next = next.equip(piece.pieceId());
            }
        }
        int mana = switch (profession) {
            case WARRIOR, ROGUE -> 0;
            case PALADIN -> 2;
            case MAGE, PRIEST -> 3;
        };
        next = next.receive(provision(persistence, "starter-bread", 5));
        next = next.receive(provision(persistence, "starter-remedy", mana == 0 ? 3 : 4 - mana));
        if (mana > 0) {
            next = next.receive(provision(persistence, "starter-mana", mana));
        }
        if (profession == Profession.ROGUE) {
            next = next.receive(provision(persistence, "starter-arrows", 40));
            next = next.receive(provision(persistence, "starter-poison", 1));
        }
        return next.confirmStarterGifts();
    }

    /**
     * Resolve the equipment display labels from the same templates a confirmation will grant.
     * @param persistence normal approved template loader
     * @param profession proposed class
     * @return declared starter equipment, without creating or changing any holdings
     * @throws IOException if a starter template is unavailable
     */
    static List<String> equipment(Persistence persistence, Profession profession) throws IOException {
        List<String> labels = new ArrayList<>();
        for (Gear definition : gear(profession)) {
            ItemTemplate template = persistence.load("item/" + definition.template());
            labels.add(template.name());
        }
        return List.copyOf(labels);
    }

    /**
     * Resolve the single equipment definition shared by preview and class confirmation.
     * @param profession selected allowed class
     * @return approved gear and initial held items in grant order
     */
    private static List<Gear> gear(Profession profession) {
        List<Gear> gear = new ArrayList<>(ARMOR);
        boolean usesRobes = profession == Profession.MAGE || profession == Profession.PRIEST;
        gear.add(new Gear(usesRobes ? "starter-robe" : "starter-chest", false, 2));
        gear.addAll(switch (profession) {
            case WARRIOR -> List.of(new Gear("starter-sword", true, 4), new Gear("starter-shield", true, 3));
            case MAGE -> List.of(new Gear("starter-wand", true, 4));
            case PRIEST -> List.of(new Gear("starter-staff", true, 4));
            case ROGUE -> List.of(new Gear("starter-dagger", true, 3), new Gear("starter-side-dagger", false, 3),
                    new Gear("starter-bow", false, 4));
            case PALADIN -> List.of(new Gear("starter-mace", true, 4), new Gear("starter-shield", true, 3));
        });
        return List.copyOf(gear);
    }

    /**
     * Reserve a quantity from a registered starter provision.
     * @param persistence normal template loader
     * @param id approved provision key
     * @param quantity number of granted units
     * @return independent stack of the approved provision
     * @throws IOException if the template is unavailable
     */
    private static ItemPiece provision(Persistence persistence, String id, int quantity) throws IOException {
        ItemTemplate template = persistence.load("item/" + id);
        var piece = new ItemPiece(template);
        return piece.withQuantity(piece.pieceId(), BigInteger.valueOf(quantity));
    }

    /**
     * A checked reference and its authored starter value.
     * @param template reusable approved item key
     * @param initialHand whether it occupies a free hand on class selection
     * @param budget pinned starter attribute budget
     */
    private record Gear(String template, boolean initialHand, int budget) { }
}
