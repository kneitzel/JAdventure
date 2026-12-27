package org.jadv.server;

import java.sql.SQLException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jadv.protocol.BodyForm;
import org.jadv.protocol.Hero;
import org.jadv.protocol.Race;

/** Account-scoped character store. The authenticated session supplies the owner. */
final class Heroes {
    /** Invalidate the owning projection before a starter kit can change its version. */
    private final Runnable changingStock;

    /** Published roster capacity. */
    final int limit;

    /**
     * Uses the same deployment limit for all rosters.
     * @param database account store
     */
    Heroes(Database database) {
        this(database,()->{});
    }

    /**
     * Shares invalidation with the local inventory authority.
     * @param database account store
     * @param changingStock mark the current projection stale, including on an uncertain commit
     */
    Heroes(Database database,Runnable changingStock) {
        this.changingStock=changingStock;
        this.database=database;
        limit=database.settings.gameplay.heroes();
    }

    /** One world per configured database. */
    private final Database database;

    /** @return public descriptions grouped by account for the authorised operator */
    java.util.Map<UUID,List<String>> overview() {
        return execute(connection -> {
            var result = new java.util.HashMap<UUID,List<String>>();
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("""
                         SELECT h.owner_id,h.name,r.label FROM game_world.hero h
                         JOIN game_world.race r ON r.id=h.race_id ORDER BY h.name_key
                         """)) {
                while (rows.next()) {
                    result.computeIfAbsent(rows.getObject(1,UUID.class), k -> new ArrayList<>())
                            .add(rows.getString(2)+" · "+rows.getString(3));
                }
            }
            return result;
        });
    }

    /** @return catalogue including descriptive and physical attributes */
    List<Race> races() {
        return execute(connection -> {
            var races = new ArrayList<Race>();
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT * FROM game_world.race ORDER BY id")) {
                while (rows.next()) races.add(new Race(rows.getString("id"),rows.getString("label"),
                        rows.getString("description"),rows.getInt("height_cm"),rows.getInt("radius_cm"),
                        rows.getInt("vision"),rows.getInt("visibility"),rows.getString("model"),
                        rows.getBoolean("playable")));
            }
            return List.copyOf(races);
        });
    }

    /**
     * @param owner private account identifier
     * @return characters belonging to this account
     */
    List<Hero> list(UUID owner) {
        return execute(connection -> {
            var result = new ArrayList<Hero>();
            try (var sql = connection.prepareStatement(
                    "SELECT h.id,h.name,h.race_id,COALESCE(c.vocation,''),h.body_form FROM game_world.hero h LEFT JOIN game_world.career c ON c.hero_id=h.id WHERE h.owner_id=? ORDER BY h.name_key")) {
                sql.setObject(1,owner);
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) result.add(new Hero(rows.getObject(1,UUID.class), rows.getString(2),
                            rows.getString(3), rows.getString(4), BodyForm.require(rows.getString(5))));
                }
            }
            return List.copyOf(result);
        });
    }

    /**
     * @param owner authenticated account
     * @param id requested character
     * @return an owned character, withholding the existence of other IDs
     */
    Hero require(UUID owner, UUID id) {
        return list(owner).stream().filter(hero -> hero.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Figur nicht verfügbar."));
    }

    /**
     * @param owner authenticated account
     * @param input proposed public name
     * @param race server catalogue identifier
     * @return committed character
     */
    Hero create(UUID owner,String input,String race) { return create(owner,input,race,""); }

    /** @param owner controlling account
     * @param hero legacy character
     * @param key chosen class
     * @return updated profile after successful grant */
    Hero adopt(UUID owner,Hero hero,String key) {
        adopt(owner,hero,key,(state,path)->{});
        return require(owner,hero.id());
    }

    /** Complete the provisional entry before the permanent choice commits.
     * @param owner authenticated owner
     * @param hero legacy character
     * @param key chosen vocation
     * @param prepare in-memory setup without another database connection */
    void adopt(UUID owner,Hero hero,String key,java.util.function.BiConsumer<Progress.State,Classes.Path> prepare) {
        execute(c->{
            try (var lock=c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? AND owner_id=? FOR UPDATE")) {
                lock.setObject(1,hero.id());
                lock.setObject(2,owner);
                try (var row=lock.executeQuery()) { if (!row.next()) throw new IllegalArgumentException("Figur fehlt"); }
            }
            changingStock.run();
            Classes.assign(c,hero.id(),key,true);
            prepare.accept(Progress.read(c,hero.id()),Classes.path(c,hero.id()));
            return null;
        });
    }

    /** @param owner account id
     * @param input public name
     * @param race catalogue id
     * @param vocation released profession or empty for a pre-class fixture
     * @return committed hero */
    Hero create(UUID owner,String input,String race,String vocation) {
        return create(owner, input, race, vocation, null);
    }

    /**
     * @param owner controlling account
     * @param input proposed name
     * @param race catalogue identifier
     * @param vocation released profession
     * @param choice explicit body form, null for a legacy request
     * @return committed hero with its permanent appearance
     */
    Hero create(UUID owner, String input, String race, String vocation, BodyForm choice) {
        var form = choice == null ? BodyForm.defaultFor(race) : choice;
        if (!form.race().equals(race)) throw new IllegalArgumentException("Rasse oder Körperform nicht spielbar.");
        String name = Normalizer.normalize(input.strip(),Normalizer.Form.NFC);
        if (!name.matches("[\\p{L}][\\p{L}\\p{N}_-]{0,31}")) {
            throw new IllegalArgumentException("1–32 Zeichen, mit Buchstaben beginnen. Ziffern, _ und - sind erlaubt.");
        }
        String key = nameKey(name);
        return execute(connection -> {
            try (var lock = connection.prepareStatement(
                    "SELECT id FROM accounts.account WHERE id=? AND active AND NOT must_change_password FOR UPDATE")) {
                lock.setObject(1,owner);
                try (var row = lock.executeQuery()) {
                    if (!row.next()) throw new SecurityException();
                }
            }
            try (var count = connection.prepareStatement("SELECT COUNT(*) FROM game_world.hero WHERE owner_id=?")) {
                count.setObject(1,owner);
                try (var row = count.executeQuery()) {
                    row.next();
                    if (row.getInt(1)>=limit) throw new IllegalArgumentException(limit==5?"Höchstens fünf Figuren pro Konto.":"Figurenplätze belegt.");
                }
            }
            var hero = new Hero(UUID.randomUUID(), name, race, vocation, form);
            try (var sql = connection.prepareStatement("""
                    INSERT INTO game_world.hero (id,owner_id,name,name_key,body_form,race_id)
                    SELECT ?,?,?,?,?,id FROM game_world.race WHERE id=? AND playable
                    """)) {
                sql.setObject(1,hero.id());
                sql.setObject(2,owner);
                sql.setString(3,name);
                sql.setString(4,key);
                sql.setString(5,form.key());
                sql.setString(6,race);
                if (sql.executeUpdate()!=1) throw new IllegalArgumentException("Rasse nicht spielbar.");
            }
            if (!vocation.isEmpty()) {
                changingStock.run();
                Classes.assign(connection,hero.id(),vocation,false);
            }
            return hero;
        });
    }

    /**
     * @param work transactional operation
     * @param <T> materialised return type
     * @return result after commit
     */
    private <T> T execute(Database.Work<T> work) {
        try {
            return database.transaction(work);
        } catch (SQLException failure) {
            if ("23505".equals(failure.getSQLState())) throw new IllegalArgumentException("Figurenname bereits vergeben.");
            throw new IllegalStateException("Figurendaten nicht verfügbar.",failure);
        }
    }

    /** @param name displayed or entered character name
     * @return identical key for uniqueness and social lookup */
    static String nameKey(String name) {
        return Normalizer.normalize(name.strip(),Normalizer.Form.NFC).toLowerCase(Locale.ROOT).toUpperCase(Locale.ROOT);
    }
}
