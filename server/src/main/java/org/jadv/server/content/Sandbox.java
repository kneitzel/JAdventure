package org.jadv.server.content;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Gear;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.simulation.GameEvents;

import static org.jadv.protocol.extension.Wizard.*;

/** Offline value objects only. No account store, live inventory or reward writer is accessible here. */
public final class Sandbox {
    /** Start without a running scenario. */
    public Sandbox() {}

    /** First data-only package schema. */
    public static final String SOURCE="JAdventure.local/1";
    /** @param origin built-in data source
     * @param revision base revision
     * @param definitions approved declarations
     * @param scenario checked story rules */
    public record Bundle(String origin,int revision,Map<String,Studio.Entry> definitions,Scenarios scenario) {
        /** Validate references and reject arbitrary free-form payloads. */
        public Bundle {
            if (!SOURCE.equals(origin) || revision<0 || scenario==null) throw new IllegalArgumentException("Herkunft");
            definitions=Map.copyOf(definitions);
            for (var entry:definitions.entrySet()) {
                var e=entry.getValue();
                if (!entry.getKey().equals(e.id()) || !e.reference().isEmpty() && !e.reference().matches("[a-z][a-z0-9_]{0,47}")
                        || e.type().equals("STRING") && !org.jadv.protocol.message.Game.ACCOUNT_TYPES.containsKey(e.value())
                        || !e.type().equals("STRING") && !e.value().isEmpty() && !e.value().matches("[-+.0-9eE]+|true|false"))
                    throw new IllegalArgumentException(e.id()+".value · keine freie Nutzlast");
            }
            Studio.validate(definitions);
        }
    }

    /** Bounded upload assembled from individually authorized requests. */
    private final StringBuilder buffer=new StringBuilder();
    /** Unapplied candidate. */
    private Bundle pending;

    /** Erase both preliminary bytes and the checked comparison. */
    public void clear() {
        pending = null;
        buffer.setLength(0);
    }

    /** @param studio current draft
     * @return data-only payload */
    public static Bundle bundle(Studio studio) { return new Bundle(SOURCE,studio.version(),studio.entries(),studio.rules()); }

    /** @param raw bounded private file
     * @return validated data
     * @throws SQLException on malformed schema */
    public static Bundle parse(String raw) throws SQLException {
        if (raw.getBytes(StandardCharsets.UTF_8).length>96000) throw new IllegalArgumentException("Dateigröße");
        return CatalogStore.decode(raw,Bundle.class);
    }

    /** @param original current draft
     * @param proposed imported copy
     * @return names of changed keys */
    static String difference(Bundle original,Bundle proposed) {
        var ids=new java.util.TreeSet<>(original.definitions.keySet());
        ids.addAll(proposed.definitions.keySet());
        ids.removeIf(k->java.util.Objects.equals(original.definitions.get(k),proposed.definitions.get(k)));
        for (String key:Scenarios.DEFAULTS.keySet())
            if (!original.scenario.values().get(key).equals(proposed.scenario.values().get(key))) ids.add(key);
        return "Vergleich · Basis "+proposed.revision+" · Änderungen "+ids;
    }

    /** @param draft checked scenario
     * @param time synthetic UTC instant
     * @param seed reproducible random stream
     * @return purely illustrative outcomes */
    public static String preview(Bundle draft,long time,long seed) {
        var rng=new java.util.Random(seed);
        var config=draft.scenario.values();
        var table=Scenarios.table(config);
        var catalogue=new GameEvents();
        Village.install(catalogue);
        var workshop=Village.prepare(catalogue,draft);
        workshop.bind(new UUID(0,0));
        var result=new ArrayList<String>();
        for (int i=0;i<3;i++) {
            var id=new UUID(0,i+1);
            var job=List.of(Gear.Profession.WARRIOR,Gear.Profession.MAGE,Gear.Profession.PRIEST).get(i);
            int grade=List.of(-1,2,3).get(i);
            var drop=table.roll(id,job,Map.of(id,0),rng);
            int price=Integer.parseInt(config.get("trade.price"));
            var relationship=Conditions.Grade.values()[grade+Conditions.Grade.NEUTRAL.ordinal()];
            String offer=!workshop.eligible().contains(relationship)?"Kein Gespräch":grade<Integer.parseInt(config.get("faction.dorf"))?"Gespräch":
                    config.get("trade.special")+" · "+(grade==3?Math.ceilDiv(price*95,100):price)+" Kupfer";
            result.add(job+" · "+offer+" · "+(drop==null?"keine Beute":drop.craft().name()));
        }
        return "Vorschau · "+java.time.Instant.ofEpochMilli(time)+" · "+seed+"\n"+String.join("\n",result)
                +"\nHinweis → Bauer → "+config.get("dialogue.letter")+" / "+config.get("dialogue.help");
    }

    /** @param draft active editor
     * @param input bounded request
     * @return validation feedback or approved payload */
    public Struct respond(Studio draft,Struct input) {
        try {
            return switch (text(input,"mode")) {
                case "preview" -> data("message",preview(bundle(draft),Long.parseLong(text(input,"time")),Long.parseLong(text(input,"seed"))));
                case "export" -> {
                    var file=CatalogStore.encode(bundle(draft));
                    parse(file);
                    yield data("message","Paket bereit","file",file);
                }
                case "compare" -> {
                    int offset=index(input,"offset");
                    if (offset==0) buffer.setLength(0);
                    pending=null;
                    if (offset!=buffer.length() || offset+text(input,"part").length()>128000)
                        throw new IllegalArgumentException("Block");
                    buffer.append(text(input,"part"));
                    if (index(input,"last")==0) yield data("message","Weiter");
                    var payload=Base64.getDecoder().decode(buffer.toString());
                    buffer.setLength(0);
                    var candidate=parse(new String(payload,StandardCharsets.UTF_8));
                    String message=difference(bundle(draft),candidate);
                    pending=candidate;
                    yield data("message",message,"compared",true,"compatible",candidate.revision==draft.version());
                }
                case "adopt" -> {
                    if (pending==null) throw new IllegalArgumentException("Vergleich fehlt");
                    if (pending.revision!=draft.version()) throw new IllegalArgumentException("Andere Basis");
                    draft.change(pending.definitions,pending.scenario);
                    clear();
                    yield draft.view("Importiert als Entwurf");
                }
                default -> throw new IllegalArgumentException("Paketaktion");
            };
        } catch (SQLException | IllegalArgumentException ex) {
            clear();
            return data("message","Paket oder Vorschau ungültig");
        }
    }
}
