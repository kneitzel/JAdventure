package de.jadventure.world.content.authoring;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.ContentSchema;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;

import static de.jadventure.world.content.WorldProject.Definition;
import static de.jadventure.world.content.WorldProject.Kind;

/** Read-only authoring projection of the ordinary quest and dialogue workflow. */
public final class QuestFlow {
    /** Required default-language lines shared by ordinary authored quest conversations. */
    public static final List<String> DIALOGUE_LINES=List.of("greeting","offer","accepted","declined","active","ready","deliver","done");
    /** Event-only objective vocabulary supported by the ordinary quest engine. */
    private static final Set<String> PROGRESS=Set.of("PROGRESS","ACTION","VISIT","GATHER","ESCORT","VICTORY");
    /** Authored grades recognized for equipment rewards. */
    private static final Set<String> GRADES=Set.of("GRAY","WHITE","GREEN","BLUE","SILVER","GOLD");

    /** Recognized states in the ordinary authored quest flow. */
    public enum Step {
        /** A receiver offers an available quest. */ OFFER,
        /** Objectives are still being fulfilled. */ ACTIVE,
        /** All required objectives permit delivery. */ READY,
        /** The confirmed reward was received. */ DONE,
        /** The current attempt was abandoned. */ ABANDONED
    }

    /** @param from initial state @param to next state @param action visible trigger */
    public record Transition(Step from,Step to,String action) {}

    /** @param chanceBp probability out of ten thousand @param count item units when selected */
    public record Quantity(int chanceBp,int count) {}

    /** @param pointer source row @param key independent objective key @param kind supported objective type
     * @param label displayed title @param source typed NPC path @param sourceId resolved NPC identity
     * @param item typed item path @param itemId resolved item identity @param required target amount
     * @param quantities quantity distribution @param per eligible recipient rule @param progress accrual rule
     * @param purge cleanup rule */
    public record Objective(String pointer,String key,String kind,String label,String source,UUID sourceId,String item,
                            UUID itemId,int required,List<Quantity> quantities,String per,String progress,String purge) {
        /** Keep the forecast independent of the parsed authoring document. */
        public Objective { quantities=List.copyOf(quantities); }
    }

    /** @param level stable level @param levelPath level document @param placement confirmed local receiver key
     * @param dialogue local dialogue UUID @param dialoguePath dialogue document @param texts languages and their lines */
    public record Contact(UUID level,String levelPath,String placement,UUID dialogue,String dialoguePath,
                          Map<String,Map<String,String>> texts) {}

    /** @param reference typed item reference @param id resolved item @param quantity reward units */
    public record RewardItem(String reference,UUID id,int quantity) {}

    /** @param xp character experience @param copper fixed payment @param items item rewards */
    public record Reward(int xp,int copper,List<RewardItem> items) {
        /** Freeze the projected rewards. */
        public Reward { items=List.copyOf(items); }
    }

    /** @param owner definition containing the failed field @param pointer JSON pointer @param message reason */
    public record Problem(UUID owner,String pointer,String message) {}

    /** @param owner caller holding the local preview @param before exact source revisions prior to the proposal
     * @param after prospective complete document sources */
    record Draft(WorldDocuments owner,Map<UUID,Definition> before,Map<UUID,Definition> after) {
        /** Freeze the identities so a different draft cannot be applied accidentally. */
        Draft { before=Map.copyOf(before); after=Map.copyOf(after); }
    }

    /** Independent view of a quest and the diagnosed source of each blocking condition. */
    public static final class Preview {
        /** Selected definition UUID. */
        private final UUID quest;
        /** Effective translated title. */
        private final String title;
        /** Standard translation language. */
        private final String defaultLocale;
        /** Workflow allowed by the actual game. */
        private final List<Transition> transitions;
        /** Independently evaluated quest goals. */
        private final List<Objective> objectives;
        /** Checked locally authored dialogue contacts. */
        private final List<Contact> contacts;
        /** Complete reward projection. */
        private final Reward reward;
        /** Ordered blocking diagnostics. */
        private final List<Problem> problems;
        /** Owning editor and checked original/replacement documents, on an editable proposal only. */
        final Draft draft;

