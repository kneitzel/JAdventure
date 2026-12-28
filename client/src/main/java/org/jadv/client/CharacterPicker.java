package org.jadv.client;

import java.awt.Color;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jadv.client.Outfit.Region;
import org.jadv.client.Outfit.Style;
import org.jadv.protocol.BodyForm;
import org.jadv.protocol.Hero;
import org.jadv.protocol.ItemGrade;
import org.jadv.protocol.Race;
import org.jadv.protocol.Roster;
import org.jadv.protocol.Vocation;

import static org.jadv.client.AccountForm.*;

/** Local inspection never changes the confirmed server selection or sends a world action. */
final class CharacterPicker {
    /** Include the 3D viewport and its local controls. */
    static final int WIDTH = 1000;
    /** States in the reviewed human model. */
    enum Clip {
        /** Standing still. */ IDLE,
        /** Slow gait. */ WALK,
        /** Fast gait. */ RUN,
        /** Offensive pose. */ ATTACK,
        /** Defensive pose. */ BLOCK;

        /** Resolve the locale-independent model key.
         * @return key in the model mapping
         */
        String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** All controls scoped to the current preview. */
    static final List<AccountForm> PREVIEW = List.of(COLOR, BODY, GAIT, POSE, REGION, STYLE, SUIT, GEAR);
    /** Try-on combinations independent of any character's possessions. */
    @lombok.RequiredArgsConstructor
    private enum Sample {
        /** No pieces. */ EMPTY("Ohne Ausrüstung", Set.of()),
        /** Main hand only. */ SWORD("Schwert", Set.of(Gear.Type.SWORD)),
        /** Off hand only. */ SHIELD("Schild", Set.of(Gear.Type.SHIELD)),
        /** Independent hands. */ PAIR("Schwert + Schild", Set.of(Gear.Type.SWORD, Gear.Type.SHIELD)),
        /** Both hands on one grip. */ GREAT("Zweihänder", Set.of(Gear.Type.GREATSWORD)),
        /** Body protection. */ CHEST("Brustpanzer", Set.of(Gear.Type.CHEST)),
        /** Leg protection. */ LEGS("Beinpanzer", Set.of(Gear.Type.LEGS)),
        /** Both armour regions. */ FULL("Rüstung + Klinge", Set.of(Gear.Type.GREATSWORD, Gear.Type.CHEST, Gear.Type.LEGS)),
        /** New one-handed knife. */ DAGGER("Dolch", Set.of(Gear.Type.DAGGER)),
        /** New one-handed mace. */ MACE("Streitkolben", Set.of(Gear.Type.MACE)),
        /** Bow held in both hands. */ BOW("Kurzbogen", Set.of(Gear.Type.BOW)),
        /** Long two-handed staff. */ STAFF("Stab", Set.of(Gear.Type.STAFF)),
        /** Short one-handed wand. */ WAND("Zauberstab", Set.of(Gear.Type.WAND)),
        /** Additional back layer and footwear. */ TRAVEL("Reisemantel + Stiefel", Set.of(Gear.Type.TRAVEL_COAT, Gear.Type.BOOTS)),
        /** Additional chest garment and footwear. */ ROBE("Robe + Stiefel", Set.of(Gear.Type.ROBE, Gear.Type.BOOTS));
        /** Picker caption. */
        final String label;
        /** Local type identifiers. */
        final Set<Gear.Type> types;
    }

    /** Motion cycle from the idle stance. */
    private static final List<Clip> GAITS = List.of(Clip.IDLE, Clip.WALK, Clip.RUN);
    /** Pose cycle from the idle stance. */
    private static final List<Clip> POSES = List.of(Clip.IDLE, Clip.ATTACK, Clip.BLOCK);
    /** Approved catalogue at the last successful refresh. */
    private final Roster roster;
    /** Optional exact identity returned by the deletion challenge. */
    private final Hero deletion;
    /** Playable forms whose models are supported by this client. */
    private final List<BodyForm> forms;
    /** Current form in the local draft. */
    private int shape;
    /** Currently inspected index, separate from the server selection. */
    private int index;
    /** Showing the creation form instead of a stored character. */
    private boolean creating;
    /** A classless character can confirm a class on admission. */
    private boolean training;
    /** Local class to request on explicit creation. */
    private int job;
    /** Editable part of the selected appearance. */
    private Region region = Region.CHEST;
    /** Demonstration equipment. */
    private Sample sample = Sample.EMPTY;
    /** Current independent material assignments. */
    private Outfit outfit = Outfit.BASE;
    /** Temporary tunic choice. */
    private int dye;
    /** Temporary silhouette. */
    private int build;
    /** Selected base grade in this local equipment comparison. */
    private ItemGrade grade = ItemGrade.COMMON;
    /** Current preview animation. */
    private Clip motion = Clip.IDLE;

