package de.jadventure.world.inventory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.model.ItemGrade;

/** Individual gear state. A later upgrade never changes the rolled tier. */
public final class Craft {
    /** @param material cost for repeatable purchases
     * @param result highest resale
     * @param recovered usable salvage value
     * @param scarce requires a limited input */
    public static void cycle(long material,long result,long recovered,boolean scarce) {
        if (material<0 || result<0 || recovered<0 || !scarce && (result>material || recovered>=material))
            throw new IllegalArgumentException("Unbegrenzter Gewinn");
    }

    /** Ordered grade IDs, accessible names and display colours. */
    public enum Quality {
        /** Grey. */ POOR(ItemGrade.POOR),
        /** White. */ COMMON(ItemGrade.COMMON),
        /** Green. */ UNCOMMON(ItemGrade.UNCOMMON),
        /** Blue. */ RARE(ItemGrade.RARE),
        /** Silver. */ EPIC(ItemGrade.EPIC),
        /** Gold. */ LEGENDARY(ItemGrade.LEGENDARY);

        /** Visible German name. */
        @lombok.Getter
        private final String label;
        /** Display colour in sRGB. */
        private final String colour;
        /** Shared wire and appearance grade for this persistent quality key. */
        final ItemGrade appearance;

        /** @param appearance stable release grade */
        Quality(ItemGrade appearance) {
            this.appearance=appearance;
            this.label=appearance.label();
            this.colour=appearance.colour();
        }

        /** @return stable grade key used in world definitions */
        public String authoredKey() {
            return switch (this) {
                case POOR -> "GRAY";
                case COMMON -> "WHITE";
                case UNCOMMON -> "GREEN";
                case RARE -> "BLUE";
                case EPIC -> "SILVER";
                case LEGENDARY -> "GOLD";
            };
        }

        /** @param key stable grade key in an authored item @return its in-game grade */
        public static Quality authored(String key) {
            for (var grade:values()) if (grade.authoredKey().equals(key)) return grade;
            throw new IllegalArgumentException("Unbekannte Qualität: "+key);
        }
    }

    /** Clock used for an optional deadline. */
    public enum Clock {
        /** Real time. */
        REAL,
        /** Played time. */
        PLAY,
        /** Instance lifetime. */
        INSTANCE
    }
    /** Binding event. */
    public enum Trigger {
        /** No automatic binding. */
        NEVER,
        /** Bind on receipt. */
        ACQUIRE,
        /** Bind when worn. */
        EQUIP,
        /** Bind on use. */
        USE
    }
    /** Binding target. */
    public enum Target {
        /** Bound to a single hero. */
        CHARACTER,
        /** Bound to the owner account. */
        ACCOUNT
    }
    /** Socket removal policy. */
    public enum Extraction {
        /** Remove directly. */
        FREE,
        /** Requires the smith. */
        SMITH,
        /** Consumes the extracted component. */
        DESTROY
    }

    /** @param trigger first event that fixes ownership
     * @param target character or account
     * @param key bound UUID, null until bound */
    public record Binding(Trigger trigger,Target target,UUID key) {
        /** Reject ambiguous bindings. */
        public Binding {
            if (trigger==null || target==null || trigger==Trigger.NEVER && key!=null)
                throw new IllegalArgumentException("Bindung");
        }
        /** @param event verified action
         * @param character controlling character
         * @param account owning account
         * @return binding after the action */
        public Binding on(Trigger event,UUID character,UUID account) {
            var id=target==Target.CHARACTER ? character : account;
            if (key!=null && !key.equals(id)) throw new IllegalArgumentException("Bereits gebunden");
            if (event!=trigger || trigger==Trigger.NEVER || key!=null) return this;
            return new Binding(trigger,target,java.util.Objects.requireNonNull(id));
        }
    }

    /** @param definition stable upgrade key
     * @param version immutable edition
     * @param strength additional strength
     * @param expires exclusive UTC deadline or zero */
    public record Enchantment(String definition,long version,int strength,long expires) {
        /** Validate before installation. */
        public Enchantment {
            if (definition.isBlank() || version<1 || expires<0) throw new IllegalArgumentException("Verzauberung");
        }
    }

    /** @param charges applications remaining on this individual weapon
     * @param until UTC expiry independent of equipped state */
    public record Coating(int charges,long until) {
        /** Validate even on restoration. */
        public Coating {
            if (charges<1 || charges>20 || until<1) throw new IllegalArgumentException("Giftauftrag");
        }
    }

