package de.jadventure.world.content.authoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import static org.jadv.protocol.extension.Wizard.text;

/** Exact authoring arithmetic and read-only report artifacts. */
public final class AuthoringBalance {
    private static final BigDecimal TOTAL=BigDecimal.valueOf(100);
    private static final Set<String> PLACES=Set.of("WORN","STORAGE","CARRIED","SOCKET","GROUND","CLAIM","BUYBACK");

    private AuthoringBalance() {}

    /**
     * Allocate the residual proportionally among unlocked peers, or equally if all their prior weights are zero.
     * Preserve exact values in fixed positions and assign the final rounding residue deterministically.
     * @param previous prior shares in display order
     * @param locked shares to keep fixed
     * @param changed the actively adjusted share
     * @param amount the selected percentage
     * @return all shares in the original order
     */
    public static Map<String,BigDecimal> redistribute(Map<String,BigDecimal> previous,Set<String> locked,
                                                     String changed,BigDecimal amount) {
        if (!previous.containsKey(changed) || !previous.keySet().containsAll(locked) || locked.contains(changed))
            throw new IllegalArgumentException("Anteil ist gesperrt oder unbekannt.");
        percentage(amount);
        previous.values().forEach(AuthoringBalance::percentage);
        var remaining=TOTAL.subtract(amount);
        var variable=new ArrayList<String>();
        for (var entry:previous.entrySet()) {
            if (locked.contains(entry.getKey())) remaining=remaining.subtract(entry.getValue());
            else if (!changed.equals(entry.getKey())) variable.add(entry.getKey());
        }
        if (remaining.signum()<0 || variable.isEmpty() && remaining.signum()!=0)
            throw new IllegalArgumentException("Mit den gesperrten Anteilen sind 100 % nicht erreichbar.");
        var result=new LinkedHashMap<>(previous);
        result.put(changed,amount);
        var weight=sum(variable.stream().map(previous::get).toList());
        if (!variable.isEmpty()) {
            boolean equal=weight.signum()==0;
            if (equal) weight=BigDecimal.valueOf(variable.size());
            var allocated=BigDecimal.ZERO;
            int precision=Math.max(2,remaining.scale());
            String residue=equal?variable.getLast():variable.reversed().stream().filter(key->previous.get(key).signum()>0)
                    .findFirst().orElseThrow();
            for (String key:variable) if (!key.equals(residue)) {
                var share=remaining.multiply(equal?BigDecimal.ONE:previous.get(key)).divide(weight,precision,RoundingMode.DOWN);
                result.put(key,share.stripTrailingZeros());
                allocated=allocated.add(share);
            }
            result.put(residue,remaining.subtract(allocated).stripTrailingZeros());
        }
        return Collections.unmodifiableMap(result);
    }

    /** @param values numeric authored percentages @return their exact decimal assignments in display order */
    public static Map<String,BigDecimal> percentages(JsonNode values) {
        var result=new LinkedHashMap<String,BigDecimal>();
        if (values!=null && values.isObject()) values.properties().forEach(entry->{
            if (!entry.getValue().isNumber()) throw new IllegalArgumentException("Anteil muss eine Zahl sein: "+entry.getKey());
            result.put(entry.getKey(),entry.getValue().decimalValue());
        });
        return Collections.unmodifiableMap(result);
    }

    /** @param values existing or adjusted assignments @return exact total */
    public static BigDecimal sum(Iterable<BigDecimal> values) {
        var result=BigDecimal.ZERO;
        for (var value:values) result=result.add(value);
        return result;
    }

    private static void percentage(BigDecimal value) {
        if (value==null || value.signum()<0 || value.compareTo(TOTAL)>0 || value.scale()>16)
            throw new IllegalArgumentException("Anteil muss zwischen 0 und 100 % mit höchstens 16 Nachkommastellen liegen.");
    }

    /**
     * One immutable allocation measured with each of the two profiles for a class.
     * A missing map records an absent or inapplicable profile.
     * @param profession class applying its real attribute mapping
     * @param before prior profile's resolved values, if available
     * @param after proposed profile's resolved values, if available
     */
    public record Effects(Gear.Profession profession,Map<String,BigDecimal> before,Map<String,BigDecimal> after) {}

    /** @param before comparison profile @param after candidate profile @param allocation fixed issued points
     * @return real effects for all five classes */
    public static List<Effects> effects(ItemBudget before,ItemBudget after,ItemBudget.Origin allocation) {
        var result=new ArrayList<Effects>();
        for (var job:Gear.Profession.values()) result.add(new Effects(job,values(before,allocation,job),values(after,allocation,job)));
        return List.copyOf(result);
    }

    private static Map<String,BigDecimal> values(ItemBudget budget,ItemBudget.Origin allocation,Gear.Profession job) {
        if (budget==null) return null;
        try { return Collections.unmodifiableMap(new TreeMap<>(budget.effects(allocation,job).values())); }
        catch (IllegalArgumentException unrated) { return null; }
    }

    /** @param definitions exact project or current draft definitions
     * @return digest matching the authored paths, identities and contents across saved revisions
     * @throws IOException for an unreadable definition */
    public static String projectStamp(List<WorldProject.Definition> definitions) throws IOException {
        var files=new TreeMap<String,ObjectNode>();
        for (var definition:definitions) files.put(definition.path(),withoutRevision(definition.data()));
        return stamp(files);
    }

