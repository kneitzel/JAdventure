package org.jadv.server;

import com.google.protobuf.Struct;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;

import static org.jadv.protocol.Wizard.*;
import static org.jadv.server.Conditions.*;

/** One live smith. Access is serialized with movement by Sessions. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Dialogue {
    /** One permanent introduction per character, independent of NPC lifetimes. */
    static final List<String> SCHEMA = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.smith_contact (
                hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
                first_contact BIGINT NOT NULL)
            """);
    /** Persistent character data. */
    private final Database database;
    /** Rules shared between preview and execution. */
    private final Smith smith = new Smith(Map.of());
    /** Current placement incarnation. */
    private UUID npc = UUID.randomUUID();
    /** Closed condition result for this life, copied into each worker request. */
    private Set<Grade> eligible=Set.of(Grade.values());
    /** Temporary relationship overrides for the live instance. */
    private final Map<UUID,Grade> relations = new java.util.HashMap<>();

    /**
     * Binds temporary dialogue state to the actual body before generating or accepting offers.
     * @param current incarnation installed by the simulation
     * @param grades effective relationship policy
     */
    void bind(de.jadventure.world.GameCharacter.CharacterId current,Set<Grade> grades) {
        eligible=Set.copyOf(grades);
        if (!npc.equals(current.value())) {
            relations.clear();
            npc=current.value();
        }
    }

    /** Discard transient attitudes when replacing this level's smith. */
    void respawn() {
        npc = UUID.randomUUID();
        relations.clear();
    }

    /** @param hero visitor
     * @param grade new temporary disposition */
    void attitude(UUID hero, Grade grade) { relations.put(hero,grade); }

    /** @param key single use selection
     * @param hero character at preview
     * @param instance smith at preview
     * @param expires exclusive server time
     * @param known personal state at preview
     * @param grade disposition at preview
     * @param actions permitted operations */
    record Menu(UUID key, UUID hero, UUID instance, long expires, boolean known, Grade grade, List<String> actions) {}
    /** @param menu session-local state
     * @param body public response for this connection only */
    record Result(Menu menu, Struct body) {}

    /** @param hero current visitor in sight and reach
     * @param prior menu held by this session
     * @param request menu query or operation and ticket
     * @param now server milliseconds
     * @return new offers after any transaction commits */
    Result interact(UUID hero, Menu prior, Struct request, long now) {
        String action = text(request,"action");
        try {
            return database.transaction(c -> {
                boolean known;
                try (var query=c.prepareStatement("SELECT first_contact FROM game_world.smith_contact WHERE hero_id=?")) {
                    query.setObject(1,hero);
                    try (var rows=query.executeQuery()) { known=rows.next(); }
                }
                var context = context(c,hero,known,now);
                String message = known ? "Willkommen zurück!" : "Wir kennen uns noch nicht.";
                if (!action.equals("menu")) {
                    if (!eligible.contains(context.relationship(Role.SELF,Role.ACTOR))
                            || prior==null || !prior.hero.equals(hero) || !prior.instance.equals(npc)
                            || now>=prior.expires || !prior.key.toString().equals(text(request,"ticket"))
                            || prior.known!=known || prior.grade!=context.relationship(Role.SELF,Role.ACTOR)
                            || !prior.actions.contains(action) || !smith.permits(action,context)) {
                        throw new IllegalArgumentException("Angebot abgelaufen. Bitte erneut ansprechen.");
                    }
                    if (!known && action.equals("talk")) {
                        try (var insert=c.prepareStatement("INSERT INTO game_world.smith_contact VALUES (?,?)")) {
                            insert.setObject(1,hero);
                            insert.setLong(2,now);
                            insert.executeUpdate();
                        }
                        known=true;
                        context=context(c,hero,true,now);
                        message="Schön, dich kennenzulernen!";
                    } else message=switch (action) {
                        case "special" -> "Ich schmiede auch Klingen für erfahrene Reisende.";
                        case "discount" -> "Guten Freunden gebe ich Rabatt.";
                        default -> "An der Mühle treffen sich die Reisenden.";
                    };
                }
                var offers=eligible.contains(context.relationship(Role.SELF,Role.ACTOR))
                        ?smith.menu(context).stream().filter(Offer::enabled).toList():List.<Offer>of();
                var menu=new Menu(UUID.randomUUID(),hero,npc,now+30_000,known,
                        context.relationship(Role.SELF,Role.ACTOR),offers.stream().map(Offer::code).toList());
                String talk=known ? "Nach der Mühle fragen" : "Vorstellen";
                var rows=offers.stream().map(o -> data("action",o.code(),"label",
                        o.code().equals("talk") ? talk : o.label())).toList();
                return new Result(menu,data("ticket",menu.key.toString(),"message",
                        rows.isEmpty() ? "Heute kein Gespräch." : message,"offers",rows));
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Gespräch nicht verfügbar.",failure);
        }
    }

    /**
     * Capture private temporary relationship overrides before worker admission.
     * @param hero identified visitor
     * @return the seller and override for this visit
     */
    Speaker speaker(UUID hero) { return new Speaker(npc,relations.get(hero),eligible); }

    /** @param c current transaction
     * @param hero visitor
     * @param known whether introduced
     * @param now evaluation instant
     * @return fresh directed relationship
     * @throws SQLException on read failure */
    private Context context(java.sql.Connection c,UUID hero, boolean known, long now) throws SQLException {
        return speaker(hero).context(c,hero,known,now);
    }

    /**
     * Immutable local inputs to an independent merchant decision.
     * @param npc incarnation
     * @param override temporary attitude if present
     * @param eligible frozen deployment rules
     */
    record Speaker(UUID npc,Grade override,Set<Grade> eligible) {
        /**
         * Resolve durable first contact.
         * @param c current transaction
         * @param hero visitor
         * @param now real time
         * @return current merchant state
         * @throws SQLException on read failure
         */
        Context visitor(java.sql.Connection c,UUID hero,long now) throws SQLException {
            try (var read=c.prepareStatement("SELECT first_contact FROM game_world.smith_contact WHERE hero_id=?")) {
                read.setObject(1,hero);
                try (var row=read.executeQuery()) { return context(c,hero,row.next(),now); }
            }
        }

        /** Resolve the effective relationship.
         * @param c current transaction
         * @param hero visitor
         * @param known whether introduced
         * @param now evaluation instant
         * @return fresh directed relationship
         * @throws SQLException on read failure */
        private Context context(java.sql.Connection c,UUID hero, boolean known, long now) throws SQLException {
            var state=Factions.read(c,hero);
            Grade grade=override!=null?override:(state.entries().isEmpty() && known
                    ?Grade.FRIENDLY_II:state.resolve("dorf",0));
            if (!Justice.active(c,hero,now).isEmpty()) grade=Grade.HOSTILE_III;
            return new Context(Map.of(Role.SELF,npc,Role.ACTOR,hero),Map.of(),Map.of(),
                    List.of(new Attitude(new Direction(npc,hero),grade,1,Long.MAX_VALUE)),now);
        }
    }
}
