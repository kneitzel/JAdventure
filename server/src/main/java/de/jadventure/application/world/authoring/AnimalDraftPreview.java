package de.jadventure.application.world.authoring;

import de.jadventure.application.world.Persistence;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Prepare an original V2 animal presentation and its server-confirmed occupancy.
 *
 * <p>The inspected template is restored through ordinary persistence into a
 * detached NPC with a single local test cell. The NPC owns motion validation
 * and contact. The native packaged client owns phase-to-artwork mapping,
 * which diagnoses a missing clip instead of substituting an idle pose.</p>
 */
final class AnimalDraftPreview {
    /** Trusted workstation script specified by the packaged authoring launcher. */
    private static final String LAUNCHER = "jadventure.v2.authoring.animalPreviewLauncher";

    /** Prevent instantiation. */
    private AnimalDraftPreview() {
    }

    /**
     * Read species and sample occupancy for the requested visual phase.
     * @param catalog checked draft snapshot
     * @param address inspected NPC template address
     * @param phase selected presentation phase
     * @return exact model key and contact flag for the sampled phase
     * @throws IOException if the template cannot be loaded
     * @throws IllegalArgumentException if the model origin or required server motion is missing
     */
    static Sample sample(WorldCatalog catalog, WorldAddress address, Phase phase) throws IOException {
        var persistence = new Persistence(catalog.newIsolatedStore());
        NpcTemplate template = persistence.load(address.storeId());
        var species = template.species().orElseThrow(() -> new IllegalArgumentException(
                address.value() + " /species: no original animal mapping"));
        var cell = new Cell(0, 0);
        var actor = Npc.atPlacement(template, new NpcPlacement("author-preview", cell, template.id()), new UUID(0, 1));
        actor.confirmMotion(cell, phase.motion, 0, 0);
        switch (phase) {
            case HIT -> actor.confirmImpact(Math.max(1, actor.health() - 1), 0);
            case DEATH, DEAD -> actor.confirmImpact(0, 0);
            default -> { }
        }
        return new Sample(species.key(), actor.blocksPlayers());
    }

    /**
     * Open the packaged native client diagnostic and wait until that exact process exits.
     * @param sample detached checked animal and its occupancy
     * @param phase requested visual phase
     * @param progress normalized phase percent with a whole-number resolution
     * @throws IOException if the packaged preview cannot be started
     * @throws InterruptedException if the worker is cancelled and must stop its owned diagnostic
     */
    static void show(Sample sample, Phase phase, int progress) throws IOException, InterruptedException {
        var launcher = Path.of(System.getProperty(LAUNCHER, ""));
        if (!Files.isRegularFile(launcher) || !Files.isExecutable(launcher)) {
            throw new IOException("Start the packaged world editor through scripts/world-folder");
        }
        var process = new ProcessBuilder(launcher.toString(), sample.species(), phase.name(),
                Integer.toString(progress), Boolean.toString(sample.blocks())).inheritIO().start();
        try {
            if (process.waitFor() != 0) {
                throw new IOException("Missing or unavailable animal phase mapping: " + sample.species() + " / " + phase
                        + ". See the preview terminal for the diagnostic.");
            }
        } catch (InterruptedException stopped) {
            process.destroy();
            try {
                if (!process.waitFor(4, TimeUnit.SECONDS)) {
                    process.destroyForcibly().waitFor();
                }
            } catch (InterruptedException stoppedAgain) {
                process.destroyForcibly();
                stopped.addSuppressed(stoppedAgain);
            }
            throw stopped;
        }
    }

    /** Motion and combat presentation keys already used by the regular client. */
    enum Phase {
        /** Grounded idle. */ IDLE(Npc.Motion.IDLE),
        /** Authored walk. */ PATROL(Npc.Motion.PATROL),
        /** Ordinary chase. */ CHASING(Npc.Motion.CHASING),
        /** Attack release presentation. */ BITE(Npc.Motion.IDLE),
        /** Confirmed nonlethal impact presentation. */ HIT(Npc.Motion.IDLE),
        /** Initial death presentation. */ DEATH(Npc.Motion.IDLE),
        /** Settled corpse appearance. */ DEAD(Npc.Motion.IDLE),
        /** Airborne dragon route. */ FLYING(Npc.Motion.FLYING),
        /** Grounded dragon landing. */ LANDING(Npc.Motion.LANDING),
        /** Grounded display fire. */ FIRE(Npc.Motion.FIRE);

        /** Server motion in effect while the optional impact overlay is displayed. */
        private final Npc.Motion motion;

        /**
         * Connect the visualization to the matching server occupancy phase.
         * @param motion movement state of the sample
         */
        Phase(Npc.Motion motion) {
            this.motion = motion;
        }
    }

    /** Checked inputs supplied to the packaged visual diagnostic.
     * @param species original model key
     * @param blocks authoritative ground occupancy for players
     */
    record Sample(String species, boolean blocks) {
    }
}
