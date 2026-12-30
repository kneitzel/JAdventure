package de.jadventure.client;

import de.jadventure.client.DesktopCombatState.Event;
import de.jadventure.client.DesktopCombatState.Kind;
import de.jadventure.facade.game.client.protocol.CombatAbility;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.util.ArrayList;
import java.util.List;

/**
 * Format server-confirmed combat state and outcomes for native desktop tools.
 *
 * <p>Use {@link #status(CombatState)} for the player's status and {@link #events(List, Filter)}
 * for the already recorded timeline. The selected actor's rows use the appearance,
 * gesture and phase grants in its latest observation. The formatters classify and
 * label data supplied by {@link DesktopCombatState} and the personal scene. They never
 * advance the combat clock or turn a visual strike into a result.</p>
 */
final class DesktopCombatPresentation {
    /** Only static labels are needed for a visit's confirmed state. */
    private DesktopCombatPresentation() { }

    /**
     * Render only the owner's currently confirmed resources and phases.
     * @param state private combat snapshot from the current visit
     * @return owned presentation rows, with warning emphasis
     */
    static List<Row> status(CombatState state) {
        if (state.getHealthLimit() == 0) {
            return List.of();
        }
        var rows = new ArrayList<Row>();
        int health = state.getHealth();
        int limit = state.getHealthLimit();
        if (health == 0) {
            rows.add(new Row("Besiegt", true));
        } else if (health * 4L <= limit) {
            rows.add(new Row("Wenig Leben", true));
        }
        for (var pending : state.getPendingActionsList()) {
            String heading = pending.getFollowup() ? "Wartend: " : "Vorbereitet: ";
            rows.add(new Row(heading + technique(pending.getTechnique()) + " · Schritt " + pending.getDueStep(), true));
        }
        rows.add(new Row("Leben " + health + "/" + limit, false));
        if (state.getCapacity() > 0) {
            String resource = switch (state.getResource()) {
                case "STAMINA" -> "Ausdauer";
                case "MANA" -> "Mana";
                case "ENERGY" -> "Energie";
                default -> "Ressource";
            };
            rows.add(new Row(resource + " " + state.getAvailable() + "/" + state.getCapacity(), false));
        }
        if (state.getLocked()) {
            rows.add(new Row("Im Kampf", true));
        }
        if (!state.getRevivalOffer().isEmpty() && !DesktopCombatState.revivalAvailable(state)) {
            rows.add(new Row("Wiederkehr noch gesperrt", true));
        }
        return List.copyOf(rows);
    }

    /**
     * Format the current target's personally visible phase, boss attempt and ordinary attack information.
     * @param actor selected actor from the current personal scene, or null
     * @param withdrawn whether a previous selection has lost its identifying release
     * @return target rows with no stale or anonymous details
     */
    static List<Row> target(VisibleActor actor, boolean withdrawn) {
        if (!identified(actor)) {
            return List.of(new Row(withdrawn ? "Ziel entzogen. Neu wählen." : "Kein Ziel gewählt", withdrawn));
        }
        var rows = new ArrayList<Row>();
        rows.add(new Row(actor.getName(), false));
        if (actor.getBossAttemptActive()) {
            rows.add(new Row("Bossversuch aktiv", true));
        }
        if (actor.hasInspection()) {
            var inspection = actor.getInspection();
            var attack = inspection.getAttackDecision();
            if (!attack.isBlank()) {
                rows.add(new Row("ACCEPTED".equals(attack) ? "Ziel in Reichweite" : decision(attack), !"ACCEPTED".equals(attack)));
            }
            if (inspection.getAttackProtected() && !"PROTECTED".equals(attack)) {
                rows.add(new Row("Ziel unter Schutz", true));
            }
            if (inspection.hasAttackRange()) {
                int reach = inspection.getAttackRange();
                rows.add(new Row("Reichweite: " + reach + (reach == 1 ? " Feld" : " Felder"), false));
            }
        }
        rows.add(new Row(phase(actor), "BITE".equals(actor.getAnimation())));
        String gesture = gesture(actor);
        if (!gesture.isEmpty()) {
            rows.add(new Row(gesture, false));
        }
        return List.copyOf(rows);
    }

