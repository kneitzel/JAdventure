package org.jadv.server.content.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Server-side pure rules. Previews and execution evaluate independent immutable snapshots. */
public final class Conditions {
    /** A configuration error cannot become a pass through boolean composition. */
    public enum Status {
        /** Condition met. */
        PASSED,
        /** Condition unmet. */
        FAILED,
        /** Evaluation failed. */
        ERROR
    }
    /** Ordered attitudes, independent of how reputation is represented. */
    public enum Grade {
        /** Most hostile. */
        HOSTILE_III,
        /** Moderately hostile. */
        HOSTILE_II,
        /** Slightly hostile. */
        HOSTILE_I,
        /** No preference. */
        NEUTRAL,
        /** Slightly friendly. */
        FRIENDLY_I,
        /** Moderately friendly. */
        FRIENDLY_II,
        /** Most friendly. */
        FRIENDLY_III
    }
    /** Source roles for typed values. */
    public enum Role {
        /** Current subject. */
        SELF,
        /** Initiating character. */
        ACTOR,
        /** Affected target. */
        TARGET,
        /** Object in question. */
        ITEM,
        /** Origin of the action. */
        SOURCE,
        /** Participating group. */
        PARTY,
        /** Loaded level. */
        INSTANCE,
        /** Global context. */
        WORLD,
        /** Triggering event. */
        EVENT
    }
    /** Supported comparisons. */
    enum Operator {
        /** Equal. */
        EQ,
        /** Different. */
        NE,
        /** Strictly less. */
        LT,
        /** Less or equal. */
        LE,
        /** Strictly greater. */
        GT,
        /** Greater or equal. */
        GE,
        /** Within bounds. */
        BETWEEN,
        /** Member of a set. */
        IN,
        /** Value exists. */
        PRESENT,
        /** Value missing. */
        ABSENT,
        /** Contains the operand. */
        CONTAINS
    }
    /** Composition operators. */
    public enum Logic {
        /** Require all children. */
        ALL,
        /** Require a match. */
        ANY,
        /** Invert one result. */
        NOT,
        /** Reject any match. */
        NONE,
        /** Require a minimum count. */
        AT_LEAST
    }

    /** @param from evaluating actor
     * @param to counterpart */
    public record Direction(UUID from, UUID to) {}

    /** @param source directed relationship
     * @param grade resulting attitude
     * @param priority higher value wins
     * @param expires exclusive server time in milliseconds */
    public record Attitude(Direction source, Grade grade, int priority, long expires) {}

    /** @param actors role identities
     * @param values bound property sources
     * @param draws immutable outcomes of earlier actions
     * @param attitudes applicable directed rules
     * @param now fixed UTC milliseconds */
    public record Context(Map<Role,UUID> actors, Map<Role,Element> values, Map<String,Long> draws,
                   List<Attitude> attitudes, long now) {
        /** Freeze all inputs, including the clock. */
        public Context {
            actors = Map.copyOf(actors);
            values = Map.copyOf(values);
            draws = Map.copyOf(draws);
            attitudes = List.copyOf(attitudes);
        }

        /** @param from evaluating role
         * @param to counterpart
         * @return strongest applicable priority, first rule on a tie */
        public Grade relationship(Role from, Role to) {
            var direction = new Direction(Objects.requireNonNull(actors.get(from)), Objects.requireNonNull(actors.get(to)));
            Attitude best = null;
            for (var entry : attitudes)
                if (direction.equals(entry.source) && now < entry.expires
                        && (best == null || entry.priority > best.priority)) best = entry;
            return best == null ? Grade.NEUTRAL : Objects.requireNonNull(best.grade);
        }
    }

    /** @param catalog bound edition
     * @param template local template
     * @param patch sparse overrides */
    record Element(Catalog catalog, String template, Catalog.Patch patch) {}

    /** Typed operand. */
    interface Operand {
        /** @param context fixed input
         * @return scalar or null for a known, disabled value */
        Catalog.Value read(Context context);
    }

    /** @param role relevant element
     * @param key registered property */
    record Property(Role role, String key) implements Operand {
        @Override public Catalog.Value read(Context context) {
            var element = Objects.requireNonNull(context.values.get(role));
            return element.catalog.read(element.template, element.patch, key);
        }
    }

    /** @param name key of an already committed random outcome */
    record Draw(String name) implements Operand {
        @Override public Catalog.Value read(Context context) {
            long outcome = context.draws.get(name);
            return new Catalog.Value(Catalog.Type.INTEGER, Long.toString(outcome));
        }
    }