        /** @param quest selected UUID @param title effective title @param defaultLocale standard language
         * @param transitions allowed paths @param objectives independent goals @param contacts authorized source links
         * @param reward shown payout @param problems found blockers @param draft checked source editing intent */
        private Preview(UUID quest,String title,String defaultLocale,List<Transition> transitions,List<Objective> objectives,
                        List<Contact> contacts,Reward reward,List<Problem> problems,Draft draft) {
            this.quest=quest;
            this.title=title;
            this.defaultLocale=defaultLocale;
            this.transitions=List.copyOf(transitions);
            this.objectives=List.copyOf(objectives);
            this.contacts=List.copyOf(contacts);
            this.reward=reward;
            this.problems=List.copyOf(problems);
            this.draft=draft;
        }

        /** @return selected quest definition */
        public UUID quest() { return quest; }
        /** @return effective standard-language title */
        public String title() { return title; }
        /** @return standard language of the project */
        public String defaultLocale() { return defaultLocale; }
        /** @return confirmed game workflow paths */
        public List<Transition> transitions() { return transitions; }
        /** @return independent authoring objectives */
        public List<Objective> objectives() { return objectives; }
        /** @return definition links for the localized dialogues */
        public List<Contact> contacts() { return contacts; }
        /** @return shown completion payout */
        public Reward reward() { return reward; }
        /** @return ordered blockers, each bound to an authoring location */
        public List<Problem> problems() { return problems; }
        /** @return whether the projected definition is ready for application */
        public boolean applicable() { return problems.isEmpty(); }

        /** @param change edition for explicit confirmation @param extra editor-level diagnostics
         * @return view tied to the exact pending local sources */
        Preview edit(Draft change,List<Problem> extra) {
            var issues=new LinkedHashSet<>(problems);
            issues.addAll(extra);
            return new Preview(quest,title,defaultLocale,transitions,objectives,contacts,reward,List.copyOf(issues),change);
        }
    }

    /** Utility class. */
    private QuestFlow() {}

    /** @param project current authored definitions @param graph effective values and placements @param quest selected UUID
     * @return the ordinary quest workflow and blocking authoring findings */
    public static Preview inspect(WorldProject project,ContentGraph graph,UUID quest) {
        var definition=project.definition(quest).orElseThrow(()->new IllegalArgumentException("Unbekannter Auftrag."));
        if (definition.kind()!=Kind.QUESTS) throw new IllegalArgumentException("Eine Questdefinition auswählen.");
        return new Check(project,graph,definition).run();
    }

    /** @param quest selected quest @param locale standard language @param issues structural blockers
     * @return placeholder view for a document whose structure does not currently allow projection */
    static Preview unavailable(UUID quest,String locale,List<Problem> issues) {
        return new Preview(quest,"",locale,List.of(),List.of(),List.of(),new Reward(0,0,List.of()),issues,null);
    }

    /** Collects all semantically related findings for one authored quest. */
    private static final class Check {
        /** Checked sources addressed by UUID and typed path. */
        private final WorldProject project;
        /** Validated inherited values and effective NPC placements. */
        private final ContentGraph graph;
        /** Selected quest definition. */
        private final Definition quest;
        /** Standard language on this project. */
        private final String locale;
        /** Complete catalogue of possible public destination levels. */
        private final Map<UUID,Definition> levels=new LinkedHashMap<>();
        /** Stable diagnostics in source order. */
        private final List<Problem> problems=new ArrayList<>();

        /** @param project authoring project @param graph effective content @param quest selected definition */
        Check(WorldProject project,ContentGraph graph,Definition quest) {
            this.project=project;
            this.graph=graph;
            this.quest=quest;
            locale=project.definitions().getFirst().data().path("defaultLocale").asText();
            for (var definition:project.definitions()) if (definition.kind()==Kind.LEVELS) levels.put(definition.id(),definition);
        }