    /** Start with the authorised selection or the first available entry.
     * @param roster fresh account list
     * @param deletion optional prepared deletion
     * @param retry previous class retained only after a rejected creation
     */
    CharacterPicker(Roster roster, Hero deletion, Vocation retry) {
        this(roster, deletion, retry, null);
    }

    /** Restore the form and class after a server rejection.
     * @param roster fresh account list
     * @param deletion optional prepared deletion
     * @param retry previous class
     * @param retryForm previous appearance
     */
    CharacterPicker(Roster roster, Hero deletion, Vocation retry, BodyForm retryForm) {
        this.roster = roster;
        this.deletion = deletion;
        forms = Arrays.stream(BodyForm.values())
                .filter(form -> roster.races().stream().anyMatch(form::available)).toList();
        for (int i = 0; i < roster.heroes().size(); i++) {
            if (roster.heroes().get(i).id().equals(roster.selected())) index = i;
        }
        if (retry != null && canCreate() && Vocation.HUMAN.contains(retry)) {
            creating = true;
            job = Vocation.HUMAN.indexOf(retry);
            shape = Math.max(0, forms.indexOf(retryForm == null ? BodyForm.HUMAN_MALE : retryForm));
        }
    }

    /** Inspect a single character without transferring control.
     * @return current list entry or null on creation, confirmation or empty list
     */
    Hero hero() {
        return creating || deletion != null || roster.heroes().isEmpty() ? null : roster.heroes().get(index);
    }

    /** Check local eligibility before enabling the creation form.
     * @return whether the catalogue and capacity permit creation
     */
    private boolean canCreate() {
        return deletion == null && !forms.isEmpty() && roster.heroes().size() < roster.limit();
    }

    /** Resolve the official class entry for display or creation.
     * @return chosen class or null for a legacy or unknown class
     */
    Vocation vocation() {
        if (creating || training) return Vocation.HUMAN.get(job);
        var hero = hero();
        return hero == null ? null : Vocation.HUMAN.stream()
                .filter(v -> v.key().equals(hero.vocation())).findFirst().orElse(null);
    }

    /** Determine whether a preview can be shown.
     * @return true for an authorised model
     */
    boolean visible() {
        return creating || hero() != null && forms.contains(hero().form()) && hero().race().equals(hero().form().race());
    }

    /** @return the selected draft or stored body form, with legacy preview fallback */
    BodyForm form() {
        if (creating) return forms.get(shape);
        return hero() == null ? BodyForm.HUMAN_MALE : hero().form();
    }

    /** @return displayed form's published statistics */
    private Race race() {
        return roster.races().stream().filter(form()::available).findFirst().orElseThrow();
    }

    /** Generate only actions valid for the observed list.
     * @return the ordered controls and escape action
     */
    Screen screen() {
        if (deletion != null) return new Screen("Figur löschen", KEEP, List.of(KEEP, DELETE));
        var controls = new ArrayList<AccountForm>();
        if (creating) {
            controls.addAll(List.of(PUBLIC_NAME, CLASS, FORM, CREATE, DISCARD));
        } else if (training) {
            controls.addAll(List.of(CLASS, ADOPT, DISCARD));
        } else {
            if (hero() != null) {
                if (roster.heroes().size() > 1) controls.addAll(List.of(PREVIOUS, FORWARD));
                if (visible()) {
                    if (!hero().id().equals(roster.selected())) controls.add(CHOOSE);
                    else if (hero().vocation().isEmpty()) controls.add(TRAIN);
                    else controls.add(JOIN);
                }
                controls.add(REMOVE);
            }
            if (canCreate()) controls.add(NEW);
            controls.addAll(List.of(REFRESH, BACK));
        }
        if (visible()) {
            controls.addAll(PREVIEW);
            if (outfit.gradable()) controls.add(QUALITY);
        }
        String title = creating ? "Neue Figur" : training ? "Klasse wählen" : "Spielfiguren   " + roster.heroes().size() + " / " + roster.limit();
        return new Screen(title, creating || training ? DISCARD : BACK, List.copyOf(controls));
    }

