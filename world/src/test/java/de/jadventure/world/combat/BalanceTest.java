package de.jadventure.world.combat;

import de.jadventure.world.profession.TrainedBody;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.profession.Training;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Repeatable party runs with no account, persisted award or production override. */
@Tag("JADV-109")
final class BalanceTest {
    /** Created by JUnit. */
    BalanceTest() {}

    /** Three separate weaker targets and armour are never a single multiplied credit. */
    @Test void sweep() {
        var map=new ChunkMap(32,32,(x,y)->'g');
        var player=new TrainedBody(map,"Figur",new Point(10,10),.3);
        player.setHeading(0);
        var weapon=new Actions.Weapon("greatsword",2,12,16,46,60);
        var targets=List.of(new Point(10,9),new Point(9,9),new Point(11,9),new Point(10,11));
        for (var path:List.of("","Verteidiger","Waffenmeister","Berserker")) {
            player.getTraining().load("WARRIOR",50,path,List.of(35,35,35,35,35,35));
            var ledger=new Settlement();
            int number=0;
            for (var point:targets) {
                var npc=new Npc(map,"Ziel",point,.3);
                if (!player.getActions().secondary(npc,weapon)) continue;
                int armour=number++==0?900:0;
                var defence=new Damage.Defence(new Damage.Chances(0,0,0),armour,0,0,Set.of(),List.of(),0,0);
                var hit=Damage.resolve(Damage.melee("greatsword",35,35,false),defence,new java.util.Random(73),
                        (kind,value)->Damage.scale(value,player.getTraining().getWarrior().offence(1,npc)));
                ledger.hit(player,npc,hit,0);
            }
            var credits=ledger.finish(1,50);
            assertEquals(3,credits.size());
            assertTrue(credits.getFirst().amount()<credits.getLast().amount());
        }
    }

    /** One independent simulation with controlled time and stock. */
    private static final class Trial extends Clock implements Party.Store {
        /** Step time. */
        int step;
        /** Owned pieces. */
        ItemStock stock;
        /** Active area. */
        final Party world;
        /** Fixed roster, in class order. */
        final List<UUID> heroes=new ArrayList<>();
        /** Personal observations. */
        final List<String> refs=new ArrayList<>();
        /** Measured dimensions for each class. */
        final long[][] counts=new long[5][15];
        /** Effective strength under the chosen equipment. */
        final int[] strength=new int[5];
        /** Matched seed, restarted at every simulation step. */
        final int seed;
        /** Training level. */
        final int level;
        /** Controlled variant. */
        final String mode;
        /** @param level training gate
         * @param path alternative index or minus one
         * @param mode scenario
         * @param seed matching random sequence */
        Trial(int level,int path,String mode,int seed) {
            this.mode=mode;
            this.level=level;
            this.seed=seed;
            var pieces=new LinkedHashMap<String,ItemInstance>();
            var quality=mode.equals("gear")?Craft.Quality.EPIC:Craft.Quality.COMMON;
            for (int i=0;i<5;i++) {
                var id=new UUID(1,i+1);
                heroes.add(id);
                var type=switch (i) {
                    case 0 -> mode.equals("gear")?"greatsword":"sword";
                    case 1 -> "wand";
                    case 3 -> mode.equals("bow")?"bow":"dagger";
                    default -> "mace";
                };
                var job=Vocation.HUMAN.get(i);
                var item=new ItemInstance(new UUID(2,i+1).toString(),type,null,null,id.toString(),true,null,
                        type.equals("dagger")?"main":null);
                var craft=Craft.create(type,Gear.Profession.valueOf(job.family()),Map.of(quality,type),quality,1,
                        new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,id));
                pieces.put(item.id(),item.crafted(craft));
                if (type.equals("bow")) {
                    var arrow=new ItemInstance(new UUID(3,1).toString(),"arrow",null,null,id.toString(),true,new Packing.Lot(1,40,"test"),null);
                    pieces.put(arrow.id(),arrow);
                }
            }
            stock=new ItemStock(Map.of(),pieces,Map.of());
            world=new Party(this,this,"grenzland",new ChunkMap(256,20,(x,y)->'g'),new Point(16.2,15),new Point(90,15));
            world.setRolls(new java.util.Random(seed));
            world.rules(p->false,(a,b)->true,false,(a,b)->{});
            for (int i=0;i<5;i++) {
                var id=heroes.get(i);
                var job=Vocation.HUMAN.get(i);
                world.enter(new Hero(id,job.name(),"human",job.key()),new Race("human","Mensch","",180,43,100,100,"human",true),null);
                int n=10+level/2;
                strength[i]=n+(quality==Craft.Quality.EPIC?3:0);
                world.train(id,job.family(),level,path<0 || path/3!=i?"":job.paths().get(path%3),List.of(strength[i],n,n,n,n,n));
                var book=new Abilities(n,n,n,strength[i]);
                if (i==0 || i==3) book.physical(i==0);
                world.abilities(id,book);
                refs.add(Long.toString(world.view(id).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow().reference()));
            }
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(100000+step*50L); }
        @Override public ItemStock load() { return stock; }
        @Override public boolean smith() { return true; }
        @Override public boolean commit(ItemStock value,UUID id,String request) { stock=value; return true; }
        @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
        @Override public Packing.Limits limits(ItemStock value,String owner) {
            return new Packing.Limits(40,strength[heroes.indexOf(UUID.fromString(owner))]);
        }