        /** @return workflow with all editable and blocked elements */
        Preview run() {
            var fields=values(quest);
            String title=label(fields.path("name"),quest.path());
            var contacts=new ArrayList<Contact>();
            var listed=new LinkedHashSet<Site>();
            var offer=fields.path("offerAndReturn");
            if (offer.isEmpty()) issue(quest,"/offerAndReturn","Mindestens einen Empfänger mit lokalem Dialog angeben.");
            for (int i=0;i<offer.size();i++) {
                String address="/offerAndReturn/"+i;
                var ref=link(quest,address,Kind.LEVELS,offer.get(i).asText());
                if (ref==null) continue;
                if (!listed.add(new Site(ref.definition().id(),ref.fragment()))) {
                    issue(quest,address,"Derselbe Empfänger ist bereits eingetragen.");
                    continue;
                }
                var contact=contact(ref,address);
                if (contact!=null) contacts.add(contact);
            }
            checkUnlisted(listed);

            var objectives=new ArrayList<Objective>();
            var keys=new LinkedHashSet<String>();
            var targets=fields.path("objectives");
            if (targets.isEmpty()) issue(quest,"/objectives","Mindestens ein Auftragsziel angeben.");
            var routes=routes();
            for (int i=0;i<targets.size();i++) {
                String address="/objectives/"+i;
                var objective=objective(targets.get(i),address,contacts,routes);
                if (!keys.add(objective.key())) issue(quest,address+"/key","Die Zielkennung muss im Auftrag eindeutig sein.");
                objectives.add(objective);
            }

            var reward=fields.path("reward");
            var items=new ArrayList<RewardItem>();
            for (int i=0;i<reward.path("items").size();i++) {
                var cell=reward.path("items").get(i);
                String address="/reward/items/"+i;
                String name=cell.path("item").asText();
                var item=link(quest,address+"/item",Kind.ITEMS,name);
                int units=amount(cell,"quantity",address,1);
                if (item!=null) rewardItem(item.definition(),units,address);
                items.add(new RewardItem(name,id(item),units));
            }
            var result=new Reward(amount(reward,"xp","/reward",0),amount(reward,"copper","/reward",0),items);
            return new Preview(quest.id(),title,locale,transitions(fields.path("oncePerCharacter").asBoolean()),
                    objectives,contacts,result,problems,null);
        }

        /** @param reference typed level and placement @param pointer quest field @return verified local contact, if found */
        private Contact contact(WorldProject.Reference reference,String pointer) {
            Definition level=reference.definition();
            String placement=reference.fragment();
            var service=values(level).path("services").valueStream().filter(field->field.path("key").asText().equals(placement))
                    .findFirst().orElse(null);
            var npc=placement==null?null:graph.placement(level.id(),placement).orElse(null);
            if (service==null || npc==null || !"COOK".equals(npc.values().path("role").asText()) || !publicLevel(level)) {
                issue(quest,pointer,"Der Empfänger muss ein Koch in einem öffentlichen Level sein.");
                return null;
            }
            String dialogPath=service.path("dialog").asText();
            if (dialogPath.isBlank()) {
                issue(quest,pointer,"Kein eindeutiger Koch für "+level.path()+"#"+placement+". Der lokale Dialog fehlt.");
                return null;
            }
            var found=link(quest,pointer,Kind.DIALOGS,dialogPath);
            if (found==null) return null;
            var dialogue=found.definition();
            var data=values(dialogue);
            var task=link(dialogue,"/quest",Kind.QUESTS,data.path("quest").asText());
            if (task!=null && !task.definition().id().equals(quest.id()))
                issue(dialogue,"/quest","Der lokale Dialog muss den ausgewählten Auftrag anbieten.");
            var texts=new LinkedHashMap<String,Map<String,String>>();
            data.path("texts").properties().forEach(language->{
                var lines=new LinkedHashMap<String,String>();
                language.getValue().properties().forEach(line->lines.put(line.getKey(),line.getValue().asText()));
                texts.put(language.getKey(),Map.copyOf(lines));
            });
            for (String line:DIALOGUE_LINES) if (texts.getOrDefault(locale,Map.of()).getOrDefault(line,"").isBlank())
                issue(dialogue,ContentSchema.pointer(ContentSchema.pointer("/texts",locale),line),
                        "Pflichtzeile der Standardsprache fehlt.");
            return new Contact(level.id(),level.path(),placement,dialogue.id(),dialogue.path(),Map.copyOf(texts));
        }