    /** @param candidate checked complete package @return same authoring digest used by the desktop
     * @throws IOException for an unreadable definition */
    public static String projectStamp(ContentPackage.Snapshot candidate) throws IOException {
        var files=new TreeMap<String,ObjectNode>();
        var bytes=candidate.files();
        for (var definition:candidate.edition().definitions()) {
            var data=WorldProject.JSON.readTree(bytes.get(definition.path()));
            if (!(data instanceof ObjectNode object)) throw new IOException("Keine Paketdefinition: "+definition.path());
            files.put(definition.path(),withoutRevision(object));
        }
        return stamp(files);
    }

    private static ObjectNode withoutRevision(ObjectNode data) {
        data.remove(List.of("revision","$schema"));
        return data;
    }

    private static String stamp(Map<String,ObjectNode> definitions) throws IOException {
        var ordered=WorldProject.JSON.createObjectNode();
        for (var entry:definitions.entrySet()) ordered.set(entry.getKey(),normalizeNumbers(entry.getValue()));
        return ContentPackage.checksum(WorldProject.canonical(ordered).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static JsonNode normalizeNumbers(JsonNode value) {
        if (value.isNumber()) {
            var decimal=value.decimalValue().stripTrailingZeros();
            return decimal.scale()<=0?WorldProject.JSON.getNodeFactory().numberNode(decimal.toBigIntegerExact())
                    :WorldProject.JSON.getNodeFactory().numberNode(decimal);
        }
        if (value.isObject()) {
            var object=WorldProject.JSON.createObjectNode();
            value.properties().forEach(entry->object.set(entry.getKey(),normalizeNumbers(entry.getValue())));
            return object;
        }
        if (value.isArray()) {
            var array=WorldProject.JSON.createArrayNode();
            value.forEach(entry->array.add(normalizeNumbers(entry)));
            return array;
        }
        return value;
    }

    /** @param file read-only wizard export @param world current project identity @param stamp current candidate digest
     * @return validated anonymous report, including empty rows if the server found no profile change
     * @throws IOException if the file is unavailable, invalid or from another project state */
    public static JsonNode readStock(Path file,UUID world,String stamp) throws IOException {
        if (Files.size(file)>32_768) throw new IOException("Bestandsdatei ist zu groß.");
        var data=WorldProject.JSON.readTree(file.toFile());
        if (data==null || !data.isObject() || !data.path("format").isIntegralNumber() || data.path("format").intValue()!=1
                || !world.toString().equals(data.path("world").asText()) || !stamp.equals(data.path("project").asText())
                || !digest(data.path("base").asText()) || !digest(data.path("candidate").asText()))
            throw new IOException("Bestandsdatei gehört zu einer anderen Projektfassung.");
        validateRows(data.path("rows"));
        return data;
    }

    public static ObjectNode stock(UUID world,String stamp,String base,String fingerprint,List<Struct> serverRows) throws IOException {
        if (!digest(base) || !digest(fingerprint)) throw new IOException("Bestandsvorschau enthält keine gültige Fassung.");
        var result=WorldProject.JSON.createObjectNode().put("format",1).put("world",world.toString())
                .put("project",stamp).put("base",base).put("candidate",fingerprint);
        var rows=result.putArray("rows");
        for (var row:serverRows) {
            var value=rows.addObject();
            String kind=text(row,"kind");
            value.put("kind",kind);
            for (String key:stockFields(kind)) value.put(key,text(row,key));
        }
        validateRows(rows);
        return result;
    }

    private static List<String> stockFields(String kind) throws IOException {
        return switch (kind) {
            case "stock" -> List.of("place","rated","missing","changed");
            case "class" -> List.of("class","changed");
            case "reference" -> List.of("effect","points","before","after");
            default -> throw new IOException("Unbekannte Zeile der Bestandsvorschau.");
        };
    }

    private static void validateRows(JsonNode rows) throws IOException {
        int count=PLACES.size()+Gear.Profession.values().length+1;
        if (!rows.isArray() || rows.size()!=0 && rows.size()!=count)
            throw new IOException("Unvollständige Bestandsvorschau.");
        var seen=new java.util.HashSet<String>();
        for (var row:rows) {
            String kind=row.path("kind").asText();
            var fields=stockFields(kind);
            if (!row.isObject() || row.size()!=fields.size()+1 || fields.stream().anyMatch(field->!row.path(field).isTextual()))
                throw new IOException("Ungültige Bestandszeile.");
            String key=row.path(fields.getFirst()).asText();
            if (!seen.add(kind+":"+key)) throw new IOException("Doppelte Bestandszeile.");
            try {
                switch (kind) {
                    case "stock" -> {
                        if (!PLACES.contains(key) || count(row,"changed")>count(row,"rated"))
                            throw new IllegalArgumentException();
                        count(row,"missing");
                    }
                    case "class" -> { Gear.Profession.valueOf(key); count(row,"changed"); }
                    case "reference" -> {
                        if (!key.equals("blockChance") || new BigDecimal(row.path("points").asText()).signum()<=0)
                            throw new IllegalArgumentException();
                        for (var field:List.of("before","after")) {
                            String value=row.path(field).asText();
                            if (!value.isEmpty()) new BigDecimal(value);
                        }
                    }
                    default -> throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Ungültige Bestandszahlen.",invalid);
            }
        }
    }

    private static long count(JsonNode row,String field) {
        long value=Long.parseLong(row.path(field).asText());
        if (value<0) throw new IllegalArgumentException();
        return value;
    }

    private static boolean digest(String value) { return value.matches("[0-9a-f]{64}"); }
}
