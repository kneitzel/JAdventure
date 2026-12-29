package org.jadv.server.simulation;

import de.jadventure.world.combat.model.WeaponPractice;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.account.AuthoredStartKitTest.Player;
import org.jadv.server.account.AuthoredStartKitTest.StartGame;
import org.jadv.server.character.Progress;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies ordinary weapon usage, confirmed personal tenths and the authored practice ceilings in H2. */
@Tag("JADV-193")
final class AuthoredPracticeH2Test {
    /** @param vocation released class key @param name test character name @param skill actual weapon family */
    private record Starter(String vocation,String name,String skill) {}

    /** @param incarnation exact seen hare @param reference fresh ordinary attack reference */
    private record Target(UUID incarnation,long reference) {}

    /** @param directory isolated approved package and H2 location @throws Exception on storage, projection or fixture failure */
    @Test
    void threeStartingWeaponsUseTheirOwnLevelOneAndTwoCeilings(@TempDir Path directory) throws Exception {
        var snapshot=BundledWorldFixture.snapshot(directory.resolve("bundle"));
        try (var game=new StartGame(directory,snapshot,92L)) {
            var curve=game.sessions.getWorlds().authoredStartup().weaponPractice();
            assertNotNull(curve);
            assertEquals(List.of(17,19,25,100),List.of(curve.limit(1),curve.limit(2),curve.limit(5),curve.limit(100)));
            for (var starter:List.of(new Starter("warrior","Aster","Schwerter"),new Starter("rogue","Berin","Dolch"),
                    new Starter("paladin","Corin","Hämmer und Streitkolben"))) {
                var player=game.enter(starter.vocation(),starter.name());
                game.sessions.arrivalReady(player.token());
                assertValue(game,player,starter.skill(),150);
                var party=game.party(player);
                target(game,player,1);
                turns(game,10);
                assertValue(game,player,starter.skill(),150);

                var cancelled=target(game,player,1);
                game.frame(player,command("once",cancelled.reference()));
                turns(game,2);
                game.frame(player,command("stop",0));
                turns(game,30);
                assertValue(game,player,starter.skill(),150);

                if (starter.vocation().equals("warrior")) {
                    var deflected=target(game,player,1);
                    var npc=body(party,deflected.incarnation());
                    var defense=field(Class.forName("de.jadventure.world.combat.Body"),"defence");
                    var previous=defense.get(npc);
                    var dice=field(Party.class,"rolls");
                    var originalDice=dice.get(party);
                    try {
                        dodge(npc,defense);
                        dice.set(party,(RandomGenerator)()->0L);
                        assertFalse(contact(game,player,deflected));
                        assertValue(game,player,starter.skill(),150);
                    } finally {
                        defense.set(npc,previous);
                        dice.set(party,originalDice);
                        rest(game,player);
                    }
                }

                var initial=progress(game,player);
                effective(game,player,1);
                assertValue(game,player,starter.skill(),151);
                var after=progress(game,player);
                var expected=new java.util.HashMap<>(initial.practice());
                expected.put(starter.skill(),151);
                assertEquals(expected,after.practice());

                seed(game,player,starter.skill(),169);
                effective(game,player,1);
                assertValue(game,player,starter.skill(),170);
                effective(game,player,1);
                assertValue(game,player,starter.skill(),170);

                effective(game,player,2);
                assertValue(game,player,starter.skill(),171);
                seed(game,player,starter.skill(),189);
                effective(game,player,2);
                assertValue(game,player,starter.skill(),190);
                effective(game,player,2);
                assertValue(game,player,starter.skill(),190);
                System.out.printf("AUTHORED_PRACTICE %s %s 150/151 169/170/170 171 189/190/190%n",starter.vocation(),starter.skill());
                rest(game,player);
            }
        }
    }