        /** @param listed matched quest receivers in the selected document */
        private void checkUnlisted(Set<Site> listed) {
            for (var level:levels.values()) {
                if (!publicLevel(level)) continue;
                var services=values(level).path("services");
                for (int i=0;i<services.size();i++) {
                    var service=services.get(i);
                    String placement=service.path("key").asText();
                    var npc=graph.placement(level.id(),placement).orElse(null);
                    if (npc==null || !"COOK".equals(npc.values().path("role").asText()) || !service.has("dialog")) continue;
                    try {
                        var dialogue=project.resolve(Kind.DIALOGS,service.path("dialog").asText()).definition();
                        var assigned=project.resolve(Kind.QUESTS,values(dialogue).path("quest").asText());
                        if (assigned.definition().id().equals(quest.id()) && !listed.contains(new Site(level.id(),placement)))
                            issue(level,"/services/"+i+"/dialog","Der Koch fehlt in der Liste der Empfänger dieses Auftrags.");
                    } catch (IllegalArgumentException unresolved) {
                        // Other authored diagnostics identify the erroneous reference in its own document.
                    }
                }
            }
        }

        /** @param item resolved reward template @param units offered quantity @param address reward item row */
        private void rewardItem(Definition item,int units,String address) {
            var fields=values(item);
            String type=fields.path("type").asText(),name=label(fields.path("name"),"");
            var registered=Game.ACCOUNT_TYPES.get(type);
            int capacity=type.equals("ring")?1:Packing.stackLimit(type);
            if (registered==null || name.isBlank() || name.length()>128 || capacity==0 && !Gear.bag(type)) {
                issue(quest,address+"/item","Der Gegenstand ist als normaler Auftragslohn nicht verfügbar.");
                return;
            }
            if (units>ItemStock.MAX_OWNED) issue(quest,address+"/quantity","Die Belohnungsmenge überschreitet die Besitzgrenze.");
            if (!Packing.stackable(type) && !registered.slots().isEmpty()) {
                var appraisal=graph.itemAppraisal(item.id());
                var explicit=fields.path("itemLevel");
                int level=appraisal==null?(explicit.isIntegralNumber() && explicit.canConvertToInt()?explicit.asInt():0)
                        :appraisal.level();
                if (level<1 || !GRADES.contains(fields.path("quality").asText()))
                    issue(quest,address+"/item","Ausrüstungslohn benötigt eine gültige Stufe und Qualität.");
            }
        }