    /** @param name displayed variant
     * @param quality generated tier
     * @param rating physical rating
     * @param innate generated strength
     * @param maximum maximum condition, zero if indestructible
     * @param durability remaining condition
     * @param charges consumable uses, -1 if unrestricted
     * @param clock expiration basis
     * @param deadline exclusive expiration, zero for permanent
     * @param binding owner restriction
     * @param extraction socket policy, null without a socket
     * @param enhancements separately removable upgrades
     * @param coating optional timed weapon poison
     * @param itemLevel global item level of authored gear, absent for legacy pieces
     * @param origin immutable authored definition and assigned budget, absent on earlier pieces
     * @param upgradeBase original requirements, sockets and intrinsic enchantments
     * @param additional optional later permanent enchantment */
    public record State(String name,Quality quality,int rating,int innate,int maximum,int durability,int charges,
                        Clock clock,long deadline,Binding binding,Extraction extraction,
                        Map<UUID,Enchantment> enhancements,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                        Coating coating,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                        Integer itemLevel,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                        ItemBudget.Origin origin,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                        ItemUpgrades.Base upgradeBase,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                        ItemUpgrades.Recipe additional) {
        /** @param name displayed variant @param quality generated tier @param rating physical rating
         * @param innate generated strength @param maximum maximum condition @param durability remaining condition
         * @param charges consumable uses @param clock expiration basis @param deadline exclusive expiration
         * @param binding owner restriction @param extraction socket policy @param enhancements removable upgrades
         * @param coating optional timed weapon poison @param itemLevel global item level @param origin initial budget */
        public State(String name,Quality quality,int rating,int innate,int maximum,int durability,int charges,
                     Clock clock,long deadline,Binding binding,Extraction extraction,
                     Map<UUID,Enchantment> enhancements,Coating coating,Integer itemLevel,ItemBudget.Origin origin) {
            this(name,quality,rating,innate,maximum,durability,charges,clock,deadline,binding,extraction,enhancements,
                    coating,itemLevel,origin,null,null);
        }
        /** @param name displayed variant @param quality generated tier @param rating physical rating
         * @param innate generated strength @param maximum maximum condition @param durability remaining condition
         * @param charges consumable uses @param clock expiration basis @param deadline exclusive expiration
         * @param binding owner restriction @param extraction socket policy @param enhancements removable upgrades
         * @param coating optional timed weapon poison @param itemLevel global item level */
        public State(String name,Quality quality,int rating,int innate,int maximum,int durability,int charges,
                     Clock clock,long deadline,Binding binding,Extraction extraction,
                     Map<UUID,Enchantment> enhancements,Coating coating,Integer itemLevel) {
            this(name,quality,rating,innate,maximum,durability,charges,clock,deadline,binding,extraction,enhancements,
                    coating,itemLevel,null);
        }
        /** @param name displayed variant
         * @param quality generated tier
         * @param rating physical rating
         * @param innate generated strength
         * @param maximum maximum condition, zero if indestructible
         * @param durability remaining condition
         * @param charges consumable uses, -1 if unrestricted
         * @param clock expiration basis
         * @param deadline exclusive expiration, zero for permanent
         * @param binding owner restriction
         * @param extraction socket policy, null without a socket
         * @param enhancements separately removable upgrades
         * @param coating optional timed weapon poison */
        public State(String name,Quality quality,int rating,int innate,int maximum,int durability,int charges,
                        Clock clock,long deadline,Binding binding,Extraction extraction,
                        Map<UUID,Enchantment> enhancements,Coating coating) {
            this(name,quality,rating,innate,maximum,durability,charges,clock,deadline,binding,extraction,enhancements,coating,null);
        }

        /** @param name displayed variant
         * @param quality generated tier
         * @param rating physical rating
         * @param innate generated strength
         * @param maximum maximum condition, zero if indestructible
         * @param durability remaining condition
         * @param charges consumable uses, -1 if unrestricted
         * @param clock expiration basis
         * @param deadline exclusive expiration, zero for permanent
         * @param binding owner restriction
         * @param extraction socket policy, null without a socket
         * @param enhancements separately removable upgrades */
        public State(String name,Quality quality,int rating,int innate,int maximum,int durability,int charges,
                        Clock clock,long deadline,Binding binding,Extraction extraction,
                        Map<UUID,Enchantment> enhancements) {
            this(name,quality,rating,innate,maximum,durability,charges,clock,deadline,binding,extraction,enhancements,null);
        }

        /** @param next replacement condition
         * @return independent weapon with identical equipment state */
        public State coat(Coating next) {
            return new State(name,quality,rating,innate,maximum,durability,charges,clock,deadline,binding,extraction,
                    enhancements,next,itemLevel,origin,upgradeBase,additional);
        }

        /** Validate both generated and restored state. */
        public State {
            enhancements=Map.copyOf(enhancements);
            if (name.isBlank() || name.length()>128 || quality==null || rating<0 || maximum<0 || durability<0
                    || durability>maximum || charges< -1 || deadline<0 || clock==null || binding==null
                    || enhancements.size()>16 || quality.ordinal()<2 && innate!=0 || itemLevel!=null && itemLevel<1
                    || origin!=null && itemLevel==null || upgradeBase!=null && origin==null
                    || additional!=null && (upgradeBase==null || origin.totalBudget().signum()==0
                    || itemLevel<additional.itemLevel()))
                throw new IllegalArgumentException("Gegenstandszustand");
            // Expiring bonuses must never expose an unrepresentable remaining value.
            long low=innate,high=innate;
            for (var upgrade:enhancements.values()) {
                if (upgrade.strength<0) low+=upgrade.strength;
                else high+=upgrade.strength;
            }
            if (low<Integer.MIN_VALUE || high>Integer.MAX_VALUE)
                throw new IllegalArgumentException("Stärke außerhalb des Wertebereichs");
        }

        /** @param base original structure from the checked item definition
         * @return the same item state with released prerequisites and original socket policy */
        public State withUpgradeBase(ItemUpgrades.Base base) {
            if (base==null) return this;
            return new State(name,quality,rating,innate,maximum,durability,charges,clock,deadline,binding,
                    base.sockets()==0?null:extraction==null?Extraction.FREE:extraction,enhancements,coating,itemLevel,
                    origin,base,additional);
        }

        /** @param recipe verified recipe chosen in a confirmed service preview
         * @param artisanLevel applying character's level
         * @param practice applying character's confirmed enchanting practice in tenths
         * @return same permanent base with the one approved later enchantment
         * @throws IllegalArgumentException when the base or applying character does not meet the requirements */
        public State upgrade(ItemUpgrades.Recipe recipe,int artisanLevel,int practice) {
            if (upgradeBase==null || itemLevel<recipe.itemLevel() || !intact() || origin.totalBudget().signum()==0)
                throw new IllegalArgumentException("Der Grundgegenstand erfüllt die Anforderungen nicht.");
            if (artisanLevel<recipe.artisanLevel() || practice<recipe.training())
                throw new IllegalArgumentException("Der Verzaubernde erfüllt die Anforderungen nicht.");
            return new State(name,quality,rating,innate,maximum,durability,charges,clock,deadline,binding,extraction,
                    enhancements,coating,itemLevel,origin,upgradeBase,recipe);
        }

        /** @return whether this piece is indestructible or has remaining durability */
        public boolean intact() { return maximum==0 || durability>0; }

        /** @param utc current UTC
         * @param play active character time
         * @param instance simulated time
         * @return whether benefits apply */
        public boolean active(long utc,long play,long instance) {
            long now=switch (clock) { case REAL -> utc; case PLAY -> play; case INSTANCE -> instance; };
            return intact() && (deadline==0 || now<deadline);
        }

        /** @param utc current UTC
         * @param play active character time
         * @param instance simulated time
         * @return strength from the base and unexpired upgrades */
        public int strength(long utc,long play,long instance) {
            if (!active(utc,play,instance)) return 0;
            long value=innate;
            for (var upgrade:enhancements.values()) if (upgrade.expires==0 || utc<upgrade.expires)
                value+=upgrade.strength;
            return Math.toIntExact(value);
        }

        /** @param id upgrade instance
         * @param value replacement or null to remove
         * @return the same tier with updated enhancement list */
        public State enchant(UUID id,Enchantment value) {
            var changes=new HashMap<>(enhancements);
            if (value==null) changes.remove(id); else changes.put(id,value);
            return new State(name,quality,rating,innate,maximum,durability,charges,clock,deadline,binding,extraction,
                    changes,coating,itemLevel,origin,upgradeBase,additional);
        }

        /** @param wear nonnegative damage
         * @param uses consumed charges
         * @return changed condition and charges */
        public State spend(int wear,int uses) {
            if (wear<0 || uses<0 || charges>=0 && uses>charges) throw new IllegalArgumentException("Ladungen");
            return new State(name,quality,rating,innate,maximum,Math.max(0,durability-wear),
                    charges<0 ? -1 : charges-uses,clock,deadline,binding,extraction,enhancements,coating,itemLevel,origin,
                    upgradeBase,additional);
        }

        /** @return restored condition without refreshing charges */
        public State repair() {
            return new State(name,quality,rating,innate,maximum,maximum,charges,clock,deadline,binding,extraction,
                    enhancements,coating,itemLevel,origin,upgradeBase,additional);
        }

        /** @param event current action
         * @param hero verified character
         * @param account verified account
         * @return checked owner restriction */
        public State bind(Trigger event,UUID hero,UUID account) {
            return new State(name,quality,rating,innate,maximum,durability,charges,clock,deadline,
                    binding.on(event,hero,account),extraction,enhancements,coating,itemLevel,origin,upgradeBase,additional);
        }
    }