    /** @param value typed constant */
    record Literal(Catalog.Value value) implements Operand {
        /** No untyped null literal. */
        Literal { Objects.requireNonNull(value); }
        @Override public Catalog.Value read(Context context) { return value; }
    }

    /** Trusted predicate. No repository, random generator or client is supplied. */
    public interface Condition {
        /** @param context read-only input
         * @return three-valued decision */
        Status evaluate(Context context);
    }

    /** Closed expression structure around trusted leaves. */
    public sealed interface Rule permits Leaf, Group, Reference {}

    /** @param test pure evaluation */
    public record Leaf(Condition test) implements Rule {}

    /** @param logic boolean operator
     * @param count required successes for AT_LEAST, zero otherwise
     * @param children nonempty subexpressions */
    public record Group(Logic logic, int count, List<Rule> children) implements Rule {
        /** Reject ambiguous arity before evaluation. */
        public Group {
            children = List.copyOf(children);
            if (logic==null || children.isEmpty() || children.size() > 256 || logic == Logic.NOT && children.size() != 1
                    || (logic == Logic.AT_LEAST ? count < 1 || count > children.size() : count != 0))
                throw new IllegalArgumentException("Ungültige Bedingungsgruppe.");
        }
    }

    /** @param id stable name
     * @param version exact definition */
    record Reference(String id, int version) implements Rule {
        /** No implicit latest version. */
        Reference {
            if (id.isBlank() || version < 1) throw new IllegalArgumentException("Unbekannte Regel.");
        }
    }

    /** @param code internal operation
     * @param label permitted display text
     * @param rule authoritative prerequisite
     * @param publicHint approved failure message, blank hides a failed operation */
    public record Action(String code, String label, Rule rule, String publicHint) {}

    /** Projection contains no internal expressions, thresholds, failure details or draw values.
     * @param code server operation key
     * @param label approved caption
     * @param enabled current preview result
     * @param reason permitted hint */
    public record Offer(String code, String label, boolean enabled, String reason) {}

    /** Complete named rules for one content edition. */
    private final Map<Reference,Rule> definitions;

    /** @param definitions versioned rules to validate */
    public Conditions(Map<Reference,Rule> definitions) {
        this.definitions = Map.copyOf(definitions);
        for (var ref : this.definitions.keySet()) visit(ref, new HashSet<>(), 0, new int[]{256});
    }

    /** @param node expression
     * @param path ancestors
     * @param depth nesting
     * @param remaining total node budget */
    private void visit(Rule node, Set<Reference> path, int depth, int[] remaining) {
        if (depth > 16 || --remaining[0] < 0) throw new IllegalArgumentException("Regel zu groß.");
        switch (node) {
            case Reference ref -> {
                if (!path.add(ref) || !definitions.containsKey(ref))
                    throw new IllegalArgumentException("Unbekannte oder zyklische Regel.");
                visit(definitions.get(ref), path, depth+1, remaining);
                path.remove(ref);
            }
            case Group group -> {
                for (var child : group.children) visit(child, path, depth+1, remaining);
            }
            case Leaf leaf -> Objects.requireNonNull(leaf.test);
        }
    }

    /** @param rule named or embedded requirement
     * @param context fixed state
     * @return error on missing inputs, bad configuration or failed evaluation */
    public Status evaluate(Rule rule, Context context) {
        try {
            visit(rule, new HashSet<>(), 0, new int[]{256});
            return run(rule, context);
        } catch (RuntimeException invalid) {
            return Status.ERROR;
        }
    }

    /** @param rule validated node
     * @param context immutable snapshot
     * @return ERROR dominates even a successful alternative */
    private Status run(Rule rule, Context context) {
        return switch (rule) {
            case Leaf leaf -> Objects.requireNonNull(leaf.test.evaluate(context));
            case Reference ref -> run(definitions.get(ref), context);
            case Group group -> {
                int passed = 0;
                for (var child : group.children) {
                    var status = run(child, context);
                    if (status == Status.ERROR) yield Status.ERROR;
                    if (status == Status.PASSED) passed++;
                }
                yield status(switch (group.logic) {
                    case ALL -> passed == group.children.size();
                    case ANY -> passed > 0;
                    case NONE, NOT -> passed == 0;
                    case AT_LEAST -> passed >= group.count;
                });
            }
        };
    }

