package org.jadv.server.adapter.jdbc.schema;

import java.util.List;

/** Append-only SQL fragments in the order selected by Migrations. */
final class TravelSchema {
    private TravelSchema() {}

    /** One bounded position-only document per character and map or durable private instance. */
    static final List<String> DOOR_MEMORIES = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.known_doors (
                hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
                level_id VARCHAR(48) NOT NULL, positions TEXT NOT NULL,
                PRIMARY KEY(hero_id,level_id))
            """);

    /** A public map retains its confirmed door state. Private activations get fresh ordinary door state. */
    static final List<String> DOOR_SERVICE=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.door_opening (
                room VARCHAR(128) NOT NULL, owner_id UUID NOT NULL, door VARCHAR(48) NOT NULL,
                PRIMARY KEY(room,owner_id,door))
            """);

    /** A paid handoff can outlive either process. The receipt carries only personal effects and combat timers. */
    static final List<String> JOURNEYS_AFTERMATH=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.journey_aftermath (
                hero_id UUID NOT NULL,request_id UUID NOT NULL,session_id UUID,
                release_ms BIGINT NOT NULL CHECK(release_ms BETWEEN 0 AND 5000),
                logout_ms BIGINT NOT NULL CHECK(logout_ms BETWEEN 0 AND 10000),
                personal_effects VARCHAR(262144),
                CHECK((session_id IS NOT NULL AND release_ms>0) OR (session_id IS NULL AND release_ms=0 AND logout_ms=0)),
                PRIMARY KEY(hero_id,request_id),
                FOREIGN KEY(hero_id,request_id) REFERENCES game_world.journey(hero_id,request_id) ON DELETE CASCADE)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.journey_flight_head (
                hero_id UUID PRIMARY KEY,request_id UUID NOT NULL,visit UUID NOT NULL,level_id VARCHAR(48) NOT NULL,
                FOREIGN KEY(hero_id,request_id) REFERENCES game_world.journey_aftermath(hero_id,request_id) ON DELETE CASCADE)
            """);

    /** First wallet in indivisible units. */
    static final List<String> JOURNEYS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.wallet (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              balance BIGINT NOT NULL CHECK(balance>=0))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.journey (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              request_id UUID NOT NULL, source_level VARCHAR(48) NOT NULL,
              target_level VARCHAR(48) NOT NULL, x DOUBLE PRECISION NOT NULL, y DOUBLE PRECISION NOT NULL,
              fare BIGINT NOT NULL, at_ms BIGINT NOT NULL, PRIMARY KEY(hero_id,request_id))
            """);

    /** No transient combat state is stored in either table. */
    static final List<String> MILESTONES=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.milestone_alias (
                map_key VARCHAR(48) NOT NULL, edition INTEGER NOT NULL, stage VARCHAR(48) NOT NULL,
                canonical VARCHAR(64) NOT NULL,
                PRIMARY KEY(map_key,edition,stage), UNIQUE(map_key,edition,canonical),
                FOREIGN KEY(map_key,edition) REFERENCES game_world.map_release(map_key,revision))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.milestone_progress (
                run_id UUID NOT NULL REFERENCES game_world.private_run(id) ON DELETE CASCADE,
                canonical VARCHAR(64) NOT NULL, reached_ms BIGINT NOT NULL,
                PRIMARY KEY(run_id,canonical))
            """);

    /** One immutable arrival entry tied to its confirmed ordinary journey. */
    static final List<String> OWN_ENTRIES=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.own_entry (
                hero_id UUID NOT NULL, request_id UUID NOT NULL, facing DOUBLE PRECISION,
                wait_ms BIGINT NOT NULL CHECK(wait_ms>=0), duration_ms BIGINT NOT NULL CHECK(duration_ms>=0),
                PRIMARY KEY(hero_id,request_id),
                FOREIGN KEY(hero_id,request_id) REFERENCES game_world.journey(hero_id,request_id) ON DELETE CASCADE)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.own_entry_head (
                hero_id UUID PRIMARY KEY, request_id UUID NOT NULL,
                FOREIGN KEY(hero_id,request_id) REFERENCES game_world.own_entry(hero_id,request_id) ON DELETE CASCADE)
            """);

    /** Change only by appending an ordered migration. */
    static final List<String> PASSAGES=List.of("""
            CREATE TABLE zone_store.passage(
                hero uuid NOT NULL,request uuid NOT NULL,account uuid NOT NULL REFERENCES accounts.account(id),
                source_session uuid NOT NULL,origin text NOT NULL,destination text NOT NULL,
                arrival bigint NOT NULL,visit uuid NOT NULL,
                status text NOT NULL CHECK(status IN ('PENDING','ARRIVED','RETURNED')),
                version bigint NOT NULL DEFAULT 1,
                seat uuid NOT NULL,until_ms bigint NOT NULL,
                instance uuid NOT NULL,server uuid NOT NULL,boot uuid NOT NULL,
                activation uuid NOT NULL,term bigint NOT NULL,revision bigint NOT NULL,
                proof bytea,resume bytea, PRIMARY KEY(hero,request),
                FOREIGN KEY(hero,request) REFERENCES game_world.journey(hero_id,request_id) ON DELETE CASCADE)
            ""","CREATE UNIQUE INDEX one_crossing ON zone_store.passage(account) WHERE status='PENDING'",
            "CREATE INDEX due_crossing ON zone_store.passage(origin,arrival) WHERE status='PENDING'",
            "CREATE UNIQUE INDEX current_passage ON zone_store.passage(proof) WHERE proof IS NOT NULL",
            "CREATE UNIQUE INDEX resume_crossing ON zone_store.passage(resume) WHERE resume IS NOT NULL");

    /** A null mask preserves older terrain without asserting that the character saw it directly. */
    static final List<String> POSITIONS_PERSONAL_EXPLORATION=List.of(
            "ALTER TABLE game_world.knowledge ADD COLUMN IF NOT EXISTS own_cells BYTEA");

    /** Identifies the palette used by each character's authored exploration pages. */
    static final List<String> POSITIONS_AUTHORED_MEMORY=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.authored_palette_memory (
                hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
                level_id VARCHAR(48) NOT NULL, fingerprint VARCHAR(64) NOT NULL,
                PRIMARY KEY (hero_id,level_id))
            """);

    /** Installed after authored map releases. The durable run ID also namespaces transient simulations. */
    static final List<String> PRIVATE_RUNS=List.of("""
            ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS run_capacity INTEGER DEFAULT 0 NOT NULL
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.private_run (
                id UUID PRIMARY KEY, map_key VARCHAR(48) NOT NULL, group_id UUID,
                capacity INTEGER NOT NULL CHECK(capacity>0), opened_ms BIGINT NOT NULL,
                UNIQUE (map_key,group_id), UNIQUE (id,map_key))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.private_binding (
                hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
                map_key VARCHAR(48) NOT NULL, run_id UUID NOT NULL,
                source_level VARCHAR(48) NOT NULL, source_x DOUBLE PRECISION NOT NULL,
                source_y DOUBLE PRECISION NOT NULL, source_run UUID,
                visit UUID, seat_until BIGINT, seen_ms BIGINT NOT NULL,
                PRIMARY KEY (hero_id,map_key),
                FOREIGN KEY (run_id,map_key) REFERENCES game_world.private_run(id,map_key) ON DELETE CASCADE,
                CHECK ((visit IS NULL AND seat_until IS NULL) OR (visit IS NOT NULL AND seat_until IS NOT NULL)))
            ""","""
            CREATE INDEX IF NOT EXISTS private_run_seats ON game_world.private_binding(run_id,seat_until)
            """);

    /** Add optional timing to releases and keep pending returns independently of ended runs. */
    static final List<String> RUN_LIFETIME=List.of("""
            ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS idle_ms BIGINT DEFAULT 3600000 NOT NULL
            ""","""
            ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS exit_ms BIGINT DEFAULT 900000 NOT NULL
            ""","""
            ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS limit_ms BIGINT DEFAULT 0 NOT NULL
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS idle_ms BIGINT DEFAULT 3600000 NOT NULL
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS exit_ms BIGINT DEFAULT 900000 NOT NULL
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS limit_ms BIGINT DEFAULT 0 NOT NULL
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS complete_ms BIGINT
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS failed_ms BIGINT
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.private_return (
                hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
                run_id UUID NOT NULL, request_id UUID NOT NULL,
                target_level VARCHAR(48) NOT NULL, target_x DOUBLE PRECISION NOT NULL,
                target_y DOUBLE PRECISION NOT NULL, target_run UUID)
            """);

    /** Required projections for offline verification. */
    static final String PASSAGE_CHECK="SELECT hero,request,account,source_session,origin,destination,arrival,visit,status,"
            +"version,seat,until_ms,instance,server,boot,activation,term,revision,proof,resume FROM zone_store.passage";
}