    /** Static gear transitions. */
    private Craft() {}

    /** @param category required broad proficiency
     * @param profession recipient class
     * @param variants names by permitted roll
     * @param quality selected tier
     * @param rating base physical rating
     * @param binding initial binding policy
     * @return one generated item state, independent of temporary training gaps */
    public static State create(String category,Gear.Profession profession,Map<Quality,String> variants,
                               Quality quality,int rating,Binding binding) {
        if (!Gear.permits(profession,category) || !variants.containsKey(quality) || rating<1)
            throw new IllegalArgumentException("Keine passende Variante");
        int tier=quality.ordinal();
        return new State(variants.get(quality),quality,Math.multiplyExact(tier+1,rating),Math.max(0,tier-1),
                100,100,-1,Clock.REAL,0,binding,Extraction.SMITH,Map.of());
    }

    /** @param item carried piece
     * @return whether its sole location is a socket */
    public static boolean inserted(ItemInstance item) {
        return item.place()!=null && item.place().startsWith("gem:");
    }

    /** @param entries complete proposed inventory */
    static void validate(Map<String,ItemInstance> entries) {
        var sockets=new java.util.HashSet<String>();
        for (var item:entries.values()) if (inserted(item)) {
            var parent=entries.get(item.place().substring(4));
            if (parent==null || parent.craft()==null || parent.craft().extraction==null || Custody.stored(parent) || inserted(parent)
                    || !item.owner().equals(parent.owner()) || !item.typeId().equals("ring")
                    || item.equipped() || !sockets.add(parent.id())) throw new IllegalArgumentException("Sockel");
        }
    }