    /**
     * Name a confirmed combat animation alongside the ongoing movement phase.
     * @param actor current authorized actor appearance
     * @return localized overlay label, or empty when no confirmed action is released
     */
    static String gesture(VisibleActor actor) {
        return switch (actor.getGesture().getKind()) {
            case ATTACK -> "Greift an";
            case BLOCK -> "Blockt";
            default -> "";
        };
    }

    /**
     * Describe the sequence attached to a confirmed scene appearance.
     * @param actor current authorized actor appearance
     * @return localized movement or visual phase label
     */
    static String phase(VisibleActor actor) {
        return switch (actor.getAnimation()) {
            case "WALK", "PATROL" -> "Unterwegs";
            case "RUN", "CHASING" -> "Läuft";
            case "FLYING" -> "Fliegt";
            case "RETURNING" -> "Auf dem Heimweg";
            case "LANDING" -> "Landet";
            case "FIRE" -> "Feuergeste";
            case "BITE" -> "Beißt";
            case "RESTING" -> "Rastet";
            case "DEFEATED" -> "Besiegt";
            default -> "In Ruhe";
        };
    }

    /**
     * Distinguish an identifying target grant from its anonymous scene appearance.
     * @param actor current target or anonymous appearance
     * @return whether this row can address the actor
     */
    static boolean identified(VisibleActor actor) {
        return actor != null && !actor.getOwn() && actor.getReference() > 0 && !actor.getName().isBlank();
    }

    /**
     * Use the current ordinary-attack admission preview for the displayed action.
     * @param actor currently selected, personally identified target
     * @return whether the attack button may be offered for this projection
     */
    static boolean canAttack(VisibleActor actor) {
        return identified(actor) && actor.hasInspection() && !actor.getInspection().getAttackProtected()
                && "ACCEPTED".equals(actor.getInspection().getAttackDecision());
    }

    /**
     * Pick and format only events matching the local display filter.
     * @param events newest-first confirmed events in this visit
     * @param filter selected local log filter
     * @return visible event rows in their original order
     */
    static List<Row> events(List<Event> events, Filter filter) {
        return events.stream().filter(event -> filter.kind == null || event.kind() == filter.kind)
                .map(DesktopCombatPresentation::event).toList();
    }

    /**
     * Show actor-local event amounts and reasons without displaying order identifiers.
     * @param event one confirmed feedback entry
     * @return visible feedback row
     */
    private static Row event(Event event) {
        String text = switch (event.kind()) {
            case RELEASE -> "Ausgelöst: " + technique(event.technique());
            case CANCEL -> "Abbruch: " + technique(event.technique());
            case HIT -> "Treffer: " + event.amount() + " Schaden";
            case HEAL -> "Heilung: " + event.amount() + " Leben";
            case FAILURE -> "Fehlgeschlagen: " + decision(event.decision());
            case OTHER -> decision(event.decision());
        };
        return new Row(text, event.kind() == Kind.FAILURE);
    }

    /**
     * Describe the exact rendered ability and current rank in the status tool.
     * @param shortcut candidate from the latest authorized private frame
     * @return source, rank and available shortcut key for the visible row
     */
    static Row shortcut(DesktopCombatState.Shortcut shortcut) {
        CombatAbility ability = shortcut.ability();
        String source = ability.getSource();
        if (source.endsWith("/")) {
            source = source.substring(0, source.length() - 1);
        }
        return new Row(shortcut.key() + " · " + technique(ability.getTechnique()) + " · " + weapon(source)
                + " " + rank(ability.getRankTenths()), false);
    }

    /**
     * Identify known weapon families independently of their currently equipped piece.
     * @param key registered private family or ability source
     * @return concise label for the family or unmodified class source
     */
    static String weapon(String key) {
        return switch (key) {
            case "FIST" -> "Faust";
            case "SWORD" -> "Schwert";
            case "TWO_HANDED" -> "Zweihänder";
            case "WAND" -> "Zauberstab";
            case "STAFF" -> "Stab";
            case "DAGGER" -> "Dolch";
            case "MACE" -> "Streitkolben";
            case "BOW" -> "Bogen";
            default -> key;
        };
    }

    /**
     * Display an exact rank without floating-point rounding.
     * @param tenths confirmed available rank in tenths
     * @return local display with one fractional digit
     */
    static String rank(int tenths) {
        return tenths / 10 + "," + tenths % 10;
    }