        /** @param field effective objective @param pointer precise quest row @param contacts configured receivers
         * @param routes declared passages @return source-checked objective */
        private Objective objective(JsonNode field,String pointer,List<Contact> contacts,Map<UUID,Set<UUID>> routes) {
            String key=field.path("key").asText(),kind=field.path("kind").asText();
            String source=field.path("source").asText(),item=field.path("item").asText();
            String per=field.path("per").asText(),progress=field.path("progress").asText(),purge=field.path("purge").asText();
            boolean exclusive=kind.equals("COLLECT_EXCLUSIVE"),delivery=kind.equals("DELIVER");
            if (!exclusive && !delivery && !PROGRESS.contains(kind))
                issue(quest,pointer+"/kind","Unbekannte Auftragszielart "+kind+".");
            if (!exclusive && !delivery && (field.has("item") || field.has("quantities")))
                issue(quest,pointer+(field.has("item")?"/item":"/quantities"),"Ein Fortschrittsziel enthält keine Stücke.");
            var npc=exclusive || field.has("source")?link(quest,pointer+"/source",Kind.NPCS,source):null;
            var piece=exclusive || delivery || field.has("item")?link(quest,pointer+"/item",Kind.ITEMS,item):null;
            if (piece!=null) {
                String type=values(piece.definition()).path("type").asText();
                if (type.isBlank() || delivery && !Game.ACCOUNT_TYPES.containsKey(type))
                    issue(quest,pointer+"/item","Der Gegenstand besitzt keinen für dieses Ziel zulässigen Typ.");
            }
            if (npc!=null && (exclusive || kind.equals("VICTORY"))) {
                String error=sourceProblem(npc.definition(),contacts,routes);
                if (error!=null) issue(quest,pointer+"/source",error);
            }
            var quantities=new ArrayList<Quantity>();
            if (exclusive) {
                for (int i=0;i<field.path("quantities").size();i++) {
                    var quantity=field.path("quantities").get(i);
                    String row=pointer+"/quantities/"+i;
                    quantities.add(new Quantity(amount(quantity,"chanceBp",row,1),amount(quantity,"count",row,1)));
                }
                if (quantities.stream().mapToLong(Quantity::chanceBp).sum()!=10_000)
                    issue(quest,pointer+"/quantities","Die Wahrscheinlichkeiten müssen zusammen 10 000 Basispunkte ergeben.");
                if (!"ELIGIBLE_CHARACTER_WITH_ACTIVE_NEED".equals(per))
                    issue(quest,pointer+"/per","Persönliche Zuteilung bei aktivem Bedarf wählen.");
                if (!"ON_PICKUP".equals(progress)) issue(quest,pointer+"/progress","Stücke zählen erst bei ihrer Aufnahme.");
                if (!"PENDING_ON_TARGET_ALL_ON_CANCEL".equals(purge))
                    issue(quest,pointer+"/purge","Offene Funde je Ziel bei Erfüllung und je Lauf bei Abbruch bereinigen.");
            }
            return new Objective(pointer,key,kind,label(field.path("name"),key),source,id(npc),item,id(piece),
                    amount(field,"required",pointer,1),quantities,per,progress,purge);
        }

        /** @param npc source template @param contacts potential quest starts and ends @param routes declared directed passages
         * @return error when no eligible source can yield progress on a round trip */
        private String sourceProblem(Definition npc,List<Contact> contacts,Map<UUID,Set<UUID>> routes) {
            var properties=values(npc);
            if (properties.path("abstract").asBoolean() || properties.path("protected").asBoolean())
                return "Die Quelle muss ein angreifbarer, konkreter Gegner sein.";
            var homes=new LinkedHashSet<UUID>();
            for (var level:levels.values()) if (publicLevel(level)) {
                var fields=values(level);
                for (String list:List.of("areas","services")) {
                    for (var placed:fields.path(list)) try {
                        var template=project.resolve(Kind.NPCS,placed.path("npc").asText()).definition();
                        if (template.id().equals(npc.id())) homes.add(level.id());
                    } catch (IllegalArgumentException unresolved) {
                        // The content graph reports invalid NPC placement references separately.
                    }
                }
            }
            if (homes.isEmpty()) return "Die Quelle besitzt keine spielbare Platzierung.";
            var receivers=contacts.stream().map(Contact::level).toList();
            if (receivers.isEmpty()) return null;
            homes.removeIf(home->reached(routes,List.of(home)).stream().noneMatch(receivers::contains));
            if (receivers.stream().allMatch(start->reached(routes,List.of(start)).stream().anyMatch(homes::contains))) return null;
            return "Die Quelle ist von einem Empfänger aus mit anschließend erreichbarer Abgabe nicht erreichbar.";
        }

        /** @return directed authored passages between public levels */
        private Map<UUID,Set<UUID>> routes() {
            var result=new LinkedHashMap<UUID,Set<UUID>>();
            for (var level:levels.values()) if (publicLevel(level)) {
                var destinations=new LinkedHashSet<UUID>();
                var fields=values(level);
                for (var exit:fields.path("exits")) destination(exit,destinations);
                destination(fields.path("exit"),destinations);
                result.put(level.id(),destinations);
            }
            return result;
        }