    /** @param stock source
     * @param owner controlling actor
     * @param id socketed equipment
     * @param jewel independent accessory
     * @param remove whether extracting
     * @param smith verified smith operation
     * @param limits effective backpack and weight limits of the owner
     * @return atomic socket proposal
     * @throws IllegalArgumentException for invalid placement, missing authority or unconfirmed loss */
    public static ItemStock socket(ItemStock stock,String owner,String id,String jewel,boolean remove,boolean smith,Packing.Limits limits) {
        return socket(stock,owner,id,jewel,remove,smith,Custody.Consent.NONE,limits);
    }

    /** Apply a socket change with explicit consent for destructive extraction.
     * @param stock source
     * @param owner controlling actor
     * @param id socketed equipment
     * @param jewel independent accessory
     * @param remove whether extracting
     * @param smith verified smith operation
     * @param limits effective backpack and weight limits of the owner
     * @param consent confirmation for destructive extraction
     * @return atomic socket proposal
     * @throws IllegalArgumentException for invalid placement, missing authority or unconfirmed loss */
    public static ItemStock socket(ItemStock stock,String owner,String id,String jewel,boolean remove,boolean smith,
                                   Custody.Consent consent,Packing.Limits limits) {
        var parent=stock.pieces().get(id);
        var item=stock.pieces().get(jewel);
        if (parent==null || item==null || Custody.trading(parent) || Custody.trading(item)
                || Custody.stored(parent) || Custody.stored(item) || parent.craft()==null || parent.craft().extraction==null
                || !owner.equals(parent.owner()) || !owner.equals(item.owner()) || item.equipped()
                || (remove ? !("gem:"+id).equals(item.place()) : inserted(item)))
            throw new IllegalArgumentException("Sockelzuordnung");
        var policy=parent.craft().extraction;
        if (parent.craft().upgradeBase()!=null && (!remove && (item.craft()==null || item.craft().origin()==null
                || item.craft().additional()!=null || item.craft().extraction()!=null)
                || parent.craft().upgradeBase().sockets()==0)) throw new IllegalArgumentException("Bewerteter Edelstein erforderlich.");
        if (remove && policy==Extraction.SMITH && !smith) throw new IllegalArgumentException("Schmied erforderlich");
        var next=new HashMap<>(stock.pieces());
        if (remove && policy==Extraction.DESTROY) {
            Custody.requireLoss(item,consent);
            next.remove(jewel);
        }
        else next.put(jewel,item.placed(false,remove ? null : "gem:"+id));
        var result=new ItemStock(stock.spawns(),next,stock.vacant());
        Packing.verify(stock,result,owner,limits);
        return result;
    }
}