    /**
     * Translate the known combat registrations to short player labels.
     * @param action typed action key received from the server
     * @return action label, with a generic fallback for a newer protocol
     */
    private static String technique(String action) {
        return switch (action) {
            case "combat-action:attack" -> "Angriff";
            case "combat-action:block" -> "Blocken";
            case "combat-action:heal" -> "Heilen";
            case "combat-action:channel-heal" -> "Heilkanal";
            case "combat-action:provoke" -> "Provozieren";
            case "combat-action:reckless-strike" -> "Waghalsiger Schlag";
            case "combat-action:warrior-strike" -> "Kriegsschlag";
            case "combat-action:fireball" -> "Feuerball";
            case "combat-action:life-drain" -> "Lebensraub";
            case "combat-action:frost-field" -> "Frostfeld";
            case "combat-action:renewal" -> "Erneuerung";
            case "combat-action:restoring-aura" -> "Heil-Aura";
            case "combat-action:healing-field" -> "Heilfeld";
            case "combat-action:staff-restoration" -> "Stabregeneration";
            case "combat-action:quick-strike" -> "Schnellschlag";
            case "combat-action:lay-hands" -> "Handauflegen";
            default -> "Aktion";
        };
    }

    /**
     * Format the reason returned by the owning server action.
     * @param decision confirmed server decision
     * @return short localized reason or another action's existing reply
     */
    private static String decision(String decision) {
        return switch (decision) {
            case "DEAD" -> "Figur besiegt";
            case "BUSY" -> "Aktion läuft";
            case "REPLACED" -> "Folgeaktion ersetzt";
            case "TRAINING" -> "Technik fehlt";
            case "EQUIPMENT" -> "Ausrüstung fehlt";
            case "ABILITY_CHANGED" -> "Schnellplatz neu belegen";
            case "TARGET" -> "Ziel nicht verfügbar";
            case "RANGE" -> "Außer Reichweite";
            case "HEIGHT" -> "Höhenunterschied";
            case "BLOCKED" -> "Angriffsweg blockiert";
            case "PROTECTED" -> "Ziel unter Schutz";
            case "RESOURCE" -> "Ressource erschöpft";
            case "COOLDOWN" -> "Technik erholt sich";
            case "EFFECT_LIMIT" -> "Effektgrenze erreicht";
            case "AMMUNITION" -> "Munition fehlt";
            case "AMMUNITION_BOOKING" -> "Munition unbestätigt";
            case "RELEASE_RECORDED" -> "Auslösung bereits verbucht";
            case "ORDER_CONFLICT" -> "Auftragskonflikt";
            case "INTERRUPTED" -> "Unterbrochen";
            case "CANCELLED" -> "Abgebrochen";
            default -> decision;
        };
    }

    /**
     * One visible combat line with optional warning emphasis.
     * @param text localized content bounded by the current panel
     * @param warning whether to highlight the line
     */
    record Row(String text, boolean warning) { }

    /** Locally selected subset of the bounded visit log. */
    enum Filter {
        /** All confirmed events, including ordinary private feedback. */
        ALL("Alle", null),
        /** Confirmed releases. */
        RELEASES("Auslösungen", Kind.RELEASE),
        /** Confirmed cancellations. */
        CANCELLATIONS("Abbrüche", Kind.CANCEL),
        /** Effective hits. */
        HITS("Treffer", Kind.HIT),
        /** Effective healing. */
        HEALING("Heilung", Kind.HEAL),
        /** Confirmed unsuccessful actions. */
        FAILURES("Fehlschläge", Kind.FAILURE);

        /** Current localized selector label. */
        private final String label;
        /** Exact category or null for all events. */
        private final Kind kind;

        /**
         * Associate the visible selector with one confirmed event kind.
         * @param label visible selector text
         * @param kind exact category or null for all events
         */
        Filter(String label, Kind kind) {
            this.label = label;
            this.kind = kind;
        }

        /** {@return current localized selector label} */
        String label() {
            return label;
        }

        /**
         * Cycle locally through available event filters.
         * @param delta relative selector movement
         * @return next local filter
         */
        Filter move(int delta) {
            var filters = values();
            return filters[Math.floorMod(ordinal() + delta, filters.length)];
        }
    }
}