    /** Change a local choice. Entering creation or inspecting another character clears all appearance choices.
     * @param action visible local control
     * @param delta signed direction for cyclic options
     * @return whether this control acts locally
     */
    boolean adjust(AccountForm action, int delta) {
        switch (action) {
            case PREVIOUS, FORWARD -> index = Math.floorMod(index + (action == PREVIOUS ? -delta : delta),
                    roster.heroes().size());
            case NEW, TRAIN, DISCARD -> {
                creating = action == NEW;
                training = action == TRAIN;
            }
            case CLASS -> {
                job = Math.floorMod(job + delta, Vocation.HUMAN.size());
                return true;
            }
            case FORM -> {
                shape = Math.floorMod(shape + delta, forms.size());
                return true;
            }
            case REGION -> {
                region = step(Region.values(), region, delta);
                return true;
            }
            case STYLE -> {
                outfit = outfit.with(region, step(Style.values(), outfit.style(region), delta));
                return true;
            }
            case SUIT -> {
                Style suit = step(Style.values(), outfit.style(region), delta);
                for (var part : Region.values()) outfit = outfit.with(part, suit);
                return true;
            }
            case GEAR -> {
                sample = step(Sample.values(), sample, delta);
                outfit = new Outfit(outfit.styles(), sample.types);
                return true;
            }
            case QUALITY -> {
                grade = step(ItemGrade.values(), grade, delta);
                return true;
            }
            case COLOR -> {
                dye = Math.floorMod(dye + delta, 3);
                return true;
            }
            case BODY -> {
                build = Math.floorMod(build + delta, 3);
                return true;
            }
            case GAIT, POSE -> {
                var cycle = action == GAIT ? GAITS : POSES;
                int index = Math.max(0, cycle.indexOf(motion));
                motion = cycle.get(Math.floorMod(index + delta, cycle.size()));
                return true;
            }
            default -> { return false; }
        }
        region = Region.CHEST;
        sample = Sample.EMPTY;
        outfit = Outfit.BASE;
        dye = build = job = shape = 0;
        grade = ItemGrade.COMMON;
        motion = Clip.IDLE;
        return true;
    }

    /** Cycle over an ordered set of local choices.
     * @param values choices in declaration order
     * @param current active choice
     * @param delta signed change
     * @param <T> kind of choice
     * @return next choice, wrapping at either end
     */
    private static <T extends Enum<T>> T step(T[] values, T current, int delta) {
        return values[Math.floorMod(current.ordinal() + delta, values.length)];
    }

    /** Read the visible caption for a dynamic control.
     * @param action visible control
     * @return display label
     */
    String caption(AccountForm action) {
        return switch (action) {
            case CLASS -> "Klasse   ·   " + vocation().name() + "   ·   " + ClassMarks.label(vocation().key()) + "    ›";
            case FORM -> "Gestalt   ·   " + form().label() + "    ›";
            case REGION -> "Teil   ·   " + region.label;
            case STYLE -> "Stil   ·   " + outfit.style(region).label;
            case SUIT -> "Alle   ·   " + (java.util.Arrays.stream(Region.values())
                    .allMatch(part -> outfit.style(part) == outfit.style(region)) ? outfit.style(region).label : "Gemischt");
            case GEAR -> sample.label;
            case QUALITY -> "Qualität   ·   " + grade.display();
            case COLOR -> "Farbe   ·   " + List.of("Standard", "Rot", "Grün").get(dye);
            case BODY -> "Bau   ·   " + List.of("Normal", "Kräftig", "Schlank").get(build);
            case GAIT -> motion == Clip.WALK ? "Gehen" : motion == Clip.RUN ? "Laufen" : "Gangart";
            case POSE -> motion == Clip.ATTACK ? "Angriff" : motion == Clip.BLOCK ? "Abwehr" : "Pose";
            default -> action.label;
        };
    }

