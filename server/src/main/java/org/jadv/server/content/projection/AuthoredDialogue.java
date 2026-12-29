package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject.Kind;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.QuestFlow;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemUpgrades;
import de.jadventure.world.inventory.Packing;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;

/** Checked authored quest objectives and dialogue stops, independent of temporary speakers. */
public final class AuthoredDialogue {
    /** A complete list of the flat objective set of one authored quest. */
    public static final String PHASE="objectives";

    /** Projection helpers only. */
    private AuthoredDialogue() {}

    /** @param level stable runtime zone @param placement confirmed local service key */
    public record Site(String level,String placement) {
        /** @return persistent dialogue location, independent of runtime incarnation */
        public String key() { return level+"/"+placement; }
    }

    /** @param name effective name of the authorized speaker @param settlement effective name of the settlement */
    public record Giver(String name,String settlement) {
        /** @return public facing name without an actor or a location reference */
        public String label() { return settlement.isBlank()?name:name+" in "+settlement; }
    }

    /** @param id stable local dialogue definition @param revision authored revision
     * @param quest shared stable quest @param lines default locale's exact effective wording
     * @param giver released source names, absent from previously accepted run editions */
    public record Texts(UUID id,long revision,UUID quest,Map<String,String> lines,Giver giver) {
        /** Freeze each published local variant. */
        public Texts { lines=Map.copyOf(lines); }
        /** @param state defined dialogue line @return approved text in the default language */
        public String line(String state) { return lines.get(state); }
    }

    /** One objective either tracks progress or bears its own item semantics. */
    public enum ObjectiveKind {
        /** Evidence only, without an inventory piece. */ PROGRESS,
        /** Ordinary carried inventory passed through the normal delivery rules. */ INVENTORY,
        /** Private items credited on collection in their run and objective. */ EXCLUSIVE
    }

    /** @param chanceBp probability in basis points @param count fixed units on this branch */
    public record Quantity(int chanceBp,int count) {}

    /** @param key stable independent objective @param label localized description
     * @param kind inventory ownership policy @param evidence scoped task key in the existing objective ledger
     * @param source optional checked NPC definition @param item optional item definition
     * @param itemType optional effective item type @param required target amount
     * @param quantities fixed exclusive personal collection alternatives
     * @param itemName frozen default-language item name, with the original goal text as fallback */
    public record Objective(String key,String label,ObjectiveKind kind,String evidence,UUID source,UUID item,String itemType,
                     int required,List<Quantity> quantities,String itemName) {
        /** Freeze the quantity distribution and supply display text on pre-collection run editions. */
        public Objective {
            quantities=List.copyOf(quantities);
            if (itemName==null || itemName.isBlank()) itemName=label;
        }
    }

    /** @param item stable authored reward item @param count fixed units
     * @param type released inventory type, absent on previously unsupported reward editions
     * @param name frozen reward name @param quality original equipment grade @param level checked gear level
     * @param origin original exact allocation @param base released base capabilities
     * @param binding binding at issue or equip */
    public record RewardItem(UUID item,int count,String type,String name,Craft.Quality quality,int level,
                      ItemBudget.Origin origin,ItemUpgrades.Base base,Craft.Trigger binding) {
        /** @param owner private recipient @param edition catalogue @return one detached example for the authorized preview */
        public ItemInstance piece(UUID owner,long edition) {
            return piece(owner,edition,Math.min(count,unitsPerPiece()));
        }

        /** @param owner private recipient @param edition current catalogue @return fresh personal claims with normal lot sizes */
        public List<ItemInstance> pieces(UUID owner,long edition) {
            var result=new ArrayList<ItemInstance>();
            int capacity=unitsPerPiece();
            for (int remaining=count;remaining>0;remaining-=capacity)
                result.add(piece(owner,edition,Math.min(remaining,capacity)));
            return result;
        }

        /** @return how many units a normal item or stack may contain */
        private int unitsPerPiece() {
            if (type==null) throw new IllegalArgumentException("Diese Gegenstandsbelohnung ist nicht verfügbar.");
            return Math.max(1,Packing.stackLimit(type));
        }

        private ItemInstance piece(UUID owner,long edition,int units) {
            String id=UUID.randomUUID().toString();
            if (Packing.stackable(type)) return new ItemInstance(id,type,null,null,owner.toString(),false,
                    new Packing.Lot(edition,units,"standard"));
            var piece=new ItemInstance(id,type,null,null,owner.toString(),false);
            if (level==0) return piece;
            var rule=new Craft.Binding(binding,Craft.Target.CHARACTER,binding==Craft.Trigger.ACQUIRE?owner:null);
            int innate=origin==null?Math.max(0,quality.ordinal()-1):0;
            var craft=new Craft.State(name,quality,quality.ordinal()+1,innate,100,100,-1,
                    Craft.Clock.REAL,0,rule,null,Map.of(),null,level,origin).withUpgradeBase(base);
            return piece.crafted(craft);
        }
    }