    /** @param actions independent behavior proposals
     * @param context visitor snapshot
     * @return recipient-safe offers */
    public List<Offer> preview(List<Action> actions, Context context) {
        var visible = new ArrayList<Offer>();
        for (var action : actions) {
            var outcome = evaluate(action.rule, context);
            if (outcome == Status.PASSED) visible.add(new Offer(action.code, action.label, true, ""));
            else if (outcome == Status.FAILED && !action.publicHint.isBlank())
                visible.add(new Offer(action.code, action.label, false, action.publicHint));
        }
        return List.copyOf(visible);
    }

    /** @param allowed successful predicate
     * @return ordinary result */
    public static Status status(boolean allowed) { return allowed ? Status.PASSED : Status.FAILED; }

    /** @param left first operand
     * @param operator typed operation
     * @param arguments comparison values
     * @return pure test */
    static Rule compare(Operand left, Operator operator, Operand... arguments) {
        var operands = List.of(arguments);
        boolean valid = switch (operator) {
            case PRESENT, ABSENT -> operands.isEmpty();
            case BETWEEN -> operands.size() == 2;
            case IN -> !operands.isEmpty() && operands.size() <= 256;
            default -> operands.size() == 1;
        };
        if (!valid) throw new IllegalArgumentException("Ungültige Anzahl Vergleichswerte.");
        return new Leaf(context -> {
            var value = left.read(context);
            if (operator == Operator.PRESENT) return status(value != null);
            if (operator == Operator.ABSENT) return status(value == null);
            var targets = operands.stream().map(arg -> arg.read(context)).toList();
            if (value == null || targets.contains(null)) {
                var type=declared(left,value,context);
                for (int i=0;i<targets.size();i++) {
                    var other=declared(operands.get(i),targets.get(i),context);
                    boolean compatible=switch (operator) {
                        case CONTAINS -> type==Catalog.Type.STRING && other==type;
                        case EQ,NE,IN -> type==other || numeric(type) && numeric(other);
                        default -> numeric(type) && numeric(other);
                    };
                    if (!compatible) return Status.ERROR;
                }
                if (operator==Operator.BETWEEN && !targets.contains(null)
                        && order(targets.getFirst(),targets.getLast())>0) return Status.ERROR;
                return Status.FAILED;
            }
            var first = targets.getFirst();
            return status(switch (operator) {
                case EQ -> equal(value, first);
                case NE -> !equal(value, first);
                case LT -> order(value, first) < 0;
                case LE -> order(value, first) <= 0;
                case GT -> order(value, first) > 0;
                case GE -> order(value, first) >= 0;
                case BETWEEN -> {
                    if (order(first, targets.getLast()) > 0) throw new IllegalArgumentException("Bereich");
                    yield order(value, first) >= 0 && order(value, targets.getLast()) <= 0;
                }
                case IN -> {
                    boolean found = false;
                    for (var target : targets) found |= equal(value, target);
                    yield found;
                }
                case CONTAINS -> {
                    if (value.type() != Catalog.Type.STRING || first.type() != Catalog.Type.STRING)
                        throw new IllegalArgumentException("Text erforderlich");
                    yield value.text().contains(first.text());
                }
                default -> throw new IllegalArgumentException("Vergleich");
            });
        });
    }

    /** @param a left scalar
     * @param b right scalar
     * @return true for equal values of compatible type */
    private static boolean equal(Catalog.Value a, Catalog.Value b) {
        return a.type() == b.type() && (a.type() == Catalog.Type.STRING || a.type() == Catalog.Type.BOOLEAN)
                ? a.equals(b) : order(a,b) == 0;
    }

    /** @param a numeric left scalar
     * @param b numeric right scalar
     * @return comparison preserving integer precision */
    private static int order(Catalog.Value a, Catalog.Value b) {
        for (var value : List.of(a,b))
            if (value.type() != Catalog.Type.INTEGER && value.type() != Catalog.Type.FLOAT)
                throw new IllegalArgumentException("Zahl erforderlich");
        return new BigDecimal(a.text()).compareTo(new BigDecimal(b.text()));
    }

    /** @param operand declared input
     * @param value evaluated value or null for a suppressed property
     * @param context current actors
     * @return declared property type even when suppressed */
    private static Catalog.Type declared(Operand operand,Catalog.Value value,Context context) {
        if (value!=null) return value.type();
        if (operand instanceof Property p)
            return context.values.get(p.role).catalog.getProperties().get(p.key).fallback().type();
        throw new IllegalArgumentException("Unbekannter Typ");
    }

    /** @param type declared type
     * @return true for both comparable number representations */
    private static boolean numeric(Catalog.Type type) {
        return type==Catalog.Type.INTEGER || type==Catalog.Type.FLOAT;
    }
}