    /** Paint contextual details without exposing login names or hidden account information.
     * @param g drawing context
     * @param unavailable model load failure
     */
    void draw(Graphics2D g, boolean unavailable) {
        if (deletion != null) {
            heading(g, deletion.name(), 170, 446);
            text(g, "Alle Gegenstände und die Ausrüstung gehen", 60, 222, 18, CREAM);
            text(g, "unwiderruflich verloren.", 60, 249, 18, GOLD);
            return;
        }
        if (creating || training) {
            if (training) heading(g, hero().name(), 190, 446);
            var race = race();
            text(g, race.label() + "   ·   " + race.heightCm() + " cm   ·   Sicht " + race.vision(), 60, 130, 18, CREAM);
            var choice = vocation();
            text(g, choice.summary(), 60, 347, 17, CREAM);
            text(g, String.join("  /  ", choice.paths()), 60, 369, 16, CREAM);
            text(g, "Die Klasse bleibt dauerhaft. Startwaffe", 60, 392, 16, CREAM);
            text(g, switch (choice.key()) {
                case "warrior" -> "Kurzschwert und Schild";
                case "paladin" -> "Streitkolben und Schild";
                case "mage" -> "Zauberstab";
                case "priest" -> "Stab";
                case "rogue" -> "Zwei Dolche";
                default -> "Unbekannt";
            }, 60, 413, 17, GOLD);
        } else if (hero() != null) {
            var hero = hero();
            boolean selected = Objects.equals(roster.selected(), hero.id());
            text(g, (index + 1) + " von " + roster.heroes().size() + (selected ? "     ·     Ausgewählt" : "     ·     Vorschau"),
                    60, 126, 16, GOLD);
            heading(g, hero.name(), 160, 446);
            var job = vocation();
            String description = visible() ? form().label() : "Modell nicht verfügbar";
            text(g, description + "   ·   " + (job == null ? "Klasse offen" : job.name()), 60, 190, 18, CREAM);
        } else {
            text(g, "Noch keine Spielfiguren vorhanden.", 60, 160, 18, CREAM);
        }
        if (!creating && !training && !canCreate()) {
            text(g, forms.isEmpty() ? "Keine spielbare Rasse verfügbar." : "Alle Plätze belegt.", 60, 396, 16, GOLD);
        }
        if (visible()) {
            g.setColor(new Color(6, 32, 38, 225));
            g.fillRoundRect(554, 373, 420, outfit.gradable() ? 279 : 248, 18, 18);
            text(g, unavailable ? "Vorschau nicht verfügbar" : "Vorschau   ·   nur für diese Ansicht", 574, 402, 16, GOLD);
        }
    }

    /** Describe the local model state for one frame.
     * @return choices that never go on the wire
     */
    Look look() {
        var job = vocation();
        return new Look(dye, build, motion.key(), outfit.previewGrade(grade), form(), job == null ? "" : job.key());
    }

    /** Local cosmetic choices, independent of geometry used for collisions.
     * @param color tunic index
     * @param body proportions
     * @param clip animation key
     * @param outfit visible clothing and sample pieces
     * @param form selected form shared with the creation draft
     * @param vocation the previewed class, empty for a classless design
     */
    record Look(int color, int body, String clip, Outfit outfit, BodyForm form, String vocation) {
        /** Preview an appearance before choosing class training.
         * @param color tunic index
         * @param body proportions
         * @param clip animation key
         * @param outfit visible clothing and sample pieces
         * @param form body form
         */
        Look(int color, int body, String clip, Outfit outfit, BodyForm form) {
            this(color, body, clip, outfit, form, "");
        }

        /** Preview the original body under a temporary wardrobe.
         * @param color tunic index
         * @param body proportions
         * @param clip animation key
         * @param outfit visible clothing and sample pieces
         */
        Look(int color, int body, String clip, Outfit outfit) {
            this(color, body, clip, outfit, BodyForm.HUMAN_MALE);
        }

        /** Preview the base set without any equipment.
         * @param color tunic index
         * @param body proportions
         * @param clip animation key
         */
        Look(int color, int body, String clip) {
            this(color, body, clip, Outfit.BASE);
        }
    }
}