        /** @param exit effective authored passage @param destinations public reachable destinations */
        private void destination(JsonNode exit,Set<UUID> destinations) {
            if (!exit.has("to")) return;
            try {
                var target=project.resolve(Kind.LEVELS,exit.path("to").asText()).definition();
                if (publicLevel(target)) destinations.add(target.id());
            } catch (IllegalArgumentException unresolved) {
                // Invalid passages already carry project graph diagnostics.
            }
        }

        /** @param level resolved level document @return whether ordinary quest travel can enter it */
        private boolean publicLevel(Definition level) { return "PUBLIC".equals(values(level).path("visibility").asText()); }

        /** @param definition checked document @return resolved source fields */
        private JsonNode values(Definition definition) { return graph.effective(definition.id()).values(); }

        /** @param owner source document @param pointer exact local field @param kind expected kind @param text original spelling
         * @return resolved link or null after reporting the error */
        private WorldProject.Reference link(Definition owner,String pointer,Kind kind,String text) {
            if (text.isBlank()) {
                issue(owner,pointer,"Referenz fehlt.");
                return null;
            }
            try { return project.resolve(kind,text); }
            catch (IllegalArgumentException wrong) {
                issue(owner,pointer,wrong.getMessage());
                return null;
            }
        }

        /** @param row source object @param key numeric field @param pointer object address @param minimum permitted lower limit
         * @return representable count or fallback when publishing is blocked */
        private int amount(JsonNode row,String key,String pointer,int minimum) {
            var value=row.path(key);
            if (value.isMissingNode() && minimum==0) return 0;
            if (!value.canConvertToInt() || !value.canConvertToExactIntegral() || value.asInt()<minimum) {
                issue(quest,pointer+"/"+key,"Die Menge muss mindestens "+minimum+" und als ganze Zahl darstellbar sein.");
                return minimum;
            }
            return value.asInt();
        }

        /** @param localized authored texts @param fallback display when the default is absent @return localized authoring label */
        private String label(JsonNode localized,String fallback) { return localized.path(locale).asText(fallback); }

        /** @param owner offending document @param pointer source field @param message reason why it blocks confirmation */
        private void issue(Definition owner,String pointer,String message) { problems.add(new Problem(owner.id(),pointer,message)); }
    }

    /** @param level stable definition @param placement unique local service key */
    private record Site(UUID level,String placement) {}

    /** @param routes permitted directed passages @param starts initial levels @return reachable levels including the starts */
    private static Set<UUID> reached(Map<UUID,Set<UUID>> routes,List<UUID> starts) {
        var seen=new LinkedHashSet<UUID>();
        var next=new ArrayDeque<>(starts);
        while (!next.isEmpty()) {
            UUID level=next.removeFirst();
            if (seen.add(level)) next.addAll(routes.getOrDefault(level,Set.of()));
        }
        return seen;
    }

    /** @param reference optionally bound project link @return its stable target if bound */
    private static UUID id(WorldProject.Reference reference) { return reference==null?null:reference.definition().id(); }

    /** @param once whether a completed character may accept again @return supported authored quest flow */
    private static List<Transition> transitions(boolean once) {
        var flow=new ArrayList<>(List.of(
                new Transition(Step.OFFER,Step.ACTIVE,"Annehmen"),
                new Transition(Step.OFFER,Step.OFFER,"Ablehnen"),
                new Transition(Step.ACTIVE,Step.READY,"Alle Ziele erfüllt"),
                new Transition(Step.READY,Step.DONE,"Abgeben"),
                new Transition(Step.ACTIVE,Step.ABANDONED,"Abbrechen"),
                new Transition(Step.READY,Step.ABANDONED,"Abbrechen"),
                new Transition(Step.ABANDONED,Step.OFFER,"Wieder anbieten")));
        if (!once) flow.add(new Transition(Step.DONE,Step.OFFER,"Wieder anbieten"));
        return flow;
    }
}