    /** Validate inherited defaults, an explicit alternative and the contribution ceiling's integer range.
     * @throws Exception if a fixture profile cannot be parsed */
    @Test
    void profileIsReplaceableAndValidatesUnrepresentableValues() throws Exception {
        var changed=WeaponPractice.fromProfile(Game.JSON.readTree("{\"base\":4,\"perLevel\":3,\"cap\":12}"));
        assertEquals(7,changed.limit(1));
        assertEquals(10,changed.limit(2));
        assertEquals(12,changed.limit(3));
        assertEquals(19,WeaponPractice.fromProfile(Game.JSON.readTree("{}")).limit(2));
        assertEquals(100,new WeaponPractice(Integer.MAX_VALUE,Integer.MAX_VALUE,100).limit(Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class,()->new WeaponPractice(0,0,101));
        assertThrows(IllegalArgumentException.class,()->WeaponPractice.fromProfile(Game.JSON.readTree("{\"perLevel\":1.1}")));
    }

    /** @param game active authority @param player admitted owner @param level intended opponent level
     * @return checked regular command target @throws IOException on an invalid ordinary frame */
    private static Target target(StartGame game,Player player,int level) throws IOException {
        var party=game.party(player);
        var residents=party.inhabitants();
        for (var hare:residents) {
            if (!hare.alive() || !hare.role().equals("HARE") || hare.level()!=level) continue;
            for (int direction=0;direction<16;direction++) {
                double angle=direction*Math.PI/8;
                var point=new Point(hare.position().x()+1.2*Math.cos(angle),hare.position().y()+1.2*Math.sin(angle));
                if (party.protectedAt(point) || !Navigation.supportsPlacement(party.terrain(),point,Game.PLAYER_RADIUS)
                        || residents.stream().anyMatch(enemy->enemy.alive() && switch (enemy.role()) {
                            case "WOLF", "ALPHA" -> distance(point,enemy.position())<=10.5;
                            default -> distance(point,enemy.position())<=1.05;
                        })) continue;
                try { party.intervene("teleport",player.hero().id().toString(),point,"",change->{}); }
                catch (IllegalArgumentException blocked) { continue; }
                var actor=game.frame(player,null).actors().stream().filter(row->row.animal()==AnimalAppearance.HARE
                        && row.harmfulTarget() && row.inspection().level()==level
                        && distance(hare.position(),new Point(row.x(),row.y()))<.05).findFirst().orElse(null);
                if (actor!=null) return new Target(hare.incarnation(),actor.reference());
            }
        }
        throw new AssertionError("No valid approach to a level "+level+" hare");
    }

    /** @param game active authority @param player actual attacker @param level opponent level
     * @throws IOException on an invalid ordinary frame */
    private static void effective(StartGame game,Player player,int level) throws IOException {
        for (int attempt=0;attempt<5;attempt++) {
            rest(game,player);
            if (contact(game,player,target(game,player,level))) return;
        }
        throw new AssertionError("No actual life loss on level "+level);
    }

    /** @param game active authority @param player attacker @param target exact authorized enemy
     * @return whether the released weapon hit actually reduced that body's life
     * @throws IOException on an invalid ordinary command or frame */
    private static boolean contact(StartGame game,Player player,Target target) throws IOException {
        var id=player.hero().id();
        var party=game.party(player);
        int before=life(party,target.incarnation());
        long latest=party.battle(id,"").events().stream().mapToLong(Party.Line::sequence).max().orElse(0);
        game.frame(player,command("once",target.reference()));
        for (int step=0;step<90;step++) {
            turns(game,1);
            assertTrue(party.living(id));
            if (party.battle(id,"").events().stream().anyMatch(line->line.sequence()>latest && line.message().startsWith("Trefferwert")))
                return life(party,target.incarnation())<before;
        }
        throw new AssertionError("No confirmed ordinary weapon release: "+party.battle(id,"").events());
    }

    /** @param party populated authoritative level @param incarnation actual enemy @return current life in fixed units */
    private static int life(Party party,UUID incarnation) {
        return party.inhabitants().stream().filter(npc->npc.incarnation().equals(incarnation)).findFirst().orElseThrow().life();
    }

    /** @param game active authority @param player character recovering in the real settlement */
    private static void rest(StartGame game,Player player) {
        var id=player.hero().id();
        var party=game.party(player);
        party.land(id,game.sessions.getWorlds().area(id).content().start());
        var life=party.abilities(id);
        for (int ticks=0;ticks<2200 && (ticks<46 || party.retained(id) || life.amount("Leben")<life.maximum("Leben"));ticks++) {
            game.clock.advance(Party.STEP_MILLIS);
            game.sessions.getWorlds().tick(false);
        }
        assertTrue(party.living(id));
        assertFalse(party.retained(id));
        assertEquals(life.maximum("Leben"),life.amount("Leben"));
        turns(game,1);
    }

    /** @param game active authority @param count ordinary authoritative steps */
    private static void turns(StartGame game,int count) {
        for (int tick=0;tick<count;tick++) {
            game.clock.advance(Party.STEP_MILLIS);
            game.sessions.tick();
        }
    }

    /** @param game active ledger @param player owner @param skill exact skill name @param units expected tenths
     * @throws Exception when persistent or personal values cannot be read */
    private static void assertValue(StartGame game,Player player,String skill,int units) throws Exception {
        assertEquals(units,progress(game,player).practice().get(skill));
        assertTrue(text(game.sessions.belongings(player.token(),data("action","skills")),"resources")
                .contains(skill+" "+units/10+","+units%10));
    }

    /** @param game active ledger @param player owner @return committed personal progression
     * @throws Exception on an unavailable account state */
    private static Progress.State progress(StartGame game,Player player) throws Exception {
        return game.database.transaction(c->Progress.read(c,player.hero().id()));
    }

    /** Start just below the next boundary without issuing many unrelated battles.
     * @param game active ledger @param player owner @param skill exact skill name @param units fixture starting tenths
     * @throws Exception on an unavailable account state */
    private static void seed(StartGame game,Player player,String skill,int units) throws Exception {
        var id=player.hero().id();
        var saved=game.database.transaction(c->{
            var state=Progress.read(c,id);
            var practice=new java.util.HashMap<>(state.practice());
            practice.put(skill,units);
            var next=new Progress.State(state.job(),state.level(),state.rest(),state.points(),state.free(),state.stats(),practice);
            Progress.store(c,id,next);
            return next;
        });
        game.party(player).mastery(id,saved.practice());
    }

    /** @param party isolated level @param incarnation target identity @return controlled defensive fixture body
     * @throws Exception if the existing test-only runtime fields have changed */
    private static Object body(Party party,UUID incarnation) throws Exception {
        for (var resident:(List<?>)field(Party.class,"residents").get(party)) {
            var snapshot=resident.getClass().getDeclaredMethod("snapshot");
            snapshot.setAccessible(true);
            if (((Population.Resident)snapshot.invoke(resident)).incarnation().equals(incarnation)) return resident;
        }
        throw new AssertionError(incarnation);
    }

    /** @param npc exact isolated fixture body @param defence current defensive profile field
     * @throws Exception if a deterministic dodge cannot be installed */
    private static void dodge(Object npc,Field defence) throws Exception {
        var chances=Class.forName("de.jadventure.world.combat.model.Damage$Chances");
        var table=chances.getDeclaredConstructor(int.class,int.class,int.class);
        table.setAccessible(true);
        var constructor=defence.getType().getDeclaredConstructor(chances,int.class,int.class,int.class,
                Set.class,List.class,int.class,int.class);
        constructor.setAccessible(true);
        defence.set(npc,constructor.newInstance(table.newInstance(6000,0,0),0,0,0,Set.of(),List.of(),0,0));
    }

    /** @param owner isolated runtime type @param name declared test fixture field @return accessible field
     * @throws ReflectiveOperationException if the fixture no longer matches */
    private static Field field(Class<?> owner,String name) throws ReflectiveOperationException {
        var field=owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /** @param first actual centre @param second actual centre @return direct distance in metres */
    private static double distance(Point first,Point second) { return Math.hypot(first.x()-second.x(),first.y()-second.y()); }

    /** @param action ordinary operation @param reference authorized target if used @return fresh genuine gameplay command */
    private static Command command(String action,long reference) {
        return new Command(action,UUID.randomUUID().toString(),Long.toString(reference),0,0);
    }
}