    /** @param id stable authored story @param revision authoring revision
     * @param title public quest name @param description optional public description
     * @param once only one completed run per figure @param objectives independent held goals
     * @param xp fixed completion reward @param copper fixed completion payment
     * @param items released item rewards for the completion ledger
     * @param dialogues approved service positions and their original dialogue versions */
    public record Quest(UUID id,long revision,String title,String description,boolean once,List<Objective> objectives,
                 int xp,int copper,List<RewardItem> items,Map<String,Texts> dialogues) {
        /** Clear any ties to mutable JSON or the live snapshot. */
        public Quest { objectives=List.copyOf(objectives); items=List.copyOf(items); dialogues=Map.copyOf(dialogues); }

        /** @return authorized descriptive text or the original offer from one defined quest giver */
        public String descriptionOrOffer() {
            if (!description.isBlank()) return description;
            return dialogues.entrySet().stream().min(Map.Entry.comparingByKey()).map(entry->entry.getValue().line("offer")).orElse("");
        }
    }

    /** @param site current stable authored position @param quest complete version-bound quest
     * @param text local language and revision @param dependencies wanted IDs at this dialog boundary */
    public record Stop(Site site,Quest quest,Texts text,Set<UUID> dependencies) {
        /** Freeze release roots. */
        public Stop { dependencies=Set.copyOf(dependencies); }
    }

    /** @param stops effective live dialogue bindings indexed by stable service position */
    public record Projection(Map<Site,Stop> stops) {
        /** Share only an immutable publication. */
        public Projection { stops=Map.copyOf(stops); }
        /** @param level owning zone @param placement stable live service @return active dialogue, if any */
        public Stop stop(String level,String placement) { return stops.get(new Site(level,placement)); }
        /** @param level effective zone @return offered quests on this zone's services */
        public List<Stop> stops(String level) { return stops.values().stream().filter(stop->stop.site.level.equals(level)).toList(); }

        /** @param key previously bound stable location @param original dialogue already authorized for the exact run
         * @return public display names for a matching released stop, or null if its identity changed */
        public Giver giver(String key,Texts original) {
            int boundary=key.indexOf('/');
            if (boundary<1) return null;
            var current=stop(key.substring(0,boundary),key.substring(boundary+1));
            return current!=null && current.text.id.equals(original.id) && current.text.quest.equals(original.quest)
                    && current.text.revision==original.revision?current.text.giver:null;
        }
    }

    /** @param project checked complete project @param graph resolved definitions
     * @param problems combined release diagnostics @return resolved cook and quest relationships */
    static Projection read(WorldProject project,ContentGraph graph,Set<String> problems) {
        String language=project.definitions().getFirst().data().path("defaultLocale").asText();
        var visible=new LinkedHashMap<Site,Texts>();
        for (var definition:project.definitions()) if (definition.kind()==Kind.LEVELS) {
            String level="authored-"+definition.id();
            var levelData=graph.effective(definition.id()).values();
            if (!"PUBLIC".equals(levelData.path("visibility").asText())) continue;
            String settlement=label(levelData.path("name"),language,"");
            for (var service:levelData.path("services")) {
                String placement=service.path("key").asText();
                var effective=graph.placement(definition.id(),placement).orElse(null);
                if (effective==null || !effective.values().path("role").asText().equals("COOK")) continue;
                if (service.path("dialog").isMissingNode()) continue;
                try {
                    var dialog=project.resolve(Kind.DIALOGS,service.path("dialog").asText()).definition();
                    var data=graph.effective(dialog.id()).values();
                    var quest=project.resolve(Kind.QUESTS,data.path("quest").asText()).definition();
                    var lines=new LinkedHashMap<String,String>();
                    for (String line:QuestFlow.DIALOGUE_LINES) {
                        String text=data.path("texts").path(language).path(line).asText();
                        if (text.isBlank()) throw new IllegalArgumentException(dialog.path()+" texts."+language+"."+line+" fehlt.");
                        lines.put(line,text);
                    }
                    var giver=new Giver(label(effective.values().path("name"),language,"Koch"),settlement);
                    visible.put(new Site(level,placement),new Texts(dialog.id(),dialog.revision(),quest.id(),lines,giver));
                } catch (IllegalArgumentException invalid) {
                    problems.add(definition.path()+" services."+placement+": "+invalid.getMessage());
                }
            }
        }
        var quests=new LinkedHashMap<UUID,Quest>();
        var stops=new LinkedHashMap<Site,Stop>();
        visible.forEach((site,text)->{
            try {
                var quest=quests.computeIfAbsent(text.quest,id->quest(project,graph,language,visible,id));
                if (!quest.dialogues.containsKey(site.key()))
                    throw new IllegalArgumentException("Der Koch fehlt in offerAndReturn des Auftrags "+quest.title+".");
                stops.put(site,new Stop(site,quest,text,dependencies(project,graph,text.id)));
            } catch (IllegalArgumentException invalid) { problems.add(site.key()+": "+invalid.getMessage()); }
        });
        return new Projection(stops);
    }