        /** @param i class index
         * @param name exact trained choice
         * @param ally friendly recipient */
        void cast(int i,String name,String ally) {
            var id=heroes.get(i);
            var choice=world.training(id).stream().filter(a->a.name().equals(name)).findFirst().orElseThrow();
            var book=world.abilities(id);
            var price=choice.cost().split(" ",2);
            if (book.pending()!=null || book.available(price[1])<1000*Integer.parseInt(price[0])) return;
            world.technique(id,new UUID(i+1,step),name,refs.get(i),ally,false);
        }

        /** @return per-actor results for one minute */
        long[][] play() {
            world.command(heroes.getFirst(),new Command("attack","start",refs.getFirst(),0,0));
            boolean raised=false;
            for (step=1;step<=1200;step++) {
                world.setRolls(new java.util.Random(65537L*step+seed));
                for (int i=0;i<5;i++) {
                    var id=heroes.get(i);
                    var book=world.abilities(id);
                    book.step(millis(),true,world.recovery(id),world.manaRecovery(id));
                    if (book.amount("Leben")>0) counts[i][5]++;
                }
                if (step==600 && mode.equals("range"))
                    world.intervene("teleport",heroes.get(4).toString(),new Point(33,15),"",change->{});
                if (step==900 && mode.equals("range"))
                    world.intervene("teleport",heroes.get(4).toString(),new Point(16.2,15),"",change->{});
                if (step%300==95 && living(0)) {
                    var book=world.abilities(heroes.getFirst());
                    book.adjust("Leben",-Math.min(50000,book.amount("Leben")-1000),millis());
                }
                if (step%80==1 && living(1)) cast(1,"Feuerball 1","");
                if (step%60==1 && living(3)) cast(3,mode.equals("bow")?"Gezielter Schuss":"Schneller Schnitt","");
                if (step%100==1 && living(2) && living(0) && (!mode.equals("loss") || step<600)) {
                    if (level>=3 && step%300==1) cast(2,"Schutzwort","Krieger");
                    else if (step%300==101) cast(2,"Grundheilung 1","Krieger");
                    else cast(2,"Lichtfunke","");
                }
                if (living(4) && living(0) && !(mode.equals("range") && step>=600 && step<900)) {
                    if (step%620==1 && level>=8) cast(4,"Schutzbund","Krieger");
                    else if (step==2 && level>=15 && world.training(heroes.get(4)).stream().anyMatch(a->a.name().equals("Schutzgelöbnis"))
                            && world.posture(heroes.get(4)).contains("Schutzbund")) cast(4,"Schutzgelöbnis","");
                    else if (step%300==51) cast(4,"Handauflegen 1","Krieger");
                    else if (step%100==21) cast(4,"Heiliger Hieb","");
                }
                world.tick();
                for (var credit:world.credits()) {
                    if (!raised && credit.target() instanceof Npc npc && credit.kind().equals("damage")) {
                        npc.getBook().maximum("Leben",100000,false);
                        raised=true;
                    }
                    int i=heroes.indexOf(credit.source().getHero());
                    if (i<0) continue;
                    int slot=switch (credit.kind()) {
                        case "damage" -> 0;
                        case "heal" -> 1;
                        case "absorb" -> 2;
                        case "redirect" -> 3;
                        default -> -1;
                    };
                    if (slot>=0) counts[i][slot]+=credit.amount();
                    if (slot==0 && step<=200) counts[i][7]+=credit.amount();
                    if (slot==1) counts[i][8]+=credit.excess();
                    if (slot==0 && credit.target() instanceof Npc npc) counts[i][9]=npc.getThreat().amount(credit.source());
                }
                for (int i=0;i<5;i++) {
                    var book=world.abilities(heroes.get(i));
                    counts[i][4]=book.charged(book.primary());
                    counts[i][10]=book.charged("Ausdauer");
                    counts[i][11]=book.charged("Mana");
                    counts[i][12]=book.charged("Wut");
                    counts[i][13]=book.charged("Energie");
                    counts[i][14]=book.charged("Kombopunkte");
                    counts[i][6]=book.amount("Leben");
                }
            }
            assertTrue(raised);
            return counts;
        }

