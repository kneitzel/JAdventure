package org.jadv.server.character;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.inventory.Gear.Profession;
import java.util.List;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;

import static org.junit.jupiter.api.Assertions.*;

/** Rollback-safe level awards and post-cap bank. */
public final class ProgressProbe {
    /** Test utility. */
    private ProgressProbe() {}

    /** @param db disposable store
     * @throws Exception on database failure */
    public static void run(Database db) throws Exception {
        var accounts=new Accounts(db);
        var owner=accounts.create("learner","training-test-only",false,false,false);
        var sums=List.of(List.of(5,2,5,0,0,0),List.of(0,1,2,6,3,0),List.of(1,0,3,3,5,0),
                List.of(2,6,3,1,0,0),List.of(4,0,4,1,3,0));
        var cause=UUID.randomUUID();
        for (var job:Profession.values()) {
            var id=accounts.getHeroes().create(owner.id(),job.name(),"human").id();
            var seed=Progress.initial(job);
            var trained=seed.advance(1000,Progress.DEFAULT);
            assertEquals(5,trained.level());
            for (int i=0;i<6;i++) assertEquals(sums.get(job.ordinal()).get(i),trained.stats().get(i)-seed.stats().get(i));
            db.transaction(c->{ Progress.store(c,id,seed); return null; });
            var grant=new Progress.Grant(Progress.share(100,5,0),Progress.DEFAULT,"Schutz",20);
            var initial=db.transaction(c->Progress.award(c,id,cause,grant));
            assertEquals(36,initial.state().rest());
            var cap=new Progress.Grant(122500-36+12750,Progress.DEFAULT,"",0);
            var key=UUID.randomUUID();
            var rollback=assertThrows(java.sql.SQLException.class,()->db.transaction(c->{
                assertTrue(Progress.award(c,id,key,cap).state().level()>1);
                throw new java.sql.SQLException("Rollback","JT001");
            }));
            assertEquals("JT001",rollback.getSQLState());
            assertEquals(initial.state(),db.transaction(c->Progress.read(c,id)));
            db.transaction(c->{
                try (var sql=c.prepareStatement("SELECT 1 FROM game_world.advancement WHERE hero_id=? AND cause=?")) {
                    sql.setObject(1,id);
                    sql.setObject(2,key);
                    try (var row=sql.executeQuery()) { assertFalse(row.next()); }
                }
                return null;
            });
            var receipt=db.transaction(c->Progress.award(c,id,key,cap));
            assertEquals(receipt,db.transaction(c->Progress.award(c,id,key,cap)));
            assertThrows(IllegalArgumentException.class,()->db.transaction(c->Progress.award(c,id,key,grant)));
            assertEquals(initial,db.transaction(c->Progress.award(c,id,cause,grant)));
            var current=db.transaction(c->Progress.read(c,id));
            assertEquals(50,current.level());
            assertEquals(2,current.points());
            assertEquals(2750,current.rest());
            var large=current.advance(Long.MAX_VALUE,Progress.DEFAULT);
            assertEquals(2+Long.MAX_VALUE/5000+(Long.MAX_VALUE%5000+2750)/5000,large.points());
            assertEquals((Long.MAX_VALUE%5000+2750)%5000,large.rest());
            assertThrows(ArithmeticException.class,()->current.advance(Long.MAX_VALUE,new Progress.Rules(2,50,100,1)));
            assertEquals(98,current.free());
            assertEquals(207,current.stats().stream().mapToInt(Integer::intValue).sum());
            assertEquals(1,current.practice().get("Schutz"));
            var more=current.advance(2250,new Progress.Rules(2,60,100,6000));
            assertEquals(51,more.level());
            assertEquals(0,more.rest());
            assertEquals(2,more.points());
            for (int i=0;i<210;i++) more=more.train(grant);
            assertEquals(200,more.practice().get("Schutz"));
        }
        var book=new Abilities(10,10,10,10);
        book.adjust("Leben",-75000,0);
        var warrior=Progress.initial(Profession.WARRIOR);
        warrior.resize(book,false);
        assertEquals(95000,book.amount("Leben"));
        warrior.advance(1000,Progress.DEFAULT).resize(book,true);
        assertEquals(95000,book.amount("Leben"));
        assertEquals(240000,book.maximum("Leben"));
        assertEquals(0,Progress.share(100,5,-10));
        assertEquals(9,Progress.share(100,5,-9));
        assertEquals(22,Progress.share(100,5,-3));
        assertEquals(43,Progress.share(100,5,3));
        assertEquals(54,Progress.share(100,5,6));
        assertEquals(1,Progress.share(2,1,-6));
        assertThrows(ArithmeticException.class,()->Progress.share(Long.MAX_VALUE,1,6));
    }
}