    /** @param project effective catalogue @param graph resolved values @param language locale of the world
     * @param visible checked service dialogues @param id stable quest @return fully versionable quest */
    private static Quest quest(WorldProject project,ContentGraph graph,String language,Map<Site,Texts> visible,UUID id) {
        var definition=project.definition(id).orElseThrow(()->new IllegalArgumentException("Auftrag fehlt."));
        var data=graph.effective(id).values();
        var flow=QuestFlow.inspect(project,graph,id);
        if (!flow.applicable()) throw new IllegalArgumentException(flow.problems().stream().map(problem->
                project.definition(problem.owner()).orElseThrow().path()+" "+problem.pointer()+": "+problem.message())
                .collect(java.util.stream.Collectors.joining("\n")));

        var sites=new LinkedHashMap<String,Texts>();
        for (var contact:flow.contacts()) {
            var site=new Site("authored-"+contact.level(),contact.placement());
            var text=visible.get(site);
            if (text==null || !text.quest.equals(id))
                throw new IllegalArgumentException("Kein eindeutig wirksamer Koch für "+contact.levelPath()+"#"+contact.placement()+".");
            sites.put(site.key(),text);
        }
        var objectives=flow.objectives().stream().map(goal->objective(graph,language,goal)).toList();
        var reward=flow.reward();
        var items=reward.items().stream().map(item->rewardItem(graph,project.definition(item.id()).orElseThrow(),
                language,item.quantity())).toList();
        return new Quest(id,definition.revision(),flow.title(),label(data.path("description"),language,""),
                data.path("oncePerCharacter").asBoolean(),objectives,reward.xp(),reward.copper(),items,sites);
    }

    /** @param graph checked publication @param reward resolved item @param language effective locale
     * @param count fixed units @return frozen private reward template */
    private static RewardItem rewardItem(ContentGraph graph,WorldProject.Definition reward,String language,int count) {
        var fields=graph.effective(reward.id()).values();
        String type=fields.path("type").asText();
        String name=label(fields.path("name"),language,"");
        var registered=Game.ACCOUNT_TYPES.get(type);
        var appraisal=graph.itemAppraisal(reward.id());
        boolean equipment=!Packing.stackable(type) && !registered.slots().isEmpty();
        int level=equipment?AuthoredStartup.itemLevel(fields,appraisal):0;
        var quality=equipment?AuthoredStartup.itemQuality(fields.path("quality").asText()):null;
        var binding=fields.path("tradable").asBoolean(true)?Craft.Trigger.EQUIP:Craft.Trigger.ACQUIRE;
        return new RewardItem(reward.id(),count,type,name,quality,level,appraisal==null?null:appraisal.origin(),
                graph.itemUpgradeBase(reward.id()),binding);
    }

    /** @param text translated fields @param language default language @param fallback optional value
     * @return default language text */
    private static String label(JsonNode text,String language,String fallback) { return text.path(language).asText(fallback); }

    /** @param graph checked effective values @param language selected locale
     * @param field already checked authoring objective @return typed proof and item policy */
    private static Objective objective(ContentGraph graph,String language,QuestFlow.Objective field) {
        String kind=field.kind(),key=field.key();
        boolean exclusive=kind.equals("COLLECT_EXCLUSIVE");
        if (!exclusive && !kind.equals("DELIVER")) {
            String event=kind.equals("PROGRESS")?"ACTION":kind;
            String target=kind.equals("VICTORY") && field.sourceId()!=null?field.sourceId().toString():key;
            return new Objective(key,field.label(),ObjectiveKind.PROGRESS,event+":"+target+"#"+key,
                    field.sourceId(),null,"",field.required(),List.of(),field.label());
        }
        var item=graph.effective(field.itemId()).values();
        String type=item.path("type").asText();
        String name=label(item.path("name"),language,field.label());
        if (!exclusive) return new Objective(key,field.label(),ObjectiveKind.INVENTORY,"DELIVER:"+type+"#"+key,
                null,field.itemId(),type,field.required(),List.of(),name);
        var quantities=field.quantities().stream().map(quantity->new Quantity(quantity.chanceBp(),quantity.count())).toList();
        return new Objective(key,field.label(),ObjectiveKind.EXCLUSIVE,"GATHER:"+type+"#"+key,field.sourceId(),
                field.itemId(),type,field.required(),quantities,name);
    }

    /** @param project authored project @param graph effective links @param dialog current dialogue
     * @return dependencies for this contact, stopping before level back-references */
    private static Set<UUID> dependencies(WorldProject project,ContentGraph graph,UUID dialog) {
        var seen=new HashSet<UUID>();
        var pending=new ArrayDeque<UUID>();
        pending.add(dialog);
        while (!pending.isEmpty()) {
            UUID id=pending.removeFirst();
            if (project.definition(id).map(definition->definition.kind()==Kind.LEVELS).orElse(true)) continue;
            if (seen.add(id)) pending.addAll(graph.directDependencies(id));
        }
        return Set.copyOf(seen);
    }
}