        /** @param i member
         * @return currently alive */
        boolean living(int i) { return world.abilities(heroes.get(i)).amount("Leben")>0; }
    }

    /** Compare medians and ranges without translating target values into game rules. */
    @Test void compare() {
        var baseline=new java.util.HashMap<String,Long>();
        for (int level:List.of(1,10,25,50)) for (String mode:List.of("base","gear","loss","range","bow")) {
            if (level==1 && mode.equals("bow")) continue;
            for (int path=-1;path<(level==1?0:15);path++) {
                long[][][] runs=new long[3][][];
                for (int j=0;j<3;j++) runs[j]=new Trial(level,path,mode,71+17*j).play();
                for (int i=0;i<5;i++) {
                    if (path>=0 && path/3!=i) continue;
                    StringBuilder row=new StringBuilder("BAL "+level+" "+mode+" "+path+" "+i);
                    for (int k=0;k<runs[0][i].length;k++) {
                        long[] values={runs[0][i][k],runs[1][i][k],runs[2][i][k]};
                        Arrays.sort(values);
                        if (level==50 && path==-1) {
                            var key=i+"/"+k;
                            if (mode.equals("base")) baseline.put(key,values[1]);
                            if (mode.equals("gear") && i==0 && k==0 || mode.equals("bow") && i==3 && k==0)
                                assertTrue(values[1]>baseline.get(key),row.toString());
                            if (mode.equals("loss") && i==0 && k==6 || mode.equals("range") && i==4 && k==3)
                                assertTrue(values[1]<baseline.get(key),row.toString());
                        }
                        row.append(" ").append(values[1]).append("/").append(values[2]-values[0]);
                    }
                    System.out.println(row);
                }
            }
        }
        assertTrue(Arrays.deepEquals(new Trial(10,0,"base",71).play(),new Trial(10,0,"base",71).play()));
    }

    /** Removal of the strongest transfer exposes the next one without chaining. */
    @Test void singleTransfer() {
        var map=new ChunkMap(32,32,(x,y)->'g');
        var all=Vocation.HUMAN.stream().map(j->new TrainedBody(map,j.name(),new Point(10,10),.3)).toList();
        var victim=all.get(1);
        var protector=all.get(4);
        var warrior=all.getFirst();
        var priest=all.get(2);
        var foe=new Npc(map,"Wolf",new Point(11,10),.3);
        var ledger=new Settlement();
        var higher=new Settlement.Link(warrior,4000,1);
        victim.protect(higher);
        victim.protect(new Settlement.Link(protector,3000,0));
        protector.protect(new Settlement.Link(warrior,5000,0));
        protector.getWards().add(new Settlement.Ward(priest,1,80,Set.of(),20));
        var hit=new Damage.Hit(Damage.Reaction.HIT,false,List.of(new Damage.Portion("blunt",1000000,0,1000000)),1000000);
        ledger.hit(foe,victim,hit,0);
        var first=ledger.finish(1,50);
        assertEquals(1,first.stream().filter(c->c.kind().equals("redirect")).count());
        assertEquals(110000,warrior.getBook().amount("Leben"));
        assertEquals(150000,protector.getBook().amount("Leben"));
        victim.withdraw(higher);
        ledger.hit(foe,victim,hit,0);
        var next=ledger.finish(2,100);
        assertEquals(1,next.stream().filter(c->c.kind().equals("redirect")).count());
        assertEquals(140000,protector.getBook().amount("Leben"));
        assertEquals(110000,warrior.getBook().amount("Leben"));
        assertEquals(200000,next.stream().filter(c->c.kind().equals("absorb")).mapToLong(Settlement.Credit::amount).sum());
    }
}
